package com.trama.trama.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RawQuery
import com.trama.trama.data.local.entities.EpgAliasEntity
import com.trama.trama.data.local.entities.EpgChannelEntity
import com.trama.trama.data.local.entities.EpgChannelResolutionEntity
import com.trama.trama.data.local.entities.EpgProgrammeEntity

@Dao
interface EpgChannelDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(channels: List<EpgChannelEntity>)

    @Query("DELETE FROM epg_channels WHERE sourceId = :sourceId")
    suspend fun deleteBySource(sourceId: Long)

    @Query("SELECT COUNT(*) FROM epg_channels WHERE sourceId = :sourceId")
    suspend fun countBySource(sourceId: Long): Int

    @Query("SELECT * FROM epg_channels WHERE sourceId = :sourceId AND channelId = :channelId LIMIT 1")
    suspend fun getBySourceAndChannel(sourceId: Long, channelId: String): EpgChannelEntity?

    @Query("SELECT * FROM epg_channels WHERE sourceId = :sourceId AND channelId IN (:channelIds)")
    suspend fun getBySourceAndChannels(sourceId: Long, channelIds: List<String>): List<EpgChannelEntity>
}

@Dao
interface EpgAliasDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(aliases: List<EpgAliasEntity>)

    @Query("DELETE FROM epg_aliases WHERE sourceId = :sourceId")
    suspend fun deleteBySource(sourceId: Long)

    @Query("SELECT COUNT(*) FROM epg_aliases WHERE sourceId = :sourceId")
    suspend fun countBySource(sourceId: Long): Int

    @Query(
        """
        SELECT channelId FROM epg_aliases
        WHERE sourceId = :sourceId AND aliasNormalized = :alias
        LIMIT 1
        """
    )
    suspend fun findChannelId(sourceId: Long, alias: String): String?

    @Query(
        """
        SELECT aliasNormalized AS aliasNormalized, channelId AS channelId
        FROM epg_aliases
        WHERE sourceId = :sourceId AND aliasNormalized IN (:aliases)
        """
    )
    suspend fun findChannelIds(sourceId: Long, aliases: List<String>): List<EpgAliasMatch>
}

data class EpgAliasMatch(
    val aliasNormalized: String,
    val channelId: String
)

@Dao
interface EpgProgrammeDao {

    /** Upsert real gracias al índice único (sourceId, channelId, startTime) de
     * [com.trama.trama.data.local.entities.EpgProgrammeEntity]: un programa ya existente se
     * actualiza (REPLACE), uno nuevo se inserta — ver EpgRoomMirror, que ya no borra la fuente
     * entera antes de esta llamada. */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(programmes: List<EpgProgrammeEntity>)

    @Query("DELETE FROM epg_programmes WHERE sourceId = :sourceId")
    suspend fun deleteBySource(sourceId: Long)

    /** Purga de retención histórica (ver EpgSourceEntity.cacheRetentionHours): borra solo lo
     * que ya superó el corte, en SQL puro sin cargar filas a Kotlin. Se usa `endTime`, no
     * `startTime` — un programa que sigue en emisión (endTime en el futuro) nunca se borra por
     * este motivo aunque ya haya empezado hace tiempo. Independiente de si el proveedor sigue
     * incluyendo el programa en su XMLTV actual. */
    @Query("DELETE FROM epg_programmes WHERE sourceId = :sourceId AND endTime < :cutoffMillis")
    suspend fun deleteExpired(sourceId: Long, cutoffMillis: Long)

    @Query("SELECT COUNT(*) FROM epg_programmes WHERE sourceId = :sourceId")
    suspend fun countBySource(sourceId: Long): Int

    /**
     * Todos los programas retenidos de un canal, sin recorte de ventana temporal (esa ventana
     * ya se aplicó al ingerir — ver EpgRoomMirror). Es la única consulta de lectura que hace
     * falta: cubre "programa actual", "programa siguiente", "rango horario", "programación
     * diaria" y la pantalla de información del canal — en este proyecto todas son la misma
     * consulta ("todos los programas de este canal"), la UI la recorta de formas distintas.
     */
    @Query(
        """
        SELECT * FROM epg_programmes
        WHERE sourceId = :sourceId AND channelId = :channelId
        ORDER BY startTime ASC
        """
    )
    suspend fun getAllForChannel(sourceId: Long, channelId: String): List<EpgProgrammeEntity>

    /**
     * Ventana de lista (ayer → pasado mañana): cubre programa actual, siguiente y la vista
     * inicial de la Guía TV. El historial completo sigue en [getAllForChannel] (catch-up /
     * ficha). Filtrar en SQL evita traer a Kotlin toda la retención del canal en cada fila.
     */
    @Query(
        """
        SELECT * FROM epg_programmes
        WHERE sourceId = :sourceId AND channelId = :channelId
        AND endTime >= :windowStartMs AND startTime < :windowEndMs
        ORDER BY startTime ASC
        """
    )
    suspend fun getInWindowForChannel(
        sourceId: Long,
        channelId: String,
        windowStartMs: Long,
        windowEndMs: Long
    ): List<EpgProgrammeEntity>

