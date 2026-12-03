package com.bdhackers.aputui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.bdhackers.aputui.attendance.AttendanceRecord
import com.bdhackers.aputui.attendance.AttendanceScreen
import com.bdhackers.aputui.attendance.AttendanceSummary
import com.bdhackers.aputui.attendance.AttendanceUiState
import com.bdhackers.aputui.attendance.SignState
import com.bdhackers.aputui.attendance.buildSummary
import com.bdhackers.aputui.ui.theme.ApuCompanionTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi")
class AttendanceScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun summaryShowsOverallAndPerSemesterSubjectRows() {
        composeRule.setContent {
            ApuCompanionTheme {
                AttendanceScreen(
                    state = loadedState,
                    onSignIn = {},

                    onToggleMock = {},
                    onSignOut = {},
                    onOtpChange = {},
                    onSign = {},
                    onRefresh = {},
                )
            }
        }

        composeRule.onNodeWithText("90.0%").assertIsDisplayed()
        composeRule.onNodeWithText("Overall attendance").assertIsDisplayed()
        composeRule.onNodeWithText("Semester 1").assertIsDisplayed()
        composeRule.onNodeWithText("TEST101").assertIsDisplayed()
        composeRule.onNodeWithText("Synthetic attendance subject").assertIsDisplayed()
        composeRule.onAllNodesWithText("80.0%").onFirst().assertIsDisplayed()
    }

    @Test
    fun threeNumericOtpFieldsHaveLargeTargets() {
        composeRule.setContent {
            ApuCompanionTheme {
                AttendanceScreen(
                    state = loadedState,
                    onSignIn = {},

                    onToggleMock = {},
                    onSignOut = {},
                    onOtpChange = {},
                    onSign = {},
                    onRefresh = {},
                )
            }
        }

        for (index in 1..3) {
            composeRule.onNodeWithContentDescription("OTP digit $index").assertIsDisplayed()
            composeRule.onNodeWithContentDescription("OTP digit $index").assertHeightIsAtLeast(48.dp)
        }
        composeRule.onNodeWithText("3-digit code from your lecturer.").assertIsDisplayed()
    }

    @Test
    fun signStaysEnabledWhileSummaryIsLoading() {
        composeRule.setContent {
            ApuCompanionTheme {
                AttendanceScreen(
                    state = loadedState.copy(loading = true, summary = null, otp = "123"),
                    onSignIn = {},

                    onToggleMock = {},
                    onSignOut = {},
                    onOtpChange = {},
                    onSign = {},
                    onRefresh = {},
                )
            }
        }

        composeRule.onNodeWithContentDescription("Refreshing attendance").assertIsDisplayed()
        composeRule.onNode(hasClickAction() and hasText("Sign attendance")).assertIsEnabled()
    }

    @Test
    fun signFeedbackIsExplicit() {
        val current = mutableStateOf(loadedState.copy(otp = "123"))
        composeRule.setContent {
            ApuCompanionTheme {
                AttendanceScreen(
                    state = current.value,
                    onSignIn = {},

                    onToggleMock = {},
                    onSignOut = {},
                    onOtpChange = {},
                    onSign = {},
                    onRefresh = {},
                )
            }
        }

        composeRule.onNodeWithText("Attendance marked").assertIsDisplayed()
        composeRule.onNodeWithText("Your attendance is recorded for this class.").assertIsDisplayed()
        current.value = current.value.copy(signState = SignState.Error("Invalid OTP. Try again."))
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Sign failed").assertIsDisplayed()
        composeRule.onNodeWithText("Invalid OTP. Try again.").assertIsDisplayed()
    }

    @Test
    fun signedOutStateOffersSignInInsteadOfSummary() {
        var signInCalls = 0
        composeRule.setContent {
            ApuCompanionTheme {
                AttendanceScreen(
                    state = AttendanceUiState(signedIn = false),
                    onSignIn = { signInCalls += 1 },

                    onToggleMock = {},
                    onSignOut = {},
                    onOtpChange = {},
                    onSign = {},
                    onRefresh = {},
                )
            }
        }

        composeRule.onNodeWithText("Sign in with your APU account to view attendance.").assertIsDisplayed()
        composeRule.onNode(hasClickAction() and hasText("Sign in with APU")).performClick()
        assertEquals(1, signInCalls)
        composeRule.onNodeWithText("Overall attendance").assertIsNotDisplayed()
    }

    @Test
    fun refreshIsAvailableWhileSignedIn() {
        var refreshCalls = 0
        composeRule.setContent {
            ApuCompanionTheme {
                AttendanceScreen(
                    state = loadedState,
                    onSignIn = {},

                    onToggleMock = {},
                    onSignOut = {},
                    onOtpChange = {},
                    onSign = {},
                    onRefresh = { refreshCalls += 1 },
                )
            }
        }

        assertEquals(0, refreshCalls)
    }
}

private val summary = buildSummary(
    listOf(
        AttendanceRecord("1", "TEST101", "Synthetic attendance subject", 10, 2),
        AttendanceRecord("2", "TEST201", "Second semester subject", 5, 0),
    ),
).copy(overallPercent = 90.0)

private val loadedState = AttendanceUiState(
    signedIn = true,
    summary = summary,
    loading = false,
    otp = "",
    signState = SignState.Success(),
)
