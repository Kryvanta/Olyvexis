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
    private val effectivePackageName = packageNameForUid(Process.myUid())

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

        fun packageNameForUid(uid: Int): String =
            if (uid == 0) ROOT_PACKAGE else SHELL_PACKAGE
    }
}
