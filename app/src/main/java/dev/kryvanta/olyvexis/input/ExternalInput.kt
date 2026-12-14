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
    data class Counters(
        val moves: Int = 0, val left: Int = 0, val right: Int = 0, val middle: Int = 0, val wheel: Int = 0,
        val name: String = "", val lastKey: String = "",
    )

    private val _counters = MutableStateFlow(Counters())
    val counters = _counters.asStateFlow()

    fun reset() { _counters.value = Counters() }

    /** Last physical key press as the phone app received it, with modifiers, e.g. "Ctrl + Alt + D". */
    fun recordKey(event: KeyEvent) {
        if (event.action != KeyEvent.ACTION_DOWN || event.repeatCount > 0) return
        if (!ExternalDevices.isPhysicalKeyboardEvent(event)) return
        val mods = listOfNotNull(
            "Ctrl".takeIf { event.isCtrlPressed },
            "Alt".takeIf { event.isAltPressed },
            "Win".takeIf { event.isMetaPressed },
            "Shift".takeIf { event.isShiftPressed },
        )
        val key = KeyEvent.keyCodeToString(event.keyCode).removePrefix("KEYCODE_")
        _counters.value = _counters.value.copy(lastKey = (mods + key).joinToString(" + "))
    }

    fun record(event: MotionEvent) {
        if (!PhysicalMouseInput.isMouse(event)) return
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

/**
 * Physical USB OTG or Bluetooth mouse attached to the phone. Supports Android pointer capture for
 * unconstrained relative deltas as well as non-captured hover/click/wheel forwarding over the trackpad.
 */
object PhysicalMouseInput {
    private var lastX = Float.NaN
    private var lastY = Float.NaN
    private var pressedButtons = 0
    @Volatile var isCaptured: Boolean = false
    @Volatile var isCaptureLocked: Boolean = false
    @Volatile var hostTaskId: Int = -1
    @Volatile var onExplicitReleaseRequested: (() -> Unit)? = null
    @Volatile var onReclaimRequested: (() -> Unit)? = null
    @Volatile private var lastInjectedClickMs: Long = 0L
    @Volatile private var refocusTouchDownTime: Long = -1L
    @Volatile private var refocusTouchSentAtMs: Long = 0L
    @Volatile private var captureRequestInFlight: Boolean = false
    @Volatile private var captureRequestSentAtMs: Long = 0L
    private const val CAPTURE_REQUEST_TIMEOUT_MS = 300L

    fun markCaptureRequestInFlight() {
        captureRequestSentAtMs = android.os.SystemClock.uptimeMillis()
        captureRequestInFlight = true
    }

    fun clearCaptureRequestInFlight() {
        captureRequestInFlight = false
    }

    /** True while a requestPointerCapture() call is still settling in InputDispatcher. */
    fun isCaptureRequestInFlight(): Boolean {
        if (!captureRequestInFlight) return false
        if (android.os.SystemClock.uptimeMillis() - captureRequestSentAtMs >= CAPTURE_REQUEST_TIMEOUT_MS) {
            captureRequestInFlight = false
            return false
        }
        return true
    }

    fun markInjectedClick() {
        lastInjectedClickMs = android.os.SystemClock.uptimeMillis()
    }

    fun wasRecentClick(windowMs: Long = 1200L): Boolean =
        (android.os.SystemClock.uptimeMillis() - lastInjectedClickMs) <= windowMs

    fun markRefocusTouch(downTime: Long) {
        refocusTouchDownTime = downTime
        refocusTouchSentAtMs = android.os.SystemClock.uptimeMillis()
    }

    /** Consumes the synthetic refocus tap injected onto the phone display so the trackpad never clicks. */
    fun consumeRefocusTouch(event: MotionEvent): Boolean {
        if (event.deviceId > 0) return false
        if (!event.isFromSource(InputDevice.SOURCE_TOUCHSCREEN)) return false
        val down = refocusTouchDownTime
        if (down <= 0L) return false
        val now = android.os.SystemClock.uptimeMillis()
        if (now - refocusTouchSentAtMs > 1_000L) {
            refocusTouchDownTime = -1L
            return false
        }
        if (abs(event.downTime - down) > 50L) return false
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            refocusTouchDownTime = -1L
        }
        return true
    }

    fun requestExplicitRelease() {
        onExplicitReleaseRequested?.invoke()
    }

    fun requestReclaim() {
        onReclaimRequested?.invoke()
    }

    fun resetCursorAnchor() {
        lastX = Float.NaN
        lastY = Float.NaN
    }

    private val trackableButtons = listOf(
        MotionEvent.BUTTON_PRIMARY to MouseButton.Primary,
        MotionEvent.BUTTON_SECONDARY to MouseButton.Secondary,
        MotionEvent.BUTTON_TERTIARY to MouseButton.Middle,
    )

    fun isMouse(event: MotionEvent): Boolean {
        val src = event.source
        return (src and InputDevice.SOURCE_MOUSE == InputDevice.SOURCE_MOUSE) ||
            (src and InputDevice.SOURCE_MOUSE_RELATIVE == InputDevice.SOURCE_MOUSE_RELATIVE) ||
            (src and InputDevice.SOURCE_TOUCHPAD == InputDevice.SOURCE_TOUCHPAD) ||
            (event.pointerCount > 0 && event.getToolType(0) == MotionEvent.TOOL_TYPE_MOUSE)
    }

    private fun mapButton(button: Int): MouseButton? = when (button) {
        MotionEvent.BUTTON_PRIMARY -> MouseButton.Primary
        MotionEvent.BUTTON_SECONDARY -> MouseButton.Secondary
        MotionEvent.BUTTON_TERTIARY -> MouseButton.Middle
        else -> null
    }

    private fun syncButtonState(targetState: Int) {
        val relevant = targetState and (MotionEvent.BUTTON_PRIMARY or MotionEvent.BUTTON_SECONDARY or MotionEvent.BUTTON_TERTIARY)
        if (relevant == pressedButtons) return
        for ((mask, btn) in trackableButtons) {
            val was = pressedButtons and mask != 0
            val now = relevant and mask != 0
            if (was != now) ActiveInput.handle(InputEvent.Button(btn, now))
        }
        pressedButtons = relevant
    }

    private fun handleCommonAction(event: MotionEvent, buttonFallbackWhenDown: Boolean) {
        when (event.actionMasked) {
            MotionEvent.ACTION_BUTTON_PRESS -> {
                markInjectedClick()
                val mask = event.actionButton
                val btn = mapButton(mask) ?: return
                if (pressedButtons and mask == 0) {
                    pressedButtons = pressedButtons or mask
                    ActiveInput.handle(InputEvent.Button(btn, true))
                }
            }
            MotionEvent.ACTION_BUTTON_RELEASE -> {
                markInjectedClick()
                val mask = event.actionButton
                val btn = mapButton(mask) ?: return
                if (pressedButtons and mask != 0) {
                    pressedButtons = pressedButtons and mask.inv()
                    ActiveInput.handle(InputEvent.Button(btn, false))
                }
            }
            MotionEvent.ACTION_DOWN -> {
                markInjectedClick()
                if (buttonFallbackWhenDown && event.buttonState == 0) {
                    syncButtonState(MotionEvent.BUTTON_PRIMARY)
                } else {
                    syncButtonState(event.buttonState)
                }
            }
            MotionEvent.ACTION_UP -> {
                markInjectedClick()
                syncButtonState(event.buttonState)
            }
            MotionEvent.ACTION_MOVE -> {
                if (event.buttonState != 0 || pressedButtons != 0) {
                    syncButtonState(event.buttonState)
                }
            }
            MotionEvent.ACTION_SCROLL -> {
                markInjectedClick()
                val h = event.getAxisValue(MotionEvent.AXIS_HSCROLL)
                val v = event.getAxisValue(MotionEvent.AXIS_VSCROLL)
                if (h != 0f || v != 0f) {
                    ActiveInput.handle(InputEvent.Scroll(h * 100f, -v * 100f))
                }
            }
            MotionEvent.ACTION_CANCEL -> syncButtonState(0)
        }
    }

    fun onCapturedPointer(event: MotionEvent): Boolean {
        if (ActiveInput.current == null) return false
        val relSource = event.source and InputDevice.SOURCE_MOUSE_RELATIVE == InputDevice.SOURCE_MOUSE_RELATIVE
        var dx = if (relSource) event.x else event.getAxisValue(MotionEvent.AXIS_RELATIVE_X)
        var dy = if (relSource) event.y else event.getAxisValue(MotionEvent.AXIS_RELATIVE_Y)
        if (relSource && dx == 0f && dy == 0f) {
            dx = event.getAxisValue(MotionEvent.AXIS_RELATIVE_X)
            dy = event.getAxisValue(MotionEvent.AXIS_RELATIVE_Y)
        }
        if (dx != 0f || dy != 0f) {
            ActiveInput.handle(InputEvent.PointerMove(dx, dy))
        }
        handleCommonAction(event, buttonFallbackWhenDown = false)
        return true
    }

    /**
     * Hovering means no button is down. A click that lost pointer capture between press and release
     * never delivers its release (Android drops an UP without its DOWN), but the hover that follows does arrive.
     */
    private fun releaseLostButtons() {
        if (pressedButtons != 0) syncButtonState(0)
    }

    fun onTrackpadEvent(event: MotionEvent): Boolean {
        if (!isMouse(event) || ActiveInput.current == null) return false
        MouseCheck.record(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_DOWN -> {
                if (event.actionMasked == MotionEvent.ACTION_HOVER_ENTER) releaseLostButtons()
                if (lastX.isNaN()) {
                    lastX = event.x
                    lastY = event.y
                }
                if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                    handleCommonAction(event, buttonFallbackWhenDown = true)
                }
            }
            MotionEvent.ACTION_HOVER_MOVE, MotionEvent.ACTION_MOVE -> {
                if (event.actionMasked == MotionEvent.ACTION_HOVER_MOVE) releaseLostButtons()
                if (!lastX.isNaN()) {
                    val dx = event.x - lastX
                    val dy = event.y - lastY
                    if (dx != 0f || dy != 0f) {
                        ActiveInput.handle(InputEvent.PointerMove(dx, dy))
                    }
                }
                lastX = event.x
                lastY = event.y
                if (event.actionMasked == MotionEvent.ACTION_MOVE) {
                    handleCommonAction(event, buttonFallbackWhenDown = false)
                }
            }
            MotionEvent.ACTION_HOVER_EXIT -> {
                lastX = Float.NaN
                lastY = Float.NaN
            }
            MotionEvent.ACTION_CANCEL -> {
                lastX = Float.NaN
                lastY = Float.NaN
                // Regaining capture cancels the uncaptured stream; a held button continues in captured events.
                if (!isCaptureLocked) syncButtonState(0)
            }
            else -> handleCommonAction(event, buttonFallbackWhenDown = false)
        }
        return true
    }

    fun reset() {
        lastX = Float.NaN
        lastY = Float.NaN
        if (ActiveInput.current != null) {
            syncButtonState(0)
        } else {
            pressedButtons = 0
        }
    }
}

