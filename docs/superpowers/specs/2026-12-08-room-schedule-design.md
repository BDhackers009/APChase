# Room schedule sheet design (2026-12-08)

## Intent
Tapping a room in the Timetable should show that room's class schedule for the day, like APSpace. Today the room is plain text in the class row trailing, with no click handler.

## Goals
- Tap a room from any timetable class row and see every class booked in that room for the relevant day.
- Use data already cached on the device; no new APU request on tap.
- Keep the Board visual language and plain-language copy.
- Work offline from cached campus data.

## Non-goals
- No new Rust engine method or UniFFI regeneration.
- No navigation away from the Timetable screen.
- No real-world room booking or attendance action.

## Constraints
- Kotlin/Compose, minSdk 24, APU time UTC+8.
- CampusSnapshot.classes has intake, modid, moduleName, day, location, room, lecturer, timeFrom, timeTo and ISO timestamps, but no date field.
- TimetableUiState already holds week and selectedDay.

## Approaches
1. Room schedule sheet (chosen). Filter the cached CampusSnapshot by room and weekday, show a bottom sheet from Timetable. No new endpoint, offline-capable, closest to APSpace's local filtering.
2. Navigate to Rooms with the room as query. Less new UI, but shows availability rather than a day's class list and leaves the timetable.
3. New Rust engine method for room-by-day classes. Needs binding regeneration and a native rebuild; disproportionate.

The human partner chose 1. REA later recovered the exact APSpace behaviour from the currently served public bundles: the room is a routerLink to the SAME Timetable route with a room matrix parameter; the page filters the shared weektimetable client-side by ROOM, hides intake/week selectors, and inserts FREE gaps for the day. That differs from this design's sheet; the human partner is being asked whether to mirror APSpace exactly or keep the sheet.

## Decisions
- Add a pure `roomSchedule(classes, room, day)` filter over CampusClass, matching room case-insensitively and trimming whitespace; day uses the tapped class weekday when the timetable filter is All, otherwise the selected day.
- Sort by timeFrom, normalised to 24-hour APU time; prefer moduleName over modid for the label.
- Show a Board-styled modal sheet titled Room schedule with the room code, the day and week, the class list, and an explicit empty state.
- Make the room text an accessible 48dp click target with contentDescription 'Room <code> schedule'.
- Add a day switcher inside the sheet using the weekdays present for that room.
- No network call on tap; use the already cached campus snapshot. If campus data is absent, show 'Room schedule unavailable offline. Refresh Timetable first.'

## Left to the builder
- DeepSeek V4.1 Flash 1017 writes the plan and implementation; hy4 flash reviews and verifies on device; subQ Savant reviews UI and security if time permits.
- Tests: pure filter (room case, day match, sort, empty), Compose tap-to-sheet and day switch, and no-network assertion.
