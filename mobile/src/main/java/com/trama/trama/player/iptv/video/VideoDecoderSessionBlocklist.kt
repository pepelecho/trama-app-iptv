package com.trama.trama.player.iptv.video

/**
 * **V-3 — memoria temporal de sesión** de combinaciones cuyo decoder de vídeo HARDWARE ha
 * demostrado un fallo duro (vía [VideoDecoderWatchdog]).
 *
 * Vive **solo durante la sesión de reproducción** (se limpia en `setMedia`). **NO se persiste en
 * Room** ni se crea una base de datos permanente de quirks — eso es trabajo posterior.
 *
 * [IptvVideoDecoderSelector] la consulta **antes** que [KnownProblematicVideoProfiles]: si el HW
 * está en la blocklist para la combinación actual, se selecciona `MEDIACODEC_SW`. No se duplica la
 * lógica de selección; el watchdog solo marca la combinación como mala y fuerza una nueva selección.
 */
class VideoDecoderSessionBlocklist {

    private val entries = ArrayList<KnownBadDecoderSession>()

    /** Marca el tier HARDWARE como malo para [key] en esta sesión. Idempotente. */
    fun blockHardware(key: VideoDecoderKey, session: KnownBadDecoderSession) {
        if (entries.none { it.key == key }) entries.add(session)
    }

    /** La entrada que bloquea el HW para [key], o `null`. */
    fun hardwareBlock(key: VideoDecoderKey): KnownBadDecoderSession? =
        entries.firstOrNull { it.key == key }

    fun clear() = entries.clear()

    fun snapshot(): List<KnownBadDecoderSession> = entries.toList()
}

/**
 * Clave de una combinación de vídeo a efectos de recuperación de decoder. Deliberadamente **sin
 * fps** (varía entre lecturas del extractor) y sin `ColorInfo` completo (basta [HdrType]).
 */
data class VideoDecoderKey(
    val mime: String?,
    val profile: Int,
    val level: Int,
    val width: Int,
    val height: Int,
    val hdr: HdrType,
) {
    companion object {
        fun of(video: StreamVideoInfo): VideoDecoderKey = VideoDecoderKey(
            mime = video.sampleMimeType,
            profile = video.codecProfile,
            level = video.codecLevel,
            width = video.width,
            height = video.height,
            hdr = video.hdrType,
        )
    }
}

/**
 * Registro de un fallo duro de decoder HW en esta sesión. Campos informativos para el log y para
 * afinar [KnownProblematicVideoProfiles] más adelante; el emparejamiento se hace por [key].
 */
data class KnownBadDecoderSession(
    val key: VideoDecoderKey,
    val device: String,
    val frameRate: Float,
    /** Nombre del decoder HW que falló. */
    val decoder: String?,
    /** Motivo del watchdog ([VideoDecoderWatchdog.Reason]). */
    val failureReason: String,
)
