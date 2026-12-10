# APChase emergency hotline tap-to-dial — design spec

Date: 2026-12-12
Scope: design scoping + authoritative-number spike for the final
APChase shortlist slice ("Emergency hotline tap-to-dial button —
Effort S, static ACTION_DIAL, two numbers as labelled") in
`C:\Users\popob\Desktop\Projects\apu-tui` at HEAD `22b8b25`.
This file is the only file written. No app/Rust source was edited,
no Gradle was run, no phone/tablet was touched, nothing was signed
into, and no `tel:` URI was invoked anywhere in this spike —
numbers were read as published text/hrefs from public pages and the
public APSpace bundle only. The two hotline numbers quoted below
are public operational numbers APU itself publishes for display to
all students (in-app modal, public guide page, public support
page); no other personal data is quoted anywhere in this spec
(named accommodation contacts present on the guide page are
excluded from scope and their numbers are not reproduced).

## Verdict: GO-WITH-CONDITIONS

Build only the narrow slice in §6, and only after condition C2
passes. The pinned pair is verified digit-for-digit in three
official presentations that agree with each other:

- **017-238 1300** — APSpace live hotline modal row 1
  ("APU Security/Emergency Hotline", `tel:017-238 1300`) =
  apu.edu.my guide "Night Hotline 017-2381300 (7:00 pm - 7:00 am)"
  = APSpace support page "APU Security / Emergency Hotline
  HP : 017-238 1300 7:00 PM – 7:00 AM".
- **017-379 1700** — APSpace live hotline modal row 2
  ("Weekends, Public Holidays Only", `tel:017-379 1700`) =
  apu.edu.my guide "Off-Day Hotline 017-3791700 (Weekends and
  public holidays, 7:00 am - 7:00 pm)" = support page
  "Weekends, Public Holidays Only HP: 017-379 1700
  7:00 AM – 7:00 PM".

Conditions:

- **C1 — pin exactly this pair, nothing else.** The same bundle
  chunk also carries a second hotline-shaped template showing
  "Police" / 999 and "Campus Security" / "+60 12-345 6789"
  (§4.2). That template is never presented (no outlet, not the
  component `presentHotline()` opens) and its campus number is a
  sequential placeholder pattern. It is excluded in full; §5
  states when its presence would flip this verdict.
- **C2 — re-verify at implementation start.** Re-fetch the two
  live sources in §4.3/§4.4 by the §1 method on the day
  implementation begins and confirm both digit strings (and the
  Night/Off-Day labels/hours) are unchanged; record the date in
  the constants file comment (§6.2). Any disagreement = STOP,
  re-spike (§5 trigger 1).
- **C3 — placement is Profile only** (§6.1). No Today block, no
  header/overflow entry, no new route/tab in this slice.
- **C4 — dialer only.** `ACTION_DIAL` with the §6.3-built
  `tel:` URI; **never** `ACTION_CALL`; no `CALL_PHONE`
  permission (manifest keeps its single `INTERNET`
  permission). The user always presses call themselves in the
  dialer.
- **C5 — device verification before close** (§8.3): on Tab A,
  each row opens the dialer pre-filled with the pinned digits,
  no call placed, Back returns cleanly, readable at 200% font.

No number in this slice comes from memory, from the national
emergency number, or from the staff switchboard. If C2 fails, or
if a supervised APSpace observation ever shows the §4.2 template
presented live, the verdict flips to **NO-GO** (§5) — never fill
the gap with a remembered/guessed number.

## 1. What was checked (method)

1. Repo searched for `hotline`, `emergency`, `security`, `dial`,
   `tel:`, `ACTION_DIAL`, `ACTION_CALL`, `CALL_PHONE`,
   `IcsShareHelper` across `android/app/src/main`, tests, and
   `docs/`; Board/Profile/Today/header precedents read in full
   where cited (§2). Prior docs read (§3), including the
   lecturer-sheet spec's hotline/switchboard distinction.
2. APSpace bundle fetched **publicly, unauthenticated**, by the
   announcements-spike method
   (`docs/superpowers/research/2026-12-10-announcements-spike.md`
   §1/§4): landing HTML → script hashes → `main.js` → runtime
   chunk map → tabs route chunks → dashboard lazy chunk. Bundle
   text was searched in-script for the hotline labels/keywords,
   `tel:` hrefs, and phone-shaped strings; only the hotline
   template/label/href strings were retained.
3. Official APU public web fetched directly (no sign-in):
   `https://apu.edu.my/guide-new-apu-students` (live),
   `https://apspace.sites.apiit.edu.my/support-page/` (live),
   plus the two search-indexed deep URLs for health/emergency
   contacts (now 404, §4.4). Page <title>, HTTP status, date
   headers, and published/modified meta were recorded where
   present; bodies were reduced to the hotline passages quoted.
4. No authenticated APSpace call, no form submission, no
   credential/token/cookie use, no `tel:` invocation, no phone
   or tablet contact, no Gradle run.

## 2. Repo evidence

### 2.1 No dial/tel precedent exists — display-only rows today

