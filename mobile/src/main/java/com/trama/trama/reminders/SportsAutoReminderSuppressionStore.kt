package com.trama.trama.reminders

import android.content.Context
import androidx.core.content.edit

class SportsAutoReminderSuppressionStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun suppress(idTopic: String) {
        if (idTopic.isBlank()) return
        prefs.edit { putBoolean(prefKey(idTopic), true) }
    }

    fun isSuppressed(idTopic: String): Boolean {
        if (idTopic.isBlank()) return false
        return prefs.getBoolean(prefKey(idTopic), false)
    }

    fun clear(idTopic: String) {
        if (idTopic.isBlank()) return
        prefs.edit { remove(prefKey(idTopic)) }
    }

    /** Para el backup: ids de tema actualmente suprimidos. */
    fun allSuppressedTopics(): Set<String> =
        prefs.all.filterValues { it == true }.keys
            .filter { it.startsWith(KEY_PREFIX) }
            .map { it.removePrefix(KEY_PREFIX) }
            .toSet()

    /** Para el restore: sustituye el conjunto de temas suprimidos por el del backup. */
    fun replaceAllSuppressedTopics(idTopics: Collection<String>) {
        val existingKeys = prefs.all.keys.filter { it.startsWith(KEY_PREFIX) }
        prefs.edit {
            existingKeys.forEach { remove(it) }
            idTopics.forEach { putBoolean(prefKey(it), true) }
        }
    }

    private fun prefKey(idTopic: String): String = "$KEY_PREFIX$idTopic"

    companion object {
        private const val PREFS_NAME = "sports_auto_reminder_suppression"
        private const val KEY_PREFIX = "suppressed_"
    }
}
