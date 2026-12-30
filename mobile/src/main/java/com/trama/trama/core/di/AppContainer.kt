package com.trama.trama.core.di

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.trama.trama.backup.BackupManager
import com.trama.trama.backup.modules.epgsources.EpgSourcesBackupHandler
import com.trama.trama.backup.modules.channelprefs.SharedPrefsSnapshotBackupHandler
import com.trama.trama.backup.modules.lastplayedchannel.LastPlayedChannelBackupHandler
import com.trama.trama.backup.modules.mylist.MyListBackupHandler
import com.trama.trama.backup.modules.playlists.PlaylistsBackupHandler
import com.trama.trama.backup.modules.recordings.RecordingsBackupHandler
import com.trama.trama.backup.modules.smbservers.SmbServersBackupHandler
import com.trama.trama.backup.modules.settings.SettingsBackupHandler
import com.trama.trama.backup.modules.sports.SportsConfigBackupHandler
import com.trama.trama.backup.modules.sportsremindersuppression.SportsReminderSuppressionBackupHandler
import com.trama.trama.backup.modules.watchhistory.WatchHistoryBackupHandler
import com.trama.trama.backup.modules.watchhistoryexclusions.WatchHistoryExclusionsBackupHandler
import com.trama.trama.core.util.InstallSessionTracker
import com.trama.trama.data.catalog.CatalogIngestionService
import com.trama.trama.data.epg.EpgChannelResolutionStore
import com.trama.trama.data.epg.EpgDataVersion
import com.trama.trama.data.epg.EpgIngestPipeline
import com.trama.trama.data.epg.EpgLoader
import com.trama.trama.data.epg.EpgLoaderPayloadFetcher
import com.trama.trama.data.epg.EpgWindowEngine
import com.trama.trama.data.epg.EpgRoomEngine
import com.trama.trama.data.epg.EpgRoomMirror
import com.trama.trama.data.local.ChannelDecoderStore
import com.trama.trama.data.local.ChannelPlaybackPrefsStore
import com.trama.trama.data.local.LastPlayedChannelStore
import com.trama.trama.data.local.EpgDiskCacheStore
import com.trama.trama.data.local.UserSettingsStore
import com.trama.trama.data.local.database.TramaDatabase
import com.trama.trama.data.local.database.UserSettingsDatabase
import com.trama.trama.data.local.datastore.ConfigDataStore
import com.trama.trama.data.local.cache.CacheManager
import com.trama.trama.data.local.cache.HomeCarouselDailyCache
import com.trama.trama.data.local.cache.HomeTmdbDailyCache
import com.trama.trama.data.repository.AllChannelEntriesCache
import com.trama.trama.data.repository.EpgResolutionCache
import com.trama.trama.data.repository.CatalogDetailRepository
import com.trama.trama.data.repository.HomeCatalogRepository
import com.trama.trama.data.repository.HomeCarouselRepository
import com.trama.trama.data.repository.HomeLiveRepository
import com.trama.trama.data.repository.HomeTmdbRepository
import com.trama.trama.data.repository.TmdbCatalogMatcher
import com.trama.trama.data.repository.ReminderManager
import com.trama.trama.recording.RecordingSmbClient
import com.trama.trama.recording.RecordingStorageManager
import com.trama.trama.reminders.FeaturedSportsReminderSynchronizer
import com.trama.trama.reminders.ReminderChannelResolver
import com.trama.trama.reminders.ReminderScheduler
import com.trama.trama.reminders.SportsAutoReminderSuppressionStore
import com.trama.trama.data.repository.MyListRepository
import com.trama.trama.data.repository.CatalogRepository
import com.trama.trama.data.repository.ConfigRepository
import com.trama.trama.data.repository.EpgPreloadService
import com.trama.trama.data.repository.EpgUpdateCoordinator
import com.trama.trama.data.repository.EpgSourceRepository
import com.trama.trama.data.repository.PlaylistCatalogInvalidator
import com.trama.trama.data.repository.EpgManualRefreshJobStore
import com.trama.trama.data.repository.PlaylistRefreshJobStore
import com.trama.trama.data.repository.PlaylistRefreshService
import com.trama.trama.data.repository.PlaylistRepository
import com.trama.trama.data.repository.PlaylistUpdateCoordinator
import com.trama.trama.data.repository.ParentalChannelsRepository
import com.trama.trama.data.repository.SportsChannelsRepository
import com.trama.trama.data.repository.SportsRepository
import com.trama.trama.data.repository.TvEpgService
import com.trama.trama.data.repository.TvGuideRepository
import com.trama.trama.data.repository.SearchRepository
import com.trama.trama.data.repository.UserSavedContentReconciler
import com.trama.trama.data.repository.WatchHistoryRepository
import com.trama.trama.data.worker.PlaylistCleanupScheduler
import com.trama.trama.data.worker.PlaylistImportScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.trama.trama.ui.catalog.CatalogSimilarItemsResolver
import com.trama.trama.ui.common.TramaViewModelFactory
import com.trama.trama.ui.components.SyncNoticeCenter
import com.trama.trama.ui.fragments.TvViewModel
import com.trama.trama.ui.fragments.settings.ConfigViewModel
import com.trama.trama.ui.fragments.SearchViewModel
import com.trama.trama.ui.fragments.SportsViewModel
import com.trama.trama.ui.fragments.settings.PlaylistEditorViewModel
import com.trama.trama.ui.fragments.settings.ParentalSettingsViewModel
import com.trama.trama.ui.fragments.settings.SportsSettingsViewModel
import com.trama.trama.ui.playlist.PlaylistViewModel
import com.trama.trama.ui.playlist.wizard.PlaylistWizardViewModel
import com.trama.trama.ui.player.PlayerChannelEpgEnricher
import com.trama.trama.ui.player.PlayerZapChannelLoader
import com.trama.trama.ui.sports.SportsCountryNotifier
import com.trama.trama.ui.sports.SportsSession

