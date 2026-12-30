package com.trama.trama.core.util

import android.util.Log
import com.trama.trama.BuildConfig

/**
 * Punto único de salida de los logs de la app.
 *
 * Interruptor: [ENABLED] = `BuildConfig.LOGS_ENABLED` (ver `mobile/build.gradle.kts`): siempre
 * `true` en debug; en release lo decide la propiedad `tramaLogs` de `gradle.properties`
 * (`false` = producción, la app no escribe nada en Logcat). Es una constante de compilación, así que
 * con `false` R8 deja estos métodos vacíos; `proguard-strip-logs.pro` elimina además las llamadas y
 * la construcción de sus mensajes.
 */
object TramaLog {

    const val ENABLED: Boolean = BuildConfig.LOGS_ENABLED

    private const val TAG = "Trama"

    fun w(tag: String, message: String, throwable: Throwable? = null) {
        if (!ENABLED) return
        if (throwable != null) {
            Log.w("$TAG:$tag", message, throwable)
        } else {
            Log.w("$TAG:$tag", message)
        }
    }

    fun d(tag: String, message: String) {
        if (!ENABLED) return
        Log.d("$TAG:$tag", message)
    }

    fun e(tag: String, message: String, throwable: Throwable? = null) {
        if (!ENABLED) return
        if (throwable != null) {
            Log.e("$TAG:$tag", message, throwable)
        } else {
            Log.e("$TAG:$tag", message)
        }
    }
}
