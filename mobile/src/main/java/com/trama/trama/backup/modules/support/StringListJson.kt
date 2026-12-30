package com.trama.trama.backup.modules.support

import com.trama.trama.backup.domain.ValidationError
import com.trama.trama.backup.domain.ValidationResult
import org.json.JSONArray
import org.json.JSONException

/** Mapeo JSONArray&lt;String&gt; <-> List&lt;String&gt;, compartido por los módulos de backup que
 * solo respaldan un conjunto de claves de texto (sin más estructura que validar). */
object StringListJson {

    fun serialize(values: List<String>): JSONArray =
        JSONArray().apply { values.forEach { put(it) } }

    fun deserialize(moduleId: String, fieldName: String, array: JSONArray): ValidationResult<List<String>> {
        val result = mutableListOf<String>()
        for (index in 0 until array.length()) {
            try {
                result += array.getString(index)
            } catch (e: JSONException) {
                return ValidationResult.Invalid(
                    listOf(ValidationError(moduleId, "$fieldName[$index]", "Expected a string: ${e.message}"))
                )
            }
        }
        return ValidationResult.Valid(result)
    }
}
