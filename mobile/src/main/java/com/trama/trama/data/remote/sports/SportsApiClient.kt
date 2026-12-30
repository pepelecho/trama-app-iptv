package com.trama.trama.data.remote.sports

import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

class SportsApiClient(
    private val client: OkHttpClient = defaultClient
) {

    /** Un archivo descargado y la huella SHA-256 de sus bytes, comparable con la de index.json. */
    class Download(val json: JSONObject, val sha256: String)

    fun fetch(url: String): JSONObject = fetchHashed(url).json

    fun fetchHashed(url: String): Download {
        val request = Request.Builder().url(url).get().build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw SportsApiException("Error HTTP ${response.code} al cargar deportes")
            }
            val bytes = response.body?.bytes()
                ?: throw SportsApiException("Respuesta vacía del servidor de deportes")
            val sha256 = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
            return Download(JSONObject(bytes.toString(Charsets.UTF_8).trim()), sha256)
        }
    }

    class SportsApiException(message: String, cause: Throwable? = null) : Exception(message, cause)

    companion object {
        private val defaultClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .addNetworkInterceptor(com.trama.trama.core.net.NetTrace.Interceptor("deportes"))
            .build()
    }
}
