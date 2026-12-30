package com.trama.trama.player.iptv.video

import androidx.annotation.OptIn
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * V-5: [IptvVideoDecoderSelector] integra `VideoDecoderTarget.FFMPEG` en la política real. Es
 * **device-agnóstico y sin listas de canales**: la decisión sale de capacidades reales
 * (HW / SW / FFmpeg soportan el `Format`) + preferencia del usuario + evidencia de sesión
 * (watchdog). Nunca de una URL, un channel ID ni un `Build.MODEL`.
 *
 * Matriz del criterio de éxito V-5.
 */
@OptIn(UnstableApi::class)
class IptvVideoDecoderSelectorTest {

    private fun video(
        mime: String = MimeTypes.VIDEO_H264,
        profile: Int = 8,      // High
        level: Int = 4096,     // 4.0
        width: Int = 1920,
        height: Int = 1080,
        fps: Float = 25f,
        bitDepth: Int = 8,
        hdr: HdrType = HdrType.SDR,
    ) = StreamVideoInfo(
        sampleMimeType = mime, codecs = null, codecProfile = profile, codecLevel = level,
        width = width, height = height, frameRate = fps, colorInfo = null,
        lumaBitdepth = bitDepth, chromaBitdepth = bitDepth, hdrStaticInfo = null, hdrType = hdr,
    )

    private fun req(
        v: StreamVideoInfo,
        hw: Boolean = true,
        sw: Boolean = true,
        ffmpeg: Boolean = false,
        pref: VideoDecoderPreference = VideoDecoderPreference.AUTO,
    ) = VideoDecoderRequest(
        video = v,
        userPreference = pref,
        hardwareSupportsFormat = hw,
        softwareSupportsFormat = sw,
        ffmpegSupportsFormat = ffmpeg,
    )

    private fun blocklistFor(v: StreamVideoInfo) = VideoDecoderSessionBlocklist().apply {
        blockHardware(
            VideoDecoderKey.of(v),
            KnownBadDecoderSession(
                VideoDecoderKey.of(v), "cualquier-device", 25f, "cualquier-decoder", "HW_NO_FIRST_FRAME"
            ),
        )
    }

    // --- AUTO ---------------------------------------------------------------------------------

    @Test
    fun `AUTO + HW compatible -- HW`() {
        val plan = IptvVideoDecoderSelector().select(req(video(), hw = true, sw = true, ffmpeg = true))
        assertEquals(VideoDecoderTarget.MEDIACODEC_HW, plan.target)
    }

    @Test
    fun `AUTO + HW incompatible + FFmpeg compatible -- FFMPEG (por delante de c2 android)`() {
        // V-6.x: sin HW viable, FFmpeg (multihilo, ~7x mas rapido) va ANTES que el SW MediaCodec
        // de referencia. c2.android.* solo para formatos que FFmpeg no cubre (HEVC, 10-bit...).
        val plan = IptvVideoDecoderSelector().select(req(video(), hw = false, sw = true, ffmpeg = true))
        assertEquals(VideoDecoderTarget.FFMPEG, plan.target)
    }

    @Test
    fun `AUTO + HW incompatible + solo SW MediaCodec (FFmpeg no cubre) -- SW`() {
        val plan = IptvVideoDecoderSelector().select(req(video(), hw = false, sw = true, ffmpeg = false))
        assertEquals(VideoDecoderTarget.MEDIACODEC_SW, plan.target)
    }

    @Test
    fun `AUTO + HW y SW incompatibles + FFmpeg compatible -- FFMPEG`() {
        val plan = IptvVideoDecoderSelector().select(req(video(), hw = false, sw = false, ffmpeg = true))
        assertEquals(VideoDecoderTarget.FFMPEG, plan.target)
    }

