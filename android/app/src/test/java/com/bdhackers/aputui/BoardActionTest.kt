package com.bdhackers.aputui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.bdhackers.aputui.ui.theme.ApuCompanionTheme
import com.bdhackers.aputui.ui.theme.BoardAction
import com.bdhackers.aputui.ui.theme.BoardActionVariant
import com.bdhackers.aputui.ui.theme.BoardEmpty
import com.bdhackers.aputui.ui.theme.BoardRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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

    @Test
    fun aFilterChipExposesItsContentDescriptionOnTheClickableNode() {
        composeRule.setContent {
            ApuCompanionTheme {
                BoardAction(
                    label = "Room TEST-ROOM",
                    onClick = {},
                    variant = BoardActionVariant.Filter,
                    contentDescription = "Room TEST-ROOM schedule",
                )
            }
        }

        composeRule
            .onNodeWithContentDescription("Room TEST-ROOM schedule")
            .assertHasClickAction()
    }

    @Test
    fun aBoardRowRendersItsActionSlotBelowTheTrailingText() {
        var clicks = 0
        composeRule.setContent {
            ApuCompanionTheme {
                BoardRow(
                    leading = "09:00",
                    value = "TEST101",
                    trailing = "TEST-CAMPUS",
                    actions = {
                        BoardAction(
                            label = "Room TEST-ROOM",
                            onClick = { clicks += 1 },
                            variant = BoardActionVariant.Filter,
                        )
                    },
                )
            }
        }

        composeRule.onNodeWithText("TEST-CAMPUS").assertIsDisplayed()
        composeRule.onNodeWithText("Room TEST-ROOM").assertIsDisplayed()
        composeRule
            .onNode(hasClickAction() and hasText("Room TEST-ROOM"))
            .assertHeightIsAtLeast(48.dp)

        val trailingBounds = composeRule
            .onNodeWithText("TEST-CAMPUS")
            .getUnclippedBoundsInRoot()
        val actionBounds = composeRule
            .onNodeWithText("Room TEST-ROOM")
            .getUnclippedBoundsInRoot()
        assertTrue(
            "action slot should sit below the trailing text",
            actionBounds.top.value >= trailingBounds.bottom.value - 1f,
        )

        composeRule.onNodeWithText("Room TEST-ROOM").performClick()
        assertEquals(1, clicks)
    }

    @Test
    fun boardRowKeepsLeadingBesideValueAtNormalFontScale() {
        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1f)) {
                ApuCompanionTheme {
                    BoardRow(leading = "LABEL", value = "VALUE")
                }
            }
        }

        val leading = composeRule.onNodeWithText("LABEL").getUnclippedBoundsInRoot()
        val value = composeRule.onNodeWithText("VALUE").getUnclippedBoundsInRoot()
        assertTrue("value should sit to the right of leading at 1.0", value.left.value > leading.right.value - 1f)
        assertTrue("value should align beside leading at 1.0", value.top.value < leading.bottom.value)
    }

    @Test
    fun boardRowStacksLeadingAboveValueAtDoubleFontScale() {
        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                ApuCompanionTheme {
                    BoardRow(leading = "LABEL", value = "VALUE")
                }
            }
        }

        val leading = composeRule.onNodeWithText("LABEL").getUnclippedBoundsInRoot()
        val value = composeRule.onNodeWithText("VALUE").getUnclippedBoundsInRoot()
        assertTrue(
            "value should sit below leading at 2.0",
            value.top.value >= leading.bottom.value - 1f,
        )
    }

    @Test
    fun boardEmptyWithoutActionShowsOnlyTheMessage() {
        composeRule.setContent {
            ApuCompanionTheme {
                BoardEmpty(message = "Nothing here.")
            }
        }

        composeRule.onNodeWithText("Nothing here.").assertIsDisplayed()
        composeRule.onAllNodesWithText("Refresh").assertCountEquals(0)
    }

    @Test
    fun boardEmptyWithActionRendersQuietActionAndReportsTap() {
        var clicks = 0
        composeRule.setContent {
            ApuCompanionTheme {
                BoardEmpty(message = "Nothing here.", actionLabel = "Refresh", onAction = { clicks += 1 })
            }
        }

        composeRule.onNodeWithText("Nothing here.").assertIsDisplayed()
        composeRule.onNode(hasClickAction() and hasText("Refresh")).assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithText("Refresh").performClick()
        assertEquals(1, clicks)
    }
}