- Repo-wide over `android/app/src/main`: `ACTION_VIEW`,
  `ACTION_DIAL`, `ACTION_SENDTO`, `mailto:`, `tel:`,
  `UriHandler`/`openUri` = **0 hits** (same finding as the
  lecturer spike, `2026-12-12-lecturer-sheet-design.md:130-137`,
  still true at HEAD `22b8b25`). `hotline`/`emergency` appear
  only in docs (lecturer/shuttle specs), never in app source.
  This slice's dial intent would be first-of-kind and must copy
  the one intent precedent (§2.2).
- Rows are display-only by construction: `BoardRow`
  (`ui/theme/Board.kt:266`, `fun BoardRow`) has no click
  parameter and no `clickable` modifier.
  The tap precedents to reuse are: `BoardAction`
  (`Board.kt:342`, 48dp minimum height at `:379`,
  `clickable(role = Role.Button)`) and the Rooms clickable row
  (`rooms/RoomsScreen.kt:201-207`: `fillMaxWidth`,
  `heightIn(min = 48.dp)`, `clickable(role = Role.Button)`,
  `semantics { contentDescription = ... }`). §6.4 wraps the
  display row in the Rooms shape rather than inventing row UI.
- Manifest today carries exactly one permission,
  `INTERNET` (`android/app/src/main/AndroidManifest.xml:5`).
  The slice adds none.

### 2.2 The one intent precedent: ICS share guard-and-catch

