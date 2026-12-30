package com.trama.trama.recording

import android.content.Context
import androidx.core.net.toUri
import com.trama.media.FfmpegStreamProbe
import com.trama.trama.core.util.TramaLog
import com.trama.trama.data.local.entities.ScheduledRecordingEntity
import java.io.File
import kotlin.math.ceil

object RecordingDurationProbe {

    private const val TAG = "RecordingDurationProbe"

    suspend fun probeFileDurationMinutes(
        context: Context,
        playbackResolver: RecordingPlaybackResolver,
        entity: ScheduledRecordingEntity
    ): Int? {
        val localFile = localCacheFile(playbackResolver, entity) ?: return null
        val seconds = FfmpegStreamProbe.probeFileDurationSeconds(localFile) ?: return null
        val minutes = secondsToDisplayMinutes(seconds)
        val end = entity.programEndTime
        val wallClock = if (end != null) {
            RecordingDurationSanity.wallClockMinutes(entity.recordingStartedAtEpochMs ?: entity.startAtEpochMs, end)
        } else {
            null
        }
        val plausible = RecordingDurationSanity.plausibleFileMinutes(minutes, wallClock)
        TramaLog.d(TAG, "Duración archivo id=${entity.id}: ${seconds}s -> ${minutes}min (reloj=${wallClock}min, válida=${plausible != null})")
        return plausible
    }

    fun secondsToDisplayMinutes(seconds: Double): Int =
        ceil(seconds / 60.0).toInt().coerceAtLeast(1)

    private suspend fun localCacheFile(
        playbackResolver: RecordingPlaybackResolver,
        entity: ScheduledRecordingEntity
    ): File? = runCatching {
        playbackResolver.resolve(entity).getOrThrow().let { url ->
            if (!url.startsWith("file://", ignoreCase = true)) return@runCatching null
            File(url.toUri().path.orEmpty()).takeIf { it.exists() && it.length() > 0L }
        }
    }.getOrNull()
}
