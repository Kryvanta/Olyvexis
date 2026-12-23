package dev.kryvanta.olyvexis.game

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min

/**
 * Mirrovex-compatible game keymap profile and multi-touch state machine.
 *
 * Uses the exact same JSON schema as Kryvanta Mirrovex (`mv-keymap`), including
 * `reference_aspect` edge/center anchor scaling and `Gamepad*` key bindings, so profiles
 * can be shared directly between Mirrovex and Olyvexis.
 *
 * Pure Kotlin (no Android framework dependencies) so it can be unit-tested on JVM.
 */
data class GameProfile(
    val name: String,
    val game: String? = null,
    val referenceAspect: Float? = null,
    val toggleKey: String = "Backquote",
    val controls: List<GameControl>,
) {
    fun toJson(): String {
        val root = JSONObject()
        root.put("name", name)
        if (!game.isNullOrBlank()) root.put("game", game)
        if (referenceAspect != null) root.put("reference_aspect", referenceAspect.toDouble())
        root.put("toggle_key", toggleKey)
        val arr = JSONArray()
        for (c in controls) {
            val obj = JSONObject()
            when (c) {
                is GameControl.Joystick -> {
                    obj.put("type", "joystick")
                    obj.put("up", c.up)
                    obj.put("left", c.left)
                    obj.put("down", c.down)
                    obj.put("right", c.right)
                    obj.put("center", JSONArray().put(c.centerX.toDouble()).put(c.centerY.toDouble()))
                    obj.put("radius", c.radius.toDouble())
                    if (!c.walkKey.isNullOrBlank()) obj.put("walk_key", c.walkKey)
                    if (abs(c.walkScale - 0.5f) > 1e-4f) obj.put("walk_scale", c.walkScale.toDouble())
                }
                is GameControl.Camera -> {
                    obj.put("type", "camera")
                    obj.put("anchor", JSONArray().put(c.anchorX.toDouble()).put(c.anchorY.toDouble()))
                    obj.put(
                        "region",
                        JSONArray()
                            .put(c.u0.toDouble()).put(c.v0.toDouble())
                            .put(c.u1.toDouble()).put(c.v1.toDouble()),
                    )
                    obj.put("sensitivity", JSONArray().put(c.sensX.toDouble()).put(c.sensY.toDouble()))
                    if (!c.adsKey.isNullOrBlank()) obj.put("ads_key", c.adsKey)
                    if (abs(c.adsScale - 0.65f) > 1e-4f) obj.put("ads_scale", c.adsScale.toDouble())
                }
                is GameControl.Hold -> {
                    obj.put("type", "hold")
                    obj.put("key", c.key)
                    obj.put("pos", JSONArray().put(c.x.toDouble()).put(c.y.toDouble()))
                }
                is GameControl.Tap -> {
                    obj.put("type", "tap")
                    obj.put("key", c.key)
                    obj.put("pos", JSONArray().put(c.x.toDouble()).put(c.y.toDouble()))
                }
                is GameControl.Toggle -> {
                    obj.put("type", "toggle")
                    obj.put("key", c.key)
                    obj.put("pos", JSONArray().put(c.x.toDouble()).put(c.y.toDouble()))
                }
                is GameControl.Macro -> {
                    obj.put("type", "macro")
                    obj.put("key", c.key)
                    val stepsArr = JSONArray()
                    for (s in c.steps) {
                        stepsArr.put(
                            JSONObject()
                                .put("pos", JSONArray().put(s.x.toDouble()).put(s.y.toDouble()))
                                .put("delay_ms", s.delayMs),
                        )
                    }
                    obj.put("steps", stepsArr)
                }
            }
            arr.put(obj)
        }
        root.put("controls", arr)
        return root.toString(2)
    }

    companion object {
        fun fromJson(raw: String): GameProfile? {
            val root = runCatching { JSONObject(raw) }.getOrNull() ?: return null
            val name = root.optString("name").trim().ifEmpty { return null }
            val game = root.optString("game").takeIf { it.isNotBlank() }
            val refAspect = if (root.has("reference_aspect") && !root.isNull("reference_aspect")) {
                val v = root.optDouble("reference_aspect", Double.NaN).toFloat()
                if (v.isFinite() && v in 0.3f..4.0f) v else null
            } else {
                null
            }
            val toggleKey = root.optString("toggle_key").trim().ifEmpty { "Backquote" }
            val controlsArr = root.optJSONArray("controls") ?: return null
            val controls = buildList {
                for (i in 0 until controlsArr.length()) {
                    val c = controlsArr.optJSONObject(i) ?: continue
                    val parsed = parseControl(c) ?: continue
                    add(parsed)
                }
            }
            if (controls.isEmpty()) return null
            return GameProfile(
                name = name,
                game = game,
                referenceAspect = refAspect,
                toggleKey = toggleKey,
                controls = controls,
            )
        }

        private fun parsePair(arr: JSONArray?): Pair<Float, Float>? {
            if (arr == null || arr.length() < 2) return null
            val x = arr.optDouble(0, Double.NaN).toFloat()
            val y = arr.optDouble(1, Double.NaN).toFloat()
            if (!x.isFinite() || !y.isFinite()) return null
            return x.coerceIn(0f, 1f) to y.coerceIn(0f, 1f)
        }

        private fun parseControl(obj: JSONObject): GameControl? {
            return when (obj.optString("type")) {
                "joystick" -> {
                    val (cx, cy) = parsePair(obj.optJSONArray("center")) ?: return null
                    val r = obj.optDouble("radius", 0.075).toFloat().coerceIn(0.02f, 0.45f)
                    val walkScale = obj.optDouble("walk_scale", 0.5).toFloat().coerceIn(0.1f, 1f)
                    GameControl.Joystick(
                        up = obj.optString("up", "W"),
                        left = obj.optString("left", "A"),
                        down = obj.optString("down", "S"),
                        right = obj.optString("right", "D"),
                        centerX = cx,
                        centerY = cy,
                        radius = r,
                        walkKey = obj.optString("walk_key").takeIf { it.isNotBlank() },
                        walkScale = walkScale,
                    )
                }
                "camera" -> {
                    val (ax, ay) = parsePair(obj.optJSONArray("anchor")) ?: return null
                    val reg = obj.optJSONArray("region") ?: return null
                    if (reg.length() < 4) return null
                    val u0 = reg.optDouble(0, 0.32).toFloat().coerceIn(0f, 1f)
                    val v0 = reg.optDouble(1, 0.08).toFloat().coerceIn(0f, 1f)
                    val u1 = reg.optDouble(2, 0.96).toFloat().coerceIn(0f, 1f)
                    val v1 = reg.optDouble(3, 0.92).toFloat().coerceIn(0f, 1f)
                    if (u0 >= u1 || v0 >= v1) return null
                    val sens = obj.optJSONArray("sensitivity")
                    val sx = (sens?.optDouble(0, 0.0004) ?: 0.0004).toFloat().coerceIn(0.00005f, 0.01f)
                    val sy = (sens?.optDouble(1, 0.0004) ?: 0.0004).toFloat().coerceIn(0.00005f, 0.01f)
                    GameControl.Camera(
                        anchorX = ax.coerceIn(u0, u1),
                        anchorY = ay.coerceIn(v0, v1),
                        u0 = u0,
                        v0 = v0,
                        u1 = u1,
                        v1 = v1,
                        sensX = sx,
                        sensY = sy,
                        adsKey = obj.optString("ads_key").takeIf { it.isNotBlank() },
                        adsScale = obj.optDouble("ads_scale", 0.65).toFloat().coerceIn(0.1f, 2f),
                    )
                }
                "hold" -> {
                    val key = obj.optString("key").takeIf { it.isNotBlank() } ?: return null
                    val (x, y) = parsePair(obj.optJSONArray("pos")) ?: return null
                    GameControl.Hold(key, x, y)
                }
                "tap" -> {
                    val key = obj.optString("key").takeIf { it.isNotBlank() } ?: return null
                    val (x, y) = parsePair(obj.optJSONArray("pos")) ?: return null
                    GameControl.Tap(key, x, y)
                }
                "toggle" -> {
                    val key = obj.optString("key").takeIf { it.isNotBlank() } ?: return null
                    val (x, y) = parsePair(obj.optJSONArray("pos")) ?: return null
                    GameControl.Toggle(key, x, y)
                }
                "macro" -> {
                    val key = obj.optString("key").takeIf { it.isNotBlank() } ?: return null
                    val stepsArr = obj.optJSONArray("steps") ?: return null
                    val steps = buildList {
                        for (j in 0 until stepsArr.length().coerceAtMost(32)) {
                            val s = stepsArr.optJSONObject(j) ?: continue
                            val (x, y) = parsePair(s.optJSONArray("pos")) ?: continue
                            val delayMs = s.optInt("delay_ms", 0).coerceIn(0, 10_000)
                            add(GameMacroStep(x, y, delayMs))
                        }
                    }
                    if (steps.isEmpty()) return null
                    GameControl.Macro(key, steps)
                }
                else -> null
            }
        }
    }
}

