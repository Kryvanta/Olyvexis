package dev.kryvanta.olyvexis.game

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import dev.kryvanta.olyvexis.R
import dev.kryvanta.olyvexis.desktop.AppWindow
import dev.kryvanta.olyvexis.desktop.DesktopController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Coordinates Olyvexis Game Mode: multi-touch keymap translation, per-game profile persistence,
 * physical/browser pointer-lock camera control, physical gamepad support, and live key overlay state.
 */
object GameModeController {
    private const val PREFS_NAME = "olyvexis_game_mode"
    private const val STICK_DEADZONE = 0.16f
    private const val TRIGGER_THRESHOLD = 0.35f
    private const val RIGHT_STICK_COUNTS_PER_SEC = 520f

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Any()
    private val touchState = GameTouchState()
    private val engine = GameKeymapEngine(BuiltinGameProfiles.freeFire)
    private val injector = MultiTouchInjector { displayId, event ->
        DesktopController.enqueueGameTouch(displayId, event)
    }

    private var prefs: SharedPreferences? = null
    private var appContext: Context? = null
    private var tickJob: Job? = null

    private val _enabled = MutableStateFlow(false)
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    private val _targetWindowId = MutableStateFlow<Int?>(null)
    val targetWindowId: StateFlow<Int?> = _targetWindowId.asStateFlow()

    private val _editing = MutableStateFlow(false)
    val editing: StateFlow<Boolean> = _editing.asStateFlow()

    private val _showOverlay = MutableStateFlow(true)
    val showOverlay: StateFlow<Boolean> = _showOverlay.asStateFlow()

    private val _sensitivity = MutableStateFlow(1.0f)
    val sensitivity: StateFlow<Float> = _sensitivity.asStateFlow()

    private val _activeProfile = MutableStateFlow(BuiltinGameProfiles.freeFire)
    val activeProfile: StateFlow<GameProfile> = _activeProfile.asStateFlow()

    private val _markers = MutableStateFlow(engine.markers())
    val markers: StateFlow<List<GameMarker>> = _markers.asStateFlow()

    private val _gamepadName = MutableStateFlow<String?>(null)
    val gamepadName: StateFlow<String?> = _gamepadName.asStateFlow()

    /** Index of the control currently awaiting a newly pressed key in the Keymap Editor. */
    private val _capturingControlIndex = MutableStateFlow<Int?>(null)
    val capturingControlIndex: StateFlow<Int?> = _capturingControlIndex.asStateFlow()

    // Live analog stick & trigger state for physical gamepads
    @Volatile private var rightStickX = 0f
    @Volatile private var rightStickY = 0f
    @Volatile private var l2Down = false
    @Volatile private var r2Down = false
    @Volatile private var dpadLeft = false
    @Volatile private var dpadRight = false
    @Volatile private var dpadUp = false
    @Volatile private var dpadDown = false

    fun init(context: Context) {
        if (prefs != null) return
        val app = context.applicationContext
        appContext = app
        val p = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs = p
        _showOverlay.value = p.getBoolean("show_overlay", true)
        val sens = p.getFloat("sensitivity", 1.0f).coerceIn(0.2f, 4.0f)
        _sensitivity.value = sens
        synchronized(lock) {
            engine.setCameraTuning(sens)
        }
    }

    fun isActiveFor(windowId: Int): Boolean =
        _enabled.value && _targetWindowId.value == windowId

    fun isActive(): Boolean = _enabled.value && _targetWindowId.value != null

    private fun targetWindow(): AppWindow? {
        val id = _targetWindowId.value ?: return null
        return DesktopController.windows.value.firstOrNull { it.id == id && !it.minimized && it.displayId != null }
    }

