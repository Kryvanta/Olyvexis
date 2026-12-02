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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.viewinterop.AndroidView
import dev.kryvanta.olyvexis.input.InputEvent
import dev.kryvanta.olyvexis.input.MouseButton
import dev.kryvanta.olyvexis.shizuku.ShizukuManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * iDesk's laptop mode: "turn the iPhone sideways and it becomes the screen itself". While the desktop streams to a
 * laptop, the phone held sideways shows the same desktop (a mirror of its display) and touching it points and
 * clicks there; the laptop's keyboard and mouse keep working. Needs Android 14+ for mirroring.
 */
@SuppressLint("ClickableViewAccessibility")
@Composable
fun PhoneScreen(displayId: Int, width: Int, height: Int, onInput: (InputEvent) -> Unit) {
    val scope = remember { CoroutineScope(SupervisorJob() + Dispatchers.Main) }
    val mirror = remember { intArrayOf(-1) }
    fun release() {
        val id = mirror[0]
        mirror[0] = -1
        if (id >= 0) CoroutineScope(Dispatchers.IO).launch { runCatching { ShizukuManager.withShell { it.releaseVirtualDisplay(id) } } }
    }
    DisposableEffect(displayId) {
        onDispose {
            release()
            scope.cancel()
        }
    }
    Box(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding(), contentAlignment = Alignment.Center) {
        AndroidView(
            modifier = Modifier.aspectRatio(width.toFloat() / height),
            factory = { ctx ->
                TextureView(ctx).apply {
                    surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                        private var surface: Surface? = null
                        override fun onSurfaceTextureAvailable(texture: SurfaceTexture, w: Int, h: Int) {
                            texture.setDefaultBufferSize(width, height)
                            val s = Surface(texture).also { surface = it }
                            scope.launch {
                                mirror[0] = runCatching {
                                    ShizukuManager.withShell { it.createMirrorDisplay("Olyvexis phone screen", width, height, displayId, s) }
                                }.getOrDefault(-1)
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
                        val x = ev.x / v.width * width
                        val y = ev.y / v.height * height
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
