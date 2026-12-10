# APChase lecturer contact sheet — design spec

Date: 2026-12-12
Scope: design scoping + public endpoint spike for the proposed
"tap lecturer name → staff sheet (email/office/phone)" slice in
`C:\Users\popob\Desktop\Projects\apu-tui` at HEAD `961442c`.
This file is the only file written. No app/Rust source was edited, no
Gradle was run, no phone/tablet was touched, nothing was signed into,
and no credential, token, API key, cookie, or session value was used,
read, or extracted. Public probes were status/shape/field-name/count
only; no staff names, emails, phones, or other record values were
retained — campus-file analysis below is aggregates over keys and
format classes only.

## Verdict: GO-WITH-CONDITIONS

Build only the narrow slice in §7, and only after the single
user-supervised authenticated probe in §6 passes. The public evidence
proves an honest published source exists: APSpace's own staff
directory reads `GET /staff/listing` on `https://api.apiit.edu.my`
(guarded `/staffs` route; template-consumed fields `FULLNAME, TITLE,
EMAIL, LOCATION, EXTENSION, DEPARTMENT…`), and that endpoint answers
**401 unauthenticated** — exactly the brainstorm's "endpoint likely
authenticated" premise. It also proves a structured staff key already
rides in the public campus file (`LECTID`, `SAMACCOUNTNAME` beside
`NAME` on every row) which the app currently drops. What the public
evidence cannot prove is the join: whether the existing APChase
Bearer token is accepted, and whether timetable lecturer strings
(`NAME` in the campus file; free text in the personal timetable)
resolve **exactly and uniquely** to directory records. If the probe
shows either join failing — or the captured listing fields prove
name-only with no contact channels — the verdict flips to **NO-GO**
(§5 gives the exact triggers). The "staff listing" page the user
recalled seeing in APSpace is confirmed in the public bundle under
the name **Staff Directory** (§4.1 lead verification); that discovery
is what makes this GO-WITH-CONDITIONS rather than NO-GO, because
the endpoint exists and its template fields look like contact data. No contact detail may ever be guessed or derived
from a name in any branch — no slug-built emails, no invented
rooms/phones.

This is distinct from the APSpace **Emergency Hotline** dashboard
button (handoff shortlist item 8, §3): static tap-to-dial numbers,
not staff-directory data. The two must not be conflated, and neither
the hotline nor the switchboard number in §2.4 is a per-person phone.

## 1. What was checked (method)

1. Repo code searched for `lecturer`, `LECTID`, `SAMACCOUNTNAME`,
   clickable rows, intents, and sheet/dialog components across
   `crates/`, `android/app/src`, and `docs/`.
2. Prior docs read: handoff brainstorm lines (§3) and every spec
   under `docs/superpowers/`.
3. Public surface probed unauthenticated from this laptop only,
   following `docs/superpowers/research/2026-12-10-announcements-spike.md`:
   `https://apspace.apu.edu.my/` landing (hash **unchanged** since
   that spike), `main.js`, and the staff-directory lazy chunks from
   the runtime chunk map; plus headers-only or one-to-two bounded
   GET shape probes per candidate on `api.apiit.edu.my` and the
   public S3 campus file. No form submission, no auth bypass, no
   enumeration scraping. Response bodies were reduced in-script to
   status, byte length, top-level/item **key names**, item counts,
   and aggregate key-presence/format counts. No record values were
   output or retained.
4. Authenticated shape inferred from (a) the APSpace JS service
   definitions and (b) the app's existing auth code. No
   authenticated call was made.

## 2. Repo evidence

### 2.1 Lecturer data provenance — a name string, nothing else

| Stage | Evidence | Location |
|---|---|---|
| Personal timetable endpoint (public print) | `TIMETABLE_ENDPOINT = https://api.apiit.edu.my/timetable-print/index.php`; URL `?Week=&Intake=&Intake_Group=&print_request=print_tt`, portal headers only, no token | `crates/apu-core/src/portal.rs:27,172-176` |
| Personal row type | `ClassRow { date, time, room, loc, module, lecturer: String, weekday }` — lecturer is a non-optional display string | `crates/apu-core/src/portal.rs:31-39` |
| Personal parsing | 6-cell table rows; header gate requires `date`+`time`+`lecturer` (+`classroom`\|`room`); cell text only entity/nbsp/newline-cleaned and trimmed; `lecturer: cells[5]` verbatim | `crates/apu-core/src/portal.rs:498-502,536-543,577-585` |
| Today derivation | `ClassEvent.lecturer: String` (`daily.rs:24-31`); `parse_class_event` clones `class.lecturer` unchanged (`daily.rs:113-124`); `build_daily_snapshot` produces `next_class`/`today_classes` (`daily.rs:50-51,58ff`); engine `next_class` → cached-or-refreshed timetable → `next_class_from_rows` → `build_daily_snapshot` | `crates/apu-core/src/engine.rs:152-186` |
| Campus raw row | `ScheduledClass` deserialises `INTAKE, MODID, MODULE_NAME, DAY, LOCATION, ROOM, LECTURER` **alias `NAME`**, `TIME_FROM/TO(_ISO)` — unknown JSON keys are silently ignored, so raw `LECTID`/`SAMACCOUNTNAME` (present in the file, §4.3) never enter the app | `crates/apu-core/src/portal.rs:58-86` (`:73-74` alias) |
| Campus fetch | Public S3 `CAMPUS_URL = https://s3-ap-southeast-1.amazonaws.com/open-ws/weektimetable`, weekly cache file | `crates/apu-core/src/portal.rs:26,277-345` |
| Campus room index | `RoomDayClass.lecturer` (`campus.rs:111-117`); missing lecturer becomes `"TBA"` (`campus.rs:351`); `RoomStatus::OccupiedNow.lecturer` clones it (`campus.rs:124-130,463`) | `crates/apu-core/src/campus.rs:116,129,351,463` |
| UniFFI surface | `TimetableClass.lecturer` (`apu.udl:26-32`, `lib.rs:43-49`), `CampusClass.lecturer: String?` (`apu.udl:60-67`, `lib.rs:81-88`), `ClassEvent.lecturer` (`apu.udl:87-92`, `lib.rs:111-116`), `RoomClass/RoomAvailability.lecturer` (`apu.udl:113-126`, `lib.rs:140-154`). No staff-id, email, phone, or office field exists on any dictionary. Repo-wide `LECTID\|SAMACCOUNTNAME\|RefNo\|FULLNAME\|EXTENSION` search over `crates/ android/app/src docs/` = **0 hits** | as cited |
| FFI mapping | Straight field copies (`lib.rs:524,538` timetable, `:607` campus, `:635` event, `:676,683-709` room) — no normalisation, enrichment, or lookup at the seam | `crates/apu-ffi/src/lib.rs:516-542,595-638,670-715` |
| QuickLookup (campus→personal shape) | `CampusClass.toTimetableClass()` maps `lecturer.orEmpty()` (`:351`); date is `""`, weekday from `DAY` | `android/.../profile/QuickLookupViewModel.kt:342-353` |
| Room pane grouping | `Entry.lecturer = klass.lecturer?.trim()?.takeIf{isNotEmpty}` (`:80`); merged `lecturers` are `distinctBy{lowercase}` + sorted for display (`:101-103`) | `android/.../schedule/RoomSchedule.kt:75-104` |
| Display sites | Today next class `BoardRow(leading="Lecturer", value=nextClass.lecturer)` (`TodayScreen.kt:258-259`); Today rows plain `Text(classEvent.lecturer)` (`:299-304`); Timetable trailing `"Lecturer $it"` concatenated into one string (`TimetableScreen.kt:336-340`) and plural `"Lecturers …"` for merged room rows (`:379-381`); QuickLookup plain `Text(classEvent.lecturer)` (`QuickLookupScreen.kt:354-355`); Rooms pane `BoardRow(leading="Lecturer", value=… ?: "Not available")` (`RoomsScreen.kt:246-247`) | as cited |

