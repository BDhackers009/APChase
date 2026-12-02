# APChase Attendance Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: superpowers:executing-plans or subagent-driven-development. Steps use `- [ ]` syntax.

**Goal:** Add a login-free public tier and an in-memory authenticated tier for attendance summary and OTP sign-in, without APSpace's UI gating.

**Architecture:** Keep the Rust engine for public data. Add a Kotlin auth layer: AuthSession holds token/API key in memory only, a WebView performs APU SSO, and AttendanceRepository calls the observed REST and GraphQL endpoints behind a fakeable transport. Summary and sign state are independent.

**Tech Stack:** Kotlin, Compose, Android WebView, HttpURLConnection, coroutines, JUnit4 + Robolectric + Compose test.

**Spec:** docs/superpowers/specs/2026-12-02-apchase-attendance-design.md

## Global Constraints
- No credential, token or API key persistence; in-memory only, cleared on sign-out and process death.
- WebView only for the APU login page, never the main UI. All endpoints HTTPS, no cleartext.
- APU time UTC+8; public tabs stay usable without login.
- Sign action must never be disabled by a slow or failed summary request.
- Three-digit OTP only; no QR scanner in this pass. Do not push without approval.

## Review Focus
- Slow/failed summary while signing: test sign stays enabled and succeeds with a failing summary fake.
- Expired or missing token: test shows signed-out state and never sends empty Authorization.
- SSO redirect without code: test shows error and never exchanges.
- Server/rate-limit error: test shows honest error with no retry storm.
- Zero total classes in summary: test gives null percentage, never NaN.

### Task 1: AuthSession and transport seam

**Files:** Create `auth/AuthSession.kt`, `auth/AuthApi.kt`, `auth/HttpTransport.kt`; Test `AuthApiTest.kt`.

**Interfaces:** Produces `AuthSession { token, apiKey, userId, isSignedIn, signIn(token,userId), setApiKey(key), clear() }`; `interface HttpTransport { suspend fun get(url, headers): String; suspend fun post(url, body, headers): String }`; `AuthApi(transport, session).exchangeCode(code)` and `.fetchApiKey()`.

- [ ] **Step 1: Write failing tests** — exchangeCodeStoresTokenAndUserId; fetchApiKeyStoresKey; missingTokenLeavesSessionSignedOut.
- [ ] **Step 2: Run** `gradlew testDebugUnitTest --tests '*AuthApiTest'` — expect FAIL.
- [ ] **Step 3: Implement** — POST `{code}` to `https://auth.apu.edu.my/token`, read `token.token` and `user_id`; GET `https://api.apiit.edu.my/attendix_key/api_key`, read `API_KEY`; HttpURLConnection with 20s timeout; log nothing sensitive.
- [ ] **Step 4: Run** the same test — expect PASS.
- [ ] **Step 5: Commit** `feat: add in-memory auth session and token exchange`.

### Task 2: WebView login screen

**Files:** Create `auth/AuthScreen.kt`; Modify `navigation/AppNavigation.kt`; Test `AuthScreenTest.kt`.

**Interfaces:** Consumes AuthApi, AuthSession. Produces `AuthScreen(onCode: (String) -> Unit, onCancel: () -> Unit)` and route `auth`.

- [ ] **Step 1: Write failing test** — redirectWithoutCodeShowsError.
- [ ] **Step 2: Run** `gradlew testDebugUnitTest --tests '*AuthScreenTest'` — expect FAIL.
- [ ] **Step 3: Implement** — load `https://auth.apu.edu.my/login?endpoint=<returnTo>&redirect_url=https://apspace.apu.edu.my&app_name=apspace`; WebViewClient watches `code=`, URL-decodes, calls onCode; no password field rendered by APChase.
- [ ] **Step 4: Run** the same test — expect PASS.
- [ ] **Step 5: Commit** `feat: add APU SSO login screen`.

### Task 3: Attendance repository and summary state

**Files:** Create `attendance/AttendanceRepository.kt`, `attendance/AttendanceViewModel.kt`; Test `AttendanceViewModelTest.kt`.

**Interfaces:** Consumes AuthSession, HttpTransport. Produces `AttendanceSummary(semesters, overallPercent, fromCache, stale)`; `AttendanceViewModel(repository, workDispatcher)` with `state`, `refresh()`, `sign(otp)`.

- [ ] **Step 1: Write failing tests** — cacheFirstSummary; failedRefreshKeepsCacheAndMarksStale; zeroTotalClassesGivesNullPercent; signSurvivesFailingSummary; signRejectsInvalidOtp.
- [ ] **Step 2: Run** `gradlew testDebugUnitTest --tests '*AttendanceViewModelTest'` — expect FAIL.
- [ ] **Step 3: Implement** — GET `/student/attendance?intake=...`, `/student/courses`, `/student/attendance_details?...` with Bearer header; group by `SEMESTER`; percent = sum(TOTAL_CLASSES-TOTAL_ABSENT)/sum(TOTAL_CLASSES)*100, null on zero denominator.
- [ ] **Step 4: Run** the same test — expect PASS.
- [ ] **Step 5: Commit** `feat: add attendance summary repository and state`.

### Task 4: Sign mutation and Attendance screen

**Files:** Create `attendance/SignRepository.kt`, `attendance/AttendanceScreen.kt`; Tests `SignRepositoryTest.kt`, `AttendanceScreenTest.kt`.

**Interfaces:** Consumes AuthSession, HttpTransport, AttendanceViewModel. Produces `SignRepository.sign(otp): Result<Unit>`; `AttendanceScreen(state, onSignIn, onOtpChange, onSign, onRefresh)`.

- [ ] **Step 1: Write failing tests** — mutationContainsOtp; headersCarryBearerAndXApiKey; noRetryOnServerError; screenShowsSummary/threeOtpFields/signEnabledWhileSummaryLoads/signedOutState.
- [ ] **Step 2: Run** `gradlew testDebugUnitTest --tests '*SignRepositoryTest' --tests '*AttendanceScreenTest'` — expect FAIL.
- [ ] **Step 3: Implement** — POST `https://attendix.apu.edu.my/graphql` with `Authorization: Bearer` and `x-api-key`; OTP three numeric 48dp fields; Board visual language; no QR.
- [ ] **Step 4: Run** the same tests — expect PASS.
- [ ] **Step 5: Commit** `feat: add attendance summary and OTP sign screen`.

### Task 5: Navigation wiring and device verification

**Files:** Modify `MainActivity.kt`, `navigation/AppNavigation.kt`.

- [ ] **Step 1: Wire** auth route, Attendance destination and ViewModel factories; public tabs still reachable with no session.
- [ ] **Step 2: Run** `gradlew testDebugUnitTest assembleDebug` — expect PASS.
- [ ] **Step 3: Verify on SM-A346E** — public tabs signed out; SSO opens real APU page; summary loads; three OTP digits; sign feedback; sign tappable while summary is slow. Never print tokens or press unrelated real-world buttons.
- [ ] **Step 4: Commit** `feat: wire APChase attendance into navigation` and report.
