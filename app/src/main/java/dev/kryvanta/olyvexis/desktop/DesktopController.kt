package dev.kryvanta.olyvexis.desktop

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import dev.kryvanta.olyvexis.R
import dev.kryvanta.olyvexis.display.CableSession
import dev.kryvanta.olyvexis.display.CableState
import dev.kryvanta.olyvexis.display.VirtualDisplayController
import dev.kryvanta.olyvexis.shizuku.ShellCommands
import dev.kryvanta.olyvexis.shizuku.ShizukuManager
import dev.kryvanta.olyvexis.stream.StreamSession
import dev.kryvanta.olyvexis.stream.StreamState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** Desktop window. Coordinates and dimensions are in desktop display pixels. */
data class AppWindow(
    val id: Int,
    val app: LaunchableApp,
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
    /** Z-order: higher values render on top. */
    val z: Int,
    val minimized: Boolean = false,
    val keepOnTop: Boolean = false,
    /** Bounds before maximizing (x, y, w, h); null when not maximized. */
    val restoreBounds: List<Int>? = null,
    /** Virtual display backing this window; null until created. */
    val displayId: Int? = null,
    val error: String? = null,
    /** Virtual display buffer dimensions matching the active display/surface. */
    val bufferWidth: Int = width,
    val bufferHeight: Int = height,
)

/** Saved window placement inside a workspace layout preset. */
data class LayoutWindowSpec(val pkg: String, val x: Int, val y: Int, val w: Int, val h: Int)

/** Named workspace layout preset persisted across sessions. */
data class WorkspacePreset(val name: String, val windows: List<LayoutWindowSpec>)

/** Unified desktop context menu (wallpaper, taskbar, icons, windows). */
data class DesktopContextMenu(
    val x: Int,
    val y: Int,
    val items: List<Pair<String, () -> Unit>>,
)

/**
 * Olyvexis desktop window manager.
 */
object DesktopController {
    private const val TAG = "Olyvexis/Desktop"
    private const val PREFS = "desktop_prefs"
    const val MAX_WINDOWS = 6

    @Volatile var density = 1f

    val TITLE_BAR get() = (36 * density).toInt()
    val TASKBAR get() = (52 * density).toInt()
    val MIN_WIDTH get() = (340 * density).toInt()
    val MIN_HEIGHT get() = (220 * density).toInt()
    /** Height windows can fill: the whole desktop when the taskbar auto-hides. */
    val workAreaHeight get() = desktopHeight - if (autoHideTaskbar.value) 0 else TASKBAR

    private val WINDOW_DPI get() = (160 * density).toInt().coerceIn(120, 320)

    internal fun even(v: Int): Int = (v and 1.inv()).coerceAtLeast(2)

    val cursor = MutableStateFlow<Pair<Float, Float>?>(null)
    val finishRequests = MutableStateFlow(0)

    private sealed interface PendingInput {
        val displayId: Int
        class Motion(override val displayId: Int, val event: MotionEvent) : PendingInput
        class Key(override val displayId: Int, val event: KeyEvent) : PendingInput
        class Text(override val displayId: Int, val text: String) : PendingInput
        class FocusTask(val taskId: Int) : PendingInput {
            override val displayId: Int = 0
        }
        class RefocusTap(override val displayId: Int, val x: Float, val y: Float) : PendingInput
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val ids = AtomicInteger(1)
    private val displays = ConcurrentHashMap<Int, VirtualDisplayController>()
    private var prefs: SharedPreferences? = null
    private var appContext: Context? = null
    private var toastJob: Job? = null
    private var switcherJob: Job? = null

    private val inputQueue = Channel<PendingInput>(Channel.UNLIMITED)

    private val _windows = MutableStateFlow<List<AppWindow>>(emptyList())
    val windows: StateFlow<List<AppWindow>> = _windows.asStateFlow()
    val presets = MutableStateFlow<List<WorkspacePreset>>(emptyList())

    val drawerOpen = MutableStateFlow(false)
    val spotlightOpen = MutableStateFlow(false)
    val shortcutsOpen = MutableStateFlow(false)
    val settingsOpen = MutableStateFlow(false)
    val settingsInitialPane = MutableStateFlow<String?>(null)
    val clipboardOpen = MutableStateFlow(false)
    val lockOpen = MutableStateFlow(false)
    val quickPanelOpen = MutableStateFlow(false)
    val calendarPanelOpen = MutableStateFlow(false)
    val imeBridgeOpen = MutableStateFlow(false)
    val taskbarCentered = MutableStateFlow(true)
    val windowImeEnabled = MutableStateFlow(false)
    val mouseAsTouchEnabled = MutableStateFlow(true)
    val contextMenu = MutableStateFlow<DesktopContextMenu?>(null)
    val snapPreview = MutableStateFlow<Snap?>(null)

    val stickyNoteOpen = MutableStateFlow(false)
    val stickyNoteText = MutableStateFlow("")

    /**
     * The desktop text field (sticky note) that has focus, if any. While set, typed keys stay on
     * the desktop instead of going to the top app window. Main thread only.
     */
    var textFocusOwner: Any? = null

    fun releaseTextFocus(owner: Any) {
        if (textFocusOwner === owner) textFocusOwner = null
    }

    /** Wallpaper: -1 dynamic time-of-day, [WALLPAPER_PHOTO] the user's photo, 0..N a desktop wallpaper preset. */
    const val DEFAULT_WALLPAPER = 0
    val wallpaper = MutableStateFlow(DEFAULT_WALLPAPER)
    val nightLight = MutableStateFlow(false)
    /** 0 = Off, 1 = Schedule (21:00-7:00), 2 = Always. */
    val nightLightMode = MutableStateFlow(0)
    val brightness = MutableStateFlow(1f)
    val autoHideTaskbar = MutableStateFlow(false)
    /** 0 = Small, 1 = Medium, 2 = Large. */
    val iconSize = MutableStateFlow(1)
    val doNotDisturb = MutableStateFlow(false)
    /** Auto-lock minutes (0 = Never). */
    val lockIdleMinutes = MutableStateFlow(0)
    /** User desktop UI scale multiplier (0.75..1.75). */
    val displayScale = MutableStateFlow(1f)
    val highRefreshRate = MutableStateFlow(false)

    /** Recently launched package names (most recent first). */
    val recentPackages = MutableStateFlow<List<String>>(emptyList())

    /** Monotonic counter incremented whenever pinned apps change. */
    val pinsVersion = MutableStateFlow(0)

    /** Alt+Tab window switcher overlay. */
    val switcherActive = MutableStateFlow(false)

    /** Transient toast banner at the top edge of the desktop. */
    val toastMessage = MutableStateFlow<String?>(null)

    @Volatile var desktopWidth = 1280
    @Volatile var desktopHeight = 720
    @Volatile private var lastInteractionMs = System.currentTimeMillis()
    private val activeFocusTransitions = AtomicInteger(0)
    @Volatile private var lastFocusTransitionEndMs = 0L

    fun msUntilFocusQuiet(quietMs: Long): Long {
        if (activeFocusTransitions.get() > 0) return quietMs
        val last = lastFocusTransitionEndMs
        if (last == 0L) return 0L
        val elapsed = android.os.SystemClock.uptimeMillis() - last
        return (quietMs - elapsed).coerceAtLeast(0L)
    }

