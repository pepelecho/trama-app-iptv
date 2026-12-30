package com.trama.trama.player.iptv

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.TrackGroup
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.trama.trama.core.util.TramaLog
import com.trama.trama.player.model.AudioTrack
import com.trama.trama.player.model.VideoTrack
import java.util.Locale

/**
 * Pistas de **audio** y **vídeo** del motor Media3 (`player.iptv`), gemelo de [IptvSubtitleController]
 * (que gestiona el texto). Antes `IptvPlaybackEngine` emitía `PlayerEvent.TracksChanged` con las
 * listas de audio/vídeo **vacías** y `selectAudioTrack`/`selectVideoTrack` eran no-ops → el menú de
 * pistas del OSD salía vacío aunque el stream tuviera varias.
 *
 * Flujo:
 *  1. `Player.Listener.onTracksChanged` → [onTracks]: recorre los grupos `C.TRACK_TYPE_AUDIO` y
 *     `C.TRACK_TYPE_VIDEO`, construye [audioTracks]/[videoTracks] con id sintético = posición en el
 *     menú (igual criterio que el de subtítulos), `isSelected` según lo que reporta Media3.
 *  2. El OSD (`PlayerOverlay`/`VodPlayerOverlay` → `PlayerManager.audio/video`) llama a
 *     [selectAudio]/[disableAudio]/[selectVideo].
 *  3. Se aplica con `ExoPlayer.trackSelectionParameters` + `TrackSelectionOverride`.
 *
 * No persiste la elección (el audio por defecto ya es el correcto casi siempre; el vídeo es un
 * selector de calidad para HLS adaptativo). No toca subtítulos, decoders, LibVLC ni el delay.
 */
