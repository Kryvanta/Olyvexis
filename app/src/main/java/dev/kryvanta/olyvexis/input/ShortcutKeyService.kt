package dev.kryvanta.olyvexis.input

import android.accessibilityservice.AccessibilityService
import android.os.Build
import android.util.Log
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import dev.kryvanta.olyvexis.BuildConfig
import dev.kryvanta.olyvexis.desktop.DesktopController
import dev.kryvanta.olyvexis.shizuku.ShizukuManager

/**
 * Before Android 14 only the last touched display gets keyboard focus, so after a click into an app
 * window the Bluetooth keyboard talks to that app and the phone app never sees desktop shortcuts.
 * An accessibility key filter sees every physical key first. Turned on through Shizuku only while a
 * desktop session runs.
 */
class ShortcutKeyService : AccessibilityService() {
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

        /** Adds or removes this service in the secure setting, keeping the user's other services. */
        suspend fun setEnabled(on: Boolean) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return // displays have their own focus
            runCatching {
                val current = ShizukuManager.runCommand("settings get secure $KEY").stdout.trim()
                val others = current.split(':').filter { it.isNotBlank() && it != "null" && it != FULL_NAME && it != SHORT_NAME }
                val value = (if (on) others + FULL_NAME else others).joinToString(":")
                if (value == current) return@runCatching
                ShizukuManager.runCommand(
                    if (value.isEmpty()) "settings delete secure $KEY" else "settings put secure $KEY '$value'",
                )
                if (on) ShizukuManager.runCommand("settings put secure accessibility_enabled 1")
            }.onFailure { Log.w(TAG, "Could not ${if (on) "enable" else "disable"} the shortcut key service", it) }
        }
    }
}
