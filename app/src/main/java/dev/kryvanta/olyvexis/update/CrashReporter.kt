package dev.kryvanta.olyvexis.update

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
 * Records an uncaught crash to a file, like iDesk's CrashReporter: the next launch shows it once, with
 * "Send report" (a GitHub issue on Kryvanta/Olyvexis filled in with the report, the device and the versions; the
 * user reviews and submits it in the browser) and "Copy error". Nothing is sent automatically.
 */
object CrashReporter {
    private const val FILE = "last-crash.txt"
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

    /** The last run's report, if it crashed; removed so it shows only once. */
    fun takeLastReport(context: Context): String? {
        val file = File(context.applicationContext.filesDir, FILE)
        if (!file.exists()) return null
        val text = runCatching { file.readText() }.getOrNull()
        file.delete()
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
