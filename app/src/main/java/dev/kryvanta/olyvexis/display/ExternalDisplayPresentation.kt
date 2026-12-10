package dev.kryvanta.olyvexis.display

import android.app.Presentation
import android.content.Context
import android.graphics.Color
import android.os.Bundle
import android.view.Display
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.Window
import android.view.WindowManager

/**
 * Full-screen Presentation surface hosted directly on an external physical display.
 *
 * Used as a fallback on ROMs (such as Xiaomi HyperOS / Android 17) that block launching
 * secondary-display activities via `am start --display` or `ActivityOptions.setLaunchDisplayId`.
 * A private VirtualDisplay renders into this Surface without requiring root or shell display launch permissions.
 */
internal class ExternalDisplayPresentation(
    context: Context,
    display: Display,
    private val onSurfaceReady: (Surface) -> Unit,
    private val onSurfaceChanged: (Surface) -> Unit,
    private val onSurfaceDestroyed: () -> Unit,
) : Presentation(context, display) {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val surfaceView = SurfaceView(context).apply {
            setBackgroundColor(Color.BLACK)
            holder.addCallback(object : SurfaceHolder.Callback {
                private var notifiedReady = false

                override fun surfaceCreated(holder: SurfaceHolder) {
                    val surface = holder.surface ?: return
                    if (!notifiedReady) {
                        notifiedReady = true
                        onSurfaceReady(surface)
                    } else {
                        onSurfaceChanged(surface)
                    }
                }

                override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                    val surface = holder.surface ?: return
                    if (!notifiedReady) {
                        notifiedReady = true
                        onSurfaceReady(surface)
                    } else {
                        onSurfaceChanged(surface)
                    }
                }

                override fun surfaceDestroyed(holder: SurfaceHolder) {
                    onSurfaceDestroyed()
                }
            })
        }
        setContentView(surfaceView)
    }
}
