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
import com.bdhackers.aputui.engine.RoomClass
import com.bdhackers.aputui.engine.TimetableClass
import com.bdhackers.aputui.engine.TimetableSnapshot
import com.bdhackers.aputui.rooms.RoomsViewModel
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
class RoomsViewModelTest {
    private val fixedClock = Clock.fixed(Instant.parse("2026-11-25T02:00:00Z"), ZoneOffset.UTC)

    @After
    fun resetMainDispatcher() {
        Dispatchers.resetMain()
    }

    @Test
    fun cacheFirstLoadShowsSavedRoomsBeforeTheFreshRefreshFinishes() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val gate = CompletableDeferred<Unit>()
        val repository = FakeRoomsRepository(freshGate = gate)
        val viewModel = RoomsViewModel(repository, fixedClock, StandardTestDispatcher(testScheduler))

        runCurrent()

        assertEquals(listOf(false, true), repository.campusRequests)
        assertEquals(rooms, viewModel.state.value.rooms)
        assertTrue(viewModel.state.value.fromCache)
        assertTrue(viewModel.state.value.stale)
        assertTrue(viewModel.state.value.loading)
        assertNull(viewModel.state.value.error)

        gate.complete(Unit)
        advanceUntilIdle()

        assertFalse(viewModel.state.value.fromCache)
        assertFalse(viewModel.state.value.stale)
        assertFalse(viewModel.state.value.loading)
    }

    @Test
    fun resetForgetsThePreviousStudentsRooms() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val viewModel = RoomsViewModel(
            FakeRoomsRepository(),
            fixedClock,
            StandardTestDispatcher(testScheduler),
        )
        advanceUntilIdle()
        assertTrue(viewModel.state.value.rooms.isNotEmpty())
        viewModel.selectRoom(viewModel.state.value.rooms.first())

        viewModel.reset()

        assertTrue(viewModel.state.value.rooms.isEmpty())
        assertNull(viewModel.state.value.selectedRoom)
        assertFalse(viewModel.state.value.loading)
    }

    @Test
    fun filterChangesAreSentToRepositoryAndUnknownStatusIsNeverRelabelledFree() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val repository = FakeRoomsRepository(availabilities = roomsWithUnknown)
        val viewModel = RoomsViewModel(repository, fixedClock, StandardTestDispatcher(testScheduler))
        advanceUntilIdle()

        viewModel.onDayChange("tue")
        viewModel.onBlockChange("block_a")
        viewModel.onDurationChange("min_2_hours")
        viewModel.onQueryChange("lab")
        advanceUntilIdle()

        val request = repository.availabilityRequests.last()
        assertEquals("tue", request.day)
        assertEquals(600u, request.nowMinute)
        assertEquals("block_a", request.block)
        assertEquals("min_2_hours", request.duration)
        assertEquals("lab", request.query)
        assertEquals(
            "unknown",
            viewModel.state.value.rooms.first { it.room == "ROOM-UNKNOWN" }.status,
        )
    }

    @Test
    fun selectedRoomKeepsItsTimelineAndFollowsTheRoomAcrossRefreshes() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val repository = FakeRoomsRepository()
        val viewModel = RoomsViewModel(repository, fixedClock, StandardTestDispatcher(testScheduler))
        advanceUntilIdle()

        viewModel.selectRoom(rooms.first())
        val selected = requireNotNull(viewModel.state.value.selectedRoom)
        assertEquals("ROOM-A", selected.room)
        assertEquals(listOf(timelineClass), selected.classes)

        repository.availabilities = listOf(rooms.first().copy(status = "occupied_now"))
        viewModel.refresh()
        advanceUntilIdle()

        assertEquals("occupied_now", requireNotNull(viewModel.state.value.selectedRoom).status)
        viewModel.clearSelection()
        assertNull(viewModel.state.value.selectedRoom)
    }

    @Test
    fun failedFreshRefreshKeepsCachedRoomsAndMarksThemStaleAndOffline() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val repository = FakeRoomsRepository(failRefresh = true, refreshErrorCode = "network")
        val viewModel = RoomsViewModel(repository, fixedClock, StandardTestDispatcher(testScheduler))

        advanceUntilIdle()

        assertEquals(rooms, viewModel.state.value.rooms)
        assertTrue(viewModel.state.value.stale)
        assertTrue(viewModel.state.value.offline)
        assertFalse(viewModel.state.value.loading)
        assertEquals("Couldn't refresh. Showing saved data.", viewModel.state.value.error)
    }

    @Test
    fun parseRefreshFailureIsStaleButNotOffline() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val repository = FakeRoomsRepository(failRefresh = true, refreshErrorCode = "parse")
        val viewModel = RoomsViewModel(repository, fixedClock, StandardTestDispatcher(testScheduler))

        advanceUntilIdle()

        assertEquals(rooms, viewModel.state.value.rooms)
        assertTrue(viewModel.state.value.stale)
        assertFalse(viewModel.state.value.offline)
        assertEquals("Couldn't refresh. Showing saved data.", viewModel.state.value.error)
    }

    @Test
    fun initialCampusFailureHasNoRoomsAndAnExplicitError() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val repository = FakeRoomsRepository(failInitialCampus = true)
        val viewModel = RoomsViewModel(repository, fixedClock, StandardTestDispatcher(testScheduler))

        advanceUntilIdle()

        assertTrue(viewModel.state.value.rooms.isEmpty())
        assertFalse(viewModel.state.value.loading)
        assertTrue(viewModel.state.value.offline)
        assertEquals(
            "Couldn't load rooms. Check your connection and try again.",
            viewModel.state.value.error,
        )
    }

    @Test
    fun emptyAvailabilityIsAnEmptyStateNotAnError() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val repository = FakeRoomsRepository(availabilities = emptyList())
        val viewModel = RoomsViewModel(repository, fixedClock, StandardTestDispatcher(testScheduler))

        advanceUntilIdle()

        assertTrue(viewModel.state.value.rooms.isEmpty())
        assertNull(viewModel.state.value.error)
        assertFalse(viewModel.state.value.offline)
        assertFalse(viewModel.state.value.loading)
    }

    @Test
    fun manualRefreshUsesCachedCampusSchedule() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val repository = FakeRoomsRepository()
        val viewModel = RoomsViewModel(repository, fixedClock, StandardTestDispatcher(testScheduler))
        advanceUntilIdle()
        assertEquals(listOf(false, true), repository.campusRequests)

        viewModel.refresh()
        advanceUntilIdle()

        assertEquals(listOf(false, true, false, true), repository.campusRequests)
    }

    @Test
    fun everyRepositoryCallRunsOnTheWorkDispatcher() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val workDispatcher = StandardTestDispatcher(testScheduler)
        val repository = FakeRoomsRepository()
        val viewModel = RoomsViewModel(repository, fixedClock, workDispatcher)

        advanceUntilIdle()

        assertTrue(repository.callContexts.isNotEmpty())
        assertTrue(repository.callContexts.all { it.second == workDispatcher })
        assertTrue(repository.callContexts.none { it.second == Dispatchers.Main })
    }
}

