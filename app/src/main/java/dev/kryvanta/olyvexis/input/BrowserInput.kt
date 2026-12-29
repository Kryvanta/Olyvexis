package dev.kryvanta.olyvexis.input

import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import dev.kryvanta.olyvexis.desktop.DesktopController
import dev.kryvanta.olyvexis.desktop.DesktopActivity
import dev.kryvanta.olyvexis.shizuku.ShizukuManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * Browser mouse and keyboard events to desktop display.
 *
 * JSON messages from the web client (see assets/web/index.html):
 * - `{"t":"m","a":"move|down|up","x":0..1,"y":0..1,"b":buttonsMask,"btn":changedButton}`
 *   (`b` matches MouseEvent.buttons: 1 left, 2 right, 4 middle, same as MotionEvent.BUTTON_*)
 * - `{"t":"w","x":..,"y":..,"dx":..,"dy":..}` wheel scroll in browser pixels
 * - `{"t":"k","a":"down|up","code":"KeyA","m":modifiers (1 Shift, 2 Ctrl, 4 Alt, 8 Meta),"r":repeat}`
 * - `{"t":"txt","s":"..."}` composed text from client IME
 *
 * Events target the desktop display; DesktopActivity forwards them to the app window under the
 * cursor or the top-most window (for keyboard events).
 */
