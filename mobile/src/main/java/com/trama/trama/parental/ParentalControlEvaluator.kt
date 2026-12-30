package com.trama.trama.parental

import com.trama.trama.data.local.model.AppConfig
import com.trama.trama.data.model.sports.SportsChannelSelectionCodec
import com.trama.trama.ui.content.model.TvChannel
import com.trama.trama.ui.player.model.PlayerChannelItem

object ParentalControlEvaluator {

    fun isActive(config: AppConfig): Boolean =
        config.parentalControlEnabled && ParentalPinValidator.isValid(config.parentalPin)

    fun requiresSettingsPin(config: AppConfig): Boolean =
        isActive(config) && config.parentalProtectOptions

    fun requiresChannelPin(config: AppConfig, channel: PlayerChannelItem?): Boolean {
        if (!isActive(config) || !config.parentalProtectChannels || channel == null) return false
        return isChannelBlocked(config, channel)
    }

    /**
     * ¿Puede reproducirse [channel] AHORA sin pedir el PIN? Desprotegido, o protegido con una
     * autorización de sesión todavía válida ([ParentalControlSession]). Es la comprobación que
     * usan tanto el reproductor como el lanzador: un canal protegido nunca suena si esto es false.
     */
    fun canPlayChannel(config: AppConfig, channel: PlayerChannelItem?): Boolean {
        if (!requiresChannelPin(config, channel)) return true
        return ParentalControlSession.isAuthorized(config, channel!!)
    }

    fun isChannelBlocked(config: AppConfig, channel: PlayerChannelItem): Boolean {
        val blockedKeys = blockedChannelKeys(config)
        if (blockedKeys.isEmpty()) return false
        return candidateKeys(channel).any { it in blockedKeys }
    }

    /**
     * Igual que [isChannelBlocked] pero contra un conjunto ya resuelto con [activeBlockedChannelKeys]:
     * para listas que pintan el candado fila a fila (guía del reproductor) sin volver a decodificar
     * la configuración en cada bind.
     */
    fun isChannelBlocked(blockedKeys: Set<String>, channel: PlayerChannelItem): Boolean {
        if (blockedKeys.isEmpty()) return false
        return candidateKeys(channel).any { it in blockedKeys }
    }

    /**
     * Claves de canal bloqueadas por control parental que APLICAN ahora mismo (protección
     * desactivada, o desactivada la de canales en concreto, devuelve vacío) -- para pantallas que
     * solo quieren saber "¿debo marcar este canal como bloqueado?" sin resolver un
     * [PlayerChannelItem] completo (p. ej. la guía EPG: ya tiene la misma clave compuesta en
     * [com.trama.trama.core.util.ChannelKeyResolver.compositeKey], que es como se guardan estas
     * claves -- ver [ParentalChannelsRepository]).
     */
    fun activeBlockedChannelKeys(config: AppConfig): Set<String> =
        if (isActive(config) && config.parentalProtectChannels) blockedChannelKeys(config) else emptySet()

    private fun blockedChannelKeys(config: AppConfig): Set<String> =
        SportsChannelSelectionCodec.decode(config.parentalBlockedChannelsJson).selectedChannelKeys

    /** Mismo criterio que la variante de [PlayerChannelItem], para las filas de la guía móvil. */
    fun isChannelBlocked(blockedKeys: Set<String>, channel: TvChannel): Boolean {
        if (blockedKeys.isEmpty()) return false
        return candidateKeys(channel.id, channel.playlistId, channel.streamId, channel.streamUrl.orEmpty())
            .any { it in blockedKeys }
    }

    private fun candidateKeys(channel: PlayerChannelItem): Set<String> =
        candidateKeys(channel.channelId, channel.playlistId, channel.streamId, channel.streamUrl)

    private fun candidateKeys(
        channelId: String,
        playlistId: Long?,
        streamId: String?,
        streamUrl: String
    ): Set<String> {
        val keys = linkedSetOf<String>()
        if (channelId.isNotBlank()) keys += channelId
        playlistId ?: return keys
        streamId?.trim()?.takeIf { it.isNotEmpty() }?.let { keys += "$playlistId:$it" }
        if (streamUrl.isNotBlank()) keys += "$playlistId:${streamUrl.trim()}"
        return keys
    }
}
