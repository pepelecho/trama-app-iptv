package com.trama.trama.ui.content.model

import java.io.Serializable

data class ProgramActionContext(
    val channel: TvChannel,
    val program: TvProgram
)

/** Aspecto de la pastilla de la fila: fecha (por defecto) o estado de una grabación. */
enum class RowPillStyle { DATE, RECORDING, PENDING, COMPLETED, NEUTRAL, FAILED }

data class ExpandableScheduleItem(
    /** Texto de la pastilla: la fecha ("Hoy") o, en grabaciones, el estado ("Grabando"). */
    val fecha: String,
    val titulo: String,
    val hora: String,
    val descripcion: String,
    val urlLogo: String,
    val sourceKey: String? = null,
    val removeIconRes: Int = 0,
    val supportsPlayback: Boolean = false,
    val showStopRecording: Boolean = false,
    val actionContext: ProgramActionContext? = null,
    /** Estado en una línea aparte, en color de acento ("En emisión", "Pospuesto · ..."); vacío = sin línea. */
    val estado: String = "",
    /** Instante de inicio (ms) para ordenar y agrupar por día; 0 = sin dato. */
    val startEpochMs: Long = 0L,
    val fechaStyle: RowPillStyle = RowPillStyle.DATE,
    var isExpanded: Boolean = false
)

typealias ProgramItem = ExpandableScheduleItem
typealias RecordingItem = ExpandableScheduleItem

data class SportsEvent(
    val name: String,
    val date: String,
    val sportType: String,
    val league: String,
    val hours: String,
    val isLive: Boolean,
    val isFavorite: Boolean,
    val channelsname: String,
    val imageUrl: String,
    val logoUrl1: String?,
    val logoUrl2: String?,
    val logoUrl3: String?,
    val logoUrl4: String?,
    val startTimeMs: Long? = null,
    val eventId: Int? = null,
    val idTopic: String? = null,
    val canSetReminder: Boolean = false
)

data class SportsCardItem(
    val text: String,
    val type: String,
    val iconResId: Int,
    val imageUrl: String? = null,
    /** Nombre en español, para filtrar; [text] es el que se muestra. */
    val value: String = text
)

data class MovieGridItem(
    val title: String,
    val description: String,
    val imageUrl: String,
    val sourceKey: String? = null,
    val sourceItem: com.trama.trama.data.model.catalog.CatalogItem? = null,
    val number: Int = 0,
    val progress: Float = 0f
)

data class TvProgram(
    val name: String,
    val description: String?,
    val startTime: Long,
    val endTime: Long,
    val category: String? = null
) : Serializable

data class TvChannel(
    val id: String,
    val name: String,
    val logoUrl: String,
    val programs: List<TvProgram>,
    val streamUrl: String? = null,
    val streamUrlAlternatives: List<String> = emptyList(),
    val playlistId: Long? = null,
    val userAgent: String? = null,
    val epgLoaded: Boolean = false,
    val hasCatchup: Boolean = false,
    val streamId: String? = null,
    val catchupArchiveDays: Int = 0,
    val catchupArchiveStartMs: Long = 0L,
    /**
     * Clave de [com.trama.trama.data.local.ChannelOptionsStore] calculada una sola vez al
     * construir el canal (`ChannelOptionsKey.build`, a partir de datos crudos del catálogo).
     * Los consumidores (diálogo de opciones, refresco de nombre) deben leer este campo en vez de
     * recalcularlo desde [name]/[streamUrl]: si ya llevan el nombre override aplicado, recalcular
     * desde ahí puede producir una clave distinta a la original y "perder" el ajuste guardado.
     */
    val optionsKey: String = ""
) {
    val currentProgram: TvProgram?
        get() = TvProgramSchedule.programAt(programs, System.currentTimeMillis())
}
