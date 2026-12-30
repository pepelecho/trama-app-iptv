package com.trama.trama.ui.androidtv.epg

import com.trama.trama.core.util.CatchupArchiveWindow
import com.trama.trama.core.util.CatchupSupport
import com.trama.trama.core.util.ChannelLogoResolver
import com.trama.trama.core.util.ChannelOptionsKey
import com.trama.trama.core.util.LiveStreamUrlResolver
import com.trama.trama.data.local.enums.LogoPriority
import com.trama.trama.data.repository.PlaylistRepository
import com.trama.trama.ui.androidtv.epg.data.EpgSourceChannel
import com.trama.trama.ui.content.model.TvChannel
import com.trama.trama.ui.content.model.TvProgram
import com.trama.trama.ui.player.model.PlayerChannelItem

/**
 * Guía EPG canvas, Fase 4: frontera con la reproducción EXISTENTE. Construye el `TvChannel` /
 * `PlayerChannelItem` que el reproductor ya entiende, con las mismas reglas que la guía anterior
 * (`TvViewModel.buildChannel`): URLs alternativas, catch-up del canal, clave de opciones, logo.
 * La guía no inventa reproducción: entrega la identidad del canal y el flujo sigue como hoy.
 */
class EpgPlaybackBridge(private val playlists: PlaylistRepository) {

    /**
     * `TvChannel` completo (URLs alternativas, catch-up, logo) a partir de un canal de la guía.
     * Entrada común para reproducir en directo ([playerChannel]) y para todo lo que ya sabe hacer
     * el resto de la app con un `TvChannel` real: recordatorios, grabación, "mi lista" y
     * reproducción de catch-up (`CatchupPlaybackLauncher.launch`, que ya espera exactamente esto).
     */
    suspend fun tvChannel(source: EpgSourceChannel, currentProgram: TvProgram? = null): TvChannel {
        val playlist = playlists.getPlaylistById(source.playlistId)
        val item = source.item
        val streamUrls = LiveStreamUrlResolver.resolveAlternatives(playlist, item)
        val archiveDays = CatchupArchiveWindow.channelArchiveDays(item)
        val archiveStart = CatchupArchiveWindow.archiveStartMs(playlist, archiveDays)
        return TvChannel(
            id = source.id,
            name = item.name,
            optionsKey = ChannelOptionsKey.build(source.playlistId, item, streamUrls.firstOrNull()),
            logoUrl = ChannelLogoResolver.resolve(item.logo, null, playlist?.logoPriority ?: LogoPriority.PLAYLIST_FIRST),
            // Solo el programa en curso, como semilla para el primer fotograma del reproductor (título/
            // hora); la EPG completa (historial para las flechas de catch-up) la carga el propio
            // reproductor en enrichChannelEpg(), que no debe tomar esta lista por la definitiva.
            programs = listOfNotNull(currentProgram),
            streamUrl = streamUrls.firstOrNull(),
            streamUrlAlternatives = streamUrls.drop(1),
            playlistId = source.playlistId,
            userAgent = playlist?.userAgent,
            epgLoaded = true,
            hasCatchup = CatchupSupport.channelHasCatchup(playlist, item),
            streamId = item.streamId,
            catchupArchiveDays = archiveDays,
            catchupArchiveStartMs = archiveStart ?: 0L
        )
    }

    suspend fun playerChannel(source: EpgSourceChannel, currentProgram: TvProgram?): PlayerChannelItem? =
        PlayerChannelItem.fromTvChannel(tvChannel(source, currentProgram))
}
