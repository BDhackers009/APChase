package com.bdhackers.aputui.schedule

import com.bdhackers.aputui.engine.CampusClass
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

const val ROOM_DAY_START_MINUTE = 7 * 60
const val ROOM_DAY_END_MINUTE = 21 * 60 + 30

const val ROOM_EMPTY = "No classes in this room for that day."
/** One label for every head, inter and tail gap in a room schedule. */
const val ROOM_GAP_LABEL = "No class"
const val ROOM_TIMES_UNAVAILABLE = "Class times unavailable for this room."
const val ROOM_LOADING = "Loading room schedule..."
const val ROOM_LOAD_FAILED = "Could not load the room schedule. Refresh Timetable first."

sealed interface RoomRow {
    val key: String
    val startMinute: Int
    val endMinute: Int
    val time: String

    data class Class(
        override val key: String,
        override val startMinute: Int,
        override val endMinute: Int,
        override val time: String,
        val module: String,
        val intakes: List<String>,
        val lecturers: List<String>,
    ) : RoomRow

    data class Free(
        override val key: String,
        override val startMinute: Int,
        override val endMinute: Int,
        override val time: String,
    ) : RoomRow
}

fun isSelectableRoom(room: String?): Boolean {
    val code = room?.trim().orEmpty()
    if (code.isEmpty()) return false
    val upper = code.uppercase(Locale.ENGLISH)
    return upper != "TBA" &&
        !upper.startsWith("ONL") &&
        !upper.startsWith("VIRTUAL")
}

fun roomClasses(classes: List<CampusClass>, room: String, day: String): List<CampusClass> =
    classes
        .filter { it.room.orEmpty().trim().equals(room.trim(), ignoreCase = true) }
        .filter { it.day.orEmpty().equals(day, ignoreCase = true) }
        .sortedWith(compareBy({ startOf(it) ?: Int.MAX_VALUE }, { endOf(it) ?: Int.MAX_VALUE }))
        .distinctBy { klass ->
            listOf(
                startOf(klass),
                endOf(klass),
                moduleOf(klass).lowercase(Locale.ENGLISH),
            )
        }

fun roomRows(classes: List<CampusClass>, room: String, day: String): List<RoomRow> {
    val entries = classes
        .filter { it.room.orEmpty().trim().equals(room.trim(), ignoreCase = true) }
        .filter { it.day.orEmpty().equals(day, ignoreCase = true) }
        .mapNotNull { klass ->
            val rawStart = startOf(klass) ?: return@mapNotNull null
            val rawEnd = endOf(klass) ?: return@mapNotNull null
            val start = rawStart.coerceIn(ROOM_DAY_START_MINUTE, ROOM_DAY_END_MINUTE)
            val end = rawEnd.coerceIn(start, ROOM_DAY_END_MINUTE)
            if (end <= start) return@mapNotNull null
            Entry(
                start = start,
                end = end,
                module = moduleOf(klass),
                intake = klass.intake?.trim().orEmpty(),
                lecturer = klass.lecturer?.trim()?.takeIf { it.isNotEmpty() },
            )
        }
        .groupBy { entry ->
            EntryKey(
                start = entry.start,
                end = entry.end,
                module = entry.module.lowercase(Locale.ENGLISH),
            )
        }
        .values
        .map { group ->
            val first = group.first()
            MergedEntry(
                start = first.start,
                end = first.end,
                module = first.module,
                intakes = group.map { it.intake }
                    .filter { it.isNotEmpty() }
                    .distinctBy { it.lowercase(Locale.ENGLISH) }
                    .sortedBy { it.lowercase(Locale.ENGLISH) },
                lecturers = group.mapNotNull { it.lecturer }
                    .distinctBy { it.lowercase(Locale.ENGLISH) }
                    .sortedBy { it.lowercase(Locale.ENGLISH) },
            )
        }
        .sortedWith(
            compareBy(
                { it.start },
                { it.end },
                { it.module.lowercase(Locale.ENGLISH) },
            ),
        )
    if (entries.isEmpty()) return emptyList()

    val rows = mutableListOf<RoomRow>()
    // Cursor survives overlaps; a Free row needs a real gap.
    var cursor = ROOM_DAY_START_MINUTE
    entries.forEach { entry ->
        if (entry.start > cursor) {
            rows += RoomRow.Free(
                key = "free|$cursor-${entry.start}",
                startMinute = cursor,
                endMinute = entry.start,
                time = timeLabel(cursor, entry.start),
            )
        }
        rows += RoomRow.Class(
            key = "class|${entry.start}-${entry.end}|${entry.module}",
            startMinute = entry.start,
            endMinute = entry.end,
            time = timeLabel(entry.start, entry.end),
            module = entry.module,
            intakes = entry.intakes,
            lecturers = entry.lecturers,
        )
        cursor = maxOf(cursor, entry.end)
    }
    if (cursor < ROOM_DAY_END_MINUTE) {
        rows += RoomRow.Free(
            key = "free|$cursor-$ROOM_DAY_END_MINUTE",
            startMinute = cursor,
            endMinute = ROOM_DAY_END_MINUTE,
            time = timeLabel(cursor, ROOM_DAY_END_MINUTE),
        )
    }
    return rows
}

private data class Entry(
    val start: Int,
    val end: Int,
    val module: String,
    val intake: String,
    val lecturer: String?,
)

private data class MergedEntry(
    val start: Int,
    val end: Int,
    val module: String,
    val intakes: List<String>,
    val lecturers: List<String>,
)

private data class EntryKey(
    val start: Int,
    val end: Int,
    val module: String,
)

private fun timeLabel(start: Int, end: Int): String =
    String.format(
        Locale.ENGLISH,
        "%02d:%02d - %02d:%02d",
        start / 60, start % 60, end / 60, end % 60,
    )

private fun moduleOf(klass: CampusClass): String =
    klass.moduleName?.trim()?.takeIf { it.isNotEmpty() }
        ?: klass.modid?.trim()?.takeIf { it.isNotEmpty() }?.let { "Module $it" }
        ?: "Untitled class"

private fun startOf(klass: CampusClass): Int? = parseTime(klass.timeFromIso) ?: parseTime(klass.timeFrom)

private fun endOf(klass: CampusClass): Int? = parseTime(klass.timeToIso) ?: parseTime(klass.timeTo)

private fun parseTime(value: String?): Int? {
    val text = value?.trim().orEmpty()
    if (text.isEmpty()) return null
    val iso = runCatching { OffsetDateTime.parse(text).toLocalTime() }
        .recoverCatching { LocalTime.parse(text, DateTimeFormatter.ISO_LOCAL_TIME) }
        .getOrNull()
    if (iso != null) return iso.hour * 60 + iso.minute
    val twelveHour = runCatching {
        LocalTime.parse(text.uppercase(Locale.ENGLISH), TWELVE_HOUR)
    }.getOrNull()
    return twelveHour?.let { it.hour * 60 + it.minute }
}

private val TWELVE_HOUR: DateTimeFormatter =
    DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)