`schedule/IcsShareHelper.kt:8-31` (full file): builds the
intent, fires it inside `try { ... } catch (e: Exception) {
false }`, returns `Boolean` ("true iff the user-visible action
was shown"). It is threaded from navigation, which captures
`LocalContext.current` at the route and closes over it
(`navigation/AppNavigation.kt:204,232` — Timetable route).
The screen turns `false` into an Alert notice in the exact
voice "Could not create the calendar file. Try again."
(`schedule/TimetableScreen.kt:187-192`), from a defaulted
callback (`onExportCalendar: () -> Boolean = { false }`,
`TimetableScreen.kt:69`). §6 pins the same four-part shape for
dialling: helper returns `Boolean`, navigation supplies the
`LocalContext` callback, screen owns the failure notice with
the pinned copy in §6.5. There is no existing `openUrl`/dial
helper to reuse.

### 2.3 Profile screen structure (placement candidate)

`profile/ProfileScreen.kt` (full file read): `BoardHeader`
"Profile" (`:48`), loading/error notices, then unnumbered
`BoardSection(title = "Identity")` (`:56`) with TP/Intake/Group
`BoardRow`s, lookup/switch actions and a sync-error notice,
then `BoardSection(title = "Available intakes", ...)` (`:88`)
and the intake list. Identity rows render unconditionally
(state fallbacks render "Not set", `:57-59`); nothing in the
Identity block depends on auth state, a token, or a ViewModel
flow — the property §6.1 relies on for signed-out parity.
Route wiring is `composable(Route.Profile)` in
`AppNavigation.kt:263-296`, currently passing four callbacks
and no `LocalContext` capture (the Timetable route's `:204`
capture is the precedent to copy). Existing tests:
`ProfileScreenTest.kt` (identity rendering `:31`, switch flow,
and the 200%-font/48dp pattern at `:170-171`).

### 2.4 Header overflow precedent (placement candidate, rejected)

`BoardHeader` (`Board.kt:163`, `fun BoardHeader` at `:163`)
is a title/note row with at most one trailing `BoardAction`
and an optional overflow: a `MoreVert` `IconButton`
(`contentDescription = "More options"`, `:189-197`) opening a
`DropdownMenu` whose only item today is "Hard refresh"
(`:199-210`, present only when `onHardRefresh != null`).
Putting emergency dialling in every screen's header would
mean a `BoardHeader` signature change plus edits at all seven
call sites (Today/Timetable/Exams/Rooms/Profile/Attendance/
QuickLookup), and a two-tap overflow path is the worst
discoverability shape for an emergency affordance. Rejected
in §6.1 on both size and placement grounds.

### 2.5 Today structure (placement candidate, rejected)

`today/TodayScreen.kt` carries a numbered `01`–`04` stack
(next class / today's classes / exams / lowest attendance)
plus one unnumbered precedent block, `BoardSection(title =
"Shuttle home")` (`:354`), inserted without renumbering. An
emergency block could physically be inserted the same way —
§6.1 rejects it on clutter/product grounds, not feasibility.

## 3. Prior-docs evidence

- **Handoff brainstorm (outside repo,
  `~/.local/share/opencode/files/docs/APCHASE-HANDOFF.md`):**
  item 8 verbatim substance — "Emergency hotline tap-to-dial
  button - Effort S, static ACTION_DIAL, two numbers as
  labelled." (line 109, as cited in the lecturer spec §3).
  The logged-in observation behind it (2026-12-10, read-only
  browsing by the human) recorded the dashboard button itself
  (shield icon + "Emergency Hotline" label under the student
  name) — the premise this spike now verifies against the
  live bundle (§4.1). The merged shortlist left hotline as a
  later item (handoff lines 127-129, 191 in the lecturer
  spec's citation).
- **Lecturer spec §3 distinction (binding here):** the
  Emergency Hotline button is *static tap-to-dial numbers, not
  staff-directory data* (`2026-12-12-lecturer-sheet-design.md:41-44`).
  The staff-directory "Contact Number" is the **static
  switchboard `tel:+60389961000`** with the extension as
  display text only (`:219-220`), and §3 closes: the
  switchboard number "must never be labelled as it"
  (the hotline) (`:172-176`). This slice honours that line
  absolutely: APU's general line appears in every source
  below explicitly labelled as a general/switchboard line
  (§4.3, §4.5) and is excluded, never relabelled.
- **Announcements spike method** (`2026-12-10-announcements-spike.md`
  §1, §4): public landing/bundle fetches, route/chunk tracing,
  in-script reduction to labels/paths only. Reused unchanged
  in §1/§4; its landing hashes are re-verified identical
  below, so its `main.js` findings (including "`hotline`/
  `emergency` = 0/0 in `main.js`" — the button lives in a lazy
  chunk, §4.1) carry over.
- **Memory/frontier note** (session memory, 2026-12-10):
  "Emergency hotline is the last unstarted shortlist item:
  implement static tap-to-dial labelled numbers only after
  verifying exact numbers from the APSpace dashboard Emergency
  Hotline button or official APU pages; do not hardcode
  unverified numbers." This spike is that verification.

## 4. Number evidence (all public fetches, 2026-12-12)

### 4.1 APSpace bundle — the live modal (source of the pinned pair)

Landing `GET https://apspace.apu.edu.my/` → 200, 2,568 bytes;
scripts `runtime.8f9b87866124ea30.js`,
`polyfills.7721c0b548d99648.js`,
`main.0caa4a4148aae0d2.js` (1,273,333 bytes) — **byte-identical
hashes/lengths to the 2026-12-10 announcements spike**.
`main.js` keyword counts: "Emergency Hotline" 0, "hotline" 0,
"emergency" 0, `tel:` 0, `+603` 0 (its five "security" hits are
Angular-framework `SecurityContext` internals).

Route trace (runtime chunk map → lazy chunks, all public GETs):
`tabs` route loads chunks `8608`+`8592`+`1277`; chunk
`1277.63132f179d69797c.js` (200, 114,363 bytes) defines the
`dashboard` child → `DashboardPageModule` from chunks
`3530`+`9152`+`8592`+`4685`. Chunk
**`4685.4c6ecdc105e4b8d2.js`** (200, 89,239 bytes,
`Last-Modified: Thu, 13 Aug 2026 05:12:45 GMT`) contains the
whole hotline surface:

- **Dashboard button** (profile-card template function `pe`):
  an `ion-icon` named **`shield-outline`** (class
  `hotline-button`/`shield-icon`) followed by the text
  "** Emergency Hotline **", in a `click` listener calling
  `presentHotline()`, rendered in the profile card under the
  student's name/subtitle (the non-skeleton `ngIf` branch;
  subtitle interpolates student number + intake). This is the
  button observed in the logged-in dashboard screenshot.
- **Presenter:** `presentHotline(){ ... modalCtrl.create({
  component: q}).present() ... }` — the *only* hotline
  presentation path. The chunk contains exactly two
  `modalCtrl.create` calls (a news modal and this one).
- **Modal component `q`** (selector `app-hotline-modal`):
  header title "**Emergency Hotline**", close icon dismissing
  the modal, then two `ion-item` rows whose `href` attributes
  are the tap targets (Ionic `tel:` links), each with a
  `call-outline` icon:
  - Row label "**APU Security/Emergency Hotline**", display
    text "** 017-238 1300 **", `href="tel:017-238 1300"`.
  - Row label "**Weekends, Public Holidays Only**", display
    text "** 017-379 1700 **", `href="tel:017-379 1700"`.
- Tapping a row in APSpace therefore follows a plain `tel:`
  hyperlink (the OS dialer opens pre-filled; APSpace itself
  places no call). There is no page route involved for the
  live modal: chunk `262.f11cde731f426e44.js` (411 bytes),
  loaded by the leftover `hotline-modal` route, is an empty
  `HotlineModalPageModule` stub declaring no component — dead
  route, no UI, no numbers (recorded for completeness;
  nothing to pin from it).

Note the live modal's row-label asymmetry, which §6.1/§6.2
must handle honestly: row 1's label names the service but
gives no hours; row 2's label *is* its availability qualifier.
Neither label alone says the first number is the night
number. The official web source (§4.3) supplies the missing
Night/Off-Day + hours labelling for the identical digits, and
§6 pins display rows from that fuller labelling while keeping
the bundle's number formatting.

### 4.2 APSpace bundle — the dead template (EXCLUDED, do not ship)

The same chunk defines a second hotline-shaped template
function `Ht`, registered in the dashboard template as an
`ng-template` (template index 75). Its content, verbatim:

- Header title "**Emergency Hotline**", a "**Close**" button,
  heading "**Call Now:**"
- Row "**Police**", button text "**999**",
  `href="tel:999"`.
- Row "**Campus Security**", button text "** +60 12-345 6789 **",
  `href="tel:+60123456789"`.

Why this is excluded (C1):

1. **It is never presented.** `ngTemplateOutlet` occurs
   **0 times** in chunk `4685`; the only hotline presenter
   opens component `q` (§4.1), and neither of the chunk's two
   `modalCtrl.create` calls passes this template. No other
   fetched chunk references it (it is a chunk-local template
   function, not exported).
2. **Its campus number is a placeholder pattern.**
   "+60 12-345 6789" / `tel:+60123456789` is the canonical
   sequential dummy (`123456789`) — no authoritative source
   presents it as a real campus-security number, and §4.3's
   live official pages give a different pair entirely.
3. The "999" alongside it therefore inherits the template's
   unreliability: §7 excludes 999 from this slice (the live
   modal does not present it). If a future supervised
   observation shows this template actually presented to
   students, that is §5 trigger 2 (STOP) — APSpace would be
   showing a placeholder, and neither pair may be copied
   until APU clarifies.

### 4.3 Official APU web — live guide page (label/hours source)

`GET https://apu.edu.my/guide-new-apu-students` → **200**,
title "**Guide for New APU Students | APU**". Under the
heading "**Security or Safety Related Issues**", verbatim:

- "**Night Hotline**" — "**017-2381300 (7:00 pm - 7:00 am)**"
- "**Off-Day Hotline**" — "**017-3791700 (Weekends and public
  holidays, 7:00 am - 7:00 pm)**"
- "**APU General Line**" — "**03-89961000 (Monday – Friday,
  8:30 am - 7:00 pm / Saturday, 8:30 am to 1:00 pm)**"
  (switchboard/general line — excluded, §4.5).

