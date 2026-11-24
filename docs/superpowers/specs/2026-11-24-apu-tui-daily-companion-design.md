# APU TUI Daily Companion — Design

Date: 2026-11-24
Status: Approved; foundation implemented
Scope: Incremental improvement of the existing Rust TUI; no rewrite

## Intent and why

Turn `apu-tui` into a reliable daily companion for APU students: the fastest way to answer “what is next, where is it, and what changed?” without waiting for APSpace. Keep the current Rust/ratatui application and strengthen it in small, testable stages.

The user’s broader goal is to cover useful APSpace functions over time, excluding fees, APCard, balances, payments, payment gateways, and any attendance-signing or other write automation. Direct attendance/results integration is deferred because no stable, authorized, public API contract has been verified.

## Goals

- Fix the correctness and security foundation before adding features.
- Add a **Today / Next** home screen using existing timetable and exam data.
- Show next class, countdown, room, lecturer, today’s remaining classes, next exam, last refresh/cache age, and a quick refresh action.
- Make stale, empty, loading, and error states explicit and trustworthy.
- Add offline timetable/exam caching, `.ics` export, conflict/gap detection, public holidays/news, a free-now classroom card, return-to-profile, and timeline scrolling in later increments.
- Offer safe browser handoffs for attendance, results, and iConsult without collecting credentials.

## Non-goals and anti-goals

- No rewrite into Tauri/Slint/web UI in this work.
- No authenticated scraper, password capture, CAS ticket storage, APKey storage, or direct attendance signing.
- No fees, balances, payments, APCard, or payment-gateway workflows.
- No generic plugin framework or speculative abstraction layer.
- No personal data, tokens, Authorization headers, API keys, or captured response bodies in source, tests, fixtures, logs, commits, or reports.
- Never silently present stale or malformed data as current or authoritative.

## Constraints

- Existing Rust 2021 binary using ratatui/crossterm, blocking reqwest, and `std::mpsc` worker responses.
- Native Windows is the primary development target; keep Linux compatibility.
- Current source is one large `src/main.rs` with 14 unit tests.
- APU timetable/exam/campus endpoints are usable without login, but authenticated attendance/results contracts are not independently stable or public.
- APU schedules are expressed in Malaysia time (GMT+8), independent of the host machine’s local timezone.
- Required final checks: `cargo fmt --check`, `cargo test --locked`, `cargo clippy --all-targets --all-features -- -D warnings`, and `cargo build --release`.

## Approaches considered

1. **Incremental daily companion — selected.** Keep the TUI and worker, repair transport/state/persistence, then add Today / Next and small high-value features. Lowest risk, immediate daily value, no credential storage, and a clear test surface.
2. **Multi-platform GUI rewrite.** Better eventual Android reach, but a large rewrite with new UI, packaging, storage, and authentication decisions. Rejected for this stage.
3. **Authenticated scraper-first.** Direct attendance/results access, but depends on fragile session/auth behavior and creates privacy/security risk without a verified public contract. Rejected for this stage.

## Verified current evidence

Two independent read-only audits were completed on 2026-11-24.

### Code audit

Confirmed P0 issues, with these corrections:

- TLS verification is disabled by the shared reqwest client at `src/main.rs:839-843`.
- Profile/timetable/exam fetches do not check HTTP status at `:936-942`, `:962-968`, and `:1064-1070`. The classroom-week fetch does check status at `:1138-1142`.
- Timetable/exam responses can overwrite visible state after the user changes intake/week at `:2011-2024`. Timetable cache insertion is correctly keyed; the unprotected part is visible-state assignment.
- Config save errors are discarded and writes are non-atomic at `:46-48`.
- Malformed classroom times can produce `VacantAllDay` only when all matching-day entries for that room are dropped (`:543-620`). Numeric ranges and start-before-end are not validated.
- `parse_time_to_minutes` does not fall back to a valid plain time when an ISO value exists but is malformed (`:773-798`).
- Classroom availability is recomputed from all records during render and movement; the room timeline is not scrollable.
- Intake-code Quick Lookup can leave stale timetable rows visible; TP lookup also leaves old rows visible until the new response arrives.
- Exam dates/times remain partially validated strings, so invalid ten-byte dates can still be accepted and compared lexicographically.
- The 50 ms tick is a 20 Hz idle cadence, not a hard 60 FPS cap; input events may redraw earlier.

Baseline checks: `cargo test --locked` passes 14/14; strict clippy passes; `cargo fmt --check` fails because the existing file is not rustfmt-formatted.

### External-source audit

One bounded GET per source, normal TLS verification, no credentials, and no saved response bodies:

| Source | Result |
| --- | --- |
| Timetable sample | 200 HTML |
| Exam sample | 200 JSON array, 0 records — valid empty data |
| Campus primary `weektimetable` | 200 JSON array, 25,002 records |
| Campus metadata | ETag and Last-Modified available |
| Legacy `weekntimetable` | 403 — not a working fallback |

Design consequences: enable TLS verification, treat empty exam arrays as valid, keep `weektimetable` primary, remove reliance on the legacy object, and consider conditional revalidation using ETag/Last-Modified.

