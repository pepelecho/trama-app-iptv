package com.trama.trama.player.iptv.mkv

import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.util.Log
import androidx.media3.extractor.DefaultExtractorInput
import androidx.media3.extractor.ExtractorInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayOutputStream

/**
 * TRAMA: resincronización del lector EBML vendorizado (ver [DefaultEbmlReader]) sobre flujos
 * Matroska dañados: relleno de ceros entre clústeres, salto a una posición no alineada e índice
 * truncado al final del fichero. El lector original de Media3 lanzaba `IllegalStateException`
 * (fatal) en los tres casos.
 */
class DefaultEbmlReaderResyncTest {

    /** `androidx.media3.common.util.Log` en JVM: los stubs de `android.util.Log` devuelven null y
     *  el formateo del mensaje revienta. Silenciarlo; lo que se prueba es la lógica, no el log. */
    @Before
    fun silenceMedia3Log() {
        Log.setLogLevel(Log.LOG_LEVEL_OFF)
    }

    private class RecordingProcessor : EbmlProcessor {
        val events = mutableListOf<String>()

        override fun getElementType(id: Int): Int = when (id) {
            ID_SEGMENT, ID_CLUSTER, ID_CUES -> EbmlProcessor.ELEMENT_TYPE_MASTER
            ID_TIMECODE -> EbmlProcessor.ELEMENT_TYPE_UNSIGNED_INT
            else -> EbmlProcessor.ELEMENT_TYPE_UNKNOWN
        }

        override fun isLevel1Element(id: Int): Boolean = id == ID_CLUSTER || id == ID_CUES

        override fun startMasterElement(id: Int, contentPosition: Long, contentSize: Long) {
            events += "start:${name(id)}@$contentPosition"
        }

        override fun endMasterElement(id: Int) {
            events += "end:${name(id)}"
        }

        override fun integerElement(id: Int, value: Long) {
            events += "int:${name(id)}=$value"
        }

        override fun floatElement(id: Int, value: Double) = Unit
        override fun stringElement(id: Int, value: String) = Unit
        override fun binaryElement(id: Int, contentsSize: Int, input: ExtractorInput) {
            input.skipFully(contentsSize)
        }

        private fun name(id: Int) = when (id) {
            ID_SEGMENT -> "Segment"
            ID_CLUSTER -> "Cluster"
            ID_CUES -> "Cues"
            ID_TIMECODE -> "Timecode"
            else -> "0x%x".format(id)
        }
    }

    // --- constructores de bytes EBML ---------------------------------------------------------

    private fun id4(id: Int) = byteArrayOf((id ushr 24).toByte(), (id ushr 16).toByte(), (id ushr 8).toByte(), id.toByte())
    private fun size1(n: Int) = byteArrayOf((0x80 or n).toByte())
    private fun timecode(v: Int) = byteArrayOf(0xE7.toByte()) + size1(1) + byteArrayOf(v.toByte())
    private fun cluster(tc: Int): ByteArray {
        val body = timecode(tc)
        return id4(ID_CLUSTER) + size1(body.size) + body
    }
    private fun zeros(n: Int) = ByteArray(n)

