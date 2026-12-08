# APChase Polish Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Keep students signed in across restarts, explain sign-in failures safely, open real data from Profile, render sign results in plain language, refresh the attendance percentage after a successful sign, give every student a normal way to switch accounts, and never show a raw classcode or ISO timestamp.

**Architecture:** Harden the existing layers in place. `AuthSession` gains a `SessionStore` seam (EncryptedSharedPreferences in the app, in-memory in tests). Auth failures carry a step plus a safe detail. Two pure Kotlin formatters (sign result text, sign error text) own all user-facing copy. `AttendanceSource` gains an `invalidateSummary()` seam so a successful sign drops the cached snapshot and reloads in a separate job. Profile's fake preview is deleted and View opens the existing Quick Lookup screen through a new `openIntake` entry point. Profile gains a real Switch student action: `ProfileViewModel.switchStudent()` clears the saved config, `AttendanceViewModel.signOut()` clears the auth session and attendance cache, and navigation returns to onboarding.

**Tech Stack:** Kotlin, Jetpack Compose, AndroidX Security Crypto, SharedPreferences, coroutines, JUnit4 + Robolectric + Compose UI test.

**Spec:** docs/superpowers/specs/2026-12-08-apchase-polish-design.md

## Global Constraints

- minSdk 24, compileSdk 37, Kotlin 2.4.21, Compose BOM 2026.09.00; do not change versions already pinned in `android/app/build.gradle.kts`.
- Only new dependency: `androidx.security:security-crypto:1.1.0` (deprecated upstream but approved by the design; keep it isolated in `auth/SessionStore.kt`).
- Test and build command, run from the repo root: `cd android; $env:JAVA_HOME='C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot'; .\gradlew.bat testDebugUnitTest assembleDebug`. A single class: same prefix, then `--tests "*ClassName"`.
- Never log, display or assert on a Bearer token, API key, OTP or auth code value. Test fixtures use obvious placeholders (`token-test`, `key-test`).
- No real sign attempt in tests; OTP signing is mocked only.
- No changes under `android/app/src/main/java/com/bdhackers/aputui/engine/`, the Rust crate, or the UniFFI bindings.
- Board visual language only: `BoardBody` (15sp) for body, `BoardLabel` (12sp) for labels, `BoardMono` only where the content is genuinely a code. No emoji, no decorative icons.
- APU time is UTC+8; dates render in English (`Locale.ENGLISH`).
- The "Test sign" control stays inside `if (BuildConfig.DEBUG)`; it must never be reachable in a release build.
- Server classcode contract, taken from a real success: `CSSE___CT074-3-2-CCP-LAB-37___2026-11-23`, with service date `2026-12-07`. Segment 1 is the intake, segment 2 is the module, segment 3 is an ISO `yyyy-MM-dd` date. The service `date` field wins when both are present.
- `androidx.security:security-crypto` being deprecated upstream is accepted; do not revisit the dependency choice.
- Do not push. Every task ends with its own commit.

## Review Focus

- A friend's account fails to sign in: they see which step failed (page load, token exchange, API key) with an HTTP status or exception class, never a response body, code or token.
- The app is swiped away or killed, then reopened: the previous session is restored from encrypted storage and Attendance shows the signed-in state without a WebView round trip.
- View is tapped on an intake with no known group: the timetable still loads by intake code and the screen says the group is unknown instead of borrowing the saved group.
- The lecturer's code was already used: the server says "Record exist" and the student reads "Attendance was already marked for this class."
- The classcode does not match `INTAKE___MODULE___DATE` or its date is unparseable: the dialog omits what it cannot read and never falls back to the raw underscored string.
- The sign dialog is opened at 200% font scale: every row and the Done button stay reachable and readable, with no clipped text.
- A class is signed successfully and the dialog is still on screen: the percentage below updates on its own, without a pull-to-refresh, and the success feedback never waited for that request.
- The sign request fails, for example on a used OTP: the old summary is untouched and no refresh is fired.
- Switch student is tapped: the app returns to TP onboarding with no saved TP, intake or group, and no APU session; a new TP then rebuilds the public tabs for the new student.
- A real success classcode (`CSSE___CT074-3-2-CCP-LAB-37___2026-11-23`): the dialog shows `CT074-3-2-CCP-LAB-37`, never `CSSE` or the raw string, and formats the service date `7 Dec 2026`.

---

### Task 1: Encrypted session storage

**Files:**
- Create: `android/app/src/main/java/com/bdhackers/aputui/auth/SessionStore.kt`
- Modify: `android/app/src/main/java/com/bdhackers/aputui/auth/AuthSession.kt`
- Modify: `android/app/src/main/java/com/bdhackers/aputui/ApuApplication.kt`
- Modify: `android/app/build.gradle.kts`
- Test: `android/app/src/test/java/com/bdhackers/aputui/AuthSessionTest.kt` (new)
- Test: `android/app/src/test/java/com/bdhackers/aputui/AttendanceViewModelTest.kt` (add one test)

**Interfaces:**
- Produces: `data class StoredSession(val token: String, val apiKey: String?, val userId: String)`.
- Produces: `interface SessionStore { fun load(): StoredSession?; fun save(session: StoredSession); fun clear() }`.
- Produces: `class MemorySessionStore : SessionStore` (default, no persistence) and `class EncryptedSessionStore(context: Context) : SessionStore`.
- Produces: `AuthSession(private val store: SessionStore = MemorySessionStore())` with the existing `token`, `apiKey`, `userId`, `isSignedIn`, `signIn(token, userId)`, `setApiKey(key)`, `clear()`.

- [ ] **Step 1: Write the failing tests**

In `AuthSessionTest.kt`:

