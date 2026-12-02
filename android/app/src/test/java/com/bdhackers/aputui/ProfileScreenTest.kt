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
import com.bdhackers.aputui.profile.ProfileQuickLookupUiState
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
                    lookupState = ProfileQuickLookupUiState(
                        savedIntake = "INTAKE-NEW",
                        savedGroup = "GROUP-TEST",
                    ),
                    onLookupIntake = { selected = it },
                    onQuickLookup = {},
                    onReturnToProfile = {},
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
    fun activeQuickLookupShowsUnverifiedWarningAndReturnAction() {
        var returns = 0
        composeRule.setContent {
            ApuCompanionTheme {
                ProfileScreen(
                    state = savedProfile,
                    lookupState = ProfileQuickLookupUiState(
                        savedIntake = "INTAKE-NEW",
                        savedGroup = "GROUP-TEST",
                        activeIntake = "INTAKE-OLD",
                        activeGroup = "GROUP-TEST",
                    ),
                    onLookupIntake = {},
                    onQuickLookup = {},
                    onReturnToProfile = { returns += 1 },
                    onRetry = {},
                )
            }
        }

        composeRule.onNodeWithText("Quick lookup").assertIsDisplayed()
        composeRule.onNodeWithText("Historical intake group behavior is unverified.").assertIsDisplayed()
        composeRule.onAllNodesWithText("INTAKE-OLD").onFirst().assertIsDisplayed()
        composeRule.onNodeWithText("Return to profile").performClick()
        assertEquals(1, returns)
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
                    lookupState = ProfileQuickLookupUiState(),
                    onLookupIntake = {},
                    onQuickLookup = {},
                    onReturnToProfile = {},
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
    fun increasedFontScaleKeepsIntakeAndReturnTargetsAtLeast48Dp() {
        composeRule.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(LocalDensity.current.density, 2f),
            ) {
                ApuCompanionTheme {
                    ProfileScreen(
                        state = savedProfile,
                        lookupState = ProfileQuickLookupUiState(
                            savedIntake = "INTAKE-NEW",
                            savedGroup = "GROUP-TEST",
                            activeIntake = "INTAKE-OLD",
                            activeGroup = "GROUP-TEST",
                        ),
                        onLookupIntake = {},
                        onQuickLookup = {},
                        onReturnToProfile = {},
                        onRetry = {},
                    )
                }
            }
        }

        composeRule.onNodeWithText("Return to profile").assertHeightIsAtLeast(48.dp)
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
                        lookupState = ProfileQuickLookupUiState(
                            savedIntake = "INTAKE-NEW",
                            savedGroup = "GROUP-TEST",
                        ),
                        onLookupIntake = {},
                        onQuickLookup = {},
                        onReturnToProfile = {},
                        onRetry = {},
                    )
                }
            }
        }

        composeRule.onNodeWithText("View").assertHeightIsAtLeast(48.dp)
    }
}

private val savedProfile = ProfileUiState(
    isLoading = false,
    hasProfile = true,
    tp = "TEST-TP",
    intake = "INTAKE-NEW",
    group = "GROUP-TEST",
    availableIntakes = listOf("INTAKE-OLD", "INTAKE-NEW"),
)
