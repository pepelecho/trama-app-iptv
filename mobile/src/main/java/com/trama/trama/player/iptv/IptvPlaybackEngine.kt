package com.trama.trama.player.iptv

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaCodecList
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.SurfaceView
import android.view.TextureView
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.decoder.ffmpeg.FfmpegLibrary
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.media3.exoplayer.util.EventLogger
import androidx.media3.ui.AspectRatioFrameLayout
import com.trama.trama.BuildConfig
import androidx.media3.decoder.ffmpeg.FfmpegVideoDecoder
import com.trama.trama.core.util.EmulatorDetector
import com.trama.trama.core.util.TramaLog
import com.trama.trama.data.local.ChannelPlaybackPrefsStore
import com.trama.trama.core.util.AppLocale
import com.trama.trama.data.local.model.AppConfig
import com.trama.trama.data.local.model.PlaybackBufferMode
import com.trama.trama.data.local.model.PlayerEngineType
import com.trama.trama.data.local.model.VideoDecoderMode
import com.trama.trama.player.core.BufferPolicy
import com.trama.trama.player.core.EngineDecodePolicy
import com.trama.trama.player.core.PlaybackDeviceType
import com.trama.trama.player.core.MediaRequest
import com.trama.trama.player.core.PlaybackState
import com.trama.trama.player.core.PlayerEngine
import com.trama.trama.player.core.PlayerEvent
import com.trama.trama.player.core.PlayerEventListener
import com.trama.trama.player.iptv.decoder.IptvRenderersFactory
import com.trama.trama.player.iptv.source.IptvHlsUrlRegistry
import com.trama.trama.player.iptv.source.IptvNonHlsUrlRegistry
import com.trama.trama.player.iptv.source.IptvHttpDataSource
import com.trama.trama.player.iptv.source.IptvMediaSources
import com.trama.trama.player.iptv.source.IptvPerf
import com.trama.trama.player.iptv.source.IptvVodUrlPin
import com.trama.trama.player.iptv.video.FfmpegVideoSupport
import com.trama.trama.player.iptv.video.HdrStartupTrace
import com.trama.trama.player.iptv.video.KnownBadDecoderSession
import com.trama.trama.player.iptv.video.StreamVideoInfo
import com.trama.trama.player.iptv.video.VideoDecoderCapabilities
import com.trama.trama.player.iptv.video.VideoDecoderKey
import com.trama.trama.player.iptv.video.VideoDecoderPreference
import com.trama.trama.player.iptv.video.VideoDecoderSessionBlocklist
import com.trama.trama.player.iptv.video.VideoDecoderWatchdog
import com.trama.trama.player.iptv.video.VideoDiagnostics
import com.trama.trama.player.model.AspectRatioMode
import com.trama.trama.ui.player.PlaybackErrorMapper
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Motor de reproducción nuevo (Media3 + FFmpeg), **independiente de LibVLC**.
 *
 * ## FASE 3 — MVP: reproduce de verdad
 * ExoPlayer + OkHttp DataSource + selección mínima HLS/Progressive + [IptvRenderersFactory]
 * (MediaCodec primero, FFmpeg audio solo si no soporta). Mapea los estados de ExoPlayer a
 * [PlayerEvent] / [PlaybackState].
 *
 * ## V-3 / V-5 — VideoDecoderWatchdog + recuperación
 * [com.trama.trama.player.iptv.video.VideoDecoderWatchdog] observa el decoder de vídeo **hardware**
 * (muestreo 1 s) y, ante un fallo duro (0 frames / stall total / flood de errores de códec), llama
 * a [onVideoDecoderStall]: se marca la combinación en [decoderBlocklist] y se re-prepara para que
 * el selector elija el siguiente tier — `MEDIACODEC_SW` si hay uno compatible, o `FFMPEG` (V-5) si
 * no. Con preferencia `HARDWARE` el watchdog solo diagnostica. Sin tocar HDR/Surface, sin LibVLC.
 *
 * Pendiente de fases posteriores: `StreamSession`, `StreamAnalyzer`, `TimestampManager`,
 * `BufferManager`, `RecoveryManager` completo, FFmpeg vídeo (V-4/V-5), presentación HDR, diagnóstico
 * completo, delays, snapshot, aspecto, selección manual de pistas, `warmup`/`prepareMediaInBackground`,
 * integración con el contrato de superficie de [PlayerEngine] y con `PlayerManager`.
 *
 * ## Hilo
 * FASE 3: los métodos deben llamarse desde el **hilo principal** (ExoPlayer se fija a
 * `Looper.getMainLooper()`). El harness de depuración y el test instrumentado lo cumplen. La
 * gestión de hilos para `PlayerManager` se hará en la fase de integración con la UI.
 *
 * ## Reglas de este paquete
 * - `player.iptv` **no importa nada de `player.vlc`**.
 * - No deriva del motor Media3 histórico (`c2b4ef9`, paquete `player.media3`): implementación nueva.
 * - Reutiliza el contrato estable de Trama ([PlayerEngine], [PlayerEvent], [PlaybackState],
 *   [MediaRequest], `player.model`) y el ajuste existente `AppConfig.videoRenderEngine` (la vista
 *   ya elegida se recibe en [attachVideoOutput]).
 */
