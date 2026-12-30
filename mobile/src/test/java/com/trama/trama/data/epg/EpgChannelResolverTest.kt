package com.trama.trama.data.epg

import com.trama.trama.core.util.ChannelKeyResolver
import com.trama.trama.data.local.dao.ChannelDao
import com.trama.trama.data.local.dao.EpgAliasDao
import com.trama.trama.data.local.dao.EpgAliasMatch
import com.trama.trama.data.local.dao.EpgChannelDao
import com.trama.trama.data.local.dao.EpgChannelResolutionDao
import com.trama.trama.data.local.dao.EpgProgrammeDao
import com.trama.trama.data.local.dao.EpgProgrammeSearchRow
import com.trama.trama.data.local.dao.EpgSourceDao
import com.trama.trama.data.local.entities.ChannelEntity
import com.trama.trama.data.local.entities.EpgAliasEntity
import com.trama.trama.data.local.entities.EpgChannelEntity
import com.trama.trama.data.local.entities.EpgChannelResolutionEntity
import com.trama.trama.data.local.entities.EpgProgrammeEntity
import com.trama.trama.data.local.entities.EpgSourceEntity
import com.trama.trama.data.local.dao.PlaylistRevisionRow
import com.trama.trama.data.local.dao.QueryPlanRow
import com.trama.trama.data.model.playlists.AnalyzedItem
import com.trama.trama.data.model.playlists.ContentType
import com.trama.trama.data.repository.EpgSourceRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Cubre el cambio central de la auditoría EPG: el matching canal-IPTV -> canal-EPG se mueve del
 * momento de abrir la guía al pipeline de actualización ([EpgChannelResolver.finalizeUpdate]),
 * se persiste antes de publicar la revisión, y una playlist nunca invalida las resoluciones de
 * otra. Usa fakes en memoria de los DAO de Room (sin Robolectric/mocking framework disponibles
 * en este módulo, ver EpgLoaderTest) -- por eso la lógica de matching/persistencia se probó tras
 * extraerla a [EpgChannelResolver], que no depende de `EpgDiskCacheStore` (necesita `Context`).
 */
class EpgChannelResolverTest {

    private lateinit var channelDao: FakeChannelDao
    private lateinit var epgChannelDao: FakeEpgChannelDao
    private lateinit var epgAliasDao: FakeEpgAliasDao
    private lateinit var epgProgrammeDao: FakeEpgProgrammeDao
    private lateinit var epgSourceDao: FakeEpgSourceDao
    private lateinit var resolutionDao: FakeEpgChannelResolutionDao
    private lateinit var resolver: EpgChannelResolver

    private val playlistA = 1L
    private val playlistB = 2L
    private val sourceA = EpgSourceEntity(id = 10L, playlistId = playlistA, name = "Fuente A", url = "http://a")
    private val sourceB = EpgSourceEntity(id = 20L, playlistId = playlistB, name = "Fuente B", url = "http://b")

    @Before
    fun setUp() {
        channelDao = FakeChannelDao()
        epgChannelDao = FakeEpgChannelDao()
        epgAliasDao = FakeEpgAliasDao()
        epgProgrammeDao = FakeEpgProgrammeDao()
        epgSourceDao = FakeEpgSourceDao()
        resolutionDao = FakeEpgChannelResolutionDao()
        val epgSourceRepository = EpgSourceRepository(epgSourceDao, EpgLoader())
        resolver = EpgChannelResolver(
            epgSourceRepository = epgSourceRepository,
            epgRoomEngine = EpgRoomEngine(epgChannelDao, epgAliasDao, epgProgrammeDao),
            resolutionStore = EpgChannelResolutionStore(resolutionDao),
            channelDao = channelDao
        )
        epgSourceDao.sources += sourceA
        epgSourceDao.sources += sourceB
    }

    /** Da de alta un canal EPG con su alias normalizado (equivalente a lo que EpgRoomMirror
     *  habría escrito para una fuente ya indexada) y el canal IPTV que debe emparejar con él. */
    private fun seedMatchedChannel(sourceId: Long, playlistId: Long, streamId: String, epgChannelId: String) {
        epgChannelDao.channels[sourceId to epgChannelId] =
            EpgChannelEntity(sourceId, epgChannelId, displayName = epgChannelId, iconUrl = null)
        epgAliasDao.aliases += EpgAliasEntity(sourceId = sourceId, channelId = epgChannelId, aliasNormalized = epgChannelId)
        channelDao.channels += ChannelEntity(
            playlistId = playlistId, streamId = streamId, name = epgChannelId, categoryId = null,
            groupTitle = null, logo = null, url = "http://stream/$streamId",
            tvgId = epgChannelId, tvgName = epgChannelId, catchupType = null, catchupDays = null
        )
    }

