package dev.kryvanta.olyvexis.display

import android.os.Build
import dev.kryvanta.olyvexis.shizuku.ShizukuManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Unlocks software restrictions on Xiaomi / HyperOS (MIUI) that block external display launch,
 * mouse/keyboard event injection, multi-window resizing, and background persistence.
 * Note: Root can lift software ROM blocks, whereas physical USB 2.0 ports without DP Alt Mode
 * still require Laptop browser mode or a DisplayLink USB adapter.
 */
object HyperOsDisplayUnlocker {

    data class UnlockReport(
        val rootGranted: Boolean,
        val appliedCount: Int,
        val totalCount: Int,
        val summary: String,
    )

    fun isXiaomiOrHyperOs(
        manufacturer: String,
        brand: String,
        miuiVersion: String? = null,
        hyperOsVersion: String? = null,
    ): Boolean {
        val m = manufacturer.trim()
        val b = brand.trim()
        val vendorMatch = listOf("xiaomi", "redmi", "poco").any { key ->
            m.contains(key, ignoreCase = true) || b.contains(key, ignoreCase = true)
        }
        return vendorMatch || !miuiVersion.isNullOrBlank() || !hyperOsVersion.isNullOrBlank()
    }

    fun isCurrentDeviceXiaomiOrHyperOs(): Boolean {
        val miuiVer = readSystemProperty("ro.miui.ui.version.name")
        val hyperVer = readSystemProperty("ro.mi.os.version.name")
        return isXiaomiOrHyperOs(Build.MANUFACTURER, Build.BRAND, miuiVer, hyperVer)
    }

    fun buildUnlockCommands(packageName: String, displayId: Int? = null): List<String> = buildList {
        add("setprop persist.security.adbinput 1")
        add("setprop persist.vendor.display.enable_dp_alt_mode 1")
        add("setprop persist.sys.display.external_enabled 1")
        add("settings put global force_desktop_mode_on_external_displays 1")
        add("settings put global force_resizable_activities 1")
        add("settings put global enable_non_resizable_multi_window 1")
        add(
            "device_config set_sync_disabled_for_tests persistent && " +
                "device_config put activity_manager max_phantom_processes 2147483647 && " +
                "settings put global settings_enable_monitor_phantom_procs false",
        )
        add("dumpsys deviceidle whitelist +$packageName")
        if (displayId != null && displayId > 0) {
            add("wm set-ignore-orientation-request -d $displayId true")
        }
    }

    suspend fun applyRootExternalDisplayFix(
        packageName: String,
        displayId: Int? = null,
    ): UnlockReport = withContext(Dispatchers.IO) {
        val cmds = buildUnlockCommands(packageName, displayId)
        if (!ShizukuManager.isRootAvailable()) {
            return@withContext UnlockReport(
                rootGranted = false,
                appliedCount = 0,
                totalCount = cmds.size,
                summary = "Root (su) not granted. Enable Olyvexis in KernelSU or Magisk Manager.",
            )
        }
        var applied = 0
        for (cmd in cmds) {
            if (ShizukuManager.execRoot(cmd, 5_000L).isSuccess) {
                applied++
            }
        }
        val summary = "Applied $applied/${cmds.size} Root display rules (adbinput, external desktop, phantom killer)."
        UnlockReport(
            rootGranted = true,
            appliedCount = applied,
            totalCount = cmds.size,
            summary = summary,
        )
    }

    private fun readSystemProperty(key: String): String? = runCatching {
        val cls = Class.forName("android.os.SystemProperties")
        val value = cls.getMethod("get", String::class.java).invoke(null, key) as? String
        value?.trim()?.takeIf { it.isNotEmpty() }
    }.getOrNull()
}
