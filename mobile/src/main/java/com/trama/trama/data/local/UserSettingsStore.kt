package com.trama.trama.data.local

import com.trama.trama.data.local.model.GuideDoubleClickAction
import com.trama.trama.data.local.dao.UserSettingsDao
import com.trama.trama.data.local.datastore.ConfigDataStore
import com.trama.trama.data.local.entities.UserSettingsEntity
import com.trama.trama.data.local.model.AppConfig
import com.trama.trama.data.local.model.ExternalPlayerMode
import com.trama.trama.data.local.model.ParentalPinRepeatMode
import com.trama.trama.data.local.model.NetworkTimeoutMode
import com.trama.trama.data.local.model.PlaybackAspectPreference
import com.trama.trama.data.local.model.PlaybackBufferMode
import com.trama.trama.data.local.model.RecordingStorageType
import com.trama.trama.data.local.model.AudioDecoderMode
import com.trama.trama.data.local.model.PlaybackPlatformDefaults
import com.trama.trama.data.local.model.PlayerEngineType
import com.trama.trama.data.local.model.VideoDecoderMode
import com.trama.trama.data.local.model.VideoRenderEngine
import com.trama.trama.parental.ParentalPinValidator
import com.trama.trama.recording.RecordingMinuteOptions
import com.trama.trama.reminders.ReminderMinuteOptions
import com.trama.trama.reminders.SportsEventReminderMinuteOptions
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Persistencia durable de la configuración del usuario en Room (base de datos independiente
 * de la de playlists, que puede recrear migraciones destructivas).
 */
