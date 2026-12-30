package com.trama.trama.core.util

import android.os.Build

/**
 * ¿Corre la app en el emulador de Android Studio (goldfish/ranchu, imágenes `sdk_gphone*`)?
 *
 * Solo para decisiones de **entorno de desarrollo**, nunca de producto: hoy lo usa
 * `IptvPlaybackEngine.allowCustomFfmpegVideo()` para pedir al JNI de vídeo el modo de pintado RGBA
 * (`FfmpegVideoDecoder.RENDER_MODE_RGBA`). Motivo (2026-10-02, imagen API 37 `sdk_gphone16k_x86_64`,
 * pila gráfica gfxstream): el JNI pinta por defecto con geometría YV12 directa sobre `ANativeWindow`
 * y ese compositor la acepta pero la muestra como pantalla verde; el fallback RGBA automático solo
 * salta si la geometría falla. Con RGBA forzado, `FfmpegVideoRenderer` funciona en el emulador.
 */
object EmulatorDetector {

    val isEmulator: Boolean by lazy { detect() }

    /**
     * Solo señales inequívocas del emulador de Google (kernel ranchu/goldfish, Cuttlefish, imágenes
     * `sdk_gphone*`). A propósito NO se usa `Build.FINGERPRINT.startsWith("generic")` ni
     * `Build.PRODUCT.startsWith("sdk")`: algunas cajas Android TV baratas con firmware AOSP llevan
     * esas cadenas y no son emuladores.
     */
    private fun detect(): Boolean {
        val hardware = Build.HARDWARE.orEmpty().lowercase()
        val product = Build.PRODUCT.orEmpty().lowercase()
        val model = Build.MODEL.orEmpty().lowercase()
        return hardware.contains("ranchu") ||
            hardware.contains("goldfish") ||
            hardware.contains("cutf") ||
            product.startsWith("sdk_gphone") ||
            model.startsWith("sdk_gphone") ||
            model.contains("android sdk built for")
    }
}