```kotlin
@Test fun signingInStoresTheCredentialsForTheNextLaunch()
// AuthSession(store).signIn("token-test","user-test"); setApiKey("key-test")
// assertEquals(StoredSession("token-test","key-test","user-test"), store.saved)

@Test fun aNewSessionRestoresAStoredSignIn()
// store = FakeSessionStore(StoredSession("token-test","key-test","user-test"))
// AuthSession(store): assertTrue(isSignedIn); assertEquals all three fields

@Test fun clearingWipesTheStoredSession()
// sign in, set key, clear(); assertNull(store.saved); assertFalse(isSignedIn); assertNull(apiKey)

@Test fun aStoredSessionWithoutATokenIsIgnored()
// FakeSessionStore(StoredSession("", null, "user-test")); assertFalse(isSignedIn)
```

In `AttendanceViewModelTest.kt`, add `restoredSessionShowsAttendanceWithoutSigningIn`: build `AuthSession(FakeSessionStore(StoredSession("token-test","key-test","user-test")))`, construct `AttendanceViewModel(successSource, successSigner, session, StandardTestDispatcher(testScheduler))`, `advanceUntilIdle()`, then assert `signedIn` is true, `refreshCalls == 1` and `summary == freshSummary`.

Use a private `FakeSessionStore(var saved: StoredSession? = null)` in each test file (five lines; do not share test helpers across files).

- [ ] **Step 2: Run the tests to verify they fail**

Run: `.\gradlew.bat testDebugUnitTest --tests "*AuthSessionTest"` (with JAVA_HOME set as in Global Constraints).
Expected: FAIL — `Unresolved reference: SessionStore`.

- [ ] **Step 3: Implement the store seam and persistence**

`SessionStore.kt`:

```kotlin
class EncryptedSessionStore(context: Context) : SessionStore {
    private val preferences: SharedPreferences? = runCatching { create(context.applicationContext) }.getOrNull()
    // load(): null when prefs is null or the token is blank; read "token", "api_key", "user_id"
    // save(): put all three and apply(); clear(): edit().clear().apply()
    private companion object {
        const val FILE = "apchase_session"
        const val TOKEN = "token"
        const val API_KEY = "api_key"
        const val USER_ID = "user_id"
        fun create(context: Context): SharedPreferences {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            return EncryptedSharedPreferences.create(
                context,
                FILE,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
            )
        }
    }
}
```

A keystore failure must degrade to no persistence, never crash launch. Add a one-line comment saying so; never log the exception.

`AuthSession`: restore in `init` from `store.load()`; `signIn`/`setApiKey` call a private `persist()` that writes `StoredSession` only when the token is non-blank; `clear()` resets fields then `store.clear()`.

`android/app/build.gradle.kts`: add `implementation("androidx.security:security-crypto:1.1.0")` after the navigation dependency.

`ApuApplication.kt`: `val authSession: AuthSession by lazy { AuthSession(EncryptedSessionStore(this)) }`.

- [ ] **Step 4: Run the tests to verify they pass**

Run: `.\gradlew.bat testDebugUnitTest --tests "*AuthSessionTest" --tests "*AttendanceViewModelTest"`.
Expected: PASS, including the pre-existing tests (they construct `AuthSession()`, which is now memory-backed).

- [ ] **Step 5: Verify the app still builds**

Run: `.\gradlew.bat assembleDebug`.
Expected: BUILD SUCCESSFUL.

- [ ] **Step 6: Commit**

```bash
git add android/app/build.gradle.kts android/app/src/main/java/com/bdhackers/aputui/auth/SessionStore.kt android/app/src/main/java/com/bdhackers/aputui/auth/AuthSession.kt android/app/src/main/java/com/bdhackers/aputui/ApuApplication.kt android/app/src/test/java/com/bdhackers/aputui/AuthSessionTest.kt android/app/src/test/java/com/bdhackers/aputui/AttendanceViewModelTest.kt
git commit -m "feat(auth): persist the session in encrypted preferences"
```

---

### Task 2: Name the failing sign-in step

**Files:**
- Create: `android/app/src/main/java/com/bdhackers/aputui/auth/AuthDiagnostics.kt`
- Modify: `android/app/src/main/java/com/bdhackers/aputui/auth/AuthApi.kt`
- Modify: `android/app/src/main/java/com/bdhackers/aputui/auth/AuthScreen.kt`
- Modify: `android/app/src/main/java/com/bdhackers/aputui/navigation/AppNavigation.kt`
- Test: `android/app/src/test/java/com/bdhackers/aputui/AuthDiagnosticsTest.kt` (new)

**Interfaces:**
- Produces: `enum class AuthStep(val label: String) { PageLoad("page load"), TokenExchange("token exchange"), ApiKey("API key") }`.
- Produces: `class AuthException(val step: AuthStep, val detail: String?) : Exception(step.label)`.
- Produces: `fun authFailureText(failure: Throwable): String`, `fun describeAuthFailure(step: AuthStep, detail: String?): String`, `fun safeFailureDetail(failure: Throwable): String?`.
- `AuthApi.exchangeCode(code)` and `AuthApi.fetchApiKey()` keep their signatures but throw `AuthException` with `step = TokenExchange` / `ApiKey`.

- [ ] **Step 1: Write the failing tests**

`AuthDiagnosticsTest.kt`, all pure JVM:

