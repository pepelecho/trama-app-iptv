package com.trama.trama.player.iptv.source

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import com.trama.trama.core.util.TramaLog

/**
 * HLS-DETECT (fallback por contenido) — un `Extractor` que **no extrae nada**: solo mira los
 * primeros bytes de la respuesta y, si son un playlist HLS (`#EXTM3U`), marca la URL del canal en
 * [IptvHlsUrlRegistry] y **devuelve `false`** en `sniff` para que ningún extractor progresivo lo
 * acepte → `UnrecognizedInputFormatException` → [com.trama.trama.player.iptv.IptvPlaybackEngine]
 * reconstruye la fuente como `HlsMediaSource`.
 *
 * Se usa como red de seguridad para cuando el servidor devuelve el playlist con un `Content-Type`
 * genérico (`application/octet-stream`, `text/plain`, vacío…) y la ruta por cabeceras de
 * [IptvExtractorsFactory] no lo detecta. El criterio principal sigue siendo el `Content-Type` real.
 *
 * Garantías:
 *  - **Solo peek**: `ExtractorInput.peekFully` no consume la posición de lectura; se llama a
 *    `resetPeekPosition()` al terminar. Un MPEG-TS real (empieza por `0x47`) o un MP4 (`ftyp`) nunca
 *    coincide con `#EXTM3U`.
 *  - `sniff` siempre devuelve `false` → este extractor nunca se selecciona; `init`/`read`/`seek`
 *    no llegan a llamarse.
 */
@OptIn(UnstableApi::class)
internal class HlsPlaylistSniffingExtractor(
    private val originalUrl: String?,
) : Extractor {

    override fun sniff(input: ExtractorInput): Boolean {
        val buf = ByteArray(PEEK_BYTES)
        val ok = try {
            input.peekFully(buf, 0, buf.size, /* allowEndOfInput= */ true)
        } catch (_: Exception) {
            false
        } finally {
            runCatching { input.resetPeekPosition() }
        }
        // `peekFully` con allowEndOfInput=true devuelve false si el stream es más corto que PEEK_BYTES;
        // aún así `buf` lleva lo que haya (rellenado con ceros el resto), así que se comprueba igual.
        if (looksLikeHlsPlaylist(buf)) {
            originalUrl?.let {
                TramaLog.d("IptvMediaSources", "HLS-DETECT (sniff #EXTM3U): $it")
                IptvHlsUrlRegistry.mark(it)
            }
        }
        return false
    }

    override fun init(output: ExtractorOutput) = Unit
    override fun read(input: ExtractorInput, seekPosition: PositionHolder): Int = Extractor.RESULT_END_OF_INPUT
    override fun seek(position: Long, timeUs: Long) = Unit
    override fun release() = Unit

    private companion object {
        const val PEEK_BYTES = 64
        /** BOM UTF-8. */
        val BOM = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
        val HEADER = "#EXTM3U".toByteArray(Charsets.US_ASCII)

        fun looksLikeHlsPlaylist(bytes: ByteArray): Boolean {
            var i = 0
            if (bytes.size >= 3 && bytes[0] == BOM[0] && bytes[1] == BOM[1] && bytes[2] == BOM[2]) i = 3
            // Saltar espacios / saltos de línea iniciales (algunos servidores los meten).
            while (i < bytes.size && (bytes[i] == ' '.code.toByte() || bytes[i] == '\t'.code.toByte() ||
                    bytes[i] == '\r'.code.toByte() || bytes[i] == '\n'.code.toByte())) {
                i++
            }
            if (i + HEADER.size > bytes.size) return false
            for (j in HEADER.indices) if (bytes[i + j] != HEADER[j]) return false
            return true
        }
    }
}
