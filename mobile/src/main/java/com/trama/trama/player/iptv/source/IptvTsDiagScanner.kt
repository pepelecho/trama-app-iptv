package com.trama.trama.player.iptv.source

/**
 * CAMBIO 5 (diagnóstico "zap_start→firstFrame", 2026-09-16): tap de **solo lectura** sobre los
 * bytes MPEG-TS que [UnboundedLengthDataSource] ya devuelve a Media3, para fechar PAT/PMT/primer
 * PES de vídeo/primer IDR con timestamps propios en la misma línea `IPTV_PERF` que el resto de la
 * cadena (`zap_start`, `first_byte`, `decoder_init`, `first_frame`...).
 *
 * A propósito NO se toca `TsExtractor` ni ninguna clase de Media3: `PatReader`/`PmtReader` son
 * privados dentro de `TsExtractor` (sin punto de extensión), y vendorizar esa clase para añadir
 * logs sería instrumentar el propio decoder de producción -- justo el riesgo que se quiere evitar.
 * Este escáner parsea su PROPIA copia de los mismos bytes de forma completamente independiente:
 * nunca modifica `buffer` ni el valor de retorno de `read()`, y cualquier excepción se traga en
 * [onBytes] -- un bug aquí solo puede perder una línea de diagnóstico, nunca afectar a la
 * reproducción real.
 *
 * Solo válido para MPEG-TS (el llamador debe comprobar el `Content-Type` antes de alimentarlo).
 */
internal class IptvTsDiagScanner {

    private var patDone = false
    private var pmtDone = false
    private var firstPesDone = false
    private var firstIdrDone = false

    private var pmtPid = -1
    private var videoPid = -1
    private var videoStreamType = -1

    // Realinea a paquetes de 188 bytes aunque read() entregue trozos que no sean múltiplos exactos.
    private val carry = ByteArray(TS_PACKET_SIZE)
    private var carryLen = 0

    fun onBytes(buffer: ByteArray, offset: Int, length: Int) {
        if (firstIdrDone) return
        try {
            scan(buffer, offset, length)
        } catch (_: Throwable) {
            // Diagnóstico best-effort: nunca debe afectar a la reproducción real.
        }
    }

    private fun scan(buffer: ByteArray, offset: Int, length: Int) {
        var pos = offset
        val end = offset + length
        while (pos < end && !firstIdrDone) {
            if (carryLen > 0) {
                val need = TS_PACKET_SIZE - carryLen
                val take = minOf(need, end - pos)
                System.arraycopy(buffer, pos, carry, carryLen, take)
                carryLen += take
                pos += take
                if (carryLen < TS_PACKET_SIZE) return
                processPacket(carry, 0)
                carryLen = 0
                continue
            }
            val remaining = end - pos
            if (remaining < TS_PACKET_SIZE) {
                System.arraycopy(buffer, pos, carry, 0, remaining)
                carryLen = remaining
                return
            }
            if (buffer[pos].toInt() and 0xFF != TS_SYNC_BYTE) {
                var sync = pos + 1
                while (sync < end && (buffer[sync].toInt() and 0xFF) != TS_SYNC_BYTE) sync++
                pos = sync
                continue
            }
            processPacket(buffer, pos)
            pos += TS_PACKET_SIZE
        }
    }

    private fun processPacket(b: ByteArray, off: Int) {
        val b1 = b[off + 1].toInt() and 0xFF
        val b2 = b[off + 2].toInt() and 0xFF
        val b3 = b[off + 3].toInt() and 0xFF
        val pusi = (b1 and 0x40) != 0
        val pid = ((b1 and 0x1F) shl 8) or b2
        val adaptationFieldControl = (b3 shr 4) and 0x03
        if (adaptationFieldControl == 2) return // solo adaptation field, sin payload
        var payloadStart = off + 4
        if (adaptationFieldControl == 3) {
            val adaptationLength = b[payloadStart].toInt() and 0xFF
            payloadStart += 1 + adaptationLength
        }
        val packetEnd = off + TS_PACKET_SIZE
        if (payloadStart >= packetEnd) return

        when {
            !patDone && pid == 0 -> parsePsi(b, payloadStart, packetEnd, pusi, isPat = true)
            patDone && !pmtDone && pmtPid >= 0 && pid == pmtPid ->
                parsePsi(b, payloadStart, packetEnd, pusi, isPat = false)
            pmtDone && videoPid >= 0 && pid == videoPid -> handleVideoPacket(b, payloadStart, packetEnd, pusi)
        }
    }