    /**
     * Trama: `startTime >= (:windowStartMs - :maxProgramDurationMs)` es un límite inferior
     * AÑADIDO sobre la consulta original -- verificado con un banco de pruebas SQLite real
     * (esquema y volumen representativos de producción) antes de tocar esto: sin él, el índice
     * `(sourceId, channelId, startTime)` puede acotar `sourceId`/`channelId`/el límite SUPERIOR
     * de `startTime`, pero no tiene forma de acotar el límite inferior (ese filtro vive en
     * `endTime >= :windowStartMs`, y `endTime` no está en este índice) -- así que sin este
     * añadido, SQLite recorre CADA canal desde su primer programa jamás retenido hasta el final
     * de la ventana, descartando fila a fila todo lo anterior. Medido: con 240 días de historial
     * retenido en los canales pedidos, la consulta pasaba de un plan con solo `startTime<?` a
     * tardar 34-39ms (mismo resultado) en vez de 0-1ms; con este límite añadido, el plan pasa a
     * `startTime>? AND startTime<?` y vuelve a tardar 0-1ms sea cual sea el historial retenido.
     * `maxProgramDurationMs` (ver [com.trama.trama.data.epg.EpgRoomEngine.MAX_PROGRAM_DURATION_MS])
     * garantiza no excluir un programa que empezó antes de la ventana pero sigue emitiéndose
     * dentro de ella.
     */
    @Query(
        """
        SELECT * FROM epg_programmes
        WHERE sourceId = :sourceId AND channelId IN (:channelIds)
        AND endTime >= :windowStartMs AND startTime < :windowEndMs
        AND startTime >= (:windowStartMs - :maxProgramDurationMs)
        ORDER BY channelId ASC, startTime ASC
        """
    )
    suspend fun getInWindowForChannels(
        sourceId: Long,
        channelIds: List<String>,
        windowStartMs: Long,
        windowEndMs: Long,
        maxProgramDurationMs: Long
    ): List<EpgProgrammeEntity>

    /**
     * DIAGNÓSTICO TEMPORAL (auditoría "Player -> IZQUIERDA -> guía"): plan de ejecución real de
     * SQLite para el mismo WHERE/ORDER BY que [getInWindowForChannels] -- confirma si usa el
     * índice ("sourceId","channelId","startTime") o si acaba escaneando la tabla entera (lo que
     * explicaría que la duración medida siga el tamaño total de la tabla y no el número de filas
     * devueltas). `@RawQuery` porque el compilador de Room no valida sentencias `EXPLAIN` (ver
     * EpgRoomEngine.upcomingProgramsForChannels para cómo se construye la query). Quitar junto
     * con el resto de esta instrumentación en cuanto se confirme la causa.
     */
    @RawQuery
    suspend fun explainQueryPlan(query: androidx.sqlite.db.SupportSQLiteQuery): List<QueryPlanRow>

    /**
     * Reestructuración de la guía, Etapa 1 (`EpgWindowEngine.availableRange`): límites REALES
     * de la programación almacenada para unas fuentes -- el único tope legítimo de la
     * navegación temporal de la guía nueva. `null` sin filas. `MIN(startTime)` recorre el
     * índice `(sourceId, startTime, endTime)`; `MAX(endTime)` el `(sourceId, endTime, ...)`.
     */
    @Query("SELECT MIN(startTime) FROM epg_programmes WHERE sourceId IN (:sourceIds)")
    suspend fun minStartTime(sourceIds: List<Long>): Long?

    @Query("SELECT MAX(endTime) FROM epg_programmes WHERE sourceId IN (:sourceIds)")
    suspend fun maxEndTime(sourceIds: List<Long>): Long?

