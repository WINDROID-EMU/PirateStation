package com.duckstation.android

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.input.InputManager
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.View.MeasureSpec
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import kotlin.math.min
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.hypot

class EmulationActivity : Activity(), SurfaceHolder.Callback {

    companion object {
        const val EXTRA_GAME_PATH = "game_path"
        const val EXTRA_BOOT_BIOS = "boot_bios"
        private const val AXIS_DEADZONE = 0.15f
        private var activeInstanceId: Int = 0
    }

    private var instanceId: Int = 0
    private lateinit var surfaceView: SurfaceView
    private lateinit var controllerOverlay: Ps1OverlayLayout
    private var controls: List<ControlSpec> = emptyList()
    private var gamePath: String = ""
    private var bootBios: Boolean = false
    private var booted: Boolean = false
    private var paused: Boolean = false
    private var fastForward: Boolean = false
    private var turboEnabled: Boolean = false
    private var touchControlsVisible: Boolean = true
    private var dpadHatX: Int = 0
    private var dpadHatY: Int = 0

    // Live-editable settings
    private var resolutionScale: Int = 1
    private var textureFilterIndex: Int = 0
    private var aspectRatioIndex: Int = 0
    private var pgxpEnabled: Boolean = false
    private var widescreenHack: Boolean = false
    private var trueColor: Boolean = true
    private var msaaMode: Int = 0
    private var downsampleMode: Int = 0
    private var showFpsSpeed: Boolean = false
    private var texReplaceEnable: Boolean = false
    private var texReplaceVram: Boolean = false
    private var texPreload: Boolean = false
    private var texDump: Boolean = false
    private var texDumpVram: Boolean = false
    private var texCache: Boolean = true
    private var achievementsEnabled: Boolean = false
    private var achievementPollHandler: Handler? = null
    private var achievementPollRunnable: Runnable? = null

    // Achievement unlock popup (badge + title/message) shown over the game.
    private val notificationHandler = Handler(Looper.getMainLooper())
    private val notificationQueue = ArrayDeque<Triple<String, String, String>>()
    private var notificationShowing: Boolean = false
    private lateinit var notificationBanner: LinearLayout
    private lateinit var notificationBadge: ImageView
    private lateinit var notificationTitle: TextView
    private lateinit var notificationMessage: TextView

    // In-game XMB quick menu (PS button / back key).
    private lateinit var xmbMenuOverlay: FrameLayout
    private lateinit var xmbMenuList: XmbItemList
    private lateinit var pauseMenuNav: XmbGamepadNavigator
    private var pauseMenuItems: List<XmbItem> = emptyList()
    private var netplayWifiLock: android.net.wifi.WifiManager.WifiLock? = null
    private var editingControls: Boolean = false
    private var inputManager: InputManager? = null
    private var externalControllerConnected: Boolean = false
    private var keyToPs1Button: Map<Int, Int> = emptyMap()
    private var axisToPs1Button: Map<Int, Int> = emptyMap()
    private var hotkeyMappings: Map<InputMapping.HotkeyAction, InputMapping.HotkeyBinding> = emptyMap()
    private var analogDeadzone: Float = AXIS_DEADZONE
    private val pressedKeys = mutableSetOf<Int>()
    private var fastForwardHeldByHotkey: Boolean = false

