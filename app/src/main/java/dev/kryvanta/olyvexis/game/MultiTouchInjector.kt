package dev.kryvanta.olyvexis.game

import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import kotlin.math.abs

/**
 * Converts normalized multi-touch [TouchContact] snapshots into Android [MotionEvent] streams
 * (`ACTION_DOWN`, `ACTION_POINTER_DOWN`, `ACTION_MOVE`, `ACTION_POINTER_UP`, `ACTION_UP`)
 * ready for injection into a virtual display via `IShellService.injectMotionEvent`.
 */
class MultiTouchInjector(
    private val dispatch: (displayId: Int, event: MotionEvent) -> Unit,
) {
    private val active = LinkedHashMap<Int, Pair<Float, Float>>()
    private var downTime = 0L
    private var activeDisplayId = -1

    @Synchronized
    fun applyFrame(displayId: Int, width: Int, height: Int, contacts: List<TouchContact>) {
        if (width <= 0 || height <= 0) return
        if (activeDisplayId != -1 && activeDisplayId != displayId) {
            cancelAll()
        }
        activeDisplayId = displayId

        val maxX = (width - 1).coerceAtLeast(1).toFloat()
        val maxY = (height - 1).coerceAtLeast(1).toFloat()
        val now = SystemClock.uptimeMillis()

        val incomingDown = ArrayList<TouchContact>(contacts.size)
        val releases = ArrayList<Int>(contacts.size)
        for (c in contacts) {
            if (c.touching) incomingDown.add(c) else releases.add(c.slot)
        }

        // 1. Release lifted fingers first so slot reuse is always clean.
        for (id in releases) {
            val idx = indexOfKey(id)
            if (idx < 0) continue
            if (active.size == 1) {
                emit(displayId, MotionEvent.ACTION_UP, now)
                active.remove(id)
                downTime = 0L
            } else {
                val action = MotionEvent.ACTION_POINTER_UP or (idx shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
                emit(displayId, action, now)
                active.remove(id)
            }
        }

        // 2. Press new fingers or update coordinates of held fingers.
        var moved = false
        for (c in incomingDown) {
            val px = (c.x * maxX).coerceIn(0f, maxX)
            val py = (c.y * maxY).coerceIn(0f, maxY)
            val prev = active[c.slot]
            if (prev == null) {
                val wasEmpty = active.isEmpty()
                active[c.slot] = px to py
                if (wasEmpty) {
                    downTime = now
                    emit(displayId, MotionEvent.ACTION_DOWN, now)
                } else {
                    val idx = indexOfKey(c.slot)
                    val action = MotionEvent.ACTION_POINTER_DOWN or (idx shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
                    emit(displayId, action, now)
                }
            } else if (abs(prev.first - px) >= 0.5f || abs(prev.second - py) >= 0.5f) {
                active[c.slot] = px to py
                moved = true
            }
        }

        if (moved && active.isNotEmpty()) {
            emit(displayId, MotionEvent.ACTION_MOVE, now)
        }
    }

    @Synchronized
    fun cancelAll() {
        if (active.isEmpty() || activeDisplayId <= 0) {
            active.clear()
            downTime = 0L
            activeDisplayId = -1
            return
        }
        val now = SystemClock.uptimeMillis()
        emit(activeDisplayId, MotionEvent.ACTION_CANCEL, now)
        active.clear()
        downTime = 0L
        activeDisplayId = -1
    }

    private fun indexOfKey(id: Int): Int {
        var i = 0
        for (k in active.keys) {
            if (k == id) return i
            i++
        }
        return -1
    }

    private fun emit(displayId: Int, action: Int, eventTime: Long) {
        val count = active.size
        if (count == 0) return
        val props = Array(count) { MotionEvent.PointerProperties() }
        val coords = Array(count) { MotionEvent.PointerCoords() }
        var i = 0
        for ((id, pos) in active) {
            props[i].id = id
            props[i].toolType = MotionEvent.TOOL_TYPE_FINGER
            coords[i].x = pos.first
            coords[i].y = pos.second
            coords[i].pressure = 1f
            coords[i].size = 1f
            i++
        }
        val dt = if (downTime > 0L) downTime else eventTime
        val event = MotionEvent.obtain(
            dt,
            eventTime,
            action,
            count,
            props,
            coords,
            0,
            0,
            1f,
            1f,
            0,
            0,
            InputDevice.SOURCE_TOUCHSCREEN,
            0,
        )
        dispatch(displayId, event)
    }
}

/** Maps Android [KeyEvent] keycodes and browser DOM codes to canonical Mirrovex key names. */
object GameKeyNames {
    fun fromAndroidKeyCode(keyCode: Int): String? = when (keyCode) {
        in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z -> ('A' + (keyCode - KeyEvent.KEYCODE_A)).toString()
        in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> ('0' + (keyCode - KeyEvent.KEYCODE_0)).toString()
        in KeyEvent.KEYCODE_F1..KeyEvent.KEYCODE_F12 -> "F${keyCode - KeyEvent.KEYCODE_F1 + 1}"
        KeyEvent.KEYCODE_SPACE -> "Space"
        KeyEvent.KEYCODE_TAB -> "Tab"
        KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> "Enter"
        KeyEvent.KEYCODE_ESCAPE -> "Escape"
        KeyEvent.KEYCODE_GRAVE -> "Backquote"
        KeyEvent.KEYCODE_SHIFT_LEFT -> "ShiftLeft"
        KeyEvent.KEYCODE_SHIFT_RIGHT -> "ShiftRight"
        KeyEvent.KEYCODE_CTRL_LEFT -> "ControlLeft"
        KeyEvent.KEYCODE_CTRL_RIGHT -> "ControlRight"
        KeyEvent.KEYCODE_ALT_LEFT -> "AltLeft"
        KeyEvent.KEYCODE_ALT_RIGHT -> "AltRight"
        KeyEvent.KEYCODE_CAPS_LOCK -> "CapsLock"
        KeyEvent.KEYCODE_MINUS -> "Minus"
        KeyEvent.KEYCODE_EQUALS -> "Equal"
        KeyEvent.KEYCODE_LEFT_BRACKET -> "BracketLeft"
        KeyEvent.KEYCODE_RIGHT_BRACKET -> "BracketRight"
        KeyEvent.KEYCODE_DPAD_UP -> "ArrowUp"
        KeyEvent.KEYCODE_DPAD_DOWN -> "ArrowDown"
        KeyEvent.KEYCODE_DPAD_LEFT -> "ArrowLeft"
        KeyEvent.KEYCODE_DPAD_RIGHT -> "ArrowRight"
        KeyEvent.KEYCODE_BUTTON_A -> "GamepadSouth"
        KeyEvent.KEYCODE_BUTTON_B -> "GamepadEast"
        KeyEvent.KEYCODE_BUTTON_X -> "GamepadWest"
        KeyEvent.KEYCODE_BUTTON_Y -> "GamepadNorth"
        KeyEvent.KEYCODE_BUTTON_L1 -> "GamepadL1"
        KeyEvent.KEYCODE_BUTTON_R1 -> "GamepadR1"
        KeyEvent.KEYCODE_BUTTON_L2 -> "GamepadL2"
        KeyEvent.KEYCODE_BUTTON_R2 -> "GamepadR2"
        KeyEvent.KEYCODE_BUTTON_THUMBL -> "GamepadL3"
        KeyEvent.KEYCODE_BUTTON_THUMBR -> "GamepadR3"
        KeyEvent.KEYCODE_BUTTON_START -> "GamepadStart"
        KeyEvent.KEYCODE_BUTTON_SELECT -> "GamepadSelect"
        else -> null
    }

    fun fromDomCode(code: String): String? = when {
        code.length == 4 && code.startsWith("Key") -> code.substring(3)
        code.length == 6 && code.startsWith("Digit") -> code.substring(5)
        code in setOf(
            "Space", "Tab", "Enter", "Escape", "Backquote",
            "ShiftLeft", "ShiftRight", "ControlLeft", "ControlRight",
            "AltLeft", "AltRight", "CapsLock", "Minus", "Equal",
            "BracketLeft", "BracketRight",
            "ArrowUp", "ArrowDown", "ArrowLeft", "ArrowRight",
            "F1", "F2", "F3", "F4", "F5", "F6", "F7", "F8", "F9", "F10", "F11", "F12",
        ) -> code
        else -> null
    }
}
