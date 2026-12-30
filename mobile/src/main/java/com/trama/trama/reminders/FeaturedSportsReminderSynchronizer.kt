package com.trama.trama.reminders

import com.trama.trama.data.model.sports.SportsListFilter
import com.trama.trama.data.remote.sports.SportsCountrySupport
import com.trama.trama.data.repository.MyListRepository
import com.trama.trama.data.repository.SportsRepository
import com.trama.trama.ui.sports.SportsCountryNotifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class FeaturedSportsReminderSynchronizer(
    private val sportsRepository: SportsRepository,
    private val myListRepository: MyListRepository,
    private val reminderScheduler: ReminderScheduler
) {

    suspend fun sync(
        countryCode: String = SportsCountryNotifier.lastKnownCountryCode()
    ) = withContext(Dispatchers.IO) {
        if (!SportsCountrySupport.isAvailable(countryCode)) {
            val removed = myListRepository.removeAutoSportsReminders()
            if (removed.isNotEmpty()) {
                reminderScheduler.syncWithDatabase()
            }
            return@withContext
        }

        if (!sportsRepository.isFeaturedAutoRemindersEnabled()) {
            val featuredEvents = runCatching {
                sportsRepository.loadFilteredEvents(SportsListFilter.FEATURED)
            }.getOrDefault(emptyList())
            val removed = myListRepository.removeFeaturedSportsReminders(featuredEvents)
            if (removed.isNotEmpty()) {
                reminderScheduler.syncWithDatabase()
            }
            return@withContext
        }

        val featuredEvents = sportsRepository.loadFilteredEvents(SportsListFilter.FEATURED)
            .filter { it.canSetReminder && it.eventId != null }

        val targetById = featuredEvents.associateBy { it.eventId!! }
        var changed = false

        myListRepository.getAutoSportsReminderEntriesWithKeys().forEach { (key, entry) ->
            val eventId = SportsReminderSupport.eventIdFromAutoKey(key)
                ?: entry.channelId.removePrefix("SPORTS:").toIntOrNull()
            val target = eventId?.let { targetById[it] }
            when {
                target == null -> {
                    if (myListRepository.removeEntryByKey(key)) {
                        changed = true
                    }
                }
                entry.startTime != target.startTimeMs -> {
                    if (myListRepository.upsertAutoSportsReminder(target)) {
                        changed = true
                    }
                }
            }
        }

        featuredEvents.forEach { event ->
            val eventId = event.eventId ?: return@forEach
            // Clave de "ya avisado / silenciado": idTopic o, sin él, eventId (ver autoSuppressionKey).
            val suppressionKey = SportsReminderSupport.autoSuppressionKey(event)
            if (suppressionKey != null && myListRepository.isAutoReminderSuppressed(suppressionKey)) return@forEach
            if (myListRepository.hasManualSportsReminderForEvent(event)) return@forEach
            if (myListRepository.hasAutoSportsReminder(eventId)) return@forEach
            if (myListRepository.upsertAutoSportsReminder(event)) {
                changed = true
            }
        }

        if (changed) {
            reminderScheduler.syncWithDatabase()
        }
    }
}
