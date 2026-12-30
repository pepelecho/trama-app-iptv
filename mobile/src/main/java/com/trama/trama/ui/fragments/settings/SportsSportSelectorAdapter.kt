package com.trama.trama.ui.fragments.settings

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.trama.trama.R
import com.trama.trama.databinding.ItemSportsSelectorBinding

data class SportsSelectorItem(
    val name: String,
    val logoUrl: String?
)

class SportsSportSelectorAdapter(
    private val onSelectionChanged: () -> Unit
) : RecyclerView.Adapter<SportsSportSelectorAdapter.ViewHolder>() {

    private val items = mutableListOf<SportsSelectorItem>()
    private val selectedNames = linkedSetOf<String>()

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemSportsSelectorBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return ViewHolder(binding)
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(items[position])
    }

    inner class ViewHolder(
        private val binding: ItemSportsSelectorBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: SportsSelectorItem) {
            binding.tvSportName.text = item.name
            val selected = selectedNames.any { it.equals(item.name, ignoreCase = true) }
            binding.root.setBackgroundResource(
                if (selected) R.drawable.bg_chip_selected else R.drawable.bg_chip_unselected
            )
            if (!item.logoUrl.isNullOrBlank()) {
                Glide.with(binding.ivSportLogo.context)
                    .load(item.logoUrl)
                    .placeholder(R.drawable.image_not_found)
                    .error(R.drawable.image_not_found)
                    .into(binding.ivSportLogo)
            } else {
                binding.ivSportLogo.setImageResource(R.drawable.image_not_found)
            }
            binding.root.setOnClickListener {
                val existing = selectedNames.firstOrNull { it.equals(item.name, ignoreCase = true) }
                if (existing != null) {
                    selectedNames.remove(existing)
                } else {
                    selectedNames.add(item.name)
                }
                notifyItemChanged(bindingAdapterPosition)
                onSelectionChanged()
            }
        }
    }
}
