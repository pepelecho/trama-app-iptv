package com.trama.trama.data.remote.xtream

import android.util.JsonReader
import com.trama.trama.core.util.PlaylistUrlHelper
import com.trama.trama.core.util.PlaylistUserAgent
import com.trama.trama.data.catalog.CatalogImportMetrics
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class XtreamApiClient(
    private val client: OkHttpClient = defaultClient,
    private val userAgent: String? = null
) {

    fun authenticate(serverUrl: String, username: String, password: String): JSONObject {
        val response = getJson(serverUrl, username, password, null)
        val userInfo = response.optJSONObject("user_info")
            ?: throw XtreamException("Respuesta inválida del servidor Xtream")

        if (userInfo.optInt("auth", 0) != 1) {
            throw XtreamAuthException("Credenciales Xtream incorrectas")
        }
        return response
    }

    fun getLiveCategories(serverUrl: String, username: String, password: String): JSONArray =
        getJsonArray(serverUrl, username, password, "get_live_categories")

    fun getVodCategories(serverUrl: String, username: String, password: String): JSONArray =
        getJsonArray(serverUrl, username, password, "get_vod_categories")

    fun forEachVodStream(
        serverUrl: String,
        username: String,
        password: String,
        onElement: (JsonReader) -> Unit
    ) = forEachArrayElement(serverUrl, username, password, "get_vod_streams", onElement)

    fun forEachLiveStream(
        serverUrl: String,
        username: String,
        password: String,
        onElement: (JsonReader) -> Unit
    ) = forEachArrayElement(serverUrl, username, password, "get_live_streams", onElement)

    fun forEachSeriesEntry(
        serverUrl: String,
        username: String,
        password: String,
        onElement: (JsonReader) -> Unit
    ) = forEachArrayElement(serverUrl, username, password, "get_series", onElement)

    fun getSeriesCategories(serverUrl: String, username: String, password: String): JSONArray =
        getJsonArray(serverUrl, username, password, "get_series_categories")

    fun getVodInfo(
        serverUrl: String,
        username: String,
        password: String,
        vodId: String
    ): JSONObject = getJson(
        serverUrl,
        username,
        password,
        action = "get_vod_info",
        extraParams = mapOf("vod_id" to vodId)
    )

    fun getSeriesInfo(
        serverUrl: String,
        username: String,
        password: String,
        seriesId: String
    ): JSONObject = getJson(
        serverUrl,
        username,
        password,
        action = "get_series_info",
        extraParams = mapOf("series_id" to seriesId)
    )

    private fun forEachArrayElement(
        serverUrl: String,
        username: String,
        password: String,
        action: String,
        onElement: (JsonReader) -> Unit
    ) {
        val baseUrl = normalizeServerUrl(serverUrl)
        val httpUrl = "$baseUrl/player_api.php".toHttpUrlOrNull()
            ?: throw XtreamException("URL del servidor inválida")

        val url = httpUrl.newBuilder()
            .addQueryParameter("username", username)
            .addQueryParameter("password", password)
            .addQueryParameter("action", action)
            .build()

        val request = newRequestBuilder(url).build()
        val callStartedAt = CatalogImportMetrics.now()
        try {
            client.newCall(request).execute().use { response ->
                CatalogImportMetrics.log(
                    "xtream.connect", CatalogImportMetrics.elapsedMs(callStartedAt),
                    "action" to action, "code" to response.code
                )
                if (!response.isSuccessful) {
                    throw XtreamConnectionException(
                        "Error de conexión con el servidor Xtream (${response.code})"
                    )
                }
                val body = response.body
                    ?: throw XtreamConnectionException("Respuesta vacía del servidor Xtream")

                val streamStartedAt = CatalogImportMetrics.now()
                var gapCount = 0
                var totalGapMs = 0L
                var maxGapMs = 0L
                val gapTracker = ReadGapTrackingInputStream(body.byteStream()) { gapMs ->
                    gapCount++
                    totalGapMs += gapMs
                    if (gapMs > maxGapMs) maxGapMs = gapMs
                }
                gapTracker.use { stream ->
                    XtreamJsonStreaming.forEachObjectInArray(stream, action, onElement)
                }
                // readGaps: nº de veces que pasaron >=50ms entre dos read() sucesivos sobre el
                // socket — el dato real (no hipótesis) de cuánto tiempo el cliente deja de drenar
                // la respuesta, sea cual sea la causa (parseo, cola de Room llena, lo que sea).
                CatalogImportMetrics.log(
                    "xtream.stream", CatalogImportMetrics.elapsedMs(streamStartedAt),
                    "action" to action,
                    "bytes" to gapTracker.totalBytesRead,
                    "readGaps>=50ms" to gapCount,
                    "totalGapMs" to totalGapMs,
                    "maxGapMs" to maxGapMs
                )
            }
        } catch (e: XtreamException) {
            throw e
        } catch (e: Exception) {
            throw XtreamConnectionException(
                "No se pudo conectar con el servidor Xtream: ${e.message ?: "error desconocido"}",
                e
            )
        }
    }

    private fun getJsonArray(
        serverUrl: String,
        username: String,
        password: String,
        action: String
    ): JSONArray {
        val response = getJson(serverUrl, username, password, action)
        return when {
            response.has(action) -> response.getJSONArray(action)
            response.length() > 0 && response.optJSONObject("0") != null -> {
                JSONArray().apply {
                    for (i in 0 until response.length()) {
                        put(response.get(i.toString()))
                    }
                }
            }
            else -> JSONArray()
        }
    }

    private fun getJson(
        serverUrl: String,
        username: String,
        password: String,
        action: String?,
        extraParams: Map<String, String> = emptyMap()
    ): JSONObject {
        val baseUrl = normalizeServerUrl(serverUrl)
        val httpUrl = "$baseUrl/player_api.php".toHttpUrlOrNull()
            ?: throw XtreamException("URL del servidor inválida")

        val urlBuilder = httpUrl.newBuilder()
            .addQueryParameter("username", username)
            .addQueryParameter("password", password)
        if (action != null) {
            urlBuilder.addQueryParameter("action", action)
        }
        extraParams.forEach { (key, value) ->
            urlBuilder.addQueryParameter(key, value)
        }

        val request = newRequestBuilder(urlBuilder.build()).build()
        val startedAt = CatalogImportMetrics.now()
        return try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw XtreamConnectionException(
                        "Error de conexión con el servidor Xtream (${response.code})"
                    )
                }
                val body = response.body?.string()
                    ?: throw XtreamConnectionException("Respuesta vacía del servidor Xtream")
                CatalogImportMetrics.log(
                    "xtream.request", CatalogImportMetrics.elapsedMs(startedAt),
                    "action" to (action ?: "auth"), "bytes" to body.length
                )
                parseResponseBody(body, action)
            }
        } catch (e: XtreamException) {
            throw e
        } catch (e: Exception) {
            throw XtreamConnectionException(
                "No se pudo conectar con el servidor Xtream: ${e.message ?: "error desconocido"}",
                e
            )
        }
    }

    private fun parseResponseBody(body: String, action: String?): JSONObject {
        val trimmed = body.trim()
        return when {
            trimmed.startsWith("[") -> {
                val array = JSONArray(trimmed)
                if (action != null) {
                    JSONObject().put(action, array)
                } else {
                    throw XtreamConnectionException("Respuesta inesperada del servidor Xtream")
                }
            }
            else -> JSONObject(trimmed)
        }
    }

    private fun normalizeServerUrl(serverUrl: String): String =
        PlaylistUrlHelper.normalizeHttpUrl(serverUrl)

    private fun newRequestBuilder(url: okhttp3.HttpUrl): Request.Builder =
        Request.Builder()
            .url(url)
            .get()
            .header("User-Agent", PlaylistUserAgent.forHttp(userAgent))

    open class XtreamException(message: String, cause: Throwable? = null) :
        Exception(message, cause)

    class XtreamAuthException(message: String) : XtreamException(message)

    class XtreamConnectionException(message: String, cause: Throwable? = null) :
        XtreamException(message, cause)

    companion object {
        private val defaultClient = OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .addNetworkInterceptor(com.trama.trama.core.net.NetTrace.Interceptor("xtream"))
            .build()
    }
}