data class GameMacroStep(val x: Float, val y: Float, val delayMs: Int = 0)

sealed interface GameControl {
    fun matchesKey(target: String): Boolean

    data class Joystick(
        val up: String,
        val left: String,
        val down: String,
        val right: String,
        val centerX: Float,
        val centerY: Float,
        val radius: Float,
        val walkKey: String? = null,
        val walkScale: Float = 0.5f,
    ) : GameControl {
        override fun matchesKey(target: String): Boolean =
            target == up || target == left || target == down || target == right || target == walkKey
    }

    data class Camera(
        val anchorX: Float,
        val anchorY: Float,
        val u0: Float,
        val v0: Float,
        val u1: Float,
        val v1: Float,
        val sensX: Float,
        val sensY: Float,
        val adsKey: String? = null,
        val adsScale: Float = 0.65f,
    ) : GameControl {
        override fun matchesKey(target: String): Boolean = false
    }

    data class Hold(val key: String, val x: Float, val y: Float) : GameControl {
        override fun matchesKey(target: String): Boolean = target == key
    }

    data class Tap(val key: String, val x: Float, val y: Float) : GameControl {
        override fun matchesKey(target: String): Boolean = target == key
    }

    data class Toggle(val key: String, val x: Float, val y: Float) : GameControl {
        override fun matchesKey(target: String): Boolean = target == key
    }

