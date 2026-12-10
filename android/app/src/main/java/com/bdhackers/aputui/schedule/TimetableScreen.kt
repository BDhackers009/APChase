package com.bdhackers.aputui.schedule

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.bdhackers.aputui.banner.BreakBanner
import com.bdhackers.aputui.banner.BreakSignals
import com.bdhackers.aputui.banner.NO_CLASSES_TODAY
import com.bdhackers.aputui.banner.NO_CLASSES_TODAY_DETAIL
import com.bdhackers.aputui.banner.NO_CLASSES_WEEK
import com.bdhackers.aputui.banner.NO_CLASSES_WEEK_DETAIL
import com.bdhackers.aputui.banner.timetableBreakBanner
import com.bdhackers.aputui.engine.TimetableClass
import com.bdhackers.aputui.ui.theme.BoardBody
import com.bdhackers.aputui.ui.theme.BoardAction
import com.bdhackers.aputui.ui.theme.BoardActionVariant
import com.bdhackers.aputui.ui.theme.BoardEmpty
import com.bdhackers.aputui.ui.theme.BoardHeader
import com.bdhackers.aputui.ui.theme.BoardMono
import com.bdhackers.aputui.ui.theme.BoardNotice
import com.bdhackers.aputui.ui.theme.BoardPill
import com.bdhackers.aputui.ui.theme.BoardProgress
import com.bdhackers.aputui.ui.theme.BoardRow
import com.bdhackers.aputui.ui.theme.BoardScreen
import com.bdhackers.aputui.ui.theme.BoardSection
import com.bdhackers.aputui.ui.theme.BoardTone
import com.bdhackers.aputui.ui.theme.boardPalette
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

