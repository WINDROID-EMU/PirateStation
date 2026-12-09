// SPDX-FileCopyrightText: 2019-2026 Connor McLaughlin <stenzek@gmail.com>
// SPDX-License-Identifier: CC-BY-NC-ND-4.0

#include "android_host.h"
#include "netplay_session.h"

#include "core/achievements.h"
#include "core/achievements_private.h"
#include "core/analog_controller.h"
#include "core/bus.h"
#include "core/cheats.h"
#include "core/controller.h"
#include "core/core.h"
#include "core/core_private.h"
#include "core/cpu_core.h"
#include "core/fullscreenui.h"
#include "core/fullscreenui_widgets.h"
#include "core/game_list.h"
#include "core/gpu_backend.h"
#include "core/host.h"
#include "core/pad.h"
#include "core/performance_counters.h"
#include "core/settings.h"
#include "core/system.h"
#include "core/system_private.h"
#include "core/video_presenter.h"
#include "core/video_thread.h"
#include "core/video_thread_private.h"

#include "util/audio_stream.h"
#include "util/http_downloader.h"
#include "util/imgui_manager.h"
#include "util/ini_settings_interface.h"
#include "util/input_manager.h"
#include "util/input_manager_private.h"
#include "util/translation.h"
#include "util/window_info.h"

#include "common/assert.h"
#include "common/crash_handler.h"
#include "common/error.h"
#include "common/file_system.h"
#include "common/layered_settings_interface.h"
#include "common/log.h"
#include "common/path.h"
#include "common/progress_callback.h"
#include "common/settings_interface.h"

#include <rc_api_runtime.h>
#include <rc_api_user.h>
#include <rc_client.h>
#include <unordered_set>
#include "common/string_util.h"
#include "common/threading.h"
#include "common/time_helpers.h"
#include "common/timer.h"

#include <android/log.h>
#include <android/native_window.h>

#include <rc_client.h>

#include <atomic>
#include <chrono>
#include <cmath>
#include <condition_variable>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <ctime>
#include <deque>
#include <mutex>
#include <optional>
#include <thread>

LOG_CHANNEL(Host);

namespace AndroidHost {

namespace {

constexpr const char* LOG_TAG = "DuckStation";

std::string JsonEscape(std::string_view str)
{
  std::string out;
  out.reserve(str.size() + 8);
  for (const char c : str)
  {
    switch (c)
    {
      case '"':
        out.append("\\\"");
        break;
      case '\\':
        out.append("\\\\");
        break;
      case '\b':
        out.append("\\b");
        break;
      case '\f':
        out.append("\\f");
        break;
      case '\n':
        out.append("\\n");
        break;
      case '\r':
        out.append("\\r");
        break;
      case '\t':
        out.append("\\t");
        break;
      default:
      {
        if (static_cast<unsigned char>(c) < 0x20)
        {
          char buf[8];
          std::snprintf(buf, sizeof(buf), "\\u%04x", static_cast<unsigned>(static_cast<unsigned char>(c)));
          out.append(buf);
        }
        else
        {
          out.push_back(c);
        }
        break;
      }
    }
  }
  return out;
}

std::string AchievementNotificationToJSON(std::string_view title, std::string_view message,
                                          std::string_view badge_url)
{
  std::string json;
  json.reserve(title.size() + message.size() + badge_url.size() + 64);
  json.append("{\"title\":\"");
  json.append(JsonEscape(title));
  json.append("\",\"message\":\"");
  json.append(JsonEscape(message));
  json.append("\",\"badge_url\":\"");
  json.append(JsonEscape(badge_url));
  json.append("\"}");
  return json;
}

struct State
{
  std::mutex core_thread_mutex;
  std::condition_variable core_thread_cv;
  std::deque<MoveOnlyFunction<void()>> core_thread_events;
  std::thread core_thread;
  Threading::ThreadHandle core_thread_handle;
  std::atomic_bool initialized{false};
  std::atomic_bool shutdown_requested{false};

  // Full debug logging ("Debug total" in the settings UI).
  std::mutex debug_mutex;
  bool debug_log_enabled = false;
  std::string debug_log_path;

  std::mutex surface_mutex;
  ANativeWindow* window = nullptr;
  int surface_width = 0;
  int surface_height = 0;

  AudioBackend audio_backend = AudioBackend::Cubeb;
  GPURenderer gpu_renderer = GPURenderer::HardwareOpenGL;

  int resolution_scale = 1;
  int texture_filter_index = 0;
  bool pgxp = false;
  bool widescreen_hack = false;
  int aspect_ratio_index = 0;
  bool true_color = true;
  bool show_fps = false;
  bool show_speed = false;
  int msaa_mode = 0;
  int downsample_mode = 0;
  int audio_volume = 100;
  bool audio_muted = false;
  bool fast_boot = false;
  bool analog_controller = true;
  int bios_mode = 0;
  int console_region = 0;
  int cpu_mode = 2;
  int memcard1_type = 2;
  int memcard2_type = 0;

  bool enable_texture_replacements = false;
  bool enable_vram_write_replacements = false;
  bool preload_textures = false;
  bool dump_textures = false;
  bool dump_vram_writes = false;
  bool enable_texture_cache = true;
  std::string textures_dir;

  // RetroAchievements. The settings values are mirrored here so the UI can read them before core initialization.
  std::mutex achievements_mutex;
  bool achievements_enabled = false;
  bool achievements_hardcore_mode = false;
  bool achievements_notifications = true;
  bool achievements_leaderboard_notifications = true;
  bool achievements_sound_effects = true;
  bool achievements_login_in_progress = false;
  std::string achievements_login_error;

  // Notifications can be queued from the core thread while holding the achievements lock, so keep a separate mutex.
  std::mutex achievement_notifications_mutex;
  std::vector<std::string> achievement_notifications;
};

State s_state;

void QueueAchievementNotification(std::string_view title, std::string_view message, std::string_view badge_url)
{
  std::lock_guard lock(s_state.achievement_notifications_mutex);
  if (s_state.achievement_notifications.size() >= 64)
    s_state.achievement_notifications.erase(s_state.achievement_notifications.begin());
  s_state.achievement_notifications.push_back(AchievementNotificationToJSON(title, message, badge_url));
}

void CoreThreadMain()
{
  s_state.core_thread_handle = Threading::ThreadHandle::GetForCallingThread();

  Error error;
  if (!Core::CoreThreadInitialize(&error))
  {
    __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, "CoreThreadInitialize failed: %s",
                        error.GetDescription().c_str());
    s_state.core_thread_handle = {};
    return;
  }

  while (!s_state.shutdown_requested.load(std::memory_order_acquire))
  {
    Host::PumpMessagesOnCoreThread(0);

    if (System::IsRunning())
    {
      System::Execute();
      continue;
    }

    // Keep HTTP requests (RetroAchievements login/game data) and achievements state ticking while the UI is idle.
    Core::IdleUpdate();

    if (!VideoThread::IsUsingThread() && VideoThread::IsRunningIdle())
    {
      VideoThread::DoRunIdle();
      continue;
    }

    std::unique_lock lock(s_state.core_thread_mutex);
    if (s_state.core_thread_events.empty() && !s_state.shutdown_requested.load(std::memory_order_acquire) &&
        !System::IsRunning())
    {
      s_state.core_thread_cv.wait_for(lock, std::chrono::milliseconds(16));
    }
  }

  if (System::IsValid())
    System::ShutdownSystem(false);