## Design

Use focused modules only where they reduce risk. Each module should expose a small interface with substantial behavior behind it.

### Portal transport and parsers

- One shared reqwest client with normal TLS verification.
- All GET responses pass through `error_for_status()` before parsing.
- Bounded retry policy for transient network/5xx failures only; no retry storms, no retries for permanent 4xx responses, and honor `Retry-After` when present.
- Fetch functions return typed domain data; pure parsers remain separately testable.
- Empty arrays are valid results. Parse failures and HTTP failures are distinct error states.

### Persistence

- Atomic config/cache writes: serialize, write a same-directory temporary file, flush, then rename over the destination.
- Propagate save failures to the UI instead of discarding them.
- Keep current user config format and paths; do not add credential fields.
- Record freshness metadata for cached timetable/exam/campus data.

### Request protocol and response reducer

- Add request IDs and identity keys for timetable, exams, profile, and campus refreshes.
- Responses may update correctly keyed caches, but visible `classes`/`exams`/profile state changes only when the response key matches the current requested identity and week.
- Starting a new request for a different identity clears or marks the old visible data as stale rather than leaving it unlabelled.
- Keep `pending_requests` as a counter; do not use it as an identity guard.

### Daily dashboard snapshot

A pure function takes:

- parsed timetable/exam data,
- current active intake/group,
- an injected APU-time clock,
- cache freshness metadata,

and returns a small `DailySnapshot` containing next class, today’s remaining classes, next exam, and explicit empty/unknown states. This becomes the main test surface for next-class, tomorrow, no-class, malformed-data, and timezone cases.

### Campus schedule index

- Validate time syntax and ranges; reject start-before-end intervals.
- Preserve records with malformed times as **Unknown occupancy**, never as evidence that a room is free.
- Memoize availability by day/filter key so movement and rendering do not repeatedly scan all 25,002 records.
- Add a timeline scroll offset and render only the visible slice.

### Exam and timetable parsing

- Parse valid dates/times into typed values where possible.
- Retain a safe display fallback (`TBA`/`Unknown`) for invalid API values.
- Sort and compare only validated dates; place unknown dates in an explicit section rather than comparing raw strings lexicographically.
- If ISO time parsing fails, fall back to a valid plain-time value.

### Today / Next UI

- First/home tab: **Today / Next**.
- Show next class/countdown, today’s remaining classes, next exam, last refresh/cache age, and quick refresh.
- Narrow terminals show a compact stacked layout; wide terminals use columns.
- Existing tabs remain available and retain their behavior.

### Safe external handoffs

- Attendance, results, and iConsult initially open official APSpace pages in the user’s browser.
- No credentials, tokens, cookies, or authenticated requests are introduced.
- If opening a browser is unavailable, show the official URL for manual use.

## Delivery stages

1. **Formatting and foundation:** normalize rustfmt, enable TLS verification, add status checks and bounded retries, atomic persistence, typed parsing, request keys/reducer, and stale-data rejection.
2. **Today / Next:** pure snapshot module, injected APU-time clock, home screen, cache age, quick refresh.
3. **Offline and utility:** timetable/exam disk cache, `.ics` export, timetable conflict/gap detection.
4. **Daily context and navigation:** public holidays/news digest, free-now classroom card, return-to-profile, timeline scrolling, memoized availability.
5. **Browser handoffs:** attendance/results/iConsult links only.
6. **Packaging:** optional release binaries/CLI output after the core flow is stable.

Each stage lands with regression tests and the required checks before moving to the next.

## Required regression tests

- Stale timetable/exam responses for the wrong intake/week are rejected.
- Malformed ISO time falls back to valid plain time; invalid ranges are rejected.
- Malformed classroom records produce Unknown occupancy, never false `VacantAllDay`.
- HTTP errors remain errors even when the body is parseable JSON/HTML.
- Config write failure is reported; successful writes are atomic.
- Empty exam arrays and TBA/unknown exam dates render honestly.
- Today / Next handles next class, tomorrow, no class, no exam, stale cache, and APU GMT+8 independent of host timezone.
- Narrow-terminal rendering does not panic or lose critical status text.
- Timeline scrolling selects and renders the expected slice where practical.

## Risks and mitigations

- **Endpoint drift:** bounded retries, cache freshness, explicit error/stale states, and no dependency on the legacy campus object.
- **Large-file regression risk:** extract only focused modules; keep behavior changes small and reviewed.
- **Timezone mistakes:** use an explicit APU GMT+8 clock and inject it in tests.
- **Privacy expansion:** browser handoffs only for authenticated features; synthetic fixtures only.
- **UI regression on small terminals:** compact layouts and TestBackend-based rendering checks.

## Calls left to the builder

- Default retry policy: two retries with short exponential backoff for transient failures only.
- Cache format: JSON with a schema/version field and freshness metadata; retain existing campus cache compatibility where practical.
- Today / Next becomes the default first tab while preserving numeric tab shortcuts for existing features.

## Approval gate

No product code is changed until this design is approved. After approval, implementation proceeds in the stages above, followed by a fresh independent review of the final diff and a full re-run of the required checks.