    data class Macro(val key: String, val steps: List<GameMacroStep>) : GameControl {
        override fun matchesKey(target: String): Boolean = target == key
    }
}

data class GameMarker(
    val index: Int,
    val x: Float,
    val y: Float,
    val radius: Float,
    val label: String,
    val active: Boolean,
    val isJoystick: Boolean = false,
    val isCamera: Boolean = false,
)

/** One synthetic finger in normalized `[0, 1]` window coordinates. */
data class TouchContact(
    val slot: Int,
    val touching: Boolean,
    val x: Float,
    val y: Float,
)

/**
 * 5-slot multi-touch state tracking active and just-released fingers.
 * Slot 0 = joystick, slot 1 = camera, slots 2..4 = simultaneous buttons.
 */
class GameTouchState {
    companion object {
        const val MAX_SLOTS = 5
    }

    private data class Slot(
        var touching: Boolean = false,
        var x: Float = 0.5f,
        var y: Float = 0.5f,
        var dirty: Boolean = false,
    )

    private val slots = Array(MAX_SLOTS) { Slot() }
    var dirty: Boolean = false
        private set
    var urgent: Boolean = false
        private set

    fun isFree(slot: Int): Boolean = slot in 0 until MAX_SLOTS && !slots[slot].touching

    fun freeSlot(fromSlot: Int): Int? {
        for (i in fromSlot until MAX_SLOTS) {
            if (!slots[i].touching) return i
        }
        return null
    }

    fun set(slot: Int, x: Float, y: Float) {
        if (slot !in 0 until MAX_SLOTS) return
        val cx = x.coerceIn(0.005f, 0.995f)
        val cy = y.coerceIn(0.005f, 0.995f)
        val s = slots[slot]
        val newlyDown = !s.touching
        if (!newlyDown && abs(s.x - cx) < 1e-4f && abs(s.y - cy) < 1e-4f) return
        s.touching = true
        s.x = cx
        s.y = cy
        s.dirty = true
        dirty = true
        if (newlyDown) urgent = true
    }

    fun release(slot: Int) {
        if (slot !in 0 until MAX_SLOTS) return
        val s = slots[slot]
        if (!s.touching) return
        s.touching = false
        s.dirty = true
        dirty = true
        urgent = true
    }

    fun releaseAll() {
        for (s in slots) {
            if (s.touching) {
                s.touching = false
                s.dirty = true
                dirty = true
                urgent = true
            }
        }
    }

    fun activeCount(): Int = slots.count { it.touching }

    /** Consumes the dirty flag and returns the active + just-released contacts snapshot. */
    fun consumeFrame(): List<TouchContact> {
        dirty = false
        urgent = false
        val out = ArrayList<TouchContact>(MAX_SLOTS)
        for (i in 0 until MAX_SLOTS) {
            val s = slots[i]
            if (s.touching || s.dirty) {
                out.add(TouchContact(i, s.touching, s.x, s.y))
                s.dirty = false
            }
        }
        return out
    }
}

/**
 * Translates keyboard, mouse, and gamepad events into multi-touch contacts on [GameTouchState].
 * All timestamps are passed explicitly in milliseconds (`nowMs`) for deterministic testing.
 */
class GameKeymapEngine(profile: GameProfile) {
    companion object {
        private const val JOYSTICK_SLOT = 0
        private const val CAMERA_SLOT = 1
        private const val POOL_FROM = 2

        const val TAP_DURATION_MS = 60L
        const val JOY_SETTLE_MS = 22L
        const val JOY_DRAG_MS = 20L
        private const val CAM_SETTLE_MS = 8L
        private const val CAM_EDGE_HOLD_MS = 5L
        private const val CAM_RECENTER_GAP_MS = 12L
        private const val CAM_IDLE_RECENTER_MS = 120L
        private const val CAM_IDLE_DEADZONE = 0.06f
        private const val CAM_MAX_PENDING = 2.0f

        fun shortLabel(key: String): String = when (key) {
            "MouseLeft" -> "LMB"
            "MouseRight" -> "RMB"
            "MouseMiddle" -> "MMB"
            "Space" -> "SPC"
            "ShiftLeft", "ShiftRight" -> "SHF"
            "ControlLeft", "ControlRight" -> "CTL"
            "AltLeft", "AltRight" -> "ALT"
            "CapsLock" -> "CAP"
            "Tab" -> "TAB"
            "Backquote" -> "`"
            "GamepadSouth" -> "A"
            "GamepadEast" -> "B"
            "GamepadWest" -> "X"
            "GamepadNorth" -> "Y"
            "GamepadL1" -> "LB"
            "GamepadR1" -> "RB"
            "GamepadL2" -> "LT"
            "GamepadR2" -> "RT"
            "GamepadL3" -> "LS"
            "GamepadR3" -> "RS"
            "GamepadDPadUp" -> "DU"
            "GamepadDPadDown" -> "DD"
            "GamepadDPadLeft" -> "DL"
            "GamepadDPadRight" -> "DR"
            "GamepadStart" -> "ST"
            "GamepadSelect" -> "BK"
            else -> key.uppercase().take(3)
        }
    }

    private sealed interface JoyPhase {
        data object Idle : JoyPhase
        data object Waiting : JoyPhase
        data class Starting(val atMs: Long) : JoyPhase
        data object Active : JoyPhase
    }

