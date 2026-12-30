package com.trama.trama.recording

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.trama.trama.TramaApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class RecordingBootReceiver : BroadcastReceiver() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED &&
            action != Intent.ACTION_LOCKED_BOOT_COMPLETED &&
            action != Intent.ACTION_TIME_CHANGED &&
            action != Intent.ACTION_TIMEZONE_CHANGED
        ) {
            return
        }
        val pending = goAsync()
        scope.launch {
            try {
                val container = TramaApplication.from(context).container
                RecordingRecovery.recoverInterrupted(
                    context = context.applicationContext,
                    recordingRepository = container.recordingRepository,
                    configRepository = container.configRepository,
                    storageManager = container.recordingStorageManager,
                    playbackResolver = container.recordingPlaybackResolver,
                    smbClient = container.recordingSmbClient
                )
                container.recordingScheduler.syncWithDatabase()
            } finally {
                pending.finish()
            }
        }
    }
}
