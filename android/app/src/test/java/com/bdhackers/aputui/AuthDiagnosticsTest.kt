package com.bdhackers.aputui

import com.bdhackers.aputui.auth.AuthApi
import com.bdhackers.aputui.auth.AuthException
import com.bdhackers.aputui.auth.AuthSession
import com.bdhackers.aputui.auth.AuthStep
import com.bdhackers.aputui.auth.HttpStatusException
import com.bdhackers.aputui.auth.HttpTransport
import com.bdhackers.aputui.auth.authFailureText
import com.bdhackers.aputui.auth.SessionExpiredException
import com.bdhackers.aputui.auth.describeAuthFailure
import com.bdhackers.aputui.auth.isSessionExpired
import com.bdhackers.aputui.auth.wrapTransportFailure
import com.bdhackers.aputui.auth.safeFailureDetail
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AuthDiagnosticsTest {
    @Test
    fun tokenExchangeFailureNamesTheStepAndStatusCode() = runTest {
        val transport = ScriptedTransport(post = { throw HttpStatusException(401) })

        val failure = runCatching {
            AuthApi(transport, AuthSession()).exchangeCode("code-one")
        }.exceptionOrNull()

        assertTrue(failure is AuthException)
        val auth = failure as AuthException
        assertEquals(AuthStep.TokenExchange, auth.step)
        assertEquals("HTTP 401", auth.detail)
        assertEquals("APU did not accept the sign-in. Try again.", authFailureText(auth))
        assertFalse(authFailureText(auth).contains("code-one"))
        assertFalse(authFailureText(auth).contains("HTTP"))
        assertFalse(authFailureText(auth).contains("Exception"))
        assertFalse(auth.message.orEmpty().contains("code-one"))
    }

    @Test
    fun apiKeyFailureNamesTheApiKeyStep() = runTest {
        val transport = ScriptedTransport(
            get = { throw HttpStatusException(500) },
            post = { "{\"token\":\"token-test\",\"user_id\":\"user-test\"}" },
        )

        val failure = runCatching {
            AuthApi(transport, AuthSession()).fetchApiKey()
        }.exceptionOrNull()

        assertTrue(failure is AuthException)
        assertEquals(AuthStep.ApiKey, (failure as AuthException).step)
        assertEquals("Cannot reach APU. Try again.", authFailureText(failure))
        assertFalse(authFailureText(failure).contains("HTTP"))
    }

    @Test
    fun unexpectedFailuresReportAPlainStep() = runTest {
        val transport = ScriptedTransport(post = { throw IllegalStateException("secret token-test") })

        val failure = runCatching {
            AuthApi(transport, AuthSession()).exchangeCode("code-one")
        }.exceptionOrNull()

        val text = authFailureText(requireNotNull(failure))
        assertEquals("APU did not accept the sign-in. Try again.", text)
        assertFalse(text.contains("IllegalStateException"))
        assertFalse(text.contains("secret"))
    }

    @Test
    fun pageLoadFailureNamesThePageLoadStep() {
        assertEquals(
            "Could not load the sign-in page. Check your connection and try again.",
            describeAuthFailure(AuthStep.PageLoad),
        )
    }

    @Test
    fun eachStepHasOnePlainSentenceWithoutCodesOrClassNames() {
        val sentences = AuthStep.entries.map { step ->
            describeAuthFailure(step).also { text ->
                assertFalse(text, text.contains("HTTP"))
                assertFalse(text, text.contains("Exception"))
                assertFalse(text, text.contains("ERR_"))
                assertFalse(text, text.contains("::"))
            }
        }

        assertEquals(sentences.size, sentences.toSet().size)
    }

    @Test
    fun onlyHttpStatusesAndClassNamesSurviveAsDetail() {
        assertEquals("HTTP 403", safeFailureDetail(HttpStatusException(403)))
        assertEquals("IllegalStateException", safeFailureDetail(IllegalStateException("token-test")))
        assertEquals("IllegalStateException", safeFailureDetail(IllegalStateException("   ")))
        // A message that merely looks like a status is not a typed status.
        assertEquals("IllegalStateException", safeFailureDetail(IllegalStateException("HTTP 403")))
    }

    @Test
    fun unauthorizedTransportFailuresBecomeSessionExpiry() {
        assertTrue(isSessionExpired(HttpStatusException(401)))
        assertTrue(isSessionExpired(HttpStatusException(403)))
        assertFalse(isSessionExpired(HttpStatusException(500)))

        assertTrue(wrapTransportFailure(HttpStatusException(401)) is SessionExpiredException)
        assertTrue(wrapTransportFailure(HttpStatusException(403)) is SessionExpiredException)
        assertFalse(wrapTransportFailure(HttpStatusException(500)) is SessionExpiredException)

        // Message lookalikes must not trigger expiry: only the typed status counts.
        assertFalse(isSessionExpired(IllegalStateException("HTTP 401")))
        assertFalse(wrapTransportFailure(IllegalStateException("HTTP 401")) is SessionExpiredException)
    }

}

private class ScriptedTransport(
    private val get: () -> String = { "{}" },
    private val post: () -> String = { "{}" },
) : HttpTransport {
    override suspend fun get(url: String, headers: Map<String, String>): String = get()

    override suspend fun post(url: String, body: String, headers: Map<String, String>): String = post()
}
