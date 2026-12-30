package com.trama.trama.data.local.enums

enum class CatchupType {
    NONE,
    AUTO,
    XTREAM_CODES,
    FLUSSONIC;

    companion object {
        fun fromStored(value: String): CatchupType = when (value) {
            XTREAM_CODES.name -> XTREAM_CODES
            AUTO.name, FLUSSONIC.name -> NONE
            else -> runCatching { valueOf(value) }.getOrDefault(NONE)
        }

        fun editorSpinnerIndex(type: CatchupType): Int = when (type) {
            XTREAM_CODES -> 1
            else -> 0
        }

        fun fromEditorSpinnerIndex(position: Int): CatchupType =
            if (position == 1) XTREAM_CODES else NONE
    }
}
