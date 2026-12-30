package com.trama.trama.data.epg

import com.trama.trama.data.local.entities.EpgSourceEntity
import com.trama.trama.data.model.epg.XmlTvChannel
import com.trama.trama.data.model.epg.XmlTvDocument
import com.trama.trama.data.model.epg.XmlTvProgramme
import com.trama.trama.data.model.playlists.AnalyzedItem
import com.trama.trama.data.model.playlists.ContentType
import org.junit.Assert.assertEquals
import org.junit.Test

class EpgChannelMatcherTest {

    private val la1Channel = XmlTvChannel(
        id = "La 1 HD",
        displayNames = listOf(
            "La 1",
            "La 1.TV",
            "La 1 SD",
            "La 1 HD",
            "La 1 FHD",
            "La 1 UHD",
            "La 1 720",
            "La 1 1080"
        ),
        iconUrls = listOf("https://example.com/la1.png")
    )

    @Test
    fun matchesByTvgId() {
        val item = AnalyzedItem(
            name = "La 1",
            type = ContentType.LIVE,
            tvgId = "La 1 HD"
        )
        val document = XmlTvDocument(
            channels = listOf(la1Channel),
            programmes = emptyList()
        )

        assertEquals("La 1 HD", EpgChannelMatcher.matchChannelId(item, document))
    }

    @Test
    fun matchesByDisplayName() {
        val item = AnalyzedItem(
            name = "La 1 SD",
            type = ContentType.LIVE
        )
        val document = XmlTvDocument(
            channels = listOf(la1Channel),
            programmes = emptyList()
        )

        assertEquals("La 1 HD", EpgChannelMatcher.matchChannelId(item, document))
    }

    @Test
    fun matchesByDisplayNameWithDotVariant() {
        val item = AnalyzedItem(
            name = "La 1 TV",
            type = ContentType.LIVE
        )
        val document = XmlTvDocument(
            channels = listOf(la1Channel),
            programmes = emptyList()
        )

        assertEquals("La 1 HD", EpgChannelMatcher.matchChannelId(item, document))
    }

    @Test
    fun matchesByTvgNameAlias() {
        val item = AnalyzedItem(
            name = "Canal genérico",
            type = ContentType.LIVE,
            tvgName = "La 1 FHD"
        )
        val document = XmlTvDocument(
            channels = listOf(la1Channel),
            programmes = emptyList()
        )

        assertEquals("La 1 HD", EpgChannelMatcher.matchChannelId(item, document))
    }

    @Test
    fun matchesWhenPlaylistNameOmitsQualitySuffix() {
        val item = AnalyzedItem(
            name = "La 1",
            type = ContentType.LIVE
        )
        val document = XmlTvDocument(
            channels = listOf(la1Channel),
            programmes = emptyList()
        )

        assertEquals("La 1 HD", EpgChannelMatcher.matchChannelId(item, document))
    }

    @Test
    fun roomAliasKeysAreNormalizedWithoutRawDuplicates() {
        val item = AnalyzedItem(
            name = "La 1 HD",
            type = ContentType.LIVE,
            tvgId = "La 1 HD",
            tvgName = "La 1 FHD"
        )
        val keys = EpgChannelMatcher.roomAliasKeys(item).toSet()
        assertEquals(setOf("la 1", "la 1 hd", "la 1 fhd"), keys)
        val doubleExpanded = keys.flatMap { EpgChannelMatcher.aliasKeys(it) }.toSet()
        assertEquals(keys, doubleExpanded)
    }
}
