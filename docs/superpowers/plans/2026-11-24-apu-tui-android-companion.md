# APU Android Companion Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build a native Kotlin/Jetpack Compose Android app backed by the existing Rust engine while preserving the desktop TUI.

**Architecture:** Extract a UI-neutral `apu-core` library, expose it through a thin UniFFI `cdylib`, and build a Compose app whose repository calls the engine on a bounded background dispatcher. Android uses app-private config/cache paths and shows cached data with explicit freshness state.

**Tech Stack:** Rust 2021, Reqwest, Serde, Chrono, UniFFI 0.32.2/JNA, Kotlin, Jetpack Compose, Material 3, Gradle, Android NDK r28+, GitHub Actions.

**Spec:** `docs/superpowers/specs/2026-11-24-apu-tui-android-app-design.md`

## Global Constraints

- Keep the existing TUI as the desktop/terminal fallback.
- No fees, APCard, balances, payments, or payment-gateway workflows.
- No attendance signing, APKey storage, CAS ticket storage, or authenticated scraping in this plan.
- APU time is fixed at UTC+8.
- Android stores personal data only under `context.noBackupFilesDir` and regenerable data under `context.cacheDir`.
- All portal requests use HTTPS with normal certificate validation.
- No localhost server, LAN binding, cleartext traffic, analytics, or third-party assets.
- `minSdk` is 24, `compileSdk` is 37, and `targetSdk` is 36; phone ABIs are `arm64-v8a` and `armeabi-v7a`.
- Use NDK r28 or newer and verify 16 KB ELF/zipalign alignment.
- The FFI library builds with panic unwinding and catches panics before returning to Kotlin.
- The first installable APK is debug-signed.
- Every subagent inherits the parent session model; no model switching.
- Required checks: `cargo fmt --check`, `cargo test --locked`, `cargo clippy --all-targets --all-features -- -D warnings`, and release builds.

## Review Focus

- A fresh install with no profile must show onboarding instead of an empty or broken Today screen.
- Next class must cross into the following week when the current week has no later class.
- A failed refresh with a valid cache must show stale data and an error, never silently replace it with empty data.
- A UniFFI call must never run on the Android main thread.
- TP numbers, tokens, request URLs, and upstream bodies must never appear in logs or test fixtures.
- Historical intake switching must not silently use an unverified group without warning.

---

### Task 1: Extract the UI-neutral Rust core

**Files:**
- Create: `crates/apu-core/Cargo.toml`
- Create: `crates/apu-core/src/lib.rs`
- Create: `crates/apu-core/src/config.rs`
- Create: `crates/apu-core/src/portal.rs`
- Create: `crates/apu-core/src/campus.rs`
- Create: `crates/apu-core/src/daily.rs`
- Create: `crates/apu-core/src/error.rs`
- Modify: `Cargo.toml`
- Modify: `src/main.rs`

**Interfaces:**
- Consumes: existing `src/config.rs`, `src/portal.rs`, `src/campus.rs`, `src/daily.rs`.
- Produces: `apu_core::{Config, ConfigStore, PortalClient, ClassRow, Exam, ScheduledClass, ProfileData, CampusFetchResult, CampusIndex, RoomAvailability, RoomStatus, BlockFilter, DurationFilter, build_daily_snapshot, parse_exam, ApuClock}`.

- [ ] **Step 1: Add the workspace and an empty core crate**

Add `[workspace] members = ["crates/apu-core"]` to the root manifest and create `apu-core` with the existing non-UI dependencies. Keep the root binary package unchanged for this step.

- [ ] **Step 2: Write the failing injected-path config test**

Add `config_store_loads_from_explicit_path` in `crates/apu-core/src/config.rs`. It creates a temporary directory, writes a config file, calls `ConfigStore::new(path).load()`, and asserts the TP/intake values.

Run: `cargo test -p apu-core config_store_loads_from_explicit_path`
Expected: FAIL because `ConfigStore` does not exist.

