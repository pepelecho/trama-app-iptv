package com.trama.trama.backup.modules.settings

import com.trama.trama.backup.domain.BackupDatabaseScope
import com.trama.trama.backup.domain.BackupModuleHandler
import com.trama.trama.backup.domain.ValidationError
import com.trama.trama.backup.domain.ValidationResult
import com.trama.trama.data.local.dao.UserSettingsDao
import com.trama.trama.data.local.entities.UserSettingsEntity
import com.trama.trama.data.local.model.AppConfig
import com.trama.trama.data.local.model.AudioDecoderMode
import com.trama.trama.data.local.model.ExternalPlayerMode
import com.trama.trama.data.local.model.LiveReconnectMode
import com.trama.trama.data.local.model.NetworkTimeoutMode
import com.trama.trama.data.local.model.PlaybackAspectPreference
import com.trama.trama.data.local.model.PlaybackBufferMode
import com.trama.trama.data.local.model.PlaybackPlatformDefaults
import com.trama.trama.data.local.model.PlayerEngineType
import com.trama.trama.data.local.model.RecordingStorageType
import com.trama.trama.data.local.model.VideoDecoderMode
import com.trama.trama.data.local.model.VideoRenderEngine
import org.json.JSONObject

private const val MODULE_ID = "settings"

/**
 * Módulo de Configuración: exporta/restaura la fila única de [UserSettingsEntity]. `Raw` y
 * `Validated` son el mismo tipo ([SettingsDto]) porque no hay aquí referencias cruzadas a otros
 * módulos que validar — solo tipos, rangos y enums, todo local a esta tabla.
 */
