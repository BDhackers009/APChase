# Break Awareness Banner Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** On a Mon-Fri teaching day with no scheduled classes, Today and the current-week Timetable say "No classes scheduled today." (or "No classes scheduled this week." when the whole teaching week is empty) in a calm Caution notice, without claiming a holiday and without hiding anything.

**Architecture:** One pure Kotlin file, `banner/BreakBanner.kt`, owns the weekday rule, the suppression gates, the two banner kinds and the four copy strings. Screens feed it existing state and render the result through the existing `BoardNotice(tone = Caution)`. The only state change is on `TodayUiState`: two derived fields (`hasTimetableData`, `hasClassesToday`) computed in `TodayViewModel` from the current week's `TimetableSnapshot`, because `todayClasses` already means "classes still to come today", not "classes scheduled today". No new composable, no new dependency, no persisted dismiss, no bundled calendar.

**Tech Stack:** Kotlin, Jetpack Compose, java.time, JUnit4, Robolectric + Compose UI test.

**Spec:** docs/superpowers/specs/2026-12-10-break-banner-design.md

## Global Constraints

- minSdk 24, compileSdk 37, Kotlin 2.4.21, Compose BOM 2026.09.00; do not change versions already pinned in `android/app/build.gradle.kts`.
- No new dependency, no new screen, no new tab, no new engine method, no new repository method. No changes under `android/app/src/main/java/com/bdhackers/aputui/engine/`, the Rust crate or the UniFFI bindings.
- No bundled holiday or break list, no holiday names, no dates, no year labels. The banner is derived from the data on screen every render.
- No dismiss/persistence state, no settings toggle, no one-shot "seen" flag.
- APU time is UTC+8. Every weekday decision converts `now` with `withOffsetSameInstant(ZoneOffset.ofHours(8))` before reading `dayOfWeek`; never trust the device zone.
- Weekends never show the banner. Non-current weeks never show the Timetable banner. Room mode never shows the Timetable banner. `QuickLookupScreen` is out of scope (see Scope decisions).
- Only four copy strings exist, and they are constants in `BreakBanner.kt`: today message/detail and week message/detail. No per-screen variants.
- Board visual language only: `BoardNotice` with `BoardTone.Caution`, below the loading/error notices and above class content. No emoji, no decorative icons, no new component.
- Test and build command, run from the repo root: `cd android; $env:JAVA_HOME='C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot'; .\gradlew.bat testDebugUnitTest assembleDebug`. A single class: same prefix, then `--tests "*ClassName"`.
- Do not push. Every task ends with its own commit.

## Scope decisions

- **QuickLookup gets no banner.** It previews any student by TP/intake, has no ticking "now" and no notion of *my* day, and its state carries no current-week/loaded signal. Sharing the helper would still require new lookup state and would make the app claim a break for a stranger's timetable. Out of scope.
- **Room mode gets no banner.** `TimetableScreen` is showing one room's campus schedule, not the student's week; a "no classes this week" claim there would be wrong.
- **Today staleness uses `state.timetableFreshness.stale`, not `state.stale`.** `TodayUiState.stale` is also true whenever `nextClass == null` (its `nextClassFreshness` has no age for the adjacent week), which is exactly the empty case this banner targets. Passing `state.stale` would make the banner never appear in production.
- **Today loaded/empty comes from the timetable snapshot, not `todayClasses`.** `DailySnapshot.todayClasses` is filtered to `end > now` (see `crates/apu-core/src/daily.rs`), so after the last class ends it is empty even though classes were scheduled. `hasClassesToday` is derived from the current week's `TimetableSnapshot.classes` weekday codes.

## Review Focus

