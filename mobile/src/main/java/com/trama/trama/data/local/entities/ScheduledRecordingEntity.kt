package com.trama.trama.data.local.entities

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.trama.trama.data.local.enums.RecordingJobStatus

@Entity(tableName = "scheduled_recordings")
data class ScheduledRecordingEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val channelId: String,
    val channelName: String,
    val streamUrl: String,
    val streamUrlAlternatives: String = "",
    val userAgent: String? = null,
    val startAtEpochMs: Long,
    val durationMinutes: Int,
    val recordedDurationMinutes: Int? = null,
    val repeatDaysMask: Int = 0,
    val enabled: Boolean = true,
    val status: RecordingJobStatus = RecordingJobStatus.SCHEDULED,
    val outputPath: String? = null,
    val outputUri: String? = null,
    val createdAtEpochMs: Long = System.currentTimeMillis(),
    val recordingStartedAtEpochMs: Long? = null,
    val programStartTime: Long? = null,
    val programEndTime: Long? = null,
    val programDescription: String? = null,
    val programCategory: String? = null,
    val channelLogoUrl: String? = null
) {
    fun alternativesList(): List<String> =
        streamUrlAlternatives
            .split(ALT_SEPARATOR)
            .map { it.trim() }
            .filter { it.isNotBlank() }

    companion object {
        const val ALT_SEPARATOR = "\u001F"

        fun encodeAlternatives(urls: List<String>): String =
            urls.map { it.trim() }.filter { it.isNotBlank() }.distinct().joinToString(ALT_SEPARATOR)
    }
}
