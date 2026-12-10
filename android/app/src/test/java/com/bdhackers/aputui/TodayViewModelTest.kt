package com.bdhackers.aputui

import com.bdhackers.aputui.data.ApuRepository
import com.bdhackers.aputui.engine.CampusSnapshot
import com.bdhackers.aputui.engine.ClassEvent
import com.bdhackers.aputui.engine.DailySnapshot
import com.bdhackers.aputui.engine.EngineConfig
import com.bdhackers.aputui.engine.EngineException
import com.bdhackers.aputui.engine.Exam
import com.bdhackers.aputui.engine.ExamEvent
import com.bdhackers.aputui.engine.ExamSnapshot
import com.bdhackers.aputui.engine.Freshness
import com.bdhackers.aputui.engine.NoHandle
import com.bdhackers.aputui.engine.Profile
import com.bdhackers.aputui.engine.RoomAvailability
import com.bdhackers.aputui.engine.TimetableClass
import com.bdhackers.aputui.engine.TimetableSnapshot
import com.bdhackers.aputui.today.TodayViewModel
import com.bdhackers.aputui.schedule.ShuttleOutcome
import com.bdhackers.aputui.schedule.ShuttleScheduleSet
import com.bdhackers.aputui.schedule.ShuttleSource
import com.bdhackers.aputui.schedule.ShuttleStopStore
import com.bdhackers.aputui.schedule.ShuttleTrip
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.time.LocalDate
import java.time.LocalTime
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
class TodayViewModelTest {
    private val fixedClock = Clock.fixed(Instant.parse("2026-11-25T02:00:00Z"), ZoneOffset.UTC)

    @After
    fun resetMainDispatcher() {
        Dispatchers.resetMain()
    }

    @Test
    fun resetForgetsThePreviousStudentsDay() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val viewModel = TodayViewModel(
            FakeTodayRepository(),
            fixedClock,
            StandardTestDispatcher(testScheduler),
        )
        advanceUntilIdle()
        assertTrue(viewModel.state.value.todayClasses.isNotEmpty())

        viewModel.reset()

