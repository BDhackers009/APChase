package com.bdhackers.aputui.schedule

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.bdhackers.aputui.data.ApuRepository
import com.bdhackers.aputui.engine.CampusClass
import com.bdhackers.aputui.engine.EngineException
import com.bdhackers.aputui.engine.TimetableClass
import com.bdhackers.aputui.engine.TimetableSnapshot
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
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

const val ALL_DAYS = "All"

/** Collapses exact duplicate rows (same class repeated per intake/group in the source data). */
fun List<TimetableClass>.distinctClasses(): List<TimetableClass> =
    distinctBy { klass ->
        listOf(klass.date, klass.time, klass.module, klass.room, klass.loc, klass.lecturer, klass.weekday)
            .map { it.trim().lowercase(java.util.Locale.ENGLISH) }
    }

private val WEEKDAY_ORDER = listOf("MON", "TUE", "WED", "THU", "FRI", "SAT", "SUN")

enum class TimetableViewMode { Day, Week }

private const val UNKNOWN_DAY = "Unknown day"

data class DayGroup(
    val day: String,
    val classes: List<TimetableClass>,
)

private val START_TIME_REGEX = Regex("""^(\d{1,2}):(\d{2})\s*([AaPp][Mm])?""")

/** Start minute of the first time in [time], or [Int.MAX_VALUE] so unparseable times sort last. */
private fun startMinuteOrLast(time: String): Int {
    val match = START_TIME_REGEX.find(time.trim()) ?: return Int.MAX_VALUE
    val hourRaw = match.groupValues[1].toIntOrNull() ?: return Int.MAX_VALUE
    val minute = match.groupValues[2].toIntOrNull() ?: return Int.MAX_VALUE
    if (minute !in 0..59) return Int.MAX_VALUE
    val meridiem = match.groupValues[3].uppercase(Locale.ENGLISH)
    val hour = when (meridiem) {
        "AM" -> when {
            hourRaw !in 1..12 -> return Int.MAX_VALUE
            hourRaw == 12 -> 0
            else -> hourRaw
        }
        "PM" -> when {
            hourRaw !in 1..12 -> return Int.MAX_VALUE
            hourRaw == 12 -> 12
            else -> hourRaw + 12
        }
        else -> hourRaw
    }
    if (hour !in 0..23) return Int.MAX_VALUE
    return hour * 60 + minute
}

data class TimetableUiState(
    val week: String = "",
    val classes: List<TimetableClass> = emptyList(),
    val selectedDay: String = ALL_DAYS,
    val fromCache: Boolean = false,
    val refreshedAt: String? = null,
    val stale: Boolean = false,
    val offline: Boolean = false,
    val loading: Boolean = true,
    val error: String? = null,
    val hasSavedData: Boolean = false,
    val room: String? = null,
    val previousDay: String = ALL_DAYS,
    val campusClasses: List<CampusClass> = emptyList(),
    val campusLoaded: Boolean = false,
    val roomLoading: Boolean = false,
    val roomError: String? = null,
    val currentWeek: String = "",
    val viewMode: TimetableViewMode = TimetableViewMode.Day,
) {
    val days: List<String>
        get() = if (room != null) {
            WEEKDAY_ORDER
        } else {
            listOf(ALL_DAYS) + WEEKDAY_ORDER.filter { day ->
                classes.any { it.weekday.equals(day, ignoreCase = true) }
            }
        }

    val roomRows: List<RoomRow>
        get() {
            val room = room ?: return emptyList()
            return roomRows(campusClasses, room, selectedDay)
        }

    val roomIsCurrentWeek: Boolean
        get() = week == currentWeek

    val roomHasClasses: Boolean
        get() {
            val room = room ?: return false
            return roomClasses(campusClasses, room, selectedDay).isNotEmpty()
        }

    val visibleClasses: List<TimetableClass>
        get() = if (selectedDay == ALL_DAYS) {
            classes
        } else {
            classes.filter { it.weekday.equals(selectedDay, ignoreCase = true) }
        }

    val weekGroups: List<DayGroup>
        get() {
            val sorted = classes.sortedWith(
                compareBy<TimetableClass> { startMinuteOrLast(it.time) }
                    .thenBy { it.time }
                    .thenBy { it.module.lowercase(Locale.ENGLISH) },
            )
            val byDay = sorted.groupBy { klass ->
                val day = klass.weekday.trim().uppercase(Locale.ENGLISH)
                if (day in WEEKDAY_ORDER) day else UNKNOWN_DAY
            }
            val ordered = WEEKDAY_ORDER.mapNotNull { day ->
                byDay[day]?.let { DayGroup(day = day, classes = it) }
            }
            val unknown = byDay[UNKNOWN_DAY]?.let {
                DayGroup(day = UNKNOWN_DAY, classes = it)
            }
            return if (unknown != null) ordered + unknown else ordered
        }

    /** Monday of the shown week, or null when [week] is blank/unparseable. */
    val calendarWeekMonday: LocalDate?
        get() = runCatching { LocalDate.parse(week) }.getOrNull()

    /** Rows an export would offer right now: all classes in Week/Day+All, else the day-filtered rows. */
    val calendarViewedClasses: List<TimetableClass>
        get() = if (viewMode == TimetableViewMode.Week || selectedDay == ALL_DAYS) {
            classes
        } else {
            visibleClasses
        }

    val calendarExportable: List<TimetableClass>
        get() {
            val monday = calendarWeekMonday ?: return emptyList()
            return IcsCalendarBuilder.partition(calendarViewedClasses, monday).exportable
        }

    val calendarSkippedCount: Int
        get() {
            val monday = calendarWeekMonday ?: return calendarViewedClasses.size
            return IcsCalendarBuilder.partition(calendarViewedClasses, monday).skippedCount
        }
}