class AppContainer(context: Context) {

    /** Ver [prewarmPlayerZapChannelCache]. */
    private val PREWARM_STARTUP_DELAY_MS = 20_000L

    private val appContext = context.applicationContext

    /**
     * Scope de fondo con vida de PROCESO (SupervisorJob + Dispatchers.IO). Uso interno para casi
     * todo; expuesto para trabajo que debe completarse aunque la Activity que lo lanzó ya se haya
     * destruido y su `lifecycleScope` cancelado — p. ej. el guardado final de progreso VOD al
     * cerrar el reproductor (ver `VodPlayerActivity.flushProgressSave`).
     */
    val applicationScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val cacheManager: CacheManager by lazy {
        CacheManager.create(appContext, applicationScope).also { manager ->
            // Gate S3: no ejecutar evicción destructiva con grabación o reproducción activa.
            manager.setEvictionGate {
                com.trama.trama.player.ActivePlaybackRegistry.isActive() ||
                    com.trama.trama.recording.RecordingActivityCheck.isRecordingActive(
                        appContext,
                        recordingRepository
                    )
            }
        }
    }


    private val database: TramaDatabase by lazy {
        TramaDatabase.getDatabase(appContext)
    }

    val catalogIngestionService: CatalogIngestionService by lazy {
        CatalogIngestionService(
            database = database,
            channelDao = database.channelDao(),
            movieDao = database.movieDao(),
            seriesDao = database.seriesDao(),
            episodeDao = database.episodeDao()
        )
    }

    private val epgRoomMirror: EpgRoomMirror by lazy {
        EpgRoomMirror(
            scope = applicationScope,
            database = database,
            epgChannelDao = database.epgChannelDao(),
            epgAliasDao = database.epgAliasDao(),
            epgProgrammeDao = database.epgProgrammeDao()
        )
    }

    private val epgLoader: EpgLoader by lazy { EpgLoader(epgRoomMirror = epgRoomMirror) }

    private val epgDiskCacheStore: EpgDiskCacheStore by lazy {
        EpgDiskCacheStore(appContext, epgLoader, cacheManager)
    }

    val playlistRepository: PlaylistRepository by lazy {
        PlaylistRepository(
            playlistDao = database.playlistDao(),
            categoryDao = database.categoryDao(),
            channelDao = database.channelDao(),
            movieDao = database.movieDao(),
            seriesDao = database.seriesDao(),
            episodeDao = database.episodeDao(),
            epgSourceDao = database.epgSourceDao(),
            epgChannelResolutionDao = database.epgChannelResolutionDao(),
            catalogIngestionService = catalogIngestionService,
            cancelImportWork = { id -> PlaylistImportScheduler.cancel(appContext, id) },
            enqueueCleanup = { id -> PlaylistCleanupScheduler.enqueue(appContext, id) }
        )
    }

    val epgSourceRepository: EpgSourceRepository by lazy {
        EpgSourceRepository(
            epgSourceDao = database.epgSourceDao(),
            epgLoader = epgLoader,
            onSourcesChanged = { playlistId -> tvEpgService.bumpIndexRevision(playlistId) }
        )
    }

    val configRepository: ConfigRepository by lazy {
        ConfigRepository(userSettingsStore, appContext, applicationScope)
    }

    val settingsBackupHandler: SettingsBackupHandler by lazy {
        SettingsBackupHandler(userSettingsDatabase.userSettingsDao()) { languageCode ->
            com.trama.trama.core.util.AppLocalePrefs.persistSync(appContext, languageCode)
        }
    }

    val playlistsBackupHandler: PlaylistsBackupHandler by lazy {
        PlaylistsBackupHandler(database.playlistDao())
    }

    val myListBackupHandler: MyListBackupHandler by lazy {
        MyListBackupHandler(userSettingsDatabase.myListDao())
    }

    val watchHistoryBackupHandler: WatchHistoryBackupHandler by lazy {
        WatchHistoryBackupHandler(userSettingsDatabase.watchHistoryDao())
    }

    val sportsConfigBackupHandler: SportsConfigBackupHandler by lazy {
        SportsConfigBackupHandler(userSettingsDatabase.sportsConfigDao())
    }

