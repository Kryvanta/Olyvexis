package dev.kryvanta.olyvexis.input

import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import dev.kryvanta.olyvexis.desktop.DesktopController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * A game controller (Xbox, PlayStation, etc.), as in iDesk's ControllerInput. When an app window is in front, the app
 * (a game) gets the controller; otherwise it drives the desktop: left stick moves the pointer, right stick scrolls,
 * A clicks, B goes back, X right-clicks, Start opens the app drawer, Select opens Quick Search.
 */
object GamepadInput {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var lx = 0f
    private var ly = 0f
    private var rx = 0f
    private var ry = 0f
    private var mover: Job? = null

    private fun isPad(source: Int) =
        source and InputDevice.SOURCE_GAMEPAD == InputDevice.SOURCE_GAMEPAD ||
            source and InputDevice.SOURCE_JOYSTICK == InputDevice.SOURCE_JOYSTICK

    fun onKey(event: KeyEvent): Boolean {
        if (!isPad(event.source) || ActiveInput.current == null) return false
        val top = DesktopController.topWindow()
        if (top?.displayId != null) {
            DesktopController.forwardKey(top.id, event)
            return true
        }
        val down = event.action == KeyEvent.ACTION_DOWN
        if (event.repeatCount > 0) return true
        when (event.keyCode) {
            KeyEvent.KEYCODE_BUTTON_A -> ActiveInput.handle(InputEvent.Button(MouseButton.Primary, down))
            KeyEvent.KEYCODE_BUTTON_X -> ActiveInput.handle(InputEvent.Button(MouseButton.Secondary, down))
            KeyEvent.KEYCODE_BUTTON_B -> ActiveInput.handle(InputEvent.Key(KeyEvent.KEYCODE_BACK, down, 0))
            KeyEvent.KEYCODE_BUTTON_START -> if (down) DesktopController.toggleOverlay(DesktopController.drawerOpen)
            KeyEvent.KEYCODE_BUTTON_SELECT -> if (down) DesktopController.toggleOverlay(DesktopController.spotlightOpen)
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT ->
                ActiveInput.handle(InputEvent.Key(event.keyCode, down, 0))
            else -> return false
        }
        return true
    }

    fun onMotion(event: MotionEvent): Boolean {
        if (!isPad(event.source) || ActiveInput.current == null) return false
        val top = DesktopController.topWindow()
        if (top?.displayId != null) {
            DesktopController.forwardMotion(top.id, event)
            return true
        }
        lx = event.getAxisValue(MotionEvent.AXIS_X)
        ly = event.getAxisValue(MotionEvent.AXIS_Y)
        rx = event.getAxisValue(MotionEvent.AXIS_Z)
        ry = event.getAxisValue(MotionEvent.AXIS_RZ)
        // Steady movement only while a stick is held off-centre and an input session is active.
        if (moving() && mover?.isActive != true) {
            mover = scope.launch {
                while (isActive && ActiveInput.current != null && moving()) {
                    if (abs(lx) > 0.12f || abs(ly) > 0.12f) {
                        ActiveInput.handle(InputEvent.PointerMove(lx * abs(lx) * 18f, ly * abs(ly) * 18f))
                    }
                    if (abs(rx) > 0.15f || abs(ry) > 0.15f) ActiveInput.handle(InputEvent.Scroll(-rx * 6f, -ry * 6f))
                    delay(16)
                }
                if (ActiveInput.current == null) {
                    lx = 0f; ly = 0f; rx = 0f; ry = 0f
                }
            }
        }
        return true
    }

    private fun moving() = abs(lx) > 0.12f || abs(ly) > 0.12f || abs(rx) > 0.15f || abs(ry) > 0.15f
}

/** What the phone receives from a mouse, live (iDesk's Mouse check). */
object MouseCheck {
    data class Counters(val moves: Int = 0, val left: Int = 0, val right: Int = 0, val middle: Int = 0, val wheel: Int = 0, val name: String = "")

    private val _counters = MutableStateFlow(Counters())
    val counters = _counters.asStateFlow()

    fun reset() { _counters.value = Counters() }

    fun record(event: MotionEvent) {
        if (event.source and InputDevice.SOURCE_MOUSE != InputDevice.SOURCE_MOUSE &&
            event.source and InputDevice.SOURCE_TOUCHPAD != InputDevice.SOURCE_TOUCHPAD
        ) return
        val c = _counters.value
        val name = event.device?.name ?: c.name
        _counters.value = when (event.actionMasked) {
            MotionEvent.ACTION_HOVER_MOVE, MotionEvent.ACTION_MOVE -> c.copy(moves = c.moves + 1, name = name)
            MotionEvent.ACTION_BUTTON_PRESS -> when (event.actionButton) {
                MotionEvent.BUTTON_SECONDARY -> c.copy(right = c.right + 1, name = name)
                MotionEvent.BUTTON_TERTIARY -> c.copy(middle = c.middle + 1, name = name)
                else -> c.copy(left = c.left + 1, name = name)
            }
            MotionEvent.ACTION_SCROLL -> c.copy(wheel = c.wheel + 1, name = name)
            else -> c
        }
    }
}
