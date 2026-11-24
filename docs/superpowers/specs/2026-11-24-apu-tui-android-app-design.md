# APU Android Companion Design

Date: 2026-11-24  
Status: Proposed for approval  
Scope: Native Android app backed by a shared Rust engine; existing TUI remains

## Intent and why

Make `apu-tui` genuinely usable on a phone without Termux, pinch zoom, or the soft keyboard consuming the screen. Android becomes the primary phone interface. The existing Rust TUI remains the desktop and terminal fallback.

The phone UI should answer the daily questions quickly: what class is next, where is it, what exam is coming, and which rooms are free now.

## Goals

- Build a native Kotlin/Jetpack Compose Android app.
- Share timetable, exam, profile, classroom, cache, and daily-snapshot logic with the TUI through a UI-neutral Rust core.
- Use direct in-process native calls, not a localhost HTTP server.
- Show cached data immediately and refresh in the background.
- Make loading, empty, error, offline, and stale states explicit.
- Treat “next class” as the true next class, including the following week when necessary.
- Keep all personal data in app-private storage.
- Build installable APK assets through GitHub Actions.
- Preserve the existing TUI and its release binaries.
- Plan a later attendance increment covering both reliable sign-in and attendance overview, subject to a separate security design and approval.

## Non-goals and anti-goals

- No removal or rewrite of the TUI.
- No fees, APCard, balances, payments, or payment-gateway workflows.
- No attendance-signing automation in the first increment. A later attendance increment requires a separate authentication, privacy, and abuse-prevention design.
- No APKey password or CAS ticket storage in the first increment.
- No authenticated scraping of results or attendance until an official, stable integration path is verified.
- No backend service, account system, analytics, or third-party fonts/assets.
- No Google Play release in the first increment.
- No claim that a terminal UI can provide native touch targets or independent text sizing.

## Constraints

- Existing code is Rust 2021 with Ratatui 0.30.2, Crossterm 0.29, blocking Reqwest 0.12, Serde, Chrono, and flate2.
- Current reusable modules are `src/config.rs`, `src/portal.rs`, `src/campus.rs`, and `src/daily.rs`.
- `src/main.rs` currently owns both engine state and Ratatui selection/input state.
- APU schedules use Malaysia time, UTC+8, regardless of the device timezone.
- Development machine has Android SDK 35/36, NDK 27, JDK 17/21, and ADB. The APK build will use NDK r28 or newer for 16 KB page alignment.
- Test phone is a Samsung SM-A346E on Android 15 with `arm64-v8a` and `armeabi-v7a`.
- The GitHub repository is private, so release links require authentication.

## Approaches considered

### 1. Native Compose app plus Rust engine through UniFFI, selected

The Android app is Kotlin/Jetpack Compose. A small Rust `cdylib` exposes typed functions and records through UniFFI. Kotlin coroutines call the engine on `Dispatchers.IO`.

Advantages: native touch and text behavior, one shared engine, no HTTP attack surface, typed bindings, direct access to app-private paths.

Costs: Cargo workspace extraction, UniFFI/Gradle integration, NDK packaging, and a second UI test suite.

### 2. Handwritten JNI bridge

Kotlin calls manually written JNI functions in a Rust `cdylib`.

Advantages: maximum control and no binding generator.

Costs: manual string/record/error marshaling, more unsafe surface, and duplicated API definitions. Rejected because UniFFI covers the required boundary with less boilerplate.

### 3. Local web UI or WebView wrapper

The Rust binary serves responsive HTML on loopback, optionally wrapped in a WebView.

Advantages: faster responsive UI and easy desktop reuse.

Costs: another local network surface, cleartext/host/origin handling, process lifecycle questions, and a less native feel. Rejected as the primary phone UI.

### 4. Compact Ratatui mode

Redesign the TUI for 56-column phones using short navigation, stacked cards, and list/detail views.

Advantages: quickest improvement and no new UI stack.

Costs: still constrained by character cells, Termux, and the soft keyboard. It cannot solve physical text size or touch ergonomics. Rejected as the primary phone direction; the desktop TUI remains.

## Architecture

### Cargo workspace

Keep the existing root binary package and add workspace members:

- `crates/apu-core`: UI-neutral Rust library.
- `crates/apu-ffi`: thin UniFFI `cdylib` depending on `apu-core`.

The root `apu-tui` package depends on `apu-core` and keeps Ratatui/Crossterm only in the binary.

### Rust core

`apu-core` owns:

- Domain types for profile, classes, exams, rooms, freshness, and daily snapshots.
- Portal transport, parsing, retries, and TLS verification.
- Atomic config and cache persistence.
- App-private path injection instead of assuming a home directory.
- Daily snapshot calculation in APU UTC+8.
- Campus schedule indexing and room availability.
- Stable error values that can be shown to users without leaking upstream response bodies.

