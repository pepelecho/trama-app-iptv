package com.trama.trama.backup.modules.mylist

import com.trama.trama.backup.domain.ValidationError
import com.trama.trama.backup.domain.ValidationResult
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

private const val MODULE_ID = "myList"

/** Mapeo estructural JSONArray <-> List&lt;MyListEntryDto&gt;. Reglas semánticas en [MyListBackupHandler]. */
object MyListJson {

    fun serialize(entries: List<MyListEntryDto>): JSONArray =
        JSONArray().apply {
            entries.forEach {
                put(
                    JSONObject().apply {
                        put("entryType", it.entryType)
                        put("itemKey", it.itemKey)
                        put("payloadJson", it.payloadJson)
                        put("addedAt", it.addedAt)
                    }
                )
            }
        }

    fun deserialize(array: JSONArray): ValidationResult<List<MyListEntryDto>> {
        val result = mutableListOf<MyListEntryDto>()
        for (index in 0 until array.length()) {
            try {
                val obj = array.getJSONObject(index)
                result += MyListEntryDto(
                    entryType = obj.getString("entryType"),
                    itemKey = obj.getString("itemKey"),
                    payloadJson = obj.getString("payloadJson"),
                    addedAt = obj.getLong("addedAt")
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
