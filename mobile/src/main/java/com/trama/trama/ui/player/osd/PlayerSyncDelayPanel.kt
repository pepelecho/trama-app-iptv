package com.trama.trama.ui.player.osd

import android.view.View
import android.widget.ImageButton
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.view.isVisible
import com.trama.trama.R
import com.trama.trama.player.model.PlaybackSyncDelay

class PlayerSyncDelayPanel(
    private val panel: View
) {
    private val titleView: TextView = panel.findViewById(R.id.syncDelayTitle)
    private val valueView: TextView = panel.findViewById(R.id.syncDelayValue)
    private val seekBar: SeekBar = panel.findViewById(R.id.syncDelaySeekBar)
    private val btnMinus: ImageButton = panel.findViewById(R.id.btnSyncDelayMinus)
    private val btnPlus: ImageButton = panel.findViewById(R.id.btnSyncDelayPlus)
    private val btnReset: ImageButton = panel.findViewById(R.id.btnSyncDelayReset)

    private var onApply: (Long) -> Unit = {}
    private var suppressSeekCallback = false
    private var listenersAttached = false

    init {
        seekBar.max = PlaybackSyncDelay.SEEK_BAR_MAX
    }

    fun bind(onInteraction: () -> Unit) {
        if (listenersAttached) return
        listenersAttached = true

        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (suppressSeekCallback || !fromUser) return
                applyDelay(PlaybackSyncDelay.delayMsFromProgress(progress))
                onInteraction()
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                onInteraction()
            }
        })

        btnMinus.setOnClickListener {
            val next = PlaybackSyncDelay.stepDelayMs(currentDelayMs(), -1)
            applyDelay(next)
            onInteraction()
        }

        btnPlus.setOnClickListener {
            val next = PlaybackSyncDelay.stepDelayMs(currentDelayMs(), 1)
            applyDelay(next)
            onInteraction()
        }

        btnReset.setOnClickListener {
            applyDelay(0L)
            onInteraction()
        }
    }

    fun show(titleRes: Int, delayMs: Long, onApply: (Long) -> Unit) {
        this.onApply = onApply
        titleView.setText(titleRes)
        updateUi(delayMs)
    }

    fun hide() {
        panel.isVisible = false
    }

    /**
     * Solo TV: al abrir el panel hay que dar foco inicial a un control, si no el D-pad no tiene
     * nada que mover y no se puede pulsar ± ni el reset (dispatchKeyEvent del overlay no gestiona
     * las teclas de estos menús — delega en el focusSearch por defecto, que necesita un punto de
     * partida). Se enfoca `−` (extremo izquierdo) para no "atrapar" al usuario en la SeekBar.
     */
    fun focusInitialForTv() {
        panel.post { btnMinus.requestFocus() }
    }

    private fun currentDelayMs(): Long =
        PlaybackSyncDelay.delayMsFromProgress(seekBar.progress)

    private fun applyDelay(delayMs: Long) {
        val clamped = PlaybackSyncDelay.coerceDelayMs(delayMs)
        onApply(clamped)
        updateUi(clamped)
    }

    private fun updateUi(delayMs: Long) {
        val clamped = PlaybackSyncDelay.coerceDelayMs(delayMs)
        valueView.text = PlaybackSyncDelay.formatDelay(panel.context, clamped)
        suppressSeekCallback = true
        seekBar.progress = PlaybackSyncDelay.progressFromDelayMs(clamped)
        suppressSeekCallback = false
    }
}
