package com.trama.trama.data.local.entities

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.trama.trama.data.local.model.AppConfig
import com.trama.trama.data.local.model.ExternalPlayerMode
import com.trama.trama.data.local.model.GuideDoubleClickAction
import com.trama.trama.data.local.model.ParentalPinRepeatMode
import com.trama.trama.data.local.model.LiveReconnectMode
import com.trama.trama.data.local.model.NetworkTimeoutMode
import com.trama.trama.data.local.model.PlaybackAspectPreference
import com.trama.trama.data.local.model.RecordingStorageType
import com.trama.trama.data.local.model.PlaybackPlatformDefaults
import com.trama.trama.data.local.model.PlaybackBufferMode
import com.trama.trama.data.local.model.PlayerEngineType
import com.trama.trama.data.local.model.AudioDecoderMode
import com.trama.trama.data.local.model.VideoDecoderMode
import com.trama.trama.data.local.model.VideoRenderEngine

@Entity(tableName = "user_settings")
data class UserSettingsEntity(
    @PrimaryKey
    val id: Int = SINGLETON_ID,
    val languageCode: String,
    val countryCode: String,
    val lastChannelOnStart: Boolean,
    val confirmExitOnBack: Boolean,
    val userAgent: String?,
    val udpProxy: String?,
    val videoDecoderMode: String = PlaybackPlatformDefaults.MOBILE.videoDecoderMode.storageValue,
    val audioDecoderMode: String = PlaybackPlatformDefaults.MOBILE.audioDecoderMode.storageValue,
    val playbackBufferMode: String = PlaybackPlatformDefaults.MOBILE.playbackBufferMode.storageValue,
    val playerEngineType: String = PlaybackPlatformDefaults.MOBILE.playerEngineType.storageValue,
    val videoRenderEngine: String = PlaybackPlatformDefaults.MOBILE.videoRenderEngine.storageValue,
    val defaultAspectRatio: String = PlaybackAspectPreference.DEFAULT.storageValue,
    val vodAspectRatio: String = PlaybackAspectPreference.VOD_DEFAULT.storageValue,
    val liveReconnectMode: String = LiveReconnectMode.DEFAULT.storageValue,
    val networkTimeoutMode: String = PlaybackPlatformDefaults.MOBILE.networkTimeoutMode.storageValue,
    val resumeVodPlayback: Boolean = true,
    val liveFastZap: Boolean = true,
    val useGlobalUserAgentForVod: Boolean = false,
    val keepScreenOn: Boolean = true,
    val autoRetryChannels: Boolean = true,
    val liveReconnectMaxAttempts: Int = PlaybackPlatformDefaults.DEFAULT_RETRY_ATTEMPTS,
    val externalPlayerMode: String = PlaybackPlatformDefaults.MOBILE.externalPlayerMode.storageValue,
    val programReminderMinutes: Int = AppConfig.DEFAULT_PROGRAM_REMINDER_MINUTES,
    val eventReminderMinutes: Int = AppConfig.DEFAULT_EVENT_REMINDER_MINUTES,
    val recordingStartBeforeMinutes: Int = AppConfig.DEFAULT_RECORDING_START_BEFORE_MINUTES,
    val recordingStopAfterMinutes: Int = AppConfig.DEFAULT_RECORDING_STOP_AFTER_MINUTES,
    val recordingStorageType: String = RecordingStorageType.DEFAULT.storageValue,
    val recordingInternalFolder: String? = null,
    val recordingStorageTreeUri: String? = null,
    val recordingSmbHost: String? = null,
    val recordingSmbShare: String? = null,
    val recordingSmbUsername: String? = null,
    val recordingSmbPassword: String? = null,
    val recordingSmbPath: String? = null,
    val recordingSmbConnected: Boolean = false,
    val parentalControlEnabled: Boolean = AppConfig.DEFAULT_PARENTAL_CONTROL_ENABLED,
    val parentalPin: String? = null,
    val parentalProtectChannels: Boolean = AppConfig.DEFAULT_PARENTAL_PROTECT_CHANNELS,
    val parentalProtectOptions: Boolean = AppConfig.DEFAULT_PARENTAL_PROTECT_OPTIONS,
    val parentalBlockedChannelsJson: String = "",
    val parentalPinRepeatMode: String = ParentalPinRepeatMode.DEFAULT.storageValue,
    val disableChannelOptionsEditor: Boolean = false,
    val nextEpisodePromptSeconds: Int = AppConfig.DEFAULT_NEXT_EPISODE_PROMPT_SECONDS,
    val guideDoubleClickAction: String = GuideDoubleClickAction.DEFAULT.storageValue
) {
    fun toAppConfig(): AppConfig = AppConfig(
        languageCode = languageCode,
        countryCode = countryCode,
        lastChannelOnStart = lastChannelOnStart,
        confirmExitOnBack = confirmExitOnBack,
        userAgent = userAgent?.trim()?.takeIf { it.isNotBlank() },
        udpProxy = udpProxy?.trim()?.takeIf { it.isNotBlank() },
        videoDecoderMode = VideoDecoderMode.fromStorage(videoDecoderMode),
        audioDecoderMode = AudioDecoderMode.fromStorage(audioDecoderMode),
        playbackBufferMode = PlaybackBufferMode.fromStorage(playbackBufferMode),
        playerEngineType = PlayerEngineType.fromStorage(playerEngineType),
        videoRenderEngine = VideoRenderEngine.fromStorage(videoRenderEngine),
        defaultAspectRatio = PlaybackAspectPreference.fromStorage(defaultAspectRatio),
        vodAspectRatio = PlaybackAspectPreference.entries.firstOrNull { it.storageValue == vodAspectRatio }
            ?: PlaybackAspectPreference.VOD_DEFAULT,
        liveReconnectMode = LiveReconnectMode.fromStorage(liveReconnectMode),
        networkTimeoutMode = NetworkTimeoutMode.fromStorage(networkTimeoutMode),
        resumeVodPlayback = resumeVodPlayback,
        liveFastZap = liveFastZap,
        useGlobalUserAgentForVod = useGlobalUserAgentForVod,
        keepScreenOn = keepScreenOn,
        autoRetryChannels = autoRetryChannels,
        liveReconnectMaxAttempts = liveReconnectMaxAttempts.coerceIn(
            PlaybackPlatformDefaults.MIN_RETRY_ATTEMPTS,
            PlaybackPlatformDefaults.MAX_RETRY_ATTEMPTS
        ),
        externalPlayerMode = ExternalPlayerMode.fromStorage(externalPlayerMode),
        programReminderMinutes = programReminderMinutes,
        eventReminderMinutes = eventReminderMinutes,
        recordingStartBeforeMinutes = recordingStartBeforeMinutes,
        recordingStopAfterMinutes = recordingStopAfterMinutes,
        recordingStorageType = RecordingStorageType.fromStorage(recordingStorageType),
        recordingInternalFolder = recordingInternalFolder?.trim()?.takeIf { it.isNotBlank() },
        recordingStorageTreeUri = recordingStorageTreeUri?.trim()?.takeIf { it.isNotBlank() },
        recordingSmbHost = recordingSmbHost?.trim()?.takeIf { it.isNotBlank() },
        recordingSmbShare = recordingSmbShare?.trim()?.takeIf { it.isNotBlank() },
        recordingSmbUsername = recordingSmbUsername?.trim()?.takeIf { it.isNotBlank() },
        recordingSmbPassword = recordingSmbPassword?.trim()?.takeIf { it.isNotBlank() },
        recordingSmbPath = recordingSmbPath?.trim()?.takeIf { it.isNotBlank() },
        recordingSmbConnected = recordingSmbConnected,
        parentalControlEnabled = parentalControlEnabled,
        parentalPin = parentalPin?.trim()?.takeIf { it.isNotBlank() },
        parentalProtectChannels = parentalProtectChannels,
        parentalProtectOptions = parentalProtectOptions,
        parentalBlockedChannelsJson = parentalBlockedChannelsJson,
        parentalPinRepeatMode = ParentalPinRepeatMode.fromStorage(parentalPinRepeatMode),
        disableChannelOptionsEditor = disableChannelOptionsEditor,
        nextEpisodePromptSeconds = nextEpisodePromptSeconds.coerceIn(0, AppConfig.MAX_NEXT_EPISODE_PROMPT_SECONDS),
        guideDoubleClickAction = GuideDoubleClickAction.fromStorage(guideDoubleClickAction)
    )

    companion object {
        const val SINGLETON_ID = 1

        fun fromAppConfig(config: AppConfig): UserSettingsEntity = UserSettingsEntity(
            id = SINGLETON_ID,
            languageCode = config.languageCode,
            countryCode = config.countryCode,
            lastChannelOnStart = config.lastChannelOnStart,
            confirmExitOnBack = config.confirmExitOnBack,
            userAgent = config.userAgent,
            udpProxy = config.udpProxy,
            videoDecoderMode = config.videoDecoderMode.storageValue,
            audioDecoderMode = config.audioDecoderMode.storageValue,
            playbackBufferMode = config.playbackBufferMode.storageValue,
            playerEngineType = config.playerEngineType.storageValue,
            videoRenderEngine = config.videoRenderEngine.storageValue,
            defaultAspectRatio = config.defaultAspectRatio.storageValue,
            vodAspectRatio = config.vodAspectRatio.storageValue,
            liveReconnectMode = config.liveReconnectMode.storageValue,
            networkTimeoutMode = config.networkTimeoutMode.storageValue,
            resumeVodPlayback = config.resumeVodPlayback,
            liveFastZap = config.liveFastZap,
            useGlobalUserAgentForVod = config.useGlobalUserAgentForVod,
            keepScreenOn = config.keepScreenOn,
            autoRetryChannels = config.autoRetryChannels,
            liveReconnectMaxAttempts = config.liveReconnectMaxAttempts,
            externalPlayerMode = config.externalPlayerMode.storageValue,
            programReminderMinutes = config.programReminderMinutes,
            eventReminderMinutes = config.eventReminderMinutes,
            recordingStartBeforeMinutes = config.recordingStartBeforeMinutes,
            recordingStopAfterMinutes = config.recordingStopAfterMinutes,
            recordingStorageType = config.recordingStorageType.storageValue,
            recordingInternalFolder = config.recordingInternalFolder,
            recordingStorageTreeUri = config.recordingStorageTreeUri,
            recordingSmbHost = config.recordingSmbHost,
            recordingSmbShare = config.recordingSmbShare,
            recordingSmbUsername = config.recordingSmbUsername,
            recordingSmbPassword = config.recordingSmbPassword,
            recordingSmbPath = config.recordingSmbPath,
            recordingSmbConnected = config.recordingSmbConnected,
            parentalControlEnabled = config.parentalControlEnabled,
            parentalPin = config.parentalPin,
            parentalProtectChannels = config.parentalProtectChannels,
            parentalProtectOptions = config.parentalProtectOptions,
            parentalBlockedChannelsJson = config.parentalBlockedChannelsJson,
            parentalPinRepeatMode = config.parentalPinRepeatMode.storageValue,
            disableChannelOptionsEditor = config.disableChannelOptionsEditor,
            nextEpisodePromptSeconds = config.nextEpisodePromptSeconds,
            guideDoubleClickAction = config.guideDoubleClickAction.storageValue
        )
    }
}
