package com.trama.trama.player.iptv.source

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.common.StreamKey
import androidx.media3.common.util.ExperimentalApi
import androidx.media3.common.util.UnstableApi
import androidx.media3.decoder.DecoderInputBuffer
import androidx.media3.exoplayer.FormatHolder
import androidx.media3.exoplayer.LoadingInfo
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.source.MediaPeriod
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.SampleStream
import androidx.media3.exoplayer.source.TrackGroupArray
import androidx.media3.exoplayer.source.WrappingMediaSource
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.exoplayer.upstream.Allocator
import com.trama.trama.core.util.TramaLog

/**
 * SUB-2 (delay negativo) — envuelve un [MediaSource] y **desplaza el `timeUs` de los buffers de las
 * pistas de TEXTO** en el momento de leerlos, antes de que `TextRenderer` los procese.
 *
 * ## Por qué aquí y no en el decoder
 * `TextRenderer` no lee un sample de subtítulo hasta que la reproducción está a
 * `MAX_READ_AHEAD_DURATION_US` (= **1 s**) de su timestamp original. El envoltorio de decoder
 * (`DelayingSubtitleDecoderFactory`) solo puede tocar la salida, así que un delay negativo grande
 * (p. ej. −10 s = "mostrar el subtítulo 10 s antes") es imposible: el sample ni siquiera se ha
 * consumido. Cambiando el `timeUs` **antes** de `TextRenderer` (en la `SampleStream`), la reja de
 * 1 s se calcula sobre el tiempo ya desplazado y el sample se lee con la antelación necesaria (la
 * `SampleQueue` va 15-60 s por delante, así que el dato está disponible).
 *
 * ## Alcance
 *  - Solo se envuelven las `SampleStream` de tipo texto ([MimeTypes.isText]). Vídeo y audio se
 *    devuelven **tal cual** (el mismo objeto del `MediaPeriod` interno): su ruta es idéntica a no
 *    tener este envoltorio.
 *  - El delay se lee **vivo** en cada `readData` ([delayUsProvider]) → cambios dinámicos
 *    (`0 → +5000 → 0 → −5000 → −10000 → 0`) sin `prepare()`, `setMediaSource()`, recrear ExoPlayer
 *    ni reiniciar el vídeo.
 *  - No toca `LoadControl`, buffering, la posición del player, el reloj, la velocidad ni EOS.
 *  - Solo se desplaza en `RESULT_BUFFER_READ` de un sample real (no EOS, no `RESULT_FORMAT_READ`,
 *    no `RESULT_NOTHING_READ`, no `timeUs == TIME_UNSET`).
 *
 * Patrón calcado de `androidx.media3.exoplayer.source.ClippingMediaPeriod` (media3 1.11.0).
 */
@OptIn(UnstableApi::class)
internal class SubtitleDelayMediaSource(
    inner: MediaSource,
    private val delayUsProvider: () -> Long,
) : WrappingMediaSource(inner) {

    override fun createPeriod(id: MediaSource.MediaPeriodId, allocator: Allocator, startPositionUs: Long): MediaPeriod =
        SubtitleDelayMediaPeriod(mediaSource.createPeriod(id, allocator, startPositionUs), delayUsProvider)

    override fun releasePeriod(mediaPeriod: MediaPeriod) {
        mediaSource.releasePeriod((mediaPeriod as SubtitleDelayMediaPeriod).delegate)
    }
}

