package dev.kryvanta.olyvexis.desktop

import android.content.ComponentName

/** Launchable app entry for the desktop app drawer. */
data class LaunchableApp(
    val label: String,
    val component: ComponentName,
)
