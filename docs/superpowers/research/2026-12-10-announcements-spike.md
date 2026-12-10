# APChase announcements spike — verdict and evidence

Date: 2026-12-10
Scope: read-only spike for the proposed "current-week Announcements" feature in
`C:\Users\popob\Desktop\Projects\apu-tui`. This file is the only file written.
No app/Rust source was edited, no Gradle was run, no phone/tablet was touched,
nothing was signed into, and no token, API key, cookie, or session value was
extracted or read. The tablet's signed-in session store was not accessed.

## Verdict: GO-WITH-CONDITIONS

Build only the narrow slice in §6, and only after the single authenticated
probe in §7 passes. The public evidence proves a real, per-user
"Announcements" surface exists (the `dingdong` notifications API, with a
literal `Announcements` category, server-side read state, and an APSpace
current-week filter). It does **not** yet prove that those messages are
selective to the student's own classes — the anti-bloat gate. If the probe
shows campus-wide, unmatchable announcements, the verdict flips to **NO-GO**
(§5 gives the exact triggers).

This is distinct from APSpace **News** (`/apspace/student` etc.), which is a
public, unauthenticated WordPress-style firehose. The earlier "News firehose"
reject stands and is not revived by this spike.

## 1. What was checked (method)

1. Repo code searched for `announce*`, `dingdong`, `notification`, venue-change
   and online-switch terms across `crates/`, `android/app/src`, and `docs/`.
2. Prior docs read: the handoff brainstorm notes and the specs under
   `docs/superpowers/` (see §3).
3. Public surface probed unauthenticated from this laptop only:
   `https://apspace.apu.edu.my/` landing HTML, its JS bundle and lazy chunks
   (route names and API path names only), plus status/shape-only unauthenticated
   GETs to the named news and `dingdong` paths. No credentials, no cookies, no
   form submission, no auth bypass. Response bodies were reduced to status,
   byte length, JSON top-level key names, array counts, and category names.
   No message/post titles or body content were retained.
4. Authenticated shape inferred from (a) the app's existing auth code and
   (b) the public APSpace JS service definitions. No authenticated call was made.

## 2. Repo evidence: nothing announcements-related exists yet

Search result: **0 hits** for `announce` and 0 for `dingdong` in
`crates/`, `android/app/src`, and `docs/`. The only `notification*` hits in
docs are non-goals ("No reminders/notifications", exam-checklist spec/plan).
There is no announcement/notice/news model, endpoint, or TODO in the app.

What does exist, and is the pattern any announcements call must follow:

| Evidence | Location |
|---|---|
| Rust engine endpoints are only timetable, exams, profile, campus schedule (`APSPACE_ORIGIN`, `TIMETABLE_ENDPOINT` `https://api.apiit.edu.my/timetable-print/index.php`, `EXAMS_ENDPOINT` `https://api.apiit.edu.my/examination`) | `crates/apu-core/src/portal.rs:24-28` |
| Engine public surface: `sync_profile`, `cached/refresh_timetable`, `cached/refresh_exams`, `campus_schedule`, `next_class` — no announcements | `crates/apu-core/src/engine.rs:74-148` |
| Class tokens available for relevance matching (date, time, room, loc, module, lecturer, weekday) | `crates/apu-core/src/portal.rs:31-39` |
| Token exchange: POST `code` to `https://auth.apu.edu.my/token`, reads `token` + `user_id` | `android/app/src/main/java/com/bdhackers/aputui/auth/AuthApi.kt:10-22,42` |
| API key fetch is attendix-specific (`https://api.apiit.edu.my/attendix_key/api_key`) | `android/app/src/main/java/com/bdhackers/aputui/auth/AuthApi.kt:30-33,43` |
| Attendance summary: Bearer token only, `https://api.apiit.edu.my` + `/student/courses`, `/student/attendance?intake=…` | `android/app/src/main/java/com/bdhackers/aputui/attendance/AttendanceRepository.kt:71-82,86` |
| `x-api-key` is used only for the attendix GraphQL sign mutation, alongside Bearer | `android/app/src/main/java/com/bdhackers/aputui/attendance/SignRepository.kt:46-56,89` |
| Signed-out must stay usable: session restored only when token **and** apiKey survived; `isSignedIn` is token presence | `android/app/src/main/java/com/bdhackers/aputui/auth/AuthSession.kt:16-26` |
| 401/403 transport failure becomes `SessionExpiredException`; other failures pass through | `android/app/src/main/java/com/bdhackers/aputui/auth/SessionExpired.kt:9-25` |
| Transport seam available to a new repository: `get`/`post` with header map (`HttpTransport.kt:9-11`) | `android/app/src/main/java/com/bdhackers/aputui/auth/HttpTransport.kt:9-11` |
| SSO entry already targets APSpace with `endpoint=/attendance` | `android/app/src/main/java/com/bdhackers/aputui/auth/AuthScreen.kt:166-167` |
| Product promise: "The public features work without signing in. Signing in is only needed for the authenticated tier" | `README.md:17` |

