package com.bdhackers.aputui.banner

import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.Locale

enum class BreakBanner { None, Today, Week }

const val NO_CLASSES_TODAY = "No classes scheduled today."
const val NO_CLASSES_TODAY_DETAIL = "If you expected a class today, check with your lecturer."
const val NO_CLASSES_WEEK = "No classes scheduled this week."
const val NO_CLASSES_WEEK_DETAIL = "If you expected a class this week, check with your lecturer."

data class BreakSignals(
    val loading: Boolean,
    val dataStale: Boolean,
    val offline: Boolean,
    val error: String?,
    val dataLoaded: Boolean,
)

private val ApuZone = ZoneOffset.ofHours(8)
private val TeachingDays = setOf("MON", "TUE", "WED", "THU", "FRI")

private fun teachingWeekday(now: OffsetDateTime): String? =
    now.withOffsetSameInstant(ApuZone).dayOfWeek.name.take(3).takeIf { it in TeachingDays }

private fun BreakSignals.suppressesNotice(): Boolean =
    loading || dataStale || offline || error != null || !dataLoaded

fun todayBreakBanner(
    now: OffsetDateTime,
    signals: BreakSignals,
    hasClassesToday: Boolean,
): BreakBanner {
    if (teachingWeekday(now) == null || signals.suppressesNotice()) return BreakBanner.None
    return if (hasClassesToday) BreakBanner.None else BreakBanner.Today
}

fun timetableBreakBanner(
    now: OffsetDateTime,
    signals: BreakSignals,
    shownWeek: String,
    currentWeek: String,
    weekdayCodes: List<String>,
): BreakBanner {
    val today = teachingWeekday(now) ?: return BreakBanner.None
    if (signals.suppressesNotice()) return BreakBanner.None
    if (currentWeek.isBlank() || shownWeek != currentWeek) return BreakBanner.None
    val teachingCodes = weekdayCodes.map { it.trim().uppercase(Locale.ENGLISH) }
        .filter { it in TeachingDays }
    return when {
        teachingCodes.isEmpty() -> BreakBanner.Week
        today !in teachingCodes -> BreakBanner.Today
        else -> BreakBanner.None
    }
}
