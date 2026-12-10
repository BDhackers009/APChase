# Best-in-class mobile UI vs APChase Board — prioritised improvement report

Date: 2026-12-12
Status: research only. No app or Rust source was changed for this report.
Repo audited: Desktop/Projects/apu-tui (Android app under android/app/src/main/java/com/bdhackers/aputui)

## Method and evidence

- Read the current Board design system in ui/theme/Board.kt in full, plus TodayScreen.kt, TimetableScreen.kt, ExamsScreen.kt, AttendanceScreen.kt, ProfileScreen.kt, QuickLookupScreen.kt, navigation/AppNavigation.kt and ExamChecklistCard.kt.
- Inspected the seven supplied screenshots with the read tool: pol-today-2.png, pol-timetable-week-1x.png, pol-exams-1x.png, pol-attend-1x.png, pol-profile-1x.png, pol-lookup-result.png and pol-today-200b.png (200% font/display scale).
- Grepped the unit/androidTest suites for pinned assertions: tests pin 48dp minimum heights extensively (BoardActionTest, TimetableScreenTest, ExamsScreenTest, AttendanceScreenTest, ProfileScreenTest, QuickLookupScreenTest, NavigationTest, RoomsScreenTest, TodayScreenTest) but no test found pins a sp type size. Text-identity assertions (for example "No upcoming exams.", "Previous week", "Mon") are common, so copy or structure removals are the higher-risk changes, not token size changes.
- Computed WCAG contrast ratios from the Board.kt hex tokens (AA requires 4.5:1 for normal text and 3:1 for large text — https://www.w3.org/WAI/WCAG22/Understanding/contrast-minimum.html).
- External patterns are cited inline with URLs actually retrieved in this session. Where a product pattern is widely observed but only documented in a teardown, the citation says so.

Evidence gaps (stated, not filled by invention): no screenshot was supplied for Rooms, signed-in Attendance, Exams with rows, Timetable Day view, or the light theme. Findings for those are labelled "code-only" below and need a screenshot pass before implementation.

Hard constraints respected throughout: Board identity stays (dark terminal, lime signal reserved, numbered sections, mono accents are brand); 48dp targets are a hard floor; the signed-out public tier must stay silent and simple (Attendance signed-out behaviour is praised below, not criticised for quietness).

## Executive takeaway

1. APChase already matches best-in-class on the hard structural things: a single token/component system (Board.kt), 48dp actions pinned by tests, AA-passing dark contrast, one notice/empty/row vocabulary across screens, and disciplined real-data states (stale/offline/error) instead of fake polish.
2. It lags most on hierarchy inversion and redundancy: SectionTitle 14sp sits below Body 15sp, the Today hero Lecturer row renders at the same 19sp SemiBold as the module, and empty sections repeat the same fact up to three times (Today notice + 02 + 03; Exams 01/02/03 all shown at count 0).
3. Density is spent on repetition, not information: Timetable Week rows carry a redundant date-plus-weekday footer under a day section header, and each ExamDetail spends 4–6 ruled rows (including an Ends row that duplicates its own Until trailing text).
4. Accessibility is uneven at 200%: Room rows already auto-stack above 1.3× font scale and the tab strip is clamped, but generic BoardRow does not stack, tab labels start at an exceptional 12sp, the loading bar is a near-invisible 2dp rule-coloured line, and light-theme muted on wash computes to only 4.58:1.
5. Lime discipline is inconsistent by code path: section indices, selected filters, countdown pills and the attendance percentage use signal lime, but Today class times and Quick Lookup times also render lime while Timetable times render ink — signal stops meaning one thing.

## The 10 exemplar apps

Chosen for documented UI rationale and transferability to a dense-information utility (a student companion that answers "where, when, how bad"), not for entertainment value. Spotify and Duolingo are the two deliberate exceptions, included only for thumb-reach/feedback and type/hierarchy-system lessons.

### 1. Apple iOS Settings and the HIG exemplars

Why exemplary: the canonical grouped-list settings surface; every dense app borrows its sectioned list, caption and Dynamic Type behaviour.

- Type floor with a system default well above it: Apple tables iOS default text at 17pt with an 11pt minimum, and expects layouts to adapt as Dynamic Type grows text at system level ([Typography](https://developer.apple.com/design/human-interface-guidelines/typography), [Layout](https://developer.apple.com/design/human-interface-guidelines/layout)). Transfer: APChase content floor is effectively Label 13sp, with tabs as a documented 12sp exception.
- Tab bars are for navigation between app areas, not actions, and short destination sets keep labels legible ([Tab bars](https://developer.apple.com/design/human-interface-guidelines/tab-bars)). Transfer: APChase's icon-free number-plus-label tabs already follow the "navigation only" half; six destinations exceed the usual comfort zone (see Material below).
- Grouped sections with a clear title, trailing value and hairline rules, and destructive/secondary actions visually separated from primary ones. Transfer: APChase BoardSection/BoardRow is this pattern in terminal dress; the gap is that Attendance semester sections and Profile Identity omit the numbered index used elsewhere.

### 2. Google Calendar (Schedule/Agenda view)

Why exemplary: the closest commercial analogue to a timetable — a chronological list that must stay scannable at low and high density.

- The mobile agenda (Schedule) list is the default consumption view rather than a grid: one chronological stream, day-grouped, with the current day findable first ([PhoneArena on the Material 3 refresh noting Agenda/Schedule unchanged as the mobile view](https://www.phonearena.com/news/calendar-app-to-get-material-3-redesign_id173057); [Google blog on Calendar day-view clarity](https://blog.google/products-and-platforms/products/workspace/time-refresh-introducing-new-look-and-features-google-calendar-web/)). Transfer: APChase Timetable Week view is already this list; it should copy the ruthlessness about per-row lines, not chrome.
- View switching (Day/Week) is a segmented choice kept adjacent to the content it reorganises, not buried in settings. Transfer: APChase Day/Week Filter pair does this, but sits below full-width Previous/Next week buttons, so the current view control is visually weaker than the paging control.
- Density is a user setting on the web product (separate day columns, compact options): density trades against breathing room explicitly instead of by accretion. Transfer: APChase density losses so far come from added redundant lines (see Timetable footer), which is the wrong direction to spend density.

### 3. Google Maps

Why exemplary: best-documented case of one dominant answer (ETA, next step) over a dense field, with frequent tasks reduced to one tap.

- Frequent trips are surfaced for one-tap access, and directions present a single primary route/ETA with secondary options demoted ([Google Maps Help — plan your commute](https://support.google.com/maps/answer/7565193?hl=en&co=GENIE.Platform%3DAndroid)). Transfer: Today section 01 (next class / hero time in Display 44sp) already mirrors "one dominant answer"; the countdown pill is the ETA analogue and is correctly the only filled lime element in that block.
- Non-modal bottom-sheet patterns keep the underlying map visible and support, rather than hijack, the task; NNGroup guidance adds back-to-dismiss and a visible close affordance ([NNGroup — Bottom Sheets](https://www.nngroup.com/articles/bottom-sheet/)). Transfer: negative only for APChase — its Shuttle stop and Sign result dialogs are modal and complete, which suits a pick-one-list and a receipt; do not convert them to sheets (see Do not copy).

### 4. WhatsApp

Why exemplary: the highest-volume dense list in consumer software (chat list) whose state communication (ticks, unread, time) is understood without labels.

- One row = one scan unit: avatar/presence muted, name primary, last-message and timestamp secondary, state shown by a tiny glyph instead of a sentence ([teardown of WhatsApp chat UI state communication](https://medium.com/design-bootcamp/why-whatsapps-chat-ui-just-works-and-what-you-can-learn-from-it-bd89fb114463)). Transfer: APChase rows should likewise spend exactly one line on secondary metadata; Timetable ClassRow currently spends two Body 15sp muted lines (trailing plus footer).
- System font-size support is a first-class setting path (in-app font size on Android, system Larger Text on iOS), so list density must survive roughly 200% text ([WhatsApp FAQ — adjust text](https://faq.whatsapp.com/25575679652042983)). Transfer: APChase 200% Today screenshot survives because rows wrap, but BoardRow never stacks leading over value except in Room rows.
- State colours are semantic and sparse: blue ticks mean read, nothing else is blue. Transfer: APChase lime should similarly mean exactly one class of thing (selection/signal), which the lime class-times in Today/Quick Lookup break.

### 5. Telegram

Why exemplary: unusually explicit about text scaling as a whole-app property rather than a per-chat tweak.

- Telegram made font size scale "throughout the app", not only message text ([Telegram blog — Text Size, All the Way](https://telegram.org/blog/verifiable-apps-and-more)). Transfer: APChase's clamp is the inverse choice for its tab strip only (label 12sp base, font scale coerced to at most 1.25× in AppNavigation.kt) — defensible for six tabs, but it should be a documented exception with a legible base size, not an invisible compromise.
- Density is also user-controlled (media size, preview placement), separating "how much on screen" from brand chrome. Transfer: Room-row auto-stack above 1.3× is APChase's best existing density/accessibility mechanism and should be generalised into BoardRow rather than re-implemented per screen.
### 6. Notion (mobile)

Why exemplary: dense-information workspace kept calm by a strict quiet chrome and search/recents as the primary retrieval path.

- The sidebar is an explicit navigation surface and search offers typing plus recently visited jumps, so recall does not depend on remembering hierarchy ([Notion Help — navigate with the sidebar](https://www.notion.com/help/navigate-with-the-sidebar), [Notion Help — search](https://www.notion.com/help/search)). Transfer: APChase has no search; its equivalent retrieval aids are the Profile intake list (View per intake) and Quick Lookup saved intakes (Filter chips). The transferable principle is recency/saved-first, which Quick Lookup already half-does.
- Chrome stays visually quiet (small grey captions, hairlines, no filled colour per row) so content colour carries meaning. Transfer: APChase wash-only rows and muted captions already follow this; protect it from per-module colour coding (see Do not copy).

### 7. Revolut

Why exemplary: a banking home screen that must make one number (balance) instantly legible and a long transaction list scannable under stress; documented in UX teardown libraries ([Built for Mars — Revolut](https://builtformars.com/company/revolut)).

- Balance-first hierarchy: the money figure is the screen hero (Display-scale), with a small caption and a short action row, then date-grouped transaction rows in muted secondary type. Transfer: Attendance signed-in SummaryContent copies this shape (Display 44sp percentage, caption, semester groups) — but subject rows then use Body 15sp ink for both name and stats, losing the transaction-row contrast step.
- One dominant action cluster per context; secondary account actions are list rows, not competing filled buttons. Transfer: APChase mostly obeys this (Primary filled lime, Quiet/Filter wash), with one clear violation — Profile shows two filled Primary buttons at once during switch confirmation (Look up a student plus Switch student).
- Dark mode uses lifted surfaces sparingly; the hero number stays ink/white while colour is reserved for directional movement (up/down). Transfer: APChase attendance percentage is always lime regardless of value; a semantic colour rule needs an explicit product threshold before anyone copies Revolut here (backlog P2, decision required).

### 8. Uber (Base design system)

Why exemplary: Uber publishes the rule APChase most needs — one primary action per context — and builds high-stakes flows on it ([Base — Button](https://base.uber.com/6d2425e9f/p/756216-button), [Base — Button group](https://base.uber.com/6d2425e9f/p/83b31b-button-group)).

- "Use one primary button per context to guide people to a single clear action" ([Base — Button](https://base.uber.com/6d2425e9f/p/756216-button)). Transfer: audit every screen for simultaneous Primary fills; Profile switch-confirmation is the only current violation found.
- Button groups are for compact selection/filtering and stay visually lighter than the primary action. Transfer: APChase Filter variant already encodes this (wash background, signal text/outline only when selected); the remaining weakness is that unselected Filter and Quiet are pixel-identical (same wash, ink, muted 1dp outline in Board.kt), so in mixed rows the eye cannot plan the tap target type.
- Plain-language status copy replaces system jargon. Transfer: APChase freshness copy ("Updated just now", "Offline. Showing saved data.") is already in this register — keep it, and stop repeating it three times on Today.

### 9. Spotify (mobile)

Why exemplary: the reference for thumb-zone persistence — a compact now-playing bar sitting directly above tab navigation so the primary control never leaves reach ([Spotify design documentation](https://developer.spotify.com/personal/documentation/design), [Spotify accessibility guidelines](https://developer.spotify.com/personal/documentation/accessibility)).

- Persistent primary control in the bottom third: play/pause survives navigation. Transfer: APChase bottom tab strip is correctly persistent and thumb-reachable; its OTP Sign attendance primary, by contrast, lives mid-scroll — acceptable because it is context-bound to the code fields directly above it.
- Secondary chrome is deliberately flattened in dark mode so artwork, not buttons, carries colour. Transfer: APChase dark paper #0D100C with wash #181C16 already flattens chrome; the risk is spending lime on routine metadata (class times) the way a media app spends artwork colour everywhere.
- Deliberately not transferred: autoplay, algorithmic home rails, and media-card density have no analogue in a timetable (see Do not copy).

### 10. Duolingo

Why exemplary: despite the gamification (rejected below), its published redesign rationale is a clean statement of the hierarchy system APChase needs ([Duolingo blog — Elevating craft: core tabs](https://blog.duolingo.com/core-tabs-redesign/)).

- Their stated defects before the refresh: headers varied in size, typography lacked hierarchy, spacing felt inconsistent — fixed by standardising headers, type hierarchy and spacing across tabs ([Duolingo blog — core tabs redesign](https://blog.duolingo.com/core-tabs-redesign/)). Transfer verbatim as an audit checklist for Board: one header size, monotone type steps, consistent spacing rhythm. APChase is close; the inversions below are exactly this defect class.
- One large, obvious primary action per screen with immediate, unambiguous feedback on completion. Transfer: Attendance OTP flow needs the same finality — after Sign, the inline success notice plus modal receipt currently double-announce (both render from signState), which is feedback duplication, not reinforcement.
- Not transferred: streaks, XP, hearts, mascot reactions and badge pressure (see Do not copy) — a student utility must stay silent, especially signed-out.

## Cross-cutting principles distilled

1. Typography floor and steps. Apple sets an iOS minimum of 11pt under a 17pt default ([HIG Typography](https://developer.apple.com/design/human-interface-guidelines/typography)); Material 3 organises display/headline/title/body/label roles so sizes never invert ([M3 Typography](https://m3.material.io/styles/typography/applying-type)). APChase working rule adopted for this audit: content text never below BoardLabel 13sp; the tab strip's 12sp base is a named exception because six destinations must fit (Material's own navigation bar guidance is 3–5 destinations — https://m3.material.io/components/navigation-bar), and 13sp is the cheapest legibility upgrade available there.
2. Hierarchy inversion check. For every adjacent pair (section title vs body, key vs value, caption vs figure), the more important element must win on at least two of size, weight and colour. Any pair where the "label" is larger than the "value", or equal-sized competitors (module vs lecturer) create a tie, is a defect regardless of absolute sizes.
3. Target sizes are a floor, not a style. Material 3 guidance: at least 48×48dp targets ([M3 designing/structure](https://m3.material.io/foundations/designing/structure)). APChase BoardAction heightIn(min = 48.dp) plus test pinning already meets this; audits should check width on hug-width actions (Filter chips, header-adjacent buttons) and the top-right overflow IconButton (Material default 48dp, icon-only).
4. State coverage matrix. Every screen needs designed loading, empty, error, stale/offline and (where relevant) signed-out/disabled/selected states, with empty states preventing confusion rather than merely announcing absence ([Material empty states](https://m2.material.io/design/communication/empty-states.html)). A state rendered with another state's component (loading rendered as BoardEmpty text on Today) is a coverage gap even if the words are correct.
5. Dark-mode luminance discipline. On APChase dark ink palette the computed ratios are strong: ink/paper 16.54:1, muted/paper 6.73:1, muted/wash 6.06:1, signal lime/paper 14.27:1, caution 10.51:1, alert 8.35:1. The exception is rule #2B3028 on paper at 1.42:1 — acceptable for decorative hairlines, unacceptable as the sole visible loading indicator (BoardProgress). In light theme, muted #66685E computes to 5.11:1 on paper but only 4.58:1 on wash (notices, pills, Quiet buttons), i.e. borderline against the 4.5:1 AA floor before font-scale or glare.
6. Density budget. Spend density by deleting redundant lines before shrinking type: WhatsApp/Calendar lists keep one secondary line per row. Every added line at Body 15sp costs roughly 20dp plus ruled padding; on a small phone that is one fewer class per screen, which users feel as scroll labour.
7. One primary per context (Uber Base, cited above), and navigation means navigation ([Apple tab bars](https://developer.apple.com/design/human-interface-guidelines/tab-bars)): filters select, primaries commit, Quiet supports — and the three must be tellable apart at a glance.
8. Dynamic Type must degrade by stacking, not by shrinking the user's choice: Telegram scales throughout the app ([Telegram blog](https://telegram.org/blog/verifiable-apps-and-more)); APChase's tab clamp is the sole sanctioned exception, and Room-row auto-stack above 1.3× is the template for the rest.
## APChase audit

Scores are judgement calls grounded in the evidence column (5 = best-in-class parity within Board constraints). Severity uses: Blocks = prevents or seriously impedes a core task for some users; Strains = task works but costs time, confidence or legibility; Polish = consistency debt.

| Dimension | Score | Current state (evidence) | Best-in-class bar | Severity |
|---|---|---|---|---|
| Readability | 4/5 | Dark muted #969B8E passes AA on paper (6.73:1) and wash (6.06:1); Body 15sp/21, Value 19sp SemiBold, MonoValue 16sp. 200% Today screenshot remains coherent. Light muted on wash is only 4.58:1 (computed) and light theme has no screenshot evidence. Tab labels start at 12sp (AppNavigation.kt), the smallest text in the app, in muted for unselected tabs. | Apple 11pt floor under a 17pt default; WCAG AA 4.5:1 normal text with margin ([HIG](https://developer.apple.com/design/human-interface-guidelines/typography), [WCAG](https://www.w3.org/WAI/WCAG22/Understanding/contrast-minimum.html)) | Strains (light theme, tabs) |
| Hierarchy and scanability | 3/5 | Display 44sp hero time and Title 30sp headers scan well. Against that: SectionTitle 14sp SemiBold is smaller than Body 15sp; Today hero Lecturer row uses default BoardRow value (BoardValue 19sp SemiBold), making lecturer tie with module in the screenshot; Attendance subject name and stats are both Body 15sp ink on consecutive lines; Timetable trailing and footer are both Body 15sp muted, indistinguishable. | Inversion checks pass: section above body, key datum wins on size+weight+colour (Duolingo rationale; M3 type roles) | Strains |
| Polish and chrome consistency | 3/5 | One BoardScreen/BoardHeader/BoardSection/BoardRow/BoardAction/BoardNotice vocabulary everywhere; radius 4dp, 1dp rules, numbered sections on Today and Exams. Inconsistencies: Attendance semester sections and Profile Identity have no index; class-time colour is ink in TimetableScreen ClassRow but signal lime in TodayScreen TodayClassesBlock and Quick Lookup rows; Quiet and unselected Filter are pixel-identical; Primary buttons hug content width on Attendance/Profile but stretch full width in pager rows (Reload/Saved, Previous/Next week). | Headers, type hierarchy and spacing consistent across all tabs ([Duolingo blog](https://blog.duolingo.com/core-tabs-redesign/)) | Polish, rising to Strains where lime meaning drifts |
| Usability and task speed | 3/5 | Signed-out Attendance is exemplary silent/simple: one Notice plus one Primary "Sign in with APU". Pull-to-refresh on all screens; hard refresh hidden in the overflow menu is the only non-obvious recovery path. Costs: Today repeats the no-classes fact three times (Caution notice, hero phase "No more classes today", section 02 empty) and repeats "Updated just now" trailing on sections 01/02/03; Exams All view shows three headed empty groups with 0 counts; Timetable Week shows only about 3 classes per screen because each row carries two muted lines plus a 48dp Room button. | One dominant answer, one-tap frequent tasks (Maps), one primary per context (Uber Base) | Strains |
| Accessibility and dynamic type | 3/5 | Strong semantics where attempted: heading() on titles/sections, Role.Tab with selected state, Filter selected semantics, liveRegion polite notices, Busy stateDescription on loading actions, spoken hero-time contentDescriptions. Gaps: generic BoardRow never stacks (only RoomClassRow/RoomFreeRow stack above 1.3×), so at 200% the lecturer value column is squeezed beside a min-64dp leading; tab font scale is clamped to 1.25×; BoardProgress is a static 2dp rule-coloured bar with a semantics description on a non-focusable row; section indices ("01") and freshness trails will be read aloud as content. | Scale throughout the app with layout adaptation (Telegram, Apple Dynamic Type) | Blocks for low-vision users at 200% on row-heavy screens; Strains otherwise |
| State coverage | 3/5 | Stale/offline/error handling is genuinely good: BoardNotice with tone border + bar + message/detail, freshness notes in headers, break banners for no-class days/weeks, signed-out Attendance early-return. Gaps: Today initial loading renders via BoardEmpty ("Loading today's schedule..." in empty styling); Exams empty All view renders three sections plus three empties; Timetable Day-view empty copy says "No classes for the week of…" (week scope in day view, TimetableScreen Day branch); Quick Lookup "Saved" disabled Quiet is distinguished from enabled "Reload" only by muted text and a 35%-alpha outline; Attendance success announces both inline notice and modal receipt. | Designed empty/loading/error states that prevent confusion and suggest the next action ([Material empty states](https://m2.material.io/design/communication/empty-states.html)) | Strains |
| Colour and dark discipline | 4/5 | Reserve policy is mostly real: lime appears as section indices, selected filter text/outline, selected tab number/underline, countdown pill, Primary fills, OTP cursor and the attendance percentage. Computed dark ratios are excellent (see principles). Two leaks: routine class times in lime (Today classes, Quick Lookup) and the always-lime attendance percentage regardless of value. | Colour means one thing (WhatsApp ticks; Revolut directional colour) | Polish to Strains |
| Feasibility within Board | 5/5 | Nearly every fix below is a token value, a BoardRow/BoardAction parameter, or a conditional render in one screen file; Board.kt is the single source for tokens and components. No test found pins sp sizes; 48dp height pins are compatible with all proposals (none reduces a target). | Fixes should not require a design-system migration | Enabler |

Screen notes not in the table:

- Timetable (screenshot, Week): Previous/Next week are correctly full-width Quiet twins; Day/Week Filter pair directly beneath them is weaker (content-width, left-aligned) although it controls the view; "Export calendar file" is a third stacked control row before content. Week day sections (Monday/Tuesday) carry no index and no date in the header, forcing the per-row footer "Mon, 07-Dec-2026 · Mon" — date repeated, weekday duplicated by the section title.
- Exams (screenshot is the all-empty state; row findings are code-only): ExamDetail renders When (with Until trailing), Module (mono), Subject, Venue, optional Ends, optional Result as separate ruled rows. The Ends row duplicates the Until trailing text whenever both exist.
- Attendance (signed-in findings code-only): overall percentage in Display 44sp signal lime with a Label 13sp caption beneath — caption/value inversion is acceptable for a hero figure (banking pattern) but the lime is unconditional. Semester BoardSection has no index. Subject row: displayName then "attended/total · percent" both BoardBody ink.
- Profile (screenshot): Identity values (TP, intake, group) use BoardValue 19sp SemiBold non-mono; codes would scan faster in MonoValue but this is a brand-consistent choice, not a defect. "Available intakes" trailing count is mono muted, consistent with Exams count trails. View actions are Quiet 48dp — correct floor, but identical chrome to Filter chips elsewhere.
- Quick Lookup result (screenshot): caution notice, Reload/Saved pair, Timetable/Exams filter, Previous/Next, day chips — five control rows before the first class. Times render lime; stacked Reload (enabled) vs Saved (disabled) differ only subtly. Header "Done" Quiet sits top-right (header action pattern), acceptable for an exit action.
- Today at 200% (screenshot): hero Display and section titles scale cleanly; freshness trails remain one line beside titles; tab labels remain one line due to clamp plus short labels (Attend is intentionally short, not truncated). The squeeze appears in BoardRow label/value pairs, not in the tab strip — evidence that stacking, not clamping, is the missing mechanism.
## Prioritised improvement backlog

Effort: S = hours/one file, M = a screen plus tests, L = cross-screen/system change. "Risk" names the concrete breakage to check, per the pinned-test findings in Method. No item reduces any target below 48dp; no item changes the signed-out tier except P1-9, which is signed-in only.

### P0 — fix in the next polish pass

P0-1. Exams: collapse the all-empty All view to one empty state.
Exact change: in ExamsScreen.kt, when upcoming, past and unknownDate are all empty, render a single BoardEmpty("No exams found.") item and omit sections 01/02/03; in mixed states, omit the trailing count when it is 0. Keep per-group empties when the group is the selected filter.
Benefit: removes roughly a third of a screen of dead chrome in the captured state; empty means empty once.
Effort: S. Risk: ExamsScreenTest likely asserts the three empty strings and section titles — update those assertions deliberately; no 48dp risk.

P0-2. Today: do not repeat the no-classes fact three times.
Exact change: in TodayScreen.kt, when breakBanner is BreakBanner.Today and classPhase of nextClass is NoMoreToday, skip TodayClassesBlock entirely (its only content would be BoardEmpty "No classes left today."). Keep the block whenever classes remain today.
Benefit: the Caution notice plus hero phase already say it; the screenshot shows the third repetition as pure scroll cost.
Effort: S. Risk: TodayScreenTest may assert "No classes left today." in the end-of-day state — re-pin to the hero-plus-notice state; no target-size risk.

P0-3. Timetable Week: delete the redundant per-row footer in Week view; move the date into the day section header.
Exact change: ClassRow gains a showFooter/footerText parameter from its caller; in the Week branch pass no footer (section already names the weekday) and add the date to the BoardSection trailing (for example "Today" stays, otherwise short date) so the date is not lost; keep footer date-only in Day view where the section header shows only "Today {date}". Also fix Day-view empty copy scope: "No classes today." instead of week wording.
Benefit: roughly 20dp per class row returned (about one more class per screen) with zero information loss.
Effort: S/M. Risk: TimetableScreenTest asserts combined text like "Mon, 07-Dec-2026 · Mon" or weekday strings (tests do assert "Mon" chip heights and trailing text) — migrate assertions to section header plus module; verify Day view still shows the date.

P0-4. Generalise auto-stacking into BoardRow (reuse the RoomRow pattern).
Exact change: in Board.kt BoardRow, default leadingOnTop to fontScale greater than 1.3 (same STACK_ABOVE_FONT_SCALE threshold already in TimetableScreen.kt), i.e. read LocalDensity.current.fontScale inside BoardRow when the caller does not specify; RoomClassRow/RoomFreeRow then need no local computation. Content screens unchanged.
Benefit: at 200% the Today/Profile/Lookup label-value pairs stack instead of squeezing into the min-64dp leading column; this is the Telegram/Apple "scale with adaptation" bar.
Effort: M. Risk: layout tests at default scale unaffected; any test rendering at fontScale 2.0 asserting side-by-side rows will need re-pinning; row height growth at large scale increases scroll (accepted, standard) — check small-phone density at 1.3× specifically.

P0-5. Profile: never show two filled Primary buttons during switch confirmation.
Exact change: in ProfileScreen.kt, while confirmingSwitch is true render "Look up a student" with variant Quiet (or omit it until cancel), leaving "Switch student" as the sole Primary; Cancel remains Quiet.
Benefit: restores one-primary-per-context (Uber Base); prevents the two lime blocks in the confirmation state.
Effort: S. Risk: ProfileScreenTest asserts "Switch student" height at least 48dp — preserved; check no test asserts both buttons are Primary.

### P1 — next, deliberate polish with clear wins

P1-1. Fix the SectionTitle/Body inversion at token level.
Exact change: BoardSectionTitle fontSize 14.sp to 15.sp, lineHeight 19.sp to 20.sp in Board.kt (SemiBold unchanged). Section headers then strictly outrank Body 15sp regular.
Benefit: numbered sections become findable by scanning.
Effort: S. Risk: +1dp per section heading (density negligible); no sp-size tests found; screenshot-diff every screen once.

P1-2. Today hero: demote the Lecturer row value.
Exact change: NextClassBlock Lecturer BoardRow passes valueStyle = BoardBody (15sp) instead of the BoardRow default BoardValue (19sp SemiBold), matching the Room/Time rows' secondary register while the module stays BoardValue as the datum.
Benefit: removes the module/lecturer tie visible in both Today screenshots.
Effort: S. Risk: text-identity tests unaffected; confirm no test asserts lecturer style.

P1-3. Tab strip: raise the label base size, keep the clamp.
Exact change: in AppNavigation.kt PrimaryNavigation, labelSize base 12.dp to 13.dp (still multiplied by fontScale coerced to at most 1.25, so maximum 16.25sp); index size unchanged at 14.dp base.
Benefit: primary navigation becomes the app's legible floor (BoardLabel 13sp) instead of a sub-token 12sp; at 1× labels grow 1sp.
Effort: S. Risk: "Profile" at clamped maximum in a roughly 54dp tab on a 360dp phone may wrap to two lines (maxLines is already 2) and grow the 56dp strip — must screenshot at 1× and 200% on a narrow device; NavigationTest height pin (at least 48dp) still passes, but verify no width assertion exists.

P1-4. Light theme: darken muted one step.
Exact change: Paper palette muted #66685E to #55584D in Board.kt (computed 6.55:1 on paper #F5F3ED and 5.87:1 on wash #EAE7DC, up from 5.11:1 / 4.58:1), keeping ink/rule/wash unchanged so hierarchy steps survive.
Benefit: muted meta-text on wash surfaces (notices, pills, Quiet buttons) clears AA with margin in daylight.
Effort: S. Risk: token-value snapshot/golden tests; dark theme untouched; needs light-theme screenshots (currently none in evidence set) before and after.

P1-5. BoardProgress: make loading visible without spending lime.
Exact change: BoardProgress height 2.dp to 3.dp and background rule to palette.muted, in Board.kt only. PullToRefreshBox remains the animated indicator; this bar is the at-a-glance state line.
Benefit: 3dp muted (6.73:1 on dark paper) reads as a deliberate state line instead of a hairline rule; no signal-lime spend.
Effort: S. Risk: semantics contentDescription unchanged; check tests that match progress by description still find it.

P1-6. Standardise class-time colour to ink; reserve lime for signal.
Exact change: TodayClassesBlock time Text color palette.signal to palette.ink (TodayScreen.kt), and the Quick Lookup result ClassRow time colour to palette.ink (QuickLookupScreen.kt), matching TimetableScreen ClassRow leadingColor = palette.ink. Section indices 01–04, selected filters/tabs, countdown/in-progress pills and the attendance percentage keep lime.
Benefit: lime regains a single meaning (selection/signal), and times stop competing with section numbers in scan order.
Effort: S. Risk: colour/golden tests if any; text assertions unaffected.

P1-7. Attendance subject rows: one emphasis step between name and stats, plus numbered semester sections.
Exact change: in AttendanceScreen.kt SummarySubjectRow, subject name uses BoardBody.copy(fontWeight = FontWeight.SemiBold) and keeps palette.ink; the stats line keeps BoardBody but color palette.muted. SummaryContent passes indexed sections: semester sections get index formatted as two digits (01, 02, …) via the BoardSection index parameter to match Today/Exams numbering.
Benefit: name/stats stop tying at identical style; semester rhythm matches the rest of the app.
Effort: S. Risk: AttendanceScreenTest text assertions ("x/y classes · %") unaffected; density unchanged.

P1-8. Exams detail: remove the duplicated Ends row.
Exact change: in ExamsScreen.kt ExamDetail, delete the endDate BoardRow when until is non-null (the When row already renders it as trailing "Until …"); keep Ends only as a fallback when until is null.
Benefit: saves roughly 45dp per affected exam and removes a same-row contradiction.
Effort: S. Risk: ExamsScreenTest may assert an "Ends" label on fixtures where both fields exist — update fixture expectations to the trailing text.

P1-9. Attendance no-data empty state becomes actionable (signed-in only).
Exact change: extend BoardEmpty in Board.kt with optional actionLabel/onAction rendering a Quiet BoardAction beneath the text; supply it only from signed-in Attendance ("No attendance data yet." + "Refresh" wired to the existing onRefresh). Do not use it in the signed-out early-return; that tier stays exactly as screenshot: notice plus Primary.
Benefit: the only empty state with an obvious next action gets one, thumb-reachable, without touching the silent public tier.
Effort: S/M. Risk: tests asserting the empty text node still pass if text is unchanged; the added 48dp button needs a height assertion added, not modified.

### P2 — polish and decisions worth queuing

P2-1. Today freshness dedupe: drop the repeated trailing on section 02 ("Updated just now" already appears on 01 with the same timetableFreshness; keep 03 because examFreshness is a different source). Effort S. Risk: tests asserting trailing text count per section (unlikely).

P2-2. Sole-action Primary width consistency: give the signed-out Attendance "Sign in with APU" and Profile "Look up a student" Modifier.fillMaxWidth() so the single commit action of its context spans the thumb zone (Uber/WhatsApp CTA pattern), keeping hug-width for secondary Quiet actions. Decide once whether hug-width Primary is a deliberate terminal-stamp brand choice; if it is, record the decision and skip this item. Effort S. Risk: screenshot goldens; no height risk (48dp floor preserved).

P2-3. Mixed-control rows (Timetable): the Day/Week Filter pair and Previous/Next week Quiet pair currently share identical unselected chrome, separated only by position. Within Board constraints, prefer grouping (pager directly under header, view Filter directly above the list it controls, "Export calendar file" demoted to a Quiet row action after the list header or into the overflow menu beside Hard refresh) over recolouring tokens already adjudicated in BoardAction. Effort M (layout move). Risk: TimetableScreenTest interacts by text ("Day", "Week", "Previous week") — order-independent, but scroll-position assertions may need updates.

P2-4. Timetable notice consolidation: stale notice + break banner + up to three export notices can stack four wash boxes. Combine the export saved-data/skipped-count warnings into one BoardNotice message/detail pair. Effort M. Risk: tests asserting exact notice strings for each condition.

P2-5. Overflow (⋮) visibility: keep the hidden Hard refresh (it is a recovery action, and pull-to-refresh plus freshness notices carry the normal path), but tint the icon palette.ink instead of muted so the affordance reads at a glance; target size already 48dp via IconButton. Effort S. Risk: none structural.

P2-6. Attendance percentage colour semantics (decision required): today the Display percentage is always signal lime. Options needing a product threshold: ink normally, caution below an agreed attendance floor, alert below a second floor. Do not implement by analogy to Revolut without that threshold and a colour-blind check (caution/alert already differ by label text elsewhere, which protects this). Effort S once decided. Risk: meaning change for existing users; the spoken number is unaffected since colour is redundant to the text.

P2-7. Evidence pass before any of the above ships: capture signed-in Attendance, Exams with rows, Timetable Day view, Rooms, Quick Lookup input (pre-result), and light-theme equivalents of Today/Timetable. Several P1 items were audited code-only for those surfaces. Effort S (screenshot session). Risk: none; this is the gate for P1-4 and P1-7 verification.

## Explicit do-not-copy list

Patterns from the exemplars that would harm this product, with the reason each time:

- Duolingo gamification: streaks, XP, hearts/lives, leagues, mascot celebration, push-reminder pressure. APChase is a reference utility; the signed-out tier must stay silent, and attendance is a record, not a game loop.
- Notification/tab badges and unread counts (WhatsApp/Telegram/Spotify habits): APChase has no inbox and nothing "unread"; badges would manufacture urgency and break the quiet tab strip.
- Card-everything excess and elevation shadows (Airbnb/Material default): Board hairline-ruled rows are the brand and print better in sunlight; cards would halve timetable density.
- Bottom-sheet proliferation (Maps, Spotify now-playing sheets): the two existing modals (Shuttle stop picker, Sign result receipt) are complete pick/confirm tasks; converting them to draggable sheets adds gesture modes without adding information (NNGroup close/back cautions apply a fortiori).
- Map-first canvas and floating action clusters (Maps, Uber): APChase content is inherently a list; a canvas would hide the next-class answer behind pan/zoom.
- Per-module rainbow colour coding (Google Calendar's colour-per-calendar, Spotify artwork colour): destroys the lime reserve and the monochrome board identity; position and mono time already encode the grouping.
- Infinite nesting, database views and block handles (Notion): APChase data is read-mostly and flat (classes, exams, attendance rates); edit affordances would invite accidental changes to saved identity, which Profile deliberately guards with a switch-confirmation flow.
- Trading chrome: sparklines, glowing balance charts, animated count-ups, spend-insight narrative cards and upsell pockets (Revolut): attendance percentage is a record to read, not a portfolio to perform.
- Surge/dynamic urgency colour and ratings stars (Uber): no marketplace, no counterparties; urgency in APChase is already carried by Notice tone plus words.
- Wholesale Material 3 or Apple HIG adoption: no FAB, no M3 navigation-bar icon pill (six numbered destinations are the brand), no uncapped Dynamic Type in the tab strip, no M3 type-scale replacement. Borrow principles (floors, one-primary, state coverage), not components.
- Illustration/skeleton-shimmer empty and loading states: BoardEmpty text and the 3dp progress line fit the terminal register; shimmer would add motion noise to a tool whose users open it between classes, often one-handed and in glare.

## Sources

Apple HIG: Typography https://developer.apple.com/design/human-interface-guidelines/typography · Layout https://developer.apple.com/design/human-interface-guidelines/layout · Tab bars https://developer.apple.com/design/human-interface-guidelines/tab-bars
Material: type scale https://m3.material.io/styles/typography/applying-type · navigation bar https://m3.material.io/components/navigation-bar · target sizes https://m3.material.io/foundations/designing/structure · empty states https://m2.material.io/design/communication/empty-states.html
WCAG 2.2 contrast: https://www.w3.org/WAI/WCAG22/Understanding/contrast-minimum.html
NNGroup bottom sheets: https://www.nngroup.com/articles/bottom-sheet/
Uber Base: https://base.uber.com/6d2425e9f/p/756216-button · https://base.uber.com/6d2425e9f/p/83b31b-button-group
Duolingo blog: https://blog.duolingo.com/core-tabs-redesign/
Telegram blog (text size throughout app): https://telegram.org/blog/verifiable-apps-and-more
WhatsApp FAQ (font size): https://faq.whatsapp.com/25575679652042983 · chat UI teardown: https://medium.com/design-bootcamp/why-whatsapps-chat-ui-just-works-and-what-you-can-learn-from-it-bd89fb114463
Google Maps Help (one-tap frequent trips): https://support.google.com/maps/answer/7565193?hl=en&co=GENIE.Platform%3DAndroid
Google Calendar: https://blog.google/products-and-platforms/products/workspace/time-refresh-introducing-new-look-and-features-google-calendar-web/ · https://www.phonearena.com/news/calendar-app-to-get-material-3-redesign_id173057
Notion Help: https://www.notion.com/help/navigate-with-the-sidebar · https://www.notion.com/help/search
Spotify: https://developer.spotify.com/personal/documentation/design · https://developer.spotify.com/personal/documentation/accessibility
Revolut teardown library: https://builtformars.com/company/revolut