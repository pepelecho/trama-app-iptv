package com.trama.trama.data.model.playlists

data class AnalyzedItem(
    val name: String,
    val type: ContentType,
    val url: String? = null,
    val tvgName: String? = null,
    val tvgId: String? = null,
    val groupTitle: String? = null,
    val logo: String? = null,
    val cuid: String? = null,
    val catchupType: String? = null,
    val catchupDays: String? = null,
    val streamId: String? = null,
    val categoryId: String? = null,
    val seriesName: String? = null,
    /** Nombre exacto de la serie (sin el recorte/limpieza que sí lleva [seriesName]) — ver
     *  [com.trama.trama.data.analysis.SeriesEpisodeInfo.exactSeriesName]. Solo se usa para
     *  identidad persistente, nunca para agrupar episodios. */
    val seriesExactName: String? = null,
    val season: Int? = null,
    val episode: Int? = null,
    val listOrder: Int = 0,
    val extraAttributes: Map<String, String> = emptyMap()
)
