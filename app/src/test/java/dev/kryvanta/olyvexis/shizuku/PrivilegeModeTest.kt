package dev.kryvanta.olyvexis.shizuku

import org.junit.Assert.assertEquals
import org.junit.Test

class PrivilegeModeTest {
    @Test
    fun shellContextPackageMatchesCallerUid() {
        assertEquals("android", ShellContext.packageNameForUid(0))
        assertEquals("com.android.shell", ShellContext.packageNameForUid(2000))
        assertEquals("com.android.shell", ShellContext.packageNameForUid(10123))
    }

    @Test
    fun privilegeModeMapsRootShellAndNone() {
        assertEquals(PrivilegeMode.ROOT_SHIZUKU, ShizukuManager.privilegeModeForUid(0))
        assertEquals(PrivilegeMode.ADB_SHIZUKU, ShizukuManager.privilegeModeForUid(2000))
        assertEquals(PrivilegeMode.NONE, ShizukuManager.privilegeModeForUid(null))
    }
}