```kotlin
@Test fun tokenExchangeFailureNamesTheStepAndStatusCode()
// transport throws IllegalStateException("HTTP 401") from post()
// runCatching { AuthApi(transport, AuthSession()).exchangeCode("code-one") }
// exception is AuthException; step == TokenExchange; detail == "HTTP 401"
// authFailureText(exception) == "Sign-in failed at token exchange (HTTP 401). Try again."
// message does not contain "code-one"

@Test fun apiKeyFailureNamesTheApiKeyStep()
// post() succeeds, get() throws IllegalStateException("HTTP 500")
// step == ApiKey; authFailureText contains "API key" and "(HTTP 500)"

@Test fun unexpectedFailuresReportTheClassNotTheMessage()
// transport throws IllegalStateException("secret token-test")
// authFailureText contains "(IllegalStateException)" and not "secret"

@Test fun pageLoadFailureNamesThePageLoadStep()
// describeAuthFailure(AuthStep.PageLoad, "net::ERR_NAME_NOT_RESOLVED")
// == "Sign-in failed at page load (net::ERR_NAME_NOT_RESOLVED). Try again."

@Test fun missingDetailFormatsWithoutParentheses()
// describeAuthFailure(AuthStep.TokenExchange, null) == "Sign-in failed at token exchange. Try again."
```

- [ ] **Step 2: Run the tests to verify they fail**

Run: `.\gradlew.bat testDebugUnitTest --tests "*AuthDiagnosticsTest"`.
Expected: FAIL — `Unresolved reference: AuthStep`.

- [ ] **Step 3: Implement diagnostics and wrap the API calls**

`AuthDiagnostics.kt`: `describeAuthFailure` returns `"Sign-in failed at " + step.label + detail?.let { " ($it)" }.orEmpty() + ". Try again."`. `safeFailureDetail` returns the message when it matches `^HTTP \d{3}$`, otherwise `failure::class.simpleName`. `authFailureText` uses the `AuthException` fields when present, otherwise falls back to `AuthStep.TokenExchange` plus `safeFailureDetail`.

`AuthApi`: wrap each call body in `try { ... } catch (cancellation: CancellationException) { throw cancellation } catch (failure: Exception) { throw AuthException(AuthStep.TokenExchange, safeFailureDetail(failure)) }` (and `AuthStep.ApiKey` for `fetchApiKey`). Do not change URLs, headers or JSON keys.

`AppNavigation.kt` auth route: replace `"Sign-in failed. Please try again."` with `authFailureText(requireNotNull(exchanged.exceptionOrNull()))`. Keep the `attendanceViewModel.signOut()` call on failure and the `isExchanging` guard.

`AuthScreen.kt`: the `PageState.Failed` notice becomes `BoardNotice(message = describeAuthFailure(AuthStep.PageLoad, page.detail.ifBlank { null }), tone = BoardTone.Alert)` and drops its old "Couldn't load..." message. Keep the Retry button and the site-level `error` notice unchanged.

- [ ] **Step 4: Run the tests to verify they pass**

Run: `.\gradlew.bat testDebugUnitTest --tests "*AuthDiagnosticsTest" --tests "*AuthApiTest" --tests "*AuthScreenTest"`.
Expected: PASS. The existing redirect/host tests are untouched: `https://evil.example/?code=stolen` still yields no code.

- [ ] **Step 5: Commit**

```bash
git add android/app/src/main/java/com/bdhackers/aputui/auth/AuthDiagnostics.kt android/app/src/main/java/com/bdhackers/aputui/auth/AuthApi.kt android/app/src/main/java/com/bdhackers/aputui/auth/AuthScreen.kt android/app/src/main/java/com/bdhackers/aputui/navigation/AppNavigation.kt android/app/src/test/java/com/bdhackers/aputui/AuthDiagnosticsTest.kt
git commit -m "feat(auth): name the failing sign-in step"
```

---

### Task 3: Plain-language sign result and error copy

**Files:**
- Create: `android/app/src/main/java/com/bdhackers/aputui/attendance/SignResultText.kt`
- Modify: `android/app/src/main/java/com/bdhackers/aputui/attendance/AttendanceViewModel.kt`
- Test: `android/app/src/test/java/com/bdhackers/aputui/SignResultTextTest.kt` (new)
- Test: `android/app/src/test/java/com/bdhackers/aputui/AttendanceViewModelTest.kt` (add one test)

**Interfaces:**
- Produces: `data class SignDetails(val subject: String? = null, val date: String? = null, val time: String? = null, val classType: String? = null)` — `null` means "omit this row".
- Produces: `fun formatSignDetails(result: SignResult?, summary: AttendanceSummary?): SignDetails`.
- Produces: `fun signErrorMessage(raw: String?): String`.
- `AttendanceViewModel` maps failures through `signErrorMessage`; `SignRepository` is unchanged.

**Pinned classcode shape.** A real success returned `classcode = "CSSE___CT074-3-2-CCP-LAB-37___2026-11-23"` and `date = "2026-12-07"`. Segment 1 (`CSSE`) is the intake and is never shown as a subject; segment 2 (`CT074-3-2-CCP-LAB-37`) is the module; segment 3 is a `yyyy-MM-dd` date. The service `date` field is authoritative when present. All fixtures below use this exact pair.

- [ ] **Step 1: Write the failing tests**

`SignResultTextTest.kt`:

```kotlin
@Test fun classcodePrefersTheSubjectNameFromTheSummary()
// result: classcode "CSSE___CT074-3-2-CCP-LAB-37___2026-11-23", date "2026-12-07",
//         startTime "9:00 AM", endTime "11:00 AM", classType "Lecture"
// summary: one subject with module "CT074-3-2-CCP-LAB-37", subject "Data Structures"
// assertEquals("Data Structures", details.subject); "7 Dec 2026"; "09:00 - 11:00"; "Lecture"
// no field contains "CSSE" or "2026-11-23"

@Test fun classcodeFallsBackToTheMiddleModuleSegment()
// same result, empty summary -> subject == "CT074-3-2-CCP-LAB-37"
// never "CSSE", never the raw classcode, never the date segment

@Test fun classcodeDateSegmentIsUsedWhenTheServiceDateIsMissing()
// date null, classcode "CSSE___CT074-3-2-CCP-LAB-37___2026-11-23" -> "23 Nov 2026"

@Test fun isoDateFromTheServiceWinsOverTheClasscodeSegment()
// date "2026-12-07T00:00:00+08:00", classcode "...___2026-11-23" -> "7 Dec 2026"

@Test fun anUnexpectedClasscodeNeverLeaksUnderscores()
// classcode "MALFORMED", no date/time/type -> subject == null and no field contains "_" or "MALFORMED"

@Test fun missingEverythingProducesAnEmptyDetailSet()
// formatSignDetails(null, null) == SignDetails()

@Test fun timeIsTwentyFourHourAndSingleSided()
// startTime "09:00", endTime null -> "09:00"
```

