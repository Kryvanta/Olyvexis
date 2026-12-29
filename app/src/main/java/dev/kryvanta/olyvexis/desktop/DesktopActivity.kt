package dev.kryvanta.olyvexis.desktop

import android.annotation.SuppressLint
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Display
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import android.view.Window
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.Lifecycle
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.viewinterop.AndroidView
import java.lang.ref.WeakReference

/**
 * Desktop UI hosted on the secondary display (Wi-Fi virtual display or physical external display).
 *
 * Renders wallpaper, desktop shortcuts, app windows ([DesktopController]), taskbar with pinned/running
 * apps and system tray, and the app drawer. Launched onto the target display via ShellService, so
 * it must be exported.
 */
class DesktopActivity : ComponentActivity() {
    companion object {
        private val pointerHandler = Handler(Looper.getMainLooper())
        private var pointerHost: WeakReference<DesktopActivity>? = null
        private val reusableProps = arrayOf(
            MotionEvent.PointerProperties().apply {
                id = 0
                toolType = MotionEvent.TOOL_TYPE_MOUSE
            },
        )
        private val reusableCoords = arrayOf(MotionEvent.PointerCoords())

        /**
         * Draw one fresh frame. Some encoders (Qualcomm on HONOR) ignore KEY_REPEAT_PREVIOUS_FRAME_AFTER, so a
         * viewer that connects while the desktop is idle would otherwise wait for the next change to see anything.
         */
        internal fun redraw() {
            pointerHandler.post { pointerHost?.get()?.window?.decorView?.invalidate() }
        }

        internal fun canPostPointer(displayId: Int): Boolean {
            val host = pointerHost?.get() ?: return false
            return host.homeDisplayId == displayId &&
                !host.isFinishing &&
                !host.movedAway() &&
                host.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        }

        /**
         * Deliver mouse events to our own desktop without going through InputDispatcher, for devices where
         * injecting them is unsafe ([dev.kryvanta.olyvexis.input.InputCompat]) or while phone pointer capture
         * is locked so desktop clicks do not steal window focus away from the controller. App windows
         * under the pointer turn them into touches before injecting (see [DesktopController.forwardMotion]).
         */
        internal fun postPointer(
            displayId: Int, action: Int, x: Float, y: Float, downTime: Long, buttons: Int,
            vscroll: Float = 0f, hscroll: Float = 0f, actionButton: Int = 0,
        ) {
            pointerHandler.post {
                val host = pointerHost?.get() ?: return@post
                if (host.homeDisplayId != displayId || host.isFinishing || host.movedAway() ||
                    !host.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
                ) return@post
                reusableCoords[0].apply {
                    clear()
                    this.x = x
                    this.y = y
                    pressure = if (buttons != 0) 1f else 0f
                    setAxisValue(MotionEvent.AXIS_VSCROLL, vscroll)
                    setAxisValue(MotionEvent.AXIS_HSCROLL, hscroll)
                }
                val event = MotionEvent.obtain(
                    downTime, SystemClock.uptimeMillis(), action, 1, reusableProps, reusableCoords,
                    0, buttons, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0,
                )
                if ((action == MotionEvent.ACTION_BUTTON_PRESS || action == MotionEvent.ACTION_BUTTON_RELEASE) &&
                    actionButton != 0
                ) {
                    runCatching { setActionButtonMethod?.invoke(event, actionButton) }
                }
                try {
                    // Same split as View.dispatchPointerEvent: hover, wheel and button changes are generic motion.
                    when (action) {
                        MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                            host.dispatchTouchEvent(event)
                        else -> host.dispatchGenericMotionEvent(event)
                    }
                } finally {
                    event.recycle()
                }
            }
        }

        internal fun postScrollEnd() {
            pointerHandler.post { DesktopController.endTouchScroll() }
        }

        internal fun postKey(displayId: Int, event: KeyEvent) {
            val copy = KeyEvent(event)
            pointerHandler.post {
                val host = pointerHost?.get() ?: return@post
                if (host.homeDisplayId != displayId || host.isFinishing || host.movedAway() ||
                    !host.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
                ) return@post
                host.dispatchKeyEvent(copy)
            }
        }
    }

    /** Target display ID where this desktop is hosted. */
    private var homeDisplayId = Display.INVALID_DISPLAY