    // Caso 1 + Caso 2: actualizar una fuente resuelve TODOS sus canales por adelantado, y una
    // relectura posterior (equivalente a abrir la guía) no vuelve a llamar al matching real.
    @Test
    fun `finalizeUpdate resuelve y persiste todos los canales antes de publicar la revision`() = runBlocking {
        repeat(5) { i -> seedMatchedChannel(sourceA.id, playlistA, streamId = "s$i", epgChannelId = "ch$i") }

        resolver.finalizeUpdate(playlistA, listOf(sourceA))

        val revision = resolver.revisionFor(playlistA)
        assertTrue("la revision debe avanzar tras actualizar", revision > 0)
        assertEquals(5, resolutionDao.rows.values.count { it.playlistId == playlistA })
        resolutionDao.rows.values.filter { it.playlistId == playlistA }.forEach { row ->
            assertEquals(revision, row.indexRevision)
            assertNotNull("cada canal debe haber quedado emparejado", row.epgChannelId)
        }

        // "Abrir la guía": mismos canales, misma revisión ya publicada -- no debe disparar matching.
        epgAliasDao.findChannelIdsCalls = 0
        val items = channelDao.channels.filter { it.playlistId == playlistA }.map { it.toItem() }
        val outcome = resolver.resolveChannelRefsInternal(playlistA, items, resolver.revisionFor(playlistA))
        assertEquals(5, outcome.dbHits)
        assertEquals(0, outcome.newlyMatched)
        assertEquals(0L, outcome.matchingMs)
        assertEquals("la guia no debe volver a consultar epg_aliases", 0, epgAliasDao.findChannelIdsCalls)
    }

    // Reinicio completo de la app: playlistRevisions/revisionCounter (en memoria) desaparecen,
    // pero Room sigue teniendo las filas con la revisión de antes de cerrar. Un EpgChannelResolver
    // NUEVO (mismos DAO/"base de datos", como tras relanzar el proceso) debe reconocer esas filas
    // como Hit en vez de tratarlas como Stale por comparar contra un contador reiniciado a 0.
    @Test
    fun `tras reiniciar la app las resoluciones persistidas siguen siendo Hit`() = runBlocking {
        repeat(5) { i -> seedMatchedChannel(sourceA.id, playlistA, streamId = "s$i", epgChannelId = "ch$i") }
        resolver.finalizeUpdate(playlistA, listOf(sourceA))
        val revisionBeforeRestart = resolver.revisionFor(playlistA)
        assertTrue(revisionBeforeRestart > 0)

        // "Reiniciar la app": mismos DAO (misma Room persistida), pero un EpgChannelResolver
        // completamente nuevo -- su ConcurrentHashMap/AtomicLong arrancan de cero, como tras matar
        // el proceso y volver a abrirlo.
        val resolverAfterRestart = EpgChannelResolver(
            epgSourceRepository = EpgSourceRepository(epgSourceDao, EpgLoader()),
            epgRoomEngine = EpgRoomEngine(epgChannelDao, epgAliasDao, epgProgrammeDao),
            resolutionStore = EpgChannelResolutionStore(resolutionDao),
            channelDao = channelDao
        )

        // "Abrir la guía" tras reiniciar: el primer resolveChannelRefs de la sesión nueva es lo
        // que dispara el arranque perezoso (ensureRevisionsRestored) -- por eso se comprueba
        // revisionFor() DESPUÉS de esta llamada, no antes (antes de la primera resolución de la
        // sesión, revisionFor() todavía puede devolver 0 -- ver KDoc de ensureRevisionsRestored).
        epgAliasDao.findChannelIdsCalls = 0
        val items = channelDao.channels.filter { it.playlistId == playlistA }.map { it.toItem() }
        val resolved = resolverAfterRestart.resolveChannelRefs(playlistA, items)

        assertEquals(
            "la revision debe reconstruirse a partir de lo persistido, no arrancar en 0",
            revisionBeforeRestart, resolverAfterRestart.revisionFor(playlistA)
        )
        assertEquals(5, resolved.count { it != null })
        assertEquals(
            "abrir la guia tras reiniciar la app no debe consultar epg_aliases (todo Hit)",
            0, epgAliasDao.findChannelIdsCalls
        )

        val outcome = resolverAfterRestart.resolveChannelRefsInternal(
            playlistA, items, resolverAfterRestart.revisionFor(playlistA)
        )
        assertEquals("las 5 resoluciones deben seguir siendo Hit tras el reinicio", 5, outcome.dbHits)
        assertEquals(0, outcome.newlyMatched)
        assertEquals(0L, outcome.matchingMs)

        // Y una actualización REAL tras el reinicio no debe colisionar por casualidad con la
        // revisión antigua (p.ej. si el contador reiniciado volviera a generar el mismo número
        // que ya tenían las filas persistidas, esa actualización se vería incorrectamente como
        // "ya resuelta" sin comprobar nada).
        seedMatchedChannel(sourceA.id, playlistA, streamId = "s5", epgChannelId = "ch5")
        resolverAfterRestart.finalizeUpdate(playlistA, listOf(sourceA))
        val revisionAfterRealUpdate = resolverAfterRestart.revisionFor(playlistA)
        assertTrue(
            "la nueva revision debe ser distinta de la de antes del reinicio",
            revisionAfterRealUpdate != revisionBeforeRestart
        )
        assertEquals(6, resolutionDao.rows.values.count { it.playlistId == playlistA })
        val newChannelKey = ChannelKeyResolver.compositeKey(
            playlistA, channelDao.channels.first { it.streamId == "s5" }.toItem()
        )
        assertEquals(
            "el canal nuevo debe haberse resuelto de verdad, no heredado por colision de revision",
            "ch5", resolutionDao.rows[newChannelKey]?.epgChannelId
        )
    }

