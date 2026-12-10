package com.bdhackers.aputui.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.bdhackers.aputui.engine.Exam
import com.bdhackers.aputui.engine.TimetableClass
import com.bdhackers.aputui.schedule.ALL_DAYS
import com.bdhackers.aputui.ui.theme.BoardAction
import com.bdhackers.aputui.ui.theme.BoardActionVariant
import com.bdhackers.aputui.ui.theme.BoardBody
import com.bdhackers.aputui.ui.theme.BoardEmpty
import com.bdhackers.aputui.ui.theme.BoardHeader
import com.bdhackers.aputui.ui.theme.BoardLabel
import com.bdhackers.aputui.ui.theme.BoardMono
import com.bdhackers.aputui.ui.theme.BoardMonoValue
import com.bdhackers.aputui.ui.theme.BoardNotice
import com.bdhackers.aputui.ui.theme.BoardProgress
import com.bdhackers.aputui.ui.theme.BoardRule
import com.bdhackers.aputui.ui.theme.BoardRow
import com.bdhackers.aputui.ui.theme.BoardRule
import com.bdhackers.aputui.ui.theme.BoardScreen
import com.bdhackers.aputui.ui.theme.BoardSection
import com.bdhackers.aputui.ui.theme.BoardTone
import com.bdhackers.aputui.ui.theme.BoardValue
import com.bdhackers.aputui.ui.theme.boardPalette
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

private val ApuZone = ZoneOffset.ofHours(8)
private val DateFormat = DateTimeFormatter.ofPattern("d MMM, HH:mm", Locale.ENGLISH)
private val WeekLabelFormat = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)

@Composable
fun QuickLookupScreen(
    state: QuickLookupUiState,
    onQueryChange: (String) -> Unit,
    onLookup: () -> Unit,
    onSelectIntake: (String) -> Unit,
    onPreviousWeek: () -> Unit,
    onNextWeek: () -> Unit,
    onSelectDay: (String) -> Unit,
    onSection: (LookupSection) -> Unit,
    onReload: () -> Unit,
    onSaveIntake: () -> Unit,
    onUseIntake: (String) -> Unit,
    onRemoveIntake: (String) -> Unit,
    onClearSavedIntakes: () -> Unit,
    onClear: () -> Unit,
) {
    BoardScreen(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
    ) {
        BoardHeader(
            title = "Quick lookup",
            note = "Preview only - your profile is unchanged",
            actionLabel = "Done",
            onAction = onClear,
        )

        val identity = state.identity
        if (identity == null) {
            LookupForm(state, onQueryChange, onLookup, onUseIntake, onRemoveIntake, onClearSavedIntakes)
        } else {
            LookupResult(
                state = state,
                onSelectIntake = onSelectIntake,
                onPreviousWeek = onPreviousWeek,
                onNextWeek = onNextWeek,
                onSelectDay = onSelectDay,
                onSection = onSection,
                onReload = onReload,
                onSaveIntake = onSaveIntake,
                onUseIntake = onUseIntake,
            )
        }
    }
}

