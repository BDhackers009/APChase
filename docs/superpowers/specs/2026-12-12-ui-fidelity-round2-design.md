# UI fidelity round 2 \u2014 design (2026-12-12)

Issue #14. Source: docs/superpowers/research/2026-12-12-best-apps-ui-research.md P0/P1 backlog + adjudicated P2 subset. #11 polish (7371dee) already landed token readability; this slice removes repetition and hierarchy inversions the research found. Board identity unchanged; no copy changes except where an item explicitly says so; 48dp floor kept everywhere.

## P0 items

### P0-1 Exams all-empty collapse (ExamsScreen.kt)
When upcoming+past+unknownDate are ALL empty (and no filter-specific state applies), render ONE BoardEmpty("No exams found.") and omit sections 01/02/03 + their 0 trailings. Per-group empties remain when that group is the selected filter. In mixed states, omit a section's trailing count when it is 0 (positive counts still show). Exam checklist card behaviour unchanged (only when upcoming non-empty).

### P0-2 Today: skip section 02 on duplicated no-classes state (TodayScreen.kt)
When breakBanner == BreakBanner.Today AND nextClass phase is NoMoreToday, skip TodayClassesBlock entirely (notice + hero already state it). Keep block whenever classes remain today or banner absent. Section numbering: 02 simply absent in that state (01/03/04 unchanged \u2014 verify no renumber).

### P0-3 Timetable Week footer + Day empty copy (TimetableScreen.kt)
ClassRow gains showFooter param (default true for Day/other callers). Week branch: showFooter=false; day section trailing = "Today" when that group is today+current week else the group's short date (existing WeekShortFormat d MMM of that weekday date \u2014 compute from week Monday + weekday offset; if unparseable, trailing stays null rather than inventing). Day branch: footer stays (date \u00b7 weekday). Day-view empty copy pinned: selectedDay==ALL_DAYS -> "No classes for the week of <week>." (unchanged); selectedDay == today's weekday code -> "No classes today."; other specific day -> "No classes on <full weekday label>." (weekDayFullLabel). ExamDetail-style duplication n/a here.

### P0-4 BoardRow auto-stack (Board.kt)
leadingOnTop becomes Boolean? = null: null = auto (LocalDensity.current.fontScale > 1.3f, same threshold as existing STACK_ABOVE_FONT_SCALE usage \u2014 reuse that constant value; move/keep single source in Board.kt if duplicated). Explicit true/false callers unchanged. RoomClassRow/RoomFreeRow drop local stacked computation and rely on auto (verify their current explicit passing compiles to same behaviour).

### P0-5 Profile one-Primary (ProfileScreen.kt)
While confirmingSwitch is true, "Look up a student" renders variant Quiet instead of Primary. Switch-confirm Primary + Cancel unchanged. When not confirming, Look up is Primary as today (plus P2-2 fill below).

## P1 items

- P1-1 BoardSectionTitle 14sp/19 -> 15sp/20 (SemiBold unchanged).
- P1-2 Today hero Lecturer row: valueStyle = BoardBody (15sp) so module (19sp) outranks lecturer.
- P1-3 Tab labels base 12.dp -> 13.dp (clamp 1.25 + maxLines 2 unchanged).
- P1-4 Light palette muted #66685E -> #55584D (dark palette untouched).
- P1-5 BoardProgress: height 2dp -> 3dp, background rule -> muted.
- P1-6 Class-time colour unify to ink: QuickLookupScreen ClassRow time colour signal -> ink; TodayClassesBlock time Text (if signal-coloured today) -> ink. Timetable already ink. (Section indices/selected/pills/percentage keep lime.)
- P1-7 Attendance: SummarySubjectRow \u2014 name BoardBody SemiBold ink, stats line BoardBody muted (single Text for stats string preserved); semester sections get BoardSection index two-digit by order (01, 02, ...).
- P1-8 Exams ExamDetail: delete Ends row when until is non-null (When trailing Already shows Until); keep Ends only when until == null.
- P1-9 BoardEmpty gains optional actionLabel/onAction (renders Quiet BoardAction 48dp under text when supplied; defaults null = today's behaviour everywhere). Signed-in Attendance no-data empty state supplies actionLabel "Refresh" wired to existing onRefresh. Signed-out early-return untouched.

## P2 (in-scope subset)

- P2-1 Today: section 02 trailing omitted (same timetableFreshness as 01); 01 and 03 trailings kept.
- P2-2 Sole-action Primaries fill width: "Sign in with APU" (Attendance signed-out) and "Look up a student" (Profile, non-confirming state) get Modifier.fillMaxWidth(). Hug-width elsewhere unchanged.
- P2-5 BoardHeader overflow icon tint muted -> ink.

## Explicitly deferred

- P2-3 Timetable control regrouping (layout move), P2-4 notice consolidation, P2-6 attendance % colour thresholds (needs product threshold decision), P2-7 signed-in Attendance/Rooms/light-theme evidence screenshots beyond current set (partially covered by #11 verification shots; signed-in Attendance needs user sign-in).
- Any item conflicting with pinned tests gets the test updated deliberately and listed in the SDD note \u2014 never silently weakened.

## Tests & verification

- Update/add Compose+VM tests per item (Exams collapse + mixed 0-trailing omission; Today 02-skip + normal path; Week footer absent + header trailing date/Today; Day empty copies three cases; BoardRow auto-stack at 1.0 side-by-side vs 2.0 stacked (existing fontScale test patterns); Profile confirming Quiet demotion; BoardEmpty action render/tap; Attendance indexed sections).
- Full suite green. Tab A screenshots: Exams all-empty (one line), Today no-class Friday (no 02), Timetable Week (headers with dates, no footers, ~1 more class/screen), 200% stacking on Today/Profile rows, Profile switch-confirm state, signed-out Attendance full-width Sign in. Restore font 1.0, FATAL=0.