package dev.kryvanta.olyvexis.stream

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Bundle
import android.util.Log
import android.view.Surface
import kotlin.concurrent.thread

/**
 * H.264 encoder using MediaCodec. The virtual display renders directly into [inputSurface].
 *
 * Output packets are Annex B (00 00 00 01 start codes). SPS/PPS is emitted once in
 * [EncodedPacket.isConfig]; StreamServer prepends it before each keyframe.
 */
class VideoEncoder(
    private val width: Int,
    private val height: Int,
    private val bitRate: Int = 8_000_000,
    private val frameRate: Int = 60,
) {
    private var codec: MediaCodec? = null
    private var worker: Thread? = null
    @Volatile private var running = false

    lateinit var inputSurface: Surface
        private set

    fun prepare(): Surface {
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        try {
            try {
                codec.configure(format(withProfile = true), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            } catch (e: Exception) {
                // Some encoders reject KEY_PROFILE/KEY_LOW_LATENCY: fall back to minimal config.
                Log.w(TAG, "Full encoder config rejected, trying the minimal one", e)
                codec.reset()
                codec.configure(format(withProfile = false), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            }
            inputSurface = codec.createInputSurface()
            this.codec = codec
            return inputSurface
        } catch (t: Throwable) {
            runCatching { codec.release() }
            throw t
        }
    }

    private fun format(withProfile: Boolean) =
        MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, bitRate)
            setInteger(MediaFormat.KEY_FRAME_RATE, frameRate)
            // Periodic keyframes let a slow client recover quickly if it missed a frame.
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            // Repeat last frame after ~1 frame interval when idle so MSE/WebCodecs flush immediately.
            setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 66_000)
            setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
            if (withProfile) {
                // Baseline profile: no B-frames, low latency, universally supported by WebCodecs.
                setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline)
                setInteger(MediaFormat.KEY_LEVEL, avcLevel(width, height, frameRate))
                setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
                setInteger(MediaFormat.KEY_PRIORITY, 0)
                setInteger(MediaFormat.KEY_OPERATING_RATE, frameRate)
            }
        }

    /** Runs the encoding loop on a dedicated thread; [onPacket] is invoked on that thread. */
    fun start(onPacket: (EncodedPacket) -> Unit) {
        val codec = checkNotNull(codec) { "prepare() was not called" }
        codec.start()
        running = true
        worker = thread(name = "h264-encoder") {
            val info = MediaCodec.BufferInfo()
            while (running) {
                try {
                    val t0 = System.nanoTime()
                    val index = codec.dequeueOutputBuffer(info, 100_000)
                    if (index < 0) {
                        if (System.nanoTime() - t0 < 2_000_000L) Thread.sleep(4)
                        continue
                    }
                    val buffer = codec.getOutputBuffer(index)
                    if (buffer != null && info.size > 0) {
                        val data = ByteArray(info.size)
                        buffer.position(info.offset)
                        buffer.get(data)
                        onPacket(
                            EncodedPacket(
                                data = data,
                                ptsUs = info.presentationTimeUs,
                                isKeyFrame = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0,
                                isConfig = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0,
                            ),
                        )
                    }
                    codec.releaseOutputBuffer(index, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                } catch (_: IllegalStateException) {
                    break // codec stopped
                }
            }
        }
    }

    /** Pause or resume encoder input when no clients are watching to reduce heat and CPU load. */
    fun setSuspended(suspended: Boolean) {
        runCatching {
            codec?.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_SUSPEND, if (suspended) 1 else 0) })
            if (!suspended) requestKeyFrame()
        }.onFailure { android.util.Log.w(TAG, "setSuspended($suspended) failed", it) }
    }

    /** Request an immediate keyframe (for new clients or packet loss recovery). */
    fun requestKeyFrame() {
        runCatching {
            codec?.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) })
        }.onFailure { android.util.Log.w(TAG, "requestKeyFrame failed", it) }
    }

    fun stop() {
        running = false
        worker?.join(1_000)
        worker = null
        codec?.run {
            runCatching { stop() }
            runCatching { release() }
        }
        codec = null
        if (::inputSurface.isInitialized) runCatching { inputSurface.release() }
    }

    companion object {
        private const val TAG = "Olyvexis/Encoder"

        /** Selectable frame rates, highest first. */
        val FRAME_RATES = listOf(120, 60, 30)

        /** Lowest H.264 level that allows this size and rate; a lower one makes encoders cut quality or refuse. */
        internal fun avcLevel(width: Int, height: Int, frameRate: Int): Int {
            val macroblocks = ((width + 15) / 16) * ((height + 15) / 16)
            val perSecond = macroblocks * frameRate
            return when {
                macroblocks <= 8_192 && perSecond <= 245_760 -> MediaCodecInfo.CodecProfileLevel.AVCLevel41
                macroblocks <= 8_704 && perSecond <= 522_240 -> MediaCodecInfo.CodecProfileLevel.AVCLevel42
                perSecond <= 983_040 -> MediaCodecInfo.CodecProfileLevel.AVCLevel51
                else -> MediaCodecInfo.CodecProfileLevel.AVCLevel52
            }
        }

        /**
         * Highest of [FRAME_RATES], up to [target], supported by an H.264 encoder at this resolution, or null
         * if unsupported. Budget devices often cap at 1280x720@30.
         */
        fun supportedFrameRate(width: Int, height: Int, target: Int): Int? {
            val encoders = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { info ->
                info.isEncoder && info.supportedTypes.any { it.equals(MediaFormat.MIMETYPE_VIDEO_AVC, ignoreCase = true) }
            }
            for (fps in FRAME_RATES.filter { it <= target }) {
                val ok = encoders.any { info ->
                    runCatching {
                        info.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC).videoCapabilities
                            .areSizeAndRateSupported(width, height, fps.toDouble())
                    }.getOrDefault(false)
                }
                if (ok) return fps
            }
            // Encoder exists but does not advertise capabilities (common on custom ROMs): try 30 fps.
            return if (encoders.isNotEmpty()) 30 else null
        }
    }
}

class EncodedPacket(val data: ByteArray, val ptsUs: Long, val isKeyFrame: Boolean, val isConfig: Boolean)