Same page, also present but **excluded from this slice and
not reproduced**: an "Emergency Contact Numbers" block of
named accommodation contacts (personal role-holders — out of
scope; digits omitted here by design), a Health Insurance
Hotline paragraph, and a trailing police/ambulance list
(including "Nationwide Emergencies 999" in an ambulance
context — §7). The page contains **no `tel:` hrefs** (numbers
are plain text) and **no published/last-updated date** was
found in its text or meta (searched); its `Last-Modified`
header tracks fetch time (dynamic), so date evidence for this
source is "live on fetch, 2026-12-12" (§4.6).

### 4.4 APSpace support page + restructured deep URLs

`GET https://apspace.sites.apiit.edu.my/support-page/` → 200,
title "**Support Page - APSpace Contents**", meta
`article:published_time` **2019-07-24** /
`article:modified_time` **2019-07-25**. Verbatim passage
(line-breaks removed):

> "General Line Tel: +603-89961000 / 1 300 888 278
> (Toll-free) Mon – Friday 8:30 AM – 7PM Saturday 8:30 AM –
> 1 PM **APU Security / Emergency Hotline HP : 017-238 1300
> 7:00 PM – 7:00 AM Weekends, Public Holidays Only HP:
> 017-379 1700 7:00 AM – 7:00 PM**"

Two search-indexed apu.edu.my deep URLs —
`/life-apu/campus-facilities/health-support-services` and
`/life-apu/student-services/guide-new-apu-students/emergency-contact-numbers`
— return **404** ("404 | APU") on direct fetch today
(including `www.` variants and trailing-slash form), i.e.
the site has been restructured since indexing. Their indexed
snippets show the same digits under "+6017-2381300" /
"Night Hotline" labels; because they 404 now they are
**recorded as restructured, not cited as live evidence** —
the live guide page (§4.3) carries the same pair. The
"+60"-prefixed presentation exists only in that stale index
snippet, which is why §6.3 pins the live sources' local
format and treats any `+60` transform as a future,
separately-sourced decision.

### 4.5 Number evidence table

| # | Number (display, verbatim) | Label (verbatim) | Hours qualifier (verbatim) | Source | Digits agree? |
|---|---|---|---|---|---|
| 1 | `017-238 1300` | `APU Security/Emergency Hotline` (modal title `Emergency Hotline`) | — (none in modal) | APSpace bundle `4685.4c6ecdc105e4b8d2.js`, component `app-hotline-modal`, `href="tel:017-238 1300"`; chunk `Last-Modified Thu, 13 Aug 2026 05:12:45 GMT` | — |
| 1 | `017-2381300` | `Night Hotline` (under `Security or Safety Related Issues`) | `(7:00 pm - 7:00 am)` | `https://apu.edu.my/guide-new-apu-students` (200 on fetch 2026-12-12; no published date on page) | **Yes — same digits** |
| 1 | `017-238 1300` | `APU Security / Emergency Hotline` (`HP :`) | `7:00 PM – 7:00 AM` | `https://apspace.sites.apiit.edu.my/support-page/` (meta modified 2019-07-25) | **Yes** |
| 2 | `017-379 1700` | `Weekends, Public Holidays Only` | (label *is* the qualifier) | APSpace bundle `4685…js` as above, `href="tel:017-379 1700"` | — |
| 2 | `017-3791700` | `Off-Day Hotline` | `(Weekends and public holidays, 7:00 am - 7:00 pm)` | `https://apu.edu.my/guide-new-apu-students` (200 on fetch 2026-12-12) | **Yes — same digits** |
| 2 | `017-379 1700` | `Weekends, Public Holidays Only` (`HP:`) | `7:00 AM – 7:00 PM` | APSpace support page (meta modified 2019-07-25) | **Yes** |
| — | `+60 12-345 6789`, `999` | `Campus Security`, `Police` (under `Call Now:`) | — | APSpace bundle `4685…js` template `Ht` — **dead template, placeholder pattern (§4.2)** | **No — excluded (C1)** |
| — | `03-89961000` / `+603-89961000` / `tel:+60389961000` | `APU General Line` / `General Line` | office hours on both pages | Guide page §4.3; support page §4.4; lecturer spec §2.4 — **switchboard, never relabel (§3)** | n/a — excluded |

