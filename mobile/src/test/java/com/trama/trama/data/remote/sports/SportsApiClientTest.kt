package com.trama.trama.data.remote.sports

import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Test
import java.security.MessageDigest

class SportsApiClientTest {

    // La huella es la de los bytes tal cual llegan (con su salto de línea final), como en index.json:
    // así se nota cuando la caché de GitHub entrega un archivo anterior al del índice.
    @Test
    fun laHuellaEsLaDeLoRecibido() {
        val body = "{\"liga\":\"Fórmula 1\"}\n"
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(body.toByteArray().toResponseBody()).build()
        }.build()

        val download = SportsApiClient(client).fetchHashed("https://example.test/countries/ESP.json")

        val expected = MessageDigest.getInstance("SHA-256").digest(body.toByteArray())
            .joinToString("") { "%02x".format(it) }
        assertEquals(expected, download.sha256)
        assertEquals("Fórmula 1", download.json.getString("liga"))
    }
}
