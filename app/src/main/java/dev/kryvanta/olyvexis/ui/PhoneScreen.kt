package dev.kryvanta.olyvexis.ui

import android.annotation.SuppressLint
import android.graphics.SurfaceTexture
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.viewinterop.AndroidView
import dev.kryvanta.olyvexis.input.InputEvent
import dev.kryvanta.olyvexis.input.MouseButton
import dev.kryvanta.olyvexis.shizuku.ShizukuManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger

/**
 * iDesk's laptop mode: "turn the iPhone sideways and it becomes the screen itself". While the desktop streams to a
 * laptop, the phone held sideways shows the same desktop (a mirror of its display) and touching it points and
 * clicks there; the laptop's keyboard and mouse keep working. Needs Android 14+ for mirroring.
 */
@SuppressLint("ClickableViewAccessibility")
@Composable
fun PhoneScreen(displayId: Int, width: Int, height: Int, onInput: (InputEvent) -> Unit) {
    val scope = rememberCoroutineScope()
    val currentWidth by rememberUpdatedState(width)
    val currentHeight by rememberUpdatedState(height)
    val mirrorId = remember { AtomicInteger(-1) }
    val createJob = remember { arrayOfNulls<Job>(1) }
    fun release() {
        createJob[0]?.cancel()
        createJob[0] = null
        val id = mirrorId.getAndSet(-1)
        if (id >= 0) {
            scope.launch(Dispatchers.IO + NonCancellable) {
                runCatching { ShizukuManager.withShell { it.releaseVirtualDisplay(id) } }
            }
        }
    }
    DisposableEffect(displayId) {
        onDispose { release() }
    }
    Box(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding(), contentAlignment = Alignment.Center) {
        AndroidView(
            modifier = Modifier.aspectRatio(width.toFloat() / height),
            factory = { ctx ->
                TextureView(ctx).apply {
                    surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                        private var surface: Surface? = null
                        override fun onSurfaceTextureAvailable(texture: SurfaceTexture, w: Int, h: Int) {
                            val cw = currentWidth
                            val ch = currentHeight
                            texture.setDefaultBufferSize(cw, ch)
                            val s = Surface(texture).also { surface = it }
                            createJob[0]?.cancel()
                            createJob[0] = scope.launch {
                                val created = runCatching {
                                    ShizukuManager.withShell { it.createMirrorDisplay("Olyvexis phone screen", cw, ch, displayId, s) }
                                }.getOrDefault(-1)
                                if (created >= 0 && !mirrorId.compareAndSet(-1, created)) {
                                    withContext(Dispatchers.IO + NonCancellable) {
                                        runCatching { ShizukuManager.withShell { it.releaseVirtualDisplay(created) } }
                                    }
                                }
                            }
                        }
                        override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, w: Int, h: Int) = Unit
                        override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
                            release()
                            surface?.release()
                            surface = null
                            return true
                        }
                        override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit
                    }
                    // A touch is a click where you touch, and dragging drags (one finger only).
                    setOnTouchListener { v, ev ->
                        if (v.width <= 0 || v.height <= 0) return@setOnTouchListener true
                        val x = ev.x / v.width * currentWidth
                        val y = ev.y / v.height * currentHeight
                        when (ev.actionMasked) {
                            MotionEvent.ACTION_DOWN -> {
                                onInput(InputEvent.PointerAt(x, y))
                                onInput(InputEvent.Button(MouseButton.Primary, pressed = true))
                            }
                            MotionEvent.ACTION_MOVE -> onInput(InputEvent.PointerAt(x, y))
                            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                                onInput(InputEvent.PointerAt(x, y))
                                onInput(InputEvent.Button(MouseButton.Primary, pressed = false))
                            }
                        }
                        true
                    }
                }
            },
        )
    }
}
