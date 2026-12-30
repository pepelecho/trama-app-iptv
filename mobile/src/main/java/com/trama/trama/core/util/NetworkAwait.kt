package com.trama.trama.core.util

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Espera a que el dispositivo tenga una red con salida a Internet. Recién despertado de la
 * suspensión (o recién encendido) el Wi-Fi/Ethernet tarda unos segundos en volver: abrir un canal
 * en ese hueco falla, y el reproductor solo reintenta ~20 s antes de dar error.
 */
object NetworkAwait {

    private const val TAG = "NetworkAwait"

    /** `true` = hay red (ya la había, o llegó antes de [timeoutMs]); `false` = se agotó la espera. */
    suspend fun awaitInternet(context: Context, timeoutMs: Long): Boolean {
        val manager = context.applicationContext.getSystemService(ConnectivityManager::class.java) ?: return true
        if (hasInternet(manager)) return true
        TramaLog.d(TAG, "Sin red todavía: esperando hasta ${timeoutMs}ms")
        val startedAt = System.currentTimeMillis()
        var registered: ConnectivityManager.NetworkCallback? = null
        val arrived = try {
            withTimeoutOrNull(timeoutMs) {
                suspendCancellableCoroutine<Unit> { continuation ->
                    val callback = object : ConnectivityManager.NetworkCallback() {
                        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                            if (capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                                continuation.isActive
                            ) {
                                continuation.resume(Unit)
                            }
                        }
                    }
                    runCatching { manager.registerDefaultNetworkCallback(callback) }
                        .onSuccess { registered = callback }
                        // Sin poder escuchar no tiene sentido esperar: se sigue como si hubiera red.
                        .onFailure { continuation.resume(Unit) }
                }
            } != null
        } finally {
            registered?.let { runCatching { manager.unregisterNetworkCallback(it) } }
        }
        TramaLog.d(TAG, "Red ${if (arrived) "disponible" else "NO disponible"} tras ${System.currentTimeMillis() - startedAt}ms")
        return arrived
    }

    fun hasInternetNow(context: Context): Boolean {
        val manager = context.applicationContext.getSystemService(ConnectivityManager::class.java) ?: return true
        return hasInternet(manager)
    }

    private fun hasInternet(manager: ConnectivityManager): Boolean {
        val capabilities = manager.getNetworkCapabilities(manager.activeNetwork ?: return false) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }
}
