package com.bdhackers.aputui

import com.bdhackers.aputui.data.ApuRepository
import com.bdhackers.aputui.engine.CampusClass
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
import com.bdhackers.aputui.profile.QuickLookupIdentity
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
    fun intakeCodeLookupSkipsProfileAndShowsTimetableAndExams() = runTest {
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
        assertEquals(listOf(mappedCampusClass), state.classes)
        assertEquals(LookupSection.Timetable, state.section)
        assertTrue(repository.profileQueries.isEmpty())
        assertEquals(listOf("UCFF2511CT"), repository.examQueries)
        assertEquals(1, repository.campusCalls)
        assertEquals(0, repository.saveConfigCalls)
    }

    @Test
    fun openIntakeLoadsWithoutASavedGroup() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val repository = StudentLookupFakeRepository(
            campusClasses = listOf(campusClass, otherCampusClass),
        )
        val viewModel = QuickLookupViewModel(
            repository,
            clock = fixedClock,
            store = FakeSavedLookupStore(),
            workDispatcher = StandardTestDispatcher(testScheduler),
        )

        viewModel.openIntake("   ")
        advanceUntilIdle()
        assertNull(viewModel.state.value.identity)
        assertEquals(0, repository.campusCalls)

        viewModel.openIntake("ucff2511ct")
        advanceUntilIdle()

        val state = viewModel.state.value
        assertEquals(QuickLookupIdentity(null, "UCFF2511CT", ""), state.identity)
        assertEquals("UCFF2511CT", state.query)
        assertEquals(listOf(mappedCampusClass), state.classes)
        assertTrue(repository.timetableQueries.isEmpty())
        assertEquals(1, repository.campusCalls)
        assertEquals(0, repository.saveConfigCalls)
        assertTrue(state.savedIntakes.isEmpty())
    }

    @Test
    fun openIntakeReplacesAPreviousLookup() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val repository = StudentLookupFakeRepository(
            campusClasses = listOf(campusClass, otherCampusClass),
        )
        val viewModel = QuickLookupViewModel(
            repository,
            clock = fixedClock,
            store = FakeSavedLookupStore(),
            workDispatcher = StandardTestDispatcher(testScheduler),
        )
        viewModel.onQueryChange("tp123456")
        viewModel.lookup()
        advanceUntilIdle()
        assertEquals("tp123456", viewModel.state.value.identity?.tp)

        viewModel.openIntake("UCFF2511CT")
        advanceUntilIdle()

        val state = viewModel.state.value
        assertEquals(QuickLookupIdentity(null, "UCFF2511CT", ""), state.identity)
        assertEquals(listOf(mappedCampusClass), state.classes)
        assertEquals(listOf("INTAKE-B" to "GROUP-B"), repository.timetableQueries)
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
    fun campusTimesAreNormalisedToTwentyFourHour() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val repository = StudentLookupFakeRepository(
            campusClasses = listOf(campusClass.copy(timeFrom = "09:00 AM", timeTo = "11:00 AM")),
        )
        val viewModel = QuickLookupViewModel(
            repository = repository,
            clock = fixedClock,
            store = FakeSavedLookupStore(),
            workDispatcher = StandardTestDispatcher(testScheduler),
        )

        viewModel.onQueryChange("ucff2511ct")
        viewModel.lookup()
        advanceUntilIdle()

        assertEquals("09:00 - 11:00", viewModel.state.value.classes.first().time)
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

    @Test
    fun separatorVariantResolvesToCampusCandidateVerbatim() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val repository = StudentLookupFakeRepository(
            campusClasses = listOf(campusClass.copy(intake = "APU1F2501XX(ISS)", modid = "XX101")),
        )
        val viewModel = QuickLookupViewModel(
            repository,
            clock = fixedClock,
            store = FakeSavedLookupStore(),
            workDispatcher = StandardTestDispatcher(testScheduler),
        )

        viewModel.onQueryChange("apu1f2501xx iss")
        viewModel.lookup()
        advanceUntilIdle()

        val state = viewModel.state.value
        assertEquals("APU1F2501XX(ISS)", state.identity?.intake)
        assertEquals(listOf("XX101"), state.classes.map { it.module })
        assertEquals(listOf("APU1F2501XX(ISS)"), repository.examQueries)
        assertTrue(repository.profileQueries.isEmpty())
        assertEquals(0, repository.saveConfigCalls)
        assertTrue(state.suggestions.isEmpty())
    }

    @Test
    fun unresolvedBareCodeShowsSuffixedSuggestionsAndChipLoadsThem() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val repository = StudentLookupFakeRepository(
            campusClasses = listOf(
                campusClass.copy(intake = "APU1F2501XX(BIS)", modid = "BIS101"),
                campusClass.copy(intake = "APU1F2501XX(ISS)", modid = "ISS101"),
            ),
        )
        val viewModel = QuickLookupViewModel(
            repository,
            clock = fixedClock,
            store = FakeSavedLookupStore(),
            workDispatcher = StandardTestDispatcher(testScheduler),
        )

        viewModel.onQueryChange("APU1F2501XX")
        viewModel.lookup()
        advanceUntilIdle()

        var state = viewModel.state.value
        assertEquals("APU1F2501XX", state.identity?.intake)
        assertTrue(state.classes.isEmpty())
        assertEquals(
            listOf("APU1F2501XX(BIS)", "APU1F2501XX(ISS)"),
            state.suggestions,
        )

        viewModel.useIntake(state.suggestions.first())
        advanceUntilIdle()

        state = viewModel.state.value
        assertEquals("APU1F2501XX(BIS)", state.identity?.intake)
        assertEquals(listOf("BIS101"), state.classes.map { it.module })
        assertEquals("APU1F2501XX(BIS)", repository.examQueries.last())
        assertTrue(state.suggestions.isEmpty())
    }

    @Test
    fun gibberishKeepsLegacyIdentityAndEmptySuggestions() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val repository = StudentLookupFakeRepository()
        val viewModel = QuickLookupViewModel(
            repository,
            clock = fixedClock,
            store = FakeSavedLookupStore(),
            workDispatcher = StandardTestDispatcher(testScheduler),
        )

        viewModel.onQueryChange("ZZZ9999ZZ")
        viewModel.lookup()
        advanceUntilIdle()

        val state = viewModel.state.value
        assertEquals("ZZZ9999ZZ", state.identity?.intake)
        assertTrue(state.classes.isEmpty())
        assertTrue(state.suggestions.isEmpty())
        assertNull(state.error)
        assertEquals(listOf("ZZZ9999ZZ"), repository.examQueries)
    }

    @Test
    fun campusFailureStillResolvesFromSavedPool() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val repository = StudentLookupFakeRepository(failCampus = true)
        val viewModel = QuickLookupViewModel(
            repository,
            clock = fixedClock,
            store = FakeSavedLookupStore(listOf(SavedIntake("APU1F2501XX(ISS)", null))),
            workDispatcher = StandardTestDispatcher(testScheduler),
        )

        viewModel.onQueryChange("apu1f2501xx iss")
        viewModel.lookup()
        advanceUntilIdle()

        val state = viewModel.state.value
        assertEquals("APU1F2501XX(ISS)", state.identity?.intake)
        assertEquals(listOf("APU1F2501XX(ISS)"), repository.examQueries)
        assertEquals("Couldn't load the timetable. Exams are shown.", state.dataError)
        assertTrue(state.suggestions.isEmpty())
    }

    @Test
    fun campusAndSavedMissKeepsLegacyIdentityAndStillQueriesExams() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val repository = StudentLookupFakeRepository(failCampus = true, failLoadConfig = true)
        val viewModel = QuickLookupViewModel(
            repository,
            clock = fixedClock,
            store = FakeSavedLookupStore(),
            workDispatcher = StandardTestDispatcher(testScheduler),
        )

        viewModel.onQueryChange("apu1f2501xx iss")
        viewModel.lookup()
        advanceUntilIdle()

        val state = viewModel.state.value
        assertEquals("APU1F2501XX ISS", state.identity?.intake)
        assertEquals(listOf("APU1F2501XX ISS"), repository.examQueries)
        assertTrue(state.suggestions.isEmpty())
    }

    @Test
    fun tpModeIsNeverCanonicalisedOrSuggested() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val repository = StudentLookupFakeRepository()
        val viewModel = QuickLookupViewModel(
            repository,
            clock = fixedClock,
            // Key-collides with the profile intake INTAKE-B (key INTAKEB): TP mode must ignore it.
            store = FakeSavedLookupStore(listOf(SavedIntake("INTAKE B", null))),
            workDispatcher = StandardTestDispatcher(testScheduler),
        )

        viewModel.onQueryChange("tp123456")
        viewModel.lookup()
        advanceUntilIdle()

        val state = viewModel.state.value
        assertEquals("INTAKE-B", state.identity?.intake)
        assertEquals(listOf("INTAKE-B" to "GROUP-B"), repository.timetableQueries)
        assertTrue(state.suggestions.isEmpty())
    }

    @Test
    fun selectingAnotherIntakeClearsSuggestions() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val repository = StudentLookupFakeRepository(
            campusClasses = listOf(
                campusClass.copy(intake = "APU1F2501XX(ISS)", modid = "ISS101"),
            ),
        )
        val viewModel = QuickLookupViewModel(
            repository,
            clock = fixedClock,
            store = FakeSavedLookupStore(),
            workDispatcher = StandardTestDispatcher(testScheduler),
        )
        viewModel.onQueryChange("APU1F2501XX")
        viewModel.lookup()
        advanceUntilIdle()
        assertEquals(listOf("APU1F2501XX(ISS)"), viewModel.state.value.suggestions)

        viewModel.selectIntake("APU1F2501XX(ISS)")
        advanceUntilIdle()

        val state = viewModel.state.value
        assertEquals("APU1F2501XX(ISS)", state.identity?.intake)
        assertTrue(state.suggestions.isEmpty())
    }

    @Test
    fun suggestionsAreClearedByClearOpenIntakeQueryChangeAndFreshLookup() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val repository = StudentLookupFakeRepository(
            campusClasses = listOf(
                campusClass,
                campusClass.copy(intake = "APU1F2501XX(ISS)", modid = "ISS101"),
            ),
        )
        val viewModel = QuickLookupViewModel(
            repository,
            clock = fixedClock,
            store = FakeSavedLookupStore(),
            workDispatcher = StandardTestDispatcher(testScheduler),
        )
        viewModel.onQueryChange("APU1F2501XX")
        viewModel.lookup()
        advanceUntilIdle()
        assertEquals(listOf("APU1F2501XX(ISS)"), viewModel.state.value.suggestions)

        viewModel.onQueryChange("APU")
        assertTrue(viewModel.state.value.suggestions.isEmpty())

        viewModel.clear()
        assertTrue(viewModel.state.value.suggestions.isEmpty())
        assertNull(viewModel.state.value.identity)

        viewModel.onQueryChange("APU1F2501XX")
        viewModel.lookup()
        advanceUntilIdle()
        assertEquals(listOf("APU1F2501XX(ISS)"), viewModel.state.value.suggestions)

        viewModel.openIntake("UCFF2511CT")
        advanceUntilIdle()
        assertTrue(viewModel.state.value.suggestions.isEmpty())

        viewModel.lookup()
        advanceUntilIdle()
        assertTrue(viewModel.state.value.suggestions.isEmpty())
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

