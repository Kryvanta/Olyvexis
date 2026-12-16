package dev.kryvanta.olyvexis.desktop

import android.app.Notification
import android.app.NotificationManager
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import dev.kryvanta.olyvexis.BuildConfig
import dev.kryvanta.olyvexis.input.ActiveInput
import dev.kryvanta.olyvexis.shizuku.ShizukuManager

/**
 * Shows the phone's new notifications as clickable toasts on the desktop. Allowed through Shizuku only
 * while a desktop session runs; Do not disturb hides them.
 */
class DesktopNotificationService : NotificationListenerService() {
    private var lastShown: String? = null

    override fun onNotificationPosted(sbn: StatusBarNotification, rankingMap: RankingMap) {
        if (ActiveInput.current == null) return
        val notification = sbn.notification
        if (sbn.packageName == packageName || sbn.isOngoing) return
        if (notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        if (notification.visibility == Notification.VISIBILITY_SECRET) return
        val ranking = Ranking()
        if (!rankingMap.getRanking(sbn.key, ranking)) return
        if (ranking.importance < NotificationManager.IMPORTANCE_DEFAULT || !ranking.matchesInterruptionFilter()) return

        val title = notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = notification.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val body = listOf(title, text).filter { it.isNotBlank() }.joinToString("\n")
        if (body.isEmpty()) return
        // Apps repost the same notification when only its icon or actions change; a repeated message has a new time.
        val shown = "${sbn.key} ${notification.`when`} $body"
        if (shown == lastShown) return
        lastShown = shown

        val label = runCatching {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(sbn.packageName, 0)).toString()
        }.getOrDefault(sbn.packageName)
        val component = packageManager.getLaunchIntentForPackage(sbn.packageName)?.component
        DesktopController.showToast(
            "$label\n$body",
            durationMs = TOAST_MS,
            onClick = component?.let { { DesktopController.open(LaunchableApp(label, it)) } },
        )
    }

    companion object {
        private const val TAG = "Olyvexis/Notifications"
        private const val TOAST_MS = 6_000L
        private val COMPONENT = "${BuildConfig.APPLICATION_ID}/${DesktopNotificationService::class.java.name}"

        suspend fun setEnabled(on: Boolean) {
            runCatching {
                ShizukuManager.runCommand("cmd notification ${if (on) "allow_listener" else "disallow_listener"} $COMPONENT")
            }.onFailure { Log.w(TAG, "Could not ${if (on) "enable" else "disable"} desktop notifications", it) }
        }
    }
}
