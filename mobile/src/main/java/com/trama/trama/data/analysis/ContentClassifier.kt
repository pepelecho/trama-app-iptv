package com.trama.trama.data.analysis

import com.trama.trama.data.model.playlists.ContentType

object ContentClassifier {

    private val movieExtensions = setOf(
        "mp4", "mkv", "avi", "mov", "wmv", "flv", "webm", "mpeg", "mpg", "m4v", "3gp", "ogv"
    )

    private val liveExtensions = setOf("ts", "m3u8")

    private val livePathPatterns = listOf(
        Regex("""(?i)/live/"""),
        Regex("""(?i)/play/"""),
        Regex("""(?i)/stream/"""),
        Regex("""(?i)/hls/""")
    )

    fun classify(title: String, url: String): ContentType {
        SeriesInfoExtractor.extract(title)?.let { return ContentType.SERIES }

        val extension = url.substringAfterLast('.', "").substringBefore('?').lowercase()
        if (extension in liveExtensions) return ContentType.LIVE
        if (extension in movieExtensions) return ContentType.MOVIE

        if (livePathPatterns.any { it.containsMatchIn(url) }) return ContentType.LIVE

        if (extension.isBlank() || extension.all { it.isDigit() }) {
            return ContentType.LIVE
        }

        return ContentType.LIVE
    }
}
