# Snapshot reads (`snapshot-read` feature)

Optional client read path for the immutable per-(intake, group, week)
timetable snapshot objects published by the `apu-snapshot` producer crate
to a public object-storage bucket. All of this code lives in
`src/snapshot.rs` (plus a small hook in `PortalClient::timetable`)
behind the cargo feature `snapshot-read`. **The feature is default OFF**:
stock builds without it (including the stock Android build of apu-core)
contain none of this code and behave exactly as before. The one opt-in
Android enable path is debug-only and needs both layers described under
"Android plumbing" below (native `-SnapshotRead` build + the Kotlin
`BuildConfig.DEBUG` gate); release/stock builds remain OFF.

## Enabling

| Switch | Effect |
|---|---|
| `--features snapshot-read` (or `default-features` off + explicit feature) | Compiles the reader in. |
| `PortalClient::with_snapshot_base_url(BASE)` / `PortalClient::new_with_snapshot_base_url(BASE)` | Explicit bucket base URL; always wins over the env var. |
| Env var `APU_SNAPSHOT_BASE_URL` | Read **once** at `PortalClient::new()` construction. Absent or empty = disabled. Note: the crate-internal test seam `with_endpoints` does not read the env var (it starts disabled; tests opt in explicitly). |
| Env var `APU_SNAPSHOT_TIMEOUT_MS` | Snapshot whole-request timeout in ms (see Latency bound). Read once at `PortalClient::new()`; absent = 1500. Builder `with_snapshot_timeout_ms` wins. |
| Env var `APU_SNAPSHOT_BREAKER_SECONDS` | Circuit-breaker TTL in seconds. Read once at `PortalClient::new()`; absent = 300. Builder `with_snapshot_breaker_seconds` wins. |
| `PortalClient::with_snapshot_timeout_ms(MS)` / `with_snapshot_breaker_seconds(S)` | Explicit timeout / breaker TTL; always win over the env vars. Zero on a builder resolves to the default (1500ms / 300s). |

Example base (the live bucket):

```
https://objectstorage.ap-singapore-1.oraclecloud.com/n/ax9oxhda7yii/b/apchase-snapshots/o
```

## Kill switches (any one disables snapshot reads)

1. Build without the `snapshot-read` feature (the default). On Android
   this is the stock `scripts/build-android.ps1` build (no `-SnapshotRead`):
   the reader is not compiled in and the native side ignores any base URL.
2. Do not set `APU_SNAPSHOT_BASE_URL` and do not pass an explicit base.
3. Pass an empty base via `with_snapshot_base_url("")`.
4. Android release build: `BuildConfig.DEBUG` is false, so Kotlin passes
   a null snapshot base URL even if the native library was built with
   `-SnapshotRead` (see "Android plumbing").

With any kill switch active, `PortalClient::timetable` is the original
timetable-print fetch, byte for byte, and no decision line is emitted.

## Request flow

For `timetable(intake, group, week)` with snapshot enabled, the week
parameter (`YYYY-MM-DD`) is parsed and normalised to its Monday, then:

1. `GET {BASE}/pointers/{intake_slug}/{group_slug}/latest.json`
   (in-memory cache per (intake, group), TTL 180s; after TTL, revalidated
   with `If-None-Match` — 304 reuses the cached pointer and refreshes the
   instant, 200 replaces it).
2. `GET {BASE}/slices/{intake_slug}/{group_slug}/{week_start}/{hash}.json`
   using the **pointer's** `week_start` and `hash` (never a
   client-constructed hash). Slice bytes are disk-cached by hash at
   `snapshots/{hash}.json` under the cache dir (default
   `dirs::cache_dir()/apu-tui`, overridable via
   `with_snapshot_cache_dir`); cached bytes are re-verified
   (`sha256(bytes) == hash`) before use.
3. The HTTP layer uses the snapshot path's OWN blocking reqwest client
   (whole-request timeout, single attempt — see below). It never reuses
   the portal client or `get_with_retry`: the live timetable-print path
   keeps its client and retry policy byte-for-byte unchanged, and only
   snapshot GETs are bounded this way.

