package dev.kryvanta.olyvexis.input

import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Turns mouse events for an app window into touch events, for devices where injecting mouse events
 * is unsafe ([InputCompat.mouseInjectionUnsafe]). Primary button drags become a finger, a secondary
 * click becomes a long press, and the wheel becomes a short finger drag that ends with a pause so the
 * app does not fling. Hover and button press/release events have no touch equivalent and are dropped.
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
    private var wheelTotalDx = 0f
    private var wheelTotalDy = 0f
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

    private fun wheel(displayId: Int, atX: Float, atY: Float, v: Float, h: Float, width: Int, height: Int) {
        if (v == 0f && h == 0f || width <= 0 || height <= 0) return
        if (finger == Finger.Drag || finger == Finger.LongPress) return
        if (finger == Finger.Wheel && display != displayId) liftNow()
        maxW = width
        maxH = height
        // VSCROLL > 0 scrolls up, so the content and the finger move down. HSCROLL > 0 scrolls right.
        var dx = -h * WHEEL_STEP
        var dy = v * WHEEL_STEP
        val mag = kotlin.math.hypot(v, h)
        if (finger == Finger.None) {
            // Ignore trailing OS trackpad inertia ticks right after a flick already lifted.
            if (lastLiftWasFlick && (SystemClock.uptimeMillis() - lastLiftTime) < INERTIA_GUARD_MS &&
                mag < INERTIA_TAIL_MAG && (dx * lastLiftDirX + dy * lastLiftDirY) > 0f
            ) {
                return
            }
            velX = 0f
            velY = 0f
            wheelTotalDx = 0f
            wheelTotalDy = 0f
            peakWheelMag = mag
            val minAnchorX = EDGE_MARGIN
            val maxAnchorX = (width - 1f - EDGE_MARGIN).coerceAtLeast(EDGE_MARGIN)
            val minAnchorY = EDGE_MARGIN
            val maxAnchorY = (height - 1f - EDGE_MARGIN).coerceAtLeast(EDGE_MARGIN)
            val horizontalDominant = kotlin.math.abs(dx) > kotlin.math.abs(dy)
            val anchorX = when {
                horizontalDominant && dx < 0f -> maxOf(atX, width * 0.78f)
                horizontalDominant && dx > 0f -> minOf(atX, width * 0.22f)
                else -> atX
            }.coerceIn(minAnchorX, maxAnchorX)
            val anchorY = when {
                !horizontalDominant && dy < 0f -> maxOf(atY, height * 0.78f)
                !horizontalDominant && dy > 0f -> minOf(atY, height * 0.22f)
                else -> atY
            }.coerceIn(minAnchorY, maxAnchorY)
            put(displayId, MotionEvent.ACTION_DOWN, anchorX, anchorY)
            finger = Finger.Wheel
            // Most scrollables ignore movement until it passes the touch slop.
            dx += Math.signum(dx) * SLOP
            dy += Math.signum(dy) * SLOP
        } else if (mag > peakWheelMag) {
            peakWheelMag = mag
        }
        val minBoundX = EDGE_MARGIN
        val maxBoundX = (width - 1f - EDGE_MARGIN).coerceAtLeast(EDGE_MARGIN)
        val minBoundY = EDGE_MARGIN
        val maxBoundY = (height - 1f - EDGE_MARGIN).coerceAtLeast(EDGE_MARGIN)
        val nextX = (x + dx).coerceIn(minBoundX, maxBoundX)
        val nextY = (y + dy).coerceIn(minBoundY, maxBoundY)
        val now = nextTime(minStep = 4L)
        val dt = (now - lastMoveTime).coerceIn(4L, 64L).toFloat()
        val instVx = (nextX - x) / dt
        val instVy = (nextY - y) / dt
        velX = if (velX == 0f) instVx else velX * 0.4f + instVx * 0.6f
        velY = if (velY == 0f) instVy else velY * 0.4f + instVy * 0.6f
        wheelTotalDx += (nextX - x)
        wheelTotalDy += (nextY - y)
        move(nextX, nextY, now)
        val isInertiaTail = peakWheelMag >= FAST_FLICK_MAG && mag < INERTIA_DECAY_MAG && release?.isActive == true
        if (!isInertiaTail) {
            release?.cancel()
            release = scope.launch {
                delay(WHEEL_IDLE_MS)
                liftWheelWithVelocity()
            }
        }
    }

    private fun liftWheelWithVelocity() {
        if (finger != Finger.Wheel) return
        val total = kotlin.math.hypot(wheelTotalDx, wheelTotalDy)
        val speed = kotlin.math.hypot(velX, velY)
        lastLiftTime = SystemClock.uptimeMillis()
        lastLiftWasFlick = peakWheelMag >= FAST_FLICK_MAG || total >= FLING_MIN_DIST
        lastLiftDirX = wheelTotalDx
        lastLiftDirY = wheelTotalDy
        if (total >= FLING_MIN_DIST && speed >= FLING_MIN_SPEED && maxW > 0 && maxH > 0) {
            val now = lastLiftTime
            val clamped = speed.coerceIn(FLING_MIN_SPEED, 1.35f)
            val ux = velX / speed
            val uy = velY / speed
            val tMove = (lastMoveTime + 8L).coerceAtMost(now)
            if (tMove > lastEventTime) {
                val maxBoundX = (maxW - 1f - EDGE_MARGIN).coerceAtLeast(EDGE_MARGIN)
                val maxBoundY = (maxH - 1f - EDGE_MARGIN).coerceAtLeast(EDGE_MARGIN)
                val fx = (x + ux * clamped * 8f).coerceIn(EDGE_MARGIN, maxBoundX)
                val fy = (y + uy * clamped * 8f).coerceIn(EDGE_MARGIN, maxBoundY)
                move(fx, fy, tMove)
            }
            lift(MotionEvent.ACTION_UP, maxOf(lastEventTime + 2L, now.coerceAtMost(lastEventTime + 12L)))
        } else {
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
        const val WHEEL_IDLE_MS = 85L
        const val WHEEL_STEP = 72f
        const val SLOP = 24f
        const val EDGE_MARGIN = 12f
        const val FLING_MIN_DIST = 60f
        const val FLING_MIN_SPEED = 0.25f
        const val FAST_FLICK_MAG = 0.35f
        const val INERTIA_DECAY_MAG = 0.08f
        const val INERTIA_TAIL_MAG = 0.12f
        const val INERTIA_GUARD_MS = 280L
    }
}