    // El selector es agnóstico del códec: si solo la capacidad FFmpeg es true (calculada aguas
    // arriba por FfmpegVideoSupport), enruta a FFMPEG sea cual sea el MIME.
    @Test
    fun `AUTO + solo capacidad FFmpeg (codec cualquiera) -- FFMPEG`() {
        val hevc4k = video(mime = MimeTypes.VIDEO_H265, profile = 1, width = 3840, height = 2160, hdr = HdrType.SDR)
        val plan = IptvVideoDecoderSelector().select(req(hevc4k, hw = false, sw = false, ffmpeg = true))
        assertEquals(VideoDecoderTarget.FFMPEG, plan.target)
    }

    @Test
    fun `AUTO + ningun tier compatible -- se intenta HW (best-effort, no inventa)`() {
        val plan = IptvVideoDecoderSelector().select(req(video(), hw = false, sw = false, ffmpeg = false))
        assertEquals(VideoDecoderTarget.MEDIACODEC_HW, plan.target)
    }

    @Test
    fun `AUTO -- FFmpeg NO es la ruta por defecto cuando HW es viable`() {
        // FFmpeg disponible y compatible, pero HW también → gana HW.
        val plan = IptvVideoDecoderSelector().select(req(video(), hw = true, sw = true, ffmpeg = true))
        assertEquals(VideoDecoderTarget.MEDIACODEC_HW, plan.target)
    }

    // --- VP9 (V-5.3 Fase C): FfmpegVideoSupport ya declara VP9, pero MediaCodec sigue por delante --

    @Test
    fun `AUTO + VP9 + HW MediaCodec valido -- HW (FFmpeg NO gana pese a estar en FfmpegVideoSupport)`() {
        val vp9 = video(mime = MimeTypes.VIDEO_VP9, profile = 0)
        val plan = IptvVideoDecoderSelector().select(req(vp9, hw = true, sw = true, ffmpeg = true))
        assertEquals(VideoDecoderTarget.MEDIACODEC_HW, plan.target)
    }

    @Test
    fun `AUTO + VP9 + sin HW + FFmpeg cubre -- FFMPEG (por delante de SW MediaCodec)`() {
        val vp9 = video(mime = MimeTypes.VIDEO_VP9, profile = 0)
        val plan = IptvVideoDecoderSelector().select(req(vp9, hw = false, sw = true, ffmpeg = true))
        assertEquals(VideoDecoderTarget.FFMPEG, plan.target)
    }

    @Test
    fun `AUTO + VP9 + sin decoder MediaCodec HW ni SW + FFmpeg compatible -- FFMPEG (fallback)`() {
        val vp9 = video(mime = MimeTypes.VIDEO_VP9, profile = 0)
        val plan = IptvVideoDecoderSelector().select(req(vp9, hw = false, sw = false, ffmpeg = true))
        assertEquals(VideoDecoderTarget.FFMPEG, plan.target)
    }

    // --- HARDWARE ----------------------------------------------------------------------------

    @Test
    fun `HARDWARE -- siempre HW`() {
        val plan = IptvVideoDecoderSelector().select(
            req(video(), pref = VideoDecoderPreference.HARDWARE),
        )
        assertEquals(VideoDecoderTarget.MEDIACODEC_HW, plan.target)
    }

    @Test
    fun `HARDWARE -- ignora la blocklist de sesion (no hay salto silencioso a SW)`() {
        val v = video()
        val plan = IptvVideoDecoderSelector(blocklistFor(v)).select(
            req(v, hw = true, sw = true, pref = VideoDecoderPreference.HARDWARE),
        )
        assertEquals(VideoDecoderTarget.MEDIACODEC_HW, plan.target)
    }

    @Test
    fun `HARDWARE -- HW aunque las capacidades digan que no lo soporta (orden explicita)`() {
        val plan = IptvVideoDecoderSelector().select(
            req(video(), hw = false, sw = true, ffmpeg = true, pref = VideoDecoderPreference.HARDWARE),
        )
        assertEquals(VideoDecoderTarget.MEDIACODEC_HW, plan.target)
    }

    // --- SOFTWARE ---------------------------------------------------------------------------

