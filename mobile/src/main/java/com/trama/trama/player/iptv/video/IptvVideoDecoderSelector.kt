package com.trama.trama.player.iptv.video

/**
 * Implementación de [VideoDecoderSelector]. **Device-agnóstico y sin listas de canales.**
 *
 * ## Tier SOFTWARE = FFmpeg primero (V-6.x, con datos)
 * `c2.android.avc.decoder` (SW MediaCodec de referencia) va a **~7 fps incluso en gama alta**
 * (medido: Pixel 10 Pro y Google TV Streamer). El decoder FFmpeg (`ffmpegLavc*-h264`, multihilo +
 * NEON) decodifica el mismo stream 720p50 a **~50 fps** — fluido en dispositivos capaces (Pixel:
 * 0 drops). En cajas de TV muy débiles el decode también llega, pero el pintado
 * (`FfmpegVideoRenderer` -> Surface) se queda en ~17 fps; aun así, mejor que los ~7 del de
 * referencia. Por eso, **siempre que la ruta FFmpeg cubre el formato** ([FfmpegVideoSupport]:
 * H.264 / MPEG-1/2 / VP9 Profile 0, 8-bit SDR), es la opción de software preferida.
 *
 * ## Preferencia del usuario
 * - `FORCE_FFMPEG` (solo debug) → `FFMPEG` directo, sin política.
 * - `HARDWARE` → **siempre** `MEDIACODEC_HW`. Orden explícita; el watchdog solo diagnostica.
 * - `SOFTWARE` → `FFMPEG` si cubre el formato; si no, `MEDIACODEC_SW` si lo soporta; si ninguna
 *   ruta software soporta el formato pero el HW sí → `MEDIACODEC_HW` (mejor reproducir por HW que
 *   fallar con "códec no compatible"; caso HEVC Main10/HDR 4K).
 * - `AUTO` → política completa (abajo).
 *
 * ## AUTO — orden de decisión
 * 1. **Evidencia de ESTA sesión** ([VideoDecoderSessionBlocklist], poblada por el
 *    [VideoDecoderWatchdog]): si el HW ya falló para esta combinación → tier software (FFmpeg si
 *    cubre; si no, `MEDIACODEC_SW`).
 * 2. **Reglas generales** ([KnownProblematicVideoProfiles]) — hoy vacías.
 * 3. **Capacidades reales**: `MEDIACODEC_HW` si hay decoder HW; si no, `FFMPEG` si cubre el
 *    formato; si no, `MEDIACODEC_SW`; si nada, se intenta HW.
 *
 * FFmpeg no degrada HDR, no hace tone-mapping, no toca `ColorInfo` ni la Surface. HEVC/10-bit/HDR
 * NO están en [FfmpegVideoSupport] → caen a `MEDIACODEC_SW`, sin cambio.
 */