private val timelineClass = RoomClass(
    startMin = 540u,
    endMin = 600u,
    module = "TEST101",
    lecturer = "Synthetic lecturer",
)

private val rooms = listOf(
    RoomAvailability(
        room = "ROOM-A",
        status = "vacant_now",
        untilMin = 660u,
        durationMinutes = 60u,
        currentModule = null,
        lecturer = null,
        classes = listOf(timelineClass),
    ),
    RoomAvailability(
        room = "ROOM-B",
        status = "occupied_now",
        untilMin = 600u,
        durationMinutes = 0u,
        currentModule = "TEST201",
        lecturer = "Another lecturer",
        classes = emptyList(),
    ),
)

private val roomsWithUnknown = rooms + RoomAvailability(
    room = "ROOM-UNKNOWN",
    status = "unknown",
    untilMin = null,
    durationMinutes = null,
    currentModule = null,
    lecturer = null,
    classes = listOf(timelineClass),
)

private val campusSnapshot = CampusSnapshot(
    classes = listOf(
        CampusClass(
            intake = "INTAKE-TEST",
            modid = "TEST101",
            moduleName = "Synthetic module",
            day = "Tue",
            location = "TEST-CAMPUS",
            room = "ROOM-A",
            lecturer = "Synthetic lecturer",
            timeFrom = "09:00",
            timeTo = "10:00",
            timeFromIso = null,
            timeToIso = null,
        ),
    ),
    etag = null,
    lastModified = null,
    fromCache = true,
    cacheError = null,
)

