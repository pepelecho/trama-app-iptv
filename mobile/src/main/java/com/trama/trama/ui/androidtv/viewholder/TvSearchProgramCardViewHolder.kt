package com.trama.trama.ui.androidtv.viewholder

import com.trama.trama.ui.common.extensions.clearGlideSafely
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.trama.trama.R
import com.trama.trama.databinding.ItemTvSearchProgramCardBinding
import com.trama.trama.ui.androidtv.navigation.TvDpadNavigation
import com.trama.trama.ui.content.model.ProgramItem

/**
 * Tarjeta de un programa EPG encontrado por el buscador en TV: misma información que la fila de
 * móvil ([com.trama.trama.ui.content.adapter.ProgramAdapter]) -- fecha, título, hora · canal y
 * logo --, sin la descripción expandible: en TV, OK abre las acciones del programa (ver
 * [com.trama.trama.ui.androidtv.fragment.TvSearchFragment]) en vez de desplegar la fila.
 */
class TvSearchProgramCardViewHolder(
    private val binding: ItemTvSearchProgramCardBinding,
    private val onClick: (ProgramItem, View) -> Unit,
    private val onNavigateToTop: (() -> Boolean)? = null,
    private val onNavigateToMenu: (() -> Unit)? = null
) : RecyclerView.ViewHolder(binding.root) {

    private var boundItem: ProgramItem? = null

    init {
        // Estado de foco propio por tarjeta (el selector del recurso comparte ConstantState).
        binding.root.background?.mutate()
        binding.root.setOnFocusChangeListener { view, hasFocus ->
            val scale = if (hasFocus) FOCUS_SCALE else 1f
            view.animate().scaleX(scale).scaleY(scale).setDuration(FOCUS_ANIM_DURATION_MS).start()
        }
        binding.root.setOnClickListener { view -> boundItem?.let { onClick(it, view) } }
        binding.root.setOnKeyListener { _, keyCode, event ->
            TvDpadNavigation.handleHorizontalRowKey(
                viewHolder = this,
                keyCode = keyCode,
                event = event,
                onNavigateToTop = onNavigateToTop,
                onNavigateToMenu = onNavigateToMenu,
                // Último programa: DERECHA se queda quieta, sin volver al principio de la fila.
                onEndReached = { true },
                topRowPosition = 0
            )
        }
    }

    fun bind(item: ProgramItem) {
        boundItem = item
        binding.programDate.text = item.fecha
        binding.programTitle.text = item.titulo
        binding.programTime.text = item.hora
        // Canal sin logo (URL vacía -> fallback) o logo que no carga (error): mismo marcador.
        Glide.with(binding.programChannelLogo)
            .load(item.urlLogo.ifBlank { null })
            .fallback(R.drawable.image_not_found)
            .error(R.drawable.image_not_found)
            .into(binding.programChannelLogo)
    }

    fun clear() {
        boundItem = null
        binding.programChannelLogo.clearGlideSafely()
    }

    companion object {
        private const val FOCUS_SCALE = 1.03f
        private const val FOCUS_ANIM_DURATION_MS = 110L

        fun from(
            parent: ViewGroup,
            onClick: (ProgramItem, View) -> Unit,
            onNavigateToTop: (() -> Boolean)? = null,
            onNavigateToMenu: (() -> Unit)? = null
        ): TvSearchProgramCardViewHolder {
            val inflater = LayoutInflater.from(parent.context)
            val binding = ItemTvSearchProgramCardBinding.inflate(inflater, parent, false)
            return TvSearchProgramCardViewHolder(binding, onClick, onNavigateToTop, onNavigateToMenu)
        }
    }
}