    /** Enters Game Mode for [windowId] (defaults to the focused window). */
    fun enter(windowId: Int? = DesktopController.topWindow()?.id, maximize: Boolean = true) {
        val win = if (windowId != null) {
            DesktopController.windows.value.firstOrNull { it.id == windowId && it.displayId != null }
        } else {
            DesktopController.topWindow()?.takeIf { it.displayId != null }
        } ?: return

        DesktopController.closeOverlays()
        DesktopController.focus(win.id)
        if (maximize && win.restoreBounds == null) {
            DesktopController.toggleMaximize(win.id)
        }

        val profile = loadProfileForPackage(win.app.component.packageName)
        val updated = DesktopController.windows.value.firstOrNull { it.id == win.id } ?: win
        synchronized(lock) {
            engine.setProfile(profile, touchState)
            engine.setCameraTuning(_sensitivity.value)
            engine.setAspect(updated.bufferWidth.toFloat() / updated.bufferHeight.coerceAtLeast(1).toFloat())
            _activeProfile.value = profile
            _markers.value = engine.markers()
        }

        _editing.value = false
        _capturingControlIndex.value = null
        _targetWindowId.value = win.id
        _enabled.value = true
        DesktopController.resyncMaximizedWindowHeights()
        DesktopController.cursor.value = null
        dev.kryvanta.olyvexis.input.PhysicalMouseInput.requestCapture()
        DesktopController.nudgeResize(win.id)
        startTickLoop()
        appContext?.let {
            DesktopController.showToast(it.getString(R.string.desk_game_mode_entered, profile.name))
        }
    }

    fun exit(silent: Boolean = false) {
        if (!_enabled.value && !_editing.value) return
        _enabled.value = false
        _editing.value = false
        _capturingControlIndex.value = null
        tickJob?.cancel()
        tickJob = null
        rightStickX = 0f
        rightStickY = 0f
        l2Down = false
        r2Down = false
        synchronized(lock) {
            engine.releaseAll(touchState)
            touchState.consumeFrame()
            injector.cancelAll()
            _markers.value = engine.markers()
        }
        DesktopController.resyncMaximizedWindowHeights()
        DesktopController.cursor.value =
            (DesktopController.desktopWidth / 2f) to (DesktopController.desktopHeight / 2f)
        if (!silent && DesktopController.autoHideTaskbar.value && DesktopController.hasOpenVisibleWindow()) {
            DesktopController.taskbarRevealed.value = true
        }
        if (!silent) {
            appContext?.let { DesktopController.showToast(it.getString(R.string.desk_game_mode_exited)) }
        }
    }

    fun toggle(windowId: Int? = DesktopController.topWindow()?.id) {
        if (_enabled.value && (windowId == null || _targetWindowId.value == windowId)) {
            exit()
        } else {
            enter(windowId)
        }
    }

    fun openEditor(windowId: Int? = _targetWindowId.value ?: DesktopController.topWindow()?.id) {
        val win = if (windowId != null) {
            DesktopController.windows.value.firstOrNull { it.id == windowId && it.displayId != null }
        } else {
            DesktopController.topWindow()?.takeIf { it.displayId != null }
        } ?: return

        if (_enabled.value) exit(silent = true)
        val profile = loadProfileForPackage(win.app.component.packageName)
        synchronized(lock) {
            engine.setProfile(profile, touchState)
            engine.setAspect(win.bufferWidth.toFloat() / win.bufferHeight.coerceAtLeast(1).toFloat())
            _activeProfile.value = profile
            _markers.value = engine.markers()
        }
        _targetWindowId.value = win.id
        _capturingControlIndex.value = null
        _editing.value = true
        DesktopController.cursor.value =
            (DesktopController.desktopWidth / 2f) to (DesktopController.desktopHeight / 2f)
    }

    fun closeEditor(resumeGameMode: Boolean = false) {
        val id = _targetWindowId.value
        _editing.value = false
        _capturingControlIndex.value = null
        if (resumeGameMode && id != null) {
            enter(id, maximize = false)
        }
    }

    fun setShowOverlay(show: Boolean) {
        _showOverlay.value = show
        prefs?.edit()?.putBoolean("show_overlay", show)?.apply()
    }

