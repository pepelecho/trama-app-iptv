package com.trama.trama.player.core

import android.content.Context
import com.trama.trama.data.local.ChannelDecoderStore
import com.trama.trama.data.local.ChannelOptionsStore
import com.trama.trama.data.local.ChannelPlaybackPrefsStore
import com.trama.trama.data.local.model.AppConfig
import com.trama.trama.data.local.model.PlayerEngineType
import com.trama.trama.player.iptv.IptvPlaybackEngine
import com.trama.trama.player.vlc.LibVlcProfile
import com.trama.trama.player.vlc.VlcEngine
import com.trama.trama.player.utils.ChannelFailureTracker

/**
 * Crea el motor de reproducción según [AppConfig.playerEngineType]:
 *
 *  - [PlayerEngineType.LIBVLC] → [VlcEngine] (motor por defecto; sin cambios respecto a antes).
 *  - [PlayerEngineType.MEDIA3] → [IptvPlaybackEngine] (motor nuevo, independiente de LibVLC).
 *
 * Los dos pipelines son independientes: nunca se combinan ni hay fallback automático entre ellos.
 */
object PlayerEngineFactory {

    fun create(
        context: Context,
        configProvider: () -> AppConfig,
        channelDecoderStore: ChannelDecoderStore,
        channelPlaybackPrefsStore: ChannelPlaybackPrefsStore,
        channelOptionsStore: ChannelOptionsStore,
        failureTracker: ChannelFailureTracker = ChannelFailureTracker(),
        /** Motor forzado para el canal con el que arranca esta sesión ("Opciones de canal" →
         *  motor de reproducción), `null` = seguir [AppConfig.playerEngineType] como siempre. Se
         *  resuelve una sola vez al crear el motor -- zapear a otro canal dentro de la misma
         *  sesión NUNCA reconstruye el motor ya en marcha. */
        engineTypeOverride: PlayerEngineType? = null
    ): PlayerEngine = selectEngine(
        type = engineTypeOverride ?: configProvider().playerEngineType,
        libVlc = {
            VlcEngine(
                context = context.applicationContext,
                globalDecoderModeProvider = { LibVlcProfile.decoderMode(configProvider()) },
                globalAudioDecoderModeProvider = { LibVlcProfile.audioDecoderMode(configProvider()) },
                bufferModeProvider = { LibVlcProfile.bufferMode(configProvider()) },
                renderEngineProvider = { LibVlcProfile.renderEngine(configProvider()) },
                liveFastZapProvider = { LibVlcProfile.liveFastZapEnabled() },
                channelDecoderStore = channelDecoderStore,
                channelPlaybackPrefsStore = channelPlaybackPrefsStore,
                channelOptionsStore = channelOptionsStore,
                failureTracker = failureTracker
            )
        },
        media3 = {
            IptvPlaybackEngine(
                context = context.applicationContext,
                configProvider = configProvider,
                channelPlaybackPrefsStore = channelPlaybackPrefsStore
            )
        }
    )

    /**
     * Enrutado puro (sin dependencias de Android) entre los dos motores. El `when` es exhaustivo:
     * añadir un valor a [PlayerEngineType] obliga en compilación a decidir su rama aquí. Las ramas
     * son perezosas — solo se construye el motor seleccionado, nunca el otro.
     *
     * `internal` + visible para tests del módulo.
     */
    internal fun <T> selectEngine(
        type: PlayerEngineType,
        libVlc: () -> T,
        media3: () -> T
    ): T = when (type) {
        PlayerEngineType.LIBVLC -> libVlc()
        PlayerEngineType.MEDIA3 -> media3()
    }
}
