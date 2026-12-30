package com.trama.trama.ui.common.adapter

import android.annotation.SuppressLint
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.DrawableRes
import androidx.annotation.LayoutRes
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.trama.trama.R
import com.trama.trama.data.repository.MyListRepository
import com.trama.trama.data.repository.ReminderManager
import com.trama.trama.ui.content.model.ExpandableScheduleItem
import com.trama.trama.ui.content.model.ProgramActionContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Adaptador base para listas de programas/grabaciones con fecha agrupada y descripción expandible.
 */
abstract class ExpandableScheduleAdapter(
    private val items: MutableList<ExpandableScheduleItem>,
    @param:LayoutRes private val itemLayoutRes: Int,
    private val onRemoveItem: ((ExpandableScheduleItem) -> Unit)? = null,
    private val onPlayItem: ((ExpandableScheduleItem) -> Unit)? = null,
    private val onStopRecording: ((ExpandableScheduleItem) -> Unit)? = null,
    private val programActions: ProgramItemActions? = null,
    /** Imagen cuando el elemento no tiene logo (URL vacía) o su logo no carga. */
    @param:DrawableRes private val missingLogoRes: Int = R.drawable.ic_error
) : RecyclerView.Adapter<ExpandableScheduleAdapter.ViewHolder>() {

    data class ProgramItemActions(
        val reminderManager: ReminderManager,
        val myListRepository: MyListRepository,
        val scope: CoroutineScope
    )

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val tvFecha: TextView = view.findViewById(R.id.tvFecha)
        val tvTitulo: TextView = view.findViewById(R.id.tvTitulo)
        val tvHora: TextView = view.findViewById(R.id.tvHora)
        val tvDescripcion: TextView = view.findViewById(R.id.tvDescripcion)
        val btnExpandir: ImageButton = view.findViewById(R.id.btnExpandir)
        val ivLogo: ImageView = view.findViewById(R.id.ivLogo)
        val btnRemoveItem: ImageButton? = view.findViewById(R.id.btnRemoveItem)
        val btnPlayItem: ImageButton? = view.findViewById(R.id.btnPlayRecording)
        val btnStopRecording: ImageButton? = view.findViewById(R.id.btnStopRecording)
        val programActions: View? = view.findViewById(R.id.programActions)
        val btnAddToMyList: ImageButton? = view.findViewById(R.id.btnAddToMyList)
        val btnSetReminder: ImageButton? = view.findViewById(R.id.btnSetReminder)
        val tvEstado: TextView? = view.findViewById(R.id.tvEstado)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(itemLayoutRes, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val item = items[position]
        holder.tvTitulo.text = item.titulo
        holder.tvHora.text = item.hora
        holder.tvDescripcion.text = item.descripcion
        holder.tvEstado?.apply {
            text = item.estado
            visibility = if (item.estado.isNotBlank()) View.VISIBLE else View.GONE
        }

        if (shouldShowFecha(position)) {
            holder.tvFecha.text = item.fecha
            holder.tvFecha.visibility = View.VISIBLE
        } else {
            holder.tvFecha.visibility = View.GONE
        }

        // URL vacía -> modelo null -> `fallback`; URL que no carga -> `error`. Con "" a secas el
        // resultado dependía de cómo Glide tratara la cadena vacía.
        Glide.with(holder.itemView.context)
            .load(item.urlLogo.ifBlank { null })
            .fallback(missingLogoRes)
            .error(missingLogoRes)
            .override(100, 100)
            .into(holder.ivLogo)

        holder.tvDescripcion.visibility = if (item.isExpanded) View.VISIBLE else View.GONE
        holder.btnExpandir.setImageResource(
            if (item.isExpanded) R.drawable.ic_arrow_up else R.drawable.ic_arrow_down
        )
        holder.btnRemoveItem?.apply {
            visibility = if (item.isExpanded && onRemoveItem != null) View.VISIBLE else View.GONE
            if (item.removeIconRes != 0) {
                setImageResource(item.removeIconRes)
            }
            setOnClickListener { onRemoveItem?.invoke(item) }
        }
        holder.btnPlayItem?.apply {
            val showPlay = item.supportsPlayback && onPlayItem != null
            visibility = if (showPlay) View.VISIBLE else View.GONE
            setOnClickListener { onPlayItem?.invoke(item) }
        }
        holder.btnStopRecording?.apply {
            val showStop = item.showStopRecording && onStopRecording != null
            visibility = if (showStop) View.VISIBLE else View.GONE
            setOnClickListener { onStopRecording?.invoke(item) }
        }

        bindProgramActions(holder, item)

        val toggle = { toggleExpansion(position) }
        holder.btnExpandir.setOnClickListener { toggle() }
        holder.itemView.setOnClickListener { toggle() }
    }

    override fun getItemCount(): Int = items.size

    @SuppressLint("NotifyDataSetChanged")
    fun submitList(newItems: List<ExpandableScheduleItem>) {
        items.clear()
        items.addAll(newItems)
        notifyDataSetChanged()
    }

    @SuppressLint("NotifyDataSetChanged")
    private fun toggleExpansion(position: Int) {
        items.indices.forEach { i ->
            if (i != position) items[i].isExpanded = false
        }
        items[position].isExpanded = !items[position].isExpanded
        notifyDataSetChanged()
    }

    private fun shouldShowFecha(position: Int): Boolean {
        if (position == 0) return true
        return items[position].fecha != items[position - 1].fecha
    }

    private fun bindProgramActions(holder: ViewHolder, item: ExpandableScheduleItem) {
        val actions = programActions
        val context = item.actionContext
        val showActions = item.isExpanded && actions != null && context != null

        holder.programActions?.visibility = if (showActions) View.VISIBLE else View.GONE
        if (!showActions) return

        val isFutureProgram = context.program.startTime > System.currentTimeMillis()
        holder.btnSetReminder?.visibility = if (isFutureProgram) View.VISIBLE else View.GONE
        holder.btnAddToMyList?.setImageResource(R.drawable.ic_bookmark)
        holder.btnSetReminder?.setImageResource(actions.reminderManager.reminderIcon(false))

        actions.scope.launch {
            val inList = actions.myListRepository.isTvProgramInList(context.channel, context.program)
            holder.btnAddToMyList?.setImageResource(
                if (inList) R.drawable.ic_bookmark_fill else R.drawable.ic_bookmark
            )
        }
        if (isFutureProgram) {
            actions.scope.launch {
                val isActive = actions.reminderManager.isActive(
                    ReminderManager.Target.ProgramReminder(context.channel, context.program)
                )
                holder.btnSetReminder?.setImageResource(actions.reminderManager.reminderIcon(isActive))
            }
        }

        holder.btnAddToMyList?.setOnClickListener {
            toggleMyList(holder, context, actions)
        }
        holder.btnSetReminder?.setOnClickListener {
            toggleReminder(holder, context, actions)
        }
    }

    private fun toggleMyList(
        holder: ViewHolder,
        context: ProgramActionContext,
        actions: ProgramItemActions
    ) {
        actions.scope.launch {
            val isInList = actions.myListRepository.toggleTvProgram(context.channel, context.program)
            holder.btnAddToMyList?.setImageResource(
                if (isInList) R.drawable.ic_bookmark_fill else R.drawable.ic_bookmark
            )
            val message = if (isInList) {
                R.string.tv_program_added_to_list
            } else {
                R.string.tv_program_removed_from_list
            }
            Toast.makeText(holder.itemView.context, message, Toast.LENGTH_SHORT).show()
        }
    }

    private fun toggleReminder(
        holder: ViewHolder,
        context: ProgramActionContext,
        actions: ProgramItemActions
    ) {
        actions.scope.launch {
            val target = ReminderManager.Target.ProgramReminder(context.channel, context.program)
            val isActive = actions.reminderManager.toggle(target)
            holder.btnSetReminder?.setImageResource(actions.reminderManager.reminderIcon(isActive))
            val messageRes = if (isActive) {
                actions.reminderManager.activatedMessageRes()
            } else {
                actions.reminderManager.deactivatedMessageRes()
            }
            Toast.makeText(holder.itemView.context, messageRes, Toast.LENGTH_SHORT).show()
        }
    }

    @SuppressLint("NotifyDataSetChanged")
    fun replaceItems(newItems: List<ExpandableScheduleItem>) {
        val expandedKeys = items.filter { it.isExpanded }.mapNotNull { it.sourceKey }.toSet()
        items.clear()
        items.addAll(
            newItems.map { item ->
                if (item.sourceKey != null && item.sourceKey in expandedKeys) {
                    item.copy(isExpanded = true)
                } else {
                    item
                }
            }
        )
        notifyDataSetChanged()
    }
}