### 2.2 Name formats in repo fixtures — synthetic only

Every lecturer literal in tests/fixtures is synthetic
(`"Synthetic Lecturer"`, `"Test Lecturer"`, `"TEST LECTURER"`,
`"José — 李雷 …"` for ICS folding). **The repo contains no real
lecturer name sample** — no `DR.`/`TS.`/`MR.`/`MS.` prefix, no
`BIN`/`BINTI` token, no all-caps instance. Real format evidence
comes only from the §4.3 campus aggregate (all-caps, title-prefixed,
multi-token names). The personal-timetable name format is
unobserved: the synthetic-intake probe (§4.3) returned the
"no available information" page with zero class rows, so nothing
about personal-name casing/titles can be claimed from this spike.

### 2.3 Existing lecturer-keyed lookup — none

No map, index, or lookup is keyed by lecturer anywhere. The only
lecturer-aware logic is display deduplication:
`RoomSchedule.kt:101-103` (distinct-by-lowercase for merged room
rows) and the class identity keys that include the lecturer string
(`TimetableViewModel.kt:34`, `TimetableScreen.kt:398-400`,
`IcsCalendarBuilder.kt:144`). A name→record resolver would be the
first lecturer-keyed lookup in the app.

### 2.4 Tap / intent / sheet precedents — display-only rows, no contact intents

- **Rows are display-only by construction.** `BoardRow`
  (`ui/theme/Board.kt:247-296`) has no click parameter and no
  `clickable` modifier; Today, Timetable, and QuickLookup render
  lecturer text with zero `clickable` uses in those files (repo-wide
  `clickable` hits are only `Board.kt:357`, `RoomsScreen.kt:204`,
  `AttendanceScreen.kt:335`, `AppNavigation.kt`).
- **The one tap precedent** is `BoardAction` (`Board.kt:321-374`):
  48dp minimum height (`:353`), `clickable(role = Role.Button)`
  (`:357`), used for the Timetable room chip in `BoardRow`'s
  `actions` slot with a `contentDescription` (`TimetableScreen.kt:345-356`).
  `RoomsScreen`'s room rows are clickable for room selection
  (`RoomsScreen.kt:198-206`) — a room, not a lecturer.
- **No bottom sheet exists.** `ModalBottomSheet`/`BottomSheet`
  search over `android/app/src/main` = 0 hits. The only dialog
  precedent is `SignResultDialog` (`AttendanceScreen.kt:259-266`):
  a `Dialog` wrapping a Board-palette, vertically scrollable column
  (`:268-300`). A lecturer sheet is a new component; §7 reuses
  `BoardRow`/`BoardAction` inside it rather than inventing row UI.
- **No contact-intent precedent.** `ACTION_VIEW`, `ACTION_DIAL`,
  `ACTION_SENDTO`, `mailto:`, `tel:`, `UriHandler`/`openUri`
  search over `android/app/src/main` = **0 hits**. The sole intent
  in the app is the ICS share: `ACTION_SEND` via chooser +
  `FileProvider`, `try/catch → Boolean`
  (`schedule/IcsShareHelper.kt:8-31` full file), fired from a
  `LocalContext.current` lambda in navigation
  (`navigation/AppNavigation.kt:199-210`). Mail/dial intents would
  be first-of-kind and must copy that guard-and-catch shape. There
  is no `openUrl` helper; the only browser surface is the SSO
  WebView in `AuthScreen.kt`.
- **Auth seams a directory call must follow:** Bearer-only against
  `https://api.apiit.edu.my` (`AttendanceRepository.kt:71-86`,
  base `:86`); transport `get(url, headers)` with 20s timeouts
  (`auth/HttpTransport.kt:9-11,29-30`); 401/403 →
  `SessionExpiredException` (`auth/SessionExpired.kt:9,23-27`);
  signed-in = token present (`auth/AuthSession.kt:25-26`), restore
  requires token **and** apiKey (`:18`); token exchange is the same
  `auth.apu.edu.my/token` `{code} → {token, user_id}` APSpace uses
  (`auth/AuthApi.kt:10-22,42`); `x-api-key` is attendix-only
  (`AuthApi.kt:43`) and must not be sent here. Signed-out parity
  is a product promise: "The public features work without signing
  in" (`README.md:17`).

## 3. Prior-docs evidence

- **Handoff brainstorm (outside repo,
  `~/.local/share/opencode/files/docs/APCHASE-HANDOFF.md`):**
  item 4 verbatim substance — "Lecturer tap → staff sheet
  (email/office/phone intents) — Effort M, endpoint likely
  authenticated, slug derivation unreliable." (line 105). Item 8
  is separate — "Emergency hotline tap-to-dial button — Effort S,
  static ACTION_DIAL, two numbers as labelled." (line 109). The
  merged shortlist left lecturer sheet + hotline as later items
  (lines 127-129, 191). This spike confirms the line-105 premise
  on all three counts (Effort M+, §10; authenticated, §4.2; slug
  derivation unreliable, §4.4).
- **Repo docs:** no spec mentions a staff directory, contact
  sheet, or hotline (`directory` hits are filesystem/cache senses,
  e.g. the ICS cache sweep in
  `docs/superpowers/specs/2026-12-10-ics-export-design.md:149`).
  Nothing in `docs/superpowers/` records a staff-directory field,
  sample, or login observation. The dashboard Emergency Hotline
  button is also absent from `main.js` (keyword counts
  `hotline`/`emergency` = 0/0 in the current bundle) — wherever it
  is rendered, it is static shortlist material, not directory data,
  and the switchboard number in §4.1 must never be labelled as it.

## 4. Public endpoint spike (unauthenticated, 2026-12-12)

### 4.1 Bundle surface — APSpace has a guarded Staff Directory