  Host::PumpMessagesOnCoreThread(0);
  Core::CoreThreadShutdown();
  s_state.core_thread_handle = {};
}

void WriteDebugLogSettings(SettingsInterface* si);

void ApplyDefaultSettings()
{
  const auto lock = Core::GetSettingsLock();
  SettingsInterface* si = Core::GetBaseSettingsLayer();
  if (!si)
    return;

  si->SetStringValue(Settings::GPU_SECTION_NAME, "Renderer", Settings::GetRendererName(s_state.gpu_renderer));
  si->SetIntValue(Settings::GPU_SECTION_NAME, "ResolutionScale", s_state.resolution_scale);
  static constexpr const char* TEXTURE_FILTERS[] = {"Nearest", "Bilinear", "SharpBilinear", "xBR"};
  const int tf_idx = std::clamp(s_state.texture_filter_index, 0, 3);
  si->SetStringValue(Settings::GPU_SECTION_NAME, "TextureFilter", TEXTURE_FILTERS[tf_idx]);
  si->SetBoolValue(Settings::GPU_SECTION_NAME, "PGXPEnable", s_state.pgxp);
  si->SetBoolValue(Settings::GPU_SECTION_NAME, "WidescreenHack", s_state.widescreen_hack);
  si->SetBoolValue(Settings::GPU_SECTION_NAME, "TrueColor", s_state.true_color);

  static constexpr int MSAA_SAMPLES[] = {1, 2, 4, 8, 2, 4, 8};
  static constexpr bool MSAA_SSAA[] = {false, false, false, false, true, true, true};
  static constexpr const char* DOWNSAMPLE_MODES[] = {"Disabled", "Box", "Adaptive"};
  const int msaa_idx = std::clamp(s_state.msaa_mode, 0, 6);
  const int ds_idx = std::clamp(s_state.downsample_mode, 0, 2);
  si->SetIntValue(Settings::GPU_SECTION_NAME, "Multisamples", MSAA_SAMPLES[msaa_idx]);
  si->SetBoolValue(Settings::GPU_SECTION_NAME, "PerSampleShading", MSAA_SSAA[msaa_idx]);
  si->SetStringValue(Settings::GPU_SECTION_NAME, "DownsampleMode", DOWNSAMPLE_MODES[ds_idx]);

  static constexpr const char* ASPECT_RATIOS[] = {"Auto (Game Native)", "4:3", "16:9", "Stretch To Fill"};
  const int ar_idx = std::clamp(s_state.aspect_ratio_index, 0, 3);
  si->SetStringValue(Settings::DISPLAY_SECTION_NAME, "AspectRatio", ASPECT_RATIOS[ar_idx]);
  si->SetBoolValue(Settings::DISPLAY_SECTION_NAME, "ShowFPS", s_state.show_fps);
  si->SetBoolValue(Settings::DISPLAY_SECTION_NAME, "ShowSpeed", s_state.show_speed);

  si->SetStringValue(Settings::AUDIO_SECTION_NAME, "Backend", AudioStream::GetBackendName(s_state.audio_backend));
  si->SetIntValue(Settings::AUDIO_SECTION_NAME, "OutputVolume", std::clamp(s_state.audio_volume, 0, 100));
  si->SetBoolValue(Settings::AUDIO_SECTION_NAME, "OutputMuted", s_state.audio_muted);
  si->SetIntValue(Settings::AUDIO_SECTION_NAME, "BufferMS", 120);

  const ControllerType ctrl_type = s_state.analog_controller ? ControllerType::AnalogController : ControllerType::DigitalController;
  si->SetStringValue(Controller::GetSettingsSection(0).c_str(), "Type",
                     Controller::GetControllerInfo(ctrl_type).name);
  si->SetStringValue(Controller::GetSettingsSection(1).c_str(), "Type",
                     Controller::GetControllerInfo(ControllerType::None).name);

  si->SetStringValue(Settings::CONSOLE_SECTION_NAME, "Region",
                     Settings::GetConsoleRegionName(static_cast<ConsoleRegion>(s_state.console_region)));
  si->SetStringValue(Settings::CPU_SECTION_NAME, "ExecutionMode",
                     Settings::GetCPUExecutionModeName(static_cast<CPUExecutionMode>(s_state.cpu_mode)));
  si->SetStringValue(Settings::MEMORY_CARDS_SECTION_NAME, "Card1Type",
                     Settings::GetMemoryCardTypeName(static_cast<MemoryCardType>(s_state.memcard1_type)));
  si->SetStringValue(Settings::MEMORY_CARDS_SECTION_NAME, "Card2Type",
                     Settings::GetMemoryCardTypeName(static_cast<MemoryCardType>(s_state.memcard2_type)));
  si->SetStringValue(Settings::CONTROLLER_PORTS_SECTION_NAME, "MultitapMode",
                     Settings::GetMultitapModeName(MultitapMode::Disabled));
  si->SetBoolValue(Settings::BIOS_SECTION_NAME, "PatchFastBoot", s_state.fast_boot);
  si->SetStringValue(Settings::BIOS_SECTION_NAME, "Mode",
                     s_state.bios_mode == 1 ? "External" : (s_state.bios_mode == 2 ? "HLE" : "Auto"));

  si->SetBoolValue(Settings::TEXTURE_REPLACEMENTS_SECTION_NAME, "EnableTextureReplacements",
                   s_state.enable_texture_replacements);
  si->SetBoolValue(Settings::TEXTURE_REPLACEMENTS_SECTION_NAME, "EnableVRAMWriteReplacements",
                   s_state.enable_vram_write_replacements);
  si->SetBoolValue(Settings::TEXTURE_REPLACEMENTS_SECTION_NAME, "PreloadTextures", s_state.preload_textures);
  si->SetBoolValue(Settings::TEXTURE_REPLACEMENTS_SECTION_NAME, "DumpTextures", s_state.dump_textures);
  si->SetBoolValue(Settings::TEXTURE_REPLACEMENTS_SECTION_NAME, "DumpVRAMWrites", s_state.dump_vram_writes);
  if (!s_state.textures_dir.empty())
  {
    si->SetStringValue(EmuFolders::CONFIG_SECTION_NAME, "Textures", s_state.textures_dir.c_str());
    EmuFolders::Textures = s_state.textures_dir;
    EmuFolders::EnsureFoldersExist();
  }
  si->SetBoolValue(Settings::LOGGING_SECTION_NAME, "LogToConsole", true);
  WriteDebugLogSettings(si);
}

void WriteDebugLogSettings(SettingsInterface* si)
{
  const std::lock_guard lock(s_state.debug_mutex);
  const bool enabled = s_state.debug_log_enabled && !s_state.debug_log_path.empty();

  // Trace includes every level. In release builds DEBUG_LOG/TRACE_LOG are compiled out, so this effectively
  // captures everything up to Dev, which is the most the binary can emit.
  si->SetStringValue(Settings::LOGGING_SECTION_NAME, "LogLevel",
                     Settings::GetLogLevelName(enabled ? Log::Level::Trace : Log::Level::Info));
  si->SetBoolValue(Settings::LOGGING_SECTION_NAME, "LogToFile", enabled);
  si->SetBoolValue(Settings::LOGGING_SECTION_NAME, "LogFileTimestamps", true);
  si->SetStringValue(Settings::LOGGING_SECTION_NAME, "LogFilePath", enabled ? s_state.debug_log_path.c_str() : "");
}

} // namespace

bool Initialize(const std::string& data_dir)
{
  if (s_state.initialized.load(std::memory_order_acquire))
    return true;

  CrashHandler::Install(&Bus::CleanupMemoryMap);

  Error error;
  if (!Core::PerformEarlyHardwareChecks(&error))
  {
    __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, "PerformEarlyHardwareChecks failed: %s",
                        error.GetDescription().c_str());
    return false;
  }

  EmuFolders::AppRoot = data_dir;
  EmuFolders::DataRoot = data_dir;
  EmuFolders::Resources = Path::Combine(data_dir, "resources");
  EmuFolders::SetDefaults();
  EmuFolders::EnsureFoldersExist();

  const std::string settings_path = Path::Combine(data_dir, "settings.ini");
  if (!Core::InitializeBaseSettingsLayer(settings_path, &error))
  {
    __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, "InitializeBaseSettingsLayer failed: %s",
                        error.GetDescription().c_str());
    return false;
  }

  ApplyDefaultSettings();
  Core::SaveBaseSettingsLayer(&error);

  if (!Core::ProcessStartup(&error))
  {
    __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, "ProcessStartup failed: %s", error.GetDescription().c_str());
    return false;
  }

  s_state.shutdown_requested.store(false, std::memory_order_release);
  s_state.core_thread = std::thread(CoreThreadMain);
  s_state.initialized.store(true, std::memory_order_release);
  __android_log_print(ANDROID_LOG_INFO, LOG_TAG, "Initialized DuckStation Android host in %s", data_dir.c_str());
  return true;
}

void Shutdown()
{
  if (!s_state.initialized.exchange(false, std::memory_order_acq_rel))
    return;

  s_state.shutdown_requested.store(true, std::memory_order_release);
  s_state.core_thread_cv.notify_all();

  if (s_state.core_thread.joinable())
    s_state.core_thread.join();

  {
    std::lock_guard lock(s_state.surface_mutex);
    if (s_state.window)
    {
      ANativeWindow_release(s_state.window);
      s_state.window = nullptr;
    }
    s_state.surface_width = 0;
    s_state.surface_height = 0;
  }

  Core::ProcessShutdown();
  __android_log_print(ANDROID_LOG_INFO, LOG_TAG, "DuckStation Android host shut down");
}

void SetSurface(ANativeWindow* window, int width, int height)
{
  bool window_changed = false;
  {
    std::lock_guard lock(s_state.surface_mutex);
    window_changed = (s_state.window != window);
    if (s_state.window == window)
    {
      if (window)
        ANativeWindow_release(window);
    }
    else
    {
      if (s_state.window)
        ANativeWindow_release(s_state.window);
      s_state.window = window;
    }

    s_state.surface_width = width;
    s_state.surface_height = height;
  }

  if (!s_state.initialized.load(std::memory_order_acquire))
    return;

  if (!window)
  {
    // Destroy the swap chain before surfaceDestroyed() returns so the GPU thread does not
    // continue presenting to a destroyed ANativeWindow.
    struct SyncState
    {
      std::mutex mutex;
      std::condition_variable cv;
      bool done = false;
    };
    auto sync = std::make_shared<SyncState>();
    Host::RunOnCoreThread([sync]() {
      if (System::IsValid() && VideoThread::HasGPUBackend())
      {
        VideoThread::RecreateRenderWindow();
        VideoThread::RunOnThreadAndSync([]() {});
      }
      std::lock_guard lk(sync->mutex);
      sync->done = true;
      sync->cv.notify_one();
    });
    std::unique_lock lk(sync->mutex);
    sync->cv.wait_for(lk, std::chrono::milliseconds(300), [&sync]() { return sync->done; });
  }
  else if (window_changed)
  {
    Host::RunOnCoreThread([]() {
      if (System::IsValid() && VideoThread::HasGPUBackend())
      {
        VideoThread::RecreateRenderWindow();
        VideoThread::PresentCurrentFrame();
      }
    });
  }
  else
  {
    Host::RunOnCoreThread([width, height]() {
      if (System::IsValid())
      {
        VideoThread::ResizeRenderWindow(width, height, 1.0f, 60.0f);
        VideoThread::PresentCurrentFrame();
      }
    });
  }
}

bool BootFile(const std::string& path)
{
  if (!s_state.initialized.load(std::memory_order_acquire) || path.empty())
    return false;

  Host::RunOnCoreThread([path]() {
    if (System::IsValid())
      System::ShutdownSystem(false);

    SystemBootParameters params(path);
    Error error;
    const System::BootResult result = System::BootSystem(std::move(params), &error);
    if (result != System::BootResult::Success)
    {
      __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, "System::BootSystem(%s) failed: %s", path.c_str(),
                          error.GetDescription().c_str());
    }
  });
  return true;
}

void StopEmulation()
{
  if (!s_state.initialized.load(std::memory_order_acquire))
    return;

  Host::RunOnCoreThread([]() {
    if (System::IsValid())
      System::ShutdownSystem(false);
  });
}

void SetPaused(bool paused)
{
  if (!s_state.initialized.load(std::memory_order_acquire))
    return;

  Host::RunOnCoreThread([paused]() {
    if (System::IsValid())
      System::PauseSystem(paused);
  });
}

static void ApplyAxisValueToController(Controller* controller, int axis, float value)
{
  // Map axis 0..3 (LeftX, LeftY, RightX, RightY) to AnalogController half-axis bind indices.
  // Note: HalfAxis order is Left, Right, Down, Up (so Y axes map +value to Down and -value to Up).
  const u32 base = static_cast<u32>(AnalogController::Button::Count) + static_cast<u32>(axis) * 2;
  const float neg = (value < 0.0f) ? std::min(1.0f, -value) : 0.0f;
  const float pos = (value > 0.0f) ? std::min(1.0f, value) : 0.0f;
  if (axis == 1 || axis == 3)
  {
    controller->SetBindState(base, pos);
    controller->SetBindState(base + 1, neg);
  }
  else
  {
    controller->SetBindState(base, neg);
    controller->SetBindState(base + 1, pos);
  }
}