## Latency bound + circuit breaker

Snapshot GETs (pointer and slice) each get one attempt on a dedicated
reqwest blocking client whose timeout is the resolved snapshot timeout
(whole-request: connect + read + body). There is no retry loop. With the
default 1500ms timeout an unroutable or refusing snapshot host adds at
most ~1.5s before the live path runs (measured in tests: refused and
TEST-NET blackhole bases both return live rows in ~1.52s wall).

Config resolution is builder > env > default, read once at
`PortalClient::new()` construction:

| Variable / builder | Default | Invalid handling |
|---|---|---|
| `APU_SNAPSHOT_TIMEOUT_MS` / `with_snapshot_timeout_ms` | 1500 (ms) | Unparseable, overflow, or zero -> default + one-time `eprintln` warning (env only; builders silently use the default for zero). Negatives fail the u64 parse. |
| `APU_SNAPSHOT_BREAKER_SECONDS` / `with_snapshot_breaker_seconds` | 300 (s) | Same rules in seconds. |

Every snapshot attempt is classified, and the classification drives a
per-base-URL circuit breaker (`Mutex<HashMap<String, BreakerState>>` on
`PortalClient`, keyed by the normalised base URL):

| Outcome | Cases | Breaker effect |
|---|---|---|
| Success | Validated classes returned (all R1-R7 hold) | Closes (entry removed) |
| Miss | Pointer 404, slice 404, pointer week not covering the requested Monday (R3) | Untouched |
| Trip | Transport errors (timeout, connect, DNS, TLS, body-read, oversized); HTTP 401/403/429/5xx and any other non-404 status; malformed pointer/slice JSON; schema/identity/hash-shape failures (R1/R2); hash mismatch (R4); slice validation failures (R5/R6) | Opens with a fresh instant |

401/403/429 trip because the bucket is meant to be public-read: those
mean server misconfiguration, not a missing snapshot. 404 is the only
miss status (plus the R3 week-not-covering case on a 200 pointer).

While the breaker is open and within its TTL, snapshot reads are skipped
entirely — zero snapshot HTTP attempts — and the live path runs directly.
After the TTL the next read is a single trial (no separate half-open
state): success closes the breaker, a trip reopens it with a fresh
instant, a miss leaves the expired state so the next read also trials.
An unparseable requested week and a disabled/absent base URL never
record against the breaker. The breaker logic is pure functions with
injectable `Instant`s (`breaker_should_skip` / `breaker_record_failure`
/ `breaker_record_success` in `src/snapshot.rs`), so tests use fake
instants without sleeping.

Slugs mirror the producer exactly (algorithm copied — see the note in
`src/snapshot.rs`; apu-core deliberately does not depend on the producer
crate): `intake_slug = escape(intake) + "-" + sha256(intake)[..12]` with
`escape` mapping `_` to `__` first, then any char outside
`[A-Za-z0-9._-]` to `_`; `group_slug = escape(group)`.

## Client contract (acceptance rules)

Snapshot data is used **only** when every rule holds, otherwise the
call silently falls back to the live timetable-print path:

- **R1** pointer `schema_version == 1`.
- **R2** pointer `intake`/`group` exactly equal the requested pair.
- **R3** pointer week covers the requested Monday:
  `week_start <= requested_monday <= week_end`.
- **R4** `sha256(slice_bytes) == pointer.hash` (64 lowercase hex,
  exact compare).
- **R5** slice `schema_version == 1`, slice week fields equal the
  pointer week fields, and every row `date` parses strictly
  (`YYYY-MM-DD`) and lies within `[week_start, week_end]`.
- **R6** slice `intake`/`group` exactly equal the requested pair.
- **R7** size bounds: pointer body non-empty and <= 64 KiB, slice body
  non-empty and <= 512 KiB; HTTP status must be 200 (304 handled only
  for pointer revalidation).

Row mapping to `ClassRow` matches the timetable-print HTML parser
exactly: `date` = `"%a, %d-%b-%Y"` (e.g. `Mon, 07-Dec-2026`),
`time` = `"{start} - {end}"`, `room`, `loc = location`,
`module = modid`, `lecturer = lecturer_name`, `weekday` = 3-letter
English abbreviation (`Mon`..`Sun`).

