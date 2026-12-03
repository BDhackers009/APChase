package com.bdhackers.aputui.rooms

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.bdhackers.aputui.engine.RoomAvailability
import com.bdhackers.aputui.ui.theme.BoardAction
import com.bdhackers.aputui.ui.theme.BoardActionVariant
import com.bdhackers.aputui.ui.theme.BoardEmpty
import com.bdhackers.aputui.ui.theme.BoardHeader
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

private val Days = listOf(
    "mon" to "Mon",
    "tue" to "Tue",
    "wed" to "Wed",
    "thu" to "Thu",
    "fri" to "Fri",
    "sat" to "Sat",
    "sun" to "Sun",
)

private val Blocks = listOf(
    "all" to "All",
    "block_a" to "Block A",
    "block_b" to "Block B",
    "block_c" to "Block C",
    "block_d" to "Block D",
    "block_e" to "Block E",
    "spine" to "Spine",
    "auditorium" to "Auditorium",
    "labs" to "Labs",
)

private val Durations = listOf(
    "all" to "Any length",
    "min_1_hour" to "1 hour+",
    "min_2_hours" to "2 hours+",
    "min_3_hours" to "3 hours+",
    "rest_of_day" to "Rest of day",
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RoomsScreen(
    onHardRefresh: (() -> Unit)? = null,
    state: RoomsUiState,
    onDayChange: (String) -> Unit,
    onBlockChange: (String) -> Unit,
    onDurationChange: (String) -> Unit,
    onQueryChange: (String) -> Unit,
    onSelectRoom: (RoomAvailability) -> Unit,
    onClearSelection: () -> Unit,
    onRefresh: () -> Unit,
) {
    PullToRefreshBox(
        isRefreshing = state.loading,
        onRefresh = onRefresh,
        modifier = Modifier.fillMaxSize(),
    ) {
    val palette = boardPalette()
    val selected = state.selectedRoom
    LazyColumn(modifier = Modifier.fillMaxSize().background(palette.paper)) {
        if (selected == null) {
        item(key = "top") {
            BoardScreen {
                BoardHeader(
                    title = "Rooms",
                    note = "Campus availability · ${Days.firstOrNull { it.first == state.day }?.second ?: state.day}",
            onHardRefresh = onHardRefresh,
                )
                if (state.loading) {
                    BoardProgress(description = "Refreshing rooms")
                }
                if (state.stale) {
                    BoardNotice(
                        message = if (state.offline) {
                            "Offline. Showing saved data."
                        } else {
                            "Showing saved data. Refresh to update."
                        },
                        detail = state.error,
                        tone = if (state.offline) BoardTone.Alert else BoardTone.Caution,
                    )
                } else if (state.error != null) {
                    BoardNotice(message = requireNotNull(state.error), tone = BoardTone.Alert)
                }
                state.cacheError?.let { cacheError ->
                    BoardNotice(
                        message = "Campus data could not be refreshed.",
                        detail = cacheError,
                        tone = BoardTone.Caution,
                    )
                }
                if (state.loading && state.rooms.isEmpty()) {
                    BoardEmpty(message = "Loading rooms...")
                }
                BoardSection(title = "Day")
                FilterRow(Days, state.day, onDayChange)
                BoardSection(title = "Block")
                FilterRow(Blocks, state.block, onBlockChange)
                BoardSection(title = "Duration")
                FilterRow(Durations, state.duration, onDurationChange)
                OutlinedTextField(
                    value = state.query,
                    onValueChange = onQueryChange,
                    label = { Text("Search rooms") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        }

        if (selected != null) {
            item(key = "detail") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                ) {
                    RoomDetail(room = selected, onBack = onClearSelection)
                }
            }
        } else if (state.rooms.isEmpty()) {
            item(key = "empty") {
                Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
                    BoardEmpty(message = "No rooms match these filters.")
                }
            }
        } else {
            items(items = state.rooms, key = { it.room }) { room ->
                Column(modifier = Modifier.fillMaxWidth()) {
                    RoomRow(room = room, onSelect = onSelectRoom)
                    BoardRule()
                }
            }
        }
    }
    }
}

@Composable
private fun FilterRow(
    options: List<Pair<String, String>>,
    selected: String,
    onSelect: (String) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        options.forEach { (value, label) ->
            BoardAction(
                label = label,
                onClick = { onSelect(value) },
                variant = BoardActionVariant.Filter,
                selected = value == selected,
            )
        }
    }
}

@Composable
private fun RoomRow(room: RoomAvailability, onSelect: (RoomAvailability) -> Unit) {
    val palette = boardPalette()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button) { onSelect(room) }
            .padding(horizontal = 20.dp, vertical = 8.dp)
            .semantics { contentDescription = "Room ${room.room}" },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = room.room,
            style = BoardValue,
            color = palette.ink,
            modifier = Modifier.weight(1f),
        )
        BoardPill(text = room.statusLabel(), tone = room.statusTone())
    }
}

@Composable
private fun RoomDetail(room: RoomAvailability, onBack: () -> Unit) {
    BoardHeader(
        title = room.room,
        note = "Room detail",
        actionLabel = "Back",
        onAction = onBack,
    )
    BoardPill(text = room.statusLabel(), tone = room.statusTone())
    if (room.status == "unknown") {
        BoardNotice(
            message = "Unknown occupancy. Schedule times could not be validated.",
            detail = "Do not assume gaps are free.",
            tone = BoardTone.Neutral,
        )
    } else {
        BoardRow(leading = "Until", value = room.untilMin?.let(::formatMinute) ?: "Unknown")
        BoardRow(
            leading = "Duration",
            value = room.durationMinutes?.let(::formatDuration) ?: "Unknown",
        )
        BoardRow(
            leading = "Class",
            value = room.currentModule?.takeIf { it.isNotBlank() } ?: "Not available",
        )
        BoardRow(
            leading = "Lecturer",
            value = room.lecturer?.takeIf { it.isNotBlank() } ?: "Not available",
        )
    }
    BoardSection(title = "Timeline", trailing = "${room.classes.size} classes")
    if (room.classes.isEmpty()) {
        BoardEmpty(message = "No validated class intervals are available.")
    } else {
        room.classes.forEach { classEvent ->
            BoardRow(
                leading = "${formatMinute(classEvent.startMin)} - ${formatMinute(classEvent.endMin)}",
                value = classEvent.module,
                trailing = classEvent.lecturer,
                mono = true,
            )
        }
    }
}

private fun RoomAvailability.statusLabel(): String = when (status) {
    "vacant_all_day" -> "Free all day"
    "vacant_now" -> "Free now"
    "occupied_now" -> "Occupied"
    else -> "Unknown"
}

private fun RoomAvailability.statusTone(): BoardTone = when (status) {
    "vacant_all_day", "vacant_now" -> BoardTone.Signal
    "occupied_now" -> BoardTone.Alert
    else -> BoardTone.Neutral
}

private fun formatMinute(minute: UInt): String {
    val total = minute.toInt()
    return "%02d:%02d".format(total / 60, total % 60)
}

private fun formatDuration(minutes: UInt): String {
    val total = minutes.toInt()
    val hours = total / 60
    val remainder = total % 60
    return if (hours > 0) "${hours}h ${remainder}m" else "${remainder}m"
}
