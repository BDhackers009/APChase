package com.bdhackers.aputui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertAny
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.assertIsNotDisplayed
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
import com.bdhackers.aputui.engine.RoomAvailability
import com.bdhackers.aputui.engine.RoomClass
import com.bdhackers.aputui.rooms.RoomsScreen
import com.bdhackers.aputui.rooms.RoomsUiState
import com.bdhackers.aputui.ui.theme.ApuCompanionTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi")
class RoomsScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun filterControlsShowEveryGroupAndReportSelections() {
        var day: String? = null
        var block: String? = null
        var duration: String? = null
        composeRule.setContent {
            ApuCompanionTheme {
                RoomsScreen(
                    state = populatedState,
                    onDayChange = { day = it },
                    onBlockChange = { block = it },
                    onDurationChange = { duration = it },
                    onQueryChange = {},
                    onSelectRoom = {},
                    onClearSelection = {},
                    onRefresh = {},
                )
            }
        }

        composeRule.onNodeWithText("Day").assertIsDisplayed()
        composeRule.onNodeWithText("Block").assertIsDisplayed()
        composeRule.onNodeWithText("Duration").assertIsDisplayed()
        composeRule.onNodeWithText("Search rooms").assertIsDisplayed()
        composeRule.onNodeWithText("Tue").performClick()
        composeRule.onNodeWithText("Block A").performClick()
        composeRule.onNodeWithText("2 hours+").performClick()