        assertTrue(viewModel.state.value.todayClasses.isEmpty())
        assertNull(viewModel.state.value.nextClass)
        assertNull(viewModel.state.value.nextExam)
        assertFalse(viewModel.state.value.loading)
    }

    @Test
    fun cachedDataIsEmittedBeforeBackgroundRefreshCompletes() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val refreshGate = CompletableDeferred<Unit>()
        val repository = FakeTodayRepository(refreshGate = refreshGate)
        val viewModel = TodayViewModel(
            repository = repository,
            clock = fixedClock,
            workDispatcher = StandardTestDispatcher(testScheduler),
        )

        runCurrent()

        assertEquals(listOf(todayClass), viewModel.state.value.todayClasses)
        assertEquals(todayClass, viewModel.state.value.nextClass)
        assertEquals(nextExam, viewModel.state.value.nextExam)
        assertEquals(3_600L, viewModel.state.value.timetableFreshness.ageSeconds)
        assertEquals(7_200L, viewModel.state.value.examFreshness.ageSeconds)
        assertEquals(2u, viewModel.state.value.unknownExamCount)
        assertTrue(viewModel.state.value.loading)
        assertFalse(viewModel.state.value.stale)
        assertNull(viewModel.state.value.error)
        assertEquals(1, repository.refreshCalls)

        refreshGate.complete(Unit)
        advanceUntilIdle()

        assertFalse(viewModel.state.value.loading)
    }

    @Test
    fun staleFollowingWeekCacheDoesNotInheritFreshCurrentWeekFreshness() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val repository = FakeTodayRepository(
            refreshGate = CompletableDeferred(),
            cachedCurrent = cachedTimetable.copy(classes = emptyList()),
            cachedNext = followingWeekTimetable.copy(
                refreshedAt = "2026-11-23T09:00:00+08:00",
                stale = true,
            ),
            currentDaily = emptyDaily,
            adjacentDaily = followingWeekDaily.copy(timetableAgeSeconds = 172_800L),
        )
        val viewModel = TodayViewModel(repository, fixedClock, StandardTestDispatcher(testScheduler))

        runCurrent()

        val state = viewModel.state.value
        assertEquals(followingWeekClass, state.nextClass)
        assertFalse(state.timetableFreshness.stale)
        assertTrue(state.nextClassFreshness.stale)
        assertEquals("2026-11-23T09:00:00+08:00", state.nextClassFreshness.refreshedAt)
        assertEquals(172_800L, state.nextClassFreshness.ageSeconds)
        assertTrue(state.stale)
    }

    @Test
    fun missingFollowingWeekCacheMakesNextClassUnknownWhileCurrentWeekIsFresh() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val repository = FakeTodayRepository(
            refreshGate = CompletableDeferred(),
            cachedCurrent = cachedTimetable.copy(classes = emptyList()),
            cachedNext = null,
            currentDaily = emptyDaily,
            adjacentDaily = unavailableDaily,
        )
        val viewModel = TodayViewModel(repository, fixedClock, StandardTestDispatcher(testScheduler))

        runCurrent()

        val state = viewModel.state.value
        assertNull(state.nextClass)
        assertFalse(state.timetableFreshness.stale)
        assertNull(state.nextClassFreshness.refreshedAt)
        assertTrue(state.nextClassFreshness.stale)
        assertTrue(state.stale)
    }

    @Test
    fun failedRefreshPreservesCachedDataAndMarksItStale() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val repository = FakeTodayRepository(failRefreshes = true, selectedNextClass = null)
        val viewModel = TodayViewModel(repository, fixedClock, StandardTestDispatcher(testScheduler))

        advanceUntilIdle()

        val state = viewModel.state.value
        assertEquals(listOf(todayClass), state.todayClasses)
        assertEquals(todayClass, state.nextClass)
        assertEquals(nextExam, state.nextExam)
        assertEquals(2u, state.unknownExamCount)
        assertTrue(state.offline)
        assertTrue(state.stale)
        assertTrue(state.timetableFreshness.stale)
        assertTrue(state.examFreshness.stale)
        assertEquals("Couldn't refresh. Showing saved data.", state.error)
        assertFalse(state.loading)
    }

    @Test
    fun noCacheRefreshFailureDoesNotClaimSavedData() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val repository = FakeTodayRepository(
            failRefreshes = true,
            cachedCurrent = null,
            cachedNext = null,
            cachedExamSnapshot = null,
            currentDaily = unavailableDaily,
            adjacentDaily = unavailableDaily,
            selectedNextClass = null,
        )
        val viewModel = TodayViewModel(repository, fixedClock, StandardTestDispatcher(testScheduler))

        advanceUntilIdle()

        val state = viewModel.state.value
        assertNull(state.nextClass)
        assertTrue(state.todayClasses.isEmpty())
        assertNull(state.nextExam)
        assertNull(state.timetableFreshness.refreshedAt)
        assertNull(state.examFreshness.refreshedAt)
        assertTrue(state.offline)
        assertTrue(state.stale)
        assertEquals(
            "Couldn't refresh today's schedule. Check your connection and try again.",
            state.error,
        )
    }

    @Test
    fun parseRefreshFailureIsStaleButNotOffline() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val repository = FakeTodayRepository(
            failRefreshes = true,
            refreshErrorCode = "parse",
            selectedNextClass = null,
        )
        val viewModel = TodayViewModel(repository, fixedClock, StandardTestDispatcher(testScheduler))

        advanceUntilIdle()

        val state = viewModel.state.value
        assertEquals(listOf(todayClass), state.todayClasses)
        assertFalse(state.offline)
        assertTrue(state.stale)
        assertEquals("Couldn't refresh. Showing saved data.", state.error)
    }

    @Test
    fun engineSelectsTheFollowingWeekClassUsingFixedApuTime() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val engineSelection = followingWeekClass.copy(start = "2026-11-30T13:00:00+08:00")
        val repository = FakeTodayRepository(
            cachedCurrent = cachedTimetable.copy(classes = emptyList()),
            currentDaily = emptyDaily,
            selectedNextClass = engineSelection,
        )
        val viewModel = TodayViewModel(repository, fixedClock, StandardTestDispatcher(testScheduler))

        advanceUntilIdle()

        assertEquals(engineSelection, viewModel.state.value.nextClass)
        assertFalse(viewModel.state.value.nextClassFreshness.stale)
        assertEquals("2026-11-25T10:00:00+08:00", viewModel.state.value.nextClassFreshness.refreshedAt)
        assertEquals(listOf("2026-11-23", "2026-11-30"), repository.weeksRequested)
        assertEquals("2026-11-25T10:00:00+08:00", repository.nextClassNow)
        assertEquals("2026-11-25T10:00:00+08:00", repository.dailyNowStrings.first())
    }

    @Test
    fun noClassesOrExamsProducesAnEmptyStateWithoutAnError() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val repository = FakeTodayRepository(
            cachedCurrent = cachedTimetable.copy(classes = emptyList()),
            cachedExamSnapshot = cachedExams.copy(exams = emptyList()),
            currentDaily = emptyDaily,
            adjacentDaily = emptyDaily,
            selectedNextClass = null,
        )
        val viewModel = TodayViewModel(repository, fixedClock, StandardTestDispatcher(testScheduler))

        advanceUntilIdle()

        val state = viewModel.state.value
        assertNull(state.nextClass)
        assertTrue(state.todayClasses.isEmpty())
        assertNull(state.nextExam)
        assertEquals(0u, state.unknownExamCount)
        assertFalse(state.stale)
        assertNull(state.error)
        assertFalse(state.loading)
    }

    @Test
    fun everyRepositoryCallRunsOnTheWorkDispatcher() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val workDispatcher = StandardTestDispatcher(testScheduler)
        val repository = FakeTodayRepository()
        val viewModel = TodayViewModel(repository, fixedClock, workDispatcher)

        advanceUntilIdle()

        assertTrue(repository.callContexts.isNotEmpty())
        assertTrue(repository.callContexts.all { it.second == workDispatcher })
        assertTrue(repository.callContexts.none { it.second == Dispatchers.Main })
        assertFalse(viewModel.state.value.loading)
    }

    @Test
    fun snapshotsOlderThanOneDayRemainStaleAfterAFailedRefresh() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val repository = FakeTodayRepository(
            cachedCurrent = cachedTimetable.copy(stale = true),
            cachedExamSnapshot = cachedExams.copy(stale = true),
            currentDaily = cachedDaily.copy(timetableAgeSeconds = 86_400L, examAgeSeconds = 90_000L),
            failRefreshes = true,
        )
        val viewModel = TodayViewModel(repository, fixedClock, StandardTestDispatcher(testScheduler))

        advanceUntilIdle()

        assertTrue(viewModel.state.value.stale)
        assertEquals(86_400L, viewModel.state.value.timetableFreshness.ageSeconds)
        assertEquals(90_000L, viewModel.state.value.examFreshness.ageSeconds)
    }

    @Test
    fun refreshCanRecoverAfterAnOfflineFailure() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val repository = FakeTodayRepository(failRefreshes = true, selectedNextClass = null)
        val viewModel = TodayViewModel(repository, fixedClock, StandardTestDispatcher(testScheduler))
        advanceUntilIdle()
        assertTrue(viewModel.state.value.offline)

        repository.failRefreshes = false
        viewModel.refresh()
        advanceUntilIdle()

        assertFalse(viewModel.state.value.offline)
        assertFalse(viewModel.state.value.stale)
        assertNull(viewModel.state.value.error)
        assertFalse(viewModel.state.value.loading)
    }

    @Test
    fun aLoadedEmptyWeekIsLoadedButHasNoClassesToday() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val repository = FakeTodayRepository(
            cachedCurrent = cachedTimetable.copy(classes = emptyList()),
            currentDaily = emptyDaily,
            adjacentDaily = emptyDaily,
            selectedNextClass = null,
        )
        val viewModel = TodayViewModel(repository, fixedClock, StandardTestDispatcher(testScheduler))

        advanceUntilIdle()

        val state = viewModel.state.value
        assertTrue(state.hasTimetableData)
        assertFalse(state.hasClassesToday)
    }

    @Test
    fun aClassThatAlreadyFinishedStillCountsAsScheduledToday() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val afternoonClock = Clock.fixed(Instant.parse("2026-11-25T05:00:00Z"), ZoneOffset.UTC)
        val repository = FakeTodayRepository(
            cachedCurrent = cachedTimetable,
            currentDaily = emptyDaily,
            adjacentDaily = emptyDaily,
            selectedNextClass = null,
        )
        val viewModel = TodayViewModel(
            repository,
            afternoonClock,
            StandardTestDispatcher(testScheduler),
        )

        advanceUntilIdle()

        val state = viewModel.state.value
        assertTrue(state.todayClasses.isEmpty())
        assertTrue(state.hasClassesToday)
        assertTrue(state.hasTimetableData)
    }

    @Test
    fun aMissingProfileLeavesTheBreakSignalsUnloaded() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val repository = FakeTodayRepository(
            engineConfig = EngineConfig(
                tp = "",
                intake = "",
                group = "",
                availableIntakes = emptyList(),
            ),
        )
        val viewModel = TodayViewModel(repository, fixedClock, StandardTestDispatcher(testScheduler))

        advanceUntilIdle()

        val state = viewModel.state.value
        assertFalse(state.hasTimetableData)
        assertFalse(state.hasClassesToday)
        assertFalse(state.loading)
        assertNull(state.error)
    }

    @Test
    fun shuttleShowsNextAfterLastClassWithFreshTimetableAndSavedStop() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val source = FakeShuttleSource(shuttleSet())
        val store = FakeShuttleStopStore("LRT - Bukit Jalil")
        val viewModel = TodayViewModel(
            FakeTodayRepository(),
            fixedClock,
            StandardTestDispatcher(testScheduler),
            shuttleSource = source,
            shuttleStopStore = store,
        )

        advanceUntilIdle()

        assertEquals(1, source.fetchCalls)
        assertEquals(
            ShuttleOutcome.Next(
                time = LocalTime.of(14, 30),
                destination = "LRT - Bukit Jalil",
                lastClassEnd = LocalTime.of(12, 0),
                applicableFrom = LocalDate.of(2026, 11, 1),
            ),
            viewModel.shuttleState.value.outcome,
        )
        assertEquals(
            listOf("LRT - Bukit Jalil", "Test Residence"),
            viewModel.shuttleState.value.pickerStops,
        )
        assertEquals("LRT - Bukit Jalil", viewModel.shuttleState.value.savedStop)
    }

    @Test
    fun shuttleStaysHiddenWhileLoadingAndFetchesNothing() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val source = FakeShuttleSource(shuttleSet())
        val viewModel = TodayViewModel(
            FakeTodayRepository(refreshGate = CompletableDeferred()),
            fixedClock,
            StandardTestDispatcher(testScheduler),
            shuttleSource = source,
            shuttleStopStore = FakeShuttleStopStore("LRT - Bukit Jalil"),
        )

        runCurrent()

        assertTrue(viewModel.state.value.loading)
        assertEquals(ShuttleOutcome.Hidden, viewModel.shuttleState.value.outcome)
        assertEquals(0, source.fetchCalls)
    }

    @Test
    fun shuttleHiddenWhenTimetableStaleOfflineOrNoData() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))

        val staleSource = FakeShuttleSource(shuttleSet())
        val staleVm = TodayViewModel(
            FakeTodayRepository(cachedCurrent = cachedTimetable.copy(stale = true)),
            fixedClock,
            StandardTestDispatcher(testScheduler),
            shuttleSource = staleSource,
            shuttleStopStore = FakeShuttleStopStore("LRT - Bukit Jalil"),
        )
        advanceUntilIdle()
        assertEquals(ShuttleOutcome.Hidden, staleVm.shuttleState.value.outcome)
        assertEquals(0, staleSource.fetchCalls)

        val offlineSource = FakeShuttleSource(shuttleSet())
        val offlineVm = TodayViewModel(
            FakeTodayRepository(failRefreshes = true, selectedNextClass = null),
            fixedClock,
            StandardTestDispatcher(testScheduler),
            shuttleSource = offlineSource,
            shuttleStopStore = FakeShuttleStopStore("LRT - Bukit Jalil"),
        )
        advanceUntilIdle()
        assertTrue(offlineVm.state.value.offline)
        assertEquals(ShuttleOutcome.Hidden, offlineVm.shuttleState.value.outcome)
        assertEquals(0, offlineSource.fetchCalls)

        val noDataSource = FakeShuttleSource(shuttleSet())
        val noDataVm = TodayViewModel(
            FakeTodayRepository(
                failRefreshes = true,
                cachedCurrent = null,
                cachedNext = null,
                cachedExamSnapshot = null,
                currentDaily = unavailableDaily,
                adjacentDaily = unavailableDaily,
                selectedNextClass = null,
            ),
            fixedClock,
            StandardTestDispatcher(testScheduler),
            shuttleSource = noDataSource,
            shuttleStopStore = FakeShuttleStopStore("LRT - Bukit Jalil"),
        )
        advanceUntilIdle()
        assertFalse(noDataVm.state.value.hasTimetableData)
        assertEquals(ShuttleOutcome.Hidden, noDataVm.shuttleState.value.outcome)
        assertEquals(0, noDataSource.fetchCalls)
    }

    @Test
    fun shuttleStaysVisibleWhenOnlyExamFreshnessIsStale() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val viewModel = TodayViewModel(
            FakeTodayRepository(cachedExamSnapshot = cachedExams.copy(stale = true)),
            fixedClock,
            StandardTestDispatcher(testScheduler),
            shuttleSource = FakeShuttleSource(shuttleSet()),
            shuttleStopStore = FakeShuttleStopStore("LRT - Bukit Jalil"),
        )

        advanceUntilIdle()

        assertTrue(viewModel.state.value.stale)
        assertFalse(viewModel.state.value.timetableFreshness.stale)
        assertTrue(viewModel.shuttleState.value.outcome is ShuttleOutcome.Next)
    }

    @Test
    fun shuttleFetchFailureHidesCardWithoutTouchingTodayState() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val viewModel = TodayViewModel(
            FakeTodayRepository(),
            fixedClock,
            StandardTestDispatcher(testScheduler),
            shuttleSource = FakeShuttleSource(null),
            shuttleStopStore = FakeShuttleStopStore("LRT - Bukit Jalil"),
        )

        advanceUntilIdle()

        assertEquals(ShuttleOutcome.Hidden, viewModel.shuttleState.value.outcome)
        // The corruption-path lock: timetable state is exactly the success path.
        assertEquals(listOf(todayClass), viewModel.state.value.todayClasses)
        assertNull(viewModel.state.value.error)
        assertFalse(viewModel.state.value.offline)
    }

    @Test
    fun shuttleExpiredSetIsHidden() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val viewModel = TodayViewModel(
            FakeTodayRepository(),
            fixedClock,
            StandardTestDispatcher(testScheduler),
            shuttleSource = FakeShuttleSource(shuttleSet(applicableTo = LocalDate.of(2026, 11, 24))),
            shuttleStopStore = FakeShuttleStopStore("LRT - Bukit Jalil"),
        )

        advanceUntilIdle()

        assertEquals(ShuttleOutcome.Hidden, viewModel.shuttleState.value.outcome)
    }

    @Test
    fun shuttleWithoutSavedStopShowsDerivationWithPickerStops() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val viewModel = TodayViewModel(
            FakeTodayRepository(),
            fixedClock,
            StandardTestDispatcher(testScheduler),
            shuttleSource = FakeShuttleSource(shuttleSet()),
            shuttleStopStore = FakeShuttleStopStore(),
        )

        advanceUntilIdle()

        assertEquals(
            ShuttleOutcome.NoStopChosen(LocalDate.of(2026, 11, 1)),
            viewModel.shuttleState.value.outcome,
        )
        assertEquals(
            listOf("LRT - Bukit Jalil", "Test Residence"),
            viewModel.shuttleState.value.pickerStops,
        )
        assertNull(viewModel.shuttleState.value.savedStop)
    }

    @Test
    fun selectingStopSavesAndRecomputesWithoutAnyRefetch() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val repository = FakeTodayRepository()
        val source = FakeShuttleSource(shuttleSet())
        val store = FakeShuttleStopStore()
        val viewModel = TodayViewModel(
            repository,
            fixedClock,
            StandardTestDispatcher(testScheduler),
            shuttleSource = source,
            shuttleStopStore = store,
        )
        advanceUntilIdle()
        val timetableCalls = repository.refreshCalls
        val shuttleCalls = source.fetchCalls

        viewModel.selectShuttleStop("Test Residence")

        assertEquals("Test Residence", store.stop)
        assertEquals(
            ShuttleOutcome.Next(
                time = LocalTime.of(12, 30),
                destination = "Test Residence",
                lastClassEnd = LocalTime.of(12, 0),
                applicableFrom = LocalDate.of(2026, 11, 1),
            ),
            viewModel.shuttleState.value.outcome,
        )
        assertEquals(timetableCalls, repository.refreshCalls)
        assertEquals(shuttleCalls, source.fetchCalls)
    }

    @Test
    fun resetHidesShuttleState() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val stopStore = FakeShuttleStopStore("LRT - Bukit Jalil")
        val viewModel = TodayViewModel(
            FakeTodayRepository(),
            fixedClock,
            StandardTestDispatcher(testScheduler),
            shuttleSource = FakeShuttleSource(shuttleSet()),
            shuttleStopStore = stopStore,
        )
        advanceUntilIdle()
        assertTrue(viewModel.shuttleState.value.outcome is ShuttleOutcome.Next)

        viewModel.reset()

        assertEquals(ShuttleOutcome.Hidden, viewModel.shuttleState.value.outcome)
        assertEquals(emptyList<String>(), viewModel.shuttleState.value.pickerStops)
        assertEquals("LRT - Bukit Jalil", stopStore.stop)
    }
}

