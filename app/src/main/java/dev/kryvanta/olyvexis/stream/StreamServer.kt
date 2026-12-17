package dev.kryvanta.olyvexis.stream

import android.content.res.AssetManager
import android.os.Build
import android.util.Log
import dev.kryvanta.olyvexis.BuildConfig
import dev.kryvanta.suite.ContinuityProtocol
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.ArrayDeque
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import kotlin.concurrent.thread

/**
 * Local HTTP/WebSocket + HTTPS/WSS server:
 * - HTTP/WS on [port] (default 8765): for `http://localhost` (`adb forward`) and MSE fallback
 *   on TV browsers / `http://<lan-ip>`.
 * - HTTPS/WSS on [httpsPort] (when [sslContext] is provided): self-signed cert for `https://<lan-ip>`,
 *   providing a Secure Context so WebCodecs works over Wi-Fi after accepting the warning once.
 */
class StreamServer(
    private val assets: AssetManager?,
    private var width: Int,
    private var height: Int,
    /** Preferred port; tries subsequent ports if busy. Actual bound port is in [port] after [start]. */
    private val preferredPort: Int = DEFAULT_PORT,
    private val sslContext: SSLContext? = null,
    val pairingPin: String = generatePin(),
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val onKeyFrameNeeded: () -> Unit,
    private val onClientsChanged: (Int) -> Unit,
    private val onClientMessage: (String) -> Unit = {},
    private val onListFiles: (() -> String)? = null,
    private val onDownloadFile: ((String) -> java.io.File?)? = null,
    private val onUploadFile: ((String, Long, InputStream) -> Result<String>)? = null,
    private val onRemoteClipboard: ((String) -> Unit)? = null,
    private val onAudioDemandChanged: (Boolean) -> Unit = {},
    private val initialVideoMode: String = VIDEO_MODE_H264,
    private val onJpegDemandChanged: (Boolean) -> Unit = {},
) {
    companion object {
        const val DEFAULT_PORT = 8765
        const val PIN_COOKIE_NAME = "olyvexis_pin"
        const val VIDEO_MODE_H264 = "h264"
        const val VIDEO_MODE_MJPEG = "mjpeg"
        private const val TAG = "Olyvexis/Server"
        private const val FLAG_KEY = 2
        private const val FLAG_AUDIO = 4
        private const val FLAG_JPEG = 8

        /** Max queued packets per client; when full, drops until the next keyframe. */
        private const val CLIENT_QUEUE = 4
        private const val JPEG_QUEUE = 2
        private const val AUDIO_QUEUE = 4
        private const val MAX_CONNECTIONS = 16
        private const val MAX_HANDSHAKES = 8
        private const val MAX_HEADERS = 64
        private const val MAX_AUTH_BODY_BYTES = 1024
        private const val HANDSHAKE_TIMEOUT_MS = 5_000
        private const val CLIENT_TIMEOUT_MS = 30_000
        private const val WRITE_TIMEOUT_MS = 10_000L
        internal const val MAX_PIN_FAILURES = 5
        internal const val PIN_LOCKOUT_MS = 60_000L
        private val secureRandom = SecureRandom()

        fun generatePin(): String = "%06d".format(secureRandom.nextInt(1_000_000))

        internal fun constantTimeEquals(a: String, b: String): Boolean =
            MessageDigest.isEqual(
                a.toByteArray(StandardCharsets.UTF_8),
                b.toByteArray(StandardCharsets.UTF_8),
            )

        internal fun extractCookie(cookieHeader: String?, name: String): String? {
            if (cookieHeader.isNullOrBlank()) return null
            for (part in cookieHeader.split(';')) {
                val trimmed = part.trim()
                val eq = trimmed.indexOf('=')
                if (eq > 0 && trimmed.substring(0, eq).trim() == name) {
                    return trimmed.substring(eq + 1).trim()
                }
            }
            return null
        }
    }

    private data class PinAttemptState(val failures: Int, val lockedUntilMs: Long)
    private val failedPinAttempts = ConcurrentHashMap<String, PinAttemptState>()

    private var serverSocket: ServerSocket? = null
    private var tlsServerSocket: SSLServerSocket? = null

    var port: Int = preferredPort
        private set
    var httpsPort: Int? = null
        private set
    private val clients = CopyOnWriteArrayList<Client>()
    private val connections = ConcurrentHashMap.newKeySet<Socket>()
    private val connectionSlots = Semaphore(MAX_CONNECTIONS)
    private val handshakeSlots = Semaphore(MAX_HANDSHAKES)
    private val watchdog = ScheduledThreadPoolExecutor(1) { task ->
        Thread(task, "stream-watchdog").apply { isDaemon = true }
    }.apply { removeOnCancelPolicy = true }
    @Volatile private var stopped = false
    @Volatile private var audioDemand = false
    @Volatile private var jpegDemand = false
    @Volatile private var preferredVideoMode: String = initialVideoMode

    /** Latest SPS/PPS prepended before every keyframe so new clients can decode immediately. */
    @Volatile private var config: ByteArray? = null

    private val lock = Any()

    fun start() {
        stopped = false
        val socket = try {
            bindFirstFree(preferredPort, attempts = 10) { ServerSocket() }
        } catch (t: Throwable) {
            watchdog.shutdownNow()
            throw t
        }
        watchdog.scheduleWithFixedDelay({
            val now = System.nanoTime()
            clients.forEach { if (it.writeStalled(now)) it.close() }
        }, 5, 5, TimeUnit.SECONDS)
        port = socket.localPort
        serverSocket = socket
        acceptLoop("http-accept", socket)

        sslContext?.let { ssl ->
            runCatching {
                val tls = bindFirstFree(port + 1, attempts = 10) {
                    ssl.serverSocketFactory.createServerSocket() as SSLServerSocket
                }
                httpsPort = tls.localPort
                tlsServerSocket = tls
                acceptLoop("https-accept", tls)
            }.onFailure { Log.w(TAG, "Could not open the HTTPS port", it) }
        }
        Log.i(TAG, "Listening on HTTP :$port" + (httpsPort?.let { ", HTTPS :$it" } ?: ""))
    }

    private fun acceptLoop(name: String, socket: ServerSocket) {
        thread(name = name) {
            while (!socket.isClosed) {
                val conn = try {
                    socket.accept()
                } catch (_: SocketException) {
                    break
                }
                if (!connectionSlots.tryAcquire()) {
                    conn.close()
                    continue
                }
                connections += conn
                thread(name = "$name-conn") {
                    try { handle(conn) } finally {
                        connections -= conn
                        runCatching { conn.close() }
                        connectionSlots.release()
                    }
                }
            }
        }
    }

    /** Bind the first available port in [start]..[start]+attempts-1 (another app may hold the port). */
    private fun <T : ServerSocket> bindFirstFree(start: Int, attempts: Int, factory: () -> T): T {
        var lastError: Exception? = null
        for (p in start until start + attempts) {
            val socket = factory()
            try {
                socket.reuseAddress = true
                socket.bind(InetSocketAddress(p))
                return socket
            } catch (e: java.io.IOException) {
                runCatching { socket.close() }
                lastError = e
            }
        }
        throw IllegalStateException("Could not open a port in $start-${start + attempts - 1}: $lastError")
    }

    fun stop() {
        stopped = true
        runCatching { serverSocket?.close() }
        serverSocket = null
        runCatching { tlsServerSocket?.close() }
        tlsServerSocket = null
        httpsPort = null
        clients.forEach { it.close() }
        clients.clear()
        notifyAudioDemand()
        notifyJpegDemand()
        connections.forEach { runCatching { it.close() } }
        watchdog.shutdownNow()
        onClientsChanged(0)
    }

    private fun helloJson(): ByteArray {
        val httpsPart = httpsPort?.let { ""","httpsPort":$it""" } ?: ""
        return """{"type":"hello","width":$width,"height":$height,"videoMode":"$preferredVideoMode"$httpsPart}""".toByteArray()
    }

    /** Broadcast updated desktop dimensions to existing and future clients. */
    fun notifyResized(newWidth: Int, newHeight: Int) {
        synchronized(lock) {
            width = newWidth
            height = newHeight
            config = null
            val frame = WebSocket.frame(WebSocket.OP_TEXT, helloJson())
            for (client in clients) {
                client.resetForVideo(frame)
            }
        }
        onKeyFrameNeeded()
    }

    /** Send a video packet to all connected clients. Called from the encoder thread. */
    fun broadcast(packet: EncodedPacket) {
        if (packet.isConfig) {
            config = packet.data
            return
        }
        if (clients.isEmpty()) return
        val cfg = if (packet.isKeyFrame) config else null
        val flags = if (packet.isKeyFrame) FLAG_KEY else 0
        val payloadLen = 9 + (cfg?.size ?: 0) + packet.data.size
        val frame = WebSocket.frameHeader(WebSocket.OP_BINARY, payloadLen) { out, off ->
            out[off] = flags.toByte()
            val pts = packet.ptsUs
            for (i in 0 until 8) out[off + 1 + i] = (pts ushr (56 - 8 * i)).toByte()
            var pos = off + 9
            if (cfg != null) {
                System.arraycopy(cfg, 0, out, pos, cfg.size)
                pos += cfg.size
            }
            System.arraycopy(packet.data, 0, out, pos, packet.data.size)
        }

        var needKey = false
        synchronized(lock) {
            for (client in clients) {
                if (client.jpegMode) continue
                if (client.waitingForKey && !packet.isKeyFrame) continue
                if (client.offerVideo(frame)) {
                    if (packet.isKeyFrame) client.waitingForKey = false
                } else {
                    // Client falling behind: drop queued packets and wait for the next keyframe.
                    client.resetForVideo(WebSocket.frame(WebSocket.OP_TEXT, helloJson()))
                    needKey = true
                }
            }
        }
        if (needKey) onKeyFrameNeeded()
    }

    /** Send a JPEG video frame to legacy/MJPEG clients. */
    fun broadcastJpeg(jpeg: ByteArray) {
        if (jpeg.isEmpty() || clients.none { it.jpegMode }) return
        val frame = WebSocket.frameHeader(WebSocket.OP_BINARY, 1 + jpeg.size) { out, off ->
            out[off] = FLAG_JPEG.toByte()
            System.arraycopy(jpeg, 0, out, off + 1, jpeg.size)
        }
        synchronized(lock) {
            for (client in clients) {
                if (client.jpegMode) client.offerJpeg(frame)
            }
        }
    }

    fun hasJpegDemand(): Boolean = synchronized(lock) { !stopped && clients.any { it.jpegMode } }

    private fun notifyJpegDemand() {
        val needed = synchronized(lock) {
            val next = !stopped && clients.any { it.jpegMode }
            if (next == jpegDemand) return
            jpegDemand = next
            next
        }
        onJpegDemandChanged(needed)
    }

    fun broadcastText(json: String) {
        val frame = WebSocket.frame(WebSocket.OP_TEXT, json.toByteArray())
        synchronized(lock) {
            for (client in clients) {
                client.offerControl(frame)
            }
        }
    }

    fun broadcastAudio(pcm: ByteArray, sampleRate: Int, channels: Int) {
        if (clients.none { it.audioEnabled }) return
        val srDiv100 = (sampleRate / 100).coerceIn(1, 65535)
        val ch = channels.coerceIn(1, 2)
        val frame = WebSocket.frameHeader(WebSocket.OP_BINARY, 4 + pcm.size) { out, off ->
            out[off] = FLAG_AUDIO.toByte()
            out[off + 1] = ch.toByte()
            out[off + 2] = (srDiv100 ushr 8).toByte()
            out[off + 3] = (srDiv100 and 0xFF).toByte()
            System.arraycopy(pcm, 0, out, off + 4, pcm.size)
        }
        for (client in clients) {
            if (client.audioEnabled) client.offerAudio(frame)
        }
    }

    fun hasAudioDemand(): Boolean = synchronized(lock) { !stopped && clients.any { it.audioEnabled } }

    private fun notifyAudioDemand() {
        val needed = synchronized(lock) {
            val next = !stopped && clients.any { it.audioEnabled }
            if (next == audioDemand) return
            audioDemand = next
            next
        }
        onAudioDemandChanged(needed)
    }

    internal fun verifyPin(candidate: String?): Boolean {
        if (candidate.isNullOrEmpty() || pairingPin.isEmpty()) return false
        return constantTimeEquals(candidate.trim(), pairingPin)
    }

    internal fun isPinLockedOut(ip: String): Boolean {
        val state = failedPinAttempts[ip] ?: return false
        val now = nowMs()
        if (state.lockedUntilMs > now) return true
        if (state.lockedUntilMs != 0L) failedPinAttempts.remove(ip, state)
        return false
    }

    internal fun recordPinFailure(ip: String): Boolean {
        val now = nowMs()
        if (failedPinAttempts.size > 256) {
            failedPinAttempts.entries.removeIf { it.value.lockedUntilMs in 1..now }
        }
        val updated = failedPinAttempts.compute(ip) { _, prev ->
            val currentFails = if (prev != null && (prev.lockedUntilMs == 0L || prev.lockedUntilMs > now)) {
                prev.failures
            } else {
                0
            }
            val nextFails = currentFails + 1
            if (nextFails >= MAX_PIN_FAILURES) {
                PinAttemptState(nextFails, now + PIN_LOCKOUT_MS)
            } else {
                PinAttemptState(nextFails, 0L)
            }
        }
        return updated != null && updated.lockedUntilMs > now
    }

    private fun clearPinFailures(ip: String) {
        failedPinAttempts.remove(ip)
    }

    private fun suppliedPin(request: Request): String? {
        queryParam(request.query, "pin")?.let { raw ->
            return runCatching { URLDecoder.decode(raw, StandardCharsets.UTF_8.name()) }.getOrDefault(raw)
        }
        request.headers["x-kryvanta-pin"]?.let { return it }
        request.headers["x-olyvexis-pin"]?.let { return it }
        return extractCookie(request.headers["cookie"], PIN_COOKIE_NAME)
    }

    private fun pinCookieHeader(): String =
        "$PIN_COOKIE_NAME=$pairingPin; HttpOnly; SameSite=Strict; Path=/"

    private fun handle(socket: Socket) {
        if (!handshakeSlots.tryAcquire()) return
        var handshakeHeld = true
        var deadline: ScheduledFuture<*>? = null
        try {
            deadline = watchdog.schedule({ runCatching { socket.close() } }, WRITE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            socket.tcpNoDelay = true
            socket.soTimeout = HANDSHAKE_TIMEOUT_MS
            val input = BufferedInputStream(socket.getInputStream())
            val output = socket.getOutputStream()
            val request = readRequest(input) ?: return socket.close()
            val clientIp = socket.inetAddress?.hostAddress ?: "unknown"
            val isIndexPage = (request.path == "/" || request.path == "/index.html") &&
                (request.method == "GET" || request.method == "HEAD")

            if (request.path == ContinuityProtocol.ENDPOINT_INFO && request.method == "GET") {
                val deviceName = runCatching { Build.MODEL }.getOrNull().orEmpty().ifBlank { "Android" }
                val json = ContinuityProtocol.buildInfoJson(
                    app = "olyvexis",
                    version = BuildConfig.VERSION_NAME,
                    device = deviceName,
                    port = httpsPort ?: port,
                    https = httpsPort != null,
                    capabilities = listOf("desktop", "drop", "clipboard", "webcodecs"),
                )
                sendBytes(output, 200, "OK", "application/json; charset=utf-8", json.toByteArray())
                socket.close()
                return
            }

            if (request.path == "/api/auth" && request.method == "POST") {
                handleAuth(input, output, request, clientIp)
                socket.close()
                return
            }

            if (request.path == "/mse.js" && (request.method == "GET" || request.method == "HEAD")) {
                serveFile(output, request)
                socket.close()
                return
            }

            if (isIndexPage) {
                val queryPin = queryParam(request.query, "pin")?.let { raw ->
                    runCatching { URLDecoder.decode(raw, StandardCharsets.UTF_8.name()) }.getOrDefault(raw)
                }
                if (queryPin != null) {
                    if (isPinLockedOut(clientIp)) {
                        sendPinPage(output, 429, "Too Many Requests", "Too many failed attempts. Try again in 60 seconds.")
                    } else if (verifyPin(queryPin)) {
                        clearPinFailures(clientIp)
                        serveFile(output, request, setCookie = pinCookieHeader())
                    } else {
                        val locked = recordPinFailure(clientIp)
                        if (locked) {
                            sendPinPage(output, 429, "Too Many Requests", "Too many failed attempts. Try again in 60 seconds.")
                        } else {
                            sendPinPage(output, 401, "Unauthorized", "Invalid PIN. Check the 6-digit PIN on your phone.")
                        }
                    }
                    socket.close()
                    return
                }
                val token = suppliedPin(request)
                if (verifyPin(token)) {
                    serveFile(output, request)
                } else {
                    sendPinPage(output, 200, "OK", null)
                }
                socket.close()
                return
            }

            if (isPinLockedOut(clientIp)) {
                sendBytes(output, 429, "Too Many Requests", "application/json; charset=utf-8", """{"ok":false,"error":"too many attempts"}""".toByteArray())
                socket.close()
                return
            }

            val token = suppliedPin(request)
            if (!verifyPin(token)) {
                if (!token.isNullOrEmpty() && recordPinFailure(clientIp)) {
                    sendBytes(output, 429, "Too Many Requests", "application/json; charset=utf-8", """{"ok":false,"error":"too many attempts"}""".toByteArray())
                } else {
                    sendBytes(output, 401, "Unauthorized", "application/json; charset=utf-8", """{"ok":false,"error":"unauthorized"}""".toByteArray())
                }
                socket.close()
                return
            }
            clearPinFailures(clientIp)

            if (request.headers["upgrade"]?.equals("websocket", ignoreCase = true) == true && request.path == "/ws") {
                handleWebSocket(socket, input, output, request) {
                    deadline?.cancel(false)
                    handshakeSlots.release()
                    handshakeHeld = false
                }
            } else {
                val releaseHandshake = {
                    deadline?.cancel(false)
                    if (handshakeHeld) {
                        handshakeSlots.release()
                        handshakeHeld = false
                    }
                }
                when {
                    request.path == "/api/files" && request.method == "GET" -> {
                        val json = onListFiles?.invoke() ?: "[]"
                        sendBytes(output, 200, "OK", "application/json; charset=utf-8", json.toByteArray())
                    }
                    request.path == "/api/download" && request.method == "GET" -> {
                        releaseHandshake()
                        socket.soTimeout = 15_000
                        serveDownload(output, queryParam(request.query, "name"))
                    }
                    request.path == "/api/upload" && request.method == "POST" -> {
                        releaseHandshake()
                        socket.soTimeout = 15_000
                        serveUpload(input, output, request)
                    }
                    request.path == ContinuityProtocol.ENDPOINT_DROP && request.method == "POST" -> {
                        releaseHandshake()
                        socket.soTimeout = 30_000
                        serveUpload(input, output, request)
                    }
                    request.path == ContinuityProtocol.ENDPOINT_CLIPBOARD && request.method == "POST" -> {
                        serveContinuityClipboard(input, output, request)
                    }
                    else -> serveFile(output, request)
                }
                socket.close()
            }
        } catch (_: Exception) {
            runCatching { socket.close() }
        } finally {
            deadline?.cancel(false)
            if (handshakeHeld) handshakeSlots.release()
        }
    }

    private fun handleAuth(input: InputStream, output: OutputStream, request: Request, clientIp: String) {
        if (isPinLockedOut(clientIp)) {
            sendBytes(output, 429, "Too Many Requests", "application/json; charset=utf-8", """{"ok":false,"error":"locked"}""".toByteArray())
            return
        }
        var candidate = request.headers["x-olyvexis-pin"] ?: queryParam(request.query, "pin")
        if (candidate == null) {
            val contentLength = (request.headers["content-length"]?.toIntOrNull() ?: 0).coerceIn(0, MAX_AUTH_BODY_BYTES)
            if (contentLength > 0) {
                val buf = ByteArray(contentLength)
                var read = 0
                while (read < contentLength) {
                    val n = input.read(buf, read, contentLength - read)
                    if (n < 0) break
                    read += n
                }
                val raw = String(buf, 0, read, StandardCharsets.UTF_8).trim()
                candidate = if (raw.startsWith("{")) {
                    runCatching { org.json.JSONObject(raw).optString("pin") }.getOrNull()
                } else {
                    queryParam(raw, "pin")?.let {
                        runCatching { URLDecoder.decode(it, StandardCharsets.UTF_8.name()) }.getOrDefault(it)
                    } ?: raw
                }
            }
        }
        if (verifyPin(candidate)) {
            clearPinFailures(clientIp)
            sendBytes(
                output,
                200,
                "OK",
                "application/json; charset=utf-8",
                """{"ok":true}""".toByteArray(),
                extraHeaders = "Set-Cookie: ${pinCookieHeader()}\r\n",
            )
        } else {
            val locked = recordPinFailure(clientIp)
            if (locked) {
                sendBytes(output, 429, "Too Many Requests", "application/json; charset=utf-8", """{"ok":false,"error":"locked"}""".toByteArray())
            } else {
                sendBytes(output, 401, "Unauthorized", "application/json; charset=utf-8", """{"ok":false,"error":"invalid_pin"}""".toByteArray())
            }
        }
    }

    private fun sendPinPage(output: OutputStream, status: Int, reason: String, errorText: String?) {
        val errorHtml = errorText?.let { """<p id="err" class="err">$it</p>""" } ?: """<p id="err" class="err"></p>"""
        val html = """
            <!doctype html>
            <html lang="en">
            <head>
              <meta charset="utf-8">
              <meta name="viewport" content="width=device-width, initial-scale=1">
              <title>Olyvexis - Enter PIN</title>
              <style>
                :root { color-scheme: dark; }
                body { margin: 0; min-height: 100vh; display: flex; align-items: center; justify-content: center;
                       background: #0b0d12; color: #f5f7fb; font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", system-ui, sans-serif; }
                .card { width: 360px; max-width: calc(100vw - 32px); padding: 28px 24px; border-radius: 16px;
                        background: #141821; border: 1px solid #262c3a; box-shadow: 0 20px 50px rgba(0,0,0,.5); text-align: center; }
                h1 { margin: 0 0 8px; font-size: 20px; font-weight: 600; }
                p { margin: 0 0 18px; color: #9aa4b6; font-size: 13.5px; line-height: 1.45; }
                input { width: 100%; box-sizing: border-box; padding: 12px 14px; border-radius: 10px; border: 1px solid #30384a;
                        background: #0c0f16; color: #fff; font-size: 22px; letter-spacing: 6px; text-align: center; font-family: monospace; }
                button { width: 100%; margin-top: 14px; padding: 12px; border: 0; border-radius: 10px;
                         background: #0a84ff; color: #fff; font-size: 15px; font-weight: 600; cursor: pointer; }
                button:disabled { opacity: 0.6; cursor: default; }
                .err { min-height: 18px; margin: 12px 0 0; color: #ff6b6b; font-size: 13px; }
              </style>
            </head>
            <body>
              <form class="card" id="pinForm">
                <h1>Olyvexis</h1>
                <p>Enter the 6-digit pairing PIN shown on your phone.</p>
                <input id="pin" name="pin" type="password" inputmode="numeric" pattern="[0-9]*" maxlength="6" autocomplete="one-time-code" placeholder="000000" autofocus required>
                <button id="submitBtn" type="submit">Connect</button>
                $errorHtml
              </form>
              <script>
                var form = document.getElementById('pinForm');
                var input = document.getElementById('pin');
                var err = document.getElementById('err');
                var btn = document.getElementById('submitBtn');
                form.addEventListener('submit', function(e) {
                  e.preventDefault();
                  err.textContent = '';
                  btn.disabled = true;
                  var pin = input.value.trim();
                  fetch('/api/auth', {
                    method: 'POST',
                    credentials: 'same-origin',
                    headers: { 'Content-Type': 'application/json' },
                    body: JSON.stringify({ pin: pin })
                  }).then(function(res) {
                    if (res.ok) {
                      try { sessionStorage.setItem('olyvexis_pin', pin); } catch (se) {}
                      location.replace(location.pathname + '?pin=' + encodeURIComponent(pin));
                      return;
                    }
                    err.textContent = res.status === 429
                      ? 'Too many failed attempts. Wait 60 seconds and try again.'
                      : 'Invalid PIN. Check the 6-digit PIN on your phone.';
                    btn.disabled = false;
                    input.select();
                  }).catch(function() {
                    err.textContent = 'Connection error. Please try again.';
                    btn.disabled = false;
                    input.select();
                  });
                });
              </script>
            </body>
            </html>
        """.trimIndent().toByteArray(StandardCharsets.UTF_8)
        sendBytes(output, status, reason, "text/html; charset=utf-8", html)
    }

    private fun handleWebSocket(socket: Socket, input: InputStream, output: OutputStream, request: Request, handshakeComplete: () -> Unit) {
        val key = request.headers["sec-websocket-key"] ?: return socket.close()
        output.write(WebSocket.handshakeResponse(key).toByteArray())
        output.flush()

        if (stopped) return socket.close()
        socket.soTimeout = CLIENT_TIMEOUT_MS
        runCatching { socket.sendBufferSize = 128 * 1024 }
        handshakeComplete()

        val wantsJpeg = preferredVideoMode == VIDEO_MODE_MJPEG ||
            queryParam(request.query, "mode").equals(VIDEO_MODE_MJPEG, ignoreCase = true)
        val client = synchronized(lock) {
            if (stopped) return socket.close()
            Client(socket, output, WebSocket.frame(WebSocket.OP_TEXT, helloJson()), initialJpeg = wantsJpeg)
                .also { clients += it }
        }
        notifyJpegDemand()
        onClientsChanged(clients.size)
        Log.i(TAG, "New client: ${socket.inetAddress.hostAddress ?: "unknown"} (mode=${if (wantsJpeg) VIDEO_MODE_MJPEG else VIDEO_MODE_H264})")
        client.startWriter()
        onKeyFrameNeeded()

        try {
            while (true) {
                val msg = WebSocket.read(input)
                when (msg.opcode) {
                    WebSocket.OP_TEXT -> {
                        val text = msg.text
                        val parsed = runCatching { org.json.JSONObject(text) }.getOrNull()
                        when {
                            parsed?.optString("type") == "keyframe" -> {
                                client.waitingForKey = true
                                onKeyFrameNeeded()
                            }
                            parsed?.optString("t") == "mode" -> {
                                val nextJpeg = parsed.optString("mode").equals(VIDEO_MODE_MJPEG, ignoreCase = true)
                                client.switchJpegMode(nextJpeg)
                                notifyJpegDemand()
                                onKeyFrameNeeded()
                            }
                            parsed?.optString("t") == "ping" -> {
                                val ts = parsed.optLong("ts", 0L)
                                client.offerControl(WebSocket.frame(WebSocket.OP_TEXT, """{"type":"pong","ts":$ts}""".toByteArray()))
                            }
                            parsed?.optString("t") == "audio" -> {
                                val on = parsed.optBoolean("on", false)
                                client.setAudio(on)
                                if (on) {
                                    synchronized(lock) { audioDemand = true }
                                    onAudioDemandChanged(true)
                                } else {
                                    notifyAudioDemand()
                                }
                            }
                            else -> onClientMessage(text)
                        }
                    }
                    WebSocket.OP_PING -> client.offerControl(WebSocket.frame(WebSocket.OP_PONG, msg.payload))
                    WebSocket.OP_CLOSE -> break
                }
            }
        } catch (_: Exception) {
        } finally {
            client.close()
            clients -= client
            notifyAudioDemand()
            notifyJpegDemand()
            onClientsChanged(clients.size)
        }
    }

    private fun sendBytes(
        output: OutputStream,
        status: Int,
        reason: String,
        contentType: String,
        body: ByteArray,
        extraHeaders: String = "",
    ) {
        val header = "HTTP/1.1 $status $reason\r\nContent-Type: $contentType\r\nContent-Length: ${body.size}\r\n" +
            extraHeaders +
            "Cache-Control: no-store\r\nConnection: close\r\n\r\n"
        output.write(header.toByteArray())
        output.write(body)
        output.flush()
    }

    private fun serveDownload(output: OutputStream, rawName: String?) {
        val file = rawName?.let { onDownloadFile?.invoke(it) }
        if (file == null || !file.isFile) {
            sendBytes(output, 404, "Not Found", "text/plain; charset=utf-8", "Not found".toByteArray())
            return
        }
        val safeHeaderName = file.name.replace('"', '_')
        val header = "HTTP/1.1 200 OK\r\nContent-Type: application/octet-stream\r\n" +
            "Content-Disposition: attachment; filename=\"$safeHeaderName\"\r\n" +
            "Content-Length: ${file.length()}\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n"
        output.write(header.toByteArray())
        file.inputStream().use { inp ->
            val buf = ByteArray(32 * 1024)
            while (true) {
                val n = inp.read(buf)
                if (n < 0) break
                output.write(buf, 0, n)
            }
        }
        output.flush()
    }

    private fun serveUpload(input: InputStream, output: OutputStream, request: Request) {
        val handler = onUploadFile
        if (handler == null) {
            sendBytes(output, 501, "Not Implemented", "application/json", """{"ok":false,"error":"disabled"}""".toByteArray())
            return
        }
        val rawName = request.headers["x-file-name"]?.let { encoded ->
            runCatching { URLDecoder.decode(encoded, StandardCharsets.UTF_8.name()) }.getOrDefault(encoded)
        } ?: queryParam(request.query, "name")?.let { encoded ->
            runCatching { URLDecoder.decode(encoded, StandardCharsets.UTF_8.name()) }.getOrDefault(encoded)
        } ?: "upload.bin"
        val contentLength = request.headers["content-length"]?.toLongOrNull()
        if (contentLength == null || contentLength < 0) {
            sendBytes(output, 400, "Bad Request", "application/json", """{"ok":false,"error":"missing content-length"}""".toByteArray())
            return
        }
        if (contentLength > FileTransferStore.MAX_UPLOAD_BYTES) {
            sendBytes(output, 413, "Payload Too Large", "application/json", """{"ok":false,"error":"too large"}""".toByteArray())
            return
        }
        handler(rawName, contentLength, input).fold(
            onSuccess = { savedName ->
                val body = """{"ok":true,"name":"${ContinuityProtocol.escapeJson(savedName)}"}""".toByteArray(StandardCharsets.UTF_8)
                sendBytes(output, 200, "OK", "application/json; charset=utf-8", body)
            },
            onFailure = { e ->
                val err = ContinuityProtocol.escapeJson(e.message ?: "upload failed")
                val body = """{"ok":false,"error":"$err"}""".toByteArray(StandardCharsets.UTF_8)
                sendBytes(output, 400, "Bad Request", "application/json; charset=utf-8", body)
            },
        )
    }

    private fun extractJsonStringField(raw: String, key: String): String {
        val fromOrgJson = runCatching { org.json.JSONObject(raw).optString(key, "") }.getOrNull()
        if (!fromOrgJson.isNullOrEmpty()) return fromOrgJson
        val match = Regex("\"$key\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").find(raw) ?: return ""
        return match.groupValues[1]
            .replace("\\n", "\n")
            .replace("\\r", "\r")
            .replace("\\t", "\t")
            .replace("\\\"", "\"")
            .replace("\\\\", "\\")
    }

    private fun serveContinuityClipboard(input: InputStream, output: OutputStream, request: Request) {
        val len = (request.headers["content-length"]?.toIntOrNull() ?: 0).coerceIn(0, 64 * 1024)
        val buf = ByteArray(len)
        var read = 0
        while (read < len) {
            val n = input.read(buf, read, len - read)
            if (n < 0) break
            read += n
        }
        val raw = String(buf, 0, read, StandardCharsets.UTF_8)
        val text = extractJsonStringField(raw, "text")
        if (text.isEmpty()) {
            sendBytes(output, 400, "Bad Request", "application/json; charset=utf-8", """{"ok":false,"error":"empty clipboard"}""".toByteArray())
            return
        }
        onRemoteClipboard?.invoke(text)
        sendBytes(output, 200, "OK", "application/json; charset=utf-8", """{"ok":true}""".toByteArray())
    }

    private fun queryParam(query: String, key: String): String? {
        if (query.isEmpty()) return null
        for (pair in query.split('&')) {
            val eq = pair.indexOf('=')
            if (eq > 0 && pair.substring(0, eq) == key) {
                return pair.substring(eq + 1)
            }
        }
        return null
    }

    private fun serveFile(output: OutputStream, request: Request, setCookie: String? = null) {
        val name = request.path.trimStart('/').ifEmpty { "index.html" }
        // Block path traversal outside the web assets directory.
        val body = if (name.contains("..")) {
            null
        } else {
            assets?.let { am -> runCatching { am.open("web/$name").use { it.readBytes() } }.getOrNull() }
        }
        val cookieLine = setCookie?.let { "Set-Cookie: $it\r\n" } ?: ""
        val header = if (body == null) {
            "HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\n${cookieLine}Connection: close\r\n\r\n"
        } else {
            "HTTP/1.1 200 OK\r\nContent-Type: ${contentType(name)}\r\nContent-Length: ${body.size}\r\n" +
                cookieLine +
                "Cache-Control: no-store\r\nConnection: close\r\n\r\n"
        }
        output.write(header.toByteArray())
        if (body != null && request.method != "HEAD") output.write(body)
        output.flush()
    }

    private fun contentType(name: String) = when (name.substringAfterLast('.')) {
        "html" -> "text/html; charset=utf-8"
        "js" -> "text/javascript; charset=utf-8"
        "css" -> "text/css; charset=utf-8"
        "svg" -> "image/svg+xml"
        "png" -> "image/png"
        else -> "application/octet-stream"
    }

    private class Request(
        val method: String,
        val path: String,
        val query: String,
        val headers: Map<String, String>,
    )

    /** Read HTTP request line and headers byte-by-byte so following WebSocket frames are not consumed. */
    private fun readRequest(input: InputStream): Request? {
        val lines = mutableListOf<String>()
        val line = ByteArrayOutputStream()
        var total = 0
        while (true) {
            val b = input.read()
            if (b < 0) return null
            if (++total > 16 * 1024) return null
            if (b == '\n'.code) {
                val s = line.toString(Charsets.UTF_8.name()).trimEnd('\r')
                line.reset()
                if (s.isEmpty()) break
                if (lines.size > MAX_HEADERS) return null
                lines += s
            } else {
                line.write(b)
            }
        }
        val parts = lines.firstOrNull()?.split(' ') ?: return null
        if (parts.size < 2) return null
        val target = parts[1]
        val path = target.substringBefore('?')
        val query = target.substringAfter('?', "")
        val headers = lines.drop(1).associate { it.substringBefore(':').trim().lowercase() to it.substringAfter(':').trim() }
        return Request(parts[0], path, query, headers)
    }

    private inner class Client(
        private val socket: Socket,
        private val output: OutputStream,
        private val hello: ByteArray,
        initialJpeg: Boolean = false,
    ) {
        private val queueLock = Object()
        private val queue = ArrayDeque<ByteArray>(CLIENT_QUEUE)
        private val audioQueue = ArrayDeque<ByteArray>(AUDIO_QUEUE)
        @Volatile var waitingForKey = true
        @Volatile var jpegMode = initialJpeg
            private set
        @Volatile var audioEnabled = false
        @Volatile private var open = true
        @Volatile private var writeStartedNanos = 0L

        fun writeStalled(now: Long) = writeStartedNanos.let {
            it != 0L && now - it > TimeUnit.MILLISECONDS.toNanos(WRITE_TIMEOUT_MS)
        }

        fun offerVideo(frame: ByteArray): Boolean = synchronized(queueLock) {
            if (!open || queue.size >= CLIENT_QUEUE) return false
            queue.addLast(frame)
            queueLock.notifyAll()
            true
        }

        fun offerJpeg(frame: ByteArray) = synchronized(queueLock) {
            if (!open || !jpegMode) return
            while (queue.size >= JPEG_QUEUE) queue.removeFirst()
            queue.addLast(frame)
            queueLock.notifyAll()
        }

        fun switchJpegMode(enabled: Boolean) = synchronized(queueLock) {
            if (jpegMode == enabled) return
            jpegMode = enabled
            queue.clear()
            waitingForKey = !enabled
            queueLock.notifyAll()
        }

        fun resetForVideo(helloFrame: ByteArray) = synchronized(queueLock) {
            queue.clear()
            waitingForKey = true
            if (open) queue.addLast(helloFrame)
            queueLock.notifyAll()
        }

        fun offerControl(frame: ByteArray) = synchronized(queueLock) {
            if (!open) return
            while (queue.size >= CLIENT_QUEUE * 2) queue.removeFirst()
            queue.addLast(frame)
            queueLock.notifyAll()
        }

        fun offerAudio(frame: ByteArray) = synchronized(queueLock) {
            if (!open || !audioEnabled) return
            while (audioQueue.size >= AUDIO_QUEUE) audioQueue.removeFirst()
            audioQueue.addLast(frame)
            queueLock.notifyAll()
        }

        fun setAudio(enabled: Boolean) = synchronized(queueLock) {
            audioEnabled = enabled
            if (!enabled) audioQueue.clear()
            queueLock.notifyAll()
        }

        private fun nextFrame(): ByteArray? = synchronized(queueLock) {
            while (open && queue.isEmpty() && audioQueue.isEmpty()) {
                queueLock.wait(500)
            }
            if (!open) return null
            queue.pollFirst() ?: audioQueue.pollFirst()
        }

        private fun write(bytes: ByteArray) {
            writeStartedNanos = System.nanoTime()
            try {
                output.write(bytes)
                output.flush()
            } finally {
                writeStartedNanos = 0L
            }
        }

        fun startWriter() {
            thread(name = "ws-writer") {
                try {
                    write(hello)
                    while (open) {
                        val frame = nextFrame() ?: continue
                        write(frame)
                    }
                } catch (_: Exception) {
                    close()
                }
            }
        }

        fun close() {
            synchronized(queueLock) {
                if (!open) return
                open = false
                audioEnabled = false
                queue.clear()
                audioQueue.clear()
                queueLock.notifyAll()
            }
            runCatching { socket.close() }
        }
    }
}
