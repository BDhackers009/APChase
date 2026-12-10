# APChase fuzzy ("forgiving") intake-code search — design scoping

Date: 2026-12-10
Repo: `C:\Users\popob\Desktop\Projects\apu-tui` at `f685229` (exam checklist
#5, break banner #4 and Weekly #3 shipped; Announcements spiked NO-GO in
`docs/superpowers/research/2026-12-10-announcements-spike.md` §11).
Scope of this document: design only. This file is the only file written. No
app/Rust source was edited, no Gradle was run, no phone/tablet was touched,
nothing was pushed or committed.

## Recommendation in one paragraph

Add forgiving intake matching **only** to the one place a human types an
intake code today — Quick Lookup's intake mode — in two small steps: (1)
canonicalise a typed code to a known candidate's server-verbatim form when
the alphanumeric-only key matches exactly one known candidate, and (2) when
the result would be an empty timetable, offer up to three tap-to-load
similar-code suggestions ranked by structural relation (suffix family,
then APD/APU prefix swap). Candidates are honestly available with **no new
sync and no bundled dataset**: the distinct `INTAKE` values in the current-week
campus file APChase already downloads, plus the at-most-5 saved intakes and
the user's own profile intakes already on device. The stripped key is a
matching device only — servers always receive a candidate's verbatim code.
Onboarding, TP lookup, Profile rows and attendance do not change.

Anti-bloat gate: no new screen/tab/route/component, no new network call, no
persisted candidate list, suggestions shown only on an empty result, cap 3.
Plain-worded copy only: no raw codes-only errors, no HTTP codes, no ISO
dates in new UI strings.

## 1. Problem evidence: exact-match behaviour today, per entry point

### 1.1 Every place an intake code is typed, accepted or replayed today

| # | Entry point | Typed? | Matching today | Mismatch today |
|---|---|---|---|---|
| E1 | Onboarding | **No intake/group typing exists** — TP only (see §1.2) | TP trimmed only; intake/group derived from server sync | Generic sync failure notice; no intake error can occur |
| E2 | Quick Lookup, intake mode | Yes — the only free-text intake field | `trim` + `uppercase` only, then exact (case-insensitive) campus filter / verbatim exams path | **Silent empty result**, not an error (see §1.3) |
| E3 | Quick Lookup, saved-intake chip tap | Replay of a previously typed/saved code | `trim` + `uppercase`; saved group (if any) routes to the public timetable endpoint with the code verbatim | Replays the same empty result every tap; variants burn separate cap-5 slots |
| E4 | Profile → View on an available intake | No — server-verbatim value from profile sync | `trim` + `uppercase`, group forced blank, then the E2 campus filter | Cannot mistype; only fails if the server value is absent from the campus week file |
| E5 | Quick Lookup TP-mode intake chips (`selectIntake`) | No — server-verbatim values from TP sync | Exact string identity | Cannot mistype |
| E6 | Attendance summary | No — first `INTAKE_CODE` from `/student/courses` | Verbatim into query string | Server-derived; signed-in only; out of scope |

Checked and excluded: the Rooms search field
(`android/app/src/main/java/com/bdhackers/aputui/rooms/RoomsScreen.kt:135`)
searches room codes, not intakes. It is the source of the only existing
alphanumeric-strip precedent in the repo (Rust `room_search_matches`,
`crates/apu-core/src/campus.rs:232`, strip-non-alphanumeric + uppercase at
`crates/apu-core/src/campus.rs:243-253`) — a pattern to mirror, not an intake
helper. There is **no intake parser or normaliser anywhere** in
`crates/apu-core` or the Android Kotlin tree: the only intake-code handling
that exists is `trim().uppercase()` at the sites cited below, TP lowercasing
for the profile URL (`crates/apu-core/src/portal.rs:153`), and
percent-encoding for cache *filenames* (`crates/apu-core/src/cache.rs:110`),
which makes every typed variant its own cache file.

### 1.2 E1 correction: onboarding has no intake/group entry to fuzz

The task premise ("onboarding (TP/intake/group entry)") is not what the
code does:

- The onboarding form has exactly one field, the TP number
  (`android/app/src/main/java/com/bdhackers/aputui/navigation/AppNavigation.kt:419-420`),
  under the copy "Start with your TP" / "Your intake and group are stored on
  this device only" (`AppNavigation.kt:413-417`).
- `continueWithTp()` trims the TP
  (`android/app/src/main/java/com/bdhackers/aputui/profile/ProfileViewModel.kt:73,76`),
  rejects blank with "Enter your TP number." (`ProfileViewModel.kt:78`),
  then `repository.syncProfile(tp)` (`ProfileViewModel.kt:88`) and stores
  `intake = profile.intakes.lastOrNull() ?: config.intake`
  (`ProfileViewModel.kt:91`) with the server group — the user never sees or
  edits an intake or group at onboarding.