private val ApuZone = ZoneOffset.ofHours(8)
private val WeekLabelFormat = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
private val WeekShortFormat = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
private val TodayFormat = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimetableScreen(
    onHardRefresh: (() -> Unit)? = null,
    state: TimetableUiState,
    onRefresh: () -> Unit,
    onPreviousWeek: () -> Unit,
    onNextWeek: () -> Unit,
    onSelectDay: (String) -> Unit,
    onSelectViewMode: (TimetableViewMode) -> Unit = {},
    onOpenRoom: (String, String) -> Unit = { _, _ -> },
    onCloseRoom: () -> Unit = {},
    onExportCalendar: () -> Boolean = { false },
    now: OffsetDateTime = OffsetDateTime.now(ApuZone),
) {
    BackHandler(enabled = state.room != null, onBack = onCloseRoom)
    var exportFailed by remember(state.week, state.selectedDay, state.viewMode) { mutableStateOf(false) }

    PullToRefreshBox(
        isRefreshing = state.loading,
        onRefresh = onRefresh,
        modifier = Modifier.fillMaxSize(),
    ) {
    BoardScreen(modifier = Modifier.fillMaxSize()) {
        BoardHeader(
            title = if (state.room != null) {
                "Room ${state.room} · ${dayLabel(state.selectedDay)}"
            } else {
                "Timetable"
            },
            note = "Week of ${weekLabel(state.week)}",
            onHardRefresh = onHardRefresh,
        )

        if (state.loading) {
            BoardProgress(description = "Refreshing timetable")
        }

        if (state.stale || state.offline || state.error != null) {
            BoardNotice(
                message = when {
                    !state.hasSavedData -> state.error ?: "No saved timetable yet."
                    state.offline -> "Offline. Showing saved data."
                    state.stale -> "Showing saved data. Refresh to update."
                    else -> state.error ?: ""
                },
                detail = state.error,
                tone = if (state.offline || state.error != null) {
                    BoardTone.Alert
                } else {
                    BoardTone.Caution
                },
            )
        }

        val breakBanner = if (state.room == null) {
            timetableBreakBanner(
                now = now,
                signals = BreakSignals(
                    loading = state.loading,
                    dataStale = state.stale,
                    offline = state.offline,
                    error = state.error,
                    dataLoaded = state.hasSavedData,
                ),
                shownWeek = state.week,
                currentWeek = state.currentWeek,
                weekdayCodes = state.classes.map { it.weekday },
            )
        } else {
            BreakBanner.None
        }
        if (breakBanner != BreakBanner.None) {
            BoardNotice(
                message = if (breakBanner == BreakBanner.Week) NO_CLASSES_WEEK else NO_CLASSES_TODAY,
                detail = if (breakBanner == BreakBanner.Week) NO_CLASSES_WEEK_DETAIL
                else NO_CLASSES_TODAY_DETAIL,
                tone = BoardTone.Caution,
            )
        }

        if (state.room == null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                BoardAction(
                    label = "Previous week",
                    onClick = onPreviousWeek,
                    modifier = Modifier.weight(1f),
                )
                BoardAction(
                    label = "Next week",
                    onClick = onNextWeek,
                    modifier = Modifier.weight(1f),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                BoardAction(
                    label = "Day",
                    onClick = { onSelectViewMode(TimetableViewMode.Day) },
                    variant = BoardActionVariant.Filter,
                    selected = state.viewMode == TimetableViewMode.Day,
                )
                BoardAction(
                    label = "Week",
                    onClick = { onSelectViewMode(TimetableViewMode.Week) },
                    variant = BoardActionVariant.Filter,
                    selected = state.viewMode == TimetableViewMode.Week,
                )
            }
        }

        if (state.room == null && state.calendarExportable.isNotEmpty()) {
            if (state.hasSavedData && (state.stale || state.offline)) {
                BoardNotice(
                    message = "This file will use saved data, which may be out of date.",
                    tone = BoardTone.Caution,
                )
            }
            if (state.calendarSkippedCount > 0) {
                BoardNotice(
                    message = "Some classes here have no usable date or time and will be left out of the file.",
                    tone = BoardTone.Caution,
                )
            }
            if (exportFailed) {
                BoardNotice(
                    message = "Could not create the calendar file. Try again.",
                    tone = BoardTone.Alert,
                )
            }
            BoardAction(
                label = "Export calendar file",
                onClick = {
                    exportFailed = false
                    exportFailed = !onExportCalendar()
                },
                variant = BoardActionVariant.Quiet,
                enabled = !state.loading,
            )
        }

        if (state.room != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                state.days.forEach { day ->
                    DayChip(
                        day = day,
                        selectedDay = state.selectedDay,
                        onSelectDay = onSelectDay,
                    )
                }
            }
        } else if (state.viewMode == TimetableViewMode.Day) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                state.days.forEach { day ->
                    DayChip(
                        day = day,
                        selectedDay = state.selectedDay,
                        onSelectDay = onSelectDay,
                    )
                }
            }
        }

        if (state.room != null) {
            if (!state.roomIsCurrentWeek) {
                BoardPill(
                    text = "Campus data for week of ${weekShortLabel(state.currentWeek)}",
                    tone = BoardTone.Caution,
                )
            }

            BoardSection(
                index = "01",
                title = "Room schedule",
                trailing = dayLabel(state.selectedDay),
            )

            BoardAction(
                label = "Show all classes",
                onClick = onCloseRoom,
                variant = BoardActionVariant.Primary,
            )

            when {
                state.roomError != null -> {
                    BoardNotice(message = state.roomError, tone = BoardTone.Alert)
                }
                state.roomLoading || !state.campusLoaded -> {
                    BoardNotice(message = ROOM_LOADING)
                }
                state.roomRows.isEmpty() && state.roomHasClasses -> {
                    BoardEmpty(ROOM_TIMES_UNAVAILABLE)
                }
                state.roomRows.isEmpty() -> {
                    BoardEmpty(ROOM_EMPTY)
                }
                else -> {
                    LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f)) {
                        items(items = state.roomRows, key = { row -> row.key }) { row ->
                            when (row) {
                                is RoomRow.Class -> RoomClassRow(row)
                                is RoomRow.Free -> RoomFreeRow(row)
                            }
                        }
                    }
                }
            }
        } else if (state.viewMode == TimetableViewMode.Week) {
            if (!state.loading && state.weekGroups.isEmpty() && breakBanner != BreakBanner.Week) {
                BoardEmpty("No classes for the week of ${weekLabel(state.week)}.")
            }

            val todayWeekday = now.dayOfWeek.name.take(3)
            LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f)) {
                state.weekGroups.forEach { group ->
                    item(key = group.day) {
                        BoardSection(
                            title = weekDayFullLabel(group.day),
                            trailing = weekSectionTrailing(
                                groupDay = group.day,
                                todayWeekday = todayWeekday,
                                isCurrentWeek = state.week == state.currentWeek,
                                weekMonday = state.calendarWeekMonday,
                            ),
                        )
                    }
                    items(
                        items = group.classes,
                        key = { klass -> classKey(klass) },
                    ) { klass ->
                        ClassRow(klass = klass, onOpenRoom = onOpenRoom, showFooter = false)
                    }
                }
            }
        } else {
            BoardSection(
                index = "01",
                title = "Classes",
                trailing = "Today ${now.format(TodayFormat)}",
            )

            if (!state.loading && state.visibleClasses.isEmpty() && breakBanner != BreakBanner.Week) {
                BoardEmpty(dayEmptyCopy(state.selectedDay, now.dayOfWeek.name.take(3), state.week))
            }

            LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f)) {
                items(
                    items = state.visibleClasses,
                    key = { klass -> classKey(klass) },
                ) { klass ->
                    ClassRow(klass = klass, onOpenRoom = onOpenRoom)
                }
            }
        }
    }
    }
}

