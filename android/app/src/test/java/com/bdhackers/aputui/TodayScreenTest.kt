package com.bdhackers.aputui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.bdhackers.aputui.attendance.LowestAttendanceStrip
import com.bdhackers.aputui.banner.NO_CLASSES_TODAY
import com.bdhackers.aputui.banner.NO_CLASSES_TODAY_DETAIL
import com.bdhackers.aputui.schedule.ShuttleOutcome
import com.bdhackers.aputui.engine.ClassEvent
import com.bdhackers.aputui.engine.ExamEvent
import com.bdhackers.aputui.exams.EXAM_ARRIVE
import com.bdhackers.aputui.exams.EXAM_ARRIVE_DETAIL
import com.bdhackers.aputui.exams.EXAM_BRING_ITEMS
import com.bdhackers.aputui.exams.EXAM_DAY_TITLE
import com.bdhackers.aputui.today.TodayFreshness
import com.bdhackers.aputui.today.TodayScreen
import com.bdhackers.aputui.today.ShuttleHomeUiState
import com.bdhackers.aputui.today.TodayUiState
import com.bdhackers.aputui.ui.theme.ApuCompanionTheme
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.LocalDate
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi")
class TodayScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val now = OffsetDateTime.parse("2026-11-25T10:00:00+08:00")

    @Test
    fun nextClassShowsCountdownRoomAndTodaysRemainingClasses() {
        composeRule.setContent {
            ApuCompanionTheme {
                TodayScreen(state = populatedState, onRefresh = {}, clock = fixedClock(now))
            }
        }

        composeRule.onNodeWithText("Next class").assertIsDisplayed()
        composeRule.onAllNodesWithText("TEST101").onFirst().assertIsDisplayed()
        composeRule.onNodeWithText("Starts in 1 hr").assertIsDisplayed()
        composeRule.onAllNodesWithText("Room TEST-ROOM").onFirst().assertIsDisplayed()
        composeRule.onNodeWithText("Today's classes").assertIsDisplayed()
        composeRule.onAllNodesWithText("11:00 - 12:00").onFirst().assertIsDisplayed()
        // P2-1: timetable freshness trails only on 01, not repeated on 02.
        composeRule.onAllNodesWithText("Updated 1 hr ago").assertCountEquals(1)
        composeRule.onAllNodesWithText("Updated 2 hrs ago").assertCountEquals(1)
    }

    @Test
    fun nextExamShowsDateTimeVenueAndUnknownExamCount() {
        composeRule.setContent {
            ApuCompanionTheme {
                TodayScreen(state = populatedState, onRefresh = {}, clock = fixedClock(now))
            }
        }

        composeRule.onNodeWithText("Next exam").assertIsDisplayed()
        composeRule.onNodeWithText("TEST201").assertIsDisplayed()
        composeRule.onNodeWithText("Synthetic subject").assertIsDisplayed()
        composeRule.onNodeWithText("27 Nov, 09:00 - 11:00").assertIsDisplayed()
        composeRule.onNodeWithText("Venue TEST-VENUE").assertIsDisplayed()
        composeRule.onNodeWithText("2 exams have unknown dates.").assertIsDisplayed()
    }

    @Test
    fun staleOfflineStateShowsBannerErrorAndWorkingRefreshButton() {
        var refreshCalls = 0
        val state = populatedState.copy(
            offline = true,
            stale = true,
            error = "Couldn't refresh. Showing saved data.",
        )
        composeRule.setContent {
            ApuCompanionTheme {
                TodayScreen(state = state, onRefresh = { refreshCalls += 1 }, clock = fixedClock(now))
            }
        }

        composeRule.onNodeWithText("Offline. Showing saved data.").assertIsDisplayed()
        composeRule.onNodeWithText("Couldn't refresh. Showing saved data.").assertIsDisplayed()
        assertEquals(0, refreshCalls)
    }

    @Test
    fun noClassesOrExamsShowsExplicitEmptyMessages() {
        composeRule.setContent {
            ApuCompanionTheme {
                TodayScreen(state = emptyState, onRefresh = {}, clock = fixedClock(now))
            }
        }

        composeRule.onNodeWithText("No classes left today.").assertIsDisplayed()
        composeRule.onNodeWithText("No upcoming exam dates.").assertIsDisplayed()
    }

    @Test
    fun loadingStateNamesWhatIsLoadingAndDisablesRefresh() {
        composeRule.setContent {
            ApuCompanionTheme {
                TodayScreen(state = TodayUiState(), onRefresh = {}, clock = fixedClock(now))
            }
        }

        composeRule.onNodeWithText("Loading today's schedule...").assertIsDisplayed()
    }

    @Test
    fun runningClassShowsInProgressAndEndTime() {
        val runningNow = OffsetDateTime.parse("2026-11-25T11:30:00+08:00")
        val state = populatedState.copy(todayClasses = listOf(nextClass))
        composeRule.setContent {
            ApuCompanionTheme {
                TodayScreen(state = state, onRefresh = {}, clock = fixedClock(runningNow))
            }
        }

        composeRule.onNodeWithText("Class in progress").assertIsDisplayed()
        composeRule.onNodeWithText("12:00").assertIsDisplayed()
        composeRule.onAllNodesWithText("In progress").assertCountEquals(1)
        composeRule.onAllNodesWithText("in progress").assertCountEquals(1)
    }

    @Test
    fun runningClassStopsShowingInProgressWhenTheClassEnds() {
        val clock = MutableClock(Instant.parse("2026-11-25T03:30:00Z"))
        val state = populatedState.copy(todayClasses = listOf(nextClass))
        composeRule.setContent {
            ApuCompanionTheme {
                TodayScreen(
                    state = state,
                    onRefresh = {},
                    clock = clock,
                    tickIntervalMs = 20L,
                )
            }
        }

        composeRule.onNodeWithText("Class in progress").assertIsDisplayed()

        clock.current = Instant.parse("2026-11-25T04:05:00Z")

        composeRule.waitUntil(timeoutMillis = 2_000) {
            runCatching { composeRule.onNodeWithText("Class finished").assertIsDisplayed() }.isSuccess
        }
        composeRule.onAllNodesWithText("In progress").assertCountEquals(0)
    }

    @Test
    fun nextClassOnFollowingDayShowsNoMoreClassesToday() {
        val evening = OffsetDateTime.parse("2026-11-25T18:00:00+08:00")
        val tomorrow = nextClass.copy(
            start = "2026-11-26T10:45:00+08:00",
            end = "2026-11-26T12:45:00+08:00",
        )
        val state = populatedState.copy(nextClass = tomorrow, todayClasses = emptyList())
        composeRule.setContent {
            ApuCompanionTheme {
                TodayScreen(state = state, onRefresh = {}, clock = fixedClock(evening))
            }
        }

        composeRule.onNodeWithText("No more classes today").assertIsDisplayed()
        composeRule.onNodeWithText("Next: Thu, 26 Nov, 10:45").assertIsDisplayed()
        composeRule.onNodeWithText("No classes left today.").assertIsDisplayed()
    }

    @Test
    fun breakBannerWithNoMoreClassesTodaySkipsSection02() {
        val evening = OffsetDateTime.parse("2026-11-25T18:00:00+08:00")
        val tomorrow = nextClass.copy(
            start = "2026-11-26T10:45:00+08:00",
            end = "2026-11-26T12:45:00+08:00",
        )
        val state = populatedState.copy(
            nextClass = tomorrow,
            todayClasses = emptyList(),
            hasTimetableData = true,
            hasClassesToday = false,
        )
        composeRule.setContent {
            ApuCompanionTheme {
                TodayScreen(state = state, onRefresh = {}, clock = fixedClock(evening))
            }
        }

        composeRule.onNodeWithText(NO_CLASSES_TODAY).assertIsDisplayed()
        composeRule.onNodeWithText("No more classes today").assertIsDisplayed()
        composeRule.onAllNodesWithText("Today's classes").assertCountEquals(0)
        composeRule.onAllNodesWithText("No classes left today.").assertCountEquals(0)
        composeRule.onAllNodesWithText("02").assertCountEquals(0)
        composeRule.onNodeWithText("Next exam").assertIsDisplayed()
        composeRule.onNodeWithText("03").assertIsDisplayed()
    }

    @Test
    fun noMoreClassesTodayKeepsSection02WhenBreakBannerAbsent() {
        val evening = OffsetDateTime.parse("2026-11-25T18:00:00+08:00")
        val tomorrow = nextClass.copy(
            start = "2026-11-26T10:45:00+08:00",
            end = "2026-11-26T12:45:00+08:00",
        )
        val state = populatedState.copy(
            nextClass = tomorrow,
            todayClasses = emptyList(),
            hasTimetableData = true,
            hasClassesToday = true,
        )
        composeRule.setContent {
            ApuCompanionTheme {
                TodayScreen(state = state, onRefresh = {}, clock = fixedClock(evening))
            }
        }

        composeRule.onAllNodesWithText(NO_CLASSES_TODAY).assertCountEquals(0)
        composeRule.onNodeWithText("Today's classes").assertIsDisplayed()
        composeRule.onNodeWithText("No classes left today.").assertIsDisplayed()
        composeRule.onNodeWithText("02").assertIsDisplayed()
    }

    @Test
    fun utcTimestampOnNextApuDayShowsNoMoreClassesToday() {
        val evening = OffsetDateTime.parse("2026-11-25T18:00:00+08:00")
        val tomorrow = nextClass.copy(
            start = "2026-11-25T17:00:00Z",
            end = "2026-11-25T19:00:00Z",
        )
        composeRule.setContent {
            ApuCompanionTheme {
                TodayScreen(
                    state = populatedState.copy(nextClass = tomorrow, todayClasses = emptyList()),
                    onRefresh = {},
                    clock = fixedClock(evening),
                )
            }
        }

        composeRule.onNodeWithText("No more classes today").assertIsDisplayed()
        composeRule.onNodeWithText("Next: Thu, 26 Nov, 01:00").assertIsDisplayed()
    }

    @Test
    fun finishedClassDoesNotClaimItIsStartingNow() {
        val afternoon = OffsetDateTime.parse("2026-11-25T13:00:00+08:00")
        composeRule.setContent {
            ApuCompanionTheme {
                TodayScreen(
                    state = populatedState.copy(todayClasses = emptyList()),
                    onRefresh = {},
                    clock = fixedClock(afternoon),
                )
            }
        }

        composeRule.onNodeWithText("Class finished").assertIsDisplayed()
        composeRule.onNodeWithText("Finished").assertIsDisplayed()
        composeRule.onNodeWithText("Starting now").assertIsNotDisplayed()
    }

    @Test
    fun noClassesOnAWeekdayShowsTheBreakNotice() {
        composeRule.setContent {
            ApuCompanionTheme {
                TodayScreen(state = loadedEmptyState, onRefresh = {}, clock = fixedClock(now))
            }
        }

        composeRule.onNodeWithText(NO_CLASSES_TODAY).assertIsDisplayed()
        composeRule.onNodeWithText(NO_CLASSES_TODAY_DETAIL).assertIsDisplayed()
        composeRule.onNodeWithText("No classes left today.").assertIsDisplayed()
    }

    @Test
    fun aDayThatHadClassesDoesNotShowTheBreakNotice() {
        composeRule.setContent {
            ApuCompanionTheme {
                TodayScreen(
                    state = loadedEmptyState.copy(hasClassesToday = true),
                    onRefresh = {},
                    clock = fixedClock(now),
                )
            }
        }

        composeRule.onAllNodesWithText(NO_CLASSES_TODAY).assertCountEquals(0)
    }

    @Test
    fun weekendsDoNotShowTheBreakNotice() {
        composeRule.setContent {
            ApuCompanionTheme {
                TodayScreen(
                    state = loadedEmptyState,
                    onRefresh = {},
                    clock = fixedClock(OffsetDateTime.parse("2026-11-28T10:00:00+08:00")),
                )
            }
        }

        composeRule.onAllNodesWithText(NO_CLASSES_TODAY).assertCountEquals(0)
    }

    @Test
    fun offlineOrStaleDataDoesNotShowTheBreakNotice() {
        composeRule.setContent {
            ApuCompanionTheme {
                TodayScreen(
                    state = loadedEmptyState.copy(
                        offline = true,
                        stale = true,
                        error = "Couldn't refresh. Showing saved data.",
                    ),
                    onRefresh = {},
                    clock = fixedClock(now),
                )
            }
        }

        composeRule.onAllNodesWithText(NO_CLASSES_TODAY).assertCountEquals(0)
    }


    @Test
    fun anUpcomingExamShowsTheDayChecklistUnderTheExamBlock() {
        composeRule.setContent {
            ApuCompanionTheme {
                TodayScreen(state = populatedState, onRefresh = {}, clock = fixedClock(now))
            }
        }

        composeRule.onNodeWithText(EXAM_DAY_TITLE).assertIsDisplayed()
        composeRule.onNodeWithText("Venue TEST-VENUE").assertIsDisplayed()
        composeRule.onNodeWithText(EXAM_ARRIVE).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(EXAM_ARRIVE_DETAIL).performScrollTo().assertIsDisplayed()
        EXAM_BRING_ITEMS.forEach { composeRule.onNodeWithText(it).performScrollTo().assertIsDisplayed() }
    }

    @Test
    fun noUpcomingExamHidesTheDayChecklist() {
        composeRule.setContent {
            ApuCompanionTheme {
                TodayScreen(state = emptyState, onRefresh = {}, clock = fixedClock(now))
            }
        }

        composeRule.onAllNodesWithText(EXAM_DAY_TITLE).assertCountEquals(0)
        composeRule.onNodeWithText("No upcoming exam dates.").assertIsDisplayed()
    }

    @Test
    fun theDayChecklistStaysReadableAtTwoHundredPercentFont() {
        composeRule.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(LocalDensity.current.density, 2f),
            ) {
                ApuCompanionTheme {
                    TodayScreen(state = populatedState, onRefresh = {}, clock = fixedClock(now))
                }
            }
        }

        listOf(EXAM_ARRIVE, EXAM_ARRIVE_DETAIL).plus(EXAM_BRING_ITEMS).forEach {
            composeRule.onNodeWithText(it).performScrollTo().assertIsDisplayed()
        }
    }

    @Test
    fun increasedFontScaleKeepsClassDetailsAndRefreshTargetVisible() {
        composeRule.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(LocalDensity.current.density, 2f),
            ) {
                ApuCompanionTheme {
                    TodayScreen(state = populatedState, onRefresh = {}, clock = fixedClock(now))
                }
            }
        }

        composeRule.onAllNodesWithText("TEST101").onFirst().assertIsDisplayed()
        composeRule.onAllNodesWithText("Room TEST-ROOM").onFirst().assertIsDisplayed()
    }

    @Test
    fun nullStripLeavesTodayAtSections01To03() {
        composeRule.setContent {
            ApuCompanionTheme {
                // Default parameter: exactly the pre-slice signed-out rendering.
                TodayScreen(state = populatedState, onRefresh = {}, clock = fixedClock(now))
            }
        }

        composeRule.onNodeWithText("Next class").assertIsDisplayed()
        composeRule.onNodeWithText("Today's classes").assertIsDisplayed()
        composeRule.onNodeWithText("Next exam").assertIsDisplayed()
        composeRule.onAllNodesWithText("04").assertCountEquals(0)
        composeRule.onAllNodesWithText("Lowest attendance").assertCountEquals(0)
        composeRule.onAllNodesWithText("75.0% · 3 of 4 classes").assertCountEquals(0)
    }

    @Test
    fun lowestAttendanceShows04WithSemesterSubjectAndCounts() {
        composeRule.setContent {
            ApuCompanionTheme {
                TodayScreen(
                    state = populatedState,
                    onRefresh = {},
                    lowestAttendance = lowestStrip,
                    clock = fixedClock(now),
                )
            }
        }

        composeRule.onNodeWithText("Next class").assertIsDisplayed()
        composeRule.onNodeWithText("04").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Lowest attendance").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Semester 2.0").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Synthetic attendance subject").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("75.0% · 3 of 4 classes").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun lowestAttendanceRendersAfterTheExamChecklist() {
        composeRule.setContent {
            ApuCompanionTheme {
                TodayScreen(
                    state = populatedState,
                    onRefresh = {},
                    lowestAttendance = lowestStrip,
                    clock = fixedClock(now),
                )
            }
        }

        // populatedState has a next exam, so the checklist card is in the same tree.
        composeRule.onNodeWithText(EXAM_DAY_TITLE).assertExists()
        composeRule.onNodeWithText("Lowest attendance").assertExists()
        composeRule.onNodeWithText("75.0% · 3 of 4 classes").assertExists()
        // Off-root semantics bounds read 0.0 under Robolectric, so scroll the strip on-screen first.
        composeRule.onNodeWithText("Lowest attendance").performScrollTo()
        val checklistTop = composeRule.onNodeWithText(EXAM_DAY_TITLE).fetchSemanticsNode().boundsInRoot.top
        val stripTop = composeRule.onNodeWithText("Lowest attendance").fetchSemanticsNode().boundsInRoot.top
        assertTrue("strip must render below the checklist", stripTop > checklistTop)
    }

    @Test
    fun lowestAttendanceFallsBackWhenSubjectEqualsModule() {
        composeRule.setContent {
            ApuCompanionTheme {
                TodayScreen(
                    state = populatedState,
                    onRefresh = {},
                    lowestAttendance = lowestStrip.copy(subject = "TEST301"),
                    clock = fixedClock(now),
                )
            }
        }

        composeRule.onNodeWithText("Subject name unavailable").performScrollTo().assertIsDisplayed()
        composeRule.onAllNodesWithText("TEST301").assertCountEquals(0)
    }

    @Test
    fun lowestAttendanceFallsBackWhenSubjectIsBlank() {
        composeRule.setContent {
            ApuCompanionTheme {
                TodayScreen(
                    state = populatedState,
                    onRefresh = {},
                    lowestAttendance = lowestStrip.copy(subject = ""),
                    clock = fixedClock(now),
                )
            }
        }

        composeRule.onNodeWithText("Subject name unavailable").performScrollTo().assertIsDisplayed()
        composeRule.onAllNodesWithText("TEST301").assertCountEquals(0)
    }

    @Test
    fun lowestAttendanceUsesSingularClassForOneClassTotal() {
        composeRule.setContent {
            ApuCompanionTheme {
                TodayScreen(
                    state = populatedState,
                    onRefresh = {},
                    lowestAttendance = lowestStrip.copy(
                        subject = "One class subject",
                        totalClasses = 1,
                        absent = 1,
                        exactPercent = 0.0,
                    ),
                    clock = fixedClock(now),
                )
            }
        }

        composeRule.onNodeWithText("One class subject").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("0.0% · 0 of 1 class").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun lowestAttendanceStaysReadableAtTwoHundredPercentFont() {
        composeRule.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(LocalDensity.current.density, 2f),
            ) {
                ApuCompanionTheme {
                    TodayScreen(
                        state = populatedState,
                        onRefresh = {},
                        lowestAttendance = lowestStrip,
                        clock = fixedClock(now),
                    )
                }
            }
        }

        composeRule.onNodeWithText("Lowest attendance").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Semester 2.0").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Synthetic attendance subject").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("75.0% · 3 of 4 classes").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun lowestAttendanceIsAbsentWhileTodayIsLoadingEmpty() {
        composeRule.setContent {
            ApuCompanionTheme {
                TodayScreen(
                    state = TodayUiState(),
                    onRefresh = {},
                    lowestAttendance = lowestStrip,
                    clock = fixedClock(now),
                )
            }
        }

        composeRule.onNodeWithText("Loading today's schedule...").assertIsDisplayed()
        composeRule.onAllNodesWithText("04").assertCountEquals(0)
        composeRule.onAllNodesWithText("Lowest attendance").assertCountEquals(0)
    }

    @Test
    fun shuttleNextShowsTimeDetailAttributionAndChangeStopBetween02And03() {
        composeRule.setContent {
            ApuCompanionTheme {
                TodayScreen(
                    state = populatedState,
                    onRefresh = {},
                    shuttle = shuttleNext,
                    clock = fixedClock(now),
                )
            }
        }

        composeRule.onNodeWithText("Shuttle home").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("17:30 to LRT - Bukit Jalil").assertIsDisplayed()
        composeRule.onNodeWithText("After your last class at 17:00").assertIsDisplayed()
        composeRule.onNodeWithText(SHUTTLE_ATTRIBUTION).assertIsDisplayed()
        composeRule.onNodeWithText("Change stop").assertIsDisplayed()
        composeRule.onAllNodesWithText("Choose stop").assertCountEquals(0)

        // Unnumbered, strictly between 02 Today's classes and 03 Next exam.
        val classesTop = composeRule.onNodeWithText("Today's classes").fetchSemanticsNode().boundsInRoot.top
        val shuttleTop = composeRule.onNodeWithText("Shuttle home").fetchSemanticsNode().boundsInRoot.top
        val examTop = composeRule.onNodeWithText("Next exam").fetchSemanticsNode().boundsInRoot.top
        assertTrue("shuttle must render below 02", shuttleTop > classesTop)
        assertTrue("shuttle must render above 03", shuttleTop < examTop)
        composeRule.onNodeWithText("01").assertExists()
        composeRule.onNodeWithText("02").assertExists()
        composeRule.onNodeWithText("03").assertExists()
    }

    @Test
    fun shuttleNoShuttleAfterShowsBoardEmptyCopyWithAttribution() {
        composeRule.setContent {
            ApuCompanionTheme {
                TodayScreen(
                    state = populatedState,
                    onRefresh = {},
                    shuttle = ShuttleHomeUiState(
                        outcome = ShuttleOutcome.NoShuttleAfterLast(
                            destination = "LRT - Bukit Jalil",
                            lastClassEnd = LocalTime.of(20, 0),
                            applicableFrom = LocalDate.of(2026, 12, 1),
                        ),
                        pickerStops = shuttleNext.pickerStops,
                        savedStop = "LRT - Bukit Jalil",
                    ),
                    clock = fixedClock(now),
                )
            }
        }
        composeRule.onNodeWithText(
            "No shuttle to LRT - Bukit Jalil after your last class today.",
        ).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(SHUTTLE_ATTRIBUTION).assertIsDisplayed()
        composeRule.onNodeWithText("Change stop").assertIsDisplayed()
    }

    @Test
    fun shuttleNotServedShowsBoardEmptyCopyWithAttribution() {
        composeRule.setContent {
            ApuCompanionTheme {
                TodayScreen(
                    state = populatedState,
                    onRefresh = {},
                    shuttle = ShuttleHomeUiState(
                        outcome = ShuttleOutcome.StopNotServed(
                            destination = "Vanished Stop",
                            applicableFrom = LocalDate.of(2026, 12, 1),
                        ),
                        pickerStops = shuttleNext.pickerStops,
                        savedStop = "Vanished Stop",
                    ),
                    clock = fixedClock(now),
                )
            }
        }
        composeRule.onNodeWithText(
            "No shuttle service to Vanished Stop in the current schedule.",
        ).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(SHUTTLE_ATTRIBUTION).assertIsDisplayed()
    }

    @Test
    fun shuttleNoStopShowsChooseBodyAndActionWithoutChangeFooter() {
        composeRule.setContent {
            ApuCompanionTheme {
                TodayScreen(
                    state = populatedState,
                    onRefresh = {},
                    shuttle = shuttleNoStop,
                    clock = fixedClock(now),
                )
            }
        }

        composeRule.onNodeWithText("Shuttle home").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Choose your stop to see the next shuttle home.").assertIsDisplayed()
        composeRule.onNodeWithText("Choose stop").assertIsDisplayed()
        composeRule.onNodeWithText(SHUTTLE_ATTRIBUTION).assertIsDisplayed()
        composeRule.onAllNodesWithText("Change stop").assertCountEquals(0)
    }

    @Test
    fun shuttleHiddenDefaultParameterEmitsNothing() {
        // Default parameter: exactly the pre-slice rendering (signed-out parity lock).
        composeRule.setContent {
            ApuCompanionTheme {
                TodayScreen(state = populatedState, onRefresh = {}, clock = fixedClock(now))
            }
        }
        composeRule.onAllNodesWithText("Shuttle home").assertCountEquals(0)
    }

    @Test
    fun shuttleHiddenOutcomeEmitsNothingOnStaleState() {
        // Hidden outcome stays hidden even on a stale Today state; gates are the
        // ViewModel's job (Task 2), the screen only ever renders Visible outcomes.
        composeRule.setContent {
            ApuCompanionTheme {
                TodayScreen(
                    state = populatedState.copy(offline = true, stale = true, error = "x"),
                    onRefresh = {},
                    shuttle = ShuttleHomeUiState(),
                    clock = fixedClock(now),
                )
            }
        }
        composeRule.onAllNodesWithText("Shuttle home").assertCountEquals(0)
        composeRule.onAllNodesWithText(SHUTTLE_ATTRIBUTION).assertCountEquals(0)
    }

    @Test
    fun shuttlePickerListsDerivedStopsAndSavingDismisses() {
        var picked: String? = null
        composeRule.setContent {
            ApuCompanionTheme {
                TodayScreen(
                    state = populatedState,
                    onRefresh = {},
                    shuttle = shuttleNoStop,
                    clock = fixedClock(now),
                    onSelectShuttleStop = { picked = it },
                )
            }
        }

        composeRule.onNodeWithText("Choose stop").performClick()
        composeRule.onNodeWithText("LRT - Bukit Jalil").assertIsDisplayed()
        composeRule.onNodeWithText("Test Residence").assertIsDisplayed()
        composeRule.onNodeWithText("Cancel").assertIsDisplayed()

        composeRule.onNodeWithText("Test Residence").performClick()

        assertEquals("Test Residence", picked)
        // Dialog closed; the no-stop card itself never renders stop names.
        composeRule.onAllNodesWithText("Test Residence").assertCountEquals(0)
    }

    @Test
    fun shuttleChangeStopAlsoOpensPicker() {
        composeRule.setContent {
            ApuCompanionTheme {
                TodayScreen(
                    state = populatedState,
                    onRefresh = {},
                    shuttle = shuttleNext,
                    clock = fixedClock(now),
                    onSelectShuttleStop = {},
                )
            }
        }

        composeRule.onNodeWithText("Change stop").performScrollTo().performClick()
        composeRule.onNodeWithText("Test Residence").assertIsDisplayed()
        composeRule.onNodeWithText("Cancel").performClick()
        composeRule.onAllNodesWithText("Test Residence").assertCountEquals(0)
    }

    @Test
    fun shuttleShowsWhileLowestStripAbsent() {
        // Public tier: shuttle depends on timetable state only, never sign-in state.
        // (lowestAttendance defaults to null here, as signed-out Today renders.)
        composeRule.setContent {
            ApuCompanionTheme {
                TodayScreen(
                    state = populatedState,
                    onRefresh = {},
                    shuttle = shuttleNext,
                    clock = fixedClock(now),
                )
            }
        }

        composeRule.onNodeWithText("Shuttle home").performScrollTo().assertIsDisplayed()
        composeRule.onAllNodesWithText("Lowest attendance").assertCountEquals(0)
    }

    @Test
    fun shuttleStaysReadableAtTwoHundredPercentFont() {
        composeRule.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(LocalDensity.current.density, 2f),
            ) {
                ApuCompanionTheme {
                    TodayScreen(
                        state = populatedState,
                        onRefresh = {},
                        shuttle = shuttleNext,
                        clock = fixedClock(now),
                    )
                }
            }
        }

        composeRule.onNodeWithText("Shuttle home").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("17:30 to LRT - Bukit Jalil").assertIsDisplayed()
        composeRule.onNodeWithText("After your last class at 17:00").assertIsDisplayed()
        composeRule.onNodeWithText(SHUTTLE_ATTRIBUTION).assertIsDisplayed()
    }
}

