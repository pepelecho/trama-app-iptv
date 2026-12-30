package com.trama.trama.ui.content.adapter

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.bumptech.glide.request.RequestOptions
import com.trama.trama.R
import com.trama.trama.parental.ParentalControlEvaluator
import com.trama.trama.ui.content.model.LiveProgramRefreshScheduler
import com.trama.trama.ui.content.model.TvChannel
import com.trama.trama.ui.content.model.TvProgram
import com.trama.trama.ui.content.model.TvProgramSchedule
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class TvGuideAdapter(
    private val onItemClick: (TvChannel) -> Unit,
    private val onItemLongClick: (TvChannel) -> Unit = {}
) : ListAdapter<TvChannel, TvGuideAdapter.TvGuideViewHolder>(DiffCallback) {

    /** Claves de canal bloqueadas por control parental que aplican ahora
     *  ([ParentalControlEvaluator.activeBlockedChannelKeys]); cada fila pinta el candado según este conjunto. */
    private var parentalBlockedKeys: Set<String> = emptySet()

    /** [onCommitted]: la lista ya está aplicada (el diff es asíncrono); útil para desplazarla a una posición. */
    fun submitChannels(items: List<TvChannel>, onCommitted: (() -> Unit)? = null) {
        submitList(items, onCommitted)
    }

    fun setParentalBlockedChannelKeys(keys: Set<String>) {
        if (keys == parentalBlockedKeys) return
        parentalBlockedKeys = keys
        notifyItemRangeChanged(0, itemCount)
    }

    class TvGuideViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val channelLogo: ImageView = view.findViewById(R.id.channelLogo)
        val channelName: TextView = view.findViewById(R.id.channelName)
        val programName: TextView = view.findViewById(R.id.programName)
        val programProgress: ProgressBar = view.findViewById(R.id.progressBar)
        val programTimeRow: View = view.findViewById(R.id.programTimeRow)
        val programStartTime: TextView = view.findViewById(R.id.programStartTime)
        val channelCatchupByTime: ImageView = view.findViewById(R.id.channelCatchupByTime)
        val channelCatchupNoEpg: ImageView = view.findViewById(R.id.channelCatchupNoEpg)
        val channelLockByTime: ImageView = view.findViewById(R.id.channelLockByTime)
        val channelLockNoEpg: ImageView = view.findViewById(R.id.channelLockNoEpg)
        val channelBadgesNoEpg: View = view.findViewById(R.id.channelBadgesNoEpg)
        private val liveRefresher = LiveProgramRefreshScheduler {
            pendingRender?.invoke()
        }
        private var pendingRender: (() -> Unit)? = null

        /** Reprograma [onRender] para el instante exacto en que cambia el programa en antena de
         * [channel] -- [channel.currentProgram] ya se recalcula solo en cada acceso, pero sin
         * esto una fila que permanece visible sin scroll se queda pintada con el programa con el
         * que se enlazó por última vez. Un sondeo a intervalo fijo tendría el mismo problema que
         * tenía el slider de Inicio: el retraso dependería de en qué momento se entra a la
         * pantalla (ver [LiveProgramRefreshScheduler]). */
        fun scheduleLiveRefresh(channel: TvChannel, onRender: () -> Unit) {
            pendingRender = {
                onRender()
                scheduleLiveRefresh(channel, onRender)
            }
            val now = System.currentTimeMillis()
            val boundary = channel.currentProgram?.endTime
                ?: TvProgramSchedule.nextProgramAfter(channel.programs, now)?.startTime
            if (boundary == null) {
                cancelLiveTick()
                return
            }
            liveRefresher.schedule(boundary)
        }

        fun cancelLiveTick() {
            liveRefresher.cancel()
            pendingRender = null
        }

        fun bindProgramInfo(program: TvProgram) {
            programName.text = program.name
            val startTimeFormatted = SimpleDateFormat("HH:mm", Locale.getDefault())
                .format(Date(program.startTime))
            val endTimeFormatted = SimpleDateFormat("HH:mm", Locale.getDefault())
                .format(Date(program.endTime))
            programStartTime.text = programStartTime.context.getString(
                R.string.tv_guide_time_range,
                startTimeFormatted,
                endTimeFormatted
            )

            val currentTime = System.currentTimeMillis()
            val duration = program.endTime - program.startTime
            if (duration > 0) {
                val progress = ((currentTime - program.startTime).toFloat() / duration * 100).toInt()
                setProgressWithoutAnimation(programProgress, progress)
            } else {
                setProgressWithoutAnimation(programProgress, 0)
            }
        }
    }

    override fun onViewRecycled(holder: TvGuideViewHolder) {
        holder.cancelLiveTick()
        Glide.with(holder.itemView.context).clear(holder.channelLogo)
        super.onViewRecycled(holder)
    }

    companion object {
        private fun setProgressWithoutAnimation(progressBar: ProgressBar, progress: Int) {
            progressBar.setProgress(progress.coerceIn(0, 100), false)
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): TvGuideViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_tv_guide, parent, false)
        return TvGuideViewHolder(view)
    }

    override fun onBindViewHolder(holder: TvGuideViewHolder, position: Int) {
        val channel = getItem(position)

        if (channel.logoUrl.isNotBlank()) {
            Glide.with(holder.itemView.context)
                .load(channel.logoUrl)
                .apply(RequestOptions().error(R.drawable.image_not_found))
                .into(holder.channelLogo)
        } else {
            // Sin `clear`, la carga pendiente del canal que ocupaba antes esta vista reciclada
            // (o la que Glide re-entrega al volver a la pantalla) terminaba DESPUÉS y pisaba el
            // marcador: el canal sin logo acababa mostrando el logo de otro canal.
            Glide.with(holder.itemView.context).clear(holder.channelLogo)
            holder.channelLogo.setImageResource(R.drawable.image_not_found)
        }

        holder.channelName.text = channel.name

        fun render() {
            val currentProgram = channel.currentProgram
            val showCatchup = channel.hasCatchup
            val showLock = ParentalControlEvaluator.isChannelBlocked(parentalBlockedKeys, channel)

            if (currentProgram != null) {
                holder.programProgress.visibility = View.VISIBLE
                holder.programTimeRow.visibility = View.VISIBLE
                holder.channelBadgesNoEpg.visibility = View.GONE
                holder.bindProgramInfo(currentProgram)
                holder.channelCatchupByTime.visibility = if (showCatchup) View.VISIBLE else View.GONE
                holder.channelLockByTime.visibility = if (showLock) View.VISIBLE else View.GONE
            } else {
                holder.programName.text = if (channel.epgLoaded) {
                    holder.itemView.context.getString(R.string.tv_no_epg_info)
                } else {
                    holder.itemView.context.getString(R.string.tv_epg_loading)
                }
                holder.programTimeRow.visibility = View.GONE
                holder.programProgress.visibility = View.GONE
                holder.channelCatchupByTime.visibility = View.GONE
                holder.channelLockByTime.visibility = View.GONE
                val showCatchupNoEpg = showCatchup && channel.epgLoaded
                holder.channelCatchupNoEpg.visibility = if (showCatchupNoEpg) View.VISIBLE else View.GONE
                holder.channelLockNoEpg.visibility = if (showLock) View.VISIBLE else View.GONE
                holder.channelBadgesNoEpg.visibility =
                    if (showCatchupNoEpg || showLock) View.VISIBLE else View.GONE
            }
        }

        render()
        holder.scheduleLiveRefresh(channel) { render() }

        holder.itemView.setOnClickListener { onItemClick(channel) }
        holder.itemView.setOnLongClickListener {
            onItemLongClick(channel)
            true
        }
    }

    private object DiffCallback : DiffUtil.ItemCallback<TvChannel>() {
        override fun areItemsTheSame(oldItem: TvChannel, newItem: TvChannel): Boolean =
            oldItem.id == newItem.id

        override fun areContentsTheSame(oldItem: TvChannel, newItem: TvChannel): Boolean =
            oldItem == newItem
    }
}
