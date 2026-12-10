# Forgiving (fuzzy) intake-code search — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking. Issue #6.

**Goal:** In Quick Lookup's intake mode only, stop the silent-empty dead end for mistyped intake codes: when the alphanumeric-only key of the typed code matches exactly one known candidate, resolve to that candidate's verbatim code before any fetch; when the result would be an empty timetable, offer up to three tap-to-load similar-code suggestions. Candidates come only from data already on device — distinct `INTAKE` values in the current-week campus file this branch already fetches, the at-most-5 saved intakes, and the user's own profile intakes. No new sync, no bundled dataset, no new screen.

**Architecture:** One new pure file, `profile/IntakeSearch.kt` (matcher only, no Android dependencies, following `banner/BreakBanner.kt`), plus wiring inside the existing load path: `QuickLookupViewModel.loadData` builds the pool from the already-fetched campus list ∪ saved ∪ profile, resolves *before* the timetable filter/fetch and the exams fetch, writes the resolved identity back into state, and publishes `suggestions` in the same final state update. `QuickLookupScreen.LookupResult` renders one heading + `BoardAction` Filter chips under an exact gate. Task 4 (separable) makes `SavedLookupStore` dedupe by the same `intakeKey()`. No Rust, no FFI, no endpoint, no navigation, no new component.

**Tech Stack:** Kotlin, Jetpack Compose, JUnit4, Robolectric + Compose UI test.

**Spec:** `docs/superpowers/specs/2026-12-10-fuzzy-intake-search-design.md` (approved design; follow it exactly — § references below are to that spec).

## Global Constraints

- minSdk 24, compileSdk 37, Kotlin 2.4.21, Compose BOM 2026.09.00; do not change versions already pinned in `android/app/build.gradle.kts`.
- No new dependency, no new screen/tab/route/component, no new network call, no new engine or repository method, no persisted candidate list, no changes under `android/app/src/main/java/com/bdhackers/aputui/engine/`, the Rust crate or the UniFFI bindings.
- Scope is Quick Lookup intake mode only (`identity.tp == null`). Onboarding (TP-only, spec §1.2), TP lookup/chips, Profile rows and attendance do not change.
- The stripped key is a matching device only: servers always receive a candidate's verbatim code, or — when nothing resolves — the typed `trim().uppercase()` exactly as today (legacy behaviour, never blocked). Never send a stripped/normalised key to any server; never silently equate `APD`/`APU` or bare vs suffixed forms; no edit distance.
- Exactly one new UI string: `"Did you mean one of these intake codes?"`. Everything else stays verbatim: `"Enter a TP number or intake code."`, `"Couldn't find that TP or intake. Check it and try again."` (TP mode only), `"Group is unknown for this intake."` / `"Classes and exams are matched by intake code only."`, `"No classes for this week."`, `"No exams published for this intake."`, and the three partial-failure notices in `loadData`. No "that code was wrong" copy, no HTTP codes, no ISO dates in new strings.
- Test and build commands run from the `android` directory with both env vars set, e.g. a single class: `cd android; $env:JAVA_HOME='C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot'; $env:ANDROID_HOME="$env:LOCALAPPDATA\Android\Sdk"; .\gradlew.bat testDebugUnitTest --tests "*IntakeSearchTest"`. Full suite: same prefix, then `testDebugUnitTest assembleDebug`.
- Every task ends with its own commit carrying a `Refs #6` trailer. Do **not** close #6 in any commit, and do not push — the parent pushes after code review (see Verification).

## Decisions pinned before Task 1 (spec ambiguities resolved)

Do not re-litigate these during implementation; each is pinned here and covered by the tests named.

1. **R2/R3 are computed against the TYPED key only.** R2: candidate key starts with typed key or vice versa (keys differ, shorter key ≥ 6 chars). R3: swapping a leading `APD`↔`APU` in the *candidate* key yields the typed key exactly. Consequence for the spec §5.1 ranking fixture (typed bare `APU1F2501XX`; campus `[APU1F2501XX(BIS), APU1F2501XX(ISS), APD1F2501XX(ISS)]`, saved `[APU1F2501XX(CE)]`): `APD1F2501XX(ISS)` is **neither R2 nor R3 against the typed key** (`APD1F2501XXISS` is not a prefix-extension of `APU1F2501XX`, and swapping its prefix gives `APU1F2501XXISS` ≠ typed key), so it is excluded by relation, not merely cut by the cap. The expected suggestion list is unchanged: exactly `[APU1F2501XX(CE), APU1F2501XX(BIS), APU1F2501XX(ISS)]`. The "R2 before R3" fixture in Task 1 is built so both relations genuinely fire against the typed key.
2. **Sourcing flags thread through the matcher API as `preferred`.** `IntakeCandidate(code, preferred)` where `preferred = true` means saved-or-profile-sourced. Pool entries are deduped by verbatim (trimmed) string; when the same verbatim code appears from several sources, `preferred` wins (`any`). Ranking: ambiguous-key set first (verbatim A–Z), then R2, then R3; *within every rank*, preferred before campus-only, then verbatim A–Z. Cap 3.
3. **Where the profile pool is read.** Only inside `loadData`, only in intake mode (`identity.tp == null`), via `capture { repository.loadConfig() }` — a failure (or the TP mode) contributes an empty profile pool and never surfaces as an error. `loadConfig()` is never called in TP mode. In tests the fake repository gains a configurable `config` (default: empty `EngineConfig`) instead of throwing `"not used"`; production still captures, so a throwing `loadConfig()` on device degrades to saved-only matching.
4. **Suggestions publishing vs rendering.** The pure matcher always computes `suggestions` against the typed key. The ViewModel publishes them **only when unresolved** (`resolved == null`); on resolution it publishes `emptyList()`. The Screen renders only under `!loadingData && classes.isEmpty() && suggestions.isNotEmpty()` (`classes`, not the day-filtered `visibleClasses`). No weekday-filter nuance leaks chips in.
5. **State write points.** `loadData`'s existing final `_state.update` gains `identity = effective.identity` and `suggestions = effective.suggestions` in the same write as classes/exams, so chips never appear against stale rows. `availableIntakes` is **not** touched by `loadData` (intake mode always holds exactly one entry, so TP chips are unaffected). `clear()` needs no edit — it replaces the whole state with `QuickLookupUiState(savedIntakes = store.load())`, whose `suggestions` defaults to empty; Task 2's test pins this.
6. **R0 returns the candidate's verbatim code**, which may differ from the typed value only in case/surrounding whitespace (R0 compares `trim().uppercase(Locale.ROOT)` on both sides). Real campus `INTAKE` values are uppercase server-verbatim, so the existing test fixture `campusClass` (`intake = "ucff2511ct"`) is corrected to `"UCFF2511CT"` in Task 2 — otherwise the pre-existing identity assertions would pin a lowercase resolved identity.
7. **Empty typed key short-circuits everything.** If `intakeKey(typed)` is empty (blank or separator-only input such as `"---"`), the matcher returns `IntakeMatch(null, emptyList())` before R0/R1/R2/R3. This also guards `startsWith("")` matching every candidate.
8. **Existing locale-default `uppercase()` call sites are unchanged.** New matcher code uses `Locale.ROOT` exclusively; the legacy fallback identity remains whatever `resolve()`/`useIntake()`/`openIntake()` already produced.

