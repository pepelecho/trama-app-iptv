package com.trama.trama.data.repository

import android.content.Context
import com.trama.trama.data.local.model.GuideDoubleClickAction
import com.trama.trama.core.util.AppLocalePrefs
import com.trama.trama.data.local.UserSettingsStore
import com.trama.trama.data.local.model.AppConfig
import com.trama.trama.ui.sports.SportsCountryNotifier
import com.trama.trama.data.local.model.ExternalPlayerMode
import com.trama.trama.data.local.model.ParentalPinRepeatMode
import com.trama.trama.data.local.model.NetworkTimeoutMode
import com.trama.trama.data.local.model.PlaybackAspectPreference
import com.trama.trama.data.local.model.PlaybackBufferMode
import com.trama.trama.data.local.model.RecordingStorageType
import com.trama.trama.data.local.model.AudioDecoderMode
import com.trama.trama.data.local.model.PlayerEngineType
import com.trama.trama.data.local.model.VideoDecoderMode
import com.trama.trama.data.local.model.VideoRenderEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn

class ConfigRepository(
    private val userSettingsStore: UserSettingsStore,
    private val appContext: Context,
    private val scope: CoroutineScope
) {

    val configFlow: Flow<AppConfig> = userSettingsStore.configFlow

    /**
     * Snapshot en memoria de [configFlow], legible de forma síncrona sin bloquear el hilo
     * llamador ni consultar Room. Sustituye a los `runBlocking(Dispatchers.IO)` que antes se
     * repetían en cada cambio de canal (PlayerManager/PlaybackLauncher).
     */
    val configState: StateFlow<AppConfig> =
        configFlow.stateIn(scope, SharingStarted.Eagerly, AppConfig())

    suspend fun ensureMigrated() = userSettingsStore.ensureMigrated()

    suspend fun currentConfig(): AppConfig = userSettingsStore.currentConfig()

    suspend fun setLanguage(languageCode: String) {
        userSettingsStore.setLanguage(languageCode)
        AppLocalePrefs.persistSync(appContext, languageCode)
    }

    suspend fun setCountry(countryCode: String) {
        userSettingsStore.setCountry(countryCode)
        SportsCountryNotifier.notifyCountryChanged(countryCode)
    }

    suspend fun setRegion(languageCode: String, countryCode: String) {
        userSettingsStore.setRegion(languageCode, countryCode)
        AppLocalePrefs.persistSync(appContext, languageCode)
        SportsCountryNotifier.notifyCountryChanged(countryCode)
    }

    suspend fun setLastChannelOnStart(value: Boolean) =
        userSettingsStore.setLastChannelOnStart(value)

    suspend fun setConfirmExitOnBack(value: Boolean) =
        userSettingsStore.setConfirmExitOnBack(value)

    suspend fun setVideoDecoderMode(value: VideoDecoderMode) =
        userSettingsStore.setVideoDecoderMode(value)

    suspend fun setAudioDecoderMode(value: AudioDecoderMode) =
        userSettingsStore.setAudioDecoderMode(value)

    suspend fun setPlaybackBufferMode(value: PlaybackBufferMode) =
        userSettingsStore.setPlaybackBufferMode(value)

    suspend fun setVideoRenderEngine(value: VideoRenderEngine) =
        userSettingsStore.setVideoRenderEngine(value)

    suspend fun setPlayerEngineType(value: PlayerEngineType) =
        userSettingsStore.setPlayerEngineType(value)

    suspend fun setDefaultAspectRatio(value: PlaybackAspectPreference) =
        userSettingsStore.setDefaultAspectRatio(value)

    suspend fun setVodAspectRatio(value: PlaybackAspectPreference) =
        userSettingsStore.setVodAspectRatio(value)

    suspend fun setNetworkTimeoutMode(value: NetworkTimeoutMode) =
        userSettingsStore.setNetworkTimeoutMode(value)

    suspend fun setKeepScreenOn(value: Boolean) =
        userSettingsStore.setKeepScreenOn(value)

    suspend fun setAutoRetryChannels(value: Boolean) =
        userSettingsStore.setAutoRetryChannels(value)

    suspend fun setGuideDoubleClickAction(value: GuideDoubleClickAction) =
        userSettingsStore.setGuideDoubleClickAction(value)

    suspend fun setDisableChannelOptionsEditor(value: Boolean) =
        userSettingsStore.setDisableChannelOptionsEditor(value)

    suspend fun setNextEpisodePromptSeconds(value: Int) =
        userSettingsStore.setNextEpisodePromptSeconds(value)

    suspend fun setLiveReconnectMaxAttempts(value: Int) =
        userSettingsStore.setLiveReconnectMaxAttempts(value)

    suspend fun setExternalPlayerMode(value: ExternalPlayerMode) =
        userSettingsStore.setExternalPlayerMode(value)

    suspend fun setProgramReminderMinutes(value: Int) =
        userSettingsStore.setProgramReminderMinutes(value)

    suspend fun setEventReminderMinutes(value: Int) =
        userSettingsStore.setEventReminderMinutes(value)

    suspend fun setRecordingStartBeforeMinutes(value: Int) =
        userSettingsStore.setRecordingStartBeforeMinutes(value)

    suspend fun setRecordingStopAfterMinutes(value: Int) =
        userSettingsStore.setRecordingStopAfterMinutes(value)

    suspend fun setRecordingStorageType(value: RecordingStorageType) =
        userSettingsStore.setRecordingStorageType(value)

    suspend fun setRecordingInternalFolder(value: String?) =
        userSettingsStore.setRecordingInternalFolder(value)

    suspend fun setRecordingStorageTreeUri(value: String?) =
        userSettingsStore.setRecordingStorageTreeUri(value)

    suspend fun setRecordingSmbHost(value: String?) =
        userSettingsStore.setRecordingSmbHost(value)

    suspend fun setRecordingSmbShare(value: String?) =
        userSettingsStore.setRecordingSmbShare(value)

    suspend fun setRecordingSmbUsername(value: String?) =
        userSettingsStore.setRecordingSmbUsername(value)

    suspend fun setRecordingSmbPassword(value: String?) =
        userSettingsStore.setRecordingSmbPassword(value)

    suspend fun setRecordingSmbPath(value: String?) =
        userSettingsStore.setRecordingSmbPath(value)

    suspend fun setRecordingSmbConnected(value: Boolean) =
        userSettingsStore.setRecordingSmbConnected(value)

    suspend fun applyRecordingDestination(transform: (AppConfig) -> AppConfig) =
        userSettingsStore.applyRecordingDestination(transform)

    suspend fun resetSmbConnection() =
        userSettingsStore.resetSmbConnection()

    suspend fun setParentalControlEnabled(value: Boolean) =
        userSettingsStore.setParentalControlEnabled(value)

    suspend fun setParentalPin(value: String?) =
        userSettingsStore.setParentalPin(value)

    suspend fun setParentalProtectChannels(value: Boolean) =
        userSettingsStore.setParentalProtectChannels(value)

    suspend fun setParentalPinRepeatMode(value: ParentalPinRepeatMode) =
        userSettingsStore.setParentalPinRepeatMode(value)

    suspend fun setParentalProtectOptions(value: Boolean) =
        userSettingsStore.setParentalProtectOptions(value)

    suspend fun setParentalBlockedChannelsJson(value: String) =
        userSettingsStore.setParentalBlockedChannelsJson(value)
}
