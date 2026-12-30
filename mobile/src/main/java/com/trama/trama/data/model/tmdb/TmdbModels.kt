package com.trama.trama.data.model.tmdb

import com.trama.trama.BuildConfig
import org.json.JSONObject

data class TmdbFeedResponse(
    val enabled: Boolean,
    val updated: String?,
    val movies: List<TmdbMovie>,
    val tv: List<TmdbTvShow>
) {
    companion object {
        fun fromJson(json: JSONObject): TmdbFeedResponse {
            val moviesArray = json.optJSONArray("movies")
            val tvArray = json.optJSONArray("tv")
            return TmdbFeedResponse(
                enabled = json.optBoolean("enabled", false),
                updated = json.optString("updated").takeIf { it.isNotBlank() },
                movies = buildList {
                    if (moviesArray != null) {
                        for (i in 0 until moviesArray.length()) {
                            add(TmdbMovie.fromJson(moviesArray.getJSONObject(i)))
                        }
                    }
                },
                tv = buildList {
                    if (tvArray != null) {
                        for (i in 0 until tvArray.length()) {
                            add(TmdbTvShow.fromJson(tvArray.getJSONObject(i)))
                        }
                    }
                }
            )
        }
    }
}

data class TmdbMovie(
    val id: Int,
    val title: String,
    val originalTitle: String,
    val overview: String,
    val posterPath: String?,
    val popularity: Double,
    val releaseYear: Int?
) {
    companion object {
        fun fromJson(json: JSONObject): TmdbMovie = TmdbMovie(
            id = json.optInt("id"),
            title = json.optString("title"),
            originalTitle = json.optString("original_title"),
            overview = json.optString("overview"),
            posterPath = json.optString("poster_path").takeIf { it.isNotBlank() },
            popularity = json.optDouble("popularity", 0.0),
            releaseYear = json.optString("release_date").takeIf { it.length >= 4 }?.substring(0, 4)?.toIntOrNull()
        )
    }
}

data class TmdbTvShow(
    val id: Int,
    val name: String,
    val originalName: String,
    val overview: String,
    val posterPath: String?,
    val popularity: Double,
    val firstAirYear: Int?
) {
    companion object {
        fun fromJson(json: JSONObject): TmdbTvShow = TmdbTvShow(
            id = json.optInt("id"),
            name = json.optString("name"),
            originalName = json.optString("original_name"),
            overview = json.optString("overview"),
            posterPath = json.optString("poster_path").takeIf { it.isNotBlank() },
            popularity = json.optDouble("popularity", 0.0),
            firstAirYear = json.optString("first_air_date").takeIf { it.length >= 4 }?.substring(0, 4)?.toIntOrNull()
        )
    }
}

object TmdbImageUrl {
    private const val POSTER_BASE = BuildConfig.TMDB_POSTER_BASE_URL

    fun poster(path: String?): String {
        if (path.isNullOrBlank()) return ""
        return POSTER_BASE + path
    }
}
