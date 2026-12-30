package com.trama.trama.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.trama.trama.data.local.entities.MovieEntity

@Dao
interface MovieDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(movies: List<MovieEntity>)

    @Query("DELETE FROM movies WHERE playlistId = :playlistId")
    suspend fun deleteByPlaylist(playlistId: Long)

    /** Ver [com.trama.trama.data.local.dao.ChannelDao.reassignPlaylist]. */
    @Query("UPDATE movies SET playlistId = :newPlaylistId WHERE playlistId = :oldPlaylistId")
    suspend fun reassignPlaylist(oldPlaylistId: Long, newPlaylistId: Long)

    @Query(
        """
        SELECT * FROM movies
        WHERE playlistId = :playlistId
        ORDER BY added DESC, listOrder ASC
        LIMIT :limit OFFSET :offset
        """
    )
    suspend fun getByPlaylist(playlistId: Long, limit: Int, offset: Int): List<MovieEntity>

    @Query(
        """
        SELECT * FROM movies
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
    ): List<MovieEntity>

    @Query(
        """
        SELECT * FROM movies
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
    ): List<MovieEntity>

    @Query(
        """
        SELECT * FROM movies
        WHERE playlistId IN (:playlistIds)
        ORDER BY added DESC
        LIMIT :limit
        """
    )
    suspend fun getNovedades(playlistIds: List<Long>, limit: Int): List<MovieEntity>

    @Query(
        """
        SELECT * FROM movies
        WHERE playlistId = :playlistId AND (streamId = :id OR name = :id)
        LIMIT 1
        """
    )
    suspend fun findById(playlistId: Long, id: String): MovieEntity?

    /**
     * Localiza películas por título exacto normalizado (`TmdbCatalogMatcher`)
     * — consulta indexada, sin necesidad de
     * recorrer y materializar el catálogo entero en memoria para construir un índice de títulos.
     */
    @Query(
        """
        SELECT * FROM movies
        WHERE playlistId IN (:playlistIds) AND nameNormalized = :nameNormalized
        """
    )
    suspend fun findByNormalizedName(playlistIds: List<Long>, nameNormalized: String): List<MovieEntity>

    @Query("SELECT COUNT(*) FROM movies WHERE playlistId = :playlistId")
    suspend fun countByPlaylist(playlistId: Long): Int

    /**
     * Diagnóstico temporal (bug de reproducción cruzada entre dos fichas con streamId
     * repetido): filas cuyo streamId comparten valor con al menos otra de la misma playlist.
     * `id`/`streamId` son la clave con la que la app resuelve "qué película abrir" — si el
     * import deja dos filas con el mismo streamId, ambas fichas acaban abriendo la misma.
     */
    @Query(
        """
        SELECT * FROM movies
        WHERE playlistId = :playlistId AND streamId IN (
            SELECT streamId FROM movies WHERE playlistId = :playlistId GROUP BY streamId HAVING COUNT(*) > 1
        )
        """
    )
    suspend fun findDuplicateStreamIds(playlistId: Long): List<MovieEntity>

    @Query(
        """
        SELECT DISTINCT categoryId FROM movies
        WHERE playlistId = :playlistId AND categoryId IS NOT NULL AND categoryId != ''
        ORDER BY categoryId ASC
        """
    )
    suspend fun distinctCategoryIds(playlistId: Long): List<String>

    /** Resincroniza la tabla FTS4 externa (content=`movies`) con el contenido actual de `movies`. */
    @Query("INSERT INTO movies_fts(movies_fts) VALUES('rebuild')")
    suspend fun rebuildFtsIndex()

    @Query(
        """
        SELECT m.* FROM movies m
        JOIN movies_fts fts ON m.rowId = fts.rowid
        WHERE m.playlistId IN (:playlistIds)
        AND movies_fts MATCH :query
        ORDER BY m.added DESC
        LIMIT :limit
        """
    )
    suspend fun searchFts(playlistIds: List<Long>, query: String, limit: Int): List<MovieEntity>

    /**
     * Búsqueda por título SIN tildes: `nameNormalized` ya está sin diacríticos y en minúsculas
     * (`CatalogTitleNormalizer`), a diferencia del índice FTS4, que guarda el texto original (con
     * tildes) y por eso no casa con una consulta normalizada ("pelicula" no encuentra "película").
     * `pattern` es un LIKE ya construido (`%palabra%palabra%`).
     */
    @Query(
        """
        SELECT * FROM movies
        WHERE playlistId IN (:playlistIds) AND nameNormalized LIKE :pattern
        ORDER BY added DESC
        LIMIT :limit
        """
    )
    suspend fun searchByNormalizedName(playlistIds: List<Long>, pattern: String, limit: Int): List<MovieEntity>

    @Query(
        """
        SELECT * FROM movies
        WHERE playlistId = :playlistId AND categoryId = :categoryId AND streamId != :excludeId
        AND genre IS NOT NULL AND genre != ''
        ORDER BY added DESC
        LIMIT :limit
        """
    )
    suspend fun findSimilarByCategory(
        playlistId: Long,
        categoryId: String,
        excludeId: String,
        limit: Int
    ): List<MovieEntity>
}