- Server side: `profile()` fetches `apspace-user-settings-sync/{tp}` with
  `tp.to_lowercase()` (`crates/apu-core/src/portal.rs:150-154`), returns
  `intake_history.data` verbatim as the intakes and `intake_group.data`
  (fallback `"G1"`) as the group, and errors when the history is empty
  (`crates/apu-core/src/portal.rs:158-169`).
- Any failure (wrong TP, missing history, offline) lands in one catch:
  "Couldn't sync your profile. Check your connection and try again."
  (`ProfileViewModel.kt:101`) — it blames the connection even for a wrong
  TP, but fixing TP copy/fuzziness is a different slice (§4).

**Conclusion: fuzzy intake search does not apply to onboarding.** E4/E5
values are server-verbatim and accepted as-is.

### 1.3 E2: Quick Lookup intake mode — the dead end this slice fixes

- Field: label/help "TP number or intake code"
  (`android/app/src/main/java/com/bdhackers/aputui/profile/QuickLookupScreen.kt:117,122-123,133`).
- Blank: "Enter a TP number or intake code."
  (`android/app/src/main/java/com/bdhackers/aputui/profile/QuickLookupViewModel.kt:164-165`),
  rendered as an alert notice (`QuickLookupScreen.kt:139`).
- Resolve: a query not starting with `TP` becomes
  `val intake = query.uppercase()` and an identity is created
  **unconditionally** — any gibberish string "resolves"
  (`QuickLookupViewModel.kt:231-240`, intake branch at `:239`). The
  "couldn't find" error at `QuickLookupViewModel.kt:185`
  ("Couldn't find that TP or intake. Check it and try again.") is therefore
  unreachable from intake mode; it only fires when TP sync throws or
  returns no intakes (`QuickLookupViewModel.kt:233-237`).
- Load (group is always blank in intake mode): timetable comes from
  `campusSchedule(forceRefresh = false)` filtered by
  `it.intake.equals(identity.intake, ignoreCase = true)`
  (`QuickLookupViewModel.kt:251-259`) — exact modulo case. Exams go to
  `repository.refreshExams(identity.intake)` (`QuickLookupViewModel.kt:260`),
  i.e. `GET {exams_endpoint}/{intake}` with the typed-uppercased code
  verbatim (`crates/apu-core/src/portal.rs:230-231`).
- **Mismatch behaviour today:** no error. The result screen shows the typed
  code as the identity, the existing cautions ("Group is unknown for this
  intake." / "Classes and exams are matched by intake code only.",
  `QuickLookupScreen.kt:213-214`), then "No classes for this week."
  (`QuickLookupScreen.kt:310`) and, depending on the exams endpoint,
  "No exams published for this intake." (`QuickLookupScreen.kt:367`) or the
  partial-failure notices "Couldn't load timetable or exams for this
  intake." / "Couldn't load the timetable. Exams are shown." /
  "Couldn't load exams. The timetable is shown."
  (`QuickLookupViewModel.kt:269-272`). The user cannot tell "wrong code"
  from "real code, quiet week" — that ambiguity is the problem to fix,
  without inventing a claim that the typed code is wrong (§3.4).

### 1.4 E3/E4/E5: replay paths

- Saved intakes: `SavedLookupStore.save` stores `code.trim().uppercase()`
  and keeps `takeLast(HISTORY_LIMIT)` with `HISTORY_LIMIT = 5`
  (`android/app/src/main/java/com/bdhackers/aputui/profile/SavedLookupStore.kt:24-29,55`);
  `remove` likewise (`SavedLookupStore.kt:32-33`). The store comment pins
  the privacy contract: "Stores only public intake codes the student chose
  to keep. No credentials or tokens." (`SavedLookupStore.kt:7`).
  `useIntake` uppercases again and reuses the saved group if present
  (`QuickLookupViewModel.kt:118-131`); with a group, load goes to
  `refreshTimetable(intake, group, week)` (`QuickLookupViewModel.kt:252`),
  i.e. the timetable-print endpoint with the intake interpolated verbatim
  into the query string, unencoded
  (`crates/apu-core/src/portal.rs:172-174`). Because save dedupes on the
  exact uppercased string, `APU…IT(ISS)` and `APU…IT ISS` are two entries
  burning two of five slots.
- Save button in the result screen keys off case-insensitive equality with
  the identity intake (`QuickLookupScreen.kt:246-249`), so a canonicalised
  identity (§3) saves the canonical form for free.
