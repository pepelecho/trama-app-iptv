package com.trama.trama.recording

import com.trama.trama.core.util.TramaLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.TimeUnit

class TsStreamRecorder(
    private val client: OkHttpClient = defaultClient()
) {

    suspend fun record(
        url: String,
        userAgent: String?,
        output: OutputStream,
        stopAtEpochMs: Long?,
        cancelled: () -> Boolean
    ): Result<Unit> = coroutineScope {
        val requestBuilder = Request.Builder().url(url).get()
        if (!userAgent.isNullOrBlank()) {
            requestBuilder.header("User-Agent", userAgent)
        }
        val call = client.newCall(requestBuilder.build())
        val cancelWatcher = launch {
            while (isActive) {
                if (cancelled()) {
                    call.cancel()
                    break
                }
                delay(CANCEL_POLL_MS)
            }
        }
        try {
            val response = call.execute()
            if (!response.isSuccessful) {
                return@coroutineScope Result.failure(
                    IOException("HTTP ${response.code} al grabar el stream")
                )
            }
            val body = response.body ?: return@coroutineScope Result.failure(
                IOException("Respuesta vacía del stream")
            )
            body.byteStream().use { input ->
                val buffer = ByteArray(BUFFER_SIZE)
                while (coroutineContext.isActive && !cancelled()) {
                    if (stopAtEpochMs != null && System.currentTimeMillis() >= stopAtEpochMs) break
                    val read = input.read(buffer)
                    if (read < 0) break
                    if (read > 0) {
                        output.write(buffer, 0, read)
                        output.flush()
                    }
                    ensureActive()
                }
            }
            Result.success(Unit)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            TramaLog.w(TAG, "Error grabando TS", error)
            Result.failure(error)
        } finally {
            cancelWatcher.cancel()
            call.cancel()
        }
    }

    companion object {
        private const val TAG = "TsStreamRecorder"
        private const val BUFFER_SIZE = 64 * 1024
        private const val CANCEL_POLL_MS = 100L

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .addNetworkInterceptor(com.trama.trama.core.net.NetTrace.Interceptor("recorder-ts"))
            .build()
    }
}
