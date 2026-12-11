package com.bdhackers.aputui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.navigation.compose.rememberNavController
import com.bdhackers.aputui.attendance.AttendanceSigner
import com.bdhackers.aputui.attendance.AttendanceSource
import com.bdhackers.aputui.attendance.AttendanceSummary
import com.bdhackers.aputui.attendance.AttendanceViewModel
import com.bdhackers.aputui.attendance.SignResult
import com.bdhackers.aputui.auth.AuthApi
import com.bdhackers.aputui.auth.AuthSession
import com.bdhackers.aputui.auth.HttpTransport
import com.bdhackers.aputui.data.ApuRepository
import com.bdhackers.aputui.engine.CampusClass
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
import com.bdhackers.aputui.exams.ExamsViewModel
import com.bdhackers.aputui.navigation.AppNavigation
import com.bdhackers.aputui.navigation.PrimaryNavigation
import com.bdhackers.aputui.profile.ProfileViewModel
import com.bdhackers.aputui.profile.QuickLookupViewModel
import com.bdhackers.aputui.profile.SavedIntake
import com.bdhackers.aputui.profile.SavedLookupStore
import com.bdhackers.aputui.rooms.RoomsViewModel
import com.bdhackers.aputui.schedule.TimetableViewModel
import com.bdhackers.aputui.schedule.ShuttleStopStore
import com.bdhackers.aputui.today.TodayViewModel
import com.bdhackers.aputui.ui.theme.ApuCompanionTheme
import com.bdhackers.aputui.updates.ManifestFetcher
import com.bdhackers.aputui.updates.SharedPreferencesUpdateStore
import com.bdhackers.aputui.updates.UpdateController
import com.bdhackers.aputui.updates.UpdateDownloader
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi")
class NavigationTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun tabLabelsStayShortOnOneLineAtTwoTimesFontScale() {
        composeRule.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(LocalDensity.current.density, 2f),
            ) {
                ApuCompanionTheme {
                    PrimaryNavigation(
                        currentRoute = "attendance",
                        navController = rememberNavController(),
                    )
                }
            }
        }

        val labels = listOf("Today", "Time", "Exams", "Rooms", "Profile", "Attend")
        labels.forEach { label ->
            composeRule.onNodeWithText(label)
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)

            val layouts = mutableListOf<TextLayoutResult>()
            composeRule.onNodeWithText(label, useUnmergedTree = true)
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            assertEquals(label + " should not break mid-word", 1, layouts.first().lineCount)
        }
        composeRule.onAllNodesWithText("Attendance").assertCountEquals(0)
    }

    @Test
    fun tappingARoomChipInTheAppOpensTheRoomPaneAndShowAllClassesClosesIt() {
        val repository = NavigationFakeRepository()
        val clock = Clock.fixed(Instant.parse("2026-11-30T02:00:00Z"), ZoneOffset.UTC)
        val dispatcher = Dispatchers.Unconfined
        val session = AuthSession()
        val attendanceSource = object : AttendanceSource {
            override fun cachedSummary(): AttendanceSummary? = null
            override suspend fun refreshSummary(): AttendanceSummary = AttendanceSummary()
        }
        val store = object : SavedLookupStore {
            override fun load(): List<SavedIntake> = emptyList()
            override fun save(code: String, group: String?) = Unit
            override fun remove(code: String) = Unit
            override fun clear() = Unit
        }
        val transport = object : HttpTransport {
            override suspend fun get(url: String, headers: Map<String, String>): String =
                error("navigation test must not hit the network")

            override suspend fun post(url: String, body: String, headers: Map<String, String>): String =
                error("navigation test must not hit the network")
        }

        composeRule.setContent {
            ApuCompanionTheme {
                AppNavigation(
                    profileViewModel = ProfileViewModel(repository),
                    todayViewModel = TodayViewModel(repository, clock, dispatcher),
                    timetableViewModel = TimetableViewModel(repository, clock, dispatcher),
                    examsViewModel = ExamsViewModel(repository, clock, dispatcher),
                    roomsViewModel = RoomsViewModel(repository, clock, dispatcher),
                    attendanceViewModel = AttendanceViewModel(
                        source = attendanceSource,
                        signer = AttendanceSigner { Result.success(SignResult()) },
                        session = session,
                        workDispatcher = dispatcher,
                    ),
                    authApi = AuthApi(transport, session),
                    studentLookupViewModel = QuickLookupViewModel(
                        repository = repository,
                        clock = clock,
                        store = store,
                        workDispatcher = dispatcher,
                    ),
shuttleStopStore = object : ShuttleStopStore {
                        override fun load(): String? = null
                        override fun save(stop: String) = Unit
                        override fun clear() = Unit
                    },
                    updateController = UpdateController(
                        store = SharedPreferencesUpdateStore(
                            androidx.test.core.app.ApplicationProvider.getApplicationContext(),
                        ),
                        manifestFetcher = ManifestFetcher {
                            error("navigation test must not hit the network")
                        },
                        downloader = object : UpdateDownloader {
                            override fun download(
                                url: String,
                                expectedSize: Long,
                                expectedSha256: String,
                                destFile: File,
                                onProgress: (Long) -> Unit,
                            ): Boolean = false
                        },
                        updateDir = File("build/update-navigation-test"),
                        updatesEnabled = false,
                    ),
                )
            }
        }

        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText("Time").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Time").performClick()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithContentDescription("Room TEST-ROOM schedule")
                .fetchSemanticsNodes()
                .isNotEmpty()
        }

        composeRule.onNodeWithContentDescription("Room TEST-ROOM schedule").performClick()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText("Show all classes")
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
        composeRule.onNodeWithText("Room TEST-ROOM · Mon").assertIsDisplayed()

        composeRule.onNodeWithText("Show all classes").performClick()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithContentDescription("Room TEST-ROOM schedule")
                .fetchSemanticsNodes()
                .size == 1
        }
        composeRule.onNodeWithText("Timetable").assertIsDisplayed()
    }
}

