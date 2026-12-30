package com.trama.trama.data.repository

import android.content.Context
import com.trama.trama.R
import com.trama.trama.core.util.TramaLog
import com.trama.trama.reminders.ReminderChannelResolver
import com.trama.trama.reminders.ReminderReliabilityHelper
import com.trama.trama.reminders.ReminderScheduler
import com.trama.trama.ui.content.model.SportsEvent
import com.trama.trama.ui.content.model.TvChannel
import com.trama.trama.ui.content.model.TvProgram
import com.trama.trama.ui.player.PlaybackLauncher
import com.trama.trama.ui.player.PlayerIntent
import com.trama.trama.ui.player.ZapChannelScope
import com.trama.trama.ui.player.model.PlayerChannelItem

class ReminderManager(
    private val appContext: Context,
    private val myListRepository: MyListRepository,
    private val scheduler: ReminderScheduler,
    private val channelResolver: ReminderChannelResolver
) {

    sealed class Target {
        data class ProgramReminder(val channel: TvChannel, val program: TvProgram) : Target()
        data class SportsReminder(val event: SportsEvent) : Target()
    }

    suspend fun isActive(target: Target): Boolean = when (target) {
        is Target.ProgramReminder -> myListRepository.isTvReminderActive(target.channel, target.program)
        is Target.SportsReminder -> myListRepository.isSportsEventActive(target.event)
    }

    suspend fun toggle(target: Target): Boolean {
        val activated = when (target) {
            is Target.ProgramReminder ->
                myListRepository.toggleTvReminder(target.channel, target.program)
            is Target.SportsReminder -> myListRepository.toggleSportsEvent(target.event)
        }
        runCatching {
            scheduler.syncWithDatabase()
        }.onFailure { error ->
            TramaLog.w(TAG, "Error al sincronizar alarmas de recordatorio", error)
        }
        if (activated) {
            ReminderReliabilityHelper.notifySetupNeededIfMissing(appContext)
        }
        return activated
    }

    suspend fun resolveSportsPlayback(channelsName: String): PlayerChannelItem? =
        channelResolver.resolveSportsChannelByName(channelsName)

    fun launchPlayback(context: Context, channel: PlayerChannelItem) {
        PlaybackLauncher.launchLive(
            context = context,
            url = channel.streamUrl,
            title = channel.title,
            channel = channel
        ) {
            PlayerIntent.fromChannel(
                context = context,
                channel = channel,
                isLive = true,
                zapScope = ZapChannelScope.ALL_CHANNELS
            )
        }
    }

    suspend fun loadTvReminderStates(
        channel: TvChannel,
        programs: List<TvProgram>
    ): Map<Long, Boolean> = programs.associate { program ->
        program.startTime to isActive(Target.ProgramReminder(channel, program))
    }

    fun reminderIcon(isActive: Boolean): Int =
        if (isActive) R.drawable.ic_alarm_fill else R.drawable.ic_alarm

    fun activatedMessageRes(): Int = R.string.tv_reminder_set

    fun deactivatedMessageRes(): Int = R.string.tv_reminder_removed

    companion object {
        private const val TAG = "ReminderManager"
    }
}
