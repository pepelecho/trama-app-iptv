package com.trama.trama.ui.content.mylist

import android.content.Context
import android.text.format.DateUtils
import com.trama.trama.R
import com.trama.trama.data.model.mylist.MyListExpiry
import com.trama.trama.data.model.mylist.TvListEntry
import com.trama.trama.data.repository.ConfigRepository
import com.trama.trama.data.repository.MyListRepository
import com.trama.trama.reminders.ReminderTimingResolver
import com.trama.trama.ui.content.model.ExpandableScheduleItem
import com.trama.trama.ui.player.model.PlayerChannelItem
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Una fila de "Mi lista" (recordatorio o programa guardado) con su estado y lo que se puede hacer
 * con ella. Común a TV y móvil.
 */
data class MyListRow(
    val key: String,
    val entry: TvListEntry,
    val isReminder: Boolean,
    val status: Status,
    /** Recordatorios: próximo aviso (0 = ninguno, ya avisó). */
    val notifyAtMs: Long,
    /** Canal en las listas del usuario (null = ya no está). */
    val channel: PlayerChannelItem?,
    /** Hasta cuándo se puede ver en catch-up (null = no se puede). */
    val catchupUntilMs: Long?,
    /** Programas guardados: ya tiene un recordatorio puesto. */
    val hasReminder: Boolean = false
) {
    enum class Status { UPCOMING, SNOOZED, AIRING, ENDED }

    val canWatchLive: Boolean get() = status == Status.AIRING && channel != null

    fun canWatchCatchup(nowMs: Long = System.currentTimeMillis()): Boolean =
        channel != null && catchupUntilMs != null && entry.startTime <= nowMs && nowMs < catchupUntilMs

    val canCancelSnooze: Boolean get() = status == Status.SNOOZED

    val canSetReminder: Boolean get() = !isReminder && status == Status.UPCOMING && !hasReminder
}

/**
 * Construye las filas de las secciones "Recordatorios" y "Programas", ordenadas por hora de inicio
 * (así quedan agrupadas por día). Lo que ya no tiene sentido no aparece aunque la limpieza
 * periódica aún no lo haya borrado: recordatorios de programas terminados, y programas terminados
 * que no se pueden ver en catch-up (o que ya salieron del archivo).
 */
class MyListRowsBuilder(
    private val repository: MyListRepository,
    private val availability: MyListProgramAvailability,
    private val configRepository: ConfigRepository
) {

    suspend fun reminders(nowMs: Long = System.currentTimeMillis()): List<MyListRow> {
        val leadMinutes = configRepository.currentConfig().programReminderMinutes
        return repository.getReminderEntriesWithKeys().mapNotNull { (key, entry) ->
            if (nowMs >= MyListExpiry.endOf(entry)) return@mapNotNull null
            val status = when {
                entry.snoozedUntilMs > 0L -> MyListRow.Status.SNOOZED
                entry.startTime <= nowMs -> MyListRow.Status.AIRING
                else -> MyListRow.Status.UPCOMING
            }
            val notifyAtMs = when {
                status == MyListRow.Status.SNOOZED -> entry.snoozedUntilMs
                status == MyListRow.Status.UPCOMING && entry.notifiedAtMs <= 0L ->
                    ReminderTimingResolver.fireTimeForTv(entry, leadMinutes).coerceAtLeast(nowMs)
                else -> 0L
            }
            val channel = availability.resolveChannel(entry)
            MyListRow(
                key = key,
                entry = entry,
                isReminder = true,
                status = status,
                notifyAtMs = notifyAtMs,
                channel = channel,
                catchupUntilMs = if (entry.startTime <= nowMs) availability.catchupAvailableUntil(entry, channel) else null
            )
        }
    }

    suspend fun programs(nowMs: Long = System.currentTimeMillis()): List<MyListRow> {
        val reminderKeys = repository.getReminderEntriesWithKeys().mapTo(HashSet()) { it.first }
        return repository.getTvProgramEntriesWithKeys().mapNotNull { (key, entry) ->
            val end = MyListExpiry.endOf(entry)
            val status = when {
                nowMs >= end -> MyListRow.Status.ENDED
                entry.startTime <= nowMs -> MyListRow.Status.AIRING
                else -> MyListRow.Status.UPCOMING
            }
            val channel = availability.resolveChannel(entry)
            val catchupUntil = if (status == MyListRow.Status.UPCOMING) null else availability.catchupAvailableUntil(entry, channel)
            if (status == MyListRow.Status.ENDED && (catchupUntil == null || nowMs >= catchupUntil)) return@mapNotNull null
            MyListRow(
                key = key,
                entry = entry,
                isReminder = false,
                status = status,
                notifyAtMs = 0L,
                channel = channel,
                catchupUntilMs = catchupUntil,
                hasReminder = REMINDER_PREFIX + key.removePrefix(PROGRAM_PREFIX) in reminderKeys
            )
        }
    }

    private companion object {
        // Mismo formato de clave para los dos tipos (MyListRepository.tvEntryKey): "TIPO:canal:inicio:nombre".
        const val REMINDER_PREFIX = "REMINDER:"
        const val PROGRAM_PREFIX = "TV_PROGRAM:"
    }
}

