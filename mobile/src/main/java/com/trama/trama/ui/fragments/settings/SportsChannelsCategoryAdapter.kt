package com.trama.trama.ui.fragments.settings

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.trama.trama.R
import com.trama.trama.data.model.sports.SportsChannelCategoryOption
import com.trama.trama.data.model.sports.SportsChannelSelection

class SportsChannelsCategoryAdapter(
    private val onSelectionChanged: () -> Unit
) : RecyclerView.Adapter<SportsChannelsCategoryAdapter.CategoryViewHolder>() {

    private val categories = mutableListOf<SportsChannelCategoryOption>()
    private var selection = SportsChannelSelection()
    private val expandedKeys = mutableSetOf<String>()

    fun submit(
        items: List<SportsChannelCategoryOption>,
        currentSelection: SportsChannelSelection
    ) {
        val categoriesChanged = items != categories
        selection = currentSelection
        if (categoriesChanged) {
            val diffResult = DiffUtil.calculateDiff(
                object : DiffUtil.Callback() {
                    override fun getOldListSize(): Int = categories.size

                    override fun getNewListSize(): Int = items.size

                    override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean =
                        categories[oldItemPosition].key == items[newItemPosition].key

                    override fun areContentsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean =
                        categories[oldItemPosition] == items[newItemPosition]
                }
            )
            categories.clear()
            categories.addAll(items)
            diffResult.dispatchUpdatesTo(this)
        } else {
            notifyItemRangeChanged(0, itemCount, PAYLOAD_SELECTION)
        }
    }

    fun currentSelection(): SportsChannelSelection = selection

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): CategoryViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_sports_channels_category, parent, false)
        return CategoryViewHolder(view)
    }

    override fun onBindViewHolder(holder: CategoryViewHolder, position: Int) {
        holder.bind(categories[position])
    }

    override fun onBindViewHolder(holder: CategoryViewHolder, position: Int, payloads: MutableList<Any>) {
        if (payloads.contains(PAYLOAD_SELECTION)) {
            holder.bindSelection(categories[position])
        } else {
            super.onBindViewHolder(holder, position, payloads)
        }
    }

    override fun getItemCount(): Int = categories.size

    inner class CategoryViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val header: View = itemView.findViewById(R.id.categoryHeader)
        private val categoryCheckbox: CheckBox = itemView.findViewById(R.id.categoryCheckbox)
        private val categoryName: TextView = itemView.findViewById(R.id.categoryName)
        private val expandIcon: ImageView = itemView.findViewById(R.id.categoryExpandIcon)
        private val channelsRecycler: RecyclerView = itemView.findViewById(R.id.rvCategoryChannels)
        private val channelAdapter: SportsChannelCheckboxAdapter = SportsChannelCheckboxAdapter { channelKey, checked ->
            selection = selection.withChannelSelection(channelKey, checked)
            val category = categories.getOrNull(bindingAdapterPosition) ?: return@SportsChannelCheckboxAdapter
            categoryCheckbox.setOnCheckedChangeListener(null)
            categoryCheckbox.isChecked = selection.isCategoryFullySelected(category)
            categoryCheckbox.setOnCheckedChangeListener(categoryToggleListener(category))
            onSelectionChanged()
        }

        init {
            channelsRecycler.layoutManager = LinearLayoutManager(itemView.context)
            channelsRecycler.isNestedScrollingEnabled = false
            channelsRecycler.adapter = channelAdapter
        }

        fun bind(category: SportsChannelCategoryOption) {
            categoryName.text = category.name
            val expanded = category.key in expandedKeys
            channelsRecycler.isVisible = expanded
            expandIcon.setImageResource(
                if (expanded) R.drawable.ic_arrow_down else R.drawable.ic_arrow_right
            )

            categoryCheckbox.setOnCheckedChangeListener(null)
            categoryCheckbox.isChecked = selection.isCategoryFullySelected(category)
            categoryCheckbox.setOnCheckedChangeListener(categoryToggleListener(category))

            header.setOnClickListener {
                val position = bindingAdapterPosition
                if (position == RecyclerView.NO_POSITION) return@setOnClickListener
                val previousExpandedKey = expandedKeys.firstOrNull()
                if (category.key in expandedKeys) {
                    expandedKeys.remove(category.key)
                    notifyItemChanged(position)
                } else {
                    expandedKeys.clear()
                    expandedKeys.add(category.key)
                    if (previousExpandedKey != null && previousExpandedKey != category.key) {
                        val previousIndex = categories.indexOfFirst { it.key == previousExpandedKey }
                        if (previousIndex >= 0) notifyItemChanged(previousIndex)
                    }
                    notifyItemChanged(position)
                }
            }

            if (expanded) {
                channelAdapter.submit(category.channels, selection)
            }
        }

        fun bindSelection(category: SportsChannelCategoryOption) {
            categoryCheckbox.setOnCheckedChangeListener(null)
            categoryCheckbox.isChecked = selection.isCategoryFullySelected(category)
            categoryCheckbox.setOnCheckedChangeListener(categoryToggleListener(category))
            if (category.key in expandedKeys) {
                channelAdapter.submit(category.channels, selection)
            }
        }

        private fun categoryToggleListener(
            category: SportsChannelCategoryOption
        ): (android.widget.CompoundButton, Boolean) -> Unit = { _, checked ->
            selection = selection.withCategorySelection(category, checked)
            if (category.key in expandedKeys) {
                channelAdapter.submit(category.channels, selection)
            }
            onSelectionChanged()
        }
    }

    companion object {
        private const val PAYLOAD_SELECTION = "selection"
    }
}
