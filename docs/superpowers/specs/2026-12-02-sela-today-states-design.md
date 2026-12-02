# APChase — Today states and identity (2026-12-02)

## Intent
APSpace shows a running class as current and a late class (up to about 20:30) as part of the day. Our Today screen currently labels a running class "Starting now" and renders tomorrow's first class as a long countdown. Give the screen honest states, and give the product a name and mark that describe what it does.

## Goals
- A running class reads "In progress" with its end time, not "Starting now"
- A first class after midnight reads "No more classes today" with tomorrow's date and time
- Tomorrow's class becomes a normal "Next class" when tomorrow arrives
- A flat vector mark: one hairline timetable rule with an acid caret marking "now"
- Display name "APChase" — a parody of APSpace: we chase classes instead of waiting. Package and repo names stay unchanged

## Non-goals
- No Rust, UDL, UniFFI or native-library changes
- No Attendance signing, fees, payments, APKey/CAS storage or analytics
- No generative image; the logo is a vector drawn in code
- No change to data fetching or freshness logic

## Anti-goals
- No gradient, glow, emoji, decorative dot or pulsing motion
- No borrowed APSpace name, colours or iconography
- No fake "world-first" claim — the identity is quiet and specific

## Constraints
- APU time fixed at UTC+8; timestamps are RFC3339 strings from the engine
- Compose BOM 2026.09.00, minSdk 24, Robolectric tests at 360dp and 2x font scale
- Existing Board visual language and BoardAction buttons stay intact

## Approaches considered
1. Kotlin presentation fix — chosen. No engine change; derive phase from timestamps at the screen seam.
2. Rust domain phase in apu-core/UDL — rejected: binding regeneration and two ABI rebuilds for a display distinction.
3. Hybrid — rejected: same churn as (2) without a rendering benefit.

Branding: APChase parody + now-marker chosen over an abstract invented name or keeping the old name. The joke is pace, and the caret marks a real "now" state.

## Design
In `today/TodayScreen.kt`, derive a phase from `now`, `start`, `end` (all UTC+8):

- `InProgress` when `now in [start, end)`: pill "In progress", hero shows the end time, detail "Until HH:mm".
- `NextToday` when `start > now` and `start.date == now.date`: current hero time and countdown.
- `NoMoreToday` when `start.date > now.date`: section title "No more classes today", secondary line "Next: <EEE d MMM>, <HH:mm>", and the module/room/lecturer below.

The "Today's classes" row for a running class gets a quiet "in progress" suffix. No changes to `TodayViewModel` state fields.

In `ui/theme/Board.kt` add `APChaseMark`: a Canvas-drawn 1dp rule with a 6dp acid caret at the current position; the caret marks a real "now" state. Use it in the onboarding header and as the launcher foreground vector.

Rename display strings from "APU Companion" to "APChase" in the manifest label and onboarding. Keep the applicationId, package, repository and internal type names unchanged.

## Left to builder
- Screen tests for the three phases at fixed times, plus the 2x font target check
- Verify on SM-A346E at the actual class time, with a fixed-time screenshot if live time does not match
- Do not push without asking