    private fun parsePsi(b: ByteArray, payloadStart: Int, packetEnd: Int, pusi: Boolean, isPat: Boolean) {
        var p = payloadStart
        if (pusi) {
            val pointerField = b[p].toInt() and 0xFF
            p += 1 + pointerField
        }
        if (p + 3 > packetEnd) return
        val tableId = b[p].toInt() and 0xFF
        if (isPat && tableId != 0x00) return
        if (!isPat && tableId != 0x02) return
        val sectionLength = ((b[p + 1].toInt() and 0x0F) shl 8) or (b[p + 2].toInt() and 0xFF)
        val sectionEnd = minOf(p + 3 + sectionLength, packetEnd)

        if (isPat) {
            var entry = p + 3 + 5 // table header(3) + transport_stream_id/version/section_number(5)
            while (entry + 4 <= sectionEnd - 4 /* CRC32 */) {
                val programNumber = ((b[entry].toInt() and 0xFF) shl 8) or (b[entry + 1].toInt() and 0xFF)
                val programPid = ((b[entry + 2].toInt() and 0x1F) shl 8) or (b[entry + 3].toInt() and 0xFF)
                if (programNumber != 0) {
                    pmtPid = programPid
                    patDone = true
                    IptvPerf.mark("pat_acquired", "pmtPid=$pmtPid")
                    return
                }
                entry += 4
            }
        } else {
            var q = p + 3 + 5 // table header(3) + program_number/version/section_number(5)
            q += 2 // PCR_PID
            if (q + 2 > sectionEnd) return
            val programInfoLength = ((b[q].toInt() and 0x0F) shl 8) or (b[q + 1].toInt() and 0xFF)
            q += 2 + programInfoLength
            while (q + 5 <= sectionEnd - 4 /* CRC32 */) {
                val streamType = b[q].toInt() and 0xFF
                val elementaryPid = ((b[q + 1].toInt() and 0x1F) shl 8) or (b[q + 2].toInt() and 0xFF)
                val esInfoLength = ((b[q + 3].toInt() and 0x0F) shl 8) or (b[q + 4].toInt() and 0xFF)
                if (videoPid < 0 && streamType in VIDEO_STREAM_TYPES) {
                    videoPid = elementaryPid
                    videoStreamType = streamType
                }
                q += 5 + esInfoLength
            }
            pmtDone = true
            IptvPerf.mark(
                "pmt_acquired",
                "videoPid=$videoPid streamType=0x${videoStreamType.toString(16)}"
            )
        }
    }

    private fun handleVideoPacket(b: ByteArray, payloadStart: Int, packetEnd: Int, pusi: Boolean) {
        if (pusi && !firstPesDone) {
            firstPesDone = true
            IptvPerf.mark("first_video_pes")
        }
        if (firstPesDone && !firstIdrDone) {
            scanForIdr(b, payloadStart, packetEnd)
        }
    }

    /** Busca un código de arranque Annex-B (00 00 01 / 00 00 00 01) seguido de una unidad NAL IDR
     *  (H.264 tipo 5, H.265 tipo 19/20) dentro de los bytes de payload de vídeo ya vistos. */
    private fun scanForIdr(b: ByteArray, start: Int, end: Int) {
        var i = start
        while (i + 3 < end) {
            val isStartCode3 = b[i].toInt() == 0 && b[i + 1].toInt() == 0 && b[i + 2].toInt() == 1
            val isStartCode4 = !isStartCode3 && i + 4 < end &&
                b[i].toInt() == 0 && b[i + 1].toInt() == 0 && b[i + 2].toInt() == 0 && b[i + 3].toInt() == 1
            if (isStartCode3 || isStartCode4) {
                val nalIndex = i + if (isStartCode3) 3 else 4
                if (nalIndex >= end) break
                val nalByte = b[nalIndex].toInt() and 0xFF
                val isH264Idr = videoStreamType == TS_STREAM_TYPE_H264 && (nalByte and 0x1F) == 5
                val h265Type = (nalByte shr 1) and 0x3F
                val isH265Idr = videoStreamType == TS_STREAM_TYPE_H265 && (h265Type == 19 || h265Type == 20)
                if (isH264Idr || isH265Idr) {
                    firstIdrDone = true
                    IptvPerf.mark("first_idr")
                    return
                }
            }
            i++
        }
    }

    private companion object {
        const val TS_PACKET_SIZE = 188
        const val TS_SYNC_BYTE = 0x47
        const val TS_STREAM_TYPE_H262 = 0x02
        const val TS_STREAM_TYPE_H264 = 0x1B
        const val TS_STREAM_TYPE_H265 = 0x24
        val VIDEO_STREAM_TYPES = setOf(TS_STREAM_TYPE_H262, TS_STREAM_TYPE_H264, TS_STREAM_TYPE_H265)
    }
}