    /**
     * On HDMI unplug, Android moves activities from the removed display back to the phone screen.
     * DesktopActivity must never appear on the phone, so close immediately if its display is removed
     * or it is reparented to another display.
     */
    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayRemoved(displayId: Int) {
            if (displayId == homeDisplayId) finish()
        }
        override fun onDisplayAdded(displayId: Int) = Unit
        override fun onDisplayChanged(displayId: Int) = Unit
    }

    private fun movedAway(): Boolean {
        val now = display?.displayId ?: return false
        return now == Display.DEFAULT_DISPLAY || (homeDisplayId != Display.INVALID_DISPLAY && now != homeDisplayId)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (movedAway()) finish()
    }

    override fun onResume() {
        super.onResume()
        if (movedAway()) finish()
    }

    override fun onDestroy() {
        if (pointerHost?.get() === this) pointerHost = null
        if (ScreenCapture.desktopDisplayId == homeDisplayId) {
            if (ScreenCapture.recording.value) ScreenCapture.toggleRecording()
            ScreenCapture.desktopDisplayId = -1
        }
        getSystemService(DisplayManager::class.java).unregisterDisplayListener(displayListener)
        super.onDestroy()
    }

    private fun applyOptimalDisplayMode(win: Window, targetDisplay: Display?, allowHighRefresh: Boolean) {
        targetDisplay ?: return
        val modes = runCatching { targetDisplay.supportedModes }.getOrNull() ?: return
        val valid = modes.filter { it.physicalWidth > 0 && it.physicalHeight > 0 }
        if (valid.isEmpty()) return

        val pickUnder1080p: (Display.Mode, Display.Mode) -> Int = { a, b ->
            val aFhd = a.physicalWidth <= 1920 && a.physicalHeight <= 1080
            val bFhd = b.physicalWidth <= 1920 && b.physicalHeight <= 1080
            if (aFhd != bFhd) {
                if (aFhd) 1 else -1
            } else {
                val aPixels = a.physicalWidth.toLong() * a.physicalHeight.toLong()
                val bPixels = b.physicalWidth.toLong() * b.physicalHeight.toLong()
                if (aFhd) aPixels.compareTo(bPixels) else bPixels.compareTo(aPixels)
            }
        }

        val best = if (allowHighRefresh) {
            val candidates = valid.filter { it.refreshRate >= 58f }.ifEmpty { valid }
            candidates.maxWithOrNull { a, b ->
                val hzCmp = a.refreshRate.compareTo(b.refreshRate)
                if (hzCmp != 0) hzCmp else pickUnder1080p(a, b)
            }
        } else {
            val std = valid.filter { it.refreshRate in 50f..65f }
            val candidates = if (std.isNotEmpty()) {
                std
            } else {
                val nearestHz = valid.minByOrNull { kotlin.math.abs(it.refreshRate - 60f) }?.refreshRate ?: 60f
                valid.filter { kotlin.math.abs(it.refreshRate - nearestHz) <= 1f }.ifEmpty { valid }
            }
            candidates.maxWithOrNull { a, b ->
                val hzDiffA = kotlin.math.abs(a.refreshRate - 60f)
                val hzDiffB = kotlin.math.abs(b.refreshRate - 60f)
                if (kotlin.math.abs(hzDiffA - hzDiffB) > 1f) {
                    hzDiffB.compareTo(hzDiffA)
                } else {
                    pickUnder1080p(a, b)
                }
            }
        } ?: return

        runCatching {
            win.attributes = win.attributes.apply {
                preferredDisplayModeId = best.modeId
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        homeDisplayId = display?.displayId ?: Display.INVALID_DISPLAY
        if (homeDisplayId == Display.DEFAULT_DISPLAY) {
            finish() // never show desktop on the phone screen
            return
        }
        applyOptimalDisplayMode(window, display, DesktopController.highRefreshRate.value)
        ScreenCapture.desktopDisplayId = homeDisplayId
        getSystemService(DisplayManager::class.java).registerDisplayListener(displayListener, Handler(Looper.getMainLooper()))
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
        androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).apply {
            hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        setContent {
            val userScale by DesktopController.displayScale.collectAsState()
            val highRefresh by DesktopController.highRefreshRate.collectAsState()
            LaunchedEffect(highRefresh) {
                applyOptimalDisplayMode(window, display, highRefresh)
            }
            var surfaceSize by remember {
                mutableStateOf(IntSize(resources.displayMetrics.widthPixels, resources.displayMetrics.heightPixels))
            }
            Box(
                Modifier
                    .fillMaxSize()
                    .onSizeChanged { if (it.width > 0 && it.height > 0) surfaceSize = it },
            ) {
                val autoScale = minOf(surfaceSize.width / 1920f, surfaceSize.height / 1080f).coerceIn(0.85f, 2.25f)
                val scale = (autoScale * userScale).coerceIn(0.75f, 2.5f)
                LaunchedEffect(scale) {
                    DesktopController.density = scale
                    DesktopController.resyncAllWindowDisplays()
                }
                CompositionLocalProvider(LocalDensity provides Density(scale, fontScale = 1f)) {
                    MaterialTheme(colorScheme = darkColorScheme()) {
                        Desktop()
                    }
                }
            }
        }
        pointerHost = WeakReference(this)
        // Stopping the wired session closes the desktop on the external display.
        val startCount = DesktopController.finishRequests.value
        lifecycleScope.launch {
            DesktopController.finishRequests.collect { if (it != startCount) finish() }
        }
    }

    /** Tracks whether another key was pressed while Meta is held (so only a bare Meta tap toggles the drawer). */
    private var metaUsedWithOther = false

    /**
     * Desktop keyboard shortcuts (remaining keys go to the top-most window):
     * - Meta (tap): toggle app drawer
     * - Meta+D: minimize all; Meta+Up: maximize; Meta+Left/Right: snap left/right half
     * - Ctrl+Alt+key: same as Meta+key; Ctrl+Alt+A: toggle app drawer
 * - Alt+F4: close window; Alt+Tab (when forwarded by browser), Alt+Esc or Alt+`: switch window
     * - Esc: close app drawer / overlays
     */
    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (dev.kryvanta.olyvexis.game.GameModeController.onAndroidKeyEvent(event)) return true
        val code = event.keyCode
        val down = event.action == KeyEvent.ACTION_DOWN
        if (DesktopController.lockOpen.value) {
            if (down && event.repeatCount == 0 &&
                (code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_SPACE || code == KeyEvent.KEYCODE_ESCAPE)
            ) {
                DesktopController.lockOpen.value = false
            }
            return true
        }
        val isMetaKey = code == KeyEvent.KEYCODE_META_LEFT || code == KeyEvent.KEYCODE_META_RIGHT
        if (isMetaKey) {
            if (down && event.repeatCount == 0) metaUsedWithOther = false
            if (!down && !metaUsedWithOther) {
                DesktopController.drawerOpen.value = !DesktopController.drawerOpen.value
            }
            return true
        }
        val top = DesktopController.topWindow()
        if (DesktopController.handleShortcutKey(event)) {
            if (event.isMetaPressed) metaUsedWithOther = true
            return true
        }
        if (event.isMetaPressed && down) {
            metaUsedWithOther = true
            DesktopController.metaShortcut(code, shift = event.isShiftPressed, ctrl = event.isCtrlPressed)
            return true
        }
        if (event.isMetaPressed) return true
        if (DesktopController.hasOpenOverlay()) {
            if (down && code == KeyEvent.KEYCODE_ESCAPE) {
                DesktopController.closeOverlays()
                return true
            }
            return super.dispatchKeyEvent(event) // typing into app drawer / search field
        }
        if (down && event.repeatCount == 0 && code == KeyEvent.KEYCODE_ESCAPE && DesktopController.handleEscForTaskbar()) {
            return true
        }
        if (top == null || DesktopController.textFocusOwner != null) return super.dispatchKeyEvent(event)
        DesktopController.forwardKey(top.id, event)
        return true
    }

    override fun dispatchGenericMotionEvent(ev: MotionEvent): Boolean {
        if (dev.kryvanta.olyvexis.game.GameModeController.onGamepadMotionEvent(ev)) return true
        return super.dispatchGenericMotionEvent(ev)
    }
}

