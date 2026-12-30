package com.trama.trama.ui.launch

import androidx.appcompat.app.AppCompatActivity
import com.trama.trama.R
import com.trama.trama.TramaApplication
import com.trama.trama.core.util.NetworkAwait
import com.trama.trama.core.util.PerfTrace
import com.trama.trama.core.util.TramaLog
import com.trama.trama.data.local.LastPlaybackStore
import com.trama.trama.data.local.LastPlayedChannelStore
import com.trama.trama.ui.player.VodPlayerIntent
import com.trama.trama.data.local.model.AppConfig
import com.trama.trama.data.repository.ConfigRepository
import com.trama.trama.parental.ParentalControlEvaluator
import com.trama.trama.player.vlc.PlayerDnsWarmup
import com.trama.trama.ui.player.PlaybackLauncher
import com.trama.trama.ui.player.PlayerIntent
import com.trama.trama.ui.player.GuideCategoryPolicy
import com.trama.trama.ui.player.ZapChannelScope
import com.trama.trama.ui.player.model.ActiveChannelState
import com.trama.trama.ui.player.model.PlayerChannelItem

/**
 * "Abrir el último canal reproducido al abrir la app" (móvil y TV).
 *
 * Control parental: si el último canal está bloqueado, al arrancar NO se abre ni se pide el PIN
 * (el usuario no ha elegido nada todavía): se salta al siguiente canal sin PIN de la MISMA lista,
 * de forma cíclica (tras el último, el primero). Si todos los canales de la lista están
 * bloqueados, no se abre nada. Abrir un canal bloqueado a mano sigue pidiendo el PIN.
 *
 * Velocidad: el caso normal (canal guardado no bloqueado) se decide con las claves del propio
 * canal guardado (id compuesto y playlist:stream, las mismas que usa el bloqueo) SIN cargar el
 * catálogo: eso ahorra segundos en un arranque en frío. El catálogo completo solo se carga cuando
 * de verdad hay que buscar el siguiente canal sin PIN.
 */
object LastChannelLauncher {

    private const val TAG = "LastChannelLauncher"

    suspend fun launchIfEnabled(
        activity: AppCompatActivity,
        configRepository: ConfigRepository,
        lastPlayedChannelStore: LastPlayedChannelStore,
        /**
         * Solo TV: margen para que vuelva la red antes de abrir el canal (0 = no esperar, como en
         * móvil). Al encender o despertar el televisor Trama se abre sola ANTES de que el Wi-Fi o
         * el Ethernet hayan reconectado; abrir el canal en ese hueco acababa en error. Si la red
         * ya está, no espera nada.
         */
        awaitNetworkMs: Long = 0L,
        /**
         * Última comprobación justo antes de abrir (tras las esperas): `false` = no abrir. La usa
         * TV para no abrir el reproductor por encima de otra app si Inicio dejó de estar a la vista.
         */
        canLaunchNow: () -> Boolean = { true }
    ): Boolean {
        PerfTrace.mark("LAST_CHANNEL_LAUNCH_START") // INSTRUMENTACIÓN TEMPORAL
        val config = configRepository.currentConfig()
        if (!config.lastChannelOnStart) {
            PerfTrace.mark("LAST_CHANNEL_LAUNCH_END", "result=disabled")
            return false
        }

        // Única excepción al "siempre el último canal en directo": la app se cerró viendo un VOD o
        // una grabación sin haber salido de esa pantalla. Se retoma en su punto, y Atrás salta al
        // último canal (VodPlayerActivity). Un catch-up cuenta como directo: no se retoma.
        val lastPlaybackStore = TramaApplication.from(activity).container.lastPlaybackStore
        when (val resume = lastPlaybackStore.load()) {
            is LastPlaybackStore.Resume.Vod -> {
                val launched = launchVod(activity, resume, awaitNetworkMs, canLaunchNow)
                PerfTrace.mark("LAST_CHANNEL_LAUNCH_END", "result=vod launched=$launched")
                return launched
            }
            is LastPlaybackStore.Resume.Catchup -> lastPlaybackStore.clear()
            null -> Unit
        }

        val stored = lastPlayedChannelStore.load()
        if (stored == null) {
            PerfTrace.mark("LAST_CHANNEL_LAUNCH_END", "result=no_stored_channel")
            return false
        }
        val launched = launchResolved(activity, config, stored, awaitNetworkMs, canLaunchNow)
        PerfTrace.mark("LAST_CHANNEL_LAUNCH_END", "result=launched=$launched")
        return launched
    }

