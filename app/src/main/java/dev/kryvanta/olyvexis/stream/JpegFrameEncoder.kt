package dev.kryvanta.olyvexis.stream

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.PixelFormat
import android.graphics.Rect
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import java.io.ByteArrayOutputStream

/**
 * Lightweight JPEG frame encoder backed by [ImageReader] for older Smart TV browsers that do not
 * support WebCodecs or MSE. Captures the virtual display surface, downscales if wider than
 * [maxOutputWidth], and compresses frames on a dedicated background thread.
 */
class JpegFrameEncoder(
    val width: Int,
    val height: Int,
    private val frameRate: Int = 24,
    private val jpegQuality: Int = 72,
    private val maxOutputWidth: Int = 1280,
) {
    private var reader: ImageReader? = null
    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private var rawBitmap: Bitmap? = null
    private var outBitmap: Bitmap? = null
    private var outCanvas: Canvas? = null
    private val baos = ByteArrayOutputStream(64 * 1024)
    private var onFrame: ((ByteArray) -> Unit)? = null
    private var lastEncodeMs = 0L
    private var drainScheduled = false
    @Volatile private var running = false
    @Volatile private var suspended = false
    @Volatile private var lastJpeg: ByteArray? = null

    private val minIntervalMs = (1000L / frameRate.coerceIn(5, 30)).coerceAtLeast(33L)
    private val outWidth: Int
    private val outHeight: Int

    init {
        if (width > maxOutputWidth && width > 0 && height > 0) {
            outWidth = maxOutputWidth
            outHeight = ((height.toLong() * maxOutputWidth) / width).toInt().coerceAtLeast(2)
        } else {
            outWidth = width
            outHeight = height
        }
    }

    lateinit var inputSurface: Surface
        private set

    fun prepare(): Surface {
        val ht = HandlerThread("jpeg-encoder").apply { start() }
        val h = Handler(ht.looper)
        val ir = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        thread = ht
        handler = h
        reader = ir
        inputSurface = ir.surface
        return inputSurface
    }

    fun start(onFrame: (ByteArray) -> Unit) {
        val ir = checkNotNull(reader) { "prepare() was not called" }
        val h = checkNotNull(handler) { "prepare() was not called" }
        this.onFrame = onFrame
        running = true
        ir.setOnImageAvailableListener({ r ->
            if (!running) {
                runCatching { r.acquireLatestImage()?.close() }
                return@setOnImageAvailableListener
            }
            if (suspended) {
                runCatching { r.acquireLatestImage()?.close() }
                return@setOnImageAvailableListener
            }
            val now = SystemClock.elapsedRealtime()
            val waitMs = minIntervalMs - (now - lastEncodeMs)
            if (waitMs <= 0L) {
                drainLatest(r)
            } else if (!drainScheduled) {
                drainScheduled = true
                h.postDelayed({
                    drainScheduled = false
                    if (running && !suspended) drainLatest(r)
                }, waitMs)
            }
        }, h)
    }

    private fun drainLatest(ir: ImageReader) {
        val image = try {
            ir.acquireLatestImage()
        } catch (e: Exception) {
            Log.w(TAG, "acquireLatestImage failed", e)
            null
        } ?: return
        try {
            val plane = image.planes[0]
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val buffer = plane.buffer
            val rowWidth = if (pixelStride > 0) rowStride / pixelStride else width
            var raw = rawBitmap
            if (raw == null || raw.width != rowWidth || raw.height != height) {
                raw?.recycle()
                raw = Bitmap.createBitmap(rowWidth, height, Bitmap.Config.ARGB_8888)
                rawBitmap = raw
            }
            raw.copyPixelsFromBuffer(buffer)

            val toCompress: Bitmap = if (rowWidth == outWidth && height == outHeight) {
                raw
            } else {
                var out = outBitmap
                if (out == null || out.width != outWidth || out.height != outHeight) {
                    out?.recycle()
                    out = Bitmap.createBitmap(outWidth, outHeight, Bitmap.Config.ARGB_8888)
                    outBitmap = out
                    outCanvas = Canvas(out)
                }
                outCanvas?.drawBitmap(raw, Rect(0, 0, width, height), Rect(0, 0, outWidth, outHeight), null)
                out
            }

            baos.reset()
            toCompress.compress(Bitmap.CompressFormat.JPEG, jpegQuality, baos)
            val bytes = baos.toByteArray()
            lastEncodeMs = SystemClock.elapsedRealtime()
            lastJpeg = bytes
            if (running && !suspended) {
                onFrame?.invoke(bytes)
            }
        } catch (e: Exception) {
            Log.w(TAG, "JPEG frame encode failed", e)
        } finally {
            runCatching { image.close() }
        }
    }

    fun setSuspended(suspended: Boolean) {
        this.suspended = suspended
        if (!suspended) requestFrame()
    }

    fun requestFrame() {
        val h = handler ?: return
        h.post {
            if (!running || suspended) return@post
            lastJpeg?.let { onFrame?.invoke(it) }
        }
    }

    fun stop() {
        running = false
        val ir = reader
        reader = null
        val h = handler
        handler = null
        val ht = thread
        thread = null
        onFrame = null
        lastJpeg = null
        if (h != null && ht != null && ht.isAlive) {
            val done = java.util.concurrent.CountDownLatch(1)
            h.post {
                runCatching { ir?.setOnImageAvailableListener(null, null) }
                runCatching { ir?.close() }
                rawBitmap?.recycle()
                rawBitmap = null
                outBitmap?.recycle()
                outBitmap = null
                outCanvas = null
                done.countDown()
            }
            runCatching { done.await(800, java.util.concurrent.TimeUnit.MILLISECONDS) }
            ht.quitSafely()
        } else {
            runCatching { ir?.close() }
            rawBitmap?.recycle()
            rawBitmap = null
            outBitmap?.recycle()
            outBitmap = null
            outCanvas = null
        }
    }

    companion object {
        private const val TAG = "Olyvexis/JpegEncoder"
    }
}