Reading of the pair (all sources consistent): `0172381300` is
the night hotline (7pm–7am), `0173791700` is the off-day
hotline (weekends/public holidays, 7am–7pm). The support
page's 2019 date shows the pair has been published unchanged
for years; the bundle chunk's 2026-08-13 last-modified shows
the modal is current. Neither fact guarantees permanence —
hence C2 re-verification and §9's rot mitigation.

### 4.6 Date evidence summary

- Bundle: landing `Last-Modified Thu, 13 Aug 2026 05:12:57 GMT`
  (S3/CloudFront); chunk `4685` `Thu, 13 Aug 2026 05:12:45 GMT`;
  hashes unchanged since the 2026-12-10 spike.
- Guide page: live 200 at fetch (2026-12-12; response `Date`
  header `Thu, 10 Dec 2026 18:22 GMT`); no on-page published/
  modified date found.
- Support page: meta published 2019-07-24, modified
  2019-07-25 (oldest corroboration; numbers unchanged since).
- Restructured deep URLs: 404 at fetch 2026-12-12 (§4.4).

## 5. NO-GO / flip triggers (exact)

The slice in §6 must not be built — verdict flips to
**NO-GO** — if any of the following occurs at C2
re-verification or later, until a fresh spike resolves it:

1. **Sources disagree:** either live source (§4.3 guide page,
   §4.1/§4.4 modal/support) shows different digits, different
   Night/Off-Day assignment, or materially different hours
   than §4.5. (Today they agree; the §4.2 dead template is
   pre-adjudicated excluded, not a disagreement — unless
   trigger 2 fires.)
2. **Dead template is live:** a supervised APSpace observation
   shows the `Ht` pair (Police 999 / Campus Security
   +60 12-345 6789) actually presented to students. Shipping
   either pair would then risk copying a placeholder upstream
   is displaying; stop for APU clarification.
3. **Numbers turn personal/internal:** any pinned source
   becomes login-gated, names an individual holder instead of
   a role hotline, or is withdrawn. (Today: public guide +
   public support page + in-app modal to every student =
   operational role numbers intended for display; no
   security-through-obscurity intent is evident — APU
   publishes them on the open web.)
4. **Device prefill mismatch:** Tab A verification (§8.3)
   opens the dialer pre-filled with digits other than the
   pinned constants. Do not "fix" by editing constants to
   match the device — stop and re-spike the source.

## 6. Smallest slice (build this, only this)

Effort S confirmed: two new small files + one section in
`ProfileScreen` + one callback wiring in `AppNavigation` + tests.
No Rust/FFI change, no network, no ViewModel state, no new
route/tab/permission/resource.

### 6.1 Placement decision: Profile, new "Emergency Hotline" section

**Decision: a static section on the Profile screen**, inserted
between the Identity block and the "Available intakes" section
(`ProfileScreen.kt:56-88` — after the Identity actions/
sync-error notice, before `BoardSection(title = "Available
intakes")` at `:88`), titled verbatim **`Emergency Hotline`**
(the APSpace modal title and dashboard button label).
Rendered unconditionally (outside the loading/error `when`),
exactly like the Identity rows.

Rationale:

- **Closest analogue to APSpace.** APSpace puts the button in
  the profile card on the dashboard, directly under the
  student's name/intake subtitle (§4.1). APChase splits that
  surface into Today (schedule) and Profile (identity);
  Profile's Identity block is the direct descendant of
  APSpace's profile card. The pinned section title carries
  the same "Emergency Hotline" name.
- **Discoverability without daily clutter.** The Profile tab
  is persistently visible in the bottom bar whenever tabs
  show, so the section is one tap from any screen — the same
  tap count as APSpace's dashboard button from its tab bar.
  It does not consume Today’s daily glance space.
- **Signed-out parity is structural** (§6.6): the section is
  pure constants + a callback, renders identically with a
  blank/signed-out profile state, and needs no token, fetch,
  or ViewModel flow.

Rejected alternatives:

- **Today (under the header or as an unnumbered block):**
  maximally prominent, but Today is the numbered 01–04
  class-focused stack (§2.5); a permanent emergency block
  there either pushes class content down every day
  (clutter/desensitisation — the anti-bloat gate) or, placed
  at the bottom after `04`, is effectively undiscoverable.
  APSpace’s button prominence came from its profile card, not
  from schedule chrome; Profile (§6.1) preserves that
  prominence where it belongs.
- **Header / overflow on every screen:** §2.4 — signature
  change + seven call sites, two-tap overflow path,
  undiscoverable in an emergency, and permanent chrome on
  class-focused screens. Worst effort/discoverability ratio
  of the three.

### 6.2 Constants (pinned verbatim) + pure builder

New file `android/app/src/main/java/com/bdhackers/aputui/profile/EmergencyHotline.kt`
— pure Kotlin, **no Android imports** (the
`IcsCalendarBuilder` precedent: builder/constants pure,
Android firing isolated in the helper):

```kotlin
object EmergencyHotline {
    data class Entry(val label: String, val displayNumber: String, val hours: String)
    val NIGHT = Entry("Night Hotline", "017-238 1300", "(7:00 pm - 7:00 am)")
    val OFF_DAY = Entry("Off-Day Hotline", "017-379 1700", "(Weekends and public holidays, 7:00 am - 7:00 pm)")
    val entries = listOf(NIGHT, OFF_DAY)
    fun telUri(displayNumber: String): String =
        "tel:" + displayNumber.filter { it != ' ' && it != '-' }
}
```

Pinning notes for the implementer:

- Display strings are the **bundle's spaced format**
  (`017-238 1300`), the format APSpace shows students today;
  digits are identical in the guide page's unspaced
  presentation (`017-2381300`, §4.5). Labels/hours are the
  **guide page's** fuller labelling, mapped in §4.5 to the
  bundle's row labels (bundle row 1 "APU Security/Emergency
  Hotline" ↔ Night; bundle row 2 "Weekends, Public Holidays
  Only" ↔ Off-Day). Do not mix in the modal's row-2 label as
  a row title — as a title it mislabels the service.
- The file carries a source-attribution comment (short form;
  full evidence stays in this spec): both URLs, bundle chunk
  `4685.4c6ecdc105e4b8d2.js`, "verified 2026-12-12 (C2
  re-verified <implementation date>)", and one line warning
  that the bundle's dead `Ht` template numbers (999 /
  +60 12-345 6789) are excluded placeholders — never ship
  them. This comment is the §9 rot mitigation; keep it with
  the constants.
- `entries` is the single source the UI iterates (§6.4);
  order is Night first, Off-Day second (both sources'
  order).

### 6.3 Dial URI construction (pinned format)

`telUri` (§6.2) **strips spaces and dashes only** — no other
transformation: no `+60` insertion or removal, no trunk-`0`
handling, no digit validation/reformatting. Pinned results:

- `telUri("017-238 1300")` = **`tel:0172381300`**
- `telUri("017-379 1700")` = **`tel:0173791700`**
- `telUri("+60 17-238 1300")` = **`tel:+60172381300`**
  (builder-level pin only: a leading `+60` present in an
  input is preserved exactly — the shipped constants are in
  the live sources' local `017-…` format, into which the
  builder inserts nothing)

Format rationale: every *live* source presents the local
format — the bundle's own hrefs are `tel:017-238 1300` /
`tel:017-379 1700`, the live guide page prints `017-2381300`,
the live support page prints `017-238 1300`. The only `+60`
presentation found is in a search-index snippet for a page
that now 404s (§4.4); inventing a `+60` transform from that
would violate the verbatim-source rule. Local-format dialling
is what APSpace itself does, and the dialer on a Malaysian
device accepts it identically; §8.3 verifies the prefill
digits on Tab A. If a future live `+60` source is pinned,
only the constants change — the builder already preserves
`+60` (third pin above).

### 6.4 Firing helper + screen wiring

New file `…/profile/EmergencyDialHelper.kt` (Android side,
mirrors `IcsShareHelper.kt:8-31` catch-all shape):

```kotlin
object EmergencyDialHelper {
    fun dial(context: Context, displayNumber: String): Boolean {
        return try {
            context.startActivity(
                Intent(Intent.ACTION_DIAL, Uri.parse(EmergencyHotline.telUri(displayNumber)))
            )
            true
        } catch (e: Exception) {
            false
        }
    }
}
```

Pinning: `ACTION_DIAL` only — **never `ACTION_CALL`**, no
`CALL_PHONE` permission anywhere (manifest unchanged, §2.1);
no intent flags (navigation passes the Activity context,
ICS precedent — adding `FLAG_ACTIVITY_NEW_TASK` would mask
context bugs); every `Exception` (including
`ActivityNotFoundException` on a dialer-less device) → `false`.

Screen (`ProfileScreen.kt`):

- New defaulted parameter
  `onDialEmergency: (String) -> Boolean = { false }`
  (Timetable export precedent, `TimetableScreen.kt:69`) so
  previews/existing tests compile unchanged.
