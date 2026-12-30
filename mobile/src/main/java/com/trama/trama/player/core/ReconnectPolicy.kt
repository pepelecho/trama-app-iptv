package com.trama.trama.player.core

import com.trama.trama.data.local.model.PlaybackPlatformDefaults

data class ReconnectPolicy(
    val maxAttempts: Int,
    val delaysMs: LongArray
) {
    companion object {
        val DISABLED = ReconnectPolicy(
            maxAttempts = 0,
            delaysMs = longArrayOf()
        )

        private val BASE_DELAYS_MS = longArrayOf(
            2_000, 5_000, 10_000, 15_000, 30_000, 30_000, 30_000, 30_000, 30_000, 30_000
        )

        fun from(autoRetry: Boolean, maxAttempts: Int): ReconnectPolicy {
            if (!autoRetry) return DISABLED
            val attempts = maxAttempts.coerceIn(
                PlaybackPlatformDefaults.MIN_RETRY_ATTEMPTS,
                PlaybackPlatformDefaults.MAX_RETRY_ATTEMPTS
            )
            if (attempts <= 0) return DISABLED
            return ReconnectPolicy(
                maxAttempts = attempts,
                delaysMs = BASE_DELAYS_MS.copyOf(attempts)
            )
        }
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ReconnectPolicy) return false
        return maxAttempts == other.maxAttempts && delaysMs.contentEquals(other.delaysMs)
    }

    override fun hashCode(): Int {
        var result = maxAttempts
        result = 31 * result + delaysMs.contentHashCode()
        return result
    }
}
