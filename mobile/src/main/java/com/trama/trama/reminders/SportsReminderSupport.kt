package com.trama.trama.reminders

import com.trama.trama.data.model.mylist.SportsListEntry
import com.trama.trama.data.model.mylist.TvListEntry
import com.trama.trama.data.repository.ReminderManager
import com.trama.trama.data.sports.SportsDateHelper
import com.trama.trama.ui.content.model.SportsEvent
import com.trama.trama.ui.content.model.TvChannel
import com.trama.trama.ui.content.model.TvProgram
import java.util.Date

object SportsReminderSupport {

    private const val DEFAULT_EVENT_DURATION_MS = 3 * 60 * 60 * 1000L
    private const val MANUAL_KEY_PREFIX = "REMINDER:SPORTS_MANUAL:"
    private const val AUTO_KEY_PREFIX = "REMINDER:SPORTS_AUTO:"
    private const val LEGACY_AUTO_KEY_PREFIX = "SPORTS_AUTO:"
    private const val LEGACY_MANUAL_KEY_PREFIX = "REMINDER:SPORTS:"
    private const val LEGACY_CONTENT_KEY_PREFIX = "SPORTS:"
    /** Prefijo de la clave de supresión cuando el evento no trae idTopic (ver [autoSuppressionKey]). */
    private const val EVENT_ID_SUPPRESSION_PREFIX = "event:"

    fun isAutoReminderKey(itemKey: String?): Boolean =
        itemKey != null && (
            itemKey.startsWith(AUTO_KEY_PREFIX) ||
                itemKey.startsWith(LEGACY_AUTO_KEY_PREFIX)
            )

    fun isManualReminderKey(itemKey: String?): Boolean =
        itemKey != null && (
            itemKey.startsWith(MANUAL_KEY_PREFIX) ||
                isLegacyManualReminderKeyInternal(itemKey)
            )

    fun isSportsReminderKey(itemKey: String): Boolean =
        isAutoReminderKey(itemKey) || isManualReminderKey(itemKey)

    fun manualKey(event: SportsEvent): String? {
        resolveIdTopic(event)?.let { return manualKey(it) }
        event.eventId?.takeIf { it > 0 }?.let { return "${MANUAL_KEY_PREFIX}id:$it" }
        val startMs = resolveStartTimeMs(event) ?: return null
        return "$LEGACY_MANUAL_KEY_PREFIX${event.name.hashCode()}:$startMs:${event.name}"
    }

    fun manualKey(idTopic: String): String = "$MANUAL_KEY_PREFIX$idTopic"

    fun autoKey(eventId: Int): String = "$AUTO_KEY_PREFIX$eventId"

    fun resolveIdTopic(event: SportsEvent): String? =
        event.idTopic?.takeIf { it.isNotBlank() }

    fun idTopicFromAutoKey(itemKey: String): String? = when {
        itemKey.startsWith(AUTO_KEY_PREFIX) -> {
            val suffix = itemKey.removePrefix(AUTO_KEY_PREFIX)
            if (suffix.isBlank() || suffix.toIntOrNull() != null) null else suffix
        }
        else -> null
    }

    fun eventIdFromAutoKey(itemKey: String): Int? = when {
        itemKey.startsWith(AUTO_KEY_PREFIX) ->
            itemKey.removePrefix(AUTO_KEY_PREFIX).toIntOrNull()
        itemKey.startsWith(LEGACY_AUTO_KEY_PREFIX) ->
            itemKey.removePrefix(LEGACY_AUTO_KEY_PREFIX).toIntOrNull()
        else -> null
    }

    fun idTopicFromReminderKey(itemKey: String, entry: TvListEntry? = null): String? {
        entry?.sportsIdTopic?.takeIf { it.isNotBlank() }?.let { return it }
        idTopicFromAutoKey(itemKey)?.let { return it }
        if (itemKey.startsWith(MANUAL_KEY_PREFIX)) {
            val suffix = itemKey.removePrefix(MANUAL_KEY_PREFIX)
            if (suffix.startsWith("id:")) return null
            return suffix.takeIf { it.isNotBlank() }
        }
        return null
    }

