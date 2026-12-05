package dev.kryvanta.olyvexis.stream

import android.content.res.AssetManager
import android.util.Log
import dev.kryvanta.olyvexis.stream.WebSocket.writeFrame
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.nio.ByteBuffer
import java.util.concurrent.ArrayBlockingQueue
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
) {
    companion object {
        const val DEFAULT_PORT = 8765
        private const val TAG = "Olyvexis/Server"
        private const val FLAG_CONFIG = 1
        private const val FLAG_KEY = 2

        /** Max queued packets per client; when full, drops until the next keyframe. */
        private const val CLIENT_QUEUE = 12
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

    /** Latest SPS/PPS prepended before every keyframe so new clients can decode immediately. */
    @Volatile private var config: ByteArray? = null

    private val lock = Any()

    fun start() {
        stopped = false
        watchdog.scheduleWithFixedDelay({
            val now = System.nanoTime()
            clients.forEach { if (it.writeStalled(now)) it.close() }
        }, 5, 5, TimeUnit.SECONDS)
        val socket = bindFirstFree(preferredPort, attempts = 10) { ServerSocket() }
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
                client.queue.clear()
                client.waitingForKey = true
                client.queue.offer(frame)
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
        val cfg = config
        val payload = if (packet.isKeyFrame && cfg != null) cfg + packet.data else packet.data
        val flags = (if (packet.isKeyFrame) FLAG_KEY else 0) or (if (packet.isKeyFrame && cfg != null) FLAG_CONFIG else 0)
        val message = ByteBuffer.allocate(9 + payload.size).put(flags.toByte()).putLong(packet.ptsUs).put(payload).array()
        val frame = WebSocket.frame(WebSocket.OP_BINARY, message)

        var needKey = false
        synchronized(lock) {
            for (client in clients) {
                if (client.waitingForKey && !packet.isKeyFrame) continue
                if (client.queue.offer(frame)) {
                    if (packet.isKeyFrame) client.waitingForKey = false
                } else {
                    // Client falling behind: drop queued packets and wait for the next keyframe.
                    client.queue.clear()
                    client.queue.offer(WebSocket.frame(WebSocket.OP_TEXT, helloJson()))
                    client.waitingForKey = true
                    needKey = true
                }
            }
        }
        if (needKey) onKeyFrameNeeded()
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
                serveFile(output, request)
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
                        when {
                            text.contains("\"keyframe\"") -> {
                                client.waitingForKey = true
                                onKeyFrameNeeded()
                            }
                            text.contains("\"ping\"") -> {
                                val ts = Regex(""""ts"\s*:\s*(\d+)""").find(text)?.groupValues?.get(1) ?: "0"
                                client.queue.offer(WebSocket.frame(WebSocket.OP_TEXT, """{"type":"pong","ts":$ts}""".toByteArray()))
                            }
                            else -> onClientMessage(text)
                        }
                    }
                    WebSocket.OP_PING -> client.queue.offer(WebSocket.frame(WebSocket.OP_PONG, msg.payload))
                    WebSocket.OP_CLOSE -> break
                }
            }
        } catch (e: Exception) {
            Log.d(TAG, "Client disconnected: $e")
        } finally {
            client.close()
            clients -= client
            onClientsChanged(clients.size)
        }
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
        val headers = lines.drop(1).associate { it.substringBefore(':').trim().lowercase() to it.substringAfter(':').trim() }
        return Request(parts[0], path, headers)
    }

    private inner class Client(
        private val socket: Socket,
        private val output: OutputStream,
        private val hello: ByteArray,
    ) {
        val queue = ArrayBlockingQueue<ByteArray>(CLIENT_QUEUE)
        @Volatile var waitingForKey = true
        @Volatile private var open = true
        @Volatile private var writeStartedNanos = 0L

        fun writeStalled(now: Long) = writeStartedNanos.let {
            it != 0L && now - it > TimeUnit.MILLISECONDS.toNanos(WRITE_TIMEOUT_MS)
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
                        val frame = queue.poll(500, TimeUnit.MILLISECONDS) ?: continue
                        write(frame)
                    }
                } catch (e: Exception) {
                    Log.d(TAG, "Write failed: $e")
                    close()
                }
            }
        }

        fun close() {
            if (!open) return
            open = false
            runCatching { socket.close() }
        }
    }
}
