package com.trama.trama.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.trama.trama.data.local.entities.EpgProgrammeStagingEntity

/**
 * Acceso a `epg_programmes_staging` (ver [EpgProgrammeStagingEntity]) y a las dos sentencias
 * del swap atómico que cruzan staging y tabla activa. Solo lo usa la ingesta
 * (`EpgIngestPipeline`); la guía nunca consulta esta tabla.
 */
@Dao
interface EpgProgrammeStagingDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(programmes: List<EpgProgrammeStagingEntity>)

    @Query("DELETE FROM epg_programmes_staging WHERE sourceId = :sourceId AND ingestToken = :ingestToken")
    suspend fun deleteIngest(sourceId: Long, ingestToken: Long)

    /** Limpieza de huérfanos de un proceso anterior que murió a mitad de ingesta. */
    @Query("DELETE FROM epg_programmes_staging")
    suspend fun deleteAll()

    @Query("SELECT COUNT(*) FROM epg_programmes_staging")
    suspend fun countAll(): Int

    @Query("SELECT COUNT(*) FROM epg_programmes_staging WHERE sourceId = :sourceId AND ingestToken = :ingestToken")
    suspend fun countIngest(sourceId: Long, ingestToken: Long): Int

    /**
     * Resumen de una ingesta calculado en SQL sobre lo que de verdad hay en staging (el
     * documento ya no existe en memoria): recuento, canales con programas y rango temporal.
     * `MIN`/`MAX` son null sin filas.
     */
    @Query(
        """
        SELECT COUNT(*) AS programmes,
               COUNT(DISTINCT channelId) AS channelsWithProgrammes,
               MIN(startTime) AS earliestStartMs,
               MAX(endTime) AS latestEndMs
        FROM epg_programmes_staging
        WHERE sourceId = :sourceId AND ingestToken = :ingestToken
        """
    )
    suspend fun summarizeIngest(sourceId: Long, ingestToken: Long): EpgStagingSummaryRow

    /** Cobertura por canal de una ingesta (lo que [deleteActiveCoveredByIngest] considera autoritativo). */
    @Query(
        """
        SELECT channelId AS channelId, MIN(startTime) AS minStartMs, MAX(endTime) AS maxEndMs
        FROM epg_programmes_staging
        WHERE sourceId = :sourceId AND ingestToken = :ingestToken
        GROUP BY channelId
        """
    )
    suspend fun coverageByChannel(sourceId: Long, ingestToken: Long): List<EpgStagingCoverageRow>

    /**
     * Sustitución por COBERTURA POR CANAL (decisión de diseño aprobada, Etapa 1): para cada
     * canal presente en la ingesta, el feed es autoritativo dentro de `[MIN(startTime),
     * MAX(endTime))` DE ESE CANAL, así que se eliminan los programas activos del mismo
     * `sourceId + channelId` que SOLAPEN ese rango (reprogramaciones y "fantasmas" que el
     * proveedor ya no envía). Fuera del rango no se toca nada, y un canal ausente del feed
     * conserva todos sus datos -- a diferencia de un `DELETE ... endTime > MIN(startTime)` de
     * toda la fuente, que destruiría el futuro de cualquier canal que el proveedor omitiera un
     * día, o los días 3-7 de todos los canales si el feed llega degradado.
     *
     * Semántica de solape semiabierta, demostrada en `EpgProgrammeStagingDaoTest`: un programa
     * que termina EXACTAMENTE en `minStart` no solapa (no se borra); uno que empieza EXACTAMENTE
     * en `maxEnd` tampoco (no se borra). La purga por retención (`endTime < corte`) es
     * independiente y va aparte.
     */
    @Query(
        """
        DELETE FROM epg_programmes
        WHERE sourceId = :sourceId AND rowId IN (
            SELECT p.rowId
            FROM epg_programmes p
            INNER JOIN (
                SELECT channelId, MIN(startTime) AS minStart, MAX(endTime) AS maxEnd
                FROM epg_programmes_staging
                WHERE sourceId = :sourceId AND ingestToken = :ingestToken
                GROUP BY channelId
            ) c ON c.channelId = p.channelId
            WHERE p.sourceId = :sourceId
              AND p.endTime > c.minStart
              AND p.startTime < c.maxEnd
        )
        """
    )
    suspend fun deleteActiveCoveredByIngest(sourceId: Long, ingestToken: Long): Int

    /**
     * Promoción staging → activa en SQL puro. `OR REPLACE` se apoya en el índice único
     * `(sourceId, channelId, startTime)` de `epg_programmes`: tras [deleteActiveCoveredByIngest]
     * ya no debería quedar ningún conflicto, pero si lo hubiera (mismo inicio fuera de la
     * cobertura por un dato de borde) gana la fila nueva, igual que con el upsert anterior.
     */
    @Query(
        """
        INSERT OR REPLACE INTO epg_programmes
            (sourceId, channelId, startTime, endTime, title, description, category, titleNormalized)
        SELECT sourceId, channelId, startTime, endTime, title, description, category, titleNormalized
        FROM epg_programmes_staging
        WHERE sourceId = :sourceId AND ingestToken = :ingestToken
        """
    )
    suspend fun promoteToActive(sourceId: Long, ingestToken: Long): Long
}

/** Proyección de solo lectura de [EpgProgrammeStagingDao.summarizeIngest]. */
data class EpgStagingSummaryRow(
    val programmes: Int,
    val channelsWithProgrammes: Int,
    val earliestStartMs: Long?,
    val latestEndMs: Long?
)

/** Proyección de solo lectura de [EpgProgrammeStagingDao.coverageByChannel]. */
data class EpgStagingCoverageRow(
    val channelId: String,
    val minStartMs: Long,
    val maxEndMs: Long
)