static void EnsureNetplayPlayer2Attached()
{
  if (Pad::GetController(1))
    return;

  Controller* const p1 = Pad::GetController(0);
  const ControllerType p2_type = p1 ? p1->GetType() : ControllerType::AnalogController;
  if (p2_type == ControllerType::None)
    return;

  std::unique_ptr<Controller> p2 = Controller::Create(p2_type, 1);
  if (p2)
  {
    auto lock = Core::GetSettingsLock();
    if (SettingsInterface* si = Core::GetSettingsInterface())
      p2->LoadSettings(*si, Controller::GetSettingsSection(1).c_str(), true);
    Pad::SetController(1, std::move(p2));
    __android_log_print(ANDROID_LOG_INFO, "PirateNetplay", "Attached Player 2 controller (type=%d)",
                        static_cast<int>(p2_type));
  }
}

static void ApplyResolvedNetplayPads()
{
  auto& netplay = AndroidNetplay::NetplaySession::Get();
  EnsureNetplayPlayer2Attached();

  for (int slot = 0; slot < 2; ++slot)
  {
    AndroidNetplay::NetplayPadState pad{};
    if (!netplay.GetResolvedPad(slot, &pad))
      continue;

    Controller* const controller = Pad::GetController(static_cast<u32>(slot));
    if (!controller)
      continue;

    for (u32 b = 0; b < 16; ++b)
      controller->SetBindState(b, ((pad.buttons & (1u << b)) != 0) ? 1.0f : 0.0f);

    for (int axis = 0; axis < 4; ++axis)
    {
      const float normalized = (static_cast<float>(pad.axes[static_cast<std::size_t>(axis)]) - 127.5f) / 127.5f;
      ApplyAxisValueToController(controller, axis, normalized);
    }
  }
}

void SetControllerButton(int index, int button, bool pressed)
{
  if (!s_state.initialized.load(std::memory_order_acquire) || index < 0 || button < 0)
    return;

  if (index == 0 && AndroidNetplay::NetplaySession::Get().IsActive())
  {
    AndroidNetplay::NetplaySession::Get().SetLocalButton(button, pressed);
    return;
  }

  Host::RunOnCoreThread([index, button, pressed]() {
    Controller* const controller = Pad::GetController(static_cast<u32>(index));
    if (controller)
      controller->SetBindState(static_cast<u32>(button), pressed ? 1.0f : 0.0f);
  });
}

void SetControllerAxis(int index, int axis, float value)
{
  if (!s_state.initialized.load(std::memory_order_acquire) || index < 0 || axis < 0 || axis >= 4)
    return;

  if (index == 0 && AndroidNetplay::NetplaySession::Get().IsActive())
  {
    AndroidNetplay::NetplaySession::Get().SetLocalAxis(axis, value);
    return;
  }

  Host::RunOnCoreThread([index, axis, value]() {
    Controller* const controller = Pad::GetController(static_cast<u32>(index));
    if (controller)
      ApplyAxisValueToController(controller, axis, value);
  });
}

void SetAudioBackend(int backend)
{
  switch (backend)
  {
    case 0:
      s_state.audio_backend = AudioBackend::AAudio;
      break;
    case 1:
      s_state.audio_backend = AudioBackend::Cubeb;
      break;
    default:
      s_state.audio_backend = AudioBackend::Null;
      break;
  }

  if (!s_state.initialized.load(std::memory_order_acquire))
    return;

  Core::SetBaseStringSettingValue(Settings::AUDIO_SECTION_NAME, "Backend",
                                  AudioStream::GetBackendName(s_state.audio_backend));
  Host::CommitBaseSettingChanges();
}

void SetRenderer(int renderer)
{
  switch (renderer)
  {
    case 0:
#ifdef ENABLE_OPENGL
      s_state.gpu_renderer = GPURenderer::HardwareOpenGL;
#else
      s_state.gpu_renderer = GPURenderer::Software;
#endif
      break;
    case 1:
#ifdef ENABLE_VULKAN
      s_state.gpu_renderer = GPURenderer::HardwareVulkan;
#else
      s_state.gpu_renderer = GPURenderer::Software;
#endif
      break;
    default:
      s_state.gpu_renderer = GPURenderer::Software;
      break;
  }

  if (!s_state.initialized.load(std::memory_order_acquire))
    return;

  Core::SetBaseStringSettingValue(Settings::GPU_SECTION_NAME, "Renderer",
                                  Settings::GetRendererName(s_state.gpu_renderer));
  Host::CommitBaseSettingChanges();
}

void Reset()
{
  if (!s_state.initialized.load(std::memory_order_acquire))
    return;

  Host::RunOnCoreThread([]() {
    if (System::IsValid())
      System::ResetSystem();
  });
}

void SaveState(int slot)
{
  if (!s_state.initialized.load(std::memory_order_acquire))
    return;

  Host::RunOnCoreThread([slot]() {
    if (System::IsValid())
      System::SaveStateToSlot(false, slot);
  });
}

void LoadState(int slot)
{
  if (!s_state.initialized.load(std::memory_order_acquire))
    return;

  Host::RunOnCoreThread([slot]() {
    if (System::IsValid())
      System::LoadStateFromSlot(false, slot);
  });
}

void UndoLoadState()
{
  if (!s_state.initialized.load(std::memory_order_acquire))
    return;

  Host::RunOnCoreThread([]() {
    if (System::IsValid())
      System::UndoLoadState();
  });
}

void SetFastForward(bool enabled)
{
  if (!s_state.initialized.load(std::memory_order_acquire))
    return;

  Host::RunOnCoreThread([enabled]() {
    if (System::IsValid())
      System::SetFastForwardEnabled(enabled);
  });
}

bool IsFastForwardEnabled()
{
  return s_state.initialized.load(std::memory_order_acquire) && System::IsValid() && System::IsFastForwardEnabled();
}

void SaveScreenshot()
{
  if (!s_state.initialized.load(std::memory_order_acquire))
    return;

  Host::RunOnCoreThread([]() {
    if (System::IsValid())
      System::SaveScreenshot({}, nullptr, nullptr);
  });
}

void SwitchDisc(bool next)
{
  if (!s_state.initialized.load(std::memory_order_acquire))
    return;

  Host::RunOnCoreThread([next]() {
    if (!System::IsValid())
      return;
    if (next)
      System::SwitchToNextDisc(true);
    else
      System::SwitchToPreviousDisc(true);
  });
}

void ToggleFullscreenPauseMenu()
{
  if (!s_state.initialized.load(std::memory_order_acquire))
    return;

  Host::RunOnCoreThread([]() { FullscreenUI::TogglePauseMenu(); });
}

void ApplyGraphicsSettings(int resolution_scale, int texture_filter_index, bool pgxp, bool widescreen_hack,
                           int aspect_ratio_index, bool true_color, bool show_fps, bool show_speed,
                           int msaa_mode, int downsample_mode)
{
  s_state.resolution_scale = resolution_scale;
  s_state.texture_filter_index = texture_filter_index;
  s_state.pgxp = pgxp;
  s_state.widescreen_hack = widescreen_hack;
  s_state.aspect_ratio_index = aspect_ratio_index;
  s_state.true_color = true_color;
  s_state.show_fps = show_fps;
  s_state.show_speed = show_speed;
  s_state.msaa_mode = std::clamp(msaa_mode, 0, 6);
  s_state.downsample_mode = std::clamp(downsample_mode, 0, 2);

  if (!s_state.initialized.load(std::memory_order_acquire))
    return;

  static constexpr const char* TEXTURE_FILTERS[] = {"Nearest", "Bilinear", "SharpBilinear", "xBR"};
  static constexpr const char* ASPECT_RATIOS[] = {"Auto (Game Native)", "4:3", "16:9", "Stretch To Fill"};
  static constexpr int MSAA_SAMPLES[] = {1, 2, 4, 8, 2, 4, 8};
  static constexpr bool MSAA_SSAA[] = {false, false, false, false, true, true, true};
  static constexpr const char* DOWNSAMPLE_MODES[] = {"Disabled", "Box", "Adaptive"};
  const int tf_idx = std::clamp(texture_filter_index, 0, 3);
  const int ar_idx = std::clamp(aspect_ratio_index, 0, 3);

  Core::SetBaseIntSettingValue(Settings::GPU_SECTION_NAME, "ResolutionScale", resolution_scale);
  Core::SetBaseStringSettingValue(Settings::GPU_SECTION_NAME, "TextureFilter", TEXTURE_FILTERS[tf_idx]);
  Core::SetBaseBoolSettingValue(Settings::GPU_SECTION_NAME, "PGXPEnable", pgxp);
  Core::SetBaseBoolSettingValue(Settings::GPU_SECTION_NAME, "WidescreenHack", widescreen_hack);
  Core::SetBaseBoolSettingValue(Settings::GPU_SECTION_NAME, "TrueColor", true_color);
  Core::SetBaseIntSettingValue(Settings::GPU_SECTION_NAME, "Multisamples", MSAA_SAMPLES[s_state.msaa_mode]);
  Core::SetBaseBoolSettingValue(Settings::GPU_SECTION_NAME, "PerSampleShading", MSAA_SSAA[s_state.msaa_mode]);
  Core::SetBaseStringSettingValue(Settings::GPU_SECTION_NAME, "DownsampleMode",
                                  DOWNSAMPLE_MODES[s_state.downsample_mode]);
  Core::SetBaseStringSettingValue(Settings::DISPLAY_SECTION_NAME, "AspectRatio", ASPECT_RATIOS[ar_idx]);
  Core::SetBaseBoolSettingValue(Settings::DISPLAY_SECTION_NAME, "ShowFPS", show_fps);
  Core::SetBaseBoolSettingValue(Settings::DISPLAY_SECTION_NAME, "ShowSpeed", show_speed);
  Host::CommitBaseSettingChanges();

  Host::RunOnCoreThread([]() {
    if (System::IsValid())
      System::ApplySettings(true);
  });
}

void ApplyAudioSettings(int volume, bool muted)
{
  s_state.audio_volume = std::clamp(volume, 0, 100);
  s_state.audio_muted = muted;

  if (!s_state.initialized.load(std::memory_order_acquire))
    return;

  Core::SetBaseIntSettingValue(Settings::AUDIO_SECTION_NAME, "OutputVolume", s_state.audio_volume);
  Core::SetBaseBoolSettingValue(Settings::AUDIO_SECTION_NAME, "OutputMuted", s_state.audio_muted);
  Host::CommitBaseSettingChanges();

  Host::RunOnCoreThread([]() {
    if (System::IsValid())
      System::ApplySettings(true);
  });
}

