package com.trama.trama.core.util

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Process
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import com.trama.trama.data.local.model.AppConfig
import java.util.Locale

object AppLocale {

    private val supportedLanguages = setOf("es", "en", "fr", "it", "de", "pt")

    /** Idioma con el que arrancó este proceso (no cambia hasta reiniciar). */
    @Volatile
    private var sessionLanguage: String = AppConfig.DEFAULT_LANGUAGE

    fun normalize(languageCode: String): String {
        val code = languageCode.trim().lowercase(Locale.US)
        return code.takeIf { it in supportedLanguages } ?: AppConfig.DEFAULT_LANGUAGE
    }

    /** Primer idioma soportado en la configuración del dispositivo, o inglés si ninguno coincide. */
    fun deviceLanguageCode(context: Context): String {
        val config = context.resources.configuration
        val candidates = buildList {
            for (i in 0 until config.locales.size()) {
                add(config.locales[i].language)
            }
        }
        for (code in candidates) {
            val normalized = code.trim().lowercase(Locale.US)
            if (normalized in supportedLanguages) return normalized
        }
        return AppConfig.DEFAULT_LANGUAGE
    }

    fun sessionLanguageCode(): String = sessionLanguage

    fun bootstrap(context: Context) {
        sessionLanguage = AppLocalePrefs.read(context)
    }

    fun wrapContext(context: Context): Context {
        return wrapWithLanguage(context, sessionLanguage)
    }

    fun wrapContextForStartup(context: Context): Context {
        sessionLanguage = AppLocalePrefs.read(context)
        return wrapWithLanguage(context, sessionLanguage)
    }

    private fun wrapWithLanguage(context: Context, languageCode: String): Context {
        val locale = Locale.forLanguageTag(normalize(languageCode))
        Locale.setDefault(locale)
        val config = Configuration(context.resources.configuration)
        config.setLocale(locale)
        config.setLayoutDirection(locale)
        return context.createConfigurationContext(config)
    }

    fun apply(languageCode: String) {
        val normalized = normalize(languageCode)
        AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(normalized))
    }

    fun restartApp(context: Context, languageCode: String) {
        val normalized = normalize(languageCode)
        AppLocalePrefs.persistSync(context, normalized)
        apply(normalized)
        val launchIntent = createPlatformLaunchIntent(context) ?: return
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        context.startActivity(launchIntent)
        if (context is Activity) {
            context.finishAffinity()
        }
        Process.killProcess(Process.myPid())
    }

    /**
     * Intent de arranque según plataforma: TV → [TvMainActivity], móvil → launcher.
     * No cambia el flujo móvil (sigue el mismo launch intent del package).
     */
    fun createPlatformLaunchIntent(context: Context): Intent? {
        if (isTelevision(context)) {
            // Igual que el del launcher de TV, no un intent sin acción (ver RootActivityLaunch).
            return com.trama.trama.ui.launch.RootActivityLaunch.intent(context)
        }
        return context.packageManager.getLaunchIntentForPackage(context.packageName)
    }

    /** `true` si el proceso arrancó en modo Android TV (uiMode de la configuración actual). */
    fun isTelevision(context: Context): Boolean {
        val uiMode = context.resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK
        return uiMode == Configuration.UI_MODE_TYPE_TELEVISION
    }
}
