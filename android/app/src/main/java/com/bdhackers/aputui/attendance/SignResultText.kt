package com.bdhackers.aputui.attendance

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

data class SignDetails(
    val subject: String? = null,
    val date: String? = null,
    val time: String? = null,
    val classType: String? = null,
)

private const val CLASSCODE_SEPARATOR = "___"
private const val SIGN_FALLBACK = "Couldn't sign attendance. Check the code and try again."
private val APU_ZONE: ZoneOffset = ZoneOffset.ofHours(8)
private val SIGN_DATE = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
private val CLOCK_TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)
private val TWELVE_HOUR = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)
private val TWENTY_FOUR_HOUR = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)
private val TWENTY_FOUR_HOUR_SECONDS = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ENGLISH)

/**
 * Turns the server's INTAKE___MODULE___DATE classcode into readable rows.
 * The intake segment is never shown, and nothing is invented from a malformed code.
 */
fun formatSignDetails(result: SignResult?, summary: AttendanceSummary?): SignDetails {
    if (result == null) return SignDetails()

    val parts = result.classcode?.split(CLASSCODE_SEPARATOR, limit = 3).orEmpty()
    val hasModuleShape = parts.size == 3
    val module = if (hasModuleShape) parts[1].trim().takeIf { it.isNotBlank() } else null
    val dateSegment = if (hasModuleShape) parts[2].trim() else null

    val subject = module?.let { moduleCode ->
        summary?.semesters
            ?.flatMap { semester -> semester.subjects }
            ?.firstOrNull { it.module.equals(moduleCode, ignoreCase = true) }
            ?.subject
            ?.takeIf { it.isNotBlank() }
            ?: moduleCode
    }

    return SignDetails(
        subject = subject,
        date = (parseSignDate(result.date) ?: parseSignDate(dateSegment))?.format(SIGN_DATE),
        time = formatSignTime(result.startTime, result.endTime),
        classType = result.classType?.trim()?.takeIf { it.isNotBlank() },
    )
}

fun signErrorMessage(raw: String?): String {
    val message = raw.orEmpty().trim().removePrefix("GraphQL error: ").trim()
    val lower = message.lowercase(Locale.ENGLISH)
    return when {
        "record exist" in lower -> "Attendance was already marked for this class."
        "invalid otp" in lower -> "That code isn't valid. Ask your lecturer for a fresh code."
        lower == "http 429" ||
            listOf("rate limit", "rate_limit", "ratelimit", "too many", "limit exceeded", "limit reached")
                .any { it in lower } ->
            "Too many sign attempts. Wait for a new code and try again."
        // Never echo server or GraphQL text back to the student.
        else -> SIGN_FALLBACK
    }
}

private fun parseSignDate(value: String?): LocalDate? {
    val text = value?.trim().orEmpty()
    if (text.isEmpty()) return null
    return runCatching {
        OffsetDateTime.parse(text).withOffsetSameInstant(APU_ZONE).toLocalDate()
    }.getOrNull()
        ?: runCatching { LocalDateTime.parse(text).toLocalDate() }.getOrNull()
        ?: runCatching { LocalDate.parse(text) }.getOrNull()
}

private fun parseSignTime(value: String?): LocalTime? {
    val text = value?.trim().orEmpty()
    if (text.isEmpty()) return null
    return runCatching {
        OffsetDateTime.parse(text).withOffsetSameInstant(APU_ZONE).toLocalTime()
    }.getOrNull()
        ?: runCatching { LocalTime.parse(text, TWENTY_FOUR_HOUR_SECONDS) }.getOrNull()
        ?: runCatching { LocalTime.parse(text, TWENTY_FOUR_HOUR) }.getOrNull()
        ?: runCatching { LocalTime.parse(text, TWELVE_HOUR) }.getOrNull()
}

private fun formatSignTime(start: String?, end: String?): String? {
    val rendered = listOfNotNull(parseSignTime(start), parseSignTime(end))
        .map { it.format(CLOCK_TIME) }
    return rendered.takeIf { it.isNotEmpty() }?.joinToString(" - ")
}
