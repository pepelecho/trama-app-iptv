package com.trama.trama.player.core

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.trama.trama.core.util.PlaylistUserAgent
import java.io.File
import android.view.SurfaceView
import com.trama.trama.TramaApplication
import com.trama.trama.core.util.TramaLog
import com.trama.trama.data.local.model.AppConfig
import com.trama.trama.data.local.model.PlayerEngineType
import com.trama.trama.player.controller.AspectRatioController
import com.trama.trama.player.model.AspectRatioMode
import com.trama.trama.player.controller.AudioController
import com.trama.trama.player.controller.ReconnectController
import com.trama.trama.player.controller.SubtitleController
import com.trama.trama.player.controller.SyncDelayController
import com.trama.trama.player.controller.VideoController
import com.trama.trama.ui.player.PlaybackErrorMapper
import com.trama.trama.player.utils.ChannelFailureTracker
import org.videolan.libvlc.util.VLCVideoLayout
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Punto de entrada único del reproductor. La UI nunca habla con LibVLC directamente.
 */
class PlayerManager private constructor(
    private val engine: PlayerEngine,
    private val configProvider: () -> AppConfig,
    private val failureTracker: ChannelFailureTracker = ChannelFailureTracker(),
    /** true = sesión de VOD: su aspecto inicial es [AppConfig.vodAspectRatio], no el de canales. */
    private val forVod: Boolean = false,
    private val errorLog: PlaybackErrorLog? = null
) {
    private val externalListeners = CopyOnWriteArrayList<PlayerEventListener>()
    private var mediaRequest: MediaRequest? = null

    val audio: AudioController = AudioController(engine)
    val video: VideoController = VideoController(engine)
    val subtitles: SubtitleController = SubtitleController(engine)
    val aspectRatio: AspectRatioController = AspectRatioController(
        engine = engine,
        initialMode = AspectRatioMode.fromPreference(
            configProvider().let { if (forVod) it.vodAspectRatio else it.defaultAspectRatio }
        )
    )
    val sync: SyncDelayController = SyncDelayController(engine)

    private val reconnectController = ReconnectController(
        maxAttemptsProvider = { reconnectPolicy().maxAttempts },
        // OPTIMIZACIÓN: Delays más cortos para reconexión MÁS RÁPIDA
        // Antes: 500, 1000, 2000, 5000, 10000 (muy lento)
        // Ahora: 200, 500, 1000, 2000, 5000 (mucho más agresivo)
        delaysMs = longArrayOf(200L, 500L, 1_000L, 2_000L, 5_000L),
        onNotify = { attempt, max ->
            dispatch(PlayerEvent.Reconnecting(attempt, max))
            dispatch(PlayerEvent.StateChanged(PlaybackState.RECONNECTING))
        },
        onRetry = { retryCurrentUrl() },
        onGiveUp = { dispatchFatalError(null) }
    )

    // --- Periodo de gracia único antes de reconectar de verdad ---
    // Cualquier detector de fallo (VlcEngine.PlayerEvent.Error, ya sea por un
    // EncounteredError nativo, congelación de vídeo, pérdida de audio, etc.)
    // pasa SIEMPRE por aquí. Mientras dure la gracia solo se muestra el loader
    // (sin texto de "reconectando" ni reintentos reales); si el problema
    // persiste más de [RECONNECT_GRACE_PERIOD_MS], entonces sí se escala a
    // reconexión real con el indicador "Reconectando intento X/Y".
    private val graceHandler = Handler(Looper.getMainLooper())
    private var pendingGraceRunnable: Runnable? = null
    private var reconnectEscalated = false

    // --- Reintento de fallo de APERTURA (panel IPTV rechaza la conexión: 407/502) ---
    // Al zapear rápido por canales lentos, el panel (1 conexión/cuenta) aún no ha liberado la
    // plaza del canal anterior cuando se abre el nuevo → 407/502. Es transitorio: el panel se
    // recupera en unos segundos. Se reintenta el MISMO canal con un backoff propio (más largo
    // que el de un corte de red), en silencio al principio y solo escalando a "Reconectando"
    // si insiste. No pasa por ReconnectController (ese está afinado para cortes de red breves).
    private var pendingOpenFailureRetry: Runnable? = null
    private var openFailureAttempts = 0

    // Rechazos del proveedor y segundo intento de VOD (ver [FailureRetryPolicy]).
    private var refusalAttempts = 0
    private var vodRetryPositionMs: Long? = null

    private val engineBridge = PlayerEventListener { event ->
        when (event) {
            is PlayerEvent.StateChanged -> {
                if (event.state == PlaybackState.PLAYING) {
                    reconnectController.onPlaybackSuccess()
                    cancelGracePeriod()
                    reconnectEscalated = false
                    openFailureAttempts = 0
                    refusalAttempts = 0
                }
                forward(event)
            }

            is PlayerEvent.Error -> {
                TramaLog.e(TAG, "Engine error: ${event.message} (openFailure=${event.openFailure})", event.cause)
                handlePlaybackFailure(event.cause, event.openFailure)
            }

            else -> forward(event)
        }
    }

    init {
        engine.addListener(engineBridge)
    }

    /**
     * `true` si el motor activo pinta en la [VLCVideoLayout] de LibVLC; `false` si usa una
     * [SurfaceView] propia (motor Media3). La UI lo consulta para elegir vista y método de attach.
     */
    val usesVlcVideoLayout: Boolean get() = engine.usesVlcVideoLayout

    fun attachVideoLayout(layout: VLCVideoLayout) {
        engine.attachVideoLayout(layout)
    }

    /** Salida de vídeo para el motor Media3 (ver [usesVlcVideoLayout]). LibVLC ignora esto. */
    fun attachVideoSurface(surfaceView: SurfaceView) {
        engine.attachVideoSurface(surfaceView)
    }

    fun detachVideoSurface() {
        engine.detachVideoSurface()
    }

    /** SUB-1: vista de subtítulos del motor Media3 (`SubtitleView`). `null` la quita. LibVLC la ignora. */
    fun attachSubtitleOutput(view: android.view.View?) {
        engine.attachSubtitleOutput(view)
    }

    /**
     * Pre-inicializa LibVLC y MediaPlayer para acelerar el primer play().
     * Llamar justo después de attachVideoLayout() y antes del primer play().
     */
    fun warmup(url: String) {
        engine.warmup(url)
    }

    fun play(request: MediaRequest) {
        mediaRequest = request
        reconnectController.reset()
        cancelGracePeriod()
        reconnectEscalated = false
        openFailureAttempts = 0
        refusalAttempts = 0
        vodRetryPositionMs = null
        startCurrentUrl()
    }

    fun changeChannel(request: MediaRequest) {
        play(request)
    }

    /**
     * Pre-prepara canales adyacentes en background.
     * Permite que el siguiente/anterior zapping sea más rápido.
     * Llamar desde la UI cuando sea aproppiado (ej: cada 2-3 segundos).
     */
    fun prepareAdjacentChannels(nextRequest: MediaRequest?, prevRequest: MediaRequest?) {
        // Estos métodos se ejecutarán en background
        nextRequest?.let { engine.prepareMediaInBackground(it) }
        prevRequest?.let { engine.prepareMediaInBackground(it) }
    }

    fun pause() {
        // Cancelar cualquier reconexión/gracia en curso: si no, un reintento pendiente
        // (grace runnable o ReconnectController) llamaría a startCurrentUrl() -> engine.play()
        // y DESPAUSARÍA la reproducción — típicamente con la app ya en segundo plano, que es
        // el "a veces se queda reproduciendo al cerrar Trama".
        reconnectController.cancel()
        cancelGracePeriod()
        reconnectEscalated = false
        engine.pause()
    }

    fun resume() = engine.play()

    fun togglePlayPause() {
        if (engine.isPlaying()) pause() else resume()
    }

    fun isPlaying(): Boolean = engine.isPlaying()

    fun stop() {
        reconnectController.cancel()
        cancelGracePeriod()
        reconnectEscalated = false
        engine.stop()
    }

    /**
     * Detiene y libera completamente el motor nativo (ver [PlayerEngine.hardStop]),
     * cancelando también cualquier reintento de reconexión en curso, pero
     * conservando este [PlayerManager] utilizable para reproducir de nuevo
     * más tarde con [play].
     */
    fun hardStop() {
        reconnectController.cancel()
        cancelGracePeriod()
        reconnectEscalated = false
        engine.hardStop()
        mediaRequest = null
    }

    fun seek(positionMs: Long) = engine.seek(positionMs)

    fun getPositionMs(): Long = engine.getPositionMs()

    fun getDurationMs(): Long = engine.getDurationMs()

    fun addListener(listener: PlayerEventListener) {
        externalListeners.add(listener)
    }

    fun removeListener(listener: PlayerEventListener) {
        externalListeners.remove(listener)
    }

    fun release() {
        reconnectController.cancel()
        cancelGracePeriod()
        engine.removeListener(engineBridge)
        engine.release()
        externalListeners.clear()
        mediaRequest = null
    }

    private fun reconnectPolicy(): ReconnectPolicy {
        val config = configProvider()
        return ReconnectPolicy.from(
            autoRetry = config.autoRetryChannels,
            maxAttempts = config.liveReconnectMaxAttempts
        )
    }

    private fun startCurrentUrl() {
        val request = mediaRequest ?: return
        val url = request.url.trim().takeIf { it.isNotEmpty() } ?: run {
            dispatchFatalError(null)
            return
        }
        // INSTRUMENTACIÓN TEMPORAL (tag PLAYBACK_URL): la URL FINAL, tal cual, que recibe el
        // motor activo (MEDIA3 o LIBVLC) justo antes de setMedia()+play(). Solo log; sin cambios
        // de lógica. Cubre arranque, zapping, seek de catch-up y reintentos de reconexión.
        val type = when {
            request.isCatchup -> "CATCHUP"
            request.isLive -> "LIVE"
            else -> "VOD"
        }
        TramaLog.d(
            "PLAYBACK_URL",
            "[PLAYBACK_URL] stage=ENGINE type=$type " +
                "engine=${configProvider().playerEngineType.name} engineImpl=${engine.javaClass.simpleName} " +
                "isLive=${request.isLive} isCatchup=${request.isCatchup} startPositionMs=${request.startPositionMs} " +
                "title=${request.title ?: "-"} channelOptionsKey=${request.channelOptionsKey.ifBlank { "-" }} url=$url"
        )
        try {
            engine.setMedia(request, url)
            engine.play()
        } catch (exception: Exception) {
            TramaLog.e(TAG, "Failed to start $url", exception)
            handlePlaybackFailure(exception)
        }
    }

    private fun retryCurrentUrl() {
        startCurrentUrl()
    }

    private fun handlePlaybackFailure(cause: Throwable?, openFailure: Boolean = false) {
        val request = mediaRequest ?: run {
            dispatchFatalError(cause)
            return
        }

        if (retryByPolicy(request, cause)) return

        if (!request.isLive || reconnectPolicy().maxAttempts <= 0) {
            dispatchFatalError(cause)
            return
        }

        // Fallo de apertura (el panel rechazó la conexión: 407/502): backoff propio.
        if (openFailure) {
            handleOpenFailure(request)
            return
        }

        // Registrar el fallo en el tracker para buffer adaptativo
        failureTracker.recordReconnect(request.url)

        if (reconnectEscalated) {
            // Ya superamos el periodo de gracia para este episodio: seguimos
            // con los reintentos reales normales (backoff de ReconnectController),
            // sin volver a esperar otros 5s en cada fallo.
            dispatch(PlayerEvent.StateChanged(PlaybackState.RECONNECTING))
            TramaLog.w(TAG, "Playback error detected (reconexión ya en curso) for ${request.title}")
            reconnectController.onPlaybackError()
            return
        }

        // Primer aviso de problema en este episodio: solo loader, SIN mostrar
        // "reconectando" ni tocar la conexión todavía. Si en los próximos
        // RECONNECT_GRACE_PERIOD_MS el stream se recupera solo (llega un
        // StateChanged(PLAYING)), no se reconecta nunca. El mensaje de
        // "reconectando" solo debe salir como último recurso, cuando el canal
        // realmente parece no cargar - no ante cualquier corte breve.
        dispatch(PlayerEvent.StateChanged(PlaybackState.BUFFERING))
        TramaLog.d(TAG, "Posible fallo detectado para ${request.title}, esperando ${RECONNECT_GRACE_PERIOD_MS}ms antes de reconectar de verdad")

        if (pendingGraceRunnable != null) return  // ya hay una gracia en curso

        val runnable = Runnable {
            pendingGraceRunnable = null
            reconnectEscalated = true
            dispatch(PlayerEvent.StateChanged(PlaybackState.RECONNECTING))
            TramaLog.w(TAG, "Fallo persistente tras ${RECONNECT_GRACE_PERIOD_MS}ms, reconectando de verdad para ${request.title}")
            reconnectController.onPlaybackError()
        }
        pendingGraceRunnable = runnable
        graceHandler.postDelayed(runnable, RECONNECT_GRACE_PERIOD_MS)
    }

    /** `true` si [FailureRetryPolicy] se ha hecho cargo del fallo. */
    private fun retryByPolicy(request: MediaRequest, cause: Throwable?): Boolean {
        val status = ProviderRefusal.httpStatus(cause)
        val positionMs = if (request.isLive) 0L else engine.getPositionMs()
        // Otro segundo intento solo si desde el anterior se ha avanzado de verdad (evita bucles).
        val vodRetried = vodRetryPositionMs?.let { positionMs < it + VOD_PROGRESS_MS } ?: false
        val action = FailureRetryPolicy.decide(
            status, refusalAttempts, request.isLive, vodRetried, reconnectPolicy().maxAttempts > 0
        )
        errorLog?.add(
            type = if (request.isCatchup) "CATCHUP" else if (request.isLive) "LIVE" else "VOD",
            httpStatus = status,
            url = request.url,
            title = request.title,
            error = cause?.let { it.javaClass.simpleName + (it.cause?.let { c -> "/" + c.javaClass.simpleName } ?: "") },
            action = action.javaClass.simpleName
        )
        val delayMs = when (action) {
            is FailureRetryPolicy.Action.LoginAndRetry -> {
                refusalAttempts++
                val userAgent = if (configProvider().playerEngineType == PlayerEngineType.LIBVLC) {
                    PlaylistUserAgent.forVlc(request.userAgent)
                } else {
                    PlaylistUserAgent.forMedia3(request.userAgent)
                }
                AccountLogin.send(request.url, userAgent)
                action.delayMs
            }
            is FailureRetryPolicy.Action.RetryOnce -> {
                vodRetryPositionMs = positionMs
                action.delayMs
            }
            FailureRetryPolicy.Action.GiveUp -> {
                cancelGracePeriod()
                dispatchFatalError(cause)
                return true
            }
            FailureRetryPolicy.Action.Default -> return false
        }
        cancelGracePeriod()
        // En película/serie se retoma donde iba; el catch-up lleva su ventana en la URL.
        if (!request.isLive && !request.isCatchup && positionMs > 0L) {
            mediaRequest = request.copy(startPositionMs = positionMs)
        }
        dispatch(PlayerEvent.StateChanged(PlaybackState.BUFFERING))
        val runnable = Runnable {
            pendingOpenFailureRetry = null
            retryCurrentUrl()
        }
        pendingOpenFailureRetry = runnable
        graceHandler.postDelayed(runnable, delayMs)
        return true
    }

    /**
     * El motor no pudo ABRIR el canal (nunca llegó a Playing) — casi siempre el panel IPTV
     * devolviendo 407/502 porque aún cuenta la conexión del canal anterior. Es transitorio.
     * Reintento del mismo canal con backoff creciente; loader silencioso las primeras veces y
     * solo "Reconectando…" si insiste. Se corta si el canal cambia o si acaba reproduciendo.
     */
    private fun handleOpenFailure(request: MediaRequest) {
        // Cancela cualquier gracia genérica O reintento de apertura ya pendiente: solo debe
        // haber un reintento en vuelo a la vez (2 = 2 conexiones = otro 407).
        cancelGracePeriod()

        if (openFailureAttempts >= OPEN_FAILURE_MAX_ATTEMPTS) {
            TramaLog.w(TAG, "Fallo de apertura persistente (${openFailureAttempts} intentos) para ${request.title} - abandonando")
            dispatchFatalError(null)
            return
        }

        val delayMs = OPEN_FAILURE_BACKOFF_MS.getOrElse(openFailureAttempts) { OPEN_FAILURE_BACKOFF_MS.last() }
        openFailureAttempts++

        if (openFailureAttempts <= OPEN_FAILURE_SILENT_ATTEMPTS) {
            // Solo loader: el panel suele liberar la plaza en el primer o segundo reintento.
            dispatch(PlayerEvent.StateChanged(PlaybackState.BUFFERING))
        } else {
            dispatch(PlayerEvent.Reconnecting(openFailureAttempts, OPEN_FAILURE_MAX_ATTEMPTS))
            dispatch(PlayerEvent.StateChanged(PlaybackState.RECONNECTING))
        }
        TramaLog.d(TAG, "Fallo de apertura de ${request.title}: reintento ${openFailureAttempts}/${OPEN_FAILURE_MAX_ATTEMPTS} en ${delayMs}ms")

        val runnable = Runnable {
            pendingOpenFailureRetry = null
            retryCurrentUrl()
        }
        pendingOpenFailureRetry = runnable
        graceHandler.postDelayed(runnable, delayMs)
    }

    private fun cancelGracePeriod() {
        pendingGraceRunnable?.let { graceHandler.removeCallbacks(it) }
        pendingGraceRunnable = null
        pendingOpenFailureRetry?.let { graceHandler.removeCallbacks(it) }
        pendingOpenFailureRetry = null
    }

    private fun dispatchFatalError(cause: Throwable?) {
        val message = PlaybackErrorMapper.userMessage(cause)
        dispatch(PlayerEvent.Error(message, cause))
        dispatch(PlayerEvent.StateChanged(PlaybackState.ERROR))
    }

    private fun forward(event: PlayerEvent) {
        externalListeners.forEach { it.onPlayerEvent(event) }
    }

    private fun dispatch(event: PlayerEvent) {
        externalListeners.forEach { it.onPlayerEvent(event) }
    }

    companion object {
        private const val TAG = "PlayerManager"
        // Tiempo máximo mostrando solo el loader antes de escalar a reconexión
        // real ("Reconectando intento X/Y" + reintentos). Por debajo de este
        // umbral, cualquier corte se trata como pasajero: se espera a que
        // LibVLC/el detector de turno se recupere solo.
        private const val RECONNECT_GRACE_PERIOD_MS = 5_000L

        // Backoff para el fallo de APERTURA (panel IPTV con 407/502 por límite de 1 conexión).
        // Más largo que el de un corte de red: el panel tarda unos segundos (~5 s observado) en
        // liberar la plaza. El intento N usa BACKOFF[N] (o el último si se pasa). Con 4 intentos
        // el peor caso (canal realmente muerto) tarda ~21 s en dar el error.
        private val OPEN_FAILURE_BACKOFF_MS = longArrayOf(2_000L, 3_500L, 6_000L, 9_000L)
        private const val OPEN_FAILURE_MAX_ATTEMPTS = 4
        // Reintentos que se hacen con loader "mudo" (sin el cartel "Reconectando intento X/Y").
        private const val OPEN_FAILURE_SILENT_ATTEMPTS = 2
        private const val VOD_PROGRESS_MS = 30_000L

        /**
         * [initialChannelOptionsKey]: clave de "Opciones de canal" ([ChannelOptionsStore]) del
         * canal con el que arranca esta sesión -- si ese canal tiene un motor forzado, se usa
         * para ESTA sesión entera (ver [PlayerEngineFactory.create]); `null` (canal desconocido,
         * catch-up, VOD...) se comporta exactamente igual que antes de que existiera este override.
         */
        fun create(
            context: Context,
            initialChannelOptionsKey: String? = null,
            /** true = "Reproducir con motor alternativo" (VOD): esta sesión usa el motor
             *  contrario al de [AppConfig.playerEngineType], sin tocar el ajuste guardado. */
            useAlternateEngine: Boolean = false,
            /** true = reproductor de VOD (películas, series, grabaciones): aspecto propio. */
            forVod: Boolean = false
        ): PlayerManager {
            val app = TramaApplication.from(context)
            val configRepository = app.container.configRepository
            val channelDecoderStore = app.container.channelDecoderStore
            val channelPlaybackPrefsStore = app.container.channelPlaybackPrefsStore
            val channelOptionsStore = app.container.channelOptionsStore
            // Lectura síncrona de un StateFlow cacheado en memoria (ConfigRepository.configState):
            // evita bloquear el hilo llamador y repetir consultas Room en cada cambio de canal.
            val configProvider = { configRepository.configState.value }
            val failureTracker = ChannelFailureTracker()
            val engineTypeOverride = if (useAlternateEngine) {
                when (configProvider().playerEngineType) {
                    PlayerEngineType.MEDIA3 -> PlayerEngineType.LIBVLC
                    PlayerEngineType.LIBVLC -> PlayerEngineType.MEDIA3
                }
            } else {
                initialChannelOptionsKey
                    ?.takeIf { it.isNotBlank() }
                    ?.let { channelOptionsStore.getPlayerEngineOverride(it) }
            }
            val engine = PlayerEngineFactory.create(
                context = context,
                configProvider = configProvider,
                channelDecoderStore = channelDecoderStore,
                channelPlaybackPrefsStore = channelPlaybackPrefsStore,
                channelOptionsStore = channelOptionsStore,
                failureTracker = failureTracker,
                engineTypeOverride = engineTypeOverride
            )
            // SUB-3 DIAG temporal
            run {
                val cfg = configProvider()
                com.trama.trama.core.util.TramaLog.d(
                    "TramaBuild",
                    "SUB3_PM_CREATE playerEngineType=${cfg.playerEngineType.name} " +
                        "engineImpl=${engine.javaClass.simpleName} videoDecoderMode=${cfg.videoDecoderMode.name} " +
                        "usesVlcVideoLayout=${engine.usesVlcVideoLayout}",
                )
            }
            val errorLog = PlaybackErrorLog(File(app.filesDir, "playback-errors.log"))
            return PlayerManager(engine, configProvider, failureTracker, forVod, errorLog)
        }
    }
}
