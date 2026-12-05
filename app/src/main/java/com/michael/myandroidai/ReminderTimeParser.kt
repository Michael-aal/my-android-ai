package com.michael.myandroidai

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.format.DateTimeParseException
import java.util.Locale

data class ParsedReminderTime(val title: String, val triggerAtMillis: Long)

/** Parses explicit relative and local-calendar reminder times without guessing a past time. */
object ReminderTimeParser {
    private val relative = Regex("^(.+?) in (\\d+) (minutes?|hours?|days?)$", RegexOption.IGNORE_CASE)
    private val dated = Regex("^(.+?) on (\\d{4}-\\d{2}-\\d{2}) at (.+)$", RegexOption.IGNORE_CASE)
    private val dayNamed = Regex("^(.+?) (today|tomorrow) at (.+)$", RegexOption.IGNORE_CASE)
    private val nextTime = Regex("^(.+?) at (.+)$", RegexOption.IGNORE_CASE)
    private val timeFormatters = listOf(
        DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern("h:mm a").toFormatter(Locale.US),
        DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern("h a").toFormatter(Locale.US),
        DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern("h:mma").toFormatter(Locale.US),
        DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern("ha").toFormatter(Locale.US),
        DateTimeFormatter.ofPattern("H:mm", Locale.US)
    )

    fun parse(
        raw: String,
        nowMillis: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault()
    ): ParsedReminderTime? {
        val text = raw.trim()
        if (text.isBlank()) return null
        val now = LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(nowMillis), zone)

        relative.matchEntire(text)?.let { match ->
            val title = match.groupValues[1].trim()
            val amount = match.groupValues[2].toLongOrNull() ?: return null
            val unit = match.groupValues[3].lowercase(Locale.ROOT)
            val max = if (unit.startsWith("day")) 365L else if (unit.startsWith("hour")) 24L * 365L else 60L * 24L * 365L
            if (title.isBlank() || amount !in 1..max) return null
            val seconds = when {
                unit.startsWith("day") -> 24L * 60L * 60L
                unit.startsWith("hour") -> 60L * 60L
                else -> 60L
            }
            return ParsedReminderTime(title, nowMillis + amount * seconds * 1000L)
        }

        dated.matchEntire(text)?.let { match ->
            val title = match.groupValues[1].trim()
            val date = try { LocalDate.parse(match.groupValues[2]) } catch (_: DateTimeParseException) { return null }
            val time = parseTime(match.groupValues[3]) ?: return null
            if (title.isBlank()) return null
            val target = date.atTime(time)
            if (!target.isAfter(now)) return null
            return ParsedReminderTime(title, target.atZone(zone).toInstant().toEpochMilli())
        }

        dayNamed.matchEntire(text)?.let { match ->
            val title = match.groupValues[1].trim()
            val day = match.groupValues[2].lowercase(Locale.ROOT)
            val date = if (day == "tomorrow") now.toLocalDate().plusDays(1) else now.toLocalDate()
            val time = parseTime(match.groupValues[3]) ?: return null
            val target = date.atTime(time)
            if (title.isBlank() || !target.isAfter(now)) return null
            return ParsedReminderTime(title, target.atZone(zone).toInstant().toEpochMilli())
        }

        nextTime.matchEntire(text)?.let { match ->
            val title = match.groupValues[1].trim()
            val time = parseTime(match.groupValues[2]) ?: return null
            if (title.isBlank()) return null
            var date = now.toLocalDate()
            var target = date.atTime(time)
            if (!target.isAfter(now)) {
                date = date.plusDays(1)
                target = date.atTime(time)
            }
            return ParsedReminderTime(title, target.atZone(zone).toInstant().toEpochMilli())
        }
        return null
    }

    private fun parseTime(raw: String): LocalTime? {
        val value = raw.trim().uppercase(Locale.US).replace(Regex("\\s+"), " ")
        for (formatter in timeFormatters) {
            try { return LocalTime.parse(value, formatter) } catch (_: DateTimeParseException) { }
        }
        return null
    }
}
