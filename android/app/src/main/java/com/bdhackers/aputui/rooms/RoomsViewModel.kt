package com.bdhackers.aputui.rooms

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.bdhackers.aputui.data.ApuRepository
import com.bdhackers.aputui.engine.CampusSnapshot
import com.bdhackers.aputui.engine.EngineException
import com.bdhackers.aputui.engine.RoomAvailability
import java.time.Clock
import java.time.ZoneOffset
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class RoomsUiState(
    val loading: Boolean = true,
    val rooms: List<RoomAvailability> = emptyList(),
    val selectedRoom: RoomAvailability? = null,
    val day: String = "mon",
    val block: String = "all",
    val duration: String = "all",
    val query: String = "",
    val fromCache: Boolean = false,
    val stale: Boolean = true,
    val offline: Boolean = false,
    val error: String? = null,
    val cacheError: String? = null,
    val lastModified: String? = null,
)

class RoomsViewModel(
    private val repository: ApuRepository,
    private val clock: Clock = Clock.systemUTC(),
    private val workDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {
    private val _state = MutableStateFlow(RoomsUiState(day = today()))
    val state: StateFlow<RoomsUiState> = _state.asStateFlow()
    private var loadJob: Job? = null
    private var filterJob: Job? = null
    private var campus: CampusSnapshot? = null

    init {
        load(forceRefresh = false)
    }

    fun refresh() {
        if (loadJob?.isActive == true) return
        load(forceRefresh = false)
    }

    fun onDayChange(value: String) = changeFilters { copy(day = value) }

    fun onBlockChange(value: String) = changeFilters { copy(block = value) }

    fun onDurationChange(value: String) = changeFilters { copy(duration = value) }

    fun onQueryChange(value: String) = changeFilters { copy(query = value) }

    fun selectRoom(room: RoomAvailability) {
        _state.update { it.copy(selectedRoom = room) }
    }

    fun clearSelection() {
        _state.update { it.copy(selectedRoom = null) }
    }

    private fun changeFilters(update: RoomsUiState.() -> RoomsUiState) {
        _state.update(update)
        filterJob?.cancel()
        filterJob = viewModelScope.launch { refreshRoomList() }
    }

    fun hardRefresh() = load(forceRefresh = true)

    /** Drops the previous student's rooms and the campus snapshot they came from. */
    fun reset() {
        loadJob?.cancel()
        filterJob?.cancel()
        campus = null
        _state.value = RoomsUiState(day = today(), loading = false)
    }

    private fun load(forceRefresh: Boolean) {
        loadJob = viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null, offline = false) }
            val cachedResult = withContext(workDispatcher) {
                capture { repository.campusSchedule(forceRefresh) }
            }
            val cached = cachedResult.getOrNull()
            if (cached == null) {
                applyFailure(cachedResult.exceptionOrNull(), hasCachedData = campus != null)
                return@launch
            }
            applySnapshot(cached)
            refreshRoomList()

            if (!forceRefresh) {
                val freshResult = withContext(workDispatcher) {
                    capture { repository.campusSchedule(forceRefresh = true) }
                }
                val fresh = freshResult.getOrNull()
                if (fresh == null) {
                    applyFailure(freshResult.exceptionOrNull(), hasCachedData = true)
                } else {
                    applySnapshot(fresh)
                    refreshRoomList()
                }
            }
            _state.update { it.copy(loading = false) }
        }
    }

    private fun applySnapshot(snapshot: CampusSnapshot) {
        campus = snapshot
        _state.update {
            it.copy(
                fromCache = snapshot.fromCache,
                stale = snapshot.fromCache || snapshot.cacheError != null,
                cacheError = snapshot.cacheError,
                lastModified = snapshot.lastModified,
            )
        }
    }

    private fun applyFailure(failure: Throwable?, hasCachedData: Boolean) {
        val parseFailure = failure is EngineException && failure.code() == "parse"
        val networkFailure = failure != null && !parseFailure
        _state.update {
            it.copy(
                loading = false,
                stale = true,
                offline = networkFailure,
                error = if (hasCachedData) {
                    "Couldn't refresh. Showing saved data."
                } else {
                    "Couldn't load rooms. Check your connection and try again."
                },
            )
        }
    }

    private suspend fun refreshRoomList() {
        val filters = _state.value
        val result = withContext(workDispatcher) {
            capture {
                repository.roomAvailabilities(
                    day = filters.day,
                    nowMinute = nowMinute(),
                    block = filters.block,
                    duration = filters.duration,
                    query = filters.query,
                )
            }
        }
        val rooms = result.getOrNull()
        if (rooms == null) {
            applyFailure(result.exceptionOrNull(), hasCachedData = true)
            return
        }
        _state.update { state ->
            state.copy(
                rooms = rooms,
                selectedRoom = state.selectedRoom?.let { selected ->
                    rooms.firstOrNull { it.room == selected.room }
                },
                error = null,
                offline = false,
            )
        }
    }

    private fun nowMinute(): UInt {
        val time = clock.instant().atZone(APU_ZONE).toLocalTime()
        return (time.hour * 60 + time.minute).toUInt()
    }

    private fun today(): String {
        val weekday = clock.instant().atZone(APU_ZONE).dayOfWeek.value
        return DAYS[weekday - 1]
    }

    companion object {
        private val APU_ZONE = ZoneOffset.ofHours(8)
        private val DAYS = listOf("mon", "tue", "wed", "thu", "fri", "sat", "sun")

        fun factory(repository: ApuRepository): ViewModelProvider.Factory = viewModelFactory {
            initializer { RoomsViewModel(repository) }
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
