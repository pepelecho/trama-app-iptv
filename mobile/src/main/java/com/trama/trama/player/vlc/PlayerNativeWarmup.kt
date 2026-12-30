package com.trama.trama.player.vlc

import android.content.Context
import com.trama.trama.core.util.TramaLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.videolan.libvlc.LibVLC
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Precarga las bibliotecas nativas de LibVLC en segundo plano para reducir la latencia del primer
 * `setMedia()` + `play()`.
 *
 * Crear un [LibVLC] carga `libvlc.so` (~45 MB) + `libvlcjni.so` en el proceso. Eso **solo** aporta
 * algo si el motor activo es LibVLC. Con libmpv activo es trabajo y RAM nativa para nada, así que
 * [warmUp] recibe [shouldWarmUp]: si devuelve `false` no se referencia siquiera la clase [LibVLC]
 * (no hay `dlopen` de `libvlc.so`, ni instancia). Si el usuario cambia a LibVLC más tarde,
 * `VlcEngine` carga las `.so` bajo demanda al abrir el primer canal.
 */
object PlayerNativeWarmup {

    private const val TAG = "PlayerNativeWarmup"

    private val warmedUp = AtomicBoolean(false)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * @param shouldWarmUp se evalúa en segundo plano (IO) antes de tocar nada de LibVLC. Por
     * defecto `true` (comportamiento anterior). El llamador pasa aquí la comprobación del motor.
     */
    fun warmUp(context: Context, shouldWarmUp: suspend () -> Boolean = { true }) {
        if (warmedUp.get()) return
        scope.launch {
            if (!shouldWarmUp()) {
                TramaLog.d(TAG, "LibVLC warmup omitido (motor activo != LibVLC)")
                return@launch
            }
            if (!warmedUp.compareAndSet(false, true)) return@launch
            try {
                val libVlc = LibVLC(context.applicationContext, arrayListOf("--quiet"))
                libVlc.release()
                TramaLog.d(TAG, "LibVLC native libraries warmed up")
            } catch (exception: Exception) {
                warmedUp.set(false)
                TramaLog.w(TAG, "LibVLC warmup failed", exception)
            }
        }
    }
}
