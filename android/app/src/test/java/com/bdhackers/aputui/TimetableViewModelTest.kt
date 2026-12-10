package com.bdhackers.aputui

import com.bdhackers.aputui.data.ApuRepository
import com.bdhackers.aputui.engine.CampusClass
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
import com.bdhackers.aputui.schedule.ALL_DAYS
import com.bdhackers.aputui.schedule.ROOM_LOAD_FAILED
import com.bdhackers.aputui.schedule.RoomRow
import com.bdhackers.aputui.schedule.TimetableUiState
import com.bdhackers.aputui.schedule.TimetableViewModel
import com.bdhackers.aputui.schedule.TimetableViewMode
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
class TimetableViewModelTest {
    private val fixedClock = Clock.fixed(Instant.parse("2026-11-30T02:00:00Z"), ZoneOffset.UTC)

    @After
    fun resetMainDispatcher() {
        Dispatchers.resetMain()
    }

    @Test
    fun resetForgetsThePreviousStudentsTimetable() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val viewModel = TimetableViewModel(
            FakeTimetableRepository(),
            fixedClock,
            StandardTestDispatcher(testScheduler),
        )
        advanceUntilIdle()
        assertTrue(viewModel.state.value.classes.isNotEmpty())

        viewModel.reset()

        assertTrue(viewModel.state.value.classes.isEmpty())
        assertFalse(viewModel.state.value.loading)
        assertNull(viewModel.state.value.error)
        assertEquals("2026-11-30", viewModel.state.value.week)
    }

    @Test
    fun cachedDataIsEmittedBeforeBackgroundRefreshCompletes() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val refreshGate = CompletableDeferred<Unit>()
        val repository = FakeTimetableRepository(refreshGate = refreshGate)
        val viewModel = TimetableViewModel(repository, fixedClock, StandardTestDispatcher(testScheduler))

        runCurrent()

        val cached = viewModel.state.value
        assertEquals("2026-11-30", cached.week)
        assertEquals(listOf(mondayClass, wednesdayClass), cached.classes)
        assertEquals(listOf(mondayClass, wednesdayClass), cached.visibleClasses)
        assertTrue(cached.fromCache)
        assertEquals("2026-11-30T09:00:00+08:00", cached.refreshedAt)
        assertFalse(cached.stale)
        assertTrue(cached.loading)
        assertNull(cached.error)
        assertEquals(1, repository.refreshCalls)

        refreshGate.complete(Unit)
        advanceUntilIdle()

        val refreshed = viewModel.state.value
        assertFalse(refreshed.loading)
        assertFalse(refreshed.fromCache)
        assertEquals("2026-11-30T10:00:00+08:00", refreshed.refreshedAt)
        assertFalse(refreshed.stale)
        assertNull(refreshed.error)
    }

    @Test
    fun weekKeysUseMondayIsoInApuTime() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val apuClock = Clock.fixed(Instant.parse("2026-11-29T17:30:00Z"), ZoneOffset.UTC)
        val repository = FakeTimetableRepository()
        val viewModel = TimetableViewModel(repository, apuClock, StandardTestDispatcher(testScheduler))

        advanceUntilIdle()
        assertEquals("2026-11-30", viewModel.state.value.week)
        assertEquals(listOf("2026-11-30"), repository.cachedWeeks)

        viewModel.nextWeek()
        advanceUntilIdle()
        assertEquals("2026-12-07", viewModel.state.value.week)
        assertEquals(listOf("2026-11-30", "2026-12-07"), repository.cachedWeeks)
        assertEquals(listOf("2026-11-30", "2026-12-07"), repository.refreshWeeks)

        viewModel.previousWeek()
        advanceUntilIdle()
        assertEquals("2026-11-30", viewModel.state.value.week)
    }

    @Test
    fun dayFilterChangesVisibleClassesWithoutRepositoryCall() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val repository = FakeTimetableRepository()
        val viewModel = TimetableViewModel(repository, fixedClock, StandardTestDispatcher(testScheduler))
        advanceUntilIdle()

        assertEquals(listOf(ALL_DAYS, "MON", "WED"), viewModel.state.value.days)
        assertEquals(listOf(mondayClass, wednesdayClass), viewModel.state.value.visibleClasses)

        val cachedCalls = repository.cachedWeeks.size
        val refreshCalls = repository.refreshCalls
        viewModel.selectDay("WED")

        assertEquals("WED", viewModel.state.value.selectedDay)
        assertEquals(listOf(wednesdayClass), viewModel.state.value.visibleClasses)
        assertEquals(cachedCalls, repository.cachedWeeks.size)
        assertEquals(refreshCalls, repository.refreshCalls)

        viewModel.selectDay(ALL_DAYS)
        assertEquals(listOf(mondayClass, wednesdayClass), viewModel.state.value.visibleClasses)
    }

    @Test
    fun navigationResetsFilterWhenSelectedDayIsMissing() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val nextWeekClasses = listOf(mondayClass.copy(date = "Mon, 7-Dec-2026"))
        val nextWeekSnapshot = TimetableSnapshot(
            classes = nextWeekClasses,
            refreshedAt = "2026-12-07T09:00:00+08:00",
            fromCache = true,
            stale = false,
        )
        val repository = FakeTimetableRepository(
            snapshots = mapOf("2026-11-30" to cachedTimetable, "2026-12-07" to nextWeekSnapshot),
        )
        val viewModel = TimetableViewModel(repository, fixedClock, StandardTestDispatcher(testScheduler))
        advanceUntilIdle()

        viewModel.selectDay("WED")
        assertEquals("WED", viewModel.state.value.selectedDay)
        assertEquals(listOf(wednesdayClass), viewModel.state.value.visibleClasses)

        viewModel.nextWeek()
        advanceUntilIdle()

        assertEquals("2026-12-07", viewModel.state.value.week)
        assertEquals(ALL_DAYS, viewModel.state.value.selectedDay)
        assertEquals(nextWeekClasses, viewModel.state.value.visibleClasses)
    }

    @Test
    fun navigationKeepsFilterWhenSelectedDayIsPresent() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val nextWeekSnapshot = TimetableSnapshot(
            classes = listOf(
                mondayClass.copy(date = "Mon, 7-Dec-2026"),
                wednesdayClass.copy(date = "Wed, 9-Dec-2026"),
            ),
            refreshedAt = "2026-12-07T09:00:00+08:00",
            fromCache = true,
            stale = false,
        )
        val repository = FakeTimetableRepository(
            snapshots = mapOf("2026-11-30" to cachedTimetable, "2026-12-07" to nextWeekSnapshot),
        )
        val viewModel = TimetableViewModel(repository, fixedClock, StandardTestDispatcher(testScheduler))
        advanceUntilIdle()

        viewModel.selectDay("WED")
        viewModel.nextWeek()
        advanceUntilIdle()

        assertEquals("WED", viewModel.state.value.selectedDay)
        assertEquals(listOf(nextWeekSnapshot.classes[1]), viewModel.state.value.visibleClasses)
    }

    @Test
    fun failedRefreshPreservesCachedDataAndMarksStale() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val repository = FakeTimetableRepository(failRefreshes = true)
        val viewModel = TimetableViewModel(repository, fixedClock, StandardTestDispatcher(testScheduler))

        advanceUntilIdle()

        val state = viewModel.state.value
        assertEquals(listOf(mondayClass, wednesdayClass), state.classes)
        assertTrue(state.fromCache)
        assertEquals("2026-11-30T09:00:00+08:00", state.refreshedAt)
        assertTrue(state.stale)
        assertTrue(state.offline)
        assertEquals("Couldn't refresh. Showing saved data.", state.error)
        assertFalse(state.loading)
    }

    @Test
    fun parseFailureIsStaleButNotOffline() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val repository = FakeTimetableRepository(
            failRefreshes = true,
            refreshErrorCode = "parse",
        )
        val viewModel = TimetableViewModel(repository, fixedClock, StandardTestDispatcher(testScheduler))

        advanceUntilIdle()

        val state = viewModel.state.value
        assertEquals(listOf(mondayClass, wednesdayClass), state.classes)
        assertFalse(state.offline)
        assertTrue(state.stale)
        assertEquals("Couldn't refresh. Showing saved data.", state.error)
    }

    @Test
    fun noCacheRefreshFailureDoesNotClaimSavedData() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val repository = FakeTimetableRepository(
            snapshots = emptyMap(),
            failRefreshes = true,
        )
        val viewModel = TimetableViewModel(repository, fixedClock, StandardTestDispatcher(testScheduler))

        advanceUntilIdle()

        val state = viewModel.state.value
        assertTrue(state.classes.isEmpty())
        assertTrue(state.visibleClasses.isEmpty())
        assertFalse(state.fromCache)
        assertNull(state.refreshedAt)
        assertFalse(state.hasSavedData)
        assertTrue(state.stale)
        assertTrue(state.offline)
        assertEquals("Couldn't load the timetable. Check your connection and try again.", state.error)
    }

    @Test
    fun blankConfigSkipsTimetableRepository() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val repository = FakeTimetableRepository(
            config = testConfig.copy(intake = "", group = ""),
        )
        val viewModel = TimetableViewModel(repository, fixedClock, StandardTestDispatcher(testScheduler))

        advanceUntilIdle()

        val state = viewModel.state.value
        assertTrue(repository.cachedWeeks.isEmpty())
        assertEquals(0, repository.refreshCalls)
        assertTrue(state.classes.isEmpty())
        assertFalse(state.fromCache)
        assertNull(state.refreshedAt)
        assertFalse(state.hasSavedData)
        assertFalse(state.stale)
        assertFalse(state.loading)
        assertEquals("No saved profile. Add your TP in Profile first.", state.error)
    }

    @Test
    fun refreshIsIgnoredWhileLoadIsActive() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val refreshGate = CompletableDeferred<Unit>()
        val repository = FakeTimetableRepository(refreshGate = refreshGate)
        val viewModel = TimetableViewModel(repository, fixedClock, StandardTestDispatcher(testScheduler))

        runCurrent()
        assertEquals(1, repository.refreshCalls)

        viewModel.refresh()
        runCurrent()
        assertEquals(1, repository.refreshCalls)

        refreshGate.complete(Unit)
        advanceUntilIdle()
        viewModel.refresh()
        advanceUntilIdle()
        assertEquals(2, repository.refreshCalls)
    }

    @Test
    fun everyRepositoryCallRunsOnTheWorkDispatcher() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val workDispatcher = StandardTestDispatcher(testScheduler)
        val repository = FakeTimetableRepository()
        val viewModel = TimetableViewModel(repository, fixedClock, workDispatcher)

        advanceUntilIdle()

        assertTrue(repository.callContexts.isNotEmpty())
        assertTrue(repository.callContexts.all { it.second == workDispatcher })
        assertTrue(repository.callContexts.none { it.second == Dispatchers.Main })
        assertFalse(viewModel.state.value.loading)
    }

    @Test
    fun openingARoomFromAllUsesTheTappedWeekdayAndClosingRestoresAll() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val viewModel = TimetableViewModel(FakeTimetableRepository(), fixedClock, StandardTestDispatcher(testScheduler))
        advanceUntilIdle()

        viewModel.openRoom("TEST-ROOM", "WED")

        assertEquals("TEST-ROOM", viewModel.state.value.room)
        assertEquals("WED", viewModel.state.value.selectedDay)
        assertEquals(ALL_DAYS, viewModel.state.value.previousDay)

        viewModel.closeRoom()

        assertNull(viewModel.state.value.room)
        assertEquals(ALL_DAYS, viewModel.state.value.selectedDay)
    }

    @Test
    fun openingARoomFromAFilteredDayKeepsThatDay() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val viewModel = TimetableViewModel(FakeTimetableRepository(), fixedClock, StandardTestDispatcher(testScheduler))
        advanceUntilIdle()

        viewModel.selectDay("WED")
        viewModel.openRoom("TEST-ROOM-2", "MON")

        assertEquals("WED", viewModel.state.value.selectedDay)

        viewModel.closeRoom()

        assertEquals("WED", viewModel.state.value.selectedDay)
    }

    @Test
    fun roomModeLoadsTheCampusScheduleOnceAndReusesIt() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val repository = FakeTimetableRepository()
        val viewModel = TimetableViewModel(repository, fixedClock, StandardTestDispatcher(testScheduler))
        advanceUntilIdle()

        viewModel.openRoom("TEST-ROOM", "MON")
        advanceUntilIdle()
        viewModel.openRoom("TEST-ROOM", "WED")
        advanceUntilIdle()

        assertEquals(1, repository.campusCalls)
        assertEquals(2, viewModel.state.value.roomRows.count { it is RoomRow.Class })
    }

    @Test
    fun unusableRoomsNeverEnterRoomModeOrFetch() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val repository = FakeTimetableRepository()
        val viewModel = TimetableViewModel(repository, fixedClock, StandardTestDispatcher(testScheduler))
        advanceUntilIdle()

        viewModel.openRoom("TBA", "MON")
        advanceUntilIdle()

        assertNull(viewModel.state.value.room)
        assertEquals(0, repository.campusCalls)
    }

    @Test
    fun campusFailureShowsTheRoomErrorAndRefreshRetries() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val repository = FakeTimetableRepository().apply { failCampus = true }
        val viewModel = TimetableViewModel(repository, fixedClock, StandardTestDispatcher(testScheduler))
        advanceUntilIdle()

        viewModel.openRoom("TEST-ROOM", "MON")
        advanceUntilIdle()

        assertEquals(ROOM_LOAD_FAILED, viewModel.state.value.roomError)
        assertFalse(viewModel.state.value.roomLoading)

        repository.failCampus = false
        viewModel.refresh()
        advanceUntilIdle()

        assertNull(viewModel.state.value.roomError)
        assertEquals(2, repository.campusCalls)
        assertTrue(viewModel.state.value.roomRows.isNotEmpty())
    }

    @Test
    fun roomModeKeepsItsWeekdayWhenTheWeekChanges() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val viewModel = TimetableViewModel(FakeTimetableRepository(), fixedClock, StandardTestDispatcher(testScheduler))
        advanceUntilIdle()

        viewModel.selectDay("MON")
        viewModel.openRoom("TEST-ROOM", "MON")
        viewModel.nextWeek()
        advanceUntilIdle()

        assertEquals("MON", viewModel.state.value.selectedDay)
        assertFalse(viewModel.state.value.roomIsCurrentWeek)
        assertTrue(viewModel.state.value.roomRows.isNotEmpty())
    }

    @Test
    fun resetClearsRoomModeAndCampusData() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val viewModel = TimetableViewModel(FakeTimetableRepository(), fixedClock, StandardTestDispatcher(testScheduler))
        advanceUntilIdle()

        viewModel.openRoom("TEST-ROOM", "MON")
        advanceUntilIdle()
        assertTrue(viewModel.state.value.campusClasses.isNotEmpty())

        viewModel.reset()

        assertNull(viewModel.state.value.room)
        assertTrue(viewModel.state.value.campusClasses.isEmpty())
        assertFalse(viewModel.state.value.campusLoaded)
    }

    @Test
    fun openingARoomNormalizesTheTappedWeekdayFromRealEngineData() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val viewModel = TimetableViewModel(FakeTimetableRepository(), fixedClock, StandardTestDispatcher(testScheduler))
        advanceUntilIdle()

        viewModel.openRoom("TEST-ROOM", " Mon ")
        advanceUntilIdle()

        assertEquals("MON", viewModel.state.value.selectedDay)
        assertTrue(viewModel.state.value.roomRows.isNotEmpty())
    }

    @Test
    fun aRoomTapUsesOnlyTheCachedCampusFileAndDoesNotRefetchTheTimetable() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val repository = FakeTimetableRepository()
        val viewModel = TimetableViewModel(repository, fixedClock, StandardTestDispatcher(testScheduler))
        advanceUntilIdle()
        val refreshCallsBefore = repository.refreshCalls
        val cachedCallsBefore = repository.cachedWeeks.size

        viewModel.openRoom("TEST-ROOM", "MON")
        advanceUntilIdle()

        assertEquals(1, repository.campusCalls)
        assertEquals(listOf(false), repository.campusForceRefresh)
        assertTrue(repository.campusForceRefresh.none { it })
        assertEquals(refreshCallsBefore, repository.refreshCalls)
        assertEquals(cachedCallsBefore, repository.cachedWeeks.size)
    }

    @Test
    fun aRoomWithOnlyUnparseableTimesStillCountsAsHavingClasses() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val unparseable = testCampus.copy(
            classes = listOf(
                CampusClass(
                    intake = "INTAKE-TEST",
                    modid = "TEST101",
                    moduleName = null,
                    day = "MON",
                    location = "TEST-CAMPUS",
                    room = "TEST-ROOM",
                    lecturer = "Synthetic lecturer",
                    timeFrom = null,
                    timeTo = null,
                    timeFromIso = " ",
                    timeToIso = "",
                ),
            ),
        )
        val viewModel = TimetableViewModel(
            FakeTimetableRepository(campusSnapshot = unparseable),
            fixedClock,
            StandardTestDispatcher(testScheduler),
        )
        advanceUntilIdle()

        viewModel.openRoom("TEST-ROOM", "MON")
        advanceUntilIdle()

        assertTrue(viewModel.state.value.roomHasClasses)
        assertTrue(viewModel.state.value.roomRows.isEmpty())
    }

    @Test
    fun aBlankProfileStillKeepsTheRoomWeekdayWhenPagingWeeks() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val repository = FakeTimetableRepository(
            config = testConfig.copy(tp = "", intake = "", group = ""),
        )
        val viewModel = TimetableViewModel(repository, fixedClock, StandardTestDispatcher(testScheduler))
        advanceUntilIdle()

        viewModel.openRoom("TEST-ROOM", "MON")
        advanceUntilIdle()
        viewModel.nextWeek()
        advanceUntilIdle()

        assertEquals("TEST-ROOM", viewModel.state.value.room)
        assertEquals("MON", viewModel.state.value.selectedDay)
    }

    @Test
    fun weekGroupsOrderMondayToSundayWithUnknownLast() {
        fun klass(weekday: String, module: String) = TimetableClass(
            date = "",
            time = "09:00 - 10:00",
            room = "",
            loc = "",
            module = module,
            lecturer = "",
            weekday = weekday,
        )
        val mon = klass("Mon", "MON101")
        val tue = klass(" tue ", "TUE101")
        val wed = klass("Wed", "WED101")
        val fri = klass("FRI", "FRI101")
        val sun = klass("SUN", "SUN101")
        val unknown1 = klass("???", "U003")
        val unknown2 = klass("", "U001")
        val unknown3 = klass("Holiday", "U002")
        val state = TimetableUiState(
            classes = listOf(sun, unknown1, wed, unknown2, mon, fri, unknown3, tue),
        )

        val groups = state.weekGroups

        assertEquals(
            listOf("MON", "TUE", "WED", "FRI", "SUN", "Unknown day"),
            groups.map { it.day },
        )
        assertEquals(listOf(mon), groups.first { it.day == "MON" }.classes)
        assertEquals(listOf(tue), groups.first { it.day == "TUE" }.classes)
        assertEquals(
            listOf("U001", "U002", "U003"),
            groups.last().classes.map { it.module },
        )
    }

    @Test
    fun weekGroupsSortWithinDayByParsedStartThenTimeThenModule() {
        fun klass(module: String, time: String) = TimetableClass(
            date = "",
            time = time,
            room = "",
            loc = "",
            module = module,
            lecturer = "",
            weekday = "MON",
        )
        val state = TimetableUiState(
            classes = listOf(
                klass("GGG", "Time unavailable"),
                klass("DDD", "1:00 PM - 2:00 PM"),
                klass("beta", "09:00 - 12:00"),
                klass("ZZZLAST", "9:00 AM - 10:00 AM"),
                klass("FFF", ""),
                klass("MMM", "09:00 - 11:00"),
                klass("CCC", "12:00 PM - 01:00 PM"),
                klass("EEE", "9:00"),
                klass("AAA", "09:00 - 10:00"),
                klass("Alpha", "09:00 - 12:00"),
                klass("BBB", "10:00 - 11:00"),
            ),
        )

        val monday = state.weekGroups.single()

        assertEquals("MON", monday.day)
        assertEquals(
            listOf("AAA", "MMM", "Alpha", "beta", "EEE", "ZZZLAST", "BBB", "CCC", "DDD", "FFF", "GGG"),
            monday.classes.map { it.module },
        )
    }

    @Test
    fun viewModeDefaultsToDayAndPersistsAcrossWeekNavigation() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val viewModel = TimetableViewModel(
            FakeTimetableRepository(),
            fixedClock,
            StandardTestDispatcher(testScheduler),
        )
        advanceUntilIdle()
        assertEquals(TimetableViewMode.Day, viewModel.state.value.viewMode)

        viewModel.setViewMode(TimetableViewMode.Week)
        assertEquals(TimetableViewMode.Week, viewModel.state.value.viewMode)

        viewModel.nextWeek()
        advanceUntilIdle()
        assertEquals("2026-12-07", viewModel.state.value.week)
        assertEquals(TimetableViewMode.Week, viewModel.state.value.viewMode)

        viewModel.previousWeek()
        advanceUntilIdle()
        assertEquals("2026-11-30", viewModel.state.value.week)
        assertEquals(TimetableViewMode.Week, viewModel.state.value.viewMode)

        viewModel.reset()
        assertEquals(TimetableViewMode.Day, viewModel.state.value.viewMode)
    }

    @Test
    fun openAndCloseRoomPreserveWeekViewMode() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val viewModel = TimetableViewModel(
            FakeTimetableRepository(),
            fixedClock,
            StandardTestDispatcher(testScheduler),
        )
        advanceUntilIdle()

        viewModel.setViewMode(TimetableViewMode.Week)
        viewModel.openRoom("TEST-ROOM", "MON")
        advanceUntilIdle()

        assertEquals("TEST-ROOM", viewModel.state.value.room)
        assertEquals(TimetableViewMode.Week, viewModel.state.value.viewMode)

        viewModel.closeRoom()

        assertNull(viewModel.state.value.room)
        assertEquals(TimetableViewMode.Week, viewModel.state.value.viewMode)
    }

    @Test
    fun openingARoomInWeekModeUsesTheTappedWeekdayNotTheStaleSelectedDay() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val viewModel = TimetableViewModel(
            FakeTimetableRepository(),
            fixedClock,
            StandardTestDispatcher(testScheduler),
        )
        advanceUntilIdle()

        viewModel.selectDay("WED")
        viewModel.setViewMode(TimetableViewMode.Week)
        viewModel.openRoom("TEST-ROOM", "MON")
        advanceUntilIdle()

        assertEquals("TEST-ROOM", viewModel.state.value.room)
        assertEquals("MON", viewModel.state.value.selectedDay)
        assertEquals(TimetableViewMode.Week, viewModel.state.value.viewMode)
    }
}

