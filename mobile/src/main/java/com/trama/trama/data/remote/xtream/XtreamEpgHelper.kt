package com.trama.trama.data.remote.xtream

import com.trama.trama.core.util.PlaylistUrlHelper
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

object XtreamEpgHelper {

    private const val DEFAULT_SOURCE_NAME = "EPG Xtream Codes"

    fun buildXmlTvUrl(serverUrl: String, username: String, password: String): String {
        val baseUrl = PlaylistUrlHelper.normalizeHttpUrl(serverUrl).trimEnd('/')
        val httpUrl = "$baseUrl/xmltv.php".toHttpUrlOrNull()
            ?: throw IllegalArgumentException("URL del servidor Xtream inválida")

        return httpUrl.newBuilder()
            .addQueryParameter("username", username)
            .addQueryParameter("password", password)
            .build()
            .toString()
    }

    fun defaultSourceName(): String = DEFAULT_SOURCE_NAME
}
