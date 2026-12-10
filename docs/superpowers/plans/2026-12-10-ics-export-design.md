# ICS calendar export — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking. Issue #7.

**Goal:** From the Timetable tab only, export exactly the classes currently viewed (Week mode = all `classes`; Day mode = `visibleClasses`) as one local `.ics` file handed to the Android share sheet. One tap, one cache file in `cacheDir/apu-exports/`, `ACTION_SEND` with type `text/calendar` via a new `FileProvider`. No calendar-provider writes, no account access, no recurrence, no new screen/tab/route, no new network call, no new permission beyond the provider URI grant.

**Architecture:** One new pure file, `schedule/IcsCalendarBuilder.kt` (no Android imports, mirroring `profile/IntakeSearch.kt` and `daily.rs` parsing precedents), plus derived getters on `TimetableUiState` that the screen renders from (no ViewModel field, no persisted state). `TimetableScreen` gains a default-empty export callback and screen-level `remember` failure state. One small Android-side helper, `schedule/IcsShareHelper.kt`, writes the file and fires the chooser; `AppNavigation`'s existing Timetable route wiring supplies the real callback closing over the collected state and `LocalContext.current` (the `authState.otp` closing-over precedent in the same file). Task 3 adds the slice's only manifest/resource additions: one `<provider>` and `res/xml/file_paths.xml`. No Rust, no FFI/UDL change, no `BoardHeader` change.

**Tech Stack:** Kotlin, Jetpack Compose, JUnit4, Robolectric + Compose UI test (sdk 35).

**Spec:** `docs/superpowers/specs/2026-12-10-ics-export-design.md` (approved design, baseline `814369c`; follow it exactly — § references below are to that spec). Precedent plan format: `docs/superpowers/plans/2026-12-10-fuzzy-intake-search.md`.

## Global Constraints

