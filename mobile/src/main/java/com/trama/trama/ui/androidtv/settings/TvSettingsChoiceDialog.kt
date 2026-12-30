package com.trama.trama.ui.androidtv.settings

import android.content.Context
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.trama.trama.R

/**
 * Diálogo de elección TV: filas grandes, focus visible, ↑↓ + OK.
 * Sustituye MaterialAlertDialogBuilder.setItems en flujos de Opciones TV.
 */
object TvSettingsChoiceDialog {

    fun show(
        context: Context,
        title: CharSequence,
        options: List<CharSequence>,
        onSelected: (Int) -> Unit
    ): AlertDialog {
        val content = LayoutInflater.from(context).inflate(R.layout.dialog_tv_settings_choice, null)
        val titleView = content.findViewById<TextView>(R.id.tvTvChoiceTitle)
        val list = content.findViewById<RecyclerView>(R.id.rvTvChoiceOptions)
        titleView.text = title

        lateinit var dialog: AlertDialog
        val adapter = ChoiceAdapter(options) { index ->
            dialog.dismiss()
            onSelected(index)
        }
        list.layoutManager = LinearLayoutManager(context)
        list.adapter = adapter
        list.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS

        dialog = MaterialAlertDialogBuilder(context)
            .setView(content)
            .setCancelable(true)
            .create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.setOnShowListener {
            list.post {
                list.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus()
            }
        }
        dialog.show()
        return dialog
    }

    private class ChoiceAdapter(
        private val options: List<CharSequence>,
        private val onSelected: (Int) -> Unit
    ) : RecyclerView.Adapter<ChoiceAdapter.Holder>() {

        class Holder(view: View) : RecyclerView.ViewHolder(view) {
            val label: TextView = view.findViewById(R.id.tvTvChoiceLabel)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_tv_settings_choice, parent, false)
            return Holder(view)
        }

        override fun getItemCount(): Int = options.size

        override fun onBindViewHolder(holder: Holder, position: Int) {
            holder.label.text = options[position]
            holder.itemView.isFocusable = true
            holder.itemView.isFocusableInTouchMode = true
            holder.itemView.isClickable = true
            holder.itemView.setOnClickListener { onSelected(position) }
            holder.itemView.setOnKeyListener { _, keyCode, event ->
                if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
                when (keyCode) {
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                        onSelected(position)
                        true
                    }
                    else -> false
                }
            }
        }
    }
}
