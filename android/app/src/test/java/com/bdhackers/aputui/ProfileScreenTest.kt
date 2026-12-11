package com.bdhackers.aputui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.bdhackers.aputui.profile.ProfileScreen
import com.bdhackers.aputui.updates.RELEASES_BASE_URL
import com.bdhackers.aputui.updates.UpdateFailureKind
import com.bdhackers.aputui.updates.UpdateManifest
import com.bdhackers.aputui.updates.UpdateUiState
import java.io.File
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

        // The App update section pushes the intake row below the first fold at 2x.
        composeRule.onNode(hasScrollToIndexAction()).performScrollToIndex(1)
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

    @Test
    fun appUpdateSectionIsAbsentWhenUpdatesAreDisabled() {
        composeRule.setContent {
            ApuCompanionTheme {
                ProfileScreen(
                    state = savedProfile,
                    onLookupIntake = {},
                    onQuickLookup = {},
                    onSwitchStudent = {},
                    onRetry = {},
                    updatesEnabled = false,
                )
            }
        }

        composeRule.onAllNodesWithText("App update").assertCountEquals(0)
        composeRule.onAllNodesWithText("Check for updates").assertCountEquals(0)
    }

    @Test
    fun idleUpdateSectionShowsCheckActionAndFiresCallback() {
        var checks = 0
        composeRule.setContent {
            ApuCompanionTheme {
                ProfileScreen(
                    state = savedProfile,
                    onLookupIntake = {},
                    onQuickLookup = {},
                    onSwitchStudent = {},
                    onRetry = {},
                    updateState = UpdateUiState.Idle,
                    updatesEnabled = true,
                    onCheckForUpdate = { checks += 1 },
                )
            }
        }

        composeRule.onAllNodesWithText("App update").assertCountEquals(1)
        composeRule.onAllNodesWithText("Check for updates").assertCountEquals(1)
        composeRule.onNodeWithText("Check for updates").performClick()
        assertEquals(1, checks)
    }

    @Test
    fun checkingUpdateSectionShowsLoadingCheckAction() {
        composeRule.setContent {
            ApuCompanionTheme {
                ProfileScreen(
                    state = savedProfile,
                    onLookupIntake = {},
                    onQuickLookup = {},
                    onSwitchStudent = {},
                    onRetry = {},
                    updateState = UpdateUiState.Checking(manual = true),
                    updatesEnabled = true,
                )
            }
        }

        composeRule.onNode(hasClickAction() and hasText("Check for updates")).assertIsNotEnabled()
    }

    @Test
    fun availableUpdateShowsVersionAndFiresDownloadAndDismiss() {
        var downloads = 0
        var dismissals = 0
        composeRule.setContent {
            ApuCompanionTheme {
                ProfileScreen(
                    state = savedProfile,
                    onLookupIntake = {},
                    onQuickLookup = {},
                    onSwitchStudent = {},
                    onRetry = {},
                    updateState = UpdateUiState.Available(updateManifestFixture()),
                    updatesEnabled = true,
                    onDownloadUpdate = { downloads += 1 },
                    onDismissUpdate = { dismissals += 1 },
                )
            }
        }

        composeRule.onAllNodesWithText("Update available: 0.1.1").assertCountEquals(1)
        composeRule.onNodeWithText("Download").performClick()
        assertEquals(1, downloads)
        composeRule.onNodeWithText("Not now").performClick()
        assertEquals(1, dismissals)
    }

    @Test
    fun downloadingUpdateShowsIntegerPercent() {
        val manifest = updateManifestFixture().copy(sizeBytes = 200L)
        composeRule.setContent {
            ApuCompanionTheme {
                ProfileScreen(
                    state = savedProfile,
                    onLookupIntake = {},
                    onQuickLookup = {},
                    onSwitchStudent = {},
                    onRetry = {},
                    updateState = UpdateUiState.Downloading(
                        manifest = manifest,
                        downloadedBytes = 50L,
                        totalBytes = 200L,
                    ),
                    updatesEnabled = true,
                )
            }
        }

        composeRule.onAllNodesWithText("Downloading\u2026 25%").assertCountEquals(1)
        composeRule.onAllNodesWithText("Download").assertCountEquals(0)
    }

    @Test
    fun readyUpdateFiresInstallWithDownloadedFile() {
        val file = File("updates/apchase-update-2.apk")
        var installed: File? = null
        composeRule.setContent {
            ApuCompanionTheme {
                ProfileScreen(
                    state = savedProfile,
                    onLookupIntake = {},
                    onQuickLookup = {},
                    onSwitchStudent = {},
                    onRetry = {},
                    updateState = UpdateUiState.ReadyToInstall(updateManifestFixture(), file),
                    updatesEnabled = true,
                    canInstallUpdates = true,
                    onInstallUpdate = { installed = it },
                )
            }
        }

        composeRule.onAllNodesWithText("Update 0.1.1 downloaded.").assertCountEquals(1)
        composeRule.onNodeWithText("Install").performClick()
        assertEquals(file, installed)
        composeRule.onAllNodesWithText("Allow installs from APChase in system settings, then try again.")
            .assertCountEquals(0)
    }

    @Test
    fun readyUpdateWithoutInstallPermissionShowsNoticeAndSettingsAction() {
        var settingsOpened = 0
        composeRule.setContent {
            ApuCompanionTheme {
                ProfileScreen(
                    state = savedProfile,
                    onLookupIntake = {},
                    onQuickLookup = {},
                    onSwitchStudent = {},
                    onRetry = {},
                    updateState = UpdateUiState.ReadyToInstall(
                        updateManifestFixture(),
                        File("updates/apchase-update-2.apk"),
                    ),
                    updatesEnabled = true,
                    canInstallUpdates = false,
                    onOpenUnknownSourcesSettings = { settingsOpened += 1 },
                )
            }
        }

        // The notice sits below the first viewport fold; scroll the profile to it.
        composeRule.onNode(hasScrollToIndexAction()).performTouchInput { swipeUp() }
        composeRule.onAllNodesWithText("Allow installs from APChase in system settings, then try again.")
            .assertCountEquals(1)
        composeRule.onNodeWithText("Open settings").performClick()
        assertEquals(1, settingsOpened)
    }

    @Test
    fun manualUpToDateShowsConfirmationAndCheckAction() {
        composeRule.setContent {
            ApuCompanionTheme {
                ProfileScreen(
                    state = savedProfile,
                    onLookupIntake = {},
                    onQuickLookup = {},
                    onSwitchStudent = {},
                    onRetry = {},
                    updateState = UpdateUiState.UpToDate,
                    updatesEnabled = true,
                )
            }
        }

        composeRule.onAllNodesWithText("You're up to date.").assertCountEquals(1)
        composeRule.onAllNodesWithText("Check for updates").assertCountEquals(1)
    }

    @Test
    fun manualCheckFailureShowsPinnedCopy() {
        composeRule.setContent {
            ApuCompanionTheme {
                ProfileScreen(
                    state = savedProfile,
                    onLookupIntake = {},
                    onQuickLookup = {},
                    onSwitchStudent = {},
                    onRetry = {},
                    updateState = UpdateUiState.Failed(UpdateFailureKind.Check),
                    updatesEnabled = true,
                )
            }
        }

        composeRule.onAllNodesWithText("Could not check for updates. Try again.").assertCountEquals(1)
    }

    @Test
    fun manualDownloadFailureShowsPinnedCopy() {
        composeRule.setContent {
            ApuCompanionTheme {
                ProfileScreen(
                    state = savedProfile,
                    onLookupIntake = {},
                    onQuickLookup = {},
                    onSwitchStudent = {},
                    onRetry = {},
                    updateState = UpdateUiState.Failed(UpdateFailureKind.Download),
                    updatesEnabled = true,
                )
            }
        }

        composeRule.onAllNodesWithText("Update download failed. Try again.").assertCountEquals(1)
    }
}

private fun updateManifestFixture(): UpdateManifest = UpdateManifest(
    versionCode = 2L,
    versionName = "0.1.1",
    apkUrl = RELEASES_BASE_URL + "0.1.1/apchase-0.1.1.apk",
    sha256 = "a".repeat(64),
    sizeBytes = 2_000_000L,
    notes = "",
)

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
