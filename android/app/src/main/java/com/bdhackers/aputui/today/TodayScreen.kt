package com.bdhackers.aputui.today

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.bdhackers.aputui.engine.ClassEvent
import com.bdhackers.aputui.engine.ExamEvent
import java.time.Duration
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

private val ApuZone = ZoneOffset.ofHours(8)
private val HeaderDateFormat = DateTimeFormatter.ofPattern("EEEE, d MMMM", Locale.ENGLISH)
private val ShortDateFormat = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
private val ClassDateFormat = DateTimeFormatter.ofPattern("EEE, d MMM", Locale.ENGLISH)
private val TimeFormat = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)

@Composable
fun TodayScreen(
    state: TodayUiState,
    onRefresh: () -> Unit,
    now: OffsetDateTime = OffsetDateTime.now(ApuZone),
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Today",
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    text = now.format(HeaderDateFormat),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            OutlinedButton(
                onClick = onRefresh,
                enabled = !state.loading,
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = MaterialTheme.colorScheme.onSurface,
                ),
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text("Refresh")
            }
        }

        if (state.loading) {
            LinearProgressIndicator(
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                trackColor = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics { contentDescription = "Refreshing today's schedule" },
            )
        }

        if (state.stale) {
            TodayNotice(
                message = if (state.offline) {
                    "Offline. Showing saved data."
                } else {
                    "Showing saved data. Refresh to update."
                },
                detail = state.error,
                isError = state.offline || state.error != null,
            )
        } else if (state.error != null) {
            TodayNotice(message = state.error, isError = true)
        }

        when {
            state.loading && state.nextClass == null && state.todayClasses.isEmpty() -> {
                TodayMessage("Loading today's schedule...")
            }
            else -> {
                state.nextClass?.let { nextClass ->
                    NextClassCard(
                        nextClass = nextClass,
                        now = now,
                        freshness = state.timetableFreshness,
                    )
                }
                TodayClassesCard(
                    classes = state.todayClasses,
                    freshness = state.timetableFreshness,
                )
                ExamCard(
                    exam = state.nextExam,
                    unknownExamCount = state.unknownExamCount,
                    freshness = state.examFreshness,
                )
            }
        }
    }
}

@Composable
private fun NextClassCard(
    nextClass: ClassEvent,
    now: OffsetDateTime,
    freshness: TodayFreshness,
) {
    val start = parseTimestamp(nextClass.start)
    val end = parseTimestamp(nextClass.end)
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ),
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = "Next class",
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.semantics { heading() },
            )
            Text(nextClass.module, style = MaterialTheme.typography.headlineSmall)
            Text(classCountdown(now, start), style = MaterialTheme.typography.titleMedium)
            Text(classSchedule(start, end), style = MaterialTheme.typography.bodyLarge)
            Text("Room ${nextClass.room}", style = MaterialTheme.typography.bodyLarge)
            if (nextClass.lecturer.isNotBlank()) {
                Text(nextClass.lecturer, style = MaterialTheme.typography.bodyMedium)
            }
            Text(
                text = freshness.ageSeconds.freshnessLabel(),
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun TodayClassesCard(
    classes: List<ClassEvent>,
    freshness: TodayFreshness,
) {
    OutlinedCard {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "Today's classes",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() },
            )
            if (classes.isEmpty()) {
                Text("No classes left today.", style = MaterialTheme.typography.bodyLarge)
            } else {
                classes.forEach { classEvent ->
                    ClassRow(classEvent)
                }
            }
            Text(
                text = freshness.ageSeconds.freshnessLabel(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ClassRow(classEvent: ClassEvent) {
    val start = parseTimestamp(classEvent.start)
    val end = parseTimestamp(classEvent.end)
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(classSchedule(start, end), style = MaterialTheme.typography.labelLarge)
        Text(classEvent.module, style = MaterialTheme.typography.titleSmall)
        Text("Room ${classEvent.room}", style = MaterialTheme.typography.bodyMedium)
        if (classEvent.lecturer.isNotBlank()) {
            Text(
                text = classEvent.lecturer,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ExamCard(
    exam: ExamEvent?,
    unknownExamCount: UInt,
    freshness: TodayFreshness,
) {
    OutlinedCard {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "Next exam",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() },
            )
            if (exam == null) {
                Text("No upcoming exam dates.", style = MaterialTheme.typography.bodyLarge)
            } else {
                Text(exam.subject, style = MaterialTheme.typography.titleSmall)
                Text(exam.module, style = MaterialTheme.typography.bodyMedium)
                Text(examSchedule(exam), style = MaterialTheme.typography.bodyLarge)
                Text("Venue ${exam.venue}", style = MaterialTheme.typography.bodyMedium)
            }
            if (unknownExamCount > 0u) {
                val count = unknownExamCount.toLong()
                val noun = if (count == 1L) "exam has" else "exams have"
                Text("$count $noun unknown dates.", style = MaterialTheme.typography.bodyMedium)
            }
            Text(
                text = freshness.ageSeconds.freshnessLabel(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun TodayNotice(
    message: String,
    detail: String? = null,
    isError: Boolean,
) {
    val colors = if (isError) {
        CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
        )
    } else {
        CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    Card(colors = colors) {
        Column(
            modifier = Modifier
                .padding(16.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(message, style = MaterialTheme.typography.bodyLarge)
            if (detail != null && detail != message) {
                Text(detail, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun TodayMessage(message: String) {
    OutlinedCard {
        Text(
            text = message,
            modifier = Modifier.padding(16.dp),
            style = MaterialTheme.typography.bodyLarge,
        )
    }
}

private fun parseTimestamp(value: String): OffsetDateTime? =
    runCatching { OffsetDateTime.parse(value) }.getOrNull()

private fun classSchedule(start: OffsetDateTime?, end: OffsetDateTime?): String =
    if (start != null && end != null) {
        "${start.format(TimeFormat)} - ${end.format(TimeFormat)}"
    } else {
        "Time unavailable"
    }

private fun classCountdown(now: OffsetDateTime, start: OffsetDateTime?): String {
    if (start == null) return "Start time unavailable"
    val minutes = Duration.between(now, start).toMinutes()
    return when {
        minutes <= 0 -> "Starting now"
        minutes < 60 -> "Starts in $minutes min"
        minutes < 24 * 60 -> {
            val hours = minutes / 60
            val remainingMinutes = minutes % 60
            val hourLabel = if (hours == 1L) "hr" else "hrs"
            if (remainingMinutes == 0L) {
                "Starts in $hours $hourLabel"
            } else {
                "Starts in $hours $hourLabel $remainingMinutes min"
            }
        }
        else -> start.format(ClassDateFormat)
    }
}

private fun examSchedule(exam: ExamEvent): String {
    val start = parseTimestamp(exam.startsAt)
    return if (start == null) {
        "Date unavailable"
    } else if (exam.dateOnly) {
        start.format(DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH))
    } else {
        "${start.format(ShortDateFormat)}, ${exam.timeLabel}"
    }
}

private fun Long?.freshnessLabel(): String {
    if (this == null || this < 0) return "Update time unavailable"
    val minutes = this / 60
    return when {
        minutes < 1 -> "Updated just now"
        minutes < 60 -> "Updated $minutes min ago"
        minutes < 24 * 60 -> {
            val hours = minutes / 60
            "Updated $hours ${if (hours == 1L) "hr" else "hrs"} ago"
        }
        else -> {
            val days = minutes / (24 * 60)
            "Updated $days ${if (days == 1L) "day" else "days"} ago"
        }
    }
}
