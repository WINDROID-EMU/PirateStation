// SPDX-FileCopyrightText: 2019-2026 Connor McLaughlin <stenzek@gmail.com>
// SPDX-License-Identifier: CC-BY-NC-ND-4.0

#pragma once

#include "common/types.h"

#include <string>
#include <vector>

struct ANativeWindow;

namespace AndroidHost {

/// Initializes EmuFolders, logging, base settings, and starts the core thread.
bool Initialize(const std::string& data_dir);

/// Shuts down the system (if running), stops the core thread, and tears down Core.
void Shutdown();

/// Sets, resizes, or clears the ANativeWindow used for rendering.
void SetSurface(ANativeWindow* window, int width, int height);

/// Boots a PS1 disc image (ISO/CUE/CHD/PBP) or PlayStation executable (EXE).
bool BootFile(const std::string& path);

/// Stops the currently running emulation system asynchronously on the core thread.
void StopEmulation();

/// Pauses or resumes emulation on the core thread.
void SetPaused(bool paused);

/// Sets a controller button state on the specified pad port (0-based).
void SetControllerButton(int index, int button, bool pressed);

/// Sets a controller axis state on the specified pad port (0-based), normalized to [-1, 1].
void SetControllerAxis(int index, int axis, float value);

/// Selects the audio backend (0 = Cubeb/AAudio, 1 = SDL, 2 = Null).
void SetAudioBackend(int backend);

/// Selects the GPU renderer (0 = OpenGL ES, 1 = Vulkan, 2 = Software).
void SetRenderer(int renderer);

/// Resets the emulated PS1 console.
void Reset();

/// Saves state to the specified slot (1-based).
void SaveState(int slot);

/// Loads state from the specified slot (1-based).
void LoadState(int slot);

/// Undoes the last load state operation, if available.
void UndoLoadState();

/// Enables or disables fast forward.
void SetFastForward(bool enabled);

/// Returns whether fast forward is currently enabled.
bool IsFastForwardEnabled();

/// Saves a screenshot to EmuFolders::Screenshots.
void SaveScreenshot();

/// Switches to the next or previous disc in a multi-disc game.
void SwitchDisc(bool next);

/// Toggles DuckStation's built-in FullscreenUI pause menu.
void ToggleFullscreenPauseMenu();

/// Applies graphics and OSD settings (and live-reloads if system is running).
void ApplyGraphicsSettings(int resolution_scale, int texture_filter_index, bool pgxp, bool widescreen_hack,
                           int aspect_ratio_index, bool true_color, bool show_fps, bool show_speed,
                           int msaa_mode, int downsample_mode);

/// Applies audio volume (0..100) and mute state.
void ApplyAudioSettings(int volume, bool muted);

/// Applies system settings (fast boot, analog vs digital controller).
void ApplySystemSettings(bool fast_boot, bool analog_controller, int bios_mode);

/// Boots directly into the PS1 BIOS without a disc.
bool BootBIOS();

/// Enables or disables turbo speed.
void SetTurbo(bool enabled);

/// Toggles DuckStation's built-in FullscreenUI cheats menu.
void ToggleCheatsMenu();

/// Returns whether cheats are enabled in the active game/base settings.
bool IsCheatsEnabled();

/// Enables or disables cheats and reloads active cheats for the running game.
void SetCheatsEnabled(bool enabled);

/// Returns formatted cheat entries for the running game from chtdb and user .cht files.
std::vector<std::string> GetCheatList();

/// Enables or disables a specific cheat (and optional choice value) and reloads active cheats.
void SetCheatEnabled(const std::string& name, bool enabled, int option_value);

/// Applies console, CPU, and memory card settings (and live-reloads if system is running).
void ApplyConsoleSettings(int region_index, int cpu_mode_index, int memcard1_type, int memcard2_type);

/// Scans the specified directories and returns formatted game list entries
/// ("title\tserial\tregion\tpath\tsize\tcover_path"). The cover path is empty when the game has no cover.
std::vector<std::string> ScanGameDirectories(const std::vector<std::string>& dirs, bool invalidate_cache);

/// Returns the covers directory (EmuFolders::Covers), where box art images are looked up.
std::string GetCoversDirectory();

/// Downloads covers for entries which do not have one yet, using DuckStation's URL templates
/// (${title}, ${localizedtitle}, ${savetitle}, ${filetitle}, ${serial}). Returns "ok\t<count>" on success,
/// or "err\t<message>" on failure.
std::string DownloadGameCovers(const std::vector<std::string>& url_templates, bool use_serial);

/// Applies texture replacement and dumping settings (and live-reloads if system is running).
void ApplyTextureSettings(bool enable_replacements, bool enable_vram_write_replacements, bool preload_textures,
                          bool dump_textures, bool dump_vram_writes, bool enable_texture_cache,
                          const std::string& textures_dir);

/// Returns the active EmuFolders::Textures directory.
std::string GetTexturesDir();

/// Applies RetroAchievements settings (and live-reloads the client if core is initialized).
void ApplyAchievementSettings(bool enabled, bool hardcore_mode, bool notifications, bool leaderboard_notifications,
                              bool sound_effects);

/// Enables/disables full debug logging to the given file (Trace level, flushed per line). Can be called before
/// Initialize() so the startup is captured as well. The previous log is kept as *.old.log.
void ApplyDebugSettings(bool enabled, const std::string& log_path);

/// Writes a line from the Java side (device info, uncaught exceptions, exit reasons) into the emulator log.
void DebugLog(const std::string& tag, const std::string& message);

/// Starts a RetroAchievements login. The result can be polled through GetAchievementState().
void AchievementsLogin(const std::string& username, const std::string& password);

/// Logs out of RetroAchievements and clears the saved credentials.
void AchievementsLogout();

/// Returns the current RetroAchievements state as a fixed-order string array.
std::vector<std::string> GetAchievementState();

/// Returns the current game's achievements as a JSON object per entry.
std::vector<std::string> GetAchievementList();

/// Refreshes RetroAchievements progress database for all games in the library.
bool RefreshAchievementsProgress();

/// Fetches achievements and user unlock status for a specific RetroAchievements game ID or hash.
std::vector<std::string> GetGameAchievements(u32 game_id, const std::string& game_hash);

/// Returns and clears pending achievement notifications (JSON objects with title/message/badge_url).
std::vector<std::string> PollAchievementNotifications();

/// Returns [serial, title] if a game is currently running, or an empty vector otherwise.
std::vector<std::string> GetRunningGameInfo();

/// Returns per-game setting overrides as "section\tkey\tvalue" strings for the given serial.
std::vector<std::string> GetGameSettings(const std::string& serial);

/// Sets or clears (when value is empty) a per-game setting override and reloads live if running.
bool SetGameSetting(const std::string& serial, const std::string& section, const std::string& key,
                    const std::string& value);

/// Clears all per-game setting overrides (except cheats/patches) for the given serial.
bool ClearGameSettings(const std::string& serial);

} // namespace AndroidHost
