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
    private var x = 0f
    private var y = 0f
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
        // VSCROLL > 0 scrolls up, so the content and the finger move down. HSCROLL > 0 scrolls right.
        var dx = -h * WHEEL_STEP
        var dy = v * WHEEL_STEP
        if (finger == Finger.None) {
            put(displayId, MotionEvent.ACTION_DOWN, atX, atY)
            finger = Finger.Wheel
            // Most scrollables ignore movement until it passes the touch slop.
            dx += Math.signum(dx) * SLOP
            dy += Math.signum(dy) * SLOP
        }
        release?.cancel()
        move((x + dx).coerceIn(0f, width - 1f), (y + dy).coerceIn(0f, height - 1f))
        // Lifting after a pause gives the app no velocity, so the page stops where the wheel left it.
        release = scope.launch {
            delay(WHEEL_IDLE_MS)
            lift(MotionEvent.ACTION_UP)
        }
    }

    private fun liftNow() {
        if (finger != Finger.None) lift(if (finger == Finger.Drag) MotionEvent.ACTION_CANCEL else MotionEvent.ACTION_UP)
    }

    private fun lift(action: Int) {
        release?.cancel()
        release = null
        if (finger == Finger.None) return
        finger = Finger.None
        emit(action)
    }

    private fun put(displayId: Int, action: Int, atX: Float, atY: Float) {
        display = displayId
        downTime = SystemClock.uptimeMillis()
        x = atX
        y = atY
        emit(action)
    }

    private fun move(toX: Float, toY: Float) {
        x = toX
        y = toY
        emit(MotionEvent.ACTION_MOVE)
    }

    private fun emit(action: Int) {
        fingerCoords[0].apply {
            this.x = this@MouseAsTouch.x
            this.y = this@MouseAsTouch.y
            pressure = if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) 0f else 1f
        }
        send(
            display,
            MotionEvent.obtain(
                downTime, SystemClock.uptimeMillis(), action, 1, fingerProps, fingerCoords,
                0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0,
            ),
        )
    }

    private companion object {
        const val LONG_PRESS_MS = 650L
        const val WHEEL_IDLE_MS = 120L
        const val WHEEL_STEP = 120f
        const val SLOP = 24f
    }
}