@OptIn(UnstableApi::class, ExperimentalApi::class)
internal class SubtitleDelayMediaPeriod(
    val delegate: MediaPeriod,
    private val delayUsProvider: () -> Long,
) : MediaPeriod, MediaPeriod.Callback {

    private var callback: MediaPeriod.Callback? = null

    /** Paralelo al `streams[]` de [selectTracks]; solo las posiciones de texto llevan envoltorio. */
    private var textWrappers: Array<ShiftingSampleStream?> = arrayOfNulls(0)

    override fun prepare(callback: MediaPeriod.Callback, positionUs: Long) {
        this.callback = callback
        delegate.prepare(this, positionUs)
    }

    override fun maybeThrowPrepareError() = delegate.maybeThrowPrepareError()

    override fun getTrackGroups(): TrackGroupArray = delegate.trackGroups

    override fun getStreamKeys(trackSelections: MutableList<ExoTrackSelection>): MutableList<StreamKey> =
        delegate.getStreamKeys(trackSelections)

    override fun selectTracks(
        selections: Array<out ExoTrackSelection?>,
        mayRetainStreamFlags: BooleanArray,
        streams: Array<SampleStream?>,
        streamResetFlags: BooleanArray,
        positionUs: Long,
    ): Long {
        if (textWrappers.size != streams.size) textWrappers = arrayOfNulls(streams.size)

        // El MediaPeriod interno solo conoce sus propias SampleStream: se le pasan las "hijas",
        // desenvolviendo cualquier envoltorio que viniera de una llamada anterior (retención).
        val childStreams = arrayOfNulls<SampleStream>(streams.size)
        for (i in streams.indices) {
            val incoming = streams[i]
            childStreams[i] = if (incoming is ShiftingSampleStream) incoming.child else incoming
        }

        val result = delegate.selectTracks(
            selections, mayRetainStreamFlags, childStreams, streamResetFlags, positionUs,
        )

        for (i in streams.indices) {
            val child = childStreams[i]
            when {
                child == null -> {
                    textWrappers[i] = null
                    streams[i] = null
                }
                isTextSelection(selections.getOrNull(i)) -> {
                    val existing = textWrappers[i]
                    if (existing == null || existing.child !== child) {
                        textWrappers[i] = ShiftingSampleStream(child, delayUsProvider)
                    }
                    streams[i] = textWrappers[i]
                }
                else -> {
                    // Vídeo / audio: la SampleStream interna, sin envolver.
                    textWrappers[i] = null
                    streams[i] = child
                }
            }
        }
        return result
    }

    private fun isTextSelection(selection: ExoTrackSelection?): Boolean =
        selection != null && MimeTypes.isText(selection.selectedFormat.sampleMimeType)

    override fun discardBuffer(positionUs: Long, toKeyframe: Boolean) =
        delegate.discardBuffer(positionUs, toKeyframe)

    override fun readDiscontinuity(): Long = delegate.readDiscontinuity()

    override fun setUsesStreamPrerollFlags() = delegate.setUsesStreamPrerollFlags()

    override fun seekToUs(positionUs: Long): Long = delegate.seekToUs(positionUs)

    override fun getAdjustedSeekPositionUs(positionUs: Long, seekParameters: SeekParameters): Long =
        delegate.getAdjustedSeekPositionUs(positionUs, seekParameters)

    override fun getBufferedPositionUs(): Long = delegate.bufferedPositionUs

    override fun getNextLoadPositionUs(): Long = delegate.nextLoadPositionUs

    override fun continueLoading(loadingInfo: LoadingInfo): Boolean = delegate.continueLoading(loadingInfo)

    override fun isLoading(): Boolean = delegate.isLoading

    override fun reevaluateBuffer(positionUs: Long) = delegate.reevaluateBuffer(positionUs)

    override fun setEndPositionUs(endPositionUs: Long): Long = delegate.setEndPositionUs(endPositionUs)

    // --- MediaPeriod.Callback (del MediaPeriod interno) ---

    override fun onPrepared(mediaPeriod: MediaPeriod) {
        callback?.onPrepared(this)
    }

    override fun onContinueLoadingRequested(source: MediaPeriod) {
        callback?.onContinueLoadingRequested(this)
    }
}

/**
 * Envuelve una `SampleStream` de TEXTO y suma el subtitle delay al `timeUs` de cada sample real
 * en el momento de leerlo. `child` se expone para que [SubtitleDelayMediaPeriod.selectTracks] pueda
 * desenvolver en retenciones.
 */
@OptIn(UnstableApi::class)
internal class ShiftingSampleStream(
    val child: SampleStream,
    private val delayUsProvider: () -> Long,
) : SampleStream {

    override fun isReady(): Boolean = child.isReady

    override fun maybeThrowError() = child.maybeThrowError()

    override fun skipData(positionUs: Long): Int = child.skipData(positionUs)

    override fun getFlags(): Int = child.flags

    override fun readData(formatHolder: FormatHolder, buffer: DecoderInputBuffer, readFlags: Int): Int {
        val result = child.readData(formatHolder, buffer, readFlags)
        if (result == C.RESULT_BUFFER_READ && !buffer.isEndOfStream && buffer.timeUs != C.TIME_UNSET) {
            val delayUs = delayUsProvider()
            if (delayUs != 0L) {
                buffer.timeUs += delayUs
                if (LOG) TramaLog.d("IptvSubs", "SUB2_SHIFT sample ${buffer.timeUs - delayUs} -> ${buffer.timeUs} (delayUs=$delayUs peek=${(readFlags and SampleStream.FLAG_PEEK) != 0})")
            }
        }
        return result
    }

    private companion object {
        /** Log muy verboso (un renglón por sample de subtítulo): solo para depurar el shift. */
        const val LOG = false
    }
}
