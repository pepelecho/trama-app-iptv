package com.trama.trama.ui.androidtv.activity

import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.widget.Toast
import androidx.core.view.isVisible
import com.trama.trama.ui.androidtv.menu.TvMenuBackdropBlur
import androidx.fragment.app.DialogFragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import com.trama.trama.R
import com.trama.trama.core.util.CatalogDebugLog
import com.trama.trama.TramaApplication
import com.trama.trama.core.util.NetworkAwait
import com.trama.trama.core.util.PerfTrace
import com.trama.trama.core.util.TramaLog
import com.trama.trama.data.local.model.AppConfig
import com.trama.trama.data.repository.PlaylistUpdateCoordinator
import com.trama.trama.databinding.ActivityTvMainBinding
import com.trama.trama.ui.androidtv.epg.EpgGuideFragment
import com.trama.trama.ui.androidtv.epg.EpgGuideViewModel
import com.trama.trama.ui.androidtv.fragment.TvMenuFragment
import com.trama.trama.ui.androidtv.menu.TvMenuHandler
import com.trama.trama.ui.androidtv.navigation.TvMenuDestination
import com.trama.trama.ui.androidtv.navigation.TvNavigationHistory
import com.trama.trama.parental.ParentalControlGate
import com.trama.trama.parental.ParentalControlSession
import com.trama.trama.reminders.ReminderReliabilityHelper
import com.trama.trama.ui.androidtv.reminders.TvExactAlarmPrompt
import com.trama.trama.ui.androidtv.reminders.TvPermissionsDialog
import com.trama.trama.ui.common.TramaAppCompatActivity
import com.trama.trama.ui.launch.AppLifecycle
import com.trama.trama.ui.launch.LastChannelLauncher
import com.trama.trama.ui.launch.RootActivityLaunch
import com.trama.trama.ui.login.WelcomeActivity
import com.trama.trama.ui.navigation.BackNavigationConsumer
import com.trama.trama.ui.player.PlaybackStartSignal
import com.trama.trama.ui.player.model.PlayerChannelItem
import com.trama.trama.ui.navigation.BackPressHelper
import com.trama.trama.tv.TvBackgroundLaunch
import java.lang.ref.WeakReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Activity raíz de Android TV: rail lateral + contenido. Reutiliza
 * [com.trama.trama.core.di.AppContainer] tal cual, igual que la Activity móvil
 * ([com.trama.trama.MainActivity]) — ninguna lógica de negocio se duplica aquí.
 */
class TvMainActivity : TramaAppCompatActivity() {

    private lateinit var binding: ActivityTvMainBinding
    private lateinit var menuHandler: TvMenuHandler
    private lateinit var navigationHistory: TvNavigationHistory

    /** Última vista con foco en el contenido, para restaurarla al salir del rail con RIGHT. */
    private var lastContentFocus: WeakReference<View>? = null

    /** Overlay a pantalla completa (editor de listas): el rail no debe pintar ni recibir foco. */
    private var fullscreenContentOverlayActive = false

    private var confirmExitOnBack = AppConfig.DEFAULT_CONFIRM_EXIT_ON_BACK

    /** Apertura del último canal pedida por una reapertura automática (ver [onNewIntent]). */
    private var autoLaunchJob: Job? = null

    /** Pantalla de permisos abierta (ver [showReminderPermissionPrompts]); se refresca en onResume. */
    private var permissionsDialog: TvPermissionsDialog? = null

    /** Instancia duplicada descartada en [onCreate]: su cierre NO es un cierre de la aplicación. */
    private var redundantInstance = false

    /** Ya ha dejado de verse alguna vez (p. ej. tapada por el reproductor del último canal). */
    private var stoppedSinceCreate = false

