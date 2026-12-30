package com.trama.trama.ui.content

import android.content.Context
import com.trama.trama.R
import com.trama.trama.data.local.entities.ScheduledRecordingEntity
import com.trama.trama.data.local.enums.RecordingJobStatus
import com.trama.trama.recording.RecordingDurationSanity
import com.trama.trama.ui.content.model.RecordingItem
import com.trama.trama.ui.content.model.RowPillStyle
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

object RecordingDisplayMapper {

    private fun timeFormat() = SimpleDateFormat("HH:mm", Locale.getDefault())

    fun displayStartEpochMs(entity: ScheduledRecordingEntity): Long =
        entity.recordingStartedAtEpochMs?.takeIf { entity.status != RecordingJobStatus.SCHEDULED }
            ?: entity.startAtEpochMs

    fun toRecordingItem(
        context: Context,
        entity: ScheduledRecordingEntity,
        fileDurationMinutes: Int? = entity.recordedDurationMinutes
    ): RecordingItem {
        val recordingStart = displayStartEpochMs(entity)
        val durationMinutes = displayDurationMinutes(entity, fileDurationMinutes)
        val recordingEnd = recordingStart + TimeUnit.MINUTES.toMillis(durationMinutes.toLong())

        val startLabel = "${timeFormat().format(Date(recordingStart))}h"
        val endLabel = "${timeFormat().format(Date(recordingEnd))}h"

        // El estado va en la pastilla (con su color); la fecha ya la da el carril de días.
        val hora = "$startLabel - $endLabel · $durationMinutes min · ${entity.channelName}"

        return RecordingItem(
            fecha = statusLabel(context, entity.status),
            fechaStyle = pillStyleFor(entity.status),
            titulo = entity.name,
            hora = hora,
            descripcion = buildDescription(entity),
            urlLogo = entity.channelLogoUrl.orEmpty(),
            sourceKey = recordingKey(entity.id),
            removeIconRes = R.drawable.ic_minus_fill,
            supportsPlayback = entity.status == RecordingJobStatus.COMPLETED &&
                (!entity.outputPath.isNullOrBlank() || !entity.outputUri.isNullOrBlank()),
            showStopRecording = entity.status == RecordingJobStatus.RECORDING,
            startEpochMs = recordingStart
        )
    }

    fun recordingIdFromKey(sourceKey: String?): Long? {
        if (sourceKey == null || !sourceKey.startsWith(RECORDING_KEY_PREFIX)) return null
        return sourceKey.removePrefix(RECORDING_KEY_PREFIX).toLongOrNull()
    }

    fun recordingKey(id: Long): String = "$RECORDING_KEY_PREFIX$id"

    private fun displayDurationMinutes(
        entity: ScheduledRecordingEntity,
        fileDurationMinutes: Int?
    ): Int {
        val finished = entity.status != RecordingJobStatus.RECORDING &&
            entity.status != RecordingJobStatus.SCHEDULED
        // Reloj de pared de una grabación ya terminada: sirve para descartar duraciones absurdas
        // (salto de +24 h en el TS) que ya quedaron guardadas en la base de datos.
        val end = entity.programEndTime
        val wallClock = if (finished && end != null) {
            RecordingDurationSanity.wallClockMinutes(displayStartEpochMs(entity), end)
        } else {
            null
        }
        fileDurationMinutes
            ?.let { RecordingDurationSanity.plausibleFileMinutes(it, wallClock) }
            ?.let { return it }
        if (finished && wallClock != null && wallClock > 0) return wallClock
        return entity.durationMinutes.coerceAtLeast(1)
    }

    /**
     * Duración real de la grabación a partir de inicio/fin efectivos.
     * Solo para grabaciones ya finalizadas; en curso se usa [ScheduledRecordingEntity.durationMinutes].
     */

    fun buildDescription(entity: ScheduledRecordingEntity): String {
        val parts = mutableListOf<String>()
        entity.programCategory?.trim()?.takeIf { it.isNotBlank() }?.let { parts.add(it) }
        entity.programDescription?.trim()?.takeIf { it.isNotBlank() }?.let { parts.add(it) }
        if (entity.repeatDaysMask != 0) {
            parts.add("Repetición semanal")
        }
        // Sin descripción se deja vacía: antes se rellenaba con el nombre del canal, que ya va en
        // la línea de la hora ("… · 60 min · Canal") -- salía dos veces y parecía la sinopsis.
        return parts.joinToString("\n\n")
    }

    fun pillStyleFor(status: RecordingJobStatus): RowPillStyle = when (status) {
        RecordingJobStatus.RECORDING -> RowPillStyle.RECORDING
        RecordingJobStatus.SCHEDULED -> RowPillStyle.PENDING
        RecordingJobStatus.COMPLETED -> RowPillStyle.COMPLETED
        RecordingJobStatus.CANCELLED -> RowPillStyle.NEUTRAL
        RecordingJobStatus.FAILED -> RowPillStyle.FAILED
    }

    private fun statusLabel(context: Context, status: RecordingJobStatus): String = when (status) {
        RecordingJobStatus.SCHEDULED -> context.getString(R.string.recording_status_pending)
        RecordingJobStatus.RECORDING -> context.getString(R.string.recording_status_recording)
        RecordingJobStatus.COMPLETED -> context.getString(R.string.recording_status_completed)
        RecordingJobStatus.CANCELLED -> context.getString(R.string.recording_status_cancelled)
        RecordingJobStatus.FAILED -> context.getString(R.string.recording_status_failed)
    }

    private const val RECORDING_KEY_PREFIX = "recording:"
}
