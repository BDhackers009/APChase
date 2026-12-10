package com.bdhackers.aputui.schedule

import com.bdhackers.aputui.engine.TimetableClass
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import org.json.JSONObject

data class ShuttleTrip(
    val day: String,
    val time: LocalTime,
    val from: String,
    val to: String,
)

data class ShuttleScheduleSet(
    val applicableFrom: LocalDate,
    val applicableTo: LocalDate?,
    val trips: List<ShuttleTrip>,
)

sealed interface ShuttleOutcome {
    data object Hidden : ShuttleOutcome

    data class NoStopChosen(
        val applicableFrom: LocalDate,
    ) : ShuttleOutcome

    data class Next(
        val time: LocalTime,
        val destination: String,
        val lastClassEnd: LocalTime,
        val applicableFrom: LocalDate,
    ) : ShuttleOutcome

    data class NoShuttleAfterLast(
        val destination: String,
        val lastClassEnd: LocalTime,
        val applicableFrom: LocalDate,
    ) : ShuttleOutcome

    data class StopNotServed(
        val destination: String,
        val applicableFrom: LocalDate,
    ) : ShuttleOutcome
}

fun shuttleApplicableFrom(outcome: ShuttleOutcome): LocalDate? = when (outcome) {
    ShuttleOutcome.Hidden -> null
    is ShuttleOutcome.NoStopChosen -> outcome.applicableFrom
    is ShuttleOutcome.Next -> outcome.applicableFrom
    is ShuttleOutcome.NoShuttleAfterLast -> outcome.applicableFrom
    is ShuttleOutcome.StopNotServed -> outcome.applicableFrom
}

fun parseShuttleSchedule(json: String): ShuttleScheduleSet? {
    val root = runCatching { JSONObject(json) }.getOrNull() ?: return null
    val applicableFrom = parseSetDate(root.optString("applicable_from", "")) ?: return null
    if (!root.has("applicable_to")) return null
    // org.json renders JSONObject.NULL as the string "null"; check isNull first.
    val applicableTo = if (root.isNull("applicable_to")) {
        null
    } else {
        parseSetDate(root.optString("applicable_to", "")) ?: return null
    }
    val tripsJson = root.optJSONArray("trips") ?: return null
    val trips = mutableListOf<ShuttleTrip>()
    for (index in 0 until tripsJson.length()) {
        val item = tripsJson.optJSONObject(index) ?: continue
        val day = item.optString("day", "").trim()
        if (day.isEmpty()) continue
        val time = parseTripTime(item.optString("time", "")) ?: continue
        val from = item.optJSONObject("trip_from")?.optString("name", "").orEmpty().trim()
        val to = item.optJSONObject("trip_to")?.optString("name", "").orEmpty().trim()
        if (from.isEmpty() || to.isEmpty()) continue
        trips += ShuttleTrip(day = day, time = time, from = from, to = to)
    }
    if (trips.isEmpty()) return null
    return ShuttleScheduleSet(
        applicableFrom = applicableFrom,
        applicableTo = applicableTo,
        trips = trips,
    )
}

private fun parseSetDate(value: String): LocalDate? {
    val trimmed = value.trim()
    if (trimmed.isEmpty()) return null
    runCatching { OffsetDateTime.parse(trimmed).toLocalDate() }.getOrNull()?.let { return it }
    runCatching { LocalDateTime.parse(trimmed).toLocalDate() }.getOrNull()?.let { return it }
    return runCatching { LocalDate.parse(trimmed) }.getOrNull()
}

private fun parseTripTime(value: String): LocalTime? {
    val trimmed = value.trim()
    if (trimmed.isEmpty()) return null
    // Date part is discarded: the official client compares time-of-day only (spec 4.3).
    runCatching { OffsetDateTime.parse(trimmed).toLocalTime() }.getOrNull()?.let { return it }
    runCatching { LocalDateTime.parse(trimmed).toLocalTime() }.getOrNull()?.let { return it }
    return runCatching { LocalTime.parse(trimmed) }.getOrNull()
}

fun shuttlePickerStops(set: ShuttleScheduleSet): List<String> =
    set.trips
        .filter { it.day == "mon-fri" && it.from == "APU" && it.to != "Mosque" }
        .map { it.to }
        .distinct()
        .sorted()

fun shuttleDayType(dayOfWeek: DayOfWeek): String = when (dayOfWeek) {
    DayOfWeek.SATURDAY -> "sat"
    DayOfWeek.SUNDAY -> "sun"
    else -> "mon-fri"
}

fun selectNextShuttle(
    ends: List<LocalTime>,
    now: LocalTime,
    today: LocalDate,
    dayType: String,
    savedStop: String?,
    set: ShuttleScheduleSet,
): ShuttleOutcome {
    if (today.isBefore(set.applicableFrom)) return ShuttleOutcome.Hidden
    set.applicableTo?.let { if (today.isAfter(it)) return ShuttleOutcome.Hidden }
    if (ends.isEmpty()) return ShuttleOutcome.Hidden
    val stop = savedStop?.trim()?.takeIf { it.isNotEmpty() }
        ?: return ShuttleOutcome.NoStopChosen(set.applicableFrom)

    val lastClassEnd = ends.max()
    val threshold = if (now.isAfter(lastClassEnd)) now else lastClassEnd
    val todaysTrips = set.trips.filter { it.day == dayType && it.from == "APU" }
    val candidates = todaysTrips.filter { it.to == stop }
    if (candidates.isEmpty()) {
        return if (todaysTrips.isEmpty()) {
            ShuttleOutcome.NoShuttleAfterLast(stop, lastClassEnd, set.applicableFrom)
        } else {
            ShuttleOutcome.StopNotServed(stop, set.applicableFrom)
        }
    }
    val next = candidates
        .map { it.time }
        .filter { !it.isBefore(threshold) }
        .minOrNull()
        ?: return ShuttleOutcome.NoShuttleAfterLast(stop, lastClassEnd, set.applicableFrom)
    return ShuttleOutcome.Next(
        time = next,
        destination = stop,
        lastClassEnd = lastClassEnd,
        applicableFrom = set.applicableFrom,
    )
}

fun classEndTimesToday(classes: List<TimetableClass>, weekday: String): List<LocalTime> =
    classes
        .filter { it.weekday.trim().equals(weekday, ignoreCase = true) }
        .mapNotNull { classEndTime(it) }

fun lastClassEndToday(classes: List<TimetableClass>, weekday: String): LocalTime? =
    classEndTimesToday(classes, weekday).maxOrNull()

private fun classEndTime(klass: TimetableClass): LocalTime? {
    val parts = klass.time.split(" - ")
    if (parts.size != 2) return null
    val start = parseClassClockTime(parts[0]) ?: return null
    val end = parseClassClockTime(parts[1]) ?: return null
    return end.takeIf { it.isAfter(start) }
}

// Mirrors IcsCalendarBuilder.parseClockTime shapes and Rust parse_class_time_range
// (split on " - ", end must be after start). Keep the three parsers in sync:
// schedule/IcsCalendarBuilder.kt, crates/apu-core/src/daily.rs, here.
private fun parseClassClockTime(value: String): LocalTime? {
    val trimmed = value.trim()
    runCatching { LocalTime.parse(trimmed, TIME_24_FORMAT) }.getOrNull()?.let { return it }
    return runCatching {
        LocalTime.parse(trimmed.uppercase(Locale.ENGLISH), TIME_12_FORMAT)
    }.getOrNull()
}

private val TIME_24_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("H:mm", Locale.ENGLISH)
private val TIME_12_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)
