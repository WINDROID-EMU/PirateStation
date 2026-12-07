// SPDX-FileCopyrightText: 2026 DuckStation Contributors
// SPDX-License-Identifier: CC-BY-NC-ND-4.0

#include "bios_hle.h"
#include "bus.h"
#include "cdrom.h"
#include "cpu_code_cache.h"
#include "cpu_core.h"
#include "cpu_core_private.h"
#include "mips_encoder.h"
#include "system.h"

#include "util/cd_image.h"
#include "util/iso_reader.h"
#include "util/state_wrapper.h"

#include "common/error.h"
#include "common/fastjmp.h"
#include "common/log.h"
#include "common/string_util.h"

#include "libpsxbios.h"
#include "psxhle-filesystem.h"

#include <cstring>
#include <string>
#include <vector>

#ifdef __ANDROID__
#include <android/log.h>
#define HLE_ALOGI(...) __android_log_print(ANDROID_LOG_INFO, "DuckStationHLE", __VA_ARGS__)
#define HLE_ALOGE(...) __android_log_print(ANDROID_LOG_ERROR, "DuckStationHLE", __VA_ARGS__)
#else
#define HLE_ALOGI(...)
#define HLE_ALOGE(...)
#endif

LOG_CHANNEL(BIOS);

namespace {

bool s_active = false;
fastjmp_buf s_softcall_jmp;
bool s_in_softcall = false;
std::vector<u8> s_cached_system_cnf;
std::vector<u8> s_cached_exe_data;
constexpr int32_t SYNTHETIC_SYSTEM_CNF_SECTOR = 0x70000001;
constexpr int32_t SYNTHETIC_EXE_SECTOR = 0x70000100;

constexpr BIOS::ImageInfo s_hle_info = {
  "DuckStation HLE BIOS (psxhlebios)",
  "1.0-HLE",
  nullptr,
  0,
  ConsoleRegion::Auto,
  false,
  BIOS::ImageInfo::FastBootPatch::Unsupported,
  255,
  {}};

std::string NormalizeIsoPath(const char* path)
{
  std::string s = path ? path : "";
  if (StringUtil::StartsWithNoCase(s, "cdrom:"))
    s.erase(0, 6);
  while (!s.empty() && (s.front() == '\\' || s.front() == '/'))
    s.erase(0, 1);
  for (char& ch : s)
  {
    if (ch == '\\')
      ch = '/';
  }
  return s;
}

} // namespace

// -----------------------------------------------------------------------------
// Bridges required by piepacker/psxhlebios (psxhle-emu-ifc.h / psxhle-filesystem.h)
// -----------------------------------------------------------------------------

namespace CPU::CodeCache {
void HleExecuteRecursive(u32 startPC, u32 exitPC)
{
  const u32 saved_pc = CPU::g_state.pc;
  const u32 saved_npc = CPU::g_state.npc;
  const bool prev_in_softcall = s_in_softcall;
  fastjmp_buf prev_jmp;
  std::memcpy(&prev_jmp, &s_softcall_jmp, sizeof(fastjmp_buf));
  fastjmp_buf saved_exec_jmp;
  std::memcpy(&saved_exec_jmp, CPU::GetExecutionJmpBuf(), sizeof(fastjmp_buf));

  s_in_softcall = true;
  if (fastjmp_set(&s_softcall_jmp) == 0)
  {
    CPU::g_state.regs.ra = exitPC;
    CPU::SetPC(startPC);
    while (s_in_softcall && System::IsValid())
      CPU::Execute();
  }

  s_in_softcall = prev_in_softcall;
  std::memcpy(CPU::GetExecutionJmpBuf(), &saved_exec_jmp, sizeof(fastjmp_buf));
  std::memcpy(&s_softcall_jmp, &prev_jmp, sizeof(fastjmp_buf));
  CPU::g_state.pc = saved_pc;
  CPU::g_state.npc = saved_npc;
}
} // namespace CPU::CodeCache

void psxFs_CacheFilesystem()
{
  s_cached_system_cnf.clear();
}

bool psxFs_ReadSectorData2048(void* dest, int32_t sector, int nSectors)
{
  if (sector == SYNTHETIC_SYSTEM_CNF_SECTOR && nSectors == 1)
  {
    std::memset(dest, 0, 2048);
    const size_t copy_len = std::min<size_t>(s_cached_system_cnf.size(), 2047);
    std::memcpy(dest, s_cached_system_cnf.data(), copy_len);
    return true;
  }

  if (sector >= SYNTHETIC_EXE_SECTOR && sector < SYNTHETIC_EXE_SECTOR + 0x10000)
  {
    const size_t offset = static_cast<size_t>(sector - SYNTHETIC_EXE_SECTOR) * 2048u;
    const size_t byte_len = static_cast<size_t>(nSectors) * 2048u;
    std::memset(dest, 0, byte_len);
    if (offset < s_cached_exe_data.size())
    {
      const size_t copy_len = std::min(byte_len, s_cached_exe_data.size() - offset);
      std::memcpy(dest, s_cached_exe_data.data() + offset, copy_len);
    }
    return true;
  }

  if (!CDROM::HasMedia())
    return false;
  CDImage* cdi = const_cast<CDImage*>(CDROM::GetMedia());
  if (!cdi)
    return false;

  u8* out = static_cast<u8*>(dest);
  for (int i = 0; i < nSectors; i++)
  {
    if (!cdi->Seek(1, static_cast<CDImage::LBA>(sector + i)))
      return false;
    std::array<u8, CDImage::RAW_SECTOR_SIZE> raw;
    if (!cdi->ReadRawSector(raw.data(), nullptr))
      return false;
    // Mode 2 (byte 15 == 2) user data starts at offset 24; Mode 1 starts at offset 16.
    const size_t data_offset = (raw[15] == 2) ? 24 : 16;
    std::memcpy(out + i * 2048, raw.data() + data_offset, 2048);
  }
  return true;
}

