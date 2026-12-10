# Lowest attendance strip on Today — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking. Issue #8.

**Goal:** A signed-in student opening Today sees a `04` section at the bottom naming the one current-semester module with the lowest exact attendance (only when it is below 100%), derived from the attendance summary the shared `AttendanceViewModel` already loaded this session. No new fetch, no new screen/route, no tap behaviour, no signed-out change: with signed-out or all-100 data, Today renders exactly today's `01`–`03` layout and the strip emits nothing.

**Architecture:** Three moves, nothing else. (1) A new pure selector, `attendance/LowestAttendance.kt` (no Android imports, mirroring `schedule/IcsCalendarBuilder.kt`), returning a `LowestAttendanceStrip` or `null`. (2) The existing Activity-scoped `attendanceViewModel` (built once in `MainActivity`, already handed to `AppNavigation`) is additionally collected in the `Route.Today` composable; `remember(signedIn, summary)` runs the selector and passes the result into a new default-null `TodayScreen` parameter. `TodayScreen` renders a private strip composable as the last element of its existing non-empty `else` branch, after `ExamChecklistCard`. (3) Test-only contract locks in `AttendanceViewModelTest` for the two genuinely uncovered failure arms (see Task 3 audit). `TodayViewModel`/`TodayUiState` are untouched; pull-to-refresh stays uncoupled.

**Tech Stack:** Kotlin, Jetpack Compose, JUnit4, Robolectric + Compose UI test (sdk 35).

**Spec:** `docs/superpowers/specs/2026-12-11-lowest-attendance-strip-design.md` (approved design, baseline `1af60e2`; follow it exactly, including §"Decisions pinned for the builder" — § references below are to that spec). Plan-format precedent: `docs/superpowers/plans/2026-12-10-ics-export-design.md`. Line numbers below were re-verified against the working tree at plan time (HEAD `190fd49`, the spec commit itself; no code has moved since `1af60e2`).

## Global Constraints

- minSdk 24, compileSdk 37, targetSdk 36, Kotlin 2.4.21, Compose BOM 2026.09.00; do not change versions already pinned in `android/app/build.gradle.kts`.
- Permitted footprint is closed (spec §Explicit out of scope): new pure `attendance/LowestAttendance.kt`; `TodayScreen.kt` (one defaulted parameter + one private strip composable + its imports); `AppNavigation.kt` Today route (collect + compute + one import); the two `private` → `internal` widenings (`percentExact` in `AttendanceRepository.kt:157`, `SubjectSummary.displayName()` in `AttendanceScreen.kt:397`); tests (`LowestAttendanceTest` new, `TodayScreenTest`, `AttendanceViewModelTest`). Nothing else: no `TodayViewModel`/`TodayUiState`, `AttendanceViewModel`, or repository-logic change, no Rust/FFI/UDL change, no new endpoint/screen/route, no persisted cache, no PTR coupling.
- Exact new UI strings, nothing else new (spec §Exact UI copy): section index `"04"`, title `"Lowest attendance"`, trailing `"Semester " + semester` (omitted when blank), display-name line under the existing `displayName()` rule, counts line `"<pct %.1f> · <attended> of <total> class"` with singular `"class"` iff `total == 1`, else `"classes"`. No threshold/alert copy, no freshness/timestamp copy, no sign-in prompt on Today.
- Test and build commands run from the `android` directory with both env vars set. Targeted example (single class): `cd android; $env:JAVA_HOME='C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot'; $env:ANDROID_HOME="$env:LOCALAPPDATA\Android\Sdk"; .\gradlew.bat testDebugUnitTest --tests "*LowestAttendanceTest"`. Full suite after **every** task: same prefix, then `testDebugUnitTest assembleDebug` (no `--tests` filter).
- Every task ends with its own commit whose subject ends `Refs #8`. Do **not** close #8 in any commit, and do not push — the parent pushes after the code-review gate (see Final verification).

## Decisions pinned before Task 1 (spec ambiguities resolved)

Do not re-litigate these during implementation; each is pinned here and covered by the tests named.

1. **`attended` is a derived body property, not a constructor parameter.** The spec's data-class sketch shows `val attended: Int = totalClasses - absent` ahead of the fields it references; the spec text explicitly permits inlining it. Pinned form: constructor carries `(semester, module, subject, totalClasses, absent, exactPercent)` and the body declares `val attended: Int get() = totalClasses - absent`. This makes desync impossible and lets test fixtures construct strips with named arguments only (Task 2's `copy(totalClasses = 1, absent = 1, exactPercent = 0.0)` recomputes `0` automatically). Derivation is raw, including negative for `absent > totalClasses`, mirroring `AttendanceScreen.kt:249`.
2. **`displayName` reuse is via a `SubjectSummary` shim, not a new string helper.** Spec permits only widening `displayName()` (`AttendanceScreen.kt:396-399`), and the strip data carries `module`/`subject` strings, not a `SubjectSummary`. The strip composable therefore builds a throwaway `SubjectSummary(module = strip.module, subject = strip.subject, totalClasses = strip.totalClasses, absent = strip.absent, percent = null)` and calls `.displayName()` on it; `totalClasses`/`absent`/`percent` are inert because `displayName()` reads only `subject`/`module`. Extracting a string-level helper would exceed the permitted footprint.
3. **`remember` keys are `(signedIn, summary)` in that order** (per the task brief; the spec snippet lists `(summary, signedIn)` — same key set, same semantics). Pinned as written in Task 2 so the diff matches review expectations.
4. **`lowestAttendance` parameter sits before `clock`.** Signature order becomes `(state, onRefresh, onHardRefresh, lowestAttendance = null, clock, tickIntervalMs)`. Verified at plan time: every existing `TodayScreen(` call site (the `AppNavigation` route and all 18 `TodayScreenTest` calls) uses named arguments for `clock`, so the insertion breaks nothing.
5. **Semester string is copied verbatim; trimming applies only to the parse key.** `trim()` is used solely for `toDoubleOrNull()`; the returned `semester` and the UI trailing are the untouched string (matching the Attendance tab heading `"Semester " + semester.semester`, `AttendanceScreen.kt:225`). Trailing is omitted iff `semester.isBlank()` — a fake-data guard only, since real data defaults to `"Unknown"` (`AttendanceRepository.kt:118`).
6. **Ordering comparisons use `lowercase(Locale.ENGLISH)` keys** for module/subject (not `String.CASE_INSENSITIVE_ORDER`), pinning "ignoreCase, EN" to one deterministic implementation.
7. **`percentExact(...)!!` is safe by construction.** The selector filters to `totalClasses > 0` first, and `percentExact` returns `null` only when `total <= 0` (`AttendanceRepository.kt:157-158`); the anomaly `absent > totalClasses` still returns a coerced `0.0`. The `!!` is pinned with this justification in a code comment.
8. **Task 3 is audit-first and shrinks to two tests.** Signed-out and expiry hand-offs are already locked by existing `AttendanceViewModelTest` tests (table in Task 3); only stale-with-data-through-the-selector and failure-without-cache are genuinely missing. Do not add duplicates for covered arms.
9. **Both widenings land in Task 1**, even though `displayName()` is first consumed in Task 2. An unused `internal` extension compiles cleanly (warning at most); landing both in Task 1 keeps Task 2's diff to wiring + UI + tests.

