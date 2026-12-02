package com.bdhackers.aputui.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.bdhackers.aputui.data.ApuRepository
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
import java.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class ProfileQuickLookupUiState(
    val isLoading: Boolean = true,
    val savedIntake: String = "",
    val savedGroup: String = "",
    val activeIntake: String? = null,
    val activeGroup: String? = null,
    val error: String? = null,
) {
    val isActive: Boolean get() = activeIntake != null
    val intake: String get() = activeIntake ?: savedIntake
    val group: String get() = activeGroup ?: savedGroup
}

/**
 * A preview identity lives here so looking at another intake never touches the
 * saved config: there is no verified mapping from a historical intake to a group.
 */
class ProfileQuickLookupViewModel(
    private val repository: ApuRepository,
    clock: Clock = Clock.systemUTC(),
    private val workDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {
    private val _state = MutableStateFlow(ProfileQuickLookupUiState())
    val state: StateFlow<ProfileQuickLookupUiState> = _state.asStateFlow()

    init {
        load()
    }

    fun load() {
        viewModelScope.launch {
            _state.update { it.copy(isLoading = true, error = null) }
            val result = withContext(workDispatcher) { capture { repository.loadConfig() } }
            val config = result.getOrNull()
            if (config == null) {
                _state.update {
                    it.copy(isLoading = false, error = "Couldn't load your profile. Try again.")
                }
                return@launch
            }
            _state.update {
                it.copy(
                    isLoading = false,
                    savedIntake = config.intake,
                    savedGroup = config.group,
                    activeIntake = null,
                    activeGroup = null,
                )
            }
        }
    }

    fun startLookup(intake: String) {
        val value = intake.trim()
        if (value.isEmpty()) return
        _state.update { it.copy(activeIntake = value, activeGroup = it.savedGroup) }
    }

    fun returnToProfile() {
        _state.update { it.copy(activeIntake = null, activeGroup = null) }
    }

    companion object {
        fun factory(repository: ApuRepository): ViewModelProvider.Factory = viewModelFactory {
            initializer { ProfileQuickLookupViewModel(repository) }
        }

        private suspend fun <T> capture(block: suspend () -> T): Result<T> =
            try {
                Result.success(block())
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (failure: Exception) {
                Result.failure(failure)
            }
    }
}

@Composable
fun ProfileScreen(
    state: ProfileUiState,
    lookupState: ProfileQuickLookupUiState,
    onLookupIntake: (String) -> Unit,
    onQuickLookup: () -> Unit,
    onReturnToProfile: () -> Unit,
    onRetry: () -> Unit,
) {
    val palette = boardPalette()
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
                    variant = BoardActionVariant.Primary,
                )
                if (lookupState.isActive) {
                    BoardSection(title = "Quick lookup", trailing = "preview")
                    BoardRow(
                        leading = "Viewing",
                        value = lookupState.intake,
                        trailing = "Group ${lookupState.group}",
                    )
                    BoardNotice(
                        message = "Historical intake group behavior is unverified.",
                        detail = "The group shown is your saved group. It may not match this intake. Your saved profile is unchanged.",
                        tone = BoardTone.Caution,
                    )
                    BoardAction(
                        label = "Return to profile",
                        onClick = onReturnToProfile,
                        variant = BoardActionVariant.Primary,
                    )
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
