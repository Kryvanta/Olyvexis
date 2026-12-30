package dev.kryvanta.olyvexis.stream

import android.content.ComponentName
import android.content.Context
import android.util.Log
import dev.kryvanta.olyvexis.R
import dev.kryvanta.olyvexis.desktop.DesktopActivity
import dev.kryvanta.olyvexis.desktop.DesktopClipboard
import dev.kryvanta.olyvexis.desktop.DesktopController
import dev.kryvanta.olyvexis.desktop.DesktopNotificationService
import dev.kryvanta.olyvexis.display.CableSession
import dev.kryvanta.olyvexis.display.CableState
import dev.kryvanta.olyvexis.display.VirtualDisplayController
import dev.kryvanta.olyvexis.input.ActiveInput
import dev.kryvanta.olyvexis.input.BrowserInput
import dev.kryvanta.olyvexis.input.ShortcutKeyService
import dev.kryvanta.olyvexis.shizuku.ShellCommands
import dev.kryvanta.olyvexis.shizuku.ShizukuManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class StreamQuality(val key: String, val maxWidth: Int, val maxHeight: Int, val bitRate: Int) {
    Ultra("ultra", 2560, 1440, 20_000_000),
    Auto("auto", 1920, 1080, 12_000_000),
    Balanced("balanced", 1280, 720, 4_000_000),
    Smooth("smooth", 1280, 720, 2_500_000),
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
        /** Active encoder frame rate: the chosen one, or lower if the encoder cannot sustain it. */
        val frameRate: Int,
        val httpsPort: Int?,
        /** 6-digit pairing PIN required for browser access. */
        val pairingPin: String,
        /** True when session started in Legacy Smart TV (HTTP + JPEG) compatibility mode. */
        val legacyTvMode: Boolean = false,
    ) : StreamState {
        val urls get() = if (legacyTvMode) httpUrls else ips.map { ip -> httpsPort?.let { "https://$ip:$it/" } ?: "http://$ip:$port/" }
        val httpUrls get() = ips.map { ip -> "http://$ip:$port/" }
        val url get() = urls.firstOrNull()
        val qrUrl get() = url?.let { if (legacyTvMode) "${it}?pin=$pairingPin&mode=mjpeg" else "${it}?pin=$pairingPin" }
        val activePort get() = if (legacyTvMode) port else (httpsPort ?: port)
        val usbReverseCommand get() = "adb reverse tcp:$activePort tcp:$activePort"
        val usbLocalUrl get() = if (!legacyTvMode && httpsPort != null) {
            "https://localhost:$httpsPort/?pin=$pairingPin"
        } else if (legacyTvMode) {
            "http://localhost:$port/?pin=$pairingPin&mode=mjpeg"
        } else {
            "http://localhost:$port/?pin=$pairingPin"
        }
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
    private val SIZES = listOf(2560 to 1440, 1920 to 1080, 1280 to 720)
    const val DPI = 160

    private val _state = MutableStateFlow<StreamState>(StreamState.Idle)
    val state: StateFlow<StreamState> = _state.asStateFlow()

    private const val PREFS_NAME = "olyvexis_stream"
    private const val KEY_QUALITY = "quality"
    private const val KEY_TARGET_FPS = "target_fps"
    private const val KEY_LEGACY_TV_MODE = "legacy_tv_mode"
    private const val LEGACY_TV_FPS = 24
    private val _quality = MutableStateFlow(StreamQuality.Auto)
    val quality: StateFlow<StreamQuality> = _quality.asStateFlow()
    private val _targetFps = MutableStateFlow(60)
    val targetFps: StateFlow<Int> = _targetFps.asStateFlow()
    private val _legacyTvMode = MutableStateFlow(false)
    val legacyTvMode: StateFlow<Boolean> = _legacyTvMode.asStateFlow()
    private var prefsLoaded = false

    fun initPrefs(context: Context) {
        if (prefsLoaded) return
        prefsLoaded = true
        val p = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        _quality.value = StreamQuality.fromKey(p.getString(KEY_QUALITY, StreamQuality.Auto.key))
        _targetFps.value = normalizeTargetFps(p.getInt(KEY_TARGET_FPS, 60))
        _legacyTvMode.value = p.getBoolean(KEY_LEGACY_TV_MODE, false)
    }

    fun setQuality(context: Context, value: StreamQuality) {
        initPrefs(context)
        _quality.value = value
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_QUALITY, value.key).apply()
    }

    fun setTargetFps(context: Context, fps: Int) {
        initPrefs(context)
        val clamped = normalizeTargetFps(fps)
        _targetFps.value = clamped
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putInt(KEY_TARGET_FPS, clamped).apply()
    }

    fun setLegacyTvMode(context: Context, enabled: Boolean) {
        initPrefs(context)
        _legacyTvMode.value = enabled
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_LEGACY_TV_MODE, enabled).apply()
    }

    internal fun normalizeTargetFps(fps: Int): Int = VideoEncoder.FRAME_RATES.firstOrNull { fps >= it } ?: 30

    internal fun effectiveBitRate(quality: StreamQuality, width: Int, frameRate: Int): Int {
        val cap = when {
            width > 1920 -> 20_000_000
            width > 1280 -> 12_000_000
            else -> 6_000_000
        }
        val bitRate = quality.bitRate.coerceAtMost(cap)
        return if (frameRate > 60) bitRate * 3 / 2 else bitRate
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private val audioMutex = Mutex()
    private var encoder: VideoEncoder? = null
    private var jpegEncoder: JpegFrameEncoder? = null
    private var sessionLegacyTv = false
    private var audioStreamer: AudioStreamer? = null
    private var audioConfig: Pair<Int, Int>? = null
    private var server: StreamServer? = null
    private var display: VirtualDisplayController? = null
    private var parkedDisplay: VirtualDisplayController? = null
    private var parkedRefreshRate: Int = 60
    private var input: BrowserInput? = null
    private var mdns: MdnsAdvertiser? = null
    private var appContext: Context? = null

    /**
     * Android 17 (API 37) can crash system_server inside DisplayContent.onParentChanged when
     * virtual displays are repeatedly released and recreated. Reuse the existing display across
     * stop/start cycles instead of triggering onDisplayAdded again.
     */
    private val reuseDisplays get() = android.os.Build.VERSION.SDK_INT >= 37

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
            .onFailure { Log.w(TAG, "Failed to enable force_resizable_activities", it) }
    }

    private suspend fun restoreResizableActivities(context: Context?) {
        val ctx = context ?: return
        val prefs = ctx.getSharedPreferences(STREAM_SETTINGS_PREFS, Context.MODE_PRIVATE)
        if (!prefs.getBoolean("saved", false)) return
        if (CableSession.state.value !is CableState.Idle) return
        val old = prefs.getString("resizable", "null")
        runCatching { ShizukuManager.runCommand(ShellCommands.restoreGlobalSetting("force_resizable_activities", old)) }
            .onFailure { Log.w(TAG, "Failed to restore force_resizable_activities", it) }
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
            val legacyTv = _legacyTvMode.value
            sessionLegacyTv = legacyTv
            val chosen = _quality.value
            val width: Int
            val height: Int
            val frameRate: Int
            val surface: android.view.Surface
            if (legacyTv) {
                width = 1280
                height = 720
                frameRate = LEGACY_TV_FPS
                val jEnc = JpegFrameEncoder(width, height, frameRate = frameRate).also { jpegEncoder = it }
                surface = jEnc.prepare()
            } else {
                val candidates = SIZES.filter { (w, h) -> w <= chosen.maxWidth && h <= chosen.maxHeight }
                    .ifEmpty { listOf(1280 to 720) }
                // Prefer the highest size within the user's chosen quality cap.
                val (w, h, supportedFps) = candidates.firstNotNullOfOrNull { (cw, ch) ->
                    VideoEncoder.supportedFrameRate(cw, ch, _targetFps.value)?.let { Triple(cw, ch, it) }
                } ?: error("No H.264 encoder on this device can do 1280x720")
                width = w
                height = h
                frameRate = supportedFps
                val bitRate = effectiveBitRate(chosen, width, frameRate)
                val enc = VideoEncoder(width, height, bitRate = bitRate, frameRate = frameRate).also { encoder = it }
                surface = enc.prepare()
            }
            val ips = NetworkInfo.localIpv4s(context)
            val tls = runCatching { SelfSignedTls.create(ips) }.onFailure { Log.w(TAG, "Could not create the self-signed TLS certificate", it) }.getOrNull()
            val files = FileTransferStore(context)
            val srv = StreamServer(
                assets = context.assets,
                width = width,
                height = height,
                sslContext = tls,
                onKeyFrameNeeded = {
                    encoder?.requestKeyFrame()
                    jpegEncoder?.requestFrame()
                    DesktopActivity.redraw()
                },
                onClientsChanged = { n ->
                    _state.update { if (it is StreamState.Running) it.copy(clients = n) else it }
                    encoder?.setSuspended(n == 0)
                    jpegEncoder?.setSuspended(n == 0)
                    if (n > 0) DesktopActivity.redraw()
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
                onRemoteClipboard = { text ->
                    DesktopClipboard.setFromRemote(context, text)
                    DesktopController.showToast(context.getString(R.string.desk_clip_received))
                },
                onAudioDemandChanged = { needed -> scope.launch { syncAudio(needed) } },
                initialVideoMode = if (legacyTv) StreamServer.VIDEO_MODE_MJPEG else StreamServer.VIDEO_MODE_H264,
                onJpegDemandChanged = { needed -> scope.launch { syncVideoEncoderMode(needed) } },
            ).also { server = it }
            srv.start()
            val advertiser = MdnsAdvertiser(context).also { mdns = it }
            advertiser.start(if (legacyTv) srv.port else (srv.httpsPort ?: srv.port), https = !legacyTv && srv.httpsPort != null)
            val desiredRefreshRate = maxOf(60, frameRate)
            VirtualDisplayController.refreshRate = desiredRefreshRate
            val (vd, id) = acquireDesktopDisplay(context, width, height, surface, desiredRefreshRate)
            display = vd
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
                        "spotlight" -> DesktopController.toggleOverlay(DesktopController.spotlightOpen)
                        "mission_control" -> DesktopController.toggleOverlay(DesktopController.missionControlOpen)
                        "game_mode" -> dev.kryvanta.olyvexis.game.GameModeController.toggle()
                        "game_exit" -> dev.kryvanta.olyvexis.game.GameModeController.exit()
                    }
                },
            ).also { ActiveInput.current = it }
            ShortcutKeyService.setEnabled(true)
            DesktopNotificationService.setEnabled(true)
            DesktopClipboard.onLocalClipChanged = { text ->
                val payload = org.json.JSONObject().put("type", "clip").put("text", text).toString()
                server?.broadcastText(payload)
            }
            encoder?.start(srv::broadcast)
            jpegEncoder?.start(srv::broadcastJpeg)
            // Launch desktop UI (taskbar, windows) on the newly created display.
            val desktop = vd.launch(ComponentName(context, DesktopActivity::class.java))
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
                frameRate = frameRate,
                httpsPort = srv.httpsPort,
                pairingPin = srv.pairingPin,
                legacyTvMode = legacyTv,
            )
            if (srv.hasAudioDemand()) scope.launch { syncAudio(true) }
            if (!legacyTv && srv.hasJpegDemand()) scope.launch { syncVideoEncoderMode(true) }
            Log.i(TAG, "Session running: display #$id, port ${srv.port}, legacyTv=$legacyTv")
        } catch (e: Exception) {
            Log.e(TAG, "Could not start the session", e)
            stopLocked()
            val message = if (e.message?.contains("packageName must match the calling uid") == true &&
                ShizukuManager.serverUid() == 0
            ) {
                context.getString(R.string.stream_error_root_shizuku_uid)
            } else {
                e.message ?: e.toString()
            }
            _state.value = StreamState.Failed(message)
        }
    }

    /** Resize the virtual display to match the browser viewport (rounded to even, safely clamped). */
    suspend fun resize(requestedWidth: Int, requestedHeight: Int) = mutex.withLock {
        val cur = _state.value as? StreamState.Running ?: return@withLock
        val vd = display ?: return@withLock
        val srv = server ?: return@withLock
        val chosen = _quality.value
        val maxW = if (jpegEncoder != null) 1280 else if (chosen == StreamQuality.Auto) 1920 else chosen.maxWidth
        val maxH = if (jpegEncoder != null) 720 else if (chosen == StreamQuality.Auto) 1080 else chosen.maxHeight
        val w = DesktopController.even(requestedWidth.coerceIn(800, maxW))
        val h = DesktopController.even(requestedHeight.coerceIn(500, maxH))
        if (w == cur.width && h == cur.height) return@withLock
        if (jpegEncoder != null) {
            var newJpeg: JpegFrameEncoder? = null
            try {
                val jEnc = JpegFrameEncoder(w, h, frameRate = LEGACY_TV_FPS).also { newJpeg = it }
                val newSurface = jEnc.prepare()
                vd.setSurface(newSurface)
                vd.resize(w, h, DPI)
                jpegEncoder?.stop()
                jpegEncoder = jEnc
                newJpeg = null
                input?.updateSize(w, h)
                srv.notifyResized(w, h)
                jEnc.start(srv::broadcastJpeg)
                DesktopActivity.redraw()
                _state.update { if (it is StreamState.Running) it.copy(width = w, height = h, frameRate = LEGACY_TV_FPS) else it }
                Log.i(TAG, "Desktop resized (JPEG) to ${w}x$h @ $LEGACY_TV_FPS fps")
            } catch (e: Exception) {
                newJpeg?.stop()
                Log.w(TAG, "Could not resize JPEG encoder to ${w}x$h", e)
            }
            return@withLock
        }
        val fps = VideoEncoder.supportedFrameRate(w, h, _targetFps.value) ?: cur.frameRate
        val bitRate = effectiveBitRate(chosen, w, fps)
        var newEnc: VideoEncoder? = null
        try {
            val enc = VideoEncoder(w, h, bitRate = bitRate, frameRate = fps).also { newEnc = it }
            val newSurface = enc.prepare()
            vd.setSurface(newSurface)
            vd.resize(w, h, DPI)
            encoder?.stop()
            encoder = enc
            newEnc = null
            input?.updateSize(w, h)
            srv.notifyResized(w, h)
            enc.start(srv::broadcast)
            _state.update { if (it is StreamState.Running) it.copy(width = w, height = h, frameRate = fps) else it }
            Log.i(TAG, "Desktop resized to ${w}x$h @ $fps fps")
        } catch (e: Exception) {
            newEnc?.stop()
            Log.w(TAG, "Could not resize to ${w}x$h", e)
        }
    }

    /** Hot-swap between H.264 [VideoEncoder] and [JpegFrameEncoder] when a legacy TV browser requests MJPEG. */
    private suspend fun syncVideoEncoderMode(jpegNeeded: Boolean) = mutex.withLock {
        val cur = _state.value as? StreamState.Running ?: return@withLock
        val vd = display ?: return@withLock
        val srv = server ?: return@withLock
        if (sessionLegacyTv) return@withLock
        if (jpegNeeded && jpegEncoder == null) {
            var newJpeg: JpegFrameEncoder? = null
            try {
                val jEnc = JpegFrameEncoder(cur.width, cur.height, frameRate = LEGACY_TV_FPS).also { newJpeg = it }
                val newSurface = jEnc.prepare()
                vd.setSurface(newSurface)
                encoder?.stop()
                encoder = null
                jpegEncoder = jEnc
                newJpeg = null
                jEnc.start(srv::broadcastJpeg)
                DesktopActivity.redraw()
                Log.i(TAG, "Switched active encoder to JPEG compatibility mode (${cur.width}x${cur.height})")
            } catch (e: Exception) {
                newJpeg?.stop()
                Log.w(TAG, "Could not switch to JPEG compatibility mode", e)
            }
        } else if (!jpegNeeded && jpegEncoder != null) {
            var newEnc: VideoEncoder? = null
            try {
                val chosen = _quality.value
                val fps = VideoEncoder.supportedFrameRate(cur.width, cur.height, _targetFps.value) ?: 30
                val bitRate = effectiveBitRate(chosen, cur.width, fps)
                val enc = VideoEncoder(cur.width, cur.height, bitRate = bitRate, frameRate = fps).also { newEnc = it }
                val newSurface = enc.prepare()
                vd.setSurface(newSurface)
                jpegEncoder?.stop()
                jpegEncoder = null
                encoder = enc
                newEnc = null
                enc.start(srv::broadcast)
                DesktopActivity.redraw()
                Log.i(TAG, "Switched active encoder back to H.264 (${cur.width}x${cur.height})")
            } catch (e: Exception) {
                newEnc?.stop()
                Log.w(TAG, "Could not switch back to H.264 encoder", e)
            }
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

    private suspend fun syncAudio(needed: Boolean) = audioMutex.withLock {
        if (needed) {
            if (server == null || (_state.value !is StreamState.Running && _state.value !is StreamState.Starting)) {
                return@withLock
            }
            if (audioStreamer != null) {
                audioConfig?.let { (sr, ch) ->
                    server?.broadcastText("""{"type":"audio","enabled":true,"sampleRate":$sr,"channels":$ch}""")
                }
                return@withLock
            }
            val streamer = AudioStreamer()
            val started = streamer.start { pcm, sr, ch ->
                server?.broadcastAudio(pcm, sr, ch)
            }
            if (started != null) {
                audioStreamer = streamer
                audioConfig = started
                server?.broadcastText("""{"type":"audio","enabled":true,"sampleRate":${started.first},"channels":${started.second}}""")
            } else {
                streamer.stop()
                audioConfig = null
                server?.broadcastText("""{"type":"audio","enabled":false,"error":"unavailable"}""")
            }
        } else {
            val existing = audioStreamer ?: return@withLock
            audioStreamer = null
            audioConfig = null
            existing.stop()
            server?.broadcastText("""{"type":"audio","enabled":false}""")
        }
    }

    private suspend fun stopLocked() {
        audioMutex.withLock {
            audioStreamer?.stop()
            audioStreamer = null
            audioConfig = null
        }
        DesktopClipboard.onLocalClipChanged = null
        mdns?.stop()
        mdns = null
        // Release all child app virtual displays before tearing down the desktop virtual display.
        DesktopController.closeAllAndWait()
        if (ActiveInput.current === input) ActiveInput.current = null
        ShortcutKeyService.setEnabled(false)
        DesktopNotificationService.setEnabled(false)
        input?.close()
        input = null
        val activeDisplay = display
        display = null
        if (activeDisplay != null) {
            val releasedId = activeDisplay.displayId
            if (releasedId != null && dev.kryvanta.olyvexis.desktop.ScreenCapture.desktopDisplayId == releasedId) {
                DesktopController.finishRequests.value += 1
                delay(120L)
            }
            val canPark = reuseDisplays &&
                releasedId != null &&
                ShizukuManager.state.value == dev.kryvanta.olyvexis.shizuku.ShizukuState.Ready &&
                runCatching { activeDisplay.setSurface(null) }.isSuccess
            if (canPark) {
                val previousParked = parkedDisplay
                parkedDisplay = activeDisplay
                parkedRefreshRate = VirtualDisplayController.refreshRate
                if (previousParked != null && previousParked !== activeDisplay) {
                    runCatching { previousParked.release() }
                }
            } else {
                // Release the virtual display before stopping the encoder so it stops rendering into the surface.
                activeDisplay.release()
                // Give DisplayManagerService/WindowManagerService time to finish removing DisplayContent
                // before an immediate restart creates a new virtual display.
                delay(180L)
            }
        }
        VirtualDisplayController.refreshRate = 60
        encoder?.stop()
        encoder = null
        jpegEncoder?.stop()
        jpegEncoder = null
        sessionLegacyTv = false
        server?.stop()
        server = null
        restoreResizableActivities(appContext)
    }

    private suspend fun acquireDesktopDisplay(
        context: Context,
        width: Int,
        height: Int,
        surface: android.view.Surface,
        desiredRefreshRate: Int,
    ): Pair<VirtualDisplayController, Int> {
        val candidate = parkedDisplay
        parkedDisplay = null
        if (reuseDisplays && candidate != null) {
            val existingId = candidate.displayId
            val dm = context.getSystemService(android.hardware.display.DisplayManager::class.java)
            if (existingId != null && dm?.getDisplay(existingId) != null && parkedRefreshRate == desiredRefreshRate) {
                val reused = runCatching {
                    candidate.resize(width, height, DPI)
                    candidate.setSurface(surface)
                    existingId
                }.getOrNull()
                if (reused != null) {
                    Log.i(TAG, "Reusing parked virtual display #$reused (${width}x$height)")
                    return candidate to reused
                }
            }
            runCatching { candidate.release() }
        }
        val fresh = VirtualDisplayController()
        val id = fresh.create(width, height, DPI, surface)
        return fresh to id
    }
}
