package com.trama.trama.ui.common.adapter

import com.trama.trama.ui.common.POSTER_CORNER_RADIUS_DP
import com.trama.trama.ui.common.clipToRoundedCorners
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import com.bumptech.glide.Glide
import com.trama.trama.R
import com.trama.trama.core.constants.UiConstants
import com.trama.trama.core.util.AdaptivePosterSizing
import com.trama.trama.core.util.ImageLoadLimits
import com.trama.trama.core.util.findFragmentActivity
import java.util.Locale

/**
 * Enlaza datos comunes en el layout de póster vertical ([R.layout.movie_item]).
 */
object PosterCardBinder {

    data class PosterData(
        val title: String,
        val imageUrl: String?,
        val imageResId: Int? = null,
        val rank: Int = 0,
        val progress: Float = 0f,
        val showMoreTile: Boolean = false,
        val showUnavailableOverlay: Boolean = false
    )

    fun bind(
        titleView: TextView,
        imageView: ImageView,
        numberView: TextView,
        progressBarContainer: View,
        progressBar: View,
        data: PosterData,
        unavailableOverlay: View? = null
    ) {
        // Un layout pendiente (p. ej. tras un relanzamiento de Activity por rotación) puede
        // ejecutarse ya con la Activity destruida — Glide.with() lanza IllegalArgumentException
        // en ese caso. Si la vista va a desaparecer de todos modos, no hace falta cargar nada.
        val canLoadImages = imageView.context.findFragmentActivity()
            ?.let { !it.isDestroyed && !it.isFinishing } ?: true

        if (data.showMoreTile) {
            titleView.text = ""
            numberView.visibility = View.GONE
            progressBarContainer.visibility = View.GONE
            unavailableOverlay?.visibility = View.GONE
            if (canLoadImages) {
                Glide.with(imageView.context).load(data.imageResId ?: R.drawable.more_1).into(imageView)
            }
            return
        }

        unavailableOverlay?.visibility = if (data.showUnavailableOverlay) View.VISIBLE else View.GONE

        titleView.text = data.title
        if (canLoadImages) {
            when {
                data.imageUrl != null -> {
                    val (cardWidthPx, cardHeightPx) = AdaptivePosterSizing.posterSizePx(imageView.context)
                    val (width, height) = ImageLoadLimits.sizePreservingAspect(cardWidthPx, cardHeightPx)
                    Glide.with(imageView.context)
                        .load(data.imageUrl)
                        .override(width, height)
                        .placeholder(R.drawable.background_movie)
                        .error(R.drawable.movie_not_found)
                        .into(imageView)
                }
                data.imageResId != null -> Glide.with(imageView.context).load(data.imageResId).into(imageView)
                // Sin carátula: antes la vista reciclada se quedaba con la imagen de la
                // tarjeta anterior (la causa del mezclado de carátulas). Ahora que esa carga
                // se cancela al reciclar (onViewRecycled -> Glide.clear()), hace falta fijar
                // aquí el marcador explícitamente o la tarjeta se queda en negro/gris.
                else -> Glide.with(imageView.context).load(R.drawable.movie_not_found).into(imageView)
            }
        }

        if (data.rank > 0) {
            numberView.visibility = View.VISIBLE
            numberView.text = String.format(Locale.ROOT, "%d", data.rank)
            progressBarContainer.visibility = View.GONE
            return
        }

        numberView.visibility = View.GONE
        if (data.progress > 0f) {
            progressBarContainer.visibility = View.VISIBLE
            applyProgressWidth(progressBarContainer, progressBar, data.progress)
        } else {
            progressBarContainer.visibility = View.GONE
        }
    }

    /**
     * Aplica el ancho de tarjeta calculado dinámicamente ([AdaptivePosterSizing]) al póster y su
     * marco/overlay/título dentro de un [R.layout.movie_item] recién inflado. Se llama una sola
     * vez por ViewHolder (en `onCreateViewHolder`), no en cada bind, así que no añade coste por
     * scroll. En cualquier móvil actual el tamaño resultante es idéntico al fijo de siempre
     * (161×226dp); solo crece en pantallas mucho más anchas (Android TV).
     */
    fun applyAdaptiveCardSize(itemView: View) {
        val (widthPx, heightPx) = AdaptivePosterSizing.posterSizePx(itemView.context)
        val frame: View = itemView.findViewById(R.id.poster_frame)
        val image: ImageView = itemView.findViewById(R.id.movie_image)
        val overlay: View = itemView.findViewById(R.id.movie_unavailable_overlay)
        val title: TextView = itemView.findViewById(R.id.movie_title)
        image.clipToRoundedCorners(POSTER_CORNER_RADIUS_DP)
        overlay.clipToRoundedCorners(POSTER_CORNER_RADIUS_DP)

        frame.layoutParams = frame.layoutParams.apply {
            width = widthPx
            height = heightPx
        }
        image.layoutParams = image.layoutParams.apply {
            width = widthPx
            height = heightPx
        }
        overlay.layoutParams = overlay.layoutParams.apply {
            width = widthPx
            height = heightPx
        }
        title.layoutParams = title.layoutParams.apply {
            width = widthPx
        }
    }

    fun bindProgress(progressBarContainer: View, progressBar: View, progress: Float) {
        if (progress > 0f) {
            progressBarContainer.visibility = View.VISIBLE
            applyProgressWidth(progressBarContainer, progressBar, progress)
        } else {
            progressBarContainer.visibility = View.GONE
        }
    }

    private fun applyProgressWidth(container: View, progressBar: View, progress: Float) {
        val clamped = progress.coerceIn(0f, 1f)
        fun setWidth(containerWidthPx: Int) {
            val params = progressBar.layoutParams
            params.width = (clamped * containerWidthPx).toInt().coerceAtLeast(1)
            progressBar.layoutParams = params
        }

        val measured = container.width
        if (measured > 0) {
            setWidth(measured)
            return
        }

        val density = container.resources.displayMetrics.density
        val fallbackWidthPx = (UiConstants.POSTER_PROGRESS_BAR_MAX_WIDTH_DP * density).toInt()
        setWidth(fallbackWidthPx)
        container.post {
            val width = container.width
            if (width > 0) setWidth(width)
        }
    }
}
