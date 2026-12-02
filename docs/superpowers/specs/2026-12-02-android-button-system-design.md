# Android button system — short design (2026-12-02)

## Intent
Button labels currently sit high in their boxes because `BoardButton` and the `BoardHeader` action are bare `Text` composables with a minimum height but no vertical centring. Replace the two duplicated action patterns with one shared, deliberate button component.

## Goals
- Every label optically centred at 1x and 2x font scale
- 48dp minimum touch target, 8dp minimum spacing between adjacent targets
- Three variants only: primary, quiet, filter
- Real disabled and loading states; sentence-case labels; accessible click roles
- One primary action per screen

## Non-goals
- No new features, screens, or copy changes
- No replacement of the departure-board visual language with Material3 defaults
- No looping animation, shimmer, or spinner

## Anti-goals
- No gradient, glow, decorative emoji, all-caps text, or uniform pill radius
- No accent colour spread across every control

## Constraints
- Existing palette and 4dp radius in `ui/theme/Board.kt`
- Compose BOM 2026.09.00, minSdk 24, APU UTC+8
- Keep Robolectric phone-size tests (360dp, 2x font scale) green

## Approaches considered
1. **Minimal label centring** — one edit in two places; leaves duplicated action code. Rejected: fixes the symptom, not the system.
2. **Material3 Button / TextButton** — correct behaviour for free; erases the product's character and touches every screen. Rejected.
3. **One shared component with variants** — chosen. Centralises alignment, sizing, states, and hierarchy; removes the duplication.

## Design
Add `BoardAction` to `ui/theme/Board.kt`:

```kotlin
enum class BoardActionVariant { Primary, Quiet, Filter }

@Composable
fun BoardAction(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    variant: BoardActionVariant = BoardActionVariant.Quiet,
    selected: Boolean = false,
    enabled: Boolean = true,
    loading: Boolean = false,
)
```

- Internals: `Box(contentAlignment = Alignment.Center)` with `heightIn(min = 48.dp)`, 4dp radius. `propagateMinConstraints` must NOT be used: it forces the label to fill the box, so centring has no effect. Centring is structural, not a per-call modifier.
- Primary: acid fill + ink text, used once per screen. Quiet: label on paper with a 48dp target, used for header actions. Filter: wash fill, selected state uses acid fill.
- Disabled: muted ink on wash, click disabled. Loading: keeps the label, disables clicks — no animated indicator.
- `BoardHeader` uses Quiet; `FilterRow`, Timetable week/day controls, and all existing `BoardButton` call sites use `BoardAction`. `BoardButton` is removed, so there is one button interface.

## Left to builder
- Keep existing assertions on labels, 48dp targets, and click callbacks; add a test that filters and header actions expose the right variant semantics if a clean seam exists.
- Verify on SM-A346E at default and 2x font scale, light and dark themes.
