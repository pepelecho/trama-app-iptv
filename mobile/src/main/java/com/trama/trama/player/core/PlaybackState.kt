package com.trama.trama.player.core

enum class PlaybackState {
    IDLE,
    OPENING,
    BUFFERING,
    PLAYING,
    PAUSED,
    STOPPED,
    ENDED,
    ERROR,
    RECONNECTING
}