    private data class ButtonRt(
        var slot: Int? = null,
        var pressedAtMs: Long? = null,
    )

    private sealed interface MacroPhase {
        data object Idle : MacroPhase
        data class Waiting(val step: Int, val dueMs: Long) : MacroPhase
        data class Down(val step: Int, val atMs: Long, val slot: Int) : MacroPhase
        data class Releasing(val step: Int, val atMs: Long, val slot: Int) : MacroPhase
    }

    private sealed interface CamState {
        data object Up : CamState
        data class FinishingEdge(val atMs: Long, val px: Float, val py: Float) : CamState
        data class Recentering(val atMs: Long, val px: Float, val py: Float) : CamState
        data class Landing(val atMs: Long, val px: Float, val py: Float) : CamState
        data class Down(val x: Float, val y: Float, val lastMoveMs: Long) : CamState
    }

    var profile: GameProfile = profile
        private set

    private val keysDown = HashSet<String>()
    private var analogJoyX = 0f
    private var analogJoyY = 0f
    private var joy: JoyPhase = JoyPhase.Idle
    private var cam: CamState = CamState.Up
    private var camScaleX = 1.0f
    private var camScaleY = 1.0f
    private var camAdsScale = 1.0f
    private var invertX = false
    private var invertY = false
    private var aspect = 16f / 9f
    private var buttons = Array(profile.controls.size) { ButtonRt() }
    private var macros = Array<MacroPhase>(profile.controls.size) { MacroPhase.Idle }

    fun setProfile(next: GameProfile, touch: GameTouchState) {
        releaseAll(touch)
        profile = next
        buttons = Array(next.controls.size) { ButtonRt() }
        macros = Array(next.controls.size) { MacroPhase.Idle }
    }

    fun setAspect(nextAspect: Float) {
        if (nextAspect.isFinite() && nextAspect > 0.1f) {
            aspect = nextAspect
        }
    }

    fun setCameraTuning(scaleX: Float, scaleY: Float = scaleX, adsScale: Float = 1f, invX: Boolean = false, invY: Boolean = false) {
        if (scaleX.isFinite() && scaleX > 0f) camScaleX = scaleX
        if (scaleY.isFinite() && scaleY > 0f) camScaleY = scaleY
        if (adsScale.isFinite() && adsScale > 0f) camAdsScale = adsScale
        invertX = invX
        invertY = invY
    }

    /**
     * Edge/center anchor scaling matching Mirrovex `mv-keymap`:
     * keeps left, right, and center HUD button clusters at consistent short-edge distances across
     * 16:9, 19.5:9, 20:9, and 21:9 displays.
     */
    fun resolvePoint(x: Float, y: Float): Pair<Float, Float> {
        val ref = profile.referenceAspect ?: return x to y
        if (abs(aspect - ref) < 0.02f || aspect <= 0f) return x to y
        val scale = ref / aspect
        val rx = when {
            x < 0.35f -> x * scale
            x > 0.65f -> 1f - (1f - x) * scale
            else -> 0.5f + (x - 0.5f) * scale
        }
        return rx.coerceIn(0.02f, 0.98f) to y.coerceIn(0.02f, 0.98f)
    }

    fun resolveRadius(radius: Float): Float {
        val ref = profile.referenceAspect ?: return radius
        if (abs(aspect - ref) < 0.02f || aspect <= 0f) return radius
        return (radius * (ref / aspect)).coerceIn(0.02f, 0.48f)
    }

    fun releaseAll(touch: GameTouchState) {
        touch.releaseAll()
        keysDown.clear()
        analogJoyX = 0f
        analogJoyY = 0f
        joy = JoyPhase.Idle
        cam = CamState.Up
        for (i in buttons.indices) {
            buttons[i] = ButtonRt()
            macros[i] = MacroPhase.Idle
        }
    }

    fun onKey(name: String, pressed: Boolean, nowMs: Long, touch: GameTouchState): Boolean {
        val changed = if (pressed) keysDown.add(name) else keysDown.remove(name)
        if (!changed) {
            return profile.controls.any { it.matchesKey(name) }
        }
        var used = false
        for (i in profile.controls.indices) {
            val ctrl = profile.controls[i]
            if (!ctrl.matchesKey(name)) continue
            used = true
            when (ctrl) {
                is GameControl.Joystick -> updateJoystick(nowMs, touch)
                is GameControl.Hold -> {
                    if (pressed) pressButton(i, ctrl.x, ctrl.y, nowMs, touch)
                    else liftButton(i, touch)
                }
                is GameControl.Tap -> {
                    if (pressed && buttons[i].slot == null) {
                        pressButton(i, ctrl.x, ctrl.y, nowMs, touch)
                    }
                }
                is GameControl.Toggle -> {
                    if (pressed) {
                        if (buttons[i].slot != null) liftButton(i, touch)
                        else pressButton(i, ctrl.x, ctrl.y, nowMs, touch)
                    }
                }
                is GameControl.Macro -> {
                    if (pressed && macros[i] is MacroPhase.Idle && ctrl.steps.isNotEmpty()) {
                        macros[i] = MacroPhase.Waiting(0, nowMs + ctrl.steps[0].delayMs)
                    }
                }
                is GameControl.Camera -> Unit
            }
        }
        return used
    }

