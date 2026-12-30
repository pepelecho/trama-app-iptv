package com.trama.trama.ui.content.adapter

import android.annotation.SuppressLint
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RelativeLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.isVisible
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.trama.trama.R
import com.trama.trama.data.repository.ReminderManager
import com.trama.trama.data.sports.SportsDeporteHelper
import com.trama.trama.ui.content.model.SportsEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

class SportsEventAdapter(
    events: List<SportsEvent>,
    private val reminderManager: ReminderManager,
    private val scope: CoroutineScope
) : RecyclerView.Adapter<SportsEventAdapter.EventViewHolder>() {

    private val eventList = events.toMutableList()

    @SuppressLint("NotifyDataSetChanged")
    fun submitEvents(events: List<SportsEvent>) {
        if (events == eventList) return
        eventList.clear()
        eventList.addAll(events)
        notifyDataSetChanged()
    }

    fun refreshReminderButtons() {
        if (itemCount == 0) return
        notifyItemRangeChanged(0, itemCount)
    }

    class EventViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val eventImage: ImageView = view.findViewById(R.id.eventImage)
        val liveNow: TextView = view.findViewById(R.id.liveNow)
        val favoriteStar: ImageView = view.findViewById(R.id.favoriteStar)
        val eventName: TextView = view.findViewById(R.id.eventName)
        val eventDate: TextView = view.findViewById(R.id.eventDate)
        val reminderButton: ImageView = view.findViewById(R.id.reminderButton)
        val viewButton: ImageView = view.findViewById(R.id.viewButton)
        val sportType: TextView = view.findViewById(R.id.sportType)
        val hours: TextView = view.findViewById(R.id.hours)
        val league: TextView = view.findViewById(R.id.league)
        val channelLogo1: ImageView = view.findViewById(R.id.channelLogo1)
        val channelLogo2: ImageView = view.findViewById(R.id.channelLogo2)
        val channelLogo3: ImageView = view.findViewById(R.id.channelLogo3)
        val channelLogo4: ImageView = view.findViewById(R.id.channelLogo4)
        val channelNames: TextView = view.findViewById(R.id.channelNames)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): EventViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_event, parent, false)
        return EventViewHolder(view)
    }

    override fun onBindViewHolder(holder: EventViewHolder, position: Int) {
        val event = eventList[position]
        val target = ReminderManager.Target.SportsReminder(event)

        holder.eventImage.setImageResource(
            SportsDeporteHelper.eventBackgroundResId(event.sportType)
        )

        val logo1Visible = loadChannelLogo(holder.channelLogo1, event.logoUrl1)
        val logo2Visible = loadChannelLogo(holder.channelLogo2, event.logoUrl2)
        val logo3Visible = loadChannelLogo(holder.channelLogo3, event.logoUrl3)
        val logo4Visible = loadChannelLogo(holder.channelLogo4, event.logoUrl4)
        val visibleLogosCount =
            listOf(logo1Visible, logo2Visible, logo3Visible, logo4Visible).count { it }

        val imagenesRelativeLayout = holder.itemView.findViewById<RelativeLayout>(R.id.imagenes)
        val channelsLogosLinearLayout =
            holder.itemView.findViewById<LinearLayout>(R.id.channelLogos)

        imagenesRelativeLayout.visibility = if (visibleLogosCount > 0) View.VISIBLE else View.GONE

        val layoutParams = channelsLogosLinearLayout.layoutParams
        layoutParams.height = if (visibleLogosCount > 0) {
            ViewGroup.LayoutParams.MATCH_PARENT
        } else {
            ViewGroup.LayoutParams.WRAP_CONTENT
        }
        channelsLogosLinearLayout.layoutParams = layoutParams

        holder.eventName.text = event.name
        holder.eventDate.text = event.date
        holder.sportType.text = event.sportType
        holder.league.text = event.league
        holder.hours.text = event.hours
        holder.liveNow.visibility = if (event.isLive) View.VISIBLE else View.GONE
        holder.favoriteStar.visibility = if (event.isFavorite) View.VISIBLE else View.GONE

        if (!event.canSetReminder) {
            holder.reminderButton.visibility = View.GONE
            holder.reminderButton.setOnClickListener(null)
        } else {
            holder.reminderButton.visibility = View.VISIBLE
            holder.reminderButton.setImageResource(reminderManager.reminderIcon(false))
            scope.launch {
                val isActive = reminderManager.isActive(target)
                if (holder.bindingAdapterPosition != position) return@launch
                holder.reminderButton.setImageResource(reminderManager.reminderIcon(isActive))
                applyActionButtonLayout(holder)
            }

            holder.reminderButton.setOnClickListener {
                scope.launch {
                    runCatching {
                        val isActive = reminderManager.toggle(target)
                        holder.reminderButton.setImageResource(reminderManager.reminderIcon(isActive))
                        applyActionButtonLayout(holder)
                        val messageRes = if (isActive) {
                            reminderManager.activatedMessageRes()
                        } else {
                            reminderManager.deactivatedMessageRes()
                        }
                        Toast.makeText(holder.itemView.context, messageRes, Toast.LENGTH_SHORT).show()
                    }.onFailure {
                        Toast.makeText(
                            holder.itemView.context,
                            R.string.reminder_schedule_error,
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
        }

        holder.viewButton.visibility = View.GONE
        holder.viewButton.setOnClickListener(null)
        scope.launch {
            val playbackChannel = reminderManager.resolveSportsPlayback(event.channelsname)
            if (holder.bindingAdapterPosition != position) return@launch
            if (playbackChannel == null) {
                holder.viewButton.visibility = View.GONE
                holder.viewButton.setOnClickListener(null)
                applyActionButtonLayout(holder)
                return@launch
            }
            holder.viewButton.visibility = View.VISIBLE
            holder.viewButton.setImageResource(R.drawable.ic_play_circle)
            holder.viewButton.setOnClickListener {
                reminderManager.launchPlayback(holder.itemView.context, playbackChannel)
            }
            applyActionButtonLayout(holder)
        }

        applyActionButtonLayout(holder)

        // Los dos anchos se fijan SIEMPRE: la vista se reutiliza y, si no, el hueco de un solo logo
        // recortaba el segundo logo del siguiente evento.
        val density = holder.itemView.context.resources.displayMetrics.density
        val widths = EventLogoRow.of(
            logos = visibleLogosCount,
            screenDp = (holder.itemView.context.resources.displayMetrics.widthPixels / density).toInt()
        )
        imagenesRelativeLayout.layoutParams = imagenesRelativeLayout.layoutParams.apply {
            width = (widths.imagesDp * density).toInt()
        }
        holder.channelNames.layoutParams = holder.channelNames.layoutParams.apply {
            width = (widths.namesDp * density).toInt()
        }

        val channelNames2 = holder.itemView.findViewById<TextView>(R.id.channelNames2)
        if (visibleLogosCount >= 2) {
            holder.channelNames.visibility = View.GONE
            channelNames2.visibility = View.VISIBLE
            channelNames2.text = event.channelsname
        } else {
            holder.channelNames.visibility = View.VISIBLE
            channelNames2.visibility = View.GONE
            holder.channelNames.text = event.channelsname
        }
    }

    override fun getItemCount(): Int = eventList.size

    /**
     * Cancela las peticiones Glide pendientes al reciclar la vista
     * — hasta 4 logos por fila.
     */
    override fun onViewRecycled(holder: EventViewHolder) {
        listOf(holder.channelLogo1, holder.channelLogo2, holder.channelLogo3, holder.channelLogo4)
            .forEach { Glide.with(holder.itemView.context).clear(it) }
        super.onViewRecycled(holder)
    }

    private fun loadChannelLogo(logoView: ImageView, logoUrl: String?): Boolean {
        return if (!logoUrl.isNullOrEmpty()) {
            Glide.with(logoView.context).load(logoUrl).into(logoView)
            logoView.visibility = View.VISIBLE
            true
        } else {
            logoView.visibility = View.GONE
            false
        }
    }

    private fun applyActionButtonLayout(holder: EventViewHolder) {
        val marginStartPx = (8 * holder.itemView.resources.displayMetrics.density).toInt()
        val reminderVisible = holder.reminderButton.isVisible
        val viewVisible = holder.viewButton.isVisible

        val viewParams = holder.viewButton.layoutParams as RelativeLayout.LayoutParams
        if (viewVisible && !reminderVisible) {
            viewParams.removeRule(RelativeLayout.END_OF)
            viewParams.addRule(RelativeLayout.ALIGN_PARENT_START)
            viewParams.addRule(RelativeLayout.ALIGN_PARENT_BOTTOM)
            viewParams.marginStart = marginStartPx
        } else if (viewVisible) {
            viewParams.removeRule(RelativeLayout.ALIGN_PARENT_START)
            viewParams.addRule(RelativeLayout.END_OF, R.id.reminderButton)
            viewParams.addRule(RelativeLayout.ALIGN_PARENT_BOTTOM)
            viewParams.marginStart = 0
        }
        holder.viewButton.layoutParams = viewParams
    }
}

/** Anchos (dp) de la fila de logos y de los nombres de canal según los logos del evento. */
internal data class EventLogoRow(val imagesDp: Int, val namesDp: Int) {
    companion object {
        fun of(logos: Int, screenDp: Int): EventLogoRow = when (logos) {
            0 -> EventLogoRow(imagesDp = 231, namesDp = screenDp - 70)
            1 -> EventLogoRow(imagesDp = 63, namesDp = 255)
            else -> EventLogoRow(imagesDp = 231, namesDp = 97)
        }
    }
}
