package com.trama.trama.backup.modules.watchhistory

import com.trama.trama.backup.domain.ValidationError
import com.trama.trama.backup.domain.ValidationResult
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

private const val MODULE_ID = "watchHistory"

object WatchHistoryJson {

    fun serialize(entries: List<WatchHistoryEntryDto>): JSONArray =
        JSONArray().apply {
            entries.forEach {
                put(
                    JSONObject().apply {
                        put("itemKey", it.itemKey)
                        put("payloadJson", it.payloadJson)
                        put("watchedAt", it.watchedAt)
                    }
                )
            }
        }

    fun deserialize(array: JSONArray): ValidationResult<List<WatchHistoryEntryDto>> {
        val result = mutableListOf<WatchHistoryEntryDto>()
        for (index in 0 until array.length()) {
            try {
                val obj = array.getJSONObject(index)
                result += WatchHistoryEntryDto(
                    itemKey = obj.getString("itemKey"),
                    payloadJson = obj.getString("payloadJson"),
                    watchedAt = obj.getLong("watchedAt")
                )
            } catch (e: JSONException) {
                return ValidationResult.Invalid(
                    listOf(ValidationError(MODULE_ID, "[$index]", "Malformed entry: ${e.message}"))
                )
            }
        }
        return ValidationResult.Valid(result)
    }
}
