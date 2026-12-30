package com.trama.trama.data.local.entities

import androidx.room.Entity
import androidx.room.Fts4
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "channels",
    indices = [
        Index("playlistId", "categoryId"),
        Index("playlistId", "streamId"),
        Index("playlistId", "listOrder")
    ]
)
data class ChannelEntity(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    val playlistId: Long,
    val streamId: String?,
    val name: String,
    val categoryId: String?,
    val groupTitle: String?,
    val logo: String?,
    val url: String?,
    val tvgId: String?,
    val tvgName: String?,
    val listOrder: Int = 0,
    val catchupType: String?,
    val catchupDays: String?,
    val extraJson: String? = null
)

@Entity(
    tableName = "movies",
    indices = [
        Index("playlistId", "categoryId", "added"),
        Index("playlistId", "streamId"),
        Index("nameNormalized")
    ]
)
data class MovieEntity(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    val playlistId: Long,
    val streamId: String,
    val name: String,
    val categoryId: String?,
    val cover: String?,
    val backdrop: String?,
    val plot: String?,
    val genre: String?,
    val director: String?,
    val cast: String?,
    val rating: String?,
    val year: String?,
    val duration: String?,
    val added: Long = 0,
    val listOrder: Int = 0,
    val streamUrl: String? = null,
    val containerExtension: String? = null,
    val extraJson: String? = null,
    /**
     * `CatalogTitleNormalizer.normalize(name)`, precalculado al insertar.
     * Permite localizar una película por
     * título exacto normalizado con una consulta indexada (`TmdbCatalogMatcher`) en vez de tener
     * que recorrer y materializar el catálogo entero en memoria para construir un índice.
     */
    val nameNormalized: String = ""
)

@Entity(
    tableName = "series",
    indices = [
        Index("playlistId", "categoryId", "added"),
        Index("playlistId", "seriesId"),
        Index("nameNormalized")
    ]
)
data class SeriesEntity(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    val playlistId: Long,
    val seriesId: String,
    val streamId: String?,
    val name: String,
    val categoryId: String?,
    val cover: String?,
    val backdrop: String?,
    val plot: String?,
    val genre: String?,
    val director: String?,
    val cast: String?,
    val rating: String?,
    val year: String?,
    val added: Long = 0,
    val listOrder: Int = 0,
    val extraJson: String? = null,
    /** Ver [MovieEntity.nameNormalized]. */
    val nameNormalized: String = ""
)

@Entity(
    tableName = "episodes",
    indices = [
        Index("playlistId", "seriesId", "season", "episode"),
        Index("playlistId", "streamId")
    ]
)
data class EpisodeEntity(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    val playlistId: Long,
    val seriesId: String,
    val streamId: String?,
    val name: String,
    val season: Int?,
    val episode: Int?,
    val title: String?,
    val cover: String?,
    val url: String?,
    val listOrder: Int = 0
)

@Fts4(contentEntity = MovieEntity::class)
@Entity(tableName = "movies_fts")
data class MovieFtsEntity(
    val name: String,
    val plot: String?,
    val genre: String?,
    val director: String?,
    val cast: String?
)

@Fts4(contentEntity = SeriesEntity::class)
@Entity(tableName = "series_fts")
data class SeriesFtsEntity(
    val name: String,
    val plot: String?,
    val genre: String?,
    val director: String?,
    val cast: String?
)

@Fts4(contentEntity = ChannelEntity::class)
@Entity(tableName = "channels_fts")
data class ChannelFtsEntity(
    val name: String,
    val tvgName: String?,
    val tvgId: String?
)