Add to `AttendanceViewModelTest.kt`: `recordExistErrorBecomesGuidance` — signer returns `Result.failure(IllegalStateException("GraphQL error: Record exist"))`; after `sign("123")` and `advanceUntilIdle()`, `signState == SignState.Error("Attendance was already marked for this class.")`.

- [ ] **Step 2: Run the tests to verify they fail**

Run: `.\gradlew.bat testDebugUnitTest --tests "*SignResultTextTest"`.
Expected: FAIL — `Unresolved reference: formatSignDetails`.

- [ ] **Step 3: Implement the formatter**

`SignResultText.kt` rules, exactly:
- Split `classcode` on `"___"` with `limit = 3`; only a 3-part split counts. `parts[0]` is the intake and is discarded, `module = parts[1].trim()`, `dateSegment = parts[2].trim()`. For the pinned response this yields `module = "CT074-3-2-CCP-LAB-37"` and `dateSegment = "2026-11-23"`.
- `subject` = first summary subject whose `module` equals `module` ignoring case, using its non-blank `subject`; else `module`; else `null`. Never fall back to `parts[0]`.
- `date` = `parseSignDate(result.date)` ?: `parseSignDate(dateSegment)`, formatted with `DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)`. The date segment is ISO `yyyy-MM-dd`, so `parseSignDate` tries `OffsetDateTime`, then `LocalDateTime`, then `LocalDate`; anything else is `null`. `BASIC_ISO_DATE` is not a server shape; do not add it.
- `time` = normalise `startTime` and `endTime` (try `OffsetDateTime`, `HH:mm:ss`, `HH:mm`, then `h:mm a`), render as `HH:mm`, join non-null parts with `" - "`, `null` when neither parses.
- `classType` = trimmed, `null` when blank.

`signErrorMessage`: strip a leading `"GraphQL error: "`, trim, then: contains `"record exist"` (ignore case) -> `"Attendance was already marked for this class."`; contains `"invalid otp"` (ignore case) -> `"That code isn't valid. Ask your lecturer for a fresh code."`; non-blank -> the stripped message; blank -> `"Couldn't sign attendance."`.

`AttendanceViewModel`: `onFailure = { SignState.Error(signErrorMessage(it.message)) }`. Leave the local pre-checks ("Enter a 3-digit OTP.", "Sign in to sign attendance.") untouched.

- [ ] **Step 4: Run the tests to verify they pass**

Run: `.\gradlew.bat testDebugUnitTest --tests "*SignResultTextTest" --tests "*AttendanceViewModelTest" --tests "*SignRepositoryTest"`.
Expected: PASS; `SignRepositoryTest` still sees the stripped server message.

- [ ] **Step 5: Commit**

```bash
git add android/app/src/main/java/com/bdhackers/aputui/attendance/SignResultText.kt android/app/src/main/java/com/bdhackers/aputui/attendance/AttendanceViewModel.kt android/app/src/test/java/com/bdhackers/aputui/SignResultTextTest.kt android/app/src/test/java/com/bdhackers/aputui/AttendanceViewModelTest.kt
git commit -m "feat(attendance): format sign results and map server errors"
```

---

### Task 4: Refresh the summary after a successful sign

**Files:**
- Modify: `android/app/src/main/java/com/bdhackers/aputui/attendance/AttendanceRepository.kt`
- Modify: `android/app/src/main/java/com/bdhackers/aputui/attendance/AttendanceViewModel.kt`
- Test: `android/app/src/test/java/com/bdhackers/aputui/AttendanceViewModelTest.kt`

**Interfaces:**
- Produces: `AttendanceSource.invalidateSummary()` — non-suspend, with a default empty body so cache-less test doubles stay source-compatible.
- Produces: `AttendanceRepository.invalidateSummary()` — sets the cached snapshot to `null`. The field becomes `@Volatile private var cached` because `refreshSummary` writes it on the work dispatcher while `invalidateSummary` is called from the main thread.
- Produces: `AttendanceViewModel` private `refreshAfterSign()` — cancels `loadJob`, calls `source.invalidateSummary()`, then `load()`. It runs only after a success result has been published, never before.
- `AttendanceViewModel.signOut()` also cancels `loadJob` and invalidates the summary, so a new student never inherits the previous student's percentages.

- [ ] **Step 1: Write the failing tests**

Add to `AttendanceViewModelTest.kt`. Extend the private `FakeSource` with `var invalidateCalls`, an `override fun invalidateSummary() { invalidateCalls += 1 }`, and a `gateFromRefreshCall: Int = 1` so the existing first-load gate keeps working while a later refresh can be gated on its own.

