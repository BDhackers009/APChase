package com.bdhackers.aputui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.bdhackers.aputui.profile.ProfileScreen
import com.bdhackers.aputui.profile.ProfileUiState
import com.bdhackers.aputui.ui.theme.ApuCompanionTheme
import org.junit.Assert.assertEquals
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

        composeRule.onNodeWithText("No intakes available for this TP.").assertIsDisplayed()
        composeRule.onNodeWithText("Couldn't load your profile. Try again.").assertIsDisplayed()
        composeRule.onNodeWithText("Retry").performClick()
        assertEquals(1, retries)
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