    fun setAnalogJoystick(x: Float, y: Float, nowMs: Long, touch: GameTouchState) {
        val mag = hypot(x.toDouble(), y.toDouble()).toFloat()
        val nx: Float
        val ny: Float
        if (!mag.isFinite() || mag < 1e-3f) {
            nx = 0f
            ny = 0f
        } else if (mag > 1f) {
            nx = x / mag
            ny = y / mag
        } else {
            nx = x
            ny = y
        }
        if (abs(nx - analogJoyX) < 1e-3f && abs(ny - analogJoyY) < 1e-3f) return
        analogJoyX = nx
        analogJoyY = ny
        updateJoystick(nowMs, touch)
    }

    fun onMouseDelta(dx: Float, dy: Float, nowMs: Long, touch: GameTouchState) {
        val c = cameraControl() ?: return
        val adsMult = if (isAdsActive(c.adsKey)) c.adsScale * camAdsScale else 1f
        val sx = if (invertX) -1f else 1f
        val sy = if (invertY) -1f else 1f
        val ddx = (dx * c.sensX * camScaleX * adsMult * sx).coerceIn(-CAM_MAX_PENDING, CAM_MAX_PENDING)
        val ddy = (dy * c.sensY * camScaleY * adsMult * aspect * sy).coerceIn(-CAM_MAX_PENDING, CAM_MAX_PENDING)

        when (val st = cam) {
            CamState.Up -> {
                if (touch.isFree(CAMERA_SLOT)) {
                    touch.set(CAMERA_SLOT, c.anchorX, c.anchorY)
                    cam = CamState.Landing(nowMs, ddx, ddy)
                }
            }
            is CamState.FinishingEdge -> {
                val px = (st.px + ddx).coerceIn(-CAM_MAX_PENDING, CAM_MAX_PENDING)
                val py = (st.py + ddy).coerceIn(-CAM_MAX_PENDING, CAM_MAX_PENDING)
                if (!tryFinishEdge(st.atMs, px, py, nowMs, touch)) {
                    cam = CamState.FinishingEdge(st.atMs, px, py)
                }
            }
            is CamState.Recentering -> {
                val px = (st.px + ddx).coerceIn(-CAM_MAX_PENDING, CAM_MAX_PENDING)
                val py = (st.py + ddy).coerceIn(-CAM_MAX_PENDING, CAM_MAX_PENDING)
                if (!tryRecenter(st.atMs, px, py, c.anchorX, c.anchorY, nowMs, touch)) {
                    cam = CamState.Recentering(st.atMs, px, py)
                }
            }
            is CamState.Landing -> {
                val px = (st.px + ddx).coerceIn(-CAM_MAX_PENDING, CAM_MAX_PENDING)
                val py = (st.py + ddy).coerceIn(-CAM_MAX_PENDING, CAM_MAX_PENDING)
                if (!trySettle(st.atMs, px, py, c, nowMs, touch)) {
                    cam = CamState.Landing(st.atMs, px, py)
                }
            }
            is CamState.Down -> applyCameraMove(st.x, st.y, ddx, ddy, c, nowMs, touch)
        }
    }

    fun tick(nowMs: Long, touch: GameTouchState) {
        val c = cameraControl()
        if (c != null) {
            (cam as? CamState.FinishingEdge)?.let { tryFinishEdge(it.atMs, it.px, it.py, nowMs, touch) }
            (cam as? CamState.Recentering)?.let { tryRecenter(it.atMs, it.px, it.py, c.anchorX, c.anchorY, nowMs, touch) }
            (cam as? CamState.Landing)?.let { trySettle(it.atMs, it.px, it.py, c, nowMs, touch) }
            (cam as? CamState.Down)?.let { st ->
                if (nowMs - st.lastMoveMs >= CAM_IDLE_RECENTER_MS &&
                    (abs(st.x - c.anchorX) > CAM_IDLE_DEADZONE || abs(st.y - c.anchorY) > CAM_IDLE_DEADZONE)
                ) {
                    touch.release(CAMERA_SLOT)
                    cam = CamState.Recentering(nowMs, 0f, 0f)
                }
            }
        }

        when (val jp = joy) {
            JoyPhase.Waiting -> updateJoystick(nowMs, touch)
            is JoyPhase.Starting -> {
                val held = nowMs - jp.atMs
                val target = joystickTarget()
                if (held >= JOY_SETTLE_MS && target != null) {
                    val k = min(1f, (held - JOY_SETTLE_MS).toFloat() / JOY_DRAG_MS.toFloat())
                    val (cx, cy) = joystickCenter()
                    touch.set(JOYSTICK_SLOT, cx + (target.first - cx) * k, cy + (target.second - cy) * k)
                    if (k >= 1f) joy = JoyPhase.Active
                }
            }
            else -> Unit
        }

        for (i in buttons.indices) {
            val ctrl = profile.controls[i]
            val pressedAt = buttons[i].pressedAtMs
            if (ctrl is GameControl.Tap && pressedAt != null && nowMs - pressedAt >= TAP_DURATION_MS) {
                liftButton(i, touch)
            }
        }

        for (i in macros.indices) {
            val ctrl = profile.controls[i] as? GameControl.Macro ?: continue
            when (val m = macros[i]) {
                is MacroPhase.Waiting -> if (nowMs >= m.dueMs) {
                    val slot = touch.freeSlot(POOL_FROM)
                    if (slot != null) {
                        val (rx, ry) = resolvePoint(ctrl.steps[m.step].x, ctrl.steps[m.step].y)
                        touch.set(slot, rx, ry)
                        buttons[i].slot = slot
                        macros[i] = MacroPhase.Down(m.step, nowMs, slot)
                    }
                }
                is MacroPhase.Down -> if (nowMs - m.atMs >= TAP_DURATION_MS) {
                    liftButton(i, touch)
                    macros[i] = MacroPhase.Releasing(m.step, nowMs, m.slot)
                }
                is MacroPhase.Releasing -> if (nowMs > m.atMs && touch.isFree(m.slot)) {
                    if (m.step + 1 >= ctrl.steps.size) {
                        macros[i] = MacroPhase.Idle
                    } else {
                        macros[i] = MacroPhase.Waiting(m.step + 1, m.atMs + ctrl.steps[m.step + 1].delayMs)
                    }
                }
                MacroPhase.Idle -> Unit
            }
        }
    }

