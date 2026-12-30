package com.trama.trama.player.vlc

import com.trama.trama.BuildConfig
import com.trama.trama.core.util.PlaylistUserAgent
import com.trama.trama.data.local.model.PlaybackBufferMode
import com.trama.trama.player.utils.StreamAnalyzer

object VlcOptions {

    fun resolveUserAgent(userAgent: String?): String = PlaylistUserAgent.forVlc(userAgent)

    fun build(
        url: String,
        userAgent: String? = null,
        isLive: Boolean = false,
        useSoftwareVideoDecoder: Boolean = false,
        useSoftwareAudioDecoder: Boolean = false,
        bufferMode: PlaybackBufferMode = PlaybackBufferMode.DEFAULT,
        verboseLogs: Boolean = BuildConfig.DEBUG
    ): ArrayList<String> {
        val profile = StreamAnalyzer.analyze(url, isLive = isLive, bufferMode = bufferMode)
        val options = ArrayList<String>()

        if (verboseLogs) {
            // DIAGNÓSTICO (2026-09-16, comparar por qué Media3 falla en frío y LibVLC no):
            // -vvv (máximo detalle libVLC, incluye DEBUG de cada módulo/demuxer/decoder) en vez de
            // -vv, para tener el mismo nivel de detalle que el EventLogger que se activó en
            // IptvPlaybackEngine y poder comparar log a log el arranque de ambos motores.
            options += "-vvv"
        }

        options += "--network-caching=${profile.networkCachingMs}"
        options += "--live-caching=${profile.liveCachingMs}"
        options += "--file-caching=${profile.fileCachingMs}"
        // El filtro "prefetch" de libVLC (quien de verdad hace la lectura-adelantada
        // que absorbe cortes de red) usa por defecto un tamaño de buffer FIJO de
        // 16MiB, ajeno a --network-caching/--live-caching/--file-caching - por eso
        // antes no se notaba diferencia real entre modos de buffer. Escalarlo con
        // PlaybackBufferMode es lo que produce el efecto "arranca más lento pero
        // aguanta mejor" al subir el nivel, como esperan los usuarios de IPTV.
        options += "--prefetch-buffer-size=${prefetchBufferSizeKib(bufferMode)}"
        options += "--clock-jitter=0"
        options += "--clock-synchro=0"
        options += "--http-reconnect"
        options += "--stats"
        options += "--vout=android_display,none"
        // Opciones conservadoras de IPTV/Live TV
        options += "--http-forward-cookies"  // Mantener cookies para conexiones rápidas
        options += "--sub-autodetect-file"
        options += "--subsdec-encoding=UTF-8"

        if (!useSoftwareVideoDecoder) {
            options += "--codec=mediacodec_all,mediacodec,all"
            // RV32 solo con MediaCodec: el decodificador hardware entrega el frame ya
            // convertido, así que forzar RGB32 aquí mejora el color sin coste extra.
            options += "--android-display-chroma=RV32"
        } else {
            // Con avcodec (software) forzar RV32 obliga a convertir cada frame de YUV a
            // RGB32 por CPU. En canales HDR (10-bit, alta resolución) ese paso no llega a
            // tiempo y se traduce en saltos de fotogramas — se deja la chroma nativa (YUV)
            // para que la Surface la componga sin esa conversión.
            options += "--avcodec-fast"
            options += "--avcodec-threads=0"
        }

        if (useSoftwareAudioDecoder && !useSoftwareVideoDecoder) {
            options += "--avcodec-hw=none"
        }

        if (isLive) {
            options += "--no-drop-late-frames"
            options += "--no-skip-frames"
        } else {
            options += "--drop-late-frames"
            options += "--skip-frames"
        }

        if (profile.useRtspTcp) {
            options += "--rtsp-tcp"
        }

        val resolvedUserAgent = resolveUserAgent(userAgent)
        options += "--http-user-agent=$resolvedUserAgent"

        StreamAnalyzer.refererForUrl(url)?.let { referer ->
            options += "--http-referrer=$referer"
        }

        return options
    }

    /**
     * KiB. Antes TODOS los modos usaban en la práctica los mismos 16384 KiB
     * (16MiB) por defecto de libVLC, así que "Muy grande" no daba ninguna
     * ventaja real sobre el resto. Ahora "Muy grande" va por encima de ese
     * viejo tope fijo, pensado como opción robusta para streams
     * problemáticos; "Ninguno"/"Pequeño" quedan muy por debajo para que la
     * diferencia se note (arranque más rápido, menos colchón).
     */
    private fun prefetchBufferSizeKib(mode: PlaybackBufferMode): Int = when (mode) {
        PlaybackBufferMode.NONE -> 512
        PlaybackBufferMode.SMALL -> 2_048
        PlaybackBufferMode.MEDIUM -> 4_096
        PlaybackBufferMode.LARGE -> 8_192
        PlaybackBufferMode.VERY_LARGE -> 32_768
    }
}