class UserSettingsStore(
    private val dao: UserSettingsDao,
    private val legacyDataStore: ConfigDataStore,
    private val isAndroidTv: Boolean = false
) {

    private val migrationMutex = Mutex()
    private val updateMutex = Mutex()

    val configFlow: Flow<AppConfig> = dao.observe()
        .map { entity -> entity?.toAppConfig() ?: AppConfig() }
        .distinctUntilChanged()

    suspend fun ensureMigrated() {
        migrationMutex.withLock {
            val existing = dao.get()
            if (existing != null) {
                // Arquitectura de motores: "Media3 + Software/Auto" es una combinación válida en
                // TODAS las plataformas. En TV, `Media3 + Software` se resuelve al decoder SW propio
                // de Media3 (sin nuestro FFmpeg de vídeo) en [EngineDecodePolicy], en el punto de
                // reproducción — no se normaliza el valor persistido.
                return
            }
            val legacy = runCatching { legacyDataStore.readSnapshot() }.getOrNull()
            val platformDefaults = if (isAndroidTv) {
                PlaybackPlatformDefaults.ANDROID_TV
            } else {
                PlaybackPlatformDefaults.MOBILE
            }
            val config = AppConfig.freshInstall(legacy, platformDefaults)
            dao.upsert(UserSettingsEntity.fromAppConfig(config))
        }
    }

    suspend fun currentConfig(): AppConfig {
        ensureMigrated()
        return dao.get()?.toAppConfig() ?: AppConfig()
    }

    suspend fun setLanguage(languageCode: String) {
        update { it.copy(languageCode = normalizeLanguage(languageCode)) }
    }

    suspend fun setCountry(countryCode: String) {
        update { it.copy(countryCode = normalizeCountry(countryCode)) }
    }

    suspend fun setRegion(languageCode: String, countryCode: String) {
        update {
            it.copy(
                languageCode = normalizeLanguage(languageCode),
                countryCode = normalizeCountry(countryCode)
            )
        }
    }

    suspend fun setLastChannelOnStart(value: Boolean) {
        update { it.copy(lastChannelOnStart = value) }
    }

    suspend fun setConfirmExitOnBack(value: Boolean) {
        update { it.copy(confirmExitOnBack = value) }
    }

    suspend fun setVideoDecoderMode(value: VideoDecoderMode) {
        update { it.copy(videoDecoderMode = value) }
    }

    suspend fun setAudioDecoderMode(value: AudioDecoderMode) {
        update { it.copy(audioDecoderMode = value) }
    }

    suspend fun setPlaybackBufferMode(value: PlaybackBufferMode) {
        update { it.copy(playbackBufferMode = value) }
    }

    suspend fun setVideoRenderEngine(value: VideoRenderEngine) {
        update { it.copy(videoRenderEngine = value) }
    }

    suspend fun setPlayerEngineType(value: PlayerEngineType) {
        // Motor y modo de decodificación son dimensiones independientes: cambiar de motor NO fuerza
        // el modo. "Media3 + Software/Auto" es válido en TV; su resolución real (sin nuestro FFmpeg
        // de vídeo en TV) la hace [EngineDecodePolicy] en el punto de reproducción.
        update { it.copy(playerEngineType = value) }
    }

    suspend fun setDefaultAspectRatio(value: PlaybackAspectPreference) {
        update { it.copy(defaultAspectRatio = value) }
    }

    suspend fun setVodAspectRatio(value: PlaybackAspectPreference) {
        update { it.copy(vodAspectRatio = value) }
    }

    suspend fun setNetworkTimeoutMode(value: NetworkTimeoutMode) {
        update { it.copy(networkTimeoutMode = value) }
    }

    suspend fun setKeepScreenOn(value: Boolean) {
        update { it.copy(keepScreenOn = value) }
    }

    suspend fun setAutoRetryChannels(value: Boolean) {
        update { it.copy(autoRetryChannels = value) }
    }

    suspend fun setGuideDoubleClickAction(value: GuideDoubleClickAction) {
        update { it.copy(guideDoubleClickAction = value) }
    }

    suspend fun setDisableChannelOptionsEditor(value: Boolean) {
        update { it.copy(disableChannelOptionsEditor = value) }
    }

    suspend fun setNextEpisodePromptSeconds(value: Int) {
        update {
            it.copy(
                nextEpisodePromptSeconds = value.coerceIn(0, AppConfig.MAX_NEXT_EPISODE_PROMPT_SECONDS)
            )
        }
    }

    suspend fun setLiveReconnectMaxAttempts(value: Int) {
        update {
            it.copy(
                liveReconnectMaxAttempts = value.coerceIn(
                    com.trama.trama.data.local.model.PlaybackPlatformDefaults.MIN_RETRY_ATTEMPTS,
                    com.trama.trama.data.local.model.PlaybackPlatformDefaults.MAX_RETRY_ATTEMPTS
                )
            )
        }
    }

    suspend fun setExternalPlayerMode(value: ExternalPlayerMode) {
        update { it.copy(externalPlayerMode = value) }
    }

    suspend fun setProgramReminderMinutes(value: Int) {
        update { it.copy(programReminderMinutes = ReminderMinuteOptions.coerce(value)) }
    }

    suspend fun setEventReminderMinutes(value: Int) {
        update { it.copy(eventReminderMinutes = SportsEventReminderMinuteOptions.coerce(value)) }
    }

    suspend fun setRecordingStartBeforeMinutes(value: Int) {
        update { it.copy(recordingStartBeforeMinutes = RecordingMinuteOptions.coerce(value)) }
    }

    suspend fun setRecordingStopAfterMinutes(value: Int) {
        update { it.copy(recordingStopAfterMinutes = RecordingMinuteOptions.coerce(value)) }
    }

    suspend fun setRecordingStorageType(value: RecordingStorageType) {
        update { it.copy(recordingStorageType = value) }
    }

    suspend fun setRecordingInternalFolder(value: String?) {
        update { it.copy(recordingInternalFolder = normalizeOptionalText(value)) }
    }

    suspend fun setRecordingStorageTreeUri(value: String?) {
        update { it.copy(recordingStorageTreeUri = normalizeOptionalText(value)) }
    }

    suspend fun setRecordingSmbHost(value: String?) {
        update { it.copy(recordingSmbHost = normalizeOptionalText(value)) }
    }

    suspend fun setRecordingSmbShare(value: String?) {
        update { it.copy(recordingSmbShare = normalizeOptionalText(value)) }
    }

    suspend fun setRecordingSmbUsername(value: String?) {
        update { it.copy(recordingSmbUsername = normalizeOptionalText(value)) }
    }

    suspend fun setRecordingSmbPassword(value: String?) {
        update { it.copy(recordingSmbPassword = normalizeOptionalText(value)) }
    }

    suspend fun setRecordingSmbPath(value: String?) {
        update { it.copy(recordingSmbPath = normalizeOptionalText(value)) }
    }

    suspend fun setRecordingSmbConnected(value: Boolean) {
        update { it.copy(recordingSmbConnected = value) }
    }

    /** Cambia varios campos del destino de grabación en una sola escritura (ver [com.trama.trama.recording.RecordingDestination]). */
    suspend fun applyRecordingDestination(transform: (AppConfig) -> AppConfig) {
        update(transform)
    }

    suspend fun resetSmbConnection() {
        update {
            it.copy(
                recordingSmbConnected = false,
                recordingSmbPath = null
            )
        }
    }

    suspend fun setParentalControlEnabled(value: Boolean) {
        update { it.copy(parentalControlEnabled = value) }
    }

    suspend fun setParentalPin(value: String?) {
        update { it.copy(parentalPin = ParentalPinValidator.normalize(value)) }
    }

    suspend fun setParentalProtectChannels(value: Boolean) {
        update { it.copy(parentalProtectChannels = value) }
    }

    suspend fun setParentalPinRepeatMode(value: ParentalPinRepeatMode) {
        update { it.copy(parentalPinRepeatMode = value) }
    }

    suspend fun setParentalProtectOptions(value: Boolean) {
        update { it.copy(parentalProtectOptions = value) }
    }

    suspend fun setParentalBlockedChannelsJson(value: String) {
        update { it.copy(parentalBlockedChannelsJson = value) }
    }

    private suspend fun update(transform: (AppConfig) -> AppConfig) {
        ensureMigrated()
        // Sin este mutex, dos setters llamados casi a la vez (normal al tocar
        // varios controles seguidos en Ajustes) pueden leer la misma fila
        // "vieja" en paralelo y la segunda escritura pisa a la primera al
        // reescribir la fila entera - el ajuste cambiado por la primera
        // llamada revierte silenciosamente sin que el usuario lo note.
        updateMutex.withLock {
            val current = dao.get()?.toAppConfig() ?: AppConfig()
            val updated = transform(current)
            if (updated == current) return@withLock
            dao.upsert(UserSettingsEntity.fromAppConfig(updated))
        }
    }

    private fun normalizeLanguage(raw: String): String =
        raw.trim().lowercase().ifBlank { AppConfig.DEFAULT_LANGUAGE }

    private fun normalizeCountry(raw: String): String =
        raw.trim().uppercase().ifBlank { AppConfig.DEFAULT_COUNTRY }

    private fun normalizeOptionalText(raw: String?): String? =
        raw?.trim()?.takeIf { it.isNotBlank() }
}
