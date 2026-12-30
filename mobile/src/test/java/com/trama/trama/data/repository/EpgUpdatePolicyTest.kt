package com.trama.trama.data.repository

import com.trama.trama.data.local.entities.EpgSourceEntity
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EpgUpdatePolicyTest {

    @Test
    fun shouldRefresh_whenNeverFetched() {
        val source = source(updateIntervalHours = 24)
        assertTrue(EpgUpdatePolicy.shouldRefresh(source, lastFetchedAt = null))
    }

    @Test
    fun shouldRefresh_whenIntervalElapsed() {
        val source = source(updateIntervalHours = 24)
        val twentyFiveHoursAgo = System.currentTimeMillis() - (25 * 3_600_000L)
        assertTrue(EpgUpdatePolicy.shouldRefresh(source, twentyFiveHoursAgo))
    }

    @Test
    fun shouldNotRefresh_whenIntervalNotElapsed() {
        val source = source(updateIntervalHours = 24)
        val oneHourAgo = System.currentTimeMillis() - 3_600_000L
        assertFalse(EpgUpdatePolicy.shouldRefresh(source, oneHourAgo))
    }

    @Test
    fun shouldNotRefresh_whenManualInterval() {
        val source = source(updateIntervalHours = null)
        assertFalse(EpgUpdatePolicy.shouldRefresh(source, lastFetchedAt = null))
    }

    @Test
    fun shouldNotRefresh_whenSourceDisabled() {
        val source = source(updateIntervalHours = 24, enabled = false)
        assertFalse(EpgUpdatePolicy.shouldRefresh(source, lastFetchedAt = null))
    }

    private fun source(
        updateIntervalHours: Int?,
        enabled: Boolean = true
    ) = EpgSourceEntity(
        id = 1L,
        playlistId = 1L,
        name = "EPG",
        url = "https://example.com/epg.xml",
        updateIntervalHours = updateIntervalHours,
        enabled = enabled
    )
}
