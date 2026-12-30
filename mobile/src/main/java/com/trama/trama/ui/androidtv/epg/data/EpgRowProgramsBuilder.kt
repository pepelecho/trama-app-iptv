package com.trama.trama.ui.androidtv.epg.data

import com.trama.trama.ui.androidtv.epg.model.EpgProgramItem
import com.trama.trama.ui.androidtv.epg.model.EpgTimeRange
import com.trama.trama.ui.content.model.TvProgram

/**
 * Guía EPG canvas, Fase 3: construye la lista de una fila a partir de los BLOQUES cargados
 * (Kotlin puro, determinista):
 *  1. une los programas de todos los bloques y elimina duplicados (un programa que cruza el borde
 *     de dos bloques llega en ambos);
 *  2. aplica el desfase del canal;
 *  3. ordena por inicio (los solapados se conservan tal cual, no se recortan);
 *  4. inserta celdas de hueco "Sin información" SOLO dentro de tramos de cobertura contiguos ya
 *     cargados (fuera de lo cargado no se sabe nada, así que no se pinta nada).
 *
 * Ids de programa: derivados de (canal, inicio, título) → estables entre actualizaciones si el
 * programa no cambió, y distintos si cambió el título (la caché de texto no puede quedarse con un
 * título viejo).
 */
object EpgRowProgramsBuilder {

    fun build(
        channelId: String,
        blocks: Map<Long, List<TvProgram>>,
        blockMs: Long,
        offsetMs: Long,
        gapMinMs: Long
    ): List<EpgProgramItem> {
        if (blocks.isEmpty()) return emptyList()
        val channelHash = channelId.hashCode().toLong() and 0xFFFF_FFFFL

        // 1) unión + dedupe por inicio (con desfase aplicado).
        val byStart = HashMap<Long, TvProgram>()
        for (list in blocks.values) {
            for (program in list) {
                val start = program.startTime + offsetMs
                val end = program.endTime + offsetMs
                if (end <= start) continue
                val previous = byStart[start]
                // Ante dos con el mismo inicio, gana el más largo (misma regla que el dedupe de ingesta).
                if (previous == null || (previous.endTime + offsetMs) < end) byStart[start] = program
            }
        }
        val sorted = byStart.entries.sortedBy { it.key }
        val items = ArrayList<EpgProgramItem>(sorted.size + 8)
        for ((start, program) in sorted) {
            items += EpgProgramItem(
                id = programId(channelHash, start, program.name),
                channelId = channelId,
                range = EpgTimeRange(start, program.endTime + offsetMs),
                title = program.name,
                description = program.description
            )
        }

        // 2) huecos dentro de tramos contiguos cargados.
        val covered = contiguousRanges(blocks.keys, blockMs)
        if (covered.isEmpty() || gapMinMs <= 0) return items
        val withGaps = ArrayList<EpgProgramItem>(items.size + 8)
        var previousEnd = Long.MIN_VALUE
        for (item in items) {
            if (previousEnd != Long.MIN_VALUE && item.startMs - previousEnd >= gapMinMs) {
                addGapIfCovered(withGaps, channelId, channelHash, previousEnd, item.startMs, covered)
            }
            withGaps += item
            previousEnd = maxOf(previousEnd, item.endMs)
        }
        // Huecos en los extremos de cada tramo cargado (antes del primer programa / tras el último).
        for (range in covered) {
            val firstInRange = items.firstOrNull { it.endMs > range.startMs && it.startMs < range.endMs }
            if (firstInRange == null) {
                addGap(withGaps, channelId, channelHash, range.startMs, range.endMs)
                continue
            }
            if (firstInRange.startMs - range.startMs >= gapMinMs) addGap(withGaps, channelId, channelHash, range.startMs, firstInRange.startMs)
            val lastEnd = items.filter { it.startMs < range.endMs }.maxOfOrNull { it.endMs } ?: range.startMs
            if (range.endMs - lastEnd >= gapMinMs) addGap(withGaps, channelId, channelHash, lastEnd, range.endMs)
        }
        withGaps.sortBy { it.startMs }
        return withGaps
    }

    /** Tramos contiguos de bloques cargados (bloques adyacentes se funden). */
    fun contiguousRanges(blockStarts: Collection<Long>, blockMs: Long): List<EpgTimeRange> {
        if (blockStarts.isEmpty()) return emptyList()
        val sorted = blockStarts.sorted()
        val result = ArrayList<EpgTimeRange>()
        var start = sorted.first()
        var end = start + blockMs
        for (i in 1 until sorted.size) {
            val b = sorted[i]
            if (b == end) {
                end = b + blockMs
            } else {
                result += EpgTimeRange(start, end)
                start = b
                end = b + blockMs
            }
        }
        result += EpgTimeRange(start, end)
        return result
    }

    private fun addGapIfCovered(out: MutableList<EpgProgramItem>, channelId: String, channelHash: Long, from: Long, to: Long, covered: List<EpgTimeRange>) {
        for (range in covered) {
            val s = maxOf(from, range.startMs)
            val e = minOf(to, range.endMs)
            if (e > s) addGap(out, channelId, channelHash, s, e)
        }
    }

    /**
     * Un hueco largo (canal sin programas, o sin más programación tras el último) se trocea en
     * bloques alineados a cada hora en punto (mismo criterio que las marcas de la barra de horas),
     * en vez de una única celda gigante: así ←/→ avanza hora a hora en vez de saltar todo el hueco
     * de una vez, y la fila se lee igual que el resto de la guía.
     */
    private fun addGap(out: MutableList<EpgProgramItem>, channelId: String, channelHash: Long, from: Long, to: Long) {
        if (to <= from) return
        var t = from
        while (t < to) {
            val boundary = nextHourBoundary(t).coerceAtMost(to)
            out += EpgProgramItem(id = programId(channelHash, t, GAP_TITLE), channelId = channelId, range = EpgTimeRange(t, boundary), title = "", isGap = true)
            t = boundary
        }
    }

    private fun nextHourBoundary(t: Long): Long = (Math.floorDiv(t, HOUR_MS) + 1) * HOUR_MS

    private const val HOUR_MS = 3_600_000L
    private const val GAP_TITLE = " gap"

    /** Id positivo y estable: mezcla de canal, inicio (segundos) y título. */
    fun programId(channelHash: Long, startMs: Long, title: String): Long {
        var h = channelHash * 0x9E3779B97F4A7C15uL.toLong()
        h = h xor (startMs / 1000L)
        h *= 0xC2B2AE3D27D4EB4FuL.toLong()
        h = h xor (title.hashCode().toLong() and 0xFFFF_FFFFL)
        h *= 0x165667B19E3779F9uL.toLong()
        return (h xor (h ushr 29)) and Long.MAX_VALUE
    }
}