    @Test
    fun `SOFTWARE + FFmpeg cubre el formato -- FFMPEG (c2 android va a ~7 fps)`() {
        // V-6.x: en modo SOFTWARE, FFmpeg es la ruta preferida siempre que cubra el formato.
        val plan = IptvVideoDecoderSelector().select(
            req(video(), sw = true, ffmpeg = true, pref = VideoDecoderPreference.SOFTWARE),
        )
        assertEquals(VideoDecoderTarget.FFMPEG, plan.target)
    }

    @Test
    fun `SOFTWARE + FFmpeg NO cubre + SW MediaCodec compatible -- SW`() {
        val plan = IptvVideoDecoderSelector().select(
            req(video(), sw = true, ffmpeg = false, pref = VideoDecoderPreference.SOFTWARE),
        )
        assertEquals(VideoDecoderTarget.MEDIACODEC_SW, plan.target)
    }

    @Test
    fun `SOFTWARE + ni SW ni FFmpeg + HW compatible -- HW (no se fuerza un SW que no soporta el perfil)`() {
        // 2026-10-02 (Pixel 10 Pro): HEVC Main10 4K HLG en grabación/VOD. FFmpeg no cubre 10-bit y
        // c2.android.hevc.decoder no soporta L5.1 Main10 → antes se forzaba igualmente y fallaba
        // con "Códec no compatible". Con HW compatible, se usa HW.
        val hlg4k = video(
            mime = MimeTypes.VIDEO_H265, profile = 2, level = 1024, width = 3840, height = 2160,
            bitDepth = 10, hdr = HdrType.HLG,
        )
        val plan = IptvVideoDecoderSelector().select(
            req(hlg4k, hw = true, sw = false, ffmpeg = false, pref = VideoDecoderPreference.SOFTWARE),
        )
        assertEquals(VideoDecoderTarget.MEDIACODEC_HW, plan.target)
        assertTrue(plan.reason.contains("HW"))
    }

    @Test
    fun `SOFTWARE + ningun tier compatible -- SW best-effort`() {
        val plan = IptvVideoDecoderSelector().select(
            req(video(), hw = false, sw = false, ffmpeg = false, pref = VideoDecoderPreference.SOFTWARE),
        )
        assertEquals(VideoDecoderTarget.MEDIACODEC_SW, plan.target)
    }

    @Test
    fun `SOFTWARE -- FFmpeg por delante de HW aunque HW tambien sea compatible`() {
        val plan = IptvVideoDecoderSelector().select(
            req(video(), hw = true, sw = false, ffmpeg = true, pref = VideoDecoderPreference.SOFTWARE),
        )
        assertEquals(VideoDecoderTarget.FFMPEG, plan.target)
    }

    @Test
    fun `SOFTWARE -- SW MediaCodec por delante de HW cuando SW soporta el formato`() {
        val plan = IptvVideoDecoderSelector().select(
            req(video(), hw = true, sw = true, ffmpeg = false, pref = VideoDecoderPreference.SOFTWARE),
        )
        assertEquals(VideoDecoderTarget.MEDIACODEC_SW, plan.target)
    }

    // --- Recuperación por watchdog (AUTO + session blocklist) --------------------------------

    @Test
    fun `blocklist + FFmpeg cubre -- FFMPEG con reason de watchdog`() {
        // V-6.x: tras excluir el HW, FFmpeg va antes que el SW MediaCodec de referencia.
        val v = video()
        val plan = IptvVideoDecoderSelector(blocklistFor(v)).select(req(v, hw = true, sw = true, ffmpeg = true))
        assertEquals(VideoDecoderTarget.FFMPEG, plan.target)
        assertTrue(plan.reason.contains("session watchdog excluded previous HW decoder"))
    }

    @Test
    fun `blocklist + FFmpeg NO cubre + SW MediaCodec compatible -- SW`() {
        val v = video()
        val plan = IptvVideoDecoderSelector(blocklistFor(v)).select(req(v, hw = true, sw = true, ffmpeg = false))
        assertEquals(VideoDecoderTarget.MEDIACODEC_SW, plan.target)
        assertTrue(plan.reason.contains("session watchdog excluded previous HW decoder"))
    }

