package com.trama.trama.data.repository

import com.trama.trama.data.local.dao.MyListDao
import com.trama.trama.data.local.entities.MyListEntryEntity
import com.trama.trama.data.local.enums.MyListEntryType
import com.trama.trama.data.model.catalog.CatalogConstants
import com.trama.trama.data.model.catalog.CatalogItem
import com.trama.trama.data.model.catalog.CatalogKind
import com.trama.trama.data.model.mylist.MyListExpiry
import com.trama.trama.data.model.mylist.SportsListEntry
import com.trama.trama.data.model.mylist.TvListEntry
import com.trama.trama.reminders.ReminderPayload
import com.trama.trama.reminders.SportsAutoReminderSuppressionStore
import com.trama.trama.reminders.SportsReminderSupport
import com.trama.trama.ui.content.model.SportsEvent
import com.trama.trama.ui.content.model.TvChannel
import com.trama.trama.ui.content.model.TvProgram
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject

class MyListRepository(
    private val dao: MyListDao,
    private val sportsAutoReminderSuppressionStore: SportsAutoReminderSuppressionStore
) {

    private data class SportsReminderIndex(
        val manualIdTopics: Set<String>,
        val manualKeysByIdTopic: Map<String, String>,
        val autoEventIds: Set<Int>,
        val autoKeysByEventId: Map<Int, String>,
        val legacyContentKeys: Set<String>,
        val legacyEntries: List<Pair<String, TvListEntry>>
    )

    @Volatile
    private var sportsReminderIndexCache: SportsReminderIndex? = null

    private val changeSignal = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    fun changes(): Flow<Unit> = changeSignal.asSharedFlow()

    suspend fun getCatalogItems(kind: CatalogKind): List<CatalogItem> = withContext(Dispatchers.IO) {
        dao.getByType(kind.toEntryType()).mapNotNull { decodeCatalogItem(it.payloadJson) }
    }

    suspend fun getHomeMyListItems(limit: Int = CatalogConstants.ROW_ITEM_LIMIT): List<CatalogItem> =
        withContext(Dispatchers.IO) {
            getAllCatalogItemsForMore().take(limit)
        }

    suspend fun getAllCatalogItemsForMore(): List<CatalogItem> = withContext(Dispatchers.IO) {
        val movies = dao.getByType(MyListEntryType.MOVIE)
        val series = dao.getByType(MyListEntryType.SERIES)
        (movies + series)
            .sortedByDescending { it.addedAt }
            .mapNotNull { decodeCatalogItem(it.payloadJson) }
    }

    /** Recordatorios deportivos de "Mi lista", por hora de inicio, hasta que termina el evento. */
    suspend fun getSportsEvents(nowMs: Long = System.currentTimeMillis()): List<SportsEvent> = withContext(Dispatchers.IO) {
        dao.getByType(MyListEntryType.REMINDER)
            .filter { SportsReminderSupport.isSportsReminderKey(it.itemKey) }
            .mapNotNull { entity -> decodeTvEntry(entity.payloadJson)?.let { entity.itemKey to it } }
            .filter { (_, entry) -> nowMs < MyListExpiry.endOf(entry) }
            .sortedBy { (_, entry) -> entry.startTime }
            .mapNotNull { (key, entry) -> SportsReminderSupport.toSportsEvent(entry, key) }
    }

    suspend fun isTvReminderActive(channel: TvChannel, program: TvProgram): Boolean =
        withContext(Dispatchers.IO) {
            dao.exists(tvEntryKey(MyListEntryType.REMINDER, tvListEntry(channel, program)))
        }

    suspend fun isTvProgramInList(channel: TvChannel, program: TvProgram): Boolean =
        withContext(Dispatchers.IO) {
            dao.exists(tvEntryKey(MyListEntryType.TV_PROGRAM, tvListEntry(channel, program)))
        }

    suspend fun isSportsEventActive(event: SportsEvent): Boolean = withContext(Dispatchers.IO) {
        findSportsReminderKeysForEvent(event).isNotEmpty()
    }

    suspend fun findSportsReminderKeysForEvent(event: SportsEvent): List<String> =
        withContext(Dispatchers.IO) {
            collectSportsReminderKeysForEvent(event, sportsReminderIndex())
        }

    private suspend fun sportsReminderIndex(): SportsReminderIndex {
        sportsReminderIndexCache?.let { return it }
        return buildSportsReminderIndex().also { sportsReminderIndexCache = it }
    }

    private suspend fun buildSportsReminderIndex(): SportsReminderIndex {
        val manualIdTopics = linkedSetOf<String>()
        val manualKeysByIdTopic = linkedMapOf<String, String>()
        val autoEventIds = linkedSetOf<Int>()
        val autoKeysByEventId = linkedMapOf<Int, String>()
        val legacyContentKeys = linkedSetOf<String>()
        val legacyEntries = ArrayList<Pair<String, TvListEntry>>()

        dao.getByType(MyListEntryType.REMINDER).forEach { entity ->
            if (!SportsReminderSupport.isSportsReminderKey(entity.itemKey)) return@forEach
            when {
                entity.itemKey.startsWith("REMINDER:SPORTS_MANUAL:") -> {
                    val suffix = entity.itemKey.removePrefix("REMINDER:SPORTS_MANUAL:")
                    if (suffix.startsWith("id:")) {
                        decodeTvEntry(entity.payloadJson)?.let {
                            legacyEntries += entity.itemKey to it
                        }
                    } else if (suffix.isNotBlank()) {
                        manualIdTopics += suffix
                        manualKeysByIdTopic[suffix] = entity.itemKey
                    }
                }
                SportsReminderSupport.isAutoReminderKey(entity.itemKey) -> {
                    SportsReminderSupport.eventIdFromAutoKey(entity.itemKey)?.let { eventId ->
                        autoEventIds += eventId
                        autoKeysByEventId[eventId] = entity.itemKey
                    }
                }
                entity.itemKey.startsWith("SPORTS:") && !entity.itemKey.startsWith("SPORTS_AUTO:") -> {
                    legacyContentKeys += entity.itemKey
                }
                else -> {
                    decodeTvEntry(entity.payloadJson)?.let {
                        legacyEntries += entity.itemKey to it
                    }
                }
            }
        }

        return SportsReminderIndex(
            manualIdTopics = manualIdTopics,
            manualKeysByIdTopic = manualKeysByIdTopic,
            autoEventIds = autoEventIds,
            autoKeysByEventId = autoKeysByEventId,
            legacyContentKeys = legacyContentKeys,
            legacyEntries = legacyEntries
        )
    }

    private fun collectSportsReminderKeysForEvent(
        event: SportsEvent,
        index: SportsReminderIndex
    ): List<String> {
        val keys = linkedSetOf<String>()

        SportsReminderSupport.resolveIdTopic(event)?.let { idTopic ->
            index.manualKeysByIdTopic[idTopic]?.let { keys += it }
        }

        event.eventId?.takeIf { it > 0 }?.let { eventId ->
            index.autoKeysByEventId[eventId]?.let { keys += it }
        }

        val legacyContentKey = sportsEventKey(event)
        if (legacyContentKey in index.legacyContentKeys) {
            keys += legacyContentKey
        }

        if (keys.isEmpty()) {
            index.legacyEntries.forEach { (itemKey, entry) ->
                if (SportsReminderSupport.matchesEvent(event, itemKey, entry)) {
                    keys += itemKey
                }
            }
        }

        return keys.toList()
    }

    suspend fun cleanupStaleSportsReminderKeys(event: SportsEvent, keepKey: String? = null): List<String> =
        withContext(Dispatchers.IO) {
            val removed = findSportsReminderKeysForEvent(event)
                .filterNot { it == keepKey }
            if (removed.isEmpty()) return@withContext emptyList()
            removed.forEach { dao.deleteByKey(it) }
            notifyChanged()
            removed
        }

    suspend fun toggleTvReminder(channel: TvChannel, program: TvProgram): Boolean =
        toggleEntry(
            key = tvEntryKey(MyListEntryType.REMINDER, tvListEntry(channel, program)),
            type = MyListEntryType.REMINDER,
            payloadJson = tvListEntry(channel, program).encodeJson().toString()
        )

    suspend fun toggleSportsEvent(event: SportsEvent): Boolean = withContext(Dispatchers.IO) {
        val existingKeys = findSportsReminderKeysForEvent(event)
        if (existingKeys.isNotEmpty()) {
            val suppressionKey = SportsReminderSupport.autoSuppressionKey(event)
            val hadAutoReminder = existingKeys.any { SportsReminderSupport.isAutoReminderKey(it) }
            if (suppressionKey != null && hadAutoReminder) {
                sportsAutoReminderSuppressionStore.suppress(suppressionKey)
            }
            existingKeys.forEach { dao.deleteByKey(it) }
            notifyChanged()
            return@withContext false
        }

        val idTopic = SportsReminderSupport.resolveIdTopic(event)
        SportsReminderSupport.autoSuppressionKey(event)?.let { sportsAutoReminderSuppressionStore.clear(it) }

        val programReminder = SportsReminderSupport.toProgramReminder(event) ?: return@withContext false
        val manualKey = SportsReminderSupport.manualKey(event) ?: return@withContext false
        val tvEntry = SportsReminderSupport.tvListEntry(
            programReminder.channel,
            programReminder.program,
            sportsFavorite = event.isFavorite,
            sportsIdTopic = idTopic
        )
        insertEntry(
            key = manualKey,
            type = MyListEntryType.REMINDER,
            payloadJson = tvEntry.encodeJson().toString()
        )
    }

    /** [suppressionKey]: ver SportsReminderSupport.autoSuppressionKey (idTopic o, sin él, "event:<eventId>"). */
    suspend fun isAutoReminderSuppressed(suppressionKey: String): Boolean = withContext(Dispatchers.IO) {
        sportsAutoReminderSuppressionStore.isSuppressed(suppressionKey)
    }

    /**
     * Marca un evento como "ya avisado" para que FeaturedSportsReminderSynchronizer no vuelva a
     * crear su recordatorio automático en el siguiente sync(). Sin esto, borrar la entrada tras
     * entregar la notificación (lo único que hacía antes) deja al evento indistinguible de uno
     * "todavía sin recordatorio", y el sync lo recrea — con el aviso ya vencido, el scheduler lo
     * reprograma para "ahora mismo" y vuelve a sonar.
     */
    suspend fun suppressAutoSportsReminder(suppressionKey: String) = withContext(Dispatchers.IO) {
        sportsAutoReminderSuppressionStore.suppress(suppressionKey)
    }

    suspend fun toggleTvProgram(channel: TvChannel, program: TvProgram): Boolean =
        toggleEntry(
            key = tvEntryKey(MyListEntryType.TV_PROGRAM, tvListEntry(channel, program)),
            type = MyListEntryType.TV_PROGRAM,
            payloadJson = tvListEntry(channel, program).encodeJson().toString()
        )

    suspend fun isCatalogItemInList(item: CatalogItem): Boolean = withContext(Dispatchers.IO) {
        dao.exists(catalogItemKey(item))
    }

    suspend fun addCatalogItem(item: CatalogItem): Boolean = withContext(Dispatchers.IO) {
        val key = catalogItemKey(item)
        if (dao.exists(key)) return@withContext false
        val inserted = dao.insert(
            MyListEntryEntity(
                entryType = item.kind.toEntryType(),
                itemKey = key,
                payloadJson = item.encodeJson().toString()
            )
        )
        if (inserted != -1L) {
            notifyChanged()
            true
        } else {
            false
        }
    }

    suspend fun removeCatalogItem(item: CatalogItem): Boolean = withContext(Dispatchers.IO) {
        removeEntryByKey(catalogItemKey(item))
    }

    suspend fun removeTvProgramByKey(key: String): Boolean = withContext(Dispatchers.IO) {
        removeEntryByKey(key)
    }

    suspend fun removeReminderByKey(key: String): Boolean = removeEntryByKey(key)

    suspend fun removeEntryByKey(key: String): Boolean = withContext(Dispatchers.IO) {
        if (!dao.exists(key)) return@withContext false
        dao.deleteByKey(key)
        notifyChanged()
        true
    }

    suspend fun getAutoSportsReminderEntriesWithKeys(): List<Pair<String, TvListEntry>> =
        withContext(Dispatchers.IO) {
            dao.getAutoSportsEntries().mapNotNull { entity ->
                decodeTvEntry(entity.payloadJson)?.let { entity.itemKey to it }
                    ?: decodeSportsEntry(entity.payloadJson)?.let { legacy ->
                        SportsReminderSupport.toTvListEntry(legacy)?.let { entity.itemKey to it }
                    }
            }
        }

    suspend fun removeAutoSportsReminders(): List<String> = withContext(Dispatchers.IO) {
        val removed = dao.getAutoSportsEntries()
            .map { it.itemKey }
            .filter { dao.exists(it) }
        removed.forEach { dao.deleteByKey(it) }
        if (removed.isNotEmpty()) {
            notifyChanged()
        }
        removed
    }

    suspend fun hasAutoSportsReminder(eventId: Int): Boolean = withContext(Dispatchers.IO) {
        dao.exists(SportsReminderSupport.autoKey(eventId))
    }

    suspend fun hasManualSportsReminderForEvent(event: SportsEvent): Boolean = withContext(Dispatchers.IO) {
        val index = sportsReminderIndex()
        SportsReminderSupport.resolveIdTopic(event)?.let { idTopic ->
            if (idTopic in index.manualIdTopics) return@withContext true
        }
        findSportsReminderKeysForEvent(event).any { SportsReminderSupport.isManualReminderKey(it) }
    }

    suspend fun upsertAutoSportsReminder(event: SportsEvent): Boolean = withContext(Dispatchers.IO) {
        val eventId = event.eventId ?: return@withContext false
        val idTopic = SportsReminderSupport.resolveIdTopic(event)
        val suppressionKey = SportsReminderSupport.autoSuppressionKey(event)
        if (suppressionKey != null && sportsAutoReminderSuppressionStore.isSuppressed(suppressionKey)) {
            return@withContext false
        }
        val programReminder = SportsReminderSupport.toProgramReminder(event) ?: return@withContext false
        val key = SportsReminderSupport.autoKey(eventId)
        val payload = SportsReminderSupport.tvListEntry(
            programReminder.channel,
            programReminder.program,
            sportsFavorite = event.isFavorite,
            sportsIdTopic = idTopic
        ).encodeJson().toString()
        dao.upsert(
            MyListEntryEntity(
                entryType = MyListEntryType.REMINDER,
                itemKey = key,
                payloadJson = payload
            )
        )
        cleanupStaleSportsReminderKeys(event, keepKey = key)
        notifyChanged()
        true
    }

    suspend fun removeFeaturedSportsReminders(featuredEvents: List<SportsEvent>): List<String> =
        withContext(Dispatchers.IO) {
            val keysToRemove = linkedSetOf<String>()

            dao.getAutoSportsEntries().forEach { keysToRemove.add(it.itemKey) }

            featuredEvents.forEach { event ->
                SportsReminderSupport.manualKey(event)?.let { keysToRemove.add(it) }
                event.eventId?.takeIf { it > 0 }?.let { eventId ->
                    keysToRemove.add(SportsReminderSupport.autoKey(eventId))
                    keysToRemove.add(sportsAutoEventKey(eventId))
                    keysToRemove.add("REMINDER:SPORTS_AUTO:$eventId")
                }
            }

            dao.getByType(MyListEntryType.REMINDER)
                .filter { SportsReminderSupport.isSportsReminderKey(it.itemKey) }
                .forEach { entity ->
                    val entry = decodeTvEntry(entity.payloadJson) ?: return@forEach
                    val matchesFeatured = featuredEvents.any { event ->
                        val manualKey = SportsReminderSupport.manualKey(event)
                        manualKey == entity.itemKey ||
                            (event.eventId != null &&
                                entity.itemKey == SportsReminderSupport.autoKey(event.eventId)) ||
                            (event.eventId != null &&
                                entity.itemKey == "REMINDER:SPORTS_AUTO:${event.eventId}") ||
                            (event.startTimeMs != null &&
                                entry.startTime == event.startTimeMs &&
                                entry.programName == event.name)
                    }
                    if (matchesFeatured) {
                        keysToRemove.add(entity.itemKey)
                    }
                }

            dao.getByType(MyListEntryType.SPORTS_EVENT).forEach { keysToRemove.add(it.itemKey) }

            val removed = keysToRemove.filter { dao.exists(it) }
            removed.forEach { dao.deleteByKey(it) }
            if (removed.isNotEmpty()) {
                notifyChanged()
            }
            removed
        }

    suspend fun migrateLegacySportsReminders(): Int = withContext(Dispatchers.IO) {
        var migrated = 0

        dao.getByType(MyListEntryType.SPORTS_EVENT).forEach { entity ->
            val sportsEntry = decodeSportsEntry(entity.payloadJson) ?: run {
                dao.deleteByKey(entity.itemKey)
                return@forEach
            }
            val event = sportsEntry.toSportsEvent()
            val newKey = when {
                entity.itemKey.startsWith("SPORTS_AUTO:") -> {
                    event.eventId?.takeIf { it > 0 }?.let { SportsReminderSupport.autoKey(it) }
                }
                else -> SportsReminderSupport.manualKey(event)
            }
            val tvEntry = SportsReminderSupport.toTvListEntry(event) ?: run {
                dao.deleteByKey(entity.itemKey)
                return@forEach
            }
            if (newKey == null) {
                dao.deleteByKey(entity.itemKey)
                return@forEach
            }
            dao.upsert(
                MyListEntryEntity(
                    entryType = MyListEntryType.REMINDER,
                    itemKey = newKey,
                    payloadJson = tvEntry.encodeJson().toString()
                )
            )
            dao.deleteByKey(entity.itemKey)
            cleanupStaleSportsReminderKeys(event, keepKey = newKey)
            migrated++
        }

        dao.getByType(MyListEntryType.REMINDER).forEach { entity ->
            if (SportsReminderSupport.isAutoReminderKey(entity.itemKey)) {
                val entry = decodeTvEntry(entity.payloadJson) ?: return@forEach
                val eventId = SportsReminderSupport.eventIdFromAutoKey(entity.itemKey)
                    ?: entry.channelId.removePrefix("SPORTS:").toIntOrNull()
                if (eventId != null) {
                    val stableKey = SportsReminderSupport.autoKey(eventId)
                    if (entity.itemKey != stableKey) {
                        dao.upsert(
                            MyListEntryEntity(
                                entryType = MyListEntryType.REMINDER,
                                itemKey = stableKey,
                                payloadJson = entry.encodeJson().toString()
                            )
                        )
                        dao.deleteByKey(entity.itemKey)
                        migrated++
                    }
                }
                return@forEach
            }
            if (!SportsReminderSupport.isLegacyManualReminderKey(entity.itemKey)) return@forEach
            val entry = decodeTvEntry(entity.payloadJson) ?: return@forEach
            val event = SportsReminderSupport.toSportsEvent(entry, entity.itemKey)
            val stableKey = SportsReminderSupport.manualKey(event) ?: return@forEach
            if (stableKey == entity.itemKey) return@forEach
            dao.upsert(
                MyListEntryEntity(
                    entryType = MyListEntryType.REMINDER,
                    itemKey = stableKey,
                    payloadJson = entry.encodeJson().toString()
                )
            )
            dao.deleteByKey(entity.itemKey)
            migrated++
        }

        if (migrated > 0) {
            notifyChanged()
        }
        migrated
    }

    /**
     * Quita de "Mi lista" lo que ya no tiene sentido:
     *  - Recordatorios (programas y deportes): cuando TERMINA el programa ([MyListExpiry.endOf]).
     *    Antes se borraban al empezar, y al avisar: tras el aviso se quedan "en emisión" con "Ver".
     *  - Programas guardados: cuando terminan o, si se pueden ver en catch-up, cuando salen del
     *    archivo ([programExpiresAt]; `null` = al terminar).
     *  - Entradas antiguas de tipo SPORTS_EVENT (formato heredado): siempre.
     * @return claves eliminadas (para cancelar alarmas asociadas).
     */
    suspend fun removeExpiredEntries(
        nowMs: Long = System.currentTimeMillis(),
        programExpiresAt: suspend (TvListEntry) -> Long? = { null }
    ): List<String> =
        withContext(Dispatchers.IO) {
            val keysToRemove = linkedSetOf<String>()

            dao.getByType(MyListEntryType.REMINDER).forEach { entity ->
                val entry = decodeTvEntry(entity.payloadJson) ?: return@forEach
                if (nowMs >= MyListExpiry.endOf(entry)) keysToRemove += entity.itemKey
            }
            dao.getByType(MyListEntryType.TV_PROGRAM).forEach { entity ->
                val entry = decodeTvEntry(entity.payloadJson) ?: return@forEach
                val end = MyListExpiry.endOf(entry)
                if (nowMs < end) return@forEach
                val expiresAt = programExpiresAt(entry) ?: end
                if (nowMs >= expiresAt) keysToRemove += entity.itemKey
            }

            dao.getByType(MyListEntryType.SPORTS_EVENT).forEach { entity ->
                keysToRemove += entity.itemKey
            }

            keysToRemove.forEach { dao.deleteByKey(it) }
            if (keysToRemove.isNotEmpty()) {
                notifyChanged()
            }
            keysToRemove.toList()
        }

    suspend fun hasReminderAlarm(itemKey: String): Boolean = withContext(Dispatchers.IO) {
        dao.exists(itemKey)
    }

    // ---- Estado de un recordatorio (avisado / pospuesto), guardado en su propia entrada ----

    /**
     * `true` si [itemKey] tiene un aviso pendiente de entregar: aún no avisó, o está pospuesto.
     * Un recordatorio ya avisado sigue en la lista (en emisión) pero no vuelve a sonar.
     */
    suspend fun isReminderPendingDelivery(itemKey: String): Boolean = withContext(Dispatchers.IO) {
        val entry = dao.getByKey(itemKey)?.let { decodeTvEntry(it.payloadJson) } ?: return@withContext false
        entry.notifiedAtMs <= 0L || entry.snoozedUntilMs > 0L
    }

    /** El aviso se acaba de entregar: queda "avisado" (sin posponer) hasta que el programa termine. */
    suspend fun markReminderNotified(itemKey: String, nowMs: Long = System.currentTimeMillis()): Boolean =
        updateTvEntry(itemKey) { it.copy(notifiedAtMs = nowMs, snoozedUntilMs = 0L) }

    /** "Posponer": vuelve a avisar a [untilMs]. `false` si la entrada ya no existe. */
    suspend fun snoozeReminder(itemKey: String, untilMs: Long): Boolean =
        updateTvEntry(itemKey) { it.copy(snoozedUntilMs = untilMs) }

    /** "Cancelar posponer": el recordatorio queda como avisado, sin otro aviso. */
    suspend fun cancelReminderSnooze(itemKey: String): Boolean =
        updateTvEntry(itemKey) { it.copy(snoozedUntilMs = 0L) }

    /** Recordatorios de programas (no deportivos) con su clave, por hora de inicio. */
    suspend fun getReminderEntriesWithKeys(): List<Pair<String, TvListEntry>> = withContext(Dispatchers.IO) {
        dao.getByType(MyListEntryType.REMINDER)
            .filterNot { SportsReminderSupport.isSportsReminderKey(it.itemKey) }
            .mapNotNull { entity -> decodeTvEntry(entity.payloadJson)?.let { entity.itemKey to it } }
            .sortedBy { it.second.startTime }
    }

    /** Programas guardados con su clave, por hora de inicio. */
    suspend fun getTvProgramEntriesWithKeys(): List<Pair<String, TvListEntry>> = withContext(Dispatchers.IO) {
        dao.getByType(MyListEntryType.TV_PROGRAM)
            .mapNotNull { entity -> decodeTvEntry(entity.payloadJson)?.let { entity.itemKey to it } }
            .sortedBy { it.second.startTime }
    }

    private suspend fun updateTvEntry(itemKey: String, transform: (TvListEntry) -> TvListEntry): Boolean =
        withContext(Dispatchers.IO) {
            val entity = dao.getByKey(itemKey) ?: return@withContext false
            val entry = decodeTvEntry(entity.payloadJson) ?: return@withContext false
            val updated = transform(entry)
            if (updated == entry) return@withContext true
            // Misma fila (mismo id y addedAt): solo cambia el contenido.
            dao.upsert(entity.copy(payloadJson = updated.encodeJson().toString()))
            notifyChanged()
            true
        }

    suspend fun hasAnyReminderAlarms(): Boolean = withContext(Dispatchers.IO) {
        dao.getByType(MyListEntryType.REMINDER).isNotEmpty()
    }

    suspend fun getTvReminderEntriesWithKeys(): List<Pair<String, TvListEntry>> =
        withContext(Dispatchers.IO) {
            dao.getByType(MyListEntryType.REMINDER).mapNotNull { entity ->
                decodeTvEntry(entity.payloadJson)?.let { entity.itemKey to it }
            }
        }

    suspend fun getReminderPayload(itemKey: String): ReminderPayload? = withContext(Dispatchers.IO) {
        val entity = dao.getByKey(itemKey) ?: return@withContext null
        when (entity.entryType) {
            MyListEntryType.REMINDER -> decodeTvEntry(entity.payloadJson)?.let { ReminderPayload.Tv(it) }
            MyListEntryType.SPORTS_EVENT -> decodeSportsEntry(entity.payloadJson)?.let { ReminderPayload.Sports(it) }
            else -> null
        }
    }

    private suspend fun toggleEntry(key: String, type: MyListEntryType, payloadJson: String): Boolean =
        withContext(Dispatchers.IO) {
            if (dao.exists(key)) {
                dao.deleteByKey(key)
                notifyChanged()
                false
            } else {
                insertEntry(key, type, payloadJson)
                true
            }
        }

    private suspend fun insertEntry(key: String, type: MyListEntryType, payloadJson: String): Boolean =
        withContext(Dispatchers.IO) {
            if (dao.exists(key)) return@withContext false
            val inserted = dao.insert(
                MyListEntryEntity(
                    entryType = type,
                    itemKey = key,
                    payloadJson = payloadJson
                )
            )
            if (inserted != -1L) {
                notifyChanged()
                true
            } else {
                false
            }
        }

    private fun notifyChanged() {
        sportsReminderIndexCache = null
        changeSignal.tryEmit(Unit)
    }

    fun onReconciled() {
        notifyChanged()
    }

    private fun catalogItemKey(item: CatalogItem): String =
        "${item.kind.name}:${item.id}:${item.playlistId ?: 0L}"

    private fun tvEntryKey(type: MyListEntryType, entry: TvListEntry): String =
        "${type.name}:${entry.channelId}:${entry.startTime}:${entry.programName}"

    private fun tvListEntry(channel: TvChannel, program: TvProgram): TvListEntry =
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
            endTime = program.endTime
        )

    private fun sportsEventKey(event: SportsEvent): String =
        "SPORTS:${event.name}:${event.date}:${event.hours}:${event.sportType}:${event.league}"

    private fun sportsAutoEventKey(eventId: Int): String = "SPORTS_AUTO:$eventId"

    private fun decodeSportsEntry(payload: String): SportsListEntry? =
        runCatching { SportsListEntry.decodeJson(JSONObject(payload)) }.getOrNull()

    private fun decodeCatalogItem(payload: String): CatalogItem? =
        runCatching { CatalogItem.decodeJson(JSONObject(payload)) }.getOrNull()

    private fun decodeTvEntry(payload: String): TvListEntry? =
        runCatching { TvListEntry.decodeJson(JSONObject(payload)) }.getOrNull()

    private fun CatalogKind.toEntryType(): MyListEntryType = when (this) {
        CatalogKind.MOVIES -> MyListEntryType.MOVIE
        CatalogKind.SERIES -> MyListEntryType.SERIES
    }
}