    fun setSensitivity(value: Float) {
        val clamped = value.coerceIn(0.2f, 4.0f)
        _sensitivity.value = clamped
        prefs?.edit()?.putFloat("sensitivity", clamped)?.apply()
        synchronized(lock) {
            engine.setCameraTuning(clamped)
        }
    }

    fun selectBuiltinProfile(profile: GameProfile) {
        val pkg = targetWindow()?.app?.component?.packageName
        val updated = profile.copy(game = pkg ?: profile.game)
        applyAndSaveProfile(updated, pkg)
    }

    fun importProfileJson(raw: String): Boolean {
        val parsed = GameProfile.fromJson(raw) ?: return false
        val pkg = targetWindow()?.app?.component?.packageName
        applyAndSaveProfile(parsed, pkg)
        return true
    }

    fun exportActiveProfileJson(): String = _activeProfile.value.toJson()

    fun resetProfileToDefault() {
        val pkg = targetWindow()?.app?.component?.packageName
        if (pkg != null) {
            prefs?.edit()?.remove("profile_$pkg")?.apply()
        }
        val def = BuiltinGameProfiles.defaultForPackage(pkg)
        synchronized(lock) {
            engine.setProfile(def, touchState)
            _activeProfile.value = def
            _markers.value = engine.markers()
        }
    }

    fun moveControl(index: Int, normX: Float, normY: Float) {
        moveControlLive(index, normX, normY)
        commitProfileEdits()
    }

    /** Fast in-memory position update during drag (call [commitProfileEdits] on drag end). */
    fun moveControlLive(index: Int, normX: Float, normY: Float) {
        val x = normX.coerceIn(0.02f, 0.98f)
        val y = normY.coerceIn(0.02f, 0.98f)
        val cur = _activeProfile.value
        if (index !in cur.controls.indices) return
        val nextControls = cur.controls.toMutableList()
        nextControls[index] = when (val c = nextControls[index]) {
            is GameControl.Joystick -> c.copy(centerX = x, centerY = y)
            is GameControl.Camera -> c.copy(
                anchorX = x,
                anchorY = y,
                u0 = minOf(c.u0, x),
                v0 = minOf(c.v0, y),
                u1 = maxOf(c.u1, x),
                v1 = maxOf(c.v1, y),
            )
            is GameControl.Hold -> c.copy(x = x, y = y)
            is GameControl.Tap -> c.copy(x = x, y = y)
            is GameControl.Toggle -> c.copy(x = x, y = y)
            is GameControl.Macro -> {
                val steps = c.steps.toMutableList()
                if (steps.isNotEmpty()) steps[0] = steps[0].copy(x = x, y = y)
                c.copy(steps = steps)
            }
        }
        val nextProfile = cur.copy(referenceAspect = null, controls = nextControls)
        synchronized(lock) {
            engine.setProfile(nextProfile, touchState)
            _activeProfile.value = nextProfile
            _markers.value = engine.markers()
        }
    }

    fun commitProfileEdits() {
        val pkg = targetWindow()?.app?.component?.packageName ?: return
        prefs?.edit()?.putString("profile_$pkg", _activeProfile.value.toJson())?.apply()
    }

    fun toggleControlHoldMode(index: Int) {
        val cur = _activeProfile.value
        if (index !in cur.controls.indices) return
        val nextControls = cur.controls.toMutableList()
        nextControls[index] = when (val c = nextControls[index]) {
            is GameControl.Tap -> GameControl.Hold(c.key, c.x, c.y)
            is GameControl.Hold -> GameControl.Tap(c.key, c.x, c.y)
            else -> return
        }
        val pkg = targetWindow()?.app?.component?.packageName
        applyAndSaveProfile(cur.copy(controls = nextControls), pkg)
    }

    fun addButton(key: String, hold: Boolean = false) {
        val cur = _activeProfile.value
        val nextControl = if (hold) GameControl.Hold(key, 0.5f, 0.5f) else GameControl.Tap(key, 0.5f, 0.5f)
        val nextProfile = cur.copy(controls = cur.controls + nextControl)
        val pkg = targetWindow()?.app?.component?.packageName
        applyAndSaveProfile(nextProfile, pkg)
    }