- Profile View: `IntakeRow` → `openIntake`
  (`AppNavigation.kt:221-222`); `openIntake` trims+uppercases, rejects
  blank, forces `group = ""` (`QuickLookupViewModel.kt:134-138`) — the
  E2/E4 distinction is only the provenance of the string. Available-intake
  values originate server-verbatim (`portal.rs:158-169`, persisted as
  `available_intakes`, `crates/apu-core/src/config.rs:20`).
- TP-mode chips: `selectIntake` compares exact strings and reloads
  (`QuickLookupViewModel.kt:206`); chips render when a TP resolved to more
  than one intake (`QuickLookupScreen.kt:219`). Server-verbatim; untouched.

### 1.5 Intake-code anatomy: what is actually observed

Repo fixtures are synthetic only (`INTAKE-A/B`, `INTAKE-TEST`,
`UCFF2511CT` in `QuickLookupViewModelTest.kt:95` / `SavedLookupStoreTest.kt:36`);
no repo document parses a real code. The attendance `classcode` segment 1
(`CSSE`) is called "the intake" by
`docs/superpowers/plans/2026-12-08-apchase-polish.md:231` but is discarded
unshown by `SignResultText` and may be a programme prefix — this slice must
not build on it.

Real shapes, from device evidence recorded in the handoff
(`C:\Users\popob\.local\share\opencode\files\docs\APCHASE-HANDOFF.md:92,140`,
outside the repo) and from the shape-only endpoint probe in §1.6:

- Observed device intake: `APU2F2606IT(ISS)`, group `G1` (handoff:92);
  room mode merged one class across "APD/APU-prefixed intakes" (handoff:140).
- Campus week file probe (2026-12-10, §1.6): 35,184 rows, **1,229 distinct
  INTAKE values**; 541 start with `APD`, 563 with `APU`; 519 code suffixes
  exist under both prefixes. The `2F2606IT` family alone has 14 distinct
  real codes this week — `APD`/`APU` × bare, `(BIS)`, `(CE)`, `(DT)`,
  `(FT)`, `(IOT)`, `(ISS)` — each with 30–31 classes.
- Working anatomy (opaque-string inference, **not** a parser contract):
  3-letter prefix (`APD`/`APU`/…) + term block (`2F2606`) + programme
  letters (`IT`) + optional parenthesised programme suffix (`(ISS)`).
  Design consequence: match on the whole opaque code only. The bare form
  (`APU2F2606IT`) and every suffixed form are *different real intakes*
  sharing classes — suffix omission must never silently pick `(ISS)`, and
  the `APD`/`APU` prefix is never silently equated (both are real,
  parallel code families). Separators users plausibly type instead of
  parentheses (space, `-`, `/`, `_`, nothing) are the correctable axis.

### 1.6 Endpoint probe (shape-only, 2026-12-10, unauthenticated laptop GETs)

