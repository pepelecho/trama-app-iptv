package com.trama.trama.player.iptv

import android.os.Handler
import android.os.Looper
import android.view.View
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.TrackGroup
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.SubtitleView
import com.trama.trama.core.util.TramaLog
import com.trama.trama.data.local.ChannelPlaybackPrefsStore
import com.trama.trama.player.core.PlayerEvent
import com.trama.trama.player.model.SubtitleTrack
import java.util.Locale

/**
 * SUB-1 — subtítulos del motor **Media3** (`player.iptv`). LibVLC pinta los suyos y no usa esto.
 *
 * Flujo:
 *  1. `Player.Listener.onTracksChanged` → [onTracks]: se recorren los grupos `C.TRACK_TYPE_TEXT`,
 *     se construye la lista [SubtitleTrack] para la UI existente (`PlayerEvent.TracksChanged`) y se
 *     registra el bloque `IPTV_SUBS` (tipo/mime/idioma/soporte por pista, para diagnóstico).
 *  2. La UI existente (`PlayerOverlay` → `SubtitleController` → `engine.selectSubtitleTrack`/
 *     `disableSubtitles`) llama a [select]/[disable].
 *  3. La selección se aplica con `ExoPlayer.trackSelectionParameters` +
 *     `TrackSelectionOverride` (idempotente: Media3 ignora el set si los parámetros no cambian).
 *  4. `Player.Listener.onCues` → [onCues]: los cues se pintan en la `SubtitleView` adjuntada por la
 *     Activity ([attachView]).
 *
 * Política (PASO 8): **sin auto-selección a ciegas**. Por defecto los subtítulos van desactivados;
 * se recuerda la elección del usuario por canal ([ChannelPlaybackPrefsStore], índice sintético,
 * igual criterio que LibVLC) y se re-aplica mientras la pista siga existiendo.
 */
