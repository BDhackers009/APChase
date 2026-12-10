# Exam-day Checklist Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking. Issue #5.

**Goal:** When an exam is actually upcoming, Today and Exams show one small "Exam day" checklist — arrive before the start time, and bring a laptop with its charger, a student ID card and stationery. No card when nothing is upcoming, and no card for exams whose date is still unknown.

**Architecture:** One new composable, `exams/ExamChecklistCard.kt`, owns the six copy strings and renders `BoardSection` + `BoardNotice` + three `BoardRow`s. Two hosts consume it and nothing else changes: `TodayScreen` renders it directly under the existing `ExamBlock` when `state.nextExam != null`; `ExamsScreen` renders it as the first `LazyColumn` item when `state.upcoming` is non-empty. Both conditions already exist on the current state, so there is no new state, no ViewModel change, no navigation change and no dependency.

**Tech Stack:** Kotlin, Jetpack Compose, JUnit4, Robolectric + Compose UI test.

**Spec:** docs/superpowers/specs/2026-12-10-exam-checklist-design.md

## Global Constraints

- minSdk 24, compileSdk 37, Kotlin 2.4.21, Compose BOM 2026.09.00; do not change versions already pinned in `android/app/build.gradle.kts`.
- No new dependency, no new screen, no new tab, no new route, no new engine or repository method, no changes under `android/app/src/main/java/com/bdhackers/aputui/engine/`, the Rust crate or the UniFFI bindings.
- No new state and no ViewModel change: `TodayUiState.nextExam` and `ExamsUiState.upcoming` already carry everything the card needs. If implementation appears to need a new field, stop and record why instead of adding it.
- Only these copy strings exist, and they are constants in `ExamChecklistCard.kt`: `"Exam day"`, `"Arrive before the published start time"`, `"Late entry is not allowed."`, `"Bring"`, `"Laptop and charging cable"`, `"Student ID card"`, `"Stationery"`. No per-screen variant, no invented venue/date/regulation copy, no exclamation marks.
- No links, no URLs, no reminders, no notifications, no calendar export, no dismiss state, no toggle, no icon and no emoji.
- Board visual language only: `BoardSection`, `BoardNotice`, `BoardRow`. Each card string must be its own `Text` node (no string concatenation, no single node holding all three items) so `onNodeWithText` matches it exactly.
- The card never claims a date, a venue or a rule beyond the six strings; the existing "Next exam" / "Upcoming" sections remain the only place a date and venue appear.
- Test and build command, run from the repo root: `cd android; $env:JAVA_HOME='C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot'; .\gradlew.bat testDebugUnitTest assembleDebug`. A single class: same prefix, then `--tests "*ClassName"`.
- Do not push. Every task ends with its own commit.

## Layout decision (read before Task 1)

`BoardRow` puts `leading` in a 12 sp muted label column (min 64 dp) and `value` in the flexible 19 sp column. That fits the "Bring" items exactly: three rows with `leading = "Bring"`, one item each. It does **not** fit "Arrive before the published start time" plus its detail — forcing that sentence into a row means inventing a leading label ("Timing", "Check-in") or inverting the hierarchy (`leadingOnTop` would render the instruction at 12 sp muted above a 19 sp bold `"Late entry is not allowed."`).

So the arrival line uses `BoardNotice(message = ..., detail = ...)`, which matches the pinned wording ("detail \"Late entry is not allowed.\"") and is one of the existing Board components the spec allows. No new component, no new copy:

```
BoardSection(title = "Exam day")
BoardNotice("Arrive before the published start time", detail = "Late entry is not allowed.", tone = Caution)
BoardRow(leading = "Bring", value = "Laptop and charging cable")
BoardRow(leading = "Bring", value = "Student ID card")
BoardRow(leading = "Bring", value = "Stationery")
```

`BoardSection` gets **no index**: Today is numbered 01-03 and Exams 01-03, so a fourth index would duplicate "03" or force renumbering other sections. The card is a callout above/below the numbered sections, not part of their sequence.

## Review Focus

