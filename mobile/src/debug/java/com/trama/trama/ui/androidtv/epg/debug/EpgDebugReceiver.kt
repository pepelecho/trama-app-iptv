package com.trama.trama.ui.androidtv.epg.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.trama.trama.TramaApplication
import com.trama.trama.data.epg.EpgMetrics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * PROVISIONAL (solo builds debug): fuerza una ingesta EPG completa (descarga + staging + swap
 * atómico + versión nueva) con la guía REAL abierta, para probar la conservación de estado.
 *
 *   adb shell am broadcast -a com.trama.trama.debug.EPG_REFRESH -n com.trama.trama/.ui.androidtv.epg.debug.EpgDebugReceiver
 */
class EpgDebugReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_REFRESH) return
        val container = TramaApplication.from(context).container
        scope.launch {
            val playlist = container.playlistRepository.getPlaylists().first().firstOrNull()
            if (playlist == null) {
                EpgMetrics.log("EPG3", null, "phase" to "refreshSkipped", "reason" to "sin listas")
                return@launch
            }
            EpgMetrics.log("EPG3", null, "phase" to "refreshStart", "playlist" to playlist.id)
            val result = container.tvEpgService.refreshAllSources(playlist.id, playlist.userAgent)
            EpgMetrics.log("EPG3", null, "phase" to "refreshDone", "result" to result.toString())
        }
    }

    companion object {
        const val ACTION_REFRESH = "com.trama.trama.debug.EPG_REFRESH"
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
