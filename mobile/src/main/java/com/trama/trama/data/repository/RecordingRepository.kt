package com.trama.trama.data.repository

import com.trama.trama.data.local.dao.RecordingDao
import com.trama.trama.data.local.entities.ScheduledRecordingEntity
import com.trama.trama.data.local.enums.RecordingJobStatus
import kotlinx.coroutines.flow.Flow

class RecordingRepository(
    private val dao: RecordingDao
) {
    suspend fun insert(entity: ScheduledRecordingEntity): Long = dao.insert(entity)

    suspend fun update(entity: ScheduledRecordingEntity) = dao.update(entity)

    suspend fun delete(entity: ScheduledRecordingEntity) = dao.delete(entity)

    suspend fun getById(id: Long): ScheduledRecordingEntity? = dao.getById(id)

    suspend fun getScheduled(): List<ScheduledRecordingEntity> =
        dao.getByStatus(RecordingJobStatus.SCHEDULED)

    suspend fun getActiveRecording(): ScheduledRecordingEntity? = dao.getActiveRecording()

    suspend fun findActiveProgramSchedule(
        channelId: String,
        programStartTime: Long
    ): ScheduledRecordingEntity? = dao.findActiveProgramSchedule(channelId, programStartTime)

    suspend fun getInProgressRecordings(): List<ScheduledRecordingEntity> =
        dao.getByStatus(RecordingJobStatus.RECORDING)

    suspend fun getVisibleRecordings(): List<ScheduledRecordingEntity> = dao.getVisibleRecordings()

    fun observeVisibleRecordings(): Flow<List<ScheduledRecordingEntity>> = dao.observeVisibleRecordings()

    suspend fun deleteById(id: Long) = dao.deleteById(id)
}
