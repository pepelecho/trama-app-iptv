package com.trama.trama.player.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamAnalyzerTest {

    @Test
    fun httpUrl_uses1000msBuffer() {
        val profile = StreamAnalyzer.analyze("http://example.com/live/stream.ts")
        assertEquals(StreamAnalyzer.StreamProtocol.HTTP, profile.protocol)
        assertEquals(1000, profile.networkCachingMs)
    }

    @Test
    fun httpsUrl_uses1500msBuffer() {
        val profile = StreamAnalyzer.analyze("https://cdn.example.com/live/stream.ts")
        assertEquals(StreamAnalyzer.StreamProtocol.HTTPS, profile.protocol)
        assertEquals(1500, profile.networkCachingMs)
    }

    @Test
    fun m3u8Url_usesTransportProtocolNotContentType() {
        val profile = StreamAnalyzer.analyze("http://example.com/live/index.m3u8")
        assertEquals(StreamAnalyzer.StreamProtocol.HTTP, profile.protocol)
        assertEquals(1000, profile.networkCachingMs)
    }

    @Test
    fun udpUrl_uses500msBuffer() {
        val profile = StreamAnalyzer.analyze("udp://@239.0.0.1:1234")
        assertEquals(StreamAnalyzer.StreamProtocol.UDP, profile.protocol)
        assertEquals(500, profile.networkCachingMs)
    }

    @Test
    fun rtspUrl_enablesTcp() {
        val profile = StreamAnalyzer.analyze("rtsp://camera.local/stream")
        assertEquals(StreamAnalyzer.StreamProtocol.RTSP, profile.protocol)
        assertTrue(profile.useRtspTcp)
    }

    @Test
    fun tsLiveUrl_doesNotForceTsDemux() {
        val profile = StreamAnalyzer.analyze("http://server/live/user/pass/123.ts")
        assertEquals(StreamAnalyzer.StreamProtocol.HTTP, profile.protocol)
        assertEquals(1000, profile.networkCachingMs)
    }

    @Test
    fun refererForUrl_buildsOrigin() {
        assertEquals(
            "https://cdn.example.com/",
            StreamAnalyzer.refererForUrl("https://cdn.example.com/live/stream.m3u8")
        )
    }
}
