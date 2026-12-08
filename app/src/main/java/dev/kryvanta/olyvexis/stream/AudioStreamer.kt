package dev.kryvanta.olyvexis.stream

import android.os.ParcelFileDescriptor
import android.util.Log
import dev.kryvanta.olyvexis.shizuku.ShizukuManager
import java.io.InputStream
import kotlin.concurrent.thread

/**
 * Streams PCM audio captured by [ShellService] over a pipe to [StreamServer] clients.
 */
internal class AudioStreamer {
    private var readPfd: ParcelFileDescriptor? = null
    private var worker: Thread? = null
    @Volatile private var running = false

    suspend fun start(onChunk: (pcm: ByteArray, sampleRate: Int, channels: Int) -> Unit): Pair<Int, Int>? {
        stop()
        for ((sr, ch) in CONFIGS) {
            val pfd = runCatching { ShizukuManager.withShell { it.startAudioCapture(sr, ch) } }
                .onFailure { Log.w(TAG, "startAudioCapture($sr, $ch) failed", it) }
                .getOrNull() ?: continue
            readPfd = pfd
            running = true
            val chunkBytes = (sr / 50) * ch * 2
            worker = thread(name = "olyvexis-audio-read", isDaemon = true) {
                val input = ParcelFileDescriptor.AutoCloseInputStream(pfd)
                val buf = ByteArray(chunkBytes)
                var silentCount = 0
                try {
                    while (running) {
                        val read = readFull(input, buf)
                        if (read <= 0) break
                        if (isZero(buf, read)) {
                            if (++silentCount > 10) continue
                        } else {
                            silentCount = 0
                        }
                        val payload = if (read == buf.size) buf.copyOf() else buf.copyOf(read)
                        onChunk(payload, sr, ch)
                    }
                } catch (_: Exception) {
                    // Pipe closed when stopping audio stream.
                } finally {
                    running = false
                    runCatching { input.close() }
                    runCatching { pfd.close() }
                }
            }
            return sr to ch
        }
        return null
    }

    suspend fun stop() {
        running = false
        runCatching { readPfd?.close() }
        readPfd = null
        worker?.join(500)
        worker = null
        runCatching { ShizukuManager.withShell { it.stopAudioCapture() } }
    }

    private fun readFull(input: InputStream, buf: ByteArray): Int {
        var total = 0
        while (running && total < buf.size) {
            val n = input.read(buf, total, buf.size - total)
            if (n < 0) return if (total > 0) total else -1
            total += n
        }
        return total
    }

    private fun isZero(buf: ByteArray, len: Int): Boolean {
        for (i in 0 until len) {
            if (buf[i] != 0.toByte()) return false
        }
        return true
    }

    private companion object {
        const val TAG = "Olyvexis/Audio"
        val CONFIGS = listOf(48_000 to 2, 44_100 to 2, 48_000 to 1)
    }
}
