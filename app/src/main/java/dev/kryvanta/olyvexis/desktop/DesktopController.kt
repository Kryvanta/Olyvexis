package dev.kryvanta.olyvexis.desktop

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import dev.kryvanta.olyvexis.R
import dev.kryvanta.olyvexis.display.VirtualDisplayController
import dev.kryvanta.olyvexis.shizuku.ShizukuManager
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

    val TITLE_BAR get() = (34 * density).toInt()
    val TASKBAR get() = (56 * density).toInt()
    val MIN_WIDTH get() = (340 * density).toInt()
    val MIN_HEIGHT get() = (220 * density).toInt()

    private val WINDOW_DPI get() = (160 * density).toInt().coerceIn(120, 320)

    private fun even(v: Int): Int = (v and 1.inv()).coerceAtLeast(2)

    val cursor = MutableStateFlow<Pair<Float, Float>?>(null)
    val finishRequests = MutableStateFlow(0)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val ids = AtomicInteger(1)
    private val displays = mutableMapOf<Int, VirtualDisplayController>()
    private var prefs: SharedPreferences? = null
    private var toastJob: Job? = null
    private var switcherJob: Job? = null

    private val inputQueue = Channel<Pair<Int, android.view.InputEvent>>(Channel.UNLIMITED)

    private val _windows = MutableStateFlow<List<AppWindow>>(emptyList())
    val windows: StateFlow<List<AppWindow>> = _windows.asStateFlow()

    val drawerOpen = MutableStateFlow(false)
    val spotlightOpen = MutableStateFlow(false)
    val shortcutsOpen = MutableStateFlow(false)
    val settingsOpen = MutableStateFlow(false)
    val clipboardOpen = MutableStateFlow(false)
    val lockOpen = MutableStateFlow(false)
    val quickPanelOpen = MutableStateFlow(false)
    val contextMenu = MutableStateFlow<DesktopContextMenu?>(null)
    val snapPreview = MutableStateFlow<Snap?>(null)

    val stickyNoteOpen = MutableStateFlow(false)
    val stickyNoteText = MutableStateFlow("")

    /**
     * The desktop text field (quick note, notes widget) that has focus, if any. While set, typed keys stay on
     * the desktop instead of going to the top app window. Main thread only.
     */
    var textFocusOwner: Any? = null

    fun releaseTextFocus(owner: Any) {
        if (textFocusOwner === owner) textFocusOwner = null
    }

    /** Wallpaper: -1 dynamic time-of-day, [WALLPAPER_PHOTO] the user's photo, 0..N a gradient preset. */
    const val DEFAULT_WALLPAPER = -1
    val wallpaper = MutableStateFlow(DEFAULT_WALLPAPER)
    val nightLight = MutableStateFlow(false)
    /** 0 = Off, 1 = Schedule (21:00-7:00), 2 = Always. */
    val nightLightMode = MutableStateFlow(0)
    val brightness = MutableStateFlow(1f)
    val showWidgets = MutableStateFlow(true)
    val autoHideTaskbar = MutableStateFlow(false)
    /** 0 = Small, 1 = Medium, 2 = Large. */
    val iconSize = MutableStateFlow(1)
    val doNotDisturb = MutableStateFlow(false)
    /** Auto-lock minutes (0 = Never). */
    val lockIdleMinutes = MutableStateFlow(0)
    /** User desktop UI scale multiplier (0.75..1.75). */
    val displayScale = MutableStateFlow(1f)

    /** Recently launched package names (most recent first). */
    val recentPackages = MutableStateFlow<List<String>>(emptyList())

    /** Monotonic counter incremented whenever pinned apps change. */
    val pinsVersion = MutableStateFlow(0)

    /** Alt+Tab window switcher overlay. */
    val switcherActive = MutableStateFlow(false)

    /** Transient toast banner at the top edge of the desktop. */
    val toastMessage = MutableStateFlow<String?>(null)

    var desktopWidth = 1280
    var desktopHeight = 720

    init {
        scope.launch(Dispatchers.IO) {
            for ((displayId, event) in inputQueue) {
                runCatching {
                    ShizukuManager.withShell {
                        when (event) {
                            is MotionEvent -> it.injectMotionEvent(displayId, event)
                            is KeyEvent -> it.injectKeyEvent(displayId, event)
                            else -> false
                        }
                    }
                }.onFailure { Log.w(TAG, "Could not forward the event", it) }
                if (event is MotionEvent) event.recycle()
            }
        }
    }

    fun initPrefs(context: Context) {
        if (prefs != null) return
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = p
        wallpaper.value = p.getInt("wallpaper", DEFAULT_WALLPAPER)
        loadPhotoWallpaper(context.applicationContext)
        val legacyNight = p.getBoolean("night_light", false)
        nightLightMode.value = p.getInt("night_light_mode", if (legacyNight) 2 else 0).coerceIn(0, 2)
        refreshNightLightSchedule()
        brightness.value = p.getFloat("brightness", 1f).coerceIn(0.35f, 1f)
        showWidgets.value = p.getBoolean("show_widgets", true)
        autoHideTaskbar.value = p.getBoolean("auto_hide_taskbar", false)
        iconSize.value = p.getInt("icon_size", 1).coerceIn(0, 2)
        doNotDisturb.value = p.getBoolean("do_not_disturb", false)
        lockIdleMinutes.value = p.getInt("lock_idle_minutes", 0)
        displayScale.value = p.getFloat("display_scale", 1f).coerceIn(0.75f, 1.75f)
        stickyNoteOpen.value = p.getBoolean("sticky_note_open", false)
        stickyNoteText.value = p.getString("sticky_note_text", "") ?: ""
        val recentsRaw = p.getString("recent_packages", "") ?: ""
        recentPackages.value = recentsRaw.split('|').filter { it.isNotBlank() }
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

    /** Meta + [keyCode] (hardware keyboard on the desktop, or a laptop's keyboard in the browser). */
    fun metaShortcut(keyCode: Int, shift: Boolean) {
        val top = topWindow()
        fun toggle(flag: MutableStateFlow<Boolean>) {
            val next = !flag.value
            closeOverlays()
            flag.value = next
        }
        when (keyCode) {
            KeyEvent.KEYCODE_SPACE -> toggle(spotlightOpen)
            KeyEvent.KEYCODE_SLASH -> toggle(shortcutsOpen)
            KeyEvent.KEYCODE_V -> if (shift) toggle(clipboardOpen)
            KeyEvent.KEYCODE_L -> lockDesktop()
            KeyEvent.KEYCODE_S -> if (shift) ScreenCapture.screenshot()
            KeyEvent.KEYCODE_R -> if (shift) ScreenCapture.toggleRecording()
            KeyEvent.KEYCODE_D -> minimizeAll()
            KeyEvent.KEYCODE_TAB -> cycle()
            KeyEvent.KEYCODE_DPAD_UP -> top?.let { snap(it.id, Snap.Top) }
            KeyEvent.KEYCODE_DPAD_DOWN -> top?.let { minimize(it.id) }
            KeyEvent.KEYCODE_DPAD_LEFT -> top?.let { snap(it.id, Snap.Left) }
            KeyEvent.KEYCODE_DPAD_RIGHT -> top?.let { snap(it.id, Snap.Right) }
        }
    }

    fun lockDesktop() {
        closeOverlays()
        lockOpen.value = true
    }

    fun toggleWidgets() {
        val next = !showWidgets.value
        showWidgets.value = next
        prefs?.edit()?.putBoolean("show_widgets", next)?.apply()
    }

    fun toggleAutoHideTaskbar() {
        val next = !autoHideTaskbar.value
        autoHideTaskbar.value = next
        prefs?.edit()?.putBoolean("auto_hide_taskbar", next)?.apply()
    }

    fun closeOverlays() {
        drawerOpen.value = false
        spotlightOpen.value = false
        shortcutsOpen.value = false
        settingsOpen.value = false
        clipboardOpen.value = false
        quickPanelOpen.value = false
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
    /** Opens the photo picker; set by DesktopActivity, which hosts the picker on the desktop's display. */
    @Volatile var wallpaperPicker: (() -> Unit)? = null

    private fun loadPhotoWallpaper(context: Context) {
        val file = java.io.File(context.filesDir, PHOTO_FILE)
        photoWallpaper.value = if (file.exists()) android.graphics.BitmapFactory.decodeFile(file.path) else null
        if (photoWallpaper.value == null && wallpaper.value == WALLPAPER_PHOTO) wallpaper.value = -1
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
        prefs?.edit()?.putInt("lock_idle_minutes", m)?.apply()
    }

    fun setDisplayScale(value: Float) {
        val s = value.coerceIn(0.75f, 1.75f)
        displayScale.value = s
        prefs?.edit()?.putFloat("display_scale", s)?.apply()
        resyncAllWindowDisplays()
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
        contextMenu.value = null

        val existing = _windows.value.firstOrNull { it.app.component.packageName == pkg }
        if (existing != null) {
            focus(existing.id)
            return
        }

        if (_windows.value.size >= MAX_WINDOWS) {
            showToast("Max $MAX_WINDOWS windows open")
            return
        }

        val saved = loadBounds(pkg)
        _windows.update { list ->
            val n = list.size
            val maxW = desktopWidth.coerceAtLeast(MIN_WIDTH)
            val maxH = (desktopHeight - TASKBAR - TITLE_BAR).coerceAtLeast(MIN_HEIGHT)
            val defaultW = (desktopWidth * 0.56).toInt().coerceIn(MIN_WIDTH, maxW)
            val defaultH = ((desktopHeight - TASKBAR) * 0.68).toInt().coerceIn(MIN_HEIGHT, maxH)
            val w = even((saved?.getOrNull(2) ?: defaultW).coerceIn(MIN_WIDTH, maxW))
            val h = even((saved?.getOrNull(3) ?: defaultH).coerceIn(MIN_HEIGHT, maxH))
            val x = (saved?.getOrNull(0) ?: (44 + 34 * n)).coerceIn(0, (desktopWidth - w).coerceAtLeast(0))
            val y = (saved?.getOrNull(1) ?: (28 + 30 * n)).coerceIn(0, (desktopHeight - TASKBAR - h - TITLE_BAR).coerceAtLeast(0))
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
                val bw = even(window.width)
                val bh = even(window.height)
                val (displayId, _) = vd.attach(bw, bh, WINDOW_DPI, surface)
                update(windowId) { it.copy(displayId = displayId, bufferWidth = bw, bufferHeight = bh, error = null) }
                val r = vd.launchInWindow(window.app.component)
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
                val r = vd.launchInWindow(window.app.component)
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
        val bw = even(window.width)
        val bh = even(window.height)
        update(windowId) { it.copy(bufferWidth = bw, bufferHeight = bh, error = null) }
        scope.launch {
            try {
                ShizukuManager.runCommand("am force-stop ${window.app.component.packageName}")
                vd.resize(bw, bh, WINDOW_DPI)
                val r = vd.launchInWindow(window.app.component)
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
        showToast(if (pinned) "Pinned on top" else "Unpinned")
    }

    fun move(windowId: Int, dx: Int, dy: Int) = update(windowId) {
        it.copy(
            restoreBounds = null,
            x = (it.x + dx).coerceIn(-it.width + 80, desktopWidth - 80),
            y = (it.y + dy).coerceIn(0, desktopHeight - TASKBAR - TITLE_BAR),
        )
    }

    fun commitMove(windowId: Int) {
        find(windowId)?.let(::saveBounds)
    }

    fun resizeFrame(windowId: Int, dw: Int, dh: Int) = update(windowId) {
        it.copy(
            restoreBounds = null,
            width = (it.width + dw).coerceIn(MIN_WIDTH, desktopWidth),
            height = (it.height + dh).coerceIn(MIN_HEIGHT, desktopHeight - TASKBAR - TITLE_BAR),
        )
    }

    fun commitResize(windowId: Int) {
        val window = find(windowId) ?: return
        saveBounds(window)
        val bw = even(window.width)
        val bh = even(window.height)
        update(windowId) { it.copy(bufferWidth = bw, bufferHeight = bh) }
        scope.launch {
            runCatching { displays[windowId]?.resize(bw, bh, WINDOW_DPI) }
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
        val maxH = (height - TASKBAR - TITLE_BAR).coerceAtLeast(MIN_HEIGHT)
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
        val maxH = (desktopHeight - TASKBAR - TITLE_BAR).coerceAtLeast(MIN_HEIGHT)
        val (targetW, targetH) = if (window.width >= window.height) {
            val h = even((maxH * 0.90f).toInt().coerceIn(MIN_HEIGHT, maxH))
            val w = even((h * 9 / 16).coerceIn(MIN_WIDTH, maxW))
            w to h
        } else {
            val w = even((desktopWidth * 0.56f).toInt().coerceIn(MIN_WIDTH, maxW))
            val h = even(((desktopHeight - TASKBAR) * 0.68f).toInt().coerceIn(MIN_HEIGHT, maxH))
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
                    width = desktopWidth,
                    height = desktopHeight - TASKBAR - TITLE_BAR,
                    restoreBounds = listOf(it.x, it.y, it.width, it.height),
                )
            }
        }
        focus(windowId)
        commitResize(windowId)
    }

    enum class Snap { Left, Right, LeftThird, CenterThird, RightThird, Top, TopLeft, TopRight, BottomLeft, BottomRight }

    fun snap(windowId: Int, side: Snap) {
        snapPreview.value = null
        if (side == Snap.Top) {
            if (find(windowId)?.restoreBounds == null) toggleMaximize(windowId)
            return
        }
        val halfW = desktopWidth / 2
        val availH = desktopHeight - TASKBAR
        val halfH = availH / 2
        val (nx, ny, nw, nh) = when (side) {
            Snap.Left -> listOf(0, 0, halfW, availH - TITLE_BAR)
            Snap.Right -> listOf(halfW, 0, desktopWidth - halfW, availH - TITLE_BAR)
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
        val newWidth = (it.width - dx).coerceIn(MIN_WIDTH, desktopWidth)
        it.copy(
            x = it.x + (it.width - newWidth),
            width = newWidth,
            height = (it.height + dh).coerceIn(MIN_HEIGHT, desktopHeight - TASKBAR - TITLE_BAR),
            restoreBounds = null,
        )
    }

    fun minimizeAll() {
        _windows.update { list -> list.map { it.copy(minimized = true) } }
        quickPanelOpen.value = false
    }

    /** Alt+Tab: focus the next window and briefly show the window switcher overlay. */
    fun cycle() {
        val list = _windows.value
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
        scope.launch { vd.release() }
    }

    fun closeAll() {
        mouseAsTouch.reset()
        _windows.value.forEach { close(it.id) }
        quickPanelOpen.value = false
    }

    private val mouseAsTouch = dev.kryvanta.olyvexis.input.MouseAsTouch(scope) { displayId, event ->
        enqueue(displayId, event)
    }

    fun forwardMotion(windowId: Int, event: MotionEvent) {
        val window = find(windowId) ?: return
        val displayId = window.displayId ?: return
        if (dev.kryvanta.olyvexis.input.InputCompat.mouseInjectionUnsafe && event.isFromSource(android.view.InputDevice.SOURCE_MOUSE)) {
            mouseAsTouch.onMouse(displayId, event, window.width, window.height)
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
                val window = _windows.value
                    .filter { !it.minimized && it.displayId != null }
                    .sortedWith(compareByDescending<AppWindow> { it.keepOnTop }.thenByDescending { it.z })
                    .firstOrNull { w ->
                        x >= w.x && x < w.x + w.width && y >= w.y + TITLE_BAR && y < w.y + TITLE_BAR + w.height
                    } ?: return
                val short = minOf(window.width, window.height).toFloat()
                val state = PinchState(
                    displayId = window.displayId!!,
                    cx = x - window.x,
                    cy = y - window.y - TITLE_BAR,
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

    fun forwardToDisplay(displayId: Int, event: MotionEvent) {
        enqueue(displayId, MotionEvent.obtain(event))
    }

    /** The input loop in init owns [event] from here on and recycles it after injecting. */
    private fun enqueue(displayId: Int, event: android.view.InputEvent) {
        inputQueue.trySend(displayId to event)
    }

    /** Taskbar Back button: inject a Back key event into the focused window. */
    fun sendBack(windowId: Int) {
        val now = android.os.SystemClock.uptimeMillis()
        forwardKey(windowId, KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK, 0))
        forwardKey(windowId, KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK, 0))
    }

    fun forwardKey(windowId: Int, event: KeyEvent) {
        val displayId = find(windowId)?.displayId ?: return
        enqueue(displayId, KeyEvent(event))
    }

    fun topWindow(): AppWindow? {
        return _windows.value
            .filter { !it.minimized }
            .maxWithOrNull(compareBy<AppWindow> { it.keepOnTop }.thenBy { it.z })
    }

    private fun find(windowId: Int) = _windows.value.firstOrNull { it.id == windowId }

    private fun topZ(list: List<AppWindow>) = list.maxOfOrNull { it.z } ?: 0

    private fun update(windowId: Int, change: (AppWindow) -> AppWindow) {
        _windows.update { list -> list.map { if (it.id == windowId) change(it) else it } }
    }
}
