package com.trama.trama.ui.androidtv.viewholder

import android.view.LayoutInflater
import com.trama.trama.ui.common.POSTER_CORNER_RADIUS_DP
import com.trama.trama.ui.common.clipToRoundedCorners
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.trama.trama.R
import com.trama.trama.data.model.catalog.CatalogEpisode
import com.trama.trama.databinding.ItemTvEpisodeCardBinding
import com.trama.trama.ui.androidtv.navigation.TvDpadNavigation
import com.trama.trama.ui.common.adapter.PosterCardBinder

/**
 * Tarjeta de episodio en la ficha de detalle TV. Mismo lenguaje visual/D-pad que
 * [TvPosterCardViewHolder] (escala + borde al enfocar, navegación horizontal con wrap-around vía
 * [TvDpadNavigation]), pero con miniatura 16:9 y sin "más" tile ni número de ranking -- la fila de
 * episodios no pagina ni tiene "ver más".
 */
class TvEpisodeCardViewHolder(
    private val binding: ItemTvEpisodeCardBinding,
    private val onClick: (CatalogEpisode) -> Unit
) : RecyclerView.ViewHolder(binding.root) {

    private var boundEpisode: CatalogEpisode? = null

    init {
        binding.episodeFrame.clipToRoundedCorners(POSTER_CORNER_RADIUS_DP)
        binding.root.setOnFocusChangeListener { view, hasFocus ->
            val scale = if (hasFocus) FOCUS_SCALE else 1f
            view.animate().scaleX(scale).scaleY(scale).setDuration(FOCUS_ANIM_DURATION_MS).start()
            view.elevation = if (hasFocus) FOCUS_ELEVATION_PX else 0f
        }
        binding.root.setOnClickListener { boundEpisode?.let(onClick) }
        binding.root.setOnKeyListener { _, keyCode, event ->
            TvDpadNavigation.handleHorizontalRowKey(
                viewHolder = this,
                keyCode = keyCode,
                event = event,
                // → en el último episodio: quedarse en él. La vuelta al primero recicla la
                // tarjeta enfocada; el foco caía en la cabecera y la ficha subía arriba del todo.
                onEndReached = { true }
            )
        }
    }

    fun bind(episode: CatalogEpisode, progress: Float) {
        boundEpisode = episode
        binding.episodeTitle.text = buildString {
            if (episode.code.isNotBlank()) append("${episode.code}: ")
            append(episode.title)
        }
        Glide.with(binding.episodeImage.context)
            .load(episode.imageUrl)
            .error(R.drawable.movie_not_found)
            .into(binding.episodeImage)
        PosterCardBinder.bindProgress(binding.progressBarContainer, binding.progressBar, progress)
    }

    companion object {
        private const val FOCUS_SCALE = 1.05f
        private const val FOCUS_ANIM_DURATION_MS = 110L
        private const val FOCUS_ELEVATION_PX = 12f

        fun from(parent: ViewGroup, onClick: (CatalogEpisode) -> Unit): TvEpisodeCardViewHolder {
            val inflater = LayoutInflater.from(parent.context)
            val binding = ItemTvEpisodeCardBinding.inflate(inflater, parent, false)
            return TvEpisodeCardViewHolder(binding, onClick)
        }
    }
}
