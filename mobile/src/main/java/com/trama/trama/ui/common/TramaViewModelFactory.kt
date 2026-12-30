package com.trama.trama.ui.common

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider

class TramaViewModelFactory(
    private val creators: Map<Class<out ViewModel>, () -> ViewModel>
) : ViewModelProvider.Factory {

    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        val creator = creators.entries
            .firstOrNull { modelClass.isAssignableFrom(it.key) }
            ?: throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        return creator.value() as T
    }
}
