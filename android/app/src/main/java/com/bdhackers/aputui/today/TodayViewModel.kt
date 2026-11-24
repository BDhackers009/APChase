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
import com.bdhackers.aputui.engine.ExamEvent
import com.bdhackers.aputui.engine.ExamSnapshot
import com.bdhackers.aputui.engine.Freshness
import com.bdhackers.aputui.engine.TimetableSnapshot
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
)

data class TodayUiState(
    val nextClass: ClassEvent? = null,
    val todayClasses: List<ClassEvent> = emptyList(),
    val nextExam: ExamEvent? = null,
    val unknownExamCount: UInt = 0u,
    val timetableFreshness: TodayFreshness = TodayFreshness(),
    val examFreshness: TodayFreshness = TodayFreshness(),
    val offline: Boolean = false,
    val stale: Boolean = true,
    val loading: Boolean = true,
    val error: String? = null,
)

class TodayViewModel(
    private val repository: ApuRepository,
    private val clock: Clock = Clock.systemUTC(),
    private val workDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {
    private val _state = MutableStateFlow(TodayUiState())
    val state: StateFlow<TodayUiState> = _state.asStateFlow()
    private var loadJob: Job? = null

    init {
        load()
    }

    fun refresh() {
        if (loadJob?.isActive == true) return
        load()
    }

    private fun load() {
        loadJob = viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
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

        return CachedRequest(
            config = config,
            now = nowString,
            currentWeek = currentWeekKey,
            nextWeek = nextWeekKey,
            timetable = timetable,
            exams = exams,
            daily = daily,
            cachedNextClass = daily.nextClass ?: nextDaily.nextClass,
        )
    }

    private suspend fun CachedRequest.refreshedState(): TodayUiState {
        val timetableResult = capture { repository.refreshTimetable(config.intake, config.group, currentWeek) }
        val nextTimetableResult = capture { repository.refreshTimetable(config.intake, config.group, nextWeek) }
        val examsResult = capture { repository.refreshExams(config.intake) }
        val timetable = timetableResult.getOrNull() ?: this.timetable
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
        val refreshFailed = timetableFailed || examsFailed || dailyResult.isFailure || nextClassResult.isFailure
        val timetableFreshness = timetable.freshness(daily.timetableAgeSeconds, timetableFailed)
        val examFreshness = exams.freshness(daily.examAgeSeconds, examsFailed)

        return TodayUiState(
            nextClass = nextClassResult.getOrNull() ?: daily.nextClass ?: cachedNextClass,
            todayClasses = daily.todayClasses.toList(),
            nextExam = daily.nextExam,
            unknownExamCount = daily.unknownExams,
            timetableFreshness = timetableFreshness,
            examFreshness = examFreshness,
            offline = refreshFailed,
            stale = refreshFailed || timetableFreshness.stale || examFreshness.stale,
            loading = false,
            error = if (refreshFailed) "Couldn't refresh. Showing saved data." else null,
        )
    }

    private fun CachedRequest.cachedState(): TodayUiState {
        val timetableFreshness = timetable.freshness(daily.timetableAgeSeconds, failed = false)
        val examFreshness = exams.freshness(daily.examAgeSeconds, failed = false)
        return TodayUiState(
            nextClass = cachedNextClass,
            todayClasses = daily.todayClasses.toList(),
            nextExam = daily.nextExam,
            unknownExamCount = daily.unknownExams,
            timetableFreshness = timetableFreshness,
            examFreshness = examFreshness,
            stale = timetableFreshness.stale || examFreshness.stale,
            loading = true,
        )
    }

    companion object {
        private val APU_ZONE = ZoneOffset.ofHours(8)
        private val WEEK_FORMAT = DateTimeFormatter.ISO_LOCAL_DATE
        private val TIMESTAMP_FORMAT = DateTimeFormatter.ISO_OFFSET_DATE_TIME
        private const val STALE_AFTER_SECONDS = 24 * 60 * 60L

        fun factory(repository: ApuRepository): ViewModelProvider.Factory = viewModelFactory {
            initializer { TodayViewModel(repository) }
        }

        private fun mondayOf(date: LocalDate): LocalDate =
            date.minusDays((date.dayOfWeek.value - 1).toLong())

        private fun TimetableSnapshot?.freshness(ageSeconds: Long?, failed: Boolean): TodayFreshness =
            TodayFreshness(
                refreshedAt = this?.refreshedAt,
                ageSeconds = ageSeconds?.coerceAtLeast(0),
                stale = failed || this == null || this.stale || isStaleAge(ageSeconds),
            )

        private fun ExamSnapshot?.freshness(ageSeconds: Long?, failed: Boolean): TodayFreshness =
            TodayFreshness(
                refreshedAt = this?.refreshedAt,
                ageSeconds = ageSeconds?.coerceAtLeast(0),
                stale = failed || this == null || this.stale || isStaleAge(ageSeconds),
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
    val exams: ExamSnapshot?,
    val daily: DailySnapshot,
    val cachedNextClass: ClassEvent?,
)
