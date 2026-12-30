package com.trama.trama.player.iptv.source

import android.content.Context
import android.content.SharedPreferences
import androidx.annotation.OptIn
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.extractor.text.SubtitleParser
import com.trama.trama.core.util.TramaLog
import com.trama.trama.player.core.MediaRequest

/**
 * Cache **persistente** (SharedPreferences, `MODE_PRIVATE`) del "tipo de contenedor real" aprendido
 * para cada URL de canal, para que la deducción cara (probar HLS, fallar, reconstruir) ocurra **una
 * sola vez en la vida del canal** y no en cada arranque de proceso.
 *
 * La URL se guarda **hasheada** (SHA-256, 32 hex): las URLs IPTV llevan credenciales en la ruta y no
 * deben quedar en claro en disco. La clave es de solo comprobación (`contains`), nunca se revierte.
 * [attach] es idempotente; lo llama [IptvMediaSources.create] con el `Context` en cada apertura.
 */
internal object IptvContainerHintStore {
    private const val PREFS = "iptv_container_hints"
    private const val PREFIX_HLS = "hls_"
    private const val PREFIX_PROGRESSIVE = "prog_"

    @Volatile private var prefs: SharedPreferences? = null

    fun attach(context: Context) {
        if (prefs != null) return
        synchronized(this) {
            if (prefs == null) {
                prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            }
        }
    }

    fun getHls(url: String): Boolean = prefs?.getBoolean(PREFIX_HLS + hash(url), false) == true
    fun getProgressive(url: String): Boolean = prefs?.getBoolean(PREFIX_PROGRESSIVE + hash(url), false) == true

    fun putHls(url: String) {
        prefs?.edit { putBoolean(PREFIX_HLS + hash(url), true); remove(PREFIX_PROGRESSIVE + hash(url)) }
    }

    fun putProgressive(url: String) {
        prefs?.edit { putBoolean(PREFIX_PROGRESSIVE + hash(url), true); remove(PREFIX_HLS + hash(url)) }
    }

    private fun hash(url: String): String =
        java.security.MessageDigest.getInstance("SHA-256")
            .digest(url.toByteArray())
            .joinToString("") { "%02x".format(it) }
            .take(32)
}

/**
 * HLS-DETECT — canales cuya URL **no** parece HLS por la extensión (`.ts`, `.php`, sin extensión…)
 * pero que en realidad responden con un playlist HLS (`Content-Type: application/vnd.apple.mpegurl`).
 * Caso real: paneles Xtream que sirven `/USER/PASS/ID.ts` con un `302` a un `.m3u8`.
 *
 * [IptvExtractorsFactory] lo detecta al abrir el `DataSource` en la ruta progresiva y marca aquí la
 * URL original del canal; ese primer intento falla con `UnrecognizedInputFormatException`
 * (`ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED`), [com.trama.trama.player.iptv.IptvPlaybackEngine]
 * reconstruye la fuente y esta vez [IptvMediaSources.create] ve la marca y usa [HlsMediaSource].
 * La marca se **persiste** ([IptvContainerHintStore]): a partir de la 2ª vez (incluso tras reiniciar
 * la app) el canal arranca directo en HLS, sin el intento progresivo fallido.
 */
internal object IptvHlsUrlRegistry {
    private val hlsUrls = java.util.Collections.synchronizedSet(HashSet<String>())
    fun mark(url: String) {
        val fresh = hlsUrls.add(url)
        IptvContainerHintStore.putHls(url)
        if (fresh) TramaLog.d("IptvMediaSources", "HLS-DETECT: canal marcado como HLS en runtime url=$url")
    }
    fun isHls(url: String): Boolean = hlsUrls.contains(url) || IptvContainerHintStore.getHls(url)
}