class IptvVideoDecoderSelector(
    private val sessionBlocklist: VideoDecoderSessionBlocklist? = null,
) : VideoDecoderSelector {

    override fun select(request: VideoDecoderRequest): VideoDecoderPlan {
        when (request.userPreference) {
            VideoDecoderPreference.FORCE_FFMPEG ->
                return VideoDecoderPlan(VideoDecoderTarget.FFMPEG, "debug override FFMPEG")

            VideoDecoderPreference.HARDWARE ->
                // Orden explícita del usuario. Nunca se degrada a SW/FFmpeg por decisión silenciosa;
                // el watchdog solo registra (IptvPlaybackEngine no recupera con esta preferencia).
                return VideoDecoderPlan(VideoDecoderTarget.MEDIACODEC_HW, "user selected HARDWARE")

            VideoDecoderPreference.SOFTWARE ->
                return softwarePlan(request)

            VideoDecoderPreference.AUTO -> Unit
        }

        val video = request.video

        // 1. Evidencia de comportamiento observado en esta sesión (watchdog → blocklist).
        sessionBlocklist?.hardwareBlock(VideoDecoderKey.of(video))?.let {
            return recoveryPlan(request)
        }

        // 2. Reglas generales conocidas (data-driven; hoy vacías).
        KnownProblematicVideoProfiles.findMatch(video)?.let { known ->
            if (known.action == KnownProblematicVideoProfiles.Action.PREFER_SOFTWARE) {
                nextSoftwareTierOrNull(request, "known problematic profile ${known.id}")
                    ?.let { return it }
            }
        }

        // 3. Decisión por capacidades reales: HW -> FFmpeg -> SW MediaCodec.
        return when {
            request.hardwareSupportsFormat ->
                VideoDecoderPlan(VideoDecoderTarget.MEDIACODEC_HW, "hardware decoder supports format")

            request.ffmpegSupportsFormat ->
                VideoDecoderPlan(
                    VideoDecoderTarget.FFMPEG,
                    "no viable hardware decoder; FFmpeg cubre el formato (~7x mas rapido que c2.android.*)"
                )

            request.softwareSupportsFormat ->
                VideoDecoderPlan(
                    VideoDecoderTarget.MEDIACODEC_SW,
                    "no HW ni FFmpeg para el formato; MediaCodec SW"
                )

            else ->
                VideoDecoderPlan(
                    VideoDecoderTarget.MEDIACODEC_HW,
                    "no compatible decoder in any tier; attempting hardware"
                )
        }
    }

    /** `SOFTWARE` explícito: **FFmpeg** si cubre el formato (h264/mpeg/vp9 8-bit SDR) → si no,
     *  MediaCodec SW si lo soporta → si ninguna ruta software lo soporta pero el HW sí, MediaCodec
     *  HW. El `c2.android.avc.decoder` de referencia va a ~7 fps (medido, Pixel y
     *  Streamer) y NO es viable para directo HD; FFmpeg lo decodifica a tiempo real (Pixel 720p50:
     *  ~50 fps, 0 drops). En cajas de TV muy débiles el pintado FFmpeg->Surface aún se queda corto
     *  a 50 fps, pero sigue siendo mejor que el de referencia. */
    private fun softwarePlan(request: VideoDecoderRequest): VideoDecoderPlan = when {
        request.ffmpegSupportsFormat ->
            VideoDecoderPlan(VideoDecoderTarget.FFMPEG, "SOFTWARE -> FFmpeg (c2.android.* de referencia va a ~7 fps)")

        request.softwareSupportsFormat ->
            VideoDecoderPlan(VideoDecoderTarget.MEDIACODEC_SW, "SOFTWARE; FFmpeg no cubre el formato -> MediaCodec SW")

        // Ninguna ruta software cubre el Format pero el HW sí: se usa el HW en vez de forzar un
        // `c2.android.*` que ya ha declarado que no soporta el perfil. Caso real (2026-10-02,
        // Pixel 10 Pro, grabación y VOD HEVC Main10 4K HLG): FFmpeg no cubre 10-bit/HDR y
        // `c2.android.hevc.decoder` no soporta L5.1 Main10 → reventaba con "work failed to
        // complete" y la app mostraba "Códec no compatible", cuando el decoder HW lo reproduce.
        request.hardwareSupportsFormat ->
            VideoDecoderPlan(
                VideoDecoderTarget.MEDIACODEC_HW,
                "SOFTWARE; sin FFmpeg ni SW MediaCodec compatible; el HW sí soporta el formato -> MediaCodec HW"
            )

        else ->
            VideoDecoderPlan(
                VideoDecoderTarget.MEDIACODEC_SW,
                "SOFTWARE; ningun tier compatible; intento MediaCodec SW"
            )
    }

    /**
     * Recuperación `AUTO` tras un fallo duro del HW en esta sesión. `SW` → `FFMPEG` → (sin salida
     * real) `HW`. El último caso es defensivo: `IptvPlaybackEngine` ya no dispara recuperación si
     * ni SW ni FFmpeg son compatibles, así que la blocklist no llega a poblarse en esa situación.
     */
    private fun recoveryPlan(request: VideoDecoderRequest): VideoDecoderPlan = when {
        request.ffmpegSupportsFormat ->
            VideoDecoderPlan(
                VideoDecoderTarget.FFMPEG,
                "session watchdog excluded previous HW decoder; FFmpeg cubre el formato"
            )

        request.softwareSupportsFormat ->
            VideoDecoderPlan(
                VideoDecoderTarget.MEDIACODEC_SW,
                "session watchdog excluded previous HW decoder; FFmpeg no cubre; MediaCodec SW"
            )

        else ->
            VideoDecoderPlan(
                VideoDecoderTarget.MEDIACODEC_HW,
                "session watchdog flagged HW but no compatible SW/FFmpeg tier; staying on hardware"
            )
    }

    /** Siguiente tier software para una regla `PREFER_SOFTWARE`, o `null` si ninguno es compatible.
     *  FFmpeg primero (mejor que `c2.android.*`). */
    private fun nextSoftwareTierOrNull(request: VideoDecoderRequest, reason: String): VideoDecoderPlan? =
        when {
            request.ffmpegSupportsFormat ->
                VideoDecoderPlan(VideoDecoderTarget.FFMPEG, reason)

            request.softwareSupportsFormat ->
                VideoDecoderPlan(VideoDecoderTarget.MEDIACODEC_SW, "$reason; FFmpeg no cubre el formato")

            else -> null
        }
}
