package com.trama.trama.ui.androidtv.viewholder

import com.trama.trama.ui.common.extensions.clearGlideSafely
import android.content.Context
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.trama.trama.core.constants.UiConstants
import com.trama.trama.databinding.ItemTvPosterCardBinding
import com.trama.trama.ui.common.POSTER_CORNER_RADIUS_DP
import com.trama.trama.ui.common.clipToRoundedCorners
import com.trama.trama.ui.androidtv.navigation.TvDpadNavigation
import com.trama.trama.ui.common.adapter.PosterCardBinder
import com.trama.trama.ui.home.model.HomePosterItem

/**
 * Tarjeta TV reutilizable. El tamaño se calcula una sola vez (aquí, no en `bind`) — con un
 * objetivo de tarjetas visibles propio de TV (ver [computeCardSizePx]), no con
 * `AdaptivePosterSizing` de móvil: su suelo fijo de 161dp (pensado para un ancho de pantalla en
 * dp mucho mayor) resulta demasiado grande en el canvas real de un Android TV 1080p (~960dp de
 * ancho, ver notas de la Fase 3). El binding de título/imagen/número/progreso delega en
 * [PosterCardBinder.bind], compartido con móvil.
 */
class TvPosterCardViewHolder(
    private val binding: ItemTvPosterCardBinding,
    private val onClick: (HomePosterItem) -> Unit,
    private val onNavigateToTop: (() -> Boolean)? = null,
    private val onNavigateToMenu: (() -> Unit)? = null,
    enableRowDpad: Boolean = true,
    /** false = → en la última tarjeta se queda quieto (sin vuelta a la primera). Ver
     *  TvEpisodeCardViewHolder: en la ficha de detalle la vuelta hacía perder el foco. */
    private val wrapAtEnd: Boolean = true,
    /** Posición de la primera fila de contenido en la lista vertical: 1 con Hero (por defecto),
     * 0 en pantallas sin Hero (p. ej. el buscador). Ver [TvDpadNavigation.handleHorizontalRowKey]. */
    private val topRowPosition: Int = 1
) : RecyclerView.ViewHolder(binding.root) {

    private var boundItem: HomePosterItem? = null

    init {
        binding.posterFrame.clipToRoundedCorners(POSTER_CORNER_RADIUS_DP)
        val (widthPx, heightPx) = computeCardSizePx(binding.root.context)
        binding.posterFrame.layoutParams = binding.posterFrame.layoutParams.apply {
            width = widthPx
            height = heightPx
        }
        binding.posterImage.layoutParams = binding.posterImage.layoutParams.apply {
            width = widthPx
            height = heightPx
        }
        binding.posterUnavailableOverlay.layoutParams = binding.posterUnavailableOverlay.layoutParams.apply {
            width = widthPx
            height = heightPx
        }
        binding.posterTitle.layoutParams = binding.posterTitle.layoutParams.apply {
            width = widthPx
        }

        binding.root.setOnFocusChangeListener { view, hasFocus ->
            val scale = if (hasFocus) FOCUS_SCALE else 1f
            view.animate().scaleX(scale).scaleY(scale).setDuration(FOCUS_ANIM_DURATION_MS).start()
            view.elevation = if (hasFocus) FOCUS_ELEVATION_PX else 0f
        }
        binding.root.setOnClickListener { boundItem?.let(onClick) }

        if (enableRowDpad) {
            binding.root.setOnKeyListener { _, keyCode, event ->
                TvDpadNavigation.handleHorizontalRowKey(
                    viewHolder = this,
                    keyCode = keyCode,
                    event = event,
                    onNavigateToTop = onNavigateToTop,
                    onNavigateToMenu = onNavigateToMenu,
                    onEndReached = if (wrapAtEnd) null else { { true } },
                    topRowPosition = topRowPosition
                )
            }
        }
    }

    fun bind(item: HomePosterItem) {
        boundItem = item
        val isMore = item.displayType == HomePosterItem.DisplayType.MORE
        PosterCardBinder.bind(
            titleView = binding.posterTitle,
            imageView = binding.posterImage,
            numberView = binding.posterNumber,
            progressBarContainer = binding.progressBarContainer,
            progressBar = binding.progressBar,
            data = PosterCardBinder.PosterData(
                title = item.title,
                imageUrl = item.imageUrl.ifBlank { null },
                rank = item.rank,
                progress = item.progress,
                showMoreTile = isMore,
                showUnavailableOverlay = item.catalogUnavailable
            ),
            unavailableOverlay = binding.posterUnavailableOverlay
        )
    }

    /** Todas las filas de Home/Cine/Series en TV comparten el pool de su pantalla: la misma tarjeta
     * física salta de una fila a otra al reciclarse. Sin cancelar aquí la carga Glide pendiente,
     * una respuesta tardía de la fila anterior podía pintar la carátula de otro título sobre una
     * tarjeta ya reasignada — mismo patrón corregido en [PosterCardBinder]/CatalogCarouselAdapter. */
    fun clearImage() {
        boundItem = null
        binding.posterImage.clearGlideSafely()
    }

    companion object {
        private const val FOCUS_SCALE = 1.05f
        private const val FOCUS_ANIM_DURATION_MS = 110L
        private const val FOCUS_ELEVATION_PX = 12f
        private const val TV_TARGET_VISIBLE_CARDS = 6.5f
        private const val TV_MIN_CARD_WIDTH_DP = 110

        /** Ancho de tarjeta en px según el ancho real de pantalla, preservando el aspect ratio
         * 161:226 de [UiConstants] (solo se reutiliza el ratio, no el suelo fijo de 161dp). */
        private fun computeCardSizePx(context: Context): Pair<Int, Int> {
            val metrics = context.resources.displayMetrics
            val screenWidthDp = if (metrics.density > 0f) metrics.widthPixels / metrics.density else 0f
            val computedWidthDp = screenWidthDp / TV_TARGET_VISIBLE_CARDS
            val widthDp = maxOf(TV_MIN_CARD_WIDTH_DP.toFloat(), computedWidthDp)
            val heightDp = widthDp * UiConstants.POSTER_HEIGHT_DP / UiConstants.POSTER_WIDTH_DP
            return (widthDp * metrics.density).toInt() to (heightDp * metrics.density).toInt()
        }

        /** Ancho total que ocupa una tarjeta en una rejilla (póster + padding + márgenes de
         * item_tv_poster_card): para calcular cuántas columnas caben en un panel que no ocupa toda
         * la pantalla (p. ej. Mi lista, con la columna de secciones a la izquierda). */
        fun gridCellWidthPx(context: Context): Int {
            val density = context.resources.displayMetrics.density
            return computeCardSizePx(context).first + (CARD_HORIZONTAL_CHROME_DP * density).toInt()
        }

        /** 2 x (5dp padding + 4dp margen) de item_tv_poster_card. */
        private const val CARD_HORIZONTAL_CHROME_DP = 18

        fun from(
            parent: ViewGroup,
            onClick: (HomePosterItem) -> Unit,
            onNavigateToTop: (() -> Boolean)? = null,
            onNavigateToMenu: (() -> Unit)? = null,
            enableRowDpad: Boolean = true,
            wrapAtEnd: Boolean = true,
            topRowPosition: Int = 1
        ): TvPosterCardViewHolder {
            val inflater = LayoutInflater.from(parent.context)
            val binding = ItemTvPosterCardBinding.inflate(inflater, parent, false)
            return TvPosterCardViewHolder(
                binding,
                onClick,
                onNavigateToTop,
                onNavigateToMenu,
                enableRowDpad,
                wrapAtEnd,
                topRowPosition
            )
        }
    }
}
