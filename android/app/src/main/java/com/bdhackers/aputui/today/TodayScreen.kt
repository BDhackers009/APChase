package com.bdhackers.aputui.today

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.bdhackers.aputui.engine.ClassEvent
import com.bdhackers.aputui.engine.ExamEvent
import com.bdhackers.aputui.ui.theme.BoardBody
import com.bdhackers.aputui.ui.theme.BoardDisplay
import com.bdhackers.aputui.ui.theme.BoardEmpty
import com.bdhackers.aputui.ui.theme.BoardHeader
import com.bdhackers.aputui.ui.theme.BoardLabel
import com.bdhackers.aputui.ui.theme.BoardMono
import com.bdhackers.aputui.ui.theme.BoardNotice
import com.bdhackers.aputui.ui.theme.BoardPill
import com.bdhackers.aputui.ui.theme.BoardProgress
import com.bdhackers.aputui.ui.theme.BoardRow
import com.bdhackers.aputui.ui.theme.BoardRule
import com.bdhackers.aputui.ui.theme.BoardScreen
import com.bdhackers.aputui.ui.theme.BoardSection
import com.bdhackers.aputui.ui.theme.BoardTone
import com.bdhackers.aputui.ui.theme.BoardValue
import com.bdhackers.aputui.ui.theme.boardPalette
import java.time.Duration
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

private val ApuZone = ZoneOffset.ofHours(8)
private val HeaderDateFormat = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)
private val ShortDateFormat = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
private val ClassDateFormat = DateTimeFormatter.ofPattern("EEE, d MMM", Locale.ENGLISH)
private val TimeFormat = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)

@Composable
fun TodayScreen(
    state: TodayUiState,
    onRefresh: () -> Unit,
    now: OffsetDateTime = OffsetDateTime.now(ApuZone),
) {
    BoardScreen(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
    ) {
        BoardHeader(
            title = "Today",
            note = now.format(HeaderDateFormat),
            actionLabel = "Refresh",
            onAction = onRefresh,
            actionEnabled = !state.loading,
        )

        if (state.loading) {
            BoardProgress(description = "Refreshing today's schedule")
        }

        if (state.stale) {
            BoardNotice(
                message = if (state.offline) {
                    "Offline. Showing saved data."
                } else {
                    "Showing saved data. Refresh to update."
                },
                detail = state.error,
                tone = if (state.offline || state.error != null) BoardTone.Alert else BoardTone.Caution,
            )
        } else if (state.error != null) {
            BoardNotice(message = state.error, tone = BoardTone.Alert)
        }

        when {
            state.loading && state.nextClass == null && state.todayClasses.isEmpty() -> {
                BoardEmpty("Loading today's schedule...")
            }
            else -> {
                state.nextClass?.let { nextClass ->
                    NextClassBlock(
                        nextClass = nextClass,
                        now = now,
                        freshness = state.timetableFreshness,
                    )
                }
                TodayClassesBlock(
                    classes = state.todayClasses,
                    freshness = state.timetableFreshness,
                )
                ExamBlock(
                    exam = state.nextExam,
                    unknownExamCount = state.unknownExamCount,
                    freshness = state.examFreshness,
                )
            }
        }
    }
}

@Composable
private fun NextClassBlock(
    nextClass: ClassEvent,
    now: OffsetDateTime,
    freshness: TodayFreshness,
) {
    val palette = boardPalette()
    val start = parseTimestamp(nextClass.start)
    val end = parseTimestamp(nextClass.end)
    BoardSection(index = "01", title = "Next class", trailing = freshness.ageSeconds.freshnessLabel())

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = start?.format(TimeFormat) ?: "--:--",
            style = BoardDisplay,
            color = palette.ink,
            modifier = Modifier.semantics {
                contentDescription = "Class starts at " + (start?.format(TimeFormat) ?: "unknown time")
            },
        )
        BoardPill(text = classCountdown(now, start), tone = BoardTone.Signal)
    }

    Text(text = nextClass.module, style = BoardValue, color = palette.ink)
    BoardRow(leading = "Room", value = nextClass.room, mono = true)
    if (nextClass.lecturer.isNotBlank()) {
        BoardRow(leading = "Lecturer", value = nextClass.lecturer)
    }
    BoardRow(leading = "Time", value = classSchedule(start, end), mono = true)
}

