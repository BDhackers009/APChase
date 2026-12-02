# APChase attendance — two-tier design (2026-12-02)

## Intent
Add an attendance summary and a sign-attendance action to APChase. APSpace's Attendance-tab sign button is slow because it is disabled until summary requests finish with long retries; APChase must not inherit that failure. Keep public features usable without login and gate only genuinely authenticated data behind a session.

## Goals
- Public tier stays login-free: timetable, exams, rooms, profile setup
- Authenticated tier: overall attendance percentage, per-semester/per-subject counts, subject detail, and sign attendance
- Sign action available immediately once a session exists; never disabled by a slow summary request
- Summary is cache-first with explicit loading, empty, offline, stale and error states
- Three-digit OTP entry for signing; QR scanning is deferred
- No credentials or tokens persisted anywhere on disk

## Non-goals
- No fees, APCard, payment, location update, iConsult or attendance coercion
- No changes to the existing public Rust engine or UniFFI bindings
- No QR scanner in the first pass
- No analytics or background refresh

## Anti-goals
- No hardcoded API key or Bearer token, no logging either value
- No WebView for the main app UI — WebView is only the APU login page
- No cleartext traffic, no credential storage, no copied APSpace branding

## Constraints (from REA evidence)
- Login: `https://auth.apu.edu.my/login?endpoint=<returnTo>&redirect_url=https://apspace.apu.edu.my&app_name=apspace`, observed in a WebView. The redirect domain belongs to APSpace, so an in-app WebView must observe the `code` parameter itself. Exchange: POST `{ code }` to `https://auth.apu.edu.my/token`; response has `token.token` and `user_id`.
- API key: public `GET https://api.apiit.edu.my/attendix_key/api_key` returns `API_KEY`.
- Summary: Bearer `GET /student/attendance?intake=...`, `GET /student/courses`, detail `GET /student/attendance_details?intake_code=...&module_code=...`.
- Sign: GraphQL `updateAttendance(otp: String!)`, Bearer + API key; OTP is three digits typed by the student or read from a lecturer QR.
- Server-side rate limit reported at 20 attempts/hour; surface it honestly rather than retrying blindly.
- APU time UTC+8, minSdk 24, existing Board visual language and BoardAction buttons.

## Approaches considered
1. **Kotlin auth + attendance client beside the Rust engine** — chosen. No native rebuild; the public Rust engine stays untouched, and the authenticated surface is isolated behind one repository.
2. **Extend Rust core + UniFFI** — rejected: binding regeneration and two ABI rebuilds for one feature.
3. **Manual token paste** — rejected as primary; user chose the in-app WebView SSO flow.

## Design
Add a small authenticated layer under `com.bdhackers.aputui.auth` and `com.bdhackers.aputui.attendance`:

- `AuthSession` — in-memory holder for Bearer token, API key and user id. No DataStore, no preferences, no room database. Cleared on sign-out and process death.
- `AuthScreen` — WebView loads the observed APU login URL; a WebViewClient watches for `code=` in the redirected URL, exchanges it for a token, then closes. Password is never typed into or stored by APChase.
- `AttendanceRepository` — fake-backed seam for tests; real implementation calls the observed endpoints with the in-memory session. Separates `loadCachedSummary` / `refreshSummary` / `sign(otp)`.
- `AttendanceViewModel` — summary state (semesters, subjects, overall percentage, freshness) and independent sign state (idle / submitting / success / error). Sign does not read summary state.
- `AttendanceScreen` — Board visual language, one primary Sign action, three numeric OTP fields, explicit success/error, per-subject detail rows, and a quiet "Sign in to view attendance" state when no session exists. Public tabs remain reachable without login.
- The API key is fetched once per session and reused; the sign action never waits on the summary request.

## Left to builder
- Confirm the exact API-key request header name from the recovered source maps before coding
- ViewModel tests at the repository seam; Compose tests for summary states, OTP entry and sign feedback
- On-device verification of login, summary and sign with the user's real account, without printing tokens
- Do not push without asking