    // Caso 3: canal añadido después de la actualización se resuelve bajo demanda, sin tocar los demás.
    @Test
    fun `canal nuevo tras la actualizacion se resuelve bajo demanda`() = runBlocking {
        seedMatchedChannel(sourceA.id, playlistA, streamId = "s0", epgChannelId = "ch0")
        resolver.finalizeUpdate(playlistA, listOf(sourceA))
        val revisionBefore = resolver.revisionFor(playlistA)

        // Canal nuevo, EPG ya indexada por él pero nunca resuelto (no estaba en el catálogo
        // cuando corrió finalizeUpdate).
        seedMatchedChannel(sourceA.id, playlistA, streamId = "s1", epgChannelId = "ch1")
        val newItem = channelDao.channels.first { it.streamId == "s1" }.toItem()

        val resolved = resolver.resolveChannelRefs(playlistA, listOf(newItem)).single()

        assertNotNull("el canal nuevo debe resolverse bajo demanda", resolved)
        assertEquals("ch1", resolved?.channelId)
        assertEquals("la revision de la playlist no cambia por un MISS aislado", revisionBefore, resolver.revisionFor(playlistA))
        assertEquals(2, resolutionDao.rows.values.count { it.playlistId == playlistA })
    }

    // Caso 4: un cambio de tvg-id lo detecta matchInputKey y solo vuelve a resolver ESE canal.
    @Test
    fun `cambio de tvg-id se detecta por matchInputKey y solo reresuelve ese canal`() = runBlocking {
        seedMatchedChannel(sourceA.id, playlistA, streamId = "s0", epgChannelId = "ch0")
        seedMatchedChannel(sourceA.id, playlistA, streamId = "s1", epgChannelId = "ch1")
        resolver.finalizeUpdate(playlistA, listOf(sourceA))
        val revision = resolver.revisionFor(playlistA)

        // El proveedor corrige el tvg-id de s0 para que apunte a otro canal EPG ya existente.
        // (nombre de canal EPG en minúsculas a propósito: EpgChannelMatcher normaliza a
        // minúsculas antes de comparar -- un alias sembrado con mayúsculas no matchearía la
        // clave normalizada calculada a partir del item, dando un falso negativo aquí.)
        seedMatchedChannel(sourceA.id, playlistA, streamId = "s0new", epgChannelId = "chother")
        val changed = channelDao.channels.first { it.streamId == "s0" }
            .copy(tvgId = "chother", tvgName = "chother")
        val unchanged = channelDao.channels.first { it.streamId == "s1" }.toItem()

        val results = resolver.resolveChannelRefsInternal(
            playlistA, listOf(changed.toItem(), unchanged), revision
        )

        assertEquals("solo el canal con tvg-id cambiado debe reresolverse", 1, results.newlyMatched + results.newlyUnresolved)
        assertEquals(1, results.dbHits)
        assertEquals("chother", results.results[0]?.channelId)
        assertEquals("ch1", results.results[1]?.channelId)
    }