    override fun onCreate(savedInstanceState: Bundle?) {
        PerfTrace.mark("TV_ONCREATE_START") // INSTRUMENTACIÓN TEMPORAL
        super.onCreate(savedInstanceState)
        // Lanzamiento de launcher que Android ha resuelto apilando OTRA TvMainActivity encima de
        // la tarea que ya existía (ver RootActivityLaunch): no se monta nada; al terminar queda a
        // la vista la tarea tal cual estaba (reproductor, ficha...). Sin esto, volver a Trama
        // mostraba siempre Inicio y, al salir, aparecía la Trama anterior debajo.
        if (RootActivityLaunch.isRedundantLauncherInstance(this)) {
            TramaLog.d(TAG, "TvMainActivity duplicada sobre la tarea existente: se descarta")
            redundantInstance = true
            finish()
            return
        }
        // Segunda Trama en OTRA tarea (o con otro intent) mientras la primera sigue viva: p. ej. dos
        // arranques casi simultáneos al despertar. Se descarta antes de montar nada (si no, abriría
        // también su propio "último canal": dos reproductores y dos conexiones al proveedor) y se
        // pone delante la que ya existía. Una recreación del sistema (estado guardado) no cuenta.
        if (savedInstanceState == null) {
            AppLifecycle.otherLiveRoot(this)?.let { existing ->
                TramaLog.w(TAG, "Ya hay otra TvMainActivity viva (tarea ${existing.taskId}): esta (tarea $taskId) se descarta")
                redundantInstance = true
                finish()
                AppLifecycle.bringTaskOf(existing, "Trama duplicada descartada")
                return
            }
        }
        TramaLog.d(TAG, "TV Activity created")
        // Arranque limpio (no una recreación): ya empieza en Inicio y ya aplica "último canal".
        if (savedInstanceState == null) AppLifecycle.onRootFreshStart()

        lifecycleScope.launch {
            val hasPlaylists = withContext(Dispatchers.IO) {
                TramaApplication.from(this@TvMainActivity).container.hasPlaylists()
            }

            if (!hasPlaylists) {
                startActivity(Intent(this@TvMainActivity, WelcomeActivity::class.java))
                finish()
                return@launch
            }

            if (isFinishing) return@launch

            // "Abrir el último canal reproducido al abrir la app": misma lógica que MainActivity
            // (móvil). Solo en un arranque real (no al recrearse la Activity por HDMI-CEC, cambio
            // de modo de pantalla, etc.). Se pide ANTES de montar el Home: medido en el Streamer,
            // con el Home montándose a la vez (filas, imágenes, actualizaciones programadas) el
            // startActivity del reproductor tardaba ~1,6 s en ejecutarse; pedido primero, el
            // sistema encola el arranque del reproductor y el Home se monta detrás.
            if (savedInstanceState == null) {
                if (NetworkAwait.hasInternetNow(this@TvMainActivity)) {
                    // También queda en autoLaunchJob: si no, una reapertura automática que llegara
                    // mientras esta apertura sigue en curso (onNewIntent / onAutoLaunchRequested)
                    // no la veía y abría un segundo reproductor.
                    PerfTrace.mark("TV_LAST_CHANNEL_GATE_START") // INSTRUMENTACIÓN TEMPORAL
                    val launchRequestedAt = SystemClock.elapsedRealtime()
                    val job = async { openLastChannelIfEnabled(awaitNetworkMs = 0L) }
                    autoLaunchJob = job
                    val launched = job.await()
                    PerfTrace.mark("TV_JOB_JOIN_RETURNED") // INSTRUMENTACIÓN TEMPORAL
                    // El reproductor ya está pedido: Inicio no se monta por detrás hasta que el canal
                    // arranque (o el usuario vuelva a esta pantalla). Montar Inicio (portada, filas,
                    // imágenes) acaparaba el hilo principal justo en esos segundos y retrasaba el
                    // propio arranque del reproductor.
                    if (launched) awaitFirstChannelOrReturn(launchRequestedAt)
                } else {
                    // Trama abierta sola al encender el televisor, antes de que vuelva la red: el
                    // canal se abre en cuanto haya conexión, sin retener mientras el montaje del Home.
                    PerfTrace.mark("TV_LAST_CHANNEL_GATE_SKIPPED_NO_NETWORK") // INSTRUMENTACIÓN TEMPORAL
                    autoLaunchJob = launch { openLastChannelIfEnabled(AUTO_LAUNCH_NETWORK_WAIT_MS) }
                }
            }
            PerfTrace.mark("SETUP_CONTENT_START") // INSTRUMENTACIÓN TEMPORAL
            setupContent(savedInstanceState)
            PerfTrace.mark("SETUP_CONTENT_END") // INSTRUMENTACIÓN TEMPORAL
            runScheduledUpdates()
            // Permiso de alarmas exactas (SCHEDULE_EXACT_ALARM): en TV nadie lo pedía (el asistente
            // de fiabilidad de recordatorios solo está enganchado a MainActivity, la UI móvil).
            // Se propone una vez por arranque real (no al recrearse la Activity) y cada vez que el
            // usuario activa un recordatorio (ReminderManager.toggle -> setupPrompts), mientras el
            // usuario no lo haya silenciado con "Ahora no".
            if (savedInstanceState == null) {
                // El permiso para mostrar avisos fuera de Trama solo se propone al arrancar si ya
                // hay algún recordatorio puesto, o alguna opción que lo necesita activada (p. ej.
                // traída por un respaldo restaurado): a quien no los usa no se le pide nada.
                val container = TramaApplication.from(this@TvMainActivity).container
                val hasReminders = withContext(Dispatchers.IO) {
                    runCatching { container.myListRepository.hasAnyReminderAlarms() }.getOrDefault(false)
                }
                val tvPrefs = container.tvDevicePrefs
                val needsOverlay = hasReminders || tvPrefs.openOnBoot || tvPrefs.openAfterWake || tvPrefs.reminderWakeFromSleep
                binding.root.post { showReminderPermissionPrompts(includeOverlay = needsOverlay) }
            }
        }
        lifecycleScope.launch {
            ReminderReliabilityHelper.setupPrompts.collect {
                showReminderPermissionPrompts(includeOverlay = true)
            }
        }
    }

