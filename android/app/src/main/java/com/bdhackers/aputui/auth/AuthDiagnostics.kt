package com.bdhackers.aputui.auth

enum class AuthStep(val label: String) {
    PageLoad("page load"),
    TokenExchange("token exchange"),
    ApiKey("API key"),
}

/** A sign-in failure that knows which step failed, never carrying a code, token or response body. */
class AuthException(val step: AuthStep, val detail: String?) : Exception(step.label)

fun describeAuthFailure(step: AuthStep, detail: String?): String {
    val suffix = detail?.takeIf { it.isNotBlank() }?.let { " (" + it + ")" }.orEmpty()
    return "Sign-in failed at " + step.label + suffix + ". Try again."
}

private val HTTP_STATUS = Regex("^HTTP \\d{3}$")
private const val PAGE_ERROR_ALLOWED = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789_.:-"
private const val PAGE_ERROR_LIMIT = 80

fun safeFailureDetail(failure: Throwable): String? {
    val message = failure.message?.trim()
    if (message != null && HTTP_STATUS.matches(message)) return message
    return failure::class.simpleName
}

fun authFailureText(failure: Throwable): String =
    if (failure is AuthException) {
        describeAuthFailure(failure.step, failure.detail)
    } else {
        describeAuthFailure(AuthStep.TokenExchange, safeFailureDetail(failure))
    }

/** Page errors come from the loaded page, so only a short identifier-shaped fragment is shown. */
fun safePageError(detail: String?): String? =
    detail
        ?.filter { it in PAGE_ERROR_ALLOWED }
        ?.take(PAGE_ERROR_LIMIT)
        ?.takeIf { it.isNotBlank() }
