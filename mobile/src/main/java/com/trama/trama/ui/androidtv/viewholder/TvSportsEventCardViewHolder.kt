package com.trama.trama.ui.androidtv.viewholder

import com.trama.trama.ui.common.extensions.clearGlideSafely
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.Toast
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.trama.trama.R
import com.trama.trama.data.repository.ReminderManager
import com.trama.trama.data.sports.SportsDeporteHelper
import com.trama.trama.databinding.ItemTvSportsEventCardBinding
import com.trama.trama.ui.androidtv.navigation.TvDpadNavigation
import com.trama.trama.ui.androidtv.sports.TvSportsFloatingMenu
import com.trama.trama.ui.content.model.SportsEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Tarjeta de evento deportivo para las filas horizontales de la pantalla de Deportes en TV.
 * Mismo diseño que [com.trama.trama.ui.content.adapter.SportsEventAdapter] (móvil,
 * `item_event.xml`): imagen de fondo a toda la tarjeta con toda la información superpuesta
 * encima, a escala TV -- logos de canal sin fondo, nombre del evento grande, en directo/
 * destacado/recordatorio como overlays.
 *
 * OK sigue los iconos de la tarjeta: con uno solo (ver en directo O recordatorio) ejecuta esa
 * acción directamente; con los dos abre [TvSportsFloatingMenu] para elegir. Pulsación larga
 * siempre alterna el recordatorio -- mismo patrón OK/pulsación larga ya usado en otras tarjetas de
 * esta app en TV (p. ej. opciones de canal desde la Guía), en vez de intentar meter un botón
 * secundario focusable dentro de la tarjeta.
 */
