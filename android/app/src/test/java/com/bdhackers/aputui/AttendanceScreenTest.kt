package com.bdhackers.aputui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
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
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.assert
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.bdhackers.aputui.attendance.AttendanceRecord
import com.bdhackers.aputui.attendance.AttendanceScreen
import com.bdhackers.aputui.attendance.AttendanceSummary
import com.bdhackers.aputui.attendance.AttendanceUiState
import com.bdhackers.aputui.attendance.SignDialogState
import com.bdhackers.aputui.attendance.SignResult
import com.bdhackers.aputui.attendance.SignResultBody
import com.bdhackers.aputui.attendance.SignState
import com.bdhackers.aputui.attendance.buildSummary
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
        composeRule.onNodeWithText("Synthetic attendance subject").assertIsDisplayed()
        composeRule.onNodeWithText("8/10 classes · 80.0%").assertIsDisplayed()
    }

    @Test
    fun summaryRowsShowOnlyTheResolvedSubjectName() {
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

        composeRule.onNodeWithText("Synthetic attendance subject").assertIsDisplayed()
        composeRule.onAllNodesWithText("TEST101").assertCountEquals(0)
        composeRule.onAllNodesWithText("TEST201").assertCountEquals(0)

        val subjectStyles = mutableListOf<TextLayoutResult>()
        composeRule.onNodeWithText("Synthetic attendance subject")
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(subjectStyles) }
        assertNotEquals(FontFamily.Monospace, subjectStyles.first().layoutInput.style.fontFamily)
    }

    @Test
    fun aSubjectWithoutANameIsNotShownAsACode() {
        val codeOnly = buildSummary(
            listOf(AttendanceRecord("1", "CT026-3-2-HCI", "CT026-3-2-HCI", 10, 2)),
        )
        composeRule.setContent {
            ApuCompanionTheme {
                AttendanceScreen(
                    state = loadedState.copy(summary = codeOnly),
                    onSignIn = {},
                    onToggleMock = {},
                    onSignOut = {},
                    onOtpChange = {},
                    onSign = {},
                    onRefresh = {},
                )
            }
        }

        composeRule.onNodeWithText("Subject name unavailable").assertIsDisplayed()
        composeRule.onAllNodesWithText("CT026-3-2-HCI").assertCountEquals(0)
    }

    @Test
    fun everyPercentageUsesOneDecimal() {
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

        composeRule.onNodeWithText("80.0%").assertIsDisplayed()
        composeRule.onNodeWithText("8/10 classes · 80.0%").assertIsDisplayed()
        composeRule.onNodeWithText("100.0%").assertIsDisplayed()
        composeRule.onNodeWithText("5/5 classes · 100.0%").assertIsDisplayed()
        composeRule.onAllNodesWithText("80%", substring = true).assertCountEquals(0)
        composeRule.onAllNodesWithText("100%", substring = true).assertCountEquals(0)
    }

    @Test
    fun otpBoxesAcceptTapsAcrossTheirWholeTarget() {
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
            composeRule.onNodeWithContentDescription("OTP digit $index")
                .assert(hasClickAction())
                .assertHeightIsAtLeast(48.dp)
        }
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
    fun successDialogShowsSubjectDateTimeAndType() {
        composeRule.setContent {
            ApuCompanionTheme {
                AttendanceScreen(
                    state = loadedState.copy(
                        signState = SignState.Success(realSignResult),
                        summary = signSummary,
                        otp = "123",
                    ),
                    onSignIn = {},
                    onToggleMock = {},
                    onSignOut = {},
                    onOtpChange = {},
                    onSign = {},
                    onRefresh = {},
                )
            }
        }

        composeRule.onNodeWithText("Subject").assertIsDisplayed()
        // One row in the dialog, one in the summary behind it.
        composeRule.onAllNodesWithText("Data Structures").assertCountEquals(2)
        composeRule.onNodeWithText("Date").assertIsDisplayed()
        composeRule.onNodeWithText("7 Dec 2026").assertIsDisplayed()
        composeRule.onNodeWithText("Time").assertIsDisplayed()
        composeRule.onNodeWithText("09:00 - 11:00").assertIsDisplayed()
        composeRule.onNodeWithText("Class").assertIsDisplayed()
        composeRule.onNodeWithText("Lecture").assertIsDisplayed()
        composeRule.onAllNodesWithText("CSSE", substring = true).assertCountEquals(0)
        composeRule.onAllNodesWithText("2026-11-23", substring = true).assertCountEquals(0)
        composeRule.onAllNodesWithText("2026-12-07", substring = true).assertCountEquals(0)
    }

    @Test
    fun dialogBodyStaysReadableAndScrollableAtTwoTimesFontScale() {
        composeRule.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(LocalDensity.current.density, 2f),
            ) {
                ApuCompanionTheme {
                    Box(modifier = androidx.compose.ui.Modifier.width(320.dp)) {
                        SignResultBody(
                            result = SignDialogState(
                                success = true,
                                message = "Your attendance is recorded for this class.",
                                rows = listOf(
                                    "Subject" to "Data Structures",
                                    "Date" to "7 Dec 2026",
                                    "Time" to "09:00 - 11:00",
                                    "Class" to "Lecture",
                                ),
                            ),
                            onDismiss = {},
                        )
                    }
                }
            }
        }

        composeRule.onNodeWithText("Data Structures").assertIsDisplayed()
        composeRule.onNodeWithText("7 Dec 2026").assertIsDisplayed()
        composeRule.onNodeWithText("09:00 - 11:00").assertIsDisplayed()
        composeRule.onNodeWithText("Lecture").assertIsDisplayed()
        composeRule.onNode(hasClickAction() and hasText("Done")).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun unexpectedClasscodeDialogShowsNoIdentifiers() {
        composeRule.setContent {
            ApuCompanionTheme {
                AttendanceScreen(
                    state = loadedState.copy(
                        signState = SignState.Success(SignResult(classcode = "MALFORMED")),
                        summary = signSummary,
                        otp = "123",
                    ),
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
        composeRule.onAllNodesWithText("MALFORMED", substring = true).assertCountEquals(0)
        composeRule.onAllNodesWithText("_", substring = true).assertCountEquals(0)
    }

    @Test
    fun inlineFeedbackRemainsAfterTheDialogIsDismissed() {
        composeRule.setContent {
            ApuCompanionTheme {
                AttendanceScreen(
                    state = loadedState.copy(
                        signState = SignState.Success(realSignResult),
                        summary = signSummary,
                        otp = "123",
                    ),
                    onSignIn = {},
                    onToggleMock = {},
                    onSignOut = {},
                    onOtpChange = {},
                    onSign = {},
                    onRefresh = {},
                )
            }
        }

        composeRule.onNode(hasClickAction() and hasText("Done")).performClick()

        composeRule.onNodeWithText("Attendance marked").assertIsNotDisplayed()
        composeRule.onNodeWithText("Attendance marked for this class.").assertIsDisplayed()
    }

    @Test
    fun semesterSectionsAreIndexedInOrder() {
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

        composeRule.onNodeWithText("01").assertIsDisplayed()
        composeRule.onNodeWithText("02").assertIsDisplayed()
        composeRule.onNodeWithText("Semester 1").assertIsDisplayed()
        composeRule.onNodeWithText("Semester 2").assertIsDisplayed()
    }

    @Test
    fun subjectNameIsSemiboldAndStatsAreMuted() {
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

        fun layout(label: String): TextLayoutResult {
            val layouts = mutableListOf<TextLayoutResult>()
            composeRule.onNodeWithText(label)
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            return layouts.first()
        }

        val name = layout("Synthetic attendance subject")
        val stats = layout("8/10 classes · 80.0%")
        assertEquals(FontWeight.SemiBold, name.layoutInput.style.fontWeight)
        assertNotEquals("stats line should not carry the subject emphasis", FontWeight.SemiBold, stats.layoutInput.style.fontWeight)
        assertNotEquals(
            "stats line should be muted, not ink like the subject name",
            name.layoutInput.style.color,
            stats.layoutInput.style.color,
        )
    }

    @Test
    fun signedInNoDataEmptyOffersRefreshThatCallsOnRefresh() {
        var refreshes = 0
        composeRule.setContent {
            ApuCompanionTheme {
                AttendanceScreen(
                    state = AttendanceUiState(signedIn = true, summary = null, loading = false),
                    onSignIn = {},
                    onToggleMock = {},
                    onSignOut = {},
                    onOtpChange = {},
                    onSign = {},
                    onRefresh = { refreshes += 1 },
                )
            }
        }

        composeRule.onNodeWithText("No attendance data yet. Refresh to load.").assertIsDisplayed()
        composeRule.onNode(hasClickAction() and hasText("Refresh"))
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithText("Refresh").performClick()
        assertEquals(1, refreshes)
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
    fun signedOutExpiredSessionSaysWhy() {
        composeRule.setContent {
            ApuCompanionTheme {
                AttendanceScreen(
                    state = AttendanceUiState(
                        signedIn = false,
                        error = "Your session expired. Sign in again.",
                    ),
                    onSignIn = {},
                    onToggleMock = {},
                    onSignOut = {},
                    onOtpChange = {},
                    onSign = {},
                    onRefresh = {},
                )
            }
        }

        composeRule.onNodeWithText("Your session expired. Sign in again.").assertIsDisplayed()
        composeRule.onNode(hasClickAction() and hasText("Sign in with APU")).assertIsDisplayed()
    }

    @Test
    fun theRefreshMenuFiresTheHardRefreshCallback() {
        var hardRefreshes = 0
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
                    onHardRefresh = { hardRefreshes += 1 },
                )
            }
        }

        composeRule.onNodeWithContentDescription("More options").performClick()
        composeRule.onNodeWithText("Hard refresh").performClick()

        assertEquals(1, hardRefreshes)
    }
}

private val summary = buildSummary(
    listOf(
        AttendanceRecord("1", "TEST101", "Synthetic attendance subject", 10, 2),
        AttendanceRecord("2", "TEST201", "Second semester subject", 5, 0),
    ),
).copy(overallPercent = 90.0)

private val signSummary = buildSummary(
    listOf(
        AttendanceRecord("1", "CT074-3-2-CCP-LAB-37", "Data Structures", 10, 1),
    ),
)

private val realSignResult = SignResult(
    classcode = "CSSE___CT074-3-2-CCP-LAB-37___2026-11-23",
    date = "2026-12-07",
    startTime = "09:00",
    endTime = "11:00",
    classType = "Lecture",
)

private val loadedState = AttendanceUiState(
    signedIn = true,
    summary = summary,
    loading = false,
    otp = "",
    signState = SignState.Success(),
)
