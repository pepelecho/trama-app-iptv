package com.trama.trama.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.trama.trama.data.local.entities.SeriesEntity

@Dao
interface SeriesDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(series: List<SeriesEntity>)

    @Query("DELETE FROM series WHERE playlistId = :playlistId")
    suspend fun deleteByPlaylist(playlistId: Long)

    /** Ver [com.trama.trama.data.local.dao.ChannelDao.reassignPlaylist]. */
    @Query("UPDATE series SET playlistId = :newPlaylistId WHERE playlistId = :oldPlaylistId")
    suspend fun reassignPlaylist(oldPlaylistId: Long, newPlaylistId: Long)

    @Query(
        """
        SELECT * FROM series
        WHERE playlistId = :playlistId
        ORDER BY added DESC, listOrder ASC
        LIMIT :limit OFFSET :offset
        """
    )
    suspend fun getByPlaylist(playlistId: Long, limit: Int, offset: Int): List<SeriesEntity>

    @Query(
        """
        SELECT * FROM series
        WHERE playlistId = :playlistId AND categoryId = :categoryId
        ORDER BY added DESC, listOrder ASC
        LIMIT :limit OFFSET :offset
        """
    )
    suspend fun getByCategory(
        playlistId: Long,
        categoryId: String,
        limit: Int,
        offset: Int
    ): List<SeriesEntity>

    @Query(
        """
        SELECT * FROM series
        WHERE playlistId = :playlistId AND categoryId IN (:categoryIds)
        ORDER BY added DESC, listOrder ASC
        LIMIT :limit OFFSET :offset
        """
    )
    suspend fun getByCategories(
        playlistId: Long,
        categoryIds: List<String>,
        limit: Int,
        offset: Int
    ): List<SeriesEntity>

    @Query(
        """
        SELECT * FROM series
        WHERE playlistId IN (:playlistIds)
        ORDER BY added DESC
        LIMIT :limit
        """
    )
    suspend fun getNovedades(playlistIds: List<Long>, limit: Int): List<SeriesEntity>

    @Query(
        """
        SELECT * FROM series
        WHERE playlistId = :playlistId
        AND (seriesId = :id OR streamId = :id OR name = :id)
        LIMIT 1
        """
    )
    suspend fun findById(playlistId: Long, id: String): SeriesEntity?

    @Query(
        """
        SELECT * FROM series
        WHERE playlistId = :playlistId
        AND (seriesId = :seriesId OR streamId = :seriesId OR streamId = :streamId OR name = :seriesId)
        LIMIT 1
        """
    )
    suspend fun findByAnyId(playlistId: Long, seriesId: String, streamId: String?): SeriesEntity?

    /** Ver [com.trama.trama.data.local.dao.MovieDao.findByNormalizedName]. */
    @Query(
        """
        SELECT * FROM series
        WHERE playlistId IN (:playlistIds) AND nameNormalized = :nameNormalized
        """
    )
    suspend fun findByNormalizedName(playlistIds: List<Long>, nameNormalized: String): List<SeriesEntity>

    @Query("SELECT COUNT(*) FROM series WHERE playlistId = :playlistId")
    suspend fun countByPlaylist(playlistId: Long): Int

    @Query(
        """
        SELECT DISTINCT categoryId FROM series
        WHERE playlistId = :playlistId AND categoryId IS NOT NULL AND categoryId != ''
        ORDER BY categoryId ASC
        """
    )
    suspend fun distinctCategoryIds(playlistId: Long): List<String>

    /** Resincroniza la tabla FTS4 externa (content=`series`) con el contenido actual de `series`. */
    @Query("INSERT INTO series_fts(series_fts) VALUES('rebuild')")
    suspend fun rebuildFtsIndex()

    @Query(
        """
        SELECT s.* FROM series s
        JOIN series_fts fts ON s.rowId = fts.rowid
        WHERE s.playlistId IN (:playlistIds)
        AND series_fts MATCH :query
        ORDER BY s.added DESC
        LIMIT :limit
        """
    )
    suspend fun searchFts(playlistIds: List<Long>, query: String, limit: Int): List<SeriesEntity>

    /** Ver [com.trama.trama.data.local.dao.MovieDao.searchByNormalizedName]. */
    @Query(
        """
        SELECT * FROM series
        WHERE playlistId IN (:playlistIds) AND nameNormalized LIKE :pattern
        ORDER BY added DESC
        LIMIT :limit
        """
    )
    suspend fun searchByNormalizedName(playlistIds: List<Long>, pattern: String, limit: Int): List<SeriesEntity>

    @Query(
        """
        SELECT * FROM series
        WHERE playlistId = :playlistId AND categoryId = :categoryId AND seriesId != :excludeId
        ORDER BY added DESC
        LIMIT :limit
        """
    )
    suspend fun findSimilarByCategory(
        playlistId: Long,
        categoryId: String,
        excludeId: String,
        limit: Int
    ): List<SeriesEntity>
}
