package com.trama.trama.data.local.enums

enum class LogoPriority {
    PLAYLIST_FIRST,
    EPG_FIRST;

    companion object {
        fun fromStored(value: String): LogoPriority = when (value) {
            EPG_FIRST.name -> EPG_FIRST
            else -> PLAYLIST_FIRST
        }

        fun spinnerIndex(priority: LogoPriority): Int =
            if (priority == EPG_FIRST) 1 else 0

        fun fromSpinnerIndex(index: Int): LogoPriority =
            if (index == 1) EPG_FIRST else PLAYLIST_FIRST
    }
}
