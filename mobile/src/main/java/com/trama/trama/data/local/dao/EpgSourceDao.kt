package com.trama.trama.data.local.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import com.trama.trama.data.local.entities.EpgSourceEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface EpgSourceDao {

    @Query("SELECT * FROM epg_sources WHERE playlistId = :playlistId ORDER BY position ASC")
    fun getByPlaylistFlow(playlistId: Long): Flow<List<EpgSourceEntity>>

    @Query("SELECT * FROM epg_sources ORDER BY playlistId ASC, position ASC")
    suspend fun getAll(): List<EpgSourceEntity>

    @Query("DELETE FROM epg_sources")
    suspend fun deleteAll()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(sources: List<EpgSourceEntity>)

    @Transaction
    suspend fun replaceAll(sources: List<EpgSourceEntity>) {
        deleteAll()
        if (sources.isNotEmpty()) insertAll(sources)
    }

    @Query("SELECT * FROM epg_sources WHERE playlistId = :playlistId ORDER BY position ASC")
    suspend fun getByPlaylist(playlistId: Long): List<EpgSourceEntity>

    @Query("SELECT * FROM epg_sources WHERE id = :id")
    suspend fun getById(id: Long): EpgSourceEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(source: EpgSourceEntity): Long

    @Update
    suspend fun update(source: EpgSourceEntity)

    @Delete
    suspend fun delete(source: EpgSourceEntity)

    /** Usado al eliminar una playlist: sin esto quedaban fuentes EPG huérfanas apuntando a un
     * id que ya no existe en `playlists` (`playlistId` se guarda por valor, no por FK). */
    @Query("DELETE FROM epg_sources WHERE playlistId = :playlistId")
    suspend fun deleteByPlaylist(playlistId: Long)

    @Update
    suspend fun updateAll(sources: List<EpgSourceEntity>)

    @Query("SELECT COUNT(*) FROM epg_sources WHERE playlistId = :playlistId")
    suspend fun countByPlaylist(playlistId: Long): Int
}