## Review Focus

- Typing a separator/case variant of a known code lands on the canonical code: Intake row shows the candidate verbatim, classes are the candidate's, and `examQueries` contains only the candidate verbatim — the typed form is never sent anywhere.
- Typing bare `APU…XX` when only suffixed siblings exist: identity unchanged, classes empty, up to 3 sibling chips; tapping a chip loads that intake. Typing the bare code when the bare code itself is in the pool: its own classes (R0) — no silent `(ISS)` pick.
- Digit-typo codes (`2605` vs `2606`) get **no** chips and no resolution (no edit distance).
- TP mode is byte-for-byte unchanged: no canonicalisation, no suggestions, `loadConfig()` not called, `saveConfigCalls == 0` everywhere.
- Campus fetch failure: pool falls back to saved ∪ profile; a saved variant still canonicalises; total miss keeps the legacy typed identity and the exams query still happens with the typed code. No new error copy in any path.
- Saved-with-group taps resolve from the saved ∪ profile pool only (no new campus fetch on that branch) and honour the saved group on the timetable-print fetch.
- Chips never show while loading, never show with non-empty `classes` (even when the selected day filters `visibleClasses` to empty), and disappear on query edit / fresh lookup / open / select / clear.
- Signed-out parity: matching uses only public data + the local config file; no auth dependency is added.

---

### Task 1: Pure `IntakeSearch` matcher

**Files:**
- Create: `android/app/src/main/java/com/bdhackers/aputui/profile/IntakeSearch.kt`
- Test: `android/app/src/test/java/com/bdhackers/aputui/IntakeSearchTest.kt` (new)

**Interfaces:**
- Produces (package `com.bdhackers.aputui.profile`, top-level, no Android imports — `BreakBanner.kt` style):
  - `data class IntakeCandidate(val code: String, val preferred: Boolean)` — `preferred` = saved/profile-sourced.
  - `data class IntakeMatch(val resolved: String?, val suggestions: List<String>)`
  - `fun intakeKey(code: String): String` — `uppercase(Locale.ROOT)`, ASCII `A-Z`/`0-9` only.
  - `fun matchIntake(typed: String, candidates: List<IntakeCandidate>): IntakeMatch` — R0/R1 resolution, ambiguous/R2/R3 ranking, cap 3 (spec §3.1).
- Consumes: nothing.

- [ ] **Step 1: Write the failing tests**