private val campusClass = CampusClass(
    intake = "UCFF2511CT",
    modid = "CAMPUS101",
    moduleName = "Synthetic campus class",
    day = "MONDAY",
    location = "MAIN CAMPUS",
    room = "A-01-01",
    lecturer = "TEST LECTURER",
    timeFrom = "09:00",
    timeTo = "11:00",
    timeFromIso = null,
    timeToIso = null,
)

private val otherCampusClass = campusClass.copy(intake = "OTHER-INTAKE", modid = "OTHER999")

private val mappedCampusClass = TimetableClass(
    date = "",
    time = "09:00 - 11:00",
    room = "A-01-01",
    loc = "MAIN CAMPUS",
    module = "CAMPUS101",
    lecturer = "TEST LECTURER",
    weekday = "MON",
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
    private val campusClasses: List<CampusClass> = listOf(campusClass, otherCampusClass),
    private val config: EngineConfig = EngineConfig(tp = "", intake = "", group = "", availableIntakes = emptyList()),
    private val failCampus: Boolean = false,
    private val failLoadConfig: Boolean = false,
) : ApuRepository {
    val profileQueries = mutableListOf<String>()
    val timetableQueries = mutableListOf<Pair<String, String>>()
    val examQueries = mutableListOf<String>()
    var saveConfigCalls = 0
        private set
    var campusCalls = 0
        private set

    override suspend fun loadConfig(): EngineConfig {
        if (failLoadConfig) throw IllegalStateException("no config")
        return config
    }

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

    override suspend fun campusSchedule(forceRefresh: Boolean): CampusSnapshot {
        campusCalls += 1
        if (failCampus) throw IllegalStateException("campus unavailable")
        return CampusSnapshot(
            classes = campusClasses,
            etag = null,
            lastModified = null,
            fromCache = false,
            cacheError = null,
        )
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
}
