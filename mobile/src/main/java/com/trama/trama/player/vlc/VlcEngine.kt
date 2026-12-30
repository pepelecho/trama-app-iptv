package com.trama.trama.player.vlc

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.trama.trama.core.util.AppLocale
import com.trama.trama.core.util.TramaLog
import com.trama.trama.data.local.ChannelDecoderStore
import com.trama.trama.data.local.ChannelOptionsStore
import com.trama.trama.data.local.ChannelPlaybackPrefsStore
import com.trama.trama.data.local.model.AudioDecoderMode
import com.trama.trama.data.local.model.PlaybackBufferMode
import com.trama.trama.data.local.model.VideoDecoderMode
import com.trama.trama.data.local.model.VideoRenderEngine
import com.trama.trama.data.repository.WatchHistoryRepository
import com.trama.trama.data.local.model.PlayerEngineType
import com.trama.trama.player.core.EngineDecodePolicy
import com.trama.trama.player.core.MediaRequest
import com.trama.trama.player.core.PlaybackDeviceType
import com.trama.trama.player.core.PlaybackState
import com.trama.trama.player.core.PlayerEngine
import com.trama.trama.player.core.PlayerEvent
import com.trama.trama.player.core.PlayerEventListener
import com.trama.trama.player.model.AspectRatioMode
import com.trama.trama.player.model.AudioTrack
import com.trama.trama.player.model.StreamStats
import com.trama.trama.player.model.SubtitleTrack
import com.trama.trama.player.model.VideoTrack
import com.trama.trama.player.util.PlayerSubtitleTracks
import com.trama.trama.player.util.PlayerTrackNames
import com.trama.trama.player.utils.StreamAnalyzer
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.util.VLCVideoLayout
import java.util.concurrent.CopyOnWriteArrayList
import androidx.core.net.toUri
import com.trama.trama.player.utils.ChannelFailureTracker

