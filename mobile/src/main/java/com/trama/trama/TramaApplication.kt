package com.trama.trama

import android.app.Application
import android.content.Context
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.trama.trama.core.di.AppContainer
import com.trama.trama.core.util.AppLocale
import com.trama.trama.core.util.AppLocalePrefs
import com.trama.trama.core.util.PerfTrace
import com.trama.trama.data.local.model.PlayerEngineType
import com.trama.trama.ui.catalog.CatalogLoadSupervisor
import com.trama.trama.data.worker.EpgUpdateScheduler
import com.trama.trama.data.worker.PlaylistUpdateScheduler
import com.trama.trama.data.worker.RecoverableStorageScheduler
import com.trama.trama.data.worker.SportsUpdateScheduler
import com.trama.trama.recording.RecordingCacheCleanup
import com.trama.trama.recording.RecordingRecovery
import com.trama.trama.reminders.ReminderReliabilityHelper
import com.trama.trama.reminders.SportsSyncAlarmScheduler
import com.trama.trama.player.vlc.PlayerNativeWarmup
import com.trama.trama.data.worker.TvWakeWatchScheduler
import com.trama.trama.tv.TvBackgroundLaunch
import com.trama.trama.tv.TvWakeWatchService
import com.trama.trama.ui.androidtv.reminders.TvReminderPresenter
import com.trama.trama.ui.launch.AppLifecycle
import com.trama.trama.ui.sports.SportsCountryNotifier
import com.trama.trama.ui.sports.SportsSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class TramaApplication : Application() {

    lateinit var container: AppContainer
        private set

    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun attachBaseContext(base: Context) {
        PerfTrace.mark("APP_ATTACH_BASE") // INSTRUMENTACIÓN TEMPORAL — referencia t=0 del proceso
        super.attachBaseContext(AppLocale.wrapContextForStartup(base))
    }

    override fun onCreate() {
        PerfTrace.mark("APP_ONCREATE_START") // INSTRUMENTACIÓN TEMPORAL
        AppLocale.bootstrap(this)
        super.onCreate()
        container = AppContainer(applicationContext)
        // Registro de destinos para el split VPN del router (desactivado por defecto; toda su E/S va
        // en un hilo propio). Reutiliza la configuración SMB de las grabaciones.
        if (BuildConfig.SPLIT_VPN_AVAILABLE) {
            com.trama.trama.core.net.splitvpn.DestinationRecorder.install(this) {
                kotlinx.coroutines.runBlocking {
                    com.trama.trama.recording.RecordingSmbConfig.from(container.configRepository.currentConfig())
                }
            }
        }
        // Ciclo de vida (HOME / suspensión / restauración) y su registro en Logcat. Antes que
        // cualquier Activity: lleva la cuenta de las que se crean.
        AppLifecycle.install(this, television = AppLocale.isTelevision(this))
        // Avisos que siguen a la vista al cambiar de pantalla (autoapagado, recordatorios en TV) y
        // el temporizador de autoapagado, que es de toda la aplicación y no de un reproductor.
        com.trama.trama.ui.common.floating.FloatingCardHost.install(
            this,
            television = AppLocale.isTelevision(this),
            hostFilter = AppLifecycle::isMainTaskScreen
        )
        com.trama.trama.ui.player.sleep.AppSleepTimer.install(this)
        // Solo TV: los recordatorios se muestran como un aviso propio encima de la pantalla que
        // esté a la vista, y para eso hay que saber cuál es (ver TvReminderPresenter).
        if (AppLocale.isTelevision(this)) {
            TvReminderPresenter.install(this)
            // "Abrir tras despertar del modo suspensión": el servicio vigilante solo se arrancaba
            // al encender el televisor, al activar la opción y desde un worker cada 15 minutos.
            // Tras una actualización, un cierre forzado o un fallo, la opción quedaba sin efecto
            // hasta que pasara el worker. Ahora revive con el propio proceso. Solo con "Mostrar
            // sobre otras apps" concedido: sin él la opción no puede funcionar de todos modos, y
            // es además lo que permite arrancar un servicio en primer plano desde segundo plano.
            applicationScope.launch {
                if (container.tvDevicePrefs.openAfterWake &&
                    TvBackgroundLaunch.canLaunchFromBackground(applicationContext)
                ) {
                    TvWakeWatchService.start(applicationContext)
                    TvWakeWatchScheduler.ensureScheduled(applicationContext)
                }
            }
        }
        container.startCountryReminderWatcher()
        container.prewarmPlayerZapChannelCache()
        // Sin esto, la agenda deportiva y sus recordatorios solo se
        // refrescaban una vez por PROCESO (aquí en onCreate) o al entrar en
        // la pantalla de Deportes - Android puede mantener el proceso vivo
        // durante días entre aperturas reales de la app, así que un evento
        // podía pasar sin avisar si el usuario nunca abría esa pantalla en
        // concreto. ProcessLifecycleOwner.onStart() se dispara en TODAS las
        // veces que la app vuelve a primer plano, no solo en la primera.
        // refreshEventsIfStale() ya tiene su propio TTL de caché, así que no
        // hay riesgo de golpear la red en cada cambio de foreground/background.
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                applicationScope.launch {
                    runCatching {
                        container.sportsRepository.refreshEventsIfStale()
                        container.scheduleFeaturedSportsReminderSync()
                    }
                }
            }
        })
        // Solo precalentar LibVLC si es el motor activo. Con libmpv, cargar libvlc.so (~45 MB) en
        // cada arranque es RAM nativa + I/O para nada. La comprobación corre en IO (dentro del
        // scope propio de PlayerNativeWarmup): currentConfig() lee el valor PERSISTIDO de la BD
        // Room de ajustes (pequeña); `by lazy` construye configRepository si aún no lo estaba,
        // sin bloquear el hilo principal.
        PlayerNativeWarmup.warmUp(applicationContext) {
            container.configRepository.currentConfig().playerEngineType == PlayerEngineType.LIBVLC
        }
        // Equivalente para Media3: lista de decoders lista antes de abrir el primer canal.
        com.trama.trama.player.iptv.video.MediaCodecWarmup.warmUp {
            container.configRepository.currentConfig().playerEngineType == PlayerEngineType.MEDIA3
        }
        CatalogLoadSupervisor.setOnCancelListener {
            container.onNavigationCancelled()
        }
        applicationScope.launch {
            container.ensureUserSettingsMigrated()
            SportsCountryNotifier.syncFromConfig(
                container.configRepository.currentConfig().countryCode
            )
            if (!AppLocalePrefs.hasStoredLanguage(applicationContext)) {
                val languageCode = AppLocale.deviceLanguageCode(applicationContext)
                AppLocalePrefs.persistSync(applicationContext, languageCode)
                container.configRepository.setLanguage(languageCode)
            }
            container.ensureSportsConfigForInstallSession()
            ReminderReliabilityHelper.migrateFirstLaunchSetupForExistingInstall(
                applicationContext,
                container.hasPlaylists()
            )
            PlaylistUpdateScheduler.ensureScheduled(applicationContext)
            EpgUpdateScheduler.ensureScheduled(applicationContext)
            SportsUpdateScheduler.ensureScheduled(applicationContext)
            RecoverableStorageScheduler.ensureScheduled(applicationContext)
            // Respaldo exento de Doze del SportsUpdateScheduler de arriba (WorkManager):
            // se reprograma sola cada vez que se dispara, ver SportsSyncAlarmReceiver.
            SportsSyncAlarmScheduler.scheduleNext(applicationContext)
            runCatching {
                container.reminderScheduler.syncWithDatabase()
                RecordingRecovery.recoverInterrupted(
                    context = applicationContext,
                    recordingRepository = container.recordingRepository,
                    configRepository = container.configRepository,
                    storageManager = container.recordingStorageManager,
                    playbackResolver = container.recordingPlaybackResolver,
                    smbClient = container.recordingSmbClient
                )
                // Tras reclasificar las grabaciones muertas: limpiar temporales HLS huérfanos,
                // temporales de backup y copias de reproducción sin grabación asociada. En IO,
                // una sola vez por proceso, sin tocar grabaciones activas ni conservadas.
                RecordingCacheCleanup.run(
                    context = applicationContext,
                    recordingRepository = container.recordingRepository,
                    recordingPlaybackResolver = container.recordingPlaybackResolver
                )
                // Reestructuración de la guía (Etapa 1): staging y temporales de ingesta EPG
                // huérfanos de un proceso anterior muerto a mitad. Antes de la pasada de caché.
                container.cleanOrphanEpgIngestState()
                // S3: pasada del presupuesto de datos recuperables (350 MB), DESPUÉS de S1 para
                // que "no hay grabación en curso" sea fiable y no duplicar su limpieza.
                container.runStartupCacheMaintenance()
                container.recordingScheduler.syncWithDatabase()
                if (container.myListRepository.hasAnyReminderAlarms()) {
                    ReminderReliabilityHelper.notifySetupNeededIfMissing(applicationContext)
                }
            }
        }
        // AUDITORÍA "arranque en frío" (2026-09-17): estas dos tareas -- reconciliar historial/Mi
        // lista contra el catálogo y refrescar/clasificar la agenda deportiva -- se lanzaban sin
        // retraso en el bloque de arriba y aparecían, una y otra vez, en los volcados de hilos
        // capturados durante stalls reales de vídeo (SportsEventClassifier.classify,
        // SimpleDateFormat.parse, PlaylistRepository.forEachCachedMovie) compitiendo por CPU
        // exactamente cuando el extractor de vídeo (H264Reader/TsExtractor, siempre en CPU,
        // aunque el decoder sea HARDWARE) necesita el ritmo en tiempo real para no quedarse corto.
        // Mismo criterio que los Workers de WorkManager (ver PlaylistUpdateScheduler) y el
        // precalentado del catálogo de zapeo (ver AppContainer.prewarmPlayerZapChannelCache):
        // retraso de arranque, sin cambiar qué hacen ni cuándo se repiten después.
        applicationScope.launch {
            delay(STARTUP_BACKGROUND_DELAY_MS)
            container.userSavedContentReconciler.scheduleReconcile()
            // 2026-10-03: el retraso fijo no basta si el usuario ya está reproduciendo a los 20 s
            // (volcados de hilos con SportsFeaturedMatcher + SimpleDateFormat + MovieDao durante la
            // apertura de una película). Deportes espera además a que no haya reproductor activo;
            // la reconciliación hace lo propio por su cuenta (ver scheduleReconcile).
            com.trama.trama.player.ActivePlaybackRegistry.awaitIdle()
            runCatching {
                container.featuredSportsReminderSynchronizer
                container.sportsRepository.refreshChannelsIfNeeded(forceRefresh = false)
                container.sportsRepository.rebuildUiStateFromDb()
                    ?.takeIf { it.isEnabled && !it.countryUnavailable }
                    ?.let { state ->
                        SportsSession.update(state)
                    }
                container.sportsRepository.refreshEventsIfStale()
                container.scheduleFeaturedSportsReminderSync()
            }
        }
    }

    companion object {

        /** Ver el comentario junto al `applicationScope.launch` que la usa, en [onCreate]. */
        private const val STARTUP_BACKGROUND_DELAY_MS = 20_000L

        fun from(context: Context): TramaApplication =
            context.applicationContext as TramaApplication
    }
}
