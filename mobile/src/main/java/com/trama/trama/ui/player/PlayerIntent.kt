package com.trama.trama.ui.player

import android.content.Context
import android.content.Intent
import com.trama.trama.ui.player.model.PlayerChannelItem

object PlayerIntent {

    const val EXTRA_VIDEO_URL = "VIDEO_URL"
    const val EXTRA_USER_AGENT = "USER_AGENT"
    const val EXTRA_TITLE = "TITLE"
    const val EXTRA_IS_LIVE = "IS_LIVE"
    const val EXTRA_CHANNELS = "CHANNELS"
    const val EXTRA_ZAP_PAYLOAD_ID = "ZAP_PAYLOAD_ID"
    const val EXTRA_CHANNEL_INDEX = "CHANNEL_INDEX"
    const val EXTRA_PROGRAM_TITLE = "PROGRAM_TITLE"
    const val EXTRA_ZAP_SCOPE = "ZAP_SCOPE"
    const val EXTRA_CHANNEL_ID = "CHANNEL_ID"
    const val EXTRA_CHANNEL_LIST_SECTION = "CHANNEL_LIST_SECTION"
    /** Categoría de la guía TV (Canvas) o de la sección "TV" desde la que se lanzó este canal --
     *  ver [PlayerActivity.applyInitialGuideCategory]. `null`/vacío = sin categoría conocida
     *  (comportamiento de siempre: arranca en "Todos los canales"). */
    const val EXTRA_INITIAL_GUIDE_CATEGORY_ID = "INITIAL_GUIDE_CATEGORY_ID"
    const val EXTRA_CATCHUP_MODE = "CATCHUP_MODE"
    const val EXTRA_LIVE_STREAM_URL = "LIVE_STREAM_URL"
    const val EXTRA_CATCHUP_START_MS = "CATCHUP_START_MS"
    const val EXTRA_CATCHUP_END_MS = "CATCHUP_END_MS"
    /** Instante de reloj (epoch ms) en el que arranca el stream de catch-up cuando se reanuda una
     * posición recordada (CatchupResumeStore); 0 = arrancar en el inicio del programa. */
    const val EXTRA_CATCHUP_RESUME_MS = "CATCHUP_RESUME_MS"

    fun create(
        context: Context,
        videoUrl: String,
        userAgent: String? = null,
        title: String? = null,
        programTitle: String? = null,
        isLive: Boolean = true,
        channels: List<PlayerChannelItem> = emptyList(),
        channelIndex: Int = 0,
        zapScope: ZapChannelScope = if (isLive && channels.isEmpty()) {
            ZapChannelScope.ALL_CHANNELS
        } else {
            ZapChannelScope.PROVIDED_LIST
        },
        channelId: String? = null,
        channelListSection: String? = null,
        catchupMode: Boolean = false,
        liveStreamUrl: String? = null,
        catchupStartMs: Long = 0L,
        catchupEndMs: Long = 0L,
        catchupResumeMs: Long = 0L,
        guideCategoryId: String? = null
    ): Intent = Intent(context, PlayerActivity::class.java).apply {
        putExtra(EXTRA_VIDEO_URL, videoUrl)
        putExtra(EXTRA_USER_AGENT, userAgent)
        putExtra(EXTRA_TITLE, title)
        putExtra(EXTRA_PROGRAM_TITLE, programTitle)
        putExtra(EXTRA_IS_LIVE, isLive)
        putExtra(EXTRA_ZAP_SCOPE, zapScope.name)
        putExtra(EXTRA_CATCHUP_MODE, catchupMode)
        if (catchupMode) {
            putExtra(EXTRA_LIVE_STREAM_URL, liveStreamUrl)
            putExtra(EXTRA_CATCHUP_START_MS, catchupStartMs)
            putExtra(EXTRA_CATCHUP_END_MS, catchupEndMs)
            if (catchupResumeMs > catchupStartMs) putExtra(EXTRA_CATCHUP_RESUME_MS, catchupResumeMs)
        }
        channelId?.takeIf { it.isNotBlank() }?.let { putExtra(EXTRA_CHANNEL_ID, it) }
        channelListSection?.takeIf { it.isNotBlank() }?.let { putExtra(EXTRA_CHANNEL_LIST_SECTION, it) }
        guideCategoryId?.takeIf { it.isNotBlank() }?.let { putExtra(EXTRA_INITIAL_GUIDE_CATEGORY_ID, it) }
        if (channels.isNotEmpty()) {
            // El payload viaja en memoria (solo el id cruza el Intent), así que
            // no hace falta compactar los canales: se conservan streamUrlAlternatives.
            //
            // Antes esto se limitaba a catchup/PROVIDED_LIST: con ZapChannelScope.ALL_CHANNELS
            // (p. ej. al pulsar un canal del slider de Inicio) el Intent solo llevaba
            // título/url/id, así que PlayerActivity arrancaba sin logo ni EPG y los mostraba en
            // blanco hasta que loadAllZapChannels() terminaba de escanear TODO el catálogo de
            // TODAS las playlists activas — con una sola lista era demasiado rápido para
            // notarse, con dos o más el escaneo se alarga y el hueco en blanco se hace visible.
            // Ahora fromChannel()/fromCatchup() siempre incluyen el canal ya resuelto (aunque
            // sea el único) como semilla, así la primera pintura ya tiene logo/EPG conocidos y
            // loadAllZapChannels() solo la completa/sustituye en segundo plano.
            val payloadId = PlayerChannelZapPayload.store(channels)
            if (payloadId >= 0L) {
                putExtra(EXTRA_ZAP_PAYLOAD_ID, payloadId)
                putExtra(EXTRA_CHANNEL_INDEX, channelIndex.coerceIn(0, channels.lastIndex))
            }
        }
    }

