package com.bdhackers.aputui.profile

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.bdhackers.aputui.data.ApuRepository
import com.bdhackers.aputui.engine.CampusClass
import com.bdhackers.aputui.engine.Exam
import com.bdhackers.aputui.engine.TimetableClass
import com.bdhackers.aputui.schedule.ALL_DAYS
import com.bdhackers.aputui.schedule.distinctClasses
import java.time.Clock
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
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

private val WEEKDAY_ORDER = listOf("MON", "TUE", "WED", "THU", "FRI", "SAT", "SUN")

enum class LookupSection { Timetable, Exams }

data class QuickLookupIdentity(
    val tp: String?,
    val intake: String,
    val group: String,
)

data class QuickLookupUiState(
    val query: String = "",
    val resolving: Boolean = false,
    val error: String? = null,
    val identity: QuickLookupIdentity? = null,
    val availableIntakes: List<String> = emptyList(),
    val week: String = "",
    val classes: List<TimetableClass> = emptyList(),
    val selectedDay: String = ALL_DAYS,
    val section: LookupSection = LookupSection.Timetable,
    val upcomingExams: List<Exam> = emptyList(),
    val pastExams: List<Exam> = emptyList(),
    val unknownExams: List<Exam> = emptyList(),
    val loadingData: Boolean = false,
    val dataError: String? = null,
    val savedIntakes: List<SavedIntake> = emptyList(),
    val suggestions: List<String> = emptyList(),
) {
    val days: List<String>
        get() = listOf(ALL_DAYS) + WEEKDAY_ORDER.filter { day ->
            classes.any { it.weekday.equals(day, ignoreCase = true) }
        }

    val visibleClasses: List<TimetableClass>
        get() = if (selectedDay == ALL_DAYS) {
            classes
        } else {
            classes.filter { it.weekday.equals(selectedDay, ignoreCase = true) }
        }
}

