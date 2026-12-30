package com.trama.trama.ui.sports

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

object SportsConfigNotifier {
    private val _configChanges = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val configChanges: SharedFlow<Unit> = _configChanges.asSharedFlow()

    fun notifyConfigChanged() {
        _configChanges.tryEmit(Unit)
    }
}
