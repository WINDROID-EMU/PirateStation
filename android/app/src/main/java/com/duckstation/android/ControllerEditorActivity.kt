package com.duckstation.android

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import kotlin.math.min
import kotlin.math.round

/**
 * Virtual pad editor: a 1920x1080 grid where every control can be dragged (snapped to the grid),
 * plus an opacity slider for the whole pad and a size slider for the selected control.
 */
class ControllerEditorActivity : Activity() {

    private val controls = mutableListOf<ControlSpec>()
    private val chips = HashMap<String, TextView>()

    private var opacity = ControllerLayout.DEFAULT_OPACITY
    private var selected: ControlSpec? = null

    private lateinit var editorView: ControllerEditorView
    private lateinit var opacitySeek: SeekBar
    private lateinit var opacityValue: TextView
    private lateinit var sizeSeek: SeekBar
    private lateinit var sizeValue: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        controls.addAll(ControllerLayout.load(this))
        opacity = ControllerLayout.opacity(this)

        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#0B0E14"))
        }

        editorView = ControllerEditorView(this, controls) { opacity }
        editorView.onSelectionChanged = { spec -> syncSelection(spec) }
        editorView.onChanged = { persist() }
        root.addView(editorView, FrameLayout.LayoutParams(match(), match()))

        val controlsPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xCC111622.toInt())
            setPadding(dp(8), dp(6), dp(8), dp(6))
        }
        val bodyContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        bodyContainer.addView(buildChips(), LinearLayout.LayoutParams(match(), wrap()))
        bodyContainer.addView(buildOpacityRow(), LinearLayout.LayoutParams(match(), wrap()))
        bodyContainer.addView(buildSizeRow(), LinearLayout.LayoutParams(match(), wrap()))

        controlsPanel.addView(buildHeader(bodyContainer), LinearLayout.LayoutParams(match(), wrap()))
        controlsPanel.addView(bodyContainer, LinearLayout.LayoutParams(match(), wrap()))

        val panelWidth = (resources.displayMetrics.widthPixels * 0.54f).toInt().coerceAtLeast(dp(340))
        root.addView(
            controlsPanel,
            FrameLayout.LayoutParams(panelWidth, wrap(), Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
                topMargin = dp(8)
            }
        )

        setContentView(root)
        syncSelection(null)
    }

    // ---------------------------------------------------------------------------------------------
    // UI
    // ---------------------------------------------------------------------------------------------

    private fun buildHeader(bodyContainer: View): LinearLayout {
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(2), dp(8), dp(2))
        }
        val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titles.addView(TextView(this).apply {
            text = "Editor do Controle"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
        })
        titles.addView(TextView(this).apply {
            text = "Tamanho real 1:1 • arraste na tela"
            textSize = 10f
            setTextColor(0xFF8FA0B8.toInt())
        })
        header.addView(titles, LinearLayout.LayoutParams(0, wrap(), 1f))
        lateinit var toggleBtn: TextView
        toggleBtn = actionButton("Ocultar") {
            val showing = bodyContainer.visibility == View.VISIBLE
            bodyContainer.visibility = if (showing) View.GONE else View.VISIBLE
            toggleBtn.text = if (showing) "Painel" else "Ocultar"
        }
        header.addView(toggleBtn)
        header.addView(actionButton("Redefinir") { resetLayout() }, LinearLayout.LayoutParams(wrap(), wrap()).apply { leftMargin = dp(6) })
        header.addView(actionButton("OK") { finish() }, LinearLayout.LayoutParams(wrap(), wrap()).apply { leftMargin = dp(6) })
        return header
    }

    private fun buildChips(): HorizontalScrollView {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(12), dp(2), dp(12), dp(6))
        }
        for (control in controls) {
            val chip = TextView(this).apply {
                text = control.label
                textSize = 12f
                gravity = Gravity.CENTER
                setPadding(dp(10), dp(6), dp(10), dp(6))
                setOnClickListener { editorView.select(control) }
            }
            chips[control.id] = chip
            row.addView(chip, LinearLayout.LayoutParams(wrap(), wrap()).apply { rightMargin = dp(6) })
        }
        return HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(row)
        }
    }

    private fun buildOpacityRow(): LinearLayout {
        val row = row()
        row.addView(labelView("Opacidade"))
        opacityValue = valueView("${(opacity * 100).toInt()}%")
        opacitySeek = SeekBar(this).apply {
            max = ((ControllerLayout.MAX_OPACITY - ControllerLayout.MIN_OPACITY) * 100).toInt()
            progress = ((opacity - ControllerLayout.MIN_OPACITY) * 100).toInt().coerceIn(0, max)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    opacity = ControllerLayout.MIN_OPACITY + progress / 100f
                    opacityValue.text = "${(opacity * 100).toInt()}%"
                    editorView.invalidate()
                }

                override fun onStartTrackingTouch(seekBar: SeekBar?) {}

                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    persist()
                }
            })
        }
        row.addView(opacitySeek, LinearLayout.LayoutParams(0, wrap(), 1f))
        row.addView(opacityValue, LinearLayout.LayoutParams(dp(52), wrap()))
        return row
    }

    private fun buildSizeRow(): LinearLayout {
        val row = row()
        row.addView(labelView("Tamanho"))
        sizeValue = valueView("—")
        sizeSeek = SeekBar(this).apply {
            max = ((ControllerLayout.MAX_SCALE - ControllerLayout.MIN_SCALE) * 100).toInt()
            progress = ((1f - ControllerLayout.MIN_SCALE) * 100).toInt()
            isEnabled = false
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    val control = selected ?: return
                    control.scale = ControllerLayout.MIN_SCALE + progress / 100f
                    sizeValue.text = "${(control.scale * 100).toInt()}%"
                    editorView.invalidate()
                }

                override fun onStartTrackingTouch(seekBar: SeekBar?) {}

                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    persist()
                }
            })
        }
        row.addView(sizeSeek, LinearLayout.LayoutParams(0, wrap(), 1f))
        row.addView(sizeValue, LinearLayout.LayoutParams(dp(52), wrap()))
        return row
    }

    private fun row(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(16), 0, dp(16), dp(2))
    }

    private fun labelView(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 13f
        setTextColor(0xFFC9D1D9.toInt())
        width = dp(96)
    }

    private fun valueView(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 13f
        gravity = Gravity.END
        setTextColor(Color.WHITE)
    }

    private fun actionButton(text: String, onClick: () -> Unit): TextView = TextView(this).apply {
        this.text = text
        textSize = 13f
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
        setPadding(dp(14), dp(7), dp(14), dp(7))
        setBackgroundResource(R.drawable.ps1_btn_start)
        isClickable = true
        setOnClickListener { onClick() }
    }

    // ---------------------------------------------------------------------------------------------
    // State
    // ---------------------------------------------------------------------------------------------

    private fun syncSelection(spec: ControlSpec?) {
        selected = spec
        sizeSeek.isEnabled = spec != null
        if (spec != null) {
            sizeSeek.progress = ((spec.scale - ControllerLayout.MIN_SCALE) * 100).toInt().coerceIn(0, sizeSeek.max)
            sizeValue.text = "${(spec.scale * 100).toInt()}%"
        } else {
            sizeValue.text = "—"
        }

        for ((id, chip) in chips) {
            val isSelected = spec?.id == id
            chip.setBackgroundColor(if (isSelected) 0xFF1F6FEB.toInt() else 0xFF1B2030.toInt())
            chip.setTextColor(if (isSelected) Color.WHITE else 0xFF9FB0C6.toInt())
        }
    }

    private fun resetLayout() {
        controls.clear()
        controls.addAll(ControllerLayout.defaults())
        ControllerLayout.reset(this)
        opacity = ControllerLayout.DEFAULT_OPACITY
        opacitySeek.progress = ((opacity - ControllerLayout.MIN_OPACITY) * 100).toInt()
        opacityValue.text = "${(opacity * 100).toInt()}%"
        editorView.invalidate()
        syncSelection(null)
    }

    private fun persist() {
        ControllerLayout.save(this, controls, opacity)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun match(): Int = LinearLayout.LayoutParams.MATCH_PARENT

    private fun wrap(): Int = LinearLayout.LayoutParams.WRAP_CONTENT

    @Suppress("DEPRECATION")
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus)
            return
        window.setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN, WindowManager.LayoutParams.FLAG_FULLSCREEN)
        window.decorView.systemUiVisibility =
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
            View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
            View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        window.insetsController?.let { controller ->
            controller.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
            controller.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    /** Canvas with the reference grid and every draggable control. */
    private class ControllerEditorView(
        context: Context,
        private val controls: List<ControlSpec>,
        private val opacity: () -> Float
    ) : View(context) {

        var onSelectionChanged: ((ControlSpec?) -> Unit)? = null
        var onChanged: (() -> Unit)? = null

        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val tempRect = RectF()

        private var selected: ControlSpec? = null
        private var scale = 1f
        private var offsetX = 0f
        private var offsetY = 0f
        private var dragOffsetX = 0f
        private var dragOffsetY = 0f
        private var dragging = false

        fun select(control: ControlSpec?) {
            selected = control
            onSelectionChanged?.invoke(control)
            invalidate()
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            scale = min(w / ControllerLayout.REFERENCE_WIDTH, h / ControllerLayout.REFERENCE_HEIGHT)
            offsetX = (w - ControllerLayout.REFERENCE_WIDTH * scale) / 2f
            offsetY = (h - ControllerLayout.REFERENCE_HEIGHT * scale) / 2f
        }

        override fun onDraw(canvas: Canvas) {
            canvas.drawColor(Color.parseColor("#0B0E14"))

            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 1f
            paint.alpha = 255
            paint.color = 0x26FFFFFF
            val cellWidth = ControllerLayout.REFERENCE_WIDTH / 16f
            val cellHeight = ControllerLayout.REFERENCE_HEIGHT / 9f
            val startCol = kotlin.math.floor(-offsetX / (cellWidth * scale)).toInt()
            val endCol = kotlin.math.ceil((width - offsetX) / (cellWidth * scale)).toInt()
            val startRow = kotlin.math.floor(-offsetY / (cellHeight * scale)).toInt()
            val endRow = kotlin.math.ceil((height - offsetY) / (cellHeight * scale)).toInt()
            for (column in startCol..endCol) {
                val x = offsetX + column * cellWidth * scale
                canvas.drawLine(x, 0f, x, height.toFloat(), paint)
            }
            for (row in startRow..endRow) {
                val y = offsetY + row * cellHeight * scale
                canvas.drawLine(0f, y, width.toFloat(), y, paint)
            }

            for (control in controls)
                drawControl(canvas, control, control === selected)
        }

        private fun drawControl(canvas: Canvas, control: ControlSpec, isSelected: Boolean) {
            val left = offsetX + control.left * scale
            val top = offsetY + control.top * scale
            val right = left + control.scaledWidth * scale
            val bottom = top + control.scaledHeight * scale
            val alpha = (opacity() * 255f).toInt().coerceIn(0, 255)

            if (control.shape == ControlShape.DPAD) {
                val w = right - left
                val h = bottom - top
                val cx = (left + right) / 2f
                val cy = (top + bottom) / 2f
                val vw = w * 0.307f
                val vh = h * 0.387f
                val hw = w * 0.387f
                val hh = h * 0.347f

                fun drawPart(resId: Int, l: Float, t: Float, r: Float, b: Float) {
                    val d = resources.getDrawable(resId, context.theme)
                    d.alpha = alpha
                    d.setBounds(l.toInt(), t.toInt(), r.toInt(), b.toInt())
                    d.draw(canvas)
                }

                drawPart(R.drawable.btn_dpad_up, cx - vw / 2f, top, cx + vw / 2f, top + vh)
                drawPart(R.drawable.btn_dpad_down, cx - vw / 2f, bottom - vh, cx + vw / 2f, bottom)
                drawPart(R.drawable.btn_dpad_left, left, cy - hh / 2f, left + hw, cy + hh / 2f)
                drawPart(R.drawable.btn_dpad_right, right - hw, cy - hh / 2f, right, cy + hh / 2f)
            } else {
                val drawable = resources.getDrawable(control.drawableRes, context.theme)
                drawable.alpha = alpha
                drawable.setBounds(left.toInt(), top.toInt(), right.toInt(), bottom.toInt())
                drawable.draw(canvas)

                if (control.shape == ControlShape.STICK && control.knobDrawableRes != 0) {
                    val cx = (left + right) / 2f
                    val cy = (top + bottom) / 2f
                    val knobHalf = min(right - left, bottom - top) * 0.67f / 2f
                    val knobDrawable = resources.getDrawable(control.knobDrawableRes, context.theme)
                    knobDrawable.alpha = alpha
                    knobDrawable.setBounds(
                        (cx - knobHalf).toInt(),
                        (cy - knobHalf).toInt(),
                        (cx + knobHalf).toInt(),
                        (cy + knobHalf).toInt()
                    )
                    knobDrawable.draw(canvas)
                }
            }

            if (isSelected) {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 3f
                paint.alpha = 255
                paint.color = 0xFF58A6FF.toInt()
                tempRect.set(left - 3f, top - 3f, right + 3f, bottom + 3f)
                if (control.shape == ControlShape.RECT || control.shape == ControlShape.DPAD)
                    canvas.drawRoundRect(tempRect, 10f, 10f, paint)
                else
                    canvas.drawOval(tempRect, paint)
                paint.style = Paint.Style.FILL
            }
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            val refX = (event.x - offsetX) / scale
            val refY = (event.y - offsetY) / scale

            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    val hit = controls.lastOrNull {
                        refX >= it.left && refX <= it.left + it.scaledWidth &&
                            refY >= it.top && refY <= it.top + it.scaledHeight
                    }
                    select(hit)
                    if (hit != null) {
                        dragging = true
                        dragOffsetX = hit.x - refX
                        dragOffsetY = hit.y - refY
                    }
                    return true
                }

                MotionEvent.ACTION_MOVE -> {
                    if (dragging) {
                        selected?.let { control ->
                            val minRefX = -offsetX / scale
                            val maxRefX = (width - offsetX) / scale
                            val minRefY = -offsetY / scale
                            val maxRefY = (height - offsetY) / scale
                            control.x = snapClamp(
                                refX + dragOffsetX,
                                minRefX + control.scaledWidth / 2f,
                                maxRefX - control.scaledWidth / 2f
                            )
                            control.y = snapClamp(
                                refY + dragOffsetY,
                                minRefY + control.scaledHeight / 2f,
                                maxRefY - control.scaledHeight / 2f
                            )
                            invalidate()
                        }
                    }
                    return true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (dragging) {
                        dragging = false
                        onChanged?.invoke()
                    }
                    return true
                }
            }

            return super.onTouchEvent(event)
        }

        private fun snapClamp(value: Float, minimum: Float, maximum: Float): Float {
            val snapped = round(value / ControllerLayout.GRID_STEP) * ControllerLayout.GRID_STEP
            return snapped.coerceIn(minimum, maximum)
        }
    }
}
