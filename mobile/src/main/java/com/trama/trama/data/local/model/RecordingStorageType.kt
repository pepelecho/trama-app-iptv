package com.trama.trama.data.local.model

enum class RecordingStorageType(val storageValue: String) {
    INTERNAL("internal"),
    SMB("smb");

    companion object {
        val DEFAULT = INTERNAL

        fun fromStorage(value: String?): RecordingStorageType =
            entries.firstOrNull { it.storageValue == value?.trim()?.lowercase() } ?: DEFAULT
    }
}
