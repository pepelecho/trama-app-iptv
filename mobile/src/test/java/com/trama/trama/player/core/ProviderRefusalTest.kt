package com.trama.trama.player.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderRefusalTest {

    @Test
    fun rechazosDelProveedor() {
        listOf(401, 403, 407, 429, 456, 458, 509).forEach { assertTrue("$it", ProviderRefusal.isRefusal(it)) }
        listOf(null, 200, 404, 410, 500, 502, 503).forEach { assertFalse("$it", ProviderRefusal.isRefusal(it)) }
    }

    @Test
    fun direccionDeInicioDeSesion() {
        val login = "http://panel.test:8080/player_api.php?username=ana&password=s3cr3t"
        listOf(
            "http://panel.test:8080/live/ana/s3cr3t/123.ts",
            "http://panel.test:8080/ana/s3cr3t/123",
            "http://panel.test:8080/movie/ana/s3cr3t/55.mkv",
            "http://panel.test:8080/series/ana/s3cr3t/77.mp4",
            "http://panel.test:8080/timeshift/ana/s3cr3t/60/2026-01-01:10-00/123.ts",
            "http://panel.test:8080/streaming/timeshift.php?username=ana&password=s3cr3t&stream=1&start=x&duration=60"
        ).forEach { assertEquals(it, login, ProviderRefusal.accountLoginUrl(it)) }
    }

    @Test
    fun sinCuentaReconocibleNoSeInventaNada() {
        listOf(
            "http://cdn.test/hls/canal/index.m3u8",
            "http://cdn.test/a/b/c.ts",
            "https://cdn.test/video.mp4",
            "content://media/1",
            "esto no es una url"
        ).forEach { assertNull(it, ProviderRefusal.accountLoginUrl(it)) }
    }
}