    /** Lector sobre un array (sin `android.net.Uri`, que en JVM devuelve null). */
    private fun input(bytes: ByteArray, position: Long = 0L): ExtractorInput {
        val reader = object : DataReader {
            private var pos = position.toInt()
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                if (pos >= bytes.size) return C.RESULT_END_OF_INPUT
                val n = minOf(length, bytes.size - pos)
                System.arraycopy(bytes, pos, buffer, offset, n)
                pos += n
                return n
            }
        }
        return DefaultExtractorInput(reader, position, bytes.size.toLong())
    }

    private fun readAll(reader: DefaultEbmlReader, input: ExtractorInput, maxIterations: Int = 1000): Boolean {
        repeat(maxIterations) {
            if (!reader.read(input)) return false
        }
        throw AssertionError("el lector no terminó en $maxIterations iteraciones")
    }

    // --- tests ------------------------------------------------------------------------------

    @Test
    fun `relleno de ceros entre dos clusters -- se resincroniza y sigue`() {
        val bytes = cluster(5) + zeros(300) + cluster(7)
        val processor = RecordingProcessor()
        val reader = DefaultEbmlReader().apply { init(processor) }

        assertFalse(readAll(reader, input(bytes)))

        assertEquals(
            listOf(
                "start:Cluster@5", "int:Timecode=5", "end:Cluster",
                "start:Cluster@${5 + 3 + 300 + 5}", "int:Timecode=7", "end:Cluster",
            ),
            processor.events,
        )
    }

    @Test
    fun `salto a una posicion no alineada + requestResync -- engancha al siguiente cluster`() {
        val bytes = cluster(5) + zeros(300) + cluster(9) + cluster(11)
        val processor = RecordingProcessor()
        val reader = DefaultEbmlReader().apply { init(processor) }
        reader.requestResync()

        // Aterrizamos en mitad de los ceros, como tras un salto estimado sin índice.
        assertFalse(readAll(reader, input(bytes, position = 100L)))

        assertEquals(
            listOf("start:Cluster@313", "int:Timecode=9", "end:Cluster", "start:Cluster@321", "int:Timecode=11", "end:Cluster"),
            processor.events,
        )
    }

    @Test
    fun `indice truncado al final -- se cierra el master a medias y se devuelve fin de entrada`() {
        // Cues que declara 200 bytes de contenido pero solo trae ceros y el fichero acaba.
        val bytes = id4(ID_CUES) + size1(100) + zeros(60)
        val processor = RecordingProcessor()
        val reader = DefaultEbmlReader().apply { init(processor) }

        assertFalse(readAll(reader, input(bytes)))

        assertEquals(listOf("start:Cues@5", "end:Cues"), processor.events)
    }

    @Test
    fun `cluster con tamano corrupto (byte 0) -- se descarta y se sigue con el siguiente`() {
        val bytes = id4(ID_CLUSTER) + byteArrayOf(0x00) + zeros(50) + cluster(3)
        val processor = RecordingProcessor()
        val reader = DefaultEbmlReader().apply { init(processor) }

        assertFalse(readAll(reader, input(bytes)))

        assertTrue(processor.events.toString(), processor.events.contains("int:Timecode=3"))
        assertEquals(1, processor.events.count { it == "end:Cluster" })
    }

    @Test
    fun `mkv sano -- mismo comportamiento que el original (sin resincronizar)`() {
        val bytes = cluster(1) + cluster(2) + cluster(3)
        val processor = RecordingProcessor()
        val reader = DefaultEbmlReader().apply { init(processor) }

        assertFalse(readAll(reader, input(bytes)))

        assertEquals(
            listOf(
                "start:Cluster@5", "int:Timecode=1", "end:Cluster",
                "start:Cluster@13", "int:Timecode=2", "end:Cluster",
                "start:Cluster@21", "int:Timecode=3", "end:Cluster",
            ),
            processor.events,
        )
    }

    @Test
    fun `varint con primer byte 0 devuelve RESULT_INVALID_LENGTH_MASK sin lanzar`() {
        val reader = VarintReader()
        val result = reader.readUnsignedVarint(input(byteArrayOf(0x00, 0x81.toByte())), true, false, 4, false)
        assertEquals(VarintReader.RESULT_INVALID_LENGTH_MASK, result)
        assertEquals(C.LENGTH_UNSET, VarintReader.parseUnsignedVarintLength(0))
    }

    private companion object {
        const val ID_SEGMENT = 0x18538067
        const val ID_CLUSTER = 0x1F43B675
        const val ID_CUES = 0x1C53BB6B
        const val ID_TIMECODE = 0xE7
    }
}
