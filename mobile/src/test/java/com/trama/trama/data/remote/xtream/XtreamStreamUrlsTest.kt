package com.trama.trama.data.remote.xtream

import com.trama.trama.data.local.enums.OutputFormat
import org.junit.Assert.assertEquals
import org.junit.Test

class XtreamStreamUrlsTest {

    @Test
    fun live_tsWithoutLivePath() {
        val url = XtreamStreamUrls.live(
            serverUrl = "http://example.com:8080/",
            username = "user",
            password = "pass",
            streamId = "12345",
            format = OutputFormat.TS
        )

        assertEquals("http://example.com:8080/user/pass/12345.ts", url)
    }

    @Test
    fun live_tsWithLivePath() {
        val url = XtreamStreamUrls.live(
            serverUrl = "http://example.com:8080",
            username = "user",
            password = "pass",
            streamId = "12345",
            format = OutputFormat.TS_LIVE
        )

        assertEquals("http://example.com:8080/live/user/pass/12345.ts", url)
    }

    @Test
    fun live_m3u8WithLivePath() {
        val url = XtreamStreamUrls.live(
            serverUrl = "http://example.com:8080",
            username = "user",
            password = "pass",
            streamId = "12345",
            format = OutputFormat.M3U8
        )

        assertEquals("http://example.com:8080/live/user/pass/12345.m3u8", url)
    }

    @Test
    fun live_encodesSpecialCharactersInCredentials() {
        val url = XtreamStreamUrls.live(
            serverUrl = "http://example.com:8080",
            username = "user@box",
            password = "p:ass/word",
            streamId = "12345",
            format = OutputFormat.TS_LIVE
        )

        assertEquals(
            "http://example.com:8080/live/user%40box/p%3Aass%2Fword/12345.ts",
            url
        )
    }
}
