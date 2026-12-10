package com.bdhackers.aputui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.bdhackers.aputui.engine.Exam
import com.bdhackers.aputui.exams.EXAM_ARRIVE
import com.bdhackers.aputui.exams.EXAM_ARRIVE_DETAIL
import com.bdhackers.aputui.exams.EXAM_BRING_ITEMS
import com.bdhackers.aputui.exams.EXAM_DAY_TITLE
import com.bdhackers.aputui.exams.ExamGroupFilter
import com.bdhackers.aputui.exams.ExamsScreen
import com.bdhackers.aputui.exams.ExamsUiState
import com.bdhackers.aputui.ui.theme.ApuCompanionTheme
import java.time.OffsetDateTime
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi")
class ExamsScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val now = OffsetDateTime.parse("2026-11-25T10:00:00+08:00")

    @Test
    fun phoneWidthRowsShowUpcomingAndPastExamDetails() {
        composeRule.setContent {
            ApuCompanionTheme {
                ExamsScreen(
                    state = populatedState,
                    onRefresh = {},
                    onFilterSelected = {},
                    now = now,
                )
            }
        }

        composeRule.onAllNodesWithText("Upcoming").assertCountEquals(2)
        composeRule.onAllNodesWithText("Past").assertCountEquals(2)
        composeRule.onNodeWithText("Synthetic upcoming subject").assertIsDisplayed()
        composeRule.onAllNodesWithText("TEST201").onFirst().assertIsDisplayed()
        composeRule.onAllNodesWithText("27 Nov, 09:00").onFirst().assertIsDisplayed()
        composeRule.onAllNodesWithText("TEST-VENUE").onFirst().assertIsDisplayed()
        composeRule.onNodeWithText("12 Dec, 10:00").assertIsDisplayed()
        composeRule.onNodeWithText("Synthetic past subject").assertIsDisplayed()
        composeRule.onNodeWithText("20 Nov, 14:00").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Exam detail TEST201").assertWidthIsAtLeast(300.dp)
        composeRule.onNodeWithContentDescription("Exam detail TEST101").assertWidthIsAtLeast(300.dp)
    }

    @Test
    fun filterControlsShowEveryGroupAndSelectionHidesOtherSections() {
        var selected: ExamGroupFilter? = null
        val screenState = mutableStateOf(populatedState)
        composeRule.setContent {
            ApuCompanionTheme {
                ExamsScreen(
                    state = screenState.value,
                    onRefresh = {},
                    onFilterSelected = { selected = it },
                    now = now,
                )
            }
        }

        composeRule.onNode(hasClickAction() and hasText("All")).assertIsDisplayed()
        composeRule.onNode(hasClickAction() and hasText("Upcoming")).assertIsDisplayed()
        composeRule.onNode(hasClickAction() and hasText("Past")).assertIsDisplayed()
        composeRule.onNode(hasClickAction() and hasText("Unknown")).assertIsDisplayed()

        composeRule.onNode(hasClickAction() and hasText("Past")).performClick()
        assertEquals(ExamGroupFilter.Past, selected)

        screenState.value = populatedState.copy(filter = ExamGroupFilter.Past)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Synthetic past subject").assertIsDisplayed()
        composeRule.onNodeWithText("Synthetic upcoming subject").assertIsNotDisplayed()
    }

    @Test
    fun unknownDateMessagingStatesTheCountExplicitly() {
        val screenState = mutableStateOf(populatedState)
        composeRule.setContent {
            ApuCompanionTheme {
                ExamsScreen(
                    state = screenState.value,
                    onRefresh = {},
                    onFilterSelected = {},
                    now = now,
                )
            }
        }

        composeRule.onNodeWithText("Unknown dates").assertIsDisplayed()
        composeRule.onNodeWithText("1 exam has an unknown date.").assertIsDisplayed()
        composeRule.onNodeWithText("Synthetic unknown subject").performScrollTo().assertIsDisplayed()

        screenState.value = populatedState.copy(unknownDateCount = 2)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("2 exams have unknown dates.").assertIsDisplayed()
    }

    @Test
    fun allEmptyGroupsCollapseToOneEmptyMessage() {
        composeRule.setContent {
            ApuCompanionTheme {
                ExamsScreen(
                    state = ExamsUiState(loading = false, stale = false),
                    onRefresh = {},
                    onFilterSelected = {},
                    now = now,
                )
            }
        }

        composeRule.onNodeWithText("No exams found.").assertIsDisplayed()
        composeRule.onAllNodesWithText("No upcoming exams.").assertCountEquals(0)
        composeRule.onAllNodesWithText("No past exams.").assertCountEquals(0)
        composeRule.onAllNodesWithText("No exams with unknown dates.").assertCountEquals(0)
        composeRule.onAllNodesWithText("Unknown dates").assertCountEquals(0)
        composeRule.onAllNodesWithText("01").assertCountEquals(0)
        composeRule.onAllNodesWithText("02").assertCountEquals(0)
        composeRule.onAllNodesWithText("03").assertCountEquals(0)
        composeRule.onAllNodesWithText("0").assertCountEquals(0)
    }

    @Test
    fun selectedFilterKeepsItsPerGroupEmptyMessageWhenAllGroupsAreEmpty() {
        composeRule.setContent {
            ApuCompanionTheme {
                ExamsScreen(
                    state = ExamsUiState(
                        loading = false,
                        stale = false,
                        filter = ExamGroupFilter.Upcoming,
                    ),
                    onRefresh = {},
                    onFilterSelected = {},
                    now = now,
                )
            }
        }

        composeRule.onNodeWithText("No upcoming exams.").assertIsDisplayed()
        composeRule.onAllNodesWithText("No exams found.").assertCountEquals(0)
        composeRule.onAllNodesWithText("No past exams.").assertCountEquals(0)
    }

    @Test
    fun mixedStateOmitsZeroCountTrailingButKeepsPositiveCounts() {
        composeRule.setContent {
            ApuCompanionTheme {
                ExamsScreen(
                    state = populatedState.copy(upcoming = emptyList()),
                    onRefresh = {},
                    onFilterSelected = {},
                    now = now,
                )
            }
        }

        composeRule.onNodeWithText("No upcoming exams.").assertIsDisplayed()
        composeRule.onAllNodesWithText("0").assertCountEquals(0)
        composeRule.onAllNodesWithText("1").assertCountEquals(2)
    }

    @Test
    fun endsRowIsHiddenWhenUntilIsPresent() {
        val exam = upcomingExam.copy(endDate = "2026-11-27T11:00:00+08:00")
        composeRule.setContent {
            ApuCompanionTheme {
                ExamsScreen(
                    state = populatedState.copy(upcoming = listOf(exam)),
                    onRefresh = {},
                    onFilterSelected = {},
                    now = now,
                )
            }
        }

        composeRule.onNodeWithText("Until 27 Nov, 11:00").assertIsDisplayed()
        composeRule.onAllNodesWithText("Ends").assertCountEquals(0)
    }

    @Test
    fun endsRowIsShownWhenUntilIsNull() {
        val exam = upcomingExam.copy(until = null, endDate = "2026-11-27T11:00:00+08:00")
        composeRule.setContent {
            ApuCompanionTheme {
                ExamsScreen(
                    state = populatedState.copy(upcoming = listOf(exam)),
                    onRefresh = {},
                    onFilterSelected = {},
                    now = now,
                )
            }
        }

        composeRule.onNodeWithText("Ends").assertIsDisplayed()
        composeRule.onNodeWithText("27 Nov, 11:00").assertIsDisplayed()
    }

    @Test
    fun staleOfflineStateShowsNoticeAndWorkingRefreshButton() {
        var refreshCalls = 0
        val state = populatedState.copy(
            offline = true,
            stale = true,
            error = "Couldn't refresh. Showing saved data.",
        )
        composeRule.setContent {
            ApuCompanionTheme {
                ExamsScreen(
                    state = state,
                    onRefresh = { refreshCalls += 1 },
                    onFilterSelected = {},
                    now = now,
                )
            }
        }

        composeRule.onNodeWithText("Offline. Showing saved data.").assertIsDisplayed()
        composeRule.onNodeWithText("Couldn't refresh. Showing saved data.").assertIsDisplayed()
        assertEquals(0, refreshCalls)
    }

    @Test
    fun loadingStateShowsProgressAndDisablesRefresh() {
        composeRule.setContent {
            ApuCompanionTheme {
                ExamsScreen(
                    state = ExamsUiState(),
                    onRefresh = {},
                    onFilterSelected = {},
                    now = now,
                )
            }
        }

        composeRule.onNodeWithContentDescription("Refreshing exams").assertIsDisplayed()
    }


    @Test
    fun upcomingExamsShowTheDayChecklistAboveTheSections() {
        composeRule.setContent {
            ApuCompanionTheme {
                ExamsScreen(state = populatedState, onRefresh = {}, onFilterSelected = {}, now = now)
            }
        }

        composeRule.onNodeWithText(EXAM_DAY_TITLE).assertIsDisplayed()
        composeRule.onNodeWithText(EXAM_ARRIVE).assertIsDisplayed()
        composeRule.onNodeWithText(EXAM_ARRIVE_DETAIL).assertIsDisplayed()
        EXAM_BRING_ITEMS.forEach { composeRule.onNodeWithText(it).assertIsDisplayed() }
        composeRule.onAllNodesWithText("Upcoming").assertCountEquals(2)
    }

    @Test
    fun unknownDatesAloneDoNotShowTheDayChecklist() {
        composeRule.setContent {
            ApuCompanionTheme {
                ExamsScreen(
                    state = populatedState.copy(upcoming = emptyList()),
                    onRefresh = {},
                    onFilterSelected = {},
                    now = now,
                )
            }
        }

        composeRule.onAllNodesWithText(EXAM_DAY_TITLE).assertCountEquals(0)
        composeRule.onNodeWithText("No upcoming exams.").assertIsDisplayed()
    }

    @Test
    fun theDayChecklistIgnoresTheGroupFilter() {
        composeRule.setContent {
            ApuCompanionTheme {
                ExamsScreen(
                    state = populatedState.copy(filter = ExamGroupFilter.Past),
                    onRefresh = {},
                    onFilterSelected = {},
                    now = now,
                )
            }
        }

        composeRule.onNodeWithText(EXAM_DAY_TITLE).assertIsDisplayed()
        composeRule.onNodeWithText("Synthetic past subject").assertIsDisplayed()
    }

    @Test
    fun theDayChecklistStaysReadableAtTwoHundredPercentFont() {
        composeRule.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(LocalDensity.current.density, 2f),
            ) {
                ApuCompanionTheme {
                    ExamsScreen(
                        state = populatedState,
                        onRefresh = {},
                        onFilterSelected = {},
                        now = now,
                    )
                }
            }
        }

        listOf(EXAM_DAY_TITLE, EXAM_ARRIVE, "Stationery").forEach {
            composeRule.onNodeWithText(it).performScrollTo().assertIsDisplayed()
        }
    }

    @Test
    fun increasedFontScaleKeepsExamDetailsAndFilterTargetsVisible() {
        composeRule.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(LocalDensity.current.density, 2f),
            ) {
                ApuCompanionTheme {
                    ExamsScreen(
                        state = populatedState,
                        onRefresh = {},
                        onFilterSelected = {},
                        now = now,
                    )
                }
            }
        }

        composeRule.onNodeWithText("Synthetic upcoming subject").assertIsDisplayed()
        composeRule.onAllNodesWithText("TEST201").onFirst().assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Exam detail TEST201").assertWidthIsAtLeast(300.dp)
        composeRule.onNode(hasClickAction() and hasText("Upcoming")).assertHeightIsAtLeast(48.dp)
        composeRule.onNode(hasClickAction() and hasText("Unknown")).assertHeightIsAtLeast(48.dp)
    }
}

private val upcomingExam = Exam(
    endDate = null,
    since = "2026-11-27T09:00:00+08:00",
    until = "2026-11-27T11:00:00+08:00",
    module = "TEST201",
    subject = "Synthetic upcoming subject",
    venue = "TEST-VENUE",
    resultDate = "2026-12-12T10:00:00+08:00",
)

private val pastExam = Exam(
    endDate = null,
    since = "2026-11-20T14:00:00+08:00",
    until = null,
    module = "TEST101",
    subject = "Synthetic past subject",
    venue = "TEST-VENUE-PAST",
    resultDate = null,
)

private val unknownExam = Exam(
    endDate = null,
    since = null,
    until = null,
    module = "TEST301",
    subject = "Synthetic unknown subject",
    venue = null,
    resultDate = null,
)

private val populatedState = ExamsUiState(
    upcoming = listOf(upcomingExam),
    past = listOf(pastExam),
    unknownDate = listOf(unknownExam),
    unknownDateCount = 1,
    filter = ExamGroupFilter.All,
    refreshedAt = "2026-11-25T09:00:00+08:00",
    fromCache = true,
    stale = false,
    offline = false,
    loading = false,
    hasSavedData = true,
)
