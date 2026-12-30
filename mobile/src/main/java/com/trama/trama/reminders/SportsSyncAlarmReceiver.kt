package com.trama.trama.reminders

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.trama.trama.TramaApplication
import com.trama.trama.player.ActivePlaybackRegistry
import com.trama.trama.ui.sports.SportsCountryNotifier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class SportsSyncAlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != SportsSyncAlarmContract.ACTION_SYNC) return

        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val container = TramaApplication.from(context).container
                // Con reproducción en curso se salta esta pasada (la alarma se reprograma igual).
                if (ActivePlaybackRegistry.shouldDeferPeriodicWork(
                        ActivePlaybackRegistry.PERIODIC_SPORTS,
                        ActivePlaybackRegistry.MAX_SPORTS_DEFERRALS
                    )
                ) return@launch
                runCatching {
                    container.sportsRepository.refreshEventsIfStale()
                    container.featuredSportsReminderSynchronizer.sync(
                        SportsCountryNotifier.lastKnownCountryCode()
                    )
                }
            } finally {
                // Reprogramar SIEMPRE, incluso si algo ha fallado arriba (p.ej. sin
                // red en ese instante) - así no se pierde el ciclo entero, el
                // siguiente intento puede ir mejor.
                SportsSyncAlarmScheduler.scheduleNext(context)
                pendingResult.finish()
            }
        }
    }
}
