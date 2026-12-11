package com.bdhackers.aputui.today

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.bdhackers.aputui.data.ApuRepository
import com.bdhackers.aputui.engine.ClassEvent
import com.bdhackers.aputui.engine.DailySnapshot
import com.bdhackers.aputui.engine.EngineConfig
import com.bdhackers.aputui.engine.EngineException
import com.bdhackers.aputui.engine.ExamEvent
import com.bdhackers.aputui.engine.ExamSnapshot
import com.bdhackers.aputui.engine.Freshness
import com.bdhackers.aputui.engine.TimetableSnapshot
import com.bdhackers.aputui.schedule.ShuttleOutcome
import com.bdhackers.aputui.schedule.ShuttleScheduleSet
import com.bdhackers.aputui.schedule.ShuttleSource
import com.bdhackers.aputui.schedule.ShuttleStopStore
import com.bdhackers.aputui.schedule.classEndTimesToday
import com.bdhackers.aputui.schedule.selectNextShuttle
import com.bdhackers.aputui.schedule.shuttleDayType
import com.bdhackers.aputui.schedule.shuttlePickerStops
import java.time.LocalTime
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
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

data class TodayFreshness(
    val refreshedAt: String? = null,
    val ageSeconds: Long? = null,
    val stale: Boolean = true,
    val fromCache: Boolean = false,
)

data class TodayUiState(
    val nextClass: ClassEvent? = null,
    val todayClasses: List<ClassEvent> = emptyList(),
    val nextExam: ExamEvent? = null,
    val unknownExamCount: UInt = 0u,
    val timetableFreshness: TodayFreshness = TodayFreshness(),
    val nextClassFreshness: TodayFreshness = timetableFreshness,
    val examFreshness: TodayFreshness = TodayFreshness(),
    val offline: Boolean = false,
    val stale: Boolean = false,
    val loading: Boolean = true,
    val error: String? = null,
    val hasTimetableData: Boolean = false,
    val hasClassesToday: Boolean = false,
) {
    val hasCachedData: Boolean
        get() = timetableFreshness.fromCache || nextClassFreshness.fromCache || examFreshness.fromCache
}

data class ShuttleHomeUiState(
    val outcome: ShuttleOutcome = ShuttleOutcome.Hidden,
    val pickerStops: List<String> = emptyList(),
    val savedStop: String? = null,
)