Landing `GET https://apspace.apu.edu.my/` → 200, 2,568 bytes,
`text/html`; scripts `runtime.8f9b87866124ea30.js`,
`polyfills.7721c0b548d99648.js`, `main.0caa4a4148aae0d2.js`
(1,273,333 bytes) — **byte-identical hashes to the 2026-12-10
announcements spike**, so its bundle method applies unchanged.

Route table in `main.js` includes (verbatim names):
`staffs`, `lecturer-timetable`, `profile`. The `staffs` route is
`canActivate:[ze.a]` (the token guard that redirects to `/login`)
with `data:{role: Student|Lecturer|Admin}`, children:
`""` → `StaffDirectoryPageModule` (chunks `8608`+`8592`+`7396`),
`":id"` → `StaffDirectoryInfoPageModule` (chunk `3962`),
`":id/consultations"` → `OpenedSlotsPageModule` (`866`+`8625`).

Service behaviour read from those chunks (field/path names only):

- The generic `ws.get` defaults to `auth:!0` (Bearer from the
  stored session id, `mergeHeaders`) with 4 attempts;
  `auth:!1` is an explicit opt-out used by news, intake listing,
  and lecturer-timetable. Every `/staff/listing` call omits
  `auth:!1`, i.e. **Bearer-authenticated by construction**.
  After login APSpace primes the cache with
  `ws.get("/staff/listing")` for both roles (`cacheApi`).
- Directory list (`common.e04fb860cb4d0384.js`, the `8592` chunk):
  `ws.get(payslip ? "/staff/listing_v2" : "/staff/listing")`,
  then **client-side** weighted search over the full listing
  (keys `FULLNAME` w.2; `CODE, ID, EMAIL, EXTENSION, TITLE` w.1;
  placeholder "Search by Staff Name, Job Title, Extension
  Number…") and client-side department filtering. Clicking a row
  emits that record's `ID` → routes to `/staffs/<ID>`.
- Staff info (`3962.…js`): `ws.get("/staff/listing",
  {caching:"cache-only"})`, photo URL built from `RefNo`.
  Template-consumed fields: `FULLNAME`, `TITLE` (rendered as
  sanitised HTML in APSpace), `EMAIL` as a `mailto:` link with an
  "N/A" fallback, `LOCATION` under the label "Office Location:",
  `EXTENSION` interpolated into the literal text
  `+6 03-8996 1000 (Ext. <EXTENSION>)`, `DEPARTMENT/2/3`, `CODE`.
  The "Contact Number" `tel:` href is the **static switchboard**
  `tel:+60389961000` — the extension is display text, not dialled.
  A "Chat In Teams" button passes `EMAIL` to a Teams launcher
  (APSpace-only surface; APChase must not copy it, §8).
- Consultations (`8625.…js`): `getStaffProfile()` re-fetches
  `/staff/listing` and `find(i => i.ID === staffId)`; the slots
  call is `/iconsult/slots?lecturer_sam_account_name=${staffId}` —
  suggesting (unproven) that listing `ID` may be SAM-like.
- Lecturer timetable: `getLecturerTimetable` calls
  `GET /lecturer-timetable/v2/${id}` with `auth:!1`; fields
  consumed are `module, time, duration, room, location, intakes`
  only — **no contact fields**. The info chunk's
  `lecturer-timetable` component takes inputs `id` and `code`;
  its print button builds
  `timetable-print/index.php?LectID=<code>&Submit=Submit&Week=<date>&print_request=print`
  (query **parameter names** `LectID, Submit, Week,
  print_request`; `printUrl` is the same public print endpoint
  APChase uses, `portal.rs:27`). That `code` is the listing
  record's `CODE` candidate makes campus `LECTID` ↔ listing
  `CODE` the prime Branch-I join hypothesis (§6 P2/I1).
  The v2 endpoint was not probed (needs a staff id this spike
  must not guess); the print variant was probed once with a
  synthetic `LectID` (§4.2): 200, empty page, no contact words.

**User-lead verification ("staff listing" seen in APSpace).**
Searched specifically for staff/listing/directory/lecturer/
employee route names, lazy-chunk names, menu/page labels, and
service method names across `main.js` and chunks `7396`, `8592`
(`common`), `3962`, `8625` — public fetches only:

- Route: `staffs` (guarded, §above); no `staff-listing`,
  `directory`, `employee`, or `contact` route exists. `main.js`
  contains no "Staff Directory"/"Staff Listing" label strings
  (0 hits); the page chunk `7396.…js` carries the title
  **"Staff Directory"**, selector `app-staff-directory`, and
  `openStaffInfo(id)` → `/staffs/${id}`; `3962.…js` is
  `app-staff-directory-info` ("Staff Info").
- Service methods (names only): `cacheApi` (main; primes
  `/staff/listing` for both roles), `doRefresh` +
  `outputStaffId` (common list component; emits record `ID`),
  `getStaffProfile` (8625; find-by-`ID` over `/staff/listing`),
  `openIConsult`/`chatTeams` (3962 info; out of scope, §8).
- Request parameters (**names only**): `/staff/listing` and
  `/staff/listing_v2` are called with ws option keys
  `{caching}` only (`network-only` list, `cache-only` info) —
  **no query parameters in code**; `/lecturer-timetable/v2/{id}`
  path param = component input `id`, option `auth:!1`;
  print variant query `LectID, Submit, Week, print_request`
  (above); `/iconsult/slots` query `lecturer_sam_account_name`.
- Shape probes for the discovered candidates: §4.2 (listing
  401 shape-probed, `listing_v2` HEAD 401, print variant
  synthetic-`LectID` GET 200-empty). The endpoint is
  auth-gated, so per constraints no login/token capture was
  attempted; the remaining step is the user-supervised
  capture protocol in §6.

### 4.2 Endpoint evidence table

| Candidate | Auth behaviour (unauth probe) | Fields (source) | Source |
|---|---|---|---|
| `GET https://api.apiit.edu.my/staff/listing` | **401**, `application/json`, 31 bytes, body keys `{error}` (HEAD + 1 GET shape probe) | Template-consumed, unverified by response: `ID, CODE, RefNo, FULLNAME, TITLE, EMAIL, LOCATION, EXTENSION, DEPARTMENT, DEPARTMENT2, DEPARTMENT3` | `main.js` wrapper default `auth:!0`; `common.…js` list; `3962.…js` info; `8625.…js` find-by-`ID`; user "staff listing" lead verified §4.1 |
| `GET …/staff/listing_v2` | **401** (HEAD only, 31 bytes) | Unknown; payslip branch only | `common.…js` `payslip ? listing_v2 : listing` |
| `GET …/staff/profile` | **401** (HEAD only) | Own-profile for staff role, not a directory lookup — excluded | `main.js` (`/staff/profile` → `ID`) |
| `GET …/lecturer-timetable/v2/{id}` | `auth:!1` in JS; **not probed** (needs staff id) | `module, time, duration, room, location, intakes` — no contacts | `main.js` `getLecturerTimetable` |
| `GET …/apspace/staff` (+ slideshow) | 200 unauth (2026-12-10 spike) | WordPress news posts — not a directory, already rejected | `main.js` news service; announcements spike §4a |
| Campus file `GET s3…/open-ws/weektimetable` | **200** public | 19 item keys incl. `NAME, LECTID, SAMACCOUNTNAME`; **0 items** with any email/phone/office/contact-named key (§4.3) | `portal.rs:26`; probe |
| Timetable-print `…/timetable-print/index.php` | **200** public (synthetic intake → empty page) | Parser-known 6 columns only; no contact column exists in `ClassRow`/parser | `portal.rs:27,498-585`; probe |
| Timetable-print lecturer variant `?LectID=<code>&Week=&print_request=print` | **200** public (synthetic `LectID=TESTCODE` → empty page, 1,545 bytes, no lecturer/email/phone/office words) | Same 6-column print table by parser evidence; no contact fields | `3962.…js` `printSelectedWeek` (params §4.1); probe |
| `GET …/examination/{intake}` | **200**, JSON array, 0 items (synthetic) | `Exam` fields only, no staff/contact (`portal.rs:42-61`) | `portal.rs:28,230-237`; probe |

### 4.3 Known public endpoints — key inventory (values never retained)

**Campus file** (HEAD `content-length 1,259,711`; decoded JSON
19,101,558 bytes): **35,184 rows**, item keys
`CLASS_CODE, COLOR, DATESTAMP, DATESTAMP_ISO, DAY, GROUPING,
INTAKE, LECTID, LOCATION, MODID, MODULE_NAME, NAME, ROOM,
SAMACCOUNTNAME, TIME_FROM, TIME_FROM_ISO, TIME_TO, TIME_TO_ISO`.
The app's `ScheduledClass` consumes only 11 of these (`NAME`
aliased to lecturer); **`LECTID` and `SAMACCOUNTNAME` are present
on 35,184/35,184 rows and are dropped today**. No email, phone,
office, or contact-named key exists on any row — the campus file
can supply a join key, never a contact detail.

