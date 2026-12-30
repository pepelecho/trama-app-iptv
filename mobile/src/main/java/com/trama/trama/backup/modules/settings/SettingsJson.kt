package com.trama.trama.backup.modules.settings

import com.trama.trama.backup.domain.ValidationError
import com.trama.trama.backup.domain.ValidationResult
import com.trama.trama.data.local.model.AppConfig
import com.trama.trama.data.local.model.GuideDoubleClickAction
import com.trama.trama.data.local.model.ParentalPinRepeatMode
import com.trama.trama.data.local.model.PlaybackAspectPreference
import org.json.JSONException
import org.json.JSONObject

private const val MODULE_ID = "settings"

/** Mapeo estructural JSONObject <-> [SettingsDto]. Las reglas semánticas (enums, rangos) viven en [SettingsBackupHandler]. */
object SettingsJson {

    fun serialize(dto: SettingsDto): JSONObject =
        JSONObject().apply {
            put("languageCode", dto.languageCode)
            put("countryCode", dto.countryCode)
            put("lastChannelOnStart", dto.lastChannelOnStart)
            put("confirmExitOnBack", dto.confirmExitOnBack)
            put("userAgent", dto.userAgent)
            put("udpProxy", dto.udpProxy)
            put("videoDecoderMode", dto.videoDecoderMode)
            put("audioDecoderMode", dto.audioDecoderMode)
            put("playbackBufferMode", dto.playbackBufferMode)
            put("playerEngineType", dto.playerEngineType)
            put("videoRenderEngine", dto.videoRenderEngine)
            put("defaultAspectRatio", dto.defaultAspectRatio)
            put("vodAspectRatio", dto.vodAspectRatio)
            put("liveReconnectMode", dto.liveReconnectMode)
            put("networkTimeoutMode", dto.networkTimeoutMode)
            put("resumeVodPlayback", dto.resumeVodPlayback)
            put("liveFastZap", dto.liveFastZap)
            put("useGlobalUserAgentForVod", dto.useGlobalUserAgentForVod)
            put("keepScreenOn", dto.keepScreenOn)
            put("autoRetryChannels", dto.autoRetryChannels)
            put("liveReconnectMaxAttempts", dto.liveReconnectMaxAttempts)
            put("externalPlayerMode", dto.externalPlayerMode)
            put("programReminderMinutes", dto.programReminderMinutes)
            put("eventReminderMinutes", dto.eventReminderMinutes)
            put("recordingStartBeforeMinutes", dto.recordingStartBeforeMinutes)
            put("recordingStopAfterMinutes", dto.recordingStopAfterMinutes)
            put("recordingStorageType", dto.recordingStorageType)
            put("recordingInternalFolder", dto.recordingInternalFolder)
            put("recordingStorageTreeUri", dto.recordingStorageTreeUri)
            put("recordingSmbHost", dto.recordingSmbHost)
            put("recordingSmbShare", dto.recordingSmbShare)
            put("recordingSmbUsername", dto.recordingSmbUsername)
            put("recordingSmbPassword", dto.recordingSmbPassword)
            put("recordingSmbPath", dto.recordingSmbPath)
            put("recordingSmbConnected", dto.recordingSmbConnected)
            put("parentalControlEnabled", dto.parentalControlEnabled)
            put("parentalPin", dto.parentalPin)
            put("parentalProtectChannels", dto.parentalProtectChannels)
            put("parentalProtectOptions", dto.parentalProtectOptions)
            put("parentalBlockedChannelsJson", dto.parentalBlockedChannelsJson)
            put("parentalPinRepeatMode", dto.parentalPinRepeatMode)
            put("disableChannelOptionsEditor", dto.disableChannelOptionsEditor)
            put("nextEpisodePromptSeconds", dto.nextEpisodePromptSeconds)
            put("guideDoubleClickAction", dto.guideDoubleClickAction)
        }

