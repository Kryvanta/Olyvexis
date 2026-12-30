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
import kotlinx.coroutines.withContext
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
    /** Virtual workspace index (0..3). */
    val workspace: Int = 0,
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

/** Rich desktop notification banner posted by [DesktopNotificationService]. */
data class DesktopNotification(
    val key: String,
    val appLabel: String,
    val title: String,
    val text: String,
    val app: LaunchableApp?,
    val timeLabel: String,
)

/**
 * Olyvexis desktop window manager.
 */
object DesktopController {
    private const val TAG = "Olyvexis/Desktop"
    private const val PREFS = "desktop_prefs"
    private const val TYPING_QUIET_MS = 1_000L
    const val MAX_WINDOWS = 6
    const val WORKSPACE_COUNT = 4

    @Volatile var density = 1f

    val TITLE_BAR get() = (36 * density).toInt()
    val TASKBAR get() = (52 * density).toInt()
    val MIN_WIDTH get() = (340 * density).toInt()
    val MIN_HEIGHT get() = (220 * density).toInt()
    /** Height windows can fill: the whole desktop when the taskbar auto-hides. */
    val workAreaHeight get() = desktopHeight - if (autoHideTaskbar.value) 0 else TASKBAR
    /** Height available to a maximized window: full desktop only when the taskbar is hidden. */
    val maximizedWindowHeight get() = (
        (if (autoHideTaskbar.value || dev.kryvanta.olyvexis.game.GameModeController.enabled.value) desktopHeight else workAreaHeight) - TITLE_BAR
    ).coerceAtLeast(MIN_HEIGHT)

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
    private val parkedDisplaysLock = Any()
    private val parkedDisplays = ArrayDeque<VirtualDisplayController>()
    private val reuseWindowDisplays get() = android.os.Build.VERSION.SDK_INT >= 37
    private var prefs: SharedPreferences? = null
    private var appContext: Context? = null
    private var toastJob: Job? = null
    private var notificationJob: Job? = null
    private var switcherJob: Job? = null

    private val inputQueue = Channel<PendingInput>(Channel.UNLIMITED)

    private val _windows = MutableStateFlow<List<AppWindow>>(emptyList())
    val windows: StateFlow<List<AppWindow>> = _windows.asStateFlow()
    val presets = MutableStateFlow<List<WorkspacePreset>>(emptyList())
    val activeWorkspace = MutableStateFlow(0)
    val missionControlOpen = MutableStateFlow(false)

    val drawerOpen = MutableStateFlow(false)
    val spotlightOpen = MutableStateFlow(false)
    val shortcutsOpen = MutableStateFlow(false)
    val settingsOpen = MutableStateFlow(false)
    val settingsInitialPane = MutableStateFlow<String?>(null)
    val clipboardOpen = MutableStateFlow(false)
    val lockOpen = MutableStateFlow(false)
    val quickPanelOpen = MutableStateFlow(false)
    val imeBridgeOpen = MutableStateFlow(false)
    val taskbarCentered = MutableStateFlow(true)
    val windowImeEnabled = MutableStateFlow(false)
    val mouseAsTouchEnabled = MutableStateFlow(true)
    val contextMenu = MutableStateFlow<DesktopContextMenu?>(null)
    val snapPreview = MutableStateFlow<Snap?>(null)

    /**
     * The desktop text field (IME bridge bar) that has focus, if any. While set, typed keys stay on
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
    /** Temporary taskbar reveal when a maximized window auto-hides the taskbar (toggled via Esc or bottom edge). */
    val taskbarRevealed = MutableStateFlow(false)
    /** 0 = Small, 1 = Medium, 2 = Large. */
    val iconSize = MutableStateFlow(1)
    val doNotDisturb = MutableStateFlow(false)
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

    /** Runs when the current toast is clicked; null for plain toasts. */
    var toastAction: (() -> Unit)? = null
        private set

    /** Rich app notification banner at the top-right corner of the desktop. */
    val notification = MutableStateFlow<DesktopNotification?>(null)

    @Volatile var desktopWidth = 1280
    @Volatile var desktopHeight = 720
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

    @Volatile private var lastKeyMs = 0L

    /** Records a key press, so pointer capture is only reclaimed once typing pauses (see [msUntilTypingQuiet]). */
    fun markTyping() {
        lastKeyMs = android.os.SystemClock.uptimeMillis()
    }