## 3. Prior-docs evidence: what was actually observed logged-in

The only record of a logged-in observation is the handoff file (outside the
repo, at `C:\Users\popob\.local\share\opencode\files\docs\APCHASE-HANDOFF.md`):

- Method: "browsed logged-in APSpace read-only via browse extension (own tab,
  closed after)" — handoff line 100 (section "Muse brainstorm (APSpace
  browsing) - 2026-12-10").
- Proposal 1, verbatim substance: "Today banner: current-week Announcements
  (venue changes, online switches) - Effort M, authenticated, unread state
  per-user; spike needed." — handoff line 102.
- Rejects recorded on the same page: "News firehose … mega-menu" (line 110)
  and "Rejects: … news firehose …" (line 127).
- The second brainstorm (SubQ) was explicitly **not** logged in — "public
  timetable + landing + JS route names only" — and listed "campus
  announcements" from route names alone (line 128). The merged shortlist
  downgraded announcements to item "(3) announcements spike (auth
  notifications vs selective public notices)" (line 129).

What the docs do **not** contain: any announcement sample, title, venue,
module code, category name, or statement that announcements are targeted at
the viewer's own intake/courses. The observed logged-in claim is a label
("current-week Announcements (venue changes, online switches)"), not
recorded instances. Repo specs add only:

- `docs/superpowers/specs/2026-11-24-apu-tui-daily-companion-design.md:19,150`
  — an early, superseded "public holidays/news digest" idea (later increment),
  not selective announcements.
- `docs/superpowers/specs/2026-12-10-exam-checklist-design.md:8-9,26` — an
  APSpace **exam notice** was observed and its copy pinned for the checklist
  card. That is a static exam-day notice, not the announcements feed; it must
  not be cited as evidence about announcements targeting.
- Anti-bloat precedent to mirror: show a surface only when its condition
  exists (`docs/superpowers/specs/2026-12-10-exam-checklist-design.md:8`),
  render through the existing `BoardNotice` with no new component
  (`docs/superpowers/specs/2026-12-10-break-banner-design.md:31`).

## 4. Public APSpace surface (unauthenticated probes, 2026-12-10)

Landing: `GET https://apspace.apu.edu.my/` → 200, 2,568 bytes, `text/html`,
S3/CloudFront. It is an Ionic/Angular SPA shell loading
`runtime.8f9b87866124ea30.js`, `polyfills.7721c0b548d99648.js`, and
`main.0caa4a4148aae0d2.js` (1,273,333 bytes). The word `announc*` appears
**nowhere** in `main.js` or in the news/notifications lazy chunks fetched.

Route table in `main.js` (54 unique `path:"…"` values) includes, verbatim:

- `notifications` — lazy chunks `8608`+`9723`, `canActivate:[ze.a]`
  (auth guard), roles Student|Lecturer|Admin. Push-notification taps
  navigate to `/notifications`.
- `news` — lazy chunks `9152`+`1186`+`6088`, same auth guard, roles
  Student|Admin|Lecturer.

The guard (`canActivate`) checks the stored token and redirects to `/login`
when absent — gating is client-side. Direct unauthenticated deep links
confirm this: `/`, `/news`, `/notifications`, `/login` were probed; `/`
returns 200 HTML while the deep links return 403 with the same SPA shell
body and no redirect. HTTP status alone therefore does not reveal the
in-app guard; the bundle does.

Two different data surfaces hide behind those two routes:

### 4a. News — public firehose (already rejected, do not build)

The news service in `main.js` calls, with `auth:!1` and base
`https://api.apiit.edu.my`:

- `/apspace/student`, `/apspace/staff`, `/apspace/` (all news), `/apspace/media`,
  `/apspace/student/slideshow`, `/apspace/staff/slideshow`.