private val config = EngineConfig(
    tp = "",
    intake = "INTAKE-TEST",
    group = "GROUP-TEST",
    availableIntakes = listOf("INTAKE-TEST"),
)

private val todayClass = ClassEvent(
    start = "2026-11-25T11:00:00+08:00",
    end = "2026-11-25T12:00:00+08:00",
    room = "TEST-ROOM",
    module = "TEST101",
    lecturer = "Synthetic lecturer",
)

private val followingWeekClass = ClassEvent(
    start = "2026-11-30T09:00:00+08:00",
    end = "2026-11-30T10:00:00+08:00",
    room = "TEST-ROOM-NEXT",
    module = "TEST102",
    lecturer = "Synthetic lecturer",
)

private val nextExam = ExamEvent(
    startsAt = "2026-11-27T09:00:00+08:00",
    dateOnly = false,
    timeLabel = "09:00 - 11:00",
    module = "TEST201",
    subject = "Synthetic subject",
    venue = "TEST-VENUE",
)

private val cachedTimetable = TimetableSnapshot(
    classes = listOf(
        TimetableClass(
            date = "Wed, 25-Nov-2026",
            time = "11:00 - 12:00",
            room = "TEST-ROOM",
            loc = "TEST-CAMPUS",
            module = "TEST101",
            lecturer = "Synthetic lecturer",
            weekday = "WED",
        ),
    ),
    refreshedAt = "2026-11-25T09:00:00+08:00",
    fromCache = true,
    stale = false,
)

