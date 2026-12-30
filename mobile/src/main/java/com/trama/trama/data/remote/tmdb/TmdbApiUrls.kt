package com.trama.trama.data.remote.tmdb

import com.trama.trama.BuildConfig
import com.trama.trama.core.util.AppLocale
import com.trama.trama.data.local.model.AppConfig

object TmdbApiUrls {

    /** Gist que el servidor actualiza con las listas de TMDB (TramaArena: tools/publish_tmdb.py). */
    private const val BASE_URL = BuildConfig.TMDB_BASE_URL

    /**
     * Idioma empleado para emparejar títulos TMDB con el catálogo IPTV.
     * El catálogo suele venir en español aunque la interfaz esté en otro idioma.
     */
    fun catalogMatchLanguage(): String = AppConfig.DEFAULT_LANGUAGE

    fun feedUrlFor(languageCode: String): String {
        val lang = AppLocale.normalize(languageCode)
        return "$BASE_URL/${lang}_tmdb.json"
    }
}
