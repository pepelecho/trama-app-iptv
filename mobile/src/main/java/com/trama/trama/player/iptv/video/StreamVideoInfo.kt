package com.trama.trama.player.iptv.video

import androidx.annotation.OptIn
import androidx.media3.common.ColorInfo
import androidx.media3.common.Format
import androidx.media3.common.util.CodecSpecificDataUtil
import androidx.media3.common.util.UnstableApi

/**
 * Información intrínseca de la pista de vídeo del stream actual, **preservada tal cual**.
 *
 * V-1: modelo de solo lectura para diagnóstico. No se degrada ni se altera el [ColorInfo], no se
 * asume SDR, no se toca la reproducción. Se rellena desde el [Format] que expone el extractor de
 * Media3 (vía `AnalyticsListener.onVideoInputFormatChanged`).
 *
 * Regla de proyecto (desde V-0): todos los componentes de vídeo deben conservar profile/level/
 * bitdepth y `ColorInfo` completos. Este modelo los lleva; no los reduce.
 */
@OptIn(UnstableApi::class)
class StreamVideoInfo(
    val sampleMimeType: String?,
    /** Cadena de codecs del contenedor, p. ej. `avc1.640028` / `hvc1.2.4.L153.90`. */
    val codecs: String?,
    /** `MediaCodecInfo.CodecProfileLevel.*` o [Format.NO_VALUE] si desconocido. */
    val codecProfile: Int,
    val codecLevel: Int,
    val width: Int,
    val height: Int,
    val frameRate: Float,
    /** [ColorInfo] EXACTO del stream, sin modificar. `null` si el extractor no lo aporta. */
    val colorInfo: ColorInfo?,
    val lumaBitdepth: Int,
    val chromaBitdepth: Int,
    /** Metadatos estáticos HDR (SMPTE 2086 + CTA 861.3) tal cual los da el extractor, o `null`. */
    val hdrStaticInfo: ByteArray?,
    val hdrType: HdrType,
) {
    val colorSpace: Int get() = colorInfo?.colorSpace ?: Format.NO_VALUE
    val colorTransfer: Int get() = colorInfo?.colorTransfer ?: Format.NO_VALUE
    val colorRange: Int get() = colorInfo?.colorRange ?: Format.NO_VALUE

    companion object {
        fun from(format: Format): StreamVideoInfo {
            val profileLevel = runCatching { CodecSpecificDataUtil.getCodecProfileAndLevel(format) }
                .getOrNull()
            val color = format.colorInfo
            return StreamVideoInfo(
                sampleMimeType = format.sampleMimeType,
                codecs = format.codecs,
                codecProfile = profileLevel?.first ?: Format.NO_VALUE,
                codecLevel = profileLevel?.second ?: Format.NO_VALUE,
                width = format.width,
                height = format.height,
                frameRate = format.frameRate,
                colorInfo = color,
                lumaBitdepth = color?.lumaBitdepth ?: Format.NO_VALUE,
                chromaBitdepth = color?.chromaBitdepth ?: Format.NO_VALUE,
                hdrStaticInfo = color?.hdrStaticInfo,
                hdrType = HdrType.of(format.sampleMimeType, color),
            )
        }
    }
}
