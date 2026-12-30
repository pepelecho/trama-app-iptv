package com.trama.trama.player.iptv.video

import androidx.annotation.OptIn
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import com.trama.trama.core.util.TramaLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Motor Media3: consulta en segundo plano, al arrancar la app, la lista de decoders de los formatos
 * más habituales en IPTV, para que el primer canal no la espere.
 *
 * La primera consulta de un proceso construye la `MediaCodecList` del sistema (se ve en logcat
 * como una ráfaga de avisos `VideoCapabilities: Unsupported mime video/dolby-vision`) y Media3
 * guarda el resultado de cada MIME en la caché estática de [MediaCodecUtil]. Log del Streamer
 * (2026-10-08): ~1,7 s entre el primer fotograma clave del canal y la elección de decoder, parte
 * de ello esa consulta en el hilo de reproducción. Después, el reproductor y
 * [VideoDecoderCapabilities] leen de la caché.
 *
 * [MediaCodecUtil.getDecoderInfos] está sincronizado: si el primer canal llega a mitad del
 * precalentado, espera a que acabe en vez de repetirlo, así que nunca retrasa más que antes.
 */
@OptIn(UnstableApi::class)
object MediaCodecWarmup {

    private const val TAG = "MediaCodecWarmup"

    private val MIMES = listOf(
        MimeTypes.VIDEO_H264,
        MimeTypes.VIDEO_H265,
        MimeTypes.AUDIO_AAC,
    )

    private val started = AtomicBoolean(false)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** [shouldWarmUp] se evalúa en segundo plano: el llamador comprueba ahí que el motor es Media3. */
    fun warmUp(shouldWarmUp: suspend () -> Boolean) {
        if (!started.compareAndSet(false, true)) return
        scope.launch {
            if (!runCatching { shouldWarmUp() }.getOrDefault(false)) {
                started.set(false)
                return@launch
            }
            val start = android.os.SystemClock.elapsedRealtime()
            for (mime in MIMES) {
                runCatching {
                    MediaCodecUtil.getDecoderInfos(mime, /* secure = */ false, /* tunneling = */ false)
                }.onFailure { TramaLog.w(TAG, "getDecoderInfos($mime) falló", it) }
            }
            TramaLog.d(TAG, "decoders precargados (${MIMES.joinToString()}) en ${android.os.SystemClock.elapsedRealtime() - start}ms")
        }
    }
}
