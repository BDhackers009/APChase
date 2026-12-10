package com.bdhackers.aputui

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.bdhackers.aputui.engine.Exam
import com.bdhackers.aputui.engine.TimetableClass
import com.bdhackers.aputui.profile.LookupSection
import com.bdhackers.aputui.profile.QuickLookupIdentity
import com.bdhackers.aputui.profile.QuickLookupScreen
import com.bdhackers.aputui.profile.QuickLookupUiState
import com.bdhackers.aputui.profile.SavedIntake
import com.bdhackers.aputui.ui.theme.ApuCompanionTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi")
class QuickLookupScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun formShowsInputLookupButtonAndSavedIntakes() {
        var uses = 0
        composeRule.setContent {
            ApuCompanionTheme {
                QuickLookupScreen(
                    state = QuickLookupUiState(
                        query = "UCFF2511CT",
                        savedIntakes = listOf(SavedIntake("UCFF2511CT", "G1")),
                    ),
                    onQueryChange = {},
                    onLookup = {},
                    onSelectIntake = {},
                    onPreviousWeek = {},
                    onNextWeek = {},
                    onSelectDay = {},
                    onSection = {},
                    onReload = {},
                    onSaveIntake = {},
                    onUseIntake = { uses += 1 },
                    onRemoveIntake = {},
                    onClearSavedIntakes = {},
                    onClear = {},
                )
            }
        }