class QuickLookupViewModel(
    private val repository: ApuRepository,
    private val clock: Clock = Clock.systemUTC(),
    private val store: SavedLookupStore,
    private val workDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {
    private val _state = MutableStateFlow(QuickLookupUiState())
    val state: StateFlow<QuickLookupUiState> = _state.asStateFlow()
    private var job: Job? = null

    init {
        _state.update { it.copy(savedIntakes = store.load()) }
    }

    fun onQueryChange(value: String) {
        _state.update { it.copy(query = value, error = null, suggestions = emptyList()) }
    }

    fun selectSection(section: LookupSection) {
        _state.update { it.copy(section = section) }
    }

    fun selectDay(day: String) {
        _state.update { it.copy(selectedDay = day) }
    }

    fun saveCurrentIntake() {
        val identity = _state.value.identity ?: return
        saveIntake(identity.intake, identity.group.takeIf { it.isNotBlank() })
    }

    fun saveIntake(code: String, group: String? = null) {
        store.save(code, group)
        _state.update { it.copy(savedIntakes = store.load()) }
    }

    fun removeIntake(code: String) {
        store.remove(code)
        _state.update { it.copy(savedIntakes = store.load()) }
    }

    fun clearSavedIntakes() {
        store.clear()
        _state.update { it.copy(savedIntakes = store.load()) }
    }

    fun useIntake(code: String) {
        val saved = _state.value.savedIntakes.firstOrNull { it.code.equals(code, ignoreCase = true) }
        val identity = QuickLookupIdentity(
            tp = null,
            intake = code.trim().uppercase(),
            group = saved?.group.orEmpty(),
        )
        _state.update { it.copy(query = identity.intake, error = null, suggestions = emptyList()) }
        if (job?.isActive == true) return
        job = viewModelScope.launch {
            _state.update { it.copy(resolving = false, identity = identity, availableIntakes = listOf(identity.intake)) }
            loadData(identity, currentWeek())
        }
    }

    /** Opens an intake directly, without a saved group, and loads its current week. */
    fun openIntake(code: String) {
        val intake = code.trim().uppercase()
        if (intake.isEmpty()) return
        job?.cancel()
        val identity = QuickLookupIdentity(tp = null, intake = intake, group = "")
        _state.update {
            it.copy(
                query = intake,
                resolving = false,
                error = null,
                dataError = null,
                identity = identity,
                availableIntakes = listOf(intake),
                classes = emptyList(),
                suggestions = emptyList(),
                upcomingExams = emptyList(),
                pastExams = emptyList(),
                unknownExams = emptyList(),
                selectedDay = ALL_DAYS,
            )
        }
        job = viewModelScope.launch { loadData(identity, currentWeek()) }
    }

    fun clear() {
        job?.cancel()
        _state.value = QuickLookupUiState(savedIntakes = store.load())
    }

    fun lookup() {
        val query = _state.value.query.trim()
        if (query.isBlank()) {
            _state.update { it.copy(error = "Enter a TP number or intake code.") }
            return
        }
        if (job?.isActive == true) return
        job = viewModelScope.launch {
            _state.update {
                it.copy(
                    resolving = true,
                    error = null,
                    dataError = null,
                    identity = null,
                    classes = emptyList(),
                    suggestions = emptyList(),
                    upcomingExams = emptyList(),
                    pastExams = emptyList(),
                    unknownExams = emptyList(),
                )
            }
            val resolved = withContext(workDispatcher) { resolve(query) }
            if (resolved == null) {
                _state.update {
                    it.copy(resolving = false, error = "Couldn't find that TP or intake. Check it and try again.")
                }
                return@launch
            }
            _state.update {
                it.copy(
                    resolving = false,
                    identity = resolved.identity,
                    availableIntakes = resolved.intakes,
                )
            }
            loadData(resolved.identity, currentWeek())
        }
    }

    fun reload() {
        val identity = _state.value.identity ?: return
        if (job?.isActive == true) return
        job = viewModelScope.launch { loadData(identity, _state.value.week.ifBlank { currentWeek() }) }
    }

    fun selectIntake(intake: String) {
        val identity = _state.value.identity ?: return
        if (intake == identity.intake) return
        val next = identity.copy(intake = intake)
        _state.update { it.copy(identity = next, suggestions = emptyList()) }
        job?.cancel()
        job = viewModelScope.launch { loadData(next, currentWeek()) }
    }

    fun previousWeek() = shiftWeek(-1)

    fun nextWeek() = shiftWeek(1)

    private fun shiftWeek(delta: Long) {
        val current = _state.value.week
        if (current.isBlank()) return
        val next = runCatching {
            LocalDate.parse(current).plusWeeks(delta).format(WEEK_FORMAT)
        }.getOrNull() ?: return
        _state.update { it.copy(week = next) }
        val identity = _state.value.identity ?: return
        job?.cancel()
        job = viewModelScope.launch { loadData(identity, next) }
    }

    private suspend fun resolve(query: String): Resolved? = withContext(workDispatcher) {
        try {
            if (query.uppercase().startsWith("TP")) {
                val profile = repository.syncProfile(query)
                val intakes = profile.intakes.filter { it.isNotBlank() }
                val intake = intakes.lastOrNull() ?: return@withContext null
                Resolved(QuickLookupIdentity(query, intake, profile.group), intakes)
            } else {
                val intake = query.uppercase()
                Resolved(QuickLookupIdentity(null, intake, ""), listOf(intake))
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun loadData(identity: QuickLookupIdentity, week: String) {
        _state.update { it.copy(loadingData = true, dataError = null, week = week, selectedDay = ALL_DAYS) }
        // Group-blank branch fetches the campus file once; pool and filter share it.
        // Group branch (timetable-print) never fetches it — pool is saved+profile only.
        val campusClasses: List<CampusClass>? = if (identity.group.isBlank()) {
            capture { repository.campusSchedule(forceRefresh = false) }.getOrNull()?.classes
        } else {
            null
        }
        val effective = if (identity.tp == null) {
            resolveIntake(identity, campusClasses)
        } else {
            ResolvedIntake(identity, emptyList())
        }
        val timetableClasses = if (identity.group.isNotBlank()) {
            capture { repository.refreshTimetable(effective.identity.intake, identity.group, week) }
                .getOrNull()?.classes
        } else {
            campusClasses
                ?.filter { it.intake.equals(effective.identity.intake, ignoreCase = true) }
                ?.map { it.toTimetableClass() }
        }
        val examSnapshot = capture { repository.refreshExams(effective.identity.intake) }.getOrNull()
        val groups = partition(examSnapshot?.exams.orEmpty(), clock.instant().atOffset(ApuZone))
        _state.update { current ->
            current.copy(
                identity = effective.identity,
                suggestions = effective.suggestions,
                loadingData = false,
                classes = timetableClasses.orEmpty().distinctClasses(),
                upcomingExams = groups.upcoming,
                pastExams = groups.past,
                unknownExams = groups.unknown,
                dataError = when {
                    timetableClasses == null && examSnapshot == null -> "Couldn't load timetable or exams for this intake."
                    timetableClasses == null -> "Couldn't load the timetable. Exams are shown."
                    examSnapshot == null -> "Couldn't load exams. The timetable is shown."
                    else -> null
                },
                section = if (timetableClasses != null) LookupSection.Timetable else LookupSection.Exams,
            )
        }
    }

    /**
     * Intake mode only: build the candidate pool from already-fetched campus
     * intakes, saved intakes and profile intakes, then apply the pure matcher.
     * Resolution replaces the identity intake *before* any fetch above; an
     * unresolved lookup keeps the typed identity (legacy behaviour).
     */
    private suspend fun resolveIntake(
        identity: QuickLookupIdentity,
        campusClasses: List<CampusClass>?,
    ): ResolvedIntake {
        val campusCodes = campusClasses.orEmpty()
            .mapNotNull { it.intake?.trim()?.takeIf { code -> code.isNotEmpty() } }
            .distinct()
        val savedCodes = _state.value.savedIntakes.map { it.code }
        val profileCodes = capture { repository.loadConfig() }.getOrNull()
            ?.let { config -> listOf(config.intake) + config.availableIntakes }
            .orEmpty()
        val preferred = (savedCodes + profileCodes)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toSet()
        val candidates = (campusCodes + savedCodes + profileCodes)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .map { code -> IntakeCandidate(code, preferred = code in preferred) }
        val match = matchIntake(identity.intake, candidates)
        return if (match.resolved != null) {
            ResolvedIntake(identity.copy(intake = match.resolved), emptyList())
        } else {
            ResolvedIntake(identity, match.suggestions)
        }
    }

    private fun campusTime(value: String?): String {
        if (value.isNullOrBlank()) return ""
        val trimmed = value.trim()
        val twelveHour = runCatching {
            LocalTime.parse(trimmed, DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH))
        }.getOrNull()
        if (twelveHour != null) return twelveHour.format(TIME_FORMAT)
        return runCatching {
            LocalTime.parse(trimmed, DateTimeFormatter.ofPattern("HH:mm")).format(TIME_FORMAT)
        }.getOrElse { trimmed }
    }

    private fun CampusClass.toTimetableClass(): TimetableClass = TimetableClass(
        date = "",
        time = listOfNotNull(campusTime(timeFrom), campusTime(timeTo))
            .filter { it.isNotBlank() }
            .joinToString(" - ")
            .ifBlank { "Time unavailable" },
        room = room.orEmpty(),
        loc = location.orEmpty(),
        module = modid.orEmpty(),
        lecturer = lecturer.orEmpty(),
        weekday = day.orEmpty().trim().uppercase().take(DAY_LABEL_LENGTH),
    )

    private fun partition(
        exams: List<Exam>,
        now: OffsetDateTime,
    ): ExamGroups {
        val upcoming = mutableListOf<Exam>()
        val past = mutableListOf<Exam>()
        val unknown = mutableListOf<Exam>()
        exams.forEach { exam ->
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

    private fun currentWeek(): String {
        val date = clock.instant().atZone(ApuZone).toLocalDate()
        return date.minusDays(date.dayOfWeek.value - 1L).format(WEEK_FORMAT)
    }

    private suspend fun <T> capture(block: suspend () -> T): Result<T> =
        try {
            Result.success(block())
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (failure: Exception) {
            Result.failure(failure)
        }

    private data class Resolved(val identity: QuickLookupIdentity, val intakes: List<String>)
    private data class ResolvedIntake(val identity: QuickLookupIdentity, val suggestions: List<String>)
    private data class ExamGroups(val upcoming: List<Exam>, val past: List<Exam>, val unknown: List<Exam>)

    companion object {
        private val ApuZone: ZoneOffset = ZoneOffset.ofHours(8)
        private val WEEK_FORMAT = DateTimeFormatter.ISO_LOCAL_DATE
        private const val DAY_LABEL_LENGTH = 3
        private val TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm")

        fun factory(
            repository: ApuRepository,
            store: SavedLookupStore,
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer { QuickLookupViewModel(repository, store = store) }
        }
    }
}