    /**
     * El televisor entró en suspensión con [protectedChannel] (protegido) en pantalla y su
     * reproductor ya se ha cerrado (`AppLifecycle`): se abre el siguiente canal sin PIN. Es la
     * MISMA función de siempre ([resolveStartChannel]: catálogo completo, misma lista, recorrido
     * cíclico) y la misma forma de abrir; lo único que cambia es que parte del canal que se estaba
     * viendo y que no depende de la opción "Abrir el último canal". Antes esto ocurría al
     * despertar, cuando el arranque automático cerraba el reproductor con `CLEAR_TOP`.
     */
    suspend fun launchNextAfterProtected(
        activity: AppCompatActivity,
        configRepository: ConfigRepository,
        protectedChannel: PlayerChannelItem,
        awaitNetworkMs: Long = 0L,
        canLaunchNow: () -> Boolean = { true }
    ): Boolean = launchResolved(activity, configRepository.currentConfig(), protectedChannel, awaitNetworkMs, canLaunchNow)

    private suspend fun launchResolved(
        activity: AppCompatActivity,
        config: AppConfig,
        stored: PlayerChannelItem,
        awaitNetworkMs: Long,
        canLaunchNow: () -> Boolean
    ): Boolean {
        val channel = resolveStartChannel(activity, config, stored) ?: return false
        return startLive(activity, channel, awaitNetworkMs, canLaunchNow)
    }

    /** Abre [channel] en directo (tras esperar a la red si hace falta). */
    private suspend fun startLive(
        activity: AppCompatActivity,
        channel: PlayerChannelItem,
        awaitNetworkMs: Long,
        canLaunchNow: () -> Boolean
    ): Boolean {
        if (awaitNetworkMs > 0L) {
            NetworkAwait.awaitInternet(activity, awaitNetworkMs)
            if (activity.isFinishing || activity.isDestroyed) return false
        }
        if (!canLaunchNow() || playerAlreadyOpen()) return false
        // El nombre del servidor se resuelve ya, en paralelo al arranque de la pantalla del
        // reproductor (solo DNS: ninguna conexión, el proveedor admite una sola).
        PlayerDnsWarmup.prefetch(channel.streamUrl)
        AppLifecycle.markPlayerLaunching()
        val intent = PlayerIntent.fromChannel(
            context = activity,
            channel = channel,
            isLive = true,
            zapScope = ZapChannelScope.ALL_CHANNELS,
            // Mismo grupo de la guía desde el que se veía el último canal (sobrevive a la suspensión).
            // Solo si el canal que se abre ES el último reproducido: el "siguiente sin PIN" puede no
            // pertenecer a ese grupo.
            guideCategoryId = if (ActiveChannelState.isActive(channel.channelId, channel.streamUrl)) {
                GuideCategoryPolicy.forAutoStart(ActiveChannelState.guideCategoryId)
            } else {
                null
            }
        )
        PlaybackLauncher.launchLive(
            context = activity,
            url = channel.streamUrl,
            title = channel.title,
            channel = channel
        ) { intent }
        return true
    }

    /** Contenido bajo demanda (película, episodio o grabación) en la posición en la que se dejó. */
    private suspend fun launchVod(
        activity: AppCompatActivity,
        resume: LastPlaybackStore.Resume.Vod,
        awaitNetworkMs: Long,
        canLaunchNow: () -> Boolean
    ): Boolean {
        if (awaitNetworkMs > 0L) {
            NetworkAwait.awaitInternet(activity, awaitNetworkMs)
            if (activity.isFinishing || activity.isDestroyed) return false
        }
        if (!canLaunchNow() || playerAlreadyOpen()) return false
        TramaLog.d(TAG, "Último contenido: VOD \"${resume.title}\" en ${resume.positionMs}ms")
        AppLifecycle.markPlayerLaunching()
        activity.startActivity(
            VodPlayerIntent.create(
                context = activity,
                videoUrl = resume.url,
                userAgent = resume.userAgent,
                title = resume.title,
                catalogItem = resume.catalogItem,
                resumePositionMs = resume.positionMs,
                recordingId = resume.recordingId,
                startupResume = true
            )
        )
        return true
    }

