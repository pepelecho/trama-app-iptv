package com.trama.trama.ui.content.adapter

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.trama.trama.R
import com.trama.trama.data.repository.WatchHistoryRepository
import com.trama.trama.ui.common.adapter.PosterCardBinder
import com.trama.trama.ui.content.model.MovieGridItem

class MovieGridAdapter(
    private val movies: List<MovieGridItem>,
    private val onRemoveMovie: ((MovieGridItem) -> Unit)? = null,
    private val onItemClick: ((MovieGridItem) -> Unit)? = null,
    private val watchHistoryRepository: WatchHistoryRepository? = null
) : RecyclerView.Adapter<MovieGridAdapter.MovieViewHolder>() {

    class MovieViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val title: TextView = itemView.findViewById(R.id.movie_title)
        val image: ImageView = itemView.findViewById(R.id.movie_image)
        val number: TextView = itemView.findViewById(R.id.movie_number)
        val progressBarContainer: View = itemView.findViewById(R.id.progress_bar_container)
        val progressBar: View = itemView.findViewById(R.id.progress_bar)
        val btnRemoveMovie: ImageButton = itemView.findViewById(R.id.btnRemoveMovie)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): MovieViewHolder {
        val itemView = LayoutInflater.from(parent.context)
            .inflate(R.layout.movie_item, parent, false)
        return MovieViewHolder(itemView)
    }

    override fun onBindViewHolder(holder: MovieViewHolder, position: Int) {
        val movie = movies[position]
        // Si hay repositorio, su respuesta manda tal cual (incluido 0f cuando se acaba de borrar
        // del historial) — no se cae a WatchHistoryRepository.displayProgress(item) en ese caso,
        // porque ese cálculo usa los campos de reanudación embebidos en `item`, que pueden seguir
        // siendo los de antes de borrar si `sourceItem` no se ha vuelto a cargar.
        val progress = movie.sourceItem?.let { item ->
            watchHistoryRepository?.playbackProgressFor(item)
                ?: WatchHistoryRepository.displayProgress(item)
        } ?: movie.progress
        PosterCardBinder.bind(
            holder.title,
            holder.image,
            holder.number,
            holder.progressBarContainer,
            holder.progressBar,
            PosterCardBinder.PosterData(
                title = movie.title,
                imageUrl = movie.imageUrl,
                rank = movie.number,
                progress = progress
            )
        )
        holder.btnRemoveMovie.visibility = if (onRemoveMovie != null) View.VISIBLE else View.GONE
        holder.btnRemoveMovie.setOnClickListener { onRemoveMovie?.invoke(movie) }
        holder.itemView.setOnClickListener { onItemClick?.invoke(movie) }
    }

    override fun getItemCount(): Int = movies.size

    override fun onViewRecycled(holder: MovieViewHolder) {
        Glide.with(holder.image.context).clear(holder.image)
        super.onViewRecycled(holder)
    }
}
