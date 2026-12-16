package dev.kryvanta.olyvexis.input

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackpadScrollFilterTest {
    @Test
    fun absorbsSmallOppositeLiftoffJitterAndKeepsDownwardMomentum() {
        val filter = TrackpadScrollFilter(density = 3f)
        // Fingers swipe up (rawDy < 0) to scroll content down (sy > 0).
        val s1 = filter.onMove(0f, -24f, 100L)
        val s2 = filter.onMove(0f, -30f, 116L)
        val s3 = filter.onMove(0f, -27f, 132L)
        assertNotNull(s1)
        assertNotNull(s2)
        assertNotNull(s3)
        assertTrue(s3!!.second > 0f)

        // Capacitive peel-off shifts centroid backward by +12px (4dp < 10dp threshold) on a 1ms frame.
        val jitter = filter.onMove(0f, +12f, 133L)
        assertNull(jitter)

        val momentum = filter.releaseMomentum(140L)
        assertNotNull(momentum)
        assertTrue("Momentum must stay downward (positive sy)", momentum!!.second > 0f)
    }

    @Test
    fun allowsDeliberateDirectionReversalOnceThresholdPassed() {
        val filter = TrackpadScrollFilter(density = 3f)
        filter.onMove(0f, -30f, 100L)
        filter.onMove(0f, -30f, 116L)

        // First 20px (~6.7dp) opposite is absorbed.
        assertNull(filter.onMove(0f, +20f, 132L))
        // Next +18px pushes accumulated reversal to 38px (> 30px = 10dp) -> flips cleanly.
        val reversed = filter.onMove(0f, +18f, 148L)
        assertNotNull(reversed)
        assertTrue("Reversed scroll must point upward (negative sy)", reversed!!.second < 0f)

        val nextUp = filter.onMove(0f, +24f, 164L)
        assertNotNull(nextUp)
        assertTrue(nextUp!!.second < 0f)
        val momentum = filter.releaseMomentum(170L)
        assertNotNull(momentum)
        assertTrue("Momentum after deliberate reversal must point upward", momentum!!.second < 0f)
    }

    @Test
    fun suppressesCrossAxisWobbleDuringVerticalScroll() {
        val filter = TrackpadScrollFilter(density = 3f)
        val out = filter.onMove(rawDx = 5f, rawDy = -30f, uptimeMs = 100L)
        assertNotNull(out)
        assertEquals(0f, out!!.first, 0.0001f)
        assertTrue(out.second > 0f)
    }

    @Test
    fun normalizesScrollAcrossDifferentScreenDensities() {
        val lowDpi = TrackpadScrollFilter(density = 2f)
        val highDpi = TrackpadScrollFilter(density = 3f)
        // Same physical 20dp swipe: 40px at 2x vs 60px at 3x.
        val low = lowDpi.onMove(0f, -40f, 100L)!!
        val high = highDpi.onMove(0f, -60f, 100L)!!
        assertEquals(low.second, high.second, 0.001f)
    }

    @Test
    fun stopsMomentumWhenUserPausesBeforeLifting() {
        val filter = TrackpadScrollFilter(density = 3f)
        filter.onMove(0f, -30f, 100L)
        filter.onMove(0f, -30f, 116L)
        assertNull(filter.releaseMomentum(endUptimeMs = 220L))
    }

    @Test
    fun mouseAsTouchMathBlocksOppositeDirectionFling() {
        // Dragged up (scroll down) -300px, but velocity flipped positive (+0.6) from jitter.
        assertFalse(
            MouseAsTouchMath.shouldFling(
                segmentDx = 0f,
                segmentDy = -300f,
                velX = 0f,
                velY = +0.6f,
                pauseMs = 10L,
                maxPauseMs = 75L,
            ),
        )
        // Same drag with aligned negative velocity flings normally.
        assertTrue(
            MouseAsTouchMath.shouldFling(
                segmentDx = 0f,
                segmentDy = -300f,
                velX = 0f,
                velY = -0.6f,
                pauseMs = 10L,
                maxPauseMs = 75L,
            ),
        )
    }

    @Test
    fun mouseAsTouchMathDetectsBoundaryReanchor() {
        assertTrue(MouseAsTouchMath.needsReanchor(pos = 14f, delta = -40f, minBound = 12f, maxBound = 708f))
        assertFalse(MouseAsTouchMath.needsReanchor(pos = 400f, delta = -40f, minBound = 12f, maxBound = 708f))
        assertFalse(MouseAsTouchMath.needsReanchor(pos = 14f, delta = +40f, minBound = 12f, maxBound = 708f))
    }
}
