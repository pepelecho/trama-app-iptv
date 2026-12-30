package com.trama.trama.player.iptv

import android.annotation.SuppressLint
import androidx.annotation.OptIn
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import java.nio.ByteBuffer

/**
 * SUB-2 — **Audio delay** para Media3. Media3 1.11.0 no tiene API de retraso de audio; se implementa
 * como [AudioProcessor] PCM en la cadena de `DefaultAudioSink` (delante de silence-skip y del Sonic
 * de velocidad, que se conservan).
 *
 * Semántica idéntica a LibVLC (`libvlc_audio_set_delay`):
 *  - delay > 0 → el audio suena MÁS TARDE respecto al vídeo (se antepone silencio).
 *  - delay < 0 → el audio suena ANTES (se descartan muestras del principio).
 *  - delay = 0 → sincronía normal.
 *
 * El cambio se aplica en la siguiente muestra **sin flush ni seek**: se compara el delay objetivo
 * con el ya aplicado y se compensa la diferencia (silencio extra o descarte extra). NO toca
 * timestamps de vídeo, ni la velocidad, ni el reloj del reproductor.
 *
 * Solo actúa sobre PCM lineal (tras decodificar). Con passthrough de audio comprimido (Dolby/DTS a
 * un AVR) el `AudioProcessor` se omite — como en cualquier otro procesador PCM de Media3.
 */
@OptIn(UnstableApi::class)
internal class AudioDelayProcessor(
    private val delayUsProvider: () -> Long,
) : BaseAudioProcessor() {

    private var bytesPerFrame = 0
    private var sampleRate = 0

    private var appliedDelayUs = 0L
    private var pendingSilenceBytes = 0L
    private var pendingSkipBytes = 0L

    private val zeros = ByteArray(4096)

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (!Util.isEncodingLinearPcm(inputAudioFormat.encoding) || inputAudioFormat.bytesPerFrame <= 0) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        bytesPerFrame = inputAudioFormat.bytesPerFrame
        sampleRate = inputAudioFormat.sampleRate
        return inputAudioFormat // passthrough de formato
    }

    // Sin `super.isActive()` a propósito: la base mira el formato PENDIENTE (activo desde
    // configure()); aquí se mira el formato ya APLICADO tras el flush, que es cuando este
    // procesador puede trabajar de verdad. El formato es passthrough, así que para la cadena de
    // audio el resultado es el mismo; comportamiento verificado en dispositivo.
    @SuppressLint("MissingSuperCall")
    override fun isActive(): Boolean = inputAudioFormat != AudioProcessor.AudioFormat.NOT_SET

    override fun onFlush() {
        // Un flush (seek / cambio de stream) reinicia el pipeline: el delay se re-aplica desde cero.
        appliedDelayUs = 0L
        pendingSilenceBytes = 0L
        pendingSkipBytes = 0L
    }

    override fun onReset() {
        onFlush()
        bytesPerFrame = 0
        sampleRate = 0
    }

    private fun usToFrameAlignedBytes(us: Long): Long {
        if (sampleRate == 0 || bytesPerFrame == 0) return 0L
        val frames = Math.round(us * sampleRate / 1_000_000.0)
        return frames * bytesPerFrame
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        // 1. Reconciliar delay objetivo vs ya aplicado (incremental, sin flush).
        val target = delayUsProvider()
        if (target != appliedDelayUs) {
            val deltaBytes = usToFrameAlignedBytes(target - appliedDelayUs)
            if (deltaBytes > 0) {
                pendingSilenceBytes += deltaBytes
            } else if (deltaBytes < 0) {
                pendingSkipBytes += -deltaBytes
            }
            appliedDelayUs = target
        }

        // 2. Descartar muestras del principio (delay negativo).
        if (pendingSkipBytes > 0 && inputBuffer.hasRemaining()) {
            val want = minOf(pendingSkipBytes, inputBuffer.remaining().toLong()).toInt()
            val aligned = want - (want % bytesPerFrame)
            if (aligned > 0) {
                inputBuffer.position(inputBuffer.position() + aligned)
                pendingSkipBytes -= aligned
            }
        }

        val inputRemaining = inputBuffer.remaining()
        if (pendingSilenceBytes <= 0L && inputRemaining == 0) {
            return
        }

        // 3. Emitir [silencio pendiente] + [input]. El silencio se emite entero: el sink lo drena a
        //    tiempo real (AudioTrack pequeño), así que "N ms de silencio" suenan N ms.
        val silenceNow = pendingSilenceBytes
        val out = replaceOutputBuffer((silenceNow + inputRemaining).toInt())
        var left = silenceNow
        while (left > 0) {
            val n = minOf(left, zeros.size.toLong()).toInt()
            out.put(zeros, 0, n)
            left -= n
        }
        pendingSilenceBytes = 0L
        out.put(inputBuffer)
        out.flip()
    }
}
