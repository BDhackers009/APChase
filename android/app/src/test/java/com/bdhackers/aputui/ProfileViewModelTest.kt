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
import com.bdhackers.aputui.profile.ProfileViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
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
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ProfileViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setMainDispatcher() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun resetMainDispatcher() {
        Dispatchers.resetMain()
    }

    @Test
    fun freshInstallLoadsAnUnconfiguredProfile() = runTest(dispatcher) {
        val viewModel = ProfileViewModel(FakeRepository())

        assertTrue(viewModel.state.value.isLoading)
        advanceUntilIdle()

        assertFalse(viewModel.state.value.isLoading)
        assertFalse(viewModel.state.value.hasProfile)
        assertEquals("", viewModel.state.value.tp)
        assertNull(viewModel.state.value.loadError)
    }

    @Test
    fun blankTpShowsValidationWithoutSyncing() = runTest(dispatcher) {
        val repository = FakeRepository()
        val viewModel = ProfileViewModel(repository)
        advanceUntilIdle()

        viewModel.onTpChange("   ")
        viewModel.continueWithTp()
        advanceUntilIdle()

        assertEquals("Enter your TP number.", viewModel.state.value.tpError)
        assertNull(repository.syncedTp)
        assertFalse(viewModel.state.value.hasProfile)
    }

    @Test
    fun successfulSyncTrimsTpAndSavesLatestIntakeAndGroup() = runTest(dispatcher) {
        val repository = FakeRepository()
        val viewModel = ProfileViewModel(repository)
        advanceUntilIdle()

        viewModel.onTpChange("  TEST-TP  ")
        viewModel.continueWithTp()
        advanceUntilIdle()

        assertEquals("TEST-TP", repository.syncedTp)
        val saved = requireNotNull(repository.savedConfig)
        assertEquals("TEST-TP", saved.tp)
        assertEquals("INTAKE-NEW", saved.intake)
        assertEquals("GROUP-TEST", saved.group)
        assertEquals(listOf("INTAKE-OLD", "INTAKE-NEW"), saved.availableIntakes)
        assertTrue(viewModel.state.value.hasProfile)
        assertFalse(viewModel.state.value.isSaving)
        assertNull(viewModel.state.value.syncError)
    }

    @Test
    fun tpCannotChangeDuringSyncAndSavedValueIsNotWrittenBack() = runTest(dispatcher) {
        val saveGate = CompletableDeferred<Unit>()
        val repository = FakeRepository(saveGate = saveGate)
        val viewModel = ProfileViewModel(repository)
        advanceUntilIdle()

        viewModel.onTpChange("TEST-TP")
        viewModel.continueWithTp()
        runCurrent()
        assertTrue(viewModel.state.value.isSaving)

        viewModel.onTpChange("OTHER-TP")
        assertEquals("TEST-TP", viewModel.state.value.tp)

        saveGate.complete(Unit)
        advanceUntilIdle()
        assertEquals("TEST-TP", viewModel.state.value.tp)
        assertEquals("TEST-TP", repository.savedConfig?.tp)
    }

    @Test
    fun syncFailureKeepsOnboardingAndShowsSafeError() = runTest(dispatcher) {
        val repository = FakeRepository(
            syncResult = Result.failure(IllegalStateException("synthetic upstream failure")),
        )
        val viewModel = ProfileViewModel(repository)
        advanceUntilIdle()

        viewModel.onTpChange("TEST-TP")
        viewModel.continueWithTp()
        advanceUntilIdle()

        assertFalse(viewModel.state.value.hasProfile)
        assertFalse(viewModel.state.value.isSaving)
        assertEquals(
            "Couldn't sync your profile. Check your connection and try again.",
            viewModel.state.value.syncError,
        )
        assertNull(repository.savedConfig)
    }

    @Test
    fun saveFailureDoesNotClaimOnboardingIsComplete() = runTest(dispatcher) {
        val repository = FakeRepository(
            saveResult = Result.failure(IllegalStateException("synthetic save failure")),
        )
        val viewModel = ProfileViewModel(repository)
        advanceUntilIdle()

        viewModel.onTpChange("TEST-TP")
        viewModel.continueWithTp()
        advanceUntilIdle()

        assertFalse(viewModel.state.value.hasProfile)
        assertEquals(
            "Profile synced, but couldn't be saved. Try again.",
            viewModel.state.value.syncError,
        )
    }

    @Test
    fun loadFailureCanBeRetried() = runTest(dispatcher) {
        val repository = FakeRepository(
            loadResult = Result.failure(IllegalStateException("synthetic load failure")),
        )
        val viewModel = ProfileViewModel(repository)
        advanceUntilIdle()

        assertFalse(viewModel.state.value.isLoading)
        assertEquals("Couldn't load your profile. Try again.", viewModel.state.value.loadError)

        repository.loadResult = Result.success(emptyConfig())
        viewModel.retryLoad()
        advanceUntilIdle()

        assertNull(viewModel.state.value.loadError)
        assertFalse(viewModel.state.value.hasProfile)
    }

    @Test
    fun switchingStudentClearsTheSavedProfileAndANewTpRebuildsTheTabs() = runTest(dispatcher) {
        val repository = FakeRepository(loadResult = Result.success(configuredConfig()))
        val viewModel = ProfileViewModel(repository)
        advanceUntilIdle()

        assertTrue(viewModel.switchStudent())

        val saved = requireNotNull(repository.savedConfig)
        assertEquals("", saved.tp)
        assertEquals("", saved.intake)
        assertEquals("", saved.group)
        assertTrue(saved.availableIntakes.isEmpty())

        val cleared = viewModel.state.value
        assertFalse(cleared.hasProfile)
        assertEquals("", cleared.tp)
        assertEquals("", cleared.intake)
        assertEquals("", cleared.group)
        assertEquals(emptyList<String>(), cleared.availableIntakes)
        assertFalse(cleared.isLoading)
        assertNull(cleared.syncError)

        viewModel.onTpChange("NEW-TP")
        viewModel.continueWithTp()
        advanceUntilIdle()

        assertEquals("NEW-TP", repository.savedConfig?.tp)
        assertTrue(viewModel.state.value.hasProfile)
    }

    @Test
    fun failedSwitchKeepsTheProfileAndShowsGuidance() = runTest(dispatcher) {
        val repository = FakeRepository(
            loadResult = Result.success(configuredConfig()),
            saveResult = Result.failure(IllegalStateException("synthetic save failure")),
        )
        val viewModel = ProfileViewModel(repository)
        advanceUntilIdle()

        assertFalse(viewModel.switchStudent())

        assertTrue(viewModel.state.value.hasProfile)
        assertEquals("Couldn't switch student. Try again.", viewModel.state.value.syncError)
        assertNull(repository.savedConfig)
    }

    @Test
    fun editingTpClearsValidationAndPreviousSyncError() = runTest(dispatcher) {
        val repository = FakeRepository(
            syncResult = Result.failure(IllegalStateException("synthetic upstream failure")),
        )
        val viewModel = ProfileViewModel(repository)
        advanceUntilIdle()

        viewModel.continueWithTp()
        advanceUntilIdle()
        viewModel.onTpChange("TEST-TP")

        assertNull(viewModel.state.value.tpError)
        assertNull(viewModel.state.value.syncError)
        assertEquals("TEST-TP", viewModel.state.value.tp)
    }
}

