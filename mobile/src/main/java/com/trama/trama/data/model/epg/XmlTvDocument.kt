package com.trama.trama.data.model.epg

data class XmlTvChannel(
    val id: String,
    val displayNames: List<String> = emptyList(),
    val iconUrls: List<String> = emptyList()
)

data class XmlTvProgramme(
    val channelId: String,
    val start: String,
    val stop: String,
    val title: String? = null,
    val description: String? = null,
    val categories: List<String> = emptyList()
)

data class XmlTvDocument(
    val channels: List<XmlTvChannel>,
    val programmes: List<XmlTvProgramme>
)