- [ ] **Step 3: Move the reusable modules into `apu-core`**

Move the four modules, change their visibility to `pub`, replace `crate::config` paths with `apu_core::config`, and add `ConfigStore` with `load()` and `save()` using an injected path. Keep the existing desktop path construction in the TUI adapter.

- [ ] **Step 4: Make the TUI depend on `apu-core`**

Remove the moved `mod` declarations from `src/main.rs`, import the core types, and construct the desktop `ConfigStore` from the existing home path. Preserve current behavior and tests.

- [ ] **Step 5: Run the full Rust suite**

Run: `cargo fmt --check && cargo test --locked && cargo clippy --all-targets --all-features -- -D warnings`
Expected: all existing 55 tests plus the new config test pass.

- [ ] **Step 6: Commit**

```bash
git add Cargo.toml Cargo.lock src/main.rs crates/apu-core
git commit -m "refactor: extract shared Rust core"
```

### Task 2: Add durable timetable and exam snapshots

**Files:**
- Create: `crates/apu-core/src/cache.rs`
- Modify: `crates/apu-core/src/portal.rs`
- Modify: `crates/apu-core/src/lib.rs`
- Test: `crates/apu-core/src/cache.rs`

**Interfaces:**
- Consumes: `PortalClient`, `ClassRow`, `Exam`, `ConfigStore`.
- Produces:
  - `CacheStore::new(cache_dir: PathBuf)`
  - `TimetableSnapshot { classes, refreshed_at, from_cache, stale, refresh_error }`
  - `ExamSnapshot { exams, refreshed_at, from_cache, stale, refresh_error }`
  - `PortalClient::cached_timetable(&self, cache: &CacheStore, intake, group, week) -> Result<Option<TimetableSnapshot>>`
  - `PortalClient::refresh_timetable(&self, cache: &CacheStore, intake, group, week) -> Result<TimetableSnapshot>`
  - `PortalClient::cached_exams(&self, cache: &CacheStore, intake) -> Result<Option<ExamSnapshot>>`
  - `PortalClient::refresh_exams(&self, cache: &CacheStore, intake) -> Result<ExamSnapshot>`

- [ ] **Step 1: Write failing stale-fallback tests**

Add tests asserting:
  - a successful refresh writes a snapshot and returns `from_cache=false`, `stale=false`;
  - a cache read returns immediately with `from_cache=true` and correct staleness;
  - a failed refresh leaves the valid cached snapshot unchanged and returns an error;
  - a snapshot older than 24 hours is stale even without a refresh failure;
  - a corrupt cache plus a failed refresh returns an error.

Run: `cargo test -p apu-core cache::tests`
Expected: FAIL because snapshot types and methods do not exist.

- [ ] **Step 2: Implement snapshot serialization and safe cache keys**

Use versioned JSON with `fetched_at` and data. Percent-encode identity components for file names. Write through the existing atomic writer.

- [ ] **Step 3: Implement separate cache-read and refresh methods**

Cache reads return immediately with `from_cache=true` and computed staleness. Refresh methods update the cache atomically. A failed refresh returns an error to the caller; the Android repository keeps the already-emitted cached state and attaches the error there.

- [ ] **Step 4: Add cache corruption and missing-snapshot tests**

Verify corrupt JSON is ignored, missing snapshots produce a clear error, and no personal data appears in error text.

- [ ] **Step 5: Run core tests and commit**

Run: `cargo test -p apu-core && cargo clippy -p apu-core --all-targets -- -D warnings`

```bash
git add crates/apu-core
git commit -m "feat: cache timetable and exam snapshots"
```

### Task 3: Add the shared engine and true next-class lookup

**Files:**
- Create: `crates/apu-core/src/engine.rs`
- Modify: `crates/apu-core/src/lib.rs`
- Test: `crates/apu-core/src/engine.rs`