    // Caso 5: actualizar la fuente EPG de una playlist no invalida las resoluciones de otra.
    @Test
    fun `actualizar una playlist no invalida las resoluciones de otra`() = runBlocking {
        seedMatchedChannel(sourceA.id, playlistA, streamId = "a0", epgChannelId = "cha0")
        seedMatchedChannel(sourceB.id, playlistB, streamId = "b0", epgChannelId = "chb0")
        resolver.finalizeUpdate(playlistA, listOf(sourceA))
        resolver.finalizeUpdate(playlistB, listOf(sourceB))
        val revisionBBefore = resolver.revisionFor(playlistB)

        // Solo se refresca la fuente de la playlist A.
        seedMatchedChannel(sourceA.id, playlistA, streamId = "a1", epgChannelId = "cha1")
        resolver.finalizeUpdate(playlistA, listOf(sourceA))

        assertEquals("la revision de B no debe moverse", revisionBBefore, resolver.revisionFor(playlistB))
        epgAliasDao.findChannelIdsCalls = 0
        val itemB = channelDao.channels.first { it.streamId == "b0" }.toItem()
        val outcomeB = resolver.resolveChannelRefsInternal(playlistB, listOf(itemB), resolver.revisionFor(playlistB))
        assertEquals("la resolucion de B sigue siendo un Hit, no se reresuelve", 1, outcomeB.dbHits)
        assertEquals(0, epgAliasDao.findChannelIdsCalls)
    }

    // Caso 6: playlist grande -- el matching proactivo pagina en lugar de traer todo de golpe.
    @Test
    fun `playlist grande se resuelve en lotes sin cargar todo de una vez`() = runBlocking {
        val total = 1200
        repeat(total) { i -> seedMatchedChannel(sourceA.id, playlistA, streamId = "s$i", epgChannelId = "ch$i") }

        val stats = resolver.resolveAllChannelsProactively(playlistA, listOf(sourceA), revision = 1L)

        assertEquals(total, stats.total)
        assertEquals(total, stats.matched)
        assertEquals(0, stats.unresolved)
        assertTrue("debe hacer varios lotes, no uno solo", stats.batches >= 3)
        assertTrue(
            "ningun lote debe pedir mas canales que el tamaño de pagina",
            channelDao.getByPlaylistCalls.all { (limit, _) -> limit <= 500 }
        )
        assertEquals(total, resolutionDao.rows.values.count { it.playlistId == playlistA })
    }

    private fun ChannelEntity.toItem(): AnalyzedItem = AnalyzedItem(
        name = name,
        type = ContentType.LIVE,
        url = url,
        tvgName = tvgName,
        tvgId = tvgId,
        streamId = streamId
    )
}

private class FakeChannelDao : ChannelDao {
    val channels = mutableListOf<ChannelEntity>()
    val getByPlaylistCalls = mutableListOf<Pair<Int, Int>>()

    override suspend fun insertAll(channels: List<ChannelEntity>) {
        this.channels += channels
    }

    override suspend fun deleteByPlaylist(playlistId: Long) {
        channels.removeAll { it.playlistId == playlistId }
    }

    override suspend fun reassignPlaylist(oldPlaylistId: Long, newPlaylistId: Long) = Unit

    override suspend fun getByCategories(playlistId: Long, categoryIds: List<String>, limit: Int, offset: Int) =
        emptyList<ChannelEntity>()

    override suspend fun getByCategoriesIgnoreCase(playlistId: Long, categoryIds: List<String>, limit: Int, offset: Int) =
        emptyList<ChannelEntity>()