    @Test
    fun `blocklist + solo FFmpeg (sin SW MediaCodec) -- FFMPEG`() {
        val v = video()
        val plan = IptvVideoDecoderSelector(blocklistFor(v)).select(req(v, hw = true, sw = false, ffmpeg = true))
        assertEquals(VideoDecoderTarget.FFMPEG, plan.target)
    }

    @Test
    fun `blocklist + ni SW ni FFmpeg -- se queda en HW (defensivo)`() {
        val v = video(mime = MimeTypes.VIDEO_H265, profile = 2, level = 1024, bitDepth = 10, hdr = HdrType.HLG)
        val plan = IptvVideoDecoderSelector(blocklistFor(v)).select(req(v, hw = true, sw = false, ffmpeg = false))
        assertEquals(VideoDecoderTarget.MEDIACODEC_HW, plan.target)
    }

    @Test
    fun `la marca de sesion no se hereda a otra resolucion ni a una sesion nueva`() {
        val blocked = video(width = 1920, height = 1080)
        val blocklist = blocklistFor(blocked)
        // mismo codec/profile pero 720p → no coincide con la clave → HW
        assertEquals(
            VideoDecoderTarget.MEDIACODEC_HW,
            IptvVideoDecoderSelector(blocklist).select(req(video(width = 1280, height = 720))).target,
        )
        // sesión nueva (sin blocklist) con el MISMO 1080p → HW (no hay regla estática)
        assertEquals(
            VideoDecoderTarget.MEDIACODEC_HW,
            IptvVideoDecoderSelector().select(req(blocked)).target,
        )
    }

    // --- HDR: sin regla automática HDR -> SW/FFmpeg -----------------------------------------

    @Test
    fun `HEVC HLG Main10 con HW compatible -- HW (no forzado a SW ni FFmpeg por ser HDR)`() {
        val hlg = video(mime = MimeTypes.VIDEO_H265, profile = 2, level = 1024, bitDepth = 10, hdr = HdrType.HLG)
        val plan = IptvVideoDecoderSelector().select(req(hlg, hw = true, sw = false, ffmpeg = false))
        assertEquals(VideoDecoderTarget.MEDIACODEC_HW, plan.target)
    }

    // --- Device-agnóstico ------------------------------------------------------------------

    @Test
    fun `KnownProblematicVideoProfiles no fuerza SW para ningun perfil (lista vacia)`() {
        listOf(
            video(),                                                  // H.264 1080p SDR
            video(width = 3840, height = 2160, fps = 60f),            // 4K60 SDR
            video(mime = MimeTypes.VIDEO_H265, profile = 2, bitDepth = 10, hdr = HdrType.HLG),
            video(mime = MimeTypes.VIDEO_H265, profile = 2, bitDepth = 10, hdr = HdrType.HDR10),
        ).forEach { v ->
            assertEquals(
                "ningún perfil debe forzar SW por regla estática",
                null,
                KnownProblematicVideoProfiles.findMatch(v),
            )
        }
    }

    @Test
    fun `la decision no depende de channelId, URL, proveedor ni Build MODEL`() {
        // Sin ninguna de esas entradas: dos "streams" con idéntico Format resuelven igual.
        val a = IptvVideoDecoderSelector().select(req(video()))
        val b = IptvVideoDecoderSelector().select(req(video()))
        assertEquals(a.target, b.target)
        assertEquals(VideoDecoderTarget.MEDIACODEC_HW, a.target)
    }

    // --- Debug harness --------------------------------------------------------------------

    @Test
    fun `FORCE_FFMPEG (debug) -- FFMPEG directo sin pasar por la politica`() {
        val plan = IptvVideoDecoderSelector().select(
            req(video(), hw = true, sw = true, ffmpeg = false, pref = VideoDecoderPreference.FORCE_FFMPEG),
        )
        assertEquals(VideoDecoderTarget.FFMPEG, plan.target)
    }
}