- Screen-level `var dialFailed by remember { mutableStateOf(false) }`.
- Section (§6.1) renders `BoardSection(title = "Emergency Hotline")`,
  then, if `dialFailed`, the §6.5 notice, then one row per
  `EmergencyHotline.entries` entry: a
  `Box(Modifier.fillMaxWidth().heightIn(min = 48.dp)
  .clickable(role = Role.Button) { dialFailed = false;
  dialFailed = !onDialEmergency(entry.displayNumber) }
  .semantics { contentDescription = "Call " + entry.label + " " + entry.displayNumber })`
  (Rooms row precedent, `RoomsScreen.kt:201-207`) wrapping
  `BoardRow(leading = entry.label, value = entry.displayNumber,
  footerText = entry.hours)`. Exact semantics strings:
  `Call Night Hotline 017-238 1300` /
  `Call Off-Day Hotline 017-379 1700`. `BoardRow`'s trailing
  rule renders inside the tap area — acceptable (the ICS room
  chip precedent puts its action inside `BoardRow`'s actions
  slot the same way).
- Both rows always render, in both hours regimes — **no
  time-of-day logic** decides which number is emphasised
  (the dialer/user chooses; inventing urgency shading from
  device-local time vs APU hours would be new behaviour
  neither source specifies).

Navigation (`AppNavigation.kt`, Profile route `:263-296`):
capture `val context = LocalContext.current` at the top of
the `composable(Route.Profile)` block (Timetable precedent
`:204`) and pass
`onDialEmergency = { display -> EmergencyDialHelper.dial(context, display) }`.

### 6.5 No-handler copy (exact string)

When the dial callback returns `false` (no dialer/activity
to receive `ACTION_DIAL`), the screen shows, directly under
the section title and above the rows:

> **`Could not open the dialer. Try again.`**