static const char* GetBiosModeString(int bios_mode)
{
  switch (bios_mode)
  {
    case 1:
      return "External";
    case 2:
      return "HLE";
    case 0:
    default:
      return "Auto";
  }
}

void ApplySystemSettings(bool fast_boot, bool analog_controller, int bios_mode)
{
  s_state.fast_boot = fast_boot;
  s_state.analog_controller = analog_controller;
  s_state.bios_mode = bios_mode;

  if (!s_state.initialized.load(std::memory_order_acquire))
    return;

  const ControllerType ctrl_type = analog_controller ? ControllerType::AnalogController : ControllerType::DigitalController;
  Core::SetBaseBoolSettingValue(Settings::BIOS_SECTION_NAME, "PatchFastBoot", fast_boot);
  Core::SetBaseStringSettingValue(Settings::BIOS_SECTION_NAME, "Mode", GetBiosModeString(bios_mode));
  Core::SetBaseStringSettingValue(Controller::GetSettingsSection(0).c_str(), "Type",
                                  Controller::GetControllerInfo(ctrl_type).name);
  Host::CommitBaseSettingChanges();

  Host::RunOnCoreThread([]() {
    if (System::IsValid())
      System::ApplySettings(true);
  });
}

bool BootBIOS()
{
  if (!s_state.initialized.load(std::memory_order_acquire))
    return false;

  Host::RunOnCoreThread([]() {
    if (System::IsValid())
      System::ShutdownSystem(false);

    SystemBootParameters params;
    Error error;
    const System::BootResult result = System::BootSystem(std::move(params), &error);
    if (result != System::BootResult::Success)
    {
      __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, "System::BootSystem(BIOS) failed: %s",
                          error.GetDescription().c_str());
    }
  });
  return true;
}

void SetTurbo(bool enabled)
{
  if (!s_state.initialized.load(std::memory_order_acquire))
    return;

  Host::RunOnCoreThread([enabled]() {
    if (System::IsValid())
      System::SetTurboEnabled(enabled);
  });
}

void ToggleCheatsMenu()
{
  if (!s_state.initialized.load(std::memory_order_acquire))
    return;

  Host::RunOnCoreThread([]() { FullscreenUI::ToggleCheatsMenu(); });
}

namespace {
template<typename F>
void ModifyGameCheatSettings(F&& fn)
{
  std::string path_to_reload;
  {
    auto lock = Core::GetSettingsLock();
    if (SettingsInterface* game_si = Core::GetGameSettingsLayer())
    {
      fn(game_si);
      Error error;
      static_cast<INISettingsInterface*>(game_si)->Save(&error, Settings::GetSectionSaveOrder());
    }
    else if (System::IsValid() && !System::GetGameSerial().empty())
    {
      const std::string path = System::GetGameSettingsPath(System::GetGameSerial(), false);
      INISettingsInterface ini(path);
      ini.Load();
      fn(&ini);
      Error error;
      if (ini.Save(&error, Settings::GetSectionSaveOrder()))
        path_to_reload = path;
    }
  }

  Host::RunOnCoreThread([path_to_reload = std::move(path_to_reload)]() {
    if (!System::IsValid())
      return;
    if (!path_to_reload.empty())
      System::ReloadSettingsForPath(path_to_reload);
    else
      Cheats::ReloadCheats(false, true, false, true, true);
  });
}

std::string SanitizeCheatField(std::string_view sv)
{
  std::string out(sv);
  for (char& c : out)
  {
    if (c == '\t' || c == '\n' || c == '\r' || c == '\x1f')
      c = ' ';
  }
  return out;
}
} // namespace

bool IsCheatsEnabled()
{
  if (!s_state.initialized.load(std::memory_order_acquire))
    return false;

  auto lock = Core::GetSettingsLock();
  const SettingsInterface* sif = Core::GetGameSettingsLayer();
  return sif && sif->GetBoolValue(Cheats::CHEATS_CONFIG_SECTION, "EnableCheats", false);
}

void SetCheatsEnabled(bool enabled)
{
  if (!s_state.initialized.load(std::memory_order_acquire))
    return;

  ModifyGameCheatSettings([enabled](SettingsInterface* target) {
    if (enabled)
      target->SetBoolValue(Cheats::CHEATS_CONFIG_SECTION, "EnableCheats", true);
    else
      target->DeleteValue(Cheats::CHEATS_CONFIG_SECTION, "EnableCheats");
  });
}

std::vector<std::string> GetCheatList()
{
  std::vector<std::string> result;
  if (!s_state.initialized.load(std::memory_order_acquire) || !System::IsValid())
    return result;

  const std::string& serial = System::GetGameSerial();
  const GameHash raw_hash = System::GetGameHash();
  const std::optional<GameHash> hash = (raw_hash != 0) ? std::optional<GameHash>(raw_hash) : std::nullopt;
  const Cheats::CodeInfoList codes = Cheats::GetCodeInfoList(serial, hash, true, true, false);

  std::vector<std::string> enabled_list;
  {
    auto lock = Core::GetSettingsLock();
    if (const SettingsInterface* sif = Core::GetGameSettingsLayer())
      enabled_list = sif->GetStringList(Cheats::CHEATS_CONFIG_SECTION, Cheats::PATCH_ENABLE_CONFIG_KEY);
  }

  result.reserve(codes.size());
  for (const Cheats::CodeInfo& ci : codes)
  {
    const bool enabled = std::find(enabled_list.begin(), enabled_list.end(), ci.name) != enabled_list.end();
    u32 selected_option = 0;
    if (enabled && ci.HasOptionChoices())
    {
      auto lock = Core::GetSettingsLock();
      if (const SettingsInterface* sif = Core::GetGameSettingsLayer())
        selected_option = sif->GetUIntValue(Cheats::CHEATS_CONFIG_SECTION, ci.name.c_str(), ci.options.front().second);
    }

    std::string options_str;
    if (ci.HasOptionChoices())
    {
      for (size_t i = 0; i < ci.options.size(); i++)
      {
        if (i > 0)
          options_str.push_back('\x1f');
        options_str += SanitizeCheatField(ci.options[i].first);
        options_str.push_back('=');
        options_str += std::to_string(ci.options[i].second);
      }
    }

    std::string line = SanitizeCheatField(ci.name);
    line.push_back('\t');
    line += SanitizeCheatField(ci.GetNamePart());
    line.push_back('\t');
    line += SanitizeCheatField(ci.GetNameParentPart());
    line.push_back('\t');
    line += SanitizeCheatField(ci.description);
    line.push_back('\t');
    line += (enabled ? "1" : "0");
    line.push_back('\t');
    line += std::to_string(selected_option);
    line.push_back('\t');
    line += options_str;
    result.push_back(std::move(line));
  }

  return result;
}

void SetCheatEnabled(const std::string& name, bool enabled, int option_value)
{
  if (!s_state.initialized.load(std::memory_order_acquire))
    return;

  ModifyGameCheatSettings([&name, enabled, option_value](SettingsInterface* target) {
    if (enabled)
    {
      target->AddToStringList(Cheats::CHEATS_CONFIG_SECTION, Cheats::PATCH_ENABLE_CONFIG_KEY, name.c_str());
      if (option_value >= 0)
        target->SetUIntValue(Cheats::CHEATS_CONFIG_SECTION, name.c_str(), static_cast<u32>(option_value));
    }
    else
    {
      target->RemoveFromStringList(Cheats::CHEATS_CONFIG_SECTION, Cheats::PATCH_ENABLE_CONFIG_KEY, name.c_str());
    }
  });
}

void ApplyConsoleSettings(int region_index, int cpu_mode_index, int memcard1_type, int memcard2_type)
{
  s_state.console_region = region_index;
  s_state.cpu_mode = cpu_mode_index;
  s_state.memcard1_type = memcard1_type;
  s_state.memcard2_type = memcard2_type;

  if (!s_state.initialized.load(std::memory_order_acquire))
    return;

  Core::SetBaseStringSettingValue(Settings::CONSOLE_SECTION_NAME, "Region",
                                  Settings::GetConsoleRegionName(static_cast<ConsoleRegion>(region_index)));
  Core::SetBaseStringSettingValue(Settings::CPU_SECTION_NAME, "ExecutionMode",
                                  Settings::GetCPUExecutionModeName(static_cast<CPUExecutionMode>(cpu_mode_index)));
  Core::SetBaseStringSettingValue(Settings::MEMORY_CARDS_SECTION_NAME, "Card1Type",
                                  Settings::GetMemoryCardTypeName(static_cast<MemoryCardType>(memcard1_type)));
  Core::SetBaseStringSettingValue(Settings::MEMORY_CARDS_SECTION_NAME, "Card2Type",
                                  Settings::GetMemoryCardTypeName(static_cast<MemoryCardType>(memcard2_type)));
  Host::CommitBaseSettingChanges();

  Host::RunOnCoreThread([]() {
    if (System::IsValid())
      System::ApplySettings(true);
  });
}

std::vector<std::string> ScanGameDirectories(const std::vector<std::string>& dirs, bool invalidate_cache)
{
  std::vector<std::string> results;
  if (!s_state.initialized.load(std::memory_order_acquire))
    return results;

  GameList::ScanDirectoryList scan_dirs;
  for (const std::string& dir : dirs)
  {
    if (!dir.empty())
      scan_dirs.directories.emplace_back(dir, true);
  }

  GameList::Refresh(scan_dirs, invalidate_cache, false, nullptr);

  auto lock = GameList::GetLock();
  for (const GameList::Entry& entry : GameList::GetEntries())
  {
    const char* region_name = Settings::GetDiscRegionName(entry.region);
    std::string formatted = entry.title;
    formatted.push_back('\t');
    formatted.append(entry.serial);
    formatted.push_back('\t');
    formatted.append(region_name ? region_name : "Other");
    formatted.push_back('\t');
    formatted.append(entry.path);
    formatted.push_back('\t');
    formatted.append(std::to_string(entry.file_size));
    formatted.push_back('\t');
    formatted.append(GameList::GetCoverImagePath(entry.path, entry.serial, entry.GetSaveTitle(),
                                                 entry.has_custom_title));
    formatted.push_back('\t');
    formatted.append(std::to_string(entry.achievements_game_id));
    formatted.push_back('\t');
    formatted.append(std::to_string(entry.num_achievements));
    formatted.push_back('\t');
    formatted.append(std::to_string(entry.unlocked_achievements));
    formatted.push_back('\t');
    formatted.append(std::to_string(entry.unlocked_achievements_hc));
    formatted.push_back('\t');
    const bool has_ra_hash = std::any_of(entry.achievements_hash.begin(), entry.achievements_hash.end(),
                                         [](u8 b) { return b != 0; });
    if (has_ra_hash)
      formatted.append(Achievements::GameHashToString(entry.achievements_hash).view());
    results.push_back(std::move(formatted));
  }

  return results;
}

