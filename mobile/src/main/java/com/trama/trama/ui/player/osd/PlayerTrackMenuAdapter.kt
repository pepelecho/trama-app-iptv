package com.trama.trama.ui.player.osd

import android.annotation.SuppressLint
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.trama.trama.R

class PlayerTrackMenuAdapter(
    private val onOptionSelected: (PlayerTrackOption) -> Unit
) : RecyclerView.Adapter<PlayerTrackMenuAdapter.ViewHolder>() {

    private val items = mutableListOf<PlayerTrackOption>()

    @SuppressLint("NotifyDataSetChanged")
    fun submit(options: List<PlayerTrackOption>) {
        items.clear()
        items.addAll(options)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_player_track_option, parent, false)
        return ViewHolder(view, onOptionSelected)
    }

    /**
     * Actualiza en el sitio las filas que han cambiado (p. ej. el tiempo restante del temporizador
     * cada segundo), sin recrear vistas: con un payload RecyclerView vuelve a enlazar el MISMO
     * ViewHolder, así que el foco y la fila señalada no se mueven. Si cambia el número de filas
     * no es una actualización: se rehace la lista con [submit].
     */
    fun refresh(options: List<PlayerTrackOption>) {
        if (options.size != items.size) {
            submit(options)
            return
        }
        options.forEachIndexed { index, option ->
            if (items[index] != option) {
                items[index] = option
                notifyItemChanged(index, PAYLOAD_REFRESH)
            }
        }
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int, payloads: MutableList<Any>) {
        // Mismo contenido que un enlace completo: lo importante es que llegue al mismo ViewHolder.
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    /** Posición de la opción actualmente marcada, o -1 si ninguna lo está — ver
     * PlayerOverlay.focusTrackMenuSelection() (TV: enfoca ahí al abrir el menú). */
    fun selectedPosition(): Int = items.indexOfFirst { it.isSelected }

    private companion object {
        const val PAYLOAD_REFRESH = "refresh"
    }

    class ViewHolder(
        itemView: View,
        private val onOptionSelected: (PlayerTrackOption) -> Unit
    ) : RecyclerView.ViewHolder(itemView) {
        private val label: TextView = itemView.findViewById(R.id.trackOptionLabel)

        fun bind(option: PlayerTrackOption) {
            val labelRes = if (option.isSelected) {
                R.string.player_track_option_selected
            } else {
                R.string.player_track_option_default
            }
            label.text = label.context.getString(labelRes, option.label)
            label.isSelected = option.isSelected
            label.setTextColor(
                ContextCompat.getColor(
                    itemView.context,
                    if (option.isSelected) R.color.clr_primary else R.color.text_body
                )
            )
            itemView.setOnClickListener { onOptionSelected(option) }
        }
    }
}