private val cachedExams = ExamSnapshot(
    exams = listOf(
        Exam(
            endDate = null,
            since = "2026-11-27T09:00:00+08:00",
            until = "2026-11-27T11:00:00+08:00",
            module = "TEST201",
            subject = "Synthetic subject",
            venue = "TEST-VENUE",
            resultDate = null,
        ),
    ),
    refreshedAt = "2026-11-25T08:00:00+08:00",
    fromCache = true,
    stale = false,
)

private val cachedDaily = DailySnapshot(
    nextClass = todayClass,
    todayClasses = listOf(todayClass),
    nextExam = nextExam,
    unknownExams = 2u,
    timetableAgeSeconds = 3_600L,
    examAgeSeconds = 7_200L,
)

private val emptyDaily = DailySnapshot(
    nextClass = null,
    todayClasses = emptyList(),
    nextExam = null,
    unknownExams = 0u,
    timetableAgeSeconds = 3_600L,
    examAgeSeconds = 7_200L,
)

private val unavailableDaily = DailySnapshot(
    nextClass = null,
    todayClasses = emptyList(),
    nextExam = null,
    unknownExams = 0u,
    timetableAgeSeconds = null,
    examAgeSeconds = null,
)

private val followingWeekTimetable = TimetableSnapshot(
    classes = listOf(
        TimetableClass(
            date = "Mon, 30-Nov-2026",
            time = "09:00 - 10:00",
            room = "TEST-ROOM-NEXT",
            loc = "TEST-CAMPUS",
            module = "TEST102",
            lecturer = "Synthetic lecturer",
            weekday = "MON",
        ),
    ),
    refreshedAt = "2026-11-25T09:00:00+08:00",
    fromCache = true,
    stale = false,
)