    /** Keep pointer capture reclaim from yanking focus away from the app window while typing on a hardware keyboard. */
    fun msUntilTypingQuiet(): Long {
        if (lastKeyMs == 0L) return 0L
        return (TYPING_QUIET_MS - (android.os.SystemClock.uptimeMillis() - lastKeyMs)).coerceAtLeast(0L)
    }

    internal suspend fun <T> withFocusTransition(block: suspend () -> T): T {
        awaitCaptureRequestSettled()
        activeFocusTransitions.incrementAndGet()
        return try {
            block()
        } finally {
            lastFocusTransitionEndMs = android.os.SystemClock.uptimeMillis()
            activeFocusTransitions.decrementAndGet()
        }
    }

    init {
        scope.launch(Dispatchers.IO) {
            for (item in inputQueue) {
                val changesFocus = when (item) {
                    is PendingInput.Motion -> item.event.actionMasked == MotionEvent.ACTION_DOWN
                    is PendingInput.FocusTask, is PendingInput.RefocusTap -> true
                    // Android 13 moves the target display to the top for every injected key (PhoneWindowManager).
                    is PendingInput.Key, is PendingInput.Text -> true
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
        displayScale.value = p.getFloat("display_scale", 1f).coerceIn(0.75f, 1.75f)
        highRefreshRate.value = p.getBoolean("high_refresh_rate", false)
        windowImeEnabled.value = p.getBoolean("window_ime_enabled", false)
        mouseAsTouchEnabled.value = p.getBoolean("mouse_as_touch", true)
        taskbarCentered.value = p.getBoolean("taskbar_centered", true)
        val recentsRaw = p.getString("recent_packages", "") ?: ""
        recentPackages.value = recentsRaw.split('|').filter { it.isNotBlank() }
        presets.value = decodePresets(p.getString("workspace_presets", null))
        dev.kryvanta.olyvexis.game.GameModeController.init(app)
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
        KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_SLASH, KeyEvent.KEYCODE_V, KeyEvent.KEYCODE_L,
        KeyEvent.KEYCODE_S, KeyEvent.KEYCODE_R, KeyEvent.KEYCODE_D, KeyEvent.KEYCODE_TAB,
        KeyEvent.KEYCODE_W, KeyEvent.KEYCODE_LEFT_BRACKET, KeyEvent.KEYCODE_RIGHT_BRACKET,
        KeyEvent.KEYCODE_1, KeyEvent.KEYCODE_2, KeyEvent.KEYCODE_3, KeyEvent.KEYCODE_4,
        KeyEvent.KEYCODE_DPAD_UP,
        KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
    )

    private val consumedShortcutKeys = ConcurrentHashMap.newKeySet<Int>()

    /**
     * Ctrl+Alt+key (Win stand-in: Android 14+ keeps some Win shortcuts for the phone), Meta+key,
     * Alt+F4, and Alt+Esc / Alt+` / Alt+Tab. Called by ShortcutKeyService, DesktopActivity, and
     * MainActivity before forwarding a key, so shortcuts work regardless of which display has focus.
     * Returns true when the key is consumed.
     */
    fun handleShortcutKey(event: KeyEvent): Boolean {
        val code = event.keyCode
        val down = event.action == KeyEvent.ACTION_DOWN
        // Act once per press: a held Alt+F4 would otherwise close every window on key repeat.
        val first = down && event.repeatCount == 0
        if (lockOpen.value) {
            if (first && (code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_SPACE || code == KeyEvent.KEYCODE_ESCAPE)) {
                lockOpen.value = false
            }
            return true
        }
        if (!down && consumedShortcutKeys.remove(code)) return true
        val matched = when {
            event.isCtrlPressed && event.isAltPressed && (code == KeyEvent.KEYCODE_A || code in shortcutKeys) -> {
                if (first) {
                    if (code == KeyEvent.KEYCODE_A) drawerOpen.value = !drawerOpen.value
                    else metaShortcut(code, shift = event.isShiftPressed)
                }
                true
            }
            event.isMetaPressed && !event.isAltPressed && code in shortcutKeys -> {
                if (first) metaShortcut(code, shift = event.isShiftPressed, ctrl = event.isCtrlPressed)
                true
            }
            event.isAltPressed && !event.isMetaPressed -> when (code) {
                KeyEvent.KEYCODE_F4 -> {
                    if (first) topWindow()?.let { close(it.id) }
                    true
                }
                KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_GRAVE, KeyEvent.KEYCODE_TAB -> {
                    if (first) cycle()
                    true
                }
                else -> false
            }
            else -> false
        }
        if (matched && down) consumedShortcutKeys.add(code)
        return matched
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
            KeyEvent.KEYCODE_W -> toggleOverlay(missionControlOpen)
            KeyEvent.KEYCODE_1 -> switchWorkspace(0)
            KeyEvent.KEYCODE_2 -> switchWorkspace(1)
            KeyEvent.KEYCODE_3 -> switchWorkspace(2)
            KeyEvent.KEYCODE_4 -> switchWorkspace(3)
            KeyEvent.KEYCODE_LEFT_BRACKET -> switchWorkspaceRelative(-1)
            KeyEvent.KEYCODE_RIGHT_BRACKET -> switchWorkspaceRelative(1)
            KeyEvent.KEYCODE_TAB -> if (shift) toggleOverlay(missionControlOpen) else cycle()
            KeyEvent.KEYCODE_DPAD_UP -> top?.let { snap(it.id, Snap.Top) }
            // Like Win+Down: a maximized or snapped window is restored first, then minimized.
            KeyEvent.KEYCODE_DPAD_DOWN -> top?.let { if (it.restoreBounds != null) toggleMaximize(it.id) else minimize(it.id) }
            KeyEvent.KEYCODE_DPAD_LEFT -> if (ctrl || shift) switchWorkspaceRelative(-1) else top?.let { snap(it.id, Snap.Left) }
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (ctrl || shift) switchWorkspaceRelative(1) else top?.let { snap(it.id, Snap.Right) }
        }
    }

    internal fun clampWorkspace(index: Int): Int = DesktopWorkspaces.clamp(index)

    internal fun filterWindowsForWorkspace(list: List<AppWindow>, workspace: Int): List<AppWindow> =
        DesktopWorkspaces.filterForWorkspace(list, workspace)

    fun visibleWindows(list: List<AppWindow> = _windows.value): List<AppWindow> =
        filterWindowsForWorkspace(list, activeWorkspace.value)

    fun switchWorkspace(index: Int) {
        val target = clampWorkspace(index)
        if (target == activeWorkspace.value) return
        closeOverlays()
        activeWorkspace.value = target
        showToast(str(R.string.desk_workspace_label, target + 1))
    }

    fun switchWorkspaceRelative(delta: Int) {
        switchWorkspace(DesktopWorkspaces.step(activeWorkspace.value, delta))
    }

    fun lockDesktop() {
        closeOverlays()
        dismissNotification()
        imeBridgeOpen.value = false
        lockOpen.value = true
    }

    fun moveWindowToWorkspace(windowId: Int, targetWorkspace: Int) {
        val target = clampWorkspace(targetWorkspace)
        val win = find(windowId) ?: return
        if (win.workspace == target) return
        update(windowId) { it.copy(workspace = target, minimized = false) }
        if (target == activeWorkspace.value) focus(windowId)
        showToast(str(R.string.desk_moved_to_workspace, win.app.label, target + 1))
    }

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

    fun appLaunchMaximized(pkg: String): Boolean =
        prefs?.getBoolean("max_$pkg", false) ?: false

    fun toggleAppLaunchMaximized(windowId: Int) {
        val window = find(windowId) ?: return
        val pkg = window.app.component.packageName
        val next = !appLaunchMaximized(pkg)
        prefs?.edit()?.putBoolean("max_$pkg", next)?.apply()
        if (next && window.restoreBounds == null) {
            toggleMaximize(windowId)
        } else if (!next && window.restoreBounds != null) {
            toggleMaximize(windowId)
        }
        showToast(
            str(
                if (next) R.string.desk_app_auto_max_on else R.string.desk_app_auto_max_off,
                window.app.label,
            ),
        )
    }

    fun resetAppProfile(windowId: Int) {
        val window = find(windowId) ?: return
        val pkg = window.app.component.packageName
        prefs?.edit()
            ?.remove("bounds_$pkg")
            ?.remove("dpi_$pkg")
            ?.remove("max_$pkg")
            ?.apply()
        val maxW = desktopWidth.coerceAtLeast(MIN_WIDTH)
        val maxH = (workAreaHeight - TITLE_BAR).coerceAtLeast(MIN_HEIGHT)
        val w = even((desktopWidth * 0.56).toInt().coerceIn(MIN_WIDTH, maxW))
        val h = even((workAreaHeight * 0.68).toInt().coerceIn(MIN_HEIGHT, maxH))
        val x = ((desktopWidth - w) / 2).coerceAtLeast(0)
        val y = ((workAreaHeight - h - TITLE_BAR) / 2).coerceAtLeast(0)
        update(windowId) {
            it.copy(x = x, y = y, width = w, height = h, restoreBounds = null)
        }
        commitResize(windowId)
        showToast(str(R.string.desk_app_profile_reset, window.app.label))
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
        val appCtx = context.applicationContext
        scope.launch {
            val apps = withContext(Dispatchers.IO) {
                AppRepository(appCtx).launchableApps().associateBy { it.component.packageName }
            }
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
        if (!next) taskbarRevealed.value = false
        prefs?.edit()?.putBoolean("auto_hide_taskbar", next)?.apply()
        // Maximized and snapped windows that reach the work area bottom follow it.
        val delta = workAreaHeight - oldBottom
        val changed = _windows.value.filter {
            it.restoreBounds != null && kotlin.math.abs((it.y + it.height + TITLE_BAR) - oldBottom) <= 2
        }.map { it.id }
        _windows.update { list ->
            list.map { if (it.id in changed) it.copy(height = even((it.height + delta).coerceAtLeast(MIN_HEIGHT))) else it }
        }
        changed.forEach(::commitResize)
    }

    fun setTaskbarCentered(centered: Boolean) {
        taskbarCentered.value = centered
        prefs?.edit()?.putBoolean("taskbar_centered", centered)?.apply()
    }

    fun exitDesktop() {
        closeOverlays()
        dismissNotification()
        lockOpen.value = false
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

    fun resyncMaximizedWindowHeights() {
        val targetH = even(maximizedWindowHeight)
        val fullW = even(desktopWidth.coerceAtLeast(MIN_WIDTH))
        val changed = mutableListOf<Int>()
        _windows.update { list ->
            list.map { w ->
                val isMaximized = w.restoreBounds != null && w.x == 0 && w.y == 0 && w.width >= fullW - 2
                if (isMaximized && w.height != targetH) {
                    changed += w.id
                    w.copy(height = targetH)
                } else {
                    w
                }
            }
        }
        changed.forEach(::commitResize)
    }

    fun hasMaximizedVisibleWindow(): Boolean =
        visibleWindows().any { !it.minimized && it.restoreBounds != null }

    fun hasOpenVisibleWindow(): Boolean =
        visibleWindows().any { !it.minimized }

    fun hideRevealedTaskbar() {
        if (taskbarRevealed.value) taskbarRevealed.value = false
    }

    /**
     * When auto-hide taskbar is enabled and hiding the taskbar behind an open window, Esc reveals
     * (or re-hides) the taskbar without leaving the desktop session. Returns true if consumed.
     */
    fun handleEscForTaskbar(): Boolean {
        if (!autoHideTaskbar.value || !hasOpenVisibleWindow() || hasOpenOverlay()) return false
        taskbarRevealed.value = !taskbarRevealed.value
        return true
    }

    fun hasOpenOverlay(): Boolean =
        drawerOpen.value || spotlightOpen.value || shortcutsOpen.value || settingsOpen.value ||
            clipboardOpen.value || missionControlOpen.value || contextMenu.value != null || quickPanelOpen.value

    fun closeOverlays() {
        drawerOpen.value = false
        spotlightOpen.value = false
        shortcutsOpen.value = false
        settingsOpen.value = false
        clipboardOpen.value = false
        missionControlOpen.value = false
        quickPanelOpen.value = false
        contextMenu.value = null
    }

    /** Open Android System Settings in a desktop window. */
    fun openAndroidSettings(context: Context) {
        val appCtx = context.applicationContext
        scope.launch {
            val settingsApp = withContext(Dispatchers.IO) {
                AppRepository(appCtx).launchableApps()
                    .firstOrNull { it.component.packageName == "com.android.settings" }
            }
            if (settingsApp != null) {
                open(settingsApp)
            } else {
                showToast(appCtx.getString(R.string.desk_win_error, appCtx.getString(R.string.desk_quick_android_settings)))
            }
        }
    }

    /** [wallpaper] value for the user's own photo. */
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
        if (next) {
            toastMessage.value = null
            dismissNotification()
        }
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

    fun showToast(message: String, durationMs: Long = 2_200, onClick: (() -> Unit)? = null) {
        scope.launch {
            if (doNotDisturb.value) return@launch
            toastAction = onClick
            toastMessage.value = message
            toastJob?.cancel()
            toastJob = launch {
                delay(durationMs)
                toastMessage.value = null
            }
        }
    }

    /** Clicking a toast runs its action and dismisses it. */
    fun clickToast() {
        val action = toastAction ?: return
        toastAction = null
        toastMessage.value = null
        action()
    }

    fun showNotification(item: DesktopNotification, durationMs: Long = 6_000L) {
        scope.launch {
            if (doNotDisturb.value || lockOpen.value) return@launch
            notification.value = item
            notificationJob?.cancel()
            notificationJob = launch {
                delay(durationMs)
                notification.value = null
            }
        }
    }

    fun openNotification() {
        val item = notification.value ?: return
        dismissNotification()
        item.app?.let { open(it) }
    }

    fun dismissNotification() {
        notificationJob?.cancel()
        notificationJob = null
        notification.value = null
    }

    @Suppress("DEPRECATION")
    internal fun isGamePackage(pkg: String): Boolean {
        val pm = appContext?.packageManager ?: return false
        return runCatching {
            val info = pm.getApplicationInfo(pkg, 0)
            info.category == android.content.pm.ApplicationInfo.CATEGORY_GAME ||
                (info.flags and android.content.pm.ApplicationInfo.FLAG_IS_GAME) != 0
        }.getOrDefault(false)
    }

    /**
     * Triggers a brief 2 px virtual-display resize nudge so game engines (Unreal/Unity/NativeActivity)
     * receive a fresh configuration & surfaceChanged callback and snap to the exact window aspect ratio.
     */
    fun nudgeResize(windowId: Int) {
        val window = find(windowId) ?: return
        val vd = displays[windowId] ?: return
        val (bw, bh, dpi) = computeBufferSpec(window.width, window.height, window.app.component.packageName)
        if (bw <= 4 || bh <= 4) return
        scope.launch {
            runCatching {
                vd.resize(bw - 2, bh, dpi)
                delay(70L)
                val latest = find(windowId) ?: return@runCatching
                val (lbw, lbh, ldpi) = computeBufferSpec(latest.width, latest.height, latest.app.component.packageName)
                vd.resize(lbw, lbh, ldpi)
                update(windowId) { it.copy(bufferWidth = lbw, bufferHeight = lbh) }
                dev.kryvanta.olyvexis.game.GameModeController.onWindowResized(windowId, lbw, lbh)
            }.onFailure { Log.w(TAG, "nudgeResize failed for window $windowId", it) }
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
        contextMenu.value = null

        val existing = _windows.value.firstOrNull { it.app.component.packageName == pkg }
        if (existing != null) {
            if (existing.workspace != activeWorkspace.value) {
                activeWorkspace.value = existing.workspace
            }
            focus(existing.id)
            return
        }

        if (_windows.value.size >= MAX_WINDOWS) {
            showToast(str(R.string.desk_max_windows, MAX_WINDOWS))
            return
        }

        val saved = loadBounds(pkg)
        val launchMax = appLaunchMaximized(pkg) || (saved == null && isGamePackage(pkg))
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
            val ws = activeWorkspace.value
            val win = if (launchMax) {
                taskbarRevealed.value = false
                AppWindow(
                    id = ids.getAndIncrement(),
                    app = app,
                    x = 0,
                    y = 0,
                    width = even(maxW),
                    height = even(maximizedWindowHeight),
                    z = topZ(list) + 1,
                    restoreBounds = listOf(x, y, w, h),
                    workspace = ws,
                )
            } else {
                AppWindow(ids.getAndIncrement(), app, x, y, w, h, z = topZ(list) + 1, workspace = ws)
            }
            list + win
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

    private suspend fun acquireWindowDisplay(): VirtualDisplayController {
        if (reuseWindowDisplays) {
            val dm = appContext?.getSystemService(android.hardware.display.DisplayManager::class.java)
            while (true) {
                val candidate = synchronized(parkedDisplaysLock) {
                    if (parkedDisplays.isEmpty()) null else parkedDisplays.removeFirst()
                } ?: break
                val id = candidate.displayId
                if (id != null && (dm == null || dm.getDisplay(id) != null)) {
                    return candidate
                }
                runCatching { candidate.release() }
            }
        }
        return VirtualDisplayController()
    }

    private suspend fun recycleOrReleaseDisplay(vd: VirtualDisplayController, pkg: String?) {
        val id = vd.displayId
        if (reuseWindowDisplays &&
            id != null &&
            ShizukuManager.state.value == dev.kryvanta.olyvexis.shizuku.ShizukuState.Ready
        ) {
            val detached = runCatching { vd.setSurface(null) }.isSuccess
            if (detached) {
                if (!pkg.isNullOrBlank()) {
                    val qPkg = "'${pkg.replace("'", "'\\''")}'"
                    runCatching { ShizukuManager.runCommand("am force-stop $qPkg") }
                }
                val parked = synchronized(parkedDisplaysLock) {
                    if (parkedDisplays.size < MAX_WINDOWS) {
                        parkedDisplays.addLast(vd)
                        true
                    } else {
                        false
                    }
                }
                if (parked) return
            }
        }
        runCatching { vd.release() }
    }

    fun attachSurface(windowId: Int, surface: Surface) {
        scope.launch {
            val window = find(windowId) ?: return@launch
            var createdDisplay: VirtualDisplayController? = null
            try {
                val existing = displays[windowId]
                if (existing != null) {
                    existing.setSurface(surface)
                    return@launch
                }
                val vd = acquireWindowDisplay()
                createdDisplay = vd
                displays[windowId] = vd
                val (bw, bh, dpi) = computeBufferSpec(window.width, window.height, window.app.component.packageName)
                val (displayId, created) = vd.attach(bw, bh, dpi, surface)
                if (!created) vd.resize(bw, bh, dpi)
                if (displays[windowId] !== vd) {
                    recycleOrReleaseDisplay(vd, window.app.component.packageName)
                    return@launch
                }
                createdDisplay = null
                update(windowId) { it.copy(displayId = displayId, bufferWidth = bw, bufferHeight = bh, error = null) }
                if (windowImeEnabled.value) {
                    scope.launch(Dispatchers.IO) {
                        runCatching { ShizukuManager.runCommand(ShellCommands.displayImePolicy(displayId, "local")) }
                    }
                }
                val r = withFocusTransition { vd.launchInWindow(window.app.component) }
                if (!r.isSuccess || r.stdout.contains("Error")) {
                    update(windowId) { it.copy(error = (r.stdout + "\n" + r.stderr).trim()) }
                } else if (isGamePackage(window.app.component.packageName)) {
                    // Games (Unreal/Unity) often initialize their EGL surface before the virtual display
                    // settles; nudging the display size twice snaps scaling to the exact window bounds.
                    scope.launch {
                        delay(1_200L)
                        if (find(windowId) != null) nudgeResize(windowId)
                        delay(2_200L)
                        if (find(windowId) != null) nudgeResize(windowId)
                    }
                }
            } catch (e: Exception) {
                createdDisplay?.let { vd ->
                    displays.remove(windowId, vd)
                    runCatching { vd.release() }
                }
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
                } else if (isGamePackage(window.app.component.packageName)) {
                    // Games (Unreal/Unity) often initialize their EGL surface before the virtual display
                    // settles; nudging the display size twice snaps scaling to the exact window bounds.
                    scope.launch {
                        delay(1_200L)
                        if (find(windowId) != null) nudgeResize(windowId)
                        delay(2_200L)
                        if (find(windowId) != null) nudgeResize(windowId)
                    }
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
                } else if (isGamePackage(window.app.component.packageName)) {
                    // Games (Unreal/Unity) often initialize their EGL surface before the virtual display
                    // settles; nudging the display size twice snaps scaling to the exact window bounds.
                    scope.launch {
                        delay(1_200L)
                        if (find(windowId) != null) nudgeResize(windowId)
                        delay(2_200L)
                        if (find(windowId) != null) nudgeResize(windowId)
                    }
                }
            } catch (e: Exception) {
                update(windowId) { it.copy(error = e.message ?: e.toString()) }
            }
        }
    }

    fun detachSurface(windowId: Int, onDetached: () -> Unit = {}) {
        scope.launch {
            try {
                runCatching { displays[windowId]?.setSurface(null) }
            } finally {
                onDetached()
            }
        }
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
        dev.kryvanta.olyvexis.game.GameModeController.onWindowResized(windowId, bw, bh)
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
        val fullMaxH = maximizedWindowHeight
        val changed = mutableListOf<Int>()
        _windows.update { list ->
            list.map { w ->
                val updated = if (w.restoreBounds != null) {
                    w.copy(x = 0, y = 0, width = even(width), height = even(fullMaxH))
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
        var nowMaximized = false
        update(windowId) {
            val restore = it.restoreBounds
            if (restore != null) {
                it.copy(x = restore[0], y = restore[1], width = restore[2], height = restore[3], restoreBounds = null)
            } else {
                nowMaximized = true
                it.copy(
                    x = 0, y = 0,
                    width = even(desktopWidth.coerceAtLeast(MIN_WIDTH)),
                    height = even(maximizedWindowHeight),
                    restoreBounds = listOf(it.x, it.y, it.width, it.height),
                )
            }
        }
        if (nowMaximized) taskbarRevealed.value = false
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
        val ws = activeWorkspace.value
        _windows.update { list -> list.map { if (it.workspace == ws) it.copy(minimized = true) else it } }
        quickPanelOpen.value = false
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
        dev.kryvanta.olyvexis.game.GameModeController.onWindowClosed(windowId)
        val win = find(windowId)
        win?.let(::saveBounds)
        _windows.update { list -> list.filterNot { it.id == windowId } }
        val vd = displays.remove(windowId) ?: return
        scope.launch { withFocusTransition { recycleOrReleaseDisplay(vd, win?.app?.component?.packageName) } }
    }

    fun closeAll() {
        val toRelease = clearAllWindows()
        if (toRelease.isNotEmpty()) {
            scope.launch {
                withFocusTransition {
                    for ((vd, pkg) in toRelease) runCatching { recycleOrReleaseDisplay(vd, pkg) }
                }
            }
        }
    }

    /** Closes every window and awaits recycling/releasing all child virtual displays before returning. */
    suspend fun closeAllAndWait() {
        val toRelease = clearAllWindows()
        if (toRelease.isNotEmpty()) {
            withFocusTransition {
                for ((vd, pkg) in toRelease) runCatching { recycleOrReleaseDisplay(vd, pkg) }
            }
        }
    }

    private fun clearAllWindows(): List<Pair<VirtualDisplayController, String?>> {
        dev.kryvanta.olyvexis.game.GameModeController.exit(silent = true)
        mouseAsTouch.reset()
        consumedShortcutKeys.clear()
        val current = _windows.value
        current.forEach(::saveBounds)
        _windows.value = emptyList()
        val toRelease = mutableListOf<Pair<VirtualDisplayController, String?>>()
        for (w in current) {
            displays.remove(w.id)?.let { toRelease += it to w.app.component.packageName }
        }
        val leftoverKeys = displays.keys.toList()
        for (k in leftoverKeys) {
            displays.remove(k)?.let { toRelease += it to null }
        }
        closeOverlays()
        dismissNotification()
        lockOpen.value = false
        imeBridgeOpen.value = false
        return toRelease
    }

    private val mouseAsTouch = dev.kryvanta.olyvexis.input.MouseAsTouch(scope) { displayId, event ->
        enqueue(displayId, event)
    }

    fun usesTouchScroll(): Boolean =
        dev.kryvanta.olyvexis.input.InputCompat.mouseInjectionUnsafe || mouseAsTouchEnabled.value

    fun endTouchScroll() {
        mouseAsTouch.endWheel()
    }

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
                pinchState?.let {
                    pinchEvent(it, MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT))
                    pinchEvent(it, MotionEvent.ACTION_UP)
                }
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

    /** Enqueues a synthetic multi-touch [MotionEvent] from Game Mode directly into [displayId]. */
    fun enqueueGameTouch(displayId: Int, event: MotionEvent) {
        inputQueue.trySend(PendingInput.Motion(displayId, event))
    }

    /** The input loop in init owns [event] from here on and recycles MotionEvents after injecting. */
    private fun enqueue(displayId: Int, event: android.view.InputEvent) {
        val item = when (event) {
            is MotionEvent -> PendingInput.Motion(displayId, event)
            is KeyEvent -> {
                markTyping()
                PendingInput.Key(displayId, event)
            }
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