int32_t psxFs_GetFileSector(const char* path)
{
  if (!CDROM::HasMedia())
    return 0;
  CDImage* cdi = const_cast<CDImage*>(CDROM::GetMedia());
  if (!cdi)
    return 0;

  IsoReader iso;
  if (!iso.Open(cdi, 1))
    return 0;

  const std::string norm = NormalizeIsoPath(path);
  if (StringUtil::Strcasecmp(norm.c_str(), "SYSTEM.CNF;1") == 0 ||
      StringUtil::Strcasecmp(norm.c_str(), "SYSTEM.CNF") == 0)
  {
    if (iso.ReadFile("SYSTEM.CNF", &s_cached_system_cnf, IsoReader::ReadMode::Data))
      return SYNTHETIC_SYSTEM_CNF_SECTOR;
    return 0;
  }

  if (iso.ReadFile(norm, &s_cached_exe_data, IsoReader::ReadMode::Data) && !s_cached_exe_data.empty())
    return SYNTHETIC_EXE_SECTOR;

  const size_t semi = norm.find(';');
  if (semi != std::string::npos &&
      iso.ReadFile(norm.substr(0, semi), &s_cached_exe_data, IsoReader::ReadMode::Data) && !s_cached_exe_data.empty())
  {
    return SYNTHETIC_EXE_SECTOR;
  }

  return 0;
}

bool psxFs_LoadFile(const char* path, std::vector<uint8_t>& dest)
{
  if (!CDROM::HasMedia())
    return false;
  CDImage* cdi = const_cast<CDImage*>(CDROM::GetMedia());
  if (!cdi)
    return false;

  IsoReader iso;
  if (!iso.Open(cdi, 1))
    return false;

  const std::string norm = NormalizeIsoPath(path);
  if (iso.ReadFile(norm, &dest, IsoReader::ReadMode::Data))
    return true;

  // Try without ";1" suffix if present
  const size_t semi = norm.find(';');
  if (semi != std::string::npos)
    return iso.ReadFile(norm.substr(0, semi), &dest, IsoReader::ReadMode::Data);

  return false;
}

bool psxFs_LoadExecutableHeader(const char* path, PSX_EXE_HEADER& dest)
{
  std::vector<u8> data;
  if (!psxFs_LoadFile(path, data) || data.size() < 16 + sizeof(EXEC_DESCRIPTOR))
    return false;
  std::memcpy(&dest, data.data(), sizeof(PSX_EXE_HEADER));
  return true;
}

// -----------------------------------------------------------------------------
// DuckStation BIOS::HLE API
// -----------------------------------------------------------------------------

namespace BIOS::HLE {

bool IsActive()
{
  return s_active;
}

void SetActive(bool active)
{
  s_active = active;
}

const ImageInfo* GetImageInfo()
{
  return &s_hle_info;
}

Image CreateStubImage()
{
  Image img;
  img.info = &s_hle_info;
  img.hash = {};
  img.data.resize(Bus::BIOS_SIZE);
  std::memset(img.data.data(), 0, Bus::BIOS_SIZE);

  // Reset vector at 0xBFC00000 -> `break 0x80004` (triggers psxBiosInitFull + psxBiosLoadExecCdrom)
  const u32 reset_brk = Mips::Encoder::brk(0x80000u | 4u);
  const u32 exc_brk = Mips::Encoder::brk(0x80000u | 6u);
  std::memcpy(&img.data[0x0000], &reset_brk, sizeof(u32));
  std::memcpy(&img.data[0x0180], &exc_brk, sizeof(u32));

  return img;
}

void Reset()
{
  s_cached_system_cnf.clear();
  s_in_softcall = false;
}

bool DoState(StateWrapper& sw)
{
  sw.Do(&s_active);
  // psxhlebios stores its HleState inside g_bus.bios (PSX_ROM_START + ROM_HLE_STATE)
  // and kernel tables in g_bus.ram, both of which are already saved by Bus::DoState().
  return !sw.HasError();
}

bool HandleBreak(u32 /*cause_bits*/, u32 epc, u32 instruction_bits, CPU::Registers& /*regs*/)
{
  if (!s_active)
    return false;

  const u32 code = (instruction_bits >> 6) & 0xFFFFFu;
  if ((code & 0xFFF00u) != 0x80000u)
    return false;

  const u32 id = code & 0xFFu;
  if (id == 4)
  {
    HLE_ALOGI("psxBiosInitFull + psxBiosLoadExecCdrom");
    psxBiosInitFull();
    if (CDROM::HasMedia())
    {
      psxBiosLoadExecCdrom();
      HLE_ALOGI("Booted via psxhlebios -> PC=0x%08X SP=0x%08X", CPU::g_state.npc, CPU::g_state.regs.sp);
    }
    else
    {
      HLE_ALOGI("No media loaded; HLE idle");
    }
    return true;
  }

  if (id == 7)
  {
    if (s_in_softcall)
      fastjmp_jmp(&s_softcall_jmp, 1);
    return true;
  }

  const int handled = HleDispatchCall(epc);
  if (handled == 0)
  {
    // HleDispatchCall returned 0 (trampoline fallthrough); advance past break if needed
    CPU::SetPC(epc + 4);
  }
  else
  {
    CPU::SetPC(CPU::g_state.npc);
  }
  return true;
}

} // namespace BIOS::HLE
