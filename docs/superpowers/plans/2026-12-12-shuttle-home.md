# Next shuttle home after last class — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking. Issue #10.

**Goal:** A student opening Today (signed in or signed out) sees an unnumbered `Shuttle home` card immediately after section `02` Today's classes naming the next enumerated `APU → <saved stop>` departure at or after `max(last class end today, now)`, fetched live from `GET /transix-v2/schedule/active`, always carrying its effective date and estimated/full-bus disclaimer — or no card at all whenever freshness, classes, fetch, or window cannot be proven. No bundled timetable, no headway arithmetic, no to-campus answer, no Rust change.

**Architecture:** Three TDD moves. (1) A new pure core in `schedule/ShuttleSchedule.kt`: narrow `org.json` parser for the probed active-set payload, picker-stop derivation, weekday-row last-class-end derivation mirroring the existing `H:mm` / `h:mm a` grammar, and the §7.2 pure selector. (2) `ShuttleRepository` (`HttpTransport.get`, no headers, `@Volatile` wholesale-replaced cache, failures return `null`) plus a plain-`SharedPreferences` stop store; `TodayViewModel` gains a *separate* `shuttleState` flow (never inside `TodayUiState`), refreshed on Today load and pull-to-refresh after the timetable state settles, gated by timetable freshness. (3) `TodayScreen` renders a `ShuttleHomeBlock` + `SignResultDialog`-shaped picker from a defaulted parameter, placed between `02` and `03`; numbering `01`–`04` is untouched in every state.

**Tech Stack:** Kotlin, Jetpack Compose, JUnit4, Robolectric + Compose UI test (sdk 35), `org.json` (already on the classpath, `android/app/build.gradle.kts:77`).

**Spec:** `docs/superpowers/specs/2026-12-12-shuttle-home-design.md` (approved GO-WITH-CONDITIONS, § references below are to that spec). Plan-format precedent: `docs/superpowers/plans/2026-12-11-lowest-attendance-strip.md`. Line numbers below were re-verified against the working tree at plan time (HEAD `dba6689`, clean tree; spec §2 line refs are accurate for `TodayViewModel.kt` `hasClassOn` at `:271`, `AppNavigation.kt` switch clears, `Board.kt`, `AttendanceScreen.kt` `SignResultDialog`). **Do not edit any app/Rust source while writing plans; implementation starts only from Task 1 below.**

## Global Constraints

- minSdk 24, compileSdk 37, targetSdk 36; do not change versions already pinned in `android/app/build.gradle.kts`. No new dependency: `org.json` parsing follows `attendance/AttendanceRepository.kt:7,89-104` exactly.
- Permitted footprint is closed: create `schedule/ShuttleSchedule.kt`, `schedule/ShuttleRepository.kt`, `schedule/ShuttleStopStore.kt`; modify `today/TodayViewModel.kt` (additive only, see Decisions), `today/TodayScreen.kt` (two defaulted parameters + one call site + two private composables + imports), `navigation/AppNavigation.kt` (one new required parameter, Today-route collection/passing, one clear beside the switch-student clear), `ApuApplication.kt` (one lazy), `MainActivity.kt` (wiring); tests: `ShuttleScheduleTest` (new), `ShuttleRepositoryTest` (new), `ShuttleStopStoreTest` (new), `TodayViewModelTest` (additions + one fake fix), `TodayScreenTest` (additions), `NavigationTest` (one fake argument). Nothing else: no `crates/`, no UDL/FFI, no Gradle change, no new route/screen/endpoint beyond the one probed GET, no disk persistence of trips, no `openUrl`.
- Exact new UI strings, nothing else new (spec §7.4 verbatim): section title `"Shuttle home"` (unnumbered), Next value `"<HH:mm> to <Dest>"`, detail `"After your last class at <HH:mm>"`, no-shuttle `"No shuttle to <Dest> after your last class today."`, not-served `"No shuttle service to <Dest> in the current schedule."`, no-stop body `"Choose your stop to see the next shuttle home."`, actions `"Choose stop"` / `"Change stop"`, attribution `"Schedule effective <d MMMM yyyy> · APU Campus Connect. Times are estimated and buses can depart when full."` (Locale.ENGLISH, e.g. `1 December 2026`), picker title `"Choose stop"`, picker row leading `"Stop"`, dialog cancel `"Cancel"`, empty-picker guard `"No stops available."`. No other new copy anywhere.
- Test and build commands run from the `android` directory with both env vars set. Targeted example: `cd android; $env:JAVA_HOME='C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot'; $env:ANDROID_HOME="$env:LOCALAPPDATA\Android\Sdk"; .\gradlew.bat testDebugUnitTest --tests "*ShuttleScheduleTest"`. Full suite after **every** task: same prefix, then `testDebugUnitTest assembleDebug` (no `--tests` filter).
- Every task ends with its own commit whose subject ends `Refs #10`. Do **not** close #10 in any commit, and do not push — the parent pushes after the code-review gate (see Final verification). Trigger-1 device mismatch (§6) blocks closure even after push.

## Decisions pinned before Task 1 (spec §11 ambiguities resolved)

Do not re-litigate these during implementation; each is pinned here and covered by the tests named.