    fun eventIdFromReminderKey(itemKey: String): Int? {
        eventIdFromAutoKey(itemKey)?.let { return it }
        if (itemKey.startsWith(MANUAL_KEY_PREFIX)) {
            val suffix = itemKey.removePrefix(MANUAL_KEY_PREFIX)
            if (suffix.startsWith("id:")) {
                return suffix.removePrefix("id:").toIntOrNull()
            }
            return suffix.toIntOrNull()
        }
        if (itemKey.startsWith(LEGACY_MANUAL_KEY_PREFIX) &&
            !itemKey.startsWith(AUTO_KEY_PREFIX)
        ) {
            val withoutPrefix = itemKey.removePrefix(LEGACY_MANUAL_KEY_PREFIX)
            withoutPrefix.substringBefore(":").toIntOrNull()?.let { return it }
        }
        return null
    }

    fun isLegacyManualReminderKey(itemKey: String): Boolean = isLegacyManualReminderKeyInternal(itemKey)

    /**
     * Clave con la que se marca un evento como "ya avisado / silenciado" para que
     * FeaturedSportsReminderSynchronizer no vuelva a crear su recordatorio automático: el idTopic
     * del evento o, si la API no lo trae, su eventId. Antes solo valía el idTopic y, como la clave
     * automática es `REMINDER:SPORTS_AUTO:<eventId>`, tras entregar el aviso no había forma de
     * marcarlo: el siguiente sync() recreaba el recordatorio con el aviso ya vencido y volvía a
     * sonar "ahora mismo" (segunda notificación, minutos antes del evento).
     */
    fun autoSuppressionKey(idTopic: String?, eventId: Int?): String? =
        idTopic?.takeIf { it.isNotBlank() }
            ?: eventId?.takeIf { it > 0 }?.let { "$EVENT_ID_SUPPRESSION_PREFIX$it" }

    fun autoSuppressionKey(event: SportsEvent): String? =
        autoSuppressionKey(resolveIdTopic(event), event.eventId)

    /** Igual que [autoSuppressionKey] pero a partir de la clave de "Mi lista" y su entrada (si aún existe). */
    fun autoSuppressionKeyFromReminder(itemKey: String, entry: TvListEntry?): String? =
        autoSuppressionKey(
            idTopic = idTopicFromReminderKey(itemKey, entry),
            eventId = eventIdFromReminderKey(itemKey)
                ?: entry?.channelId?.removePrefix(LEGACY_CONTENT_KEY_PREFIX)?.toIntOrNull()
        )

    fun matchesEvent(
        event: SportsEvent,
        itemKey: String,
        entry: TvListEntry? = null
    ): Boolean {
        resolveIdTopic(event)?.let { targetTopic ->
            idTopicFromReminderKey(itemKey, entry)?.takeIf { it == targetTopic }?.let { return true }
            entry?.sportsIdTopic?.takeIf { it == targetTopic }?.let { return true }
            event.eventId?.takeIf { it > 0 }?.let { targetEventId ->
                if (itemKey == autoKey(targetEventId)) return true
                eventIdFromReminderKey(itemKey)?.takeIf { it == targetEventId }?.let { return true }
                entry?.channelId?.removePrefix("SPORTS:")?.toIntOrNull()
                    ?.takeIf { it == targetEventId }
                    ?.let { return true }
            }
            return false
        }
        val targetEventId = event.eventId?.takeIf { it > 0 }
        if (targetEventId != null) {
            if (itemKey == autoKey(targetEventId)) return true
            eventIdFromReminderKey(itemKey)?.takeIf { it == targetEventId }?.let { return true }
            entry?.channelId?.removePrefix("SPORTS:")?.toIntOrNull()
                ?.takeIf { it == targetEventId }
                ?.let { return true }
            return false
        }
        if (manualKey(event) == itemKey) return true
        return entry?.programName == event.name &&
            entry.startTime == resolveStartTimeMs(event)
    }