private val setActionButtonMethod: java.lang.reflect.Method? by lazy {
    runCatching { MotionEvent::class.java.getMethod("setActionButton", Int::class.javaPrimitiveType) }.getOrNull()
}

private fun aspectScaleFactors(viewW: Int, viewH: Int, bufW: Int, bufH: Int): Pair<Float, Float> {
    if (viewW <= 0 || viewH <= 0 || bufW <= 0 || bufH <= 0) return 1f to 1f
    val viewAspect = viewW.toFloat() / viewH.toFloat()
    val bufAspect = bufW.toFloat() / bufH.toFloat()
    if (kotlin.math.abs(viewAspect - bufAspect) < 0.01f) return 1f to 1f
    return if (bufAspect > viewAspect) {
        1f to viewAspect / bufAspect
    } else {
        bufAspect / viewAspect to 1f
    }
}

private fun applyAspectTransform(view: TextureView, bufW: Int, bufH: Int) {
    if (view.width <= 0 || view.height <= 0 || bufW <= 0 || bufH <= 0) return
    val (sx, sy) = aspectScaleFactors(view.width, view.height, bufW, bufH)
    if (sx == 1f && sy == 1f) {
        view.setTransform(Matrix())
        return
    }
    val matrix = Matrix().apply {
        setScale(sx, sy, view.width / 2f, view.height / 2f)
    }
    view.setTransform(matrix)
}