    private suspend fun awaitCaptureRequestSettled() {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return
        val deadline = android.os.SystemClock.uptimeMillis() + 250L
        while (dev.kryvanta.olyvexis.input.PhysicalMouseInput.isCaptureRequestInFlight() &&
            android.os.SystemClock.uptimeMillis() < deadline
        ) {
            delay(10L)
        }
    }

    private suspend fun <T> withFocusTransition(block: suspend () -> T): T {
        awaitCaptureRequestSettled()
        activeFocusTransitions.incrementAndGet()
        return try {
            block()
        } finally {
            lastFocusTransitionEndMs = android.os.SystemClock.uptimeMillis()
            activeFocusTransitions.decrementAndGet()
        }
    }

    fun touchInteraction() {
        lastInteractionMs = System.currentTimeMillis()
    }

    init {
        scope.launch {
            while (true) {
                delay(30_000L)
                val idleMinutes = lockIdleMinutes.value
                if (idleMinutes > 0 && !lockOpen.value && _windows.value.isNotEmpty() &&
                    System.currentTimeMillis() - lastInteractionMs >= idleMinutes * 60_000L
                ) {
                    lockDesktop()
                }
            }
        }
        scope.launch(Dispatchers.IO) {
            for (item in inputQueue) {
                val changesFocus = when (item) {
                    is PendingInput.Motion -> item.event.actionMasked == MotionEvent.ACTION_DOWN
                    is PendingInput.FocusTask, is PendingInput.RefocusTap -> true
                    is PendingInput.Key, is PendingInput.Text -> false
                }
                if (changesFocus) {
                    awaitCaptureRequestSettled()
                    activeFocusTransitions.incrementAndGet()
                }
                try {
                    runCatching {
                        ShizukuManager.withShell {
                            when (item) {
                                is PendingInput.Motion -> it.injectMotionEvent(item.displayId, item.event)
                                is PendingInput.Key -> it.injectKeyEvent(item.displayId, item.event)
                                is PendingInput.Text -> it.injectText(item.displayId, item.text)
                                is PendingInput.FocusTask -> it.focusTask(item.taskId)
                                is PendingInput.RefocusTap -> injectRefocusTap(it, item.displayId, item.x, item.y)
                            }
                        }
                    }.onFailure { Log.w(TAG, "Could not forward the event", it) }
                } finally {
                    if (changesFocus) {
                        lastFocusTransitionEndMs = android.os.SystemClock.uptimeMillis()
                        activeFocusTransitions.decrementAndGet()
                    }
                    if (item is PendingInput.Motion) item.event.recycle()
                }
            }
        }
    }

    fun initPrefs(context: Context) {
        if (prefs != null) return
        val app = context.applicationContext
        appContext = app
        val p = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = p
        wallpaper.value = p.getInt("wallpaper", DEFAULT_WALLPAPER)
        loadPhotoWallpaper(app)
        val legacyNight = p.getBoolean("night_light", false)
        nightLightMode.value = p.getInt("night_light_mode", if (legacyNight) 2 else 0).coerceIn(0, 2)
        refreshNightLightSchedule()
        brightness.value = p.getFloat("brightness", 1f).coerceIn(0.35f, 1f)
        autoHideTaskbar.value = p.getBoolean("auto_hide_taskbar", false)
        iconSize.value = p.getInt("icon_size", 1).coerceIn(0, 2)
        doNotDisturb.value = p.getBoolean("do_not_disturb", false)
        lockIdleMinutes.value = p.getInt("lock_idle_minutes", 0)
        displayScale.value = p.getFloat("display_scale", 1f).coerceIn(0.75f, 1.75f)
        highRefreshRate.value = p.getBoolean("high_refresh_rate", false)
        windowImeEnabled.value = p.getBoolean("window_ime_enabled", false)
        mouseAsTouchEnabled.value = p.getBoolean("mouse_as_touch", true)
        taskbarCentered.value = p.getBoolean("taskbar_centered", true)
        stickyNoteOpen.value = p.getBoolean("sticky_note_open", false)
        stickyNoteText.value = p.getString("sticky_note_text", "") ?: ""
        val recentsRaw = p.getString("recent_packages", "") ?: ""
        recentPackages.value = recentsRaw.split('|').filter { it.isNotBlank() }
        presets.value = decodePresets(p.getString("workspace_presets", null))
    }

    fun toggleStickyNote() {
        val next = !stickyNoteOpen.value
        stickyNoteOpen.value = next
        prefs?.edit()?.putBoolean("sticky_note_open", next)?.apply()
    }

    fun setStickyNoteText(text: String) {
        stickyNoteText.value = text
        prefs?.edit()?.putString("sticky_note_text", text)?.apply()
    }

    fun toggleOverlay(flag: kotlinx.coroutines.flow.MutableStateFlow<Boolean>) {
        val next = !flag.value
        closeOverlays()
        flag.value = next
    }

    fun openSettings(pane: String? = null) {
        settingsInitialPane.value = pane
        closeOverlays()
        settingsOpen.value = true
    }

    /** Meta + [keyCode] (hardware keyboard on the desktop, or a laptop's keyboard in the browser). */
    /** Keys [metaShortcut] acts on; Ctrl+Alt+one of these stands in for Win+key. */
    val shortcutKeys = setOf(
        KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_SLASH, KeyEvent.KEYCODE_V, KeyEvent.KEYCODE_L, KeyEvent.KEYCODE_S,
        KeyEvent.KEYCODE_R, KeyEvent.KEYCODE_D, KeyEvent.KEYCODE_TAB, KeyEvent.KEYCODE_DPAD_UP,
        KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
    )

    /**
     * Ctrl+Alt+key (Win stand-in: Android 14+ keeps Win and Alt+Tab for the phone), Alt+F4, and
     * Alt+Esc / Alt+` / Alt+Tab. Called by the desktop and by the phone app before it forwards a key,
     * so shortcuts do not depend on the key reaching the desktop. Returns true when the key is consumed.
     */
    fun handleShortcutKey(event: KeyEvent): Boolean {
        if (lockOpen.value) return false
        val code = event.keyCode
        // Act once per press: a held Alt+F4 would otherwise close every window on key repeat.
        val first = event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0
        if (event.isCtrlPressed && event.isAltPressed && (code == KeyEvent.KEYCODE_A || code in shortcutKeys)) {
            if (first) {
                if (code == KeyEvent.KEYCODE_A) drawerOpen.value = !drawerOpen.value
                else metaShortcut(code, shift = event.isShiftPressed)
            }
            return true
        }
        if (!event.isAltPressed || event.isMetaPressed) return false
        when (code) {
            KeyEvent.KEYCODE_F4 -> if (first) topWindow()?.let { close(it.id) }
            KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_GRAVE, KeyEvent.KEYCODE_TAB -> if (first) cycle()
            else -> return false
        }
        return true
    }

