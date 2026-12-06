package dev.kryvanta.olyvexis.stream

import android.content.ComponentName
import android.content.Context
import android.util.Log
import dev.kryvanta.olyvexis.R
import dev.kryvanta.olyvexis.desktop.DesktopActivity
import dev.kryvanta.olyvexis.desktop.DesktopClipboard
import dev.kryvanta.olyvexis.desktop.DesktopController
import dev.kryvanta.olyvexis.desktop.ScreenCapture
import dev.kryvanta.olyvexis.display.CableSession
import dev.kryvanta.olyvexis.display.CableState
import dev.kryvanta.olyvexis.display.DeviceCapabilities
import dev.kryvanta.olyvexis.display.VirtualDisplayController
import dev.kryvanta.olyvexis.input.ActiveInput
import dev.kryvanta.olyvexis.input.BrowserInput
import dev.kryvanta.olyvexis.shizuku.ShellCommands
import dev.kryvanta.olyvexis.shizuku.ShizukuManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class StreamQuality(val key: String, val maxWidth: Int, val maxHeight: Int, val bitRate: Int) {
    Auto("auto", 1920, 1080, 12_000_000),
    Balanced("balanced", 1280, 720, 8_000_000),
    Smooth("smooth", 1280, 720, 4_000_000),
    ;

    companion object {
        fun fromKey(key: String?): StreamQuality =
            entries.firstOrNull { it.key == key } ?: Auto
    }
}

sealed interface StreamState {
    data object Idle : StreamState
    data object Starting : StreamState
    data class Running(
        val displayId: Int,
        val width: Int,
        val height: Int,
        val port: Int,
        /** Local IPv4 addresses (Wi-Fi, hotspot, USB tethering). Empty if none. */
        val ips: List<String>,
        val clients: Int,
        /** Whether system freeform is supported (informational; Olyvexis draws its own windows). */
        val freeform: Boolean,
        /** Active encoder frame rate (60, or 30 if the encoder cannot sustain 60). */
        val frameRate: Int,
        val httpsPort: Int?,
    ) : StreamState {
        val urls get() = ips.map { ip -> httpsPort?.let { "https://$ip:$it/" } ?: "http://$ip:$port/" }
        val url get() = urls.firstOrNull()
    }
    data class Failed(val message: String) : StreamState
}

/**
 * Single Wi-Fi streaming session: virtual display -> VideoEncoder (H.264) -> StreamServer -> browser.
 * Only one session runs at a time. StreamService keeps it alive in the background.
 */
object StreamSession {
    private const val TAG = "Olyvexis/Session"

    /**
     * Desktop resolution: Full HD if the encoder supports it, otherwise 1280x720.
     * 160 dpi (1 dp = 1 px) for desktop-grade UI density.
     */
    private val SIZES = listOf(1920 to 1080, 1280 to 720)
    const val DPI = 160

    private val _state = MutableStateFlow<StreamState>(StreamState.Idle)
    val state: StateFlow<StreamState> = _state.asStateFlow()

    private const val PREFS_NAME = "olyvexis_stream"
    private const val KEY_QUALITY = "quality"
    private val _quality = MutableStateFlow(StreamQuality.Auto)
    val quality: StateFlow<StreamQuality> = _quality.asStateFlow()
    private var prefsLoaded = false

    fun initPrefs(context: Context) {
        if (prefsLoaded) return
        prefsLoaded = true
        val p = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        _quality.value = StreamQuality.fromKey(p.getString(KEY_QUALITY, StreamQuality.Auto.key))
    }

    fun setQuality(context: Context, value: StreamQuality) {
        initPrefs(context)
        _quality.value = value
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_QUALITY, value.key).apply()
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private var encoder: VideoEncoder? = null
    private var server: StreamServer? = null
    private var display: VirtualDisplayController? = null
    private var capabilities: DeviceCapabilities? = null
    private var input: BrowserInput? = null
    private var mdns: MdnsAdvertiser? = null
    private var fileStore: FileTransferStore? = null
    private var appContext: Context? = null

    private const val STREAM_SETTINGS_PREFS = "stream_settings"

