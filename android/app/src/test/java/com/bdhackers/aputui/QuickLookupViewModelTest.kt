package com.bdhackers.aputui

import com.bdhackers.aputui.data.ApuRepository
import com.bdhackers.aputui.engine.CampusSnapshot
import com.bdhackers.aputui.engine.ClassEvent
import com.bdhackers.aputui.engine.DailySnapshot
import com.bdhackers.aputui.engine.EngineConfig
import com.bdhackers.aputui.engine.Exam
import com.bdhackers.aputui.engine.ExamSnapshot
import com.bdhackers.aputui.engine.Freshness
import com.bdhackers.aputui.engine.NoHandle
import com.bdhackers.aputui.engine.Profile
import com.bdhackers.aputui.engine.RoomAvailability
import com.bdhackers.aputui.engine.TimetableClass
import com.bdhackers.aputui.engine.TimetableSnapshot
import com.bdhackers.aputui.profile.LookupSection
import com.bdhackers.aputui.profile.QuickLookupViewModel
import com.bdhackers.aputui.profile.SavedIntake
import com.bdhackers.aputui.profile.SavedLookupStore
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
class QuickLookupViewModelTest {
    @After
    fun resetMainDispatcher() {
        Dispatchers.resetMain()
    }

    @Test
    fun tpLookupResolvesLatestIntakeAndLoadsTimetableAndExams() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val repository = StudentLookupFakeRepository()
        val viewModel = QuickLookupViewModel(
            repository,
            clock = fixedClock,
            store = FakeSavedLookupStore(),
            workDispatcher = StandardTestDispatcher(testScheduler),
        )

        viewModel.onQueryChange("tp123456")
        viewModel.lookup()
        advanceUntilIdle()

        val state = viewModel.state.value
        assertEquals("tp123456", state.identity?.tp)
        assertEquals("INTAKE-B", state.identity?.intake)
        assertEquals("GROUP-B", state.identity?.group)
        assertEquals(listOf("INTAKE-A", "INTAKE-B"), state.availableIntakes)
        assertEquals(listOf(scienceClass), state.classes)
        assertEquals("2026-11-23", state.week)
        assertEquals(listOf(upcomingExam), state.upcomingExams)
        assertEquals(LookupSection.Timetable, state.section)
        assertEquals(listOf("tp123456"), repository.profileQueries)
        assertEquals(listOf("INTAKE-B" to "GROUP-B"), repository.timetableQueries)
        assertEquals(listOf("INTAKE-B"), repository.examQueries)
        assertEquals(0, repository.saveConfigCalls)
        assertNull(state.error)
    }

    @Test
    fun intakeCodeLookupSkipsProfileAndShowsExamsOnly() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val repository = StudentLookupFakeRepository()
        val viewModel = QuickLookupViewModel(
            repository,
            clock = fixedClock,
            store = FakeSavedLookupStore(),
            workDispatcher = StandardTestDispatcher(testScheduler),
        )

        viewModel.onQueryChange("ucff2511ct")
        viewModel.lookup()
        advanceUntilIdle()

        val state = viewModel.state.value
        assertNull(state.identity?.tp)
        assertEquals("UCFF2511CT", state.identity?.intake)
        assertEquals("", state.identity?.group)
        assertTrue(state.classes.isEmpty())
        assertEquals(LookupSection.Exams, state.section)
        assertTrue(repository.profileQueries.isEmpty())
        assertEquals(listOf("UCFF2511CT"), repository.examQueries)
        assertEquals(0, repository.saveConfigCalls)
    }

    @Test
    fun blankQueryShowsErrorWithoutRepositoryCalls() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val repository = StudentLookupFakeRepository()
        val viewModel = QuickLookupViewModel(
            repository,
            clock = fixedClock,
            store = FakeSavedLookupStore(),
            workDispatcher = StandardTestDispatcher(testScheduler),
        )

        viewModel.onQueryChange("   ")
        viewModel.lookup()
        advanceUntilIdle()

        assertEquals("Enter a TP number or intake code.", viewModel.state.value.error)
        assertTrue(repository.profileQueries.isEmpty())
        assertTrue(repository.examQueries.isEmpty())
    }

    @Test
    fun selectingAnotherIntakeReloadsWithoutSavingConfig() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val repository = StudentLookupFakeRepository()
        val viewModel = QuickLookupViewModel(
            repository,
            clock = fixedClock,
            store = FakeSavedLookupStore(),
            workDispatcher = StandardTestDispatcher(testScheduler),
        )
        viewModel.onQueryChange("tp123456")
        viewModel.lookup()
        advanceUntilIdle()

        viewModel.selectIntake("INTAKE-A")
        advanceUntilIdle()

        assertEquals("INTAKE-A", viewModel.state.value.identity?.intake)
        assertEquals(
            listOf("INTAKE-B" to "GROUP-B", "INTAKE-A" to "GROUP-B"),
            repository.timetableQueries,
        )
        assertEquals(0, repository.saveConfigCalls)
    }

    @Test
    fun failedProfileLookupShowsErrorAndNoData() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val repository = StudentLookupFakeRepository(failProfile = true)
        val viewModel = QuickLookupViewModel(
            repository,
            clock = fixedClock,
            store = FakeSavedLookupStore(),
            workDispatcher = StandardTestDispatcher(testScheduler),
        )

        viewModel.onQueryChange("TP-unknown")
        viewModel.lookup()
        advanceUntilIdle()

        assertNull(viewModel.state.value.identity)
        assertEquals(
            "Couldn't find that TP or intake. Check it and try again.",
            viewModel.state.value.error,
        )
        assertTrue(repository.examQueries.isEmpty())
    }

    @Test
    fun clearResetsThePreview() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val repository = StudentLookupFakeRepository()
        val viewModel = QuickLookupViewModel(
            repository,
            clock = fixedClock,
            store = FakeSavedLookupStore(),
            workDispatcher = StandardTestDispatcher(testScheduler),
        )
        viewModel.onQueryChange("tp123456")
        viewModel.lookup()
        advanceUntilIdle()
        assertFalse(viewModel.state.value.identity == null)

        viewModel.clear()

        assertEquals("", viewModel.state.value.query)
        assertNull(viewModel.state.value.identity)
        assertTrue(viewModel.state.value.classes.isEmpty())
    }

    @Test
    fun savedIntakesAreLoadedAndCanBeRemoved() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val store = FakeSavedLookupStore(listOf(SavedIntake("UCFF2511CT", null), SavedIntake("TP050223", null)))
        val viewModel = QuickLookupViewModel(
            repository = StudentLookupFakeRepository(),
            clock = fixedClock,
            store = store,
            workDispatcher = StandardTestDispatcher(testScheduler),
        )

        assertEquals(listOf(SavedIntake("TP050223", null), SavedIntake("UCFF2511CT", null)), viewModel.state.value.savedIntakes)

        viewModel.removeIntake("TP050223")

        assertEquals(listOf(SavedIntake("UCFF2511CT", null)), viewModel.state.value.savedIntakes)
        assertEquals(listOf(SavedIntake("UCFF2511CT", null)), store.load())
    }

    @Test
    fun savingCurrentIntakeKeepsItForLaterLookups() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val store = FakeSavedLookupStore()
        val repository = StudentLookupFakeRepository()
        val viewModel = QuickLookupViewModel(
            repository = repository,
            clock = fixedClock,
            store = store,
            workDispatcher = StandardTestDispatcher(testScheduler),
        )
        viewModel.onQueryChange("tp123456")
        viewModel.lookup()
        advanceUntilIdle()

        viewModel.saveCurrentIntake()

        assertEquals(listOf(SavedIntake("INTAKE-B", "GROUP-B")), viewModel.state.value.savedIntakes)

        viewModel.clear()
        viewModel.useIntake("INTAKE-B")
        advanceUntilIdle()

        assertEquals("INTAKE-B", viewModel.state.value.query)
        assertEquals("INTAKE-B", viewModel.state.value.identity?.intake)
        assertEquals("GROUP-B", viewModel.state.value.identity?.group)
        assertEquals(listOf(scienceClass), viewModel.state.value.classes)
        assertEquals(2, repository.examQueries.count { it == "INTAKE-B" })
        assertEquals(0, repository.saveConfigCalls)
    }
}

