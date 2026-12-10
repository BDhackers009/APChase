package com.bdhackers.aputui.today

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.bdhackers.aputui.attendance.LowestAttendanceStrip
import com.bdhackers.aputui.attendance.SubjectSummary
import com.bdhackers.aputui.attendance.displayName
import com.bdhackers.aputui.banner.BreakBanner
import com.bdhackers.aputui.banner.BreakSignals
import com.bdhackers.aputui.banner.NO_CLASSES_TODAY
import com.bdhackers.aputui.banner.NO_CLASSES_TODAY_DETAIL
import com.bdhackers.aputui.banner.todayBreakBanner
import com.bdhackers.aputui.engine.ClassEvent
import com.bdhackers.aputui.engine.ExamEvent
import com.bdhackers.aputui.exams.ExamChecklistCard
import com.bdhackers.aputui.schedule.ShuttleOutcome
import com.bdhackers.aputui.schedule.shuttleApplicableFrom
import com.bdhackers.aputui.ui.theme.BoardAction
import com.bdhackers.aputui.ui.theme.BoardActionVariant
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
import com.bdhackers.aputui.ui.theme.BoardTitle
import com.bdhackers.aputui.ui.theme.BoardScreen
import com.bdhackers.aputui.ui.theme.BoardSection
import com.bdhackers.aputui.ui.theme.BoardTone
import com.bdhackers.aputui.ui.theme.BoardValue
import com.bdhackers.aputui.ui.theme.boardPalette
import java.time.Clock
import java.time.Duration
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

private val ApuZone = ZoneOffset.ofHours(8)
private val SystemClock: Clock = Clock.system(ApuZone)
private val HeaderDateFormat = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)
private val ShortDateFormat = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
private val ClassDateFormat = DateTimeFormatter.ofPattern("EEE, d MMM", Locale.ENGLISH)
private val TimeFormat = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)
private val ShuttleDateFormat = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH)

private enum class ClassPhase { InProgress, NextToday, NoMoreToday, Finished }

