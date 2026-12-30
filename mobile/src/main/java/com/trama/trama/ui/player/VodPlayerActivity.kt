package com.trama.trama.ui.player

import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.SurfaceView
import android.view.View
import android.view.WindowManager
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.isVisible
import com.trama.trama.core.util.AppLocale
import androidx.activity.OnBackPressedCallback
import com.trama.trama.ui.common.TramaAppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import com.trama.trama.R
import com.trama.trama.TramaApplication
import com.trama.trama.core.util.TextFormatter
import com.trama.trama.core.util.TramaLog
import com.trama.trama.ui.launch.LastChannelLauncher
import com.trama.trama.ui.launch.LifecycleTimings
import com.trama.trama.data.model.catalog.CatalogEpisode
import com.trama.trama.data.model.catalog.CatalogItem
import com.trama.trama.data.model.catalog.CatalogKind
import com.trama.trama.data.repository.WatchHistoryRepository
import com.trama.trama.player.ActivePlaybackRegistry
import com.trama.trama.player.core.MediaRequest
import com.trama.trama.player.core.PlaybackState
import com.trama.trama.player.core.PlayerEvent
import com.trama.trama.player.core.PlayerEventListener
import com.trama.trama.player.core.PlayerManager
import com.trama.trama.player.model.AspectRatioMode
import com.trama.trama.ui.player.osd.VodPlayerOverlay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.videolan.libvlc.util.VLCVideoLayout

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class VodPlayerActivity : TramaAppCompatActivity(), VodPlayerOverlay.Callbacks {

    private lateinit var playerManager: PlayerManager
    private lateinit var videoLayout: VLCVideoLayout
    /** V-6: salida de vídeo del motor Media3 (`AspectRatioFrameLayout` con la `SurfaceView` dentro).
     *  `null` mientras el motor activo sea LibVLC. */
    private var media3AspectFrame: View? = null
    private var media3Surface: SurfaceView? = null
    /** SUB-1: vista de subtítulos del motor Media3. `GONE` con LibVLC. */
    private var media3Subtitles: androidx.media3.ui.SubtitleView? = null
    private lateinit var loadingIndicator: View
    private lateinit var overlay: VodPlayerOverlay
    private lateinit var playbackErrorOverlay: PlaybackErrorOverlay

    private var playbackUrl: String = ""
    private var videoUserAgent: String? = null
    private var videoTitle: String? = null
    private var catalogPlaybackItem: CatalogItem? = null
    private var resumeProgress: Float = 0f
    private var resumePositionMs: Long = 0L
    private var didApplyResumeSeek = false
    /** true desde que se pide otro episodio hasta que empieza a reproducirse (o falla). */
    private var episodeSwitchPending = false
    private var playbackErrorShown = false
    private var exitSaveDone = false
    private var pendingSaveJob: Job? = null
    private var lastKnownPositionMs: Long = 0L
    private var pendingSeekPositionMs: Long? = null
    private var resumeAtStart = false
    private var playbackRecordingId: Long = -1L

    /** Liberación diferida del motor en segundo plano (ver [releaseForBackground]). */
    private val backgroundReleaseHandler = Handler(Looper.getMainLooper())
    private val backgroundReleaseRunnable = Runnable { releaseForBackground("temporizador") }
    private var stoppedAtElapsedMs = 0L
    private var backgroundReleased = false
    private var rebuildPending = false

    private val progressSaveHandler = Handler(Looper.getMainLooper())
    private val progressSaveRunnable = object : Runnable {
        override fun run() {
            scheduleProgressSave(notifyListeners = false)
            progressSaveHandler.postDelayed(this, PROGRESS_SAVE_INTERVAL_MS)
        }
    }

    private val playerListener = PlayerEventListener { event ->
        when (event) {
            is PlayerEvent.StateChanged -> {
                onStateChanged(event.state)
                overlay.updatePlaybackState(event.state)
            }

            is PlayerEvent.Buffering -> {
                overlay.updateBuffering(event.percent)
                updateLoading(event.percent < 100f)
            }

            is PlayerEvent.StatsUpdated -> overlay.updateStats(event.stats)

            is PlayerEvent.TracksChanged -> {
                overlay.updateTracks(event.audioTracks, event.subtitleTracks, event.videoTracks)
            }

            is PlayerEvent.Error -> {
                showPlaybackError(event.message)
            }

            is PlayerEvent.DecoderFallback -> {
                Toast.makeText(
                    this,
                    getString(R.string.playback_decoder_fallback_toast),
                    Toast.LENGTH_SHORT
                ).show()
            }

            else -> Unit
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Pantalla que Android recrea tras destruir el proceso, pero con una suspensión por medio:
        // AppLifecycle ya la ha dado por cerrada (toca Inicio). No se monta nada ni se abre conexión.
        if (isFinishing) return
        lifecycle.addObserver(ActivePlaybackRegistry)
        // TV: siempre horizontal. Móvil: sigue al teléfono (vertical = ficha debajo del vídeo).
        requestedOrientation = if (AppLocale.isTelevision(this)) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        } else {
            ActivityInfo.SCREEN_ORIENTATION_USER
        }
        enableDisplayCutout()
        setContentView(R.layout.activity_vod_player)

        PlayerInsetHelper.apply(findViewById(R.id.vodPlayerRoot))

        videoLayout = findViewById(R.id.videoLayout)
        media3AspectFrame = findViewById(R.id.media3AspectFrame)
        media3Surface = findViewById(R.id.media3Surface)
        media3Subtitles = findViewById(R.id.media3Subtitles)
        loadingIndicator = findViewById(R.id.loadingIndicator)
        playbackErrorOverlay = PlaybackErrorOverlay(findViewById(R.id.vodPlayerRoot))

        PlayerScreenHelper.applyKeepScreenOn(this, videoLayout)

        readIntentExtras()

        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (::overlay.isInitialized && overlay.handleBack()) return
                    // El usuario sale a propósito: esto ya no es "lo que se estaba viendo al cerrar".
                    userLeftPlayer = true
                    TramaApplication.from(this@VodPlayerActivity).container.lastPlaybackStore.clear()
                    val startupResume = intent.getBooleanExtra(VodPlayerIntent.EXTRA_STARTUP_RESUME, false)
                    finish()
                    // VOD reabierto al arrancar: Atrás lleva al último canal en directo (ni salir
                    // de la app ni pantalla negra).
                    if (startupResume) {
                        lifecycleScope.launch(NonCancellable) {
                            LastChannelLauncher.launchLastLiveChannel(this@VodPlayerActivity)
                        }
                    }
                }
            }
        )

        playbackUrl = intent.getStringExtra(VodPlayerIntent.EXTRA_VIDEO_URL).orEmpty().trim()
        playbackRecordingId = intent.getLongExtra(VodPlayerIntent.EXTRA_RECORDING_ID, -1L)
        restorePlaybackPoint(savedInstanceState)
        SubTestBuildStamp.log(this, "VodPlayerActivity", playbackUrl) // SUB-3 DIAG temporal
        if (playbackUrl.isBlank()) {
            showPlaybackError(getString(R.string.catalog_playback_error))
            return
        }

        playerManager = PlayerManager.create(
            this,
            useAlternateEngine = intent.getBooleanExtra(VodPlayerIntent.EXTRA_USE_ALTERNATE_ENGINE, false),
            forVod = true
        )
        playerManager.addListener(playerListener)

        overlay = VodPlayerOverlay(
            root = findViewById(R.id.vodPlayerRoot),
            playerManager = playerManager,
            callbacks = this
        )
        overlay.setTitle(videoTitle.orEmpty())
        overlay.nextEpisodePromptThresholdMs = TramaApplication.from(this).container.configRepository
            .configState.value.nextEpisodePromptSeconds * 1_000L
        catalogPlaybackItem?.let { item ->
            overlay.setSeriesNavigationEnabled(item.isSeries && item.episodes.isNotEmpty())
        }

        videoLayout.setOnClickListener { onVideoAreaTapped() }
        setupPortraitMode()

        videoLayout.post { startPlaybackAttached() }
    }

    private fun readIntentExtras() {
        videoUserAgent = intent.getStringExtra(VodPlayerIntent.EXTRA_USER_AGENT)
        videoTitle = intent.getStringExtra(VodPlayerIntent.EXTRA_TITLE)
        catalogPlaybackItem = readCatalogItem(intent)?.copy(
            streamUrl = intent.getStringExtra(VodPlayerIntent.EXTRA_VIDEO_URL)?.trim()
                ?: readCatalogItem(intent)?.streamUrl
        )
        resumeProgress = intent.getFloatExtra(VodPlayerIntent.EXTRA_RESUME_PROGRESS, 0f).coerceIn(0f, 1f)
        resumePositionMs = intent.getLongExtra(VodPlayerIntent.EXTRA_RESUME_POSITION_MS, 0L).coerceAtLeast(0L)
        resumeAtStart = resumePositionMs >= WatchHistoryRepository.MIN_RESUME_POSITION_MS
        if (resumePositionMs > 0L) {
            notePosition(resumePositionMs)
        }
    }

    /**
     * Estado de la pantalla (NO del motor): qué episodio se está viendo y por dónde va. El Intent
     * conserva el episodio y la posición con los que se ABRIÓ el reproductor; sin esto, si Android
     * destruye el proceso en segundo plano y recrea esta Activity, se volvía a aquel episodio (no
     * al alcanzado con "siguiente episodio") y a aquella posición. También da posición a las
     * grabaciones, que no pasan por el historial de reproducción.
     */
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (playbackUrl.isBlank()) return
        val positionMs = currentPositionMs()
        outState.putString(STATE_URL, playbackUrl)
        outState.putString(STATE_TITLE, videoTitle)
        outState.putLong(STATE_POSITION_MS, positionMs)
        catalogPlaybackItem?.let { item ->
            item.resumeSeason?.let { outState.putInt(STATE_SEASON, it) }
            item.resumeEpisode?.let { outState.putInt(STATE_EPISODE, it) }
            outState.putString(STATE_EPISODE_ID, item.resumeEpisodeId)
            outState.putString(STATE_EPISODE_TITLE, item.resumeEpisodeTitle)
        }
    }

    /** Recreación por el sistema: mismo episodio y misma posición que había en pantalla. */
    private fun restorePlaybackPoint(savedInstanceState: Bundle?) {
        val state = savedInstanceState ?: return
        val savedUrl = state.getString(STATE_URL).orEmpty()
        if (savedUrl.isBlank()) return
        val savedPositionMs = state.getLong(STATE_POSITION_MS, 0L).coerceAtLeast(0L)
        // Mismo contenido y sin posición conocida (el proceso murió nada más abrir): vale el Intent.
        if (savedUrl == playbackUrl && savedPositionMs <= 0L) return
        if (savedUrl != playbackUrl) {
            playbackUrl = savedUrl
            videoTitle = state.getString(STATE_TITLE) ?: videoTitle
            catalogPlaybackItem = catalogPlaybackItem?.copy(
                streamUrl = savedUrl,
                resumeSeason = if (state.containsKey(STATE_SEASON)) state.getInt(STATE_SEASON) else null,
                resumeEpisode = if (state.containsKey(STATE_EPISODE)) state.getInt(STATE_EPISODE) else null,
                resumeEpisodeId = state.getString(STATE_EPISODE_ID),
                resumeEpisodeTitle = state.getString(STATE_EPISODE_TITLE)
            )
        }
        resumePositionMs = savedPositionMs
        resumeAtStart = resumePositionMs >= WatchHistoryRepository.MIN_RESUME_POSITION_MS
        // La posición guardada manda: el progreso relativo del Intent es el del arranque original.
        resumeProgress = 0f
        if (resumePositionMs > 0L) notePosition(resumePositionMs)
        TramaLog.d(TAG, "Restauración del sistema: \"$videoTitle\" en ${resumePositionMs}ms (no el episodio/posición del Intent)")
    }

    private fun readCatalogItem(intent: Intent): CatalogItem? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getSerializableExtra(VodPlayerIntent.EXTRA_CATALOG_ITEM, CatalogItem::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getSerializableExtra(VodPlayerIntent.EXTRA_CATALOG_ITEM) as? CatalogItem
        }
    }

    private fun startPlaybackAttached() {
        rebuildPending = false
        if (playbackErrorShown || isFinishing) return
        attachVideoOutput()
        val startPositionMs = if (resumeAtStart) resumePositionMs else 0L
        playerManager.play(
            MediaRequest(
                url = playbackUrl,
                userAgent = videoUserAgent,
                title = videoTitle,
                isLive = false,
                startPositionMs = startPositionMs
            )
        )
    }

    /**
     * V-6: adjunta la salida de vídeo al motor activo. LibVLC → [VLCVideoLayout]; Media3
     * ([com.trama.trama.player.iptv.IptvPlaybackEngine]) → [media3Surface]. El OSD y su lógica
     * (progreso, seek, foco D-pad) NO cambian: hablan con [playerManager] por el contrato común.
     *
     * `videoLayout` se deja presente (vacío) también con Media3 — ver la nota equivalente en
     * `PlayerActivity.attachVideoOutput()`: la `SurfaceView` de Media3 se pinta por encima y no
     * queda tapada, y así se conserva sin cambios el toque para el OSD y `keepScreenOn`.
     */
    private fun attachVideoOutput() {
        if (playerManager.usesVlcVideoLayout) {
            media3AspectFrame?.visibility = View.GONE
            media3Subtitles?.visibility = View.GONE
            playerManager.attachSubtitleOutput(null)
            playerManager.attachVideoLayout(videoLayout)
            return
        }
        media3AspectFrame?.visibility = View.VISIBLE
        media3Surface?.let { playerManager.attachVideoSurface(it) }
        // SUB-1: subtítulos del motor Media3.
        media3Subtitles?.apply {
            visibility = View.VISIBLE
            setUserDefaultStyle()
            setUserDefaultTextSize()
        }
        playerManager.attachSubtitleOutput(media3Subtitles)
    }

    override fun onPlayPauseToggle() {
        if (playbackErrorShown) {
            clearPlaybackError()
            updateLoading(true)
            playerManager.play(
                MediaRequest(
                    url = playbackUrl,
                    userAgent = videoUserAgent,
                    title = videoTitle
                )
            )
            return
        }
        playerManager.togglePlayPause()
    }

    override fun isPlaying(): Boolean = playerManager.isPlaying()

    override fun onSeekTo(positionMs: Long) {
        clearPlaybackError()
        val targetMs = positionMs.coerceAtLeast(0L)
        playerManager.seek(targetMs)
        notePosition(targetMs)
        scheduleProgressSave(
            positionMs = targetMs,
            notifyListeners = false,
            debounceMs = SEEK_SAVE_DEBOUNCE_MS
        )
    }

    override fun onSeekRelative(deltaMs: Long) {
        clearPlaybackError()
        val durationMs = getDurationMs()
        val targetMs = (currentPositionMs() + deltaMs).coerceAtLeast(0L)
        val cappedMs = if (durationMs > 0L) targetMs.coerceAtMost(durationMs) else targetMs
        playerManager.seek(cappedMs)
        notePosition(cappedMs)
        scheduleProgressSave(
            positionMs = cappedMs,
            notifyListeners = false,
            debounceMs = SEEK_SAVE_DEBOUNCE_MS
        )
    }

    override fun getPositionMs(): Long = currentPositionMs()

    override fun getDurationMs(): Long = resolveDurationMs(currentPositionMs())

    override fun onPreviousEpisode() {
        val item = catalogPlaybackItem ?: return
        val episode = SeriesEpisodeNavigation.previousEpisode(item) ?: return
        switchToEpisode(episode)
    }

    override fun onNextEpisode() {
        // Ya se está abriendo un episodio: `catalogPlaybackItem` ya apunta a él, así que otra
        // pulsación mientras carga saltaría uno más.
        if (episodeSwitchPending) return
        val item = catalogPlaybackItem ?: return
        val episode = SeriesEpisodeNavigation.nextEpisode(item) ?: return
        switchToEpisode(episode)
    }

    override fun canGoPreviousEpisode(): Boolean {
        val item = catalogPlaybackItem ?: return false
        return item.isSeries && SeriesEpisodeNavigation.hasPreviousEpisode(item)
    }

    override fun canGoNextEpisode(): Boolean {
        // Mientras carga el episodio nuevo, posición/duración aún son las del anterior (cerca del
        // final): sin esto el aviso "Reproducir siguiente episodio" volvía a aparecer.
        if (episodeSwitchPending) return false
        val item = catalogPlaybackItem ?: return false
        return item.isSeries && SeriesEpisodeNavigation.hasNextEpisode(item)
    }

    override fun onAspectRatioChanged(mode: AspectRatioMode) {
        lifecycleScope.launch {
            TramaApplication.from(this@VodPlayerActivity).container.configRepository
                .setVodAspectRatio(mode.toPreference())
        }
    }

    /**
     * Al terminar un episodio de una serie: avanza automáticamente al siguiente si existe, o
     * cierra el reproductor si era el último. No afecta a películas (isSeries == false).
     */
    private fun handleEpisodeEnded() {
        val item = catalogPlaybackItem ?: return
        if (!item.isSeries) return
        val nextEpisode = SeriesEpisodeNavigation.nextEpisode(item)
        if (nextEpisode != null) {
            switchToEpisode(nextEpisode)
        } else {
            finish()
        }
    }

    /** El usuario salió pulsando Atrás: al arrancar la app manda el último canal, no este VOD. */
    private var userLeftPlayer = false

    /** El contenido se terminó de ver (ver ENDED): no se guarda como "lo último" al salir. */
    private var playbackFinished = false

    private fun markPlaybackFinished() {
        playbackFinished = true
        TramaApplication.from(this).container.lastPlaybackStore.clear()
    }

    /**
     * "Lo último que se estaba viendo" al salir (LastPlaybackStore): este contenido, en este
     * punto, para que "Abrir el último canal" lo retome al volver a la app. Visto entero o con un
     * error en pantalla no se guarda.
     */
    private fun recordLastPlaybackOnExit() {
        // Otro reproductor (un canal) ha ocupado su sitio: "lo último" ya es cosa suya.
        if (supersededByOtherPlayer) return
        if (playbackFinished || playbackErrorShown || playbackUrl.isBlank()) return
        val store = TramaApplication.from(this).container.lastPlaybackStore
        // Casi terminado (mismo umbral que el historial): reabrirlo solo daría unos segundos y se
        // cerraría. Episodio con siguiente -> lo último pasa a ser el siguiente, desde el principio.
        // Película, último episodio o grabación -> nada: al abrir la app manda el último canal.
        val positionMs = currentPositionMs()
        val durationMs = resolveDurationMs(positionMs)
        if (durationMs > 0L &&
            positionMs.toFloat() / durationMs >= WatchHistoryRepository.COMPLETED_PROGRESS_THRESHOLD
        ) {
            val item = catalogPlaybackItem
            val next = item?.takeIf { it.isSeries }
                ?.let(SeriesEpisodeNavigation::nextEpisode)
                ?.takeIf { !it.streamUrl.isNullOrBlank() }
            if (item == null || next == null) {
                store.clear()
                return
            }
            val nextUrl = next.streamUrl!!.trim()
            store.saveVod(
                com.trama.trama.data.local.LastPlaybackStore.Resume.Vod(
                    url = nextUrl,
                    title = buildEpisodePlayerTitle(item.name, next),
                    userAgent = videoUserAgent,
                    catalogItem = item.copy(
                        streamUrl = nextUrl,
                        progress = 0f,
                        resumePositionMs = 0L,
                        resumeDurationMs = 0L,
                        resumeSeason = next.season,
                        resumeEpisode = next.episode,
                        resumeEpisodeId = next.id,
                        resumeEpisodeTitle = next.title
                    ),
                    recordingId = null,
                    positionMs = 0L
                )
            )
            return
        }
        store.saveVod(
            com.trama.trama.data.local.LastPlaybackStore.Resume.Vod(
                url = playbackUrl,
                title = videoTitle,
                userAgent = videoUserAgent,
                catalogItem = catalogPlaybackItem,
                recordingId = playbackRecordingId.takeIf { it > 0L },
                positionMs = positionMs
            )
        )
    }

    /** Ver [recordLastPlaybackOnExit]. */
    private var supersededByOtherPlayer = false

    /**
     * Se ha abierto otro reproductor (AppLifecycle: nunca hay dos a la vez) y este se cierra para
     * dejarle paso. El progreso en el historial se guarda igual; "lo último" ya no es este.
     */
    fun onSupersededByPlayer() {
        supersededByOtherPlayer = true
    }

    private fun switchToEpisode(episode: CatalogEpisode) {
        playbackFinished = false
        val url = episode.streamUrl?.trim().orEmpty()
        if (url.isBlank()) {
            Toast.makeText(this, R.string.catalog_no_stream_url, Toast.LENGTH_SHORT).show()
            return
        }
        clearPlaybackError()

        val seriesItem = catalogPlaybackItem ?: return
        val title = buildEpisodePlayerTitle(seriesItem.name, episode)
        // Episodio ya empezado antes (p. ej. se pasó al siguiente por error y se vuelve atrás): se
        // reanuda donde se quedó. Abrirlo desde cero hacía que el primer guardado pisara su progreso.
        val saved = watchHistoryRepository().episodeResumeState(seriesItem, episode)
        val startPositionMs = saved?.positionMs ?: 0L
        catalogPlaybackItem = seriesItem.copy(
            streamUrl = url,
            progress = saved?.progress ?: 0f,
            resumePositionMs = startPositionMs,
            resumeDurationMs = saved?.durationMs ?: 0L,
            resumeSeason = episode.season,
            resumeEpisode = episode.episode,
            resumeEpisodeId = episode.id,
            resumeEpisodeTitle = episode.title
        )
        playbackUrl = url
        videoTitle = title
        didApplyResumeSeek = true
        resumeAtStart = false
        resumeProgress = 0f
        resumePositionMs = startPositionMs
        pendingSeekPositionMs = null
        lastKnownPositionMs = 0L
        if (startPositionMs > 0L) notePosition(startPositionMs)

        episodeSwitchPending = true
        overlay.setTitle(title)
        overlay.hideNextEpisodePrompt()
        overlay.setSeriesNavigationEnabled(true)
        overlay.updateEpisodeNavigationButtons()
        updateLoading(true)
        playerManager.play(
            MediaRequest(
                url = url,
                userAgent = videoUserAgent,
                title = title,
                isLive = false,
                startPositionMs = startPositionMs
            )
        )
    }

    private fun buildEpisodePlayerTitle(seriesName: String, episode: CatalogEpisode): String {
        val season = episode.season ?: 1
        val episodeNumber = (episode.episode ?: 1).toString().padStart(2, '0')
        return "$seriesName · ${season}x$episodeNumber"
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // Cualquier tecla del D-pad mantiene vivo el OSD, aunque el overlay la deje pasar para
        // que el sistema navegue el foco entre los controles inferiores (si no, la barra se
        // ocultaba a los 5 s mientras el usuario navegaba con el mando).
        if (event.action == KeyEvent.ACTION_DOWN && ::overlay.isInitialized) {
            overlay.onUserInteraction()
        }
        if (::overlay.isInitialized && overlay.dispatchKeyEvent(event)) {
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private fun onStateChanged(state: PlaybackState) {
        when (state) {
            PlaybackState.OPENING,
            PlaybackState.BUFFERING -> updateLoading(true)

            PlaybackState.PLAYING -> {
                // Vuelve a reproducirse tras haber terminado (se retrocedió): vuelve a contar.
                playbackFinished = false
                PlaybackStartSignal.markPlaying()
                episodeSwitchPending = false
                updateLoading(false)
                clearPlaybackError()
                applyResumeSeekIfNeeded()
                startProgressSaving()
            }

            PlaybackState.PAUSED -> {
                stopProgressSaving()
                scheduleProgressSave(notifyListeners = false, debounceMs = 0L)
            }

            PlaybackState.STOPPED,
            PlaybackState.ERROR -> {
                stopProgressSaving()
                if (state == PlaybackState.ERROR) {
                    // Falló el episodio nuevo: se vuelve a poder cambiar de episodio.
                    episodeSwitchPending = false
                    updateLoading(false)
                }
            }

            PlaybackState.ENDED -> {
                stopProgressSaving()
                // Película o último episodio vistos enteros: ya no es "lo último que se estaba
                // viendo" (al reabrir la app manda el último canal en directo). Si sigue el
                // siguiente episodio, lo último pasa a ser ese.
                val item = catalogPlaybackItem
                val continuesWithNext = item != null && item.isSeries && SeriesEpisodeNavigation.nextEpisode(item) != null
                if (!continuesWithNext) markPlaybackFinished()
                // "Al finalizar reproducción" del temporizador: Trama se cierra; no se pasa al
                // siguiente episodio (abriría otra conexión mientras todo se está cerrando).
                if (!overlay.notifyPlaybackEnded()) handleEpisodeEnded()
            }

            else -> Unit
        }
    }

    private fun applyResumeSeekIfNeeded() {
        if (didApplyResumeSeek) return
        if (resumeAtStart) {
            didApplyResumeSeek = true
            return
        }

        val durationMs = playerManager.getDurationMs()
        val targetMs = when {
            resumeProgress >= WatchHistoryRepository.RESUME_PLAYBACK_MIN_PROGRESS && durationMs > 0L -> {
                (durationMs * resumeProgress).toLong().coerceIn(0L, durationMs - 1_000L)
            }

            else -> return
        }
        if (targetMs > 0L) {
            playerManager.seek(targetMs)
            notePosition(targetMs)
            scheduleProgressSave(positionMs = targetMs, notifyListeners = false, debounceMs = 0L)
        }
        didApplyResumeSeek = true
    }

    private fun updateLoading(visible: Boolean) {
        loadingIndicator.visibility = if (visible) View.VISIBLE else View.GONE
    }

    private fun showPlaybackError(message: String) {
        if (isFinishing) return
        updateLoading(false)
        if (::playerManager.isInitialized) {
            playerManager.stop()
        }
        PlaybackErrorMapper.log(playbackUrl, RuntimeException(message))
        playbackErrorOverlay.show(message)
        playbackErrorShown = true
    }

    private fun clearPlaybackError() {
        if (!playbackErrorShown) return
        playbackErrorShown = false
        playbackErrorOverlay.hide()
    }

    override fun onStop() {
        stopProgressSaving()
        flushProgressSave()
        if (!isChangingConfigurations && !userLeftPlayer) recordLastPlaybackOnExit()
        super.onStop()
        if (::playerManager.isInitialized) playerManager.pause()
        if (::overlay.isInitialized) overlay.pauseUpdates()
        // Segundo plano (HOME o suspensión), no un cierre: el VOD queda en pausa, listo para volver
        // al instante. Solo si la ausencia se alarga se suelta el motor (ver releaseForBackground).
        if (!isFinishing && !isChangingConfigurations && canRebuildAtPosition()) {
            stoppedAtElapsedMs = SystemClock.elapsedRealtime()
            backgroundReleaseHandler.postDelayed(backgroundReleaseRunnable, LifecycleTimings.VOD_BACKGROUND_RELEASE_MS)
        }
    }

    override fun onStart() {
        super.onStart()
        // Vuelta tras una suspensión: AppLifecycle acaba de cerrar esta pantalla (toca Inicio).
        if (isFinishing) return
        backgroundReleaseHandler.removeCallbacks(backgroundReleaseRunnable)
        // De vuelta a la vista: el guardado de salida de la ausencia anterior ya no vale para la
        // siguiente (sin esto, flushProgressSave() solo guardaba en la PRIMERA salida).
        exitSaveDone = false
        val stoppedAt = stoppedAtElapsedMs
        stoppedAtElapsedMs = 0L
        // Con el proceso congelado en segundo plano el temporizador no corre: se comprueba al volver.
        if (!backgroundReleased && stoppedAt != 0L && canRebuildAtPosition() &&
            SystemClock.elapsedRealtime() - stoppedAt >= LifecycleTimings.VOD_BACKGROUND_RELEASE_MS
        ) {
            releaseForBackground("al volver (el temporizador no llegó a correr)")
        }
        if (backgroundReleased) {
            backgroundReleased = false
            rebuildPending = true
            resumeAtStart = resumePositionMs >= WatchHistoryRepository.MIN_RESUME_POSITION_MS
            resumeProgress = 0f
            didApplyResumeSeek = false
            updateLoading(true)
            TramaLog.d(TAG, "VOD reconstruido al volver, en ${resumePositionMs}ms")
            videoLayout.post { startPlaybackAttached() }
        }
    }

    /**
     * Solo con el motor Media3. Reconstruir = volver a abrir el contenido en una posición, y con
     * LibVLC hay VOD (TS crudo servido como .mp4) en los que eso no funciona y no hay forma fiable
     * de saberlo de antemano (LibVLC les da duración igualmente): con LibVLC se mantiene el
     * comportamiento de siempre (pausa), para no hacerles empezar de cero.
     */
    private fun canRebuildAtPosition(): Boolean =
        ::playerManager.isInitialized && !playbackErrorShown && !playerManager.usesVlcVideoLayout

    /**
     * Demasiado tiempo en segundo plano: se suelta el motor y, con él, la conexión al proveedor
     * (que suele admitir una sola: una grabación programada o un aviso de recordatorio la pueden
     * necesitar). La posición ya está guardada en el historial (onStop) y se anota aquí para
     * reconstruir al volver.
     */
    private fun releaseForBackground(reason: String) {
        if (backgroundReleased || isFinishing || !canRebuildAtPosition()) return
        val positionMs = currentPositionMs()
        resumePositionMs = positionMs
        notePosition(positionMs)
        playerManager.hardStop()
        backgroundReleased = true
        TramaLog.d(TAG, "VOD en segundo plano: motor y conexión liberados ($reason); posición ${positionMs}ms")
    }

    override fun onPause() {
        super.onPause()
        rotationAssist.stop()
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        if (::overlay.isInitialized) applyLayoutMode()
    }

    override fun onResume() {
        super.onResume()
        // Vuelta tras una suspensión: AppLifecycle acaba de cerrar esta pantalla (toca Inicio).
        if (isFinishing) return
        if (::overlay.isInitialized) applyLayoutMode() else hideSystemUi()
        if (!isTelevisionDevice) rotationAssist.start()
        // Con una reconstrucción en marcha (onStart) no hay nada que reanudar todavía.
        if (!playbackErrorShown && !rebuildPending && ::playerManager.isInitialized) {
            playerManager.resume()
        }
        if (::overlay.isInitialized) overlay.resumeUpdates()
    }

    override fun onDestroy() {
        backgroundReleaseHandler.removeCallbacks(backgroundReleaseRunnable)
        stopProgressSaving()
        pendingSaveJob?.cancel()
        if (!exitSaveDone) {
            flushProgressSave()
        }
        if (::overlay.isInitialized) overlay.release()
        if (::playerManager.isInitialized) {
            playerManager.removeListener(playerListener)
            playerManager.release()
        }
        if (playbackRecordingId > 0L) {
            lifecycleScope.launch {
                TramaApplication.from(this@VodPlayerActivity)
                    .container
                    .recordingManager
                    .releasePlaybackPin(playbackRecordingId)
            }
        }
        super.onDestroy()
    }

    private fun scheduleProgressSave(
        positionMs: Long? = null,
        durationMs: Long? = null,
        notifyListeners: Boolean = false,
        debounceMs: Long = SEEK_SAVE_DEBOUNCE_MS
    ) {
        if (playbackErrorShown) return
        // Cambiando de capítulo: `catalogPlaybackItem` ya es el nuevo, pero el motor aún puede dar
        // la posición del anterior (casi al final) y el nuevo quedaría marcado como visto.
        if (episodeSwitchPending) return
        val item = catalogPlaybackItem ?: return
        if (item.kind != CatalogKind.MOVIES && item.kind != CatalogKind.SERIES) return
        if (!::playerManager.isInitialized) return

        val resolvedPosition = positionMs ?: currentPositionMs()
        if (positionMs != null) {
            notePosition(positionMs)
        } else {
            syncLastKnownFromPlayer()
        }
        val resolvedDuration = durationMs ?: resolveDurationMs(resolvedPosition)
        val catalogItem = item.copy(
            streamUrl = item.streamUrl?.takeIf { it.isNotBlank() } ?: playbackUrl
        )

        pendingSaveJob?.cancel()
        pendingSaveJob = lifecycleScope.launch {
            if (debounceMs > 0L) delay(debounceMs)
            withContext(Dispatchers.IO) {
                watchHistoryRepository().recordWatch(
                    item = catalogItem,
                    positionMs = resolvedPosition,
                    durationMs = resolvedDuration,
                    notifyListeners = notifyListeners
                )
            }
        }
    }

    private fun flushProgressSave() {
        if (playbackErrorShown || exitSaveDone) return
        // Mismo motivo que en scheduleProgressSave: a mitad de un cambio de capítulo la posición
        // del motor todavía es la del anterior.
        if (episodeSwitchPending) return
        val item = catalogPlaybackItem ?: return
        if (item.kind != CatalogKind.MOVIES && item.kind != CatalogKind.SERIES) return
        if (!::playerManager.isInitialized) return

        pendingSaveJob?.cancel()
        val catalogItem = item.copy(
            streamUrl = item.streamUrl?.takeIf { it.isNotBlank() } ?: playbackUrl
        )
        syncLastKnownFromPlayer()
        // Snapshot de posición/duración AHORA, en el hilo principal, mientras el reproductor sigue
        // vivo (flushProgressSave() se llama antes de playerManager.pause()/release()).
        val positionMs = currentPositionMs()
        val durationMs = resolveDurationMs(positionMs)

        // El guardado en sí NO tiene por qué ser síncrono: onStop()/onDestroy() no esperan un
        // resultado, solo necesitan que el snapshot de posición esté tomado (arriba). Antes se hacía
        // con runBlocking(IO), que bloqueaba el hilo principal en la salida del VOD. Ahora se lanza
        // en applicationScope (vida de proceso, SupervisorJob + IO): NO se cancela al destruirse la
        // Activity —a diferencia de lifecycleScope— así que el último guardado se completa igual.
        val container = TramaApplication.from(applicationContext).container
        container.applicationScope.launch {
            container.watchHistoryRepository.recordWatch(
                item = catalogItem,
                positionMs = positionMs,
                durationMs = durationMs,
                notifyListeners = true
            )
        }
        exitSaveDone = true
    }

    private fun notePosition(positionMs: Long) {
        lastKnownPositionMs = positionMs.coerceAtLeast(0L)
        pendingSeekPositionMs = lastKnownPositionMs
    }

    private fun currentPositionMs(): Long {
        if (!::playerManager.isInitialized) return lastKnownPositionMs

        val playerPosition = playerManager.getPositionMs().coerceAtLeast(0L)
        val pendingSeek = pendingSeekPositionMs
        if (pendingSeek != null) {
            if (playerPosition <= 0L) return pendingSeek
            if (kotlin.math.abs(playerPosition - pendingSeek) <= SEEK_PLAYER_SYNC_TOLERANCE_MS) {
                pendingSeekPositionMs = null
                lastKnownPositionMs = playerPosition
                return playerPosition
            }
            return pendingSeek
        }

        return if (playerPosition > 0L) playerPosition else lastKnownPositionMs
    }

    private fun syncLastKnownFromPlayer() {
        if (!::playerManager.isInitialized || pendingSeekPositionMs != null) return
        val playerPosition = playerManager.getPositionMs().coerceAtLeast(0L)
        if (playerPosition > 0L) {
            lastKnownPositionMs = playerPosition
        }
    }

    private fun resolveDurationMs(positionMs: Long): Long {
        val fromPlayer = if (::playerManager.isInitialized) {
            playerManager.getDurationMs().takeIf { it > 0L }
        } else {
            null
        }
        val fromCatalog = catalogPlaybackItem?.duration
            ?.let(TextFormatter::durationToMs)
            ?.takeIf { it > 0L }
        val fromStored = catalogPlaybackItem?.resumeDurationMs?.takeIf { it > 0L }

        val candidates = listOfNotNull(fromPlayer, fromCatalog, fromStored).distinct()
        if (candidates.isEmpty()) return 0L
        if (positionMs <= 0L) return candidates.max()

        val viable = candidates.filter { it >= positionMs }
        return when {
            viable.isNotEmpty() -> viable.min()
            else -> candidates.max()
        }
    }

    private fun watchHistoryRepository() =
        TramaApplication.from(applicationContext).container.watchHistoryRepository

    private fun startProgressSaving() {
        progressSaveHandler.removeCallbacks(progressSaveRunnable)
        progressSaveHandler.postDelayed(progressSaveRunnable, PROGRESS_SAVE_INTERVAL_MS)
    }

    private fun stopProgressSaving() {
        progressSaveHandler.removeCallbacks(progressSaveRunnable)
    }

    @SuppressLint("InlinedApi")
    private fun enableDisplayCutout() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
    }

    // ---- Modo vertical (solo móvil) ----

    private val isTelevisionDevice by lazy { AppLocale.isTelevision(this) }
    private val rotationAssist by lazy { PortraitRotationAssist(this) }
    private var portraitMode = false

    private fun isPortraitNow(): Boolean =
        !isTelevisionDevice &&
            resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT

    private fun onVideoAreaTapped() {
        if (portraitMode) showPortraitFullscreenButton() else overlay.onVideoAreaTapped()
    }

    private fun setupPortraitMode() {
        if (isTelevisionDevice) return
        fun click(id: Int, action: () -> Unit) = findViewById<View>(id)?.setOnClickListener { action() }
        click(R.id.btnVodPortraitPlayPause) { overlay.clickPlayPause() }
        click(R.id.btnVodPortraitRewind) { overlay.clickRewind() }
        click(R.id.btnVodPortraitForward) { overlay.clickForward() }
        click(R.id.btnVodPortraitPrevEpisode) { overlay.clickPrevEpisode() }
        click(R.id.btnVodPortraitNextEpisode) { overlay.clickNextEpisode() }
        click(R.id.btnVodPortraitSubtitles) {
            // Ventana propia (hoja inferior); aplica la misma lógica que el menú del reproductor.
            val handle = com.trama.trama.ui.player.osd.PortraitOptionSheet.show(
                context = this,
                title = getString(R.string.player_menu_subtitles),
                options = overlay.subtitleOptions(),
                onSelected = { overlay.selectSubtitleOption(it) }
            )
            overlay.onTracksUpdated = { handle.submit(overlay.subtitleOptions()) }
            handle.dialog.setOnDismissListener { overlay.onTracksUpdated = null }
        }
        click(R.id.btnPortraitFullscreen) { rotationAssist.forceLandscape() }
        overlay.onPlayingChanged = { playing ->
            findViewById<ImageView>(R.id.btnVodPortraitPlayPause)?.setImageResource(
                if (playing) R.drawable.ph_pause_btn else R.drawable.ph_play_btn
            )
        }
        overlay.onEpisodeNavigationChanged = { series, canPrev, canNext ->
            findViewById<View>(R.id.btnVodPortraitPrevEpisode)?.let {
                it.isVisible = series
                it.isEnabled = canPrev
                it.alpha = if (canPrev) 1f else 0.4f
            }
            findViewById<View>(R.id.btnVodPortraitNextEpisode)?.let {
                it.isVisible = series
                it.isEnabled = canNext
                it.alpha = if (canNext) 1f else 0.4f
            }
        }
        overlay.updateEpisodeNavigationButtons()
        renderPortraitInfo()
        if (playbackRecordingId >= 0L) {
            // Grabación: la ficha es la descripción del programa guardada con ella.
            lifecycleScope.launch {
                val text = TramaApplication.from(this@VodPlayerActivity).container.recordingManager
                    .displayDescription(playbackRecordingId)
                findViewById<TextView>(R.id.vodPortraitPlot)?.let {
                    it.text = text.orEmpty()
                    it.isVisible = !text.isNullOrBlank()
                }
            }
        }
        applyLayoutMode()
    }

    /** Ficha del contenido bajo el vídeo: la de catálogo si la hay; en grabaciones, solo el título. */
    private fun renderPortraitInfo() {
        val item = catalogPlaybackItem
        findViewById<TextView>(R.id.vodPortraitTitle)?.text = videoTitle.orEmpty()
        fun setText(id: Int, text: String?) {
            findViewById<TextView>(id)?.let {
                it.text = text.orEmpty()
                it.isVisible = !text.isNullOrBlank()
            }
        }
        val meta = listOfNotNull(item?.year, item?.duration, item?.rating, item?.genre)
            .map { it.trim() }.filter { it.isNotEmpty() }.joinToString("  |  ")
        setText(R.id.vodPortraitMeta, meta)
        setText(R.id.vodPortraitPlot, item?.plot?.trim())
        setText(
            R.id.vodPortraitDirector,
            item?.director?.trim()?.takeIf { it.isNotEmpty() }?.let { getString(R.string.catalog_director_label) + it }
        )
        setText(
            R.id.vodPortraitCast,
            item?.cast?.trim()?.takeIf { it.isNotEmpty() }?.let { getString(R.string.catalog_cast_label) + it }
        )
    }

    private val hidePortraitFullscreenRunnable = Runnable {
        findViewById<View>(R.id.btnPortraitFullscreen)?.animate()?.alpha(0f)?.setDuration(200L)
            ?.withEndAction { findViewById<View>(R.id.btnPortraitFullscreen)?.isVisible = false }?.start()
    }

    /** Botón grande central de pantalla completa: aparece con un toque (y al entrar) y se oculta a los 3 s. */
    private fun showPortraitFullscreenButton() {
        val btn = findViewById<View>(R.id.btnPortraitFullscreen) ?: return
        if (!portraitMode) return
        btn.animate().cancel()
        btn.alpha = 1f
        btn.isVisible = true
        btn.removeCallbacks(hidePortraitFullscreenRunnable)
        btn.postDelayed(hidePortraitFullscreenRunnable, 3_000L)
    }

    /** Vertical: vídeo 16:9 arriba, ficha debajo, barras del sistema visibles. Horizontal: pantalla completa. */
    private fun applyLayoutMode() {
        val portrait = isPortraitNow()
        if (portrait != portraitMode) overlay.dismissAll()
        portraitMode = portrait
        val area = findViewById<View>(R.id.vodVideoArea) ?: return
        val panel = findViewById<View>(R.id.vodPortraitPanel)
        val fullscreenBtn = findViewById<View>(R.id.btnPortraitFullscreen)
        val lp = area.layoutParams as FrameLayout.LayoutParams
        if (portrait) {
            WindowCompat.setDecorFitsSystemWindows(window, true)
            window.statusBarColor = android.graphics.Color.BLACK
            WindowInsetsControllerCompat(window, videoLayout).show(WindowInsetsCompat.Type.systemBars())
            val videoHeight = resources.displayMetrics.widthPixels * 9 / 16
            val statusId = resources.getIdentifier("status_bar_height", "dimen", "android")
            val statusTop = if (statusId > 0) resources.getDimensionPixelSize(statusId) else 0
            lp.height = videoHeight
            lp.topMargin = statusTop
            area.layoutParams = lp
            (panel?.layoutParams as? FrameLayout.LayoutParams)?.let {
                it.topMargin = statusTop + videoHeight
                panel.layoutParams = it
            }
            panel?.isVisible = true
            applyNavigationBarPadding(panel)
            overlay.hostProgress(findViewById(R.id.vodPortraitProgressHolder))
            showPortraitFullscreenButton()
            findViewById<View>(R.id.vodPlayerRoot)?.setBackgroundColor(android.graphics.Color.BLACK)
        } else {
            lp.height = ViewGroup.LayoutParams.MATCH_PARENT
            lp.topMargin = 0
            area.layoutParams = lp
            panel?.isVisible = false
            overlay.hostProgress(null)
            fullscreenBtn?.isVisible = false
            hideSystemUi()
        }
        overlay.portraitCompact = portrait
    }

    /** Deja sitio bajo el contenido del panel para la barra de navegación (móviles modernos la superponen). */
    private fun applyNavigationBarPadding(panel: View?) {
        val scroll = panel as? android.widget.ScrollView ?: return
        val id = resources.getIdentifier("navigation_bar_height", "dimen", "android")
        val navPx = if (id > 0) resources.getDimensionPixelSize(id) else 0
        scroll.clipToPadding = false
        scroll.setPadding(0, 0, 0, navPx + (24 * resources.displayMetrics.density).toInt())
    }

    @SuppressLint("InlinedApi")
    private fun hideSystemUi() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, videoLayout).let { controller ->
            controller.hide(WindowInsetsCompat.Type.systemBars())
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    companion object {
        private const val TAG = "VodPlayerActivity"
        private const val STATE_URL = "state_url"
        private const val STATE_TITLE = "state_title"
        private const val STATE_POSITION_MS = "state_position_ms"
        private const val STATE_SEASON = "state_season"
        private const val STATE_EPISODE = "state_episode"
        private const val STATE_EPISODE_ID = "state_episode_id"
        private const val STATE_EPISODE_TITLE = "state_episode_title"
        private const val PROGRESS_SAVE_INTERVAL_MS = 30_000L
        private const val SEEK_SAVE_DEBOUNCE_MS = 350L
        private const val SEEK_PLAYER_SYNC_TOLERANCE_MS = 2_000L
    }
}
