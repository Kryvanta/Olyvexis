package dev.kryvanta.olyvexis.game

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class GameKeymapTest {
    @Test
    fun mirrovexJsonRoundTripPreservesControlsAndReferenceAspect() {
        val raw = BuiltinGameProfiles.freeFire.toJson()
        val parsed = GameProfile.fromJson(raw)
        assertNotNull(parsed)
        assertEquals("Free Fire", parsed!!.name)
        assertEquals("com.dts.freefireth", parsed.game)
        assertEquals(2.17f, parsed.referenceAspect!!, 1e-4f)
        assertEquals(BuiltinGameProfiles.freeFire.controls.size, parsed.controls.size)
    }

    @Test
    fun anchorScalingPreservesLeftRightAndCenterHudClusters() {
        val profile = GameProfile(
            name = "Anchor Test",
            referenceAspect = 2.0f,
            controls = listOf(
                GameControl.Tap("Q", 0.10f, 0.80f),
                GameControl.Tap("E", 0.90f, 0.80f),
                GameControl.Tap("Space", 0.55f, 0.90f),
            ),
        )
        val engine = GameKeymapEngine(profile)
        engine.setAspect(2.5f)
        val left = engine.resolvePoint(0.10f, 0.80f)
        val right = engine.resolvePoint(0.90f, 0.80f)
        val mid = engine.resolvePoint(0.55f, 0.90f)
        assertTrue(abs(left.first - 0.08f) < 1e-4f)
        assertTrue(abs(right.first - 0.92f) < 1e-4f)
        assertTrue(abs(mid.first - 0.54f) < 1e-4f)
    }

    @Test
    fun multiTouchJoystickAndSimultaneousTapLifecycle() {
        val engine = GameKeymapEngine(BuiltinGameProfiles.freeFire)
        val touch = GameTouchState()
        val t0 = 1_000L

        assertTrue(engine.onKey("W", true, t0, touch))
        assertTrue(engine.onKey("Space", true, t0, touch))
        assertEquals(2, touch.activeCount())

        // Drag out joystick and auto-release Tap after TAP_DURATION_MS
        engine.tick(t0 + GameKeymapEngine.JOY_SETTLE_MS + GameKeymapEngine.JOY_DRAG_MS, touch)
        assertEquals(2, touch.activeCount())

        engine.tick(t0 + GameKeymapEngine.TAP_DURATION_MS + 5L, touch)
        assertEquals(1, touch.activeCount())

        // Release W lifts joystick cleanly
        engine.onKey("W", false, t0 + 100L, touch)
        assertEquals(0, touch.activeCount())
    }

    @Test
    fun analogGamepadStickAndRadialDeadzoneWorkCleanly() {
        val (dx0, dy0) = GameModeController.applyRadialDeadzone(0.08f, -0.05f, 0.16f)
        assertEquals(0f, dx0, 1e-5f)
        assertEquals(0f, dy0, 1e-5f)

        val (dx1, dy1) = GameModeController.applyRadialDeadzone(1.0f, 0.0f, 0.16f)
        assertEquals(1.0f, dx1, 1e-5f)
        assertEquals(0.0f, dy1, 1e-5f)

        val engine = GameKeymapEngine(BuiltinGameProfiles.pubgMobile)
        val touch = GameTouchState()
        engine.setAnalogJoystick(0.6f, 0.0f, 100L, touch)
        assertEquals(1, touch.activeCount())
        engine.setAnalogJoystick(0.0f, 0.0f, 200L, touch)
        assertEquals(0, touch.activeCount())
    }

    @Test
    fun packageAutoSelectionPicksExpectedBuiltinProfile() {
        assertEquals("Free Fire", BuiltinGameProfiles.defaultForPackage("com.dts.freefireth").name)
        assertEquals("PUBG Mobile", BuiltinGameProfiles.defaultForPackage("com.vng.pubgmobile").name)
        assertEquals("Call of Duty: Mobile", BuiltinGameProfiles.defaultForPackage("com.garena.game.codm").name)
        assertEquals("Delta Force", BuiltinGameProfiles.defaultForPackage("com.garena.game.df").name)
        assertEquals("MOBA (Arena / Wild Rift)", BuiltinGameProfiles.defaultForPackage("com.garena.game.kgvn").name)
    }
}
