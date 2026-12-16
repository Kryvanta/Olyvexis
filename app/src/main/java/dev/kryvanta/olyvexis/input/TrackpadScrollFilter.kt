package dev.kryvanta.olyvexis.input

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sign

/**
 * Cleans two-finger phone trackpad scroll motion:
 * - Normalizes raw screen pixels by display density so scroll speed feels consistent across phones.
 * - Filters tiny opposite-direction liftoff jitter while allowing deliberate reversals.
 * - Suppresses minor cross-axis wobble during straight vertical or horizontal scrolling.
 * - Computes a direction-safe release velocity that cannot explode on sub-8ms timestamps.
 */
internal class TrackpadScrollFilter(
    density: Float,
) {
    private val safeDensity = density.coerceAtLeast(1f)
    private val scale = BASE_SCALE / safeDensity
    private val lockThresholdPx = LOCK_THRESHOLD_DP * safeDensity
    private val reverseThresholdPx = REVERSE_THRESHOLD_DP * safeDensity

    private var lockedDirX = 0f
    private var lockedDirY = 0f
    private var lockAccumX = 0f
    private var lockAccumY = 0f
    private var reverseAccumX = 0f
    private var reverseAccumY = 0f

    var totalDx = 0f
        private set
    var totalDy = 0f
        private set
    var velX = 0f
        private set
    var velY = 0f
        private set
    var lastScrollTimeMs = 0L
        private set

    fun onMove(rawDx: Float, rawDy: Float, uptimeMs: Long): Pair<Float, Float>? {
        if (rawDx == 0f && rawDy == 0f) return null

        val filteredRawX = if (abs(rawDy) > abs(rawDx) * AXIS_LOCK_RATIO) 0f else rawDx
        val filteredRawY = if (abs(rawDx) > abs(rawDy) * AXIS_LOCK_RATIO) 0f else rawDy

        val cleanRawX = filterAxisReversal(filteredRawX, isY = false)
        val cleanRawY = filterAxisReversal(filteredRawY, isY = true)
        if (cleanRawX == 0f && cleanRawY == 0f) return null

        // Trackpad convention: fingers moving up (rawDy < 0) scroll content down (sy > 0).
        val sx = -cleanRawX * scale
        val sy = -cleanRawY * scale

        totalDx += sx
        totalDy += sy

        val dt = if (lastScrollTimeMs == 0L) 16L else (uptimeMs - lastScrollTimeMs).coerceIn(MIN_DT_MS, MAX_DT_MS)
        val instVx = sx / dt * 16f
        val instVy = sy / dt * 16f
        velX = if (velX == 0f) instVx else velX * VEL_OLD_WEIGHT + instVx * VEL_NEW_WEIGHT
        velY = if (velY == 0f) instVy else velY * VEL_OLD_WEIGHT + instVy * VEL_NEW_WEIGHT
        lastScrollTimeMs = uptimeMs
        return sx to sy
    }

    /**
     * Returns release velocity for native-wheel momentum, or null if scrolling paused before
     * lifting or if velocity opposes the established scroll direction.
     */
    fun releaseMomentum(endUptimeMs: Long): Pair<Float, Float>? {
        if (lastScrollTimeMs == 0L || (endUptimeMs - lastScrollTimeMs) >= MAX_RELEASE_PAUSE_MS) return null
        val agreesX = lockedDirX == 0f || sign(velX) == -lockedDirX
        val agreesY = lockedDirY == 0f || sign(velY) == -lockedDirY
        val vx = if (agreesX) velX else 0f
        val vy = if (agreesY) velY else 0f
        return if (hypot(vx, vy) > MIN_MOMENTUM_SPEED) vx to vy else null
    }

    private fun filterAxisReversal(delta: Float, isY: Boolean): Float {
        if (delta == 0f) return 0f
        val locked = if (isY) lockedDirY else lockedDirX
        val dir = sign(delta)
        if (locked == 0f) {
            val accum = (if (isY) lockAccumY else lockAccumX) + delta
            if (isY) lockAccumY = accum else lockAccumX = accum
            if (abs(accum) >= lockThresholdPx) {
                if (isY) lockedDirY = sign(accum) else lockedDirX = sign(accum)
            }
            return delta
        }
        if (dir == locked) {
            if (isY) reverseAccumY = 0f else reverseAccumX = 0f
            return delta
        }
        val accum = (if (isY) reverseAccumY else reverseAccumX) + delta
        if (abs(accum) < reverseThresholdPx) {
            if (isY) reverseAccumY = accum else reverseAccumX = accum
            return 0f
        }
        if (isY) {
            lockedDirY = dir
            reverseAccumY = 0f
            velY = 0f
        } else {
            lockedDirX = dir
            reverseAccumX = 0f
            velX = 0f
        }
        return accum
    }

    companion object {
        private const val BASE_SCALE = 2.8f
        private const val LOCK_THRESHOLD_DP = 4f
        private const val REVERSE_THRESHOLD_DP = 10f
        private const val AXIS_LOCK_RATIO = 2.5f
        private const val MIN_DT_MS = 8L
        private const val MAX_DT_MS = 64L
        private const val VEL_OLD_WEIGHT = 0.55f
        private const val VEL_NEW_WEIGHT = 0.45f
        private const val MAX_RELEASE_PAUSE_MS = 80L
        private const val MIN_MOMENTUM_SPEED = 2.5f
    }
}