    fun markers(): List<GameMarker> {
        val joyActive = joy != JoyPhase.Idle
        return profile.controls.mapIndexed { i, c ->
            when (c) {
                is GameControl.Joystick -> {
                    val (rx, ry) = resolvePoint(c.centerX, c.centerY)
                    GameMarker(
                        index = i,
                        x = rx,
                        y = ry,
                        radius = resolveRadius(c.radius),
                        label = "${c.up}${c.left}${c.down}${c.right}",
                        active = joyActive,
                        isJoystick = true,
                    )
                }
                is GameControl.Camera -> GameMarker(
                    index = i,
                    x = c.anchorX,
                    y = c.anchorY,
                    radius = 0f,
                    label = "+",
                    active = cam != CamState.Up,
                    isCamera = true,
                )
                is GameControl.Hold -> {
                    val (rx, ry) = resolvePoint(c.x, c.y)
                    GameMarker(i, rx, ry, 0f, shortLabel(c.key), buttons[i].slot != null)
                }
                is GameControl.Tap -> {
                    val (rx, ry) = resolvePoint(c.x, c.y)
                    GameMarker(i, rx, ry, 0f, shortLabel(c.key), buttons[i].slot != null)
                }
                is GameControl.Toggle -> {
                    val (rx, ry) = resolvePoint(c.x, c.y)
                    GameMarker(i, rx, ry, 0f, shortLabel(c.key), buttons[i].slot != null)
                }
                is GameControl.Macro -> {
                    val first = c.steps.firstOrNull()
                    val (rx, ry) = if (first != null) resolvePoint(first.x, first.y) else 0.5f to 0.5f
                    GameMarker(i, rx, ry, 0f, shortLabel(c.key), macros[i] !is MacroPhase.Idle)
                }
            }
        }
    }

    private fun pressButton(i: Int, x: Float, y: Float, nowMs: Long, touch: GameTouchState) {
        val slot = touch.freeSlot(POOL_FROM) ?: return
        val (rx, ry) = resolvePoint(x, y)
        touch.set(slot, rx, ry)
        buttons[i] = ButtonRt(slot, nowMs)
    }

    private fun liftButton(i: Int, touch: GameTouchState) {
        buttons[i].slot?.let { touch.release(it) }
        buttons[i] = ButtonRt()
    }

    private fun joystickControl(): GameControl.Joystick? =
        profile.controls.firstOrNull { it is GameControl.Joystick } as? GameControl.Joystick

    private fun joystickDir(j: GameControl.Joystick): Pair<Float, Float> {
        val kx = (if (keysDown.contains(j.right)) 1f else 0f) - (if (keysDown.contains(j.left)) 1f else 0f)
        val ky = (if (keysDown.contains(j.down)) 1f else 0f) - (if (keysDown.contains(j.up)) 1f else 0f)
        return if (kx != 0f || ky != 0f) kx to ky else analogJoyX to analogJoyY
    }

    private fun joystickCenter(): Pair<Float, Float> {
        val j = joystickControl() ?: return 0.5f to 0.5f
        return resolvePoint(j.centerX, j.centerY)
    }

    private fun joystickTarget(): Pair<Float, Float>? {
        val j = joystickControl() ?: return null
        val (dx, dy) = joystickDir(j)
        val len = hypot(dx.toDouble(), dy.toDouble()).toFloat()
        if (len < 1e-3f) return null
        val walking = j.walkKey != null && keysDown.contains(j.walkKey)
        val mag = min(1f, len)
        val r = resolveRadius(j.radius) * if (walking) j.walkScale else mag
        val (cx, cy) = resolvePoint(j.centerX, j.centerY)
        return (cx + dx / len * r).coerceIn(0.01f, 0.99f) to (cy + dy / len * r * aspect).coerceIn(0.01f, 0.99f)
    }