- Today with `nextExam == null`: no card, "No upcoming exam dates." still shown, screen otherwise unchanged.
- Today with `nextExam != null`: card appears directly under the "Next exam" block's last line (the unknown-count line when `unknownExamCount > 0`), above nothing else.
- Exams with `upcoming` empty and only unknown-date exams present: **no card**; "Upcoming" still says "No upcoming exams." and the Unknown section is untouched.
- Exams with `upcoming` non-empty: card is the first list item, above "Upcoming"; the four filter chips still work and section indices still read 01 / 02 / 03.
- Exams with `upcoming` non-empty and filter = Past or Unknown: card still shows (the condition is the data, not the filter); the filtered sections render exactly as before.
- No card is gated on loading / stale / offline: it is preparation advice, not a freshness claim, so stale data does not remove it. It does disappear on sign-out because `reset()` empties `upcoming`.
- 200% font scale: every string wraps, nothing is ellipsised or clipped, rows stay reachable by scrolling, existing 48 dp targets are untouched.
- The six strings match the pinned copy byte for byte — "Student ID card" (not "student ID"), "Laptop and charging cable", "Late entry is not allowed." — and no other user-visible text is added.

---

### Task 1: The shared card

**Files:**
- Create: `android/app/src/main/java/com/bdhackers/aputui/exams/ExamChecklistCard.kt`
- Test: `android/app/src/test/java/com/bdhackers/aputui/ExamChecklistCardTest.kt` (new)

**Interfaces:**
- Produces: `@Composable fun ExamChecklistCard()` (no parameters) in package `com.bdhackers.aputui.exams`.
- Produces copy constants in the same file: `EXAM_DAY_TITLE`, `EXAM_ARRIVE`, `EXAM_ARRIVE_DETAIL`, `EXAM_BRING_LABEL`, `EXAM_LAPTOP`, `EXAM_STUDENT_ID`, `EXAM_STATIONERY` (all `const val String`), and `val EXAM_BRING_ITEMS: List<String>` = the three items in that order.
- Consumes: `BoardSection`, `BoardNotice`, `BoardRow`, `BoardTone` from `com.bdhackers.aputui.ui.theme`. Nothing else.

- [ ] **Step 1: Write the failing tests**

In `ExamChecklistCardTest.kt` (Robolectric + Compose, same annotations and `createComposeRule()` as `ExamsScreenTest`):

```kotlin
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

        // For EXAM_DAY_TITLE, EXAM_ARRIVE, EXAM_ARRIVE_DETAIL and each of the three
        // bring items: composeRule.onNodeWithText(it).performScrollTo().assertIsDisplayed()
    }
}
```

The 200% test wraps the card in a scrolling `BoardScreen` because at that scale the card is taller than a 360x800 viewport; `performScrollTo().assertIsDisplayed()` proves each row is reachable and fully rendered rather than clipped. Assert every one of the six strings that way.

- [ ] **Step 2: Run the tests to verify they fail**

Run: `cd android; $env:JAVA_HOME='C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot'; .\gradlew.bat testDebugUnitTest --tests "*ExamChecklistCardTest"`.
Expected: FAIL — unresolved references to `ExamChecklistCard`, `EXAM_*` and `EXAM_BRING_ITEMS`.

- [ ] **Step 3: Implement the card**

Create `exams/ExamChecklistCard.kt`:

```kotlin
package com.bdhackers.aputui.exams

import androidx.compose.runtime.Composable
import com.bdhackers.aputui.ui.theme.BoardNotice
import com.bdhackers.aputui.ui.theme.BoardRow
import com.bdhackers.aputui.ui.theme.BoardSection
import com.bdhackers.aputui.ui.theme.BoardTone

const val EXAM_DAY_TITLE = "Exam day"
const val EXAM_ARRIVE = "Arrive before the published start time"
const val EXAM_ARRIVE_DETAIL = "Late entry is not allowed."
const val EXAM_BRING_LABEL = "Bring"
const val EXAM_LAPTOP = "Laptop and charging cable"
const val EXAM_STUDENT_ID = "Student ID card"
const val EXAM_STATIONERY = "Stationery"

val EXAM_BRING_ITEMS = listOf(EXAM_LAPTOP, EXAM_STUDENT_ID, EXAM_STATIONERY)

@Composable
fun ExamChecklistCard() {
    BoardSection(title = EXAM_DAY_TITLE)
    BoardNotice(
        message = EXAM_ARRIVE,
        detail = EXAM_ARRIVE_DETAIL,
        tone = BoardTone.Caution,
    )
    EXAM_BRING_ITEMS.forEach { item ->
        BoardRow(leading = EXAM_BRING_LABEL, value = item)
    }
}
```

Nothing else in the file. No `Modifier` parameter, no state, no `remember`, no link handling. `BoardNotice` already wraps `message` in `BoardBody` and `detail` in `BoardLabel`, so the hierarchy is right at 100% and at 200%.