Aggregate-only format analysis of that file (distinct values:
**501** each of `LECTID`, `SAMACCOUNTNAME`, upper-trimmed `NAME`;
every mapping `LECTID↔NAME`,
`NAME↔SAMACCOUNTNAME`, `LECTID↔SAMACCOUNTNAME` is **1:1:1 this
week** — zero keys with multiple values, zero blank/`TBA` names):

- `NAME` (501 distinct): all-caps **501/501**; starts with a
  title token (`DR|TS|MR|MS|PROF|IR|…`) 148; contains token
  `BIN` 59; contains token `BINTI` 93; contains `.` 171, `-` 4,
  `'` 4, `@` 7, digits 0; token counts 2→48, 3→139, 4+→314, 1→0.
- `SAMACCOUNTNAME` (501 distinct): contains `.` 378, `_` 7,
  `-`/digits/`@`/space 0; all-lowercase 497, mixed-case 4;
  length ≤8→84, 9–16→378, 17–24→39.
- `LECTID` (501 distinct): alphanumeric 501/501; length ≤4→500,
  5–8→1.
- **Slug equality:** alphanumeric-only `SAMACCOUNTNAME` equals
  the alphanumeric-only `NAME` for **30/501** distinct lecturers,
  and the title-stripped name for only **51/501**. The SAM
  account is an assigned identifier, not a name slug.

Caveats: one week, teaching staff only (the directory also lists
non-teaching staff), and the personal-timetable name format is
still unobserved (§2.2). The 1:1:1 perfection is this week's
campus file, not a directory-wide guarantee.

**Timetable-print** (synthetic `TESTINTAKE`, one GET): 200
`text/html`, 4,247 bytes, table present, "no available
information" present, word `lecturer` present, words
`email`/`phone`/`office` absent. This proves reachability only;
the binding evidence is the parser/struct (§2.1): six display
columns, no contact field can exist without an upstream change.

**Examination** (synthetic intake, one GET): 200, JSON array,
0 items. No staff fields in `Exam` (`portal.rs:42-61`).

### 4.4 Why name→contact derivation is rejected (no guessed addresses built or tested)

Generic failure classes, each grounded in §4.3 formats:

1. **The account name is not derivable from the name.** Empirically
   450/501 SAMs differ from even the title-stripped
   alphanumeric name. Separator choice (378 dot vs 7 underscore
   vs 124 neither), token selection among 4+-token names
   (314/501), initials vs full tokens, and collision suffixes
   are all unknowable from the display string.
2. **Even a correct SAM is not an email.** Appending an assumed
   domain is exactly the prohibited derivation; the domain,
   aliasing, and enablement state are unverified. `EMAIL` may
   only be copied verbatim from a directory record.
3. **Homonyms.** This week's campus names happen to be unique
   (501 names ↔ 501 ids), but the directory covers all staff —
   same-name non-teaching staff, other campuses/departments —
   are unmeasured. A name match that is unique in the campus
   file can be ambiguous in the directory; hence §7's
   ambiguity→show-nothing rule.
4. **Title and particle instability.** 148/501 names carry a
   leading title token (staff gain `DR.` etc.); `BIN`/`BINTI`
   patronymic tokens (59/93) change identity if dropped or
   reordered; transliteration/diacritic variants exist in the
   app's own test corpus (`IcsCalendarBuilderTest.kt` long
   unicode lecturer). String-similarity matching would silently
   pick the wrong person — hence exact-match-only.
5. **Missing/placeholder values.** The campus pipeline itself
   manufactures `"TBA"` (`campus.rs:351`) and the personal
   parser yields `""` (`QuickLookupViewModel.kt:351`); tapping
   either must resolve to nothing, never to a lookup.
6. **Office/phone have no name-derived form at all.** `LOCATION`
   is a free-text office string and `EXTENSION` an assigned
   switchboard extension (§4.1); neither is computable, and the
   only honest phone is the published switchboard + extension
   display, never a constructed per-person number.

## 5. Anti-bloat judgement

- **Slug/derived contacts = rejected outright.** §4.4 proves the
  SAM is not a slug (51/501) and the hard rule forbids the rest.
  Any future proposal that builds `sam@…`, initials, or
  token-subset guesses is a NO-GO on sight, whatever the probe says.
- **The directory endpoint is a candidate, unproven join.**
  `/staff/listing` is per-signed-in-user (401 unauthenticated,
  Bearer by construction, guarded route), carries the exact
  brainstorm fields, and APSpace itself primes it after login.
  But it returns the **whole staff directory** client-side —
  APSpace downloads everyone to show one person. APChase may
  only borrow it under §7.5's extract-and-discard discipline,
  and only if the probe proves an exact join. That is the shape
  the brainstorm described; selectivity of the *join* is what
  remains unproven unauthenticated.
- Therefore: **GO-WITH-CONDITIONS**. The default if the §6 probe
  cannot show an exact unique join is **NO-GO**, not a softer launch.

NO-GO triggers (any one flips the verdict):

