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
