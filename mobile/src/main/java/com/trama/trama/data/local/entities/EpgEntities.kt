package com.trama.trama.data.local.entities

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "epg_channels",
    indices = [Index("sourceId"), Index("channelId")],
    primaryKeys = ["sourceId", "channelId"]
)
data class EpgChannelEntity(
    val sourceId: Long,
    val channelId: String,
    val displayName: String,
    val iconUrl: String?
)

@Entity(
    tableName = "epg_aliases",
    indices = [Index("sourceId", "aliasNormalized")]
)
data class EpgAliasEntity(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    val sourceId: Long,
    val channelId: String,
    val aliasNormalized: String
)

@Entity(
    tableName = "epg_programmes",
    indices = [
        // Única a propósito: es la clave natural de un programa (un canal no tiene dos
        // programas empezando en el mismo instante) — permite que
        // `EpgProgrammeDao.insertAll` (OnConflictStrategy.REPLACE) funcione como upsert real
        // por retención histórica, en vez de borrar y reinsertar toda la fuente en cada
        // refresco (ver EpgRoomMirror).
        Index("sourceId", "channelId", "startTime", unique = true),
        Index("sourceId", "startTime", "endTime"),
        Index("sourceId", "endTime", "titleNormalized")
    ]
)
data class EpgProgrammeEntity(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    val sourceId: Long,
    val channelId: String,
    val startTime: Long,
    val endTime: Long,
    val title: String,
    val description: String?,
    val category: String?,
    /**
     * Título normalizado (`CatalogTitleNormalizer.normalize(title)`), precalculado al insertar.
     * Permite que la búsqueda EPG filtre
     * con `LIKE`+`LIMIT` directamente en SQL en vez de traer a Kotlin todos los programas
     * retenidos de las fuentes activas (con millones de registros EPG, esa carga sin límite
     * era el cuello de botella real).
     */
    val titleNormalized: String = ""
)

/**
 * Resolución persistida canal Trama → canal EPG (ver EpgChannelResolutionStore/TvEpgService):
 * evita repetir el matching por alias en cada apertura de la guía. `channelKey` ya incluye el
 * playlistId ([com.trama.trama.core.util.ChannelKeyResolver.compositeKey]), pero se guarda
 * también como columna aparte para poder aislar/borrar por lista sin parsear el string.
 *
 * `epgSourceId`/`epgChannelId` nulos a la vez representan una resolución negativa ("se
 * comprobó y no hay EPG para este canal"), no la ausencia de fila.
 *
 * `matchInputKey`: firma de los campos que de verdad usa el matching (tvg-id/tvg-name/name,
 * ver EpgChannelMatcher.roomAliasKeys) en el momento de resolver. channelKey se basa en
 * streamId/url/name (ChannelKeyResolver.itemKey) — un canal puede reimportarse con el mismo
 * streamId pero un tvg-id distinto (proveedor corrige un dato), lo que no cambiaría channelKey
 * pero sí el resultado correcto del matching. Comparar también esta firma evita reutilizar una
 * resolución que ya no corresponde a esos datos, sin depender de indexRevision (que solo cambia
 * por reindexado EPG o config de fuentes, no por reimport de la playlist).
 */
@Entity(
    tableName = "epg_channel_resolutions",
    indices = [Index("playlistId")]
)
data class EpgChannelResolutionEntity(
    @PrimaryKey val channelKey: String,
    val playlistId: Long,
    val epgSourceId: Long?,
    val epgChannelId: String?,
    val matchInputKey: String,
    val indexRevision: Long,
    val resolvedAt: Long
)