/**
 * Bounded state machine for reclaiming Android pointer capture after a virtual-display interaction
 * steals global window focus on Android < 14. Tries [Step.FocusTask] once, falls back to at most
 * one rate-limited [Step.RefocusTap] per drop (waiting out the cooldown instead of skipping it),
 * and gives up if focus or capture still does not return.
 */
internal class PointerCaptureReclaim(
    private val focusTaskWaitMs: Long = 60L,
    private val refocusTouchGapMs: Long = 300L,
    private val postRefocusRetryDelayMs: Long = 100L,
    private val requestCaptureRetryDelayMs: Long = 220L,
    private val maxPostRefocusRetries: Int = 20,
    private val maxRefocusTouchesWithoutCapture: Int = 6,
) {
    sealed interface Step {
        data class FocusTask(val nextDelayMs: Long) : Step
        data class Wait(val nextDelayMs: Long) : Step
        data class RefocusTap(val nextDelayMs: Long) : Step
        data class RequestCapture(val nextDelayMs: Long) : Step
        data object GiveUp : Step
    }

    private var focusTaskAttempted = false
    private var refocusTouchSent = false
    private var postRefocusRetries = 0
    private var refocusTouchesWithoutCapture = 0
    private var lastRefocusTouchMs = Long.MIN_VALUE

    fun resetForNewDrop() {
        focusTaskAttempted = false
        refocusTouchSent = false
        postRefocusRetries = 0
    }

    fun onAppClick() {
        // Only start a fresh refocus cycle if the previous drop already sent its refocus tap;
        // otherwise keep the in-flight attempt moving so ACTION_UP of the same click does not delay it.
        if (refocusTouchSent) {
            resetForNewDrop()
        }
    }

    fun onWindowFocusGained() {
        // Focus came back; if it is stolen again before pointer capture completes, allow a fresh attempt.
        resetForNewDrop()
    }

    fun onCaptureGained() {
        resetForNewDrop()
        refocusTouchesWithoutCapture = 0
    }

    fun onReleased() {
        resetForNewDrop()
        refocusTouchesWithoutCapture = 0
    }

    fun nextStep(hasWindowFocus: Boolean, nowMs: Long): Step {
        if (!hasWindowFocus) {
            if (!focusTaskAttempted) {
                focusTaskAttempted = true
                return Step.FocusTask(focusTaskWaitMs)
            }
            if (!refocusTouchSent) {
                if (refocusTouchesWithoutCapture >= maxRefocusTouchesWithoutCapture) {
                    return Step.GiveUp
                }
                val elapsed = if (lastRefocusTouchMs == Long.MIN_VALUE) refocusTouchGapMs else nowMs - lastRefocusTouchMs
                if (elapsed < refocusTouchGapMs) {
                    return Step.Wait((refocusTouchGapMs - elapsed).coerceAtLeast(30L))
                }
                lastRefocusTouchMs = nowMs
                refocusTouchSent = true
                refocusTouchesWithoutCapture++
                postRefocusRetries = 0
                return Step.RefocusTap(60L)
            }
            if (postRefocusRetries >= maxPostRefocusRetries) {
                return Step.GiveUp
            }
            postRefocusRetries++
            return Step.Wait(postRefocusRetryDelayMs)
        }
        if (postRefocusRetries >= maxPostRefocusRetries) {
            return Step.GiveUp
        }
        postRefocusRetries++
        return Step.RequestCapture(requestCaptureRetryDelayMs)
    }
}

