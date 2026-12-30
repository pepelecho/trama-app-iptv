package com.trama.trama.ui.fragments.settings

import android.annotation.SuppressLint
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.trama.trama.R

class SportsAutocompleteResultsAdapter(
    private val onItemClick: (SportsAutocompleteItem) -> Unit
) : RecyclerView.Adapter<SportsAutocompleteResultsAdapter.ViewHolder>() {

    private val items = mutableListOf<SportsAutocompleteItem>()

    @SuppressLint("NotifyDataSetChanged")
    fun submitList(newItems: List<SportsAutocompleteItem>) {
        items.clear()
        items.addAll(newItems)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_sports_autocomplete, parent, false)
        return ViewHolder(view)
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val item = items[position]
        holder.label.text = item.label
        if (!item.imageUrl.isNullOrBlank()) {
            Glide.with(holder.icon.context)
                .load(item.imageUrl)
                .fitCenter()
                .placeholder(R.drawable.image_not_found)
                .error(R.drawable.image_not_found)
                .into(holder.icon)
            holder.icon.visibility = View.VISIBLE
        } else {
            holder.icon.setImageResource(R.drawable.image_not_found)
            holder.icon.visibility = View.VISIBLE
        }
        holder.itemView.setOnClickListener { onItemClick(item) }
    }

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val icon: ImageView = view.findViewById(R.id.ivAutocompleteIcon)
        val label: TextView = view.findViewById(R.id.tvAutocompleteLabel)
    }
}
