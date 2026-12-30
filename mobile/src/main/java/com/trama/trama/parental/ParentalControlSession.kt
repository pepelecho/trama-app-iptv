package com.trama.trama.parental

import com.trama.trama.data.local.model.AppConfig
import com.trama.trama.data.local.model.ParentalPinRepeatMode
import com.trama.trama.ui.player.model.PlayerChannelItem

/**
 * Autorización TEMPORAL del control parental para canales protegidos: solo en memoria, dura como
 * mucho hasta que la aplicación se cierra ([reset] desde las Activities raíz al terminar, o por
 * la muerte del proceso). Nunca se persiste.
 *
 * Cuánto dura la decide la configuración permanente [AppConfig.parentalPinRepeatMode]:
 * - [ParentalPinRepeatMode.ON_UNPROTECTED_CHANNEL]: vale mientras se encadenen canales
 *   protegidos; reproducir uno desprotegido la invalida ([onChannelPlaying]).
 * - [ParentalPinRepeatMode.NEVER_IN_SESSION]: vale para cualquier canal protegido hasta cerrar.
 * - [ParentalPinRepeatMode.ALWAYS]: vale solo para el canal que la obtuvo; reproducir otro
 *   canal (protegido o no) la invalida.
 *
 * Es la única fuente de verdad que consultan el reproductor (`startPlaybackRequest`) y el
 * lanzador ([ParentalControlGate.requestChannelAccess]) a través de
 * [ParentalControlEvaluator.canPlayChannel].
 */
object ParentalControlSession {

    @Volatile
    private var authorized: Boolean = false

    /** Clave del canal para el que se introdujo el PIN por última vez (ver [ParentalPinRepeatMode.ALWAYS]). */
    @Volatile
    private var authorizedChannelKey: String? = null

    /** El usuario acaba de superar el PIN para [channel]. */
    fun authorize(channel: PlayerChannelItem?) {
        authorized = true
        authorizedChannelKey = channel?.let(::key)
    }

    fun isAuthorized(config: AppConfig, channel: PlayerChannelItem): Boolean {
        if (!authorized) return false
        return when (config.parentalPinRepeatMode) {
            ParentalPinRepeatMode.ALWAYS -> authorizedChannelKey == key(channel)
            ParentalPinRepeatMode.ON_UNPROTECTED_CHANNEL,
            ParentalPinRepeatMode.NEVER_IN_SESSION -> true
        }
    }

    /**
     * El usuario intenta reproducir [channel] (el zap se ha detenido ahí; NO la previsualización
     * de paso): aplica la caducidad de la autorización según el modo configurado, ANTES de decidir
     * si puede sonar. Se llama desde el único punto por el que pasa toda reproducción.
     * - ON_UNPROTECTED_CHANNEL: intentar un canal desprotegido (siempre suena) la invalida.
     * - ALWAYS: intentar cualquier canal distinto del que obtuvo el PIN la invalida, suene o no;
     *   reintentos/reconexiones del mismo canal la conservan.
     */
    fun onChannelRequested(config: AppConfig, channel: PlayerChannelItem) {
        if (!authorized) return
        when (config.parentalPinRepeatMode) {
            ParentalPinRepeatMode.ON_UNPROTECTED_CHANNEL ->
                if (!ParentalControlEvaluator.isChannelBlocked(config, channel)) reset()
            ParentalPinRepeatMode.ALWAYS ->
                if (authorizedChannelKey != key(channel)) reset()
            ParentalPinRepeatMode.NEVER_IN_SESSION -> Unit
        }
    }

    /** Olvida toda autorización (cierre de la app, cambio o desactivación del PIN). */
    fun reset() {
        authorized = false
        authorizedChannelKey = null
    }

    private fun key(channel: PlayerChannelItem): String =
        channel.channelId.ifBlank { channel.streamUrl }
}
