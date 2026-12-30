package com.trama.trama.ui.fragments

import com.trama.trama.data.model.tv.TvGuideConstants
import com.trama.trama.parental.ParentalControlEvaluator
import com.trama.trama.ui.content.model.TvChannel
import com.trama.trama.ui.player.model.LastChannelPick
import com.trama.trama.ui.player.model.ActiveChannelState

/**
 * Criterio puro para que la lista «TV» del móvil (selector de grupo + canales paginados) se abra en
 * el grupo y en el ÚLTIMO canal reproducido ([ActiveChannelState]). Equivale, para la lista, a lo que
 * `EpgGuideViewModel.alignToActiveChannel` hace en la guía de TV.
 */
object ActiveChannelListAlign {

    /** Tope de páginas EXTRA pedidas solo para alcanzar el canal activo. */
    const val MAX_EXTRA_PAGES = 40

    /**
     * Grupo en el que debe mostrarse la lista: el desde el que se ve el canal activo, o «Todos los
     * canales» si no hay uno concreto o ya no existe. Sin canal activo, se respeta [current].
     */
    fun targetCategory(current: String, categoryIds: Collection<String>): String {
        if (ActiveChannelState.channel.value == null) return current
        val wanted = ActiveChannelState.guideCategoryId ?: TvGuideConstants.ALL_CHANNELS_ID
        return if (wanted in categoryIds) wanted else TvGuideConstants.ALL_CHANNELS_ID
    }

    /** Re-elegir el grupo ya seleccionado (p. ej. el Spinner redispara el callback tras una selección
     *  programática) no es una acción del usuario. */
    fun isRedundantSelection(current: String, requested: String): Boolean = current == requested

    /** Posición del canal activo en [channels], o -1. */
    fun indexOfActive(channels: List<TvChannel>): Int =
        channels.indexOfFirst { ActiveChannelState.isActive(it.id, it.streamUrl) }

    /**
     * Posición a mostrar como «último canal»: la del canal activo, o —si está bloqueado— la del
     * siguiente sin bloquear de la lista, de forma cíclica ([LastChannelPick]). -1 si no hay.
     */
    fun indexOfEffective(channels: List<TvChannel>, blockedKeys: Set<String>): Int =
        LastChannelPick.indexOfEffective(channels.size, indexOfActive(channels)) {
            ParentalControlEvaluator.isChannelBlocked(blockedKeys, channels[it])
        }

    /** ¿Hay que pedir otra página para alcanzar el canal activo? */
    fun shouldLoadMore(channels: List<TvChannel>, hasMore: Boolean, extraPagesLoaded: Int): Boolean {
        if (ActiveChannelState.channel.value == null) return false
        if (!hasMore || extraPagesLoaded >= MAX_EXTRA_PAGES) return false
        return indexOfActive(channels) < 0
    }
}
