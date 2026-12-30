package com.trama.trama.ui.androidtv.epg.model

/**
 * Guía EPG canvas: lo que el renderer necesita leer, y nada más. Acceso por índice de fila para
 * que pintar no asigne objetos. Los programas de una fila vienen ORDENADOS por inicio.
 *
 * En la Fase 1 lo implementan los datos ficticios deterministas; en la Fase 3 lo implementará la
 * sesión que pagina canales y carga programas por cobertura desde `EpgWindowEngine`.
 */
interface EpgGuideData {
    val rowCount: Int

    /**
     * Instante del píxel absoluto 0 de la geometría. FIJO durante toda la sesión: una actualización
     * de datos (versión EPG, cobertura, páginas nuevas) nunca lo cambia, así `scrollX` sigue
     * significando el mismo instante. Solo una sesión nueva puede tener otro origen.
     */
    val timelineOriginMs: Long

    /** Intervalo de tiempo que cubren los datos (limita el scroll horizontal). */
    val coverage: EpgTimeRange

    fun channelAt(index: Int): EpgChannelItem

    /** Programas de la fila, ordenados por [EpgProgramItem.startMs]. Puede estar vacía. */
    fun programsAt(index: Int): List<EpgProgramItem>

    object Empty : EpgGuideData {
        override val rowCount: Int = 0
        override val timelineOriginMs: Long = 0L
        override val coverage: EpgTimeRange = EpgTimeRange(0L, 0L)
        override fun channelAt(index: Int): EpgChannelItem = throw IndexOutOfBoundsException("sin filas")
        override fun programsAt(index: Int): List<EpgProgramItem> = emptyList()
    }
}
