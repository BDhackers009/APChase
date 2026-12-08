package com.bdhackers.aputui

import com.bdhackers.aputui.data.ApuRepository
import com.bdhackers.aputui.engine.CampusSnapshot
import com.bdhackers.aputui.engine.ClassEvent
import com.bdhackers.aputui.engine.DailySnapshot
import com.bdhackers.aputui.engine.EngineConfig
import com.bdhackers.aputui.engine.EngineException
import com.bdhackers.aputui.engine.Exam
import com.bdhackers.aputui.engine.ExamSnapshot
import com.bdhackers.aputui.engine.Freshness
import com.bdhackers.aputui.engine.NoHandle
import com.bdhackers.aputui.engine.Profile
import com.bdhackers.aputui.engine.RoomAvailability
import com.bdhackers.aputui.engine.TimetableClass
import com.bdhackers.aputui.engine.TimetableSnapshot
import com.bdhackers.aputui.exams.ExamGroupFilter
import com.bdhackers.aputui.exams.ExamsViewModel
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.coroutines.ContinuationInterceptor
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ExamsViewModelTest {
    @After
    fun resetMainDispatcher() {
        Dispatchers.resetMain()
    }

    @Test
    fun resetForgetsThePreviousStudentsExams() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val viewModel = ExamsViewModel(
            FakeExamsRepository(),
            fixedClock,
            StandardTestDispatcher(testScheduler),
        )
        advanceUntilIdle()
        assertTrue(viewModel.state.value.upcoming.isNotEmpty())

        viewModel.reset()

        assertTrue(viewModel.state.value.upcoming.isEmpty())
        assertTrue(viewModel.state.value.past.isEmpty())
        assertTrue(viewModel.state.value.unknownDate.isEmpty())
        assertFalse(viewModel.state.value.hasSavedData)
        assertFalse(viewModel.state.value.loading)
    }

    @Test
    fun cachedSnapshotIsEmittedBeforeTheRefreshFinishes() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val refreshGate = CompletableDeferred<Unit>()
        val repository = FakeExamsRepository(refreshGate = refreshGate)
        val viewModel = ExamsViewModel(
            repository = repository,
            clock = fixedClock,
            workDispatcher = StandardTestDispatcher(testScheduler),
        )

        runCurrent()

        val cached = viewModel.state.value
        assertEquals(listOf(upcomingExam), cached.upcoming)
        assertEquals(listOf(pastExam), cached.past)
        assertEquals(listOf(unknownExam), cached.unknownDate)
        assertEquals(1, cached.unknownDateCount)
        assertEquals("2026-11-25T08:00:00+08:00", cached.refreshedAt)
        assertTrue(cached.fromCache)
        assertTrue(cached.hasSavedData)
        assertFalse(cached.stale)
        assertTrue(cached.loading)
        assertNull(cached.error)
        assertEquals(1, repository.refreshCalls)

        refreshGate.complete(Unit)
        advanceUntilIdle()

        val fresh = viewModel.state.value
        assertEquals(listOf(freshExams.exams.first()), fresh.upcoming)
        assertFalse(fresh.fromCache)
        assertFalse(fresh.loading)
        assertFalse(fresh.stale)
    }

    @Test
    fun failedRefreshKeepsCachedDataAndSetsStaleAndOffline() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val repository = FakeExamsRepository(failRefreshes = true)
        val viewModel = ExamsViewModel(repository, fixedClock, StandardTestDispatcher(testScheduler))

        advanceUntilIdle()

        val state = viewModel.state.value
        assertEquals(listOf(upcomingExam), state.upcoming)
        assertEquals(listOf(pastExam), state.past)
        assertEquals(1, state.unknownDateCount)
        assertTrue(state.hasSavedData)
        assertTrue(state.stale)
        assertTrue(state.offline)
        assertFalse(state.loading)
        assertEquals("Couldn't refresh. Showing saved data.", state.error)
    }

    @Test
    fun parseFailureIsStaleButNotOffline() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val repository = FakeExamsRepository(failRefreshes = true, refreshErrorCode = "parse")
        val viewModel = ExamsViewModel(repository, fixedClock, StandardTestDispatcher(testScheduler))

        advanceUntilIdle()

        val state = viewModel.state.value
        assertEquals(listOf(upcomingExam), state.upcoming)
        assertFalse(state.offline)
        assertTrue(state.stale)
        assertEquals("Couldn't refresh. Showing saved data.", state.error)
    }

    @Test
    fun noCachedDataAndFailedRefreshDoNotClaimSavedData() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val repository = FakeExamsRepository(cachedSnapshot = null, failRefreshes = true)
        val viewModel = ExamsViewModel(repository, fixedClock, StandardTestDispatcher(testScheduler))

        advanceUntilIdle()

        val state = viewModel.state.value
        assertTrue(state.upcoming.isEmpty())
        assertTrue(state.past.isEmpty())
        assertTrue(state.unknownDate.isEmpty())
        assertEquals(0, state.unknownDateCount)
        assertFalse(state.hasSavedData)
        assertFalse(state.fromCache)
        assertNull(state.refreshedAt)
        assertTrue(state.offline)
        assertTrue(state.stale)
        assertEquals("Couldn't refresh exams. Check your connection and try again.", state.error)
    }

    @Test
    fun unparseableAndMissingDatesAreGroupedAsUnknown() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val snapshot = cachedExams.copy(exams = listOf(upcomingExam, pastExam, unknownExam, malformedExam))
        val repository = FakeExamsRepository(
            cachedSnapshot = snapshot,
            refreshedSnapshot = snapshot.copy(fromCache = false),
        )
        val viewModel = ExamsViewModel(repository, fixedClock, StandardTestDispatcher(testScheduler))

        advanceUntilIdle()

        val state = viewModel.state.value
        assertEquals(listOf(upcomingExam), state.upcoming)
        assertEquals(listOf(pastExam), state.past)
        assertEquals(listOf(unknownExam, malformedExam), state.unknownDate)
        assertEquals(2, state.unknownDateCount)
    }

    @Test
    fun optionalDatesNeverRemoveAnExamFromItsGroup() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val fullyDated = upcomingExam.copy(
            since = "2026-11-26T11:00:00+08:00",
            endDate = "2026-11-26T13:00:00+08:00",
            until = "2026-11-26T13:00:00+08:00",
            resultDate = "2026-12-20T10:00:00+08:00",
        )
        val unknownWithResult = unknownExam.copy(resultDate = "2026-12-21T10:00:00+08:00")
        val snapshot = cachedExams.copy(exams = listOf(fullyDated, unknownWithResult))
        val repository = FakeExamsRepository(
            cachedSnapshot = snapshot,
            refreshedSnapshot = snapshot.copy(fromCache = false),
        )
        val viewModel = ExamsViewModel(repository, fixedClock, StandardTestDispatcher(testScheduler))

        advanceUntilIdle()

        assertEquals(listOf(fullyDated), viewModel.state.value.upcoming)
        assertEquals(listOf(unknownWithResult), viewModel.state.value.unknownDate)
        assertEquals(1, viewModel.state.value.unknownDateCount)
    }

    @Test
    fun blankIntakeSkipsExamRepositoryCallsAndNeverClaimsSavedData() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val repository = FakeExamsRepository(config = defaultConfig.copy(intake = "   "))
        val viewModel = ExamsViewModel(repository, fixedClock, StandardTestDispatcher(testScheduler))

        advanceUntilIdle()

        assertEquals(0, repository.cachedExamsCalls)
        assertEquals(0, repository.refreshCalls)
        val state = viewModel.state.value
        assertTrue(state.upcoming.isEmpty())
        assertTrue(state.past.isEmpty())
        assertEquals(0, state.unknownDateCount)
        assertFalse(state.hasSavedData)
        assertFalse(state.fromCache)
        assertNull(state.refreshedAt)
        assertFalse(state.stale)
        assertFalse(state.loading)
        assertNull(state.error)
    }

    @Test
    fun groupFilterSelectionStaysInStateWithoutRepositoryCalls() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val repository = FakeExamsRepository()
        val viewModel = ExamsViewModel(repository, fixedClock, StandardTestDispatcher(testScheduler))
        advanceUntilIdle()
        val callsBefore = repository.callContexts.size

        assertEquals(ExamGroupFilter.All, viewModel.state.value.filter)
        viewModel.selectFilter(ExamGroupFilter.Past)
        assertEquals(ExamGroupFilter.Past, viewModel.state.value.filter)
        viewModel.selectFilter(ExamGroupFilter.Unknown)
        assertEquals(ExamGroupFilter.Unknown, viewModel.state.value.filter)

        assertEquals(callsBefore, repository.callContexts.size)
        assertEquals(listOf(upcomingExam.copy(module = "TEST999")), viewModel.state.value.upcoming)
        assertEquals(listOf(pastExam), viewModel.state.value.past)
    }

    @Test
    fun everyRepositoryCallRunsOnTheWorkDispatcher() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val workDispatcher = StandardTestDispatcher(testScheduler)
        val repository = FakeExamsRepository()
        val viewModel = ExamsViewModel(repository, fixedClock, workDispatcher)

        advanceUntilIdle()

        assertTrue(repository.callContexts.isNotEmpty())
        assertTrue(repository.callContexts.all { it.second == workDispatcher })
        assertTrue(repository.callContexts.none { it.second == Dispatchers.Main })
        assertFalse(viewModel.state.value.loading)
    }

    @Test
    fun refreshIsIgnoredWhileALoadIsActive() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val refreshGate = CompletableDeferred<Unit>()
        val repository = FakeExamsRepository(refreshGate = refreshGate)
        val viewModel = ExamsViewModel(repository, fixedClock, StandardTestDispatcher(testScheduler))

        runCurrent()
        assertEquals(1, repository.refreshCalls)
        viewModel.refresh()
        runCurrent()
        assertEquals(1, repository.refreshCalls)

        refreshGate.complete(Unit)
        advanceUntilIdle()
        repository.refreshGate = null
        repository.failRefreshes = true
        viewModel.refresh()
        advanceUntilIdle()

        assertEquals(2, repository.refreshCalls)
        assertTrue(viewModel.state.value.stale)
    }

    @Test
    fun refreshCanRecoverAfterAnOfflineFailure() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val repository = FakeExamsRepository(failRefreshes = true)
        val viewModel = ExamsViewModel(repository, fixedClock, StandardTestDispatcher(testScheduler))
        advanceUntilIdle()
        assertTrue(viewModel.state.value.offline)

        repository.failRefreshes = false
        viewModel.refresh()
        advanceUntilIdle()

        val state = viewModel.state.value
        assertFalse(state.offline)
        assertFalse(state.stale)
        assertNull(state.error)
        assertFalse(state.loading)
        assertEquals("2026-11-25T10:00:00+08:00", state.refreshedAt)
    }

    @Test
    fun apuTimeBoundarySeparatesUpcomingFromPast() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val snapshot = boundaryExams
        val repository = FakeExamsRepository(
            cachedSnapshot = snapshot,
            refreshedSnapshot = snapshot.copy(fromCache = false),
        )
        val viewModel = ExamsViewModel(repository, fixedClock, StandardTestDispatcher(testScheduler))

        advanceUntilIdle()

        assertEquals(listOf(snapshot.exams[0], snapshot.exams[2]), viewModel.state.value.upcoming)
        assertEquals(listOf(snapshot.exams[1]), viewModel.state.value.past)
    }
}

