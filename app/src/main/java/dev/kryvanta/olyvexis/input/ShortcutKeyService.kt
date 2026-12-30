package dev.kryvanta.olyvexis.input

import android.accessibilityservice.AccessibilityService
import android.util.Log
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import dev.kryvanta.olyvexis.BuildConfig
import dev.kryvanta.olyvexis.desktop.DesktopController
import dev.kryvanta.olyvexis.shizuku.ShizukuManager

/**
 * After a click into an app window, Android routes unassociated physical Bluetooth keyboard events
 * to that window's virtual display, so neither the phone app nor DesktopActivity sees desktop
 * shortcuts. An accessibility key filter sees every physical key first on all Android versions.
 * Turned on through Shizuku only while a desktop session runs.
 */
class ShortcutKeyService : AccessibilityService() {
    override fun onServiceConnected() {
        super.onServiceConnected()
        isConnected = true
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        isConnected = false
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        isConnected = false
        super.onDestroy()
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (ActiveInput.current == null || !ExternalDevices.isPhysicalKeyboardEvent(event)) return false
        DesktopController.markTyping() // keys that go straight to the app window are only seen here
        return DesktopController.handleShortcutKey(event)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) = Unit

    override fun onInterrupt() = Unit

    companion object {
        private const val TAG = "Olyvexis/Shortcuts"
        private const val KEY = "enabled_accessibility_services"
        private val FULL_NAME = "${BuildConfig.APPLICATION_ID}/${ShortcutKeyService::class.java.name}"
        private val SHORT_NAME = "${BuildConfig.APPLICATION_ID}/.input.ShortcutKeyService"

        @Volatile
        var isConnected: Boolean = false
            private set

        /** Adds or removes this service in the secure setting, keeping the user's other services. */
        suspend fun setEnabled(on: Boolean) {
            runCatching {
                if (on) {
                    // Android 13+ blocks AccessibilityServices for sideloaded APKs unless
                    // ACCESS_RESTRICTED_SETTINGS is allowed, silently reverting enabled_accessibility_services.
                    runCatching {
                        ShizukuManager.runCommand("appops set ${BuildConfig.APPLICATION_ID} ACCESS_RESTRICTED_SETTINGS allow")
                    }
                }
                val current = ShizukuManager.runCommand("settings get secure $KEY").stdout.trim()
                val others = current.split(':').filter { it.isNotBlank() && it != "null" && it != FULL_NAME && it != SHORT_NAME }
                val value = (if (on) others + FULL_NAME else others).joinToString(":")
                if (value != current) {
                    ShizukuManager.runCommand(
                        if (value.isEmpty()) "settings delete secure $KEY" else "settings put secure $KEY '$value'",
                    )
                }
                if (on) ShizukuManager.runCommand("settings put secure accessibility_enabled 1")
            }.onFailure { Log.w(TAG, "Could not ${if (on) "enable" else "disable"} the shortcut key service", it) }
        }
    }
}
