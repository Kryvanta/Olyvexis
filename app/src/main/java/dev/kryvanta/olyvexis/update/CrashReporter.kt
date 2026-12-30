package dev.kryvanta.olyvexis.update

import android.content.Context
import dev.kryvanta.olyvexis.BuildConfig
import java.io.File
import dev.kryvanta.suite.CrashReporter as SuiteCrashReporter

/**
 * Captures uncaught Kotlin crashes and Android 11+ exit reasons through the shared Kryvanta suite reporter,
 * offering a one-time GitHub issue or clipboard prompt on the next launch.
 */
object CrashReporter {
    private const val FILE = "last-crash.txt"
    private const val PREFS = "updates"
    private const val KEY_EXIT_SEEN = "exit_seen"

    // Built on first use; OlyvexisApp.onCreate calls install() before anything else reads it.
    private lateinit var shared: SuiteCrashReporter

    private fun reporter(context: Context): SuiteCrashReporter {
        if (!::shared.isInitialized) {
            shared = SuiteCrashReporter(
                "Olyvexis",
                UpdateChecker.REPO,
                BuildConfig.VERSION_NAME,
                BuildConfig.VERSION_CODE.toLong(),
                File(context.applicationContext.filesDir, FILE),
            )
        }
        return shared
    }

    fun install(context: Context) = reporter(context).install()

    /** The last run's crash, if any: uncaught Kotlin crash file, else native crash/ANR via Android exit reasons. */
    fun takeLastReport(context: Context): String? {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val report = reporter(context).takeLastReport(context, prefs, KEY_EXIT_SEEN) ?: return null
        if (report.startsWith("Exception: Closed by Android: low memory") && wasIdleBackgroundLowMemoryExit(context)) {
            return null
        }
        return report
    }

    private fun wasIdleBackgroundLowMemoryExit(context: Context): Boolean = runCatching {
        if (android.os.Build.VERSION.SDK_INT < 30) return false
        val am = context.applicationContext.getSystemService(android.app.ActivityManager::class.java) ?: return false
        val exit = am.getHistoricalProcessExitReasons(context.packageName, 0, 1).firstOrNull() ?: return false
        exit.reason == android.app.ApplicationExitInfo.REASON_LOW_MEMORY &&
            exit.importance > android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE
    }.getOrDefault(false)

    /** A new GitHub issue, filled in with the crash report, the device and the version. */
    fun issueUrl(report: String): String = shared.issueUrl(report)

    fun bugReportUrl(diagnostics: String? = null): String = shared.bugReportUrl(diagnostics)
}
