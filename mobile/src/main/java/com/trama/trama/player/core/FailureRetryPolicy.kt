package com.trama.trama.player.core

/** Qué hacer cuando una reproducción falla. */
object FailureRetryPolicy {

    private val REFUSAL_DELAYS_MS = longArrayOf(3_000L, 8_000L)
    private const val VOD_RETRY_DELAY_MS = 2_000L

    sealed class Action {
        /** El proveedor rechaza: iniciar sesión en la cuenta, esperar y volver a pedir. */
        data class LoginAndRetry(val delayMs: Long) : Action()
        data class RetryOnce(val delayMs: Long) : Action()
        object GiveUp : Action()
        /** Reconexión de directo de siempre (o error, si no hay reintento automático). */
        object Default : Action()
    }

    fun decide(
        httpStatus: Int?,
        refusalAttempts: Int,
        isLive: Boolean,
        vodRetried: Boolean,
        liveAutoRetry: Boolean
    ): Action = when {
        isLive && !liveAutoRetry -> Action.Default
        ProviderRefusal.isRefusal(httpStatus) ->
            REFUSAL_DELAYS_MS.getOrNull(refusalAttempts)?.let { Action.LoginAndRetry(it) } ?: Action.GiveUp
        isLive -> Action.Default
        vodRetried -> Action.GiveUp
        else -> Action.RetryOnce(VOD_RETRY_DELAY_MS)
    }
}
