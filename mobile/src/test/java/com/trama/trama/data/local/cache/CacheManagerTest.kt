package com.trama.trama.data.local.cache

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

class CacheManagerTest {

    private lateinit var root: File
    private lateinit var manager: CacheManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    private var epgProtected = true

    private val oldMtime = System.currentTimeMillis() - 3_600_000L // 1 h: fuera de la gracia de 15 min
    private val recentMtime = System.currentTimeMillis()

    @Before
    fun setUp() {
        root = File.createTempFile("cache-manager-", "-dir").apply {
            delete()
            mkdirs()
        }
        epgProtected = true
        manager = CacheManager(
            scope = scope,
            categories = listOf(
                CacheManager.Category(
                    id = "LOW", priority = 1, deletable = true,
                    matcher = { it.name.startsWith("low") }
                ),
                CacheManager.Category(
                    id = "HIGH", priority = 3, deletable = true,
                    matcher = { it.name.startsWith("high") }
                ),
                CacheManager.Category(
                    id = "GLIDE", priority = 4, deletable = false,
                    matcher = { it.name.startsWith("glide") }
                ),
                CacheManager.Category(
                    id = "EPG", priority = 5, deletable = true,
                    matcher = { it.name.startsWith("epg") },
                    isEvictionCandidate = { it.name.endsWith(".payload") },
                    isProtected = { epgProtected }
                )
            ),
            scanRoots = listOf(root),
            maxSizeBytes = 1_000L,
            targetSizeBytes = 700L
        )
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    private fun file(name: String, size: Int, mtime: Long = oldMtime): File =
        File(root, name).apply {
            writeBytes(ByteArray(size))
            setLastModified(mtime)
        }

    @Test
    fun evictsByPriorityAndStopsAtTarget() = runBlocking {
        val low1 = file("low1.bin", 400, oldMtime)
        val low2 = file("low2.bin", 400, oldMtime + 1_000)
        val high1 = file("high1.bin", 400, oldMtime)

        val result = manager.runMaintenanceNow()

        // LOW (prioridad 1) se borra antes que HIGH; se para al alcanzar ~target.
        assertFalse(low1.exists())
        assertFalse(low2.exists())
        assertTrue(high1.exists())
        assertEquals(400L, result.totalBytesAfter)
        assertFalse(result.overLimit)
    }

    @Test
    fun doesNotEvictPinnedFiles() = runBlocking {
        val pinned = file("low_pinned.bin", 600, oldMtime)
        file("low_other.bin", 600, oldMtime + 1_000)

        manager.pin(pinned).use {
            manager.runMaintenanceNow()
            assertTrue(pinned.exists())
        }
    }

    @Test
    fun doesNotEvictRecentFiles() = runBlocking {
        file("low_a.bin", 700, recentMtime)
        file("low_b.bin", 700, recentMtime)

        val result = manager.runMaintenanceNow()

        assertEquals(0L, result.freedBytes)
        assertTrue(result.overLimit)
        assertEquals(2, root.listFiles()?.size)
    }

    @Test
    fun neverDeletesFilesInNonDeletableCategory() = runBlocking {
        val glide = file("glide_blob.bin", 1_500, oldMtime)

        val result = manager.runMaintenanceNow()

        assertTrue(glide.exists())
        assertTrue(result.overLimit) // no se puede bajar: GLIDE solo se contabiliza
    }

    @Test
    fun respectsEpgRetentionInPhaseOne() = runBlocking {
        val epg = file("epg_1.payload", 800, oldMtime)
        val low = file("low_x.bin", 400, oldMtime)

        manager.runMaintenanceNow()

        assertTrue(epg.exists())   // protegido por retención
        assertFalse(low.exists())  // se evacúa lo no protegido
    }

    @Test
    fun evictsEpgUnderExtremePressureAndDeletesMetaSidecar() = runBlocking {
        val epg = file("epg_9.payload", 1_500, oldMtime)
        val meta = file("epg_9.meta.json", 20, oldMtime)

        val result = manager.runMaintenanceNow()

        assertFalse(epg.exists())  // fase 2: presión extrema ignora la retención
        assertFalse(meta.exists()) // el .meta.json se borra como sidecar
        assertTrue(result.freedBytes >= 1_500L)
    }

    @Test
    fun gateBlocksDestructiveEviction() = runBlocking {
        manager.setEvictionGate { true }
        val low = file("low_g.bin", 1_500, oldMtime)

        val result = manager.runMaintenanceNow()

        assertTrue(low.exists())
        assertTrue(result.blockedBySensitiveOp)
        assertEquals(0L, result.freedBytes)
    }

    @Test
    fun ignoresFilesOutsideEveryCategory() = runBlocking {
        val stray = file("unmanaged.tmp", 2_000, oldMtime)

        val result = manager.runMaintenanceNow()

        assertNull(manager.classify(stray))
        assertTrue(stray.exists())
        assertEquals(0L, result.totalBytesBefore) // no cuenta para el presupuesto
    }

    @Test
    fun measureRecoverableSplitsByCategory() = runBlocking {
        file("low1.bin", 100, oldMtime)
        file("high1.bin", 200, oldMtime)
        file("glide_x.bin", 50, oldMtime)

        val usage = manager.measureRecoverable()

        assertEquals(100L, usage["LOW"])
        assertEquals(200L, usage["HIGH"])
        assertEquals(50L, usage["GLIDE"])
        assertEquals(350L, manager.recoverableBytes())
    }
}
