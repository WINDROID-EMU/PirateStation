package com.duckstation.android

import android.content.Context

enum class ControlShape { RECT, OVAL, STICK }

/**
 * One control of the virtual PlayStation pad, positioned on the 1920x1080 reference grid of the
 * overlay XML. Positions are the centre of the control; [scale] grows the control around it.
 */
class ControlSpec(
    val id: String,
    val label: String,
    var x: Float,
    var y: Float,
    val width: Float,
    val height: Float,
    val shape: ControlShape,
    val drawableRes: Int,
    val nativeButton: Int = -1,
    val axisX: Int = -1,
    val axisY: Int = -1,
    val knobDrawableRes: Int = 0
) {
    var scale: Float = 1f

    val scaledWidth: Float get() = width * scale
    val scaledHeight: Float get() = height * scale
    val left: Float get() = x - scaledWidth / 2f
    val top: Float get() = y - scaledHeight / 2f
}

/** Default layout of the virtual pad plus its persistence (positions, size and opacity). */
object ControllerLayout {
    const val REFERENCE_WIDTH = 1920f
    const val REFERENCE_HEIGHT = 1080f
    const val GRID_STEP = 20f
    const val MIN_SCALE = 0.5f
    const val MAX_SCALE = 2f
    const val MIN_OPACITY = 0.2f
    const val MAX_OPACITY = 1f
    const val DEFAULT_OPACITY = 0.65f

    private const val KEY_LAYOUT = "controller_layout"
    private const val KEY_OPACITY = "controller_opacity"

    /** Controls in the order of the reference overlay XML. */
    fun defaults(): MutableList<ControlSpec> = mutableListOf(
        ControlSpec("l2", "L2", 120f, 95f, 150f, 140f, ControlShape.RECT,
            R.drawable.btn_l2, NativeLib.BTN_L2),
        ControlSpec("l1", "L1", 300f, 95f, 150f, 140f, ControlShape.RECT,
            R.drawable.btn_l1, NativeLib.BTN_L1),
        ControlSpec("r1", "R1", 1620f, 95f, 150f, 140f, ControlShape.RECT,
            R.drawable.btn_r1, NativeLib.BTN_R1),
        ControlSpec("r2", "R2", 1800f, 95f, 150f, 140f, ControlShape.RECT,
            R.drawable.btn_r2, NativeLib.BTN_R2),
        ControlSpec("up", "▲", 240f, 365f, 115f, 145f, ControlShape.RECT,
            R.drawable.btn_dpad_up, NativeLib.BTN_UP),
        ControlSpec("left", "◀", 125f, 480f, 145f, 130f, ControlShape.RECT,
            R.drawable.btn_dpad_left, NativeLib.BTN_LEFT),
        ControlSpec("right", "▶", 355f, 480f, 145f, 130f, ControlShape.RECT,
            R.drawable.btn_dpad_right, NativeLib.BTN_RIGHT),
        ControlSpec("down", "▼", 240f, 595f, 115f, 145f, ControlShape.RECT,
            R.drawable.btn_dpad_down, NativeLib.BTN_DOWN),
        ControlSpec("triangle", "△", 1605f, 280f, 140f, 150f, ControlShape.OVAL,
            R.drawable.btn_triangle, NativeLib.BTN_TRIANGLE),
        ControlSpec("square", "□", 1440f, 445f, 140f, 150f, ControlShape.OVAL,
            R.drawable.btn_square, NativeLib.BTN_SQUARE),
        ControlSpec("circle", "○", 1770f, 445f, 140f, 150f, ControlShape.OVAL,
            R.drawable.btn_circle, NativeLib.BTN_CIRCLE),
        ControlSpec("cross", "✕", 1605f, 610f, 140f, 150f, ControlShape.OVAL,
            R.drawable.btn_cross, NativeLib.BTN_CROSS),
        ControlSpec("stick_l", "L3", 250f, 860f, 260f, 270f, ControlShape.STICK,
            R.drawable.analog_left_base, NativeLib.BTN_L3, NativeLib.AXIS_LEFT_X, NativeLib.AXIS_LEFT_Y,
            R.drawable.analog_left_stick),
        ControlSpec("stick_r", "R3", 1660f, 860f, 260f, 270f, ControlShape.STICK,
            R.drawable.analog_right_base, NativeLib.BTN_R3, NativeLib.AXIS_RIGHT_X, NativeLib.AXIS_RIGHT_Y,
            R.drawable.analog_right_stick),
        ControlSpec("select", "SELECT", 840f, 850f, 120f, 80f, ControlShape.RECT,
            R.drawable.btn_select, NativeLib.BTN_SELECT),
        ControlSpec("start", "START", 1020f, 850f, 110f, 90f, ControlShape.RECT,
            R.drawable.btn_start, NativeLib.BTN_START)
    )

    fun load(context: Context): MutableList<ControlSpec> {
        val controls = defaults()
        val stored = PrefsHelper.prefs(context).getString(KEY_LAYOUT, "") ?: ""
        for (entry in stored.split(';')) {
            if (entry.isEmpty())
                continue
            val idAndValues = entry.split(':')
            if (idAndValues.size != 2)
                continue
            val control = controls.firstOrNull { it.id == idAndValues[0] } ?: continue
            val values = idAndValues[1].split(',')
            if (values.size < 3)
                continue
            control.x = values[0].toFloatOrNull() ?: control.x
            control.y = values[1].toFloatOrNull() ?: control.y
            control.scale = (values[2].toFloatOrNull() ?: 1f).coerceIn(MIN_SCALE, MAX_SCALE)
        }
        return controls
    }

    fun save(context: Context, controls: List<ControlSpec>, opacity: Float) {
        val text = StringBuilder()
        for (control in controls) {
            if (text.isNotEmpty())
                text.append(';')
            text.append(control.id).append(':')
                .append(control.x).append(',')
                .append(control.y).append(',')
                .append(control.scale)
        }
        PrefsHelper.prefs(context).edit()
            .putString(KEY_LAYOUT, text.toString())
            .putFloat(KEY_OPACITY, opacity.coerceIn(MIN_OPACITY, MAX_OPACITY))
            .apply()
    }

    fun opacity(context: Context): Float =
        PrefsHelper.prefs(context).getFloat(KEY_OPACITY, DEFAULT_OPACITY).coerceIn(MIN_OPACITY, MAX_OPACITY)

    fun reset(context: Context) {
        PrefsHelper.prefs(context).edit().remove(KEY_LAYOUT).remove(KEY_OPACITY).apply()
    }
}
