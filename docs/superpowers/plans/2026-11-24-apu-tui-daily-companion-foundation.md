# APU TUI Daily Companion Foundation Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Deliver a trustworthy foundation and a tested Today / Next home screen without rewriting the TUI or introducing authentication.

**Architecture:** Keep the ratatui/crossterm shell and blocking worker. Extract focused persistence, portal, campus, and daily-snapshot modules; add keyed request/response handling in the shell; render Today / Next from a pure snapshot.

**Tech Stack:** Rust 2021, ratatui 0.30, crossterm 0.29, reqwest 0.12 blocking + rustls, serde, chrono, anyhow.

**Spec:** `docs/superpowers/specs/2026-11-24-apu-tui-daily-companion-design.md`

## Global Constraints

- Native Windows is primary; keep Linux compatibility.
- APU schedule time is fixed at GMT+8, independent of host timezone.
- No fees, APCard, balances, payments, payment gateways, credentials, CAS tickets, APKey values, or attendance signing.
- No personal data, tokens, Authorization headers, API keys, or captured response bodies in source, tests, fixtures, logs, commits, or reports.
- Required checks: `cargo fmt --check`, `cargo test --locked`, `cargo clippy --all-targets --all-features -- -D warnings`, `cargo build --release`.
- Empty exam arrays are valid data; malformed dates/times render as Unknown/TBA.
- Use the current inherited session model; do not switch models.

## Review Focus

- A late response for a previous intake/week must update only its keyed cache, never visible current data.
- A malformed classroom time must produce Unknown occupancy, never false `VacantAllDay`.
- A parseable HTTP error body must remain an error, not become empty timetable/exam data.
- Today / Next must remain correct when the host timezone differs from Malaysia and when no class/exam exists.
- Narrow terminals must preserve status/error text and avoid panics or silent clipping of critical state.

---

### Task 1: Atomic configuration persistence

**Files:**
- Create: `src/config.rs`
- Modify: `src/main.rs`
- Test: `src/config.rs` (`#[cfg(test)]`)

**Interfaces:**
- Produces: `Config { tp, intake, group, available_intakes }`, `Config::load() -> Self`, `Config::save(&self) -> anyhow::Result<()>`, `atomic_write(path: &Path, bytes: &[u8]) -> anyhow::Result<()>`.

- [ ] **Step 1: Write failing tests for atomic replacement and error propagation**
  - `atomic_write_replaces_existing_file_without_leaking_temp_files`
  - `atomic_write_returns_error_when_destination_is_a_directory`
  - Assert the final file contains exactly the new bytes and no sibling temp file remains after success.

- [ ] **Step 2: Run tests and verify failure**
  Run: `cargo test --locked config::tests`
  Expected: FAIL because `src/config.rs` does not exist.

- [ ] **Step 3: Implement `src/config.rs` and move `Config` out of `main.rs`**
  - Same-directory temp file, write/flush, rename over destination.
  - `save()` serializes with `serde_json::to_vec_pretty` and returns errors.
  - Preserve existing config path and JSON shape.

- [ ] **Step 4: Update callers to handle `Config::save()` errors**
  - Profile load/save and intake switch set an explicit error/stale status when persistence fails.
  - No `let _ = config.save()` remains.

- [ ] **Step 5: Run tests and required checks for this task**
  Run: `cargo fmt --check && cargo test --locked && cargo clippy --all-targets --all-features -- -D warnings`
  Expected: PASS.

- [ ] **Step 6: Commit**
  `git commit -m "fix: persist configuration atomically"`

### Task 2: Verified portal transport with bounded retries

**Files:**
- Create: `src/portal.rs`
- Modify: `src/main.rs`
- Test: `src/portal.rs` (`#[cfg(test)]`)

**Interfaces:**
- Produces: `PortalClient`, `PortalClient::new() -> Result<Self>`, `profile(tp) -> Result<ProfileData>`, `timetable(intake, group, week) -> Result<Vec<ClassRow>>`, `exams(intake) -> Result<Vec<Exam>>`, `campus_schedule(force_refresh) -> Result<CampusFetchResult>`.
- Produces: `RetryPolicy::default()` with two retries for transient network/5xx failures only.

- [ ] **Step 1: Write failing transport tests using a local synthetic HTTP server**
  - Non-2xx response with valid JSON returns an error.
  - Empty exam array returns `Ok(vec![])`.
  - Transient 503 then 200 succeeds within the retry bound.
  - Permanent 404 is not retried.
  - TLS-invalid-certificate acceptance is absent from client construction (source-level assertion).

- [ ] **Step 2: Run tests and verify failure**
  Run: `cargo test --locked portal::tests`
  Expected: FAIL because `src/portal.rs` does not exist.