    val recordingsBackupHandler: RecordingsBackupHandler by lazy {
        RecordingsBackupHandler(userSettingsDatabase.recordingDao())
    }

    val epgSourcesBackupHandler: EpgSourcesBackupHandler by lazy {
        EpgSourcesBackupHandler(database.epgSourceDao())
    }

    val watchHistoryExclusionsBackupHandler: WatchHistoryExclusionsBackupHandler by lazy {
        WatchHistoryExclusionsBackupHandler(watchHistoryRepository)
    }

    val sportsReminderSuppressionBackupHandler: SportsReminderSuppressionBackupHandler by lazy {
        SportsReminderSuppressionBackupHandler(sportsAutoReminderSuppressionStore)
    }

    val lastPlayedChannelBackupHandler: LastPlayedChannelBackupHandler by lazy {
        LastPlayedChannelBackupHandler(lastPlayedChannelStore)
    }

    /** Opciones solo de TV (TvDevicePrefs): se copian tal cual en cualquier dispositivo. */
    val tvDeviceSettingsBackupHandler: com.trama.trama.backup.modules.tvdevice.TvDeviceSettingsBackupHandler by lazy {
        com.trama.trama.backup.modules.tvdevice.TvDeviceSettingsBackupHandler(tvDevicePrefs)
    }

    /** Opciones POR CANAL (SharedPreferences, claves dinámicas): ver SharedPrefsSnapshotBackupHandler. */
    val channelOptionsBackupHandler: SharedPrefsSnapshotBackupHandler by lazy {
        SharedPrefsSnapshotBackupHandler(
            context = appContext,
            moduleId = "channelOptions",
            prefsName = com.trama.trama.data.local.ChannelOptionsStore.PREFS_NAME
        )
    }

    val channelPlaybackPrefsBackupHandler: SharedPrefsSnapshotBackupHandler by lazy {
        SharedPrefsSnapshotBackupHandler(
            context = appContext,
            moduleId = "channelPlaybackPrefs",
            prefsName = com.trama.trama.data.local.ChannelPlaybackPrefsStore.PREFS_NAME
        )
    }

    /** Opciones del registro de destinos (split VPN, beta): interruptor y carpeta. */
    val splitVpnBackupHandler: com.trama.trama.backup.modules.splitvpn.SplitVpnBackupHandler by lazy {
        com.trama.trama.backup.modules.splitvpn.SplitVpnBackupHandler(
            com.trama.trama.core.net.splitvpn.PrefsSplitVpnSettings(appContext)
        )
    }

    val smbServerRepository: com.trama.trama.data.repository.SmbServerRepository by lazy {
        com.trama.trama.data.repository.SmbServerRepository(userSettingsDatabase.smbServerDao())
    }

    val smbServersBackupHandler: SmbServersBackupHandler by lazy {
        SmbServersBackupHandler(userSettingsDatabase.smbServerDao())
    }

    val backupManager: BackupManager by lazy {
        BackupManager(
            moduleHandlers = listOf(
                settingsBackupHandler,
                playlistsBackupHandler,
                myListBackupHandler,
                watchHistoryBackupHandler,
                sportsConfigBackupHandler,
                recordingsBackupHandler,
                smbServersBackupHandler,
                epgSourcesBackupHandler,
                watchHistoryExclusionsBackupHandler,
                sportsReminderSuppressionBackupHandler,
                lastPlayedChannelBackupHandler,
                channelOptionsBackupHandler,
                channelPlaybackPrefsBackupHandler,
                tvDeviceSettingsBackupHandler
            ) + if (com.trama.trama.BuildConfig.SPLIT_VPN_AVAILABLE) listOf(splitVpnBackupHandler) else emptyList(),
            tramaVersionName = com.trama.trama.BuildConfig.VERSION_NAME,
            sourcePlatform = if (com.trama.trama.core.util.AppLocale.isTelevision(appContext)) "tv" else "mobile",
            tramaDatabase = database,
            userSettingsDatabase = userSettingsDatabase
        )
    }

    val recordingStorageManager: RecordingStorageManager by lazy {
        RecordingStorageManager(appContext)
    }

    val recordingSmbClient: RecordingSmbClient by lazy {
        RecordingSmbClient()
    }

    val recordingRepository: com.trama.trama.data.repository.RecordingRepository by lazy {
        com.trama.trama.data.repository.RecordingRepository(userSettingsDatabase.recordingDao())
    }

    val recordingOutputFactory: com.trama.trama.recording.RecordingOutputFactory by lazy {
        com.trama.trama.recording.RecordingOutputFactory(
            appContext,
            recordingStorageManager,
            recordingSmbClient
        )
    }

    val backupSmbFileReader: com.trama.trama.backup.storage.BackupSmbFileReader by lazy {
        com.trama.trama.backup.storage.BackupSmbFileReader(appContext, recordingSmbClient)
    }

