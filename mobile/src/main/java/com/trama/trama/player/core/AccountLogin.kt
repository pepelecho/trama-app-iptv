package com.trama.trama.player.core

import com.trama.trama.core.util.TramaLog
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Inicia sesión en la cuenta del proveedor, con conexión nueva, sin esperar la respuesta. */
object AccountLogin {

    private val client by lazy {
        OkHttpClient.Builder()
            .callTimeout(6, TimeUnit.SECONDS)
            .connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS))
            .build()
    }

    fun send(streamUrl: String, userAgent: String) {
        val login = ProviderRefusal.accountLoginUrl(streamUrl) ?: return
        runCatching {
            val request = Request.Builder().url(login).header("User-Agent", userAgent).build()
            client.newCall(request).enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    TramaLog.d("AccountLogin", "sin respuesta: ${e.javaClass.simpleName}")
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { TramaLog.d("AccountLogin", "http=${it.code}") }
                }
            })
        }
    }
}
