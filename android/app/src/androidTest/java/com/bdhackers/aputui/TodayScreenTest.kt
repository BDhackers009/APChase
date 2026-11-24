package com.bdhackers.aputui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.bdhackers.aputui.engine.ClassEvent
import com.bdhackers.aputui.engine.ExamEvent
import com.bdhackers.aputui.today.TodayFreshness
import com.bdhackers.aputui.today.TodayScreen
import com.bdhackers.aputui.today.TodayUiState
import com.bdhackers.aputui.ui.theme.ApuCompanionTheme
import java.time.OffsetDateTime
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TodayScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val now = OffsetDateTime.parse("2026-11-25T10:00:00+08:00")

    @Test
    fun todayDetailsRenderWithSemanticText() {
        composeRule.setContent {
            ApuCompanionTheme {
                TodayScreen(state = populatedState, onRefresh = {}, now = now)
            }
        }

        composeRule.onNodeWithText("Next class").assertIsDisplayed()
        composeRule.onAllNodesWithText("TEST101").onFirst().assertIsDisplayed()
        composeRule.onNodeWithText("Starts in 1 hr").assertIsDisplayed()
        composeRule.onAllNodesWithText("Room TEST-ROOM").onFirst().assertIsDisplayed()
        composeRule.onNodeWithText("Next exam").assertIsDisplayed()
        composeRule.onNodeWithText("Venue TEST-VENUE").assertIsDisplayed()
    }

    @Test
    fun offlineStateKeepsCachedDetailsAndRefreshWorks() {
        var refreshCalls = 0
        val state = populatedState.copy(
            offline = true,
            stale = true,
            error = "Couldn't refresh. Showing saved data.",
        )
        composeRule.setContent {
            ApuCompanionTheme {
                TodayScreen(state = state, onRefresh = { refreshCalls += 1 }, now = now)
            }
        }

        composeRule.onNodeWithText("Offline. Showing saved data.").assertIsDisplayed()
        composeRule.onAllNodesWithText("TEST101").onFirst().assertIsDisplayed()
        composeRule.onNodeWithText("Refresh").performClick()
        assertEquals(1, refreshCalls)
    }

    @Test
    fun emptyStateAndLargeFontKeepContentReachable() {
        composeRule.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(LocalDensity.current.density, 2f),
            ) {
                ApuCompanionTheme {
                    TodayScreen(state = emptyState, onRefresh = {}, now = now)
                }
            }
        }

        composeRule.onNodeWithText("No classes left today.").assertIsDisplayed()
        composeRule.onNodeWithText("No upcoming exam dates.").assertIsDisplayed()
        composeRule.onNodeWithText("Refresh").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
    }
}

private val instrumentationClass = ClassEvent(
    start = "2026-11-25T11:00:00+08:00",
    end = "2026-11-25T12:00:00+08:00",
    room = "TEST-ROOM",
    module = "TEST101",
    lecturer = "Synthetic lecturer",
)

private val instrumentationExam = ExamEvent(
    startsAt = "2026-11-27T09:00:00+08:00",
    dateOnly = false,
    timeLabel = "09:00 - 11:00",
    module = "TEST201",
    subject = "Synthetic subject",
    venue = "TEST-VENUE",
)

private val populatedState = TodayUiState(
    nextClass = instrumentationClass,
    todayClasses = listOf(instrumentationClass),
    nextExam = instrumentationExam,
    timetableFreshness = TodayFreshness(stale = false),
    examFreshness = TodayFreshness(stale = false),
    stale = false,
    loading = false,
)

private val emptyState = TodayUiState(
    timetableFreshness = TodayFreshness(stale = false),
    examFreshness = TodayFreshness(stale = false),
    stale = false,
    loading = false,
)
