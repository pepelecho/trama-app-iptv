package com.trama.trama.player.iptv.video

import android.content.Context
import android.hardware.display.DisplayManager
import android.media.MediaCodecInfo.CodecProfileLevel
import android.view.Display
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import com.trama.trama.core.util.TramaLog

/**
 * Diagnóstico de vídeo + HDR del motor Media3 (`player/iptv`). **V-1: solo OBSERVA.**
 *
 * Registra, cuando cambia algo relevante, un bloque `IPTV_VIDEO` con codec/profile/level/
 * resolución/fps/bitdepth, el `ColorInfo` (colorSpace/transfer/range), `hdrStaticInfo`, el
 * [HdrType] derivado, el decoder en uso, la superficie seleccionada y las capacidades HDR del
 * display. No altera `ColorInfo`, no toca la reproducción, no decide decoder.
 */
@OptIn(UnstableApi::class)
class VideoDiagnostics(context: Context) {

    private val appContext: Context = context.applicationContext
    private var lastSignature: String? = null

    private val displayHdrTypes: List<String> by lazy { queryDisplayHdrTypes() }

    /** Llamar al empezar un canal nuevo para que se vuelva a registrar. */
    fun reset() {
        lastSignature = null
    }

    fun logIfChanged(video: StreamVideoInfo, surfaceLabel: String, videoDecoderName: String?) {
        val signature = listOf(
            video.sampleMimeType, video.codecProfile, video.codecLevel,
            video.width, video.height, video.frameRate, video.lumaBitdepth,
            video.colorSpace, video.colorTransfer, video.colorRange, video.hdrType,
            surfaceLabel, videoDecoderName
        ).joinToString("|")
        if (signature == lastSignature) return
        lastSignature = signature
        TramaLog.d(TAG, buildReport(video, surfaceLabel, videoDecoderName))
    }

    private fun buildReport(
        video: StreamVideoInfo,
        surfaceLabel: String,
        videoDecoderName: String?
    ): String {
        val known = KnownProblematicVideoProfiles.findMatch(video)
        return buildString {
            appendLine("IPTV_VIDEO")
            appendLine("  codec=${video.sampleMimeType ?: "?"}  codecs=${video.codecs ?: "?"}")
            appendLine("  profile=${profileName(video.sampleMimeType, video.codecProfile)}  level=${valueOrUnknown(video.codecLevel)}")
            appendLine("  resolution=${dimension(video.width)}x${dimension(video.height)}  fps=${frameRate(video.frameRate)}")
            appendLine("  bitDepth=luma:${valueOrUnknown(video.lumaBitdepth)} chroma:${valueOrUnknown(video.chromaBitdepth)}")
            appendLine("  colorSpace=${colorSpaceName(video.colorSpace)}  colorTransfer=${colorTransferName(video.colorTransfer)}  colorRange=${colorRangeName(video.colorRange)}")
            appendLine("  hdrStaticInfo=${video.hdrStaticInfo?.let { "${it.size} bytes" } ?: "ninguno"}")
            appendLine("  hdr=${video.hdrType}")
            appendLine("  decoder=${videoDecoderName ?: "?"}")
            appendLine("  surface=$surfaceLabel")
            append("  displayHdr=${displayHdrTypes.ifEmpty { listOf("SDR-only") }.joinToString()}")
            if (known != null) {
                append("\n  [!] perfil de vídeo problemático conocido (${known.action}): ${known.id}")
                append("\n      síntoma: ${known.symptom}")
            }
        }
    }

    private fun queryDisplayHdrTypes(): List<String> = runCatching {
        val dm = appContext.getSystemService(DisplayManager::class.java) ?: return emptyList()
        val display = dm.getDisplay(Display.DEFAULT_DISPLAY) ?: return emptyList()
        @Suppress("DEPRECATION")
        val caps = display.hdrCapabilities ?: return emptyList()
        @Suppress("DEPRECATION")
        caps.supportedHdrTypes.map { type ->
            when (type) {
                Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION -> "DOLBY_VISION"
                Display.HdrCapabilities.HDR_TYPE_HDR10 -> "HDR10"
                Display.HdrCapabilities.HDR_TYPE_HLG -> "HLG"
                4 -> "HDR10_PLUS" // Display.HdrCapabilities.HDR_TYPE_HDR10_PLUS (API 29+); literal para minSdk 26
                else -> "type$type"
            }
        }
    }.getOrDefault(emptyList())

    private companion object {
        const val TAG = "IptvVideo"

        fun valueOrUnknown(v: Int): String = if (v == Format.NO_VALUE) "desconocido" else v.toString()
        fun dimension(v: Int): String = if (v == Format.NO_VALUE) "?" else v.toString()
        fun frameRate(v: Float): String =
            if (v == Format.NO_VALUE.toFloat() || v <= 0f) "?" else "%.3f".format(v)

        fun colorSpaceName(v: Int): String = when (v) {
            Format.NO_VALUE -> "desconocido"
            C.COLOR_SPACE_BT601 -> "BT601"
            C.COLOR_SPACE_BT709 -> "BT709"
            C.COLOR_SPACE_BT2020 -> "BT2020"
            else -> "($v)"
        }

        fun colorTransferName(v: Int): String = when (v) {
            Format.NO_VALUE -> "desconocido"
            C.COLOR_TRANSFER_LINEAR -> "LINEAR"
            C.COLOR_TRANSFER_SDR -> "SDR"
            C.COLOR_TRANSFER_SRGB -> "SRGB"
            C.COLOR_TRANSFER_GAMMA_2_2 -> "GAMMA_2_2"
            C.COLOR_TRANSFER_ST2084 -> "ST2084 (PQ)"
            C.COLOR_TRANSFER_HLG -> "HLG"
            else -> "($v)"
        }

        fun colorRangeName(v: Int): String = when (v) {
            Format.NO_VALUE -> "desconocido"
            C.COLOR_RANGE_LIMITED -> "LIMITED"
            C.COLOR_RANGE_FULL -> "FULL"
            else -> "($v)"
        }

        fun profileName(mimeType: String?, profile: Int): String {
            if (profile == Format.NO_VALUE) return "desconocido"
            val name = when {
                MimeTypes.VIDEO_H264.equals(mimeType, true) -> when (profile) {
                    CodecProfileLevel.AVCProfileBaseline -> "Baseline"
                    CodecProfileLevel.AVCProfileConstrainedBaseline -> "ConstrainedBaseline"
                    CodecProfileLevel.AVCProfileMain -> "Main"
                    CodecProfileLevel.AVCProfileExtended -> "Extended"
                    CodecProfileLevel.AVCProfileHigh -> "High"
                    CodecProfileLevel.AVCProfileConstrainedHigh -> "ConstrainedHigh"
                    CodecProfileLevel.AVCProfileHigh10 -> "High10"
                    CodecProfileLevel.AVCProfileHigh422 -> "High422"
                    CodecProfileLevel.AVCProfileHigh444 -> "High444"
                    else -> null
                }
                MimeTypes.VIDEO_H265.equals(mimeType, true) -> when (profile) {
                    CodecProfileLevel.HEVCProfileMain -> "Main"
                    CodecProfileLevel.HEVCProfileMain10 -> "Main10"
                    CodecProfileLevel.HEVCProfileMainStill -> "MainStill"
                    CodecProfileLevel.HEVCProfileMain10HDR10 -> "Main10HDR10"
                    CodecProfileLevel.HEVCProfileMain10HDR10Plus -> "Main10HDR10Plus"
                    else -> null
                }
                else -> null
            }
            return if (name != null) "$name ($profile)" else "($profile)"
        }
    }
}
