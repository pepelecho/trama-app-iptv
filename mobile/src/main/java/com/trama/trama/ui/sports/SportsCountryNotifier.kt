package com.trama.trama.ui.sports

import com.trama.trama.data.local.model.AppConfig
import com.trama.trama.data.model.sports.SportsUiState
import com.trama.trama.data.remote.sports.SportsCountrySupport
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * País activo para deportes, actualizado de forma síncrona al cambiar el spinner
 * (antes de que termine la persistencia en Room).
 */
object SportsCountryNotifier {

    private val _countryChanges = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val countryChanges: SharedFlow<String> = _countryChanges.asSharedFlow()

    @Volatile
    private var lastCountryCode: String = AppConfig.DEFAULT_COUNTRY

    @Volatile
    private var remindersSyncHandler: ((String) -> Unit)? = null

    fun setRemindersSyncHandler(handler: ((String) -> Unit)?) {
        remindersSyncHandler = handler
    }

    fun syncFromConfig(countryCode: String) {
        lastCountryCode = SportsCountrySupport.effectiveCountryCode(countryCode)
    }

    fun notifyCountryChanged(countryCode: String) {
        val normalized = SportsCountrySupport.effectiveCountryCode(countryCode)
        if (normalized == lastCountryCode) return
        lastCountryCode = normalized
        SportsSession.invalidate()
        remindersSyncHandler?.invoke(normalized)
        _countryChanges.tryEmit(normalized)
    }

    fun lastKnownCountryCode(): String = lastCountryCode

    fun isSportsAvailable(): Boolean = SportsCountrySupport.isAvailable(lastCountryCode)

    fun blockedUiState(): SportsUiState = SportsUiState(
        isLoading = false,
        isLoadingMore = false,
        isEnabled = false,
        countryUnavailable = true,
        loadedSections = emptySet(),
        liveEvents = emptyList(),
        featuredEvents = emptyList(),
        todayEvents = emptyList(),
        tomorrowEvents = emptyList(),
        moreEvents = emptyList(),
        channelSliderItems = emptyList(),
        tournamentCards = emptyList(),
        sportCards = emptyList()
    )
}