## Caching

- **Pointer**: memory-only, per (intake, group), TTL 180s, ETag stored
  for revalidation. Never written to disk.
- **Slice**: raw bytes on disk at `snapshots/{hash}.json` (written via
  the existing atomic write), keyed by content hash, retained
  indefinitely alongside the week timetable cache; revalidated by hash
  on every read. A cache-write failure never fails the read.

Above `PortalClient::timetable` nothing changes: snapshot classes flow
through the same timetable snapshot-cache write as live classes, and
attendance/auth/shuttle/exams paths are untouched. apu-core public API
additions are the feature-gated builders `new_with_snapshot_base_url`,
`with_snapshot_base_url`, `with_snapshot_cache_dir`,
`with_snapshot_timeout_ms`, `with_snapshot_breaker_seconds`.

## Decision logging (one line per enabled attempt)

Every enabled `timetable()` snapshot attempt emits exactly one decision
line through `log_snapshot_decision` in `src/snapshot.rs`. On Android the
line is a direct `__android_log_print` call (priority INFO = 4, tag
`APChaseSnapshot`, format `"%s"`) with no extra dependency; on every
other target it is an `eprintln!` (desktop runs, tests). Disabled,
no-base, and unparseable-week attempts emit nothing. A breaker-open skip
also emits its line (`reason=breaker-open`) even though it makes zero
snapshot HTTP attempts — that skip is a decision worth evidencing.
Lines never contain URLs or bodies; the hit line carries only the first
12 hex characters of the pointer hash.

```
snapshot hit: intake=<intake> group=<group> week=<week_start> hash=<first12ofhash> rows=<n>
snapshot fallback: reason=<reason> intake=<intake> group=<group> week=<requested monday>
```

On a hit, `week` is the validated pointer's `week_start`; on a fallback
it is the requested week's Monday (`YYYY-MM-DD`). On the device, filter
logcat by the tag, e.g. `adb logcat -s APChaseSnapshot`.

Fallback reason vocabulary (pinned; `SnapshotFallbackReason` in
`src/snapshot.rs`). The first four rows are breaker *Miss* cases, the
rest are *Trip* cases, except `breaker-open`, which is the portal-side
skip before any fetch:

| Reason | Class | Meaning |
|---|---|---|
| `breaker-open` | portal skip | Breaker open within its TTL; snapshot HTTP skipped entirely, live path runs. |
| `pointer-404` | Miss | Pointer GET returned 404. |
| `slice-404` | Miss | Slice GET returned 404. |
| `week-not-covered` | Miss | Pointer is identity-valid but its week does not cover the requested Monday (R3). |
| `hash-mismatch` | Trip | Slice bytes (within size bounds) do not hash to the pointer hash (R4). |
| `pointer-invalid` | Trip | Pointer empty/oversized/malformed, or R1/R2/R7 failure (schema, intake/group, hash shape, week parse), or 304 with no cached pointer. |
| `slice-invalid` | Trip | Slice empty/oversized/malformed, or R5/R6/R7 validation failure (schema, identity, week fields, row dates). |
| `transport` | Trip | Non-timeout transport failure on pointer or slice GET (connect, DNS, TLS, oversized Content-Length, body read, or no snapshot client built). |
| `timeout` | Trip | Whole-request timeout (`is_timeout`) on pointer or slice GET. |
| `http-<status>` | Trip | Any other non-404 HTTP status on pointer or slice GET, e.g. `http-503`, `http-401`. (404 never uses this form; it is split into `pointer-404`/`slice-404` above.) |

## Android plumbing (feature stays OFF by default)

The `snapshot-read` feature remains default OFF in Android builds; the
normal `scripts/build-android.ps1` build (bindgen host lib + `cargo ndk`)
passes no `--features` and is unchanged. A feature-on Android build is
produced only by the opt-in switch (default remains off, the script
stays backward compatible):

