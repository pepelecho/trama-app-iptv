package com.trama.trama.data.model.mylist

import org.json.JSONObject

data class TvListEntry(
    val channelId: String,
    val channelName: String,
    val channelLogoUrl: String,
    val channelStreamUrl: String?,
    val playlistId: Long?,
    val programName: String,
    val programDescription: String?,
    val programCategory: String?,
    val startTime: Long,
    val endTime: Long,
    val sportsFavorite: Boolean = false,
    val sportsIdTopic: String? = null,
    /**
     * Solo recordatorios: cuándo se avisó (0 = todavía no). Tras avisar el recordatorio sigue en
     * "Mi lista" hasta que termina el programa (en emisión, con "Ver"); ya no se vuelve a avisar.
     */
    val notifiedAtMs: Long = 0L,
    /** Solo recordatorios: "Posponer" pulsado; vuelve a avisar a esta hora (0 = sin posponer). */
    val snoozedUntilMs: Long = 0L
) {
    fun encodeJson(): JSONObject = JSONObject().apply {
        put("channelId", channelId)
        put("channelName", channelName)
        put("channelLogoUrl", channelLogoUrl)
        putOpt("channelStreamUrl", channelStreamUrl)
        putOpt("playlistId", playlistId)
        put("programName", programName)
        putOpt("programDescription", programDescription)
        putOpt("programCategory", programCategory)
        put("startTime", startTime)
        put("endTime", endTime)
        if (sportsFavorite) {
            put("sportsFavorite", true)
        }
        sportsIdTopic?.takeIf { it.isNotBlank() }?.let { put("sportsIdTopic", it) }
        if (notifiedAtMs > 0L) put("notifiedAtMs", notifiedAtMs)
        if (snoozedUntilMs > 0L) put("snoozedUntilMs", snoozedUntilMs)
    }

    companion object {
        fun decodeJson(json: JSONObject): TvListEntry = TvListEntry(
            channelId = json.getString("channelId"),
            channelName = json.getString("channelName"),
            channelLogoUrl = json.optString("channelLogoUrl"),
            channelStreamUrl = json.optString("channelStreamUrl").takeIf { it.isNotBlank() },
            playlistId = json.optLong("playlistId").takeIf { it > 0L },
            programName = json.getString("programName"),
            programDescription = json.optString("programDescription").takeIf { it.isNotBlank() },
            programCategory = json.optString("programCategory").takeIf { it.isNotBlank() },
            startTime = json.getLong("startTime"),
            endTime = json.getLong("endTime"),
            sportsFavorite = json.optBoolean("sportsFavorite"),
            sportsIdTopic = json.optString("sportsIdTopic").takeIf { it.isNotBlank() },
            notifiedAtMs = json.optLong("notifiedAtMs"),
            snoozedUntilMs = json.optLong("snoozedUntilMs")
        )
    }
}
