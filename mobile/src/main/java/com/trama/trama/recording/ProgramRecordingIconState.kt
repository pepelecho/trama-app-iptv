package com.trama.trama.recording

enum class ProgramRecordingIconState {
    NONE,
    SCHEDULED,
    RECORDING;

    val isActive: Boolean
        get() = this != NONE

    val isRecording: Boolean
        get() = this == RECORDING
}
