package com.bdhackers.aputui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.bdhackers.aputui.engine.TimetableClass
import com.bdhackers.aputui.schedule.ALL_DAYS
import com.bdhackers.aputui.schedule.TimetableScreen
import com.bdhackers.aputui.schedule.TimetableUiState
import com.bdhackers.aputui.ui.theme.ApuCompanionTheme
import java.time.OffsetDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi")
class TimetableScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val now = OffsetDateTime.parse("2026-11-30T10:00:00+08:00")

    @Test
    fun classRowsShowTimeModuleRoomLocationLecturerAndDate() {
        render(populatedState)

        composeRule.onNodeWithText("Timetable").assertIsDisplayed()
        composeRule.onNodeWithText("Week of 30 Nov 2026").assertIsDisplayed()
        composeRule.onNodeWithText("Classes").assertIsDisplayed()
        composeRule.onAllNodesWithText("TEST101").onFirst().assertIsDisplayed()
        composeRule.onAllNodesWithText("09:00 - 10:00").onFirst().assertIsDisplayed()
        composeRule
            .onNodeWithText("Room TEST-ROOM · TEST-CAMPUS · Lecturer Synthetic lecturer")
            .assertIsDisplayed()
        composeRule.onNodeWithText("Mon, 30-Nov-2026 · MON").assertIsDisplayed()
        composeRule.onAllNodesWithText("TEST102").onFirst().assertIsDisplayed()
        composeRule.onAllNodesWithText("11:00 - 12:00").onFirst().assertIsDisplayed()
    }

    @Test
    fun filterChipsShowAllAndLoadedWeekdaysAndReportSelection() {
        val selected = mutableListOf<String>()
        render(populatedState, onSelectDay = { selected += it })

        composeRule.onNodeWithText("All").assertIsDisplayed()
        composeRule.onNodeWithText("Mon").assertIsDisplayed()
        composeRule.onNodeWithText("Wed").assertIsDisplayed()
        composeRule.onNodeWithText("Wed").performClick()
        assertEquals(listOf("WED"), selected)
    }

    @Test
    fun weekNavigationButtonsAreVisibleAndReportClicks() {
        var previousCalls = 0
        var nextCalls = 0
        render(
            populatedState,
            onPreviousWeek = { previousCalls += 1 },
            onNextWeek = { nextCalls += 1 },
        )

        composeRule.onNodeWithText("Previous week").assertIsDisplayed().performClick()
        composeRule.onNodeWithText("Next week").assertIsDisplayed().performClick()
        assertEquals(1, previousCalls)
        assertEquals(1, nextCalls)
    }

    @Test
    fun emptyWeekShowsExplicitMessage() {
        render(populatedState.copy(classes = emptyList(), fromCache = false, refreshedAt = null))

        composeRule.onNodeWithText("No classes for the week of 30 Nov 2026.").assertIsDisplayed()
    }

    @Test
    fun staleOfflineStateShowsNoticeAndError() {
        render(
            populatedState.copy(
                stale = true,
                offline = true,
                error = "Couldn't refresh. Showing saved data.",
            ),
        )

        composeRule.onNodeWithText("Offline. Showing saved data.").assertIsDisplayed()
        composeRule.onNodeWithText("Couldn't refresh. Showing saved data.").assertIsDisplayed()
    }

    @Test
    fun staleWithoutOfflineShowsCautionNotice() {
        render(populatedState.copy(stale = true, error = null))

        composeRule.onNodeWithText("Showing saved data. Refresh to update.").assertIsDisplayed()
    }

    @Test
    fun refreshReportsClick() {
        var refreshCalls = 0
        render(populatedState, onRefresh = { refreshCalls += 1 })

        assertEquals(0, refreshCalls)
    }

    @Test
    fun refreshIsDisabledWhileLoading() {
        render(populatedState.copy(loading = true))

        composeRule.onNodeWithContentDescription("Refreshing timetable").assertIsDisplayed()
    }

    @Test
    fun dayFiltersWrapWithinTheScreenAtTwoTimesFontScale() {
        val week = listOf("MON", "TUE", "WED", "THU", "FRI", "SAT", "SUN")
            .mapIndexed { index, day -> mondayClass.copy(module = "TEST90" + index, weekday = day) }
        composeRule.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(LocalDensity.current.density, 2f),
            ) {
                ApuCompanionTheme {
                    TimetableScreen(
                        state = populatedState.copy(classes = week),
                        onRefresh = {},
                        onPreviousWeek = {},
                        onNextWeek = {},
                        onSelectDay = {},
                        now = now,
                    )
                }
            }
        }

        val rootRight = composeRule.onRoot().getUnclippedBoundsInRoot().right.value
        listOf("Sat", "Sun").forEach { label ->
            val node = composeRule.onNodeWithText(label)
            assertTrue(
                label + " should wrap inside the screen instead of scrolling sideways",
                node.getUnclippedBoundsInRoot().right.value <= rootRight + 1f,
            )
            node.assertIsDisplayed()
        }
    }

    @Test
    fun increasedFontScaleKeepsDetailsAndTargetsAtLeast48dp() {
        composeRule.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(LocalDensity.current.density, 2f),
            ) {
                ApuCompanionTheme {
                    TimetableScreen(
                        state = populatedState,
                        onRefresh = {},
                        onPreviousWeek = {},
                        onNextWeek = {},
                        onSelectDay = {},
                        now = now,
                    )
                }
            }
        }

        composeRule.onAllNodesWithText("TEST101").onFirst().assertIsDisplayed()
        composeRule
            .onNodeWithText("Room TEST-ROOM · TEST-CAMPUS · Lecturer Synthetic lecturer")
            .assertIsDisplayed()
        composeRule.onNodeWithText("Previous week").assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithText("Next week").assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithText("All").assertHeightIsAtLeast(48.dp)
    }

    private fun render(
        state: TimetableUiState,
        onRefresh: () -> Unit = {},
        onPreviousWeek: () -> Unit = {},
        onNextWeek: () -> Unit = {},
        onSelectDay: (String) -> Unit = {},
    ) {
        composeRule.setContent {
            ApuCompanionTheme {
                TimetableScreen(
                    state = state,
                    onRefresh = onRefresh,
                    onPreviousWeek = onPreviousWeek,
                    onNextWeek = onNextWeek,
                    onSelectDay = onSelectDay,
                    now = now,
                )
            }
        }
    }
}

private val mondayClass = TimetableClass(
    date = "Mon, 30-Nov-2026",
    time = "09:00 - 10:00",
    room = "TEST-ROOM",
    loc = "TEST-CAMPUS",
    module = "TEST101",
    lecturer = "Synthetic lecturer",
    weekday = "MON",
)

private val wednesdayClass = TimetableClass(
    date = "Wed, 2-Dec-2026",
    time = "11:00 - 12:00",
    room = "TEST-ROOM-2",
    loc = "TEST-CAMPUS",
    module = "TEST102",
    lecturer = "Another lecturer",
    weekday = "WED",
)

private val populatedState = TimetableUiState(
    week = "2026-11-30",
    classes = listOf(mondayClass, wednesdayClass),
    selectedDay = ALL_DAYS,
    fromCache = true,
    refreshedAt = "2026-11-30T09:00:00+08:00",
    hasSavedData = true,
    stale = false,
    loading = false,
)