class VlcEngine(
    context: Context,
    private val globalDecoderModeProvider: () -> VideoDecoderMode,
    private val globalAudioDecoderModeProvider: () -> AudioDecoderMode,
    private val bufferModeProvider: () -> PlaybackBufferMode,
    private val renderEngineProvider: () -> VideoRenderEngine,
    private val liveFastZapProvider: () -> Boolean,
    private val channelDecoderStore: ChannelDecoderStore,
    private val channelPlaybackPrefsStore: ChannelPlaybackPrefsStore,
    private val channelOptionsStore: ChannelOptionsStore,
    private val failureTracker: ChannelFailureTracker = ChannelFailureTracker()
) : PlayerEngine {

    private val appContext = context.applicationContext
    private val deviceType: PlaybackDeviceType =
        PlaybackDeviceType.of(AppLocale.isTelevision(appContext))
    private val mainHandler = Handler(Looper.getMainLooper())
    private val streamProfileCache = mutableMapOf<String, StreamAnalyzer.StreamProfile>()

    private var libVlc: LibVLC? = null
    private var mediaPlayer: MediaPlayer? = null

    // --- Precalentamiento de LibVLC ---
    // Construir `LibVLC` carga el bundle de CA del sistema por GnuTLS (~200-300ms en
    // el primer canal). Ese coste se paga UNA vez por instancia; el zapping reutiliza
    // la instancia y por eso va mucho más rápido que abrir el primer canal. `warmup()`
    // adelanta esa construcción a un hilo de fondo mientras la Activity se monta, y
    // `ensurePlayer()` "adopta" el objeto si el modo de decoder coincide. Solo hay UNA
    // instancia LibVLC viva a la vez: `warmLibVlc` es un traspaso pendiente, no un 2º
    // motor, y `warmLock` serializa el traspaso con la creación en `ensurePlayer`.
    private val warmLock = Any()
    @Volatile private var warmLibVlc: LibVLC? = null
    private var warmUsedSoftwareVideo = false
    private var warmUsedSoftwareAudio = false

    private var videoLayout: VLCVideoLayout? = null
    private var state = PlaybackState.IDLE
    private val listeners = CopyOnWriteArrayList<PlayerEventListener>()
    private var currentRequest: MediaRequest? = null
    private var currentUrl: String? = null
    private var aspectRatioMode = AspectRatioMode.ORIGINAL
    private var pendingMedia: Media? = null
    private var audioDelayMs = 0L
    private var subtitleDelayMs = 0L

    private var sessionUseSoftwareVideo: Boolean? = null
    private var sessionUseSoftwareAudio: Boolean? = null
    private var videoFallbackAttempted = false
    private var audioFallbackAttempted = false
    private var selectedSubtitleTrackId: Int = ChannelPlaybackPrefsStore.SUBTITLE_TRACK_OFF
    private var voutCount = 0
    private var healthCheckGeneration = 0
    private var trackPollGeneration = 0
    private var playStartedAtMs = 0L
    private val healthCheckRunnables = mutableListOf<Runnable>()
    private val trackPollRunnables = mutableListOf<Runnable>()
    private var lastPlaybackPositionMs = 0L
    private var playbackStuckCheckGeneration = 0
    private var firstPlayPositionReceivedMs = 0L  // Detectar si stream NUNCA comenzó
    private var playbackSuccessConfirmed = false

    private val vlcEventListener = VlcEventListener(
        dispatch = ::dispatch,
        updateState = { state = it },
        onVout = { count ->
            voutCount = count
            if (count > 0) {
                dispatch(PlayerEvent.VideoOutput(count))
                refreshVideoSurfaces()
                // El vout (salida de vídeo nativa) se acaba de crear -- vuelve con sus propios
                // aspectRatio/scale por defecto, ignorando lo que se hubiera fijado en
                // setMedia() ANTES de que este vout existiera (por eso el aspecto guardado se
                // quedaba en memoria/UI pero no se veía aplicado en la imagen). Reaplicar aquí,
                // con el vout ya creado, es lo que de verdad lo hace visible.
                setAspectRatio(aspectRatioMode)
            }
        },
        onPlaying = {
            mediaPlayer?.let(VlcDiagnostics::logTracks)
            applySyncDelays()
            restoreSubtitleSelection()
            dispatchTracksChanged()
            scheduleTrackPolling()
            beginPlaybackHealthMonitoring()

            // Schedule confirmación de éxito: si lleva 10s sin fallos, resetear tracker
            playbackSuccessConfirmed = false
            mainHandler.postDelayed({
                if (state == PlaybackState.PLAYING && !playbackSuccessConfirmed) {
                    playbackSuccessConfirmed = true
                    val url = currentUrl ?: return@postDelayed
                    TramaLog.d(TAG, "✅ Playback stable after 10s - resetting failure tracker for ${currentUrl?.take(50)}...")
                    failureTracker.resetChannel(url)
                }
            }, 10_000L)
        },
        onEsChanged = {
            mediaPlayer?.let(VlcDiagnostics::logTracks)
            restoreSubtitleSelection()
            dispatchTracksChanged()
            if (currentRequest?.isLive == true) {
                // Solo reprograma los checks de fallback de decoder; el stuck-check
                // (congelación/audio) corre de forma continua desde beginPlaybackHealthMonitoring
                // y no debe reiniciarse en cada cambio de ES.
                scheduleDecoderFallbackChecks()
            }
        },
        onEncounteredError = {
            when {
                canAutoVideoFallback() -> attemptVideoSoftwareFallback(reason = "EncounteredError")
                canAutoAudioFallback() -> attemptAudioSoftwareFallback(reason = "EncounteredError")
                else -> false
            }
        },
        onEndReached = {
            val elapsed = SystemClock.elapsedRealtime() - playStartedAtMs
            when {
                elapsed < EARLY_END_MAX_MS && canAutoVideoFallback() ->
                    attemptVideoSoftwareFallback(reason = "EarlyEndReached@${elapsed}ms")

                elapsed < EARLY_END_MAX_MS && canAutoAudioFallback() ->
                    attemptAudioSoftwareFallback(reason = "EarlyEndReached@${elapsed}ms")

                currentRequest?.isLive == true -> {
                    // Un canal en DIRECTO no debería "terminar" nunca de forma natural:
                    // EndReached aquí significa que el servidor cortó la conexión (socket
                    // cerrado). Lo tratamos como caída de red para que dispare el mismo
                    // flujo de reconexión (loader inmediato) en vez de marcar el canal
                    // como reproducción finalizada, que dejaba la pantalla congelada
                    // sin loader y sin reintentos.
                    TramaLog.w(TAG, "🔴 EndReached en directo @${elapsed}ms - tratando como caída de conexión")
                    dispatch(PlayerEvent.Error("Live stream ended unexpectedly", Exception("EndReached on live")))
                    true
                }

                else -> false
            }
        }
    )

    override fun attachVideoLayout(layout: VLCVideoLayout) {
        videoLayout = layout
        ensureViewsAttached(forceReattach = true)
    }

    override fun detachVideoLayout() {
        mediaPlayer?.detachViews()
        videoLayout = null
    }

    override fun warmup(url: String) {
        // Construir SOLO el objeto LibVLC en background (es lo caro: carga de CA por
        // GnuTLS). El MediaPlayer y el attach de vistas se hacen luego en ensurePlayer(),
        // en el hilo main, que adopta esta instancia si el modo de decoder coincide.
        // No abre ninguna conexión de red (no se le asigna Media).
        if (libVlc != null) return          // ya hay motor vivo, no hay nada que precalentar
        if (warmLibVlc != null) return       // ya precalentado

        Thread {
            val instance = try {
                LibVLC(
                    appContext,
                    VlcOptions.build(
                        url = url,
                        isLive = true,
                        useSoftwareVideoDecoder = false,
                        useSoftwareAudioDecoder = false,
                        bufferMode = bufferModeProvider()
                    )
                )
            } catch (e: Exception) {
                TramaLog.w(TAG, "warmup: no se pudo precalentar LibVLC", e)
                return@Thread
            }
            val kept = synchronized(warmLock) {
                if (libVlc == null && warmLibVlc == null) {
                    warmUsedSoftwareVideo = false
                    warmUsedSoftwareAudio = false
                    warmLibVlc = instance
                    true
                } else {
                    false
                }
            }
            if (kept) {
                TramaLog.d(TAG, "warmup: LibVLC precalentado listo")
            } else {
                instance.release()  // alguien se adelantó: no dejar la instancia colgada
            }
        }.start()
    }

    override fun setMedia(request: MediaRequest, url: String) {
        val setMediaStartMs = System.currentTimeMillis()
        TramaLog.d(TAG, ">>> setMedia START for ${request.title} @ ${System.currentTimeMillis()}")
        com.trama.trama.core.net.NetTrace.beginChannel("LibVLC", request.title, url)
        com.trama.trama.core.net.NetTrace.note(
            "libvlc", url,
            "red nativa de LibVLC: redirecciones/CDN no visibles aquí (ver DNS)"
        )

        // ZAPPING RÁPIDO: si el canal anterior seguía abriéndose/bufferizando (no
        // había llegado a reproducirse de verdad, state != PLAYING) y ahora lo
        // sustituye un zap nuevo, hay que cerrar sus procesos en segundo plano
        // ANTES de abrir el siguiente. Reasignar `.media` sobre un MediaPlayer que
        // sigue "Opening" (el fast-path normal, pensado para cuando el canal
        // anterior YA estaba establemente reproduciendo) deja hilos/eventos
        // nativos del canal anterior a medias - y entonces ni siquiera canales que
        // funcionan bien pueden reproducirse después. Liberar y recrear el
        // MediaPlayer/LibVLC aquí es más lento que el fast-path, pero solo se
        // paga en esta situación degradada (zapear más rápido de lo que tarda el
        // canal anterior en abrir), no en el caso normal de un solo cambio.
        val previousLoadStillInFlight = mediaPlayer != null && state != PlaybackState.PLAYING
        if (previousLoadStillInFlight) {
            TramaLog.w(
                TAG,
                "⚡ Zap rápido: \"${currentRequest?.title}\" seguía abriéndose (state=$state) - cerrando antes de abrir \"${request.title}\""
            )
            cancelPlaybackHealthChecks()
            cancelTrackPolling()
            releaseInternalKeepListeners()
        }

        ChannelLoadTiming.onSetMediaStart()
        currentRequest = request
        currentUrl = url
        val channelKey = ChannelKeys.fromUrl(url)
        selectedSubtitleTrackId = channelPlaybackPrefsStore.getSubtitleTrackId(channelKey)
        audioDelayMs = channelPlaybackPrefsStore.getAudioDelayMs(channelKey)
        subtitleDelayMs = channelPlaybackPrefsStore.getSubtitleDelayMs(channelKey)
        videoFallbackAttempted = false
        audioFallbackAttempted = false
        voutCount = 0
        playbackSuccessConfirmed = false
        cancelPlaybackHealthChecks()
        cancelTrackPolling()

        val resolveStartMs = System.currentTimeMillis()
        val useSoftwareVideo = resolveUseSoftwareVideo(url)
        val useSoftwareAudio = resolveUseSoftwareAudio(url)
        val resolveMs = System.currentTimeMillis() - resolveStartMs
        TramaLog.d(TAG, "  └─ resolveDecoders: ${resolveMs}ms")
        val sameDecoderSession = sessionUseSoftwareVideo == useSoftwareVideo &&
            sessionUseSoftwareAudio == useSoftwareAudio
        val isLiveZap = request.isLive &&
            liveFastZapProvider() &&
            currentRequest?.isLive == true &&
            currentUrl != null &&
            mediaPlayer != null &&
            sessionUseSoftwareVideo != null &&
            sameDecoderSession

        if (sessionUseSoftwareVideo != null && !sameDecoderSession) {
            releaseInternalKeepListeners()
        }
        sessionUseSoftwareVideo = useSoftwareVideo
        sessionUseSoftwareAudio = useSoftwareAudio

        val ensureStartMs = System.currentTimeMillis()
        ensurePlayer(request, url)
        val ensureMs = System.currentTimeMillis() - ensureStartMs
        TramaLog.d(TAG, "  └─ ensurePlayer: ${ensureMs}ms")

        val player = mediaPlayer ?: return
        if (videoLayout == null) return

        ensureViewsAttached(forceReattach = false)
        vlcEventListener.reset()

        val createStartMs = System.currentTimeMillis()
        pendingMedia?.release()
        pendingMedia = createMedia(url, request, isLiveZap).also { media ->
            val createMs = System.currentTimeMillis() - createStartMs
            TramaLog.d(TAG, "  └─ createMedia: ${createMs}ms")
            // OPTIMIZACIÓN EXTREMA: Evitar stop() SIEMPRE QUE SEA POSIBLE
            // stop() es MUY bloqueante (~200-300ms) esperando que LibVLC cierre sockets
            // Estrategia: SOLO hacer stop() si definitivamente estamos en non-live y reproduciendo
            val shouldStop = !request.isLive && (mediaPlayer?.isPlaying == true)

            if (!shouldStop) {
                // FAST PATH: Sin stop() (99% del caso en Live TV)
                player.media = media
            } else {
                // SLOW PATH: Solo para non-live cuando está reproduciendo
                player.stop()
                player.media = media
            }
        }
        player.setVideoTrackEnabled(true)
        setAspectRatio(aspectRatioMode)
        reconcileSubtitleSelection()
        applySyncDelays()

        VlcDiagnostics.logDecoderMode(
            softwareVideo = useSoftwareVideo,
            softwareAudio = useSoftwareAudio,
            textureView = useTextureView()
        )
        VlcDiagnostics.logTracks(player)

        dispatch(PlayerEvent.MediaChanged(request.title))

        // Instrumentación de timing
        val playerRecreated = sessionUseSoftwareVideo != null && !sameDecoderSession
        val totalMs = System.currentTimeMillis() - setMediaStartMs
        ChannelLoadTiming.onSetMediaEnd(isLiveZap, playerRecreated)
        TramaLog.d(TAG, "<<< setMedia END (total: ${totalMs}ms, isLiveZap=$isLiveZap, playerRecreated=$playerRecreated)")
    }

    override fun play() {
        val playStartMs = System.currentTimeMillis()
        TramaLog.d(TAG, ">>> play START @ ${System.currentTimeMillis()}")

        val player = mediaPlayer ?: return
        if (videoLayout == null) return

        ensureViewsAttached(forceReattach = false)
        ChannelLoadTiming.onMediaPlayerPlay()
        player.play()
        refreshVideoSurfaces()

        val playMs = System.currentTimeMillis() - playStartMs
        TramaLog.d(TAG, "<<< play END (${playMs}ms)")
    }

    override fun pause() {
        mediaPlayer?.pause()
    }

    override fun isPlaying(): Boolean {
        val player = mediaPlayer ?: return false
        return runCatching { player.isPlaying }.getOrDefault(false)
    }

    override fun stop() {
        cancelPlaybackHealthChecks()
        cancelTrackPolling()
        mediaPlayer?.stop()
        state = PlaybackState.STOPPED
        dispatch(PlayerEvent.StateChanged(PlaybackState.STOPPED))
    }

    override fun hardStop() {
        TramaLog.d(TAG, "hardStop(): liberando MediaPlayer/LibVLC nativos (cierra la conexión HTTP actual)")
        cancelPlaybackHealthChecks()
        cancelTrackPolling()
        detachVideoLayout()
        // release() (no stop()) es la única operación pública que fuerza al hilo
        // nativo de entrada/red a terminar y liberar el socket: stop() en LibVLC
        // solo solicita la parada de forma asíncrona y puede tardar en completarse
        // en streams de red, dejando la conexión abierta unos instantes.
        releaseInternalKeepListeners()
        discardWarmInstance()
        sessionUseSoftwareVideo = null
        sessionUseSoftwareAudio = null
        state = PlaybackState.STOPPED
        dispatch(PlayerEvent.StateChanged(PlaybackState.STOPPED))
        TramaLog.d(TAG, "hardStop(): motor liberado, conexión IPTV cerrada")
    }

    /** Libera la instancia LibVLC precalentada por warmup() si sigue sin usarse. */
    private fun discardWarmInstance() {
        synchronized(warmLock) {
            warmLibVlc?.release()
            warmLibVlc = null
        }
    }

    override fun seek(positionMs: Long) {
        mediaPlayer?.time = positionMs.coerceAtLeast(0L)
    }

    override fun getPositionMs(): Long = mediaPlayer?.time ?: 0L

    override fun getDurationMs(): Long = mediaPlayer?.length ?: 0L

    override fun setVolume(volume: Int) {
        mediaPlayer?.volume = volume.coerceIn(0, 100)
    }

    override fun getVolume(): Int = mediaPlayer?.volume ?: 100

    override fun setPlaybackSpeed(speed: Float) {
        mediaPlayer?.rate = speed.coerceIn(0.25f, 4f)
    }

    override fun setAspectRatio(mode: AspectRatioMode) {
        aspectRatioMode = mode
        val player = mediaPlayer ?: return
        when (mode) {
            AspectRatioMode.ORIGINAL -> {
                player.aspectRatio = null
                player.scale = 0f
            }

            AspectRatioMode.FIT_16_9 -> {
                player.aspectRatio = "16:9"
                player.scale = 0f
            }

            AspectRatioMode.FIT_4_3 -> {
                player.aspectRatio = "4:3"
                player.scale = 0f
            }

            AspectRatioMode.FILL,
            AspectRatioMode.STRETCH -> {
                player.aspectRatio = null
                player.scale = 0f
            }

            AspectRatioMode.ZOOM -> {
                player.aspectRatio = null
                player.scale = 1.25f
            }

            AspectRatioMode.CROP -> {
                player.aspectRatio = null
                player.scale = 1.5f
            }
        }
    }

    override fun selectAudioTrack(trackId: Int) {
        mediaPlayer?.setAudioTrack(trackId)
        dispatchTracksChanged()
    }

    override fun selectVideoTrack(trackId: Int) {
        mediaPlayer?.videoTrack = trackId
        dispatchTracksChanged()
    }

    override fun selectSubtitleTrack(trackId: Int) {
        selectedSubtitleTrackId = trackId
        currentChannelKey()?.let { channelPlaybackPrefsStore.setSubtitleTrackId(it, trackId) }
        applySubtitleSelection(trackId)
        dispatchTracksChanged()
    }

    override fun disableSubtitles() {
        selectedSubtitleTrackId = ChannelPlaybackPrefsStore.SUBTITLE_TRACK_OFF
        currentChannelKey()?.let {
            channelPlaybackPrefsStore.setSubtitleTrackId(it, ChannelPlaybackPrefsStore.SUBTITLE_TRACK_OFF)
        }
        applySubtitleSelection(ChannelPlaybackPrefsStore.SUBTITLE_TRACK_OFF)
        dispatchTracksChanged()
    }

    override fun disableAudio() {
        mediaPlayer?.setAudioTrack(-1)
        dispatchTracksChanged()
    }

    override fun getAudioDelayMs(): Long = audioDelayMs

    override fun setAudioDelayMs(delayMs: Long) {
        audioDelayMs = delayMs
        currentChannelKey()?.let { channelPlaybackPrefsStore.setAudioDelayMs(it, delayMs) }
        applySyncDelays()
    }

    override fun getSubtitleDelayMs(): Long = subtitleDelayMs

    override fun setSubtitleDelayMs(delayMs: Long) {
        subtitleDelayMs = delayMs
        currentChannelKey()?.let { channelPlaybackPrefsStore.setSubtitleDelayMs(it, delayMs) }
        applySyncDelays()
    }

    override fun takeSnapshot(): Bitmap? = null

    override fun getState(): PlaybackState = state

    override fun addListener(listener: PlayerEventListener) {
        listeners.add(listener)
    }

    override fun removeListener(listener: PlayerEventListener) {
        listeners.remove(listener)
    }

    override fun release() {
        cancelPlaybackHealthChecks()
        cancelTrackPolling()
        detachVideoLayout()
        pendingMedia?.release()
        pendingMedia = null
        mediaPlayer?.setEventListener(null)
        mediaPlayer?.release()
        mediaPlayer = null
        libVlc?.release()
        libVlc = null
        discardWarmInstance()
        state = PlaybackState.IDLE
        sessionUseSoftwareVideo = null
        sessionUseSoftwareAudio = null
        listeners.clear()
    }

    override fun prepareMediaInBackground(request: MediaRequest) {
        // Pre-prepara un media en background sin reproducirlo
        // Esto permite que cuando el usuario cambie a este canal,
        // la preparación ya esté lista y el zapping sea más rápido
        Thread {
            try {
                val url = request.url.trim().takeIf { it.isNotEmpty() } ?: return@Thread
                // Solo crear el Media, no reproducirlo
                val profile = streamProfileCache.getOrPut(url) {
                    StreamAnalyzer.analyze(
                        url = url,
                        isLive = request.isLive,
                        bufferMode = bufferModeProvider()
                    )
                }
                // Pre-análisis completado y cacheado para uso futuro
                TramaLog.d(TAG, "Prepared media in background for ${request.title} (${url.take(50)}...)")
            } catch (e: Exception) {
                TramaLog.w(TAG, "Failed to prepare media in background for ${request.title}", e)
            }
        }.start()
    }

    private fun ensurePlayer(request: MediaRequest, url: String) {
        if (libVlc != null && mediaPlayer != null) return
        // El bloque de creación va bajo warmLock para serializarlo con el traspaso de
        // la instancia precalentada de warmup(). Solo la PRIMERA apertura entra aquí
        // (los zaps reutilizan la instancia y salen en la línea de arriba), así que la
        // contención máxima es "el hilo main espera a que warmup termine de construir"
        // — el mismo coste que hoy se paga siempre en el hilo main, nunca peor.
        synchronized(warmLock) {
            if (libVlc != null && mediaPlayer != null) return
            releaseInternalKeepListeners()
            val useSoftwareVideo = sessionUseSoftwareVideo == true
            val useSoftwareAudio = sessionUseSoftwareAudio == true
            val bufferMode = bufferModeProvider()

            val warm = warmLibVlc
            warmLibVlc = null
            libVlc = if (warm != null &&
                warmUsedSoftwareVideo == useSoftwareVideo &&
                warmUsedSoftwareAudio == useSoftwareAudio
            ) {
                TramaLog.d(TAG, "ensurePlayer: reutilizando LibVLC precalentado (ahorra la carga de CA)")
                warm
            } else {
                warm?.release()  // modo de decoder distinto: no sirve, construir a medida
                LibVLC(
                    appContext,
                    VlcOptions.build(
                        url = url,
                        userAgent = request.userAgent,
                        isLive = request.isLive,
                        useSoftwareVideoDecoder = useSoftwareVideo,
                        useSoftwareAudioDecoder = useSoftwareAudio,
                        bufferMode = bufferMode
                    )
                )
            }
            mediaPlayer = MediaPlayer(libVlc).apply {
                setEventListener(vlcEventListener)
            }
        }
        ensureViewsAttached(forceReattach = true)
        setAspectRatio(aspectRatioMode)
    }

    private fun createMedia(url: String, request: MediaRequest, isLiveZap: Boolean = false): Media {
        val media = Media(libVlc, url.toUri())
        applyMediaOptions(media, url, request, isLiveZap)
        return media
    }

    private fun applyMediaOptions(media: Media, url: String, request: MediaRequest, isLiveZap: Boolean = false) {
        // Usar caché de perfil de stream para evitar re-análisis
        var profile = streamProfileCache.getOrPut(url) {
            StreamAnalyzer.analyze(
                url = url,
                isLive = request.isLive,
                bufferMode = bufferModeProvider()
            )
        }

        // Buffer dinámico: Si el canal ha presentado problemas, aumentar buffer automáticamente
        val bufferMultiplier = failureTracker.getBufferMultiplier(url)
        if (bufferMultiplier > 1.0f && request.isLive) {
            profile = profile.copy(
                networkCachingMs = (profile.networkCachingMs * bufferMultiplier).toInt(),
                liveCachingMs = (profile.liveCachingMs * bufferMultiplier).toInt()
            )
            TramaLog.d(TAG, "Aumentado buffer para ${request.title}: multiplier=$bufferMultiplier")
        }

        val useSoftwareVideo = sessionUseSoftwareVideo == true
        val useSoftwareAudio = sessionUseSoftwareAudio == true
        // Log de selección/inicialización (una línea por apertura de canal, NO por frame).
        run {
            val res = EngineDecodePolicy.resolve(
                engine = PlayerEngineType.LIBVLC,
                decodeMode = globalDecoderModeProvider(),
                deviceType = deviceType,
            )
            TramaLog.d(
                TAG,
                "${res.logLine()} effectiveVideoPath=${if (useSoftwareVideo) "SOFTWARE(:hwdec=none)" else "HARDWARE(:hwdec=mediacodec)"} " +
                    "effectiveAudioPath=${if (useSoftwareAudio) "SOFTWARE" else "HARDWARE"}"
            )
        }
        when {
            useSoftwareVideo -> {
                media.setHWDecoderEnabled(false, false)
                media.addOption(":hwdec=none")
                media.addOption(":avcodec-hw=none")
            }

            useSoftwareAudio -> {
                media.setHWDecoderEnabled(true, false)
                media.addOption(":hwdec=mediacodec_all,mediacodec,none")
                media.addOption(":avcodec-hw=none")
            }

            else -> {
                media.setHWDecoderEnabled(true, false)
                media.addOption(":hwdec=mediacodec_all,mediacodec,none")
            }
        }
        // FASE A: Reducir network-caching en fast-zap (300ms en lugar de 700ms)
        // Riesgo: BAJO - 300ms buffer aún cubre jitter de red
        // Beneficio: ~300-400ms más rápido en play→VOUT para canales rápidos
        val (networkCaching, liveCaching) = if (isLiveZap) {
            300 to 300  // Fast-zap: buffer más agresivo
        } else {
            profile.networkCachingMs to profile.liveCachingMs  // Non-fast-zap: mantener config normal
        }
        media.addOption(":network-caching=$networkCaching")
        media.addOption(":live-caching=$liveCaching")
        media.addOption(":file-caching=${profile.fileCachingMs}")
        media.addOption(":network-timeout=8000")
        if (!request.isLive && request.startPositionMs >= WatchHistoryRepository.MIN_RESUME_POSITION_MS) {
            val startSeconds = request.startPositionMs / 1000.0
            media.addOption(":start-time=$startSeconds")
        }
        if (profile.useRtspTcp) {
            media.addOption(":rtsp-tcp")
        }
        media.addOption(":sub-autodetect-file")
        media.addOption(":sub-autodetect-fuzzy=1")
        media.addOption(":subsdec-encoding=UTF-8")
        media.addOption(":subsdec-format=auto")
        val userAgent = VlcOptions.resolveUserAgent(request.userAgent)
        media.addOption(":http-user-agent=$userAgent")
        val referer = StreamAnalyzer.refererForUrl(url)
        referer?.let { media.addOption(":http-referrer=$it") }
        VlcDiagnostics.logHttpConfig(userAgent, referer)
        VlcDiagnostics.logStreamProfile(profile)
    }

    private fun resolveUseSoftwareVideo(url: String): Boolean =
        DecoderResolver.useSoftwareDecoder(
            url = url,
            channelOptionsKey = currentRequest?.channelOptionsKey.orEmpty(),
            globalMode = globalDecoderModeProvider(),
            channelDecoderStore = channelDecoderStore,
            channelOptionsStore = channelOptionsStore
        )

    private fun resolveUseSoftwareAudio(url: String): Boolean =
        DecoderResolver.useSoftwareAudioDecoder(
            url = url,
            channelOptionsKey = currentRequest?.channelOptionsKey.orEmpty(),
            globalMode = globalAudioDecoderModeProvider(),
            channelDecoderStore = channelDecoderStore,
            channelOptionsStore = channelOptionsStore
        )

    private fun canAutoVideoFallback(): Boolean =
        sessionUseSoftwareVideo != true &&
            !videoFallbackAttempted &&
            DecoderResolver.allowsAutoFallback(globalDecoderModeProvider())

    private fun canAutoAudioFallback(): Boolean =
        sessionUseSoftwareAudio != true &&
            !audioFallbackAttempted &&
            DecoderResolver.allowsAudioAutoFallback(globalAudioDecoderModeProvider())

    private fun canAutoFallback(): Boolean = canAutoVideoFallback() || canAutoAudioFallback()

    private fun attemptVideoSoftwareFallback(reason: String): Boolean {
        if (!canAutoVideoFallback()) return false

        val url = currentUrl ?: return false
        val channelKey = ChannelKeys.fromUrl(url)
        channelDecoderStore.markSoftware(channelKey)
        sessionUseSoftwareVideo = true
        sessionUseSoftwareAudio = true
        videoFallbackAttempted = true

        TramaLog.w(TAG, "Hardware video decode failed ($reason), retrying with software for $channelKey")
        return retryPlaybackAfterDecoderChange()
    }

    private fun attemptAudioSoftwareFallback(reason: String): Boolean {
        if (!canAutoAudioFallback()) return false

        val url = currentUrl ?: return false
        val channelKey = ChannelKeys.fromUrl(url)
        channelDecoderStore.markSoftwareAudio(channelKey)
        sessionUseSoftwareAudio = true
        audioFallbackAttempted = true

        TramaLog.w(TAG, "Hardware audio decode failed ($reason), retrying with software audio for $channelKey")
        return retryPlaybackAfterDecoderChange()
    }

    private fun retryPlaybackAfterDecoderChange(): Boolean {
        val url = currentUrl ?: return false
        val request = currentRequest ?: return false
        val player = mediaPlayer ?: return false

        cancelPlaybackHealthChecks()
        cancelTrackPolling()

        dispatch(PlayerEvent.DecoderFallback(request.title))

        player.stop()
        pendingMedia?.release()
        pendingMedia = null

        releaseInternalKeepListeners()
        ensurePlayer(request, url)

        val newPlayer = mediaPlayer ?: return true
        vlcEventListener.reset()
        voutCount = 0

        ensureViewsAttached(forceReattach = true)
        pendingMedia = createMedia(url, request).also { media ->
            newPlayer.media = media
        }
        newPlayer.setVideoTrackEnabled(true)
        setAspectRatio(aspectRatioMode)

        VlcDiagnostics.logDecoderMode(
            softwareVideo = sessionUseSoftwareVideo == true,
            softwareAudio = sessionUseSoftwareAudio == true,
            textureView = useTextureView()
        )
        VlcDiagnostics.logTracks(newPlayer)

        newPlayer.play()
        refreshVideoSurfaces()
        return true
    }

    private fun beginPlaybackHealthMonitoring() {
        if (currentRequest?.isLive != true) return
        playStartedAtMs = SystemClock.elapsedRealtime()
        cancelPlaybackHealthChecks()
        // Checks de fallback HW→SW (solo si el modo de decoder lo permite)
        scheduleDecoderFallbackChecks()
        // CRÍTICO: detección de congelación/audio silencioso/stream caído.
        // Debe correr SIEMPRE para live TV, independientemente de si el fallback
        // de decoder está disponible o no (canAutoFallback() es sobre HW/SW decoding,
        // no tiene relación con la salud de la conexión de red).
        schedulePlaybackStuckCheck()
    }

    private fun scheduleDecoderFallbackChecks() {
        if (!canAutoFallback()) return
        healthCheckGeneration++
        healthCheckRunnables.forEach(mainHandler::removeCallbacks)
        healthCheckRunnables.clear()
        val generation = healthCheckGeneration
        HEALTH_CHECK_DELAYS_MS.forEach { delayMs ->
            val check = Runnable {
                if (generation != healthCheckGeneration) return@Runnable
                evaluatePlaybackHealth(delayMs)
            }
            healthCheckRunnables += check
            mainHandler.postDelayed(check, delayMs)
        }
    }

    private fun schedulePlaybackStuckCheck() {
        val generation = ++playbackStuckCheckGeneration
        firstPlayPositionReceivedMs = System.currentTimeMillis()

        val checkRunnable = object : Runnable {
            private var checksWithoutProgress = 0
            private var lastDisplayedPictures = -1
            private var neverStartedReported = false

            // NOTA DE ARQUITECTURA: este detector SOLO reporta problemas
            // (dispatch de PlayerEvent.Error) y recuperaciones espontáneas
            // (dispatch de StateChanged(PLAYING)). NO decide él mismo cuándo
            // mostrar el loader ni cuándo reconectar de verdad - esa
            // temporización (loader inmediato, "reconectando" solo tras varios
            // segundos persistiendo el problema) vive centralizada en
            // PlayerManager.handlePlaybackFailure(), para que sea consistente
            // sin importar qué señal disparó el aviso.

            override fun run() {
                if (generation != playbackStuckCheckGeneration) return

                val player = mediaPlayer ?: return
                val currentPos = runCatching { player.time }.getOrNull() ?: return
                val elapsedSincePlay = System.currentTimeMillis() - firstPlayPositionReceivedMs
                val url = currentUrl ?: return
                val request = currentRequest ?: return

                // Detectar tracks disponibles
                val hasVideoTrack = player.currentVideoTrack != null || player.videoTracks?.isNotEmpty() == true

                // IMPORTANTE: en directo, player.time puede seguir "avanzando" (por
                // extrapolación del reloj PCR/DTS) aunque la imagen esté realmente
                // congelada esperando datos - por eso NO es fiable como única señal de
                // congelación. displayedPictures es el contador real de fotogramas
                // efectivamente pintados en pantalla: si no avanza, la imagen está
                // congelada de verdad, tenga lo que tenga "time".
                val stats = runCatching { player.media?.stats }.getOrNull()
                val displayedPictures = stats?.displayedPictures ?: -1
                val picturesStatsAvailable = hasVideoTrack && displayedPictures >= 0
                val videoFrozen = if (picturesStatsAvailable) {
                    displayedPictures == lastDisplayedPictures
                } else {
                    // Sin stats de vídeo disponibles (p.ej. canal solo-audio): usar la
                    // posición como respaldo.
                    currentPos == lastPlaybackPositionMs
                }

                // CASO 1: Stream NUNCA comenzó (pos=0 después de 4+ segundos)
                if (currentPos == 0L && elapsedSincePlay > 4_000L && state == PlaybackState.PLAYING) {
                    if (!neverStartedReported) {
                        neverStartedReported = true
                        TramaLog.w(TAG, "🔴 Stream never started after ${elapsedSincePlay}ms")
                        failureTracker.recordNeverStarted(url)
                        if (request.isLive) {
                            dispatch(PlayerEvent.Error("Stream never started", Exception("Never started")))
                        }
                    }
                    mainHandler.postDelayed(this, 1_000L)
                    return
                }

                // CASO 3: Vídeo congelado de verdad (displayedPictures sin avanzar; ver
                // arriba por qué NO usamos solo player.time).
                if (videoFrozen && currentPos > 0L && state == PlaybackState.PLAYING) {
                    checksWithoutProgress++
                    TramaLog.d(TAG, "⚠️ Video freeze: pos=${currentPos}ms, displayedPictures=$displayedPictures, checks=$checksWithoutProgress")

                    if (checksWithoutProgress == 1) {
                        TramaLog.w(TAG, "🔴 Posible congelación de vídeo detectada at ${currentPos}ms")
                        failureTracker.recordVideoFreeze(url)
                        if (request.isLive) {
                            dispatch(PlayerEvent.Error("Video frozen", Exception("Frozen")))
                        }
                    }
                } else {
                    if (checksWithoutProgress > 0) {
                        // Se recuperó solo: ocultar el loader sin haber reconectado.
                        TramaLog.d(TAG, "✅ Vídeo recuperado (${checksWithoutProgress}s) sin reconexión forzada")
                        dispatch(PlayerEvent.StateChanged(PlaybackState.PLAYING))
                    }
                    checksWithoutProgress = 0
                }
                lastPlaybackPositionMs = currentPos
                if (picturesStatsAvailable) {
                    lastDisplayedPictures = displayedPictures
                }

                // Chequear CADA SEGUNDO para detectar fallos inmediatamente
                mainHandler.postDelayed(this, 1_000L)
            }
        }
        lastPlaybackPositionMs = 0L
        mainHandler.postDelayed(checkRunnable, 1_000L)
    }

    private fun evaluatePlaybackHealth(elapsedMs: Long) {
        if (!canAutoFallback()) return
        if (state != PlaybackState.PLAYING) return
        val player = mediaPlayer ?: return
        val layout = videoLayout
        if (layout == null || layout.width == 0 || layout.height == 0) return
        val isLive = currentRequest?.isLive == true

        val hasVideoTrack = player.currentVideoTrack != null ||
            player.videoTracks?.isNotEmpty() == true
        val hasAudioTrack = player.audioTrack != -1 ||
            player.audioTracks?.isNotEmpty() == true

        when {
            voutCount <= 0 && (hasVideoTrack || hasAudioTrack || isLive) && canAutoVideoFallback() -> {
                attemptVideoSoftwareFallback(reason = "NoVideoOutput@${elapsedMs}ms")
            }

            voutCount > 0 && hasVideoTrack && !hasAudioTrack && isLive &&
                elapsedMs >= AUDIO_CHECK_MIN_MS -> {
                when {
                    canAutoAudioFallback() ->
                        attemptAudioSoftwareFallback(reason = "NoAudio@${elapsedMs}ms")

                    canAutoVideoFallback() ->
                        attemptVideoSoftwareFallback(reason = "NoAudio@${elapsedMs}ms")
                }
            }
        }
    }

    private fun cancelPlaybackHealthChecks() {
        healthCheckGeneration++
        playbackStuckCheckGeneration++  // Cancelar stuck check
        healthCheckRunnables.forEach(mainHandler::removeCallbacks)
        healthCheckRunnables.clear()
    }

    private fun useTextureView(): Boolean =
        renderEngineProvider() == VideoRenderEngine.TEXTURE_VIEW

    // El 3er argumento de attachViews() crea la superficie dedicada de subtítulos de libVLC
    // (SurfaceView aparte, en Z-order por encima del vídeo). Con decodificación software el
    // frame sigue siendo YUV manipulable por CPU y libVLC puede "hornear" el subtítulo
    // directamente en él sin esa superficie -- pero con decodificación hardware (mediacodec
    // entrega el frame ya convertido/opaco, ver VlcOptions) no hay forma de mezclarlo sin esta
    // superficie dedicada, así que los subtítulos quedaban seleccionados pero invisibles.
    private fun ensureViewsAttached(forceReattach: Boolean) {
        val player = mediaPlayer ?: return
        val layout = videoLayout ?: return
        if (layout.width == 0 || layout.height == 0) {
            layout.post { ensureViewsAttached(forceReattach) }
            return
        }
        try {
            val attached = runCatching { player.vlcVout.areViewsAttached() }.getOrDefault(false)
            if (forceReattach && attached) {
                player.detachViews()
            }
            if (forceReattach || !attached) {
                player.attachViews(layout, null, true, useTextureView())
            }
            player.updateVideoSurfaces()
        } catch (_: Exception) {
            try {
                player.detachViews()
                player.attachViews(layout, null, true, false)
                player.updateVideoSurfaces()
            } catch (_: Exception) {
            }
        }
    }

    private fun refreshVideoSurfaces() {
        val player = mediaPlayer ?: return
        if (videoLayout == null) return
        try {
            player.updateVideoSurfaces()
        } catch (_: Exception) {
            ensureViewsAttached(forceReattach = true)
        }
    }

    private fun dispatchTracksChanged() {
        val player = mediaPlayer ?: return
        val videoTracks = buildVideoTracks(player)
        val audioTracks = buildAudioTracks(player)
        val subtitleTracks = buildSubtitleTracks(player)
        dispatch(
            PlayerEvent.TracksChanged(
                videoTracks = videoTracks,
                audioTracks = audioTracks,
                subtitleTracks = subtitleTracks
            )
        )
        dispatch(PlayerEvent.StatsUpdated(buildStats(player)))
        if (currentRequest?.isLive != true && hasStableTracks(player)) {
            cancelTrackPolling()
        }
    }

    private fun hasStableTracks(player: MediaPlayer): Boolean {
        val hasVideo = player.videoTracks?.isNotEmpty() == true ||
            player.currentVideoTrack != null
        val hasAudio = player.audioTracks?.isNotEmpty() == true ||
            player.audioTrack >= 0
        return hasVideo && hasAudio
    }

    private fun scheduleTrackPolling() {
        cancelTrackPolling()
        val generation = ++trackPollGeneration
        val pollDelays = if (currentRequest?.isLive == true) {
            TRACK_POLL_DELAYS_MS
        } else {
            VOD_TRACK_POLL_DELAYS_MS
        }
        pollDelays.forEach { delayMs ->
            val poll = Runnable {
                if (generation != trackPollGeneration) return@Runnable
                if (state == PlaybackState.PLAYING || state == PlaybackState.BUFFERING) {
                    dispatchTracksChanged()
                }
            }
            trackPollRunnables += poll
            mainHandler.postDelayed(poll, delayMs)
        }
    }

    private fun cancelTrackPolling() {
        trackPollGeneration++
        trackPollRunnables.forEach(mainHandler::removeCallbacks)
        trackPollRunnables.clear()
    }

    private fun buildVideoTracks(player: MediaPlayer): List<VideoTrack> {
        val selectedId = player.videoTrack
        val current = player.currentVideoTrack
        val descriptions = player.videoTracks
            ?.filterNot { PlayerTrackNames.isDisabledPlaceholder(it.name) }
            .orEmpty()

        if (descriptions.isNotEmpty()) {
            return descriptions.map { description ->
                val detail = if (description.id == current?.id) current else null
                val fps = if (detail != null && detail.frameRateDen > 0) {
                    detail.frameRateNum.toFloat() / detail.frameRateDen.toFloat()
                } else {
                    0f
                }
                val isSelected = when {
                    selectedId >= 0 -> description.id == selectedId
                    current != null -> description.id == current.id
                    descriptions.size == 1 -> true
                    else -> false
                }
                VideoTrack(
                    id = description.id,
                    name = PlayerTrackNames.displayName(description.name, "Video ${description.id}"),
                    codec = detail?.codec ?: description.name,
                    width = detail?.width ?: 0,
                    height = detail?.height ?: 0,
                    frameRate = fps,
                    isSelected = isSelected
                )
            }
        }

        return current?.let { track ->
            val fps = if (track.frameRateDen > 0) {
                track.frameRateNum.toFloat() / track.frameRateDen.toFloat()
            } else {
                0f
            }
            listOf(
                VideoTrack(
                    id = track.id,
                    name = PlayerTrackNames.displayName(track.codec, "Video ${track.id}"),
                    codec = track.codec,
                    width = track.width,
                    height = track.height,
                    frameRate = fps,
                    isSelected = true
                )
            )
        }.orEmpty()
    }

    private fun buildAudioTracks(player: MediaPlayer): List<AudioTrack> {
        val selectedId = player.audioTrack
        val descriptions = player.audioTracks
            ?.filterNot { PlayerTrackNames.isDisabledPlaceholder(it.name) }
            .orEmpty()

        if (descriptions.isNotEmpty()) {
            return descriptions.map { track ->
                AudioTrack(
                    id = track.id,
                    name = PlayerTrackNames.displayName(track.name, "Audio ${track.id}"),
                    language = null,
                    codec = null,
                    isSelected = if (selectedId >= 0) track.id == selectedId else descriptions.size == 1
                )
            }
        }

        if (selectedId >= 0) {
            return listOf(
                AudioTrack(
                    id = selectedId,
                    name = "Audio $selectedId",
                    language = null,
                    codec = null,
                    isSelected = true
                )
            )
        }

        return emptyList()
    }

    private fun buildSubtitleTracks(player: MediaPlayer): List<SubtitleTrack> {
        val activeId = selectedSubtitleTrackId.takeIf { it >= 0 } ?: ChannelPlaybackPrefsStore.SUBTITLE_TRACK_OFF
        val currentSpu = player.spuTrack
        val selectedId = when {
            currentSpu >= 0 -> currentSpu
            activeId >= 0 -> activeId
            else -> ChannelPlaybackPrefsStore.SUBTITLE_TRACK_OFF
        }
        val fromDescriptions = player.spuTracks?.mapNotNull { track ->
            if (!PlayerSubtitleTracks.isPlayable(track.name)) return@mapNotNull null
            SubtitleTrack(
                id = track.id,
                name = PlayerSubtitleTracks.displayLabel(track.name, track.id),
                language = null,
                isSelected = selectedId >= 0 && track.id == selectedId
            )
        }.orEmpty()

        if (fromDescriptions.isNotEmpty()) return fromDescriptions

        return selectedId.takeIf { it >= 0 }?.let { trackId ->
            listOf(
                SubtitleTrack(
                    id = trackId,
                    name = "Subtitle $trackId",
                    language = null,
                    isSelected = true
                )
            )
        }.orEmpty()
    }

    private fun buildStats(player: MediaPlayer): StreamStats {
        val video = player.currentVideoTrack
        val fps = if (video != null && video.frameRateDen > 0) {
            video.frameRateNum.toFloat() / video.frameRateDen.toFloat()
        } else {
            0f
        }
        return StreamStats(
            videoCodec = video?.codec,
            audioCodec = null,
            resolution = video?.let { "${it.width}x${it.height}" },
            width = video?.width ?: 0,
            height = video?.height ?: 0,
            frameRate = fps,
            bitrateKbps = 0,
            bufferPercent = 0f,
            latencyMs = 0L,
            isLive = currentRequest?.isLive == true
        )
    }

    private fun dispatch(event: PlayerEvent) {
        if (event is PlayerEvent.StateChanged && event.state == PlaybackState.PLAYING) {
            dispatchTracksChanged()
        }
        listeners.forEach { it.onPlayerEvent(event) }
    }

    private fun releaseInternalKeepListeners() {
        pendingMedia?.release()
        pendingMedia = null
        mediaPlayer?.setEventListener(null)
        mediaPlayer?.release()
        mediaPlayer = null
        libVlc?.release()
        libVlc = null
    }

    private fun applySyncDelays() {
        val player = mediaPlayer ?: return
        runCatching { player.setAudioDelay(audioDelayMs * 1_000L) }
        runCatching { player.setSpuDelay(subtitleDelayMs * 1_000L) }
    }

    private fun applySubtitleSelection(trackId: Int) {
        val player = mediaPlayer ?: return
        if (player.spuTrack == trackId) return

        fun applyOnce() {
            val currentPlayer = mediaPlayer ?: return
            if (currentPlayer.spuTrack == trackId) return
            runCatching { currentPlayer.spuTrack = trackId }
        }
        applyOnce()
        mainHandler.post { applyOnce() }
        SUBTITLE_APPLY_RETRY_DELAYS_MS.forEach { delayMs ->
            mainHandler.postDelayed({ applyOnce() }, delayMs)
        }
    }

    private fun restoreSubtitleSelection() {
        reconcileSubtitleSelection()
    }

    private fun reconcileSubtitleSelection() {
        val player = mediaPlayer ?: return
        val trackId = selectedSubtitleTrackId
        val currentSpu = player.spuTrack

        if (trackId < 0) {
            if (currentSpu >= 0) {
                applySubtitleSelection(ChannelPlaybackPrefsStore.SUBTITLE_TRACK_OFF)
            }
            return
        }

        val playableIds = player.spuTracks
            ?.filter { PlayerSubtitleTracks.isPlayable(it.name) }
            ?.map { it.id }
            .orEmpty()

        when (trackId) {
            in playableIds if currentSpu != trackId ->
                applySubtitleSelection(trackId)

            !in playableIds if currentSpu >= 0 ->
                applySubtitleSelection(ChannelPlaybackPrefsStore.SUBTITLE_TRACK_OFF)
        }
    }

    private fun currentChannelKey(): String? =
        currentUrl?.let(ChannelKeys::fromUrl)?.takeIf { it.isNotBlank() }

    private companion object {
        private const val TAG = "VlcEngine"
        private val HEALTH_CHECK_DELAYS_MS = longArrayOf(2_800L, 5_500L, 9_000L)
        private val TRACK_POLL_DELAYS_MS = longArrayOf(500L, 1_500L, 3_000L, 6_000L, 10_000L)
        private val VOD_TRACK_POLL_DELAYS_MS = longArrayOf(500L, 1_500L, 3_000L)
        private val SUBTITLE_APPLY_RETRY_DELAYS_MS = longArrayOf(150L, 400L, 900L, 2_000L)
        private const val AUDIO_CHECK_MIN_MS = 5_500L
        private const val EARLY_END_MAX_MS = 12_000L
    }
}