    val recordingScheduler: com.trama.trama.recording.RecordingScheduler by lazy {
        com.trama.trama.recording.RecordingScheduler(appContext, recordingRepository)
    }

    val recordingPlaybackResolver: com.trama.trama.recording.RecordingPlaybackResolver by lazy {
        com.trama.trama.recording.RecordingPlaybackResolver(
            appContext,
            configRepository,
            recordingStorageManager,
            recordingSmbClient,
            cacheManager
        )
    }

    val recordingManager: com.trama.trama.recording.RecordingManager by lazy {
        com.trama.trama.recording.RecordingManager(
            appContext,
            recordingRepository,
            configRepository,
            recordingStorageManager,
            recordingScheduler,
            recordingPlaybackResolver,
            recordingOutputFactory,
            applicationScope
        )
    }

    private val userSettingsStore: UserSettingsStore by lazy {
        UserSettingsStore(
            dao = UserSettingsDatabase.getInstance(appContext).userSettingsDao(),
            legacyDataStore = ConfigDataStore.getInstance(appContext),
            isAndroidTv = com.trama.trama.core.util.AppLocale.isTelevision(appContext)
        )
    }

    suspend fun ensureUserSettingsMigrated() {
        configRepository.ensureMigrated()
    }

    suspend fun ensureSportsConfigForInstallSession() {
        when (InstallSessionTracker.ensureSession(appContext)) {
            InstallSessionTracker.SessionResult.FRESH_INSTALL -> {
                sportsRepository.resetConfigAfterFreshInstall()
                SportsSession.invalidate()
            }
            InstallSessionTracker.SessionResult.EXISTING -> Unit
        }
    }

    val channelDecoderStore: ChannelDecoderStore by lazy {
        ChannelDecoderStore(appContext)
    }

    val channelPlaybackPrefsStore: ChannelPlaybackPrefsStore by lazy {
        ChannelPlaybackPrefsStore(appContext)
    }

    val channelOptionsStore: com.trama.trama.data.local.ChannelOptionsStore by lazy {
        com.trama.trama.data.local.ChannelOptionsStore(appContext)
    }

    val lastPlayedChannelStore: LastPlayedChannelStore by lazy {
        LastPlayedChannelStore(appContext)
    }

    /** Último catch-up o VOD que se estaba viendo al salir (ver LastChannelLauncher). */
    val lastPlaybackStore: com.trama.trama.data.local.LastPlaybackStore by lazy {
        com.trama.trama.data.local.LastPlaybackStore(appContext)
    }

    val catchupResumeStore: com.trama.trama.data.local.CatchupResumeStore by lazy {
        com.trama.trama.data.local.CatchupResumeStore(appContext)
    }

    /** Preferencias solo TV ligadas al dispositivo (arranque automático, despertar); fuera del backup. */
    val tvDevicePrefs: com.trama.trama.data.local.TvDevicePrefs by lazy {
        com.trama.trama.data.local.TvDevicePrefs(appContext)
    }

    val allChannelEntriesCache: AllChannelEntriesCache by lazy {
        AllChannelEntriesCache(
            tvGuideRepository = tvGuideRepository,
            currentCatalogRevision = { playlistCatalogInvalidator.currentRevision() }
        )
    }

    val playerZapChannelLoader: PlayerZapChannelLoader by lazy {
        PlayerZapChannelLoader(
            allChannelEntriesCache = allChannelEntriesCache,
            playlistRepository = playlistRepository,
            channelOptionsStore = channelOptionsStore,
            currentCatalogRevision = { playlistCatalogInvalidator.currentRevision() }
        )
    }

    /**
     * Última copia en disco del catálogo completo de zapeo -- ver PlayerActivity.adoptDiskCachedZapCatalog:
     * deja "siguiente/anterior" y el panel de guía utilizables de inmediato en frío (arranque de la
     * app, revisión recién invalidada) mientras loadAllZapChannels() repite el escaneo real y
     * sustituye esto por el resultado actualizado. No modifica loadAllChannels()/loadChannels().
     */
    val playerZapCatalogDiskCache: com.trama.trama.ui.player.PlayerZapCatalogDiskCache by lazy {
        com.trama.trama.ui.player.PlayerZapCatalogDiskCache(appContext)
    }

