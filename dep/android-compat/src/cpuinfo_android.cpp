#include <cpuinfo.h>

#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <mutex>
#include <unistd.h>

namespace {
std::once_flag g_init_once;
cpuinfo_cache g_l1i_cache{};
cpuinfo_cache g_l1d_cache{};
cpuinfo_cache g_l2_cache{};
cpuinfo_package g_package{};

uint32_t ReadCacheLineSize()
{
  long l1d = sysconf(_SC_LEVEL1_DCACHE_LINESIZE);
  long l1i = sysconf(_SC_LEVEL1_ICACHE_LINESIZE);
  uint32_t line_size = 0;
  if (l1d > 0)
    line_size = static_cast<uint32_t>(l1d);
  if (l1i > 0 && static_cast<uint32_t>(l1i) > line_size)
    line_size = static_cast<uint32_t>(l1i);

  for (int index = 0; index < 8; index++)
  {
    char path[128];
    std::snprintf(path, sizeof(path), "/sys/devices/system/cpu/cpu0/cache/index%d/coherency_line_size", index);
    FILE* fp = std::fopen(path, "rb");
    if (!fp)
      break;
    char buf[32]{};
    const size_t n = std::fread(buf, 1, sizeof(buf) - 1, fp);
    std::fclose(fp);
    if (n > 0)
    {
      const int val = std::atoi(buf);
      if (val > 0 && static_cast<uint32_t>(val) > line_size)
        line_size = static_cast<uint32_t>(val);
    }
  }

  return line_size > 0 ? line_size : 64u;
}

void InitCpuInfo()
{
  long nprocs = sysconf(_SC_NPROCESSORS_CONF);
  if (nprocs <= 0)
    nprocs = sysconf(_SC_NPROCESSORS_ONLN);
  if (nprocs <= 0)
    nprocs = 1;

  const uint32_t line_size = ReadCacheLineSize();
  g_l1i_cache.line_size = line_size;
  g_l1i_cache.processor_count = static_cast<uint32_t>(nprocs);
  g_l1d_cache.line_size = line_size;
  g_l1d_cache.processor_count = static_cast<uint32_t>(nprocs);
  g_l2_cache.line_size = line_size;
  g_l2_cache.processor_count = static_cast<uint32_t>(nprocs);

  std::snprintf(g_package.name, sizeof(g_package.name), "Android ARM64");
  g_package.processor_count = static_cast<uint32_t>(nprocs);
  g_package.core_count = static_cast<uint32_t>(nprocs);
  g_package.cluster_count = 1;
}
} // namespace

extern "C" {

bool cpuinfo_initialize(void)
{
  std::call_once(g_init_once, InitCpuInfo);
  return true;
}

void cpuinfo_deinitialize(void)
{
}

uint32_t cpuinfo_get_l1i_caches_count(void)
{
  return 1;
}

uint32_t cpuinfo_get_l1d_caches_count(void)
{
  return 1;
}

uint32_t cpuinfo_get_l2_caches_count(void)
{
  return 1;
}

const struct cpuinfo_cache* cpuinfo_get_l1i_cache(uint32_t index)
{
  return index == 0 ? &g_l1i_cache : nullptr;
}

const struct cpuinfo_cache* cpuinfo_get_l1d_cache(uint32_t index)
{
  return index == 0 ? &g_l1d_cache : nullptr;
}

const struct cpuinfo_cache* cpuinfo_get_l2_cache(uint32_t index)
{
  return index == 0 ? &g_l2_cache : nullptr;
}

const struct cpuinfo_package* cpuinfo_get_package(uint32_t index)
{
  return index == 0 ? &g_package : nullptr;
}

} // extern "C"