    fun deleteControl(index: Int) {
        val cur = _activeProfile.value
        if (index !in cur.controls.indices) return
        val nextControls = cur.controls.toMutableList().apply { removeAt(index) }
        if (nextControls.isEmpty()) return
        val pkg = targetWindow()?.app?.component?.packageName
        applyAndSaveProfile(cur.copy(controls = nextControls), pkg)
    }

    fun beginKeyCapture(index: Int) {
        _capturingControlIndex.value = index
    }

    fun cancelKeyCapture() {
        _capturingControlIndex.value = null
    }

    private fun assignCapturedKey(name: String): Boolean {
        val idx = _capturingControlIndex.value ?: return false
        _capturingControlIndex.value = null
        val cur = _activeProfile.value
        if (idx !in cur.controls.indices || name == cur.toggleKey || name == "Escape") return true
        val nextControls = cur.controls.toMutableList()
        nextControls[idx] = when (val c = nextControls[idx]) {
            is GameControl.Hold -> c.copy(key = name)
            is GameControl.Tap -> c.copy(key = name)
            is GameControl.Toggle -> c.copy(key = name)
            is GameControl.Macro -> c.copy(key = name)
            else -> c
        }
        val pkg = targetWindow()?.app?.component?.packageName
        applyAndSaveProfile(cur.copy(controls = nextControls), pkg)
        return true
    }

    private fun applyAndSaveProfile(profile: GameProfile, pkg: String?) {
        synchronized(lock) {
            engine.setProfile(profile, touchState)
            _activeProfile.value = profile
            _markers.value = engine.markers()
        }
        if (!pkg.isNullOrBlank()) {
            prefs?.edit()?.putString("profile_$pkg", profile.toJson())?.apply()
        }
    }

    private fun loadProfileForPackage(pkg: String): GameProfile {
        val saved = prefs?.getString("profile_$pkg", null)
        if (!saved.isNullOrBlank()) {
            GameProfile.fromJson(saved)?.let { return it }
        }
        return BuiltinGameProfiles.defaultForPackage(pkg)
    }

    fun onWindowClosed(windowId: Int) {
        if (_targetWindowId.value == windowId) {
            exit(silent = true)
            _targetWindowId.value = null
        }
    }

    fun onWindowResized(windowId: Int, bufW: Int, bufH: Int) {
        if (_targetWindowId.value != windowId || bufW <= 0 || bufH <= 0) return
        synchronized(lock) {
            engine.setAspect(bufW.toFloat() / bufH.toFloat())
            _markers.value = engine.markers()
        }
    }

    // --- Input hooks (keyboard, mouse, browser, gamepad) ---

    private fun canQuickEnterForTopWindow(): Boolean {
        if (DesktopController.hasOpenOverlay() || DesktopController.textFocusOwner != null) return false
        val top = DesktopController.topWindow() ?: return false
        return _targetWindowId.value == top.id || DesktopController.isGamePackage(top.app.component.packageName)
    }

    /** Handles a key by canonical Mirrovex name (e.g. `"W"`, `"Space"`, `"Backquote"`, `"GamepadSouth"`). */
    fun onCanonicalKey(name: String, pressed: Boolean): Boolean {
        if (_editing.value) {
            if (_capturingControlIndex.value != null) {
                if (pressed) {
                    if (name == "Escape") cancelKeyCapture() else assignCapturedKey(name)
                }
                return true
            }
            if (pressed && (name == "Escape" || name == "F2")) {
                closeEditor(resumeGameMode = false)
                return true
            }
            return false
        }
        if (name == "F2" && pressed) {
            if (_enabled.value || canQuickEnterForTopWindow()) {
                openEditor(_targetWindowId.value ?: DesktopController.topWindow()?.id)
                return true
            }
        }
        val toggle = _activeProfile.value.toggleKey
        if (name == toggle && pressed) {
            if (_enabled.value) {
                exit()
                return true
            }
            if (canQuickEnterForTopWindow()) {
                enter()
                return true
            }
        }
        if (!_enabled.value) return false
        if (name == "Escape" && pressed) {
            exit()
            return true
        }
        if (name == "F1" && pressed) {
            setShowOverlay(!_showOverlay.value)
            return true
        }
        val now = SystemClock.uptimeMillis()
        synchronized(lock) {
            engine.onKey(name, pressed, now, touchState)
            engine.tick(now, touchState)
            flushLocked()
        }
        return true
    }