- [ ] **Step 4: Run the tests to verify they pass**

Run: `cd android; $env:JAVA_HOME='C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot'; .\gradlew.bat testDebugUnitTest --tests "*ExamChecklistCardTest"`.
Expected: PASS, 3 tests.

- [ ] **Step 5: Commit**

```
feat(exams): add the exam-day checklist card
```

---

### Task 2: Host the card on Today and Exams

**Files:**
- Modify: `android/app/src/main/java/com/bdhackers/aputui/today/TodayScreen.kt`
- Modify: `android/app/src/main/java/com/bdhackers/aputui/exams/ExamsScreen.kt`
- Test: `android/app/src/test/java/com/bdhackers/aputui/TodayScreenTest.kt`
- Test: `android/app/src/test/java/com/bdhackers/aputui/ExamsScreenTest.kt`

**Interfaces:**
- Consumes: `ExamChecklistCard()` and the `EXAM_*` / `EXAM_BRING_ITEMS` constants from Task 1.
- Reads: `state.nextExam` on `TodayUiState`; `state.upcoming` on `ExamsUiState`. Both exist today; neither screen signature changes and no ViewModel changes.
- Produces: no new public symbol.

- [ ] **Step 1: Write the failing tests**

In `TodayScreenTest.kt`, import `EXAM_ARRIVE`, `EXAM_ARRIVE_DETAIL`, `EXAM_BRING_ITEMS`, `EXAM_DAY_TITLE` from `com.bdhackers.aputui.exams` and add three tests to the existing class (the fixtures `populatedState`, `emptyState`, `fixedClock`, `now` already exist):

```kotlin
@Test
fun anUpcomingExamShowsTheDayChecklistUnderTheExamBlock() {
    composeRule.setContent {
        ApuCompanionTheme {
            TodayScreen(state = populatedState, onRefresh = {}, clock = fixedClock(now))
        }
    }

    composeRule.onNodeWithText(EXAM_DAY_TITLE).assertIsDisplayed()
    composeRule.onNodeWithText(EXAM_ARRIVE).assertIsDisplayed()
    composeRule.onNodeWithText(EXAM_ARRIVE_DETAIL).assertIsDisplayed()
    EXAM_BRING_ITEMS.forEach { composeRule.onNodeWithText(it).assertIsDisplayed() }
    composeRule.onNodeWithText("Venue TEST-VENUE").assertIsDisplayed()
}

@Test
fun noUpcomingExamHidesTheDayChecklist() {
    composeRule.setContent {
        ApuCompanionTheme {
            TodayScreen(state = emptyState, onRefresh = {}, clock = fixedClock(now))
        }
    }

    composeRule.onAllNodesWithText(EXAM_DAY_TITLE).assertCountEquals(0)
    composeRule.onNodeWithText("No upcoming exam dates.").assertIsDisplayed()
}

@Test
fun theDayChecklistStaysReadableAtTwoHundredPercentFont() {
    composeRule.setContent {
        CompositionLocalProvider(
            LocalDensity provides Density(LocalDensity.current.density, 2f),
        ) {
            ApuCompanionTheme {
                TodayScreen(state = populatedState, onRefresh = {}, clock = fixedClock(now))
            }
        }
    }

    // For EXAM_ARRIVE, EXAM_ARRIVE_DETAIL and each of the three bring items:
    // composeRule.onNodeWithText(it).performScrollTo().assertIsDisplayed()
}
```

`populatedState` has `nextExam` set and `emptyState` leaves it null, so the pair covers show/hide without new fixtures. At 200% the card sits below the fold inside Today's existing `verticalScroll`, so use `performScrollTo()` (not plain `assertIsDisplayed`); no test fixture changes are needed. `CompositionLocalProvider`, `LocalDensity` and `Density` are already imported by the existing 200% test in that file; add `performScrollTo` to its imports.

In `ExamsScreenTest.kt`, import the same constants and add four tests:

```kotlin
@Test
fun upcomingExamsShowTheDayChecklistAboveTheSections() {
    composeRule.setContent {
        ApuCompanionTheme {
            ExamsScreen(state = populatedState, onRefresh = {}, onFilterSelected = {}, now = now)
        }
    }

    composeRule.onNodeWithText(EXAM_DAY_TITLE).assertIsDisplayed()
    composeRule.onNodeWithText(EXAM_ARRIVE).assertIsDisplayed()
    composeRule.onNodeWithText(EXAM_ARRIVE_DETAIL).assertIsDisplayed()
    EXAM_BRING_ITEMS.forEach { composeRule.onNodeWithText(it).assertIsDisplayed() }
    composeRule.onAllNodesWithText("Upcoming").assertCountEquals(2)
}

@Test
fun unknownDatesAloneDoNotShowTheDayChecklist() {
    composeRule.setContent {
        ApuCompanionTheme {
            ExamsScreen(
                state = populatedState.copy(upcoming = emptyList()),
                onRefresh = {},
                onFilterSelected = {},
                now = now,
            )
        }
    }

    composeRule.onAllNodesWithText(EXAM_DAY_TITLE).assertCountEquals(0)
    composeRule.onNodeWithText("No upcoming exams.").assertIsDisplayed()
}

@Test
fun theDayChecklistIgnoresTheGroupFilter() {
    composeRule.setContent {
        ApuCompanionTheme {
            ExamsScreen(
                state = populatedState.copy(filter = ExamGroupFilter.Past),
                onRefresh = {},
                onFilterSelected = {},
                now = now,
            )
        }
    }

    composeRule.onNodeWithText(EXAM_DAY_TITLE).assertIsDisplayed()
    composeRule.onNodeWithText("Synthetic past subject").assertIsDisplayed()
}

@Test
fun theDayChecklistStaysReadableAtTwoHundredPercentFont() {
    // Density 2f, populatedState
    // EXAM_DAY_TITLE, EXAM_ARRIVE and "Stationery", each performScrollTo().assertIsDisplayed()
}
```

In the last test the card is the first `LazyColumn` item, so if any part starts below the fold, `performScrollTo()` reaches it; assert the title, the arrival rule and the final "Stationery" row.

- [ ] **Step 2: Run the tests to verify they fail**

Run: `cd android; $env:JAVA_HOME='C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot'; .\gradlew.bat testDebugUnitTest --tests "*TodayScreenTest" --tests "*ExamsScreenTest"`.
Expected: FAIL — the "shows" tests and the filter test cannot find "Exam day"; the two hide tests already pass because they assert absence.

- [ ] **Step 3: Host the card**

In `TodayScreen.kt`, add `import com.bdhackers.aputui.exams.ExamChecklistCard` and render it directly under the existing `ExamBlock` call inside the `else` branch — after the block, outside it, guarded by the state:

```kotlin
                ExamBlock(
                    exam = state.nextExam,
                    unknownExamCount = state.unknownExamCount,
                    freshness = state.examFreshness,
                )
                if (state.nextExam != null) {
                    ExamChecklistCard()
                }
```

`ExamBlock` stays private and unchanged; `BoardScreen`'s 14 dp `spacedBy` supplies the gap.

In `ExamsScreen.kt`, make the card the first `LazyColumn` item, before the upcoming section block, so it scrolls with the list and never squeezes it at 200%:

```kotlin
        LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f)) {
            if (state.upcoming.isNotEmpty()) {
                item(key = "exam-checklist") { ExamChecklistCard() }
            }

            if (state.shows(ExamGroupFilter.Upcoming)) {
```

Same package, so no import. Do not gate on `state.filter`, `loading`, `stale`, `offline` or `hasSavedData`, and do not renumber the sections.

- [ ] **Step 4: Run the tests to verify they pass**

Run: `cd android; $env:JAVA_HOME='C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot'; .\gradlew.bat testDebugUnitTest --tests "*TodayScreenTest" --tests "*ExamsScreenTest"`.
Expected: PASS — existing tests plus 3 Today tests and 4 Exams tests.

- [ ] **Step 5: Commit**

```
feat(exams): show the exam checklist on Today and Exams
```

---

## Verification after implementation (outside this plan)

- Run the full suite: `cd android; $env:JAVA_HOME='C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot'; .\gradlew.bat testDebugUnitTest assembleDebug`. Expected PASS, including `ExamChecklistCardTest`, `TodayScreenTest`, `ExamsScreenTest`, `NavigationTest`.
- Code review (Muse) gates device verification.
- Device verification (Tab A) is a separate later step and covers the **absent** case only: this intake has no upcoming exam, so Today and Exams must look exactly as before (no "Exam day" anywhere, "No upcoming exam dates." / "No upcoming exams." unchanged, no layout shift, section numbering 01-03 intact). Positive rendering is Compose-test verified in this plan and is re-checked on device only once an upcoming exam exists in the data.