    fun metaShortcut(keyCode: Int, shift: Boolean, ctrl: Boolean = false) {
        val top = topWindow()
        when (keyCode) {
            KeyEvent.KEYCODE_SPACE -> toggleOverlay(spotlightOpen)
            KeyEvent.KEYCODE_SLASH -> toggleOverlay(shortcutsOpen)
            KeyEvent.KEYCODE_V -> if (shift) toggleOverlay(clipboardOpen)
            KeyEvent.KEYCODE_L -> lockDesktop()
            KeyEvent.KEYCODE_S -> if (shift) ScreenCapture.screenshot()
            KeyEvent.KEYCODE_R -> if (shift) ScreenCapture.toggleRecording()
            KeyEvent.KEYCODE_D -> minimizeAll()
            KeyEvent.KEYCODE_TAB -> cycle()
            KeyEvent.KEYCODE_DPAD_UP -> top?.let { snap(it.id, Snap.Top) }
            // Like Win+Down: a maximized or snapped window is restored first, then minimized.
            KeyEvent.KEYCODE_DPAD_DOWN -> top?.let { if (it.restoreBounds != null) toggleMaximize(it.id) else minimize(it.id) }
            KeyEvent.KEYCODE_DPAD_LEFT -> top?.let { snap(it.id, Snap.Left) }
            KeyEvent.KEYCODE_DPAD_RIGHT -> top?.let { snap(it.id, Snap.Right) }
        }
    }

    fun visibleWindows(list: List<AppWindow> = _windows.value): List<AppWindow> = list

    private fun str(resId: Int, vararg args: Any): String =
        appContext?.getString(resId, *args) ?: args.firstOrNull()?.toString().orEmpty()

    fun appDpiScale(pkg: String): Float =
        prefs?.getFloat("dpi_$pkg", 1f)?.coerceIn(0.5f, 1.5f) ?: 1f

    private fun windowDpiFor(pkg: String): Int =
        (WINDOW_DPI * appDpiScale(pkg)).toInt().coerceIn(80, 360)

    private fun computeBufferSpec(width: Int, height: Int, pkg: String): Triple<Int, Int, Int> {
        val baseDpi = windowDpiFor(pkg)
        val phoneDpi = android.content.res.Resources.getSystem().displayMetrics.densityDpi.coerceIn(160, 640)
        val desiredScale = (phoneDpi.toFloat() / baseDpi.toFloat()).coerceIn(1f, 3f)
        val visibleCount = visibleWindows().count { !it.minimized }.coerceAtLeast(1)
        val maxDim = 1920f
        val maxPixels = if (visibleCount >= 3) 1280f * 720f else 1920f * 1080f
        val dimCap = minOf(maxDim / width.coerceAtLeast(1), maxDim / height.coerceAtLeast(1))
        val areaCap = kotlin.math.sqrt(maxPixels / (width.toFloat() * height.toFloat()).coerceAtLeast(1f))
        val renderScale = minOf(desiredScale, dimCap, areaCap).coerceAtLeast(1f)
        val bw = even((width * renderScale).toInt().coerceAtLeast(width))
        val bh = even((height * renderScale).toInt().coerceAtLeast(height))
        val bufDpi = (baseDpi * renderScale).toInt().coerceIn(80, 560)
        return Triple(bw, bh, bufDpi)
    }

    fun setAppDpiScale(windowId: Int, scale: Float) {
        val window = find(windowId) ?: return
        val s = scale.coerceIn(0.5f, 1.5f)
        prefs?.edit()?.putFloat("dpi_${window.app.component.packageName}", s)?.apply()
        commitResize(windowId)
        showToast("${window.app.label}: ${(s * 100).toInt()}%")
    }

    fun saveCurrentPreset(rawName: String) {
        val visible = visibleWindows()
        if (visible.isEmpty()) return
        val existing = presets.value
        val name = rawName.trim().ifEmpty { str(R.string.desk_layout_default_name, existing.size + 1) }
        val specs = visible.map { w ->
            LayoutWindowSpec(w.app.component.packageName, w.x, w.y, w.width, w.height)
        }
        val next = (listOf(WorkspacePreset(name, specs)) +
            existing.filterNot { it.name.equals(name, ignoreCase = true) }).take(8)
        presets.value = next
        savePresets(next)
        showToast(name)
    }

    fun deletePreset(name: String) {
        val next = presets.value.filterNot { it.name == name }
        presets.value = next
        savePresets(next)
    }

    fun applyPreset(context: Context, name: String) {
        val preset = presets.value.firstOrNull { it.name == name } ?: return
        val apps = AppRepository(context).launchableApps().associateBy { it.component.packageName }
        val maxW = desktopWidth.coerceAtLeast(MIN_WIDTH)
        val maxH = (workAreaHeight - TITLE_BAR).coerceAtLeast(MIN_HEIGHT)
        preset.windows.forEach { spec ->
            val app = apps[spec.pkg] ?: return@forEach
            val w = even(spec.w.coerceIn(MIN_WIDTH, maxW))
            val h = even(spec.h.coerceIn(MIN_HEIGHT, maxH))
            val x = spec.x.coerceIn(0, (desktopWidth - w).coerceAtLeast(0))
            val y = spec.y.coerceIn(0, (maxH - h).coerceAtLeast(0))
            val existing = _windows.value.firstOrNull { it.app.component.packageName == spec.pkg }
            if (existing != null) {
                update(existing.id) {
                    it.copy(x = x, y = y, width = w, height = h, minimized = false, restoreBounds = null)
                }
                focus(existing.id)
                commitResize(existing.id)
            } else {
                prefs?.edit()?.putString("bounds_${spec.pkg}", "$x,$y,$w,$h")?.apply()
                open(app)
            }
        }
    }

    /** All saved layouts as JSON for sharing; [importPresets] reads it back. */
    fun exportPresets(): String =
        org.json.JSONObject().put("olyvexisLayouts", 1).put("presets", encodePresets(presets.value)).toString()

    /**
     * Adds the layouts in [raw] (from [exportPresets]), replacing ones with the same name and keeping the newest 8.
     * Returns how many were imported, or -1 if [raw] is not an Olyvexis layout export.
     */
    fun importPresets(raw: String): Int {
        val obj = runCatching { org.json.JSONObject(raw) }.getOrNull()
        val arr = obj?.takeIf { it.optInt("olyvexisLayouts") == 1 }?.optJSONArray("presets") ?: return -1
        val imported = decodePresets(arr.toString())
        if (imported.isEmpty()) return -1
        val names = imported.map { it.name.lowercase() }.toSet()
        val next = (imported + presets.value.filterNot { it.name.lowercase() in names }).take(8)
        presets.value = next
        savePresets(next)
        return imported.size
    }

    private fun savePresets(list: List<WorkspacePreset>) {
        prefs?.edit()?.putString("workspace_presets", encodePresets(list).toString())?.apply()
    }

    private fun encodePresets(list: List<WorkspacePreset>): org.json.JSONArray {
        val arr = org.json.JSONArray()
        list.forEach { preset ->
            val wins = org.json.JSONArray()
            preset.windows.forEach { w ->
                wins.put(
                    org.json.JSONObject()
                        .put("pkg", w.pkg)
                        .put("x", w.x)
                        .put("y", w.y)
                        .put("w", w.w)
                        .put("h", w.h),
                )
            }
            arr.put(org.json.JSONObject().put("name", preset.name).put("windows", wins))
        }
        return arr
    }

