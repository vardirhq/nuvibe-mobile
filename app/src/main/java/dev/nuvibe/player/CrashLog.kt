package dev.nuvibe.player

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import java.io.File

/**
 * Keeps the last crash on the phone, so it can be shown and copied on the next launch without adb.
 * Nothing leaves the device unless the user copies it.
 */
object CrashLog {
    private const val FILE = "last-crash.txt"

    /** Records uncaught exceptions on any thread, then lets Android handle them as before. */
    fun install(context: Context) {
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            record(app, e, thread.name)
            previous?.uncaughtException(thread, e)
        }
    }

    fun record(context: Context, e: Throwable, thread: String = Thread.currentThread().name) {
        runCatching {
            val version = runCatching {
                context.packageManager.getPackageInfo(context.packageName, 0).versionName
            }.getOrNull()
            val text = buildString {
                appendLine("Nuvibe $version on ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
                appendLine("Thread: $thread")
                append(e.stackTraceToString())
            }
            file(context).writeText(text.take(MAX_CHARS))
        }
    }

    /** The last crash: one recorded here, or else (Android 11+) a native crash or kill the system saw. */
    fun read(context: Context): String? =
        file(context).takeIf { it.exists() }?.readText() ?: runCatching { systemExit(context) }.getOrNull()

    fun clear(context: Context) {
        file(context).delete()
        if (Build.VERSION.SDK_INT >= 30) {
            prefs(context).edit().putLong(SEEN, System.currentTimeMillis()).apply()
        }
    }

    /** Crashes a Java handler can't see: in native code (the decoder, ONNX Runtime), or the system's kills. */
    private fun systemExit(context: Context): String? {
        if (Build.VERSION.SDK_INT < 30) return null
        val am = context.getSystemService(ActivityManager::class.java) ?: return null
        val seen = prefs(context).getLong(SEEN, 0L)
        if (seen == 0L) {
            // First run with this check: don't report what happened before it existed.
            prefs(context).edit().putLong(SEEN, System.currentTimeMillis()).apply()
            return null
        }
        val reported = setOf(
            ApplicationExitInfo.REASON_CRASH_NATIVE,
            ApplicationExitInfo.REASON_ANR,
            ApplicationExitInfo.REASON_LOW_MEMORY,
            ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE,
        )
        val exit = am.getHistoricalProcessExitReasons(null, 0, 5).firstOrNull {
            it.timestamp > seen && it.reason in reported
        } ?: return null
        val reason = when (exit.reason) {
            ApplicationExitInfo.REASON_CRASH_NATIVE -> "Native crash"
            ApplicationExitInfo.REASON_ANR -> "Not responding"
            ApplicationExitInfo.REASON_LOW_MEMORY -> "Closed by Android: the phone ran low on memory"
            else -> "Closed by Android"
        }
        return buildString {
            appendLine("$reason (${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE})")
            appendLine("Process: ${exit.processName}, status ${exit.status}, importance ${exit.importance}")
            appendLine("Memory: ${exit.pss / 1024} MB PSS, ${exit.rss / 1024} MB RSS")
            exit.description?.let { appendLine(it) }
        }
    }

    private fun prefs(context: Context) = context.getSharedPreferences("crash-log", Context.MODE_PRIVATE)

    private const val SEEN = "seen_until"

    private fun file(context: Context) = File(context.filesDir, FILE)

    private const val MAX_CHARS = 20_000
}
