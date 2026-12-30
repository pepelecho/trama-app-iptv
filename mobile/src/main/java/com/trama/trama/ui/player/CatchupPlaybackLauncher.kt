package com.trama.trama.ui.player

import android.content.Context
import android.widget.Toast
import com.trama.trama.R
import com.trama.trama.TramaApplication
import com.trama.trama.core.util.CatchupArchiveWindow
import com.trama.trama.core.util.CatchupUrlResolver
import com.trama.trama.ui.content.model.TvChannel
import com.trama.trama.ui.content.model.TvProgram
import com.trama.trama.ui.player.model.PlayerChannelItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object CatchupPlaybackLauncher {

    suspend fun launch(
        context: Context,
        channel: TvChannel,
        program: TvProgram,
        guideChannels: List<PlayerChannelItem> = emptyList(),
        zapScope: ZapChannelScope = if (guideChannels.size > 1) {
            ZapChannelScope.PROVIDED_LIST
        } else {
            ZapChannelScope.ALL_CHANNELS
        },
        channelListSection: String? = null
    ) {
        val playlistId = channel.playlistId
        val streamId = channel.streamId
        if (playlistId == null || streamId.isNullOrBlank()) {
            Toast.makeText(context, R.string.player_catchup_unavailable, Toast.LENGTH_SHORT).show()
            return
        }
        val container = TramaApplication.from(context.applicationContext).container
        val playlist = withContext(Dispatchers.IO) {
            container.playlistRepository.getPlaylistById(playlistId)
        }
        // Posición recordada de este programa (se salió del reproductor a mitad, sin volver al
        // directo): el stream arranca en ese instante en vez de en el inicio del programa. La
        // ventana del programa (inicio/fin) que viaja al reproductor NO cambia, solo el arranque.
        val resumeWallClockMs = container.catchupResumeStore.load(
            channelKey = com.trama.trama.data.local.CatchupResumeStore.channelKey(channel.id, playlistId, streamId),
            programStartMs = program.startTime
        )?.takeIf { it < program.endTime - com.trama.trama.data.local.CatchupResumeStore.END_TOLERANCE_MS }
            ?: 0L
        val catchupUrl = CatchupUrlResolver.resolve(
            playlist = playlist,
            streamId = streamId,
            programStartMs = if (resumeWallClockMs > 0L) resumeWallClockMs else program.startTime,
            programEndMs = program.endTime
        )
        // INSTRUMENTACIÓN TEMPORAL (tag PLAYBACK_URL): URL de catch-up recién resuelta en el
        // punto de entrada, ANTES de pasar por PlayerActivity. Solo log.
        com.trama.trama.core.util.TramaLog.d(
            "PLAYBACK_URL",
            "[PLAYBACK_URL] stage=RESOLVE type=CATCHUP streamId=$streamId " +
                "programStartMs=${program.startTime} programEndMs=${program.endTime} " +
                "resolvedUrl=${catchupUrl ?: "<null>"}"
        )
        if (catchupUrl.isNullOrBlank()) {
            Toast.makeText(context, R.string.player_catchup_unavailable, Toast.LENGTH_SHORT).show()
            return
        }
        if (channel.catchupArchiveStartMs > 0L &&
            !CatchupArchiveWindow.isProgramInArchive(program, channel.catchupArchiveStartMs)
        ) {
            Toast.makeText(context, R.string.player_catchup_unavailable, Toast.LENGTH_SHORT).show()
            return
        }
        val archiveStart = CatchupArchiveWindow.archiveStartMs(playlist, channel.catchupArchiveDays)
        if (archiveStart != null &&
            !CatchupArchiveWindow.isProgramInArchive(program, archiveStart)
        ) {
            Toast.makeText(context, R.string.player_catchup_unavailable, Toast.LENGTH_SHORT).show()
            return
        }
        val streamUrl = channel.streamUrl?.trim().orEmpty()
        if (streamUrl.isBlank()) return
        val base = PlayerChannelItem(
            channelId = channel.id,
            title = channel.name,
            streamUrl = streamUrl,
            streamUrlAlternatives = channel.streamUrlAlternatives,
            userAgent = channel.userAgent,
            logoUrl = channel.logoUrl,
            hasCatchup = true,
            playlistId = channel.playlistId,
            streamId = channel.streamId,
            catchupArchiveDays = channel.catchupArchiveDays,
            catchupArchiveStartMs = channel.catchupArchiveStartMs,
            epgPrograms = channel.programs
        )
        val playerChannel = if (channel.programs.isNotEmpty()) {
            PlayerChannelProgramSchedule.applyAtWallClock(
                channel = base,
                programs = channel.programs,
                wallClockMs = program.startTime
            )
        } else {
            base.copy(
                programTitle = program.name,
                programDescription = program.description.orEmpty(),
                programTime = formatProgramTime(program),
                currentProgramStartEpochMs = program.startTime,
                currentProgramEndEpochMs = program.endTime
            )
        }

        PlaybackLauncher.launchLive(
            context = context,
            url = catchupUrl,
            title = playerChannel.title,
            channel = playerChannel
        ) {
            PlayerIntent.fromCatchup(
                context = context,
                channel = playerChannel,
                catchupUrl = catchupUrl,
                programTitle = program.name,
                programStartMs = program.startTime,
                programEndMs = program.endTime,
                channels = guideChannels,
                zapScope = zapScope,
                channelListSection = channelListSection,
                resumeWallClockMs = resumeWallClockMs
            )
        }
    }

    private fun formatProgramTime(program: TvProgram): String {
        val format = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())
        return "${format.format(java.util.Date(program.startTime))} - ${format.format(java.util.Date(program.endTime))}"
    }
}
