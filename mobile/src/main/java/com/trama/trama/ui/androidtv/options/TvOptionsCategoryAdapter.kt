package com.trama.trama.ui.androidtv.options

import android.annotation.SuppressLint
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.trama.trama.R
import com.trama.trama.data.model.playlists.PlaylistCategoryItem
import com.trama.trama.data.model.playlists.displayLabel
import com.trama.trama.ui.androidtv.settings.TvSettingsChoiceDialog

sealed class TvCategoryRow {
    data class Header(val title: String) : TvCategoryRow()
    data class Item(
        val kind: Kind,
        val category: PlaylistCategoryItem,
        var selected: Boolean
    ) : TvCategoryRow()

    enum class Kind { LIVE, VOD, SERIES }
}

/**
 * Adapter TV de categorías: ListAdapter + DiffUtil, filas recicladas.
 */
class TvOptionsCategoryAdapter(
    private val onToggle: (TvCategoryRow.Item) -> Unit,
    /** Se llama tras reordenar con la posición de adapter donde quedó la fila movida (para el foco). */
    private val onReordered: (Int) -> Unit = {}
) : ListAdapter<TvCategoryRow, RecyclerView.ViewHolder>(DIFF) {

    /** En modo reordenar, OK sobre una fila abre "Subir / Bajar" en vez de conmutar la selección. */
    var reorderMode: Boolean = false
        private set

    fun setReorderMode(enabled: Boolean) {
        if (reorderMode == enabled) return
        reorderMode = enabled
        notifyItemRangeChanged(0, itemCount)
    }

    fun currentItems(): List<TvCategoryRow.Item> =
        currentList.filterIsInstance<TvCategoryRow.Item>()

    /**
     * Mueve una categoría una posición arriba/abajo dentro de su grupo (kind). No cruza cabeceras
     * ni mezcla LIVE/VOD/SERIES. El orden solo se persiste al pulsar "Hecho" (ver
     * [TvOptionsPlaylistCategoriesFragment.finishWithResult]).
     */
    fun moveItem(row: TvCategoryRow.Item, up: Boolean) {
        val list = currentList.toMutableList()
        val pos = list.indexOf(row)
        if (pos < 0) return
        val target = if (up) pos - 1 else pos + 1
        val neighbour = list.getOrNull(target) as? TvCategoryRow.Item ?: return
        if (neighbour.kind != row.kind) return
        list.add(target, list.removeAt(pos))
        submitList(list) { onReordered(target) }
    }

    override fun getItemViewType(position: Int): Int = when (getItem(position)) {
        is TvCategoryRow.Header -> TYPE_HEADER
        is TvCategoryRow.Item -> TYPE_ITEM
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == TYPE_HEADER) {
            HeaderHolder(inflater.inflate(R.layout.item_tv_options_header, parent, false) as TextView)
        } else {
            ItemHolder(inflater.inflate(R.layout.item_tv_options_category, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val row = getItem(position)) {
            is TvCategoryRow.Header -> (holder as HeaderHolder).bind(row)
            is TvCategoryRow.Item -> (holder as ItemHolder).bind(row)
        }
    }

    private class HeaderHolder(private val title: TextView) : RecyclerView.ViewHolder(title) {
        fun bind(row: TvCategoryRow.Header) {
            title.text = row.title
            title.isFocusable = false
            title.isClickable = false
        }
    }

    private inner class ItemHolder(view: View) : RecyclerView.ViewHolder(view) {
        // Switch nativo a propósito, no interactivo (misma decisión que el XML, ya marcada ahí
        // con tools:ignore="UseSwitchCompatOrMaterialXml,TouchTargetSizeCheck").
        @SuppressLint("UseSwitchCompatOrMaterialCode")
        private val check: android.widget.Switch = view.findViewById(R.id.tvCategoryCheck)
        private val name: TextView = view.findViewById(R.id.tvCategoryName)

        fun bind(row: TvCategoryRow.Item) {
            name.text = row.category.displayLabel()
            check.isChecked = row.selected
            check.jumpDrawablesToCurrentState()
            itemView.isFocusable = true
            itemView.isFocusableInTouchMode = true
            itemView.isClickable = true
            itemView.isLongClickable = true
            itemView.setOnClickListener { activate(row) }
            itemView.setOnLongClickListener { showReorderMenu(row); true }
            // OK: modo normal → conmutar selección; modo reordenar → menú Subir/Bajar.
            // SOLO ACTION_DOWN (como el resto de filas de Opciones): así el ACTION_UP del OK que
            // trajo el foco a esta fila desde "Gestionar categorías" no dispara un toggle fantasma.
            itemView.setOnKeyListener { _, keyCode, event ->
                if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
                if (keyCode != KeyEvent.KEYCODE_DPAD_CENTER && keyCode != KeyEvent.KEYCODE_ENTER) {
                    return@setOnKeyListener false
                }
                activate(row)
                true
            }
        }

        private fun activate(row: TvCategoryRow.Item) {
            if (reorderMode) showReorderMenu(row) else toggle(row)
        }

        private fun showReorderMenu(row: TvCategoryRow.Item) {
            val ctx = itemView.context
            val sameKind = currentList.filterIsInstance<TvCategoryRow.Item>().filter { it.kind == row.kind }
            val idx = sameKind.indexOf(row)
            if (idx < 0) return
            val actions = buildList {
                if (idx > 0) add(true to ctx.getString(R.string.tv_options_sports_priority_move_up))
                if (idx < sameKind.lastIndex) add(false to ctx.getString(R.string.tv_options_sports_priority_move_down))
            }
            if (actions.isEmpty()) return
            TvSettingsChoiceDialog.show(
                ctx, row.category.displayLabel(), actions.map { it.second }
            ) { picked -> moveItem(row, up = actions[picked].first) }
        }

        private fun toggle(row: TvCategoryRow.Item) {
            row.selected = !row.selected
            check.isChecked = row.selected
            onToggle(row)
        }
    }

    companion object {
        private const val TYPE_HEADER = 0
        private const val TYPE_ITEM = 1

        private val DIFF = object : DiffUtil.ItemCallback<TvCategoryRow>() {
            override fun areItemsTheSame(oldItem: TvCategoryRow, newItem: TvCategoryRow): Boolean {
                return when {
                    oldItem is TvCategoryRow.Header && newItem is TvCategoryRow.Header ->
                        oldItem.title == newItem.title
                    oldItem is TvCategoryRow.Item && newItem is TvCategoryRow.Item ->
                        oldItem.kind == newItem.kind && oldItem.category.id == newItem.category.id
                    else -> false
                }
            }

            override fun areContentsTheSame(oldItem: TvCategoryRow, newItem: TvCategoryRow): Boolean {
                return when {
                    oldItem is TvCategoryRow.Header && newItem is TvCategoryRow.Header ->
                        oldItem.title == newItem.title
                    oldItem is TvCategoryRow.Item && newItem is TvCategoryRow.Item ->
                        oldItem.category == newItem.category &&
                            oldItem.kind == newItem.kind &&
                            oldItem.selected == newItem.selected
                    else -> false
                }
            }
        }
    }
}
