package com.trama.trama.core.util

import android.content.Context
import com.trama.trama.data.local.model.AppConfig
import androidx.core.content.edit

object AppLocalePrefs {

    private const val PREFS_NAME = "app_locale"
    private const val KEY_LANGUAGE_CODE = "language_code"

    fun hasStoredLanguage(context: Context): Boolean {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .contains(KEY_LANGUAGE_CODE)
    }

    fun read(context: Context): String {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_LANGUAGE_CODE, null)
        return if (raw.isNullOrBlank()) {
            AppLocale.deviceLanguageCode(context)
        } else {
            AppLocale.normalize(raw)
        }
    }

    fun persistSync(context: Context, languageCode: String) {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit(commit = true) {
                putString(KEY_LANGUAGE_CODE, AppLocale.normalize(languageCode))
            }
    }
}
