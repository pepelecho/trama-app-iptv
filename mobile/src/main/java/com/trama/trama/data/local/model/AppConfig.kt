package com.trama.trama.data.local.model

data class AppConfig(
    val languageCode: String = DEFAULT_LANGUAGE,
    val countryCode: String = DEFAULT_COUNTRY,
    val lastChannelOnStart: Boolean = DEFAULT_LAST_CHANNEL_ON_START,
    val confirmExitOnBack: Boolean = DEFAULT_CONFIRM_EXIT_ON_BACK,
    val userAgent: String? = null,
    val udpProxy: String? = null,
    val videoDecoderMode: VideoDecoderMode = MOBILE_DEFAULTS.videoDecoderMode,
    val audioDecoderMode: AudioDecoderMode = MOBILE_DEFAULTS.audioDecoderMode,
    val playbackBufferMode: PlaybackBufferMode = MOBILE_DEFAULTS.playbackBufferMode,
    val playerEngineType: PlayerEngineType = MOBILE_DEFAULTS.playerEngineType,
    val videoRenderEngine: VideoRenderEngine = MOBILE_DEFAULTS.videoRenderEngine,
    val defaultAspectRatio: PlaybackAspectPreference = PlaybackAspectPreference.DEFAULT,
    /** Aspecto de películas, series y grabaciones (VodPlayerActivity). Independiente del de los
     *  canales ([defaultAspectRatio]): el VOD declara bien su proporción y debe respetarse. */
    val vodAspectRatio: PlaybackAspectPreference = PlaybackAspectPreference.VOD_DEFAULT,
    val liveReconnectMode: LiveReconnectMode = LiveReconnectMode.DEFAULT,
    val networkTimeoutMode: NetworkTimeoutMode = MOBILE_DEFAULTS.networkTimeoutMode,
    val resumeVodPlayback: Boolean = true,
    val liveFastZap: Boolean = true,
    val useGlobalUserAgentForVod: Boolean = false,
    val keepScreenOn: Boolean = MOBILE_DEFAULTS.keepScreenOn,
    val autoRetryChannels: Boolean = MOBILE_DEFAULTS.autoRetryChannels,
    val liveReconnectMaxAttempts: Int = MOBILE_DEFAULTS.liveReconnectMaxAttempts,
    val externalPlayerMode: ExternalPlayerMode = MOBILE_DEFAULTS.externalPlayerMode,
    val programReminderMinutes: Int = DEFAULT_PROGRAM_REMINDER_MINUTES,
    val eventReminderMinutes: Int = DEFAULT_EVENT_REMINDER_MINUTES,
    val recordingStartBeforeMinutes: Int = DEFAULT_RECORDING_START_BEFORE_MINUTES,
    val recordingStopAfterMinutes: Int = DEFAULT_RECORDING_STOP_AFTER_MINUTES,
    val recordingStorageType: RecordingStorageType = RecordingStorageType.DEFAULT,
    val recordingInternalFolder: String? = null,
    val recordingStorageTreeUri: String? = null,
    val recordingSmbHost: String? = null,
    val recordingSmbShare: String? = null,
    val recordingSmbUsername: String? = null,
    val recordingSmbPassword: String? = null,
    val recordingSmbPath: String? = null,
    val recordingSmbConnected: Boolean = false,
    val parentalControlEnabled: Boolean = DEFAULT_PARENTAL_CONTROL_ENABLED,
    val parentalPin: String? = null,
    val parentalProtectChannels: Boolean = DEFAULT_PARENTAL_PROTECT_CHANNELS,
    val parentalProtectOptions: Boolean = DEFAULT_PARENTAL_PROTECT_OPTIONS,
    val parentalBlockedChannelsJson: String = "",
    /** "Volver a pedir el PIN cuando": duración de la autorización del PIN de canal. */
    val parentalPinRepeatMode: ParentalPinRepeatMode = ParentalPinRepeatMode.DEFAULT,
    /** Editor de opciones de canal (doble click en TV / mantener pulsado en móvil, sobre un
     *  canal/programa): `true` lo desactiva por completo, en ambas plataformas. Habilitado por
     *  defecto. */
    val disableChannelOptionsEditor: Boolean = false,
    /** Antelación (segundos antes del final del capítulo) con la que el reproductor muestra
     *  "Reproducir siguiente capítulo". 0 = desactivado. Valores: NextEpisodePromptOptions. */
    val nextEpisodePromptSeconds: Int = DEFAULT_NEXT_EPISODE_PROMPT_SECONDS,
    /** Qué abre la guía de TV al pulsar OK dos veces sobre un programa (solo TV; el móvil sigue
     *  usando [disableChannelOptionsEditor]). */
    val guideDoubleClickAction: GuideDoubleClickAction = GuideDoubleClickAction.DEFAULT
) {
    companion object {
        private val MOBILE_DEFAULTS = PlaybackPlatformDefaults.MOBILE

        const val DEFAULT_LANGUAGE = "en"
        const val DEFAULT_COUNTRY = "ES"
        const val DEFAULT_LAST_CHANNEL_ON_START = false
        const val DEFAULT_CONFIRM_EXIT_ON_BACK = true
        const val DEFAULT_PROGRAM_REMINDER_MINUTES = 5
        const val DEFAULT_EVENT_REMINDER_MINUTES = 30
        const val DEFAULT_RECORDING_START_BEFORE_MINUTES = 2
        const val DEFAULT_RECORDING_STOP_AFTER_MINUTES = 2
        const val DEFAULT_PARENTAL_CONTROL_ENABLED = false
        const val DEFAULT_PARENTAL_PROTECT_CHANNELS = false
        const val DEFAULT_PARENTAL_PROTECT_OPTIONS = false
        const val DEFAULT_NEXT_EPISODE_PROMPT_SECONDS = 60
        const val MAX_NEXT_EPISODE_PROMPT_SECONDS = 300
        const val MIN_PARENTAL_PIN_LENGTH = 4
        const val MAX_PARENTAL_PIN_LENGTH = 4

        /** Configuración inicial: ajustes generales opcionales + reproducción según plataforma. */
        fun freshInstall(
            legacyGeneral: AppConfig? = null,
            platformDefaults: PlaybackPlatformDefaults.Snapshot = PlaybackPlatformDefaults.MOBILE
        ): AppConfig = PlaybackPlatformDefaults.applyTo(
            AppConfig(
                languageCode = legacyGeneral?.languageCode ?: DEFAULT_LANGUAGE,
                countryCode = legacyGeneral?.countryCode ?: DEFAULT_COUNTRY,
                lastChannelOnStart = legacyGeneral?.lastChannelOnStart ?: DEFAULT_LAST_CHANNEL_ON_START,
                confirmExitOnBack = legacyGeneral?.confirmExitOnBack ?: DEFAULT_CONFIRM_EXIT_ON_BACK,
                userAgent = legacyGeneral?.userAgent,
                udpProxy = legacyGeneral?.udpProxy
            ),
            snapshot = platformDefaults
        )

        /** Combina ajustes generales legados con los defaults de reproducción de la plataforma. */
        fun mergeLegacy(
            legacy: AppConfig,
            platformDefaults: PlaybackPlatformDefaults.Snapshot = PlaybackPlatformDefaults.MOBILE
        ): AppConfig = freshInstall(legacy, platformDefaults)
    }
}
