package com.trama.trama.recording

import android.content.Context
import com.trama.trama.TramaApplication
import com.trama.trama.core.util.TramaLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

object RecordingServiceLauncher {

    private const val TAG = "RecordingServiceLauncher"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun startScheduledRecording(context: Context, recordingId: Long) {
        try {
            RecordingService.start(context, recordingId)
        } catch (error: Exception) {
            TramaLog.w(TAG, "No se pudo iniciar el servicio de grabación id=$recordingId", error)
            markLaunchFailed(context.applicationContext, recordingId)
        }
    }

    private fun markLaunchFailed(context: Context, recordingId: Long) {
        scope.launch {
            val repository = TramaApplication.from(context).container.recordingRepository
            val entity = repository.getById(recordingId) ?: return@launch
            RecordingFailureNotifier.markFailedAndNotify(
                context = context,
                repository = repository,
                entity = entity,
                message = RecordingFailureNotifier.channelUnavailableMessage(context, entity)
            )
        }
    }
}
