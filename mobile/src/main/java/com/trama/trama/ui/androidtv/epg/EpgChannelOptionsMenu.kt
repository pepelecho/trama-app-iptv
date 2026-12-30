package com.trama.trama.ui.androidtv.epg

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Rect
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.trama.trama.R
import com.trama.trama.data.local.ChannelOptionsStore
import com.trama.trama.ui.androidtv.epg.render.EpgCanvasView
import com.trama.trama.ui.androidtv.settings.TvSettingsChoiceDialog
import com.trama.trama.ui.channel.ChannelAudioDecoderOverrideOptions
import com.trama.trama.ui.channel.ChannelDecoderOverrideOptions
import com.trama.trama.ui.channel.ChannelEpgOffsetOptions
import com.trama.trama.ui.channel.ChannelExternalPlayerOverrideOptions
import com.trama.trama.ui.channel.ChannelPlayerEngineOverrideOptions
import com.trama.trama.ui.content.model.TvChannel

/**
 * "Editor de opciones del canal" en la guía TV: doble click en OK sobre cualquier programa
 * ([EpgGuideFragment]), gobernado por AppConfig.disableChannelOptionsEditor. Mismas 5 opciones y el
 * mismo [ChannelOptionsStore] que el diálogo de móvil ([com.trama.trama.ui.channel.ChannelOptionsDialog]) --
 * solo cambia la presentación (popup anclado con filas D-pad + [TvSettingsChoiceDialog] por fila,
 * en vez de controles segmentados táctiles).
 */
object EpgChannelOptionsMenu {