## Review Focus

- Signed-out Today is byte-identical: null strip emits no node at all (no spacer/rule/placeholder), numbering stays `01`–`03`. This is the slice's headline invariant (spec gating matrix, first row).
- Current-semester rule is an inference, not a fact: numeric-max (finite `toDoubleOrNull` after trim, `(key, index)` max) with `last()` fallback, and the trailing `"Semester X"` label makes it falsifiable on device. Device gate 1 is blocking (see Final verification).
- Exact-percent ordering, not the rounded subject `Int`: two subjects can both show `67.0%` as tab rows while their exact values differ; the genuinely lower one must win. `overallPercent`, semester percents, and the rounded subject percent are never read by the selector.
- Percent-format divergence is accepted and pinned: strip shows exact `%.1f` (`66.7%` for 2/3) while the Attendance-tab row shows rounded-int `67.0%` (`AttendanceScreen.kt:401-404`). Counts (`2 of 3 classes`) are identical in both places; that is what the device cross-check verifies. The code-review gate must explicitly confirm acceptance — if rejected, stop and return to design (fallback is one selector field; decide in review, never improvise it in implementation).
- Zero new network cost: observing the shared StateFlow adds no request; Today's PTR still calls only `todayViewModel.refresh`, Attendance PTR only `attendanceViewModel.refresh`. Confirm in diff that `onRefresh`/`onHardRefresh` wiring at `AppNavigation.kt:183-184` is unchanged apart from the new parameter.
- Stale-with-data is shown with no extra copy (unlike the timetable break banner): the strip makes no freshness claim and no timestamp exists to display. Error-without-data and all-100/empty hide silently.
- The module code is never rendered (display-name rule); it exists in the strip data only for ordering/tests.

---

### Task 1: Pure `LowestAttendance` selector + the two widenings

**Files:**
- Create: `android/app/src/main/java/com/bdhackers/aputui/attendance/LowestAttendance.kt`
- Modify: `android/app/src/main/java/com/bdhackers/aputui/attendance/AttendanceRepository.kt` — line 157 only: `private fun percentExact` → `internal fun percentExact`.
- Modify: `android/app/src/main/java/com/bdhackers/aputui/attendance/AttendanceScreen.kt` — line 397 only: `private fun SubjectSummary.displayName()` → `internal fun SubjectSummary.displayName()`.
- Test: `android/app/src/test/java/com/bdhackers/aputui/LowestAttendanceTest.kt` (new, plain JUnit4, flat `com.bdhackers.aputui` package like `AttendanceSummaryTest`)

**Interfaces:**
- Produces (package `com.bdhackers.aputui.attendance`, no Android imports):
  - `data class LowestAttendanceStrip(val semester, val module, val subject, val totalClasses, val absent, val exactPercent)` with body-derived `val attended: Int get() = totalClasses - absent` (Decision 1).
  - `fun lowestAttendanceStrip(summary: AttendanceSummary?): LowestAttendanceStrip?` — `null` iff: summary null/empty semesters; current semester has no eligible (`totalClasses > 0`) subjects; or the winner's exact percent is `>= 100.0`.
- Consumes: the widened `percentExact(attended, total)` (same package, no import needed) and `AttendanceSummary`/`SemesterSummary`/`SubjectSummary` (`AttendanceRepository.kt:17-35`).

- [ ] **Step 1: Write the failing tests**

Create `LowestAttendanceTest.kt` exactly as follows. The fixture helpers deliberately default `SubjectSummary.percent = null` (and one test sets it to a wrong value) so the suite proves the selector never reads the rounded percent; `overallPercent`/semester percents are likewise set to misleading values in the scope test. Test-to-spec mapping: cases 1–2 → spec cases 1–2 (null/empty/current-semester), `onlyZeroClass…`/`zeroClass…` → case 3, `allSubjectsAt100…`/`singleModule…` → case 4, the four ordering tests → case 5, `numericMaxWins…` (non-current ignored) + `overallAndSemesterPercents…` → case 6, `absentGreaterThanTotal…` → case 7.