void ApplyTextureSettings(bool enable_replacements, bool enable_vram_write_replacements, bool preload_textures,
                          bool dump_textures, bool dump_vram_writes, bool enable_texture_cache,
                          const std::string& textures_dir)
{
  s_state.enable_texture_replacements = enable_replacements;
  s_state.enable_vram_write_replacements = enable_vram_write_replacements;
  s_state.preload_textures = preload_textures;
  s_state.dump_textures = dump_textures;
  s_state.dump_vram_writes = dump_vram_writes;
  if (!textures_dir.empty())
    s_state.textures_dir = textures_dir;

  // Texture dumping and (VRAM write) replacements require the hardware texture cache. Without it, dumping silently does
  // nothing, so enable it automatically whenever one of those features is requested.
  const bool texture_features_enabled =
    (enable_replacements || enable_vram_write_replacements || preload_textures || dump_textures || dump_vram_writes);
  const bool texture_cache_enabled = enable_texture_cache || texture_features_enabled;
  s_state.enable_texture_cache = texture_cache_enabled;

  if (!s_state.initialized.load(std::memory_order_acquire))
    return;

  Core::SetBaseBoolSettingValue(Settings::GPU_SECTION_NAME, "EnableTextureCache", texture_cache_enabled);
  Core::SetBaseBoolSettingValue(Settings::TEXTURE_REPLACEMENTS_SECTION_NAME, "EnableTextureReplacements",
                                enable_replacements);
  Core::SetBaseBoolSettingValue(Settings::TEXTURE_REPLACEMENTS_SECTION_NAME, "EnableVRAMWriteReplacements",
                                enable_vram_write_replacements);
  Core::SetBaseBoolSettingValue(Settings::TEXTURE_REPLACEMENTS_SECTION_NAME, "PreloadTextures", preload_textures);
  Core::SetBaseBoolSettingValue(Settings::TEXTURE_REPLACEMENTS_SECTION_NAME, "DumpTextures", dump_textures);
  Core::SetBaseBoolSettingValue(Settings::TEXTURE_REPLACEMENTS_SECTION_NAME, "DumpVRAMWrites", dump_vram_writes);
  if (!s_state.textures_dir.empty())
  {
    Core::SetBaseStringSettingValue(EmuFolders::CONFIG_SECTION_NAME, "Textures", s_state.textures_dir.c_str());
    EmuFolders::Textures = s_state.textures_dir;
    EmuFolders::EnsureFoldersExist();
  }
  Host::CommitBaseSettingChanges();

  Host::RunOnCoreThread([]() {
    if (System::IsValid())
      System::ApplySettings(true);
  });
}

std::string GetTexturesDir()
{
  if (!s_state.textures_dir.empty())
    return s_state.textures_dir;
  return EmuFolders::Textures;
}

std::string GetCoversDirectory()
{
  return EmuFolders::Covers;
}

std::string DownloadGameCovers(const std::vector<std::string>& url_templates, bool use_serial)
{
  if (!s_state.initialized.load(std::memory_order_acquire))
    return std::string("err\tCore is not initialized");

  u32 saved = 0;
  Error error;
  const bool result = GameList::DownloadCovers(
    url_templates, use_serial, nullptr, &error,
    [&saved](const GameList::Entry* /*entry*/, std::string /*save_path*/) { saved++; });
  if (!result)
    return std::string("err\t") + error.GetDescription();

  return std::string("ok\t") + std::to_string(saved);
}

void ApplyDebugSettings(bool enabled, const std::string& log_path)
{
  {
    const std::lock_guard lock(s_state.debug_mutex);
    const bool was_enabled = s_state.debug_log_enabled && !s_state.debug_log_path.empty();
    const bool starting = enabled && !log_path.empty() && (!was_enabled || s_state.debug_log_path != log_path);
    if (starting)
    {
      // The log is opened with "wb", so keep the previous session (usually the one that crashed) as *.old.log.
      Error error;
      const std::string dir(Path::GetDirectory(log_path));
      if (!dir.empty() && !FileSystem::EnsureDirectoryExists(dir.c_str(), true, &error))
      {
        __android_log_print(ANDROID_LOG_WARN, LOG_TAG, "Failed to create debug log dir '%s': %s", dir.c_str(),
                            error.GetDescription().c_str());
      }
      if (FileSystem::FileExists(log_path.c_str()))
      {
        std::string old_path = log_path;
        if (old_path.size() > 4 && old_path.compare(old_path.size() - 4, 4, ".log") == 0)
          old_path.insert(old_path.size() - 4, ".old");
        else
          old_path += ".old";
        FileSystem::DeleteFile(old_path.c_str());
        FileSystem::RenamePath(log_path.c_str(), old_path.c_str());
      }
    }

    s_state.debug_log_enabled = enabled;
    s_state.debug_log_path = log_path;
  }

  // Before Initialize() the values are picked up by ApplyDefaultSettings(), so startup is logged too.
  if (!s_state.initialized.load(std::memory_order_acquire))
    return;

  {
    const auto lock = Core::GetSettingsLock();
    SettingsInterface* si = Core::GetBaseSettingsLayer();
    WriteDebugLogSettings(si);
    // Apply immediately; System::LoadSettings() would only do this on the next settings reload.
    Settings::UpdateLogConfig(*si);
  }
  Host::CommitBaseSettingChanges();

  if (enabled)
    INFO_LOG("Debug log enabled: {}", log_path);
}

void DebugLog(const std::string& tag, const std::string& message)
{
  INFO_LOG("[{}] {}", tag, message);
}

void ApplyAchievementSettings(bool enabled, bool hardcore_mode, bool notifications, bool leaderboard_notifications,
                              bool sound_effects)
{
  {
    const std::lock_guard lock(s_state.achievements_mutex);
    s_state.achievements_enabled = enabled;
    s_state.achievements_hardcore_mode = hardcore_mode;
    s_state.achievements_notifications = notifications;
    s_state.achievements_leaderboard_notifications = leaderboard_notifications;
    s_state.achievements_sound_effects = sound_effects;
  }

  if (!s_state.initialized.load(std::memory_order_acquire))
    return;

  Core::SetBaseBoolSettingValue(Settings::ACHIEVEMENTS_SECTION_NAME, "Enabled", enabled);
  Core::SetBaseBoolSettingValue(Settings::ACHIEVEMENTS_SECTION_NAME, "ChallengeMode", hardcore_mode);
  Core::SetBaseBoolSettingValue(Settings::ACHIEVEMENTS_SECTION_NAME, "Notifications", notifications);
  Core::SetBaseBoolSettingValue(Settings::ACHIEVEMENTS_SECTION_NAME, "LeaderboardNotifications",
                                leaderboard_notifications);
  Core::SetBaseBoolSettingValue(Settings::ACHIEVEMENTS_SECTION_NAME, "SoundEffects", sound_effects);
  Host::CommitBaseSettingChanges();

  Host::RunOnCoreThread([]() {
    // Reloads g_settings from the base layer and calls Achievements::UpdateSettings(), which creates/destroys the
    // rc_client as needed. Safe to call even with no system running.
    System::ApplySettings(false);
  });
}

void AchievementsLogin(const std::string& username, const std::string& password)
{
  if (!s_state.initialized.load(std::memory_order_acquire))
  {
    // The UI polls this state until the request completes, so fail it instead of leaving it pending forever.
    const std::lock_guard lock(s_state.achievements_mutex);
    s_state.achievements_login_in_progress = false;
    s_state.achievements_login_error = "The emulation core is not initialized. Try again.";
    return;
  }

  {
    const std::lock_guard lock(s_state.achievements_mutex);
    s_state.achievements_login_in_progress = true;
    s_state.achievements_login_error.clear();
  }

  Host::RunOnCoreThread([username, password]() {
    Achievements::LoginAsync(username.c_str(), password.c_str(),
                             [](bool result, std::string&& error_message, Achievements::LoginResult&& details) {
                               {
                                 const std::lock_guard lock(s_state.achievements_mutex);
                                 s_state.achievements_login_in_progress = false;
                                 s_state.achievements_login_error = result ? std::string() : std::move(error_message);
                               }

                               if (result)
                               {
                                 const auto settings_lock = Core::GetSettingsLock();
                                 if (SettingsInterface* si = Core::GetBaseSettingsLayer())
                                   Achievements::SaveLoginSettings(*si, details);
                                 Host::CommitBaseSettingChanges();
                               }
                             });
  });
}

void AchievementsLogout()
{
  {
    const std::lock_guard lock(s_state.achievements_mutex);
    s_state.achievements_login_in_progress = false;
    s_state.achievements_login_error.clear();
  }

  if (!s_state.initialized.load(std::memory_order_acquire))
    return;

  Host::RunOnCoreThread([]() { Achievements::Logout(); });
}

std::vector<std::string> GetAchievementState()
{
  std::vector<std::string> result(17);

  bool login_in_progress;
  std::string login_error;
  {
    const std::lock_guard lock(s_state.achievements_mutex);
    login_in_progress = s_state.achievements_login_in_progress;
    login_error = s_state.achievements_login_error;
  }

  result[0] = g_settings.achievements_enabled ? "1" : "0";
  result[12] = login_in_progress ? "1" : "0";
  result[13] = std::move(login_error);
  result[14] = Achievements::HasSavedCredentials() ? "1" : "0";

  const auto lock = Achievements::GetLock();
  rc_client_t* const client = Achievements::GetClient();
  result[1] = client ? "1" : "0";
  if (!client)
    return result;

  if (const rc_client_user_t* const user = rc_client_get_user_info(client))
  {
    result[2] = "1";
    result[3] = user->username ? user->username : "";
    result[4] = std::to_string(user->score);
    result[5] = std::to_string(user->score_casual);
  }
  else
  {
    result[2] = "0";
  }

  result[6] = Achievements::GetCurrentGameTitle();
  result[7] = std::to_string(Achievements::GetGameID());

  const rc_client_user_game_summary_t& summary = Achievements::GetGameSummary();
  result[8] = std::to_string(summary.num_promoted_achievements);
  result[9] = std::to_string(summary.num_unlocked_achievements);
  result[10] = std::to_string(summary.points_available);
  result[11] = std::to_string(summary.points_unlocked);

  result[15] = Achievements::GetRichPresenceString();
  result[16] = rc_client_get_hardcore_enabled(client) ? "1" : "0";

  return result;
}

