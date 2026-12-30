package com.trama.trama.ui.androidtv.viewholder

import com.trama.trama.ui.common.extensions.clearGlideSafely
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.bumptech.glide.request.RequestOptions
import com.trama.trama.R
import com.trama.trama.core.util.PerfTrace
import com.trama.trama.databinding.ItemTvChannelCardBinding
import com.trama.trama.ui.androidtv.navigation.TvDpadNavigation
import com.trama.trama.ui.content.model.LiveProgramRefreshScheduler
import com.trama.trama.ui.content.model.TvProgram
import com.trama.trama.ui.content.model.TvProgramSchedule
import com.trama.trama.ui.home.HomeLiveTimeFormatter
import com.trama.trama.ui.home.model.HomeSliderItem
import java.util.Calendar

/**
 * Tarjeta de canal en vivo para el slider TV. Mismo cálculo de progreso horario que
 * [com.trama.trama.ui.home.adapter.HomeSliderAdapter.SliderViewHolder] (móvil) — cálculo de
 * presentación, no lógica de negocio — con un intervalo de refresco más largo (el progreso
 * avanza en minutos, no hace falta actualizarlo cada segundo).
 */
class TvChannelCardViewHolder(
    private val binding: ItemTvChannelCardBinding,
    private val onClick: (HomeSliderItem) -> Unit,
    private val onNavigateToTop: (() -> Boolean)? = null,
    private val onNavigateToMenu: (() -> Unit)? = null,
    private val onEndReached: (() -> Boolean)? = null
) : RecyclerView.ViewHolder(binding.root) {

    private val handler = Handler(Looper.getMainLooper())
    private var progressRunnable: Runnable? = null
    private var boundItem: HomeSliderItem? = null
    private var displayedProgram: TvProgram? = null
    /** Dispara exactamente cuando cambia el programa en antena, en vez de sondear a intervalo
     * fijo (con el sondeo anterior de 60s el retraso dependía de en qué momento del minuto se
     * entraba a Inicio — hasta 59s de diferencia entre dos entradas — ver
     * [LiveProgramRefreshScheduler]). */
    private val programRefresher = LiveProgramRefreshScheduler { onProgramBoundaryReached() }

    init {
        binding.root.setOnFocusChangeListener { view, hasFocus ->
            val scale = if (hasFocus) FOCUS_SCALE else 1f
            view.animate().scaleX(scale).scaleY(scale).setDuration(FOCUS_ANIM_DURATION_MS).start()
        }
        binding.root.setOnClickListener { boundItem?.let(onClick) }
        binding.root.setOnKeyListener { _, keyCode, event ->
            TvDpadNavigation.handleHorizontalRowKey(
                viewHolder = this,
                keyCode = keyCode,
                event = event,
                onNavigateToTop = onNavigateToTop,
                onNavigateToMenu = onNavigateToMenu,
                onEndReached = onEndReached
            )
        }
    }

    fun bind(item: HomeSliderItem) {
        boundItem = item
        clearProgressUpdates()

        if (item.imageUrl.isBlank()) {
            binding.channelLogo.clearGlideSafely()
            binding.channelLogo.setImageResource(R.drawable.image_not_found)
        } else {
            PerfTrace.mark("CHANNEL_LOGO_GLIDE_LOAD_REQUEST", "url=${item.imageUrl}") // INSTRUMENTACIÓN TEMPORAL
            Glide.with(binding.root.context)
                .load(item.imageUrl)
                .apply(RequestOptions().fitCenter().error(R.drawable.image_not_found).dontAnimate())
                .listener(PerfTrace.glideListener("CHANNEL_LOGO_TV")) // INSTRUMENTACIÓN TEMPORAL
                .into(binding.channelLogo)
        }

        applyCurrentProgram(item, forceRepaint = true)
        scheduleNextProgramBoundary(item)
        scheduleProgressUpdates(item)
    }

    fun clear() {
        clearProgressUpdates()
        boundItem = null
        binding.channelLogo.clearGlideSafely()
    }

    private fun clearProgressUpdates() {
        progressRunnable?.let(handler::removeCallbacks)
        progressRunnable = null
        programRefresher.cancel()
        displayedProgram = null
    }

    private fun onProgramBoundaryReached() {
        val item = boundItem ?: return
        applyCurrentProgram(item, forceRepaint = true)
        scheduleNextProgramBoundary(item)
    }

    /** Programa el próximo repintado para el instante exacto en que cambia lo que hay que
     * mostrar: el fin del programa actualmente mostrado, o el inicio del siguiente si ahora
     * mismo no hay ninguno emitiendo (hueco en la EPG). */
    private fun scheduleNextProgramBoundary(item: HomeSliderItem) {
        if (item.programs.isEmpty()) {
            programRefresher.cancel()
            return
        }
        val now = System.currentTimeMillis()
        val boundary = displayedProgram?.endTime
            ?: TvProgramSchedule.nextProgramAfter(item.programs, now)?.startTime
        if (boundary == null) {
            programRefresher.cancel()
            return
        }
        programRefresher.schedule(boundary)
    }

    /** Recalcula qué programa toca "ahora" a partir de [HomeSliderItem.programs] (misma lógica
     * que móvil/TV/guía/reproductor, ver [TvProgramSchedule]) en vez de quedarse con el
     * título/hora horneados al cargar la fila. */
    private fun applyCurrentProgram(item: HomeSliderItem, forceRepaint: Boolean) {
        if (item.programs.isEmpty()) {
            if (forceRepaint) {
                displayedProgram = null
                binding.channelTitle.text = item.title
                binding.channelTime.text = item.time
                binding.channelTitle.isSelected = binding.channelTitle.text.length > 13
                setProgressWidth(calculateProgress(item.time))
            }
            return
        }

        val current = TvProgramSchedule.programAt(item.programs, System.currentTimeMillis())
        if (!forceRepaint && current == displayedProgram) return

        displayedProgram = current
        val resolvedTitle = current?.name?.takeIf { it.isNotBlank() } ?: item.channelName
        val resolvedTime = current?.let { HomeLiveTimeFormatter.formatRange(it.startTime, it.endTime) }.orEmpty()
        binding.channelTitle.text = resolvedTitle
        binding.channelTime.text = resolvedTime
        binding.channelTitle.isSelected = binding.channelTitle.text.length > 13
        setProgressWidth(currentProgress(resolvedTime))
    }

    /** Puramente cosmético: mueve la barra de progreso dentro del programa ya mostrado. El
     * cambio de programa en sí lo dispara [programRefresher] en el instante exacto, no este
     * tick (progreso en minutos, no hace falta más frecuencia). */
    private fun scheduleProgressUpdates(item: HomeSliderItem) {
        if (item.time.isBlank() && item.programs.isEmpty()) return
        progressRunnable = object : Runnable {
            override fun run() {
                setProgressWidth(currentProgress(binding.channelTime.text.toString()))
                handler.postDelayed(this, PROGRESS_UPDATE_MS)
            }
        }
        handler.postDelayed(progressRunnable!!, PROGRESS_UPDATE_MS)
    }

    private fun setProgressWidth(progressPercent: Int) {
        val track = binding.channelProgressFill.parent as? View ?: return
        track.post {
            val totalWidth = track.width
            if (totalWidth <= 0) return@post
            val params = binding.channelProgressFill.layoutParams
            params.width = (totalWidth * progressPercent / 100).coerceAtLeast(0)
            binding.channelProgressFill.layoutParams = params
        }
    }

    /** Progreso del programa mostrado. Usa las marcas de tiempo reales (así un programa de
     * 00:00 a 00:00 del día siguiente, o de más de 24 h, se calcula bien); el texto
     * "HH:mm - HH:mm" solo sirve de respaldo cuando no hay programa resuelto. */
    private fun currentProgress(timeRange: String): Int {
        val program = displayedProgram
        if (program != null && program.endTime > program.startTime) {
            val now = System.currentTimeMillis()
            if (now !in program.startTime until program.endTime) return 0
            return ((now - program.startTime) * 100 / (program.endTime - program.startTime)).toInt()
        }
        return calculateProgress(timeRange)
    }

    private fun calculateProgress(timeRange: String): Int {
        val times = timeRange.split(" - ")
        if (times.size != 2) return 0
        val startTime = parseTimeToMinutes(times[0])
        var endTime = parseTimeToMinutes(times[1])
        // Fin <= inicio: cruza la medianoche (22:00-02:00) o dura un día entero (00:00-00:00).
        if (endTime <= startTime) endTime += MINUTES_IN_DAY

        val currentTime = getCurrentTimeInMinutes()
        val adjustedCurrentTime = if (currentTime < startTime) currentTime + MINUTES_IN_DAY else currentTime

        if (adjustedCurrentTime in startTime..endTime) {
            val elapsed = adjustedCurrentTime - startTime
            val total = endTime - startTime
            return ((elapsed / total.toFloat()) * 100).toInt()
        }
        return 0
    }

    private fun parseTimeToMinutes(time: String): Int {
        val parts = time.split(":").map { it.trim().toIntOrNull() ?: 0 }
        if (parts.size < 2) return 0
        return parts[0] * 60 + parts[1]
    }

    private fun getCurrentTimeInMinutes(): Int {
        val now = Calendar.getInstance()
        return now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
    }

    companion object {
        private const val FOCUS_SCALE = 1.05f
        private const val FOCUS_ANIM_DURATION_MS = 110L
        private const val PROGRESS_UPDATE_MS = 60_000L
        private const val MINUTES_IN_DAY = 24 * 60

        fun from(
            parent: ViewGroup,
            onClick: (HomeSliderItem) -> Unit,
            onNavigateToTop: (() -> Boolean)? = null,
            onNavigateToMenu: (() -> Unit)? = null,
            onEndReached: (() -> Boolean)? = null
        ): TvChannelCardViewHolder {
            val inflater = LayoutInflater.from(parent.context)
            val binding = ItemTvChannelCardBinding.inflate(inflater, parent, false)
            return TvChannelCardViewHolder(binding, onClick, onNavigateToTop, onNavigateToMenu, onEndReached)
        }
    }
}
