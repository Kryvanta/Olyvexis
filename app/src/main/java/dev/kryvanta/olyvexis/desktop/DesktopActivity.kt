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
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.Lifecycle
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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

        /**
         * Draw one fresh frame. Some encoders (Qualcomm on HONOR) ignore KEY_REPEAT_PREVIOUS_FRAME_AFTER, so a
         * viewer that connects while the desktop is idle would otherwise wait for the next change to see anything.
         */
        internal fun redraw() {
            pointerHandler.post { pointerHost?.get()?.window?.decorView?.invalidate() }
        }

        /**
         * Deliver mouse events to our own desktop without going through InputDispatcher, for devices where
         * injecting them is unsafe ([dev.kryvanta.olyvexis.input.InputCompat]). App windows under the pointer
         * turn them into touches before injecting (see [DesktopController.forwardMotion]).
         */
        internal fun postPointer(
            displayId: Int, action: Int, x: Float, y: Float, downTime: Long, buttons: Int,
            vscroll: Float = 0f, hscroll: Float = 0f,
        ) {
            pointerHandler.post {
                val host = pointerHost?.get() ?: return@post
                if (host.homeDisplayId != displayId || host.isFinishing || host.movedAway() ||
                    !host.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
                ) return@post
                val mouse = MotionEvent.PointerProperties().apply {
                    id = 0
                    toolType = MotionEvent.TOOL_TYPE_MOUSE
                }
                val point = MotionEvent.PointerCoords().apply {
                    this.x = x
                    this.y = y
                    pressure = if (buttons != 0) 1f else 0f
                    setAxisValue(MotionEvent.AXIS_VSCROLL, vscroll)
                    setAxisValue(MotionEvent.AXIS_HSCROLL, hscroll)
                }
                val event = MotionEvent.obtain(
                    downTime, SystemClock.uptimeMillis(), action, 1, arrayOf(mouse), arrayOf(point),
                    0, buttons, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0,
                )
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

    override fun dispatchGenericMotionEvent(ev: MotionEvent): Boolean =
        dev.kryvanta.olyvexis.input.GamepadInput.onMotion(ev) || super.dispatchGenericMotionEvent(ev)

    override fun onResume() {
        super.onResume()
        if (movedAway()) finish()
    }

    override fun onDestroy() {
        if (pointerHost?.get() === this) pointerHost = null
        DesktopController.wallpaperPicker = null
        WidgetStore.permissionRequester = null
        if (ScreenCapture.desktopDisplayId == homeDisplayId) {
            if (ScreenCapture.recording.value) ScreenCapture.toggleRecording()
            ScreenCapture.desktopDisplayId = -1
        }
        getSystemService(DisplayManager::class.java).unregisterDisplayListener(displayListener)
        super.onDestroy()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        homeDisplayId = display?.displayId ?: Display.INVALID_DISPLAY
        ScreenCapture.desktopDisplayId = homeDisplayId
        val picker = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            if (uri != null) DesktopController.setPhotoWallpaper(this, uri)
        }
        val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) WidgetStore.refresh(this, force = true)
        }
        var asked = emptySet<String>()
        WidgetStore.permissionRequester = { p ->
            // Ask once per desktop session; the widget explains what is missing otherwise.
            if (p !in asked) {
                asked = asked + p
                runOnUiThread { permission.launch(p) }
            }
        }
        DesktopController.wallpaperPicker = {
            picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }
        if (homeDisplayId == Display.DEFAULT_DISPLAY) {
            finish() // never show desktop on the phone screen
            return
        }
        getSystemService(DisplayManager::class.java).registerDisplayListener(displayListener, Handler(Looper.getMainLooper()))
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
        androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).apply {
            hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        setContent {
            val userScale by DesktopController.displayScale.collectAsState()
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
     * - Alt+F4: close window; Alt+Tab (when forwarded by browser): switch window
     * - Esc: close app drawer / overlays
     */
    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (dev.kryvanta.olyvexis.input.GamepadInput.onKey(event)) return true
        val code = event.keyCode
        val down = event.action == KeyEvent.ACTION_DOWN
        val isMetaKey = code == KeyEvent.KEYCODE_META_LEFT || code == KeyEvent.KEYCODE_META_RIGHT
        if (isMetaKey) {
            if (down && event.repeatCount == 0) metaUsedWithOther = false
            if (!down && !metaUsedWithOther) {
                DesktopController.drawerOpen.value = !DesktopController.drawerOpen.value
            }
            return true
        }
        if (DesktopController.lockOpen.value) {
            if (down && (code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_SPACE)) {
                DesktopController.lockOpen.value = false
            }
            return true
        }
        val top = DesktopController.topWindow()
        if (event.isMetaPressed && down) {
            metaUsedWithOther = true
            DesktopController.metaShortcut(code, shift = event.isShiftPressed, ctrl = event.isCtrlPressed)
            return true
        }
        if (event.isMetaPressed) return true
        if (down && event.isAltPressed && code == KeyEvent.KEYCODE_F4) {
            top?.let { DesktopController.close(it.id) }
            return true
        }
        if (down && event.isAltPressed && code == KeyEvent.KEYCODE_TAB) {
            DesktopController.cycle()
            return true
        }
        if (DesktopController.drawerOpen.value || DesktopController.spotlightOpen.value ||
            DesktopController.shortcutsOpen.value || DesktopController.settingsOpen.value ||
            DesktopController.clipboardOpen.value || DesktopController.contextMenu.value != null ||
            DesktopController.quickPanelOpen.value
        ) {
            if (down && code == KeyEvent.KEYCODE_ESCAPE) {
                DesktopController.closeOverlays()
                return true
            }
            return super.dispatchKeyEvent(event) // typing into app drawer / search field
        }
        if (top == null || DesktopController.textFocusOwner != null) return super.dispatchKeyEvent(event)
        DesktopController.forwardKey(top.id, event)
        return true
    }
}

