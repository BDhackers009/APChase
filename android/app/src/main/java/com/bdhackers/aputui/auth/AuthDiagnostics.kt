package com.bdhackers.aputui.auth

enum class AuthStep(val label: String) {
    PageLoad("page load"),
    TokenExchange("token exchange"),
    ApiKey("API key"),
}

/** A sign-in failure that knows which step failed, never carrying a code, token or response body. */
class AuthException(val step: AuthStep, val detail: String?) : Exception(step.label)

/**
 * One plain sentence per step. Status codes, exception class names and WebView error
 * strings stay on the exception as [AuthException.detail] and are never rendered.
 */
fun describeAuthFailure(step: AuthStep): String = when (step) {
    AuthStep.PageLoad -> "Could not load the sign-in page. Check your connection and try again."
    AuthStep.TokenExchange -> "APU did not accept the sign-in. Try again."
    AuthStep.ApiKey -> "Cannot reach APU. Try again."
}

private val HTTP_STATUS = Regex("^HTTP \\d{3}$")

/** Best-effort diagnostic detail for the exception; never shown to the student. */
fun safeFailureDetail(failure: Throwable): String? {
    val message = failure.message?.trim()
    if (message != null && HTTP_STATUS.matches(message)) return message
    return failure::class.simpleName
}

fun authFailureText(failure: Throwable): String =
    describeAuthFailure(if (failure is AuthException) failure.step else AuthStep.TokenExchange)
