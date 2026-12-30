package com.trama.trama.data.local.cache

import android.content.Context
import com.trama.trama.ui.home.model.HomeCarouselItem
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate

class HomeCarouselDailyCache(
    context: Context,
    private val cacheManager: CacheManager? = null
) {

    private val file = File(context.cacheDir, "home_carousel_daily.json")

    /** Solo si es de hoy y no se ha invalidado desde que se escribió — señal de "no hace falta
     * recalcular". */
    fun readToday(): List<HomeCarouselItem>? {
        val raw = readRaw() ?: return null
        if (!raw.valid || raw.date != LocalDate.now().toString()) return null
        // Fuerza recalcular cachés escritos antes de landscapeImageUrl / backdrop-first.
        if (raw.schemaVersion < SCHEMA_VERSION) return null
        return raw.items
    }

    /**
     * Lo último que se guardó, sin importar el día ni si se ha invalidado — para usarlo como
     * marcador de posición mientras se calcula uno nuevo, en vez de dejar un hueco vacío
     * (misma filosofía que la importación de listas: mostrar
     * algo de inmediato y sustituirlo cuando lo nuevo esté listo, sin bloquear ni parpadear).
     */
    fun peekLastKnown(): List<HomeCarouselItem>? {
        val raw = readRaw() ?: return null
        // No reutilizar cachés viejas sin landscapeImageUrl (mostraban la portada en Hero TV).
        if (raw.schemaVersion < SCHEMA_VERSION) return null
        return raw.items
    }

    fun writeToday(items: List<HomeCarouselItem>) {
        val json = JSONObject().apply {
            put("date", LocalDate.now().toString())
            put("valid", true)
            put("schemaVersion", SCHEMA_VERSION)
            put("items", JSONArray().apply { items.forEach { put(it.encodeJson()) } })
        }
        cacheManager?.pin(file)?.use {
            file.writeText(json.toString())
        } ?: file.writeText(json.toString())
        cacheManager?.onFileWritten(file)
    }

    /**
     * Marca el contenido cacheado como obsoleto sin borrarlo: [readToday] deja de darlo por
     * bueno (fuerza recalcular), pero [peekLastKnown] lo sigue devolviendo — así la UI puede
     * seguir mostrándolo mientras se recalcula el nuevo, en vez de quedarse sin nada que pintar.
     */
    fun invalidate() {
        if (!file.exists()) return
        try {
            val json = JSONObject(file.readText())
            json.put("valid", false)
            file.writeText(json.toString())
        } catch (_: Exception) {
            clear()
        }
    }

    fun clear() {
        if (file.exists()) {
            file.delete()
            cacheManager?.onFileDeleted(file)
        }
    }

    private data class RawCache(
        val date: String,
        val valid: Boolean,
        val schemaVersion: Int,
        val items: List<HomeCarouselItem>
    )

    private fun readRaw(): RawCache? {
        if (!file.exists()) return null
        return try {
            val json = JSONObject(file.readText())
            val array = json.getJSONArray("items")
            val items = buildList(array.length()) {
                for (i in 0 until array.length()) {
                    add(HomeCarouselItem.decodeJson(array.getJSONObject(i)))
                }
            }
            RawCache(
                date = json.optString("date"),
                valid = json.optBoolean("valid", true),
                schemaVersion = json.optInt("schemaVersion", 0),
                items = items
            )
        } catch (_: Exception) {
            null
        }
    }

    companion object {
        /** 4 = carrusel móvil cover-first; landscape solo en landscapeImageUrl (Hero TV). */
        private const val SCHEMA_VERSION = 4
    }
}