    /** Handles a physical Android [KeyEvent] from keyboard or gamepad. */
    fun onAndroidKeyEvent(event: KeyEvent): Boolean {
        val isGamepad = isGamepadEvent(event)
        if (isGamepad) {
            event.device?.name?.let { _gamepadName.value = it }
            if (event.keyCode == KeyEvent.KEYCODE_BUTTON_MODE && event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                toggle()
                return true
            }
        } else if (!_enabled.value && !_editing.value) {
            // Never intercept modified shortcuts (e.g. Alt+` window switcher, Shift+` = ~)
            // or non-game typing when Game Mode is idle.
            if (dev.kryvanta.olyvexis.input.ActiveInput.current == null ||
                DesktopController.textFocusOwner != null ||
                event.isAltPressed || event.isCtrlPressed || event.isMetaPressed || event.isShiftPressed ||
                event.action != KeyEvent.ACTION_DOWN
            ) {
                return false
            }
        }
        if (event.repeatCount > 0 && event.action == KeyEvent.ACTION_DOWN) {
            return _enabled.value || (_editing.value && _capturingControlIndex.value != null)
        }
        val name = GameKeyNames.fromAndroidKeyCode(event.keyCode) ?: return _enabled.value
        val pressed = event.action == KeyEvent.ACTION_DOWN
        if (event.isAltPressed && (event.keyCode == KeyEvent.KEYCODE_F4 || event.keyCode == KeyEvent.KEYCODE_TAB)) {
            return false
        }
        return onCanonicalKey(name, pressed)
    }

    /** Handles a relative mouse delta (physical captured mouse or browser Pointer Lock). */
    fun onMouseDelta(dx: Float, dy: Float): Boolean {
        if (!_enabled.value) return false
        val now = SystemClock.uptimeMillis()
        synchronized(lock) {
            engine.onMouseDelta(dx, dy, now, touchState)
            engine.tick(now, touchState)
            flushLocked()
        }
        return true
    }

    /** Handles a mouse button press/release while Game Mode is active. */
    fun onMouseButton(buttonName: String, pressed: Boolean): Boolean {
        if (_editing.value && _capturingControlIndex.value != null) {
            if (pressed) return assignCapturedKey(buttonName)
            return true
        }
        if (!_enabled.value) return false
        return onCanonicalKey(buttonName, pressed)
    }

