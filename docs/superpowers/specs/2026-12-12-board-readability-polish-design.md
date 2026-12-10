# Board readability & button polish \u2014 design (2026-12-12)

Issue #11. User complaint (verbatim substance): texts have unequal importance but render alike; small dim texts (weekday names, class times) strain reading; buttons look unpolished and don't blend. Evidence: Tab A screenshots 2026-12-11/12 (Today, Timetable Week) + Board.kt at HEAD 5741c7e.
Scope gate: token/component-level polish INSIDE the Board design system. No palette redesign, no Material adoption, no layout restructure, no copy changes, no new components/variants. Board precedence (Board > mobile-design > mobile-android-design > antislop) retained.

## Evidence

- Hierarchy inversion: BoardSection titles (Board.kt BoardSection) render BoardLabel 12sp Medium in muted \u2014 dimmer/smaller than the content under them. Weekday headers in Timetable Week are BoardSection titles, hence the reported tiny dim weekday names.
- Class times: Timetable ClassRow/RoomClassRow/RoomFreeRow pass time as BoardRow leading, rendered BoardLabel 12sp muted \u2014 the reported tiny dim times. (Today rows use word leadings with ink/mono values \u2014 fine. QuickLookup times are already BoardMono signal \u2014 fine apart from size.)
- Buttons: every BoardAction label is BoardLabel 12sp centred in a >=48dp box \u2014 label lost. Quiet variant = paper fill + 1dp signal outline + signal text: every secondary action (Previous/Next week, Export, every per-row Room chip, Retry, Cancel, Sign out, stop actions) shouts lime, so nothing reads primary and rows repeat the shout.
- Tab bar labels: 11dp base (AppNavigation PrimaryNavigation), clamped scale 1.25 \u2014 smallest text in the app.
- Contrast measured (WCAG ratio): dark muted/paper 6.73, light muted/paper 5.11, ink 16.5/16.3, signal 14.27/6.33 \u2014 all AA-pass; strain is size/weight/hierarchy, not hue. Rule colour vs paper is 1.33\u20131.42 (decorative only, never a sole boundary).

## Changes (exact)

Board.kt:
1. BoardLabel: 12sp/16 -> 13sp/18 (Medium unchanged). Affects header notes, default row leadings, notice detail, pills.
2. New BoardSectionTitle style: 14sp/19 SemiBold. BoardSection title uses it in ink (was BoardLabel muted). Index/trailing unchanged styles/colours.
3. New BoardActionLabel style: 14sp/19 SemiBold. BoardAction text uses it (was BoardLabel).
4. Quiet variant blend: background paper -> wash; foreground signal -> ink; outline signal -> muted (1dp solid). Disabled state unchanged (wash + muted text, no outline). Primary and Filter (selected filled / unselected wash+ink) unchanged. Boundary contrast muted/paper 6.73 dark / 5.11 light (>=3:1 non-text) \u2014 the filled wash + border still reads as a button; lime is reserved for Primary, selected Filter, section indices, selected tab, and tone accents.
5. BoardMono: 13sp/18 -> 14sp/19 (indices, trailiings, mono values, tab numbers).
6. BoardRow: add leadingStyle: TextStyle = BoardLabel and leadingColor: Color? = null (null -> muted, today's behaviour) parameters; leading Text uses them. Defaults preserve every existing call site pixel-for-pixel apart from #1/#5 size bumps.

Call sites (TimetableScreen.kt only): ClassRow, RoomClassRow, RoomFreeRow pass leadingStyle = BoardMono, leadingColor = palette.ink (needs boardPalette() in those composables \u2014 they are @Composable). No other call-site style changes; QuickLookup/Today rows already use ink/mono values and inherit #1/#5 bumps.

AppNavigation.kt PrimaryNavigation: tab label base 11.dp -> 12.dp (MAX_TAB_LABEL_SCALE 1.25 and maxLines 2 unchanged).

## Out of scope

Palette hue changes; spacing/density changes; copy changes; new BoardAction variants; bottom-nav restructuring; per-screen bespoke styles; shuttle-card redesign (inherits token fixes only); any behaviour/state/navigation change.

## Tests

- Existing suites must pass unchanged except assertions that pin affected metrics (update only those, note in SDD record). BoardActionTest heights >=48dp still hold; labels get taller lineHeight inside same min-height boxes.
- Add/adjust: BoardActionTest \u2014 label renders at BoardActionLabel size (assert height still >=48dp at 200% font; keep existing pins). No new test harness.
- Full suite testDebugUnitTest assembleDebug green before commit.

## Device verification (Tab A)

Before/after screenshots at font 1.0 and 2.0: Today (section headings, trailing freshness), Timetable Week (weekday headers, class times, Room chips blending, Prev/Next + Export buttons), Exams filters. Confirm: weekday/time texts readable at arm's length, headings stronger than metadata, secondary buttons quiet, primary/selected still obvious, nothing clipped at 200%, numbering unchanged, no crash. Restore font 1.0.

## Risks

- BoardLabel bump widens header notes/row leadings (64dp min leading width): long leading words ("Lecturer") at 13sp Medium \u2248 52dp \u2014 fits; wrap allowed by widthIn min only (no max) \u2014 check Today rows screenshot.
- Quiet blend reduces button affordance \u2014 mitigated by wash fill + muted 1dp border + ink 14sp SemiBold label (contrast ink/paper 16+:1). Primary actions remain signal-filled.
- Three-model review reports (running) may add items; incorporate only if they fit this token scope, else follow-up slice.