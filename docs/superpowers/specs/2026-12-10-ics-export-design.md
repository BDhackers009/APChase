# ICS calendar export design (2026-12-10)

Status: Design only. Baseline HEAD `eb88cc1` (fuzzy intake #6 closed; exam
checklist #5, break banner #4, Weekly #3 shipped; Announcements NO-GO).
Scope gate: one local `.ics` file per tap, handed to the Android share
sheet by the user. No calendar-provider writes, no account access, no new
permission beyond file sharing, no server endpoint, no new screen or tab.

## 1. Problem evidence

There is no export path today. A search of `android/app/src` for
`ACTION_SEND`, `ACTION_INSERT`, `FileProvider`, `EXTRA_STREAM`,
`text/calendar` and `.ics` returns no app code (the only `cacheDir`
hits are the Rust engine cache, §2.2). A student who wants classes in a
phone calendar must retype every class (date, time, room, lecturer) from
the Timetable list into their calendar app by hand, or open APSpace's
print page in a browser and work from paper/screen. All of the data
needed for a calendar file is already loaded on screen (§2.1); the
manual step adds nothing except typos and missed room changes.

The slice is deliberately narrow:

- Export exactly the classes the user is currently viewing on the
  Timetable tab — nothing fetched, nothing recurring, nothing written
  anywhere except one cache file the user then share-sends.
- The existing timetable fetch is untouched: it already reads the
  timetable-print HTML endpoint
  (`crates/apu-core/src/portal.rs:27`, `portal.rs:172-182`). This design
  adds no print parity, no web view and no new request; it serialises
  rows already in `TimetableUiState`.

Prior records, for the distinction between this slice and APSpace Print:

- The daily-companion design listed `.ics` export as a later utility
  increment (`docs/superpowers/specs/2026-11-24-apu-tui-daily-companion-design.md:19`,
  `:149`). This is that deferred increment, scoped to Android only.
- The exam-checklist slice explicitly excluded calendar export for that
  slice (`docs/superpowers/specs/2026-12-10-exam-checklist-design.md:13`;
  plan `docs/superpowers/plans/2026-12-10-exam-checklist.md:19`). Exam
  export therefore stays out of scope here too (§6); only that slice's
  exclusion expires, not its reasoning.
- The break-banner slice ruled out a bundled calendar to maintain
  (`docs/superpowers/specs/2026-12-10-break-banner-design.md:10`). This
  design honours that: no bundled/hard-coded calendar data, no
  subscription feed (§4 option D). The file is generated from live
  loaded rows and discarded by the OS cache.

## 2. Evidence from the repo

### 2.1 Timetable data model and modes

Android receives classes as UniFFI `TimetableClass` dictionaries with
exactly seven string fields: `date, time, room, loc, module, lecturer,
weekday` (`crates/apu-ffi/src/apu.udl:26-34`, mirrored by Rust
`ClassRow` at `portal.rs:31-39`). There is no intake, group, classcode
or module-name field on this path, and no separate start/end — times are
one cell.

Field shapes in real data:

- `date` is the portal cell verbatim, e.g. `"Mon, 30-Nov-2026"`
  (test fixture `TimetableViewModelTest.kt:724-732`; parser copies
  `cells[0]` at `portal.rs:578`).
- `time` is one range string, e.g. `"09:00 - 10:00"`
  (`TimetableViewModelTest.kt:726`; `cells[1]` at `portal.rs:579`).
  The Rust daily snapshot splits on `" - "` and parses `%H:%M` with
  `%I:%M %p` fallback, requiring end > start
  (`crates/apu-core/src/daily.rs:127-139`).
- `date` parsing precedent: `%a, %d-%b-%Y`, falling back to
  `weekday` offset from the week Monday (`daily.rs:113-116`,
  `:141-152`). The ICS builder mirrors this exactly (§5.3).
- `module` is the portal module cell shown verbatim as the row title,
  with screen fallback `"Untitled class"`
  (`TimetableScreen.kt:298-299`). There is no module *name* on this
  path; the campus file's `module_name`/`modid` pair
  (`portal.rs:63-66`, used by room mode at `RoomSchedule.kt:178-181`)
  is a different data source and is not loaded into timetable rows.

State the exporter can read (`TimetableUiState`,
`TimetableViewModel.kt:75-145`):

- `week`: ISO Monday string of the shown week (`WEEK_FORMAT`
  ISO_LOCAL_DATE, `:385`; `initialWeek()` via `mondayOf` +
  `APU_ZONE = ZoneOffset.ofHours(8)` at `:232-233`, `:384`;
  `mondayOf` at `:391-392`).
- `classes`: the week's rows, already deduped by `distinctClasses()`
  on both cached and refreshed loads (`:309`, `:324`).
  `distinctClasses` collapses rows equal (trimmed, lowercased) on
  `date, time, module, room, loc, lecturer, weekday` (`:31-36`) —
  the same field list as the screen's `classKey`
  (`TimetableScreen.kt:362-364`), which is why it is the UID basis
  in §5.4.
- `selectedDay` / `viewMode`: `TimetableViewMode { Day, Week }`
  (`:40`, `:93`). `visibleClasses` = all classes when
  `selectedDay == ALL_DAYS`, else weekday-filtered (`:119-124`).
  `weekGroups` = the same classes grouped/sorted for Week mode
  (`:126-144`).
- Freshness: `loading`, `fromCache`, `stale`, `offline`, `error`,
  `hasSavedData`, `refreshedAt` (`:79-85`). After a load,
  `stale = result.failed || displayed.stale` (`:330`); the screen
  already renders these as `BoardNotice` copy such as
  `"Showing saved data. Refresh to update."` and
  `"Offline. Showing saved data."` (`TimetableScreen.kt:87-102`).

Room mode is a different branch of the same state: `room != null`
switches the header, hides week navigation, and renders
`roomRows(campusClasses, …)` (`TimetableScreen.kt:130-240`;
`TimetableViewModel.kt:104-117`). `campusClasses` come from the
campus file, which is current-week only: the Rust fetcher keys its
cache `weektimetable-{monday}.json` from today's APU Monday and
deletes other weeks' files (`portal.rs:282-283`, `:366-383`).
Room rows merge *many intakes'* classes for one room
(`RoomSchedule.kt:90-112`, intakes listed on screen at
`TimetableScreen.kt:341-346`) and carry weekday + clock times only,
no absolute date. See §5.1 for why export is excluded there.

Week-to-week repetition: there is none in the data model. Each week is
fetched as dated HTML for that `Week=` value (`portal.rs:172-175`)
and cached per week; navigating weeks loads a new dated snapshot
(`TimetableViewModel.kt:223-230`). No recurrence rule exists anywhere
in the fixtures or parsers, so the export must not invent one (§3).

Quick Lookup does **not** reuse `TimetableScreen`. It has its own
screen and row composable (`QuickLookupScreen.kt:304-360`) and its
own state with the same `visibleClasses` shape
(`QuickLookupViewModel.kt:42-71`). Its campus-branch rows are built
with `date = ""` and `module = modid`
(`QuickLookupViewModel.kt:342-353`), its header states
`"Preview only - your profile is unchanged"`
(`QuickLookupScreen.kt:83`), and group-blank lookups warn
`"Group is unknown for this intake."` (`:213-219`). See §5.1.

### 2.2 Existing sharing / file infrastructure

- Manifest: the only permission is `INTERNET`; `MainActivity` is the
  single exported launcher activity; `allowBackup="false"`,
  `usesCleartextTraffic="false"`
  (`android/app/src/main/AndroidManifest.xml:5-27`). **No
  `<provider>` is declared.**
- `res/xml/` contains only `backup_rules.xml` and
  `data_extraction_rules.xml` (both exclude every domain). There is
  no `file_paths.xml` today.
- No share intent, `FileProvider`, `getUriForFile` or
  `FLAG_GRANT_READ_URI_PERMISSION` exists anywhere in
  `android/app/src` (search in §1).
- File use today is app-private engine storage only:
  `noBackupFilesDir/apu-tui` (config) and `cacheDir/apu-tui`
  (engine cache) in `RustApuRepository.kt:164-175`. The engine cache
  directory is swept for old `weektimetable-*.json` files
  (`portal.rs:376-381`), so exports go in a sibling cache subdir,
  never inside the engine's `apu-tui` cache (§5.5).
- `BuildConfig` is generated (`build.gradle.kts:35-38`) and its only
  use is the attendance debug `Test sign` toggle
  (`AttendanceScreen.kt:160-162`). Export needs no debug flag; it
  behaves identically in debug and release.
- `minSdk = 24`, `targetSdk = 36` (`build.gradle.kts:12-13`):
  scoped storage applies, so a cache file + `FileProvider` grant is
  the only viable sharing route — and it needs no storage permission.

### 2.3 Existing header / action affordances

- `BoardHeader` supports a trailing `actionLabel`/`onAction` Quiet
  button and, when `onHardRefresh != null`, a `MoreVert` overflow
  whose only item is `"Hard refresh"`
  (`Board.kt:143-203`). Timetable uses only the overflow
  (`TimetableScreen.kt:73-81`); navigation wires
  `onHardRefresh = timetableViewModel::hardRefresh`
  (`AppNavigation.kt:183-193`).
- In-body actions are full-width `BoardAction` rows:
  `"Previous week"`/`"Next week"` (`TimetableScreen.kt:131-145`)
  and the `Day`/`Week` filter pair (`:147-163`).
  `BoardAction` variants are `Primary, Quiet, Filter`
  (`Board.kt:318`), `heightIn(min = 48.dp)` (`:353`), with
  `enabled`/`loading` semantics already tested at 48dp and 200%
  font (`BoardActionTest.kt:37-82`).
- Screen callbacks follow the default-empty pattern
  (`onSelectViewMode: … = {}` at `TimetableScreen.kt:60`), which the
  new `onExportCalendar` parameter mirrors (§5.6). Compose tests are
  Robolectric `createComposeRule()` at sdk 35
  (`TimetableScreenTest.kt:55-59`) with a `populatedState` fixture
  (`:63-82`) and a stale-state fixture (`:120-138`) — the export
  tests extend these rather than inventing a harness.

## 3. RFC 5545 essentials honoured by this design

- Structure: one `VCALENDAR` containing `VERSION:2.0`, `PRODID`,
  `CALSCALE:GREGORIAN`, then one `VEVENT` per exported class, then
  `END:VCALENDAR`. No `METHOD` (this is a file to import, not an
  iTIP invitation).
- Line endings are CRLF (`\r\n`) everywhere, including the final
  line. No bare LF.
- Folding: no physical line exceeds **75 octets** (excluding CRLF).
  Folding inserts CRLF + one space; the space counts toward the 75.
  Folds must never split a multi-byte UTF-8 character, so folding is
  done on character boundaries against the UTF-8 byte count, not by
  slicing bytes or chars.
- TEXT escaping (`SUMMARY`, `LOCATION`, `DESCRIPTION`): backslash
  first (`\\`), then newline/CR/CRLF to `\n`, comma to `\,`,
  semicolon to `\;`. Other C0 control characters are dropped.
  Escaping happens before folding.
- `UID` is globally unique per event and stable for the same event
  across re-exports (§5.4 formula). It must not be random per tap.
- `DTSTAMP` is mandatory UTC (`…Z`) on every `VEVENT`; all events
  in one file share one stamp (the tap instant), which keeps the file
  deterministic for a given tap.
- `DTSTART`/`DTEND`: **chosen form is UTC with `Z` suffix**, e.g.
  APU Mon 09:00–10:00 (+08) → `DTSTART:20261207T010000Z`.
  Justification: APU time is permanently UTC+8 in code
  (`ZoneOffset.ofHours(8)`, `TimetableViewModel.kt:384`;
  `daily.rs:7-8`) with no DST, so the conversion is a fixed −8h
  shift and the instant is unambiguous. The `TZID=Asia/Kuala_Lampur`
  form would require shipping a correct `VTIMEZONE` component and
  trusting every Android parser (AOSP importer, Google Calendar,
  Samsung/OEM apps, file managers) to resolve that zone name
  identically; the UTC form needs no `VTIMEZONE`, is parsed by every
  RFC 5545 importer, and displays at the correct instant in any
  device time zone. The class's wall time is fixed at APU, so a
  fixed instant — not a floating or zone-relative time — is also the
  semantically right representation.
- No recurrence: **no `RRULE`/`RDATE`/`EXDATE`**. Events are the
  dated instances actually loaded (§2.1: each week is fetched as dated
  rows; nothing in code or fixtures proves a repeating rule, a term
  length, or exceptions). Inventing `RRULE:FREQ=WEEKLY` would export
  classes into break weeks and past term end. Overlapping/duplicate
  protection is dedupe (§5.3), not recurrence surgery.
- `DTSTART` < `DTEND` always; rows that cannot produce that are
  skipped, never emitted with inverted or zero-length times
  (mirrors `daily.rs:131`).

## 4. Options considered

| Option | What it is | Pros | Cons | Anti-bloat verdict |
|---|---|---|---|---|
| **A. Single `.ics` of the viewed range via share sheet** | Build one file from the already-loaded viewed rows; write to cache; `ACTION_SEND` chooser with a `FileProvider` URI | One tap exports the whole week/day; user picks the destination (calendar app, files, mail); no permission, no account, no network; file is inspectable; matches the deferred `.ics` increment (`daily-companion-design.md:19`) | Adds first `FileProvider` + `file_paths.xml`; chooser copy is the system's, not ours | **Recommended.** Passes every gate: local file, share sheet only, no provider writes, no new screen/tab |
| B. `ACTION_INSERT` per event | Fire a calendar insert intent once per class | No file handling | ~10–20 picker round-trips per week; duplicates on every re-tap (no stable UID); fails outright when no calendar app exists; contradicts "export" as a file the user owns | Reject: worst UX of the four, and re-tap duplication is a correctness defect |
| C. Multi-week fetch-and-export | Loop `refreshTimetable` (`ApuRepository.kt:20`, one week per call) over N weeks and merge | One file could cover a term | Invents a range UI, hammers the portal, mixes snapshots fetched at different freshness, breaks "export what you see", and implies a term length the data does not prove (§2.1) | Reject for this slice; revisit only with a proven recurrence/term source |
| D. Subscription / Webcal feed | Host a tokenised `.ics` URL the calendar subscribes to | Auto-updates | Needs a server endpoint, token storage and account lifecycle; personal timetable behind a URL is a privacy liability | Reject outright: violates the no-server / no-account gate |

## 5. Recommended smallest slice (Option A)

### 5.1 Entry points — exactly one

A single `BoardAction` labelled `"Export calendar file"`
(`Quiet` variant, full width, own row) rendered in
`TimetableScreen` when `state.room == null`, directly below the
Day/Week filter row (`TimetableScreen.kt:147-163`) and above the
day chips/list. Rationale against the alternatives in §2.3: the
overflow menu (`Board.kt:168-192`) hides the action behind
`MoreVert` with only `"Hard refresh"` today and gives no natural
disabled/hidden semantics; the header `actionLabel` slot
(`Board.kt:194-201`) is unused here but competes with the title row.
A visible row button matches the Previous/Next week precedent and
keeps the 48dp target from `Board.kt:353`.

Excluded, deliberately:

- **Room mode** (`state.room != null`, `TimetableScreen.kt:197-240`):
  the button does not render. Reasons: (1) rows are other intakes'
  classes merged for one room (`RoomSchedule.kt:90-112`) — exporting
  them would hand out classmates' timetables; (2) `CampusClass` has
  weekday + clock times but no absolute date, and the campus file is
  current-week only (`portal.rs:282-283`), so event dates would be
  invented; (3) room availability is not the user's timetable.
- **Rooms tab**: same data family, same exclusion.
- **Quick Lookup**: no export entry point in this slice. Its rows are
  a preview of another identity (`QuickLookupScreen.kt:83`), its
  campus branch sets `date = ""` (`QuickLookupViewModel.kt:343`),
  and its module is a `modid` (`:350`). The builder (§5.6) is pure
  and screen-agnostic, so adding Quick Lookup later is a wiring
  change — but only once its date derivation is proven, not assumed.
- **Today and Exams screens**: out of slice (§6).

### 5.2 Export range semantics — export what you see

The button always exports the currently viewed rows, using existing
state getters; no range picker, no remembered range.

| View | Rows exported | Basis |
|---|---|---|
| Week mode | All of `state.classes` (same set `weekGroups` flattens) | `TimetableViewModel.kt:126-144` |
| Day mode, `All` chip | All of `state.classes` | `visibleClasses`, `:119-124` |
| Day mode, specific day chip | `state.visibleClasses` (weekday-filtered) | `:119-124` |

Day+`All` therefore produces the same events as Week mode. That is
intended: the file mirrors the list on screen, and the button label
makes no range promise the copy would have to keep (§5.7).

### 5.3 Row mapping, parsing, dedupe, ordering

Builder input is the viewed `List<TimetableClass>` plus the shown
week Monday (`LocalDate` parsed from `state.week`) plus the tap
instant. It must not receive config/identity (TP, intake, group) —
the type signature enforces the privacy bound in §5.4.

Per row, in order:

1. **Dedupe** with the existing `distinctClasses()`
   (`TimetableViewModel.kt:31-36`) — applied again inside the
   builder so correctness never depends on the caller having deduped
   (state already dedupes at `:309`, `:324`, so this is idempotent
   insurance, and it is also what Quick Lookup already does at
   `QuickLookupViewModel.kt:281`).
2. **Date**: parse `date` as `EEE, d-MMM-yyyy` (English, e.g.
   `"Mon, 30-Nov-2026"`). If that fails, fall back to
   Monday + weekday offset from `weekday`
   (MON=0…SUN=6, mirroring `daily.rs:141-152`). If both fail, skip
   the row (counted, §5.5).
3. **Time**: split `time` on `" - "`; parse each side as `H:mm`,
   falling back to `h:mm a` (English) — the same two shapes
   `daily.rs:134-139` accepts, plus the 1–2-digit hour the Android
   sorter already tolerates (`TimetableViewModel.kt:49-73`).
   Require end > start; otherwise skip the row. Seconds are always
   `:00` (source precision is minutes).
4. **Instants**: attach UTC+8 (`ZoneOffset.ofHours(8)`), convert to
   UTC for `DTSTART`/`DTEND` (`yyyyMMdd'T'HHmmss'Z'`).
5. **Sort** events by (start UTC, end UTC, summary lowercased,
   location lowercased) so output is deterministic regardless of
   input order.

### 5.4 Event field mapping

| iCalendar property | Value | Notes |
|---|---|---|
| `UID` | SHA-256 hex (first 32 chars = 128 bits) of the `distinctClasses` key fields joined with `\|` after trim+lowercase (English), suffixed `@apchase` | Stable across re-exports of the same class; two parallel groups differ because room/lecturer are in the key. A room/lecturer *change* yields a new UID and may duplicate on re-import — accepted for v1, stated here rather than hidden. 32 hex chars keeps the `UID:` line under 75 octets |
| `DTSTAMP` | Tap instant in UTC, same for every event in the file | Builder takes `now: Instant` as a parameter so tests are deterministic |
| `DTSTART` / `DTEND` | UTC `Z` form (§3) | Fixed −8h shift; midnight/month boundaries are unit-tested (§7) |
| `SUMMARY` | `module` trimmed, else `"Untitled class"` | Exactly the on-screen title + fallback (`TimetableScreen.kt:299`). The builder does not split, translate or censor the source string, and never synthesises a code-like label of its own. (The app's own strings — button, notices, chooser title — contain no raw classcodes, per §5.7.) |
| `LOCATION` | Non-blank `loc` and `"Room $room"`, de-duplicated case-insensitively, joined with `", "`; property omitted if both blank | Mirrors the row trailing text (`TimetableScreen.kt:300-304`) minus the room-chip special case. Escaped per §3 |
| `DESCRIPTION` | `"Lecturer $lecturer"` if lecturer non-blank; property omitted otherwise | The only description content. Privacy bound: lecturer is already on screen (`TimetableScreen.kt:303`); **no TP, intake, group or student name is ever written** — those fields do not exist on `TimetableClass` (`apu.udl:26-34`) and the builder signature (§5.3) cannot receive them. Escaped + folded per §3 |

No `STATUS`, `TRANSP`, `RRULE`, alarms or attachments in v1.

### 5.5 File, naming, share flow and provider

- **Location**: `File(context.cacheDir, "apu-exports")` (sibling of
  the engine cache `cacheDir/apu-tui`, `RustApuRepository.kt:169`;
  never `noBackupFilesDir`, never inside the engine cache dir that
  `portal.rs:376-381` sweeps). Created on demand; the file is
  overwritten on each tap. Cache contents are disposable by design.
- **File name** (pure function, unit-tested): lower-case hyphen slug
  with the date in the app's plain `d-MMM-yyyy` shape
  (`TimetableScreen.kt:46` already formats `d MMM yyyy` for humans):
  - Week mode, or Day+`All`:
    `apu-timetable-week-of-7-dec-2026.ics` (shown week's Monday)
  - Day mode, specific day: `apu-timetable-9-dec-2026.ics`
    (that day's date = Monday + weekday offset)

  Decision recorded: the filename carries a date because two exports
  in the same week otherwise overwrite/confuse each other in
  share-target previews, but it uses the plain English month form —
  **no ISO date appears in any user-visible string**, and filenames
  are never claimed to sort chronologically (irrelevant for an
  ephemeral cache file).
- Content is UTF-8, CRLF throughout (§3).
- **Provider**: declare in `AndroidManifest.xml` a `<provider>`
  with `android:authorities="${applicationId}.fileprovider"`,
  `exported="false"`, `grantUriPermissions="true"`, pointing at a
  new `res/xml/file_paths.xml` containing
  `<cache-path name="exports" path="exports/" />`. This is the
  slice's only manifest/resource addition. `FileProvider` lives in
  `androidx.core`, already on the classpath transitively via
  `activity-compose` (`build.gradle.kts:61`); the plan must confirm
  it resolves and add an explicit core dependency only if it does not.
- **Share intent**: `ACTION_SEND`, type `text/calendar`,
  `EXTRA_STREAM` = provider URI for the written file,
  `FLAG_GRANT_READ_URI_PERMISSION`, wrapped in
  `Intent.createChooser(…, "Export calendar file")`. No
  `WRITE_EXTERNAL_STORAGE` (not needed at `minSdk 24`/
  `targetSdk 36`; §2.2). The file is built synchronously from the
  state snapshot at tap time, before the intent fires.
- **Failure**: any write/URI/share exception (including
  `ActivityNotFoundException` when nothing can receive
  `text/calendar`) is caught in the share helper and surfaced as
  the §5.7 failure notice. It must never crash the Timetable tab or
  show a stack trace.

### 5.6 Code seams for the plan (behaviour pinned, names suggested)

- Pure builder in the `schedule` package, no Android imports:
  takes `(classes: List<TimetableClass>, weekMonday: LocalDate,
  now: Instant)`, returns exported text (or null when zero rows are
  exportable), exported/skipped counts, and — separately — a pure
  `partition` of viewed rows into exportable/skipped so the screen
  can decide button visibility and the skipped-rows notice without
  building text or inventing a `DTSTAMP`.
- `TimetableUiState` derived getters over that partition:
  `calendarExportable` (rows), `calendarSkippedCount`. The screen
  renders from these; no new persisted state, no VM field that can
  drift from `classes`.
- `TimetableScreen` gains `onExportCalendar: () -> Unit = {}`
  (default-empty, mirroring `:60`). Navigation
  (`AppNavigation.kt:181-194` route wiring) supplies the real
  callback using `LocalContext.current` and the just-collected
  state, calling a small Android-side share helper in `schedule`
  (write file → provider URI → chooser). Transient failure/skipped
  feedback lives in screen-level `remember` state cleared on week
  or day change — it is not ViewModel state and survives nothing.

### 5.7 Exact UI strings (plain voice; no codes, no HTTP, no ISO dates)

| Where | Exact string | Condition |
|---|---|---|
| Export button label | `Export calendar file` | Button rendered (§5.8 gates) |
| Share chooser title | `Export calendar file` | `createChooser` title |
| Staleness warning (Caution `BoardNotice`, directly above the button) | `This file will use saved data, which may be out of date.` | `stale \|\| offline`, saved data present (§5.8) |
| Skipped-rows warning (Caution `BoardNotice`, directly above the button, below the staleness warning when both show) | `Some classes here have no usable date or time and will be left out of the file.` | Viewed range has ≥1 skipped row and ≥1 exportable row |
| Failure notice (Alert `BoardNotice`, directly above the button) | `Could not create the calendar file. Try again.` | Write/share failure; cleared on next tap, week change or day change |

No success copy: the chooser appearing *is* the confirmation, and
Android returns no result from a share. No string in this slice
contains a classcode, an HTTP code, or an ISO-formatted date — the
existing week label (`"Week of 30 Nov 2026"`,
`TimetableScreen.kt:79`) remains the only date copy on screen.

### 5.8 Gating — never export loading/stale/error silently

Derived from existing state fields (§2.1); the button's presence is
decided by the screen, not by tap-time checks:

- **Hidden** when `state.room != null` (§5.1).
- **Hidden** when the viewed range is empty (Day: `visibleClasses`
  empty; Week/Day+`All`: `classes` empty) or when every viewed row
  is unparseable (exportable count = 0). Break/empty weeks already
  show `BoardEmpty` (`TimetableScreen.kt:242-244`, `:276-278`);
  a dead button next to it would be clutter, and absence is the
  anti-bloat default (`exam-checklist-design.md:8` pattern).
- **Disabled** while `state.loading` is true. (Use `enabled = false`,
  not `loading = true`, so semantics read "not available" rather
  than "busy" — `Board.kt:333` would conflate them. Either is
  acceptable if the Compose test pins the chosen behaviour.)
- **Enabled with warning** when `hasSavedData && (stale || offline)`:
  the §5.7 staleness `BoardNotice` sits directly above the button so
  the warning is attached to the action, in addition to the existing
  top notice (`TimetableScreen.kt:87-102`). An offline user can
  still export last week's saved classes — knowingly.
- **Enabled normally** when loaded data is fresh. `fromCache` alone
  never gates: `stale` is the authority (`TimetableViewModel.kt:330`).
- **Error without saved data**: `hasSavedData == false` with an
  error means `classes` is empty, so the button is already hidden
  by the empty rule; the existing error notice (`:87-102`) is the
  only surface. No export path can fire from that state because the
  callback is only reachable through the rendered button.

## 6. Explicit out of scope

- Exams export, Today-screen export, Quick Lookup export, Rooms-tab
  and room-mode export (§5.1).
- Any recurrence (`RRULE`), term-length assumption, or exporting
  weeks other than the one on screen (Option C).
- Calendar-provider writes (`CalendarContract`), per-event insert
  intents (Option B), reminders/alarms, `VALARM`.
- Subscription/Webcal hosting, server endpoints, tokens, accounts
  (Option D); any new network request at all.
- New permissions (beyond the `FileProvider` grant), new screen,
  tab or route; changes to `BoardHeader`'s overflow menu.
- Rust/FFI changes: the builder is Kotlin-only over existing
  `TimetableClass` fields. No `apu.udl` change.
- Editing, deleting or reconciling events already imported into a
  calendar app (the file is user-owned once shared; UID stability
  §5.4 is the only reconciliation afforded).
- Desktop TUI `.ics` (the 2026-11-24 note, §1, is Android-scoped here).

## 7. Test plan

All commands use the repo's pinned env
(`JAVA_HOME=C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot`,
`ANDROID_HOME=%LOCALAPPDATA%\Android\Sdk`); nothing here was run for
this design — the builder owns execution at implementation time.

### 7.1 Pure builder unit tests (new `IcsCalendarBuilderTest`, JVM, no Robolectric)

1. Golden file: a Mon+Wed fixture in the shape of
   `TimetableViewModelTest.kt:724-742` produces the exact expected
   CRLF text: `VCALENDAR` wrapper, `PRODID`, sorted events,
   `DTSTART:20261207T010000Z` for Mon 09:00+08, shared `DTSTAMP`.
2. Escaping: module/lecturer/location containing comma, semicolon,
   backslash and a newline yield `\,`, `\;`, `\\`, `\n` and no raw
   separators; control characters are dropped.
3. Folding: a long `SUMMARY` folds at ≤75 octets per physical line
   including the continuation space; a multibyte case (e.g. lecturer
   `José — 李雷` repeated past 75 octets) never splits a UTF-8
   sequence — assert by re-unfolding to the logical line and by
   checking every physical line's UTF-8 length ≤ 75.
4. UTC conversion boundaries: 00:xx +08 rolls to the previous UTC
   day; 2026-12-01 00:30 +08 → `20261130T163000Z` (month boundary);
   midday unaffected. `DTEND` likewise.
5. Date fallback: `date = ""` (the Quick Lookup campus shape,
   `QuickLookupViewModel.kt:343`) resolves via weekday offset from
   the week Monday; unparseable date *and* weekday → row skipped and
   counted.
6. Time shapes: `9:00 - 10:00`, `09:00 - 10:00` and
   `9:00 AM - 10:00 AM` parse; end ≤ start, missing separator and
   free-text times skip the row.
7. Dedupe: exact-duplicate rows (same `distinctClasses` key, different
   case/whitespace) collapse to one event; same time+module but
   different room/lecturer stay two events with different UIDs.
8. UID stability: same input → same UID across calls; any key-field
   change → different UID; UID line ≤75 octets unfolded form checked.
9. Sorting: shuffled input emits chronological order.
10. Empty/zero: empty input and all-unparseable input return no text
    and exported = 0 (screen hides the button; builder never emits an
    empty `VCALENDAR`).
11. File names: week form `apu-timetable-week-of-7-dec-2026.ics`,
    day form `apu-timetable-9-dec-2026.ics`, no spaces, no ISO date.
12. Privacy by construction: builder output for a fixture contains no
    TP/intake/group strings because its inputs cannot carry them
    (assert the fixture's synthetic identity strings never appear even
    if present in neighbouring fields — and review the signature).

### 7.2 Compose tests (extend `TimetableScreenTest`, Robolectric sdk 35 pattern at `:55-59`)

1. Populated Week mode: `Export calendar file` is displayed and
   enabled; tap fires `onExportCalendar` exactly once.
2. Populated Day mode with a specific day selected: button still
   displayed; captured callback receives the *viewed* range (assert
   via the state handed to a fake exporter/navigation lambda — the
   range, not just the tap).
3. Empty classes: button absent (`onNodeWithText(...).assertDoesNotExist()`),
   including the break-week fixture shape.
4. Loading state: button present but not enabled (or absent if the
   plan chooses hiding while loading — pin one behaviour, test that).
5. Room mode state (fixture with `room != null`): button absent;
   `Show all classes` behaviour unchanged.
6. Stale state (`stale = true`, cf. `:133-138`): button enabled and
   the exact §5.7 staleness string is displayed; offline variant same.
7. Skipped-rows fixture (one parseable + one unparseable row): exact
   skipped-rows string displayed; all-unparseable fixture: button absent.
8. 200% font scale: button reaches ≥48dp height and remains tappable
   (pattern of `BoardActionTest.kt:71-82`), using `performScrollTo()`
   if below the fold.

### 7.3 Manifest / provider tests (new pattern — none exists today)

No test in `android/app/src/test` currently references the manifest
or `PackageManager` (verified by search). Add the smallest honest
check, Robolectric sdk 35: the merged manifest declares the
`fileprovider` provider with the app-id authority,
`exported=false`, `grantUriPermissions=true`, and
`FileProvider.getUriForFile` returns a `content://` URI for a file
under `cache/apu-exports` while rejecting a path outside the
configured roots. If Robolectric cannot honour `file_paths.xml`
resolution, record that and cover the provider by the §7.4 device
check instead — do not fake it.

### 7.4 Device checks (Tab A, after unit/Compose suites pass)

1. Timetable, Week mode: tap `Export calendar file` → system share
   sheet appears offering `text/calendar` receivers (or files/save
   targets). Record what targets exist on this vanilla image.
2. `adb pull` the generated file from
   `cache/apu-exports/` in the app's cache (debug build: via
   `run-as`) and parse-check on the host: CRLF endings, ≤75-octet
   lines, one `VEVENT` per viewed class, UTC times = local −8h,
   no intake/TP strings. A strict third-party parser (e.g. Python
   `icalendar` if available) must accept it without warnings that
   indicate data loss.
3. If a calendar app exists on the device: open the file with it,
   confirm events land on the right dates/times with title, room and
   lecturer; re-export after a room change and record whether the
   calendar app updates or duplicates (UID behaviour, §5.4).
4. Day mode + specific day chip: file contains only that day's
   classes, filename carries that date.
5. Break/empty week: no export button. Room mode: no export button,
   room schedule unchanged. Quick Lookup: unchanged, no button.
6. Airplane mode with saved data: stale warning copy shows above the
   button; export still produces the saved week's file.
7. 200% font scale: button usable, notice text wraps, nothing clipped.
8. Negative: with no share target for `text/calendar` (or chooser
   cancelled), app does not crash and the §5.7 failure copy appears
   only on genuine failure — cancelling the chooser is not a failure.

## 8. Risks / unknowns needing device verification

1. **Calendar app presence on Tab A (vanilla GSI).** Unknown whether
   any app on the image registers for `text/calendar`. The share
   sheet must still appear (Files/save targets); §7.4 step 1 records
   the actual target list. If *nothing* accepts the type, the slice
   still ships — the file is pull-verifiable (§7.4 step 2) — but the
   device check must say so honestly instead of claiming calendar
   import was verified.
2. **Parser strictness.** OEM/third-party importers vary on folding,
   unknown properties and UTC times. Mitigations are built in
   (UTC form needing no `VTIMEZONE`, §3; folding tested at the byte
   level, §7.1.3) but only a real import (§7.4 step 3) proves the
   strictest target. Via-browser or file-manager preview quirks are
   not app defects unless events are lost.
3. **FileProvider cache path on Android 11+ (Tab A API level).**
   `cache-path` roots and per-URI grants are API-24+ stable APIs,
   but the exact share-sheet behaviour, URI permission lifetime
   across the chooser, and cache eviction while the chooser is open
   must be device-checked (§7.4 steps 1–3). The file must be fully
   written and closed before the intent fires.
4. **Real portal `time`/`date` shapes.** Fixtures prove
   `"Mon, 30-Nov-2026"` / `"09:00 - 10:00"`, and `daily.rs`
   proves the AM/PM fallback exists, but the live distribution
   (single-digit days, 12-hour cells, `TBA` times) is only sampled.
   The skip-count notice (§5.7) is the safety net; §7.4 must record
   the observed skipped count on the owner's real week.
5. **Re-import duplication.** A room/lecturer change changes the UID
   (§5.4); some calendar apps will duplicate rather than update.
   Accepted for v1 and explicitly re-checked in §7.4 step 3 — if
   duplication is observed, the follow-up lever is narrowing the UID
   key, not adding an edit flow.

## 9. Decisions left to the planner (everything else above is pinned)

- Exact Kotlin file/object names for the builder and share helper
  (§5.6 suggests seams, not names).
- Disabled-vs-hidden while `loading` (§5.8) — pick one, test it.
- Whether `androidx.core` needs an explicit dependency line for
  `FileProvider` (§5.5) — a compile-time question, not a design one.