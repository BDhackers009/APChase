package com.bdhackers.aputui.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.bdhackers.aputui.ui.theme.BoardAction
import com.bdhackers.aputui.ui.theme.BoardActionVariant
import com.bdhackers.aputui.ui.theme.BoardEmpty
import com.bdhackers.aputui.ui.theme.BoardHeader
import com.bdhackers.aputui.ui.theme.BoardNotice
import com.bdhackers.aputui.ui.theme.BoardRow
import com.bdhackers.aputui.ui.theme.BoardRule
import com.bdhackers.aputui.ui.theme.BoardScreen
import com.bdhackers.aputui.ui.theme.BoardSection
import com.bdhackers.aputui.ui.theme.BoardTone
import com.bdhackers.aputui.ui.theme.BoardValue
import com.bdhackers.aputui.ui.theme.boardPalette

@Composable
fun ProfileScreen(
    state: ProfileUiState,
    onLookupIntake: (String) -> Unit,
    onQuickLookup: () -> Unit,
    onSwitchStudent: () -> Unit,
    onRetry: () -> Unit,
    onDialEmergency: (String) -> Boolean = { false },
) {
    val palette = boardPalette()
    var confirmingSwitch by remember { mutableStateOf(false) }
    var dialFailed by remember { mutableStateOf(false) }
    LazyColumn(modifier = Modifier.fillMaxSize().background(palette.paper)) {
        item(key = "top") {
            BoardScreen {
                BoardHeader(title = "Profile", note = "Saved on this device")
                when {
                    state.isLoading -> BoardEmpty(message = "Loading your profile...")
                    state.loadError != null -> {
                        BoardNotice(message = requireNotNull(state.loadError), tone = BoardTone.Alert)
                        BoardAction(label = "Retry", onClick = onRetry)
                    }
                }
                BoardSection(title = "Identity")
                BoardRow(leading = "TP", value = state.tp.ifBlank { "Not set" })
                BoardRow(leading = "Intake", value = state.intake.ifBlank { "Not set" })
                BoardRow(leading = "Group", value = state.group.ifBlank { "Not set" })
                BoardAction(
                    label = "Look up a student",
                    onClick = onQuickLookup,
                    modifier = if (confirmingSwitch) Modifier else Modifier.fillMaxWidth(),
                    variant = if (confirmingSwitch) BoardActionVariant.Quiet else BoardActionVariant.Primary,
                )
                if (confirmingSwitch) {
                    BoardNotice(
                        message = SWITCH_EXPLANATION,
                        tone = BoardTone.Caution,
                    )
                    BoardAction(
                        label = "Switch student",
                        onClick = {
                            confirmingSwitch = false
                            onSwitchStudent()
                        },
                        variant = BoardActionVariant.Primary,
                    )
                    BoardAction(
                        label = "Cancel",
                        onClick = { confirmingSwitch = false },
                    )
                } else {
                    BoardAction(label = "Switch student", onClick = { confirmingSwitch = true })
                }
                state.syncError?.let { error ->
                    BoardNotice(message = error, tone = BoardTone.Alert)
                }
                BoardSection(title = "Emergency Hotline")
                if (dialFailed) {
                    BoardNotice(message = "Could not open the dialer. Try again.", tone = BoardTone.Alert)
                }
                EmergencyHotline.entries.forEach { entry ->
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clickable(role = Role.Button) {
                                dialFailed = false
                                dialFailed = !onDialEmergency(entry.displayNumber)
                            }
                            .semantics { contentDescription = "Call " + entry.label + " " + entry.displayNumber },
                    ) {
                        BoardRow(leading = entry.label, value = entry.displayNumber, footerText = entry.hours)
                    }
                }
                BoardSection(title = "Available intakes", trailing = "${state.availableIntakes.size}")
            }
        }
        if (state.availableIntakes.isEmpty()) {
            item(key = "no-intakes") {
                Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
                    BoardEmpty(message = "No intakes available for this TP.")
                }
            }
        } else {
            items(items = state.availableIntakes, key = { it }) { intake ->
                Column(modifier = Modifier.fillMaxWidth()) {
                    IntakeRow(intake = intake, onLookup = onLookupIntake)
                    BoardRule()
                }
            }
        }
    }
}

private const val SWITCH_EXPLANATION =
    "Switching clears your saved TP, intake and group, the APU sign-in and the saved attendance on this device."

@Composable
private fun IntakeRow(intake: String, onLookup: (String) -> Unit) {
    val palette = boardPalette()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .padding(horizontal = 20.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = intake,
            style = BoardValue,
            color = palette.ink,
            modifier = Modifier.weight(1f),
        )
        BoardAction(label = "View", onClick = { onLookup(intake) })
    }
}