```kotlin
@Test fun successfulSignInvalidatesAndRefreshesTheSummary()
// initial load finishes: refreshCalls == 1
// viewModel.sign("123"); advanceUntilIdle()
// assertEquals(1, source.invalidateCalls)
// assertEquals(2, source.refreshCalls)
// signState is SignState.Success and summary is the fresh summary

@Test fun failedSignDoesNotTouchTheSummary()
// signer returns Result.failure(IllegalStateException("network"))
// advanceUntilIdle(); sign("123"); advanceUntilIdle()
// assertEquals(0, source.invalidateCalls)
// assertEquals(1, source.refreshCalls)
// signState is SignState.Error and summary is still the pre-sign one

@Test fun signFeedbackPublishesBeforeTheAutomaticRefreshFinishes()
// source with gateFromRefreshCall = 2 and an uncompleted gate
// initial load completes; sign("123"); runCurrent()
// assertTrue(signState is SignState.Success) while the gate is still awaiting
// assertEquals(2, source.refreshCalls)
// gate.complete(Unit); advanceUntilIdle(); summary is the fresh one

@Test fun signOutForgetsThePreviousStudentsSummary()
// signed in and loaded; signOut()
// assertFalse(session.isSignedIn); assertNull(session.apiKey)
// assertFalse(state.signedIn); assertNull(state.summary)
// assertEquals(1, source.invalidateCalls)
```

- [ ] **Step 2: Run the tests to verify they fail**

Run: `.gradlew.bat testDebugUnitTest --tests "*AttendanceViewModelTest"`.
Expected: FAIL — `Unresolved reference: invalidateSummary`.

- [ ] **Step 3: Implement the seam and the background refresh**

`AttendanceSource`: add `fun invalidateSummary() {}` as a default no-op so existing test doubles keep compiling.

`AttendanceRepository`: add `override fun invalidateSummary() { cached = null }` and mark `cached` `@Volatile`. Leave the HTTP and parsing code untouched.

`AttendanceViewModel.sign`: publish the result first, then react to it only when it succeeded:

```kotlin
val succeeded = result.isSuccess
_state.update { current ->
    current.copy(
        signState = result.fold(
            onSuccess = { SignState.Success(it) },
            onFailure = { SignState.Error(signErrorMessage(it.message)) },
        ),
    )
}
if (succeeded) refreshAfterSign()
```

```kotlin
private fun refreshAfterSign() {
    loadJob?.cancel()
    source.invalidateSummary()
    load()
}
```

`signOut()` becomes:

```kotlin
fun signOut() {
    session.clear()
    loadJob?.cancel()
    source.invalidateSummary()
    _state.value = AttendanceUiState()
}
```

The `SignState.Success` update lands before `refreshAfterSign()` starts, so the dialog is never waiting on the summary. Do not disable, delay or gate the sign action on `loading`.

- [ ] **Step 4: Run the tests to verify they pass**

Run: `.gradlew.bat testDebugUnitTest --tests "*AttendanceViewModelTest" --tests "*AttendanceSummaryTest" --tests "*AttendanceScreenTest"`.
Expected: PASS. `signSucceedsWhileTheSummaryRefreshFails` still passes: the post-sign refresh fails again and the cached data stays marked stale.

- [ ] **Step 5: Commit**

```bash
git add android/app/src/main/java/com/bdhackers/aputui/attendance/AttendanceRepository.kt android/app/src/main/java/com/bdhackers/aputui/attendance/AttendanceViewModel.kt android/app/src/test/java/com/bdhackers/aputui/AttendanceViewModelTest.kt
git commit -m "fix(attendance): refresh the summary after a successful sign"
```

---

### Task 5: Render the sign dialog in Board type

**Files:**
- Modify: `android/app/src/main/java/com/bdhackers/aputui/attendance/AttendanceScreen.kt`
- Test: `android/app/src/test/java/com/bdhackers/aputui/AttendanceScreenTest.kt`

**Interfaces:**
- Consumes: `formatSignDetails(SignResult?, AttendanceSummary?): SignDetails` from Task 3.
- `SignDialogState` becomes `internal data class SignDialogState(val success: Boolean, val message: String, val rows: List<Pair<String, String>>)`.
- The dialog contents move into `@Composable internal fun SignResultBody(result: SignDialogState, onDismiss: () -> Unit)`; `SignResultDialog` becomes `Dialog { SignResultBody(result, onDismiss) }`. The seam exists so a test can render the body at 2x font scale, since a Dialog window does not inherit an outer `LocalDensity`.

- [ ] **Step 1: Write the failing tests**

Add to `AttendanceScreenTest.kt`:

```kotlin
@Test fun successDialogShowsSubjectDateTimeAndType()
// SignState.Success(SignResult(classcode = "CSSE___CT074-3-2-CCP-LAB-37___2026-11-23",
//   date = "2026-12-07", startTime = "09:00", endTime = "11:00", classType = "Lecture"))
// with a summary containing module CT074-3-2-CCP-LAB-37 / "Data Structures"
// assert "Subject", "Data Structures", "Date", "7 Dec 2026", "Time", "09:00 - 11:00", "Class", "Lecture"
// assert 0 nodes containing "CSSE", "2026-11-23" or "2026-12-07"

@Test fun dialogBodyStaysReadableAndScrollableAtTwoTimesFontScale()
// val state = SignDialogState(success = true, message = "Your attendance is recorded for this class.",
//   rows = listOf("Subject" to "Data Structures", "Date" to "7 Dec 2026",
//                 "Time" to "09:00 - 11:00", "Class" to "Lecture"))
// CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) { SignResultBody(state, {}) }
// assert all four values are displayed
// and onNode(hasClickAction() and hasText("Done")).performScrollTo().assertIsDisplayed()

@Test fun unexpectedClasscodeDialogShowsNoIdentifiers()
// SignResult(classcode = "MALFORMED") -> "Attendance marked" displayed, 0 nodes containing "MALFORMED" or "_"
```

- [ ] **Step 2: Run the tests to verify they fail**

Run: `.\gradlew.bat testDebugUnitTest --tests "*AttendanceScreenTest"`.
Expected: FAIL — the dialog still shows the raw classcode and mono detail lines.

- [ ] **Step 3: Implement the dialog**

