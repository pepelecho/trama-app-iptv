package com.trama.trama.data.model.mylist

import com.trama.trama.ui.content.model.SportsEvent
import org.json.JSONObject

data class SportsListEntry(
    val name: String,
    val date: String,
    val sportType: String,
    val league: String,
    val hours: String,
    val isLive: Boolean,
    val isFavorite: Boolean,
    val channelsName: String,
    val imageUrl: String,
    val logoUrl1: String?,
    val logoUrl2: String?,
    val logoUrl3: String?,
    val logoUrl4: String?,
    val startTimeMs: Long? = null,
    val eventId: Int? = null,
    val idTopic: String? = null
) {
    fun toSportsEvent(): SportsEvent = SportsEvent(
        name = name,
        date = date,
        sportType = sportType,
        league = league,
        hours = hours,
        isLive = isLive,
        isFavorite = isFavorite,
        channelsname = channelsName,
        imageUrl = imageUrl,
        logoUrl1 = logoUrl1,
        logoUrl2 = logoUrl2,
        logoUrl3 = logoUrl3,
        logoUrl4 = logoUrl4,
        startTimeMs = startTimeMs,
        eventId = eventId,
        idTopic = idTopic,
        canSetReminder = startTimeMs?.let { it > System.currentTimeMillis() } ?: false
    )

    companion object {
        fun fromSportsEvent(event: SportsEvent): SportsListEntry = SportsListEntry(
            name = event.name,
            date = event.date,
            sportType = event.sportType,
            league = event.league,
            hours = event.hours,
            isLive = event.isLive,
            isFavorite = event.isFavorite,
            channelsName = event.channelsname,
            imageUrl = event.imageUrl,
            logoUrl1 = event.logoUrl1,
            logoUrl2 = event.logoUrl2,
            logoUrl3 = event.logoUrl3,
            logoUrl4 = event.logoUrl4,
            startTimeMs = event.startTimeMs,
            eventId = event.eventId,
            idTopic = event.idTopic
        )

        fun decodeJson(json: JSONObject): SportsListEntry = SportsListEntry(
            name = json.getString("name"),
            date = json.getString("date"),
            sportType = json.getString("sportType"),
            league = json.getString("league"),
            hours = json.getString("hours"),
            isLive = json.optBoolean("isLive"),
            isFavorite = json.optBoolean("isFavorite"),
            channelsName = json.optString("channelsName"),
            imageUrl = json.optString("imageUrl"),
            logoUrl1 = json.optString("logoUrl1").takeIf { it.isNotBlank() },
            logoUrl2 = json.optString("logoUrl2").takeIf { it.isNotBlank() },
            logoUrl3 = json.optString("logoUrl3").takeIf { it.isNotBlank() },
            logoUrl4 = json.optString("logoUrl4").takeIf { it.isNotBlank() },
            startTimeMs = json.optLong("startTimeMs").takeIf { it > 0L },
            eventId = json.optInt("eventId").takeIf { it > 0 },
            idTopic = json.optString("idTopic").takeIf { it.isNotBlank() }
        )
    }
}
