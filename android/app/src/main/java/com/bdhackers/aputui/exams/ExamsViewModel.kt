package com.bdhackers.aputui.exams

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.bdhackers.aputui.data.ApuRepository
import com.bdhackers.aputui.engine.EngineException
import com.bdhackers.aputui.engine.Exam
import com.bdhackers.aputui.engine.ExamSnapshot
import java.time.Clock
import java.time.OffsetDateTime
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

enum class ExamGroupFilter(val label: String) {
    All("All"),
    Upcoming("Upcoming"),
    Past("Past"),
    Unknown("Unknown"),
}

data class ExamsUiState(
    val upcoming: List<Exam> = emptyList(),
    val past: List<Exam> = emptyList(),
    val unknownDate: List<Exam> = emptyList(),
    val unknownDateCount: Int = 0,
    val filter: ExamGroupFilter = ExamGroupFilter.All,
    val refreshedAt: String? = null,
    val fromCache: Boolean = false,
    val hasSavedData: Boolean = false,
    val stale: Boolean = false,
    val offline: Boolean = false,
    val loading: Boolean = true,
    val error: String? = null,
)

class ExamsViewModel(
    private val repository: ApuRepository,
    private val clock: Clock = Clock.systemUTC(),
    private val workDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {
    private val _state = MutableStateFlow(ExamsUiState())
    val state: StateFlow<ExamsUiState> = _state.asStateFlow()
    private var loadJob: Job? = null

    init {
        load()
    }

    fun refresh() {
        if (loadJob?.isActive == true) return
        load()
    }

    fun hardRefresh() = refresh()

    /** Drops the previous student's exams; a new profile reloads them. */
    fun reset() {
        loadJob?.cancel()
        _state.value = ExamsUiState(loading = false)
    }

    fun selectFilter(filter: ExamGroupFilter) {
        _state.update { it.copy(filter = filter) }
    }

    private fun load() {
        loadJob = viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null, offline = false) }

            val request = try {
                withContext(workDispatcher) {
                    val config = repository.loadConfig()
                    CachedRequest(
                        intake = config.intake,
                        snapshot = if (config.intake.isBlank()) null else repository.cachedExams(config.intake),
                    )
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                _state.value = ExamsUiState(
                    filter = _state.value.filter,
                    loading = false,
                    stale = true,
                    offline = true,
                    error = "Couldn't load exams. Try again.",
                )
                return@launch
            }

            if (request.intake.isBlank()) {
                _state.value = ExamsUiState(filter = _state.value.filter, stale = false, loading = false)
                return@launch
            }

            _state.value = request.snapshot.toState(loading = true, error = null, offline = false)

            try {
                val refreshed = withContext(workDispatcher) { repository.refreshExams(request.intake) }
                _state.value = refreshed.toState(loading = false, error = null, offline = false)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (failure: Exception) {
                val parseFailure = failure is EngineException && failure.code() == "parse"
                _state.update { current ->
                    current.copy(
                        loading = false,
                        stale = true,
                        offline = !parseFailure,
                        error = if (current.hasSavedData) {
                            "Couldn't refresh. Showing saved data."
                        } else {
                            "Couldn't refresh exams. Check your connection and try again."
                        },
                    )
                }
            }
        }
    }

    private fun ExamSnapshot?.toState(
        loading: Boolean,
        error: String?,
        offline: Boolean,
    ): ExamsUiState {
        val groups = this?.exams.orEmpty().partitionAt(clock.instant().atOffset(ApuZone))
        return ExamsUiState(
            upcoming = groups.upcoming,
            past = groups.past,
            unknownDate = groups.unknown,
            unknownDateCount = groups.unknown.size,
            filter = _state.value.filter,
            refreshedAt = this?.refreshedAt,
            fromCache = this?.fromCache ?: false,
            hasSavedData = this != null,
            stale = this?.stale ?: false,
            loading = loading,
            error = error,
            offline = offline,
        )
    }

    private fun List<Exam>.partitionAt(now: OffsetDateTime): ExamGroups {
        val upcoming = mutableListOf<Exam>()
        val past = mutableListOf<Exam>()
        val unknown = mutableListOf<Exam>()
        forEach { exam ->
            val since = exam.since?.let { value ->
                runCatching { OffsetDateTime.parse(value).withOffsetSameInstant(ApuZone) }.getOrNull()
            }
            when {
                since == null -> unknown += exam
                since.isBefore(now) -> past += exam
                else -> upcoming += exam
            }
        }
        return ExamGroups(upcoming, past, unknown)
    }

    private data class CachedRequest(val intake: String, val snapshot: ExamSnapshot?)
    private data class ExamGroups(
        val upcoming: List<Exam>,
        val past: List<Exam>,
        val unknown: List<Exam>,
    )

    companion object {
        private val ApuZone: ZoneOffset = ZoneOffset.ofHours(8)

        fun factory(repository: ApuRepository): ViewModelProvider.Factory = viewModelFactory {
            initializer { ExamsViewModel(repository) }
        }
    }
}
