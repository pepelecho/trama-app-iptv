package com.trama.trama.ui.androidtv.adapter

import com.trama.trama.ui.common.extensions.clearGlideSafely
import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.trama.trama.R
import com.trama.trama.databinding.ItemTvScheduleRowBinding
import com.trama.trama.ui.content.model.ExpandableScheduleItem
import com.trama.trama.ui.content.model.RowPillStyle

/**
 * Lista vertical TV de programas / recordatorios / grabaciones: equivalente D-pad de
 * [com.trama.trama.ui.common.adapter.ExpandableScheduleAdapter] (móvil) sobre el MISMO modelo
 * ([ExpandableScheduleItem]). En TV la fila es una única superficie enfocable, siempre
 * desplegada; OK delega en [onClick], que abre las acciones en un menú flotante.
 *
 * DiffUtil por [ExpandableScheduleItem.sourceKey]: al quitar un elemento RecyclerView recoloca el
 * foco en la fila vecina en vez de perderlo (con `notifyDataSetChanged` se perdería).
 */
class TvScheduleRowAdapter(
    private val onClick: (ExpandableScheduleItem, View) -> Unit
) : RecyclerView.Adapter<TvScheduleRowAdapter.RowViewHolder>() {

    private var items: List<ExpandableScheduleItem> = emptyList()

    fun submitItems(newItems: List<ExpandableScheduleItem>) {
        val oldItems = items
        if (oldItems == newItems) return
        items = newItems
        DiffUtil.calculateDiff(object : DiffUtil.Callback() {
            override fun getOldListSize(): Int = oldItems.size
            override fun getNewListSize(): Int = newItems.size
            override fun areItemsTheSame(oldPos: Int, newPos: Int): Boolean =
                oldItems[oldPos].sourceKey != null &&
                    oldItems[oldPos].sourceKey == newItems[newPos].sourceKey
            override fun areContentsTheSame(oldPos: Int, newPos: Int): Boolean =
                oldItems[oldPos] == newItems[newPos]
            override fun getChangePayload(oldPos: Int, newPos: Int): Any = PAYLOAD_REBIND
        }, false).dispatchUpdatesTo(this)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RowViewHolder {
        val binding = ItemTvScheduleRowBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return RowViewHolder(binding)
    }

    override fun onBindViewHolder(holder: RowViewHolder, position: Int) = holder.bind(items[position])

    override fun onViewRecycled(holder: RowViewHolder) = holder.clear()

    override fun getItemCount(): Int = items.size

    inner class RowViewHolder(private val binding: ItemTvScheduleRowBinding) :
        RecyclerView.ViewHolder(binding.root) {

        private var boundItem: ExpandableScheduleItem? = null

        init {
            // Estado de foco propio por fila (el selector del recurso comparte ConstantState).
            binding.root.background?.mutate()
            binding.root.setOnClickListener { view -> boundItem?.let { onClick(it, view) } }
        }

        fun bind(item: ExpandableScheduleItem) {
            boundItem = item
            binding.scheduleDate.text = item.fecha
            binding.scheduleDate.isVisible = item.fecha.isNotBlank()
            bindPillStyle(item.fechaStyle)
            binding.scheduleTitle.text = item.titulo
            binding.scheduleTime.text = item.hora
            binding.scheduleStatus.text = item.estado
            binding.scheduleStatus.isVisible = item.estado.isNotBlank()
            binding.scheduleDescription.text = item.descripcion
            binding.scheduleDescription.isVisible = item.descripcion.isNotBlank()
            bindActionIcon(item)
            // Sin logo (URL vacía -> fallback) o logo que no carga (error): mismo marcador.
            Glide.with(binding.scheduleLogo)
                .load(item.urlLogo.ifBlank { null })
                .fallback(R.drawable.image_not_found)
                .error(R.drawable.image_not_found)
                .into(binding.scheduleLogo)
        }

        /** Fecha (estilo de siempre) o estado de la grabación, cada uno con su color. */
        private fun bindPillStyle(style: RowPillStyle) {
            val pill = binding.scheduleDate
            val ctx = pill.context
            val colors = when (style) {
                RowPillStyle.DATE -> null
                RowPillStyle.RECORDING -> R.color.tv_pill_recording_bg to R.color.tv_pill_recording_text
                RowPillStyle.PENDING -> R.color.tv_pill_pending_bg to R.color.tv_pill_pending_text
                RowPillStyle.COMPLETED -> R.color.tv_pill_completed_bg to R.color.tv_pill_completed_text
                RowPillStyle.NEUTRAL -> R.color.tv_pill_neutral_bg to R.color.tv_pill_neutral_text
                RowPillStyle.FAILED -> R.color.tv_pill_failed_bg to R.color.tv_pill_failed_text
            }
            if (colors == null) {
                pill.backgroundTintList = null
                pill.setTextColor(ContextCompat.getColor(ctx, R.color.tv_row_date_text))
            } else {
                pill.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(ctx, colors.first))
                pill.setTextColor(ContextCompat.getColor(ctx, colors.second))
            }
        }

        /** Acción principal: grabación en curso > reproducir > nada (recordatorios, listas). */
        private fun bindActionIcon(item: ExpandableScheduleItem) {
            val icon = binding.scheduleActionIcon
            when {
                item.showStopRecording -> {
                    icon.setImageResource(R.drawable.ic_record_ring_dot)
                    icon.imageTintList = null
                    icon.isVisible = true
                }
                item.supportsPlayback -> {
                    icon.setImageResource(R.drawable.ic_play_circle)
                    icon.imageTintList = ColorStateList.valueOf(ContextCompat.getColor(icon.context, R.color.tv_options_focus))
                    icon.isVisible = true
                }
                else -> icon.isVisible = false
            }
        }

        fun clear() {
            boundItem = null
            binding.scheduleLogo.clearGlideSafely()
        }
    }

    private companion object {
        val PAYLOAD_REBIND = Any()
    }
}