In the `LaunchedEffect(state.signState)` success branch, build rows from `formatSignDetails(sign.detail, state.summary)`: `"Subject" to subject`, `"Date" to date`, `"Time" to time`, `"Class" to classType`, keeping only non-null values. Error branch keeps `rows = emptyList()`.

`SignResultBody`: put `.verticalScroll(rememberScrollState())` on the content `Column`; `SignResultDialog` wraps it in `Dialog`. Render each row as `Text(label, style = BoardLabel, color = palette.muted)` above `Text(value, style = BoardBody, color = palette.ink)`, spaced 4.dp; no `BoardMono` anywhere in the dialog. Keep the 3.dp signal/alert hairline, title, message, `BoardRule()` and the Done `BoardAction`. Remove the now-unused `AlertDialog`/`TextButton` imports. Leave the `BuildConfig.DEBUG` guard and "Test sign" label exactly as they are.

- [ ] **Step 4: Run the tests to verify they pass**

Run: `.\gradlew.bat testDebugUnitTest --tests "*AttendanceScreenTest"`.
Expected: PASS, including the existing `signFeedbackIsExplicit` and 48.dp OTP target tests.

- [ ] **Step 5: Commit**

```bash
git add android/app/src/main/java/com/bdhackers/aputui/attendance/AttendanceScreen.kt android/app/src/test/java/com/bdhackers/aputui/AttendanceScreenTest.kt
git commit -m "feat(attendance): render the sign dialog in plain language"
```

---

### Task 6: Profile View opens real Quick Lookup

The fake preview is out of scope from here on: `ProfileQuickLookupViewModel`'s `activeIntake`/`activeGroup` state and the ProfileScreen "Quick lookup" / "Viewing" preview block are deleted, not ported. Quick lookup itself stays as a separate, real feature reached by "Look up a student" and by View.

**Files:**
- Modify: `android/app/src/main/java/com/bdhackers/aputui/profile/QuickLookupViewModel.kt`
- Modify: `android/app/src/main/java/com/bdhackers/aputui/profile/ProfileScreen.kt`
- Modify: `android/app/src/main/java/com/bdhackers/aputui/navigation/AppNavigation.kt`
- Modify: `android/app/src/main/java/com/bdhackers/aputui/MainActivity.kt`
- Delete: `android/app/src/test/java/com/bdhackers/aputui/ProfileQuickLookupTest.kt`
- Test: `android/app/src/test/java/com/bdhackers/aputui/QuickLookupViewModelTest.kt`
- Test: `android/app/src/test/java/com/bdhackers/aputui/ProfileScreenTest.kt`

**Interfaces:**
- Produces: `QuickLookupViewModel.openIntake(code: String)` — trims and uppercases, sets `query`, sets `identity = QuickLookupIdentity(tp = null, intake, group = "")`, `availableIntakes = listOf(intake)`, cancels any in-flight job, then loads the current week.
- Produces: `ProfileScreen(state: ProfileUiState, onLookupIntake: (String) -> Unit, onQuickLookup: () -> Unit, onRetry: () -> Unit)`.
- Removes: `ProfileQuickLookupViewModel` and `ProfileQuickLookupUiState`, both declared at the top of `ProfileScreen.kt`.
- `AppNavigation` drops its `quickLookupViewModel: ProfileQuickLookupViewModel` parameter; `MainActivity` drops that provider.

- [ ] **Step 1: Write the failing tests**

In `QuickLookupViewModelTest.kt`:

```kotlin
@Test fun openIntakeLoadsWithoutASavedGroup()
// repository with campusClasses = listOf(campusClass, otherCampusClass)
// viewModel.openIntake("ucff2511ct"); advanceUntilIdle()
// identity == QuickLookupIdentity(null, "UCFF2511CT", ""); query == "UCFF2511CT"
// classes == listOf(mappedCampusClass); timetableQueries.isEmpty(); campusCalls == 1
// saveConfigCalls == 0 and state.savedIntakes is unchanged

@Test fun openIntakeReplacesAPreviousLookup()
// lookup("tp123456") first, then openIntake("UCFF2511CT")
// final identity is the intake, classes are the campus ones, no timetable refresh for the intake
```

In `ProfileScreenTest.kt`: update every call to the new four-parameter signature; delete `activeQuickLookupShowsUnverifiedWarningAndReturnAction` and `increasedFontScaleKeepsIntakeAndReturnTargetsAtLeast48Dp` (the Return action is gone); keep `profileShowsSavedIdentityAndEveryAvailableIntake` with `onLookupIntake` capturing the code, and keep `increasedFontScaleKeepsIntakeActionAtLeast48Dp`. Add `viewOpensTheIntakeWithoutShowingAPreview`: click View, assert the callback receives `"INTAKE-OLD"` and that no "Quick lookup" or "Historical intake group behavior is unverified." text exists.

- [ ] **Step 2: Run the tests to verify they fail**

Run: `.\gradlew.bat testDebugUnitTest --tests "*QuickLookupViewModelTest" --tests "*ProfileScreenTest"`.
Expected: FAIL — `openIntake` unresolved; ProfileScreen still takes `lookupState` and `onReturnToProfile`.

- [ ] **Step 3: Implement the wiring and delete the preview**

`QuickLookupViewModel`: add `openIntake` next to `useIntake`, cancelling `job` before launching and clearing `error` and `dataError`. Do not save the intake to `SavedLookupStore` and do not touch `EngineConfig`.

`ProfileScreen.kt`: delete `ProfileQuickLookupUiState`, `ProfileQuickLookupViewModel` and the `if (lookupState.isActive)` block, plus imports that only they used (`ViewModel`, `viewModelScope`, `Clock`, coroutines, `ApuRepository`, `EngineConfig`, `BoardTone` if unused). Keep "Look up a student", Identity rows, Available intakes rows and the View action.