std::vector<std::string> GetAchievementList()
{
  std::vector<std::string> result;

  const auto lock = Achievements::GetLock();
  rc_client_t* const client = Achievements::GetClient();
  if (!client)
    return result;

  rc_client_achievement_list_t* const list = rc_client_create_achievement_list(
    client, RC_CLIENT_ACHIEVEMENT_CATEGORY_PROMOTED_AND_UNPROMOTED, RC_CLIENT_ACHIEVEMENT_LIST_GROUPING_LOCK_STATE);
  if (!list)
    return result;

  result.reserve(64);
  for (u32 bucket_index = 0; bucket_index < list->num_buckets; bucket_index++)
  {
    const rc_client_achievement_bucket_t& bucket = list->buckets[bucket_index];
    for (u32 achievement_index = 0; achievement_index < bucket.num_achievements; achievement_index++)
    {
      const rc_client_achievement_t* const achievement = bucket.achievements[achievement_index];
      if (!achievement)
        continue;

      const bool unlocked = (achievement->state == RC_CLIENT_ACHIEVEMENT_STATE_UNLOCKED);
      // Locked achievements use the dimmed badge variant.
      const std::string_view badge_url = Achievements::GetAchievementBadgeURL(achievement, !unlocked);

      std::string json;
      json.reserve(256);
      json.append("{\"id\":");
      json.append(std::to_string(achievement->id));
      json.append(",\"title\":\"");
      json.append(JsonEscape(achievement->title ? achievement->title : ""));
      json.append("\",\"description\":\"");
      json.append(JsonEscape(achievement->description ? achievement->description : ""));
      json.append("\",\"points\":");
      json.append(std::to_string(achievement->points));
      json.append(",\"unlocked\":");
      json.append(unlocked ? "true" : "false");
      json.append(",\"unlock_time\":");
      json.append(std::to_string(static_cast<s64>(achievement->unlock_time)));
      json.append(",\"measured_progress\":\"");
      json.append(JsonEscape(achievement->measured_progress));
      json.append("\",\"measured_percent\":");
      json.append(std::to_string(achievement->measured_percent));
      json.append(",\"rarity\":");
      json.append(std::to_string(achievement->rarity));
      json.append(",\"type\":");
      json.append(std::to_string(static_cast<u32>(achievement->type)));
      json.append(",\"category\":");
      json.append(std::to_string(static_cast<u32>(achievement->category)));
      json.append(",\"badge_url\":\"");
      json.append(JsonEscape(badge_url));
      json.append("\"}");
      result.push_back(std::move(json));
    }
  }

  rc_client_destroy_achievement_list(list);
  return result;
}

static bool ExecuteRcApiRequest(const rc_api_request_t& req, std::string* out_body)
{
  const int owner_tag = 0;
  s32 status = 0;
  std::string body;

  auto callback = [&status, &body](s32 status_code, std::string_view /*error_message*/,
                                   std::string_view /*content_type*/, HTTPDownloader::RequestData data) {
    status = status_code;
    if (!data.empty())
      body.assign(reinterpret_cast<const char*>(data.data()), data.size());
  };

  if (req.post_data && req.post_data[0] != '\0')
    HTTPDownloader::CreatePostRequest(req.url, req.post_data, &owner_tag, std::move(callback));
  else
    HTTPDownloader::CreateRequest(req.url, &owner_tag, std::move(callback));

  HTTPDownloader::WaitForAllRequestsFromOwner(&owner_tag);
  if (status < 200 || status >= 300 || body.empty())
    return false;

  *out_body = std::move(body);
  return true;
}

bool RefreshAchievementsProgress()
{
  if (!s_state.initialized.load(std::memory_order_acquire))
    return false;
  Error err;
  const bool ok = Achievements::RefreshAllProgressDatabase(ProgressCallback::NullProgressCallback, &err);
  if (ok)
    GameList::UpdateAllAchievementData();
  return ok;
}

std::vector<std::string> GetGameAchievements(u32 game_id, const std::string& game_hash)
{
  std::vector<std::string> result;
  if (game_id == 0 && game_hash.empty())
    return result;

  std::string username;
  std::string api_token;
  {
    const auto lock = Achievements::GetLock();
    rc_client_t* const client = Achievements::GetClient();
    if (!client)
      return result;
    const rc_client_user_t* const user = rc_client_get_user_info(client);
    if (!user || !user->username || !user->token)
      return result;
    username = user->username;
    api_token = user->token;
  }

  rc_api_fetch_game_data_request_t game_params = {};
  game_params.username = username.c_str();
  game_params.api_token = api_token.c_str();
  game_params.game_id = game_id;
  game_params.game_hash = (game_id == 0) ? game_hash.c_str() : nullptr;

  rc_api_request_t game_req = {};
  if (rc_api_init_fetch_game_data_request(&game_req, &game_params) != RC_OK)
  {
    rc_api_destroy_request(&game_req);
    return result;
  }

  std::string game_body;
  const bool game_ok = ExecuteRcApiRequest(game_req, &game_body);
  rc_api_destroy_request(&game_req);
  if (!game_ok)
    return result;

  rc_api_fetch_game_data_response_t game_resp = {};
  if (rc_api_process_fetch_game_data_response(&game_resp, game_body.c_str()) != RC_OK || !game_resp.response.succeeded)
  {
    rc_api_destroy_fetch_game_data_response(&game_resp);
    return result;
  }

  const u32 resolved_game_id = game_resp.id;
  std::unordered_set<u32> unlocked_ids;
  if (resolved_game_id != 0)
  {
    rc_api_fetch_user_unlocks_request_t unlock_params = {};
    unlock_params.username = username.c_str();
    unlock_params.api_token = api_token.c_str();
    unlock_params.game_id = resolved_game_id;
    unlock_params.hardcore = 0;

    rc_api_request_t unlock_req = {};
    if (rc_api_init_fetch_user_unlocks_request(&unlock_req, &unlock_params) == RC_OK)
    {
      std::string unlock_body;
      if (ExecuteRcApiRequest(unlock_req, &unlock_body))
      {
        rc_api_fetch_user_unlocks_response_t unlock_resp = {};
        if (rc_api_process_fetch_user_unlocks_response(&unlock_resp, unlock_body.c_str()) == RC_OK &&
            unlock_resp.response.succeeded)
        {
          for (u32 i = 0; i < unlock_resp.num_achievement_ids; i++)
            unlocked_ids.insert(unlock_resp.achievement_ids[i]);
        }
        rc_api_destroy_fetch_user_unlocks_response(&unlock_resp);
      }
    }
    rc_api_destroy_request(&unlock_req);
  }

  result.reserve(game_resp.num_achievements);
  for (u32 i = 0; i < game_resp.num_achievements; i++)
  {
    const rc_api_achievement_definition_t& ach = game_resp.achievements[i];
    const bool unlocked = unlocked_ids.count(ach.id) > 0;
    const char* badge = unlocked ? (ach.badge_url ? ach.badge_url : "") :
                                   (ach.badge_locked_url ? ach.badge_locked_url : (ach.badge_url ? ach.badge_url : ""));

    std::string json;
    json.reserve(256);
    json.append("{\"id\":");
    json.append(std::to_string(ach.id));
    json.append(",\"title\":\"");
    json.append(JsonEscape(ach.title ? ach.title : ""));
    json.append("\",\"description\":\"");
    json.append(JsonEscape(ach.description ? ach.description : ""));
    json.append("\",\"points\":");
    json.append(std::to_string(ach.points));
    json.append(",\"unlocked\":");
    json.append(unlocked ? "true" : "false");
    json.append(",\"rarity\":");
    json.append(std::to_string(ach.rarity));
    json.append(",\"type\":");
    json.append(std::to_string(ach.type));
    json.append(",\"category\":");
    json.append(std::to_string(ach.category));
    json.append(",\"badge_url\":\"");
    json.append(JsonEscape(badge));
    json.append("\"}");
    result.push_back(std::move(json));
  }

  rc_api_destroy_fetch_game_data_response(&game_resp);
  return result;
}

std::vector<std::string> PollAchievementNotifications()
{
  const std::lock_guard lock(s_state.achievement_notifications_mutex);
  std::vector<std::string> notifications;
  notifications.swap(s_state.achievement_notifications);
  return notifications;
}

std::vector<std::string> GetRunningGameInfo()
{
  if (!s_state.initialized.load(std::memory_order_acquire) || !System::IsValid() || System::GetGameSerial().empty())
    return {};

  return {System::GetGameSerial(), System::GetGameTitle()};
}

std::vector<std::string> GetGameSettings(const std::string& serial)
{
  if (!s_state.initialized.load(std::memory_order_acquire) || serial.empty())
    return {};

  static const struct
  {
    const char* section;
    const char* key;
  } TRACKED_KEYS[] = {
    {Settings::GPU_SECTION_NAME, "Renderer"},
    {Settings::GPU_SECTION_NAME, "ResolutionScale"},
    {Settings::GPU_SECTION_NAME, "TextureFilter"},
    {Settings::GPU_SECTION_NAME, "PGXPEnable"},
    {Settings::GPU_SECTION_NAME, "WidescreenHack"},
    {Settings::GPU_SECTION_NAME, "TrueColor"},
    {Settings::GPU_SECTION_NAME, "Multisamples"},
    {Settings::GPU_SECTION_NAME, "PerSampleShading"},
    {Settings::GPU_SECTION_NAME, "DownsampleMode"},
    {Settings::DISPLAY_SECTION_NAME, "AspectRatio"},
    {Settings::CONSOLE_SECTION_NAME, "Region"},
    {Settings::CPU_SECTION_NAME, "ExecutionMode"},
    {Settings::BIOS_SECTION_NAME, "PatchFastBoot"},
    {Settings::MEMORY_CARDS_SECTION_NAME, "Card1Type"},
    {Settings::MEMORY_CARDS_SECTION_NAME, "Card2Type"},
    {"Controller1", "Type"},
  };

  std::vector<std::string> result;
  auto collect_from = [&](const SettingsInterface* sif) {
    if (!sif)
      return;
    for (const auto& entry : TRACKED_KEYS)
    {
      if (sif->ContainsValue(entry.section, entry.key))
        result.push_back(fmt::format("{}\t{}\t{}", entry.section, entry.key, sif->GetStringValue(entry.section, entry.key)));
    }
  };

  auto lock = Core::GetSettingsLock();
  if (System::IsValid() && System::GetGameSerial() == serial)
  {
    if (const SettingsInterface* sif = Core::GetGameSettingsLayer())
    {
      collect_from(sif);
      return result;
    }
  }

  const std::string path = System::GetGameSettingsPath(serial, false);
  if (FileSystem::FileExists(path.c_str()))
  {
    INISettingsInterface ini(path);
    if (ini.Load())
      collect_from(&ini);
  }
  return result;
}