The first API remains synchronous. Blocking network and disk calls run on a bounded Android engine dispatcher, never the main thread. CPU-heavy parsing and indexing run on `Dispatchers.Default`. A Tokio runtime is not introduced unless profiling shows it is needed.

Proposed engine interface:

- `Engine::new(paths)`
- `load_config()` / `save_config(config)`
- `sync_profile(tp)`
- `timetable(intake, group, week)`
- `exams(intake)`
- `campus_schedule(force_refresh)`
- `daily_snapshot(classes, exams, week, now, freshness)`
- `room_availabilities(day, now_minute, block, duration, query)`
- `lookup(query)`

The core does not own global mutable singleton state. Each operation receives the identity and paths it needs.

### UniFFI bridge

`apu-ffi` exposes a narrow versioned interface:

- Records for config, profile, class, exam, room, freshness, and daily snapshot.
- Functions for the engine operations above.
- Errors as stable Kotlin exception types or error records.
- An application-scoped engine object with explicit `close()` for deterministic native cleanup.
- No Ratatui types, channels, UI selection state, or raw HTTP responses.

UniFFI 0.32.2 generates Kotlin bindings backed by its JNA AAR during the Gradle build. Pin UniFFI, JNA, and coroutine versions together. The NDK-built `.so` files are placed in `jniLibs` for `arm64-v8a` and `armeabi-v7a`.

### Android app

- Package proposal: `com.bdhackers.aputui`.
- One Activity with Jetpack Compose and Material 3.
- `ViewModel` plus `StateFlow` for screen state.
- Repository layer calls UniFFI on a bounded engine dispatcher, with CPU-heavy work on `Dispatchers.Default`.
- One application-scoped engine instance, closed deterministically when no longer needed.
- Bottom navigation with five destinations: Today, Timetable, Exams, Rooms, Profile.
- Pull-to-refresh and explicit last-updated labels.
- Cached data remains visible while a refresh fails.

### Screens

**Today**

- Next class with countdown, module, room, and lecturer.
- Today's remaining classes.
- Next exam with date, time, and venue.
- Freshness/offline/stale banner.
- One primary refresh action.
- If the loaded week has no later class, fetch and cache the following week before declaring that no class is upcoming.

**Timetable**

- Week navigation and day filter.
- Phone-sized class cards, not seven-column tables.
- Detail view for module, lecturer, location, and room.

**Exams**

- Upcoming and past sections.
- Exam cards with status, date, time, subject, venue, and result date.
- Unknown dates shown honestly.

**Rooms**

- Day, block, duration, and search filters.
- Full-width room list.
- Room detail with occupied/free intervals and Unknown occupancy warnings.

**Profile**

- First-run TP entry and profile sync; no import from the desktop TUI config in the first increment.
- TP and active intake.
- Intake history and switching.
- Quick lookup without overwriting the saved profile.
- Clear return-to-profile action.
- Reuse the profile's current group for historical intakes until a verified per-intake group source exists; show an explicit warning when historical timetable behavior is uncertain.

## UI direction

- **Product:** a daily APU student companion for classes, exams, and free rooms.
- **Character:** calm, exact, quick.
- **World:** a campus departure board and wayfinding display.
- **Moments:** the next-class countdown and the room code.
- **Signature:** a compact time block paired with a room code, reused across screens.

Design rules:

- Neutral surfaces with one accent for the current or next item.
- No gradients, glow, decorative emoji, all-caps section labels, or equal stat-card rows.
- Content-sized cards; no full-height empty panels.
- Sentence-case labels and plain status text.
- Minimum 48dp touch targets.
- Support font scaling, semantic labels, keyboard focus, and non-color status cues.
- Preserve system bars and safe-area insets.

## Storage and privacy

- Android passes `context.noBackupFilesDir` and `context.cacheDir` into the engine.
- Config and personal schedule snapshots stay in app-private storage excluded from cloud backup.
- The regenerable campus dataset stays in `cacheDir`.
- No credentials, tokens, personal data, or upstream bodies in logs.
- All portal requests remain HTTPS with normal certificate validation.
- No cleartext traffic, LAN binding, CORS, or localhost server.
- No analytics or crash-reporting SDK in the first increment.
- Diagnostics use synthetic fixtures.

## Offline behavior