/**
 * HLS-DETECT (inverso) — canales cuya URL **sí** parece HLS por la extensión (`.m3u8`) pero cuyo
 * servidor, tras la cadena de redirecciones del reseller, responde con algo que **no** es un playlist
 * (MPEG-TS crudo, una página HTML de error, un cuerpo sin `#EXTM3U`…). Caso real: paneles que sirven
 * `/live/USER/PASS/ID.m3u8` con el mismo MPEG-TS que `ID.ts`.
 *
 * Para **directo/catch-up** la ruta progresiva ([IptvExtractorsFactory]) ya es la primera opción
 * (la extensión no decide el contenedor), así que este registro solo actúa de refuerzo si en algún
 * momento se enrutó como HLS y falló con [androidx.media3.common.ParserException] de manifest.
 * La marca se **persiste** ([IptvContainerHintStore]).
 */
internal object IptvNonHlsUrlRegistry {
    private val urls = java.util.Collections.synchronizedSet(HashSet<String>())
    fun mark(url: String) {
        val fresh = urls.add(url)
        IptvContainerHintStore.putProgressive(url)
        if (fresh) TramaLog.d("IptvMediaSources", "HLS-DETECT(inv): canal .m3u8 sin playlist -> progresivo url=$url")
    }
    fun isForcedProgressive(url: String): Boolean = urls.contains(url) || IptvContainerHintStore.getProgressive(url)
}

/**
 * Selección de `MediaSource` del motor Media3 (`player/iptv`):
 *
 *  - **HLS** (`.m3u8` / [C.CONTENT_TYPE_HLS] por URL, o [IptvHlsUrlRegistry] tras detectarlo en
 *    runtime) → [HlsMediaSource].
 *  - **IPTV directo / catch-up** (`request.isLive || request.isCatchup`, no HLS) →
 *    [ProgressiveMediaSource] con [IptvExtractorsFactory] (elige extractor por el **contenido real**,
 *    no por la extensión: `.php`/sin extensión que sirve MPEG-TS, MP4, MKV…) y con
 *    [UnboundedLengthDataSource] (oculta la longitud **solo si la respuesta es MPEG-TS**, para que
 *    `TsExtractor` no intente el seek de duración contra un `timeshift.php` que no respeta `Range`).
 *  - **VOD** (película/serie, `!isLive && !isCatchup`, no HLS) → [ProgressiveMediaSource] con
 *    [DefaultExtractorsFactory] + longitud real. Sin cambios.
 *
 * Auditoría 2026-09-02: sniffing de `DefaultExtractorsFactory` fallaba con `.php` → MPEG-TS con
 * basura antes del primer `0x47` (extractor de solo-audio ganaba el sniff → 0 samples, sin error).
 */
@OptIn(UnstableApi::class)
internal object IptvMediaSources {

    private const val TAG = "IptvMediaSources"

    /**
     * @param subtitleDelayUsProvider SUB-2: desplazamiento del `timeUs` de las pistas de texto,
     *   leído vivo en cada `readData` (ver [SubtitleDelayMediaSource]). `{ 0L }` = sin efecto.
     */
    fun create(
        context: Context,
        request: MediaRequest,
        url: String,
        subtitleDelayUsProvider: () -> Long = { 0L },
        /** Segundo intento de VOD/grabación con contenedor dañado: extractores tolerantes
         *  (ver [IptvExtractorsFactory] `lenient`). Nunca en el primer intento ni en directo. */
        lenientContainer: Boolean = false,
    ): MediaSource {
        IptvContainerHintStore.attach(context)
        return SubtitleDelayMediaSource(createBase(context, request, url, lenientContainer), subtitleDelayUsProvider)
    }