1. The APChase Bearer token (existing SSO exchange,
   `AuthApi.kt:42`) is rejected by `/staff/listing` in the probe
   (401/403), or the endpoint works only via `listing_v2`, an
   `x-api-key`, or a device-token path APChase does not have.
2. **Neither** join path achieves 100% unique resolution on the
   probe sample (§6 P2): (N) no exact name-normalisation variant
   (trim/collapse/upper, optionally +strip leading title) maps
   every distinct personal-timetable lecturer to exactly one
   `FULLNAME`, or any maps to more than one; **and** (I) neither
   campus `LECTID` nor upper-cased `SAMACCOUNTNAME` equals one
   single listing field (`ID` or `CODE`, as probe-identified)
   for every distinct campus lecturer, or the
   personal→campus `NAME` bridge is non-unique for any personal
   lecturer. Requiring *fuzzy/token/initials* matching to reach
   100% is this trigger firing.
3. Core-field absence: captured item keys are **name-only**
   (`FULLNAME`/`TITLE`-style fields with no `EMAIL`/`LOCATION`/
   `EXTENSION` contact-channel keys at all), or matched records
   lack `FULLNAME`/`EMAIL`
   keys entirely, or `EMAIL` is blank on more than half of
   uniquely matched records, or both `LOCATION` and `EXTENSION`
   are blank on every matched record (the sheet could not
   deliver the promised email/office/phone).
4. Payload unboundedness: listing bytes/count cannot be fetched
   and parsed inside the existing 20s transport
   (`HttpTransport.kt:29-30`) in the probe, or functioning
   requires persisting the full directory on disk.
5. Any branch requires retaining, logging, or displaying
   non-matched staff records, or deriving any displayed value
   (email/office/phone) from anything except the matched
   record's own published fields.

What would have to change to revisit after a NO-GO: a server-side
single-record lookup (by staff id/SAM/name returning one record),
structured staff id **and** contact fields added to the personal
timetable (timetable-print) or campus payload, a bounded query on
the listing endpoint (e.g. by id) with a small payload, or listing
item keys gaining an explicit email/sam field that makes the join
provable without a probe.

