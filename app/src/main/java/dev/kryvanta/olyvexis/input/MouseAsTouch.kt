package dev.kryvanta.olyvexis.input

import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sign

internal object MouseAsTouchMath {
    const val EDGE_MARGIN = 12f
    const val FLING_MIN_DIST = 60f
    const val FLING_MIN_SPEED = 0.25f

    fun anchorForScroll(at: Float, delta: Float, dominant: Boolean, size: Int): Float {
        val minAnchor = EDGE_MARGIN
        val maxAnchor = (size - 1f - EDGE_MARGIN).coerceAtLeast(EDGE_MARGIN)
        return when {
            dominant && delta < 0f -> maxOf(at, size * 0.85f)
            dominant && delta > 0f -> minOf(at, size * 0.15f)
            else -> at
        }.coerceIn(minAnchor, maxAnchor)
    }

    fun needsReanchor(pos: Float, delta: Float, minBound: Float, maxBound: Float): Boolean {
        if (abs(delta) < 2f) return false
        val clamped = (pos + delta).coerceIn(minBound, maxBound)
        return abs(clamped - pos) < abs(delta) * 0.25f
    }

    fun shouldFling(
        segmentDx: Float,
        segmentDy: Float,
        velX: Float,
        velY: Float,
        pauseMs: Long,
        maxPauseMs: Long,
    ): Boolean {
        if (pauseMs > maxPauseMs) return false
        val total = hypot(segmentDx, segmentDy)
        val speed = hypot(velX, velY)
        if (total < FLING_MIN_DIST || speed < FLING_MIN_SPEED) return false
        return (velX * segmentDx + velY * segmentDy) > 0f
    }
}

/**
 * Turns mouse events for an app window into touch events, for devices where injecting mouse events
 * is unsafe ([InputCompat.mouseInjectionUnsafe]). Primary button drags become a finger, a secondary
 * click becomes a long press, and the wheel becomes a finger drag that lifts cleanly with direction-safe
 * momentum. Hover and button press/release events have no touch equivalent and are dropped.
 *
 * Main thread only. [send] receives a new event that it owns.
 */