- minSdk 24, compileSdk 37, targetSdk 36, Kotlin 2.4.21, Compose BOM 2026.09.00; do not change versions already pinned in `android/app/build.gradle.kts` (the one conditional exception — an explicit `androidx.core` line if and only if Task 3's compile-check proves it necessary — is pinned in Decision 6).
- No Rust/FFI change (`crates/`, `apu.udl`, generated `engine/apu_engine.kt` untouched), no new screen/tab/route/component, no new network call, no `CalendarContract`, no per-event insert intent, no recurrence anywhere, no changes to Quick Lookup, Rooms, Today, or Exams.
- Builder is Kotlin-only over the existing seven `TimetableClass` fields (`date, time, room, loc, module, lecturer, weekday`). It must never receive TP, intake, group, or student name — the pinned signature makes that a type-level impossibility (spec §5.4).
- Exact new UI strings, nothing else new (spec §5.7): button and chooser title `"Export calendar file"`; staleness warning `"This file will use saved data, which may be out of date."`; skipped-rows warning `"Some classes here have no usable date or time and will be left out of the file."`; failure notice `"Could not create the calendar file. Try again."`. No success copy, no classcodes, no HTTP codes, no ISO dates in any new string.
- Test and build commands run from the `android` directory with both env vars set, e.g. a single class: `cd android; $env:JAVA_HOME='C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot'; $env:ANDROID_HOME="$env:LOCALAPPDATA\Android\Sdk"; .\gradlew.bat testDebugUnitTest --tests "*IcsCalendarBuilderTest"`. Full suite after **every** task: same prefix, then `testDebugUnitTest assembleDebug`.
- Every task ends with its own commit carrying a `Refs #7` trailer. Do **not** close #7 in any commit, and do not push — the parent pushes after code review (see Verification).

## Decisions pinned before Task 1 (spec §9 + spec ambiguities resolved)

Do not re-litigate these during implementation; each is pinned here and covered by the tests named.

1. **Names (spec §9).** Builder: `android/app/src/main/java/com/bdhackers/aputui/schedule/IcsCalendarBuilder.kt`, `object IcsCalendarBuilder` in package `com.bdhackers.aputui.schedule`, with result types `IcsPartition(exportable, skippedCount)` and `IcsExport(text, exportedCount, skippedCount)` in the same file. Share helper: `schedule/IcsShareHelper.kt`, `object IcsShareHelper` with `fun shareCalendar(context: Context, content: String, fileName: String): Boolean`. Tests: `IcsCalendarBuilderTest` (plain JUnit4) and `IcsShareManifestTest` (Robolectric sdk 35), both in the flat `com.bdhackers.aputui` test package like their siblings. Builder API, exactly: `partition(classes, weekMonday): IcsPartition`, `build(classes, weekMonday, now: Instant): IcsExport`, `weekFileName(weekMonday)`, `dayFileName(date)`, `exportFileName(weekMonday, specificWeekday: String?)`.
2. **Builder literals the spec left open.** `PRODID:-//APChase//Timetable//EN` (spec §3 requires a PRODID but gives no literal; the golden test in Task 1 pins this one). `UID` = lowercase SHA-256 hex of the `distinctClasses` key fields joined with `|` after trim + `Locale.ENGLISH` lowercase, first 32 hex chars, suffixed `@apchase` (spec §5.4). Any literal hash in the golden test would have to be precomputed outside the repo, so Task 1's expected UID is produced by a test-local `expectedUid()` implementing the same formula independently, plus format/stability/change assertions (spec §7.1.8) — the formula is pinned, the wiring is what the golden test proves.
3. **Loading behaviour (spec §9): present-but-disabled, never hidden-for-loading.** The button renders whenever `state.room == null && state.calendarExportable.isNotEmpty()`, with `enabled = !state.loading` (spec §5.8's disabled option, using `enabled`, not `loading`, so semantics read "not available"). A loading state over cached classes therefore shows a disabled button; a loading state with nothing loaded is hidden by the empty rule, not by a loading rule. Task 2 pins this with `assertIsNotEnabled()` (precedent: `BoardActionTest.quietActionIsDisabledWhileLoading`, `AuthScreenTest`).
4. **Callback type deviates from spec §5.6's literal `() -> Unit` — resolved as `() -> Boolean = { false }`.** §5.6 simultaneously requires the failure notice to live in screen-level `remember` state and the catch-all to live in the share helper; a `Unit` callback gives the screen no way to learn the helper failed. The helper therefore catches everything and returns `Boolean` (`true` = chooser shown, `false` = failure, including `ActivityNotFoundException`); the screen translates that into its `remember` notice. The default-empty pattern is preserved (default `{ false }`, so an unwired tap honestly shows the failure notice instead of silently doing nothing). Cancelling the chooser is **not** a failure: `startActivity` returns normally, the helper returns `true`, and no notice appears (spec §7.4.8). This signature is introduced in Task 2 (screen-side), so Task 3 touches no screen signature.
5. **Failure-notice state and clearing.** `var exportFailed by remember(state.week, state.selectedDay, state.viewMode) { mutableStateOf(false) }` in `TimetableScreen` — keyed `remember`, so week/day/mode changes reset it with no `LaunchedEffect`. The click handler clears it first, then sets it from the callback result, which also satisfies §5.7's "cleared on next tap". Notice order directly above the button, top to bottom: staleness (Caution), skipped-rows (Caution), failure (Alert), button — the failure notice sits closest to the button it belongs to.
6. **`androidx.core` dependency ruling (spec §9), with build-file evidence: no explicit line is expected; a compile-check with a pinned fallback guards it.** Evidence gathered at plan time: `android/app/build.gradle.kts` declares dependencies inline (there is **no version catalog** — `android/gradle/` contains only `wrapper/`; `android/build.gradle.kts` pins only plugin versions). Its dependencies block has no `androidx.core` line, but `implementation("androidx.activity:activity-compose:1.13.0")` (line 61) resolves it transitively: the cached `activity-compose-1.13.0.pom` depends directly on `androidx.core:core-ktx:1.18.0`, and `activity-1.13.0` depends on `androidx.core` as well; `androidx.core` artifacts are present in the local Gradle cache. `FileProvider` lives in `androidx.core:core`, reached via `core-ktx`. Task 3 therefore starts from "no build-file change" and verifies by compiling (the targeted test run compiles main + test). **Fallback, only if compilation reports unresolved `FileProvider`:** add exactly `implementation("androidx.core:core-ktx:1.18.0")` immediately after the `activity-compose` line — that version is the one evidenced above, not invented. Do not add the line pre-emptively.
7. **`file_paths.xml` path correction (spec internal inconsistency, resolved).** Spec §5.5 says both `File(context.cacheDir, "apu-exports")` and `<cache-path name="exports" path="exports/" />`; those are incompatible — `path="exports/"` roots at `cacheDir/exports/`, so `getUriForFile` on `cache/apu-exports/<file>` would throw. The plan pins `path="apu-exports/"` (the `name` attribute is arbitrary and stays `"exports"`). Spec §7.3's test description ("a file under `cache/apu-exports`") confirms this reading.
8. **Range assertions (spec §7.2.2) go through state, not a callback parameter.** No state parameter is added to the callback: navigation already closes over the collected `timetableState` (the `attendanceState.otp` precedent in `AppNavigation.kt`'s Auth route), and the range itself is a `TimetableUiState` derivation. Task 2's Day-mode test therefore asserts `state.calendarViewedClasses` / `state.calendarExportable` directly and captures the same derivation inside the fake callback at tap time.
9. **Derived-getter surface.** `TimetableUiState` gains, in this order: `calendarWeekMonday: LocalDate?`, `calendarViewedClasses`, `calendarExportable`, `calendarSkippedCount`. The first two exist so navigation (Task 3) builds from exactly the rows the screen gated on, with no recomputation of the viewed range outside the state class. `calendarViewedClasses` is: all `classes` in Week mode or Day+All, else `visibleClasses` (spec §5.2 table — note Week mode must ignore a stale specific `selectedDay`, which plain `visibleClasses` would not). When `week` is blank/unparseable, `calendarWeekMonday` is null, `calendarExportable` is empty, and `calendarSkippedCount` is the viewed size (everything is unexportable without a Monday). Getters recompute per read, like `weekGroups`/`visibleClasses` already do; rows are small and nothing is memoised or persisted.
10. **Skipped-count definition.** Dedupe happens first (inside `partition`, via the existing `distinctClasses()`), so collapsed duplicates are never counted as skipped. Skipped = deduped rows whose date (portal form, then weekday fallback) or time (separator, either shape, end > start) fails to parse. Duplicate unparseable rows therefore count once. `partition.exportable` preserves deduped input order; sorting is an event-level step inside `build` only.
11. **Privacy test interpretation (spec §7.1.12).** The builder's inputs physically cannot carry TP/intake/group strings (seven fields, no identity parameter), so the test asserts sentinel identity strings never appear in output for a fixture that never supplies them, and the plan pins the guarantee as the reviewed signature itself. It is a regression lock on the signature, not a runtime filtering claim — the builder does not censor `module`/`lecturer` content (spec §5.4).
12. **Manifest/provider test honesty (spec §7.3).** Confirmed at plan time: no existing test under `android/app/src/test` references `PackageManager`, the manifest, or a provider (search returns only `AndroidManifest.xml` itself) — `IcsShareManifestTest` is a genuinely new pattern. `unitTests.isIncludeAndroidResources = true` (`build.gradle.kts` testOptions) gives Robolectric the merged manifest/resources. If Robolectric cannot honour `file_paths.xml` root resolution for `getUriForFile`, Task 3 keeps only the manifest-declaration assertions, removes the serving assertion with an explanatory class comment, and records provider serving as covered by the §7.4 device check — never fakes a pass.

## Review Focus

- Week mode and Day+All export the whole week; a specific day chip exports only that day. The file mirrors the list on screen in every case (spec §5.2).
- No `RRULE`/`RDATE`/`EXDATE` anywhere; events are the dated instances loaded. No `VTIMEZONE`, no floating times: UTC `Z` only, fixed −8h from APU wall time, correct across midnight/month boundaries.
- Re-exporting the identical class keeps its UID; a room/lecturer change changes it and may duplicate on re-import — accepted for v1 (spec §5.4), re-checked on device, never "fixed" by adding an edit flow in this slice.
- Button gating matrix (spec §5.8): hidden in room mode, hidden when the viewed range is empty or all-unparseable, disabled (not hidden) while loading, enabled-with-staleness-warning on saved data, `fromCache` alone never gates.
- Room mode, Rooms tab, and Quick Lookup are byte-for-byte unchanged and gain no export entry point.
- The generated file lands in sibling `cacheDir/apu-exports/`, never inside the engine cache `cacheDir/apu-tui` that `portal.rs` sweeps (precedent: `RustApuRepository.create`, `data/RustApuRepository.kt:169`).
- Any write/URI/share failure surfaces only as `"Could not create the calendar file. Try again."` — never a crash, never a stack trace; chooser cancel shows no failure copy.
- Output contains no TP, intake, group, or student name, because the builder signature cannot receive them.

---

### Task 1: Pure `IcsCalendarBuilder`

**Files:**
- Create: `android/app/src/main/java/com/bdhackers/aputui/schedule/IcsCalendarBuilder.kt`
- Test: `android/app/src/test/java/com/bdhackers/aputui/IcsCalendarBuilderTest.kt` (new)

**Interfaces:**
- Produces (package `com.bdhackers.aputui.schedule`, no Android imports):
  - `data class IcsPartition(val exportable: List<TimetableClass>, val skippedCount: Int)`
  - `data class IcsExport(val text: String?, val exportedCount: Int, val skippedCount: Int)` — `text` is null iff zero rows are exportable (never an empty `VCALENDAR`).
  - `object IcsCalendarBuilder` with `partition(classes, weekMonday)`, `build(classes, weekMonday, now)`, `weekFileName(weekMonday)`, `dayFileName(date)`, `exportFileName(weekMonday, specificWeekday: String?)`.
- Consumes: `List<TimetableClass>.distinctClasses()` (same package, `TimetableViewModel.kt:31-36` — no import needed) and the `daily.rs:113-152` parsing precedents: date `%a, %d-%b-%Y` then weekday offset from the week Monday; time split on `" - "`, `%H:%M` with `%I:%M %p` fallback, end > start required.

- [ ] **Step 1: Write the failing tests**

Create `IcsCalendarBuilderTest.kt` (plain JUnit4, no Robolectric; fixtures reuse the `TimetableViewModelTest`/`TimetableScreenTest` synthetic shapes — Mon 30-Nov-2026 `TEST101`, Wed 2-Dec-2026 `TEST102` — under `ics`-prefixed names so nothing shadows sibling fixtures):

```kotlin
package com.bdhackers.aputui

import com.bdhackers.aputui.engine.TimetableClass
import com.bdhackers.aputui.schedule.IcsCalendarBuilder
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IcsCalendarBuilderTest {
    private val weekMonday: LocalDate = LocalDate.of(2026, 11, 30)
    private val stamp: Instant = Instant.parse("2026-12-07T00:00:00Z")

    private fun klass(
        date: String = "Mon, 30-Nov-2026",
        time: String = "09:00 - 10:00",
        room: String = "TEST-ROOM",
        loc: String = "TEST-CAMPUS",
        module: String = "TEST101",
        lecturer: String = "Synthetic lecturer",
        weekday: String = "MON",
    ) = TimetableClass(date, time, room, loc, module, lecturer, weekday)

    private val icsMonday = klass()
    private val icsWednesday = klass(
        date = "Wed, 2-Dec-2026",
        time = "11:00 - 12:00",
        room = "TEST-ROOM-2",
        module = "TEST102",
        lecturer = "Another lecturer",
        weekday = "WED",
    )

    // Independent reimplementation of the spec §5.4 UID formula, used to
    // build golden expectations without hard-coding a precomputed hash.
    private fun expectedUid(klass: TimetableClass): String {
        val key = listOf(klass.date, klass.time, klass.module, klass.room, klass.loc, klass.lecturer, klass.weekday)
            .joinToString("|") { it.trim().lowercase(java.util.Locale.ENGLISH) }
        val hex = MessageDigest.getInstance("SHA-256")
            .digest(key.toByteArray(Charsets.UTF_8))
            .joinToString("") { byte -> "%02x".format(byte.toInt() and 0xFF) }
        return "${hex.substring(0, 32)}@apchase"
    }

    private fun veventCount(text: String): Int = text.split("BEGIN:VEVENT").size - 1

    private fun uidLines(text: String): List<String> =
        text.split("\r\n").filter { it.startsWith("UID:") }

    @Test
    fun goldenFileMatchesExpectedWeekText() {
        val export = IcsCalendarBuilder.build(listOf(icsWednesday, icsMonday), weekMonday, stamp)
        val expected = listOf(
            "BEGIN:VCALENDAR",
            "VERSION:2.0",
            "PRODID:-//APChase//Timetable//EN",
            "CALSCALE:GREGORIAN",
            "BEGIN:VEVENT",
            "UID:${expectedUid(icsMonday)}",
            "DTSTAMP:20261207T000000Z",
            "DTSTART:20261130T010000Z",
            "DTEND:20261130T020000Z",
            "SUMMARY:TEST101",
            "LOCATION:TEST-CAMPUS\\, Room TEST-ROOM",
            "DESCRIPTION:Lecturer Synthetic lecturer",
            "END:VEVENT",
            "BEGIN:VEVENT",
            "UID:${expectedUid(icsWednesday)}",
            "DTSTAMP:20261207T000000Z",
            "DTSTART:20261202T030000Z",
            "DTEND:20261202T040000Z",
            "SUMMARY:TEST102",
            "LOCATION:TEST-CAMPUS\\, Room TEST-ROOM-2",
            "DESCRIPTION:Lecturer Another lecturer",
            "END:VEVENT",
            "END:VCALENDAR",
        ).joinToString("\r\n") + "\r\n"

        assertEquals(expected, export.text)
        assertEquals(2, export.exportedCount)
        assertEquals(0, export.skippedCount)
    }

    @Test
    fun escapingCoversCommaSemicolonBackslashNewlineAndDropsControls() {
        val tricky = klass(module = "A,B;C\\D\nE\u0001F")
        val text = IcsCalendarBuilder.build(listOf(tricky), weekMonday, stamp).text
        assertNotNull(text)
        assertTrue(text!!.contains("SUMMARY:A\\,B\\;C\\\\D\\nEF"))
        assertFalse(text.contains("\u0001"))
        // No bare LF anywhere: every newline is part of a CRLF pair.
        assertFalse(text.replace("\r\n", "").contains("\n"))
    }

    @Test
    fun foldingNeverExceeds75OctetsAndNeverSplitsUtf8() {
        val longLecturer = "José — 李雷 ".repeat(12)
        val row = klass(module = "TEST101", lecturer = longLecturer.trim())
        val text = IcsCalendarBuilder.build(listOf(row), weekMonday, stamp).text!!
        val physical = text.split("\r\n")
        physical.forEach { line ->
            assertTrue(
                "line exceeds 75 octets: $line",
                line.toByteArray(Charsets.UTF_8).size <= 75,
            )
        }
        assertTrue(physical.any { it.startsWith(" ") })
        // Re-unfolding restores the logical DESCRIPTION line intact.
        val unfolded = text.replace("\r\n ", "")
        assertTrue(unfolded.contains("DESCRIPTION:Lecturer ${longLecturer.trim()}"))
    }

    @Test
    fun utcConversionRollsBackAcrossDayAndMonthBoundaries() {
        val row = klass(date = "Tue, 1-Dec-2026", time = "00:30 - 01:30", weekday = "TUE")
        val text = IcsCalendarBuilder.build(listOf(row), weekMonday, stamp).text!!
        assertTrue(text.contains("DTSTART:20261130T163000Z"))
        assertTrue(text.contains("DTEND:20261130T173000Z"))
    }

    @Test
    fun dateFallsBackToWeekdayOffsetAndBadDateIsSkipped() {
        val byWeekday = klass(date = "", weekday = "WED")
        val text = IcsCalendarBuilder.build(listOf(byWeekday), weekMonday, stamp).text!!
        assertTrue(text.contains("DTSTART:20261202T010000Z"))

        val bad = klass(date = "not-a-date", weekday = "FUNDAY")
        val partition = IcsCalendarBuilder.partition(listOf(byWeekday, bad), weekMonday)
        assertEquals(listOf(byWeekday), partition.exportable)
        assertEquals(1, partition.skippedCount)

        // Duplicates collapse before parsing, so they are not "skipped".
        val mixed = IcsCalendarBuilder.partition(
            listOf(byWeekday, bad, byWeekday.copy(module = " test101 ")),
            weekMonday,
        )
        assertEquals(1, mixed.exportable.size)
        assertEquals(1, mixed.skippedCount)
    }

    @Test
    fun timeShapesParseAndBadRangesAreSkipped() {
        val shapes = listOf(
            "9:00 - 10:00" to "DTSTART:20261130T010000Z",
            "09:00 - 10:00" to "DTSTART:20261130T010000Z",
            "9:00 AM - 10:00 AM" to "DTSTART:20261130T010000Z",
            "12:00 PM - 1:00 PM" to "DTSTART:20261130T040000Z",
        )
        shapes.forEach { (time, expectedStart) ->
            val text = IcsCalendarBuilder.build(listOf(klass(time = time)), weekMonday, stamp).text
            assertNotNull("time shape should parse: $time", text)
            assertTrue(text!!.contains(expectedStart))
        }

        listOf("10:00 - 09:00", "09:00 - 09:00", "09:00", "TBA").forEach { time ->
            val partition = IcsCalendarBuilder.partition(listOf(klass(time = time)), weekMonday)
            assertEquals("time should skip: $time", 0, partition.exportable.size)
            assertEquals(1, partition.skippedCount)
        }
    }

    @Test
    fun duplicateRowsCollapseButDifferentRoomStaysSeparate() {
        val variant = icsMonday.copy(module = " test101 ", room = "test-room", loc = "TEST-CAMPUS ")
        val collapsed = IcsCalendarBuilder.build(listOf(icsMonday, variant), weekMonday, stamp).text!!
        assertEquals(1, veventCount(collapsed))

        val otherRoom = icsMonday.copy(room = "TEST-ROOM-9", lecturer = "Another lecturer")
        val separate = IcsCalendarBuilder.build(listOf(icsMonday, otherRoom), weekMonday, stamp).text!!
        assertEquals(2, veventCount(separate))
        val uids = uidLines(separate)
        assertEquals(2, uids.size)
        assertTrue(uids[0] != uids[1])
    }

    @Test
    fun uidIsStableAndChangesWithKeyFields() {
        val first = IcsCalendarBuilder.build(listOf(icsMonday), weekMonday, stamp).text!!
        val second = IcsCalendarBuilder.build(listOf(icsMonday), weekMonday, stamp).text!!
        assertEquals(uidLines(first), uidLines(second))
        assertTrue(uidLines(first).single().matches(Regex("UID:[0-9a-f]{32}@apchase")))
        assertTrue(uidLines(first).single().length <= 75)

        val changed = IcsCalendarBuilder.build(
            listOf(icsMonday.copy(lecturer = "Someone else")),
            weekMonday,
            stamp,
        ).text!!
        assertTrue(uidLines(first).single() != uidLines(changed).single())
    }

    @Test
    fun eventsAreSortedChronologically() {
        val mondayAfternoon = klass(time = "14:00 - 15:00", module = "TEST103", room = "TEST-ROOM-3")
        val text = IcsCalendarBuilder.build(
            listOf(icsWednesday, mondayAfternoon, icsMonday),
            weekMonday,
            stamp,
        ).text!!
        val starts = text.split("\r\n").filter { it.startsWith("DTSTART:") }
        assertEquals(
            listOf(
                "DTSTART:20261130T010000Z",
                "DTSTART:20261130T060000Z",
                "DTSTART:20261202T030000Z",
            ),
            starts,
        )
    }

    @Test
    fun emptyAndAllUnparseableReturnNoText() {
        val empty = IcsCalendarBuilder.build(emptyList(), weekMonday, stamp)
        assertNull(empty.text)
        assertEquals(0, empty.exportedCount)
        assertEquals(0, empty.skippedCount)

        val bad = IcsCalendarBuilder.build(
            listOf(klass(date = "not-a-date", weekday = "XXX", time = "TBA")),
            weekMonday,
            stamp,
        )
        assertNull(bad.text)
        assertEquals(0, bad.exportedCount)
        assertEquals(1, bad.skippedCount)
    }

    @Test
    fun fileNamesUseWeekAndDayFormsWithoutIsoDates() {
        val monday7Dec = LocalDate.of(2026, 12, 7)
        assertEquals(
            "apu-timetable-week-of-7-dec-2026.ics",
            IcsCalendarBuilder.weekFileName(monday7Dec),
        )
        assertEquals(
            "apu-timetable-9-dec-2026.ics",
            IcsCalendarBuilder.dayFileName(LocalDate.of(2026, 12, 9)),
        )
        assertEquals(
            "apu-timetable-week-of-7-dec-2026.ics",
            IcsCalendarBuilder.exportFileName(monday7Dec, null),
        )
        assertEquals(
            "apu-timetable-9-dec-2026.ics",
            IcsCalendarBuilder.exportFileName(monday7Dec, "WED"),
        )
        assertEquals(
            "apu-timetable-week-of-7-dec-2026.ics",
            IcsCalendarBuilder.exportFileName(monday7Dec, "bogus"),
        )
        listOf(
            IcsCalendarBuilder.weekFileName(monday7Dec),
            IcsCalendarBuilder.dayFileName(LocalDate.of(2026, 12, 9)),
        ).forEach { name ->
            assertFalse(name.contains(" "))
            assertFalse(name.contains("2026-12"))
        }
    }

    @Test
    fun builderOutputContainsNoIdentityStringsBeyondItsInputs() {
        // The builder signature (classes, weekMonday, now) cannot receive
        // TP/intake/group values; this locks that in as a regression test.
        val text = IcsCalendarBuilder.build(listOf(icsMonday, icsWednesday), weekMonday, stamp).text!!
        listOf("TP-TEST-NUMBER", "INTAKE-TEST", "GROUP-TEST").forEach { sentinel ->
            assertFalse(text.contains(sentinel))
        }
    }

    @Test
    fun blankModuleRoomAndLecturerOmitOptionalProperties() {
        val bare = klass(room = "", loc = "", module = "", lecturer = "")
        val text = IcsCalendarBuilder.build(listOf(bare), weekMonday, stamp).text!!
        assertTrue(text.contains("SUMMARY:Untitled class"))
        assertFalse(text.split("\r\n").any { it.startsWith("LOCATION:") })
        assertFalse(text.split("\r\n").any { it.startsWith("DESCRIPTION:") })
    }

    @Test
    fun locationDeduplicatesRoomWhenLocAlreadyNamesIt() {
        val row = klass(loc = "Room TEST-ROOM")
        val text = IcsCalendarBuilder.build(listOf(row), weekMonday, stamp).text!!
        assertTrue(text.contains("LOCATION:Room TEST-ROOM\r\n"))
    }
}
```

Note: the last two tests pin spec §5.4 corners the §7.1 list touches only implicitly (the `"Untitled class"` screen fallback and case-insensitive location dedupe) — keep them; they cost nothing and lock the mapping.

- [ ] **Step 2: Run the tests to verify they fail**

Run: `cd android; $env:JAVA_HOME='C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot'; $env:ANDROID_HOME="$env:LOCALAPPDATA\Android\Sdk"; .\gradlew.bat testDebugUnitTest --tests "*IcsCalendarBuilderTest"`.
Expected: FAIL at test compilation — unresolved `IcsCalendarBuilder` (the file does not exist yet). That is the red state for a new-file task.

- [ ] **Step 3: Implement the builder**

Create `IcsCalendarBuilder.kt` exactly as follows. Notes on the non-obvious lines: `distinctClasses()` is same-package, no import; UID hex formats each byte unsigned (`byte.toInt() and 0xFF`) so negative bytes cannot widen; folding iterates Unicode code points and measures each character's UTF-8 length, so a multi-byte sequence (or a surrogate pair) is never split, the continuation space counts toward the 75, and CR/LF/CRLF in source text collapse to a single literal `\n` during escaping (before folding); the 12-hour form is tried on the uppercased value so `9:00 am` also parses; both the portal-date formatter and filename slug use `Locale.ENGLISH`.

```kotlin
package com.bdhackers.aputui.schedule

import com.bdhackers.aputui.engine.TimetableClass
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

data class IcsPartition(
    val exportable: List<TimetableClass>,
    val skippedCount: Int,
)

data class IcsExport(
    val text: String?,
    val exportedCount: Int,
    val skippedCount: Int,
)

object IcsCalendarBuilder {
    private val APU_OFFSET = ZoneOffset.ofHours(8)
    private val PORTAL_DATE_FORMAT = DateTimeFormatter.ofPattern("EEE, d-MMM-yyyy", Locale.ENGLISH)
    private val TIME_24_FORMAT = DateTimeFormatter.ofPattern("H:mm", Locale.ENGLISH)
    private val TIME_12_FORMAT = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)
    private val UTC_FORMAT =
        DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'", Locale.ENGLISH).withZone(ZoneOffset.UTC)
    private val FILE_DATE_FORMAT = DateTimeFormatter.ofPattern("d-MMM-yyyy", Locale.ENGLISH)
    private const val MAX_OCTETS = 75

    private val WEEKDAY_OFFSETS = mapOf(
        "MON" to 0, "TUE" to 1, "WED" to 2, "THU" to 3, "FRI" to 4, "SAT" to 5, "SUN" to 6,
    )

    private data class ParsedEvent(
        val klass: TimetableClass,
        val start: Instant,
        val end: Instant,
        val summary: String,
        val location: String,
        val description: String?,
    )

    fun partition(classes: List<TimetableClass>, weekMonday: LocalDate): IcsPartition {
        val exportable = mutableListOf<TimetableClass>()
        var skipped = 0
        for (klass in classes.distinctClasses()) {
            if (parseEvent(klass, weekMonday) != null) exportable += klass else skipped++
        }
        return IcsPartition(exportable, skipped)
    }

    fun build(classes: List<TimetableClass>, weekMonday: LocalDate, now: Instant): IcsExport {
        val partition = partition(classes, weekMonday)
        if (partition.exportable.isEmpty()) return IcsExport(null, 0, partition.skippedCount)
        val events = partition.exportable.mapNotNull { parseEvent(it, weekMonday) }
            .sortedWith(
                compareBy<ParsedEvent> { it.start }
                    .thenBy { it.end }
                    .thenBy { it.summary.lowercase(Locale.ENGLISH) }
                    .thenBy { it.location.lowercase(Locale.ENGLISH) },
            )
        val stampText = UTC_FORMAT.format(now)
        val lines = mutableListOf(
            "BEGIN:VCALENDAR",
            "VERSION:2.0",
            "PRODID:-//APChase//Timetable//EN",
            "CALSCALE:GREGORIAN",
        )
        for (event in events) {
            lines += "BEGIN:VEVENT"
            lines += "UID:${uidFor(event.klass)}"
            lines += "DTSTAMP:$stampText"
            lines += "DTSTART:${UTC_FORMAT.format(event.start)}"
            lines += "DTEND:${UTC_FORMAT.format(event.end)}"
            lines += "SUMMARY:${escapeText(event.summary)}"
            if (event.location.isNotEmpty()) lines += "LOCATION:${escapeText(event.location)}"
            if (event.description != null) lines += "DESCRIPTION:${escapeText(event.description)}"
            lines += "END:VEVENT"
        }
        lines += "END:VCALENDAR"
        val text = lines.flatMap { foldLine(it) }.joinToString("\r\n") + "\r\n"
        return IcsExport(text, events.size, partition.skippedCount)
    }

    fun weekFileName(weekMonday: LocalDate): String =
        "apu-timetable-week-of-${fileSlug(weekMonday)}.ics"

    fun dayFileName(date: LocalDate): String =
        "apu-timetable-${fileSlug(date)}.ics"

    fun exportFileName(weekMonday: LocalDate, specificWeekday: String?): String {
        val offset = specificWeekday?.let { WEEKDAY_OFFSETS[it.trim().uppercase(Locale.ENGLISH)] }
        return if (offset == null) {
            weekFileName(weekMonday)
        } else {
            dayFileName(weekMonday.plusDays(offset.toLong()))
        }
    }

    private fun fileSlug(date: LocalDate): String =
        date.format(FILE_DATE_FORMAT).lowercase(Locale.ENGLISH)

    private fun parseEvent(klass: TimetableClass, weekMonday: LocalDate): ParsedEvent? {
        val date = runCatching { LocalDate.parse(klass.date.trim(), PORTAL_DATE_FORMAT) }.getOrNull()
            ?: WEEKDAY_OFFSETS[klass.weekday.trim().uppercase(Locale.ENGLISH)]
                ?.let { weekMonday.plusDays(it.toLong()) }
            ?: return null
        val parts = klass.time.split(" - ")
        if (parts.size != 2) return null
        val startTime = parseClockTime(parts[0]) ?: return null
        val endTime = parseClockTime(parts[1]) ?: return null
        if (!endTime.isAfter(startTime)) return null
        val lecturer = klass.lecturer.trim()
        return ParsedEvent(
            klass = klass,
            start = LocalDateTime.of(date, startTime).atOffset(APU_OFFSET).toInstant(),
            end = LocalDateTime.of(date, endTime).atOffset(APU_OFFSET).toInstant(),
            summary = klass.module.trim().ifEmpty { "Untitled class" },
            location = locationFor(klass),
            description = if (lecturer.isEmpty()) null else "Lecturer $lecturer",
        )
    }

    private fun locationFor(klass: TimetableClass): String {
        val loc = klass.loc.trim()
        val room = klass.room.trim()
        val roomPart = if (room.isEmpty()) null else "Room $room"
        val parts = listOfNotNull(loc.takeIf { it.isNotEmpty() }, roomPart)
        return parts.distinctBy { it.lowercase(Locale.ENGLISH) }.joinToString(", ")
    }

    private fun parseClockTime(value: String): LocalTime? {
        val trimmed = value.trim()
        runCatching { LocalTime.parse(trimmed, TIME_24_FORMAT) }.getOrNull()?.let { return it }
        return runCatching { LocalTime.parse(trimmed.uppercase(Locale.ENGLISH), TIME_12_FORMAT) }.getOrNull()
    }

    private fun uidFor(klass: TimetableClass): String {
        val key = listOf(klass.date, klass.time, klass.module, klass.room, klass.loc, klass.lecturer, klass.weekday)
            .joinToString("|") { it.trim().lowercase(Locale.ENGLISH) }
        val hex = MessageDigest.getInstance("SHA-256")
            .digest(key.toByteArray(Charsets.UTF_8))
            .joinToString("") { byte -> "%02x".format(byte.toInt() and 0xFF) }
        return "${hex.substring(0, 32)}@apchase"
    }

    private fun escapeText(value: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < value.length) {
            when (val ch = value[i]) {
                '\\' -> { out.append("\\\\"); i++ }
                '\r' -> {
                    out.append("\\n")
                    i++
                    if (i < value.length && value[i] == '\n') i++
                }
                '\n' -> { out.append("\\n"); i++ }
                ',' -> { out.append("\\,"); i++ }
                ';' -> { out.append("\\;"); i++ }
                else -> {
                    if (ch.code >= 0x20) out.append(ch)
                    i++
                }
            }
        }
        return out.toString()
    }

    private fun foldLine(line: String): List<String> {
        val physical = mutableListOf<String>()
        var current = StringBuilder()
        var currentOctets = 0
        for (codePoint in line.codePoints().toArray()) {
            val ch = String(Character.toChars(codePoint))
            val octets = ch.toByteArray(Charsets.UTF_8).size
            if (currentOctets + octets > MAX_OCTETS) {
                physical += current.toString()
                current = StringBuilder(" ")
                currentOctets = 1
            }
            current.append(ch)
            currentOctets += octets
        }
        physical += current.toString()
        return physical
    }
}
```

Deliberately not in the builder: any `RRULE`, `VTIMEZONE`, `STATUS`/`TRANSP`/alarms, any Android import, any clock read (`now` is a parameter). Do not "improve" the 12-hour shape beyond `h:mm a` — `9:00AM` without a space stays unparseable and is counted as skipped; that matches the pinned shapes in spec §5.3.

- [ ] **Step 4: Run the tests to verify they pass, then the full suite**

Run targeted: `cd android; $env:JAVA_HOME='C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot'; $env:ANDROID_HOME="$env:LOCALAPPDATA\Android\Sdk"; .\gradlew.bat testDebugUnitTest --tests "*IcsCalendarBuilderTest"`.
Expected: PASS — all §7.1 items 1–12 (plus the two §5.4 corner tests).

Run full: `cd android; $env:JAVA_HOME='C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot'; $env:ANDROID_HOME="$env:LOCALAPPDATA\Android\Sdk"; .\gradlew.bat testDebugUnitTest assembleDebug`.
Expected: PASS — full pre-existing suite unchanged (this task touches no existing file).

- [ ] **Step 5: Commit**

```
feat(schedule): add pure ICS calendar builder

Refs #7
```

---

### Task 2: Exportable state derivations + Timetable button, notices, and gates

**Files:**
- Modify: `android/app/src/main/java/com/bdhackers/aputui/schedule/TimetableViewModel.kt` (derived getters on `TimetableUiState` only — no ViewModel logic change)
- Modify: `android/app/src/main/java/com/bdhackers/aputui/schedule/TimetableScreen.kt` (callback parameter, failure `remember`, export block)
- Test: `android/app/src/test/java/com/bdhackers/aputui/TimetableScreenTest.kt` (extend `render()` helper; add tests)

**Interfaces:**
- Consumes: `IcsCalendarBuilder.partition` from Task 1 (same package — no import in either file).
- Produces: `TimetableUiState.calendarWeekMonday`, `calendarViewedClasses`, `calendarExportable`, `calendarSkippedCount`; `TimetableScreen(onExportCalendar: () -> Boolean = { false })`. Task 3 wires the real callback; until then the default shows the failure notice if tapped, which is honest.

- [ ] **Step 1: Write the failing tests**

In `TimetableScreenTest.kt`, add two imports after the existing `androidx.compose.ui.test.assertCountEquals` import (keep the file's alphabetical block): `import androidx.compose.ui.test.assertIsEnabled` and `import androidx.compose.ui.test.assertIsNotEnabled` (both precedented in `AuthScreenTest`/`BoardActionTest`).

Thread the callback through the private `render()` helper — change its signature tail and its `TimetableScreen(...)` call:

```kotlin
    private fun render(
        state: TimetableUiState,
        onRefresh: () -> Unit = {},
        onPreviousWeek: () -> Unit = {},
        onNextWeek: () -> Unit = {},
        onSelectDay: (String) -> Unit = {},
        onSelectViewMode: (TimetableViewMode) -> Unit = {},
        onOpenRoom: (String, String) -> Unit = { _, _ -> },
        onCloseRoom: () -> Unit = {},
        onExportCalendar: () -> Boolean = { false },
        now: OffsetDateTime = this.now,
    ) {
        composeRule.setContent {
            ApuCompanionTheme {
                TimetableScreen(
                    state = state,
                    onRefresh = onRefresh,
                    onPreviousWeek = onPreviousWeek,
                    onNextWeek = onNextWeek,
                    onSelectDay = onSelectDay,
                    onSelectViewMode = onSelectViewMode,
                    onOpenRoom = onOpenRoom,
                    onCloseRoom = onCloseRoom,
                    onExportCalendar = onExportCalendar,
                    now = now,
                )
            }
        }
    }
```

(Replace the existing helper wholesale with the above; every pre-existing call site still compiles because the new parameter has a default.)

Then add these tests inside `TimetableScreenTest`, before the `render` helper (fixtures `populatedState`, `mondayClass`, `wednesdayClass`, `roomModeState` already exist at file bottom; `populatedState` is week `2026-11-30`, Day mode, `ALL_DAYS`, two parseable classes):

```kotlin
    @Test
    fun exportButtonShownEnabledAndTapFiresOnceInWeekMode() {
        var calls = 0
        render(
            populatedState.copy(viewMode = TimetableViewMode.Week),
            onExportCalendar = { calls += 1; true },
        )

        composeRule.onNodeWithText("Export calendar file")
            .assertIsDisplayed()
            .assertIsEnabled()
            .performClick()
        assertEquals(1, calls)
    }

    @Test
    fun exportButtonInDayModeCoversOnlyTheViewedDay() {
        val state = populatedState.copy(selectedDay = "WED")
        var calls = 0
        var captured: List<TimetableClass>? = null
        render(
            state,
            onExportCalendar = { calls += 1; captured = state.calendarExportable; true },
        )

        // The range is a state derivation (Decision 8): assert it directly.
        assertEquals(listOf(wednesdayClass), state.calendarViewedClasses)
        assertEquals(listOf(wednesdayClass), state.calendarExportable)
        assertEquals(0, state.calendarSkippedCount)

        composeRule.onNodeWithText("Export calendar file").assertIsDisplayed().performClick()
        assertEquals(1, calls)
        assertEquals(listOf(wednesdayClass), captured)
    }

    @Test
    fun exportButtonAbsentWhenViewedRangeIsEmpty() {
        render(populatedState.copy(classes = emptyList(), fromCache = false, refreshedAt = null))

        composeRule.onAllNodesWithText("Export calendar file").assertCountEquals(0)
    }

    @Test
    fun exportButtonDisabledButShownWhileLoading() {
        render(populatedState.copy(loading = true))

        composeRule.onNodeWithText("Export calendar file")
            .assertIsDisplayed()
            .assertIsNotEnabled()
    }

    @Test
    fun exportButtonAbsentInRoomMode() {
        render(roomModeState)

        composeRule.onAllNodesWithText("Export calendar file").assertCountEquals(0)
        composeRule.onNodeWithText("Show all classes").assertIsDisplayed()
    }

    @Test
    fun staleExportShowsSavedDataWarningAboveEnabledButton() {
        render(populatedState.copy(stale = true, hasSavedData = true))

        composeRule.onNodeWithText("This file will use saved data, which may be out of date.")
            .assertIsDisplayed()
        composeRule.onNodeWithText("Export calendar file").assertIsEnabled()
    }

    @Test
    fun offlineExportShowsSavedDataWarningAboveEnabledButton() {
        render(populatedState.copy(offline = true, hasSavedData = true))

        composeRule.onNodeWithText("This file will use saved data, which may be out of date.")
            .assertIsDisplayed()
        composeRule.onNodeWithText("Export calendar file").assertIsEnabled()
    }

    @Test
    fun skippedRowsWarningShownWhenSomeViewedRowsAreUnparseable() {
        val bad = wednesdayClass.copy(date = "not-a-date", weekday = "XXX", time = "TBA")
        render(populatedState.copy(classes = listOf(mondayClass, bad)))

        composeRule.onNodeWithText(
            "Some classes here have no usable date or time and will be left out of the file.",
        ).assertIsDisplayed()
        composeRule.onNodeWithText("Export calendar file").assertIsDisplayed()
    }

    @Test
    fun exportButtonAndNoticesAbsentWhenEveryViewedRowIsUnparseable() {
        val bad = mondayClass.copy(date = "not-a-date", weekday = "XXX", time = "TBA")
        render(populatedState.copy(classes = listOf(bad)))

        composeRule.onAllNodesWithText("Export calendar file").assertCountEquals(0)
        composeRule.onAllNodesWithText(
            "Some classes here have no usable date or time and will be left out of the file.",
        ).assertCountEquals(0)
    }

    @Test
    fun exportButtonKeeps48DpAtDoubleFontScale() {
        composeRule.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(LocalDensity.current.density, 2f),
            ) {
                ApuCompanionTheme {
                    TimetableScreen(
                        state = populatedState,
                        onRefresh = {},
                        onPreviousWeek = {},
                        onNextWeek = {},
                        onSelectDay = {},
                        onExportCalendar = { true },
                        now = now,
                    )
                }
            }
        }

        composeRule.onNodeWithText("Export calendar file")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun exportFailureNoticeShowsWhenCallbackReturnsFalseAndClearsOnNextTap() {
        var succeed = false
        var calls = 0
        render(populatedState, onExportCalendar = { calls += 1; succeed })

        composeRule.onNodeWithText("Export calendar file").performClick()
        composeRule.onNodeWithText("Could not create the calendar file. Try again.")
            .assertIsDisplayed()

        succeed = true
        composeRule.onNodeWithText("Export calendar file").performClick()
        composeRule.onAllNodesWithText("Could not create the calendar file. Try again.")
            .assertCountEquals(0)
        assertEquals(2, calls)
    }

    @Test
    fun exportFailureNoticeClearsWhenDayChanges() {
        var state by mutableStateOf(populatedState)
        composeRule.setContent {
            ApuCompanionTheme {
                TimetableScreen(
                    state = state,
                    onRefresh = {},
                    onPreviousWeek = {},
                    onNextWeek = {},
                    onSelectDay = {},
                    onExportCalendar = { false },
                    now = now,
                )
            }
        }

        composeRule.onNodeWithText("Export calendar file").performClick()
        composeRule.onNodeWithText("Could not create the calendar file. Try again.")
            .assertIsDisplayed()

        composeRule.runOnUiThread { state = populatedState.copy(selectedDay = "WED") }
        composeRule.waitForIdle()

        composeRule.onAllNodesWithText("Could not create the calendar file. Try again.")
            .assertCountEquals(0)
    }
```

These cover spec §7.2 items 1–8 (item 2 via Decision 8's state assertions; item 4 pins Decision 3; item 8 reuses the `increasedFontScaleKeepsDetailsAndTargetsAtLeast48dp` pattern at `TimetableScreenTest` — the button sits in the fixed header column above the `LazyColumn`, so no `performScrollTo()` is needed; add it only if the run shows the node below the fold). The last two tests pin the failure-notice half of §5.7/§5.6.

- [ ] **Step 2: Run the tests to verify they fail**

Run: `cd android; $env:JAVA_HOME='C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot'; $env:ANDROID_HOME="$env:LOCALAPPDATA\Android\Sdk"; .\gradlew.bat testDebugUnitTest --tests "*TimetableScreenTest"`.
Expected: FAIL — first at compilation (unresolved `onExportCalendar` / `calendarExportable`); that is the red state. (If a stub signature is added to reach behavioural red first, the new tests fail on "Export calendar file" not found while pre-existing tests still pass — either red is acceptable, but do not proceed on green.)

- [ ] **Step 3: Implement the state derivations + screen block**

In `TimetableViewModel.kt`, add these getters inside `TimetableUiState` immediately after the `weekGroups` getter (anchor: the closing of `weekGroups`, just before the data-class closing brace). No new imports: `LocalDate`, `Locale`, `TimetableClass` are already imported and `IcsCalendarBuilder` is same-package.

```kotlin
    /** Monday of the shown week, or null when [week] is blank/unparseable. */
    val calendarWeekMonday: LocalDate?
        get() = runCatching { LocalDate.parse(week) }.getOrNull()

    /** Rows an export would offer right now: all classes in Week/Day+All, else the day-filtered rows. */
    val calendarViewedClasses: List<TimetableClass>
        get() = if (viewMode == TimetableViewMode.Week || selectedDay == ALL_DAYS) {
            classes
        } else {
            visibleClasses
        }

    val calendarExportable: List<TimetableClass>
        get() {
            val monday = calendarWeekMonday ?: return emptyList()
            return IcsCalendarBuilder.partition(calendarViewedClasses, monday).exportable
        }

    val calendarSkippedCount: Int
        get() {
            val monday = calendarWeekMonday ?: return calendarViewedClasses.size
            return IcsCalendarBuilder.partition(calendarViewedClasses, monday).skippedCount
        }
```

In `TimetableScreen.kt`:

1. Imports: after `import androidx.compose.runtime.Composable` add exactly:
   `import androidx.compose.runtime.getValue`, `import androidx.compose.runtime.mutableStateOf`, `import androidx.compose.runtime.remember`, `import androidx.compose.runtime.setValue`. (`BoardNotice`, `BoardTone`, `BoardAction`, `BoardActionVariant` are already imported.)
2. Signature: add `onExportCalendar: () -> Boolean = { false },` after `onCloseRoom: () -> Unit = {},` and before `now:` — last callback before `now`, so even any positional caller is unaffected (all current callers use named arguments anyway).
3. State: immediately after the `BackHandler(...)` line add:
   `var exportFailed by remember(state.week, state.selectedDay, state.viewMode) { mutableStateOf(false) }`
4. UI block: insert **after** the `if (state.room == null) { ... }` block containing Previous/Next week and the Day/Week filter rows, and **before** the `if (state.room != null) {` day-chips block (spec §5.1 placement: directly below the filter row, above the day chips/list):

```kotlin
        if (state.room == null && state.calendarExportable.isNotEmpty()) {
            if (state.hasSavedData && (state.stale || state.offline)) {
                BoardNotice(
                    message = "This file will use saved data, which may be out of date.",
                    tone = BoardTone.Caution,
                )
            }
            if (state.calendarSkippedCount > 0) {
                BoardNotice(
                    message = "Some classes here have no usable date or time and will be left out of the file.",
                    tone = BoardTone.Caution,
                )
            }
            if (exportFailed) {
                BoardNotice(
                    message = "Could not create the calendar file. Try again.",
                    tone = BoardTone.Alert,
                )
            }
            BoardAction(
                label = "Export calendar file",
                onClick = {
                    exportFailed = false
                    exportFailed = !onExportCalendar()
                },
                variant = BoardActionVariant.Quiet,
                enabled = !state.loading,
            )
        }
```

The notices live inside the `calendarExportable.isNotEmpty()` gate on purpose: an all-unparseable range hides the button and both warnings together (pinned by `exportButtonAndNoticesAbsentWhenEveryViewedRowIsUnparseable`). Do not add success copy, do not move the block into the filter-row `Row`, and do not touch the top stale/offline/error notice — the staleness warning above the button is additional to it (spec §5.8).

- [ ] **Step 4: Run the tests to verify they pass, then the full suite**

Run targeted: `cd android; $env:JAVA_HOME='C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot'; $env:ANDROID_HOME="$env:LOCALAPPDATA\Android\Sdk"; .\gradlew.bat testDebugUnitTest --tests "*TimetableScreenTest"`.
Expected: PASS — all pre-existing tests plus the 11 new ones. (Existing tests render through the updated `render()` helper or pass named arguments; none taps the export button.)

Run full: `cd android; $env:JAVA_HOME='C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot'; $env:ANDROID_HOME="$env:LOCALAPPDATA\Android\Sdk"; .\gradlew.bat testDebugUnitTest assembleDebug`.
Expected: PASS — including `TimetableViewModelTest` (state derivations are additive only) and `NavigationTest` (the new parameter has a default, so `AppNavigation` still compiles unchanged until Task 3).

- [ ] **Step 5: Commit**

```
feat(schedule): add timetable calendar export button

Refs #7
```

---

### Task 3: Share helper, FileProvider manifest wiring, and navigation callback

**Files:**
- Create: `android/app/src/main/java/com/bdhackers/aputui/schedule/IcsShareHelper.kt`
- Create: `android/app/src/main/res/xml/file_paths.xml`
- Modify: `android/app/src/main/AndroidManifest.xml` (one `<provider>` inside `<application>`)
- Modify: `android/app/src/main/java/com/bdhackers/aputui/navigation/AppNavigation.kt` (Timetable route wiring only)
- Modify (conditional, Decision 6 fallback only): `android/app/build.gradle.kts`
- Test: `android/app/src/test/java/com/bdhackers/aputui/IcsShareManifestTest.kt` (new)

**Interfaces:**
- Consumes: Task 2's `onExportCalendar: () -> Boolean`, `TimetableUiState.calendarViewedClasses` / `calendarWeekMonday`; Task 1's `IcsCalendarBuilder.build` / `exportFileName`.
- Produces: `IcsShareHelper.shareCalendar(context, content, fileName): Boolean` — never throws; `true` iff the chooser was shown. The Task 2 screen turns `false` into the failure notice.

- [ ] **Step 1: Write the failing provider test**

Create `IcsShareManifestTest.kt` (Robolectric sdk 35, matching `TimetableScreenTest`'s runner/config style; `ApplicationProvider` is available via the existing `androidx.test.ext:junit` test dependency):

```kotlin
package com.bdhackers.aputui

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class IcsShareManifestTest {
    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    @Test
    fun manifestDeclaresPrivateFileProviderForExports() {
        val info = context.packageManager.getProviderInfo(
            ComponentName(context.packageName, FileProvider::class.java.name),
            PackageManager.GET_META_DATA,
        )
        assertEquals("${context.packageName}.fileprovider", info.authority)
        assertFalse(info.exported)
        assertTrue(info.grantUriPermissions)
    }

    @Test
    fun fileProviderServesCacheExportsAndRejectsPathsOutsideRoots() {
        val exportsDir = File(context.cacheDir, "apu-exports").apply { mkdirs() }
        val file = File(exportsDir, "apu-timetable-week-of-30-nov-2026.ics")
            .apply { writeText("BEGIN:VCALENDAR\r\n", Charsets.UTF_8) }

        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file,
        )
        assertEquals("content", uri.scheme)
        assertEquals("${context.packageName}.fileprovider", uri.authority)

        val outside = File(context.cacheDir, "apu-tui/engine-cache.json")
        assertThrows(IllegalArgumentException::class.java) {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outside)
        }
    }
}
```

- [ ] **Step 2: Run the test to verify it fails; run the core-dependency compile-check**

Run: `cd android; $env:JAVA_HOME='C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot'; $env:ANDROID_HOME="$env:LOCALAPPDATA\Android\Sdk"; .\gradlew.bat testDebugUnitTest --tests "*IcsShareManifestTest"`.
Expected: FAIL — `manifestDeclaresPrivateFileProviderForExports` throws `PackageManager.NameNotFoundException` (no provider declared yet). Note whether the test *compiles*: compilation resolving `androidx.core.content.FileProvider` is itself the Decision 6 check — expected outcome is that it compiles via transitive `core-ktx` from `activity-compose:1.13.0`, and `android/app/build.gradle.kts` stays untouched.

Fallback (only on an unresolved-`FileProvider` compile error): add `implementation("androidx.core:core-ktx:1.18.0")` immediately after the `activity-compose` line in `android/app/build.gradle.kts`, then re-run this step. The version is pinned by Decision 6's evidence; do not pick a newer one. (Diagnostic if wanted: `.\gradlew.bat :app:dependencies --configuration debugRuntimeClasspath` and search for `androidx.core` — record the resolved version in the commit body if this path is taken.)

- [ ] **Step 3: Implement file_paths, manifest provider, share helper, navigation wiring**

1. Create `android/app/src/main/res/xml/file_paths.xml` (`res/xml/` currently holds only the two backup-rules files):

```xml
<?xml version="1.0" encoding="utf-8"?>
<paths>
    <cache-path name="exports" path="apu-exports/" />
</paths>
```

(`path="apu-exports/"` per Decision 7 — not the spec §5.5 literal `exports/`, which would root one directory above the written file.)

2. In `AndroidManifest.xml`, inside `<application>` immediately after the `</activity>` element (the file currently declares only the `INTERNET` permission, `MainActivity`, `allowBackup="false"`, `usesCleartextTraffic="false"` — add nothing else):

```xml
        <provider
            android:name="androidx.core.content.FileProvider"
            android:authorities="${applicationId}.fileprovider"
            android:exported="false"
            android:grantUriPermissions="true">
            <meta-data
                android:name="android.support.FILE_PROVIDER_PATHS"
                android:resource="@xml/file_paths" />
        </provider>
```

3. Create `IcsShareHelper.kt`. The file is fully written and closed (`writeText`) before the intent fires; the authority is `"${context.packageName}.fileprovider"` (runtime `packageName` equals the manifest's `${applicationId}` here — `namespace` and `applicationId` are both `com.bdhackers.aputui` in `build.gradle.kts`); the grant flag is set on both the send intent and the chooser; **every** `Exception` (IO, `IllegalArgumentException` from an unconfigured root, `ActivityNotFoundException` when nothing can receive `text/calendar`) is caught and reported as `false`. No `WRITE_EXTERNAL_STORAGE`, no `FLAG_ACTIVITY_NEW_TASK` — navigation passes the Activity context (see step 4), and adding the flag would mask context bugs.

```kotlin
package com.bdhackers.aputui.schedule

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File

object IcsShareHelper {
    fun shareCalendar(context: Context, content: String, fileName: String): Boolean {
        return try {
            val dir = File(context.cacheDir, "apu-exports").apply { mkdirs() }
            val file = File(dir, fileName)
            file.writeText(content, Charsets.UTF_8)
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file,
            )
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/calendar"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(send, "Export calendar file").apply {
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(chooser)
            true
        } catch (e: Exception) {
            false
        }
    }
}
```

4. In `AppNavigation.kt`, Timetable route (currently `composable(Route.Timetable) { val timetableState by ...; TimetableScreen(state = timetableState, onRefresh = ..., onCloseRoom = timetableViewModel::closeRoom) }`): capture the Activity context and supply the callback closing over the collected `timetableState` (Decision 8). Add imports: `androidx.compose.ui.platform.LocalContext` (beside the existing `LocalDensity` import), `com.bdhackers.aputui.schedule.ALL_DAYS`, `com.bdhackers.aputui.schedule.IcsCalendarBuilder`, `com.bdhackers.aputui.schedule.IcsShareHelper`, `com.bdhackers.aputui.schedule.TimetableViewMode`, `java.time.Instant`.

```kotlin
            composable(Route.Timetable) {
                val timetableState by timetableViewModel.state.collectAsStateWithLifecycle()
                val context = LocalContext.current
                TimetableScreen(
                    state = timetableState,
                    onRefresh = timetableViewModel::refresh,
                    onHardRefresh = timetableViewModel::hardRefresh,
                    onPreviousWeek = timetableViewModel::previousWeek,
                    onNextWeek = timetableViewModel::nextWeek,
                    onSelectDay = timetableViewModel::selectDay,
                    onSelectViewMode = timetableViewModel::setViewMode,
                    onOpenRoom = timetableViewModel::openRoom,
                    onCloseRoom = timetableViewModel::closeRoom,
                    onExportCalendar = {
                        val monday = timetableState.calendarWeekMonday
                            ?: return@TimetableScreen false
                        val export = IcsCalendarBuilder.build(
                            classes = timetableState.calendarViewedClasses,
                            weekMonday = monday,
                            now = Instant.now(),
                        )
                        val text = export.text ?: return@TimetableScreen false
                        val specificWeekday = if (
                            timetableState.viewMode == TimetableViewMode.Day &&
                            timetableState.selectedDay != ALL_DAYS
                        ) {
                            timetableState.selectedDay
                        } else {
                            null
                        }
                        IcsShareHelper.shareCalendar(
                            context = context,
                            content = text,
                            fileName = IcsCalendarBuilder.exportFileName(monday, specificWeekday),
                        )
                    },
                )
            }
```

Do not change any other route, do not hoist failure state into navigation, and do not pass `applicationContext` (the Activity context is what makes the chooser launch without `NEW_TASK`).

- [ ] **Step 4: Run the provider test; apply the honesty fallback if Robolectric cannot honour file_paths**

Run: `cd android; $env:JAVA_HOME='C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot'; $env:ANDROID_HOME="$env:LOCALAPPDATA\Android\Sdk"; .\gradlew.bat testDebugUnitTest --tests "*IcsShareManifestTest"`.
Expected: PASS for `manifestDeclaresPrivateFileProviderForExports`. For `fileProviderServesCacheExportsAndRejectsPathsOutsideRoots`, two honest outcomes:

- **Passes** — keep as is; §7.3 is covered in-tree.
- **Fails because Robolectric does not honour `file_paths.xml`** (e.g. `IllegalArgumentException: Failed to find configured root that contains .../apu-exports/...` under Robolectric while the same shape is expected to work on device): do **not** weaken the app code to satisfy the sandbox and do not catch-and-pass. Delete the serving test method, keep the manifest-declaration test, and add a class comment recording the limit, e.g. `// FileProvider root resolution (getUriForFile) is not honoured by Robolectric 4.17/sdk35 for this app; URI serving for cache/apu-exports is covered by the Tab A device check recorded in the ICS export plan (spec §7.4).` State the same in the commit body. If even the declaration test fails because Robolectric's package manager does not surface the merged-manifest provider, remove the whole test class the same way and say so in the commit body — §7.3 then rests entirely on the device check (Decision 12).

- [ ] **Step 5: Run the navigation-adjacent tests, then the full suite**

Run: `cd android; $env:JAVA_HOME='C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot'; $env:ANDROID_HOME="$env:LOCALAPPDATA\Android\Sdk"; .\gradlew.bat testDebugUnitTest --tests "*IcsShareManifestTest" --tests "*NavigationTest" --tests "*TimetableScreenTest"`.
Expected: PASS — `NavigationTest` covers the `AppNavigation` graph with the new callback present (it is never invoked there; `Instant.now()` inside the lambda is not evaluated by merely composing).

Run full: `cd android; $env:JAVA_HOME='C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot'; $env:ANDROID_HOME="$env:LOCALAPPDATA\Android\Sdk"; .\gradlew.bat testDebugUnitTest assembleDebug`.
Expected: PASS — `assembleDebug` proves the merged manifest + `file_paths.xml` + provider resource link cleanly.

- [ ] **Step 6: Commit**

If the Decision 6 fallback was needed or the Step 4 honesty fallback was taken, record that (and the resolved core version) in the commit body before the trailer; the subject stays:

```
feat(schedule): share the timetable file via FileProvider

Refs #7
```

---

## Risks and device checks (spec §8, verified in §7.4)

Each spec §8 unknown maps to a required Tab A observation. Record **counts and target app labels only** — no timetable contents, names, or identity strings in notes, commits, or the plan.

1. **No calendar app may exist on Tab A (spec §8.1 → §7.4.1).** Timetable → Week mode → tap `Export calendar file`. Record the share sheet's actual target list verbatim (labels only). If only Files/save-style targets appear, or nothing accepts `text/calendar`, say exactly that — the slice still ships on the strength of the pulled-file check (item 2), but calendar import must not be claimed as verified. If nothing accepts the type and the chooser cannot be shown, the failure notice is the expected honest outcome, not a crash.
2. **Host parse-check of the pulled file (spec §8.2/§8.3 → §7.4.2).** After a Week export, pull the generated file bytes from the app cache and verify on the host: CRLF throughout with no bare LF, every physical line ≤ 75 octets, `BEGIN:VEVENT` count equals the viewed-class count on screen, first event's `DTSTART` equals its APU wall time minus 8h, and no TP/intake/group strings present (check against sentinels only by presence/absence, record pass/fail). Commands (device `192.168.0.17:5555` on home Wi-Fi, `192.168.137.50:5555` on the laptop hotspot; the parent picks the reachable one; debug build, so `run-as` applies):

   ```
   adb connect 192.168.0.17:5555
   adb -s 192.168.0.17:5555 shell run-as com.bdhackers.aputui ls -l cache/apu-exports
   adb -s 192.168.0.17:5555 exec-out run-as com.bdhackers.aputui cat cache/apu-exports/apu-timetable-week-of-<shown-monday-slug>.ics > %TEMP%\apu-export-check.ics
   ```

   Then a host check (Python if available; the manual byte checks suffice — `icalendar` acceptance is a bonus, record which parser, if any, was used and whether it warned):

   ```python
   import pathlib
   data = pathlib.Path(r"%TEMP%\apu-export-check.ics").read_bytes()
   assert b"\n" not in data.replace(b"\r\n", b""), "bare LF found"
   lines = data.split(b"\r\n")
   assert max(len(line) for line in lines) <= 75
   assert data.count(b"BEGIN:VEVENT") == VIEWED_COUNT  # count noted on screen before export
   assert data.endswith(b"\r\n")
   print("ok", data.count(b"BEGIN:VEVENT"), "events")
   ```

   This also proves the §8.3 FileProvider cache-path behaviour end-to-end (URI granted through the chooser on Tab A's Android 11+ image; file fully written before the intent fired). If `exec-out` mangling is suspected, fall back to `adb pull` via a `run-as cp` into `/sdcard` only with the user's knowledge — prefer `exec-out` and note whichever route was used.
3. **Real import and re-import duplication (spec §8.2/§8.5 → §7.4.3).** Only if a calendar app exists on the device: open the file with it; confirm dates/times/title/room/lecturer land correctly; then change nothing and re-export the same week and re-import — record update-vs-duplicate per UID. Then, if a room/lecturer change is available to observe (do not manufacture schedule changes), record whether the new UID duplicates. Duplication observed ⇒ follow-up lever is narrowing the UID key, in a new issue — not an edit flow added here.
4. **Day-mode filename/range (→ §7.4.4).** Day mode + specific day chip → export → host-check the pulled file: only that day's `VEVENT`s, filename `apu-timetable-<that-date>.ics`.
5. **Hidden-button states (→ §7.4.5).** Break/empty week: no button. Room mode: no button, room schedule unchanged. Quick Lookup: unchanged, no button.
6. **Offline/stale path (→ §7.4.6).** Airplane mode with saved data: `"This file will use saved data, which may be out of date."` shows above the button; export still produces the saved week's file (host-check count against the saved list on screen). Also observe the **real skipped count**: if the skipped-rows notice appears on the owner's real week, record viewed count, `VEVENT` count, and their difference — that difference is the observed skipped count for spec §8.4, and a surprise shape (e.g. a `TBA` time cell) is recorded as a shape, not content.
7. **200% font scale (→ §7.4.7).** Button usable, both notices wrap, nothing clipped (already covered in-tree by Task 2's test; this is the device sanity pass).
8. **Negative paths (→ §7.4.8).** Chooser cancelled: no crash, no failure notice (cancel is not failure). If a no-receiver state can be produced, genuine failure shows `"Could not create the calendar file. Try again."` and clears on the next tap and on week/day change.

Standing device rule (unchanged): the agent only launches screens on Tab A; the user enters any Microsoft/APU credentials themselves. These checks need only the Timetable profile already on device — if no profile is set up, the user sets it up; do not invent one.

## Verification after implementation (outside this plan)

- Run the full suite: `cd android; $env:JAVA_HOME='C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot'; $env:ANDROID_HOME="$env:LOCALAPPDATA\Android\Sdk"; .\gradlew.bat testDebugUnitTest assembleDebug`. Expected PASS (`IcsCalendarBuilderTest`, `TimetableScreenTest`, `IcsShareManifestTest` or its Decision 12 reduction, plus all pre-existing suites).
- Code review (Muse) gates device verification. Do not push before review passes; each task commit already carries `Refs #7` — **do not close #7** in any commit message.
- Push (parent), then the Tab A pass mapping spec §8 → §7.4 above (`192.168.0.17:5555` home Wi-Fi / `192.168.137.50:5555` laptop hotspot), including the `adb pull`/`exec-out run-as` host parse-check and honest share-target recording. Only after code review **and** the Tab A pass should the parent close #7 — and if no calendar app exists on the image, the closing note must say import was not device-verified, only file correctness was.