@OptIn(UnstableApi::class)
class IptvPlaybackEngine(
    context: Context,
    private val configProvider: () -> AppConfig,
    private val channelPlaybackPrefsStore: ChannelPlaybackPrefsStore? = null,
) : PlayerEngine {

    private val appContext: Context = context.applicationContext
    private val listeners = CopyOnWriteArrayList<PlayerEventListener>()

    /**
     * Tipo de dispositivo a efectos de la política de decodificación ([EngineDecodePolicy]). Solo
     * discrimina TV. En **TV**, `Media3 + Software` NO usa nuestro `FfmpegVideoRenderer` de vídeo
     * (regla deliberada — ver [EngineDecodePolicy]); en **móvil** sí (comportamiento de referencia).
     */
    private val deviceType: PlaybackDeviceType =
        PlaybackDeviceType.of(AppLocale.isTelevision(appContext))

    private var player: ExoPlayer? = null
    /** `playbackBufferMode` con el que se construyó el `ExoPlayer` vivo (para detectar cambios en
     *  caliente — el `DefaultLoadControl` no se puede mutar tras `build()`, así que un cambio de
     *  modo obliga a recrear el player, ver `setMedia`). */
    private var playerBuiltForBufferMode: PlaybackBufferMode? = null
    private var currentRequest: MediaRequest? = null
    private var currentUrl: String? = null
    /** Ver [warmup]: solo hace falta precalentar una vez por proceso. */
    @Volatile
    private var warmedUp = false

    private var pendingSurfaceView: SurfaceView? = null
    private var pendingTextureView: TextureView? = null

    // --- Pistas (solo Media3; LibVLC gestiona las suyas) --------------------------------------
    // El motor combina las 3 listas (vídeo + audio + texto) en un único PlayerEvent.TracksChanged:
    // el OSD (PlayerOverlay/VodPlayerOverlay) espera las 3 juntas.
    private val subtitles = IptvSubtitleController(
        playerProvider = { player },
        prefsStore = channelPlaybackPrefsStore,
        channelKeyProvider = { currentUrl },
        // IptvSubtitleController solo emite PlayerEvent.TracksChanged; se ignora y se re-emite
        // el evento combinado (vídeo + audio + texto).
        dispatch = { emitTracksChanged() },
    )
    private val avTracks = IptvAvTrackController(
        playerProvider = { player },
        notifyTracksChanged = { emitTracksChanged() },
    )

    /** Único punto que emite `PlayerEvent.TracksChanged`: combina las 3 listas. */
    private fun emitTracksChanged() {
        dispatch(PlayerEvent.TracksChanged(avTracks.videoTracks, avTracks.audioTracks, subtitles.subtitleTracks))
    }

    // --- SUB-2: retraso de audio / subtítulos (ms; misma convención de signo que LibVLC) --------
    // >0 = audio/subtítulo MÁS TARDE respecto al vídeo. Se aplican en la cadena de audio y en el
    // decoder de subtítulos vía [IptvRenderersFactory] (lectura por muestra / por render -> cambio
    // instantáneo, sin flush ni seek). Persistido por canal como en LibVLC.
    // `@Volatile`: se escriben en el hilo principal y se leen en el hilo interno de playback
    // (AudioProcessor / TextRenderer).
    @Volatile private var audioDelayMs = 0L
    @Volatile private var subtitleDelayMs = 0L

    /**
     * SUB-2 — proveedor del desplazamiento de `timeUs` de las pistas de texto para
     * [SubtitleDelayMediaSource]. Se lee vivo en cada `readData` de una `SampleStream` de texto
     * (hilo interno de playback), por eso `subtitleDelayMs` es `@Volatile`. Signo LibVLC: >0 = el
     * subtítulo aparece MÁS TARDE; <0 = ANTES. Esta es la **única** fuente de verdad del subtitle
     * delay en el motor Media3 (el envoltorio de decoder quedó retirado — sin doble desplazamiento).
     */
    private val subtitleDelayUsProvider: () -> Long = { subtitleDelayMs * 1_000L }

    /** Única vía de construcción del `MediaSource` (mete el envoltorio de subtitle delay). */
    private fun buildMediaSource(request: MediaRequest, url: String, lenientContainer: Boolean = false) =
        IptvMediaSources.create(appContext, request, url, subtitleDelayUsProvider, lenientContainer)

    /** SUB-3 DIAG temporal: HUD del harness de prueba. `text`,`origMs`,`efMs`,`posMs` por cada CueGroup. */
    internal var subDelayDiag: ((posMs: Long, delayMs: Long, presMs: Long, cueText: String?) -> Unit)? = null
    internal var subTrackDiag: ((textMimes: String) -> Unit)? = null

    init {
        // SUB-3 DIAG temporal: sello del APK realmente en ejecución (para descartar APK obsoleto).
        runCatching {
            val f = java.io.File(appContext.applicationInfo.sourceDir)
            TramaLog.d(TAG, "SUB3_BUILD apkMtime=${java.text.SimpleDateFormat("MMdd-HH:mm:ss", java.util.Locale.US).format(java.util.Date(f.lastModified()))}")
        }
    }

    // --- Diagnóstico de vídeo/HDR (V-1: SOLO OBSERVA, no toca reproducción ni selección) ---
    private val videoDiagnostics = VideoDiagnostics(context)
    private var lastVideoFormat: Format? = null
    private var lastVideoDecoderName: String? = null

    // --- Preferencia de decoder de vídeo ---
    // En producción sale del ajuste "Modo de decodificación" (`AppConfig.videoDecoderMode`), el
    // mismo que usa LibVLC. El harness debug puede forzarla con [setVideoDecoderPreference]
    // (incluye `FORCE_FFMPEG`, que no tiene equivalente en el ajuste).
    @Volatile
    private var harnessDecoderOverride: VideoDecoderPreference? = null

    /**
     * Harness debug (`-e videoDecoder auto|hw|sw|ffmpeg`): fuerza la ruta de decodificación de vídeo
     * por encima del ajuste. Debe llamarse **antes** de [setMedia]. `FORCE_FFMPEG` no se expone en
     * release. Con `HARDWARE` el watchdog **no** recupera a SW/FFmpeg aunque diagnostique un fallo.
     */
    fun setVideoDecoderPreference(preference: VideoDecoderPreference) {
        harnessDecoderOverride = preference
    }

    /** Preferencia efectiva: override del harness si lo hay, si no el ajuste `videoDecoderMode`. */
    private fun effectiveVideoDecoderPreference(): VideoDecoderPreference =
        harnessDecoderOverride ?: when (configProvider().videoDecoderMode) {
            VideoDecoderMode.AUTO -> VideoDecoderPreference.AUTO
            VideoDecoderMode.HARDWARE -> VideoDecoderPreference.HARDWARE
            VideoDecoderMode.SOFTWARE -> VideoDecoderPreference.SOFTWARE
        }

    /** Resolución motor+modo+dispositivo → decodificador real. Fuente de verdad: [EngineDecodePolicy]. */
    private fun engineResolution(): EngineDecodePolicy.Resolution =
        EngineDecodePolicy.resolve(
            engine = PlayerEngineType.MEDIA3,
            decodeMode = configProvider().videoDecoderMode,
            deviceType = deviceType,
        )

    /**
     * ¿Puede el pipeline de vídeo de Media3 usar nuestro `FfmpegVideoRenderer`?
     *
     *  - `FORCE_FFMPEG` (harness debug): sí, siempre (para poder probar la ruta en cualquier
     *    dispositivo).
     *  - `debugSimulateNoFfmpeg` (harness debug): no.
     *  - Producción: lo decide [EngineDecodePolicy] — `true` solo en **móvil**. En **TV** es
     *    `false` (regla deliberada: `Media3 + Software` en TV = decoder SW propio de Media3, sin
     *    nuestro FFmpeg de vídeo). No afecta al audio FFmpeg.
     */
    private fun allowCustomFfmpegVideo(): Boolean = when {
        harnessDecoderOverride == VideoDecoderPreference.FORCE_FFMPEG -> true
        debugSimulateNoFfmpeg -> false
        // Emulador de Android Studio: el JNI pinta YV12 directo y la pila gráfica nueva del
        // emulador (gfxstream, imágenes API 35+) la acepta pero la compone como pantalla verde
        // (2026-10-02, sdk_gphone16k_x86_64). Se pide al JNI el modo RGBA (RGBX_8888 + swscale),
        // que gfxstream sí compone bien, y FFmpeg vídeo sigue disponible igual que en un móvil.
        // Si la .so vendorizada es anterior al símbolo ffmpegVideoSetRenderMode, no se puede
        // forzar RGBA y se deja el vídeo en MediaCodec para no mostrar verde. No afecta a
        // dispositivos reales ni al audio FFmpeg.
        EmulatorDetector.isEmulator && !emulatorRgbaRenderReady -> {
            if (!emulatorFfmpegVideoLogged) {
                emulatorFfmpegVideoLogged = true
                TramaLog.w(
                    TAG,
                    "IPTV_DECODER_POLICY: emulador detectado pero libffmpegJNI.so no trae " +
                        "ffmpegVideoSetRenderMode (recompilar con build-media3-ffmpeg.yml) -> " +
                        "FfmpegVideoRenderer desactivado para no pintar YV12 verde"
                )
            }
            false
        }
        else -> engineResolution().allowCustomFfmpegVideo
    }

    private var emulatorFfmpegVideoLogged = false

    /**
     * Emulador: `true` si el JNI aceptó `RENDER_MODE_RGBA` (se intenta una sola vez por proceso).
     * En dispositivo real nunca se evalúa (queda en modo AUTO = YV12 directo).
     */
    private val emulatorRgbaRenderReady: Boolean by lazy {
        val ok = FfmpegVideoDecoder.setRenderMode(FfmpegVideoDecoder.RENDER_MODE_RGBA)
        if (ok) {
            TramaLog.d(TAG, "IPTV_DECODER_POLICY: emulador detectado -> FfmpegVideoRenderer en modo RGBA (YV12 se ve verde en gfxstream)")
        }
        ok
    }

    /**
     * V-5.1 (SOLO harness debug): simula un dispositivo **sin decoder software de MediaCodec** para
     * el códec en curso. Fuerza `softwareSupportsFormat = false` en el selector y en el pre-check de
     * recuperación del watchdog, para poder probar end-to-end `HW → (SW no compatible) → FFmpeg`.
     * `false` en producción. Llamar antes de [setMedia].
     */
    @Volatile
    private var debugSimulateNoMediaCodecSw: Boolean = false

    fun setDebugSimulateNoMediaCodecSw(enabled: Boolean) {
        debugSimulateNoMediaCodecSw = enabled
    }

    /**
     * SOLO harness debug: fuerza `ffmpegSupportsFormat = false` en el selector, para poder ver el
     * decoder **MediaCodec SW de referencia** (`c2.android.*`) en un dispositivo donde la política
     * normal elegiría FFmpeg. `false` en producción. Llamar antes de [setMedia].
     */
    @Volatile
    private var debugSimulateNoFfmpeg: Boolean = false

    fun setDebugSimulateNoFfmpeg(enabled: Boolean) {
        debugSimulateNoFfmpeg = enabled
    }

    // --- V-3: watchdog + recuperación selectiva de decoder de vídeo ---
    private val decoderBlocklist = VideoDecoderSessionBlocklist()
    private val videoWatchdog = VideoDecoderWatchdog().apply {
        onStalled = { stall -> onVideoDecoderStall(stall) }
    }
    private val watchdogHandler = Handler(Looper.getMainLooper())
    private var videoFirstFrameRendered = false
    private var videoDecoderIsHardware = false
    private var videoCodecErrorCount = 0
    private var videoRecoveryDone = false
    /** Ya se hizo el reintento por `ERROR_CODE_DECODER_INIT_FAILED` de Surface ocupada (1 vez por stream). */
    private var decoderInitRetryDone = false
    /** Ya se pidió a la UI recrear la `SurfaceView` por `BufferQueue` envenenada (1 vez por stream). */
    private var surfaceRecreateRequested = false
    /** HLS-DETECT: ya se reconstruyó el `MediaSource` como HLS tras `CONTAINER_UNSUPPORTED` (1 vez por stream). */
    private var hlsReprepareDone = false
    /** HLS-DETECT(inv): ya se reconstruyó el `MediaSource` como progresivo tras `MANIFEST_MALFORMED` en un `.m3u8` (1 vez por stream). */
    private var progressiveReprepareDone = false
    /** VOD/grabación: ya se re-preparó una vez en la misma posición tras un error de fuente/contenedor (1 vez por medio). */
    private var vodReprepareDone = false
    /** Esperando que la UI re-adjunte una `SurfaceView` nueva para recargar el canal. */
    @Volatile private var awaitingSurfaceRecreate = false

    // --- Recuperación LIGERA de HW_NO_FRAME_PROGRESS con HARDWARE forzado (ver onVideoDecoderStall) ---
    /** Ya se intentó la recuperación ligera para este stream (1 vez por stream, sin reintentos). */
    private var lightSurfaceRecoveryDone = false
    /** Esperando que la UI re-adjunte una `SurfaceView` nueva SOLO para reasignar salida de vídeo
     *  (a diferencia de [awaitingSurfaceRecreate], NO dispara recarga de canal). */
    @Volatile private var awaitingLightSurfaceRefresh = false
    private var lightRecoveryFramesBefore = -1
    private var lightRecoveryPosBeforeMs = -1L

    // --- Reconexión IPTV live: watchdog de progreso del stream + reconstrucción del mismo canal ---
    private val streamStallWatchdog = StreamStallWatchdog().apply {
        onStalled = { stall -> onStreamStall(stall) }
    }
    /** `SystemClock.elapsedRealtime()` del último setMedia() (gracia de arranque del watchdog). */
    private var mediaStartedAtMs = 0L
    /** AUDITORÍA 2026-09-13: valor de [mediaStartedAtMs] para el que ya se logueó [maybeLogSlowOpen]
     *  (detecta un nuevo arranque/recuperación sin tocar los 9 sitios que reasignan mediaStartedAtMs). */
    private var slowOpenLoggedForMs = 0L
    /** Último umbral de [SLOW_OPEN_LOG_STEP_MS] ya logueado para el arranque actual. */
    private var slowOpenLoggedThresholdMs = 0L
    /** Hasta este `elapsedRealtime()` hay un seek en curso: el watchdog no cuenta stall. */
    private var seekingUntilMs = 0L
    /** El usuario/host paró explícitamente (stop/hardStop/release): NO reconectar. */
    @Volatile private var userStopped = false
    /** Single-flight: hay una reconexión en curso lanzada por el watchdog. */
    @Volatile private var streamReconnecting = false
    /** Reintentos rápidos internos consumidos para el stream actual. */
    private var streamReconnectAttempts = 0
    /** `elapsedRealtime()` del último PlayerEvent.Error emitido (PlayerManager ya lo gestiona). */
    private var lastReportedErrorAtMs = 0L
    /** `elapsedRealtime()` del último intento de reconexión interna (para verificar recuperación). */
    private var lastReconnectAtMs = 0L

    private val watchdogRunnable = object : Runnable {
        override fun run() {
            val p = player ?: return
            val counters = runCatching { p.videoDecoderCounters }.getOrNull()
            // INSTRUMENTACIÓN FASE D-1 (2026-09-15, stall bufferForPlaybackMs=500): ensureUpdated()
            // sincroniza los contadores desde el hilo de reproducción antes de leerlos aquí —
            // sin esto, renderedOutputBufferCount puede leerse "congelado" aunque el decoder
            // progrese (gotcha documentado de Media3). Solo logging, no cambia comportamiento.
            runCatching { counters?.ensureUpdated() }
            videoWatchdog.onSample(
                VideoDecoderWatchdog.Sample(
                    phase = phaseFromState(p.playbackState),
                    playWhenReady = p.playWhenReady,
                    videoMime = lastVideoFormat?.sampleMimeType,
                    decoderName = lastVideoDecoderName,
                    decoderIsHardware = videoDecoderIsHardware,
                    firstFrameRendered = videoFirstFrameRendered,
                    renderedFrameCount = counters?.renderedOutputBufferCount ?: 0,
                    positionMs = p.currentPosition,
                    bufferedDurationMs = p.totalBufferedDuration,
                    codecErrorCount = videoCodecErrorCount,
                )
            )
            sampleStreamStall(p)
            maybeVerifyReconnect(p)
            maybeLogFfmpegVideoCounters(p, counters)
            maybeLogHeartbeat(p)
            maybeLogSlowOpen(p)
            watchdogHandler.postDelayed(this, WATCHDOG_TICK_MS)
        }
    }

    private fun sampleStreamStall(p: ExoPlayer) {
        val req = currentRequest
        val nowRt = android.os.SystemClock.elapsedRealtime()
        val verdict = streamStallWatchdog.onSample(
            StreamStallWatchdog.Sample(
                phase = when (p.playbackState) {
                    Player.STATE_BUFFERING -> StreamStallWatchdog.PlayerPhase.BUFFERING
                    Player.STATE_READY -> StreamStallWatchdog.PlayerPhase.READY
                    Player.STATE_ENDED -> StreamStallWatchdog.PlayerPhase.ENDED
                    else -> StreamStallWatchdog.PlayerPhase.IDLE
                },
                playWhenReady = p.playWhenReady,
                isLiveNonCatchup = req?.isLive == true && req.isCatchup.not() && !userStopped && !streamReconnecting,
                startedPlayback = videoFirstFrameRendered || p.currentPosition > 0L,
                positionMs = p.currentPosition,
                bufferedPositionMs = p.bufferedPosition,
                sinceMediaMs = nowRt - mediaStartedAtMs,
                seeking = nowRt < seekingUntilMs,
            )
        )
        if (verdict == StreamStallWatchdog.Verdict.WATCHING || verdict == StreamStallWatchdog.Verdict.STALLED) {
            hdrTrace.mark(
                "streamWatchdog",
                "$verdict state=${p.playbackState} playing=${p.isPlaying} pos=${p.currentPosition}ms " +
                    "buffered=${p.bufferedPosition}ms err=${p.playerError?.errorCodeName ?: "-"}"
            )
        }
    }

    private var ffmpegVideoLogTick = 0
    private var heartbeatTick = 0

    /** Latido periódico (~5 s) durante toda la sesión: estado, posición, buffer, error. Sirve para
     *  demostrar `playing -> stall -> detección -> retry -> buffering -> playing` en los logs. */
    private fun maybeLogHeartbeat(p: ExoPlayer) {
        if (heartbeatTick++ % 5 != 0) return
        val req = currentRequest
        TramaLog.d(
            TAG,
            "IPTV_HEARTBEAT: state=${playbackStateName(p.playbackState)} playing=${p.isPlaying} " +
                "playWhenReady=${p.playWhenReady} pos=${p.currentPosition}ms buffered=${p.bufferedPosition}ms " +
                "dur=${p.duration}ms err=${p.playerError?.errorCodeName ?: "-"} " +
                "live=${req?.isLive} catchup=${req?.isCatchup} reconnecting=$streamReconnecting " +
                "reconnectAttempts=$streamReconnectAttempts userStopped=$userStopped " +
                "stallVerdict=${streamStallWatchdog.currentVerdict()}"
        )
    }

    /**
     * AUDITORÍA 2026-09-13: aviso (`TramaLog.w`) cada [SLOW_OPEN_LOG_STEP_MS] mientras el canal
     * lleva abriendo/rebufereando más de ese umbral desde el último [mediaStartedAtMs] (arranque
     * inicial o cualquiera de las 9 reconstrucciones/recuperaciones). Objetivo: ver en tiempo real,
     * sin tener que restar timestamps de `IPTV_PERF` a mano, en qué punto se atascan los canales que
     * tardan ~30 s en Media3. Solo observa, no cambia comportamiento.
     */
    private fun maybeLogSlowOpen(p: ExoPlayer) {
        if (mediaStartedAtMs == 0L) return
        if (mediaStartedAtMs != slowOpenLoggedForMs) {
            slowOpenLoggedForMs = mediaStartedAtMs
            slowOpenLoggedThresholdMs = 0L
        }
        if (state != PlaybackState.OPENING && state != PlaybackState.BUFFERING) return
        val elapsed = android.os.SystemClock.elapsedRealtime() - mediaStartedAtMs
        val threshold = (elapsed / SLOW_OPEN_LOG_STEP_MS) * SLOW_OPEN_LOG_STEP_MS
        if (threshold <= 0L || threshold <= slowOpenLoggedThresholdMs) return
        slowOpenLoggedThresholdMs = threshold
        TramaLog.w(
            WATCHDOG_TAG,
            "IPTV_SLOW_OPEN: llevamos ${elapsed}ms sin llegar a READY (engineState=$state " +
                "exoState=${playbackStateName(p.playbackState)} playWhenReady=${p.playWhenReady} " +
                "buffered=${p.bufferedPosition}ms err=${p.playerError?.errorCodeName ?: "-"})"
        )
        IptvPerf.mark("slow_open", "elapsedMs=$elapsed exoState=${playbackStateName(p.playbackState)}")
    }

    // --- Instrumentación de arranque HDR (HDR-1: SOLO OBSERVA) ---
    private val hdrTrace = HdrStartupTrace()
    private val hdrTickHandler = Handler(Looper.getMainLooper())
    private var hdrTicks = 0

    // DIAGNÓSTICO (2026-09-17, "stall a media reproducción tras READY"): volcado PUNTUAL (una
    // vez por episodio de stall, no logging continuo -- la auditoría de hoy ya demostró que
    // logging continuo altera el propio problema, ver EventLogger en ensurePlayer()) de
    // Thread.getAllStackTraces() cuando vRendered/aRendered llevan STALL_THREAD_DUMP_MS sin
    // avanzar durante un BUFFERING. Sirve para ver qué hilo (ExoPlayer:Playback, CCodec, Codec2
    // binder, etc.) está bloqueado en el instante exacto del freeze -- no se pudo capturar con
    // Perfetto/atrace porque este dispositivo es un build `user` (SELinux enforcing sin root).
    private var stallLastVRendered: Int? = null
    private var stallLastVChangeAtMs: Long = 0L
    private var stallLastARendered: Int? = null
    private var stallLastAChangeAtMs: Long = 0L
    private var stallThreadDumpDoneForEpisode = false

    /**
     * Ver comentario de [stallLastVRendered]. `isBuffering` ya viene resuelto (STATE_BUFFERING +
     * playWhenReady) para no repetir esa lectura aquí. Vídeo y audio se vigilan POR SEPARADO
     * (2026-09-17, "stall de solo vídeo con audio sano"): un stall real puede congelar solo uno de
     * los dos -- ver AUDITORÍA "hasta 30s en cargar" más abajo -- así que exigir que los DOS estén
     * congelados a la vez (como antes) dejaba pasar exactamente ese caso, porque el contador del
     * que sí avanza cambia el par entero en cada tick y nunca llega a los STALL_THREAD_DUMP_MS.
     * Cuenta episodio como "el mismo stall" mientras isBuffering siga true; en cuanto se sale de
     * BUFFERING se resetea para poder volcar de nuevo en el PRÓXIMO episodio.
     */
    private fun checkStallThreadDump(
        isBuffering: Boolean,
        bufferedAheadMs: Long,
        vRendered: Int,
        aRendered: Int
    ) {
        if (!isBuffering) {
            stallLastVRendered = null
            stallLastARendered = null
            stallThreadDumpDoneForEpisode = false
            return
        }
        // Solo depuración: `Thread.getAllStackTraces()` suspende todos los hilos y el volcado son
        // ~400 líneas de log; en release ni se registra ni aporta nada. Y solo cuando HAY datos en
        // el búfer y aun así nada avanza (pipeline/decoder): un rebúfer de red (búfer vacío) es
        // la explicación por sí mismo y volcar hilos en ese momento solo quita CPU al propio
        // reproductor en el peor instante (2026-10-03: varios volcados por película en el Streamer).
        if (!BuildConfig.DEBUG || !TramaLog.ENABLED) return
        if (bufferedAheadMs < STALL_THREAD_DUMP_MIN_BUFFERED_MS) return
        val now = android.os.SystemClock.elapsedRealtime()
        if (vRendered != stallLastVRendered) {
            stallLastVRendered = vRendered
            stallLastVChangeAtMs = now
        }
        if (aRendered != stallLastARendered) {
            stallLastARendered = aRendered
            stallLastAChangeAtMs = now
        }
        if (stallThreadDumpDoneForEpisode) return
        val vStalledMs = now - stallLastVChangeAtMs
        val aStalledMs = now - stallLastAChangeAtMs
        val worstStalledMs = maxOf(vStalledMs, aStalledMs)
        if (worstStalledMs < STALL_THREAD_DUMP_MS) return
        stallThreadDumpDoneForEpisode = true
        val stalledTrack = when {
            vStalledMs >= STALL_THREAD_DUMP_MS && aStalledMs >= STALL_THREAD_DUMP_MS -> "video+audio"
            vStalledMs >= STALL_THREAD_DUMP_MS -> "video"
            else -> "audio"
        }
        dumpStallThreads(stalledTrack, worstStalledMs)
    }

    private fun dumpStallThreads(stalledTrack: String, stalledMs: Long) {
        TramaLog.w(
            WATCHDOG_TAG,
            "IPTV_STALL_THREAD_DUMP: $stalledTrack sin avance desde hace ${stalledMs}ms -- volcando hilos"
        )
        runCatching {
            Thread.getAllStackTraces().entries
                .sortedBy { it.key.name }
                .forEach { (thread, stack) ->
                    val frames = stack.take(15).joinToString("\n") { "    at $it" }
                    TramaLog.w(
                        WATCHDOG_TAG,
                        "IPTV_STALL_THREAD name=\"${thread.name}\" state=${thread.state} priority=${thread.priority}\n$frames"
                    )
                }
        }.onFailure { TramaLog.e(WATCHDOG_TAG, "IPTV_STALL_THREAD_DUMP falló", it) }
    }

    private val hdrTickRunnable = object : Runnable {
        override fun run() {
            val p = player ?: return
            // `DecoderCounters` se actualiza en el hilo de reproducción; sin `ensureUpdated()`
            // (sync bloqueante con ese hilo) los campos pueden leerse "congelados" desde el hilo
            // principal aunque el decoder siga avanzando de verdad -- sin esto, un tramo de
            // BUFFERING podía parecer "sin nuevas unidades" solo por no haberse sincronizado nunca
            // durante ese tramo, no porque el pipeline realmente se hubiera parado.
            val vc = runCatching { p.videoDecoderCounters?.also { it.ensureUpdated() } }.getOrNull()
            val ac = runCatching { p.audioDecoderCounters?.also { it.ensureUpdated() } }.getOrNull()
            IptvPerf.markFirstPositionOnce(p.currentPosition) // T13 (aprox, muestreo 500 ms)
            // AUDITORÍA "hasta 30s en cargar": vQueued vs vRendered distingue DÓNDE se atasca un
            // stall que YA tiene datos llegando (buffered creciendo) — si vQueued sigue subiendo
            // pero vRendered se queda plano, el decoder de vídeo recibe unidades y no las saca
            // (backpressure en el Surface/CCodec); si vQueued TAMBIÉN se congela, el extractor/
            // renderer no le está entregando nada (aguas arriba del decoder). aRendered/aQueued dan
            // la misma lectura para audio: si audio sigue avanzando mientras vídeo se congela, el
            // stall es específico de vídeo, no un corte de todo el pipeline.
            hdrTrace.mark(
                "tick",
                "state=${playbackStateName(p.playbackState)} playing=${p.isPlaying} playWhenReady=${p.playWhenReady} " +
                    "pos=${p.currentPosition}ms buffered=${p.bufferedPosition}ms dur=${p.duration}ms " +
                    "err=${p.playerError?.errorCodeName ?: "-"} reconnecting=$streamReconnecting " +
                    "vQueued=${vc?.queuedInputBufferCount ?: "?"} " +
                    "vRendered=${vc?.renderedOutputBufferCount ?: "?"} " +
                    "vDropped=${vc?.droppedBufferCount ?: "?"} " +
                    "vSkipped=${vc?.skippedOutputBufferCount ?: "?"} " +
                    "vMaxConsecDropped=${vc?.maxConsecutiveDroppedBufferCount ?: "?"} " +
                    "aQueued=${ac?.queuedInputBufferCount ?: "?"} " +
                    "aRendered=${ac?.renderedOutputBufferCount ?: "?"}"
            )
            checkStallThreadDump(
                isBuffering = p.playbackState == Player.STATE_BUFFERING && p.playWhenReady,
                bufferedAheadMs = p.bufferedPosition - p.currentPosition,
                vRendered = vc?.renderedOutputBufferCount ?: -1,
                aRendered = ac?.renderedOutputBufferCount ?: -1
            )
            if (++hdrTicks < HDR_TICK_MAX) hdrTickHandler.postDelayed(this, HDR_TICK_MS)
        }
    }

    /**
     * `STATE_ENDED`. Un canal **LIVE** nunca termina de verdad. Dos sabores:
     *
     *  1. **Vídeo finito servido como canal** (URL `.php`/sin extensión que devuelve un MP4/MKV
     *     seekable, con duración real). El usuario lo quiere **en bucle indefinido**. Detección:
     *     `player.duration` es un valor finito y positivo y el ítem es seekable → `seekTo(0)` +
     *     seguir reproduciendo. Sin reconexión: reusa el buffer y la conexión, sin corte visible.
     *  2. **MPEG-TS de directo con `Content-Length` finito** (un trozo de N segundos del proveedor).
     *     ExoPlayer entra en `STATE_ENDED` sin `onPlayerError` y se queda parado para siempre. Aquí
     *     `player.duration` es `TIME_UNSET` (lo ocultamos en [UnboundedLengthDataSource]). Solución:
     *     reconstruir al live edge, igual que un stall.
     *
     * En VOD/catch-up `STATE_ENDED` sí es un final legítimo -> se propaga como [PlaybackState.ENDED].
     */
    private fun onPlayerStateEnded() {
        val req = currentRequest
        val liveNonCatchup = req?.isLive == true && !req.isCatchup
        if (!liveNonCatchup || userStopped) {
            setState(PlaybackState.ENDED)
            return
        }
        if (streamReconnecting) return

        // Caso 1: vídeo finito servido como canal -> bucle sin reconexión.
        val p = player
        val durationMs = p?.duration ?: C.TIME_UNSET
        val seekable = p?.isCurrentMediaItemSeekable == true
        if (p != null && seekable && durationMs != C.TIME_UNSET && durationMs in 1 until LOOP_MAX_DURATION_MS) {
            TramaLog.d(WATCHDOG_TAG, "IPTV_LOOP: canal-vídeo finito (dur=${durationMs}ms) -> bucle (REPEAT_MODE_ONE + seekTo 0)")
            hdrTrace.mark("loop", "canal-vídeo finito dur=${durationMs}ms -> bucle")
            runCatching {
                // REPEAT_MODE_ONE hace que los siguientes finales sean automáticos y sin corte;
                // el seekTo(0) explícito cubre este final (ya estamos en STATE_ENDED).
                p.repeatMode = Player.REPEAT_MODE_ONE
                p.seekTo(0L)
                p.playWhenReady = true
            }
            mediaStartedAtMs = android.os.SystemClock.elapsedRealtime()
            streamStallWatchdog.reset()
            return
        }

        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastReportedErrorAtMs < ERROR_HANDOFF_WINDOW_MS) {
            // PlayerManager ya está reintentando por un error reciente: no duplicar.
            streamStallWatchdog.reset()
            return
        }
        TramaLog.d(
            WATCHDOG_TAG,
            "IPTV_RECONNECT: STATE_ENDED en live (stream finito del proveedor, sin onPlayerError) -> reconexión al live edge"
        )
        hdrTrace.mark("reconnect", "STATE_ENDED en live -> reconexión")
        reconnectSameChannel(triggeredBy = "STATE_ENDED_LIVE")
    }

    /** Passthrough para que el harness de depuración añada eventos (display) a la misma línea temporal. */
    fun markHdr(event: String, detail: String = "") = hdrTrace.mark(event, detail)

    @Volatile
    private var state: PlaybackState = PlaybackState.IDLE

    private val playerListener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            hdrTrace.mark("playerState", playbackStateName(playbackState))
            if (playbackState == Player.STATE_READY) IptvPerf.mark("ready") // T12 (1ª vez = arranque)
            when (playbackState) {
                Player.STATE_BUFFERING -> setState(PlaybackState.BUFFERING)
                Player.STATE_READY -> setState(readyState())
                Player.STATE_ENDED -> onPlayerStateEnded()
                Player.STATE_IDLE -> Unit // el estado ya lo fija stop()/hardStop()/reportError()
            }
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (player?.playbackState == Player.STATE_READY) {
                setState(readyState())
            }
        }

        // Detección/exposición de pistas de audio, vídeo y subtítulos (solo Media3).
        override fun onTracksChanged(tracks: Tracks) {
            subTrackDiag?.invoke( // SUB-3 DIAG temporal
                tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }
                    .flatMap { g -> (0 until g.length).map { g.getTrackFormat(it).sampleMimeType ?: "?" } }
                    .joinToString().ifEmpty { "(ninguna)" },
            )
            // avTracks primero (solo actualiza sus listas, no emite); subtitles.onTracks emite el
            // PlayerEvent.TracksChanged combinado (su `dispatch` lee avTracks.videoTracks/audioTracks).
            avTracks.onTracks(tracks)
            subtitles.onTracks(tracks)
        }

        override fun onCues(cueGroup: CueGroup) {
            subDelayDiag?.let { sink -> // SUB-3 DIAG temporal
                val pos = runCatching { player?.currentPosition ?: 0L }.getOrDefault(0L)
                sink(pos, subtitleDelayMs, cueGroup.presentationTimeUs / 1000L, cueGroup.cues.firstOrNull()?.text?.toString())
            }
            subtitles.onCues(cueGroup)
        }

        override fun onPlayerError(error: PlaybackException) {
            TramaLog.e(TAG, "ExoPlayer error [${error.errorCodeName}]", error)
            hdrTrace.mark("playerError", "${error.errorCodeName} (${error.errorCode})")
            // Patrón canónico Media3 para el desfase de la ventana live: NO es un fallo del
            // stream, solo hay que resincronizar al live edge y volver a preparar.
            if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
                val p = player
                if (p != null && !userStopped) {
                    TramaLog.d(TAG, "IPTV_RECONNECT: BEHIND_LIVE_WINDOW -> seekToDefaultPosition + prepare")
                    hdrTrace.mark("reconnect", "BEHIND_LIVE_WINDOW -> seekToDefault+prepare")
                    p.seekToDefaultPosition()
                    p.prepare()
                    return
                }
            }
            // HLS-DETECT: el canal (URL `.ts`/`.php`/sin extensión) respondía en realidad con un
            // playlist HLS -> la ruta progresiva no lo entiende (`UnrecognizedInputFormatException`
            // -> ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED). `IptvExtractorsFactory` ya marcó la URL
            // en [IptvHlsUrlRegistry]; se reconstruye el `MediaSource` (ahora `HlsMediaSource`) y se
            // vuelve a preparar sobre el mismo ExoPlayer. Una sola vez por stream (`hlsReprepareDone`).
            if (error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED &&
                !userStopped && !hlsReprepareDone
            ) {
                val req = currentRequest
                val url = currentUrl
                val p = player
                if (req != null && url != null && p != null && IptvHlsUrlRegistry.isHls(url)) {
                    hlsReprepareDone = true
                    TramaLog.d(TAG, "IPTV_RECONNECT: CONTAINER_UNSUPPORTED + canal HLS en runtime -> reconstruir como HlsMediaSource")
                    hdrTrace.mark("reconnect", "CONTAINER_UNSUPPORTED -> HlsMediaSource")
                    setState(PlaybackState.BUFFERING)
                    runCatching { p.stop() }
                    val wasPlayWhenReady = p.playWhenReady
                    runCatching {
                        p.setMediaSource(buildMediaSource(req, url), /* resetPosition = */ true)
                        p.prepare()
                        p.playWhenReady = wasPlayWhenReady
                    }.onFailure { TramaLog.e(TAG, "IPTV_RECONNECT: re-prepare HLS falló", it) }
                    IptvPerf.mark("recovery_prepare", "reason=CONTAINER_UNSUPPORTED")
                    mediaStartedAtMs = android.os.SystemClock.elapsedRealtime()
                    return
                }
            }
            // HLS-DETECT(inv): el canal (URL `.m3u8`) se enrutó como HLS pero el servidor, tras las
            // redirecciones del reseller, devolvió algo que NO es un playlist (MPEG-TS crudo, HTML de
            // error, cuerpo sin `#EXTM3U`) -> `HlsPlaylistParser` lanza `ParserException`
            // (`ERROR_CODE_PARSING_MANIFEST_MALFORMED`). Se marca la URL en [IptvNonHlsUrlRegistry] y
            // se reconstruye el `MediaSource` por la ruta progresiva (`IptvExtractorsFactory` elige el
            // extractor por el contenido real). Una sola vez por stream (`progressiveReprepareDone`).
            if (error.errorCode == PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED &&
                !userStopped && !progressiveReprepareDone
            ) {
                val req = currentRequest
                val url = currentUrl
                val p = player
                if (req != null && url != null && p != null && !IptvNonHlsUrlRegistry.isForcedProgressive(url)) {
                    progressiveReprepareDone = true
                    IptvNonHlsUrlRegistry.mark(url)
                    TramaLog.d(TAG, "IPTV_RECONNECT: MANIFEST_MALFORMED en .m3u8 -> reconstruir como fuente progresiva")
                    hdrTrace.mark("reconnect", "MANIFEST_MALFORMED -> ProgressiveMediaSource")
                    setState(PlaybackState.BUFFERING)
                    runCatching { p.stop() }
                    val wasPlayWhenReady = p.playWhenReady
                    runCatching {
                        p.setMediaSource(buildMediaSource(req, url), /* resetPosition = */ true)
                        p.prepare()
                        p.playWhenReady = wasPlayWhenReady
                    }.onFailure { TramaLog.e(TAG, "IPTV_RECONNECT: re-prepare progresivo falló", it) }
                    IptvPerf.mark("recovery_prepare", "reason=MANIFEST_MALFORMED")
                    mediaStartedAtMs = android.os.SystemClock.elapsedRealtime()
                    return
                }
            }
            // VOD / GRABACIÓN (2026-10-03): error de fuente o de contenedor. Caso real (logcat
            // 19:51): `.mp4` que era MKV de 11,5 GB; el servidor respondió bien a todo, pero el
            // ÍNDICE del fichero (Cues) estaba truncado/relleno de ceros y `MatroskaExtractor` lanzó
            // `IllegalStateException: No valid varint length mask found` -> `UnexpectedLoaderException`
            // -> fatal SIN reintento del Loader. Repetir igual volvía a fallar igual. FFmpeg/VLC
            // ignoran el índice roto y reproducen. Aquí se imita: UNA re-preparación en MODO
            // TOLERANTE (`lenientContainer`: MKV sin salto al índice; ver IptvExtractorsFactory),
            // partiendo de la misma posición si el contenedor aún permite buscar. Nunca en
            // directo/catch-up (ahí ya existe la reconexión del motor).
            if (!userStopped && !vodReprepareDone &&
                (error.errorCode == PlaybackException.ERROR_CODE_IO_UNSPECIFIED ||
                    error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED ||
                    error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED)
            ) {
                val req = currentRequest
                val url = currentUrl
                val p = player
                if (req != null && url != null && p != null && !req.isLive && !req.isCatchup) {
                    vodReprepareDone = true
                    val resumeMs = runCatching { p.currentPosition }.getOrDefault(0L).coerceAtLeast(0L)
                    TramaLog.d(TAG, "IPTV_RECONNECT: ${error.errorCodeName} en VOD/grabación -> re-prepare único en MODO TOLERANTE desde pos=${resumeMs}ms")
                    hdrTrace.mark("reconnect", "${error.errorCodeName} (VOD) -> re-prepare lenient pos=${resumeMs}ms")
                    setState(PlaybackState.BUFFERING)
                    runCatching { p.stop() }
                    val wasPlayWhenReady = p.playWhenReady
                    runCatching {
                        p.setMediaSource(
                            buildMediaSource(req, url, lenientContainer = true),
                            /* startPositionMs = */ resumeMs,
                        )
                        p.prepare()
                        p.playWhenReady = wasPlayWhenReady
                    }.onFailure { TramaLog.e(TAG, "IPTV_RECONNECT: re-prepare VOD tolerante falló", it) }
                    IptvPerf.mark("recovery_prepare", "reason=VOD_SOURCE_ERROR_LENIENT code=${error.errorCodeName} posMs=$resumeMs")
                    mediaStartedAtMs = android.os.SystemClock.elapsedRealtime()
                    return
                }
            }
            // Zapping rápido: al reinicializar el códec de vídeo (cambio de resolución/perfil entre
            // canales) un `CCodec` se libera de forma asíncrona y su conexión a la BufferQueue de la
            // SurfaceView persiste. Tras ~1-2 fugas, el códec nuevo falla el `configure()`
            // (`BufferQueueProducer: connect: already connected (cur=2 ...)` ->
            // `IllegalArgumentException` -> ERROR_CODE_DECODER_INIT_FAILED con `format_supported=YES`
            // en canales que funcionan). Escalado (guardas de una vez por stream):
            //   1. Recrear la SurfaceView (UI) -> BufferQueue limpia. Lo único 100% fiable, = "salir
            //      y volver a entrar". Recarga el canal sola al re-adjuntar.
            //   2. Si persiste: recrear el ExoPlayer entero (raza o hipo transitorio del códec).
            //   3. Si aún persiste: ceder el error (posible incompatibilidad real).
            if (error.errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED && !userStopped) {
                val req = currentRequest
                val url = currentUrl
                if (req != null && url != null && !surfaceRecreateRequested) {
                    // 1er intento: la causa casi siempre es la BufferQueue de la SurfaceView
                    // envenenada por códecs huérfanos (`connect: already connected cur=2`) de zaps
                    // anteriores. Esas conexiones son de la SurfaceView, no del ExoPlayer, así que
                    // recrear el player NO basta (verificado en dispositivo) — solo destruir la vista.
                    // Se pide a la UI que la recree; al re-adjuntar la nueva, `attachVideoOutput`
                    // recarga el canal (ver awaitingSurfaceRecreate). Es lo que hace "salir y volver
                    // a entrar", que el usuario confirma que siempre funciona.
                    surfaceRecreateRequested = true
                    awaitingSurfaceRecreate = true
                    TramaLog.d(TAG, "IPTV_RECONNECT: DECODER_INIT_FAILED -> pedir a la UI recrear la SurfaceView")
                    hdrTrace.mark("reconnect", "DECODER_INIT_FAILED -> RecreateVideoOutput")
                    setState(PlaybackState.BUFFERING)
                    dispatch(PlayerEvent.RecreateVideoOutput)
                    return
                }
                if (req != null && url != null && !decoderInitRetryDone) {
                    decoderInitRetryDone = true
                    // 2º intento: recrear la SurfaceView no bastó (raza, o era un hipo transitorio
                    // del códec). Recrear el ExoPlayer entero: cierra TODOS los códecs, la conexión
                    // de la Surface y las HTTP. `release()` limpia sus listeners; el player queda
                    // muerto y no emite más callbacks. NO marca userStopped.
                    TramaLog.d(TAG, "IPTV_RECONNECT: DECODER_INIT_FAILED persiste -> recrear ExoPlayer + recargar canal")
                    hdrTrace.mark("reconnect", "DECODER_INIT_FAILED persiste -> recreatePlayer reload diferido ${DECODER_INIT_RETRY_DELAY_MS}ms")
                    setState(PlaybackState.BUFFERING)
                    runCatching { player?.release() }
                    player = null
                    watchdogHandler.postDelayed({
                        if (userStopped || currentUrl != url) return@postDelayed
                        val exo = ensurePlayer() // player nuevo, reengancha pendingSurfaceView/TextureView
                        runCatching {
                            exo.setMediaSource(buildMediaSource(req, url), /* resetPosition = */ true)
                            exo.prepare()
                            exo.playWhenReady = true
                        }.onFailure { TramaLog.e(TAG, "IPTV_RECONNECT: recreate tras DECODER_INIT_FAILED falló", it) }
                        IptvPerf.mark("recovery_prepare", "reason=DECODER_INIT_FAILED")
                        mediaStartedAtMs = android.os.SystemClock.elapsedRealtime()
                    }, DECODER_INIT_RETRY_DELAY_MS)
                    return
                }
            }
            reportError(error)
        }

        override fun onRenderedFirstFrame() {
            hdrTrace.mark("firstFrameRendered")
            IptvPerf.mark("first_frame") // T11
            videoFirstFrameRendered = true
            dispatch(PlayerEvent.FirstFrameRendered)
            dispatch(PlayerEvent.VideoOutput(1))
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            val hasVideo = videoSize.width > 0 && videoSize.height > 0
            hdrTrace.mark("videoSize", "${videoSize.width}x${videoSize.height} par=${videoSize.pixelWidthHeightRatio}")
            // V-6: relación de aspecto REAL del contenido (incluye el pixel aspect ratio). Se
            // aplica a la AspectRatioFrameLayout que envuelve la SurfaceView -> no hay estiramiento.
            lastVideoAspectRatio = if (hasVideo) {
                videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height
            } else 0f
            applyAspectRatio()
            dispatch(PlayerEvent.VideoOutput(if (hasVideo) 1 else 0))
        }
    }

    /**
     * Diagnóstico. Muestra qué decoder concreto usa ExoPlayer para audio y vídeo (prueba de si
     * `IptvDecoderPolicy` surtió efecto: `ffmpeg…-eac3` vs `c2.dolby.eac3.decoder`;
     * `c2.android.avc.decoder` (SW) vs `c2.google.avc.decoder` (HW)), y (V-1) el bloque
     * `IPTV_VIDEO` con codec/profile/level/color/HDR. **Solo observa: no cambia la reproducción.**
     */
    private val analyticsListener = object : AnalyticsListener {
        override fun onAudioInputFormatChanged(
            eventTime: AnalyticsListener.EventTime,
            format: Format,
            decoderReuseEvaluation: DecoderReuseEvaluation?
        ) {
            TramaLog.d(
                TAG,
                "IPTV_DECODER_POLICY: audio format ${format.sampleMimeType} " +
                    "ch=${format.channelCount} sr=${format.sampleRate}"
            )
        }

        override fun onVideoInputFormatChanged(
            eventTime: AnalyticsListener.EventTime,
            format: Format,
            decoderReuseEvaluation: DecoderReuseEvaluation?
        ) {
            lastVideoFormat = format
            hdrTrace.mark(
                "videoInputFormat",
                "mime=${format.sampleMimeType} ${format.width}x${format.height} " +
                    "color=${format.colorInfo?.let { "sp${it.colorSpace}/tr${it.colorTransfer}/rg${it.colorRange}/luma${it.lumaBitdepth}" } ?: "null"} " +
                    "reuse=${decoderReuseEvaluation?.result}"
            )
            // T9 (aprox): el extractor ya entregó el Format de vídeo -> hubo PAT/PMT + 1er sample.
            IptvPerf.markFirstSampleOnce("mime=${format.sampleMimeType} ${format.width}x${format.height}")
            logVideoDiagnostics()
        }

        override fun onDroppedVideoFrames(
            eventTime: AnalyticsListener.EventTime,
            droppedFrames: Int,
            elapsedMs: Long
        ) {
            hdrTrace.mark("droppedVideoFrames", "+$droppedFrames en ${elapsedMs}ms")
        }

        override fun onVideoCodecError(eventTime: AnalyticsListener.EventTime, videoCodecError: Exception) {
            videoCodecErrorCount++
            hdrTrace.mark("videoCodecError", videoCodecError.message ?: videoCodecError.javaClass.simpleName)
        }

        override fun onAudioDecoderInitialized(
            eventTime: AnalyticsListener.EventTime,
            decoderName: String,
            initializedTimestampMs: Long,
            initializationDurationMs: Long
        ) {
            TramaLog.d(TAG, "IPTV_DECODER_POLICY: audio decoder name=$decoderName ${decoderKind(decoderName)}")
            // INSTRUMENTACIÓN TEMPORAL (tag PLAYBACK_URL): decoder de audio real para esta URL.
            TramaLog.d(
                "PLAYBACK_URL",
                "[PLAYBACK_URL] stage=DECODER kind=audio decoder=$decoderName " +
                    "type=${if (currentRequest?.isCatchup == true) "CATCHUP" else "LIVE"} url=${currentUrl ?: "-"}"
            )
        }

        override fun onVideoDecoderInitialized(
            eventTime: AnalyticsListener.EventTime,
            decoderName: String,
            initializedTimestampMs: Long,
            initializationDurationMs: Long
        ) {
            TramaLog.d(TAG, "IPTV_DECODER_POLICY: video decoder name=$decoderName ${decoderKind(decoderName)}")
            // INSTRUMENTACIÓN TEMPORAL (tag PLAYBACK_URL): decoder de vídeo real para esta URL.
            TramaLog.d(
                "PLAYBACK_URL",
                "[PLAYBACK_URL] stage=DECODER kind=video decoder=$decoderName ${decoderKind(decoderName)} " +
                    "type=${if (currentRequest?.isCatchup == true) "CATCHUP" else "LIVE"} url=${currentUrl ?: "-"}"
            )
            lastVideoDecoderName = decoderName
            videoDecoderIsHardware = isHardwareVideoDecoder(decoderName)
            hdrTrace.mark("videoDecoderInit", "$decoderName initDur=${initializationDurationMs}ms")
            IptvPerf.mark("decoder_init", "decoder=$decoderName initDur=${initializationDurationMs}ms") // T10
            logVideoDiagnostics()
            if (decoderName.startsWith("ffmpeg")) logFfmpegVideoDecoderBlock(decoderName)
        }

        override fun onAudioCodecError(
            eventTime: AnalyticsListener.EventTime,
            audioCodecError: Exception
        ) {
            TramaLog.e(TAG, "IPTV_DECODER_POLICY: audio codec error", audioCodecError)
        }

        override fun onAudioSinkError(
            eventTime: AnalyticsListener.EventTime,
            audioSinkError: Exception
        ) {
            TramaLog.e(TAG, "IPTV_DECODER_POLICY: audio sink error", audioSinkError)
        }

        // AUDITORÍA "hasta 30s en cargar": el AudioSink se quedó sin buffers que reproducir
        // durante [elapsedSinceLastFeedMs] — evidencia directa de que el pipeline (arriba del
        // audio track) dejó de alimentar, útil para distinguir un stall real de decoder/pipeline
        // de uno solo aparente por cómo se lee `pos`/`buffered` en los ticks.
        override fun onAudioUnderrun(
            eventTime: AnalyticsListener.EventTime,
            bufferSize: Int,
            bufferSizeMs: Long,
            elapsedSinceLastFeedMs: Long
        ) {
            hdrTrace.mark(
                "audioUnderrun",
                "bufferSizeMs=$bufferSizeMs elapsedSinceLastFeedMs=${elapsedSinceLastFeedMs}ms"
            )
        }

        // AUDITORÍA 2026-09-13: nivel Loader/MediaPeriod de Media3, por ENCIMA del DataSource
        // (IptvHttpDataSource/UnboundedLengthDataSource). Antes invisible: aquí se ven los
        // reintentos internos que decide IptvLoadErrorHandlingPolicy (onLoadError sin escalar a
        // onPlayerError) y cuánto tarda cada carga real, que es donde sospechamos se van los ~30 s
        // de algunos canales que "no cargan" en Media3. Solo observa, no cambia comportamiento.
        override fun onLoadStarted(
            eventTime: AnalyticsListener.EventTime,
            loadEventInfo: LoadEventInfo,
            mediaLoadData: MediaLoadData
        ) {
            IptvPerf.mark(
                "load_started",
                "dataType=${dataTypeName(mediaLoadData.dataType)} uri=${anonymizeUrl(loadEventInfo.uri.toString())}"
            )
        }

        override fun onLoadCompleted(
            eventTime: AnalyticsListener.EventTime,
            loadEventInfo: LoadEventInfo,
            mediaLoadData: MediaLoadData
        ) {
            IptvPerf.mark(
                "load_completed",
                "dataType=${dataTypeName(mediaLoadData.dataType)} bytes=${loadEventInfo.bytesLoaded} " +
                    "durMs=${loadEventInfo.loadDurationMs}"
            )
        }

        override fun onLoadCanceled(
            eventTime: AnalyticsListener.EventTime,
            loadEventInfo: LoadEventInfo,
            mediaLoadData: MediaLoadData
        ) {
            IptvPerf.mark(
                "load_canceled",
                "dataType=${dataTypeName(mediaLoadData.dataType)} bytes=${loadEventInfo.bytesLoaded} " +
                    "durMs=${loadEventInfo.loadDurationMs}"
            )
        }

        override fun onLoadError(
            eventTime: AnalyticsListener.EventTime,
            loadEventInfo: LoadEventInfo,
            mediaLoadData: MediaLoadData,
            error: java.io.IOException,
            wasCanceled: Boolean
        ) {
            IptvPerf.mark(
                "load_error",
                "dataType=${dataTypeName(mediaLoadData.dataType)} bytes=${loadEventInfo.bytesLoaded} " +
                    "durMs=${loadEventInfo.loadDurationMs} wasCanceled=$wasCanceled " +
                    "ex=${error.javaClass.simpleName} msg=${error.message}"
            )
        }
    }

    private fun dataTypeName(dataType: Int): String = when (dataType) {
        C.DATA_TYPE_MANIFEST -> "MANIFEST"
        C.DATA_TYPE_MEDIA -> "MEDIA"
        C.DATA_TYPE_MEDIA_INITIALIZATION -> "MEDIA_INIT"
        C.DATA_TYPE_DRM -> "DRM"
        C.DATA_TYPE_TIME_SYNCHRONIZATION -> "TIME_SYNC"
        C.DATA_TYPE_AD -> "AD"
        else -> "UNKNOWN($dataType)"
    }

    // --- Superficie de vídeo -------------------------------------------------------------------
    // FASE 3: métodos SOLO en IptvPlaybackEngine, NO en el contrato PlayerEngine. La elección
    // SurfaceView vs TextureView la hace el harness según el ajuste existente
    // AppConfig.videoRenderEngine; aquí se recibe la vista ya elegida. Sin selector nuevo, sin
    // abstracción paralela. VlcEngine sigue con su vía propia (VLCVideoLayout), intacta.

    fun attachVideoOutput(surfaceView: SurfaceView) {
        val isLightRecovery = awaitingLightSurfaceRefresh
        if (isLightRecovery) {
            awaitingLightSurfaceRefresh = false
            TramaLog.w(
                WATCHDOG_TAG,
                "IPTV_LIGHT_RECOVERY: nueva SurfaceView disponible (surfaceNew=${System.identityHashCode(surfaceView)}) " +
                    "-> setVideoSurfaceView() sobre el mismo ExoPlayer"
            )
        }
        detachVideoOutput()
        pendingSurfaceView = surfaceView
        player?.setVideoSurfaceView(surfaceView)
        if (isLightRecovery) {
            val p = player
            TramaLog.w(
                WATCHDOG_TAG,
                "IPTV_LIGHT_RECOVERY: setVideoSurfaceView() ejecutado. player=${if (p != null) "vivo (sin release)" else "NULL"} " +
                    "exoState=${p?.let { playbackStateName(it.playbackState) } ?: "-"} posInmediata=${p?.currentPosition ?: -1}ms"
            )
            IptvPerf.mark("light_surface_recovery_swapped", "posMs=${p?.currentPosition ?: -1}")
            scheduleLightSurfaceRecoveryResultCheck()
        }
        if (awaitingSurfaceRecreate) {
            awaitingSurfaceRecreate = false
            reloadCurrentMediaOnFreshSurface()
        }
    }

    /**
     * La UI acaba de recrear su `SurfaceView` (tras [PlayerEvent.RecreateVideoOutput]) y esta es
     * la nueva, con una `BufferQueue` limpia. Se libera el `ExoPlayer` viejo (atado a la Surface
     * destruida) y se recarga el canal actual sobre el player nuevo. `surfaceRecreateRequested`
     * queda en `true`: si aun así vuelve a fallar el códec, [onPlayerError] cede el error a
     * PlayerManager en vez de pedir otra recreación (evita el bucle).
     */
    private fun reloadCurrentMediaOnFreshSurface() {
        val req = currentRequest ?: return
        val url = currentUrl ?: return
        if (userStopped) return
        TramaLog.d(TAG, "IPTV_RECONNECT: SurfaceView nueva adjuntada -> recrear ExoPlayer + recargar canal")
        hdrTrace.mark("reconnect", "SurfaceView recreada -> reload")
        setState(PlaybackState.BUFFERING)
        runCatching { player?.release() }
        player = null
        videoFirstFrameRendered = false
        videoWatchdog.reset()
        streamStallWatchdog.reset()
        val exo = ensurePlayer() // reengancha pendingSurfaceView (la nueva)
        runCatching {
            exo.setMediaSource(buildMediaSource(req, url), /* resetPosition = */ true)
            exo.prepare()
            exo.playWhenReady = true
        }.onFailure { TramaLog.e(TAG, "IPTV_RECONNECT: reload tras recrear SurfaceView falló", it) }
        IptvPerf.mark("recovery_prepare", "reason=SURFACE_RECREATED")
        mediaStartedAtMs = android.os.SystemClock.elapsedRealtime()
        startHdrTicker()
        startVideoWatchdog()
    }

    fun attachVideoOutput(textureView: TextureView) {
        detachVideoOutput()
        pendingTextureView = textureView
        player?.setVideoTextureView(textureView)
    }

    fun detachVideoOutput() {
        player?.clearVideoSurface()
        pendingSurfaceView = null
        pendingTextureView = null
    }

    // --- V-6: integración con PlayerManager / reproductores reales ---------------------------
    // La UI (PlayerActivity / VodPlayerActivity) habla con PlayerManager, no con el motor. Estos
    // overrides del contrato PlayerEngine delegan en attachVideoOutput/detachVideoOutput de arriba.

    override val usesVlcVideoLayout: Boolean get() = false

    override fun attachVideoSurface(surfaceView: SurfaceView) {
        attachVideoOutput(surfaceView)
        applyAspectRatio() // re-aplica el modo ya fijado por AspectRatioController.init
    }

    override fun detachVideoSurface() = detachVideoOutput()

    // --- V-6: relación de aspecto -----------------------------------------------------------
    // Reutiliza el enum AspectRatioMode y el AspectRatioController existentes: la UI llama a
    // PlayerManager.aspectRatio.setMode() -> engine.setAspectRatio(). Aquí se traduce a la
    // AspectRatioFrameLayout (media3-ui) que envuelve la SurfaceView, SIN tocar el pipeline de
    // decodificación. Semántica alineada con VlcEngine.setAspectRatio (no distorsiona; FIT_16_9/
    // FIT_4_3 fuerzan la DAR igual que `MediaPlayer.aspectRatio = "16:9"/"4:3"`).

    @Volatile private var aspectMode: AspectRatioMode = AspectRatioMode.ORIGINAL
    /** width * pixelAspectRatio / height del último frame; 0 si aún no hay vídeo. */
    private var lastVideoAspectRatio: Float = 0f

    private fun aspectFrame(): AspectRatioFrameLayout? =
        pendingSurfaceView?.parent as? AspectRatioFrameLayout

    private fun applyAspectRatio() {
        val frame = aspectFrame() ?: return
        val runnable = Runnable {
            val forced: Float? = when (aspectMode) {
                AspectRatioMode.FIT_16_9 -> 16f / 9f
                AspectRatioMode.FIT_4_3 -> 4f / 3f
                else -> null
            }
            val resize = when (aspectMode) {
                // ORIGINAL / FILL / STRETCH: LibVLC hace aspectRatio=null, scale=0 -> ajuste a la
                // DAR del contenido sin recorte ni deformación. Equivale a RESIZE_MODE_FIT.
                AspectRatioMode.ORIGINAL,
                AspectRatioMode.FILL,
                AspectRatioMode.STRETCH,
                AspectRatioMode.FIT_16_9,
                AspectRatioMode.FIT_4_3 -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                // ZOOM / CROP: rellena preservando la DAR y recorta el sobrante (sin estirar).
                AspectRatioMode.ZOOM,
                AspectRatioMode.CROP -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            }
            val ratio = forced ?: lastVideoAspectRatio
            frame.resizeMode = resize
            if (ratio > 0f) frame.setAspectRatio(ratio)
        }
        if (Looper.myLooper() == Looper.getMainLooper()) runnable.run()
        else frame.post(runnable)
    }

    // --- Ciclo de vida ----------------------------------------------------------------------

    /**
     * Precalienta, SIN tocar el canal/panel IPTV real, los costes de inicialización "de proceso"
     * de este motor que antes se pagaban dentro de la PRIMERA reproducción de la sesión (a
     * diferencia de LibVLC, que ya se precalienta -- ver
     * [com.trama.trama.player.vlc.VlcEngine.warmup]):
     *  - CAMBIO 2 (auditoría "atasco en frío", 2026-09-15): construcción del `ExoPlayer`
     *    ([ensurePlayer]) aquí, EN EL HILO LLAMADOR (debe ser el principal: `ensurePlayer()` fija
     *    `setLooper(Looper.getMainLooper())`), en vez de dejarlo para la primera llamada real
     *    dentro del camino crítico de reproducción. `ensurePlayer()` ya es idempotente
     *    (`player?.let { return it }`), así que esto NO crea una segunda instancia: el primer
     *    play() posterior (onResume -> PlayerManager.resume() -> engine.play()) reutiliza
     *    exactamente este mismo ExoPlayer. No cambia el comportamiento de reproducción: mismos
     *    parámetros, mismo BufferPolicy, mismo manejo de release()/recreación por cambio de modo
     *    de buffer (ver setMedia).
     *  - Detección de plataforma TLS de OkHttp (`Platform.get()`, reflexión sobre
     *    Conscrypt/BoringSSL) -- primer acceso a los `OkHttpClient` de [IptvHttpDataSource].
     *  - Carga de la librería nativa de FFmpeg (`dlopen` de `libffmpegJNI.so`, compartida por los
     *    decoders de audio y vídeo) vía `FfmpegLibrary.isAvailable()`.
     *  - Bootstrap real de TLS ([warmUpTls]): construir un `OkHttpClient` NO ejecuta ningún
     *    handshake por sí solo -- eso solo ocurre en la PRIMERA conexión HTTPS real del proceso,
     *    que es justo la que el usuario está esperando. Un log con desglose (`IptvPerf`) mostró
     *    ~1.3s solo en `http_tls_start`→`http_tls_end` en la primera reproducción; ese coste es
     *    del proveedor TLS de Android (Conscrypt/trust store), no del servidor IPTV en concreto,
     *    así que se puede adelantar con un handshake de mentira contra un host neutral. Esto sigue
     *    yendo en background: no bloquea al hilo principal ni depende de `ensurePlayer()`.
     * Todo es coste de UNA SOLA VEZ por proceso (no por canal) -- de ahí que solo la primera
     * reproducción de la sesión sea notablemente más lenta que las siguientes con Media3. El
     * handshake de TLS va contra un host ajeno, nunca contra la URL del canal -- el panel limita a
     * 1 conexión/cuenta y esto no debe contar como una segunda.
     */
    override fun warmup(url: String) {
        if (warmedUp) return
        warmedUp = true
        val startMs = android.os.SystemClock.elapsedRealtime()
        runCatching { ensurePlayer() }
            .onFailure { TramaLog.w(TAG, "warmup: fallo al pre-construir ExoPlayer: ${it.message}") }
        TramaLog.d(TAG, "IPTV_WARMUP: ensurePlayer() tookMs=${android.os.SystemClock.elapsedRealtime() - startMs}")
        Thread({
            runCatching { IptvHttpDataSource.warmUp() }
            runCatching { FfmpegLibrary.isAvailable() }
            runCatching { warmUpTls() }
        }, "IptvEngineWarmup").start()
    }

    /**
     * Handshake TLS real (no solo construir el `OkHttpClient`) contra un host neutral de Google ya
     * usado por el propio Android para su detección de conectividad (ligero, siempre disponible,
     * no pertenece a ningún panel IPTV) -- fuerza la inicialización del proveedor TLS/trust store
     * del proceso (Conscrypt) antes de que el usuario pulse reproducir. Timeouts cortos y
     * `runCatching` en el llamador: si falla o no hay red, simplemente no se precalienta nada, sin
     * afectar a la reproducción real.
     */
    private fun warmUpTls() {
        val connection = java.net.URL("https://clients3.google.com/generate_204")
            .openConnection() as javax.net.ssl.HttpsURLConnection
        connection.connectTimeout = 3_000
        connection.readTimeout = 3_000
        try {
            connection.connect()
            com.trama.trama.core.net.NetTrace.note("warmup-tls", "https://clients3.google.com/generate_204", "solo handshake")
        } finally {
            connection.disconnect()
        }
    }

    override fun prepareMediaInBackground(request: MediaRequest) {
        // Fase posterior: pre-preparar un MediaSource sin reproducir.
    }

    override fun setMedia(request: MediaRequest, url: String) {
        // Un cambio de canal / reintento externo (PlayerManager) NO es un stop del usuario:
        // la reproducción sí debe seguir vigilándose. Pero un player ya vivo puede tener una
        // conexión HTTP colgada (panel IPTV = 1 conexión/línea) -> stop() explícito antes de
        // reconstruir la libera. resetPosition=true en una fuente live progresiva nueva arranca
        // en el borde en vivo, así que no hace falta seek para "volver al live".
        // El panel IPTV limita a 1 conexión/cuenta. Un player ya vivo devuelve su socket al pool en
        // keep-alive: hasta que ese socket muera, el panel sigue contando la plaza como ocupada y la
        // siguiente petición se cuelga en silencio (BUFFERING infinito, 0 bytes). Hay que cerrarlo
        // de verdad (`evictConnections`) ANTES de la nueva petición en dos casos:
        //   1. Reintento del MISMO stream de directo (PlayerManager / reconexión interna).
        //   2. Cruce directo <-> catch-up en el mismo canal: el socket chunked del directo seguía
        //      vivo y ahogaba la petición del timeshift (y viceversa al volver al directo).
        //   3. CUALQUIER apertura de catch-up/VOD: el pool de OkHttp ([IptvHttpDataSource] es un
        //      `object` de proceso) sobrevive al release del ExoPlayer, así que un socket de directo
        //      de una reproducción anterior puede seguir ocupando la única plaza de la cuenta aunque
        //      este motor sea nuevo (`prevUrl == null`). Catch-up/VOD no es crítico de zapping, así
        //      que aquí siempre se cierra el pool y se difiere el prepare.
        //   4. **Zapping directo -> directo**: `exo.stop()` devuelve el socket del canal anterior al
        //      pool en keep-alive; el panel lo sigue contando y el canal nuevo recibe
        //      `HttpDataSourceException` (407/502). Antes se dejaba al auto-reintento (4-14 s de
        //      BUFFERING, y a veces había que salir y volver a entrar). Ahora se cierra el pool y se
        //      difiere el prepare igual que el catch-up, para que el panel libere la plaza primero.
        IptvPerf.begin(url) // V-6.x FASE 2A: T0 = zap solicitado (SOLO log)
        com.trama.trama.core.net.NetTrace.beginChannel("Media3", request.title, url)
        val prevRequest = currentRequest
        val prevUrl = currentUrl
        val sameLiveRetry = prevUrl == url && request.isLive
        val liveZap = prevUrl != null && prevUrl != url && request.isLive
        val crossesCatchupBoundary = prevUrl != null && prevRequest?.isCatchup != request.isCatchup
        val nonLiveOpen = !request.isLive
        val needsHardConnectionClose = sameLiveRetry || liveZap || crossesCatchupBoundary || nonLiveOpen
        // TODO cambio de canal hace `exo.stop()` antes de reconstruir. Se probó un camino "en
        // caliente" (zap directo->directo reusando el mismo ExoPlayer/Surface sin `stop()`) para
        // suavizar el corte visual, pero la auditoría de zapping en Google TV lo descartó: sin
        // `stop()`, el `MediaCodecVideoRenderer` conserva el reloj/offset del canal anterior y los
        // TS de directo tienen PTS/PCR independientes -> los frames del canal nuevo caen "fuera de
        // ventana" y el renderer los descarta todos (`reuse=2`, buffer a tope al instante,
        // `rendered` congelado, `dropped` disparado, en HW MTK además "Discard frames from previous
        // generation"). Canales buenos (Movistar+) se congelaban según el canal previo. Además el
        // canal anterior sin `stop()` mantenía su socket -> cascada de 403 por el límite de 1
        // conexión del panel. Prioridad = robustez de zapping sobre el suavizado.
        val deferRebuild = liveZap || crossesCatchupBoundary || nonLiveOpen
        userStopped = false
        streamReconnecting = false
        streamReconnectAttempts = 0
        lastReportedErrorAtMs = 0L
        lastReconnectAtMs = 0L
        currentRequest = request
        currentUrl = url
        if (prevUrl != url) {
            IptvVodUrlPin.reset() // medio nuevo: la 1ª resolución del VOD vuelve a partir de la URL original
            subtitles.onNewMedia() // SUB-1: preferencia de subtítulos del canal nuevo
            avTracks.onNewMedia()  // reset de listas audio/vídeo
            loadDelayPrefs(url)    // SUB-2: audio/subtitle delay del canal nuevo
        }
        lastVideoFormat = null
        lastVideoDecoderName = null
        videoDiagnostics.reset()
        resetVideoWatchdogState()
        streamStallWatchdog.reset()
        mediaStartedAtMs = android.os.SystemClock.elapsedRealtime()
        seekingUntilMs = 0L
        decoderBlocklist.clear()
        hdrTrace.reset()
        hdrTrace.mark(
            "setMedia",
            "ch=${url.substringAfterLast('/')} live=${request.isLive} catchup=${request.isCatchup} " +
                "startPos=${request.startPositionMs}ms url=${anonymizeUrl(url)}"
        )
        startHdrTicker()
        startVideoWatchdog()
        // Log de selección/inicialización (una línea por apertura de canal, NO por frame): permite
        // verificar que la elección de UI (motor + modo) corresponde con el decoder realmente usado.
        run {
            val res = engineResolution()
            TramaLog.d(
                TAG,
                "${res.logLine()} ffmpegVideoAllowed=${allowCustomFfmpegVideo()} " +
                    "preference=${effectiveVideoDecoderPreference()} " +
                    "harnessOverride=${harnessDecoderOverride ?: "-"}"
            )
        }
        // V-6.x FASE 2D: solo zap directo->directo del usuario (catch-up va por vodClient, no tiene
        // Call en liveClient; el cruce catch-up<->live tampoco).
        val isLiveChannelZap = liveZap && prevRequest?.isCatchup != true
        if (isLiveChannelZap) IptvPerf.conn("zap_start")
        // El ajuste de Buffer (`playbackBufferMode`) se traduce en el `DefaultLoadControl`, que
        // ExoPlayer fija al construir el player y no se puede mutar después. Si el usuario ha
        // cambiado el modo desde que se creó el player vivo, se recrea para que la nueva política
        // surta efecto ya en esta apertura de canal — nunca se queda un player con el LoadControl
        // de un modo antiguo mientras Ajustes/BufferPolicy ya dicen otra cosa.
        val desiredBufferMode = configProvider().playbackBufferMode
        if (player != null && playerBuiltForBufferMode != null && playerBuiltForBufferMode != desiredBufferMode) {
            TramaLog.d(TAG, "PLAYBACK_BUFFER_POLICY: modo cambiado $playerBuiltForBufferMode -> $desiredBufferMode -> recreo ExoPlayer")
            runCatching { player?.release() }
            player = null
            videoWatchdog.reset()
            streamStallWatchdog.reset()
        }
        val exo = ensurePlayer()
        // `stop()` SIEMPRE antes de reconstruir: deshabilita los renderers (resetea reloj/offset
        // del vídeo, evita el reuse de códec entre streams) y cancela el `Loader` del canal
        // anterior (cierra su lectura HTTP -> libera antes la plaza de conexión del panel).
        runCatching { exo.stop() }
        IptvPerf.mark("stop") // T1
        if (isLiveChannelZap) {
            IptvPerf.conn("stop_requested")
            // FASE 2D: cierre determinista de la Call de directo anterior ANTES de evict + prepare.
            // Solo corta de verdad si IptvHttpDataSource.experimentCancelActiveLive (A/B); si no,
            // registra si Media3 ya la cerró por su cuenta.
            IptvHttpDataSource.cancelActiveLiveRequest("live_zap")
        }
        // Nuevo canal: quitar el bucle de un posible canal-vídeo anterior (ver onPlayerStateEnded).
        runCatching { exo.repeatMode = Player.REPEAT_MODE_OFF }
        setState(PlaybackState.OPENING)

        val buildAndPrepare = {
            runCatching {
                if (isLiveChannelZap) IptvPerf.conn("prepare_new_channel")
                val source = buildMediaSource(request, url)
                exo.setMediaSource(source, /* resetPosition = */ true)
                exo.prepare()
                IptvPerf.mark("prepare") // T4
                if (!request.isLive && request.startPositionMs > 0L) {
                    exo.seekTo(request.startPositionMs)
                }
            }.onFailure { e ->
                TramaLog.e(TAG, "setMedia falló para $url", e)
                reportError(e as? Exception ?: RuntimeException(e))
            }
        }

        if (needsHardConnectionClose) {
            IptvHttpDataSource.evictConnections()
            IptvPerf.mark("evict") // T2 (evict es async fire-and-forget; esto es "evict solicitado")
            if (isLiveChannelZap) IptvPerf.conn("evict_requested")
        }
        if (deferRebuild) {
            // `evictAll()` cierra los sockets de forma asíncrona (I/O de red fuera del hilo
            // principal): tras `stop()` (que ya cerró la lectura del canal anterior) se espera un
            // instante para que el panel libere la plaza ANTES de la nueva petición y no rebote con
            // 403/407/502. Incluye el zap directo->directo.
            hdrTrace.mark("setMedia", "evict + re-prepare diferido ${ZAP_REPREPARE_DELAY_MS}ms")
            IptvPerf.mark("defer_start", "delay=${ZAP_REPREPARE_DELAY_MS}ms") // T3
            watchdogHandler.postDelayed({
                if (userStopped || currentUrl != url) return@postDelayed
                buildAndPrepare()
                mediaStartedAtMs = android.os.SystemClock.elapsedRealtime()
            }, ZAP_REPREPARE_DELAY_MS)
        } else {
            buildAndPrepare()
        }
    }

    override fun play() {
        ensurePlayer().playWhenReady = true
    }

    override fun pause() {
        // Pausa del usuario: reancla el watchdog (playWhenReady=false ya evita acumular stall).
        player?.playWhenReady = false
    }

    override fun stop() {
        userStopped = true
        streamReconnecting = false
        stopHdrTicker()
        stopVideoWatchdog()
        player?.stop()
        IptvHttpDataSource.evictConnectionsAfterPlayback() // sin sockets sobrantes contra el panel
        setState(PlaybackState.STOPPED)
    }

    override fun hardStop() {
        userStopped = true
        streamReconnecting = false
        stopHdrTicker()
        stopVideoWatchdog()
        subtitles.clear()
        player?.apply {
            stop()
            clearMediaItems()
        }
        IptvHttpDataSource.evictConnectionsAfterPlayback()
        currentRequest = null
        currentUrl = null
        setState(PlaybackState.IDLE)
    }

    override fun release() {
        userStopped = true
        streamReconnecting = false
        stopHdrTicker()
        stopVideoWatchdog()
        player?.let {
            it.removeListener(playerListener)
            it.removeAnalyticsListener(analyticsListener)
            it.release()
        }
        IptvHttpDataSource.evictConnectionsAfterPlayback()
        player = null
        playerBuiltForBufferMode = null
        currentRequest = null
        currentUrl = null
        pendingSurfaceView = null
        pendingTextureView = null
        subtitles.attachView(null)
        subtitles.clear()
        listeners.clear()
        state = PlaybackState.IDLE
    }

    // --- Consultas ------------------------------------------------------------------------

    override fun seek(positionMs: Long) {
        // Ventana de gracia: un seek detiene legítimamente el avance de posición mientras
        // rebufferiza -> el watchdog no debe contarlo como stall.
        seekingUntilMs = android.os.SystemClock.elapsedRealtime() + SEEK_GRACE_MS
        player?.seekTo(positionMs)
    }

    override fun getPositionMs(): Long = player?.currentPosition ?: 0L

    override fun getDurationMs(): Long =
        player?.duration?.takeIf { it != C.TIME_UNSET } ?: 0L

    override fun getState(): PlaybackState = state

    override fun isPlaying(): Boolean = player?.isPlaying == true

    override fun takeSnapshot(): Bitmap? = null // Fase posterior.

    // --- Volumen / velocidad / aspecto ---------------------------------------------------

    override fun setVolume(volume: Int) {
        player?.volume = (volume / 100f).coerceIn(0f, 1f)
    }

    override fun getVolume(): Int = ((player?.volume ?: 1f) * 100f).toInt()

    override fun setPlaybackSpeed(speed: Float) {
        player?.setPlaybackSpeed(speed)
    }

    override fun setAspectRatio(mode: AspectRatioMode) {
        aspectMode = mode
        applyAspectRatio()
    }

    // --- Pistas -----------------------------------------------------------------------

    // Audio / vídeo Media3 — detección/selección vía [IptvAvTrackController].
    override fun selectAudioTrack(trackId: Int) = avTracks.selectAudio(trackId)
    override fun selectVideoTrack(trackId: Int) = avTracks.selectVideo(trackId)
    override fun disableAudio() = avTracks.disableAudio()

    // SUB-1: subtítulos Media3 — detección/selección/render vía [IptvSubtitleController].
    override fun selectSubtitleTrack(trackId: Int) = subtitles.select(trackId)
    override fun disableSubtitles() = subtitles.disable()

    override fun attachSubtitleOutput(view: android.view.View?) = subtitles.attachView(view)

    // SUB-2: audio / subtitle delay (ms). Signo LibVLC: >0 = más tarde respecto al vídeo.
    override fun getAudioDelayMs(): Long = audioDelayMs

    override fun setAudioDelayMs(delayMs: Long) {
        audioDelayMs = delayMs
        currentUrl?.let { url ->
            channelPlaybackPrefsStore?.setAudioDelayMs(stableChannelKey(url), delayMs)
        }
    }

    override fun getSubtitleDelayMs(): Long = subtitleDelayMs

    override fun setSubtitleDelayMs(delayMs: Long) {
        val changed = subtitleDelayMs != delayMs
        subtitleDelayMs = delayMs
        TramaLog.d("IptvSubs", "IPTV_SUBS setSubtitleDelayMs=$delayMs changed=$changed (player=${player != null})")
        // Los buffers de subtítulo ya decodificados conservan el delay viejo -> forzar un flush del
        // TextRenderer para que el cambio se note ya (ver IptvSubtitleController.onDelayChanged).
        if (changed) subtitles.onDelayChanged()
        currentUrl?.let { url ->
            channelPlaybackPrefsStore?.setSubtitleDelayMs(stableChannelKey(url), delayMs)
        }
    }

    /** SUB-2: carga los delays persistidos del canal (o 0 si no hay). */
    private fun loadDelayPrefs(url: String) {
        val store = channelPlaybackPrefsStore
        val key = stableChannelKey(url)
        audioDelayMs = store?.getAudioDelayMs(key) ?: 0L
        subtitleDelayMs = store?.getSubtitleDelayMs(key) ?: 0L
        // SUB-3 DIAG temporal (keyHash: no filtra credenciales de la ruta)
        TramaLog.d(
            TAG,
            "SUB3_LOADDELAY keyHash=${key.hashCode()} store=${store != null} " +
                "loaded audioMs=$audioDelayMs subMs=$subtitleDelayMs",
        )
    }

    // --- Listeners --------------------------------------------------------------------

    override fun addListener(listener: PlayerEventListener) {
        listeners.addIfAbsent(listener)
    }

    override fun removeListener(listener: PlayerEventListener) {
        listeners.remove(listener)
    }

    // --- Interno ---------------------------------------------------------------------

    // --- Instrumentación de arranque HDR (HDR-1: SOLO OBSERVA) ---

    private fun startHdrTicker() {
        stopHdrTicker()
        hdrTicks = 0
        hdrTickHandler.postDelayed(hdrTickRunnable, HDR_TICK_MS)
    }

    private fun stopHdrTicker() {
        hdrTickHandler.removeCallbacks(hdrTickRunnable)
    }

    private fun playbackStateName(playbackState: Int): String = when (playbackState) {
        Player.STATE_IDLE -> "IDLE"
        Player.STATE_BUFFERING -> "BUFFERING"
        Player.STATE_READY -> "READY"
        Player.STATE_ENDED -> "ENDED"
        else -> "state$playbackState"
    }

    // --- V-3: watchdog + recuperación selectiva de decoder de vídeo ---------------------------

    private fun resetVideoWatchdogState() {
        videoFirstFrameRendered = false
        videoDecoderIsHardware = false
        videoCodecErrorCount = 0
        videoRecoveryDone = false
        decoderInitRetryDone = false
        surfaceRecreateRequested = false
        hlsReprepareDone = false
        progressiveReprepareDone = false
        vodReprepareDone = false
        awaitingSurfaceRecreate = false
        lightSurfaceRecoveryDone = false
        awaitingLightSurfaceRefresh = false
        videoWatchdog.reset()
    }

    private fun startVideoWatchdog() {
        watchdogHandler.removeCallbacks(watchdogRunnable)
        watchdogHandler.postDelayed(watchdogRunnable, WATCHDOG_TICK_MS)
    }

    private fun stopVideoWatchdog() {
        watchdogHandler.removeCallbacks(watchdogRunnable)
    }

    // --- Reconexión IPTV live: watchdog de progreso -> reconstruir el mismo canal --------------

    /** `elapsedRealtime` de posición del player justo antes del último stop() de reconexión. */
    private var lastReconnectPosMs = 0L

    /**
     * El [StreamStallWatchdog] confirmó que el canal live ha dejado de progresar sin `onPlayerError`.
     * Reconstrucción localizada del MISMO canal (no cambia de engine, no toca LibVLC).
     */
    private fun onStreamStall(stall: StreamStallWatchdog.Stall) {
        if (userStopped || streamReconnecting) return
        val req = currentRequest ?: return
        if (!req.isLive || req.isCatchup) return
        val now = android.os.SystemClock.elapsedRealtime()
        // Si acaba de saltar un onPlayerError, PlayerManager ya está en su ciclo de reintento:
        // no lanzar una reconexión en paralelo (2 conexiones = 407 del panel).
        if (now - lastReportedErrorAtMs < ERROR_HANDOFF_WINDOW_MS) {
            TramaLog.d(WATCHDOG_TAG, "IPTV_RECONNECT: stall ${stall.reason} pero PlayerManager gestiona un error reciente -> no duplicar")
            // Rearmar: si el reintento de PlayerManager también se cuelga en silencio, volver a detectarlo.
            streamStallWatchdog.reset()
            return
        }
        TramaLog.d(WATCHDOG_TAG, "IPTV_RECONNECT: stall ${stall.reason} '${stall.detail}' -> reconexión interna")
        hdrTrace.mark("reconnect", "stall ${stall.reason} -> intento interno")
        reconnectSameChannel(triggeredBy = stall.reason.name)
    }

    private fun reconnectSameChannel(triggeredBy: String) {
        val req = currentRequest ?: return
        val url = currentUrl ?: return
        val exo = player ?: return
        if (userStopped) return

        streamReconnectAttempts++
        if (streamReconnectAttempts > MAX_INTERNAL_RECONNECTS) {
            TramaLog.w(
                WATCHDOG_TAG,
                "IPTV_RECONNECT: agotados $MAX_INTERNAL_RECONNECTS reintentos internos ($triggeredBy) -> ceder a PlayerManager"
            )
            hdrTrace.mark("reconnect", "agotados reintentos internos -> PlayerEvent.Error")
            streamReconnecting = false
            streamReconnectAttempts = 0
            reportError(RuntimeException("stream stalled: sin recuperación tras $MAX_INTERNAL_RECONNECTS reconexiones ($triggeredBy)"))
            return
        }

        streamReconnecting = true
        lastReconnectAtMs = android.os.SystemClock.elapsedRealtime()
        lastReconnectPosMs = runCatching { exo.currentPosition }.getOrDefault(0L)
        val wasPlayWhenReady = exo.playWhenReady
        TramaLog.d(
            WATCHDOG_TAG,
            "IPTV_RECONNECT: intento $streamReconnectAttempts/$MAX_INTERNAL_RECONNECTS por '$triggeredBy' (${anonymizeUrl(url)})"
        )
        IptvPerf.mark("reconnect_start", "reason=$triggeredBy attempt=$streamReconnectAttempts/$MAX_INTERNAL_RECONNECTS")
        setState(PlaybackState.BUFFERING)
        runCatching { exo.stop() } // libera loaders / conexión HTTP colgada
        // El panel limita a 1 conexión/cuenta: cerrar de verdad el socket colgado (no solo
        // devolverlo al pool en keep-alive) para que el panel libere la plaza ANTES de la nueva
        // petición; si no, la reconexión choca consigo misma (2ª conexión -> rechazo -> reintentos).
        IptvHttpDataSource.evictConnections()

        // Contadores de vídeo a cero: el watchdog de decoder re-evalúa el decoder nuevo desde cero.
        videoWatchdog.reset()
        videoFirstFrameRendered = false
        videoDecoderIsHardware = false
        videoCodecErrorCount = 0
        lastVideoDecoderName = null
        lastVideoFormat = null

        watchdogHandler.postDelayed({
            val p = player ?: return@postDelayed
            if (userStopped || currentUrl != url) return@postDelayed
            runCatching {
                p.setMediaSource(buildMediaSource(req, url), /* resetPosition = */ true)
                p.prepare()
                p.playWhenReady = wasPlayWhenReady
            }.onFailure { TramaLog.e(WATCHDOG_TAG, "IPTV_RECONNECT: re-prepare falló", it) }
            IptvPerf.mark("recovery_prepare", "reason=reconnect:$triggeredBy")
            mediaStartedAtMs = android.os.SystemClock.elapsedRealtime()
        }, RECONNECT_REPREPARE_DELAY_MS)
    }

    /** Comprueba, en cada tick, si la reconexión en curso recuperó o si toca el siguiente intento. */
    private fun maybeVerifyReconnect(p: ExoPlayer) {
        if (!streamReconnecting) return
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastReconnectAtMs >= MIN_RECONNECT_SETTLE_MS &&
            p.playbackState == Player.STATE_READY && p.playWhenReady && p.isPlaying
        ) {
            TramaLog.d(
                WATCHDOG_TAG,
                "IPTV_RECONNECT: recuperado tras ${now - lastReconnectAtMs}ms " +
                    "(intento $streamReconnectAttempts, pos=${p.currentPosition}ms)"
            )
            hdrTrace.mark("reconnect", "recuperado tras ${now - lastReconnectAtMs}ms (intento $streamReconnectAttempts)")
            streamReconnecting = false
            streamReconnectAttempts = 0
            streamStallWatchdog.reset()
            mediaStartedAtMs = now
            return
        }
        if (now - lastReconnectAtMs >= RECONNECT_VERIFY_MS) {
            TramaLog.d(
                WATCHDOG_TAG,
                "IPTV_RECONNECT: intento $streamReconnectAttempts sin recuperar en ${RECONNECT_VERIFY_MS}ms -> siguiente"
            )
            streamReconnecting = false
            reconnectSameChannel(triggeredBy = "verify-timeout")
        }
    }

    /** Enmascara las credenciales Xtream (van en la RUTA: `/live/USER/PASS/ID.ts`), no en la query. */
    private fun anonymizeUrl(url: String): String = runCatching {
        val uri = url.toUri()
        val host = uri.host ?: return@runCatching "***"
        val segs = uri.pathSegments.orEmpty()
        val shown = when {
            segs.size >= 2 -> "${segs.first()}/…/${segs.last()}"
            segs.size == 1 -> segs.first()
            else -> ""
        }
        "${uri.scheme}://$host/$shown"
    }.getOrDefault("***")

    private fun phaseFromState(playbackState: Int): VideoDecoderWatchdog.PlayerPhase =
        when (playbackState) {
            Player.STATE_BUFFERING -> VideoDecoderWatchdog.PlayerPhase.BUFFERING
            Player.STATE_READY -> VideoDecoderWatchdog.PlayerPhase.READY
            Player.STATE_ENDED -> VideoDecoderWatchdog.PlayerPhase.ENDED
            else -> VideoDecoderWatchdog.PlayerPhase.IDLE
        }

    private fun isHardwareVideoDecoder(decoderName: String): Boolean {
        if (decoderName.startsWith("ffmpeg")) return false
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        return runCatching {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
                .firstOrNull { it.name.equals(decoderName, ignoreCase = true) }
                ?.let { it.isHardwareAccelerated && !it.isSoftwareOnly }
                ?: false
        }.getOrDefault(false)
    }

    /**
     * V-3: el watchdog ha confirmado un fallo duro del decoder de vídeo **hardware**. Recuperación
     * localizada:
     *  1. marcar la combinación como mala en [decoderBlocklist] (memoria de sesión);
     *  2. **`stop()` + `setMediaSource()` + `prepare()`** sobre el mismo `ExoPlayer`. `stop()`
     *     deshabilita los renderers → libera el códec HW colgado (aunque su VPU esté inundando
     *     errores); el `prepare()` siguiente reevalúa `getDecoderInfos`, que ahora ve la blocklist
     *     y elige `MEDIACODEC_SW`. Se conserva la instancia de ExoPlayer (y su `OkHttpClient`), un
     *     simple `prepare()` sin `stop()` no basta porque Media3 reutiliza el códec si el `Format`
     *     no cambia.
     *
     * "Localizada" = dentro de este motor: NO se cambia de engine, NO se usa LibVLC, NO se toca la
     * Surface/`ColorInfo`/HDR. Una sola vez por stream. El selector elige el siguiente tier
     * compatible: `MEDIACODEC_SW` si lo hay, o `FFMPEG` (V-5) si no. Si no hay ninguno (p. ej. HEVC
     * Main10 L4.0 del canal HLG, que ni el SW MediaCodec ni FFmpeg aceptan) → no se hace nada y el
     * stream se queda en HW.
     *
     * Si la preferencia del usuario es `HARDWARE`, el watchdog **solo diagnostica**: no recupera,
     * salvo la única excepción de [attemptLightSurfaceRecovery] para `HW_NO_FRAME_PROGRESS` (no
     * cambia de decoder, sigue siendo HARDWARE).
     */
    private fun onVideoDecoderStall(stall: VideoDecoderWatchdog.Stall) {
        val playerAtStall = player ?: return
        val format = lastVideoFormat
        if (effectiveVideoDecoderPreference() == VideoDecoderPreference.HARDWARE) {
            // AUDITORÍA 2026-09-13: única excepción a "no recovery si HARDWARE forzado". NO es un
            // cambio de decoder (sigue HARDWARE): ver attemptLightSurfaceRecovery(). Máximo 1 intento
            // por stream (lightSurfaceRecoveryDone), y solo para HW_NO_FRAME_PROGRESS (no para
            // HW_NO_FIRST_FRAME ni HW_CODEC_ERROR_FLOOD, donde recrear la Surface no tiene sentido).
            if (stall.reason == VideoDecoderWatchdog.Reason.HW_NO_FRAME_PROGRESS && !lightSurfaceRecoveryDone) {
                attemptLightSurfaceRecovery(stall, playerAtStall)
                return
            }
            TramaLog.d(
                WATCHDOG_TAG,
                "IPTV_WATCHDOG: codec=${stall.videoMime} decoder=${stall.decoderName} hardware=true " +
                    "state=STALLED reason=${stall.reason} action=NO_RECOVERY_USER_FORCED_HARDWARE " +
                    "(user forced HARDWARE; no silent switch to SW/FFmpeg" +
                    (if (stall.reason == VideoDecoderWatchdog.Reason.HW_NO_FRAME_PROGRESS) "; recuperación ligera ya intentada para este stream" else "") +
                    ")"
            )
            return
        }
        if (videoRecoveryDone) {
            TramaLog.d(
                WATCHDOG_TAG,
                "IPTV_WATCHDOG: codec=${stall.videoMime} decoder=${stall.decoderName} " +
                    "reason=${stall.reason} action=NO_RECOVERY_LEFT (ya se recuperó este stream)"
            )
            return
        }
        if (format == null) {
            TramaLog.d(WATCHDOG_TAG, "IPTV_WATCHDOG: sin Format; no se puede evaluar recovery")
            return
        }
        videoRecoveryDone = true

        val swCompatible = !debugSimulateNoMediaCodecSw &&
            VideoDecoderCapabilities.hasCompatibleSoftwareDecoder(appContext, format)
        // La ruta FFmpeg de vídeo solo cuenta si la política la permite (móvil). En TV nunca
        // (regla deliberada [EngineDecodePolicy]): la recuperación va a MEDIACODEC_SW o se queda en HW.
        val ffmpegCompatible = allowCustomFfmpegVideo() && FfmpegVideoSupport.canDecode(format)
        if (!swCompatible && !ffmpegCompatible) {
            TramaLog.d(
                WATCHDOG_TAG,
                "IPTV_WATCHDOG: codec=${stall.videoMime} decoder=${stall.decoderName} hardware=true " +
                    "state=STALLED reason=${stall.reason} action=NO_SW_DECODER " +
                    "(no compatible SW MediaCodec nor FFmpeg; staying on HW)"
            )
            return
        }
        val recoverTo = if (swCompatible) "MEDIACODEC_SW" else "FFMPEG"

        val video = StreamVideoInfo.from(format)
        decoderBlocklist.blockHardware(
            key = VideoDecoderKey.of(video),
            session = KnownBadDecoderSession(
                key = VideoDecoderKey.of(video),
                device = Build.MODEL,
                frameRate = video.frameRate,
                decoder = stall.decoderName,
                failureReason = stall.reason.name,
            ),
        )
        TramaLog.d(
            WATCHDOG_TAG,
            "IPTV_WATCHDOG: codec=${stall.videoMime} decoder=${stall.decoderName} hardware=true " +
                "state=STALLED reason=${stall.reason} detail='${stall.detail}' " +
                "action=RESELECT_SOFTWARE recoverTo=$recoverTo"
        )
        hdrTrace.mark("watchdogRecovery", "${stall.reason} -> $recoverTo")

        val request = currentRequest ?: return
        val url = currentUrl ?: return
        val exo = player ?: return

        // El ticker del watchdog sigue vivo; solo se reinicia su estado (evaluará el decoder SW
        // nuevo desde cero). No se toca el Handler → evita doble programación al volver este
        // callback al Runnable.
        videoWatchdog.reset()
        videoFirstFrameRendered = false
        videoDecoderIsHardware = false
        videoCodecErrorCount = 0
        lastVideoDecoderName = null
        lastVideoFormat = null

        val wasPlayWhenReady = exo.playWhenReady
        setState(PlaybackState.OPENING)
        runCatching { exo.stop() } // deshabilita renderers → libera el códec HW colgado
        // Se difiere el re-prepare para que la pila de red (y el pool de conexiones OkHttp) se
        // asiente tras el stop() antes de lanzar la nueva petición HTTP.
        watchdogHandler.postDelayed({
            val p = player ?: return@postDelayed
            if (currentUrl != url) return@postDelayed // el stream cambió durante la espera
            runCatching {
                p.setMediaSource(buildMediaSource(request, url), /* resetPosition = */ true)
                p.prepare()
                p.playWhenReady = wasPlayWhenReady
            }.onFailure { TramaLog.e(WATCHDOG_TAG, "recovery: re-prepare falló", it) }
            IptvPerf.mark("recovery_prepare", "reason=VIDEO_DECODER_STALL")
        }, RECOVERY_REPREPARE_DELAY_MS)
    }

    /**
     * AUDITORÍA 2026-09-13 — recuperación LIGERA de `HW_NO_FRAME_PROGRESS` cuando el usuario tiene
     * HARDWARE forzado (VLC no sufre esto porque su decoder nativo trae un "buffer deadlock"
     * autodetectado que se desbloquea solo en ~2.5s; el `MediaCodecVideoRenderer` de Media3 no
     * tiene ese mecanismo). A diferencia de [reloadCurrentMediaOnFreshSurface] (usado por
     * `DECODER_INIT_FAILED`), esta función:
     *  - NO libera el `ExoPlayer` ([player] sigue siendo la misma instancia).
     *  - NO reconstruye el `MediaSource` ni llama a `buildMediaSource`.
     *  - NO llama a `prepare()`.
     *  - NO abre ninguna conexión de red nueva.
     *  - NO toca el audio (ningún renderer de audio se recrea).
     *  - NO cambia HARDWARE → SOFTWARE ni toca [decoderBlocklist].
     *
     * Solo pide a la UI ([PlayerEvent.RefreshVideoSurface]) una `SurfaceView` nueva y la reconecta
     * al MISMO `ExoPlayer` vía `setVideoSurfaceView()` (ver [attachVideoOutput]): si el `MediaCodec`
     * soporta salida dinámica (API 23+; el chip de este dispositivo la soporta), Media3 hace
     * `codec.setOutputSurface()` **in place** sobre el decoder ya vivo, apuntándolo a una
     * `BufferQueue` nueva y vacía — sin recrear el codec. Máximo un intento por stream
     * ([lightSurfaceRecoveryDone]); si no funciona, [scheduleLightSurfaceRecoveryResultCheck] lo
     * deja registrado en el log y no se reintenta nada ni se cae a ningún otro mecanismo.
     */
    private fun attemptLightSurfaceRecovery(stall: VideoDecoderWatchdog.Stall, p: ExoPlayer) {
        lightSurfaceRecoveryDone = true
        val countersBefore = runCatching { p.videoDecoderCounters }.getOrNull()
        lightRecoveryFramesBefore = countersBefore?.renderedOutputBufferCount ?: -1
        lightRecoveryPosBeforeMs = p.currentPosition
        TramaLog.w(
            WATCHDOG_TAG,
            "IPTV_LIGHT_RECOVERY: HW_NO_FRAME_PROGRESS detected decoder=${stall.decoderName} " +
                "detail='${stall.detail}' exoState=${playbackStateName(p.playbackState)} " +
                "playWhenReady=${p.playWhenReady} posBefore=${lightRecoveryPosBeforeMs}ms " +
                "framesBefore=$lightRecoveryFramesBefore surfaceOld=${System.identityHashCode(pendingSurfaceView)} " +
                "action=REQUEST_LIGHT_SURFACE_REFRESH (mismo ExoPlayer, mismo MediaSource, sin red nueva, HARDWARE intacto)"
        )
        IptvPerf.mark(
            "light_surface_recovery_start",
            "decoder=${stall.decoderName} framesBefore=$lightRecoveryFramesBefore posBefore=$lightRecoveryPosBeforeMs",
        )
        awaitingLightSurfaceRefresh = true
        dispatch(PlayerEvent.RefreshVideoSurface)
    }

    /**
     * A los [LIGHT_SURFACE_RECOVERY_CHECK_DELAY_MS] de ejecutar `setVideoSurfaceView()` en
     * [attachVideoOutput], compara frames/posición contra el snapshot "antes" tomado en
     * [attemptLightSurfaceRecovery]. Un solo chequeo, sin reintentos ni escalado automático — deja
     * el resultado en el log (`resultado=OK` / `resultado=FALLIDA`) para que se pueda confirmar a
     * posteriori si la recuperación ligera funcionó.
     */
    private fun scheduleLightSurfaceRecoveryResultCheck() {
        watchdogHandler.postDelayed({
            val p = player
            if (p == null) {
                TramaLog.w(WATCHDOG_TAG, "IPTV_LIGHT_RECOVERY: resultado=DESCONOCIDO (player ya no existe al comprobar)")
                return@postDelayed
            }
            val countersAfter = runCatching { p.videoDecoderCounters }.getOrNull()
            val framesAfter = countersAfter?.renderedOutputBufferCount ?: -1
            val posAfter = p.currentPosition
            val framesAdvanced = lightRecoveryFramesBefore >= 0 && framesAfter > lightRecoveryFramesBefore
            val posAdvanced = lightRecoveryPosBeforeMs >= 0 &&
                (posAfter - lightRecoveryPosBeforeMs) > LIGHT_SURFACE_RECOVERY_POS_EPSILON_MS
            val success = framesAdvanced || posAdvanced
            TramaLog.w(
                WATCHDOG_TAG,
                "IPTV_LIGHT_RECOVERY: resultado=${if (success) "OK" else "FALLIDA"} " +
                    "framesBefore=$lightRecoveryFramesBefore framesAfter=$framesAfter " +
                    "posBefore=${lightRecoveryPosBeforeMs}ms posAfter=${posAfter}ms " +
                    "exoState=${playbackStateName(p.playbackState)}" +
                    (if (!success) " (decoder sigue sin progresar; NO se reintenta, NO se cambia a software, NO se recarga el canal)" else "")
            )
            IptvPerf.mark(
                "light_surface_recovery_result",
                "success=$success framesBefore=$lightRecoveryFramesBefore framesAfter=$framesAfter " +
                    "posBefore=$lightRecoveryPosBeforeMs posAfter=$posAfter",
            )
        }, LIGHT_SURFACE_RECOVERY_CHECK_DELAY_MS)
    }

    /**
     * Política de buffering efectiva de Media3 para el stream actual: `playbackBufferMode` del
     * usuario + directo/VOD del [currentRequest] → [BufferPolicy]. Fuente única de verdad — ver
     * KDoc de [BufferPolicy]. Exclusiva de Media3, no toca nada de LibVLC.
     */
    private fun currentBufferPolicy(): BufferPolicy =
        BufferPolicy.of(configProvider().playbackBufferMode, isLive = currentRequest?.isLive == true)

    /**
     * `LoadControl` construido a partir de [BufferPolicy] (ajuste de usuario `playbackBufferMode`).
     * Antes era un `LoadControl` fijo (15/60/3,5/4 s, ajeno al ajuste); ahora cada uno de los cinco
     * modos produce valores distintos — ver [BufferPolicy.of].
     */
    private fun iptvLoadControl(policy: BufferPolicy): androidx.media3.exoplayer.LoadControl =
        androidx.media3.exoplayer.DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs = */ policy.minBufferMs,
                /* maxBufferMs = */ policy.maxBufferMs,
                /* bufferForPlaybackMs = */ policy.bufferForPlaybackMs,
                /* bufferForPlaybackAfterRebufferMs = */ policy.bufferForPlaybackAfterRebufferMs,
            )
            .setPrioritizeTimeOverSizeThresholds(policy.prioritizeTimeOverSizeThresholds)
            .build()

    private fun ensurePlayer(): ExoPlayer {
        player?.let { return it }
        val bufferPolicy = currentBufferPolicy()
        playerBuiltForBufferMode = bufferPolicy.mode
        TramaLog.d(TAG, bufferPolicy.logLine(isLive = currentRequest?.isLive == true))
        val exo = ExoPlayer.Builder(appContext)
            .setRenderersFactory(
                IptvRenderersFactory(
                    appContext,
                    hdrTrace,
                    decoderBlocklist,
                    videoDecoderPreference = { effectiveVideoDecoderPreference() },
                    debugSimulateNoMediaCodecSw = { debugSimulateNoMediaCodecSw },
                    allowFfmpegVideo = { allowCustomFfmpegVideo() },
                    audioDelayUsProvider = { audioDelayMs * 1_000L }, // SUB-2 (el subtitle delay va en SubtitleDelayMediaSource)
                )
            )
            .setLoadControl(iptvLoadControl(bufferPolicy))
            .setLooper(Looper.getMainLooper())
            .build()
        exo.playWhenReady = false
        // SUB-1: sin auto-selección de subtítulos a ciegas; se respeta la preferencia por canal.
        exo.trackSelectionParameters =
            subtitles.applyInitialParams(exo.trackSelectionParameters.buildUpon()).build()
        exo.addListener(playerListener)
        exo.addAnalyticsListener(analyticsListener)
        // DIAGNÓSTICO (2026-09-16, "por qué Media3 falla en frío y LibVLC no"): EventLogger es el
        // logger de diagnóstico oficial de Media3 -- vuelca a Logcat (tag "EventLogger") CADA
        // evento del pipeline con el mismo timestamp/mediaPeriodId que usa internamente el
        // reproductor: cambios de estado, selección de pistas, carga de cada chunk, creación/fallo
        // de decoder, drops de vídeo, etc. Sin esto solo veíamos los errores que nuestro propio
        // playerListener decidía loguear; con esto se ve la secuencia COMPLETA previa al fallo,
        // comparable evento a evento con los `-vv` de LibVLC. Solo en builds de depuración.
        //
        // REVERTIDO (2026-09-16): `Log.setLogLevel(LOG_LEVEL_ALL)` enciende TODO el logging interno
        // de Media3 (no solo EventLogger), un volumen de texto por Logcat mucho mayor de lo que
        // parece -- un cold-start real con esto activo pasó de ~8-9s a >20s hasta estabilizar, con
        // varios `audioTrackUnderrun`. El propio diagnóstico estaba compitiendo por CPU/hilo con el
        // pipeline de audio real. `EventLogger` solo (sin subir el log level de la librería) ya da
        // toda la secuencia de eventos que necesitamos, sin ese coste.
        if (BuildConfig.DEBUG) {
            exo.addAnalyticsListener(EventLogger())
        }
        pendingSurfaceView?.let { exo.setVideoSurfaceView(it) }
        pendingTextureView?.let { exo.setVideoTextureView(it) }
        player = exo
        return exo
    }

    private fun readyState(): PlaybackState =
        if (player?.playWhenReady == true) PlaybackState.PLAYING else PlaybackState.PAUSED

    /** V-1: solo registra el bloque `IPTV_VIDEO`. No decide decoder ni toca la superficie. */
    private fun logVideoDiagnostics() {
        val format = lastVideoFormat ?: return
        videoDiagnostics.logIfChanged(
            video = StreamVideoInfo.from(format),
            surfaceLabel = currentSurfaceLabel(),
            videoDecoderName = lastVideoDecoderName
        )
    }

    private fun currentSurfaceLabel(): String = when {
        pendingSurfaceView != null -> "SurfaceView"
        pendingTextureView != null -> "TextureView"
        else -> "none"
    }

    /**
     * Diagnóstico: `hardware=true/false` para un decoder por su nombre real, según
     * [android.media.MediaCodecInfo] del dispositivo. `ffmpeg…` = FFmpeg (SW, `:media3-ffmpeg`).
     */
    private fun decoderKind(decoderName: String): String {
        if (decoderName.startsWith("ffmpeg")) return "hardware=false softwareOnly=true (FFmpeg)"
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return "hardware=? softwareOnly=?"
        return runCatching {
            val info = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
                .firstOrNull { it.name.equals(decoderName, ignoreCase = true) }
                ?: return "hardware=? softwareOnly=?"
            "hardware=${info.isHardwareAccelerated} softwareOnly=${info.isSoftwareOnly}"
        }.getOrDefault("hardware=? softwareOnly=?")
    }

    // --- V-4: diagnóstico de FFmpeg vídeo ---------------------------------------------------

    /** Bloque `IPTV_VIDEO_DECODER` (una vez, al inicializar el decoder FFmpeg de vídeo). */
    private fun logFfmpegVideoDecoderBlock(decoderName: String) {
        val f = lastVideoFormat ?: return
        val v = StreamVideoInfo.from(f)
        TramaLog.d(
            TAG,
            "IPTV_VIDEO_DECODER:\n" +
                "  target=FFMPEG\n" +
                "  codec=${f.sampleMimeType}\n" +
                "  decoder=$decoderName\n" +
                "  profile=${v.codecProfile}  level=${v.codecLevel}\n" +
                "  resolution=${v.width}x${v.height}  fps=${if (v.frameRate > 0f) "%.3f".format(v.frameRate) else "?"}\n" +
                "  pixelFormat=YUV420P  bitDepth=${if (v.lumaBitdepth != Format.NO_VALUE) v.lumaBitdepth else 8}\n" +
                "  HDR=${v.hdrType}"
        )
    }

    /** Línea `FFMPEG_VIDEO` cada ~5 s mientras el decoder de vídeo activo es FFmpeg.
     *  También emite `SW_VIDEO` para `c2.android.*` (SW MediaCodec) — comparativa de fluidez. */
    private fun maybeLogFfmpegVideoCounters(p: ExoPlayer, counters: androidx.media3.exoplayer.DecoderCounters?) {
        val name = lastVideoDecoderName
        val isFfmpeg = name?.startsWith("ffmpeg") == true
        val isSwCodec = name?.startsWith("c2.android.") == true || name?.startsWith("OMX.google.") == true
        if ((!isFfmpeg && !isSwCodec) || counters == null) return
        if (ffmpegVideoLogTick++ % 5 != 0) return
        TramaLog.d(
            TAG,
            "${if (isFfmpeg) "FFMPEG_VIDEO" else "SW_VIDEO"}: framesDecoded=${counters.queuedInputBufferCount} " +
                "framesRendered=${counters.renderedOutputBufferCount} " +
                "framesDropped=${counters.droppedBufferCount} " +
                "framesSkipped=${counters.skippedOutputBufferCount} " +
                "lastPtsUs=${p.currentPosition * 1000}"
        )
    }

    private fun reportError(cause: Throwable) {
        lastReportedErrorAtMs = android.os.SystemClock.elapsedRealtime()
        streamReconnecting = false
        setState(PlaybackState.ERROR)
        dispatch(PlayerEvent.Error(PlaybackErrorMapper.userMessage(cause), cause))
    }

    private fun setState(newState: PlaybackState) {
        if (state == newState) return
        state = newState
        dispatch(PlayerEvent.StateChanged(newState))
    }

    private fun dispatch(event: PlayerEvent) {
        listeners.forEach { it.onPlayerEvent(event) }
    }

    private companion object {
        const val TAG = "IptvPlaybackEngine"
        const val WATCHDOG_TAG = "IptvWatchdog"

        /** HDR-1: cadencia y tope del muestreo periódico de contadores durante el arranque. */
        const val HDR_TICK_MS = 500L
        const val HDR_TICK_MAX = 240

        /** V-3: cadencia del muestreo del watchdog. 1 s basta para un fallo que se mide en segundos. */
        const val WATCHDOG_TICK_MS = 1_000L

        /** AUDITORÍA 2026-09-13: paso del aviso [maybeLogSlowOpen] ("llevamos Nms sin READY"). */
        const val SLOW_OPEN_LOG_STEP_MS = 5_000L

        /** DIAGNÓSTICO 2026-09-17: ver [checkStallThreadDump]. */
        const val STALL_THREAD_DUMP_MS = 2_000L

        /** Búfer mínimo por delante para que un "sin avance" merezca volcado de hilos (ver [checkStallThreadDump]). */
        const val STALL_THREAD_DUMP_MIN_BUFFERED_MS = 2_000L

        /** V-3: espera tras `stop()` antes del re-prepare (deja asentar la pila de red). */
        const val RECOVERY_REPREPARE_DELAY_MS = 1_200L

        /** AUDITORÍA 2026-09-13: ventana para comprobar si [attemptLightSurfaceRecovery] funcionó
         *  (frames/posición avanzando) tras el `setVideoSurfaceView()`. Un solo chequeo, no un timeout
         *  de reintento — VLC se autodesbloquea en ~2.5s, se da algo de margen. */
        const val LIGHT_SURFACE_RECOVERY_CHECK_DELAY_MS = 3_000L
        /** Avance mínimo de posición para considerar "recuperado" en ese chequeo. */
        const val LIGHT_SURFACE_RECOVERY_POS_EPSILON_MS = 250L

        // --- Reconexión IPTV live (StreamStallWatchdog) ---
        /** Reconexiones rápidas internas antes de ceder a PlayerManager (gracia + backoff + rendición). */
        const val MAX_INTERNAL_RECONNECTS = 5
        /** Espera tras `stop()` + `evictConnections()` antes de reconstruir la fuente, en la
         *  reconexión interna del watchdog (NO en el zap). > 0 para que el `evictAll()` asíncrono
         *  cierre los sockets y el panel libere la plaza de conexión antes de la nueva petición. */
        const val RECONNECT_REPREPARE_DELAY_MS = 250L
        /** V-6.x FASE 2B: espera equivalente pero SOLO para el cambio de canal del usuario (zap).
         *  Separada de [RECONNECT_REPREPARE_DELAY_MS] para poder medir su coste sin tocar la
         *  reconexión del watchdog. 250 ms = comportamiento actual. */
        const val ZAP_REPREPARE_DELAY_MS = 250L
        /** Espera tras `release()` del ExoPlayer antes de crear el nuevo, en la recuperación de
         *  `ERROR_CODE_DECODER_INIT_FAILED`. Deja que los `CCodec` y la conexión de la Surface se
         *  liberen de verdad antes de que el player nuevo cree sus códecs. */
        const val DECODER_INIT_RETRY_DELAY_MS = 500L
        /** Tiempo para dar por buena una reconexión antes de pasar al siguiente intento. */
        const val RECONNECT_VERIFY_MS = 8_000L
        /** Mínimo desde el re-prepare antes de aceptar READY+playing como "recuperado" (evita transitorios). */
        const val MIN_RECONNECT_SETTLE_MS = 1_000L
        /** Si hubo un onPlayerError hace menos de esto, PlayerManager ya gestiona: el watchdog no duplica. */
        const val ERROR_HANDOFF_WINDOW_MS = 10_000L
        /** Gracia tras un `seek()`: el watchdog no cuenta stall mientras rebufferiza. */
        const val SEEK_GRACE_MS = 8_000L
        /** Un canal LIVE cuyo contenido resulta ser un vídeo finito con duración < esto se reproduce
         *  en bucle (`seekTo(0)`) en vez de reconectar. Por encima se asume "trozo de directo" y se
         *  reconecta al live edge. 6 h cubre pelis largas; los trozos de directo suelen ser < 1 h. */
        const val LOOP_MAX_DURATION_MS = 6L * 60L * 60L * 1_000L

        // Los umbrales de buffer (min/max/forPlayback/afterRebuffer) los define ahora
        // com.trama.trama.player.core.BufferPolicy a partir de `playbackBufferMode`.
    }
}