class SettingsBackupHandler(
    private val userSettingsDao: UserSettingsDao,
    /**
     * El idioma de la interfaz se lee al arrancar de `AppLocalePrefs`, no de esta tabla: sin
     * avisar, el idioma restaurado quedaba en los ajustes pero la app seguía en el anterior.
     */
    private val onLanguageRestored: (String) -> Unit = {}
) : BackupModuleHandler<SettingsDto, SettingsDto> {

    override val moduleId: String = MODULE_ID

    override val schemaVersion: Int = 1

    override val databaseScope: BackupDatabaseScope = BackupDatabaseScope.USER_SETTINGS_DATABASE

    override fun toJson(raw: SettingsDto): Any = SettingsJson.serialize(raw)

    override fun fromJson(value: Any): ValidationResult<SettingsDto> {
        val json = value as? JSONObject ?: return ValidationResult.Invalid(
            listOf(ValidationError(MODULE_ID, "settings", "Expected a JSON object"))
        )
        return SettingsJson.deserialize(json)
    }

    override suspend fun export(): SettingsDto {
        val entity = userSettingsDao.get()
            ?: error("User settings not initialized yet, nothing to export")
        return entity.toSettingsDto()
    }

    override fun validate(raw: SettingsDto): ValidationResult<SettingsDto> {
        val errors = mutableListOf<ValidationError>()

        fun requireEnumValue(field: String, value: String, validValues: Set<String>) {
            if (value !in validValues) {
                errors += ValidationError(
                    MODULE_ID, field, "Unknown value '$value' (expected one of $validValues)"
                )
            }
        }

        if (raw.languageCode.isBlank()) {
            errors += ValidationError(MODULE_ID, "languageCode", "languageCode must not be blank")
        }
        if (raw.countryCode.isBlank()) {
            errors += ValidationError(MODULE_ID, "countryCode", "countryCode must not be blank")
        }

        requireEnumValue("videoDecoderMode", raw.videoDecoderMode, VIDEO_DECODER_VALUES)
        requireEnumValue("audioDecoderMode", raw.audioDecoderMode, AUDIO_DECODER_VALUES)
        requireEnumValue("playbackBufferMode", raw.playbackBufferMode, PLAYBACK_BUFFER_VALUES)
        requireEnumValue("playerEngineType", raw.playerEngineType, PLAYER_ENGINE_VALUES)
        requireEnumValue("videoRenderEngine", raw.videoRenderEngine, VIDEO_RENDER_VALUES)
        requireEnumValue("defaultAspectRatio", raw.defaultAspectRatio, ASPECT_RATIO_VALUES)
        requireEnumValue("vodAspectRatio", raw.vodAspectRatio, ASPECT_RATIO_VALUES)
        requireEnumValue("liveReconnectMode", raw.liveReconnectMode, LIVE_RECONNECT_VALUES)
        requireEnumValue("networkTimeoutMode", raw.networkTimeoutMode, NETWORK_TIMEOUT_VALUES)
        requireEnumValue("externalPlayerMode", raw.externalPlayerMode, EXTERNAL_PLAYER_VALUES)
        requireEnumValue("recordingStorageType", raw.recordingStorageType, RECORDING_STORAGE_VALUES)

        if (raw.liveReconnectMaxAttempts !in PlaybackPlatformDefaults.MIN_RETRY_ATTEMPTS..PlaybackPlatformDefaults.MAX_RETRY_ATTEMPTS) {
            errors += ValidationError(
                MODULE_ID,
                "liveReconnectMaxAttempts",
                "liveReconnectMaxAttempts must be within " +
                    "${PlaybackPlatformDefaults.MIN_RETRY_ATTEMPTS}..${PlaybackPlatformDefaults.MAX_RETRY_ATTEMPTS}"
            )
        }

        for ((field, value) in listOf(
            "programReminderMinutes" to raw.programReminderMinutes,
            "eventReminderMinutes" to raw.eventReminderMinutes,
            "recordingStartBeforeMinutes" to raw.recordingStartBeforeMinutes,
            "recordingStopAfterMinutes" to raw.recordingStopAfterMinutes
        )) {
            if (value < 0) {
                errors += ValidationError(MODULE_ID, field, "$field must not be negative")
            }
        }

        if (raw.nextEpisodePromptSeconds !in 0..AppConfig.MAX_NEXT_EPISODE_PROMPT_SECONDS) {
            errors += ValidationError(
                MODULE_ID,
                "nextEpisodePromptSeconds",
                "nextEpisodePromptSeconds must be within 0..${AppConfig.MAX_NEXT_EPISODE_PROMPT_SECONDS}"
            )
        }

        if (raw.parentalBlockedChannelsJson.isNotBlank()) {
            runCatching { JSONObject(raw.parentalBlockedChannelsJson) }
                .onFailure {
                    errors += ValidationError(
                        MODULE_ID,
                        "parentalBlockedChannelsJson",
                        "parentalBlockedChannelsJson is not valid JSON"
                    )
                }
        }

        return if (errors.isEmpty()) ValidationResult.Valid(raw) else ValidationResult.Invalid(errors)
    }

    override suspend fun restore(data: SettingsDto) {
        userSettingsDao.upsert(data.toEntity())
        onLanguageRestored(data.languageCode)
    }

    private companion object {
        val VIDEO_DECODER_VALUES = VideoDecoderMode.entries.map { it.storageValue }.toSet()
        val AUDIO_DECODER_VALUES = AudioDecoderMode.entries.map { it.storageValue }.toSet()
        val PLAYBACK_BUFFER_VALUES = PlaybackBufferMode.entries.map { it.storageValue }.toSet()
        val PLAYER_ENGINE_VALUES = PlayerEngineType.entries.map { it.storageValue }.toSet()
        val VIDEO_RENDER_VALUES = VideoRenderEngine.entries.map { it.storageValue }.toSet()
        val ASPECT_RATIO_VALUES = PlaybackAspectPreference.entries.map { it.storageValue }.toSet()
        val LIVE_RECONNECT_VALUES = LiveReconnectMode.entries.map { it.storageValue }.toSet()
        val NETWORK_TIMEOUT_VALUES = NetworkTimeoutMode.entries.map { it.storageValue }.toSet()
        val EXTERNAL_PLAYER_VALUES = ExternalPlayerMode.entries.map { it.storageValue }.toSet()
        val RECORDING_STORAGE_VALUES = RecordingStorageType.entries.map { it.storageValue }.toSet()
    }
}