class TodayViewModel(
    private val repository: ApuRepository,
    private val clock: Clock = Clock.systemUTC(),
    private val workDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val shuttleSource: ShuttleSource? = null,
    private val shuttleStopStore: ShuttleStopStore? = null,
) : ViewModel() {
    private val _state = MutableStateFlow(TodayUiState())
    val state: StateFlow<TodayUiState> = _state.asStateFlow()
    private val _shuttleState = MutableStateFlow(ShuttleHomeUiState())
    val shuttleState: StateFlow<ShuttleHomeUiState> = _shuttleState.asStateFlow()
    private var loadJob: Job? = null
    private var lastShuttleEnds: List<LocalTime> = emptyList()

    init {
        load()
    }

    fun refresh() {
        if (loadJob?.isActive == true) return
        load()
    }

    fun hardRefresh() = refresh()

    /** Saves the chosen stop and recomputes from the cached set; never refetches. */
    fun selectShuttleStop(stop: String) {
        shuttleStopStore?.save(stop)
        val set = shuttleSource?.cachedSchedule() ?: return
        _shuttleState.value = computeShuttleState(set)
    }

    private suspend fun refreshShuttle() {
        val source = shuttleSource
        if (source == null || shuttleHiddenByTimetable()) {
            _shuttleState.value = ShuttleHomeUiState()
            return
        }
        val set = try {
            source.refreshSchedule()
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            null
        }
        _shuttleState.value = computeShuttleState(set)
    }

    private fun shuttleHiddenByTimetable(): Boolean {
        val state = _state.value
        return state.loading || state.timetableFreshness.stale || state.offline ||
            state.error != null || !state.hasTimetableData
    }

    private fun computeShuttleState(set: ShuttleScheduleSet?): ShuttleHomeUiState {
        if (set == null || shuttleHiddenByTimetable()) return ShuttleHomeUiState()
        val now = clock.instant().atZone(APU_ZONE)
        val savedStop = shuttleStopStore?.load()
        return ShuttleHomeUiState(
            outcome = selectNextShuttle(
                ends = lastShuttleEnds,
                now = now.toLocalTime(),
                today = now.toLocalDate(),
                dayType = shuttleDayType(now.dayOfWeek),
                savedStop = savedStop,
                set = set,
            ),
            pickerStops = shuttlePickerStops(set),
            savedStop = savedStop,
        )
    }

    /** Drops the previous student's day; a new profile reloads it. */
    fun reset() {
        loadJob?.cancel()
        _state.value = TodayUiState(loading = false)
        _shuttleState.value = ShuttleHomeUiState()
        lastShuttleEnds = emptyList()
    }

    private fun load() {
        loadJob = viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
            _shuttleState.value = ShuttleHomeUiState()
            val request = try {
                withContext(workDispatcher) { loadCachedRequest() }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                _state.update {
                    it.copy(
                        loading = false,
                        offline = true,
                        stale = true,
                        error = "Couldn't load today's schedule. Try again.",
                    )
                }
                return@launch
            }

            if (request == null) {
                _state.value = TodayUiState(stale = false, loading = false)
                return@launch
            }

            _state.value = request.cachedState()
            _state.value = withContext(workDispatcher) { request.refreshedState() }
            refreshShuttle()
        }
    }

    private suspend fun loadCachedRequest(): CachedRequest? {
        val config = repository.loadConfig()
        if (config.intake.isBlank() || config.group.isBlank()) return null

        val now = clock.instant().atZone(APU_ZONE)
        val currentWeek = mondayOf(now.toLocalDate())
        val nextWeek = currentWeek.plusWeeks(1)
        val currentWeekKey = currentWeek.format(WEEK_FORMAT)
        val nextWeekKey = nextWeek.format(WEEK_FORMAT)
        val timetable = repository.cachedTimetable(config.intake, config.group, currentWeekKey)
        val nextTimetable = repository.cachedTimetable(config.intake, config.group, nextWeekKey)
        val exams = repository.cachedExams(config.intake)
        val nowString = now.format(TIMESTAMP_FORMAT)
        val daily = repository.dailySnapshot(
            classes = timetable?.classes.orEmpty(),
            exams = exams?.exams.orEmpty(),
            week = currentWeekKey,
            now = nowString,
            freshness = Freshness(timetable?.refreshedAt, exams?.refreshedAt),
        )
        val nextDaily = repository.dailySnapshot(
            classes = nextTimetable?.classes.orEmpty(),
            exams = emptyList(),
            week = nextWeekKey,
            now = nowString,
            freshness = Freshness(null, null),
        )
        val nextClassFromAdjacent = daily.nextClass == null && nextDaily.nextClass != null

        return CachedRequest(
            config = config,
            now = nowString,
            currentWeek = currentWeekKey,
            nextWeek = nextWeekKey,
            timetable = timetable,
            nextTimetable = nextTimetable,
            exams = exams,
            daily = daily,
            nextDaily = nextDaily,
            cachedNextClass = daily.nextClass ?: nextDaily.nextClass,
            nextClassFromAdjacent = nextClassFromAdjacent,
            todayWeekday = now.dayOfWeek.name.take(3),
        )
    }

    private suspend fun CachedRequest.refreshedState(): TodayUiState {
        val timetableResult = capture { repository.refreshTimetable(config.intake, config.group, currentWeek) }
        val nextTimetableResult = capture { repository.refreshTimetable(config.intake, config.group, nextWeek) }
        val examsResult = capture { repository.refreshExams(config.intake) }
        val timetable = timetableResult.getOrNull() ?: this.timetable
        val nextTimetable = nextTimetableResult.getOrNull() ?: this.nextTimetable
        val exams = examsResult.getOrNull() ?: this.exams
        val freshness = Freshness(timetable?.refreshedAt, exams?.refreshedAt)
        val dailyResult = capture {
            repository.dailySnapshot(
                classes = timetable?.classes.orEmpty(),
                exams = exams?.exams.orEmpty(),
                week = currentWeek,
                now = now,
                freshness = freshness,
            )
        }
        val daily = dailyResult.getOrNull() ?: this.daily
        val nextClassResult = capture { repository.nextClass(now) }
        val timetableFailed = timetableResult.isFailure || nextTimetableResult.isFailure
        val examsFailed = examsResult.isFailure
        val refreshFailure = listOf(
            timetableResult,
            nextTimetableResult,
            examsResult,
            dailyResult,
            nextClassResult,
        ).firstOrNull { it.isFailure }
        val failure = refreshFailure?.exceptionOrNull()
        val parseFailure = failure is EngineException && failure.code() == "parse"
        val networkFailure = refreshFailure != null && !parseFailure
        val hasCachedData = timetable != null || exams != null || cachedNextClass != null ||
            this.daily.todayClasses.isNotEmpty()
        val timetableFreshness = timetable.freshness(daily.timetableAgeSeconds, timetableFailed)
        val examFreshness = exams.freshness(daily.examAgeSeconds, examsFailed)
        val nextClass = nextClassResult.getOrNull() ?: daily.nextClass ?: cachedNextClass
        val nextClassFreshness = when {
            nextClass == null -> TodayFreshness(
                refreshedAt = null,
                ageSeconds = nextDaily.timetableAgeSeconds?.coerceAtLeast(0),
                stale = refreshFailure != null || nextDaily.timetableAgeSeconds == null ||
                    isStaleAge(nextDaily.timetableAgeSeconds),
            )
            nextClassFromAdjacent && nextClassResult.getOrNull() == null ->
                nextTimetable.freshness(nextDaily.timetableAgeSeconds, nextTimetableResult.isFailure)
            else -> timetableFreshness
        }
        val error = when {
            refreshFailure == null -> null
            parseFailure || hasCachedData -> "Couldn't refresh. Showing saved data."
            else -> "Couldn't refresh today's schedule. Check your connection and try again."
        }

        lastShuttleEnds = classEndTimesToday(timetable?.classes.orEmpty(), todayWeekday)
        return TodayUiState(
            nextClass = nextClass,
            todayClasses = daily.todayClasses.toList(),
            nextExam = daily.nextExam,
            unknownExamCount = daily.unknownExams,
            timetableFreshness = timetableFreshness,
            nextClassFreshness = nextClassFreshness,
            examFreshness = examFreshness,
            offline = networkFailure,
            stale = refreshFailure != null || timetableFreshness.stale ||
                examFreshness.stale || nextClassFreshness.stale,
            loading = false,
            error = error,
            hasTimetableData = timetable != null,
            hasClassesToday = timetable.hasClassOn(todayWeekday),
        )
    }

    private fun CachedRequest.cachedState(): TodayUiState {
        val timetableFreshness = timetable.freshness(daily.timetableAgeSeconds, failed = false)
        val examFreshness = exams.freshness(daily.examAgeSeconds, failed = false)
        val nextClassFreshness = when {
            cachedNextClass == null -> TodayFreshness(
                refreshedAt = null,
                ageSeconds = nextDaily.timetableAgeSeconds?.coerceAtLeast(0),
                stale = nextDaily.timetableAgeSeconds == null ||
                    isStaleAge(nextDaily.timetableAgeSeconds),
            )
            nextClassFromAdjacent ->
                nextTimetable.freshness(nextDaily.timetableAgeSeconds, failed = false)
            else -> timetableFreshness
        }
        lastShuttleEnds = classEndTimesToday(timetable?.classes.orEmpty(), todayWeekday)
        return TodayUiState(
            nextClass = cachedNextClass,
            todayClasses = daily.todayClasses.toList(),
            nextExam = daily.nextExam,
            unknownExamCount = daily.unknownExams,
            timetableFreshness = timetableFreshness,
            nextClassFreshness = nextClassFreshness,
            examFreshness = examFreshness,
            stale = timetableFreshness.stale || examFreshness.stale || nextClassFreshness.stale,
            loading = true,
            hasTimetableData = timetable != null,
            hasClassesToday = timetable.hasClassOn(todayWeekday),
        )
    }

    companion object {
        private val APU_ZONE = ZoneOffset.ofHours(8)
        private val WEEK_FORMAT = DateTimeFormatter.ISO_LOCAL_DATE
        private val TIMESTAMP_FORMAT = DateTimeFormatter.ISO_OFFSET_DATE_TIME
        private const val STALE_AFTER_SECONDS = 24 * 60 * 60L

        fun factory(
            repository: ApuRepository,
            shuttleSource: ShuttleSource? = null,
            shuttleStopStore: ShuttleStopStore? = null,
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                TodayViewModel(
                    repository,
                    shuttleSource = shuttleSource,
                    shuttleStopStore = shuttleStopStore,
                )
            }
        }

        private fun mondayOf(date: LocalDate): LocalDate =
            date.minusDays((date.dayOfWeek.value - 1).toLong())

        private fun TimetableSnapshot?.hasClassOn(weekday: String): Boolean =
            this?.classes.orEmpty().any { it.weekday.trim().equals(weekday, ignoreCase = true) }

        private fun TimetableSnapshot?.freshness(ageSeconds: Long?, failed: Boolean): TodayFreshness =
            TodayFreshness(
                refreshedAt = this?.refreshedAt,
                ageSeconds = ageSeconds?.coerceAtLeast(0),
                stale = failed || this == null || this.stale || isStaleAge(ageSeconds),
                fromCache = this?.fromCache ?: false,
            )

        private fun ExamSnapshot?.freshness(ageSeconds: Long?, failed: Boolean): TodayFreshness =
            TodayFreshness(
                refreshedAt = this?.refreshedAt,
                ageSeconds = ageSeconds?.coerceAtLeast(0),
                stale = failed || this == null || this.stale || isStaleAge(ageSeconds),
                fromCache = this?.fromCache ?: false,
            )

        private fun isStaleAge(ageSeconds: Long?): Boolean =
            ageSeconds == null || ageSeconds >= STALE_AFTER_SECONDS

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

private data class CachedRequest(
    val config: EngineConfig,
    val now: String,
    val currentWeek: String,
    val nextWeek: String,
    val timetable: TimetableSnapshot?,
    val nextTimetable: TimetableSnapshot?,
    val exams: ExamSnapshot?,
    val daily: DailySnapshot,
    val nextDaily: DailySnapshot,
    val cachedNextClass: ClassEvent?,
    val nextClassFromAdjacent: Boolean,
    val todayWeekday: String,
)