**Interfaces:**
- Consumes: `ConfigStore`, `CacheStore`, `PortalClient`, `build_daily_snapshot`.
- Produces:
  - `EnginePaths { config_path: PathBuf, cache_dir: PathBuf }`
  - `Engine::new(paths: EnginePaths) -> Result<Self>`
  - `Engine::load_config() -> Result<Config>`
  - `Engine::save_config(&Config) -> Result<()>`
  - `Engine::sync_profile(tp: &str) -> Result<ProfileData>`
  - `Engine::cached_timetable(intake, group, week) -> Result<Option<TimetableSnapshot>>`
  - `Engine::refresh_timetable(intake, group, week) -> Result<TimetableSnapshot>`
  - `Engine::cached_exams(intake) -> Result<Option<ExamSnapshot>>`
  - `Engine::refresh_exams(intake) -> Result<ExamSnapshot>`
  - `Engine::next_class(config: &Config, now: DateTime<FixedOffset>) -> Result<Option<ClassEvent>>`

- [ ] **Step 1: Write failing next-class tests**

Add tests for:
  - a later class in the current week;
  - no later class this week but a class next week;
  - no class in either week;
  - APU UTC+8 behavior independent of host timezone.

Use a local mock HTTP server or injected fetch trait; no live APU requests in tests.

Run: `cargo test -p apu-core engine::tests::next_class`
Expected: FAIL because `Engine` does not exist.

- [ ] **Step 2: Implement `Engine` and inject the portal boundary**

Add a narrow fetch trait or test-only constructor so tests can supply synthetic portal responses. Production uses `PortalClient`.

- [ ] **Step 3: Implement adjacent-week next-class lookup**

Load the current week snapshot, find a class ending after `now`, then load the following week only when needed. Return the earliest valid class.

- [ ] **Step 4: Run engine tests and commit**

Run: `cargo test -p apu-core engine::tests`

```bash
git add crates/apu-core
git commit -m "feat: add shared engine and cross-week next class"
```

### Task 4: Add the UniFFI Android bridge

**Files:**
- Create: `crates/apu-ffi/Cargo.toml`
- Create: `crates/apu-ffi/src/lib.rs`
- Create: `crates/apu-ffi/src/apu.udl`
- Create: `scripts/build-android.sh`
- Create: `scripts/build-android.ps1`
- Modify: `Cargo.toml`
- Test: `crates/apu-ffi/src/lib.rs`

**Interfaces:**
- Consumes: `apu_core::Engine`, core domain types.
- Produces:
  - UniFFI object `ApuEngine` with `new(config_dir, cache_dir)`.
  - Methods `load_config`, `save_config`, `sync_profile`, `cached_timetable`, `refresh_timetable`, `cached_exams`, `refresh_exams`, `campus_schedule`, `daily_snapshot`, `room_availabilities`, `next_class`, and `close`.
  - DTO records using strings, booleans, integers, and lists only.
  - `EngineError { code, message }` for stable error mapping.

- [ ] **Step 1: Write the failing FFI round-trip test**

Construct `ApuEngine` with temporary paths, save/load a synthetic config, and assert equality through the public FFI functions.

Run: `cargo test -p apu-ffi`
Expected: FAIL because the crate and scaffolding do not exist.

- [ ] **Step 2: Create the `apu-ffi` cdylib and UDL contract**

Add UniFFI 0.32.2, define records/functions/errors, and map core types without exposing Chrono, Ratatui, channels, or raw HTTP objects. Convert timestamps to RFC3339 strings or epoch seconds. Add a package-specific release profile with `panic = "unwind"` for `apu-ffi`, and catch panics at the FFI boundary.

- [ ] **Step 3: Implement the bridge and error mapping**

Keep every method synchronous. Return stable error codes such as `network`, `parse`, `cache`, `config`, and `unknown`.