private val fixedClock = Clock.fixed(Instant.parse("2026-11-25T02:00:00Z"), ZoneOffset.UTC)

private val defaultConfig = EngineConfig(
    tp = "",
    intake = "INTAKE-TEST",
    group = "GROUP-TEST",
    availableIntakes = listOf("INTAKE-TEST"),
)

private val upcomingExam = Exam(
    endDate = null,
    since = "2026-11-27T09:00:00+08:00",
    until = "2026-11-27T11:00:00+08:00",
    module = "TEST201",
    subject = "Synthetic upcoming subject",
    venue = "TEST-VENUE",
    resultDate = "2026-12-12T10:00:00+08:00",
)

private val pastExam = Exam(
    endDate = null,
    since = "2026-11-20T09:00:00+08:00",
    until = null,
    module = "TEST101",
    subject = "Synthetic past subject",
    venue = "TEST-VENUE-PAST",
    resultDate = null,
)

private val unknownExam = Exam(
    endDate = null,
    since = null,
    until = null,
    module = "TEST301",
    subject = "Synthetic unknown subject",
    venue = null,
    resultDate = null,
)

private val malformedExam = Exam(
    endDate = null,
    since = "not-a-timestamp",
    until = null,
    module = "TEST401",
    subject = "Synthetic malformed subject",
    venue = null,
    resultDate = null,
)

