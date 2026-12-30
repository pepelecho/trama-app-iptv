package com.trama.trama.ui.player

import android.annotation.SuppressLint
import android.content.Context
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
import android.view.ViewGroup
import android.view.ViewStub
import android.view.WindowManager
import android.widget.ImageView
import android.widget.TextView
import android.widget.FrameLayout
import androidx.core.view.isVisible
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import com.trama.trama.ui.common.TramaAppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.flowWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.trama.trama.R
import com.trama.trama.TramaApplication
import com.trama.trama.core.util.AppLocale
import com.trama.trama.core.util.CatchupArchiveWindow
import com.trama.trama.core.util.TramaLog
import com.trama.trama.data.epg.EpgMetrics
import com.trama.trama.data.model.tv.TvGuideCategory
import com.trama.trama.data.model.tv.TvGuideChannelEntry
import com.trama.trama.data.model.tv.TvGuideConstants
import com.trama.trama.data.model.tv.TvGuideStructure
import com.trama.trama.data.repository.HomeLiveRepository
import com.trama.trama.data.repository.TvGuideChannelCursor
import com.trama.trama.parental.ParentalControlEvaluator
import com.trama.trama.parental.ParentalControlGate
import com.trama.trama.parental.ParentalControlSession
import com.trama.trama.player.ActivePlaybackRegistry
import com.trama.trama.player.core.MediaRequest
import com.trama.trama.player.core.PlaybackState
import com.trama.trama.player.core.PlayerEvent
import com.trama.trama.player.core.PlayerEventListener
import com.trama.trama.player.core.PlayerManager
import com.trama.trama.player.model.AspectRatioMode
import com.trama.trama.player.vlc.ChannelLoadTiming
import com.trama.trama.player.vlc.PlayerDnsWarmup
import com.trama.trama.recording.RecordingChannelTarget
import com.trama.trama.recording.RecordingStorageAccessDialog
import com.trama.trama.recording.RecordingStorageAccessStatus
import com.trama.trama.recording.ScheduleRecordingDialog
import com.trama.trama.ui.content.model.TvProgram
import com.trama.trama.ui.player.model.ActiveChannelState
import com.trama.trama.ui.player.model.PlayerChannelItem
import com.trama.trama.ui.player.osd.PlayerOverlay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.videolan.libvlc.util.VLCVideoLayout
import java.io.Serializable

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class PlayerActivity : TramaAppCompatActivity(), PlayerOverlay.Callbacks {

    private lateinit var playerManager: PlayerManager
    /** V-6.x FASE 2E — árbol de LibVLC. `null` con motor Media3 (no se infla el ViewStub). */
    private var videoLayout: VLCVideoLayout? = null
    /** Vista de anclaje SIEMPRE presente (raíz del layout): `post{}`, keepScreenOn, insets, tap. */
    private lateinit var videoAnchor: View
    /** V-6: salida de vídeo del motor Media3 (`AspectRatioFrameLayout` con la `SurfaceView` dentro).
     *  `null` mientras el motor activo sea LibVLC. */
    private var media3AspectFrame: View? = null
    private var media3Surface: SurfaceView? = null
    /** SUB-1: vista de subtítulos del motor Media3. `GONE` con LibVLC. */
    private var media3Subtitles: androidx.media3.ui.SubtitleView? = null
    /** V-6.x FASE 2C: negro que tapa el último frame del canal anterior durante el zap (Media3). */
    private var media3Blackout: View? = null
    private lateinit var loadingIndicator: View
    private lateinit var reconnectOverlay: View
    private lateinit var reconnectText: TextView
    private lateinit var overlay: PlayerOverlay
    private lateinit var playbackErrorOverlay: PlaybackErrorOverlay
    private lateinit var zapFrameHold: PlayerZapFrameHold

    private var channels: List<PlayerChannelItem> = emptyList()

    /**
     * Sube cada vez que [channels] pasa a ser OTRA lista de verdad (catálogo adoptado/cargado,
     * categoría confirmada, semilla recolocada): los índices de antes dejan de valer. NO sube con
     * las actualizaciones de una sola fila ([applyEnrichedChannel], que también reasigna [channels]
     * a una copia) ni al añadir canales al final. Lo usa [enrichChannelsEpgRange] para saber si su
     * resultado sigue correspondiendo a lo que hay en pantalla.
     */
    private var channelsScopeGeneration = 0

    /** Último catálogo completo leído de disco, por si la guía se abre antes de adoptarlo: ver
     *  [adoptDiskCachedZapCatalog] y [onChannelGuidePanelOpened]. */
    private var diskCachedCatalog: List<PlayerChannelItem>? = null
    private var currentChannelIndex = 0
    private var playbackUrl: String = ""
    private var playbackErrorShown = false

    private var videoUserAgent: String? = null
    private var videoTitle: String? = null
    private var programTitle: String? = null
    private var isLiveStream = false
    private var liveStreamUrl: String = ""
    // true entre onStop() y onStart() cuando se paró la reproducción de directo por pasar a
    // segundo plano — onStart() la vuelve a arrancar.
    private var backgroundStopped = false

    /** onStop por pasar a segundo plano (no un cierre ni un giro): ver [lockChannelIfPinExpiredInBackground]. */
    private var stoppedInBackground = false
    private val catchupState = PlayerCatchupState()
    private var catchupSeekJob: Job? = null
    private var zapScope = ZapChannelScope.PROVIDED_LIST
    // Con ALL_CHANNELS, `channels` arranca siendo solo la semilla visible (p.ej. la fila del
    // slider de Inicio, ver HomeFragment.onSliderChannelClicked) mientras loadAllZapChannels()
    // trae el catálogo completo en segundo plano (puede tardar varios segundos la primera vez).
    // Sin esta bandera, zapear rápido hasta el final de esa semilla (p.ej. 15 canales) hacía
    // wrap-around al canal 1 aunque en realidad hubiera más canales por cargar -- ver onZapChannel.
    private var catalogFullyLoaded = false
    // Dirección del último zap que se ignoró por chocar con el borde de la semilla (ver
    // onZapChannel/catalogFullyLoaded). Se retoma sola en cuanto loadAllZapChannels() termina,
    // para que el usuario no tenga que volver a pulsar next/prev tras la espera.
    private var pendingBoundaryZapDelta: Int? = null
    private var seedExtendJob: Job? = null
    // true cuando ya no hay más canales que ofrecer por la vía barata de extendSeedForward() (la
    // página siguiente llegó más corta que una página completa) -- a partir de ahí solo queda
    // esperar a loadAllZapChannels(), como antes.
    private var seedExtensionExhausted = false
    // Cuántos canales del catálogo real (por la vía barata de HomeLiveRepository.loadPageStable)
    // se han pedido ya vía extendSeedForward(). NO es channels.size: la semilla inicial es "el
    // canal que se está viendo", que puede estar en CUALQUIER posición del catálogo real (no
    // necesariamente la 0) -- usar channels.size como offset saltaba los canales reales anteriores
    // a esa posición y volvía a traer la propia semilla como si fuera nueva (duplicado en la guía,
    // canal anterior desaparecido). Este contador solo avanza con canales realmente traídos por
    // esta vía, para paginar sobre el catálogo real de forma correcta en llamadas sucesivas.
    private var seedExtendFetchedCount = 0
    // true en cuanto extendSeedForward() ha encontrado la posición real del canal semilla dentro
    // del catálogo paginado y lo ha reubicado ahí (ver extendSeedForward). Hasta entonces, la
    // semilla sigue provisionalmente en el índice 0 aunque no sea su sitio real.
    private var seedRepositioned = false
    private var pendingChannelId: String = ""
    private var channelListSectionTitle: String? = null
    /** Categoría con la que arrancar el scope de zapeo (ver [applyInitialGuideCategory]) en vez
     *  de "Todos los canales" -- viene de la guía TV/sección "TV" que lanzó este canal. `null` =
     *  sin categoría conocida, comportamiento de siempre. */
    private var initialGuideCategoryId: String? = null
    /** La categoría inicial recibida por Intent ya se ha resuelto (ver [applyInitialGuideCategory]); mientras no, no se pisa el grupo guardado con el valor por defecto. */
    private var initialGuideCategoryResolved = false
    private var zapPayloadId = -1L
    private var recordingObserveJob: Job? = null
    private var epgEnrichJob: Job? = null
    private var guideEpgJob: Job? = null
    private var lastGuideEpgRequestAtMs = 0L
    // Selector de categorías de la guía (izquierda/derecha con el panel abierto) -- reutiliza
    // TvGuideRepository, la misma fuente que ya usan TvViewModel/EpgGuideFragment, sin crear un
    // sistema paralelo. guideStructure se resuelve una sola vez por sesión de reproductor (la
    // propia TvGuideRepository ya cachea internamente, pero evitar el salto a IO en cada pulsación
    // de D-pad mantiene la respuesta inmediata).
    private var guideStructure: TvGuideStructure? = null
    /** Posición en `guideStructure.categories` de la categoría REAL (ver [currentZapCategoryId]),
     *  no necesariamente la que se esté hojeando -- se recalcula cada vez que se abre el panel
     *  ([onChannelGuidePanelOpened]) y avanza con izquierda/derecha mientras se hojea. */
    private var guideCategoryIndex = 0
    private var guideCategoryStepJob: Job? = null
    private var guideCategoryLoadJob: Job? = null
    private var guideCategoryLoadToken = 0
    /** Categoría que [channels] representa AHORA MISMO como scope real de zapeo -- se actualiza
     *  SOLO cuando el usuario confirma un canal (OK) de una categoría hojeada, nunca por el mero
     *  hecho de moverse con izquierda/derecha. Ver [previewedCategoryChannels]. */
    private var currentZapCategoryId: String = TvGuideConstants.ALL_CHANNELS_ID
    /**
     * No nulo mientras la guía muestra una categoría distinta de [currentZapCategoryId] que el
     * usuario está HOJEANDO con izquierda/derecha, sin haber pulsado OK todavía -- ver
     * [previewGuideCategory]. A propósito NUNCA se asigna a [channels]/[currentChannelIndex]: son
     * el scope REAL (zapeo, "canal actual", info del programa con OK) y no deben cambiar solo por
     * mirar otra categoría. [onChannelSelected] es el único sitio que la "confirma" copiándola a
     * [channels] cuando el usuario elige un canal de ella.
     */
    private var previewedCategoryChannels: List<PlayerChannelItem>? = null
    private var previewedCategoryId: String? = null
    private var previewEnrichJob: Job? = null
    /** Debounce de [previewEnrichRange], independiente del de [enrichChannelsEpgRange]
     *  ([lastGuideEpgRequestAtMs]) -- son colas de trabajo distintas (previsualización vs scope
     *  real) que pueden estar activas en momentos distintos. */
    private var lastPreviewEpgRequestAtMs = 0L
    /** Acumula, por channelId, el último [PlayerChannelItem] con EPG ya resuelta -- de CUALQUIER
     *  categoría/scope visto en esta sesión del reproductor (no solo "todos los canales"). Así,
     *  cambiar a una categoría que ya se había visitado -- o que comparte canales con "todos" o
     *  con otra categoría -- no vuelve a resolver la EPG de los canales que ya la tenían. Ver
     *  [applyKnownEpg]/[rememberKnownEpg]. */
    private val knownChannelEpg = HashMap<String, PlayerChannelItem>()
    private var archiveBoundsJob: Job? = null
    private var enrichedFallbackChannel: PlayerChannelItem? = null
    private var catchupSeedChannel: PlayerChannelItem? = null
    /** Instante en el que reanudar el timeshift en el primer arranque (ver [pendingLiveResumeWallClockMs]); 0 = directo. */
    private var resumeCatchupWallClockMs = 0L
    private val liveProgramRefresher = PlayerLiveProgramRefresher {
        if (!isFinishing && isLiveStream && !catchupState.isTimeshiftActive) {
            enrichChannelEpg(currentChannelIndex)
        }
    }

    /**
     * Presentación de zap live: el play arranca igual; solo se retrasa
     * la aparición de [loadingIndicator] si la espera es perceptible.
     */
    private var channelZapLoadingGeneration = 0
    private var channelZapShowScheduledGeneration = 0
    private var channelZapLoadingActive = false
    private var channelZapLoadingShown = false
    private var channelZapLoadingShownAtMs = 0L
    private val showChannelZapLoadingRunnable = Runnable {
        if (isFinishing || !channelZapLoadingActive) return@Runnable
        if (channelZapShowScheduledGeneration != channelZapLoadingGeneration) return@Runnable
        channelZapLoadingShown = true
        channelZapLoadingShownAtMs = SystemClock.elapsedRealtime()
        ChannelLoadTiming.onLoaderShown()
        loadingIndicator.visibility = View.VISIBLE
    }
    private val hideChannelZapLoadingRunnable = Runnable {
        loadingIndicator.visibility = View.GONE
    }
    private val channelZapAudioOnlyFallbackRunnable = Runnable {
        finishChannelZapLoading(reason = "audioOnlyFallback")
        // Canal sin vídeo (solo audio / fuente rota): no dejar el negro de FASE 2C para siempre.
        hideMedia3Blackout()
    }

    // Debounce de zapping rápido (ver requestChannelSwitchCoalesced).
    private val zapDebounceHandler = Handler(Looper.getMainLooper())
    private var lastZapRequestAtMs = 0L
    private var zapRequestGeneration = 0
    private var pendingZapRunnable: Runnable? = null
    /** Config en memoria (StateFlow): el control parental se consulta en cada reproducción. */
    private val appConfig
        get() = TramaApplication.from(this).container.configRepository.configState.value

    /** ¿Puede sonar [channel] ahora? Desprotegido, o autorizado en ParentalControlSession. */
    private fun canPlayChannel(channel: PlayerChannelItem): Boolean =
        ParentalControlEvaluator.canPlayChannel(appConfig, channel)
    private val isTelevision by lazy { AppLocale.isTelevision(this) }

    private val playerListener = PlayerEventListener { event ->
        when (event) {
            is PlayerEvent.StateChanged -> {
                onStateChanged(event.state)
                overlay.updatePlaybackState(event.state)
            }

            is PlayerEvent.Buffering -> {
                overlay.updateBuffering(event.percent)
                if (!channelZapLoadingActive) {
                    updateLoading(event.percent < 100f)
                }
            }

            is PlayerEvent.Reconnecting -> showReconnecting(event.attempt, event.maxAttempts)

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

            is PlayerEvent.VideoOutput -> {
                if (event.count > 0) {
                    finishChannelZapLoading(reason = "vout")
                    // VideoOutput llegó - video visible, loader se oculta automáticamente
                }
            }

            is PlayerEvent.FirstFrameRendered -> {
                uiMark("engine.firstFrame")
                hideMedia3Blackout()
            }

            is PlayerEvent.RecreateVideoOutput -> recreateMedia3Surface()

            // AUDITORÍA 2026-09-13: recuperación ligera de HW_NO_FRAME_PROGRESS. Misma acción de UI
            // (recrear la SurfaceView) que RecreateVideoOutput, pero el motor NO recarga el canal
            // tras re-adjuntarla (ver IptvPlaybackEngine.attachVideoOutput/awaitingLightSurfaceRefresh).
            is PlayerEvent.RefreshVideoSurface -> recreateMedia3Surface()

            else -> Unit
        }
    }

    /** V-6.x — auditoría del tiempo de apertura de la INTERFAZ del reproductor (no la carga de canal). */
    private var uiT0Ms = 0L
    private fun uiMark(phase: String) {
        if (uiT0Ms == 0L) return
        TramaLog.d("IptvUi", "IPTV_UI $phase +${SystemClock.elapsedRealtime() - uiT0Ms}ms")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        uiT0Ms = SystemClock.elapsedRealtime()
        super.onCreate(savedInstanceState)
        uiMark("super.onCreate")
        // Pantalla que Android recrea tras destruir el proceso, pero con una suspensión por medio:
        // AppLifecycle ya la ha dado por cerrada (toca Inicio). No se monta nada ni se abre conexión.
        if (isFinishing) return
        lifecycle.addObserver(ActivePlaybackRegistry)
        enableDisplayCutout()
        setContentView(R.layout.activity_player)
        uiMark("setContentView")

        videoAnchor = findViewById(R.id.playerRoot)
        PlayerInsetHelper.apply(videoAnchor)

        media3AspectFrame = findViewById(R.id.media3AspectFrame)
        media3Blackout = findViewById(R.id.media3ZapBlackout)
        media3Surface = findViewById(R.id.media3Surface)
        media3Subtitles = findViewById(R.id.media3Subtitles)
        loadingIndicator = findViewById(R.id.loadingIndicator)
        reconnectOverlay = findViewById(R.id.reconnectOverlay)
        reconnectText = findViewById(R.id.reconnectText)
        playbackErrorOverlay = PlaybackErrorOverlay(videoAnchor)
        uiMark("findViews")

        readIntentExtras()
        uiMark("readIntentExtras")
        SubTestBuildStamp.log(this, "PlayerActivity", intent.getStringExtra(PlayerIntent.EXTRA_VIDEO_URL)) // SUB-3 DIAG temporal

        if (isLiveStream) {
            // TV: siempre horizontal. Móvil: lo decide el giro del teléfono (vertical = vídeo 16:9
            // arriba + panel gris; horizontal = pantalla completa) y respeta el bloqueo de giro.
            requestedOrientation = if (isTelevision) {
                ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            } else {
                ActivityInfo.SCREEN_ORIENTATION_USER
            }
        }

        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (::overlay.isInitialized && overlay.handleBack()) return
                    finish()
                }
            }
        )

        playbackUrl = intent.getStringExtra(PlayerIntent.EXTRA_VIDEO_URL).orEmpty().trim()
        restoreZappedChannel(savedInstanceState)
        if (playbackUrl.isBlank()) {
            showPlaybackError(getString(R.string.catalog_playback_error))
            return
        }

        // "Opciones de canal" -> motor de reproducción: solo puede aplicar al canal con el que
        // arranca ESTA sesión (channels ya viene poblado por readIntentExtras(), justo antes).
        // Ver PlayerManager.create/PlayerEngineFactory.create.
        val initialChannelOptionsKey = channels.getOrNull(currentChannelIndex)?.optionsKey
        playerManager = PlayerManager.create(this, initialChannelOptionsKey)
        playerManager.addListener(playerListener)
        uiMark("PlayerManager.create")

        // V-6.x FASE 2E — inflar el árbol de LibVLC (VLCVideoLayout crea SurfaceViews nativas)
        // SOLO si el motor activo es LibVLC. Con Media3 el ViewStub queda sin inflar.
        if (playerManager.usesVlcVideoLayout) {
            videoLayout = (findViewById<ViewStub>(R.id.videoLayoutStub).inflate() as VLCVideoLayout)
            zapFrameHold = PlayerZapFrameHold(
                overlay = findViewById(R.id.zapFrameHold),
                videoHost = videoLayout!!
            )
        }
        PlayerScreenHelper.applyKeepScreenOn(this, videoLayout)
        uiMark("videoLayout(libvlc=${playerManager.usesVlcVideoLayout})")

        // Arranque del primer canal: adelantar a background lo que el zapping ya tiene
        // "caliente" y por eso abre más rápido — la construcción de LibVLC (carga de CA
        // por GnuTLS) y la resolución DNS del host. Se lanza ya, mientras el resto de
        // onCreate monta la UI y la EPG.
        PlayerDnsWarmup.prefetch(playbackUrl)
        playerManager.warmup(playbackUrl)

        overlay = PlayerOverlay(
            root = videoAnchor,
            isLive = isLiveStream,
            playerManager = playerManager,
            callbacks = this
        )
        uiMark("PlayerOverlay.ctor")
        // Candado de control parental en las filas de la guía (misma información que la guía TV).
        overlay.setParentalBlockedChannelKeys(ParentalControlEvaluator.activeBlockedChannelKeys(appConfig))
        (videoLayout ?: videoAnchor).setOnClickListener {
            // Vertical: un toque solo muestra el botón de pantalla completa; la barra de controles es de horizontal.
            if (portraitMode) showPortraitFullscreenButton() else overlay.onVideoAreaTapped()
        }
        setupPortraitMode()

        if (channels.isNotEmpty()) {
            overlay.setChannelListSection(channelListSectionTitle)
            overlay.setChannels(channels, currentChannelIndex)
        }
        uiMark("overlay.setChannels(seed=${channels.size})")
        if (isLiveStream && zapScope == ZapChannelScope.ALL_CHANNELS) {
            if (channels.isEmpty()) {
                overlay.setChannelListSection(channelListSectionTitle)
            }
            val guideCategoryId = initialGuideCategoryId
            if (guideCategoryId != null) {
                // Se llegó aquí desde una categoría concreta de la guía TV o de la sección "TV"
                // (ver applyInitialGuideCategory) -- el scope de zapeo arranca YA en esa categoría
                // en vez de "Todos los canales", así que NO se dispara el escaneo del catálogo
                // completo (adoptDiskCachedZapCatalog/loadAllZapChannels/extendSeedForward): ese
                // trabajo se tiraría a la basura en cuanto resolviera la categoría. Si la
                // categoría no se puede identificar (borrada, id cambiado), cae al camino de
                // siempre dentro de la propia función.
                applyInitialGuideCategory(guideCategoryId)
            } else {
                // No sustituye a loadAllZapChannels() (el escaneo real de verdad, sin tocar): solo
                // adelanta su último resultado conocido en disco mientras ese escaneo corre en
                // paralelo -- ver adoptDiskCachedZapCatalog().
                adoptDiskCachedZapCatalog()
                // FIX (2026-09-16, "loadAllZapChannels bloqueando el camino crítico de la primera
                // reproducción"): un log real mostró PLAYER_TO_GUIDE
                // phase=loadAllZapChannels durationMs=5747 channels=477 justo durante el arranque
                // del primer canal, coincidiendo con un GC de ~775ms -- el propio IO (Room + match
                // EPG de 477 canales) ya iba en Dispatchers.IO, pero lanzarlo desde onCreate() hace
                // que compita por CPU/memoria (asignaciones, presión de GC) exactamente en las
                // mismas fracciones de segundo que setMedia()+play()+decoder init. deferAfterPlaybackStart
                // (mismo mecanismo ya usado abajo para el enrich de la semilla) no cambia NADA del
                // resultado -- el catálogo completo se sigue cargando y sustituyendo igual, con el
                // mismo resolveChannelIndex/mergeCatchupChannelData -- solo retrasa el ARRANQUE de
                // ese trabajo un par de frames, a después de que el canal semilla ya esté en marcha.
                deferAfterPlaybackStart { loadAllZapChannels() }
                // AUDITORÍA "atasco en frío" (2026-09-14): antes se llamaba aquí también de forma
                // proactiva (sin esperar a que el usuario chocara con el borde de la semilla) para
                // que el arranque en frío tuviera de entrada más canales que solo los 15 de la
                // semilla. Revertido: sumaba un tercer overlay.setChannels()/notifyDataSetChanged()
                // completo justo en el arranque, encima de adoptDiskCachedZapCatalog() y
                // loadAllZapChannels() -- confirmado con trace de Perfetto como parte del atasco de
                // varios segundos en proceso frío. extendSeedForward() conserva su comportamiento
                // reactivo normal (ver onZapChannel): se sigue llamando solo cuando el usuario
                // realmente choca con el borde de la semilla.
            }
        }
        channels.getOrNull(currentChannelIndex)?.let { channel ->
            // [SLIDER-DIAG] Confirma que la semilla (channels[0], antes vacío en ALL_CHANNELS)
            // llega con logo/EPG ya resueltos y se pinta en la primera pasada.
            TramaLog.d(
                TAG,
                "[SLIDER-DIAG] pintura inicial CON semilla: title=\"${channel.title}\" " +
                    "logoUrl=${channel.logoUrl.ifBlank { "<vacío>" }} " +
                    "epgPrograms=${channel.epgPrograms.size} programTitle=\"${channel.programTitle}\""
            )
            syncCatchupFromChannel(channel)
            syncArchiveBounds(channel)
            resumeCatchupWallClockMs = pendingLiveResumeWallClockMs(channel)
            val initial = displayChannelAtWallClock(channel, currentPlaybackWallClockMs())
            programTitle = initial.programTitle
            overlay.updateChannelInfo(initial, programTitle)
            deferAfterPlaybackStart {
                observeRecordingIndicator(initial.channelId)
                if (!shouldSkipCatchupLaunchEnrich(channel)) {
                    enrichChannelEpg(currentChannelIndex)
                }
            }
        } ?: run {
            // [SLIDER-DIAG] Si esto se sigue viendo para un clic desde el slider de Inicio, la
            // semilla no llegó (revisar PlayerIntent.fromChannel/create) — pantalla en blanco
            // hasta que loadAllZapChannels()/enrichFallbackChannelEpg() terminen.
            TramaLog.d(TAG, "[SLIDER-DIAG] pintura inicial SIN semilla (channels vacío) — logo/EPG en blanco")
            overlay.updateChannelInfo(
                PlayerChannelItem(
                    title = videoTitle.orEmpty(),
                    programTitle = programTitle.orEmpty(),
                    streamUrl = playbackUrl,
                    channelId = pendingChannelId
                ),
                programTitle
            )
            if (pendingChannelId.isNotBlank()) {
                deferAfterPlaybackStart {
                    observeRecordingIndicator(pendingChannelId)
                    enrichFallbackChannelEpg()
                }
            }
        }

        refreshCatchupOverlay()
        // Solo TV: "versión 1" de la interfaz (descripción sin barra) al arrancar el reproductor,
        // ver requestChannelSwitchCoalescedTv/showChannelInfoHintTv. showChannelInfoHintTv() ya
        // comprueba isLive, así que no hace nada en VOD.
        // CAMBIO 4 (auditoría "atasco en frío", 2026-09-16): diferido con deferAfterPlaybackStart
        // en vez de llamarse aquí síncrono. osdBottom (~25 vistas, include eager, ver
        // activity_player.xml) está GONE hasta esta llamada; hacerla aquí lo ponía VISIBLE dentro
        // de onCreate, ANTES de que Choreographer hiciera el primer traversal real tras onResume
        // -- ese traversal tenía que medir/layoutear/dibujar todo osdBottom de golpe, y es la causa
        // más probable del bloqueo de ~1.6s medido ahí (ver auditoría player-cold-start-forensics).
        // Diferir el aviso una vuelta más allá del arranque de reproducción saca ese subárbol del
        // traversal crítico sin cambiar lo que ve el usuario: el aviso se sigue mostrando y se
        // autooculta igual tras INFO_ONLY_HINT_MS, solo empieza unos frames más tarde.
        if (isTelevision) {
            deferAfterPlaybackStart {
                uiMark("osdBottom.showHintTv (diferido)")
                overlay.showChannelInfoHintTv()
            }
        }

        uiMark("onCreate.end")
        // Esperar a que el surface tenga tamaño real antes de attach + play
        videoAnchor.post {
            uiMark("videoAnchor.post (1er layout)")
            startPlaybackAttached()
        }
    }

    private fun startPlaybackAttached() {
        if (playbackErrorShown || isFinishing) return
        uiMark("startPlaybackAttached")
        attachVideoOutput()
        if (zapRequestGeneration > 0) {
            // BRECHA DEL CONTROL PARENTAL (logcat real): este arranque inicial corre tras el primer
            // layout, y con pulsaciones acumuladas al abrir el reproductor el usuario ya había
            // zapeado antes de llegar aquí. updateChannelPreview() deja playbackUrl apuntando al
            // canal previsualizado, así que startPlayback() lo reproducía tal cual, sin pasar por
            // commitChannelPlayback() ni por el PIN (el diálogo llegaba después, con el canal ya
            // sonando). Se descarta el arranque "inicial" y se confirma el canal actual por la vía
            // normal del zap, que sí comprueba el control parental. Se cancela el debounce
            // pendiente para no confirmar dos veces.
            pendingZapRunnable?.let { zapDebounceHandler.removeCallbacks(it) }
            pendingZapRunnable = null
            resumeCatchupWallClockMs = 0L
            val channel = getCurrentChannel()
            if (channel != null) commitChannelPlayback(channel, currentChannelIndex) else startPlayback()
            return
        }
        val resumeMs = resumeCatchupWallClockMs
        resumeCatchupWallClockMs = 0L
        if (resumeMs > 0L) {
            startPlaybackResumingCatchup(resumeMs)
            return
        }
        startPlayback()
        // El precalentamiento de LibVLC ya se lanzó al principio de onCreate (ver
        // PlayerDnsWarmup.prefetch + playerManager.warmup), así que aquí no hace falta
        // nada más.
    }

    /**
     * V-6: adjunta la salida de vídeo al motor activo. LibVLC → [VLCVideoLayout]; Media3
     * ([com.trama.trama.player.iptv.IptvPlaybackEngine]) → [media3Surface]. Los overlays y el
     * resto de la UI (OSD, panel de canales, foco D-pad) NO cambian: siguen sobre `playerRoot`
     * y hablan con [playerManager] a través del contrato de motor común.
     *
     * V-6.x FASE 2E: con Media3 el `VLCVideoLayout` NO se infla (ViewStub); el tap/keepScreenOn/
     * insets van sobre `videoAnchor` (= `playerRoot`), y el vídeo por `media3AspectFrame`.
     */
    private fun attachVideoOutput() {
        val vlc = videoLayout
        if (playerManager.usesVlcVideoLayout && vlc != null) {
            media3AspectFrame?.visibility = View.GONE
            media3Subtitles?.visibility = View.GONE
            playerManager.attachSubtitleOutput(null)
            playerManager.attachVideoLayout(vlc)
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

    /**
     * El motor Media3 no puede recuperar el vídeo reusando la `Surface` actual: la `BufferQueue`
     * de esta `SurfaceView` quedó envenenada por códecs huérfanos de zaps anteriores
     * (`BufferQueueProducer: connect: already connected (cur=2 ...)` -> `DECODER_INIT_FAILED` en
     * canales que funcionan). Recrear el `ExoPlayer` no basta — las conexiones huérfanas son de la
     * `SurfaceView`. Aquí se destruye y se recrea la vista (igual que "salir y volver a entrar",
     * lo único que el usuario confirma que siempre funciona); al re-adjuntarla, el motor recarga
     * el canal automáticamente (ver `IptvPlaybackEngine.attachVideoOutput`).
     */
    private fun recreateMedia3Surface() {
        if (isFinishing || playbackErrorShown) return
        val frame = media3AspectFrame as? ViewGroup ?: return
        val old = media3Surface
        TramaLog.d(TAG, "RecreateVideoOutput -> recrear media3Surface (BufferQueue envenenada)")
        showMedia3Blackout() // tapa el hueco mientras se recrea la SurfaceView; se oculta al 1er frame
        playerManager.detachVideoSurface()
        old?.let { frame.removeView(it) }
        val fresh = SurfaceView(this).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        frame.addView(fresh, 0)
        media3Surface = fresh
        fresh.post {
            if (isFinishing || playbackErrorShown) return@post
            playerManager.attachVideoSurface(fresh)
        }
    }

    /**
     * Aplaza trabajo NO crítico para el primer fotograma (indicador de grabación,
     * enriquecido de EPG) a después de que startPlaybackAttached() haya lanzado
     * setMedia()+play(). El doble post garantiza que corre tras el post de
     * startPlaybackAttached() aunque este se encolara después.
     */
    private fun deferAfterPlaybackStart(block: () -> Unit) {
        videoAnchor.post {
            videoAnchor.post {
                if (!isFinishing && !playbackErrorShown) block()
            }
        }
    }

    /**
     * Estado de la pantalla (NO del motor): el canal en directo que se está viendo ahora. El
     * Intent conserva el canal con el que se ABRIÓ el reproductor; sin esto, si Android destruye
     * el proceso en segundo plano y recrea esta Activity, se volvía a aquel canal y no al último
     * al que se zapeó.
     */
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (!isLiveStream) return
        val liveUrl = liveStreamUrl.ifBlank { playbackUrl }
        if (liveUrl.isBlank()) return
        outState.putString(STATE_LIVE_URL, liveUrl)
        outState.putString(STATE_CHANNEL_ID, pendingChannelId)
        outState.putString(STATE_CHANNEL_TITLE, videoTitle)
        outState.putString(STATE_USER_AGENT, videoUserAgent)
    }

    /**
     * Recreación por el sistema con otro canal en pantalla que el del Intent: se arranca en ese
     * canal, en directo. La lista de zapeo del Intent (en memoria, perdida con el proceso, o con
     * el índice del canal original) no vale: se deja vacía y se reconstruye por el camino de
     * siempre a partir de [pendingChannelId]. Un Intent de catch-up se deja como está.
     */
    private fun restoreZappedChannel(savedInstanceState: Bundle?) {
        val state = savedInstanceState ?: return
        if (!isLiveStream || catchupState.isTimeshiftActive) return
        val savedUrl = state.getString(STATE_LIVE_URL).orEmpty()
        if (savedUrl.isBlank() || savedUrl == playbackUrl) return
        playbackUrl = savedUrl
        liveStreamUrl = savedUrl
        pendingChannelId = state.getString(STATE_CHANNEL_ID).orEmpty()
        videoTitle = state.getString(STATE_CHANNEL_TITLE)
        videoUserAgent = state.getString(STATE_USER_AGENT)
        programTitle = null
        channels = emptyList()
        currentChannelIndex = 0
        TramaLog.d(TAG, "Restauración del sistema: se vuelve al último canal zapeado \"$videoTitle\", no al del Intent")
    }

    private fun readIntentExtras() {
        videoUserAgent = intent.getStringExtra(PlayerIntent.EXTRA_USER_AGENT)
        videoTitle = intent.getStringExtra(PlayerIntent.EXTRA_TITLE)
        programTitle = intent.getStringExtra(PlayerIntent.EXTRA_PROGRAM_TITLE)
        isLiveStream = intent.getBooleanExtra(PlayerIntent.EXTRA_IS_LIVE, false)
        liveStreamUrl = intent.getStringExtra(PlayerIntent.EXTRA_LIVE_STREAM_URL).orEmpty().trim()
        if (intent.getBooleanExtra(PlayerIntent.EXTRA_CATCHUP_MODE, false)) {
            val startMs = intent.getLongExtra(PlayerIntent.EXTRA_CATCHUP_START_MS, 0L)
            val endMs = intent.getLongExtra(PlayerIntent.EXTRA_CATCHUP_END_MS, 0L)
            catchupState.programStartMs = startMs
            catchupState.programEndMs = endMs
            // Posición recordada (CatchupResumeStore): la URL ya viene resuelta desde ese instante
            // (CatchupPlaybackLauncher), aquí solo hay que alinear el origen del stream con ella.
            val resumeMs = intent.getLongExtra(PlayerIntent.EXTRA_CATCHUP_RESUME_MS, 0L)
            catchupState.streamStartMs = if (resumeMs > startMs) resumeMs else startMs
            catchupState.isTimeshiftActive = true
        }
        currentChannelIndex = intent.getIntExtra(PlayerIntent.EXTRA_CHANNEL_INDEX, 0)
        zapScope = ZapChannelScope.fromName(intent.getStringExtra(PlayerIntent.EXTRA_ZAP_SCOPE))
        catalogFullyLoaded = zapScope != ZapChannelScope.ALL_CHANNELS
        pendingChannelId = intent.getStringExtra(PlayerIntent.EXTRA_CHANNEL_ID).orEmpty()
        channelListSectionTitle = intent.getStringExtra(PlayerIntent.EXTRA_CHANNEL_LIST_SECTION)
        initialGuideCategoryId = intent.getStringExtra(PlayerIntent.EXTRA_INITIAL_GUIDE_CATEGORY_ID)
            ?.takeIf { it.isNotBlank() && it != TvGuideConstants.ALL_CHANNELS_ID }
        zapPayloadId = intent.getLongExtra(PlayerIntent.EXTRA_ZAP_PAYLOAD_ID, -1L)
        channels = when {
            zapPayloadId >= 0L -> PlayerChannelZapPayload.get(zapPayloadId).orEmpty()
            else -> {
                @Suppress("DEPRECATION", "UNCHECKED_CAST")
                (intent.getSerializableExtra(PlayerIntent.EXTRA_CHANNELS) as? ArrayList<PlayerChannelItem>)
                    .orEmpty()
            }
        }
        if (catchupState.isTimeshiftActive) {
            catchupSeedChannel = channels.getOrNull(currentChannelIndex) ?: channels.firstOrNull()
        }
        // Diagnóstico temporal (canal equivocado al abrir desde el slider): qué recibe realmente
        // esta pantalla, para comparar contra lo que el slider registró al pulsar.
        TramaLog.d(
            TAG,
            "readIntentExtras: title=\"$videoTitle\" pendingChannelId=$pendingChannelId " +
                "playbackUrl=${intent.getStringExtra(PlayerIntent.EXTRA_VIDEO_URL)} zapScope=$zapScope"
        )
    }

    /**
     * Arranque en frío del zapeo (primer arranque de la app, o revisión de catálogo recién
     * invalidada): si [PlayerZapCatalogDiskCache] guarda un catálogo completo de una vez anterior,
     * se adopta aquí como lista inicial -- puede haberse quedado algo desactualizado (canal
     * añadido/eliminado desde la última vez), pero deja "siguiente/anterior" y el panel de guía
     * utilizables de inmediato en vez de esperar el escaneo completo, que con catálogos grandes
     * repartidos en varias playlists puede tardar medio minuto. Misma resolución de índice
     * ([resolveChannelIndex]) y mismo merge de catch-up ([mergeCatchupChannelData]) que
     * [loadAllZapChannels], que sigue ejecutándose en paralelo (llamada aparte, sin tocar) y
     * sustituye esto por el catálogo real -- ya actualizado -- en cuanto termina. Si esa carga
     * real termina antes (más rápida por lo que sea), esta simplemente no pisa nada
     * (`catalogFullyLoaded` ya estaría a `true`).
     */
    private fun adoptDiskCachedZapCatalog() {
        lifecycleScope.launch {
            val cached = withContext(Dispatchers.IO) {
                TramaApplication.from(this@PlayerActivity).container.playerZapCatalogDiskCache.read()
            }
            if (cached.isNullOrEmpty() || isFinishing || isDestroyed || catalogFullyLoaded) return@launch
            diskCachedCatalog = cached
            // Guía YA abierta (el usuario la abrió en el primer segundo y solo ve el canal en
            // curso): el retraso de cortesía de abajo no tiene sentido, hay alguien mirando la
            // lista. Se adopta ya. Si la abre durante la espera, lo hace onChannelGuidePanelOpened().
            if (overlay.isChannelGuideOpen()) {
                applyDiskCachedCatalog(cached)
                return@launch
            }
            // AUDITORÍA "atasco en frío" (2026-09-14): esta lectura de disco es rápida y casi
            // siempre gana la carrera contra loadAllZapChannels() (escaneo real vía Room/red,
            // lanzado justo después, en paralelo) -- así que en la práctica esto SIEMPRE acababa
            // aplicando su propio overlay.setChannels()/notifyDataSetChanged() sobre el catálogo
            // completo, y loadAllZapChannels() lo repetía segundos después con el catálogo real.
            // Dos invalidaciones completas del RecyclerView en frío en vez de una, justo cuando el
            // proceso no tiene nada compilado por el JIT todavía (confirmado con trace de Perfetto).
            // Este delay le da a loadAllZapChannels() la oportunidad de terminar y marcar
            // catalogFullyLoaded primero en el caso común (playlists ya cacheadas) -- si lo consigue,
            // el chequeo de abajo hace que esta función no toque la UI en absoluto. Si de verdad
            // tarda más (catálogo grande sin cachear, "medio minuto" que menciona la doc de esta
            // función), este catálogo en disco se sigue aplicando igual tras la espera, sin perder
            // el propósito original de la función.
            delay(DISK_CACHE_ADOPTION_DELAY_MS)
            applyDiskCachedCatalog(cached)
        }
    }

    /**
     * Sustituye la semilla por el catálogo guardado en disco. Idempotente: no hace nada si el
     * catálogo completo (de disco o el real) ya está puesto, así que la pueden llamar tanto
     * [adoptDiskCachedZapCatalog] (tras su espera) como [onChannelGuidePanelOpened] (al instante,
     * si el usuario abre la guía antes) sin pisarse.
     */
    private fun applyDiskCachedCatalog(cached: List<PlayerChannelItem>) {
        if (isFinishing || isDestroyed || catalogFullyLoaded) return
        // Solo tiene sentido sobre "Todos los canales": con una categoría ya confirmada,
        // [channels] es esa categoría, no la semilla.
        if (currentZapCategoryId != TvGuideConstants.ALL_CHANNELS_ID) return
        val resolvedIndex = resolveChannelIndex(cached) ?: return
        val seed = catchupSeedChannel ?: channels.getOrNull(currentChannelIndex)
        currentChannelIndex = resolvedIndex
        channelsScopeGeneration++
        channels = cached.toMutableList().apply {
            getOrNull(currentChannelIndex)?.let { resolved ->
                if (seed != null) {
                    this[currentChannelIndex] = mergeCatchupChannelData(seed, resolved)
                }
            }
        }
        catchupSeedChannel = if (catchupState.isTimeshiftActive) {
            channels.getOrNull(currentChannelIndex)
        } else {
            null
        }
        catalogFullyLoaded = true
        overlay.setChannelListSection(channelListSectionTitle)
        overlay.setChannels(channels, currentChannelIndex)
        // Este catálogo en disco puede llegar mientras el usuario ya tiene la guía abierta
        // (semilla de 1 canal -> sustitución por lo cacheado) -- sin esto, RecyclerView
        // intentaría preservar el foco por POSICIÓN de adapter (misma fila 0 de antes), que
        // tras el cambio de tamaño de la lista puede ser un canal totalmente distinto. Forzar
        // scroll+foco al canal REAL en curso evita ese salto errático (ver focusChannelList).
        overlay.focusChannelList(currentChannelIndex)
        channels.getOrNull(currentChannelIndex)?.let { channel ->
            syncCatchupFromChannel(channel)
            syncArchiveBounds(channel)
            val displayed = displayChannelAtWallClock(channel, currentPlaybackWallClockMs())
            programTitle = displayed.programTitle
            overlay.updateChannelInfo(displayed, displayed.programTitle)
            observeRecordingIndicator(channel.channelId)
            if (!shouldSkipCatchupLaunchEnrich(channel)) {
                enrichChannelEpg(currentChannelIndex)
            }
            refreshCatchupOverlay()
        }
        retryPendingBoundaryZap()
    }

    private fun loadAllZapChannels() {
        lifecycleScope.launch {
            val seed = catchupSeedChannel ?: channels.getOrNull(currentChannelIndex)
            // DIAGNÓSTICO TEMPORAL (auditoría "Player -> IZQUIERDA -> guía", quitar tras
            // confirmar dónde se va el tiempo de la primera apertura del panel): esto es lo que
            // construye la lista completa de zapeo (todas las playlists), de la que sale tanto el
            // zapeo siguiente/anterior como los items que ve el panel de guía al pulsar IZQUIERDA.
            val loadAllChannelsStart = EpgMetrics.now()
            val loaded = withContext(Dispatchers.IO) {
                TramaApplication.from(this@PlayerActivity)
                    .container
                    .playerZapChannelLoader
                    .loadAllChannels()
            }
            EpgMetrics.log(
                "PLAYER_TO_GUIDE", EpgMetrics.elapsedMs(loadAllChannelsStart),
                "phase" to "loadAllZapChannels", "channels" to loaded.size
            )
            // A partir de aquí ya no hay más intentos de traer el catálogo completo (esta función
            // solo se llama una vez, ver onCreate) -- se marca ya "completo" tanto si resuelve
            // bien como si falla, para no bloquear el zapeo en el borde de la semilla para siempre.
            catalogFullyLoaded = true
            if (loaded.isEmpty() || isFinishing || isDestroyed) {
                retryPendingBoundaryZap()
                return@launch
            }
            if (currentZapCategoryId != TvGuideConstants.ALL_CHANNELS_ID) {
                // El usuario ya confirmó una categoría de la guía (onChannelSelected) mientras este
                // escaneo del catálogo completo corría en paralelo -- aplicarlo ahora pisaría ese
                // scope con "Todos los canales" sin que el usuario haya vuelto a tocar nada. El
                // catálogo completo se queda sin usar por ahora; si el usuario vuelve a "Todos los
                // canales" desde el selector, se pide de nuevo (y esta vez sale de caché, ver
                // PlayerZapChannelLoader.loadAllChannels).
                retryPendingBoundaryZap()
                return@launch
            }
            val resolvedIndex = resolveChannelIndex(loaded)
            if (resolvedIndex == null) {
                TramaLog.w(
                    TAG,
                    "No se pudo localizar el canal en curso (id=$pendingChannelId, url=$playbackUrl) " +
                        "en el catálogo recargado; se mantiene sin lista de zapeo para no reproducir otro canal"
                )
                retryPendingBoundaryZap()
                return@launch
            }
            if (isFinishing || isDestroyed) return@launch
            currentChannelIndex = resolvedIndex
            channelsScopeGeneration++
            // applyKnownEpg: la programación que ya se resolvió en esta sesión (canal en curso,
            // filas de la guía si estaba abierta sobre el catálogo de disco) se conserva. Sin
            // esto, la llegada del catálogo real dejaba en blanco filas que ya tenían programa y
            // obligaba a resolverlas otra vez.
            channels = applyKnownEpg(loaded).toMutableList().apply {
                getOrNull(currentChannelIndex)?.let { resolved ->
                    if (seed != null) {
                        this[currentChannelIndex] = mergeCatchupChannelData(seed, resolved)
                    }
                }
            }
            catchupSeedChannel = if (catchupState.isTimeshiftActive) {
                channels.getOrNull(currentChannelIndex)
            } else {
                null
            }
            overlay.setChannelListSection(channelListSectionTitle)
            val listReplaced = overlay.setChannels(channels, currentChannelIndex)
            // Ver el mismo comentario en adoptDiskCachedZapCatalog(): el catálogo completo puede
            // terminar de cargar con la guía ya abierta (semilla -> catálogo entero), forzar
            // scroll+foco al canal real evita un salto de foco errático. Si resultó ser la misma
            // lista que ya se veía (el catálogo de disco estaba al día), las filas se actualizan
            // en su sitio y NO se toca el foco: el usuario puede llevar ya un rato navegando.
            if (listReplaced) overlay.focusChannelList(currentChannelIndex)
            channels.getOrNull(currentChannelIndex)?.let { channel ->
                syncCatchupFromChannel(channel)
                syncArchiveBounds(channel)
                val displayed = displayChannelAtWallClock(channel, currentPlaybackWallClockMs())
                programTitle = displayed.programTitle
                overlay.updateChannelInfo(displayed, displayed.programTitle)
                observeRecordingIndicator(channel.channelId)
                if (!shouldSkipCatchupLaunchEnrich(channel)) {
                    enrichChannelEpg(currentChannelIndex)
                }
                refreshCatchupOverlay()
            } ?: pendingChannelId.takeIf { it.isNotBlank() }?.let { channelId ->
                observeRecordingIndicator(channelId)
            }
            retryPendingBoundaryZap()
        }
    }

    /** Retoma, si lo había, el zap que se ignoró por chocar con el borde de la semilla mientras
     * se cargaba el catálogo completo (ver onZapChannel/pendingBoundaryZapDelta). Se llama al
     * terminar loadAllZapChannels(), tanto si resolvió bien como si falló -- en ambos casos
     * catalogFullyLoaded ya es true, así que reintentar aquí no vuelve a bloquearse. */
    private fun retryPendingBoundaryZap() {
        pendingBoundaryZapDelta?.let { delta ->
            pendingBoundaryZapDelta = null
            onZapChannel(delta)
        }
    }

    /** Aplica un [PlayerChannelItem] ya enriquecido/con programa vigente a [index] -- común al
     * acierto de caché y a la resolución real en [enrichChannelEpg]. */
    private fun applyEnrichedChannel(index: Int, displayed: PlayerChannelItem) {
        channels = channels.toMutableList().apply { this[index] = displayed }
        if (displayed.channelId.isNotBlank() && displayed.epgPrograms.isNotEmpty()) {
            knownChannelEpg[displayed.channelId] = displayed
        }
        if (index == currentChannelIndex) {
            syncCatchupFromChannel(displayed)
            syncArchiveBounds(displayed)
            programTitle = displayed.programTitle
            overlay.updateChannelInfo(displayed, displayed.programTitle)
            if (!catchupState.isTimeshiftActive) {
                scheduleLiveProgramRefresh(displayed)
            }
            refreshCatchupOverlay()
        }
        overlay.updateChannelAt(index, displayed)
    }

    private fun enrichChannelEpg(index: Int) {
        if (!isLiveStream) return
        val channel = channels.getOrNull(index) ?: return
        val isCurrentCatchup = index == currentChannelIndex && catchupState.isTimeshiftActive
        epgEnrichJob?.cancel()

        // Volver a un canal cuyo programa vigente ya se había resuelto antes (p. ej. zapear a
        // otro canal y volver a este) NO debe repetir el pipeline completo
        // findEntry()+resolveChannelEpg() contra Room -- channel.epgPrograms ya tiene la
        // programación en memoria desde la vez anterior, y displayChannelAtWallClock() solo
        // necesita recalcular la ventana horaria a partir de ahí, sin tocar Room ni volver a
        // resolver a qué canal EPG corresponde este canal de la playlist.
        //
        // PERO el atajo solo vale si esa programación en memoria es la COMPLETA. Un canal con
        // catch-up necesita el historial (programas anteriores al actual) para las flechas de
        // "programa anterior/siguiente" de la barra (catchupProgramAtBoundary). La guía EPG de TV
        // siembra el canal con SOLO el programa en curso (EpgPlaybackBridge, para pintar título y
        // hora desde el primer fotograma): con ese único programa el atajo daba por hecha la EPG,
        // nunca se cargaba el historial desde Room y la flecha de programa anterior desaparecía en
        // TV (desde Inicio TV, sin EPG sembrada, sí aparecía). Si hay catch-up y la lista no tiene
        // ningún programa previo al actual, se pasa por la carga completa igualmente.
        val hasHistoryForCatchup = !channel.hasCatchup ||
            channel.epgPrograms.any { it.endTime <= channel.currentProgramStartEpochMs }
        // Solo TV: la guía siembra el canal con ÚNICAMENTE el programa en curso, así que el atajo
        // dejaba "A continuación" vacío (no hay programa posterior en memoria). Si no se conoce el
        // siguiente, se pasa por la carga completa desde Room.
        val hasNextForTv = !isTelevision ||
            channel.epgPrograms.any { it.startTime >= channel.currentProgramEndEpochMs }
        if (!isCurrentCatchup && channelHasCurrentProgram(channel) && hasHistoryForCatchup && hasNextForTv) {
            TramaLog.d(TAG, "EPG_CACHE_HIT channel=\"${channel.title}\" index=$index")
            val displayed = displayChannelAtWallClock(
                channel,
                catchupWallClockMs() ?: System.currentTimeMillis()
            )
            applyEnrichedChannel(index, displayed)
            TramaLog.d(TAG, "EPG_CHANNEL_READY channel=\"${channel.title}\" index=$index source=cache")
            return
        }

        TramaLog.d(TAG, "EPG_CACHE_MISS channel=\"${channel.title}\" index=$index")
        epgEnrichJob = lifecycleScope.launch {
            val mappingStartMs = SystemClock.elapsedRealtime()
            val catchupWallClock = catchupWallClockMs()
            val enriched = withContext(Dispatchers.IO) {
                TramaApplication.from(this@PlayerActivity)
                    .container
                    .playerChannelEpgEnricher
                    .enrich(channel, wallClockMs = catchupWallClock)
            }
            TramaLog.d(
                TAG,
                "EPG_CHANNEL_MAPPING_END channel=\"${channel.title}\" " +
                    "tookMs=${SystemClock.elapsedRealtime() - mappingStartMs}"
            )
            if (isFinishing) return@launch
            if (channels.getOrNull(index)?.streamUrl != channel.streamUrl) return@launch
            val mergedPrograms = mergeEpgPrograms(
                catchupSeedChannel?.epgPrograms.orEmpty(),
                channel.epgPrograms,
                enriched.epgPrograms
            )
            val merged = enriched.copy(epgPrograms = mergedPrograms)
            val displayed = displayChannelAtWallClock(
                merged,
                catchupWallClock ?: System.currentTimeMillis()
            )
            applyEnrichedChannel(index, displayed)
            TramaLog.d(
                TAG,
                "EPG_CHANNEL_READY channel=\"${channel.title}\" index=$index source=room " +
                    "totalMs=${SystemClock.elapsedRealtime() - mappingStartMs}"
            )
        }
    }

    private fun enrichFallbackChannelEpg() {
        if (!isLiveStream) return
        val channel = buildFallbackChannel() ?: return
        epgEnrichJob?.cancel()
        epgEnrichJob = lifecycleScope.launch {
            val catchupWallClock = catchupWallClockMs()
            val enriched = withContext(Dispatchers.IO) {
                TramaApplication.from(this@PlayerActivity)
                    .container
                    .playerChannelEpgEnricher
                    .enrich(channel, wallClockMs = catchupWallClock)
            }
            if (isFinishing) return@launch
            val mergedPrograms = mergeEpgPrograms(
                catchupSeedChannel?.epgPrograms.orEmpty(),
                enriched.epgPrograms
            )
            val merged = enriched.copy(epgPrograms = mergedPrograms)
            val displayed = displayChannelAtWallClock(
                merged,
                catchupWallClock ?: System.currentTimeMillis()
            )
            programTitle = displayed.programTitle
            enrichedFallbackChannel = displayed
            syncCatchupFromChannel(displayed)
            overlay.updateChannelInfo(displayed, programTitle)
            if (!catchupState.isTimeshiftActive) {
                scheduleLiveProgramRefresh(displayed)
            }
            refreshCatchupOverlay()
        }
    }

    private fun syncArchiveBounds(channel: PlayerChannelItem) {
        archiveBoundsJob?.cancel()
        if (!channel.hasCatchup) {
            catchupState.archiveStartMs = 0L
            catchupState.archiveDurationDays = 0
            return
        }
        val playlistId = channel.playlistId
        if (playlistId == null) {
            catchupState.archiveDurationDays = CatchupArchiveWindow.effectiveArchiveDays(
                playlist = null,
                channelDays = channel.catchupArchiveDays
            )
            return
        }
        val expectedStreamUrl = channel.streamUrl
        archiveBoundsJob = lifecycleScope.launch {
            val playlist = withContext(Dispatchers.IO) {
                TramaApplication.from(this@PlayerActivity)
                    .container
                    .playlistRepository
                    .getPlaylistById(playlistId)
            }
            if (getCurrentChannel()?.streamUrl != expectedStreamUrl) return@launch
            catchupState.archiveDurationDays = CatchupArchiveWindow.effectiveArchiveDays(
                playlist = playlist,
                channelDays = channel.catchupArchiveDays
            )
            catchupState.archiveStartMs = 0L
            if (::overlay.isInitialized) {
                refreshCatchupOverlay()
            }
        }
    }

    private fun scheduleLiveProgramRefresh(channel: PlayerChannelItem) {
        if (!isLiveStream || catchupState.isTimeshiftActive) return
        liveProgramRefresher.schedule(channel.currentProgramEndEpochMs)
    }

    private fun shouldSkipCatchupLaunchEnrich(channel: PlayerChannelItem): Boolean =
        catchupState.isTimeshiftActive &&
            channel.epgPrograms.isNotEmpty() &&
            channel.programTitle.isNotBlank()

    private fun catchupWallClockMs(): Long? =
        if (catchupState.isTimeshiftActive) {
            catchupState.currentWallClockMs(playbackPositionMs())
        } else {
            null
        }

    private fun mergeEpgPrograms(vararg programLists: List<TvProgram>): List<TvProgram> =
        programLists
            .asSequence()
            .flatMap { it.asSequence() }
            .distinctBy { it.startTime }
            .sortedBy { it.startTime }
            .toList()

    override fun onProgramInfoRequested() {
        enrichChannelEpg(currentChannelIndex)
    }

    override fun onChannelGuideOpened() {
        if (catchupState.isTimeshiftActive) {
            refreshDisplayedChannelInfo()
        }
        // showChannelPanel() dispara varias llamadas casi simultáneas a
        // onChannelGuideVisibleRange() (el propio submit()/layout, el post{} explícito y, en TV,
        // el foco inicial moviendo el scroll) -- sin este reseteo, esas pocas llamadas quedaban
        // tan pegadas entre sí en el tiempo que el coalescing de enrichChannelsEpgRange() las
        // trataba como una ráfaga y la ganadora esperaba casi los GUIDE_EPG_DEBOUNCE_MS enteros
        // solo por ABRIR el panel una vez, no por que el usuario estuviera navegando rápido de
        // verdad. Al resetear aquí, la primera petición tras abrir el panel es siempre inmediata.
        lastGuideEpgRequestAtMs = 0L
    }

    override fun onChannelGuideVisibleRange(firstVisible: Int, lastVisible: Int) {
        // Con una categoría en previsualización, el rango visible es sobre ESA lista, no sobre
        // [channels] -- enrichChannelsEpgRange (scope real) se queda intacto para "Todos los
        // canales"/categoría confirmada, tal cual funcionaba antes de existir el selector.
        if (previewedCategoryChannels != null) {
            previewEnrichRange(firstVisible, lastVisible + TvGuideConstants.EPG_ENRICH_AHEAD)
        } else {
            enrichChannelsEpgRange(firstVisible, lastVisible + TvGuideConstants.EPG_ENRICH_AHEAD)
        }
    }

    override fun onChannelGuidePanelOpened() {
        // Cualquier categoría que se estuviera hojeando (sin confirmar ningún canal) en la
        // apertura anterior se descarta -- reabrir la guía SIEMPRE debe partir de la categoría
        // REAL, la que contiene el canal que se está reproduciendo ahora mismo, nunca de la
        // última que se estuviera mirando. overlay.showChannelPanel() ya volvió a mostrar
        // [channels] tal cual antes de llamar aquí.
        guideCategoryLoadJob?.cancel()
        previewEnrichJob?.cancel()
        previewedCategoryChannels = null
        previewedCategoryId = null
        // Guía abierta nada más arrancar el reproductor: [channels] aún es la semilla de 1 canal y
        // el catálogo de disco espera su retraso de cortesía (ver adoptDiskCachedZapCatalog). Esta
        // llamada llega ANTES de que el panel pinte su lista (PlayerOverlay.showChannelPanel), así
        // que adoptarlo aquí hace que la primera lista que se ve ya sea la completa, con el canal
        // en curso en su sitio, en vez de una sola fila que se sustituye medio segundo después.
        if (!catalogFullyLoaded) diskCachedCatalog?.let(::applyDiskCachedCatalog)
        lifecycleScope.launch {
            val categories = loadGuideCategories()
            val category = categories.find { it.id == currentZapCategoryId } ?: categories.firstOrNull()
                ?: return@launch
            guideCategoryIndex = categories.indexOf(category).coerceAtLeast(0)
            overlay.setChannelCategoryLabel(formatGuideCategoryLabel(category))
        }
    }

    override fun onGuideCategoryStep(direction: Int) {
        if (channels.isEmpty()) return
        // Un solo job en vuelo: si el usuario pulsa varias veces seguidas antes de que
        // loadGuideCategories() resuelva (solo puede pasar la primera vez, luego guideStructure ya
        // está cacheada y esto no suspende de verdad), la pulsada más reciente es la que manda --
        // sin esto, dos corrutinas concurrentes podían leer/incrementar guideCategoryIndex a la
        // vez y perder un paso (acabar en la categoría equivocada tras pulsar rápido).
        guideCategoryStepJob?.cancel()
        guideCategoryStepJob = lifecycleScope.launch {
            val categories = loadGuideCategories()
            if (categories.size <= 1) return@launch
            guideCategoryIndex = (guideCategoryIndex + direction).mod(categories.size)
            val category = categories[guideCategoryIndex]
            // Feedback inmediato en cada pulsación (el nombre ya cambia), pero la parte cara --
            // pedir los canales de esa categoría a Room -- se demora un poco: si el usuario
            // mantiene pulsado o encadena varias pulsaciones seguidas, cada una cancela este mismo
            // job (guideCategoryStepJob) antes de que el delay termine, así que solo la categoría
            // en la que el usuario REALMENTE se detiene llega a pedir nada; las intermedias, por
            // las que solo se pasó de largo, no pagan ninguna consulta. Mismo patrón que ya usan
            // enrichChannelsEpgRange (GUIDE_EPG_DEBOUNCE_MS) y el zapeo (requestChannelSwitchCoalesced).
            overlay.setChannelCategoryLabel(formatGuideCategoryLabel(category))
            delay(CATEGORY_STEP_DEBOUNCE_MS)
            if (category.id == currentZapCategoryId) {
                // De vuelta a la categoría REAL: no hay nada que pedir, [channels] ya la tiene.
                guideCategoryLoadJob?.cancel()
                previewEnrichJob?.cancel()
                previewedCategoryChannels = null
                previewedCategoryId = null
                overlay.clearPreview()
            } else {
                previewGuideCategory(category)
            }
        }
    }

    /**
     * Arranque del reproductor DESDE una categoría concreta (guía TV Canvas o sección "TV" de
     * móvil, ver [PlayerIntent.EXTRA_INITIAL_GUIDE_CATEGORY_ID]): el scope de zapeo empieza ya en
     * esa categoría en vez de "Todos los canales", así que "siguiente" desde el primer fotograma
     * ya solo recorre esa categoría. A diferencia de [previewGuideCategory] (que NUNCA toca
     * [channels]), esto SÍ es una confirmación directa -- no hay "canal en reproducción" previo
     * que perder, el que llega por Intent ya es el que se va a reproducir.
     *
     * Si la categoría no se identifica (borrada entre la guía de origen y este arranque, o algún
     * desajuste de catálogo) cae al camino de siempre: catálogo completo vía
     * [adoptDiskCachedZapCatalog]/[loadAllZapChannels]/[extendSeedForward], igual que si nunca se
     * hubiera pasado ninguna categoría.
     */
    private fun applyInitialGuideCategory(categoryId: String) {
        lifecycleScope.launch {
            val categories = loadGuideCategories()
            val category = categories.find { it.id == categoryId }
            if (category == null) {
                TramaLog.w(TAG, "applyInitialGuideCategory: categoría \"$categoryId\" no encontrada, usando Todos los canales")
                // Ver el mismo comentario en onCreate: extendSeedForward() ya no se llama de forma
                // proactiva aquí (mismo "camino de siempre" que el arranque normal en ALL_CHANNELS,
                // ver KDoc de esta función) -- conserva su comportamiento reactivo vía onZapChannel.
                adoptDiskCachedZapCatalog()
                loadAllZapChannels()
                return@launch
            }
            val playingChannelId = getCurrentChannel()?.channelId
            val merged = withContext(Dispatchers.IO) { fetchCategoryChannels(category) }
            if (isFinishing || isDestroyed) return@launch
            if (merged.isEmpty()) {
                adoptDiskCachedZapCatalog()
                loadAllZapChannels()
                return@launch
            }
            val highlightIndex = merged.indexOfFirst {
                it.channelId.isNotBlank() && it.channelId == playingChannelId
            }
            channelsScopeGeneration++
            channels = merged
            currentChannelIndex = highlightIndex.coerceAtLeast(0)
            currentZapCategoryId = category.id
            TramaApplication.from(this@PlayerActivity).container.lastPlayedChannelStore.saveGuideCategory(category.id)
            guideCategoryIndex = categories.indexOf(category).coerceAtLeast(0)
            // Igual que loadAllZapChannels(): en cuanto channels representa un scope completo (una
            // categoría entera), el zapeo puede envolver sin esperar a nada más.
            catalogFullyLoaded = true
            overlay.setChannels(merged, highlightIndex)
            overlay.focusChannelList(highlightIndex)
            rememberKnownEpg(merged)

            if (!isLiveStream) return@launch
            val initialEnd = minOf(TvGuideConstants.EPG_INITIAL_ENRICH_COUNT - 1, merged.lastIndex)
            if (initialEnd >= 0) enrichChannelsEpgRange(0, initialEnd)
        }.invokeOnCompletion { initialGuideCategoryResolved = true }
    }

    /** [TvGuideRepository.loadStructure] ya cachea internamente -- este campo solo evita el salto
     *  a IO en cada pulsación de D-pad mientras la guía está abierta con la misma estructura. */
    private suspend fun loadGuideCategories(): List<TvGuideCategory> {
        guideStructure?.let { return it.categories }
        val structure = withContext(Dispatchers.IO) {
            TramaApplication.from(this@PlayerActivity).container.tvGuideRepository.loadStructure()
        }
        guideStructure = structure
        return structure.categories
    }

    /**
     * Canales de [category] ya resueltos con lo que se conozca de su EPG (ver [applyKnownEpg]) --
     * "Todos los canales" reutiliza el MISMO catálogo cacheado por revisión que ya usa
     * loadAllZapChannels() ([PlayerZapChannelLoader.loadAllChannels]); cualquier otra categoría usa
     * [TvGuideRepository.loadChannelsPage] -- la MISMA fuente que ya usan TvViewModel/
     * EpgGuideFragment para esa categoría, así que la lista de canales es exactamente la misma que
     * en el resto de la app (nunca una lógica de filtrado distinta inventada aquí). Usada tanto
     * para CONFIRMAR un scope ([applyInitialGuideCategory]) como para HOJEAR uno sin confirmarlo
     * ([previewGuideCategory]).
     */
    private suspend fun fetchCategoryChannels(category: TvGuideCategory): List<PlayerChannelItem> {
        val container = TramaApplication.from(this).container
        val fresh = if (category.id == TvGuideConstants.ALL_CHANNELS_ID) {
            container.playerZapChannelLoader.loadAllChannels()
        } else {
            container.playerZapChannelLoader.loadChannels(loadAllEntriesForCategory(category.id))
        }
        return applyKnownEpg(fresh)
    }

    /**
     * Muestra los canales de [category] en la guía SIN tocar [channels]/[currentChannelIndex] --
     * el usuario está hojeando con izquierda/derecha, no ha confirmado nada todavía. "Canal
     * actual" ([getCurrentChannel]), la info del programa (OK/INFO) y el zapeo (siguiente/
     * anterior) siguen refiriéndose al canal REALMENTE en reproducción hasta que
     * [onChannelSelected] confirme esta categoría (el usuario elige un canal de ella).
     *
     * El EPG de cada canal se reaprovecha de [knownChannelEpg] (acumulado de CUALQUIER categoría
     * ya visitada en esta sesión) antes de pedir nada nuevo -- un canal que ya tenía programación
     * resuelta se muestra al instante. Solo lo que sigue sin EPG conocida entra en el mismo
     * enriquecido inicial acotado que ya usa el resto de la guía (EPG_INITIAL_ENRICH_COUNT), nunca
     * la categoría entera de golpe -- el resto llega por scroll ([previewEnrichRange]).
     */
    private fun previewGuideCategory(category: TvGuideCategory) {
        // La etiqueta ya la puso onGuideCategoryStep antes del debounce -- aquí solo queda pedir
        // los canales de verdad.
        val myToken = ++guideCategoryLoadToken
        guideCategoryLoadJob?.cancel()
        previewEnrichJob?.cancel()
        // El primer lote de ESTA categoría no debe arrastrar el debounce de un scroll anterior (de
        // esta categoría o de otra): sin esto, cambiar de categoría y quedarse quieto podía tardar
        // hasta GUIDE_EPG_DEBOUNCE_MS de más en mostrar el primer programa sin motivo real.
        lastPreviewEpgRequestAtMs = 0L
        guideCategoryLoadJob = lifecycleScope.launch {
            val playingChannelId = getCurrentChannel()?.channelId
            val merged = withContext(Dispatchers.IO) { fetchCategoryChannels(category) }
            if (myToken != guideCategoryLoadToken || isFinishing || isDestroyed) return@launch
            if (merged.isEmpty()) return@launch

            val highlightIndex = merged.indexOfFirst {
                it.channelId.isNotBlank() && it.channelId == playingChannelId
            }
            previewedCategoryChannels = merged
            previewedCategoryId = category.id
            overlay.previewCategoryChannels(merged, highlightIndex)
            overlay.focusChannelList(highlightIndex)
            rememberKnownEpg(merged)

            if (!isLiveStream) return@launch
            val initialEnd = minOf(TvGuideConstants.EPG_INITIAL_ENRICH_COUNT - 1, merged.lastIndex)
            if (initialEnd >= 0) previewEnrichRange(0, initialEnd)
        }
    }

    /**
     * Igual que [enrichChannelsEpgRange] pero para una categoría en previsualización -- sin nada
     * de lo específico de catch-up del canal en curso (una fila de previsualización nunca ES el
     * canal en reproducción por definición: si lo fuera, [onChannelSelected] ya la habría
     * confirmado). Escribe el resultado en [previewedCategoryChannels], nunca en [channels].
     */
    private fun previewEnrichRange(start: Int, end: Int) {
        val preview = previewedCategoryChannels ?: return
        if (!isLiveStream || preview.isEmpty()) return
        val safeStart = start.coerceAtLeast(0)
        val safeEnd = end.coerceAtMost(preview.lastIndex)
        if (safeStart > safeEnd) return

        previewEnrichJob?.cancel()
        val now = SystemClock.elapsedRealtime()
        val sinceLastRequest = now - lastPreviewEpgRequestAtMs
        lastPreviewEpgRequestAtMs = now
        previewEnrichJob = lifecycleScope.launch {
            // Mismo coalescing que enrichChannelsEpgRange: con D-pad, cada paso de foco/scroll
            // vuelve a llamar aquí -- sin esto, cada pulsación cancelaba el enriquecido en curso
            // antes de que terminara ni una sola fila, y con la categoría en previsualización esas
            // consultas a Room competían además con las del propio cambio de categoría
            // (previewGuideCategory), justo lo que se notaba como "se ralentiza mucho". Una
            // pulsada aislada sigue siendo inmediata; solo espera lo que falte de una ráfaga real.
            if (sinceLastRequest < GUIDE_EPG_DEBOUNCE_MS) {
                delay(GUIDE_EPG_DEBOUNCE_MS - sinceLastRequest)
            }
            val enricher = TramaApplication.from(this@PlayerActivity).container.playerChannelEpgEnricher
            val working = preview.toMutableList()
            data class PendingRow(val index: Int, val channel: PlayerChannelItem)
            val pending = (safeStart..safeEnd).mapNotNull { index ->
                val channel = working.getOrNull(index) ?: return@mapNotNull null
                if (channelHasCurrentProgram(channel)) null else PendingRow(index, channel)
            }
            if (pending.isEmpty()) return@launch
            val enriched = withContext(Dispatchers.IO) { enricher.enrichRange(pending.map { it.channel }) }
            // Si mientras tanto se cerró la guía, se confirmó un canal, o se hojeó a OTRA
            // categoría, [previewedCategoryChannels] ya no es la misma lista que [preview] --
            // descartar en vez de aplicar un resultado que ya no corresponde a nada visible.
            if (isFinishing || previewedCategoryChannels !== preview) return@launch

            pending.forEachIndexed { i, row ->
                val result = enriched.getOrNull(i) ?: return@forEachIndexed
                if (working.getOrNull(row.index)?.streamUrl != row.channel.streamUrl) return@forEachIndexed
                working[row.index] = result
                if (result.channelId.isNotBlank() && result.epgPrograms.isNotEmpty()) {
                    knownChannelEpg[result.channelId] = result
                }
            }
            previewedCategoryChannels = working
            overlay.updatePreviewRange(safeStart, working.subList(safeStart, safeEnd + 1))
        }
    }

    /** Todas las páginas de [categoryId] vía [TvGuideRepository.loadChannelsPage] -- la MISMA
     *  consulta paginada, sobre el MISMO repositorio, que ya usan TvViewModel (spinner de
     *  categorías de la pantalla "TV") y EpgGuideFragment (pills de la guía Canvas) -- nunca una
     *  fuente de canales-por-categoría distinta. Aquí se agotan todas las páginas de una vez
     *  porque el panel del reproductor no pagina su lista al hacer scroll (a diferencia de esas
     *  dos pantallas); el propio [ChannelDao] resuelve cada página con un `LIMIT`/`OFFSET` por
     *  clave, así que agotarlas todas es una serie de consultas locales baratas, no una sola
     *  consulta cara.
     */
    private suspend fun loadAllEntriesForCategory(categoryId: String): List<TvGuideChannelEntry> {
        val repository = TramaApplication.from(this).container.tvGuideRepository
        val result = mutableListOf<TvGuideChannelEntry>()
        var cursor: TvGuideChannelCursor? = null
        do {
            val page = repository.loadChannelsPage(categoryId, cursor, TvGuideConstants.CHANNEL_BATCH_SIZE)
            result += page.entries
            cursor = page.nextCursor
        } while (cursor != null)
        return result
    }

    /**
     * Sustituye en [fresh] el programa actual/siguiente por el que ya se conoce de ESE canal
     * (por [PlayerChannelItem.channelId]) de cualquier categoría visitada antes en esta sesión --
     * ver [knownChannelEpg]. Puramente en memoria (sin Room ni EpgResolutionCache): es la
     * optimización central de "cambiar de categoría no debe volver a resolver EPG que ya
     * teníamos".
     */
    private fun applyKnownEpg(fresh: List<PlayerChannelItem>): List<PlayerChannelItem> {
        if (knownChannelEpg.isEmpty()) return fresh
        return fresh.map { item ->
            val known = knownChannelEpg[item.channelId] ?: return@map item
            item.copy(
                programTitle = known.programTitle,
                programDescription = known.programDescription,
                programTime = known.programTime,
                nextProgramTitle = known.nextProgramTitle,
                nextProgramTime = known.nextProgramTime,
                currentProgramStartEpochMs = known.currentProgramStartEpochMs,
                currentProgramEndEpochMs = known.currentProgramEndEpochMs,
                epgPrograms = known.epgPrograms
            )
        }
    }

    /** Acumula, por [PlayerChannelItem.channelId], el último canal con EPG ya resuelta -- de
     *  CUALQUIER categoría/scope visto en esta sesión del reproductor, no solo la anterior. Ver
     *  [applyKnownEpg]. */
    private fun rememberKnownEpg(items: Collection<PlayerChannelItem>) {
        for (item in items) {
            if (item.channelId.isNotBlank() && item.epgPrograms.isNotEmpty()) {
                knownChannelEpg[item.channelId] = item
            }
        }
    }

    /** Misma lógica de etiqueta que [com.trama.trama.ui.androidtv.epg.EpgCategoryAdapter.label] /
     *  [com.trama.trama.ui.fragments.TvFragment.formatCategorySpinnerLabel] -- "Todos los
     *  canales" / nombre solo / "nombre · lista" -- para que el selector del reproductor luzca
     *  igual que el resto de la app. */
    private fun formatGuideCategoryLabel(category: TvGuideCategory): String {
        val structure = guideStructure
        val baseName = if (category.id == TvGuideConstants.ALL_CHANNELS_ID) {
            getString(R.string.tv_all_channels)
        } else {
            category.name
        }
        if (structure == null || !structure.showPlaylistLabels ||
            category.id == TvGuideConstants.ALL_CHANNELS_ID || category.playlistId == null
        ) {
            return baseName
        }
        val playlistName = structure.playlistNames[category.playlistId]?.trim().orEmpty()
        if (playlistName.isEmpty()) return baseName
        return getString(R.string.tv_category_spinner_with_playlist, baseName, playlistName)
    }

    private fun enrichChannelsEpgRange(start: Int, end: Int) {
        if (!isLiveStream || channels.isEmpty()) return
        val safeStart = start.coerceAtLeast(0)
        val safeEnd = end.coerceAtMost(channels.lastIndex)
        if (safeStart > safeEnd) return

        guideEpgJob?.cancel()
        val now = SystemClock.elapsedRealtime()
        val sinceLastRequest = now - lastGuideEpgRequestAtMs
        lastGuideEpgRequestAtMs = now
        // DIAGNÓSTICO TEMPORAL (auditoría "Player -> IZQUIERDA -> guía", quitar tras confirmar
        // dónde se va el tiempo): guideOpenStartMs cubre desde que se pide el rango visible
        // (~el propio momento de abrir el panel, ver PlayerOverlay.showChannelPanel/
        // reportChannelGuideVisibleRange) hasta que todas las filas de ese rango están
        // enriquecidas ("fullGuideReady" más abajo).
        val guideOpenStartMs = EpgMetrics.now()
        guideEpgJob = lifecycleScope.launch {
            // Con D-pad en TV, cada paso de foco en la guía dispara onChannelGuideVisibleRange()
            // de nuevo -- sin coalescer, cada pulsación cancelaba el enriquecido en curso antes
            // de que terminara ni una sola fila, así que las filas podían no llegar a mostrar su
            // programa mientras el usuario seguía navegando rápido. Igual que el zapeo
            // (requestChannelSwitchCoalesced): una petición aislada (el caso normal, p. ej. abrir
            // la guía una vez) sigue siendo inmediata -- solo espera cuando de verdad hay una
            // ráfaga de peticiones seguidas, y solo lo que falte de esa ventana, no la ventana
            // entera cada vez.
            if (sinceLastRequest < GUIDE_EPG_DEBOUNCE_MS) {
                delay(GUIDE_EPG_DEBOUNCE_MS - sinceLastRequest)
            }
            val enricher = TramaApplication.from(this@PlayerActivity)
                .container
                .playerChannelEpgEnricher
            val catchupWallClock = catchupWallClockMs()
            // Referencia de [channels] ANTES de las siguientes suspensiones (enrichRange() salta a
            // IO más abajo) -- si mientras tanto se confirma otra categoría/canal (onChannelSelected,
            // applyInitialGuideCategory) o se extiende el catálogo (extendSeedForward), [channels]
            // pasa a apuntar a una lista NUEVA. Sin comprobar esto antes de escribir el resultado,
            // "channels = working" de más abajo pisaba esa lista nueva con esta instantánea vieja
            // (canales, orden y logos incluidos) en cuanto este enriquecido terminaba -- el bug de
            // "el orden y los logos de canales cambian solos" al hojear categorías con la guía
            // abierta. Igual que ya hace previewEnrichRange con previewedCategoryChannels.
            //
            // Lo que invalida el resultado es que cambie el SCOPE ([channelsScopeGeneration]), no
            // la referencia de la lista: [applyEnrichedChannel] también reasigna [channels] (a una
            // copia con UNA fila cambiada) cada vez que termina el enriquecido del canal en curso
            // o su refresco periódico. Comparando referencias, ese cambio de una sola fila tiraba
            // a la basura el enriquecido de TODAS las filas visibles, y nada volvía a pedirlo hasta
            // que el usuario movía la lista: "solo carga la guía del canal actual; al moverte,
            // carga el resto". Típico justo al abrir la guía en el arranque, cuando ambos
            // enriquecidos salen a la vez.
            val scopeGeneration = channelsScopeGeneration
            val baseChannels = channels
            val working = baseChannels.toMutableList()

            // Antes: un enricher.enrich() por canal, uno detrás de otro -- con listas grandes,
            // cada paso de D-pad en la guía pagaba la suma de TODOS los canales del rango, no el
            // coste de uno solo. enrichRange() resuelve la fuente EPG de todo el rango en un
            // único lote por playlist (mismo patrón que ya usan HomeLiveRepository/TvViewModel
            // vía EpgResolutionCache.resolveBatch) -- no cambia qué se resuelve para cada canal,
            // solo cuántas veces se paga la parte de Room que es igual para todos.
            data class PendingRow(val rangeIndex: Int, val channel: PlayerChannelItem)
            val pending = mutableListOf<PendingRow>()
            for (index in safeStart..safeEnd) {
                val channel = working.getOrNull(index) ?: continue
                val isCurrentCatchup = index == currentChannelIndex && catchupState.isTimeshiftActive
                if (!isCurrentCatchup && channelHasCurrentProgram(channel)) {
                    if (GUIDE_ROW_DIAG_LOGS) TramaLog.d(TAG, "EPG_CACHE_HIT channel=\"${channel.title}\" index=$index (guía)")
                    continue
                }
                if (GUIDE_ROW_DIAG_LOGS) TramaLog.d(TAG, "EPG_CACHE_MISS channel=\"${channel.title}\" index=$index (guía)")
                pending.add(PendingRow(index, channel))
            }
            val visibleCount = safeEnd - safeStart + 1
            EpgMetrics.log(
                "PLAYER_TO_GUIDE", EpgMetrics.elapsedMs(guideOpenStartMs),
                "phase" to "guideOpen", "visible" to visibleCount,
                "channelsAlreadyResolved" to (visibleCount - pending.size), "toEnrich" to pending.size
            )
            if (pending.isEmpty()) {
                EpgMetrics.log(
                    "PLAYER_TO_GUIDE", EpgMetrics.elapsedMs(guideOpenStartMs),
                    "phase" to "fullGuideReady", "toEnrich" to 0
                )
                return@launch
            }

            val mappingStartMs = SystemClock.elapsedRealtime()
            val wallClockMsByIndex = pending.mapIndexedNotNull { batchIndex, row ->
                if (row.rangeIndex == currentChannelIndex) batchIndex to catchupWallClock else null
            }.toMap()
            val enrichedList = withContext(Dispatchers.IO) {
                enricher.enrichRange(pending.map { it.channel }, wallClockMsByIndex)
            }
            val enrichEpgIndicesMs = SystemClock.elapsedRealtime() - mappingStartMs
            TramaLog.d(
                TAG,
                "EPG_CHANNEL_MAPPING_END channels=${pending.size} (guía) tookMs=$enrichEpgIndicesMs"
            )
            EpgMetrics.log(
                "PLAYER_TO_GUIDE", enrichEpgIndicesMs,
                "phase" to "enrichEpgIndices", "channels" to pending.size
            )
            if (isFinishing) return@launch

            // Antes: overlay.updateChannelAt() + yield() por fila -- evitaba el "Skipped N
            // frames" de aplicar 15-16 filas de golpe sin ceder nunca el hilo, pero a cambio
            // esparcía la aparición visual de los canales a lo largo de hasta 1-2s (cada canal
            // apareciendo en su propio frame, uno detrás de otro) -- justo lo que se percibía como
            // "muy lento" aunque el backend ya hubiera terminado. Igual que el slider de Inicio
            // (TvChannelRowAdapter.updateRange): se calcula todo el lote en memoria primero y se
            // aplica al RecyclerView en una única pasada (overlay.updateChannelRange más abajo) --
            // RecyclerView re-bindea un rango entero de forma eficiente sin el jank que el yield()
            // evitaba, porque ya no son N notifyItemChanged sueltos sino uno solo por rango.
            var currentChannelDisplayed: PlayerChannelItem? = null
            pending.forEachIndexed { batchIndex, row ->
                val index = row.rangeIndex
                val channel = row.channel
                val enriched = enrichedList.getOrNull(batchIndex) ?: return@forEachIndexed
                if (working.getOrNull(index)?.streamUrl != channel.streamUrl) return@forEachIndexed

                val mergedPrograms = mergeEpgPrograms(
                    if (index == currentChannelIndex) catchupSeedChannel?.epgPrograms.orEmpty() else emptyList(),
                    channel.epgPrograms,
                    enriched.epgPrograms
                )
                val merged = enriched.copy(epgPrograms = mergedPrograms)
                val displayed = if (index == currentChannelIndex) {
                    displayChannelAtWallClock(
                        merged,
                        catchupWallClock ?: System.currentTimeMillis()
                    )
                } else {
                    merged
                }
                working[index] = displayed
                if (displayed.channelId.isNotBlank() && displayed.epgPrograms.isNotEmpty()) {
                    knownChannelEpg[displayed.channelId] = displayed
                }
                if (index == currentChannelIndex) currentChannelDisplayed = displayed
                if (GUIDE_ROW_DIAG_LOGS) {
                    TramaLog.d(
                        TAG,
                        "EPG_CHANNEL_READY channel=\"${channel.title}\" index=$index (guía) source=room"
                    )
                }
            }
            if (isFinishing) return@launch
            if (channelsScopeGeneration != scopeGeneration) {
                // [channels] ya es OTRO scope (ver el comentario en baseChannels más arriba) --
                // este resultado ya no corresponde a nada visible, descartarlo en vez de pisar la
                // lista actual. knownChannelEpg ya quedó al día en el bucle de arriba, así que lo
                // aprendido sobre cada canal no se pierde -- solo no se usa para reescribir
                // [channels] ahora mismo.
                return@launch
            }
            if (channels !== baseChannels) {
                // Mismo scope, pero alguien tocó filas sueltas mientras tanto (applyEnrichedChannel,
                // canales añadidos al final): se vuelca lo calculado sobre la lista VIGENTE, fila a
                // fila, y solo en las que siguen intactas desde la instantánea -- una fila que otro
                // ya actualizó (p. ej. el canal en curso, con su historial de catch-up) se respeta.
                val current = channels.toMutableList()
                pending.forEach { row ->
                    val index = row.rangeIndex
                    if (current.getOrNull(index) === row.channel) {
                        current[index] = working[index]
                    } else {
                        current.getOrNull(index)?.let { working[index] = it }
                        if (index == currentChannelIndex) currentChannelDisplayed = null
                    }
                }
                channels = current
            } else {
                channels = working
            }

            currentChannelDisplayed?.let { displayed ->
                syncCatchupFromChannel(displayed)
                syncArchiveBounds(displayed)
                programTitle = displayed.programTitle
                overlay.updateChannelInfo(displayed, displayed.programTitle)
                refreshCatchupOverlay()
            }
            val rangeStart = pending.minOf { it.rangeIndex }
            val rangeEnd = pending.maxOf { it.rangeIndex }
            overlay.updateChannelRange(rangeStart, working.subList(rangeStart, rangeEnd + 1))

            EpgMetrics.log(
                "PLAYER_TO_GUIDE", EpgMetrics.elapsedMs(guideOpenStartMs),
                "phase" to "fullGuideReady", "toEnrich" to pending.size
            )
        }
    }

    private fun refreshDisplayedChannelInfo() {
        val channel = getCurrentChannel() ?: return
        val displayed = displayChannelAtWallClock(channel, currentPlaybackWallClockMs())
        programTitle = displayed.programTitle
        overlay.updateChannelInfo(displayed, displayed.programTitle)
        buildCatchupProgramSeekState()?.let { state ->
            overlay.updateCatchupProgramNavButtons(state)
        }
    }

    private fun channelHasCurrentProgram(channel: PlayerChannelItem): Boolean {
        val now = System.currentTimeMillis()
        return channel.programTitle.isNotBlank() &&
            channel.currentProgramStartEpochMs > 0L &&
            channel.currentProgramEndEpochMs > now
    }

    /**
     * `null` si no se pudo identificar con certeza el canal que ya se está reproduciendo dentro
     * del catálogo recién recargado. Antes, si ni el id compuesto ni la URL encontraban
     * coincidencia, se caía a `currentChannelIndex.coerceIn(...)` — con `currentChannelIndex` a 0
     * por defecto (lanzado desde el slider de Inicio, sin lista de canales adjunta), eso
     * devolvía "el primer canal del catálogo recargado": con canales del mismo nombre en
     * distintas playlists, un canal completamente distinto al que el usuario pulsó, silenciosamente
     * y sin ningún aviso. Mejor no tener lista de zapeo que tener una apuntando al canal
     * equivocado.
     */
    private fun resolveChannelIndex(loaded: List<PlayerChannelItem>): Int? {
        if (pendingChannelId.isNotBlank()) {
            val byId = loaded.indexOfFirst { it.channelId == pendingChannelId }
            if (byId >= 0) {
                // Diagnóstico temporal (canal equivocado al abrir desde el slider): con qué
                // canal del catálogo recargado emparejó exactamente pendingChannelId.
                TramaLog.d(
                    TAG,
                    "resolveChannelIndex: match por id -> \"${loaded[byId].title}\" " +
                        "channelId=${loaded[byId].channelId} url=${loaded[byId].streamUrl}"
                )
                return byId
            }
        }
        val byUrl = loaded.indexOfFirst { it.streamUrl == playbackUrl }
        if (byUrl >= 0) {
            TramaLog.d(
                TAG,
                "resolveChannelIndex: match por url -> \"${loaded[byUrl].title}\" " +
                    "channelId=${loaded[byUrl].channelId} url=${loaded[byUrl].streamUrl}"
            )
            return byUrl
        }
        TramaLog.d(TAG, "resolveChannelIndex: sin coincidencia (id=$pendingChannelId, url=$playbackUrl)")
        return null
    }

    private fun buildMediaRequest(): MediaRequest = MediaRequest(
        url = playbackUrl,
        userAgent = videoUserAgent,
        title = videoTitle,
        isLive = isLiveStream && !catchupState.isTimeshiftActive,
        isCatchup = catchupState.isTimeshiftActive,
        channelOptionsKey = getCurrentChannel()?.optionsKey.orEmpty()
    )

    private fun syncCatchupFromChannel(channel: PlayerChannelItem) {
        if (!catchupState.isTimeshiftActive) {
            if (channel.hasCatchup) {
                catchupState.syncProgramWindow(channel)
                if (!usesProgramScopedCatchupSeekFor(channel)) {
                    extendCatchupWindowFromEpg(channel)
                }
            } else {
                catchupState.resetProgramWindow()
            }
            return
        }
        if (!catchupState.hasProgramWindow) {
            if (channel.hasCatchup) {
                catchupState.syncProgramWindow(channel)
            }
            return
        }
        if (usesProgramScopedCatchupSeekFor(channel)) {
            catchupState.syncProgramWindow(channel)
        } else {
            extendCatchupWindowFromEpg(channel)
        }
    }

    private fun usesProgramScopedCatchupSeekFor(channel: PlayerChannelItem): Boolean =
        catchupState.hasProgramWindow && mergedCatchupPrograms(channel).isNotEmpty()

    private fun applyProgramWindowFromChannel(channel: PlayerChannelItem) {
        if (!usesProgramScopedCatchupSeekFor(channel)) return
        val start = channel.currentProgramStartEpochMs
        val end = channel.currentProgramEndEpochMs
        if (start !in 1..<end) return
        catchupState.programStartMs = start
        catchupState.programEndMs = end
    }

    private fun currentPlaybackWallClockMs(): Long =
        if (catchupState.isTimeshiftActive) {
            catchupState.currentWallClockMs(playbackPositionMs())
        } else {
            System.currentTimeMillis()
        }

    private fun displayChannelAtWallClock(
        channel: PlayerChannelItem,
        wallClockMs: Long
    ): PlayerChannelItem {
        val programs = mergeEpgPrograms(
            channel.epgPrograms,
            catchupSeedChannel?.epgPrograms.orEmpty()
        )
        if (programs.isEmpty()) {
            return if (catchupState.isTimeshiftActive) {
                applyCatchupSeedProgramFallback(channel, wallClockMs)
            } else {
                channel
            }
        }
        val displayed = PlayerChannelProgramSchedule.applyAtWallClock(
            channel.copy(epgPrograms = programs),
            programs,
            wallClockMs
        )
        if (!catchupState.isTimeshiftActive) {
            return displayed
        }
        val matched = PlayerChannelProgramSchedule.programAt(programs, wallClockMs)
        return if (matched != null) {
            displayed
        } else {
            applyCatchupSeedProgramFallback(displayed, wallClockMs)
        }
    }

    private fun extendCatchupWindowFromEpg(channel: PlayerChannelItem) {
        if (channel.epgPrograms.isEmpty()) return
        val now = System.currentTimeMillis()
        val maxEnd = channel.epgPrograms
            .asSequence()
            .filter { it.endTime > catchupState.programStartMs && it.startTime <= now }
            .maxOfOrNull { it.endTime }
            ?.coerceAtMost(now)
            ?: return
        if (maxEnd > catchupState.programEndMs) {
            catchupState.programEndMs = maxEnd
        }
    }

    private fun applyCatchupSeedProgramFallback(
        channel: PlayerChannelItem,
        wallClockMs: Long
    ): PlayerChannelItem {
        val seed = catchupSeedChannel ?: return channel
        val seedPrograms = seed.epgPrograms
        if (seedPrograms.isNotEmpty()) {
            val fromSeed = PlayerChannelProgramSchedule.applyAtWallClock(
                channel.copy(epgPrograms = seedPrograms),
                seedPrograms,
                wallClockMs
            )
            if (PlayerChannelProgramSchedule.programAt(seedPrograms, wallClockMs) != null) {
                return fromSeed.copy(epgPrograms = mergeEpgPrograms(channel.epgPrograms, seedPrograms))
            }
        }
        if (wallClockMs < catchupState.programEndMs &&
            wallClockMs >= catchupState.programStartMs &&
            seed.programTitle.isNotBlank()
        ) {
            return channel.copy(
                programTitle = seed.programTitle,
                programDescription = seed.programDescription.ifBlank { channel.programDescription },
                programTime = seed.programTime.ifBlank { channel.programTime },
                currentProgramStartEpochMs = catchupState.programStartMs,
                currentProgramEndEpochMs = catchupState.programEndMs,
                nextProgramTitle = seed.nextProgramTitle,
                nextProgramTime = seed.nextProgramTime,
                epgPrograms = mergeEpgPrograms(channel.epgPrograms, seedPrograms)
            )
        }
        return channel
    }

    private fun mergeCatchupChannelData(
        seed: PlayerChannelItem,
        loaded: PlayerChannelItem
    ): PlayerChannelItem = loaded.copy(
        epgPrograms = seed.epgPrograms.ifEmpty { loaded.epgPrograms },
        hasCatchup = loaded.hasCatchup,
        playlistId = loaded.playlistId ?: seed.playlistId,
        streamId = loaded.streamId?.takeIf { it.isNotBlank() } ?: seed.streamId,
        catchupArchiveDays = seed.catchupArchiveDays.takeIf { it > 0 } ?: loaded.catchupArchiveDays,
        catchupArchiveStartMs = when {
            seed.catchupArchiveStartMs > 0L -> seed.catchupArchiveStartMs
            loaded.catchupArchiveStartMs > 0L -> loaded.catchupArchiveStartMs
            else -> 0L
        },
        programTitle = seed.programTitle.ifBlank { loaded.programTitle },
        programDescription = seed.programDescription.ifBlank { loaded.programDescription },
        programTime = seed.programTime.ifBlank { loaded.programTime },
        nextProgramTitle = seed.nextProgramTitle.ifBlank { loaded.nextProgramTitle },
        nextProgramTime = seed.nextProgramTime.ifBlank { loaded.nextProgramTime },
        currentProgramStartEpochMs = seed.currentProgramStartEpochMs
            .takeIf { it > 0L }
            ?: loaded.currentProgramStartEpochMs,
        currentProgramEndEpochMs = seed.currentProgramEndEpochMs
            .takeIf { it > 0L }
            ?: loaded.currentProgramEndEpochMs
    ).let { merged ->
        if (catchupState.isTimeshiftActive && merged.epgPrograms.isNotEmpty()) {
            displayChannelAtWallClock(merged, catchupState.streamStartMs)
        } else if (!catchupState.isTimeshiftActive && merged.epgPrograms.isNotEmpty()) {
            displayChannelAtWallClock(merged, System.currentTimeMillis())
        } else {
            merged
        }
    }

    private fun refreshCatchupOverlay() {
        if (!::overlay.isInitialized) return
        val channel = getCurrentChannel()
        val programs = channel?.epgPrograms.orEmpty()
        val durationMs = if (channel != null && usesProgramScopedCatchupSeekFor(channel)) {
            catchupState.programDurationMs()
        } else {
            catchupState.seekDurationMs(programs)
        }
        overlay.setCatchupMode(
            active = catchupState.isTimeshiftActive,
            durationMs = durationMs
        )
        overlay.refreshCatchupUi()
        // DIAGNÓSTICO TEMPORAL (barra de progreso de catch-up ausente con Media3). Compara con LibVLC.
        TramaLog.d(
            "OSD_CATCHUP",
            "refreshCatchupOverlay: engine=${TramaApplication.from(this).container.configRepository.configState.value.playerEngineType.name} " +
                "isTelevision=$isTelevision timeshiftActive=${catchupState.isTimeshiftActive} " +
                "canSeekCatchup=${catchupState.canSeekCatchup} hasProgramWindow=${catchupState.hasProgramWindow} " +
                "hasCatchupSeekWindow=${hasCatchupSeekWindow()} usesProgramScopedSeek=${usesProgramScopedCatchupSeek()} " +
                "programs=${(channel?.epgPrograms?.size ?: 0)} durationMs=$durationMs " +
                "programStartMs=${catchupState.programStartMs} programEndMs=${catchupState.programEndMs} " +
                "streamStartMs=${catchupState.streamStartMs} archiveDays=${catchupState.archiveDurationDays} " +
                "getPositionMs=${getPositionMs()} getDurationMs=${getDurationMs()} enginePos=${playerManager.getPositionMs()} engineDur=${playerManager.getDurationMs()}"
        )
    }

    private fun buildCatchupProgramSeekState(
        atWallClockMs: Long = currentPlaybackWallClockMs()
    ): PlayerOverlay.CatchupProgramSeekState? {
        val channel = getCurrentChannel() ?: return null
        val programs = mergedCatchupPrograms(channel)
        if (!catchupState.hasProgramWindow || programs.isEmpty()) return null

        val durationMs = catchupState.programDurationMs()
        if (durationMs <= 0L) return null

        val positionMs = (atWallClockMs - catchupState.programStartMs).coerceIn(0L, durationMs)
        return PlayerOverlay.CatchupProgramSeekState(
            positionMs = positionMs,
            durationMs = durationMs,
            hasPrevious = catchupProgramAtBoundary(-1, atWallClockMs) != null,
            hasNext = catchupProgramAtBoundary(1, atWallClockMs) != null
        )
    }

    private fun mergedCatchupPrograms(channel: PlayerChannelItem): List<TvProgram> =
        mergeEpgPrograms(channel.epgPrograms, catchupSeedChannel?.epgPrograms.orEmpty())

    private fun catchupProgramAtBoundary(
        direction: Int,
        wallClockMs: Long = currentPlaybackWallClockMs()
    ): TvProgram? {
        val channel = getCurrentChannel() ?: return null
        val programs = mergedCatchupPrograms(channel)
        if (programs.isEmpty()) return null

        val now = System.currentTimeMillis()
        val archiveStart = catchupState.archiveStartBound(now)
        return when (direction) {
            -1 -> PlayerChannelProgramSchedule.previousCatchupProgramBefore(
                programs = programs,
                timeMs = wallClockMs,
                archiveStartMs = archiveStart,
                nowMs = now
            )
            1 -> PlayerChannelProgramSchedule.nextCatchupProgramAfter(
                programs = programs,
                timeMs = wallClockMs,
                archiveStartMs = archiveStart,
                nowMs = now
            )
            else -> null
        }
    }

    private fun seekToCatchupProgram(program: TvProgram, direction: Int) {
        val now = System.currentTimeMillis()
        // Cambiar de programa con las flechas es "salir" del que se estaba viendo: se recuerda su
        // posición (la de un programa recién abierto, aún al principio, no toca la entrada que
        // tuviera). Y el programa de destino se abre donde se dejó la última vez, si hay historial.
        saveCatchupResumePosition()
        if (PlayerChannelProgramSchedule.isCurrentlyAiring(program, now)) {
            overlay.animateCatchupProgramChange(direction) {
                // Llegar al programa en antena con la flecha NO es "Volver al directo": el historial
                // del programa que se deja se conserva (solo lo anula el botón / la barra al borde).
                returnToLive(forgetResume = false)
            }
            return
        }

        val target = getCurrentChannel()?.let { channel ->
            catchupResumeStore.load(catchupResumeKey(channel), program.startTime)
                ?.takeIf { it < program.endTime - com.trama.trama.data.local.CatchupResumeStore.END_TOLERANCE_MS }
        } ?: program.startTime

        catchupState.programStartMs = program.startTime
        catchupState.programEndMs = program.endTime

        overlay.animateCatchupProgramChange(direction) {
            buildCatchupProgramSeekState(atWallClockMs = target)?.let { state ->
                overlay.updateCatchupProgramSeekState(state)
            }
            updateEpgAtWallClock(target)
        }

        seekCatchupToWallClock(target, updateUi = false)
    }

    private fun updateEpgAtWallClock(wallClockMs: Long) {
        val channel = getCurrentChannel() ?: return
        val updated = displayChannelAtWallClock(channel, wallClockMs)
        applyProgramWindowFromChannel(updated)
        programTitle = updated.programTitle
        persistChannelUpdate(updated)
        overlay.updateChannelInfo(updated, updated.programTitle)
        buildCatchupProgramSeekState(atWallClockMs = wallClockMs)?.let { state ->
            overlay.updateCatchupProgramNavButtons(state)
        }
    }

    private fun persistChannelUpdate(updated: PlayerChannelItem) {
        if (channels.isNotEmpty() && currentChannelIndex in channels.indices) {
            channels = channels.toMutableList().apply { this[currentChannelIndex] = updated }
            overlay.updateChannelAt(currentChannelIndex, updated)
        }
        if (enrichedFallbackChannel?.streamUrl == updated.streamUrl ||
            enrichedFallbackChannel?.channelId == updated.channelId
        ) {
            enrichedFallbackChannel = updated
        }
    }

    private fun startPlayback() {
        getCurrentChannel()?.let { channel -> ChannelLoadTiming.onChannelRequested(channel.title) }
        startPlaybackRequest()
    }

    private fun startPlaybackRequest() {
        // BLINDAJE del control parental: este es el ÚNICO punto por el que una petición llega al
        // motor, así que la autorización se comprueba aquí y no en la interfaz. Un canal protegido
        // sin PIN válido en esta sesión no se reproduce, llegue por donde llegue (zap normal, zap
        // rápido, teclas acumuladas antes del primer layout, reintento tras error, vuelta de
        // segundo plano): se muestra la ventana de protección y se pide el PIN.
        val current = getCurrentChannel()
        if (isLiveStream && current != null) {
            // Intento de reproducir este canal: la autorización caduca (o no) según "Volver a
            // pedir el PIN cuando", y después se decide si puede sonar.
            ParentalControlSession.onChannelRequested(appConfig, current)
            if (!canPlayChannel(current)) {
                showParentalLock(current) { startPlaybackRequest() }
                return
            }
            // "Último canal" = el que de verdad llega a sonar (protegido solo si ya autorizado);
            // el arranque automático lo descarta si está protegido (LastChannelLauncher).
            persistLastLiveChannel(current)
        }
        ChannelLoadTiming.onStartPlaybackRequest()
        showMedia3Blackout()
        val request = buildMediaRequest()
        logPlaybackUrl(request)
        playerManager.play(request)
    }

    /**
     * V-6.x FASE 2C — SOLO visual. Tapa con negro el último frame del canal anterior ANTES de que
     * el motor Media3 haga `stop()` + `prepare()` del nuevo canal (la `SurfaceView` conserva su
     * buffer hasta que llega un frame nuevo). Se oculta en [hideMedia3Blackout] al primer frame
     * válido ([PlayerEvent.FirstFrameRendered]) o por el fallback de canal sin vídeo. No toca la
     * `SurfaceView`, el aspect ratio, el fullscreen ni LibVLC.
     */
    private fun showMedia3Blackout() {
        if (!::playerManager.isInitialized || playerManager.usesVlcVideoLayout) return
        media3Blackout?.visibility = View.VISIBLE
    }

    private fun hideMedia3Blackout() {
        media3Blackout?.let { if (it.visibility != View.GONE) it.visibility = View.GONE }
    }

    /**
     * INSTRUMENTACIÓN TEMPORAL (tag `PLAYBACK_URL`). Solo log; no cambia nada de la reproducción.
     * Muestra la URL FINAL que se entrega al motor (LIVE o CATCH-UP) más el contexto EPG
     * (streamId, inicio/fin/duración solicitados). `adb logcat | grep PLAYBACK_URL`.
     */
    private fun logPlaybackUrl(request: MediaRequest) {
        val channel = getCurrentChannel()
        val type = if (request.isCatchup) "CATCHUP" else "LIVE"
        val sb = StringBuilder("[PLAYBACK_URL] type=$type")
        sb.append(" engine=${TramaApplication.from(this).container.configRepository.configState.value.playerEngineType.name}")
        sb.append(" isTelevision=$isTelevision")
        sb.append(" streamId=${channel?.streamId ?: "-"}")
        if (request.isCatchup) {
            val startMs = catchupState.streamStartMs.takeIf { it > 0L } ?: catchupState.programStartMs
            val endMs = catchupState.programEndMs
            sb.append(" start=${isoOrDash(startMs)}")
            sb.append(" end=${isoOrDash(endMs)}")
            sb.append(" startMs=$startMs endMs=$endMs")
            if (startMs in 1..<endMs) {
                sb.append(" durationMin=${(endMs - startMs) / 60_000L}")
            }
            sb.append(" archiveStartMs=${catchupState.archiveStartMs} archiveDays=${catchupState.archiveDurationDays}")
        }
        sb.append(" url=${request.url}")
        TramaLog.d("PLAYBACK_URL", sb.toString())
    }

    private fun isoOrDash(epochMs: Long): String =
        if (epochMs <= 0L) "-" else java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", java.util.Locale.US)
            .format(java.util.Date(epochMs))

    private fun playbackPositionMs(): Long = playerManager.getPositionMs()

    // ---- Posición recordada de catch-up (CatchupResumeStore) ----------------------------------

    private val catchupResumeStore
        get() = TramaApplication.from(this).container.catchupResumeStore

    private fun catchupResumeKey(channel: PlayerChannelItem): String =
        com.trama.trama.data.local.CatchupResumeStore.channelKey(channel.channelId, channel.playlistId, channel.streamId)

    /** Programa (inicio/fin) al que pertenece el instante actual del timeshift; la ventana del estado si la EPG no lo cubre. */
    private fun catchupProgramBoundsAt(channel: PlayerChannelItem, wallClockMs: Long): Pair<Long, Long> {
        val program = PlayerChannelProgramSchedule.programAt(mergedCatchupPrograms(channel), wallClockMs)
        return if (program != null) program.startTime to program.endTime
        else catchupState.programStartMs to catchupState.programEndMs
    }

    /**
     * Recuerda dónde se estaba en el programa de catch-up en curso. Solo con timeshift activo: si
     * el usuario volvió al directo antes de salir, no hay nada que recordar (y [returnToLive] ya
     * borró la entrada). Una posición al final del programa se borra (visto entero).
     */
    private fun saveCatchupResumePosition(channel: PlayerChannelItem? = getCurrentChannel()) {
        if (!isLiveStream || !catchupState.isTimeshiftActive || playbackErrorShown) return
        if (!::playerManager.isInitialized || channel == null) return
        val wallClock = catchupState.currentWallClockMs(playbackPositionMs())
        val (start, end) = catchupProgramBoundsAt(channel, wallClock)
        catchupResumeStore.save(catchupResumeKey(channel), start, end, wallClock)
    }

    /**
     * "Lo último que se estaba viendo" al salir (LastPlaybackStore), para "Abrir el último canal":
     *  - en catch-up: ese programa, en este punto;
     *  - en catch-up pero visto hasta el final: vuelve a ser el directo de este canal;
     *  - en directo: se borra (manda el último canal en directo de siempre).
     * Con un error en pantalla no se toca nada: no se sabe qué se estaba viendo de verdad.
     */
    private fun recordLastPlaybackOnExit() {
        // Otro reproductor (un VOD) ha ocupado su sitio: "lo último" ya es cosa suya.
        if (supersededByOtherPlayer) return
        if (!isLiveStream || playbackErrorShown || !::playerManager.isInitialized) return
        val channel = getCurrentChannel() ?: return
        val container = TramaApplication.from(this).container
        val store = container.lastPlaybackStore
        if (!catchupState.isTimeshiftActive) {
            store.clear()
            return
        }
        val wallClock = catchupState.currentWallClockMs(playbackPositionMs())
        val (start, end) = catchupProgramBoundsAt(channel, wallClock)
        if (end > start && wallClock >= end - com.trama.trama.data.local.CatchupResumeStore.END_TOLERANCE_MS) {
            store.clear()
            container.lastPlayedChannelStore.save(channel)
            return
        }
        val program = PlayerChannelProgramSchedule.programAt(mergedCatchupPrograms(channel), wallClock)
        store.saveCatchup(
            com.trama.trama.data.local.LastPlaybackStore.Resume.Catchup(
                channel = channel.copy(hasCatchup = true),
                programStartMs = start,
                programEndMs = end,
                programTitle = program?.name ?: programTitle.orEmpty(),
                wallClockMs = wallClock
            )
        )
    }

    private fun clearCatchupResumeForCurrentProgram() {
        if (!::playerManager.isInitialized) return
        val channel = getCurrentChannel() ?: return
        val wallClock = catchupState.currentWallClockMs(playbackPositionMs())
        val (start, _) = catchupProgramBoundsAt(channel, wallClock)
        catchupResumeStore.clear(catchupResumeKey(channel), start)
    }

    /**
     * Apertura EN DIRECTO de un canal cuyo programa actual tiene una posición recordada (se salió
     * a mitad con timeshift y sin volver al directo): instante en el que reanudar, o 0 si no aplica
     * (sin catch-up, otro programa ya en antena, posición pegada al directo o al fin del programa).
     */
    private fun pendingLiveResumeWallClockMs(channel: PlayerChannelItem): Long {
        if (!isLiveStream || catchupState.isTimeshiftActive || !channel.hasCatchup) return 0L
        val start = channel.currentProgramStartEpochMs
        val end = channel.currentProgramEndEpochMs
        if (start <= 0L || end <= start) return 0L
        val now = System.currentTimeMillis()
        if (now < start || now >= end) return 0L
        val saved = catchupResumeStore.load(catchupResumeKey(channel), start) ?: return 0L
        val limit = minOf(now - LIVE_EDGE_TOLERANCE_MS, end - com.trama.trama.data.local.CatchupResumeStore.END_TOLERANCE_MS)
        return saved.takeIf { it < limit } ?: 0L
    }

    /**
     * Primer arranque del reproductor reanudando un timeshift recordado en vez del directo: misma
     * mecánica que un seek de catch-up ([seekCatchupToWallClock]) pero sin pasar antes por el
     * directo, para no abrir dos conexiones al proveedor. Si no se puede resolver la URL de
     * catch-up, arranca en directo como siempre.
     */
    private fun startPlaybackResumingCatchup(wallClockMs: Long) {
        val channel = getCurrentChannel()
        lifecycleScope.launch {
            val playlistRepository = TramaApplication.from(this@PlayerActivity).container.playlistRepository
            val credentials = channel?.let { resolveCatchupCredentials(it, playlistRepository) }
            val url = credentials?.let {
                catchupState.buildUrlAtWallClock(playlist = it.playlist, streamId = it.streamId, wallClockMs = wallClockMs)
            }
            if (playbackErrorShown || isFinishing) return@launch
            if (url == null) {
                startPlayback()
                return@launch
            }
            // Sigue siendo "el último canal en directo"; se va a retomar una diferida, así que
            // "lo último" (LastPlaybackStore) no se toca.
            channel?.let { persistLastLiveChannel(it, clearLastPlayback = false) }
            ChannelLoadTiming.onChannelRequested(channel?.title.orEmpty())
            catchupState.applyTimeshiftAt(wallClockMs)
            playbackUrl = url
            updateEpgAtWallClock(wallClockMs)
            refreshCatchupOverlay()
            startPlaybackRequest()
        }
    }

    private fun persistLastLiveChannel(channel: PlayerChannelItem, clearLastPlayback: Boolean = true) {
        if (!isLiveStream || catchupState.isTimeshiftActive) return
        val container = TramaApplication.from(this).container
        container.lastPlayedChannelStore.save(channel)
        // Grupo de la guía desde el que se está viendo (la guía y los sliders se sincronizan con él).
        container.lastPlayedChannelStore.saveGuideCategory(
            GuideCategoryPolicy.toPersist(initialGuideCategoryId, initialGuideCategoryResolved, currentZapCategoryId)
        )
        // Un canal en directo empieza a sonar: desde YA es lo último que se ve. Antes el VOD o la
        // diferida anteriores seguían apuntados hasta que este reproductor se cerraba bien, y una
        // apertura automática podía resolver ese contenido viejo con el canal ya en pantalla.
        // Con una diferida pendiente de retomar en este arranque (resumeCatchupWallClockMs) no se borra.
        if (clearLastPlayback && resumeCatchupWallClockMs <= 0L) container.lastPlaybackStore.clear()
    }

    /** Ver [recordLastPlaybackOnExit]. */
    private var supersededByOtherPlayer = false

    /**
     * Se ha abierto otro reproductor (AppLifecycle: nunca hay dos a la vez) y este se cierra para
     * dejarle paso: "lo último" ya no es este.
     */
    fun onSupersededByPlayer() {
        supersededByOtherPlayer = true
    }

    private fun switchToChannel(channel: PlayerChannelItem, index: Int) {
        // Generación e índice se fijan aquí, de forma síncrona, ANTES del check parental (que es
        // async: hace una consulta a Room). Con zaps muy rápidos, la resolución de esa consulta
        // no llega garantizada en el mismo orden en que se pidió -- sin esto, dos pulsaciones
        // seguidas podían resolver "al revés", y la respuesta tardía de la más antigua sobrescribía
        // currentChannelIndex hacia atrás después de que la más reciente ya lo hubiera avanzado
        // (el canal "volvía" a uno anterior). Fijar la generación por petición (no al resolverse)
        // y comprobarla en requestChannelSwitchCoalesced() descarta esas respuestas fuera de orden
        // sin tocar nada. currentChannelIndex avanza ya aquí para que el siguiente zap (si llega
        // antes de que este se resuelva) calcule su "siguiente canal" sobre el de verdad, no sobre
        // uno desfasado.
        zapRequestGeneration++
        val myGeneration = zapRequestGeneration
        val previousIndex = currentChannelIndex
        // Si se estaba pidiendo el PIN de un canal anterior, ese zap queda superado: se cierra su
        // diálogo (su onDenied verá una generación vieja y no hará nada).
        ParentalControlGate.cancelPendingChannelAccess()
        // Zapear a otro canal es "salir" del programa de catch-up que se estaba viendo: se recuerda
        // su posición antes de mover el índice. El canal que SUENA es el de liveStreamUrl (solo
        // cambia al confirmarse el zap en updateChannelPreview), no necesariamente el del índice:
        // en una ráfaga rápida las llamadas siguientes vuelven a guardar la misma entrada (misma
        // clave) hasta que el zap se confirma y resetForLive() desactiva el timeshift.
        if (catchupState.isTimeshiftActive) {
            val playing = channels.firstOrNull { liveStreamUrl.isNotBlank() && it.streamUrl == liveStreamUrl }
                ?: channels.getOrNull(previousIndex)
            saveCatchupResumePosition(playing)
        }
        currentChannelIndex = index
        pendingChannelId = channel.channelId

        // El control parental ya NO se comprueba aquí, por pulsación, sino en commitChannelPlayback()
        // sobre el canal en el que el usuario se queda: zapear deprisa por varios canales
        // protegidos abría un diálogo de PIN por cada uno (apilados), y con las respuestas
        // asíncronas cruzadas de todos ellos el orden de concesión/denegación no era fiable.
        requestChannelSwitchCoalesced(
            channel,
            index,
            myGeneration,
            commitDelayMs = if (isTelevision) ZAP_TV_COMMIT_DELAY_MS else ZAP_DEBOUNCE_MS
        )
    }

    /**
     * Zapping rápido (varias pulsaciones/toques seguidos de canal arriba/abajo, mantener
     * pulsado, o recorrer la lista a toda velocidad) no debe lanzar una petición de
     * reproducción real por cada canal de paso: eso deja procesos de reproducción a medias en
     * segundo plano y puede llegar a impedir que canales que funcionan bien se reproduzcan
     * después (ver VlcEngine.setMedia). Cada llamada actualiza al instante el nombre/logo del
     * canal ([updateChannelPreview], sin tocar el reproductor), y solo se lanza la reproducción
     * real ([commitChannelPlayback]) cuando el usuario se detiene [commitDelayMs] sin volver a
     * zapear — así se "salta" por los canales intermedios sin llegar a cargarlos. Un zap aislado
     * (el caso normal) sigue siendo inmediato.
     *
     * [commitDelayMs] difiere entre TV y móvil porque el ritmo de pulsación difiere: con D-pad
     * cada pulsación es un solo paso (habitualmente 300-600ms entre pulsaciones), mientras que en
     * móvil el usuario suele tocar los botones prev/next del OSD, algo más rápido.
     *
     * [generation] se recibe ya calculada desde [switchToChannel] (asignada al pedir el zap, no
     * al resolverse el check parental async) para poder descartar aquí una respuesta que llegó
     * fuera de orden: si para cuando esto se ejecuta ya hay una generación más reciente en curso,
     * esta petición quedó superada y no debe tocar nada (ver comentario en [switchToChannel]).
     */
    private fun requestChannelSwitchCoalesced(
        channel: PlayerChannelItem,
        index: Int,
        generation: Int,
        commitDelayMs: Long
    ) {
        if (generation != zapRequestGeneration) return

        val now = SystemClock.elapsedRealtime()
        val sinceLastZap = now - lastZapRequestAtMs
        lastZapRequestAtMs = now

        pendingZapRunnable?.let { zapDebounceHandler.removeCallbacks(it) }
        pendingZapRunnable = null

        updateChannelPreview(channel, index)

        if (sinceLastZap >= commitDelayMs) {
            commitChannelPlayback(channel, index)
            return
        }

        TramaLog.d(
            TAG,
            "Zap muy rápido (${sinceLastZap}ms desde el anterior) - esperando a que el usuario se detenga en \"${channel.title}\""
        )
        val runnable = Runnable {
            if (generation != zapRequestGeneration) return@Runnable
            pendingZapRunnable = null
            commitChannelPlayback(channel, index)
        }
        pendingZapRunnable = runnable
        zapDebounceHandler.postDelayed(runnable, commitDelayMs)
    }

    /** Solo estado/UI — nada que toque el motor de reproducción. Puede llamarse por cada canal
     * de paso durante un zap rápido sin coste real (ver [requestChannelSwitchCoalesced]). */
    private fun updateChannelPreview(channel: PlayerChannelItem, index: Int) {
        ChannelLoadTiming.onChannelRequested(channel.title)
        clearPlaybackError()
        currentChannelIndex = index
        // Si loadAllZapChannels() todavía no ha terminado de cargar el catálogo completo en
        // segundo plano cuando el usuario hace zapping, resolveChannelIndex() (llamado al
        // terminar esa carga) usa pendingChannelId para volver a localizar "el canal actual" en
        // la lista nueva. Sin actualizarlo aquí, seguía apuntando al canal con el que se abrió el
        // reproductor — así que un zap rápido tras abrir la app podía deshacerse solo, saltando de
        // vuelta a ese canal inicial en cuanto la carga en segundo plano terminaba.
        pendingChannelId = channel.channelId
        enrichedFallbackChannel = null
        videoTitle = channel.title
        programTitle = channel.programTitle
        videoUserAgent = channel.userAgent
        catchupState.resetForLive(channel)
        if (!channel.hasCatchup) {
            catchupState.resetProgramWindow()
            catchupState.archiveStartMs = 0L
            catchupState.archiveDurationDays = 0
            archiveBoundsJob?.cancel()
        } else {
            syncArchiveBounds(channel)
        }
        playbackUrl = channel.streamUrl
        liveStreamUrl = channel.streamUrl

        overlay.notifyChannelIndexChanged(index)
        overlay.updateChannelInfo(channel, programTitle)
        refreshCatchupOverlay()
        // TV: "versión 1" completa (descripción sin barra) en vez del aviso pequeño de móvil —
        // ver showChannelInfoHintTv().
        if (isTelevision) {
            overlay.showChannelInfoHintTv()
        } else {
            overlay.showZapHint(channel.title)
        }
    }

    /** La parte "cara": reproducción real + trabajo por canal (EPG, indicador de grabación,
     * persistencia). Se llama una sola vez por ráfaga de zap, sobre el canal en el que el
     * usuario se queda — ver [requestChannelSwitchCoalesced]. */
    private fun commitChannelPlayback(channel: PlayerChannelItem, index: Int) {
        observeRecordingIndicator(channel.channelId)
        enrichChannelEpg(index)
        // Presentación: no loader inmediato. Play sigue siendo inmediato.
        beginChannelZapLoadingPolicy()
        // El control parental NO se decide aquí: lo decide startPlaybackRequest(), el único punto
        // por el que pasa toda reproducción (ver showParentalLock), que también recuerda el
        // "último canal" solo cuando llega a sonar.
        startPlaybackRequest()
    }

    /**
     * Blindaje del control parental: el zap ha caído en un canal protegido sin autorización.
     * NO se reproduce: se para el motor, se muestra la ventana de protección (misma ventana que
     * "no se pudo reproducir", con el mensaje del PIN) y se pide el PIN. Si es correcto, el canal
     * queda autorizado para el resto de la sesión y se ejecuta [onUnlocked] (solo si no ha habido
     * otro zap entre medias; un zap nuevo cierra el diálogo, ver switchToChannel). Si se cancela o
     * el PIN es incorrecto, la ventana se queda y no suena nada hasta que el usuario zapea a otro
     * canal (updateChannelPreview la retira) o cierra el reproductor.
     */
    private fun showParentalLock(channel: PlayerChannelItem, onUnlocked: () -> Unit) {
        if (isFinishing) return
        TramaLog.w(TAG, "Control parental: \"${channel.title}\" protegido y sin autorización -> ventana de PIN, no se reproduce")
        hideReconnecting()
        updateLoading(false, forceImmediate = true)
        if (::playerManager.isInitialized) {
            playerManager.stop()
        }
        showMedia3Blackout()
        playbackErrorOverlay.show(
            title = getString(R.string.parental_lock_title),
            message = getString(R.string.parental_lock_message),
            iconRes = R.drawable.ic_popcorn_block
        )
        playbackErrorShown = true
        val generation = zapRequestGeneration
        // PIN correcto -> el gate deja la autorización en ParentalControlSession.
        ParentalControlGate.requestChannelAccess(
            activity = this,
            channel = channel,
            onGranted = {
                if (generation == zapRequestGeneration) {
                    clearPlaybackError()
                    onUnlocked()
                }
            }
        )
    }

    /**
     * `AppLifecycle` acaba de detectar la suspensión del televisor (`SCREEN_OFF`). Si el canal en
     * pantalla está protegido, este reproductor se CIERRA ya (dure lo que dure la suspensión: no
     * depende de ningún margen) y devuelve ese canal. Qué pasa después lo decide `AppLifecycle`:
     * con "Abrir el último canal al abrir la app" activada la raíz abre el siguiente sin PIN con la función
     * de siempre (`LastChannelLauncher`); desactivada, queda Inicio y no se abre nada. Es lo que hacía el arranque automático
     * al despertar, que cerraba el reproductor con `CLEAR_TOP` antes de llamar a esa función.
     * Mismo criterio que ella: [ParentalControlEvaluator.isChannelBlocked], sin mirar la sesión
     * del PIN. `null` = canal sin protección (o nada en directo): no se toca nada.
     */
    fun onDeviceSuspended(): PlayerChannelItem? {
        if (isFinishing || isDestroyed || !isLiveStream) return null
        val current = getCurrentChannel() ?: return null
        if (!ParentalControlEvaluator.isChannelBlocked(appConfig, current)) return null
        TramaLog.w(TAG, "Control parental: suspensión con \"${current.title}\" (protegido) en pantalla -> se cierra y se abrirá el siguiente canal sin protección")
        finish()
        return current
    }

    /**
     * Vuelta de segundo plano (HOME) con la autorización del PIN caducada por el tiempo fuera
     * (`AppLifecycle`, `HOME_PIN_TIMEOUT_MS`) y un canal protegido en pantalla. HOME NUNCA cambia
     * de canal: se vuelve a pedir el PIN, con la ventana de siempre. En directo la muestra el
     * propio arranque de [onStart] ([startPlaybackRequest]); con timeshift (que solo quedó en
     * pausa) hay que mostrarla aquí, o [onResume] lo reanudaría sin PIN.
     */
    private fun lockChannelIfPinExpiredInBackground() {
        if (!isLiveStream || playbackErrorShown || !::playerManager.isInitialized) return
        val current = getCurrentChannel() ?: return
        if (canPlayChannel(current)) return
        TramaLog.w(TAG, "Control parental: PIN caducado en segundo plano con \"${current.title}\" -> se vuelve a pedir el PIN (sin cambiar de canal)")
        if (!backgroundStopped) showParentalLock(current) { startPlaybackRequest() }
    }

    private fun returnToLive(liveUrl: String? = null, forgetResume: Boolean = true) {
        if (!catchupState.isTimeshiftActive) return
        // Volver al directo (botón o barra de progreso hasta el borde) anula la posición
        // recordada del programa que se estaba viendo: la próxima apertura arranca en directo.
        // Con las flechas de programa ([seekToCatchupProgram]) no: ahí el historial se conserva.
        if (forgetResume) clearCatchupResumeForCurrentProgram()
        clearPlaybackError()
        val targetUrl = liveUrl?.trim()?.takeIf { it.isNotBlank() }
            ?: liveStreamUrl.takeIf { it.isNotBlank() }
            ?: channels.getOrNull(currentChannelIndex)?.streamUrl
            ?: return
        catchupState.isTimeshiftActive = false
        liveStreamUrl = targetUrl
        playbackUrl = targetUrl
        refreshCatchupOverlay()

        val channel = getCurrentChannel() ?: return
        val now = System.currentTimeMillis()
        val updated = displayChannelAtWallClock(channel, now)
        catchupState.resetForLive(updated)
        syncCatchupFromChannel(updated)
        syncArchiveBounds(updated)
        programTitle = updated.programTitle
        persistChannelUpdate(updated)
        overlay.updateChannelInfo(updated, updated.programTitle)
        scheduleLiveProgramRefresh(updated)
        enrichChannelEpg(currentChannelIndex)
        persistLastLiveChannel(updated)

        beginChannelZapLoadingPolicy()
        startPlaybackRequest()
    }

    private fun seekCatchupToWallClock(targetWallClockMs: Long, updateUi: Boolean = true) {
        val channel = getCurrentChannel() ?: return
        if (!hasCatchupSeekWindow()) return
        clearPlaybackError()

        val programs = channel.epgPrograms
        val endMs = catchupState.playbackEndMs()
        val earliestMs = catchupState.earliestSeekMs(programs)
        val target = targetWallClockMs.coerceIn(earliestMs, endMs)

        if (!catchupState.isTimeshiftActive && target >= endMs - LIVE_EDGE_TOLERANCE_MS) {
            return
        }

        if (catchupState.isTimeshiftActive && target >= endMs - LIVE_EDGE_TOLERANCE_MS) {
            returnToLive()
            return
        }

        // Seek (barra o ◄/►) que cae en OTRO programa: se recuerda la posición del que se deja,
        // igual que con las flechas de programa (idempotente si ya lo hizo seekToCatchupProgram).
        if (catchupState.isTimeshiftActive) {
            val currentWall = catchupState.currentWallClockMs(playbackPositionMs())
            if (catchupProgramBoundsAt(channel, currentWall).first != catchupProgramBoundsAt(channel, target).first) {
                saveCatchupResumePosition()
            }
        }

        if (updateUi) {
            updateEpgAtWallClock(target)
        }

        catchupSeekJob?.cancel()
        catchupSeekJob = lifecycleScope.launch {
            val playlistRepository = TramaApplication.from(this@PlayerActivity)
                .container
                .playlistRepository
            val credentials = resolveCatchupCredentials(channel, playlistRepository) ?: return@launch
            val url = catchupState.buildUrlAtWallClock(
                playlist = credentials.playlist,
                streamId = credentials.streamId,
                wallClockMs = target
            ) ?: return@launch

            catchupState.applyTimeshiftAt(target)
            playbackUrl = url
            updateEpgAtWallClock(target)
            refreshCatchupOverlay()
            // Con la ventana ya aplicada, los botones anterior/siguiente se recalculan sobre el
            // instante destino (la posición del motor aún es la del stream viejo).
            buildCatchupProgramSeekState(atWallClockMs = target)?.let { overlay.updateCatchupProgramNavButtons(it) }
            beginChannelZapLoadingPolicy()
            startPlaybackRequest()
        }
    }

    override fun onChannelSelected(channel: PlayerChannelItem, index: Int) {
        // `index` es la posición dentro de LO QUE SE ESTÉ MOSTRANDO en la guía ahora mismo (ver
        // PlayerOverlay.channelAdapter) -- si hay una categoría en previsualización, es la
        // posición en [previewedCategoryChannels], no en [channels] todavía. Elegir un canal de
        // ella es justo el momento en que esa categoría deja de ser una previsualización y pasa a
        // ser el scope REAL: se copia a [channels] aquí, nunca antes (ver previewGuideCategory).
        val preview = previewedCategoryChannels
        if (preview != null) {
            val newIndex = index.coerceIn(0, (preview.size - 1).coerceAtLeast(0))
            channelsScopeGeneration++
            channels = preview
            currentZapCategoryId = previewedCategoryId ?: currentZapCategoryId
            TramaApplication.from(this).container.lastPlayedChannelStore.saveGuideCategory(currentZapCategoryId)
            catalogFullyLoaded = true
            previewedCategoryChannels = null
            previewedCategoryId = null
            overlay.setChannels(preview, newIndex)
            switchToChannel(channel, newIndex)
            return
        }
        switchToChannel(channel, index)
    }

    override fun onZapChannel(delta: Int) {
        if (channels.size <= 1) return
        val rawNextIndex = currentChannelIndex + delta
        if (!catalogFullyLoaded && (rawNextIndex < 0 || rawNextIndex >= channels.size)) {
            // `channels` es todavía solo la semilla visible, no el catálogo completo (ver
            // catalogFullyLoaded / loadAllZapChannels). Envolver aquí sería un wrap-around falso
            // -- p.ej. "volver" al canal 1 al llegar al final de una semilla de 15 canales aunque
            // en realidad haya más por cargar. Se ignora el zap en ese borde hasta que llegue más
            // catálogo; se recuerda la dirección para retomarlo solo en cuanto haya más canales,
            // sin que el usuario tenga que volver a pulsar.
            pendingBoundaryZapDelta = delta
            if (rawNextIndex >= channels.size) {
                extendSeedForward()
            }
            return
        }
        pendingBoundaryZapDelta = null
        val nextIndex = rawNextIndex.mod(channels.size)
        switchToChannel(channels[nextIndex], nextIndex)
    }

    /**
     * Extiende `channels` con un lote más (igual de barato que la paginación que ya usa la fila
     * "En directo" del Home al hacer scroll -- misma función, [HomeLiveRepository.loadPageStable],
     * mismo orden que [loadAllZapChannels] porque ambas recorren
     * [com.trama.trama.data.repository.TvGuideRepository.loadAllChannelEntries] -- ver
     * [com.trama.trama.data.repository.AllChannelEntriesCache]) en vez de esperar a que
     * loadAllZapChannels() transforme el catálogo COMPLETO antes de poder avanzar un solo canal
     * más. El lote es [ZAP_SEED_EXTEND_PAGE_SIZE] (bastante mayor que la página de 15 del propio
     * slider): se llama tanto proactivamente al abrir el reproductor (onCreate) como al chocar con
     * el borde de la semilla (onZapChannel) -- así, en frío (sin nada aún en
     * PlayerZapCatalogDiskCache), el usuario tiene de entrada muchos más canales que solo los 15
     * de la semilla, sin esperar a loadAllZapChannels(), que sigue corriendo en paralelo para
     * completar el catálogo de verdad (necesario, entre otras cosas, para el wrap-around hacia
     * atrás desde el primer canal).
     *
     * Pagina sobre el catálogo real con [seedExtendFetchedCount] como offset -- NUNCA
     * `channels.size` (ver KDoc del campo): la semilla es el canal en curso, que puede estar en
     * cualquier posición real, así que la página puede solaparse con ella.
     *
     * Mientras no se haya encontrado esa posición real ([seedRepositioned] a `false`), cada página
     * que llega se comprueba primero por si contiene a la semilla: si es así, se reconstruye
     * [channels] en el orden real del catálogo -- lo ya acumulado antes de esta página (sin la
     * semilla, que iba provisionalmente en el índice 0) seguido de esta página con la semilla
     * fusionada en su hueco real (conservando cualquier EPG/catch-up que ya tuviera resuelto) -- y
     * [currentChannelIndex] pasa a apuntar ahí. A partir de ese momento (o si la semilla no está en
     * esta página y hay que seguir buscando en la siguiente) el resto de canales de la página que
     * ya estén en [channels] se descartan por `channelId`/`streamUrl` antes de añadir el resto, para
     * no duplicar ninguno.
     */
    private fun extendSeedForward() {
        if (catalogFullyLoaded || seedExtensionExhausted || seedExtendJob?.isActive == true) return
        seedExtendJob = lifecycleScope.launch {
            val page = runCatching {
                TramaApplication.from(this@PlayerActivity).container.homeLiveRepository
                    .loadPageStable(offset = seedExtendFetchedCount, limit = ZAP_SEED_EXTEND_PAGE_SIZE)
            }.getOrNull()
            if (isFinishing || isDestroyed) return@launch
            // El usuario pudo confirmar una categoría de la guía (onChannelSelected) mientras esta
            // página estaba en vuelo -- channels ya no es la semilla de "Todos los canales" que
            // esto pretendía extender, así que añadir aquí encima la corrompería.
            if (currentZapCategoryId != TvGuideConstants.ALL_CHANNELS_ID) return@launch
            val fetched = page?.items.orEmpty().mapNotNull { PlayerChannelItem.fromHomeSlider(it) }
            seedExtendFetchedCount += fetched.size

            if (!seedRepositioned) {
                val seed = channels.getOrNull(currentChannelIndex)
                val seedIndexInPage = seed?.let { s ->
                    fetched.indexOfFirst {
                        (s.channelId.isNotBlank() && it.channelId == s.channelId) || it.streamUrl == s.streamUrl
                    }
                } ?: -1
                if (seed != null && seedIndexInPage >= 0) {
                    val earlierPages = channels.drop(1)
                    val merged = fetched.toMutableList()
                    merged[seedIndexInPage] = mergeCatchupChannelData(seed, merged[seedIndexInPage])
                    channelsScopeGeneration++
                    channels = earlierPages + merged
                    currentChannelIndex = earlierPages.size + seedIndexInPage
                    seedRepositioned = true
                    overlay.setChannels(channels, currentChannelIndex)
                    if (fetched.size < ZAP_SEED_EXTEND_PAGE_SIZE) seedExtensionExhausted = true
                    retryPendingBoundaryZap()
                    return@launch
                }
            }

            val knownIds = channels.mapNotNull { it.channelId.takeIf(String::isNotBlank) }.toHashSet()
            val knownUrls = channels.map { it.streamUrl }.toHashSet()
            val extra = fetched.filterNot {
                (it.channelId.isNotBlank() && it.channelId in knownIds) || it.streamUrl in knownUrls
            }
            if (extra.isNotEmpty()) {
                channels = channels + extra
                // BUGFIX (2026-09-16, "el foco se bloquea navegando la guía"): overlay.setChannels()
                // aquí forzaba un submit()/notifyDataSetChanged() completo justo cuando el usuario
                // llega al final de la lista con D-pad -- exactamente cuando extendSeedForward() se
                // dispara. appendChannels() solo añade las filas nuevas al final (notifyItemRangeInserted),
                // sin tocar el foco que el usuario tuviera puesto. Ver PlayerOverlay.appendChannels.
                overlay.appendChannels(extra)
            }
            if (fetched.size < ZAP_SEED_EXTEND_PAGE_SIZE) {
                seedExtensionExhausted = true
            }
            retryPendingBoundaryZap()
        }
    }

    override fun onAspectRatioChanged(mode: AspectRatioMode) {
        lifecycleScope.launch {
            TramaApplication.from(this@PlayerActivity).container.configRepository
                .setDefaultAspectRatio(mode.toPreference())
        }
    }

    override fun onPlayPauseToggle() {
        if (playbackErrorShown) {
            clearPlaybackError()
            // Reintento tras error: por la vía del commit, que pasa por el control parental (la
            // previsualización podría apuntar a un canal protegido que aún no se ha confirmado).
            val channel = getCurrentChannel()
            if (channel != null) {
                commitChannelPlayback(channel, currentChannelIndex)
            } else {
                beginChannelZapLoadingPolicy()
                startPlaybackRequest()
            }
            return
        }
        playerManager.togglePlayPause()
    }

    override fun onSeekTo(positionMs: Long) {
        if (!hasCatchupSeekWindow()) return
        val wallClock = if (usesProgramScopedCatchupSeek()) {
            catchupState.wallClockFromProgramPosition(positionMs)
        } else {
            val programs = getCurrentChannel()?.epgPrograms.orEmpty()
            catchupState.seekOriginMs(programs) + positionMs
        }
        seekCatchupToWallClock(wallClock)
    }

    override fun onSeekRelative(deltaMs: Long) {
        if (!hasCatchupSeekWindow()) return
        val wallClock = if (usesProgramScopedCatchupSeek()) {
            val positionMs = (
                catchupState.programPositionMs(playbackPositionMs()) + deltaMs
                ).coerceIn(0L, catchupState.programDurationMs())
            catchupState.wallClockFromProgramPosition(positionMs)
        } else {
            catchupState.currentWallClockMs(playbackPositionMs()) + deltaMs
        }
        seekCatchupToWallClock(wallClock)
    }

    override fun onCatchupProgressTick() {
        if (!hasCatchupSeekWindow()) return
        val channel = getCurrentChannel() ?: return
        val wallClock = currentPlaybackWallClockMs()
        val programs = mergeEpgPrograms(channel.epgPrograms, catchupSeedChannel?.epgPrograms.orEmpty())
        val program = PlayerChannelProgramSchedule.programAt(programs, wallClock)
        if (program?.startTime == channel.currentProgramStartEpochMs) return
        if (usesProgramScopedCatchupSeek()) {
            val direction = when {
                program == null -> 0
                program.startTime > channel.currentProgramStartEpochMs -> 1
                else -> -1
            }
            overlay.animateCatchupProgramChange(direction) {
                updateEpgAtWallClock(wallClock)
            }
            return
        }
        updateEpgAtWallClock(wallClock)
    }

    override fun getPositionMs(): Long {
        if (usesProgramScopedCatchupSeek()) {
            return catchupState.programPositionMs(playbackPositionMs())
        }
        val programs = getCurrentChannel()?.epgPrograms.orEmpty()
        return catchupState.seekPositionMs(playbackPositionMs(), programs)
    }

    override fun getDurationMs(): Long {
        if (usesProgramScopedCatchupSeek()) {
            return catchupState.programDurationMs()
        }
        val programs = getCurrentChannel()?.epgPrograms.orEmpty()
        return catchupState.seekDurationMs(programs)
    }

    override fun usesProgramScopedCatchupSeek(): Boolean {
        val channel = getCurrentChannel() ?: return false
        return usesProgramScopedCatchupSeekFor(channel)
    }

    override fun getCatchupProgramSeekState(): PlayerOverlay.CatchupProgramSeekState? =
        buildCatchupProgramSeekState()

    override fun canCatchupProgramStep(direction: Int): Boolean =
        catchupProgramAtBoundary(direction) != null

    override fun onCatchupProgramStep(direction: Int): Boolean {
        val targetProgram = catchupProgramAtBoundary(direction) ?: return false
        seekToCatchupProgram(targetProgram, direction = direction)
        return true
    }

    override fun onReturnToLive() {
        returnToLive()
    }

    /**
     * Reinicia el programa que se está mostrando ahora mismo (en directo o uno pasado en
     * catch-up) desde su instante de inicio -- [catchupState.programStartMs] siempre refleja
     * el que corresponde, tanto en directo (sincronizado por [syncCatchupFromChannel]) como
     * navegando por catch-up (actualizado al saltar de programa).
     */
    override fun onRestartProgram() {
        val start = catchupState.programStartMs
        if (start <= 0L) return
        seekCatchupToWallClock(start)
    }

    override fun hasCatchupSeekWindow(): Boolean {
        val channel = getCurrentChannel()
        return catchupState.canSeekCatchup &&
            (catchupState.isTimeshiftActive || channel?.hasCatchup == true)
    }

    override fun isPlaying(): Boolean = playerManager.isPlaying()

    override fun getCurrentChannel(): PlayerChannelItem? =
        channels.getOrNull(currentChannelIndex)
            ?: enrichedFallbackChannel
            ?: buildFallbackChannel()

    override fun onQuickRecordToggle(channel: PlayerChannelItem, isCurrentlyRecording: Boolean) {
        lifecycleScope.launch {
            val manager = TramaApplication.from(this@PlayerActivity).container.recordingManager
            val status = manager.evaluateReady()
            if (status != RecordingStorageAccessStatus.Ready) {
                overlay.setRecordingActive(isCurrentlyRecording)
                RecordingStorageAccessDialog.show(this@PlayerActivity, status)
                return@launch
            }
            // La grabación rápida graba lo que se está EMITIENDO: se guarda con el nombre y la
            // descripción de ese programa, igual que al grabarlo desde la Guía. Antes no se pasaba
            // nada, así que en Grabaciones salía el nombre del canal como título y otra vez como
            // descripción. `programEndTime` sigue en null a propósito: la duración no cambia (graba
            // hasta que se detiene), solo cambia cómo se etiqueta.
            val target = channel.toRecordingTarget(playbackUrl, withCurrentProgram = true)
            manager.toggleQuickLiveRecording(
                target = target,
                programEndTime = null,
                programName = channel.programTitle
            ).fold(
                onSuccess = { isRecording ->
                    if (!isRecording) {
                        overlay.setRecordingActive(false)
                    }
                    // Solo con la grabación ya iniciada/detenida de verdad (antes el overlay lo
                    // anunciaba antes de comprobar el permiso de almacenamiento).
                    Toast.makeText(
                        this@PlayerActivity,
                        if (isRecording) R.string.player_recording_started else R.string.player_recording_stopped,
                        Toast.LENGTH_SHORT
                    ).show()
                },
                onFailure = {
                    overlay.setRecordingActive(isCurrentlyRecording)
                    Toast.makeText(this@PlayerActivity, R.string.tv_recording_error, Toast.LENGTH_SHORT).show()
                }
            )
        }
    }

    override fun onScheduleRecording(channel: PlayerChannelItem) {
        lifecycleScope.launch {
            val container = TramaApplication.from(this@PlayerActivity).container
            val manager = container.recordingManager
            val status = manager.evaluateReady()
            if (status != RecordingStorageAccessStatus.Ready) {
                RecordingStorageAccessDialog.show(this@PlayerActivity, status)
                return@launch
            }
            val target = channel.toRecordingTarget(playbackUrl)
            val defaults = ScheduleRecordingDialog.Defaults(
                name = channel.programTitle.ifBlank { channel.title },
                startAtEpochMs = System.currentTimeMillis(),
                durationMinutes = 60
            )
            ScheduleRecordingDialog.show(
                context = this@PlayerActivity,
                lifecycleOwner = this@PlayerActivity,
                target = target,
                defaults = defaults
            )
        }
    }

    private fun buildFallbackChannel(): PlayerChannelItem? {
        if (playbackUrl.isBlank()) return null
        return PlayerChannelItem(
            channelId = pendingChannelId,
            title = videoTitle.orEmpty(),
            programTitle = programTitle.orEmpty(),
            streamUrl = playbackUrl,
            userAgent = videoUserAgent
        )
    }

    /** [withCurrentProgram]: solo cuando se graba lo que se emite AHORA (grabación rápida). Al
     * programar una grabación el usuario elige otra hora, y la descripción del programa actual no
     * correspondería a lo grabado. */
    private fun PlayerChannelItem.toRecordingTarget(
        urlOverride: String,
        withCurrentProgram: Boolean = false
    ): RecordingChannelTarget {
        val url = streamUrl.ifBlank { urlOverride }
        return RecordingChannelTarget(
            channelId = channelId,
            channelName = title,
            streamUrl = url,
            streamUrlAlternatives = streamUrlAlternatives,
            userAgent = userAgent,
            channelLogoUrl = logoUrl.takeIf { it.isNotBlank() },
            programDescription = programDescription.takeIf { withCurrentProgram && it.isNotBlank() }
        )
    }

    private fun observeRecordingIndicator(channelId: String) {
        recordingObserveJob?.cancel()
        if (channelId.isBlank() || !isLiveStream) {
            overlay.setRecordingActive(false)
            return
        }
        recordingObserveJob = lifecycleScope.launch {
            TramaApplication.from(this@PlayerActivity)
                .container
                .recordingManager
                .observeChannelRecordingIconState(channelId)
                .flowWithLifecycle(lifecycle, Lifecycle.State.STARTED)
                .collect { state ->
                    overlay.setRecordingActive(state.isRecording)
                }
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && ::overlay.isInitialized) {
            // Mantener vivo el OSD también cuando el overlay deja pasar la tecla para que el
            // sistema navegue el foco entre los controles inferiores (si no, la barra se
            // ocultaba a los 5 s mientras el usuario navegaba con el mando).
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
            PlaybackState.BUFFERING -> {
                if (!channelZapLoadingActive) {
                    updateLoading(true)
                }
            }

            PlaybackState.PLAYING -> {
                ChannelLoadTiming.onPlaying()
                PlaybackStartSignal.markPlaying()
                if (channelZapLoadingActive) {
                    // PLAYING llega antes que el frame; ocultamos al Vout.
                    // Fallback si el canal no tiene vídeo.
                    if (::loadingIndicator.isInitialized) {
                        loadingIndicator.removeCallbacks(channelZapAudioOnlyFallbackRunnable)
                        loadingIndicator.postDelayed(
                            channelZapAudioOnlyFallbackRunnable,
                            CHANNEL_ZAP_AUDIO_ONLY_FALLBACK_MS
                        )
                    }
                } else {
                    updateLoading(false)
                }
                hideReconnecting()
                clearPlaybackError()
            }

            PlaybackState.RECONNECTING -> updateLoading(true, forceImmediate = true)
            PlaybackState.ERROR -> {
                finishChannelZapLoading(reason = "error")
                updateLoading(false, forceImmediate = true)
            }
            else -> Unit
        }
    }

    private fun beginChannelZapLoadingPolicy() {
        if (!::loadingIndicator.isInitialized) return
        // Estrategia de zapping: mostrar frame negro, no mantener frame anterior
        // El loader aparecerá solo si tarda más de 3 segundos
        if (::zapFrameHold.isInitialized) {
            zapFrameHold.releaseHold()  // Limpiar overlay, mostrar negro
        }
        channelZapLoadingGeneration += 1
        channelZapShowScheduledGeneration = channelZapLoadingGeneration
        channelZapLoadingActive = true
        channelZapLoadingShown = false
        channelZapLoadingShownAtMs = 0L
        loadingIndicator.removeCallbacks(showChannelZapLoadingRunnable)
        loadingIndicator.removeCallbacks(hideChannelZapLoadingRunnable)
        loadingIndicator.removeCallbacks(channelZapAudioOnlyFallbackRunnable)
        loadingIndicator.visibility = View.GONE
        loadingIndicator.postDelayed(showChannelZapLoadingRunnable, CHANNEL_ZAP_LOADING_DELAY_MS)
    }

    private fun finishChannelZapLoading(reason: String) {
        if (::zapFrameHold.isInitialized) {
            zapFrameHold.releaseHold()
        }
        if (!channelZapLoadingActive && !channelZapLoadingShown) {
            if (::loadingIndicator.isInitialized) {
                loadingIndicator.removeCallbacks(showChannelZapLoadingRunnable)
                loadingIndicator.removeCallbacks(hideChannelZapLoadingRunnable)
                loadingIndicator.removeCallbacks(channelZapAudioOnlyFallbackRunnable)
            }
            return
        }
        if (!::loadingIndicator.isInitialized) {
            channelZapLoadingActive = false
            channelZapLoadingShown = false
            return
        }
        loadingIndicator.removeCallbacks(showChannelZapLoadingRunnable)
        loadingIndicator.removeCallbacks(channelZapAudioOnlyFallbackRunnable)
        val wasShown = channelZapLoadingShown
        val shownAt = channelZapLoadingShownAtMs
        channelZapLoadingActive = false
        channelZapLoadingShown = false
        channelZapLoadingShownAtMs = 0L
        if (!wasShown) {
            ChannelLoadTiming.onLoaderSkipped(reason)
            loadingIndicator.removeCallbacks(hideChannelZapLoadingRunnable)
            loadingIndicator.visibility = View.GONE
            return
        }
        val remainingMs =
            CHANNEL_ZAP_LOADING_MIN_VISIBLE_MS - (SystemClock.elapsedRealtime() - shownAt)
        loadingIndicator.removeCallbacks(hideChannelZapLoadingRunnable)
        if (remainingMs > 0L) {
            loadingIndicator.postDelayed(hideChannelZapLoadingRunnable, remainingMs)
        } else {
            loadingIndicator.visibility = View.GONE
        }
    }

    private fun updateLoading(visible: Boolean, forceImmediate: Boolean = false) {
        if (!::loadingIndicator.isInitialized) return
        if (visible) {
            if (forceImmediate) {
                finishChannelZapLoading(reason = "forceShow")
                channelZapLoadingActive = false
                loadingIndicator.visibility = View.VISIBLE
                return
            }
            if (channelZapLoadingActive) return
            loadingIndicator.visibility = View.VISIBLE
            return
        }
        if (forceImmediate) {
            finishChannelZapLoading(reason = "forceHide")
            loadingIndicator.removeCallbacks(hideChannelZapLoadingRunnable)
            loadingIndicator.visibility = View.GONE
            return
        }
        if (channelZapLoadingActive) return
        loadingIndicator.removeCallbacks(hideChannelZapLoadingRunnable)
        loadingIndicator.visibility = View.GONE
    }

    private fun showReconnecting(attempt: Int, maxAttempts: Int) {
        reconnectOverlay.visibility = View.VISIBLE
        reconnectText.text = getString(R.string.playback_reconnecting, attempt, maxAttempts)
    }

    private fun hideReconnecting() {
        reconnectOverlay.visibility = View.GONE
    }

    private fun showPlaybackError(message: String) {
        if (isFinishing) return
        hideReconnecting()
        updateLoading(false, forceImmediate = true)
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

    override fun onPause() {
        super.onPause()
        stopRotationAssist()
        // Salida del reproductor: la lista «TV» del móvil se recoloca en el último canal (PlayerExitSignal).
        if (isFinishing) PlayerExitSignal.markExited()
        if (::zapFrameHold.isInitialized) zapFrameHold.stopCaching()
        if (::playerManager.isInitialized) playerManager.pause()
        if (::overlay.isInitialized) overlay.pauseUpdates()
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        if (::overlay.isInitialized) applyLayoutMode()
    }

    override fun onResume() {
        super.onResume()
        uiMark("onResume")
        if (::overlay.isInitialized) applyLayoutMode() else hideSystemUi()
        startRotationAssist()
        if (::overlay.isInitialized) {
            overlay.resumeUpdates()
            // Por si el usuario tocó los ajustes de Parental y vuelve al reproductor: el conjunto se
            // recalcula en memoria (sin I/O) y el adapter solo repinta si cambió.
            overlay.setParentalBlockedChannelKeys(ParentalControlEvaluator.activeBlockedChannelKeys(appConfig))
        }
        if (!playbackErrorShown && ::playerManager.isInitialized) {
            playerManager.resume()
        }
        if (::zapFrameHold.isInitialized) zapFrameHold.startCaching()
    }

    override fun onStop() {
        super.onStop()
        // Al mandar la app a segundo plano (no al girar pantalla ni al cerrar del todo):
        // cerrar la reproducción de directo Y su conexión. Un stream solo pausado sigue
        // ocupando la conexión del proveedor (IPTV suele limitar a 1 simultánea) y, si un
        // reintento pendiente lo despausa, se sigue oyendo con Trama en segundo plano.
        // Timeshift/catchup se dejan solo en pausa para no perder la posición.
        //
        // Salir del reproductor (o mandarlo a segundo plano) con timeshift activo: recordar la
        // posición del programa para reanudarla la próxima vez (CatchupResumeStore). El motor
        // sigue vivo aquí (onPause() solo pausó), así que la posición leída es la real; en la
        // salida por temporizador de autoapagado también, porque el hardStop llega en onDestroy().
        if (!isChangingConfigurations) {
            saveCatchupResumePosition()
            recordLastPlaybackOnExit()
        }
        if (isFinishing || isChangingConfigurations) return
        stoppedInBackground = true
        if (::playerManager.isInitialized && isLiveStream && !catchupState.isTimeshiftActive) {
            playerManager.hardStop()
            backgroundStopped = true
        }
    }

    override fun onStart() {
        super.onStart()
        // Vuelta tras una suspensión: AppLifecycle acaba de cerrar esta pantalla (toca Inicio).
        // Reabrir el canal aquí gastaría la conexión del proveedor para nada.
        if (isFinishing) return
        if (stoppedInBackground) {
            stoppedInBackground = false
            lockChannelIfPinExpiredInBackground()
        }
        if (backgroundStopped) {
            backgroundStopped = false
            if (!playbackErrorShown && ::playerManager.isInitialized) {
                // hardStop() en onStop() también hizo detachVideoLayout() (dejó el motor sin
                // superficie). Hay que RE-ATACHAR antes de reproducir o setMedia()/play() salen
                // sin hacer nada (`if (videoLayout == null) return`) y se vuelve a un canal
                // parado. startPlaybackAttached() ya hace attachVideoLayout() + startPlayback().
                videoAnchor.post { startPlaybackAttached() }
            }
        }
    }

    override fun onDestroy() {
        PlayerChannelZapPayload.remove(zapPayloadId)
        recordingObserveJob?.cancel()
        epgEnrichJob?.cancel()
        guideEpgJob?.cancel()
        archiveBoundsJob?.cancel()
        catchupSeekJob?.cancel()
        liveProgramRefresher.cancel()
        if (::loadingIndicator.isInitialized) {
            loadingIndicator.removeCallbacks(showChannelZapLoadingRunnable)
            loadingIndicator.removeCallbacks(hideChannelZapLoadingRunnable)
            loadingIndicator.removeCallbacks(channelZapAudioOnlyFallbackRunnable)
        }
        pendingZapRunnable?.let { zapDebounceHandler.removeCallbacks(it) }
        pendingZapRunnable = null
        channelZapLoadingActive = false
        channelZapLoadingShown = false
        if (::zapFrameHold.isInitialized) zapFrameHold.release()
        if (::overlay.isInitialized) overlay.release()
        if (::playerManager.isInitialized) {
            playerManager.removeListener(playerListener)
            // hardStop() cierra la conexión HTTP inmediatamente (no asincrónico)
            // Necesario para IPTV que limita a 1 reproducción simultánea
            playerManager.hardStop()
            playerManager.release()
        }
        super.onDestroy()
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

    // ---- Giro rápido (móvil): ver PortraitRotationAssist ----

    private val rotationAssist by lazy { PortraitRotationAssist(this) }

    private fun startRotationAssist() {
        if (isTelevision || !isLiveStream) return
        rotationAssist.start()
    }

    private fun stopRotationAssist() = rotationAssist.stop()

    // ---- Programación del canal en el panel vertical ----

    private fun renderPortraitSchedule() {
        val list = findViewById<android.widget.LinearLayout>(R.id.portraitScheduleList) ?: return
        val titleView = findViewById<View>(R.id.portraitScheduleTitle)
        val channel = getCurrentChannel()
        val now = System.currentTimeMillis()
        val upcoming = channel?.epgPrograms.orEmpty()
            .filter { it.endTime > now }
            .sortedBy { it.startTime }
            .take(PORTRAIT_SCHEDULE_MAX_ROWS)
        // Evita repintar (y perder el scroll) si no ha cambiado nada.
        val signature = upcoming.joinToString("|") { "${it.startTime}:${it.name}" }
        if (list.tag == signature) return
        list.tag = signature
        list.removeAllViews()
        titleView?.isVisible = upcoming.isNotEmpty()
        val inflater = android.view.LayoutInflater.from(this)
        val timeFmt = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())
        val dayFmt = java.text.SimpleDateFormat("d MMM", java.util.Locale.getDefault())
        val todayKey = dayFmt.format(java.util.Date(now))
        upcoming.forEach { program ->
            val row = inflater.inflate(R.layout.item_portrait_program, list, false)
            row.findViewById<TextView>(R.id.portraitProgramRowTime).text =
                timeFmt.format(java.util.Date(program.startTime))
            val day = dayFmt.format(java.util.Date(program.startTime))
            row.findViewById<TextView>(R.id.portraitProgramRowDay).let {
                it.text = day
                it.isVisible = day != todayKey
            }
            row.findViewById<View>(R.id.portraitProgramRowNow).isVisible =
                program.startTime <= now && program.endTime > now
            row.findViewById<TextView>(R.id.portraitProgramRowTitle).text = program.name
            row.findViewById<TextView>(R.id.portraitProgramRowDesc).let {
                val d = program.description?.trim().orEmpty()
                it.text = d
                it.isVisible = d.isNotBlank()
            }
            list.addView(row)
        }
    }

    // ---- Modo vertical (solo móvil) ----

    private var portraitMode = false

    private fun isPortraitNow(): Boolean =
        !isTelevision && isLiveStream &&
            resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT

    private fun setupPortraitMode() {
        if (isTelevision || !isLiveStream) return
        overlay.onChannelInfoBound = { channel, title, time, description ->
            findViewById<TextView>(R.id.portraitChannelName)?.text = channel.uppercase()
            findViewById<TextView>(R.id.portraitProgramTitle)?.text = title
            findViewById<TextView>(R.id.portraitProgramTime)?.let {
                it.text = time
                it.isVisible = time.isNotBlank()
            }
            findViewById<TextView>(R.id.portraitProgramDescription)?.let {
                it.text = description
                it.isVisible = description.isNotBlank()
            }
            renderPortraitSchedule()
        }
        overlay.onRecordingChanged = { recording ->
            findViewById<ImageView>(R.id.btnPortraitRecord)?.setImageResource(
                if (recording) R.drawable.ph_record_fill else R.drawable.ph_record_ring
            )
        }
        overlay.onPlayingChanged = { playing ->
            findViewById<ImageView>(R.id.btnPortraitPlayPause)?.setImageResource(
                if (playing) R.drawable.ph_pause_btn else R.drawable.ph_play_btn
            )
        }
        findViewById<View>(R.id.btnPortraitPrev)?.setOnClickListener { onZapChannel(-1) }
        findViewById<View>(R.id.btnPortraitNext)?.setOnClickListener { onZapChannel(1) }
        findViewById<View>(R.id.btnPortraitPlayPause)?.setOnClickListener { overlay.clickPlayPause() }
        findViewById<View>(R.id.btnPortraitRecord)?.setOnClickListener { overlay.clickRecord() }
        findViewById<View>(R.id.btnPortraitSubtitles)?.setOnClickListener {
            // Ventana propia (hoja inferior); aplica la misma lógica que el menú del reproductor.
            val handle = com.trama.trama.ui.player.osd.PortraitOptionSheet.show(
                context = this,
                title = getString(R.string.player_menu_subtitles),
                options = overlay.subtitleOptions(),
                onSelected = { overlay.selectSubtitleOption(it) }
            )
            // Las pistas pueden llegar con la hoja ya abierta: se refresca en vivo.
            overlay.onTracksUpdated = { handle.submit(overlay.subtitleOptions()) }
            handle.dialog.setOnDismissListener { overlay.onTracksUpdated = null }
        }
        findViewById<View>(R.id.btnPortraitFullscreen)?.setOnClickListener {
            // Pasa a horizontal; al girar el teléfono a vertical de nuevo, vuelve el modo vertical.
            rotationAssist.forceLandscape()
        }
        applyLayoutMode()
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

    /** Vertical: vídeo 16:9 arriba, panel gris debajo, barras del sistema visibles. Horizontal: pantalla completa. */
    private fun applyLayoutMode() {
        val portrait = isPortraitNow()
        // Al girar se cierra lo que hubiera abierto (barra, ajustes, subtítulos...): estaba pensado
        // para el otro modo y quedaba encima del panel o a medias.
        if (portrait != portraitMode) overlay.dismissAll()
        portraitMode = portrait
        val area = findViewById<View>(R.id.playerVideoArea) ?: return
        val panel = findViewById<View>(R.id.playerPortraitPanel)
        val fullscreenBtn = findViewById<View>(R.id.btnPortraitFullscreen)
        val lp = area.layoutParams as FrameLayout.LayoutParams
        if (portrait) {
            WindowCompat.setDecorFitsSystemWindows(window, true)
            window.statusBarColor = android.graphics.Color.BLACK
            WindowInsetsControllerCompat(window, videoAnchor).show(WindowInsetsCompat.Type.systemBars())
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
            (panel as? android.widget.ScrollView)?.let { scroll ->
                val navId = resources.getIdentifier("navigation_bar_height", "dimen", "android")
                val navPx = if (navId > 0) resources.getDimensionPixelSize(navId) else 0
                scroll.clipToPadding = false
                scroll.setPadding(0, 0, 0, navPx + (24 * resources.displayMetrics.density).toInt())
            }
            overlay.hostCatchupProgress(findViewById(R.id.portraitCatchupHolder))
            findViewById<View>(R.id.btnPortraitRecord)?.visibility =
                if (overlay.isRecordAvailable()) View.VISIBLE else View.INVISIBLE
            renderPortraitSchedule()
            showPortraitFullscreenButton()
            videoAnchor.setBackgroundColor(android.graphics.Color.BLACK)
        } else {
            lp.height = ViewGroup.LayoutParams.MATCH_PARENT
            lp.topMargin = 0
            area.layoutParams = lp
            panel?.isVisible = false
            overlay.hostCatchupProgress(null)
            fullscreenBtn?.isVisible = false
            hideSystemUi()
        }
        overlay.portraitCompact = portrait
    }

    @SuppressLint("InlinedApi")
    private fun hideSystemUi() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, videoAnchor).let { controller ->
            controller.hide(WindowInsetsCompat.Type.systemBars())
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    companion object {
        private const val TAG = "PlayerActivity"
        private const val STATE_LIVE_URL = "state_live_url"
        private const val STATE_CHANNEL_ID = "state_channel_id"
        private const val STATE_CHANNEL_TITLE = "state_channel_title"
        private const val STATE_USER_AGENT = "state_user_agent"
        private const val LIVE_EDGE_TOLERANCE_MS = 2_000L
        private const val PORTRAIT_SCHEDULE_MAX_ROWS = 14

        /** Solo UI. Basado en ChannelLoad: VOUT típico ~0.9–1.6s; espera perceptible ~3.0s. */
        private const val CHANNEL_ZAP_LOADING_DELAY_MS = 3000L
        private const val CHANNEL_ZAP_LOADING_MIN_VISIBLE_MS = 180L
        private const val CHANNEL_ZAP_AUDIO_ONLY_FALLBACK_MS = 900L

        /** Móvil. Ventana por debajo de la cual dos zaps sucesivos (toques en prev/next del OSD)
         * se consideran "ráfaga" y se coalescen — ver [requestChannelSwitchCoalesced]. Antes eran
         * 220ms, una ventana casi siempre inferior al tiempo real entre toques sucesivos del
         * usuario (habitualmente 300-600ms), así que en la práctica CADA toque disparaba una
         * reproducción real y el zapeo rápido se notaba pesado — el mismo problema que motivó
         * [ZAP_TV_COMMIT_DELAY_MS] en TV. */
        private const val ZAP_DEBOUNCE_MS = 400L

        /** TV. Ver [requestChannelSwitchCoalesced]: cada pulsación de D-pad es un solo paso (no
         * una ráfaga de repetición como al tocar el OSD en móvil), así que necesita una ventana
         * algo mayor que [ZAP_DEBOUNCE_MS] para coalescer pulsaciones sucesivas "normales" al
         * navegar canal a canal. */
        private const val ZAP_TV_COMMIT_DELAY_MS = 500L

        /** Ver enrichChannelsEpgRange()/previewEnrichRange(): ventana para coalescer sucesivos
         * pasos de foco/scroll en la guía antes de pagar el coste real de consultar Room. */
        private const val GUIDE_EPG_DEBOUNCE_MS = 150L

        /** Ver onGuideCategoryStep(): ventana para coalescer pulsaciones seguidas de
         * izquierda/derecha en el selector de categorías antes de pedir los canales de una
         * categoría a Room -- pasar de largo por varias categorías rápido (D-pad mantenido
         * pulsado, o varias pulsaciones sueltas seguidas) no debe pagar una consulta por cada
         * una, solo por la categoría en la que el usuario de verdad se detiene. */
        private const val CATEGORY_STEP_DEBOUNCE_MS = 200L

        /** Ver extendSeedForward(): tamaño del lote que se pide por la vía barata y paginada
         * (HomeLiveRepository.loadPageStable) -- bastante mayor que la página de 15 del slider de
         * Inicio para que, en frío, el zapeo tenga de entrada muchos más canales que solo la
         * semilla, sin esperar al escaneo completo (loadAllZapChannels). */
        private const val ZAP_SEED_EXTEND_PAGE_SIZE = 120

        /** Ver adoptDiskCachedZapCatalog(): margen para que loadAllZapChannels() (lanzado en
         * paralelo justo después) gane la carrera y marque catalogFullyLoaded antes de que el
         * catálogo en disco llegue a tocar la UI -- evita dos notifyDataSetChanged() completos
         * seguidos en frío en el caso común. */
        private const val DISK_CACHE_ADOPTION_DELAY_MS = 600L

        /**
         * Trazas POR FILA del enriquecido de la guía (EPG_CACHE_HIT/MISS/READY "(guía)"). Apagadas:
         * salían una por fila visible en CADA paso de mando o de scroll (montar cada cadena más la
         * llamada a logcat, en el hilo principal y en plena navegación) y además hacían que logd
         * recortara antes el resto de logs de Trama. Las trazas agregadas por lote
         * (PLAYER_TO_GUIDE, EPG_CHANNEL_MAPPING_END) se mantienen. Poner a `true` para depurar.
         */
        private const val GUIDE_ROW_DIAG_LOGS = false
    }
}

private fun <T : Serializable> ArrayList<T>?.orEmpty(): List<T> = this ?: emptyList()