`AppNavigation.kt` Profile route: `onLookupIntake = { intake -> studentLookupViewModel.openIntake(intake); navController.navigate(Route.Lookup) }`, `onQuickLookup = { navController.navigate(Route.Lookup) }`, `onRetry = profileViewModel::retryLoad`. Remove the `quickLookupViewModel` parameter and the `ProfileQuickLookupViewModel`/`ProfileQuickLookupUiState` imports.

`MainActivity.kt`: remove the `ProfileQuickLookupViewModel` provider, its import, and the argument in the `AppNavigation` call.

```bash
git rm android/app/src/test/java/com/bdhackers/aputui/ProfileQuickLookupTest.kt
```

- [ ] **Step 4: Run the affected tests**

Run: `.\gradlew.bat testDebugUnitTest --tests "*QuickLookupViewModelTest" --tests "*ProfileScreenTest" --tests "*QuickLookupScreenTest"`.
Expected: PASS. The "Group is unknown for this intake." caution already exists in `QuickLookupScreen` and is now the real state for a View open.

- [ ] **Step 5: Run the whole suite and build**

Run: `cd android; $env:JAVA_HOME='C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot'; .\gradlew.bat testDebugUnitTest assembleDebug`.
Expected: BUILD SUCCESSFUL, every unit test green.

- [ ] **Step 6: Commit**

```bash
git add android/app/src/main/java/com/bdhackers/aputui/profile/QuickLookupViewModel.kt android/app/src/main/java/com/bdhackers/aputui/profile/ProfileScreen.kt android/app/src/main/java/com/bdhackers/aputui/navigation/AppNavigation.kt android/app/src/main/java/com/bdhackers/aputui/MainActivity.kt android/app/src/test/java/com/bdhackers/aputui/QuickLookupViewModelTest.kt android/app/src/test/java/com/bdhackers/aputui/ProfileScreenTest.kt
git commit -m "feat(profile): open quick lookup from an intake"
```

---

### Task 7: Switch student clears everything and returns to onboarding

The human partner chose to clear everything in one action: saved TP, intake, group, the attendance snapshot and the APU auth session. There is no partial switch and no preview state.

**Files:**
- Modify: `android/app/src/main/java/com/bdhackers/aputui/profile/ProfileViewModel.kt`
- Modify: `android/app/src/main/java/com/bdhackers/aputui/profile/ProfileScreen.kt`
- Modify: `android/app/src/main/java/com/bdhackers/aputui/navigation/AppNavigation.kt`
- Test: `android/app/src/test/java/com/bdhackers/aputui/ProfileViewModelTest.kt`
- Test: `android/app/src/test/java/com/bdhackers/aputui/ProfileScreenTest.kt`

**Interfaces:**
- Produces: `suspend fun ProfileViewModel.switchStudent(): Boolean`. Saves `EngineConfig(tp = "", intake = "", group = "", availableIntakes = emptyList())`, replaces the state with a fresh `ProfileUiState(isLoading = false)`, and returns `true`. On a save failure it keeps the profile, sets `syncError = "Couldn't switch student. Try again."` and returns `false`.
- Changes: `ProfileScreen(state, onLookupIntake, onQuickLookup, onSwitchStudent, onRetry)` — the final five-parameter signature. It replaces the four-parameter one from Task 6.
- Consumes: `AttendanceViewModel.signOut()`, which already calls `AuthSession.clear()` and invalidates the attendance cache (Task 4). Do not call `session.clear()` a second time from navigation.
- Navigation: only after `switchStudent()` returns `true` does the handler call `attendanceViewModel.signOut()` and navigate to `Route.Onboarding` with the back stack cleared. A failed save leaves the student on Profile with the error and still signed in.

- [ ] **Step 1: Write the failing tests**

In `ProfileViewModelTest.kt`:

```kotlin
@Test fun switchingStudentClearsTheSavedProfileAndANewTpRebuildsTheTabs() = runTest(dispatcher) {
    val repository = FakeRepository(loadResult = Result.success(configuredConfig()))
    val viewModel = ProfileViewModel(repository)
    advanceUntilIdle()

    assertTrue(viewModel.switchStudent())

    val saved = requireNotNull(repository.savedConfig)
    assertEquals("", saved.tp)
    assertEquals("", saved.intake)
    assertEquals("", saved.group)
    assertTrue(saved.availableIntakes.isEmpty())

    val cleared = viewModel.state.value
    assertFalse(cleared.hasProfile)
    assertEquals("", cleared.tp)
    assertEquals("", cleared.intake)
    assertEquals("", cleared.group)
    assertEquals(emptyList<String>(), cleared.availableIntakes)
    assertFalse(cleared.isLoading)
    assertNull(cleared.syncError)

    viewModel.onTpChange("NEW-TP")
    viewModel.continueWithTp()
    advanceUntilIdle()

    assertEquals("NEW-TP", repository.savedConfig?.tp)
    assertTrue(viewModel.state.value.hasProfile)
}

@Test fun failedSwitchKeepsTheProfileAndShowsGuidance() = runTest(dispatcher) {
    val repository = FakeRepository(
        loadResult = Result.success(configuredConfig()),
        saveResult = Result.failure(IllegalStateException("synthetic save failure")),
    )
    val viewModel = ProfileViewModel(repository)
    advanceUntilIdle()

    assertFalse(viewModel.switchStudent())

    assertTrue(viewModel.state.value.hasProfile)
    assertEquals("Couldn't switch student. Try again.", viewModel.state.value.syncError)
    assertNull(repository.savedConfig)
}
```

`hasProfile` is the flag AppNavigation uses to show the public tabs, so `false` after the switch and `true` after a new TP is the tab rebuild assertion.

Add the helper beside `emptyConfig()`:

