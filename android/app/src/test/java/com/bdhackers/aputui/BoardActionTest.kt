package com.bdhackers.aputui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.bdhackers.aputui.ui.theme.ApuCompanionTheme
import com.bdhackers.aputui.ui.theme.BoardAction
import com.bdhackers.aputui.ui.theme.BoardActionVariant
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi")
class BoardActionTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun primaryActionKeepsA48DpTargetAndReportsItsClick() {
        var clicks = 0
        composeRule.setContent {
            ApuCompanionTheme {
                BoardAction(
                    label = "Continue",
                    onClick = { clicks += 1 },
                    variant = BoardActionVariant.Primary,
                )
            }
        }

        composeRule.onNode(hasClickAction() and hasText("Continue")).assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithText("Continue").performClick()
        assertEquals(1, clicks)
    }

    @Test
    fun quietActionIsDisabledWhileLoading() {
        composeRule.setContent {
            ApuCompanionTheme {
                BoardAction(
                    label = "Syncing",
                    onClick = {},
                    variant = BoardActionVariant.Quiet,
                    loading = true,
                )
            }
        }

        composeRule.onNode(hasClickAction() and hasText("Syncing")).assertIsNotEnabled()
    }

    @Test
    fun primaryActionKeepsA48DpTargetAtDoubleFontScale() {
        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                ApuCompanionTheme {
                    BoardAction(label = "Continue", onClick = {}, variant = BoardActionVariant.Primary)
                }
            }
        }

        composeRule.onNode(hasClickAction() and hasText("Continue")).assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun filterActionExposesItsSelectedState() {
        composeRule.setContent {
            ApuCompanionTheme {
                BoardAction(
                    label = "All",
                    onClick = {},
                    variant = BoardActionVariant.Filter,
                    selected = true,
                )
            }
        }

        val selected = composeRule
            .onNode(hasClickAction() and hasText("All"))
            .fetchSemanticsNode()
            .config[SemanticsProperties.Selected]
        assertEquals(true, selected)
    }
}