    private suspend fun enableResizableActivities(context: Context) {
        val cableSaved = context.getSharedPreferences("cable", Context.MODE_PRIVATE).getBoolean("saved", false)
        if (!cableSaved) {
            val prefs = context.getSharedPreferences(STREAM_SETTINGS_PREFS, Context.MODE_PRIVATE)
            if (!prefs.getBoolean("saved", false)) {
                val old = runCatching { ShizukuManager.runCommand("settings get global force_resizable_activities").stdout }.getOrNull()
                prefs.edit().putString("resizable", old ?: "null").putBoolean("saved", true).apply()
            }
        }
        runCatching { ShizukuManager.runCommand(ShellCommands.FORCE_RESIZABLE_ON) }
    }

    private suspend fun restoreResizableActivities(context: Context?) {
        val ctx = context ?: return
        val prefs = ctx.getSharedPreferences(STREAM_SETTINGS_PREFS, Context.MODE_PRIVATE)
        if (!prefs.getBoolean("saved", false)) return
        if (CableSession.state.value !is CableState.Idle) return
        val old = prefs.getString("resizable", "null")
        runCatching { ShizukuManager.runCommand(ShellCommands.restoreGlobalSetting("force_resizable_activities", old)) }
        prefs.edit().clear().apply()
        if (android.os.Build.MANUFACTURER.equals("HONOR", ignoreCase = true)) {
            CableSession.refreshGestureNavigation()
        }
    }

    suspend fun recoverLeftoverSettings(context: Context) = mutex.withLock {
        if (_state.value is StreamState.Running || _state.value is StreamState.Starting) return@withLock
        restoreResizableActivities(context.applicationContext)
    }

    suspend fun start(context: Context) = mutex.withLock {
        initPrefs(context)
        appContext = context.applicationContext
        if (_state.value is StreamState.Running) return@withLock
        _state.value = StreamState.Starting
        try {
            enableResizableActivities(context.applicationContext)
            val caps = DeviceCapabilities.detect(context).also { capabilities = it }
            val chosen = _quality.value
            val candidates = SIZES.filter { (w, h) -> w <= chosen.maxWidth && h <= chosen.maxHeight }
                .ifEmpty { listOf(1280 to 720) }
            // Prefer the highest size within the user's chosen quality cap.
            val (width, height, frameRate) = candidates.firstNotNullOfOrNull { (w, h) ->
                VideoEncoder.supportedFrameRate(w, h)?.let { Triple(w, h, it) }
            } ?: error("No H.264 encoder on this device can do 1280x720")
            val bitRate = chosen.bitRate.coerceAtMost(if (width >= 1920) 12_000_000 else 8_000_000)
            val enc = VideoEncoder(width, height, bitRate = bitRate, frameRate = frameRate).also { encoder = it }
            val surface = enc.prepare()
            val ips = NetworkInfo.localIpv4s(context)
            val tls = runCatching { SelfSignedTls.create(ips) }.onFailure { Log.w(TAG, "Could not create the self-signed TLS certificate", it) }.getOrNull()
            val files = FileTransferStore(context).also { fileStore = it }
            val srv = StreamServer(
                assets = context.assets,
                width = width,
                height = height,
                sslContext = tls?.sslContext,
                onKeyFrameNeeded = {
                    encoder?.requestKeyFrame()
                    DesktopActivity.redraw()
                },
                onClientsChanged = { n ->
                    _state.update { if (it is StreamState.Running) it.copy(clients = n) else it }
                },
                // Mouse/keyboard events from browser -> desktop display.
                onClientMessage = { input?.onMessage(it) },
                onListFiles = files::listFilesJson,
                onDownloadFile = files::resolveDownload,
                onUploadFile = { name, len, stream ->
                    files.saveUpload(name, len, stream).also { res ->
                        res.onSuccess { saved ->
                            DesktopController.showToast(context.getString(R.string.desk_file_received, saved))
                        }
                    }
                },
            ).also { server = it }
            srv.start()
            val advertiser = MdnsAdvertiser(context).also { mdns = it }
            advertiser.start(srv.httpsPort ?: srv.port, https = srv.httpsPort != null)
            val vd = VirtualDisplayController().also { display = it }
            val id = vd.create(width, height, DPI, surface)
            input = BrowserInput(
                displayId = id,
                width = width,
                height = height,
                onResizeRequested = { w, h -> scope.launch { resize(w, h) } },
                onRemoteClipboard = { text ->
                    DesktopClipboard.setFromRemote(context, text)
                    DesktopController.showToast(context.getString(R.string.desk_clip_received))
                },
                onQuickAction = { action ->
                    when (action) {
                        "back" -> DesktopController.topWindow()?.let { DesktopController.sendBack(it.id) }
                        "spotlight" -> {
                            val next = !DesktopController.spotlightOpen.value
                            DesktopController.closeOverlays()
                            DesktopController.spotlightOpen.value = next
                        }
                        "drawer" -> {
                            val next = !DesktopController.drawerOpen.value
                            DesktopController.closeOverlays()
                            DesktopController.drawerOpen.value = next
                        }
                        "screenshot" -> ScreenCapture.screenshot()
                    }
                },
            ).also { ActiveInput.current = it }
            DesktopClipboard.onLocalClipChanged = { text ->
                val payload = org.json.JSONObject().put("type", "clip").put("text", text).toString()
                server?.broadcastText(payload)
            }
            enc.start(srv::broadcast)
            // Launch desktop UI (taskbar, windows) on the newly created display.
            val desktop = vd.launch(ComponentName(context, DesktopActivity::class.java), freeform = false)
            if (!desktop.isSuccess || desktop.stdout.contains("Error")) {
                error("Could not open the desktop: ${desktop.stdout} ${desktop.stderr}".trim())
            }
            _state.value = StreamState.Running(
                displayId = id,
                width = width,
                height = height,
                port = srv.port,
                ips = ips,
                clients = 0,
                freeform = caps.freeform,
                frameRate = frameRate,
                httpsPort = srv.httpsPort,
            )
            Log.i(TAG, "Session running: display #$id, port ${srv.port}")
        } catch (e: Exception) {
            Log.e(TAG, "Could not start the session", e)
            stopLocked()
            _state.value = StreamState.Failed(e.message ?: e.toString())
        }
    }

