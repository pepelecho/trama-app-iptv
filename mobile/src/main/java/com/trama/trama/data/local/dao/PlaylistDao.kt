package com.trama.trama.data.local.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import com.trama.trama.data.local.entities.PlaylistEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface PlaylistDao {

    companion object {
        private const val PLAYLIST_SELECT = """
            SELECT id, name, type, enabled, position, createdAt, lastUpdate, expirationDate,
            serverUrl, username, password, outputFormat, m3uUrl, epgUrl, selectedCategories,
            includeLive, includeTv, includeVod, catchupType, catchupDurationDays, catchupOffsetSeconds,
            userAgent, logoPriority, autoUpdate, updateIntervalHours, catalogContentRevision
            FROM playlists
        """
    }

    @Query("$PLAYLIST_SELECT ORDER BY position ASC")
    fun getAllFlow(): Flow<List<PlaylistEntity>>

    @Query("$PLAYLIST_SELECT WHERE enabled = 1 ORDER BY position ASC")
    suspend fun getAllEnabled(): List<PlaylistEntity>

    @Query("$PLAYLIST_SELECT ORDER BY position ASC")
    suspend fun getAll(): List<PlaylistEntity>

    @Query("$PLAYLIST_SELECT WHERE id = :id")
    suspend fun getById(id: Long): PlaylistEntity?

    /** [excludeId] deja fuera la propia lista al editar (0 no coincide con ningún id real, ya que
     * el id es AUTOINCREMENT desde 1 -- así sirve igual para el alta de una lista nueva). */
    @Query("SELECT EXISTS(SELECT 1 FROM playlists WHERE LOWER(TRIM(name)) = LOWER(TRIM(:name)) AND id != :excludeId)")
    suspend fun existsByName(name: String, excludeId: Long): Boolean

    @Query("UPDATE playlists SET catalogContentRevision = :revision WHERE id = :id")
    suspend fun updateCatalogContentRevision(id: Long, revision: Long)

    @Query("SELECT COUNT(*) FROM playlists")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(playlist: PlaylistEntity): Long

    @Update
    suspend fun update(playlist: PlaylistEntity)

    @Update
    suspend fun updateAll(playlists: List<PlaylistEntity>)

    @Delete
    suspend fun delete(playlist: PlaylistEntity)

    /** Borra por id una playlist "borrador" descartada antes de confirmarse (alta cancelada). */
    @Query("DELETE FROM playlists WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM playlists")
    suspend fun deleteAll()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(playlists: List<PlaylistEntity>)

    @Transaction
    suspend fun replaceAll(playlists: List<PlaylistEntity>) {
        deleteAll()
        if (playlists.isNotEmpty()) insertAll(playlists)
    }
}