    fun deserialize(json: JSONObject): ValidationResult<SettingsDto> {
        return try {
            ValidationResult.Valid(
                SettingsDto(
                    languageCode = json.getString("languageCode"),
                    countryCode = json.getString("countryCode"),
                    lastChannelOnStart = json.getBoolean("lastChannelOnStart"),
                    confirmExitOnBack = json.getBoolean("confirmExitOnBack"),
                    userAgent = json.optNullableString("userAgent"),
                    udpProxy = json.optNullableString("udpProxy"),
                    videoDecoderMode = json.getString("videoDecoderMode"),
                    audioDecoderMode = json.getString("audioDecoderMode"),
                    playbackBufferMode = json.getString("playbackBufferMode"),
                    playerEngineType = json.getString("playerEngineType"),
                    videoRenderEngine = json.getString("videoRenderEngine"),
                    defaultAspectRatio = json.getString("defaultAspectRatio"),
                    // Copias anteriores a esta opción: valor por defecto del VOD.
                    vodAspectRatio = json.optString("vodAspectRatio", PlaybackAspectPreference.VOD_DEFAULT.storageValue),
                    liveReconnectMode = json.getString("liveReconnectMode"),
                    networkTimeoutMode = json.getString("networkTimeoutMode"),
                    resumeVodPlayback = json.getBoolean("resumeVodPlayback"),
                    liveFastZap = json.getBoolean("liveFastZap"),
                    useGlobalUserAgentForVod = json.getBoolean("useGlobalUserAgentForVod"),
                    keepScreenOn = json.getBoolean("keepScreenOn"),
                    autoRetryChannels = json.getBoolean("autoRetryChannels"),
                    liveReconnectMaxAttempts = json.getInt("liveReconnectMaxAttempts"),
                    externalPlayerMode = json.getString("externalPlayerMode"),
                    programReminderMinutes = json.getInt("programReminderMinutes"),
                    eventReminderMinutes = json.getInt("eventReminderMinutes"),
                    recordingStartBeforeMinutes = json.getInt("recordingStartBeforeMinutes"),
                    recordingStopAfterMinutes = json.getInt("recordingStopAfterMinutes"),
                    recordingStorageType = json.getString("recordingStorageType"),
                    recordingInternalFolder = json.optNullableString("recordingInternalFolder"),
                    recordingStorageTreeUri = json.optNullableString("recordingStorageTreeUri"),
                    recordingSmbHost = json.optNullableString("recordingSmbHost"),
                    recordingSmbShare = json.optNullableString("recordingSmbShare"),
                    recordingSmbUsername = json.optNullableString("recordingSmbUsername"),
                    recordingSmbPassword = json.optNullableString("recordingSmbPassword"),
                    recordingSmbPath = json.optNullableString("recordingSmbPath"),
                    recordingSmbConnected = json.getBoolean("recordingSmbConnected"),
                    parentalControlEnabled = json.getBoolean("parentalControlEnabled"),
                    parentalPin = json.optNullableString("parentalPin"),
                    parentalProtectChannels = json.getBoolean("parentalProtectChannels"),
                    parentalProtectOptions = json.getBoolean("parentalProtectOptions"),
                    parentalBlockedChannelsJson = json.getString("parentalBlockedChannelsJson"),
                    // Copias anteriores a esta opción: valor por defecto.
                    parentalPinRepeatMode = json.optString("parentalPinRepeatMode", ParentalPinRepeatMode.DEFAULT.storageValue),
                    // Copias anteriores a esta opción: habilitado (false = no desactivado).
                    disableChannelOptionsEditor = json.optBoolean("disableChannelOptionsEditor", false),
                    // Copias anteriores a esta opción: valor por defecto.
                    nextEpisodePromptSeconds = json.optInt(
                        "nextEpisodePromptSeconds",
                        AppConfig.DEFAULT_NEXT_EPISODE_PROMPT_SECONDS
                    ),
                    // Copias anteriores: quien tenía el editor desactivado pasa a "Ninguno".
                    guideDoubleClickAction = json.optString(
                        "guideDoubleClickAction",
                        if (json.optBoolean("disableChannelOptionsEditor", false)) {
                            GuideDoubleClickAction.NONE.storageValue
                        } else {
                            GuideDoubleClickAction.DEFAULT.storageValue
                        }
                    )
                )
            )
        } catch (e: JSONException) {
            ValidationResult.Invalid(
                listOf(ValidationError(MODULE_ID, "settings", "Malformed settings module: ${e.message}"))
            )
        }
    }

    private fun JSONObject.optNullableString(key: String): String? =
        if (isNull(key) || !has(key)) null else getString(key)
}
