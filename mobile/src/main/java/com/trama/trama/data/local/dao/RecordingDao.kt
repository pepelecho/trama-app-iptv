package com.trama.trama.data.local.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import com.trama.trama.data.local.entities.ScheduledRecordingEntity
import com.trama.trama.data.local.enums.RecordingJobStatus
import kotlinx.coroutines.flow.Flow

@Dao
interface RecordingDao {

    @Insert
    suspend fun insert(entity: ScheduledRecordingEntity): Long

    @Query("SELECT * FROM scheduled_recordings ORDER BY startAtEpochMs ASC")
    suspend fun getAll(): List<ScheduledRecordingEntity>

    @Query("DELETE FROM scheduled_recordings")
    suspend fun deleteAll()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(entities: List<ScheduledRecordingEntity>)

    @Transaction
    suspend fun replaceAll(entities: List<ScheduledRecordingEntity>) {
        deleteAll()
        if (entities.isNotEmpty()) insertAll(entities)
    }

    @Update
    suspend fun update(entity: ScheduledRecordingEntity)

    @Delete
    suspend fun delete(entity: ScheduledRecordingEntity)

    @Query("SELECT * FROM scheduled_recordings WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): ScheduledRecordingEntity?

    @Query(
        """
        SELECT * FROM scheduled_recordings
        WHERE status = :status AND enabled = 1
        ORDER BY startAtEpochMs ASC
        """
    )
    suspend fun getByStatus(status: RecordingJobStatus): List<ScheduledRecordingEntity>

    @Query(
        """
        SELECT * FROM scheduled_recordings
        WHERE status = 'SCHEDULED' AND enabled = 1 AND startAtEpochMs <= :untilMs
        ORDER BY startAtEpochMs ASC
        """
    )
    suspend fun getDueScheduled(untilMs: Long): List<ScheduledRecordingEntity>

    @Query(
        """
        SELECT * FROM scheduled_recordings
        WHERE status = 'FAILED'
           OR (
             enabled = 1
             AND (
               status IN ('SCHEDULED', 'RECORDING', 'COMPLETED')
               OR (outputPath IS NOT NULL AND outputPath != '')
             )
           )
        ORDER BY COALESCE(recordingStartedAtEpochMs, startAtEpochMs) DESC
        """
    )
    suspend fun getVisibleRecordings(): List<ScheduledRecordingEntity>

    @Query(
        """
        SELECT * FROM scheduled_recordings
        WHERE status = 'FAILED'
           OR (
             enabled = 1
             AND (
               status IN ('SCHEDULED', 'RECORDING', 'COMPLETED')
               OR (outputPath IS NOT NULL AND outputPath != '')
             )
           )
        ORDER BY COALESCE(recordingStartedAtEpochMs, startAtEpochMs) DESC
        """
    )
    fun observeVisibleRecordings(): Flow<List<ScheduledRecordingEntity>>

    @Query("DELETE FROM scheduled_recordings WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("SELECT * FROM scheduled_recordings WHERE status = 'RECORDING' LIMIT 1")
    suspend fun getActiveRecording(): ScheduledRecordingEntity?

    @Query(
        """
        SELECT * FROM scheduled_recordings
        WHERE channelId = :channelId
          AND programStartTime = :programStartTime
          AND enabled = 1
          AND status IN ('SCHEDULED', 'RECORDING')
        LIMIT 1
        """
    )
    suspend fun findActiveProgramSchedule(
        channelId: String,
        programStartTime: Long
    ): ScheduledRecordingEntity?
}
