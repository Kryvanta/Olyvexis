package dev.kryvanta.olyvexis.stream

import org.junit.Assert.assertEquals
import org.junit.Test

class StreamSessionConfigTest {
    @Test
    fun qualityFromKeyResolvesUltraAndDefaultsToAuto() {
        assertEquals(StreamQuality.Ultra, StreamQuality.fromKey("ultra"))
        assertEquals(StreamQuality.Auto, StreamQuality.fromKey("auto"))
        assertEquals(StreamQuality.Balanced, StreamQuality.fromKey("balanced"))
        assertEquals(StreamQuality.Smooth, StreamQuality.fromKey("smooth"))
        assertEquals(StreamQuality.Auto, StreamQuality.fromKey("unknown"))
        assertEquals(StreamQuality.Auto, StreamQuality.fromKey(null))
    }

    @Test
    fun fpsAndBitRateCapsStayBounded() {
        assertEquals(30, StreamSession.normalizeTargetFps(24))
        assertEquals(30, StreamSession.normalizeTargetFps(30))
        assertEquals(60, StreamSession.normalizeTargetFps(60))
        assertEquals(60, StreamSession.normalizeTargetFps(120))

        assertEquals(12_000_000, StreamSession.effectiveBitRate(StreamQuality.Ultra, 2560))
        assertEquals(8_000_000, StreamSession.effectiveBitRate(StreamQuality.Ultra, 1920))
        assertEquals(4_000_000, StreamSession.effectiveBitRate(StreamQuality.Auto, 1280))
        assertEquals(2_500_000, StreamSession.effectiveBitRate(StreamQuality.Smooth, 1280))
    }

    @Test
    fun runningStateBuildsUsbReverseAndLocalhostUrl() {
        val httpsState = StreamState.Running(
            displayId = 2,
            width = 1920,
            height = 1080,
            port = 8080,
            ips = emptyList(),
            clients = 0,
            frameRate = 60,
            httpsPort = 8443,
            pairingPin = "123456",
        )
        assertEquals("adb reverse tcp:8443 tcp:8443", httpsState.usbReverseCommand)
        assertEquals("https://localhost:8443/?pin=123456", httpsState.usbLocalUrl)

        val httpState = httpsState.copy(httpsPort = null)
        assertEquals("adb reverse tcp:8080 tcp:8080", httpState.usbReverseCommand)
        assertEquals("http://localhost:8080/?pin=123456", httpState.usbLocalUrl)

        val legacyTvState = httpsState.copy(ips = listOf("192.168.1.10"), legacyTvMode = true)
        assertEquals(listOf("http://192.168.1.10:8080/"), legacyTvState.urls)
        assertEquals("http://192.168.1.10:8080/?pin=123456&mode=mjpeg", legacyTvState.qrUrl)
        assertEquals("adb reverse tcp:8080 tcp:8080", legacyTvState.usbReverseCommand)
        assertEquals("http://localhost:8080/?pin=123456&mode=mjpeg", legacyTvState.usbLocalUrl)
    }
}
