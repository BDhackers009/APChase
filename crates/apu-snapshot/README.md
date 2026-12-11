# apu-snapshot

Fail-closed slicer that turns the campus `weektimetable` payload (dated class
instances spanning roughly three weeks) into small, content-addressed,
per-(intake, group, week) snapshot objects a client can fetch and verify
without downloading the whole file.

## Usage

```
apu-snapshot run --week <YYYY-MM-DD> --dst <local:<path>|s3://<bucket>> [--in <file>] [--dry-run] [--limit-intakes <N>] [--state <path>] [--reconcile]
```

- `--week` must be a Monday. Default: the current Monday in UTC+8
  (`Utc::now()` + 8h, then that date's Monday).
- `--dst local:<path>` writes objects under `<path>`; `--dst s3://<bucket>`
  writes to S3 (see environment variables below).
- `--in <file>` reads the payload from a file (plain JSON, or gzip detected by
  the `1f 8b` magic bytes). Without `--in` the tool performs exactly one GET
  of `https://s3-ap-southeast-1.amazonaws.com/open-ws/weektimetable` (no
  retries) and decodes gzip payloads itself, because the workspace reqwest
  configuration enables no gzip decoding feature.
- `--dry-run` performs no puts, creates no directories, and never writes the
  state file. In full-check mode it still performs store `get`s so the
  reported counts describe what a real run would change; with `--state` it
  applies the same fast/changed-path logic for counts (fast pairs get 0
  calls, changed pairs get 0 gets) and reports `object_puts=0`.
- `--limit-intakes N` processes only the first N distinct intakes (sorted
  ascending) among the computed slices; `N` must be at least 1.
- `--state <path>` enables incremental publish via a local JSON state file
  (schema below). A pair whose state entry matches the computed week+hash
  costs zero store calls, so a no-op run is affordable on a 30-minute
  schedule. Without `--state` every run performs the full GET-check.
- `--reconcile` forces full GET-checks (slice + pointer) for every pair even
  when `--state` matches, and repairs drift (see "Incremental state and
  reconcile" below). Use it after out-of-band bucket edits or deletions,
  after a crash mid-run, and periodically (e.g. daily) to re-verify reality.

Exit codes: `0` ok, `1` data/store failure (fail-closed), `2` usage/config
error (including a non-Monday `--week` and missing S3 env vars, both detected
before any network or store write). `--help` prints usage and exits 0.

On a run that reaches the store phase, stdout carries a deterministic summary:

```
rows_in=<n>
rows_dropped_dedupe=<n>
slices_new=<n>
slices_changed=<n>
slices_unchanged=<n>
pointers_written=<n>
pointers_unchanged=<n>
object_gets=<n>
object_puts=<n>
dry_run=<bool>
wall_seconds=<seconds with 3 decimals>
```

In full-check mode (no `--state`, `--reconcile`, or missing/corrupt/
wrong-version/empty state) slice counters classify each processed
(intake, group) by what the slice `get` observed: `slices_new` = object
absent; `slices_changed` = object present with different bytes under the same
content-addressed key (possible only after corruption; counted and rewritten,
never trusted); `slices_unchanged` = present with identical bytes. With a
usable state file, fast-path pairs (state week+hash match, zero store calls)
count in `slices_unchanged` / `pointers_unchanged`, and changed-path pairs
(state entry missing or stale; slice+pointer put without a preceding get)
count in `slices_changed`. `pointers_written` counts actual pointer puts, so
it is always 0 on a dry run. `object_gets` / `object_puts` are the actual
attempted store-boundary calls this run, counted by a decorator around the
store (a failed call still counts as a boundary call; dry runs count gets
and always report 0 puts; fast-path pairs contribute 0/0).
`rows_dropped_dedupe` counts duplicates dropped inside the slices actually
processed (after the `--limit-intakes` filter). Per-group failures are
printed to stderr as `intake/group: ...` and make the exit code 1; groups
that already succeeded stay published.

## Object layout

Keys are slash-separated object keys (local paths mirror them under the
`local:` root):

```
slices/{slug}/{group_slug}/{week_start}/{hash}.json
pointers/{slug}/{group_slug}/latest.json
```

Slugs:

- `slug(intake)`: replace `_` with `__` first, then replace every character
  outside `[A-Za-z0-9._-]` with `_`, then append `-` plus the first 12 hex
  characters of `sha256(intake)`. Example: intake `INTAKE_A` escapes to
  `INTAKE__A-<12 hex>`.
- `group_slug(group)`: the same escaping without the hash suffix (groups are
  short codes such as `G1`). Two exotic group strings differing only at
  characters replaced by `_` could collide (for example `G/1` and `G 1` both
  escape to `G_1`); intake slugs cannot collide that way because of the hash
  suffix. Real group codes are alphanumerics, so this is a documented
  theoretical gap, not an observed one.

`{week_start}` is `YYYY-MM-DD` (the Monday) and `{hash}` is the full 64-hex
`sha256` of the slice bytes, so a slice key is self-verifying: the object
name commits to its exact content.

## Slice schema

Minified JSON (`serde_json::to_vec`), struct field order fixed:

```json
{
  "schema_version": 1,
  "intake": "...",
  "group": "...",
  "week_start": "YYYY-MM-DD",
  "week_end": "YYYY-MM-DD",
  "rows": [
    {
      "date": "YYYY-MM-DD",
      "start": "HH:MM",
      "end": "HH:MM",
      "modid": "...",
      "module_name": "...",
      "room": "...",
      "location": "...",
      "lecturer_name": "...",
      "lectid": "...",
      "class_code": "...",
      "color": "..."
    }
  ]
}
```

Rows are sorted by (date, start, end, modid, room, lecturer_name, class_code)
with the remaining fields appended as tie-breakers, then de-duplicated on
adjacent (date, start, modid) keys keeping the first row, so the slice bytes
(and therefore the hash) are identical for any input row order. Times are
normalised to 24-hour `HH:MM` (`12:00 AM` -> `00:00`, `12:00 PM` -> `12:00`).
Optional source fields (`MODULE_NAME`, `LOCATION`, `NAME`, `LECTID`,
`CLASS_CODE`, `COLOR`) default to `""` when missing or null.

## Pointer schema

`pointers/{slug}/{group_slug}/latest.json`, minified, fixed field order:

```json
{
  "schema_version": 1,
  "intake": "...",
  "group": "...",
  "week_start": "YYYY-MM-DD",
  "week_end": "YYYY-MM-DD",
  "generated_at": "<RFC3339 UTC, e.g. 2026-12-11T02:03:04Z>",
  "hash": "<64-hex sha256 of the slice bytes>",
  "row_count": 0
}
```

`generated_at` comes from an injectable clock (the CLI uses `Utc::now()`).
A pointer is considered unchanged when both `week_start` and `hash` match the
newly computed slice; an unchanged pointer is never rewritten, so its
`generated_at` keeps the time it was first written.

## Incremental state and reconcile

`--state <path>` records, per (intake, group), the week and slice hash last
confirmed published. File schema (minified, deterministic bytes: entries
sorted by (intake, group), fixed struct field order):

```json
{"state_version":1,"entries":[{"intake":"...","group":"...","week_start":"YYYY-MM-DD","hash":"<64hex>","pointer_written_at":"<RFC3339Z>"}]}
```

`pointer_written_at` is the `generated_at` of the pointer written for that
entry (or, after a full-check-verified unchanged pointer, that pointer's own
`generated_at`).

Per pair, with a usable state file and no `--reconcile`:

- **Fast path** (entry week_start and hash equal the computed slice): zero
  store calls (no slice/pointer get or put); counts as unchanged in both
  buckets. A no-op run therefore costs ~0 object requests.
- **Changed path** (no entry, week differs, or hash differs): put the slice
  (content-addressed overwrite is idempotent) then put the pointer, with no
  preceding gets. The in-memory state entry updates only after both puts
  succeed, so a failure between slice and pointer leaves state at the
  previous hash and a retry republishes idempotently.

**Full-check mode** (no `--state`, `--reconcile`, or missing/corrupt/
wrong-version/empty state) is exactly the pre-existing behaviour: get slice,
compare, put only when absent/different; get pointer, compare week+hash,
put only when different/missing.

Missing/corrupt/wrong-version state never aborts the run: one warning line
is logged to stderr (`warning: ignoring unreadable snapshot state at
<path>: <err kind>` — file contents are never dumped), the state is treated
as empty, every pair full-checks, and a valid state file is rewritten at the
end. Other fail-closed rules (coverage, malformed rows, slice/pointer put
failures) are unchanged.

Persistence rules:

- Written once at the end of a non-dry-run run, atomically (temp file in the
  same directory, fsync, rename — mirroring local puts), and only when the
  persistable entry set differs from the loaded set (or the loaded state was
  unusable and at least one pair completed). A crash mid-run leaves the
  previous state file intact.
- If some groups fail (exit 1), entries for completed pairs (published or
  fast-path/full-check verified) are still persisted; a failed pair keeps
  its previous entry (or absence).
- Dry runs read the state and apply fast-path/changed-path counting, but
  never write the state file.
- Merge under `--limit-intakes`: the written state is loaded entries for
  non-processed pairs plus updated entries for processed pairs, so intakes
  outside the limit are preserved untouched.

Trust trade-off: the fast path trusts the local state file. Out-of-band
bucket drift (edited/deleted slice or pointer for a pair whose state entry
matches) is invisible to a normal run — it reports 0 calls and does not
repair the bucket. `--reconcile` closes that gap: it GETs slice and pointer
for every pair, re-puts a slice whose bytes differ/are missing, re-puts a
pointer whose week/hash differ (after the slice), and updates state to
reality. Run `--reconcile` after any out-of-band bucket edit or deletion,
after a crash or partial failure you cannot account for, and periodically
(e.g. daily) as a cheap audit — a clean reconcile of N pairs costs 2N gets
and 0 puts.

## Client contract

A client MUST NOT trust a pointer blindly. Before using snapshot data it must:

1. Parse the pointer and read `week_start`, `week_end` and `hash`.
2. Verify the pointer's week covers exactly the APU week being requested
   (the Monday..Sunday the client asked for) — reject otherwise.
3. Fetch `slices/{slug}/{group_slug}/{week_start}/{hash}.json` using the
   pointer values (never a client-constructed hash).
4. Verify `sha256(slice bytes)` equals the pointer `hash`, and that the
   slice's own `week_start`/`week_end` also cover the requested week.
   Reject the snapshot on any mismatch and fall back to the live timetable.

The `latest.json` pointer is advisory routing; the hash in the slice key and
the hash check are the integrity mechanism.

## Fail-closed rules

Parsing (before any write; any failure aborts the whole run with exit 1 and
zero objects written):

- Top level must be a JSON array of objects; every field used must be a string
  or null/absent (a numeric field is a shape error).
- `INTAKE`, `GROUPING`, `MODID`, `ROOM` must be non-empty after trimming.
- `DATESTAMP_ISO` must parse as `%Y-%m-%d`. A longer value is accepted only
  when its first 10 characters are the date and character 11 is `T`
  (tolerant prefix); the week Monday is derived only from this date.
- `TIME_FROM`/`TIME_TO` must parse as `%I:%M %p` (trimmed, upper-cased) or
  `%H:%M`, with end strictly after start.
- Errors name the 0-based row index and field; row payloads (lecturer names
  etc.) are never dumped into error text.

Coverage (before any store access; failure exits 1 with zero writes):

- Source max date must be >= the target week Sunday, source min date must be
  <= the target week Monday, and at least one row must fall in the target week.

Publication ordering, per (intake, group), in full-check mode (the default
without `--state`, and forced by `--reconcile` or unusable state):

1. `get` the slice key. Identical bytes -> unchanged, no put. Absent ->
   new; different bytes under the same hash key -> changed (corruption) and
   rewritten.
2. `put` the slice first when needed. A slice put failure skips that group's
   pointer entirely, records the error, and continues with other groups;
   the run exits 1 if any group failed.
3. Only after the slice is safely stored, `get` the pointer. Equal
   `week_start` + `hash` -> pointer unchanged, no put. Otherwise `put` the
   pointer (a corrupt/unparseable existing pointer counts as changed).

With a usable `--state` file the steps above are replaced per pair by the
fast path (no store calls at all) or the changed path (slice put, then
pointer put, no gets) described in "Incremental state and reconcile"; the
slice-before-pointer ordering and per-group failure isolation are identical
in every mode. The state entry is updated in memory only after the pointer
step succeeds.

Local puts are atomic: write a temporary file in the destination directory,
fsync, then rename over the target.

## S3 backend

Configuration comes only from the environment:

| Variable | Required | Notes |
| --- | --- | --- |
| `APU_SNAPSHOT_S3_ENDPOINT` | yes | Full endpoint base URL, e.g. `https://s3.ap-southeast-1.amazonaws.com` or a MinIO/R2 gateway. Used exactly as given with path-style addressing: `{endpoint}/{bucket}/{key}`. |
| `APU_SNAPSHOT_S3_REGION` | yes | Signing region. |
| `APU_SNAPSHOT_S3_BUCKET` | only when `--dst` has no bucket | `--dst s3://<bucket>` always names the bucket and overrides this variable when both are set. |
| `APU_SNAPSHOT_S3_ACCESS_KEY` | yes | Never printed. |
| `APU_SNAPSHOT_S3_SECRET_KEY` | yes | Never printed; used only for SigV4 signing. |

Missing any required variable is a usage error (exit 2) raised before any
network request, and the error lists variable names only. The backend is a
hand-rolled SigV4 signer (PUT/GET, path-style) built on reqwest + sha2 +
hmac, chosen over `aws-sdk-s3` to keep the workspace dependency surface small
(the SDK pulls in a large async runtime stack for two operations). It has
been compile- and unit-tested (deterministic signing, percent-encoding) but
has never been run against live credentials — treat the first real S3 run as
unverified until observed. A `404` on GET means "absent"; the response body
is never echoed into errors.

## Cadence

The source object is a single file (observed `Last-Modified` Sat 05 Dec 2026
09:54 APU time) containing previous/current/next dated weeks. Run the job
after publication: the coverage validation above makes an early run (before
the target week, including its Sunday, exists in the file) fail closed with
exit 1 instead of publishing a partial week, and a rerun after publication
publishes `changed` slices and updated pointers. With `--state` a rerun
for an unchanged week normally costs 0 object requests; add `--reconcile`
periodically (e.g. daily) to audit the bucket against state.

## Out of scope

- Client integration (fetching/verifying snapshots from the app side).
- Live S3 upload verification (no credentials available in this environment).
- Week+2 or examination data: this crate slices only the single requested
  week from the campus week-timetable payload.