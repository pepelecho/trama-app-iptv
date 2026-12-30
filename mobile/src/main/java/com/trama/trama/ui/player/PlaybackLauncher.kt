package com.trama.trama.ui.player

import android.content.Context
import android.content.Intent
import com.trama.trama.TramaApplication
import com.trama.trama.core.util.TramaLog
import com.trama.trama.core.util.findFragmentActivity
import com.trama.trama.data.local.model.ExternalPlayerMode
import com.trama.trama.parental.ParentalControlGate
import com.trama.trama.ui.player.model.PlayerChannelItem

object PlaybackLauncher {

    fun launchLive(
        context: Context,
        url: String,
        title: String?,
        channel: PlayerChannelItem? = null,
        buildInternalIntent: () -> Intent
    ) {
        val external = shouldUseExternalPlayer(context, isLive = true, channel = channel)
        // INSTRUMENTACIÓN TEMPORAL (tag PLAYBACK_URL): a qué reproductor va este LIVE. Solo log.
        TramaLog.d(
            "PLAYBACK_URL",
            "[PLAYBACK_URL] stage=LAUNCH type=LIVE externalPlayer=$external " +
                "streamId=${channel?.streamId ?: "-"} url=$url"
        )
        if (external) {
            ExternalStreamLauncher.open(context, url, title)
            return
        }

        val activity = context.findFragmentActivity()
        if (activity != null) {
            ParentalControlGate.requestChannelAccess(
                activity = activity,
                channel = channel,
                channelTitle = title ?: channel?.title,
                // Si hizo falta PIN, la autorización ya está en ParentalControlSession: el
                // reproductor la consulta en startPlaybackRequest() y deja sonar el canal.
                onGranted = { activity.startActivity(buildInternalIntent()) }
            )
            return
        }

        context.startActivity(buildInternalIntent())
    }

    fun shouldUseExternalPlayer(
        context: Context,
        isLive: Boolean,
        channel: PlayerChannelItem? = null
    ): Boolean {
        val container = TramaApplication.from(context).container
        channel?.optionsKey?.takeIf { it.isNotBlank() }?.let { optionsKey ->
            container.channelOptionsStore.getExternalPlayerOverride(optionsKey)?.let { return it }
        }
        val config = container.configRepository.configState.value
        return ExternalPlayerMode.shouldUseExternal(config.externalPlayerMode, isLive)
    }
}
