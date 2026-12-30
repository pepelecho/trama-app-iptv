package com.trama.trama.ui.catalog.adapter

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.trama.trama.R
import com.trama.trama.ui.catalog.model.CatalogEpisode
import com.trama.trama.ui.common.adapter.PosterCardBinder

class CatalogEpisodeAdapter(
    private val onPlay: (CatalogEpisode) -> Unit,
    private val progressFor: (CatalogEpisode) -> Float = { 0f }
) : ListAdapter<CatalogEpisode, CatalogEpisodeAdapter.ViewHolder>(DiffCallback()) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_episode, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    fun refreshProgressBars() {
        if (itemCount == 0) return
        notifyItemRangeChanged(0, itemCount)
    }

    inner class ViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val imageView: ImageView = itemView.findViewById(R.id.episodeImage)
        private val titleView: TextView = itemView.findViewById(R.id.episodeTitle)
        private val progressBarContainer: View = itemView.findViewById(R.id.progress_bar_container)
        private val progressBar: View = itemView.findViewById(R.id.progress_bar)

        fun bind(episode: CatalogEpisode) {
            titleView.text = buildString {
                if (episode.code.isNotBlank()) append("${episode.code}: ")
                append(episode.title)
            }
            Glide.with(itemView.context)
                .load(episode.imageUrl)
                .error(R.drawable.movie_not_found)
                .into(imageView)

            PosterCardBinder.bindProgress(
                progressBarContainer,
                progressBar,
                progressFor(episode)
            )

            itemView.setOnClickListener {
                val url = episode.streamUrl
                if (url.isNullOrBlank()) {
                    Toast.makeText(itemView.context, R.string.catalog_no_stream_url, Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                onPlay(episode)
            }
        }
    }

    private class DiffCallback : DiffUtil.ItemCallback<CatalogEpisode>() {
        override fun areItemsTheSame(oldItem: CatalogEpisode, newItem: CatalogEpisode) =
            oldItem.id == newItem.id

        override fun areContentsTheSame(oldItem: CatalogEpisode, newItem: CatalogEpisode) =
            oldItem == newItem
    }
}