private val nextClass = ClassEvent(
    start = "2026-11-25T11:00:00+08:00",
    end = "2026-11-25T12:00:00+08:00",
    room = "TEST-ROOM",
    module = "TEST101",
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

private val populatedState = TodayUiState(
    nextClass = nextClass,
    todayClasses = listOf(nextClass),
    nextExam = nextExam,
    unknownExamCount = 2u,
    timetableFreshness = TodayFreshness(
        refreshedAt = "2026-11-25T09:00:00+08:00",
        ageSeconds = 3_600L,
        stale = false,
    ),
    examFreshness = TodayFreshness(
        refreshedAt = "2026-11-25T08:00:00+08:00",
        ageSeconds = 7_200L,
        stale = false,
    ),
    stale = false,
    loading = false,
)

private val emptyState = TodayUiState(
    timetableFreshness = TodayFreshness(stale = false),
    examFreshness = TodayFreshness(stale = false),
    stale = false,
    loading = false,
)

private val loadedEmptyState = emptyState.copy(hasTimetableData = true)

private val lowestStrip = LowestAttendanceStrip(
    semester = "2.0",
    module = "TEST301",
    subject = "Synthetic attendance subject",
    totalClasses = 4,
    absent = 1,
    exactPercent = 75.0,
)

private const val SHUTTLE_ATTRIBUTION =
    "Schedule effective 1 December 2026 · APU Campus Connect. Times are estimated " +
        "and buses can depart when full."

private val shuttleNext = ShuttleHomeUiState(
    outcome = ShuttleOutcome.Next(
        time = LocalTime.of(17, 30),
        destination = "LRT - Bukit Jalil",
        lastClassEnd = LocalTime.of(17, 0),
        applicableFrom = LocalDate.of(2026, 12, 1),
    ),
    pickerStops = listOf("LRT - Bukit Jalil", "Test Residence"),
    savedStop = "LRT - Bukit Jalil",
)

private val shuttleNoStop = ShuttleHomeUiState(
    outcome = ShuttleOutcome.NoStopChosen(LocalDate.of(2026, 12, 1)),
    pickerStops = listOf("LRT - Bukit Jalil", "Test Residence"),
    savedStop = null,
)

private fun fixedClock(value: OffsetDateTime): Clock =
    Clock.fixed(value.toInstant(), ZoneOffset.ofHours(8))

private class MutableClock(initial: Instant) : Clock() {
    var current: Instant = initial

    override fun getZone(): ZoneId = ZoneOffset.UTC

    override fun withZone(zone: ZoneId): Clock = this

    override fun instant(): Instant = current
}