@Composable
private fun TodayClassesBlock(
    classes: List<ClassEvent>,
    freshness: TodayFreshness,
) {
    BoardSection(
        index = "02",
        title = "Today's classes",
        trailing = freshness.ageSeconds.freshnessLabel(),
    )
    if (classes.isEmpty()) {
        BoardEmpty("No classes left today.")
    } else {
        classes.forEach { classEvent ->
            val start = parseTimestamp(classEvent.start)
            val end = parseTimestamp(classEvent.end)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 9.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = classSchedule(start, end),
                    style = BoardMono,
                    color = boardPalette().signal,
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = classEvent.module, style = BoardValue, color = boardPalette().ink)
                    Text(
                        text = "Room " + classEvent.room,
                        style = BoardBody,
                        color = boardPalette().muted,
                    )
                    if (classEvent.lecturer.isNotBlank()) {
                        Text(
                            text = classEvent.lecturer,
                            style = BoardLabel,
                            color = boardPalette().muted,
                        )
                    }
                }
            }
            BoardRule()
        }
    }
}

@Composable
private fun ExamBlock(
    exam: ExamEvent?,
    unknownExamCount: UInt,
    freshness: TodayFreshness,
) {
    BoardSection(
        index = "03",
        title = "Next exam",
        trailing = freshness.ageSeconds.freshnessLabel(),
    )
    if (exam == null) {
        BoardEmpty("No upcoming exam dates.")
    } else {
        Text(text = exam.subject, style = BoardValue, color = boardPalette().ink)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(text = exam.module, style = BoardMono, color = boardPalette().signal)
            Text(text = examSchedule(exam), style = BoardBody, color = boardPalette().ink)
        }
        Text(
            text = "Venue " + exam.venue,
            style = BoardBody,
            color = boardPalette().muted,
        )
    }
    if (unknownExamCount > 0u) {
        val count = unknownExamCount.toLong()
        val noun = if (count == 1L) "exam has" else "exams have"
        Text(
            text = count.toString() + " " + noun + " unknown dates.",
            style = BoardBody,
            color = boardPalette().muted,
            modifier = Modifier
                .padding(top = 10.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}

private fun parseTimestamp(value: String): OffsetDateTime? =
    runCatching { OffsetDateTime.parse(value) }.getOrNull()

private fun classSchedule(start: OffsetDateTime?, end: OffsetDateTime?): String =
    if (start != null && end != null) {
        start.format(TimeFormat) + " - " + end.format(TimeFormat)
    } else {
        "Time unavailable"
    }

private fun classCountdown(now: OffsetDateTime, start: OffsetDateTime?): String {
    if (start == null) return "Start time unavailable"
    val minutes = Duration.between(now, start).toMinutes()
    return when {
        minutes <= 0 -> "Starting now"
        minutes < 60 -> "Starts in " + minutes.toString() + " min"
        minutes < 24 * 60 -> {
            val hours = minutes / 60
            val remainingMinutes = minutes % 60
            val hourLabel = if (hours == 1L) "hr" else "hrs"
            if (remainingMinutes == 0L) {
                "Starts in " + hours.toString() + " " + hourLabel
            } else {
                "Starts in " + hours.toString() + " " + hourLabel + " " + remainingMinutes.toString() + " min"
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
        start.format(ShortDateFormat) + ", " + exam.timeLabel
    }
}

private fun Long?.freshnessLabel(): String {
    if (this == null || this < 0) return "Update time unavailable"
    val minutes = this / 60
    return when {
        minutes < 1 -> "Updated just now"
        minutes < 60 -> "Updated " + minutes.toString() + " min ago"
        minutes < 24 * 60 -> {
            val hours = minutes / 60
            "Updated " + hours.toString() + " " + (if (hours == 1L) "hr" else "hrs") + " ago"
        }
        else -> {
            val days = minutes / (24 * 60)
            "Updated " + days.toString() + " " + (if (days == 1L) "day" else "days") + " ago"
        }
    }
}
