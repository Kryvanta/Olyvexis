package dev.kryvanta.olyvexis.update

import android.app.ActivityManager
import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Build
import dev.kryvanta.olyvexis.BuildConfig
import dev.kryvanta.olyvexis.shizuku.ShizukuState
import dev.kryvanta.olyvexis.stream.StreamSession
import dev.kryvanta.olyvexis.stream.StreamState
import kotlin.math.roundToInt

/**
 * Generates a one-tap plaintext diagnostic summary for Olyvexis support and debugging.
 */
object OlyvexisDiagnostics {

    fun buildReport(context: Context, shizuku: ShizukuState): String {
        val app = context.applicationContext
        val am = app.getSystemService(ActivityManager::class.java)
        val memInfo = ActivityManager.MemoryInfo()
        val hasMem = am != null && runCatching { am.getMemoryInfo(memInfo) }.isSuccess

        val dm = app.getSystemService(DisplayManager::class.java)
        val displays = dm?.displays?.joinToString("; ") { d ->
            @Suppress("DEPRECATION")
            val w = d.mode.physicalWidth
            val h = d.mode.physicalHeight
            val hz = d.mode.refreshRate.roundToInt()
            "id=${d.displayId} ${w}x${h}@${hz}Hz"
        }.orEmpty()

        val streamDesc = when (val st = StreamSession.state.value) {
            StreamState.Idle -> "idle"
            StreamState.Starting -> "starting"
            is StreamState.Running -> "running (${st.width}x${st.height}@${st.frameRate}fps, clients=${st.clients})"
            is StreamState.Failed -> "failed (${st.message})"
        }

        return buildString {
            appendLine("Olyvexis Diagnostics v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE}) / ${Runtime.getRuntime().availableProcessors()} CPU")
            appendLine("OS: Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            if (hasMem && memInfo.totalMem > 0L) {
                val totalMb = memInfo.totalMem shr 20
                val availMb = memInfo.availMem shr 20
                val usedMb = (totalMb - availMb).coerceAtLeast(0L)
                appendLine("RAM: $usedMb/$totalMb MB")
            }
            appendLine("Privilege: Shizuku=$shizuku")
            appendLine("Stream: $streamDesc | Quality=${StreamSession.quality.value.key}")
            if (displays.isNotEmpty()) {
                appendLine("Displays: $displays")
            }
        }.trim()
    }
}