    /** Handles physical gamepad joystick & analog trigger [MotionEvent]s. */
    fun onGamepadMotionEvent(event: MotionEvent): Boolean {
        if ((event.source and InputDevice.SOURCE_JOYSTICK) != InputDevice.SOURCE_JOYSTICK &&
            (event.source and InputDevice.SOURCE_GAMEPAD) != InputDevice.SOURCE_GAMEPAD
        ) {
            return false
        }
        event.device?.name?.let { _gamepadName.value = it }
        if (!_enabled.value && !(_editing.value && _capturingControlIndex.value != null)) {
            return false
        }

        val lx = event.getAxisValue(MotionEvent.AXIS_X)
        val ly = event.getAxisValue(MotionEvent.AXIS_Y)
        val (dlx, dly) = applyRadialDeadzone(lx, ly)

        val rx = event.getAxisValue(MotionEvent.AXIS_Z)
        val ry = event.getAxisValue(MotionEvent.AXIS_RZ)
        val (drx, dry) = applyRadialDeadzone(rx, ry)
        rightStickX = drx
        rightStickY = dry

        val l2Val = maxOf(event.getAxisValue(MotionEvent.AXIS_LTRIGGER), event.getAxisValue(MotionEvent.AXIS_BRAKE))
        val r2Val = maxOf(event.getAxisValue(MotionEvent.AXIS_RTRIGGER), event.getAxisValue(MotionEvent.AXIS_GAS))
        val nextL2 = l2Val >= TRIGGER_THRESHOLD
        val nextR2 = r2Val >= TRIGGER_THRESHOLD
        if (nextL2 != l2Down) {
            l2Down = nextL2
            onCanonicalKey("GamepadL2", nextL2)
        }
        if (nextR2 != r2Down) {
            r2Down = nextR2
            onCanonicalKey("GamepadR2", nextR2)
        }

        val hatX = event.getAxisValue(MotionEvent.AXIS_HAT_X)
        val hatY = event.getAxisValue(MotionEvent.AXIS_HAT_Y)
        syncHat("GamepadDPadLeft", hatX < -0.5f, dpadLeft) { dpadLeft = it }
        syncHat("GamepadDPadRight", hatX > 0.5f, dpadRight) { dpadRight = it }
        syncHat("GamepadDPadUp", hatY < -0.5f, dpadUp) { dpadUp = it }
        syncHat("GamepadDPadDown", hatY > 0.5f, dpadDown) { dpadDown = it }

        if (_enabled.value) {
            val now = SystemClock.uptimeMillis()
            synchronized(lock) {
                engine.setAnalogJoystick(dlx, dly, now, touchState)
                engine.tick(now, touchState)
                flushLocked()
            }
        }
        return true
    }

    private fun syncHat(name: String, down: Boolean, prev: Boolean, set: (Boolean) -> Unit) {
        if (down != prev) {
            set(down)
            onCanonicalKey(name, down)
        }
    }

    private fun isGamepadEvent(event: KeyEvent): Boolean {
        val src = event.source
        return (src and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
            (src and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK ||
            KeyEvent.isGamepadButton(event.keyCode)
    }

    internal fun applyRadialDeadzone(x: Float, y: Float, deadzone: Float = STICK_DEADZONE): Pair<Float, Float> {
        val mag = hypot(x.toDouble(), y.toDouble()).toFloat()
        if (!mag.isFinite() || mag <= deadzone) return 0f to 0f
        val scaled = ((mag - deadzone) / (1f - deadzone)).coerceAtMost(1f)
        return (x / mag * scaled) to (y / mag * scaled)
    }

    private fun startTickLoop() {
        tickJob?.cancel()
        tickJob = scope.launch {
            var lastMs = SystemClock.uptimeMillis()
            while (_enabled.value) {
                delay(8L)
                val now = SystemClock.uptimeMillis()
                val dt = ((now - lastMs).coerceIn(1L, 50L)) / 1000f
                lastMs = now
                val win = targetWindow()
                if (win == null) {
                    exit(silent = true)
                    break
                }
                val rx = rightStickX
                val ry = rightStickY
                synchronized(lock) {
                    if (abs(rx) > 1e-3f || abs(ry) > 1e-3f) {
                        val crx = rx * (abs(rx) * 0.65f + 0.35f) * RIGHT_STICK_COUNTS_PER_SEC * dt
                        val cry = ry * (abs(ry) * 0.65f + 0.35f) * RIGHT_STICK_COUNTS_PER_SEC * dt
                        engine.onMouseDelta(crx, cry, now, touchState)
                    }
                    engine.tick(now, touchState)
                    flushLocked()
                }
            }
        }
    }

    private fun flushLocked() {
        val win = targetWindow() ?: return
        val displayId = win.displayId ?: return
        if (touchState.dirty) {
            val contacts = touchState.consumeFrame()
            injector.applyFrame(displayId, win.bufferWidth, win.bufferHeight, contacts)
        }
        _markers.value = engine.markers()
    }
}