private val testConfig = EngineConfig(
    tp = "",
    intake = "INTAKE-TEST",
    group = "GROUP-TEST",
    availableIntakes = listOf("INTAKE-TEST"),
)

private val testCampus = CampusSnapshot(
    classes = listOf(
        CampusClass(
            intake = "INTAKE-TEST",
            modid = "TEST101",
            moduleName = null,
            day = "MON",
            location = "TEST-CAMPUS",
            room = "TEST-ROOM",
            lecturer = "Synthetic lecturer",
            timeFrom = "9:00 AM",
            timeTo = "10:00 AM",
            timeFromIso = "09:00",
            timeToIso = "10:00",
        ),
        CampusClass(
            intake = "INTAKE-TEST",
            modid = "TEST102",
            moduleName = null,
            day = "MON",
            location = "TEST-CAMPUS",
            room = "TEST-ROOM",
            lecturer = "Another lecturer",
            timeFrom = "11:00 AM",
            timeTo = "12:00 PM",
            timeFromIso = "11:00",
            timeToIso = "12:00",
        ),
        CampusClass(
            intake = "INTAKE-TEST",
            modid = "TEST103",
            moduleName = null,
            day = "WED",
            location = "TEST-CAMPUS",
            room = "TEST-ROOM-2",
            lecturer = "Another lecturer",
            timeFrom = "1:00 PM",
            timeTo = "2:00 PM",
            timeFromIso = "13:00",
            timeToIso = "14:00",
        ),
    ),
    etag = null,
    lastModified = null,
    fromCache = true,
    cacheError = null,
)

