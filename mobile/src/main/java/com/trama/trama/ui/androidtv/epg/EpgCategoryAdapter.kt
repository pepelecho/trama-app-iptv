package com.trama.trama.ui.androidtv.epg

import android.annotation.SuppressLint
import android.content.Context
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.trama.trama.R
import com.trama.trama.data.model.tv.TvGuideCategory
import com.trama.trama.data.model.tv.TvGuideConstants

/**
 * Botonera horizontal de categorías de la guía TV: una pill por categoría, siempre visible,
 * recortada al borde de la pantalla. Al ser un `RecyclerView` recicla vistas, así que el coste de
 * construirla es el mismo con 5 categorías que con cientos -- `LinearLayoutManager` horizontal
 * resuelve de serie el foco D-pad izquierda/derecha entre pills y el auto-scroll para mantener
 * visible la enfocada.
 *
 * La etiqueta dinámica ("Todos los canales" / nombre solo / "nombre · lista") es la misma lógica
 * que ya usaba `EpgGuideFragment.categoryLabel()`.
 */
class EpgCategoryAdapter(
    private val onSelected: (TvGuideCategory) -> Unit
) : RecyclerView.Adapter<EpgCategoryAdapter.Holder>() {

    private var categories: List<TvGuideCategory> = emptyList()
    private var playlistNames: Map<Long, String> = emptyMap()
    private var showPlaylistLabels: Boolean = false
    private var activeCategoryId: String = TvGuideConstants.ALL_CHANNELS_ID

    /**
     * Carga (o recarga) las categorías; se llama una vez, al abrir la guía. Sustitución completa
     * de la lista, no un cambio parcial: [notifyDataSetChanged] es el que toca (los cambios
     * puntuales, como cambiar de categoría activa, ya usan `notifyItemChanged` en
     * [setActiveCategory]).
     */
    @SuppressLint("NotifyDataSetChanged")
    /** Ids de las categorías en el orden de la botonera (para enfocar la activa). */
    fun categoryIds(): List<String> = categories.map { it.id }

    fun submit(categories: List<TvGuideCategory>, showPlaylistLabels: Boolean, playlistNames: Map<Long, String>) {
        this.categories = categories
        this.showPlaylistLabels = showPlaylistLabels
        this.playlistNames = playlistNames
        notifyDataSetChanged()
    }

    /** Tras `session.restart(categoryId, ...)`: refresca solo las dos pills afectadas (activa antigua/nueva). */
    fun setActiveCategory(categoryId: String) {
        if (categoryId == activeCategoryId) return
        val previous = categories.indexOfFirst { it.id == activeCategoryId }
        val next = categories.indexOfFirst { it.id == categoryId }
        activeCategoryId = categoryId
        if (previous >= 0) notifyItemChanged(previous)
        if (next >= 0) notifyItemChanged(next)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_epg_category_pill, parent, false)
        return Holder(view as TextView)
    }

    override fun getItemCount(): Int = categories.size

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val category = categories[position]
        holder.label.text = label(category, holder.label.context)
        holder.label.isActivated = category.id == activeCategoryId
        holder.label.nextFocusDownId = R.id.epgCanvas
        holder.label.setOnClickListener { onSelected(category) }
        holder.label.setOnKeyListener { _, keyCode, event ->
            if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> { onSelected(category); true }
                else -> false
            }
        }
    }

    private fun label(category: TvGuideCategory, context: Context): String {
        val baseName = if (category.id == TvGuideConstants.ALL_CHANNELS_ID) context.getString(R.string.tv_all_channels) else category.name
        if (!showPlaylistLabels || category.id == TvGuideConstants.ALL_CHANNELS_ID || category.playlistId == null) return baseName
        val playlistName = playlistNames[category.playlistId]?.trim().orEmpty()
        if (playlistName.isEmpty()) return baseName
        return context.getString(R.string.tv_category_spinner_with_playlist, baseName, playlistName)
    }

    class Holder(val label: TextView) : RecyclerView.ViewHolder(label)
}
