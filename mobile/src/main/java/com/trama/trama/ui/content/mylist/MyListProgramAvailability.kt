package com.trama.trama.ui.content.mylist

import com.trama.trama.core.util.CatchupArchiveWindow
import com.trama.trama.core.util.CatchupSupport
import com.trama.trama.data.model.mylist.TvListEntry
import com.trama.trama.data.repository.PlaylistRepository
import com.trama.trama.player.ActivePlaybackRegistry
import com.trama.trama.reminders.ReminderChannelResolver
import com.trama.trama.ui.player.model.PlayerChannelItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Qué se puede hacer con un programa o recordatorio de "Mi lista": su canal (para "Ver") y hasta
 * cuándo se puede ver en catch-up. La ventana de catch-up es la misma que usa la guía al reproducir
 * un programa pasado (`CatchupPlaybackLauncher`): días configurados en la lista (o los que anuncia
 * el canal), contados desde el INICIO del programa.
 */
class MyListProgramAvailability(
    private val channelResolver: ReminderChannelResolver,
    private val playlistRepository: PlaylistRepository
) {

    suspend fun resolveChannel(entry: TvListEntry): PlayerChannelItem? =
        runCatching { channelResolver.resolveEntryChannel(entry) }.getOrNull()

    /** Último instante en que el programa sigue en el archivo de catch-up; `null` si no hay catch-up. */
    suspend fun catchupAvailableUntil(entry: TvListEntry, channel: PlayerChannelItem?): Long? =
        withContext(Dispatchers.IO) {
            channel ?: return@withContext null
            if (!channel.hasCatchup || channel.streamId.isNullOrBlank()) return@withContext null
            val playlistId = channel.playlistId ?: entry.playlistId ?: return@withContext null
            val playlist = playlistRepository.getPlaylistById(playlistId) ?: return@withContext null
            if (!CatchupSupport.isPlaylistCatchupEnabled(playlist)) return@withContext null
            val days = CatchupArchiveWindow.effectiveArchiveDays(playlist, channel.catchupArchiveDays)
            entry.startTime + days * DAY_MS
        }

    /**
     * Para la limpieza de "Mi lista" (ReminderScheduler): programas guardados que ya terminaron.
     * Resolver el canal puede cargar el catálogo entero: con algo reproduciéndose no se compite con
     * ello y la entrada se deja para la próxima limpieza (la lista ya la oculta si no se puede ver).
     */
    suspend fun programExpiresAt(entry: TvListEntry): Long? {
        if (ActivePlaybackRegistry.isActive()) return Long.MAX_VALUE
        return catchupAvailableUntil(entry, resolveChannel(entry))
    }

    private companion object {
        const val DAY_MS = 86_400_000L
    }
}
