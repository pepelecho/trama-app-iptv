package com.trama.trama.data.model.sports

import com.trama.trama.core.util.TramaLog
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

data class SportsChannelSelection(
    val selectedChannelKeys: Set<String> = emptySet()
) {
    fun isChannelSelected(key: String): Boolean = key in selectedChannelKeys

    fun isCategoryFullySelected(category: SportsChannelCategoryOption): Boolean {
        if (category.channels.isEmpty()) return false
        return category.channels.all { isChannelSelected(it.key) }
    }

    fun withCategorySelection(
        category: SportsChannelCategoryOption,
        selected: Boolean
    ): SportsChannelSelection {
        val keys = category.channels.map { it.key }.toSet()
        val updated = selectedChannelKeys.toMutableSet()
        if (selected) {
            updated.addAll(keys)
        } else {
            updated.removeAll(keys)
        }
        return copy(selectedChannelKeys = updated)
    }

    fun withChannelSelection(channelKey: String, selected: Boolean): SportsChannelSelection {
        val updated = selectedChannelKeys.toMutableSet()
        if (selected) {
            updated.add(channelKey)
        } else {
            updated.remove(channelKey)
        }
        return copy(selectedChannelKeys = updated)
    }
}

data class SportsChannelCategoryOption(
    val key: String,
    val playlistId: Long,
    val categoryId: String,
    val name: String,
    val playlistName: String,
    val channels: List<SportsChannelOption>
)

data class SportsChannelOption(
    val key: String,
    val name: String,
    val logoUrl: String,
    /** Clave de ChannelOptionsStore calculada una vez en el origen — ver TvChannel.optionsKey. */
    val optionsKey: String = ""
)

object SportsChannelSelectionCodec {
    private const val TAG = "SportsChannelSelectionCodec"
    private const val KEY_CHANNELS = "channels"

    fun encode(selection: SportsChannelSelection): String =
        JSONObject().apply {
            put(KEY_CHANNELS, JSONArray(selection.selectedChannelKeys.sorted()))
        }.toString()

    fun decode(raw: String?): SportsChannelSelection {
        if (raw.isNullOrBlank()) return SportsChannelSelection()
        return try {
            val json = JSONObject(raw)
            val array = json.optJSONArray(KEY_CHANNELS) ?: return SportsChannelSelection()
            val keys = buildSet(array.length()) {
                for (index in 0 until array.length()) {
                    val value = array.optString(index).trim()
                    if (value.isNotEmpty()) add(value)
                }
            }
            SportsChannelSelection(selectedChannelKeys = keys)
        } catch (error: Exception) {
            TramaLog.w(TAG, "No se pudo decodificar la selección de canales deportivos", error)
            SportsChannelSelection()
        }
    }
}

object SportsChannelDefaults {
    fun isSportsCategoryName(name: String): Boolean {
        val normalized = name.lowercase(Locale.ROOT)
        return normalized.contains("deportes") || normalized.contains("sports")
    }

    fun defaultSelection(categories: List<SportsChannelCategoryOption>): SportsChannelSelection {
        val sportsKeys = categories
            .filter { isSportsCategoryName(it.name) }
            .flatMap { category -> category.channels.map { it.key } }
            .toSet()
        if (sportsKeys.isNotEmpty()) {
            return SportsChannelSelection(selectedChannelKeys = sportsKeys)
        }
        return SportsChannelSelection(
            selectedChannelKeys = categories.flatMap { category ->
                category.channels.map { it.key }
            }.toSet()
        )
    }
}