    /**
     * El primer canal reproducido tras cada cambio real de catálogo paga siempre el escaneo
     * completo (nada que cachear todavía para esa revisión). Un precalentado de una sola vez al
     * arrancar la app no basta: el refresco de listas/EPG programado al lanzar la app
     * (MainActivity.runScheduledPlaylistUpdates) suele terminar DESPUÉS de ese primer
     * precalentado e invalida la revisión — dejando el caché obsoleto otra vez justo antes de que
     * el usuario llegue a pulsar un canal. Suscribirse a la revisión (en vez de precalentar una
     * sola vez) repite el precalentado cada vez que el catálogo cambia de verdad, así que para
     * cuando el usuario pulsa un canal lo normal es que la revisión vigente ya esté resuelta.
     * También se persiste en disco (ver [playerZapCatalogDiskCache]) para que un arranque en frío
     * de la app (sin este precalentado todavía resuelto) tenga igualmente algo que adoptar de
     * inmediato en vez de esperar el escaneo completo.
     */
    fun prewarmPlayerZapChannelCache() {
        applicationScope.launch {
            // AUDITORÍA "arranque en frío" (2026-09-17): esto se suscribía sin retraso, así que la
            // primera emisión de `revision` (ya disponible nada más arrancar el proceso) lanzaba el
            // escaneo completo del catálogo (Room, varios segundos) exactamente compitiendo con el
            // arranque del primer canal si el usuario abre directo el último canal (mismo patrón que
            // los Workers de PlaylistUpdateScheduler/EpgUpdateScheduler/etc., ya corregido con un
            // retraso análogo). Retrasar SOLO el arranque de esta suscripción dejar pasar esa
            // ventana crítica sin perder el motivo de ser de este precalentado: cambios reales de
            // catálogo que ocurran después de esos primeros segundos se siguen procesando de
            // inmediato, igual que antes.
            delay(PREWARM_STARTUP_DELAY_MS)
            playlistCatalogInvalidator.revision.collect {
                val loaded = runCatching { playerZapChannelLoader.loadAllChannels() }.getOrNull()
                if (!loaded.isNullOrEmpty()) {
                    playerZapCatalogDiskCache.write(loaded)
                }
            }
        }
    }

    val playerChannelEpgEnricher: PlayerChannelEpgEnricher by lazy {
        PlayerChannelEpgEnricher(
            epgResolutionCache = epgResolutionCache,
            allChannelEntriesCache = allChannelEntriesCache,
            playlistRepository = playlistRepository,
            currentCatalogRevision = { playlistCatalogInvalidator.currentRevision() }
        )
    }

    val playlistRefreshService: PlaylistRefreshService by lazy {
        PlaylistRefreshService(playlistRepository)
    }

    val playlistRefreshJobStore: PlaylistRefreshJobStore by lazy {
        PlaylistRefreshJobStore(
            refreshService = playlistRefreshService,
            playlistRepository = playlistRepository,
            catalogInvalidator = playlistCatalogInvalidator,
            applicationScope = applicationScope
        )
    }

    /** Avisos visibles de sincronización (lista / EPG). Solo los alimenta trabajo pedido por el usuario. */
    val syncNoticeCenter: SyncNoticeCenter by lazy { SyncNoticeCenter(applicationScope) }

    /** «Actualizar EPG ahora» del editor de listas: sobrevive a cerrar la pantalla que lo pidió. */
    val epgManualRefreshJobStore: EpgManualRefreshJobStore by lazy {
        EpgManualRefreshJobStore(
            applicationScope = applicationScope,
            tvEpgService = tvEpgService,
            syncNotices = syncNoticeCenter
        )
    }

    val playlistUpdateCoordinator: PlaylistUpdateCoordinator by lazy {
        PlaylistUpdateCoordinator(playlistRepository, playlistRefreshJobStore, syncNoticeCenter)
    }

    val catalogRepository: CatalogRepository by lazy {
        CatalogRepository(
            playlistRepository = playlistRepository,
            movieDao = database.movieDao(),
            seriesDao = database.seriesDao(),
            episodeDao = database.episodeDao()
        )
    }

    val searchRepository: SearchRepository by lazy {
        SearchRepository(
            catalogRepository = catalogRepository,
            tvGuideRepository = tvGuideRepository,
            tvEpgService = tvEpgService,
            sportsRepository = sportsRepository,
            playlistRepository = playlistRepository,
            epgSourceRepository = epgSourceRepository,
            allChannelEntriesCache = allChannelEntriesCache,
            watchHistoryRepository = watchHistoryRepository,
            currentCatalogRevision = { playlistCatalogInvalidator.currentRevision() }
        )
    }

    val catalogDetailRepository: CatalogDetailRepository by lazy {
        CatalogDetailRepository(
            playlistRepository = playlistRepository,
            vodDetailDao = database.vodDetailDao(),
            seriesDetailDao = database.seriesDetailDao()
        )
    }

    private val homeCarouselDailyCache: HomeCarouselDailyCache by lazy {
        HomeCarouselDailyCache(appContext, cacheManager)
    }

    private val homeTmdbDailyCache: HomeTmdbDailyCache by lazy {
        HomeTmdbDailyCache(appContext, cacheManager)
    }

    fun runStartupCacheMaintenance() {
        cacheManager.scheduleStartupMaintenance()
    }

    val catalogSimilarItemsResolver: CatalogSimilarItemsResolver by lazy {
        CatalogSimilarItemsResolver(catalogRepository)
    }

    val homeTmdbRepository: HomeTmdbRepository by lazy {
        HomeTmdbRepository(
            catalogMatcher = TmdbCatalogMatcher(catalogRepository),
            dailyCache = homeTmdbDailyCache
        )
    }

