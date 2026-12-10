package dev.kryvanta.olyvexis.display

import android.app.Presentation
import android.content.Context
import android.graphics.Color
import android.graphics.SurfaceTexture
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.Display
import android.view.Surface
import android.view.TextureView
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

/**
 * Full-screen Presentation surface hosted directly on an external physical display.
 *
 * Used as a fallback on ROMs (such as Xiaomi HyperOS / Android 17) that block launching
 * secondary-display activities via `am start --display` or `ActivityOptions.setLaunchDisplayId`.
 * A private VirtualDisplay renders into this TextureView Surface without requiring root or shell
 * display launch permissions, avoiding SurfaceView hole-punch/Z-order black-screen issues.
 */
internal class ExternalDisplayPresentation(
    context: Context,
    display: Display,
    private val targetWidth: Int,
    private val targetHeight: Int,
    private val onSurfaceReady: (Surface) -> Unit,
    private val onSurfaceChanged: (Surface) -> Unit,
    private val onSurfaceDestroyed: (Surface) -> Unit,
) : Presentation(context, display) {

    private var activeSurface: Surface? = null
    private var notifiedReady = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        window?.let { win ->
            win.setBackgroundDrawable(ColorDrawable(Color.BLACK))
            win.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            win.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            win.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            WindowCompat.setDecorFitsSystemWindows(win, false)
            WindowInsetsControllerCompat(win, win.decorView).apply {
                hide(WindowInsetsCompat.Type.systemBars())
                systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        }
        val textureView = TextureView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
                    texture.setDefaultBufferSize(targetWidth, targetHeight)
                    activeSurface?.release()
                    val surface = Surface(texture).also { activeSurface = it }
                    if (!notifiedReady) {
                        notifiedReady = true
                        onSurfaceReady(surface)
                    } else {
                        onSurfaceChanged(surface)
                    }
                }

                override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) {
                    texture.setDefaultBufferSize(targetWidth, targetHeight)
                }

                override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
                    val old = activeSurface
                    activeSurface = null
                    if (old != null) {
                        onSurfaceDestroyed(old)
                    }
                    return true
                }

                override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit
            }
        }
        setContentView(textureView)
    }
}
