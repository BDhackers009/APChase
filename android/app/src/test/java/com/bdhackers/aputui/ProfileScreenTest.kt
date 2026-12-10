package com.bdhackers.aputui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.bdhackers.aputui.profile.ProfileScreen
import com.bdhackers.aputui.profile.ProfileUiState
import com.bdhackers.aputui.ui.theme.ApuCompanionTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi")
class ProfileScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun profileShowsSavedIdentityAndEveryAvailableIntake() {
        var selected: String? = null
        composeRule.setContent {
            ApuCompanionTheme {
                ProfileScreen(
                    state = savedProfile,
                    onLookupIntake = { selected = it },
                    onQuickLookup = {},
                    onSwitchStudent = {},
                    onRetry = {},
                )
            }
        }

        composeRule.onNodeWithText("TP").assertIsDisplayed()
        composeRule.onNodeWithText("TEST-TP").assertIsDisplayed()
        composeRule.onNodeWithText("Intake").assertIsDisplayed()
        composeRule.onAllNodesWithText("INTAKE-NEW").onFirst().assertIsDisplayed()
        composeRule.onNodeWithText("Group").assertIsDisplayed()
        composeRule.onNodeWithText("GROUP-TEST").assertIsDisplayed()
        composeRule.onNodeWithText("Available intakes").assertIsDisplayed()
        composeRule.onNodeWithText("INTAKE-OLD").assertIsDisplayed()
        composeRule.onAllNodesWithText("View").onFirst().performClick()
        assertEquals("INTAKE-OLD", selected)
    }

    @Test
    fun viewOpensTheIntakeWithoutShowingAPreview() {
        var selected: String? = null
        composeRule.setContent {
            ApuCompanionTheme {
                ProfileScreen(
                    state = savedProfile,
                    onLookupIntake = { selected = it },
                    onQuickLookup = {},
                    onSwitchStudent = {},
                    onRetry = {},
                )
            }
        }

        composeRule.onAllNodesWithText("View").onFirst().performClick()

        assertEquals("INTAKE-OLD", selected)
        composeRule.onAllNodesWithText("Quick lookup").assertCountEquals(0)
        composeRule.onAllNodesWithText("Historical intake group behavior is unverified.")
            .assertCountEquals(0)
    }

    @Test
    fun switchStudentAsksBeforeClearingEverything() {
        var switches = 0
        composeRule.setContent {
            ApuCompanionTheme {
                ProfileScreen(
                    state = savedProfile,
                    onLookupIntake = {},
                    onQuickLookup = {},
                    onSwitchStudent = { switches += 1 },
                    onRetry = {},
                )
            }
        }

        composeRule.onNodeWithText("Switch student").performClick()

        assertEquals(0, switches)
        composeRule.onNodeWithText(SWITCH_EXPLANATION).assertIsDisplayed()
        composeRule.onNodeWithText("Cancel").assertIsDisplayed()

        composeRule.onNodeWithText("Switch student").performClick()

        assertEquals(1, switches)
    }

    @Test
    fun confirmingSwitchDemotesLookupFromPrimary() {
        composeRule.setContent {
            ApuCompanionTheme {
                ProfileScreen(
                    state = savedProfile,
                    onLookupIntake = {},
                    onQuickLookup = {},
                    onSwitchStudent = {},
                    onRetry = {},
                )
            }
        }

        fun textColor(label: String): androidx.compose.ui.graphics.Color {
            val layouts = mutableListOf<TextLayoutResult>()
            composeRule.onNodeWithText(label)
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            return layouts.first().layoutInput.style.color
        }

        val lookupBefore = textColor("Look up a student")
        // Move to switch-confirm state: "Look up a student" must no longer be the
        // filled Primary (signalInk on signal); it renders Quiet (ink) while the
        // confirm "Switch student" is the sole Primary.
        composeRule.onNodeWithText("Switch student").performClick()
        composeRule.onNodeWithText("Switch student").assertIsDisplayed()
        val lookupDuring = textColor("Look up a student")
        val confirmColor = textColor("Switch student")
        assertNotEquals(
            "Look up a student should be demoted from Primary while confirming",
            lookupBefore,
            lookupDuring,
        )
        assertEquals(
            "Switch student confirm should keep the Primary text colour",
            lookupBefore,
            confirmColor,
        )
    }

    @Test
    fun cancelKeepsTheStudentSignedIn() {
        var switches = 0
        composeRule.setContent {
            ApuCompanionTheme {
                ProfileScreen(
                    state = savedProfile,
                    onLookupIntake = {},
                    onQuickLookup = {},
                    onSwitchStudent = { switches += 1 },
                    onRetry = {},
                )
            }
        }

        composeRule.onNodeWithText("Switch student").performClick()
        composeRule.onNodeWithText("Cancel").performClick()

        assertEquals(0, switches)
        composeRule.onAllNodesWithText(SWITCH_EXPLANATION).assertCountEquals(0)
    }

    @Test
    fun aFailedSwitchErrorIsShown() {
        composeRule.setContent {
            ApuCompanionTheme {
                ProfileScreen(
                    state = savedProfile.copy(syncError = "Couldn't switch student. Try again."),
                    onLookupIntake = {},
                    onQuickLookup = {},
                    onSwitchStudent = {},
                    onRetry = {},
                )
            }
        }

        composeRule.onNodeWithText("Couldn't switch student. Try again.").assertIsDisplayed()
    }

    @Test
    fun noAvailableIntakesAndLoadFailureAreExplicit() {
        var retries = 0
        composeRule.setContent {
            ApuCompanionTheme {
                ProfileScreen(
                    state = savedProfile.copy(
                        availableIntakes = emptyList(),
                        loadError = "Couldn't load your profile. Try again.",
                    ),
                    onLookupIntake = {},
                    onQuickLookup = {},
                    onSwitchStudent = {},
                    onRetry = { retries += 1 },
                )
            }
        }

        composeRule.onNodeWithText("Couldn't load your profile. Try again.").assertIsDisplayed()
        composeRule.onNodeWithText("Retry").performClick()
        assertEquals(1, retries)
        composeRule.onNode(hasScrollToIndexAction()).performScrollToIndex(1)
        composeRule.onNodeWithText("No intakes available for this TP.").assertIsDisplayed()
    }

    @Test
    fun increasedFontScaleKeepsIntakeActionAtLeast48Dp() {
        composeRule.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(LocalDensity.current.density, 2f),
            ) {
                ApuCompanionTheme {
                    ProfileScreen(
                        state = savedProfile.copy(availableIntakes = listOf("INTAKE-OLD")),
                        onLookupIntake = {},
                        onQuickLookup = {},
                        onSwitchStudent = {},
                        onRetry = {},
                    )
                }
            }
        }

        composeRule.onNodeWithText("View").assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithText("Switch student").assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun emergencyHotlineSectionShowsBothRowsVerbatim() {
        composeRule.setContent {
            ApuCompanionTheme {
                ProfileScreen(
                    state = savedProfile,
                    onLookupIntake = {},
                    onQuickLookup = {},
                    onSwitchStudent = {},
                    onRetry = {},
                    onDialEmergency = { true },
                )
            }
        }

        composeRule.onNodeWithText("Emergency Hotline").assertIsDisplayed()
        composeRule.onNodeWithText("Night Hotline").assertIsDisplayed()
        composeRule.onNodeWithText("017-238 1300").assertIsDisplayed()
        composeRule.onNodeWithText("(7:00 pm - 7:00 am)").assertIsDisplayed()
        composeRule.onNodeWithText("Off-Day Hotline").assertIsDisplayed()
        composeRule.onNodeWithText("017-379 1700").assertIsDisplayed()
        composeRule.onNodeWithText("(Weekends and public holidays, 7:00 am - 7:00 pm)").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Call Night Hotline 017-238 1300").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Call Off-Day Hotline 017-379 1700").assertIsDisplayed()
        composeRule.onAllNodesWithText("Could not open the dialer. Try again.").assertCountEquals(0)
    }

    @Test
    fun tappingEmergencyRowsFiresCallbackWithDisplayNumbers() {
        val calls = mutableListOf<String>()
        composeRule.setContent {
            ApuCompanionTheme {
                ProfileScreen(
                    state = savedProfile,
                    onLookupIntake = {},
                    onQuickLookup = {},
                    onSwitchStudent = {},
                    onRetry = {},
                    onDialEmergency = { displayNumber ->
                        calls += displayNumber
                        true
                    },
                )
            }
        }

        composeRule.onNodeWithContentDescription("Call Night Hotline 017-238 1300").performClick()
        assertEquals(listOf("017-238 1300"), calls)

        composeRule.onNodeWithContentDescription("Call Off-Day Hotline 017-379 1700").performClick()
        assertEquals(listOf("017-238 1300", "017-379 1700"), calls)
    }

    @Test
    fun failedDialShowsNoticeAndNextSuccessfulTapClearsIt() {
        var dialResult = false
        composeRule.setContent {
            ApuCompanionTheme {
                ProfileScreen(
                    state = savedProfile,
                    onLookupIntake = {},
                    onQuickLookup = {},
                    onSwitchStudent = {},
                    onRetry = {},
                    onDialEmergency = { dialResult },
                )
            }
        }

        composeRule.onNodeWithContentDescription("Call Night Hotline 017-238 1300").performClick()
        composeRule.onNodeWithText("Could not open the dialer. Try again.").assertIsDisplayed()

        dialResult = true
        composeRule.onNodeWithContentDescription("Call Night Hotline 017-238 1300").performClick()
        composeRule.onAllNodesWithText("Could not open the dialer. Try again.").assertCountEquals(0)
    }

    @Test
    fun emergencyHotlineRendersWithDefaultDialCallback() {
        composeRule.setContent {
            ApuCompanionTheme {
                ProfileScreen(
                    state = savedProfile,
                    onLookupIntake = {},
                    onQuickLookup = {},
                    onSwitchStudent = {},
                    onRetry = {},
                )
            }
        }

        composeRule.onNodeWithText("Emergency Hotline").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Call Night Hotline 017-238 1300").performClick()
        composeRule.onNodeWithText("Could not open the dialer. Try again.").assertIsDisplayed()
    }

    @Test
    fun emergencyHotlineRendersForBlankProfile() {
        composeRule.setContent {
            ApuCompanionTheme {
                ProfileScreen(
                    state = ProfileUiState(isLoading = false),
                    onLookupIntake = {},
                    onQuickLookup = {},
                    onSwitchStudent = {},
                    onRetry = {},
                    onDialEmergency = { true },
                )
            }
        }

        composeRule.onNodeWithText("Emergency Hotline").assertIsDisplayed()
        composeRule.onNodeWithText("Night Hotline").assertIsDisplayed()
        composeRule.onNodeWithText("017-238 1300").assertIsDisplayed()
        composeRule.onNodeWithText("(7:00 pm - 7:00 am)").assertIsDisplayed()
        composeRule.onNodeWithText("Off-Day Hotline").assertIsDisplayed()
        composeRule.onNodeWithText("017-379 1700").assertIsDisplayed()
        composeRule.onNodeWithText("(Weekends and public holidays, 7:00 am - 7:00 pm)").assertIsDisplayed()
    }

    @Test
    fun increasedFontScaleKeepsEmergencyRowsAtLeast48Dp() {
        composeRule.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(LocalDensity.current.density, 2f),
            ) {
                ApuCompanionTheme {
                    ProfileScreen(
                        state = savedProfile.copy(availableIntakes = listOf("INTAKE-OLD")),
                        onLookupIntake = {},
                        onQuickLookup = {},
                        onSwitchStudent = {},
                        onRetry = {},
                        onDialEmergency = { true },
                    )
                }
            }
        }

        composeRule.onNodeWithContentDescription("Call Night Hotline 017-238 1300")
            .assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithContentDescription("Call Off-Day Hotline 017-379 1700")
            .assertHeightIsAtLeast(48.dp)
    }
}

private const val SWITCH_EXPLANATION =
    "Switching clears your saved TP, intake and group, the APU sign-in and the saved attendance on this device."

private val savedProfile = ProfileUiState(
    isLoading = false,
    hasProfile = true,
    tp = "TEST-TP",
    intake = "INTAKE-NEW",
    group = "GROUP-TEST",
    availableIntakes = listOf("INTAKE-OLD", "INTAKE-NEW"),
)
