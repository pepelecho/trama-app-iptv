package com.trama.trama.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.trama.trama.data.local.entities.CategoryEntity
import com.trama.trama.data.local.enums.CategoryKind

@Dao
interface CategoryDao {

    @Query(
        """
        SELECT * FROM categories
        WHERE playlistId = :playlistId AND kind = :kind
        ORDER BY sortOrder ASC, categoryName ASC
        """
    )
    suspend fun getByPlaylistAndKind(playlistId: Long, kind: CategoryKind): List<CategoryEntity>

    @Query("SELECT COUNT(*) FROM categories WHERE playlistId = :playlistId")
    suspend fun countByPlaylist(playlistId: Long): Int

    @Query("DELETE FROM categories WHERE playlistId = :playlistId")
    suspend fun deleteByPlaylist(playlistId: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(categories: List<CategoryEntity>)

    @Transaction
    suspend fun replaceForPlaylist(playlistId: Long, categories: List<CategoryEntity>) {
        deleteByPlaylist(playlistId)
        if (categories.isNotEmpty()) {
            insertAll(categories)
        }
    }
}
