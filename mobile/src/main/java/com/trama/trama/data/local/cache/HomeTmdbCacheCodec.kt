package com.trama.trama.data.local.cache

import com.trama.trama.data.model.catalog.CatalogKind
import com.trama.trama.data.model.tmdb.TmdbFeedResponse
import com.trama.trama.data.model.tmdb.TmdbMovie
import com.trama.trama.data.model.tmdb.TmdbTvShow
import com.trama.trama.data.repository.HomeTmdbContent
import com.trama.trama.ui.home.model.HomePosterItem
import org.json.JSONArray
import org.json.JSONObject

internal object HomeTmdbCacheCodec {

    fun encodeFeed(feed: TmdbFeedResponse): JSONObject = JSONObject().apply {
        put("enabled", feed.enabled)
        putOpt("updated", feed.updated)
        put("movies", JSONArray().apply { feed.movies.forEach { put(encodeMovie(it)) } })
        put("tv", JSONArray().apply { feed.tv.forEach { put(encodeTvShow(it)) } })
    }

    fun decodeFeed(json: JSONObject): TmdbFeedResponse = TmdbFeedResponse.fromJson(json)

    fun encodeContent(content: HomeTmdbContent): JSONObject = JSONObject().apply {
        put("enabled", content.enabled)
        put("topMovies", encodePosterItems(content.topMovies))
        put("topSeries", encodePosterItems(content.topSeries))
    }

    fun decodeContent(json: JSONObject): HomeTmdbContent = HomeTmdbContent(
        enabled = json.optBoolean("enabled", false),
        topMovies = decodePosterItems(json.optJSONArray("topMovies")),
        topSeries = decodePosterItems(json.optJSONArray("topSeries"))
    )

    private fun encodePosterItems(items: List<HomePosterItem>): JSONArray =
        JSONArray().apply { items.forEach { put(encodePosterItem(it)) } }

    private fun decodePosterItems(array: JSONArray?): List<HomePosterItem> {
        if (array == null) return emptyList()
        return buildList(array.length()) {
            for (i in 0 until array.length()) {
                add(decodePosterItem(array.getJSONObject(i)))
            }
        }
    }

    private fun encodePosterItem(item: HomePosterItem): JSONObject = JSONObject().apply {
        put("title", item.title)
        put("description", item.description)
        put("imageUrl", item.imageUrl)
        put("displayType", item.displayType.name)
        put("rank", item.rank)
        put("progress", item.progress.toDouble())
        putOpt("itemId", item.itemId)
        putOpt("kind", item.kind?.name)
        putOpt("playlistId", item.playlistId)
        putOpt("categoryId", item.categoryId)
        put("catalogUnavailable", item.catalogUnavailable)
    }

    private fun decodePosterItem(json: JSONObject): HomePosterItem {
        val kindName = json.optString("kind").takeIf { it.isNotBlank() }
        val kind = kindName?.let { runCatching { CatalogKind.valueOf(it) }.getOrNull() }
        val displayTypeName = json.optString("displayType", HomePosterItem.DisplayType.RANKED.name)
        val displayType = runCatching {
            HomePosterItem.DisplayType.valueOf(displayTypeName)
        }.getOrDefault(HomePosterItem.DisplayType.RANKED)

        return HomePosterItem(
            title = json.optString("title"),
            description = json.optString("description"),
            imageUrl = json.optString("imageUrl"),
            displayType = displayType,
            rank = json.optInt("rank"),
            progress = json.optDouble("progress", 0.0).toFloat(),
            itemId = json.optString("itemId").takeIf { it.isNotBlank() },
            kind = kind,
            playlistId = json.optLong("playlistId").takeIf { it > 0L },
            categoryId = json.optString("categoryId").takeIf { it.isNotBlank() },
            catalogUnavailable = json.optBoolean("catalogUnavailable", false)
        )
    }

    private fun encodeMovie(movie: TmdbMovie): JSONObject = JSONObject().apply {
        put("id", movie.id)
        put("title", movie.title)
        put("original_title", movie.originalTitle)
        put("overview", movie.overview)
        putOpt("poster_path", movie.posterPath)
        put("popularity", movie.popularity)
        movie.releaseYear?.let { put("release_date", "$it-01-01") }
    }

    private fun encodeTvShow(show: TmdbTvShow): JSONObject = JSONObject().apply {
        put("id", show.id)
        put("name", show.name)
        put("original_name", show.originalName)
        put("overview", show.overview)
        putOpt("poster_path", show.posterPath)
        put("popularity", show.popularity)
        show.firstAirYear?.let { put("first_air_date", "$it-01-01") }
    }
}
