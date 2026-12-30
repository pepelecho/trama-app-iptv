package com.trama.trama.data.remote.xtream

import android.os.SystemClock
import java.io.FilterInputStream
import java.io.InputStream

/**
 * Mide, sin alterar un solo byte de lo que atraviesa el stream, cuánto tiempo pasa el consumidor
 * sin llamar a `read()` — es decir, cuánto tiempo permanece el socket sin drenarse por nuestro
 * lado, sea la causa el parseo JSON, la contrapresión de la cola de persistencia, o cualquier otra
 * pausa del consumidor. Cada hueco por encima de [gapThresholdMs] se reporta a [onGap] con su
 * duración exacta — esto es lo que responde, con datos reales y no hipótesis, a "cuánto tiempo
 * permanece el cliente sin leer del socket".
 */
internal class ReadGapTrackingInputStream(
    inputStream: InputStream,
    private val gapThresholdMs: Long = 50L,
    private val onGap: (gapMs: Long) -> Unit
) : FilterInputStream(inputStream) {

    private var lastReadEndAt: Long = SystemClock.elapsedRealtime()

    var totalBytesRead: Long = 0L
        private set

    override fun read(): Int {
        reportGapIfAny()
        val result = super.read()
        markReadEnd(if (result >= 0) 1 else 0)
        return result
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        reportGapIfAny()
        val result = super.read(b, off, len)
        markReadEnd(if (result > 0) result else 0)
        return result
    }

    private fun reportGapIfAny() {
        val now = SystemClock.elapsedRealtime()
        val gap = now - lastReadEndAt
        if (gap >= gapThresholdMs) onGap(gap)
    }

    private fun markReadEnd(bytesRead: Int) {
        totalBytesRead += bytesRead
        lastReadEndAt = SystemClock.elapsedRealtime()
    }
}
