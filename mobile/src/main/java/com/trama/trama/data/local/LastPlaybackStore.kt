package com.trama.trama.data.local

import android.content.Context
import androidx.core.content.edit
import com.trama.trama.data.model.catalog.CatalogEpisode
import com.trama.trama.data.model.catalog.CatalogItem
import com.trama.trama.ui.player.model.PlayerChannelItem
import org.json.JSONArray
import org.json.JSONObject

/**
 * Lo último que se estaba viendo cuando NO era un canal en directo: un programa en catch-up o un
 * contenido bajo demanda (película, episodio, grabación), con el punto exacto. Lo usa "Abrir el
 * último canal reproducido al abrir la app" (`LastChannelLauncher`) para volver a ESO, en esa
 * posición, en vez de al canal en directo de [LastPlayedChannelStore].
 *
 * Reglas (las escriben los reproductores al salir, `onStop`):
 *  - Salir viendo catch-up / VOD -> se guarda aquí, con la posición.
 *  - Salir viendo un canal en directo -> se borra (lo último vuelve a ser el directo).
 *  - Catch-up o VOD visto hasta el final -> se borra (se vuelve al directo).
 */
class LastPlaybackStore(context: Context) {

    sealed class Resume {
        data class Catchup(
            val channel: PlayerChannelItem,
            val programStartMs: Long,
            val programEndMs: Long,
            val programTitle: String,
            /** Instante de reloj que se estaba viendo. */
            val wallClockMs: Long
        ) : Resume()

        data class Vod(
            val url: String,
            val title: String?,
            val userAgent: String?,
            val catalogItem: CatalogItem?,
            val recordingId: Long?,
            val positionMs: Long
        ) : Resume()
    }

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun saveCatchup(resume: Resume.Catchup) {
        val channel = resume.channel
        if (channel.streamUrl.isBlank()) return
        val json = JSONObject().apply {
            put(KEY_KIND, KIND_CATCHUP)
            put("channelId", channel.channelId)
            put("title", channel.title)
            put("streamUrl", channel.streamUrl)
            channel.userAgent?.let { put("userAgent", it) }
            put("logoUrl", channel.logoUrl)
            channel.playlistId?.let { put("playlistId", it) }
            channel.streamId?.let { put("streamId", it) }
            put("hasCatchup", channel.hasCatchup)
            put("catchupArchiveDays", channel.catchupArchiveDays)
            put("optionsKey", channel.optionsKey)
            put("programStartMs", resume.programStartMs)
            put("programEndMs", resume.programEndMs)
            put("programTitle", resume.programTitle)
            put("wallClockMs", resume.wallClockMs)
        }
        prefs.edit { putString(KEY_PAYLOAD, json.toString()) }
    }

    fun saveVod(resume: Resume.Vod) {
        if (resume.url.isBlank()) return
        val json = JSONObject().apply {
            put(KEY_KIND, KIND_VOD)
            put("url", resume.url)
            resume.title?.let { put("title", it) }
            resume.userAgent?.let { put("userAgent", it) }
            resume.catalogItem?.let { item ->
                put("catalogItem", item.encodeJson())
                // encodeJson() no lleva los episodios. Sin ellos, al retomar una serie el
                // reproductor no tenía anterior/siguiente y el historial no sabía cuál venía después.
                if (item.episodes.isNotEmpty()) put("episodes", encodeEpisodes(item.episodes))
            }
            resume.recordingId?.let { put("recordingId", it) }
            put("positionMs", resume.positionMs)
        }
        prefs.edit { putString(KEY_PAYLOAD, json.toString()) }
    }

    fun clear() {
        if (prefs.contains(KEY_PAYLOAD)) prefs.edit { remove(KEY_PAYLOAD) }
    }

    fun load(): Resume? {
        val raw = prefs.getString(KEY_PAYLOAD, null)?.takeIf { it.isNotBlank() } ?: return null
        return runCatching {
            val json = JSONObject(raw)
            when (json.optString(KEY_KIND)) {
                KIND_CATCHUP -> Resume.Catchup(
                    channel = PlayerChannelItem(
                        channelId = json.optString("channelId"),
                        title = json.optString("title"),
                        streamUrl = json.getString("streamUrl"),
                        userAgent = json.optString("userAgent").ifBlank { null },
                        logoUrl = json.optString("logoUrl"),
                        playlistId = if (json.has("playlistId")) json.getLong("playlistId") else null,
                        streamId = json.optString("streamId").ifBlank { null },
                        hasCatchup = json.optBoolean("hasCatchup"),
                        catchupArchiveDays = json.optInt("catchupArchiveDays"),
                        optionsKey = json.optString("optionsKey")
                    ),
                    programStartMs = json.getLong("programStartMs"),
                    programEndMs = json.getLong("programEndMs"),
                    programTitle = json.optString("programTitle"),
                    wallClockMs = json.getLong("wallClockMs")
                )
                KIND_VOD -> Resume.Vod(
                    url = json.getString("url"),
                    title = json.optString("title").ifBlank { null },
                    userAgent = json.optString("userAgent").ifBlank { null },
                    catalogItem = json.optJSONObject("catalogItem")?.let {
                        CatalogItem.decodeJson(it).copy(episodes = decodeEpisodes(json.optJSONArray("episodes")))
                    },
                    recordingId = if (json.has("recordingId")) json.getLong("recordingId") else null,
                    positionMs = json.optLong("positionMs")
                )
                else -> null
            }
        }.getOrNull()
    }

    private fun encodeEpisodes(episodes: List<CatalogEpisode>): JSONArray = JSONArray().apply {
        episodes.forEach { episode ->
            put(
                JSONObject().apply {
                    put("id", episode.id)
                    put("code", episode.code)
                    put("title", episode.title)
                    putOpt("imageUrl", episode.imageUrl)
                    putOpt("streamUrl", episode.streamUrl)
                    putOpt("season", episode.season)
                    putOpt("episode", episode.episode)
                    putOpt("containerExtension", episode.containerExtension)
                }
            )
        }
    }

    private fun decodeEpisodes(array: JSONArray?): List<CatalogEpisode> {
        if (array == null) return emptyList()
        val result = ArrayList<CatalogEpisode>(array.length())
        for (index in 0 until array.length()) {
            val json = array.optJSONObject(index) ?: continue
            result += CatalogEpisode(
                id = json.optString("id"),
                code = json.optString("code"),
                title = json.optString("title"),
                imageUrl = json.optString("imageUrl").ifBlank { null },
                streamUrl = json.optString("streamUrl").ifBlank { null },
                season = if (json.has("season")) json.optInt("season") else null,
                episode = if (json.has("episode")) json.optInt("episode") else null,
                containerExtension = json.optString("containerExtension").ifBlank { null }
            )
        }
        return result
    }

    private companion object {
        const val PREFS_NAME = "last_playback"
        const val KEY_PAYLOAD = "payload"
        const val KEY_KIND = "kind"
        const val KIND_CATCHUP = "catchup"
        const val KIND_VOD = "vod"
    }
}
