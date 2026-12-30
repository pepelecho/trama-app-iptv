package com.trama.trama.data.local.cache

import android.content.Context
import com.trama.trama.core.util.AppLocale
import com.trama.trama.data.model.tmdb.TmdbFeedResponse
import com.trama.trama.data.repository.HomeTmdbContent
import org.json.JSONObject
import java.io.File
import java.time.LocalDate

/**
 * Caché diaria del top TMDB, separada por idioma.
 * Los datos del servidor se renuevan cada día a las 00:00.
 */
class HomeTmdbDailyCache(
    context: Context,
    private val cacheManager: CacheManager? = null
) {

    private val cacheDir = context.cacheDir

    fun readFeed(languageCode: String): TmdbFeedResponse? =
        readDated(feedFile(languageCode))?.let { HomeTmdbCacheCodec.decodeFeed(it) }

    fun writeFeed(languageCode: String, feed: TmdbFeedResponse) {
        writeDated(feedFile(languageCode), HomeTmdbCacheCodec.encodeFeed(feed))
    }

    fun readEnriched(languageCode: String): HomeTmdbContent? =
        readDated(contentFile(languageCode))?.let { HomeTmdbCacheCodec.decodeContent(it) }

    fun writeEnriched(languageCode: String, content: HomeTmdbContent) {
        writeDated(contentFile(languageCode), HomeTmdbCacheCodec.encodeContent(content))
    }

    fun clearEnriched(languageCode: String) {
        val file = contentFile(languageCode)
        if (file.exists()) {
            file.delete()
            cacheManager?.onFileDeleted(file)
        }
    }

    fun clear(languageCode: String) {
        clearEnriched(languageCode)
        val feed = feedFile(languageCode)
        if (feed.exists()) {
            feed.delete()
            cacheManager?.onFileDeleted(feed)
        }
    }

    private fun feedFile(languageCode: String): File {
        val lang = AppLocale.normalize(languageCode)
        return File(cacheDir, "home_tmdb_feed_daily_$lang.json")
    }

    private fun contentFile(languageCode: String): File {
        val lang = AppLocale.normalize(languageCode)
        return File(cacheDir, "home_tmdb_content_daily_$lang.json")
    }

    private fun readDated(file: File): JSONObject? {
        if (!file.exists()) return null
        return try {
            val json = JSONObject(file.readText())
            if (json.optString("date") != today()) return null
            json.getJSONObject("payload")
        } catch (_: Exception) {
            null
        }
    }

    private fun writeDated(file: File, payload: JSONObject) {
        val json = JSONObject().apply {
            put("date", today())
            put("payload", payload)
        }
        cacheManager?.pin(file)?.use {
            file.writeText(json.toString())
        } ?: file.writeText(json.toString())
        cacheManager?.onFileWritten(file)
    }

    private fun today(): String = LocalDate.now().toString()
}