    private val inputDeviceListener = object : InputManager.InputDeviceListener {
        override fun onInputDeviceAdded(deviceId: Int) {
            updateTouchControlsVisibility()
        }

        override fun onInputDeviceRemoved(deviceId: Int) {
            updateTouchControlsVisibility()
        }

        override fun onInputDeviceChanged(deviceId: Int) {
            updateTouchControlsVisibility()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        instanceId = ++activeInstanceId

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        gamePath = intent.getStringExtra(EXTRA_GAME_PATH).orEmpty()
        bootBios = intent.getBooleanExtra(EXTRA_BOOT_BIOS, false)

        val prefs = PrefsHelper.prefs(this)
        resolutionScale = prefs.getInt(PrefsHelper.KEY_RES_SCALE, 1)
        textureFilterIndex = prefs.getInt(PrefsHelper.KEY_TEX_FILTER, 0)
        aspectRatioIndex = prefs.getInt(PrefsHelper.KEY_ASPECT_RATIO, 0)
        pgxpEnabled = prefs.getBoolean(PrefsHelper.KEY_PGXP, false)
        widescreenHack = prefs.getBoolean(PrefsHelper.KEY_WIDESCREEN, false)
        trueColor = prefs.getBoolean(PrefsHelper.KEY_TRUE_COLOR, true)
        msaaMode = prefs.getInt(PrefsHelper.KEY_MSAA_MODE, 0)
        downsampleMode = prefs.getInt(PrefsHelper.KEY_DOWNSAMPLE_MODE, 0)
        showFpsSpeed = prefs.getBoolean(PrefsHelper.KEY_SHOW_FPS, false)
        touchControlsVisible = prefs.getBoolean(PrefsHelper.KEY_SHOW_TOUCH_CONTROLS, true)
        texReplaceEnable = prefs.getBoolean(PrefsHelper.KEY_TEX_REPLACE_ENABLE, false)
        texReplaceVram = prefs.getBoolean(PrefsHelper.KEY_TEX_REPLACE_VRAM, false)
        texPreload = prefs.getBoolean(PrefsHelper.KEY_TEX_PRELOAD, false)
        texDump = prefs.getBoolean(PrefsHelper.KEY_TEX_DUMP, false)
        texDumpVram = prefs.getBoolean(PrefsHelper.KEY_TEX_DUMP_VRAM, false)
        texCache = prefs.getBoolean(PrefsHelper.KEY_TEX_CACHE, true)
        achievementsEnabled = prefs.getBoolean(PrefsHelper.KEY_ACHIEVEMENTS_ENABLED, false)

        PrefsHelper.ensureResourcesExtracted(this)
        DebugLogger.prepare(this)
        NativeLib.nativeInitialize(filesDir.absolutePath)
        PrefsHelper.applyAllSettingsToNative(this)

        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
        }

        surfaceView = SurfaceView(this).apply {
            holder.addCallback(this@EmulationActivity)
        }
        root.addView(surfaceView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        root.addView(buildTouchOverlay(), FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        root.addView(buildXmbPauseMenu(), FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        setContentView(root)
        hideSystemUI()

        inputManager = (getSystemService(Context.INPUT_SERVICE) as? InputManager)?.also {
            it.registerInputDeviceListener(inputDeviceListener, Handler(Looper.getMainLooper()))
        }
        reloadInputMappings()
        updateTouchControlsVisibility()
    }

    private fun reloadInputMappings() {
        val allBtns = InputMapping.getAllButtonMappings(this)
        val keys = mutableMapOf<Int, Int>()
        val axes = mutableMapOf<Int, Int>()
        for ((ps1Btn, code) in allBtns) {
            if (code > 0) keys[code] = ps1Btn
            else if (code < 0) axes[-code] = ps1Btn
        }
        // Keep standard analog trigger fallback for L2/R2 when still using default keycodes.
        if (allBtns[NativeLib.BTN_L2] == KeyEvent.KEYCODE_BUTTON_L2) {
            axes.putIfAbsent(MotionEvent.AXIS_LTRIGGER, NativeLib.BTN_L2)
            axes.putIfAbsent(MotionEvent.AXIS_BRAKE, NativeLib.BTN_L2)
        }
        if (allBtns[NativeLib.BTN_R2] == KeyEvent.KEYCODE_BUTTON_R2) {
            axes.putIfAbsent(MotionEvent.AXIS_RTRIGGER, NativeLib.BTN_R2)
            axes.putIfAbsent(MotionEvent.AXIS_GAS, NativeLib.BTN_R2)
        }
        keyToPs1Button = keys
        axisToPs1Button = axes
        hotkeyMappings = InputMapping.getAllHotkeys(this)
        analogDeadzone = InputMapping.getDeadzoneFloat(this)
    }

    override fun onResume() {
        super.onResume()
        hideSystemUI()
        if (booted && !paused) {
            NativeLib.nativePause(false)
        }
        // Pick up changes made in Settings while the game was paused.
        achievementsEnabled = PrefsHelper.prefs(this).getBoolean(PrefsHelper.KEY_ACHIEVEMENTS_ENABLED, false)
        if (editingControls) {
            editingControls = false
            reloadControllerOverlay()
        }
        reloadInputMappings()
        updateTouchControlsVisibility()
        startAchievementPolling()
    }

    override fun onPause() {
        super.onPause()
        if (booted && instanceId == activeInstanceId) {
            NativeLib.nativePause(true)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        releaseNetplayWifiLock()
        NativeLib.nativeNetplayLeave()
        inputManager?.unregisterInputDeviceListener(inputDeviceListener)
        stopAchievementPolling()
        notificationHandler.removeCallbacksAndMessages(null)
        if (instanceId == activeInstanceId) {
            NativeLib.nativeSetSurface(null, 0, 0)
            NativeLib.nativeStopEmulation()
        }
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        val frame = holder.surfaceFrame
        NativeLib.nativeSetSurface(holder.surface, frame.width(), frame.height())
        if (!booted) {
            booted = if (bootBios) {
                NativeLib.nativeBootBIOS()
            } else if (gamePath.isNotEmpty()) {
                NativeLib.nativeBootFile(gamePath)
            } else {
                false
            }
        } else if (!paused) {
            NativeLib.nativePause(false)
        }
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        NativeLib.nativeSetSurface(holder.surface, width, height)
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        if (instanceId == activeInstanceId) {
            NativeLib.nativeSetSurface(null, 0, 0)
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (::xmbMenuOverlay.isInitialized && xmbMenuOverlay.visibility == View.VISIBLE) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                if (event.keyCode == KeyEvent.KEYCODE_BACK) {
                    hidePauseMenu()
                    return true
                }
                if (isGamepadEvent(event) && event.repeatCount == 0) {
                    pressedKeys.add(event.keyCode)
                    val pauseHk = hotkeyMappings[InputMapping.HotkeyAction.PAUSE_MENU]
                    val isPauseHotkey = pauseHk != null && pauseHk.isSet && event.keyCode == pauseHk.keyCode &&
                        (pauseHk.modKeyCode == 0 || pressedKeys.contains(pauseHk.modKeyCode))
                    if (isPauseHotkey) {
                        hidePauseMenu()
                        return true
                    }
                }
                if (::pauseMenuNav.isInitialized && pauseMenuNav.onKeyDown(event.keyCode, event))
                    return true
            } else if (event.action == KeyEvent.ACTION_UP) {
                pressedKeys.remove(event.keyCode)
                if (::pauseMenuNav.isInitialized && pauseMenuNav.isNavKey(event.keyCode))
                    return true
            }
            if (isGamepadEvent(event))
                return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (::xmbMenuOverlay.isInitialized && xmbMenuOverlay.visibility == View.VISIBLE) {
            if (::pauseMenuNav.isInitialized && pauseMenuNav.onGenericMotionEvent(event))
                return true
            return true
        }
        return super.dispatchGenericMotionEvent(event)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            if (::xmbMenuOverlay.isInitialized && xmbMenuOverlay.visibility == View.VISIBLE)
                hidePauseMenu()
            else
                showPauseMenu()
            return true
        }
        if (::xmbMenuOverlay.isInitialized && xmbMenuOverlay.visibility == View.VISIBLE) {
            if (isGamepadEvent(event) && event.repeatCount == 0) {
                pressedKeys.add(keyCode)
                val pauseHk = hotkeyMappings[InputMapping.HotkeyAction.PAUSE_MENU]
                val isPauseHotkey = pauseHk != null && pauseHk.isSet && keyCode == pauseHk.keyCode &&
                    (pauseHk.modKeyCode == 0 || pressedKeys.contains(pauseHk.modKeyCode))
                if (isPauseHotkey) {
                    hidePauseMenu()
                    return true
                }
            }
            if (::pauseMenuNav.isInitialized && pauseMenuNav.onKeyDown(keyCode, event))
                return true
            return isGamepadEvent(event) || super.onKeyDown(keyCode, event)
        }
        if (isGamepadEvent(event)) {
            if (!externalControllerConnected) {
                externalControllerConnected = true
                if (::controllerOverlay.isInitialized)
                    controllerOverlay.visibility = View.GONE
            }
            if (event.repeatCount == 0) {
                pressedKeys.add(keyCode)
                if (handleHotkeyDown(keyCode))
                    return true
                val button = mapKeyCodeToPS1Button(keyCode)
                if (button >= 0) {
                    NativeLib.nativeSetControllerButton(0, button, true)
                    return true
                }
            } else if (mapKeyCodeToPS1Button(keyCode) >= 0) {
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        pressedKeys.remove(keyCode)
        if (fastForwardHeldByHotkey) {
            val holdBinding = hotkeyMappings[InputMapping.HotkeyAction.FAST_FORWARD_HOLD]
            if (holdBinding != null && (keyCode == holdBinding.keyCode || keyCode == holdBinding.modKeyCode)) {
                fastForwardHeldByHotkey = false
                fastForward = false
                NativeLib.nativeSetFastForward(false)
            }
        }
        val button = mapKeyCodeToPS1Button(keyCode)
        if (button >= 0 && isGamepadEvent(event)) {
            NativeLib.nativeSetControllerButton(0, button, false)
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    private fun handleHotkeyDown(keyCode: Int): Boolean {
        // Check combo hotkeys first so they take priority over single-button bindings.
        for ((action, binding) in hotkeyMappings) {
            if (binding.modKeyCode != 0 && keyCode == binding.keyCode && pressedKeys.contains(binding.modKeyCode)) {
                executeHotkey(action)
                return true
            }
        }
        for ((action, binding) in hotkeyMappings) {
            if (binding.modKeyCode == 0 && binding.isSet && keyCode == binding.keyCode) {
                executeHotkey(action)
                return true
            }
        }
        return false
    }

    private fun executeHotkey(action: InputMapping.HotkeyAction) {
        when (action) {
            InputMapping.HotkeyAction.PAUSE_MENU -> {
                if (::xmbMenuOverlay.isInitialized && xmbMenuOverlay.visibility == View.VISIBLE)
                    hidePauseMenu()
                else
                    showPauseMenu()
            }
            InputMapping.HotkeyAction.FAST_FORWARD_TOGGLE -> {
                toggleFastForward()
                Toast.makeText(this, if (fastForward) "Fast Forward: ON" else "Fast Forward: OFF", Toast.LENGTH_SHORT).show()
            }
            InputMapping.HotkeyAction.FAST_FORWARD_HOLD -> {
                fastForwardHeldByHotkey = true
                fastForward = true
                NativeLib.nativeSetFastForward(true)
            }
            InputMapping.HotkeyAction.QUICK_SAVE -> {
                NativeLib.nativeSaveState(1)
                Toast.makeText(this, "Salvo no Slot 1", Toast.LENGTH_SHORT).show()
            }
            InputMapping.HotkeyAction.QUICK_LOAD -> {
                NativeLib.nativeLoadState(1)
                Toast.makeText(this, "Carregado Slot 1", Toast.LENGTH_SHORT).show()
            }
            InputMapping.HotkeyAction.UNDO_LOAD -> {
                NativeLib.nativeUndoLoadState()
                Toast.makeText(this, "Load State desfeito", Toast.LENGTH_SHORT).show()
            }
            InputMapping.HotkeyAction.SCREENSHOT -> {
                NativeLib.nativeSaveScreenshot()
                Toast.makeText(this, "Screenshot salva", Toast.LENGTH_SHORT).show()
            }
            InputMapping.HotkeyAction.RESET_CONSOLE -> {
                NativeLib.nativeReset()
                Toast.makeText(this, "Console resetado", Toast.LENGTH_SHORT).show()
            }
            InputMapping.HotkeyAction.TOGGLE_ANALOG -> {
                NativeLib.nativeSetControllerButton(0, NativeLib.BTN_ANALOG, true)
                NativeLib.nativeSetControllerButton(0, NativeLib.BTN_ANALOG, false)
            }
        }
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if ((event.source and InputDevice.SOURCE_JOYSTICK) != InputDevice.SOURCE_JOYSTICK ||
            event.action != MotionEvent.ACTION_MOVE
        ) {
            return super.onGenericMotionEvent(event)
        }

        if (::xmbMenuOverlay.isInitialized && xmbMenuOverlay.visibility == View.VISIBLE) {
            if (::pauseMenuNav.isInitialized && pauseMenuNav.onGenericMotionEvent(event))
                return true
            return true
        }

        if (!externalControllerConnected) {
            externalControllerConnected = true
            if (::controllerOverlay.isInitialized)
                controllerOverlay.visibility = View.GONE
        }

        NativeLib.nativeSetControllerAxis(0, NativeLib.AXIS_LEFT_X, applyDeadzone(event.getAxisValue(MotionEvent.AXIS_X)))
        NativeLib.nativeSetControllerAxis(0, NativeLib.AXIS_LEFT_Y, applyDeadzone(event.getAxisValue(MotionEvent.AXIS_Y)))
        NativeLib.nativeSetControllerAxis(0, NativeLib.AXIS_RIGHT_X, applyDeadzone(event.getAxisValue(MotionEvent.AXIS_Z)))
        NativeLib.nativeSetControllerAxis(0, NativeLib.AXIS_RIGHT_Y, applyDeadzone(event.getAxisValue(MotionEvent.AXIS_RZ)))

        val buttonPressed = mutableMapOf<Int, Boolean>()
        for ((axis, ps1Btn) in axisToPs1Button) {
            val active = event.getAxisValue(axis) > 0.25f
            if (active || buttonPressed[ps1Btn] != true)
                buttonPressed[ps1Btn] = (buttonPressed[ps1Btn] == true) || active
        }
        for ((ps1Btn, pressed) in buttonPressed) {
            NativeLib.nativeSetControllerButton(0, ps1Btn, pressed)
        }

        val hatX = event.getAxisValue(MotionEvent.AXIS_HAT_X).let {
            when {
                it < -0.5f -> -1
                it > 0.5f -> 1
                else -> 0
            }
        }
        if (hatX != dpadHatX) {
            NativeLib.nativeSetControllerButton(0, NativeLib.BTN_LEFT, hatX == -1)
            NativeLib.nativeSetControllerButton(0, NativeLib.BTN_RIGHT, hatX == 1)
            dpadHatX = hatX
        }

        val hatY = event.getAxisValue(MotionEvent.AXIS_HAT_Y).let {
            when {
                it < -0.5f -> -1
                it > 0.5f -> 1
                else -> 0
            }
        }
        if (hatY != dpadHatY) {
            NativeLib.nativeSetControllerButton(0, NativeLib.BTN_UP, hatY == -1)
            NativeLib.nativeSetControllerButton(0, NativeLib.BTN_DOWN, hatY == 1)
            dpadHatY = hatY
        }

        return true
    }

    private fun applyDeadzone(value: Float): Float = if (abs(value) < analogDeadzone) 0f else value

    private fun isGamepadEvent(event: KeyEvent): Boolean {
        val src = event.source
        return KeyEvent.isGamepadButton(event.keyCode) ||
            (src and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
            (src and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK ||
            (src and InputDevice.SOURCE_DPAD) == InputDevice.SOURCE_DPAD
    }

    private fun mapKeyCodeToPS1Button(keyCode: Int): Int = keyToPs1Button[keyCode] ?: -1

    private fun buildTouchOverlay(): FrameLayout {
        val rootOverlay = FrameLayout(this)

        // Top-center achievement unlock popup: badge icon, title and description.
        notificationBanner = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(8), dp(14), dp(8))
            background = pillDrawable(Color.argb(0xE6, 0x1E, 0x22, 0x2A), Color.argb(0xEE, 0x58, 0xA6, 0xFF))
            visibility = View.GONE
        }
        notificationBadge = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(0, 0, dp(10), 0)
        }
        notificationBanner.addView(notificationBadge, LinearLayout.LayoutParams(dp(44), dp(44)))
        val notificationTextColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        notificationTitle = TextView(this).apply {
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
        }
        notificationMessage = TextView(this).apply {
            textSize = 12f
            setTextColor(Color.parseColor("#C9D1D9"))
            maxLines = 2
        }
        notificationTextColumn.addView(notificationTitle)
        notificationTextColumn.addView(notificationMessage)
        notificationBanner.addView(notificationTextColumn)
        rootOverlay.addView(
            notificationBanner,
            FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
                topMargin = dp(56)
            }
        )

        // Virtual PlayStation controller, using the layout saved by the controller editor
        // (positions on the 1920x1080 reference grid, per-button size and pad opacity).
        controllerOverlay = Ps1OverlayLayout(this).apply {
            clipChildren = false
            clipToPadding = false
        }
        reloadControllerOverlay()

        rootOverlay.addView(controllerOverlay, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        updateTouchControlsVisibility()
        return rootOverlay
    }

    private fun hasExternalController(): Boolean {
        for (deviceId in InputDevice.getDeviceIds()) {
            val device = InputDevice.getDevice(deviceId) ?: continue
            if (device.isVirtual)
                continue
            val sources = device.sources
            val isGamepad = (sources and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
                (sources and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
            if (isGamepad)
                return true
        }
        return false
    }

    private fun updateTouchControlsVisibility() {
        externalControllerConnected = hasExternalController()
        if (!::controllerOverlay.isInitialized)
            return
        val show = touchControlsVisible && !externalControllerConnected
        controllerOverlay.visibility = if (show) View.VISIBLE else View.GONE
    }

    private fun reloadControllerOverlay() {
        if (!::controllerOverlay.isInitialized)
            return
        controls = ControllerLayout.load(this)
        controllerOverlay.removeAllViews()
        for (control in controls) {
            val view = when (control.shape) {
                ControlShape.STICK -> VirtualAnalogStickView(
                    this@EmulationActivity,
                    control.axisX,
                    control.axisY,
                    control.drawableRes,
                    control.knobDrawableRes
                )
                ControlShape.DPAD -> VirtualDpadView(this@EmulationActivity)
                else -> ps1Button(control.label, control.nativeButton, control.drawableRes)
            }
            controllerOverlay.addAt(
                view,
                control.left.toInt(),
                control.top.toInt(),
                control.scaledWidth.toInt(),
                control.scaledHeight.toInt()
            )
        }
        controllerOverlay.alpha = ControllerLayout.opacity(this)
    }

    /** A virtual button styled by its own vector drawable (res/drawable/btn_*.xml). */
    private fun ps1Button(label: String, ps1Button: Int, drawableRes: Int): ImageView {
        return ImageView(this).apply {
            contentDescription = label
            scaleType = ImageView.ScaleType.FIT_CENTER
            setImageResource(drawableRes)
            setOnTouchListener { v, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                        v.isPressed = true
                        v.alpha = 0.6f
                        v.scaleX = 0.94f
                        v.scaleY = 0.94f
                        NativeLib.nativeSetControllerButton(0, ps1Button, true)
                        true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> {
                        v.isPressed = false
                        v.alpha = 1f
                        v.scaleX = 1f
                        v.scaleY = 1f
                        NativeLib.nativeSetControllerButton(0, ps1Button, false)
                        true
                    }
                    else -> false
                }
            }
        }
    }

    // Strictly square XMB controls: no circles, no pills.
    private fun circleDrawable(fillColor: Int, strokeColor: Int): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(2).toFloat()
            setColor(fillColor)
            setStroke(dp(1).coerceAtLeast(1), strokeColor)
        }
    }

    private fun pillDrawable(fillColor: Int, strokeColor: Int): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(2).toFloat()
            setColor(fillColor)
            setStroke(dp(1).coerceAtLeast(1), strokeColor)
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    /** Lays children out using the reference overlay XML coordinates (1920x1080, 16:9). */
    private class Ps1OverlayLayout(context: Context) : FrameLayout(context) {

        fun addAt(child: View, x: Int, y: Int, width: Int, height: Int) {
            child.tag = intArrayOf(x, y, width, height)
            addView(child)
        }

        private fun boundsOf(index: Int): IntArray? = getChildAt(index).tag as? IntArray

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            val width = MeasureSpec.getSize(widthMeasureSpec)
            val height = MeasureSpec.getSize(heightMeasureSpec)
            val scale = min(width / 1920f, height / 1080f)
            for (i in 0 until childCount) {
                val bounds = boundsOf(i) ?: continue
                val childWidth = (bounds[2] * scale).toInt().coerceAtLeast(1)
                val childHeight = (bounds[3] * scale).toInt().coerceAtLeast(1)
                getChildAt(i).measure(
                    MeasureSpec.makeMeasureSpec(childWidth, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(childHeight, MeasureSpec.EXACTLY)
                )
            }
        }

        override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
            val width = right - left
            val height = bottom - top
            val scale = min(width / 1920f, height / 1080f)
            val offsetX = (width - 1920f * scale) / 2f
            val offsetY = (height - 1080f * scale) / 2f
            for (i in 0 until childCount) {
                val bounds = boundsOf(i) ?: continue
                val child = getChildAt(i)
                val childLeft = (offsetX + bounds[0] * scale).toInt()
                val childTop = (offsetY + bounds[1] * scale).toInt()
                child.layout(childLeft, childTop, childLeft + child.measuredWidth, childTop + child.measuredHeight)
            }
        }
    }

    private inner class VirtualDpadView(context: Context) : FrameLayout(context) {

        private val upView = dpadImage(R.drawable.btn_dpad_up)
        private val downView = dpadImage(R.drawable.btn_dpad_down)
        private val leftView = dpadImage(R.drawable.btn_dpad_left)
        private val rightView = dpadImage(R.drawable.btn_dpad_right)

        private var upPressed = false
        private var downPressed = false
        private var leftPressed = false
        private var rightPressed = false

        init {
            addView(upView)
            addView(downView)
            addView(leftView)
            addView(rightView)

            setOnTouchListener { _, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_MOVE -> {
                        val halfW = (width / 2f).coerceAtLeast(1f)
                        val halfH = (height / 2f).coerceAtLeast(1f)
                        val nx = (event.x - halfW) / halfW
                        val ny = (event.y - halfH) / halfH
                        if (hypot(nx, ny) < 0.16f) {
                            updateDirections(false, false, false, false)
                        } else {
                            updateDirections(
                                up = ny < -0.35f,
                                down = ny > 0.35f,
                                left = nx < -0.35f,
                                right = nx > 0.35f
                            )
                        }
                        true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> {
                        updateDirections(false, false, false, false)
                        true
                    }
                    else -> false
                }
            }
        }

        private fun dpadImage(resId: Int): ImageView = ImageView(context).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setImageResource(resId)
        }

        private fun updateDirections(up: Boolean, down: Boolean, left: Boolean, right: Boolean) {
            if (up != upPressed) {
                upPressed = up
                setButtonVisual(upView, up)
                NativeLib.nativeSetControllerButton(0, NativeLib.BTN_UP, up)
            }
            if (down != downPressed) {
                downPressed = down
                setButtonVisual(downView, down)
                NativeLib.nativeSetControllerButton(0, NativeLib.BTN_DOWN, down)
            }
            if (left != leftPressed) {
                leftPressed = left
                setButtonVisual(leftView, left)
                NativeLib.nativeSetControllerButton(0, NativeLib.BTN_LEFT, left)
            }
            if (right != rightPressed) {
                rightPressed = right
                setButtonVisual(rightView, right)
                NativeLib.nativeSetControllerButton(0, NativeLib.BTN_RIGHT, right)
            }
        }

        private fun setButtonVisual(view: ImageView, pressed: Boolean) {
            view.alpha = if (pressed) 0.6f else 1f
            val s = if (pressed) 0.94f else 1f
            view.scaleX = s
            view.scaleY = s
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            val w = MeasureSpec.getSize(widthMeasureSpec)
            val h = MeasureSpec.getSize(heightMeasureSpec)
            val vw = (w * 0.307f).toInt().coerceAtLeast(1)
            val vh = (h * 0.387f).toInt().coerceAtLeast(1)
            val hw = (w * 0.387f).toInt().coerceAtLeast(1)
            val hh = (h * 0.347f).toInt().coerceAtLeast(1)
            upView.measure(MeasureSpec.makeMeasureSpec(vw, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(vh, MeasureSpec.EXACTLY))
            downView.measure(MeasureSpec.makeMeasureSpec(vw, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(vh, MeasureSpec.EXACTLY))
            leftView.measure(MeasureSpec.makeMeasureSpec(hw, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(hh, MeasureSpec.EXACTLY))
            rightView.measure(MeasureSpec.makeMeasureSpec(hw, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(hh, MeasureSpec.EXACTLY))
        }

        override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
            val w = right - left
            val h = bottom - top
            val cx = w / 2
            val cy = h / 2

            val uw = upView.measuredWidth
            val uh = upView.measuredHeight
            upView.layout(cx - uw / 2, 0, cx - uw / 2 + uw, uh)

            val dw = downView.measuredWidth
            val dh = downView.measuredHeight
            downView.layout(cx - dw / 2, h - dh, cx - dw / 2 + dw, h)

            val lw = leftView.measuredWidth
            val lh = leftView.measuredHeight
            leftView.layout(0, cy - lh / 2, lw, cy - lh / 2 + lh)

            val rw = rightView.measuredWidth
            val rh = rightView.measuredHeight
            rightView.layout(w - rw, cy - rh / 2, w, cy - rh / 2 + rh)
        }
    }

    private inner class VirtualAnalogStickView(
        context: Context,
        private val axisX: Int,
        private val axisY: Int,
        baseDrawableRes: Int,
        knobDrawableRes: Int
    ) : FrameLayout(context) {

        private var knobSizePx = dp(56)
        private val knobView: ImageView

        init {
            clipChildren = false
            clipToPadding = false

            val baseView = ImageView(context).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                setImageResource(baseDrawableRes)
            }
            addView(baseView, LayoutParams(MATCH_PARENT, MATCH_PARENT))

            knobView = ImageView(context).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                setImageResource(knobDrawableRes)
            }
            addView(knobView, LayoutParams(knobSizePx, knobSizePx, Gravity.CENTER))

            setOnTouchListener { _, event ->
                val cx = width / 2f
                val cy = height / 2f
                val maxRadius = (min(width, height) * 0.25f).coerceAtLeast(1f)

                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                        var dx = event.x - cx
                        var dy = event.y - cy
                        val dist = hypot(dx, dy)
                        if (dist > maxRadius) {
                            val scale = maxRadius / dist
                            dx *= scale
                            dy *= scale
                        }
                        knobView.translationX = dx
                        knobView.translationY = dy
                        NativeLib.nativeSetControllerAxis(0, axisX, (dx / maxRadius).coerceIn(-1f, 1f))
                        NativeLib.nativeSetControllerAxis(0, axisY, (dy / maxRadius).coerceIn(-1f, 1f))
                        true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        knobView.translationX = 0f
                        knobView.translationY = 0f
                        NativeLib.nativeSetControllerAxis(0, axisX, 0f)
                        NativeLib.nativeSetControllerAxis(0, axisY, 0f)
                        true
                    }
                    else -> false
                }
            }
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val w = MeasureSpec.getSize(widthMeasureSpec)
            val h = MeasureSpec.getSize(heightMeasureSpec)
            val newKnobSize = (min(w, h) * 0.67f).toInt().coerceAtLeast(1)
            if (newKnobSize != knobSizePx) {
                knobSizePx = newKnobSize
                val params = knobView.layoutParams as LayoutParams
                params.width = knobSizePx
                params.height = knobSizePx
                knobView.layoutParams = params
            }
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }

    private fun toggleFastForward() {
        fastForward = !fastForward
        NativeLib.nativeSetFastForward(fastForward)
    }

    private fun applyCurrentGraphicsSettings() {
        NativeLib.nativeApplyGraphicsSettings(
            resolutionScale,
            textureFilterIndex,
            pgxpEnabled,
            widescreenHack,
            aspectRatioIndex,
            trueColor,
            showFpsSpeed,
            showFpsSpeed,
            msaaMode,
            downsampleMode
        )
    }

    private fun resumeFromMenu() {
        paused = false
        if (::xmbMenuOverlay.isInitialized) {
            if (xmbMenuOverlay.visibility == View.VISIBLE)
                XmbSound.back(this)
            xmbMenuOverlay.visibility = View.GONE
        }
        NativeLib.nativePause(false)
        hideSystemUI()
    }

    private fun hidePauseMenu() {
        resumeFromMenu()
    }

    private fun buildXmbPauseMenu(): FrameLayout {
        xmbMenuOverlay = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#EB0B0F17"))
            visibility = View.GONE
            isClickable = true
        }

        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(18), dp(22), dp(10))
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val headerText = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        headerText.addView(TextView(this).apply {
            text = "PirateStation"
            textSize = 17f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            Xmb.shadow(this)
        })
        headerText.addView(TextView(this).apply {
            text = if (bootBios) "BIOS • gerenciador" else gamePath.substringAfterLast('/')
            textSize = 11f
            setTextColor(0xAAFFFFFF.toInt())
            typeface = Typeface.MONOSPACE
            Xmb.shadow(this)
        })
        header.addView(headerText, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        column.addView(header)

        xmbMenuList = XmbItemList(this).apply {
            onItemActivated = { index ->
                XmbSound.select(this@EmulationActivity)
                pauseMenuItems.getOrNull(index)?.action?.invoke()
            }
            onSelectionChanged = { XmbSound.scroll(this@EmulationActivity) }
        }
        column.addView(xmbMenuList, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))

        xmbMenuOverlay.addView(column, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        pauseMenuNav = XmbGamepadNavigator(this, null, xmbMenuList) { hidePauseMenu() }
        return xmbMenuOverlay
    }

    private fun showPauseMenu() {
        if (!::xmbMenuOverlay.isInitialized)
            return

        paused = true
        NativeLib.nativePause(true)
        XmbSound.systemBrowse(this)
        pauseMenuItems = buildPauseMenuItems()
        xmbMenuList.setItems(pauseMenuItems, 0)
        xmbMenuOverlay.visibility = View.VISIBLE
    }

    private fun buildPauseMenuItems(): List<XmbItem> {
        val items = mutableListOf<XmbItem>()
        items.add(XmbItem("Retomar", "Continuar o jogo", "▶", Xmb.PS1_TRIANGLE) { hidePauseMenu() })
        items.add(XmbItem("Save / Load State", "Salvar, carregar ou desfazer estado", "MEM", Xmb.ACCENT,
            iconAsset = Xmb.ICON_SAVESTATE_INGAME) {
            showSaveStateMenuDialog()
        })
        items.add(XmbItem(
            "Fast Forward", if (fastForward) "Ativado" else "Desativado",
            if (fastForward) "ON" else "OFF", Xmb.PS1_YELLOW,
            iconAsset = Xmb.ICON_FASTFORWARD_INGAME
        ) {
            toggleFastForward()
            hidePauseMenu()
        })
        items.add(XmbItem("Gráficos e Texturas", "Resolução, PGXP, proporção e texturas (ao vivo)", "GPU", Xmb.PS1_SQUARE,
            iconAsset = Xmb.ICON_GRAPHICS_INGAME) {
            showLiveGraphicsAndTexturesDialog()
        })
        if (!bootBios) {
            items.add(XmbItem("Configurações do Jogo", "Sobrescrever ajustes apenas para este jogo", "INI", Xmb.ACCENT,
                iconAsset = Xmb.ICON_UI) {
                val info = NativeLib.nativeGetRunningGameInfo()
                if (info.size >= 2 && info[0].isNotEmpty()) {
                    startActivity(Intent(this, SettingsActivity::class.java).apply {
                        putExtra(SettingsActivity.EXTRA_GAME_SERIAL, info[0])
                        putExtra(SettingsActivity.EXTRA_GAME_TITLE, info[1])
                    })
                } else {
                    Toast.makeText(this, "Serial do jogo indisponível", Toast.LENGTH_SHORT).show()
                }
            })
        }
        items.add(XmbItem("Conquistas", "Lista de conquistas do RetroAchievements", "RA", Xmb.PS1_YELLOW,
            iconAsset = Xmb.ICON_ACHIEVEMENTS_INGAME) {
            showAchievementsDialog()
        })
        items.add(XmbItem("Cheats", "Abrir o menu de cheats do DuckStation", "CHT", Color.WHITE,
            iconAsset = Xmb.ICON_CHEATS_INGAME) {
            showCheatsDialog()
        })
        items.add(XmbItem("Trocar Disco", "Avançar ou voltar disco do jogo", "DISC", Color.WHITE,
            iconAsset = Xmb.ICON_DISC_INGAME) {
            showDiscSwitchDialog()
        })
        items.add(XmbItem("Netplay LAN", "Host, conectar e status de sessão LAN", "NET", Xmb.ACCENT,
            iconAsset = Xmb.ICON_UI) {
            showNetplayDialog()
        })
        items.add(XmbItem("Resetar Console", "Reiniciar o console emulado", "RESET", Xmb.PS1_CIRCLE,
            iconAsset = Xmb.ICON_RESET_INGAME) {
            NativeLib.nativeReset()
            hidePauseMenu()
        })
        items.add(XmbItem("Editar Controles", "Mover, redimensionar e ajustar opacidade", "PAD", Xmb.PS1_CIRCLE,
            iconAsset = Xmb.ICON_CONTROLLER_INGAME) {
            editingControls = true
            startActivity(Intent(this, ControllerEditorActivity::class.java))
        })
        items.add(XmbItem("Sair do Jogo", "Encerrar a emulação", "EXIT", Xmb.PS1_CROSS,
            iconAsset = Xmb.ICON_EXIT_INGAME) {
            xmbMenuOverlay.visibility = View.GONE
            finish()
        })
        return items
    }

    private fun acquireNetplayWifiLock() {
        try {
            if (netplayWifiLock?.isHeld == true) return
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? android.net.wifi.WifiManager ?: return
            val mode = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                android.net.wifi.WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                @Suppress("DEPRECATION")
                android.net.wifi.WifiManager.WIFI_MODE_FULL_HIGH_PERF
            }
            val lock = wm.createWifiLock(mode, "PirateStation:Netplay")
            lock.setReferenceCounted(false)
            lock.acquire()
            netplayWifiLock = lock
        } catch (_: Exception) {
        }
    }

    private fun releaseNetplayWifiLock() {
        try {
            if (netplayWifiLock?.isHeld == true) {
                netplayWifiLock?.release()
            }
            netplayWifiLock = null
        } catch (_: Exception) {
        }
    }

    private fun getLocalLanIpAddress(): String {
        return try {
            val interfaces = java.net.NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            for (intf in interfaces) {
                if (!intf.isUp || intf.isLoopback) continue
                for (addr in intf.inetAddresses.toList()) {
                    if (!addr.isLoopbackAddress && addr is java.net.Inet4Address) {
                        val ip = addr.hostAddress ?: continue
                        if (!ip.startsWith("127.")) return ip
                    }
                }
            }
            "indisponível"
        } catch (_: Exception) {
            "indisponível"
        }
    }

    private fun showNetplayDialog() {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        val localIp = getLocalLanIpAddress()
        val ipBanner = TextView(this).apply {
            text = "Seu IP LAN: $localIp"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#58A6FF"))
            setPadding(0, 0, 0, dp(4))
        }
        layout.addView(ipBanner)

        val statusView = TextView(this).apply {
            text = NativeLib.nativeNetplayGetStatus()
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setTextColor(Color.parseColor("#B8C7DC"))
            setPadding(0, 0, 0, dp(10))
        }
        layout.addView(statusView)

        fun labeledInput(label: String, defaultText: String, hintText: String = ""): EditText {
            layout.addView(TextView(this).apply {
                text = label
                textSize = 12f
                setTextColor(Color.WHITE)
            })
            return EditText(this).apply {
                if (defaultText.isNotEmpty()) setText(defaultText)
                if (hintText.isNotEmpty()) hint = hintText
                setTextColor(Color.WHITE)
                setHintTextColor(Color.parseColor("#7A8BA3"))
                setSingleLine(true)
                layout.addView(this)
            }
        }

        val portInput = labeledInput("Porta UDP (Host / Bind local):", "7000")
        val delayInput = labeledInput("Input Delay (frames, 2..20):", "6")
        val endpointInput = labeledInput(
            "Endpoint do Host (IP:Porta para Guest):",
            "",
            "Aguardando Host na LAN ou digite IP:7000"
        )
        val sessionIdInput = labeledInput("Session ID (opcional, hex ou decimal):", "")

        fun parseSessionId(): Int {
            val raw = sessionIdInput.text.toString().trim()
            if (raw.isEmpty()) return 0
            return try {
                if (raw.startsWith("0x", ignoreCase = true)) {
                    raw.substring(2).toLong(16).toInt()
                } else {
                    raw.toInt()
                }
            } catch (_: NumberFormatException) {
                0
            }
        }

        val hostBtn = TextView(this).apply {
            text = "Iniciar Host LAN"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = pillDrawable(Color.parseColor("#2A4D8F"), Color.parseColor("#58A6FF"))
            setPadding(dp(14), dp(10), dp(14), dp(10))
            setOnClickListener {
                val port = portInput.text.toString().trim().toIntOrNull() ?: 7000
                val delay = delayInput.text.toString().trim().toIntOrNull() ?: 6
                acquireNetplayWifiLock()
                val ok = NativeLib.nativeNetplayStartHostWithId(port, delay, parseSessionId())
                if (ok && localIp.count { it == '.' } == 3) {
                    NativeLib.nativeNetplayAnnounceLan("$localIp:$port")
                } else if (!ok) {
                    releaseNetplayWifiLock()
                }
                statusView.text = NativeLib.nativeNetplayGetStatus()
                Toast.makeText(
                    this@EmulationActivity,
                    if (ok) "Host LAN iniciado em $localIp:$port" else "Falha ao iniciar Host LAN",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
        layout.addView(hostBtn, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            topMargin = dp(10)
        })

        val joinBtn = TextView(this).apply {
            text = "Conectar ao Host (Guest)"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = pillDrawable(Color.parseColor("#244A3A"), Color.parseColor("#4EC98B"))
            setPadding(dp(14), dp(10), dp(14), dp(10))
            setOnClickListener {
                val endpoint = endpointInput.text.toString().trim()
                if (endpoint.isEmpty()) {
                    Toast.makeText(
                        this@EmulationActivity,
                        "Aguarde encontrar o Host na LAN ou digite IP:Porta",
                        Toast.LENGTH_SHORT
                    ).show()
                    return@setOnClickListener
                }
                val bindPort = portInput.text.toString().trim().toIntOrNull() ?: 0
                val delay = delayInput.text.toString().trim().toIntOrNull() ?: 6
                acquireNetplayWifiLock()
                val ok = NativeLib.nativeNetplayJoinHostWithId(endpoint, bindPort, delay, parseSessionId())
                if (!ok) releaseNetplayWifiLock()
                statusView.text = NativeLib.nativeNetplayGetStatus()
                Toast.makeText(
                    this@EmulationActivity,
                    if (ok) "Conectando a $endpoint" else "Falha ao conectar em $endpoint",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
        layout.addView(joinBtn, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            topMargin = dp(8)
        })

        val refreshBtn = TextView(this).apply {
            text = "Atualizar Status"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = pillDrawable(Color.parseColor("#243040"), Color.parseColor("#8FA0B8"))
            setPadding(dp(14), dp(10), dp(14), dp(10))
            setOnClickListener {
                NativeLib.nativeNetplayPump()
                statusView.text = NativeLib.nativeNetplayGetStatus()
            }
        }
        layout.addView(refreshBtn, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            topMargin = dp(8)
        })

        val leaveBtn = TextView(this).apply {
            text = "Encerrar Sessão Netplay"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = pillDrawable(Color.parseColor("#4A2B2B"), Color.parseColor("#E06C75"))
            setPadding(dp(14), dp(10), dp(14), dp(10))
            setOnClickListener {
                NativeLib.nativeNetplayLeave()
                releaseNetplayWifiLock()
                statusView.text = NativeLib.nativeNetplayGetStatus()
                Toast.makeText(this@EmulationActivity, "Sessão encerrada", Toast.LENGTH_SHORT).show()
            }
        }
        layout.addView(leaveBtn, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            topMargin = dp(8)
        })

        val scroll = ScrollView(this).apply { addView(layout) }
        val dialog = XmbDialog.show(
            activity = this,
            title = "Netplay LAN",
            iconAsset = Xmb.ICON_UI,
            customContent = scroll,
            secondaryLabel = "Fechar",
            onSecondary = { resumeFromMenu() },
            onCancel = { resumeFromMenu() }
        )

        val pollHandler = Handler(Looper.getMainLooper())
        var autoFilledEndpoint = false
        val pollTask = object : Runnable {
            override fun run() {
                if (!dialog.isShowing) return
                NativeLib.nativeNetplayPump()
                val status = NativeLib.nativeNetplayGetStatus()
                statusView.text = status
                if (status.contains("running=1")) {
                    ipBanner.text = "Seu IP LAN: $localIp • CONECTADO!"
                    ipBanner.setTextColor(Color.parseColor("#4EC98B"))
                } else if (status == "idle" || status.startsWith("error")) {
                    val discovered = NativeLib.nativeNetplayDiscoverLanHost()
                    if (discovered.isNotEmpty()) {
                        ipBanner.text = "Seu IP LAN: $localIp • Host encontrado: $discovered"
                        ipBanner.setTextColor(Color.parseColor("#4EC98B"))
                        if (!autoFilledEndpoint && endpointInput.text.toString().trim().isEmpty()) {
                            endpointInput.setText(discovered)
                            autoFilledEndpoint = true
                        }
                    }
                }
                pollHandler.postDelayed(this, 300)
            }
        }
        pollHandler.postDelayed(pollTask, 300)
        dialog.setOnDismissListener {
            pollHandler.removeCallbacks(pollTask)
        }
    }

    private fun showDiscSwitchDialog() {
        val options = arrayOf("Próximo Disco", "Disco Anterior")
        XmbDialog.showItems(
            activity = this,
            title = "Trocar Disco",
            iconAsset = Xmb.ICON_DISC_INGAME,
            items = options,
            onCancel = { resumeFromMenu() }
        ) { which ->
            NativeLib.nativeSwitchDisc(which == 0)
            resumeFromMenu()
        }
    }

    private fun showSaveStateMenuDialog() {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        lateinit var dialog: Dialog

        for (slot in 1..5) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(5), 0, dp(5))
            }
            val label = TextView(this).apply {
                text = "Slot $slot"
                textSize = 15f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
            }
            row.addView(label, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))

            val saveBtn = TextView(this).apply {
                text = "Salvar"
                textSize = 13f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
                background = pillDrawable(Color.parseColor("#2A4D8F"), Color.parseColor("#58A6FF"))
                setPadding(dp(14), dp(7), dp(14), dp(7))
                setOnClickListener {
                    NativeLib.nativeSaveState(slot)
                    Toast.makeText(this@EmulationActivity, "Salvo no Slot $slot", Toast.LENGTH_SHORT).show()
                    dialog.dismiss()
                    resumeFromMenu()
                }
            }
            row.addView(saveBtn, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                rightMargin = dp(8)
            })

