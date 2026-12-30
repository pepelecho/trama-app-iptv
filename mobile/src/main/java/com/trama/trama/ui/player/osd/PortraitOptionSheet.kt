package com.trama.trama.ui.player.osd

import android.content.Context
import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.trama.trama.R

/**
 * Ventana propia (hoja inferior) para elegir una opción de una lista en el reproductor vertical del
 * móvil. Solo es presentación: la elección se devuelve tal cual a quien la abre, que aplica la misma
 * lógica que el menú clásico del reproductor.
 */
object PortraitOptionSheet {

    class Handle(val dialog: BottomSheetDialog, private val adapter: OptionAdapter) {
        /** Rehace la lista (p. ej. cuando el motor detecta pistas nuevas con la hoja abierta). */
        fun submit(options: List<PlayerTrackOption>) = adapter.submit(options)
    }

    fun show(
        context: Context,
        title: String,
        options: List<PlayerTrackOption>,
        onSelected: (PlayerTrackOption) -> Unit
    ): Handle {
        val dialog = BottomSheetDialog(context, com.google.android.material.R.style.Theme_Design_BottomSheetDialog)
        val content = LayoutInflater.from(context).inflate(R.layout.sheet_portrait_options, null)
        content.findViewById<TextView>(R.id.sheetTitle).text = title
        content.findViewById<View>(R.id.sheetClose).setOnClickListener { dialog.dismiss() }
        val optionAdapter = OptionAdapter(options) { option ->
            dialog.dismiss()
            onSelected(option)
        }
        content.findViewById<RecyclerView>(R.id.sheetList).apply {
            layoutManager = LinearLayoutManager(context)
            adapter = optionAdapter
        }
        dialog.setContentView(content)
        dialog.setOnShowListener {
            val sheet = dialog.findViewById<FrameLayout>(com.google.android.material.R.id.design_bottom_sheet)
            sheet?.setBackgroundColor(Color.TRANSPARENT)
            sheet?.let {
                BottomSheetBehavior.from(it).apply {
                    skipCollapsed = true
                    state = BottomSheetBehavior.STATE_EXPANDED
                }
            }
        }
        dialog.show()
        return Handle(dialog, optionAdapter)
    }

    class OptionAdapter(
        initial: List<PlayerTrackOption>,
        private val onClick: (PlayerTrackOption) -> Unit
    ) : RecyclerView.Adapter<OptionAdapter.VH>() {

        private var items: List<PlayerTrackOption> = initial

        @android.annotation.SuppressLint("NotifyDataSetChanged")
        fun submit(options: List<PlayerTrackOption>) {
            items = options
            notifyDataSetChanged()
        }

        class VH(view: View) : RecyclerView.ViewHolder(view) {
            val label: TextView = view.findViewById(R.id.sheetOptionLabel)
            val check: ImageView = view.findViewById(R.id.sheetOptionCheck)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = VH(
            LayoutInflater.from(parent.context).inflate(R.layout.item_portrait_sheet_option, parent, false)
        )

        override fun onBindViewHolder(holder: VH, position: Int) {
            val option = items[position]
            holder.label.text = option.label
            holder.label.setTextColor(
                if (option.isSelected) Color.parseColor("#46A46A") else Color.WHITE
            )
            holder.check.isVisible = option.isSelected
            holder.itemView.setOnClickListener { onClick(option) }
        }

        override fun getItemCount() = items.size
    }
}