@OptIn(UnstableApi::class)
internal class IptvAvTrackController(
    private val playerProvider: () -> ExoPlayer?,
    /** Pide al motor emitir el `PlayerEvent.TracksChanged` combinado (lee [videoTracks]/[audioTracks]). */
    private val notifyTracksChanged: () -> Unit,
) {

    private data class Target(val group: TrackGroup, val trackIndex: Int, val format: Format)
    private class VideoCandidate(val group: TrackGroup, val trackIndex: Int, val format: Format, val selected: Boolean)

    private var audioTargets: List<Target> = emptyList()
    private var videoTargets: List<Target> = emptyList()

    var audioTracks: List<AudioTrack> = emptyList()
        private set
    var videoTracks: List<VideoTrack> = emptyList()
        private set

    /** Nuevo canal / VOD: reset. No re-emite (llega un `onTracksChanged` al preparar). */
    fun onNewMedia() {
        audioTargets = emptyList()
        videoTargets = emptyList()
        audioTracks = emptyList()
        videoTracks = emptyList()
    }

    /**
     * Reconstruye las listas a partir de `Tracks`. **No** emite: lo hace el motor una sola vez tras
     * llamar también a `IptvSubtitleController.onTracks` (para combinar audio+vídeo+texto).
     */
    fun onTracks(tracks: Tracks) {
        val newAudio = ArrayList<Target>()
        val audioUi = ArrayList<AudioTrack>()
        val videoCandidates = ArrayList<VideoCandidate>()

        for (group in tracks.groups) {
            when (group.type) {
                C.TRACK_TYPE_AUDIO -> for (i in 0 until group.length) {
                    val fmt = group.getTrackFormat(i)
                    if (!group.isTrackSupported(i)) continue
                    val synthId = newAudio.size
                    newAudio += Target(group.mediaTrackGroup, i, fmt)
                    audioUi += AudioTrack(
                        id = synthId,
                        name = audioLabel(fmt, synthId),
                        language = fmt.language,
                        codec = codecShort(fmt),
                        isSelected = group.isTrackSelected(i),
                    )
                }

                C.TRACK_TYPE_VIDEO -> for (i in 0 until group.length) {
                    if (!group.isTrackSupported(i)) continue
                    videoCandidates += VideoCandidate(
                        group.mediaTrackGroup, i, group.getTrackFormat(i), group.isTrackSelected(i),
                    )
                }
            }
        }

        // Vídeo: en HLS adaptativo hay un track por rendición (varias con la misma resolución a
        // distinto bitrate). El menú del OSD es un selector de CALIDAD, así que se colapsa a
        // **resoluciones distintas**, quedándose con la variante de mayor bitrate de cada una.
        val byResolution = videoCandidates
            .filter { (it.format.width to it.format.height) != (Format.NO_VALUE to Format.NO_VALUE) }
            .groupBy { it.format.width to it.format.height }
            .mapValues { (_, list) -> list.maxByOrNull { bitrateOf(it.format) } ?: list.first() }
            .values
            .sortedByDescending { it.format.height }
        val selectedResolutions: Int = videoCandidates
            .filter { it.selected && it.format.height != Format.NO_VALUE }
            .map { it.format.width to it.format.height }
            .distinct()
            .size
        val newVideo = ArrayList<Target>()
        val videoUi = ArrayList<VideoTrack>()
        byResolution.forEach { rc ->
            val fmt = rc.format
            val synthId = newVideo.size
            newVideo += Target(rc.group, rc.trackIndex, fmt)
            // Solo se marca "seleccionada" una resolución si es la ÚNICA seleccionada (si hay
            // varias, el reproductor está en adaptación → no se marca ninguna).
            val isThisSelected = selectedResolutions == 1 &&
                videoCandidates.any { it.selected && it.format.width == fmt.width && it.format.height == fmt.height }
            videoUi += VideoTrack(
                id = synthId,
                name = videoLabel(fmt, synthId),
                codec = codecShort(fmt),
                width = fmt.width.takeIf { it != Format.NO_VALUE } ?: 0,
                height = fmt.height.takeIf { it != Format.NO_VALUE } ?: 0,
                frameRate = fmt.frameRate.takeIf { it != Format.NO_VALUE.toFloat() && it > 0f } ?: 0f,
                isSelected = isThisSelected,
            )
        }

        audioTargets = newAudio
        videoTargets = newVideo
        audioTracks = audioUi
        videoTracks = videoUi
        TramaLog.d(
            TAG,
            "IPTV_AVTRACKS audio=${audioTracks.size} (${audioTracks.joinToString { it.name }}) " +
                "video=${videoTracks.size} (${videoTracks.joinToString { "${it.width}x${it.height}${if (it.isSelected) "*" else ""}" }})",
        )
    }

    private fun bitrateOf(f: Format): Int =
        listOf(f.peakBitrate, f.averageBitrate, f.bitrate).firstOrNull { it != Format.NO_VALUE } ?: 0

    fun selectAudio(trackId: Int) {
        val target = audioTargets.getOrNull(trackId) ?: return
        val p = playerProvider() ?: return
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
            .setOverrideForType(TrackSelectionOverride(target.group, target.trackIndex))
            .build()
        markSelected(audioOnly = true, trackId = trackId)
    }

    fun disableAudio() {
        val p = playerProvider() ?: return
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
            .build()
        markSelected(audioOnly = true, trackId = -1)
    }

    fun selectVideo(trackId: Int) {
        val target = videoTargets.getOrNull(trackId) ?: return
        val p = playerProvider() ?: return
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, false)
            .setOverrideForType(TrackSelectionOverride(target.group, target.trackIndex))
            .build()
        markSelected(audioOnly = false, trackId = trackId)
    }

    // --- interno ---------------------------------------------------------------------------

    /** Actualiza `isSelected` en la lista visible sin esperar al callback y notifica ya a la UI. */
    private fun markSelected(audioOnly: Boolean, trackId: Int) {
        if (audioOnly) {
            audioTracks = audioTracks.map { it.copy(isSelected = it.id == trackId) }
        } else {
            videoTracks = videoTracks.map { it.copy(isSelected = it.id == trackId) }
        }
        notifyTracksChanged()
    }

    private fun audioLabel(fmt: Format, synthId: Int): String {
        fmt.label?.trim()?.takeIf { it.isNotEmpty() }?.let { return withChannels(it, fmt) }
        val lang = fmt.language?.trim()?.lowercase()?.takeIf { it.isNotEmpty() && it != "und" }
        val base = if (lang != null) {
            runCatching {
                Locale.forLanguageTag(lang).displayLanguage
                    .replaceFirstChar { c -> c.titlecase(Locale.getDefault()) }
            }.getOrDefault(lang).ifBlank { lang }
        } else {
            "Audio ${synthId + 1}"
        }
        return withChannels(base, fmt)
    }

    private fun withChannels(base: String, fmt: Format): String {
        val ch = when (fmt.channelCount) {
            Format.NO_VALUE, 0 -> null
            1 -> "Mono"
            2 -> "Estéreo"
            6 -> "5.1"
            8 -> "7.1"
            else -> "${fmt.channelCount} ch"
        }
        val codec = codecShort(fmt)
        val extra = listOfNotNull(codec, ch).joinToString(" ")
        return if (extra.isBlank()) base else "$base · $extra"
    }

    private fun videoLabel(fmt: Format, synthId: Int): String {
        fmt.label?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        val h = fmt.height.takeIf { it != Format.NO_VALUE }
        return when {
            h != null && h > 0 -> "${h}p"
            else -> "Vídeo ${synthId + 1}"
        }
    }

    /** "H.264" / "HEVC" / "AC-3"… a partir del mime o los `codecs`. `null` si no se sabe. */
    private fun codecShort(fmt: Format): String? = when (fmt.sampleMimeType) {
        "video/avc" -> "H.264"
        "video/hevc" -> "HEVC"
        "video/mp4v-es", "video/mpeg2" -> "MPEG-2"
        "video/x-vnd.on2.vp9" -> "VP9"
        "video/av01" -> "AV1"
        "audio/mp4a-latm", "audio/aac" -> "AAC"
        "audio/ac3" -> "AC-3"
        "audio/eac3", "audio/eac3-joc" -> "E-AC-3"
        "audio/vnd.dts", "audio/vnd.dts.hd" -> "DTS"
        "audio/mpeg", "audio/mpeg-L2" -> "MP2/MP3"
        "audio/opus" -> "Opus"
        else -> fmt.sampleMimeType?.substringAfter('/')?.uppercase()
    }

    private companion object {
        const val TAG = "IptvAvTracks"
    }
}
