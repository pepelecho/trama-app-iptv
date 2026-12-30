package com.trama.trama.player.iptv.video

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import com.trama.trama.core.util.TramaLog

/**
 * **V-3** — consulta a Media3 si el dispositivo tiene un decoder **software de MediaCodec** capaz
 * de decodificar un [Format] concreto.
 *
 * Se usa como pre-check antes de que el [VideoDecoderWatchdog] recupere de HW → SW: si NO existe un
 * SW compatible (p. ej. HEVC **Main10 L4.0** del canal HLG `1868968.ts`, que `c2.android.hevc
 * .decoder` reporta como `NoSupport [codec.profileLevel]`), la recuperación **no se intenta** y el
 * stream se queda en HW. Así el canal HDR nunca se fuerza a un SW que lo rompería.
 */
@OptIn(UnstableApi::class)
object VideoDecoderCapabilities {

    fun hasCompatibleSoftwareDecoder(context: Context, format: Format): Boolean {
        val mime = format.sampleMimeType ?: return false
        return runCatching {
            MediaCodecUtil.getDecoderInfos(mime, /* secure = */ false, /* tunneling = */ false)
                .any { it.softwareOnly && it.isFormatSupported(context, format) }
        }.getOrElse {
            TramaLog.w(TAG, "getDecoderInfos($mime) falló; se asume sin SW compatible", it)
            false
        }
    }

    private const val TAG = "IptvWatchdog"
}
