package com.trama.trama.data.model.catalog

import org.json.JSONObject
import java.io.Serializable

data class CatalogItem(
    val id: String,
    val name: String,
    /**
     * Título original del proveedor, capturado al crear el item (antes de cualquier
     * enriquecido TMDB/panel que sustituye `name` para mostrarlo "bonito" en la ficha). Dos
     * versiones físicas distintas de la misma película pueden compartir el mismo `name` tras
     * enriquecerse (p. ej. "Pelicula 1 -2024" y "Pelicula 1 (2024)" ambas resueltas a "Película 1
     * (2024)") — usar `name` como clave de coincidencia en WatchHistoryRepository mezclaba stream
     * y progreso entre ambas. `identityName` no se toca al enriquecer (`copy(name = ...)` lo deja
     * intacto) y es lo que debe usarse para cualquier coincidencia por título.
     */
    val identityName: String = name,
    val cover: String?,
    val plot: String = "",
    val streamUrl: String? = null,
    val categoryId: String? = null,
    val sortKey: String = "",
    val kind: CatalogKind,
    val episodes: List<CatalogEpisode> = emptyList(),
    val number: Int = 0,
    val progress: Float = 0f,
    val genre: String? = null,
    val rating: String? = null,
    val year: String? = null,
    val director: String? = null,
    val cast: String? = null,
    val playlistId: Long? = null,
    val streamId: String? = null,
    val backdrop: String? = null,
    val containerExtension: String? = null,
    val duration: String? = null,
    val resumeSeason: Int? = null,
    val resumeEpisode: Int? = null,
    val resumeEpisodeId: String? = null,
    val resumeEpisodeTitle: String? = null,
    val resumePositionMs: Long = 0L,
    val resumeDurationMs: Long = 0L,
    val episodeProgressById: Map<String, EpisodeWatchProgress> = emptyMap()
) : Serializable {

    val isSeries: Boolean get() = kind == CatalogKind.SERIES

    fun encodeJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("identityName", identityName)
        putOpt("cover", cover)
        put("plot", plot)
        putOpt("streamUrl", streamUrl)
        putOpt("categoryId", categoryId)
        put("sortKey", sortKey)
        put("kind", kind.name)
        put("number", number)
        put("progress", progress.toDouble())
        putOpt("genre", genre)
        putOpt("rating", rating)
        putOpt("year", year)
        putOpt("director", director)
        putOpt("cast", cast)
        putOpt("playlistId", playlistId)
        putOpt("streamId", streamId)
        putOpt("backdrop", backdrop)
        putOpt("containerExtension", containerExtension)
        putOpt("duration", duration)
        putOpt("resumeSeason", resumeSeason)
        putOpt("resumeEpisode", resumeEpisode)
        putOpt("resumeEpisodeId", resumeEpisodeId)
        putOpt("resumeEpisodeTitle", resumeEpisodeTitle)
        if (resumePositionMs > 0L) put("resumePositionMs", resumePositionMs)
        if (resumeDurationMs > 0L) put("resumeDurationMs", resumeDurationMs)
        if (episodeProgressById.isNotEmpty()) {
            put(
                "episodeProgressById",
                JSONObject().apply {
                    episodeProgressById.forEach { (episodeId, progress) ->
                        put(episodeId, progress.encodeJson())
                    }
                }
            )
        }
    }

    companion object {
        fun decodeJson(json: JSONObject): CatalogItem = CatalogItem(
            id = json.getString("id"),
            name = json.getString("name"),
            identityName = json.optString("identityName").takeIf { it.isNotBlank() } ?: json.getString("name"),
            cover = json.optString("cover").takeIf { it.isNotBlank() },
            plot = json.optString("plot"),
            streamUrl = json.optString("streamUrl").takeIf { it.isNotBlank() },
            categoryId = json.optString("categoryId").takeIf { it.isNotBlank() },
            sortKey = json.optString("sortKey"),
            kind = runCatching {
                CatalogKind.valueOf(json.optString("kind", CatalogKind.MOVIES.name))
            }.getOrDefault(CatalogKind.MOVIES),
            number = json.optInt("number"),
            progress = json.optDouble("progress", 0.0).toFloat(),
            genre = json.optString("genre").takeIf { it.isNotBlank() },
            rating = json.optString("rating").takeIf { it.isNotBlank() },
            year = json.optString("year").takeIf { it.isNotBlank() },
            director = json.optString("director").takeIf { it.isNotBlank() },
            cast = json.optString("cast").takeIf { it.isNotBlank() },
            playlistId = json.optLong("playlistId").takeIf { it > 0L },
            streamId = json.optString("streamId").takeIf { it.isNotBlank() },
            backdrop = json.optString("backdrop").takeIf { it.isNotBlank() },
            containerExtension = json.optString("containerExtension").takeIf { it.isNotBlank() },
            duration = json.optString("duration").takeIf { it.isNotBlank() },
            resumeSeason = json.optInt("resumeSeason").takeIf { it > 0 },
            resumeEpisode = json.optInt("resumeEpisode").takeIf { it > 0 },
            resumeEpisodeId = json.optString("resumeEpisodeId").takeIf { it.isNotBlank() },
            resumeEpisodeTitle = json.optString("resumeEpisodeTitle").takeIf { it.isNotBlank() },
            resumePositionMs = json.optLong("resumePositionMs", 0L).coerceAtLeast(0L),
            resumeDurationMs = json.optLong("resumeDurationMs", 0L).coerceAtLeast(0L),
            episodeProgressById = decodeEpisodeProgressMap(json.optJSONObject("episodeProgressById"))
        )

        /**
         * Devuelve un [LinkedHashMap] real, NUNCA el resultado de `buildMap {}`: `CatalogItem` viaja
         * por Intent como `Serializable` (ficha de detalle), y el `MapBuilder` de Kotlin solo es
         * serializable a través de su `writeReplace()`, que R8 elimina en release al no tener quien lo
         * llame explícitamente. Sin él, `ObjectOutputStream` intenta serializar sus vistas internas
         * (`MapBuilderEntries`, no serializable) y la app se cierra con `BadParcelableException` al
         * abrir cualquier serie con progreso restaurado de la BD (historial, Mi lista, backup).
         */
        private fun decodeEpisodeProgressMap(json: JSONObject?): Map<String, EpisodeWatchProgress> {
            if (json == null) return emptyMap()
            val result = LinkedHashMap<String, EpisodeWatchProgress>()
            val keys = json.keys()
            while (keys.hasNext()) {
                val episodeId = keys.next()
                val stateJson = json.optJSONObject(episodeId) ?: continue
                result[episodeId] = EpisodeWatchProgress.decodeJson(stateJson)
            }
            return result
        }
    }
}