**Browser-handoff fallback — rejected.** Opening
`https://apspace.apu.edu.my/staffs` from a lecturer row fails the
anti-bloat gate three ways: it leaves the app for a guarded portal
route that redirects to `/login` in the browser's own session
(APChase's Bearer does not transfer); it lands on the directory
*browser/search screen* this design refuses to build (§8); and a
deep link to the person (`/staffs/<ID>`) cannot be constructed
from a timetable name without fetching the directory or guessing
the id — prohibited. The honest fallback is the one users already
have: open APSpace themselves. No in-app handoff link is proposed
in either the GO or NO-GO branch.

## 6. Required authenticated probe (the condition)

One user-supervised probe, **before** any app code, executed by
the user in their **own laptop browser** — the agent never signs
in, never drives the browser, and never reads or copies any
token/session value. (The Tab A app session does not transfer to
a laptop browser; the laptop session is the user's own earlier
SSO session. If that laptop session has expired, the user signs
in themselves.) Exact protocol:

1. User opens the logged-in APSpace **staff listing** page
   (`/staffs`, "Staff Directory", §4.1) in their own laptop
   browser.
2. User opens DevTools → **Network**, filters to **Fetch/XHR**.
3. User reloads the staff-listing page **once** (or performs one
   search) so the listing request fires a single time.
4. User locates the request whose URL path is `/staff/listing`
   (path pattern only; any query values are redacted).
5. User exports **only** these five items back:
   (a) request URL **path pattern** (query values redacted);
   (b) **status code**;
   (c) response **top-level** keys;
   (d) response **item field names** (first item's key list);
   (e) **item count** (plus payload byte size if DevTools shows
   it without opening the body).
6. Explicitly forbidden — never copy or share: `Authorization`
   headers, cookies, tokens/session values, request/response
   **bodies**, HAR files, screenshots showing record values, and
   any staff name/email/phone value. If in doubt, share the
   field-name list and counts only.

Record only booleans, counts, byte sizes, format-class aggregates,
and field names; do not copy any staff name/email/phone value into
the repo or logs. The field-names/count export settles P1 shape
and the §5 trigger-3 key check; P2 join counts (below) must be
reported **as counts only**, computed inside the user's own
session (values never leave that session), or produced later by
an explicitly authorised debug probe under the same counts-only
rule — the field export alone does not prove the join.

- [ ] **P1 — Token acceptance + shape.** Via the protocol above:
  a 200 response to the staff-listing request in the user's
  logged-in laptop session (the unauthenticated 401 is already
  proven, §4.2; the app-side equivalent is the existing Bearer,
  no `x-api-key`). Record items (a)–(e) above. Pass = status
  200 with an array-shaped response whose item keys include the
  §4.1 template fields; fail = 401/403 in-session (token scope
  does not cover this path → §5 trigger 1, NO-GO), or item keys
  are name-only (→ §5 trigger 3, NO-GO).
- [ ] **P2 — Join (decides GO/NO-GO and the branch).** Counts
  only, computed inside the user's own logged-in session per the
  protocol above (no values exported). Using the
  user's current-week sets (distinct personal-timetable lecturer
  strings; distinct campus `NAME`/`LECTID`/`SAMACCOUNTNAME`
  already counted unauthenticated in §4.3), record per candidate
  join the counts unique-match / multiple-match / no-match:
  (N1) personal name vs listing `FULLNAME`, normalisation =
  trim + collapse whitespace + uppercase (EN);
  (N2) N1 + strip one leading title token
  (`DR|TS|MR|MS|PROF|IR` + optional `.`);
  (I1) campus `LECTID` vs listing `ID`, and vs `CODE`;
  (I2) campus `SAMACCOUNTNAME` (upper) vs listing `ID`, and vs
  `CODE` (and vs any SAM-named key if P1 keys reveal one);
  (B) personal name vs campus `NAME` under N1/N2 (the I-branch
  bridge). Also record listing `FULLNAME` format aggregates
  (all-caps %, title-start %, `BIN`/`BINTI` %, token counts) —
  counts only. **Branch N passes** iff N1 (preferred) or N2
  resolves **every** distinct personal lecturer uniquely.
  **Branch I passes** iff one I-variant matches every distinct
  campus lecturer **and** B resolves every personal lecturer
  uniquely under the same normalisation as N1/N2.
- [ ] **P3 — Field presence.** For uniquely matched records
  (aggregate counts only): non-blank `EMAIL`, `LOCATION`,
  `EXTENSION`, `TITLE`. Pass = §5 trigger 3 does not fire.
- [ ] **P4 — Bounds.** Bytes/count from P1 parse within the 20s
  transport pattern; note whether `HttpTransport.get` returning
  the whole body (`HttpTransport.kt:38-41`) is acceptable at
  that size. Pass = §5 trigger 4 does not fire.
- [ ] **P5 — Session behaviour (design assumption, no new probe
  traffic needed).** Unauthenticated 401 is already proven
  (§4.2); expired-token behaviour reuses
  `wrapTransportFailure` (`SessionExpired.kt:23-27`). Confirm
  only that P1 used no `x-api-key`/device token.

Decision rule: P1 200 + Branch N pass → build §7 Branch N.
P1 200 + Branch N fail + Branch I pass → build §7 Branch I only.
Any §5 trigger → **NO-GO**; no sheet, no handoff link (§5).

## 7. Smallest viable slice (only if §6 passes)

Signed-in only, no new tab/route/screen, no directory search, no
persistence. One branch only, as chosen by §6 (Branch N preferred:
no Rust/UDL change).

### 7.1 Signed-in/out parity (from endpoint auth)

`/staff/listing` is 401 unauthenticated (§4.2), so the sheet is
signed-in-only by construction, mirroring the announcements
precedent: **signed-out rows render exactly as today** — lecturer
text display-only, no tap affordance, no sheet, no error copy
(`README.md:17`). Session expiry mid-use maps through
`wrapTransportFailure` to the existing signed-out behaviour and
clears the in-memory cache (§7.5); HTTP codes never reach UI copy.

### 7.2 Tap targets

Branch N (personal timetable, name-keyed):

- Today next-class lecturer `BoardRow` value
  (`TodayScreen.kt:258-259`) and Today class-row lecturer `Text`
  (`:299-304`): tappable only when signed in, lecturer non-blank
  and not `"TBA"` (case-insensitive); semantics
  `contentDescription = "Lecturer <name> contact details"`,
  minimum 48dp target (precedent `Board.kt:353`).
- Timetable `ClassRow`: a `BoardAction` in the existing `actions`
  slot (`TimetableScreen.kt:345-356`) labelled exactly
  `"Lecturer"`, `contentDescription = "Lecturer <name> contact
  details"`, only under the same guards. `RoomClassRow` (merged
  plural lecturers, `:379-381`) stays display-only in v1 — one
  row can name several lecturers, so it has no single tap target.
- QuickLookup and Rooms lecturer text stay display-only in v1
  (deferred; §8).

Branch I (campus-sourced rows only; Today/Timetable unchanged):

- Requires additive plumbing first: `LECTID`+`SAMACCOUNTNAME`
  fields on `ScheduledClass` (`portal.rs:58-86`), `CampusClass`
  (`apu.udl:60-71`, `lib.rs:81-88` + mapping `:595-613`), and
  through `QuickLookupViewModel.kt:342-353` /
  `RoomSchedule.Entry` (`RoomSchedule.kt:149-155`). All optional/
  nullable; absent key ⇒ no tap target (never fall back to name
  guessing in this branch).
- Tap targets: QuickLookup class lecturer `Text`
  (`QuickLookupScreen.kt:354-355`) and the Rooms room-pane
  single-lecturer `BoardRow` (`RoomsScreen.kt:246-247`), same
  guards/semantics as Branch N.

### 7.3 Sheet fields, mapping, and exact copy

New `LecturerSheet` composable: a modal sheet (first bottom-sheet
in the app, §2.4) or, if the plan prefers zero new components
beyond the sheet itself, a `Dialog` in the `SignResultDialog`
shape (`AttendanceScreen.kt:259-300`) — the plan picks one and
locks it in tests; inside, only existing `BoardRow`/`BoardAction`
are reused. Content is vertically scrollable. Mapping from the
matched directory record (all values verbatim from that record):

| Sheet row | Source field | When blank |
|---|---|---|
| Heading | `FULLNAME` (fallback: tapped name) | — |
| `Job title` | `TITLE`, markup stripped to plain text in the parser (APSpace renders it as HTML; APChase never uses a WebView) | row omitted |
| `Email` | `EMAIL` verbatim | value `Not available`; no button |
| `Office location` | `LOCATION` verbatim | value `Not available` |
| `Phone` | `"+6 03-8996 1000 (Ext. <EXTENSION>)"` exactly as APSpace composes it | value `Not available`; no button |

Buttons (existing `BoardAction`, 48dp):

- `Send email` — only when `EMAIL` non-blank.
- `Call +6 03-8996 1000` — only when `EXTENSION` non-blank; the
  dial URI is the published switchboard `tel:+60389961000`
  (§4.1) and the extension is **display-only** (the user keys it
  after connecting). The button never dials an invented
  per-person number.

Exact copy constants (locked by tests; `Not available` reuses the
Rooms precedent at `RoomsScreen.kt:247`):

```text
LECTURER_SHEET_LOADING        = "Loading contact details..."
LECTURER_NOT_FOUND            = "No contact details found for this lecturer."
LECTURER_NOT_FOUND_DETAIL     = "APChase only shows details published in the staff directory."
LECTURER_AMBIGUOUS            = "More than one staff member has this name. Contact details aren't shown."
LECTURER_LOAD_FAILED          = "Could not load contact details."
FIELD_NOT_AVAILABLE           = "Not available"
EMAIL_BUTTON                  = "Send email"
CALL_BUTTON                   = "Call +6 03-8996 1000"
NO_EMAIL_APP                  = "No email app available."
NO_PHONE_APP                  = "No phone app available."
```

Displayed states: loading → sheet with `LECTURER_SHEET_LOADING`;
no-match (incl. blank/`"TBA"` tap, which never fetches) → heading
+ `LECTURER_NOT_FOUND`/`LECTURER_NOT_FOUND_DETAIL`, no field rows;
ambiguous → heading + `LECTURER_AMBIGUOUS`, no field rows (no
candidate list — listing the candidates would invite the user to
guess, and picking one would be APChase guessing); fetch/parse
failure (non-auth) → `LECTURER_LOAD_FAILED`; no handler app →
`NO_EMAIL_APP` / `NO_PHONE_APP` shown in place of launching.

### 7.4 Intents (user tap only, no permissions)

Mirror `IcsShareHelper`'s guard-and-catch shape
(`IcsShareHelper.kt:8-31`), with callbacks threaded like
`onExportCalendar` (`AppNavigation.kt:210ff`) so Compose tests
assert the callback, not a real intent:

- Email: `ACTION_SENDTO` with `mailto:<EMAIL verbatim>` data.
  Fires the system mail chooser; APChase never composes, sends,
  or reads mail.
- Phone: `ACTION_DIAL` with `tel:+60389961000` (§7.3). Opens the
  dialer pre-filled; **never** `ACTION_CALL`, no `CALL_PHONE`
  permission, no call placed by APChase.
- Both wrapped in `try/catch (ActivityNotFoundException)` →
  the §7.3 no-handler copy. No intent fires on sheet open, on
  render, or without the button tap.

### 7.5 Repository, caching, and privacy stance

New Kotlin repository mirroring `AttendanceRepository`
(`AttendanceRepository.kt:64-86`): `GET
https://api.apiit.edu.my/staff/listing` via `HttpTransport.get`
with `Authorization: Bearer <token>` only (no `x-api-key`), all
failures through `wrapTransportFailure`
(`SessionExpired.kt:23-27`).

Data minimisation is a design requirement, not an optimisation —
the payload is the whole staff directory:

1. Parse defensively (`org.json`, `optString` defaults in the
   `AttendanceRepository.kt:88-95` style), keeping **only** the
   fields in §7.3 plus the probe-chosen join field.
2. **Extract-and-discard:** retain only records whose join key
   is in the caller's requested key set (the lecturer keys of
   the currently loaded timetable rows). All other records are
   dropped inside the parse loop; the full payload is never
   persisted, logged, cached to disk, or exposed to UI state.
   (Transient whole-body `String` in memory is unavoidable with
   the existing transport, `HttpTransport.kt:38-41`; P4 gates
   its size.)
