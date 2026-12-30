package com.trama.trama.player.iptv.video

import android.os.SystemClock
import com.trama.trama.core.util.TramaLog

/**
 * Instrumentación de arranque HDR — **fase HDR-1, SOLO OBSERVA**.
 *
 * Escribe una línea por evento con `t+<ms>` desde el último [reset] (llamado en `setMedia`), tag
 * `IptvHdr`, prefijo `IPTV_HDR`. Permite reconstruir la secuencia: creación de decoder → primer
 * `MediaFormat` de salida → primer frame renderizado → cambios de `hdrSdrRatio` del display →
 * primer frame visualmente correcto (correlacionado con capturas).
 *
 * No altera la reproducción, no toca `ColorInfo`, no cambia la Surface.
 */
class HdrStartupTrace {

    @Volatile
    private var startMs: Long = SystemClock.elapsedRealtime()

    fun reset() {
        startMs = SystemClock.elapsedRealtime()
        TramaLog.d(TAG, "IPTV_HDR t+0ms  ===== reset (setMedia) =====")
    }

    fun mark(event: String, detail: String = "") {
        val t = SystemClock.elapsedRealtime() - startMs
        val suffix = if (detail.isEmpty()) "" else "  $detail"
        TramaLog.d(TAG, "IPTV_HDR t+${t}ms  $event$suffix")
    }

    private companion object {
        const val TAG = "IptvHdr"
    }
}
