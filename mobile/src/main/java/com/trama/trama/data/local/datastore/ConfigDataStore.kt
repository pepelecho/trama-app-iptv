package com.trama.trama.data.local.datastore

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.trama.trama.data.local.model.AppConfig
import com.trama.trama.data.local.model.VideoDecoderMode
import kotlinx.coroutines.flow.first
import java.util.Locale

private val Context.configDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "app_config"
)

/** DataStore legado: solo lectura para migrar ajustes a Room. */
class ConfigDataStore private constructor(
    private val dataStore: DataStore<Preferences>
) {

    suspend fun readSnapshot(): AppConfig = dataStore.data.first().toAppConfig()

    private fun Preferences.toAppConfig(): AppConfig = AppConfig.mergeLegacy(
        AppConfig(
            languageCode = normalizeLanguageCode(this[LANGUAGE_CODE] ?: AppConfig.DEFAULT_LANGUAGE),
            countryCode = normalizeCountryCode(this[COUNTRY_CODE] ?: AppConfig.DEFAULT_COUNTRY),
            lastChannelOnStart = this[LAST_CHANNEL_ON_START] ?: AppConfig.DEFAULT_LAST_CHANNEL_ON_START,
            confirmExitOnBack = this[CONFIRM_EXIT_ON_BACK] ?: AppConfig.DEFAULT_CONFIRM_EXIT_ON_BACK,
            userAgent = this[USER_AGENT]?.trim()?.takeIf { it.isNotBlank() },
            udpProxy = this[UDP_PROXY]?.trim()?.takeIf { it.isNotBlank() },
            videoDecoderMode = VideoDecoderMode.fromStorage(this[VIDEO_DECODER_MODE])
        )
    )

    companion object {

        private val LANGUAGE_CODE = stringPreferencesKey("language_code")
        private val COUNTRY_CODE = stringPreferencesKey("country_code")
        private val LAST_CHANNEL_ON_START = booleanPreferencesKey("last_channel_on_start")
        private val CONFIRM_EXIT_ON_BACK = booleanPreferencesKey("confirm_exit_on_back")
        private val USER_AGENT = stringPreferencesKey("user_agent")
        private val UDP_PROXY = stringPreferencesKey("udp_proxy")
        private val VIDEO_DECODER_MODE = stringPreferencesKey("video_decoder_mode")

        private fun normalizeLanguageCode(raw: String): String =
            raw.trim().lowercase(Locale.US).ifBlank { AppConfig.DEFAULT_LANGUAGE }

        private fun normalizeCountryCode(raw: String): String =
            raw.trim().uppercase(Locale.US).ifBlank { AppConfig.DEFAULT_COUNTRY }

        @Volatile
        private var INSTANCE: ConfigDataStore? = null

        fun getInstance(context: Context): ConfigDataStore {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: ConfigDataStore(
                    context.applicationContext.configDataStore
                ).also { INSTANCE = it }
            }
        }
    }
}
