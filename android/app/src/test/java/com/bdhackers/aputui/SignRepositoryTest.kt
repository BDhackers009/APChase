package com.bdhackers.aputui

import com.bdhackers.aputui.auth.AuthSession
import com.bdhackers.aputui.auth.HttpStatusException
import com.bdhackers.aputui.auth.HttpTransport
import com.bdhackers.aputui.auth.SessionExpiredException
import com.bdhackers.aputui.attendance.SignRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SignRepositoryTest {
    @Test
    fun mutationCarriesOtpAndAuthenticatedHeaders() = runTest {
        val transport = SignFakeTransport()
        val session = signedInSession()

        val result = SignRepository(session, transport).sign("123")

        assertTrue(result.isSuccess)
        assertTrue(transport.body.contains("updateAttendance"))
        assertTrue(transport.body.contains("\"otp\":\"123\""))
        assertEquals("Bearer token-test", transport.headers["Authorization"])
        assertEquals("key-test", transport.headers["x-api-key"])
        assertEquals("application/json", transport.headers["Content-Type"])
        assertEquals(1, transport.postCalls)
    }

    @Test
    fun graphQlErrorsBecomeFailuresWithTheServerMessage() = runTest {
        val transport = SignFakeTransport(
            postResult = "{\"errors\":[{\"message\":\"GraphQL error: Invalid OTP\"}]}",
        )

        val result = SignRepository(signedInSession(), transport).sign("999")

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message?.contains("Invalid OTP") == true)
        assertFalse(result.exceptionOrNull()?.message?.contains("GraphQL error") == true)
        assertEquals(1, transport.postCalls)
    }

    @Test
    fun serverFailureIsNotRetried() = runTest {
        val transport = SignFakeTransport(fail = true)

        val result = SignRepository(signedInSession(), transport).sign("123")

        assertTrue(result.isFailure)
        assertEquals(1, transport.postCalls)
    }

    @Test
    fun unauthorizedSignIsReportedAsASessionExpiry() = runTest {
        val transport = SignFakeTransport(failStatus = 401)

        val result = SignRepository(signedInSession(), transport).sign("123")

        assertTrue(result.exceptionOrNull() is SessionExpiredException)
    }

    @Test
    fun cancellationPropagatesInsteadOfBecomingAFailure() = runTest {
        val transport = SignFakeTransport(cancel = true)

        val thrown = runCatching {
            SignRepository(signedInSession(), transport).sign("123")
        }.exceptionOrNull()

        assertTrue(thrown is CancellationException)
    }

    @Test
    fun graphQlAuthErrorsBecomeSessionExpiry() = runTest {
        for (message in listOf("Unauthorized", "Invalid token", "Session expired")) {
            val transport = SignFakeTransport(
                postResult = "{\"errors\":[{\"message\":\"GraphQL error: " + message + "\"}]}",
            )

            val result = SignRepository(signedInSession(), transport).sign("123")

            assertTrue(message, result.exceptionOrNull() is SessionExpiredException)
        }
    }

    @Test
    fun missingCredentialsFailWithoutANetworkCall() = runTest {
        val transport = SignFakeTransport()
        val session = AuthSession().apply { signIn("token-test", "user-test") }

        val result = SignRepository(session, transport).sign("123")

        assertTrue(result.isFailure)
        assertEquals("Sign in to sign attendance.", result.exceptionOrNull()?.message)
        assertEquals(0, transport.postCalls)
    }
}

private fun signedInSession(): AuthSession = AuthSession().apply {
    signIn("token-test", "user-test")
    setApiKey("key-test")
}

private class SignFakeTransport(
    private val postResult: String = "{\"data\":{\"updateAttendance\":{\"id\":\"1\",\"attendance\":\"Y\",\"classcode\":\"CLASS-1\"}}}",
    private val fail: Boolean = false,
    private val failStatus: Int? = null,
    private val cancel: Boolean = false,
) : HttpTransport {
    var url: String = ""
        private set
    var body: String = ""
        private set
    var headers: Map<String, String> = emptyMap()
        private set
    var postCalls = 0
        private set

    override suspend fun get(url: String, headers: Map<String, String>): String = error("not used")

    override suspend fun post(url: String, body: String, headers: Map<String, String>): String {
        postCalls += 1
        this.url = url
        this.body = body
        this.headers = headers
        if (cancel) throw CancellationException("cancelled")
        failStatus?.let { throw HttpStatusException(it) }
        if (fail) throw HttpStatusException(500)
        return postResult
    }
}
