package dev.kryvanta.olyvexis.stream

import android.content.res.AssetManager
import android.util.Log
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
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
    private val assets: AssetManager,
    private var width: Int,
    private var height: Int,
    /** Preferred port; tries subsequent ports if busy. Actual bound port is in [port] after [start]. */
    private val preferredPort: Int = DEFAULT_PORT,
    private val sslContext: SSLContext? = null,
    private val onKeyFrameNeeded: () -> Unit,
    private val onClientsChanged: (Int) -> Unit,
    private val onClientMessage: (String) -> Unit = {},
    private val onListFiles: (() -> String)? = null,
    private val onDownloadFile: ((String) -> java.io.File?)? = null,
    private val onUploadFile: ((String, Long, InputStream) -> Result<String>)? = null,
    private val onAudioDemandChanged: (Boolean) -> Unit = {},
) {
    companion object {
        const val DEFAULT_PORT = 8765
        private const val TAG = "Olyvexis/Server"
        private const val FLAG_KEY = 2
        private const val FLAG_AUDIO = 4

        /** Max queued packets per client; when full, drops until the next keyframe. */
        private const val CLIENT_QUEUE = 4
        private const val AUDIO_QUEUE = 4
        private const val MAX_CONNECTIONS = 16
        private const val MAX_HANDSHAKES = 8
        private const val HANDSHAKE_TIMEOUT_MS = 5_000
        private const val CLIENT_TIMEOUT_MS = 30_000
        private const val WRITE_TIMEOUT_MS = 10_000L
    }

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
        connections.forEach { runCatching { it.close() } }
        watchdog.shutdownNow()
        onClientsChanged(0)
    }

    private fun helloJson(): ByteArray {
        val httpsPart = httpsPort?.let { ""","httpsPort":$it""" } ?: ""
        return """{"type":"hello","width":$width,"height":$height$httpsPart}""".toByteArray()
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
                    else -> serveFile(output, request)
                }
                socket.close()
            }
        } catch (e: Exception) {
            Log.d(TAG, "Connection error: $e")
            runCatching { socket.close() }
        } finally {
            deadline?.cancel(false)
            if (handshakeHeld) handshakeSlots.release()
        }
    }

    private fun handleWebSocket(socket: Socket, input: InputStream, output: OutputStream, request: Request, handshakeComplete: () -> Unit) {
        val key = request.headers["sec-websocket-key"] ?: return socket.close()
        output.write(WebSocket.handshakeResponse(key).toByteArray())
        output.flush()

        if (stopped) return socket.close()
        socket.soTimeout = CLIENT_TIMEOUT_MS
        runCatching { socket.sendBufferSize = 128 * 1024 }
        handshakeComplete()

        val client = synchronized(lock) {
            if (stopped) return socket.close()
            Client(socket, output, WebSocket.frame(WebSocket.OP_TEXT, helloJson())).also { clients += it }
        }
        onClientsChanged(clients.size)
        Log.i(TAG, "New client: ${socket.inetAddress.hostAddress ?: "unknown"}")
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
        } catch (e: Exception) {
            Log.d(TAG, "Client disconnected: $e")
        } finally {
            client.close()
            clients -= client
            notifyAudioDemand()
            onClientsChanged(clients.size)
        }
    }

    private fun sendBytes(output: OutputStream, status: Int, reason: String, contentType: String, body: ByteArray) {
        val header = "HTTP/1.1 $status $reason\r\nContent-Type: $contentType\r\nContent-Length: ${body.size}\r\n" +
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
        val rawName = queryParam(request.query, "name") ?: "upload.bin"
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
                val body = org.json.JSONObject().put("ok", true).put("name", savedName).toString().toByteArray()
                sendBytes(output, 200, "OK", "application/json; charset=utf-8", body)
            },
            onFailure = { e ->
                val body = org.json.JSONObject().put("ok", false).put("error", e.message ?: "upload failed").toString().toByteArray()
                sendBytes(output, 400, "Bad Request", "application/json; charset=utf-8", body)
            },
        )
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

    private fun serveFile(output: OutputStream, request: Request) {
        val name = request.path.trimStart('/').ifEmpty { "index.html" }
        // Block path traversal outside the web assets directory.
        val body = if (name.contains("..")) null else runCatching { assets.open("web/$name").use { it.readBytes() } }.getOrNull()
        val header = if (body == null) {
            "HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
        } else {
            "HTTP/1.1 200 OK\r\nContent-Type: ${contentType(name)}\r\nContent-Length: ${body.size}\r\n" +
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
    ) {
        private val queueLock = Object()
        private val queue = ArrayDeque<ByteArray>(CLIENT_QUEUE)
        private val audioQueue = ArrayDeque<ByteArray>(AUDIO_QUEUE)
        @Volatile var waitingForKey = true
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
                } catch (e: Exception) {
                    Log.d(TAG, "Write failed: $e")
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
