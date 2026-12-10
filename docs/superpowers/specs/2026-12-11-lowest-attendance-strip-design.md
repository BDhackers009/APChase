# Lowest attendance strip on Today — design (2026-12-11)

Baseline: HEAD `1af60e2` (ICS export #7 shipped). Issue #8. Design only — no code in this slice.

## Intent

A signed-in student opening Today should see, at the bottom, the one current-semester
module where they have missed the most ground — without opening the Attendance tab.
Signed-out Today must stay byte-identical. This is a derived display over data the
Attendance tab already loaded this session: no new endpoint, no new fetch, no new
screen, no alerts.

## Problem evidence (primary sources at HEAD)

### Attendance data model — percentages are computed client-side

- Server payload is parsed into `AttendanceRecord(semester, module, subject,
  totalClasses, absent)` from `SEMESTER`, `SUBJECT_CODE`/`MODULE_CODE`, a
  subject-name key chain, `TOTAL_CLASSES`, `TOTAL_ABSENT`
  (`attendance/AttendanceRepository.kt:9-15,100-126`). No percentage arrives from
  the server.
- `buildSummary` groups records by the `SEMESTER` **string** and computes every
  percentage locally: subject `percent` is the rounded `Int` of
  `(total-absent)/total`, semester and overall `percent` are exact `Double`s
  (`AttendanceRepository.kt:17-35,128-155`). `percentExact` returns `null` when
  `total <= 0` and coerces to `0.0..100.0`
  (`AttendanceRepository.kt:154-158`). Attended classes are always derived as
  `totalClasses - absent` (the Attendance row prints exactly that,
  `attendance/AttendanceScreen.kt:249-250`).
- `AttendanceSummary(semesters, overallPercent, fromCache)` carries **no timestamp**
  and no per-semester freshness (`AttendanceRepository.kt:31-35`). There is nothing
  to show an age for an attendance figure.
- Fetch is two GETs: first intake from `/student/courses` (first non-blank
  `INTAKE_CODE`, `AttendanceRepository.kt:76,88-96`), then
  `/student/attendance?intake=...` (`AttendanceRepository.kt:78`). A successful
  refresh populates the in-memory `@Volatile cached` snapshot; invalidation is
  generation-guarded so a pre-invalidation refresh cannot refill it
  (`AttendanceRepository.kt:53-62,80-81`).

### Current semester — the app does not know it (load-bearing finding)

- Nothing in the model marks a semester current: no flag, no date range, no intake
  link beyond the semester string (`AttendanceRepository.kt:25-29,118`). The
  Attendance screen renders **all** semesters in list order under
  `"Semester " + semester.semester` headings (`AttendanceScreen.kt:223-235`).
  "Semester 2.0 is current" is a human reading of the server strings, not code.
- List order is encounter order from `groupBy` over server records
  (`AttendanceRepository.kt:129`) — never documented or tested as chronological.
- Therefore any "current semester" selector rule is an **inference to be pinned and
  device-verified**, not a fact to be read off. See Options and Risks.

### ViewModel sharing reality — Today can observe attendance for free

- Both ViewModels are Activity-scoped singletons built once in `MainActivity` and
  handed to `AppNavigation` as parameters
  (`MainActivity.kt:28-48,55-64`; `navigation/AppNavigation.kt:117-126`). They are
  not nav-graph graphs per destination; the same instances serve every tab.
- `TodayViewModel` is public-tier only: its sole dependency is the Rust-backed
  `ApuRepository` (`today/TodayViewModel.kt:58-62`). It loads timetable/exams config
  cache (`TodayViewModel.kt:67-90` load path) and knows nothing of `AuthSession`.
- `AttendanceViewModel.init` already calls `load()` at construction
  (`attendance/AttendanceViewModel.kt:59-61`). When signed in, that load is
  cache-first then `refreshSummary()` (`AttendanceViewModel.kt:172-189`) — i.e. the
  summary is fetched on cold start **whether or not the Attendance tab is ever
  opened**. When signed out it short-circuits to `signedIn=false, summary=null`
  (`AttendanceViewModel.kt:166-171`).
- In `AppNavigation`, Today collects only `todayViewModel.state`
  (`AppNavigation.kt:179-185`) and Attendance collects only
  `attendanceViewModel.state` (`AppNavigation.kt:282-293`). Nothing prevents the
  Today route from collecting the second StateFlow too — that is the whole data path.
- `AttendanceSource` has no observe/Flow API — only `cachedSummary()`,
  `refreshSummary()`, `invalidateSummary()` (`AttendanceRepository.kt:41-47`).
  The repository cache is a side effect of `AttendanceViewModel` refreshes; it is
  not a reactive source Today could read without reimplementing the ViewModel's
  epoch/expiry logic.

### Today structure, sections, pull-to-refresh

- `PullToRefreshBox(isRefreshing = state.loading, onRefresh = onRefresh)` wraps the
  screen (`today/TodayScreen.kt:102-106`); navigation wires `onRefresh =
  todayViewModel::refresh` and `onHardRefresh = todayViewModel::hardRefresh`
  (`AppNavigation.kt:183-184`). Attendance refresh is **not** called from Today today.
- Numbered sections use `BoardSection(index, title, trailing)`: `01` next-class
  (`TodayScreen.kt:202`), `02` "Today's classes" (`TodayScreen.kt:263-267`),
  `03` "Next exam" (`TodayScreen.kt:319-323`). Trailing slot currently holds a
  timetable freshness label on all three.
- The break banner renders above class content when its derived condition holds
  (`TodayScreen.kt:136-153`). The exam checklist card renders unnumbered between
  `03` and the end, only when `state.nextExam != null`
  (`TodayScreen.kt:172-179`); its composable is
  `BoardSection(title = "Exam day")` with no index
  (`exams/ExamChecklistCard.kt`).
- All numbered content sits in the `else` branch of the loading-empty `when`
  (`TodayScreen.kt:155-181`): while `loading && nextClass == null &&
  todayClasses.isEmpty()` only "Loading today's schedule..." shows. Any `04`
  section belongs in that same branch, after the checklist card.

### Sign-out / expiry / switch seams — strip clearing is automatic if observed

- `AuthSession.isSignedIn` is `token` non-blank; `clear()` wipes token/apiKey/
  userId, the encrypted store, and the WebView jar via `onClear`
  (`auth/AuthSession.kt:25-45`; wiring in `ApuApplication.kt` `authSession` lazy).
- `AttendanceViewModel.signOut()`: bumps `sessionEpoch`, `session.clear()`, cancels
  jobs, `invalidateSummary()`, resets to default state (`signedIn=false,
  summary=null`) (`AttendanceViewModel.kt:81-88`). A late response cannot write into
  the new session (`isCurrent`, `AttendanceViewModel.kt:161`).
- Expiry: HTTP 401/403 (and GraphQL auth phrases on sign) become
  `SessionExpiredException` (`auth/SessionExpired.kt:7-27`;
  `attendance/AttendanceRepository.kt:64-69` wraps transport failures).
  `expireSession()` clears session + cache and sets `signedIn=false, summary=null`
  with the expiry message kept in attendance state
  (`AttendanceViewModel.kt:142-159,192-193`).
- Switch-student: `profileViewModel.switchStudent()` clears saved config; on success
  navigation calls `attendanceViewModel.signOut()` **before**
  `todayViewModel.reset()`, then navigates to onboarding
  (`AppNavigation.kt:256-277`; `profile/ProfileViewModel.kt:137` switchStudent).
- Auth success: `attendanceViewModel.refresh()` then pop back
  (`AppNavigation.kt:331-333`); auth failure calls `attendanceViewModel.signOut()`
  (`AppNavigation.kt:334-337`). `refresh()` is a no-op while a load is active
  (`AttendanceViewModel.kt:63-66`).
- Generic load failure with data keeps the summary with `stale=true, offline=true`
  and "Showing saved data."; without data it errors with no summary
  (`AttendanceViewModel.kt:194-208`). The Attendance screen shows the summary under
  its notice in the stale case and shows subject rows whenever `summary != null`
  (`attendance/AttendanceScreen.kt` stale/offline notice + `SummaryContent`).

### Copy precedents on the Attendance screen

- Signed-out: a `BoardNotice` "Sign in with your APU account to view attendance."
  plus a sign-in action, then early return (`AttendanceScreen.kt:98-108`). That
  prompt belongs to the Attendance tab; Today is a public screen and must stay silent
  (no teaser — see Out of scope).
- Percentages: semester/overall use exact `%.1f%%` (e.g. `85.7%` — pinned by
  `AttendanceSummaryTest`); subject rows use the rounded-Int percent formatted the
  same way, so `2/3` shows `67.0%` on a row but `66.7%` exactly
  (`AttendanceScreen.kt:401-404`). A subject row reads
  `"3/4 classes · 75.0%"` (`AttendanceScreen.kt:249-252`).
- Subject naming: a module code is never shown as the subject name —
  `displayName()` falls back to "Subject name unavailable"
  (`AttendanceScreen.kt:396-399`). The strip must reuse this rule, not invent one.
- Freshness note ("Saved data" / "Up to date") derives from
  `stale || summary.fromCache` (`AttendanceScreen.kt:406-410`) — attendance has
  flags but no age, unlike Today's per-signal `TodayFreshness`.

### Prior specs cited

- `2026-12-02-apchase-attendance-design.md`: public tier stays login-free;
  authenticated tier is summary + sign only; cache-first with explicit
  loading/empty/offline/stale/error; **no analytics or background refresh** (non-goal);
  sign never waits on the summary.
- `2026-12-10-exam-checklist-design.md`: show-only-when-condition-exists precedent —
  card renders under `03` only when `nextExam != null`, nothing in non-exam weeks
  (anti-bloat); unknown-date exams do not trigger it.
- `2026-12-10-break-banner-design.md`: pure derived-signals precedent — banner logic
  derivable from already-fetched data every render, no new component/state; its
  stale/offline/error suppression applies to *timetable-derived* claims (see gating
  matrix for why the attendance strip differs).

## Options considered

### Selection scope

1. **Current semester only (chosen).** The strip answers "what needs attention now".
   An old semester's worst module is history; surfacing it on Today would be false
   alarm and would duplicate the Attendance tab's archive role.
2. Overall lowest across all semesters — rejected: mixes closed semesters into a
   today surface; a student who finished a bad Semester 1 would see it forever.
3. Semester containing today's/next classes (join `ClassEvent.module` to subject
   codes) — rejected for this slice: couples timetable codes to attendance codes
   (different provenances, format mismatch risk), and a break/weekend day has no
   such join. Possible follow-up if device use shows the need.

