package dev.kryvanta.olyvexis.stream

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicLong

class StreamServerAuthTest {
    private fun newServer(
        pin: String = "482913",
        clock: AtomicLong = AtomicLong(1_000_000L),
        preferredPort: Int = 18765,
    ): StreamServer = StreamServer(
        assets = null,
        width = 1280,
        height = 720,
        preferredPort = preferredPort,
        pairingPin = pin,
        nowMs = clock::get,
        onKeyFrameNeeded = {},
        onClientsChanged = {},
        onListFiles = { "[]" },
    )

    private fun httpRaw(port: Int, rawRequest: String): String {
        Socket("127.0.0.1", port).use { s ->
            s.soTimeout = 3_000
            val out = s.getOutputStream()
            out.write(rawRequest.toByteArray(StandardCharsets.UTF_8))
            out.flush()
            return BufferedReader(InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8)).readText()
        }
    }

    @Test
    fun pinVerificationAndCookieExtraction() {
        val srv = newServer(pin = "654321")
        assertTrue(srv.verifyPin("654321"))
        assertTrue(srv.verifyPin(" 654321 "))
        assertFalse(srv.verifyPin("654320"))
        assertFalse(srv.verifyPin(""))
        assertFalse(srv.verifyPin(null))

        assertEquals("654321", StreamServer.extractCookie("foo=bar; olyvexis_pin=654321; a=b", StreamServer.PIN_COOKIE_NAME))
        assertNull(StreamServer.extractCookie("foo=bar", StreamServer.PIN_COOKIE_NAME))
    }

    @Test
    fun pinBruteForceLocksOutAndRecoversAfterWindow() {
        val clock = AtomicLong(10_000L)
        val srv = newServer(pin = "112233", clock = clock)
        val ip = "192.168.1.50"

        repeat(StreamServer.MAX_PIN_FAILURES - 1) {
            assertFalse(srv.recordPinFailure(ip))
            assertFalse(srv.isPinLockedOut(ip))
        }
        assertTrue(srv.recordPinFailure(ip))
        assertTrue(srv.isPinLockedOut(ip))

        clock.addAndGet(StreamServer.PIN_LOCKOUT_MS - 1)
        assertTrue(srv.isPinLockedOut(ip))

        clock.addAndGet(2)
        assertFalse(srv.isPinLockedOut(ip))
    }

    @Test
    fun unauthenticatedApiAndWsAreRejectedAndAuthSetsCookie() {
        val clock = AtomicLong(50_000L)
        val srv = newServer(pin = "246810", clock = clock, preferredPort = 18800)
        srv.start()
        try {
            val unauthFiles = httpRaw(srv.port, "GET /api/files HTTP/1.1\r\nHost: localhost\r\n\r\n")
            assertTrue(unauthFiles.startsWith("HTTP/1.1 401 "))

            val unauthWs = httpRaw(
                srv.port,
                "GET /ws HTTP/1.1\r\nHost: localhost\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\n\r\n",
            )
            assertTrue(unauthWs.startsWith("HTTP/1.1 401 "))

            val loginPage = httpRaw(srv.port, "GET / HTTP/1.1\r\nHost: localhost\r\n\r\n")
            assertTrue(loginPage.startsWith("HTTP/1.1 200 "))
            assertTrue(loginPage.contains("pairing PIN"))

            val authOk = httpRaw(
                srv.port,
                "POST /api/auth HTTP/1.1\r\nHost: localhost\r\nContent-Type: application/x-www-form-urlencoded\r\nContent-Length: 10\r\n\r\npin=246810",
            )
            assertTrue(authOk.startsWith("HTTP/1.1 200 "))
            assertTrue(authOk.contains("Set-Cookie: olyvexis_pin=246810; HttpOnly; SameSite=Strict; Path=/"))

            val authedFiles = httpRaw(
                srv.port,
                "GET /api/files HTTP/1.1\r\nHost: localhost\r\nCookie: olyvexis_pin=246810\r\n\r\n",
            )
            assertTrue(authedFiles.startsWith("HTTP/1.1 200 "))
            assertTrue(authedFiles.endsWith("[]"))

            val queryAuthedFiles = httpRaw(
                srv.port,
                "GET /api/files?pin=246810 HTTP/1.1\r\nHost: localhost\r\n\r\n",
            )
            assertTrue(queryAuthedFiles.startsWith("HTTP/1.1 200 "))
            assertTrue(queryAuthedFiles.endsWith("[]"))
        } finally {
            srv.stop()
        }
    }

    @Test
    fun repeatedInvalidPinReturns429() {
        val clock = AtomicLong(100_000L)
        val srv = newServer(pin = "999888", clock = clock, preferredPort = 18820)
        srv.start()
        try {
            repeat(StreamServer.MAX_PIN_FAILURES - 1) {
                val res = httpRaw(
                    srv.port,
                    "POST /api/auth HTTP/1.1\r\nHost: localhost\r\nX-Olyvexis-Pin: 000000\r\n\r\n",
                )
                assertTrue(res.startsWith("HTTP/1.1 401 "))
            }
            val locked = httpRaw(
                srv.port,
                "POST /api/auth HTTP/1.1\r\nHost: localhost\r\nX-Olyvexis-Pin: 000000\r\n\r\n",
            )
            assertTrue(locked.startsWith("HTTP/1.1 429 "))

            // Even the right PIN is blocked until lockout expires
            val stillLocked = httpRaw(
                srv.port,
                "GET /api/files?pin=999888 HTTP/1.1\r\nHost: localhost\r\n\r\n",
            )
            assertTrue(stillLocked.startsWith("HTTP/1.1 429 "))
        } finally {
            srv.stop()
        }
    }

    @Test
    fun generatePinProducesSixDigits() {
        val p1 = StreamServer.generatePin()
        val p2 = StreamServer.generatePin()
        assertTrue(p1.matches(Regex("\\d{6}")))
        assertTrue(p2.matches(Regex("\\d{6}")))
        // Sanity check format; collisions are 1-in-1,000,000
        assertNotEquals("0000000", p1)
    }

    @Test
    fun continuityInfoDropAndClipboardWorkWithKryvantaPin() {
        val uploaded = mutableListOf<Pair<String, String>>()
        val clips = mutableListOf<String>()
        val srv = StreamServer(
            assets = null,
            width = 1280,
            height = 720,
            preferredPort = 18840,
            pairingPin = "778899",
            onKeyFrameNeeded = {},
            onClientsChanged = {},
            onUploadFile = { name, len, input ->
                val data = ByteArray(len.toInt())
                var read = 0
                while (read < data.size) {
                    val n = input.read(data, read, data.size - read)
                    if (n < 0) break
                    read += n
                }
                uploaded += name to String(data, 0, read, StandardCharsets.UTF_8)
                Result.success(name)
            },
            onRemoteClipboard = { clips += it },
        )
        srv.start()
        try {
            val info = httpRaw(srv.port, "GET /api/continuity/info HTTP/1.1\r\nHost: localhost\r\n\r\n")
            assertTrue(info.startsWith("HTTP/1.1 200 "))
            assertTrue(info.contains("\"app\":\"olyvexis\""))
            assertTrue(info.contains("\"protocol\":1"))

            val dropNoPin = httpRaw(
                srv.port,
                "POST /api/continuity/drop HTTP/1.1\r\nHost: localhost\r\nX-File-Name: note.txt\r\nContent-Length: 5\r\n\r\nhello",
            )
            assertTrue(dropNoPin.startsWith("HTTP/1.1 401 "))

            val dropOk = httpRaw(
                srv.port,
                "POST /api/continuity/drop HTTP/1.1\r\nHost: localhost\r\nX-Kryvanta-Pin: 778899\r\nX-File-Name: hello%20world.txt\r\nContent-Length: 5\r\n\r\nhello",
            )
            assertTrue(dropOk.startsWith("HTTP/1.1 200 "))
            assertEquals(listOf("hello world.txt" to "hello"), uploaded)

            val clipBody = """{"text":"from mirrovex"}"""
            val clipOk = httpRaw(
                srv.port,
                "POST /api/continuity/clipboard HTTP/1.1\r\nHost: localhost\r\nX-Kryvanta-Pin: 778899\r\nContent-Length: ${clipBody.length}\r\n\r\n$clipBody",
            )
            assertTrue(clipOk.startsWith("HTTP/1.1 200 "))
            assertEquals(listOf("from mirrovex"), clips)
        } finally {
            srv.stop()
        }
    }

    @Test
    fun staticMseScriptIsNotBlockedWhenCookiesAreAbsent() {
        val srv = newServer(pin = "135790", preferredPort = 18860)
        srv.start()
        try {
            val res = httpRaw(srv.port, "GET /mse.js HTTP/1.1\r\nHost: localhost\r\n\r\n")
            // With assets = null in JVM tests, serveFile returns 404 rather than 401 Unauthorized.
            assertTrue(res.startsWith("HTTP/1.1 404 "))
        } finally {
            srv.stop()
        }
    }
}