    /**
     * Búsqueda EPG por título (`EpgRoomEngine.searchPrograms`):
     * filtro y límite en SQL, no en Kotlin.
     * `titleNormalized` (precalculado al insertar, ver `EpgProgrammeEntity`) ya está en la
     * misma forma normalizada que `normalizedQuery` — ninguno de los dos puede contener `%`/`_`
     * (`CatalogTitleNormalizer.normalize` los elimina), así que `LIKE '%'||:normalizedQuery||'%'`
     * reproduce exactamente la subcadena en cualquier posición que hacía el filtrado en Kotlin,
     * sin necesidad de escapar comodines. No se usa FTS4 a propósito: sus tokens solo igualan
     * palabras completas o su prefijo, no una subcadena arbitraria dentro de una palabra.
     * Antes de este cambio esta consulta no tenía filtro de texto ni límite: con varios
     * millones de registros EPG retenidos, cada búsqueda traía a Kotlin todas las filas de las
     * fuentes activas antes de filtrar — el cuello de botella real a esa escala.
     *
     * Auditoría 2026-09-18 (búsqueda de programas ~1 min), Fase 1 -- tres decisiones medidas con
     * un SQLite real (mismo esquema, 2M filas), no intuiciones:
     *  - UNA fuente por consulta y `ORDER BY endTime` (antes `sourceId IN (...)` + `ORDER BY
     *    startTime`): es exactamente el orden del índice `(sourceId, endTime, titleNormalized)`
     *    que SQLite ya elegía para el filtro, así que el plan deja de necesitar `USE TEMP B-TREE
     *    FOR ORDER BY` y CORTA en cuanto reúne `limit` aciertos. Antes recorría TODOS los aciertos
     *    (leyendo la fila completa, descripción incluida) para ordenarlos: 21 s con un término muy
     *    común frente a <1 ms ahora. El llamador reordena por `startTime` los pocos que devuelve.
     *  - `instr()` en vez de `LIKE '%..%'`: misma subcadena exacta (ambos lados ya normalizados a
     *    minúsculas), sin el plegado de mayúsculas de LIKE -- 3-6x más rápido en el peor caso
     *    (término sin aciertos = barrido completo del índice).
     *  - `offset`: el llamador descarta los aciertos de canales EPG que no están en las listas del
     *    usuario y, si le faltan resultados, pide el tramo siguiente (ver SearchRepository).
     */
    @Query(
        """
        SELECT p.sourceId AS sourceId,
               p.channelId AS channelId,
               COALESCE(NULLIF(c.displayName, ''), p.channelId) AS channelName,
               c.iconUrl AS channelIconUrl,
               p.title AS title,
               p.description AS description,
               p.category AS category,
               p.startTime AS startTime,
               p.endTime AS endTime
        FROM epg_programmes p
        LEFT JOIN epg_channels c ON c.sourceId = p.sourceId AND c.channelId = p.channelId
        WHERE p.sourceId = :sourceId
        AND p.endTime >= :minEndTime
        AND instr(p.titleNormalized, :normalizedQuery) > 0
        ORDER BY p.endTime ASC
        LIMIT :limit OFFSET :offset
        """
    )
    suspend fun searchByTitleInSource(
        sourceId: Long,
        minEndTime: Long,
        normalizedQuery: String,
        limit: Int,
        offset: Int
    ): List<EpgProgrammeSearchRow>
}

/** Fila de resultados de [EpgProgrammeDao.searchByTitleInSource] — proyección de solo lectura, no es una entidad persistida. */
data class EpgProgrammeSearchRow(
    val sourceId: Long,
    val channelId: String,
    val channelName: String,
    val channelIconUrl: String?,
    val title: String,
    val description: String?,
    val category: String?,
    val startTime: Long,
    val endTime: Long
)

/** Fila de `EXPLAIN QUERY PLAN` -- diagnóstico temporal, ver [EpgProgrammeDao.explainGetInWindowForChannels]. */
data class QueryPlanRow(
    val id: Int,
    val parent: Int,
    val notused: Int,
    val detail: String
)

@Dao
interface EpgChannelResolutionDao {

    @Query("SELECT * FROM epg_channel_resolutions WHERE channelKey = :channelKey")
    suspend fun getByChannelKey(channelKey: String): EpgChannelResolutionEntity?

    @Query("SELECT * FROM epg_channel_resolutions WHERE channelKey IN (:channelKeys)")
    suspend fun getByChannelKeys(channelKeys: List<String>): List<EpgChannelResolutionEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(resolutions: List<EpgChannelResolutionEntity>)

    @Query("DELETE FROM epg_channel_resolutions WHERE playlistId = :playlistId")
    suspend fun deleteByPlaylist(playlistId: Long)

    /**
     * Última revisión ya persistida por playlist -- usada para reconstruir
     * [com.trama.trama.data.epg.EpgChannelResolver]'s `playlistRevisions` en frío (reinicio de
     * la app), donde el contador en memoria vuelve a arrancar en 0 pero las filas de Room siguen
     * marcadas con la revisión que tenían antes de cerrar la app. Sin esto, la primera lectura
     * tras reabrir la app vería `indexRevision` guardado (p. ej. 7) frente a una revisión en
     * memoria en 0 -- todo `Stale`, y el matching completo se repetiría igual que si nunca se
     * hubiera resuelto nada.
     */
    @Query("SELECT playlistId, MAX(indexRevision) AS maxRevision FROM epg_channel_resolutions GROUP BY playlistId")
    suspend fun getMaxRevisionByPlaylist(): List<PlaylistRevisionRow>
}

data class PlaylistRevisionRow(
    val playlistId: Long,
    val maxRevision: Long
)
