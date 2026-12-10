package com.bdhackers.aputui

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import com.bdhackers.aputui.exams.EXAM_ARRIVE
import com.bdhackers.aputui.exams.EXAM_ARRIVE_DETAIL
import com.bdhackers.aputui.exams.EXAM_BRING_ITEMS
import com.bdhackers.aputui.exams.EXAM_BRING_LABEL
import com.bdhackers.aputui.exams.EXAM_DAY_TITLE
import com.bdhackers.aputui.exams.ExamChecklistCard
import com.bdhackers.aputui.ui.theme.ApuCompanionTheme
import com.bdhackers.aputui.ui.theme.BoardScreen
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi")
class ExamChecklistCardTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val bring = listOf("Laptop and charging cable", "Student ID card", "Stationery")

    @Test
    fun theCopyIsPinnedToTheApspaceNotice() {
        assertEquals("Exam day", EXAM_DAY_TITLE)
        assertEquals("Arrive before the published start time", EXAM_ARRIVE)
        assertEquals("Late entry is not allowed.", EXAM_ARRIVE_DETAIL)
        assertEquals("Bring", EXAM_BRING_LABEL)
        assertEquals(bring, EXAM_BRING_ITEMS)
    }

    @Test
    fun theCardShowsTheSectionTheArrivalRuleAndEveryBringItem() {
        composeRule.setContent {
            ApuCompanionTheme { BoardScreen { ExamChecklistCard() } }
        }

        composeRule.onNodeWithText(EXAM_DAY_TITLE).assertIsDisplayed()
        composeRule.onNodeWithText(EXAM_ARRIVE).assertIsDisplayed()
        composeRule.onNodeWithText(EXAM_ARRIVE_DETAIL).assertIsDisplayed()
        bring.forEach { composeRule.onNodeWithText(it).assertIsDisplayed() }
        assertEquals(3, composeRule.onAllNodesWithText(EXAM_BRING_LABEL).fetchSemanticsNodes().size)
    }

    @Test
    fun increasedFontScaleKeepsEveryItemOnTheCardReachable() {
        composeRule.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(LocalDensity.current.density, 2f),
            ) {
                ApuCompanionTheme {
                    BoardScreen(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        ExamChecklistCard()
                    }
                }
            }
        }

        listOf(EXAM_DAY_TITLE, EXAM_ARRIVE, EXAM_ARRIVE_DETAIL).plus(bring).forEach {
            composeRule.onNodeWithText(it).performScrollTo().assertIsDisplayed()
        }
    }
}
