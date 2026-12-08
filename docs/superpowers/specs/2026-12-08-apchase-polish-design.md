# APChase polish: trusted attendance for other students (2026-12-08)

## Intent
APChase works for the owner's account, but three things stop it being usable by other students: sign-in is lost when the app closes, the Profile View button shows a label instead of real data, and the sign result prints raw server strings. The app should read like a product, not a debug tool.

## Goals
- Stay signed in across app restarts, with the token stored only in Keystore-backed encrypted storage.
- Show a specific, safe reason when sign-in fails, for any student account.
- Make View open a real timetable and exam lookup for that intake.
- Give a normal way to switch student without going through Quick lookup.
- Render sign results in plain language: subject, date, time, class type.
- Translate known server errors into guidance a student can act on.
- Keep public tabs usable signed out; keep sign independent of summary.
- After a successful sign, refresh the attendance summary so the new percentage appears without a manual refresh.

## Non-goals
- No fees, APCard, payments, location changes, iConsult or attendance coercion.
- No QR scanner.
- No real sign attempt during development; mock sign only on device.

## Anti-goals
- Never log or display a Bearer token, API key, OTP or the auth code.
- Never print raw GraphQL strings, underscored classcodes or ISO timestamps as the user-facing result.

## Constraints
- Kotlin/Jetpack Compose, Android minSdk 24, existing Rust engine and UniFFI bindings unchanged.
- Existing Board palette and BoardAction component system.
- APU time is UTC+8.
- Session state is per-app, cleared on Sign out.

## Approaches
1. Harden what exists (chosen). Keep the current navigation, ViewModels and screens. Fix the five defects in place. Six files touched, low regression risk, fastest path to a professional result.
2. Rebuild attendance around one class card. Cleaner visually, but a large rewrite of a working flow with more regression risk.
3. No storage, silent SSO on launch. Honours the old no-persistence rule, but adds a WebView round trip at startup and fails offline.

The human partner chose 1 and approved Keystore-backed session storage, relaxing the earlier no-persistence rule.

## Decisions
- Session: AuthSession is backed by EncryptedSharedPreferences with a master key in Android Keystore. Token, API key and user id are restored on app start and wiped on Sign out. Nothing is logged.
- Auth diagnostics: the auth route reports which step failed (token exchange, API key, page load) with a safe exception class or HTTP status, never a response body or code. Host validation on the redirect stays.
- Profile View: opens the existing Quick Lookup screen with that intake code and loads its timetable and exams. The fake preview that copies the saved group onto another intake is removed.
- Switching student: Profile gets a 'Switch student' action that clears the saved TP, intake and group and the auth session, then returns to onboarding so a new TP can be entered. Today, Timetable, Exams and Rooms then use the new student. The human partner chose to clear everything: saved TP, intake, group and the auth session in one action.
- Summary freshness: a successful sign invalidates the cached summary and triggers a refresh; the sign action itself still never waits on the summary.
- Sign result: parse INTAKE___MODULE___DATE into a module label, prefer the subject name from the attendance summary when available, format the date as 7 Dec 2026, and show time in 24-hour form. Record exist becomes 'Attendance was already marked for this class.' Invalid OTP asks for a fresh code.
- Typography and colour: Board body 15sp, labels 12sp, codes in mono only where a code is genuinely the content. Hairline rules stay visible in both themes. No decorative icons or emoji.
- Test sign: the debug toggle stays labelled as a test control and is absent from release builds.

## Left to the builder
- Write the implementation plan with DeepSeek V4.1 Flash 1017 (opencode-go/deepseek-v4.1-flash).
- Implement with the same model.
- Device verification and code review with hy4 flash (opencode-go/hy4-flash).