- [ ] **Step 3: Implement `PortalClient` and move fetch/model code from `main.rs`**
  - Build reqwest with normal TLS verification and existing timeout.
  - Centralize GET headers and `error_for_status()`.
  - Retry only idempotent GETs on transient network/5xx failures; honor `Retry-After`.
  - Keep `weektimetable` primary; remove `weekntimetable` as a relied-upon fallback.
  - Preserve ETag/Last-Modified in `CampusFetchResult` for later conditional revalidation.

- [ ] **Step 4: Replace worker fetch calls with `PortalClient`**
  - Worker owns one client and uses it for profile, timetable, exams, and campus schedule.
  - HTTP failures become `WorkerResponse::Error`, never parsed as success.

- [ ] **Step 5: Run tests and required checks**
  Run: `cargo fmt --check && cargo test --locked && cargo clippy --all-targets --all-features -- -D warnings`
  Expected: PASS.

- [ ] **Step 6: Commit**
  `git commit -m "fix: verify portal responses and bound retries"`

### Task 3: Safe time parsing and campus availability index

**Files:**
- Create: `src/campus.rs`
- Modify: `src/main.rs`
- Test: `src/campus.rs` (`#[cfg(test)]`)

**Interfaces:**
- Produces: `parse_interval(start_iso, start_plain, end_iso, end_plain) -> Result<Interval, TimeParseError>`, `CampusIndex::build(&[ScheduledClass]) -> Self`, `CampusIndex::availabilities(&mut self, day, now_minute, block, duration, query) -> Vec<RoomAvailability>`.
- Moves `BlockFilter`, `DurationFilter`, `RoomStatus`, and `RoomAvailability` into `src/campus.rs` and re-exports them for the UI.
- Produces: `Interval { start_minute: u32, end_minute: u32 }` with `0 <= start < end <= 24*60`.
- Adds `RoomStatus::Unknown` for rooms with records whose times cannot be validated.

- [ ] **Step 1: Write failing parser/index tests**
  - Malformed ISO plus valid plain time returns the plain interval.
  - Out-of-range hours/minutes and start-before-end return errors.
  - A room whose only matching-day record has malformed times is `Unknown`, not `VacantAllDay`.
  - Repeated queries with identical filters reuse the cached availability result.

- [ ] **Step 2: Run tests and verify failure**
  Run: `cargo test --locked campus::tests`
  Expected: FAIL because `src/campus.rs` does not exist.

- [ ] **Step 3: Implement `src/campus.rs` and move campus calculation logic**
  - Preserve room search and block/duration filtering behavior.
  - Index records by room/day once.
  - Cache availability by `(day, now_minute, block, duration, query)`.
  - Add explicit Unknown occupancy for malformed records.

- [ ] **Step 4: Update `App` to own a `CampusIndex` and cached availability**
  - Build the index when campus data loads.
  - Render and j/k movement read the cached result instead of rescanning all records.

- [ ] **Step 5: Run tests and required checks**
  Run: `cargo fmt --check && cargo test --locked && cargo clippy --all-targets --all-features -- -D warnings`
  Expected: PASS.

- [ ] **Step 6: Commit**
  `git commit -m "fix: make campus occupancy parsing safe and indexed"`

### Task 4: Keyed request/response reducer and stale-data states

**Files:**
- Modify: `src/main.rs`
- Test: `src/main.rs` (`#[cfg(test)]`)

**Interfaces:**
- Produces: `RequestId = u64`, `RequestKey`, `WorkerResponse { request_id, key, outcome }`.
- Produces: `App::apply_response(response)`, `App::current_timetable_key() -> RequestKey`, `App::current_exams_key() -> RequestKey`.

- [ ] **Step 1: Write failing reducer tests**
  - Timetable response for intake A/week W is rejected as visible state after switching to intake B/week W.
  - Exams response for intake A is rejected after switching to intake B.
  - Rejected responses may still populate their correctly keyed cache.
  - Starting a request for a new identity marks old visible rows stale/clears them.

- [ ] **Step 2: Run tests and verify failure**
  Run: `cargo test --locked response_reducer`
  Expected: FAIL because keyed response handling is not implemented.

- [ ] **Step 3: Add request IDs/keys and a reducer**
  - Extend worker requests/responses with `request_id` and `RequestKey`.
  - Compare response identity/week with current desired state before assigning `classes`, `exams`, or profile.
  - Keep cache insertion keyed independently.
  - Show stale/loading/empty/error text explicitly.

- [ ] **Step 4: Update Quick Lookup behavior**
  - Intake-code lookup clears/marks timetable rows stale because no group is available.
  - TP lookup clears/marks old rows stale until the keyed response arrives.