- Wednesday 13:00, the only class was 11:00-12:00: Today must **not** say "No classes scheduled today." (`hasClassesToday` stays true after the class ends).
- A genuinely loaded, genuinely empty Wednesday: Today shows the notice and the detail, and still shows "No classes left today." and the exam empty copy.
- No profile / no saved timetable yet: no notice on Today, and the screen looks exactly as before.
- While loading, offline, on an error, or on stale timetable data: no notice on either screen.
- Saturday or Sunday: no notice on either screen, even with an empty week.
- Timetable on a non-current week with no classes: no notice, and the existing "No classes for the week of ..." copy remains.
- Timetable on the current week with classes only on other weekdays: today form is shown and those class rows stay visible.
- Timetable on the current week with no Mon-Fri classes: week form is shown **once**, and the generic "No classes for the week of ..." line is not repeated below it.
- Room mode and the week/day toggle: no notice, no layout shift, "Show all classes" still pinned.
- 200% font scale: the notice wraps, nothing is ellipsised, the message and detail stay readable, and all existing targets keep 48dp.
- The notice never names a holiday, a break, a revision week or a lecturer's intent.

---

### Task 1: Pure banner rules and copy

**Files:**
- Create: `android/app/src/main/java/com/bdhackers/aputui/banner/BreakBanner.kt`
- Test: `android/app/src/test/java/com/bdhackers/aputui/BreakBannerTest.kt` (new)

**Interfaces:**
- Produces: `enum class BreakBanner { None, Today, Week }`.
- Produces copy constants: `NO_CLASSES_TODAY = "No classes scheduled today."`, `NO_CLASSES_TODAY_DETAIL = "If you expected a class today, check with your lecturer."`, `NO_CLASSES_WEEK = "No classes scheduled this week."`, `NO_CLASSES_WEEK_DETAIL = "If you expected a class this week, check with your lecturer."`.
- Produces: `data class BreakSignals(val loading: Boolean, val dataStale: Boolean, val offline: Boolean, val error: String?, val dataLoaded: Boolean)`.
- Produces: `fun todayBreakBanner(now: OffsetDateTime, signals: BreakSignals, hasClassesToday: Boolean): BreakBanner`.
- Produces: `fun timetableBreakBanner(now: OffsetDateTime, signals: BreakSignals, shownWeek: String, currentWeek: String, weekdayCodes: List<String>): BreakBanner`.

- [ ] **Step 1: Write the failing tests**

In `BreakBannerTest.kt` (plain JUnit4, no Robolectric), with local fixtures:

```kotlin
private val wednesday = OffsetDateTime.parse("2026-11-25T10:00:00+08:00")
private val saturday = OffsetDateTime.parse("2026-11-28T10:00:00+08:00")
private val loaded = BreakSignals(loading = false, dataStale = false, offline = false,
    error = null, dataLoaded = true)
private val currentWeek = "2026-11-23"
```

```kotlin
@Test fun aLoadedEmptyWeekdayShowsTheTodayForm()
// loaded + hasClassesToday = false -> BreakBanner.Today

@Test fun aWeekdayWithScheduledClassesShowsNothing()
// loaded + hasClassesToday = true -> BreakBanner.None

@Test fun weekendsNeverShowEitherForm()
// saturday, loaded, empty week and empty day:
// todayBreakBanner -> None; timetableBreakBanner(shownWeek = currentWeek) -> None

@Test fun loadingStaleOfflineErrorOrUnloadedSuppressTheNotice()
// listOf(loaded.copy(loading = true), loaded.copy(dataStale = true),
//        loaded.copy(offline = true), loaded.copy(error = "Couldn't refresh."),
//        loaded.copy(dataLoaded = false)).forEach {
//     assertEquals(None, todayBreakBanner(wednesday, it, hasClassesToday = false))
//     assertEquals(None, timetableBreakBanner(wednesday, it, currentWeek, currentWeek, emptyList()))
// }

@Test fun theCurrentWeekWithNoTeachingDayClassesShowsTheWeekForm()
// timetableBreakBanner(wednesday, loaded, currentWeek, currentWeek, emptyList()) == Week

@Test fun aCurrentWeekDayWithoutClassesShowsTheTodayForm()
// weekdayCodes = listOf("TUE", "THU") -> Today

@Test fun aWeekWithOnlyWeekendClassesCountsAsAnEmptyTeachingWeek()
// weekdayCodes = listOf("SAT") -> Week

@Test fun aWeekThatIncludesTodayShowsNothing()
// weekdayCodes = listOf("WED") -> None

@Test fun aNonCurrentWeekShowsNothingEvenWhenEmpty()
// shownWeek = "2026-11-30", currentWeek = "2026-11-23", empty codes -> None

@Test fun aBlankCurrentWeekSuppressesTheTimetableForm()
// shownWeek = "", currentWeek = "" -> None

@Test fun theCopyNamesTheDayAndTheWeekWithoutNamingAHoliday()
// assertEquals("No classes scheduled today.", NO_CLASSES_TODAY)
// assertEquals("If you expected a class today, check with your lecturer.", NO_CLASSES_TODAY_DETAIL)
// assertEquals("No classes scheduled this week.", NO_CLASSES_WEEK)
// assertEquals("If you expected a class this week, check with your lecturer.", NO_CLASSES_WEEK_DETAIL)
```