private fun applyAspectTransform(view: TextureView, bufW: Int, bufH: Int) {
    if (view.width <= 0 || view.height <= 0 || bufW <= 0 || bufH <= 0) return
    val viewAspect = view.width.toFloat() / view.height.toFloat()
    val bufAspect = bufW.toFloat() / bufH.toFloat()
    if (kotlin.math.abs(viewAspect - bufAspect) < 0.01f) {
        view.setTransform(Matrix())
        return
    }
    val (sx, sy) = if (bufAspect > viewAspect) {
        1f to viewAspect / bufAspect
    } else {
        bufAspect / viewAspect to 1f
    }
    val matrix = Matrix().apply {
        setScale(sx, sy, view.width / 2f, view.height / 2f)
    }
    view.setTransform(matrix)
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
                        surface = Surface(texture).also { DesktopController.attachSurface(window.id, it) }
                    }

                    override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) {
                        val current = DesktopController.windows.value.firstOrNull { it.id == window.id } ?: window
                        texture.setDefaultBufferSize(current.bufferWidth, current.bufferHeight)
                        applyAspectTransform(this@apply, current.bufferWidth, current.bufferHeight)
                    }

                    override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
                        DesktopController.detachSurface(window.id)
                        surface?.release()
                        surface = null
                        return true
                    }

                    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit
                }

                val forward = { ev: MotionEvent ->
                    if (ev.actionMasked == MotionEvent.ACTION_DOWN) DesktopController.focus(window.id)
                    // View coordinates -> virtual display coordinates (differ during live resize).
                    val current = DesktopController.windows.value.firstOrNull { it.id == window.id }
                    val copy = MotionEvent.obtain(ev)
                    if (current != null && width > 0 && height > 0) {
                        copy.transform(Matrix().apply { setScale(current.bufferWidth.toFloat() / width, current.bufferHeight.toFloat() / height) })
                    }
                    DesktopController.forwardMotion(window.id, copy)
                    copy.recycle()
                    true
                }
                setOnTouchListener { _, ev -> forward(ev) }
                // Mouse: hover and wheel scroll.
                setOnGenericMotionListener { _, ev -> forward(ev) }
            }
        },
        update = { view ->
            // Update buffer size to match the resized virtual display.
            view.surfaceTexture?.setDefaultBufferSize(window.bufferWidth, window.bufferHeight)
            applyAspectTransform(view, window.bufferWidth, window.bufferHeight)
        },
    )
}
