# Snapshot reads (`snapshot-read` feature)

Optional client read path for the immutable per-(intake, group, week)
timetable snapshot objects published by the `apu-snapshot` producer crate
to a public object-storage bucket. All of this code lives in
`src/snapshot.rs` (plus a small hook in `PortalClient::timetable`)
behind the cargo feature `snapshot-read`. **The feature is default OFF**:
builds without it (including the Android build of apu-core) contain none
of this code and behave exactly as before.

## Enabling

| Switch | Effect |
|---|---|
| `--features snapshot-read` (or `default-features` off + explicit feature) | Compiles the reader in. |
| `PortalClient::with_snapshot_base_url(BASE)` / `PortalClient::new_with_snapshot_base_url(BASE)` | Explicit bucket base URL; always wins over the env var. |
| Env var `APU_SNAPSHOT_BASE_URL` | Read **once** at `PortalClient::new()` construction. Absent or empty = disabled. Note: the crate-internal test seam `with_endpoints` does not read the env var (it starts disabled; tests opt in explicitly). |

Example base (the live bucket):

```
https://objectstorage.ap-singapore-1.oraclecloud.com/n/ax9oxhda7yii/b/apchase-snapshots/o
```

## Kill switches (any one disables snapshot reads)

1. Build without the `snapshot-read` feature (the default).
2. Do not set `APU_SNAPSHOT_BASE_URL` and do not pass an explicit base.
3. Pass an empty base via `with_snapshot_base_url("")`.

With any kill switch active, `PortalClient::timetable` is the original
timetable-print fetch, byte for byte.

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
3. The HTTP layer reuses the portal's existing blocking reqwest client
   and retry policy (retries only 5xx/transient errors, within the
   existing bound). 404/429/other 4xx are fallback signals.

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
attendance/auth/shuttle/exams paths are untouched. `apu-ffi`/UDL public
APIs are unchanged; apu-core public API additions are the feature-gated
builders `new_with_snapshot_base_url`, `with_snapshot_base_url`,
`with_snapshot_cache_dir`.

## Failure behaviour

Any failure — disabled, missing object, non-200 status, transport
error/timeout, oversized/malformed body, schema/week/hash/identity
mismatch — returns `None` from the snapshot reader and runs the
existing timetable-print fetch unchanged. There are no new error
surfaces and no logging of URLs or bodies.

## Tests

- Offline unit/integration tests (local TCP test server, no network):
  `cargo test -p apu-core --features snapshot-read`
- Live smoke (ignored, explicit):
  `cargo test -p apu-core --features snapshot-read --test snapshot_live -- --ignored --nocapture`