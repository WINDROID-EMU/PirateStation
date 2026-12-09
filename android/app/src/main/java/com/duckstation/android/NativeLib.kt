package com.duckstation.android

import android.view.Surface

object NativeLib {
    init {
        System.loadLibrary("duckstation-android")
    }

    // AnalogController::Button indices
    const val BTN_SELECT = 0
    const val BTN_L3 = 1
    const val BTN_R3 = 2
    const val BTN_START = 3
    const val BTN_UP = 4
    const val BTN_RIGHT = 5
    const val BTN_DOWN = 6
    const val BTN_LEFT = 7
    const val BTN_L2 = 8
    const val BTN_R2 = 9
    const val BTN_L1 = 10
    const val BTN_R1 = 11
    const val BTN_TRIANGLE = 12
    const val BTN_CIRCLE = 13
    const val BTN_CROSS = 14
    const val BTN_SQUARE = 15
    const val BTN_ANALOG = 16

    // AnalogController::Axis indices
    const val AXIS_LEFT_X = 0
    const val AXIS_LEFT_Y = 1
    const val AXIS_RIGHT_X = 2
    const val AXIS_RIGHT_Y = 3

    // Renderer indices
    const val RENDERER_OPENGL_ES = 0
    const val RENDERER_VULKAN = 1
    const val RENDERER_SOFTWARE = 2

    // Audio backend indices
    const val AUDIO_AAUDIO = 0
    const val AUDIO_SDL = 1
    const val AUDIO_NULL = 2

    external fun nativeInitialize(dataDir: String): Boolean
    external fun nativeSetSurface(surface: Surface?, width: Int, height: Int)
    external fun nativeBootFile(path: String): Boolean
    external fun nativeStopEmulation()
    external fun nativePause(paused: Boolean)
    external fun nativeShutdown()
    external fun nativeNetplayStartHost(port: Int, inputDelay: Int): Boolean
    external fun nativeNetplayStartHostWithId(port: Int, inputDelay: Int, sessionId: Int): Boolean
    external fun nativeNetplayJoinHost(endpoint: String, bindPort: Int, inputDelay: Int): Boolean
    external fun nativeNetplayJoinHostWithId(endpoint: String, bindPort: Int, inputDelay: Int, sessionId: Int): Boolean
    external fun nativeNetplayGetSessionId(): Int
    external fun nativeNetplayAnnounceLan(endpoint: String)
    external fun nativeNetplayDiscoverLanHost(): String
    external fun nativeNetplayPump()
    external fun nativeNetplayTryAdmit(): Boolean
    external fun nativeNetplayAdvance()
    external fun nativeNetplayGetStatus(): String
    external fun nativeNetplayLeave()
    external fun nativeSetControllerButton(index: Int, button: Int, pressed: Boolean)
    external fun nativeSetControllerAxis(index: Int, axis: Int, value: Float)
    external fun nativeSetAudioBackend(backend: Int)
    external fun nativeSetRenderer(renderer: Int)
    external fun nativeReset()
    external fun nativeSaveState(slot: Int)
    external fun nativeLoadState(slot: Int)
    external fun nativeUndoLoadState()
    external fun nativeSetFastForward(enabled: Boolean)
    external fun nativeIsFastForwardEnabled(): Boolean
    external fun nativeSaveScreenshot()
    external fun nativeSwitchDisc(next: Boolean)
    external fun nativeToggleFullscreenPauseMenu()
    external fun nativeApplyGraphicsSettings(
        resolutionScale: Int,
        textureFilterIndex: Int,
        pgxp: Boolean,
        widescreenHack: Boolean,
        aspectRatioIndex: Int,
        trueColor: Boolean,
        showFps: Boolean,
        showSpeed: Boolean,
        msaaMode: Int,
        downsampleMode: Int
    )
    external fun nativeApplyAudioSettings(volume: Int, muted: Boolean)
    external fun nativeApplySystemSettings(fastBoot: Boolean, analogController: Boolean, biosMode: Int)
    external fun nativeBootBIOS(): Boolean
    external fun nativeSetTurbo(enabled: Boolean)
    external fun nativeToggleCheatsMenu()
    external fun nativeIsCheatsEnabled(): Boolean
    external fun nativeSetCheatsEnabled(enabled: Boolean)
    external fun nativeGetCheatList(): Array<String>
    external fun nativeSetCheatEnabled(name: String, enabled: Boolean, optionValue: Int)
    external fun nativeApplyConsoleSettings(
        regionIndex: Int,
        cpuModeIndex: Int,
        memcard1Type: Int,
        memcard2Type: Int
    )
    external fun nativeScanGames(dirs: Array<String>, invalidateCache: Boolean): Array<String>
    external fun nativeGetCoversDir(): String
    external fun nativeDownloadCovers(urls: Array<String>, useSerial: Boolean): String
    external fun nativeApplyTextureSettings(
        enableReplacements: Boolean,
        enableVramWriteReplacements: Boolean,
        preloadTextures: Boolean,
        dumpTextures: Boolean,
        dumpVramWrites: Boolean,
        enableTextureCache: Boolean,
        texturesDir: String
    )
    external fun nativeGetTexturesDir(): String

    /** Full debug logging to [logPath]. Safe to call before [nativeInitialize] (startup is then logged too). */
    external fun nativeApplyDebugSettings(enabled: Boolean, logPath: String)

    /** Writes a line into the emulator log (goes to the debug file when debug logging is on). */
    external fun nativeDebugLog(tag: String, message: String)

    external fun nativeApplyAchievementSettings(
        enabled: Boolean,
        hardcoreMode: Boolean,
        notifications: Boolean,
        leaderboardNotifications: Boolean,
        soundEffects: Boolean
    )
    external fun nativeAchievementsLogin(username: String, password: String)
    external fun nativeAchievementsLogout()
    external fun nativeGetAchievementsState(): Array<String>
    external fun nativeGetAchievementsList(): Array<String>
    external fun nativeRefreshAchievementsProgress(): Boolean
    external fun nativeGetGameAchievements(gameId: Int, gameHash: String): Array<String>
    external fun nativePollAchievementNotifications(): Array<String>

    external fun nativeGetRunningGameInfo(): Array<String>
    external fun nativeGetGameSettings(serial: String): Array<String>
    external fun nativeSetGameSetting(serial: String, section: String, key: String, value: String): Boolean
    external fun nativeClearGameSettings(serial: String): Boolean
}
