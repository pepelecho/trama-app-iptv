package com.trama.trama.ui.sports

import com.trama.trama.data.model.sports.SportsUiState

object SportsSession {

    @Volatile
    private var cachedState: SportsUiState? = null

    @Volatile
    private var cacheKey: Long = 0L

    @Volatile
    private var configRevision: Long = 0L

    fun update(state: SportsUiState) {
        cachedState = state
        cacheKey = state.cacheKey
        configRevision = state.configRevision
    }

    fun get(): SportsUiState? = cachedState

    fun hasVisibleContent(): Boolean {
        val state = cachedState ?: return false
        return state.loadedSections.isNotEmpty() ||
            state.liveEvents.isNotEmpty() ||
            state.featuredEvents.isNotEmpty() ||
            state.todayEvents.isNotEmpty() ||
            state.tomorrowEvents.isNotEmpty() ||
            state.moreEvents.isNotEmpty() ||
            state.channelSliderItems.isNotEmpty()
    }

    fun invalidate() {
        cachedState = null
        cacheKey = 0L
        configRevision = 0L
    }
}