1. **Package is `schedule/` for all three new files.** Spec leaves the planner free; precedent is `schedule/IcsCalendarBuilder.kt` (pure, no Android imports) for the core, `attendance/AttendanceRepository.kt` for repository+`@Volatile` cache, `profile/SavedLookupStore.kt` for the plain store pattern. Co-locating repository and store in `schedule/` keeps the slice in one feature package (mirroring how `attendance/` owns its repository/selector/screen pieces) and avoids implying `TodayViewModel` owns transport. `ShuttleHomeUiState` is the exception: it lives in `today/TodayViewModel.kt` beside `TodayUiState`, per that file's existing convention.
2. **VM wiring shape: separate `shuttleState` flow inside `TodayViewModel`, collected in `Route.Today` (lowest-attendance observation *pattern* for passing down, VM-internal *computation*).** Justification, forced by live code: the lowest-attendance slice could `remember()`-compute because `attendanceViewModel.state.summary` was already exposed; here the required inputs — current-week `TimetableClass` rows — exist only inside `TodayViewModel`'s private `CachedRequest`/`refreshedState()` (`TodayUiState` exposes only future-only `todayClasses: List<ClassEvent>`, spec §2.2). Computing in the composable would need a second cross-VM seam and would race student switches. So: `TodayViewModel` stashes weekday-matched ends as it already builds each `TodayUiState`, fetches after the refreshed state lands, applies §7.5 gates itself, and publishes `ShuttleHomeUiState`. `TodayScreen` never re-applies gates and never reads `todayClasses` for shuttle purposes. `TodayUiState` gains **no** field — shuttle failure can therefore never corrupt timetable state (separate flow, separate `runCatching` boundary).
3. **`TodayViewModel` constructor gains two defaulted parameters after `workDispatcher`**: `shuttleSource: ShuttleSource? = null, shuttleStopStore: ShuttleStopStore? = null`. Every existing construction (`TodayViewModelTest` positional triples, `NavigationTest.kt:127`, factory) compiles unchanged and renders shuttle Hidden (null source). `factory(repository, shuttleSource = null, shuttleStopStore = null)` likewise defaults, so the only production call-site change is `MainActivity`.
4. **Refetch on Today load *and* pull-to-refresh (spec §11 recommendation: both).** `refresh()`/`hardRefresh()` both funnel into `load()` today, so hooking `load()` covers APR (pull-to-refresh) with no new wiring: at load start the shuttle flow resets to Hidden (loading gate, §7.5), after `refreshedState()` lands the shuttle fetch runs sequentially (see Decision 9). `PullToRefreshBox` already calls `onRefresh = todayViewModel::refresh` (`TodayScreen.kt`, `AppNavigation.kt` Today route) — confirm unchanged in diff.
5. **`runCatching` boundaries (parse failure can never crash Today), three layers:** (a) pure parser/helpers return `null`/skip on any failure (`runCatching` per field like `AttendanceRepository.firstIntake`); (b) `ShuttleRepository.refreshSchedule()` catches `Exception → null`, rethrows only `CancellationException`; (c) `TodayViewModel.refreshShuttle()` again catches `Exception → null` (defence in depth for fake/other `ShuttleSource`s), rethrows cancellation. Pure selector/derivation functions are total by construction (empty-check before `max()`, `minOrNull()`), no catching needed. Shuttle code never writes `_state` (`TodayUiState`).
6. **Stop-store names pinned:** file `apchase_shuttle_stop`, key `stop` (mirroring `apchase_saved_lookups`/`intakes`, `SavedLookupStore.kt`). Semantics mirror `SavedLookupStore` except no uppercasing: `save` trims, blank is a no-op, case/spaces preserved verbatim (`LRT - Bukit Jalil` must round-trip exactly); `load()` trims and returns `null` when blank/unset; `clear()` removes the key. Cleared on switch-student beside `studentLookupViewModel.clear()` in `AppNavigation`'s `onSwitchStudent` (`switched == true` branch only — **not** the Lookup-route `onClear` pop, **not** sign-out anywhere). `TodayViewModel.reset()` hides shuttle state but deliberately does **not** clear the store (clearing is `AppNavigation`'s single, auditable point).
7. **Clock injection:** pure selector takes `now: LocalTime` + `today: LocalDate` + `dayType: String` as plain parameters (tests pass literals — no `Clock` needed at pure level). `TodayViewModel` derives all three from its existing injected `clock` via `clock.instant().atZone(APU_ZONE)` (same expression as `loadCachedRequest`, `:117`), so VM tests reuse the `Clock.fixed(Instant.parse("2026-11-25T02:00:00Z"), ZoneOffset.UTC)` precedent (Wed 10:00 APU). `TodayScreen`'s ticking `currentNow` does **not** recompute shuttle (Decision 12).
8. **Selector input is the ends list; derivation is a separate pure function.** `classEndTimesToday(classes, weekday): List<LocalTime>` + `lastClassEndToday(...)` (max or null) in Task 1; `selectNextShuttle(ends, now, today, dayType, savedStop, set)` mirrors spec §7.2 inputs literally. Weekday matching mirrors `hasClassOn` exactly: `it.weekday.trim().equals(weekday, ignoreCase = true)` against `now.dayOfWeek.name.take(3)`. End parsing mirrors `IcsCalendarBuilder.parseClockTime` shapes (`H:mm`, then uppercased `h:mm a`) and Rust `parse_class_time_range` (split on `" - "`, exactly 2 parts, `end.isAfter(start)` required). **Pinned rule:** a row contributes its end only when both parts parse and `end > start`; unparseable/inverted rows are excluded from the max; if none survive → empty ends → selector `Hidden` (spec §6 trigger-3 boundary: real-data failure of this grammar on Tab A is a NO-GO/re-scope, never a fallback to `todayClasses`). The 3-line clock helper is duplicated privately in `ShuttleSchedule.kt` (comment-pinned to the ICS/Rust shapes) rather than widening `IcsCalendarBuilder` — shuttle must not depend on ICS event semantics and the slice footprint stays closed.
9. **Fetch is sequential after timetable refresh, gated before fetching.** `load()` emits cached state (shuttle Hidden), then refreshed state, then `refreshShuttle()` checks §7.5 gates against the just-emitted `_state.value` and returns Hidden *without fetching* when gated (no wasted request on stale/offline Today; VM tests assert `fetchCalls == 0`). Sequential (not parallel) because gates need the final state; cost is one late card pop-in after Today renders, accepted like the exam-checklist/lowest-attendance pop-in precedents.
10. **Gate uses `timetableFreshness.stale`, not composite `TodayUiState.stale`.** Hidden iff `loading || timetableFreshness.stale || offline || error != null || !hasTimetableData` (plus selector-level hidden: no ends, fetch-fail, expired/future window, zero usable trips at parse). A stale *exam* freshness alone must not hide the shuttle — exams are unrelated to last-class derivation. This mirrors `BreakSignals.suppressesNotice` (`banner/BreakBanner.kt:28`) field-for-field, substituting the timetable-scoped stale flag. Task 2 includes a VM test proving exam-stale-only stays visible (requires the one-line fake fix in Decision 15).
11. **Attribution appears in all four visible copy states, including no-stop-chosen.** Spec §7.4's attribution row defines it for "every visible state with shuttle data"; no-stop-chosen is visible *with* data (fetched set + derived stops), so it carries the line. `Change stop` footer appears in all visible states *except* no-stop-chosen (spec verbatim), which shows `Choose stop` instead. Tests pin both.
12. **No tick recomputation in v1.** The selector runs at load/PTR/stop-change only; `TodayScreen`'s 30s tick does not re-derive the shuttle answer (a bus departing mid-session stays displayed until next load/PTR, bounded by the estimation/full-bus copy). Recomputing display-side would split the §7.2 algorithm across VM and composable. Recorded as a known limitation (Risks); the device gate records wall-clock so drift is observable.
13. **Weekend vs not-served disambiguation (spec §7.2 step 4 vs §9.9 tension, resolved):** if *no* usable trips exist for today's day-type at all → `NoShuttleAfterLast` (truthful: no service today, e.g. Saturday with classes); else if trips exist today but none for the saved stop → `StopNotServed`. This satisfies §9.9 (Sat ⇒ `NoShuttleAfterLast`) and §9.12 (weekday stop-vanished ⇒ `StopNotServed`) simultaneously. Friday uses `mon-fri`; `friday only` trips can never match (day-type is never `"friday only"`, Mosque is never a picker stop).
14. **Parser failure pins:** malformed top-level JSON → `null`; missing/unparseable `applicable_from` → `null`; present-but-unparseable `applicable_to` → whole set `null` (fail-closed hidden, never guessed open-ended); `applicable_to` JSON-null → `null` date (check `root.isNull(...)` *before* `optString`, since `org.json` renders `JSONObject.NULL` as the string `"null"`); per-trip: blank `day`, unparseable `time`, blank `trip_from.name`/`trip_to.name` → trip skipped; **zero usable trips → `null`** (fetch-failure path). Dates: try `OffsetDateTime`, then `LocalDateTime`, then `LocalDate` (probed `applicable_from` is offset-less `"2026-12-01T00:00:00"`). Trip `time`: `OffsetDateTime → LocalTime` (date part discarded per spec §4.3/§4.4), then `LocalDateTime`, then `LocalTime`. Names/days trimmed at parse; all comparisons thereafter exact (`"APU"`, `"mon-fri"`, `"Mosque"`). `bus_assigned`, ids, coords, colours are never read.
15. **Picker dialog chrome (spec §11):** `Dialog` + `Column(fillMaxWidth, clip(RoundedCornerShape(4.dp)), background(paper), padding(20.dp), verticalScroll, spacedBy(12.dp))` with a 3dp signal top bar, `BoardTitle` `"Choose stop"`, one `BoardRow(leading = "Stop", value = stop)` per derived stop inside a `fillMaxWidth` clickable `Box` (48dp+ from `BoardRow`'s own padding; `contentDescription = "Shuttle stop " + stop`), footer `BoardAction("Cancel", Quiet)` dismissing without saving. This is `SignResultBody`'s exact chrome (`AttendanceScreen.kt` `SignResultDialog`/`SignResultBody`) minus result semantics. Tapping a row saves via `onSelectShuttleStop`, dismisses, and recomputes from the repository cache — **no timetable refetch, no shuttle refetch** (VM test asserts both call counts unchanged). Dialog open-state is a `remember` boolean inside `ShuttleHomeBlock`, mirroring `AttendanceScreen`'s dialog-state precedent.
16. **`AppNavigation` gains a required `shuttleStopStore` parameter** (after `studentLookupViewModel`), passed positionally from `MainActivity` and by name in `NavigationTest` (one anonymous-object fake added there in Task 2 — the only call site besides `MainActivity`, verified at plan time). Production passes the *same instance* to `TodayViewModel.factory` and `AppNavigation`. `TodayViewModel`'s factory parameters default to `null` (Decision 3) so `NavigationTest`'s existing `TodayViewModel(repository, clock, dispatcher)` construction stays shuttle-hidden with zero network.
17. **Test-infra fix (Task 2, `TodayViewModelTest` fake only):** `FakeTodayRepository.refreshExams()` currently returns the global `cachedExams` ignoring its `cachedExamSnapshot` parameter; change it to `(cachedExamSnapshot ?: cachedExams).copy(...)` so the exam-stale-only gate test (Decision 10) can exist. Default behaviour identical (`cachedExamSnapshot` defaults to `cachedExams`); all pre-existing tests unaffected. This is the sole fake change; flag it in review.

## Review Focus

- **Never `todayClasses`:** production shuttle code must not read `TodayUiState.todayClasses`/`nextClass` or `DailySnapshot` for last-class derivation. Review gate: `rg -n todayClasses` over the three new files + diff hunks must show only the pre-existing timetable lines. Derivation is weekday-row based or the slice is wrong even if tests pass (spec §2.2 load-bearing consequence; §9.6 pins the 18:00-after-last-class case).
- **Never stale-as-current:** fetch failure, parse failure, zero usable trips, expired/future window, timetable gates — every path lands on `Hidden` emitting *no node at all* (no section, no spacer, no error copy on Today). Cached repo set is used only for stop-tap recompute while the card is already visible. Review: trace `refreshShuttle` failure arms; confirm `_state` (`TodayUiState.error`/notices) is never written by shuttle code.
- **No auth, ever:** exactly one GET, `emptyMap()` headers. Review test asserts no `Authorization`/`x-api-key` keys; diff must show no `AuthSession` reference in shuttle files. Signed-out Today shows the card identically (public tier, spec §4.3) — pinned by the Task 3 `shuttleShowsWhileLowestStripAbsent` test.
- **No invented data:** stop names in production code are only the `"APU"`/`"Mosque"` sentinels; `"LRT - Bukit Jalil"` and real times appear **only in tests**. Picker list is data-derived (`shuttlePickerStops`), never hard-coded. No headway/synthesis anywhere (grep for arithmetic on trip times beyond `max`/`min` in selector; threshold is the only computation).
- **Numbering untouched:** `01`/`02`/`03`/`04` indices and order byte-identical with/without the card, signed-in and signed-out; shuttle section passes no `index` (`BoardSection(index: String? = null, ...)` default). Placement is strictly between `TodayClassesBlock` and `ExamBlock` in the non-loading `else` branch.
- **Switch-student clears the stop; sign-out does not:** exactly one new `shuttleStopStore.clear()` beside the switch-branch `studentLookupViewModel.clear()`; the Lookup-route `onClear` and every `signOut()` path are untouched. Review must confirm by diff.
- **Resource hygiene:** 20s `HttpTransport` timeouts inherited (`auth/HttpTransport.kt:29-30`); sequential fetch means shuttle latency never blocks timetable rendering; no polling/timer added (30s `TodayScreen` tick unchanged).

---

### Task 1: Pure shuttle core — parser, derivation, picker, selector

**Files:**
- Create: `android/app/src/main/java/com/bdhackers/aputui/schedule/ShuttleSchedule.kt`
- Test: `android/app/src/test/java/com/bdhackers/aputui/ShuttleScheduleTest.kt` (new, plain JUnit4, flat `com.bdhackers.aputui` package like `LowestAttendanceTest`)

**Interfaces:**
- Produces (package `com.bdhackers.aputui.schedule`, no Android imports — `TimetableClass` is a generated engine type already imported by pure-adjacent code e.g. `IcsCalendarBuilder`):
  - `data class ShuttleTrip(val day: String, val time: LocalTime, val from: String, val to: String)`
  - `data class ShuttleScheduleSet(val applicableFrom: LocalDate, val applicableTo: LocalDate?, val trips: List<ShuttleTrip>)`
  - `sealed interface ShuttleOutcome` with `Hidden` (data object), `NoStopChosen(applicableFrom)`, `Next(time, destination, lastClassEnd, applicableFrom)`, `NoShuttleAfterLast(destination, lastClassEnd, applicableFrom)`, `StopNotServed(destination, applicableFrom)` (Decisions 8, 13).
  - `fun parseShuttleSchedule(json: String): ShuttleScheduleSet?` (Decision 14); `fun shuttlePickerStops(set): List<String>`; `fun shuttleDayType(dayOfWeek: DayOfWeek): String`; `fun classEndTimesToday(classes, weekday): List<LocalTime>`; `fun lastClassEndToday(classes, weekday): LocalTime?`; `fun selectNextShuttle(ends, now, today, dayType, savedStop, set): ShuttleOutcome`; `fun shuttleApplicableFrom(outcome): LocalDate?` (null iff Hidden; consumed by Task 3 attribution).
- Consumes: probed payload keys only (`day`, `time`, `trip_from.name`, `trip_to.name`, `applicable_from`, `applicable_to`, `trips`); `TimetableClass.time`/`weekday` fields (`data/RustApuRepository.kt` mapping; test fixture shape per `TodayViewModelTest` `cachedTimetable`).

- [ ] **Step 1: Write the failing tests**

Create `ShuttleScheduleTest.kt` exactly as follows. All trips/stops are synthetic; the JSON fixture mirrors the probed key *shape* (nested `trip_from`/`trip_to` objects, extra ignored keys) without copying bulk payload data. Test-to-spec mapping (spec §9 pure items): `beforeFirstDeparture…` → 1, `midDay…` → 2, `afterLastDeparture…` → 3, `exactBoundary…` → 4, `nowPastCandidate…` → 5, `finishedClasses…` → 6, `inboundPeakWindowTripsNeverSelected…` → 7, `fridayOnlyMosqueTripsExcluded…` → 8, `saturdayWithClasses…`/`sundayNoClasses…` → 9, `noClasses…`/`unparseableEnds…` + derivation block → 10 (+ trigger-3 boundary), `expiredWindow…`/`futureSet…` → 11, `savedStopAbsent…`/`pickerDerivation…` → 12, `datePartIrrelevance…` → 13, `parser…` block → 14.

```kotlin
package com.bdhackers.aputui

import com.bdhackers.aputui.engine.TimetableClass
import com.bdhackers.aputui.schedule.ShuttleOutcome
import com.bdhackers.aputui.schedule.ShuttleScheduleSet
import com.bdhackers.aputui.schedule.ShuttleTrip
import com.bdhackers.aputui.schedule.classEndTimesToday
import com.bdhackers.aputui.schedule.lastClassEndToday
import com.bdhackers.aputui.schedule.parseShuttleSchedule
import com.bdhackers.aputui.schedule.selectNextShuttle
import com.bdhackers.aputui.schedule.shuttleDayType
import com.bdhackers.aputui.schedule.shuttlePickerStops
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShuttleScheduleTest {
    private val today: LocalDate = LocalDate.of(2026, 12, 11)

    // Spec 1: before first departure.
    @Test
    fun beforeFirstDepartureNextIsFirstHomeTrip() {
        val outcome = select(
            ends = listOf(LocalTime.of(9, 0)),
            now = LocalTime.of(8, 0),
            trips = listOf(trip("mon-fri", "10:35", to = LRT)),
        )
        assertEquals(
            ShuttleOutcome.Next(LocalTime.of(10, 35), LRT, LocalTime.of(9, 0), FROM),
            outcome,
        )
    }

    // Spec 2: mid-day skips departed home trips.
    @Test
    fun midDayNextIsFirstTripAtOrAfterLastClassEnd() {
        val outcome = select(
            ends = listOf(LocalTime.of(11, 0), LocalTime.of(13, 0)),
            now = LocalTime.of(10, 0),
            trips = listOf(
                trip("mon-fri", "11:30", to = LRT),
                trip("mon-fri", "14:30", to = LRT),
            ),
        )
        assertEquals(
            ShuttleOutcome.Next(LocalTime.of(14, 30), LRT, LocalTime.of(13, 0), FROM),
            outcome,
        )
    }

    // Spec 3: after last departure.
    @Test
    fun afterLastDepartureIsNoShuttleAfterLast() {
        val outcome = select(
            ends = listOf(LocalTime.of(20, 0)),
            now = LocalTime.of(18, 0),
            trips = listOf(trip("mon-fri", "19:15", to = LRT)),
        )
        assertEquals(
            ShuttleOutcome.NoShuttleAfterLast(LRT, LocalTime.of(20, 0), FROM),
            outcome,
        )
    }

    // Spec 4: exact boundary counts (>= threshold).
    @Test
    fun tripExactlyAtLastClassEndIsOffered() {
        val outcome = select(
            ends = listOf(LocalTime.of(14, 30)),
            now = LocalTime.of(9, 0),
            trips = listOf(trip("mon-fri", "14:30", to = LRT)),
        )
        assertEquals(
            ShuttleOutcome.Next(LocalTime.of(14, 30), LRT, LocalTime.of(14, 30), FROM),
            outcome,
        )
    }

    // Spec 5: now past a candidate that was after last class -> following trip.
    @Test
    fun departedBusAfterLastClassIsNeverOffered() {
        val outcome = select(
            ends = listOf(LocalTime.of(13, 0)),
            now = LocalTime.of(15, 0),
            trips = listOf(
                trip("mon-fri", "14:30", to = LRT),
                trip("mon-fri", "16:30", to = LRT),
            ),
        )
        assertEquals(
            ShuttleOutcome.Next(LocalTime.of(16, 30), LRT, LocalTime.of(13, 0), FROM),
            outcome,
        )
    }

    // Spec 6: all classes finished (now > every end) still answers from full rows.
    @Test
    fun finishedClassesStillProduceNextFromFullRowEnds() {
        val outcome = select(
            ends = listOf(LocalTime.of(15, 0), LocalTime.of(17, 0)),
            now = LocalTime.of(18, 0),
            trips = listOf(
                trip("mon-fri", "17:30", to = LRT),
                trip("mon-fri", "19:30", to = LRT),
            ),
        )
        assertEquals(
            ShuttleOutcome.Next(LocalTime.of(19, 30), LRT, LocalTime.of(17, 0), FROM),
            outcome,
        )
    }

    // Spec 7: inbound peak-window trips present -> never selected for home.
    @Test
    fun inboundPeakWindowTripsNeverSelectedForHome() {
        val outcome = select(
            ends = listOf(LocalTime.of(9, 0)),
            now = LocalTime.of(8, 0),
            trips = listOf(
                trip("mon-fri", "07:30", from = LRT, to = "APU"),
                trip("mon-fri", "07:35", from = LRT, to = "APU"),
                trip("mon-fri", "08:45", from = LRT, to = "APU"),
                trip("mon-fri", "10:35", to = LRT),
            ),
        )
        assertEquals(
            ShuttleOutcome.Next(LocalTime.of(10, 35), LRT, LocalTime.of(9, 0), FROM),
            outcome,
        )
    }

    // Spec 8: friday-only Mosque trips excluded; mon-fri applies on Friday.
    @Test
    fun fridayOnlyMosqueTripsExcludedAndMonFriApplies() {
        val outcome = select(
            ends = listOf(LocalTime.of(12, 0)),
            now = LocalTime.of(11, 0),
            trips = listOf(
                trip("friday only", "12:30", to = "Mosque"),
                trip("mon-fri", "13:30", to = LRT),
            ),
        )
        assertEquals(
            ShuttleOutcome.Next(LocalTime.of(13, 30), LRT, LocalTime.of(12, 0), FROM),
            outcome,
        )
        // Mosque saved directly (never via picker) still cannot match on mon-fri.
        val mosque = select(
            ends = listOf(LocalTime.of(12, 0)),
            now = LocalTime.of(11, 0),
            savedStop = "Mosque",
            trips = listOf(
                trip("friday only", "12:30", to = "Mosque"),
                trip("mon-fri", "13:30", to = LRT),
            ),
        )
        assertEquals(ShuttleOutcome.StopNotServed("Mosque", FROM), mosque)
    }

    // Spec 9: Saturday with classes, no sat service -> NoShuttleAfterLast;
    // Sunday no classes -> Hidden. Day-type mapping pinned too.
    @Test
    fun saturdayWithClassesAndNoServiceIsNoShuttleAfterLast() {
        assertEquals("mon-fri", shuttleDayType(DayOfWeek.MONDAY))
        assertEquals("mon-fri", shuttleDayType(DayOfWeek.FRIDAY))
        assertEquals("sat", shuttleDayType(DayOfWeek.SATURDAY))
        assertEquals("sun", shuttleDayType(DayOfWeek.SUNDAY))

        val outcome = select(
            ends = listOf(LocalTime.of(12, 0)),
            now = LocalTime.of(11, 0),
            dayType = "sat",
            trips = listOf(trip("mon-fri", "13:30", to = LRT)),
        )
        assertEquals(
            ShuttleOutcome.NoShuttleAfterLast(LRT, LocalTime.of(12, 0), FROM),
            outcome,
        )
    }

    @Test
    fun sundayWithNoClassesIsHidden() {
        val outcome = select(
            ends = emptyList(),
            now = LocalTime.of(11, 0),
            dayType = "sun",
            trips = listOf(trip("mon-fri", "13:30", to = LRT)),
        )
        assertEquals(ShuttleOutcome.Hidden, outcome)
    }

    // Spec 10: no-classes / unparseable ends -> Hidden (derivation block below).
    @Test
    fun noEndsIsHiddenEvenWithSavedStopAndTrips() {
        val outcome = select(
            ends = emptyList(),
            now = LocalTime.of(11, 0),
            trips = listOf(trip("mon-fri", "13:30", to = LRT)),
        )
        assertEquals(ShuttleOutcome.Hidden, outcome)
    }

    @Test
    fun noEndsIsHiddenEvenWithoutSavedStop() {
        val outcome = select(
            ends = emptyList(),
            now = LocalTime.of(11, 0),
            savedStop = null,
            trips = listOf(trip("mon-fri", "13:30", to = LRT)),
        )
        assertEquals(ShuttleOutcome.Hidden, outcome)
    }

    // Spec 11: expired window and future set -> Hidden.
    @Test
    fun expiredWindowIsHidden() {
        val outcome = selectNextShuttle(
            ends = listOf(LocalTime.of(12, 0)),
            now = LocalTime.of(11, 0),
            today = today,
            dayType = "mon-fri",
            savedStop = LRT,
            set = ShuttleScheduleSet(
                applicableFrom = LocalDate.of(2026, 1, 1),
                applicableTo = LocalDate.of(2026, 12, 10),
                trips = listOf(trip("mon-fri", "13:30", to = LRT)),
            ),
        )
        assertEquals(ShuttleOutcome.Hidden, outcome)
    }

    @Test
    fun futureSetIsHidden() {
        val outcome = selectNextShuttle(
            ends = listOf(LocalTime.of(12, 0)),
            now = LocalTime.of(11, 0),
            today = today,
            dayType = "mon-fri",
            savedStop = LRT,
            set = ShuttleScheduleSet(
                applicableFrom = LocalDate.of(2026, 12, 12),
                applicableTo = null,
                trips = listOf(trip("mon-fri", "13:30", to = LRT)),
            ),
        )
        assertEquals(ShuttleOutcome.Hidden, outcome)
    }

    @Test
    fun windowBoundaryDatesAreUsable() {
        val set = ShuttleScheduleSet(
            applicableFrom = today,
            applicableTo = today,
            trips = listOf(trip("mon-fri", "13:30", to = LRT)),
        )
        val outcome = selectNextShuttle(
            listOf(LocalTime.of(12, 0)), LocalTime.of(11, 0), today, "mon-fri", LRT, set,
        )
        assertTrue(outcome is ShuttleOutcome.Next)
    }

    // Spec 12: saved stop absent -> StopNotServed; picker excludes Mosque/inbound-only.
    @Test
    fun savedStopAbsentFromWeekdayServiceIsStopNotServed() {
        val outcome = select(
            ends = listOf(LocalTime.of(12, 0)),
            now = LocalTime.of(11, 0),
            savedStop = "Vanished Stop",
            trips = listOf(trip("mon-fri", "13:30", to = LRT)),
        )
        assertEquals(ShuttleOutcome.StopNotServed("Vanished Stop", FROM), outcome)
    }

    @Test
    fun pickerDerivationExcludesMosqueInboundAndDuplicatesAndSorts() {
        val set = setOf(
            trip("mon-fri", "13:30", to = LRT),
            trip("mon-fri", "14:30", to = LRT),
            trip("mon-fri", "12:30", to = "Mosque"),
            trip("friday only", "12:30", to = "Mosque"),
            trip("mon-fri", "07:30", from = "Fortune Park (One South Only)", to = "APU"),
            trip("mon-fri", "08:00", from = LRT, to = "APU"),
            trip("mon-fri", "17:30", to = "Bayu Jalil"),
        )
        assertEquals(listOf("Bayu Jalil", LRT), shuttlePickerStops(set))
    }

    @Test
    fun noSavedStopIsNoStopChosenWithApplicableFrom() {
        val outcome = select(
            ends = listOf(LocalTime.of(12, 0)),
            now = LocalTime.of(11, 0),
            savedStop = null,
            trips = listOf(trip("mon-fri", "13:30", to = LRT)),
        )
        assertEquals(ShuttleOutcome.NoStopChosen(FROM), outcome)
        val blank = select(
            ends = listOf(LocalTime.of(12, 0)),
            now = LocalTime.of(11, 0),
            savedStop = "  ",
            trips = listOf(trip("mon-fri", "13:30", to = LRT)),
        )
        assertEquals(ShuttleOutcome.NoStopChosen(FROM), blank)
    }

    // Spec 13: date part irrelevance (parser-level; selector sees LocalTime only).
    @Test
    fun parserDiscardsTripDatePart() {
        val parsed = parseShuttleSchedule(
            setJson(
                trips = listOf(
                    tripJson("mon-fri", "2026-12-10T10:35:00+08:00", "APU", LRT),
                    tripJson("mon-fri", "2020-01-01T14:30:00+08:00", "APU", LRT),
                ),
            ),
        )
        assertEquals(
            listOf(LocalTime.of(10, 35), LocalTime.of(14, 30)),
            parsed?.trips?.map { it.time },
        )
    }

    // Spec 14: parser reduces nested objects, ignores extras, skips malformed trips.
    @Test
    fun parserReducesNestedTripsAndIgnoresExtras() {
        val parsed = parseShuttleSchedule(
            setJson(
                trips = listOf(
                    tripJson("mon-fri", "2026-12-10T10:35:00+08:00", "APU", LRT),
                    tripJson("mon-fri", "not-a-time", "APU", LRT),
                    """{"day":"mon-fri","time":"2026-12-10T12:00:00+08:00",""" +
                        """"trip_from":{"name":"APU"},"trip_to":{}}""",
                    """{"day":"","time":"2026-12-10T12:00:00+08:00",""" +
                        """"trip_from":{"name":"APU"},"trip_to":{"name":"Bayu Jalil"}}""",
                    tripJson("sat", "2026-12-10T09:00:00+08:00", "APU", "Bayu Jalil"),
                ),
            ),
        )
        assertEquals(LocalDate.of(2026, 12, 1), parsed?.applicableFrom)
        assertNull(parsed?.applicableTo)
        assertEquals(
            listOf(
                ShuttleTrip("mon-fri", LocalTime.of(10, 35), "APU", LRT),
                ShuttleTrip("sat", LocalTime.of(9, 0), "APU", "Bayu Jalil"),
            ),
            parsed?.trips,
        )
    }

    @Test
    fun parserAppliesApplicableToWhenPresent() {
        val parsed = parseShuttleSchedule(
            setJson(
                from = "2026-11-01T00:00:00",
                to = "2026-12-31T23:59:59",
                trips = listOf(tripJson("mon-fri", "2026-12-10T10:35:00+08:00", "APU", LRT)),
            ),
        )
        assertEquals(LocalDate.of(2026, 11, 1), parsed?.applicableFrom)
        assertEquals(LocalDate.of(2026, 12, 31), parsed?.applicableTo)
    }

    @Test
    fun parserFailuresReturnNull() {
        assertNull(parseShuttleSchedule("{not json"))
        assertNull(parseShuttleSchedule("""{"trips":[]}"""))
        assertNull(
            parseShuttleSchedule(
                setJson(
                    from = "not-a-date",
                    trips = listOf(tripJson("mon-fri", "2026-12-10T10:35:00+08:00", "APU", LRT)),
                ),
            ),
        )
        assertNull(
            parseShuttleSchedule(
                setJson(
                    to = "not-a-date",
                    trips = listOf(tripJson("mon-fri", "2026-12-10T10:35:00+08:00", "APU", LRT)),
                ),
            ),
        )
        // Zero usable trips == failure (hidden path).
        assertNull(
            parseShuttleSchedule(
                setJson(trips = listOf(tripJson("mon-fri", "bad", "APU", LRT))),
            ),
        )
        assertNull(parseShuttleSchedule(setJson(trips = emptyList())))
    }

    // Derivation (spec section 2.2 / trigger-3 boundary): weekday-matched rows only,
    // H:mm and h:mm a shapes, unparseable/inverted rows excluded from the max.
    @Test
    fun derivationTakesMaxEndOfWeekdayMatchedParseableRows() {
        val classes = listOf(
            klass(time = "09:00 - 10:00", weekday = "WED"),
            klass(time = "13:00 - 14:30", weekday = "wed"),
            klass(time = "16:00 - 18:00", weekday = "THU"),
            klass(time = "not a range", weekday = "WED"),
            klass(time = "15:00 - 14:00", weekday = "WED"),
        )
        assertEquals(
            listOf(LocalTime.of(10, 0), LocalTime.of(14, 30)),
            classEndTimesToday(classes, "WED"),
        )
        assertEquals(LocalTime.of(14, 30), lastClassEndToday(classes, "WED"))
    }

    @Test
    fun derivationParsesTwelveHourShape() {
        val classes = listOf(
            klass(time = "9:00 AM - 10:00 AM", weekday = "WED"),
            klass(time = "1:00 PM - 2:30 PM", weekday = "WED"),
        )
        assertEquals(LocalTime.of(14, 30), lastClassEndToday(classes, "WED"))
    }

    @Test
    fun derivationWithNoParseableRowsReturnsEmptyAndNull() {
        val classes = listOf(
            klass(time = "TBA", weekday = "WED"),
            klass(time = "10:00", weekday = "WED"),
            klass(time = "11:00 - 10:00", weekday = "WED"),
            klass(time = "09:00 - 10:00", weekday = "THU"),
        )
        assertEquals(emptyList<LocalTime>(), classEndTimesToday(classes, "WED"))
        assertNull(lastClassEndToday(classes, "WED"))
    }

    private fun select(
        ends: List<LocalTime>,
        now: LocalTime,
        trips: List<ShuttleTrip>,
        dayType: String = "mon-fri",
        savedStop: String? = LRT,
    ): ShuttleOutcome = selectNextShuttle(
        ends = ends,
        now = now,
        today = today,
        dayType = dayType,
        savedStop = savedStop,
        set = setOf(trips),
    )

    private fun setOf(trips: List<ShuttleTrip>): ShuttleScheduleSet =
        ShuttleScheduleSet(applicableFrom = FROM, applicableTo = null, trips = trips)

    private fun trip(
        day: String,
        time: String,
        from: String = "APU",
        to: String,
    ): ShuttleTrip = ShuttleTrip(
        day = day,
        time = LocalTime.parse(time),
        from = from,
        to = to,
    )

    private fun klass(time: String, weekday: String): TimetableClass = TimetableClass(
        date = "Wed, 09-Dec-2026",
        time = time,
        room = "TEST-ROOM",
        loc = "TEST-CAMPUS",
        module = "TEST101",
        lecturer = "Synthetic lecturer",
        weekday = weekday,
    )

    // Mirrors the probed payload shape including ignored keys (bus_assigned, ids, coords).
    private fun tripJson(day: String, time: String, from: String, to: String): String =
        """{"id":1,"schedule_set_id":175,"day":"$day","time":"$time","bus_assigned":"NA",""" +
            """"trip_from":{"id":3,"name":"$from","address":"SYNTHETIC","latitude":3.0,""" +
            """"longitude":101.0,"color":"#000000"},"trip_to":{"id":4,"name":"$to",""" +
            """"address":"SYNTHETIC","latitude":3.1,"longitude":101.1,"color":"#111111"}}"""

    private fun setJson(
        from: String = "2026-12-01T00:00:00",
        to: String? = null,
        trips: List<String>,
    ): String {
        val toJson = if (to == null) "null" else "\"$to\""
        return """{"id":175,"name":"WEF 01 December 2026","active":true,"default":true,""" +
            """"applicable_from":"$from","applicable_to":$toJson,""" +
            """"trips":[${trips.joinToString(",")}]}"""
    }

    private companion object {
        const val LRT = "LRT - Bukit Jalil"
        val FROM: LocalDate = LocalDate.of(2026, 12, 1)
    }
}
```

- [ ] **Step 2: Run the tests to verify they fail**

Run: `cd android; $env:JAVA_HOME='C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot'; $env:ANDROID_HOME="$env:LOCALAPPDATA\Android\Sdk"; .\gradlew.bat testDebugUnitTest --tests "*ShuttleScheduleTest"`.
Expected: FAIL at test compilation — unresolved `ShuttleScheduleSet`/`parseShuttleSchedule`/etc. (files do not exist yet). That is the red state for a new-file task.

- [ ] **Step 3: Implement the pure core**

Create `ShuttleSchedule.kt` exactly as follows. Non-obvious lines: `root.isNull("applicable_to")` must be checked before `optString` (Decision 14); trip/select comparisons are exact after parse-time trimming; selector order is window → ends → stop (Decisions 8, 13); `classEndTime` requires both parts to parse with `end > start`, mirroring Rust `parse_class_time_range` and ICS `parseEvent`.

```kotlin
package com.bdhackers.aputui.schedule

import com.bdhackers.aputui.engine.TimetableClass
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import org.json.JSONObject

data class ShuttleTrip(
    val day: String,
    val time: LocalTime,
    val from: String,
    val to: String,
)

data class ShuttleScheduleSet(
    val applicableFrom: LocalDate,
    val applicableTo: LocalDate?,
    val trips: List<ShuttleTrip>,
)

sealed interface ShuttleOutcome {
    data object Hidden : ShuttleOutcome

    data class NoStopChosen(
        val applicableFrom: LocalDate,
    ) : ShuttleOutcome

    data class Next(
        val time: LocalTime,
        val destination: String,
        val lastClassEnd: LocalTime,
        val applicableFrom: LocalDate,
    ) : ShuttleOutcome

    data class NoShuttleAfterLast(
        val destination: String,
        val lastClassEnd: LocalTime,
        val applicableFrom: LocalDate,
    ) : ShuttleOutcome

    data class StopNotServed(
        val destination: String,
        val applicableFrom: LocalDate,
    ) : ShuttleOutcome
}

fun shuttleApplicableFrom(outcome: ShuttleOutcome): LocalDate? = when (outcome) {
    ShuttleOutcome.Hidden -> null
    is ShuttleOutcome.NoStopChosen -> outcome.applicableFrom
    is ShuttleOutcome.Next -> outcome.applicableFrom
    is ShuttleOutcome.NoShuttleAfterLast -> outcome.applicableFrom
    is ShuttleOutcome.StopNotServed -> outcome.applicableFrom
}

fun parseShuttleSchedule(json: String): ShuttleScheduleSet? {
    val root = runCatching { JSONObject(json) }.getOrNull() ?: return null
    val applicableFrom = parseSetDate(root.optString("applicable_from", "")) ?: return null
    // org.json renders JSONObject.NULL as the string "null"; check isNull first.
    val applicableTo = if (root.isNull("applicable_to")) {
        null
    } else {
        parseSetDate(root.optString("applicable_to", "")) ?: return null
    }
    val tripsJson = root.optJSONArray("trips") ?: return null
    val trips = mutableListOf<ShuttleTrip>()
    for (index in 0 until tripsJson.length()) {
        val item = tripsJson.optJSONObject(index) ?: continue
        val day = item.optString("day", "").trim()
        if (day.isEmpty()) continue
        val time = parseTripTime(item.optString("time", "")) ?: continue
        val from = item.optJSONObject("trip_from")?.optString("name", "").orEmpty().trim()
        val to = item.optJSONObject("trip_to")?.optString("name", "").orEmpty().trim()
        if (from.isEmpty() || to.isEmpty()) continue
        trips += ShuttleTrip(day = day, time = time, from = from, to = to)
    }
    if (trips.isEmpty()) return null
    return ShuttleScheduleSet(
        applicableFrom = applicableFrom,
        applicableTo = applicableTo,
        trips = trips,
    )
}

private fun parseSetDate(value: String): LocalDate? {
    val trimmed = value.trim()
    if (trimmed.isEmpty()) return null
    runCatching { OffsetDateTime.parse(trimmed).toLocalDate() }.getOrNull()?.let { return it }
    runCatching { LocalDateTime.parse(trimmed).toLocalDate() }.getOrNull()?.let { return it }
    return runCatching { LocalDate.parse(trimmed) }.getOrNull()
}

private fun parseTripTime(value: String): LocalTime? {
    val trimmed = value.trim()
    if (trimmed.isEmpty()) return null
    // Date part is discarded: the official client compares time-of-day only (spec 4.3).
    runCatching { OffsetDateTime.parse(trimmed).toLocalTime() }.getOrNull()?.let { return it }
    runCatching { LocalDateTime.parse(trimmed).toLocalTime() }.getOrNull()?.let { return it }
    return runCatching { LocalTime.parse(trimmed) }.getOrNull()
}

fun shuttlePickerStops(set: ShuttleScheduleSet): List<String> =
    set.trips
        .filter { it.day == "mon-fri" && it.from == "APU" && it.to != "Mosque" }
        .map { it.to }
        .distinct()
        .sorted()

fun shuttleDayType(dayOfWeek: DayOfWeek): String = when (dayOfWeek) {
    DayOfWeek.SATURDAY -> "sat"
    DayOfWeek.SUNDAY -> "sun"
    else -> "mon-fri"
}

fun selectNextShuttle(
    ends: List<LocalTime>,
    now: LocalTime,
    today: LocalDate,
    dayType: String,
    savedStop: String?,
    set: ShuttleScheduleSet,
): ShuttleOutcome {
    if (today.isBefore(set.applicableFrom)) return ShuttleOutcome.Hidden
    set.applicableTo?.let { if (today.isAfter(it)) return ShuttleOutcome.Hidden }
    if (ends.isEmpty()) return ShuttleOutcome.Hidden
    val stop = savedStop?.trim()?.takeIf { it.isNotEmpty() }
        ?: return ShuttleOutcome.NoStopChosen(set.applicableFrom)

    val lastClassEnd = ends.max()
    val threshold = if (now.isAfter(lastClassEnd)) now else lastClassEnd
    val todaysTrips = set.trips.filter { it.day == dayType && it.from == "APU" }
    val candidates = todaysTrips.filter { it.to == stop }
    if (candidates.isEmpty()) {
        return if (todaysTrips.isEmpty()) {
            ShuttleOutcome.NoShuttleAfterLast(stop, lastClassEnd, set.applicableFrom)
        } else {
            ShuttleOutcome.StopNotServed(stop, set.applicableFrom)
        }
    }
    val next = candidates
        .map { it.time }
        .filter { !it.isBefore(threshold) }
        .minOrNull()
        ?: return ShuttleOutcome.NoShuttleAfterLast(stop, lastClassEnd, set.applicableFrom)
    return ShuttleOutcome.Next(
        time = next,
        destination = stop,
        lastClassEnd = lastClassEnd,
        applicableFrom = set.applicableFrom,
    )
}

fun classEndTimesToday(classes: List<TimetableClass>, weekday: String): List<LocalTime> =
    classes
        .filter { it.weekday.trim().equals(weekday, ignoreCase = true) }
        .mapNotNull { classEndTime(it) }

fun lastClassEndToday(classes: List<TimetableClass>, weekday: String): LocalTime? =
    classEndTimesToday(classes, weekday).maxOrNull()

private fun classEndTime(klass: TimetableClass): LocalTime? {
    val parts = klass.time.split(" - ")
    if (parts.size != 2) return null
    val start = parseClassClockTime(parts[0]) ?: return null
    val end = parseClassClockTime(parts[1]) ?: return null
    return end.takeIf { it.isAfter(start) }
}

// Mirrors IcsCalendarBuilder.parseClockTime shapes and Rust parse_class_time_range
// (split on " - ", end must be after start). Keep the three parsers in sync:
// schedule/IcsCalendarBuilder.kt, crates/apu-core/src/daily.rs, here.
private fun parseClassClockTime(value: String): LocalTime? {
    val trimmed = value.trim()
    runCatching { LocalTime.parse(trimmed, TIME_24_FORMAT) }.getOrNull()?.let { return it }
    return runCatching {
        LocalTime.parse(trimmed.uppercase(Locale.ENGLISH), TIME_12_FORMAT)
    }.getOrNull()
}

private val TIME_24_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("H:mm", Locale.ENGLISH)
private val TIME_12_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)
```

- [ ] **Step 4: Run the targeted tests, then the full suite**

Targeted: `cd android; $env:JAVA_HOME='C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot'; $env:ANDROID_HOME="$env:LOCALAPPDATA\Android\Sdk"; .\gradlew.bat testDebugUnitTest --tests "*ShuttleScheduleTest"`.
Expected: PASS (all tests, including derivation + parser blocks).

Full suite: same prefix, then `.\gradlew.bat testDebugUnitTest assembleDebug`.
Expected: PASS — full pre-existing suite plus the new class, debug APK assembled.

- [ ] **Step 5: Commit**

`git add android/app/src/main/java/com/bdhackers/aputui/schedule/ShuttleSchedule.kt android/app/src/test/java/com/bdhackers/aputui/ShuttleScheduleTest.kt`

`git commit -m "feat(schedule): add pure shuttle schedule core Refs #10"`

Do not push; do not close #10.

---

### Task 2: Repository, stop store, and `TodayViewModel` wiring

**Files:**
- Create: `android/app/src/main/java/com/bdhackers/aputui/schedule/ShuttleRepository.kt`
- Create: `android/app/src/main/java/com/bdhackers/aputui/schedule/ShuttleStopStore.kt`
- Modify: `android/app/src/main/java/com/bdhackers/aputui/today/TodayViewModel.kt` — constructor (2 defaulted params), imports, `ShuttleHomeUiState` type, `shuttleState` flow + `lastShuttleEnds` stash points in `cachedState()`/`refreshedState()`, `load()` reset + post-refresh call, `refreshShuttle()`/`computeShuttleState()`/`selectShuttleStop()`, `reset()`, `factory()` signature.
- Modify: `android/app/src/main/java/com/bdhackers/aputui/ApuApplication.kt` — one lazy + one import.
- Modify: `android/app/src/main/java/com/bdhackers/aputui/MainActivity.kt` — hoist `val app`, create the stop-store instance, pass repository+store to `TodayViewModel.factory` and `AppNavigation`; two imports.
- Modify: `android/app/src/main/java/com/bdhackers/aputui/navigation/AppNavigation.kt` — signature (`shuttleStopStore` last), one import, one `clear()` beside the switch-branch `studentLookupViewModel.clear()`. (Route.Today passing lands in Task 3.)
- Test: `android/app/src/test/java/com/bdhackers/aputui/ShuttleRepositoryTest.kt` (new), `ShuttleStopStoreTest.kt` (new), `TodayViewModelTest.kt` (additions: 1 fake fix per Decision 17, 2 fakes, fixtures, 9 tests), `NavigationTest.kt` (one fake argument + one import).

**Interfaces:**
- Produces: `interface ShuttleSource { fun cachedSchedule(): ShuttleScheduleSet?; suspend fun refreshSchedule(): ShuttleScheduleSet? }` and `class ShuttleRepository(transport: HttpTransport)` (same file, mirroring `AttendanceSource`/`AttendanceRepository`); `interface ShuttleStopStore { load/save/clear }` + `SharedPreferencesShuttleStopStore(context)`; in `today` package: `data class ShuttleHomeUiState(outcome = Hidden, pickerStops = emptyList(), savedStop = null)`, `TodayViewModel.shuttleState: StateFlow<ShuttleHomeUiState>`, `TodayViewModel.selectShuttleStop(stop: String)`.
- Consumes: Task 1 pure core; `HttpTransport.get(url, headers)` (`auth/HttpTransport.kt:9-11`); existing `TodayViewModel` seams — `clock`/`APU_ZONE` (`:58-62,259` area), `todayWeekday` derivation (`:154`), `load()`/`refresh()`/`reset()` (`:66-76` area), `CachedRequest` (`timetable`, `todayWeekday` fields).

- [ ] **Step 1: Write the failing tests**

Create `ShuttleRepositoryTest.kt` exactly as follows (fake mirrors `SignFakeTransport` in `SignRepositoryTest.kt`; note the headers assertion pins the unauthenticated contract):

```kotlin
package com.bdhackers.aputui

import com.bdhackers.aputui.auth.HttpTransport
import com.bdhackers.aputui.schedule.ShuttleRepository
import java.time.LocalDate
import java.time.LocalTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShuttleRepositoryTest {
    @Test
    fun successfulFetchParsesAndCachesWholesaleWithoutAuthHeaders() = runTest {
        val transport = FakeShuttleTransport(body = VALID_JSON)
        val repository = ShuttleRepository(transport)

        val set = repository.refreshSchedule()

        assertEquals("https://api.apiit.edu.my/transix-v2/schedule/active", transport.url)
        assertTrue(transport.headers.isEmpty())
        assertEquals(1, transport.getCalls)
        assertEquals(LocalDate.of(2026, 12, 1), set?.applicableFrom)
        assertEquals(2, set?.trips?.size)
        assertEquals(LocalTime.of(10, 35), set?.trips?.firstOrNull()?.time)
        assertEquals(set, repository.cachedSchedule())
    }

    @Test
    fun secondSuccessfulFetchReplacesCacheWholesale() = runTest {
        val transport = FakeShuttleTransport(body = VALID_JSON)
        val repository = ShuttleRepository(transport)
        val first = repository.refreshSchedule()

        transport.body = REPLACEMENT_JSON
        val second = repository.refreshSchedule()

        assertEquals(2, transport.getCalls)
        assertEquals(1, second?.trips?.size)
        assertEquals("Bayu Jalil", second?.trips?.firstOrNull()?.to)
        assertEquals(second, repository.cachedSchedule())
        assertTrue(first != second)
    }

    @Test
    fun malformedJsonReturnsNullAndKeepsPreviousCache() = runTest {
        val transport = FakeShuttleTransport(body = VALID_JSON)
        val repository = ShuttleRepository(transport)
        val first = repository.refreshSchedule()

        transport.body = "{not json"
        assertNull(repository.refreshSchedule())
        assertEquals(first, repository.cachedSchedule())
    }

    @Test
    fun transportFailureReturnsNullAndKeepsPreviousCache() = runTest {
        val transport = FakeShuttleTransport(body = VALID_JSON)
        val repository = ShuttleRepository(transport)
        val first = repository.refreshSchedule()

        transport.fail = true
        assertNull(repository.refreshSchedule())
        assertEquals(first, repository.cachedSchedule())
    }

    @Test
    fun zeroUsableTripsIsAFailure() = runTest {
        val transport = FakeShuttleTransport(body = ZERO_USABLE_JSON)
        val repository = ShuttleRepository(transport)

        assertNull(repository.refreshSchedule())
        assertNull(repository.cachedSchedule())
    }

    @Test
    fun cancellationPropagatesInsteadOfBecomingHidden() = runTest {
        val transport = FakeShuttleTransport(body = VALID_JSON, cancel = true)
        val repository = ShuttleRepository(transport)

        val thrown = runCatching { repository.refreshSchedule() }.exceptionOrNull()
        assertTrue(thrown is CancellationException)
    }

    private companion object {
        const val VALID_JSON =
            """{"id":175,"name":"WEF 01 December 2026","active":true,"default":true,""" +
                """"applicable_from":"2026-12-01T00:00:00","applicable_to":null,"trips":[""" +
                """{"day":"mon-fri","time":"2026-12-10T10:35:00+08:00","bus_assigned":"NA",""" +
                """"trip_from":{"name":"APU"},"trip_to":{"name":"LRT - Bukit Jalil"}},""" +
                """{"day":"mon-fri","time":"2026-12-10T14:30:00+08:00","bus_assigned":"NA",""" +
                """"trip_from":{"name":"APU"},"trip_to":{"name":"LRT - Bukit Jalil"}}]}"""
        const val REPLACEMENT_JSON =
            """{"applicable_from":"2026-12-01T00:00:00","applicable_to":null,"trips":[""" +
                """{"day":"mon-fri","time":"2026-12-10T09:00:00+08:00",""" +
                """"trip_from":{"name":"APU"},"trip_to":{"name":"Bayu Jalil"}}]}"""
        const val ZERO_USABLE_JSON =
            """{"applicable_from":"2026-12-01T00:00:00","applicable_to":null,"trips":[""" +
                """{"day":"mon-fri","time":"bad","trip_from":{"name":"APU"},""" +
                """"trip_to":{"name":"LRT - Bukit Jalil"}}]}"""
    }
}

private class FakeShuttleTransport(
    var body: String,
    var fail: Boolean = false,
    private val cancel: Boolean = false,
) : HttpTransport {
    var url: String = ""
        private set
    var headers: Map<String, String> = emptyMap()
        private set
    var getCalls = 0
        private set

    override suspend fun get(url: String, headers: Map<String, String>): String {
        getCalls += 1
        this.url = url
        this.headers = headers
        if (cancel) throw CancellationException("cancelled")
        if (fail) throw IllegalStateException("HTTP 500")
        return body
    }

    override suspend fun post(url: String, body: String, headers: Map<String, String>): String =
        error("not used")
}
```

Create `ShuttleStopStoreTest.kt` exactly as follows (Robolectric precedent: `SavedLookupStoreTest.kt`):

```kotlin
package com.bdhackers.aputui

import androidx.test.core.app.ApplicationProvider
import com.bdhackers.aputui.schedule.SharedPreferencesShuttleStopStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ShuttleStopStoreTest {
    private val store = SharedPreferencesShuttleStopStore(
        ApplicationProvider.getApplicationContext(),
    )

    @Test
    fun unsetStoreLoadsNull() {
        assertNull(store.load())
    }

    @Test
    fun savedStopRoundTripsVerbatim() {
        store.save("LRT - Bukit Jalil")
        assertEquals("LRT - Bukit Jalil", store.load())
    }

    @Test
    fun saveTrimsAndOverwritesPreviousStop() {
        store.save("  Bayu Jalil  ")
        assertEquals("Bayu Jalil", store.load())

        store.save("M Vertica")
        assertEquals("M Vertica", store.load())
    }

    @Test
    fun blankSaveIsANoOp() {
        store.save("Bayu Jalil")
        store.save("   ")
        assertEquals("Bayu Jalil", store.load())
    }

    @Test
    fun clearReturnsToUnset() {
        store.save("LRT - Bukit Jalil")
        store.clear()
        assertNull(store.load())
    }
}
```

Additions to `TodayViewModelTest.kt`. Imports (extend the existing import block; all other existing imports/fixtures untouched): `com.bdhackers.aputui.schedule.ShuttleOutcome`, `...ShuttleScheduleSet`, `...ShuttleSource`, `...ShuttleStopStore`, `...ShuttleTrip`, `java.time.LocalDate`, `java.time.LocalTime`.

Fake fix (Decision 17) — in `FakeTodayRepository.refreshExams()`, replace:

```kotlin
        return cachedExams.copy(refreshedAt = "2026-11-25T10:00:00+08:00", fromCache = false)
```

with:

```kotlin
        return (cachedExamSnapshot ?: cachedExams).copy(
            refreshedAt = "2026-11-25T10:00:00+08:00",
            fromCache = false,
        )
```

New fixtures + fakes (append beside `FakeTodayRepository` at the bottom of the file; `fixedClock` there is Wed 2026-11-25 10:00 APU and `cachedTimetable` carries one WED row `"11:00 - 12:00"`, so ends are `[12:00]`):

```kotlin
private fun shuttleSet(applicableTo: LocalDate? = null): ShuttleScheduleSet = ShuttleScheduleSet(
    applicableFrom = LocalDate.of(2026, 11, 1),
    applicableTo = applicableTo,
    trips = listOf(
        ShuttleTrip("mon-fri", LocalTime.of(10, 35), "APU", "LRT - Bukit Jalil"),
        ShuttleTrip("mon-fri", LocalTime.of(14, 30), "APU", "LRT - Bukit Jalil"),
        ShuttleTrip("mon-fri", LocalTime.of(12, 30), "APU", "Test Residence"),
    ),
)

private class FakeShuttleSource(var schedule: ShuttleScheduleSet?) : ShuttleSource {
    private var cached: ShuttleScheduleSet? = null
    var fetchCalls = 0
        private set

    override fun cachedSchedule(): ShuttleScheduleSet? = cached

    override suspend fun refreshSchedule(): ShuttleScheduleSet? {
        fetchCalls += 1
        schedule?.let { cached = it }
        return schedule
    }
}

private class FakeShuttleStopStore(var stop: String? = null) : ShuttleStopStore {
    override fun load(): String? = stop

    override fun save(stop: String) {
        if (stop.isNotBlank()) this.stop = stop.trim()
    }

    override fun clear() {
        stop = null
    }
}
```

New tests (add inside `TodayViewModelTest`, reusing its `runTest`/`setMain`/`advanceUntilIdle` pattern; expected shuttle answer: ends `[12:00]`, now 10:00, threshold 12:00 → `Next(14:30)`):

```kotlin
@Test
fun shuttleShowsNextAfterLastClassWithFreshTimetableAndSavedStop() = runTest {
    Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
    val source = FakeShuttleSource(shuttleSet())
    val store = FakeShuttleStopStore("LRT - Bukit Jalil")
    val viewModel = TodayViewModel(
        FakeTodayRepository(),
        fixedClock,
        StandardTestDispatcher(testScheduler),
        shuttleSource = source,
        shuttleStopStore = store,
    )

    advanceUntilIdle()

    assertEquals(1, source.fetchCalls)
    assertEquals(
        ShuttleOutcome.Next(
            time = LocalTime.of(14, 30),
            destination = "LRT - Bukit Jalil",
            lastClassEnd = LocalTime.of(12, 0),
            applicableFrom = LocalDate.of(2026, 11, 1),
        ),
        viewModel.shuttleState.value.outcome,
    )
    assertEquals(
        listOf("LRT - Bukit Jalil", "Test Residence"),
        viewModel.shuttleState.value.pickerStops,
    )
    assertEquals("LRT - Bukit Jalil", viewModel.shuttleState.value.savedStop)
}

@Test
fun shuttleStaysHiddenWhileLoadingAndFetchesNothing() = runTest {
    Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
    val source = FakeShuttleSource(shuttleSet())
    val viewModel = TodayViewModel(
        FakeTodayRepository(refreshGate = CompletableDeferred()),
        fixedClock,
        StandardTestDispatcher(testScheduler),
        shuttleSource = source,
        shuttleStopStore = FakeShuttleStopStore("LRT - Bukit Jalil"),
    )

    runCurrent()

    assertTrue(viewModel.state.value.loading)
    assertEquals(ShuttleOutcome.Hidden, viewModel.shuttleState.value.outcome)
    assertEquals(0, source.fetchCalls)
}

@Test
fun shuttleHiddenWhenTimetableStaleOfflineOrNoData() = runTest {
    Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))

    val staleSource = FakeShuttleSource(shuttleSet())
    val staleVm = TodayViewModel(
        FakeTodayRepository(cachedCurrent = cachedTimetable.copy(stale = true)),
        fixedClock,
        StandardTestDispatcher(testScheduler),
        shuttleSource = staleSource,
        shuttleStopStore = FakeShuttleStopStore("LRT - Bukit Jalil"),
    )
    advanceUntilIdle()
    assertEquals(ShuttleOutcome.Hidden, staleVm.shuttleState.value.outcome)
    assertEquals(0, staleSource.fetchCalls)

    val offlineSource = FakeShuttleSource(shuttleSet())
    val offlineVm = TodayViewModel(
        FakeTodayRepository(failRefreshes = true, selectedNextClass = null),
        fixedClock,
        StandardTestDispatcher(testScheduler),
        shuttleSource = offlineSource,
        shuttleStopStore = FakeShuttleStopStore("LRT - Bukit Jalil"),
    )
    advanceUntilIdle()
    assertTrue(offlineVm.state.value.offline)
    assertEquals(ShuttleOutcome.Hidden, offlineVm.shuttleState.value.outcome)
    assertEquals(0, offlineSource.fetchCalls)

    val noDataSource = FakeShuttleSource(shuttleSet())
    val noDataVm = TodayViewModel(
        FakeTodayRepository(
            failRefreshes = true,
            cachedCurrent = null,
            cachedNext = null,
            cachedExamSnapshot = null,
            currentDaily = unavailableDaily,
            adjacentDaily = unavailableDaily,
            selectedNextClass = null,
        ),
        fixedClock,
        StandardTestDispatcher(testScheduler),
        shuttleSource = noDataSource,
        shuttleStopStore = FakeShuttleStopStore("LRT - Bukit Jalil"),
    )
    advanceUntilIdle()
    assertFalse(noDataVm.state.value.hasTimetableData)
    assertEquals(ShuttleOutcome.Hidden, noDataVm.shuttleState.value.outcome)
    assertEquals(0, noDataSource.fetchCalls)
}

@Test
fun shuttleStaysVisibleWhenOnlyExamFreshnessIsStale() = runTest {
    Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
    val viewModel = TodayViewModel(
        FakeTodayRepository(cachedExamSnapshot = cachedExams.copy(stale = true)),
        fixedClock,
        StandardTestDispatcher(testScheduler),
        shuttleSource = FakeShuttleSource(shuttleSet()),
        shuttleStopStore = FakeShuttleStopStore("LRT - Bukit Jalil"),
    )

    advanceUntilIdle()

    assertTrue(viewModel.state.value.stale)
    assertFalse(viewModel.state.value.timetableFreshness.stale)
    assertTrue(viewModel.shuttleState.value.outcome is ShuttleOutcome.Next)
}

@Test
fun shuttleFetchFailureHidesCardWithoutTouchingTodayState() = runTest {
    Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
    val viewModel = TodayViewModel(
        FakeTodayRepository(),
        fixedClock,
        StandardTestDispatcher(testScheduler),
        shuttleSource = FakeShuttleSource(null),
        shuttleStopStore = FakeShuttleStopStore("LRT - Bukit Jalil"),
    )

    advanceUntilIdle()

    assertEquals(ShuttleOutcome.Hidden, viewModel.shuttleState.value.outcome)
    // The corruption-path lock: timetable state is exactly the success path.
    assertEquals(listOf(todayClass), viewModel.state.value.todayClasses)
    assertNull(viewModel.state.value.error)
    assertFalse(viewModel.state.value.offline)
}

@Test
fun shuttleExpiredSetIsHidden() = runTest {
    Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
    val viewModel = TodayViewModel(
        FakeTodayRepository(),
        fixedClock,
        StandardTestDispatcher(testScheduler),
        shuttleSource = FakeShuttleSource(shuttleSet(applicableTo = LocalDate.of(2026, 11, 24))),
        shuttleStopStore = FakeShuttleStopStore("LRT - Bukit Jalil"),
    )

    advanceUntilIdle()

    assertEquals(ShuttleOutcome.Hidden, viewModel.shuttleState.value.outcome)
}

@Test
fun shuttleWithoutSavedStopShowsDerivationWithPickerStops() = runTest {
    Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
    val viewModel = TodayViewModel(
        FakeTodayRepository(),
        fixedClock,
        StandardTestDispatcher(testScheduler),
        shuttleSource = FakeShuttleSource(shuttleSet()),
        shuttleStopStore = FakeShuttleStopStore(),
    )

    advanceUntilIdle()

    assertEquals(
        ShuttleOutcome.NoStopChosen(LocalDate.of(2026, 11, 1)),
        viewModel.shuttleState.value.outcome,
    )
    assertEquals(
        listOf("LRT - Bukit Jalil", "Test Residence"),
        viewModel.shuttleState.value.pickerStops,
    )
    assertNull(viewModel.shuttleState.value.savedStop)
}

@Test
fun selectingStopSavesAndRecomputesWithoutAnyRefetch() = runTest {
    Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
    val repository = FakeTodayRepository()
    val source = FakeShuttleSource(shuttleSet())
    val store = FakeShuttleStopStore()
    val viewModel = TodayViewModel(
        repository,
        fixedClock,
        StandardTestDispatcher(testScheduler),
        shuttleSource = source,
        shuttleStopStore = store,
    )
    advanceUntilIdle()
    val timetableCalls = repository.refreshCalls
    val shuttleCalls = source.fetchCalls

    viewModel.selectShuttleStop("Test Residence")

    assertEquals("Test Residence", store.stop)
    assertEquals(
        ShuttleOutcome.Next(
            time = LocalTime.of(12, 30),
            destination = "Test Residence",
            lastClassEnd = LocalTime.of(12, 0),
            applicableFrom = LocalDate.of(2026, 11, 1),
        ),
        viewModel.shuttleState.value.outcome,
    )
    assertEquals(timetableCalls, repository.refreshCalls)
    assertEquals(shuttleCalls, source.fetchCalls)
}

@Test
fun resetHidesShuttleState() = runTest {
    Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
    val viewModel = TodayViewModel(
        FakeTodayRepository(),
        fixedClock,
        StandardTestDispatcher(testScheduler),
        shuttleSource = FakeShuttleSource(shuttleSet()),
        shuttleStopStore = FakeShuttleStopStore("LRT - Bukit Jalil"),
    )
    advanceUntilIdle()
    assertTrue(viewModel.shuttleState.value.outcome is ShuttleOutcome.Next)

    viewModel.reset()

    assertEquals(ShuttleOutcome.Hidden, viewModel.shuttleState.value.outcome)
    assertEquals(emptyList<String>(), viewModel.shuttleState.value.pickerStops)
}
```

`NavigationTest.kt` edit (one argument + one import; the existing named-argument `AppNavigation(...)` call at `:125` gains, after `studentLookupViewModel = ...`):

```kotlin
                    shuttleStopStore = object : ShuttleStopStore {
                        override fun load(): String? = null
                        override fun save(stop: String) = Unit
                        override fun clear() = Unit
                    },
```

with import `com.bdhackers.aputui.schedule.ShuttleStopStore`. Its `TodayViewModel(repository, clock, dispatcher)` construction stays untouched (null shuttle source ⇒ Hidden, no network — the transport fake already errors on any call).

- [ ] **Step 2: Run the tests to verify they fail**

Run: `cd android; $env:JAVA_HOME='C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot'; $env:ANDROID_HOME="$env:LOCALAPPDATA\Android\Sdk"; .\gradlew.bat testDebugUnitTest --tests "*ShuttleRepositoryTest" --tests "*ShuttleStopStoreTest" --tests "*TodayViewModelTest" --tests "*NavigationTest"`.
Expected: FAIL at test compilation — unresolved `ShuttleRepository`/`ShuttleStopStore`/`shuttleState`/`selectShuttleStop` (none exist yet). That is the red state.

- [ ] **Step 3: Create the repository and stop store**

`ShuttleRepository.kt` exactly (host literal pinned; headers always `emptyMap()`):

```kotlin
package com.bdhackers.aputui.schedule

import com.bdhackers.aputui.auth.HttpTransport
import kotlinx.coroutines.CancellationException

interface ShuttleSource {
    fun cachedSchedule(): ShuttleScheduleSet?

    /** Returns the freshly fetched set, or null on any failure (never cached times as current). */
    suspend fun refreshSchedule(): ShuttleScheduleSet?
}

class ShuttleRepository(
    private val transport: HttpTransport,
) : ShuttleSource {
    @Volatile
    private var cached: ShuttleScheduleSet? = null

    override fun cachedSchedule(): ShuttleScheduleSet? = cached

    override suspend fun refreshSchedule(): ShuttleScheduleSet? {
        val parsed = try {
            parseShuttleSchedule(transport.get(SCHEDULE_URL, emptyMap()))
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Exception) {
            null
        }
        // Replaced wholesale per successful fetch; failures keep the last good set
        // for stop-tap recompute only. Callers must treat null as hidden, never
        // fall back to cachedSchedule() after a failed refresh.
        if (parsed != null) cached = parsed
        return parsed
    }

    companion object {
        const val SCHEDULE_URL = "https://api.apiit.edu.my/transix-v2/schedule/active"
    }
}
```

`ShuttleStopStore.kt` exactly (Decision 6):

```kotlin
package com.bdhackers.aputui.schedule

import android.content.Context

/** Stores only the shuttle stop name the student chose. No credentials or tokens. */
interface ShuttleStopStore {
    fun load(): String?
    fun save(stop: String)
    fun clear()
}

class SharedPreferencesShuttleStopStore(context: Context) : ShuttleStopStore {
    private val preferences = context.applicationContext
        .getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

    override fun load(): String? =
        preferences.getString(KEY, "").orEmpty().trim().takeIf { it.isNotEmpty() }

    override fun save(stop: String) {
        val value = stop.trim()
        if (value.isEmpty()) return
        preferences.edit().putString(KEY, value).apply()
    }

    override fun clear() {
        preferences.edit().remove(KEY).apply()
    }

    private companion object {
        const val PREFERENCES = "apchase_shuttle_stop"
        const val KEY = "stop"
    }
}
```

- [ ] **Step 4: Wire `TodayViewModel` (additive only)**

Imports — add to the existing block:

```kotlin
import com.bdhackers.aputui.schedule.ShuttleOutcome
import com.bdhackers.aputui.schedule.ShuttleScheduleSet
import com.bdhackers.aputui.schedule.ShuttleSource
import com.bdhackers.aputui.schedule.ShuttleStopStore
import com.bdhackers.aputui.schedule.classEndTimesToday
import com.bdhackers.aputui.schedule.selectNextShuttle
import com.bdhackers.aputui.schedule.shuttleDayType
import com.bdhackers.aputui.schedule.shuttlePickerStops
import java.time.LocalTime
```

Type — insert directly after `TodayUiState` (before `class TodayViewModel`):

```kotlin
data class ShuttleHomeUiState(
    val outcome: ShuttleOutcome = ShuttleOutcome.Hidden,
    val pickerStops: List<String> = emptyList(),
    val savedStop: String? = null,
)
```

Constructor + flows — replace:

```kotlin
class TodayViewModel(
    private val repository: ApuRepository,
    private val clock: Clock = Clock.systemUTC(),
    private val workDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {
    private val _state = MutableStateFlow(TodayUiState())
    val state: StateFlow<TodayUiState> = _state.asStateFlow()
    private var loadJob: Job? = null
```

with:

```kotlin
class TodayViewModel(
    private val repository: ApuRepository,
    private val clock: Clock = Clock.systemUTC(),
    private val workDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val shuttleSource: ShuttleSource? = null,
    private val shuttleStopStore: ShuttleStopStore? = null,
) : ViewModel() {
    private val _state = MutableStateFlow(TodayUiState())
    val state: StateFlow<TodayUiState> = _state.asStateFlow()
    private val _shuttleState = MutableStateFlow(ShuttleHomeUiState())
    val shuttleState: StateFlow<ShuttleHomeUiState> = _shuttleState.asStateFlow()
    private var loadJob: Job? = null
    private var lastShuttleEnds: List<LocalTime> = emptyList()
```

`load()` — after `_state.update { it.copy(loading = true, error = null) }` insert `_shuttleState.value = ShuttleHomeUiState()` (loading gate hides immediately, including on PTR); after `_state.value = withContext(workDispatcher) { request.refreshedState() }` append `refreshShuttle()`. The `request == null` early return already left shuttle Hidden via the reset — confirm no fetch arm is added there.

Ends stash points — in `CachedRequest.cachedState()`, immediately before its `return TodayUiState(` add:

```kotlin
        lastShuttleEnds = classEndTimesToday(timetable?.classes.orEmpty(), todayWeekday)
```

In `CachedRequest.refreshedState()`, immediately before its final `return TodayUiState(` add the same line (there `timetable` is the refreshed-or-cached resolved snapshot, shadowing the receiver — that shadowing is intended and must be preserved):

```kotlin
        lastShuttleEnds = classEndTimesToday(timetable?.classes.orEmpty(), todayWeekday)
```

New methods — insert after `hardRefresh()` (before `reset()`):

```kotlin
    /** Saves the chosen stop and recomputes from the cached set; never refetches. */
    fun selectShuttleStop(stop: String) {
        shuttleStopStore?.save(stop)
        val set = shuttleSource?.cachedSchedule() ?: return
        _shuttleState.value = computeShuttleState(set)
    }

    private suspend fun refreshShuttle() {
        val source = shuttleSource
        if (source == null || shuttleHiddenByTimetable()) {
            _shuttleState.value = ShuttleHomeUiState()
            return
        }
        val set = try {
            source.refreshSchedule()
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            null
        }
        _shuttleState.value = computeShuttleState(set)
    }

    private fun shuttleHiddenByTimetable(): Boolean {
        val state = _state.value
        return state.loading || state.timetableFreshness.stale || state.offline ||
            state.error != null || !state.hasTimetableData
    }

    private fun computeShuttleState(set: ShuttleScheduleSet?): ShuttleHomeUiState {
        if (set == null || shuttleHiddenByTimetable()) return ShuttleHomeUiState()
        val now = clock.instant().atZone(APU_ZONE)
        val savedStop = shuttleStopStore?.load()
        return ShuttleHomeUiState(
            outcome = selectNextShuttle(
                ends = lastShuttleEnds,
                now = now.toLocalTime(),
                today = now.toLocalDate(),
                dayType = shuttleDayType(now.dayOfWeek),
                savedStop = savedStop,
                set = set,
            ),
            pickerStops = shuttlePickerStops(set),
            savedStop = savedStop,
        )
    }
```

`reset()` — replace body with:

```kotlin
    fun reset() {
        loadJob?.cancel()
        _state.value = TodayUiState(loading = false)
        _shuttleState.value = ShuttleHomeUiState()
        lastShuttleEnds = emptyList()
    }
```

Factory — replace the existing `factory(repository)` with:

```kotlin
        fun factory(
            repository: ApuRepository,
            shuttleSource: ShuttleSource? = null,
            shuttleStopStore: ShuttleStopStore? = null,
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                TodayViewModel(
                    repository,
                    shuttleSource = shuttleSource,
                    shuttleStopStore = shuttleStopStore,
                )
            }
        }
```

Note: `lastShuttleEnds` is written from `cachedState()`/`refreshedState()` which run on `workDispatcher` inside the existing load path, exactly like the `_state` writes they feed — no new threading surface. Confirm no other `_state` write is added anywhere in this task.

- [ ] **Step 5: Wire application, activity, and navigation**

`ApuApplication.kt` — add import `com.bdhackers.aputui.schedule.ShuttleRepository` and, after `signRepository`, one lazy:

```kotlin
    val shuttleRepository: ShuttleRepository by lazy { ShuttleRepository(httpTransport) }
```

`MainActivity.kt` — three edits. (a) After `val repository = (application as ApuApplication).repository` insert:

```kotlin
        val app = application as ApuApplication
        val shuttleStopStore = SharedPreferencesShuttleStopStore(applicationContext)
```

(b) Delete the later duplicate `val app = application as ApuApplication` line (it currently sits just before `AttendanceViewModel` creation; leaving both is a compile error). (c) Replace `TodayViewModel.factory(repository)` with `TodayViewModel.factory(repository, app.shuttleRepository, shuttleStopStore)`, and add `shuttleStopStore,` as the final argument of the existing positional `AppNavigation(...)` call (after `studentLookupViewModel,`). Imports: `com.bdhackers.aputui.schedule.SharedPreferencesShuttleStopStore`. The same instance goes to both — intentional (Decision 16).

`AppNavigation.kt` — (a) import `com.bdhackers.aputui.schedule.ShuttleStopStore`; (b) signature: after `studentLookupViewModel: QuickLookupViewModel,` add `shuttleStopStore: ShuttleStopStore,`; (c) in `onSwitchStudent`'s `if (switched)` branch, immediately after `studentLookupViewModel.clear()` insert:

```kotlin
                                    shuttleStopStore.clear()
```

Nothing else in `AppNavigation.kt` changes in this task (Today collection/passing is Task 3); the Lookup-route `onClear` and all `signOut()` paths stay untouched. `NavigationTest.kt` gains the fake argument from Step 1 so the suite compiles.

- [ ] **Step 6: Run the targeted tests, then the full suite**

Targeted: `cd android; $env:JAVA_HOME='C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot'; $env:ANDROID_HOME="$env:LOCALAPPDATA\Android\Sdk"; .\gradlew.bat testDebugUnitTest --tests "*ShuttleRepositoryTest" --tests "*ShuttleStopStoreTest" --tests "*TodayViewModelTest" --tests "*NavigationTest"`.
Expected: PASS (all pre-existing `TodayViewModelTest`/`NavigationTest` tests unchanged, plus the 9 new shuttle VM tests and both new suites).

Full suite: same prefix, then `.\gradlew.bat testDebugUnitTest assembleDebug`.
Expected: PASS — full suite green, debug APK assembled. (Today UI unchanged so far; the card does not exist yet — expected.)

- [ ] **Step 7: Commit**

`git add android/app/src/main/java/com/bdhackers/aputui/schedule/ShuttleRepository.kt android/app/src/main/java/com/bdhackers/aputui/schedule/ShuttleStopStore.kt android/app/src/main/java/com/bdhackers/aputui/today/TodayViewModel.kt android/app/src/main/java/com/bdhackers/aputui/ApuApplication.kt android/app/src/main/java/com/bdhackers/aputui/MainActivity.kt android/app/src/main/java/com/bdhackers/aputui/navigation/AppNavigation.kt android/app/src/test/java/com/bdhackers/aputui/ShuttleRepositoryTest.kt android/app/src/test/java/com/bdhackers/aputui/ShuttleStopStoreTest.kt android/app/src/test/java/com/bdhackers/aputui/TodayViewModelTest.kt android/app/src/test/java/com/bdhackers/aputui/NavigationTest.kt`

`git commit -m "feat(today): wire shuttle fetch, stop store, and Today state Refs #10"`

Do not push; do not close #10.

---

### Task 3: Today card + picker dialog

**Files:**
- Modify: `android/app/src/main/java/com/bdhackers/aputui/today/TodayScreen.kt` — imports, signature (2 defaulted parameters before `clock`), one call site between `TodayClassesBlock` and `ExamBlock`, `ShuttleDateFormat` beside the other formatters, new private `ShuttleHomeBlock` + `ShuttleStopDialog`.
- Modify: `android/app/src/main/java/com/bdhackers/aputui/navigation/AppNavigation.kt` — Today route only (collect `shuttleState`, pass two arguments).
- Test: `android/app/src/test/java/com/bdhackers/aputui/TodayScreenTest.kt` — 8 new tests + 4 fixtures + imports; all existing tests untouched.

**Interfaces:**
- Consumes: `ShuttleHomeUiState`/`ShuttleOutcome` (Tasks 1–2), `shuttleApplicableFrom` (Task 1), already-imported `BoardSection`/`BoardEmpty`/`TimeFormat`/`remember`/`mutableStateOf` in `TodayScreen.kt`; `BoardAction`/`BoardTitle`/`BoardActionVariant` already exist in `ui/theme/Board.kt` (new imports here). `BoardSection(index: String? = null, title: String, trailing: String? = null)` — omitting `index` is the unnumbered form (checklist-card precedent).
- Produces: `TodayScreen(..., shuttle: ShuttleHomeUiState = ShuttleHomeUiState(), onSelectShuttleStop: ((String) -> Unit)? = null, ...)` — both defaulted, so every existing call site compiles and renders unchanged (all call sites use named arguments for `clock` — verified in the lowest-attendance plan and re-verified at plan time for `AppNavigation` + `TodayScreenTest`).

- [ ] **Step 1: Write the failing tests**

Add to `TodayScreenTest.kt`: imports `com.bdhackers.aputui.schedule.ShuttleOutcome` (after the `banner` imports), `com.bdhackers.aputui.today.ShuttleHomeUiState` (after `TodayScreen` import), `java.time.LocalDate`, `java.time.LocalTime`. (`assertTrue`, `performClick`, `performScrollTo`, `CompositionLocalProvider`/`Density` are already imported.) Fixtures beside `lowestStrip`:

```kotlin
private const val SHUTTLE_ATTRIBUTION =
    "Schedule effective 1 December 2026 · APU Campus Connect. Times are estimated " +
        "and buses can depart when full."

private val shuttleNext = ShuttleHomeUiState(
    outcome = ShuttleOutcome.Next(
        time = LocalTime.of(17, 30),
        destination = "LRT - Bukit Jalil",
        lastClassEnd = LocalTime.of(17, 0),
        applicableFrom = LocalDate.of(2026, 12, 1),
    ),
    pickerStops = listOf("LRT - Bukit Jalil", "Test Residence"),
    savedStop = "LRT - Bukit Jalil",
)

private val shuttleNoStop = ShuttleHomeUiState(
    outcome = ShuttleOutcome.NoStopChosen(LocalDate.of(2026, 12, 1)),
    pickerStops = listOf("LRT - Bukit Jalil", "Test Residence"),
    savedStop = null,
)
```

Tests (note: `populatedState` has next class + today classes + next exam, so sections 01–03 and the checklist all render; `now` there is Wed 10:00 APU):

```kotlin
@Test
fun shuttleNextShowsTimeDetailAttributionAndChangeStopBetween02And03() {
    composeRule.setContent {
        ApuCompanionTheme {
            TodayScreen(
                state = populatedState,
                onRefresh = {},
                shuttle = shuttleNext,
                clock = fixedClock(now),
            )
        }
    }

    composeRule.onNodeWithText("Shuttle home").performScrollTo().assertIsDisplayed()
    composeRule.onNodeWithText("17:30 to LRT - Bukit Jalil").assertIsDisplayed()
    composeRule.onNodeWithText("After your last class at 17:00").assertIsDisplayed()
    composeRule.onNodeWithText(SHUTTLE_ATTRIBUTION).assertIsDisplayed()
    composeRule.onNodeWithText("Change stop").assertIsDisplayed()
    composeRule.onAllNodesWithText("Choose stop").assertCountEquals(0)

    // Unnumbered, strictly between 02 Today's classes and 03 Next exam.
    val classesTop = composeRule.onNodeWithText("Today's classes").fetchSemanticsNode().boundsInRoot.top
    val shuttleTop = composeRule.onNodeWithText("Shuttle home").fetchSemanticsNode().boundsInRoot.top
    val examTop = composeRule.onNodeWithText("Next exam").fetchSemanticsNode().boundsInRoot.top
    assertTrue("shuttle must render below 02", shuttleTop > classesTop)
    assertTrue("shuttle must render above 03", shuttleTop < examTop)
    composeRule.onNodeWithText("01").assertExists()
    composeRule.onNodeWithText("02").assertExists()
    composeRule.onNodeWithText("03").assertExists()
}

@Test
fun shuttleNoShuttleAfterAndNotServedShowBoardEmptyCopyWithAttribution() {
    composeRule.setContent {
        ApuCompanionTheme {
            TodayScreen(
                state = populatedState,
                onRefresh = {},
                shuttle = ShuttleHomeUiState(
                    outcome = ShuttleOutcome.NoShuttleAfterLast(
                        destination = "LRT - Bukit Jalil",
                        lastClassEnd = LocalTime.of(20, 0),
                        applicableFrom = LocalDate.of(2026, 12, 1),
                    ),
                    pickerStops = shuttleNext.pickerStops,
                    savedStop = "LRT - Bukit Jalil",
                ),
                clock = fixedClock(now),
            )
        }
    }
    composeRule.onNodeWithText(
        "No shuttle to LRT - Bukit Jalil after your last class today.",
    ).performScrollTo().assertIsDisplayed()
    composeRule.onNodeWithText(SHUTTLE_ATTRIBUTION).assertIsDisplayed()
    composeRule.onNodeWithText("Change stop").assertIsDisplayed()

    composeRule.setContent {
        ApuCompanionTheme {
            TodayScreen(
                state = populatedState,
                onRefresh = {},
                shuttle = ShuttleHomeUiState(
                    outcome = ShuttleOutcome.StopNotServed(
                        destination = "Vanished Stop",
                        applicableFrom = LocalDate.of(2026, 12, 1),
                    ),
                    pickerStops = shuttleNext.pickerStops,
                    savedStop = "Vanished Stop",
                ),
                clock = fixedClock(now),
            )
        }
    }
    composeRule.onNodeWithText(
        "No shuttle service to Vanished Stop in the current schedule.",
    ).performScrollTo().assertIsDisplayed()
    composeRule.onNodeWithText(SHUTTLE_ATTRIBUTION).assertIsDisplayed()
}

@Test
fun shuttleNoStopShowsChooseBodyAndActionWithoutChangeFooter() {
    composeRule.setContent {
        ApuCompanionTheme {
            TodayScreen(
                state = populatedState,
                onRefresh = {},
                shuttle = shuttleNoStop,
                clock = fixedClock(now),
            )
        }
    }

    composeRule.onNodeWithText("Shuttle home").performScrollTo().assertIsDisplayed()
    composeRule.onNodeWithText("Choose your stop to see the next shuttle home.").assertIsDisplayed()
    composeRule.onNodeWithText("Choose stop").assertIsDisplayed()
    composeRule.onNodeWithText(SHUTTLE_ATTRIBUTION).assertIsDisplayed()
    composeRule.onAllNodesWithText("Change stop").assertCountEquals(0)
}

@Test
fun shuttleHiddenEmitsNothingInAnyTodayState() {
    // Default parameter: exactly the pre-slice rendering (signed-out parity lock).
    composeRule.setContent {
        ApuCompanionTheme {
            TodayScreen(state = populatedState, onRefresh = {}, clock = fixedClock(now))
        }
    }
    composeRule.onAllNodesWithText("Shuttle home").assertCountEquals(0)

    // Hidden outcome stays hidden even on a stale Today state; gates are the
    // ViewModel's job (Task 2), the screen only ever renders Visible outcomes.
    composeRule.setContent {
        ApuCompanionTheme {
            TodayScreen(
                state = populatedState.copy(offline = true, stale = true, error = "x"),
                onRefresh = {},
                shuttle = ShuttleHomeUiState(),
                clock = fixedClock(now),
            )
        }
    }
    composeRule.onAllNodesWithText("Shuttle home").assertCountEquals(0)
    composeRule.onAllNodesWithText(SHUTTLE_ATTRIBUTION).assertCountEquals(0)
}

@Test
fun shuttlePickerListsDerivedStopsAndSavingDismisses() {
    var picked: String? = null
    composeRule.setContent {
        ApuCompanionTheme {
            TodayScreen(
                state = populatedState,
                onRefresh = {},
                shuttle = shuttleNoStop,
                clock = fixedClock(now),
                onSelectShuttleStop = { picked = it },
            )
        }
    }

    composeRule.onNodeWithText("Choose stop").performClick()
    composeRule.onNodeWithText("LRT - Bukit Jalil").assertIsDisplayed()
    composeRule.onNodeWithText("Test Residence").assertIsDisplayed()
    composeRule.onNodeWithText("Cancel").assertIsDisplayed()

    composeRule.onNodeWithText("Test Residence").performClick()

    assertEquals("Test Residence", picked)
    // Dialog closed; the no-stop card itself never renders stop names.
    composeRule.onAllNodesWithText("Test Residence").assertCountEquals(0)
}

@Test
fun shuttleChangeStopAlsoOpensPicker() {
    composeRule.setContent {
        ApuCompanionTheme {
            TodayScreen(
                state = populatedState,
                onRefresh = {},
                shuttle = shuttleNext,
                clock = fixedClock(now),
                onSelectShuttleStop = {},
            )
        }
    }

    composeRule.onNodeWithText("Change stop").performScrollTo().performClick()
    composeRule.onNodeWithText("Test Residence").assertIsDisplayed()
    composeRule.onNodeWithText("Cancel").performClick()
    composeRule.onAllNodesWithText("Test Residence").assertCountEquals(0)
}

@Test
fun shuttleShowsWhileLowestStripAbsent() {
    // Public tier: shuttle depends on timetable state only, never sign-in state.
    // (lowestAttendance defaults to null here, as signed-out Today renders.)
    composeRule.setContent {
        ApuCompanionTheme {
            TodayScreen(
                state = populatedState,
                onRefresh = {},
                shuttle = shuttleNext,
                clock = fixedClock(now),
            )
        }
    }

    composeRule.onNodeWithText("Shuttle home").performScrollTo().assertIsDisplayed()
    composeRule.onAllNodesWithText("Lowest attendance").assertCountEquals(0)
}

@Test
fun shuttleStaysReadableAtTwoHundredPercentFont() {
    composeRule.setContent {
        CompositionLocalProvider(
            LocalDensity provides Density(LocalDensity.current.density, 2f),
        ) {
            ApuCompanionTheme {
                TodayScreen(
                    state = populatedState,
                    onRefresh = {},
                    shuttle = shuttleNext,
                    clock = fixedClock(now),
                )
            }
        }
    }

    composeRule.onNodeWithText("Shuttle home").performScrollTo().assertIsDisplayed()
    composeRule.onNodeWithText("17:30 to LRT - Bukit Jalil").assertIsDisplayed()
    composeRule.onNodeWithText("After your last class at 17:00").assertIsDisplayed()
    composeRule.onNodeWithText(SHUTTLE_ATTRIBUTION).assertIsDisplayed()
}
```

Note on the placement test: `boundsInRoot` is compared without scrolling first — the `verticalScroll` column lays out all children at full height, so the tops are meaningful off-screen (lowest-attendance test precedent). Do not add `performScrollTo()` before the fetches.

- [ ] **Step 2: Run the tests to verify they fail**

Run: `cd android; $env:JAVA_HOME='C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot'; $env:ANDROID_HOME="$env:LOCALAPPDATA\Android\Sdk"; .\gradlew.bat testDebugUnitTest --tests "*TodayScreenTest"`.
Expected: FAIL at test compilation — unresolved `shuttle`/`onSelectShuttleStop` parameters on `TodayScreen` (they do not exist yet). The pre-existing tests would still pass if the new ones were removed; compilation failure is the red state.

- [ ] **Step 3: Wire `Route.Today` in `AppNavigation.kt`**

Replace the Today route block exactly (collection order below; `lowestAttendance` computation untouched):

```kotlin
            composable(Route.Today) {
                val todayState by todayViewModel.state.collectAsStateWithLifecycle()
                val shuttleState by todayViewModel.shuttleState.collectAsStateWithLifecycle()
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
                    shuttle = shuttleState,
                    onSelectShuttleStop = todayViewModel::selectShuttleStop,
                )
            }
```

`onRefresh`/`onHardRefresh` still point only at `todayViewModel` — PTR refetching shuttle is via `load()` itself (Decision 4), no new wiring. Confirm no other route changes (the Task 2 `clear()` beside the switch clear stays as the only other `AppNavigation` diff).

- [ ] **Step 4: Add parameters, call site, and card composables in `TodayScreen.kt`**

Imports — add (foundation/ui ones beside the existing foundation imports; theme ones beside the existing theme block):

```kotlin
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.window.Dialog
import com.bdhackers.aputui.schedule.ShuttleOutcome
import com.bdhackers.aputui.schedule.shuttleApplicableFrom
import com.bdhackers.aputui.ui.theme.BoardAction
import com.bdhackers.aputui.ui.theme.BoardActionVariant
import com.bdhackers.aputui.ui.theme.BoardTitle
```

(`Box`/`height` may already be present via transitive-looking imports — they are not in the current file; add all of the above. `ShuttleHomeUiState` needs no import: same `today` package.)

Formatter — beside `TimeFormat`:

```kotlin
private val ShuttleDateFormat = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH)
```

Signature — replace:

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

with:

```kotlin
fun TodayScreen(
    state: TodayUiState,
    onRefresh: () -> Unit,
    onHardRefresh: (() -> Unit)? = null,
    lowestAttendance: LowestAttendanceStrip? = null,
    shuttle: ShuttleHomeUiState = ShuttleHomeUiState(),
    onSelectShuttleStop: ((String) -> Unit)? = null,
    clock: Clock = SystemClock,
    tickIntervalMs: Long = 30_000L,
) {
```

Call site — immediately after `TodayClassesBlock(...)` and before `ExamBlock(...)` inside the `else` branch:

```kotlin
                ShuttleHomeBlock(
                    shuttle = shuttle,
                    onSelectShuttleStop = onSelectShuttleStop,
                )
```

New composables — place directly after `TodayClassesBlock` (before `ExamBlock`). `Hidden` returns before any node is emitted (no section, spacer, or rule). The attribution date comes from `shuttleApplicableFrom(outcome)` so its null-for-Hidden contract is enforced by the pure layer; `BoardRow` has no click parameter, hence the clickable `Box` wrapper (Decision 15).

```kotlin
@Composable
private fun ShuttleHomeBlock(
    shuttle: ShuttleHomeUiState,
    onSelectShuttleStop: ((String) -> Unit)?,
) {
    val outcome = shuttle.outcome
    if (outcome is ShuttleOutcome.Hidden) return
    var pickerOpen by remember { mutableStateOf(false) }
    val onPick: (String) -> Unit = { stop ->
        onSelectShuttleStop?.invoke(stop)
        pickerOpen = false
    }

    BoardSection(title = "Shuttle home")
    when (outcome) {
        is ShuttleOutcome.Next -> {
            Text(
                text = outcome.time.format(TimeFormat) + " to " + outcome.destination,
                style = BoardValue,
                color = boardPalette().ink,
            )
            Text(
                text = "After your last class at " + outcome.lastClassEnd.format(TimeFormat),
                style = BoardBody,
                color = boardPalette().muted,
            )
        }
        is ShuttleOutcome.NoShuttleAfterLast -> BoardEmpty(
            "No shuttle to " + outcome.destination + " after your last class today.",
        )
        is ShuttleOutcome.StopNotServed -> BoardEmpty(
            "No shuttle service to " + outcome.destination + " in the current schedule.",
        )
        is ShuttleOutcome.NoStopChosen -> Text(
            text = "Choose your stop to see the next shuttle home.",
            style = BoardBody,
            color = boardPalette().muted,
        )
        is ShuttleOutcome.Hidden -> Unit
    }
    shuttleApplicableFrom(outcome)?.let { effective ->
        Text(
            text = "Schedule effective " + effective.format(ShuttleDateFormat) +
                " · APU Campus Connect. Times are estimated and buses can depart when full.",
            style = BoardLabel,
            color = boardPalette().muted,
        )
    }
    if (outcome is ShuttleOutcome.NoStopChosen) {
        BoardAction(label = "Choose stop", onClick = { pickerOpen = true })
    } else {
        BoardAction(label = "Change stop", onClick = { pickerOpen = true })
    }
    if (pickerOpen) {
        ShuttleStopDialog(
            stops = shuttle.pickerStops,
            onDismiss = { pickerOpen = false },
            onPick = onPick,
        )
    }
}

@Composable
private fun ShuttleStopDialog(
    stops: List<String>,
    onDismiss: () -> Unit,
    onPick: (String) -> Unit,
) {
    val palette = boardPalette()
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(4.dp))
                .background(palette.paper)
                .padding(20.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp)
                    .background(palette.signal),
            ) {}
            Text(text = "Choose stop", style = BoardTitle, color = palette.ink)
            if (stops.isEmpty()) {
                BoardEmpty("No stops available.")
            } else {
                stops.forEach { stop ->
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onPick(stop) }
                            .semantics { contentDescription = "Shuttle stop " + stop },
                    ) {
                        BoardRow(leading = "Stop", value = stop)
                    }
                }
            }
            BoardAction(
                label = "Cancel",
                onClick = onDismiss,
                variant = BoardActionVariant.Quiet,
            )
        }
    }
}
```

- [ ] **Step 5: Run the targeted tests, then the full suite**

Targeted: `cd android; $env:JAVA_HOME='C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot'; $env:ANDROID_HOME="$env:LOCALAPPDATA\Android\Sdk"; .\gradlew.bat testDebugUnitTest --tests "*TodayScreenTest"`.
Expected: PASS (18 pre-existing + lowest-attendance tests + 8 new shuttle tests).

Full suite: same prefix, then `.\gradlew.bat testDebugUnitTest assembleDebug`.
Expected: PASS — everything green, debug APK assembled (this APK is the device-gate artifact).

- [ ] **Step 6: Commit**

`git add android/app/src/main/java/com/bdhackers/aputui/navigation/AppNavigation.kt android/app/src/main/java/com/bdhackers/aputui/today/TodayScreen.kt android/app/src/test/java/com/bdhackers/aputui/TodayScreenTest.kt`

`git commit -m "feat(today): show shuttle home card and stop picker Refs #10"`

Do not push; do not close #10.

---

## Final verification (parent session, after Task 3)

Sequence is fixed: full suite → code-review gate → push → Tab A device gate. Do not reorder the review gate after the push, and do not start the device gate on an unreviewed build. **§6 trigger 1 (device mismatch) blocks closure even after a clean review/push — escalate, do not close #10.**

1. **Full suite:** `cd android; $env:JAVA_HOME='C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot'; $env:ANDROID_HOME="$env:LOCALAPPDATA\Android\Sdk"; .\gradlew.bat testDebugUnitTest assembleDebug`. Expected: PASS, zero failures. Confirm `git status` shows nothing uncommitted apart from this plan file if not yet committed with the spec.
2. **Code-review gate:** review the #10 range (spec commit..HEAD, or the three task commits) against the spec. Must explicitly confirm, in order:
   - Footprint: `git diff --name-only` over the range lists only the Global-Constraints files; `crates/`, Gradle files, and `TodayUiState` fields untouched (`today/TodayViewModel.kt` diff is additive: constructor defaults, one new type, one new flow, stash/fetch/compute methods, factory params).
   - **No `todayClasses` derivation:** `rg -n "todayClasses|nextClass" android/app/src/main/java/com/bdhackers/aputui/schedule/ShuttleSchedule.kt android/app/src/main/java/com/bdhackers/aputui/schedule/ShuttleRepository.kt` returns nothing; selector inputs are weekday-row ends only.
   - **No auth / no invented stops:** shuttle diff contains no `AuthSession`, `Bearer`, or `x-api-key`; prod code contains `"APU"`/`"Mosque"` sentinels only — `"LRT - Bukit Jalil"`/`"Bayu Jalil"` appear only in tests/fixtures.
   - Gates + failure honesty (Decisions 2, 5, 9, 10): pre-fetch gate, `timetableFreshness.stale` scoping, separate-flow isolation, `Hidden` emits nothing. Confirm the exam-stale-only test and fetch-failure corruption lock passed as written.
   - Switch-clear placement: exactly one `shuttleStopStore.clear()` beside the switch-branch clear; Lookup `onClear` and sign-out paths untouched.
   - Decisions 8/11/13/14 spot-check against diff (grammar mirror comment present; attribution in no-stop state; weekend rule; `isNull` before `optString`).
3. **Push:** push the reviewed commits. Still do not close #10 from a commit message; closure follows the device gate (parent's call).
4. **Tab A device gate (spec §9 device + §6 trigger 1) — BLOCKING.** The agent never signs into APSpace; the comparison browsing is the user's own supervised session (Via browser), exactly as in prior probes.
   - Connect Tab A: `adb connect 192.168.0.17:5555` (home Wi-Fi); if unreachable, `adb connect 192.168.137.50:5555` (hotspot). Verify the connected serial is Tab A before installing anything; never target another device.
   - Install with data retained: `adb -s <TabA-serial> install -r android/app/build/outputs/apk/debug/app-debug.apk`. Never uninstall or clear data.
   - Record, on the tablet's real profile timetable: **(a)** device wall-clock APU time, **(b)** derived last class end (the `After your last class at <HH:mm>` line, or the hidden/no-classes state), **(c)** the app's next-shuttle answer (or which §7.4 state rendered).
   - **Picker:** open `Choose stop`, select `LRT - Bukit Jalil` explicitly, confirm the card updates to that stop with no timetable flicker/refetch. Confirm the picker list matches served `APU → …` stops (no Mosque, no inbound-only entries).
   - **Cross-check (trigger 1):** with the user's own APSpace login in Via (if the session persists), open Bus Shuttle Services for the **same stop and day-type** and record its answer + the official page/PDF effective date. All three (app, APSpace page, PDF effective-from) must agree. **If logged out: report "not cross-checked", stop, and wait for the user to log in — do not sign in, do not skip to closure.** Any disagreement (app ≠ page for same stop/day) is §6 trigger 1: **DO NOT CLOSE #10; escalate with the recorded (a)/(b)/(c) triple and the page answer.**
   - Also verify: day-type expectation for the check day (weekday `mon-fri` vs weekend hidden/`NoShuttleAfterLast` per §7.5); trigger-3 sanity (last-class line matches the real timetable's last weekday row end); signed-out Today (sign out last, after cross-checks — public card unchanged, `01`–`04` intact); 200% system font readability of card + picker; logcat throughout: no `FATAL EXCEPTION`.
   - Report hygiene: record times, stop names, and effective dates only — no tokens, credentials, cookies, or `bus_assigned` values.
   - Closure condition: cross-check agrees (or, if the account/day legitimately yields a hidden card, the hidden reason is recorded and unit/Compose coverage carries the visible states — say so explicitly). Only then may the parent close #10.

## Risks carried into implementation (from spec §10, condensed)

- **Wrong-data stranding (highest):** estimated, depart-when-full service answered confidently. Mitigations pinned: `now`-inclusive threshold, effective-date attribution on every visible state, hide-on-any-freshness-failure, no cached-as-current. Residual risk is why device gate 4 blocks closure.
- **Tick drift (Decision 12):** within a long Today session the displayed bus can depart; PTR/load recomputes. Accepted for v1; watch for it during the device gate (record wall-clock at check time, not at install time).
- **Silent mid-term / exception-day reissue:** APU can reissue the active set (or publish PDF-only holiday exceptions, Dec-2025 precedent) without the API changing. Refetch-on-load bounds exposure; attribution date makes staleness detectable in reports. No push channel exists.
- **Contract drift (§6 triggers 2/4):** path/field renames, auth flip, or a superseded set served without a detectable window. Narrow 4-field parser + fail-hidden; any sighting stops the slice (NO-GO), it does not get a fallback.
- **Trigger-3 data risk:** if Tab A's real `TimetableClass.time` strings escape the pinned grammar, derivation silently thins (rows excluded) or hides. The device gate's (b) check is the detector; a mismatch is a re-scope (possible Rust `DailySnapshot` change), never a `todayClasses` fallback smuggled into this slice.
- **Maintenance tail:** one narrow GET client + selector + picker; no data to reissue per term. If APU retires Transix, the card hides forever and the slice should be removed.