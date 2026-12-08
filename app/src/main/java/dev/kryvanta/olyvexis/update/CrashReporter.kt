package dev.kryvanta.olyvexis.update

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.net.Uri
import android.os.Build
import dev.kryvanta.olyvexis.BuildConfig
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Captures uncaught Kotlin crashes and Android 11+ ApplicationExitInfo exits, offering a one-time
 * GitHub issue or clipboard prompt on the next launch.
 */
object CrashReporter {
    private const val FILE = "last-crash.txt"
    private const val PREFS = "updates"
    private const val KEY_EXIT_SEEN = "exit_seen"
    private const val MAX_REPORT = 6000
    private const val MAX_IN_URL = 3000

    fun install(context: Context) {
        val file = File(context.applicationContext.filesDir, FILE)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { file.writeText(describe(thread, error)) }
            previous?.uncaughtException(thread, error)
        }
    }

    /** The last run's crash, if any: uncaught Kotlin crash file, else native crash/ANR via Android exit reasons. */
    fun takeLastReport(context: Context): String? {
        val app = context.applicationContext
        val file = File(app.filesDir, FILE)
        var text = if (file.exists()) {
            val raw = runCatching { file.readText() }.getOrNull()
            file.delete()
            raw
        } else {
            null
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val lastSeen = prefs.getLong(KEY_EXIT_SEEN, 0L)
            val am = app.getSystemService(ActivityManager::class.java)
            val exit = runCatching {
                am?.getHistoricalProcessExitReasons(app.packageName, 0, 1)?.firstOrNull()
            }.getOrNull()
            if (lastSeen == 0L) {
                prefs.edit().putLong(KEY_EXIT_SEEN, exit?.timestamp ?: System.currentTimeMillis()).apply()
            } else if (exit != null && exit.timestamp > lastSeen) {
                prefs.edit().putLong(KEY_EXIT_SEEN, exit.timestamp).apply()
                val kind = when (exit.reason) {
                    ApplicationExitInfo.REASON_CRASH_NATIVE -> "Native crash"
                    ApplicationExitInfo.REASON_ANR -> "Not responding (ANR)"
                    ApplicationExitInfo.REASON_CRASH -> if (text == null) "Crash" else null
                    ApplicationExitInfo.REASON_LOW_MEMORY -> "Closed by Android: low memory"
                    else -> null
                }
                if (kind != null && text == null) {
                    val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(Date(exit.timestamp))
                    text = buildString {
                        appendLine("Exception: $kind")
                        appendLine("Time: $stamp")
                        appendLine("Olyvexis: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
                        appendLine("Device: $device")
                        appendLine("Status: ${exit.status}")
                        appendLine("Description: ${exit.description.orEmpty()}")
                        appendLine("Memory sample: PSS ${exit.pss} kB, RSS ${exit.rss} kB")
                    }
                }
            }
        }
        return text?.takeIf { it.isNotBlank() }?.let {
            if (it.length > MAX_REPORT) it.take(MAX_REPORT) + "\n..." else it
        }
    }

    val device: String
        get() = "${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE}) - Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"

    /** A new GitHub issue, filled in with the crash report, the device and the version. */
    fun issueUrl(report: String): String {
        val short = if (report.length > MAX_IN_URL) report.take(MAX_IN_URL) + "\n..." else report
        val firstLine = report.lineSequence().firstOrNull { it.startsWith("Exception:") }
            ?.removePrefix("Exception:")?.trim()?.take(80)
        val title = "[Crash] Olyvexis ${BuildConfig.VERSION_NAME}" + (firstLine?.let { " - $it" } ?: "")
        val body = """
            |**Olyvexis:** ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})
            |**Thiết bị / Device:** $device
            |**Lúc đó đang làm gì? / What were you doing?**
            |
            |
            |```
            |$short
            |```
        """.trimMargin()
        return Uri.parse("https://github.com/${UpdateChecker.REPO}/issues/new").buildUpon()
            .appendQueryParameter("title", title)
            .appendQueryParameter("labels", "bug")
            .appendQueryParameter("body", body)
            .build()
            .toString()
    }

    fun bugReportUrl(diagnostics: String? = null): String {
        val diagBlock = diagnostics?.takeIf { it.isNotBlank() }?.let {
            val trimmed = if (it.length > 2500) it.take(2500) + "\n..." else it
            "\n\n```text\n$trimmed\n```"
        }.orEmpty()
        val body = """
            |**Olyvexis:** ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})
            |**Thiết bị / Device:** $device
            |**Mô tả lỗi / Description:**
            |
            |$diagBlock
        """.trimMargin()
        return Uri.parse("https://github.com/${UpdateChecker.REPO}/issues/new").buildUpon()
            .appendQueryParameter("title", "[Bug] Olyvexis ${BuildConfig.VERSION_NAME}")
            .appendQueryParameter("labels", "bug")
            .appendQueryParameter("body", body)
            .build()
            .toString()
    }

    private fun describe(thread: Thread, error: Throwable): String {
        val trace = StringWriter().also { error.printStackTrace(PrintWriter(it)) }.toString()
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(Date())
        return buildString {
            appendLine("Exception: ${error.javaClass.name}: ${error.message.orEmpty()}")
            appendLine("Thread: ${thread.name}")
            appendLine("Time: $time")
            appendLine("Olyvexis: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            appendLine("Device: $device")
            appendLine()
            append(trace)
        }
    }
}
