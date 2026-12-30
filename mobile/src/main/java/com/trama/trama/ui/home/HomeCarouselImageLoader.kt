package com.trama.trama.ui.home

import android.content.Context
import android.widget.ImageView
import com.bumptech.glide.Glide
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.bumptech.glide.request.RequestOptions
import com.trama.trama.R
import com.trama.trama.core.util.ImageLoadLimits
import com.trama.trama.core.util.PerfTrace
import com.trama.trama.core.util.findFragmentActivity
import com.trama.trama.ui.home.model.HomeCarouselItem

object HomeCarouselImageLoader {

    /** Un relanzamiento de Activity (rotación) puede destruirla justo cuando el feed de Inicio
     * recicla/repinta el carrusel — Glide.with() sobre una Activity ya destruida lanza
     * IllegalArgumentException. */
    private fun canUseGlide(context: Context): Boolean {
        val activity = context.findFragmentActivity()
        return activity == null || (!activity.isDestroyed && !activity.isFinishing)
    }

    /**
     * @param matchViewSize si true, decodifica al tamaño del ImageView (Hero TV).
     * @param useLandscapeImage si true, prioriza [HomeCarouselItem.landscapeImageUrl] / [HomeCarouselItem.imageUrlForTvHero].
     */
    fun bind(
        imageView: ImageView,
        item: HomeCarouselItem,
        matchViewSize: Boolean = false,
        useLandscapeImage: Boolean = false
    ) {
        val context = imageView.context
        if (!canUseGlide(context)) return
        if (matchViewSize && (imageView.width <= 0 || imageView.height <= 0)) {
            imageView.post {
                if (imageView.isAttachedToWindow) {
                    bind(imageView, item, matchViewSize = true, useLandscapeImage = useLandscapeImage)
                }
            }
            return
        }
        val (width, height) = if (matchViewSize) {
            ImageLoadLimits.sizePreservingAspect(imageView.width, imageView.height)
        } else {
            ImageLoadLimits.carouselSizePx(context)
        }
        val primaryUrl = if (useLandscapeImage) item.imageUrlForTvHero() else item.imageUrl
        val options = RequestOptions()
            .override(width, height)
            .centerCrop()
            .diskCacheStrategy(DiskCacheStrategy.ALL)
            .placeholder(R.drawable.background_movie)
            .error(R.drawable.background_movie)

        val thumbnailUrl = item.thumbnailUrl?.takeIf { it.isNotBlank() && it != primaryUrl }
        var request = Glide.with(context)
            .load(primaryUrl)
            .apply(options)
            .listener(PerfTrace.glideListener("HERO")) // INSTRUMENTACIÓN TEMPORAL

        if (thumbnailUrl != null) {
            request = request.thumbnail(
                Glide.with(context)
                    .load(thumbnailUrl)
                    .apply(options)
            )
        }

        PerfTrace.mark("HERO_GLIDE_LOAD_REQUEST", "url=$primaryUrl") // INSTRUMENTACIÓN TEMPORAL
        request.into(imageView)
    }

    fun preload(context: Context, items: List<HomeCarouselItem>) {
        if (items.isEmpty() || !canUseGlide(context)) return
        val (width, height) = ImageLoadLimits.carouselSizePx(context)
        items.forEach { item ->
            Glide.with(context)
                .load(item.imageUrl)
                .diskCacheStrategy(DiskCacheStrategy.ALL)
                .preload(width, height)
            item.landscapeImageUrl
                ?.takeIf { it.isNotBlank() && it != item.imageUrl }
                ?.let { landscape ->
                    Glide.with(context)
                        .load(landscape)
                        .diskCacheStrategy(DiskCacheStrategy.ALL)
                        .preload(width, height)
                }
            item.thumbnailUrl?.takeIf { it.isNotBlank() && it != item.imageUrl }?.let { thumb ->
                Glide.with(context)
                    .load(thumb)
                    .diskCacheStrategy(DiskCacheStrategy.ALL)
                    .preload(width / 4, height / 4)
            }
        }
    }

    fun clear(imageView: ImageView) {
        if (!canUseGlide(imageView.context)) return
        Glide.with(imageView.context).clear(imageView)
    }
}
