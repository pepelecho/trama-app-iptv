package com.trama.trama.ui.content.mylist

import android.widget.Toast
import androidx.fragment.app.FragmentActivity
import com.trama.trama.R
import com.trama.trama.TramaApplication
import com.trama.trama.data.repository.ReminderManager
import com.trama.trama.ui.androidtv.reminders.TvReminderPresenter
import com.trama.trama.ui.content.model.TvChannel
import com.trama.trama.ui.content.model.TvProgram
import com.trama.trama.ui.player.CatchupPlaybackLauncher
import com.trama.trama.ui.player.model.PlayerChannelItem

/** Acciones de una fila de "Mi lista" (TV y móvil). */
object MyListActions {

    /** "Ver canal": en directo, pasando por el control parental (mismo camino que "Ver" de un aviso). */
    fun watchLive(activity: FragmentActivity, row: MyListRow) {
        val channel = row.channel ?: return channelUnavailable(activity)
        TvReminderPresenter.watch(activity, channel)
    }

    /** "Ver desde el principio": catch-up del programa, como desde la guía. */
    suspend fun watchFromStart(activity: FragmentActivity, row: MyListRow) {
        val channel = row.channel ?: return channelUnavailable(activity)
        CatchupPlaybackLauncher.launch(activity, channel.toTvChannel(), row.toTvProgram())
    }

    /** "Activar recordatorio" de un programa guardado que aún no ha empezado. */
    suspend fun setReminder(activity: FragmentActivity, row: MyListRow) {
        val reminderManager = TramaApplication.from(activity).container.reminderManager
        val target = ReminderManager.Target.ProgramReminder(row.toTvChannel(), row.toTvProgram())
        if (reminderManager.isActive(target)) return
        val active = reminderManager.toggle(target)
        val messageRes = if (active) reminderManager.activatedMessageRes() else reminderManager.deactivatedMessageRes()
        Toast.makeText(activity, messageRes, Toast.LENGTH_SHORT).show()
    }

    private fun channelUnavailable(activity: FragmentActivity) {
        Toast.makeText(activity, R.string.my_list_channel_unavailable, Toast.LENGTH_SHORT).show()
    }

    private fun MyListRow.toTvProgram(): TvProgram = TvProgram(
        name = entry.programName,
        description = entry.programDescription,
        startTime = entry.startTime,
        endTime = entry.endTime,
        category = entry.programCategory
    )

    /**
     * Canal con los datos GUARDADOS en la entrada: el recordatorio se identifica por su id, su
     * nombre de programa y su hora (MyListRepository.tvEntryKey), así que debe coincidir con ellos.
     */
    private fun MyListRow.toTvChannel(): TvChannel = TvChannel(
        id = entry.channelId,
        name = entry.channelName,
        logoUrl = entry.channelLogoUrl,
        programs = emptyList(),
        streamUrl = entry.channelStreamUrl ?: channel?.streamUrl,
        playlistId = entry.playlistId ?: channel?.playlistId
    )

    private fun PlayerChannelItem.toTvChannel(): TvChannel = TvChannel(
        id = channelId,
        name = title,
        logoUrl = logoUrl,
        programs = emptyList(),
        streamUrl = streamUrl,
        streamUrlAlternatives = streamUrlAlternatives,
        playlistId = playlistId,
        userAgent = userAgent,
        hasCatchup = hasCatchup,
        streamId = streamId,
        catchupArchiveDays = catchupArchiveDays,
        catchupArchiveStartMs = catchupArchiveStartMs,
        optionsKey = optionsKey
    )
}
