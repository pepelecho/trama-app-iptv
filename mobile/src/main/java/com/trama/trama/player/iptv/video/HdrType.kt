package com.trama.trama.player.iptv.video

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.ColorInfo
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi

/**
 * Tipo de rango dinámico del vídeo, derivado del MIME y del [ColorInfo] del stream.
 *
 * Reglas (V-1, solo observación):
 * - **Nunca** se asume [SDR] cuando la información no lo permite → [UNKNOWN].
 * - **Nunca** se emite [HDR10_PLUS] a partir solo del `Format`: los metadatos dinámicos van en el
 *   bitstream (SEI) y no se detectan con fiabilidad aquí. El valor existe en el enum para fases
 *   posteriores que sí analicen el bitstream.
 * - No se degrada ni se altera el [ColorInfo]; esto solo lo **clasifica**.
 */
enum class HdrType {
    SDR,
    HDR10,
    HDR10_PLUS,
    HLG,
    DOLBY_VISION,
    UNKNOWN;

    companion object {
        @OptIn(UnstableApi::class)
        fun of(sampleMimeType: String?, colorInfo: ColorInfo?): HdrType {
            if (sampleMimeType != null &&
                MimeTypes.VIDEO_DOLBY_VISION.equals(sampleMimeType, ignoreCase = true)
            ) {
                return DOLBY_VISION
            }
            if (colorInfo == null) {
                return UNKNOWN
            }
            return when (colorInfo.colorTransfer) {
                C.COLOR_TRANSFER_HLG -> HLG
                C.COLOR_TRANSFER_ST2084 -> HDR10
                C.COLOR_TRANSFER_SDR -> SDR
                else -> if (ColorInfo.isTransferHdr(colorInfo)) HDR10 else UNKNOWN
            }
        }
    }
}