```kotlin
package com.bdhackers.aputui

import com.bdhackers.aputui.attendance.AttendanceSummary
import com.bdhackers.aputui.attendance.SemesterSummary
import com.bdhackers.aputui.attendance.SubjectSummary
import com.bdhackers.aputui.attendance.lowestAttendanceStrip
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LowestAttendanceTest {
    // Spec case 1: null / empty inputs.
    @Test
    fun nullSummaryAndEmptySemestersReturnNull() {
        assertNull(lowestAttendanceStrip(null))
        assertNull(lowestAttendanceStrip(AttendanceSummary()))
        assertNull(lowestAttendanceStrip(summary()))
    }

    @Test
    fun selectedSemesterWithEmptySubjectsReturnsNullEvenIfOlderSemesterHasData() {
        val result = lowestAttendanceStrip(
            summary(
                listOf(
                    semester("1", listOf(subject("OLD101", total = 4, absent = 4))),
                    semester("2.0"),
                ),
            ),
        )
        assertNull(result)
    }

    // Spec cases 2 + 6: current-semester selection; non-current values ignored.
    @Test
    fun numericMaxWinsAndNonCurrentLowerPercentIsIgnored() {
        val strip = lowestAttendanceStrip(
            summary(
                listOf(
                    semester("1", listOf(subject("OLD101", total = 4, absent = 4))),
                    semester("2.0", listOf(subject("NEW201", total = 4, absent = 1))),
                ),
            ),
        )

        assertEquals("2.0", strip?.semester)
        assertEquals("NEW201", strip?.module)
        assertEquals(75.0, strip?.exactPercent ?: -1.0, 0.0)
    }

    @Test
    fun numericMaxIsOrderIndependent() {
        val strip = lowestAttendanceStrip(
            summary(
                listOf(
                    semester("2.0", listOf(subject("NEW201", total = 4, absent = 1))),
                    semester("1", listOf(subject("OLD101", total = 4, absent = 4))),
                ),
            ),
        )

        assertEquals("2.0", strip?.semester)
        assertEquals("NEW201", strip?.module)
    }

    @Test
    fun semesterTenBeatsSemesterTwoNumericallyNotLexicographically() {
        val strip = lowestAttendanceStrip(
            summary(
                listOf(
                    semester("2", listOf(subject("OLD201", total = 4, absent = 4))),
                    semester("10", listOf(subject("NEW1001", total = 4, absent = 2))),
                ),
            ),
        )

        assertEquals("10", strip?.semester)
        assertEquals("NEW1001", strip?.module)
        assertEquals(2, strip?.attended)
    }

    @Test
    fun numericTieIsWonByLaterIndex() {
        val strip = lowestAttendanceStrip(
            summary(
                listOf(
                    semester("2.0", listOf(subject("FIRST201", total = 4, absent = 2))),
                    semester("2", listOf(subject("LATER201", total = 4, absent = 3))),
                ),
            ),
        )

        assertEquals("2", strip?.semester)
        assertEquals("LATER201", strip?.module)
    }

    @Test
    fun allUnparseableFallsBackToLastSemester() {
        val strip = lowestAttendanceStrip(
            summary(
                listOf(
                    semester("Unknown", listOf(subject("OLD101", total = 4, absent = 4))),
                    semester("VII", listOf(subject("NEW701", total = 4, absent = 2))),
                ),
            ),
        )

        assertEquals("VII", strip?.semester)
        assertEquals("NEW701", strip?.module)
    }

    @Test
    fun mixedUnparseableAndNumericPrefersNumericInEitherOrder() {
        val unknownFirst = lowestAttendanceStrip(
            summary(
                listOf(
                    semester("Unknown", listOf(subject("OLD101", total = 4, absent = 4))),
                    semester("1", listOf(subject("NEW101", total = 4, absent = 2))),
                ),
            ),
        )
        val numericFirst = lowestAttendanceStrip(
            summary(
                listOf(
                    semester("1", listOf(subject("NEW101", total = 4, absent = 2))),
                    semester("Unknown", listOf(subject("OLD101", total = 4, absent = 4))),
                ),
            ),
        )

        assertEquals("1", unknownFirst?.semester)
        assertEquals("1", numericFirst?.semester)
        assertEquals("NEW101", numericFirst?.module)
    }

    @Test
    fun semesterKeysAreTrimmedAndNonFiniteKeysDoNotParse() {
        val trimmed = lowestAttendanceStrip(
            summary(
                listOf(
                    semester("2", listOf(subject("OLD201", total = 4, absent = 1))),
                    semester(" 10 ", listOf(subject("NEW1001", total = 4, absent = 2))),
                ),
            ),
        )
        val infinity = lowestAttendanceStrip(
            summary(
                listOf(
                    semester("Infinity", listOf(subject("OLD999", total = 4, absent = 4))),
                    semester("1", listOf(subject("NEW101", total = 4, absent = 2))),
                ),
            ),
        )
        val nan = lowestAttendanceStrip(
            summary(
                listOf(
                    semester("NaN", listOf(subject("OLD998", total = 4, absent = 4))),
                    semester("1", listOf(subject("NEW101", total = 4, absent = 2))),
                ),
            ),
        )

        // Trimmed for parsing, copied verbatim into the result.
        assertEquals(" 10 ", trimmed?.semester)
        assertEquals("1", infinity?.semester)
        assertEquals("1", nan?.semester)
    }

    // Spec case 3: zero-class subjects carry no signal.
    @Test
    fun onlyZeroClassSubjectInCurrentSemesterReturnsNull() {
        val result = lowestAttendanceStrip(
            summary(listOf(semester("2.0", listOf(subject("ZERO101", total = 0, absent = 0))))),
        )
        assertNull(result)
    }

    @Test
    fun zeroClassSubjectNeverWinsAlongsideABelow100Subject() {
        val strip = lowestAttendanceStrip(
            summary(
                listOf(
                    semester(
                        "2.0",
                        listOf(
                            subject("ZERO101", total = 0, absent = 0),
                            subject("REAL201", total = 4, absent = 1),
                        ),
                    ),
                ),
            ),
        )

        assertEquals("REAL201", strip?.module)
        assertEquals(4, strip?.totalClasses)
    }

    // Spec case 4: the <100 gate and the attended derivation.
    @Test
    fun allSubjectsAt100ReturnsNull() {
        val result = lowestAttendanceStrip(
            summary(
                listOf(
                    semester(
                        "2.0",
                        listOf(
                            subject("PERF201", total = 4, absent = 0),
                            subject("PERF202", total = 2, absent = 0),
                        ),
                    ),
                ),
            ),
        )
        assertNull(result)
    }

    @Test
    fun singleModuleAt100ReturnsNull() {
        val result = lowestAttendanceStrip(
            summary(listOf(semester("2.0", listOf(subject("PERF201", total = 4, absent = 0))))),
        )
        assertNull(result)
    }

    @Test
    fun singleModuleBelow100ReturnsItsDataWithDerivedAttended() {
        val strip = lowestAttendanceStrip(
            summary(
                listOf(
                    semester(
                        "2.0",
                        listOf(
                            subject(
                                "TEST301",
                                subject = "Synthetic attendance subject",
                                total = 4,
                                absent = 1,
                            ),
                        ),
                    ),
                ),
            ),
        )

        assertEquals("2.0", strip?.semester)
        assertEquals("TEST301", strip?.module)
        assertEquals("Synthetic attendance subject", strip?.subject)
        assertEquals(3, strip?.attended)
        assertEquals(4, strip?.totalClasses)
        assertEquals(1, strip?.absent)
        assertEquals(75.0, strip?.exactPercent ?: -1.0, 0.0)
    }

    // Spec case 5: tie-break chain exact% asc -> absent desc -> module A-Z -> subject A-Z.
    @Test
    fun equalExactPercentIsWonByLargerAbsent() {
        val strip = lowestAttendanceStrip(
            summary(
                listOf(
                    semester(
                        "2.0",
                        listOf(
                            subject("SMALL101", total = 2, absent = 1),
                            subject("LARGE101", total = 10, absent = 5),
                        ),
                    ),
                ),
            ),
        )

        assertEquals("LARGE101", strip?.module)
        assertEquals(5, strip?.absent)
        assertEquals(50.0, strip?.exactPercent ?: -1.0, 0.0)
    }

    @Test
    fun equalPercentAndAbsentIsWonByModuleAlphabeticallyIgnoringCase() {
        // Subject names are reversed on purpose: module must be compared first.
        val strip = lowestAttendanceStrip(
            summary(
                listOf(
                    semester(
                        "2.0",
                        listOf(
                            subject("beta101", subject = "AAA subject", total = 4, absent = 1),
                            subject("ALPHA101", subject = "ZZZ subject", total = 4, absent = 1),
                        ),
                    ),
                ),
            ),
        )

        assertEquals("ALPHA101", strip?.module)
    }

    @Test
    fun equalPercentAbsentAndModuleIsWonBySubjectAlphabeticallyIgnoringCase() {
        val strip = lowestAttendanceStrip(
            summary(
                listOf(
                    semester(
                        "2.0",
                        listOf(
                            subject("TEST701", subject = "Zebra subject", total = 4, absent = 1),
                            subject("TEST701", subject = "apple subject", total = 4, absent = 1),
                        ),
                    ),
                ),
            ),
        )

        assertEquals("apple subject", strip?.subject)
        assertEquals(3, strip?.attended)
    }

    @Test
    fun exactPercentOrderingBeatsRoundedDisplayAndAbsent() {
        // Both rows display 67 (rounded Int); the 2/3 subject is exactly lower
        // and must win despite the other's far larger absent count.
        val strip = lowestAttendanceStrip(
            summary(
                listOf(
                    semester(
                        "2.0",
                        listOf(
                            subject("ROUND201", total = 100, absent = 33, percent = 67),
                            subject("EXACT201", total = 3, absent = 1, percent = 67),
                        ),
                    ),
                ),
            ),
        )

        assertEquals("EXACT201", strip?.module)
        assertEquals(200.0 / 3.0, strip?.exactPercent ?: -1.0, 0.001)
        assertEquals(2, strip?.attended)
    }

    // Spec case 6 (continued): headline percents are never read.
    @Test
    fun overallAndSemesterPercentsNeverInfluenceResult() {
        val allPerfect = lowestAttendanceStrip(
            summary(
                listOf(
                    semester("2.0", listOf(subject("PERF201", total = 4, absent = 0)), percent = 0.0),
                ),
                overall = 0.0,
            ),
        )
        val belowHundred = lowestAttendanceStrip(
            summary(
                listOf(
                    semester("2.0", listOf(subject("REAL201", total = 4, absent = 1)), percent = 100.0),
                ),
                overall = 100.0,
            ),
        )

        assertNull(allPerfect)
        assertEquals("REAL201", belowHundred?.module)
    }

    // Spec case 7: anomalous counts mirror the tab row (raw, coerced 0.0%).
    @Test
    fun absentGreaterThanTotalCoercesToZeroWithNegativeAttended() {
        val strip = lowestAttendanceStrip(
            summary(
                listOf(
                    semester(
                        "2.0",
                        listOf(
                            subject("HALF201", total = 4, absent = 2),
                            subject("ANOM201", total = 2, absent = 5),
                        ),
                    ),
                ),
            ),
        )

        assertEquals("ANOM201", strip?.module)
        assertEquals(0.0, strip?.exactPercent ?: -1.0, 0.0)
        assertEquals(-3, strip?.attended)
    }

    private fun subject(
        module: String,
        subject: String = module,
        total: Int,
        absent: Int,
        percent: Int? = null,
    ): SubjectSummary = SubjectSummary(
        module = module,
        subject = subject,
        totalClasses = total,
        absent = absent,
        percent = percent,
    )

    private fun semester(
        name: String,
        subjects: List<SubjectSummary> = emptyList(),
        percent: Double? = null,
    ): SemesterSummary = SemesterSummary(
        semester = name,
        subjects = subjects,
        percent = percent,
    )

    private fun summary(
        semesters: List<SemesterSummary> = emptyList(),
        overall: Double? = null,
    ): AttendanceSummary = AttendanceSummary(
        semesters = semesters,
        overallPercent = overall,
    )
}
```

