package com.trama.trama.ui.catalog

import androidx.recyclerview.widget.RecyclerView

/** Pool compartido para carruseles horizontales de pósters (reduce memoria y jank). */
object CategoryRowSharedPool {
    val pool: RecyclerView.RecycledViewPool = RecyclerView.RecycledViewPool().apply {
        setMaxRecycledViews(0, 24)
    }
}
