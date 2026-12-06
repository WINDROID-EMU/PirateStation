package com.duckstation.android

import android.content.Context
import android.view.KeyEvent
import android.view.MotionEvent

/**
 * Stores and resolves physical controller button mappings, analog deadzone, and hotkeys.
 * Positive codes represent KeyEvent keyCodes; negative codes represent MotionEvent axis triggers (-axis).
 */
object InputMapping {

    private const val KEY_PREFIX_BTN = "phys_btn_"
    private const val KEY_PREFIX_HK_MOD = "hk_mod_"
    private const val KEY_PREFIX_HK_KEY = "hk_key_"
    private const val KEY_DEADZONE_PCT = "phys_deadzone_pct"

    data class Ps1ButtonInfo(val button: Int, val label: String, val defaultCode: Int)

    val PS1_BUTTONS = listOf(
        Ps1ButtonInfo(NativeLib.BTN_CROSS, "Cruz (✕)", KeyEvent.KEYCODE_BUTTON_A),
        Ps1ButtonInfo(NativeLib.BTN_CIRCLE, "Círculo (○)", KeyEvent.KEYCODE_BUTTON_B),
        Ps1ButtonInfo(NativeLib.BTN_SQUARE, "Quadrado (□)", KeyEvent.KEYCODE_BUTTON_X),
        Ps1ButtonInfo(NativeLib.BTN_TRIANGLE, "Triângulo (△)", KeyEvent.KEYCODE_BUTTON_Y),
        Ps1ButtonInfo(NativeLib.BTN_L1, "L1", KeyEvent.KEYCODE_BUTTON_L1),
        Ps1ButtonInfo(NativeLib.BTN_R1, "R1", KeyEvent.KEYCODE_BUTTON_R1),
        Ps1ButtonInfo(NativeLib.BTN_L2, "L2", KeyEvent.KEYCODE_BUTTON_L2),
        Ps1ButtonInfo(NativeLib.BTN_R2, "R2", KeyEvent.KEYCODE_BUTTON_R2),
        Ps1ButtonInfo(NativeLib.BTN_L3, "L3 (Analógico Esq.)", KeyEvent.KEYCODE_BUTTON_THUMBL),
        Ps1ButtonInfo(NativeLib.BTN_R3, "R3 (Analógico Dir.)", KeyEvent.KEYCODE_BUTTON_THUMBR),
        Ps1ButtonInfo(NativeLib.BTN_START, "START", KeyEvent.KEYCODE_BUTTON_START),
        Ps1ButtonInfo(NativeLib.BTN_SELECT, "SELECT", KeyEvent.KEYCODE_BUTTON_SELECT),
        Ps1ButtonInfo(NativeLib.BTN_UP, "D-Pad Cima", KeyEvent.KEYCODE_DPAD_UP),
        Ps1ButtonInfo(NativeLib.BTN_DOWN, "D-Pad Baixo", KeyEvent.KEYCODE_DPAD_DOWN),
        Ps1ButtonInfo(NativeLib.BTN_LEFT, "D-Pad Esquerda", KeyEvent.KEYCODE_DPAD_LEFT),
        Ps1ButtonInfo(NativeLib.BTN_RIGHT, "D-Pad Direita", KeyEvent.KEYCODE_DPAD_RIGHT),
        Ps1ButtonInfo(NativeLib.BTN_ANALOG, "Botão Analog (DualShock)", 0)
    )

    enum class HotkeyAction(val id: String, val label: String, val description: String) {
        PAUSE_MENU("pause_menu", "Menu de Pausa XMB", "Abre ou fecha o menu de pausa durante o jogo"),
        FAST_FORWARD_TOGGLE("ff_toggle", "Fast Forward (Alternar)", "Liga ou desliga o avanço rápido"),
        FAST_FORWARD_HOLD("ff_hold", "Fast Forward (Segurar)", "Avança rápido enquanto estiver pressionado"),
        QUICK_SAVE("quick_save", "Salvar Estado (Slot 1)", "Salva rapidamente no Slot 1"),
        QUICK_LOAD("quick_load", "Carregar Estado (Slot 1)", "Carrega rapidamente o Slot 1"),
        UNDO_LOAD("undo_load", "Desfazer Load State", "Restaura o estado anterior ao último load"),
        SCREENSHOT("screenshot", "Capturar Tela", "Salva uma captura de tela"),
        RESET_CONSOLE("reset", "Resetar Console", "Reinicia o console emulado"),
        TOGGLE_ANALOG("toggle_analog", "Alternar Botão Analog", "Alterna o modo analógico do controle")
    }

    data class HotkeyBinding(val modKeyCode: Int = 0, val keyCode: Int = 0) {
        val isSet: Boolean get() = keyCode != 0
    }

    fun getButtonCode(context: Context, ps1Button: Int): Int {
        val def = PS1_BUTTONS.firstOrNull { it.button == ps1Button }?.defaultCode ?: 0
        return PrefsHelper.prefs(context).getInt("$KEY_PREFIX_BTN$ps1Button", def)
    }

