package com.trama.trama.data.local

import android.content.Context
import com.trama.trama.ui.player.model.ActiveChannelState
import com.trama.trama.ui.player.model.PlayerChannelItem
import org.json.JSONObject
import androidx.core.content.edit

class LastPlayedChannelStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    init {
        // Arranque de proceso (p. ej. tras la suspensión): el canal activo y el grupo de la guía desde el
        // que se veía se recuperan juntos. Si ya hay canal activo en esta sesión, no se pisa nada.
        val processIsFresh = ActiveChannelState.channel.value == null
        ActiveChannelState.seedIfEmpty(load())
        if (processIsFresh) ActiveChannelState.setGuideCategory(prefs.getString(KEY_GUIDE_CATEGORY, null))
    }

    /** Grupo de la guía desde el que se ve el canal activo: en memoria y persistido (null = "Todos"). */
    fun saveGuideCategory(categoryId: String?) {
        val clean = categoryId?.trim()?.takeIf { it.isNotEmpty() }
        prefs.edit {
            if (clean == null) remove(KEY_GUIDE_CATEGORY) else putString(KEY_GUIDE_CATEGORY, clean)
        }
        ActiveChannelState.setGuideCategory(clean)
    }

    fun save(channel: PlayerChannelItem) {
        val streamUrl = channel.streamUrl.trim()
        if (streamUrl.isBlank()) return
        prefs.edit {
            putString(KEY_PAYLOAD, encode(channel))
        }
        ActiveChannelState.set(channel)
    }

    fun load(): PlayerChannelItem? {
        val raw = prefs.getString(KEY_PAYLOAD, null)?.trim().orEmpty()
        if (raw.isBlank()) return null
        return decode(raw)
    }

    private fun encode(channel: PlayerChannelItem): String = JSONObject().apply {
        put("channelId", channel.channelId)
        put("title", channel.title)
        put("streamUrl", channel.streamUrl)
        put("userAgent", channel.userAgent.orEmpty())
        put("logoUrl", channel.logoUrl)
        channel.playlistId?.let { put("playlistId", it) }
        channel.streamId?.let { put("streamId", it) }
    }.toString()

    /** Para el backup: el payload JSON crudo tal cual está guardado, o null si no hay ninguno. */
    fun rawPayloadOrNull(): String? = prefs.getString(KEY_PAYLOAD, null)?.trim()?.takeIf { it.isNotBlank() }

    /** Para el restore: sustituye el payload guardado (o lo borra si [payload] es null/vacío). */
    fun restoreRawPayload(payload: String?) {
        prefs.edit {
            if (payload.isNullOrBlank()) remove(KEY_PAYLOAD) else putString(KEY_PAYLOAD, payload)
        }
        load()?.let(ActiveChannelState::set)
    }

    private fun decode(raw: String): PlayerChannelItem? = runCatching {
        val json = JSONObject(raw)
        val streamUrl = json.optString("streamUrl").trim()
        if (streamUrl.isBlank()) return null
        PlayerChannelItem(
            channelId = json.optString("channelId"),
            title = json.optString("title"),
            streamUrl = streamUrl,
            userAgent = json.optString("userAgent").trim().ifBlank { null },
            logoUrl = json.optString("logoUrl"),
            playlistId = json.optLong("playlistId").takeIf { json.has("playlistId") && !json.isNull("playlistId") },
            streamId = json.optString("streamId").trim().ifBlank { null }
        )
    }.getOrNull()

    companion object {
        private const val PREFS_NAME = "last_played_channel"
        private const val KEY_PAYLOAD = "payload"
        private const val KEY_GUIDE_CATEGORY = "guide_category"
    }
}
