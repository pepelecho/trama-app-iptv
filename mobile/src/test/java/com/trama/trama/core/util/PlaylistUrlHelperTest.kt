package com.trama.trama.core.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaylistUrlHelperTest {

    @Test
    fun normalizeHttpUrl_addsSchemeForLocalIp() {
        assertEquals(
            "http://192.168.1.50:8080/get.php",
            PlaylistUrlHelper.normalizeHttpUrl("192.168.1.50:8080/get.php")
        )
    }

    @Test
    fun normalizeHttpUrl_preservesExistingScheme() {
        assertEquals(
            "https://example.com/list.m3u",
            PlaylistUrlHelper.normalizeHttpUrl("https://example.com/list.m3u")
        )
    }

    @Test
    fun isValidServerUrl_acceptsLocalNetworkAddresses() {
        assertTrue(PlaylistUrlHelper.isValidServerUrl("192.168.1.1:8080"))
        assertTrue(PlaylistUrlHelper.isValidServerUrl("http://10.0.0.5/player_api.php"))
        assertTrue(PlaylistUrlHelper.isValidServerUrl("localhost:25461"))
    }

    @Test
    fun isValidM3uSource_acceptsLocalPathsAndNetworkUrls() {
        assertTrue(PlaylistUrlHelper.isValidM3uSource("/storage/emulated/0/lista.m3u"))
        assertTrue(PlaylistUrlHelper.isValidM3uSource("file:///storage/emulated/0/lista.m3u"))
        assertTrue(PlaylistUrlHelper.isValidM3uSource("192.168.1.20/lista.m3u"))
    }

    @Test
    fun isValidServerUrl_rejectsEmptyOrMalformedValues() {
        assertFalse(PlaylistUrlHelper.isValidServerUrl(""))
        assertFalse(PlaylistUrlHelper.isValidServerUrl("   "))
        assertFalse(PlaylistUrlHelper.isValidServerUrl("://"))
    }

    @Test
    fun isValidOptionalUrl_allowsBlankEpg() {
        assertTrue(PlaylistUrlHelper.isValidOptionalUrl(""))
        assertTrue(PlaylistUrlHelper.isValidOptionalUrl("192.168.1.10/epg.xml"))
    }
}
