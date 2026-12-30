package com.trama.trama.data.remote.tmdb

import com.trama.trama.data.model.tmdb.TmdbFeedResponse
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class TmdbApiClient(
    private val client: OkHttpClient = defaultClient
) {

    fun fetchFeed(url: String): TmdbFeedResponse {
        val request = Request.Builder()
            .url(url)
            .get()
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw TmdbException("Error HTTP ${response.code} al cargar TMDB")
            }
            val body = response.body?.string()?.trim()
                ?: throw TmdbException("Respuesta vacía del servidor TMDB")
            return TmdbFeedResponse.fromJson(JSONObject(body))
        }
    }

    class TmdbException(message: String, cause: Throwable? = null) : Exception(message, cause)

    companion object {
        const val TOP_LIMIT = 10

        private val defaultClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .addNetworkInterceptor(com.trama.trama.core.net.NetTrace.Interceptor("tmdb"))
            .build()
    }
}
