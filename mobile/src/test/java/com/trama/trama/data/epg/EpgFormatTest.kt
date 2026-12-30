package com.trama.trama.data.epg

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EpgFormatTest {

    @Test
    fun hintFromUrl_xml() {
        assertEquals(EpgFormat.XML, EpgFormat.hintFromUrl("https://example.com/epg.xml"))
    }

    @Test
    fun hintFromUrl_xmlGz() {
        assertEquals(EpgFormat.GZIP_XML, EpgFormat.hintFromUrl("https://example.com/epg.xml.gz"))
    }

    @Test
    fun hintFromUrl_gzWithoutXmlSuffix() {
        assertEquals(EpgFormat.GZIP_XML, EpgFormat.hintFromUrl("https://example.com/guide.gz"))
    }

    @Test
    fun hintFromUrl_unknownReturnsNull() {
        assertEquals(null, EpgFormat.hintFromUrl("https://example.com/xmltv.php"))
    }

    @Test
    fun detect_usesMagicBytesForGzipRegardlessOfUrl() {
        val gzipHeader = byteArrayOf(0x1f.toByte(), 0x8b.toByte())
        assertEquals(
            EpgFormat.GZIP_XML,
            EpgFormat.detect(null, gzipHeader, 2)
        )
    }

    @Test
    fun detect_plainXmlFromPhpEndpoint() {
        val xmlHeader = "<?xml".toByteArray()
        assertEquals(
            EpgFormat.XML,
            EpgFormat.detect("text/html; charset=utf-8", xmlHeader, xmlHeader.size)
        )
    }

    @Test
    fun detect_plainXmlFromTxtFile() {
        val xmlHeader = "  <tv>".toByteArray()
        assertEquals(
            EpgFormat.XML,
            EpgFormat.detect(null, xmlHeader, xmlHeader.size)
        )
    }

    @Test
    fun detect_doesNotAssumeGzipFromUrlExtensionAlone() {
        val xmlHeader = "<?xml version=\"1.0\"?>".toByteArray()
        assertEquals(
            EpgFormat.XML,
            EpgFormat.detect(null, xmlHeader, xmlHeader.size)
        )
    }

    @Test
    fun detect_prefersPlainXmlWhenContentIsAlreadyDecompressed() {
        val xmlHeader = byteArrayOf('<'.code.toByte(), 't'.code.toByte(), 'v'.code.toByte())
        assertEquals(
            EpgFormat.XML,
            EpgFormat.detect("application/gzip", xmlHeader, xmlHeader.size)
        )
    }

    @Test
    fun isGzipMagic() {
        assertTrue(EpgFormat.isGzipMagic(byteArrayOf(0x1f.toByte(), 0x8b.toByte()), 2))
        assertFalse(EpgFormat.isGzipMagic(byteArrayOf('<'.code.toByte(), '?'.code.toByte()), 2))
    }
}