    // Sin parent real: es el contenido de un PopupWindow que todavía no existe cuando se infla.
    @SuppressLint("InflateParams")
    fun show(
        activity: Activity,
        anchor: View,
        anchorRect: Rect,
        channel: TvChannel,
        store: ChannelOptionsStore,
        onEpgOffsetChanged: () -> Unit = {}
    ) {
        val channelId = channel.optionsKey
        val ctx = activity

        val content = LayoutInflater.from(ctx).inflate(R.layout.popup_epg_channel_options, null)
        val titleView = content.findViewById<TextView>(R.id.epgChannelOptionsMenuTitle)
        val engineRow = content.findViewById<LinearLayout>(R.id.epgChannelOptionsRowPlayerEngine)
        val videoRow = content.findViewById<LinearLayout>(R.id.epgChannelOptionsRowVideoDecoder)
        val audioRow = content.findViewById<LinearLayout>(R.id.epgChannelOptionsRowAudioDecoder)
        val externalRow = content.findViewById<LinearLayout>(R.id.epgChannelOptionsRowExternalPlayer)
        val epgOffsetRow = content.findViewById<LinearLayout>(R.id.epgChannelOptionsRowEpgOffset)
        val engineValue = content.findViewById<TextView>(R.id.epgChannelOptionsValuePlayerEngine)
        val videoValue = content.findViewById<TextView>(R.id.epgChannelOptionsValueVideoDecoder)
        val audioValue = content.findViewById<TextView>(R.id.epgChannelOptionsValueAudioDecoder)
        val externalValue = content.findViewById<TextView>(R.id.epgChannelOptionsValueExternalPlayer)
        val epgOffsetValue = content.findViewById<TextView>(R.id.epgChannelOptionsValueEpgOffset)

        titleView.text = channel.name

        val popup = PopupWindow(content, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, true).apply {
            isOutsideTouchable = true
            setBackgroundDrawable(ContextCompat.getDrawable(ctx, R.drawable.epg_day_popup_background))
            elevation = 8f * ctx.resources.displayMetrics.density
        }

        fun renderEngine() {
            engineValue.text = ChannelPlayerEngineOverrideOptions.labels(ctx)[ChannelPlayerEngineOverrideOptions.indexOf(store.getPlayerEngineOverride(channelId))]
        }
        fun renderVideo() {
            videoValue.text = ChannelDecoderOverrideOptions.labels(ctx)[ChannelDecoderOverrideOptions.indexOf(store.getVideoDecoderOverride(channelId))]
        }
        fun renderAudio() {
            audioValue.text = ChannelAudioDecoderOverrideOptions.labels(ctx)[ChannelAudioDecoderOverrideOptions.indexOf(store.getAudioDecoderOverride(channelId))]
        }
        fun renderExternal() {
            externalValue.text = ChannelExternalPlayerOverrideOptions.labels(ctx)[ChannelExternalPlayerOverrideOptions.indexOf(store.getExternalPlayerOverride(channelId))]
        }
        fun renderEpgOffset() {
            epgOffsetValue.text = ChannelEpgOffsetOptions.label(ctx, store.getEpgOffsetMinutes(channelId))
        }
        renderEngine()
        renderVideo()
        renderAudio()
        renderExternal()
        renderEpgOffset()

        fun activate(row: View, onActivate: () -> Unit) {
            row.setOnClickListener { onActivate() }
            row.setOnKeyListener { _, keyCode, event ->
                if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
                when (keyCode) {
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> { onActivate(); true }
                    else -> false
                }
            }
        }

        activate(engineRow) {
            popup.dismiss()
            TvSettingsChoiceDialog.show(
                context = ctx,
                title = ctx.getString(R.string.channel_options_player_engine_label),
                options = ChannelPlayerEngineOverrideOptions.labels(ctx)
            ) { index -> store.setPlayerEngineOverride(channelId, ChannelPlayerEngineOverrideOptions.valueAt(index)) }
        }
        activate(videoRow) {
            popup.dismiss()
            TvSettingsChoiceDialog.show(
                context = ctx,
                title = ctx.getString(R.string.channel_options_video_decoder_label),
                options = ChannelDecoderOverrideOptions.labels(ctx)
            ) { index -> store.setVideoDecoderOverride(channelId, ChannelDecoderOverrideOptions.valueAt(index)) }
        }
        activate(audioRow) {
            popup.dismiss()
            TvSettingsChoiceDialog.show(
                context = ctx,
                title = ctx.getString(R.string.channel_options_audio_decoder_label),
                options = ChannelAudioDecoderOverrideOptions.labels(ctx)
            ) { index -> store.setAudioDecoderOverride(channelId, ChannelAudioDecoderOverrideOptions.valueAt(index)) }
        }
        activate(externalRow) {
            popup.dismiss()
            TvSettingsChoiceDialog.show(
                context = ctx,
                title = ctx.getString(R.string.channel_options_external_player_label),
                options = ChannelExternalPlayerOverrideOptions.labels(ctx)
            ) { index -> store.setExternalPlayerOverride(channelId, ChannelExternalPlayerOverrideOptions.valueAt(index)) }
        }
        activate(epgOffsetRow) {
            popup.dismiss()
            val labels = ChannelEpgOffsetOptions.MINUTES.map { ChannelEpgOffsetOptions.label(ctx, it) }
            TvSettingsChoiceDialog.show(
                context = ctx,
                title = ctx.getString(R.string.channel_options_epg_offset_label),
                options = labels
            ) { index ->
                store.setEpgOffsetMinutes(channelId, ChannelEpgOffsetOptions.minutesAt(index))
                onEpgOffsetChanged()
            }
        }

        // Misma posición que EpgProgramActionsMenu: encima y ligeramente a la izquierda de la
        // celda del programa activado.
        content.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val popupHeight = content.measuredHeight
        val loc = IntArray(2)
        anchor.getLocationOnScreen(loc)
        val density = ctx.resources.displayMetrics.density
        val gapPx = (8 * density).toInt()
        val leftOffsetPx = (24 * density).toInt()
        // Mínimo: inicio de la zona de programas (+ margen), como en EpgProgramActionsMenu.
        val minX = loc[0] + ((anchor as? EpgCanvasView)?.programAreaLeftPx() ?: 0) + gapPx
        val x = (loc[0] + anchorRect.left - leftOffsetPx).coerceAtLeast(minX)
        val y = (loc[1] + anchorRect.top - popupHeight - gapPx).coerceAtLeast(0)
        popup.showAtLocation(anchor, Gravity.NO_GRAVITY, x, y)
        engineRow.requestFocus()
    }
}
