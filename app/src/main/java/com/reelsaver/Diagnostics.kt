package com.reelsaver

import android.content.Context
import android.os.Build
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Local-only diagnostics and crash capture.
 * Nothing is ever sent to any third-party server, and all text is scrubbed of cookies/tokens.
 */
object Diagnostics {
    private const val TAG = "ReelSaver"
    private const val PREFS = "reel_saver_diag"
    private const val KEY_LAST_ERROR = "last_error"
    private const val CRASH_FILE = "last_crash.txt"

    @Volatile
    private var installed = false

    fun installCrashHandler(ctx: Context) {
        if (installed) return
        installed = true
        val appCtx = ctx.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
                val raw = "Time: $ts\nThread: ${thread.name}\n${Log.getStackTraceString(throwable)}"
                File(appCtx.filesDir, CRASH_FILE).writeText(ReelParser.scrubSecrets(raw))
            }
            previous?.uncaughtException(thread, throwable)
        }
    }

    fun recordError(ctx: Context, message: String) {
        val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        val scrubbed = ReelParser.scrubSecrets("[$ts] $message")
        runCatching {
            ctx.applicationContext
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_LAST_ERROR, scrubbed)
                .apply()
        }
    }

    fun getLastError(ctx: Context): String = runCatching {
        ctx.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_LAST_ERROR, "")
            .orEmpty()
    }.getOrDefault("")

    fun getLastCrash(ctx: Context): String = runCatching {
        val f = File(ctx.applicationContext.filesDir, CRASH_FILE)
        if (f.exists()) f.readText().take(2000) else ""
    }.getOrDefault("")

    fun clearAll(ctx: Context) {
        runCatching {
            ctx.applicationContext
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .clear()
                .apply()
            File(ctx.applicationContext.filesDir, CRASH_FILE).delete()
        }
    }

    fun buildReport(ctx: Context): String {
        val pkgInfo = runCatching {
            ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        }.getOrNull()
        val versionName = pkgInfo?.versionName ?: "unknown"
        val lastErr = getLastError(ctx).ifBlank { "None" }
        val lastCrash = getLastCrash(ctx).ifBlank { "None" }
        return ReelParser.scrubSecrets(
            buildString {
                appendLine("App: Reel Saver v$versionName")
                appendLine("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
                appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}")
                appendLine("Last error: $lastErr")
                appendLine("Last crash: $lastCrash")
            }
        )
    }

    fun debugLog(msg: String) {
        if (BuildConfig.DEBUG) {
            Log.d(TAG, ReelParser.scrubSecrets(msg))
        }
    }
}