- [ ] **Step 2: Run the tests to verify they fail**

Run: `.\gradlew.bat testDebugUnitTest --tests "*BreakBannerTest"` (JAVA_HOME set as in Global Constraints).
Expected: FAIL — unresolved references to `BreakBanner`, `BreakSignals`, the helpers and the constants.

- [ ] **Step 3: Implement the rules**

In `banner/BreakBanner.kt`:

```kotlin
package com.bdhackers.aputui.banner

import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.Locale

enum class BreakBanner { None, Today, Week }

const val NO_CLASSES_TODAY = "No classes scheduled today."
const val NO_CLASSES_TODAY_DETAIL = "If you expected a class today, check with your lecturer."
const val NO_CLASSES_WEEK = "No classes scheduled this week."
const val NO_CLASSES_WEEK_DETAIL = "If you expected a class this week, check with your lecturer."

data class BreakSignals(
    val loading: Boolean,
    val dataStale: Boolean,
    val offline: Boolean,
    val error: String?,
    val dataLoaded: Boolean,
)

private val ApuZone = ZoneOffset.ofHours(8)
private val TeachingDays = setOf("MON", "TUE", "WED", "THU", "FRI")

private fun teachingWeekday(now: OffsetDateTime): String? =
    now.withOffsetSameInstant(ApuZone).dayOfWeek.name.take(3).takeIf { it in TeachingDays }

private fun BreakSignals.suppressesNotice(): Boolean =
    loading || dataStale || offline || error != null || !dataLoaded

fun todayBreakBanner(
    now: OffsetDateTime,
    signals: BreakSignals,
    hasClassesToday: Boolean,
): BreakBanner {
    if (teachingWeekday(now) == null || signals.suppressesNotice()) return BreakBanner.None
    return if (hasClassesToday) BreakBanner.None else BreakBanner.Today
}

fun timetableBreakBanner(
    now: OffsetDateTime,
    signals: BreakSignals,
    shownWeek: String,
    currentWeek: String,
    weekdayCodes: List<String>,
): BreakBanner {
    val today = teachingWeekday(now) ?: return BreakBanner.None
    if (signals.suppressesNotice()) return BreakBanner.None
    if (currentWeek.isBlank() || shownWeek != currentWeek) return BreakBanner.None
    val teachingCodes = weekdayCodes.map { it.trim().uppercase(Locale.ENGLISH) }
        .filter { it in TeachingDays }
    return when {
        teachingCodes.isEmpty() -> BreakBanner.Week
        today !in teachingCodes -> BreakBanner.Today
        else -> BreakBanner.None
    }
}
```

No other public symbol in this file. No imports from `engine` or Compose.

- [ ] **Step 4: Run the tests to verify they pass**

Run: `.\gradlew.bat testDebugUnitTest --tests "*BreakBannerTest"`.
Expected: PASS, 11 tests.

- [ ] **Step 5: Commit**

```
feat(banner): add pure break notice rules and copy
```

---

### Task 2: Today signals and the notice

**Files:**
- Modify: `android/app/src/main/java/com/bdhackers/aputui/today/TodayViewModel.kt`
- Modify: `android/app/src/main/java/com/bdhackers/aputui/today/TodayScreen.kt`
- Test: `android/app/src/test/java/com/bdhackers/aputui/TodayViewModelTest.kt`
- Test: `android/app/src/test/java/com/bdhackers/aputui/TodayScreenTest.kt`

**Interfaces:**
- Produces on `TodayUiState` (append after `error`, both defaulted):
  `val hasTimetableData: Boolean = false` and `val hasClassesToday: Boolean = false`.
