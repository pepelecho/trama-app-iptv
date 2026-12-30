package com.trama.trama.recording

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class RecordingAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != RecordingAlarmContract.ACTION_START) return
        val recordingId = intent.getLongExtra(RecordingAlarmContract.EXTRA_RECORDING_ID, -1L)
        if (recordingId <= 0L) return
        RecordingServiceLauncher.startScheduledRecording(context, recordingId)
    }
}