private val fixedClock = Clock.fixed(Instant.parse("2026-11-25T02:00:00Z"), ZoneOffset.UTC)

private val scienceClass = TimetableClass(
    date = "2026-11-25",
    time = "10:45 - 12:45",
    room = "B-06-05",
    loc = "B-06-05",
    module = "TEST101",
    lecturer = "TEST LECTURER",
    weekday = "WED",
)

private val upcomingExam = Exam(
    endDate = null,
    since = "2026-12-10T09:00:00+08:00",
    until = "2026-12-10T11:00:00+08:00",
    module = "TEST201",
    subject = "Synthetic lookup exam",
    venue = "TEST-VENUE",
    resultDate = null,
)

private class FakeSavedLookupStore(initial: List<SavedIntake> = emptyList()) : SavedLookupStore {
    private val entries = initial.associateTo(mutableMapOf()) { it.code to it.group }

    override fun load(): List<SavedIntake> = entries.map { SavedIntake(it.key, it.value) }.sortedBy { it.code }

    override fun save(code: String, group: String?) {
        if (code.isNotBlank()) entries[code.trim().uppercase()] = group
    }

    override fun remove(code: String) {
        entries -= code.trim().uppercase()
    }

    override fun clear() {
        entries.clear()
    }
}

private class StudentLookupFakeRepository(
    private val failProfile: Boolean = false,
) : ApuRepository {
    val profileQueries = mutableListOf<String>()
    val timetableQueries = mutableListOf<Pair<String, String>>()
    val examQueries = mutableListOf<String>()
    var saveConfigCalls = 0
        private set

    override suspend fun loadConfig(): EngineConfig = error("not used")

    override suspend fun saveConfig(config: EngineConfig) {
        saveConfigCalls += 1
    }

    override suspend fun syncProfile(tp: String): Profile {
        profileQueries += tp
        if (failProfile) throw IllegalStateException("not found")
        return Profile(intakes = listOf("INTAKE-A", "INTAKE-B"), group = "GROUP-B")
    }

    override suspend fun cachedTimetable(intake: String, group: String, week: String): TimetableSnapshot? = null

    override suspend fun refreshTimetable(intake: String, group: String, week: String): TimetableSnapshot {
        timetableQueries += intake to group
        return TimetableSnapshot(
            classes = listOf(scienceClass),
            refreshedAt = "2026-11-25T10:00:00+08:00",
            fromCache = false,
            stale = false,
        )
    }

    override suspend fun cachedExams(intake: String): ExamSnapshot? = null

    override suspend fun refreshExams(intake: String): ExamSnapshot {
        examQueries += intake
        return ExamSnapshot(
            exams = listOf(upcomingExam),
            refreshedAt = "2026-11-25T10:00:00+08:00",
            fromCache = false,
            stale = false,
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
    ): DailySnapshot = error("not used")

    override suspend fun nextClass(now: String): ClassEvent? = error("not used")

    override fun close() = Unit
}