/** Classifies physical USB/Bluetooth input devices without letting keyboard composite HID descriptors masquerade as mice. */
object ExternalDevices {
    fun isExternalKeyboard(d: InputDevice): Boolean =
        !d.isVirtual && d.isExternal && d.keyboardType == InputDevice.KEYBOARD_TYPE_ALPHABETIC

    fun isExternalMouse(d: InputDevice): Boolean {
        if (d.isVirtual || !d.isExternal) return false
        val hasMouseSource = d.supportsSource(InputDevice.SOURCE_MOUSE) ||
            d.supportsSource(InputDevice.SOURCE_MOUSE_RELATIVE) ||
            d.supportsSource(InputDevice.SOURCE_TOUCHPAD)
        if (!hasMouseSource) return false
        if (d.keyboardType == InputDevice.KEYBOARD_TYPE_ALPHABETIC) {
            return d.getMotionRange(MotionEvent.AXIS_X, InputDevice.SOURCE_MOUSE) != null ||
                d.getMotionRange(MotionEvent.AXIS_Y, InputDevice.SOURCE_MOUSE) != null ||
                d.getMotionRange(MotionEvent.AXIS_X, InputDevice.SOURCE_TOUCHPAD) != null ||
                d.getMotionRange(MotionEvent.AXIS_RELATIVE_X) != null
        }
        return true
    }

