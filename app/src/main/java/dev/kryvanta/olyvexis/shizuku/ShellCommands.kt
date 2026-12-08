package dev.kryvanta.olyvexis.shizuku

/** Centralized shell commands executed via Shizuku. */
object ShellCommands {
    /** Enable Android's hidden desktop mode on external displays (for wired mode). */
    const val FORCE_DESKTOP_MODE_ON = "settings put global force_desktop_mode_on_external_displays 1"

    /** Allow non-resizable activities to resize cleanly inside virtual display windows. */
    const val FORCE_RESIZABLE_ON = "settings put global force_resizable_activities 1"

    /** Force soft keyboard to appear even when a hardware keyboard or USB touch monitor is attached. */
    const val SHOW_IME_WITH_HARD_KEYBOARD_ON = "settings put secure show_ime_with_hard_keyboard 1"

    /** Control whether a secondary display hosts its own IME (`local`) or falls back (`fallback-display`). */
    fun displayImePolicy(displayId: Int, policy: String): String =
        "wm display-ime-policy $displayId $policy"

    /** Build a command to restore the previous global setting value (or delete if it was null). */
    fun restoreGlobalSetting(setting: String, oldValue: String?): String =
        if (oldValue == null || oldValue == "null" || oldValue.isBlank()) {
            "settings delete global $setting"
        } else {
            "settings put global $setting $oldValue"
        }

    /** Build a command to restore the previous secure setting value (or delete if it was null). */
    fun restoreSecureSetting(setting: String, oldValue: String?): String =
        if (oldValue == null || oldValue == "null" || oldValue.isBlank()) {
            "settings delete secure $setting"
        } else {
            "settings put secure $setting $oldValue"
        }
}