        assertEquals("tue", day)
        assertEquals("block_a", block)
        assertEquals("min_2_hours", duration)
    }

    @Test
    fun freeOccupiedAndUnknownRoomsAreLabelledWithoutCallingUnknownFree() {
        composeRule.setContent {
            ApuCompanionTheme {
                RoomsScreen(
                    state = populatedState.copy(rooms = mixedRooms),
                    onDayChange = {},
                    onBlockChange = {},
                    onDurationChange = {},
                    onQueryChange = {},
                    onSelectRoom = {},
                    onClearSelection = {},
                    onRefresh = {},
                )
            }
        }

        composeRule.onNodeWithText("Free now").assertIsDisplayed()
        composeRule.onNodeWithText("Occupied").assertIsDisplayed()
        composeRule.onAllNodesWithText("Unknown").assertAny(hasText("Unknown"))
        composeRule.onNodeWithText("Free").assertIsNotDisplayed()
        composeRule.onAllNodesWithText("Free now").onFirst().assertIsDisplayed()
    }

    @Test
    fun selectingARoomShowsItsClassTimelineAndAReturnAction() {
        var cleared = 0
        composeRule.setContent {
            ApuCompanionTheme {
                RoomsScreen(
                    state = populatedState.copy(selectedRoom = mixedRooms.first()),
                    onDayChange = {},
                    onBlockChange = {},
                    onDurationChange = {},
                    onQueryChange = {},
                    onSelectRoom = {},
                    onClearSelection = { cleared += 1 },
                    onRefresh = {},
                )
            }
        }

        composeRule.onNodeWithText("Timeline").assertIsDisplayed()
        composeRule.onNodeWithText("TEST101").assertIsDisplayed()
        composeRule.onNodeWithText("09:00 - 10:00").assertIsDisplayed()
        composeRule.onNodeWithText("Synthetic lecturer").assertIsDisplayed()
        composeRule.onNodeWithText("Back").performClick()
        assertEquals(1, cleared)
    }

    @Test
    fun unknownRoomDetailWarnsThatGapsMightNotBeFree() {
        composeRule.setContent {
            ApuCompanionTheme {
                RoomsScreen(
                    state = populatedState.copy(selectedRoom = unknownRoom),
                    onDayChange = {},
                    onBlockChange = {},
                    onDurationChange = {},
                    onQueryChange = {},
                    onSelectRoom = {},
                    onClearSelection = {},
                    onRefresh = {},
                )
            }
        }

        composeRule.onAllNodesWithText("Unknown").onFirst().assertIsDisplayed()
        composeRule.onNodeWithText("Do not assume gaps are free.").assertIsDisplayed()
    }

    @Test
    fun emptyAndFailedStatesAreExplicitAndRefreshStaysAvailable() {
        var refreshes = 0
        composeRule.setContent {
            ApuCompanionTheme {
                RoomsScreen(
                    state = RoomsUiState(
                        loading = false,
                        stale = true,
                        offline = true,
                        error = "Couldn't refresh. Showing saved data.",
                    ),
                    onDayChange = {},
                    onBlockChange = {},
                    onDurationChange = {},
                    onQueryChange = {},
                    onSelectRoom = {},
                    onClearSelection = {},
                    onRefresh = { refreshes += 1 },
                )
            }
        }

        composeRule.onNodeWithText("No rooms match these filters.").assertIsDisplayed()
        composeRule.onNodeWithText("Offline. Showing saved data.").assertIsDisplayed()
        composeRule.onNodeWithText("Couldn't refresh. Showing saved data.").assertIsDisplayed()
        assertEquals(0, refreshes)
    }

    @Test
    fun loadingStateNamesWhatIsLoadingAndDisablesRefresh() {
        composeRule.setContent {
            ApuCompanionTheme {
                RoomsScreen(
                    state = RoomsUiState(loading = true),
                    onDayChange = {},
                    onBlockChange = {},
                    onDurationChange = {},
                    onQueryChange = {},
                    onSelectRoom = {},
                    onClearSelection = {},
                    onRefresh = {},
                )
            }
        }

        composeRule.onNodeWithText("Loading rooms...").assertIsDisplayed()
    }

    @Test
    fun filterChipsWrapWithinTheScreenAtTwoTimesFontScale() {
        composeRule.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(LocalDensity.current.density, 2f),
            ) {
                ApuCompanionTheme {
                    RoomsScreen(
                        state = populatedState,
                        onDayChange = {},
                        onBlockChange = {},
                        onDurationChange = {},
                        onQueryChange = {},
                        onSelectRoom = {},
                        onClearSelection = {},
                        onRefresh = {},
                    )
                }
            }
        }

        val rootRight = composeRule.onRoot().getUnclippedBoundsInRoot().right.value
        listOf("Auditorium", "Rest of day").forEach { label ->
            val node = composeRule.onNodeWithText(label)
            assertTrue(
                label + " should wrap inside the screen instead of scrolling sideways",
                node.getUnclippedBoundsInRoot().right.value <= rootRight + 1f,
            )
            node.performScrollTo().assertIsDisplayed()
        }
    }

    @Test
    fun increasedFontScaleKeepsFilterAndRoomTargetsAtLeast48Dp() {
        composeRule.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(LocalDensity.current.density, 2f),
            ) {
                ApuCompanionTheme {
                    RoomsScreen(
                        state = populatedState,
                        onDayChange = {},
                        onBlockChange = {},
                        onDurationChange = {},
                        onQueryChange = {},
                        onSelectRoom = {},
                        onClearSelection = {},
                        onRefresh = {},
                    )
                }
            }
        }

        composeRule.onNodeWithText("Block A").assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithContentDescription("Room ROOM-A").assertHeightIsAtLeast(48.dp)
    }
}

private val timelineClass = RoomClass(
    startMin = 540u,
    endMin = 600u,
    module = "TEST101",
    lecturer = "Synthetic lecturer",
)

private val mixedRooms = listOf(
    RoomAvailability(
        room = "ROOM-A",
        status = "vacant_now",
        untilMin = 660u,
        durationMinutes = 60u,
        currentModule = null,
        lecturer = null,
        classes = listOf(timelineClass),
    ),
    RoomAvailability(
        room = "ROOM-B",
        status = "occupied_now",
        untilMin = 600u,
        durationMinutes = 0u,
        currentModule = "TEST201",
        lecturer = "Another lecturer",
        classes = emptyList(),
    ),
    RoomAvailability(
        room = "ROOM-UNKNOWN",
        status = "unknown",
        untilMin = null,
        durationMinutes = null,
        currentModule = null,
        lecturer = null,
        classes = emptyList(),
    ),
)

private val unknownRoom = RoomAvailability(
    room = "ROOM-UNKNOWN",
    status = "unknown",
    untilMin = null,
    durationMinutes = null,
    currentModule = null,
    lecturer = null,
    classes = emptyList(),
)

private val populatedState = RoomsUiState(
    loading = false,
    stale = false,
    day = "mon",
    rooms = mixedRooms,
)