class BrowserInput(
    private val displayId: Int,
    @Volatile private var width: Int,
    @Volatile private var height: Int,
    private val onResizeRequested: ((Int, Int) -> Unit)? = null,
    private val onRemoteClipboard: ((String) -> Unit)? = null,
    private val onQuickAction: ((String) -> Unit)? = null,
) {
    private class PendingMove(
        val action: Int,
        val x: Float,
        val y: Float,
        val buttons: Int,
        val downTime: Long,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queue = Channel<suspend () -> Unit>(Channel.UNLIMITED)
    private val moveLock = Any()
    private var pendingMove: PendingMove? = null
    private var moveScheduled = false
    private var moveGeneration = 0L
    private var buttons = 0
    private var downTime = 0L
    private var pointerX = 0f
    private var pointerY = 0f
    private val keyDownTimes = ConcurrentHashMap<Int, Long>()
    private val textInjectedPhysicalKeys = ConcurrentHashMap.newKeySet<Int>()
    private val virtualKeyboardMap: KeyCharacterMap by lazy {
        KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD)
    }

    init {
        // Shown from the start: on a TV nothing else tells where the phone's trackpad points.
        DesktopController.cursor.value = width / 2f to height / 2f
        scope.launch {
            for (task in queue) runCatching { task() }.onFailure { Log.w(TAG, "Could not inject input", it) }
        }
    }

    fun updateSize(newWidth: Int, newHeight: Int) {
        width = newWidth
        height = newHeight
        cursorX = cursorX.coerceIn(0f, (newWidth - 1).coerceAtLeast(0).toFloat())
        cursorY = cursorY.coerceIn(0f, (newHeight - 1).coerceAtLeast(0).toFloat())
    }

    fun onMessage(text: String) {
        val msg = runCatching { JSONObject(text) }.getOrNull() ?: return
        when (msg.optString("t")) {
            "m" -> mouse(msg)
            "gm" -> gameMouseDelta(msg)
            "w" -> wheel(msg)
            "k" -> key(msg)
            "txt" -> msg.optString("s").takeIf { it.isNotEmpty() }?.let { s ->
                sendKeys { it.injectText(displayId, s) }
            }
            "resize" -> {
                val w = msg.optInt("w")
                val h = msg.optInt("h")
                if (w > 0 && h > 0) onResizeRequested?.invoke(w, h)
            }
            "clip" -> msg.optString("text").takeIf { it.isNotEmpty() }?.let { text ->
                onRemoteClipboard?.invoke(text)
            }
            "action" -> msg.optString("name").takeIf { it.isNotEmpty() }?.let { action ->
                onQuickAction?.invoke(action)
            }
        }
    }

    private fun gameMouseDelta(msg: JSONObject) {
        val dx = msg.optDouble("dx", 0.0).toFloat()
        val dy = msg.optDouble("dy", 0.0).toFloat()
        if (dx.isFinite() && dy.isFinite() && (dx != 0f || dy != 0f)) {
            dev.kryvanta.olyvexis.game.GameModeController.onMouseDelta(dx, dy)
        }
    }

    @Synchronized
    private fun mouse(msg: JSONObject) {
        val actionName = msg.optString("a")
        val game = dev.kryvanta.olyvexis.game.GameModeController
        if (game.isActive() || (game.editing.value && game.capturingControlIndex.value != null)) {
            if (actionName == "down" || actionName == "up") {
                val btnName = when (msg.optInt("btn")) {
                    0 -> "MouseLeft"
                    1 -> "MouseMiddle"
                    2 -> "MouseRight"
                    else -> null
                }
                if (btnName != null && game.onMouseButton(btnName, actionName == "down")) return
            } else if (actionName == "move" && game.isActive()) {
                val dx = msg.optDouble("dx", 0.0).toFloat()
                val dy = msg.optDouble("dy", 0.0).toFloat()
                if (dx.isFinite() && dy.isFinite() && (dx != 0f || dy != 0f)) {
                    game.onMouseDelta(dx, dy)
                }
                return
            }
        }
        if (actionName == "cancel") {
            handleMouseCancel()
            return
        }
        val rawX = msg.optDouble("x")
        val rawY = msg.optDouble("y")
        if (!rawX.isFinite() || !rawY.isFinite()) return
        val x = (rawX * width).toFloat().coerceIn(0f, (width - 1).coerceAtLeast(0).toFloat())
        val y = (rawY * height).toFloat().coerceIn(0f, (height - 1).coerceAtLeast(0).toFloat())
        val newButtons = msg.optInt("b") and (BUTTON_PRIMARY or BUTTON_SECONDARY or BUTTON_TERTIARY)
        val changed = when (msg.optInt("btn")) {
            0 -> BUTTON_PRIMARY
            1 -> BUTTON_TERTIARY
            2 -> BUTTON_SECONDARY
            else -> 0
        }
        cursorX = x
        cursorY = y
        if (!drawCursor) DesktopController.cursor.value = null
        handleMouse(actionName, x, y, newButtons, changed)
    }

    @Synchronized
    private fun handleMouseCancel() {
        if (buttons != 0) {
            val x = pointerX
            val y = pointerY
            val dt = downTime
            buttons = 0
            pointer(MotionEvent.ACTION_CANCEL, x, y, 0, 0, dt)
        }
    }

    @Synchronized
    private fun handleMouse(actionName: String, x: Float, y: Float, newButtons: Int, changed: Int) {
        pointerX = x
        pointerY = y
        when (actionName) {
            "move" -> {
                val action = if (buttons == 0) MotionEvent.ACTION_HOVER_MOVE else MotionEvent.ACTION_MOVE
                pointer(action, x, y, buttons, 0, downTime)
            }
            "down" -> {
                val first = buttons == 0
                buttons = buttons or changed
                if (first) downTime = SystemClock.uptimeMillis()
                val b = buttons
                val dt = downTime
                if (first) {
                    pointer(MotionEvent.ACTION_HOVER_EXIT, x, y, 0, 0, 0)
                    pointer(MotionEvent.ACTION_DOWN, x, y, b, 0, dt)
                }
                pointer(MotionEvent.ACTION_BUTTON_PRESS, x, y, b, changed, dt)
            }
            "up" -> {
                if (buttons == 0) return
                // Trust the button state reported by the browser (more reliable than tracking locally).
                buttons = newButtons and changed.inv()
                val b = buttons
                val dt = downTime
                pointer(MotionEvent.ACTION_BUTTON_RELEASE, x, y, b, changed, dt)
                if (b == 0) {
                    pointer(MotionEvent.ACTION_UP, x, y, 0, 0, dt)
                    pointer(MotionEvent.ACTION_HOVER_ENTER, x, y, 0, 0, 0)
                }
            }
        }
    }

    /**
     * One mouse event on the desktop display. Where injecting mouse events is unsafe, it goes straight to
     * our desktop activity instead, which still sees buttons, hover and the wheel.
     */
    private fun pointer(action: Int, x: Float, y: Float, buttons: Int, changed: Int, downTime: Long, v: Float = 0f, h: Float = 0f) {
        val preferHostDispatch = InputCompat.mouseInjectionUnsafe ||
            ((PhysicalMouseInput.isCaptured || PhysicalMouseInput.isCaptureLocked) && DesktopActivity.canPostPointer(displayId))
        if (preferHostDispatch) {
            DesktopActivity.postPointer(displayId, action, x, y, downTime, buttons, v, h, changed)
            return
        }
        if (action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_HOVER_MOVE) {
            val (schedule, gen) = synchronized(moveLock) {
                pendingMove = PendingMove(action, x, y, buttons, downTime)
                val g = moveGeneration
                if (moveScheduled) false to g else {
                    moveScheduled = true
                    true to g
                }
            }
            if (schedule) send { shell ->
                val move = synchronized(moveLock) {
                    if (moveGeneration != gen) return@synchronized null
                    moveScheduled = false
                    pendingMove.also { pendingMove = null }
                } ?: return@send
                shell.injectMouse(displayId, move.action, move.x, move.y, move.buttons, 0, move.downTime, 0f, 0f)
            }
            return
        }
        val flushedMove = synchronized(moveLock) {
            pendingMove.also { pendingMove = null }.also {
                moveScheduled = false
                moveGeneration++
            }
        }
        send { shell ->
            if (flushedMove != null) {
                shell.injectMouse(displayId, flushedMove.action, flushedMove.x, flushedMove.y, flushedMove.buttons, 0, flushedMove.downTime, 0f, 0f)
            }
            shell.injectMouse(displayId, action, x, y, buttons, changed, downTime, v, h)
        }
    }

    private fun wheel(msg: JSONObject) {
        val rawX = msg.optDouble("x")
        val rawY = msg.optDouble("y")
        val dy = msg.optDouble("dy")
        val dx = msg.optDouble("dx")
        if (!rawX.isFinite() || !rawY.isFinite() || !dx.isFinite() || !dy.isFinite()) return
        val x = (rawX * width).toFloat().coerceIn(0f, (width - 1).coerceAtLeast(0).toFloat())
        val y = (rawY * height).toFloat().coerceIn(0f, (height - 1).coerceAtLeast(0).toFloat())
        cursorX = x
        cursorY = y
        if (!drawCursor) DesktopController.cursor.value = null
        handleWheel(x, y, dx, dy)
    }

    private fun handleWheel(x: Float, y: Float, dx: Double, dy: Double) {
        // Browser: dy > 0 scrolls down (~100 px per detent). Android: VSCROLL > 0 scrolls up.
        val v = (-dy / 100.0).toFloat().coerceIn(-10f, 10f)
        val h = (dx / 100.0).toFloat().coerceIn(-10f, 10f)
        if (v == 0f && h == 0f) return
        if (DesktopActivity.canPostPointer(displayId)) {
            DesktopActivity.postPointer(displayId, MotionEvent.ACTION_SCROLL, x, y, 0L, 0, v, h)
            return
        }
        pointer(MotionEvent.ACTION_SCROLL, x, y, 0, 0, 0, v, h)
    }

    private var metaDown = false
    private var metaUsed = false

    /**
     * Desktop shortcuts handled directly before the system intercepts them: Android (especially 14+)
     * consumes Meta for phone shortcuts, so Meta would otherwise never reach the desktop.
     * Returns true if handled.
     */
    @Synchronized
    private fun shortcut(keyCode: Int, down: Boolean, mods: Int): Boolean {
        val isMeta = keyCode == KeyEvent.KEYCODE_META_LEFT || keyCode == KeyEvent.KEYCODE_META_RIGHT
        if (DesktopController.lockOpen.value) {
            if (isMeta && !down) metaDown = false
            if (down && (keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_SPACE || keyCode == KeyEvent.KEYCODE_ESCAPE)) {
                DesktopController.lockOpen.value = false
            }
            return true
        }
        if (isMeta) {
            if (down) {
                if (!metaDown) metaUsed = false
                metaDown = true
            } else {
                // Only toggle the drawer if Meta was actually pressed (browsers send keyup for all
                // modifiers on blur, which must not count as a standalone Meta tap).
                if (metaDown && !metaUsed) DesktopController.drawerOpen.value = !DesktopController.drawerOpen.value
                metaDown = false
            }
            return true
        }
        val top = DesktopController.topWindow()
        if (metaDown || mods and 8 != 0) {
            if (down) {
                metaUsed = true
                DesktopController.metaShortcut(keyCode, shift = mods and 1 != 0, ctrl = mods and 2 != 0)
            }
            return true
        }
        if ((mods and 2 != 0) && (mods and 4 != 0) &&
            (keyCode == KeyEvent.KEYCODE_A || keyCode in DesktopController.shortcutKeys)
        ) {
            if (down) {
                if (keyCode == KeyEvent.KEYCODE_A) DesktopController.drawerOpen.value = !DesktopController.drawerOpen.value
                else DesktopController.metaShortcut(keyCode, shift = mods and 1 != 0)
            }
            return true
        }
        if (mods and 4 != 0 && (keyCode == KeyEvent.KEYCODE_F4 || keyCode == KeyEvent.KEYCODE_TAB)) {
            if (down) {
                if (keyCode == KeyEvent.KEYCODE_F4) top?.let { DesktopController.close(it.id) } else DesktopController.cycle()
            }
            return true
        }
        if (keyCode == KeyEvent.KEYCODE_ESCAPE && DesktopController.hasOpenOverlay()) {
            if (down) DesktopController.closeOverlays()
            return true
        }
        if (keyCode == KeyEvent.KEYCODE_ESCAPE && down && DesktopController.handleEscForTaskbar()) {
            return true
        }
        return false
    }

    @Synchronized
    private fun key(msg: JSONObject) {
        val domCode = msg.optString("code")
        val down = msg.optString("a") == "down"
        val repeat = msg.optInt("r")
        val mods = msg.optInt("m")
        val canonical = dev.kryvanta.olyvexis.game.GameKeyNames.fromDomCode(domCode)
        val game = dev.kryvanta.olyvexis.game.GameModeController
        val gameIdle = !game.isActive() && !game.editing.value
        if (canonical != null && (!gameIdle || (mods == 0 && down))) {
            if (repeat > 0 && down && game.isActive()) return
            if (game.onCanonicalKey(canonical, down)) return
        } else if (game.isActive()) {
            return
        }
        val keyCode = KeyMap.fromDomCode(domCode) ?: return
        if (shortcut(keyCode, down, mods)) return
        var meta = 0
        if (mods and 1 != 0) meta = meta or KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON
        if (mods and 2 != 0) meta = meta or KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON
        if (mods and 4 != 0) meta = meta or KeyEvent.META_ALT_ON or KeyEvent.META_ALT_LEFT_ON
        if (mods and 8 != 0) meta = meta or KeyEvent.META_META_ON or KeyEvent.META_META_LEFT_ON
        val now = SystemClock.uptimeMillis()
        val dt = if (down) keyDownTimes.getOrPut(keyCode) { now } else keyDownTimes.remove(keyCode) ?: now
        val action = if (down) KeyEvent.ACTION_DOWN else KeyEvent.ACTION_UP
        sendKeys { it.injectKey(displayId, action, keyCode, meta, dt, repeat) }
    }

    private fun send(block: (dev.kryvanta.olyvexis.shizuku.IShellService) -> Unit) {
        queue.trySend { ShizukuManager.withShell(block) }
    }

    /** Keys and text move display focus on Android 13, so they must not overlap a pointer capture request. */
    private fun sendKeys(block: (dev.kryvanta.olyvexis.shizuku.IShellService) -> Unit) {
        queue.trySend { DesktopController.withFocusTransition { ShizukuManager.withShell(block) } }
    }

    // phone trackpad
    /** Relative cursor (trackpad): current position on desktop in pixels. */
    @Volatile private var cursorX = width / 2f
    @Volatile private var cursorY = height / 2f
    @Volatile private var trackpadButtons = 0

    /** Show virtual desktop cursor when browser client doesn't move its own (trackpad/wired always render on phone input). */
    var drawCursor = false

    private fun mouseAt(action: String, newButtons: Int, changedButton: Int) {
        handleMouse(action, cursorX, cursorY, newButtons, changedButton)
        DesktopController.cursor.value = cursorX to cursorY
    }

    fun moveBy(dx: Float, dy: Float) {
        cursorX = (cursorX + dx).coerceIn(0f, width - 1f)
        cursorY = (cursorY + dy).coerceIn(0f, height - 1f)
        mouseAt("move", trackpadButtons, 0)
    }

    fun moveTo(x: Float, y: Float) {
        cursorX = x.coerceIn(0f, width - 1f)
        cursorY = y.coerceIn(0f, height - 1f)
        mouseAt("move", trackpadButtons, 0)
    }

    @Suppress("DEPRECATION")
    fun injectPhysicalKey(event: android.view.KeyEvent) {
        if (event.action == KeyEvent.ACTION_MULTIPLE) {
            val chars = event.characters
            if (!chars.isNullOrEmpty()) injectText(chars)
            return
        }
        val action = event.action
        if (action != KeyEvent.ACTION_DOWN && action != KeyEvent.ACTION_UP) return
        val keyCode = event.keyCode
        val meta = KeyEvent.normalizeMetaState(event.metaState)
        if (action == KeyEvent.ACTION_UP && textInjectedPhysicalKeys.remove(keyCode)) return
        if (action == KeyEvent.ACTION_DOWN && !event.isCtrlPressed && !event.isAltPressed && !event.isMetaPressed) {
            val unicode = event.unicodeChar
            if (unicode != 0 && (unicode and KeyCharacterMap.COMBINING_ACCENT) == 0 && !Character.isISOControl(unicode)) {
                val virtualUnicode = virtualKeyboardMap.get(keyCode, meta)
                if (unicode != virtualUnicode) {
                    textInjectedPhysicalKeys.add(keyCode)
                    injectText(String(Character.toChars(unicode)))
                    return
                }
            }
        }
        // Build a clean virtual-keyboard KeyEvent with fresh timestamps and flags=0 so InputDispatcher
        // on Android 14+ does not confuse it with the physical Bluetooth device's state on display 0.
        val now = SystemClock.uptimeMillis()
        val dt = if (action == KeyEvent.ACTION_DOWN) {
            if (event.repeatCount == 0) now.also { keyDownTimes[keyCode] = it }
            else keyDownTimes.getOrPut(keyCode) { now }
        } else {
            keyDownTimes.remove(keyCode) ?: now
        }
        val copy = KeyEvent(
            dt,
            now,
            action,
            keyCode,
            event.repeatCount,
            meta,
            KeyCharacterMap.VIRTUAL_KEYBOARD,
            0,
            0,
            InputDevice.SOURCE_KEYBOARD,
        )
        if (DesktopActivity.canPostPointer(displayId)) {
            DesktopActivity.postKey(displayId, copy)
            return
        }
        sendKeys { it.injectKeyEvent(displayId, copy) }
    }

    fun injectKey(keyCode: Int, pressed: Boolean, metaState: Int = 0) {
        val now = SystemClock.uptimeMillis()
        val dt = if (pressed) keyDownTimes.getOrPut(keyCode) { now } else keyDownTimes.remove(keyCode) ?: now
        val action = if (pressed) KeyEvent.ACTION_DOWN else KeyEvent.ACTION_UP
        if (DesktopActivity.canPostPointer(displayId)) {
            val event = KeyEvent(
                dt, now, action, keyCode, 0, metaState,
                KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD,
            )
            DesktopActivity.postKey(displayId, event)
            return
        }
        sendKeys { it.injectKey(displayId, action, keyCode, metaState, dt, 0) }
    }

    fun injectText(text: String) {
        if (text.isEmpty()) return
        if (DesktopActivity.canPostPointer(displayId)) {
            val top = DesktopController.topWindow()
            if (top != null && !DesktopController.hasOpenOverlay() && DesktopController.textFocusOwner == null) {
                DesktopController.forwardText(top.id, text)
                return
            }
        }
        sendKeys { it.injectText(displayId, text) }
    }

    /** [button]: MotionEvent.BUTTON_PRIMARY / SECONDARY / TERTIARY. */
    fun press(button: Int, pressed: Boolean) {
        trackpadButtons = if (pressed) trackpadButtons or button else trackpadButtons and button.inv()
        mouseAt(if (pressed) "down" else "up", trackpadButtons, button)
    }

    fun scrollBy(dx: Float, dy: Float) {
        DesktopController.cursor.value = cursorX to cursorY
        handleWheel(cursorX, cursorY, dx.toDouble(), dy.toDouble())
    }

    fun endScroll() {
        if (DesktopActivity.canPostPointer(displayId)) {
            DesktopActivity.postScrollEnd()
        } else {
            send { DesktopActivity.postScrollEnd() }
        }
    }

    /** Pinch zoom at the cursor: a two-finger touch on the window under it. */
    fun pinch(phase: PinchPhase, scale: Float) {
        DesktopController.pinch(cursorX, cursorY, phase, scale)
    }

    fun close() {
        synchronized(moveLock) {
            pendingMove = null
            moveScheduled = false
            moveGeneration++
        }
        DesktopController.cursor.value = null
        queue.close()
        scope.cancel()
    }

    private companion object {
        const val TAG = "Olyvexis/Input"
        const val BUTTON_PRIMARY = MotionEvent.BUTTON_PRIMARY
        const val BUTTON_SECONDARY = MotionEvent.BUTTON_SECONDARY
        const val BUTTON_TERTIARY = MotionEvent.BUTTON_TERTIARY
    }
}