- [ ] **Step 4: Add Android build scripts**

`build-android.sh` and `build-android.ps1` must:
  - require NDK r28 or newer;
  - install/check Rust Android targets;
  - run `cargo ndk -t arm64-v8a -t armeabi-v7a build --release` for `apu-ffi`;
  - run `uniffi-bindgen generate --library` for Kotlin;
  - copy `.so` files into `android/app/src/main/jniLibs`;
  - copy generated Kotlin into the configured source set.

- [ ] **Step 5: Verify the bridge and commit**

Run: `cargo fmt --check && cargo test -p apu-ffi && cargo clippy -p apu-ffi --all-targets -- -D warnings`

```bash
git add crates/apu-ffi scripts Cargo.toml Cargo.lock
git commit -m "feat: expose Rust engine through UniFFI"
```

### Task 5: Scaffold the Compose app and profile onboarding

**Files:**
- Create: `android/settings.gradle.kts`
- Create: `android/build.gradle.kts`
- Create: `android/gradle.properties`
- Create: `android/gradle/wrapper/gradle-wrapper.properties`
- Create: `android/app/build.gradle.kts`
- Create: `android/app/src/main/AndroidManifest.xml`
- Create: `android/app/src/main/java/com/bdhackers/aputui/MainActivity.kt`
- Create: `android/app/src/main/java/com/bdhackers/aputui/ui/theme/Theme.kt`
- Create: `android/app/src/main/java/com/bdhackers/aputui/navigation/AppNavigation.kt`
- Create: `android/app/src/main/java/com/bdhackers/aputui/data/ApuRepository.kt`
- Create: `android/app/src/main/java/com/bdhackers/aputui/data/RustApuRepository.kt`
- Create: `android/app/src/test/java/com/bdhackers/aputui/ProfileViewModelTest.kt`
- Create: `android/app/src/androidTest/java/com/bdhackers/aputui/OnboardingScreenTest.kt`

**Interfaces:**
- Consumes: generated UniFFI Kotlin bindings and `apu-ffi` native libraries.
- Produces:
  - `interface ApuRepository`
  - `class RustApuRepository(private val engine: ApuEngine) : ApuRepository`
  - `ProfileViewModel` exposing `StateFlow<ProfileUiState>`
  - Compose destinations `today`, `timetable`, `exams`, `rooms`, `profile`, and `onboarding`.

- [ ] **Step 1: Create the minimum Gradle/Compose project needed to compile tests**

Pin current stable AGP, Kotlin, Compose, Gradle, UniFFI, and JNA versions compatible with JDK 17. Set `minSdk 24`, `compileSdk 37`, `targetSdk 36`, and package `com.bdhackers.aputui`. Add only the Internet permission.

- [ ] **Step 2: Write the failing onboarding UI test**

Assert that a fresh install shows a TP field and primary `Continue` button, and that an empty TP shows validation instead of navigating.

Run: `cd android && ./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.bdhackers.aputui.OnboardingScreenTest`
Expected: FAIL because onboarding is not implemented.

- [ ] **Step 3: Implement repository and ViewModel interfaces**

`RustApuRepository` owns one application-scoped `ApuEngine` constructed with `context.noBackupFilesDir` and `context.cacheDir`, dispatches blocking engine calls on a bounded engine dispatcher, and exposes `close()` for deterministic cleanup. `ProfileViewModel` loads config, exposes loading/error state, and syncs a TP.

- [ ] **Step 4: Implement onboarding and bottom navigation**

Use Material 3, sentence-case labels, 48dp targets, font scaling, and safe-area insets. Show onboarding when no TP is saved.

- [ ] **Step 5: Install on the phone and commit**

Build and install the debug APK over wireless ADB. Verify the app launches and onboarding renders without the keyboard covering the primary action.

```bash
git add android
git commit -m "feat: scaffold Android app and onboarding"
```

### Task 6: Implement offline state and the Today screen

