package com.huabi.lens.news

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Date parsing for news feeds. Feeds mix RFC 1123 (RSS), ISO-8601 (Atom,
 * meta tags), `yyyy-MM-dd HH:mm:ss` (NHK Easy list) and Japanese
 * `2024年1月5日 12時00分` page labels; all are normalized to epoch millis.
 */
object NewsDates {

    val JST: ZoneId = ZoneId.of("Asia/Tokyo")

    private val JAPANESE_DATE = Regex("(\\d{4})\\s*年\\s*(\\d{1,2})\\s*月\\s*(\\d{1,2})\\s*日")
    private val JAPANESE_TIME = Regex("(\\d{1,2})\\s*時\\s*(\\d{1,2})\\s*分")
    private val LOCAL_DATE_TIME_PATTERNS = listOf(
        "yyyy-MM-dd HH:mm:ss",
        "yyyy-MM-dd HH:mm",
        "yyyy/MM/dd HH:mm:ss",
        "yyyy/MM/dd HH:mm",
    )
    private val LOCAL_DATE_PATTERNS = listOf("yyyy-MM-dd", "yyyy/MM/dd", "yyyy.MM.dd")

    fun parseFlexible(raw: String?, defaultZone: ZoneId = JST): Long? {
        val text = raw?.trim()?.removePrefix("\uFEFF")?.takeIf { it.isNotEmpty() } ?: return null
        // Epoch seconds or milliseconds encoded as digits.
        if (text.all { it.isDigit() } && (text.length == 10 || text.length == 13)) {
            return if (text.length == 10) text.toLong() * 1000L else text.toLong()
        }
        parseJapanese(text, defaultZone)?.let { return it }
        for (pattern in LOCAL_DATE_TIME_PATTERNS) {
            val parsed = runCatching {
                LocalDateTime.parse(text, DateTimeFormatter.ofPattern(pattern, Locale.ROOT)).atZone(defaultZone).toInstant().toEpochMilli()
            }.getOrNull()
            if (parsed != null) return parsed
        }
        for (pattern in LOCAL_DATE_PATTERNS) {
            val parsed = runCatching {
                LocalDate.parse(text, DateTimeFormatter.ofPattern(pattern, Locale.ROOT)).atStartOfDay(defaultZone).toInstant().toEpochMilli()
            }.getOrNull()
            if (parsed != null) return parsed
        }
        runCatching { Instant.parse(text).toEpochMilli() }.getOrNull()?.let { return it }
        runCatching { OffsetDateTime.parse(text).toInstant().toEpochMilli() }.getOrNull()?.let { return it }
        runCatching { ZonedDateTime.parse(text).toInstant().toEpochMilli() }.getOrNull()?.let { return it }
        runCatching { LocalDateTime.parse(text).atZone(defaultZone).toInstant().toEpochMilli() }.getOrNull()?.let { return it }
        runCatching { LocalDate.parse(text).atStartOfDay(defaultZone).toInstant().toEpochMilli() }.getOrNull()?.let { return it }
        runCatching {
            ZonedDateTime.parse(text, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
        }.getOrNull()?.let { return it }
        return null
    }

    private fun parseJapanese(text: String, zone: ZoneId): Long? {
        val dateMatch = JAPANESE_DATE.find(text) ?: return null
        val year = dateMatch.groupValues[1].toIntOrNull() ?: return null
        val month = dateMatch.groupValues[2].toIntOrNull() ?: return null
        val day = dateMatch.groupValues[3].toIntOrNull() ?: return null
        val timePart = text.substring(dateMatch.range.last + 1)
        val timeMatch = JAPANESE_TIME.find(timePart)
        val hour = timeMatch?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
        val minute = timeMatch?.groupValues?.getOrNull(2)?.toIntOrNull() ?: 0
        return runCatching {
            LocalDate.of(year, month, day)
                .atTime(hour.coerceIn(0, 23), minute.coerceIn(0, 59))
                .atZone(zone)
                .toInstant()
                .toEpochMilli()
        }.getOrNull()
    }
}