    val playlistCatalogInvalidator: PlaylistCatalogInvalidator by lazy {
        PlaylistCatalogInvalidator(
            homeCarouselDailyCache = homeCarouselDailyCache,
            catalogRepository = catalogRepository,
            catalogDetailRepository = catalogDetailRepository,
            tvGuideRepository = tvGuideRepository,
            homeCatalogRepository = homeCatalogRepository,
            homeLiveRepository = homeLiveRepository,
            homeTmdbRepository = homeTmdbRepository,
            userSavedContentReconciler = userSavedContentReconciler,
            sportsChannelsRepository = sportsChannelsRepository,
            applicationScope = applicationScope
        )
    }

    val homeCarouselRepository: HomeCarouselRepository by lazy {
        HomeCarouselRepository(
            catalogRepository,
            catalogDetailRepository,
            homeCarouselDailyCache,
            currentInvalidationRevision = { playlistCatalogInvalidator.currentRevision() }
        )
    }

    val homeCatalogRepository: HomeCatalogRepository by lazy {
        HomeCatalogRepository(
            catalogRepository,
            myListRepository,
            watchHistoryRepository
        )
    }

    private val userSettingsDatabase: UserSettingsDatabase by lazy {
        UserSettingsDatabase.getInstance(appContext)
    }

    val sportsAutoReminderSuppressionStore: SportsAutoReminderSuppressionStore by lazy {
        SportsAutoReminderSuppressionStore(appContext)
    }

    val myListRepository: MyListRepository by lazy {
        MyListRepository(userSettingsDatabase.myListDao(), sportsAutoReminderSuppressionStore)
    }

    val watchHistoryRepository: WatchHistoryRepository by lazy {
        WatchHistoryRepository(userSettingsDatabase.watchHistoryDao(), appContext)
    }

    val userSavedContentReconciler: UserSavedContentReconciler by lazy {
        UserSavedContentReconciler(
            playlistRepository = playlistRepository,
            watchHistoryRepository = watchHistoryRepository,
            myListRepository = myListRepository,
            watchHistoryDao = userSettingsDatabase.watchHistoryDao(),
            myListDao = userSettingsDatabase.myListDao(),
            scope = applicationScope
        )
    }

    val reminderScheduler: ReminderScheduler by lazy {
        ReminderScheduler(appContext, myListRepository, configRepository) { entry ->
            myListProgramAvailability.programExpiresAt(entry)
        }
    }

    /** "Mi lista": filas de Recordatorios y Programas con su estado (TV y móvil). */
    val myListRowsBuilder: com.trama.trama.ui.content.mylist.MyListRowsBuilder by lazy {
        com.trama.trama.ui.content.mylist.MyListRowsBuilder(myListRepository, myListProgramAvailability, configRepository)
    }

    /** "Mi lista": canal de cada programa/recordatorio y su ventana de catch-up. */
    val myListProgramAvailability: com.trama.trama.ui.content.mylist.MyListProgramAvailability by lazy {
        com.trama.trama.ui.content.mylist.MyListProgramAvailability(reminderChannelResolver, playlistRepository)
    }

    val reminderChannelResolver: ReminderChannelResolver by lazy {
        ReminderChannelResolver(myListRepository, playerZapChannelLoader, playlistRepository)
    }

    val reminderManager: ReminderManager by lazy {
        ReminderManager(appContext, myListRepository, reminderScheduler, reminderChannelResolver)
    }

    val featuredSportsReminderSynchronizer: FeaturedSportsReminderSynchronizer by lazy {
        FeaturedSportsReminderSynchronizer(
            sportsRepository = sportsRepository,
            myListRepository = myListRepository,
            reminderScheduler = reminderScheduler
        ).also { synchronizer ->
            sportsRepository.setFeaturedRemindersSyncListener {
                synchronizer.sync(SportsCountryNotifier.lastKnownCountryCode())
            }
        }
    }

    fun startCountryReminderWatcher() {
        // (1) SÍNCRONO y barato — NO construye nada: el lambda solo referencia
        //     featuredSportsReminderSynchronizer/applicationScope; se resuelven al INVOCARLO (en
        //     applicationScope), no al registrarlo. Registrar el handler aquí, en el arranque,
        //     cierra de inmediato cualquier ventana de carrera con
        //     SportsCountryNotifier.notifyCountryChanged() (que solo dispara el usuario desde
        //     Ajustes, con la app ya en marcha).
        SportsCountryNotifier.setRemindersSyncHandler { countryCode ->
            applicationScope.launch {
                runCatching {
                    featuredSportsReminderSynchronizer.sync(countryCode)
                }
            }
        }
        // (2) PESADO — grafo de objetos (SportsRepository, MyListRepository, ReminderScheduler,
        //     ConfigRepository, 2 builders de Room, DataStore, varios SharedPreferences) + el
        //     wiring del listener interno de SportsRepository (setFeaturedRemindersSyncListener,
        //     dentro del `by lazy`). Fuera del hilo llamador. Arranca automáticamente aquí; NO
        //     depende de visitar Deportes. `by lazy` garantiza construcción única aunque el bloque
        //     de arranque de TramaApplication o scheduleFeaturedSportsReminderSync() también lo
        //     toquen.
        applicationScope.launch {
            runCatching { featuredSportsReminderSynchronizer }
        }
    }

