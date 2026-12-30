package com.trama.trama.ui.player.osd

import android.content.Context
import android.view.LayoutInflater
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.trama.trama.R

object PlayerSettingsDialog {

    enum class Option {
        ASPECT_RATIO,
        VIDEO_TRACK,
        AUDIO_TRACK,
        SLEEP_TIMER
    }

    fun show(
        context: Context,
        onOptionSelected: (Option) -> Unit
    ) {
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val padding = (8 * context.resources.displayMetrics.density).toInt()
            setPadding(0, padding, 0, padding)
        }

        val options = listOf(
            OptionRow(R.drawable.ph_aspect, R.string.player_menu_aspect, Option.ASPECT_RATIO),
            OptionRow(R.drawable.ph_video, R.string.player_menu_video, Option.VIDEO_TRACK),
            OptionRow(R.drawable.ph_audio, R.string.player_menu_audio, Option.AUDIO_TRACK),
            OptionRow(R.drawable.ph_clock, R.string.player_sleep_timer, Option.SLEEP_TIMER)
        )

        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.player_settings)
            .setView(content)
            .create()

        options.forEach { row ->
            val itemView = LayoutInflater.from(context)
                .inflate(R.layout.item_player_settings_option, content, false)
            itemView.findViewById<ImageView>(R.id.settingsOptionIcon)
                .setImageResource(row.iconRes)
            itemView.findViewById<TextView>(R.id.settingsOptionLabel)
                .setText(row.labelRes)
            itemView.setOnClickListener {
                dialog.dismiss()
                onOptionSelected(row.option)
            }
            content.addView(itemView)
        }

        dialog.show()
    }

    private data class OptionRow(
        @DrawableRes val iconRes: Int,
        @StringRes val labelRes: Int,
        val option: Option
    )
}
