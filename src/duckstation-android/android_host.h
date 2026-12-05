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
                           int aspect_ratio_index, bool true_color, bool show_fps, bool show_speed);

/// Applies audio volume (0..100) and mute state.
void ApplyAudioSettings(int volume, bool muted);

/// Applies system settings (fast boot, analog vs digital controller).
void ApplySystemSettings(bool fast_boot, bool analog_controller);

/// Boots directly into the PS1 BIOS without a disc.
bool BootBIOS();

/// Enables or disables turbo speed.
void SetTurbo(bool enabled);

/// Toggles DuckStation's built-in FullscreenUI cheats menu.
void ToggleCheatsMenu();

/// Applies console, CPU, and memory card settings (and live-reloads if system is running).
void ApplyConsoleSettings(int region_index, int cpu_mode_index, int memcard1_type, int memcard2_type);

/// Scans the specified directories and returns formatted game list entries ("title\tserial\tregion\tpath\tsize").
std::vector<std::string> ScanGameDirectories(const std::vector<std::string>& dirs, bool invalidate_cache);

/// Applies texture replacement and dumping settings (and live-reloads if system is running).
void ApplyTextureSettings(bool enable_replacements, bool enable_vram_write_replacements, bool preload_textures,
                          bool dump_textures, bool dump_vram_writes, const std::string& textures_dir);

/// Returns the active EmuFolders::Textures directory.
std::string GetTexturesDir();

} // namespace AndroidHost