@Composable
private fun ClassRow(
    klass: TimetableClass,
    onOpenRoom: (String, String) -> Unit,
    showFooter: Boolean = true,
) {
    val palette = boardPalette()
    val room = klass.room.trim()
    val hasRoomChip = isSelectableRoom(room)
    BoardRow(
        leading = klass.time.ifBlank { "Time unavailable" },
        leadingStyle = BoardMono,
        leadingColor = palette.ink,
        value = klass.module.ifBlank { "Untitled class" },
        trailing = listOfNotNull(
            room.takeIf { it.isNotEmpty() && !hasRoomChip }?.let { "Room $it" },
            klass.loc.takeIf { it.isNotBlank() },
            klass.lecturer.takeIf { it.isNotBlank() }?.let { "Lecturer $it" },
        ).joinToString(separator = " · "),
        footerText = if (showFooter) {
            listOfNotNull(
                klass.date.takeIf { it.isNotBlank() },
                klass.weekday.takeIf { it.isNotBlank() },
            ).joinToString(separator = " · ").ifBlank { null }
        } else {
            null
        },
        actions = if (hasRoomChip) {
            {
                BoardAction(
                    label = "Room $room",
                    onClick = { onOpenRoom(room, klass.weekday) },
                    variant = BoardActionVariant.Quiet,
                    contentDescription = "Room $room schedule",
                )
            }
        } else {
            null
        },
    )
}

@Composable
private fun DayChip(day: String, selectedDay: String, onSelectDay: (String) -> Unit) {
    BoardAction(
        label = dayLabel(day),
        onClick = { onSelectDay(day) },
        variant = BoardActionVariant.Filter,
        selected = day == selectedDay,
    )
}

@Composable
private fun RoomClassRow(row: RoomRow.Class) {
    val palette = boardPalette()
    BoardRow(
        leading = row.time,
        leadingStyle = BoardMono,
        leadingColor = palette.ink,
        value = row.module,
        trailing = listOfNotNull(
            row.intakes.takeIf { it.isNotEmpty() }?.let { "Intakes " + it.joinToString(", ") },
            row.lecturers.takeIf { it.isNotEmpty() }?.let {
                (if (it.size == 1) "Lecturer " else "Lecturers ") + it.joinToString(", ")
            },
        ).joinToString(separator = " · ").ifBlank { null },
    )
}

@Composable
private fun RoomFreeRow(row: RoomRow.Free) {
    val palette = boardPalette()
    BoardRow(
        leading = row.time,
        leadingStyle = BoardMono,
        leadingColor = palette.ink,
        value = ROOM_GAP_LABEL,
        valueStyle = BoardBody,
        valueMuted = true,
    )
}

private fun classKey(klass: TimetableClass): String =
    listOf(klass.date, klass.time, klass.module, klass.room, klass.loc, klass.lecturer, klass.weekday)
        .joinToString("|")

private fun weekLabel(week: String): String =
    runCatching { LocalDate.parse(week).format(WeekLabelFormat) }.getOrDefault(week)

private fun weekShortLabel(week: String): String =
    runCatching { LocalDate.parse(week).format(WeekShortFormat) }.getOrDefault(week)

private fun weekSectionTrailing(
    groupDay: String,
    todayWeekday: String,
    isCurrentWeek: Boolean,
    weekMonday: LocalDate?,
): String? {
    if (groupDay.equals(todayWeekday, ignoreCase = true) && isCurrentWeek) return "Today"
    val monday = weekMonday ?: return null
    val offset = when (groupDay.trim().uppercase(Locale.ENGLISH)) {
        "MON" -> 0
        "TUE" -> 1
        "WED" -> 2
        "THU" -> 3
        "FRI" -> 4
        "SAT" -> 5
        "SUN" -> 6
        else -> return null
    }
    return monday.plusDays(offset.toLong()).format(WeekShortFormat)
}

private fun dayEmptyCopy(selectedDay: String, todayWeekday: String, week: String): String = when {
    selectedDay == ALL_DAYS -> "No classes for the week of " + weekLabel(week) + "."
    selectedDay.equals(todayWeekday, ignoreCase = true) -> "No classes today."
    else -> "No classes on " + weekDayFullLabel(selectedDay) + "."
}

private fun weekDayFullLabel(day: String): String =
    when (day.trim().uppercase(Locale.ENGLISH)) {
        "MON" -> "Monday"
        "TUE" -> "Tuesday"
        "WED" -> "Wednesday"
        "THU" -> "Thursday"
        "FRI" -> "Friday"
        "SAT" -> "Saturday"
        "SUN" -> "Sunday"
        else -> "Unknown day"
    }

private fun dayLabel(day: String): String =
    if (day == ALL_DAYS) {
        "All"
    } else {
        day.lowercase().replaceFirstChar { it.uppercase() }
    }
