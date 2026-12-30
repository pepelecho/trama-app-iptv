package com.trama.trama.data.remote.xtream

import com.trama.trama.core.util.PlaylistUrlHelper
import com.trama.trama.data.local.enums.OutputFormat
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

object XtreamStreamUrls {

    private val CATCHUP_START_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd:HH-mm", Locale.US)

    fun movie(
        serverUrl: String,
        username: String,
        password: String,
        streamId: String,
        extension: String = "mp4"
    ): String {
        val base = normalizeBase(serverUrl)
        val ext = extension.trim().removePrefix(".").ifBlank { "mp4" }
        return "$base/movie/${encodePathSegment(username)}/${encodePathSegment(password)}/${encodePathSegment(streamId)}.$ext"
    }

    fun seriesEpisode(
        serverUrl: String,
        username: String,
        password: String,
        episodeId: String,
        extension: String = "mp4"
    ): String {
        val base = normalizeBase(serverUrl)
        val ext = extension.trim().removePrefix(".").ifBlank { "mp4" }
        return "$base/series/${encodePathSegment(username)}/${encodePathSegment(password)}/${encodePathSegment(episodeId)}.$ext"
    }

    fun catchupAlternatives(
        serverUrl: String,
        username: String,
        password: String,
        streamId: String,
        startTimeMs: Long,
        durationMinutes: Int
    ): List<String> {
        val base = normalizeBase(serverUrl)
        val user = username.trim()
        val id = streamId.trim()
        val duration = durationMinutes.coerceAtLeast(1)
        val localZone = ZoneId.systemDefault()
        val zones = linkedSetOf(localZone, ZoneOffset.UTC)
        val urls = linkedSetOf<String>()
        zones.forEach { zone ->
            val start = formatCatchupStart(startTimeMs, zone)
            urls += catchupQuery(base, user, password, id, start, duration)
            urls += catchupPath(base, user, password, id, start, duration, extension = "ts")
            urls += catchupPath(base, user, password, id, start, duration, extension = "m3u8")
        }
        val epochSeconds = startTimeMs / 1000L
        urls += catchupPathEpoch(base, user, password, id, epochSeconds, duration)
        return urls.toList()
    }

    fun live(
        serverUrl: String,
        username: String,
        password: String,
        streamId: String,
        format: OutputFormat
    ): String {
        val base = normalizeBase(serverUrl)
        val user = encodePathSegment(username.trim())
        val pass = encodePathSegment(password)
        val id = encodePathSegment(streamId.trim())
        return when (format) {
            OutputFormat.TS -> "$base/$user/$pass/$id.ts"
            OutputFormat.TS_LIVE -> "$base/live/$user/$pass/$id.ts"
            OutputFormat.M3U8 -> "$base/live/$user/$pass/$id.m3u8"
        }
    }

    private fun catchupQuery(
        base: String,
        username: String,
        password: String,
        streamId: String,
        start: String,
        durationMinutes: Int
    ): String {
        val user = encodeQueryParam(username)
        val pass = encodeQueryParam(password)
        val id = encodeQueryParam(streamId)
        return "$base/streaming/timeshift.php?username=$user&password=$pass&stream=$id&start=$start&duration=$durationMinutes"
    }

    private fun catchupPath(
        base: String,
        username: String,
        password: String,
        streamId: String,
        start: String,
        durationMinutes: Int,
        extension: String
    ): String {
        val user = encodePathSegment(username)
        val pass = encodePathSegment(password)
        val id = encodePathSegment(streamId)
        val ext = extension.trim().removePrefix(".").ifBlank { "ts" }
        return "$base/timeshift/$user/$pass/$durationMinutes/$start/$id.$ext"
    }

    private fun catchupPathEpoch(
        base: String,
        username: String,
        password: String,
        streamId: String,
        startEpochSeconds: Long,
        durationMinutes: Int
    ): String {
        val user = encodePathSegment(username)
        val pass = encodePathSegment(password)
        val id = encodePathSegment(streamId)
        return "$base/timeshift/$user/$pass/$durationMinutes/$startEpochSeconds/$id.ts"
    }

    private fun formatCatchupStart(startTimeMs: Long, zoneId: ZoneId): String =
        Instant.ofEpochMilli(startTimeMs).atZone(zoneId).format(CATCHUP_START_FORMATTER)

    private fun encodeQueryParam(value: String): String = buildString(value.length * 3) {
        value.forEach { char ->
            when {
                char.isLetterOrDigit() || char in "-._~" -> append(char)
                else -> append(String.format(Locale.US, "%%%02X", char.code))
            }
        }
    }

    internal fun encodePathSegment(value: String): String = buildString(value.length * 3) {
        value.forEach { char ->
            when {
                char.isLetterOrDigit() || char in "-._~" -> append(char)
                else -> append(String.format(Locale.US, "%%%02X", char.code))
            }
        }
    }

    private fun normalizeBase(serverUrl: String): String =
        PlaylistUrlHelper.normalizeHttpUrl(serverUrl).trimEnd('/')
}
