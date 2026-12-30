package com.trama.trama.player.core

import com.trama.trama.data.local.model.PlaybackBufferMode

/**
 * Política de buffering de **Media3/ExoPlayer** — fuente única de verdad para traducir el ajuste
 * de usuario [PlaybackBufferMode] a los parámetros reales de `DefaultLoadControl`.
 *
 * **Exclusiva de Media3.** LibVLC traduce el mismo enum de usuario con su propia tabla, en
 * `StreamAnalyzer`/`VlcOptions`/`VlcEngine` — misma intención de producto por modo (NONE = colchón
 * mínimo … VERY_LARGE = máxima tolerancia), pero cada motor la expresa con los números que le
 * corresponden técnicamente. Esta clase no tiene ningún campo ni referencia a LibVLC a propósito,
 * para que sea estructuralmente imposible reutilizarla por error como si fuera una política común.
 *
 * ## Intención de cada modo
 *  - [PlaybackBufferMode.NONE] — mínimo colchón posible, arranque lo más rápido posible, mínima
 *    tolerancia a fluctuaciones de red.
 *  - [PlaybackBufferMode.SMALL] — poco colchón, arranque rápido, algo más estable que NONE; sigue
 *    priorizando el zapping rápido.
 *  - [PlaybackBufferMode.MEDIUM] (**por defecto**) — equilibrio arranque/estabilidad. Colchón
 *    objetivo ~65-80 s, arranque ~1.2 s, reanudación tras rebuffer ~2.5 s.
 *  - [PlaybackBufferMode.LARGE] — colchón notablemente mayor (~110-140 s), arranque más lento,
 *    alta tolerancia a intermitencias.
 *  - [PlaybackBufferMode.VERY_LARGE] — colchón máximo (~160-210 s), arranque más lento, máxima
 *    tolerancia; pensado para conexiones muy inestables.
 *
 * Los cinco modos van de NONE/SMALL (colchón bajo, para priorizar el zapping) a LARGE/VERY_LARGE
 * (colchón muy alto, para tolerar caídas de throughput largas) con un salto deliberadamente amplio
 * entre escalones, no un incremento lineal — así cada modo cubre un escenario claramente distinto
 * en vez de ser variaciones finas unas de otras.
 *
 * ## Directo vs VOD
 * Un único perfil por modo, sin distinguir directo/catch-up/VOD en esta primera implementación:
 * IPTV en directo (con zapping) es el caso de uso dominante y el más exigente de los tres, y un
 * colchón pensado para directo no perjudica a VOD (solo tarda lo mismo en rellenarse, sin presión
 * de zapping). `isLive` se acepta en la firma de [of] para dejar el punto de extensión listo si en
 * el futuro conviniera diferenciarlos con datos reales, pero **hoy devuelve el mismo perfil para
 * ambos** — decisión deliberada, no un descuido.
 *
 * AUDITORÍA "hasta 30s en cargar" (2026-09-14): se probó a dar más colchón a directo en MEDIUM
 * (2.2s→2.4s / 3.5s→3.8s) para evitar un segundo `BUFFERING` que aparecía a los pocos segundos de
 * arrancar. Revertido: la comparación con LibVLC en la misma red (mismo canal, misma VPN) mostró
 * que el atasco es un stall real del pipeline de vídeo/audio de Media3 con el decoder de hardware
 * de este dispositivo (`c2.mtk.avc.decoder`) — varios segundos sin que `DecoderCounters` avance en
 * absoluto, con datos ya disponibles — no un problema de tamaño de colchón. Subir el colchón nunca
 * iba a arreglar eso.
 *
 * bufferForPlaybackMs/bufferForPlaybackAfterRebufferMs = 1500/3000 en MEDIUM y LARGE por el mismo
 * motivo (ver companion, MEDIUM): es un suelo empírico de arranque/reanudación confirmado estable en
 * dispositivo, no una progresión por tramo -- lo que diferencia a los cinco modos entre sí es
 * minBufferMs/maxBufferMs (cuánto colchón se mantiene en régimen permanente).
 *
 * PROBADO Y REVERTIDO (2026-09-16, "por qué Media3 falla en frío y LibVLC no"): se igualaron
 * `bufferForPlaybackMs`/`bufferForPlaybackAfterRebufferMs` de los cinco modos a los valores de
 * `live-caching` de LibVLC (`StreamAnalyzer.scaleProfile`) para comparar ambos motores con el
 * mismo umbral de arranque/reanudación. Un cold-start real con esos valores más bajos mostró el
 * MISMO patrón ya documentado arriba (auditoría 2026-09-15): tres ciclos `READY`→`BUFFERING`
 * seguidos por `audioTrackUnderrun`, `SLOW_OPEN` no estabilizando hasta pasados 20s. Confirma otra
 * vez que bajar estos dos valores no ayuda -- revertido a los últimos valores confirmados en
 * dispositivo (1500/3000 en LARGE). No volver a bajarlos sin motivo nuevo y verificado.
 */
