package com.trama.trama.player.iptv.source

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import com.trama.trama.core.util.TramaLog

/**
 * Envuelve un [DataSource] HTTP y, cuando la URL de un canal **redirige a un fichero de vídeo**
 * (`.mp4`, `.mkv`, `.ts`…), **fija (pin) esa URL resuelta** para el resto de la vida del
 * `MediaSource`: todas las reaperturas posteriores (seek del `Mp4Extractor` al `moov`, `seekTo(0)`
 * del bucle, continuación del `Loader`) van directas al fichero resuelto, no otra vez a la URL del
 * canal.
 *
 * ## Motivo (auditoría 2026-09-02, canales `gchannel.php` / `gchannel.php?fem=1`)
 * Son restreamers **round-robin**: cada petición HTTP a `gchannel.php` devuelve un `302` a un
 * `.mp4` **distinto** (`/gchannel/vid53.mp4`, luego `/gchannel/vid6.mp4`, …). `Mp4Extractor` lee el
 * `moov`, empieza, y cuando el `Loader` reabre/continúa vuelve a pedir `gchannel.php` → **otro
 * fichero** → los offsets no cuadran → tormenta de `ParserException` (`LOAD_ERROR ... ParserException`
 * en bucle, ~15 s para arrancar, a veces nunca). Fijando la primera URL resuelta, el `MediaSource`
 * reproduce **un** vídeo de forma estable (y luego entra en bucle, ver
 * `IptvPlaybackEngine.onPlayerStateEnded`).
 *
 * **Coste cero:** no hace una petición extra. La primera `open()` es la de reproducción; OkHttp ya
 * sigue el `302`, y [DataSource.getUri] devuelve la URL final tras redirecciones — de ahí se saca
 * el pin.
 *
 * **No fija** si la URL resuelta no acaba en extensión de **fichero** de vídeo conocida (MP4/MKV/…):
 *  - `timeshift.php` de catch-up sigue redirigiendo `reseller → CDN` en cada apertura, como hasta ahora.
 *  - Un directo `.ts` que redirige `reseller → CDN` (`provider.example.com/…/12386.ts → cdn.example.net/…/65974.ts`)
 *    **tampoco se fija**: se deja que la reconexión del `Loader`/watchdog re-resuelva desde el
 *    reseller por si el backend rota. El `.ts` es streaming, no un fichero con offsets estables.
 */
@OptIn(UnstableApi::class)
internal class IptvRedirectPinningDataSource(
    private val upstream: DataSource,
) : DataSource {

    @Volatile private var pinnedUri: Uri? = null
    @Volatile private var resolutionDone = false

    override fun addTransferListener(transferListener: TransferListener) {
        upstream.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        val pinned = pinnedUri
        val effectiveSpec = if (pinned != null && pinned != dataSpec.uri) dataSpec.withUri(pinned) else dataSpec
        val length = upstream.open(effectiveSpec)

        if (!resolutionDone) {
            resolutionDone = true
            val finalUri = upstream.uri
            if (finalUri != null && finalUri != effectiveSpec.uri && looksLikeMediaFile(finalUri)) {
                pinnedUri = finalUri
                TramaLog.d(TAG, "canal redirige a fichero de vídeo -> pin ${finalUri.lastPathSegment}")
            }
        }
        return length
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        upstream.read(buffer, offset, length)

    override fun getUri(): Uri? = upstream.uri

    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    override fun close() {
        upstream.close()
    }

    class Factory(private val upstreamFactory: DataSource.Factory) : DataSource.Factory {
        override fun createDataSource(): DataSource =
            IptvRedirectPinningDataSource(upstreamFactory.createDataSource())
    }

    private companion object {
        const val TAG = "IptvMediaSources"
        /** Solo **ficheros** de vídeo (offsets estables). Se excluye `ts`/`m2ts`/`mts` a propósito:
         *  el `.ts` es streaming y su reconexión debe poder re-resolver desde el reseller. */
        val VIDEO_FILE_EXTENSIONS = setOf(
            "mp4", "m4v", "mkv", "webm", "mov", "avi", "mpg", "mpeg", "flv", "3gp", "ogv", "wmv",
        )

        fun looksLikeMediaFile(uri: Uri): Boolean {
            val seg = uri.lastPathSegment ?: return false
            val ext = seg.substringAfterLast('.', "").lowercase()
            return ext in VIDEO_FILE_EXTENSIONS
        }
    }
}
