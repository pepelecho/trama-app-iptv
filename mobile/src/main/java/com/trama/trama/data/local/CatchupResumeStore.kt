package com.trama.trama.data.local

import android.content.Context
import androidx.core.content.edit
import org.json.JSONObject

/**
 * Posición recordada de catch-up/timeshift por programa: "el usuario salió del reproductor viendo
 * el programa X de este canal en el instante de reloj W". Al volver a abrir ese programa (desde la
 * guía) o el canal (si sigue emitiendo ese mismo programa), la reproducción se reanuda en W en
 * vez de en el inicio del programa / el directo.
 *
 * Reglas (ver `PlayerActivity`): solo se guarda al salir con el timeshift ACTIVO; volver al directo
 * (botón "Volver al directo" o barra de progreso hasta el borde) borra la entrada del programa que
 * se estaba viendo; una posición a menos de [END_TOLERANCE_MS] del fin del programa cuenta como
 * "terminado" y también se borra. Persistencia en SharedPreferences (JSON por clave), igual que
 * [LastPlayedChannelStore]; las entradas caducan a los [MAX_AGE_MS] (más que cualquier archivo de
 * catch-up real).
 */
class CatchupResumeStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /**
     * Guarda la posición del programa (ver [CatchupResumePolicy]): a mitad se sobrescribe, al final
     * o de vuelta en el principio se borra la entrada.
     */
    fun save(channelKey: String, programStartMs: Long, programEndMs: Long, wallClockMs: Long) {
        if (channelKey.isBlank() || programStartMs <= 0L) return
        val key = entryKey(channelKey, programStartMs)
        when (CatchupResumePolicy.decide(programStartMs, programEndMs, wallClockMs)) {
            CatchupResumePolicy.Decision.IGNORE -> return
            CatchupResumePolicy.Decision.CLEAR -> {
                prefs.edit { remove(key) }
                return
            }
            CatchupResumePolicy.Decision.SAVE -> Unit
        }
        val now = System.currentTimeMillis()
        val payload = JSONObject().apply {
            put("wallClockMs", wallClockMs)
            put("programEndMs", programEndMs)
            put("savedAtMs", now)
        }.toString()
        prefs.edit {
            prunePrefs(this, now)
            putString(key, payload)
        }
    }

    /** Instante de reloj en el que reanudar el programa, o null si no hay nada válido guardado. */
    fun load(channelKey: String, programStartMs: Long): Long? {
        if (channelKey.isBlank() || programStartMs <= 0L) return null
        val raw = prefs.getString(entryKey(channelKey, programStartMs), null) ?: return null
        return runCatching {
            val json = JSONObject(raw)
            val wallClockMs = json.optLong("wallClockMs", 0L)
            val savedAt = json.optLong("savedAtMs", 0L)
            if (wallClockMs <= programStartMs + MIN_OFFSET_MS) return null
            if (System.currentTimeMillis() - savedAt > MAX_AGE_MS) return null
            wallClockMs
        }.getOrNull()
    }

    fun clear(channelKey: String, programStartMs: Long) {
        if (channelKey.isBlank() || programStartMs <= 0L) return
        prefs.edit { remove(entryKey(channelKey, programStartMs)) }
    }

    private fun entryKey(channelKey: String, programStartMs: Long) = "$channelKey|$programStartMs"

    private fun prunePrefs(editor: android.content.SharedPreferences.Editor, nowMs: Long) {
        prefs.all.forEach { (key, value) ->
            val savedAt = runCatching { JSONObject(value as String).optLong("savedAtMs", 0L) }.getOrDefault(0L)
            if (nowMs - savedAt > MAX_AGE_MS) editor.remove(key)
        }
    }

    companion object {
        private const val PREFS_NAME = "catchup_resume_positions"
        private const val MAX_AGE_MS = 30L * 24 * 60 * 60 * 1000
        /** Por debajo de esto desde el inicio del programa no merece la pena recordar nada. */
        const val MIN_OFFSET_MS = 10_000L
        /** A menos de esto del final del programa se considera visto entero. */
        const val END_TOLERANCE_MS = 30_000L

        /** Clave estable del canal entre sesiones: su id compuesto, o playlist:stream si falta. */
        fun channelKey(channelId: String?, playlistId: Long?, streamId: String?): String =
            channelId?.trim()?.takeIf { it.isNotBlank() }
                ?: if (playlistId != null && !streamId.isNullOrBlank()) "$playlistId:$streamId" else ""
    }
}
