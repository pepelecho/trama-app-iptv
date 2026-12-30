package com.trama.trama.ui.androidtv.epg.render

import android.text.TextPaint
import android.text.TextUtils
import android.util.LongSparseArray
import android.util.LruCache
import androidx.core.util.size
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Guía EPG canvas, Fase 1: caché de textos ya recortados para no medir el mismo título en cada
 * frame. Separada del modelo de datos: solo conoce ids, anchuras y cadenas.
 *
 * - Títulos: clave (id de programa, anchura disponible en cubos de [WIDTH_BUCKET_PX]); el
 *   recorte se hace con la anchura del cubo (≤ la real), así nunca se pasa.
 * - Etiquetas de hora: clave instante (ya alineado a la unidad), formateadas una sola vez.
 */
class EpgTextCache(
    maxEntries: Int,
    private val zone: ZoneId,
    timePattern: String = "H:mm"
) {
    // LongSparseArray: sin boxing de la clave en cada acierto (un frame consulta ~70 títulos).
    private val titles = LongSparseArray<CharSequence>(maxEntries.coerceAtMost(256))
    private val maxTitles = maxEntries
    // Anchura completa de cada título, medida UNA vez: si cabe, no hay recorte ni entrada por anchura.
    private val fullWidths = LongSparseArray<Float>(256)
    private val timeLabels = LruCache<Long, String>(TIME_LABEL_ENTRIES)
    private val timeFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern(timePattern)
    private val weekdayFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("EEEE")
    private val timeRanges = LongSparseArray<String>(256)
    private val timeRangeWidths = LongSparseArray<Float>(256)
    private val fittedRanges = LongSparseArray<CharSequence>(256)
    private val rangeFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
    private var weekdayDay = Long.MIN_VALUE
    private var weekday = ""
    private val dateLabelWeekdayFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE")
    private val dateLabelDayMonthFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM")
    private var dateLabelDay = Long.MIN_VALUE
    private var dateLabelText = ""

    /** Título recortado a [availableWidthPx] con puntos suspensivos. Sin asignaciones en acierto de caché. */
    fun title(programId: Long, title: String, availableWidthPx: Int, paint: TextPaint): CharSequence {
        if (availableWidthPx <= 0) return ""
        var full = fullWidths.get(programId)
        if (full == null) {
            if (fullWidths.size >= maxTitles) fullWidths.clear()
            full = paint.measureText(title)
            fullWidths.put(programId, full)
        }
        if (full <= availableWidthPx) return title
        val bucket = availableWidthPx - (availableWidthPx % WIDTH_BUCKET_PX)
        if (bucket <= 0) return ""
        val key = (programId shl 20) xor bucket.toLong()
        titles.get(key)?.let { return it }
        if (titles.size >= maxTitles) titles.clear() // vaciado completo: más barato que un LRU y ocurre rara vez
        val ellipsized = TextUtils.ellipsize(title, paint, bucket.toFloat(), TextUtils.TruncateAt.END)
        // Defensa frente a medidores que devuelven 0 (entornos sin fuentes): nunca perder el título.
        val value: CharSequence = if (ellipsized.isEmpty() && title.isNotEmpty()) title else ellipsized
        titles.put(key, value)
        return value
    }

    fun timeLabel(timeMs: Long): String {
        timeLabels.get(timeMs)?.let { return it }
        val value = timeFormatter.format(Instant.ofEpochMilli(timeMs).atZone(zone))
        timeLabels.put(timeMs, value)
        return value
    }

    /**
     * Nombre del día de la semana del instante, en la zona local. Clave = día LOCAL (cambia a
     * medianoche local, no a medianoche UTC); se formatea una vez por día.
     */
    fun weekdayLabel(timeMs: Long): String {
        val local = Instant.ofEpochMilli(timeMs).atZone(zone)
        val day = local.toLocalDate().toEpochDay()
        if (day != weekdayDay || weekday.isEmpty()) {
            weekdayDay = day
            weekday = weekdayFormatter.format(local)
        }
        return weekday
    }

    /**
     * "mié. 10 sept.": día abreviado + día + mes abreviado del instante, en la zona local. Mismo
     * criterio de caché que [weekdayLabel] (clave = día LOCAL, se formatea una vez por día); no
     * reutiliza [weekdayFormatter] porque ese formato ("EEEE") es un contrato ya probado por
     * [EpgTextCacheTest] y lo usa la barra de horas -- esta es una etiqueta nueva e independiente.
     * El punto tras el día se añade a mano si el propio locale no lo trae, para no depender de si
     * la abreviatura de "EEE" del dispositivo ya incluye punto o no.
     */
    fun dateLabel(timeMs: Long): String {
        val local = Instant.ofEpochMilli(timeMs).atZone(zone)
        val day = local.toLocalDate().toEpochDay()
        if (day != dateLabelDay || dateLabelText.isEmpty()) {
            dateLabelDay = day
            val weekdayAbbrev = dateLabelWeekdayFormatter.format(local).let { if (it.endsWith(".")) it else "$it." }
            dateLabelText = "$weekdayAbbrev ${dateLabelDayMonthFormatter.format(local)}"
        }
        return dateLabelText
    }

    private var nowMinute = Long.MIN_VALUE
    private var nowText = ""

    /** "HH:mm" de la hora actual (etiqueta de la línea de "ahora"); se formatea una vez por minuto. */
    fun nowLabel(nowMs: Long): String {
        val minute = Math.floorDiv(nowMs, 60_000L)
        if (minute != nowMinute) {
            nowMinute = minute
            nowText = rangeFormatter.format(Instant.ofEpochMilli(nowMs).atZone(zone))
        }
        return nowText
    }

    /** "HH:mm - HH:mm | Xh Ym" de un programa, formateado una vez por id (segunda línea de la celda). */
    fun timeRange(programId: Long, startMs: Long, endMs: Long): String {
        timeRanges.get(programId)?.let { return it }
        if (timeRanges.size >= maxTitles) timeRanges.clear()
        val range = rangeFormatter.format(Instant.ofEpochMilli(startMs).atZone(zone)) + " - " +
            rangeFormatter.format(Instant.ofEpochMilli(endMs).atZone(zone))
        val totalMinutes = ((endMs - startMs) / 60_000L).coerceAtLeast(0)
        val hours = totalMinutes / 60
        val minutes = totalMinutes % 60
        val duration = when {
            hours > 0 && minutes > 0 -> "${hours}h ${minutes}m"
            hours > 0 -> "${hours}h"
            else -> "${minutes}m"
        }
        val value = "$range | $duration"
        timeRanges.put(programId, value)
        return value
    }

    /**
     * [timeRange] recortado a [availableWidthPx] con puntos suspensivos, con la misma estrategia que
     * [title] (anchura completa medida una vez; recorte por cubos de [WIDTH_BUCKET_PX], nunca más
     * ancho que lo disponible). Sin asignaciones cuando el texto cabe o ya está en caché.
     */
    fun timeRangeFitted(programId: Long, startMs: Long, endMs: Long, availableWidthPx: Int, paint: TextPaint): CharSequence {
        if (availableWidthPx <= 0) return ""
        val text = timeRange(programId, startMs, endMs)
        var full = timeRangeWidths.get(programId)
        if (full == null) {
            if (timeRangeWidths.size >= maxTitles) timeRangeWidths.clear()
            full = paint.measureText(text)
            timeRangeWidths.put(programId, full)
        }
        if (full <= availableWidthPx) return text
        val bucket = availableWidthPx - (availableWidthPx % WIDTH_BUCKET_PX)
        if (bucket <= 0) return ""
        val key = (programId shl 20) xor bucket.toLong()
        fittedRanges.get(key)?.let { return it }
        if (fittedRanges.size >= maxTitles) fittedRanges.clear()
        val ellipsized = TextUtils.ellipsize(text, paint, bucket.toFloat(), TextUtils.TruncateAt.END)
        val value: CharSequence = if (ellipsized.isEmpty() && text.isNotEmpty()) text else ellipsized
        fittedRanges.put(key, value)
        return value
    }

    fun clear() {
        timeRangeWidths.clear()
        fittedRanges.clear()
        titles.clear()
        timeRanges.clear()
        fullWidths.clear()
        timeLabels.evictAll()
    }

    val titleEntries: Int get() = titles.size

    companion object {
        const val WIDTH_BUCKET_PX = 8
        private const val TIME_LABEL_ENTRIES = 512
    }
}