@OptIn(UnstableApi::class)
internal class IptvSubtitleController(
    private val playerProvider: () -> ExoPlayer?,
    private val prefsStore: ChannelPlaybackPrefsStore?,
    private val channelKeyProvider: () -> String?,
    private val dispatch: (PlayerEvent) -> Unit,
) {

    private data class Target(val group: TrackGroup, val trackIndex: Int, val format: Format)

    private val handler = Handler(Looper.getMainLooper())
    private var view: SubtitleView? = null
    private var lastCues: CueGroup = CueGroup.EMPTY_TIME_ZERO
    /** Índice sintético (posición en el menú) -> pista real de Media3. */
    private var targets: List<Target> = emptyList()
    private var lastTracks: List<SubtitleTrack> = emptyList()
    /** [OFF] = desactivado; si no, índice en [targets]. */
    private var selectedId: Int = OFF

    /** Lista visible actual (para que el motor combine audio+vídeo+texto en un solo evento). */
    val subtitleTracks: List<SubtitleTrack> get() = lastTracks

    fun attachView(v: View?) {
        view = v as? SubtitleView
        TramaLog.d(TAG, "SUB3_ATTACH view=${v?.javaClass?.simpleName} castOk=${view != null}") // SUB-3 DIAG temporal
        view?.setCues(lastCues.cues)
    }

    /** Nuevo canal / VOD: carga la preferencia persistida (o OFF). Llamar en `setMedia` cuando cambia la URL. */
    fun onNewMedia() {
        handler.removeCallbacks(flushRunnable)
        val key = channelKey()
        selectedId = if (key != null && prefsStore != null) {
            prefsStore.getSubtitleTrackId(key)
        } else {
            OFF
        }
        targets = emptyList()
        lastTracks = emptyList()
        lastCues = CueGroup.EMPTY_TIME_ZERO
        view?.setCues(emptyList())
    }

    /** Parámetros iniciales del `TrackSelector` (en `ensurePlayer`): nada de auto-selección. */
    fun applyInitialParams(builder: TrackSelectionParameters.Builder): TrackSelectionParameters.Builder =
        builder
            .setSelectTextByDefault(false)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, selectedId == OFF)

    fun onCues(cueGroup: CueGroup) {
        lastCues = cueGroup
        // SUB-3 DIAG temporal: solo cuando hay texto (baja frecuencia). `posMs` = posición de
        // reproducción cuando el cue se hace visible → medida real del subtitle delay:
        // delay 0 -> posMs ≈ (timestamp original del cue); delay −10000 -> posMs ≈ original − 10000.
        if (cueGroup.cues.isNotEmpty()) {
            val posMs = runCatching { playerProvider()?.currentPosition ?: -1L }.getOrDefault(-1L)
            TramaLog.d(
                TAG,
                "SUB3_ONCUES posMs=$posMs presMs=${cueGroup.presentationTimeUs / 1000} view=${view != null} " +
                    "vis=${view?.visibility} text=${cueGroup.cues.firstOrNull()?.text?.toString()?.take(60)}",
            )
        }
        view?.setCues(cueGroup.cues)
    }

    fun onTracks(tracks: Tracks) {
        val newTargets = ArrayList<Target>()
        val ui = ArrayList<SubtitleTrack>()
        var textGroups = 0
        for (group in tracks.groups) {
            if (group.type != C.TRACK_TYPE_TEXT) continue
            textGroups++
            for (i in 0 until group.length) {
                val fmt = group.getTrackFormat(i)
                val supported = group.isTrackSupported(i)
                TramaLog.d(
                    TAG,
                    "IPTV_SUBS track g=$textGroups i=$i id=${fmt.id} mime=${fmt.sampleMimeType} " +
                        "container=${fmt.containerMimeType} lang=${fmt.language} label=${fmt.label} " +
                        "role=${fmt.roleFlags} sel=${fmt.selectionFlags} acc=${fmt.accessibilityChannel} " +
                        "codecs=${fmt.codecs} supported=$supported selected=${group.isTrackSelected(i)}",
                )
                if (!supported) continue
                val synthId = newTargets.size
                newTargets += Target(group.mediaTrackGroup, i, fmt)
                ui += SubtitleTrack(
                    id = synthId,
                    name = label(fmt, synthId),
                    language = fmt.language,
                    isSelected = false,
                )
            }
        }
        targets = newTargets
        if (selectedId != OFF && selectedId !in targets.indices) selectedId = OFF
        lastTracks = ui.map { it.copy(isSelected = it.id == selectedId) }
        TramaLog.d(
            TAG,
            "IPTV_SUBS summary textGroups=$textGroups selectable=${targets.size} selectedId=$selectedId",
        )
        dispatch(PlayerEvent.TracksChanged(emptyList(), emptyList(), lastTracks))
        // Re-aplica solo si Media3 aún no está en la pista deseada (evita cualquier bucle set/callback).
        if (!isSelectionApplied(tracks)) enforceSelection()
    }

    /** ¿La selección deseada ([selectedId]) coincide ya con lo que reporta Media3? */
    private fun isSelectionApplied(tracks: Tracks): Boolean {
        val target = selectedId.takeIf { it != OFF }?.let { targets.getOrNull(it) }
        val textGroups = tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }
        if (target == null) {
            return textGroups.none { g -> (0 until g.length).any { g.isTrackSelected(it) } }
        }
        return textGroups.any { g ->
            g.mediaTrackGroup == target.group &&
                target.trackIndex < g.length &&
                g.isTrackSelected(target.trackIndex)
        }
    }

    fun select(trackId: Int) {
        if (trackId !in targets.indices) return
        selectedId = trackId
        persist(trackId)
        enforceSelection()
        refreshUi()
    }

    fun disable() {
        selectedId = OFF
        persist(OFF)
        view?.setCues(emptyList())
        enforceSelection()
        refreshUi()
    }

    fun clear() {
        handler.removeCallbacks(flushRunnable)
        view?.setCues(emptyList())
        lastCues = CueGroup.EMPTY_TIME_ZERO
    }

    /**
     * SUB-2 — el subtitle delay ha cambiado. El shift lo hace
     * [com.trama.trama.player.iptv.source.SubtitleDelayMediaSource] leyendo el delay vivo en cada
     * `readData`, pero los samples de subtítulo **ya leídos** por `TextRenderer` (el cue actual, el
     * siguiente y la cola del `SubtitleDecoder`) llevan el desplazamiento anterior. Aquí se fuerza un
     * flush del `TextRenderer` re-seleccionando la pista de texto (desactivar -> re-activar en el
     * siguiente mensaje): Media3 vuelve a leer los samples desde la posición actual y esta vez la
     * `SampleStream` les aplica el delay nuevo. Solo afecta a subtítulos (vídeo y audio intactos).
     * Debounce para el arrastre del deslizador. Al ajustar un delay **positivo** grande puede haber
     * un hueco de subtítulo transitorio ≈ la magnitud del delay (una vez, se recupera solo).
     */
    fun onDelayChanged() {
        if (selectedId == OFF) return
        handler.removeCallbacks(flushRunnable)
        handler.postDelayed(flushRunnable, DELAY_FLUSH_DEBOUNCE_MS)
    }

    private val flushRunnable = Runnable {
        val p = playerProvider() ?: return@Runnable
        if (selectedId == OFF) return@Runnable
        TramaLog.d(TAG, "SUB2_FLUSH re-selección de pista de texto para aplicar el subtitle delay nuevo")
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            .build()
        handler.post { enforceSelection() }
    }

    // --- interno ---------------------------------------------------------------------------

    /** Aplica (o quita) el override de texto. Idempotente: si los parámetros no cambian, Media3 lo ignora. */
    private fun enforceSelection() {
        val p = playerProvider() ?: return
        val target = selectedId.takeIf { it != OFF }?.let { targets.getOrNull(it) }
        val b = p.trackSelectionParameters.buildUpon()
        if (target != null) {
            b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                .setOverrideForType(TrackSelectionOverride(target.group, target.trackIndex))
        } else {
            b.clearOverridesOfType(C.TRACK_TYPE_TEXT)
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
        }
        p.trackSelectionParameters = b.build()
    }

    private fun refreshUi() {
        lastTracks = lastTracks.map { it.copy(isSelected = it.id == selectedId) }
        dispatch(PlayerEvent.TracksChanged(emptyList(), emptyList(), lastTracks))
    }

    private fun persist(id: Int) {
        val key = channelKey() ?: return
        prefsStore?.setSubtitleTrackId(key, id)
    }

    private fun channelKey(): String? =
        channelKeyProvider()?.let(::stableChannelKey)?.takeIf { it.isNotBlank() }

    private fun label(fmt: Format, synthId: Int): String {
        fmt.label?.trim()?.takeIf { it.isNotEmpty() }?.let { return it.withForced(fmt) }
        val lang = fmt.language?.trim()?.lowercase()?.takeIf { it.isNotEmpty() && it != "und" }
        if (lang != null) {
            val display = runCatching {
                Locale.forLanguageTag(lang).displayLanguage
                    .replaceFirstChar { c -> c.titlecase(Locale.getDefault()) }
            }.getOrDefault(lang).ifBlank { lang }
            return display.withForced(fmt)
        }
        return "Subtitle ${synthId + 1}"
    }

    private fun String.withForced(fmt: Format): String =
        if ((fmt.selectionFlags and C.SELECTION_FLAG_FORCED) != 0 && !contains("forced", ignoreCase = true)) {
            "$this (Forced)"
        } else {
            this
        }

    private companion object {
        const val TAG = "IptvSubs"
        const val OFF = ChannelPlaybackPrefsStore.SUBTITLE_TRACK_OFF
        /** Espera tras el último cambio de delay antes de forzar el flush (arrastre del deslizador). */
        const val DELAY_FLUSH_DEBOUNCE_MS = 260L
    }
}

/**
 * Misma clave estable por canal que `com.trama.trama.player.vlc.ChannelKeys` (host + path sin query
 * ni credenciales). Se replica aquí porque `player.iptv` no importa de `player.vlc`.
 */
internal fun stableChannelKey(url: String): String {
    val trimmed = url.trim()
    if (trimmed.isEmpty()) return trimmed
    return runCatching {
        val uri = trimmed.toUri()
        val host = uri.host?.lowercase().orEmpty()
        val path = uri.path?.trimEnd('/').orEmpty()
        "$host$path"
    }.getOrDefault(trimmed.lowercase())
}
