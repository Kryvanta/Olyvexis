package dev.kryvanta.olyvexis.update

import android.app.ActivityManager
import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Build
import dev.kryvanta.olyvexis.BuildConfig
import dev.kryvanta.olyvexis.shizuku.ShizukuManager
import dev.kryvanta.olyvexis.shizuku.ShizukuState
import dev.kryvanta.olyvexis.stream.StreamSession
import dev.kryvanta.olyvexis.stream.StreamState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * Generates a one-tap plaintext diagnostic summary for Olyvexis support and debugging.
 */
object OlyvexisDiagnostics {

    internal data class DropboxEntry(val date: String, val time: String, val tag: String)

    private val DROPBOX_LINE = Regex("""^(\d{4}-\d{2}-\d{2})\s+(\d{2}:\d{2}:\d{2})\s+([A-Za-z0-9_]+)\b""")
    private val PRIMARY_CRASH_TAGS = listOf(
        "system_server_crash",
        "system_server_watchdog",
        "system_server_native_crash",
    )
    private val SECONDARY_CRASH_TAGS = listOf(
        "SYSTEM_TOMBSTONE",
        "SYSTEM_RESTART",
    )
    private const val MAX_CRASH_LINES = 90
    private const val MAX_CRASH_CHARS = 5_000

    internal fun pickLatestSystemCrashEntry(dropboxIndex: String): DropboxEntry? {
        var bestPrimary: DropboxEntry? = null
        var bestPrimaryRank = Int.MAX_VALUE
        var bestSecondary: DropboxEntry? = null
        var bestSecondaryRank = Int.MAX_VALUE
        for (raw in dropboxIndex.lineSequence()) {
            val m = DROPBOX_LINE.find(raw.trimStart()) ?: continue
            val entry = DropboxEntry(m.groupValues[1], m.groupValues[2], m.groupValues[3])
            val primaryRank = PRIMARY_CRASH_TAGS.indexOf(entry.tag)
            if (primaryRank >= 0) {
                val cmp = bestPrimary?.let { compareTimestamps(entry, it) } ?: 1
                if (cmp > 0 || (cmp == 0 && primaryRank < bestPrimaryRank)) {
                    bestPrimary = entry
                    bestPrimaryRank = primaryRank
                }
            } else {
                val secondaryRank = SECONDARY_CRASH_TAGS.indexOf(entry.tag)
                if (secondaryRank >= 0) {
                    val cmp = bestSecondary?.let { compareTimestamps(entry, it) } ?: 1
                    if (cmp > 0 || (cmp == 0 && secondaryRank < bestSecondaryRank)) {
                        bestSecondary = entry
                        bestSecondaryRank = secondaryRank
                    }
                }
            }
        }
        return bestPrimary ?: bestSecondary
    }

    private fun compareTimestamps(a: DropboxEntry, b: DropboxEntry): Int {
        val d = a.date.compareTo(b.date)
        return if (d != 0) d else a.time.compareTo(b.time)
    }

    private fun trimCrashOutput(text: String): String {
        val lines = text.trim().lines()
        val sliced = lines.take(MAX_CRASH_LINES).joinToString("\n")
        return if (sliced.length > MAX_CRASH_CHARS) {
            sliced.take(MAX_CRASH_CHARS) + "\n... (truncated)"
        } else if (lines.size > MAX_CRASH_LINES) {
            sliced + "\n... (truncated)"
        } else {
            sliced
        }
    }

    /**
     * Reads the most recent system_server crash/watchdog/tombstone entry from Android DropBox via
     * Shizuku so DeadSystemException reports include the actual system_server fault.
     */
    suspend fun readLastSystemServerCrash(): String? = withContext(Dispatchers.IO) {
        if (ShizukuManager.state.value != ShizukuState.Ready) return@withContext null
        val index = runCatching { ShizukuManager.runCommand("dumpsys dropbox", 4_000L) }.getOrNull()
        val entry = index?.takeIf { it.isSuccess }?.stdout?.let(::pickLatestSystemCrashEntry)
        if (entry != null) {
            val detail = runCatching {
                ShizukuManager.runCommand("dumpsys dropbox --print ${entry.date} ${entry.time} ${entry.tag}", 5_000L)
            }.getOrNull()
            val body = detail?.takeIf { it.isSuccess }?.stdout?.trim().orEmpty()
            if (body.isNotEmpty()) {
                return@withContext "SystemServerCrash: ${entry.date} ${entry.time} ${entry.tag}\n${trimCrashOutput(body)}"
            }
        }
        val crashLog = runCatching { ShizukuManager.runCommand("logcat -b crash -d -t 60", 3_000L) }.getOrNull()
        val fallback = crashLog?.takeIf { it.isSuccess }?.stdout?.trim().orEmpty()
        if (fallback.isNotEmpty()) {
            return@withContext "CrashLogcat:\n${trimCrashOutput(fallback)}"
        }
        null
    }

    suspend fun buildFullReport(context: Context, shizuku: ShizukuState): String {
        val base = buildReport(context, shizuku)
        if (shizuku != ShizukuState.Ready) return base
        val sysCrash = readLastSystemServerCrash() ?: return base
        return "$base\n\n$sysCrash"
    }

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
            val uidPart = ShizukuManager.serverUid()?.let { "(uid=$it)" }.orEmpty()
            appendLine("Privilege: Shizuku=$shizuku$uidPart | Shortcuts=${if (dev.kryvanta.olyvexis.input.ShortcutKeyService.isConnected) "bound" else "unbound"}")
            appendLine("Stream: $streamDesc | Quality=${StreamSession.quality.value.key}")
            if (displays.isNotEmpty()) {
                appendLine("Displays: $displays")
            }
            val externalDevices = android.view.InputDevice.getDeviceIds()
                .toList()
                .mapNotNull { android.view.InputDevice.getDevice(it) }
                .filter { !it.isVirtual && (it.isExternal || it.keyboardType == android.view.InputDevice.KEYBOARD_TYPE_ALPHABETIC) }
                .joinToString("; ") { d -> "${d.name} (kb=${d.keyboardType}, ext=${d.isExternal})" }
            if (externalDevices.isNotEmpty()) {
                appendLine("InputDevices: $externalDevices")
            }
        }.trim()
    }
}
