package com.trama.trama.player.iptv.source

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.TimestampAdjuster
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.amr.AmrExtractor
import com.trama.trama.player.iptv.avi.ResilientAviExtractor
import androidx.media3.extractor.flac.FlacExtractor
import androidx.media3.extractor.flv.FlvExtractor
import com.trama.trama.player.iptv.mkv.ResilientMatroskaExtractor
import androidx.media3.extractor.mp3.Mp3Extractor
import androidx.media3.extractor.mp4.FragmentedMp4Extractor
import androidx.media3.extractor.mp4.Mp4Extractor
import androidx.media3.extractor.ogg.OggExtractor
import androidx.media3.extractor.text.SubtitleParser
import androidx.media3.extractor.ts.Ac3Extractor
import androidx.media3.extractor.ts.Ac4Extractor
import androidx.media3.extractor.ts.AdtsExtractor
import androidx.media3.extractor.ts.PsExtractor
import androidx.media3.extractor.wav.WavExtractor
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory
import androidx.media3.extractor.ts.TsExtractor
import com.trama.trama.core.util.TramaLog

/**
 * `ExtractorsFactory` del motor Media3 para **directo / catch-up IPTV** que **NO se fía de la
 * extensión de la URL** (muchos canales son `.php`, sin extensión, o `/algo/` y detrás va un MPEG-TS
 * en vivo, un MP4 en bucle, un MKV…). Decide por el **contenido real**:
 *
 *  1. Si Media3 nos pasa las cabeceras de la respuesta HTTP (`createExtractors(uri, headers)`, que es
 *     lo que hace `ProgressiveMediaSource` tras abrir el `DataSource`), se usa el **`Content-Type`**
 *     (subcadena, sin el `video/` o `application/` de delante):
 *     - `mp2t`, `mpegts`, `mp2ts`, `mpeg-tts` → `TsExtractor` forzado.
 *     - `mp4`, `m4v`, `quicktime`, `iso.segment`, `3gpp` → `Mp4Extractor` + `FragmentedMp4Extractor`.
 *     - `x-matroska`, `webm` → `MatroskaExtractor`.
 *     - `x-flv`, `flv` → `FlvExtractor`.
 *  2. Sin cabeceras útiles o `Content-Type` genérico (`application/octet-stream`, `video/unknown`…)
 *     → lista **acotada** para que Media3 haga sniffing: `TsExtractor` **primero** (los canales IPTV
 *     son MPEG-TS en la mayoría de casos) y luego MP4/fMP4/MKV/FLV. **Se excluyen a propósito** los
 *     extractores de solo-audio (`Mp3Extractor`, `AdtsExtractor`, `Ac3Extractor`, `Ac4Extractor`,
 *     `FlacExtractor`, `WavExtractor`, `AmrExtractor`, `OggExtractor`, `JpegExtractor`…): daban
 *     falsos positivos sobre TS con prefijo de basura y se comían el stream sin emitir samples
 *     (auditoría 2026-09-02).
 *
 * `TsExtractor`: `MODE_SINGLE_PMT`, flags de payload reader `0` — **NUNCA
 * `FLAG_ALLOW_NON_IDR_KEYFRAMES`** (arrancaba el decoder a mitad de GOP → primer frame roto +
 * congelación). Resincroniza solo saltando el prefijo de basura hasta el primer `0x47` alineado.
 */