    fun isPhysicalKeyboardEvent(event: KeyEvent): Boolean {
        if (event.deviceId <= 0) return false
        val dev = event.device ?: return false
        return !dev.isVirtual &&
            dev.isExternal &&
            dev.keyboardType != InputDevice.KEYBOARD_TYPE_NONE &&
            !dev.supportsSource(InputDevice.SOURCE_GAMEPAD) &&
            !dev.supportsSource(InputDevice.SOURCE_JOYSTICK)
    }
}

/** Forwards physical Bluetooth/USB keyboard events from the phone host directly to the active desktop session. */
object PhysicalKeyboardInput {
    @Volatile var allowForwarding: Boolean = false

    fun isSystemReservedKey(keyCode: Int): Boolean = when (keyCode) {
        KeyEvent.KEYCODE_VOLUME_UP,
        KeyEvent.KEYCODE_VOLUME_DOWN,
        KeyEvent.KEYCODE_VOLUME_MUTE,
        KeyEvent.KEYCODE_POWER,
        KeyEvent.KEYCODE_SLEEP,
        KeyEvent.KEYCODE_WAKEUP,
        KeyEvent.KEYCODE_CAMERA,
        KeyEvent.KEYCODE_HEADSETHOOK,
        KeyEvent.KEYCODE_BRIGHTNESS_UP,
        KeyEvent.KEYCODE_BRIGHTNESS_DOWN,
        KeyEvent.KEYCODE_HOME,
        KeyEvent.KEYCODE_APP_SWITCH,
        -> true
        else -> false
    }

    fun onKey(event: KeyEvent): Boolean {
        if (!allowForwarding || ActiveInput.current == null) return false
        if (!ExternalDevices.isPhysicalKeyboardEvent(event)) return false
        if (isSystemReservedKey(event.keyCode)) return false
        if (DesktopController.handleShortcutKey(event)) return true
        ActiveInput.handlePhysicalKey(event)
        return true
    }
}
