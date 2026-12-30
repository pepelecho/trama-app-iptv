package com.trama.trama.backup.modules.epgsources

import com.trama.trama.backup.domain.ValidationError
import com.trama.trama.backup.domain.ValidationResult
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

private const val MODULE_ID = "epgSources"

object EpgSourceJson {

    fun serialize(sources: List<EpgSourceDto>): JSONArray =
        JSONArray().apply { sources.forEach { put(serializeOne(it)) } }

    private fun serializeOne(dto: EpgSourceDto): JSONObject =
        JSONObject().apply {
            put("playlistId", dto.playlistId)
            put("name", dto.name)
            put("url", dto.url)
            put("timeShift", dto.timeShift)
            put("isDefault", dto.isDefault)
            put("enabled", dto.enabled)
            put("position", dto.position)
            put("cacheRetentionHours", dto.cacheRetentionHours)
            put("updateIntervalHours", dto.updateIntervalHours)
        }

    fun deserialize(array: JSONArray): ValidationResult<List<EpgSourceDto>> {
        val result = mutableListOf<EpgSourceDto>()
        for (index in 0 until array.length()) {
            val obj = try {
                array.getJSONObject(index)
            } catch (e: JSONException) {
                return ValidationResult.Invalid(
                    listOf(ValidationError(MODULE_ID, "[$index]", "Element is not a JSON object: ${e.message}"))
                )
            }
            try {
                result += EpgSourceDto(
                    playlistId = obj.getLong("playlistId"),
                    name = obj.getString("name"),
                    url = obj.getString("url"),
                    timeShift = obj.getInt("timeShift"),
                    isDefault = obj.getBoolean("isDefault"),
                    enabled = obj.getBoolean("enabled"),
                    position = obj.getInt("position"),
                    cacheRetentionHours = obj.getInt("cacheRetentionHours"),
                    updateIntervalHours = obj.optNullableInt("updateIntervalHours")
                )
            } catch (e: JSONException) {
                return ValidationResult.Invalid(
                    listOf(ValidationError(MODULE_ID, "[$index]", "Malformed EPG source entry: ${e.message}"))
                )
            }
        }
        return ValidationResult.Valid(result)
    }

    private fun JSONObject.optNullableInt(key: String): Int? =
        if (isNull(key) || !has(key)) null else getInt(key)
}
