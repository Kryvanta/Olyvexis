package dev.kryvanta.olyvexis.input

import android.os.Build

internal object InputCompat {
    /** HONOR Magic8 Pro on Android 17: injecting mouse-source events can crash system_server. */
    val mouseInjectionUnsafe: Boolean = Build.VERSION.SDK_INT == 37 &&
        Build.MANUFACTURER.equals("HONOR", ignoreCase = true) &&
        Build.DEVICE.equals("HNBKQ", ignoreCase = true)
}