    /**
     * Abre el último canal en directo guardado (mismas reglas que el arranque: control parental,
     * sin esperas). Lo usa el VOD reabierto al arrancar cuando el usuario pulsa Atrás, para no
     * salir de la app ni dejar la pantalla en negro. Sin canal guardado, no hace nada.
     * Llamar DESPUÉS de `finish()`: el reproductor que se cierra no cuenta como abierto.
     */
    suspend fun launchLastLiveChannel(activity: AppCompatActivity): Boolean {
        val container = TramaApplication.from(activity).container
        val stored = container.lastPlayedChannelStore.load() ?: return false
        val config = container.configRepository.currentConfig()
        return launchResolved(activity, config, stored, awaitNetworkMs = 0L, canLaunchNow = { true })
    }

    /**
     * Ya hay un reproductor abierto (p. ej. el que se conservó tras la suspensión, o el que abrió
     * otra petición de arranque un instante antes): no se abre otro encima. Se comprueba justo
     * antes de abrir, tras las esperas, que es cuando dos peticiones pueden haberse cruzado.
     */
    private fun playerAlreadyOpen(): Boolean {
        val open = AppLifecycle.hasActivePlayer()
        if (open) TramaLog.d(TAG, "No se abre el último contenido: ya hay un reproductor abierto")
        return open
    }

    /** El canal guardado, o el siguiente sin PIN de su lista si está bloqueado; null si no hay ninguno. */
    private suspend fun resolveStartChannel(
        activity: AppCompatActivity,
        config: AppConfig,
        stored: PlayerChannelItem
    ): PlayerChannelItem? {
        val parentalActive = ParentalControlEvaluator.isActive(config) && config.parentalProtectChannels
        if (!parentalActive) return stored
        // Camino rápido: el almacén guarda channelId (compuesto) + playlistId + streamId, que son
        // exactamente las claves candidatas del bloqueo -> se decide sin tocar el catálogo.
        if (!ParentalControlEvaluator.isChannelBlocked(config, stored)) return stored

        val all = PerfTrace.span("LAST_CHANNEL_LOAD_ALL_CHANNELS") {
            runCatching {
                TramaApplication.from(activity).container.playerZapChannelLoader.loadAllChannels()
            }.getOrElse { error ->
                TramaLog.w(TAG, "No se pudo cargar el catálogo para buscar un canal sin PIN", error)
                emptyList()
            }
        }
        val next = nextUnprotectedChannel(config, all, stored)
        if (next != null) {
            TramaLog.d(TAG, "Último canal bloqueado (${stored.title}); se abre el siguiente sin PIN: ${next.title}")
        } else {
            TramaLog.d(TAG, "Último canal bloqueado y sin alternativa sin PIN en su lista: no se abre nada")
        }
        return next
    }

    /**
     * El siguiente canal sin PIN después de [current] dentro de su misma lista (playlist), de
     * forma cíclica (tras el último, el primero); `null` si todos están protegidos. Devuelve el
     * propio elemento de [all]. Es la regla del arranque con el último canal bloqueado, y la
     * reutiliza el reproductor cuando la autorización del PIN caduca con un canal protegido en
     * pantalla (`PlayerActivity.onStart`).
     */
    fun nextUnprotectedChannel(
        config: AppConfig,
        all: List<PlayerChannelItem>,
        current: PlayerChannelItem
    ): PlayerChannelItem? {
        val playlistId = current.playlistId
        val sameList = all.filter { playlistId == null || it.playlistId == playlistId }
        if (sameList.isEmpty()) return null
        val start = sameList.indexOfFirst { it.matches(current) }.coerceAtLeast(0)
        for (offset in 1..sameList.size) {
            val next = sameList[(start + offset) % sameList.size]
            if (!ParentalControlEvaluator.isChannelBlocked(config, next)) return next
        }
        return null
    }

    private fun PlayerChannelItem.matches(other: PlayerChannelItem): Boolean =
        (other.channelId.isNotBlank() && channelId == other.channelId) ||
            (other.streamUrl.isNotBlank() && streamUrl == other.streamUrl)
}