    fun scheduleFeaturedSportsReminderSync() {
        applicationScope.launch {
            runCatching {
                featuredSportsReminderSynchronizer.sync(
                    SportsCountryNotifier.lastKnownCountryCode()
                )
            }
        }
    }

    val sportsChannelsRepository: SportsChannelsRepository by lazy {
        SportsChannelsRepository(
            playlistRepository = playlistRepository,
            configDao = userSettingsDatabase.sportsConfigDao(),
            tvEpgService = tvEpgService,
            applicationScope = applicationScope
        )
    }

    val parentalChannelsRepository: ParentalChannelsRepository by lazy {
        ParentalChannelsRepository(
            sportsChannelsRepository = sportsChannelsRepository,
            configRepository = configRepository
        )
    }

    val sportsRepository: SportsRepository by lazy {
        SportsRepository(
            eventDao = userSettingsDatabase.sportsEventDao(),
            teamDao = userSettingsDatabase.sportsTeamDao(),
            leagueDao = userSettingsDatabase.sportsLeagueDao(),
            configDao = userSettingsDatabase.sportsConfigDao(),
            sportsChannelsRepository = sportsChannelsRepository,
            configRepository = configRepository
        )
    }

    val homeLiveRepository: HomeLiveRepository by lazy {
        HomeLiveRepository(
            tvGuideRepository = tvGuideRepository,
            epgResolutionCache = epgResolutionCache,
            playlistRepository = playlistRepository,
            channelOptionsStore = channelOptionsStore,
            allChannelEntriesCache = allChannelEntriesCache
        )
    }

    fun onNavigationCancelled() {
        tvGuideRepository.invalidateCache()
        homeLiveRepository.invalidateCache()
    }

    val tvGuideRepository: TvGuideRepository by lazy {
        TvGuideRepository(playlistRepository, database.channelDao())
    }

    private val epgRoomEngine: EpgRoomEngine by lazy {
        EpgRoomEngine(
            epgChannelDao = database.epgChannelDao(),
            epgAliasDao = database.epgAliasDao(),
            epgProgrammeDao = database.epgProgrammeDao()
        )
    }

    private val epgChannelResolutionStore: EpgChannelResolutionStore by lazy {
        EpgChannelResolutionStore(database.epgChannelResolutionDao())
    }

    // Reestructuración de la guía, Etapa 1: ingesta por staging + swap atómico (sustituye al
    // volcado de EpgRoomMirror, que queda sin llamadores hasta la fase de limpieza), versión de
    // datos (EpgDataVersion) y motor de lectura por ventana libre (EpgWindowEngine) para la guía.
    val epgDataVersion: EpgDataVersion by lazy { EpgDataVersion() }

    private val epgIngestPipeline: EpgIngestPipeline by lazy {
        EpgIngestPipeline(
            database = database,
            epgChannelDao = database.epgChannelDao(),
            epgAliasDao = database.epgAliasDao(),
            epgProgrammeDao = database.epgProgrammeDao(),
            stagingDao = database.epgProgrammeStagingDao(),
            fetcher = EpgLoaderPayloadFetcher(epgLoader),
            diskCache = epgDiskCacheStore
        )
    }

    val epgWindowEngine: EpgWindowEngine by lazy {
        EpgWindowEngine(
            epgProgrammeDao = database.epgProgrammeDao(),
            dataVersion = epgDataVersion
        )
    }

    /** Al arrancar: staging y temporales `.part` huérfanos de un proceso anterior muerto a mitad de ingesta. */
    fun cleanOrphanEpgIngestState() {
        applicationScope.launch {
            runCatching { epgIngestPipeline.cleanOrphans() }
        }
    }

    val tvEpgService: TvEpgService by lazy {
        TvEpgService(
            epgSourceRepository = epgSourceRepository,
            epgDiskCache = epgDiskCacheStore,
            ingestPipeline = epgIngestPipeline,
            epgRoomEngine = epgRoomEngine,
            channelOptionsStore = channelOptionsStore,
            dataVersion = epgDataVersion,
            resolutionStore = epgChannelResolutionStore,
            channelDao = database.channelDao()
        )
    }

    val epgResolutionCache: EpgResolutionCache by lazy {
        EpgResolutionCache(tvEpgService = tvEpgService)
    }

    val epgPreloadService: EpgPreloadService by lazy {
        EpgPreloadService(epgSourceRepository, tvEpgService)
    }

    val epgUpdateCoordinator: EpgUpdateCoordinator by lazy {
        EpgUpdateCoordinator(playlistRepository, tvEpgService)
    }

    fun scheduleEpgSourcePreload(sourceId: Long, userAgent: String?) {
        applicationScope.launch {
            runCatching { epgPreloadService.preloadSource(sourceId, userAgent) }
        }
    }

    suspend fun hasPlaylists(): Boolean =
        playlistRepository.count() > 0