private fun classPhase(
    now: OffsetDateTime,
    start: OffsetDateTime?,
    end: OffsetDateTime?,
): ClassPhase? {
    if (start == null || end == null) return null
    val apuNow = now.withOffsetSameInstant(ApuZone)
    val apuStart = start.withOffsetSameInstant(ApuZone)
    return when {
        now >= start && now < end -> ClassPhase.InProgress
        now >= end -> ClassPhase.Finished
        apuStart.toLocalDate() == apuNow.toLocalDate() -> ClassPhase.NextToday
        apuStart.toLocalDate() > apuNow.toLocalDate() -> ClassPhase.NoMoreToday
        else -> ClassPhase.Finished
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TodayScreen(
    state: TodayUiState,
    onRefresh: () -> Unit,
    onHardRefresh: (() -> Unit)? = null,
    lowestAttendance: LowestAttendanceStrip? = null,
    shuttle: ShuttleHomeUiState = ShuttleHomeUiState(),
    onSelectShuttleStop: ((String) -> Unit)? = null,
    clock: Clock = SystemClock,
    tickIntervalMs: Long = 30_000L,
) {
    var currentNow by remember { mutableStateOf(OffsetDateTime.now(clock)) }
    LaunchedEffect(clock, tickIntervalMs) {
        while (isActive) {
            delay(tickIntervalMs)
            currentNow = OffsetDateTime.now(clock)
        }
    }
    PullToRefreshBox(
        isRefreshing = state.loading,
        onRefresh = onRefresh,
        modifier = Modifier.fillMaxSize(),
    ) {
    BoardScreen(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
    ) {
        BoardHeader(
            title = "Today",
            note = currentNow.format(HeaderDateFormat),
            onHardRefresh = onHardRefresh,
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

        val breakBanner = todayBreakBanner(
            now = currentNow,
            signals = BreakSignals(
                loading = state.loading,
                dataStale = state.timetableFreshness.stale,
                offline = state.offline,
                error = state.error,
                dataLoaded = state.hasTimetableData,
            ),
            hasClassesToday = state.hasClassesToday,
        )
        if (breakBanner == BreakBanner.Today) {
            BoardNotice(
                message = NO_CLASSES_TODAY,
                detail = NO_CLASSES_TODAY_DETAIL,
                tone = BoardTone.Caution,
            )
        }

        when {
            state.loading && state.nextClass == null && state.todayClasses.isEmpty() -> {
                BoardEmpty("Loading today's schedule...")
            }
            else -> {
                state.nextClass?.let { nextClass ->
                    NextClassBlock(
                        nextClass = nextClass,
                        now = currentNow,
                        freshness = state.timetableFreshness,
                    )
                }
                val nextPhase = state.nextClass?.let { nextClass ->
                    classPhase(currentNow, parseTimestamp(nextClass.start), parseTimestamp(nextClass.end))
                }
                if (!(breakBanner == BreakBanner.Today && nextPhase == ClassPhase.NoMoreToday)) {
                    TodayClassesBlock(
                        classes = state.todayClasses,
                        now = currentNow,
                    )
                }
                ShuttleHomeBlock(
                    shuttle = shuttle,
                    onSelectShuttleStop = onSelectShuttleStop,
                )
                ExamBlock(
                    exam = state.nextExam,
                    unknownExamCount = state.unknownExamCount,
                    freshness = state.examFreshness,
                )
                if (state.nextExam != null) {
                    ExamChecklistCard()
                }
                lowestAttendance?.let { strip ->
                    LowestAttendanceBlock(strip)
                }
            }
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
    val phase = classPhase(now, start, end)
    val sectionTitle = when (phase) {
        ClassPhase.InProgress -> "Class in progress"
        ClassPhase.NoMoreToday -> "No more classes today"
        ClassPhase.Finished -> "Class finished"
        else -> "Next class"
    }
    BoardSection(index = "01", title = sectionTitle, trailing = freshness.ageSeconds.freshnessLabel())

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        val heroTime = if (phase == ClassPhase.InProgress || phase == ClassPhase.Finished) {
            end?.format(TimeFormat)
        } else {
            start?.format(TimeFormat)
        }
        Text(
            text = heroTime ?: "--:--",
            style = BoardDisplay,
            color = palette.ink,
            maxLines = 1,
            modifier = Modifier.weight(1f).semantics {
                contentDescription = if (phase == ClassPhase.InProgress) {
                    "Class ends at " + (heroTime ?: "unknown time")
                } else {
                    "Class starts at " + (heroTime ?: "unknown time")
                }
            },
        )
        when (phase) {
            ClassPhase.InProgress -> BoardPill(text = "In progress", tone = BoardTone.Signal)
            ClassPhase.Finished -> BoardPill(text = "Finished", tone = BoardTone.Neutral)
            else -> BoardPill(text = classCountdown(now, start), tone = BoardTone.Signal)
        }
    }

    Text(text = nextClass.module, style = BoardValue, color = palette.ink)
    if (phase == ClassPhase.NoMoreToday && start != null) {
        Text(
            text = "Next: " + start.format(ClassDateFormat) + ", " + start.format(TimeFormat),
            style = BoardBody,
            color = palette.muted,
        )
    }
    if (phase == ClassPhase.InProgress && end != null) {
        Text(
            text = "Until " + end.format(TimeFormat),
            style = BoardBody,
            color = palette.muted,
        )
    }
    BoardRow(leading = "Room", value = nextClass.room, mono = true)
    if (nextClass.lecturer.isNotBlank()) {
        BoardRow(leading = "Lecturer", value = nextClass.lecturer, valueStyle = BoardBody)
    }
    BoardRow(leading = "Time", value = classSchedule(start, end), mono = true)
}

@Composable
private fun TodayClassesBlock(
    classes: List<ClassEvent>,
    now: OffsetDateTime,
) {
    BoardSection(
        index = "02",
        title = "Today's classes",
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
                    color = boardPalette().ink,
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
                    if (classPhase(now, start, end) == ClassPhase.InProgress) {
                        Text(
                            text = "in progress",
                            style = BoardLabel,
                            color = boardPalette().signal,
                        )
                    }
                }
            }
            BoardRule()
        }
    }
}

@Composable
private fun ShuttleHomeBlock(
    shuttle: ShuttleHomeUiState,
    onSelectShuttleStop: ((String) -> Unit)?,
) {
    val outcome = shuttle.outcome
    if (outcome is ShuttleOutcome.Hidden) return
    var pickerOpen by remember { mutableStateOf(false) }
    val onPick: (String) -> Unit = { stop ->
        onSelectShuttleStop?.invoke(stop)
        pickerOpen = false
    }

    BoardSection(title = "Shuttle home")
    when (outcome) {
        is ShuttleOutcome.Next -> {
            Text(
                text = outcome.time.format(TimeFormat) + " to " + outcome.destination,
                style = BoardValue,
                color = boardPalette().ink,
            )
            Text(
                text = "After your last class at " + outcome.lastClassEnd.format(TimeFormat),
                style = BoardBody,
                color = boardPalette().muted,
            )
        }
        is ShuttleOutcome.NoShuttleAfterLast -> BoardEmpty(
            "No shuttle to " + outcome.destination + " after your last class today.",
        )
        is ShuttleOutcome.StopNotServed -> BoardEmpty(
            "No shuttle service to " + outcome.destination + " in the current schedule.",
        )
        is ShuttleOutcome.NoStopChosen -> Text(
            text = "Choose your stop to see the next shuttle home.",
            style = BoardBody,
            color = boardPalette().muted,
        )
        is ShuttleOutcome.Hidden -> Unit
    }
    shuttleApplicableFrom(outcome)?.let { effective ->
        Text(
            text = "Schedule effective " + effective.format(ShuttleDateFormat) +
                " · APU Campus Connect. Times are estimated and buses can depart when full.",
            style = BoardLabel,
            color = boardPalette().muted,
        )
    }
    if (outcome is ShuttleOutcome.NoStopChosen) {
        BoardAction(label = "Choose stop", onClick = { pickerOpen = true })
    } else {
        BoardAction(label = "Change stop", onClick = { pickerOpen = true })
    }
    if (pickerOpen) {
        ShuttleStopDialog(
            stops = shuttle.pickerStops,
            onDismiss = { pickerOpen = false },
            onPick = onPick,
        )
    }
}

@Composable
private fun ShuttleStopDialog(
    stops: List<String>,
    onDismiss: () -> Unit,
    onPick: (String) -> Unit,
) {
    val palette = boardPalette()
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(4.dp))
                .background(palette.paper)
                .padding(20.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp)
                    .background(palette.signal),
            ) {}
            Text(text = "Choose stop", style = BoardTitle, color = palette.ink)
            if (stops.isEmpty()) {
                BoardEmpty("No stops available.")
            } else {
                stops.forEach { stop ->
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clickable { onPick(stop) }
                            .semantics { contentDescription = "Shuttle stop " + stop },
                    ) {
                        BoardRow(leading = "Stop", value = stop)
                    }
                }
            }
            BoardAction(
                label = "Cancel",
                onClick = onDismiss,
                variant = BoardActionVariant.Quiet,
            )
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

@Composable
private fun LowestAttendanceBlock(strip: LowestAttendanceStrip) {
    BoardSection(
        index = "04",
        title = "Lowest attendance",
        trailing = if (strip.semester.isBlank()) null else "Semester " + strip.semester,
    )
    Text(
        text = SubjectSummary(
            module = strip.module,
            subject = strip.subject,
            totalClasses = strip.totalClasses,
            absent = strip.absent,
            percent = null,
        ).displayName(),
        style = BoardValue,
        color = boardPalette().ink,
    )
    Text(
        text = String.format(
            Locale.ENGLISH,
            "%.1f%% · %d of %d %s",
            strip.exactPercent,
            strip.attended,
            strip.totalClasses,
            if (strip.totalClasses == 1) "class" else "classes",
        ),
        style = BoardBody,
        color = boardPalette().ink,
    )
}

private fun parseTimestamp(value: String): OffsetDateTime? =
    runCatching {
        OffsetDateTime.parse(value).withOffsetSameInstant(ApuZone)
    }.getOrNull()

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
