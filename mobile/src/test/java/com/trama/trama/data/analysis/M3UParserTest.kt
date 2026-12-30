package com.trama.trama.data.analysis

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class M3UParserTest {

    @Test
    fun isM3uHeaderLine_acceptsStandardHeader() {
        assertTrue(M3UParser.isM3uHeaderLine("#EXTM3U"))
        assertTrue(M3UParser.isM3uHeaderLine("#extm3u"))
        assertTrue(M3UParser.isM3uHeaderLine("  #EXTM3U  "))
        assertTrue(M3UParser.isM3uHeaderLine("#EXTM3U url-tvg=\"http://example.com/epg.xml\""))
    }

    @Test
    fun isM3uHeaderLine_acceptsBomPrefixedHeader() {
        assertTrue(M3UParser.isM3uHeaderLine("\uFEFF#EXTM3U"))
    }

    @Test
    fun isM3uHeaderLine_rejectsInvalidContent() {
        assertFalse(M3UParser.isM3uHeaderLine(""))
        assertFalse(M3UParser.isM3uHeaderLine("<html><body>Not M3U</body></html>"))
        assertFalse(M3UParser.isM3uHeaderLine("#EXTINF:-1,Canal 1"))
    }
}