    override suspend fun getByCategoriesIgnoreCaseAfter(playlistId: Long, categoryIds: List<String>, afterListOrder: Int, afterRowId: Long, limit: Int) =
        emptyList<ChannelEntity>()

    override suspend fun getByPlaylistAfter(playlistId: Long, afterListOrder: Int, afterRowId: Long, limit: Int) =
        emptyList<ChannelEntity>()

    override suspend fun getByPlaylist(playlistId: Long, limit: Int, offset: Int): List<ChannelEntity> {
        getByPlaylistCalls += limit to offset
        return channels.filter { it.playlistId == playlistId }
            .sortedBy { it.rowId }
            .drop(offset)
            .take(limit)
    }

    override suspend fun countByPlaylist(playlistId: Long): Int = channels.count { it.playlistId == playlistId }

    override suspend fun getByPlaylistAndStreamIds(playlistId: Long, streamIds: List<String>) =
        channels.filter { it.playlistId == playlistId && it.streamId in streamIds }

    override suspend fun distinctCategoryIds(playlistId: Long): List<String> = emptyList()

    override suspend fun distinctCategoryKeysLowercase(playlistId: Long): List<String> = emptyList()

    override suspend fun rebuildFtsIndex() = Unit
}

private class FakeEpgChannelDao : EpgChannelDao {
    val channels = mutableMapOf<Pair<Long, String>, EpgChannelEntity>()

    override suspend fun insertAll(channels: List<EpgChannelEntity>) {
        channels.forEach { this.channels[it.sourceId to it.channelId] = it }
    }

    override suspend fun deleteBySource(sourceId: Long) {
        channels.keys.filter { it.first == sourceId }.forEach { channels.remove(it) }
    }

    override suspend fun countBySource(sourceId: Long): Int = channels.keys.count { it.first == sourceId }

    override suspend fun getBySourceAndChannel(sourceId: Long, channelId: String): EpgChannelEntity? =
        channels[sourceId to channelId]

    override suspend fun getBySourceAndChannels(sourceId: Long, channelIds: List<String>): List<EpgChannelEntity> =
        channelIds.mapNotNull { channels[sourceId to it] }
}

private class FakeEpgAliasDao : EpgAliasDao {
    val aliases = mutableListOf<EpgAliasEntity>()
    var findChannelIdsCalls = 0

    override suspend fun insertAll(aliases: List<EpgAliasEntity>) {
        this.aliases += aliases
    }

    override suspend fun deleteBySource(sourceId: Long) {
        aliases.removeAll { it.sourceId == sourceId }
    }

    override suspend fun countBySource(sourceId: Long): Int = aliases.count { it.sourceId == sourceId }

    override suspend fun findChannelId(sourceId: Long, alias: String): String? =
        aliases.firstOrNull { it.sourceId == sourceId && it.aliasNormalized == alias }?.channelId

    override suspend fun findChannelIds(sourceId: Long, aliases: List<String>): List<EpgAliasMatch> {
        findChannelIdsCalls++
        return this.aliases.filter { it.sourceId == sourceId && it.aliasNormalized in aliases }
            .map { EpgAliasMatch(it.aliasNormalized, it.channelId) }
    }
}

private class FakeEpgProgrammeDao : EpgProgrammeDao {
    val programmes = mutableListOf<EpgProgrammeEntity>()

    override suspend fun insertAll(programmes: List<EpgProgrammeEntity>) {
        this.programmes += programmes
    }

    override suspend fun deleteBySource(sourceId: Long) {
        programmes.removeAll { it.sourceId == sourceId }
    }

    override suspend fun deleteExpired(sourceId: Long, cutoffMillis: Long) {
        programmes.removeAll { it.sourceId == sourceId && it.endTime < cutoffMillis }
    }

    override suspend fun countBySource(sourceId: Long): Int = programmes.count { it.sourceId == sourceId }

    override suspend fun minStartTime(sourceIds: List<Long>): Long? =
        programmes.filter { it.sourceId in sourceIds }.minOfOrNull { it.startTime }

    override suspend fun maxEndTime(sourceIds: List<Long>): Long? =
        programmes.filter { it.sourceId in sourceIds }.maxOfOrNull { it.endTime }

    override suspend fun getAllForChannel(sourceId: Long, channelId: String): List<EpgProgrammeEntity> =
        programmes.filter { it.sourceId == sourceId && it.channelId == channelId }.sortedBy { it.startTime }