data class EpisodeWatchProgress(
    val progress: Float = 0f,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val completed: Boolean = false
) : Serializable {

    fun encodeJson(): JSONObject = JSONObject().apply {
        put("progress", progress.toDouble())
        if (positionMs > 0L) put("positionMs", positionMs)
        if (durationMs > 0L) put("durationMs", durationMs)
        if (completed) put("completed", true)
    }

    companion object {
        fun decodeJson(json: JSONObject): EpisodeWatchProgress = EpisodeWatchProgress(
            progress = json.optDouble("progress", 0.0).toFloat(),
            positionMs = json.optLong("positionMs", 0L).coerceAtLeast(0L),
            durationMs = json.optLong("durationMs", 0L).coerceAtLeast(0L),
            completed = json.optBoolean("completed", false)
        )
    }
}

data class CatalogEpisode(
    val id: String,
    val code: String,
    val title: String,
    val imageUrl: String?,
    val streamUrl: String?,
    val season: Int? = null,
    val episode: Int? = null,
    val containerExtension: String? = null
) : Serializable

data class CatalogCategory(
    val id: String,
    val name: String,
    val sourceId: String = id,
    val playlistId: Long? = null
) : Serializable

data class CatalogEnrichedDetails(
    val title: String,
    val genre: String? = null,
    val rating: String? = null,
    val year: String? = null,
    val duration: String? = null,
    val director: String? = null,
    val cast: String? = null,
    val plot: String? = null,
    val backdropUrl: String? = null,
    val streamUrl: String? = null,
    val episodes: List<CatalogEpisode> = emptyList(),
    val seasonCount: Int = 0,
    /** Id de vídeo de YouTube del tráiler (`youtube_trailer` del panel), ya normalizado; null
     *  si el panel no lo trae, en cuyo caso "Tráiler" busca por título. */
    val youtubeTrailer: String? = null
)
