package com.trama.trama.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.trama.trama.data.local.entities.VodDetailEntity

@Dao
interface VodDetailDao {

    @Query(
        """
        SELECT * FROM vod_details
        WHERE playlistId = :playlistId AND streamId = :streamId AND expiresAt > :now
        LIMIT 1
        """
    )
    suspend fun getValid(playlistId: Long, streamId: String, now: Long): VodDetailEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: VodDetailEntity)

    @Query("DELETE FROM vod_details WHERE playlistId = :playlistId")
    suspend fun deleteByPlaylist(playlistId: Long)

    @Query("DELETE FROM vod_details WHERE expiresAt <= :now")
    suspend fun deleteExpired(now: Long)
}
