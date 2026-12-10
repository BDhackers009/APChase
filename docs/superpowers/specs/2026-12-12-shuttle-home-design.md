# APChase next shuttle home after last class — design spec

Date: 2026-12-12
Scope: design scoping + public source spike for the proposed
"next shuttle home after last class" slice in
`C:\Users\popob\Desktop\Projects\apu-tui` at HEAD `9d93106`
(lecturer sheet #9 NO-GO; lowest-attendance #8, ICS #7, fuzzy #6 shipped).
This file is the only file written. No app/Rust source was edited, no
Gradle was run, no phone/tablet was touched, nothing was signed into,
and no credential, token, API key, cookie, or session value was used,
read, or extracted. Public probes were unauthenticated from this
laptop only (official APU pages/PDFs and the public APSpace bundle /
`api.apiit.edu.my` GETs named in it). Schedule times are public
operational data; this spec retains only structure, counts,
effective dates, and the few sample times needed to prove shape —
no bulk timetable was copied into the repo.

## Verdict: GO-WITH-CONDITIONS

Build only the narrow slice in §7, and only under the conditions
pinned there. The handoff premise was "Effort M, static dated
schedule only, special-case continuous peak loop"
(`APCHASE-HANDOFF.md:106`). Primary-source evidence supersedes two
parts of that premise and confirms the third only in a narrower
form:

- **A machine-readable, maintained source exists — better than the
  static premise.** APSpace's guarded `bus-shuttle-services` page
  reads `GET /transix-v2/schedule/active` and
  `GET /transix-v2/locations` on `https://api.apiit.edu.my`, both
  with `auth:!1` in the official client (§4.3). Probed
  unauthenticated on 2026-12-12: **200**, active set id `175`,
  name `WEF 01 December 2026`, `applicable_from 2026-12-01`,
  `applicable_to null`, 258 trips (§4.4). The official HTML page
  links the matching December PDF ("Effective from 1 December
  2026", `V1_20261201`, §4.2), and that PDF itself directs readers
  to APSpace "for latest schedule". A bundled transcription of
  258 trips would duplicate a live source and rot on every
  reissue; the slice therefore fetches the active set (§5, §7.1).
- **The peak-loop special case does not apply to home trips.**
  The only continuous-pattern note in either probed PDF covers
  the inbound LRT morning peak, 7.30am–8.45am, with no stated
  headway number (§4.2). There is no stated evening/home-direction
  loop and no headway to compute with. v1 therefore uses
  enumerated APU→stop trips only and synthesises nothing (§7.2).
- **No-shuttle honesty is affordable.** Times are explicitly
  "estimated", "subject to change without prior notice", and
  buses depart when full with no seat guarantee (§4.1–4.2). The
  slice stays honest by always showing the effective date,
  hiding the card whenever freshness cannot be proven, and never
  serving cached times as current (§7.4–7.5).

What would flip this to **NO-GO** is listed exactly in §6
(device cross-check mismatch, endpoint auth/contract change,
last-class time parsing failing on real data). Effort is
re-estimated **L**, not the brainstorm's M (§11): the fetch,
parser, preference, picker, card, and device protocol are all
new, even though no endpoint maintenance burden remains.

## 1. What was checked (method)

1. Repo searched for `shuttle|bus|transport|departure|home-stop`
   across `android/app/src`, `crates/`, `docs/`, `README.md`
   (§2.1), and read for Today derivation, section conventions,
   storage, JSON, and transport precedents (§2.2–2.4).
2. Prior docs read: handoff brainstorm/shortlist/shuttle lines
   and the "location changes" rejects (§3); announcements spike
   method (`docs/superpowers/research/2026-12-10-announcements-spike.md`)
   and lecturer-sheet spec style
   (`docs/superpowers/specs/2026-12-12-lecturer-sheet-design.md`).
3. Public surface probed unauthenticated from this laptop only:
   `https://apu.edu.my/shuttle-services-campus-connect` (HTML),
   the December 2026 and January 2026 Campus Connect PDFs it /
   search index name (§4.2, downloaded to temp only, text
   extracted in temp, nothing retained in repo beyond structure),
   `https://apspace.apu.edu.my/` landing + `main.js` + lazy
   chunks `3530`/`8413` (route/service/field names only), and
   one GET each to `/transix-v2/locations` and
   `/transix-v2/schedule/active` reduced in-script to keys,
   counts, distinct names/days, and per-route first/last sample
   times. No login, form submission, auth bypass, or enumeration
   beyond the two paths the official chunk names.

## 2. Repo evidence

### 2.1 No shuttle/transport data or UI exists

Repo-wide `rg -n -i shuttle` over `android/app/src crates docs
README.md` = **0 hits** (exit 1). `bus|transport|departure`
hits are only the HTTP-transport sense (`auth/HttpTransport.kt`,
portal fetchers) and the polish reject list (§3). There is no
stop, route, departure, home-stop, or timetable-bundling code,
model, fixture, or TODO anywhere. This slice creates the first
transport surface; nothing can be reused except the seams in
§2.4.

### 2.2 Today derivation — "last class today" is not `todayClasses`

| Stage | Evidence | Location |
|---|---|---|
| Rust daily snapshot | `today_classes` = events with `start.date == today && end > now`; `next_class` = first event with `end > now` (`crates/apu-core/src/daily.rs:74,77` in `build_daily_snapshot` `:58`). A class that already ended today is **excluded** from both. | `crates/apu-core/src/daily.rs:58-78` |
| Kotlin state | `TodayUiState.nextClass`, `todayClasses`, `hasClassesToday` only — no last-class field (`today/TodayViewModel.kt:40-41,52`). `todayClasses` is the Rust future-only list copied through (`:213,245` in refreshed/cached states). | `android/.../today/TodayViewModel.kt:40-52,213,245` |
| APU timezone | `APU_ZONE = ZoneOffset.ofHours(8)` (`:259`); `now` converted at load (`:117`); `todayWeekday` = `now.dayOfWeek.name.take(3)` (`:154`); staleness = 24h (`STALE_AFTER_SECONDS :262`, `isStaleAge :291`). Rust side agrees: `ApuClock::offset()` UTC+8 (`daily.rs:8-10`). | as cited |
| Weekday-matched rows (the usable seam) | `TimetableClass { date, time, room, loc, module, lecturer, weekday }` (`crates/apu-ffi/src/apu.udl:26-34`; Rust `ClassRow` `portal.rs:31-39`, time string split on `" - "` by `parse_class_time_range`, `daily.rs:126-131` approx). `hasClassOn(weekday)` already matches today's weekday against these rows (`TodayViewModel.kt:271`), and `hasClassesToday = timetable.hasClassOn(todayWeekday)` (`:225,254`). | as cited |
| No-classes / break signals | `TeachingDays = MON..FRI` (`banner/BreakBanner.kt:23`); notice suppressed while loading/stale/offline/error/no-data (`suppressesNotice :28`, applied `:36`). Today builds those signals from `timetableFreshness.stale`, `offline`, `error`, `hasTimetableData` (`today/TodayScreen.kt` break-banner block). | as cited |

Consequence (load-bearing): the shuttle selector **must not**
read `state.todayClasses`. At 18:00 after a 17:00 last-class end,
`todayClasses` is already empty ("No classes left today"), which
is exactly when the shuttle answer matters. The honest Kotlin
seam is the same weekday matching `hasClassOn` uses: for rows
whose `weekday` equals today's APU weekday, parse the end time
from `time`, take the max. Finished classes are included
because the full timetable rows are used, not the `end > now`
filter. §6 trigger 3 covers the case where real `time` strings
prove unparseable this way (then a Rust `DailySnapshot` change
would be a re-scope, not a silent fallback).

### 2.3 Today rendering conventions — sections 01–04 + unnumbered cards

- Numbered sections use `BoardSection(index, title, trailing)`:
  `01` next class (`today/TodayScreen.kt:209`), `02` "Today's
  classes" (`:270-272`), `03` "Next exam" (`:326-328`), `04`
  "Lowest attendance" (`:366-368`). `index` is nullable
  (`ui/theme/Board.kt:206-210`) — unnumbered is a first-class form.
- Render order in the loaded branch (`TodayScreen.kt:164-187`):
  NextClass → Today's classes → Exam → `ExamChecklistCard()`
  (only when `nextExam != null`, `:182`) → LowestAttendance
  (only when strip non-null, `:185`). The checklist card is the
  precedent for a conditional **unnumbered** companion card
  (`exams/ExamChecklistCard.kt`: `BoardSection(title =
  "Exam day")` with no index, rendered from static attributed
  copy). Conditional-numbered `04` also exists and simply
  disappears signed-out without renumbering 01–03.
- `BoardRow(leading, value, mono)` (`Board.kt:247`) and
  `BoardNotice` (`Board.kt:389`) are the row/notice forms;
  `BoardAction` (`Board.kt:321`) is the 48dp tap form. There is
  no `openUrl` helper and no bottom-sheet precedent (lecturer
  spec §2.4); the only dialog precedent is `SignResultDialog`.
  v1 therefore shows attribution as text and uses a simple
  picker dialog (§7.3), inventing no navigation.

Placement pin (§7.4): unnumbered "Shuttle home" card immediately
after `02` Today's classes and before `03` Next exam — the
checklist-after-03 pattern mirrored for its parent section.
Numbering 01–04 is untouched in every signed-in/out state.

### 2.4 Seams the slice must follow

- **Transport + host:** `HttpTransport.get(url, headers)`
  (`auth/HttpTransport.kt:9-11`, 20s timeouts `:29-30` per
  lecturer spec §2.4); API base
  `https://api.apiit.edu.my` (`attendance/AttendanceRepository.kt:86`;
  Rust `portal.rs:27-28` same host). Shuttle calls send **no**
  Bearer and no `x-api-key` — the official client uses
  `auth:!1` (§4.3), and signed-out parity is a product promise
  ("The public features work without signing in", `README.md:17`).
- **JSON:** `org.json` (`AttendanceRepository.kt:7,89-104`;
  `testImplementation("org.json:json:20240303")`,
  `android/app/build.gradle.kts:77`). No new dependency.
- **Non-sensitive preference store:** `SavedLookupStore` —
  "Stores only public intake codes the student chose to keep.
  No credentials or tokens" (`profile/SavedLookupStore.kt:8`),
  plain `SharedPreferences` impl (`:16-24` approx).
  Switch-student clears lookup state at
  `navigation/AppNavigation.kt:274,322`; the stop preference
  clear must be wired beside those calls (§7.3).
- **Show-only-when-exists precedent:** exam checklist renders
  only when its condition exists (announcements spike §3,
  citing `2026-12-10-exam-checklist-design.md:8`); break banner
  never shows on stale/offline/error data
  (`BreakBanner.kt:28,36`). §7.5 mirrors both.

## 3. Prior-docs evidence

- **Handoff brainstorm (outside repo,
  `~/.local/share/opencode/files/docs/APCHASE-HANDOFF.md`):**
  item 5 verbatim — "Next shuttle home after last class -
  Effort M, static dated schedule only, special-case continuous
  peak loop." (line 106, section "Muse brainstorm (APSpace
  browsing) - 2026-12-10", method line 100: "browsed logged-in
  APSpace read-only"). Merged shortlist keeps "shuttle" as a
  later item (lines 127-129); fall-through after lecturer NO-GO
  re-lists it (lines 185, 191, 196: "Next: shuttle scoping
  (fall-through), then emergency hotline."). This spike confirms
  the logged-in surface exists (the `bus-shuttle-services`
  page) but overturns "static only" (§4.3) and narrows the
  peak loop (§4.2).
- **"Location changes" reject — distinguished.** Standing
  requirements list "No fees, APCard, payments, **location
  changes**, iConsult, QR scanner…" (handoff line 61), mirrored
  in `docs/superpowers/specs/2026-12-08-apchase-polish-design.md:17`:
  "No fees, APCard, payments, location changes, iConsult or
  attendance coercion." In context both lists govern not copying
  APSpace mutation surfaces in the polish/Android scope — fees,
  payments, and changing one's registered location/record.
  Showing public shuttle times and storing a device-local stop
  preference mutates no student record and moves no location
  data server-side; it is display-only, like the saved-intake
  list. The reject does not cover this slice, but the slice
  must still avoid the adjacent surfaces: no residence-pass /
  travel-pass purchase flow, no location editing (§8).
- **Repo specs:** no spec mentions shuttle/bus/transport
  schedules (search §2.1). Break-banner design explicitly
  refuses bundled calendars ("No bundled APU/Malaysia holiday
  list", `2026-12-10-break-banner-design.md` goals) — its
  derived-only stance is precedent against bundling a shuttle
  table as a second maintained calendar (§5).

## 4. Public source spike (unauthenticated, 2026-12-12)

### 4.1 Official HTML page — Campus Connect landing

`GET https://apu.edu.my/shuttle-services-campus-connect` →
200, `text/html`, `Last-Modified: Thu, 10 Dec 2026 15:49:19
GMT` (probe header). Title "Shuttle Services (Campus
Connect)". Body as published (structure/claims only):

- Residence students: complimentary shuttle, Residence Pass
  shown to driver; non-residents: monthly travel pass via
  cashier. Systems: distinct routes named Parkhill, Fortune
  Park, City of Green / Maple / Bayu Jalil, M Vertica /
  Bloomsvale / Harmony / Kuchai Sentral / D'IVO (pass
  marketing copy — v1 shows none of this, §8).
- LRT service: "complimentary shuttle service is provided
  FROM/TO Bukit Jalil LRT Station for all APU students using
  LRT"; Student ID shown to driver.
- Fixed trips, first-come-first-served, "When the bus is
  full, it will depart", no seat guarantee; at peak/traffic
  buses "may not be able to arrive or depart following the
  published schedules"; designated stops only.
- Download link (verbatim label): "Download the APU Campus
  Connect Schedule (**Effective from 1 December 2026**)" →
  `https://publicwebsite-media.apu.edu.my/assets/2026-11/2026Dec_APU-SHUTTLE-SERVICES.pdf`.

### 4.2 PDFs — dated snapshots, Mon–Fri only, one continuous note

Probed PDFs (temp downloads only; pages/text-line counts are
structure evidence):

| PDF | Effective / Version (printed) | Pages | Day coverage | Notes |
|---|---|---|---|---|
| `2026Dec_APU-SHUTTLE-SERVICES.pdf` (linked from §4.1) | `V1_20261201 (Effective from 1 December 2026)` ×7 | 5 | "Monday - Friday (Estimated Departure Time)" tables only; `Saturday`/`Sunday` keyword hits **0** | "subject to change without prior notice" ×7; "Please visit https://apspace.apu.edu.my for latest schedule"; estimated/traffic disclaimer |
| `2026Jan_APU-SHUTTLE-SERVICES.pdf` (search-indexed sibling) | `V1_20260120 (Effective from 20 January 2026)` ×4 | 4 | Same Mon–Fri only; Sat/Sun hits **0** | Same disclaimers; fewer route tables than Dec (stops added by Dec) |
| Year-end exception (`APU-SHUTTLE-SERVICES-WEF-20251222-YEAR-END.pdf`, search excerpt only — not fetched) | Effective 22 Dec 2025; reduced hourly pattern for 22–24, 29–31 Dec 2025 & 2 Jan 2026 | — | Mon–Fri reduced hours | Proves holiday exception sets exist as separate dated PDFs |

Direction headings in Dec PDF (abbreviated): `LRT → APU /
APU → LRT`, `F.PARK`, `City of Green`, `UniStay`, `BV / HM`
(Bloomsvale/Harmony combined line), `JALIL`, `M Vertica`,
`KS`, `DV`, `MAPLE`, `PH`, plus `APU → MOSQUE / MOSQUE → APU`
("FRIDAY PRAYER"). Jan PDF lacks the `JALIL`/`PH`-style later
additions (11 direction lines vs Dec's 13) — stops are added
between reissues, so any transcription rots (§5). Dec PDF's
`UniStay` label has no same-named stop in the API probe (§4.4);
v1 must use API names only and never guess a PDF↔API mapping.

The single continuous-pattern note (identical in Dec p.1 and
Jan p.1, assembled from column-split extraction):
"During the peak times between **7.30am and 8.45am** the buses
will go on a **continuous pattern** to cover the route and
**will not follow a schedule**." It sits in the LRT section
whose morning peak is inbound (`LRT → APU`). No headway
number, no evening window, and no other route carries this
note (keyword `continuous` hits = 1 per PDF). The API still
enumerates nominal ~5-minute inbound times inside that window
(first samples `07:30, 07:35, 07:40`), i.e. the API lists
walk-up frequencies the PDF declines to promise as departures.

### 4.3 APSpace bundle — guarded page, unauthenticated data calls

Landing `GET https://apspace.apu.edu.my/` → 200, 2,568 bytes;
scripts `runtime.8f9b87866124ea30.js`,
`polyfills.7721c0b548d99648.js`,
`main.0caa4a4148aae0d2.js` (1,273,333 bytes) — **hashes
unchanged** since the 2026-12-10 announcements spike, so its
method applies unchanged.

Route table in `main.js` includes verbatim `bus-shuttle-services`
with `canActivate:[ze.a]` (token guard → `/login`), roles
Student|Lecturer|Admin, lazy chunks `3530`+`8413`
(`BusShuttleServicesPageModule`). Chunk `3530` is a date
library (no shuttle logic). Chunk `8413.…js` (31,452 bytes,
page title " Bus Shuttle Services ") behaviour, field/path
names only:

- `ws.get("/transix-v2/locations", {auth:!1, caching})` and
  `ws.get("/transix-v2/schedule/active", {auth:!1, caching})`.
  `auth:!1` is the explicit no-Bearer opt-out (§2.4 of lecturer
  spec: generic `ws.get` defaults Bearer) — **both data calls
  are unauthenticated by construction in the official client**,
  even though the page route itself is guarded client-side.
- Response consumed as `setDetails` with `applicable_from`,
  `applicable_to`, `default`, `trips`; each trip:
  `day`, `time`, `trip_from.name`, `trip_to.name` (full
  location objects embedded). Display logic: if `time` has no
  space it is treated as a `Date` and reformatted
  `HH:mm (GMT+8)` via the `bus` time pipe; `checkPassedTime`
  compares `HH:mm` strings; the `minutesLeft` pipe renders
  "in N hours/mins". **The client discards the date part of
  `time` and compares time-of-day** — load-bearing for §7.2.
- Day filter values `["mon-fri","sat","sun","friday only"]`;
  `getTodayDay()`: Sun→`sun`, Mon–Fri→`mon-fri`, Sat→`sat`.
  Selecting From/To `Mosque` forces `tripDay = "friday only"`
  and disables day filter. Persisted settings keys
  `tripFrom`/`tripTo` (and legacy `busFirstLocation`/
  `busSecondLocation` in `main.js`) — APSpace itself remembers
  the user's stops; a device-local stop preference (§7.3)
  mirrors expected UX.
- Empty state copy in chunk: "No Upcoming Trips Available!" /
  "Bus trips has completed for today. Toggle Show All to view
  all trips." — APSpace's own no-more-today honesty pattern.
- No vehicle-position/GPS/watch endpoint exists in the chunk:
  the only GETs are locations + schedule/active. (An Atlassian
  KB snippet claiming "real-time" bus tracking was seen in
  search results; bundle code contradicts it for this page.
  Live tracking stays out of scope, §8.)

### 4.4 Endpoint probes — shape, dates, routes (2026-12-12)

| Candidate | Auth behaviour (unauth probe) | Structure (retained evidence) |
|---|---|---|
| `GET https://api.apiit.edu.my/transix-v2/locations` | **200**, `application/json`, 3,391 bytes, no auth headers sent | Array, **15** locations. Item keys `address,color,contact_number,id,latitude,longitude,name,pickup_latitude,pickup_longitude,type`. Names: LRT - Bukit Jalil, Mosque, APU, M Vertica, City of Green, Bloomsvale, Fortune Park, Kuchai Sentral, Kingston Hotel, Harmony, Maple, D'IVO, Parkhill, Fortune Park (One South Only), Bayu Jalil. v1 does not need this endpoint (§7.1). |
| `GET https://api.apiit.edu.my/transix-v2/schedule/active` | **200**, `application/json`, 175,604 bytes, no auth headers sent | Object keys `active,applicable_from,applicable_to,default,id,name,trips`. `id 175`, `name "WEF 01 December 2026"`, `active true`, `default true`, **`applicable_from "2026-12-01T00:00:00"`, `applicable_to null`**, **258 trips**. Trip keys `bus_assigned,day,id,schedule_set_id,time,trip_from,trip_to`. |
| Trip `time` values | — | All 258 are ISO datetimes `…T HH:mm:00+08:00` whose **date part was `2026-12-10` for every trip on the 2026-12-12 probe** (not probe-day). Semantics are time-of-day (§4.3 client behaviour). `bus_assigned` (plate-like strings/`NA`) must never be parsed or shown. |
| Day values in active set | — | Distinct: `mon-fri` (256 trips), `friday only` (2 trips). **No `sat`/`sun` trips in the active set**, despite the UI offering those filters. |
| Directed routes | — | **27** directed `from → to` pairs. Every `mon-fri` route is `X → APU` (to-campus) or `APU → X` (home) for X ∈ {LRT - Bukit Jalil, Fortune Park, City of Green, Kingston Hotel, Bloomsvale, Harmony, M Vertica, Parkhill, Bayu Jalil, D'IVO, Kuchai Sentral, Maple}; plus inbound-only `Fortune Park (One South Only) → APU`; plus `friday only` `APU → Mosque` (sample `12:30`) and `Mosque → APU` (sample `14:10`). |
| Home-direction samples (first/last, proof of shape only) | — | `APU → LRT - Bukit Jalil`: n=39, first `10:35`, last `21:45`. `APU → City of Green`: n=15, last `21:45`. `APU → Fortune Park`: n=18, last `19:15`. `APU → M Vertica`: n=7, last `18:45`. `APU → Kuchai Sentral / D'IVO / Maple`: n=4 each, last `18:30`. Inbound `LRT → APU`: n=51, first `07:30` at 5-minute steps (§4.2 window). Most `APU → X` first departures are late morning (≥10:30) — a morning last-class end can legitimately answer with a midday shuttle. |

**Cross-source agreement.** HTML link label, Dec PDF version
line, and API set name all say effective **1 December 2026**.
The PDF points to APSpace for the latest schedule; the API is
what APSpace reads. The API is therefore the maintained
source and the PDF a dated snapshot of (approximately) the
same set — with the §4.2 caveat that PDF tables abbreviate /
combine stops and omit in-window inbound times, so the two
must never be row-merged or hand-reconciled in code.

### 4.5 Structure synthesis for design

- **Routes / "home"**: home is not one stop. The reusable home
  direction is `APU → <residence-or-LRT stop>`; the student
  chooses the stop (§7.3). LRT - Bukit Jalil is the commuter
  default candidate but must not be auto-assumed for residence
  students.
- **Direction asymmetry**: almost symmetric in stop pairs,
  but counts/times are not mirror images, and
  `Fortune Park (One South Only)` is inbound-only. Never
  derive home times by reversing inbound times.
- **Day types**: `mon-fri` every weekday Mon–Fri (including
  Friday); `friday only` is exclusively the Mosque prayer pair
  and is excluded from home selection. Weekends: no service
  published in the active set or either PDF.
- **Fixed vs continuous**: home direction is fully enumerated
  fixed trips in both PDF and API. The only continuous window
  is inbound LRT 07:30–08:45 with no stated headway. No
  headway arithmetic is licensed by any source (§7.2).
- **Validity**: sets carry `applicable_from` (+ version/name);
  current set's `applicable_to` is `null` (open-ended until
  superseded), `default/active = true`. HTML/PDF carry only
  "Effective from" + version, no end date.

## 5. Freshness / maintenance analysis

Observed cadence: Jan 2026 set (`V1_20260120`) → Dec 2026 set
(`V1_20261201`, more stops) → plus a year-end-2025 exception
set on dated days only (§4.2). Sets are reissued wholesale;
mid-set changes are explicitly possible ("subject to change
without prior notice", HTML + every PDF page). Between terms,
empty timetable weeks already hide the card (§7.5); break-week
shuttle reductions, when APU publishes them as a new active
set, are picked up automatically by refetch.

| Option | Burden / honesty judgement |
|---|---|
| Bundled static Kotlin table (258 trips, dated window) | **Rejected.** Transcription must be re-done per reissue (Jan→Dec added stops; PDF abbreviations don't map 1:1 to API names); a missed reissue silently serves wrong times until expiry — the precise stranded-student harm §10 guards against. Duplicates a live official source. |
| Bundled JSON asset | **Rejected**, same rot plus an expiry story still requiring an app release per reissue. Break-banner precedent already refuses a second bundled calendar (§3). |
| Remote fetch of `/transix-v2/schedule/active` (chosen) | **Accepted with conditions.** APU maintains one active set; `applicable_from`/`name` give attributable freshness; failure mode is hide-card (§7.5), never stale-as-current. Contract risk (path/host changes) is real but bounded: same host as timetable/exams, `auth:!1` explicit in the official client, and §6 trigger 2 flips to NO-GO if it changes. This is the slice's one new endpoint dependency — justified because no existing endpoint carries shuttle data (§2.1), unlike the lowest-attendance slice which correctly added none over already-loaded data. |

Honest expiry behaviour (pinned in §7.1/§7.5): show the
effective date on every visible state; refetch on Today load;
in-memory session cache only; fetch failure, parse failure,
or out-of-window set ⇒ card hidden. Cached times are never
presented as "next shuttle" after a failed refresh.

## 6. NO-GO triggers — what flips the verdict

Build stops (verdict → NO-GO, no partial ship) if any holds:

1. **Device mismatch.** The §9 Tab A cross-check at recorded
   wall-clock disagrees with the live APSpace Bus Shuttle
   Services page for the same stop/day (app answer ≠ page
   answer), indicating wrong day-type, timezone, or date-part
   handling that unit tests with synthetic rows cannot excuse.
2. **Contract change.** `/transix-v2/schedule/active` stops
   returning 200 unauthenticated, requires Bearer/`x-api-key`/
   a version header APChase does not send, or renames
   `day`/`time`/`trip_from`/`trip_to`/`applicable_*` such that
   the §7.1 parser cannot be kept to the probed shape.
3. **Last-class parsing fails on real data.** Weekday-matched
   `TimetableClass.time` end strings prove unparseable or
   ambiguous on the Tab A profile's real timetable (vs the
   Rust `parse_class_time_range` grammar). Fix would require
   a Rust `DailySnapshot` change — a re-scope requiring fresh
   approval, not an in-slice fallback to `todayClasses`.
4. **Stale set served as active.** Probe/device check finds
   the endpoint returning an expired/superseded set (HTML page
   advertising a newer effective date than the API set) with
   no `applicable_to` signal to detect it. §7.5's
   out-of-window hide only works if the set can be trusted to
   flip when APU republishes.

What would change the verdict the other way (straight GO, no
conditions): APU publishing a versioned/stable public contract
for the active set. What would revive a rejected static variant:
nothing short of APU withdrawing the API while continuing
dated PDFs — and even then only with per-term reissue labour
accepted explicitly (§5).

## 7. Smallest slice (if built)

### 7.1 Data representation — live active set, parsed narrowly

- One GET per Today load:
  `https://api.apiit.edu.my/transix-v2/schedule/active` via
  `HttpTransport.get` (20s), **no auth headers**. `/locations`
  is not called in v1 (picker options derive from trips).
- Parse with `org.json` (existing stack, §2.4). Retain only:
  - Set: `applicable_from` (LocalDate), `applicable_to`
    (LocalDate?, may be null), `name` (display fallback only).
    Ignored: `id`, `active`, `default`, `bus_assigned`.
  - Trip: `day` (String), `time` → **LocalTime** (HH:mm at
    `+08:00`; date part discarded per §4.3/§4.4 — never
    compare full instants), `trip_from.name`, `trip_to.name`.
    Ignored: addresses, colours, contacts, lat/lng, ids.
    Any trip with unparseable time/name is skipped; a set with
    zero usable trips is treated as fetch failure (hidden).
- Usability window: usable iff `applicable_from <= today(APU)`
  and (`applicable_to == null` or `today <= applicable_to`).
  Otherwise hidden (§7.5). No disk persistence of trips;
  in-memory cache for the session only, replaced wholesale on
  each successful fetch (AttendanceRepository `@Volatile
  cached` pattern). Picker stop list = distinct `trip_to`
  where `trip_from == "APU"` and `day == "mon-fri"` and
  `trip_to != "Mosque"`, sorted by name — derived from the
  same payload, so a removed stop cannot be selected and a
  saved stop that vanishes lands in the §7.4 not-served state.

### 7.2 Next-shuttle algorithm (pure selector)

Inputs: today's full class end times (LocalTime set, §2.2
weekday-row derivation), `now` LocalTime (APU_ZONE), APU
weekday → day-type (`Mon–Fri → "mon-fri"`, `Sat → "sat"`,
`Sun → "sun"`), saved destination stop, usable trip list.

1. If no parseable class end today → Hidden (no last class).
2. `lastClassEnd = max(ends)`.
   `threshold = max(lastClassEnd, now)` — a departure at
   exactly the threshold counts (`>=`); a bus that left
   before `now` is never offered even if it was >=
   `lastClassEnd`.
3. Candidates: usable trips with `day == today's day-type`,
   `trip_from.name == "APU"`, `trip_to.name == savedStop`.
   (`friday only` trips can never match: day-type is never
   `"friday only"` and Mosque is never a picker stop.)
4. No candidates at all → `StopNotServed` state (§7.4).
   Candidates exist but all `< threshold` → `NoShuttleAfterLast`.
   Else `Next(min candidate time >= threshold)`.
5. **No headway synthesis.** Inside the inbound 07:30–08:45
   continuous window the selector simply never answers,
   because v1 home trips start `APU → …` and the first such
   departures are late-morning enumerations (§4.4). If a
   future to-campus slice is ever scoped, that window must
   render as continuous/walk-up copy, never a computed time.

### 7.3 Destination preference + picker (smallest honest form)

- One device-local preference: saved stop **name** (String),
  plain `SharedPreferences` following `SavedLookupStore`
  (§2.4). No default: unset renders the choose-stop state
  (§7.4) — auto-defaulting LRT would mislead residence
  students whose home is a hostel stop.
- Picker: `BoardAction("Choose stop")` opens a simple
  `Dialog` (SignResultDialog precedent, §2.3) listing §7.1
  picker stops as `BoardRow`s; tap saves + closes. No new
  nav destination, no bottom sheet invention beyond the
  existing dialog form. Builder pins exact dialog chrome in
  the plan; the stop list itself is data-derived, never
  hard-coded.
- Cleared on switch-student beside
  `studentLookupViewModel.clear()` (`AppNavigation.kt:274,322`).
  Sign-out does **not** clear it (device preference, public
  tier; signed-out Today must still work, §2.4).

### 7.4 Rendering placement + exact copy

Placement: unnumbered `BoardSection(title = "Shuttle home")`
immediately after Today's classes (`02`), before Next exam
(`03`) (§2.3). Public tier: visible signed-out exactly as
signed-in (data is unauthenticated, §4.3).

| State | Exact rendered copy (placeholders `<…>` filled) |
|---|---|
| Next found | Value line: `<HH:mm> to <Dest>` (e.g. `17:30 to LRT - Bukit Jalil`). Detail line: `After your last class at <HH:mm>`. Attribution line (below). |
| No shuttle after last class | `BoardEmpty`: `No shuttle to <Dest> after your last class today.` Attribution line still shown. |
| Saved stop not served in current schedule | `BoardEmpty`: `No shuttle service to <Dest> in the current schedule.` Attribution line still shown. |
| No stop chosen yet | Body: `Choose your stop to see the next shuttle home.` + `BoardAction`: `Choose stop`. |
| Change stop (all visible states except no-stop) | Footer action: `BoardAction`: `Change stop`. |
| Attribution (every visible state with shuttle data) | `Schedule effective <d MMMM yyyy> · APU Campus Connect. Times are estimated and buses can depart when full.` (date from `applicable_from`, Locale.ENGLISH; current set renders `1 December 2026`.) |

All times `HH:mm` 24-hour APU time (Today `TimeFormat`
precedent). No deep link in v1 (no `openUrl` precedent, §2.3);
the attribution names the source in words.

### 7.5 Visibility matrix (hidden vs shown)

Hidden (no card, no copy) when any holds — mirroring
`BreakSignals.suppressesNotice` (`BreakBanner.kt:28`):

- timetable loading, stale, offline, or error; or no timetable
  data loaded (last class unknowable);
- no classes today by §2.2 derivation (incl. break weeks and
  Mon–Fri no-class days — the break banner already covers
  the messaging; shuttle adds nothing);
- shuttle fetch/parse failed, zero usable trips, or set
  outside its usable window (§7.1) — never show cached times;
- today is Sat/Sun **and** the active set has no trips for
  that day-type **and** no classes today (covered by the
  no-classes rule; Sat/Sun *with* classes shows
  `NoShuttleAfterLast`, §7.2 step 4 — truthful, since no
  weekend service is published).

Shown: fresh timetable + classes today + usable set, in one
of the four §7.4 copy states. Expired-window sets hide even
if trips parse (no end-date ⇒ open-ended is usable only while
`applicable_from <= today`, §7.1).

## 8. Explicitly out of scope

- Live tracking / GPS / "real-time" bus position (no such
  endpoint in the bundle, §4.3); maps, directions, walking
  routes, stop addresses/coords display.
- To-campus shuttles (`X → APU`) in v1, including the inbound
  continuous peak (§7.2 step 5); any headway arithmetic.
- Non-home routes: Mosque prayer trips, inbound-only
  `Fortune Park (One South Only)`, Friday-only anything.
- Notifications/reminders/alerts for departures (standing
  non-goal precedent); seat/pass purchase flows (Residence
  Pass, monthly travel pass, §4.1); `bus_assigned` plates.
- Opening APSpace / the PDF from the app (no URL intent in v1).
- Any Rust/engine change (Kotlin-only slice over
  `TimetableClass` rows, §2.2); any bundled timetable data (§5).

## 9. Test plan

Pure selector (synthetic trips/stops only, fixed clocks):

1. Before first departure: last class 09:00, first home trip
   10:35 ⇒ `Next(10:35)`.
2. Mid-day: last class 13:00, trips 11:30/14:30 ⇒ `Next(14:30)`.
3. After last departure: last class 20:00, last trip 19:15 ⇒
   `NoShuttleAfterLast`.
4. Exact boundary: `lastClassEnd == trip time` ⇒ that trip.
5. `now` past a candidate that is after `lastClassEnd`
   (threshold = now) ⇒ following trip, never the departed one.
6. Finished-class inclusion: all today ends < now (todayClasses
   would be empty) ⇒ still `Next` from full-row derivation.
7. Peak window: inbound-styled 07:30–08:45 trips present in
   fixture ⇒ never selected for home; `APU → LRT` morning
   answers the first enumerated trip only.
8. Friday: `friday only` Mosque trips in fixture ⇒ excluded;
   `mon-fri` trips apply.
9. Weekend: Sat with classes, no `sat` trips ⇒
   `NoShuttleAfterLast`; Sun no classes ⇒ Hidden.
10. No-classes day / unparseable ends ⇒ Hidden.
11. Expired window (`applicable_to < today`) and future set
    (`applicable_from > today`) ⇒ Hidden.
12. Saved stop absent from trips ⇒ `StopNotServed`; stop
    picker derivation excludes Mosque + inbound-only stops.
13. Date-part irrelevance: trip datetimes dated yesterday ⇒
    same LocalTime answer (pins §4.4 semantics).
14. Repository parse: nested trip objects reduced to
    name/day/LocalTime; `bus_assigned`/coords ignored;
    malformed JSON ⇒ failure ⇒ Hidden path.

Compose (exact §7.4 strings): next-found, no-shuttle-after,
not-served, no-stop-chosen states render verbatim incl.
attribution date formatting; hidden matrix (§7.5: loading,
stale, offline, error, no-data, fetch-fail, expired) renders
no card; numbering 01–04 byte-identical with/without card,
signed-in and signed-out; picker dialog lists only derived
stops and saving updates the card without a timetable refetch.

Device (Tab A, user-time-dependent — record wall-clock):
with the tablet's real profile timetable, note (a) device
wall-clock APU time, (b) derived last class end, (c) app's
next-shuttle answer; same stop/day in APSpace Bus Shuttle
Services (user-supervised, own login) and the official page's
PDF effective date — all three must agree (§6 trigger 1).
Also verify the day type the check runs on (weekday vs
weekend expectation per §7.5) and the signed-out Today
appearance. No sign-in is performed by the agent; the APSpace
comparison is the user's own supervised browsing, as in prior
probes.

## 10. Risks

- **Wrong-data stranding (highest).** An estimated, full-departure
  service answered confidently could leave a student behind.
  Mitigations pinned: threshold includes `now`, effective-date
  attribution on every state, "buses can depart when full"
  copy, hide-on-any-freshness-failure, no cached times (§7).
  Residual risk remains and is why the device cross-check
  (§9) gates ship.
- **Silent mid-term change.** "Subject to change without prior
  notice" (§4.2): APU can reissue the active set mid-term.
  Refetch-on-load bounds exposure to one Today open; the
  attribution date makes a stale view detectable in support
  reports. No push channel exists to warn devices.
- **Exception-day sets.** Year-end/holiday reductions may
  publish as PDF-only exceptions (Dec 2025 precedent) while
  the API set is unchanged — the app would show normal-term
  times. Mitigation: none available in v1 beyond attribution
  copy; flagged as known residual risk, revisit if APU flips
  the API for exceptions (detectable via `name`/`id` change).
- **Route/stop churn.** Stops added/renamed between reissues
  (Jan→Dec, §4.2); saved stop may vanish (`StopNotServed`,
  §7.4) or a PDF-only stop (UniStay) may never appear in API
  names. Never guess mappings; picker is data-derived.
- **API contract drift.** Path/field renames or auth flip
  (§6 trigger 2). Parser is narrow (4 trip fields) to minimise
  breakage; failure is hidden-card, not crash, via
  `runCatching` parse precedent (§2.4).
- **Maintenance burden.** Residual: one narrow GET client +
  selector + picker. No timetable data to reissue per term.
  Cost is code maintenance only; if APU retires Transix, the
  card hides forever and the slice should be removed.

## 11. Effort + decisions left to the builder

**Effort L** (revised from brainstorm M): repository+parser
(~1 file), pure selector (~1 file), stop store + picker
dialog, Today card + ViewModel wiring, unit/Compose tests,
Tab A cross-check. No Rust, no new dependency, no new
endpoint beyond the one probed GET.

Left to the implementation plan (must pin, must not invent
schedule data): picker dialog chrome within Board/Dialog
precedents; ViewModel wiring shape (Today observes shuttle
state alongside timetable state, following the
lowest-attendance observation pattern); whether refetch is
Today-load-only or also pull-to-refresh (recommend both —
pull already exists, `TodayScreen.kt` PullToRefreshBox);
exact `runCatching` boundaries so parse failure can never
crash Today.