private class NavigationFakeRepository : ApuRepository {
    private val config = EngineConfig(
        tp = "TP-TEST",
        intake = "INTAKE-TEST",
        group = "GROUP-TEST",
        availableIntakes = listOf("INTAKE-TEST"),
    )

    override suspend fun loadConfig(): EngineConfig = config

    override suspend fun saveConfig(config: EngineConfig) = Unit

    override suspend fun syncProfile(tp: String): Profile = error("not used")

    override suspend fun cachedTimetable(
        intake: String,
        group: String,
        week: String,
    ): TimetableSnapshot = navigationTimetable.copy(fromCache = true)

    override suspend fun refreshTimetable(
        intake: String,
        group: String,
        week: String,
    ): TimetableSnapshot = navigationTimetable.copy(fromCache = false)

    override suspend fun cachedExams(intake: String): ExamSnapshot? = null

    override suspend fun refreshExams(intake: String): ExamSnapshot = navigationExams

    override suspend fun campusSchedule(forceRefresh: Boolean): CampusSnapshot = navigationCampus

    override suspend fun roomAvailabilities(
        day: String,
        nowMinute: UInt,
        block: String,
        duration: String,
        query: String,
    ): List<RoomAvailability> = emptyList()

    override suspend fun dailySnapshot(
        classes: List<TimetableClass>,
        exams: List<Exam>,
        week: String,
        now: String,
        freshness: Freshness,
    ): DailySnapshot = DailySnapshot(
        nextClass = null,
        todayClasses = emptyList(),
        nextExam = null,
        unknownExams = 0u,
        timetableAgeSeconds = null,
        examAgeSeconds = null,
    )

    override suspend fun nextClass(now: String): ClassEvent? = null

    override fun close() = Unit
}

private val navigationMondayClass = TimetableClass(
    date = "Mon, 30-Nov-2026",
    time = "09:00 - 10:00",
    room = "TEST-ROOM",
    loc = "TEST-CAMPUS",
    module = "TEST101",
    lecturer = "Synthetic lecturer",
    weekday = "MON",
)

private val navigationTimetable = TimetableSnapshot(
    classes = listOf(navigationMondayClass),
    refreshedAt = "2026-11-30T08:00:00+08:00",
    fromCache = true,
    stale = false,
)

private val navigationExams = ExamSnapshot(
    exams = emptyList(),
    refreshedAt = "2026-11-30T08:00:00+08:00",
    fromCache = false,
    stale = false,
)

private val navigationCampus = CampusSnapshot(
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
    ),
    etag = null,
    lastModified = null,
    fromCache = true,
    cacheError = null,
)
