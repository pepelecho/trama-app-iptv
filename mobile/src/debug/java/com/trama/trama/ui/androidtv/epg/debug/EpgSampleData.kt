package com.trama.trama.ui.androidtv.epg.debug

import com.trama.trama.ui.androidtv.epg.model.EpgChannelItem
import com.trama.trama.ui.androidtv.epg.model.EpgGuideData
import com.trama.trama.ui.androidtv.epg.model.EpgProgramItem
import com.trama.trama.ui.androidtv.epg.model.EpgTimeRange
import java.util.concurrent.TimeUnit
import kotlin.random.Random

/**
 * PROVISIONAL (solo builds debug y tests): datos ficticios DETERMINISTAS para probar el renderer
 * de la guía canvas sin Room ni EPG real. Misma semilla → mismos canales y programas.
 *
 * Cobertura: [originMs − 24 h, originMs + 48 h). Cada canal sigue un patrón según su índice
 * (mod 7), para cubrir todos los casos que el renderer debe soportar:
 *  0 regulares de 30 min · 1 regulares de 60 min · 2 duraciones mixtas · 3 con huecos (la mitad
 *  como huecos explícitos "Sin información") · 4 solapados · 5 largos (y un maratón de 30 h en el
 *  canal 5) · 6 dispersos (pocos programas, grandes espacios).
 */
class EpgSampleData private constructor(
    private val channels: List<EpgChannelItem>,
    private val programs: List<List<EpgProgramItem>>,
    override val coverage: EpgTimeRange
) : EpgGuideData {

    override val rowCount: Int get() = channels.size
    override val timelineOriginMs: Long get() = coverage.startMs
    override fun channelAt(index: Int): EpgChannelItem = channels[index]
    override fun programsAt(index: Int): List<EpgProgramItem> = programs[index]

    companion object {
        private val MINUTE = TimeUnit.MINUTES.toMillis(1)
        private val HOUR = TimeUnit.HOURS.toMillis(1)
        const val DEFAULT_CHANNELS = 80
        const val COVERAGE_BEHIND_HOURS = 24
        const val COVERAGE_AHEAD_HOURS = 48

        fun generate(originMs: Long, channelCount: Int = DEFAULT_CHANNELS, seed: Int = 42): EpgSampleData {
            val start = originMs - COVERAGE_BEHIND_HOURS * HOUR
            val end = originMs + COVERAGE_AHEAD_HOURS * HOUR
            val random = Random(seed)
            var nextId = 1L
            val channels = ArrayList<EpgChannelItem>(channelCount)
            val programs = ArrayList<List<EpgProgramItem>>(channelCount)
            for (i in 0 until channelCount) {
                val id = "ch$i"
                channels += EpgChannelItem(id = id, name = "Canal ${i + 1} ${patternName(i)}", logoUrl = null, index = i)
                val list = ArrayList<EpgProgramItem>()
                fun add(s: Long, e: Long, title: String, gap: Boolean = false) {
                    list += EpgProgramItem(nextId++, id, EpgTimeRange(s, e), title, isGap = gap)
                }
                when (i % 7) {
                    0 -> fill(start, end, { 30 * MINUTE }) { s, e, n -> add(s, e, "Programa $n (30 min)") }
                    1 -> fill(start, end, { HOUR }) { s, e, n -> add(s, e, "Programa $n (60 min)") }
                    2 -> fill(start, end, { MIXED[random.nextInt(MIXED.size)] * MINUTE }) { s, e, n -> add(s, e, "Mixto $n (${(e - s) / MINUTE} min)") }
                    3 -> {
                        var t = start
                        var n = 0
                        while (t < end) {
                            val duration = (30 + 15 * random.nextInt(4)) * MINUTE
                            add(t, minOf(t + duration, end), "Con huecos $n")
                            t += duration
                            val gap = (10 + 10 * random.nextInt(4)) * MINUTE
                            if (t < end && n % 2 == 0) add(t, minOf(t + gap, end), "", gap = true)
                            t += gap
                            n++
                        }
                    }
                    4 -> {
                        var t = start
                        var n = 0
                        while (t < end) {
                            val duration = (45 + 15 * random.nextInt(3)) * MINUTE
                            add(t, minOf(t + duration, end), "Solapado $n")
                            // El siguiente empieza 10–20 min ANTES de que acabe este.
                            t += duration - (10 + 5 * random.nextInt(3)) * MINUTE
                            n++
                        }
                    }
                    5 -> {
                        if (i == 5) {
                            add(start, start + 30 * HOUR, "Maratón 30 h")
                            fill(start + 30 * HOUR, end, { 2 * HOUR }) { s, e, n -> add(s, e, "Bloque $n (2 h)") }
                        } else {
                            fill(start, end, { (4 + random.nextInt(5)) * HOUR }) { s, e, n -> add(s, e, "Largo $n (${(e - s) / HOUR} h)") }
                        }
                    }
                    else -> {
                        var t = start + random.nextInt(3) * HOUR
                        var n = 0
                        while (t < end) {
                            add(t, minOf(t + HOUR, end), "Disperso $n")
                            t += (5 + random.nextInt(6)) * HOUR
                            n++
                        }
                    }
                }
                programs += list.sortedBy { it.startMs }
            }
            return EpgSampleData(channels, programs, EpgTimeRange(start, end))
        }

        private val MIXED = longArrayOf(15, 30, 45, 60, 90, 120)

        private inline fun fill(start: Long, end: Long, duration: () -> Long, add: (Long, Long, Int) -> Unit) {
            var t = start
            var n = 0
            while (t < end) {
                val d = duration()
                add(t, minOf(t + d, end), n)
                t += d
                n++
            }
        }

        private fun patternName(i: Int) = when (i % 7) {
            0 -> "· 30m"; 1 -> "· 60m"; 2 -> "· mixto"; 3 -> "· huecos"; 4 -> "· solapes"; 5 -> "· largos"; else -> "· disperso"
        }
    }
}