Method mirrors the announcements spike §4: public endpoints only, no
credentials, no phone; only statuses, byte sizes, row/tr counts and
body-equality booleans were retained — no class/exam content. Timetable
probes used `Week=2026-12-07&Intake_Group=G1` (current week, the device
intake's group per handoff:92); exams and timetable variants are mutations
of the one known-real code `APU2F2606IT(ISS)`.

Timetable-print (`crates/apu-core/src/portal.rs:27,172-174`):

| Variant sent | Result |
|---|---|
| `APU2F2606IT(ISS)` (verbatim) | 200, 7,441 B, 13 rows — classes |
| `apu2f2606it(iss)` (lowercase) | 200, 7,441 B, byte-identical — **server is case-insensitive** |
| `APD2F2606IT(ISS)` (prefix swap) | 200, 7,441 B, 13 rows, body differs from APU (at least the echoed code) — valid distinct intake, parallel timetable likely, equality unproven |
| `APU2F2606IT` (bare) | 200, 7,439 B, 13 rows — its own real intake, not an alias of `(ISS)` |
| `APU2F2606IT(BIS)` | 200, 7,502 B, 13 rows — suffix selects a different intake |
| `APU2F2606ITISS`, `…IT-ISS`, `…IT/ISS` | "no available information" empty page (~4,252 B) — **server does not strip/normalise separators; parentheses are significant** |
| `APU2F2606XX(ISS)`, `ZZZ9999ZZ(ISS)` | "no available information" empty page — unknown codes return *success-empty* (matches `parse_timetable_html`, `portal.rs:492`) |

Exams (`crates/apu-core/src/portal.rs:28,230-231`): **inconclusive.**
All five variants (verbatim/lowercase/no-parens/bare/APD) returned 200 with
an empty list, because this intake has no exams published (handoff:92
already records "No exams published for this intake."). Nothing about
exams-endpoint normalisation can be claimed from this probe; §3 therefore
never sends a stripped key to the exams endpoint.

Campus week file (`CAMPUS_URL`, `portal.rs:26`; `ScheduledClass.intake`
renamed `INTAKE`, `portal.rs:61-62`): 200, ~19 MB, 35,184 rows, 1,229
distinct intakes (counts in §1.5). It is current-week only, cached as
`weektimetable-{monday}.json` with older weeks deleted
(`crates/apu-core/src/portal.rs:277-310`), and an empty week is a Parse
error (`portal.rs:327-328`) — i.e. exactly the weeks where the pool would
be empty are the weeks the current code already surfaces as load failures.

### 1.7 Candidate sources, honestly assessed

| Source | Available without new sync? | Coverage / limits |
|---|---|---|
| (a) Server normalisation (timetable-print / exams) | Partially true: case only (timetable-print, proven §1.6); separators/suffix/prefix **not** normalised; exams unknown | Cannot fix the group-blank Quick Lookup path at all — that timetable is filtered client-side from the campus file (`QuickLookupViewModel.kt:257`). Useful only as verification, never as the mechanism |
| (b) Campus week dataset `weektimetable` | Yes — already downloaded for Rooms and for group-blank Quick Lookup (`portal.rs:269-310`, `ApuRepository.kt:23`) | Distinct `INTAKE` values are real candidates for intakes teaching *this week* (1,229 of them). Misses future/exams-only intakes and break weeks (empty-file Parse error, `portal.rs:327-328`) |
| (c) Saved intakes on device (≤5) | Yes — `SavedLookupStore`, already loaded into UI state (`QuickLookupViewModel.kt:83-85` init) | Tiny but always present, works offline, and is exactly the codes this user re-types |
| (d) User's own profile intakes | Yes — `EngineConfig.intake` + `availableIntakes` via `repository.loadConfig()` (`ApuRepository.kt:16`; persisted from TP sync, `config.rs:17-20`) | Covers the user's whole intake history incl. intakes absent from this week's campus file. Local-file read; no auth, no network |

**No new bundled dataset sync is needed, and none is proposed.** Sources
(b)+(c)+(d) are honest, already-on-device candidates; a bundled/downloaded
full intake directory would add staleness and sync surface to cover only
the residual case (a stranger's future intake with no classes this week),
which §3 handles by *not blocking* legacy behaviour rather than by
inventing candidates. If a future probe showed the campus file lacked a
usable `INTAKE` field, §1.6's field evidence (`portal.rs:61-62` + probe
counts) is what would have to be re-proven first.

### 1.8 Prior specs/plans (docs/superpowers/)

- No repo spec or plan mentions fuzzy intake search. The only origin is
  the merged shortlist in the handoff (outside the repo): SubQ brainstorm
  listed "fuzzy intake search" (handoff:128); merged priority item
  "(6) fuzzy intake search from campus dataset" (handoff:129) — i.e. the
  campus dataset was the intended source from the start, matching §1.7(b).
  Fall-through after the Announcements NO-GO is recorded at handoff:169-172.
- `docs/superpowers/research/2026-12-10-announcements-spike.md` §§6-7,11 —
  NO-GO precedent and the anti-bloat pattern this slice mirrors (show a
  surface only when its condition exists; reuse existing components).
- `docs/superpowers/plans/2026-12-08-apchase-polish.md:468-526` — pinned
  `openIntake` semantics (trim+uppercase, no saved group, no config writes)
  that E4 and §3 must preserve.
- `docs/superpowers/specs/2026-12-08-room-schedule-design.md:20,45` —
  campus classes carry intake verbatim; room rows must show it so other
  groups' classes are not mistaken for the student's own (the honesty
  principle behind sending candidate-verbatim codes in §3).
- `docs/superpowers/specs/2026-11-24-apu-tui-android-app-design.md:175-179`
  — intake history/switching is profile-owned; historical group behaviour
  is explicitly unverified (warning precedent for §3's pool limits).

## 2. Options considered

| Option | What it would do | Pros | Cons | Anti-bloat judgement |
|---|---|---|---|---|
| O1 Server-normalised only | Send typed variants; trust endpoints to match | Zero client matching code | Disproven for separators (§1.6: dash/slash/no-parens = empty page server-side); exams unknown; does nothing for the client-side campus filter, which is the intake-mode timetable path | **Reject as the mechanism.** Case-insensitivity is already handled by today's uppercase; keep probe facts as verification only |
| O2 Client normalisation rules only (rewrite typed → canonical, send rewritten) | Strip separators/case, maybe drop `(…)` or equate `APD`/`APU`, fetch with the rewritten string | Fixes campus filter, exams path and cache keys in one move | Silent-rewrite risk is real in this dataset: bare vs `(BIS)` vs `(ISS)` and `APD` vs `APU` are distinct real intakes (§1.5-1.6); sending an invented stripped form to servers is unproven (exams inconclusive, timetable-print separator-strict) | **Adopt only the safe half:** alphanumeric-key *matching*, but always send a known candidate's verbatim code; never equate prefix or suffix silently |
| O3 Suggestion list from campus dataset | Distinct campus intakes as "did you mean" candidates | Honest candidates; zero new network (classes already fetched in this branch); large real coverage (1,229) | Current-week only; pool must never be rendered unfiltered; silent-week/future intakes absent | **Adopt** as the near-miss source, capped at 3, shown only on an empty result |
| O4 Did-you-mean from saved/profile only | Suggest from ≤5 saved + own history | Smallest possible; works offline; zero pool-size questions | Misses the primary use case — looking up *another* student's intake, whose code is by definition not saved/profile | **Adopt as pool supplement, reject as sole source** |
| O5 Bundled/downloaded intake directory | Ship or sync a full intake list | Covers future intakes | New sync + staleness + size; no source endpoint exists in the repo; contradicts "reuse existing data paths" | **Reject.** §1.7 proves honest on-device sources exist; O5 is not the only honest source |

## 3. Recommended smallest slice

One pure matcher + wiring in the existing Quick Lookup load path + one
suggestion block reusing existing chip UI. No Rust, no FFI, no endpoint,
no navigation, no new component.

### 3.1 Normalisation and matching rules (pure, unit-tested)

New pure Kotlin file in the profile package (e.g. `IntakeSearch.kt`, no
Android dependencies, following the pure-rules precedent of
`banner/BreakBanner.kt`). Definitions are exact:

- `key(code)` = `code.uppercase(Locale.ROOT)` with every character outside
  ASCII `A-Z`/`0-9` removed. (ASCII-only: no invented Unicode equivalences;
  `Locale.ROOT` avoids locale-sensitive casing. Parentheses, spaces, `-`,
  `/`, `_` all disappear from the *key only*.)
- Candidate pool entries are verbatim codes (trimmed, non-blank), deduped
  by verbatim string.
- **R0 — verbatim match:** exactly one candidate whose
  `trim().uppercase(Locale.ROOT)` equals the typed value likewise. (Today's
  implicit behaviour, made explicit; protects the bare-code case.)
- **R1 — unique key match:** no R0, and exactly one candidate with
  `key(candidate) == key(typed)` and `key(typed)` non-empty → resolve to
  that candidate's verbatim code.
- **Ambiguous key:** more than one candidate shares the typed key and none
  is R0 → no auto-resolution; those candidates head the suggestion list.
- **R2 — suffix family (suggestion only):** candidate key starts with the
  typed key, or the typed key starts with the candidate key, keys differ,
  and the shorter key is at least 6 characters. (Catches bare↔suffixed
  relations without ever auto-picking, because bare/`(BIS)`/`(ISS)` are
  distinct intakes.)
- **R3 — prefix swap (suggestion only):** replacing a leading `APD` with
  `APU` (or vice versa) in one key yields the other key exactly.
- **No edit distance in this slice.** One digit (`2605` vs `2606`) is a
  different intake month; structural ranks only.
- Suggestion ranking (deterministic): ambiguous-key set first (verbatim
  A–Z), then R2, then R3; within a rank, saved/profile-sourced candidates
  before campus-only, then verbatim A–Z. Cap **3**. A suggestion is a
  candidate verbatim code; tapping it calls the existing `useIntake(code)`
  (which reuses a saved group when the code is saved, else group blank).

### 3.2 Pool assembly (existing data paths only)

In `QuickLookupViewModel.loadData`, intake mode only (`identity.tp == null`):

- Group-blank branch (typed intake, saved tap without group, Profile View):
  pool = distinct non-blank `intake` values from the campus classes this
  branch **already fetched** (`portal.rs:61-62` field; extraction is a
  `mapNotNull { it.intake?.trim()?.takeIf { it.isNotEmpty() } }.distinct()`
  over the in-memory list — no extra call, nothing persisted)
  ∪ saved-intake codes ∪ profile codes (`repository.loadConfig()`:
  `intake` + `availableIntakes`; a load failure contributes nothing).
- Saved-with-group branch (timetable-print path): pool = saved ∪ profile
  only. This branch today never fetches the campus file; this slice does
  not add that fetch. (Asymmetry accepted and device-checked, §5.4.)
- TP branch: pool unused; identity remains the server-verbatim profile
  intake; suggestions always empty.
- Resolution (R0/R1) is applied **before** the exams fetch and before the
  timetable filter/fetch, and `state.identity` is updated to the resolved
  verbatim code, so the existing Identity/Intake rows transparently show
  the code actually used. If no unique resolution exists, the identity is
  the typed `trim().uppercase()` exactly as today — legacy behaviour,
  including for a real future intake absent from every pool (its exams
  still load; nothing is blocked).

### 3.3 Behaviour per entry point

| Entry point | Behaviour in this slice |
|---|---|
| E2 Quick Lookup typed intake | R0/R1 canonicalisation over the full pool; near-miss chips (§3.4) when unresolved **and** the loaded timetable is empty; otherwise byte-for-byte today's behaviour |
| E3 Saved chip tap | Same resolution in `loadData`; saved group still honoured on the timetable-print branch (pool = saved∪profile there) |
| Save intake button | Unchanged code path; saves the (possibly resolved) identity intake, so the canonical form is what gets stored |
| E4 Profile View (`openIntake`) | Unchanged; server-verbatim values hit R0, so no visible change expected |
| E5 TP chips / E1 onboarding / E6 attendance | Unchanged |

### 3.4 UI copy (exact strings)

New string, one only — a label above suggestion chips in the result
screen, placed below the Group-unknown notice
(`QuickLookupScreen.kt:213-214`) and above the Reload/Save row, rendered
only under the §3.5 gate, heading semantics like the "Saved intakes"
heading (`QuickLookupScreen.kt:159`):

- `"Did you mean one of these intake codes?"` — chips are candidate
  verbatim codes in the existing `BoardAction` Filter style already used
  for saved intakes, ≥48dp targets.

Kept verbatim (no new error copy anywhere): "Enter a TP number or intake
code." (`QuickLookupViewModel.kt:165`); "Couldn't find that TP or intake.
Check it and try again." (`QuickLookupViewModel.kt:185`, TP mode only);
"Group is unknown for this intake." + "Classes and exams are matched by
intake code only." (`QuickLookupScreen.kt:213-214`); "No classes for this
week." (`QuickLookupScreen.kt:310`); "No exams published for this intake."
(`QuickLookupScreen.kt:367`); the three partial-failure notices
(`QuickLookupViewModel.kt:269-272`). Deliberately no "that code was wrong"
claim: a real intake can legitimately have an empty week (§1.3), and the
chips are offers, not corrections. Auto-resolution (R1) needs no copy —
the Intake row already displays the resolved code.

### 3.5 State, loading and error behaviour

- `QuickLookupUiState` gains `suggestions: List<String> = emptyList()`.
  Cleared in `lookup()` start, `openIntake`, `useIntake`, `selectIntake`,
  `clear()`, and `onQueryChange` (form phase). Set once, in the same final
  state update that publishes classes/exams (`QuickLookupViewModel.kt:265-280`
  region), so chips never appear against stale rows.
- Render gate: `!loadingData && classes.isEmpty() && suggestions.isNotEmpty()`.
  (`classes`, not the day-filtered `visibleClasses`: a timetable with
  classes on other days is not a dead end.)
- Campus fetch failure in the group-blank branch: `timetableClasses` is
  null today and the branch's dataError copy fires
  (`QuickLookupViewModel.kt:269-272`); pool falls back to saved∪profile,
  R0/R1 may still resolve from those, suggestions likewise. No new copy.
- Exams failure: unchanged partial-state behaviour; suggestions are
  computed from the pool regardless of the exams outcome, but resolution
  only ever *replaces the argument* with a candidate verbatim code already
  known to the servers that published it.
- `loadConfig()` failure: captured, contributes an empty profile pool;
  never surfaces as a new error (the lookup itself is public-data-only).

### 3.6 Signed-out parity

Quick Lookup uses only public data (profile S3 sync, campus S3 file,
timetable-print, exams — `portal.rs:26-28`) and the local config file; it
references no auth/session type today. This slice adds no auth dependency:
matching behaves identically signed in or out, preserving the product
promise "The public features work without signing in" (`README.md:17`).
Attendance (the signed-in tier) is untouched.

### 3.7 Expected file touch list (for the implementer; nothing changed by this spec)

- Create `android/app/src/main/java/com/bdhackers/aputui/profile/IntakeSearch.kt` (pure matcher, §3.1).
- Edit `profile/QuickLookupViewModel.kt` (pool assembly in `loadData`, resolution before fetches, `suggestions` state + clearing).
- Edit `profile/QuickLookupScreen.kt` (suggestion label + chips in `LookupResult`; thread the existing `onUseIntake` callback into it).
- Edit `profile/SavedLookupStore.kt` (**separable step 4**): `save`/`remove` dedupe by `key()` instead of exact string, so separator variants share one of the 5 slots; latest verbatim form retained, order semantics (`takeLast`) preserved.
- Tests: `IntakeSearchTest.kt` (new), additions to `QuickLookupViewModelTest.kt`, `SavedLookupStoreTest.kt`, `QuickLookupScreenTest.kt`.
- No Rust/FFI/Gradle/endpoint changes. Effort: S (≈0.5–1 day incl. tests, +0.5 day device).

## 4. Explicitly out of scope

1. Onboarding TP fuzziness or copy changes, and any manual intake/group
   entry at onboarding (none exists, §1.2). Group-code search anywhere
   (no group field is typed anywhere in the app).
2. Bundled or downloaded intake directory; any new sync, endpoint, or
   persistence of the distinct-intake pool.
3. Sending a stripped/normalised key to any server; silent `APD`↔`APU`
   equivalence; silent suffix dropping/adding (bare ↔ `(ISS)`).
4. Edit-distance/digit-typo correction (`2605`→`2606`) in this slice.
5. Reliance on exams-endpoint normalisation (unproven, §1.6) or on
   timetable-print `APD`/`APU` content equality (unproven, §1.6).
6. Attendance `INTAKE_CODE` handling (server-derived, signed-in, E6).
7. Profile screen rows, TP-mode chip behaviour, week navigation semantics
   (pool is the current-week campus file even when the lookup views other
   weeks — existing campus-branch behaviour, noted as a limitation).
8. Migrating pre-existing variant cache files (24 h stale rule,
   `crates/apu-core/src/cache.rs:14`, makes this unnecessary).

## 5. Test plan

Fixtures use pattern-accurate synthetic codes (`APU1F2501XX(ISS)` family),
per repo convention of synthetic-only test values.

### 5.1 Pure matcher unit tests (`IntakeSearchTest`)

- Case: `apu1f2501xx(iss)` R0-matches `APU1F2501XX(ISS)`; key equality
  under `Locale.ROOT` for a code containing `I` (`APD1F2501IT(ISS)`).
- Separators: `"APU1F2501XX (ISS)"`, `"…XX-ISS"`, `"…XX/ISS"`, `"…XX_ISS"`,
  surrounding whitespace → same key `APU1F2501XXISS`; unique pool hit → R1.
- Prefix variants: typed `APD1F2501XX(ISS)` never resolves to
  `APU1F2501XX(ISS)` (both real); with only the APU form in pool, it is an
  R3 suggestion, cap respected.
- Programme suffix: pool = bare + `(BIS)` + `(ISS)`, typed bare → R0 bare,
  no suffix auto-pick. Pool without bare, typed bare → R2 suggestions only.
  Typed `(ISS)`-with-parens vs bare-only pool → R2 suggestion, no resolve.
- Ambiguity: pool `["AB1-2", "AB12"]`, typed `"AB 12"` → no resolution;
  both verbatim codes head suggestions in A–Z order.
- Near-miss ranking: typed bare `APU1F2501XX`; pool campus =
  `[APU1F2501XX(BIS), APU1F2501XX(ISS), APD1F2501XX(ISS)]`, saved =
  `[APU1F2501XX(CE)]` → suggestions exactly
  `[APU1F2501XX(CE), APU1F2501XX(BIS), APU1F2501XX(ISS)]` (saved-first
  within R2, then A–Z; R3 `APD…` cut by cap 3). Second fixture: R2 before
  R3 when both present and cap allows.
- Guards: typed `"APU1"` (key < 6) yields no R2; separator-only `"---"`
  yields empty key → no resolution, no suggestions; blank candidate
  strings excluded from pool.
- No-match: typed `ZZZ9999ZZ` → empty suggestions. Digit near-miss:
  typed `APU1F2502XX(ISS)` vs pool `APU1F2501XX(ISS)` → **empty**
  suggestions (pins the no-edit-distance rule).

### 5.2 ViewModel tests (`QuickLookupViewModelTest` additions)

- Typed `"apu1f2501xx iss"` (lowercase, space, no parens) with fake campus
  candidate `APU1F2501XX(ISS)` → identity intake is the candidate verbatim,
  classes are the candidate's, `examQueries == ["APU1F2501XX(ISS)"]`
  (typed form never sent), `profileQueries` empty, `saveConfigCalls == 0`.
- Typed bare code absent from pool but suffixed siblings present → identity
  unchanged (typed-upper), classes empty, `suggestions` = up to 3 suffixed
  codes; tapping path via `useIntake(suggestion)` loads that intake.
- Typed gibberish → identity unchanged, suggestions empty, existing empty
  states unchanged, no new error string.
- Campus fetch throws + saved variant present → canonicalises from
  saved∪profile pool; campus and saved both miss → legacy typed-upper
  identity and the exams query still happens with the typed code.
- TP mode regression: profile intake `INTAKE-B` is never canonicalised or
  suggested, even if a saved variant key-collides (existing TP tests stay
  green; `selectIntake` clears suggestions).
- Suggestions cleared by `clear()`, `openIntake`, and a fresh `lookup()`;
  `openIntake("   ")` still no-ops (existing test at
  `QuickLookupViewModelTest.kt:115-118`).

### 5.3 Store tests (`SavedLookupStoreTest`, step 4)

- Save `APU1F2501XX(ISS)` then save `apu1f2501xx-iss` → one entry, latest
  verbatim retained, cap-5 `takeLast` order preserved.
- `remove("APU1F2501XX ISS")` removes the `(ISS)` entry; existing
  separator/format tests (`SavedLookupStoreTest.kt:36-51`) stay green.

### 5.4 Compose tests (`QuickLookupScreenTest`)

- Empty-classes result with suggestions → heading
  "Did you mean one of these intake codes?" and each chip displayed; tap
  fires `onUseIntake` with the candidate verbatim.
- No suggestions → heading absent (`assertCountEquals(0)` pattern,
  cf. `QuickLookupScreenTest.kt:227`); non-empty classes → block absent
  even if `suggestions` is non-empty.
- Chips keep ≥48dp tap targets at 200% font scale (existing pattern,
  `QuickLookupScreenTest.kt:282,287`); loading state shows no chips.

### 5.5 Device checks (Tab A, later step; public features, no sign-in needed)

- Type `apu2f2606it iss` (lowercase, space, no parens) → lands on
  `APU2F2606IT(ISS)` classes; Intake row shows the canonical code.
- Type bare `APU2F2606IT` → bare intake's own classes (exact R0), identity
  shows bare — proves no silent `(ISS)` pick.
- Type `APD2F2606ITISS` → `APD2F2606IT(ISS)` classes via unique key.
- Type a digit-typo (`…2605…`) → unchanged empty states, **no** chips
  (pins no-edit-distance on device data).
- Type gibberish sharing the `APU2F2606IT` base with a wrong suffix →
  empty states plus similar-code chips; tap a chip → that intake loads.
- Exams: pick an intake with published exams, type a separator variant →
  exams shown for the canonical code (closes the §1.6 exams unknown on
  real data; record counts only).
- Airplane mode: saved-code variant still canonicalises from saved∪profile
  or falls back legacy — either way no crash and no raw error copy;
  repeat the first check signed out of attendance to confirm parity.
- Saved-with-group asymmetry (§3.2): tap a saved variant that carries a
  group → timetable loads for the saved/profile-resolved code or legacy
  code; record which, no empty-screen regression vs today.

## 6. Risks and unknowns needing verification

1. **Exams-endpoint normalisation: unknown** (§1.6 — target intake has no
   published exams, all variants `[]`). Mitigated by design (candidate
   verbatim is always sent); closed by the §5.5 exam-bearing-intake check
   before claiming the exams path is "fixed".
2. **`APD` vs `APU` timetable equality: unproven.** Same size/row count,
   bodies differ (echo at minimum). The design never relies on it — prefix
   swap is suggestion-only (R3).
3. **Current-week pool window.** Break weeks and pre-term future intakes
   have empty/absent campus pools (`portal.rs:327-328` Parse path);
   saved∪profile still works, and the non-blocking legacy fallback keeps
   exams-only lookups alive. Documented limitation, not a blocker.
4. **Key collisions between real codes** (two published codes differing
   only by separators): handled by the no-auto-pick ambiguity rule;
   whether any exist in the 1,229-code set is worth a one-off count during
   implementation, from the already-fetched list, retaining counts only.
5. **Pool size/perf:** ~19 MB / 35k rows already in memory on this path
   today; distinct-extraction is trivial. The pool is never persisted or
   rendered unfiltered (cap 3). No new memory retention beyond the load.
6. **Case-folding:** existing call sites use locale-default `uppercase()`;
   the new matcher uses `Locale.ROOT`. Codes are ASCII; device check with
   a lowercase `i`-bearing code (§5.5 first check) covers it.
7. **Week navigation:** pool reflects the current-week campus file while
   the lookup can view other weeks (pre-existing campus-branch behaviour);
   a suggestion tapped loads the current week via `useIntake`/`openIntake`
   semantics. Accepted for this slice; revisit only with evidence.

## Appendix: reproduction (read-only)

- `rg -n -i "intake" android/app/src/main crates docs/superpowers` —
  entry-point and anatomy evidence (§1.1–1.5).
- `rg -n "trim\(\)\.uppercase|uppercase\(\)|to_lowercase|percent_encode|room_search_matches"`
  — confirms no intake normaliser exists (§1.1).
- Shape-only probes (§1.6): unauthenticated GETs to
  `https://api.apiit.edu.my/examination/{variant}`,
  `https://api.apiit.edu.my/timetable-print/index.php?Week=2026-12-07&Intake={variant}&Intake_Group=G1&print_request=print_tt`,
  and `https://s3-ap-southeast-1.amazonaws.com/open-ws/weektimetable`,
  recording status/bytes/row-counts/body-equality only.