3. Cache extracted minimal records **in memory, session-scoped
   only** (the `AttendanceRepository` invalidation pattern,
   `:59-61,80-82`), cleared on sign-out/switch-student/expiry
   via the existing `AuthSession.clear()`/`onClear` seam
   (`AuthSession.kt:39-45`). No disk cache, no TTL claim, no
   freshness timestamp is displayed (the listing has no known
   timestamp field — the sheet must not imply one).

### 7.6 Pure resolver (exact-match-only, ambiguity → none)

A pure Kotlin resolver (no Android dependencies, in the
`BreakBanner`/lowest-attendance selector tradition) over minimal
records `{FULLNAME, TITLE, EMAIL, LOCATION, EXTENSION, joinKey}`:

- **Name branch:** `normalise(v)` = trim, collapse internal
  whitespace to one space, uppercase `Locale.ENGLISH`; plus —
  only if probe variant N2 is the passing one — strip **one**
  leading title token (`DR|TS|MR|MS|PROF|IR` + optional `.`).
  The passing variant is locked by §6 and by synthetic-fixture
  tests; the resolver never tries both and picks a luckier one.
- **ID branch:** exact equality, probe-chosen listing field vs
  campus `LECTID` (or upper-cased `SAMACCOUNTNAME`) — §6 I1/I2.
- Outcomes: exactly one record → `Found(record)`; zero →
  `NotFound`; more than one → `Ambiguous` (sheet shows §7.3
  ambiguous copy, **no contacts, no candidate list** — the
  answer to "list or none?" is **none**).
- Never fuzzy: no token-subset, initials, edit-distance, or
  contains matching. `BIN`/`BINTI` and all other non-title
  tokens are significant and preserved. Blank/`"TBA"` input →
  `NotFound` before any fetch. The resolver cannot manufacture
  an email/phone/office: outputs are copied from the matched
  record's fields or are the §7.3 "Not available" copy.

### 7.7 Explicitly out of scope

Guessed/derived contacts of any kind (slug emails, SAM+domain,
invented rooms/phones — hard rule); directory browsing or search
screen; staff list; lecturer timetable; iConsult slots/booking;
Teams chat (§4.1 button); staff photos (`IMAGEURL`/`RefNo`);
departments (`DEPARTMENT…`) in v1; in-app messaging; any intent
without a user tap, `ACTION_CALL`, or telephony permissions;
signed-out sheet access; disk persistence of directory data; the
Emergency Hotline button (separate shortlist item, §3);
QuickLookup/Rooms tap targets in Branch N and Today/Timetable
tap targets in Branch I (single-branch v1, §7.2).

## 8. Test plan

Unit (pure resolver, **synthetic fixtures only** — no real names
or values anywhere in tests):

1. Exact match: identical folded name resolves; case and
   whitespace variants resolve under the locked normalisation.
2. Title variants: `DR.`/`TS.`-prefixed vs unprefixed resolve
   **iff** N2 was probe-locked; under N1 they must not resolve
   (assert the locked behaviour, whichever §6 chose).
3. `BIN`/`BINTI` significance: a name differing only by that
   token does not resolve to the other record.
4. Homonym ambiguity: two records with the same normalised
   name → `Ambiguous`, sheet copy §7.3, zero field exposure.
5. No-match and blank/`"TBA"` → `NotFound`, and the repository
   fake proves no fetch occurred for blank/`TBA`.
6. ID branch (if built): exact `LECTID`/SAM join resolves;
   near-miss ids do not; a SAM-shaped fixture record with blank
   `EMAIL` yields `Not available`, never a constructed address.

Repository (fake transport, synthetic payloads):

7. Signed-out → no fetch, signed-out UI state; 401/403 → 
   `SessionExpiredException` via `wrapTransportFailure`;
   other failures propagate without raw HTTP copy.
8. Extract-and-discard: a synthetic payload with sentinel
   non-matching records leaves no trace of them in cache,
   output, or logs (sentinel strings asserted absent).
9. Cache cleared on invalidate/sign-out; a fetch started before
   invalidation never repopulates the cache (mirror
   `AttendanceRepository.kt:80-82`).

Compose (Robolectric/unit, existing test style):

10. Signed-in: Today lecturer elements and the Timetable
    `Lecturer` action are present with contentDescription
    `"Lecturer <name> contact details"`; signed-out: absent,
    rows byte-identical to today (existing Today/Timetable tests
    unchanged in signed-out rendering).
11. Tap → sheet fires with exact heading/rows/copy (§7.3):
    found (all fields verbatim incl. `+6 03-8996 1000 (Ext. …)`
    composition), email-missing (`Not available`, no button),
    office/phone-missing, not-found, ambiguous, loading,
    load-failed states.
12. Email/call buttons invoke callbacks with the verbatim
    `mailto:`/`tel:+60389961000` strings (callback seam, §7.4);
    no-handler path shows `NO_EMAIL_APP`/`NO_PHONE_APP`.
13. 200% font scale: sheet scrolls, 48dp actions stay ≥48dp,
    all copy readable (precedent: sheet/dialog body scroll at
    `AttendanceScreen.kt:280`, room-pane 200% checks in prior
    specs).

Device (only if §6 passes; Tab A, user-signed-in session the
user operates — the agent records present/absent booleans only):

14. Tap a real lecturer on Today: sheet fields present/absent
    match that person's APSpace staff-info page (user compares;
    agent records booleans, never values).
15. `Send email` opens a mail chooser **without sending**;
    `Call …` opens the dialer pre-filled with the switchboard
    number **without placing a call**; dismissing either
    returns to the sheet.
16. Signed-out pass: sign out, confirm lecturer rows are
    display-only with no tap affordance; sign back in only if
    the user elects.

## 9. Effort and risks

Effort (premise "M" confirmed, upper end): probe §6 ≈ 0.5d
(user-supervised); repository + parser + pure resolver + tests
≈ 1d; sheet + tap wiring (§7.2–7.4) ≈ 1d; Compose tests ≈
0.5–1d; device verification ≈ 0.5d. Branch N total ≈ **3–4d**;
Branch I adds Rust `ScheduledClass` + UDL + UniFFI binding
regeneration + two Kotlin mappers ≈ **+1d (4–5d total)**. If
§6 fails, cost is the probe only.