private data class AvailabilityRequest(
    val day: String,
    val nowMinute: UInt,
    val block: String,
    val duration: String,
    val query: String,
)

private class RoomsEngineException(private val errorCode: String) : EngineException(NoHandle) {
    override fun code(): String = errorCode
}

private class FakeRoomsRepository(
    private val cachedSnapshot: CampusSnapshot = campusSnapshot,
    private val freshSnapshot: CampusSnapshot = campusSnapshot.copy(
        fromCache = false,
        cacheError = null,
    ),
    var availabilities: List<RoomAvailability> = rooms,
    private val freshGate: CompletableDeferred<Unit>? = null,
    private val failRefresh: Boolean = false,
    private val refreshErrorCode: String = "network",
    private val failInitialCampus: Boolean = false,
) : ApuRepository {
    val callContexts = mutableListOf<Pair<String, CoroutineContext?>>()
    val campusRequests = mutableListOf<Boolean>()
    val availabilityRequests = mutableListOf<AvailabilityRequest>()

    override suspend fun loadConfig(): EngineConfig = error("rooms tests do not load config")

    override suspend fun saveConfig(config: EngineConfig) = error("rooms tests do not save config")

    override suspend fun syncProfile(tp: String): Profile = error("rooms tests do not sync profiles")

    override suspend fun cachedTimetable(
        intake: String,
        group: String,
        week: String,
    ): TimetableSnapshot? = error("rooms tests do not read timetables")

    override suspend fun refreshTimetable(
        intake: String,
        group: String,
        week: String,
    ): TimetableSnapshot = error("rooms tests do not refresh timetables")

    override suspend fun cachedExams(intake: String): ExamSnapshot? = null

    override suspend fun refreshExams(intake: String): ExamSnapshot = error("rooms tests do not refresh exams")

    override suspend fun campusSchedule(forceRefresh: Boolean): CampusSnapshot {
        record("campusSchedule")
        campusRequests += forceRefresh
        if (!forceRefresh && failInitialCampus) throw RoomsEngineException("network")
        if (forceRefresh) {
            freshGate?.await()
            if (failRefresh) throw RoomsEngineException(refreshErrorCode)
        }
        return if (forceRefresh) freshSnapshot else cachedSnapshot
    }

    override suspend fun roomAvailabilities(
        day: String,
        nowMinute: UInt,
        block: String,
        duration: String,
        query: String,
    ): List<RoomAvailability> {
        record("roomAvailabilities")
        availabilityRequests += AvailabilityRequest(day, nowMinute, block, duration, query)
        return availabilities
    }

    override suspend fun dailySnapshot(
        classes: List<TimetableClass>,
        exams: List<Exam>,
        week: String,
        now: String,
        freshness: Freshness,
    ): DailySnapshot = error("rooms tests do not build daily snapshots")

    override suspend fun nextClass(now: String): ClassEvent? = error("rooms tests do not select classes")

    override fun close() = Unit

    private suspend fun record(name: String) {
        callContexts += name to currentCoroutineContext()[ContinuationInterceptor]
    }
}