Unauthenticated probes (status/shape only): `/apspace/student` → 200, JSON
array, 100 items, 2,879,493 bytes; `/apspace/` → 200, 100 items;
`/apspace/media` → 200, 87 items; `/apspace/student/slideshow` → 200,
22 items. Item keys are WordPress-post-shaped (`id,date,guid,slug,status,
title,content,excerpt,author,featured_media,…,categories,tags,class_list,
_links`). This is campus publishing, not per-user class notices. It matches
the rejected "News firehose".

### 4b. Notifications (`dingdong`) — per-user, authenticated, categorized

The notifications service in `main.js` (same bundle) defines, under base
`https://api.apiit.edu.my` with header `version: v2`:

| Method (JS name) | Request | Notes |
|---|---|---|
| `getMessages` (web branch) | `GET /dingdong/client/login` | despite the name, this returns the message history; the page maps `o.history` |
| `getMessages` (capacitor branch) | `GET /dingdong/client/login?device_token=<fcm>` | native-app branch only |
| `getCategories` | `GET /dingdong/client/categories` → `{categories}` | colour map per category in the UI |
| `sendRead(message_id)` | `POST /dingdong/client/read` body `{message_id}` | server-side unread clearing |
| `getMessageDetail(id)` | `GET /dingdong/client/messages/{id}` | list modal already receives the item, so this may be unnecessary for a slice |
| `getSubscription` / `subscribe` / `unsubscribe` | `GET/PUT/DELETE /dingdong/client/preferences/personal_email_subscription` | email preference; out of scope |
| `sendTokenOnLogout` | `POST /dingdong/client/logout` `{device_token}` | capacitor-only; out of scope |

Auth behaviour is in the shared HTTP wrapper (`main.js`): every method
defaults to `auth:!0` (opt-out per call, which is how news sets `auth:!1`),
and the wrapper merges `Authorization: Bearer <stored token>` (from storage
key `u_id`) plus the configured base URL `https://api.apiit.edu.my`
(environment `url` in `main.js`). No `x-api-key` is sent by the dingdong
service.

Unauthenticated probes (status/shape only, `version: v2` header):

- `GET /dingdong/client/login` → **401**, 34 bytes, JSON keys `{msg}`.
- `GET /dingdong/client/preferences/personal_email_subscription` → **401**.
- `GET /dingdong/client/categories` → **200**, 2,805 bytes, JSON keys
  `{categories}`, **19 category names**: Academic, Account,
  Administrative Services, Alumni, Alumni Connect, **Announcements**,
  Career Services, Corporate Training, Financials, iConsult, Library,
  Notification, Reminders, Reports, Results, Scripts, Security Alert,
  TestCategory, WebSpace.

The notifications page chunk (`9723.e238d721b19d5ddf.js`) proves the
server-side shape the UI consumes: each history item carries at least
`message_id`, `title`, `category`, `sent_on`, `read`, `staff_name`, and
`content` (rendered as sanitised HTML in APSpace). Page filters, all
client-side over the fetched history: free-text search (title/category),
category multi-select, **"Unread Only" (default on)**, and **current-week**
filter (`sent_on` between `config.currentWeek.startWeek` and `endWeek`).
APSpace's own `currentWeek` is device-local Monday 00:00 to the following
Sunday 00:00 — with a Sunday edge quirk (on Sunday the window starts the
next day). APChase must not copy that bug; it already has APU-tz Monday
logic (`mondayOf`, `APU_ZONE` UTC+8 in `TodayViewModel.kt:259,268`).
Opening an item calls `sendRead(message_id)` and refreshes; unread items
get a coloured category border/background in the list.

## 5. Authenticated shape inference (no authenticated call made)

A plausible APChase call, by direct analogy:

```
GET https://api.apiit.edu.my/dingdong/client/login
Authorization: Bearer <AuthSession.token>
version: v2
```

Reasons: (1) APChase already obtains exactly this token from
`auth.apu.edu.my/token` (`AuthApi.kt:42`), the same exchange APSpace's JS
performs (`{code}` → `{token,user_id}`); (2) the same Bearer token already
works against the same host for `/student/courses` and
`/student/attendance` (`AttendanceRepository.kt:75-78,86`); (3) APSpace's
web branch is Bearer-only — the `device_token` query exists only on its
capacitor branch, and APChase has no FCM registration, so it should use the
web branch; (4) `x-api-key` appears only on attendix GraphQL
(`SignRepository.kt:53-54`), never in the dingdong service.