private val mondayClass = TimetableClass(
    date = "Mon, 30-Nov-2026",
    time = "09:00 - 10:00",
    room = "TEST-ROOM",
    loc = "TEST-CAMPUS",
    module = "TEST101",
    lecturer = "Synthetic lecturer",
    weekday = "MON",
)

private val wednesdayClass = TimetableClass(
    date = "Wed, 2-Dec-2026",
    time = "11:00 - 12:00",
    room = "TEST-ROOM-2",
    loc = "TEST-CAMPUS",
    module = "TEST102",
    lecturer = "Another lecturer",
    weekday = "WED",
)

private val cachedTimetable = TimetableSnapshot(
    classes = listOf(mondayClass, wednesdayClass),
    refreshedAt = "2026-11-30T09:00:00+08:00",
    fromCache = true,
    stale = false,
)

private val defaultSnapshots = mapOf<String, TimetableSnapshot?>("2026-11-30" to cachedTimetable)

private class TimetableEngineException(private val errorCode: String) : EngineException(NoHandle) {
    override fun code(): String = errorCode
}

private class FakeTimetableRepository(
    private val config: EngineConfig = testConfig,
    private val snapshots: Map<String, TimetableSnapshot?> = defaultSnapshots,
    private val refreshGate: CompletableDeferred<Unit>? = null,
    var failRefreshes: Boolean = false,
    private val refreshErrorCode: String = "network",
    private val campusSnapshot: CampusSnapshot? = testCampus,
    var failCampus: Boolean = false,
) : ApuRepository {
    val callContexts = mutableListOf<Pair<String, CoroutineContext?>>()
    val cachedWeeks = mutableListOf<String>()
    val refreshWeeks = mutableListOf<String>()
    var refreshCalls = 0
        private set
    var campusCalls = 0
        private set
    val campusForceRefresh = mutableListOf<Boolean>()

    override suspend fun loadConfig(): EngineConfig {
        record("loadConfig")
        return config
    }

    override suspend fun saveConfig(config: EngineConfig) = Unit

    override suspend fun syncProfile(tp: String): Profile = error("not used")

    override suspend fun cachedTimetable(intake: String, group: String, week: String): TimetableSnapshot? {
        record("cachedTimetable")
        cachedWeeks += week
        return snapshots[week]
    }

    override suspend fun refreshTimetable(intake: String, group: String, week: String): TimetableSnapshot {
        record("refreshTimetable")
        refreshCalls += 1
        refreshWeeks += week
        if (failRefreshes) throw TimetableEngineException(refreshErrorCode)
        refreshGate?.await()
        return (snapshots[week] ?: cachedTimetable).copy(
            refreshedAt = "2026-11-30T10:00:00+08:00",
            fromCache = false,
            stale = false,
        )
    }

    override suspend fun cachedExams(intake: String): ExamSnapshot? {
        record("cachedExams")
        return null
    }

    override suspend fun refreshExams(intake: String): ExamSnapshot = error("not used")

    override suspend fun campusSchedule(forceRefresh: Boolean): CampusSnapshot {
        record("campusSchedule")
        campusCalls += 1
        campusForceRefresh += forceRefresh
        if (failCampus) throw TimetableEngineException("network")
        return campusSnapshot ?: error("no campus snapshot")
    }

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