    private fun isLegacyManualReminderKeyInternal(itemKey: String): Boolean {
        if (!itemKey.startsWith(LEGACY_MANUAL_KEY_PREFIX)) return false
        if (itemKey.startsWith(AUTO_KEY_PREFIX)) return false
        if (itemKey.startsWith(MANUAL_KEY_PREFIX)) return false
        return true
    }

    fun toProgramReminder(event: SportsEvent): ReminderManager.Target.ProgramReminder? {
        val startMs = resolveStartTimeMs(event) ?: return null
        val endMs = startMs + DEFAULT_EVENT_DURATION_MS
        val channel = TvChannel(
            id = sportsChannelId(event),
            name = event.channelsname,
            logoUrl = event.logoUrl1.orEmpty(),
            programs = emptyList(),
            streamUrl = null,
            playlistId = null
        )
        val program = TvProgram(
            name = event.name,
            description = listOf(event.sportType, event.league)
                .filter { it.isNotBlank() }
                .joinToString(" · "),
            startTime = startMs,
            endTime = endMs,
            category = event.sportType
        )
        return ReminderManager.Target.ProgramReminder(channel, program)
    }

    fun toTvListEntry(event: SportsEvent): TvListEntry? {
        val target = toProgramReminder(event) ?: return null
        return tvListEntry(
            channel = target.channel,
            program = target.program,
            sportsFavorite = event.isFavorite,
            sportsIdTopic = resolveIdTopic(event)
        )
    }

    fun toTvListEntry(entry: SportsListEntry): TvListEntry? =
        toTvListEntry(entry.toSportsEvent())

    fun toSportsEvent(entry: TvListEntry, itemKey: String? = null): SportsEvent {
        val startDate = Date(entry.startTime)
        val descriptionParts = entry.programDescription.orEmpty().split(" · ").map { it.trim() }
        return SportsEvent(
            name = entry.programName,
            date = SportsDateHelper.formatearFecha(startDate),
            sportType = entry.programCategory.orEmpty().ifBlank {
                descriptionParts.firstOrNull().orEmpty()
            },
            league = descriptionParts.getOrElse(1) { "" },
            hours = SportsDateHelper.formatearHora(startDate),
            isLive = entry.startTime <= System.currentTimeMillis() && entry.endTime > System.currentTimeMillis(),
            isFavorite = entry.sportsFavorite || isAutoReminderKey(itemKey),
            channelsname = entry.channelName,
            imageUrl = "",
            logoUrl1 = entry.channelLogoUrl.takeIf { it.isNotBlank() },
            logoUrl2 = null,
            logoUrl3 = null,
            logoUrl4 = null,
            startTimeMs = entry.startTime,
            eventId = entry.channelId.removePrefix("SPORTS:").toIntOrNull(),
            idTopic = entry.sportsIdTopic,
            canSetReminder = entry.startTime > System.currentTimeMillis()
        )
    }

    fun tvListEntry(
        channel: TvChannel,
        program: TvProgram,
        sportsFavorite: Boolean = false,
        sportsIdTopic: String? = null
    ): TvListEntry =
        TvListEntry(
            channelId = channel.id,
            channelName = channel.name,
            channelLogoUrl = channel.logoUrl,
            channelStreamUrl = channel.streamUrl,
            playlistId = channel.playlistId,
            programName = program.name,
            programDescription = program.description,
            programCategory = program.category,
            startTime = program.startTime,
            endTime = program.endTime,
            sportsFavorite = sportsFavorite,
            sportsIdTopic = sportsIdTopic
        )

    fun resolveStartTimeMs(event: SportsEvent): Long? =
        event.startTimeMs?.takeIf { it > 0L }
            ?: SportsReminderTimeParser.parseStartTimeMs(event.date, event.hours)

    fun sportsChannelId(event: SportsEvent): String =
        event.eventId?.takeIf { it > 0 }?.let { "SPORTS:$it" }
            ?: resolveIdTopic(event)?.let { "SPORTS_TOPIC:$it" }
            ?: "SPORTS:${event.name.hashCode()}"
}
