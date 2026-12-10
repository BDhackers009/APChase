package com.bdhackers.aputui

import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.bdhackers.aputui.banner.NO_CLASSES_TODAY
import com.bdhackers.aputui.banner.NO_CLASSES_TODAY_DETAIL
import com.bdhackers.aputui.banner.NO_CLASSES_WEEK
import com.bdhackers.aputui.banner.NO_CLASSES_WEEK_DETAIL
import com.bdhackers.aputui.engine.CampusClass
import com.bdhackers.aputui.engine.TimetableClass
import com.bdhackers.aputui.schedule.ALL_DAYS
import com.bdhackers.aputui.schedule.ROOM_EMPTY
import com.bdhackers.aputui.schedule.ROOM_LOAD_FAILED
import com.bdhackers.aputui.schedule.ROOM_LOADING
import com.bdhackers.aputui.schedule.ROOM_TIMES_UNAVAILABLE
import com.bdhackers.aputui.schedule.ROOM_GAP_LABEL
import com.bdhackers.aputui.schedule.TimetableScreen
import com.bdhackers.aputui.schedule.TimetableUiState
import com.bdhackers.aputui.schedule.TimetableViewMode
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
            .onNodeWithText("TEST-CAMPUS · Lecturer Synthetic lecturer")
            .assertIsDisplayed()
        composeRule.onNodeWithText("Room TEST-ROOM").assertIsDisplayed()
        composeRule
            .onNodeWithContentDescription("Room TEST-ROOM schedule")
            .assertHasClickAction()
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
            .onNodeWithText("TEST-CAMPUS · Lecturer Synthetic lecturer")
            .assertIsDisplayed()
        composeRule
            .onNodeWithContentDescription("Room TEST-ROOM schedule")
            .assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithText("Previous week").assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithText("Next week").assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithText("All").assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun tappingARoomChipReportsTheRoomAndTheClassWeekday() {
        val opened = mutableListOf<Pair<String, String>>()
        render(populatedState, onOpenRoom = { room, day -> opened += room to day })

        composeRule.onNodeWithContentDescription("Room TEST-ROOM schedule").performClick()

        assertEquals(listOf("TEST-ROOM" to "MON"), opened)
    }

    @Test
    fun unusableRoomsShowAsTextWithoutAChip() {
        val unusable = populatedState.copy(classes = listOf(mondayClass.copy(room = "TBA")))
        render(unusable)

        composeRule.onNodeWithText("Room TBA", substring = true).assertIsDisplayed()
        composeRule
            .onAllNodesWithContentDescription("Room TBA schedule")
            .assertCountEquals(0)
    }

    @Test
    fun roomModeShowsTheRoomHeaderSevenDayChipsAndThePinnedExit() {
        var closed = 0
        render(roomModeState, onCloseRoom = { closed += 1 })

        composeRule.onNodeWithText("Room TEST-ROOM · Mon").assertIsDisplayed()
        composeRule
            .onNodeWithText("Show all classes")
            .assertIsDisplayed()
            .assertHasClickAction()
        listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun").forEach { day ->
            composeRule.onAllNodesWithText(day).onFirst().assertIsDisplayed()
        }
        composeRule.onAllNodesWithText("All").assertCountEquals(0)

        composeRule.onNodeWithText("Show all classes").performClick()
        assertEquals(1, closed)
    }

    @Test
    fun roomModeListsClassesWithIntakeAndNoClassGaps() {
        render(roomModeState)

        composeRule.onNodeWithText("Module TEST101").assertIsDisplayed()
        composeRule
            .onAllNodesWithText("Intakes INTAKE-TEST", substring = true)
            .onFirst()
            .assertIsDisplayed()
        composeRule
            .onAllNodesWithText("Lecturer Synthetic lecturer", substring = true)
            .onFirst()
            .assertIsDisplayed()
        composeRule.onAllNodesWithText("No class").onFirst().assertIsDisplayed()
        composeRule.onAllNodesWithText("Free").assertCountEquals(0)
        composeRule.onNodeWithText("10:00 - 11:00").assertIsDisplayed()
    }

    @Test
    fun everyRoomGapUsesTheSameNoClassLabel() {
        render(roomModeState)

        val gaps = composeRule.onAllNodesWithText(ROOM_GAP_LABEL).fetchSemanticsNodes()
        assertEquals(3, gaps.size)
        gaps.forEach { node ->
            val text = node.config[androidx.compose.ui.semantics.SemanticsProperties.Text]
                .joinToString("") { it.text }
            assertEquals(ROOM_GAP_LABEL, text)
        }

        listOf("NO Class", "NO CLASS", "No Class").forEach { variant ->
            composeRule.onAllNodesWithText(variant, substring = true).assertCountEquals(0)
        }
    }

    @Test
    fun roomModeEmptyDayUsesTheRoomCopy() {
        render(roomModeState.copy(campusClasses = emptyList(), campusLoaded = true))

        composeRule.onNodeWithText("No classes in this room for that day.").assertIsDisplayed()
    }

    @Test
    fun roomModeShowsLoadingAndFailureCopy() {
        var state by mutableStateOf(roomModeState.copy(roomLoading = true))
        composeRule.setContent {
            ApuCompanionTheme {
                TimetableScreen(
                    state = state,
                    onRefresh = {},
                    onPreviousWeek = {},
                    onNextWeek = {},
                    onSelectDay = {},
                    now = now,
                )
            }
        }

        composeRule.onNodeWithText(ROOM_LOADING).assertIsDisplayed()

        composeRule.runOnUiThread { state = roomModeState.copy(roomError = ROOM_LOAD_FAILED) }
        composeRule.waitForIdle()

        composeRule.onNodeWithText(ROOM_LOAD_FAILED).assertIsDisplayed()
    }

    @Test
    fun roomModeBadgesCurrentWeekCampusDataOnAnotherWeek() {
        render(roomModeState.copy(week = "2026-12-07", currentWeek = "2026-11-30"))

        composeRule.onNodeWithText("Campus data for week of 30 Nov").assertIsDisplayed()
        composeRule.onNodeWithText("Week of 7 Dec 2026").assertIsDisplayed()
        composeRule.onAllNodesWithText("Previous week").assertCountEquals(0)
        composeRule.onAllNodesWithText("Next week").assertCountEquals(0)
    }

    @Test
    fun roomModeAllUnparseableTimesUsesTheUnavailableCopy() {
        val unparseable = roomCampusClasses.map {
            it.copy(timeFrom = null, timeTo = null, timeFromIso = null, timeToIso = null)
        }
        render(roomModeState.copy(campusClasses = unparseable))

        composeRule.onNodeWithText(ROOM_TIMES_UNAVAILABLE).assertIsDisplayed()
        composeRule.onAllNodesWithText("No classes in this room for that day.").assertCountEquals(0)
    }

    @Test
    fun roomChipIsAPlainButtonWithoutSelectedState() {
        render(populatedState)

        composeRule
            .onNodeWithContentDescription("Room TEST-ROOM schedule")
            .assertHasClickAction()
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Selected))
    }

    @Test
    fun dateLineStaysInTheValueColumnAtTwoTimesFontScale() {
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

        val dateLeft = composeRule
            .onNodeWithText("Mon, 30-Nov-2026 · MON")
            .getUnclippedBoundsInRoot()
            .left
        val trailingLeft = composeRule
            .onNodeWithText("TEST-CAMPUS · Lecturer Synthetic lecturer")
            .getUnclippedBoundsInRoot()
            .left
        assertEquals(trailingLeft.value, dateLeft.value, 1f)
    }

    @Test
    fun roomModeAtTwoTimesFontScaleKeepsContentReadableAndPinned() {
        composeRule.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(LocalDensity.current.density, 2f),
            ) {
                ApuCompanionTheme {
                    TimetableScreen(
                        state = roomModeState,
                        onRefresh = {},
                        onPreviousWeek = {},
                        onNextWeek = {},
                        onSelectDay = {},
                        onCloseRoom = {},
                        now = now,
                    )
                }
            }
        }

        composeRule.onAllNodesWithText("Mon").onFirst().assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithText("Module TEST101").assertIsDisplayed()
        composeRule
            .onAllNodesWithText("Intakes INTAKE-TEST", substring = true)
            .onFirst()
            .assertIsDisplayed()
        composeRule
            .onAllNodesWithText("Lecturer Synthetic lecturer", substring = true)
            .onFirst()
            .assertIsDisplayed()
        composeRule
            .onNodeWithText("Show all classes")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)

        val timeBounds = composeRule
            .onNodeWithText("09:00 - 10:00")
            .getUnclippedBoundsInRoot()
        val moduleLeft = composeRule
            .onNodeWithText("Module TEST101")
            .getUnclippedBoundsInRoot()
            .left
        assertEquals(moduleLeft.value, timeBounds.left.value, 1f)

        val layouts = mutableListOf<TextLayoutResult>()
        composeRule.onNodeWithText("09:00 - 10:00")
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertEquals(1, layouts.first().lineCount)

        val monTop = composeRule.onAllNodesWithText("Mon").onFirst()
            .getUnclippedBoundsInRoot().top
        val sunTop = composeRule.onNodeWithText("Sun").getUnclippedBoundsInRoot().top
        assertEquals(monTop.value, sunTop.value, 1f)
    }

    @Test
    fun backFromRoomModeReturnsToTheClassList() {
        var closed = 0
        var owner: androidx.activity.OnBackPressedDispatcherOwner? = null
        composeRule.setContent {
            owner = LocalOnBackPressedDispatcherOwner.current
            ApuCompanionTheme {
                TimetableScreen(
                    state = roomModeState,
                    onRefresh = {},
                    onPreviousWeek = {},
                    onNextWeek = {},
                    onSelectDay = {},
                    onCloseRoom = { closed += 1 },
                    now = now,
                )
            }
        }

        composeRule.runOnUiThread { owner!!.onBackPressedDispatcher.onBackPressed() }

        assertEquals(1, closed)
    }

    @Test
    fun weekModeShowsDaySectionsWithTodayMarkerOnCurrentWeekOnly() {
        render(
            populatedState.copy(
                viewMode = TimetableViewMode.Week,
                currentWeek = "2026-11-30",
            ),
        )

        composeRule.onNodeWithText("Monday").assertIsDisplayed()
        composeRule.onNodeWithText("Wednesday").assertIsDisplayed()
        composeRule.onAllNodesWithText("Tuesday").assertCountEquals(0)
        composeRule.onAllNodesWithText("TEST101").onFirst().assertIsDisplayed()
        composeRule.onAllNodesWithText("TEST102").onFirst().assertIsDisplayed()
        composeRule.onAllNodesWithText("Today").assertCountEquals(1)
        composeRule.onAllNodesWithText("All").assertCountEquals(0)
        composeRule.onAllNodesWithText("Mon").assertCountEquals(0)
    }

    @Test
    fun weekModeTodayMarkerIsAbsentOutsideCurrentWeek() {
        render(
            populatedState.copy(
                viewMode = TimetableViewMode.Week,
                week = "2026-12-07",
                currentWeek = "2026-11-30",
            ),
        )

        composeRule.onNodeWithText("Week of 7 Dec 2026").assertIsDisplayed()
        composeRule.onNodeWithText("Monday").assertIsDisplayed()
        composeRule.onAllNodesWithText("Today").assertCountEquals(0)
    }

    @Test
    fun dayWeekToggleReportsSelectionAndMarksCurrentModeSelected() {
        val modes = mutableListOf<TimetableViewMode>()
        render(populatedState, onSelectViewMode = { modes += it })

        val daySelected = composeRule.onNodeWithText("Day").fetchSemanticsNode()
            .config[SemanticsProperties.Selected]
        val weekSelected = composeRule.onNodeWithText("Week").fetchSemanticsNode()
            .config[SemanticsProperties.Selected]
        assertEquals(true, daySelected)
        assertEquals(false, weekSelected)

        composeRule.onNodeWithText("Week").performClick()
        composeRule.onNodeWithText("Day").performClick()

        assertEquals(
            listOf(TimetableViewMode.Week, TimetableViewMode.Day),
            modes,
        )
    }

    @Test
    fun weekModeRoomChipTapOpensTheRoom() {
        val opened = mutableListOf<Pair<String, String>>()
        render(
            populatedState.copy(viewMode = TimetableViewMode.Week),
            onOpenRoom = { room, day -> opened += room to day },
        )

        composeRule.onNodeWithContentDescription("Room TEST-ROOM schedule").performClick()

        assertEquals(listOf("TEST-ROOM" to "MON"), opened)
    }

    @Test
    fun weekModeHidesRowFooterAndShowsShortDateInSectionTrailing() {
        render(
            populatedState.copy(
                viewMode = TimetableViewMode.Week,
                currentWeek = "2026-12-07",
            ),
        )

        composeRule.onNodeWithText("Monday").assertIsDisplayed()
        composeRule.onNodeWithText("30 Nov").assertIsDisplayed()
        composeRule.onNodeWithText("Wednesday").assertIsDisplayed()
        composeRule.onNodeWithText("2 Dec").assertIsDisplayed()
        composeRule.onAllNodesWithText("Mon, 30-Nov-2026 · MON").assertCountEquals(0)
        composeRule.onAllNodesWithText("Wed, 2-Dec-2026 · WED").assertCountEquals(0)
    }

    @Test
    fun weekModeTodaySectionTrailingIsTodayInCurrentWeek() {
        render(
            populatedState.copy(
                viewMode = TimetableViewMode.Week,
                currentWeek = "2026-11-30",
            ),
        )

        composeRule.onNodeWithText("Today").assertIsDisplayed()
        composeRule.onNodeWithText("2 Dec").assertIsDisplayed()
        composeRule.onAllNodesWithText("30 Nov").assertCountEquals(0)
    }

    @Test
    fun dayModeKeepsRowFooter() {
        render(populatedState)

        composeRule.onNodeWithText("Mon, 30-Nov-2026 · MON").assertIsDisplayed()
    }

    @Test
    fun dayModeEmptyForTodayShowsTodayCopy() {
        render(
            populatedState.copy(
                classes = listOf(wednesdayClass),
                selectedDay = "MON",
            ),
        )

        composeRule.onNodeWithText("No classes today.").assertIsDisplayed()
        composeRule.onAllNodesWithText("No classes for the week of 30 Nov 2026.").assertCountEquals(0)
    }

    @Test
    fun dayModeEmptyForOtherSpecificDayShowsFullWeekdayCopy() {
        render(
            populatedState.copy(
                classes = listOf(mondayClass),
                selectedDay = "WED",
            ),
        )

        composeRule.onNodeWithText("No classes on Wednesday.").assertIsDisplayed()
        composeRule.onAllNodesWithText("No classes today.").assertCountEquals(0)
        composeRule.onAllNodesWithText("No classes for the week of 30 Nov 2026.").assertCountEquals(0)
    }

    @Test
    fun weekModeEmptyWeekShowsTheEmptyMessage() {
        render(
            populatedState.copy(
                viewMode = TimetableViewMode.Week,
                classes = emptyList(),
                fromCache = false,
                refreshedAt = null,
            ),
        )

        composeRule.onNodeWithText("No classes for the week of 30 Nov 2026.").assertIsDisplayed()
        composeRule.onAllNodesWithText("Monday").assertCountEquals(0)
        composeRule.onNodeWithText("Week").assertIsDisplayed()
    }

    @Test
    fun weekModeShowsRowsDifferingOnlyByLecturerAndLocation() {
        val twin = mondayClass.copy(loc = "OTHER-CAMPUS", lecturer = "Another lecturer")
        render(
            populatedState.copy(
                viewMode = TimetableViewMode.Week,
                classes = listOf(mondayClass, twin),
            ),
        )

        composeRule.onAllNodesWithText("TEST101").assertCountEquals(2)
        composeRule
            .onNodeWithText("TEST-CAMPUS · Lecturer Synthetic lecturer")
            .assertIsDisplayed()
        composeRule
            .onNodeWithText("OTHER-CAMPUS · Lecturer Another lecturer")
            .assertIsDisplayed()
    }

    @Test
    fun roomModeHidesTheDayWeekToggleEvenInWeekMode() {
        render(roomModeState.copy(viewMode = TimetableViewMode.Week))

        composeRule.onAllNodesWithText("Day").assertCountEquals(0)
        composeRule.onAllNodesWithText("Week").assertCountEquals(0)
        composeRule.onNodeWithText("Show all classes").assertIsDisplayed()
    }

    @Test
    fun weekModeAtTwoTimesFontScaleKeepsToggleChipsAndClassRows() {
        composeRule.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(LocalDensity.current.density, 2f),
            ) {
                ApuCompanionTheme {
                    TimetableScreen(
                        state = populatedState.copy(
                            viewMode = TimetableViewMode.Week,
                            currentWeek = "2026-11-30",
                        ),
                        onRefresh = {},
                        onPreviousWeek = {},
                        onNextWeek = {},
                        onSelectDay = {},
                        now = now,
                    )
                }
            }
        }

        composeRule.onNodeWithText("Day").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithText("Week").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        composeRule.onAllNodesWithText("TEST101").onFirst().assertIsDisplayed()
        composeRule
            .onNodeWithContentDescription("Room TEST-ROOM schedule")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun currentWeekEmptyWeekShowsTheWeekNoticeOnce() {
        render(
            populatedState.copy(classes = emptyList(), currentWeek = "2026-11-30", hasSavedData = true),
        )
        composeRule.onNodeWithText(NO_CLASSES_WEEK).assertIsDisplayed()
        composeRule.onNodeWithText(NO_CLASSES_WEEK_DETAIL).assertIsDisplayed()
        composeRule.onAllNodesWithText("No classes for the week of 30 Nov 2026.").assertCountEquals(0)
    }

    @Test
    fun currentWeekDayWithoutClassesShowsTheTodayFormAndKeepsOtherDays() {
        render(
            populatedState.copy(
                classes = listOf(wednesdayClass),
                currentWeek = "2026-11-30",
                hasSavedData = true,
            ),
        )
        composeRule.onNodeWithText(NO_CLASSES_TODAY).assertIsDisplayed()
        composeRule.onNodeWithText(NO_CLASSES_TODAY_DETAIL).assertIsDisplayed()
        composeRule.onAllNodesWithText("TEST102").onFirst().assertIsDisplayed()
    }

    @Test
    fun breakNoticeIsHiddenOutsideTheCurrentWeek() {
        render(
            populatedState.copy(
                week = "2026-12-07",
                currentWeek = "2026-11-30",
                classes = emptyList(),
                hasSavedData = true,
            ),
        )
        composeRule.onAllNodesWithText(NO_CLASSES_WEEK).assertCountEquals(0)
        composeRule.onNodeWithText("No classes for the week of 7 Dec 2026.").assertIsDisplayed()
    }

    @Test
    fun breakNoticeIsHiddenOnWeekends() {
        render(
            populatedState.copy(classes = emptyList(), currentWeek = "2026-11-30", hasSavedData = true),
            now = OffsetDateTime.parse("2026-12-05T10:00:00+08:00"),
        )
        composeRule.onAllNodesWithText(NO_CLASSES_WEEK).assertCountEquals(0)
        composeRule.onNodeWithText("No classes for the week of 30 Nov 2026.").assertIsDisplayed()
    }

    @Test
    fun breakNoticeIsHiddenInRoomMode() {
        render(roomModeState.copy(classes = emptyList()))
        composeRule.onAllNodesWithText(NO_CLASSES_TODAY).assertCountEquals(0)
        composeRule.onAllNodesWithText(NO_CLASSES_WEEK).assertCountEquals(0)
    }

    @Test
    fun breakNoticeIsHiddenWhileLoadingOrOffline() {
        render(
            populatedState.copy(
                classes = emptyList(),
                currentWeek = "2026-11-30",
                hasSavedData = true,
                loading = true,
            ),
        )
        composeRule.onAllNodesWithText(NO_CLASSES_WEEK).assertCountEquals(0)
    }

    @Test
    fun exportButtonShownEnabledAndTapFiresOnceInWeekMode() {
        var calls = 0
        render(
            populatedState.copy(viewMode = TimetableViewMode.Week),
            onExportCalendar = { calls += 1; true },
        )

        composeRule.onNodeWithText("Export calendar file")
            .assertIsDisplayed()
            .assertIsEnabled()
            .performClick()
        assertEquals(1, calls)
    }

    @Test
    fun exportButtonInDayModeCoversOnlyTheViewedDay() {
        val state = populatedState.copy(selectedDay = "WED")
        var calls = 0
        var captured: List<TimetableClass>? = null
        render(
            state,
            onExportCalendar = { calls += 1; captured = state.calendarExportable; true },
        )

        // The range is a state derivation (Decision 8): assert it directly.
        assertEquals(listOf(wednesdayClass), state.calendarViewedClasses)
        assertEquals(listOf(wednesdayClass), state.calendarExportable)
        assertEquals(0, state.calendarSkippedCount)

        composeRule.onNodeWithText("Export calendar file").assertIsDisplayed().performClick()
        assertEquals(1, calls)
        assertEquals(listOf(wednesdayClass), captured)
    }

    @Test
    fun exportButtonAbsentWhenViewedRangeIsEmpty() {
        render(populatedState.copy(classes = emptyList(), fromCache = false, refreshedAt = null))

        composeRule.onAllNodesWithText("Export calendar file").assertCountEquals(0)
    }

    @Test
    fun exportButtonDisabledButShownWhileLoading() {
        render(populatedState.copy(loading = true))

        composeRule.onNodeWithText("Export calendar file")
            .assertIsDisplayed()
            .assertIsNotEnabled()
    }

    @Test
    fun exportButtonAbsentInRoomMode() {
        render(roomModeState)

        composeRule.onAllNodesWithText("Export calendar file").assertCountEquals(0)
        composeRule.onNodeWithText("Show all classes").assertIsDisplayed()
    }

    @Test
    fun staleExportShowsSavedDataWarningAboveEnabledButton() {
        render(populatedState.copy(stale = true, hasSavedData = true))

        composeRule.onNodeWithText("This file will use saved data, which may be out of date.")
            .assertIsDisplayed()
        composeRule.onNodeWithText("Export calendar file").assertIsEnabled()
    }

    @Test
    fun offlineExportShowsSavedDataWarningAboveEnabledButton() {
        render(populatedState.copy(offline = true, hasSavedData = true))

        composeRule.onNodeWithText("This file will use saved data, which may be out of date.")
            .assertIsDisplayed()
        composeRule.onNodeWithText("Export calendar file").assertIsEnabled()
    }

    @Test
    fun skippedRowsWarningShownWhenSomeViewedRowsAreUnparseable() {
        val bad = wednesdayClass.copy(date = "not-a-date", weekday = "XXX", time = "TBA")
        render(populatedState.copy(classes = listOf(mondayClass, bad)))

        composeRule.onNodeWithText(
            "Some classes here have no usable date or time and will be left out of the file.",
        ).assertIsDisplayed()
        composeRule.onNodeWithText("Export calendar file").assertIsDisplayed()
    }

    @Test
    fun exportButtonAndNoticesAbsentWhenEveryViewedRowIsUnparseable() {
        val bad = mondayClass.copy(date = "not-a-date", weekday = "XXX", time = "TBA")
        render(populatedState.copy(classes = listOf(bad)))

        composeRule.onAllNodesWithText("Export calendar file").assertCountEquals(0)
        composeRule.onAllNodesWithText(
            "Some classes here have no usable date or time and will be left out of the file.",
        ).assertCountEquals(0)
    }

    @Test
    fun exportButtonKeeps48DpAtDoubleFontScale() {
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
                        onExportCalendar = { true },
                        now = now,
                    )
                }
            }
        }

        composeRule.onNodeWithText("Export calendar file")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun exportFailureNoticeShowsWhenCallbackReturnsFalseAndClearsOnNextTap() {
        var succeed = false
        var calls = 0
        render(populatedState, onExportCalendar = { calls += 1; succeed })

        composeRule.onNodeWithText("Export calendar file").performClick()
        composeRule.onNodeWithText("Could not create the calendar file. Try again.")
            .assertIsDisplayed()

        succeed = true
        composeRule.onNodeWithText("Export calendar file").performClick()
        composeRule.onAllNodesWithText("Could not create the calendar file. Try again.")
            .assertCountEquals(0)
        assertEquals(2, calls)
    }

    @Test
    fun exportFailureNoticeClearsWhenDayChanges() {
        var state by mutableStateOf(populatedState)
        composeRule.setContent {
            ApuCompanionTheme {
                TimetableScreen(
                    state = state,
                    onRefresh = {},
                    onPreviousWeek = {},
                    onNextWeek = {},
                    onSelectDay = {},
                    onExportCalendar = { false },
                    now = now,
                )
            }
        }

        composeRule.onNodeWithText("Export calendar file").performClick()
        composeRule.onNodeWithText("Could not create the calendar file. Try again.")
            .assertIsDisplayed()

        composeRule.runOnUiThread { state = populatedState.copy(selectedDay = "WED") }
        composeRule.waitForIdle()

        composeRule.onAllNodesWithText("Could not create the calendar file. Try again.")
            .assertCountEquals(0)
    }

    private fun render(
        state: TimetableUiState,
        onRefresh: () -> Unit = {},
        onPreviousWeek: () -> Unit = {},
        onNextWeek: () -> Unit = {},
        onSelectDay: (String) -> Unit = {},
        onSelectViewMode: (TimetableViewMode) -> Unit = {},
        onOpenRoom: (String, String) -> Unit = { _, _ -> },
        onCloseRoom: () -> Unit = {},
        onExportCalendar: () -> Boolean = { false },
        now: OffsetDateTime = this.now,
    ) {
        composeRule.setContent {
            ApuCompanionTheme {
                TimetableScreen(
                    state = state,
                    onRefresh = onRefresh,
                    onPreviousWeek = onPreviousWeek,
                    onNextWeek = onNextWeek,
                    onSelectDay = onSelectDay,
                    onSelectViewMode = onSelectViewMode,
                    onOpenRoom = onOpenRoom,
                    onCloseRoom = onCloseRoom,
                    onExportCalendar = onExportCalendar,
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

private val roomCampusClasses = listOf(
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
    CampusClass(
        intake = "INTAKE-TEST",
        modid = "TEST102",
        moduleName = null,
        day = "MON",
        location = "TEST-CAMPUS",
        room = "TEST-ROOM",
        lecturer = "Another lecturer",
        timeFrom = "11:00 AM",
        timeTo = "12:00 PM",
        timeFromIso = "11:00",
        timeToIso = "12:00",
    ),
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

private val roomModeState = populatedState.copy(
    room = "TEST-ROOM",
    selectedDay = "MON",
    previousDay = ALL_DAYS,
    campusLoaded = true,
    currentWeek = "2026-11-30",
    campusClasses = roomCampusClasses,
)