Expected response (inference from the page chunk, to be confirmed by probe):
`{history: [ {message_id, title, category, sent_on, read, staff_name,
content, …} ]}`. Unknowns: exact `sent_on` format/timezone, pagination or
payload size, whether query parameters can restrict category/week
server-side, and whether the APChase token's scope is accepted by this path.

## 6. Anti-bloat judgement

- **News = firehose.** Public WordPress posts, 100-item pages, campus-wide.
  Already rejected; this spike does not reopen it.
- **Dingdong/Announcements = candidate, unproven selectivity.** It is
  per-user (Bearer-bound, server-side `read`, per-user subscription
  preference), categorized (an exact `Announcements` category exists), and
  APSpace itself ships a current-week filter. That is the shape the
  brainstorm described. But the public JS shows **no structured
  venue/module/intake fields** on a message — only free-text
  `title`/`content` plus `category`/`sent_on`. Whether an
  `Announcements` item is (a) sent only to affected students, or (b) a
  campus-wide post that merely lands in every inbox, is not determinable
  unauthenticated. Category breadth (Results, Financials, iConsult, …)
  warns that much of this inbox is portal material APChase deliberately
  does not copy.
- Therefore: **GO-WITH-CONDITIONS**. The default if the §7 probe cannot show
  class relevance is **NO-GO**, not a softer launch.

NO-GO triggers (any one flips the verdict):

1. Sampled current/recent `Announcements` items are campus-wide and do not
   reliably contain the student's own module/intake/room/lecturer tokens.
2. The APChase Bearer token is rejected by `/dingdong/client/login` and only
   the capacitor `device_token` path works (APChase has no FCM identity).
3. `history` is unbounded/unpaginated at a size that breaks the existing
   20s transport pattern, or `sent_on` is not parseable into the APU week.
4. Venue/online information exists only inside HTML with no identifiers in
   the sampled items (nothing matchable without inventing rules).

What would have to change to revisit after a NO-GO: a server-side filtered
endpoint (e.g. category/week query params), structured class linkage on
messages, or evidence that timetable re-publication already signals the
change (in which case announcements add no information over the existing
timetable refresh).

## 7. Smallest viable slice (only if §8 probe passes)

Signed-in only, Today only, no new tab/route/screen, no inbox, no search,
no category browser, no News, no preferences, no push/FCM, no badge:

1. **Fetch.** New Kotlin repository mirroring `AttendanceRepository`:
   `GET https://api.apiit.edu.my/dingdong/client/login` with
   `Authorization: Bearer <token>` + `version: v2`, through
   `HttpTransport.get` (`HttpTransport.kt:10`), failures through
   `wrapTransportFailure` (`SessionExpired.kt:23-25`). No categories call
   (filter on the exact category string `Announcements`); no `x-api-key`.
   Parse defensively: keep only `Announcements`-category items, discard all
   other categories' fields immediately, never cache or log message bodies
   or titles in production (the payload can contain Results/Financials
   items for the same user — data-minimisation is a design requirement,
   not an optimisation).
2. **Select (pure logic, unit-tested like `BreakBanner`).** Item must be:
   category `Announcements`; `sent_on` within the current APU week
   (Monday 00:00 UTC+8 to next Monday 00:00, reusing `mondayOf` +
   `APU_ZONE`, `TodayViewModel.kt:259,268` — deliberately not APSpace's
   device-local Sunday-quirk window); **and** relevance-matched against the
   current-week timetable snapshot APChase already loads (module/room/
   lecturer/intake tokens from `ClassRow`, `portal.rs:31-39`) — the exact
   match rule is set by probe results (§8). If the probe proves messages
   are server-targeted to the recipient's classes, token-matching degrades
   to a defensive no-op filter.
3. **Render.** One `BoardNotice`/`BoardSection` block on Today (precedent:
   `docs/superpowers/specs/2026-12-10-break-banner-design.md:31`), shown
   only when at least one unread matching item exists (precedent:
   `docs/superpowers/specs/2026-12-10-exam-checklist-design.md:8`), below
   loading/error notices. Plain-worded copy, no raw IDs/dates/HTTP codes.
   Suppressed entirely when signed out, loading, offline, stale, errored,
   or session-expired — signed-out Today must look exactly as today
   (`README.md:17`).
4. **Unread handling (server-authoritative).** `read` on the item is the
   truth. Rendering/filtering must never mark anything read. Tapping an
   item opens a detail sheet (title, `staff_name`, human `sent_on`,
   `content` stripped to plain text — tags/entities removed, length-capped;
   no WebView HTML) and fires `POST /dingdong/client/read {message_id}`
   exactly once per item (not on re-open of an already-read item), then
   drops it from the banner locally. This mirrors APSpace's
   `openDetails` → `sendRead` flow. Read items get no Today surface;
   the canonical copy remains in APSpace.
