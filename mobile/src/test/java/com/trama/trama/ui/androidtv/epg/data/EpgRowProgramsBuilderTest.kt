package com.trama.trama.ui.androidtv.epg.data

import com.trama.trama.ui.androidtv.epg.EpgTestSupport.HOUR
import com.trama.trama.ui.androidtv.epg.EpgTestSupport.MINUTE
import com.trama.trama.ui.androidtv.epg.EpgTestSupport.NOW_MS
import com.trama.trama.ui.content.model.TvProgram
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EpgRowProgramsBuilderTest {

    private val block = 6 * HOUR
    private val b0 = Math.floorDiv(NOW_MS, block) * block

    private fun p(start: Long, end: Long, title: String = "p@$start") = TvProgram(title, null, start, end)

    @Test
    fun `une bloques, elimina duplicados de borde y ordena por inicio`() {
        val crossing = p(b0 + block - HOUR, b0 + block + HOUR, "cruza")
        val blocks = mapOf(
            b0 to listOf(p(b0, b0 + HOUR), crossing, p(b0 + HOUR, b0 + 2 * HOUR)),
            b0 + block to listOf(crossing, p(b0 + block + HOUR, b0 + block + 2 * HOUR))
        )
        val items = EpgRowProgramsBuilder.build("c", blocks, block, 0L, MINUTE)
        val programs = items.filterNot { it.isGap }
        assertEquals(1, programs.count { it.title == "cruza" })
        assertTrue(programs.zipWithNext().all { (a, b) -> a.startMs <= b.startMs })
        assertEquals(4, programs.size)
    }

    @Test
    fun `inserta huecos solo dentro de la cobertura cargada y contigua`() {
        val blocks = mapOf(b0 to listOf(p(b0 + HOUR, b0 + 2 * HOUR), p(b0 + 3 * HOUR, b0 + 4 * HOUR)))
        val items = EpgRowProgramsBuilder.build("c", blocks, block, 0L, MINUTE)
        val gaps = items.filter { it.isGap }
        // El hueco final (2h) se trocea hora a hora: 4 huecos en vez de 3, ninguno de más de 1h.
        assertEquals(
            listOf(b0 to b0 + HOUR, b0 + 2 * HOUR to b0 + 3 * HOUR, b0 + 4 * HOUR to b0 + 5 * HOUR, b0 + 5 * HOUR to b0 + 6 * HOUR),
            gaps.map { it.startMs to it.endMs }
        )
        // Bloques no contiguos: ningún hueco cruza lo no cargado.
        val far = mapOf(b0 to listOf(p(b0, b0 + block)), b0 + 3 * block to listOf(p(b0 + 3 * block, b0 + 4 * block)))
        assertTrue(EpgRowProgramsBuilder.build("c", far, block, 0L, MINUTE).none { it.isGap })
        assertEquals(2, EpgRowProgramsBuilder.contiguousRanges(far.keys, block).size)
        assertEquals(1, EpgRowProgramsBuilder.contiguousRanges(setOf(b0, b0 + block), block).size)
    }

    @Test
    fun `los solapados se conservan y el desfase del canal se aplica`() {
        val blocks = mapOf(b0 to listOf(p(b0, b0 + 2 * HOUR, "a"), p(b0 + HOUR, b0 + 90 * MINUTE, "b")))
        val items = EpgRowProgramsBuilder.build("c", blocks, block, 30 * MINUTE, MINUTE).filterNot { it.isGap }
        assertEquals(listOf("a", "b"), items.map { it.title })
        assertEquals(b0 + 30 * MINUTE, items[0].startMs)
        assertEquals(b0 + 90 * MINUTE, items[1].startMs)
        assertTrue(items[1].startMs < items[0].endMs)
    }

    @Test
    fun `los ids son estables si el programa no cambia y distintos si cambia el titulo`() {
        val a = EpgRowProgramsBuilder.build("c", mapOf(b0 to listOf(p(b0, b0 + HOUR, "Noticias"))), block, 0L, MINUTE).first()
        val again = EpgRowProgramsBuilder.build("c", mapOf(b0 to listOf(p(b0, b0 + HOUR, "Noticias"))), block, 0L, MINUTE).first()
        val renamed = EpgRowProgramsBuilder.build("c", mapOf(b0 to listOf(p(b0, b0 + HOUR, "Deportes"))), block, 0L, MINUTE).first()
        val otherChannel = EpgRowProgramsBuilder.build("d", mapOf(b0 to listOf(p(b0, b0 + HOUR, "Noticias"))), block, 0L, MINUTE).first()
        assertEquals(a.id, again.id)
        assertNotEquals(a.id, renamed.id)
        assertNotEquals(a.id, otherChannel.id)
        assertTrue(a.id >= 0)
    }

    @Test
    fun `la descripcion del programa llega a la celda`() {
        val items = EpgRowProgramsBuilder.build("c", mapOf(b0 to listOf(TvProgram("Noticias", "Resumen del día", b0, b0 + HOUR))), block, 0L, MINUTE)
        assertEquals("Resumen del día", items.first { !it.isGap }.description)
        assertEquals(null, items.first { it.isGap }.description)
    }

    @Test
    fun `sin bloques no hay filas y un bloque vacio es todo hueco troceado por horas`() {
        assertTrue(EpgRowProgramsBuilder.build("c", emptyMap(), block, 0L, MINUTE).isEmpty())
        val items = EpgRowProgramsBuilder.build("c", mapOf(b0 to emptyList()), block, 0L, MINUTE)
        // Bloque de 6h vacío → 6 huecos de 1h cada uno, no una única celda de 6h.
        assertEquals(6, items.size)
        assertTrue(items.all { it.isGap })
        assertTrue(items.all { it.endMs - it.startMs == HOUR })
        assertEquals(b0, items.first().startMs)
        assertEquals(b0 + block, items.last().endMs)
    }
}
