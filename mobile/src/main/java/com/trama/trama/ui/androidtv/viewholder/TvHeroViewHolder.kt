package com.trama.trama.ui.androidtv.viewholder

import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.core.view.isVisible
import androidx.recyclerview.widget.RecyclerView
import com.trama.trama.R
import com.trama.trama.core.util.PerfTrace
import com.trama.trama.data.model.catalog.CatalogKind
import com.trama.trama.databinding.ItemTvHeroBinding
import com.trama.trama.ui.androidtv.navigation.TvDpadNavigation
import com.trama.trama.ui.home.HomeCarouselImageLoader
import com.trama.trama.ui.home.model.HomeCarouselItem

/**
 * Hero cinematográfico. El binding de imagen delega en [HomeCarouselImageLoader] (compartido con
 * móvil); el click del botón "Ver ahora" lo resuelve quien construye este ViewHolder
 * ([com.trama.trama.ui.androidtv.adapter.TvHomeSectionAdapter]), no la propia vista.
 *
 * El foco D-pad vive en el root completo (no en la pastilla "Ver ahora") para que el
 * RecyclerView solicite pantalla al carrusel entero y no solo al botón inferior.
 */
class TvHeroViewHolder(
    private val binding: ItemTvHeroBinding,
    private val onPlayClick: (HomeCarouselItem) -> Unit,
    private val onNavigateToMenu: (() -> Unit)? = null,
    private val onAdvanceHero: (() -> Unit)? = null
) : RecyclerView.ViewHolder(binding.root) {

    private var boundItem: HomeCarouselItem? = null

    init {
        binding.root.setOnClickListener { boundItem?.let(onPlayClick) }
        binding.root.setOnFocusChangeListener { _, hasFocus ->
            binding.heroPlayButton.isActivated = hasFocus
            if (hasFocus) {
                // Garantiza el carrusel a pantalla completa aunque el foco llegue con el
                // listado parcialmente desplazado (p. ej. tras abrir/cerrar el rail).
                val position = bindingAdapterPosition
                if (position != RecyclerView.NO_POSITION) {
                    (binding.root.parent as? RecyclerView)?.scrollToPosition(position)
                }
            }
        }
        binding.root.setOnKeyListener { _, keyCode, event ->
            if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    onNavigateToMenu?.invoke()
                    true
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    onAdvanceHero?.invoke()
                    true
                }
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    val outer = binding.root.parent as? RecyclerView
                    if (outer != null) {
                        TvDpadNavigation.focusFirstCardInContentRow(outer, rowPosition = 1)
                        true
                    } else {
                        false
                    }
                }
                else -> false
            }
        }
    }

    fun bind(items: List<HomeCarouselItem>, currentIndex: Int) {
        val item = items.getOrNull(currentIndex)
        if (item == null) {
            // Sin películas/series en el catálogo (p. ej. una lista solo de TV): oculta el Hero
            // entero en vez de dejarlo vacío/con el contenido anterior. Al ser un ítem GONE dentro
            // de un RecyclerView vertical, no reserva alto -- la fila de canales, justo debajo,
            // conserva igualmente el margen superior que ya le da TvHomeRowSpacingDecoration
            // (aplica a partir de la posición 1, no a la posición 0 del Hero).
            boundItem = null
            binding.root.isVisible = false
            return
        }
        binding.root.isVisible = true
        boundItem = item

        PerfTrace.mark("HERO_VIEWHOLDER_BIND") // INSTRUMENTACIÓN TEMPORAL
        // Landscape + decode al tamaño real del Hero (no el carrusel móvil 650dp / movie_image).
        HomeCarouselImageLoader.bind(
            binding.heroBackdrop,
            item,
            matchViewSize = true,
            useLandscapeImage = true
        )
        binding.heroTitle.text = item.title
        binding.heroMeta.setText(
            when (item.kind) {
                CatalogKind.SERIES -> R.string.tv_hero_kind_series
                CatalogKind.MOVIES -> R.string.tv_hero_kind_movie
            }
        )
        binding.heroDescription.text = item.description
        binding.heroDescription.isVisible = item.description.isNotBlank()

        bindDots(items.size, currentIndex)
    }

    /** Usado para devolver el foco al Hero (D-pad UP desde la primera fila, o BACK en Home). */
    fun focusHero() {
        binding.root.requestFocus()
    }

    private fun bindDots(count: Int, selectedIndex: Int) {
        val container = binding.heroDots
        if (container.childCount != count) {
            container.removeAllViews()
            val size = container.resources.getDimensionPixelSize(R.dimen.tv_hero_dot_size)
            val spacing = container.resources.getDimensionPixelSize(R.dimen.tv_hero_dot_spacing)
            repeat(count) { index ->
                val dot = View(container.context)
                val params = LinearLayout.LayoutParams(size, size)
                if (index > 0) params.marginStart = spacing
                dot.layoutParams = params
                container.addView(dot)
            }
        }
        for (i in 0 until container.childCount) {
            container.getChildAt(i).setBackgroundResource(
                if (i == selectedIndex) R.drawable.bg_wizard_dot_active else R.drawable.bg_wizard_dot_inactive
            )
        }
    }

    companion object {
        fun from(
            parent: ViewGroup,
            onPlayClick: (HomeCarouselItem) -> Unit,
            onNavigateToMenu: (() -> Unit)? = null,
            onAdvanceHero: (() -> Unit)? = null
        ): TvHeroViewHolder {
            val inflater = LayoutInflater.from(parent.context)
            val binding = ItemTvHeroBinding.inflate(inflater, parent, false)
            return TvHeroViewHolder(binding, onPlayClick, onNavigateToMenu, onAdvanceHero)
        }
    }
}