private val cachedExams = ExamSnapshot(
    exams = listOf(upcomingExam, pastExam, unknownExam),
    refreshedAt = "2026-11-25T08:00:00+08:00",
    fromCache = true,
    stale = false,
)

private val freshExams = ExamSnapshot(
    exams = listOf(upcomingExam.copy(module = "TEST999"), pastExam, unknownExam),
    refreshedAt = "2026-11-25T10:00:00+08:00",
    fromCache = false,
    stale = false,
)

private val boundaryExams = ExamSnapshot(
    exams = listOf(
        upcomingExam.copy(since = "2026-11-25T10:00:00+08:00", until = null, resultDate = null, module = "AT-NOW"),
        upcomingExam.copy(since = "2026-11-25T09:59:59+08:00", until = null, resultDate = null, module = "BEFORE-NOW"),
        upcomingExam.copy(since = "2026-11-25T10:00:01+08:00", until = null, resultDate = null, module = "AFTER-NOW"),
    ),
    refreshedAt = "2026-11-25T10:00:00+08:00",
    fromCache = false,
    stale = false,
)

private class ExamsEngineException(private val errorCode: String) : EngineException(NoHandle) {
    override fun code(): String = errorCode
}

private class FakeExamsRepository(
    var config: EngineConfig = defaultConfig,
    var refreshGate: CompletableDeferred<Unit>? = null,
    var failRefreshes: Boolean = false,
    private val refreshErrorCode: String = "network",
    private val cachedSnapshot: ExamSnapshot? = cachedExams,
    private val refreshedSnapshot: ExamSnapshot = freshExams,
) : ApuRepository {
    val callContexts = mutableListOf<Pair<String, CoroutineContext?>>()
    var refreshCalls = 0
        private set
    var cachedExamsCalls = 0
        private set

    override suspend fun loadConfig(): EngineConfig {
        record("loadConfig")
        return config
    }

    override suspend fun saveConfig(config: EngineConfig) = Unit

    override suspend fun syncProfile(tp: String): Profile = error("not used")

    override suspend fun cachedTimetable(intake: String, group: String, week: String): TimetableSnapshot? =
        error("not used")

    override suspend fun refreshTimetable(intake: String, group: String, week: String): TimetableSnapshot =
        error("not used")

    override suspend fun cachedExams(intake: String): ExamSnapshot? {
        record("cachedExams")
        cachedExamsCalls += 1
        return cachedSnapshot
    }

    override suspend fun refreshExams(intake: String): ExamSnapshot {
        record("refreshExams")
        refreshCalls += 1
        if (failRefreshes) throw ExamsEngineException(refreshErrorCode)
        refreshGate?.await()
        return refreshedSnapshot
    }

    override suspend fun campusSchedule(forceRefresh: Boolean): CampusSnapshot = error("not used")

    override suspend fun roomAvailabilities(
        day: String,
        nowMinute: UInt,
        block: String,
        duration: String,
        query: String,
    ): List<RoomAvailability> = error("not used")

    override suspend fun dailySnapshot(
        classes: List<TimetableClass>,
        exams: List<Exam>,
        week: String,
        now: String,
        freshness: Freshness,
    ): DailySnapshot = error("not used")

    override suspend fun nextClass(now: String): ClassEvent? = error("not used")

    override fun close() = Unit

    private suspend fun record(name: String) {
        callContexts += name to currentCoroutineContext()[ContinuationInterceptor]
    }
}