    /** Resize the virtual display to match the browser viewport (rounded to even, safely clamped). */
    suspend fun resize(requestedWidth: Int, requestedHeight: Int) = mutex.withLock {
        val cur = _state.value as? StreamState.Running ?: return@withLock
        val vd = display ?: return@withLock
        val srv = server ?: return@withLock
        val chosen = _quality.value
        val maxW = if (chosen == StreamQuality.Auto) 2560 else chosen.maxWidth
        val maxH = if (chosen == StreamQuality.Auto) 1600 else chosen.maxHeight
        val w = requestedWidth.coerceIn(800, maxW) and 1.inv()
        val h = requestedHeight.coerceIn(500, maxH) and 1.inv()
        if (w == cur.width && h == cur.height) return@withLock
        val fps = VideoEncoder.supportedFrameRate(w, h) ?: cur.frameRate
        val bitRate = chosen.bitRate.coerceAtMost(if (w * h >= 1920 * 1080) 12_000_000 else 8_000_000)
        try {
            val newEnc = VideoEncoder(w, h, bitRate = bitRate, frameRate = fps)
            val newSurface = newEnc.prepare()
            vd.setSurface(newSurface)
            vd.resize(w, h, DPI)
            encoder?.stop()
            encoder = newEnc
            input?.updateSize(w, h)
            srv.notifyResized(w, h)
            newEnc.start(srv::broadcast)
            _state.update { if (it is StreamState.Running) it.copy(width = w, height = h, frameRate = fps) else it }
            Log.i(TAG, "Desktop resized to ${w}x$h @ $fps fps")
        } catch (e: Exception) {
            Log.w(TAG, "Could not resize to ${w}x$h", e)
        }
    }

    fun refreshIps(context: Context) {
        val ips = NetworkInfo.localIpv4s(context)
        _state.update { if (it is StreamState.Running) it.copy(ips = ips) else it }
    }

    suspend fun stop() = mutex.withLock {
        stopLocked()
        _state.value = StreamState.Idle
    }

    fun stopAsync() {
        scope.launch { stop() }
    }

    private suspend fun stopLocked() {
        DesktopClipboard.onLocalClipChanged = null
        mdns?.stop()
        mdns = null
        fileStore = null
        DesktopController.closeAll()
        if (ActiveInput.current === input) ActiveInput.current = null
        input?.close()
        input = null
        // Release the virtual display first so it stops rendering into the encoder surface.
        display?.release()
        display = null
        encoder?.stop()
        encoder = null
        server?.stop()
        server = null
        restoreResizableActivities(appContext)
    }
}
