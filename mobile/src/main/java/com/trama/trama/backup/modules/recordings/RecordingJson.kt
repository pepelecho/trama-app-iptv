package com.trama.trama.backup.modules.recordings

import com.trama.trama.backup.domain.ValidationError
import com.trama.trama.backup.domain.ValidationResult
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

private const val MODULE_ID = "recordings"

/** Mapeo estructural JSONArray <-> List&lt;RecordingDto&gt;. Reglas semánticas en [RecordingsBackupHandler]. */
object RecordingJson {

    fun serialize(recordings: List<RecordingDto>): JSONArray =
        JSONArray().apply { recordings.forEach { put(serializeOne(it)) } }

    private fun serializeOne(dto: RecordingDto): JSONObject =
        JSONObject().apply {
            put("name", dto.name)
            put("channelId", dto.channelId)
            put("channelName", dto.channelName)
            put("streamUrl", dto.streamUrl)
            put("streamUrlAlternatives", dto.streamUrlAlternatives)
            put("userAgent", dto.userAgent)
            put("startAtEpochMs", dto.startAtEpochMs)
            put("durationMinutes", dto.durationMinutes)
            put("recordedDurationMinutes", dto.recordedDurationMinutes)
            put("repeatDaysMask", dto.repeatDaysMask)
            put("enabled", dto.enabled)
            put("status", dto.status)
            put("outputPath", dto.outputPath)
            put("outputUri", dto.outputUri)
            put("createdAtEpochMs", dto.createdAtEpochMs)
            put("recordingStartedAtEpochMs", dto.recordingStartedAtEpochMs)
            put("programStartTime", dto.programStartTime)
            put("programEndTime", dto.programEndTime)
            put("programDescription", dto.programDescription)
            put("programCategory", dto.programCategory)
            put("channelLogoUrl", dto.channelLogoUrl)
        }

    fun deserialize(array: JSONArray): ValidationResult<List<RecordingDto>> {
        val result = mutableListOf<RecordingDto>()
        for (index in 0 until array.length()) {
            val obj = try {
                array.getJSONObject(index)
            } catch (e: JSONException) {
                return ValidationResult.Invalid(
                    listOf(ValidationError(MODULE_ID, "[$index]", "Element is not a JSON object: ${e.message}"))
                )
            }
            try {
                result += RecordingDto(
                    name = obj.getString("name"),
                    channelId = obj.getString("channelId"),
                    channelName = obj.getString("channelName"),
                    streamUrl = obj.getString("streamUrl"),
                    streamUrlAlternatives = obj.optString("streamUrlAlternatives", ""),
                    userAgent = obj.optNullableString("userAgent"),
                    startAtEpochMs = obj.getLong("startAtEpochMs"),
                    durationMinutes = obj.getInt("durationMinutes"),
                    recordedDurationMinutes = obj.optNullableInt("recordedDurationMinutes"),
                    repeatDaysMask = obj.optInt("repeatDaysMask", 0),
                    enabled = obj.getBoolean("enabled"),
                    status = obj.getString("status"),
                    outputPath = obj.optNullableString("outputPath"),
                    outputUri = obj.optNullableString("outputUri"),
                    createdAtEpochMs = obj.getLong("createdAtEpochMs"),
                    recordingStartedAtEpochMs = obj.optNullableLong("recordingStartedAtEpochMs"),
                    programStartTime = obj.optNullableLong("programStartTime"),
                    programEndTime = obj.optNullableLong("programEndTime"),
                    programDescription = obj.optNullableString("programDescription"),
                    programCategory = obj.optNullableString("programCategory"),
                    channelLogoUrl = obj.optNullableString("channelLogoUrl")
                )
            } catch (e: JSONException) {
                return ValidationResult.Invalid(
                    listOf(ValidationError(MODULE_ID, "[$index]", "Malformed recording entry: ${e.message}"))
                )
            }
        }
        return ValidationResult.Valid(result)
    }

    private fun JSONObject.optNullableString(key: String): String? =
        if (isNull(key) || !has(key)) null else getString(key)

    private fun JSONObject.optNullableLong(key: String): Long? =
        if (isNull(key) || !has(key)) null else getLong(key)

    private fun JSONObject.optNullableInt(key: String): Int? =
        if (isNull(key) || !has(key)) null else getInt(key)
}