data class BufferPolicy(
    val mode: PlaybackBufferMode,
    /** Colchón objetivo que Media3 intenta mantener por delante de la reproducción. */
    val minBufferMs: Int,
    /** Colchón máximo antes de que `DefaultLoadControl` deje de pedir más datos. */
    val maxBufferMs: Int,
    /** Datos mínimos para (re)arrancar en frío. Pequeño en los perfiles de zapping. */
    val bufferForPlaybackMs: Int,
    /** Datos mínimos para reanudar tras un rebuffer. Progresión propia, no calcada de arranque. */
    val bufferForPlaybackAfterRebufferMs: Int,
    /**
     * `DefaultLoadControl.Builder.setPrioritizeTimeOverSizeThresholds`. En IPTV en directo interesa
     * que Media3 decida si hay datos suficientes por **tiempo reproducible**, no por bytes — así que
     * `true` en los cinco modos.
     */
    val prioritizeTimeOverSizeThresholds: Boolean,
) {
    /** Línea de log única por construcción de player — no por frame. */
    fun logLine(isLive: Boolean): String = "PLAYBACK_BUFFER_POLICY: engine=MEDIA3 mode=${mode.name} " +
        "live=$isLive minBufferMs=$minBufferMs maxBufferMs=$maxBufferMs " +
        "bufferForPlaybackMs=$bufferForPlaybackMs " +
        "bufferForPlaybackAfterRebufferMs=$bufferForPlaybackAfterRebufferMs " +
        "prioritizeTimeOverSizeThresholds=$prioritizeTimeOverSizeThresholds"

    companion object {
        /**
         * Fuente única para Media3. `isLive` reservado para una futura diferenciación directo/VOD
         * (ver KDoc de la clase) — hoy no cambia el resultado.
         */
        fun of(mode: PlaybackBufferMode, @Suppress("UNUSED_PARAMETER") isLive: Boolean): BufferPolicy =
            when (mode) {
                PlaybackBufferMode.NONE -> BufferPolicy(
                    mode = mode,
                    minBufferMs = 5_000,
                    maxBufferMs = 10_000,
                    bufferForPlaybackMs = 500,
                    bufferForPlaybackAfterRebufferMs = 1_000,
                    prioritizeTimeOverSizeThresholds = true,
                )
                PlaybackBufferMode.SMALL -> BufferPolicy(
                    mode = mode,
                    minBufferMs = 15_000,
                    maxBufferMs = 30_000,
                    bufferForPlaybackMs = 750,
                    bufferForPlaybackAfterRebufferMs = 1_500,
                    prioritizeTimeOverSizeThresholds = true,
                )
                PlaybackBufferMode.MEDIUM -> BufferPolicy(
                    mode = mode,
                    minBufferMs = 65_000,
                    maxBufferMs = 80_000,
                    // CORREGIDO (2026-09-16): el log de una APK instalada mostró
                    // PLAYBACK_BUFFER_POLICY mode=MEDIUM bufferForPlaybackMs=1200
                    // bufferForPlaybackAfterRebufferMs=2500 -- MEDIUM es el modo por defecto
                    // (PlaybackBufferMode.DEFAULT) y es el que estaba realmente activo en ese
                    // dispositivo, no LARGE. Los valores 1500/3000 confirmados como estables en
                    // dispositivo (ver auditoría 2026-09-15 y "PROBADO Y REVERTIDO" 2026-09-16 más
                    // abajo, en LARGE) se fijan aquí también -- son un SUELO empírico de arranque/
                    // reanudación, no una progresión que deba seguir aumentando por tramo. minBufferMs/
                    // maxBufferMs NO se tocan: siguen marcando la diferencia real entre MEDIUM y LARGE
                    // (colchón en régimen permanente, no arranque).
                    bufferForPlaybackMs = 1_500,
                    bufferForPlaybackAfterRebufferMs = 3_000,
                    prioritizeTimeOverSizeThresholds = true,
                )
                // AUDITORÍA "atasco en frío" (2026-09-15): se probó bufferForPlaybackMs=500 (Fase D)
                // para acortar firstFrameRendered->READY/first_position_advance. Mejoraba esas
                // métricas ~2s, pero reprodujo 3/3 veces un BUFFERING real de 1.6-5s a los pocos
                // segundos de arrancar. Con ensureUpdated() aplicado se confirmó que `rendered`
                // se congela de verdad (no es artefacto de lectura) mientras `buffered` sigue
                // creciendo sin parar — descarta falta de datos; apunta a cadencia irregular del
                // pipeline de decodificación bajo poco margen de colchón, no a un problema de red.
                // bufferForPlaybackMs/bufferForPlaybackAfterRebufferMs quedan pinneados a 1500/3000
                // (valores confirmados en dispositivo, ver player-cold-start-forensics); minBufferMs/
                // maxBufferMs son el tamaño de colchón en régimen permanente y no forman parte de esa
                // auditoría, se mantienen los de esta base.
                PlaybackBufferMode.LARGE -> BufferPolicy(
                    mode = mode,
                    minBufferMs = 110_000,
                    maxBufferMs = 140_000,
                    bufferForPlaybackMs = 1_500,
                    bufferForPlaybackAfterRebufferMs = 3_000,
                    prioritizeTimeOverSizeThresholds = true,
                )
                PlaybackBufferMode.VERY_LARGE -> BufferPolicy(
                    mode = mode,
                    minBufferMs = 160_000,
                    maxBufferMs = 210_000,
                    bufferForPlaybackMs = 4_000,
                    bufferForPlaybackAfterRebufferMs = 6_000,
                    prioritizeTimeOverSizeThresholds = true,
                )
            }
    }
}