bool SetGameSetting(const std::string& serial, const std::string& section, const std::string& key,
                    const std::string& value)
{
  if (!s_state.initialized.load(std::memory_order_acquire) || serial.empty() || section.empty() || key.empty())
    return false;

  std::string path_to_reload;
  bool reload_active = false;
  bool ok = false;

  {
    auto lock = Core::GetSettingsLock();
    if (System::IsValid() && System::GetGameSerial() == serial)
    {
      if (SettingsInterface* game_si = Core::GetGameSettingsLayer())
      {
        if (value.empty())
          game_si->DeleteValue(section.c_str(), key.c_str());
        else
          game_si->SetStringValue(section.c_str(), key.c_str(), value.c_str());

        Error error;
        ok = static_cast<INISettingsInterface*>(game_si)->Save(&error, Settings::GetSectionSaveOrder());
        reload_active = true;
      }
      else
      {
        const std::string path = System::GetGameSettingsPath(serial, false);
        INISettingsInterface ini(path);
        ini.Load();
        if (value.empty())
          ini.DeleteValue(section.c_str(), key.c_str());
        else
          ini.SetStringValue(section.c_str(), key.c_str(), value.c_str());
        Error error;
        ok = ini.Save(&error, Settings::GetSectionSaveOrder());
        if (ok)
          path_to_reload = path;
      }
    }
    else
    {
      const std::string path = System::GetGameSettingsPath(serial, false);
      INISettingsInterface ini(path);
      ini.Load();
      if (value.empty())
        ini.DeleteValue(section.c_str(), key.c_str());
      else
        ini.SetStringValue(section.c_str(), key.c_str(), value.c_str());
      Error error;
      ok = ini.Save(&error, Settings::GetSectionSaveOrder());
    }
  }

  if (!path_to_reload.empty() || reload_active)
  {
    Host::RunOnCoreThread([path_to_reload = std::move(path_to_reload)]() {
      if (!System::IsValid())
        return;
      if (!path_to_reload.empty())
        System::ReloadSettingsForPath(path_to_reload);
      else
        System::ApplySettings(true);
    });
  }

  return ok;
}

bool ClearGameSettings(const std::string& serial)
{
  if (!s_state.initialized.load(std::memory_order_acquire) || serial.empty())
    return false;

  static const char* const SECTIONS[] = {
    Settings::GPU_SECTION_NAME,          Settings::DISPLAY_SECTION_NAME,
    Settings::CONSOLE_SECTION_NAME,      Settings::CPU_SECTION_NAME,
    Settings::BIOS_SECTION_NAME,         Settings::MEMORY_CARDS_SECTION_NAME,
    "Controller1",
  };

  bool reload_active = false;
  bool ok = false;

  {
    auto lock = Core::GetSettingsLock();
    auto clear_sections = [&](SettingsInterface* sif) {
      for (const char* sec : SECTIONS)
        sif->ClearSection(sec);
    };

    if (System::IsValid() && System::GetGameSerial() == serial)
    {
      if (SettingsInterface* game_si = Core::GetGameSettingsLayer())
      {
        clear_sections(game_si);
        Error error;
        ok = static_cast<INISettingsInterface*>(game_si)->Save(&error, Settings::GetSectionSaveOrder());
        reload_active = true;
      }
      else
      {
        ok = true;
      }
    }
    else
    {
      const std::string path = System::GetGameSettingsPath(serial, false);
      if (!FileSystem::FileExists(path.c_str()))
        return true;

      INISettingsInterface ini(path);
      ini.Load();
      clear_sections(&ini);
      Error error;
      ok = ini.Save(&error, Settings::GetSectionSaveOrder());
    }
  }

  if (reload_active)
  {
    Host::RunOnCoreThread([]() {
      if (System::IsValid())
        System::ApplySettings(true);
    });
  }

  return ok;
}

} // namespace AndroidHost

// ============================================================================
// Host::* Implementation
// ============================================================================

const Threading::ThreadHandle& Host::GetCoreThreadHandle()
{
  return AndroidHost::s_state.core_thread_handle;
}

bool Host::IsOnCoreThread()
{
  return AndroidHost::s_state.core_thread_handle.IsCallingThread();
}

void Host::ReportFatalError(std::string_view title, std::string_view message)
{
  __android_log_print(ANDROID_LOG_FATAL, AndroidHost::LOG_TAG, "%.*s: %.*s", static_cast<int>(title.size()),
                      title.data(), static_cast<int>(message.size()), message.data());
  std::abort();
}

void Host::ReportErrorAsync(std::string_view title, std::string_view message)
{
  __android_log_print(ANDROID_LOG_ERROR, AndroidHost::LOG_TAG, "%.*s: %.*s", static_cast<int>(title.size()),
                      title.data(), static_cast<int>(message.size()), message.data());
}

void Host::ReportStatusMessage(std::string_view message)
{
  __android_log_print(ANDROID_LOG_INFO, AndroidHost::LOG_TAG, "%.*s", static_cast<int>(message.size()),
                      message.data());
}

void Host::ConfirmMessageAsync(std::string_view icon, std::string_view title, std::string_view message,
                               ConfirmMessageAsyncCallback callback, std::string_view yes_text,
                               std::string_view no_text)
{
  __android_log_print(ANDROID_LOG_WARN, AndroidHost::LOG_TAG, "ConfirmMessageAsync (%.*s): %.*s",
                      static_cast<int>(title.size()), title.data(), static_cast<int>(message.size()), message.data());
  if (callback)
    callback(true);
}

void Host::ReportDebuggerEvent(CPU::DebuggerEvent event, std::string_view message)
{
  __android_log_print(ANDROID_LOG_DEBUG, AndroidHost::LOG_TAG, "DebuggerEvent: %.*s",
                      static_cast<int>(message.size()), message.data());
}

std::span<const std::pair<const char*, const char*>> Host::GetAvailableLanguageList()
{
  return {};
}

const char* Host::GetLanguageName(std::string_view language_code)
{
  return "";
}

bool Host::ChangeLanguage(const char* new_language)
{
  return false;
}

s32 Host::Internal::GetTranslatedStringImpl(std::string_view context, std::string_view msg,
                                            std::string_view disambiguation, char* tbuf, size_t tbuf_space)
{
  if (msg.size() > tbuf_space)
    return -1;
  if (msg.empty())
    return 0;

  std::memcpy(tbuf, msg.data(), msg.size());
  return static_cast<s32>(msg.size());
}

std::string Host::TranslatePluralToString(const char* context, const char* msg, const char* disambiguation, int count)
{
  TinyString count_str = TinyString::from_format("{}", count);
  std::string ret(msg);
  for (;;)
  {
    const std::string::size_type pos = ret.find("%n");
    if (pos == std::string::npos)
      break;
    ret.replace(pos, 2, count_str.view());
  }
  return ret;
}

TinyString Host::TranslatePluralToTinyString(const char* context, const char* msg, const char* disambiguation,
                                             int count)
{
  TinyString ret(msg);
  ret.replace("%n", TinyString::from_format("{}", count));
  return ret;
}

SmallString Host::TranslatePluralToSmallString(const char* context, const char* msg, const char* disambiguation,
                                               int count)
{
  SmallString ret(msg);
  ret.replace("%n", TinyString::from_format("{}", count));
  return ret;
}

void Host::OnSettingsReloaded()
{
}

void Host::CommitBaseSettingChanges()
{
  Error error;
  if (!Core::SaveBaseSettingsLayer(&error))
  {
    __android_log_print(ANDROID_LOG_WARN, AndroidHost::LOG_TAG, "SaveBaseSettingsLayer failed: %s",
                        error.GetDescription().c_str());
  }
}

void Host::OnSystemStarting()
{
}

void Host::OnSystemStarted(const std::string& disc_path, const std::string& game_serial, const std::string& game_name,
                           GameHash game_hash, const std::string& exe_override)
{
  __android_log_print(ANDROID_LOG_INFO, AndroidHost::LOG_TAG, "Started %s (%s)", game_name.c_str(),
                      game_serial.c_str());
}

void Host::OnSystemStopping()
{
}

void Host::OnSystemDestroyed()
{
}

void Host::OnSystemPaused()
{
}

void Host::OnSystemResumed()
{
}

void Host::OnSystemAbnormalShutdown(const std::string_view reason)
{
  __android_log_print(ANDROID_LOG_ERROR, AndroidHost::LOG_TAG, "Abnormal shutdown: %.*s",
                      static_cast<int>(reason.size()), reason.data());
}

void Host::OnVideoThreadRunIdleChanged(bool is_active)
{
}

bool Host::SetScreensaverInhibit(bool inhibit, Error* error)
{
  // Handled on the Android Activity via WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON.
  return true;
}

void Host::OnPerformanceCountersUpdated(const GPUBackend* gpu_backend)
{
}

void Host::OnSystemGameChanged(const std::string& disc_path, const std::string& game_serial,
                               const std::string& game_name, GameHash hash, const std::string& exe_override)
{
}

void Host::OnSystemUndoStateAvailabilityChanged(bool available, u64 timestamp)
{
}

void Host::OnMediaCaptureStarted(MediaCaptureMode mode)
{
}

void Host::OnMediaCaptureStopped()
{
}

void Host::OnHTTPDownloaderActiveChanged(bool active)
{
}

