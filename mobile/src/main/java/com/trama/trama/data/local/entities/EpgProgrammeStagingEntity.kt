package com.trama.trama.data.local.entities

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Reestructuración de la guía, Etapa 1: área de preparación (staging) de la ingesta EPG (ver
 * `EpgIngestPipeline`). Mientras se parsea un XMLTV, sus programas se escriben AQUÍ en lotes
 * cortos, nunca en `epg_programmes`. Ninguna consulta de la guía lee esta tabla, así que una
 * ingesta larga no puede dejar la guía vacía ni a medias. Solo cuando el documento completo ha
 * pasado la validación se promueve a `epg_programmes` en una única transacción
 * (`EpgProgrammeStagingDao.promoteToActive`) y se vacía.
 *
 * `ingestToken` (sello del intento, ver `EpgIngestPipeline`) aísla cada ingesta: dos intentos
 * sobre la misma fuente que llegaran a solaparse (dos instancias del pipeline, o un proceso
 * anterior muerto a mitad) nunca se leen ni se borran las filas el uno al otro. El índice único
 * `(sourceId, ingestToken, channelId, startTime)` reproduce, dentro de cada intento, la
 * deduplicación de la tabla activa: un XMLTV que repite un programa se queda con la última
 * aparición, igual que hacía el upsert directo.
 *
 * Mismas columnas de datos que [EpgProgrammeEntity] para que la promoción sea un
 * `INSERT ... SELECT` puro en SQL, sin releer filas a Kotlin.
 */
@Entity(
    tableName = "epg_programmes_staging",
    indices = [Index("sourceId", "ingestToken", "channelId", "startTime", unique = true)]
)
data class EpgProgrammeStagingEntity(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    val sourceId: Long,
    val ingestToken: Long,
    val channelId: String,
    val startTime: Long,
    val endTime: Long,
    val title: String,
    val description: String?,
    val category: String?,
    val titleNormalized: String = ""
)
