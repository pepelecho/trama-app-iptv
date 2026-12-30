package com.trama.trama.ui.player.osd

import android.os.Handler
import android.os.Looper
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.SeekBar
import androidx.core.widget.NestedScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.isVisible
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.SimpleItemAnimator
import com.bumptech.glide.Glide
import com.bumptech.glide.request.RequestOptions
import com.trama.trama.R
import com.trama.trama.core.util.AppLocale
import com.trama.trama.player.core.PlaybackState
import com.trama.trama.player.core.PlayerManager
import com.trama.trama.player.model.AspectRatioMode
import com.trama.trama.player.model.AudioTrack
import com.trama.trama.player.model.StreamStats
import com.trama.trama.player.model.SubtitleTrack
import com.trama.trama.player.model.VideoTrack
import com.trama.trama.ui.player.model.PlayerChannelItem
import com.trama.trama.ui.common.floating.FloatingCardHost
import com.trama.trama.ui.player.sleep.AppSleepTimer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class PlayerOverlay(
    private val root: View,
    private val isLive: Boolean,
    private val playerManager: PlayerManager,
    private val callbacks: Callbacks
) {
    interface Callbacks {
        fun onChannelSelected(channel: PlayerChannelItem, index: Int)
        fun onZapChannel(delta: Int)
        fun onPlayPauseToggle()
        fun isPlaying(): Boolean
        fun getCurrentChannel(): PlayerChannelItem?
        fun onQuickRecordToggle(channel: PlayerChannelItem, isCurrentlyRecording: Boolean)
        fun onScheduleRecording(channel: PlayerChannelItem)
        fun onProgramInfoRequested()
        fun onChannelGuideOpened()
        fun onChannelGuideVisibleRange(firstVisible: Int, lastVisible: Int)
        /** IZQUIERDA/DERECHA con el panel de canales abierto: [direction] es -1/+1. Hojea otra
         *  categoría (solo cambia lo que se MUESTRA en la guía) sin tocar qué canal se está
         *  reproduciendo -- eso solo cambia si el usuario confirma un canal de ella con OK. */
        fun onGuideCategoryStep(direction: Int)
        /** Cada vez que se abre el panel de canales (showChannelPanel): descarta cualquier
         *  categoría que se estuviera hojeando sin confirmar y sincroniza el selector con la
         *  categoría REAL (la del canal que se está reproduciendo ahora mismo). */
        fun onChannelGuidePanelOpened()
        fun onSeekTo(positionMs: Long)
        fun onSeekRelative(deltaMs: Long)
        fun getPositionMs(): Long
        fun getDurationMs(): Long
        fun onReturnToLive()
        fun onRestartProgram()
        fun hasCatchupSeekWindow(): Boolean
        fun onCatchupProgressTick()
        fun usesProgramScopedCatchupSeek(): Boolean
        fun getCatchupProgramSeekState(): CatchupProgramSeekState?
        fun canCatchupProgramStep(direction: Int): Boolean
        fun onCatchupProgramStep(direction: Int): Boolean
        fun onAspectRatioChanged(mode: AspectRatioMode)
    }

    data class CatchupProgramSeekState(
        val positionMs: Long,
        val durationMs: Long,
        val hasPrevious: Boolean,
        val hasNext: Boolean
    )

    private val isTelevision = AppLocale.isTelevision(root.context)

    private val handler = Handler(Looper.getMainLooper())
    private val hideRunnable = Runnable { hideAll() }

    private val scrim: View = root.findViewById(R.id.osdScrim)
    // osdBottom se queda como <include> eager -- ver nota extensa junto a inflateChannelPanel():
    // showChannelInfoHintTv() (llamado incondicionalmente en PlayerActivity.onCreate para TV) lo
    // necesita visible casi de inmediato de todas formas, así que diferirlo no ahorraría nada real.
    private val osdBottom: View = root.findViewById(R.id.osdBottomContainer)
    private val osdInfoSection: View = osdBottom.findViewById(R.id.osdInfoSection)
    private val osdControlsSection: View = osdBottom.findViewById(R.id.osdControlsSection)

    // CAMBIO 1 completo (auditoría "atasco en frío", 2026-09-16): channelPanel/infoPanel/
    // settingsPanel/trackMenu/syncDelayPanel son ahora ViewStub en activity_player.xml. Se
    // inflan perezosamente aquí -- la primera vez que de verdad hace falta abrir ese panel --, no
    // como parte del árbol de layout inicial del reproductor. El getter mantiene la MISMA sintaxis
    // (`channelPanel.xxx`) en el resto del archivo; nada más cambia en los puntos de uso.
    // isChannelPanelInflated() permite comprobar si el panel ya se infló alguna vez SIN forzar su
    // inflación (lo usa setChannels(), Cambio 3, para no disparar un notifyDataSetChanged inútil).
    private var channelPanelRoot: View? = null
    private val channelPanel: View get() = channelPanelRoot ?: inflateChannelPanel()
    fun isChannelPanelInflated(): Boolean = channelPanelRoot != null

    /** La guía de canales está a la vista ahora mismo (no solo inflada de una apertura anterior). */
    fun isChannelGuideOpen(): Boolean = activeMenu == ActiveMenu.CHANNELS

    private var infoPanelRoot: NestedScrollView? = null
    private val infoPanel: NestedScrollView get() = infoPanelRoot ?: inflateInfoPanel()

    private var settingsPanelRoot: View? = null
    private val settingsPanel: View get() = settingsPanelRoot ?: inflateSettingsPanel()

    private var trackMenuRoot: View? = null
    private val trackMenu: View get() = trackMenuRoot ?: inflateTrackMenu()

    private var syncDelayPanelRoot: View? = null
    private val syncDelayPanel: View get() = syncDelayPanelRoot ?: inflateSyncDelayPanel()

    private val infoChannelName: TextView get() = infoPanel.findViewById(R.id.infoChannelName)
    private val infoProgramTitle: TextView get() = infoPanel.findViewById(R.id.infoProgramTitle)
    private val infoProgramTime: TextView get() = infoPanel.findViewById(R.id.infoProgramTime)
    private val infoProgramDescription: TextView get() = infoPanel.findViewById(R.id.infoProgramDescription)

    /**
     * Modo vertical del móvil: el canal y el programa se muestran en el panel gris de debajo del
     * vídeo, así que dentro del 16:9 la barra solo lleva controles (se oculta la sección de info).
     */
    var portraitCompact: Boolean = false
        set(value) {
            field = value
            if (value) osdInfoSection.isVisible = false
        }

    /** Textos ya pintados en la barra (canal, programa, hora, descripción): los usa el panel vertical. */
    var onChannelInfoBound: ((channel: String, title: String, time: String, description: String) -> Unit)? = null

    private val channelName: TextView = osdBottom.findViewById(R.id.osdChannelName)
    private val channelLogo: ImageView = osdBottom.findViewById(R.id.osdChannelLogo)
    private val programTitle: TextView = osdBottom.findViewById(R.id.osdProgramTitle)
    private val programTime: TextView = osdBottom.findViewById(R.id.osdProgramTime)
    private val programDescriptionPreview: TextView = osdBottom.findViewById(R.id.osdProgramDescription)
    private val nextProgramContainer: View = osdBottom.findViewById(R.id.osdNextProgramContainer)
    private val nextProgramTime: TextView = osdBottom.findViewById(R.id.osdNextProgramTime)
    private val nextProgramTitle: TextView = osdBottom.findViewById(R.id.osdNextProgramTitle)
    private val clock: TextView = osdBottom.findViewById(R.id.osdClock)
    private val liveBadge: TextView = osdBottom.findViewById(R.id.osdLiveBadge)
    private val programInfoBlock: View = osdBottom.findViewById(R.id.osdProgramInfoBlock)
    private val catchupProgressSection: View = osdBottom.findViewById(R.id.osdCatchupProgressSection)
    private val catchupSeekBar: CatchupProgramSeekBar = osdBottom.findViewById(R.id.osdCatchupSeekBar)
    private val btnCatchupPrevProgram: ImageButton = osdBottom.findViewById(R.id.btnCatchupPrevProgram)
    private val btnCatchupNextProgram: ImageButton = osdBottom.findViewById(R.id.btnCatchupNextProgram)
    private val catchupPosition: TextView = osdBottom.findViewById(R.id.osdCatchupPosition)
    private val catchupDuration: TextView = osdBottom.findViewById(R.id.osdCatchupDuration)
    private val catchupActionsContainer: View = osdBottom.findViewById(R.id.osdCatchupActions)
    private val btnRestartProgram: View = osdBottom.findViewById(R.id.btnRestartProgram)
    private val btnBackToLive: View = osdBottom.findViewById(R.id.btnBackToLive)

    private val btnRewind: ImageButton = osdBottom.findViewById(R.id.btnRewind)
    private val btnPrev: ImageButton = osdBottom.findViewById(R.id.btnPrevChannel)
    private val btnPlayPause: ImageButton = osdBottom.findViewById(R.id.btnPlayPause)
    private val btnNext: ImageButton = osdBottom.findViewById(R.id.btnNextChannel)
    private val btnForward: ImageButton = osdBottom.findViewById(R.id.btnForward)
    private val btnInfo: ImageButton = osdBottom.findViewById(R.id.btnInfo)
    private val btnSubtitles: ImageButton = osdBottom.findViewById(R.id.btnSubtitles)
    private val btnSettings: ImageButton = osdBottom.findViewById(R.id.btnSettings)
    private val btnRecord: ImageButton = osdBottom.findViewById(R.id.btnRecord)
    private val btnChannelList: ImageButton = osdBottom.findViewById(R.id.btnChannelList)
    private val zapHint: TextView = root.findViewById(R.id.zapHint)
    private val channelListSection: TextView get() = channelPanel.findViewById(R.id.channelListSection)
    private val channelCategoryLabel: TextView get() = channelPanel.findViewById(R.id.channelCategoryLabel)
    private val trackMenuTitle: TextView get() = trackMenu.findViewById(R.id.trackMenuTitle)
    private val channelList: RecyclerView get() = channelPanel.findViewById(R.id.channelList)
    private val trackMenuList: RecyclerView get() = trackMenu.findViewById(R.id.trackMenuList)

    private val channelAdapter = PlayerChannelAdapter { channel, index ->
        // `index` es la posición dentro de LO QUE SE ESTÉ MOSTRANDO ahora mismo -- [channels]
        // (scope real de zapeo) si no hay ninguna categoría en previsualización, o
        // [previewChannels] si el usuario está hojeando una categoría distinta con
        // izquierda/derecha SIN haber confirmado nada todavía (ver [previewCategoryChannels]).
        // PlayerActivity.onChannelSelected ya sabe cuál es el caso (compara contra su propio
        // "previewedCategoryChannels") y, si se confirma una categoría hojeada, llama a
        // [setChannels] con la lista nueva ANTES de que se limpie aquí el estado de
        // previsualización -- por eso [notifyChannelIndexChanged] solo tiene sentido en el caso
        // SIN previsualización (con ella, el cambio de índice ya lo trae el setChannels() que
        // acaba de llegar).
        val wasPreviewing = previewChannels != null
        callbacks.onChannelSelected(channel, index)
        previewChannels = null
        if (!wasPreviewing) notifyChannelIndexChanged(index)
        hideAll()
        // Solo TV: onChannelSelected ya pidió la descripción del canal nuevo, pero con la guía
        // todavía abierta (activeMenu == CHANNELS) showChannelInfoHintTv() no hace nada, y el
        // hideAll() de arriba cerraba todo sin mostrarla. Se vuelve a pedir ya cerrada la guía.
        if (isTelevision) showChannelInfoHintTv()
    }

    private val trackMenuAdapter = PlayerTrackMenuAdapter { option ->
        onTrackOptionSelected(option)
    }
    private var syncDelayUiRef: PlayerSyncDelayPanel? = null
    private val syncDelayUi: PlayerSyncDelayPanel
        get() = syncDelayUiRef ?: PlayerSyncDelayPanel(syncDelayPanel).also {
            it.bind { resetAutoHide() }
            syncDelayUiRef = it
        }

    // --- Inflación perezosa de los paneles secundarios (CAMBIO 1 completo) --------------------

    // Falso positivo de lint: `channelList` mide 0dp + peso en player_channel_panel.xml (nunca
    // wrap_content); el aviso salta porque el panel se infla desde un ViewStub.
    @android.annotation.SuppressLint("InvalidSetHasFixedSize")
    private fun inflateChannelPanel(): View {
        val stub = root.findViewById<android.view.ViewStub?>(R.id.channelPanelContainerStub)
        val inflated = stub?.inflate() ?: root.findViewById(R.id.channelPanelContainer)
        // BUGFIX (2026-09-16): el `<include>` original llevaba `android:visibility="gone"` como
        // override -- un ViewStub no tiene equivalente (su propio `android:visibility` solo
        // controla si SE INFLA solo, no la visibilidad del resultado), así que se perdió al
        // convertir a ViewStub. player_channel_panel.xml no fija su propia visibilidad (VISIBLE
        // por defecto), así que cualquier código que tocase una vista del panel (p. ej.
        // setChannelListSection() en onCreate) inflaba el panel Y LO DEJABA VISIBLE de inmediato
        // -- de ahí que la guía se abriera sola al entrar al reproductor. showChannelPanel() ya
        // pone isVisible=true explícitamente cuando el usuario lo abre de verdad.
        inflated.visibility = View.GONE
        channelPanelRoot = inflated
        // Configuración que antes vivía en init{} -- se ejecuta aquí exactamente una vez, en
        // cuanto el panel se infla de verdad por primera vez (mismo comportamiento final).
        val list = inflated.findViewById<RecyclerView>(R.id.channelList)
        list.layoutManager = LinearLayoutManager(root.context)
        list.adapter = channelAdapter
        // Ver comentario original: evita perder el foco de D-pad de channelList a mitad de un
        // notifyItemRangeChanged() en curso.
        list.preserveFocusAfterLayout = true
        (list.itemAnimator as? SimpleItemAnimator)?.supportsChangeAnimations = false
        // FLUIDEZ (2026-09-18):
        //  - El tamaño de la lista lo fija el panel (0dp + peso), nunca su contenido: con
        //    hasFixedSize, actualizar filas (la EPG llega por lotes mientras se navega) ya no pide
        //    una pasada de medida/layout a toda la jerarquía del panel, solo a las filas tocadas.
        //  - Caché de filas recién salidas de pantalla: con el valor por defecto (2), subir y
        //    bajar unas pocas filas con el mando re-vinculaba cada vez (texto + petición a Glide).
        //  - Todas las filas son del mismo tipo: una reserva mayor evita inflar filas nuevas en
        //    mitad de un desplazamiento largo (tecla mantenida / fling en móvil).
        list.setHasFixedSize(true)
        list.setItemViewCacheSize(GUIDE_ROW_VIEW_CACHE_SIZE)
        list.recycledViewPool.setMaxRecycledViews(0, GUIDE_ROW_POOL_SIZE)
        list.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                reportChannelGuideVisibleRange()
            }
        })
        // Recuerda la última fila que tuvo el foco, venga de donde venga el cambio (D-pad, foco
        // inicial al abrir, preserveFocusAfterLayout...) -- ver moveChannelPanelFocus.
        list.viewTreeObserver.addOnGlobalFocusChangeListener { _, newFocus ->
            val row = newFocus?.let { list.findContainingItemView(it) } ?: return@addOnGlobalFocusChangeListener
            val position = list.getChildAdapterPosition(row)
            if (position != RecyclerView.NO_POSITION) guideFocusPosition = position
        }
        // Móvil: las flechas ‹ › del encabezado cambian de categoría al TOCARLAS. En TV ese cambio
        // lo hacen IZQUIERDA/DERECHA del mando con la guía abierta (ver dispatchKeyEvent) y las
        // flechas son solo una pista visual, así que allí no se toca nada (ni foco ni listeners).
        if (!isTelevision) {
            bindCategoryArrowForTouch(inflated.findViewById(R.id.channelCategoryPrev), direction = -1)
            bindCategoryArrowForTouch(inflated.findViewById(R.id.channelCategoryNext), direction = 1)
        }
        // PlayerInsetHelper solo reaplica insets cuando cambian de verdad; forzarlo aquí hace que
        // el panel recién inflado reciba sus márgenes de zona segura la primera vez que se abre,
        // igual que si ya hubiera existido desde el principio.
        androidx.core.view.ViewCompat.requestApplyInsets(root)
        // BUGFIX (2026-09-16, optimización EPG/arranque): setChannelListSection() diferido mientras
        // el panel no existía todavía (ver esa función) -- se aplica aquí, una sola vez, en cuanto
        // el panel se infla de verdad.
        applyChannelListSectionTitle(pendingChannelListSectionTitle)
        return inflated
    }

    /**
     * Solo móvil (ver [inflateChannelPanel]): una flecha del encabezado de la guía pasa a ser un
     * botón táctil que hojea categorías en [direction] (-1 anterior, +1 siguiente), con la misma
     * ruta que IZQUIERDA/DERECHA en TV ([Callbacks.onGuideCategoryStep]). Se agranda el área de
     * toque con padding y se añade el ripple del tema; el glifo y su tamaño no cambian.
     */
    private fun bindCategoryArrowForTouch(arrow: TextView, direction: Int) {
        val touchPadding = (CATEGORY_ARROW_TOUCH_PADDING_DP * root.resources.displayMetrics.density).toInt()
        arrow.setPadding(touchPadding, touchPadding, touchPadding, touchPadding)
        val ripple = android.util.TypedValue()
        if (root.context.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, ripple, true)) {
            arrow.setBackgroundResource(ripple.resourceId)
        }
        arrow.isFocusable = false
        arrow.setOnClickListener {
            callbacks.onGuideCategoryStep(direction)
            resetAutoHide()
        }
    }

    /**
     * Móvil (sin foco D-pad): coloca la guía en [index] con un par de filas de contexto por encima,
     * tanto al abrirla ([showChannelPanel]) como al cambiar la lista mostrada ([focusChannelList]).
     */
    private fun scrollChannelListForTouch(index: Int) {
        val rowHeight = channelList.getChildAt(0)?.height
            ?: (GUIDE_ROW_FALLBACK_HEIGHT_DP * root.resources.displayMetrics.density).toInt()
        (channelList.layoutManager as? LinearLayoutManager)
            ?.scrollToPositionWithOffset(index.coerceAtLeast(0), rowHeight * GUIDE_OPEN_ROWS_ABOVE_CURRENT)
    }

    private fun inflateInfoPanel(): NestedScrollView {
        val stub = root.findViewById<android.view.ViewStub?>(R.id.infoPanelContainerStub)
        val inflated = (stub?.inflate() ?: root.findViewById(R.id.infoPanelContainer)) as NestedScrollView
        // BUGFIX (2026-09-16): ver comentario en inflateChannelPanel() -- mismo caso, el
        // `android:visibility="gone"` del `<include>` original se perdió con el ViewStub.
        inflated.visibility = View.GONE
        infoPanelRoot = inflated
        androidx.core.view.ViewCompat.requestApplyInsets(root)
        return inflated
    }

    private fun inflateTrackMenu(): View {
        val stub = root.findViewById<android.view.ViewStub?>(R.id.trackMenuContainerStub)
        val inflated = stub?.inflate() ?: root.findViewById(R.id.trackMenuContainer)
        // BUGFIX (2026-09-16): ver comentario en inflateChannelPanel().
        inflated.visibility = View.GONE
        trackMenuRoot = inflated
        val list = inflated.findViewById<RecyclerView>(R.id.trackMenuList)
        list.layoutManager = LinearLayoutManager(root.context)
        list.adapter = trackMenuAdapter
        return inflated
    }

    private fun inflateSettingsPanel(): View {
        val stub = root.findViewById<android.view.ViewStub?>(R.id.settingsPanelContainerStub)
        val inflated = stub?.inflate() ?: root.findViewById(R.id.settingsPanelContainer)
        // BUGFIX (2026-09-16): ver comentario en inflateChannelPanel().
        inflated.visibility = View.GONE
        settingsPanelRoot = inflated
        inflated.findViewById<View>(R.id.settingsOptionAspect).setOnClickListener {
            hideSettingsPanel()
            showAspectMenu()
        }
        inflated.findViewById<View>(R.id.settingsOptionVideo).setOnClickListener {
            hideSettingsPanel()
            showVideoMenu()
        }
        inflated.findViewById<View>(R.id.settingsOptionAudio).setOnClickListener {
            hideSettingsPanel()
            showAudioMenu()
        }
        inflated.findViewById<View>(R.id.settingsOptionAudioDelay).setOnClickListener {
            hideSettingsPanel()
            showAudioDelayPanel()
        }
        inflated.findViewById<View>(R.id.settingsOptionSubtitleDelay).setOnClickListener {
            hideSettingsPanel()
            showSubtitleDelayPanel()
        }
        inflated.findViewById<View>(R.id.settingsOptionSleep).setOnClickListener {
            hideSettingsPanel()
            showSleepTimerMenu()
        }
        return inflated
    }

    private fun inflateSyncDelayPanel(): View {
        val stub = root.findViewById<android.view.ViewStub?>(R.id.syncDelayPanelContainerStub)
        val inflated = stub?.inflate() ?: root.findViewById(R.id.syncDelayPanelContainer)
        // BUGFIX (2026-09-16): ver comentario en inflateChannelPanel().
        inflated.visibility = View.GONE
        syncDelayPanelRoot = inflated
        return inflated
    }

    private var channels: List<PlayerChannelItem> = emptyList()
    private var currentChannelIndex = 0
    /** No nulo mientras la guía muestra una categoría distinta de la real (ver
     *  [previewCategoryChannels]) -- [channelAdapter] está mostrando ESTA lista, no [channels]. */
    private var previewChannels: List<PlayerChannelItem>? = null
    /** FIX (2026-09-16, "la lista de canales sigue siendo lenta al abrirse"): qué lista/selección
     *  tiene YA pintado [channelAdapter] -- ver [submitChannelList] y [showChannelPanel]. */
    private var lastSubmittedChannels: List<PlayerChannelItem>? = null
    private var lastSubmittedIndex: Int = Int.MIN_VALUE
    private var currentStats: StreamStats? = null
    private var audioTracks: List<AudioTrack> = emptyList()
    private var videoTracks: List<VideoTrack> = emptyList()
    private var subtitleTracks: List<SubtitleTrack> = emptyList()
    private var bufferPercent = 0f
    private var activeMenu: ActiveMenu = ActiveMenu.NONE

    /** Solo TV: la descripción larga solo se ve al cambiar de canal (INFO_ONLY); al abrir la barra
     * de controles queda minimizada. Ver [showChannelInfoHintTv] y [showBottomBar]. */
    private var descriptionMinimized = false
    /** Solo para [ActiveMenu.CHANNELS]/[ActiveMenu.PROGRAM_INFO], que ahora se pueden abrir tanto
     * desde la barra de controles (sus propios botones) como directamente desde "sin controles"
     * (D-pad IZQUIERDA/DERECHA). ATRÁS debe volver a la barra solo en el primer caso -- ver
     * [handleBack]. */
    private var secondaryPanelOpenedFromControls = false
    private var isRecording = false
    private var currentChannel: PlayerChannelItem? = null

    /** FIX (2026-09-16, "recarga de info del canal en la primera reproducción"): último contenido
     *  VISIBLE (logo/nombre/programa) ya pintado por [updateChannelInfo] -- ver KDoc de esa función. */
    private var lastRenderedChannelInfo: ChannelInfoSnapshot? = null

    private data class ChannelInfoSnapshot(
        val title: String,
        val logoUrl: String,
        val programName: String,
        val programTime: String,
        val description: String,
        val nextProgramTitle: String,
        val nextProgramTime: String,
    )
    private var isCatchupMode = false
    private var catchupDurationMs = 0L
    private var userSeeking = false

    /** Cambio de contenido de [animateCatchupProgramChange] aún sin ejecutar (ver ahí). */
    private var pendingProgramSwap: Runnable? = null
    private var osdVisibilityListener: ((Boolean) -> Unit)? = null
    private var lastOsdBottomVisible = osdBottom.isVisible
    private val osdVisibilityLayoutListener = android.view.ViewTreeObserver.OnGlobalLayoutListener {
        val visible = osdBottom.isVisible
        if (visible != lastOsdBottomVisible) {
            lastOsdBottomVisible = visible
            osdVisibilityListener?.invoke(visible)
        }
        reportOsdBottomObstruction()
    }

    private var reportedOsdObstructionPx = -1

    /**
     * Cuánto ocupa la barra de controles desde el borde inferior de la pantalla (0 si está oculta):
     * los avisos flotantes de abajo (autoapagado) se colocan justo encima mientras está abierta.
     */
    private fun reportOsdBottomObstruction(forceZero: Boolean = false) {
        val px = if (!forceZero && osdBottom.isShown && osdBottom.height > 0) {
            val location = IntArray(2)
            osdBottom.getLocationOnScreen(location)
            (osdBottom.rootView.height - location[1]).coerceAtLeast(0)
        } else {
            0
        }
        if (px == reportedOsdObstructionPx) return
        reportedOsdObstructionPx = px
        FloatingCardHost.setBottomObstruction(this, px)
    }

    private val catchupProgressRunnable = object : Runnable {
        override fun run() {
            if (!showsCatchupProgress()) return
            if (osdBottom.isVisible || portraitCompact) {
                updateCatchupSeekUi()
                callbacks.onCatchupProgressTick()
            }
            handler.postDelayed(this, CATCHUP_PROGRESS_UPDATE_MS)
        }
    }

    private fun showsCatchupProgress(): Boolean =
        callbacks.hasCatchupSeekWindow() || isCatchupMode

    /**
     * Reprograma el tick de catch-up solo si de verdad hace falta (en vez de reprogramarse él
     * mismo sin condición durante toda la sesión de reproducción en vivo). Se llama desde
     * [refreshCatchupUi], que ya es el punto donde se reconcilia si el catch-up está disponible.
     */
    private fun ensureCatchupProgressUpdates() {
        handler.removeCallbacks(catchupProgressRunnable)
        if (showsCatchupProgress()) {
            handler.post(catchupProgressRunnable)
        }
    }

    private enum class ActiveMenu {
        NONE,
        /** Solo TV: descripción del programa sin la barra de controles, se oculta sola
         * ([INFO_ONLY_HINT_MS]) salvo que el usuario pulse OK ([showBottomBar]) para pasar a
         * [BOTTOM]. Ver [showChannelInfoHintTv]. */
        INFO_ONLY,
        BOTTOM, CHANNELS, PROGRAM_INFO, SETTINGS, SLEEP_TIMER, AUDIO, VIDEO, SUBTITLES, ASPECT,
        AUDIO_DELAY, SUBTITLE_DELAY
    }

    /** Estados que presentan `trackMenu`/`trackMenuList` (ver [presentTrackMenu]). */
    private val trackMenuStates = setOf(
        ActiveMenu.SLEEP_TIMER, ActiveMenu.AUDIO, ActiveMenu.VIDEO, ActiveMenu.SUBTITLES, ActiveMenu.ASPECT
    )

    /**
     * Navegación D-pad con la barra abierta en un canal CON catch-up (solo TV). Mismo modelo que
     * [com.trama.trama.ui.player.osd.VodPlayerOverlay]:
     *  - PROGRESS: la barra de progreso está "seleccionada" — ◄ ► hacen seek / saltan de programa
     *    en el borde; ▼ pasa a CONTROLS.
     *  - CONTROLS: el foco está en los botones (prev/next programa, retroceder, pausa, avanzar,
     *    volver al directo, ajustes, grabar) — ◄ ► navegan botones; ▲ desde la fila superior
     *    vuelve a PROGRESS. El seek con ◄ ► queda suspendido.
     */
    private enum class NavZone { PROGRESS, CONTROLS }
    private var catchupNavZone = NavZone.PROGRESS

    // Seek de catch-up con debounce: ◄ ► actualizan la barra al instante y acumulan el objetivo
    // absoluto; el seek real (que reconstruye la URL y re-bufferiza) se lanza UNA vez cuando el
    // usuario deja de pulsar ~350 ms. Antes cada pulsación disparaba una recarga → los primeros
    // saltos iban más lentos que los siguientes.
    private var pendingCatchupSeekTargetMs = -1L
    private val commitCatchupSeekRunnable = Runnable {
        val target = pendingCatchupSeekTargetMs
        pendingCatchupSeekTargetMs = -1L
        if (target >= 0L) callbacks.onSeekTo(target)
    }

    init {
        liveBadge.isVisible = isLive
        btnRecord.isVisible = isLive
        btnRewind.isVisible = false
        btnForward.isVisible = false
        osdBottom.viewTreeObserver.addOnGlobalLayoutListener(osdVisibilityLayoutListener)

        // CAMBIO 1 completo: la configuración de channelList/trackMenuList/syncDelayUi (adapter,
        // layoutManager, listeners) ya NO vive aquí -- se movió a inflateChannelPanel()/
        // inflateTrackMenu()/el getter de syncDelayUi, para que tocarla no fuerce la inflación de
        // esos paneles en el arranque. Se ejecuta igual, una sola vez, pero en cuanto el panel se
        // infla de verdad por primera vez en vez de en la construcción de PlayerOverlay.

        scrim.setOnClickListener { hideAll() }

        btnRewind.setOnClickListener {
            if (callbacks.hasCatchupSeekWindow() || isCatchupMode) {
                val targetMs = relativeSeekTarget(-SEEK_STEP_MS)
                callbacks.onSeekRelative(-SEEK_STEP_MS)
                updateCatchupSeekUiFromTarget(targetMs)
            } else {
                Toast.makeText(root.context, R.string.player_catchup_unavailable, Toast.LENGTH_SHORT).show()
            }
            resetAutoHide()
        }
        btnForward.setOnClickListener {
            if (callbacks.hasCatchupSeekWindow() || isCatchupMode) {
                val targetMs = relativeSeekTarget(SEEK_STEP_MS)
                callbacks.onSeekRelative(SEEK_STEP_MS)
                updateCatchupSeekUiFromTarget(targetMs)
            } else {
                Toast.makeText(root.context, R.string.player_catchup_unavailable, Toast.LENGTH_SHORT).show()
            }
            resetAutoHide()
        }
        btnBackToLive.setOnClickListener {
            callbacks.onReturnToLive()
            resetAutoHide()
        }
        btnRestartProgram.setOnClickListener {
            callbacks.onRestartProgram()
            resetAutoHide()
        }

        catchupSeekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    catchupPosition.text = formatCatchupTime(progress.toLong())
                    catchupDuration.text = formatCatchupRemaining(progress.toLong(), resolveCatchupDurationMs())
                    updateCatchupActionButtons(progress.toLong())
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {
                userSeeking = true
                handler.removeCallbacks(hideRunnable)
            }

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                userSeeking = false
                callbacks.onSeekTo(seekBar?.progress?.toLong() ?: 0L)
                resetAutoHide()
            }
        })

        btnCatchupPrevProgram.setOnClickListener {
            stepCatchupProgram(-1)
            resetAutoHide()
        }
        btnCatchupNextProgram.setOnClickListener {
            stepCatchupProgram(1)
            resetAutoHide()
        }

        ensureCatchupProgressUpdates()
        btnPrev.setOnClickListener {
            callbacks.onZapChannel(-1)
            resetAutoHide()
        }
        btnNext.setOnClickListener {
            callbacks.onZapChannel(1)
            resetAutoHide()
        }
        btnPlayPause.setOnClickListener {
            callbacks.onPlayPauseToggle()
            resetAutoHide()
        }
        btnInfo.setOnClickListener { showProgramInfoPanel() }
        btnSubtitles.setOnClickListener { showSubtitleMenu() }
        btnSettings.setOnClickListener { showSettingsPanel() }
        btnRecord.setOnClickListener { toggleRecording() }
        btnChannelList.setOnClickListener { showChannelPanel() }
        // CAMBIO 1 completo: los listeners de settingsPanel se movieron a inflateSettingsPanel()
        // -- tocar `settingsPanel` aquí (en init{}) forzaría su inflación en el arranque.
    }

    fun onVideoAreaTapped() {
        toggleBottomBar()
    }

    fun handleBack(): Boolean {
        return when (activeMenu) {
            ActiveMenu.SUBTITLES, ActiveMenu.AUDIO, ActiveMenu.VIDEO, ActiveMenu.ASPECT,
            ActiveMenu.SLEEP_TIMER, ActiveMenu.AUDIO_DELAY, ActiveMenu.SUBTITLE_DELAY,
            ActiveMenu.SETTINGS -> {
                // Estos solo se abren desde dentro de la barra de controles (menú de Ajustes),
                // así que ATRÁS siempre vuelve a ella.
                restoreBottomBar()
                true
            }
            ActiveMenu.CHANNELS, ActiveMenu.PROGRAM_INFO -> {
                // Guía y descripción se pueden abrir tanto desde la barra de controles (sus
                // propios botones) como directamente desde "sin controles" (D-pad
                // IZQUIERDA/DERECHA). ATRÁS solo debe volver a la barra en el primer caso -- en
                // el segundo, debe cerrarse del todo (la barra+descripción completa solo se abre
                // pulsando OK, nunca con ATRÁS).
                if (secondaryPanelOpenedFromControls) {
                    restoreBottomBar()
                } else {
                    hideAll()
                }
                true
            }
            ActiveMenu.BOTTOM, ActiveMenu.INFO_ONLY -> {
                // INFO_ONLY: la descripción corta que aparece sola al abrir un canal. Cualquier
                // cosa que no sea pantalla despejada (NONE) debe cerrarse con ATRÁS antes de
                // dejar salir del canal -- sin este caso, ATRÁS no hacía nada aquí y se colaba
                // hasta el manejo de salida de la Activity con la descripción todavía en pantalla.
                hideAll()
                true
            }
            else -> false
        }
    }

    /** Título pendiente para [channelListSection] mientras el panel de canales todavía no se ha
     *  inflado (ver [setChannelListSection]) -- se aplica en [inflateChannelPanel] la primera vez
     *  que el panel se infla de verdad. */
    private var pendingChannelListSectionTitle: String? = null

    /**
     * BUGFIX (2026-09-16, auditoría "EPG/arranque no debe bloquear el reproductor"):
     * `PlayerActivity.loadAllZapChannels()`/`adoptDiskCachedZapCatalog()` llaman aquí en CADA
     * arranque en frío, aunque el usuario nunca llegue a abrir la guía de canales. Tocar
     * [channelListSection] forzaba la inflación completa del panel (ViewStub -> RecyclerView +
     * LayoutManager + adapter, ver [inflateChannelPanel]) en el hilo principal, justo en la ventana
     * en la que Media3 necesita ese mismo hilo para inicializar el decoder -- exactamente el mismo
     * mecanismo que ya se corrigió en [setChannels] (Cambio 3). Mientras el panel no se haya
     * mostrado ni una vez, esta función ya no toca ninguna vista: solo recuerda el título pedido,
     * que se aplica en cuanto el panel se infla de verdad (al abrirlo o al llamar de nuevo con el
     * panel ya visible). Mismo resultado final, solo cambia CUÁNDO se paga el coste de inflar.
     */
    fun setChannelListSection(title: String?) {
        pendingChannelListSectionTitle = title
        if (!isChannelPanelInflated()) return
        applyChannelListSectionTitle(title)
    }

    private fun applyChannelListSectionTitle(title: String?) {
        if (title.isNullOrBlank()) {
            channelListSection.isVisible = false
        } else {
            channelListSection.isVisible = true
            channelListSection.text = title
        }
    }

    fun setChannelCategoryLabel(label: String) {
        channelCategoryLabel.text = label
    }

    /**
     * Canales bloqueados por control parental (ver PlayerChannelAdapter.setParentalBlockedChannelKeys):
     * la guía pinta un candado en su fila, igual que la guía TV. No infla el panel: el adapter
     * guarda el conjunto y lo aplica en el bind de cada fila cuando la guía se abra.
     */
    fun setParentalBlockedChannelKeys(keys: Set<String>) {
        channelAdapter.setParentalBlockedChannelKeys(keys)
    }

    /**
     * Tras un cambio de lista mostrada (nuevo scope real vía [setChannels], o categoría
     * previsualizada vía [previewCategoryChannels]), el adapter ya tiene el contenido nuevo pero
     * no se movió el scroll ni el foco -- con `notifyDataSetChanged()` y
     * `preserveFocusAfterLayout`, RecyclerView intentaría mantener el foco en la MISMA POSICIÓN de
     * adapter de antes, que en la lista nueva es un canal completamente distinto. Esto fuerza
     * scroll arriba + foco en [index] (la fila resaltada como "actual", o 0 si el canal en curso
     * no pertenece a esta lista) para que la navegación D-pad parta de un sitio predecible.
     *
     * BUGFIX (2026-09-16, auditoría "EPG/arranque no debe bloquear el reproductor"): se llama
     * desde `loadAllZapChannels()`/`extendSeedForward()` en CADA arranque en frío, aunque el
     * usuario nunca abra la guía -- tocar [channelList] forzaba la misma inflación completa del
     * panel que [setChannelListSection] (ver ese comentario). Si el panel nunca se ha mostrado,
     * no hay nada que desplazar ni enfocar todavía: `showChannelPanel()` ya hace su propio
     * scroll+foco a `currentChannelIndex` ([focusChannelListSelection]) en cuanto el usuario lo
     * abre de verdad, y `currentChannelIndex` ya queda al día vía [setChannels] se haya mostrado
     * el panel o no -- ningún comportamiento se pierde, solo se deja de pagar el coste mientras
     * nadie mira la guía.
     */
    fun focusChannelList(index: Int) {
        if (!isChannelPanelInflated()) return
        if (!isTelevision) {
            // Móvil: sin foco que mover, pero al cambiar de categoría con las flechas táctiles la
            // lista nueva no debe quedarse en el desplazamiento de la anterior. Solo si la guía
            // está a la vista: si está cerrada, showChannelPanel() ya recoloca al abrirla (y así
            // las llamadas de arranque siguen sin coste, ver BUGFIX de arriba).
            if (channelPanelRoot?.isVisible == true) scrollChannelListForTouch(index)
            return
        }
        val target = index.coerceAtLeast(0)
        channelList.scrollToPosition(target)
        requestGuideRowFocus(channelList, target)
    }

    /**
     * Sustituye el scope REAL de zapeo (carga inicial, extendSeedForward, loadAllZapChannels, o
     * una categoría de la guía que el usuario ha CONFIRMADO reproduciendo un canal de ella -- ver
     * PlayerActivity.onChannelSelected). Nunca se llama solo por HOJEAR categorías con
     * izquierda/derecha sin seleccionar nada: para eso está [previewCategoryChannels], que no
     * toca esta lista.
     *
     * [currentIndex] puede llegar en -1 (scope que no incluye el canal que se está reproduciendo
     * ahora mismo) -- se reenvía tal cual al adapter (soporta -1 = ninguna fila resaltada), pero
     * el propio [currentChannelIndex] de este overlay (usado para foco/scroll, no para resaltado)
     * se mantiene siempre en un valor válido.
     *
     * CAMBIO 3 (auditoría "atasco en frío", 2026-09-15): mientras el panel de canales está oculto
     * (GONE, sin ViewHolders creados: carga inicial en frío, extendSeedForward en segundo plano),
     * no hace falta pagar el notifyDataSetChanged() de channelAdapter.submit() aquí -- nada en
     * pantalla lo necesita todavía. showChannelPanel() YA hace un
     * `channelAdapter.submit(channels, currentChannelIndex)` incondicional cada vez que el panel
     * se abre, así que ese es el único punto que de verdad necesita el adapter actualizado; este
     * método solo se salta el submit cuando sería trabajo tirado. Contenido/orden/canal
     * seleccionado siguen viviendo en `this.channels`/`currentChannelIndex` exactamente igual que
     * antes -- lo único que cambia es CUÁNDO se refleja en el RecyclerView.
     */
    /** Único punto que llama a [PlayerChannelAdapter.submit] (`notifyDataSetChanged()`) -- registra
     *  qué lista/selección queda YA pintada en el adapter, para que [showChannelPanel] pueda
     *  saltarse un submit redundante si el usuario cierra y reabre la guía sin que nada cambie. */
    private fun submitChannelList(items: List<PlayerChannelItem>, selectedIndex: Int) {
        channelAdapter.submit(items, selectedIndex)
        // Contenido nuevo: la última posición enfocada ya no se refiere a esta lista. Quien llame
        // después a focusChannelList()/focusChannelListSelection() la fija de nuevo.
        guideFocusPosition = -1
        lastSubmittedChannels = items
        lastSubmittedIndex = selectedIndex
    }

    /**
     * Devuelve `false` SOLO cuando la guía está a la vista y [channels] resultó ser la misma lista
     * de canales que ya se estaba mostrando (mismo orden): en ese caso las filas se actualizan en
     * su sitio y quien llama NO debe recolocar foco/scroll ([focusChannelList]) -- el usuario
     * puede estar ya navegando por ella. En cualquier otro caso devuelve `true`, igual que antes.
     */
    fun setChannels(channels: List<PlayerChannelItem>, currentIndex: Int): Boolean {
        val wasShowingRealScope = previewChannels == null
        this.channels = channels
        previewChannels = null
        currentChannelIndex = currentIndex.coerceIn(0, (channels.size - 1).coerceAtLeast(0))
        var listReplaced = true
        // isChannelPanelInflated() primero: si el panel nunca se ha mostrado, ni siquiera se
        // comprueba `channelPanel.isVisible` -- eso ya forzaría su inflación (CAMBIO 1 completo).
        if (isChannelPanelInflated() && channelPanel.isVisible) {
            if (wasShowingRealScope && channelAdapter.hasSameOrder(channels)) {
                channelAdapter.submitSameOrder(channels, currentChannelIndex)
                lastSubmittedChannels = channels
                lastSubmittedIndex = currentChannelIndex
                listReplaced = false
            } else {
                // Único sitio (con el panel YA abierto) donde de verdad cambia el CONTENIDO de la
                // lista visible -- por eso es el único caso que necesita el submit() completo aquí.
                submitChannelList(channels, currentChannelIndex)
            }
        }
        btnPrev.isEnabled = channels.size > 1
        btnNext.isEnabled = channels.size > 1
        btnChannelList.isVisible = channels.size > 1
        return listReplaced
    }

    /**
     * BUGFIX (2026-09-16, "el foco se bloquea navegando la guía"): [PlayerActivity.extendSeedForward]
     * llamaba a [setChannels] para añadir la página siguiente de canales al llegar al final de la
     * lista cargada -- eso pasa por `channelAdapter.submit()`
     * ([PlayerChannelAdapter.submit], `notifyDataSetChanged()`), que el propio adapter ya advierte
     * en su KDoc que destruye la identidad de TODOS los ViewHolders. Si el usuario está navegando
     * con D-pad justo cuando eso ocurre (el caso típico: llegar al final de la guía es EXACTAMENTE
     * cuando se dispara la carga de la página siguiente), la fila que tenía el foco se sustituye
     * por una nueva y el D-pad se queda sin ningún sitio del que partir -- deja de responder hasta
     * cerrar y reabrir la guía (que vuelve a hacer un `submit()` completo y por eso "arregla" el
     * síntoma).
     *
     * Esto solo AÑADE canales al final (mismo caso que
     * [com.trama.trama.ui.androidtv.adapter.TvChannelRowAdapter.appendItems] en la Home): usa
     * `notifyItemRangeInserted()`, que no toca ninguna fila existente ni su ViewHolder -- el foco
     * que el usuario tuviera puesto se queda exactamente donde estaba.
     */
    fun appendChannels(newItems: List<PlayerChannelItem>) {
        if (newItems.isEmpty()) return
        channels = channels + newItems
        channelAdapter.appendItems(newItems)
        // El adapter ya refleja este contenido (appendItems, sin notifyDataSetChanged) -- si no se
        // actualizara este registro, la próxima apertura del panel (showChannelPanel) vería
        // `channels !== lastSubmittedChannels` (referencia nueva por la concatenación) y forzaría un
        // submit() completo redundante encima del appendItems que ya hizo el trabajo.
        lastSubmittedChannels = channels
        btnPrev.isEnabled = channels.size > 1
        btnNext.isEnabled = channels.size > 1
        btnChannelList.isVisible = channels.size > 1
    }

    /**
     * Muestra [items] (canales de una categoría que el usuario está HOJEANDO con izquierda/derecha,
     * ver PlayerActivity.previewGuideCategory) SIN tocar [channels] -- el scope real de zapeo y
     * "qué canal se está reproduciendo" ([getCurrentChannel]) no cambian solo por mirar una
     * categoría distinta. [highlightIndex] marca como "actual" la fila cuyo canal coincide con el
     * que de verdad se está reproduciendo (-1 si esta categoría no lo incluye).
     */
    fun previewCategoryChannels(items: List<PlayerChannelItem>, highlightIndex: Int) {
        previewChannels = items
        submitChannelList(items, highlightIndex)
    }

    /** Igual que [updateChannelRange] pero sobre [previewChannels] -- para el enriquecido EPG
     *  incremental de una categoría en previsualización (ver PlayerActivity.previewEnrichRange). */
    fun updatePreviewRange(startIndex: Int, updatedItems: List<PlayerChannelItem>) {
        val preview = previewChannels ?: return
        if (updatedItems.isEmpty() || startIndex !in preview.indices) return
        val count = minOf(updatedItems.size, preview.size - startIndex)
        val merged = preview.toMutableList().apply {
            for (i in 0 until count) this[startIndex + i] = updatedItems[i]
        }
        previewChannels = merged
        val focusedPosition = channelList.focusedChild
            ?.let { channelList.getChildAdapterPosition(it) }
            ?.takeIf { it != RecyclerView.NO_POSITION }
        channelAdapter.updateRange(startIndex, updatedItems.take(count))
        if (focusedPosition != null && channelList.focusedChild == null) {
            requestGuideRowFocus(channelList, focusedPosition)
        }
    }

    /**
     * Descarta la previsualización de categoría (si había alguna) y vuelve a mostrar [channels] --
     * el usuario ha hojeado hacia atrás hasta la categoría real, o va a cerrar/reabrir la guía sin
     * haber confirmado nada. No repite ningún trabajo: [channels] ya tiene todo lo que hacía falta.
     */
    fun clearPreview() {
        if (previewChannels == null) return
        previewChannels = null
        submitChannelList(channels, currentChannelIndex)
        focusChannelList(currentChannelIndex)
    }

    fun notifyChannelIndexChanged(index: Int) {
        if (channels.isEmpty()) return
        currentChannelIndex = index.coerceIn(0, channels.lastIndex)
        // setSelected en vez de submit(): el contenido de la lista no cambia aquí, solo cuál fila
        // está marcada como actual -- un submit()/notifyDataSetChanged completo en cada zap podía
        // tirar el foco de D-pad si el usuario tenía la guía abierta mientras zapeaba (ver
        // PlayerChannelAdapter.updateItem para el mismo problema con el EPG en segundo plano).
        channelAdapter.setSelected(currentChannelIndex)
    }

    fun updateChannelAt(index: Int, channel: PlayerChannelItem) {
        if (index !in channels.indices) return
        channels = channels.toMutableList().apply { this[index] = channel }
        if (index == currentChannelIndex) {
            updateChannelInfo(channel)
        }
        // Si hay una categoría en previsualización, el adapter está mostrando [previewChannels],
        // NO [channels] -- este enriquecido (el del canal EN REPRODUCCIÓN, que sigue corriendo en
        // segundo plano pase lo que pase en la guía, ver PlayerLiveProgramRefresher) es sobre
        // [channels], así que aquí solo se deja al día el DATO; tocar el adapter ahora mismo
        // pisaría con contenido de [channels] una fila que en pantalla pertenece a otra categoría.
        // [setChannels]/[clearPreview] ya recogen [channels] tal cual la próxima vez que se
        // muestre de verdad.
        if (previewChannels != null) return
        // Ver PlayerChannelAdapter.updateItem: un submit() completo aquí reconstruye toda la
        // lista y, en TV, podía tirar el foco de D-pad que el usuario tuviera puesto en la guía
        // -- este método se llama a menudo en segundo plano (EPG enriquecido, fin de programa),
        // sin relación con que la guía esté abierta o no.
        channelAdapter.updateItem(index, channel)
    }

    /**
     * Igual que [updateChannelAt] pero para todo el rango enriquecido de una guía de golpe (ver
     * PlayerActivity.enrichChannelsEpgRange) -- un único `notifyItemRangeChanged` en vez de una
     * llamada a [updateChannelAt] por fila, que era lo que esparcía la aparición de los canales a
     * lo largo de varios frames en vez de mostrar el lote entero de una vez.
     */
    fun updateChannelRange(startIndex: Int, updatedItems: List<PlayerChannelItem>) {
        if (updatedItems.isEmpty() || startIndex !in channels.indices) return
        val count = minOf(updatedItems.size, channels.size - startIndex)
        channels = channels.toMutableList().apply {
            for (i in 0 until count) this[startIndex + i] = updatedItems[i]
        }
        val currentInRange = currentChannelIndex in startIndex until (startIndex + count)
        if (currentInRange) {
            updateChannelInfo(channels[currentChannelIndex])
        }
        // Ver el mismo comentario en updateChannelAt(): con una categoría en previsualización el
        // adapter no está mostrando [channels], así que aquí solo se actualiza el dato.
        if (previewChannels != null) return
        // Qué fila tenía el foco de D-pad ANTES de re-bindear el rango: notifyItemRangeChanged()
        // (dentro de updateRange) puede perder el foco a mitad de un desplazamiento en curso --
        // carrera conocida entre el aviso del adapter y el focusSearch del framework en TV, ver
        // también channelList.preserveFocusAfterLayout en init{}. Si tras el update la lista se
        // queda sin foco, el usuario se quedaba "atascado": las siguientes pulsadas de D-pad no
        // movían nada porque no había desde dónde partir la búsqueda de foco.
        val focusedPosition = channelList.focusedChild
            ?.let { channelList.getChildAdapterPosition(it) }
            ?.takeIf { it != RecyclerView.NO_POSITION }
        channelAdapter.updateRange(startIndex, updatedItems.take(count))
        if (focusedPosition != null && channelList.focusedChild == null) {
            requestGuideRowFocus(channelList, focusedPosition)
        }
    }

    fun setCatchupMode(active: Boolean, durationMs: Long = 0L) {
        isCatchupMode = active
        catchupDurationMs = durationMs.coerceAtLeast(0L)
        refreshCatchupUi()
    }

    fun animateCatchupProgramChange(direction: Int, onContentSwap: Runnable? = null) {
        if (direction == 0) {
            onContentSwap?.run()
            return
        }
        val slidePx = root.resources.displayMetrics.density * 30f
        val halfMs = CATCHUP_PROGRAM_SLIDE_MS / 2L

        fun animateEnter(view: View, slideScale: Float) {
            view.translationX = -slidePx * direction * slideScale
            view.alpha = 0.45f
            view.animate()
                .translationX(0f)
                .alpha(1f)
                .setDuration(halfMs)
                .setInterpolator(DecelerateInterpolator(1.4f))
                .start()
        }

        // Un cambio de programa encadenado cancela la animación anterior, y cancelar NO ejecuta su
        // withEndAction: el cambio de contenido pendiente (botones anterior/siguiente, estado de la
        // barra) se perdía y esos botones quedaban con el estado viejo hasta reabrir el OSD. Se
        // ejecuta aquí el pendiente antes de cancelar y se dejan las vistas en su sitio.
        pendingProgramSwap?.run()
        pendingProgramSwap = null
        programInfoBlock.animate().cancel()
        catchupProgressSection.animate().cancel()
        programInfoBlock.translationX = 0f
        programInfoBlock.alpha = 1f
        catchupProgressSection.translationX = 0f
        catchupProgressSection.alpha = 1f

        var contentSwapped = false
        fun swapContentOnce() {
            if (contentSwapped) return
            contentSwapped = true
            pendingProgramSwap = null
            onContentSwap?.run()
        }
        pendingProgramSwap = Runnable { swapContentOnce() }

        programInfoBlock.animate()
            .translationX(slidePx * direction)
            .alpha(0f)
            .setDuration(halfMs)
            .setInterpolator(AccelerateInterpolator(1.15f))
            .withEndAction {
                swapContentOnce()
                animateEnter(programInfoBlock, 1f)
            }
            .start()

        catchupProgressSection.animate()
            .translationX(slidePx * direction * 0.35f)
            .alpha(0.25f)
            .setDuration(halfMs)
            .setInterpolator(AccelerateInterpolator(1.15f))
            .withEndAction {
                animateEnter(catchupProgressSection, 0.35f)
            }
            .start()
    }

    fun updateCatchupProgramSeekState(state: CatchupProgramSeekState) {
        catchupSeekBar.syncProgramState(
            positionMs = state.positionMs,
            durationMs = state.durationMs
        )
        catchupPosition.text = formatCatchupTime(state.positionMs)
        catchupDuration.text = formatCatchupRemaining(state.positionMs, state.durationMs)
        updateCatchupProgramNavButtons(state)
    }

    fun updateCatchupProgramNavButtons(state: CatchupProgramSeekState?) {
        val showNav = callbacks.usesProgramScopedCatchupSeek()
        btnCatchupPrevProgram.isVisible = showNav && state?.hasPrevious == true
        btnCatchupNextProgram.isVisible = showNav && state?.hasNext == true
    }

    private fun stepCatchupProgram(direction: Int): Boolean {
        if (!callbacks.usesProgramScopedCatchupSeek() || !callbacks.canCatchupProgramStep(direction)) {
            return false
        }
        // Un seek relativo (◄ ►) pendiente apuntaba al programa que se deja: confirmarlo después
        // movería el programa nuevo a una posición que no es suya, y mientras estaba pendiente
        // updateCatchupSeekUi() no refrescaba los botones.
        handler.removeCallbacks(commitCatchupSeekRunnable)
        pendingCatchupSeekTargetMs = -1L
        val changed = callbacks.onCatchupProgramStep(direction)
        if (changed) {
            catchupSeekBar.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
            callbacks.getCatchupProgramSeekState()?.let(::updateCatchupProgramSeekState)
        }
        return changed
    }

    /**
     * ◄ ► en un canal con catch-up, SOLO con la barra abierta y la barra de progreso seleccionada
     * (zona PROGRESS, en verde): seek relativo de 10 s (con debounce); al llegar al borde (inicio
     * con ◄, final con ►) salta al programa contiguo si existe. Es el control principal de
     * timeshift en TV. Con la interfaz cerrada ◄ ► conservan su función de siempre (lista de
     * canales / descripción); para desplazarse: OK abre la barra, que en catch-up entra ya en
     * zona PROGRESS ([showBottomBar]).
     */
    private fun catchupDpadSeek(direction: Int): Boolean {
        val durationMs = resolveCatchupDurationMs()
        val base = if (pendingCatchupSeekTargetMs >= 0L) pendingCatchupSeekTargetMs
        else callbacks.getPositionMs().coerceAtLeast(0L)
        val atStart = base <= CATCHUP_EDGE_TOLERANCE_MS
        val atEnd = durationMs > 0L && base >= durationMs - CATCHUP_EDGE_TOLERANCE_MS
        val hitEdge = (direction < 0 && atStart) || (direction > 0 && atEnd)

        if (callbacks.usesProgramScopedCatchupSeek() && hitEdge && callbacks.canCatchupProgramStep(direction)) {
            handler.removeCallbacks(commitCatchupSeekRunnable)
            pendingCatchupSeekTargetMs = -1L
            stepCatchupProgram(direction)
        } else {
            val step = if (direction < 0) -SEEK_STEP_MS else SEEK_STEP_MS
            pendingCatchupSeekTargetMs = (base + step)
                .coerceIn(0L, if (durationMs > 0L) durationMs else Long.MAX_VALUE)
            updateCatchupSeekUiFromTarget(pendingCatchupSeekTargetMs)
            handler.removeCallbacks(commitCatchupSeekRunnable)
            handler.postDelayed(commitCatchupSeekRunnable, CATCHUP_SEEK_DEBOUNCE_MS)
        }
        if (activeMenu == ActiveMenu.NONE ||
            activeMenu == ActiveMenu.INFO_ONLY ||
            activeMenu == ActiveMenu.PROGRAM_INFO
        ) {
            showBottomBar() // abre en zona PROGRESS
        }
        resetAutoHide()
        return true
    }

    private fun enterCatchupProgressZone() {
        catchupNavZone = NavZone.PROGRESS
        catchupSeekBar.isFocusable = true
        setCatchupSeekBarSelected(true)
        catchupSeekBar.post {
            if (catchupNavZone == NavZone.PROGRESS && activeMenu == ActiveMenu.BOTTOM) {
                catchupSeekBar.requestFocus()
            }
        }
        resetAutoHide()
    }

    private fun enterCatchupControlsZone() {
        catchupNavZone = NavZone.CONTROLS
        // Que la navegación de botones no aterrice en la SeekBar (queda entre prev/next programa).
        catchupSeekBar.isFocusable = false
        setCatchupSeekBarSelected(false)
        val target = when {
            btnCatchupNextProgram.isVisible -> btnCatchupNextProgram
            btnCatchupPrevProgram.isVisible -> btnCatchupPrevProgram
            btnRewind.isVisible -> btnRewind
            else -> btnPlayPause
        }
        target.post {
            if (catchupNavZone == NavZone.CONTROLS && activeMenu == ActiveMenu.BOTTOM) target.requestFocus()
        }
        resetAutoHide()
    }

    /**
     * Señal visual de "barra de progreso seleccionada" (zona PROGRESS): color de acento + opacidad
     * plena; atenuada en la zona CONTROLS. NO se escala (deformaba el círculo del thumb).
     */
    private fun setCatchupSeekBarSelected(selected: Boolean) {
        if (catchupSeekBar.tag == "modernBar") {
            // Diseño de TV: la barra ya es verde con tirador blanco; solo se atenúa.
            catchupSeekBar.alpha = 1f
            catchupSeekBar.isSelected = selected
            return
        }
        val color = root.context.getColor(if (selected) R.color.clr_primary else R.color.text_secondary)
        val tint = android.content.res.ColorStateList.valueOf(color)
        catchupSeekBar.progressTintList = tint
        catchupSeekBar.thumbTintList = tint
        catchupSeekBar.alpha = 1f
    }

    /** `true` si el foco está en la fila superior de controles de catch-up → ▲ vuelve a la barra. */
    private fun isAtTopOfBottomControls(): Boolean {
        val focused = osdBottom.findFocus() ?: return true
        val up = focused.focusSearch(View.FOCUS_UP) ?: return true
        var p: android.view.ViewParent? = up.parent
        while (p != null) {
            if (p === osdBottom) return false
            p = p.parent
        }
        return true
    }

    /** DPAD arriba/abajo con la barra completa abierta ([ActiveMenu.BOTTOM]). En un canal con
     * catch-up (opciones bajo demanda) navega entre programas — ahí ya hay botones dedicados a
     * eso ([btnCatchupPrevProgram]/[btnCatchupNextProgram]) y cambiar de canal a la vez sería
     * confuso. En un canal normal, cambia de canal igual que con la barra oculta. */
    private fun handleBottomBarVerticalZap(delta: Int): Boolean {
        if (showsCatchupProgress()) {
            stepCatchupProgram(delta)
        } else if (channels.size > 1) {
            callbacks.onZapChannel(delta)
        }
        resetAutoHide()
        return true
    }

    fun refreshCatchupUi() {
        val showProgress = showsCatchupProgress()
        // DIAGNÓSTICO TEMPORAL (barra de progreso de catch-up ausente con Media3).
        com.trama.trama.core.util.TramaLog.d(
            "OSD_CATCHUP",
            "refreshCatchupUi: showProgress=$showProgress isCatchupMode=$isCatchupMode " +
                "hasCatchupSeekWindow=${callbacks.hasCatchupSeekWindow()} catchupDurationMs=$catchupDurationMs " +
                "resolveCatchupDurationMs=${resolveCatchupDurationMs()} callbacksDuration=${callbacks.getDurationMs()} " +
                "callbacksPosition=${callbacks.getPositionMs()} sectionVisibleWas=${catchupProgressSection.isVisible}"
        )
        catchupProgressSection.isVisible = showProgress
        updateCatchupActionButtons()
        updateLiveBadge()
        updateCatchupControls(currentChannel)
        if (showProgress) {
            updateCatchupSeekUi()
        } else {
            updateCatchupProgramNavButtons(null)
        }
        ensureCatchupProgressUpdates()
    }

    /** « | 4h 20m» tras el horario; solo en el diseño de TV (el de móvil no tiene el icono de reloj). */
    private fun programDurationSuffix(channel: PlayerChannelItem): String {
        if (programTime.compoundDrawablesRelative[0] == null) return ""
        val ms = channel.currentProgramEndEpochMs - channel.currentProgramStartEpochMs
        if (channel.currentProgramStartEpochMs <= 0L || ms <= 0L) return ""
        val totalMin = (ms / 60_000L).toInt()
        val h = totalMin / 60
        val m = totalMin % 60
        return "  |  " + if (h > 0) "${h}h ${m.toString().padStart(2, '0')}m" else "${m}m"
    }

    fun updateLiveBadge() {
        if (!isLive) {
            liveBadge.isVisible = false
            return
        }
        liveBadge.isVisible = true
        if (isCatchupMode) {
            liveBadge.setBackgroundResource(R.drawable.bg_player_catchup_badge)
            liveBadge.text = root.context.getString(R.string.player_catchup_badge)
            liveBadge.setTextColor(root.context.getColor(R.color.text_muted))
        } else {
            liveBadge.setBackgroundResource(R.drawable.bg_player_live_badge)
            liveBadge.text = root.context.getString(R.string.player_live_badge)
            liveBadge.setTextColor(root.context.getColor(R.color.player_osd_title))
        }
    }

    /**
     * FIX (2026-09-16, "recarga de info del canal en la primera reproducción"): en el arranque de
     * un canal esta función se llama varias veces seguidas con contenido VISIBLE idéntico -- semilla
     * inicial -> `enrichChannelEpg` resolviendo el mismo programa vigente -> catálogo completo de
     * zapeo re-resolviendo el mismo canal (índice distinto, mismo canal) -- cada llamada volvía a
     * cargar el logo (Glide) y refijar los mismos textos, lo que se percibe como un
     * parpadeo/recarga de la info del canal justo al empezar a reproducir. Si el contenido visible
     * (logo/nombre/programa) es idéntico al último ya pintado, se salta ÚNICAMENTE ese rebind;
     * `updateCatchupControls`/`refreshCatchupUi`/`updateClock` siguen ejecutándose siempre porque
     * dependen de la posición de reproducción y el reloj, no del contenido del canal, así que
     * ninguna actualización funcionalmente necesaria desaparece.
     */
    fun updateChannelInfo(channel: PlayerChannelItem, program: String? = null) {
        currentChannel = channel
        val programName = program?.takeIf { it.isNotBlank() } ?: channel.programTitle
        val description = channel.programDescription.trim()
        val snapshot = ChannelInfoSnapshot(
            title = channel.title,
            logoUrl = channel.logoUrl,
            programName = programName,
            programTime = channel.programTime,
            description = description,
            nextProgramTitle = channel.nextProgramTitle,
            nextProgramTime = channel.nextProgramTime,
        )
        if (snapshot != lastRenderedChannelInfo) {
            lastRenderedChannelInfo = snapshot
            bindChannelLogo(channel.logoUrl)
            channelName.text = channel.title.uppercase(Locale.getDefault())

            if (programName.isNotBlank()) {
                programTitle.text = programName
                programTitle.isVisible = true
            } else {
                programTitle.text = root.context.getString(R.string.player_no_program_info)
                programTitle.isVisible = true
            }

            if (channel.programTime.isNotBlank()) {
                programTime.text = channel.programTime.replace("-", "–") + programDurationSuffix(channel)
                programTime.isVisible = true
            } else {
                programTime.isVisible = false
            }

            if (description.isNotBlank()) {
                programDescriptionPreview.text = description
                programDescriptionPreview.isVisible = !(isTelevision && descriptionMinimized)
            } else {
                programDescriptionPreview.isVisible = false
            }

            val hasNext = channel.nextProgramTitle.isNotBlank()
            nextProgramContainer.isVisible = hasNext
            if (hasNext) {
                nextProgramTime.text = channel.nextProgramTime.ifBlank { "" }
                nextProgramTime.isVisible = channel.nextProgramTime.isNotBlank()
                nextProgramTitle.text = channel.nextProgramTitle
            }
        }

        updateCatchupControls(channel)
        refreshCatchupUi()
        updateClock()

        onChannelInfoBound?.invoke(
            channel.title,
            programTitle.text.toString(),
            if (programTime.isVisible) programTime.text.toString() else "",
            description
        )

        if (activeMenu == ActiveMenu.PROGRAM_INFO) {
            bindProgramInfoPanel(channel)
        }
    }

    private fun bindChannelLogo(logoUrl: String) {
        channelLogo.isVisible = true
        if (logoUrl.isNotBlank()) {
            Glide.with(channelLogo)
                .load(logoUrl)
                .apply(
                    RequestOptions()
                        .fitCenter()
                        .error(R.drawable.image_not_found)
                )
                .into(channelLogo)
        } else {
            // Cancela la carga del canal anterior (zapeo rápido): si no, llega tarde y pisa el marcador.
            Glide.with(channelLogo).clear(channelLogo)
            channelLogo.setImageResource(R.drawable.image_not_found)
        }
    }

    fun updateStats(stats: StreamStats) {
        currentStats = stats
    }

    fun updateTracks(
        audio: List<AudioTrack>,
        subtitles: List<SubtitleTrack>,
        video: List<VideoTrack> = videoTracks
    ) {
        audioTracks = audio
        subtitleTracks = subtitles
        videoTracks = video
        onTracksUpdated?.invoke()
    }

    /** Las pistas llegan cuando el motor las detecta (a veces segundos después de abrir el canal): la hoja de subtítulos del modo vertical se refresca con ellas. */
    var onTracksUpdated: (() -> Unit)? = null

    private val catchupSectionHome: ViewGroup = catchupProgressSection.parent as ViewGroup
    private val catchupSectionHomeIndex: Int = catchupSectionHome.indexOfChild(catchupProgressSection)
    private val catchupSectionPadding = intArrayOf(
        catchupProgressSection.paddingLeft, catchupProgressSection.paddingTop,
        catchupProgressSection.paddingRight, catchupProgressSection.paddingBottom
    )

    /**
     * Modo vertical: la barra de progreso de catch-up (con sus botones anterior/siguiente programa y
     * los tiempos) pasa a vivir en el panel gris. Es LA MISMA vista, así que toda su lógica (arrastre,
     * saltos de programa, actualización) se comparte tal cual. Con `null` vuelve a la barra clásica.
     */
    fun hostCatchupProgress(host: ViewGroup?) {
        val section = catchupProgressSection
        val target = host ?: catchupSectionHome
        if (section.parent === target) return
        (section.parent as? ViewGroup)?.removeView(section)
        if (host != null) {
            section.setPadding(0, 0, 0, 0)
            host.addView(section)
        } else {
            section.setPadding(
                catchupSectionPadding[0], catchupSectionPadding[1],
                catchupSectionPadding[2], catchupSectionPadding[3]
            )
            catchupSectionHome.addView(section, catchupSectionHomeIndex.coerceAtMost(catchupSectionHome.childCount))
        }
    }

    fun updateBuffering(percent: Float) {
        bufferPercent = percent
    }

    fun updatePlaybackState(state: PlaybackState) {
        updatePlayPauseIcon(
            state == PlaybackState.PLAYING || state == PlaybackState.BUFFERING
        )
    }

    fun showZapHint(channelTitle: String) {
        zapHint.text = channelTitle
        zapHint.visibility = View.VISIBLE
        zapHint.startAnimation(
            android.view.animation.AnimationUtils.loadAnimation(
                root.context,
                R.anim.player_osd_fade_in
            )
        )
        handler.removeCallbacks(hideZapRunnable)
        handler.postDelayed(hideZapRunnable, ZAP_HINT_MS)
    }

    /**
     * Solo TV. "Versión 1" de la interfaz: la descripción del programa (igual contenido que
     * [updateChannelInfo], ya actualizado por el llamador) sin la barra de controles debajo —
     * se oculta sola tras [INFO_ONLY_HINT_MS] salvo que el usuario pulse OK, que la sustituye
     * por la "versión 2" (barra completa, [showBottomBar]). No hace nada si ya hay una barra o
     * un panel abierto (p. ej. el usuario zapea desde la barra completa ya abierta): en ese caso
     * el contenido ya se actualizó vía [updateChannelInfo] y el estado actual no debe alterarse.
     */
    fun showChannelInfoHintTv() {
        if (!isLive) return
        if (activeMenu != ActiveMenu.NONE && activeMenu != ActiveMenu.INFO_ONLY &&
            activeMenu != ActiveMenu.BOTTOM
        ) return
        // Cambio de canal con la barra de controles abierta (zapeo rápido): vuelve a la descripción
        // completa del canal nuevo, sin la barra ni su scrim.
        if (activeMenu == ActiveMenu.BOTTOM) scrim.isVisible = false
        activeMenu = ActiveMenu.INFO_ONLY
        descriptionMinimized = false
        programDescriptionPreview.isVisible = programDescriptionPreview.text.isNotBlank()
        setInfoOnlyBottomMargin(true)
        osdControlsSection.isVisible = false
        osdInfoSection.isVisible = !portraitCompact
        osdBottom.isVisible = true
        osdBottom.bringToFront()
        updateClock()
        handler.removeCallbacks(hideRunnable)
        handler.postDelayed(hideRunnable, INFO_ONLY_HINT_MS)
    }

    /** Solo TV: margen inferior extra bajo la descripción que sale al abrir un canal (sin barra
     * de controles). Con la barra abierta no se aplica, para no alterar esa interfaz. */
    private fun setInfoOnlyBottomMargin(enabled: Boolean) {
        if (!isTelevision) return
        val lp = osdInfoSection.layoutParams as? ViewGroup.MarginLayoutParams ?: return
        val target = if (enabled) {
            (INFO_ONLY_BOTTOM_MARGIN_DP * root.resources.displayMetrics.density).toInt()
        } else 0
        if (lp.bottomMargin != target) {
            lp.bottomMargin = target
            osdInfoSection.layoutParams = lp
        }
    }

    /** DPAD UP/DOWN/LEFT del zapeo por mando: válido tanto sin nada abierto como con la "versión
     * 1" de solo descripción ([ActiveMenu.INFO_ONLY]) — en ambos casos el usuario sigue pudiendo
     * seguir navegando canales sin tener que pasar antes por la barra completa. Incluye también
     * [ActiveMenu.PROGRAM_INFO] (descripción abierta con DERECHA/Info): sigue siendo "sin barra
     * de controles", así que arriba/abajo siguen zapeando -- SALVO cuando la descripción no cabe
     * en el panel: entonces ↑/↓ se dedican a desplazarla (ver [infoPanelNeedsScroll]), que en TV es
     * la única forma de leerla entera (no hay toque ni barra manejable con el mando). */
    private fun isZapKeyEligible(): Boolean =
        activeMenu == ActiveMenu.NONE ||
            activeMenu == ActiveMenu.INFO_ONLY ||
            activeMenu == ActiveMenu.PROGRAM_INFO

    /** Descripción de programa abierta Y más alta que su panel: ↑/↓ deben desplazarla, no zapear. */
    private fun infoPanelNeedsScroll(): Boolean =
        activeMenu == ActiveMenu.PROGRAM_INFO && infoPanel.isVisible &&
            (infoPanel.canScrollVertically(1) || infoPanel.canScrollVertically(-1))

    /** Un "paso" de D-pad = algo más de media altura visible del panel, como un PageDown suave. */
    private fun scrollInfoPanel(direction: Int) {
        val step = (infoPanel.height - infoPanel.paddingTop - infoPanel.paddingBottom) * 6 / 10
        infoPanel.smoothScrollBy(0, direction * step.coerceAtLeast(1))
        resetAutoHide()
    }

    fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action != KeyEvent.ACTION_DOWN) return false
        return when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_BUTTON_A -> when {
                isZapKeyEligible() -> { toggleBottomBar(); true }
                // Catch-up + barra abierta + zona PROGRESS: OK = play/pausa (como en VOD).
                activeMenu == ActiveMenu.BOTTOM && showsCatchupProgress() &&
                    catchupNavZone == NavZone.PROGRESS -> { callbacks.onPlayPauseToggle(); true }
                else -> false // CONTROLS → clic del botón enfocado
            }

            KeyEvent.KEYCODE_DPAD_UP -> when {
                // Descripción larga abierta: ↑/↓ la desplazan, nunca zapean (aunque esté en el tope).
                infoPanelNeedsScroll() -> { scrollInfoPanel(-1); true }
                // Descripción abierta que cabe entera: ↑/↓ se ignoran (no zapear por error al creer que hay scroll).
                activeMenu == ActiveMenu.PROGRAM_INFO -> { resetAutoHide(); true }
                // Guía de canales abierta: el movimiento vertical se resuelve SIEMPRE dentro de la
                // lista (ver moveChannelPanelFocus), nunca por el focusSearch global de Android.
                activeMenu == ActiveMenu.CHANNELS -> moveChannelPanelFocus(View.FOCUS_UP, event.repeatCount > 0)
                isZapKeyEligible() && isLive && channels.size > 1 -> { callbacks.onZapChannel(1); true }
                // Catch-up + zona CONTROLS: ▲ desde la fila superior de controles vuelve a la barra.
                activeMenu == ActiveMenu.BOTTOM && showsCatchupProgress() &&
                    catchupNavZone == NavZone.CONTROLS -> {
                    if (isAtTopOfBottomControls()) { enterCatchupProgressZone(); true } else false
                }
                // Catch-up + zona PROGRESS: ▲ no hace nada (consume para no perder el foco).
                activeMenu == ActiveMenu.BOTTOM && showsCatchupProgress() -> true
                activeMenu == ActiveMenu.BOTTOM && isLive -> handleBottomBarVerticalZap(delta = 1)
                else -> false
            }

            KeyEvent.KEYCODE_DPAD_DOWN -> when {
                infoPanelNeedsScroll() -> { scrollInfoPanel(1); true }
                // Descripción abierta que cabe entera: ↑/↓ se ignoran (no zapear por error al creer que hay scroll).
                activeMenu == ActiveMenu.PROGRAM_INFO -> { resetAutoHide(); true }
                activeMenu == ActiveMenu.CHANNELS -> moveChannelPanelFocus(View.FOCUS_DOWN, event.repeatCount > 0)
                isZapKeyEligible() && isLive && channels.size > 1 -> { callbacks.onZapChannel(-1); true }
                // Catch-up + zona PROGRESS: ▼ pasa a los botones inferiores.
                activeMenu == ActiveMenu.BOTTOM && showsCatchupProgress() &&
                    catchupNavZone == NavZone.PROGRESS -> { enterCatchupControlsZone(); true }
                // Catch-up + zona CONTROLS: deja navegar filas de botones.
                activeMenu == ActiveMenu.BOTTOM && showsCatchupProgress() -> false
                activeMenu == ActiveMenu.BOTTOM && isLive -> handleBottomBarVerticalZap(delta = -1)
                else -> false
            }

            KeyEvent.KEYCODE_DPAD_LEFT -> when {
                // Guía de canales abierta: ◄ ► cambian de categoría/lista -- SIEMPRE se consume
                // aquí, tanto si se abrió con D-pad IZQUIERDA como desde el botón de la barra de
                // controles (ver showChannelPanel/openedFromControls). Antes este caso caía a
                // `else -> false` y dejaba la tecla en manos del focusSearch por defecto de
                // Android, que con el panel abierto desde el botón podía saltar el foco a un botón
                // de osdBottom todavía visible detrás -- consumir aquí también cierra esa vía.
                activeMenu == ActiveMenu.CHANNELS -> { callbacks.onGuideCategoryStep(-1); true }
                // Catch-up, barra abierta, zona PROGRESS (barra en verde): ◄ retrocede / salta al
                // programa anterior. Es el ÚNICO caso en que ◄ hace seek: con la interfaz cerrada
                // ◄ abre la lista de canales como en cualquier otro canal (2026-10-03; antes hacía
                // seek y abría la barra, y se perdía el acceso rápido a la lista en estos canales).
                callbacks.hasCatchupSeekWindow() &&
                    activeMenu == ActiveMenu.BOTTOM && catchupNavZone == NavZone.PROGRESS -> catchupDpadSeek(-1)

                // Interfaz cerrada (o solo descripción): lista de canales. También durante la
                // reproducción de un programa de catch-up: elegir un canal vuelve al directo.
                isZapKeyEligible() && isLive -> { showChannelPanel(); true }
                else -> false // zona CONTROLS → navegación de botones
            }

            KeyEvent.KEYCODE_DPAD_RIGHT -> when {
                activeMenu == ActiveMenu.CHANNELS -> { callbacks.onGuideCategoryStep(1); true }
                // Catch-up, barra abierta, zona PROGRESS: ► avanza / salta al programa siguiente.
                callbacks.hasCatchupSeekWindow() &&
                    activeMenu == ActiveMenu.BOTTOM && catchupNavZone == NavZone.PROGRESS -> catchupDpadSeek(1)

                // Interfaz cerrada: descripción del programa, igual que en el resto de canales.
                isZapKeyEligible() && isLive -> { showProgramInfoPanel(); true }
                else -> false
            }

            KeyEvent.KEYCODE_INFO,
            KeyEvent.KEYCODE_I -> {
                showProgramInfoPanel()
                true
            }

            KeyEvent.KEYCODE_BACK,
            KeyEvent.KEYCODE_ESCAPE -> handleBack()

            KeyEvent.KEYCODE_SPACE,
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                callbacks.onPlayPauseToggle()
                true
            }

            else -> false
        }
    }

    fun onUserInteraction() {
        resetAutoHide()
    }

    /**
     * Notifica cada vez que el OSD (barra inferior de controles) pasa a estar
     * visible u oculto, siguiendo el mismo criterio que "el resto de controles"
     * (osdBottom es el contenedor que los agrupa a todos). Se invoca de inmediato
     * con el estado actual al registrar el listener.
     */

    fun release() {
        handler.removeCallbacks(hideRunnable)
        handler.removeCallbacks(hideZapRunnable)
        handler.removeCallbacks(catchupProgressRunnable)
        handler.removeCallbacks(commitCatchupSeekRunnable)
        stopGuideProgressUpdates()
        handler.removeCallbacks(sleepTimerTicker)
        osdBottom.viewTreeObserver.removeOnGlobalLayoutListener(osdVisibilityLayoutListener)
        reportOsdBottomObstruction(forceZero = true)
    }

    /** Detiene el tick de catch-up (500ms) mientras la pantalla no es visible (p. ej. onPause). */
    fun pauseUpdates() {
        handler.removeCallbacks(catchupProgressRunnable)
        // Este reproductor deja de verse: su barra ya no ocupa la parte baja de la pantalla.
        reportOsdBottomObstruction(forceZero = true)
    }

    /** Reanuda el tick de catch-up al volver a primer plano, solo si de verdad hace falta. */
    fun resumeUpdates() {
        ensureCatchupProgressUpdates()
        reportOsdBottomObstruction()
    }

    private val hideZapRunnable = Runnable {
        zapHint.visibility = View.GONE
    }

    private val guideProgressRunnable = object : Runnable {
        override fun run() {
            if (activeMenu != ActiveMenu.CHANNELS) return
            channelAdapter.refreshProgress()
            handler.postDelayed(this, GUIDE_PROGRESS_UPDATE_MS)
        }
    }

    private fun toggleBottomBar() {
        if (activeMenu == ActiveMenu.BOTTOM) {
            hideAll()
        } else {
            showBottomBar()
        }
    }

    private fun showBottomBar() {
        if (portraitCompact) return
        hideSecondaryPanels()
        val cameFromInfoOnly = activeMenu == ActiveMenu.INFO_ONLY
        activeMenu = ActiveMenu.BOTTOM
        var animatedFromInfoOnly = false
        if (isTelevision) {
            // Sin catch-up la descripción (2 líneas) se queda sobre los controles; con catch-up se
            // pliega para dejar sitio a la barra de progreso.
            val keepDescription = currentChannel?.hasCatchup != true &&
                programDescriptionPreview.text.isNotBlank()
            descriptionMinimized = !keepDescription
            if (cameFromInfoOnly) {
                // Una sola transición (fundido + movimiento) para todo el cambio: antes se
                // sumaba a la animación de entrada de la barra y se veía a tirones.
                animatedFromInfoOnly = true
                android.transition.TransitionManager.beginDelayedTransition(
                    osdBottom as android.view.ViewGroup,
                    android.transition.TransitionSet()
                        .addTransition(android.transition.ChangeBounds())
                        .addTransition(android.transition.Fade())
                        .setOrdering(android.transition.TransitionSet.ORDERING_TOGETHER)
                        .setDuration(220)
                        .setInterpolator(android.view.animation.DecelerateInterpolator())
                )
            }
            programDescriptionPreview.isVisible = keepDescription
            setInfoOnlyBottomMargin(false)
        }
        // Por si veníamos de INFO_ONLY (solo TV), donde osdControlsSection se oculta.
        osdInfoSection.isVisible = !portraitCompact
        osdControlsSection.isVisible = true
        // Reconciliar la sección de catch-up AL ABRIR la barra: si el EPG del canal se resolvió
        // después de la última llamada a refreshCatchupUi(), la barra de progreso / botones de
        // catch-up podían quedarse ocultos aunque el canal tenga opciones bajo demanda.
        refreshCatchupUi()
        PlayerOsdLayers.layerBottomBar(scrim, osdBottom)
        if (!animatedFromInfoOnly) {
            osdBottom.startAnimation(
                android.view.animation.AnimationUtils.loadAnimation(
                    root.context,
                    R.anim.player_osd_fade_in
                )
            )
        }
        updateClock()
        resetAutoHide()
        // Solo TV: sin esto, el primer D-pad tras abrir la barra no tenía ningún destino de foco
        // definido (osdScrim, a pantalla completa, competía por él) y podía no aterrizar en
        // ningún botón. En móvil no hace falta — el usuario toca directamente.
        if (isTelevision) {
            if (showsCatchupProgress()) {
                // Catch-up: la barra se abre con la BARRA DE PROGRESO seleccionada (◄ ► hacen seek).
                enterCatchupProgressZone()
            } else {
                btnPlayPause.requestFocus()
            }
        }
    }

    private fun showChannelPanel() {
        if (channels.isEmpty()) return
        // Capturado ANTES de reasignar activeMenu: si se abre desde la barra de controles ya
        // abierta (p. ej. su propio botón de guía), esa combinación se deja tal cual. Si se abre
        // desde "sin controles" (D-pad IZQUIERDA), solo la guía -- sin la ficha OSD de
        // [showChannelInfoHintTv] debajo.
        val openedFromControls = activeMenu == ActiveMenu.BOTTOM
        secondaryPanelOpenedFromControls = openedFromControls
        hideSecondaryPanels()
        activeMenu = ActiveMenu.CHANNELS
        // Cualquier categoría que se estuviera hojeando (sin confirmar) en una apertura anterior
        // se descarta: reabrir la guía siempre parte del scope REAL (channels), nunca de la última
        // categoría vista sin seleccionar nada -- ver PlayerActivity.onChannelGuidePanelOpened.
        previewChannels = null
        callbacks.onChannelGuidePanelOpened()
        scrim.isVisible = true
        applySecondaryPanelChrome(openedFromControls)
        channelPanel.isVisible = true
        scrim.bringToFront()
        if (openedFromControls) {
            osdBottom.bringToFront()
        }
        channelPanel.bringToFront()
        channelPanel.startAnimation(
            android.view.animation.AnimationUtils.loadAnimation(
                root.context,
                R.anim.player_panel_slide_in
            )
        )
        // FIX (2026-09-16, "la lista de canales sigue siendo lenta al abrirse"): antes se hacía un
        // submit() incondicional (notifyDataSetChanged, reconstruye TODOS los ViewHolders) cada vez
        // que se abría la guía, aunque fuera la misma lista ya pintada la vez anterior (cerrar y
        // reabrir sin que el catálogo haya cambiado es el caso más común). Si [channels] es la MISMA
        // lista (misma referencia) que la última vez que se llamó a submit(), el adapter ya la tiene
        // -- solo hace falta mover el resaltado si el índice actual cambió. Cualquier cambio real de
        // contenido (categoría, catálogo ampliado, etc.) SIEMPRE pasa por setChannels()/
        // previewCategoryChannels()/clearPreview(), que reasignan `channels` a una lista nueva y
        // fuerzan aquí la rama del submit completo -- no se pierde ninguna actualización necesaria.
        if (channels !== lastSubmittedChannels) {
            submitChannelList(channels, currentChannelIndex)
        } else if (currentChannelIndex != lastSubmittedIndex) {
            channelAdapter.setSelected(currentChannelIndex)
            lastSubmittedIndex = currentChannelIndex
        }
        channelAdapter.refreshProgress()
        callbacks.onChannelGuideOpened()
        channelList.post { reportChannelGuideVisibleRange() }
        startGuideProgressUpdates()
        resetAutoHide()
        // Solo TV: mismo motivo que en presentTrackMenu()/showSettingsPanel() -- sin esto nada
        // tenía el foco todavía dentro de la guía (las filas ya eran focusable, ver
        // item_player_channel.xml) y dispatchKeyEvent() no gestiona UP/DOWN mientras la guía está
        // abierta (delega en el focusSearch por defecto de Android). Sin un foco inicial del que
        // partir, ese focusSearch geométrico saltaba de forma inconsistente entre los botones del
        // OSD de detrás y alguna fila de la lista según la pulsación -- de ahí que el resaltado
        // "apareciera y desapareciera" en vez de moverse de forma predecible fila a fila.
        if (isTelevision) {
            focusChannelListSelection()
        } else {
            // Móvil: abrir la guía colocada en el canal que se está viendo (con un par de filas de
            // contexto por encima), igual que ya hace TV con su foco. Antes abría arriba del todo:
            // con el canal 300 en reproducción se veía el canal 1 y, de paso, la programación que
            // se resolvía era la de filas que no interesaban.
            scrollChannelListForTouch(currentChannelIndex)
        }
    }

    /** Ver comentario en [showChannelPanel]. */
    private fun focusChannelListSelection() {
        channelList.scrollToPosition(currentChannelIndex)
        requestGuideRowFocus(channelList, currentChannelIndex)
    }

    /**
     * Pide foco para la fila en [position] en cuanto su ViewHolder exista, reintentando varios
     * frames si hace falta -- igual que [com.trama.trama.ui.androidtv.navigation.TvDpadNavigation.requestFocusWhenReady].
     * Justo tras `scrollToPosition`/`submit()`, el layout que crea/ata el ViewHolder de destino
     * (sobre todo si está lejos de la posición 0, o si es la primera vez que el RecyclerView mide
     * algo) puede tardar más de un frame en completarse. Un solo `post { requestFocus() }` podía
     * no encontrar nada, dejando el panel entero sin foco -- y como [dispatchKeyEvent] delega
     * arriba/abajo en el focusSearch por defecto de Android sin ningún punto de partida fiable,
     * la primera pulsada de D-pad acababa donde el algoritmo geométrico decidiera (típicamente la
     * última fila ya visible tras el scroll), no en el canal actual.
     */
    private fun RecyclerView.requestChildFocusWhenReady(
        position: Int,
        attemptsLeft: Int = FOCUS_RETRY_ATTEMPTS,
        isStillRelevant: () -> Boolean
    ) {
        post {
            if (!isStillRelevant()) return@post
            val itemView = findViewHolderForAdapterPosition(position)?.itemView
            if (itemView != null) {
                itemView.requestFocus()
            } else if (attemptsLeft > 0) {
                requestChildFocusWhenReady(position, attemptsLeft - 1, isStillRelevant)
            } else if (!hasFocus()) {
                // Red de seguridad: si tras agotar los reintentos la fila concreta sigue sin
                // existir (varias aperturas/cambios de categoría muy seguidos pueden pisarse los
                // ViewHolders unos a otros) pero la guía sigue abierta, pedir foco a la lista
                // misma en vez de rendirse del todo -- sin esto, arriba/abajo se quedaba sin
                // ningún punto de partida hasta cerrar y reabrir la guía entera.
                requestFocus()
            }
        }
    }

    /**
     * ARRIBA/ABAJO con la guía de canales abierta. Antes se delegaba en el focusSearch por defecto
     * de Android (`dispatchKeyEvent` devolvía false): en el borde de la lista, o a mitad de un
     * scroll/re-layout cuando la fila siguiente aún no existe, RecyclerView no encuentra destino
     * propio y FocusFinder busca en TODA la ventana, así que el foco podía acabar en una vista
     * enfocable pero no visible fuera del panel (controles de osdBottom, etc.). Síntoma: el foco
     * "desaparece", ARRIBA ya no hace nada y solo ABAJO lo devuelve a la lista.
     *
     * Aquí el destino es siempre una fila de [channelList] o ninguna: la tecla se consume en todos
     * los casos, de modo que el foco no puede salir del panel.
     */
    private fun moveChannelPanelFocus(direction: Int, isKeyRepeat: Boolean): Boolean {
        if (!isChannelPanelInflated()) return true
        val list = channelList
        val layoutManager = list.layoutManager as? LinearLayoutManager ?: return true
        val itemCount = channelAdapter.itemCount
        if (itemCount == 0) return true

        val focusedChild = list.focusedChild
        val focusedPosition = focusedChild
            ?.let { list.getChildAdapterPosition(it) }
            ?.takeIf { it != RecyclerView.NO_POSITION }
        // La lista puede quedarse un instante SIN fila enfocada (o con su posición sin resolver)
        // mientras un re-bind/re-layout está en curso -- p. ej. el enriquecido EPG que se dispara
        // al desplazarse. En ese hueco se continúa desde la ÚLTIMA fila enfocada conocida
        // ([guideFocusPosition]); recolocar el foco en "la primera fila visible" hacía que el foco
        // saltara hacia arriba en mitad de la navegación.
        val origin = focusedPosition ?: guideFocusPosition.takeIf { it in 0 until itemCount }
        if (origin == null) {
            // Sin ninguna referencia (caso raro): fila visible, o el canal actual.
            val visible = layoutManager.findFirstCompletelyVisibleItemPosition()
                .takeIf { it != RecyclerView.NO_POSITION }
                ?: layoutManager.findFirstVisibleItemPosition()
            val recoverAt = (if (visible != RecyclerView.NO_POSITION) visible else currentChannelIndex)
                .coerceIn(0, itemCount - 1)
            if (visible == RecyclerView.NO_POSITION) list.scrollToPosition(recoverAt)
            requestGuideRowFocus(list, recoverAt)
            return true
        }

        val stepped = origin + if (direction == View.FOCUS_DOWN) 1 else -1
        val focusIsOnOrigin = focusedPosition != null
        // Tope de la lista: si el foco sigue en su fila, consumir sin mover; si se había perdido,
        // devolverlo a la fila de origen.
        if (stepped !in 0 until itemCount) {
            if (!focusIsOnOrigin) requestGuideRowFocus(list, origin)
            return true
        }

        // Tecla MANTENIDA (auto-repetición, un evento cada ~50 ms): el scroll suave por defecto
        // dura ~300 ms por fila y cada repetición lo reiniciaba, así que la lista iba siempre por
        // detrás del foco y se percibía lenta y a tirones. En repetición se corta el scroll en
        // curso y, más abajo, la fila de destino se trae a pantalla de forma instantánea.
        if (isKeyRepeat) list.stopScroll()

        // Fila de destino ya creada (caso normal): foco directo. Con pulsación suelta, RecyclerView
        // la trae a pantalla con su scroll suave de siempre (requestChildFocus ->
        // requestChildRectangleOnScreen); en repetición ya está colocada y ese scroll es de 0 px.
        list.findViewHolderForAdapterPosition(stepped)?.itemView?.let { itemView ->
            if (isKeyRepeat) {
                val minY = list.paddingTop
                val maxY = list.height - list.paddingBottom
                val dy = when {
                    itemView.top < minY -> itemView.top - minY
                    itemView.bottom > maxY -> itemView.bottom - maxY
                    else -> 0
                }
                if (dy != 0) list.scrollBy(0, dy)
            }
            if (itemView.requestFocus()) {
                guideFocusToken++ // cancela reintentos de foco anteriores aún pendientes
                guideFocusPosition = stepped
                return true
            }
        }

        // Aún no existe: dejar que RecyclerView la cree con su propio focusSearch, pero aceptar el
        // resultado SOLO si es una fila de esta lista.
        if (focusedChild != null && focusIsOnOrigin) {
            val next = focusedChild.focusSearch(direction)
            val nextRow = next?.let { list.findContainingItemView(it) }
            if (next != null && nextRow != null && nextRow !== focusedChild && next.requestFocus()) {
                guideFocusToken++
                list.getChildAdapterPosition(nextRow)
                    .takeIf { it != RecyclerView.NO_POSITION }
                    ?.let { guideFocusPosition = it }
                return true
            }
        }

        // Último recurso: salto directo a la posición y foco en cuanto exista su ViewHolder.
        list.scrollToPosition(stepped)
        requestGuideRowFocus(list, stepped)
        return true
    }

    /** Última fila de la guía que tuvo el foco de D-pad (posición de adapter), o -1 si no se
     *  conoce. La mantiene al día el listener de foco de [inflateChannelPanel]; se invalida cuando
     *  cambia el CONTENIDO de la lista ([submitChannelList]). */
    private var guideFocusPosition = -1

    /** Generación de la petición de foco diferida en curso: cada petición nueva invalida los
     *  reintentos de las anteriores (ver [requestChildFocusWhenReady]), para que con pulsaciones
     *  rápidas una petición vieja no devuelva el foco a una fila ya superada. */
    private var guideFocusToken = 0

    private fun requestGuideRowFocus(list: RecyclerView, position: Int) {
        val token = ++guideFocusToken
        guideFocusPosition = position
        list.requestChildFocusWhenReady(position) {
            activeMenu == ActiveMenu.CHANNELS && token == guideFocusToken
        }
    }

    private fun reportChannelGuideVisibleRange() {
        val layoutManager = channelList.layoutManager as? LinearLayoutManager ?: return
        val first = layoutManager.findFirstVisibleItemPosition()
        val last = layoutManager.findLastVisibleItemPosition()
        if (first == RecyclerView.NO_POSITION || last == RecyclerView.NO_POSITION) return
        callbacks.onChannelGuideVisibleRange(first, last)
    }

    private fun startGuideProgressUpdates() {
        handler.removeCallbacks(guideProgressRunnable)
        handler.postDelayed(guideProgressRunnable, GUIDE_PROGRESS_UPDATE_MS)
    }

    private fun stopGuideProgressUpdates() {
        handler.removeCallbacks(guideProgressRunnable)
    }

    private fun showProgramInfoPanel() {
        val channel = callbacks.getCurrentChannel() ?: currentChannel ?: return
        currentChannel = channel
        // Ver comentario equivalente en showChannelPanel().
        val openedFromControls = activeMenu == ActiveMenu.BOTTOM
        secondaryPanelOpenedFromControls = openedFromControls
        callbacks.onProgramInfoRequested()
        bindProgramInfoPanel(channel)
        hideSecondaryPanels()
        activeMenu = ActiveMenu.PROGRAM_INFO
        applySecondaryPanelChrome(openedFromControls)
        PlayerOsdLayers.layerSidePanelRight(
            scrim,
            infoPanel,
            osdBottom.takeIf { openedFromControls }
        )
        infoPanel.startAnimation(
            android.view.animation.AnimationUtils.loadAnimation(
                root.context,
                R.anim.player_panel_slide_in_right
            )
        )
        resetAutoHide()
    }

    private fun bindProgramInfoPanel(channel: PlayerChannelItem) {
        infoChannelName.text = channel.title.uppercase(Locale.getDefault())
        infoProgramTitle.text = channel.programTitle.ifBlank {
            root.context.getString(R.string.player_no_program_info)
        }
        if (channel.programTime.isNotBlank()) {
            infoProgramTime.text = channel.programTime.replace("-", "–")
            infoProgramTime.isVisible = true
        } else {
            infoProgramTime.isVisible = false
        }
        infoProgramDescription.text = channel.programDescription.trim().ifBlank {
            root.context.getString(R.string.player_program_info_empty)
        }
        infoPanel.scrollTo(0, 0)
    }

    private fun showSettingsPanel() {
        hideSecondaryPanels()
        activeMenu = ActiveMenu.SETTINGS
        osdBottom.isVisible = false
        PlayerOsdLayers.layerFloatingPanel(scrim, settingsPanel)
        settingsPanel.startAnimation(
            android.view.animation.AnimationUtils.loadAnimation(
                root.context,
                R.anim.player_osd_fade_in
            )
        )
        startSleepTimerTicker()
        resetAutoHide()
        // Solo TV: mismo motivo que en presentTrackMenu() -- sin foco inicial el D-pad no tiene
        // nada que mover dentro del panel (filas ya focusable, ver player_settings_panel.xml).
        if (isTelevision) {
            settingsPanel.findViewById<View>(R.id.settingsOptionAspect)?.requestFocus()
        }
    }

    private fun hideSettingsPanel() {
        settingsPanel.isVisible = false
    }

    private fun showSleepTimerMenu() {
        hideSecondaryPanels()
        activeMenu = ActiveMenu.SLEEP_TIMER
        trackMenuTitle.setText(R.string.player_sleep_timer)
        trackMenuAdapter.submit(
            PlayerSleepTimerMenuOptions.options(
                context = root.context,
                includeEndOfPlayback = false
            )
        )
        presentTrackMenu()
        startSleepTimerTicker()
        resetAutoHide()
    }

    /**
     * Tiempo restante del temporizador corriendo segundo a segundo en su menú y en la fila del panel
     * de ajustes, mientras alguno de los dos esté abierto. En el menú solo se actualizan en el
     * sitio las filas que cambian ([PlayerTrackMenuAdapter.refresh]): ni se rehace la lista ni se
     * mueve el foco.
     */
    private val sleepTimerTicker = object : Runnable {
        override fun run() {
            when (activeMenu) {
                ActiveMenu.SLEEP_TIMER -> trackMenuAdapter.refresh(
                    PlayerSleepTimerMenuOptions.options(root.context, includeEndOfPlayback = false)
                )
                ActiveMenu.SETTINGS -> settingsPanel.findViewById<TextView>(R.id.settingsOptionSleep)?.text =
                    PlayerSleepTimerMenuOptions.settingsRowLabel(root.context)
                else -> return
            }
            // Sin cuenta en marcha (desactivado o cancelado desde el aviso) se pinta una vez y se para.
            val remaining = AppSleepTimer.remainingMs() ?: return
            // Justo cuando cambia el segundo que se enseña (la cuenta redondea hacia arriba).
            handler.postDelayed(this, (remaining % 1_000L).coerceAtLeast(20L) + 5L)
        }
    }

    private fun startSleepTimerTicker() {
        handler.removeCallbacks(sleepTimerTicker)
        sleepTimerTicker.run()
    }

    private fun applySleepTimerSelection(optionId: Int) {
        when (val minutes = PlayerSleepTimerMenuOptions.resolveMinutes(optionId)) {
            null -> {
                AppSleepTimer.cancel()
                Toast.makeText(root.context, R.string.player_sleep_timer_cancelled, Toast.LENGTH_SHORT).show()
            }
            AppSleepTimer.END_OF_PLAYBACK -> Unit
            else -> {
                AppSleepTimer.scheduleMinutes(minutes)
                Toast.makeText(
                    root.context,
                    PlayerSleepTimerMenuOptions.confirmationText(root.context, minutes),
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    private fun showSubtitleMenu() {
        hideSecondaryPanels()
        activeMenu = ActiveMenu.SUBTITLES
        trackMenuTitle.setText(R.string.player_menu_subtitles)
        trackMenuAdapter.submit(PlayerTrackMenuOptions.subtitleOptions(root.context, subtitleTracks))
        presentTrackMenu()
        resetAutoHide()
    }

    private fun showAudioMenu() {
        val options = PlayerTrackMenuOptions.audioOptions(root.context, audioTracks)
        if (options.isEmpty()) {
            Toast.makeText(root.context, R.string.player_no_audio_tracks, Toast.LENGTH_SHORT).show()
            return
        }
        hideSecondaryPanels()
        activeMenu = ActiveMenu.AUDIO
        trackMenuTitle.setText(R.string.player_menu_audio)
        trackMenuAdapter.submit(options)
        presentTrackMenu()
        resetAutoHide()
    }

    private fun showVideoMenu() {
        val options = PlayerTrackMenuOptions.videoOptions(root.context, videoTracks)
        if (options.isEmpty()) {
            Toast.makeText(root.context, R.string.player_no_video_tracks, Toast.LENGTH_SHORT).show()
            return
        }
        hideSecondaryPanels()
        activeMenu = ActiveMenu.VIDEO
        trackMenuTitle.setText(R.string.player_menu_video)
        trackMenuAdapter.submit(options)
        presentTrackMenu()
        resetAutoHide()
    }

    private fun showAspectMenu() {
        hideSecondaryPanels()
        activeMenu = ActiveMenu.ASPECT
        trackMenuTitle.setText(R.string.player_menu_aspect)
        val current = playerManager.aspectRatio.getMode()
        trackMenuAdapter.submit(
            listOf(
                aspectOption(AspectRatioMode.ORIGINAL, R.string.player_aspect_original, current),
                aspectOption(AspectRatioMode.FIT_16_9, R.string.player_aspect_16_9, current),
                aspectOption(AspectRatioMode.FIT_4_3, R.string.player_aspect_4_3, current),
                aspectOption(AspectRatioMode.FILL, R.string.player_aspect_fill, current),
                aspectOption(AspectRatioMode.ZOOM, R.string.player_aspect_zoom, current),
                aspectOption(AspectRatioMode.STRETCH, R.string.player_aspect_stretch, current),
                aspectOption(AspectRatioMode.CROP, R.string.player_aspect_crop, current)
            )
        )
        presentTrackMenu()
        resetAutoHide()
    }

    private fun showAudioDelayPanel() {
        hideSecondaryPanels()
        activeMenu = ActiveMenu.AUDIO_DELAY
        syncDelayUi.show(
            titleRes = R.string.player_audio_delay,
            delayMs = playerManager.sync.getAudioDelayMs()
        ) { delayMs ->
            playerManager.sync.setAudioDelayMs(delayMs)
        }
        presentSyncDelayPanel()
        resetAutoHide()
    }

    private fun showSubtitleDelayPanel() {
        hideSecondaryPanels()
        activeMenu = ActiveMenu.SUBTITLE_DELAY
        syncDelayUi.show(
            titleRes = R.string.player_subtitle_delay,
            delayMs = playerManager.sync.getSubtitleDelayMs()
        ) { delayMs ->
            playerManager.sync.setSubtitleDelayMs(delayMs)
        }
        presentSyncDelayPanel()
        resetAutoHide()
    }

    private fun presentSyncDelayPanel() {
        osdBottom.isVisible = false
        scrim.isVisible = true
        syncDelayPanel.isVisible = true
        PlayerOsdLayers.layerFloatingPanel(scrim, syncDelayPanel)
        syncDelayPanel.startAnimation(
            android.view.animation.AnimationUtils.loadAnimation(
                root.context,
                R.anim.player_osd_fade_in
            )
        )
        // Solo TV: sin foco inicial el D-pad no puede tocar los botones ± ni el reset (mismo
        // motivo que en presentTrackMenu()/showSettingsPanel()). Antes este panel no lo hacía y
        // el retardo de audio/subtítulos era inservible desde el mando.
        if (isTelevision) {
            syncDelayUi.focusInitialForTv()
        }
    }

    private fun presentTrackMenu() {
        PlayerTrackMenuUi.present(
            root = root,
            scrim = scrim,
            osdBottom = osdBottom,
            trackMenu = trackMenu,
            trackMenuList = trackMenuList,
            optionCount = trackMenuAdapter.itemCount
        )
        // Solo TV: sin esto, al abrir audio/subtítulos/vídeo/aspecto nada tenía el foco todavía
        // -- las filas ya eran focusable (item_player_track_option.xml) pero el D-pad no tenía
        // nada que mover, así que el menú parecía no responder. dispatchKeyEvent() no gestiona
        // UP/DOWN mientras uno de estos menús está abierto (delega en el focusSearch por defecto
        // de Android), así que hace falta un foco inicial del que partir.
        if (isTelevision) {
            focusTrackMenuSelection()
        }
    }

    /** Enfoca la opción ya marcada como seleccionada (para que el usuario vea de entrada dónde
     * está), o la primera si ninguna lo está. En `post` porque justo tras `submit()` (arriba) el
     * RecyclerView aún no ha hecho su primer layout y `findViewHolderForAdapterPosition` no
     * encontraría nada todavía. */
    private fun focusTrackMenuSelection() {
        val targetPosition = trackMenuAdapter.selectedPosition().takeIf { it >= 0 } ?: 0
        trackMenuList.requestChildFocusWhenReady(targetPosition) { activeMenu in trackMenuStates }
    }

    private fun restoreBottomBar() {
        // Vertical: no hay barra a la que volver; al cerrar un menú se queda solo el vídeo.
        if (portraitCompact) { hideAll(); return }
        val returningFrom = activeMenu
        hideSecondaryPanels()
        activeMenu = ActiveMenu.BOTTOM
        osdInfoSection.isVisible = !portraitCompact
        osdControlsSection.isVisible = true
        PlayerOsdLayers.layerBottomBar(scrim, osdBottom)
        updateClock()
        resetAutoHide()
        // Solo TV: mismo motivo que showBottomBar() -- sin un destino de foco, el D-pad no
        // navega los botones. Aquí es más fácil de perder: hideSecondaryPanels() deja el
        // foco en una fila/opción GONE (guía, menú) y LEFT/RIGHT de la barra se delegan
        // al focusSearch por defecto, que ya no tiene nada visible que mover.
        if (isTelevision) {
            if (showsCatchupProgress()) {
                catchupSeekBar.isFocusable = false
                catchupNavZone = NavZone.CONTROLS
                setCatchupSeekBarSelected(false)
                focusBottomBarControl(returningFrom)
            } else {
                focusBottomBarControl(returningFrom)
            }
        }
    }

    private fun focusBottomBarControl(returningFrom: ActiveMenu) {
        val target = when (returningFrom) {
            ActiveMenu.CHANNELS -> btnChannelList.takeIf { it.isVisible } ?: btnPlayPause
            ActiveMenu.PROGRAM_INFO -> btnInfo
            ActiveMenu.SUBTITLES -> btnSubtitles
            ActiveMenu.SETTINGS,
            ActiveMenu.AUDIO,
            ActiveMenu.VIDEO,
            ActiveMenu.ASPECT,
            ActiveMenu.SLEEP_TIMER,
            ActiveMenu.AUDIO_DELAY,
            ActiveMenu.SUBTITLE_DELAY -> btnSettings
            else -> btnPlayPause
        }
        // post: el layout de GONE del panel anterior aún no se ha aplicado; un
        // requestFocus síncrono puede perder contra esa pasada.
        target.post {
            if (activeMenu == ActiveMenu.BOTTOM) {
                target.requestFocus()
            }
        }
    }

    /**
     * Guía/descripción abiertas desde la barra de controles: se deja esa barra debajo.
     * Abiertas con D-pad (o Info) sin barra: solo el panel, sin la ficha OSD de
     * [showChannelInfoHintTv]. hideAll() no resetea las banderas de sección, así que al
     * ocultar hay que forzarlas a false para no heredar "controles visibles" de una
     * apertura anterior en la misma sesión.
     */
    private fun applySecondaryPanelChrome(openedFromControls: Boolean) {
        if (openedFromControls) {
            osdBottom.isVisible = true
            return
        }
        osdBottom.isVisible = false
        osdControlsSection.isVisible = false
        osdInfoSection.isVisible = false
    }

    private fun aspectOption(mode: AspectRatioMode, labelRes: Int, current: AspectRatioMode) =
        PlayerTrackOption(
            id = mode.ordinal,
            label = root.context.getString(labelRes),
            isSelected = mode == current
        )

    private fun onTrackOptionSelected(option: PlayerTrackOption) {
        when (activeMenu) {
            ActiveMenu.SUBTITLES -> {
                if (option.id == -1) playerManager.subtitles.disable()
                else playerManager.subtitles.selectTrack(option.id)
            }

            ActiveMenu.ASPECT -> {
                AspectRatioMode.entries.getOrNull(option.id)?.let {
                    playerManager.aspectRatio.setMode(it)
                    callbacks.onAspectRatioChanged(it)
                }
            }

            ActiveMenu.AUDIO -> {
                if (option.id == -1) playerManager.audio.disable()
                else playerManager.audio.selectTrack(option.id)
            }

            ActiveMenu.VIDEO -> {
                playerManager.video.selectTrack(option.id)
            }

            ActiveMenu.SLEEP_TIMER -> applySleepTimerSelection(option.id)

            else -> Unit
        }
        hideAll()
    }

    private fun hideSecondaryPanels() {
        channelPanel.isVisible = false
        infoPanel.isVisible = false
        trackMenu.isVisible = false
        settingsPanel.isVisible = false
        syncDelayUi.hide()
        stopGuideProgressUpdates()
    }

    fun setRecordingActive(active: Boolean) {
        isRecording = active
        updateRecordingIcon()
    }

    private fun toggleRecording() {
        val channel = currentChannel ?: callbacks.getCurrentChannel()
        if (channel == null) {
            Toast.makeText(root.context, R.string.tv_recording_error, Toast.LENGTH_SHORT).show()
            return
        }
        val previousState = isRecording
        setRecordingActive(!previousState)
        // Sin aviso aquí: "Grabación iniciada/detenida" lo muestra quien graba cuando el cambio es
        // real. Sin permiso de almacenamiento no se graba, y antes el aviso salía igualmente.
        callbacks.onQuickRecordToggle(channel, previousState)
        resetAutoHide()
    }

    private fun updateRecordingIcon() {
        btnRecord.setImageResource(
            if (isRecording) R.drawable.ph_record_fill else R.drawable.ph_record_ring
        )
        onRecordingChanged?.invoke(isRecording)
    }

    private fun updateCatchupControls(channel: PlayerChannelItem?) {
        val visible = isCatchupMode || channel?.hasCatchup == true || callbacks.hasCatchupSeekWindow()
        btnRewind.isVisible = visible
        btnForward.isVisible = visible
    }

    private fun updateCatchupSeekUi() {
        if (!showsCatchupProgress() || userSeeking || pendingCatchupSeekTargetMs >= 0L) return
        val duration = resolveCatchupDurationMs()
        if (duration <= 0L) return
        val position = callbacks.getPositionMs().coerceIn(0L, duration)
        catchupSeekBar.syncProgramState(position, duration)
        catchupPosition.text = formatCatchupTime(position)
        catchupDuration.text = formatCatchupRemaining(position, duration)
        updateCatchupProgramNavButtons(callbacks.getCatchupProgramSeekState())
        updateCatchupActionButtons(position)
    }

    fun updateCatchupSeekUiFromTarget(targetMs: Long) {
        if (!showsCatchupProgress()) return
        val duration = resolveCatchupDurationMs()
        val position = targetMs.coerceIn(0L, duration)
        catchupSeekBar.syncProgramState(position, duration)
        catchupPosition.text = formatCatchupTime(position)
        catchupDuration.text = formatCatchupRemaining(position, duration)
        updateCatchupActionButtons(position)
    }

    /**
     * Botones "volver al principio del programa" / "volver al directo": icono medio dentro de un
     * círculo propio (foco/pulsación, ver bg_player_pill_icon_focus) sobre un fondo común en
     * píldora que engloba a los que estén visibles. Sin texto -- el contentDescription de cada
     * botón cubre la accesibilidad. Reglas confirmadas con el usuario:
     *  - En directo (sin timeshift): solo "volver al principio".
     *  - En catch-up, justo en el principio del programa mostrado: solo "volver al directo".
     *  - En catch-up, en cualquier otro punto (incluido el borde del directo): ambos a la vez.
     */
    private fun updateCatchupActionButtons(positionMsOverride: Long? = null) {
        if (!callbacks.hasCatchupSeekWindow()) {
            setCatchupActionButtons(showRestart = false, showBackToLive = false)
            return
        }
        if (!isCatchupMode) {
            setCatchupActionButtons(showRestart = true, showBackToLive = false)
            return
        }
        val positionMs = positionMsOverride ?: callbacks.getPositionMs()
        val atProgramStart = positionMs <= CATCHUP_EDGE_TOLERANCE_MS
        setCatchupActionButtons(showRestart = !atProgramStart, showBackToLive = true)
    }

    private fun setCatchupActionButtons(showRestart: Boolean, showBackToLive: Boolean) {
        btnRestartProgram.isVisible = showRestart
        btnBackToLive.isVisible = showBackToLive
        catchupActionsContainer.isVisible = showRestart || showBackToLive
    }

    private fun relativeSeekTarget(deltaMs: Long): Long {
        val duration = resolveCatchupDurationMs()
        return (callbacks.getPositionMs() + deltaMs).coerceIn(0L, duration)
    }

    private fun resolveCatchupDurationMs(): Long {
        val callbackDuration = callbacks.getDurationMs()
        return when {
            callbackDuration > 0L -> callbackDuration
            catchupDurationMs > 0L -> catchupDurationMs
            else -> 0L
        }
    }

    private fun formatCatchupRemaining(positionMs: Long, durationMs: Long): String {
        val remaining = (durationMs - positionMs).coerceAtLeast(0L)
        return "-" + formatCatchupTime(remaining)
    }

    private fun formatCatchupTime(positionMs: Long): String {
        val totalSeconds = (positionMs / 1000L).coerceAtLeast(0L)
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0L) {
            String.format(Locale.getDefault(), "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.getDefault(), "%02d:%02d", minutes, seconds)
        }
    }

    private fun updatePlayPauseIcon(playing: Boolean) {
        btnPlayPause.setImageResource(
            if (playing) R.drawable.ph_pause_btn else R.drawable.ph_play_btn
        )
        onPlayingChanged?.invoke(playing)
    }

    /** Modo vertical: el panel gris repite play/pausa y delega en los botones de la barra (misma lógica). */
    var onPlayingChanged: ((playing: Boolean) -> Unit)? = null

    fun clickPlayPause() { btnPlayPause.performClick() }
    fun clickRecord() { btnRecord.performClick() }
    fun clickSubtitles() { btnSubtitles.performClick() }

    /** Opciones de subtítulos y su aplicación: la MISMA lógica que el menú clásico, para la hoja del modo vertical. */
    fun subtitleOptions(): List<PlayerTrackOption> =
        PlayerTrackMenuOptions.subtitleOptions(root.context, subtitleTracks)

    fun selectSubtitleOption(option: PlayerTrackOption) {
        if (option.id == -1) playerManager.subtitles.disable()
        else playerManager.subtitles.selectTrack(option.id)
    }
    fun isRecordAvailable(): Boolean = btnRecord.isVisible

    /** Cierra barra, menús y paneles abiertos (p. ej. al girar el teléfono entre vertical y horizontal). */
    fun dismissAll() { hideAll() }

    /** Estado de grabación (para el botón del panel vertical). */
    var onRecordingChanged: ((recording: Boolean) -> Unit)? = null
    fun clickPrevChannel() { btnPrev.performClick() }
    fun clickNextChannel() { btnNext.performClick() }

    private fun updateClock() {
        clock.text = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
    }

    private fun hideAll() {
        activeMenu = ActiveMenu.NONE
        // Confirmar un seek de catch-up pendiente antes de cerrar y resetear la zona.
        handler.removeCallbacks(commitCatchupSeekRunnable)
        commitCatchupSeekRunnable.run()
        catchupNavZone = NavZone.PROGRESS
        scrim.isVisible = false
        osdBottom.isVisible = false
        hideSecondaryPanels()
        handler.removeCallbacks(hideRunnable)
    }

    private fun resetAutoHide() {
        handler.removeCallbacks(hideRunnable)
        // INFO_ONLY gestiona su propio temporizador más corto (showChannelInfoHintTv), no el
        // genérico de aquí. CHANNELS (guía de canales) y el resto de paneles no deben ocultarse
        // solos mientras el usuario los está mirando/navegando — antes CHANNELS no estaba en
        // esta lista y la guía podía desaparecer debajo del usuario a media lectura.
        if (activeMenu == ActiveMenu.INFO_ONLY ||
            activeMenu == ActiveMenu.CHANNELS ||
            activeMenu == ActiveMenu.SUBTITLES ||
            activeMenu == ActiveMenu.AUDIO ||
            activeMenu == ActiveMenu.VIDEO ||
            activeMenu == ActiveMenu.ASPECT ||
            activeMenu == ActiveMenu.SLEEP_TIMER ||
            activeMenu == ActiveMenu.AUDIO_DELAY ||
            activeMenu == ActiveMenu.SUBTITLE_DELAY ||
            activeMenu == ActiveMenu.PROGRAM_INFO ||
            activeMenu == ActiveMenu.SETTINGS
        ) {
            return
        }
        if (activeMenu != ActiveMenu.NONE) {
            handler.postDelayed(hideRunnable, AUTO_HIDE_MS)
        }
    }

    companion object {
        private const val AUTO_HIDE_MS = 5_000L
        private const val ZAP_HINT_MS = 2_000L
        /** Solo TV. Más larga que [ZAP_HINT_MS] (hay una descripción entera que leer, no solo un
         * nombre de canal) pero más corta que [AUTO_HIDE_MS] (barra completa). */
        private const val INFO_ONLY_HINT_MS = 5_000L
        private const val INFO_ONLY_BOTTOM_MARGIN_DP = 20f
        /** Guía abierta: recalcula programa actual/progreso a partir de datos ya cacheados (ver
         *  PlayerChannelAdapter.refreshProgress) -- se autocancela al cerrar el panel
         *  (stopGuideProgressUpdates), así que el coste solo se paga mientras la guía está en
         *  pantalla, y solo sobre las filas visibles (las demás ni tienen epgPrograms todavía). */
        private const val GUIDE_PROGRESS_UPDATE_MS = 1_000L
        private const val CATCHUP_PROGRESS_UPDATE_MS = 500L
        private const val CATCHUP_PROGRAM_SLIDE_MS = 240L
        private const val SEEK_STEP_MS = 10_000L
        /** Margen (ms) para considerar que ◄ ► están en el borde del programa → salto de programa. */
        private const val CATCHUP_EDGE_TOLERANCE_MS = 3_000L
        // Cada commit de seek en catch-up = una recarga completa (URL nueva de timeshift). Con
        // 350 ms, mantener ◄/► pulsado lanzaba ~7 recargas en 30 s contra un `timeshift.php`
        // lento. 550 ms deja acumular más pasos por recarga sin que el scrub se sienta lento.
        private const val CATCHUP_SEEK_DEBOUNCE_MS = 550L
        /** Solo TV. Ver [RecyclerView.requestChildFocusWhenReady]. */
        private const val FOCUS_RETRY_ATTEMPTS = 8

        /** Ver inflateChannelPanel: filas de la guía que se conservan ya vinculadas / en reserva. */
        private const val GUIDE_ROW_VIEW_CACHE_SIZE = 16
        private const val GUIDE_ROW_POOL_SIZE = 24

        /** Móvil: filas que se dejan por encima del canal en curso al abrir la guía. */
        private const val GUIDE_OPEN_ROWS_ABOVE_CURRENT = 2
        /** Padding extra de las flechas ‹ › de categoría en móvil para que el área de toque sea cómoda. */
        private const val CATEGORY_ARROW_TOUCH_PADDING_DP = 12
        private const val GUIDE_ROW_FALLBACK_HEIGHT_DP = 65
    }
}
