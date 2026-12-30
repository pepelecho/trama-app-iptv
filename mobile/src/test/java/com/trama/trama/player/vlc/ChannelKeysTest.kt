package com.trama.trama.player.vlc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChannelKeysTest {

    @Test
    fun channelKey_ignoresQueryParams() {
        val a = ChannelKeys.fromUrl("http://cdn.example.com/live/news.ts?token=abc")
        val b = ChannelKeys.fromUrl("http://cdn.example.com/live/news.ts?token=xyz")
        assertEquals(a, b)
    }

    @Test
    fun channelKey_normalizesHostAndPath() {
        val key = ChannelKeys.fromUrl("http://CDN.EXAMPLE.COM/live/news.ts/")
        assertTrue(key.contains("cdn.example.com"))
        assertTrue(key.endsWith("/live/news"))
    }
}
