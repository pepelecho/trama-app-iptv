package com.trama.trama.data.epg

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.File
import java.util.zip.GZIPOutputStream

class EpgLoaderTest {

    private val loader = EpgLoader()

    @Test
    fun load_acceptsPlainXmlFromPhpExtension() = runBlocking {
        val file = tempFile("xmltv.php", minimalXmlTv())

        val document = loader.load(file.absolutePath)

        assertEquals(1, document.channels.size)
        assertEquals("ch1", document.channels[0].id)
    }

    @Test
    fun load_acceptsPlainXmlFromTxtExtension() = runBlocking {
        val file = tempFile("guide.txt", minimalXmlTv())

        val document = loader.load(file.absolutePath)

        assertEquals(1, document.channels.size)
    }

    @Test
    fun load_acceptsGzipFromPhpExtensionWithoutGzSuffix() = runBlocking {
        val file = tempBinaryFile("xmltv.php", gzipBytes(minimalXmlTv()))

        val document = loader.load(file.absolutePath)

        assertEquals(1, document.channels.size)
        assertEquals("ch1", document.channels[0].id)
    }

    @Test
    fun load_acceptsGzipFromGzExtension() = runBlocking {
        val file = tempBinaryFile("guide.gz", gzipBytes(minimalXmlTv()))

        val document = loader.load(file.absolutePath)

        assertEquals(1, document.channels.size)
    }

    @Test
    fun load_doesNotTreatMisnamedGzExtensionAsGzipWhenContentIsPlainXml() = runBlocking {
        val file = tempFile("guide.gz", minimalXmlTv())

        val document = loader.load(file.absolutePath)

        assertEquals(1, document.channels.size)
    }

    @Test
    fun load_rejectsNonXmlContentWithStandardMessage() = runBlocking {
        val file = tempFile("guide.txt", "<<not valid xml")

        val error = assertThrows(EpgLoadException::class.java) {
            runBlocking { loader.load(file.absolutePath) }
        }

        assertEquals(EpgLoadException.INVALID_XML_MESSAGE, error.message)
    }

    @Test
    fun load_acceptsClassicXmlExtension() = runBlocking {
        val file = tempFile("epg.xml", minimalXmlTv())

        val document = loader.load(file.absolutePath)

        assertEquals(1, document.channels.size)
    }

    @Test
    fun downloadAndParse_persistsPayloadAndReloadsFromCache() = runBlocking {
        val source = tempFile("epg.xml", minimalXmlTv())
        val cacheFile = File.createTempFile("epg-cache-", ".payload")
        cacheFile.deleteOnExit()

        val downloaded = loader.downloadAndParse(source.absolutePath, userAgent = null, cacheFile)
        val cached = loader.loadCachedPayload(cacheFile)

        assertEquals(1, downloaded.channels.size)
        assertEquals(downloaded, cached)
    }

    private fun minimalXmlTv(): String = """
        <?xml version="1.0" encoding="UTF-8"?>
        <tv>
            <channel id="ch1">
                <display-name>Canal 1</display-name>
            </channel>
        </tv>
    """.trimIndent()

    private fun gzipBytes(content: String): ByteArray {
        val output = java.io.ByteArrayOutputStream()
        GZIPOutputStream(output).use { it.write(content.toByteArray(Charsets.UTF_8)) }
        return output.toByteArray()
    }

    private fun tempFile(name: String, content: String): File {
        val file = File.createTempFile("epg-test-", "-$name")
        file.deleteOnExit()
        file.writeText(content, Charsets.UTF_8)
        return file
    }

    private fun tempBinaryFile(name: String, content: ByteArray): File {
        val file = File.createTempFile("epg-test-", "-$name")
        file.deleteOnExit()
        file.writeBytes(content)
        return file
    }
}
