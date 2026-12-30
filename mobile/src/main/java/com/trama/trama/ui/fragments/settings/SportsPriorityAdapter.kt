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



class SportsPriorityAdapter(

    private val sports: MutableList<String>,

    private val onChanged: () -> Unit,

    private val onStartDrag: (RecyclerView.ViewHolder) -> Unit

) : RecyclerView.Adapter<SportsPriorityAdapter.ViewHolder>(), SportsDragDropListener {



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



    override fun getItemCount(): Int = sports.size



    override fun onBindViewHolder(holder: ViewHolder, position: Int) {

        holder.title.text = SportsNames.sport(sports[position])

        bindDragHandle(holder)

        holder.delete.setOnClickListener {

            val index = holder.bindingAdapterPosition

            if (index != RecyclerView.NO_POSITION) {

                sports.removeAt(index)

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

        val moved = sports.removeAt(from)

        sports.add(to, moved)

        notifyItemMoved(from, to)

    }

}