@Composable
private fun LookupForm(
    state: QuickLookupUiState,
    onQueryChange: (String) -> Unit,
    onLookup: () -> Unit,
    onUseIntake: (String) -> Unit,
    onRemoveIntake: (String) -> Unit,
    onClearSavedIntakes: () -> Unit,
) {
    val palette = boardPalette()
    Text(
        text = "Look up any student by TP number, or enter an intake code to see its exams.",
        style = BoardBody,
        color = palette.muted,
    )
    Column {
        Text(text = "TP number or intake code", style = BoardLabel, color = palette.muted)
        BasicTextField(
            value = state.query,
            onValueChange = onQueryChange,
            singleLine = true,
            keyboardOptions = KeyboardOptions(),
            cursorBrush = SolidColor(palette.signal),
            textStyle = BoardValue.copy(color = palette.ink),
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp)
                .semantics { contentDescription = "TP number or intake code" },
        )
        Row(
            modifier = Modifier.fillMaxWidth().height(1.dp).background(palette.rule),
        ) {}
    }
    state.error?.let { BoardNotice(message = it, tone = BoardTone.Alert) }
    if (state.resolving) {
        BoardProgress(description = "Looking up student")
        Text(text = "Looking up...", style = BoardBody, color = palette.muted)
    }
    BoardAction(
        label = "Look up",
        onClick = onLookup,
        variant = BoardActionVariant.Primary,
        enabled = state.query.isNotBlank() && !state.resolving,
        loading = state.resolving,
    )

    if (state.savedIntakes.isNotEmpty()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "Saved intakes (" + state.savedIntakes.size + ")",
                style = BoardLabel,
                color = palette.muted,
                modifier = Modifier.semantics { heading() },
            )
            BoardAction(
                label = "Clear",
                onClick = onClearSavedIntakes,
                variant = BoardActionVariant.Quiet,
            )
        }
        BoardRule()
        state.savedIntakes.forEach { entry ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                BoardAction(
                    label = entry.code + if (entry.group != null) " / " + entry.group else "",
                    onClick = { onUseIntake(entry.code) },
                    variant = BoardActionVariant.Filter,
                    selected = state.query.equals(entry.code, ignoreCase = true),
                    modifier = Modifier.weight(1f),
                )
                BoardAction(
                    label = "Remove",
                    onClick = { onRemoveIntake(entry.code) },
                    variant = BoardActionVariant.Quiet,
                )
            }
        }
    }
}

@Composable
private fun LookupResult(
    state: QuickLookupUiState,
    onSelectIntake: (String) -> Unit,
    onPreviousWeek: () -> Unit,
    onNextWeek: () -> Unit,
    onSelectDay: (String) -> Unit,
    onSection: (LookupSection) -> Unit,
    onReload: () -> Unit,
    onSaveIntake: () -> Unit,
    onUseIntake: (String) -> Unit,
) {
    val identity = requireNotNull(state.identity)
    BoardSection(title = "Looking up", trailing = "preview")
    BoardRow(leading = "Identity", value = identity.tp ?: "Intake code", mono = true)
    BoardRow(leading = "Intake", value = identity.intake, mono = true)
    BoardRow(leading = "Group", value = identity.group.ifBlank { "Not available" }, mono = true)

    if (identity.group.isBlank()) {
        BoardNotice(
            message = "Group is unknown for this intake.",
            detail = "Classes and exams are matched by intake code only.",
            tone = BoardTone.Caution,
        )
    }

    if (!state.loadingData && state.classes.isEmpty() && state.suggestions.isNotEmpty()) {
        Text(
            text = "Did you mean one of these intake codes?",
            style = BoardLabel,
            color = boardPalette().muted,
            modifier = Modifier.semantics { heading() },
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            state.suggestions.forEach { suggestion ->
                BoardAction(
                    label = suggestion,
                    onClick = { onUseIntake(suggestion) },
                    variant = BoardActionVariant.Filter,
                )
            }
        }
    }

    if (state.availableIntakes.size > 1) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            state.availableIntakes.forEach { intake ->
                BoardAction(
                    label = intake,
                    onClick = { onSelectIntake(intake) },
                    variant = BoardActionVariant.Filter,
                    selected = intake == identity.intake,
                )
            }
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        BoardAction(
            label = "Reload",
            onClick = onReload,
            variant = BoardActionVariant.Quiet,
            modifier = Modifier.weight(1f),
        )
        BoardAction(
            label = if (state.savedIntakes.any { it.code.equals(identity.intake, ignoreCase = true) }) "Saved" else "Save intake",
            onClick = onSaveIntake,
            variant = BoardActionVariant.Quiet,
            enabled = state.savedIntakes.none { it.code.equals(identity.intake, ignoreCase = true) },
            modifier = Modifier.weight(1f),
        )
    }

    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        LookupSection.entries.forEach { section ->
            BoardAction(
                label = section.name,
                onClick = { onSection(section) },
                variant = BoardActionVariant.Filter,
                selected = section == state.section,
            )
        }
    }

    if (state.loadingData) {
        BoardProgress(description = "Loading lookup data")
        Text(text = "Loading...", style = BoardBody, color = boardPalette().muted)
    }
    state.dataError?.let { BoardNotice(message = it, tone = BoardTone.Alert) }

    when (state.section) {
        LookupSection.Timetable -> TimetableResult(state, onPreviousWeek, onNextWeek, onSelectDay)
        LookupSection.Exams -> ExamsResult(state)
    }
}