            val loadBtn = TextView(this).apply {
                text = "Carregar"
                textSize = 13f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
                background = pillDrawable(Color.parseColor("#243040"), Color.parseColor("#8FA0B8"))
                setPadding(dp(14), dp(7), dp(14), dp(7))
                setOnClickListener {
                    NativeLib.nativeLoadState(slot)
                    Toast.makeText(this@EmulationActivity, "Carregado Slot $slot", Toast.LENGTH_SHORT).show()
                    dialog.dismiss()
                    resumeFromMenu()
                }
            }
            row.addView(loadBtn, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
            layout.addView(row)
        }

        val undoBtn = TextView(this).apply {
            text = "Desfazer Último Load State"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = pillDrawable(Color.parseColor("#4A2B2B"), Color.parseColor("#E06C75"))
            setPadding(dp(14), dp(10), dp(14), dp(10))
            setOnClickListener {
                NativeLib.nativeUndoLoadState()
                Toast.makeText(this@EmulationActivity, "Load State desfeito", Toast.LENGTH_SHORT).show()
                dialog.dismiss()
                resumeFromMenu()
            }
        }
        layout.addView(undoBtn, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            topMargin = dp(10)
        })

        val scroll = ScrollView(this).apply { addView(layout) }
        dialog = XmbDialog.show(
            activity = this,
            title = "Save / Load State",
            iconAsset = Xmb.ICON_SAVESTATE_INGAME,
            customContent = scroll,
            secondaryLabel = "Fechar",
            onSecondary = { resumeFromMenu() },
            onCancel = { resumeFromMenu() }
        )
    }

    private fun applyCurrentTextureSettings() {
        // Texture dumping/replacements require the texture cache, so keep it enabled while a feature is active.
        if (!texCache && (texReplaceEnable || texReplaceVram || texPreload || texDump || texDumpVram)) {
            texCache = true
            PrefsHelper.prefs(this).edit().putBoolean(PrefsHelper.KEY_TEX_CACHE, true).apply()
        }

        NativeLib.nativeApplyTextureSettings(
            texReplaceEnable,
            texReplaceVram,
            texPreload,
            texDump,
            texDumpVram,
            texCache,
            PrefsHelper.getTexturesDir(this)
        )
    }

    private fun showLiveGraphicsAndTexturesDialog(selectedIndex: Int = 0) {
        val options = arrayOf(
            "Resolution Scale (${resolutionScale}x)",
            "PGXP (${if (pgxpEnabled) "On" else "Off"})",
            "Widescreen Hack (${if (widescreenHack) "On" else "Off"})",
            "Aspect Ratio (${PrefsHelper.ASPECT_RATIO_LABELS[aspectRatioIndex.coerceIn(0, 3)]})",
            "MSAA / SSAA (${PrefsHelper.MSAA_MODE_LABELS[msaaMode.coerceIn(0, 6)]})",
            "Downsampling (${PrefsHelper.DOWNSAMPLE_MODE_LABELS[downsampleMode.coerceIn(0, 2)]})",
            "Show FPS & Speed (${if (showFpsSpeed) "On" else "Off"})",
            "Enable Texture Cache (${if (texCache) "On" else "Off"})",
            "Dump Textures (${if (texDump) "On" else "Off"})",
            "Dump VRAM Writes (${if (texDumpVram) "On" else "Off"})",
            "Enable Texture Replacements (${if (texReplaceEnable) "On" else "Off"})",
            "Preload Textures (${if (texPreload) "On" else "Off"})"
        )
        XmbDialog.showItems(
            activity = this,
            title = "Gráficos e Texturas (Ao Vivo)",
            iconAsset = Xmb.ICON_GRAPHICS_INGAME,
            items = options,
            selectedIndex = selectedIndex,
            cancelLabel = "Voltar",
            onCancel = null
        ) { which ->
            when (which) {
                0 -> {
                    XmbDialog.showItems(
                        activity = this,
                        title = "Resolution Scale",
                        iconAsset = Xmb.ICON_GRAPHICS_INGAME,
                        items = PrefsHelper.RESOLUTION_LABELS,
                        selectedIndex = PrefsHelper.RESOLUTION_SCALES.indexOf(resolutionScale).coerceAtLeast(0),
                        cancelLabel = "Voltar",
                        onCancel = { showLiveGraphicsAndTexturesDialog(which) }
                    ) { idx ->
                        resolutionScale = PrefsHelper.RESOLUTION_SCALES[idx]
                        PrefsHelper.prefs(this).edit().putInt(PrefsHelper.KEY_RES_SCALE, resolutionScale).apply()
                        applyCurrentGraphicsSettings()
                        showLiveGraphicsAndTexturesDialog(which)
                    }
                }
                1 -> {
                    pgxpEnabled = !pgxpEnabled
                    PrefsHelper.prefs(this).edit().putBoolean(PrefsHelper.KEY_PGXP, pgxpEnabled).apply()
                    applyCurrentGraphicsSettings()
                    showLiveGraphicsAndTexturesDialog(which)
                }
                2 -> {
                    widescreenHack = !widescreenHack
                    PrefsHelper.prefs(this).edit().putBoolean(PrefsHelper.KEY_WIDESCREEN, widescreenHack).apply()
                    applyCurrentGraphicsSettings()
                    showLiveGraphicsAndTexturesDialog(which)
                }
                3 -> {
                    XmbDialog.showItems(
                        activity = this,
                        title = "Aspect Ratio",
                        iconAsset = Xmb.ICON_GRAPHICS_INGAME,
                        items = PrefsHelper.ASPECT_RATIO_LABELS,
                        selectedIndex = aspectRatioIndex.coerceIn(0, 3),
                        cancelLabel = "Voltar",
                        onCancel = { showLiveGraphicsAndTexturesDialog(which) }
                    ) { idx ->
                        aspectRatioIndex = idx
                        PrefsHelper.prefs(this).edit().putInt(PrefsHelper.KEY_ASPECT_RATIO, aspectRatioIndex).apply()
                        applyCurrentGraphicsSettings()
                        showLiveGraphicsAndTexturesDialog(which)
                    }
                }
                4 -> {
                    XmbDialog.showItems(
                        activity = this,
                        title = "Antialiasing (MSAA / SSAA)",
                        iconAsset = Xmb.ICON_GRAPHICS_INGAME,
                        items = PrefsHelper.MSAA_MODE_LABELS,
                        selectedIndex = msaaMode.coerceIn(0, 6),
                        cancelLabel = "Voltar",
                        onCancel = { showLiveGraphicsAndTexturesDialog(which) }
                    ) { idx ->
                        msaaMode = idx
                        PrefsHelper.prefs(this).edit().putInt(PrefsHelper.KEY_MSAA_MODE, idx).apply()
                        applyCurrentGraphicsSettings()
                        showLiveGraphicsAndTexturesDialog(which)
                    }
                }
                5 -> {
                    XmbDialog.showItems(
                        activity = this,
                        title = "Downsampling (SSAA / Adaptativo)",
                        iconAsset = Xmb.ICON_GRAPHICS_INGAME,
                        items = PrefsHelper.DOWNSAMPLE_MODE_LABELS,
                        selectedIndex = downsampleMode.coerceIn(0, 2),
                        cancelLabel = "Voltar",
                        onCancel = { showLiveGraphicsAndTexturesDialog(which) }
                    ) { idx ->
                        downsampleMode = idx
                        PrefsHelper.prefs(this).edit().putInt(PrefsHelper.KEY_DOWNSAMPLE_MODE, idx).apply()
                        applyCurrentGraphicsSettings()
                        showLiveGraphicsAndTexturesDialog(which)
                    }
                }
                6 -> {
                    showFpsSpeed = !showFpsSpeed
                    PrefsHelper.prefs(this).edit().putBoolean(PrefsHelper.KEY_SHOW_FPS, showFpsSpeed).apply()
                    applyCurrentGraphicsSettings()
                    showLiveGraphicsAndTexturesDialog(which)
                }
                7 -> {
                    texCache = !texCache
                    PrefsHelper.prefs(this).edit().putBoolean(PrefsHelper.KEY_TEX_CACHE, texCache).apply()
                    applyCurrentTextureSettings()
                    showLiveGraphicsAndTexturesDialog(which)
                }
                8 -> {
                    texDump = !texDump
                    PrefsHelper.prefs(this).edit().putBoolean(PrefsHelper.KEY_TEX_DUMP, texDump).apply()
                    applyCurrentTextureSettings()
                    showLiveGraphicsAndTexturesDialog(which)
                }
                9 -> {
                    texDumpVram = !texDumpVram
                    PrefsHelper.prefs(this).edit().putBoolean(PrefsHelper.KEY_TEX_DUMP_VRAM, texDumpVram).apply()
                    applyCurrentTextureSettings()
                    showLiveGraphicsAndTexturesDialog(which)
                }
                10 -> {
                    texReplaceEnable = !texReplaceEnable
                    PrefsHelper.prefs(this).edit().putBoolean(PrefsHelper.KEY_TEX_REPLACE_ENABLE, texReplaceEnable).apply()
                    applyCurrentTextureSettings()
                    showLiveGraphicsAndTexturesDialog(which)
                }
                11 -> {
                    texPreload = !texPreload
                    PrefsHelper.prefs(this).edit().putBoolean(PrefsHelper.KEY_TEX_PRELOAD, texPreload).apply()
                    applyCurrentTextureSettings()
                    showLiveGraphicsAndTexturesDialog(which)
                }
            }
        }
    }

    private fun showCheatsDialog() {
        val cheatsEnabled = NativeLib.nativeIsCheatsEnabled()
        val entries = NativeLib.nativeGetCheatList()

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(12))
        }

        val warningText = TextView(this).apply {
            setTextColor(Color.parseColor("#FFB86C"))
            textSize = 12f
            text = "Aviso: ativar cheats pode causar travamentos ou corromper saves. Desativado no modo Hardcore."
            setPadding(0, 0, 0, dp(10))
        }
        layout.addView(warningText)

        val masterSwitch = Switch(this).apply {
            text = "Ativar Cheats"
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            isChecked = cheatsEnabled
            setPadding(0, dp(4), 0, dp(12))
            setOnCheckedChangeListener { _, isChecked ->
                NativeLib.nativeSetCheatsEnabled(isChecked)
            }
        }
        layout.addView(masterSwitch)

        if (entries.isEmpty()) {
            layout.addView(TextView(this).apply {
                setTextColor(Color.parseColor("#AAAAB4"))
                textSize = 14f
                text = "Nenhum cheat encontrado na base (chtdb) para este jogo."
                setPadding(0, dp(8), 0, dp(8))
            })
        } else {
            var lastGroup: String? = null
            for (raw in entries) {
                val parts = raw.split('\t')
                if (parts.size < 7)
                    continue
                val fullName = parts[0]
                val displayName = parts[1]
                val group = parts[2]
                val description = parts[3]
                var enabled = parts[4] == "1"
                var selectedOption = parts[5].toIntOrNull() ?: 0
                val optionsRaw = parts[6]

                if (group != lastGroup) {
                    lastGroup = group
                    layout.addView(TextView(this).apply {
                        text = group.ifEmpty { "Geral" }
                        textSize = 13f
                        typeface = Typeface.DEFAULT_BOLD
                        setTextColor(Color.parseColor("#58A6FF"))
                        setPadding(0, dp(10), 0, dp(4))
                    })
                }

                if (optionsRaw.isNotEmpty()) {
                    val options = optionsRaw.split('\u001f').mapNotNull { item ->
                        val eq = item.lastIndexOf('=')
                        if (eq <= 0) null
                        else item.substring(0, eq) to (item.substring(eq + 1).toIntOrNull() ?: 0)
                    }
                    val statusView = TextView(this).apply {
                        textSize = 14f
                        setTextColor(Color.WHITE)
                        setPadding(0, dp(8), 0, dp(8))
                        fun refreshText() {
                            val optLabel = if (!enabled) "Desativado"
                            else options.firstOrNull { it.second == selectedOption }?.first ?: "Ativado"
                            text = if (description.isNotEmpty()) "$displayName: $optLabel\n$description"
                            else "$displayName: $optLabel"
                        }
                        refreshText()
                        setOnClickListener {
                            val labels = arrayOf("Desativado") + options.map { it.first }.toTypedArray()
                            val checkedIndex = if (!enabled) 0
                            else (options.indexOfFirst { it.second == selectedOption } + 1).coerceAtLeast(0)
                            XmbDialog.showItems(
                                activity = this@EmulationActivity,
                                title = displayName,
                                iconAsset = Xmb.ICON_CHEATS_INGAME,
                                items = labels,
                                selectedIndex = checkedIndex
                            ) { which ->
                                if (which == 0) {
                                    enabled = false
                                    NativeLib.nativeSetCheatEnabled(fullName, false, -1)
                                } else {
                                    enabled = true
                                    selectedOption = options[which - 1].second
                                    NativeLib.nativeSetCheatEnabled(fullName, true, selectedOption)
                                }
                                refreshText()
                            }
                        }
                    }
                    layout.addView(statusView)
                } else {
                    val row = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(0, dp(4), 0, dp(4))
                    }
                    val sw = Switch(this).apply {
                        text = displayName
                        textSize = 14f
                        setTextColor(Color.WHITE)
                        isChecked = enabled
                        setOnCheckedChangeListener { _, isChecked ->
                            NativeLib.nativeSetCheatEnabled(fullName, isChecked, -1)
                        }
                    }
                    row.addView(sw)
                    if (description.isNotEmpty()) {
                        row.addView(TextView(this).apply {
                            text = description
                            textSize = 12f
                            setTextColor(Color.parseColor("#AAAAB4"))
                            setPadding(dp(4), 0, dp(4), dp(2))
                        })
                    }
                    layout.addView(row)
                }
            }
        }

        val scroll = ScrollView(this).apply { addView(layout) }

        XmbDialog.show(
            activity = this,
            title = "Cheats (${entries.size})",
            iconAsset = Xmb.ICON_CHEATS_INGAME,
            customContent = scroll,
            primaryLabel = "Fechar",
            onPrimary = { resumeFromMenu() },
            onCancel = { resumeFromMenu() }
        )
    }

    private fun showAchievementsDialog() {
        val state = try {
            NativeLib.nativeGetAchievementsState()
        } catch (e: Throwable) {
            XmbDialog.show(
                activity = this,
                title = "RetroAchievements",
                iconAsset = Xmb.ICON_ACHIEVEMENTS_INGAME,
                message = "Conquistas indisponíveis.",
                primaryLabel = "OK",
                onPrimary = { resumeFromMenu() },
                onCancel = { resumeFromMenu() }
            )
            return
        }

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(12))
        }

        val header = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 15f
            text = if (state.size >= 15 && state[2] == "1") {
                "Signed in as ${state[3]} — ${state[4]} points\n${state[6].ifEmpty { "No game detected" }}"
            } else if (state.size >= 13 && state[12] == "1") {
                "Signing in to RetroAchievements..."
            } else {
                "Not signed in. Open Settings > Achievements to log in."
            }
            setPadding(0, 0, 0, dp(8))
        }
        layout.addView(header)

        val achievements = try {
            NativeLib.nativeGetAchievementsList()
        } catch (e: Throwable) {
            emptyArray<String>()
        }

        if (achievements.isEmpty()) {
            layout.addView(TextView(this).apply {
                setTextColor(Color.parseColor("#AAAAB4"))
                textSize = 14f
                text = if (state.size >= 15 && state[2] == "1") {
                    "No achievement data for this game yet."
                } else {
                    "Log in to see achievements for this game."
                }
            })
        } else {
            for (entry in achievements) {
                val json = try {
                    JSONObject(entry)
                } catch (e: Throwable) {
                    continue
                }
                val unlocked = json.optBoolean("unlocked", false)
                val textView = TextView(this).apply {
                    textSize = 14f
                    setTextColor(if (unlocked) Color.parseColor("#8BE28B") else Color.WHITE)
                    val title = json.optString("title")
                    val description = json.optString("description")
                    val points = json.optInt("points", 0)
                    val progress = json.optString("measured_progress")
                    text = buildString {
                        append(title)
                        append(" (")
                        append(points)
                        append(" pts)")
                        if (unlocked)
                            append(" ✔")
                        if (description.isNotEmpty()) {
                            append('\n')
                            append(description)
                        }
                        if (!unlocked && progress.isNotEmpty()) {
                            append("\nProgress: ")
                            append(progress)
                        }
                    }
                    setPadding(0, dp(6), 0, dp(6))
                }
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val badge = ImageView(this).apply {
                    scaleType = ImageView.ScaleType.FIT_CENTER
                }
                AchievementBadges.load(json.optString("badge_url"), badge)
                row.addView(badge, LinearLayout.LayoutParams(dp(44), dp(44)).apply { rightMargin = dp(10) })
                row.addView(textView, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                layout.addView(row)
            }
        }

        val scroll = ScrollView(this).apply { addView(layout) }

        XmbDialog.show(
            activity = this,
            title = "Achievements",
            iconAsset = Xmb.ICON_ACHIEVEMENTS_INGAME,
            customContent = scroll,
            primaryLabel = "Close",
            onPrimary = { resumeFromMenu() },
            onCancel = { resumeFromMenu() }
        )
    }

    private fun startAchievementPolling() {
        if (!achievementsEnabled || achievementPollHandler != null)
            return

        val handler = Handler(Looper.getMainLooper())
        val runnable = object : Runnable {
            override fun run() {
                pollAchievementNotifications()
                handler.postDelayed(this, 1000)
            }
        }
        achievementPollHandler = handler
        achievementPollRunnable = runnable
        handler.postDelayed(runnable, 1000)
    }

    private fun stopAchievementPolling() {
        achievementPollHandler?.let { handler ->
            achievementPollRunnable?.let { handler.removeCallbacks(it) }
        }
        achievementPollHandler = null
        achievementPollRunnable = null
    }

    private fun pollAchievementNotifications() {
        val notifications = try {
            NativeLib.nativePollAchievementNotifications()
        } catch (e: Throwable) {
            return
        }

        for (entry in notifications) {
            val json = try {
                JSONObject(entry)
            } catch (e: Throwable) {
                continue
            }
            val title = json.optString("title")
            val message = json.optString("message")
            if (title.isEmpty() && message.isEmpty())
                continue
            notificationQueue.addLast(Triple(title, message, json.optString("badge_url")))
        }

        if (!notificationShowing)
            showNextAchievementNotification()
    }

    private fun showNextAchievementNotification() {
        if (!::notificationBanner.isInitialized)
            return
        val next = notificationQueue.removeFirstOrNull() ?: return

        notificationShowing = true
        notificationTitle.text = next.first
        notificationMessage.text = next.second
        notificationMessage.visibility = if (next.second.isEmpty()) View.GONE else View.VISIBLE
        AchievementBadges.load(next.third, notificationBadge)
        notificationBanner.visibility = View.VISIBLE
        XmbSound.favorite(this)
        notificationHandler.postDelayed({ hideAchievementNotification() }, 4000)
    }

    private fun hideAchievementNotification() {
        if (!::notificationBanner.isInitialized)
            return
        notificationBanner.visibility = View.GONE
        notificationShowing = false
        if (notificationQueue.isNotEmpty())
            showNextAchievementNotification()
    }

    @Suppress("DEPRECATION")
    private fun hideSystemUI() {
        window.setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN, WindowManager.LayoutParams.FLAG_FULLSCREEN)
        window.decorView.systemUiVisibility =
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
            View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
            View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY

        // Draw into the camera cutout too, otherwise MIUI/Android keeps a black strip there.
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }

        window.insetsController?.let { controller ->
            controller.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
            controller.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus)
            hideSystemUI()
    }
}