@OptIn(UnstableApi::class)
internal class IptvExtractorsFactory(
    /** URL original del canal (la que conoce [IptvMediaSources]), para marcarla en
     *  [IptvHlsUrlRegistry] si la respuesta resulta ser un playlist HLS. `null` en el sniff sin URL. */
    private val originalUrl: String? = null,
    /**
     * **VOD y grabaciones** (2026-10-03): misma detección por contenido real que directo/catch-up
     * (antes el VOD iba por `DefaultExtractorsFactory`, que decide por olfateo genérico y dejaba
     * fuera la lectura del `Content-Type`). Añade al final del olfateo los contenedores que en
     * directo se excluyen a propósito: MPEG-PS (`.mpg` remuxeados) y los de solo-audio, que en un
     * fichero VOD no dan falsos positivos porque antes han pasado TS/MP4/MKV/FLV.
     */
    private val vodMode: Boolean = false,
    /**
     * **Modo tolerante** (2026-10-03): segundo intento de un VOD/grabación cuyo contenedor está
     * dañado. Caso real: `.mp4` que era MKV de 11,5 GB con el índice (Cues) truncado/relleno de
     * ceros; Media3 salta al índice, lee 5,9 KB y lanza `IllegalStateException: No valid varint
     * length mask found` (fatal). FFmpeg/VLC ignoran un índice roto y siguen sin él. Aquí se imita:
     * `MatroskaExtractor` con `FLAG_DISABLE_SEEK_FOR_CUES` (reproduce sin índice; el fichero queda
     * sin búsqueda, como en FFmpeg sin cues no habría seek preciso). El resto de extractores no
     * tienen modo tolerante en Media3 1.11. Nunca es el primer intento: lo activa
     * `IptvPlaybackEngine` en la re-preparación tras el fallo.
     */
    private val lenient: Boolean = false,
) : ExtractorsFactory {

    override fun createExtractors(): Array<Extractor> = curatedSniffList()

    override fun createExtractors(uri: Uri, responseHeaders: Map<String, List<String>>): Array<Extractor> {
        val contentType = responseHeaders.entries
            .firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }
            ?.value?.firstOrNull()
            ?.substringBefore(';')
            ?.trim()
            ?.lowercase()
            .orEmpty()

        val picked: Pair<String, Array<Extractor>> = when {
            contentType.isEmpty() ->
                "sniff(sin Content-Type)" to curatedSniffList()

            // HLS-DETECT: la respuesta es un playlist HLS aunque la URL fuera `.ts`/`.php`/sin
            // extensión (paneles Xtream que redirigen `ID.ts` -> `.m3u8`). Ningún `Extractor`
            // progresivo entiende un playlist: se marca la URL y se deja fallar
            // (`UnrecognizedInputFormatException`) para que IptvPlaybackEngine reconstruya la fuente
            // como `HlsMediaSource` (ver [IptvHlsUrlRegistry]).
            contentType.containsAny("mpegurl", "vnd.apple.mpegurl", "x-mpegurl", "m3u8", "m3u") -> {
                originalUrl?.let { IptvHlsUrlRegistry.mark(it) }
                "HLS-content-type=$contentType -> reconstruir como HlsMediaSource" to emptyArray()
            }

            contentType.containsAny("mp2t", "mpegts", "mp2ts", "mpeg-tts", "mpeg-ts") ->
                "TsExtractor(Content-Type=$contentType)" to arrayOf(newTsExtractor())

            contentType.containsAny("mp4", "m4v", "quicktime", "iso.segment", "3gpp") ->
                "Mp4(Content-Type=$contentType)" to arrayOf(newMp4Extractor(), newFragmentedMp4Extractor())

            contentType.containsAny("matroska", "webm") ->
                "Matroska(Content-Type=$contentType)" to arrayOf(newMatroskaExtractor())

            // VOD: MPEG-PS declarado (`video/mpeg`). En directo no se enruta (los `.mpg` de directo
            // son casi siempre MPEG-TS mal etiquetados y el olfateo lo resuelve).
            vodMode && contentType.containsAny("video/mpeg", "mpeg-ps", "x-mpeg") ->
                "MpegPs(Content-Type=$contentType)" to arrayOf<Extractor>(PsExtractor())

            // VOD: AVI declarado (`video/x-msvideo`, `video/avi`). Se da el AVI primero pero con el
            // resto detrás: muchos `.avi` de IPTV son MP4/MKV remuxeados con el nombre antiguo.
            vodMode && contentType.containsAny("msvideo", "video/avi", "x-avi") ->
                "Avi(Content-Type=$contentType)+sniff" to (arrayOf(newAviExtractor()) + curatedSniffList())

            contentType.containsAny("x-flv", "flv") ->
                "Flv(Content-Type=$contentType)" to arrayOf<Extractor>(FlvExtractor())

            else ->
                "sniff(Content-Type=$contentType genérico)" to curatedSniffList()
        }
        val label = picked.first + (if (lenient) " [lenient]" else "")
        TramaLog.d(TAG, "createExtractors -> $label")
        IptvPerf.mark("extractor_selected", "pick='$label'")
        return picked.second
    }

    /** `TsExtractor` primero (caso IPTV mayoritario), luego contenedores de vídeo. Sin solo-audio.
     *  [HlsPlaylistSniffingExtractor] va el primero pero nunca "gana" el sniff (siempre `false`):
     *  solo marca la URL si el cuerpo es `#EXTM3U` (Content-Type genérico). */
    private fun curatedSniffList(): Array<Extractor> {
        val video = arrayOf(
            HlsPlaylistSniffingExtractor(originalUrl),
            newTsExtractor(),
            newMp4Extractor(),
            newFragmentedMp4Extractor(),
            newMatroskaExtractor(),
            FlvExtractor(),
        )
        if (!vodMode) return video
        // VOD/grabaciones: tras los contenedores de vídeo, AVI, MPEG-PS y solo-audio. Van los
        // ÚLTIMOS a propósito: solo "ganan" el olfateo si ningún contenedor de vídeo reconoce el
        // fichero. AVI iba en DefaultExtractorsFactory (la ruta anterior del VOD) y no puede faltar.
        return video + arrayOf(
            newAviExtractor(),
            PsExtractor(),
            Mp3Extractor(),
            AdtsExtractor(),
            Ac3Extractor(),
            Ac4Extractor(),
            FlacExtractor(),
            WavExtractor(),
            OggExtractor(),
            AmrExtractor(),
        )
    }

    // Subtítulos en CRUDO (FLAG_EMIT_RAW_SUBTITLE_DATA) de forma explícita, igual que hace
    // `DefaultExtractorsFactory` con `textTrackTranscodingEnabled=false`: el `TextRenderer` los
    // decodifica al pintar (legacy) y [SubtitleDelayMediaSource] aplica el retraso. Antes se pasaba
    // solo `UNSUPPORTED` (flags=0); con esa factory el resultado era el mismo, pero así queda dicho.
    private fun newMp4Extractor(): Extractor =
        Mp4Extractor(SubtitleParser.Factory.UNSUPPORTED, Mp4Extractor.FLAG_EMIT_RAW_SUBTITLE_DATA)

    private fun newFragmentedMp4Extractor(): Extractor =
        FragmentedMp4Extractor(SubtitleParser.Factory.UNSUPPORTED, FragmentedMp4Extractor.FLAG_EMIT_RAW_SUBTITLE_DATA)

    /**
     * Matroska/WebM: [ResilientMatroskaExtractor] (copia tolerante del de Media3): resincroniza
     * sobre datos corruptos, usa búsqueda estimada si los Cues faltan o están truncados y no muere
     * leyendo un índice roto. Con un MKV sano es idéntico al original.
     * En modo tolerante, además, no salta al índice: la búsqueda es estimada desde el principio.
     */
    private fun newMatroskaExtractor(): Extractor {
        var flags = ResilientMatroskaExtractor.FLAG_EMIT_RAW_SUBTITLE_DATA
        if (lenient) flags = flags or ResilientMatroskaExtractor.FLAG_DISABLE_SEEK_FOR_CUES
        return ResilientMatroskaExtractor(SubtitleParser.Factory.UNSUPPORTED, flags)
    }

    private fun newAviExtractor(): Extractor =
        ResilientAviExtractor(ResilientAviExtractor.FLAG_EMIT_RAW_SUBTITLE_DATA, SubtitleParser.Factory.UNSUPPORTED)

    private fun newTsExtractor(): Extractor = TsExtractor(
        TsExtractor.MODE_SINGLE_PMT,
        TsExtractor.FLAG_EMIT_RAW_SUBTITLE_DATA,
        SubtitleParser.Factory.UNSUPPORTED,
        TimestampAdjuster(0L),
        DefaultTsPayloadReaderFactory(/* flags= */ 0),
        TsExtractor.DEFAULT_TIMESTAMP_SEARCH_BYTES,
    )

    private fun String.containsAny(vararg needles: String): Boolean = needles.any { this.contains(it) }

    private companion object {
        const val TAG = "IptvMediaSources"
    }
}
