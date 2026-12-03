package com.bdhackers.aputui.schedule

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.bdhackers.aputui.engine.TimetableClass
import com.bdhackers.aputui.ui.theme.BoardBody
import com.bdhackers.aputui.ui.theme.BoardAction
import com.bdhackers.aputui.ui.theme.BoardActionVariant
import com.bdhackers.aputui.ui.theme.BoardEmpty
import com.bdhackers.aputui.ui.theme.BoardHeader
import com.bdhackers.aputui.ui.theme.BoardNotice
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
    now: OffsetDateTime = OffsetDateTime.now(ApuZone),
) {
    PullToRefreshBox(
        isRefreshing = state.loading,
        onRefresh = onRefresh,
        modifier = Modifier.fillMaxSize(),
    ) {
    BoardScreen(modifier = Modifier.fillMaxSize()) {
        BoardHeader(
            title = "Timetable",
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
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            state.days.forEach { day ->
                BoardAction(
                    label = dayLabel(day),
                    onClick = { onSelectDay(day) },
                    variant = BoardActionVariant.Filter,
                    selected = day == state.selectedDay,
                )
            }
        }

        BoardSection(
            index = "01",
            title = "Classes",
            trailing = "Today ${now.format(TodayFormat)}",
        )

        if (!state.loading && state.visibleClasses.isEmpty()) {
            BoardEmpty("No classes for the week of ${weekLabel(state.week)}.")
        }

        LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f)) {
            items(
                items = state.visibleClasses,
                key = { klass -> classKey(klass) },
            ) { klass ->
                ClassRow(klass = klass)
            }
        }
    }
    }
}

@Composable
private fun ClassRow(klass: TimetableClass) {
    val palette = boardPalette()
    Column(modifier = Modifier.fillMaxWidth()) {
        BoardRow(
            leading = klass.time.ifBlank { "Time unavailable" },
            value = klass.module.ifBlank { "Untitled class" },
            trailing = listOfNotNull(
                "Room ${klass.room}",
                klass.loc.takeIf { it.isNotBlank() },
                klass.lecturer.takeIf { it.isNotBlank() }?.let { "Lecturer $it" },
            ).joinToString(separator = " · "),
        )
        Text(
            text = listOfNotNull(
                klass.date.takeIf { it.isNotBlank() },
                klass.weekday.takeIf { it.isNotBlank() },
            ).joinToString(separator = " · "),
            style = BoardBody,
            color = palette.muted,
            modifier = Modifier.padding(start = 76.dp, bottom = 8.dp),
        )
    }
}

private fun classKey(klass: TimetableClass): String =
    listOf(klass.weekday, klass.date, klass.time, klass.module, klass.room).joinToString("|")

private fun weekLabel(week: String): String =
    runCatching { LocalDate.parse(week).format(WeekLabelFormat) }.getOrDefault(week)

private fun dayLabel(day: String): String =
    if (day == ALL_DAYS) {
        "All"
    } else {
        day.lowercase().replaceFirstChar { it.uppercase() }
    }
