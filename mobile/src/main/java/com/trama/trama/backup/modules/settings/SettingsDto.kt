package com.trama.trama.backup.modules.settings

/**
 * Espejo 1:1 de [com.trama.trama.data.local.entities.UserSettingsEntity], sin el `id` (siempre el
 * mismo singleton). Los campos de enums se guardan como su `storageValue` de texto, igual que en la
 * entidad — [SettingsBackupHandler] valida que sean uno de los valores conocidos al restaurar.
 */
data class SettingsDto(
    val languageCode: String,
    val countryCode: String,
    val lastChannelOnStart: Boolean,
    val confirmExitOnBack: Boolean,
    val userAgent: String?,
    val udpProxy: String?,
    val videoDecoderMode: String,
    val audioDecoderMode: String,
    val playbackBufferMode: String,
    val playerEngineType: String,
    val videoRenderEngine: String,
    val defaultAspectRatio: String,
    val vodAspectRatio: String,
    val liveReconnectMode: String,
    val networkTimeoutMode: String,
    val resumeVodPlayback: Boolean,
    val liveFastZap: Boolean,
    val useGlobalUserAgentForVod: Boolean,
    val keepScreenOn: Boolean,
    val autoRetryChannels: Boolean,
    val liveReconnectMaxAttempts: Int,
    val externalPlayerMode: String,
    val programReminderMinutes: Int,
    val eventReminderMinutes: Int,
    val recordingStartBeforeMinutes: Int,
    val recordingStopAfterMinutes: Int,
    val recordingStorageType: String,
    val recordingInternalFolder: String?,
    val recordingStorageTreeUri: String?,
    val recordingSmbHost: String?,
    val recordingSmbShare: String?,
    val recordingSmbUsername: String?,
    val recordingSmbPassword: String?,
    val recordingSmbPath: String?,
    val recordingSmbConnected: Boolean,
    val parentalControlEnabled: Boolean,
    val parentalPin: String?,
    val parentalProtectChannels: Boolean,
    val parentalProtectOptions: Boolean,
    val parentalBlockedChannelsJson: String,
    val parentalPinRepeatMode: String,
    val disableChannelOptionsEditor: Boolean,
    val nextEpisodePromptSeconds: Int,
    val guideDoubleClickAction: String
)