/** Texto de una fila de "Mi lista" para las listas de TV y móvil. */
object MyListRowFormatter {

    private fun timeFormat() = SimpleDateFormat("HH:mm", Locale.getDefault())

    fun toScheduleItem(context: Context, row: MyListRow, nowMs: Long = System.currentTimeMillis()): ExpandableScheduleItem {
        val entry = row.entry
        val time = timeFormat()
        return ExpandableScheduleItem(
            fecha = dayLabel(context, entry.startTime),
            titulo = entry.programName,
            hora = "${time.format(Date(entry.startTime))}h - ${time.format(Date(entry.endTime))}h · ${entry.channelName}",
            descripcion = entry.programDescription.orEmpty(),
            urlLogo = entry.channelLogoUrl,
            sourceKey = row.key,
            removeIconRes = if (row.isReminder) R.drawable.ic_alarm_fill else R.drawable.ic_minus_fill,
            supportsPlayback = row.canWatchLive || row.canWatchCatchup(nowMs),
            estado = statusLabel(context, row)
        )
    }

    private fun statusLabel(context: Context, row: MyListRow): String {
        val time = timeFormat()
        return when (row.status) {
            MyListRow.Status.SNOOZED ->
                context.getString(R.string.my_list_status_snoozed, time.format(Date(row.notifyAtMs)))
            MyListRow.Status.AIRING -> context.getString(R.string.my_list_status_airing)
            MyListRow.Status.ENDED -> row.catchupUntilMs?.let {
                context.getString(
                    R.string.my_list_status_catchup_until,
                    DateUtils.formatDateTime(
                        context,
                        it,
                        DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH
                    )
                )
            }.orEmpty()
            MyListRow.Status.UPCOMING -> when {
                row.isReminder && row.notifyAtMs > 0L ->
                    context.getString(R.string.my_list_status_notify_at, time.format(Date(row.notifyAtMs)))
                row.isReminder ->
                    context.getString(R.string.my_list_status_starts_at, time.format(Date(row.entry.startTime)))
                row.hasReminder -> context.getString(R.string.my_list_status_reminder_set)
                else -> ""
            }
        }
    }

    /** "Hoy", "Mañana" o la fecha corta en el idioma de la app (antes iba siempre en español). */
    private fun dayLabel(context: Context, timestamp: Long): String {
        val target = Calendar.getInstance().apply { timeInMillis = timestamp }
        val today = Calendar.getInstance()
        val tomorrow = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, 1) }
        return when {
            sameDay(target, today) -> context.getString(R.string.tv_program_day_today)
            sameDay(target, tomorrow) -> context.getString(R.string.tv_program_day_tomorrow)
            else -> DateUtils.formatDateTime(
                context,
                timestamp,
                DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH or DateUtils.FORMAT_NO_YEAR
            )
        }
    }

    private fun sameDay(first: Calendar, second: Calendar): Boolean =
        first.get(Calendar.YEAR) == second.get(Calendar.YEAR) &&
            first.get(Calendar.DAY_OF_YEAR) == second.get(Calendar.DAY_OF_YEAR)
}
