package com.bdhackers.aputui

import com.bdhackers.aputui.auth.AuthApi
import com.bdhackers.aputui.auth.AuthException
import com.bdhackers.aputui.auth.AuthSession
import com.bdhackers.aputui.auth.AuthStep
import com.bdhackers.aputui.auth.HttpTransport
import com.bdhackers.aputui.auth.authFailureText
import com.bdhackers.aputui.auth.SessionExpiredException
import com.bdhackers.aputui.auth.describeAuthFailure
import com.bdhackers.aputui.auth.isSessionExpired
import com.bdhackers.aputui.auth.wrapTransportFailure
import com.bdhackers.aputui.auth.safeFailureDetail
import com.bdhackers.aputui.auth.safePageError
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AuthDiagnosticsTest {
    @Test
    fun tokenExchangeFailureNamesTheStepAndStatusCode() = runTest {
        val transport = ScriptedTransport(post = { throw IllegalStateException("HTTP 401") })

        val failure = runCatching {
            AuthApi(transport, AuthSession()).exchangeCode("code-one")
        }.exceptionOrNull()

        assertTrue(failure is AuthException)
        val auth = failure as AuthException
        assertEquals(AuthStep.TokenExchange, auth.step)
        assertEquals("HTTP 401", auth.detail)
        assertEquals(
            "Sign-in failed at token exchange (HTTP 401). Try again.",
            authFailureText(auth),
        )
        assertFalse(authFailureText(auth).contains("code-one"))
        assertFalse(auth.message.orEmpty().contains("code-one"))
    }

    @Test
    fun apiKeyFailureNamesTheApiKeyStep() = runTest {
        val transport = ScriptedTransport(
            get = { throw IllegalStateException("HTTP 500") },
            post = { "{\"token\":\"token-test\",\"user_id\":\"user-test\"}" },
        )

        val failure = runCatching {
            AuthApi(transport, AuthSession()).fetchApiKey()
        }.exceptionOrNull()

        assertTrue(failure is AuthException)
        assertEquals(AuthStep.ApiKey, (failure as AuthException).step)
        assertTrue(authFailureText(failure).contains("API key"))
        assertTrue(authFailureText(failure).contains("(HTTP 500)"))
    }

    @Test
    fun unexpectedFailuresReportTheClassNotTheMessage() = runTest {
        val transport = ScriptedTransport(post = { throw IllegalStateException("secret token-test") })

        val failure = runCatching {
            AuthApi(transport, AuthSession()).exchangeCode("code-one")
        }.exceptionOrNull()

        val text = authFailureText(requireNotNull(failure))
        assertTrue(text.contains("(IllegalStateException)"))
        assertFalse(text.contains("secret"))
    }

    @Test
    fun pageLoadFailureNamesThePageLoadStep() {
        assertEquals(
            "Sign-in failed at page load (net::ERR_NAME_NOT_RESOLVED). Try again.",
            describeAuthFailure(AuthStep.PageLoad, "net::ERR_NAME_NOT_RESOLVED"),
        )
    }

    @Test
    fun missingDetailFormatsWithoutParentheses() {
        assertEquals(
            "Sign-in failed at token exchange. Try again.",
            describeAuthFailure(AuthStep.TokenExchange, null),
        )
    }

    @Test
    fun onlyHttpStatusesAndClassNamesSurviveAsDetail() {
        assertEquals("HTTP 403", safeFailureDetail(IllegalStateException("HTTP 403")))
        assertEquals("IllegalStateException", safeFailureDetail(IllegalStateException("token-test")))
        assertEquals("IllegalStateException", safeFailureDetail(IllegalStateException("   ")))
    }

    @Test
    fun unauthorizedTransportFailuresBecomeSessionExpiry() {
        assertTrue(isSessionExpired(IllegalStateException("HTTP 401")))
        assertTrue(isSessionExpired(IllegalStateException("HTTP 403")))
        assertFalse(isSessionExpired(IllegalStateException("HTTP 500")))

        assertTrue(wrapTransportFailure(IllegalStateException("HTTP 401")) is SessionExpiredException)
        assertFalse(wrapTransportFailure(IllegalStateException("HTTP 500")) is SessionExpiredException)
    }

    @Test
    fun pageErrorTextIsSanitised() {
        assertEquals("net::ERR_NAME_NOT_RESOLVED", safePageError("net::ERR_NAME_NOT_RESOLVED"))
        assertNull(safePageError("   "))

        val sanitised = requireNotNull(safePageError("https://evil.example/?token=secret\n<script>"))
        assertFalse(sanitised.contains("<"))
        assertFalse(sanitised.contains("/"))
        assertFalse(sanitised.contains("?"))
        assertTrue(sanitised.length <= 80)
    }
}

private class ScriptedTransport(
    private val get: () -> String = { "{}" },
    private val post: () -> String = { "{}" },
) : HttpTransport {
    override suspend fun get(url: String, headers: Map<String, String>): String = get()

    override suspend fun post(url: String, body: String, headers: Map<String, String>): String = post()
}