    /**
     * Espera, como mucho [HOME_MOUNT_DEFER_MAX_MS], a que el último canal llegue a reproducirse o
     * a que el usuario vuelva a esta pantalla (cerró el reproductor antes de que arrancara).
     */
    private suspend fun awaitFirstChannelOrReturn(launchRequestedAt: Long) {
        withTimeoutOrNull(HOME_MOUNT_DEFER_MAX_MS) {
            while (true) {
                if (PlaybackStartSignal.playedSince(launchRequestedAt)) break
                if (stoppedSinceCreate && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) break
                delay(HOME_MOUNT_DEFER_POLL_MS)
            }
        }
        PerfTrace.mark("TV_HOME_MOUNT_RELEASED") // INSTRUMENTACIÓN TEMPORAL
    }

    /** Permisos de los recordatorios en TV en una única pantalla ([TvPermissionsDialog]): alarmas
     *  exactas y "Mostrar sobre otras aplicaciones" (avisos con otra app o el inicio de Google TV a
     *  la vista). Si ya está abierta, solo se actualiza (nunca dos a la vez). */
    private fun showReminderPermissionPrompts(includeOverlay: Boolean) {
        val open = permissionsDialog
        if (open != null && open.isShowing) {
            open.refresh()
            return
        }
        permissionsDialog = TvPermissionsDialog.showIfNeeded(this, includeOverlay)
    }

    override fun onResume() {
        super.onResume()
        TvExactAlarmPrompt.onReturned(this)
        // Vuelta de Ajustes: la pantalla de permisos relee el estado real de cada permiso.
        permissionsDialog?.refresh()
        consumeLifecycleLaunches()
    }

    /** Lo mismo, cuando la decisión llega con esta pantalla ya a la vista (sin un onResume después). */
    fun onAutoLaunchRequested() = consumeLifecycleLaunches()

    /**
     * Aperturas que el ciclo de vida (AppLifecycle) deja pendientes para cuando esta pantalla esté
     * a la vista, en esta misma instancia:
     *  - suspensión con un canal protegido en pantalla (su reproductor ya se cerró): el siguiente
     *    canal sin PIN. Manda sobre la otra: acaba igualmente en un canal en directo.
     *  - entrada limpia tras una suspensión: "abrir el último canal" como en un arranque.
     */
    private fun consumeLifecycleLaunches() {
        val protectedChannel = AppLifecycle.consumeProtectedSkip()
        if (protectedChannel != null) {
            AppLifecycle.consumeAutoLaunch()
            startAutoLaunch(onlyWhileVisible = true, afterProtected = protectedChannel)
        } else if (AppLifecycle.consumeAutoLaunch()) {
            startAutoLaunch(onlyWhileVisible = true)
        }
    }

