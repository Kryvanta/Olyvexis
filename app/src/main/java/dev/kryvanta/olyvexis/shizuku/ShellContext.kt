package dev.kryvanta.olyvexis.shizuku

import android.annotation.SuppressLint
import android.content.AttributionSource
import android.content.Context
import android.content.ContextWrapper
import android.os.Process

/**
 * Fake Context for the Shizuku UserService process: system services verify that the package name
 * matches the caller UID (e.g. DisplayManagerService.createVirtualDisplay), so UID 2000 uses
 * `com.android.shell` and UID 0 (Root Shizuku) uses `android`.
 */
class ShellContext(base: Context) : ContextWrapper(base) {
    private val effectivePackageName = resolvePackageName(base, Process.myUid())

    override fun getPackageName() = effectivePackageName

    override fun getOpPackageName() = effectivePackageName

    @SuppressLint("NewApi")
    override fun getAttributionSource(): AttributionSource =
        AttributionSource.Builder(Process.myUid()).setPackageName(effectivePackageName).build()

    override fun getDeviceId() = 0 // Context.DEVICE_ID_DEFAULT

    override fun getApplicationContext(): Context = this

    companion object {
        const val SHELL_PACKAGE = "com.android.shell"
        const val ROOT_PACKAGE = "android"

        fun packageNameForUid(uid: Int): String = when (uid) {
            0, Process.SYSTEM_UID -> ROOT_PACKAGE
            Process.SHELL_UID -> SHELL_PACKAGE
            else -> SHELL_PACKAGE
        }

        private fun resolvePackageName(base: Context, uid: Int): String {
            val fromPm = runCatching { base.packageManager.getPackagesForUid(uid)?.firstOrNull() }.getOrNull()
            return if (!fromPm.isNullOrBlank()) fromPm else packageNameForUid(uid)
        }
    }
}
