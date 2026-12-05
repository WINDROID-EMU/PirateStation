package com.duckstation.android

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlin.math.abs
import kotlin.math.hypot

class EmulationActivity : Activity(), SurfaceHolder.Callback {

    companion object {
        const val EXTRA_GAME_PATH = "game_path"
        const val EXTRA_BOOT_BIOS = "boot_bios"
        private const val AXIS_DEADZONE = 0.15f
    }

    private lateinit var surfaceView: SurfaceView
    private lateinit var controllerOverlay: FrameLayout
    private lateinit var ffButton: TextView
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
    private var showFpsSpeed: Boolean = false
    private var texReplaceEnable: Boolean = false
    private var texReplaceVram: Boolean = false
    private var texPreload: Boolean = false
    private var texDump: Boolean = false
    private var texDumpVram: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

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
        showFpsSpeed = prefs.getBoolean(PrefsHelper.KEY_SHOW_FPS, false)
        touchControlsVisible = prefs.getBoolean(PrefsHelper.KEY_SHOW_TOUCH_CONTROLS, true)
        texReplaceEnable = prefs.getBoolean(PrefsHelper.KEY_TEX_REPLACE_ENABLE, false)
        texReplaceVram = prefs.getBoolean(PrefsHelper.KEY_TEX_REPLACE_VRAM, false)
        texPreload = prefs.getBoolean(PrefsHelper.KEY_TEX_PRELOAD, false)
        texDump = prefs.getBoolean(PrefsHelper.KEY_TEX_DUMP, false)
        texDumpVram = prefs.getBoolean(PrefsHelper.KEY_TEX_DUMP_VRAM, false)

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
        setContentView(root)
        hideSystemUI()
    }

    override fun onResume() {
        super.onResume()
        hideSystemUI()
        if (booted && !paused) {
            NativeLib.nativePause(false)
        }
    }

    override fun onPause() {
        super.onPause()
        if (booted) {
            NativeLib.nativePause(true)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        NativeLib.nativeSetSurface(null, 0, 0)
        NativeLib.nativeShutdown()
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
        }
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        NativeLib.nativeSetSurface(holder.surface, width, height)
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        NativeLib.nativeSetSurface(null, 0, 0)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            showPauseMenu()
            return true
        }
        val button = mapKeyCodeToPS1Button(keyCode)
        if (button >= 0 && isGamepadEvent(event)) {
            if (event.repeatCount == 0) {
                NativeLib.nativeSetControllerButton(0, button, true)
            }
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        val button = mapKeyCodeToPS1Button(keyCode)
        if (button >= 0 && isGamepadEvent(event)) {
            NativeLib.nativeSetControllerButton(0, button, false)
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if ((event.source and InputDevice.SOURCE_JOYSTICK) != InputDevice.SOURCE_JOYSTICK ||
            event.action != MotionEvent.ACTION_MOVE
        ) {
            return super.onGenericMotionEvent(event)
        }

        NativeLib.nativeSetControllerAxis(0, NativeLib.AXIS_LEFT_X, applyDeadzone(event.getAxisValue(MotionEvent.AXIS_X)))
        NativeLib.nativeSetControllerAxis(0, NativeLib.AXIS_LEFT_Y, applyDeadzone(event.getAxisValue(MotionEvent.AXIS_Y)))
        NativeLib.nativeSetControllerAxis(0, NativeLib.AXIS_RIGHT_X, applyDeadzone(event.getAxisValue(MotionEvent.AXIS_Z)))
        NativeLib.nativeSetControllerAxis(0, NativeLib.AXIS_RIGHT_Y, applyDeadzone(event.getAxisValue(MotionEvent.AXIS_RZ)))

        val l2 = event.getAxisValue(MotionEvent.AXIS_LTRIGGER).coerceAtLeast(event.getAxisValue(MotionEvent.AXIS_BRAKE))
        val r2 = event.getAxisValue(MotionEvent.AXIS_RTRIGGER).coerceAtLeast(event.getAxisValue(MotionEvent.AXIS_GAS))
        NativeLib.nativeSetControllerButton(0, NativeLib.BTN_L2, l2 > 0.25f)
        NativeLib.nativeSetControllerButton(0, NativeLib.BTN_R2, r2 > 0.25f)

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

    private fun applyDeadzone(value: Float): Float = if (abs(value) < AXIS_DEADZONE) 0f else value

    private fun isGamepadEvent(event: KeyEvent): Boolean {
        val src = event.source
        return (src and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
            (src and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK ||
            (src and InputDevice.SOURCE_DPAD) == InputDevice.SOURCE_DPAD
    }

    private fun mapKeyCodeToPS1Button(keyCode: Int): Int = when (keyCode) {
        KeyEvent.KEYCODE_BUTTON_A -> NativeLib.BTN_CROSS
        KeyEvent.KEYCODE_BUTTON_B -> NativeLib.BTN_CIRCLE
        KeyEvent.KEYCODE_BUTTON_X -> NativeLib.BTN_SQUARE
        KeyEvent.KEYCODE_BUTTON_Y -> NativeLib.BTN_TRIANGLE
        KeyEvent.KEYCODE_BUTTON_L1 -> NativeLib.BTN_L1
        KeyEvent.KEYCODE_BUTTON_R1 -> NativeLib.BTN_R1
        KeyEvent.KEYCODE_BUTTON_L2 -> NativeLib.BTN_L2
        KeyEvent.KEYCODE_BUTTON_R2 -> NativeLib.BTN_R2
        KeyEvent.KEYCODE_BUTTON_THUMBL -> NativeLib.BTN_L3
        KeyEvent.KEYCODE_BUTTON_THUMBR -> NativeLib.BTN_R3
        KeyEvent.KEYCODE_BUTTON_START -> NativeLib.BTN_START
        KeyEvent.KEYCODE_BUTTON_SELECT -> NativeLib.BTN_SELECT
        KeyEvent.KEYCODE_DPAD_UP -> NativeLib.BTN_UP
        KeyEvent.KEYCODE_DPAD_DOWN -> NativeLib.BTN_DOWN
        KeyEvent.KEYCODE_DPAD_LEFT -> NativeLib.BTN_LEFT
        KeyEvent.KEYCODE_DPAD_RIGHT -> NativeLib.BTN_RIGHT
        else -> -1
    }

    private fun buildTouchOverlay(): FrameLayout {
        val rootOverlay = FrameLayout(this)

        // Top-center compact translucent FF & Menu buttons (always visible)
        val topCenterRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val menuBtn = TextView(this).apply {
            text = "⏸ MENU"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = pillDrawable(Color.argb(0x55, 0, 0, 0), Color.argb(0x88, 255, 255, 255))
            setPadding(dp(14), dp(7), dp(14), dp(7))
            setOnClickListener { showPauseMenu() }
        }
        ffButton = TextView(this).apply {
            text = "FF"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = pillDrawable(Color.argb(0x55, 0, 0, 0), Color.argb(0x88, 255, 255, 255))
            setPadding(dp(14), dp(7), dp(14), dp(7))
            setOnClickListener { toggleFastForward() }
        }
        topCenterRow.addView(menuBtn, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
            rightMargin = dp(8)
        })
        topCenterRow.addView(ffButton)
        rootOverlay.addView(
            topCenterRow,
            FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
                topMargin = dp(12)
            }
        )

        // Toggleable virtual PlayStation controller overlay
        controllerOverlay = FrameLayout(this)

        // Top-left: L2 / L1 pill buttons
        val topLeft = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(pillButton("L2", NativeLib.BTN_L2, dp(64), dp(38)))
            addView(pillButton("L1", NativeLib.BTN_L1, dp(64), dp(38)))
        }
        controllerOverlay.addView(
            topLeft,
            FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.START).apply {
                setMargins(dp(16), dp(14), 0, 0)
            }
        )

        // Top-right: R1 / R2 pill buttons
        val topRight = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(pillButton("R1", NativeLib.BTN_R1, dp(64), dp(38)))
            addView(pillButton("R2", NativeLib.BTN_R2, dp(64), dp(38)))
        }
        controllerOverlay.addView(
            topRight,
            FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.END).apply {
                setMargins(0, dp(14), dp(16), 0)
            }
        )

        // Left side: D-Pad + Virtual Left Analog Stick
        val leftControls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
        }

        val dpad = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER

            val upRow = LinearLayout(this@EmulationActivity).apply {
                gravity = Gravity.CENTER
                addView(circleButton("▲", NativeLib.BTN_UP, dp(46), Color.WHITE))
            }
            val midRow = LinearLayout(this@EmulationActivity).apply {
                gravity = Gravity.CENTER
                addView(circleButton("◀", NativeLib.BTN_LEFT, dp(46), Color.WHITE))
                addView(View(this@EmulationActivity), LinearLayout.LayoutParams(dp(34), dp(46)))
                addView(circleButton("▶", NativeLib.BTN_RIGHT, dp(46), Color.WHITE))
            }
            val downRow = LinearLayout(this@EmulationActivity).apply {
                gravity = Gravity.CENTER
                addView(circleButton("▼", NativeLib.BTN_DOWN, dp(46), Color.WHITE))
            }
            addView(upRow)
            addView(midRow)
            addView(downRow)
        }

        val leftStick = VirtualAnalogStickView(this, NativeLib.AXIS_LEFT_X, NativeLib.AXIS_LEFT_Y)
        leftControls.addView(dpad)
        leftControls.addView(leftStick, LinearLayout.LayoutParams(dp(106), dp(106)).apply {
            leftMargin = dp(10)
        })
        controllerOverlay.addView(
            leftControls,
            FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.BOTTOM or Gravity.START).apply {
                setMargins(dp(16), 0, 0, dp(16))
            }
        )

        // Bottom-center: SELECT & START pill buttons
        val centerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(pillButton("SELECT", NativeLib.BTN_SELECT, dp(72), dp(34)))
            addView(pillButton("START", NativeLib.BTN_START, dp(72), dp(34)))
        }
        controllerOverlay.addView(
            centerRow,
            FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                bottomMargin = dp(14)
            }
        )

        // Right side: Virtual Right Analog Stick + Colored PlayStation Face Buttons
        val rightControls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
        }

        val rightStick = VirtualAnalogStickView(this, NativeLib.AXIS_RIGHT_X, NativeLib.AXIS_RIGHT_Y)

        val faceButtons = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER

            val topFace = LinearLayout(this@EmulationActivity).apply {
                gravity = Gravity.CENTER
                addView(circleButton("△", NativeLib.BTN_TRIANGLE, dp(48), Color.parseColor("#3FB950")))
            }
            val midFace = LinearLayout(this@EmulationActivity).apply {
                gravity = Gravity.CENTER
                addView(circleButton("□", NativeLib.BTN_SQUARE, dp(48), Color.parseColor("#D2A8FF")))
                addView(View(this@EmulationActivity), LinearLayout.LayoutParams(dp(34), dp(48)))
                addView(circleButton("○", NativeLib.BTN_CIRCLE, dp(48), Color.parseColor("#F85149")))
            }
            val botFace = LinearLayout(this@EmulationActivity).apply {
                gravity = Gravity.CENTER
                addView(circleButton("✕", NativeLib.BTN_CROSS, dp(48), Color.parseColor("#58A6FF")))
            }
            addView(topFace)
            addView(midFace)
            addView(botFace)
        }

        rightControls.addView(rightStick, LinearLayout.LayoutParams(dp(106), dp(106)).apply {
            rightMargin = dp(10)
        })
        rightControls.addView(faceButtons)
        controllerOverlay.addView(
            rightControls,
            FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.BOTTOM or Gravity.END).apply {
                setMargins(0, 0, dp(16), dp(16))
            }
        )

        controllerOverlay.visibility = if (touchControlsVisible) View.VISIBLE else View.GONE
        rootOverlay.addView(controllerOverlay, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        return rootOverlay
    }

    private fun circleButton(label: String, ps1Button: Int, sizePx: Int, symbolColor: Int): TextView {
        val normalBg = circleDrawable(Color.argb(0x44, 0, 0, 0), Color.argb(0x88, 255, 255, 255))
        val pressedBg = circleDrawable(Color.argb(0x88, 31, 111, 235), Color.WHITE)

        return TextView(this).apply {
            text = label
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(symbolColor)
            background = normalBg
            layoutParams = LinearLayout.LayoutParams(sizePx, sizePx).apply {
                setMargins(dp(2), dp(2), dp(2), dp(2))
            }
            setOnTouchListener { v, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                        v.background = pressedBg
                        NativeLib.nativeSetControllerButton(0, ps1Button, true)
                        true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> {
                        v.background = normalBg
                        NativeLib.nativeSetControllerButton(0, ps1Button, false)
                        true
                    }
                    else -> false
                }
            }
        }
    }

    private fun pillButton(label: String, ps1Button: Int, widthPx: Int, heightPx: Int): TextView {
        val normalBg = pillDrawable(Color.argb(0x44, 0, 0, 0), Color.argb(0x88, 255, 255, 255))
        val pressedBg = pillDrawable(Color.argb(0x88, 31, 111, 235), Color.WHITE)

        return TextView(this).apply {
            text = label
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = normalBg
            layoutParams = LinearLayout.LayoutParams(widthPx, heightPx).apply {
                setMargins(dp(4), dp(4), dp(4), dp(4))
            }
            setOnTouchListener { v, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                        v.background = pressedBg
                        NativeLib.nativeSetControllerButton(0, ps1Button, true)
                        true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> {
                        v.background = normalBg
                        NativeLib.nativeSetControllerButton(0, ps1Button, false)
                        true
                    }
                    else -> false
                }
            }
        }
    }

    private fun circleDrawable(fillColor: Int, strokeColor: Int): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(fillColor)
            setStroke(dp(1).coerceAtLeast(1), strokeColor)
        }
    }

    private fun pillDrawable(fillColor: Int, strokeColor: Int): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(18).toFloat()
            setColor(fillColor)
            setStroke(dp(1).coerceAtLeast(1), strokeColor)
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private inner class VirtualAnalogStickView(
        context: Context,
        private val axisX: Int,
        private val axisY: Int
    ) : FrameLayout(context) {

        private val knobSizePx = dp(44)
        private val knobView: View

        init {
            background = circleDrawable(Color.argb(0x33, 0, 0, 0), Color.argb(0x77, 255, 255, 255))
            knobView = View(context).apply {
                background = circleDrawable(Color.argb(0x66, 255, 255, 255), Color.argb(0xAA, 255, 255, 255))
            }
            addView(knobView, LayoutParams(knobSizePx, knobSizePx, Gravity.CENTER))

            setOnTouchListener { _, event ->
                val cx = width / 2f
                val cy = height / 2f
                val maxRadius = ((width.coerceAtMost(height) - knobSizePx) / 2f).coerceAtLeast(1f)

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
    }

    private fun toggleFastForward() {
        fastForward = !fastForward
        NativeLib.nativeSetFastForward(fastForward)
        ffButton.background = if (fastForward) {
            pillDrawable(Color.argb(0x99, 31, 111, 235), Color.WHITE)
        } else {
            pillDrawable(Color.argb(0x55, 0, 0, 0), Color.argb(0x88, 255, 255, 255))
        }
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
            showFpsSpeed
        )
    }

    private fun resumeFromMenu() {
        paused = false
        NativeLib.nativePause(false)
        hideSystemUI()
    }

    private fun showPauseMenu() {
        paused = true
        NativeLib.nativePause(true)
        val ffLabel = if (fastForward) "Fast Forward (On)" else "Fast Forward (Off)"
        val turboLabel = if (turboEnabled) "Turbo Speed (On)" else "Turbo Speed (Off)"
        val touchLabel = if (touchControlsVisible) "Hide Touch Controls" else "Show Touch Controls"

        val items = arrayOf(
            "Resume",
            "Save State (Slots 1–5)",
            "Load State (Slots 1–5)",
            "Undo Load State",
            ffLabel,
            turboLabel,
            "Graphics Settings (Live)",
            "Texture Dump / Load (Live)",
            "Cheats Menu",
            "Next Disc",
            "Previous Disc",
            "Screenshot",
            "Reset Console",
            touchLabel,
            "DuckStation Big Picture Menu",
            "Exit Game"
        )

        AlertDialog.Builder(this)
            .setTitle("DuckStation")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> resumeFromMenu()
                    1 -> showSaveLoadSlotDialog(isSave = true)
                    2 -> showSaveLoadSlotDialog(isSave = false)
                    3 -> {
                        NativeLib.nativeUndoLoadState()
                        resumeFromMenu()
                    }
                    4 -> {
                        toggleFastForward()
                        resumeFromMenu()
                    }
                    5 -> {
                        turboEnabled = !turboEnabled
                        NativeLib.nativeSetTurbo(turboEnabled)
                        resumeFromMenu()
                    }
                    6 -> showLiveGraphicsSettingsDialog()
                    7 -> showLiveTextureSettingsDialog()
                    8 -> {
                        NativeLib.nativeToggleCheatsMenu()
                        resumeFromMenu()
                    }
                    9 -> {
                        NativeLib.nativeSwitchDisc(true)
                        resumeFromMenu()
                    }
                    10 -> {
                        NativeLib.nativeSwitchDisc(false)
                        resumeFromMenu()
                    }
                    11 -> {
                        NativeLib.nativeSaveScreenshot()
                        Toast.makeText(this, "Screenshot saved", Toast.LENGTH_SHORT).show()
                        resumeFromMenu()
                    }
                    12 -> {
                        NativeLib.nativeReset()
                        resumeFromMenu()
                    }
                    13 -> {
                        touchControlsVisible = !touchControlsVisible
                        PrefsHelper.prefs(this).edit()
                            .putBoolean(PrefsHelper.KEY_SHOW_TOUCH_CONTROLS, touchControlsVisible)
                            .apply()
                        controllerOverlay.visibility = if (touchControlsVisible) View.VISIBLE else View.GONE
                        resumeFromMenu()
                    }
                    14 -> {
                        NativeLib.nativeToggleFullscreenPauseMenu()
                        resumeFromMenu()
                    }
                    15 -> finish()
                }
            }
            .setOnCancelListener { resumeFromMenu() }
            .show()
    }

    private fun showSaveLoadSlotDialog(isSave: Boolean) {
        val slots = arrayOf("Slot 1", "Slot 2", "Slot 3", "Slot 4", "Slot 5")
        AlertDialog.Builder(this)
            .setTitle(if (isSave) "Save State" else "Load State")
            .setItems(slots) { _, which ->
                val slot = which + 1
                if (isSave) {
                    NativeLib.nativeSaveState(slot)
                    Toast.makeText(this, "Saved to Slot $slot", Toast.LENGTH_SHORT).show()
                } else {
                    NativeLib.nativeLoadState(slot)
                    Toast.makeText(this, "Loaded Slot $slot", Toast.LENGTH_SHORT).show()
                }
                resumeFromMenu()
            }
            .setOnCancelListener { resumeFromMenu() }
            .show()
    }

    private fun showLiveGraphicsSettingsDialog() {
        val options = arrayOf(
            "Resolution Scale (${resolutionScale}x)",
            "PGXP (${if (pgxpEnabled) "On" else "Off"})",
            "Widescreen Hack (${if (widescreenHack) "On" else "Off"})",
            "Aspect Ratio (${PrefsHelper.ASPECT_RATIO_LABELS[aspectRatioIndex.coerceIn(0, 3)]})",
            "Show FPS & Speed (${if (showFpsSpeed) "On" else "Off"})"
        )
        AlertDialog.Builder(this)
            .setTitle("Graphics Settings (Live)")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> {
                        AlertDialog.Builder(this)
                            .setTitle("Resolution Scale")
                            .setItems(PrefsHelper.RESOLUTION_LABELS) { _, idx ->
                                resolutionScale = PrefsHelper.RESOLUTION_SCALES[idx]
                                applyCurrentGraphicsSettings()
                                resumeFromMenu()
                            }
                            .setOnCancelListener { resumeFromMenu() }
                            .show()
                    }
                    1 -> {
                        pgxpEnabled = !pgxpEnabled
                        applyCurrentGraphicsSettings()
                        resumeFromMenu()
                    }
                    2 -> {
                        widescreenHack = !widescreenHack
                        applyCurrentGraphicsSettings()
                        resumeFromMenu()
                    }
                    3 -> {
                        AlertDialog.Builder(this)
                            .setTitle("Aspect Ratio")
                            .setItems(PrefsHelper.ASPECT_RATIO_LABELS) { _, idx ->
                                aspectRatioIndex = idx
                                applyCurrentGraphicsSettings()
                                resumeFromMenu()
                            }
                            .setOnCancelListener { resumeFromMenu() }
                            .show()
                    }
                    4 -> {
                        showFpsSpeed = !showFpsSpeed
                        applyCurrentGraphicsSettings()
                        resumeFromMenu()
                    }
                }
            }
            .setOnCancelListener { resumeFromMenu() }
            .show()
    }

    private fun applyCurrentTextureSettings() {
        NativeLib.nativeApplyTextureSettings(
            texReplaceEnable,
            texReplaceVram,
            texPreload,
            texDump,
            texDumpVram,
            PrefsHelper.getTexturesDir(this)
        )
    }

    private fun showLiveTextureSettingsDialog() {
        val options = arrayOf(
            "Dump Textures (${if (texDump) "On" else "Off"})",
            "Dump VRAM Writes (${if (texDumpVram) "On" else "Off"})",
            "Enable Texture Replacements (${if (texReplaceEnable) "On" else "Off"})",
            "Preload Textures (${if (texPreload) "On" else "Off"})"
        )
        AlertDialog.Builder(this)
            .setTitle("Texture Dump / Load (Live)")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> {
                        texDump = !texDump
                        PrefsHelper.prefs(this).edit().putBoolean(PrefsHelper.KEY_TEX_DUMP, texDump).apply()
                    }
                    1 -> {
                        texDumpVram = !texDumpVram
                        PrefsHelper.prefs(this).edit().putBoolean(PrefsHelper.KEY_TEX_DUMP_VRAM, texDumpVram).apply()
                    }
                    2 -> {
                        texReplaceEnable = !texReplaceEnable
                        PrefsHelper.prefs(this).edit().putBoolean(PrefsHelper.KEY_TEX_REPLACE_ENABLE, texReplaceEnable).apply()
                    }
                    3 -> {
                        texPreload = !texPreload
                        PrefsHelper.prefs(this).edit().putBoolean(PrefsHelper.KEY_TEX_PRELOAD, texPreload).apply()
                    }
                }
                applyCurrentTextureSettings()
                resumeFromMenu()
            }
            .setOnCancelListener { resumeFromMenu() }
            .show()
    }

    private fun hideSystemUI() {
        window.insetsController?.let { controller ->
            controller.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
            controller.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }
}