- [ ] **Step 5: Run tests and required checks**
  Run: `cargo fmt --check && cargo test --locked && cargo clippy --all-targets --all-features -- -D warnings`
  Expected: PASS.

- [ ] **Step 6: Commit**
  `git commit -m "fix: reject stale portal responses"`

### Task 5: Pure Today / Next snapshot

**Files:**
- Create: `src/daily.rs`
- Modify: `src/main.rs`
- Test: `src/daily.rs` (`#[cfg(test)]`)

**Interfaces:**
- Produces: `ApuClock`, `ClassEvent`, `ExamEvent`, `Freshness`, `DailySnapshot`, `build_daily_snapshot(classes, exams, week, now, freshness: Freshness) -> DailySnapshot`.
- Produces: `parse_exam(&Exam) -> Option<ExamEvent>`; invalid dates/times remain displayable as Unknown/TBA but are excluded from chronological ordering.
- `ApuClock` uses fixed `+08:00`; tests inject explicit `DateTime<FixedOffset>` values.

- [ ] **Step 1: Write failing snapshot tests**
  - Next class today, countdown, room, lecturer.
  - No class later today but class tomorrow -> tomorrow state.
  - No classes in the loaded week -> explicit no-class state.
  - Next exam selected by validated DateTime; invalid/TBA exams are excluded from ordering and shown separately.
  - An invalid ten-byte date such as `2026-99-99` is not treated as a valid chronological date.
  - Host timezone independence is pinned by using a fixed APU clock.
  - Cache age is computed from `Freshness { timetable, exams }`, with None -> Unknown.

- [ ] **Step 2: Run tests and verify failure**
  Run: `cargo test --locked daily::tests`
  Expected: FAIL because `src/daily.rs` does not exist.

- [ ] **Step 3: Implement `src/daily.rs`**
  - Parse valid `ClassRow` date/time into `ClassEvent` using the loaded week as context.
  - Parse valid exam ISO strings into `ExamEvent`.
  - Sort exams by validated event time with unknown/TBA entries in a separate explicit group.
  - Update the Exams tab to use validated dates/times for status and ordering while preserving raw fallback text.
  - Return explicit empty/unknown/stale fields; never compare invalid date strings lexicographically.

- [ ] **Step 4: Run tests**
  Run: `cargo test --locked daily::tests`
  Expected: PASS.

- [ ] **Step 5: Commit**
  `git commit -m "feat: add daily snapshot model"`

### Task 6: Today / Next home screen

**Files:**
- Modify: `src/main.rs`
- Test: `src/main.rs` (`#[cfg(test)]`)

**Interfaces:**
- Produces: `Tab::Today`, default home selection when a profile exists, `KeyCode::Char('0')` shortcut, `draw_today_tab`.
- Existing numeric shortcuts remain: 1 Timetable, 2 Exams, 3 Classroom Finder, 4 Quick Lookup, 5 Profile.

- [ ] **Step 1: Write failing rendering tests with `ratatui::TestBackend`**
  - 120x40 shows next class, today list, next exam, refresh age, and quick refresh hint.
  - 60x20 uses compact layout and still shows critical status/error text.
  - Empty and stale snapshots show explicit messages.

- [ ] **Step 2: Run tests and verify failure**
  Run: `cargo test --locked today_tab`
  Expected: FAIL because `Tab::Today` does not exist.

- [ ] **Step 3: Implement Today / Next state and rendering**
  - Add `refreshed_at` metadata for timetable/exams.
  - Build snapshot with an APU-time clock.
  - Add refresh action that reuses keyed timetable/exam requests.
  - Include Today in Tab/Shift+Tab cycle without changing existing numeric shortcuts.

- [ ] **Step 4: Run full checks**
  Run: `cargo fmt --check && cargo test --locked && cargo clippy --all-targets --all-features -- -D warnings && cargo build --release`
  Expected: PASS.

- [ ] **Step 5: Commit**
  `git commit -m "feat: add Today and Next home screen"`

### Task 7: Independent final review and verification

**Files:**
- Review only; fix findings in the files above.

- [ ] **Step 1: Dispatch a fresh same-model review subagent**
  - Review the final diff against the approved design.
  - Re-verify TLS, HTTP status handling, stale response rejection, atomic writes, malformed-time occupancy, and privacy constraints.
  - Do not include personal data in the report.

- [ ] **Step 2: Fix review findings and add regression tests**
  - Keep fixes within the approved scope.

- [ ] **Step 3: Re-run every required check**
  Run: `cargo fmt --check && cargo test --locked && cargo clippy --all-targets --all-features -- -D warnings && cargo build --release`
  Expected: PASS.

- [ ] **Step 4: Commit review fixes**
  `git commit -m "fix: address daily companion review findings"`
