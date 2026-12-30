package com.trama.trama.recording

import android.content.Context
import com.trama.trama.R
import com.trama.trama.data.local.model.RecordingStorageType

object RecordingStorageTypeOptions {

    val TYPES: List<RecordingStorageType> = listOf(
        RecordingStorageType.INTERNAL,
        RecordingStorageType.SMB
    )

    fun labels(context: Context): List<String> = TYPES.map { type ->
        when (type) {
            RecordingStorageType.INTERNAL ->
                context.getString(R.string.other_settings_recording_storage_internal)
            RecordingStorageType.SMB ->
                context.getString(R.string.other_settings_recording_storage_smb)
        }
    }

    fun indexOf(type: RecordingStorageType): Int {
        val index = TYPES.indexOf(type)
        return if (index >= 0) index else TYPES.indexOf(RecordingStorageType.DEFAULT)
    }

    fun typeAt(index: Int): RecordingStorageType =
        TYPES.getOrElse(index) { RecordingStorageType.DEFAULT }
}
