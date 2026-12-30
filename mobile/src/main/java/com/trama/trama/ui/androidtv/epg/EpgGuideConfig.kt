package com.trama.trama.ui.androidtv.epg

import com.trama.trama.ui.androidtv.epg.geometry.EpgTimeScale
import java.util.concurrent.TimeUnit

/**
 * Guía EPG de Android TV (renderer canvas): TODOS los ajustes de la guía viven aquí, con nombre y
 * valor inicial. Ningún otro archivo de `ui/androidtv/epg` declara constantes de geometría ni de
 * dibujo.
 *
 * Unidades: píxeles ya resueltos (el fragment/harness convierte los dp/sp de `epg_dimens.xml` a
 * px con la densidad real de la pantalla; el núcleo no conoce `Resources`). Tiempos en ms epoch.
 *
 * [pixelsPerHour] es la escala temporal: 300 dp/hora es el valor inicial (mismo que la guía
 * actual), pero es un parámetro, no una constante de la arquitectura.
 */
data class EpgGuideConfig(
    /**
     * Píxeles por hora de eje temporal. Los valores por defecto de esta clase son los de tests y
     * harness (px); los PRODUCTIVOS salen de `epg_dimens.xml` vía EpgGuideConfigFactory.
     */
    val pixelsPerHour: Int = 300,
    /** Alto de una fila de canal (incluye el espacio entre filas). Valor de resources/tests; en
     *  producción [EpgGuideViewModel] lo recalcula en cuanto conoce el alto real de la rejilla
     *  (ver [visibleRowCountTarget]) -- este es solo el que se usa hasta entonces. Inicial: 36 dp. */
    val rowHeightPx: Int = 36,
    /** Nº de filas que deben verse enteras en la rejilla sin cortar ninguna: [EpgGuideViewModel]
     *  reparte el alto real disponible entre estas filas (el sobrante engorda cada fila, nunca dejar
     *  media fila cortada arriba/abajo). */
    val visibleRowCountTarget: Int = 5,
    /** Ancho de la columna fija de canal (logo + nombre). Inicial: 160 dp. */
    val channelColumnWidthPx: Int = 160,
    /** Separación entre etiquetas de la barra de horas. */
    val timelineLabelUnitMs: Long = TimeUnit.MINUTES.toMillis(30),

    // ---- Fase 1: dibujo ----
    /** Alto de la barra de horas (encima de las filas). Inicial: 36 dp. */
    val timeBarHeightPx: Int = 36,
    /** Margen vertical de la celda dentro de su fila (fila 36 → celda 32). Inicial: 2 dp. */
    val programVerticalInsetPx: Int = 2,
    /** Separación horizontal entre celdas consecutivas. Inicial: 2 dp. */
    val programHorizontalGapPx: Int = 2,
    /** Relleno del texto dentro de la celda. Inicial: 6 dp. */
    val programTextPaddingPx: Int = 6,
    /** Radio de las esquinas de las celdas. Inicial: 2 dp. */
    val programCornerRadiusPx: Float = 2f,
    /** Tamaños de texto (px). Iniciales: 14 sp / 12 sp / 14 sp. */
    val programTextSizePx: Float = 14f,
    val timeTextSizePx: Float = 12f,
    val channelTextSizePx: Float = 14f,
    /** Anchura mínima de celda para intentar pintar texto. */
    val minTextCellWidthPx: Int = 24,
    /** Grosor de la línea de "ahora". Inicial: 2 dp. */
    val nowIndicatorWidthPx: Int = 2,
    /** Cada cuánto se refresca la línea de "ahora" y el estado pasado/actual. */
    val nowTickMs: Long = TimeUnit.SECONDS.toMillis(30),
    /** Entradas máximas de la caché de textos recortados. */
    val textCacheSize: Int = 2_000,

    // ---- Fase 2: navegación ----
    /**
     * Paso de reserva de ←/→ cuando la fila no tiene programa siguiente/anterior cargado (huecos
     * sin datos, borde de lo ya pedido): en el resto de casos, ←/→ salta al programa contiguo, no
     * a un paso fijo (ver [EpgNavigator][com.trama.trama.ui.androidtv.epg.navigation.EpgNavigator]).
     */
    val horizontalStepMs: Long = TimeUnit.MINUTES.toMillis(30),
    /** Margen con el que el instante seleccionado debe quedar visible antes de desplazar el viewport. */
    val selectionEdgeMarginMs: Long = TimeUnit.MINUTES.toMillis(15),
    /** Grosor del borde de la selección. Inicial: 2 dp. */
    val selectionBorderWidthPx: Float = 2f,
    /**
     * Modo directo: cuánto puede alejarse el "ahora" de su sitio tras el margen izquierdo antes de
     * recolocar el scroll horizontal (de una vez, no poco a poco).
     */
    val liveFollowRealignAfterMs: Long = TimeUnit.MINUTES.toMillis(30),
    /** Fuera de la guía más de esto tras explorar (←/→) → al volver, directo en el mismo canal. */
    val explorationKeepPositionMs: Long = TimeUnit.MINUTES.toMillis(5),

    // ---- Fase 4: aspecto de la referencia ----
    /** Lado de la celda de canal (logo) dentro de la columna; el resto de la columna es margen. */
    val channelCellSizePx: Int = 32,
    /** Relleno del logo dentro de su celda. */
    val channelLogoPaddingPx: Int = 4,
    /** Divisiones verticales de la barra de horas (la referencia no las tiene). */
    val drawTimelineDividers: Boolean = false,
    /** Etiquetas de hora alineadas al tick por la izquierda (referencia) o centradas en el tramo. */
    val timeLabelsLeftAligned: Boolean = true,
    /** Nombre del día en la esquina superior izquierda. */
    val drawWeekdayLabel: Boolean = false,

    // ---- Aspecto de la referencia de diseño ----
    /** Segunda línea de la celda con el horario "HH:mm - HH:mm". */
    val programTimeRangeTextSizePx: Float = 12f,
    val drawProgramTimeRange: Boolean = true,
    /** Trazo de 1 dp alrededor de cada celda. 0 = sin trazo. */
    val programStrokeWidthPx: Float = 1f,
    /** Marca vertical bajo cada etiqueta de hora (alto en px; 0 = sin marca). */
    val timeTickHeightPx: Int = 15,
    val timeTickWidthPx: Int = 2,
    /** Etiqueta roja con la hora actual sobre la línea de "ahora" (alto en px; 0 = sin etiqueta). */
    val nowBadgeHeightPx: Int = 24,
    val nowBadgeWidthPx: Int = 50,
    val nowBadgeRadiusPx: Float = 4f,
    /** Baldosa del logo dentro de la columna de canal (ancho/alto/radio en px) y su margen. */
    val channelTileWidthPx: Int = 100,
    val channelTileHeightPx: Int = 40,
    val channelTileRadiusPx: Float = 4f,
    val channelTileMarginStartPx: Int = 16,
    /** Insignia de catch-up (esquina inferior derecha de la baldosa del canal). Igual que móvil: 14 dp. */
    val catchupBadgeSizePx: Int = 14,

    // ---- Fase 3: datos reales (sesión) ----
    /** Canales por página keyset y umbral (filas antes del final) para pedir la siguiente. */
    val channelPageSize: Int = 30,
    val channelPageThreshold: Int = 10,
    /** Bloque de tiempo de carga de programas (alineado a múltiplos en epoch). NO depende del viewport. */
    val programBlockMs: Long = TimeUnit.HOURS.toMillis(6),
    /** Cobertura pedida alrededor del instante seleccionado. */
    val programBehindMs: Long = TimeUnit.HOURS.toMillis(6),
    val programAheadMs: Long = TimeUnit.HOURS.toMillis(12),
    /** Filas alrededor de la seleccionada para las que se piden programas. */
    val programRowsAround: Int = 10,
    /** Agrupación de peticiones tras navegar (ms). */
    val loadCoalesceMs: Long = 40,
    /** Filas con programas en caché como máximo (se desalojan las más lejanas a la selección). */
    val programCacheMaxRows: Int = 300,
    /** Hueco mínimo entre programas para insertar una celda "Sin información". */
    val gapMinMs: Long = TimeUnit.MINUTES.toMillis(1),
    /** Cobertura por defecto cuando aún no hay datos EPG: [instante − atrás, instante + adelante). */
    val fallbackCoverageBehindMs: Long = TimeUnit.HOURS.toMillis(24),
    val fallbackCoverageAheadMs: Long = TimeUnit.HOURS.toMillis(48)
) {
    init {
        require(pixelsPerHour > 0) { "pixelsPerHour debe ser > 0" }
        require(rowHeightPx > 0) { "rowHeightPx debe ser > 0" }
        require(visibleRowCountTarget > 0) { "visibleRowCountTarget debe ser > 0" }
        require(channelColumnWidthPx >= 0) { "channelColumnWidthPx debe ser >= 0" }
        require(timelineLabelUnitMs > 0) { "timelineLabelUnitMs debe ser > 0" }
        require(timeBarHeightPx >= 0) { "timeBarHeightPx debe ser >= 0" }
        require(programVerticalInsetPx * 2 < rowHeightPx) { "programVerticalInsetPx deja la celda sin alto" }
        require(nowTickMs > 0) { "nowTickMs debe ser > 0" }
        require(textCacheSize > 0) { "textCacheSize debe ser > 0" }
        require(horizontalStepMs > 0) { "horizontalStepMs debe ser > 0" }
        require(selectionEdgeMarginMs >= 0) { "selectionEdgeMarginMs debe ser >= 0" }
        require(liveFollowRealignAfterMs >= 0 && explorationKeepPositionMs >= 0) { "seguimiento del directo inválido" }
        require(channelPageSize > 0 && channelPageThreshold >= 0) { "paginación de canales inválida" }
        require(channelCellSizePx > 0 && channelLogoPaddingPx >= 0) { "celda de canal inválida" }
        require(programBlockMs > 0 && programBehindMs >= 0 && programAheadMs > 0) { "bloques de programas inválidos" }
        require(programRowsAround >= 0 && programCacheMaxRows > 0) { "caché de programas inválida" }
    }

    val timeScale: EpgTimeScale get() = EpgTimeScale(pixelsPerHour)

    /** Alto de la celda de programa dentro de la fila. */
    val programCellHeightPx: Int get() = rowHeightPx - 2 * programVerticalInsetPx
}