class TvSportsEventCardViewHolder(
    private val binding: ItemTvSportsEventCardBinding,
    private val reminderManager: ReminderManager,
    private val scope: CoroutineScope,
    private val onNavigateToTop: (() -> Boolean)? = null,
    private val onNavigateToMenu: (() -> Unit)? = null,
    private val onEndReached: (() -> Boolean)? = null,
    /** false para usar esta tarjeta en una rejilla plana (p. ej. [com.trama.trama.ui.androidtv.sports.TvSportsMoreActivity]
     * "ver más"), donde la navegación D-pad la resuelve el foco por defecto de Android sobre el
     * GridLayoutManager -- igual que [TvPosterCardViewHolder] con `enableRowDpad`. */
    enableRowDpad: Boolean = true
) : RecyclerView.ViewHolder(binding.root) {

    private var boundEvent: SportsEvent? = null

    init {
        binding.root.setOnFocusChangeListener { view, hasFocus ->
            val scale = if (hasFocus) FOCUS_SCALE else 1f
            view.animate().scaleX(scale).scaleY(scale).setDuration(FOCUS_ANIM_DURATION_MS).start()
        }
        binding.root.setOnClickListener { boundEvent?.let(::onClick) }
        binding.root.setOnLongClickListener {
            boundEvent?.let(::toggleReminder)
            true
        }
        if (enableRowDpad) {
            binding.root.setOnKeyListener { _, keyCode, event ->
                TvDpadNavigation.handleHorizontalRowKey(
                    viewHolder = this,
                    keyCode = keyCode,
                    event = event,
                    onNavigateToTop = onNavigateToTop,
                    onNavigateToMenu = onNavigateToMenu,
                    onEndReached = onEndReached,
                    topRowPosition = 0
                )
            }
        }
    }

    fun bind(event: SportsEvent) {
        boundEvent = event
        binding.eventImage.setImageResource(SportsDeporteHelper.eventBackgroundResId(event.sportType))

        binding.eventName.text = event.name
        binding.hours.text = event.hours
        binding.sportType.text = event.sportType
        binding.league.text = event.league
        binding.eventDate.text = event.date
        binding.liveNow.visibility = if (event.isLive) View.VISIBLE else View.GONE
        binding.favoriteStar.visibility = if (event.isFavorite) View.VISIBLE else View.GONE

        val logo1Visible = bindLogo(binding.channelLogo1, event.logoUrl1)
        val logo2Visible = bindLogo(binding.channelLogo2, event.logoUrl2)
        val logo3Visible = bindLogo(binding.channelLogo3, event.logoUrl3)
        val logo4Visible = bindLogo(binding.channelLogo4, event.logoUrl4)
        val visibleLogosCount =
            listOf(logo1Visible, logo2Visible, logo3Visible, logo4Visible).count { it }

        // Igual que SportsEventAdapter (móvil): con 2 o más logos, el nombre de los canales pasa
        // a una línea propia debajo (channelNames2); con uno o ninguno, va junto al logo único.
        if (visibleLogosCount >= 2) {
            binding.channelNames.visibility = View.GONE
            binding.channelNames2.visibility = View.VISIBLE
            binding.channelNames2.text = event.channelsname
        } else {
            binding.channelNames.visibility = View.VISIBLE
            binding.channelNames2.visibility = View.GONE
            binding.channelNames.text = event.channelsname
        }

        updateReminderIndicator(event)
        updateViewButton(event)
    }

    fun clear() {
        boundEvent = null
        listOf(binding.channelLogo1, binding.channelLogo2, binding.channelLogo3, binding.channelLogo4)
            .forEach { it.clearGlideSafely() }
    }

    private fun bindLogo(imageView: ImageView, url: String?): Boolean {
        return if (!url.isNullOrEmpty()) {
            Glide.with(imageView.context).load(url).into(imageView)
            imageView.visibility = View.VISIBLE
            true
        } else {
            imageView.visibility = View.GONE
            false
        }
    }

    private fun updateReminderIndicator(event: SportsEvent) {
        binding.reminderIndicator.visibility = View.GONE
        if (!event.canSetReminder) return
        scope.launch {
            val isActive = reminderManager.isActive(ReminderManager.Target.SportsReminder(event))
            if (boundEvent != event) return@launch
            binding.reminderIndicator.visibility = View.VISIBLE
            binding.reminderIndicator.setImageResource(reminderManager.reminderIcon(isActive))
        }
    }

    private fun updateViewButton(event: SportsEvent) {
        binding.viewButton.visibility = View.GONE
        scope.launch {
            val playbackChannel = reminderManager.resolveSportsPlayback(event.channelsname)
            if (boundEvent != event || playbackChannel == null) return@launch
            binding.viewButton.visibility = View.VISIBLE
        }
    }

    /** OK: mismas acciones que los iconos que muestra la tarjeta. Con UN solo icono (ver o
     * recordar) ejecuta esa acción directamente; con los DOS, abre el menú flotante para elegir. */
    private fun onClick(event: SportsEvent) {
        scope.launch {
            val playbackChannel = reminderManager.resolveSportsPlayback(event.channelsname)
            if (boundEvent != event) return@launch
            val context = binding.root.context
            when {
                playbackChannel != null && event.canSetReminder -> {
                    val isReminderActive = runCatching {
                        reminderManager.isActive(ReminderManager.Target.SportsReminder(event))
                    }.getOrDefault(false)
                    if (boundEvent != event) return@launch
                    TvSportsFloatingMenu.show(
                        anchor = binding.root,
                        options = listOf(
                            TvSportsFloatingMenu.Option(
                                iconRes = R.drawable.ic_play_circle,
                                label = context.getString(R.string.tv_watch_live),
                                action = { reminderManager.launchPlayback(context, playbackChannel) }
                            ),
                            TvSportsFloatingMenu.Option(
                                iconRes = reminderManager.reminderIcon(isReminderActive),
                                label = context.getString(R.string.sports_reminder_action),
                                action = { toggleReminder(event) }
                            )
                        )
                    )
                }
                playbackChannel != null -> reminderManager.launchPlayback(context, playbackChannel)
                event.canSetReminder -> toggleReminder(event)
            }
        }
    }

    private fun toggleReminder(event: SportsEvent) {
        if (!event.canSetReminder) return
        scope.launch {
            runCatching {
                val isActive = reminderManager.toggle(ReminderManager.Target.SportsReminder(event))
                if (boundEvent == event) {
                    binding.reminderIndicator.visibility = View.VISIBLE
                    binding.reminderIndicator.setImageResource(reminderManager.reminderIcon(isActive))
                }
                val messageRes = if (isActive) {
                    reminderManager.activatedMessageRes()
                } else {
                    reminderManager.deactivatedMessageRes()
                }
                Toast.makeText(binding.root.context, messageRes, Toast.LENGTH_SHORT).show()
            }.onFailure {
                Toast.makeText(binding.root.context, R.string.reminder_schedule_error, Toast.LENGTH_SHORT).show()
            }
        }
    }

    companion object {
        /** 3 %: con tarjetas de 376dp son unos 6dp por lado, menos que el margen entre tarjetas
         * (`tv_sports_event_card_margin`), para no pisar el hueco con la vecina al enfocar. */
        private const val FOCUS_SCALE = 1.03f
        private const val FOCUS_ANIM_DURATION_MS = 110L

        fun from(
            parent: ViewGroup,
            reminderManager: ReminderManager,
            scope: CoroutineScope,
            onNavigateToTop: (() -> Boolean)? = null,
            onNavigateToMenu: (() -> Unit)? = null,
            onEndReached: (() -> Boolean)? = null,
            enableRowDpad: Boolean = true
        ): TvSportsEventCardViewHolder {
            val inflater = LayoutInflater.from(parent.context)
            val binding = ItemTvSportsEventCardBinding.inflate(inflater, parent, false)
            return TvSportsEventCardViewHolder(
                binding,
                reminderManager,
                scope,
                onNavigateToTop,
                onNavigateToMenu,
                onEndReached,
                enableRowDpad
            )
        }
    }
}