    /**
     * [onlyWhileVisible]: la apertura espera a la red unos segundos; si para entonces Inicio ya no
     * está a la vista (al despertar, Google TV pone su pantalla de inicio encima al instante), NO
     * se abre el reproductor por encima de otra app: queda pendiente para cuando Inicio vuelva a verse.
     * [afterProtected]: en vez del último canal, el siguiente sin PIN a partir de ese canal.
     */
    private fun startAutoLaunch(onlyWhileVisible: Boolean = false, afterProtected: PlayerChannelItem? = null) {
        // Una sola apertura aunque coincidan varias peticiones: nunca dos reproductores apilados.
        if (autoLaunchJob?.isActive == true) {
            afterProtected?.let(AppLifecycle::rearmProtectedSkip)
            return
        }
        // Recién despertado de la suspensión la red tarda unos segundos en volver.
        autoLaunchJob = lifecycleScope.launch {
            val visible = { lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) }
            val canLaunchNow = if (onlyWhileVisible) visible else null
            val launched = if (afterProtected != null) {
                LastChannelLauncher.launchNextAfterProtected(
                    activity = this@TvMainActivity,
                    configRepository = TramaApplication.from(this@TvMainActivity).container.configRepository,
                    protectedChannel = afterProtected,
                    awaitNetworkMs = AUTO_LAUNCH_NETWORK_WAIT_MS,
                    canLaunchNow = canLaunchNow ?: { true }
                )
            } else {
                openLastChannelIfEnabled(AUTO_LAUNCH_NETWORK_WAIT_MS, canLaunchNow = canLaunchNow)
            }
            // Solo si NO se llegó a abrir por haber dejado de verse (abierto = la raíz ya no está delante).
            if (onlyWhileVisible && !launched && !visible()) {
                if (afterProtected != null) AppLifecycle.rearmProtectedSkip(afterProtected) else AppLifecycle.rearmAutoLaunch()
            }
        }
    }

    /**
     * Vuelta a Inicio pedida por el ciclo de vida (suspensión), en ESTA instancia: sin lanzar
     * ninguna Activity. `false` si el contenido aún no está montado; en ese caso la petición
     * sigue apuntada y la recoge [setupContent].
     */
    fun showHomeFromLifecycle(): Boolean {
        if (!::binding.isInitialized || !::navigationHistory.isInitialized || isFinishing || isDestroyed) return false
        supportFragmentManager.fragments
            .filterIsInstance<DialogFragment>()
            .forEach { it.dismissAllowingStateLoss() }
        val current = TvMenuDestination.fromFragment(
            supportFragmentManager.findFragmentById(R.id.tvContentContainer)
        )
        val alreadyHome = current == TvMenuDestination.HOME && !fullscreenContentOverlayActive
        setFullscreenContentOverlay(false)
        navigationHistory = TvNavigationHistory(TvMenuDestination.HOME)
        // Ya en Inicio (lo habitual: se durmió viendo un canal abierto desde Inicio): no se
        // recarga la sección, solo se olvida el historial de secciones.
        if (alreadyHome) return true
        lastContentFocus = null
        openDestination(TvMenuDestination.HOME, recordHistory = false)
        return true
    }

    /**
     * El televisor se ha suspendido con un canal PROTEGIDO en reproducción (ver AppLifecycle): la
     * guía TV no debe seguir señalando ese canal. Su posición vive en [EpgGuideViewModel], de esta
     * Activity; se devuelve a la inicial y, si la guía es la sección que hay debajo, se recarga para
     * que su pantalla (lista de categorías incluida) arranque de ese estado. Nada más toca la guía.
     */
    fun resetGuidePositionFromLifecycle() {
        if (isFinishing || isDestroyed) return
        val factory = TramaApplication.from(this).container.epgGuideViewModelFactory()
        ViewModelProvider(this, factory)[EpgGuideViewModel::class.java].resetToInitialPosition()
        if (!::binding.isInitialized || !::navigationHistory.isInitialized) return
        val current = supportFragmentManager.findFragmentById(R.id.tvContentContainer)
        if (current is EpgGuideFragment) {
            lastContentFocus = null
            openDestination(TvMenuDestination.TV, recordHistory = false)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        AppLifecycle.logNewIntent(this, intent)
        // Reapertura automática (boot/wake, ver TvBackgroundLaunch.launchHome) sobre una
        // instancia ya viva: aquí NO se pasa por onCreate (la tarea se reutiliza), así que sin
        // esto "abrir último canal al iniciar" nunca se aplicaba en ese camino -- la app
        // "reaparecía" pero el canal no se reproducía. Mismo criterio que onCreate: solo en un
        // arranque real, no en cualquier onNewIntent.
        if (!intent.getBooleanExtra(TvBackgroundLaunch.EXTRA_AUTO_LAUNCH, false)) return
        AppLifecycle.consumeAutoLaunch()
        startAutoLaunch()
    }

    private suspend fun openLastChannelIfEnabled(awaitNetworkMs: Long, canLaunchNow: (() -> Boolean)? = null): Boolean {
        val container = TramaApplication.from(this).container
        return PerfTrace.span("TV_OPEN_LAST_CHANNEL_IF_ENABLED") { // INSTRUMENTACIÓN TEMPORAL
            LastChannelLauncher.launchIfEnabled(
                activity = this,
                configRepository = container.configRepository,
                lastPlayedChannelStore = container.lastPlayedChannelStore,
                awaitNetworkMs = awaitNetworkMs,
                canLaunchNow = canLaunchNow ?: { true }
            )
        }
    }

    override fun onDestroy() {
        // Cierre real de la aplicación (Salir, temporizador de apagado, BACK hasta salir): la
        // autorización del PIN de canal es de sesión y no debe sobrevivir. Una recreación por
        // cambio de configuración (HDMI-CEC, modo de pantalla) no es un cierre.
        if (isFinishing && !redundantInstance) ParentalControlSession.reset()
        permissionsDialog?.dismiss()
        permissionsDialog = null
        super.onDestroy()
    }

    override fun onStop() {
        stoppedSinceCreate = true
        super.onStop()
        // El rail expandido depende del foco; al ir a segundo plano no debe quedarse "abierto".
        if (!isChangingConfigurations() && ::menuHandler.isInitialized) {
            menuHandler.collapseForBackground()
        }
    }

    private fun setupContent(savedInstanceState: Bundle?) {
        binding = ActivityTvMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        navigationHistory = TvNavigationHistory(TvMenuDestination.HOME)
        observeExitConfirmSetting()
        setupBackHandling()
        // Recreada por Android tras una suspensión (o suspensión que llegó antes de montar el
        // contenido): toca Inicio, no la sección que el FragmentManager acaba de restaurar.
        val homeAfterSuspend = AppLifecycle.consumePendingHomeForRoot()

        supportFragmentManager.executePendingTransactions()
        binding.tvMenuFragment.post {
            setupMenu()
            if (savedInstanceState == null || homeAfterSuspend) {
                navigateToDestination(TvMenuDestination.HOME, recordHistory = false)
                TramaLog.d(TAG, "TV Home opened")
            } else {
                // La Activity se ha recreado (frecuente en TV: HDMI-CEC, cambios de modo de
                // pantalla, vuelta de segundo plano...). El FragmentManager ya restauró solo el
                // fragmento de contenido; navigationHistory y el rail se reconstruyen desde cero
                // y por defecto "creen" que seguimos en HOME. Sin esto, el rail vuelve a abrirse
                // siempre en HOME (o en el último ítem con foco antes de recrearse) en vez de en
                // la página real en la que está el usuario.
                val restoredDestination = TvMenuDestination.fromFragment(
                    supportFragmentManager.findFragmentById(R.id.tvContentContainer)
                ) ?: TvMenuDestination.HOME
                navigationHistory.navigateTo(restoredDestination, recordHistory = false)
                menuHandler.selectMenu(restoredDestination)
            }
            // El rail arranca colapsado: el foco inicial va al contenido, no al menú.
            binding.tvContentContainer.post { restoreContentFocus() }
        }
    }

    private fun runScheduledUpdates() {
        lifecycleScope.launch {
            // Deja pasar el primer zapeo antes de competir por red con actualizaciones de fondo
            // no urgentes (playlists/EPG). Sin esto, en un arranque en frío real (reinstalación,
            // reinicio del dispositivo) esta comprobación coincide con el primer intento de
            // conexión del canal y puede retrasarlo varios segundos. Mismo orden de magnitud que
            // StreamStallWatchdog.startupGraceMs, que ya asume ~10s de margen tras un arranque.
            // Salvo que haya una lista SIN catálogo (backup recién restaurado, instalación nueva):
            // ahí no hay ningún canal que proteger y la espera solo dejaba la app 10 s vacía y sin
            // el aviso de sincronización, que nace con la propia actualización.
            val coordinator = TramaApplication.from(this@TvMainActivity).container.playlistUpdateCoordinator
            val syncPending = withContext(Dispatchers.IO) {
                runCatching { coordinator.hasPendingInitialSync() }.getOrDefault(false)
            }
            val lowRam = runCatching {
                (getSystemService(ACTIVITY_SERVICE) as? android.app.ActivityManager)?.isLowRamDevice
            }.getOrNull()
            CatalogDebugLog.catalog(
                "app launch (TV) syncPending=$syncPending lowRamDevice=$lowRam " +
                    "startupDelayMs=${if (syncPending) 0 else SCHEDULED_UPDATES_STARTUP_DELAY_MS}"
            )
            if (!syncPending) delay(SCHEDULED_UPDATES_STARTUP_DELAY_MS)
            val hadFailure = withContext(Dispatchers.IO) {
                coroutineScope {
                    val playlistFailed = async {
                        TramaApplication.from(this@TvMainActivity)
                            .container
                            .playlistUpdateCoordinator
                            .runDueUpdates(PlaylistUpdateCoordinator.Trigger.APP_LAUNCH)
                    }.await()
                    launch {
                        TramaApplication.from(this@TvMainActivity)
                            .container
                            .epgUpdateCoordinator
                            .runDueUpdates(onAppLaunch = true)
                    }
                    playlistFailed
                }
            }
            if (hadFailure) {
                Toast.makeText(
                    this@TvMainActivity,
                    R.string.playlist_update_connection_error,
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    private fun observeExitConfirmSetting() {
        lifecycleScope.launch {
            TramaApplication.from(this@TvMainActivity).container.configRepository.configFlow.collect { config ->
                confirmExitOnBack = config.confirmExitOnBack
            }
        }
    }

    private fun setupMenu() {
        val menuFragment =
            supportFragmentManager.findFragmentById(R.id.tvMenuFragment) as TvMenuFragment
        menuHandler = TvMenuHandler(
            binding = menuFragment.binding,
            onMenuSelected = { destination ->
                lastContentFocus = null
                navigateToDestination(destination)
                // Tras elegir sección, devolver el foco al contenido para dejar el rail cerrado.
                binding.tvContentContainer.post { restoreContentFocus() }
            },
            onNavigateRightToContent = ::restoreContentFocus,
            // Atenúa el contenido del hero bajo la columna del menú solo mientras el rail está
            // abierto. Mismo criterio de visibilidad que el fondo del rail; no mueve nada.
            onExpandedChanged = { expanded ->
                applyMenuBackdrop(expanded)
            },
            // Fondo del menú (cristal + velo del hero): instantáneo al abrir; al cerrar solo la
            // zona del logo se desvanece despacio para que no pise el texto mientras se borra.
            onBackdropAlpha = { a, logoOnly ->
                // El velo del hero (bajo toda la columna) no tiene zona de logo: se va al instante.
                binding.tvMenuHeroScrim.alpha = a
                binding.tvMenuHeroScrim.isVisible = a > 0.001f && !logoOnly
                TvMenuBackdropBlur.apply(binding.tvContentContainer, a, logoOnly = logoOnly)
            }
        )
    }

    private var menuExpanded = false
    private var heroTextDimListener: android.view.ViewTreeObserver.OnGlobalLayoutListener? = null
    private var brandShowFull: Boolean? = null
    private var brandAppliedMenu: Boolean? = null
    private var brandPending: Boolean? = null

    /**
     * Cristal esmerilado tras el menú abierto: desenfoca el contenido de la izquierda. El logo de
     * marca ya no vive en el hero sino en una capa propia por encima del rail (ver
     * [updateBrandLogo]), así que no se desenfoca ni se duplica.
     */
    private fun applyMenuBackdrop(expanded: Boolean) {
        menuExpanded = expanded
        // El texto del hero que queda bajo la columna del menú compite con las etiquetas: se
        // atenúa mientras el menú está abierto (también en las páginas que el carrusel vaya
        // mostrando) y se restaura al cerrarlo.
        syncHeroTextDim()
        if (heroTextDimListener == null) {
            heroTextDimListener = android.view.ViewTreeObserver.OnGlobalLayoutListener {
                syncHeroTextDim()
                heroLogoViews.clear()
                collectHeroLogos(binding.tvContentContainer)
                updateBrandLogo()
            }
            binding.tvContentContainer.viewTreeObserver.addOnGlobalLayoutListener(heroTextDimListener)
            // El scroll vertical no dispara layout: se revisa en cada fotograma, solo sobre los
            // logos de hero ya localizados (como mucho una decena de vistas).
            binding.tvContentContainer.viewTreeObserver.addOnPreDrawListener {
                if (heroLogoViews.isNotEmpty()) updateBrandLogo()
                true
            }
        }
        updateBrandLogo()
    }

    /**
     * Logo de marca único, siempre sobre el menú (no cambia de sitio). Dos estados: «Trama.»
     * completo (menú abierto, o hero del carrusel a la vista) y «Tr.» (hero fuera y menú cerrado).
     * El cambio es una animación de escritura. Los cambios provocados por el hero esperan
     * [BRAND_DEBOUNCE_MS] de estabilidad; los del menú se aplican al instante.
     */
    private fun updateBrandLogo() {
        val logo = binding.tvMenuLogoOverlay
        logo.isVisible = !fullscreenContentOverlayActive
        if (!logo.isVisible) {
            logo.removeCallbacks(brandDebounce)
            brandShowFull = null
            brandAppliedMenu = null
            return
        }
        val showFull = menuExpanded || anyHeroLogoInView() || heroExpectedButNotLoaded()
        if (showFull == brandShowFull) {
            logo.removeCallbacks(brandDebounce)
            brandPending = null
            return
        }
        if (brandShowFull == null) {
            // Primera vez: sin animación, directamente en su estado.
            brandShowFull = showFull
            brandAppliedMenu = menuExpanded
            logo.snapTo(if (showFull) 1f else 0f)
        } else if (menuExpanded != brandAppliedMenu) {
            logo.removeCallbacks(brandDebounce)
            brandPending = null
            applyBrandState(showFull)
        } else if (brandPending != showFull) {
            brandPending = showFull
            logo.removeCallbacks(brandDebounce)
            logo.postDelayed(brandDebounce, BRAND_DEBOUNCE_MS)
        }
    }

    private val brandDebounce = Runnable {
        brandPending?.let { applyBrandState(it) }
        brandPending = null
    }

    private fun applyBrandState(showFull: Boolean) {
        brandShowFull = showFull
        brandAppliedMenu = menuExpanded
        binding.tvMenuLogoOverlay.animateTo(if (showFull) 1f else 0f, if (showFull) LOGO_WRITE_MS else LOGO_ERASE_MS)
    }

    private val heroLogoViews = mutableListOf<View>()

    /**
     * En Inicio el hero tarda unos instantes en existir (arranque en frío o al volver a la
     * sección). Mientras no hay ninguno se da por visible, para no enseñar el monograma «Tr.» un
     * momento y cambiarlo después por el logo completo.
     */
    private var heroSeenIn: androidx.fragment.app.Fragment? = null

    /** Inicio ya sabe que no habra hero (carrusel vacio): el logo de marca no debe esperarlo. */
    private var homeHeroEmpty = false

    fun setHomeHeroEmpty(empty: Boolean) {
        if (homeHeroEmpty == empty) return
        homeHeroEmpty = empty
        updateBrandLogo()
    }

    private fun heroExpectedButNotLoaded(): Boolean {
        if (homeHeroEmpty) return false
        val fragment = supportFragmentManager.findFragmentById(R.id.tvContentContainer)
        if (heroLogoViews.isNotEmpty()) {
            heroSeenIn = fragment
            return false
        }
        // Si el hero ya existió en esta pantalla y ahora no está, es que se ha ido de vista.
        if (fragment != null && heroSeenIn === fragment) return false
        return fragment == null || TvMenuDestination.fromFragment(fragment) == TvMenuDestination.HOME
    }

    private fun collectHeroLogos(view: View) {
        if (view.id == R.id.heroLogo) heroLogoViews.add(view)
        if (view is android.view.ViewGroup) {
            for (i in 0 until view.childCount) collectHeroLogos(view.getChildAt(i))
        }
    }

    /** ¿Hay algún logo de hero completamente a la vista en la mitad izquierda de la pantalla? */
    private fun anyHeroLogoInView(): Boolean {
        val r = android.graphics.Rect()
        return heroLogoViews.any { v ->
            v.isAttachedToWindow && v.isShown && v.getGlobalVisibleRect(r) && r.top >= 0 &&
                r.height() >= v.height - 2 && r.left < v.resources.displayMetrics.widthPixels / 2
        }
    }

    /** Atenúa (menú abierto) o restaura (cerrado) todos los textos de hero presentes en el árbol. */
    private fun syncHeroTextDim() {
        val target = if (menuExpanded) HERO_TEXT_DIM_ALPHA else 1f
        forEachViewWithId(binding.tvContentContainer, R.id.heroTextContainer) { v ->
            if (v.alpha != target) v.alpha = target
        }
    }

    private fun forEachViewWithId(view: View, id: Int, action: (View) -> Unit) {
        if (view.id == id) action(view)
        if (view is android.view.ViewGroup) {
            for (i in 0 until view.childCount) forEachViewWithId(view.getChildAt(i), id, action)
        }
    }

    private fun navigateToDestination(destination: TvMenuDestination, recordHistory: Boolean = true) {
        if (destination == TvMenuDestination.SETTINGS) {
            ParentalControlGate.requestSettingsAccess(
                activity = this,
                onGranted = { openDestination(destination, recordHistory) },
                onDenied = {
                    if (::menuHandler.isInitialized) {
                        menuHandler.selectMenu(navigationHistory.currentDestination)
                    }
                }
            )
            return
        }
        openDestination(destination, recordHistory)
    }

    private fun openDestination(destination: TvMenuDestination, recordHistory: Boolean) {
        if (isFinishing || isDestroyed) return
        navigationHistory.navigateTo(destination, recordHistory = recordHistory)
        val transaction = supportFragmentManager.beginTransaction()
            .replace(R.id.tvContentContainer, destination.createFragment())
        // Tras parental / post() la Activity puede haber pasado por onSaveInstanceState.
        if (supportFragmentManager.isStateSaved) {
            transaction.commitAllowingStateLoss()
        } else {
            transaction.commit()
        }

        if (::menuHandler.isInitialized) {
            menuHandler.selectMenu(destination)
        }
        TramaLog.d(TAG, "TV section changed: $destination")
    }

    /** D-pad LEFT desde el primer ítem de una fila (o desde el Hero): el rail debe ser
     * siempre alcanzable, igual que con BACK cuando el contenido tiene el foco. */
    fun focusRailMenu() {
        if (fullscreenContentOverlayActive) return
        rememberContentFocus()
        if (::menuHandler.isInitialized) {
            menuHandler.focusSelectedItem()
        }
    }

    /** La banda de sincronización tapa los botones del asistente de AÑADIR lista, que ya
     * muestra su propio estado de guardado. En Editar lista sí debe verse, igual que en el
     * resto de la app. */
    fun setSyncBannerSuppressed(suppressed: Boolean) {
        if (!::binding.isInitialized) return
        binding.tvSyncBanner.suppressed = suppressed
    }

    /**
     * Overlay a pantalla completa dentro del contenido (editor de listas / wizard):
     * eleva el contenido por encima del rail y saca el menú de la cadena de foco.
     * Al desactivar, restaura elevation y navegación del rail.
     */
    fun setFullscreenContentOverlay(active: Boolean) {
        if (!::binding.isInitialized) return
        fullscreenContentOverlayActive = active
        val menuElevationPx = resources.getDimension(R.dimen.tv_menu_elevation)
        val overlayElevationPx = resources.getDimension(R.dimen.tv_fullscreen_content_overlay_elevation)
        binding.tvContentContainer.elevation = if (active) overlayElevationPx else 0f
        binding.tvMenuFragment.elevation = if (active) 0f else menuElevationPx
        if (::menuHandler.isInitialized) {
            menuHandler.setFocusParticipationEnabled(!active)
        }
        updateBrandLogo()
        if (active) {
            // El foco no debe quedarse en el rail al abrir el overlay.
            currentFocus?.takeIf { it.isDescendantOf(binding.tvMenuFragment) }?.clearFocus()
        }
    }

    private fun rememberContentFocus() {
        val focused = currentFocus ?: return
        if (focused.isDescendantOf(binding.tvContentContainer)) {
            lastContentFocus = WeakReference(focused)
        }
    }

    private fun restoreContentFocus() {
        val saved = lastContentFocus?.get()
        if (saved != null && saved.isVisible && saved.isAttachedToWindow && saved.isFocusable) {
            if (saved.requestFocus()) return
        }
        if (binding.tvContentContainer.requestFocus()) return
        // Sin nada guardado que restaurar, un solo intento ciego fallaba cuando el contenido
        // (p. ej. Inicio de TV sin Hero por no haber VOD) aún no tiene ningún hijo focusable en
        // este instante -- la fila de canales llega después, tras resolver E/S. Antes el Hero
        // siempre estaba disponible de forma síncrona y este intento único nunca fallaba. Sin
        // reintento, el mando se quedaba sin nada enfocado para siempre: nadie vuelve a pedirlo.
        retryContentFocus()
    }

    private fun retryContentFocus(attemptsLeft: Int = CONTENT_FOCUS_RETRY_ATTEMPTS) {
        if (attemptsLeft <= 0) return
        binding.tvContentContainer.postDelayed({
            if (!::binding.isInitialized || isFinishing || isDestroyed) return@postDelayed
            if (binding.tvContentContainer.requestFocus()) return@postDelayed
            retryContentFocus(attemptsLeft - 1)
        }, CONTENT_FOCUS_RETRY_DELAY_MS)
    }

    private fun View.isDescendantOf(ancestor: View): Boolean {
        var current: View? = this
        while (current != null) {
            if (current === ancestor) return true
            current = current.parent as? View
        }
        return false
    }

    private fun contentBackConsumer(): BackNavigationConsumer? =
        supportFragmentManager.findFragmentById(R.id.tvContentContainer) as? BackNavigationConsumer

    private fun setupBackHandling() {
        BackPressHelper.setupExitBehavior(
            activity = this,
            isMenuOpen = { false },
            closeMenu = { },
            canGoBackContent = {
                val content = contentBackConsumer()
                when {
                    content?.canHandleBack() == true -> true
                    !::menuHandler.isInitialized -> false
                    !menuHandler.isMenuFocused() -> true
                    else -> false
                }
            },
            goBackContent = {
                val content = contentBackConsumer()
                when {
                    content?.canHandleBack() == true -> content.handleBack()
                    ::menuHandler.isInitialized -> {
                        rememberContentFocus()
                        menuHandler.focusSelectedItem()
                    }
                }
            },
            // Con el rail enfocado estamos listos para salir (mismo momento que antes usaba
            // moveTaskToBack directo).
            isAtRoot = { !::menuHandler.isInitialized || menuHandler.isMenuFocused() },
            confirmExitOnBack = { confirmExitOnBack },
            // Cierre REAL: antes moveTaskToBack() dejaba Trama siempre viva en segundo plano. Ahora
            // se termina la Activity raíz y se quita la tarea (el proceso queda en caché del
            // sistema hasta que Android lo recicle; los servicios de grabación/recordatorios no
            // dependen de la Activity). Solo el vigilante opcional del modo suspensión
            // (TvWakeWatchService) sigue vivo a propósito cuando el usuario lo activa.
            onExit = {
                // Salida real pedida por el usuario: nada automático (p. ej. la vigilancia del
                // despertar) debe interpretarla como "Trama tapada" y volver a abrirla.
                AppLifecycle.markUserExit()
                finishAndRemoveTask()
            }
        )
    }

    companion object {
        private const val HERO_TEXT_DIM_ALPHA = 0.22f
        private const val LOGO_WRITE_MS = 800L
        /** Salida más rápida que la entrada: «Trama.» es más ancho que el rail y no debe quedarse sobre el contenido. */
        private const val LOGO_ERASE_MS = 550L
        private const val BRAND_DEBOUNCE_MS = 120L
        private const val TAG = "TvMainActivity"
        private const val CONTENT_FOCUS_RETRY_DELAY_MS = 100L
        private const val CONTENT_FOCUS_RETRY_ATTEMPTS = 20
        private const val SCHEDULED_UPDATES_STARTUP_DELAY_MS = 10_000L
        private const val AUTO_LAUNCH_NETWORK_WAIT_MS = 10_000L
        private const val HOME_MOUNT_DEFER_MAX_MS = 8_000L
        private const val HOME_MOUNT_DEFER_POLL_MS = 100L
    }
}