- [ ] **Step 2: Run the tests to verify they fail**

Run: `cd android; $env:JAVA_HOME='C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot'; $env:ANDROID_HOME="$env:LOCALAPPDATA\Android\Sdk"; .\gradlew.bat testDebugUnitTest --tests "*LowestAttendanceTest"`.
Expected: FAIL at test compilation — unresolved `lowestAttendanceStrip` (the file does not exist yet). That is the red state for a new-file task.

- [ ] **Step 3: Implement the selector + the two widenings**

Create `LowestAttendance.kt` exactly as follows. Notes on the non-obvious lines: the numeric candidates are built with `mapNotNull` so unparseable **and** non-finite keys (`"NaN"`, `"Infinity"` parse via `toDoubleOrNull` but fail `isFinite()`) drop out; when none survive the current semester is `semesters.last()` (Decision 5's verbatim string is preserved either way); `percentExact(...)!!` is safe because eligible subjects were filtered to `totalClasses > 0`, the only case where `percentExact` returns null (Decision 7); ordering keys lowercase with `Locale.ENGLISH` (Decision 6).

```kotlin
package com.bdhackers.aputui.attendance

import java.util.Locale

data class LowestAttendanceStrip(
    val semester: String,
    val module: String,
    val subject: String,
    val totalClasses: Int,
    val absent: Int,
    val exactPercent: Double,
) {
    val attended: Int get() = totalClasses - absent
}

fun lowestAttendanceStrip(summary: AttendanceSummary?): LowestAttendanceStrip? {
    if (summary == null || summary.semesters.isEmpty()) return null

    val numeric = summary.semesters.withIndex().mapNotNull { (index, semester) ->
        val key = semester.semester.trim().toDoubleOrNull()?.takeIf { it.isFinite() }
            ?: return@mapNotNull null
        Triple(key, index, semester)
    }
    val current = if (numeric.isEmpty()) {
        summary.semesters.last()
    } else {
        numeric.maxWithOrNull(
            compareBy<Triple<Double, Int, SemesterSummary>> { it.first }.thenBy { it.second },
        )!!.third
    }

    val winner = current.subjects
        .filter { it.totalClasses > 0 }
        .map { subject ->
            // totalClasses > 0 here, so percentExact cannot return null.
            subject to percentExact(subject.totalClasses - subject.absent, subject.totalClasses)!!
        }
        .minWithOrNull(
            compareBy<Pair<SubjectSummary, Double>> { it.second }
                .thenByDescending { it.first.absent }
                .thenBy { it.first.module.lowercase(Locale.ENGLISH) }
                .thenBy { it.first.subject.lowercase(Locale.ENGLISH) },
        ) ?: return null
    if (winner.second >= 100.0) return null

    val subject = winner.first
    return LowestAttendanceStrip(
        semester = current.semester,
        module = subject.module,
        subject = subject.subject,
        totalClasses = subject.totalClasses,
        absent = subject.absent,
        exactPercent = winner.second,
    )
}
```

Then the only changes to the two existing files — one token each:

`AttendanceRepository.kt:157`: `private fun percentExact(attended: Int, total: Int): Double?` → `internal fun percentExact(attended: Int, total: Int): Double?`

`AttendanceScreen.kt:397`: `private fun SubjectSummary.displayName(): String` → `internal fun SubjectSummary.displayName(): String`

- [ ] **Step 4: Run the targeted tests, then the full suite**

Targeted: `cd android; $env:JAVA_HOME='C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot'; $env:ANDROID_HOME="$env:LOCALAPPDATA\Android\Sdk"; .\gradlew.bat testDebugUnitTest --tests "*LowestAttendanceTest"`.
Expected: PASS (all 20 tests).

Full suite: same prefix, then `.\gradlew.bat testDebugUnitTest assembleDebug`.
Expected: PASS — full pre-existing suite plus the new class, debug APK assembled. (The `displayName` widening is not yet consumed; that is expected, Decision 9.)

- [ ] **Step 5: Commit**

`git add android/app/src/main/java/com/bdhackers/aputui/attendance/LowestAttendance.kt android/app/src/main/java/com/bdhackers/aputui/attendance/AttendanceRepository.kt android/app/src/main/java/com/bdhackers/aputui/attendance/AttendanceScreen.kt android/app/src/test/java/com/bdhackers/aputui/LowestAttendanceTest.kt`

`git commit -m "feat(attendance): add pure lowest-attendance selector Refs #8"`

Do not push; do not close #8.

---

### Task 2: Today wiring — observe shared attendance state, render section `04`

**Files:**
- Modify: `android/app/src/main/java/com/bdhackers/aputui/navigation/AppNavigation.kt` — Today route block (`:179-186`) + one import.
- Modify: `android/app/src/main/java/com/bdhackers/aputui/today/TodayScreen.kt` — signature (`:88-95`), `else` branch after `ExamChecklistCard` (`:177-179`), new private `LowestAttendanceBlock` composable, three imports.
- Test: `android/app/src/test/java/com/bdhackers/aputui/TodayScreenTest.kt` — 8 new tests + 1 fixture + 2 imports; all existing tests untouched.

**Interfaces:**
- Consumes: `lowestAttendanceStrip`/`LowestAttendanceStrip` (Task 1), the internal `SubjectSummary.displayName()` (Task 1 widening), the already-imported `collectAsStateWithLifecycle` and `remember` in `AppNavigation.kt`, and the already-imported `BoardSection`/`BoardValue`/`BoardBody`/`boardPalette`/`Locale` in `TodayScreen.kt`. `BoardSection(index: String? = null, title: String, trailing: String? = null)` — passing `trailing = null` omits the trailing entirely, which is the blank-semester guard.
- Produces: `TodayScreen(..., lowestAttendance: LowestAttendanceStrip? = null, ...)` — defaulted, so every existing call site compiles and renders unchanged (Decision 4: all call sites use named arguments).

- [ ] **Step 1: Write the failing tests**

Add to `TodayScreenTest.kt`: imports `com.bdhackers.aputui.attendance.LowestAttendanceStrip` (after the `banner` imports) and `org.junit.Assert.assertTrue` (after the existing `assertEquals` import); the fixture beside `populatedState`; and the 8 tests below. Existing fixtures reused as-is: `populatedState` (next class + today classes + next exam, so the checklist renders), `emptyState`, `fixedClock(now)`, and the suite's 200% pattern (`CompositionLocalProvider(LocalDensity provides Density(...))`, as in `theDayChecklistStaysReadableAtTwoHundredPercentFont`). The fixture's `attended` is derived (`4 - 1 = 3`), so the golden line is exactly `75.0% · 3 of 4 classes`.

```kotlin
@Test
fun nullStripLeavesTodayAtSections01To03() {
    composeRule.setContent {
        ApuCompanionTheme {
            // Default parameter: exactly the pre-slice signed-out rendering.
            TodayScreen(state = populatedState, onRefresh = {}, clock = fixedClock(now))
        }
    }

    composeRule.onNodeWithText("Next class").assertIsDisplayed()
    composeRule.onNodeWithText("Today's classes").assertIsDisplayed()
    composeRule.onNodeWithText("Next exam").assertIsDisplayed()
    composeRule.onAllNodesWithText("04").assertCountEquals(0)
    composeRule.onAllNodesWithText("Lowest attendance").assertCountEquals(0)
    composeRule.onAllNodesWithText("75.0% · 3 of 4 classes").assertCountEquals(0)
}

@Test
fun lowestAttendanceShows04WithSemesterSubjectAndCounts() {
    composeRule.setContent {
        ApuCompanionTheme {
            TodayScreen(
                state = populatedState,
                onRefresh = {},
                lowestAttendance = lowestStrip,
                clock = fixedClock(now),
            )
        }
    }

    composeRule.onNodeWithText("Next class").assertIsDisplayed()
    composeRule.onNodeWithText("04").performScrollTo().assertIsDisplayed()
    composeRule.onNodeWithText("Lowest attendance").performScrollTo().assertIsDisplayed()
    composeRule.onNodeWithText("Semester 2.0").performScrollTo().assertIsDisplayed()
    composeRule.onNodeWithText("Synthetic attendance subject").performScrollTo().assertIsDisplayed()
    composeRule.onNodeWithText("75.0% · 3 of 4 classes").performScrollTo().assertIsDisplayed()
}

@Test
fun lowestAttendanceRendersAfterTheExamChecklist() {
    composeRule.setContent {
        ApuCompanionTheme {
            TodayScreen(
                state = populatedState,
                onRefresh = {},
                lowestAttendance = lowestStrip,
                clock = fixedClock(now),
            )
        }
    }

    // populatedState has a next exam, so the checklist card is in the same tree.
    composeRule.onNodeWithText(EXAM_DAY_TITLE).assertExists()
    composeRule.onNodeWithText("Lowest attendance").assertExists()
    composeRule.onNodeWithText("75.0% · 3 of 4 classes").assertExists()
    val checklistTop = composeRule.onNodeWithText(EXAM_DAY_TITLE).fetchSemanticsNode().boundsInRoot.top
    val stripTop = composeRule.onNodeWithText("Lowest attendance").fetchSemanticsNode().boundsInRoot.top
    assertTrue("strip must render below the checklist", stripTop > checklistTop)
}

@Test
fun lowestAttendanceFallsBackWhenSubjectEqualsModule() {
    composeRule.setContent {
        ApuCompanionTheme {
            TodayScreen(
                state = populatedState,
                onRefresh = {},
                lowestAttendance = lowestStrip.copy(subject = "TEST301"),
                clock = fixedClock(now),
            )
        }
    }

    composeRule.onNodeWithText("Subject name unavailable").performScrollTo().assertIsDisplayed()
    composeRule.onAllNodesWithText("TEST301").assertCountEquals(0)
}

@Test
fun lowestAttendanceFallsBackWhenSubjectIsBlank() {
    composeRule.setContent {
        ApuCompanionTheme {
            TodayScreen(
                state = populatedState,
                onRefresh = {},
                lowestAttendance = lowestStrip.copy(subject = ""),
                clock = fixedClock(now),
            )
        }
    }

    composeRule.onNodeWithText("Subject name unavailable").performScrollTo().assertIsDisplayed()
    composeRule.onAllNodesWithText("TEST301").assertCountEquals(0)
}

@Test
fun lowestAttendanceUsesSingularClassForOneClassTotal() {
    composeRule.setContent {
        ApuCompanionTheme {
            TodayScreen(
                state = populatedState,
                onRefresh = {},
                lowestAttendance = lowestStrip.copy(
                    subject = "One class subject",
                    totalClasses = 1,
                    absent = 1,
                    exactPercent = 0.0,
                ),
                clock = fixedClock(now),
            )
        }
    }

    composeRule.onNodeWithText("One class subject").performScrollTo().assertIsDisplayed()
    composeRule.onNodeWithText("0.0% · 0 of 1 class").performScrollTo().assertIsDisplayed()
}

@Test
fun lowestAttendanceStaysReadableAtTwoHundredPercentFont() {
    composeRule.setContent {
        CompositionLocalProvider(
            LocalDensity provides Density(LocalDensity.current.density, 2f),
        ) {
            ApuCompanionTheme {
                TodayScreen(
                    state = populatedState,
                    onRefresh = {},
                    lowestAttendance = lowestStrip,
                    clock = fixedClock(now),
                )
            }
        }
    }

    composeRule.onNodeWithText("Lowest attendance").performScrollTo().assertIsDisplayed()
    composeRule.onNodeWithText("Semester 2.0").performScrollTo().assertIsDisplayed()
    composeRule.onNodeWithText("Synthetic attendance subject").performScrollTo().assertIsDisplayed()
    composeRule.onNodeWithText("75.0% · 3 of 4 classes").performScrollTo().assertIsDisplayed()
}

@Test
fun lowestAttendanceIsAbsentWhileTodayIsLoadingEmpty() {
    composeRule.setContent {
        ApuCompanionTheme {
            TodayScreen(
                state = TodayUiState(),
                onRefresh = {},
                lowestAttendance = lowestStrip,
                clock = fixedClock(now),
            )
        }
    }

    composeRule.onNodeWithText("Loading today's schedule...").assertIsDisplayed()
    composeRule.onAllNodesWithText("04").assertCountEquals(0)
    composeRule.onAllNodesWithText("Lowest attendance").assertCountEquals(0)
}
```

Fixture (add beside `populatedState`/`emptyState`, before `fixedClock`):

```kotlin
private val lowestStrip = LowestAttendanceStrip(
    semester = "2.0",
    module = "TEST301",
    subject = "Synthetic attendance subject",
    totalClasses = 4,
    absent = 1,
    exactPercent = 75.0,
)
```

Note on the ordering test: `boundsInRoot` is compared without scrolling first — the `verticalScroll` column lays out all children at full height, so the tops are meaningful off-screen. Do not add `performScrollTo()` before the fetches.

- [ ] **Step 2: Run the tests to verify they fail**

Run: `cd android; $env:JAVA_HOME='C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot'; $env:ANDROID_HOME="$env:LOCALAPPDATA\Android\Sdk"; .\gradlew.bat testDebugUnitTest --tests "*TodayScreenTest"`.
Expected: FAIL at test compilation — unresolved `lowestAttendance` parameter on `TodayScreen` (the parameter does not exist yet). The 18 pre-existing tests would still pass if the new ones were removed; compilation failure is the red state.

- [ ] **Step 3: Wire `Route.Today` in `AppNavigation.kt`**

Add one import after the `AttendanceViewModel` import: `import com.bdhackers.aputui.attendance.lowestAttendanceStrip`

Replace the Today route block (`:179-186` today) exactly:

```kotlin
            composable(Route.Today) {
                val todayState by todayViewModel.state.collectAsStateWithLifecycle()
                val attendanceState by attendanceViewModel.state.collectAsStateWithLifecycle()
                val lowestAttendance = remember(attendanceState.signedIn, attendanceState.summary) {
                    if (attendanceState.signedIn) {
                        lowestAttendanceStrip(attendanceState.summary)
                    } else {
                        null
                    }
                }
                TodayScreen(
                    state = todayState,
                    onRefresh = todayViewModel::refresh,
                    onHardRefresh = todayViewModel::hardRefresh,
                    lowestAttendance = lowestAttendance,
                )
            }
```

Nothing else in `AppNavigation.kt` changes: `onRefresh`/`onHardRefresh` still point only at `todayViewModel` (no PTR coupling), the Attendance/Auth/Profile routes are untouched, and `attendanceViewModel` is the same Activity-scoped parameter already passed in (`:123`, built in `MainActivity.kt:45-48`).

- [ ] **Step 4: Add the parameter, call site, and strip composable in `TodayScreen.kt`**

Imports — add before the `banner` imports:

```kotlin
import com.bdhackers.aputui.attendance.LowestAttendanceStrip
import com.bdhackers.aputui.attendance.SubjectSummary
import com.bdhackers.aputui.attendance.displayName
```

Signature (`:88-95` today) becomes:

```kotlin
fun TodayScreen(
    state: TodayUiState,
    onRefresh: () -> Unit,
    onHardRefresh: (() -> Unit)? = null,
    lowestAttendance: LowestAttendanceStrip? = null,
    clock: Clock = SystemClock,
    tickIntervalMs: Long = 30_000L,
) {
```

Call site — immediately after the checklist block inside the `else` branch (today `:177-179`):

```kotlin
                if (state.nextExam != null) {
                    ExamChecklistCard()
                }
                lowestAttendance?.let { strip ->
                    LowestAttendanceBlock(strip)
                }
```

New private composable — place it directly after `ExamBlock` (before `parseTimestamp`). The counts line is a single `Text` built in one `String.format` so the exact string `"75.0% · 3 of 4 classes"` is one semantics node; `%.1f` with `Locale.ENGLISH` matches the `percentExactLabel` precedent (`AttendanceScreen.kt:403-404`), and the separator is the same `" · "` the tab row uses (`:250`). The `SubjectSummary` shim exists only to reuse `displayName()` — its `totalClasses`/`absent`/`percent` fields are inert (Decision 2). When the parameter is null, `?.let` emits nothing at all — no spacer, no rule.

```kotlin
@Composable
private fun LowestAttendanceBlock(strip: LowestAttendanceStrip) {
    BoardSection(
        index = "04",
        title = "Lowest attendance",
        trailing = if (strip.semester.isBlank()) null else "Semester " + strip.semester,
    )
    Text(
        text = SubjectSummary(
            module = strip.module,
            subject = strip.subject,
            totalClasses = strip.totalClasses,
            absent = strip.absent,
            percent = null,
        ).displayName(),
        style = BoardValue,
        color = boardPalette().ink,
    )
    Text(
        text = String.format(
            Locale.ENGLISH,
            "%.1f%% · %d of %d %s",
            strip.exactPercent,
            strip.attended,
            strip.totalClasses,
            if (strip.totalClasses == 1) "class" else "classes",
        ),
        style = BoardBody,
        color = boardPalette().muted,
    )
}
```

`TodayViewModel` and `TodayUiState` are not touched — confirm no diff there when committing.

- [ ] **Step 5: Run the targeted tests, then the full suite**

Targeted: `cd android; $env:JAVA_HOME='C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot'; $env:ANDROID_HOME="$env:LOCALAPPDATA\Android\Sdk"; .\gradlew.bat testDebugUnitTest --tests "*TodayScreenTest"`.
Expected: PASS (18 pre-existing + 8 new).

Full suite: same prefix, then `.\gradlew.bat testDebugUnitTest assembleDebug`.
Expected: PASS — everything green, debug APK assembled.

- [ ] **Step 6: Commit**

`git add android/app/src/main/java/com/bdhackers/aputui/navigation/AppNavigation.kt android/app/src/main/java/com/bdhackers/aputui/today/TodayScreen.kt android/app/src/test/java/com/bdhackers/aputui/TodayScreenTest.kt`

`git commit -m "feat(today): show lowest-attendance strip on Today Refs #8"`

Do not push; do not close #8.

---

### Task 3: `AttendanceViewModelTest` contract locks — only the two missing arms

**Files:**
- Test only: `android/app/src/test/java/com/bdhackers/aputui/AttendanceViewModelTest.kt` — 2 new tests + 1 fixture + 3 imports. No production change in this task.

**Step 1 (audit, no code): record which spec arms are already covered before writing anything.** Spec §ViewModel-contract tests asks for four hand-offs. Audit against the current file:

| Spec arm | Existing coverage | Verdict |
|---|---|---|
| Signed-out source → `signedIn=false, summary=null` → strip input null | `signedOutStateSkipsRepositoryAndReportsSignBlocked` (`AttendanceViewModelTest.kt:408`) asserts exactly `signedIn=false`, `summary=null`, `refreshCalls=0`; `lowestAttendanceStrip(null) == null` is pinned in Task 1 | **Covered — do not duplicate** |
| Loaded summary → `signedIn=true` with summary → selector visible below-100 / hidden all-100 | State hand-off covered with empty-subject fixtures (`cachedSummaryIsShownBeforeTheRefreshFinishes:39`, `restoredSessionShowsAttendanceWithoutSigningIn`); selector math covered purely in Task 1 (below-100 returns data, all-100 returns null). The stale-with-data test added below additionally runs the selector over a real `state.summary` | **Covered in composition — no separate test** |
| `SessionExpiredException` on refresh → `signedIn=false, summary=null`, cache invalidated | `sessionExpiryOnRefreshSignsOutAndAsksForSignIn` (`:340`) asserts all three plus `invalidateCalls == 1`; spec says add only if the summary-null arm is uncovered — it is covered | **Covered — do not duplicate** |
| Generic failure **with** cached summary → summary retained, strip stays shown | `failedRefreshKeepsTheCacheAndMarksItStale` (`:66`) locks state retention, but its `cachedSummary` fixture has **empty subjects**, so no test has ever run the selector over retained data | **GAP → add test A** |
| Generic failure **without** cache → no summary → strip hidden | No test drives `fail = true` with `cached = null` (every `fail` fixture carries a cache; expiry tests take the different `failWith` path) | **GAP → add test B** |

Conclusion: exactly two tests are missing. If the audit at implementation time finds either arm already covered by a test added since plan time, drop that test and record why — do not duplicate coverage to fill the count.

- [ ] **Step 2: Write the two missing tests**

Add imports `com.bdhackers.aputui.attendance.SemesterSummary`, `com.bdhackers.aputui.attendance.SubjectSummary`, and `com.bdhackers.aputui.attendance.lowestAttendanceStrip` to `AttendanceViewModelTest.kt` (the file already imports `AttendanceSummary`; the existing fixtures use fully-qualified names inline — leave those untouched and use the short names in the new fixture only).

Add the fixture beside `cachedSummary`/`freshSummary` at the bottom of the file:

```kotlin
private val belowHundredCachedSummary = AttendanceSummary(
    semesters = listOf(
        SemesterSummary(
            semester = "2.0",
            subjects = listOf(
                SubjectSummary(
                    module = "TEST301",
                    subject = "Synthetic attendance subject",
                    totalClasses = 4,
                    absent = 1,
                    percent = 75,
                ),
                SubjectSummary(
                    module = "TEST302",
                    subject = "Synthetic perfect subject",
                    totalClasses = 4,
                    absent = 0,
                    percent = 100,
                ),
            ),
            percent = 87.5,
        ),
    ),
    overallPercent = 87.5,
    fromCache = true,
)
```

Add the tests inside `AttendanceViewModelTest`, reusing the existing `FakeSource`/`signedInSession()`/`successSigner` patterns verbatim (test A mirrors `failedRefreshKeepsTheCacheAndMarksItStale` with a subject-bearing cache; test B is its no-cache twin):

```kotlin
@Test
fun failedRefreshWithCachedBelowHundredDataKeepsStripInputVisible() = runTest {
    Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
    val source = FakeSource(cached = belowHundredCachedSummary, fail = true)
    val viewModel = AttendanceViewModel(
        source,
        successSigner,
        signedInSession(),
        StandardTestDispatcher(testScheduler),
    )

    advanceUntilIdle()

    val state = viewModel.state.value
    assertTrue(state.signedIn)
    assertEquals(belowHundredCachedSummary, state.summary)
    assertTrue(state.stale)
    assertTrue(state.offline)
    val strip = lowestAttendanceStrip(state.summary)
    assertEquals("2.0", strip?.semester)
    assertEquals("TEST301", strip?.module)
    assertEquals(3, strip?.attended)
    assertEquals(75.0, strip?.exactPercent ?: -1.0, 0.0)
}

@Test
fun failedRefreshWithoutAnyCacheLeavesStripInputNull() = runTest {
    Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
    val source = FakeSource(cached = null, fail = true)
    val viewModel = AttendanceViewModel(
        source,
        successSigner,
        signedInSession(),
        StandardTestDispatcher(testScheduler),
    )

    advanceUntilIdle()

    val state = viewModel.state.value
    assertTrue(state.signedIn)
    assertNull(state.summary)
    assertFalse(state.stale)
    assertTrue(state.offline)
    assertFalse(state.loading)
    assertNull(lowestAttendanceStrip(state.summary))
}
```

Expected semantics against current `AttendanceViewModel.load()` (`:163-210`): generic failure branches on `hasData = current.summary != null` (`:197`) — with cache, `stale = true` and the cached summary is retained (`:200`); without cache, `stale = false`, `offline = true`, `loading = false`, summary stays `null`, and `signedIn` remains `true`. These assertions lock the exact state shape the Task 2 wiring (`signedIn && summary != null` gate via `lowestAttendanceStrip`) relies on.

- [ ] **Step 3: Run the tests — expected green immediately (regression locks, not red-green)**

Run: `cd android; $env:JAVA_HOME='C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot'; $env:ANDROID_HOME="$env:LOCALAPPDATA\Android\Sdk"; .\gradlew.bat testDebugUnitTest --tests "*AttendanceViewModelTest"`.
Expected: PASS on first run — Task 3 changes no production code, so there is no red state to watch; these tests exist to fail loudly if the ViewModel contract ever drifts. **If either new test fails, STOP**: the live ViewModel contract diverges from the spec's gating matrix, which is a design-level blocker — do not "fix" `AttendanceViewModel` in this slice (footprint is closed) and do not weaken the assertions; report the divergence to the parent session.

- [ ] **Step 4: Run the full suite**

Run: `cd android; $env:JAVA_HOME='C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot'; $env:ANDROID_HOME="$env:LOCALAPPDATA\Android\Sdk"; .\gradlew.bat testDebugUnitTest assembleDebug`.
Expected: PASS — full suite green, debug APK assembled (this APK is the device-gate artifact).

- [ ] **Step 5: Commit**

`git add android/app/src/test/java/com/bdhackers/aputui/AttendanceViewModelTest.kt`

`git commit -m "test(attendance): lock strip input on stale and failed refresh Refs #8"`

Do not push; do not close #8.

---

## Final verification (parent session, after Task 3)

Sequence is fixed: full suite → code-review gate → push → Tab A device gate. Do not reorder the review gate after the push, and do not start the device gate on an unreviewed build.

1. **Full suite:** `cd android; $env:JAVA_HOME='C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot'; $env:ANDROID_HOME="$env:LOCALAPPDATA\Android\Sdk"; .\gradlew.bat testDebugUnitTest assembleDebug`. Expected: PASS, zero failures. Confirm `git status` is clean apart from this plan file if not yet committed with the spec.
2. **Code-review gate:** review the #8 range (`1af60e2`..HEAD, or the three task commits) against the spec. Must explicitly confirm, in order:
   - Footprint: `git diff --name-only` over the range lists only the permitted files (Global Constraints); `today/TodayViewModel.kt`, `TodayUiState`, `AttendanceViewModel.kt`, and `AttendanceRepository.kt` logic are untouched (the repository diff is the single `private` → `internal` token at `:157`; the screen diff likewise at `AttendanceScreen.kt:397`).
   - No PTR coupling, no new fetch: `onRefresh`/`onHardRefresh` wiring unchanged; the only new collection is `attendanceViewModel.state` in `Route.Today`.
   - **Percent-format divergence decision (blocking for merge):** the strip shows exact `%.1f` (`66.7%` for 2/3) while the Attendance-tab row shows the rounded-int format (`67.0%`). The spec pins acceptance; the reviewer must confirm it stands. If the reviewer rejects it, STOP and return to design — the fallback (one rounded-percent selector field) is a design decision, not an implementation improvisation.
   - Null emits nothing and selector/current-semester logic matches Decisions 1–6 exactly.
3. **Push:** push the reviewed commits. Still do not close #8 from a commit message; closure follows the device gate (parent's call).
4. **Tab A device gate (spec §Device checks 1–7) — BLOCKING.** Script notes first, then the checks in execution order:

   - Connect Tab A: `adb connect 192.168.0.17:5555` (home Wi-Fi); if unreachable, `adb connect 192.168.137.50:5555` (hotspot). Verify the connected serial is Tab A before installing anything; never target another device.
   - Install with data retained: `adb -s <TabA-serial> install -r android/app/build/outputs/apk/debug/app-debug.apk`. Never uninstall or clear data — that would destroy the persisted 2026-12-10 sign-in this gate depends on.
   - Session check: open Attendance. The 2026-12-10 sign-in should persist. **If the Attendance tab shows signed-out, STOP immediately and report** — the user must sign in themselves; the agent never enters credentials, tokens, or codes, and never drives the login flow beyond launching the screen.
   - Execution order differs from spec numbering only to protect the session: run checks **1, 2, 4, 5, 6** while signed in, watch logcat (check 7) throughout, and run the sign-out check (spec 3) **last**, since it ends the signed-in session. Criteria are unchanged:
     1. **Current-semester falsification (blocking):** signed-in Today shows `04` only if the lowest current-semester subject is below 100%. Cross-check the strip's subject and attended/total counts against the Attendance tab's section whose heading matches the strip's trailing `"Semester X"` label. If the module/counts belong to a different semester than the trailing label — or the label matches no Attendance section containing that module — **stop**: record the observed semester strings/order and return to design; do not ship on the numeric-max guess.
     2. If this account's current semester is all-100%, the expected result is hidden `04` — record which case occurred; positive rendering then rests on the Compose tests (mirrors the exam-checklist `#5` device limitation).
     4. Today pull-to-refresh: public content refreshes; the strip neither flickers nor disappears during the gesture; counts unchanged.
     5. Return from the Attendance tab after its own refresh: strip reflects any changed counts for the same subject (shared-state propagation).
     6. 200% system font: `04` heading, semester trailing, subject, and counts line all readable without clipping.
     7. Logcat/diagnostics across all steps: no `FATAL EXCEPTION`.
     3. **Last:** sign out from the Attendance tab → Today: `04` gone, numbering back to `01`–`03`, public signals unchanged, no crash.
   - Report hygiene: record counts and semester labels only — no tokens, no credential handling, no identity strings beyond synthetic-safe labels. Note explicitly which of check 1's two account cases (below-100 visible vs all-100 hidden) occurred.

## Risks carried into implementation (from spec, condensed)

- **Current-semester inference (highest risk):** no flag/range/format guarantee exists in code; numeric-max + last-fallback is a pinned guess, falsifiable only by device gate 1. At semester rollover the server may briefly return a new empty/partial semester (hidden, or a tiny-sample lowest such as 0 of 1) — fail-closed on empty is acceptable.
- **Inherited intake selection:** `refreshSummary` uses the first intake from `/student/courses`; for multi-intake accounts the whole summary may describe another intake. Pre-existing ceiling, not introduced here.
- **Expiry undiscoverable from Today:** expiry is learned only on the next attendance load/sign; a visible strip keeps showing the last summary until then, exactly like the Attendance tab's staleness model. No timer/polling in this slice.
- **Stale conflation:** Today's global "Showing saved data" notice is timetable-scoped while the strip may show earlier same-session attendance data with no age (none exists). Accepted for slice 1; the Attendance tab header remains the freshness source of truth.
- **Layout pop-in:** `04` appends below the checklist when the attendance load lands after first render (no placeholder by design); bottom placement keeps `01`–`03` unshifted.
- **Anomalous counts** (`absent > total`) render raw negative attended with `0.0%`, mirroring the tab; a device sighting means server-data trouble, not a strip bug.