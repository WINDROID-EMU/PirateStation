package com.duckstation.android

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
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
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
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
    }

    private lateinit var surfaceView: SurfaceView
    private lateinit var controllerOverlay: FrameLayout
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
        texCache = prefs.getBoolean(PrefsHelper.KEY_TEX_CACHE, true)
        achievementsEnabled = prefs.getBoolean(PrefsHelper.KEY_ACHIEVEMENTS_ENABLED, false)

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
    }

    override fun onResume() {
        super.onResume()
        hideSystemUI()
        if (booted && !paused) {
            NativeLib.nativePause(false)
        }
        // Pick up changes made in Settings while the game was paused.
        achievementsEnabled = PrefsHelper.prefs(this).getBoolean(PrefsHelper.KEY_ACHIEVEMENTS_ENABLED, false)
        startAchievementPolling()
    }

    override fun onPause() {
        super.onPause()
        if (booted) {
            NativeLib.nativePause(true)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        stopAchievementPolling()
        notificationHandler.removeCallbacksAndMessages(null)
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
            if (::xmbMenuOverlay.isInitialized && xmbMenuOverlay.visibility == View.VISIBLE)
                hidePauseMenu()
            else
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
        topCenterRow.addView(menuBtn, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        rootOverlay.addView(
            topCenterRow,
            FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
                topMargin = dp(12)
            }
        )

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
        controls = ControllerLayout.load(this)
        controllerOverlay = Ps1OverlayLayout(this).apply {
            for (control in controls) {
                val view = if (control.shape == ControlShape.STICK)
                    VirtualAnalogStickView(
                        this@EmulationActivity,
                        control.axisX,
                        control.axisY,
                        control.drawableRes,
                        control.knobDrawableRes
                    )
                else
                    ps1Button(control.label, control.nativeButton, control.drawableRes)
                addAt(view, control.left.toInt(), control.top.toInt(),
                    control.scaledWidth.toInt(), control.scaledHeight.toInt())
            }
        }
        controllerOverlay.alpha = ControllerLayout.opacity(this)

        controllerOverlay.visibility = if (touchControlsVisible) View.VISIBLE else View.GONE
        rootOverlay.addView(controllerOverlay, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        return rootOverlay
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

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            val newKnobSize = (min(w, h) * 0.67f).toInt().coerceAtLeast(1)
            if (newKnobSize != knobSizePx) {
                knobSizePx = newKnobSize
                val params = knobView.layoutParams as LayoutParams
                params.width = knobSizePx
                params.height = knobSizePx
                knobView.layoutParams = params
            }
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
            showFpsSpeed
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
            setBackgroundColor(Color.parseColor("#C7000000"))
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
            text = "DuckStation XMB"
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

        val close = Xmb.squareIcon(this, "✕", 36, false, Color.WHITE, 16f).apply {
            setOnClickListener { hidePauseMenu() }
        }
        header.addView(close, LinearLayout.LayoutParams(dp(36), dp(36)))
        column.addView(header)

        xmbMenuList = XmbItemList(this)
        xmbMenuList.onItemActivated = { XmbSound.select(this) }
        column.addView(xmbMenuList, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))

        xmbMenuOverlay.addView(column, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        return xmbMenuOverlay
    }

    private fun showPauseMenu() {
        if (!::xmbMenuOverlay.isInitialized)
            return

        paused = true
        NativeLib.nativePause(true)
        XmbSound.systemBrowse(this)
        xmbMenuList.setItems(buildPauseMenuItems(), 0)
        xmbMenuOverlay.visibility = View.VISIBLE
    }

    private fun buildPauseMenuItems(): List<XmbItem> {
        val items = mutableListOf<XmbItem>()
        items.add(XmbItem("Retomar", "Continuar o jogo", "▶", Xmb.PS1_TRIANGLE) { hidePauseMenu() })
        items.add(XmbItem("Salvar State", "Escolher slot de 1 a 5", "SAVE", Color.WHITE) {
            showSaveLoadSlotDialog(isSave = true)
        })
        items.add(XmbItem("Carregar State", "Escolher slot de 1 a 5", "LOAD", Xmb.ACCENT) {
            showSaveLoadSlotDialog(isSave = false)
        })
        items.add(XmbItem("Desfazer Load State", "Volta ao estado anterior ao último load", "UNDO", Color.WHITE) {
            NativeLib.nativeUndoLoadState()
            hidePauseMenu()
        })
        items.add(XmbItem(
            "Fast Forward", if (fastForward) "Ativado" else "Desativado",
            if (fastForward) "ON" else "OFF", Xmb.PS1_YELLOW
        ) {
            toggleFastForward()
            hidePauseMenu()
        })
        items.add(XmbItem(
            "Turbo Speed", if (turboEnabled) "Ativado" else "Desativado",
            if (turboEnabled) "ON" else "OFF", Xmb.PS1_YELLOW
        ) {
            turboEnabled = !turboEnabled
            NativeLib.nativeSetTurbo(turboEnabled)
            hidePauseMenu()
        })
        items.add(XmbItem("Gráficos (Ao Vivo)", "Resolução, PGXP, widescreen e proporção", "GPU", Xmb.PS1_SQUARE) {
            showLiveGraphicsSettingsDialog()
        })
        items.add(XmbItem("Texturas (Ao Vivo)", "Dump e substituição de texturas", "TEX", Xmb.PS1_SQUARE) {
            showLiveTextureSettingsDialog()
        })
        items.add(XmbItem("Conquistas", "Lista de conquistas do RetroAchievements", "RA", Xmb.PS1_YELLOW) {
            showAchievementsDialog()
        })
        items.add(XmbItem("Cheats", "Abrir o menu de cheats do DuckStation", "CHT", Color.WHITE) {
            NativeLib.nativeToggleCheatsMenu()
            hidePauseMenu()
        })
        items.add(XmbItem("Próximo Disco", "Trocar para o próximo disco do jogo", "DISC+", Color.WHITE) {
            NativeLib.nativeSwitchDisc(true)
            hidePauseMenu()
        })
        items.add(XmbItem("Disco Anterior", "Voltar para o disco anterior", "DISC-", Color.WHITE) {
            NativeLib.nativeSwitchDisc(false)
            hidePauseMenu()
        })
        items.add(XmbItem("Screenshot", "Salvar uma captura de tela", "PNG", Color.WHITE) {
            NativeLib.nativeSaveScreenshot()
            Toast.makeText(this, "Screenshot saved", Toast.LENGTH_SHORT).show()
            hidePauseMenu()
        })
        items.add(XmbItem("Resetar Console", "Reiniciar o console emulado", "RESET", Xmb.PS1_CIRCLE) {
            NativeLib.nativeReset()
            hidePauseMenu()
        })
        items.add(XmbItem(
            if (touchControlsVisible) "Ocultar Controles Touch" else "Mostrar Controles Touch",
            "Overlay de controle virtual na tela",
            if (touchControlsVisible) "HIDE" else "SHOW", Color.WHITE
        ) {
            touchControlsVisible = !touchControlsVisible
            PrefsHelper.prefs(this).edit()
                .putBoolean(PrefsHelper.KEY_SHOW_TOUCH_CONTROLS, touchControlsVisible)
                .apply()
            controllerOverlay.visibility = if (touchControlsVisible) View.VISIBLE else View.GONE
            hidePauseMenu()
        })
        items.add(XmbItem("Menu Big Picture", "Abrir o menu interno do DuckStation", "BPM", Color.WHITE) {
            NativeLib.nativeToggleFullscreenPauseMenu()
            hidePauseMenu()
        })
        items.add(XmbItem("Sair do Jogo", "Encerrar a emulação", "EXIT", Xmb.PS1_CROSS) {
            xmbMenuOverlay.visibility = View.GONE
            finish()
        })
        return items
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

    private fun showLiveTextureSettingsDialog() {
        val options = arrayOf(
            "Enable Texture Cache (${if (texCache) "On" else "Off"})",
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
                        texCache = !texCache
                        PrefsHelper.prefs(this).edit().putBoolean(PrefsHelper.KEY_TEX_CACHE, texCache).apply()
                    }
                    1 -> {
                        texDump = !texDump
                        PrefsHelper.prefs(this).edit().putBoolean(PrefsHelper.KEY_TEX_DUMP, texDump).apply()
                    }
                    2 -> {
                        texDumpVram = !texDumpVram
                        PrefsHelper.prefs(this).edit().putBoolean(PrefsHelper.KEY_TEX_DUMP_VRAM, texDumpVram).apply()
                    }
                    3 -> {
                        texReplaceEnable = !texReplaceEnable
                        PrefsHelper.prefs(this).edit().putBoolean(PrefsHelper.KEY_TEX_REPLACE_ENABLE, texReplaceEnable).apply()
                    }
                    4 -> {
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

    private fun showAchievementsDialog() {
        val state = try {
            NativeLib.nativeGetAchievementsState()
        } catch (e: Throwable) {
            Toast.makeText(this, "Achievements are unavailable.", Toast.LENGTH_SHORT).show()
            resumeFromMenu()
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

        AlertDialog.Builder(this)
            .setTitle("Achievements")
            .setView(scroll)
            .setPositiveButton("Close") { _, _ -> resumeFromMenu() }
            .setOnCancelListener { resumeFromMenu() }
            .show()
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

    private fun hideSystemUI() {
        window.insetsController?.let { controller ->
            controller.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
            controller.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }
}
