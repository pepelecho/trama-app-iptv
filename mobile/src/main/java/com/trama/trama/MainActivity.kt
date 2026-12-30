package com.trama.trama

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import com.trama.trama.ui.common.TramaAppCompatActivity
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.trama.trama.databinding.ActivityMainBinding
import com.trama.trama.ui.fragments.MenuFragment
import com.trama.trama.ui.login.WelcomeActivity
import com.trama.trama.ui.menu.MenuHandler
import com.trama.trama.ui.navigation.BackNavigationConsumer
import com.trama.trama.ui.navigation.BackPressHelper
import com.trama.trama.ui.navigation.MainNavigationHistory
import com.trama.trama.ui.navigation.MenuDestination
import com.trama.trama.parental.ParentalControlGate
import com.trama.trama.parental.ParentalControlSession
import com.trama.trama.core.util.AppLocale
import com.trama.trama.core.util.NotificationPermissionHelper
import com.trama.trama.core.util.PerfTrace
import com.trama.trama.recording.RecordingAlarmContract
import com.trama.trama.reminders.ReminderNotificationHelper
import com.trama.trama.reminders.ReminderReliabilityDialog
import com.trama.trama.reminders.ReminderReliabilityHelper
import com.trama.trama.data.repository.PlaylistUpdateCoordinator
import com.trama.trama.data.local.model.AppConfig
import com.trama.trama.ui.catalog.CatalogLoadSupervisor
import com.trama.trama.ui.launch.AppLifecycle
import com.trama.trama.ui.launch.LastChannelLauncher
import com.trama.trama.ui.launch.RootActivityLaunch
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : TramaAppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var menuHandler: MenuHandler
    private lateinit var navigationHistory: MainNavigationHistory
    private var isContentReady = false
    private var pendingFirstLaunchNotificationRequest = false
    private var confirmExitOnBack = AppConfig.DEFAULT_CONFIRM_EXIT_ON_BACK
    private var lastChannelLaunchAttempted = false

    /** Instancia duplicada descartada en [onCreate]: su cierre NO es un cierre de la aplicación. */
    private var redundantInstance = false

    private val requestNotificationPermission: ActivityResultLauncher<String> =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            onNotificationPermissionResult()
        }

    private val launchReminderSetupStep: ActivityResultLauncher<Intent> =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            onReminderSetupStepResult()
        }

    private val reminderSetupLaunchers: ReminderReliabilityHelper.SetupLaunchers
        get() = ReminderReliabilityHelper.SetupLaunchers(
            notifications = requestNotificationPermission,
            settings = launchReminderSetupStep
        )

    private fun onNotificationPermissionResult() {
        pendingFirstLaunchNotificationRequest = false
        NotificationPermissionHelper.markRequested(this)
        ReminderReliabilityHelper.onSetupStepReturned(this, reminderSetupLaunchers)
        ReminderReliabilityHelper.promptFirstLaunchSetupIfNeeded(this)
    }

    private fun onReminderSetupStepResult() {
        ReminderReliabilityHelper.onSetupStepReturned(this, reminderSetupLaunchers)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        PerfTrace.mark("MOBILE_ONCREATE_START") // INSTRUMENTACIÓN TEMPORAL
        val splashScreen = installSplashScreen()
        splashScreen.setKeepOnScreenCondition { !isContentReady && !isFinishing }

        super.onCreate(savedInstanceState)

        // Lanzamiento de launcher que Android ha resuelto apilando OTRA MainActivity encima de la
        // tarea que ya existía (ver RootActivityLaunch): no se monta nada; al terminar queda a la
        // vista la tarea tal cual estaba (reproductor, ficha...).
        if (RootActivityLaunch.isRedundantLauncherInstance(this)) {
            redundantInstance = true
            finish()
            return
        }
        // Segunda Trama en otra tarea mientras la primera sigue viva (ver TvMainActivity): se
        // descarta antes de montar nada y se pone delante la que ya existía.
        if (savedInstanceState == null) {
            AppLifecycle.otherLiveRoot(this)?.let { existing ->
                redundantInstance = true
                finish()
                AppLifecycle.bringTaskOf(existing, "Trama duplicada descartada")
                return
            }
        }

        // En TV la raíz es TvMainActivity (LEANBACK_LAUNCHER), pero hay quien abre la Activity
        // LAUNCHER de móvil: el botón "Abrir" del instalador tras una actualización
        // (`getLaunchIntentForPackage` no mira LEANBACK_LAUNCHER), el Run de Android Studio, la
        // ficha de la app en Ajustes... Sin esto se veía la interfaz de móvil en la tele.
        //  - Encima de una tarea de Trama que ya existía: se termina y queda a la vista tal cual.
        //  - Tarea nueva: se sustituye entera por TvMainActivity con el mismo intent que el
        //    launcher de TV (ver RootActivityLaunch), para que la tarea nazca con ese intent base.
        if (AppLocale.isTelevision(this)) {
            redundantInstance = true
            if (isTaskRoot) {
                startActivity(
                    RootActivityLaunch.intent(this)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                )
            }
            finish()
            return
        }

        lifecycleScope.launch {
            val hasPlaylists = withContext(Dispatchers.IO) {
                TramaApplication.from(this@MainActivity).container.hasPlaylists()
            }

            if (!hasPlaylists) {
                startActivity(Intent(this@MainActivity, WelcomeActivity::class.java))
                finish()
                return@launch
            }

            if (isFinishing) return@launch

            PerfTrace.mark("SETUP_CONTENT_START") // INSTRUMENTACIÓN TEMPORAL
            setupMainContent(savedInstanceState)
            PerfTrace.mark("SETUP_CONTENT_END") // INSTRUMENTACIÓN TEMPORAL
            maybeLaunchLastChannel(savedInstanceState)
            runScheduledPlaylistUpdates()
            isContentReady = true
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_PENDING_FIRST_LAUNCH_NOTIFICATION, pendingFirstLaunchNotificationRequest)
    }

    private fun setupMainContent(savedInstanceState: Bundle?) {
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        pendingFirstLaunchNotificationRequest =
            savedInstanceState?.getBoolean(STATE_PENDING_FIRST_LAUNCH_NOTIFICATION, false) ?: false

        ReminderNotificationHelper.ensureChannel(this)
        initComponents()
        initListeners()
        requestNotificationPermissionIfNeeded()
        initUi(savedInstanceState)

        BackPressHelper.setupExitBehavior(
            this,
            { menuHandler.menuOpen },
            { menuHandler.closeMenu() },
            { canNavigateBack() },
            { navigateBack() },
            { navigationHistory.isAtRoot() },
            { confirmExitOnBack }
        )

        supportFragmentManager.addOnBackStackChangedListener {
            updateMenuHighlight()
        }
    }

    private fun initComponents() = Unit

    private fun initListeners() {
        lifecycleScope.launch {
            TramaApplication.from(this@MainActivity).container.configRepository.configFlow.collect { config ->
                confirmExitOnBack = config.confirmExitOnBack
            }
        }
        lifecycleScope.launch {
            ReminderReliabilityHelper.setupPrompts.collect {
                if (!isFinishing && !isDestroyed) {
                    ReminderReliabilityDialog.show(this@MainActivity, reminderSetupLaunchers)
                }
            }
        }
    }

    private fun maybeLaunchLastChannel(savedInstanceState: Bundle?) {
        if (savedInstanceState != null || lastChannelLaunchAttempted) return
        lastChannelLaunchAttempted = true
        lifecycleScope.launch {
            val container = TramaApplication.from(this@MainActivity).container
            LastChannelLauncher.launchIfEnabled(
                activity = this@MainActivity,
                configRepository = container.configRepository,
                lastPlayedChannelStore = container.lastPlayedChannelStore
            )
        }
    }

    override fun onResume() {
        super.onResume()
        ReminderReliabilityHelper.resumeSetupIfNeeded(this, reminderSetupLaunchers)
    }

    override fun onDestroy() {
        // Cierre real de la aplicación (salir, temporizador de apagado, BACK hasta salir): la
        // autorización del PIN de canal es de sesión y no debe sobrevivir. Una recreación por
        // cambio de configuración no es un cierre.
        if (isFinishing && !redundantInstance) ParentalControlSession.reset()
        super.onDestroy()
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (pendingFirstLaunchNotificationRequest) return

        val permission = NotificationPermissionHelper.permission
        if (permission == null) {
            ReminderReliabilityHelper.promptFirstLaunchSetupIfNeeded(this)
            return
        }

        if (!NotificationPermissionHelper.shouldRequest(this)) {
            ReminderReliabilityHelper.promptFirstLaunchSetupIfNeeded(this)
            return
        }

        NotificationPermissionHelper.markRequested(this)
        if (ReminderReliabilityHelper.shouldPromptFirstLaunchSetup(this)) {
            pendingFirstLaunchNotificationRequest = true
        }
        requestNotificationPermission.launch(permission)
    }

    private fun initUi(savedInstanceState: Bundle?) {
        setupInsets()

        supportFragmentManager.executePendingTransactions()
        binding.menuFragment.post {
            setupMenu()
        }

        navigationHistory = MainNavigationHistory(MenuDestination.HOME)
        if (savedInstanceState == null) {
            val initialDestination = intent.getIntExtra(
                RecordingAlarmContract.EXTRA_OPEN_MENU_DESTINATION,
                MenuDestination.HOME.menuIndex
            ).let(MenuDestination::fromMenuIndex) ?: MenuDestination.HOME
            navigateToMenuDestination(initialDestination, recordHistory = false)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        AppLifecycle.logNewIntent(this, intent)
        setIntent(intent)
        intent.getIntExtra(RecordingAlarmContract.EXTRA_OPEN_MENU_DESTINATION, -1)
            .takeIf { it >= 0 }
            ?.let(MenuDestination::fromMenuIndex)
            ?.let { navigateToMenuDestination(it, recordHistory = false) }
    }

    private fun canNavigateBack(): Boolean {
        if (currentContentFragment()?.canHandleBack() == true) return true
        return supportFragmentManager.backStackEntryCount > 0 || navigationHistory.canPop()
    }

    private fun navigateBack() {
        val fragment = currentContentFragment()
        if (fragment?.handleBack() == true) return
        if (supportFragmentManager.backStackEntryCount > 0) {
            supportFragmentManager.popBackStack()
            return
        }
        popMainNavigation()
    }

    private fun currentContentFragment(): BackNavigationConsumer? {
        val fragment = supportFragmentManager.findFragmentById(R.id.fragmentContainer)
        return fragment as? BackNavigationConsumer
    }

    private fun popMainNavigation() {
        val destination = navigationHistory.pop() ?: return
        replaceMenuFragment(destination)
    }

    private fun navigateToMenuDestination(
        destination: MenuDestination,
        recordHistory: Boolean = true
    ) {
        if (destination == MenuDestination.SETTINGS) {
            ParentalControlGate.requestSettingsAccess(
                activity = this,
                onGranted = {
                    navigationHistory.navigateTo(destination, recordHistory = recordHistory)
                    replaceMenuFragment(destination)
                }
            )
            return
        }
        navigationHistory.navigateTo(destination, recordHistory = recordHistory)
        replaceMenuFragment(destination)
    }

    private fun replaceMenuFragment(destination: MenuDestination) {
        CatalogLoadSupervisor.cancelAll()
        supportFragmentManager.beginTransaction()
            .replace(R.id.fragmentContainer, destination.createFragment())
            .commit()

        if (::menuHandler.isInitialized) {
            menuHandler.selectMenu(destination.menuIndex)
        }
    }

    private fun setupMenu() {
        val menuFragment = supportFragmentManager.findFragmentById(R.id.menuFragment) as MenuFragment
        menuHandler = MenuHandler(menuFragment.binding) { index ->
            MenuDestination.fromMenuIndex(index)?.let(::navigateToMenuDestination)
        }
        updateMenuHighlight()
    }

    private fun setupInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(binding.main) { view, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }
    }

    private fun updateMenuHighlight() {
        if (!::menuHandler.isInitialized) return
        val fragment = supportFragmentManager.findFragmentById(R.id.fragmentContainer)
        val destination = MenuDestination.fromFragment(fragment)
        if (destination != null) {
            menuHandler.selectMenu(destination.menuIndex)
        }
    }

    fun setMenuVisible(visible: Boolean) {
        if (!::binding.isInitialized) return
        binding.menuFragment.visibility = if (visible) View.VISIBLE else View.GONE
    }

    /** La banda de sincronización tapa los botones del añadidor/editor de listas, que ya
     * muestra su propio estado de guardado: se oculta mientras ese overlay está abierto. */
    fun setSyncBannerSuppressed(suppressed: Boolean) {
        if (!::binding.isInitialized) return
        binding.syncBanner.suppressed = suppressed
    }

    private fun runScheduledPlaylistUpdates() {
        lifecycleScope.launch {
            // Deja pasar el primer zapeo antes de competir por red con actualizaciones de fondo
            // no urgentes (playlists/EPG). Ver TvMainActivity.runScheduledUpdates (también el
            // porqué de no esperar cuando hay una lista sin catálogo).
            val coordinator = TramaApplication.from(this@MainActivity).container.playlistUpdateCoordinator
            val syncPending = withContext(Dispatchers.IO) {
                runCatching { coordinator.hasPendingInitialSync() }.getOrDefault(false)
            }
            if (!syncPending) delay(SCHEDULED_UPDATES_STARTUP_DELAY_MS)
            val hadFailure = withContext(Dispatchers.IO) {
                coroutineScope {
                    val playlistFailed = async {
                        TramaApplication.from(this@MainActivity)
                            .container
                            .playlistUpdateCoordinator
                            .runDueUpdates(PlaylistUpdateCoordinator.Trigger.APP_LAUNCH)
                    }.await()
                    launch {
                        TramaApplication.from(this@MainActivity)
                            .container
                            .epgUpdateCoordinator
                            .runDueUpdates(onAppLaunch = true)
                    }
                    playlistFailed
                }
            }
            if (hadFailure) {
                Toast.makeText(
                    this@MainActivity,
                    R.string.playlist_update_connection_error,
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    companion object {
        private const val STATE_PENDING_FIRST_LAUNCH_NOTIFICATION = "pending_first_launch_notification"
        private const val SCHEDULED_UPDATES_STARTUP_DELAY_MS = 10_000L
    }
}