Create `IntakeSearchTest.kt` (plain JUnit4, same `com.bdhackers.aputui` test package as its siblings; fixtures use the spec's synthetic `APU1F2501XX` family):

```kotlin
package com.bdhackers.aputui

import com.bdhackers.aputui.profile.IntakeCandidate
import com.bdhackers.aputui.profile.intakeKey
import com.bdhackers.aputui.profile.matchIntake
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class IntakeSearchTest {
    private fun campus(vararg codes: String) = codes.map { IntakeCandidate(it, preferred = false) }
    private fun saved(vararg codes: String) = codes.map { IntakeCandidate(it, preferred = true) }

    @Test
    fun lowercaseTypedResolvesVerbatimCandidate() {
        val match = matchIntake("apu1f2501xx(iss)", campus("APU1F2501XX(ISS)"))
        assertEquals("APU1F2501XX(ISS)", match.resolved)
    }

    @Test
    fun keyUsesRootLocaleForCodesContainingI() {
        assertEquals("APD1F2501ITISS", intakeKey("APD1F2501IT(ISS)"))
        val match = matchIntake("apd1f2501it(iss)", campus("APD1F2501IT(ISS)"))
        assertEquals("APD1F2501IT(ISS)", match.resolved)
    }

    @Test
    fun separatorVariantsShareOneKeyAndResolveUniquely() {
        listOf(
            "APU1F2501XX (ISS)",
            "APU1F2501XX-ISS",
            "APU1F2501XX/ISS",
            "APU1F2501XX_ISS",
            "  apu1f2501xx iss  ",
        ).forEach { typed ->
            assertEquals("APU1F2501XXISS", intakeKey(typed))
            assertEquals(
                "APU1F2501XX(ISS)",
                matchIntake(typed, campus("APU1F2501XX(ISS)")).resolved,
            )
        }
    }

    @Test
    fun prefixSwapNeverResolvesSilently() {
        // Both prefixes are real intakes: verbatim typed code wins (R0).
        assertEquals(
            "APD1F2501XX(ISS)",
            matchIntake(
                "APD1F2501XX(ISS)",
                campus("APU1F2501XX(ISS)", "APD1F2501XX(ISS)"),
            ).resolved,
        )
        // Only the APU form known: R3 suggestion only, never a resolution.
        val suggestionOnly = matchIntake("APD1F2501XX(ISS)", campus("APU1F2501XX(ISS)"))
        assertNull(suggestionOnly.resolved)
        assertEquals(listOf("APU1F2501XX(ISS)"), suggestionOnly.suggestions)
    }

    @Test
    fun bareCodeNeverAutoPicksASuffixedSibling() {
        val pool = campus("APU1F2501XX", "APU1F2501XX(BIS)", "APU1F2501XX(ISS)")
        assertEquals("APU1F2501XX", matchIntake("APU1F2501XX", pool).resolved)

        val noBare = matchIntake("APU1F2501XX", campus("APU1F2501XX(BIS)", "APU1F2501XX(ISS)"))
        assertNull(noBare.resolved)
        assertEquals(listOf("APU1F2501XX(BIS)", "APU1F2501XX(ISS)"), noBare.suggestions)

        val suffixedTyped = matchIntake("APU1F2501XX(ISS)", campus("APU1F2501XX"))
        assertNull(suffixedTyped.resolved)
        assertEquals(listOf("APU1F2501XX"), suffixedTyped.suggestions)
    }

    @Test
    fun ambiguousKeyDoesNotResolveAndHeadsSuggestions() {
        val match = matchIntake("AB 12", campus("AB1-2", "AB12"))
        assertNull(match.resolved)
        assertEquals(listOf("AB1-2", "AB12"), match.suggestions)
    }

    @Test
    fun rankingPrefersSavedThenAlphabeticalWithinRank() {
        // Spec §5.1 fixture. APD1F2501XX(ISS) is unrelated to the typed key
        // under the typed-key-only pin (neither R2 nor R3), so the exact
        // expected list is CE (saved-first), then BIS, ISS (A–Z).
        val match = matchIntake(
            "APU1F2501XX",
            campus("APU1F2501XX(BIS)", "APU1F2501XX(ISS)", "APD1F2501XX(ISS)") +
                saved("APU1F2501XX(CE)"),
        )
        assertNull(match.resolved)
        assertEquals(
            listOf("APU1F2501XX(CE)", "APU1F2501XX(BIS)", "APU1F2501XX(ISS)"),
            match.suggestions,
        )
    }

    @Test
    fun suffixFamilyRanksBeforePrefixSwap() {
        // Typed key APU1F2501XX: APU1F2501XX(ISS) is R2 (prefix extension);
        // APD1F2501XX is R3 (prefix swap yields the typed key exactly).
        val match = matchIntake(
            "APU1F2501XX",
            campus("APD1F2501XX", "APU1F2501XX(ISS)"),
        )
        assertNull(match.resolved)
        assertEquals(listOf("APU1F2501XX(ISS)", "APD1F2501XX"), match.suggestions)
    }

    @Test
    fun suggestionListIsCappedAtThree() {
        val match = matchIntake(
            "APU1F2501XX",
            campus(
                "APU1F2501XX(CE)",
                "APU1F2501XX(BIS)",
                "APU1F2501XX(ISS)",
                "APU1F2501XX(DT)",
            ),
        )
        assertEquals(
            listOf("APU1F2501XX(BIS)", "APU1F2501XX(CE)", "APU1F2501XX(DT)"),
            match.suggestions,
        )
    }

    @Test
    fun shortTypedKeyYieldsNoSuffixFamilySuggestions() {
        val match = matchIntake("APU1", campus("APU1F2501XX(ISS)"))
        assertNull(match.resolved)
        assertEquals(emptyList<String>(), match.suggestions)
    }

    @Test
    fun separatorOnlyTypedYieldsNoResolutionOrSuggestions() {
        val match = matchIntake("---", campus("APU1F2501XX(ISS)"))
        assertNull(match.resolved)
        assertEquals(emptyList<String>(), match.suggestions)
    }

    @Test
    fun blankCandidatesAreExcludedFromThePool() {
        assertEquals(
            "APU1F2501XX(ISS)",
            matchIntake("apu1f2501xx iss", campus("", "  ", "APU1F2501XX(ISS)")).resolved,
        )
        val match = matchIntake("APU1F2501XX(ISS)", campus("", "   "))
        assertNull(match.resolved)
        assertEquals(emptyList<String>(), match.suggestions)
    }

    @Test
    fun unknownCodeYieldsNoSuggestions() {
        val match = matchIntake("ZZZ9999ZZ", campus("APU1F2501XX(ISS)"))
        assertNull(match.resolved)
        assertEquals(emptyList<String>(), match.suggestions)
    }

    @Test
    fun digitNearMissYieldsNoSuggestions() {
        // Pins the no-edit-distance rule: 2502 vs 2501 is a different intake.
        val match = matchIntake("APU1F2502XX(ISS)", campus("APU1F2501XX(ISS)"))
        assertNull(match.resolved)
        assertEquals(emptyList<String>(), match.suggestions)
    }
}
```

Note on `suggestionListIsCappedAtThree`: A–Z order of the four siblings is BIS, CE, DT, ISS, so the cap keeps the first three — `(ISS)` is cut. If your sort produces a different order, the sort is wrong; fix the sort, not the expectation.

- [ ] **Step 2: Run the tests to verify they fail**

Run: `cd android; $env:JAVA_HOME='C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot'; $env:ANDROID_HOME="$env:LOCALAPPDATA\Android\Sdk"; .\gradlew.bat testDebugUnitTest --tests "*IntakeSearchTest"`.
Expected: FAIL — unresolved references to `IntakeCandidate`, `intakeKey`, `matchIntake`.

- [ ] **Step 3: Implement the matcher**

Create `profile/IntakeSearch.kt` with exactly this content (pure Kotlin; the resolved code is never in `family`/`prefixSwap` because its key equals the typed key, and ambiguous codes are excluded from both later ranks explicitly):

```kotlin
package com.bdhackers.aputui.profile

import java.util.Locale

/**
 * A known intake code offered to [matchIntake]. [preferred] marks
 * saved/profile-sourced codes, which rank ahead of campus-only codes.
 */
data class IntakeCandidate(val code: String, val preferred: Boolean)

data class IntakeMatch(val resolved: String?, val suggestions: List<String>)

/** Matching key only: uppercase (root locale), ASCII letters/digits kept. Never sent to a server. */
fun intakeKey(code: String): String =
    code.uppercase(Locale.ROOT).filter { it in 'A'..'Z' || it in '0'..'9' }

private const val MAX_SUGGESTIONS = 3
private const val MIN_RELATED_KEY_LENGTH = 6

fun matchIntake(typed: String, candidates: List<IntakeCandidate>): IntakeMatch {
    val typedKey = intakeKey(typed)
    if (typedKey.isEmpty()) return IntakeMatch(null, emptyList())

    // Verbatim (trimmed) dedupe; a code from any preferred source wins the flag.
    val pool = candidates
        .map { IntakeCandidate(it.code.trim(), it.preferred) }
        .filter { it.code.isNotEmpty() }
        .groupBy { it.code }
        .map { (code, entries) -> IntakeCandidate(code, entries.any { it.preferred }) }

    val typedNorm = typed.trim().uppercase(Locale.ROOT)
    val verbatim = pool.filter { it.code.uppercase(Locale.ROOT) == typedNorm }
    val keyMatches = pool.filter { intakeKey(it.code) == typedKey }
    val resolved = when {
        verbatim.size == 1 -> verbatim.single().code
        keyMatches.size == 1 -> keyMatches.single().code
        else -> null
    }

    fun rankOrder(rank: List<IntakeCandidate>): List<IntakeCandidate> =
        rank.sortedWith(
            compareByDescending<IntakeCandidate> { it.preferred }.thenBy { it.code },
        )

    val ambiguous = if (resolved == null && keyMatches.size > 1) rankOrder(keyMatches) else emptyList()
    val ambiguousCodes = ambiguous.map { it.code }.toSet()

    val family = pool.filter { candidate ->
        val key = intakeKey(candidate.code)
        candidate.code !in ambiguousCodes &&
            key != typedKey &&
            (key.startsWith(typedKey) || typedKey.startsWith(key)) &&
            minOf(key.length, typedKey.length) >= MIN_RELATED_KEY_LENGTH
    }
    val prefixSwap = pool.filter { candidate ->
        val key = intakeKey(candidate.code)
        candidate.code !in ambiguousCodes &&
            key != typedKey &&
            swappedPrefix(key) == typedKey
    }

    val suggestions = (
        ambiguous.map { it.code } +
            rankOrder(family).map { it.code } +
            rankOrder(prefixSwap).map { it.code }
        )
        .distinct()
        .take(MAX_SUGGESTIONS)
    return IntakeMatch(resolved, suggestions)
}

private fun swappedPrefix(key: String): String = when {
    key.startsWith("APD") -> "APU" + key.substring(3)
    key.startsWith("APU") -> "APD" + key.substring(3)
    else -> key
}
```

Nothing else in the file. No Android imports, no `Context`, no logging.

- [ ] **Step 4: Run the tests to verify they pass**

Run: `cd android; $env:JAVA_HOME='C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot'; $env:ANDROID_HOME="$env:LOCALAPPDATA\Android\Sdk"; .\gradlew.bat testDebugUnitTest --tests "*IntakeSearchTest"`.
Expected: PASS, 14 tests.

- [ ] **Step 5: Commit**

```
feat(profile): add pure forgiving intake matcher

Refs #6
```

---

### Task 2: Pool assembly, resolution-before-fetch, and `suggestions` state in the ViewModel

**Files:**
- Modify: `android/app/src/main/java/com/bdhackers/aputui/profile/QuickLookupViewModel.kt`
- Test: `android/app/src/test/java/com/bdhackers/aputui/QuickLookupViewModelTest.kt`

**Interfaces:**
- Consumes: `IntakeCandidate`, `matchIntake` from Task 1 (same package — no import needed).
- Produces: `QuickLookupUiState.suggestions: List<String>` (default `emptyList()`). Clearing points per spec §3.5: `lookup()` start, `openIntake`, `useIntake`, `selectIntake`, `clear()` (no edit — whole-state replace, pinned decision 5), `onQueryChange`.

- [ ] **Step 1: Write the failing tests**

First extend the fake and correct the fixture in `QuickLookupViewModelTest.kt` (test-only changes):

1. Fixture: `campusClass` intake `"ucff2511ct"` → `"UCFF2511CT"` (pinned decision 6; real campus values are uppercase server-verbatim). No other fixture changes — `mappedCampusClass` has no intake field.
2. `StudentLookupFakeRepository`: add constructor params and behaviours:

```kotlin
private class StudentLookupFakeRepository(
    private val failProfile: Boolean = false,
    private val campusClasses: List<CampusClass> = listOf(campusClass, otherCampusClass),
    private val config: EngineConfig = EngineConfig(tp = "", intake = "", group = "", availableIntakes = emptyList()),
    private val failCampus: Boolean = false,
    private val failLoadConfig: Boolean = false,
) : ApuRepository {
```

Replace `override suspend fun loadConfig(): EngineConfig = error("not used")` with:

```kotlin
    override suspend fun loadConfig(): EngineConfig {
        if (failLoadConfig) throw IllegalStateException("no config")
        return config
    }
```

And inside `campusSchedule`, after `campusCalls += 1`, add `if (failCampus) throw IllegalStateException("campus unavailable")`. (Production captures both calls, so existing tests stay green either way; the default empty config keeps pre-existing tests deterministic now that `loadData` reads the profile pool in intake mode.)

Then add these tests to the existing class (all follow the existing `runTest` + `UnconfinedTestDispatcher` + `StandardTestDispatcher(testScheduler)` pattern):

```kotlin
@Test
fun separatorVariantResolvesToCampusCandidateVerbatim() = runTest {
    Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
    val repository = StudentLookupFakeRepository(
        campusClasses = listOf(campusClass.copy(intake = "APU1F2501XX(ISS)", modid = "XX101")),
    )
    val viewModel = QuickLookupViewModel(
        repository,
        clock = fixedClock,
        store = FakeSavedLookupStore(),
        workDispatcher = StandardTestDispatcher(testScheduler),
    )

    viewModel.onQueryChange("apu1f2501xx iss")
    viewModel.lookup()
    advanceUntilIdle()

    val state = viewModel.state.value
    assertEquals("APU1F2501XX(ISS)", state.identity?.intake)
    assertEquals(listOf("XX101"), state.classes.map { it.module })
    assertEquals(listOf("APU1F2501XX(ISS)"), repository.examQueries)
    assertTrue(repository.profileQueries.isEmpty())
    assertEquals(0, repository.saveConfigCalls)
    assertTrue(state.suggestions.isEmpty())
}

@Test
fun unresolvedBareCodeShowsSuffixedSuggestionsAndChipLoadsThem() = runTest {
    Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
    val repository = StudentLookupFakeRepository(
        campusClasses = listOf(
            campusClass.copy(intake = "APU1F2501XX(BIS)", modid = "BIS101"),
            campusClass.copy(intake = "APU1F2501XX(ISS)", modid = "ISS101"),
        ),
    )
    val viewModel = QuickLookupViewModel(
        repository,
        clock = fixedClock,
        store = FakeSavedLookupStore(),
        workDispatcher = StandardTestDispatcher(testScheduler),
    )

    viewModel.onQueryChange("APU1F2501XX")
    viewModel.lookup()
    advanceUntilIdle()

    var state = viewModel.state.value
    assertEquals("APU1F2501XX", state.identity?.intake)
    assertTrue(state.classes.isEmpty())
    assertEquals(
        listOf("APU1F2501XX(BIS)", "APU1F2501XX(ISS)"),
        state.suggestions,
    )

    viewModel.useIntake(state.suggestions.first())
    advanceUntilIdle()

    state = viewModel.state.value
    assertEquals("APU1F2501XX(BIS)", state.identity?.intake)
    assertEquals(listOf("BIS101"), state.classes.map { it.module })
    assertEquals("APU1F2501XX(BIS)", repository.examQueries.last())
    assertTrue(state.suggestions.isEmpty())
}

@Test
fun gibberishKeepsLegacyIdentityAndEmptySuggestions() = runTest {
    Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
    val repository = StudentLookupFakeRepository()
    val viewModel = QuickLookupViewModel(
        repository,
        clock = fixedClock,
        store = FakeSavedLookupStore(),
        workDispatcher = StandardTestDispatcher(testScheduler),
    )

    viewModel.onQueryChange("ZZZ9999ZZ")
    viewModel.lookup()
    advanceUntilIdle()

    val state = viewModel.state.value
    assertEquals("ZZZ9999ZZ", state.identity?.intake)
    assertTrue(state.classes.isEmpty())
    assertTrue(state.suggestions.isEmpty())
    assertNull(state.error)
    assertEquals(listOf("ZZZ9999ZZ"), repository.examQueries)
}

@Test
fun campusFailureStillResolvesFromSavedPool() = runTest {
    Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
    val repository = StudentLookupFakeRepository(failCampus = true)
    val viewModel = QuickLookupViewModel(
        repository,
        clock = fixedClock,
        store = FakeSavedLookupStore(listOf(SavedIntake("APU1F2501XX(ISS)", null))),
        workDispatcher = StandardTestDispatcher(testScheduler),
    )

    viewModel.onQueryChange("apu1f2501xx iss")
    viewModel.lookup()
    advanceUntilIdle()

    val state = viewModel.state.value
    assertEquals("APU1F2501XX(ISS)", state.identity?.intake)
    assertEquals(listOf("APU1F2501XX(ISS)"), repository.examQueries)
    assertEquals("Couldn't load the timetable. Exams are shown.", state.dataError)
    assertTrue(state.suggestions.isEmpty())
}

@Test
fun campusAndSavedMissKeepsLegacyIdentityAndStillQueriesExams() = runTest {
    Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
    val repository = StudentLookupFakeRepository(failCampus = true, failLoadConfig = true)
    val viewModel = QuickLookupViewModel(
        repository,
        clock = fixedClock,
        store = FakeSavedLookupStore(),
        workDispatcher = StandardTestDispatcher(testScheduler),
    )

    viewModel.onQueryChange("apu1f2501xx iss")
    viewModel.lookup()
    advanceUntilIdle()

    val state = viewModel.state.value
    assertEquals("APU1F2501XX ISS", state.identity?.intake)
    assertEquals(listOf("APU1F2501XX ISS"), repository.examQueries)
    assertTrue(state.suggestions.isEmpty())
}

@Test
fun tpModeIsNeverCanonicalisedOrSuggested() = runTest {
    Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
    val repository = StudentLookupFakeRepository()
    val viewModel = QuickLookupViewModel(
        repository,
        clock = fixedClock,
        // Key-collides with the profile intake INTAKE-B (key INTAKEB): TP mode must ignore it.
        store = FakeSavedLookupStore(listOf(SavedIntake("INTAKE B", null))),
        workDispatcher = StandardTestDispatcher(testScheduler),
    )

    viewModel.onQueryChange("tp123456")
    viewModel.lookup()
    advanceUntilIdle()

    val state = viewModel.state.value
    assertEquals("INTAKE-B", state.identity?.intake)
    assertEquals(listOf("INTAKE-B" to "GROUP-B"), repository.timetableQueries)
    assertTrue(state.suggestions.isEmpty())
}

@Test
fun selectingAnotherIntakeClearsSuggestions() = runTest {
    Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
    val repository = StudentLookupFakeRepository(
        campusClasses = listOf(
            campusClass.copy(intake = "APU1F2501XX(ISS)", modid = "ISS101"),
        ),
    )
    val viewModel = QuickLookupViewModel(
        repository,
        clock = fixedClock,
        store = FakeSavedLookupStore(),
        workDispatcher = StandardTestDispatcher(testScheduler),
    )
    viewModel.onQueryChange("APU1F2501XX")
    viewModel.lookup()
    advanceUntilIdle()
    assertEquals(listOf("APU1F2501XX(ISS)"), viewModel.state.value.suggestions)

    viewModel.selectIntake("APU1F2501XX(ISS)")
    advanceUntilIdle()

    val state = viewModel.state.value
    assertEquals("APU1F2501XX(ISS)", state.identity?.intake)
    assertTrue(state.suggestions.isEmpty())
}

@Test
fun suggestionsAreClearedByClearOpenIntakeQueryChangeAndFreshLookup() = runTest {
    Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
    val repository = StudentLookupFakeRepository(
        campusClasses = listOf(
            campusClass,
            campusClass.copy(intake = "APU1F2501XX(ISS)", modid = "ISS101"),
        ),
    )
    val viewModel = QuickLookupViewModel(
        repository,
        clock = fixedClock,
        store = FakeSavedLookupStore(),
        workDispatcher = StandardTestDispatcher(testScheduler),
    )
    viewModel.onQueryChange("APU1F2501XX")
    viewModel.lookup()
    advanceUntilIdle()
    assertEquals(listOf("APU1F2501XX(ISS)"), viewModel.state.value.suggestions)

    viewModel.onQueryChange("APU")
    assertTrue(viewModel.state.value.suggestions.isEmpty())

    viewModel.clear()
    assertTrue(viewModel.state.value.suggestions.isEmpty())
    assertNull(viewModel.state.value.identity)

    viewModel.onQueryChange("APU1F2501XX")
    viewModel.lookup()
    advanceUntilIdle()
    assertEquals(listOf("APU1F2501XX(ISS)"), viewModel.state.value.suggestions)

    viewModel.openIntake("UCFF2511CT")
    advanceUntilIdle()
    assertTrue(viewModel.state.value.suggestions.isEmpty())

    viewModel.lookup()
    advanceUntilIdle()
    assertTrue(viewModel.state.value.suggestions.isEmpty())
}
```

(`assertNull` is already imported in this file. The last test's final `lookup()` re-runs the query `"UCFF2511CT"` set by `openIntake`, which resolves by R0 and leaves suggestions empty — it pins no stale chips survive a fresh lookup.)

- [ ] **Step 2: Run the tests to verify they fail**

Run: `cd android; $env:JAVA_HOME='C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot'; $env:ANDROID_HOME="$env:LOCALAPPDATA\Android\Sdk"; .\gradlew.bat testDebugUnitTest --tests "*QuickLookupViewModelTest"`.
Expected: FAIL — unresolved `suggestions`; the resolution tests see the typed identity instead of the candidate verbatim. Pre-existing tests still compile except the new references.

- [ ] **Step 3: Implement the wiring**

In `QuickLookupViewModel.kt`:

1. Add the state field (after `savedIntakes`):

```kotlin
    val savedIntakes: List<SavedIntake> = emptyList(),
    val suggestions: List<String> = emptyList(),
```

2. `onQueryChange` — add clearing:

```kotlin
    fun onQueryChange(value: String) {
        _state.update { it.copy(query = value, error = null, suggestions = emptyList()) }
    }
```

3. `useIntake` — clear in the pre-launch update (before the `job?.isActive` guard, so the guard cannot skip it):

```kotlin
        _state.update { it.copy(query = identity.intake, error = null, suggestions = emptyList()) }
```

4. `openIntake` — add `suggestions = emptyList(),` to its `copy(...)` alongside `classes = emptyList(),` etc.

5. `lookup()` start update — add `suggestions = emptyList(),` alongside `classes = emptyList(),` etc. (The TP-resolution-failure update needs no further edit; suggestions were cleared at start.)

6. `selectIntake` — change to:

```kotlin
        _state.update { it.copy(identity = next, suggestions = emptyList()) }
```

7. Restructure `loadData`. Replace the whole function (from `private suspend fun loadData` through its closing brace) with:

```kotlin
    private suspend fun loadData(identity: QuickLookupIdentity, week: String) {
        _state.update { it.copy(loadingData = true, dataError = null, week = week, selectedDay = ALL_DAYS) }
        // Group-blank branch fetches the campus file once; pool and filter share it.
        // Group branch (timetable-print) never fetches it — pool is saved+profile only.
        val campusClasses: List<CampusClass>? = if (identity.group.isBlank()) {
            capture { repository.campusSchedule(forceRefresh = false) }.getOrNull()?.classes
        } else {
            null
        }
        val effective = if (identity.tp == null) {
            resolveIntake(identity, campusClasses)
        } else {
            ResolvedIntake(identity, emptyList())
        }
        val timetableClasses = if (identity.group.isNotBlank()) {
            capture { repository.refreshTimetable(effective.identity.intake, identity.group, week) }
                .getOrNull()?.classes
        } else {
            campusClasses
                ?.filter { it.intake.equals(effective.identity.intake, ignoreCase = true) }
                ?.map { it.toTimetableClass() }
        }
        val examSnapshot = capture { repository.refreshExams(effective.identity.intake) }.getOrNull()
        val groups = partition(examSnapshot?.exams.orEmpty(), clock.instant().atOffset(ApuZone))
        _state.update { current ->
            current.copy(
                identity = effective.identity,
                suggestions = effective.suggestions,
                loadingData = false,
                classes = timetableClasses.orEmpty().distinctClasses(),
                upcomingExams = groups.upcoming,
                pastExams = groups.past,
                unknownExams = groups.unknown,
                dataError = when {
                    timetableClasses == null && examSnapshot == null -> "Couldn't load timetable or exams for this intake."
                    timetableClasses == null -> "Couldn't load the timetable. Exams are shown."
                    examSnapshot == null -> "Couldn't load exams. The timetable is shown."
                    else -> null
                },
                section = if (timetableClasses != null) LookupSection.Timetable else LookupSection.Exams,
            )
        }
    }

    /**
     * Intake mode only: build the candidate pool from already-fetched campus
     * intakes, saved intakes and profile intakes, then apply the pure matcher.
     * Resolution replaces the identity intake *before* any fetch above; an
     * unresolved lookup keeps the typed identity (legacy behaviour).
     */
    private suspend fun resolveIntake(
        identity: QuickLookupIdentity,
        campusClasses: List<CampusClass>?,
    ): ResolvedIntake {
        val campusCodes = campusClasses.orEmpty()
            .mapNotNull { it.intake?.trim()?.takeIf { code -> code.isNotEmpty() } }
            .distinct()
        val savedCodes = _state.value.savedIntakes.map { it.code }
        val profileCodes = capture { repository.loadConfig() }.getOrNull()
            ?.let { config -> listOf(config.intake) + config.availableIntakes }
            .orEmpty()
        val preferred = (savedCodes + profileCodes)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toSet()
        val candidates = (campusCodes + savedCodes + profileCodes)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .map { code -> IntakeCandidate(code, preferred = code in preferred) }
        val match = matchIntake(identity.intake, candidates)
        return if (match.resolved != null) {
            ResolvedIntake(identity.copy(intake = match.resolved), emptyList())
        } else {
            ResolvedIntake(identity, match.suggestions)
        }
    }
```

Add the holder next to the existing private data classes at the bottom of the file:

```kotlin
    private data class ResolvedIntake(val identity: QuickLookupIdentity, val suggestions: List<String>)
```

Notes for the implementer:

- `it.intake?.trim()` uses the spec §3.2 extraction verbatim; if the generated `CampusClass.intake` is non-nullable this is a harmless warning, not an error.
- Do not touch `availableIntakes`, `resolve()`, `reload()` or `shiftWeek()`: `reload()`/`shiftWeek()` re-enter `loadData` with the already-resolved identity, so the matcher re-hits R0 and stays idempotent; the final update always overwrites `suggestions`, so no stale chips survive a reload.
- Do not add a second `campusSchedule` call, and do not fetch the campus file on the group branch (pinned asymmetry, spec §3.2).
- `clear()` is intentionally unedited (pinned decision 5).

- [ ] **Step 4: Run the tests to verify they pass**

Run: `cd android; $env:JAVA_HOME='C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot'; $env:ANDROID_HOME="$env:LOCALAPPDATA\Android\Sdk"; .\gradlew.bat testDebugUnitTest --tests "*QuickLookupViewModelTest"`.
Expected: PASS — all pre-existing tests plus the 8 new tests. If `openIntakeLoadsWithoutASavedGroup` or `intakeCodeLookupSkipsProfileAndShowsTimetableAndExams` fails on the identity assertion, the fixture correction in Step 1 was missed (pinned decision 6).

- [ ] **Step 5: Commit**

```
feat(profile): resolve intake variants in Quick Lookup load

Refs #6
```

---

### Task 3: Suggestion heading and chips in the result screen

**Files:**
- Modify: `android/app/src/main/java/com/bdhackers/aputui/profile/QuickLookupScreen.kt`
- Test: `android/app/src/test/java/com/bdhackers/aputui/QuickLookupScreenTest.kt`

**Interfaces:**
- Consumes: `state.suggestions` from Task 2; the existing `onUseIntake` callback already on `QuickLookupScreen` (thread it into `LookupResult`, which does not receive it today).
- Produces: heading `"Did you mean one of these intake codes?"` + candidate-verbatim `BoardAction` Filter chips, rendered only under `!state.loadingData && state.classes.isEmpty() && state.suggestions.isNotEmpty()` (spec §3.4/§3.5).

- [ ] **Step 1: Write the failing tests**

Add five tests to `QuickLookupScreenTest` (existing Robolectric + `createComposeRule()` setup; build states with `resultState.copy(...)`, overriding `availableIntakes` to a single entry so the TP chip row stays out of the way). Add imports: `androidx.compose.foundation.rememberScrollState`, `androidx.compose.foundation.verticalScroll`, `androidx.compose.runtime.CompositionLocalProvider`, `androidx.compose.ui.Modifier`, `androidx.compose.ui.platform.LocalDensity`, `androidx.compose.ui.test.performScrollTo`, `androidx.compose.ui.unit.Density`.

```kotlin
@Test
fun emptyResultShowsSuggestionHeadingAndChipsThatFireOnUseIntake() {
    var tapped: String? = null
    composeRule.setContent {
        ApuCompanionTheme {
            QuickLookupScreen(
                state = resultState.copy(
                    identity = QuickLookupIdentity(null, "APU1F2501XX", ""),
                    availableIntakes = listOf("APU1F2501XX"),
                    classes = emptyList(),
                    suggestions = listOf("APU1F2501XX(BIS)", "APU1F2501XX(ISS)"),
                ),
                onQueryChange = {},
                onLookup = {},
                onSelectIntake = {},
                onPreviousWeek = {},
                onNextWeek = {},
                onSelectDay = {},
                onSection = {},
                onReload = {},
                onSaveIntake = {},
                onUseIntake = { tapped = it },
                onRemoveIntake = {},
                onClearSavedIntakes = {},
                onClear = {},
            )
        }
    }

    composeRule.onNodeWithText("Did you mean one of these intake codes?").assertIsDisplayed()
    composeRule.onNode(hasClickAction() and hasText("APU1F2501XX(BIS)")).assertIsDisplayed()
    composeRule.onNode(hasClickAction() and hasText("APU1F2501XX(ISS)")).performClick()
    assertEquals("APU1F2501XX(ISS)", tapped)
}

@Test
fun noSuggestionsHidesTheHeading() {
    composeRule.setContent {
        ApuCompanionTheme {
            QuickLookupScreen(
                state = resultState.copy(
                    identity = QuickLookupIdentity(null, "APU1F2501XX", ""),
                    availableIntakes = listOf("APU1F2501XX"),
                    classes = emptyList(),
                ),
                onQueryChange = {},
                onLookup = {},
                onSelectIntake = {},
                onPreviousWeek = {},
                onNextWeek = {},
                onSelectDay = {},
                onSection = {},
                onReload = {},
                onSaveIntake = {},
                onUseIntake = {},
                onRemoveIntake = {},
                onClearSavedIntakes = {},
                onClear = {},
            )
        }
    }

    composeRule.onAllNodesWithText("Did you mean one of these intake codes?").assertCountEquals(0)
}

@Test
fun nonEmptyClassesHideSuggestionsEvenWhenPresent() {
    composeRule.setContent {
        ApuCompanionTheme {
            QuickLookupScreen(
                state = resultState.copy(
                    identity = QuickLookupIdentity(null, "APU1F2501XX", ""),
                    availableIntakes = listOf("APU1F2501XX"),
                    suggestions = listOf("APU1F2501XX(ISS)"),
                ),
                onQueryChange = {},
                onLookup = {},
                onSelectIntake = {},
                onPreviousWeek = {},
                onNextWeek = {},
                onSelectDay = {},
                onSection = {},
                onReload = {},
                onSaveIntake = {},
                onUseIntake = {},
                onRemoveIntake = {},
                onClearSavedIntakes = {},
                onClear = {},
            )
        }
    }

    // resultState carries one class, so classes.isEmpty() is false: gate stays shut.
    composeRule.onAllNodesWithText("Did you mean one of these intake codes?").assertCountEquals(0)
    composeRule.onNodeWithText("TEST101").assertIsDisplayed()
}

@Test
fun classesOnOtherDaysStillHideSuggestions() {
    composeRule.setContent {
        ApuCompanionTheme {
            QuickLookupScreen(
                state = resultState.copy(
                    identity = QuickLookupIdentity(null, "APU1F2501XX", ""),
                    availableIntakes = listOf("APU1F2501XX"),
                    selectedDay = "TUE",
                    suggestions = listOf("APU1F2501XX(ISS)"),
                ),
                onQueryChange = {},
                onLookup = {},
                onSelectIntake = {},
                onPreviousWeek = {},
                onNextWeek = {},
                onSelectDay = {},
                onSection = {},
                onReload = {},
                onSaveIntake = {},
                onUseIntake = {},
                onRemoveIntake = {},
                onClearSavedIntakes = {},
                onClear = {},
            )
        }
    }

    // visibleClasses is empty for TUE, but classes is non-empty: no chips.
    composeRule.onAllNodesWithText("Did you mean one of these intake codes?").assertCountEquals(0)
}

@Test
fun loadingStateShowsNoSuggestionChips() {
    composeRule.setContent {
        ApuCompanionTheme {
            QuickLookupScreen(
                state = resultState.copy(
                    identity = QuickLookupIdentity(null, "APU1F2501XX", ""),
                    availableIntakes = listOf("APU1F2501XX"),
                    classes = emptyList(),
                    loadingData = true,
                    suggestions = listOf("APU1F2501XX(ISS)"),
                ),
                onQueryChange = {},
                onLookup = {},
                onSelectIntake = {},
                onPreviousWeek = {},
                onNextWeek = {},
                onSelectDay = {},
                onSection = {},
                onReload = {},
                onSaveIntake = {},
                onUseIntake = {},
                onRemoveIntake = {},
                onClearSavedIntakes = {},
                onClear = {},
            )
        }
    }

    composeRule.onAllNodesWithText("Did you mean one of these intake codes?").assertCountEquals(0)
}

@Test
fun suggestionChipsKeepLargeTapTargetsAtDoubleFontScale() {
    composeRule.setContent {
        CompositionLocalProvider(
            LocalDensity provides Density(LocalDensity.current.density, 2f),
        ) {
            ApuCompanionTheme {
                QuickLookupScreen(
                    state = resultState.copy(
                        identity = QuickLookupIdentity(null, "APU1F2501XX", ""),
                        availableIntakes = listOf("APU1F2501XX"),
                        classes = emptyList(),
                        suggestions = listOf("APU1F2501XX(ISS)"),
                    ),
                    onQueryChange = {},
                    onLookup = {},
                    onSelectIntake = {},
                    onPreviousWeek = {},
                    onNextWeek = {},
                    onSelectDay = {},
                    onSection = {},
                    onReload = {},
                    onSaveIntake = {},
                    onUseIntake = {},
                    onRemoveIntake = {},
                    onClearSavedIntakes = {},
                    onClear = {},
                )
            }
        }
    }

    composeRule.onNodeWithText("Did you mean one of these intake codes?")
        .performScrollTo().assertIsDisplayed()
    composeRule.onNode(hasClickAction() and hasText("APU1F2501XX(ISS)"))
        .performScrollTo().assertHeightIsAtLeast(48.dp)
}
```

- [ ] **Step 2: Run the tests to verify they fail**

Run: `cd android; $env:JAVA_HOME='C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot'; $env:ANDROID_HOME="$env:LOCALAPPDATA\Android\Sdk"; .\gradlew.bat testDebugUnitTest --tests "*QuickLookupScreenTest"`.
Expected: FAIL — `emptyResultShowsSuggestionHeadingAndChipsThatFireOnUseIntake` and the 200% test cannot find the heading/chips. The three hide tests pass already (they assert absence).

- [ ] **Step 3: Implement the suggestion block**

In `QuickLookupScreen.kt`:

1. Thread the callback: add `onUseIntake: (String) -> Unit,` to `LookupResult`'s parameter list (after `onSaveIntake`), and pass `onUseIntake = onUseIntake,` at the `LookupResult(...)` call site inside `QuickLookupScreen` (the callback already exists on that composable).

2. Insert the block inside `LookupResult`, immediately after the group-blank `BoardNotice` block and before the `if (state.availableIntakes.size > 1)` FlowRow (spec §3.4 placement: below the Group-unknown notice, above the Reload/Save row; TP chips never coexist since TP suggestions are always empty):

```kotlin
    if (!state.loadingData && state.classes.isEmpty() && state.suggestions.isNotEmpty()) {
        Text(
            text = "Did you mean one of these intake codes?",
            style = BoardLabel,
            color = boardPalette().muted,
            modifier = Modifier.semantics { heading() },
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            state.suggestions.forEach { suggestion ->
                BoardAction(
                    label = suggestion,
                    onClick = { onUseIntake(suggestion) },
                    variant = BoardActionVariant.Filter,
                )
            }
        }
    }
```

No new imports: `BoardLabel`, `heading`/`semantics`, `FlowRow`, `BoardActionVariant.Filter` are already imported/used in this file (the heading mirrors the `"Saved intakes"` heading in `LookupForm`). Do not add a `selected` state to the chips, do not append the group, and do not change any existing string.

- [ ] **Step 4: Run the tests to verify they pass**

Run: `cd android; $env:JAVA_HOME='C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot'; $env:ANDROID_HOME="$env:LOCALAPPDATA\Android\Sdk"; .\gradlew.bat testDebugUnitTest --tests "*QuickLookupScreenTest"`.
Expected: PASS — all pre-existing tests plus the 6 new tests.

- [ ] **Step 5: Commit**

```
feat(profile): offer similar intake codes on empty results

Refs #6
```

---

### Task 4: Dedupe saved intakes by `intakeKey()` (separable step)

**Files:**
- Modify: `android/app/src/main/java/com/bdhackers/aputui/profile/SavedLookupStore.kt`
- Test: `android/app/src/test/java/com/bdhackers/aputui/SavedLookupStoreTest.kt`

**Interfaces:**
- Consumes: `intakeKey()` from Task 1 (same package — no import needed).
- Produces: `save`/`remove` dedupe by key instead of exact string; stored values, the cap-5 `takeLast(5)` order semantics, and the privacy comment are unchanged (spec §5.3). This task is independent: Tasks 1–3 are complete and shippable without it.

- [ ] **Step 1: Write the failing tests**

Add to `SavedLookupStoreTest`:

```kotlin
@Test
fun separatorVariantSaveReplacesInsteadOfDuplicating() {
    val store = SharedPreferencesSavedLookupStore(ApplicationProvider.getApplicationContext())

    store.save("APU1F2501XX(ISS)", null)
    store.save("apu1f2501xx-iss", null)

    // One slot burned, latest verbatim (stored trim+uppercase) retained.
    assertEquals(
        listOf(SavedIntake("APU1F2501XX-ISS", null)),
        store.load(),
    )
}

@Test
fun separatorVariantSaveKeepsCapAndOrder() {
    val store = SharedPreferencesSavedLookupStore(ApplicationProvider.getApplicationContext())

    listOf("AAA", "BBB", "CCC", "DDD").forEach { store.save(it, null) }
    store.save("APU1F2501XX(ISS)", null)
    store.save("APU1F2501XX ISS", "G1")

    // Variant moves to the end with its group; still five entries, newest last.
    assertEquals(
        listOf("AAA", "BBB", "CCC", "DDD", "APU1F2501XX ISS"),
        store.load().map { it.code },
    )
    assertEquals("G1", store.load().last().group)
}

@Test
fun removeBySeparatorVariantRemovesTheStoredEntry() {
    val store = SharedPreferencesSavedLookupStore(ApplicationProvider.getApplicationContext())

    store.save("APU1F2501XX(ISS)", "G1")
    store.save("BBB", null)

    store.remove("APU1F2501XX ISS")

    assertEquals(listOf(SavedIntake("BBB", null)), store.load())
}
```

- [ ] **Step 2: Run the tests to verify they fail**

Run: `cd android; $env:JAVA_HOME='C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot'; $env:ANDROID_HOME="$env:LOCALAPPDATA\Android\Sdk"; .\gradlew.bat testDebugUnitTest --tests "*SavedLookupStoreTest"`.
Expected: FAIL — the three new tests see duplicate entries (exact-string dedupe today). The three pre-existing tests still pass.

- [ ] **Step 3: Implement key-based dedupe**

In `SharedPreferencesSavedLookupStore`, change only the two comparisons. `save` becomes:

```kotlin
    override fun save(code: String, group: String?) {
        val value = code.trim().uppercase()
        if (value.isBlank()) return
        val next = load().filterNot { intakeKey(it.code) == intakeKey(value) }.toMutableList()
        next += SavedIntake(value, group?.takeIf { it.isNotBlank() })
        write(next.takeLast(HISTORY_LIMIT))
    }
```

And `remove` becomes:

```kotlin
    override fun remove(code: String) {
        val value = code.trim().uppercase()
        write(load().filterNot { intakeKey(it.code) == intakeKey(value) })
    }
```

Do **not** change the stored normalization (`trim().uppercase()` stays — existing on-device entries are not migrated), the append-then-`takeLast` order semantics, or anything else in the file. The `FakeSavedLookupStore` test double in `QuickLookupViewModelTest` is intentionally left alone (exact-string double; out of scope for this separable step).

- [ ] **Step 4: Run the tests to verify they pass**

Run: `cd android; $env:JAVA_HOME='C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot'; $env:ANDROID_HOME="$env:LOCALAPPDATA\Android\Sdk"; .\gradlew.bat testDebugUnitTest --tests "*SavedLookupStoreTest"`.
Expected: PASS — all pre-existing tests (cap-5, move-to-end, remove/clear) plus the 3 new tests.

- [ ] **Step 5: Commit**

```
fix(profile): dedupe saved intakes by alphanumeric key

Refs #6
```

---

## Risks and device checks (spec §6, verified in §5.5)

1. **Exams-endpoint normalisation is unknown** (spec §1.6: the probed intake has no published exams, so every variant returned `[]`). Mitigated by design — only a candidate verbatim code is ever sent — but do not claim the exams path is "fixed" until the device check passes: *pick an intake with published exams, type a separator variant, and confirm exams load for the canonical code (record counts only).*
2. **Current-week pool window.** The campus pool is the current-week file APChase already downloads; break weeks and pre-term future intakes have empty/absent pools (spec §1.6/§6.3). Saved ∪ profile still works, and the non-blocking legacy fallback keeps exams-only lookups alive. Device checks: *type bare `APU2F2606IT` and confirm the bare intake's own classes with no `(ISS)` pick (R0); during a break/quiet week, confirm a saved variant still canonicalises or falls back with no raw error copy.*
3. **Saved-with-group asymmetry.** The timetable-print branch never fetches the campus file, so its pool is saved ∪ profile only (spec §3.2/§3.5). Device check: *tap a saved variant that carries a group and confirm the timetable loads for the resolved (or legacy) code with no empty-screen regression vs today; record which path resolved.*
4. **Key collisions between real codes** (two published codes differing only by separators) are handled by the no-auto-pick ambiguity rule. Optional one-off during implementation: from the already-fetched campus list, count distinct keys vs distinct codes (counts only, nothing retained or logged with content).
5. **Week navigation** views other weeks against a current-week pool (pre-existing campus-branch behaviour, spec §6.7). Accepted for this slice; a tapped suggestion loads the current week via existing `useIntake` semantics.

## Verification after implementation (outside this plan)

- Run the full suite: `cd android; $env:JAVA_HOME='C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot'; $env:ANDROID_HOME="$env:LOCALAPPDATA\Android\Sdk"; .\gradlew.bat testDebugUnitTest assembleDebug`. Expected PASS, including `IntakeSearchTest`, `QuickLookupViewModelTest`, `QuickLookupScreenTest`, `SavedLookupStoreTest`.
- Code review (Muse) gates device verification. Do not push before review passes; each task commit already carries `Refs #6` — **do not close #6** in any commit message.
- Push (parent), then Tab A device pass (public features, no sign-in needed; the user enters any Microsoft/APU credentials themselves — the agent only launches screens). Tab A is at `192.168.0.17:5555` on home Wi-Fi (`.50` on the laptop hotspot). Checks (spec §5.5):
  - Type `apu2f2606it iss` (lowercase, space, no parens) → lands on `APU2F2606IT(ISS)` classes; Intake row shows the canonical code.
  - Type bare `APU2F2606IT` → bare intake's own classes (exact R0), identity shows bare — proves no silent `(ISS)` pick.
  - Type `APD2F2606ITISS` → `APD2F2606IT(ISS)` classes via unique key.
  - Type a digit-typo (`…2605…`) → unchanged empty states, **no** chips (pins no-edit-distance on device data).
  - Type gibberish sharing the `APU2F2606IT` base with a wrong suffix → empty states plus similar-code chips; tap a chip → that intake loads.
  - Exams: pick an intake with published exams, type a separator variant → exams shown for the canonical code (closes the §1.6 exams unknown on real data; record counts only).
  - Airplane mode: saved-code variant still canonicalises from saved ∪ profile or falls back legacy — either way no crash and no raw error copy; repeat the first check signed out of attendance to confirm parity.
  - Saved-with-group asymmetry: tap a saved variant that carries a group → timetable loads for the resolved or legacy code; record which, no empty-screen regression vs today.
Only after code review **and** the Tab A pass should the parent close #6.