void Host::PumpMessagesOnCoreThread(u64 wait_until)
{
  using namespace AndroidHost;

  for (;;)
  {
    MoveOnlyFunction<void()> event;
    {
      std::unique_lock lock(s_state.core_thread_mutex);
      if (s_state.core_thread_events.empty())
      {
        if (wait_until == 0)
          break;

        const Timer::Value now = Timer::GetCurrentValue();
        if (now >= wait_until || s_state.shutdown_requested.load(std::memory_order_acquire))
          break;

        if (AndroidNetplay::NetplaySession::Get().IsActive())
        {
          lock.unlock();
          AndroidNetplay::NetplaySession::Get().Pump();
          lock.lock();
          if (!s_state.core_thread_events.empty())
            continue;
        }

        const Timer::Value after_pump = Timer::GetCurrentValue();
        if (after_pump >= wait_until || s_state.shutdown_requested.load(std::memory_order_acquire))
          break;

        const auto wait_ns =
          std::chrono::nanoseconds(static_cast<s64>(Timer::ConvertValueToNanoseconds(wait_until - after_pump)));
        s_state.core_thread_cv.wait_for(lock, wait_ns);
        if (s_state.core_thread_events.empty())
          break;
      }

      event = std::move(s_state.core_thread_events.front());
      s_state.core_thread_events.pop_front();
    }

    if (event)
      event();
  }

  static thread_local bool in_netplay_gate = false;
  if (wait_until == 0 && !in_netplay_gate && System::IsValid() && AndroidNetplay::NetplaySession::Get().IsActive())
  {
    in_netplay_gate = true;
    auto& netplay = AndroidNetplay::NetplaySession::Get();

    if (netplay.NeedsHostSnapshot())
    {
      AndroidHost::EnsureNetplayPlayer2Attached();
      const size_t max_size = System::GetMaxSaveStateSize(false);
      std::vector<u8> state_buf(max_size);
      size_t actual_size = 0;
      Error err;
      if (System::SaveStateDataToBuffer(state_buf, &actual_size, &err))
      {
        netplay.SetHostSnapshot(state_buf.data(), actual_size);
      }
      else
      {
        __android_log_print(ANDROID_LOG_ERROR, "PirateNetplay", "SaveStateDataToBuffer failed: %s",
                            err.GetDescription().c_str());
      }
    }

    std::vector<u8> guest_state;
    if (netplay.TakePendingGuestSnapshot(&guest_state))
    {
      AndroidHost::EnsureNetplayPlayer2Attached();
      Error err;
      if (System::LoadStateDataFromBuffer(guest_state, &err))
      {
        __android_log_print(ANDROID_LOG_INFO, "PirateNetplay", "Loaded host state (%zu bytes)", guest_state.size());
      }
      else
      {
        __android_log_print(ANDROID_LOG_ERROR, "PirateNetplay", "LoadStateDataFromBuffer failed: %s",
                            err.GetDescription().c_str());
      }
      netplay.MarkGuestSnapshotLoaded();
    }

    if (System::IsRunning())
    {
      const u32 core_frame = System::GetFrameNumber();
      netplay.EndFrame(core_frame);

      while (System::IsRunning() && !s_state.shutdown_requested.load(std::memory_order_acquire) && netplay.IsActive())
      {
        std::vector<u8> late_guest_state;
        if (netplay.TakePendingGuestSnapshot(&late_guest_state))
        {
          AndroidHost::EnsureNetplayPlayer2Attached();
          Error err;
          if (!System::LoadStateDataFromBuffer(late_guest_state, &err))
          {
            __android_log_print(ANDROID_LOG_ERROR, "PirateNetplay", "LoadStateDataFromBuffer failed: %s",
                                err.GetDescription().c_str());
          }
          netplay.MarkGuestSnapshotLoaded();
        }

        if (netplay.BeginFrame(core_frame))
        {
          AndroidHost::ApplyResolvedNetplayPads();
          break;
        }

        for (;;)
        {
          MoveOnlyFunction<void()> event;
          {
            std::unique_lock lock(s_state.core_thread_mutex);
            if (s_state.core_thread_events.empty())
              break;
            event = std::move(s_state.core_thread_events.front());
            s_state.core_thread_events.pop_front();
          }
          if (event)
            event();
        }
      }
    }

    in_netplay_gate = false;
  }
}

void Host::RunOnCoreThread(MoveOnlyFunction<void()> function)
{
  std::lock_guard lock(AndroidHost::s_state.core_thread_mutex);
  AndroidHost::s_state.core_thread_events.emplace_back(std::move(function));
  AndroidHost::s_state.core_thread_cv.notify_all();
}

void Host::RunOnUIThread(MoveOnlyFunction<void()> function)
{
  RunOnCoreThread(std::move(function));
}

void Host::QueueAsyncTask(MoveOnlyFunction<void()> function)
{
  std::thread([fn = std::move(function)]() mutable {
    if (fn)
      fn();
  }).detach();
}

void Host::RequestResizeHostDisplay(s32 width, s32 height)
{
}

void Host::SerializeSettings(SettingsAccessor& intf)
{
}

void Host::OnSettingsResetToDefault(bool host, bool system, bool controller)
{
  if (host)
    AndroidHost::ApplyDefaultSettings();
}

void Host::RequestExitApplication(bool save_state_if_running)
{
  RequestSystemShutdown(false, save_state_if_running, false);
}

void Host::RequestExitBigPicture()
{
}

void Host::RequestSystemShutdown(bool allow_confirm, bool save_state, bool check_memcard_busy)
{
  RunOnCoreThread([save_state]() {
    if (System::IsValid())
      System::ShutdownSystem(save_state);
  });
}

std::optional<WindowInfo> Host::AcquireRenderWindow(RenderAPI render_api, bool fullscreen, bool exclusive_fullscreen,
                                                    Error* error)
{
  std::lock_guard lock(AndroidHost::s_state.surface_mutex);
  WindowInfo wi;
  if (!AndroidHost::s_state.window)
  {
    wi.type = WindowInfoType::Surfaceless;
    return wi;
  }

  wi.type = WindowInfoType::Android;
  wi.window_handle = AndroidHost::s_state.window;
  wi.surface_width = static_cast<u16>(std::max(0, AndroidHost::s_state.surface_width));
  wi.surface_height = static_cast<u16>(std::max(0, AndroidHost::s_state.surface_height));
  wi.surface_scale = 1.0f;
  wi.surface_refresh_rate = 60.0f;
  return wi;
}

WindowInfoType Host::GetRenderWindowInfoType()
{
  return WindowInfoType::Android;
}

void Host::ReleaseRenderWindow()
{
}

bool Host::CanChangeFullscreenMode(bool new_fullscreen_state)
{
  return false;
}

bool Host::CreateAuxiliaryRenderWindow(s32 x, s32 y, u32 width, u32 height, std::string_view title,
                                       std::string_view icon_name, AuxiliaryRenderWindowUserData userdata,
                                       AuxiliaryRenderWindowHandle* handle, WindowInfo* wi, Error* error)
{
  Error::SetStringView(error, "Auxiliary render windows are not supported on Android.");
  return false;
}

void Host::DestroyAuxiliaryRenderWindow(AuxiliaryRenderWindowHandle handle, s32* pos_x, s32* pos_y, u32* width,
                                        u32* height)
{
}

void Host::FrameDoneOnVideoThread(GPUBackend* gpu_backend, u32 frame_number)
{
}

void Host::OpenURL(std::string_view url)
{
}

std::string Host::GetClipboardText()
{
  return {};
}

bool Host::CopyTextToClipboard(std::string_view text)
{
  return false;
}

static TinyString FormatDateOrTime(const char* format, std::time_t timestamp)
{
  TinyString ret;
  if (const std::optional<std::tm> ltime = Common::LocalTime(timestamp))
    ret.resize(static_cast<u32>(std::strftime(ret.data(), ret.buffer_size(), format, &ltime.value())));
  else
    ret = "Invalid";
  return ret;
}

TinyString Host::FormatDate(std::time_t timestamp, bool long_format)
{
  return FormatDateOrTime(long_format ? "%A %B %e %Y" : "%x", timestamp);
}

TinyString Host::FormatTime(std::time_t timestamp, bool long_format)
{
  return FormatDateOrTime("%X", timestamp);
}

TinyString Host::FormatDateTime(std::time_t timestamp, bool long_format)
{
  return FormatDateOrTime(long_format ? "%c" : "%X %x", timestamp);
}

void Host::SetMouseMode(bool relative, bool hide_cursor)
{
}

void Host::OnAchievementsLoginRequested(Achievements::LoginRequestReason reason)
{
  AndroidHost::QueueAchievementNotification(
    "RetroAchievements",
    (reason == Achievements::LoginRequestReason::TokenInvalid) ?
      "Your login token is no longer valid. Please log in again in Settings > Achievements." :
      "Login required. Open Settings > Achievements to sign in.",
    {});
}

void Host::OnAchievementsLoginSuccess(const char* username, u32 points, u32 casual_points, u32 unread_messages)
{
  // Don't surface a banner/popup on login: the state is already visible in the achievements screen.
  INFO_LOG("RetroAchievements login successful for {} ({} points, {} casual, {} unread messages)",
           username ? username : "", points, casual_points, unread_messages);
}

void Host::OnAchievementsActiveChanged(bool active)
{
}

void Host::OnAchievementsHardcoreModeChanged(bool enabled)
{
}

void Host::OnAchievementsNotification(std::string_view title, std::string_view message, std::string_view badge_url)
{
  AndroidHost::QueueAchievementNotification(title, message, badge_url);
}

#ifdef RC_CLIENT_SUPPORTS_RAINTEGRATION
void Host::OnRAIntegrationMenuChanged()
{
}
#endif

const char* Host::GetDefaultFullscreenUITheme()
{
  return "";
}

void Host::OnInputDeviceConnected(InputBindingKey key, std::string_view identifier, std::string_view device_name)
{
}

void Host::OnInputDeviceDisconnected(InputBindingKey key, std::string_view identifier)
{
}

std::optional<WindowInfo> Host::GetTopLevelWindowInfo()
{
  return AcquireRenderWindow({}, false, false, nullptr);
}

void Host::RefreshGameListAsync(bool invalidate_cache)
{
}

void Host::CancelGameListRefresh()
{
}

void Host::OnGameListEntriesChanged(std::span<const u32> changed_indices)
{
}
