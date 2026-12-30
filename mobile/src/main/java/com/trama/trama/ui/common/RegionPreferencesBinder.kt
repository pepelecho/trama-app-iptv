package com.trama.trama.ui.common

import android.content.Context
import android.view.View
import android.widget.AdapterView
import android.widget.Spinner
import com.trama.trama.core.util.AppLocale
import com.trama.trama.data.local.model.AppConfig
import com.trama.trama.ui.components.spinner.SpinnerHelper
import com.trama.trama.ui.sports.SportsCountryNotifier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Enlaza los spinners de idioma/país y persiste cada cambio del usuario de inmediato.
 * El idioma de la interfaz solo cambia al reiniciar la app.
 */
class RegionPreferencesBinder(
    private val languageSpinner: Spinner,
    private val countrySpinner: Spinner,
    private val scope: CoroutineScope,
    private val loadConfig: suspend () -> AppConfig,
    private val onRegionChanged: suspend (languageCode: String, countryCode: String) -> Unit,
    private val onLanguageChanged: (languageCode: String) -> Unit = {},
    private val onLanguageChangeReverted: () -> Unit = {}
) {

    private var suppressCallbacks = false
    private val persistMutex = Mutex()

    private val languageListener = object : AdapterView.OnItemSelectedListener {
        override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
            if (suppressCallbacks) return
            onLanguageSpinnerChanged()
        }

        override fun onNothingSelected(parent: AdapterView<*>?) = Unit
    }

    private val countryListener = object : AdapterView.OnItemSelectedListener {
        override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
            if (suppressCallbacks) return
            onCountrySpinnerChanged()
        }

        override fun onNothingSelected(parent: AdapterView<*>?) = Unit
    }

    fun setup(context: Context, theme: SpinnerHelper.Theme = SpinnerHelper.Theme.DARK) {
        SpinnerHelper.setItems(context, languageSpinner, AppData.languageLabels(context), theme)
        SpinnerHelper.setItems(context, countrySpinner, AppData.COUNTRIES, theme)
        scope.launch {
            val config = runCatching { loadConfig() }.getOrNull() ?: AppConfig()
            syncFromConfig(config)
        }
    }

    fun syncFromConfig(config: AppConfig) {
        SportsCountryNotifier.syncFromConfig(config.countryCode)
        suppressCallbacks = true
        detachListeners()

        val languageIndex = AppData.languageIndexFor(config.languageCode)
        val countryIndex = AppData.countryIndexFor(config.countryCode)
        if (languageSpinner.selectedItemPosition != languageIndex) {
            languageSpinner.setSelection(languageIndex, false)
        }
        if (countrySpinner.selectedItemPosition != countryIndex) {
            countrySpinner.setSelection(countryIndex, false)
        }

        languageSpinner.post {
            attachListeners()
            suppressCallbacks = false
        }
    }

    fun persistCurrentSelection() {
        if (suppressCallbacks) return
        scope.launch {
            persist(
                languageCode = AppData.languageCodeAt(languageSpinner.selectedItemPosition),
                countryCode = AppData.countryCodeAt(countrySpinner.selectedItemPosition)
            )
        }
    }

    private fun detachListeners() {
        languageSpinner.onItemSelectedListener = null
        countrySpinner.onItemSelectedListener = null
    }

    private fun attachListeners() {
        languageSpinner.onItemSelectedListener = languageListener
        countrySpinner.onItemSelectedListener = countryListener
    }

    private fun onLanguageSpinnerChanged() {
        scope.launch {
            persist(
                languageCode = AppData.languageCodeAt(languageSpinner.selectedItemPosition),
                countryCode = AppData.countryCodeAt(countrySpinner.selectedItemPosition)
            )
        }
    }

    private fun onCountrySpinnerChanged() {
        val countryCode = AppData.countryCodeAt(countrySpinner.selectedItemPosition)
        SportsCountryNotifier.notifyCountryChanged(countryCode)
        scope.launch {
            persistMutex.withLock {
                onRegionChanged(
                    AppData.languageCodeAt(languageSpinner.selectedItemPosition),
                    countryCode
                )
            }
        }
    }

    private suspend fun persist(languageCode: String, countryCode: String) {
        persistMutex.withLock {
            val activeLanguage = AppLocale.sessionLanguageCode()
            onRegionChanged(languageCode, countryCode)
            withContext(Dispatchers.Main) {
                if (!activeLanguage.equals(languageCode, ignoreCase = true)) {
                    onLanguageChanged(languageCode)
                } else {
                    onLanguageChangeReverted()
                }
            }
        }
    }
}
