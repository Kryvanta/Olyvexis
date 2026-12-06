package dev.kryvanta.olyvexis.display

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HyperOsDisplayUnlockerTest {

    @Test
    fun detectsXiaomiAndHyperOsDevicesAccurately() {
        assertTrue(HyperOsDisplayUnlocker.isXiaomiOrHyperOs("Xiaomi", "Xiaomi"))
        assertTrue(HyperOsDisplayUnlocker.isXiaomiOrHyperOs("Xiaomi", "Redmi"))
        assertTrue(HyperOsDisplayUnlocker.isXiaomiOrHyperOs("POCO", "POCO"))
        assertTrue(HyperOsDisplayUnlocker.isXiaomiOrHyperOs("OEM", "Brand", miuiVersion = "V816"))
        assertTrue(HyperOsDisplayUnlocker.isXiaomiOrHyperOs("OEM", "Brand", hyperOsVersion = "OS2.0"))
        assertFalse(HyperOsDisplayUnlocker.isXiaomiOrHyperOs("samsung", "samsung"))
        assertFalse(HyperOsDisplayUnlocker.isXiaomiOrHyperOs("Google", "google"))
    }

    @Test
    fun buildUnlockCommandsIncludesHyperOsAndDisplayFlags() {
        val cmds = HyperOsDisplayUnlocker.buildUnlockCommands("dev.kryvanta.olyvexis", displayId = 2)
        assertTrue(cmds.contains("setprop persist.security.adbinput 1"))
        assertTrue(cmds.contains("settings put global force_desktop_mode_on_external_displays 1"))
        assertTrue(cmds.contains("settings put global enable_non_resizable_multi_window 1"))
        assertTrue(cmds.contains("dumpsys deviceidle whitelist +dev.kryvanta.olyvexis"))
        assertTrue(cmds.contains("wm set-ignore-orientation-request -d 2 true"))
    }
}