private fun configuredConfig() = EngineConfig(
    tp = "TEST-TP",
    intake = "INTAKE-NEW",
    group = "GROUP-TEST",
    availableIntakes = listOf("INTAKE-OLD", "INTAKE-NEW"),
)

private fun emptyConfig() = EngineConfig(
    tp = "",
    intake = "",
    group = "",
    availableIntakes = emptyList(),
)

private fun syntheticProfile() = Profile(
    intakes = listOf("INTAKE-OLD", "INTAKE-NEW"),
    group = "GROUP-TEST",
)

private class FakeRepository(
    var loadResult: Result<EngineConfig> = Result.success(emptyConfig()),
    private val syncResult: Result<Profile> = Result.success(syntheticProfile()),
    private val saveResult: Result<Unit> = Result.success(Unit),
    private val saveGate: CompletableDeferred<Unit>? = null,
) : ApuRepository {
    var syncedTp: String? = null
        private set
    var savedConfig: EngineConfig? = null
        private set
    var closeCalls = 0
        private set

    override suspend fun loadConfig(): EngineConfig = loadResult.getOrThrow()

    override suspend fun saveConfig(config: EngineConfig) {
        saveGate?.await()
        saveResult.getOrThrow()
        savedConfig = config
    }

    override suspend fun syncProfile(tp: String): Profile {
        syncedTp = tp
        return syncResult.getOrThrow()
    }

    override suspend fun cachedTimetable(intake: String, group: String, week: String): TimetableSnapshot? = null

    override suspend fun refreshTimetable(intake: String, group: String, week: String): TimetableSnapshot =
        error("profile tests do not refresh timetables")

    override suspend fun cachedExams(intake: String): ExamSnapshot? = null

    override suspend fun refreshExams(intake: String): ExamSnapshot = error("profile tests do not refresh exams")

    override suspend fun campusSchedule(forceRefresh: Boolean): CampusSnapshot =
        error("profile tests do not load campus schedules")

    override suspend fun roomAvailabilities(
        day: String,
        nowMinute: UInt,
        block: String,
        duration: String,
        query: String,
    ): List<RoomAvailability> = error("profile tests do not look up rooms")

    override suspend fun dailySnapshot(
        classes: List<TimetableClass>,
        exams: List<Exam>,
        week: String,
        now: String,
        freshness: Freshness,
    ): DailySnapshot = error("profile tests do not build daily snapshots")

    override suspend fun nextClass(now: String): ClassEvent? =
        error("profile tests do not select classes")

    override fun close() {
        closeCalls += 1
    }
}
