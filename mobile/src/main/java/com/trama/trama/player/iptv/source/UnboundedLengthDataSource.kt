package com.trama.trama.player.iptv.source

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import com.trama.trama.core.util.TramaLog

/**
 * Envuelve un [DataSource] y, **solo cuando la respuesta es MPEG-TS**, oculta la longitud del
 * recurso: `open()` devuelve [C.LENGTH_UNSET] aunque el servidor mande `Content-Length`.
 *
 * ## Motivo (auditoría 2026-09-02, canal `12386` catch-up)
 * El endpoint de catch-up (`timeshift.php`) responde `200 OK` con `Content-Type: video/mp2t`,
 * `Content-Length` de ~5,5 GB y **NO respeta `Range`** (a cualquier `Range` responde `200` desde el
 * byte 0). Con una longitud conocida, `TsExtractor` devuelve `RESULT_SEEK` a
 * `length - DEFAULT_TIMESTAMP_SEARCH_BYTES` (~5,5 GB) para leer el último PCR y calcular la
 * duración. `OkHttpDataSource` reabre con `Range: bytes=5550393184-`, el servidor lo ignora y
 * responde desde 0, y el data source entra a **descartar ~5,5 GB** a ~400 KiB/s (~3,6 h) →
 * `BUFFERING` infinito, 0 samples, sin error.
 *
 * Ocultando la longitud **para TS**, `TsExtractor.read()` ve `input.getLength() == LENGTH_UNSET`
 * (`canReadDuration = false`), emite `SeekMap.Unseekable` y **lee linealmente desde el byte 0** —
 * lo que necesita el directo/catch-up. El seek por programa de Trama vive en una capa superior.
 *
 * **Para MP4/MKV/otros contenedores NO se toca la longitud**: un MP4 con `moov` al final necesita su
 * `Content-Length` real y `Range` para localizar el índice (ej. `simpledom` → `/multi/vid.mp4`,
 * `video/mp4`, `206`, `Accept-Ranges: bytes`). Ese caso es un vídeo finito que además se reproduce
 * en bucle como canal (ver `IptvPlaybackEngine.onPlayerStateEnded`).
 */
@OptIn(UnstableApi::class)
internal class UnboundedLengthDataSource(
    private val upstream: DataSource,
) : DataSource {

    // CAMBIO 5 (diagnóstico "zap_start→firstFrame", 2026-09-16): solo se crea/alimenta si el
    // Content-Type resulta ser MPEG-TS (ver open()); ver IptvTsDiagScanner para el porqué de no
    // tocar TsExtractor en vez de esto. No influye en ningún valor devuelto por esta clase.
    private var tsDiagScanner: IptvTsDiagScanner? = null

    override fun addTransferListener(transferListener: TransferListener) {
        upstream.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        IptvPerf.mark("datasource_open") // T5 — entrada real en la cadena DataSource.open()
        val realLength = upstream.open(dataSpec)
        val contentType = upstream.responseHeaders.entries
            .firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }
            ?.value?.firstOrNull()?.lowercase().orEmpty()
        IptvPerf.mark("datasource_open_done", "ct='$contentType' len=$realLength") // T7 — headers listos
        val isMpegTs = TS_CONTENT_TYPE_HINTS.any { contentType.contains(it) }
        tsDiagScanner = if (isMpegTs) IptvTsDiagScanner() else null
        return if (isMpegTs) {
            TramaLog.d(TAG, "open: Content-Type='$contentType' -> longitud oculta (real=$realLength)")
            C.LENGTH_UNSET.toLong()
        } else {
            realLength
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val n = upstream.read(buffer, offset, length)
        IptvPerf.markFirstByteOnce(n) // T8 — primer read() > 0
        if (n > 0) tsDiagScanner?.onBytes(buffer, offset, n)
        return n
    }

    override fun getUri(): Uri? = upstream.uri

    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    override fun close() {
        upstream.close()
    }

    class Factory(private val upstreamFactory: DataSource.Factory) : DataSource.Factory {
        override fun createDataSource(): DataSource =
            UnboundedLengthDataSource(upstreamFactory.createDataSource())
    }

    private companion object {
        const val TAG = "IptvMediaSources"
        val TS_CONTENT_TYPE_HINTS = listOf("mp2t", "mpegts", "mp2ts", "mpeg-tts", "mpeg-ts")
    }
}
