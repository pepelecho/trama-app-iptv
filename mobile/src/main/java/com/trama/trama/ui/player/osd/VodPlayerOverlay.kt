package com.trama.trama.ui.player.osd

import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.isVisible
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.trama.trama.R
import com.trama.trama.core.util.AppLocale
import java.util.Locale
import com.trama.trama.player.core.PlaybackState
import com.trama.trama.player.core.PlayerManager
import com.trama.trama.player.model.AspectRatioMode
import com.trama.trama.player.model.AudioTrack
import com.trama.trama.player.model.StreamStats
import com.trama.trama.player.model.SubtitleTrack
import com.trama.trama.player.model.VideoTrack
import com.trama.trama.ui.common.floating.FloatingCardHost
import com.trama.trama.ui.player.sleep.AppSleepTimer

class VodPlayerOverlay(
    private val root: View,
    private val playerManager: PlayerManager,
    private val callbacks: Callbacks
) {
    interface Callbacks {
        fun onPlayPauseToggle()
        fun isPlaying(): Boolean
        fun onSeekTo(positionMs: Long)
        fun onSeekRelative(deltaMs: Long)
        fun getPositionMs(): Long
        fun getDurationMs(): Long
        fun onPreviousEpisode()
        fun onNextEpisode()
        fun canGoPreviousEpisode(): Boolean
        fun canGoNextEpisode(): Boolean
        fun onAspectRatioChanged(mode: AspectRatioMode)
    }

    private val isTelevision = AppLocale.isTelevision(root.context)

    private val handler = Handler(Looper.getMainLooper())
    private val hideRunnable = Runnable { hideAll() }
    private val progressRunnable = object : Runnable {
        override fun run() {
            if (osdBottom.isVisible || portraitCompact) {
                updateSeekUi()
            }
            updateNextEpisodePrompt()
            handler.postDelayed(this, PROGRESS_UPDATE_MS)
        }
    }

    private val scrim: View = root.findViewById(R.id.osdScrim)
    private val osdBottom: View = root.findViewById(R.id.osdBottomContainer)
    private val settingsPanel: View = root.findViewById(R.id.settingsPanelContainer)
    private val nextEpisodePrompt: MaterialButton = root.findViewById(R.id.btnNextEpisodePrompt)

    private val titleView: TextView = osdBottom.findViewById(R.id.osdTitle)
    private val seekBar: SeekBar = osdBottom.findViewById(R.id.seekBar)
    private val positionView: TextView = osdBottom.findViewById(R.id.osdPosition)
    private val durationView: TextView = osdBottom.findViewById(R.id.osdDuration)
    private val btnSkipPrevious: ImageButton = osdBottom.findViewById(R.id.btnSkipPrevious)
    private val btnRewind: ImageButton = osdBottom.findViewById(R.id.btnRewind)
    private val btnPlayPause: ImageButton = osdBottom.findViewById(R.id.btnPlayPause)
    private val btnForward: ImageButton = osdBottom.findViewById(R.id.btnForward)
    private val btnSkipNext: ImageButton = osdBottom.findViewById(R.id.btnSkipNext)
    private val btnSubtitles: ImageButton = osdBottom.findViewById(R.id.btnSubtitles)
    private val btnSettings: ImageButton = osdBottom.findViewById(R.id.btnSettings)

    private val trackMenu: View = root.findViewById(R.id.trackMenuContainer)
    private val syncDelayPanel: View = root.findViewById(R.id.syncDelayPanelContainer)

    private val trackMenuTitle: TextView = trackMenu.findViewById(R.id.trackMenuTitle)
    private val trackMenuList: RecyclerView = trackMenu.findViewById(R.id.trackMenuList)

    private val trackMenuAdapter = PlayerTrackMenuAdapter { option ->
        onTrackOptionSelected(option)
    }
    private val syncDelayUi = PlayerSyncDelayPanel(syncDelayPanel)

    private var audioTracks: List<AudioTrack> = emptyList()
    private var videoTracks: List<VideoTrack> = emptyList()
    private var subtitleTracks: List<SubtitleTrack> = emptyList()
    private var currentStats: StreamStats? = null
    private var bufferPercent = 0f
    private var userSeeking = false
    private var activeMenu = ActiveMenu.NONE
    private var isSeriesContent = false
    private var osdVisibilityListener: ((Boolean) -> Unit)? = null
    private var lastOsdBottomVisible = osdBottom.isVisible
    private val osdVisibilityLayoutListener = android.view.ViewTreeObserver.OnGlobalLayoutListener {
        val visible = osdBottom.isVisible
        if (visible != lastOsdBottomVisible) {
            lastOsdBottomVisible = visible
            updateNextEpisodePromptPosition(visible)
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

    private enum class ActiveMenu {
        NONE, BOTTOM, SETTINGS, SLEEP_TIMER, AUDIO, VIDEO, SUBTITLES, ASPECT,
        AUDIO_DELAY, SUBTITLE_DELAY
    }

    /**
     * Navegación D-pad con la barra abierta (solo TV):
     *  - PROGRESS: la barra de progreso está "seleccionada" — ◄ ► hacen seek; ▼ pasa a CONTROLS.
     *  - CONTROLS: el foco está en los botones inferiores — ◄ ► navegan botones; ▲ (desde la fila
     *    superior de controles) vuelve a PROGRESS. El seek con ◄ ► queda suspendido.
     *  - PROMPT: el aviso "Reproducir siguiente episodio" está seleccionado (se llega con ▲ desde
     *    PROGRESS mientras se ve); OK lo pulsa y ▼ vuelve a PROGRESS.
     */
    private enum class NavZone { PROGRESS, CONTROLS, PROMPT }
    private var navZone = NavZone.PROGRESS

    // Seek con debounce: ◄ ► actualizan la barra al instante y acumulan el objetivo; el seek real
    // (que re-bufferiza) se lanza UNA vez cuando el usuario deja de pulsar ~350 ms. Así los
    // primeros saltos van igual de rápidos que los siguientes.
    private var pendingSeekTargetMs = -1L
    private val commitSeekRunnable = Runnable {
        val target = pendingSeekTargetMs
        pendingSeekTargetMs = -1L
        if (target >= 0L) callbacks.onSeekTo(target)
    }

    init {
        trackMenuList.layoutManager = LinearLayoutManager(root.context)
        trackMenuList.adapter = trackMenuAdapter
        syncDelayUi.bind { resetAutoHide() }
        scrim.setOnClickListener { hideAll() }
        osdBottom.viewTreeObserver.addOnGlobalLayoutListener(osdVisibilityLayoutListener)

        btnSkipPrevious.setOnClickListener {
            callbacks.onPreviousEpisode()
            resetAutoHide()
        }
        btnSkipNext.setOnClickListener {
            callbacks.onNextEpisode()
            resetAutoHide()
        }
        styleNextEpisodePrompt()
        nextEpisodePrompt.setOnClickListener {
            hideNextEpisodePrompt()
            callbacks.onNextEpisode()
        }
        btnRewind.setOnClickListener {
            val targetMs = relativeSeekTarget(-SEEK_STEP_MS)
            callbacks.onSeekRelative(-SEEK_STEP_MS)
            updateSeekUiFromTarget(targetMs)
            resetAutoHide()
        }
        btnForward.setOnClickListener {
            val targetMs = relativeSeekTarget(SEEK_STEP_MS)
            callbacks.onSeekRelative(SEEK_STEP_MS)
            updateSeekUiFromTarget(targetMs)
            resetAutoHide()
        }
        btnPlayPause.setOnClickListener {
            callbacks.onPlayPauseToggle()
            resetAutoHide()
        }
        btnSubtitles.setOnClickListener { showSubtitleMenu() }
        btnSettings.setOnClickListener { showSettingsPanel() }

        settingsPanel.findViewById<View>(R.id.settingsOptionAspect).setOnClickListener {
            hideSettingsPanel()
            showAspectMenu()
        }
        settingsPanel.findViewById<View>(R.id.settingsOptionVideo).setOnClickListener {
            hideSettingsPanel()
            showVideoMenu()
        }
        settingsPanel.findViewById<View>(R.id.settingsOptionAudio).setOnClickListener {
            hideSettingsPanel()
            showAudioMenu()
        }
        settingsPanel.findViewById<View>(R.id.settingsOptionAudioDelay).setOnClickListener {
            hideSettingsPanel()
            showAudioDelayPanel()
        }
        settingsPanel.findViewById<View>(R.id.settingsOptionSubtitleDelay).setOnClickListener {
            hideSettingsPanel()
            showSubtitleDelayPanel()
        }
        settingsPanel.findViewById<View>(R.id.settingsOptionSleep).setOnClickListener {
            hideSettingsPanel()
            showSleepTimerMenu()
        }

        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    positionView.text = formatTime(progress.toLong())
                    durationView.text = formatRemaining(progress.toLong(), callbacks.getDurationMs())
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

        handler.post(progressRunnable)
    }

    fun setTitle(title: String) {
        titleView.text = title
    }

    fun setSeriesNavigationEnabled(enabled: Boolean) {
        isSeriesContent = enabled
        if (!enabled) hideNextEpisodePrompt()
        updateEpisodeNavigationButtons()
    }

    fun updateEpisodeNavigationButtons() {
        val showSeries = isSeriesContent
        btnSkipPrevious.isVisible = showSeries
        btnSkipNext.isVisible = showSeries
        if (showSeries) {
            btnSkipPrevious.isEnabled = callbacks.canGoPreviousEpisode()
            btnSkipNext.isEnabled = callbacks.canGoNextEpisode()
            btnSkipPrevious.alpha = if (callbacks.canGoPreviousEpisode()) 1f else 0.4f
            btnSkipNext.alpha = if (callbacks.canGoNextEpisode()) 1f else 0.4f
        }
        onEpisodeNavigationChanged?.invoke(
            showSeries, showSeries && callbacks.canGoPreviousEpisode(), showSeries && callbacks.canGoNextEpisode()
        )
    }

    fun onVideoAreaTapped() {
        toggleBottomBar()
    }

    fun handleBack(): Boolean {
        return when (activeMenu) {
            ActiveMenu.SUBTITLES, ActiveMenu.AUDIO, ActiveMenu.VIDEO,
            ActiveMenu.ASPECT, ActiveMenu.SLEEP_TIMER,
            ActiveMenu.AUDIO_DELAY, ActiveMenu.SUBTITLE_DELAY -> {
                restoreBottomBar()
                true
            }
            ActiveMenu.SETTINGS -> {
                restoreBottomBar()
                true
            }
            ActiveMenu.BOTTOM -> {
                hideAll()
                true
            }
            else -> false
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

    fun updateBuffering(percent: Float) {
        bufferPercent = percent
    }

    fun updatePlaybackState(state: PlaybackState) {
        updatePlayPauseIcon(
            state == PlaybackState.PLAYING || state == PlaybackState.BUFFERING
        )
        if (state == PlaybackState.PLAYING) {
            updateSeekUi()
        }
    }

    /** `true` = "al finalizar reproducción" estaba puesto para este VOD y Trama se está cerrando. */
    fun notifyPlaybackEnded(): Boolean = AppSleepTimer.onPlaybackEnded(this)

    fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action != KeyEvent.ACTION_DOWN) return false

        // Menús secundarios (pistas, ajustes, retardo): el foco ya se puso al presentarlos; se
        // deja que el sistema navegue. Solo interceptamos ATRÁS y play/pausa.
        if (activeMenu != ActiveMenu.NONE && activeMenu != ActiveMenu.BOTTOM) {
            return when (event.keyCode) {
                KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> handleBack()
                KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                    callbacks.onPlayPauseToggle(); true
                }
                else -> false
            }
        }

        return when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_BUTTON_A -> when {
                // TV: con la interfaz cerrada, el aviso visible es lo seleccionado → OK lo pulsa.
                activeMenu == ActiveMenu.NONE && isPromptSelectable() -> { nextEpisodePrompt.performClick(); true }
                activeMenu == ActiveMenu.NONE -> { toggleBottomBar(); true }
                navZone == NavZone.PROMPT -> { nextEpisodePrompt.performClick(); true }
                navZone == NavZone.PROGRESS -> { callbacks.onPlayPauseToggle(); true }
                else -> false // CONTROLS → clic del botón enfocado
            }

            KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT ->
                if (activeMenu == ActiveMenu.BOTTOM && navZone == NavZone.PROMPT) {
                    true // el aviso es un único botón: ◄ ► no hacen nada
                } else {
                    handleSeekKey(direction = if (event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT) -1 else 1)
                }

            KeyEvent.KEYCODE_DPAD_DOWN ->
                if (activeMenu == ActiveMenu.NONE) {
                    // Interfaz cerrada: ▼ la abre, igual que OK (solo VOD: este overlay no se usa
                    // en el reproductor de canales ni en su catch-up).
                    showBottomBar()
                    true
                } else if (activeMenu == ActiveMenu.BOTTOM && navZone == NavZone.PROGRESS) {
                    enterControlsZone()
                    true
                } else if (activeMenu == ActiveMenu.BOTTOM && navZone == NavZone.PROMPT) {
                    enterProgressZone()
                    true
                } else false

            KeyEvent.KEYCODE_DPAD_UP ->
                if (activeMenu == ActiveMenu.BOTTOM && navZone == NavZone.CONTROLS) {
                    // Los controles de VOD son una sola fila → ▲ siempre vuelve a la barra.
                    enterProgressZone()
                    true
                } else if (activeMenu == ActiveMenu.BOTTOM && navZone == NavZone.PROGRESS && isPromptSelectable()) {
                    enterPromptZone()
                    true
                } else false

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

    /**
     * ◄ ► con la interfaz cerrada → abre la barra en zona PROGRESS y hace seek. Con la barra
     * abierta → seek solo si estamos en PROGRESS; si estamos en CONTROLS se deja pasar para que
     * el sistema navegue los botones.
     */
    private fun handleSeekKey(direction: Int): Boolean = when {
        activeMenu == ActiveMenu.NONE -> {
            showBottomBar()
            seekByDpad(direction)
            true
        }
        activeMenu == ActiveMenu.BOTTOM && navZone == NavZone.PROGRESS -> {
            seekByDpad(direction)
            true
        }
        else -> false
    }

    private fun seekByDpad(direction: Int) {
        val step = if (direction < 0) -SEEK_STEP_MS else SEEK_STEP_MS
        val durationMs = callbacks.getDurationMs()
        val base = if (pendingSeekTargetMs >= 0L) pendingSeekTargetMs else callbacks.getPositionMs().coerceAtLeast(0L)
        pendingSeekTargetMs = (base + step).coerceIn(0L, if (durationMs > 0L) durationMs else Long.MAX_VALUE)
        updateSeekUiFromTarget(pendingSeekTargetMs, durationMs)
        handler.removeCallbacks(commitSeekRunnable)
        handler.postDelayed(commitSeekRunnable, SEEK_COMMIT_DEBOUNCE_MS)
        resetAutoHide()
    }

    private fun enterControlsZone() {
        navZone = NavZone.CONTROLS
        updateProgressZoneVisual()
        updatePromptSelection()
        btnPlayPause.post { if (navZone == NavZone.CONTROLS) btnPlayPause.requestFocus() }
        resetAutoHide()
    }

    private fun enterProgressZone() {
        navZone = NavZone.PROGRESS
        updateProgressZoneVisual()
        updatePromptSelection()
        seekBar.post { if (navZone == NavZone.PROGRESS) seekBar.requestFocus() }
        resetAutoHide()
    }

    /** El foco Android se queda en la barra; la selección del aviso la gestionan las teclas. */
    private fun enterPromptZone() {
        navZone = NavZone.PROMPT
        updateProgressZoneVisual()
        updatePromptSelection()
        resetAutoHide()
    }

    /**
     * El XML trae el aviso de TV (gris que pasa a blanco al seleccionarlo). En TV solo se reduce un
     * poco; en móvil no hay selección, así que es siempre blanco con texto e icono negros.
     */
    private fun styleNextEpisodePrompt() {
        val density = root.resources.displayMetrics.density
        fun dp(value: Float) = (value * density).toInt()
        if (isTelevision) {
            nextEpisodePrompt.textSize = 13f
            nextEpisodePrompt.iconSize = dp(16.5f)
            nextEpisodePrompt.iconPadding = dp(9f)
            nextEpisodePrompt.setPadding(dp(18f), dp(10.5f), dp(18f), dp(10.5f))
        } else {
            val black = android.content.res.ColorStateList.valueOf(root.context.getColor(R.color.black))
            nextEpisodePrompt.setBackgroundResource(R.drawable.bg_player_next_episode_prompt_mobile)
            nextEpisodePrompt.backgroundTintList = null
            nextEpisodePrompt.setTextColor(black)
            nextEpisodePrompt.iconTint = black
        }
    }

    /** El aviso se puede seleccionar con el mando (solo TV, y solo mientras se ve). */
    private fun isPromptSelectable(): Boolean = isTelevision && nextEpisodePrompt.isVisible

    /**
     * Marca de selección del aviso en TV: seleccionado con la interfaz cerrada (OK lo pulsa) o en
     * la zona PROMPT con la barra abierta. En móvil nunca se marca.
     */
    private fun updatePromptSelection() {
        val selected = isPromptSelectable() &&
            (activeMenu == ActiveMenu.NONE || (activeMenu == ActiveMenu.BOTTOM && navZone == NavZone.PROMPT))
        if (nextEpisodePrompt.isSelected != selected) nextEpisodePrompt.isSelected = selected
    }

    /**
     * Señal visual de que la barra de progreso está "seleccionada" (zona PROGRESS): además del
     * foco nativo de la SeekBar, se pinta con el color de acento y a opacidad plena; en la zona
     * CONTROLS se atenúa. NO se escala (deformaba el círculo del thumb).
     */
    private fun updateProgressZoneVisual() {
        val selected = navZone == NavZone.PROGRESS
        if (seekBar.tag == "modernBar") {
            seekBar.alpha = 1f
            seekBar.isSelected = selected
            return
        }
        val color = root.context.getColor(if (selected) R.color.clr_primary else R.color.text_secondary)
        val tint = android.content.res.ColorStateList.valueOf(color)
        seekBar.progressTintList = tint
        seekBar.thumbTintList = tint
        seekBar.alpha = 1f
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
        handler.removeCallbacks(progressRunnable)
        handler.removeCallbacks(commitSeekRunnable)
        handler.removeCallbacks(sleepTimerTicker)
        osdBottom.viewTreeObserver.removeOnGlobalLayoutListener(osdVisibilityLayoutListener)
        reportOsdBottomObstruction(forceZero = true)
        AppSleepTimer.onPlaybackOwnerClosed(this)
    }

    /** Detiene el tick de progreso (1s) mientras la pantalla no es visible (p. ej. onStop). */
    fun pauseUpdates() {
        handler.removeCallbacks(progressRunnable)
        // Este reproductor deja de verse: su barra ya no ocupa la parte baja de la pantalla.
        reportOsdBottomObstruction(forceZero = true)
    }

    /** Reanuda el tick de progreso al volver a primer plano (p. ej. onResume/onStart). */
    fun resumeUpdates() {
        handler.removeCallbacks(progressRunnable)
        handler.post(progressRunnable)
        reportOsdBottomObstruction()
    }

    private fun toggleBottomBar() {
        if (activeMenu == ActiveMenu.BOTTOM) hideAll() else showBottomBar()
    }

    private fun showBottomBar() {
        if (portraitCompact) return
        hideSecondaryPanels()
        activeMenu = ActiveMenu.BOTTOM
        PlayerOsdLayers.layerBottomBar(scrim, osdBottom)
        nextEpisodePrompt.bringToFront()
        osdBottom.startAnimation(
            android.view.animation.AnimationUtils.loadAnimation(root.context, R.anim.player_osd_fade_in)
        )
        updateSeekUi()
        updateEpisodeNavigationButtons()
        resetAutoHide()
        // TV: al abrir la barra, la zona activa es la BARRA DE PROGRESO (◄ ► hacen seek).
        if (isTelevision) enterProgressZone()
    }

    private fun showSettingsPanel() {
        hideSecondaryPanels()
        activeMenu = ActiveMenu.SETTINGS
        osdBottom.isVisible = false
        PlayerOsdLayers.layerFloatingPanel(scrim, settingsPanel)
        settingsPanel.startAnimation(
            android.view.animation.AnimationUtils.loadAnimation(root.context, R.anim.player_osd_fade_in)
        )
        startSleepTimerTicker()
        resetAutoHide()
        if (isTelevision) {
            settingsPanel.post {
                if (activeMenu == ActiveMenu.SETTINGS) {
                    settingsPanel.findViewById<View>(R.id.settingsOptionAspect)?.requestFocus()
                }
            }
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
                includeEndOfPlayback = true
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
                    PlayerSleepTimerMenuOptions.options(root.context, includeEndOfPlayback = true)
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
            AppSleepTimer.END_OF_PLAYBACK -> {
                AppSleepTimer.scheduleEndOfPlayback(owner = this)
                Toast.makeText(root.context, R.string.player_sleep_timer_end_set, Toast.LENGTH_SHORT).show()
            }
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
        com.trama.trama.core.util.TramaLog.d("SyncDelay", "SUB3_PANEL open subtitleDelay cur=${playerManager.sync.getSubtitleDelayMs()}") // SUB-3 DIAG
        syncDelayUi.show(
            titleRes = R.string.player_subtitle_delay,
            delayMs = playerManager.sync.getSubtitleDelayMs()
        ) { delayMs ->
            com.trama.trama.core.util.TramaLog.d("SyncDelay", "SUB3_PANEL onApply subtitleDelay=$delayMs") // SUB-3 DIAG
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
        if (isTelevision) {
            syncDelayUi.focusInitialForTv()
        }
    }

    private val trackMenuStates = setOf(
        ActiveMenu.AUDIO, ActiveMenu.VIDEO, ActiveMenu.SUBTITLES, ActiveMenu.ASPECT, ActiveMenu.SLEEP_TIMER
    )

    private fun presentTrackMenu() {
        PlayerTrackMenuUi.present(
            root = root,
            scrim = scrim,
            osdBottom = osdBottom,
            trackMenu = trackMenu,
            trackMenuList = trackMenuList,
            optionCount = trackMenuAdapter.itemCount
        )
        if (isTelevision) {
            val target = trackMenuAdapter.selectedPosition().takeIf { it >= 0 } ?: 0
            trackMenuList.requestChildFocusWhenReady(target) { activeMenu in trackMenuStates }
        }
    }

    private fun restoreBottomBar() {
        if (portraitCompact) { hideAll(); return }
        hideSecondaryPanels()
        activeMenu = ActiveMenu.BOTTOM
        PlayerOsdLayers.layerBottomBar(scrim, osdBottom)
        nextEpisodePrompt.bringToFront()
        updateSeekUi()
        resetAutoHide()
        // Se vuelve de un menú (Ajustes/pistas) → a la zona de CONTROLES (de donde se salió).
        if (isTelevision) enterControlsZone()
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

    private fun relativeSeekTarget(deltaMs: Long): Long {
        val durationMs = callbacks.getDurationMs()
        val targetMs = (callbacks.getPositionMs() + deltaMs).coerceAtLeast(0L)
        return if (durationMs > 0L) targetMs.coerceAtMost(durationMs) else targetMs
    }

    private fun updateSeekUi() {
        if (userSeeking || pendingSeekTargetMs >= 0L) return
        updateSeekUiFromTarget(callbacks.getPositionMs().coerceAtLeast(0L), callbacks.getDurationMs())
    }

    private fun updateSeekUiFromTarget(positionMs: Long, durationMs: Long = callbacks.getDurationMs()) {
        if (userSeeking) return
        val safePosition = positionMs.coerceAtLeast(0L)
        val safeDuration = durationMs.coerceAtLeast(0L)
        positionView.text = formatTime(safePosition)
        durationView.text = if (safeDuration > 0L) formatRemaining(safePosition, safeDuration) else "--:--"
        if (safeDuration > 0L) {
            seekBar.max = safeDuration.toInt()
            seekBar.progress = safePosition.coerceAtMost(safeDuration).toInt()
        }
    }

    private fun formatRemaining(positionMs: Long, durationMs: Long): String {
        val remaining = (durationMs - positionMs).coerceAtLeast(0L)
        return "-" + formatTime(remaining)
    }

    /**
     * A diferencia de `updateSeekUi()`, se evalúa siempre (incluso con el OSD oculto): el aviso
     * de siguiente episodio debe verse aunque el usuario no haya mostrado los controles.
     */
    /** Antelación del aviso (ajuste "Aviso de siguiente capítulo"); 0 o menos = no se muestra. */
    var nextEpisodePromptThresholdMs: Long = DEFAULT_NEXT_EPISODE_PROMPT_THRESHOLD_MS

    private fun updateNextEpisodePrompt() {
        if (userSeeking) return
        val thresholdMs = nextEpisodePromptThresholdMs
        val duration = callbacks.getDurationMs()
        val position = callbacks.getPositionMs()
        val remaining = duration - position
        val shouldShow = thresholdMs > 0L &&
            isSeriesContent &&
            callbacks.canGoNextEpisode() &&
            duration > 0L &&
            remaining in 0..thresholdMs
        if (nextEpisodePrompt.isVisible != shouldShow) {
            nextEpisodePrompt.isVisible = shouldShow
            onPromptVisibilityChanged()
        }
    }

    fun hideNextEpisodePrompt() {
        nextEpisodePrompt.isVisible = false
        onPromptVisibilityChanged()
    }

    /** El aviso desapareció estando seleccionado en la barra: la selección vuelve a la barra. */
    private fun onPromptVisibilityChanged() {
        if (!nextEpisodePrompt.isVisible && navZone == NavZone.PROMPT) {
            if (activeMenu == ActiveMenu.BOTTOM) enterProgressZone() else navZone = NavZone.PROGRESS
        }
        updatePromptSelection()
    }

    /**
     * Altura intrínseca del aviso (aunque esté GONE, `measure()` funciona igual) — se mide una
     * sola vez porque su contenido (texto/padding) no cambia, y se usa para centrar su posición
     * respecto al título sin depender de que esté visible en ese instante.
     */
    private val nextEpisodePromptHeightPx: Int by lazy {
        val widthSpec = View.MeasureSpec.makeMeasureSpec(
            root.width.takeIf { it > 0 } ?: root.resources.displayMetrics.widthPixels,
            View.MeasureSpec.AT_MOST
        )
        val heightSpec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        nextEpisodePrompt.measure(widthSpec, heightSpec)
        nextEpisodePrompt.measuredHeight
    }

    /**
     * Con el OSD oculto el aviso descansa en la esquina (el margen fijo del XML). Al mostrarse
     * el OSD, se desplaza hacia arriba hasta quedar centrado a la altura del título — usamos las
     * medidas reales de `osdBottom`/`titleView` (el listener se dispara tras el layout) en vez de
     * un margen fijo estimado.
     */
    private fun updateNextEpisodePromptPosition(osdVisible: Boolean) {
        val targetTranslationY = if (osdVisible && osdBottom.height > 0) {
            val baseMarginPx = (nextEpisodePrompt.layoutParams as? android.view.ViewGroup.MarginLayoutParams)
                ?.bottomMargin ?: 0
            val titleCenterFromBottom = osdBottom.height - osdBottom.paddingTop - (titleView.height / 2f)
            val promptCenterFromBottom = baseMarginPx + (nextEpisodePromptHeightPx / 2f)
            -(titleCenterFromBottom - promptCenterFromBottom)
        } else {
            0f
        }
        nextEpisodePrompt.animate()
            .translationY(targetTranslationY)
            .setDuration(NEXT_EPISODE_PROMPT_MOVE_MS)
            .start()
    }

    private fun formatTime(ms: Long): String {
        val totalSeconds = (ms / 1000).coerceAtLeast(0L)
        val hours = totalSeconds / 3600
        val minutes = (totalSeconds % 3600) / 60
        val seconds = totalSeconds % 60
        return if (hours > 0) {
            String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.ROOT, "%02d:%02d", minutes, seconds)
        }
    }

    private fun updatePlayPauseIcon(playing: Boolean) {
        btnPlayPause.setImageResource(
            if (playing) R.drawable.ph_pause_btn else R.drawable.ph_play_btn
        )
        onPlayingChanged?.invoke(playing)
    }

    // ---- Modo vertical (solo móvil): el panel gris reutiliza la lógica de la barra clásica ----

    /** Vertical: la barra clásica no se abre; sus controles viven en el panel gris. */
    var portraitCompact = false
        set(value) {
            field = value
            if (value) hideAll()
        }

    var onPlayingChanged: ((playing: Boolean) -> Unit)? = null
    var onTracksUpdated: (() -> Unit)? = null
    /** (hay serie, se puede ir al anterior, se puede ir al siguiente). */
    var onEpisodeNavigationChanged: ((series: Boolean, canPrev: Boolean, canNext: Boolean) -> Unit)? = null

    private val progressSection: ViewGroup? = osdBottom.findViewById(R.id.vodProgressSection)
    private val progressSectionHome: ViewGroup? = progressSection?.parent as? ViewGroup
    private val progressSectionHomeIndex: Int = progressSectionHome?.indexOfChild(progressSection) ?: 0
    private val progressSectionPadding = progressSection?.let {
        intArrayOf(it.paddingLeft, it.paddingTop, it.paddingRight, it.paddingBottom)
    }

    /**
     * Vertical: la barra de progreso (con los tiempos) pasa a vivir en el panel gris. Es LA MISMA vista:
     * arrastre, seek y actualización se comparten tal cual. Con `null` vuelve a la barra clásica.
     */
    fun hostProgress(host: ViewGroup?) {
        val section = progressSection ?: return
        val home = progressSectionHome ?: return
        val target = host ?: home
        if (section.parent === target) return
        (section.parent as? ViewGroup)?.removeView(section)
        if (host != null) {
            section.setPadding(0, 0, 0, 0)
            host.addView(section)
        } else {
            progressSectionPadding?.let { section.setPadding(it[0], it[1], it[2], it[3]) }
            home.addView(section, progressSectionHomeIndex.coerceAtMost(home.childCount))
        }
        updateSeekUi()
    }

    fun clickPlayPause() { btnPlayPause.performClick() }
    fun clickRewind() { btnRewind.performClick() }
    fun clickForward() { btnForward.performClick() }
    fun clickPrevEpisode() { btnSkipPrevious.performClick() }
    fun clickNextEpisode() { btnSkipNext.performClick() }

    /** Opciones de subtítulos y su aplicación: la MISMA lógica que el menú clásico. */
    fun subtitleOptions(): List<PlayerTrackOption> =
        PlayerTrackMenuOptions.subtitleOptions(root.context, subtitleTracks)

    fun selectSubtitleOption(option: PlayerTrackOption) {
        if (option.id == -1) playerManager.subtitles.disable()
        else playerManager.subtitles.selectTrack(option.id)
    }

    /** Cierra barra, menús y paneles abiertos (p. ej. al girar el teléfono). */
    fun dismissAll() { hideAll() }

    private fun hideSecondaryPanels() {
        trackMenu.isVisible = false
        settingsPanel.isVisible = false
        syncDelayUi.hide()
    }

    private fun hideAll() {
        activeMenu = ActiveMenu.NONE
        navZone = NavZone.PROGRESS
        // Confirmar cualquier seek pendiente antes de cerrar (el usuario ya vio moverse la barra).
        handler.removeCallbacks(commitSeekRunnable)
        commitSeekRunnable.run()
        scrim.isVisible = false
        osdBottom.isVisible = false
        hideSecondaryPanels()
        handler.removeCallbacks(hideRunnable)
        updatePromptSelection()
    }

    private fun resetAutoHide() {
        handler.removeCallbacks(hideRunnable)
        if (activeMenu == ActiveMenu.SUBTITLES ||
            activeMenu == ActiveMenu.AUDIO ||
            activeMenu == ActiveMenu.VIDEO ||
            activeMenu == ActiveMenu.ASPECT ||
            activeMenu == ActiveMenu.SLEEP_TIMER ||
            activeMenu == ActiveMenu.AUDIO_DELAY ||
            activeMenu == ActiveMenu.SUBTITLE_DELAY ||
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
        private const val PROGRESS_UPDATE_MS = 1_000L
        private const val SEEK_STEP_MS = 10_000L
        private const val SEEK_COMMIT_DEBOUNCE_MS = 350L
        private const val DEFAULT_NEXT_EPISODE_PROMPT_THRESHOLD_MS =
            com.trama.trama.data.local.model.AppConfig.DEFAULT_NEXT_EPISODE_PROMPT_SECONDS * 1_000L
        private const val NEXT_EPISODE_PROMPT_MOVE_MS = 250L
    }
}
