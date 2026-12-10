# Break awareness banner design (2026-12-10)

## Intent
When a teaching weekday has no scheduled classes, say so plainly on Today and on the current-week Timetable, without claiming a holiday and without hiding anything. Issue #4.

## Goals
- Today: on a Mon-Fri day with no classes scheduled, show a calm notice: No classes scheduled today.
- Timetable: in the current week, when today (Mon-Fri) has no classes, show the same notice at the top; when the whole Mon-Fri week is empty, the week form of the notice applies instead of repeating the empty-list copy.
- Never hide classes, never invent break/holiday names or dates.
- No new screen, tab, endpoint or bundled calendar to maintain.

## Non-goals
- No bundled APU/Malaysia holiday list (deferred as a possible follow-up).
- No buffer/revision-week claims; the app cannot know lecturer intent from timetable data.
- No dismiss/persistence state; the banner is derived from current data every render.

## Constraints
- Kotlin/Compose, Board design system, APU time UTC+8, minSdk 24.
- Banner logic must be pure and unit/Compose-testable without network.
- Public tier stays usable signed out; banner is part of existing public screens.

## Approaches
1. Derived banner (chosen by human). Signals come only from already-fetched timetable data for today/this week. Honest, zero staleness, small.
2. Bundled 2026 holiday list. Can name actual breaks, but needs sourced dates, a year label and yearly maintenance.
3. Derived now, bundled later. Rejected for now to keep the slice small and bloat-free; can be a follow-up issue.

## Decisions
- Today banner condition: not loading, no error, not offline, APU weekday is Mon-Fri, and today's class list is empty.
- Timetable banner condition: not loading, no error, not offline, viewing the current week, APU weekday is Mon-Fri, and no classes fall on today's weekday. If the whole Mon-Fri week is empty the week wording is used.
- Copy: today form 'No classes scheduled today.' with detail 'If you expected a class today, check with your lecturer.' Week form 'No classes scheduled this week.' with the same detail idea adapted to the week.
- Render with the existing BoardNotice (Caution tone), below loading/error notices, above class content. No new component.
- Weekends never show the banner. Stale/offline/error states never show it (data may be wrong).

## Left to the builder
- DeepSeek 4.1 Flash 1017 writes the implementation plan; Muse Ember (MAX) implements; code review (Muse) gates device verification on Tab A; close issue #4 only after device pass.
- Tests: pure visibility logic (weekday/weekend, today empty vs has classes, loading/error/offline suppression, current-week only for Timetable) and Compose rendering on Today and Timetable.