/** Browser KeyboardEvent.code -> Android KeyEvent.KEYCODE_* (physical layout, layout-independent). */
object KeyMap {
    private val map: Map<String, Int> = buildMap {
        for (c in 'A'..'Z') put("Key$c", KeyEvent.KEYCODE_A + (c - 'A'))
        for (d in 0..9) put("Digit$d", KeyEvent.KEYCODE_0 + d)
        for (d in 0..9) put("Numpad$d", KeyEvent.KEYCODE_NUMPAD_0 + d)
        for (f in 1..12) put("F$f", KeyEvent.KEYCODE_F1 + f - 1)
        put("Enter", KeyEvent.KEYCODE_ENTER); put("NumpadEnter", KeyEvent.KEYCODE_NUMPAD_ENTER)
        put("Backspace", KeyEvent.KEYCODE_DEL); put("Delete", KeyEvent.KEYCODE_FORWARD_DEL)
        put("Tab", KeyEvent.KEYCODE_TAB); put("Space", KeyEvent.KEYCODE_SPACE); put("Escape", KeyEvent.KEYCODE_ESCAPE)
        put("ArrowUp", KeyEvent.KEYCODE_DPAD_UP); put("ArrowDown", KeyEvent.KEYCODE_DPAD_DOWN)
        put("ArrowLeft", KeyEvent.KEYCODE_DPAD_LEFT); put("ArrowRight", KeyEvent.KEYCODE_DPAD_RIGHT)
        put("Home", KeyEvent.KEYCODE_MOVE_HOME); put("End", KeyEvent.KEYCODE_MOVE_END)
        put("PageUp", KeyEvent.KEYCODE_PAGE_UP); put("PageDown", KeyEvent.KEYCODE_PAGE_DOWN); put("Insert", KeyEvent.KEYCODE_INSERT)
        put("ShiftLeft", KeyEvent.KEYCODE_SHIFT_LEFT); put("ShiftRight", KeyEvent.KEYCODE_SHIFT_RIGHT)
        put("ControlLeft", KeyEvent.KEYCODE_CTRL_LEFT); put("ControlRight", KeyEvent.KEYCODE_CTRL_RIGHT)
        put("AltLeft", KeyEvent.KEYCODE_ALT_LEFT); put("AltRight", KeyEvent.KEYCODE_ALT_RIGHT)
        put("MetaLeft", KeyEvent.KEYCODE_META_LEFT); put("MetaRight", KeyEvent.KEYCODE_META_RIGHT)
        put("CapsLock", KeyEvent.KEYCODE_CAPS_LOCK)
        put("Minus", KeyEvent.KEYCODE_MINUS); put("Equal", KeyEvent.KEYCODE_EQUALS)
        put("BracketLeft", KeyEvent.KEYCODE_LEFT_BRACKET); put("BracketRight", KeyEvent.KEYCODE_RIGHT_BRACKET)
        put("Backslash", KeyEvent.KEYCODE_BACKSLASH); put("Semicolon", KeyEvent.KEYCODE_SEMICOLON)
        put("Quote", KeyEvent.KEYCODE_APOSTROPHE); put("Slash", KeyEvent.KEYCODE_SLASH)
        put("Comma", KeyEvent.KEYCODE_COMMA); put("Period", KeyEvent.KEYCODE_PERIOD); put("Backquote", KeyEvent.KEYCODE_GRAVE)
        put("NumpadAdd", KeyEvent.KEYCODE_NUMPAD_ADD); put("NumpadSubtract", KeyEvent.KEYCODE_NUMPAD_SUBTRACT)
        put("NumpadMultiply", KeyEvent.KEYCODE_NUMPAD_MULTIPLY); put("NumpadDivide", KeyEvent.KEYCODE_NUMPAD_DIVIDE)
        put("NumpadDecimal", KeyEvent.KEYCODE_NUMPAD_DOT)
    }

    fun fromDomCode(code: String): Int? = map[code]
}