private val followingWeekDaily = DailySnapshot(
    nextClass = followingWeekClass,
    todayClasses = emptyList(),
    nextExam = null,
    unknownExams = 0u,
    timetableAgeSeconds = 3_600L,
    examAgeSeconds = null,
)

private class SyntheticEngineException(private val errorCode: String) : EngineException(NoHandle) {
    override fun code(): String = errorCode
}

private class FakeTodayRepository(
    private val refreshGate: CompletableDeferred<Unit>? = null,
    var failRefreshes: Boolean = false,
    private val refreshErrorCode: String = "network",
    private val cachedCurrent: TimetableSnapshot? = cachedTimetable,
    private val cachedNext: TimetableSnapshot? = null,
    private val cachedExamSnapshot: ExamSnapshot? = cachedExams,
    private val currentDaily: DailySnapshot = cachedDaily,
    private val adjacentDaily: DailySnapshot = followingWeekDaily,
    private val selectedNextClass: ClassEvent? = followingWeekClass,
    private val engineConfig: EngineConfig = config,
) : ApuRepository {
    val callContexts = mutableListOf<Pair<String, CoroutineContext?>>()
    val weeksRequested = mutableListOf<String>()
    val dailyNowStrings = mutableListOf<String>()
    var refreshCalls = 0
        private set
    var nextClassNow: String? = null
        private set

    override suspend fun loadConfig(): EngineConfig {
        record("loadConfig")
        return engineConfig
    }

    override suspend fun saveConfig(config: EngineConfig) = Unit

    override suspend fun syncProfile(tp: String): Profile = error("not used")

    override suspend fun cachedTimetable(intake: String, group: String, week: String): TimetableSnapshot? {
        record("cachedTimetable")
        weeksRequested += week
        return when (week) {
            "2026-11-23" -> cachedCurrent
            "2026-11-30" -> cachedNext
            else -> null
        }
    }

    override suspend fun refreshTimetable(intake: String, group: String, week: String): TimetableSnapshot {
        record("refreshTimetable")
        refreshCalls += 1
        if (failRefreshes) throw SyntheticEngineException(refreshErrorCode)
        refreshGate?.await()
        return (cachedCurrent ?: cachedTimetable).copy(
            refreshedAt = "2026-11-25T10:00:00+08:00",
            fromCache = false,
        )
    }

    override suspend fun cachedExams(intake: String): ExamSnapshot? {
        record("cachedExams")
        return cachedExamSnapshot
    }

    override suspend fun refreshExams(intake: String): ExamSnapshot {
        record("refreshExams")
        if (failRefreshes) throw SyntheticEngineException(refreshErrorCode)
        return (cachedExamSnapshot ?: cachedExams).copy(
            refreshedAt = "2026-11-25T10:00:00+08:00",
            fromCache = false,
        )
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
    ): DailySnapshot {
        record("dailySnapshot")
        dailyNowStrings += now
        return if (week == "2026-11-30") {
            adjacentDaily
        } else {
            currentDaily
        }
    }

    override suspend fun nextClass(now: String): ClassEvent? {
        record("nextClass")
        nextClassNow = now
        return selectedNextClass
    }

    override fun close() = Unit

    private suspend fun record(name: String) {
        callContexts += name to currentCoroutineContext()[ContinuationInterceptor]
    }
}

