package com.trama.trama.player.iptv.video

import android.os.Build
import androidx.media3.common.Format

/**
 * Catálogo **data-driven y device-agnóstico** de perfiles de vídeo con comportamiento problemático
 * conocido. Expresa reglas **generales de capacidad / comportamiento**, NUNCA parches ligados a un
 * canal, una URL o un modelo de teléfono concretos.
 *
 * Una entrada describe una combinación por sus **características observables**:
 * códec, profile/level mínimos, profundidad de bits, rangos de resolución y de fps, tipo de HDR.
 * La dimensión de **dispositivo** ([Entry.deviceMatch]) es **opcional** y solo debe usarse cuando
 * de verdad representa una limitación de un decoder/SoC concreto — nunca como base del sistema.
 *
 * Reglas admisibles (ejemplos de forma, no activas):
 * ```
 * // "los decoders HEVC Main10 por debajo del Level X se saturan con 4K60 HDR"
 * Entry(id = "...", action = PREFER_SOFTWARE, sampleMimeType = VIDEO_H265,
 *       minBitDepth = 10, widthRange = 3841..Int.MAX_VALUE, frameRateRange = 50f..Float.MAX_VALUE,
 *       hdrTypes = setOf(HdrType.HLG, HdrType.HDR10), symptom = "...", note = "...")
 * ```
 *
 * **Estado actual: lista VACÍA.** Nuestros casos de estudio se resuelven **sin** reglas estáticas:
 * - `965560` (H.264 HW que no saca frames): lo detecta y recupera el [VideoDecoderWatchdog] en
 *   runtime (evidencia de sesión, no una regla). Cualquier stream con el mismo síntoma se recupera
 *   igual, sin conocer su URL.
 * - `1868968` (HLG HEVC Main10, artefactos de color): **HDR compatibility case study.** NO se
 *   convierte en `HEVC HLG → SW`: el HW puede producir HDR correcto; otros reproductores y LibVLC también
 *   varían con este contenido. Queda como caso a caracterizar, no como regla.
 *
 * Lo consulta [IptvVideoDecoderSelector] (si alguna entrada llega a existir) y [VideoDiagnostics]
 * (para anotar el log). No degrada HDR, no hace tone-mapping.
 */
object KnownProblematicVideoProfiles {

    enum class Action {
        /** El selector debe preferir `MEDIACODEC_SW` para esta combinación (si hay SW compatible). */
        PREFER_SOFTWARE,

        /** **No cambia la decisión.** Solo se registra para diagnóstico. */
        INFORMATIONAL,
    }

    /** Dimensión de dispositivo — **opcional**. `null` en cualquier campo = "cualquiera". */
    data class DeviceMatch(
        val manufacturer: String? = null,
        val model: String? = null,
        /** `Build.SOC_MODEL` (API 31+). */
        val soc: String? = null,
    ) {
        fun matches(
            manufacturer: String? = Build.MANUFACTURER,
            model: String? = Build.MODEL,
            soc: String? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Build.SOC_MODEL else null,
        ): Boolean =
            (this.manufacturer == null || this.manufacturer.equals(manufacturer, ignoreCase = true)) &&
                (this.model == null || this.model.equals(model, ignoreCase = true)) &&
                (this.soc == null || this.soc.equals(soc, ignoreCase = true))
    }

    data class Entry(
        val id: String,
        val action: Action,
        val symptom: String,
        val note: String,
        /** MIME del códec. `null` = cualquiera. */
        val sampleMimeType: String? = null,
        /** `MediaCodecInfo.CodecProfileLevel.*` (profile) mínimo. `Format.NO_VALUE` = cualquiera. */
        val minProfile: Int = Format.NO_VALUE,
        /** `MediaCodecInfo.CodecProfileLevel.*` (level) mínimo. `Format.NO_VALUE` = cualquiera. */
        val minLevel: Int = Format.NO_VALUE,
        /** Profundidad de bits (luma) mínima. `Format.NO_VALUE` = cualquiera. */
        val minBitDepth: Int = Format.NO_VALUE,
        /** Rango de ancho (px). `null` = cualquiera. */
        val widthRange: IntRange? = null,
        /** Rango de alto (px). `null` = cualquiera. */
        val heightRange: IntRange? = null,
        /** Rango de fps. `null` = cualquiera. */
        val frameRateRange: ClosedFloatingPointRange<Float>? = null,
        /** Tipos HDR a los que aplica. Vacío = cualquiera (incluye SDR). */
        val hdrTypes: Set<HdrType> = emptySet(),
        /** Dimensión de dispositivo — opcional, nunca la base. */
        val deviceMatch: DeviceMatch? = null,
    ) {
        fun matches(video: StreamVideoInfo): Boolean {
            if (sampleMimeType != null && !sampleMimeType.equals(video.sampleMimeType, ignoreCase = true)) return false
            if (minProfile != Format.NO_VALUE &&
                (video.codecProfile == Format.NO_VALUE || video.codecProfile < minProfile)
            ) return false
            if (minLevel != Format.NO_VALUE &&
                (video.codecLevel == Format.NO_VALUE || video.codecLevel < minLevel)
            ) return false
            if (minBitDepth != Format.NO_VALUE &&
                (video.lumaBitdepth == Format.NO_VALUE || video.lumaBitdepth < minBitDepth)
            ) return false
            if (widthRange != null && (video.width == Format.NO_VALUE || video.width !in widthRange)) return false
            if (heightRange != null && (video.height == Format.NO_VALUE || video.height !in heightRange)) return false
            if (frameRateRange != null && (video.frameRate <= 0f || video.frameRate !in frameRateRange)) return false
            if (hdrTypes.isNotEmpty() && video.hdrType !in hdrTypes) return false
            if (deviceMatch != null && !deviceMatch.matches()) return false
            return true
        }
    }

    /** Vacío a propósito — ver KDoc. Los casos actuales los cubre el watchdog + las capacidades. */
    val ENTRIES: List<Entry> = emptyList()

    /** Primera entrada aplicable a [video], o `null`. */
    fun findMatch(video: StreamVideoInfo): Entry? = ENTRIES.firstOrNull { it.matches(video) }
}