    fun setButtonCode(context: Context, ps1Button: Int, code: Int) {
        PrefsHelper.prefs(context).edit().putInt("$KEY_PREFIX_BTN$ps1Button", code).apply()
    }

    fun getAllButtonMappings(context: Context): Map<Int, Int> {
        val p = PrefsHelper.prefs(context)
        return PS1_BUTTONS.associate { it.button to p.getInt("$KEY_PREFIX_BTN${it.button}", it.defaultCode) }
    }

    fun getHotkey(context: Context, action: HotkeyAction): HotkeyBinding {
        val p = PrefsHelper.prefs(context)
        return HotkeyBinding(
            modKeyCode = p.getInt("$KEY_PREFIX_HK_MOD${action.id}", 0),
            keyCode = p.getInt("$KEY_PREFIX_HK_KEY${action.id}", 0)
        )
    }

    fun setHotkey(context: Context, action: HotkeyAction, binding: HotkeyBinding) {
        PrefsHelper.prefs(context).edit()
            .putInt("$KEY_PREFIX_HK_MOD${action.id}", binding.modKeyCode)
            .putInt("$KEY_PREFIX_HK_KEY${action.id}", binding.keyCode)
            .apply()
    }

    fun getAllHotkeys(context: Context): Map<HotkeyAction, HotkeyBinding> {
        return HotkeyAction.entries.associateWith { getHotkey(context, it) }
    }

    fun getDeadzonePercent(context: Context): Int =
        PrefsHelper.prefs(context).getInt(KEY_DEADZONE_PCT, 15).coerceIn(5, 35)

    fun setDeadzonePercent(context: Context, percent: Int) {
        PrefsHelper.prefs(context).edit().putInt(KEY_DEADZONE_PCT, percent.coerceIn(5, 35)).apply()
    }

    fun getDeadzoneFloat(context: Context): Float = getDeadzonePercent(context) / 100f

    fun resetDefaults(context: Context) {
        val editor = PrefsHelper.prefs(context).edit()
        for (b in PS1_BUTTONS)
            editor.remove("$KEY_PREFIX_BTN${b.button}")
        for (a in HotkeyAction.entries) {
            editor.remove("$KEY_PREFIX_HK_MOD${a.id}")
            editor.remove("$KEY_PREFIX_HK_KEY${a.id}")
        }
        editor.remove(KEY_DEADZONE_PCT)
        editor.apply()
    }

    fun formatCode(code: Int): String {
        if (code == 0) return "Nenhum"
        if (code < 0) {
            return when (-code) {
                MotionEvent.AXIS_LTRIGGER -> "Gatilho L2 (Eixo)"
                MotionEvent.AXIS_RTRIGGER -> "Gatilho R2 (Eixo)"
                MotionEvent.AXIS_BRAKE -> "Brake (Eixo)"
                MotionEvent.AXIS_GAS -> "Gas (Eixo)"
                else -> "Eixo ${MotionEvent.axisToString(-code).removePrefix("AXIS_")}"
            }
        }
        return when (code) {
            KeyEvent.KEYCODE_BUTTON_A -> "Botão A"
            KeyEvent.KEYCODE_BUTTON_B -> "Botão B"
            KeyEvent.KEYCODE_BUTTON_X -> "Botão X"
            KeyEvent.KEYCODE_BUTTON_Y -> "Botão Y"
            KeyEvent.KEYCODE_BUTTON_L1 -> "L1 / LB"
            KeyEvent.KEYCODE_BUTTON_R1 -> "R1 / RB"
            KeyEvent.KEYCODE_BUTTON_L2 -> "L2 / LT"
            KeyEvent.KEYCODE_BUTTON_R2 -> "R2 / RT"
            KeyEvent.KEYCODE_BUTTON_THUMBL -> "L3"
            KeyEvent.KEYCODE_BUTTON_THUMBR -> "R3"
            KeyEvent.KEYCODE_BUTTON_START -> "Start"
            KeyEvent.KEYCODE_BUTTON_SELECT -> "Select"
            KeyEvent.KEYCODE_BUTTON_MODE -> "Home / Mode"
            KeyEvent.KEYCODE_DPAD_UP -> "D-Pad ↑"
            KeyEvent.KEYCODE_DPAD_DOWN -> "D-Pad ↓"
            KeyEvent.KEYCODE_DPAD_LEFT -> "D-Pad ←"
            KeyEvent.KEYCODE_DPAD_RIGHT -> "D-Pad →"
            else -> KeyEvent.keyCodeToString(code)
                .removePrefix("KEYCODE_")
                .removePrefix("BUTTON_")
        }
    }

    fun formatHotkey(binding: HotkeyBinding): String {
        if (!binding.isSet) return "Nenhum"
        return if (binding.modKeyCode != 0)
            "${formatCode(binding.modKeyCode)} + ${formatCode(binding.keyCode)}"
        else
            formatCode(binding.keyCode)
    }
}