        composeRule.onNodeWithText("Look up any student by TP number, or enter an intake code to see its exams.").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("TP number or intake code").assertIsDisplayed()
        composeRule.onNode(hasClickAction() and hasText("Look up")).assertIsDisplayed()
        composeRule.onNodeWithText("Saved intakes (1)").assertIsDisplayed()
        composeRule.onNode(hasClickAction() and hasText("UCFF2511CT / G1")).performClick()
        assertEquals(1, uses)
    }

    @Test
    fun resultShowsIdentityTimetableAndExams() {
        composeRule.setContent {
            ApuCompanionTheme {
                QuickLookupScreen(
                    state = resultState,
                    onQueryChange = {},
                    onLookup = {},
                    onSelectIntake = {},
                    onPreviousWeek = {},
                    onNextWeek = {},
                    onSelectDay = {},
                    onSection = {},
                    onReload = {},
                    onSaveIntake = {},
                    onUseIntake = {},
                    onRemoveIntake = {},
                    onClearSavedIntakes = {},
                    onClear = {},
                )
            }
        }

        composeRule.onNodeWithText("Week of 23 Nov").assertIsDisplayed()
        composeRule.onAllNodesWithText("2026-11-23", substring = true).assertCountEquals(0)
        composeRule.onNodeWithText("tp123456").assertIsDisplayed()
        composeRule.onAllNodesWithText("INTAKE-B").onFirst().assertIsDisplayed()
        composeRule.onNodeWithText("GROUP-B").assertIsDisplayed()
        composeRule.onAllNodesWithText("Timetable").onFirst().assertIsDisplayed()
        composeRule.onNodeWithText("TEST101").assertIsDisplayed()
        composeRule.onNodeWithText("Room B-06-05").assertIsDisplayed()
        composeRule.onNode(hasClickAction() and hasText("Save intake")).assertIsDisplayed()
    }

    @Test
    fun examsSectionShowsExamsAndFilter() {
        composeRule.setContent {
            ApuCompanionTheme {
                QuickLookupScreen(
                    state = resultState.copy(section = LookupSection.Exams),
                    onQueryChange = {},
                    onLookup = {},
                    onSelectIntake = {},
                    onPreviousWeek = {},
                    onNextWeek = {},
                    onSelectDay = {},
                    onSection = {},
                    onReload = {},
                    onSaveIntake = {},
                    onUseIntake = {},
                    onRemoveIntake = {},
                    onClearSavedIntakes = {},
                    onClear = {},
                )
            }
        }

        composeRule.onAllNodesWithText("Exams").onFirst().assertIsDisplayed()
        composeRule.onNodeWithText("TEST201").assertIsDisplayed()
        composeRule.onNodeWithText("Synthetic lookup exam").assertIsDisplayed()
        composeRule.onNode(hasClickAction() and hasText("Upcoming")).assertIsDisplayed()
    }

    @Test
    fun anIntakeWithoutAGroupSaysExamsFollowTheIntakeCode() {
        composeRule.setContent {
            ApuCompanionTheme {
                QuickLookupScreen(
                    state = resultState.copy(
                        identity = QuickLookupIdentity(null, "INTAKE-B", ""),
                    ),
                    onQueryChange = {},
                    onLookup = {},
                    onSelectIntake = {},
                    onPreviousWeek = {},
                    onNextWeek = {},
                    onSelectDay = {},
                    onSection = {},
                    onReload = {},
                    onSaveIntake = {},
                    onUseIntake = {},
                    onRemoveIntake = {},
                    onClearSavedIntakes = {},
                    onClear = {},
                )
            }
        }

        composeRule.onNodeWithText("Group is unknown for this intake.").assertIsDisplayed()
        composeRule.onNodeWithText("Classes and exams are matched by intake code only.")
            .assertIsDisplayed()
    }

    @Test
    fun anIntakeWithNoExamsSaysNoneArePublished() {
        composeRule.setContent {
            ApuCompanionTheme {
                QuickLookupScreen(
                    state = resultState.copy(
                        section = LookupSection.Exams,
                        upcomingExams = emptyList(),
                        pastExams = emptyList(),
                        unknownExams = emptyList(),
                    ),
                    onQueryChange = {},
                    onLookup = {},
                    onSelectIntake = {},
                    onPreviousWeek = {},
                    onNextWeek = {},
                    onSelectDay = {},
                    onSection = {},
                    onReload = {},
                    onSaveIntake = {},
                    onUseIntake = {},
                    onRemoveIntake = {},
                    onClearSavedIntakes = {},
                    onClear = {},
                )
            }
        }

        composeRule.onNodeWithText("No exams published for this intake.").assertIsDisplayed()
        composeRule.onAllNodesWithText("No exams in this group.").assertCountEquals(0)
    }

    @Test
    fun anEmptyFilterGroupStillSaysNoExamsInThisGroup() {
        composeRule.setContent {
            ApuCompanionTheme {
                QuickLookupScreen(
                    state = resultState.copy(
                        section = LookupSection.Exams,
                        upcomingExams = emptyList(),
                        pastExams = resultState.upcomingExams,
                        unknownExams = emptyList(),
                    ),
                    onQueryChange = {},
                    onLookup = {},
                    onSelectIntake = {},
                    onPreviousWeek = {},
                    onNextWeek = {},
                    onSelectDay = {},
                    onSection = {},
                    onReload = {},
                    onSaveIntake = {},
                    onUseIntake = {},
                    onRemoveIntake = {},
                    onClearSavedIntakes = {},
                    onClear = {},
                )
            }
        }

        composeRule.onNode(hasClickAction() and hasText("Upcoming")).performClick()

        composeRule.onNodeWithText("No exams in this group.").assertIsDisplayed()
        composeRule.onAllNodesWithText("No exams published for this intake.").assertCountEquals(0)
    }

    @Test
    fun doneClearsThePreview() {
        var clears = 0
        composeRule.setContent {
            ApuCompanionTheme {
                QuickLookupScreen(
                    state = resultState,
                    onQueryChange = {},
                    onLookup = {},
                    onSelectIntake = {},
                    onPreviousWeek = {},
                    onNextWeek = {},
                    onSelectDay = {},
                    onSection = {},
                    onReload = {},
                    onSaveIntake = {},
                    onUseIntake = {},
                    onRemoveIntake = {},
                    onClearSavedIntakes = {},
                    onClear = { clears += 1 },
                )
            }
        }

        composeRule.onNode(hasClickAction() and hasText("Done")).performClick()
        assertEquals(1, clears)
    }

    @Test
    fun lookupControlsKeepLargeTapTargets() {
        composeRule.setContent {
            ApuCompanionTheme {
                QuickLookupScreen(
                    state = resultState,
                    onQueryChange = {},
                    onLookup = {},
                    onSelectIntake = {},
                    onPreviousWeek = {},
                    onNextWeek = {},
                    onSelectDay = {},
                    onSection = {},
                    onReload = {},
                    onSaveIntake = {},
                    onUseIntake = {},
                    onRemoveIntake = {},
                    onClearSavedIntakes = {},
                    onClear = {},
                )
            }
        }

        composeRule.onNode(hasClickAction() and hasText("Reload")).assertHeightIsAtLeast(48.dp)
        composeRule.onNode(hasClickAction() and hasText("Save intake")).assertHeightIsAtLeast(48.dp)
        composeRule.onNode(hasClickAction() and hasText("Next")).assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun lookupButtonKeepsALargeTapTarget() {
        composeRule.setContent {
            ApuCompanionTheme {
                QuickLookupScreen(
                    state = QuickLookupUiState(query = "INTAKE-B"),
                    onQueryChange = {},
                    onLookup = {},
                    onSelectIntake = {},
                    onPreviousWeek = {},
                    onNextWeek = {},
                    onSelectDay = {},
                    onSection = {},
                    onReload = {},
                    onSaveIntake = {},
                    onUseIntake = {},
                    onRemoveIntake = {},
                    onClearSavedIntakes = {},
                    onClear = {},
                )
            }
        }

        composeRule.onNode(hasClickAction() and hasText("Look up")).assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun emptyResultShowsSuggestionHeadingAndChipsThatFireOnUseIntake() {
        var tapped: String? = null
        composeRule.setContent {
            ApuCompanionTheme {
                QuickLookupScreen(
                    state = resultState.copy(
                        identity = QuickLookupIdentity(null, "APU1F2501XX", ""),
                        availableIntakes = listOf("APU1F2501XX"),
                        classes = emptyList(),
                        suggestions = listOf("APU1F2501XX(BIS)", "APU1F2501XX(ISS)"),
                    ),
                    onQueryChange = {},
                    onLookup = {},
                    onSelectIntake = {},
                    onPreviousWeek = {},
                    onNextWeek = {},
                    onSelectDay = {},
                    onSection = {},
                    onReload = {},
                    onSaveIntake = {},
                    onUseIntake = { tapped = it },
                    onRemoveIntake = {},
                    onClearSavedIntakes = {},
                    onClear = {},
                )
            }
        }

        composeRule.onNodeWithText("Did you mean one of these intake codes?").assertIsDisplayed()
        composeRule.onNode(hasClickAction() and hasText("APU1F2501XX(BIS)")).assertIsDisplayed()
        composeRule.onNode(hasClickAction() and hasText("APU1F2501XX(ISS)")).performClick()
        assertEquals("APU1F2501XX(ISS)", tapped)
    }

    @Test
    fun noSuggestionsHidesTheHeading() {
        composeRule.setContent {
            ApuCompanionTheme {
                QuickLookupScreen(
                    state = resultState.copy(
                        identity = QuickLookupIdentity(null, "APU1F2501XX", ""),
                        availableIntakes = listOf("APU1F2501XX"),
                        classes = emptyList(),
                    ),
                    onQueryChange = {},
                    onLookup = {},
                    onSelectIntake = {},
                    onPreviousWeek = {},
                    onNextWeek = {},
                    onSelectDay = {},
                    onSection = {},
                    onReload = {},
                    onSaveIntake = {},
                    onUseIntake = {},
                    onRemoveIntake = {},
                    onClearSavedIntakes = {},
                    onClear = {},
                )
            }
        }

        composeRule.onAllNodesWithText("Did you mean one of these intake codes?").assertCountEquals(0)
    }

    @Test
    fun nonEmptyClassesHideSuggestionsEvenWhenPresent() {
        composeRule.setContent {
            ApuCompanionTheme {
                QuickLookupScreen(
                    state = resultState.copy(
                        identity = QuickLookupIdentity(null, "APU1F2501XX", ""),
                        availableIntakes = listOf("APU1F2501XX"),
                        suggestions = listOf("APU1F2501XX(ISS)"),
                    ),
                    onQueryChange = {},
                    onLookup = {},
                    onSelectIntake = {},
                    onPreviousWeek = {},
                    onNextWeek = {},
                    onSelectDay = {},
                    onSection = {},
                    onReload = {},
                    onSaveIntake = {},
                    onUseIntake = {},
                    onRemoveIntake = {},
                    onClearSavedIntakes = {},
                    onClear = {},
                )
            }
        }

        // resultState carries one class, so classes.isEmpty() is false: gate stays shut.
        composeRule.onAllNodesWithText("Did you mean one of these intake codes?").assertCountEquals(0)
        composeRule.onNodeWithText("TEST101").assertIsDisplayed()
    }

    @Test
    fun classesOnOtherDaysStillHideSuggestions() {
        composeRule.setContent {
            ApuCompanionTheme {
                QuickLookupScreen(
                    state = resultState.copy(
                        identity = QuickLookupIdentity(null, "APU1F2501XX", ""),
                        availableIntakes = listOf("APU1F2501XX"),
                        selectedDay = "TUE",
                        suggestions = listOf("APU1F2501XX(ISS)"),
                    ),
                    onQueryChange = {},
                    onLookup = {},
                    onSelectIntake = {},
                    onPreviousWeek = {},
                    onNextWeek = {},
                    onSelectDay = {},
                    onSection = {},
                    onReload = {},
                    onSaveIntake = {},
                    onUseIntake = {},
                    onRemoveIntake = {},
                    onClearSavedIntakes = {},
                    onClear = {},
                )
            }
        }

        // visibleClasses is empty for TUE, but classes is non-empty: no chips.
        composeRule.onAllNodesWithText("Did you mean one of these intake codes?").assertCountEquals(0)
    }

    @Test
    fun loadingStateShowsNoSuggestionChips() {
        composeRule.setContent {
            ApuCompanionTheme {
                QuickLookupScreen(
                    state = resultState.copy(
                        identity = QuickLookupIdentity(null, "APU1F2501XX", ""),
                        availableIntakes = listOf("APU1F2501XX"),
                        classes = emptyList(),
                        loadingData = true,
                        suggestions = listOf("APU1F2501XX(ISS)"),
                    ),
                    onQueryChange = {},
                    onLookup = {},
                    onSelectIntake = {},
                    onPreviousWeek = {},
                    onNextWeek = {},
                    onSelectDay = {},
                    onSection = {},
                    onReload = {},
                    onSaveIntake = {},
                    onUseIntake = {},
                    onRemoveIntake = {},
                    onClearSavedIntakes = {},
                    onClear = {},
                )
            }
        }

        composeRule.onAllNodesWithText("Did you mean one of these intake codes?").assertCountEquals(0)
    }

    @Test
    fun suggestionChipsKeepLargeTapTargetsAtDoubleFontScale() {
        composeRule.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(LocalDensity.current.density, 2f),
            ) {
                ApuCompanionTheme {
                    QuickLookupScreen(
                        state = resultState.copy(
                            identity = QuickLookupIdentity(null, "APU1F2501XX", ""),
                            availableIntakes = listOf("APU1F2501XX"),
                            classes = emptyList(),
                            suggestions = listOf("APU1F2501XX(ISS)"),
                        ),
                        onQueryChange = {},
                        onLookup = {},
                        onSelectIntake = {},
                        onPreviousWeek = {},
                        onNextWeek = {},
                        onSelectDay = {},
                        onSection = {},
                        onReload = {},
                        onSaveIntake = {},
                        onUseIntake = {},
                        onRemoveIntake = {},
                        onClearSavedIntakes = {},
                        onClear = {},
                    )
                }
            }
        }

        composeRule.onNodeWithText("Did you mean one of these intake codes?")
            .performScrollTo().assertIsDisplayed()
        composeRule.onNode(hasClickAction() and hasText("APU1F2501XX(ISS)"))
            .performScrollTo().assertHeightIsAtLeast(48.dp)
    }
}
private val resultState = QuickLookupUiState(
    identity = QuickLookupIdentity("tp123456", "INTAKE-B", "GROUP-B"),
    availableIntakes = listOf("INTAKE-A", "INTAKE-B"),
    week = "2026-11-23",
    classes = listOf(
        TimetableClass(
            date = "2026-11-25",
            time = "10:45 - 12:45",
            room = "B-06-05",
            loc = "B-06-05",
            module = "TEST101",
            lecturer = "TEST LECTURER",
            weekday = "WED",
        ),
    ),
    upcomingExams = listOf(
        Exam(
            endDate = null,
            since = "2026-12-10T09:00:00+08:00",
            until = null,
            module = "TEST201",
            subject = "Synthetic lookup exam",
            venue = "TEST-VENUE",
            resultDate = null,
        ),
    ),
    section = LookupSection.Timetable,
)
