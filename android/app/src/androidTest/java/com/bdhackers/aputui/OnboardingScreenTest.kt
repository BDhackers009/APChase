package com.bdhackers.aputui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OnboardingScreenTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Before
    fun resetProfileAndRecreateActivity() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        File(context.noBackupFilesDir, "apu-tui/config.json").delete()
        composeRule.activityRule.scenario.recreate()
    }

    @Test
    fun freshInstallShowsTpFieldAndContinueButton() {
        awaitOnboarding()
        composeRule.onNodeWithText("TP number").assertIsDisplayed()
        composeRule.onNodeWithText("Continue").assertIsDisplayed()
    }

    @Test
    fun emptyTpShowsValidationInsteadOfOpeningToday() {
        awaitOnboarding()
        composeRule.onNodeWithText("Continue").performClick()

        composeRule.onNodeWithText("Enter your TP number.").assertIsDisplayed()
        composeRule.onNodeWithText("Today").assertDoesNotExist()
        composeRule.onNodeWithText("TP number").assertIsDisplayed()
    }

    @Test
    fun softKeyboardLeavesContinueVisible() {
        awaitOnboarding()
        composeRule.onNodeWithText("TP number").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            val rootInsets = ViewCompat.getRootWindowInsets(composeRule.activity.window.decorView)
            (rootInsets?.getInsets(WindowInsetsCompat.Type.ime())?.bottom ?: 0) > 0
        }

        val buttonBounds = composeRule.onNodeWithText("Continue").getUnclippedBoundsInRoot()
        val rootBounds = composeRule.onRoot().getUnclippedBoundsInRoot()
        assertTrue((buttonBounds.bottom - buttonBounds.top).value >= 48f)
        assertTrue(buttonBounds.bottom.value <= rootBounds.bottom.value)
        composeRule.onNodeWithText("Continue").assertIsDisplayed()
    }

    private fun awaitOnboarding() {
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("TP number").fetchSemanticsNodes().isNotEmpty()
        }
    }
}
