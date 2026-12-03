package dev.kryvanta.olyvexis.desktop

import android.app.Application
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.media.ImageReader
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.HandlerThread
import android.provider.MediaStore
import android.util.Log
import android.view.Surface
import dev.kryvanta.olyvexis.R
import dev.kryvanta.olyvexis.shizuku.ShizukuManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Screenshots and screen recordings of the desktop (iDesk's ScreenRecorder): the Shizuku shell mirrors the desktop
 * display into an ImageReader (screenshot to Pictures/Olyvexis) or an H.264 encoder (recording to Movies/Olyvexis).
 * Needs Android 14+ for display mirroring. Video only, no sound.
 */
object ScreenCapture {
    private const val TAG = "Olyvexis/Capture"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private lateinit var app: Application

    fun init(context: Context) {
        app = context.applicationContext as Application
    }

    /** The desktop's display (set by DesktopActivity). */
    @Volatile var desktopDisplayId: Int = -1

    private val _recording = MutableStateFlow(false)
    val recording = _recording.asStateFlow()
    private var recorder: Recorder? = null

    val supported: Boolean get() = Build.VERSION.SDK_INT >= 34

    fun screenshot() {
        if (!checkReady(app)) return
        scope.launch {
            val result = runCatching { withContext(Dispatchers.IO) { capture(app) } }
            result.onSuccess { DesktopController.showToast(app.getString(R.string.capture_saved_screenshot)) }
                .onFailure {
                    Log.w(TAG, "Screenshot failed", it)
                    DesktopController.showToast(app.getString(R.string.capture_failed, it.message ?: it.javaClass.simpleName))
                }
        }
    }

    fun toggleRecording() {
        if (_recording.value) {
            val r = recorder ?: return
            recorder = null
            _recording.value = false
            scope.launch {
                runCatching { withContext(Dispatchers.IO) { r.stop() } }
                    .onSuccess { DesktopController.showToast(app.getString(R.string.capture_saved_recording)) }
                    .onFailure { DesktopController.showToast(app.getString(R.string.capture_failed, it.message ?: "")) }
            }
            return
        }
        if (!checkReady(app)) return
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { Recorder().also { it.start() } } }
                .onSuccess {
                    recorder = it
                    _recording.value = true
                    DesktopController.showToast(app.getString(R.string.capture_recording_started))
                }
                .onFailure {
                    Log.w(TAG, "Recording failed", it)
                    DesktopController.showToast(app.getString(R.string.capture_failed, it.message ?: it.javaClass.simpleName))
                }
        }
    }

    private fun checkReady(context: Context): Boolean {
        if (!supported) {
            DesktopController.showToast(context.getString(R.string.capture_needs_android14))
            return false
        }
        if (desktopDisplayId < 0) return false
        return true
    }

    private fun size(): Pair<Int, Int> {
        // Even sizes for the encoder; capped at 1920 on the long side to keep recordings light.
        val w = DesktopController.desktopWidth
        val h = DesktopController.desktopHeight
        val scale = minOf(1f, 1920f / maxOf(w, h))
        return ((w * scale).toInt() and 1.inv()) to ((h * scale).toInt() and 1.inv())
    }

    private suspend fun capture(context: Context) {
        val (w, h) = size()
        val thread = HandlerThread("olyvexis-shot").apply { start() }
        val reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
        var mirrorId = -1
        try {
            val frame = CompletableDeferred<Bitmap>()
            var frames = 0
            reader.setOnImageAvailableListener({ r ->
                val image = r.acquireLatestImage() ?: return@setOnImageAvailableListener
                try {
                    // The first frame can still be blank while the mirror starts.
                    if (++frames < 2 || frame.isCompleted) return@setOnImageAvailableListener
                    val plane = image.planes[0]
                    val rowPadding = plane.rowStride - plane.pixelStride * w
                    val padded = Bitmap.createBitmap(w + rowPadding / plane.pixelStride, h, Bitmap.Config.ARGB_8888)
                    padded.copyPixelsFromBuffer(plane.buffer)
                    frame.complete(if (padded.width == w) padded else Bitmap.createBitmap(padded, 0, 0, w, h))
                } finally {
                    image.close()
                }
            }, Handler(thread.looper))
            mirrorId = mirror(w, h, reader.surface)
            val bitmap = withTimeout(4000) { frame.await() }
            val uri = insert(context, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "Olyvexis ${stamp()}.png", "image/png", Environment.DIRECTORY_PICTURES)
            context.contentResolver.openOutputStream(uri)!!.use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            publish(context, uri)
        } finally {
            if (mirrorId >= 0) runCatching { ShizukuManager.withShell { it.releaseVirtualDisplay(mirrorId) } }
            reader.close()
            thread.quitSafely()
        }
    }

    private suspend fun mirror(w: Int, h: Int, surface: Surface): Int =
        ShizukuManager.withShell { it.createMirrorDisplay("Olyvexis capture", w, h, desktopDisplayId, surface) }

    private class Recorder {
        private val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        private lateinit var muxer: MediaMuxer
        private lateinit var uri: Uri
        private var mirrorId = -1
        private var drain: Thread? = null
        @Volatile private var track = -1

        suspend fun start() {
            val (w, h) = size()
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, 8_000_000)
                setInteger(MediaFormat.KEY_FRAME_RATE, 30)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
                // Repeat the last frame when the desktop is still, so the video keeps its length.
                setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 100_000)
            }
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val input = codec.createInputSurface()
            uri = insert(app, MediaStore.Video.Media.EXTERNAL_CONTENT_URI, "Olyvexis ${stamp()}.mp4", "video/mp4", Environment.DIRECTORY_MOVIES)
            val fd = app.contentResolver.openFileDescriptor(uri, "rw")!!
            muxer = MediaMuxer(fd.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            codec.start()
            mirrorId = mirror(w, h, input)
            drain = Thread({ drainLoop(fd) }, "olyvexis-rec").apply { start() }
        }

        private fun drainLoop(fd: android.os.ParcelFileDescriptor) {
            val info = MediaCodec.BufferInfo()
            try {
                while (true) {
                    val index = codec.dequeueOutputBuffer(info, 100_000)
                    when {
                        index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            track = muxer.addTrack(codec.outputFormat)
                            muxer.start()
                        }
                        index >= 0 -> {
                            val buf = codec.getOutputBuffer(index)
                            val config = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                            if (buf != null && info.size > 0 && track >= 0 && !config) {
                                muxer.writeSampleData(track, buf, info)
                            }
                            codec.releaseOutputBuffer(index, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                        }
                    }
                }
            } finally {
                runCatching { if (track >= 0) muxer.stop() }
                runCatching { muxer.release() }
                runCatching { fd.close() }
            }
        }

        suspend fun stop() {
            if (mirrorId >= 0) runCatching { ShizukuManager.withShell { it.releaseVirtualDisplay(mirrorId) } }
            runCatching { codec.signalEndOfInputStream() }
            drain?.join(5000)
            runCatching { codec.stop() }
            codec.release()
            publish(app, uri)
        }
    }

    private fun insert(context: Context, collection: Uri, name: String, mime: String, dir: String): Uri {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "$dir/Olyvexis")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        return context.contentResolver.insert(collection, values) ?: error("MediaStore insert failed")
    }

    private fun publish(context: Context, uri: Uri) {
        context.contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
    }

    private fun stamp() = SimpleDateFormat("yyyy-MM-dd HH.mm.ss", Locale.US).format(Date())
}