### Current-semester rule (no source of truth exists — pin an inference)

1. **Numeric-max with last-in-list fallback (chosen).**
   Parse each semester string with `trim().toDoubleOrNull()` requiring a finite
   result (`"2.0" -> 2.0`, `"10" -> 10.0`); the current semester is the maximum by
   `(numericKey, listIndex)` — later index wins an exact numeric tie. If **no**
   semester parses, fall back to `semesters.last()`.
   Rationale: order-independent when values are numeric (a descending server list
   cannot poison it), numeric not lexicographic (`10 > 2`), and the fallback uses
   the only remaining signal (server append order, which is also the Attendance
   screen's display order). Strings like `"Unknown"` are handled by the fallback
   when alone, and ignored when a numeric semester exists.
2. `semesters.last()` unconditionally — simpler, but silently wrong if the server
   ever returns newest-first. `.last()` also cannot be unit-tested against order
   reversal.
3. Device date vs semester range — impossible: the model has no ranges
   (`AttendanceRepository.kt:25-29`).
4. Bundled APU semester calendar — rejected: maintenance burden and invented dates;
   the break-banner spec already rejected the bundled-calendar approach for #4.

   **This rule is the slice's load-bearing unknown.** It is mitigated, not solved:
   the strip shows its chosen semester in the section trailing slot so the device
   check (§Test plan) can falsify it against real server strings before merge.

### Visibility gate

1. **Show only when the selected exact percent is < 100.0 (chosen)** — i.e. the
   lowest current-semester subject has at least one missed class. This is the
   exam-checklist precedent applied to data: a condition derived from existing state
   (`absent > 0` for sane data), no invented policy threshold. At 100% the strip
   would say nothing actionable while costing Today its `01-03`` numbering and
   length for every signed-in user.
2. Always show when a summary is loaded (even all-100) — rejected: permanent `04`
   section, renumbering surface, and a "well done" strip is exactly the bloat the
   checklist/break-banner slices removed. The Attendance tab already communicates
   100%.
3. Show below a threshold such as < 90% — rejected: no source in code, docs, or
   observed APU behaviour pins 90 (or any) attendance requirement; inventing one
   risks hiding 90–99.9% cases where classes *were* missed. If APU's real rule is
   ever sourced, the gate is one comparison in the selector.

### Tie-break (pin deterministic)

Ordering for eligible subjects in the current semester:

1. exact percent ascending (computed from counts, **not** the rounded subject `Int`
   — two subjects can both display `67.0%` via rounding while their exact values
   differ, and the genuinely lower one must win);
2. `absent` descending (equal %: more missed classes = more urgent and the larger
   sample, e.g. 5 missed of 10 beats 1 missed of 2 at 50%);
3. `module` ascending, case-insensitive (module is always present — parser falls
   back to `"Unknown"`, `AttendanceRepository.kt:105-108` — so this key always
   resolves);
4. `subject` ascending, case-insensitive; beyond that the sort is stable.

`totalClasses` is deliberately not a key: with exact % and absent both equal (and
absent > 0) total is mathematically determined. Next-class-first tie-breaking is
rejected for this slice for the join reasons under Selection scope.

### Placement / numbering

Append as `04` **after** `03` and after the unnumbered exam checklist card, inside
the existing non-empty `else` branch (`TodayScreen.kt:159-181`). Renumbering is
impossible by construction: `04` is only ever appended, and when the strip is
absent (signed-out, all-100, no data) Today is exactly today's `01-03` layout.
Rejected: inserting above `03` or between `02`/`03` (renumbers signed-in users
mid-list and buries the exam signal), and rendering outside the loading-empty branch
(a `04` floating above "Loading today's schedule..." would break the branch's
contract).

## Recommended smallest slice

### Data path — observe the shared AttendanceViewModel; zero new fetches

- In the `Route.Today` composable (`AppNavigation.kt:179-186`), additionally
  collect `attendanceViewModel.state` (the same Activity-scoped instance already
  passed in, `AppNavigation.kt:123`) and compute:

  ```kotlin
  val attendanceState by attendanceViewModel.state.collectAsStateWithLifecycle()
  val lowest = remember(attendanceState.summary, attendanceState.signedIn) {
      if (attendanceState.signedIn) lowestAttendanceStrip(attendanceState.summary) else null
  }
  TodayScreen(state = todayState, onRefresh = ..., onHardRefresh = ...,
              lowestAttendance = lowest)
  ```

- `TodayScreen` gains exactly one parameter,
  `lowestAttendance: LowestAttendanceStrip? = null` (default keeps every existing
  call site, preview, and test compiling and rendering byte-identically). When
  non-null — and only inside the existing `else` branch, after the exam checklist
  card — it renders the strip via a private composable in `TodayScreen.kt`.
  When null it emits **nothing** (no spacer, no rule, no placeholder): the
  `BoardSection` carries top padding, so even an empty call would change signed-out
  pixels.
- `TodayViewModel` / `TodayUiState` are **not** touched: no attendance field slots
  into public state, no `AuthSession`/`AttendanceSource` dependency enters the
  public tier (`TodayViewModel.kt:58-62` stays as-is). Attendance loading/error/
  stale flags therefore cannot perturb Today's `stale`/`offline`/`error`
  computation (`TodayScreen.kt:118-134` copy stays timetable-scoped).
- No repository-observe path (no Flow exists, `AttendanceRepository.kt:41-47`) and
  no `cachedSummary()` read in composition (a pull-read would miss StateFlow updates
  and would need Today to duplicate refresh/epoch handling). The shared StateFlow is
  the existing reactive seam; `attendanceViewModel.refresh()` is already triggered
  by ViewModel init (`AttendanceViewModel.kt:59-61`) and by auth success
  (`AppNavigation.kt:332`), so observing adds **no network call** relative to today.
- Pull-to-refresh coupling: **explicitly none.** Today's PTR keeps calling only
  `todayViewModel.refresh` (`AppNavigation.kt:183`); the Attendance PTR keeps
  calling only `attendanceViewModel.refresh` (`AttendanceScreen.kt:81-84`).
  Coupling was rejected for this slice: it would need combined `isRefreshing` over
  two StateFlows (`TodayScreen.kt:102-105`), each attendance refresh costs two
  requests (`AttendanceRepository.kt:76,78`), a hard refresh invalidates the cache
  and would flicker the strip (`AttendanceViewModel.kt:68-71`), and an expiry
  discovered during a Today PTR would silently clear the session from a public
  screen (`AttendanceViewModel.kt:192-193`). Pinned consequence: after a Today PTR
  the strip may show the last successfully loaded attendance summary from this
  process (in-memory only, no timestamp exists to display). Follow-up option, only
  if device use shows stale-strip confusion: Today PTR also calls soft
  `attendanceViewModel.refresh()` (guarded no-op while loading,
  `AttendanceViewModel.kt:63-66`) with OR-ed refreshing state — separate design.

### Pure selector — `attendance/LowestAttendance.kt` (new, no Android imports)

```kotlin
data class LowestAttendanceStrip(
    val semester: String,
    val module: String,
    val subject: String,
    val attended: Int = totalClasses - absent, // derived, raw like the tab row
    val totalClasses: Int,
    val absent: Int,
    val exactPercent: Double,
)

fun lowestAttendanceStrip(summary: AttendanceSummary?): LowestAttendanceStrip?
```

(Builder may inline `attended` as a stored field computed once; the derivation
`totalClasses - absent` is pinned, matching `AttendanceScreen.kt:249` — including
for anomalous `absent > totalClasses` data, where attended goes negative exactly as
the tab row shows it and `exactPercent` coerces to `0.0` per
`AttendanceRepository.kt:158`.)

Algorithm, exactly:

1. `summary == null || summary.semesters.isEmpty()` → `null`.
2. Current semester: among `semesters.withIndex()`, keys are
   `semester.trim().toDoubleOrNull()` filtered to finite values; pick the maximum
   by `(key, index)`. If no key parses, pick `semesters.last()`.
3. Eligible subjects: current semester's subjects with `totalClasses > 0`
   (zero-class subjects have `percent == null` and are excluded — they carry no
   attendance signal; `AttendanceSummaryTest.zeroTotalClassesStillGivesNullPercentages`
   pins the underlying `null`). For each, `exactPercent =
   percentExact(totalClasses - absent, totalClasses)` (reuse the existing function;
   widening `private` → `internal` in `AttendanceRepository.kt:157` is the only
   permitted change to that file). `overallPercent` and semester percents are
   **not** read.
4. Sort eligible by: exactPercent asc, absent desc, module asc (ignoreCase,
   `Locale.ENGLISH`), subject asc (ignoreCase, `Locale.ENGLISH`); stable beyond that.
5. Empty eligible → `null`. Winner `exactPercent >= 100.0` → `null` (all-100 gate).
   Otherwise return the winner's strip data (semester string copied verbatim).

Edge cases pinned by the tests below: no semesters; current semester with zero
subjects; all subjects zero-class; single eligible module; all-100; exact-% ties;
rounded-display ties resolved by exact value; `absent > total` anomaly → `0.0%`,
negative attended (mirrors tab), still wins as lowest.

### Exact UI copy

Reusable tokens only — `%.1f%%` via `Locale.ENGLISH` (the
`percentExactLabel` precedent, `AttendanceScreen.kt:403-404`) and the
`"Semester " + semester` trailing precedent (`AttendanceScreen.kt:225`):

- Section: `BoardSection(index = "04", title = "Lowest attendance", trailing =
  "Semester " + semester)` — trailing omitted when `semester.isBlank()` (real
  data defaults to `"Unknown"` at `AttendanceRepository.kt:118`, so this is a
  fake-data guard only). The trailing slot is reused rather than inventing a line;
  it also makes the inferred current-semester rule falsifiable on device.
- Line 1 (`BoardValue`): the subject display name under the existing rule —
  `subject` if non-blank and not equal to `module` (ignoreCase), else
  `"Subject name unavailable"` (`AttendanceScreen.kt:396-399`). Builder widens
  `displayName()` to `internal` and reuses it; the module code itself is never
  rendered (precedent comment, `AttendanceScreen.kt:396`), even though the strip
  data carries it for ordering/tests.
- Line 2 (`BoardBody`, muted): `"<pct>% · <attended> of <total> class(es)"` with
  `pct` = exact percent at one decimal and singular `"class"` iff `total == 1`,
  else `"classes"` (the tab row always says "classes", `AttendanceScreen.kt:250`;
  the singular is a one-token plain-wording fix for the 1-class case, pinned by test).

Golden example: semester `"2.0"`, subject `75.0%` at 3 of 4 →

```
04  Lowest attendance                                  Semester 2.0
    <Subject name>                                    (BoardValue)
    75.0% · 3 of 4 classes                            (BoardBody, muted)
```

Percent-format note (accepted, pinned): the strip uses the **exact** percent, like
the semester/overall headlines, so a `2/3` subject reads `66.7%` here while its
Attendance-tab row reads `67.0%` (`AttendanceScreen.kt:401-404`). The counts
(`"2 of 3 classes"`) are identical everywhere, which is what the device cross-check
verifies. Changing the tab row's format is out of scope; if review rejects the
divergence, the fallback is one selector field (rounded display percent) — decide in
review, not in implementation.

### Gating matrix

Visibility = selector result non-null, computed only when
`attendanceState.signedIn && attendanceState.summary != null`. Attendance
`loading`/`error`/`stale`/`offline` flags never gate directly — they matter
only through whether a summary exists, matching how the Attendance screen itself
renders `SummaryContent` under its notices.

| State | Strip | Rationale |
|---|---|---|
| Signed out (VM load short-circuit `AttendanceViewModel.kt:166-171`; sign-out reset `:81-88`) | Hidden; Today byte-identical `01-03` | Public screen silence; no teaser (Attendance prompt stays on its tab, `AttendanceScreen.kt:98-108`) |
| Signed in, attendance loading, no summary yet | Hidden (no placeholder/spinner of its own) | Placeholder would shift layout and invent a loading claim; Today spinner is timetable's (`TodayScreen.kt:118-120`) |
| Signed in, loading with cached summary (set at `AttendanceViewModel.kt:179-181` before refresh) | Shown if selector non-null; updates in place when fresh lands | Cache-first is this feature's existing contract (`2026-12-02` spec) |
| Signed in, fresh loaded, lowest < 100% | Shown | The slice's purpose |
| Signed in, fresh loaded, all subjects 100% / zero-class / empty semester | Hidden | Show-only-when-condition precedent (exam checklist, #5) |
| Signed in, stale/offline **with** summary (error "Showing saved data.", `AttendanceViewModel.kt:196-208`) | Shown, no extra copy | Data was server-returned this session; Attendance tab shows it the same way. Differs from break-banner suppression because that banner makes a *today* claim from possibly-wrong timetable data — here the strip makes no freshness/today claim and carries no timestamp to contradict. Today's global stale notice remains timetable-scoped (`TodayScreen.kt:122-134`) |
| Signed in, error with **no** summary (offline first load) | Hidden silently; `01-03`, banner, checklist unaffected | Attendance error copy belongs to the Attendance tab; leaking it onto a public screen breaks the public tier |
| Session expired (401/403 → `expireSession`, `AttendanceViewModel.kt:142-159,192-193`) | Hidden immediately (`signedIn=false, summary=null`, cache invalidated) | Automatic via shared state — Today needs no expiry handling of its own; no Today copy (expiry message lives in attendance state for its tab) |
| Switching student (`AppNavigation.kt:264-266`) | Hidden via `attendanceViewModel.signOut()` | New student starts signed-out-identical until they authenticate (auth success refresh, `AppNavigation.kt:332`) |
| Today's own loading-empty branch (`TodayScreen.kt:156-158`) | Hidden regardless of attendance data | Strip lives with `01-03` in the non-empty branch; appears together with them |

## Explicit out of scope

- No threshold alerts, push, notifications, reminders, or background refresh
  (`2026-12-02` non-goals carry over); no attendance-requirement claims.
- No tap behaviour on the strip and no per-module detail navigation (rows on the
  Attendance tab are non-clickable text, `AttendanceScreen.kt:238-256`; ExamBlock
  and NextClassBlock are likewise display-only). Tab-switch-to-Attendance as a
  follow-up is possible but is **not** this slice.
- No signed-out teaser, sign-in prompt, or `BoardNotice` on Today.
- No overall-attendance duplication: `overallPercent` is never read by the selector
  and no second percentage headline appears.
- No Today pull-to-refresh coupling (above), no `TodayViewModel`/`TodayUiState`
  change, no `AttendanceViewModel`/`AttendanceRepository` logic change (only the
  two permitted `private`→`internal` widenings: `percentExact`,
  `displayName()`), no Rust/engine/FFI change, no new endpoint, no new screen/route,
  no persisted attendance cache, no semester-calendar data.

Permitted implementation footprint (for the plan): new pure
`attendance/LowestAttendance.kt`; `TodayScreen.kt` (one defaulted parameter + one
private strip composable); `AppNavigation.kt` Today route (collect + compute);
the two visibility widenings above; tests. Nothing else.

## Test plan

### Pure selector unit tests — new `LowestAttendanceTest` (plain JUnit, like `AttendanceSummaryTest`)

1. `null` summary and empty `semesters` → `null`; selected semester with
   empty subjects → `null`.
2. Current-semester selection: `["1", "2.0"]` → `2.0` section wins regardless of
   subject values in `1`; reversed list order → same winner (numeric-max is
   order-independent); `["2", "10"]` → `10` (numeric, not lexicographic); numeric
   tie `["2.0", "2"]` → later index; all-unparseable `["Unknown", "VII"]` → last;
   mixed `["Unknown", "1"]` → `1`.
3. Zero-class exclusion: current semester whose only subject has `totalClasses=0`
   → `null`; a `0`-class subject alongside a below-100 subject never wins.
4. All-100 gate: every eligible subject at `absent=0` → `null`; single module at
   100% → `null`; single module below 100% → its data (attended derivation checked).
5. Tie-breaks: equal exact % → larger `absent` wins; equal % and absent → module
   A–Z ignoring case wins (`"beta101"` vs `"ALPHA101"` → ALPHA101), then subject
   A–Z; exact-% ordering beats rounded display (66.6…% vs 67.4…% both round-display
   `67%`-family — lower exact wins).
6. Scope guard: a lower percent in a non-current semester is ignored; `overallPercent`
   value never influences the result.
7. Anomaly: `absent > totalClasses` → `exactPercent == 0.0`, attended negative
   (raw derivation, mirrors `AttendanceScreen.kt:249`).

### ViewModel-contract tests (no VM code changes — lock what the strip relies on)

Extend/reuse the fake-`AttendanceSource` pattern in `AttendanceViewModelTest`; add
only missing assertions, do not duplicate existing coverage:

- Fake signed-out source → state `signedIn=false, summary=null` → strip input null.
- Fake loaded summary → `signedIn=true` with summary → selector called by wiring
  yields non-null for a below-100 fixture, null for the all-100 fixture (pure test
  above owns the math; this locks the state hand-off).
- Fake `SessionExpiredException` on refresh → `signedIn=false, summary=null`,
  cache invalidated → hidden (existing expiry tests cited, new assertion only if the
  summary-null arm is uncovered).
- Fake generic failure **with** cached summary → summary retained → strip stays
  shown (stale-with-data row of the matrix); generic failure without cache → null.

### Compose tests — `TodayScreenTest` (existing Robolectric suite)

- Default/null strip (all existing tests unchanged): `01`/`02`/`03` headings
  present, no `04`, no `"Lowest attendance"` — the signed-out byte-identical guard.
- Non-null strip: `04`, `"Lowest attendance"`, trailing `"Semester 2.0"`, subject
  display name, and exact line `"75.0% · 3 of 4 classes"` all displayed; `01`–`03`
  still present; strip renders after the exam block (and after the checklist card
  when `nextExam != null` — assert both checklist strings and strip strings present
  in one tree).
- Display-name fallback: subject equal to module (and blank subject) →
  `"Subject name unavailable"`, module code nowhere in the strip subtree.
- Singular: `totalClasses == 1` below-100 fixture → `"0.0% · 0 of 1 class"`.
- 200% font scale: strip texts asserted displayed at `fontScale = 2.0f` following
  the suite's existing scale pattern; heading + trailing must not be clipped
  (assertIsDisplayed on both nodes).
- Loading-empty branch: strip data supplied while `loading` with no class data →
  strip absent alongside `01`–`03` (branch contract, `TodayScreen.kt:156-158`).

### Device checks — Tab A, signed-in session (user enters their own credentials)

Counts/semester labels only; no tokens, no credential handling by the agent.

1. **Current-semester falsification gate (blocking):** signed-in Today shows `04`
   only if the lowest current-semester subject is below 100%. Cross-check the
   strip's subject and attended/total counts against the Attendance tab's section
   whose heading matches the strip's trailing semester label. If the module/counts
   belong to a different semester than the trailing label — or the trailing label
   matches no Attendance section containing that module — **stop**: observed
   semester strings/order go back to design; do not ship on the numeric-max guess.
2. If this account's current semester is all-100%, the expected device result is
   hidden-`04` (record which case occurred); positive rendering then rests on the
   Compose tests, mirroring the exam-checklist device limitation (`#5` spec).
3. Sign out from the Attendance tab → Today: `04` gone, numbering back to
   `01`–`03`, public signals (next class, today's classes, next exam, checklist
   when applicable) unchanged, no crash.
4. Today pull-to-refresh: public content refreshes; strip neither flickers nor
   disappears during the gesture (no attendance fetch coupling), counts unchanged.
5. Return from the Attendance tab after its own refresh: strip reflects any changed
   counts for the same subject (shared-state propagation).
6. 200% system font: `04` heading, semester trailing, subject, and counts line all
   readable without clipping.
7. Logcat/diagnostics around steps 3–5: no `FATAL EXCEPTION`.

Not device-tested (by design): token-expiry clearing and switch-student clearing —
both are `AttendanceViewModel` contract tests above; forcing expiry on a real
account is disproportionate for this slice.

## Risks / unknowns

- **Current-semester inference (highest risk).** No flag/range/format guarantee
  exists in code (`AttendanceRepository.kt:25-29,118`); numeric-max + last-fallback
  is a pinned guess. At semester rollover the server may briefly return a new
  empty/partial semester (selector → hidden or a tiny-sample lowest, e.g. 0 of 1)
  or keep the old numeric-max until records rotate. Fail-closed (hidden) on empty
  is acceptable; a visible-but-wrong semester is caught only by device check 1.
- **Inherited intake selection.** `refreshSummary` uses the *first* intake from
  `/student/courses` (`AttendanceRepository.kt:76,88-96`); for multi-intake
  accounts the whole summary (tab included) may describe another intake. The strip
  inherits that correctness ceiling — pre-existing, not introduced here.
- **Token expiry mid-session is undiscoverable from Today.** Expiry is learned only
  when an attendance load/sign next runs (init, auth, Attendance PTR/sign —
  `AttendanceViewModel.kt:59-61,192-193`); a strip already on screen keeps showing
  the last summary until then, exactly like the Attendance tab's own staleness
  model. No timer/polling in this slice (background refresh is a stated non-goal).
- **Double-fetch cost: zero added — with a caveat.** Observing the shared StateFlow
  adds no request, but note the status quo already fetches the summary at cold start
  for a restored signed-in session even if the user never opens Attendance or sees
  a strip (`AttendanceViewModel.kt:59-61,172-189`). That cost pre-dates this slice;
  the rejected PTR coupling would have added two requests per Today PTR.
- **Stale conflation.** Today's global "Showing saved data" notice is
  timetable-scoped (`TodayScreen.kt:122-134`), while the strip may be showing
  attendance data from an earlier successful load in the same process with no age
  displayed (none exists, `AttendanceRepository.kt:31-35`). Accepted for slice 1;
  the Attendance tab header remains the freshness source of truth
  (`AttendanceScreen.kt:406-410`).
- **Layout pop-in.** `04` appears below the checklist when the attendance load
  completes after Today first renders (no placeholder by design). Bottom-of-screen
  placement keeps this to an append, not a shift of `01`–`03`.
- **Percent-format divergence** (exact `66.7%` strip vs rounded `67.0%` tab row,
  `AttendanceScreen.kt:401-404`) is pinned and tested; flagged for review as the
  one deliberate inconsistency. Counts are identical in both places.
- **Anomalous counts** (`absent > total`) render raw negative attended with `0.0%`
  (`AttendanceRepository.kt:158` coercion; `AttendanceScreen.kt:249` raw line) —
  mirrors the tab; a device sighting of this means server data trouble, not a strip
  bug.

## Decisions pinned for the builder (do not re-litigate in implementation)

1. Data path: collect shared `attendanceViewModel.state` in `Route.Today`; no new
   fetch, no `TodayViewModel` change, no PTR coupling.
2. Selector: numeric-max current semester (finite `toDoubleOrNull`, `(key, index)`
   max, `last()` fallback); eligible `totalClasses > 0`; order exact% asc →
   absent desc → module A–Z → subject A–Z; gate winner `exactPercent < 100.0`.
3. Copy: `04` / `"Lowest attendance"` / trailing `"Semester " + semester` /
   display-name rule / exact `%.1f%%` + `"N of M class(es)"` line.
4. Placement: last in the non-empty branch, after `ExamChecklistCard`; null emits
   nothing anywhere.
5. Device gate 1 (semester falsification) is blocking for merge.