class TimetableViewModel(
    private val repository: ApuRepository,
    private val clock: Clock = Clock.systemUTC(),
    private val workDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {
    private val _state = MutableStateFlow(TimetableUiState())
    val state: StateFlow<TimetableUiState> = _state.asStateFlow()
    private var loadJob: Job? = null
    private var campusJob: Job? = null

    init {
        load(initialWeek(), isNavigation = false)
    }

    fun refresh() {
        if (loadJob?.isActive == true) return
        load(_state.value.week, isNavigation = false)
        if (_state.value.room != null && !_state.value.campusLoaded) loadCampusOnce()
    }

    fun openRoom(room: String, weekday: String) {
        if (!isSelectableRoom(room)) return
        val current = _state.value
        val tappedDay = weekday.trim().uppercase(Locale.ENGLISH)
        val day = if (current.selectedDay != ALL_DAYS && current.viewMode == TimetableViewMode.Day) {
            current.selectedDay
        } else {
            tappedDay.ifBlank { ALL_DAYS }
        }
        _state.update {
            it.copy(
                room = room.trim(),
                previousDay = it.selectedDay,
                selectedDay = day,
                roomError = null,
            )
        }
        loadCampusOnce()
    }

    fun closeRoom() = _state.update {
        it.copy(
            room = null,
            selectedDay = it.previousDay,
            previousDay = ALL_DAYS,
            roomError = null,
            roomLoading = false,
        )
    }

    fun hardRefresh() = refresh()

    /** Drops the previous student's rows without touching the week the screen shows. */
    fun reset() {
        loadJob?.cancel()
        campusJob?.cancel()
        val current = initialWeek()
        _state.value = TimetableUiState(
            week = current,
            currentWeek = current,
            loading = false,
        )
    }

    fun previousWeek() = navigateWeeks(-1)

    fun nextWeek() = navigateWeeks(1)

    fun selectDay(day: String) {
        _state.update { it.copy(selectedDay = day) }
    }

    fun setViewMode(mode: TimetableViewMode) {
        _state.update { it.copy(viewMode = mode) }
    }

    private fun navigateWeeks(weeks: Long) {
        val week = _state.value.week
        if (week.isEmpty()) return
        val target = runCatching {
            LocalDate.parse(week).plusWeeks(weeks).format(WEEK_FORMAT)
        }.getOrNull() ?: return
        load(target, isNavigation = true)
    }

    private fun initialWeek(): String =
        mondayOf(clock.instant().atZone(APU_ZONE).toLocalDate()).format(WEEK_FORMAT)

    private fun load(week: String, isNavigation: Boolean) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _state.update {
                it.copy(
                    week = week,
                    currentWeek = initialWeek(),
                    loading = true,
                    error = null,
                    offline = false,
                )
            }

            fun resolveDay(
                current: String,
                classes: List<TimetableClass>,
                room: String?,
            ): String =
                if (room == null && isNavigation && current != ALL_DAYS &&
                    classes.none { it.weekday.equals(current, ignoreCase = true) }
                ) {
                    ALL_DAYS
                } else {
                    current
                }

            val cached = try {
                withContext(workDispatcher) {
                    val config = repository.loadConfig()
                    if (config.intake.isBlank() || config.group.isBlank()) {
                        null
                    } else {
                        CachedLoad(
                            intake = config.intake,
                            group = config.group,
                            snapshot = repository.cachedTimetable(config.intake, config.group, week),
                        )
                    }
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                _state.update {
                    it.copy(
                        loading = false,
                        classes = emptyList(),
                        fromCache = false,
                        refreshedAt = null,
                        hasSavedData = false,
                        stale = true,
                        offline = true,
                        error = "Couldn't load the timetable. Check your connection and try again.",
                    )
                }
                return@launch
            }

            if (cached == null) {
                _state.update {
                    it.copy(
                        loading = false,
                        classes = emptyList(),
                        selectedDay = if (it.room == null && isNavigation) ALL_DAYS else it.selectedDay,
                        fromCache = false,
                        refreshedAt = null,
                        hasSavedData = false,
                        stale = false,
                        offline = false,
                        error = "No saved profile. Add your TP in Profile first.",
                    )
                }
                return@launch
            }

            val cachedClasses = cached.snapshot?.classes.orEmpty().distinctClasses()
            _state.update { state ->
                state.copy(
                    classes = cachedClasses,
                    fromCache = cached.snapshot?.fromCache ?: false,
                    refreshedAt = cached.snapshot?.refreshedAt,
                    stale = cached.snapshot?.stale ?: false,
                    hasSavedData = cached.snapshot != null,
                    selectedDay = resolveDay(state.selectedDay, cachedClasses, state.room),
                    loading = true,
                )
            }

            val result = withContext(workDispatcher) { refreshSafely(cached, week) }
            val displayed = result.snapshot ?: cached.snapshot
            val displayedClasses = displayed?.classes.orEmpty().distinctClasses()
            _state.update { state ->
                state.copy(
                    classes = displayedClasses,
                    fromCache = displayed?.fromCache ?: false,
                    refreshedAt = displayed?.refreshedAt,
                    stale = result.failed || (displayed?.stale ?: false),
                    offline = result.offline,
                    loading = false,
                    error = result.error,
                    hasSavedData = displayed != null,
                    selectedDay = resolveDay(state.selectedDay, displayedClasses, state.room),
                )
            }
        }
    }

    private fun loadCampusOnce() {
        if (_state.value.campusLoaded) return
        if (campusJob?.isActive == true) return
        campusJob = viewModelScope.launch {
            _state.update { it.copy(roomLoading = true, roomError = null) }
            val snapshot = try {
                withContext(workDispatcher) { repository.campusSchedule(false) }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                _state.update { it.copy(roomLoading = false, roomError = ROOM_LOAD_FAILED) }
                return@launch
            }
            _state.update {
                it.copy(
                    campusClasses = snapshot.classes,
                    campusLoaded = true,
                    roomLoading = false,
                    roomError = null,
                )
            }
        }
    }

    private suspend fun refreshSafely(cached: CachedLoad, week: String): RefreshResult =
        try {
            RefreshResult(snapshot = repository.refreshTimetable(cached.intake, cached.group, week))
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (failure: Exception) {
            val parseFailure = failure is EngineException && failure.code() == "parse"
            RefreshResult(
                failed = true,
                offline = !parseFailure,
                error = if (cached.snapshot != null) {
                    "Couldn't refresh. Showing saved data."
                } else {
                    "Couldn't load the timetable. Check your connection and try again."
                },
            )
        }

    companion object {
        private val APU_ZONE = ZoneOffset.ofHours(8)
        private val WEEK_FORMAT = DateTimeFormatter.ISO_LOCAL_DATE

        fun factory(repository: ApuRepository): ViewModelProvider.Factory = viewModelFactory {
            initializer { TimetableViewModel(repository) }
        }

        private fun mondayOf(date: LocalDate): LocalDate =
            date.minusDays((date.dayOfWeek.value - 1).toLong())
    }
}

private data class CachedLoad(
    val intake: String,
    val group: String,
    val snapshot: TimetableSnapshot?,
)

private data class RefreshResult(
    val snapshot: TimetableSnapshot? = null,
    val failed: Boolean = false,
    val offline: Boolean = false,
    val error: String? = null,
)
