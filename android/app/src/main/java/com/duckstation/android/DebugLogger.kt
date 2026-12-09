package com.duckstation.android

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * "Debug total": routes everything useful into the emulator's log file
 * (DuckStation/duckstation_debug.log, previous session kept as duckstation_debug.old.log).
 *
 * Call [prepare] before every NativeLib.nativeInitialize() so the native startup is logged as well.
 */
object DebugLogger {
    private const val TAG = "Debug"

    @Volatile private var crashHandlerInstalled = false
    @Volatile private var sessionHeaderWritten = false

    /** Before nativeInitialize(): installs the Java crash hook and hands the log path to native early. */
    fun prepare(context: Context) {
        val app = context.applicationContext
        installCrashHandler(app)
        PrefsHelper.applyDebugSettingsToNative(app, writeHeader = false)
    }

    /** Called when the user toggles the option in the settings (native already initialized). */
    fun onToggled(context: Context, enabled: Boolean) {
        val app = context.applicationContext
        if (enabled) sessionHeaderWritten = false
        PrefsHelper.applyDebugSettingsToNative(app)
        if (enabled) log(TAG, "Debug total ativado nos Ajustes")
    }

    /** Called after the native side opened the log file. Writes the header once per process/session. */
    internal fun onApplied(context: Context, enabled: Boolean) {
        if (enabled) writeSessionHeader(context.applicationContext)
    }

    fun log(tag: String, message: String) {
        try {
            NativeLib.nativeDebugLog(tag, message)
        } catch (_: Throwable) {
        }
    }

    private fun installCrashHandler(context: Context) {
        if (crashHandlerInstalled) return
        crashHandlerInstalled = true
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            if (PrefsHelper.isDebugLogEnabled(context)) {
                val sw = StringWriter()
                error.printStackTrace(PrintWriter(sw))
                log("JavaCrash", "Exceção não tratada na thread '${thread.name}':\n$sw")
            }
            previous?.uncaughtException(thread, error)
        }
    }

    private fun writeSessionHeader(context: Context) {
        if (sessionHeaderWritten) return
        sessionHeaderWritten = true

        val version = try {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            "${info.versionName} (${info.longVersionCode})"
        } catch (_: Throwable) {
            "?"
        }
        log(TAG, "===== Sessão de debug iniciada " + now() + " =====")
        log(TAG, "App: ${context.packageName} $version")
        log(TAG, "Aparelho: ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE}), SoC: ${socName()}")
        log(TAG, "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), ABIs: ${Build.SUPPORTED_ABIS.joinToString()}")
        log(TAG, "Arquivo de log: ${PrefsHelper.getDebugLogFile(context).absolutePath}")
        logLastExitReasons(context)
    }

    private fun socName(): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}" else Build.HARDWARE

    /** Why the previous run ended (native crash, ANR, killed for memory...). Very useful after a crash. */
    private fun logLastExitReasons(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        try {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val exits = am.getHistoricalProcessExitReasons(context.packageName, 0, 3)
            if (exits.isEmpty()) return
            log(TAG, "Últimos encerramentos do app:")
            for (e in exits) {
                val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(e.timestamp))
                log(
                    TAG,
                    "  $time motivo=${reasonName(e.reason)} status=${e.status} " +
                        "pss=${e.pss / 1024}MB rss=${e.rss / 1024}MB desc=${e.description ?: "-"}"
                )
            }
        } catch (t: Throwable) {
            log(TAG, "Não foi possível ler os motivos de encerramento: $t")
        }
    }

    private fun reasonName(reason: Int): String = when (reason) {
        ApplicationExitInfo.REASON_CRASH -> "CRASH_JAVA"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "CRASH_NATIVO"
        ApplicationExitInfo.REASON_ANR -> "ANR"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "POUCA_MEMORIA"
        ApplicationExitInfo.REASON_SIGNALED -> "SINAL"
        ApplicationExitInfo.REASON_EXIT_SELF -> "SAIU_NORMALMENTE"
        ApplicationExitInfo.REASON_USER_REQUESTED -> "FECHADO_PELO_USUARIO"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "USO_EXCESSIVO"
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "FALHA_INICIALIZACAO"
        else -> "OUTRO($reason)"
    }

    private fun now(): String = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
}
