package com.trama.trama.ui.fragments.settings



import com.trama.trama.data.sports.SportsNames
import android.annotation.SuppressLint

import android.view.LayoutInflater

import android.view.MotionEvent

import android.view.View

import android.view.ViewGroup

import android.widget.ImageView

import android.widget.TextView

import androidx.recyclerview.widget.RecyclerView

import com.trama.trama.R

import com.trama.trama.data.model.sports.SportsFeaturedRule



class SportsFeaturedRulesAdapter(

    private val rules: MutableList<SportsFeaturedRule>,

    private val onChanged: () -> Unit,

    private val onSelected: (SportsFeaturedRule) -> Unit,

    private val onStartDrag: (RecyclerView.ViewHolder) -> Unit

) : RecyclerView.Adapter<SportsFeaturedRulesAdapter.ViewHolder>(), SportsDragDropListener {



    class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {

        val dragHandle: View = view.findViewById(R.id.dragHandle)

        val title: TextView = view.findViewById(R.id.tvRowTitle)

        val delete: ImageView = view.findViewById(R.id.iconDelete)

    }



    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {

        val view = LayoutInflater.from(parent.context)

            .inflate(R.layout.item_sports_settings_row, parent, false)

        return ViewHolder(view)

    }



    override fun getItemCount(): Int = rules.size



    override fun onBindViewHolder(holder: ViewHolder, position: Int) {

        val rule = rules[position]

        holder.title.text = listOfNotNull(

            rule.deporte.takeIf { it.isNotBlank() }?.let(SportsNames::sport),

            rule.torneo.takeIf { it.isNotBlank() }?.let(SportsNames::league),

            rule.evento.takeIf { it.isNotBlank() }

        ).joinToString(", ")



        bindDragHandle(holder)

        holder.itemView.setOnClickListener { onSelected(rule) }

        holder.delete.setOnClickListener {

            val index = holder.bindingAdapterPosition

            if (index != RecyclerView.NO_POSITION) {

                rules.removeAt(index)

                notifyItemRemoved(index)

                onChanged()

            }

        }

    }



    @SuppressLint("ClickableViewAccessibility")

    private fun bindDragHandle(holder: ViewHolder) {

        holder.dragHandle.setOnTouchListener { _, event ->

            if (event.actionMasked == MotionEvent.ACTION_DOWN) {

                onStartDrag(holder)

            }

            false

        }

    }



    override fun onItemMoved(from: Int, to: Int) {

        val moved = rules.removeAt(from)

        rules.add(to, moved)

        notifyItemMoved(from, to)

    }

}

