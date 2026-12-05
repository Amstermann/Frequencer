package com.frequncer.app

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Finds out why the app stopped last time, so a crash can be reported and fixed:
 * Java crashes are written to a file with their stack trace; native crashes and the
 * system killing the app (e.g. out of memory) come from Android's exit records.
 */
object CrashReport {
    private const val TAG = "FrequncerCrash"
    private fun file(context: Context) = File(context.filesDir, "last_crash.txt")

    /** Call once at startup: records uncaught Java exceptions before the app dies. */
    fun install(context: Context) {
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            runCatching {
                file(app).writeText("Java crash in thread ${thread.name}:\n${Log.getStackTraceString(e)}")
            }
            previous?.uncaughtException(thread, e)
        }
    }

    /**
     * What ended the app last time, if it was a crash or a kill, once (null otherwise).
     * Also written to logcat with tag FrequncerCrash.
     */
    fun takeLastReport(context: Context): String? {
        val prefs = context.getSharedPreferences("crash", Context.MODE_PRIVATE)
        val parts = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val am = context.getSystemService(ActivityManager::class.java)
            val info = runCatching { am.getHistoricalProcessExitReasons(context.packageName, 0, 1) }
                .getOrNull()?.firstOrNull()
            val seen = prefs.getLong("seenExit", 0L)
            if (info != null && info.timestamp > seen) {
                prefs.edit().putLong("seenExit", info.timestamp).apply()
                val reason = when (info.reason) {
                    ApplicationExitInfo.REASON_CRASH -> "Java crash"
                    ApplicationExitInfo.REASON_CRASH_NATIVE -> "native crash (C++ / AI library)"
                    ApplicationExitInfo.REASON_LOW_MEMORY -> "killed by Android: phone out of memory"
                    ApplicationExitInfo.REASON_SIGNALED -> "killed by signal ${info.status}"
                    ApplicationExitInfo.REASON_ANR -> "app not responding"
                    ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "killed for using too many resources"
                    else -> null  // normal exits: nothing to report
                }
                if (reason != null) {
                    val time = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(info.timestamp))
                    parts += "Last time the app stopped at $time: $reason." +
                        (info.description?.let { "\n$it" } ?: "") +
                        "\nMemory in use then: ${info.pss / 1024} MB (RSS ${info.rss / 1024} MB)"
                }
            }
        }
        val f = file(context)
        if (f.exists()) {
            parts += f.readText().lines().take(25).joinToString("\n")
            f.delete()
        }
        if (parts.isEmpty()) return null
        val report = parts.joinToString("\n\n")
        Log.e(TAG, report)
        return report
    }
}
