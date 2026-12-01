package com.bdhackers.aputui

import com.bdhackers.aputui.data.ApuRepository
import com.bdhackers.aputui.engine.CampusSnapshot
import com.bdhackers.aputui.engine.ClassEvent
import com.bdhackers.aputui.engine.DailySnapshot
import com.bdhackers.aputui.engine.EngineConfig
import com.bdhackers.aputui.engine.Exam
import com.bdhackers.aputui.engine.ExamSnapshot
import com.bdhackers.aputui.engine.Freshness
import com.bdhackers.aputui.engine.Profile
import com.bdhackers.aputui.engine.RoomAvailability
import com.bdhackers.aputui.engine.TimetableClass
import com.bdhackers.aputui.engine.TimetableSnapshot
import com.bdhackers.aputui.profile.ProfileQuickLookupViewModel
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.coroutines.ContinuationInterceptor
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ProfileQuickLookupTest {
    private val fixedClock = Clock.fixed(Instant.parse("2026-11-25T02:00:00Z"), ZoneOffset.UTC)

    @After
    fun resetMainDispatcher() {
        Dispatchers.resetMain()
    }

    @Test
    fun selectingAnotherIntakeNeverMutatesTheSavedProfile() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val repository = FakeLookupRepository()
        val viewModel = ProfileQuickLookupViewModel(repository, fixedClock, StandardTestDispatcher(testScheduler))
        advanceUntilIdle()

        viewModel.startLookup("INTAKE-OLD")
        advanceUntilIdle()

        val state = viewModel.state.value
        assertTrue(state.isActive)
        assertEquals("INTAKE-OLD", state.intake)
        assertEquals("GROUP-TEST", state.group)
        assertEquals("INTAKE-NEW", state.savedIntake)
        assertEquals(0, repository.saveConfigCalls)
        assertEquals(0, repository.syncProfileCalls)
    }

    @Test
    fun returningToProfileRestoresTheSavedIntakeAndGroup() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val repository = FakeLookupRepository()
        val viewModel = ProfileQuickLookupViewModel(repository, fixedClock, StandardTestDispatcher(testScheduler))
        advanceUntilIdle()

        viewModel.startLookup("INTAKE-OLD")
        assertTrue(viewModel.state.value.isActive)
        viewModel.returnToProfile()

        val state = viewModel.state.value
        assertFalse(state.isActive)
        assertEquals("INTAKE-NEW", state.intake)
        assertEquals("GROUP-TEST", state.group)
        assertEquals(0, repository.saveConfigCalls)
        assertEquals(0, repository.syncProfileCalls)
    }

    @Test
    fun lookupIdentityFallsBackToSavedValuesUntilAProfileIsLoaded() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val viewModel = ProfileQuickLookupViewModel(
            FakeLookupRepository(failLoad = true),
            fixedClock,
            StandardTestDispatcher(testScheduler),
        )

        advanceUntilIdle()

        assertFalse(viewModel.state.value.isLoading)
        assertEquals("Couldn't load your profile. Try again.", viewModel.state.value.error)
        assertEquals("", viewModel.state.value.intake)
        assertEquals("", viewModel.state.value.group)
    }

    @Test
    fun everyRepositoryCallRunsOnTheWorkDispatcher() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val workDispatcher = StandardTestDispatcher(testScheduler)
        val repository = FakeLookupRepository()
        val viewModel = ProfileQuickLookupViewModel(repository, fixedClock, workDispatcher)

        advanceUntilIdle()

        assertTrue(repository.callContexts.isNotEmpty())
        assertTrue(repository.callContexts.all { it.second == workDispatcher })
        assertTrue(repository.callContexts.none { it.second == Dispatchers.Main })
    }
}

private val savedConfig = EngineConfig(
    tp = "TEST-TP",
    intake = "INTAKE-NEW",
    group = "GROUP-TEST",
    availableIntakes = listOf("INTAKE-OLD", "INTAKE-NEW"),
)

private class FakeLookupRepository(
    private val failLoad: Boolean = false,
) : ApuRepository {
    val callContexts = mutableListOf<Pair<String, CoroutineContext?>>()
    var saveConfigCalls = 0
        private set
    var syncProfileCalls = 0
        private set

    override suspend fun loadConfig(): EngineConfig {
        record("loadConfig")
        if (failLoad) error("synthetic load failure")
        return savedConfig
    }

    override suspend fun saveConfig(config: EngineConfig) {
        saveConfigCalls += 1
        error("quick lookup must not save config")
    }

    override suspend fun syncProfile(tp: String): Profile {
        syncProfileCalls += 1
        error("quick lookup must not sync profile")
    }

    override suspend fun cachedTimetable(
        intake: String,
        group: String,
        week: String,
    ): TimetableSnapshot? = null

    override suspend fun refreshTimetable(
        intake: String,
        group: String,
        week: String,
    ): TimetableSnapshot = error("quick lookup does not refresh timetables")

    override suspend fun cachedExams(intake: String): ExamSnapshot? = null

    override suspend fun refreshExams(intake: String): ExamSnapshot = error("quick lookup does not refresh exams")

    override suspend fun campusSchedule(forceRefresh: Boolean): CampusSnapshot =
        error("quick lookup does not read campus schedules")

    override suspend fun roomAvailabilities(
        day: String,
        nowMinute: UInt,
        block: String,
        duration: String,
        query: String,
    ): List<RoomAvailability> = error("quick lookup does not read rooms")

    override suspend fun dailySnapshot(
        classes: List<TimetableClass>,
        exams: List<Exam>,
        week: String,
        now: String,
        freshness: Freshness,
    ): DailySnapshot = error("quick lookup does not build daily snapshots")

    override suspend fun nextClass(now: String): ClassEvent? = error("quick lookup does not select classes")

    override fun close() = Unit

    private suspend fun record(name: String) {
        callContexts += name to currentCoroutineContext()[ContinuationInterceptor]
    }
}