- Persist timetable and exam snapshots with refresh timestamps.
- Serve the last good snapshot immediately.
- Refresh in the background and replace data only on success.
- Preserve the previous snapshot on failure and show a stale banner.
- Mark timetable and exam snapshots stale after 24 hours, after a failed refresh, or when the requested week/intake has no cached snapshot.
- Treat the campus snapshot as valid only for its cached week; a new week requires a new fetch.
- A successful refresh resets the local age even if upstream data is unchanged; source freshness is shown separately when known.
- Keep the existing campus week cache and ETag/Last-Modified metadata.
- Cache corruption produces an explicit recoverable error, not silent empty data.

## Build and release

- Gradle wrapper, AGP, and Kotlin versions pinned in the repository.
- `minSdk 24`, `compileSdk 37`, and `targetSdk 36` after compatibility checks.
- Use NDK r28 or newer and verify 16 KB ELF alignment plus `zipalign -c -P 16 -v 4`.
- Build the FFI library with panic unwinding and catch panics before crossing the FFI boundary; the desktop binary may keep `panic = "abort"`.
- GitHub Actions builds the Rust libraries with `cargo-ndk`, generates UniFFI bindings, and builds installable debug-signed APKs plus release-unsigned APKs.
- The first installable Android release asset is debug-signed. A production-signed APK is added only after the user provides a keystore stored as GitHub Actions secrets.
- Release APKs are attached to GitHub Releases alongside desktop binaries.
- No Google Play artifact is produced initially.

## Testing

- Preserve all 55 existing Rust tests.
- Add core tests for injected Android paths, offline fallback, cache corruption, and stable errors.
- Add UniFFI contract tests for record serialization and error mapping.
- Add Kotlin repository/ViewModel tests with a fake engine.
- Add Compose UI tests for loading, empty, error, stale, and populated states.
- Test font scaling, 48dp targets, and TalkBack labels.
- Install the debug APK on the SM-A346E and verify every screen over wireless ADB.
- Run `cargo fmt --check`, `cargo test --locked`, strict Clippy, and release builds in CI.

## Delivery stages

1. **Core extraction:** create the workspace and `apu-core`, move reusable modules, inject paths, and keep TUI behavior green.
2. **Native bridge:** add `apu-ffi`, UniFFI bindings, and a minimal Compose app with first-run TP entry and profile sync on device.
3. **Today and offline:** implement cached snapshots, freshness/error state, and the Today screen.
4. **Timetable and exams:** add phone-sized lists and detail screens.
5. **Rooms and profile:** add filters, room detail, intake switching, and quick lookup.
6. **Release engineering:** build installable debug-signed APKs in GitHub Actions, validate on device, and publish release assets.
7. **Future attendance:** after a separate approved security design, add attendance overview and reliable QR/OTP sign-in recovery.

Each stage lands with tests and a device-verifiable result.

## Risks and mitigations

- **UniFFI/Gradle integration:** prove the bridge with a minimal on-device call before building all screens.
- **NDK build variability:** pin NDK and Rust targets; build in CI and locally.
- **Blocking network calls:** keep them off the Android main thread and bound concurrency.
- **Endpoint drift:** retain strict parsing, visible errors, and last-good cache fallback.
- **Personal-data exposure:** app-private paths, no logs, no browser cache, no LAN surface.
- **APK signing:** the first installable asset is debug-signed. A production keystore and upgrade-signature plan are required before a production release.
- **Future attendance authentication:** sign-in and attendance data are security-sensitive. Require an official or explicitly authorized integration, short-lived credentials, no password persistence, clear consent, and a separate abuse-prevention review.

## Calls left to the builder

- Exact app display name, package name, and launcher icon.
- Exact pinned AGP, Kotlin, Compose, and UniFFI versions after the first build.
- Whether to include `x86_64` for emulator support in addition to phone ABIs.
- Final accent color within the neutral Material 3 theme.

## References

- UniFFI Kotlin Gradle integration: https://github.com/mozilla/uniffi-rs/blob/v0.32.2/docs/manual/src/kotlin/gradle.md
- UniFFI async and record support: https://github.com/mozilla/uniffi-rs/blob/v0.32.2/docs/manual/src/udl/functions.md
- Android NDK and JNI overview: https://developer.android.com/ndk/guides
- Jetpack Compose navigation bar: https://developer.android.com/develop/ui/compose/designsystems/material3
- Compose state hoisting and StateFlow: https://developer.android.com/develop/ui/compose/state-hoisting
- Android touch-target guidance: https://developer.android.com/guide/topics/ui/accessibility/apps#touch-target
- Android app-specific storage and backup: https://developer.android.com/training/data-storage/app-specific
- Android 16 KB page sizes: https://developer.android.com/guide/practices/page-sizes
- UniFFI Kotlin lifetimes: https://github.com/mozilla/uniffi-rs/blob/v0.32.2/docs/manual/src/kotlin/lifetimes.md

## Approval gate

No product code is changed until this design is approved. After approval, the next step is the implementation plan.