Risks/blockers:

- **Probe not yet run (the blocker).** Token acceptance, join
  uniqueness, field presence, and payload bounds are all
  unproven until the §6 user-supervised laptop-DevTools capture
  (path pattern/status/field-names/count only — no headers,
  cookies, tokens, or bodies) is done; this spec authorises
  no code before it.
- **Signed-in-only ceiling.** 401 unauthenticated is proven, so
  the majority signed-out surface gains nothing; if the product
  wants signed-out value, this slice is the wrong shape.
- **Whole-directory payload.** Privacy and transport risk are
  inherent (§7.5 mitigates, P4 gates); a future server-side
  single-record endpoint would obviate the design.
- **Homonyms/staleness.** Directory-wide name collisions are
  unmeasured (§4.3 caveat); the directory has no known freshness
  timestamp, so displayed contacts may be stale without any
  honest "updated" claim being possible.
- **Switchboard confusion.** The phone is a shared switchboard
  plus extension display (§4.1); users may expect a direct
  number. Copy (§7.3) must keep that honest.
- **Unversioned upstream shapes.** Campus keys (`LECTID`,
  `SAMACCOUNTNAME`) and listing keys are observed, not
  contracted; Branch I plumbing must treat them as optional and
  degrade to no-tap-target on absence, and list
  (`listing` vs payslip `listing_v2`) divergence must be
  re-checked if APSpace ships a bundle change (hashwatch: the
  landing bundle has been stable since 2026-12-10).

## Appendix: reproduction (public, unauthenticated)

- Repo: `rg -n 'LECTID|SAMACCOUNTNAME|RefNo|FULLNAME|EXTENSION' crates android/app/src docs`
  → 0 hits; `rg -n 'ModalBottomSheet|BottomSheet' android/app/src/main`
  → 0 hits; `rg -n 'ACTION_VIEW|ACTION_DIAL|ACTION_SENDTO|mailto:|tel:' android/app/src/main`
  → 0 hits.
- Bundle: `GET https://apspace.apu.edu.my/` → 200, 2,568 bytes;
  `main.0caa4a4148aae0d2.js` (1,273,333 bytes, unchanged from
  2026-12-10); chunk map in `runtime.8f9b87866124ea30.js`
  (`8592`→`common.e04fb860cb4d0384.js`, `7396`→`44c2fffd2e937236`,
  `3962`→`6d08b7b4285a1bfb`, `8625`→`8eefb6d9a0e53ca9`).
  Route `staffs` (guarded, Student|Lecturer|Admin);
  `ws.get` default `auth:!0`; `/staff/listing` calls in
  `common`/`3962`/`8625` chunks (template fields §4.1).
- Probes (≤2 GETs per candidate, values never output):
  `/staff/listing` HEAD+GET → 401 `{error}` (31 bytes);
  `/staff/listing_v2` HEAD → 401; `/staff/profile` HEAD → 401;
  campus S3 HEAD+2 GETs → 200, 35,184 rows, 19 keys, aggregates
  §4.3; timetable-print synthetic GET → 200 empty page;
  timetable-print lecturer variant synthetic `LectID` GET →
  200 empty page (1,545 bytes, no contact words);
  examination synthetic GET → 200 `[]`;
  lecturer-timetable **not probed** (needs a staff id).
- User-lead chunk search (§4.1): method names `openStaffInfo`,
  `outputStaffId`, `getStaffProfile`, `cacheApi`; labels
  "Staff Directory" (`7396`), "Staff Info" (`3962`); request
  parameter **names** — listing calls `{caching}` only, print
  variant `LectID, Submit, Week, print_request`, slots
  `lecturer_sam_account_name`. Auth-gated remains: the §6
  laptop-DevTools protocol (path/status/field-names/count only;
  no headers/cookies/tokens/bodies) is the remaining step.

## Appendix B: authenticated probe results (2026-12-12) — Branch N fails strict rule

Supervised probe executed differently from §6's laptop-DevTools protocol,
by user direction ("go ahead"): the user was already signed into APSpace
in the Tab A browser (their own session); the agent drove navigation
only. No credentials entered, no mailto:/tel: links tapped, no values
transcribed — counts/booleans only below.

- **Session:** logged in; Staff Directory (`/staffs`) loaded directly.
- **Lecturer set:** current-week (7 Dec 2026) APChase Timetable Week
  view — 11 class rows, **7 distinct lecturers**, 0 TBA/blank rows.
- **P2 Branch N (exact timetable name vs directory search): FAIL strict rule.**
  Exact-unique 5/7, multiple/no-exact 2/7, not-found 0/7. Both failures:
  results present but no exact-name row; top near-match differs by one
  inserted patronymic token. N2 (drop leading title) on one failure:
  unchanged. Caveat: UI search is relevance-ranked token search assessed
  on visible screens (1 screen for one failure, 3 for the other), not an
  exhaustive set computation — a set-level resolver test remains the
  implementation-time proof either way.
- **P2 Branch I: UNTESTED.** Listing `ID`/`CODE` values are not visible in the UI;
  LECTID/SAM joins and the personal↔campus NAME bridge need a counts-only
  debug probe (app Bearer) or in-session computation. Neither proven nor
  refuted.
- **P1 shape (UI-inferred, no network capture):** path pattern
  `/staff/listing` (bundle-confirmed); status inferred 200 (directory data
  rendered; unauthenticated 401 already proven in §4.2); top-level keys
  and item count/byte size NOT captured (UI shows no count text).
  Item field names rest on §4.1 template evidence. Payload bounds (P4)
  remain unproven until a real fetch.
- **P3 field presence:** staff-info pages sampled for 3 exact-unique
  lecturers — EMAIL 3/3, LOCATION 3/3, TITLE 3/3 present; contact-number
  composition present 3/3 but extension digits blank 3/3 (phone row per
  §7.3 would read "Not available" for these records). Directory list rows
  visibly carry name + email.
- **Logcat:** 0 FATAL EXCEPTION.

**Decision state:** per §6 decision rule, Branch N does not pass
(100% unique required). Three honest continuations exist — debug-probe
Branch I counts-only; amend the spec to partial exact-unique Branch N
(5/7 coverage, no fuzzy matching, failures show not-found copy); or
NO-GO. Recorded counts do not include any staff name/email/phone value.
**Decision (2026-12-12): NO-GO by user choice.** Branch N failed the
strict 100% rule (5/7 exact-unique; 2 differ by an inserted patronymic
token; N2 no help). Branch I was not debug-probed and partial Branch N
was not pursued; the user elected to stop rather than relax the gate
or fund the Branch-I probe. No app code was built for this slice.
Revisit only via §5 triggers (server-side single-record lookup, or
structured staff id + contacts in timetable/campus payloads).