```
pwsh ./scripts/build-android.ps1 -SnapshotRead
```

or the manual equivalent `cargo ndk -t arm64-v8a -t armeabi-v7a -o <jniLibs> build --locked --profile android-release -p apu-ffi --features snapshot-read`.

The UniFFI surface for snapshot config is unconditional (present in
feature-off builds too, so generated Kotlin never changes with the
feature):

- `ApuEngine` constructor gains `snapshot_base_url: String?` and
  `snapshot_cache_dir: String?` params (in addition to config/cache dir).
- `EngineConfig.snapshot_base_url` / `snapshot_cache_dir` (`String?`,
  default null) round-trip through apu-core `Config` (serde-defaulted,
  omitted from JSON when null) via `save_config`/`load_config`.

Precedence at engine construction: FFI constructor params >
persisted `EngineConfig` fields > `PortalClient::new()` env resolution.
Engine construction (`Engine::new(EnginePaths)` in apu-core) forwards the
resolved values into `PortalClient` only when the `snapshot-read`
feature is compiled in; feature-off builds accept and ignore them.
Snapshot reads are enabled iff a base URL is present AND the feature is
compiled in. `EnginePaths` carries `snapshot_base_url: Option<String>`
and `snapshot_cache_dir: Option<PathBuf>` (additive; `EnginePaths::new`
defaults both to disabled).

Kotlin wiring is the debug-only enable path, with no UI, settings, or
env plumbing: `RustApuRepository.create` declares
`private const val SNAPSHOT_BASE_URL` (the live bucket base,
`https://objectstorage.ap-singapore-1.oraclecloud.com/n/ax9oxhda7yii/b/apchase-snapshots/o`)
near the engine construction and passes
`snapshot_base_url = if (BuildConfig.DEBUG) SNAPSHOT_BASE_URL else null`,
with `snapshot_cache_dir` unchanged (the app cache-derived dir it
already builds, `cacheDir/apu-tui`; slices land at
`snapshots/{hash}.json` under that dir).

### Debug-only enable path and release safety (two independent layers)

Snapshot reads on Android require BOTH layers; either one alone is OFF:

1. **Native feature layer.** Only a `-SnapshotRead` build
   (`./scripts/build-android.ps1 -SnapshotRead`) compiles the
   `snapshot-read` reader into the Android `apu-ffi`/`apu-core` library.
   The stock script build (no `--features`, the default) contains none
   of the reader, so the native side accepts and ignores the base URL
   entirely.
2. **Kotlin gate layer.** Only a debug build (`BuildConfig.DEBUG` =
   true, e.g. `assembleDebug`) passes the non-null base URL to
   `ApuEngine`. A release build keeps it null, so the portal client has
   no snapshot base, emits no decision lines, and runs the live path.

Release-safety argument: a stock release build is OFF at layer 1 (no
reader compiled) AND layer 2 (`DEBUG` = false keeps the base null) —
two independent layers, either of which alone disables reads, and
neither of which the app UI or settings can change. Even a deliberately
feature-on (`-SnapshotRead`) library in a release APK stays disabled by
layer 2, and a debug APK built by the stock script stays disabled by
layer 1. Only a debug build (`assembleDebug`) of a `-SnapshotRead`
library enables reads, which is exactly the configuration used to
evidence hit/fallback decisions in logcat during development.

## Failure behaviour

Any failure — disabled, missing object, non-200 status, transport
error/timeout, oversized/malformed body, schema/week/hash/identity
mismatch — returns `None` from the snapshot reader and runs the
existing timetable-print fetch unchanged. There are no new error
surfaces. The only logging is the single decision line per enabled
attempt described above (intake/group/week, 12-char hash prefix on a
hit, or the pinned fallback reason; never URLs or bodies), and it
appears only when snapshot reads are enabled — never in stock/release
Android builds or feature-off builds.

## Tests

- Offline unit/integration tests (local TCP test server, no network):
  `cargo test -p apu-core --features snapshot-read`
- Live smoke (ignored, explicit):
  `cargo test -p apu-core --features snapshot-read --test snapshot_live -- --ignored --nocapture`