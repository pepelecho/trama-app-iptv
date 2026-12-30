package com.trama.trama.ui.home.adapter

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.trama.trama.R
import com.trama.trama.ui.widgets.LoadingDotsView

class HomeFeedLoadingFooterAdapter : RecyclerView.Adapter<HomeFeedLoadingFooterAdapter.FooterViewHolder>() {

    private var visible = false

    fun setVisible(loading: Boolean) {
        if (visible == loading) return
        val previous = visible
        visible = loading
        try {
            if (loading) {
                notifyItemInserted(0)
            } else {
                notifyItemRemoved(0)
            }
        } catch (_: IllegalStateException) {
            visible = previous
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): FooterViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_home_feed_loading_footer, parent, false)
        return FooterViewHolder(view)
    }

    override fun onBindViewHolder(holder: FooterViewHolder, position: Int) {
        holder.ensureAnimationRunning()
    }

    override fun onViewAttachedToWindow(holder: FooterViewHolder) {
        super.onViewAttachedToWindow(holder)
        holder.ensureAnimationRunning()
    }

    override fun getItemCount(): Int = if (visible) 1 else 0

    class FooterViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val loadingDots: LoadingDotsView =
            itemView.findViewById(R.id.categorySectionsLoadingDots)

        fun ensureAnimationRunning() {
            loadingDots.ensureAnimationRunning()
        }
    }
}
