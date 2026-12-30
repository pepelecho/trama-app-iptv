package com.trama.trama.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.trama.trama.data.local.entities.ChannelEntity

@Dao
interface ChannelDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(channels: List<ChannelEntity>)

    @Query("DELETE FROM channels WHERE playlistId = :playlistId")
    suspend fun deleteByPlaylist(playlistId: Long)

    /**
     * Reasigna en bloque las filas de un id de staging al id real de la playlist, sin releer ni
     * reinsertar una sola fila (promoción de importación
     * incremental).
     */
    @Query("UPDATE channels SET playlistId = :newPlaylistId WHERE playlistId = :oldPlaylistId")
    suspend fun reassignPlaylist(oldPlaylistId: Long, newPlaylistId: Long)

    @Query(
        """
        SELECT * FROM channels
        WHERE playlistId = :playlistId
        AND (categoryId IN (:categoryIds) OR groupTitle IN (:categoryIds))
        ORDER BY listOrder ASC
        LIMIT :limit OFFSET :offset
        """
    )
    suspend fun getByCategories(
        playlistId: Long,
        categoryIds: List<String>,
        limit: Int,
        offset: Int
    ): List<ChannelEntity>

    /**
     * Igual que [getByCategories] pero sin distinguir mayúsculas/minúsculas — algunos M3U traen
     * `groupTitle` con una capitalización distinta a la del nombre de categoría registrado
     * (p. ej. "DEPORTES" vs "Deportes"). Usada por la guía TV para paginar una categoría
     * concreta reproduciendo el mismo criterio de coincidencia, ya insensible a mayúsculas, que
     * usaba el emparejamiento en memoria que sustituye.
     * Consulta nueva y aditiva: no toca [getByCategories], que sigue usando el resto
     * del catálogo tal cual.
     */
    @Query(
        """
        SELECT * FROM channels
        WHERE playlistId = :playlistId
        AND (categoryId IN (:categoryIds) COLLATE NOCASE OR groupTitle IN (:categoryIds) COLLATE NOCASE)
        ORDER BY listOrder ASC
        LIMIT :limit OFFSET :offset
        """
    )
    suspend fun getByCategoriesIgnoreCase(
        playlistId: Long,
        categoryIds: List<String>,
        limit: Int,
        offset: Int
    ): List<ChannelEntity>

    @Query(
        """
        SELECT * FROM channels
        WHERE playlistId = :playlistId
        ORDER BY listOrder ASC
        LIMIT :limit OFFSET :offset
        """
    )
    suspend fun getByPlaylist(playlistId: Long, limit: Int, offset: Int): List<ChannelEntity>

    /**
     * Trama (H1, auditoría de escalado de la guía TV a catálogos grandes): paginación por CLAVE
     * (keyset/seek) en vez de `OFFSET` -- ver [getByCategoriesIgnoreCase], que usa `OFFSET` y por
     * tanto obliga a SQLite a recorrer y descartar las primeras `offset` filas del índice en cada
     * llamada, sea cual sea el tamaño del índice: con miles de canales, paginar en profundidad
     * (offset creciente) tiene coste O(offset) POR PÁGINA, es decir O(n²) en total para recorrer
     * n canales. Esta variante, en cambio, retoma exactamente donde se quedó la página anterior
     * usando `(listOrder, rowId)` (el índice ya declarado en `ChannelEntity` es
     * `("playlistId","listOrder")`; `rowId` desempata valores de `listOrder` repetidos con una
     * clave real y estable, ya que `listOrder` no es único) -- SQLite puede saltar DIRECTAMENTE
     * al punto de continuación en vez de recorrer desde el principio, así que el coste por página
     * es O(límite de página), constante sea cual sea la profundidad. `afterListOrder`/
     * `afterRowId` deben ser `Int.MIN_VALUE`/`Long.MIN_VALUE` para pedir la primera página (todo
     * valor real de `listOrder`/`rowId` es mayor). Mismo criterio de filtrado y mismo orden
     * (`listOrder ASC`, con `rowId ASC` como desempate ahora explícito) que [getByCategoriesIgnoreCase]
     * -- no cambia qué canales aparecen ni en qué orden relativo cuando `listOrder` no se repite.
     */
    @Query(
        """
        SELECT * FROM channels
        WHERE playlistId = :playlistId
        AND (categoryId IN (:categoryIds) COLLATE NOCASE OR groupTitle IN (:categoryIds) COLLATE NOCASE)
        AND (listOrder > :afterListOrder OR (listOrder = :afterListOrder AND rowId > :afterRowId))
        ORDER BY listOrder ASC, rowId ASC
        LIMIT :limit
        """
    )
    suspend fun getByCategoriesIgnoreCaseAfter(
        playlistId: Long,
        categoryIds: List<String>,
        afterListOrder: Int,
        afterRowId: Long,
        limit: Int
    ): List<ChannelEntity>

    /** Misma paginación por clave que [getByCategoriesIgnoreCaseAfter], para cuando no hay
     *  categorías por las que filtrar (equivalente por clave de [getByPlaylist]). */
    @Query(
        """
        SELECT * FROM channels
        WHERE playlistId = :playlistId
        AND (listOrder > :afterListOrder OR (listOrder = :afterListOrder AND rowId > :afterRowId))
        ORDER BY listOrder ASC, rowId ASC
        LIMIT :limit
        """
    )
    suspend fun getByPlaylistAfter(
        playlistId: Long,
        afterListOrder: Int,
        afterRowId: Long,
        limit: Int
    ): List<ChannelEntity>

    @Query("SELECT COUNT(*) FROM channels WHERE playlistId = :playlistId")
    suspend fun countByPlaylist(playlistId: Long): Int

    /**
     * Búsqueda por streamId dentro de una playlist, usando el índice
     * `("playlistId", "streamId")` ya existente -- evita el recorrido completo de la playlist
     * que hacía [PlaylistRepository.forEachCachedChannel] cuando lo único que hace falta es
     * reidentificar canales ya conocidos por su streamId (p. ej. la guía del reproductor
     * reidentificando el lote de canales visible).
     */
    @Query(
        """
        SELECT * FROM channels
        WHERE playlistId = :playlistId AND streamId IN (:streamIds)
        """
    )
    suspend fun getByPlaylistAndStreamIds(playlistId: Long, streamIds: List<String>): List<ChannelEntity>

    @Query(
        """
        SELECT DISTINCT categoryId FROM channels
        WHERE playlistId = :playlistId AND categoryId IS NOT NULL AND categoryId != ''
        ORDER BY categoryId ASC
        """
    )
    suspend fun distinctCategoryIds(playlistId: Long): List<String>

    /**
     * Claves (categoryId y groupTitle, en minúsculas) que tienen al menos un canal en la
     * playlist -- UNA consulta por playlist. Sustituye, en `TvGuideRepository.buildStructureInternal`,
     * a llamar [getByCategoriesIgnoreCase] una vez POR CATEGORÍA candidata solo para comprobar si
     * tiene canales: con cientos de categorías eran cientos de consultas seriadas (cada una un
     * posible escaneo completo de la playlist, porque `COLLATE NOCASE` sobre `categoryId` no usa
     * el índice `(playlistId, categoryId)` y `groupTitle` no tiene ninguno) -- de ahí que abrir la
     * guía con muchas categorías tardara minutos. Con esta consulta, comprobar "¿esta categoría
     * tiene canales?" es una búsqueda en memoria contra el resultado, no una ida más a Room.
     */
    @Query(
        """
        SELECT DISTINCT LOWER(categoryId) FROM channels
        WHERE playlistId = :playlistId AND categoryId IS NOT NULL AND categoryId != ''
        UNION
        SELECT DISTINCT LOWER(groupTitle) FROM channels
        WHERE playlistId = :playlistId AND groupTitle IS NOT NULL AND groupTitle != ''
        """
    )
    suspend fun distinctCategoryKeysLowercase(playlistId: Long): List<String>

    /** Resincroniza la tabla FTS4 externa (content=`channels`) con el contenido actual de `channels`. */
    @Query("INSERT INTO channels_fts(channels_fts) VALUES('rebuild')")
    suspend fun rebuildFtsIndex()

}
