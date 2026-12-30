package com.trama.trama.reminders

import android.annotation.SuppressLint
import android.os.Bundle
import com.trama.trama.ui.common.TramaAppCompatActivity
import com.trama.trama.R
import com.trama.trama.ui.player.PlaybackLauncher
import com.trama.trama.ui.player.PlayerIntent
import com.trama.trama.ui.player.ZapChannelScope
import com.trama.trama.ui.player.model.PlayerChannelItem

/**
 * Puente transparente para abrir el reproductor desde acciones de notificación.
 */
@SuppressLint("CustomSplashScreen")
class ReminderLaunchActivity : TramaAppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val channel = channelFromIntent(intent)
        if (channel != null) {
            PlaybackLauncher.launchLive(
                context = this,
                url = channel.streamUrl,
                title = channel.title,
                channel = channel
            ) {
                PlayerIntent.fromChannel(
                    context = this,
                    channel = channel,
                    isLive = true,
                    zapScope = ZapChannelScope.ALL_CHANNELS
                )
            }
        }

        finish()
    }

    companion object {
        fun channelFromIntent(intent: android.content.Intent): PlayerChannelItem? {
            val streamUrl = intent.getStringExtra(ReminderAlarmContract.EXTRA_STREAM_URL)?.trim().orEmpty()
            if (streamUrl.isBlank()) return null
            return PlayerChannelItem(
                channelId = intent.getStringExtra(ReminderAlarmContract.EXTRA_CHANNEL_ID).orEmpty(),
                title = intent.getStringExtra(ReminderAlarmContract.EXTRA_CHANNEL_TITLE).orEmpty(),
                programTitle = intent.getStringExtra(ReminderAlarmContract.EXTRA_PROGRAM_TITLE).orEmpty(),
                streamUrl = streamUrl,
                userAgent = intent.getStringExtra(ReminderAlarmContract.EXTRA_USER_AGENT),
                logoUrl = intent.getStringExtra(ReminderAlarmContract.EXTRA_CHANNEL_LOGO_URL).orEmpty()
            )
        }

        fun launchIntent(
            context: android.content.Context,
            channel: PlayerChannelItem
        ): android.content.Intent {
            return android.content.Intent(context, ReminderLaunchActivity::class.java).apply {
                putExtra(ReminderAlarmContract.EXTRA_STREAM_URL, channel.streamUrl)
                putExtra(ReminderAlarmContract.EXTRA_CHANNEL_ID, channel.channelId)
                putExtra(ReminderAlarmContract.EXTRA_CHANNEL_TITLE, channel.title)
                putExtra(ReminderAlarmContract.EXTRA_PROGRAM_TITLE, channel.programTitle)
                putExtra(ReminderAlarmContract.EXTRA_USER_AGENT, channel.userAgent)
                putExtra(ReminderAlarmContract.EXTRA_CHANNEL_LOGO_URL, channel.logoUrl)
                addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
        }
    }
}
