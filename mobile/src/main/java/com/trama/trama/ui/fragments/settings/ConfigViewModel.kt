package com.trama.trama.ui.fragments.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.asLiveData
import androidx.lifecycle.viewModelScope
import com.trama.trama.data.local.model.GuideDoubleClickAction
import com.trama.trama.data.local.model.ExternalPlayerMode
import com.trama.trama.data.local.model.ParentalPinRepeatMode
import com.trama.trama.data.local.model.NetworkTimeoutMode
import com.trama.trama.data.local.model.PlaybackBufferMode
import com.trama.trama.data.local.model.PlayerEngineType
import com.trama.trama.data.local.model.RecordingStorageType
import com.trama.trama.data.local.model.AudioDecoderMode
import com.trama.trama.data.local.model.VideoDecoderMode
import com.trama.trama.data.local.model.VideoRenderEngine
import com.trama.trama.data.repository.ConfigRepository
import kotlinx.coroutines.launch

class ConfigViewModel(
    private val repository: ConfigRepository
) : ViewModel() {

    val config = repository.configFlow.asLiveData()

    fun setLastChannelOnStart(value: Boolean) {
        viewModelScope.launch { repository.setLastChannelOnStart(value) }
    }

    fun setConfirmExitOnBack(value: Boolean) {
        viewModelScope.launch { repository.setConfirmExitOnBack(value) }
    }

    fun setVideoDecoderMode(value: VideoDecoderMode) {
        viewModelScope.launch { repository.setVideoDecoderMode(value) }
    }

    fun setAudioDecoderMode(value: AudioDecoderMode) {
        viewModelScope.launch { repository.setAudioDecoderMode(value) }
    }

    fun setPlaybackBufferMode(value: PlaybackBufferMode) {
        viewModelScope.launch { repository.setPlaybackBufferMode(value) }
    }

    fun setVideoRenderEngine(value: VideoRenderEngine) {
        viewModelScope.launch { repository.setVideoRenderEngine(value) }
    }

    fun setPlayerEngineType(value: PlayerEngineType) {
        viewModelScope.launch { repository.setPlayerEngineType(value) }
    }

    fun setNetworkTimeoutMode(value: NetworkTimeoutMode) {
        viewModelScope.launch { repository.setNetworkTimeoutMode(value) }
    }

    fun setKeepScreenOn(value: Boolean) {
        viewModelScope.launch { repository.setKeepScreenOn(value) }
    }

    fun setAutoRetryChannels(value: Boolean) {
        viewModelScope.launch { repository.setAutoRetryChannels(value) }
    }

    fun setGuideDoubleClickAction(value: GuideDoubleClickAction) {
        viewModelScope.launch { repository.setGuideDoubleClickAction(value) }
    }

    fun setDisableChannelOptionsEditor(value: Boolean) {
        viewModelScope.launch { repository.setDisableChannelOptionsEditor(value) }
    }

    fun setNextEpisodePromptSeconds(value: Int) {
        viewModelScope.launch { repository.setNextEpisodePromptSeconds(value) }
    }

    fun setLiveReconnectMaxAttempts(value: Int) {
        viewModelScope.launch { repository.setLiveReconnectMaxAttempts(value) }
    }

    fun setExternalPlayerMode(value: ExternalPlayerMode) {
        viewModelScope.launch { repository.setExternalPlayerMode(value) }
    }

    fun setProgramReminderMinutes(value: Int) {
        viewModelScope.launch { repository.setProgramReminderMinutes(value) }
    }

    fun setEventReminderMinutes(value: Int) {
        viewModelScope.launch { repository.setEventReminderMinutes(value) }
    }

    fun setRecordingStartBeforeMinutes(value: Int) {
        viewModelScope.launch { repository.setRecordingStartBeforeMinutes(value) }
    }

    fun setRecordingStopAfterMinutes(value: Int) {
        viewModelScope.launch { repository.setRecordingStopAfterMinutes(value) }
    }

    fun setRecordingStorageType(value: RecordingStorageType) {
        viewModelScope.launch { repository.setRecordingStorageType(value) }
    }

    fun setRecordingInternalFolder(value: String?) {
        viewModelScope.launch { repository.setRecordingInternalFolder(value) }
    }

    fun setRecordingStorageTreeUri(value: String?) {
        viewModelScope.launch { repository.setRecordingStorageTreeUri(value) }
    }

    fun setRecordingSmbHost(value: String?) {
        viewModelScope.launch { repository.setRecordingSmbHost(value) }
    }

    fun setRecordingSmbShare(value: String?) {
        viewModelScope.launch { repository.setRecordingSmbShare(value) }
    }

    fun setRecordingSmbUsername(value: String?) {
        viewModelScope.launch { repository.setRecordingSmbUsername(value) }
    }

    fun setRecordingSmbPassword(value: String?) {
        viewModelScope.launch { repository.setRecordingSmbPassword(value) }
    }

    fun setRecordingSmbPath(value: String?) {
        viewModelScope.launch { repository.setRecordingSmbPath(value) }
    }

    fun setRecordingSmbConnected(value: Boolean) {
        viewModelScope.launch { repository.setRecordingSmbConnected(value) }
    }

    fun applyRecordingDestination(transform: (com.trama.trama.data.local.model.AppConfig) -> com.trama.trama.data.local.model.AppConfig) {
        viewModelScope.launch { repository.applyRecordingDestination(transform) }
    }

    fun resetSmbConnection() {
        viewModelScope.launch { repository.resetSmbConnection() }
    }

    fun setParentalControlEnabled(value: Boolean) {
        viewModelScope.launch { repository.setParentalControlEnabled(value) }
    }

    fun setParentalPin(value: String?) {
        viewModelScope.launch { repository.setParentalPin(value) }
    }

    fun setParentalProtectChannels(value: Boolean) {
        viewModelScope.launch { repository.setParentalProtectChannels(value) }
    }

    fun setParentalPinRepeatMode(value: ParentalPinRepeatMode) {
        viewModelScope.launch { repository.setParentalPinRepeatMode(value) }
    }

    fun setParentalProtectOptions(value: Boolean) {
        viewModelScope.launch { repository.setParentalProtectOptions(value) }
    }
}