    private fun updateJoystick(nowMs: Long, touch: GameTouchState) {
        if (joystickControl() == null) return
        val target = joystickTarget()
        when {
            target == null && joy == JoyPhase.Idle -> Unit
            target == null -> {
                touch.release(JOYSTICK_SLOT)
                joy = JoyPhase.Idle
            }
            joy == JoyPhase.Idle || joy == JoyPhase.Waiting -> {
                if (touch.isFree(JOYSTICK_SLOT)) {
                    val (cx, cy) = joystickCenter()
                    touch.set(JOYSTICK_SLOT, cx, cy)
                    joy = JoyPhase.Starting(nowMs)
                } else {
                    joy = JoyPhase.Waiting
                }
            }
            joy is JoyPhase.Starting -> Unit
            joy == JoyPhase.Active -> touch.set(JOYSTICK_SLOT, target.first, target.second)
        }
    }

    private fun cameraControl(): GameControl.Camera? =
        profile.controls.firstOrNull { it is GameControl.Camera } as? GameControl.Camera

    private fun isAdsActive(adsKey: String?): Boolean {
        if (adsKey.isNullOrBlank()) return false
        if (keysDown.contains(adsKey)) return true
        for (i in profile.controls.indices) {
            val c = profile.controls[i]
            if (c is GameControl.Toggle && c.key == adsKey && buttons[i].slot != null) return true
        }
        return false
    }

    private fun applyCameraMove(
        fromX: Float,
        fromY: Float,
        dx: Float,
        dy: Float,
        c: GameControl.Camera,
        nowMs: Long,
        touch: GameTouchState,
    ) {
        val nx = fromX + dx
        val ny = fromY + dy
        if (nx in c.u0..c.u1 && ny in c.v0..c.v1) {
            if (nx != fromX || ny != fromY) touch.set(CAMERA_SLOT, nx, ny)
            cam = CamState.Down(nx, ny, nowMs)
        } else {
            val cx = nx.coerceIn(c.u0, c.u1)
            val cy = ny.coerceIn(c.v0, c.v1)
            val ox = (nx - cx).coerceIn(-CAM_MAX_PENDING, CAM_MAX_PENDING)
            val oy = (ny - cy).coerceIn(-CAM_MAX_PENDING, CAM_MAX_PENDING)
            if (abs(cx - fromX) > 1e-4f || abs(cy - fromY) > 1e-4f) {
                touch.set(CAMERA_SLOT, cx, cy)
                cam = CamState.FinishingEdge(nowMs, ox, oy)
            } else {
                touch.release(CAMERA_SLOT)
                cam = CamState.Recentering(nowMs, ox, oy)
            }
        }
    }

    private fun tryFinishEdge(atMs: Long, px: Float, py: Float, nowMs: Long, touch: GameTouchState): Boolean {
        if (!touch.dirty && nowMs - atMs >= CAM_EDGE_HOLD_MS) {
            touch.release(CAMERA_SLOT)
            cam = CamState.Recentering(nowMs, px, py)
            return true
        }
        return false
    }

    private fun tryRecenter(
        atMs: Long,
        px: Float,
        py: Float,
        ax: Float,
        ay: Float,
        nowMs: Long,
        touch: GameTouchState,
    ): Boolean {
        if (touch.isFree(CAMERA_SLOT) && nowMs - atMs >= CAM_RECENTER_GAP_MS) {
            touch.set(CAMERA_SLOT, ax, ay)
            cam = CamState.Landing(nowMs, px, py)
            return true
        }
        return false
    }

    private fun trySettle(
        atMs: Long,
        px: Float,
        py: Float,
        c: GameControl.Camera,
        nowMs: Long,
        touch: GameTouchState,
    ): Boolean {
        if (nowMs - atMs >= CAM_SETTLE_MS) {
            applyCameraMove(c.anchorX, c.anchorY, px, py, c, nowMs, touch)
            return true
        }
        return false
    }
}

/** Built-in Kryvanta game profiles shared with Mirrovex. */
object BuiltinGameProfiles {
    val freeFire = GameProfile(
        name = "Free Fire",
        game = "com.dts.freefireth",
        referenceAspect = 2.17f,
        toggleKey = "Backquote",
        controls = listOf(
            GameControl.Joystick("W", "A", "S", "D", 0.196f, 0.745f, 0.07f, walkKey = "AltLeft"),
            GameControl.Camera(0.62f, 0.46f, 0.32f, 0.08f, 0.96f, 0.92f, 0.00045f, 0.00045f),
            GameControl.Hold("MouseLeft", 0.811f, 0.735f),
            GameControl.Tap("MouseRight", 0.902f, 0.548f),
            GameControl.Tap("Space", 0.900f, 0.700f),
            GameControl.Tap("C", 0.881f, 0.888f),
            GameControl.Tap("R", 0.682f, 0.932f),
            GameControl.Tap("2", 0.739f, 0.936f),
            GameControl.Tap("Q", 0.616f, 0.700f),
            GameControl.Tap("5", 0.088f, 0.594f),
            GameControl.Tap("Tab", 0.167f, 0.926f),
            GameControl.Tap("E", 0.721f, 0.825f),
            GameControl.Tap("Z", 0.807f, 0.932f),
        ),
    )