internal class MouseAsTouch(
    private val scope: CoroutineScope,
    private val send: (displayId: Int, event: MotionEvent) -> Unit,
) {
    private var display = 0
    private var downTime = 0L
    private var lastEventTime = 0L
    private var lastMoveTime = 0L
    private var x = 0f
    private var y = 0f
    private var velX = 0f
    private var velY = 0f
    private var segmentDx = 0f
    private var segmentDy = 0f
    private var reverseAccumX = 0f
    private var reverseAccumY = 0f
    private var peakWheelMag = 0f
    private var lastLiftTime = 0L
    private var lastLiftDirX = 0f
    private var lastLiftDirY = 0f
    private var lastLiftWasFlick = false
    private var maxW = 0
    private var maxH = 0
    private var finger = Finger.None
    private var release: Job? = null
    private val fingerProps = arrayOf(
        MotionEvent.PointerProperties().apply {
            id = 0
            toolType = MotionEvent.TOOL_TYPE_FINGER
        },
    )
    private val fingerCoords = arrayOf(
        MotionEvent.PointerCoords().apply {
            size = 1f
        },
    )

    private enum class Finger { None, Drag, LongPress, Wheel }

    fun reset() {
        liftNow()
    }

    /** Immediately lifts an active wheel touch drag when a trackpad scroll gesture ends. */
    fun endWheel() {
        if (finger != Finger.Wheel) return
        release?.cancel()
        release = null
        liftWheelWithVelocity(fromExplicitEnd = true)
    }

    /** [width]/[height]: size of the target display, to keep a wheel drag inside it. */
    fun onMouse(displayId: Int, event: MotionEvent, width: Int, height: Int) {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                liftNow()
                val secondary = event.buttonState and MotionEvent.BUTTON_SECONDARY != 0 &&
                    event.buttonState and MotionEvent.BUTTON_PRIMARY == 0
                put(displayId, MotionEvent.ACTION_DOWN, event.x, event.y)
                if (secondary) {
                    finger = Finger.LongPress
                    release = scope.launch {
                        delay(LONG_PRESS_MS)
                        lift(MotionEvent.ACTION_UP)
                    }
                } else {
                    finger = Finger.Drag
                }
            }
            MotionEvent.ACTION_MOVE -> if (finger == Finger.Drag && display == displayId) {
                move(event.x, event.y)
            }
            MotionEvent.ACTION_UP -> if (finger == Finger.Drag && display == displayId) {
                x = event.x
                y = event.y
                lift(MotionEvent.ACTION_UP)
            }
            MotionEvent.ACTION_CANCEL -> if (finger == Finger.Drag || finger == Finger.LongPress) {
                lift(MotionEvent.ACTION_CANCEL)
            }
            MotionEvent.ACTION_SCROLL -> wheel(
                displayId, event.x, event.y,
                event.getAxisValue(MotionEvent.AXIS_VSCROLL), event.getAxisValue(MotionEvent.AXIS_HSCROLL),
                width, height,
            )
        }
    }

    private fun startWheelFinger(displayId: Int, atX: Float, atY: Float, dx: Float, dy: Float, width: Int, height: Int) {
        val horizontalDominant = abs(dx) > abs(dy)
        val anchorX = MouseAsTouchMath.anchorForScroll(atX, dx, horizontalDominant, width)
        val anchorY = MouseAsTouchMath.anchorForScroll(atY, dy, !horizontalDominant, height)
        put(displayId, MotionEvent.ACTION_DOWN, anchorX, anchorY)
        finger = Finger.Wheel
    }

    private fun wheel(displayId: Int, atX: Float, atY: Float, v: Float, h: Float, width: Int, height: Int) {
        if (v == 0f && h == 0f || width <= 0 || height <= 0) return
        if (finger == Finger.Drag || finger == Finger.LongPress) return
        if (finger == Finger.Wheel && display != displayId) liftNow()
        maxW = width
        maxH = height
        // VSCROLL > 0 scrolls up, so the content and the finger move down. HSCROLL > 0 scrolls right.
        var dx = -h * WHEEL_STEP
        var dy = v * WHEEL_STEP
        val mag = hypot(v, h)
        val minBoundX = MouseAsTouchMath.EDGE_MARGIN
        val maxBoundX = (width - 1f - MouseAsTouchMath.EDGE_MARGIN).coerceAtLeast(MouseAsTouchMath.EDGE_MARGIN)
        val minBoundY = MouseAsTouchMath.EDGE_MARGIN
        val maxBoundY = (height - 1f - MouseAsTouchMath.EDGE_MARGIN).coerceAtLeast(MouseAsTouchMath.EDGE_MARGIN)

        var addedSlop = false
        if (finger == Finger.None) {
            // Ignore trailing OS trackpad inertia ticks right after a flick already lifted.
            if (lastLiftWasFlick && (SystemClock.uptimeMillis() - lastLiftTime) < INERTIA_GUARD_MS &&
                mag < INERTIA_TAIL_MAG && (dx * lastLiftDirX + dy * lastLiftDirY) > 0f
            ) {
                return
            }
            velX = 0f
            velY = 0f
            segmentDx = 0f
            segmentDy = 0f
            reverseAccumX = 0f
            reverseAccumY = 0f
            peakWheelMag = mag
            startWheelFinger(displayId, atX, atY, dx, dy, width, height)
            // Most scrollables ignore movement until it passes the touch slop.
            dx += Math.signum(dx) * SLOP
            dy += Math.signum(dy) * SLOP
            addedSlop = true
        } else {
            if (mag > peakWheelMag) peakWheelMag = mag
            // Re-anchor smoothly if a long continuous scroll runs out of virtual screen room.
            val blockedX = MouseAsTouchMath.needsReanchor(x, dx, minBoundX, maxBoundX)
            val blockedY = MouseAsTouchMath.needsReanchor(y, dy, minBoundY, maxBoundY)
            if (blockedX || blockedY) {
                val savedVelX = velX
                val savedVelY = velY
                val savedSegDx = segmentDx
                val savedSegDy = segmentDy
                val savedPeak = peakWheelMag
                lift(MotionEvent.ACTION_UP)
                startWheelFinger(displayId, atX, atY, dx, dy, width, height)
                velX = savedVelX
                velY = savedVelY
                segmentDx = savedSegDx
                segmentDy = savedSegDy
                peakWheelMag = savedPeak
                dx += Math.signum(dx) * SLOP
                dy += Math.signum(dy) * SLOP
                addedSlop = true
            }
        }
        val nextX = (x + dx).coerceIn(minBoundX, maxBoundX)
        val nextY = (y + dy).coerceIn(minBoundY, maxBoundY)
        val stepX = nextX - x
        val stepY = nextY - y
        val now = nextTime(minStep = 4L)
        val dt = (now - lastMoveTime).coerceIn(MIN_VEL_DT_MS, MAX_VEL_DT_MS).toFloat()
        val effStepX = if (addedSlop) stepX - Math.signum(stepX) * minOf(abs(stepX), SLOP) else stepX
        val effStepY = if (addedSlop) stepY - Math.signum(stepY) * minOf(abs(stepY), SLOP) else stepY
        updateSegmentAndVelocity(effStepX, effStepY, dt)
        move(nextX, nextY, now)
        val isInertiaTail = peakWheelMag >= FAST_FLICK_MAG && mag < INERTIA_DECAY_MAG && release?.isActive == true
        if (!isInertiaTail) {
            release?.cancel()
            release = scope.launch {
                delay(WHEEL_IDLE_MS)
                liftWheelWithVelocity(fromExplicitEnd = false)
            }
        }
    }

    private fun updateSegmentAndVelocity(stepX: Float, stepY: Float, dt: Float) {
        updateAxisTracking(stepX, dt, isY = false)
        updateAxisTracking(stepY, dt, isY = true)
    }

    private fun updateAxisTracking(step: Float, dt: Float, isY: Boolean) {
        if (step == 0f) return
        val seg = if (isY) segmentDy else segmentDx
        val sameDir = seg == 0f || sign(step) == sign(seg)
        if (sameDir) {
            if (isY) {
                segmentDy += step
                reverseAccumY = 0f
            } else {
                segmentDx += step
                reverseAccumX = 0f
            }
            val instV = step / dt
            if (isY) {
                velY = if (velY == 0f) instV else velY * VEL_OLD_WEIGHT + instV * VEL_NEW_WEIGHT
            } else {
                velX = if (velX == 0f) instV else velX * VEL_OLD_WEIGHT + instV * VEL_NEW_WEIGHT
            }
            return
        }
        // Opposite tick: require sustained reversal before flipping fling direction so liftoff jitter cannot bounce back.
        val rev = (if (isY) reverseAccumY else reverseAccumX) + step
        if (abs(rev) < REVERSE_RESET_DIST) {
            if (isY) {
                reverseAccumY = rev
                velY *= 0.5f
            } else {
                reverseAccumX = rev
                velX *= 0.5f
            }
            return
        }
        val instV = step / dt
        if (isY) {
            segmentDy = rev
            reverseAccumY = 0f
            velY = instV
        } else {
            segmentDx = rev
            reverseAccumX = 0f
            velX = instV
        }
    }

    private fun liftWheelWithVelocity(fromExplicitEnd: Boolean) {
        if (finger != Finger.Wheel) return
        val now = SystemClock.uptimeMillis()
        val pauseMs = (now - lastMoveTime).coerceAtLeast(0L)
        val maxPauseMs = if (fromExplicitEnd) EXPLICIT_FLING_MAX_PAUSE_MS else WHEEL_IDLE_MS + 40L
        val total = hypot(segmentDx, segmentDy)
        val speed = hypot(velX, velY)
        lastLiftTime = now
        lastLiftWasFlick = peakWheelMag >= FAST_FLICK_MAG || total >= MouseAsTouchMath.FLING_MIN_DIST
        lastLiftDirX = segmentDx
        lastLiftDirY = segmentDy
        if (MouseAsTouchMath.shouldFling(segmentDx, segmentDy, velX, velY, pauseMs, maxPauseMs) && maxW > 0 && maxH > 0) {
            val clamped = speed.coerceIn(MouseAsTouchMath.FLING_MIN_SPEED, MAX_FLING_SPEED)
            val ux = velX / speed
            val uy = velY / speed
            val tMove = (lastMoveTime + 8L).coerceAtMost(now)
            if (tMove > lastEventTime) {
                val maxBoundX = (maxW - 1f - MouseAsTouchMath.EDGE_MARGIN).coerceAtLeast(MouseAsTouchMath.EDGE_MARGIN)
                val maxBoundY = (maxH - 1f - MouseAsTouchMath.EDGE_MARGIN).coerceAtLeast(MouseAsTouchMath.EDGE_MARGIN)
                val fx = (x + ux * clamped * 8f).coerceIn(MouseAsTouchMath.EDGE_MARGIN, maxBoundX)
                val fy = (y + uy * clamped * 8f).coerceIn(MouseAsTouchMath.EDGE_MARGIN, maxBoundY)
                move(fx, fy, tMove)
            }
            lift(MotionEvent.ACTION_UP, maxOf(lastEventTime + 2L, now.coerceAtMost(lastEventTime + 12L)))
        } else {
            // If an opposite-direction jitter occurred right before lift, emit a stationary sample before UP
            // so the target app's VelocityTracker does not fling in reverse.
            if (reverseAccumX != 0f || reverseAccumY != 0f) {
                move(x, y, nextTime(minStep = 1L))
            }
            lift(MotionEvent.ACTION_UP)
        }
    }

    private fun liftNow() {
        if (finger != Finger.None) lift(if (finger == Finger.Drag) MotionEvent.ACTION_CANCEL else MotionEvent.ACTION_UP)
    }

    private fun lift(action: Int, eventTime: Long = nextTime(minStep = 1L)) {
        release?.cancel()
        release = null
        if (finger == Finger.None) return
        finger = Finger.None
        velX = 0f
        velY = 0f
        segmentDx = 0f
        segmentDy = 0f
        reverseAccumX = 0f
        reverseAccumY = 0f
        emit(action, eventTime)
    }

    private fun put(displayId: Int, action: Int, atX: Float, atY: Float) {
        display = displayId
        val now = nextTime(minStep = 1L)
        downTime = now
        lastMoveTime = now
        x = atX
        y = atY
        emit(action, now)
    }

    private fun move(toX: Float, toY: Float, eventTime: Long = nextTime(minStep = 1L)) {
        x = toX
        y = toY
        lastMoveTime = eventTime
        emit(MotionEvent.ACTION_MOVE, eventTime)
    }

    private fun nextTime(minStep: Long): Long {
        val t = maxOf(SystemClock.uptimeMillis(), lastEventTime + minStep)
        lastEventTime = t
        return t
    }

    private fun emit(action: Int, eventTime: Long) {
        fingerCoords[0].apply {
            this.x = this@MouseAsTouch.x
            this.y = this@MouseAsTouch.y
            pressure = if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) 0f else 1f
        }
        send(
            display,
            MotionEvent.obtain(
                downTime, eventTime, action, 1, fingerProps, fingerCoords,
                0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0,
            ),
        )
    }

    private companion object {
        const val LONG_PRESS_MS = 650L
        const val WHEEL_IDLE_MS = 105L
        const val EXPLICIT_FLING_MAX_PAUSE_MS = 75L
        const val WHEEL_STEP = 72f
        const val SLOP = 24f
        const val REVERSE_RESET_DIST = 40f
        const val MIN_VEL_DT_MS = 8L
        const val MAX_VEL_DT_MS = 64L
        const val VEL_OLD_WEIGHT = 0.55f
        const val VEL_NEW_WEIGHT = 0.45f
        const val MAX_FLING_SPEED = 1.15f
        const val FAST_FLICK_MAG = 0.35f
        const val INERTIA_DECAY_MAG = 0.08f
        const val INERTIA_TAIL_MAG = 0.12f
        const val INERTIA_GUARD_MS = 280L
    }
}
