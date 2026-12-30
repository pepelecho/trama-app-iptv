package com.trama.trama.ui.content.adapter

import android.annotation.SuppressLint
import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.cardview.widget.CardView
import androidx.recyclerview.widget.RecyclerView
import com.trama.trama.R
import com.trama.trama.ui.content.model.SportsCardItem

class SportsCardAdapter(
    private val context: Context,
    items: List<SportsCardItem>,
    private val onItemClick: ((SportsCardItem) -> Unit)? = null
) : RecyclerView.Adapter<SportsCardAdapter.CardViewHolder>() {

    private val cardItems = items.toMutableList()

    @SuppressLint("NotifyDataSetChanged")
    fun submitItems(newItems: List<SportsCardItem>) {
        if (newItems == cardItems) return
        cardItems.clear()
        cardItems.addAll(newItems)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): CardViewHolder {
        val view = LayoutInflater.from(context).inflate(R.layout.card_item, parent, false)
        return CardViewHolder(view)
    }

    override fun onBindViewHolder(holder: CardViewHolder, position: Int) {
        val item = cardItems[position]
        holder.textView.text = item.text
        val gradient = if (item.type == "torneo") {
            R.drawable.gradient_blue
        } else {
            R.drawable.gradient_green
        }
        holder.cardView.setBackgroundResource(gradient)
        holder.icon.setImageResource(item.iconResId)
        holder.itemView.setOnClickListener { onItemClick?.invoke(item) }
    }

    override fun getItemCount(): Int = cardItems.size

    class CardViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val textView: TextView = view.findViewById(R.id.card_text)
        val icon: ImageView = view.findViewById(R.id.card_icon)
        val cardView: CardView = view.findViewById(R.id.card_view)
    }
}