    override suspend fun getInWindowForChannel(
        sourceId: Long,
        channelId: String,
        windowStartMs: Long,
        windowEndMs: Long
    ): List<EpgProgrammeEntity> = programmes.filter {
        it.sourceId == sourceId && it.channelId == channelId && it.endTime >= windowStartMs && it.startTime < windowEndMs
    }.sortedBy { it.startTime }

    override suspend fun getInWindowForChannels(
        sourceId: Long,
        channelIds: List<String>,
        windowStartMs: Long,
        windowEndMs: Long,
        maxProgramDurationMs: Long
    ): List<EpgProgrammeEntity> = programmes.filter {
        it.sourceId == sourceId && it.channelId in channelIds && it.endTime >= windowStartMs &&
            it.startTime < windowEndMs && it.startTime >= (windowStartMs - maxProgramDurationMs)
    }.sortedWith(compareBy({ it.channelId }, { it.startTime }))

    override suspend fun searchByTitleInSource(
        sourceId: Long,
        minEndTime: Long,
        normalizedQuery: String,
        limit: Int,
        offset: Int
    ): List<EpgProgrammeSearchRow> = emptyList()

    // Diagnóstico temporal (EXPLAIN QUERY PLAN, ver EpgRoomEngine.upcomingProgramsForChannels):
    // sin base de datos real que expliquen en un test JVM puro, devuelve una fila neutra -- el
    // llamador solo la usa para loguear, nunca para tomar decisiones de negocio.
    override suspend fun explainQueryPlan(
        query: androidx.sqlite.db.SupportSQLiteQuery
    ): List<QueryPlanRow> = emptyList()
}

private class FakeEpgChannelResolutionDao : EpgChannelResolutionDao {
    val rows = mutableMapOf<String, EpgChannelResolutionEntity>()

    override suspend fun getByChannelKey(channelKey: String): EpgChannelResolutionEntity? = rows[channelKey]

    override suspend fun getByChannelKeys(channelKeys: List<String>): List<EpgChannelResolutionEntity> =
        channelKeys.mapNotNull { rows[it] }

    override suspend fun upsertAll(resolutions: List<EpgChannelResolutionEntity>) {
        resolutions.forEach { rows[it.channelKey] = it }
    }

    override suspend fun deleteByPlaylist(playlistId: Long) {
        rows.values.filter { it.playlistId == playlistId }.map { it.channelKey }.forEach { rows.remove(it) }
    }

    override suspend fun getMaxRevisionByPlaylist(): List<PlaylistRevisionRow> =
        rows.values.groupBy { it.playlistId }
            .map { (playlistId, group) -> PlaylistRevisionRow(playlistId, group.maxOf { it.indexRevision }) }
}

private class FakeEpgSourceDao : EpgSourceDao {
    val sources = mutableListOf<EpgSourceEntity>()

    override fun getByPlaylistFlow(playlistId: Long): Flow<List<EpgSourceEntity>> =
        flowOf(sources.filter { it.playlistId == playlistId })

    override suspend fun getAll(): List<EpgSourceEntity> = sources.toList()

    override suspend fun deleteAll() {
        sources.clear()
    }

    override suspend fun insertAll(sources: List<EpgSourceEntity>) {
        this.sources += sources
    }

    override suspend fun getByPlaylist(playlistId: Long): List<EpgSourceEntity> =
        sources.filter { it.playlistId == playlistId }.sortedBy { it.position }

    override suspend fun getById(id: Long): EpgSourceEntity? = sources.firstOrNull { it.id == id }

    override suspend fun insert(source: EpgSourceEntity): Long {
        sources += source
        return source.id
    }

    override suspend fun update(source: EpgSourceEntity) {
        val index = sources.indexOfFirst { it.id == source.id }
        if (index >= 0) sources[index] = source
    }

    override suspend fun delete(source: EpgSourceEntity) {
        sources.removeAll { it.id == source.id }
    }

    override suspend fun deleteByPlaylist(playlistId: Long) {
        sources.removeAll { it.playlistId == playlistId }
    }

    override suspend fun updateAll(sources: List<EpgSourceEntity>) {
        sources.forEach { update(it) }
    }

    override suspend fun countByPlaylist(playlistId: Long): Int = sources.count { it.playlistId == playlistId }
}
