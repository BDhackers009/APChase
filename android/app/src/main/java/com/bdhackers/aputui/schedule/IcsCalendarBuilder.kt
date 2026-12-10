package com.bdhackers.aputui.schedule

import com.bdhackers.aputui.engine.TimetableClass
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

data class IcsPartition(
    val exportable: List<TimetableClass>,
    val skippedCount: Int,
)

data class IcsExport(
    val text: String?,
    val exportedCount: Int,
    val skippedCount: Int,
)

object IcsCalendarBuilder {
    private val APU_OFFSET = ZoneOffset.ofHours(8)
    private val PORTAL_DATE_FORMAT = DateTimeFormatter.ofPattern("EEE, d-MMM-yyyy", Locale.ENGLISH)
    private val TIME_24_FORMAT = DateTimeFormatter.ofPattern("H:mm", Locale.ENGLISH)
    private val TIME_12_FORMAT = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)
    private val UTC_FORMAT =
        DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'", Locale.ENGLISH).withZone(ZoneOffset.UTC)
    private val FILE_DATE_FORMAT = DateTimeFormatter.ofPattern("d-MMM-yyyy", Locale.ENGLISH)
    private const val MAX_OCTETS = 75

    internal val WEEKDAY_OFFSETS = mapOf(
        "MON" to 0, "TUE" to 1, "WED" to 2, "THU" to 3, "FRI" to 4, "SAT" to 5, "SUN" to 6,
    )

    private data class ParsedEvent(
        val klass: TimetableClass,
        val start: Instant,
        val end: Instant,
        val summary: String,
        val location: String,
        val description: String?,
    )

    fun partition(classes: List<TimetableClass>, weekMonday: LocalDate): IcsPartition {
        val exportable = mutableListOf<TimetableClass>()
        var skipped = 0
        for (klass in classes.distinctClasses()) {
            if (parseEvent(klass, weekMonday) != null) exportable += klass else skipped++
        }
        return IcsPartition(exportable, skipped)
    }

    fun build(classes: List<TimetableClass>, weekMonday: LocalDate, now: Instant): IcsExport {
        val partition = partition(classes, weekMonday)
        if (partition.exportable.isEmpty()) return IcsExport(null, 0, partition.skippedCount)
        val events = partition.exportable.mapNotNull { parseEvent(it, weekMonday) }
            .sortedWith(
                compareBy<ParsedEvent> { it.start }
                    .thenBy { it.end }
                    .thenBy { it.summary.lowercase(Locale.ENGLISH) }
                    .thenBy { it.location.lowercase(Locale.ENGLISH) }
                    .thenBy { uidFor(it.klass) },
            )
        val stampText = UTC_FORMAT.format(now)
        val lines = mutableListOf(
            "BEGIN:VCALENDAR",
            "VERSION:2.0",
            "PRODID:-//APChase//Timetable//EN",
            "CALSCALE:GREGORIAN",
        )
        for (event in events) {
            lines += "BEGIN:VEVENT"
            lines += "UID:${uidFor(event.klass)}"
            lines += "DTSTAMP:$stampText"
            lines += "DTSTART:${UTC_FORMAT.format(event.start)}"
            lines += "DTEND:${UTC_FORMAT.format(event.end)}"
            lines += "SUMMARY:${escapeText(event.summary)}"
            if (event.location.isNotEmpty()) lines += "LOCATION:${escapeText(event.location)}"
            if (event.description != null) lines += "DESCRIPTION:${escapeText(event.description)}"
            lines += "END:VEVENT"
        }
        lines += "END:VCALENDAR"
        val text = lines.flatMap { foldLine(it) }.joinToString("\r\n") + "\r\n"
        return IcsExport(text, events.size, partition.skippedCount)
    }

    fun weekFileName(weekMonday: LocalDate): String =
        "apu-timetable-week-of-${fileSlug(weekMonday)}.ics"

    fun dayFileName(date: LocalDate): String =
        "apu-timetable-${fileSlug(date)}.ics"

    fun exportFileName(weekMonday: LocalDate, specificWeekday: String?): String {
        val offset = specificWeekday?.let { WEEKDAY_OFFSETS[it.trim().uppercase(Locale.ENGLISH)] }
        return if (offset == null) {
            weekFileName(weekMonday)
        } else {
            dayFileName(weekMonday.plusDays(offset.toLong()))
        }
    }

    private fun fileSlug(date: LocalDate): String =
        date.format(FILE_DATE_FORMAT).lowercase(Locale.ENGLISH)

    private fun parseEvent(klass: TimetableClass, weekMonday: LocalDate): ParsedEvent? {
        val date = runCatching { LocalDate.parse(klass.date.trim(), PORTAL_DATE_FORMAT) }.getOrNull()
            ?: WEEKDAY_OFFSETS[klass.weekday.trim().uppercase(Locale.ENGLISH)]
                ?.let { weekMonday.plusDays(it.toLong()) }
            ?: return null
        val parts = klass.time.split(" - ")
        if (parts.size != 2) return null
        val startTime = parseClockTime(parts[0]) ?: return null
        val endTime = parseClockTime(parts[1]) ?: return null
        if (!endTime.isAfter(startTime)) return null
        val lecturer = klass.lecturer.trim()
        return ParsedEvent(
            klass = klass,
            start = LocalDateTime.of(date, startTime).atOffset(APU_OFFSET).toInstant(),
            end = LocalDateTime.of(date, endTime).atOffset(APU_OFFSET).toInstant(),
            summary = klass.module.trim().ifEmpty { "Untitled class" },
            location = locationFor(klass),
            description = if (lecturer.isEmpty()) null else "Lecturer $lecturer",
        )
    }

    private fun locationFor(klass: TimetableClass): String {
        val loc = klass.loc.trim()
        val room = klass.room.trim()
        val roomPart = if (room.isEmpty()) null else "Room $room"
        val parts = listOfNotNull(loc.takeIf { it.isNotEmpty() }, roomPart)
        return parts.distinctBy { it.lowercase(Locale.ENGLISH) }.joinToString(", ")
    }

    private fun parseClockTime(value: String): LocalTime? {
        val trimmed = value.trim()
        runCatching { LocalTime.parse(trimmed, TIME_24_FORMAT) }.getOrNull()?.let { return it }
        return runCatching { LocalTime.parse(trimmed.uppercase(Locale.ENGLISH), TIME_12_FORMAT) }.getOrNull()
    }

    private fun uidFor(klass: TimetableClass): String {
        val key = listOf(klass.date, klass.time, klass.module, klass.room, klass.loc, klass.lecturer, klass.weekday)
            .joinToString("|") { it.trim().lowercase(Locale.ENGLISH) }
        val hex = MessageDigest.getInstance("SHA-256")
            .digest(key.toByteArray(Charsets.UTF_8))
            .joinToString("") { byte -> "%02x".format(byte.toInt() and 0xFF) }
        return "${hex.substring(0, 32)}@apchase"
    }

    private fun escapeText(value: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < value.length) {
            when (val ch = value[i]) {
                '\\' -> { out.append("\\\\"); i++ }
                '\r' -> {
                    out.append("\\n")
                    i++
                    if (i < value.length && value[i] == '\n') i++
                }
                '\n' -> { out.append("\\n"); i++ }
                ',' -> { out.append("\\,"); i++ }
                ';' -> { out.append("\\;"); i++ }
                else -> {
                    if (ch.code >= 0x20) out.append(ch)
                    i++
                }
            }
        }
        return out.toString()
    }

    private fun foldLine(line: String): List<String> {
        val physical = mutableListOf<String>()
        var current = StringBuilder()
        var currentOctets = 0
        for (codePoint in line.codePoints().toArray()) {
            val ch = String(Character.toChars(codePoint))
            val octets = ch.toByteArray(Charsets.UTF_8).size
            if (currentOctets + octets > MAX_OCTETS) {
                physical += current.toString()
                current = StringBuilder(" ")
                currentOctets = 1
            }
            current.append(ch)
            currentOctets += octets
        }
        physical += current.toString()
        return physical
    }
}
