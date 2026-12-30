package com.trama.trama.ui.fragments.settings

import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.CheckBox
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import com.trama.trama.R
import com.trama.trama.data.model.sports.SportsChannelOption
import com.trama.trama.data.model.sports.SportsChannelSelection

class SportsChannelCheckboxAdapter(
    private val onChannelToggled: (String, Boolean) -> Unit
) : RecyclerView.Adapter<SportsChannelCheckboxAdapter.ChannelViewHolder>() {

    private val channels = mutableListOf<SportsChannelOption>()
    private var selection = SportsChannelSelection()

    fun submit(
        items: List<SportsChannelOption>,
        currentSelection: SportsChannelSelection
    ) {
        val itemsChanged = items != channels
        selection = currentSelection
        if (itemsChanged) {
            val diffResult = DiffUtil.calculateDiff(
                object : DiffUtil.Callback() {
                    override fun getOldListSize(): Int = channels.size

                    override fun getNewListSize(): Int = items.size

                    override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean =
                        channels[oldItemPosition].key == items[newItemPosition].key

                    override fun areContentsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean =
                        channels[oldItemPosition] == items[newItemPosition]
                }
            )
            channels.clear()
            channels.addAll(items)
            diffResult.dispatchUpdatesTo(this)
        } else if (itemCount > 0) {
            notifyItemRangeChanged(0, itemCount, PAYLOAD_SELECTION)
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ChannelViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_sports_channels_channel, parent, false) as CheckBox
        return ChannelViewHolder(view)
    }

    override fun onBindViewHolder(holder: ChannelViewHolder, position: Int) {
        holder.bind(channels[position])
    }

    override fun onBindViewHolder(holder: ChannelViewHolder, position: Int, payloads: MutableList<Any>) {
        if (payloads.contains(PAYLOAD_SELECTION)) {
            holder.bindSelection(channels[position])
        } else {
            super.onBindViewHolder(holder, position, payloads)
        }
    }

    override fun getItemCount(): Int = channels.size

    inner class ChannelViewHolder(
        private val checkBox: CheckBox
    ) : RecyclerView.ViewHolder(checkBox) {

        fun bind(channel: SportsChannelOption) {
            checkBox.text = channel.name
            bindSelection(channel)
            checkBox.setOnCheckedChangeListener { _, checked ->
                selection = selection.withChannelSelection(channel.key, checked)
                onChannelToggled(channel.key, checked)
            }
        }

        fun bindSelection(channel: SportsChannelOption) {
            checkBox.setOnCheckedChangeListener(null)
            checkBox.isChecked = selection.isChannelSelected(channel.key)
            checkBox.setOnCheckedChangeListener { _, checked ->
                selection = selection.withChannelSelection(channel.key, checked)
                onChannelToggled(channel.key, checked)
            }
        }
    }

    companion object {
        const val PAYLOAD_SELECTION = "selection"
    }
}
