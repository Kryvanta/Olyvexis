package dev.kryvanta.olyvexis.desktop

import android.content.ComponentName

/** Launchable app entry for the desktop app drawer. */
data class LaunchableApp(
    val label: String,
    val component: ComponentName,
)

/** Pure virtual workspace indexing and filtering logic shared by [DesktopController] and tests. */
object DesktopWorkspaces {
    const val COUNT = 4

    fun clamp(index: Int): Int = index.coerceIn(0, COUNT - 1)

    fun filterForWorkspace(list: List<AppWindow>, workspace: Int): List<AppWindow> {
        val ws = clamp(workspace)
        return list.filter { it.workspace == ws }
    }
}
