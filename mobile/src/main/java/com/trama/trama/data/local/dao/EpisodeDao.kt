package com.trama.trama.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.trama.trama.data.local.entities.EpisodeEntity

@Dao
interface EpisodeDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(episodes: List<EpisodeEntity>)

    @Query("DELETE FROM episodes WHERE playlistId = :playlistId")
    suspend fun deleteByPlaylist(playlistId: Long)

    /** Ver [com.trama.trama.data.local.dao.ChannelDao.reassignPlaylist]. */
    @Query("UPDATE episodes SET playlistId = :newPlaylistId WHERE playlistId = :oldPlaylistId")
    suspend fun reassignPlaylist(oldPlaylistId: Long, newPlaylistId: Long)

    @Query(
        """
        SELECT * FROM episodes
        WHERE playlistId = :playlistId AND seriesId = :seriesId
        ORDER BY season ASC, episode ASC, listOrder ASC
        """
    )
    suspend fun getBySeries(playlistId: Long, seriesId: String): List<EpisodeEntity>
}
