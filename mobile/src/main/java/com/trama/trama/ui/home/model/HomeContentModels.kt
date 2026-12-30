package com.trama.trama.ui.home.model

import com.trama.trama.ui.catalog.model.CatalogKind
import com.trama.trama.ui.content.model.TvProgram
import org.json.JSONObject

data class HomeCarouselItem(
    val title: String,
    val description: String,
    /** Arte principal del carrusel móvil: cover / movie art (prioridad histórica). */
    val imageUrl: String,
    val thumbnailUrl: String? = null,
    /** Backdrop landscape solo para Hero TV; si es null se usa [imageUrl]. */
    val landscapeImageUrl: String? = null,
    val itemId: String? = null,
    val kind: CatalogKind = CatalogKind.MOVIES,
    val playlistId: Long? = null
) {
    fun hasValidContent(): Boolean = !itemId.isNullOrBlank() && imageUrl.isNotBlank()

    fun stableKey(): String = "${playlistId ?: 0L}:${kind.name}:${itemId.orEmpty()}"

    /**
     * URL horizontal para Hero TV.
     * Prioriza [landscapeImageUrl]; si falta, reutiliza [imageUrl] (evita quedar vacío).
     */
    fun imageUrlForTvHero(): String =
        landscapeImageUrl?.takeIf { it.isNotBlank() } ?: imageUrl

    fun encodeJson(): JSONObject = JSONObject().apply {
        put("title", title)
        put("description", description)
        put("imageUrl", imageUrl)
        putOpt("thumbnailUrl", thumbnailUrl)
        putOpt("landscapeImageUrl", landscapeImageUrl)
        putOpt("itemId", itemId)
        put("kind", kind.name)
        putOpt("playlistId", playlistId)
    }

    companion object {
        fun decodeJson(json: JSONObject): HomeCarouselItem {
            val legacyId = json.optString("itemId").takeIf { it.isNotBlank() }
                ?: json.optString("movieId").takeIf { it.isNotBlank() }
            val kindName = json.optString("kind", CatalogKind.MOVIES.name)
            val kind = runCatching { CatalogKind.valueOf(kindName) }.getOrDefault(CatalogKind.MOVIES)

            return HomeCarouselItem(
                title = json.getString("title"),
                description = json.optString("description"),
                imageUrl = json.optString("imageUrl"),
                thumbnailUrl = json.optString("thumbnailUrl").takeIf { it.isNotBlank() },
                landscapeImageUrl = json.optString("landscapeImageUrl").takeIf { it.isNotBlank() },
                itemId = legacyId,
                kind = kind,
                playlistId = json.optLong("playlistId").takeIf { it > 0L }
            )
        }
    }
}

data class HomeSliderItem(
    val title: String,
    val time: String,
    val imageUrl: String,
    val streamUrl: String? = null,
    val streamUrlAlternatives: List<String> = emptyList(),
    val userAgent: String? = null,
    val channelId: String? = null,
    val isPlaceholder: Boolean = false,
    val epgLoaded: Boolean = false,
    // `title` es el texto que muestra la propia ficha del slider: el nombre del canal si no hay
    // EPG, o el del programa en curso si lo hay (HomeLiveRepository.toSliderItem) — por diseño,
    // para esa ficha. Pero el nombre real del canal se pierde en ese caso si no se guarda aparte,
    // y PlayerChannelItem.fromHomeSlider() lo necesita para el nombre de canal del reproductor
    // (no el del programa). channelName lo conserva siempre, haya o no programa en curso.
    val channelName: String = title,
    /** Clave de ChannelOptionsStore calculada una vez en HomeLiveRepository.toSliderItem() — ver TvChannel.optionsKey. */
    val optionsKey: String = "",
    /** Ventana de programas ya resuelta (ver EpgRoomEngine.listWindowBounds) que permite a las
     * vistas de tarjeta (HomeSliderAdapter, TvChannelCardViewHolder) recalcular qué programa toca
     * "ahora" en cada tick, en vez de quedarse con el [title]/[time] horneados en el momento de la
     * carga. Vacía para placeholders y canales sin EPG. */
    val programs: List<TvProgram> = emptyList()
) {
    companion object {
        fun skeletons(count: Int): List<HomeSliderItem> = List(count) {
            HomeSliderItem(
                title = "",
                time = "",
                imageUrl = "",
                isPlaceholder = true
            )
        }
    }
}

data class HomePosterItem(
    val title: String,
    val description: String,
    val imageUrl: String,
    val displayType: DisplayType = DisplayType.STANDARD,
    val rank: Int = 0,
    val progress: Float = 0f,
    val itemId: String? = null,
    val kind: CatalogKind? = null,
    val playlistId: Long? = null,
    val categoryId: String? = null,
    val categoryName: String? = null,
    val sourceItem: com.trama.trama.data.model.catalog.CatalogItem? = null,
    val catalogUnavailable: Boolean = false,
    /** Ficha "Más" creada dentro de una sección: su pantalla acota las filas mixtas al tipo de la sección. */
    val scopedToKind: Boolean = false
) {
    enum class DisplayType {
        STANDARD,
        RANKED,
        CONTINUE_WATCHING,
        MORE
    }
}

data class HomeCatalogSection(
    val title: String,
    val categoryId: String,
    val kind: CatalogKind,
    val items: List<HomePosterItem>,
    val playlistId: Long? = null,
    val playlistName: String? = null,
    val showPlaylistLabel: Boolean = false
)

data class HomeCatalogPreview(
    val newMovies: List<HomePosterItem>,
    val newSeries: List<HomePosterItem>,
    val continueWatching: List<HomePosterItem>,
    val myList: List<HomePosterItem>
) {
    fun isEmpty(): Boolean =
        newMovies.isEmpty() &&
            newSeries.isEmpty() &&
            continueWatching.isEmpty() &&
            myList.isEmpty()
}