```kotlin
private fun configuredConfig() = EngineConfig(
    tp = "TEST-TP",
    intake = "INTAKE-NEW",
    group = "GROUP-TEST",
    availableIntakes = listOf("INTAKE-OLD", "INTAKE-NEW"),
)
```

In `ProfileScreenTest.kt`: add `onSwitchStudent = {}` to every existing call. Add `switchStudentCallsBack`: render `savedProfile`, click "Switch student", assert the callback ran once. Extend `increasedFontScaleKeepsIntakeActionAtLeast48Dp` with `composeRule.onNodeWithText("Switch student").assertHeightIsAtLeast(48.dp)`.

- [ ] **Step 2: Run the tests to verify they fail**

Run: `.gradlew.bat testDebugUnitTest --tests "*ProfileViewModelTest" --tests "*ProfileScreenTest"`.
Expected: FAIL — `Unresolved reference: switchStudent`; ProfileScreen has no `onSwitchStudent` parameter.

- [ ] **Step 3: Implement the switch**

`ProfileViewModel`:

```kotlin
suspend fun switchStudent(): Boolean {
    if (_state.value.isSaving) return false
    _state.update { it.copy(isSaving = true, tpError = null, syncError = null) }
    return try {
        repository.saveConfig(
            EngineConfig(tp = "", intake = "", group = "", availableIntakes = emptyList()),
        )
        _state.value = ProfileUiState(isLoading = false)
        true
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (_: Exception) {
        _state.update { it.copy(isSaving = false, syncError = "Couldn't switch student. Try again.") }
        false
    }
}
```

The suspend signature keeps navigation ordering in AppNavigation and a navigation callback out of the ViewModel. The ViewModel does not touch `AuthSession`; `AttendanceViewModel.signOut()` owns that.

`ProfileScreen`: add `onSwitchStudent: () -> Unit` after `onQuickLookup`, and below the "Look up a student" action render `BoardAction(label = "Switch student", onClick = onSwitchStudent)` in the default (secondary) variant. Label it exactly "Switch student". It must not route through Quick lookup, and its copy must not mention previews.

`AppNavigation` Profile route:

```kotlin
val switchScope = rememberCoroutineScope()
// ...
onSwitchStudent = {
    switchScope.launch {
        if (profileViewModel.switchStudent()) {
            attendanceViewModel.signOut()
            navController.navigate(Route.Onboarding) {
                popUpTo(Route.Onboarding) { inclusive = true }
                launchSingleTop = true
            }
        }
    }
},
```

`rememberCoroutineScope`, `profileViewModel` and `attendanceViewModel` are already available in this file. Onboarding renders from the now-cleared state, so the TP field is empty and the old student's tabs are gone.

- [ ] **Step 4: Run the affected tests**

Run: `.gradlew.bat testDebugUnitTest --tests "*ProfileViewModelTest" --tests "*ProfileScreenTest" --tests "*AttendanceViewModelTest"`.
Expected: PASS, including the Task 4 `signOutForgetsThePreviousStudentsSummary` test.

- [ ] **Step 5: Run the whole suite and build**

Run: `cd android; $env:JAVA_HOME='C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot'; .\gradlew.bat testDebugUnitTest assembleDebug`.
Expected: BUILD SUCCESSFUL, every unit test green.

- [ ] **Step 6: Commit**

```bash
git add android/app/src/main/java/com/bdhackers/aputui/profile/ProfileViewModel.kt android/app/src/main/java/com/bdhackers/aputui/profile/ProfileScreen.kt android/app/src/main/java/com/bdhackers/aputui/navigation/AppNavigation.kt android/app/src/test/java/com/bdhackers/aputui/ProfileViewModelTest.kt android/app/src/test/java/com/bdhackers/aputui/ProfileScreenTest.kt
git commit -m "feat(profile): switch student and return to onboarding"
```

---

### Task 8: Device pass and secret check

**Files:** none (verification only; no commit unless a step forces a fix, which then gets its own commit).

- [ ] **Step 1: Install and restore check**

Install the debug build, sign in once, then kill the app (swipe from recents and `adb shell am force-stop com.bdhackers.aputui`) and reopen. Expected: Attendance opens signed in with data and no WebView appears.

- [ ] **Step 2: Failure, View and error copy on device**

With a second student account, force a failure (airplane mode during token exchange) and confirm the notice names the step and an HTTP status or exception class. Then open Profile, tap View on an intake that has no saved group: the timetable loads by intake, and "Group is unknown for this intake." is shown. Enter an already-used OTP and confirm the dialog says "Attendance was already marked for this class."

- [ ] **Step 3: Summary freshness and switch student**

Sign a class with the mock toggle and, while the success dialog is open, confirm the percentage behind it updates without pulling to refresh; the dialog must appear immediately with no spinner tied to the summary. Then open Profile, tap "Switch student", and confirm the app lands on TP onboarding with an empty TP field, no bottom tabs, and Attendance showing signed out. Enter a second TP: the tabs return and Timetable, Exams and Rooms load that student's data. Confirm the first student's TP and group are gone from Profile and the first student's attendance is not shown.

- [ ] **Step 4: Dialog at large text**

Set system font scale to 200%, mark a class with the mock sign toggle, and confirm every row and Done are reachable by scrolling and nothing is clipped. Reset the font scale afterwards.

- [ ] **Step 5: No secrets and no release toggle**

Run `adb logcat -d | findstr /i "bearer x-api-key otp"` and expect no credential lines. Confirm `grep -n -B2 "Test sign" android/app/src/main/java/com/bdhackers/aputui/attendance/AttendanceScreen.kt` shows the toggle inside an `if (BuildConfig.DEBUG)` block, with no other flag enabling it. `BuildConfig.DEBUG` is a compile-time constant, so the branch is false in a release build.