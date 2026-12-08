package com.bdhackers.aputui.auth

import java.util.Locale
import kotlinx.coroutines.CancellationException

/** The stored credentials were rejected upstream, so the student has to sign in again. */
class SessionExpiredException : Exception("Session expired")

private val UNAUTHORIZED = Regex("^HTTP (401|403)$")

fun isSessionExpired(failure: Throwable): Boolean =
    UNAUTHORIZED.matches(failure.message?.trim().orEmpty())

private val AUTH_FAILURE_PHRASES = listOf("unauthorized", "invalid token", "session expired")

/** GraphQL can report an auth failure inside a 200 response. */
fun isAuthFailureMessage(message: String?): Boolean {
    val lower = message.orEmpty().lowercase(Locale.ENGLISH)
    return AUTH_FAILURE_PHRASES.any { phrase -> phrase in lower }
}

/** Cancellations stay cancellations; an unauthorized response becomes [SessionExpiredException]. */
fun wrapTransportFailure(failure: Exception): Exception = when {
    failure is CancellationException -> failure
    isSessionExpired(failure) -> SessionExpiredException()
    else -> failure
}