**Files:**
- Create: `android/app/src/main/java/com/bdhackers/aputui/today/TodayViewModel.kt`
- Create: `android/app/src/main/java/com/bdhackers/aputui/today/TodayScreen.kt`
- Create: `android/app/src/test/java/com/bdhackers/aputui/TodayViewModelTest.kt`
- Create: `android/app/src/androidTest/java/com/bdhackers/aputui/TodayScreenTest.kt`
- Modify: `android/app/src/main/java/com/bdhackers/aputui/data/ApuRepository.kt`

**Interfaces:**
- Consumes: `ApuRepository`, core daily snapshot and cache DTOs.
- Produces: `TodayUiState` with `nextClass`, `todayClasses`, `nextExam`, `timetableFreshness`, `examFreshness`, `offline`, `stale`, `loading`, and `error`.

- [ ] **Step 1: Write failing ViewModel tests**

Use a fake repository to assert:
  - cached data is emitted immediately;
  - a failed refresh preserves data and sets stale/error;
  - next class can come from the following week;
  - no classes produces an explicit empty state;
  - all calls occur off the main thread.

Run: `cd android && ./gradlew :app:testDebugUnitTest --tests com.bdhackers.aputui.TodayViewModelTest`
Expected: FAIL because the ViewModel does not exist.

- [ ] **Step 2: Implement `TodayViewModel`**

Load config, request current and adjacent-week snapshots, refresh in the background, and expose one immutable `StateFlow`.

- [ ] **Step 3: Write failing Compose tests**

Assert next class, countdown, room, next exam, stale banner, refresh button, empty state, and error state render with semantic labels.

- [ ] **Step 4: Implement `TodayScreen`**

Use content-sized cards and one accent for the next class. No full-height empty panels, gradients, glow, emoji, or all-caps labels.

- [ ] **Step 5: Run tests, verify on device, and commit**

Run unit and instrumentation tests, then verify Today at default font size and increased font scale on the SM-A346E.

```bash
git add android/app/src
git commit -m "feat: add Android Today screen and offline state"
```

### Task 7: Implement Timetable and Exams screens

**Files:**
- Create: `android/app/src/main/java/com/bdhackers/aputui/schedule/TimetableViewModel.kt`
- Create: `android/app/src/main/java/com/bdhackers/aputui/schedule/TimetableScreen.kt`
- Create: `android/app/src/main/java/com/bdhackers/aputui/exams/ExamsViewModel.kt`
- Create: `android/app/src/main/java/com/bdhackers/aputui/exams/ExamsScreen.kt`
- Create: Android unit and instrumentation tests for both screens.

**Interfaces:**
- Consumes: `ApuRepository.cached_timetable`, `refresh_timetable`, `cached_exams`, and `refresh_exams`.
- Produces: `TimetableUiState` and `ExamsUiState` with loading/error/stale/data states.

- [ ] **Step 1: Write failing ViewModel tests**

Cover week navigation, day filter, cache reuse, refresh failure, unknown exam dates, and upcoming/past separation.

- [ ] **Step 2: Implement both ViewModels**

Keep selection and filters in ViewModel state. Repository calls remain on the bounded engine dispatcher, with CPU-heavy work on `Dispatchers.Default`.

- [ ] **Step 3: Write failing Compose tests**

Assert phone-sized cards, detail text, day filter, upcoming/past labels, and unknown-date messaging.

- [ ] **Step 4: Implement both screens**

Use full-width cards and detail sections. Do not reproduce seven-column terminal tables.

- [ ] **Step 5: Verify on device and commit**

Run tests and inspect both screens at narrow width and increased font scale.

```bash
git add android/app/src
git commit -m "feat: add Android timetable and exams"
```

### Task 8: Implement Rooms and Profile screens

