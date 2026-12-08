# Room schedule mode in Timetable (2026-12-08)

## Intent
Tapping a room in a Timetable class row should show that room's schedule for the day, like APSpace. Today the room is plain text in `ClassRow.trailing` with no click handler.

## Goals
- Tapping the room switches the Timetable into room mode for that room.
- Show that room's classes for the selected day, with FREE gaps between them.
- Use the cached weektimetable data already held by the app; no new endpoint on tap.
- Keep the Board visual language and plain-language copy.
- Provide a clear way back to the full timetable.

## Non-goals
- No new Rust engine method or UniFFI regeneration.
- No separate room-details screen or bottom sheet.
- No real-world booking or attendance action.

## Constraints
- Kotlin/Compose, minSdk 24, APU time UTC+8.
- `CampusSnapshot.classes` has intake, modid, moduleName, day, location, room, lecturer, timeFrom, timeTo and ISO timestamps, but no date field.
- `TimetableUiState` holds week and selectedDay; `ClassRow` currently shows room as text.
- REA confirmed APSpace uses a room matrix param on the same route, client-side ROOM filtering, and FREE gaps with 07:00 and 21:30 day cutoffs.

## Approaches
1. Room mode inside Timetable (chosen). Add a room field to TimetableUiState, filter the cached classes by room, insert FREE gaps, and show an exit action. Mirrors APSpace and needs no new endpoint.
2. Separate bottom sheet. Simpler but diverges from APSpace, which the human explicitly wants to match.
3. New Rust engine method. Needs binding regeneration and a native rebuild; disproportionate.

## Decisions
- Add `room: String?` to TimetableUiState. A non-null room means room mode.
- Tapping a room sets room mode, keeps the current week, and uses the tapped class weekday when the day filter is All; otherwise uses the selected day.
- In room mode filter classes by room case-insensitively with whitespace trimmed; show module name when available, module code otherwise.
- Insert FREE rows between consecutive classes using parsed 24-hour times, with day bounds 07:00 and 21:30. Overlaps are left as-is rather than invented.
- Empty room/day copy: 'No classes in this room for that day.'
- Show a primary 'Show all classes' action in room mode that clears the room and restores the previous day filter.
- Make the room an accessible 48dp click target with contentDescription 'Room <code> schedule'.
- A tap calls campusSchedule(false), which fetches the campus file once if no cache exists. Show 'Loading room schedule...' and make it explicit in the design that this is a reuse of the existing endpoint, not a new request. If it fails, show 'Could not load the room schedule. Refresh Timetable first.'

- Store `previousDay` in TimetableUiState so exiting room mode restores All or the previous weekday. In room mode show MON to SUN chips, not All, because `TimetableUiState.days` hides weekdays where the student has no classes.
- If `state.week` is not the current week, badge the room-mode header as current-week campus data rather than silently showing this week's schedule under a different week label.
- Parse `timeFromIso`/`timeToIso` as 24-hour times first, fall back to the 12-hour AM/PM fields, clamp to 07:00-21:30, advance the cursor with maxOf(cursor, end) and emit FREE rows only when the gap is positive.
- Do not make blank, TBA, ONLINE, ONL* or VIRTUAL rooms clickable. Deduplicate trimmed case-insensitive room matches by (start, end, module).
- Pin 'Show all classes' above the class list and bind BackHandler(enabled = state.room != null) to clear room mode instead of leaving Timetable.
- Move the room out of BoardRow.trailing into a 48dp clickable chip with contentDescription 'Room <code> schedule'. Use a sealed row model so FREE rows have stable keys.
- Title the room-mode header 'Room <code> · <Day>' and show the intake on each room-mode row so other groups' classes are not mistaken for the student's own.

## Left to the builder
- DeepSeek V4.1 Flash 1017 writes the plan and implementation; hy4 flash reviews and device-verifies; subQ Savant reviews UI/security.
- Tests: room filter case/whitespace, day selection from tapped class, FREE gap insertion and day bounds, empty state, exit room mode, Compose tap-to-room-mode, no-network assertion.
