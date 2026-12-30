package com.trama.trama.ui.player.osd

import android.content.Context
import com.trama.trama.R
import com.trama.trama.player.model.AudioTrack
import com.trama.trama.player.model.SubtitleTrack
import com.trama.trama.player.model.VideoTrack
import com.trama.trama.player.util.PlayerSubtitleTracks
import com.trama.trama.player.util.PlayerTrackNames

object PlayerTrackMenuOptions {

    fun subtitleOptions(context: Context, tracks: List<SubtitleTrack>): List<PlayerTrackOption> {
        val playableTracks = tracks.filter { PlayerSubtitleTracks.isPlayable(it.name) }
        return buildList {
            add(
                PlayerTrackOption(
                    id = -1,
                    label = context.getString(R.string.player_subtitles_off),
                    isSelected = playableTracks.none { it.isSelected }
                )
            )
            playableTracks.forEach { track ->
                add(
                    PlayerTrackOption(
                        id = track.id,
                        label = PlayerTrackNames.displayName(track.name, fallbackSubtitleLabel(context, track.id)),
                        isSelected = track.isSelected
                    )
                )
            }
        }
    }

    fun audioOptions(context: Context, tracks: List<AudioTrack>): List<PlayerTrackOption> {
        val playableTracks = tracks.filterNot { PlayerTrackNames.isDisabledPlaceholder(it.name) }
        if (playableTracks.isEmpty()) return emptyList()
        return buildList {
            add(
                PlayerTrackOption(
                    id = -1,
                    label = context.getString(R.string.player_audio_off),
                    isSelected = playableTracks.none { it.isSelected }
                )
            )
            playableTracks.forEach { track ->
                add(
                    PlayerTrackOption(
                        id = track.id,
                        label = PlayerTrackNames.displayName(track.name, fallbackAudioLabel(context, track.id)),
                        isSelected = track.isSelected
                    )
                )
            }
        }
    }

    private fun fallbackSubtitleLabel(context: Context, trackId: Int): String =
        context.getString(R.string.player_track_subtitle_fallback, trackId)

    private fun fallbackAudioLabel(context: Context, trackId: Int): String =
        context.getString(R.string.player_track_audio_fallback, trackId)

    fun videoOptions(context: Context, tracks: List<VideoTrack>): List<PlayerTrackOption> {
        if (tracks.isEmpty()) return emptyList()
        return tracks.map { track ->
            val resolution = when {
                track.width > 0 && track.height > 0 -> "${track.width}x${track.height}"
                else -> null
            }
            val label = buildString {
                append(PlayerTrackNames.displayName(track.name, fallbackVideoLabel(context, track.id)))
                resolution?.let { append(" ($it)") }
            }
            PlayerTrackOption(
                id = track.id,
                label = label,
                isSelected = track.isSelected
            )
        }
    }

    private fun fallbackVideoLabel(context: Context, trackId: Int): String =
        context.getString(R.string.player_track_video_fallback, trackId)
}