    val pubgMobile = GameProfile(
        name = "PUBG Mobile",
        game = "com.tencent.ig",
        referenceAspect = 2.17f,
        toggleKey = "Backquote",
        controls = listOf(
            GameControl.Joystick("W", "A", "S", "D", 0.165f, 0.725f, 0.075f, walkKey = "AltLeft"),
            GameControl.Camera(0.64f, 0.48f, 0.34f, 0.10f, 0.96f, 0.92f, 0.00045f, 0.00045f),
            GameControl.Hold("MouseLeft", 0.855f, 0.735f),
            GameControl.Tap("MouseRight", 0.925f, 0.560f),
            GameControl.Tap("Space", 0.935f, 0.720f),
            GameControl.Tap("C", 0.875f, 0.895f),
            GameControl.Tap("Z", 0.945f, 0.900f),
            GameControl.Tap("R", 0.765f, 0.905f),
            GameControl.Tap("Q", 0.110f, 0.440f),
            GameControl.Tap("E", 0.185f, 0.440f),
            GameControl.Tap("F", 0.665f, 0.625f),
            GameControl.Tap("Tab", 0.085f, 0.915f),
            GameControl.Tap("M", 0.930f, 0.140f),
            GameControl.Tap("1", 0.435f, 0.915f),
            GameControl.Tap("2", 0.565f, 0.915f),
        ),
    )

    val codMobile = GameProfile(
        name = "Call of Duty: Mobile",
        game = "com.activision.callofduty.shooter",
        referenceAspect = 2.17f,
        toggleKey = "Backquote",
        controls = listOf(
            GameControl.Joystick("W", "A", "S", "D", 0.170f, 0.730f, 0.075f, walkKey = "AltLeft"),
            GameControl.Camera(0.64f, 0.48f, 0.34f, 0.10f, 0.96f, 0.92f, 0.00046f, 0.00046f),
            GameControl.Hold("MouseLeft", 0.830f, 0.720f),
            GameControl.Tap("MouseRight", 0.920f, 0.560f),
            GameControl.Tap("Space", 0.935f, 0.735f),
            GameControl.Tap("C", 0.895f, 0.895f),
            GameControl.Tap("R", 0.755f, 0.895f),
            GameControl.Tap("Q", 0.685f, 0.900f),
            GameControl.Tap("E", 0.615f, 0.900f),
            GameControl.Tap("F", 0.620f, 0.650f),
            GameControl.Tap("1", 0.440f, 0.910f),
            GameControl.Tap("2", 0.545f, 0.910f),
        ),
    )

    val deltaForce = GameProfile(
        name = "Delta Force",
        game = "com.garena.game.df",
        referenceAspect = 1.839f,
        toggleKey = "Backquote",
        controls = listOf(
            GameControl.Joystick("W", "A", "S", "D", 0.164f, 0.737f, 0.075f, walkKey = "AltLeft"),
            GameControl.Camera(0.62f, 0.46f, 0.36f, 0.12f, 0.80f, 0.80f, 0.00045f, 0.00045f, adsKey = "MouseRight"),
            GameControl.Hold("MouseLeft", 0.853f, 0.751f),
            GameControl.Tap("MouseRight", 0.963f, 0.536f),
            GameControl.Tap("Space", 0.963f, 0.697f),
            GameControl.Tap("C", 0.844f, 0.928f),
            GameControl.Tap("Z", 0.938f, 0.882f),
            GameControl.Tap("R", 0.761f, 0.821f),
            GameControl.Tap("G", 0.684f, 0.903f),
            GameControl.Tap("X", 0.876f, 0.357f),
            GameControl.Tap("Q", 0.128f, 0.413f),
            GameControl.Tap("E", 0.199f, 0.413f),
            GameControl.Tap("V", 0.898f, 0.229f),
            GameControl.Tap("4", 0.312f, 0.903f),
            GameControl.Tap("1", 0.433f, 0.915f),
            GameControl.Tap("2", 0.534f, 0.915f),
            GameControl.Tap("Tab", 0.033f, 0.901f),
            GameControl.Tap("M", 0.100f, 0.194f),
        ),
    )

    val moba = GameProfile(
        name = "MOBA (Arena / Wild Rift)",
        game = null,
        referenceAspect = 2.17f,
        toggleKey = "Backquote",
        controls = listOf(
            GameControl.Joystick("W", "A", "S", "D", 0.160f, 0.760f, 0.085f),
            GameControl.Hold("Space", 0.895f, 0.820f),
            GameControl.Tap("Q", 0.770f, 0.865f),
            GameControl.Tap("E", 0.805f, 0.695f),
            GameControl.Tap("R", 0.905f, 0.600f),
            GameControl.Tap("F", 0.675f, 0.880f),
            GameControl.Tap("D", 0.610f, 0.880f),
            GameControl.Tap("B", 0.545f, 0.880f),
        ),
    )

    val all: List<GameProfile> = listOf(freeFire, pubgMobile, codMobile, deltaForce, moba)

    fun defaultForPackage(pkg: String?): GameProfile {
        val p = pkg?.lowercase().orEmpty()
        return when {
            p.contains("freefire") -> freeFire
            p.contains("pubg") || p == "com.tencent.ig" || p == "com.rekoo.pubgm" -> pubgMobile
            p.contains("callofduty") || p.contains("codm") -> codMobile
            p == "com.garena.game.df" || p.contains("deltaforce") -> deltaForce
            p.contains("kgvn") || p.contains("ngame") || p.contains("wildrift") || p.contains("mobile.legends") -> moba
            else -> freeFire
        }
    }
}
