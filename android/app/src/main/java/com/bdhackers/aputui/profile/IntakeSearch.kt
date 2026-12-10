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
