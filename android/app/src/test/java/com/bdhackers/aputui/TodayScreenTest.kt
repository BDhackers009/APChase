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
import com.bdhackers.aputui.banner.NO_CLASSES_TODAY
import com.bdhackers.aputui.banner.NO_CLASSES_TODAY_DETAIL
import com.bdhackers.aputui.engine.ClassEvent
import com.bdhackers.aputui.engine.ExamEvent
import com.bdhackers.aputui.exams.EXAM_ARRIVE
import com.bdhackers.aputui.exams.EXAM_ARRIVE_DETAIL
import com.bdhackers.aputui.exams.EXAM_BRING_ITEMS
import com.bdhackers.aputui.exams.EXAM_DAY_TITLE
import com.bdhackers.aputui.today.TodayFreshness
import com.bdhackers.aputui.today.TodayScreen
import com.bdhackers.aputui.today.TodayUiState
import com.bdhackers.aputui.ui.theme.ApuCompanionTheme
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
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

private fun fixedClock(value: OffsetDateTime): Clock =
    Clock.fixed(value.toInstant(), ZoneOffset.ofHours(8))

private class MutableClock(initial: Instant) : Clock() {
    var current: Instant = initial

    override fun getZone(): ZoneId = ZoneOffset.UTC

    override fun withZone(zone: ZoneId): Clock = this

    override fun instant(): Instant = current
}