private fun shuttleSet(applicableTo: LocalDate? = null): ShuttleScheduleSet = ShuttleScheduleSet(
    applicableFrom = LocalDate.of(2026, 11, 1),
    applicableTo = applicableTo,
    trips = listOf(
        ShuttleTrip("mon-fri", LocalTime.of(10, 35), "APU", "LRT - Bukit Jalil"),
        ShuttleTrip("mon-fri", LocalTime.of(14, 30), "APU", "LRT - Bukit Jalil"),
        ShuttleTrip("mon-fri", LocalTime.of(12, 30), "APU", "Test Residence"),
    ),
)

private class FakeShuttleSource(var schedule: ShuttleScheduleSet?) : ShuttleSource {
    private var cached: ShuttleScheduleSet? = null
    var fetchCalls = 0
        private set

    override fun cachedSchedule(): ShuttleScheduleSet? = cached

    override suspend fun refreshSchedule(): ShuttleScheduleSet? {
        fetchCalls += 1
        schedule?.let { cached = it }
        return schedule
    }
}

private class FakeShuttleStopStore(var stop: String? = null) : ShuttleStopStore {
    override fun load(): String? = stop

    override fun save(stop: String) {
        if (stop.isNotBlank()) this.stop = stop.trim()
    }

    override fun clear() {
        stop = null
    }
}

