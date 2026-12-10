# Exam-day checklist design (2026-12-10)

## Intent
Students lose exams by arriving late or without the required items. Show a tiny checklist only when an exam is actually upcoming. Issue #5.

## Goals
- One shared checklist card under the next exam on Today and at the top of Exams.
- Show only when an upcoming exam exists; no surface in non-exam weeks (anti-bloat).
- Plain, specific copy sourced from APSpace's own exam notice; no invented venue/date/regulation claims.

## Non-goals
- No links to FAQ/regulations in this slice (URLs unverified).
- No reminders/notifications, no calendar export.
- No new screen, tab or route.

## Constraints
- Kotlin/Compose, Board design system, APU time UTC+8. Existing BoardNotice/BoardSection components only.
- Condition must be derivable from existing state (Today nextExam; Exams upcoming list).

## Approaches
1. Shared card on both surfaces (chosen). One composable, two hosts; condition differs per host state.
2. Exams screen only. Simpler, but Today is where the next-exam decision happens.
3. Today only. Misses students who open Exams directly to prepare.

## Decisions
- Component: `ExamChecklistCard` in the exams package: BoardSection 'Exam day' plus rows 'Bring: laptop and charging cable', 'Bring: student ID card', 'Bring: stationery', 'Arrive before the published start time - late entry is not allowed.' Exact wording pinned in the plan from APSpace notice evidence.
- Today: render inside/after the existing ExamBlock only when nextExam != null.
- Exams: render at top of ExamsScreen only when upcoming is non-empty.
- Unknown-date-only exams do not trigger the card (no exam day to prepare for yet).

## Left to the builder
- DeepSeek plans, Muse (MAX) implements, Muse reviews, Tab A device-verifies (negative case: this intake currently has no upcoming exam, so positive rendering is Compose-test verified; device checks the absent case and non-regression).
- Tests: Today show/hide by nextExam, Exams show/hide by upcoming, exact item strings, 200% font row readability.