    @Suppress("DEPRECATION") // experimentalParseSubtitlesDuringExtraction / experimentalSetTextTrackTranscodingEnabled: única vía en media3 1.11.0 para emitir subtítulos en crudo (necesario para el subtitle delay).
    private fun createBase(context: Context, request: MediaRequest, url: String, lenientContainer: Boolean): MediaSource {
        // AUDITORÍA 2026-09-13: cuánto tarda la decisión HLS/progresivo + construir el MediaSource
        // en sí (fuera del alcance de IptvPerf hasta ahora, que solo mide desde `prepare()`).
        val buildStartMs = android.os.SystemClock.elapsedRealtime()
        val dataSourceFactory = IptvHttpDataSource.factory(context, request.userAgent, isLive = request.isLive, url = url)
        val mediaItem = MediaItem.fromUri(url)
        // Reconexión IPTV: para live, tolerar hipos de red a nivel Loader antes de escalar a
        // onPlayerError (ver IptvLoadErrorHandlingPolicy). VOD/catch-up usan la política por defecto.
        val loadErrorPolicy = IptvLoadErrorHandlingPolicy(isLive = request.isLive)
        val urlContentType = Util.inferContentType(url.toUri())
        val runtimeHls = IptvHlsUrlRegistry.isHls(url)
        val forcedProgressive = IptvNonHlsUrlRegistry.isForcedProgressive(url)
        val iptvStream = request.isLive || request.isCatchup

        // Para DIRECTO / CATCH-UP la **extensión no decide el contenedor**: muchos paneles sirven
        // MPEG-TS crudo en una URL `.m3u8` (el mismo stream que `.ts`). Enrutar por extensión hacía
        // que ese caso arrancara siempre por HLS, fallara al parsear el playlist y tardara ~2 s en
        // reconstruirse como progresivo — el `.ts` era instantáneo y el `.m3u8` "pensaba". Ahora
        // directo/catch-up van SIEMPRE por la ruta progresiva ([IptvExtractorsFactory], que detecta
        // el contenedor real) salvo que en runtime ya se confirmara que la respuesta es un playlist
        // ([IptvHlsUrlRegistry], persistido). El HLS de directo real (poco común) paga una
        // reconstrucción la primera vez y luego arranca directo. Para VOD la extensión `.m3u8` sí
        // enruta a HLS (películas/series en HLS).
        val useHls = !forcedProgressive && (runtimeHls || (urlContentType == C.CONTENT_TYPE_HLS && !iptvStream))

        if (useHls) {
            TramaLog.d(TAG, "source=HLS live=${request.isLive} catchup=${request.isCatchup} runtimeDetected=$runtimeHls")
            // SUB-3: `allowChunklessPreparation=false`. Muchos paneles IPTV (p. ej. Canal Sur:
            // `smil:channelNN.smil/playlist.m3u8`) sirven un master playlist con la variante
            // declarada SOLO con `BANDWIDTH`, sin `CODECS` ni `RESOLUTION`. Con preparación
            // "chunkless" (por defecto), Media3 construye los grupos de pista a partir del atributo
            // `CODECS` y, al faltar, no descubre el vídeo del TS mux -> se queda en BUFFERING o
            // prepara solo audio. Con `false`, ExoPlayer descarga el primer segmento y detecta los
            // códecs reales sniffeando el MPEG-TS (que es justo lo que hace LibVLC). Coste: una
            // petición extra de segmento en el arranque; irrelevante para IPTV y más robusto.
            val allowChunkless = false
            TramaLog.d(TAG, "HLS_FACTORY allowChunklessPreparation=$allowChunkless url=$url")
            // SUB-2: subtítulos en CRUDO también en HLS (canal sur 2 y demás m3u8). Por defecto
            // `HlsMediaSource.Factory` transcodifica las pistas de subtítulo a
            // `application/x-media3-cues` durante la extracción
            // (`experimentalParseSubtitlesDuringExtraction(true)` en su constructor), y entonces el
            // `TextRenderer` las pinta por `CuesResolver`. Con `false` +
            // `SubtitleParser.Factory.UNSUPPORTED` el extractor emite el sample de subtítulo tal cual
            // (WebVTT en HLS) y el `TextRenderer` lo decodifica al pintar (legacy decoding, activado
            // en IptvRenderersFactory). El desplazamiento del subtitle delay lo hace
            // [SubtitleDelayMediaSource] sobre la `SampleStream` de texto (ambas vías lo respetan,
            // pero el modo legacy es el que ya usa el resto del motor).
            TramaLog.d(TAG, "HLS_FACTORY parseSubtitlesDuringExtraction=false (subtítulos en crudo para el subtitle delay)")
            val hlsSource = HlsMediaSource.Factory(dataSourceFactory)
                .setAllowChunklessPreparation(allowChunkless)
                .setSubtitleParserFactory(SubtitleParser.Factory.UNSUPPORTED)
                .experimentalParseSubtitlesDuringExtraction(false)
                .setLoadErrorHandlingPolicy(loadErrorPolicy)
                .createMediaSource(mediaItem)
            IptvPerf.mark("mediasource_built", "type=HLS durMs=${android.os.SystemClock.elapsedRealtime() - buildStartMs}")
            return hlsSource
        }

        // SUB-2: subtítulos en CRUDO también en VOD, para que vayan por la vía legacy de `TextRenderer`
        // (la misma que el resto del motor) en lugar de `CuesResolver`. El desplazamiento del subtitle
        // delay lo hace [SubtitleDelayMediaSource] sobre la `SampleStream` de texto.
        //
        // OJO: `setSubtitleParserFactory(UNSUPPORTED)` NO basta. `DefaultExtractorsFactory` decide
        // emitir crudo con una bandera aparte, `textTrackTranscodingEnabled` (por defecto true), que
        // solo se apaga con `experimentalSetTextTrackTranscodingEnabled(false)` — solo entonces pasa
        // `FLAG_EMIT_RAW_SUBTITLE_DATA` a `Mp4Extractor`/`MatroskaExtractor`/… y el extractor emite el
        // sample de subtítulo tal cual (tx3g, WebVTT, SRT, SSA, PGS, DVB…). El `TextRenderer` los
        // decodifica al pintar (legacy decoding, ya activado en IptvRenderersFactory).
        // LIVE (`IptvExtractorsFactory`) ya emite en crudo.
        // 2026-10-03: VOD y grabaciones también por [IptvExtractorsFactory] (`vodMode`): el
        // contenedor se decide por el `Content-Type` real y, si es genérico, por olfateo con los
        // contenedores de vídeo primero. Es la misma regla "la extensión no decide" que ya tenía el
        // directo (el `.mp4` que era MPEG-TS), ahora para remuxes de VOD (`.mp4` que es MKV, `.mkv`
        // que es TS, `.avi` que es MP4...). Los subtítulos siguen en crudo (FLAG_EMIT_RAW_SUBTITLE_DATA
        // explícito en cada extractor), así que el subtitle delay no cambia.
        val extractorsFactory = IptvExtractorsFactory(
            originalUrl = url,
            vodMode = !iptvStream,
            lenient = lenientContainer && !iptvStream,
        )
        // Directo/catch-up, de dentro a fuera:
        //  - IptvRedirectPinningDataSource: si el canal (.php/sin extensión) redirige a un fichero de
        //    vídeo, fija esa URL para el resto del MediaSource (restreamers round-robin como
        //    gchannel.php devuelven un .mp4 distinto por petición → ParserException si no se fija).
        //  - UnboundedLengthDataSource: por el Content-Type de la respuesta, oculta la longitud (TS)
        //    o la deja real (MP4/MKV seekable).
        // VOD: IptvVodPinningDataSource fija la URL final del CDN (por la respuesta real, no por la
        // extensión) para que el salto al `moov`, los seeks y las reaperturas no vuelvan a pasar por
        // el balanceador del panel (15 s + 502 por el límite de 1 conexión). Ver [IptvVodUrlPin].
        val sourceFactory = if (iptvStream) {
            UnboundedLengthDataSource.Factory(IptvRedirectPinningDataSource.Factory(dataSourceFactory))
        } else {
            IptvVodPinningDataSource.Factory(dataSourceFactory)
        }
        TramaLog.d(
            TAG,
            "source=PROGRESSIVE extractor=IptvExtractorsFactory(vodMode=${!iptvStream} lenient=${lenientContainer && !iptvStream}) " +
                "smartLength+redirectPin=$iptvStream vodPin=${!iptvStream && IptvVodUrlPin.enabled} " +
                "live=${request.isLive} catchup=${request.isCatchup} urlContentType=$urlContentType",
        )
        val progressiveSource = ProgressiveMediaSource.Factory(sourceFactory, extractorsFactory)
            .setLoadErrorHandlingPolicy(loadErrorPolicy)
            .createMediaSource(mediaItem)
        IptvPerf.mark(
            "mediasource_built",
            "type=PROGRESSIVE durMs=${android.os.SystemClock.elapsedRealtime() - buildStartMs}",
        )
        return progressiveSource
    }
}
