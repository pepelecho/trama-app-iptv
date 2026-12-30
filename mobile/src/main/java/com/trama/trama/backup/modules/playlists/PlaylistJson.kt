package com.trama.trama.backup.modules.playlists

import com.trama.trama.backup.domain.ValidationError
import com.trama.trama.backup.domain.ValidationResult
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

private const val MODULE_ID = "playlists"

/** Mapeo estructural JSONArray <-> List&lt;PlaylistDto&gt;. Reglas semánticas en [PlaylistsBackupHandler]. */
object PlaylistJson {

    fun serialize(playlists: List<PlaylistDto>): JSONArray =
        JSONArray().apply { playlists.forEach { put(serializeOne(it)) } }

    private fun serializeOne(dto: PlaylistDto): JSONObject =
        JSONObject().apply {
            put("id", dto.id)
            put("name", dto.name)
            put("type", dto.type)
            put("enabled", dto.enabled)
            put("position", dto.position)
            put("createdAt", dto.createdAt)
            put("lastUpdate", dto.lastUpdate)
            put("expirationDate", dto.expirationDate)
            put("serverUrl", dto.serverUrl)
            put("username", dto.username)
            put("password", dto.password)
            put("outputFormat", dto.outputFormat)
            put("m3uUrl", dto.m3uUrl)
            put("epgUrl", dto.epgUrl)
            put("selectedCategories", dto.selectedCategories)
            put("includeLive", dto.includeLive)
            put("includeTv", dto.includeTv)
            put("includeVod", dto.includeVod)
            put("catchupType", dto.catchupType)
            put("catchupDurationDays", dto.catchupDurationDays)
            put("catchupOffsetSeconds", dto.catchupOffsetSeconds)
            put("userAgent", dto.userAgent)
            put("logoPriority", dto.logoPriority)
            put("autoUpdate", dto.autoUpdate)
            put("updateIntervalHours", dto.updateIntervalHours)
        }

    fun deserialize(array: JSONArray): ValidationResult<List<PlaylistDto>> {
        val result = mutableListOf<PlaylistDto>()
        for (index in 0 until array.length()) {
            val obj = try {
                array.getJSONObject(index)
            } catch (e: JSONException) {
                return ValidationResult.Invalid(
                    listOf(ValidationError(MODULE_ID, "[$index]", "Element is not a JSON object: ${e.message}"))
                )
            }
            try {
                result += PlaylistDto(
                    id = obj.getLong("id"),
                    name = obj.getString("name"),
                    type = obj.getString("type"),
                    enabled = obj.getBoolean("enabled"),
                    position = obj.getInt("position"),
                    createdAt = obj.getLong("createdAt"),
                    lastUpdate = obj.optNullableLong("lastUpdate"),
                    expirationDate = obj.optNullableLong("expirationDate"),
                    serverUrl = obj.optNullableString("serverUrl"),
                    username = obj.optNullableString("username"),
                    password = obj.optNullableString("password"),
                    outputFormat = obj.optNullableString("outputFormat"),
                    m3uUrl = obj.optNullableString("m3uUrl"),
                    epgUrl = obj.optNullableString("epgUrl"),
                    selectedCategories = obj.getString("selectedCategories"),
                    includeLive = obj.getBoolean("includeLive"),
                    includeTv = obj.getBoolean("includeTv"),
                    includeVod = obj.getBoolean("includeVod"),
                    catchupType = obj.getString("catchupType"),
                    catchupDurationDays = obj.getInt("catchupDurationDays"),
                    catchupOffsetSeconds = obj.getInt("catchupOffsetSeconds"),
                    userAgent = obj.optNullableString("userAgent"),
                    logoPriority = obj.getString("logoPriority"),
                    autoUpdate = obj.getBoolean("autoUpdate"),
                    updateIntervalHours = obj.optNullableInt("updateIntervalHours")
                )
            } catch (e: JSONException) {
                return ValidationResult.Invalid(
                    listOf(ValidationError(MODULE_ID, "[$index]", "Malformed playlist entry: ${e.message}"))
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
