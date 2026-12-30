package com.trama.trama.ui.home.adapter

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.trama.trama.databinding.ItemHomeFeedHeaderBinding

class HomeFeedHeaderAdapter(
    private val onHeaderReady: (ItemHomeFeedHeaderBinding) -> Unit
) : RecyclerView.Adapter<HomeFeedHeaderAdapter.HeaderViewHolder>() {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): HeaderViewHolder {
        val binding = ItemHomeFeedHeaderBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return HeaderViewHolder(binding)
    }

    override fun onBindViewHolder(holder: HeaderViewHolder, position: Int) {
        onHeaderReady(holder.binding)
    }

    override fun getItemCount(): Int = 1

    class HeaderViewHolder(
        val binding: ItemHomeFeedHeaderBinding
    ) : RecyclerView.ViewHolder(binding.root) {
        init {
            setIsRecyclable(false)
        }
    }
}
