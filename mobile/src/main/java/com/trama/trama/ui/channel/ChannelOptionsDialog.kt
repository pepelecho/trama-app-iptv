package com.trama.trama.ui.channel

import android.content.Context
import android.view.LayoutInflater
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.trama.trama.R
import com.trama.trama.TramaApplication
import com.trama.trama.data.local.ChannelOptionsStore
import com.trama.trama.ui.content.model.TvChannel

/**
 * "Opciones de canal": decodificador de vídeo/audio, reproductor externo y desplazamiento de EPG
 * por canal — todo se guarda al momento en [ChannelOptionsStore], igual que el resto de ajustes
 * de la app (sin botón "Guardar" aparte).
 */
object ChannelOptionsDialog {

    fun show(context: Context, channel: TvChannel, onEpgOffsetChanged: () -> Unit = {}) {
        val channelId = channel.optionsKey
        val store = TramaApplication.from(context).container.channelOptionsStore

        val content = LayoutInflater.from(context).inflate(R.layout.dialog_channel_options, null)
        val channelLabel = content.findViewById<TextView>(R.id.tvChannelOptionsChannel)
        val playerEngineGroup = content.findViewById<LinearLayout>(R.id.groupChannelOptionsPlayerEngine)
        val videoDecoderGroup = content.findViewById<LinearLayout>(R.id.groupChannelOptionsVideoDecoder)
        val audioDecoderGroup = content.findViewById<LinearLayout>(R.id.groupChannelOptionsAudioDecoder)
        val externalPlayerGroup = content.findViewById<LinearLayout>(R.id.groupChannelOptionsExternalPlayer)
        val epgOffsetValue = content.findViewById<TextView>(R.id.tvChannelOptionsEpgOffsetValue)
        val epgOffsetMinus = content.findViewById<ImageButton>(R.id.btnChannelOptionsEpgOffsetMinus)
        val epgOffsetPlus = content.findViewById<ImageButton>(R.id.btnChannelOptionsEpgOffsetPlus)
        val closeButton = content.findViewById<ImageButton>(R.id.btnChannelOptionsClose)

        channelLabel.text = channel.name

        bindSegmentGroup(
            group = playerEngineGroup,
            labels = ChannelPlayerEngineOverrideOptions.labels(context),
            selectedIndex = ChannelPlayerEngineOverrideOptions.indexOf(store.getPlayerEngineOverride(channelId))
        ) { index ->
            store.setPlayerEngineOverride(channelId, ChannelPlayerEngineOverrideOptions.valueAt(index))
        }

        bindSegmentGroup(
            group = videoDecoderGroup,
            labels = ChannelDecoderOverrideOptions.labels(context),
            selectedIndex = ChannelDecoderOverrideOptions.indexOf(store.getVideoDecoderOverride(channelId))
        ) { index ->
            store.setVideoDecoderOverride(channelId, ChannelDecoderOverrideOptions.valueAt(index))
        }

        bindSegmentGroup(
            group = audioDecoderGroup,
            labels = ChannelAudioDecoderOverrideOptions.labels(context),
            selectedIndex = ChannelAudioDecoderOverrideOptions.indexOf(store.getAudioDecoderOverride(channelId))
        ) { index ->
            store.setAudioDecoderOverride(channelId, ChannelAudioDecoderOverrideOptions.valueAt(index))
        }

        bindSegmentGroup(
            group = externalPlayerGroup,
            labels = ChannelExternalPlayerOverrideOptions.labels(context),
            selectedIndex = ChannelExternalPlayerOverrideOptions.indexOf(store.getExternalPlayerOverride(channelId))
        ) { index ->
            store.setExternalPlayerOverride(channelId, ChannelExternalPlayerOverrideOptions.valueAt(index))
        }

        var epgOffsetIndex = ChannelEpgOffsetOptions.indexOf(store.getEpgOffsetMinutes(channelId))
        fun renderEpgOffset() {
            val minutes = ChannelEpgOffsetOptions.minutesAt(epgOffsetIndex)
            epgOffsetValue.text = ChannelEpgOffsetOptions.label(context, minutes)
            epgOffsetMinus.isEnabled = epgOffsetIndex > 0
            epgOffsetMinus.alpha = if (epgOffsetMinus.isEnabled) 1f else 0.35f
            epgOffsetPlus.isEnabled = epgOffsetIndex < ChannelEpgOffsetOptions.MINUTES.lastIndex
            epgOffsetPlus.alpha = if (epgOffsetPlus.isEnabled) 1f else 0.35f
        }
        renderEpgOffset()
        epgOffsetMinus.setOnClickListener {
            if (epgOffsetIndex <= 0) return@setOnClickListener
            epgOffsetIndex--
            store.setEpgOffsetMinutes(channelId, ChannelEpgOffsetOptions.minutesAt(epgOffsetIndex))
            renderEpgOffset()
            onEpgOffsetChanged()
        }
        epgOffsetPlus.setOnClickListener {
            if (epgOffsetIndex >= ChannelEpgOffsetOptions.MINUTES.lastIndex) return@setOnClickListener
            epgOffsetIndex++
            store.setEpgOffsetMinutes(channelId, ChannelEpgOffsetOptions.minutesAt(epgOffsetIndex))
            renderEpgOffset()
            onEpgOffsetChanged()
        }

        val dialog = MaterialAlertDialogBuilder(context)
            .setView(content)
            .setCancelable(true)
            .create()

        closeButton.setOnClickListener { dialog.dismiss() }
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.show()
    }

    /** Construye un control segmentado de 2-3 opciones dentro de [group], estilo iOS/Material moderno. */
    private fun bindSegmentGroup(
        group: LinearLayout,
        labels: List<String>,
        selectedIndex: Int,
        onSelected: (Int) -> Unit
    ) {
        group.removeAllViews()
        val context = group.context
        val segments = labels.mapIndexed { index, label ->
            val segment = LayoutInflater.from(context)
                .inflate(R.layout.item_channel_options_segment, group, false) as TextView
            segment.text = label
            (segment.layoutParams as LinearLayout.LayoutParams).weight = 1f
            group.addView(segment)
            segment
        }

        fun applySelection(selected: Int) {
            segments.forEachIndexed { index, segment ->
                val isSelected = index == selected
                segment.setBackgroundResource(
                    if (isSelected) {
                        R.drawable.bg_channel_option_segment_selected
                    } else {
                        R.drawable.bg_channel_option_segment_unselected
                    }
                )
                segment.setTextColor(
                    context.getColor(if (isSelected) R.color.black else R.color.text_secondary)
                )
            }
        }

        segments.forEachIndexed { index, segment ->
            segment.setOnClickListener {
                applySelection(index)
                onSelected(index)
            }
        }
        applySelection(selectedIndex)
    }
}