private fun buildWindowMotionEvent(ev: MotionEvent, viewW: Int, viewH: Int, bufW: Int, bufH: Int): MotionEvent {
    val (sx, sy) = aspectScaleFactors(viewW, viewH, bufW, bufH)
    val renderW = (viewW * sx).coerceAtLeast(1f)
    val renderH = (viewH * sy).coerceAtLeast(1f)
    val offsetX = (viewW - renderW) / 2f
    val offsetY = (viewH - renderH) / 2f
    val maxX = (bufW - 1).coerceAtLeast(0).toFloat()
    val maxY = (bufH - 1).coerceAtLeast(0).toFloat()
    val count = ev.pointerCount
    val props = Array(count) { MotionEvent.PointerProperties() }
    val coords = Array(count) { MotionEvent.PointerCoords() }
    for (i in 0 until count) {
        ev.getPointerProperties(i, props[i])
        ev.getPointerCoords(i, coords[i])
        coords[i].x = ((ev.getX(i) - offsetX) / renderW * bufW).coerceIn(0f, maxX)
        coords[i].y = ((ev.getY(i) - offsetY) / renderH * bufH).coerceIn(0f, maxY)
    }
    val out = MotionEvent.obtain(
        ev.downTime, ev.eventTime, ev.action, count, props, coords,
        ev.metaState, ev.buttonState, 1f, 1f, 0, 0, ev.source, 0,
    )
    if ((ev.actionMasked == MotionEvent.ACTION_BUTTON_PRESS || ev.actionMasked == MotionEvent.ACTION_BUTTON_RELEASE) &&
        ev.actionButton != 0
    ) {
        runCatching { setActionButtonMethod?.invoke(out, ev.actionButton) }
    }
    return out
}

/**
 * TextureView (instead of SurfaceView, which mis-orders overlapping surfaces) rendering the
 * window's virtual display and forwarding touch/mouse input into it.
 */
@SuppressLint("ClickableViewAccessibility")
@Composable
internal fun AppSurface(window: AppWindow) {
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { ctx ->
            TextureView(ctx).apply {
                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    private var surface: Surface? = null

                    override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
                        val current = DesktopController.windows.value.firstOrNull { it.id == window.id } ?: window
                        texture.setDefaultBufferSize(current.bufferWidth, current.bufferHeight)
                        applyAspectTransform(this@apply, current.bufferWidth, current.bufferHeight)
                        this@apply.tag = intArrayOf(current.bufferWidth, current.bufferHeight, this@apply.width, this@apply.height)
                        surface = Surface(texture).also { DesktopController.attachSurface(window.id, it) }
                    }

                    override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) {
                        val current = DesktopController.windows.value.firstOrNull { it.id == window.id } ?: window
                        texture.setDefaultBufferSize(current.bufferWidth, current.bufferHeight)
                        applyAspectTransform(this@apply, current.bufferWidth, current.bufferHeight)
                        this@apply.tag = intArrayOf(current.bufferWidth, current.bufferHeight, width, height)
                    }

                    override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
                        val toRelease = surface
                        surface = null
                        DesktopController.detachSurface(window.id) {
                            toRelease?.release()
                            texture.release()
                        }
                        return false
                    }

                    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit
                }

                val forward = { ev: MotionEvent ->
                    if (ev.actionMasked == MotionEvent.ACTION_DOWN) DesktopController.focus(window.id)
                    val current = DesktopController.windows.value.firstOrNull { it.id == window.id }
                    val copy = buildWindowMotionEvent(
                        ev,
                        width,
                        height,
                        current?.bufferWidth ?: width,
                        current?.bufferHeight ?: height,
                    )
                    DesktopController.forwardMotion(window.id, copy)
                    copy.recycle()
                    true
                }
                setOnTouchListener { _, ev -> forward(ev) }
                // Mouse: hover and wheel scroll.
                setOnGenericMotionListener { _, ev -> forward(ev) }
                addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
                    val newW = right - left
                    val newH = bottom - top
                    if (newW > 0 && newH > 0 && (newW != oldRight - oldLeft || newH != oldBottom - oldTop)) {
                        val current = DesktopController.windows.value.firstOrNull { it.id == window.id } ?: window
                        surfaceTexture?.setDefaultBufferSize(current.bufferWidth, current.bufferHeight)
                        applyAspectTransform(this@apply, current.bufferWidth, current.bufferHeight)
                        this@apply.tag = intArrayOf(current.bufferWidth, current.bufferHeight, newW, newH)
                    }
                }
            }
        },
        update = { view ->
            // Guard SurfaceTexture buffer updates so Compose frames do not trigger unneeded reallocations.
            val prev = view.tag as? IntArray
            val bw = window.bufferWidth
            val bh = window.bufferHeight
            val vw = view.width
            val vh = view.height
            if (prev == null || prev[0] != bw || prev[1] != bh) {
                view.surfaceTexture?.setDefaultBufferSize(bw, bh)
            }
            if (prev == null || prev[0] != bw || prev[1] != bh || prev[2] != vw || prev[3] != vh) {
                applyAspectTransform(view, bw, bh)
                view.tag = intArrayOf(bw, bh, vw, vh)
            }
        },
    )
}