    fun fromChannel(
        context: Context,
        channel: PlayerChannelItem,
        channels: List<PlayerChannelItem> = emptyList(),
        isLive: Boolean = true,
        zapScope: ZapChannelScope = if (channels.size > 1) {
            ZapChannelScope.PROVIDED_LIST
        } else {
            ZapChannelScope.ALL_CHANNELS
        },
        channelListSection: String? = null,
        /** Categoría activa en la guía/pantalla de origen (ver
         *  [PlayerActivity.applyInitialGuideCategory]) -- el reproductor arranca con esa categoría
         *  como scope de zapeo en vez de "Todos los canales", si se identifica correctamente. */
        guideCategoryId: String? = null
    ): Intent {
        // ALL_CHANNELS también lleva el canal ya resuelto como semilla de 1 elemento (antes iba
        // vacío): loadAllZapChannels() lo sustituye igualmente por el catálogo completo en
        // segundo plano, pero evita que PlayerActivity arranque sin logo/EPG mientras tanto.
        val resolvedChannels = channels.ifEmpty { listOf(channel) }
        val index = resolvedChannels.indexOfFirst {
            (channel.channelId.isNotBlank() && it.channelId == channel.channelId) ||
                it.streamUrl == channel.streamUrl
        }.coerceAtLeast(0)
        return create(
            context = context,
            videoUrl = channel.streamUrl,
            userAgent = channel.userAgent,
            title = channel.title,
            programTitle = channel.programTitle,
            isLive = isLive,
            channels = resolvedChannels,
            channelIndex = index,
            zapScope = zapScope,
            channelId = channel.channelId.takeIf { it.isNotBlank() },
            channelListSection = channelListSection,
            guideCategoryId = guideCategoryId
        )
    }

    fun fromCatchup(
        context: Context,
        channel: PlayerChannelItem,
        catchupUrl: String,
        programTitle: String,
        programStartMs: Long,
        programEndMs: Long,
        channels: List<PlayerChannelItem> = emptyList(),
        zapScope: ZapChannelScope = if (channels.size > 1) {
            ZapChannelScope.PROVIDED_LIST
        } else {
            ZapChannelScope.ALL_CHANNELS
        },
        channelListSection: String? = null,
        resumeWallClockMs: Long = 0L
    ): Intent {
        val resolvedChannels = when (zapScope) {
            ZapChannelScope.PROVIDED_LIST -> channels.ifEmpty { listOf(channel) }
            ZapChannelScope.ALL_CHANNELS -> listOf(channel)
        }
        val index = resolvedChannels.indexOfFirst {
            (channel.channelId.isNotBlank() && it.channelId == channel.channelId) ||
                it.streamUrl == channel.streamUrl
        }.coerceAtLeast(0)
        return create(
            context = context,
            videoUrl = catchupUrl,
            userAgent = channel.userAgent,
            title = channel.title,
            programTitle = programTitle,
            isLive = true,
            channels = resolvedChannels,
            channelIndex = index,
            zapScope = zapScope,
            channelId = channel.channelId.takeIf { it.isNotBlank() },
            channelListSection = channelListSection,
            catchupMode = true,
            liveStreamUrl = channel.streamUrl,
            catchupStartMs = programStartMs,
            catchupEndMs = programEndMs,
            catchupResumeMs = resumeWallClockMs
        )
    }
}
