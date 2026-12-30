package com.trama.trama.ui.player

object LiveProgramProgress {

    fun percent(startEpochMs: Long, endEpochMs: Long, nowEpochMs: Long = System.currentTimeMillis()): Int {
        if (startEpochMs !in 1..<endEpochMs) return 0
        val elapsed = (nowEpochMs - startEpochMs).coerceAtLeast(0L)
        val duration = endEpochMs - startEpochMs
        return ((elapsed.toFloat() / duration.toFloat()) * 100f).toInt().coerceIn(0, 100)
    }
}
