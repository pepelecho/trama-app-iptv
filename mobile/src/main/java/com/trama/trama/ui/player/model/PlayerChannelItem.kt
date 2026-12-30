package com.trama.trama.ui.player.model

import com.trama.trama.core.util.ChannelKeyResolver
import com.trama.trama.ui.content.model.TvChannel
import com.trama.trama.ui.content.model.TvProgram
import com.trama.trama.ui.home.model.HomeSliderItem
import com.trama.trama.ui.player.PlayerChannelProgramSchedule
import java.io.Serializable

data class PlayerChannelItem(
    val channelId: String = "",
    val title: String,
    val programTitle: String = "",
    val programDescription: String = "",
    val programTime: String = "",
    val nextProgramTitle: String = "",
    val nextProgramTime: String = "",
    val currentProgramStartEpochMs: Long = 0L,
    val currentProgramEndEpochMs: Long = 0L,
    val streamUrl: String,
    val streamUrlAlternatives: List<String> = emptyList(),
    val userAgent: String? = null,
    val logoUrl: String = "",
    val isFavorite: Boolean = false,
    val hasCatchup: Boolean = false,
    val playlistId: Long? = null,
    val streamId: String? = null,
    val catchupArchiveDays: Int = 0,
    val catchupArchiveStartMs: Long = 0L,
    val epgPrograms: List<TvProgram> = emptyList(),
    /** Clave de ChannelOptionsStore calculada una vez en el origen — ver TvChannel.optionsKey. */
    val optionsKey: String = ""
) : Serializable {

    companion object {
        fun fromHomeSlider(item: HomeSliderItem): PlayerChannelItem? {
            val url = item.streamUrl?.trim().orEmpty()
            if (item.isPlaceholder || url.isBlank()) return null
            // A diferencia de fromTvChannel(), esto dejaba playlistId/streamId sin rellenar (el
            // slider solo trae channelId, que ya codifica playlistId como prefijo compuesto
            // "playlistId:itemKey" — se recupera de ahí en vez de dejarlo en null).
            val playlistId = item.channelId
                ?.let { ChannelKeyResolver.parseCompositeChannelId(it) }
                ?.first
            return PlayerChannelItem(
                channelId = item.channelId.orEmpty(),
                // item.title es el texto de la propia ficha del slider: el nombre del programa en
                // curso si hay EPG (p. ej. "El cazador"), no el del canal — usarlo aquí hacía que
                // el reproductor mostrara el programa donde debía ir el nombre del canal
                // ("LA 1"). channelName conserva siempre el nombre real del canal.
                title = item.channelName,
                programTitle = item.title,
                programTime = item.time,
                streamUrl = url,
                streamUrlAlternatives = item.streamUrlAlternatives,
                userAgent = item.userAgent,
                logoUrl = item.imageUrl,
                playlistId = playlistId,
                optionsKey = item.optionsKey
            )
        }

        fun fromTvChannel(channel: TvChannel): PlayerChannelItem? {
            val url = channel.streamUrl?.trim().orEmpty()
            if (url.isBlank()) return null
            val base = PlayerChannelItem(
                channelId = channel.id,
                title = channel.name,
                streamUrl = url,
                streamUrlAlternatives = channel.streamUrlAlternatives,
                userAgent = channel.userAgent,
                logoUrl = channel.logoUrl,
                hasCatchup = channel.hasCatchup,
                playlistId = channel.playlistId,
                streamId = channel.streamId,
                optionsKey = channel.optionsKey
            )
            return if (channel.programs.isNotEmpty()) {
                PlayerChannelProgramSchedule.apply(base, channel.programs)
            } else {
                base
            }
        }
    }
}