- Consumes: `BreakSignals`, `todayBreakBanner`, `NO_CLASSES_TODAY`, `NO_CLASSES_TODAY_DETAIL` from Task 1.
- `hasTimetableData` is true only when the current week's `TimetableSnapshot` exists; `hasClassesToday` is true when any row of that snapshot has today's APU weekday. Neither is derived from `todayClasses` or `nextClass`.

- [ ] **Step 1: Write the failing tests**

In `TodayViewModelTest.kt`, first let the fake take a config (so a blank profile can be tested): add `private val engineConfig: EngineConfig = config` to `FakeTodayRepository`, and make `loadConfig()` return `engineConfig`. Then add:

```kotlin
@Test fun aLoadedEmptyWeekIsLoadedButHasNoClassesToday() = runTest {
    // cachedCurrent = cachedTimetable.copy(classes = emptyList()), emptyDaily for both weeks,
    // selectedNextClass = null; clock is the fixed Wednesday
    // assertTrue(state.hasTimetableData); assertFalse(state.hasClassesToday)
}

@Test fun aClassThatAlreadyFinishedStillCountsAsScheduledToday() = runTest {
    // clock = Clock.fixed(Instant.parse("2026-11-25T05:00:00Z"), ZoneOffset.UTC)  // 13:00 APU
    // cachedCurrent keeps the WED 11:00-12:00 class, currentDaily/adjacentDaily = emptyDaily,
    // selectedNextClass = null
    // assertTrue(state.todayClasses.isEmpty()); assertTrue(state.hasClassesToday)
    // assertTrue(state.hasTimetableData)
}

@Test fun aMissingProfileLeavesTheBreakSignalsUnloaded() = runTest {
    // engineConfig = EngineConfig(tp = "", intake = "", group = "", availableIntakes = emptyList())
    // advanceUntilIdle()
    // assertFalse(state.hasTimetableData); assertFalse(state.hasClassesToday)
    // assertFalse(state.loading); assertNull(state.error)
}
```

In `TodayScreenTest.kt`, add `private val loadedEmptyState = emptyState.copy(hasTimetableData = true)` and:

```kotlin
@Test fun noClassesOnAWeekdayShowsTheBreakNotice() {
    // loadedEmptyState, clock = fixedClock(now) (Wednesday)
    // onNodeWithText(NO_CLASSES_TODAY) and onNodeWithText(NO_CLASSES_TODAY_DETAIL) displayed
    // onNodeWithText("No classes left today.") still displayed
}

@Test fun aDayThatHadClassesDoesNotShowTheBreakNotice() {
    // loadedEmptyState.copy(hasClassesToday = true) -> onAllNodesWithText(NO_CLASSES_TODAY).assertCountEquals(0)
}

@Test fun weekendsDoNotShowTheBreakNotice() {
    // loadedEmptyState, clock = fixedClock(OffsetDateTime.parse("2026-11-28T10:00:00+08:00"))
}

@Test fun offlineOrStaleDataDoesNotShowTheBreakNotice() {
    // loadedEmptyState.copy(offline = true, stale = true, error = "Couldn't refresh. Showing saved data.")
}
```

Import the constants from `com.bdhackers.aputui.banner`.

- [ ] **Step 2: Run the tests to verify they fail**

Run: `.\gradlew.bat testDebugUnitTest --tests "*TodayViewModelTest" --tests "*TodayScreenTest"`.
Expected: FAIL — `hasTimetableData`/`hasClassesToday` unresolved and the notice missing.

- [ ] **Step 3: Derive the signals and render the notice**

In `TodayViewModel.kt`:
- Add the two fields to `TodayUiState` with `false` defaults.
- Add `val todayWeekday: String` to `CachedRequest`, set in `loadCachedRequest()` as `now.dayOfWeek.name.take(3)` (`now` is the APU-zoned `ZonedDateTime` there).
- In `cachedState()` and `refreshedState()`, set `hasTimetableData = timetable != null` and `hasClassesToday = timetable.hasClassOn(todayWeekday)`, where `timetable` is the snapshot each function already resolves.
- Add in the companion, beside `freshness`:

```kotlin
private fun TimetableSnapshot?.hasClassOn(weekday: String): Boolean =
    this?.classes.orEmpty().any { it.weekday.trim().equals(weekday, ignoreCase = true) }
```

- Leave the `request == null` path and `reset()` untouched: their defaults are the "unloaded" answer.

In `TodayScreen.kt`, after the stale/error `BoardNotice` block and before the `when` that renders content:

```kotlin
val breakBanner = todayBreakBanner(
    now = currentNow,
    signals = BreakSignals(
        loading = state.loading,
        dataStale = state.timetableFreshness.stale,
        offline = state.offline,
        error = state.error,
        dataLoaded = state.hasTimetableData,
    ),
    hasClassesToday = state.hasClassesToday,
)
if (breakBanner == BreakBanner.Today) {
    BoardNotice(
        message = NO_CLASSES_TODAY,
        detail = NO_CLASSES_TODAY_DETAIL,
        tone = BoardTone.Caution,
    )
}
```

Do not pass `state.stale` as `dataStale`; see Scope decisions. No other visual change: the Next class, Today's classes and Next exam blocks keep their existing empty copy.

- [ ] **Step 4: Run the tests to verify they pass**

Run: `.\gradlew.bat testDebugUnitTest --tests "*TodayViewModelTest" --tests "*TodayScreenTest"`.
Expected: PASS, existing tests plus 3 ViewModel tests and 4 screen tests.

- [ ] **Step 5: Commit**

```
feat(today): show a break notice on days without classes
```

---

### Task 3: Timetable notice and the empty-week copy

**Files:**
- Modify: `android/app/src/main/java/com/bdhackers/aputui/schedule/TimetableScreen.kt`
- Test: `android/app/src/test/java/com/bdhackers/aputui/TimetableScreenTest.kt`

**Interfaces:**
- Consumes: `BreakSignals`, `timetableBreakBanner`, `BreakBanner`, `NO_CLASSES_TODAY`, `NO_CLASSES_TODAY_DETAIL`, `NO_CLASSES_WEEK`, `NO_CLASSES_WEEK_DETAIL` from Task 1.
- Reads: `state.room`, `state.loading`, `state.stale`, `state.offline`, `state.error`, `state.hasSavedData`, `state.week`, `state.currentWeek`, `state.classes`, and the existing `now` parameter.
- Produces no new public parameter: `TimetableScreen` keeps its current signature.

- [ ] **Step 1: Write the failing tests**

In `TimetableScreenTest.kt`, give the private `render` helper a `now: OffsetDateTime = this.now` parameter (default keeps every current call site) and pass it to `TimetableScreen`. Then add:

```kotlin
@Test fun currentWeekEmptyWeekShowsTheWeekNoticeOnce() {
    render(
        populatedState.copy(classes = emptyList(), currentWeek = "2026-11-30", hasSavedData = true),
    )
    composeRule.onNodeWithText(NO_CLASSES_WEEK).assertIsDisplayed()
    composeRule.onNodeWithText(NO_CLASSES_WEEK_DETAIL).assertIsDisplayed()
    composeRule.onAllNodesWithText("No classes for the week of 30 Nov 2026.").assertCountEquals(0)
}

@Test fun currentWeekDayWithoutClassesShowsTheTodayFormAndKeepsOtherDays() {
    render(
        populatedState.copy(
            classes = listOf(wednesdayClass),
            currentWeek = "2026-11-30",
            hasSavedData = true,
        ),
    )
    composeRule.onNodeWithText(NO_CLASSES_TODAY).assertIsDisplayed()
    composeRule.onNodeWithText(NO_CLASSES_TODAY_DETAIL).assertIsDisplayed()
    composeRule.onAllNodesWithText("TEST102").onFirst().assertIsDisplayed()
}

@Test fun breakNoticeIsHiddenOutsideTheCurrentWeek() {
    render(
        populatedState.copy(
            week = "2026-12-07",
            currentWeek = "2026-11-30",
            classes = emptyList(),
            hasSavedData = true,
        ),
    )
    composeRule.onAllNodesWithText(NO_CLASSES_WEEK).assertCountEquals(0)
    composeRule.onNodeWithText("No classes for the week of 7 Dec 2026.").assertIsDisplayed()
}

@Test fun breakNoticeIsHiddenOnWeekends() {
    render(
        populatedState.copy(classes = emptyList(), currentWeek = "2026-11-30", hasSavedData = true),
        now = OffsetDateTime.parse("2026-12-05T10:00:00+08:00"),
    )
    composeRule.onAllNodesWithText(NO_CLASSES_WEEK).assertCountEquals(0)
    composeRule.onNodeWithText("No classes for the week of 30 Nov 2026.").assertIsDisplayed()
}

@Test fun breakNoticeIsHiddenInRoomMode() {
    render(roomModeState.copy(classes = emptyList()))
    composeRule.onAllNodesWithText(NO_CLASSES_TODAY).assertCountEquals(0)
    composeRule.onAllNodesWithText(NO_CLASSES_WEEK).assertCountEquals(0)
}

@Test fun breakNoticeIsHiddenWhileLoadingOrOffline() {
    render(
        populatedState.copy(
            classes = emptyList(),
            currentWeek = "2026-11-30",
            hasSavedData = true,
            loading = true,
        ),
    )
    composeRule.onAllNodesWithText(NO_CLASSES_WEEK).assertCountEquals(0)
}
```

