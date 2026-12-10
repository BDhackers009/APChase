package com.bdhackers.aputui.exams

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.bdhackers.aputui.engine.Exam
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
import java.time.Duration
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

private val ApuZone: ZoneOffset = ZoneOffset.ofHours(8)
private val ScheduleFormat = DateTimeFormatter.ofPattern("d MMM, HH:mm", Locale.ENGLISH)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExamsScreen(
    onHardRefresh: (() -> Unit)? = null,
    state: ExamsUiState,
    onRefresh: () -> Unit,
    onFilterSelected: (ExamGroupFilter) -> Unit,
    now: OffsetDateTime = OffsetDateTime.now(ApuZone),
) {
    PullToRefreshBox(
        isRefreshing = state.loading,
        onRefresh = onRefresh,
        modifier = Modifier.fillMaxSize(),
    ) {
    BoardScreen(modifier = Modifier.fillMaxSize()) {
        BoardHeader(
            title = "Exams",
            note = freshnessNote(state, now),
            onHardRefresh = onHardRefresh,
        )

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ExamGroupFilter.entries.forEach { filter ->
                BoardAction(
                    label = filter.label,
                    onClick = { onFilterSelected(filter) },
                    variant = BoardActionVariant.Filter,
                    selected = filter == state.filter,
                )
            }
        }

        if (state.loading) {
            BoardProgress(description = "Refreshing exams")
        }

        if (state.stale || state.offline || state.error != null) {
            BoardNotice(
                message = when {
                    state.offline && state.hasSavedData -> "Offline. Showing saved data."
                    state.error != null -> state.error
                    state.hasSavedData -> "Showing saved data. Refresh to update."
                    else -> "Couldn't refresh exams."
                },
                detail = state.error,
                tone = if (state.offline || state.error != null) BoardTone.Alert else BoardTone.Caution,
            )
        }

        val allGroupsEmpty = state.upcoming.isEmpty() && state.past.isEmpty() && state.unknownDate.isEmpty()
        val collapseAllEmpty = allGroupsEmpty && state.filter == ExamGroupFilter.All && !state.loading

        LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f)) {
            if (collapseAllEmpty) {
                item(key = "empty-all") { BoardEmpty("No exams found.") }
            }

            if (state.upcoming.isNotEmpty()) {
                item(key = "exam-checklist") { ExamChecklistCard() }
            }

            if (!collapseAllEmpty && state.shows(ExamGroupFilter.Upcoming)) {
                item(key = "section-upcoming") {
                    BoardSection(
                        index = "01",
                        title = "Upcoming",
                        trailing = state.upcoming.size.takeIf { it > 0 }?.toString(),
                    )
                }
                if (state.upcoming.isEmpty()) {
                    item(key = "empty-upcoming") { BoardEmpty("No upcoming exams.") }
                } else {
                    itemsIndexed(state.upcoming, key = { _, exam -> examKey("upcoming", exam) }) { _, exam ->
                        ExamDetail(exam)
                    }
                }
            }

            if (!collapseAllEmpty && state.shows(ExamGroupFilter.Past)) {
                item(key = "section-past") {
                    BoardSection(
                        index = "02",
                        title = "Past",
                        trailing = state.past.size.takeIf { it > 0 }?.toString(),
                    )
                }
                if (state.past.isEmpty()) {
                    item(key = "empty-past") { BoardEmpty("No past exams.") }
                } else {
                    itemsIndexed(state.past, key = { _, exam -> examKey("past", exam) }) { _, exam ->
                        ExamDetail(exam)
                    }
                }
            }

            if (!collapseAllEmpty && state.shows(ExamGroupFilter.Unknown)) {
                item(key = "section-unknown") {
                    BoardSection(
                        index = "03",
                        title = "Unknown dates",
                        trailing = state.unknownDateCount.takeIf { it > 0 }?.toString(),
                    )
                }
                if (state.unknownDate.isEmpty()) {
                    item(key = "empty-unknown") { BoardEmpty("No exams with unknown dates.") }
                } else {
                    item(key = "unknown-count") { UnknownCount(state.unknownDateCount) }
                    itemsIndexed(state.unknownDate, key = { _, exam -> examKey("unknown", exam) }) { _, exam ->
                        ExamDetail(exam)
                    }
                }
            }
        }
    }
    }
}

@Composable
private fun ExamDetail(exam: Exam) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .semantics { contentDescription = "Exam detail " + (exam.module ?: "unknown") },
    ) {
        BoardRow(
            leading = "When",
            value = dateLabel(exam.since),
            trailing = exam.until?.let { "Until " + dateLabel(it) },
            mono = true,
        )
        BoardRow(leading = "Module", value = exam.module ?: "Not provided", mono = true)
        BoardRow(leading = "Subject", value = exam.subject ?: "Not provided")
        BoardRow(leading = "Venue", value = exam.venue ?: "Not provided", mono = true)
        if (exam.until == null) {
            exam.endDate?.let { BoardRow(leading = "Ends", value = dateLabel(it), mono = true) }
        }
        exam.resultDate?.let { BoardRow(leading = "Result", value = dateLabel(it), mono = true) }
    }
}

@Composable
private fun UnknownCount(count: Int) {
    Text(
        text = if (count == 1) {
            "1 exam has an unknown date."
        } else {
            count.toString() + " exams have unknown dates."
        },
        style = BoardBody,
        color = boardPalette().muted,
    )
}

private fun examKey(group: String, exam: Exam): String =
    listOf(group, exam.module, exam.since, exam.subject).joinToString("|")

private fun ExamsUiState.shows(group: ExamGroupFilter): Boolean =
    filter == ExamGroupFilter.All || filter == group

private fun freshnessNote(state: ExamsUiState, now: OffsetDateTime): String {
    val refreshed = state.refreshedAt?.let { parseTimestamp(it) } ?: return "No exam data yet"
    val prefix = if (state.fromCache) "Saved" else "Updated"
    val minutes = Duration.between(refreshed, now).toMinutes().coerceAtLeast(0)
    return when {
        minutes < 1 -> "$prefix just now"
        minutes < 60 -> "$prefix $minutes min ago"
        minutes < 24 * 60 -> {
            val hours = minutes / 60
            "$prefix $hours ${if (hours == 1L) "hr" else "hrs"} ago"
        }
        else -> {
            val days = minutes / (24 * 60)
            "$prefix $days ${if (days == 1L) "day" else "days"} ago"
        }
    }
}

private fun dateLabel(value: String?): String =
    value?.let { parseTimestamp(it)?.format(ScheduleFormat) ?: "Date unavailable" } ?: "Date not set"

private fun parseTimestamp(value: String): OffsetDateTime? =
    runCatching { OffsetDateTime.parse(value) }.getOrNull()