**Files:**
- Create: `android/app/src/main/java/com/bdhackers/aputui/rooms/RoomsViewModel.kt`
- Create: `android/app/src/main/java/com/bdhackers/aputui/rooms/RoomsScreen.kt`
- Create: `android/app/src/main/java/com/bdhackers/aputui/profile/ProfileScreen.kt`
- Create: Android unit and instrumentation tests for rooms, intake switching, and quick lookup.

**Interfaces:**
- Consumes: `ApuRepository.campus_schedule`, `room_availabilities`, `load_config`, `save_config`, `sync_profile`, and `lookup`.
- Produces: room list/detail state and profile/intake state.

- [ ] **Step 1: Write failing ViewModel tests**

Cover filters, Unknown occupancy, selected-room detail, intake switching, quick lookup isolation, and return-to-profile.

- [ ] **Step 2: Implement ViewModels**

Keep the active lookup identity separate from saved config. Show a warning when historical intake group behavior is unverified.

- [ ] **Step 3: Write failing Compose tests**

Assert filter controls, free/occupied/unknown labels, room timeline, intake list, and return action.

- [ ] **Step 4: Implement both screens**

Use full-width lists, detail views, and 48dp controls. Unknown occupancy must never read as free.

- [ ] **Step 5: Verify on device and commit**

Run tests and exercise every filter and profile transition on the SM-A346E.

```bash
git add android/app/src
git commit -m "feat: add Android rooms and profile"
```

### Task 9: Build APKs in GitHub Actions and verify the release

**Files:**
- Modify: `.github/workflows/release.yml`
- Modify: `README.md`
- Create: `android/app/src/main/res/mipmap-*/ic_launcher.png`
- Create: `android/app/src/main/res/values/strings.xml`

**Interfaces:**
- Consumes: Rust workspace, UniFFI bridge scripts, Gradle wrapper.
- Produces: `apu-tui-android-debug.apk`, optional `apu-tui-android-release-unsigned.apk`, and release checksum entries.

- [ ] **Step 1: Add the Android APK matrix job**

Extend the existing release workflow with a job that sets up JDK 17, Android SDK 37, NDK r28 or newer, Rust targets, cargo-ndk, and uniffi-bindgen; runs the Android build script; then runs `cd android && ./gradlew :app:assembleDebug`.

- [ ] **Step 2: Package and upload the APK**

Rename the debug APK to `apu-tui-android-debug.apk`, verify its signature and 16 KB alignment with `zipalign -c -P 16 -v 4`, and upload it with the existing `apu-tui-*` artifact pattern. Keep the existing desktop and Termux executable jobs.

- [ ] **Step 3: Update release documentation**

Document Android installation, app-private storage, debug signing, and the future production-signing requirement.

- [ ] **Step 4: Push a test tag and inspect the workflow**

Use a new version tag, watch the run, and fix any NDK, UniFFI, Gradle, or packaging failure until all jobs pass.

- [ ] **Step 5: Install the release APK on the phone**

Download the artifact with authenticated `gh`, install it over wireless ADB, and complete a smoke test of onboarding, Today, Timetable, Exams, Rooms, and Profile.

- [ ] **Step 6: Run final verification and commit**

Run all Rust checks, Gradle unit tests, instrumentation tests, and `git diff --check`. Commit any release fixes.

```bash
git add .github/workflows/release.yml README.md android/app/src/main/res
git commit -m "ci: publish Android APK releases"
```

## Completion Criteria

- The TUI still builds and all Rust tests pass.
- The Android app launches on the SM-A346E without Termux or a soft keyboard.
- A fresh user can enter a TP and reach Today.
- Today shows the true next class, including next-week fallback.
- Cached data survives a failed refresh and is clearly marked stale.
- All five primary screens work with font scaling and 48dp touch targets.
- No fees, APCard, credentials, tokens, or personal data are stored or logged.
- GitHub Actions publishes an installable debug-signed APK alongside desktop binaries.
- Attendance remains a separately approved future increment.