Import the four constants and `BreakBanner` only if a test reads it; otherwise import the constants alone.

- [ ] **Step 2: Run the tests to verify they fail**

Run: `.\gradlew.bat testDebugUnitTest --tests "*TimetableScreenTest"`.
Expected: FAIL — the notice text and the helper references do not exist, and the current-week empty test still finds the generic empty line.

- [ ] **Step 3: Render the notice and stop repeating the empty-week copy**

In `TimetableScreen.kt`, compute the banner after the stale/offline/error `BoardNotice` block and before the week-navigation row:

```kotlin
val breakBanner = if (state.room == null) {
    timetableBreakBanner(
        now = now,
        signals = BreakSignals(
            loading = state.loading,
            dataStale = state.stale,
            offline = state.offline,
            error = state.error,
            dataLoaded = state.hasSavedData,
        ),
        shownWeek = state.week,
        currentWeek = state.currentWeek,
        weekdayCodes = state.classes.map { it.weekday },
    )
} else {
    BreakBanner.None
}
if (breakBanner != BreakBanner.None) {
    BoardNotice(
        message = if (breakBanner == BreakBanner.Week) NO_CLASSES_WEEK else NO_CLASSES_TODAY,
        detail = if (breakBanner == BreakBanner.Week) NO_CLASSES_WEEK_DETAIL
        else NO_CLASSES_TODAY_DETAIL,
        tone = BoardTone.Caution,
    )
}
```

Then suppress the generic empty line only when the week form is already saying it:
- Week mode: `if (!state.loading && state.weekGroups.isEmpty() && breakBanner != BreakBanner.Week)`.
- Day mode: `if (!state.loading && state.visibleClasses.isEmpty() && breakBanner != BreakBanner.Week)`.

Nothing else changes: the header, week navigation, day/week chips, class rows, room mode and the "Campus data for week of ..." pill stay as they are. The banner uses the existing `now` parameter (the same one as the Week-mode Today marker); do not add a ticker.

- [ ] **Step 4: Run the tests to verify they pass**

Run: `.\gradlew.bat testDebugUnitTest --tests "*TimetableScreenTest"`.
Expected: PASS, existing tests plus 6 new ones.

- [ ] **Step 5: Commit**

```
feat(schedule): show a break notice on the current empty week
```

---

## Verification after implementation (outside this plan)

- Run the full suite: `cd android; $env:JAVA_HOME='C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot'; .\gradlew.bat testDebugUnitTest assembleDebug`. Expected PASS, including `BreakBannerTest`, `TodayViewModelTest`, `TodayScreenTest`, `TimetableScreenTest`, `NavigationTest`.
- Code review (Muse) gates device verification: Today in the afternoon after the last class, a genuinely empty weekday, a weekend, a current-week empty week, next week, room mode, and 200% font scale on Tab A.
- Close issue #4 only after the device pass.
