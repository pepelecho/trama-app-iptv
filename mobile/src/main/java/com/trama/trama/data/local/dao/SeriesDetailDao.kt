package com.trama.trama.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.trama.trama.data.local.entities.SeriesDetailEntity

@Dao
interface SeriesDetailDao {

    @Query(
        """
        SELECT * FROM series_details
        WHERE playlistId = :playlistId AND seriesId = :seriesId AND expiresAt > :now
        LIMIT 1
        """
    )
    suspend fun getValid(playlistId: Long, seriesId: String, now: Long): SeriesDetailEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: SeriesDetailEntity)

    @Query("DELETE FROM series_details WHERE playlistId = :playlistId")
    suspend fun deleteByPlaylist(playlistId: Long)

    @Query("DELETE FROM series_details WHERE expiresAt <= :now")
    suspend fun deleteExpired(now: Long)
}
