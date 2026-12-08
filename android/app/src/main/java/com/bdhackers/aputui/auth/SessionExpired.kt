package com.bdhackers.aputui.auth

import kotlinx.coroutines.CancellationException

/** The stored credentials were rejected upstream, so the student has to sign in again. */
class SessionExpiredException : Exception("Session expired")

private val UNAUTHORIZED = Regex("^HTTP (401|403)$")

fun isSessionExpired(failure: Throwable): Boolean =
    UNAUTHORIZED.matches(failure.message?.trim().orEmpty())

/** Cancellations stay cancellations; an unauthorized response becomes [SessionExpiredException]. */
fun wrapTransportFailure(failure: Exception): Exception = when {
    failure is CancellationException -> failure
    isSessionExpired(failure) -> SessionExpiredException()
    else -> failure
}