5. **Lifecycle.** In-memory only (like the attendance cache seam); clear on
   sign-out/switch-student/session-expiry via an invalidation hook mirroring
   `invalidateSummary`, and re-verify `AuthSession.clear()` paths
   (`AuthSession.kt:39`). No persistence of message content.

Explicitly out: News endpoints, `whats-new`, categories endpoint, message
detail endpoint (unless the probe shows list `content` is truncated),
subscription/preferences endpoints, logout/device registration, FCM/push,
any new navigation destination.

## 8. Required authenticated probe (the condition)

One user-supervised probe, **before** any app code. The user signs in
themselves (Tab A APSpace web or the app) — the agent never reads or copies
any token/session value. Record only booleans, counts, field names, and
formats; do not copy message titles/bodies into the repo or logs.

- [ ] **P1 — Relevance (decides GO/NO-GO).** In logged-in APSpace
  Notifications: count of `Announcements` items this week and in the last
  30 days; unread count. For the 3–5 most recent `Announcements` items,
  note per item (Y/N only): names a module code / intake code / room /
  lecturer present in the user's current timetable; announces a venue
  change, online switch, or cancellation. Pass = a majority of
  venue/online items are class-identifiable by token match, or items are
  demonstrably sent only to affected students.
- [ ] **P2 — Shape.** Via a future debug-only probe (field names/counts/
  byte size only, no content logging) *or* the user reading APSpace: top-level
  keys of the login response; item key list; `sent_on` example format
  (pattern only); history count and payload bytes; category histogram;
  whether any query param filters server-side.
- [ ] **P3 — Token acceptance.** Debug probe `GET …/dingdong/client/login`
  with the existing session Bearer + `version: v2`: record 200 vs 401 only.
  Fallback diagnostic (Bearer + `x-api-key`) only to distinguish scope,
  never shipped unless proven required.
- [ ] **P4 — Read round-trip.** Open one unread `Announcements` item in
  APSpace (or via probe POST `/read`), confirm it shows read on the other
  surface and stays read after reload. Confirms server-side per-user state.
- [ ] **P5 — Redundancy check.** For any venue-change sample, compare with
  the current timetable endpoint's room for that class: already reflected
  (announcement adds nothing) or not yet reflected (announcement leads)?

Decision rule: P1 pass + P3 200 + P2 parseable/bounded + P4 persist ⇒ GO for
§7. Any §6 trigger ⇒ NO-GO; optionally, a single browser-handoff link to
APSpace notifications is the only fallback worth discussing.

## 9. Effort and risks

Prior ranking (Effort M) is confirmed. Estimate if probe passes:
probe 0.5d (human-assisted), repository + parser + pure selector
(incl. tests) ~1d, Today banner + detail sheet + read wiring ~1d,
Compose/unit tests (filter, week bounds, read-once, signed-out/expired/
offline suppression, switch-student clearing) ~0.5–1d, device verification
0.5d. Total ≈ 3–4.5 days. If relevance requires fragile HTML text-mining
beyond token matching, effort escalates and §6 NO-GO should be preferred.

Principal risks/unknowns: Announcements may be campus-wide (firehose in a
category costume); no structured class fields — matching is text-based and
can false-positive/negative; full-history payload downloads other-category
(sensitive) messages to the device even though APChase shows only
Announcements, so discard-immediately parsing is mandatory; `sent_on`
format/timezone unconfirmed; APSpace current-week window has a Sunday
quirk (do not replicate); category string is server-controlled and can be
renamed; timetable may already reflect venue changes, making the banner
redundant or stale; HTML content needs plain-text stripping without
inventing copy.

## 10. Endpoint / route evidence table