    private fun decodePresets(raw: String?): List<WorkspacePreset> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = org.json.JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val name = obj.optString("name").takeIf { it.isNotBlank() } ?: continue
                    val winsArr = obj.optJSONArray("windows") ?: continue
                    val specs = buildList {
                        for (j in 0 until winsArr.length()) {
                            val w = winsArr.optJSONObject(j) ?: continue
                            val pkg = w.optString("pkg").takeIf { it.isNotBlank() } ?: continue
                            add(LayoutWindowSpec(pkg, w.optInt("x"), w.optInt("y"), w.optInt("w"), w.optInt("h")))
                        }
                    }
                    if (specs.isNotEmpty()) add(WorkspacePreset(name, specs))
                }
            }
        }.getOrDefault(emptyList())
    }

    fun lockDesktop() {
        closeOverlays()
        imeBridgeOpen.value = false
        lockOpen.value = true
    }

    fun toggleImeBridge() {
        val next = !imeBridgeOpen.value
        if (next) {
            closeOverlays()
            val deskDisplayId = ScreenCapture.desktopDisplayId
            if (deskDisplayId > 0) {
                scope.launch(Dispatchers.IO) {
                    runCatching { ShizukuManager.runCommand(ShellCommands.displayImePolicy(deskDisplayId, "local")) }
                        .onFailure { Log.w(TAG, "Failed to set local IME policy for display $deskDisplayId", it) }
                }
            }
        }
        imeBridgeOpen.value = next
    }

    fun setWindowImeEnabled(enabled: Boolean) {
        windowImeEnabled.value = enabled
        prefs?.edit()?.putBoolean("window_ime_enabled", enabled)?.apply()
        val displayIds = _windows.value.mapNotNull { it.displayId }
        val policy = if (enabled) "local" else "fallback-display"
        val ctx = appContext
        scope.launch(Dispatchers.IO) {
            for (displayId in displayIds) {
                runCatching { ShizukuManager.runCommand(ShellCommands.displayImePolicy(displayId, policy)) }
                    .onFailure { Log.w(TAG, "Failed to update window IME policy for display $displayId", it) }
            }
            if (ctx != null) {
                runCatching { CableSession.syncShowImeWithHardKeyboard(ctx, enabled) }
                    .onFailure { Log.w(TAG, "Failed to sync hard-keyboard IME setting", it) }
            }
        }
    }

    fun setMouseAsTouchEnabled(enabled: Boolean) {
        mouseAsTouch.reset()
        mouseAsTouchEnabled.value = enabled
        prefs?.edit()?.putBoolean("mouse_as_touch", enabled)?.apply()
    }

    fun toggleAutoHideTaskbar() {
        val oldBottom = workAreaHeight
        val next = !autoHideTaskbar.value
        autoHideTaskbar.value = next
        prefs?.edit()?.putBoolean("auto_hide_taskbar", next)?.apply()
        // Maximized and snapped windows that reach the work area bottom follow it.
        val delta = workAreaHeight - oldBottom
        val changed = _windows.value.filter {
            it.restoreBounds != null && it.y + it.height + TITLE_BAR == oldBottom
        }.map { it.id }
        _windows.update { list ->
            list.map { if (it.id in changed) it.copy(height = (it.height + delta).coerceAtLeast(MIN_HEIGHT)) else it }
        }
        changed.forEach(::commitResize)
    }

    fun setTaskbarCentered(centered: Boolean) {
        taskbarCentered.value = centered
        prefs?.edit()?.putBoolean("taskbar_centered", centered)?.apply()
    }

    fun exitDesktop() {
        closeOverlays()
        imeBridgeOpen.value = false
        val ctx = appContext
        val streamActive = StreamSession.state.value !is StreamState.Idle
        val cableActive = CableSession.state.value !is CableState.Idle
        if (streamActive) {
            StreamSession.stopAsync()
            finishRequests.value += 1
        } else if (cableActive && ctx != null) {
            scope.launch {
                runCatching { CableSession.stop(ctx) }
                    .onFailure {
                        Log.w(TAG, "Failed to stop CableSession on exit", it)
                        closeAll()
                        finishRequests.value += 1
                    }
            }
        } else {
            closeAll()
            finishRequests.value += 1
        }
    }

    private var mutedVolumeBefore: Float? = null

    fun readMediaVolume(context: Context): Float = runCatching {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? android.media.AudioManager ?: return@runCatching 1f
        val max = am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC).toFloat() / max.toFloat()
    }.getOrDefault(1f)

    fun setMediaVolume(context: Context, fraction: Float) {
        val clamped = fraction.coerceIn(0f, 1f)
        if (clamped > 0.01f) mutedVolumeBefore = null
        runCatching {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? android.media.AudioManager ?: return@runCatching
            val max = am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            am.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, (clamped * max).toInt().coerceIn(0, max), 0)
        }.onFailure { Log.w(TAG, "Failed to set media volume", it) }
    }

    fun toggleMute(context: Context): Float {
        val current = readMediaVolume(context)
        val next = if (current <= 0.01f) {
            (mutedVolumeBefore ?: 0.5f).also { mutedVolumeBefore = null }
        } else {
            mutedVolumeBefore = current
            0f
        }
        setMediaVolume(context, next)
        return next
    }

    fun hasOpenOverlay(): Boolean =
        drawerOpen.value || spotlightOpen.value || shortcutsOpen.value || settingsOpen.value ||
            clipboardOpen.value || contextMenu.value != null || quickPanelOpen.value ||
            calendarPanelOpen.value

    fun closeOverlays() {
        drawerOpen.value = false
        spotlightOpen.value = false
        shortcutsOpen.value = false
        settingsOpen.value = false
        clipboardOpen.value = false
        quickPanelOpen.value = false
        calendarPanelOpen.value = false
        contextMenu.value = null
    }

    /** Open Android System Settings in a desktop window. */
    fun openAndroidSettings(context: Context) {
        val apps = AppRepository(context).launchableApps()
        val settingsApp = apps.firstOrNull { it.component.packageName == "com.android.settings" }
        if (settingsApp != null) {
            open(settingsApp)
        } else {
            showToast(context.getString(R.string.desk_win_error, context.getString(R.string.desk_quick_android_settings)))
        }
    }

    /** [wallpaper] value for the user's own photo (iDesk: wallpaper from Photos). */
    const val WALLPAPER_PHOTO = -2
    private const val PHOTO_FILE = "wallpaper.jpg"
    val photoWallpaper = MutableStateFlow<android.graphics.Bitmap?>(null)
    /**
     * Opens the photo picker; set by MainActivity so it shows on the phone. On the desktop's display it would
     * cover the desktop, hide the cursor drawn under it and offer no way to close it.
     */
    @Volatile var wallpaperPicker: (() -> Unit)? = null

    fun pickWallpaperPhoto() {
        val picker = wallpaperPicker ?: return showToast(str(R.string.wallpaper_open_phone_app))
        picker()
        showToast(str(R.string.wallpaper_pick_on_phone))
    }

    private fun loadPhotoWallpaper(context: Context) {
        val app = context.applicationContext
        scope.launch(Dispatchers.IO) {
            val file = java.io.File(app.filesDir, PHOTO_FILE)
            val bmp = if (file.exists()) android.graphics.BitmapFactory.decodeFile(file.path) else null
            photoWallpaper.value = bmp
            if (bmp == null && wallpaper.value == WALLPAPER_PHOTO) {
                wallpaper.value = DEFAULT_WALLPAPER
            }
        }
    }

    /** Saves the picked photo, scaled to the desktop, and makes it the wallpaper. */
    fun setPhotoWallpaper(context: Context, uri: android.net.Uri) {
        val app = context.applicationContext
        scope.launch(Dispatchers.IO) {
            val bitmap = runCatching {
                val source = android.graphics.ImageDecoder.createSource(app.contentResolver, uri)
                android.graphics.ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    val scale = maxOf(desktopWidth.toFloat() / info.size.width, desktopHeight.toFloat() / info.size.height).coerceAtMost(1f)
                    decoder.setTargetSize((info.size.width * scale).toInt().coerceAtLeast(1), (info.size.height * scale).toInt().coerceAtLeast(1))
                    decoder.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
                }
            }.getOrNull()
            if (bitmap == null) {
                launch(Dispatchers.Main) { showToast(app.getString(R.string.wallpaper_photo_failed)) }
                return@launch
            }
            java.io.File(app.filesDir, PHOTO_FILE).outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 92, it) }
            launch(Dispatchers.Main) {
                photoWallpaper.value = bitmap
                setWallpaper(WALLPAPER_PHOTO)
            }
        }
    }

    fun setWallpaper(index: Int) {
        wallpaper.value = index
        prefs?.edit()?.putInt("wallpaper", index)?.apply()
    }

    fun resetWallpaper() = setWallpaper(DEFAULT_WALLPAPER)

    fun toggleNightLight() {
        setNightLightMode(if (nightLight.value) 0 else 2)
    }

    fun setNightLightMode(mode: Int) {
        val m = mode.coerceIn(0, 2)
        nightLightMode.value = m
        prefs?.edit()?.putInt("night_light_mode", m)?.apply()
        refreshNightLightSchedule()
    }

    fun refreshNightLightSchedule() {
        val active = when (nightLightMode.value) {
            1 -> {
                val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
                hour >= 21 || hour < 7
            }
            2 -> true
            else -> false
        }
        nightLight.value = active
        prefs?.edit()?.putBoolean("night_light", active)?.apply()
    }

    fun setIconSize(size: Int) {
        val s = size.coerceIn(0, 2)
        iconSize.value = s
        prefs?.edit()?.putInt("icon_size", s)?.apply()
    }

    fun toggleDoNotDisturb() {
        val next = !doNotDisturb.value
        doNotDisturb.value = next
        prefs?.edit()?.putBoolean("do_not_disturb", next)?.apply()
        if (next) toastMessage.value = null
    }

    fun setLockIdleMinutes(minutes: Int) {
        val m = minutes.coerceAtLeast(0)
        lockIdleMinutes.value = m
        lastInteractionMs = System.currentTimeMillis()
        prefs?.edit()?.putInt("lock_idle_minutes", m)?.apply()
    }

    fun setDisplayScale(value: Float) {
        val s = value.coerceIn(0.75f, 1.75f)
        displayScale.value = s
        prefs?.edit()?.putFloat("display_scale", s)?.apply()
        resyncAllWindowDisplays()
    }

    fun setHighRefreshRate(enabled: Boolean) {
        highRefreshRate.value = enabled
        prefs?.edit()?.putBoolean("high_refresh_rate", enabled)?.apply()
    }

    fun setBrightness(value: Float) {
        val v = value.coerceIn(0.35f, 1f)
        brightness.value = v
        prefs?.edit()?.putFloat("brightness", v)?.apply()
    }

    fun showToast(message: String) {
        if (doNotDisturb.value) return
        toastMessage.value = message
        toastJob?.cancel()
        toastJob = scope.launch {
            delay(2_200)
            toastMessage.value = null
        }
    }

    /**
     * Launch or focus an app: brings an existing window to front, or opens a new window
     * restoring its last saved position and size.
     */
    fun open(app: LaunchableApp) {
        val pkg = app.component.packageName
        recordRecent(pkg)
        quickPanelOpen.value = false
        calendarPanelOpen.value = false
        contextMenu.value = null

        val existing = _windows.value.firstOrNull { it.app.component.packageName == pkg }
        if (existing != null) {
            focus(existing.id)
            return
        }

        if (_windows.value.size >= MAX_WINDOWS) {
            showToast(str(R.string.desk_max_windows, MAX_WINDOWS))
            return
        }

        val saved = loadBounds(pkg)
        _windows.update { list ->
            val n = list.size
            val maxW = desktopWidth.coerceAtLeast(MIN_WIDTH)
            val maxH = (workAreaHeight - TITLE_BAR).coerceAtLeast(MIN_HEIGHT)
            val defaultW = (desktopWidth * 0.56).toInt().coerceIn(MIN_WIDTH, maxW)
            val defaultH = (workAreaHeight * 0.68).toInt().coerceIn(MIN_HEIGHT, maxH)
            val w = even((saved?.getOrNull(2) ?: defaultW).coerceIn(MIN_WIDTH, maxW))
            val h = even((saved?.getOrNull(3) ?: defaultH).coerceIn(MIN_HEIGHT, maxH))
            val x = (saved?.getOrNull(0) ?: (44 + 34 * n)).coerceIn(0, (desktopWidth - w).coerceAtLeast(0))
            val y = (saved?.getOrNull(1) ?: (28 + 30 * n)).coerceIn(0, (workAreaHeight - h - TITLE_BAR).coerceAtLeast(0))
            list + AppWindow(ids.getAndIncrement(), app, x, y, w, h, z = topZ(list) + 1)
        }
    }

    private fun recordRecent(pkg: String) {
        val updated = (listOf(pkg) + recentPackages.value.filterNot { it == pkg }).take(8)
        recentPackages.value = updated
        prefs?.edit()?.putString("recent_packages", updated.joinToString("|"))?.apply()
    }

    private fun saveBounds(window: AppWindow) {
        if (window.restoreBounds != null) return
        prefs?.edit()?.putString(
            "bounds_${window.app.component.packageName}",
            "${window.x},${window.y},${window.width},${window.height}",
        )?.apply()
    }

    private fun loadBounds(pkg: String): List<Int>? {
        val raw = prefs?.getString("bounds_$pkg", null) ?: return null
        val parts = raw.split(',').mapNotNull { it.toIntOrNull() }
        return if (parts.size == 4) parts else null
    }

    fun attachSurface(windowId: Int, surface: Surface) {
        scope.launch {
            val window = find(windowId) ?: return@launch
            try {
                val existing = displays[windowId]
                if (existing != null) {
                    existing.setSurface(surface)
                    return@launch
                }
                val vd = VirtualDisplayController()
                displays[windowId] = vd
                val (bw, bh, dpi) = computeBufferSpec(window.width, window.height, window.app.component.packageName)
                val (displayId, _) = vd.attach(bw, bh, dpi, surface)
                if (displays[windowId] !== vd) {
                    vd.release()
                    return@launch
                }
                update(windowId) { it.copy(displayId = displayId, bufferWidth = bw, bufferHeight = bh, error = null) }
                if (windowImeEnabled.value) {
                    scope.launch(Dispatchers.IO) {
                        runCatching { ShizukuManager.runCommand(ShellCommands.displayImePolicy(displayId, "local")) }
                    }
                }
                val r = withFocusTransition { vd.launchInWindow(window.app.component) }
                if (!r.isSuccess || r.stdout.contains("Error")) {
                    update(windowId) { it.copy(error = (r.stdout + "\n" + r.stderr).trim()) }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Could not open a window for ${window.app.label}", e)
                update(windowId) { it.copy(error = e.message ?: e.toString()) }
            }
        }
    }

    fun retryLaunch(windowId: Int) {
        val window = find(windowId) ?: return
        val vd = displays[windowId] ?: return
        update(windowId) { it.copy(error = null) }
        scope.launch {
            try {
                val r = withFocusTransition { vd.launchInWindow(window.app.component) }
                if (!r.isSuccess || r.stdout.contains("Error")) {
                    update(windowId) { it.copy(error = (r.stdout + "\n" + r.stderr).trim()) }
                }
            } catch (e: Exception) {
                update(windowId) { it.copy(error = e.message ?: e.toString()) }
            }
        }
    }

    /**
     * Force-stop an app that was cached at phone DPI, sync its virtual display to the exact
     * window buffer dimensions and desktop DPI, and relaunch it cleanly.
     */
    fun restartInWindow(windowId: Int) {
        val window = find(windowId) ?: return
        val vd = displays[windowId] ?: return
        val (bw, bh, dpi) = computeBufferSpec(window.width, window.height, window.app.component.packageName)
        update(windowId) { it.copy(bufferWidth = bw, bufferHeight = bh, error = null) }
        scope.launch {
            try {
                val qPkg = "'${window.app.component.packageName.replace("'", "'\\''")}'"
                ShizukuManager.runCommand("am force-stop $qPkg")
                vd.resize(bw, bh, dpi)
                val r = withFocusTransition { vd.launchInWindow(window.app.component) }
                if (!r.isSuccess || r.stdout.contains("Error")) {
                    update(windowId) { it.copy(error = (r.stdout + "\n" + r.stderr).trim()) }
                }
            } catch (e: Exception) {
                update(windowId) { it.copy(error = e.message ?: e.toString()) }
            }
        }
    }

    fun detachSurface(windowId: Int) {
        scope.launch { runCatching { displays[windowId]?.setSurface(null) } }
    }

    fun focus(windowId: Int) {
        _windows.update { list ->
            val top = topZ(list)
            list.map {
                if (it.id == windowId && (it.z != top || it.minimized)) {
                    it.copy(z = top + 1, minimized = false)
                } else {
                    it
                }
            }
        }
    }

    fun toggleKeepOnTop(windowId: Int) {
        update(windowId) { it.copy(keepOnTop = !it.keepOnTop) }
        val pinned = find(windowId)?.keepOnTop == true
        showToast(str(if (pinned) R.string.desk_pinned_on_top else R.string.desk_unpinned))
    }

    fun move(windowId: Int, dx: Int, dy: Int) = update(windowId) {
        val minX = -it.width + 80
        val maxX = (desktopWidth - 80).coerceAtLeast(minX)
        val maxY = (workAreaHeight - TITLE_BAR).coerceAtLeast(0)
        it.copy(
            restoreBounds = null,
            x = (it.x + dx).coerceIn(minX, maxX),
            y = (it.y + dy).coerceIn(0, maxY),
        )
    }

    fun commitMove(windowId: Int) {
        find(windowId)?.let(::saveBounds)
    }

    fun resizeFrame(windowId: Int, dw: Int, dh: Int) = update(windowId) {
        val maxW = desktopWidth.coerceAtLeast(MIN_WIDTH)
        val maxH = (workAreaHeight - TITLE_BAR).coerceAtLeast(MIN_HEIGHT)
        it.copy(
            restoreBounds = null,
            width = (it.width + dw).coerceIn(MIN_WIDTH, maxW),
            height = (it.height + dh).coerceIn(MIN_HEIGHT, maxH),
        )
    }

    fun commitResize(windowId: Int) {
        val window = find(windowId) ?: return
        saveBounds(window)
        val (bw, bh, dpi) = computeBufferSpec(window.width, window.height, window.app.component.packageName)
        update(windowId) { it.copy(bufferWidth = bw, bufferHeight = bh) }
        scope.launch {
            runCatching { displays[windowId]?.resize(bw, bh, dpi) }
                .onFailure { Log.w(TAG, "Could not resize", it) }
        }
    }

    fun resyncAllWindowDisplays() {
        _windows.value.forEach { if (it.displayId != null) commitResize(it.id) }
    }

    fun onDesktopResized(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        if (width == desktopWidth && height == desktopHeight) return
        desktopWidth = width
        desktopHeight = height
        val maxH = (workAreaHeight - TITLE_BAR).coerceAtLeast(MIN_HEIGHT)
        val changed = mutableListOf<Int>()
        _windows.update { list ->
            list.map { w ->
                val updated = if (w.restoreBounds != null) {
                    w.copy(x = 0, y = 0, width = even(width), height = even(maxH))
                } else {
                    val nw = even(w.width.coerceIn(MIN_WIDTH, width.coerceAtLeast(MIN_WIDTH)))
                    val nh = even(w.height.coerceIn(MIN_HEIGHT, maxH))
                    val nx = w.x.coerceIn(0, (width - nw).coerceAtLeast(0))
                    val ny = w.y.coerceIn(0, (maxH - nh).coerceAtLeast(0))
                    w.copy(x = nx, y = ny, width = nw, height = nh)
                }
                if ((updated.width != w.width || updated.height != w.height) && updated.displayId != null) {
                    changed += updated.id
                }
                updated
            }
        }
        changed.forEach { commitResize(it) }
    }

    /** Toggle between a 9:16 portrait phone ratio and desktop landscape ratio for portrait-locked apps. */
    fun togglePhoneAspect(windowId: Int) {
        val window = find(windowId) ?: return
        val maxW = desktopWidth.coerceAtLeast(MIN_WIDTH)
        val maxH = (workAreaHeight - TITLE_BAR).coerceAtLeast(MIN_HEIGHT)
        val (targetW, targetH) = if (window.width >= window.height) {
            val h = even((maxH * 0.90f).toInt().coerceIn(MIN_HEIGHT, maxH))
            val w = even((h * 9 / 16).coerceIn(MIN_WIDTH, maxW))
            w to h
        } else {
            val w = even((desktopWidth * 0.56f).toInt().coerceIn(MIN_WIDTH, maxW))
            val h = even((workAreaHeight * 0.68f).toInt().coerceIn(MIN_HEIGHT, maxH))
            w to h
        }
        val nx = (window.x + (window.width - targetW) / 2).coerceIn(0, (desktopWidth - targetW).coerceAtLeast(0))
        val ny = window.y.coerceIn(0, (maxH - targetH).coerceAtLeast(0))
        update(windowId) {
            it.copy(x = nx, y = ny, width = targetW, height = targetH, restoreBounds = null)
        }
        focus(windowId)
        commitResize(windowId)
    }

    fun minimize(windowId: Int) = update(windowId) { it.copy(minimized = true) }

    fun toggleMaximize(windowId: Int) {
        update(windowId) {
            val restore = it.restoreBounds
            if (restore != null) {
                it.copy(x = restore[0], y = restore[1], width = restore[2], height = restore[3], restoreBounds = null)
            } else {
                it.copy(
                    x = 0, y = 0,
                    width = desktopWidth.coerceAtLeast(MIN_WIDTH),
                    height = (workAreaHeight - TITLE_BAR).coerceAtLeast(MIN_HEIGHT),
                    restoreBounds = listOf(it.x, it.y, it.width, it.height),
                )
            }
        }
        focus(windowId)
        commitResize(windowId)
    }

    enum class Snap { Left, Right, LeftWide, RightNarrow, LeftThird, CenterThird, RightThird, Top, TopLeft, TopRight, BottomLeft, BottomRight }

    fun snap(windowId: Int, side: Snap) {
        snapPreview.value = null
        if (side == Snap.Top) {
            if (find(windowId)?.restoreBounds == null) toggleMaximize(windowId)
            return
        }
        val halfW = desktopWidth / 2
        val wideW = desktopWidth * 3 / 5
        val availH = workAreaHeight
        val halfH = availH / 2
        val (nx, ny, nw, nh) = when (side) {
            Snap.Left -> listOf(0, 0, halfW, availH - TITLE_BAR)
            Snap.Right -> listOf(halfW, 0, desktopWidth - halfW, availH - TITLE_BAR)
            Snap.LeftWide -> listOf(0, 0, wideW, availH - TITLE_BAR)
            Snap.RightNarrow -> listOf(wideW, 0, desktopWidth - wideW, availH - TITLE_BAR)
            Snap.LeftThird -> listOf(0, 0, desktopWidth / 3, availH - TITLE_BAR)
            Snap.CenterThird -> listOf(desktopWidth / 3, 0, desktopWidth / 3, availH - TITLE_BAR)
            Snap.RightThird -> listOf(desktopWidth * 2 / 3, 0, desktopWidth - desktopWidth * 2 / 3, availH - TITLE_BAR)
            Snap.TopLeft -> listOf(0, 0, halfW, halfH - TITLE_BAR)
            Snap.TopRight -> listOf(halfW, 0, desktopWidth - halfW, halfH - TITLE_BAR)
            Snap.BottomLeft -> listOf(0, halfH, halfW, availH - halfH - TITLE_BAR)
            Snap.BottomRight -> listOf(halfW, halfH, desktopWidth - halfW, availH - halfH - TITLE_BAR)
            Snap.Top -> return
        }
        update(windowId) {
            it.copy(
                x = nx,
                y = ny,
                width = nw.coerceAtLeast(MIN_WIDTH),
                height = nh.coerceAtLeast(MIN_HEIGHT),
                restoreBounds = it.restoreBounds ?: listOf(it.x, it.y, it.width, it.height),
            )
        }
        focus(windowId)
        commitResize(windowId)
    }

    fun resizeFromLeft(windowId: Int, dx: Int, dh: Int) = update(windowId) {
        val maxW = desktopWidth.coerceAtLeast(MIN_WIDTH)
        val maxH = (workAreaHeight - TITLE_BAR).coerceAtLeast(MIN_HEIGHT)
        val newWidth = (it.width - dx).coerceIn(MIN_WIDTH, maxW)
        it.copy(
            x = it.x + (it.width - newWidth),
            width = newWidth,
            height = (it.height + dh).coerceIn(MIN_HEIGHT, maxH),
            restoreBounds = null,
        )
    }

    fun minimizeAll() {
        _windows.update { list -> list.map { it.copy(minimized = true) } }
        quickPanelOpen.value = false
        calendarPanelOpen.value = false
    }

    /** Alt+Tab: focus the next window and briefly show the window switcher overlay. */
    fun cycle() {
        val list = visibleWindows()
        if (list.isEmpty()) return
        val bottom = list.minByOrNull { if (it.minimized) Int.MIN_VALUE else it.z } ?: return
        focus(bottom.id)
        if (list.size > 1) {
            switcherActive.value = true
            switcherJob?.cancel()
            switcherJob = scope.launch {
                delay(1_100)
                switcherActive.value = false
            }
        }
    }

    fun toggleFromTaskbar(windowId: Int) {
        val window = find(windowId) ?: return
        val isTop = window.id == topWindow()?.id && !window.minimized
        if (isTop) minimize(windowId) else focus(windowId)
    }

    fun close(windowId: Int) {
        find(windowId)?.let(::saveBounds)
        _windows.update { list -> list.filterNot { it.id == windowId } }
        val vd = displays.remove(windowId) ?: return
        scope.launch { withFocusTransition { vd.release() } }
    }

    fun closeAll() {
        mouseAsTouch.reset()
        _windows.value.forEach { close(it.id) }
        closeOverlays()
        imeBridgeOpen.value = false
    }

    private val mouseAsTouch = dev.kryvanta.olyvexis.input.MouseAsTouch(scope) { displayId, event ->
        enqueue(displayId, event)
    }

    fun usesTouchScroll(): Boolean =
        dev.kryvanta.olyvexis.input.InputCompat.mouseInjectionUnsafe || mouseAsTouchEnabled.value

    private fun injectRefocusTap(
        shell: dev.kryvanta.olyvexis.shizuku.IShellService,
        displayId: Int,
        x: Float,
        y: Float,
    ) {
        val now = android.os.SystemClock.uptimeMillis()
        dev.kryvanta.olyvexis.input.PhysicalMouseInput.markRefocusTouch(now)
        val props = arrayOf(
            MotionEvent.PointerProperties().apply {
                id = 0
                toolType = MotionEvent.TOOL_TYPE_FINGER
            },
        )
        val downCoords = arrayOf(
            MotionEvent.PointerCoords().apply {
                this.x = x
                this.y = y
                pressure = 1f
                size = 1f
            },
        )
        val upCoords = arrayOf(
            MotionEvent.PointerCoords().apply {
                this.x = x
                this.y = y
                pressure = 0f
                size = 1f
            },
        )
        val down = MotionEvent.obtain(
            now, now, MotionEvent.ACTION_DOWN, 1, props, downCoords,
            0, 0, 1f, 1f, 0, 0, android.view.InputDevice.SOURCE_TOUCHSCREEN, 0,
        )
        val up = MotionEvent.obtain(
            now, now + 1, MotionEvent.ACTION_UP, 1, props, upCoords,
            0, 0, 1f, 1f, 0, 0, android.view.InputDevice.SOURCE_TOUCHSCREEN, 0,
        )
        try {
            shell.injectMotionEvent(displayId, down)
            shell.injectMotionEvent(displayId, up)
        } finally {
            down.recycle()
            up.recycle()
        }
    }

    fun requestFocusTask(taskId: Int) {
        if (taskId > 0) inputQueue.trySend(PendingInput.FocusTask(taskId))
    }

    /**
     * Moves display focus back to [displayId] with a clean synthetic finger tap serialized through
     * [inputQueue], consumed in MainActivity so the trackpad never registers a click.
     */
    fun requestRefocusTap(displayId: Int, x: Float, y: Float) {
        inputQueue.trySend(PendingInput.RefocusTap(displayId, x, y))
    }

    private fun maybeRestoreHostFocusAfterInput() {
        val mouse = dev.kryvanta.olyvexis.input.PhysicalMouseInput
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            mouse.isCaptureLocked &&
            mouse.hostTaskId > 0
        ) {
            mouse.requestReclaim()
        }
    }

    fun forwardMotion(windowId: Int, event: MotionEvent) {
        val window = find(windowId) ?: return
        val displayId = window.displayId ?: return
        if (dev.kryvanta.olyvexis.input.PhysicalMouseInput.isCaptureLocked) {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN,
                MotionEvent.ACTION_UP,
                MotionEvent.ACTION_BUTTON_PRESS,
                MotionEvent.ACTION_BUTTON_RELEASE,
                MotionEvent.ACTION_SCROLL,
                -> dev.kryvanta.olyvexis.input.PhysicalMouseInput.markInjectedClick()
            }
        }
        val isMouse = event.isFromSource(android.view.InputDevice.SOURCE_MOUSE) ||
            (event.pointerCount > 0 && event.getToolType(0) == MotionEvent.TOOL_TYPE_MOUSE)
        // A wheel turned into a touch is an ACTION_DOWN, which on Android 13 moves focus to this display and drops
        // pointer capture on every scroll. A mouse ACTION_SCROLL does not move focus, so send that while locked.
        val keepCapture = android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            dev.kryvanta.olyvexis.input.PhysicalMouseInput.isCaptureLocked &&
            event.actionMasked == MotionEvent.ACTION_SCROLL &&
            !dev.kryvanta.olyvexis.input.InputCompat.mouseInjectionUnsafe
        if (usesTouchScroll() && isMouse && !keepCapture) {
            mouseAsTouch.onMouse(displayId, event, window.bufferWidth, window.bufferHeight)
            return
        }
        enqueue(displayId, MotionEvent.obtain(event))
    }

    private class PinchState(val displayId: Int, val cx: Float, val cy: Float, var span: Float, val maxSpan: Float, val downTime: Long)
    private var pinchState: PinchState? = null

    /**
     * Pinch at desktop point ([x], [y]): two synthetic fingers on the window under it, moving apart or together
     * around that point, so any app that zooms with a pinch (browser, maps, photos) zooms there.
     */
    fun pinch(x: Float, y: Float, phase: dev.kryvanta.olyvexis.input.PinchPhase, scale: Float) {
        when (phase) {
            dev.kryvanta.olyvexis.input.PinchPhase.Begin -> {
                pinchState?.let { pinchEvent(it, MotionEvent.ACTION_UP) }
                pinchState = null
                val window = visibleWindows()
                    .filter { !it.minimized && it.displayId != null }
                    .sortedWith(compareByDescending<AppWindow> { it.keepOnTop }.thenByDescending { it.z })
                    .firstOrNull { w ->
                        x >= w.x && x < w.x + w.width && y >= w.y + TITLE_BAR && y < w.y + TITLE_BAR + w.height
                    } ?: return
                val short = minOf(window.bufferWidth, window.bufferHeight).toFloat()
                val scaleX = window.bufferWidth.toFloat() / window.width.coerceAtLeast(1)
                val scaleY = window.bufferHeight.toFloat() / window.height.coerceAtLeast(1)
                val state = PinchState(
                    displayId = window.displayId!!,
                    cx = (x - window.x) * scaleX,
                    cy = (y - window.y - TITLE_BAR) * scaleY,
                    span = short * 0.25f,
                    maxSpan = short * 0.95f,
                    downTime = android.os.SystemClock.uptimeMillis(),
                )
                pinchState = state
                pinchEvent(state, MotionEvent.ACTION_DOWN)
                pinchEvent(state, MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT))
            }
            dev.kryvanta.olyvexis.input.PinchPhase.Change -> {
                val state = pinchState ?: return
                state.span = (state.span * scale).coerceIn(24f, state.maxSpan)
                pinchEvent(state, MotionEvent.ACTION_MOVE)
            }
            dev.kryvanta.olyvexis.input.PinchPhase.End -> {
                val state = pinchState ?: return
                pinchState = null
                pinchEvent(state, MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT))
                pinchEvent(state, MotionEvent.ACTION_UP)
            }
        }
    }

    private fun pinchEvent(state: PinchState, action: Int) {
        val twoFingers = action != MotionEvent.ACTION_DOWN && action != MotionEvent.ACTION_UP
        val count = if (twoFingers) 2 else 1
        val half = state.span / 2f
        val props = Array(count) { i ->
            MotionEvent.PointerProperties().apply { id = i; toolType = MotionEvent.TOOL_TYPE_FINGER }
        }
        val coords = Array(count) { i ->
            MotionEvent.PointerCoords().apply {
                this.x = state.cx + if (i == 0) -half else half
                this.y = state.cy
                pressure = 1f
                size = 1f
            }
        }
        val event = MotionEvent.obtain(
            state.downTime, android.os.SystemClock.uptimeMillis(), action, count, props, coords,
            0, 0, 1f, 1f, 0, 0, android.view.InputDevice.SOURCE_TOUCHSCREEN, 0,
        )
        enqueue(state.displayId, event)
    }

    /** The input loop in init owns [event] from here on and recycles MotionEvents after injecting. */
    private fun enqueue(displayId: Int, event: android.view.InputEvent) {
        touchInteraction()
        val item = when (event) {
            is MotionEvent -> PendingInput.Motion(displayId, event)
            is KeyEvent -> PendingInput.Key(displayId, event)
            else -> return
        }
        inputQueue.trySend(item)
        if (event is MotionEvent) {
            when (event.actionMasked) {
                MotionEvent.ACTION_UP,
                MotionEvent.ACTION_CANCEL,
                MotionEvent.ACTION_BUTTON_RELEASE,
                -> maybeRestoreHostFocusAfterInput()
            }
        }
    }

    /** Taskbar Back button: inject a Back key event into the focused window. */
    fun sendBack(windowId: Int) = sendKeyTap(windowId, KeyEvent.KEYCODE_BACK)

    fun sendKeyTap(windowId: Int, keyCode: Int, metaState: Int = 0) {
        val now = android.os.SystemClock.uptimeMillis()
        forwardKey(windowId, KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0, metaState))
        forwardKey(windowId, KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0, metaState))
    }

    fun forwardText(windowId: Int, text: String) {
        if (text.isEmpty()) return
        val displayId = find(windowId)?.displayId ?: return
        touchInteraction()
        inputQueue.trySend(PendingInput.Text(displayId, text))
    }

    fun forwardKey(windowId: Int, event: KeyEvent) {
        val displayId = find(windowId)?.displayId ?: return
        enqueue(displayId, KeyEvent(event))
    }

    fun topWindow(): AppWindow? {
        return visibleWindows()
            .filter { !it.minimized }
            .maxWithOrNull(compareBy<AppWindow> { it.keepOnTop }.thenBy { it.z })
    }

    private fun find(windowId: Int) = _windows.value.firstOrNull { it.id == windowId }

    private fun topZ(list: List<AppWindow>) = list.maxOfOrNull { it.z } ?: 0

    private fun update(windowId: Int, change: (AppWindow) -> AppWindow) {
        _windows.update { list -> list.map { if (it.id == windowId) change(it) else it } }
    }
}