@Composable
private fun TimetableResult(
    state: QuickLookupUiState,
    onPreviousWeek: () -> Unit,
    onNextWeek: () -> Unit,
    onSelectDay: (String) -> Unit,
) {
    BoardSection(title = "Timetable", trailing = weekLabel(state.week))
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        BoardAction(label = "Previous", onClick = onPreviousWeek, variant = BoardActionVariant.Quiet)
        BoardAction(label = "Next", onClick = onNextWeek, variant = BoardActionVariant.Quiet)
    }
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        state.days.forEach { day ->
            BoardAction(
                label = if (day == ALL_DAYS) "All" else day,
                onClick = { onSelectDay(day) },
                variant = BoardActionVariant.Filter,
                selected = day == state.selectedDay,
            )
        }
    }
    if (state.visibleClasses.isEmpty()) {
        BoardEmpty("No classes for this week.")
    } else {
        state.visibleClasses.forEach { classEvent -> ClassRow(classEvent) }
    }
}

@Composable
private fun ClassRow(classEvent: TimetableClass) {
    val palette = boardPalette()
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = classEvent.time.ifBlank { "--:--" },
            style = BoardMonoValue,
            color = palette.signal,
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(text = classEvent.module, style = BoardValue, color = palette.ink)
            Text(text = "Room " + classEvent.room, style = BoardBody, color = palette.muted)
            if (classEvent.lecturer.isNotBlank()) {
                Text(text = classEvent.lecturer, style = BoardLabel, color = palette.muted)
            }
        }
    }
    BoardRule()
}

@Composable
private fun ExamsResult(state: QuickLookupUiState) {
    var filter by remember { mutableStateOf(LookupExamFilter.All) }
    BoardSection(title = "Exams", trailing = (state.upcomingExams.size + state.pastExams.size + state.unknownExams.size).toString())
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        LookupExamFilter.entries.forEach { option ->
            BoardAction(
                label = option.label,
                onClick = { filter = option },
                variant = BoardActionVariant.Filter,
                selected = filter == option,
            )
        }
    }
    val exams = when (filter) {
        LookupExamFilter.All -> state.upcomingExams + state.pastExams + state.unknownExams
        LookupExamFilter.Upcoming -> state.upcomingExams
        LookupExamFilter.Past -> state.pastExams
        LookupExamFilter.Unknown -> state.unknownExams
    }
    if (exams.isEmpty()) {
        val anyExams = state.upcomingExams.isNotEmpty() ||
            state.pastExams.isNotEmpty() ||
            state.unknownExams.isNotEmpty()
        BoardEmpty(
            if (anyExams) "No exams in this group." else "No exams published for this intake.",
        )
    } else {
        exams.forEach { exam -> ExamRow(exam) }
    }
}

@Composable
private fun ExamRow(exam: Exam) {
    val palette = boardPalette()
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Text(text = exam.module.orEmpty(), style = BoardMono, color = palette.signal)
        Text(text = exam.subject.orEmpty(), style = BoardValue, color = palette.ink)
        Text(text = examDate(exam), style = BoardBody, color = palette.muted)
        exam.venue?.takeIf { it.isNotBlank() }?.let { venue ->
            Text(text = "Venue " + venue, style = BoardLabel, color = palette.muted)
        }
    }
    BoardRule()
}

private enum class LookupExamFilter(val label: String) {
    All("All"), Upcoming("Upcoming"), Past("Past"), Unknown("Unknown"),
}

private fun weekLabel(week: String): String? =
    week.takeIf { it.isNotBlank() }?.let { value ->
        runCatching { LocalDate.parse(value).format(WeekLabelFormat) }
            .getOrNull()
            ?.let { "Week of " + it }
    }

private fun examDate(exam: Exam): String {
    val start = exam.since?.let { value ->
        runCatching { OffsetDateTime.parse(value).withOffsetSameInstant(ApuZone) }.getOrNull()
    } ?: return "Date unavailable"
    return start.format(DateFormat)
}
