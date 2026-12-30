package com.trama.trama.core.util

import android.content.Context
import androidx.core.content.edit

object TermsAcceptanceStore {

    private const val PREFS_NAME = "trama_terms"
    private const val KEY_ACCEPTED = "terms_accepted"

    fun hasAccepted(context: Context): Boolean =
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_ACCEPTED, false)

    fun markAccepted(context: Context) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit { putBoolean(KEY_ACCEPTED, true) }
    }
}
