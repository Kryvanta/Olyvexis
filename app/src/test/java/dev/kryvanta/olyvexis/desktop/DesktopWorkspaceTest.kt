package dev.kryvanta.olyvexis.desktop

import android.content.ComponentName
import org.junit.Assert.assertEquals
import org.junit.Test

class DesktopWorkspaceTest {
    private fun fakeWindow(id: Int, label: String, workspace: Int): AppWindow =
        AppWindow(
            id = id,
            app = LaunchableApp(label, ComponentName("com.example.$label", ".Main")),
            x = 0,
            y = 0,
            width = 800,
            height = 600,
            z = id,
            workspace = workspace,
        )

    @Test
    fun filterWindowsForWorkspaceSeparatesVirtualDesktops() {
        val list = listOf(
            fakeWindow(1, "browser", workspace = 0),
            fakeWindow(2, "notes", workspace = 1),
            fakeWindow(3, "terminal", workspace = 0),
            fakeWindow(4, "music", workspace = 3),
        )
        assertEquals(listOf(1, 3), DesktopWorkspaces.filterForWorkspace(list, 0).map { it.id })
        assertEquals(listOf(2), DesktopWorkspaces.filterForWorkspace(list, 1).map { it.id })
        assertEquals(emptyList<Int>(), DesktopWorkspaces.filterForWorkspace(list, 2).map { it.id })
        assertEquals(listOf(4), DesktopWorkspaces.filterForWorkspace(list, 3).map { it.id })
    }

    @Test
    fun clampWorkspaceBoundsIndicesToValidRange() {
        assertEquals(0, DesktopWorkspaces.clamp(-5))
        assertEquals(0, DesktopWorkspaces.clamp(0))
        assertEquals(2, DesktopWorkspaces.clamp(2))
        assertEquals(DesktopWorkspaces.COUNT - 1, DesktopWorkspaces.clamp(99))
    }

    @Test
    fun stepWorkspaceMovesRelativeWithinBounds() {
        assertEquals(0, DesktopWorkspaces.step(0, -1))
        assertEquals(1, DesktopWorkspaces.step(0, 1))
        assertEquals(2, DesktopWorkspaces.step(1, 1))
        assertEquals(1, DesktopWorkspaces.step(2, -1))
        assertEquals(DesktopWorkspaces.COUNT - 1, DesktopWorkspaces.step(DesktopWorkspaces.COUNT - 1, 1))
    }
}