| Surface | Path / route | Auth (evidence) | Source |
|---|---|---|---|
| APSpace route | `/notifications` (guarded, Student\|Lecturer\|Admin) | client-side token guard → `/login` | `main.js` route table; lazy chunks 8608+9723 |
| APSpace route | `/news` (guarded, Student\|Admin\|Lecturer) | client-side token guard → `/login` | `main.js` route table; lazy chunks 9152+1186+6088 |
| Notifications history | `GET https://api.apiit.edu.my/dingdong/client/login` (`version: v2`) | Bearer (wrapper default `auth:!0`); unauth probe **401 `{msg}`** | `main.js` dingdong service + wrapper; probe §4b |
| Notifications history (app branch) | `GET …/dingdong/client/login?device_token=…` | FCM device token (capacitor only) | `main.js` dingdong service |
| Categories | `GET …/dingdong/client/categories` → `{categories}` | none required; unauth probe **200**, 19 names incl. `Announcements` | `main.js`; probe §4b |
| Mark read | `POST …/dingdong/client/read` `{message_id}` | Bearer (wrapper default) | `main.js` `sendRead` |
| Message detail | `GET …/dingdong/client/messages/{id}` | Bearer (wrapper default) | `main.js` `getMessageDetail` |
| Email subscription | `GET/PUT/DELETE …/dingdong/client/preferences/personal_email_subscription` | Bearer; unauth GET probe **401** | `main.js`; probe §4b |
| Device logout | `POST …/dingdong/client/logout` `{device_token}` | capacitor only | `main.js` `sendTokenOnLogout` |
| News posts | `GET https://api.apiit.edu.my/apspace/student` (+ `/`, `/staff`, slideshow variants) | `auth:!1` in JS; unauth probe **200**, 100 items | `main.js` news service; probe §4a |
| News media | `GET https://api.apiit.edu.my/apspace/media` | `auth:!1`; unauth probe **200**, 87 items | `main.js`; probe §4a |
| APChase token exchange | `POST https://auth.apu.edu.my/token` `{code}` | SSO code → Bearer token (existing app flow) | `AuthApi.kt:10-22,42` |
| APChase attendance (precedent) | `GET https://api.apiit.edu.my/student/courses`, `…/student/attendance` | Bearer only | `AttendanceRepository.kt:75-86` |
| APChase attendix key (contrast) | `GET https://api.apiit.edu.my/attendix_key/api_key` | attendix only; used as `x-api-key` for GraphQL sign | `AuthApi.kt:43`; `SignRepository.kt:53-54` |

## Appendix: reproduction (read-only)

- Repo: `rg -n -i 'announce|dingdong' crates android/app/src docs` → 0 hits.
- Landing/bundle: `curl https://apspace.apu.edu.my/` (200, SPA shell);
  `runtime.8f9b87866124ea30.js` chunk map (`8608:"d981974459b8b35b"`,
  `9723:"e238d721b19d5ddf"`, `9152:"bacee867fe487a37"`,
  `1186:"6e94fe0e29b4829c"`, `6088:"2d2498b10fbe6a47"`); chunk files are
  `<id>.<hash>.js`.
- Unauth probes (status/shape only): `/news`, `/notifications` → 403 SPA
  shell; `/apspace/student` → 200/100 items; `/dingdong/client/login`
  (header `version: v2`) → 401 `{msg}`; `/dingdong/client/categories`
  (header `version: v2`) → 200, 19 category names.

## 11. Authenticated probe results (2026-12-10) — NO-GO

User-supervised probe on Tab A (APSpace web in the tablet browser, user
signed in themselves; agent drove navigation/readback only — no titles or bodies are recorded here, counts and Y/N tokens only).

- **P1 relevance: FAIL.** This week (APSpace current-week filter, default
  selected types incl. Announcements, read+unread): **0 items**. Last 30 days
  (Announcements): 6 unread + 1 read = 7 total. Most recent 5 Announcements
  items by topic: 3 campus IT maintenance/security notices, 1 event
  venue-change notice, 1 campus-wide online-lectures notice (date+start-time
  rule in free text). Per-item token presence (title, plus body for the two
  opened items): module code 0/5, intake code 0/5, class room 0/5, lecturer
  0/5. Venue/online items class-identifiable by token match: **0/2**. Items
  are not sent only to affected students (event audience / all students).
- **P4 read round-trip: PASS.** Opening two unread items dropped the
  dashboard unread badge 42 -> 40; read state is server-side per user.
- **P5 redundancy: N/A.** No class venue change was sampled (the venue item
  concerns a campus event, not a timetable class).
- **P2/P3: not run.** Unnecessary once P1 fails; no debug probe was built
  and no token-acceptance claim is made.

**Decision: NO-GO.** §6 trigger 1 fires (sampled Announcements are
campus-wide; none reliably contains the student's own module/intake/room/
lecturer tokens). A Today banner built on this feed would surface IT/event
noise in most weeks — the APSpace bloat pattern this app exists to avoid.
Revisit only if a server-side filtered/structured endpoint appears.