as `BoardNotice(message = ..., tone = BoardTone.Alert)` —
the ICS failure-notice shape and voice
(`TimetableScreen.kt:187-192`: "Could not create the calendar
file. Try again."). It is cleared at the start of the next
tap attempt (`dialFailed = false` before firing, §6.4), so
it never sticks after a successful retry. No other new copy
anywhere in the slice.

### 6.6 Signed-out parity, targets, permissions

- **Signed-out parity:** the section is static constants
  rendered unconditionally in `ProfileScreen` (§6.1) — no
  auth token, no fetch, no ViewModel involvement. Within
  the composable it renders identically for signed-out/
  blank-profile state (tested §8.2). Route reachability
  itself is unchanged by this slice (existing `hasProfile`
  tab gating in `AppNavigation` is out of scope); the slice
  adds no gate of its own. This matches the product promise
  that public features work without signing in
  (`README.md:17`, lecturer spec §2.4).
- **48dp targets:** each row wrapper carries
  `heightIn(min = 48.dp)` (§6.4) regardless of font scale;
  §8.2 asserts it at 200% font following
  `ProfileScreenTest.kt:170-171`.
- **Permissions/intents:** `ACTION_DIAL` + `tel:` URI only;
  no `CALL_PHONE`, no `ACTION_CALL`, manifest untouched
  (§2.1, C4). Tapping never places a call — the dialer opens
  pre-filled and the user presses call (or Back).

## 7. Explicit out-of-scope

- **999 / 112:** not presented by the live modal (§4.1) —
  excluded. (The dead `Ht` template shows Police 999 beside
  a placeholder campus number, §4.2; the guide page shows
  "Nationwide Emergencies 999" in an ambulance context,
  §4.3. Neither is a hotline-modal entry; adding either is a
  separate decision needing its own spike.)
- **Switchboard/general line** (`03-89961000` /
  `+60389961000` / toll-free): labelled general/switchboard
  in every source (§4.5); never relabelled as emergency
  (lecturer spec §3, §3 above).
- **The §4.2 dead-template numbers** (999 /
  `+60 12-345 6789`) and the dead `hotline-modal` stub route.
- **Guide-page extras:** named accommodation contacts
  (personal), police-station and ambulance numbers, Health
  Insurance Hotline — none are the APSpace hotline pair.
- **No** location sharing, SMS/WhatsApp deep links, sharing
  intents, or "message security" actions.
- **No** new tab, route, screen, dialog/bottom-sheet (rows
  dial directly, as APSpace modal rows do), header entry, or
  Today block (§6.1).
- **No dynamic number fetching** — static constants only
  (the handoff premise, Effort S). No time-of-day switching
  between the two numbers (§6.4).
- **No shield icon asset.** Board rows are text-only
  (the `MoreVert` overflow icon is the only header icon
  precedent); the profile-card shield is APSpace chrome,
  not APChase Board vocabulary. Text rows only.

## 8. Test plan

### 8.1 Unit — pure builder + constants (`EmergencyHotlineTest`, plain JUnit)

- `telUri("017-238 1300") == "tel:0172381300"` and
  `telUri("017-379 1700") == "tel:0173791700"` (spaces/dashes
  stripped, nothing else touched).
- `telUri("+60 17-238 1300") == "tel:+60172381300"`
  (`+60` preserved when present — builder pin, §6.3; not a
  shipped constant).
- `telUri("0172381300") == "tel:0172381300"` (already-clean
  input unchanged).
- Constants pinned verbatim: `NIGHT` ==
  (`Night Hotline`, `017-238 1300`, `(7:00 pm - 7:00 am)`);
  `OFF_DAY` == (`Off-Day Hotline`, `017-379 1700`,
  `(Weekends and public holidays, 7:00 am - 7:00 pm)`);
  `entries == listOf(NIGHT, OFF_DAY)` in that order. Any
  upstream re-verification (C2) that changes a string must
  fail here first — that is the point of pinning.
- Negative pins: no entry's display number contains `999`,
  `112`, `89961000`, or `123456789`-pattern digits (§7).

### 8.2 Compose — Profile rows (`ProfileScreenTest` additions)

- Renders section title `Emergency Hotline`, both leading
  labels, both display numbers, and both hours footers
  exactly as §6.2 (assert the §6.5/§6.2 strings, not
  substrings that would pass on rewording).
- Tap row 1 fires the callback with exact display string
  `017-238 1300`; tap row 2 with `017-379 1700` (callback
  seam records the argument; URI conversion is covered in
  §8.1, firing in §8.4).
- Callback returning `false` shows
  `Could not open the dialer. Try again.`; returning `true`
  shows no notice; a second tap after failure re-fires and
  clears/replaces state per §6.5.
- Signed-out/blank state: with a default/empty
  `ProfileUiState` (blank TP/intake/group), both emergency
  rows still render (signed-out parity, §6.6).
- Font scale 200%: both row targets remain ≥48dp and all
  label/number/hours text stays readable/unclipped
  (pattern: `ProfileScreenTest.kt:170-171`).

### 8.3 Device — Tab A (per-slice device pass; NO call placed)

1. Open Profile (signed-in test profile): section `Emergency
   Hotline` visible between Identity and Available intakes;
   both rows show exact §6.2 strings.
2. Tap **Night** row → system dialer opens pre-filled with
   `0172381300` (dialer may render `+60 17-238 1300` —
   acceptable iff digits match the pin). **Do not press
   call.** Back → returns to Profile cleanly, no crash, no
   notice.
3. Tap **Off-Day** row → dialer pre-filled `0173791700`.
   Do not press call. Back → clean.
4. Repeat both taps at 200% font scale: rows readable, tap
   targets usable, nothing clipped.
5. If Tab A has no dialer activity, step 2/3 instead show
   `Could not open the dialer. Try again.` — that outcome is
   valid evidence for the no-handler path; record which
   device behaviour occurred. Screenshot evidence per slice
   convention.

### 8.4 Helper test (Robolectric, ICS-manifest-test precedent)

- `EmergencyDialHelper.dial` fires an intent with action
  `ACTION_DIAL` and data `tel:0172381300` for the Night
  display string (shadow-activity assertion), returns
  `true`; with no receiving activity it returns `false`
  instead of throwing. Grep-level review pin: no
  `ACTION_CALL` / `CALL_PHONE` string anywhere in the new
  files or manifest diff.

## 9. Risks

- **Static constants rot.** APU can renumber the hotlines;
  shipped constants then dial a dead/wrong number. Mitigations
  pinned in §6.2: source-attribution comment with URLs +
  bundle chunk id + verification dates travels with the
  constants; §8.1 verbatim pins force a deliberate edit (not
  a silent drift) when numbers change; C2 re-verification at
  implementation and a re-check whenever the APSpace bundle
  hash changes (the bundle is fetched by hash in future
  spikes the same way). Residual risk accepted: the support
  page shows the pair unchanged since 2019 (§4.6), but that
  is evidence, not a guarantee.
- **Wrong-number harm is high** (an emergency affordance
  that misdials delays help). Hence the verbatim-source rule
  (no remembered national numbers, no switchboard
  relabelling, no `+60` invention), the dual-source agreement
  requirement (bundle modal *and* live web page must agree
  at C2), and the §5 flip triggers. The §4.2 dead template
  is the standing example of how a plausible-looking number
  (`+60 12-345 6789`) can sit in official code without being
  authoritative — the spec's exclusion + code comment exist
  so a future reader does not "restore" it.
- **Label semantics.** The bundle's row-1 label carries no
  hours and row-2's label is a qualifier (§4.1); §6.2 pins
  the web's Night/Off-Day + hours instead. If APU later
  redefines night/off-day coverage hours without changing
  numbers, the hours strings rot independently — they are
  pinned separately (§8.1) so re-verification catches it.
- **Local-format dialling abroad.** `tel:0172381300` assumes
  a Malaysian dial plan context (as APSpace's own hrefs do).
  Roaming users may need `+60…`; accepted for this slice
  (§6.3 rationale) — a future live `+60` source would change
  constants only, not the builder.
- **Dialer absence / OEM variance.** Tablets may lack a
  dialer or render the prefill differently (§8.3 step 5
  covers both outcomes; the no-handler copy is the designed
  degradation, never a crash — helper catch-all, §6.4).