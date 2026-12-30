package com.trama.trama.ui.home.adapter

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.bumptech.glide.request.RequestOptions
import com.trama.trama.R
import com.trama.trama.core.util.PerfTrace
import com.trama.trama.core.util.findFragmentActivity
import com.trama.trama.ui.content.model.LiveProgramRefreshScheduler
import com.trama.trama.ui.content.model.TvProgram
import com.trama.trama.ui.content.model.TvProgramSchedule
import com.trama.trama.ui.home.HomeLiveTimeFormatter
import com.trama.trama.ui.home.model.HomeSliderItem
import java.util.Calendar

class HomeSliderAdapter(
    items: List<HomeSliderItem> = emptyList(),
    private val onChannelClick: ((HomeSliderItem) -> Unit)? = null
) : RecyclerView.Adapter<HomeSliderAdapter.SliderViewHolder>() {

    private val items = items.toMutableList()

    @SuppressLint("NotifyDataSetChanged")
    fun submitItems(newItems: List<HomeSliderItem>) {
        items.clear()
        items.addAll(newItems)
        notifyDataSetChanged()
    }

    fun appendItems(newItems: List<HomeSliderItem>) {
        if (newItems.isEmpty()) return
        val start = items.size
        items.addAll(newItems)
        notifyItemRangeInserted(start, newItems.size)
    }

    fun updateItems(newItems: List<HomeSliderItem>, fromIndex: Int = 0) {
        newItems.forEachIndexed { index, item ->
            val position = fromIndex + index
            if (position !in items.indices) return@forEachIndexed
            val previous = items[position]
            items[position] = item
            if (previous.imageUrl == item.imageUrl) {
                notifyItemChanged(position, PAYLOAD_CONTENT)
            } else {
                notifyItemChanged(position)
            }
        }
    }

    fun hasRealContent(): Boolean = items.any { !it.isPlaceholder }

    fun itemAt(position: Int): HomeSliderItem? = items.getOrNull(position)

    /** Copia de los canales ya cargados en memoria — usada para sembrar la lista de zapeo del
     * reproductor sin esperar a que loadAllZapChannels() recorra todo el catálogo. */
    fun currentItems(): List<HomeSliderItem> = items.toList()

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SliderViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_slider, parent, false)
        return SliderViewHolder(view, onChannelClick)
    }

    override fun onBindViewHolder(holder: SliderViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun onBindViewHolder(holder: SliderViewHolder, position: Int, payloads: MutableList<Any>) {
        if (payloads.contains(PAYLOAD_CONTENT)) {
            holder.updateContent(items[position])
        } else {
            super.onBindViewHolder(holder, position, payloads)
        }
    }

    override fun getItemCount(): Int = items.size

    override fun onViewRecycled(holder: SliderViewHolder) {
        holder.clear()
        super.onViewRecycled(holder)
    }

    class SliderViewHolder(
        itemView: View,
        private val onChannelClick: ((HomeSliderItem) -> Unit)?
    ) : RecyclerView.ViewHolder(itemView) {
        private val title: TextView = itemView.findViewById(R.id.slider_title)
        private val time: TextView = itemView.findViewById(R.id.slider_time)
        private val image: ImageView = itemView.findViewById(R.id.slider_image)
        private val progressBarFill: View = itemView.findViewById(R.id.progress_bar_fill)
        private val handler = Handler(Looper.getMainLooper())
        private var progressRunnable: Runnable? = null
        private var boundImageUrl: String? = null
        private var boundItem: HomeSliderItem? = null
        private var displayedProgram: TvProgram? = null
        /** Dispara exactamente cuando cambia el programa en antena, en vez de sondear a
         * intervalo fijo (eso hacía que el retraso dependiera de en qué momento se entraba a
         * Inicio — ver [LiveProgramRefreshScheduler]). */
        private val programRefresher = LiveProgramRefreshScheduler { onProgramBoundaryReached() }
        private val logoSizePx: Int by lazy {
            itemView.resources.getDimensionPixelSize(R.dimen.home_live_channel_logo_size)
        }

        fun bind(item: HomeSliderItem) {
            clearTransientState()

            if (item.isPlaceholder) {
                boundImageUrl = null
                title.text = ""
                time.text = ""
                title.isVisible = false
                time.isVisible = false
                Glide.with(itemView.context).clear(image)
                image.setImageDrawable(null)
                image.alpha = 0.35f
                setProgressBarWidth(0, animate = false)
                itemView.alpha = 0.55f
                itemView.isClickable = false
                return
            }

            itemView.alpha = 1f
            itemView.isClickable = true
            image.alpha = 1f
            title.isVisible = true
            time.isVisible = true
            bindImage(item.imageUrl)
            updateContent(item)
            itemView.setOnClickListener {
                if (!item.isPlaceholder) {
                    onChannelClick?.invoke(item)
                }
            }
        }

        fun updateContent(item: HomeSliderItem) {
            boundItem = item
            applyCurrentProgram(item, forceRepaint = true)
            scheduleNextProgramBoundary(item)
            scheduleProgressUpdates(item)
            // Re-fija el listener con el `item` actual: la actualización por payload (misma
            // imageUrl que el elemento anterior en esta posición) no pasa por bind(), así que sin
            // esto el click seguía disparando con el canal capturado en el bind original — si esa
            // posición había pasado a representar otro canal con el mismo logo (p. ej. el mismo
            // canal duplicado en dos playlists), se reproducía el canal equivocado.
            itemView.setOnClickListener {
                if (!item.isPlaceholder) {
                    onChannelClick?.invoke(item)
                }
            }
        }

        fun clear() {
            clearTransientState()
            boundImageUrl = null
            itemView.setOnClickListener(null)
            if (canUseGlide()) Glide.with(itemView.context).clear(image)
        }

        private fun clearTransientState() {
            progressRunnable?.let { handler.removeCallbacks(it) }
            progressRunnable = null
            programRefresher.cancel()
            boundItem = null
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

        /** Recalcula qué programa toca "ahora" a partir de [HomeSliderItem.programs] (misma
         * lógica que TV/guía/reproductor, ver [TvProgramSchedule]) — evita que el slider se quede
         * congelado con el primer programa que se resolvió al cargar. */
        private fun applyCurrentProgram(item: HomeSliderItem, forceRepaint: Boolean) {
            if (item.programs.isEmpty()) {
                if (forceRepaint) {
                    displayedProgram = null
                    title.text = item.title
                    time.text = item.time
                    title.isSelected = title.text.length > 13
                    setProgressBarWidth(calculateProgress(item.time), animate = false)
                }
                return
            }

            val current = TvProgramSchedule.programAt(item.programs, System.currentTimeMillis())
            if (!forceRepaint && current == displayedProgram) return

            displayedProgram = current
            val resolvedTitle = current?.name?.takeIf { it.isNotBlank() } ?: item.channelName
            val resolvedTime = current?.let { HomeLiveTimeFormatter.formatRange(it.startTime, it.endTime) }.orEmpty()
            title.text = resolvedTitle
            time.text = resolvedTime
            title.isSelected = title.text.length > 13
            setProgressBarWidth(currentProgress(resolvedTime), animate = !forceRepaint)
        }

        /** Un relanzamiento de Activity (rotación) puede destruirla justo cuando el feed de
         * Inicio recicla/repinta el slider — Glide.with() sobre una Activity ya destruida lanza
         * IllegalArgumentException. */
        private fun canUseGlide(): Boolean {
            val activity = itemView.context.findFragmentActivity()
            return activity == null || (!activity.isDestroyed && !activity.isFinishing)
        }

        private fun bindImage(imageUrl: String) {
            if (!canUseGlide()) return
            if (imageUrl.isBlank()) {
                if (boundImageUrl != null) {
                    boundImageUrl = null
                    Glide.with(itemView.context).clear(image)
                }
                image.setImageResource(R.drawable.image_not_found)
                return
            }
            if (boundImageUrl == imageUrl) return
            boundImageUrl = imageUrl
            PerfTrace.mark("CHANNEL_LOGO_GLIDE_LOAD_REQUEST", "url=$imageUrl") // INSTRUMENTACIÓN TEMPORAL
            Glide.with(itemView.context)
                .load(imageUrl)
                .apply(
                    RequestOptions()
                        .fitCenter()
                        .error(R.drawable.image_not_found)
                        .dontAnimate()
                        .override(logoSizePx, logoSizePx)
                )
                .listener(PerfTrace.glideListener("CHANNEL_LOGO_MOBILE")) // INSTRUMENTACIÓN TEMPORAL
                .into(image)
        }

        /** Puramente cosmético: mueve la barra de progreso dentro del programa ya mostrado. El
         * cambio de programa en sí lo dispara [programRefresher] en el instante exacto, no este
         * tick. */
        private fun scheduleProgressUpdates(item: HomeSliderItem) {
            if (item.time.isBlank() && item.programs.isEmpty()) return
            progressRunnable = object : Runnable {
                override fun run() {
                    setProgressBarWidth(currentProgress(time.text.toString()), animate = true)
                    handler.postDelayed(this, PROGRESS_UPDATE_MS)
                }
            }
            handler.postDelayed(progressRunnable!!, PROGRESS_UPDATE_MS)
        }

        private fun setProgressBarWidth(progressPercent: Int, animate: Boolean) {
            val targetWidth = (itemView.context.resources.displayMetrics.density * 100 * progressPercent / 100).toInt()
            val layoutParams = progressBarFill.layoutParams
            if (!animate || progressBarFill.width == 0) {
                layoutParams.width = targetWidth
                progressBarFill.layoutParams = layoutParams
                return
            }
            ValueAnimator.ofInt(progressBarFill.width, targetWidth).apply {
                duration = PROGRESS_UPDATE_MS
                addUpdateListener { animation ->
                    layoutParams.width = animation.animatedValue as Int
                    progressBarFill.layoutParams = layoutParams
                }
                start()
            }
        }

        /** Progreso del programa mostrado, con las marcas de tiempo reales cuando hay programa
         * resuelto (el texto "HH:mm - HH:mm" solo es respaldo). */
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
            if (endTime <= startTime) {
                endTime += MINUTES_IN_DAY
            }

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
            val parts = time.split(":").map { it.toInt() }
            return parts[0] * 60 + parts[1]
        }

        private fun getCurrentTimeInMinutes(): Int {
            val now = Calendar.getInstance()
            return now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
        }
    }

    companion object {
        private const val PAYLOAD_CONTENT = "content"
        private const val PROGRESS_UPDATE_MS = 1_000L
        private const val MINUTES_IN_DAY = 24 * 60
    }
}