    fun playlistWizardViewModelFactory(): ViewModelProvider.Factory =
        viewModelFactory {
            register(PlaylistWizardViewModel::class.java) {
                PlaylistWizardViewModel(
                    playlistRepository = playlistRepository,
                    epgSourceRepository = epgSourceRepository,
                    catalogInvalidator = playlistCatalogInvalidator,
                    refreshJobStore = playlistRefreshJobStore,
                    enqueueImport = { id -> PlaylistImportScheduler.enqueue(appContext, id) },
                    cancelImport = { id -> PlaylistImportScheduler.cancel(appContext, id) },
                    startEpgRefresh = { id, userAgent -> epgManualRefreshJobStore.start(id, userAgent) }
                )
            }
        }

    fun playlistEditorViewModelFactory(): ViewModelProvider.Factory =
        viewModelFactory {
            register(PlaylistEditorViewModel::class.java) {
                PlaylistEditorViewModel(
                    playlistRepository,
                    epgSourceRepository,
                    playlistRefreshJobStore,
                    playlistCatalogInvalidator,
                    enqueueImport = { id -> PlaylistImportScheduler.enqueue(appContext, id) }
                )
            }
        }

    fun playlistViewModelFactory(): ViewModelProvider.Factory =
        viewModelFactory {
            register(PlaylistViewModel::class.java) {
                PlaylistViewModel(
                    playlistRepository,
                    playlistCatalogInvalidator,
                    playlistRefreshJobStore
                )
            }
        }

    fun configViewModelFactory(): ViewModelProvider.Factory =
        viewModelFactory {
            register(ConfigViewModel::class.java) {
                ConfigViewModel(configRepository)
            }
        }

    fun searchViewModelFactory(): ViewModelProvider.Factory =
        viewModelFactory {
            register(SearchViewModel::class.java) {
                SearchViewModel(searchRepository, watchHistoryRepository)
            }
        }

    fun sportsViewModelFactory(): ViewModelProvider.Factory =
        viewModelFactory {
            register(SportsViewModel::class.java) {
                SportsViewModel(sportsRepository)
            }
        }

    fun sportsSettingsViewModelFactory(): ViewModelProvider.Factory =
        viewModelFactory {
            register(SportsSettingsViewModel::class.java) {
                SportsSettingsViewModel(
                    sportsRepository = sportsRepository,
                    sportsChannelsRepository = sportsChannelsRepository
                )
            }
        }

    fun parentalSettingsViewModelFactory(): ViewModelProvider.Factory =
        viewModelFactory {
            register(ParentalSettingsViewModel::class.java) {
                ParentalSettingsViewModel(
                    parentalChannelsRepository = parentalChannelsRepository
                )
            }
        }

    /** Guía EPG canvas (Fase 4): ViewModel de la sección TV, con ámbito de Activity; sesión sobre la capa de datos validada. */
    fun epgGuideViewModelFactory(): ViewModelProvider.Factory =
        viewModelFactory {
            register(com.trama.trama.ui.androidtv.epg.EpgGuideViewModel::class.java) {
                com.trama.trama.ui.androidtv.epg.EpgGuideViewModel(
                    initialConfig = com.trama.trama.ui.androidtv.epg.render.EpgGuideConfigFactory.fromResources(appContext.resources),
                    channels = com.trama.trama.ui.androidtv.epg.data.real.TvGuideChannelSourceAdapter(tvGuideRepository),
                    refs = com.trama.trama.ui.androidtv.epg.data.real.TvEpgRefSourceAdapter(tvEpgService),
                    programs = com.trama.trama.ui.androidtv.epg.data.real.EpgWindowProgramSourceAdapter(epgWindowEngine),
                    categoryId = com.trama.trama.data.model.tv.TvGuideConstants.ALL_CHANNELS_ID,
                    log = { event, fields -> com.trama.trama.data.epg.EpgMetrics.log("EPG3", null, *(listOf("phase" to event) + fields.toList()).toTypedArray()) }
                )
            }
        }

    fun tvViewModelFactory(): ViewModelProvider.Factory =
        viewModelFactory {
            register(TvViewModel::class.java) {
                TvViewModel(
                    tvGuideRepository,
                    tvEpgService,
                    epgResolutionCache,
                    playlistRepository,
                    playlistCatalogInvalidator,
                    channelOptionsStore,
                    playlistUpdateCoordinator
                )
            }
        }

    private fun viewModelFactory(
        block: ViewModelFactoryBuilder.() -> Unit
    ): ViewModelProvider.Factory {
        val builder = ViewModelFactoryBuilder()
        builder.block()
        return TramaViewModelFactory(builder.build())
    }

    private class ViewModelFactoryBuilder {

        private val creators = mutableMapOf<Class<out ViewModel>, () -> ViewModel>()

        fun register(modelClass: Class<out ViewModel>, creator: () -> ViewModel) {
            creators[modelClass] = creator
        }

        fun build(): Map<Class<out ViewModel>, () -> ViewModel> = creators.toMap()
    }
}
