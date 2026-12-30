package com.trama.trama.ui.player.osd

import android.content.Context
import android.view.LayoutInflater
import android.widget.TextView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.trama.trama.R

object PlayerProgramInfoDialog {

    fun show(
        context: Context,
        title: String,
        description: String
    ) {
        val content = LayoutInflater.from(context)
            .inflate(R.layout.dialog_player_program_info, null, false)
        content.findViewById<TextView>(R.id.programInfoTitle).text = title
        content.findViewById<TextView>(R.id.programInfoDescription).text =
            description.ifBlank { context.getString(R.string.player_program_info_empty) }

        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.player_program_info)
            .setView(content)
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }
}
