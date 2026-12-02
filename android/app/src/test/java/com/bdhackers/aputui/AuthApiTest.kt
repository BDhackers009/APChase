package com.bdhackers.aputui

import com.bdhackers.aputui.auth.AuthApi
import com.bdhackers.aputui.auth.AuthSession
import com.bdhackers.aputui.auth.HttpTransport
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AuthApiTest {
    @Test
    fun exchangeCodeStoresTokenAndUserId() = runTest {
        val transport = FakeTransport(
            postResult = "{\"token\":{\"token\":\"bearer-one\"},\"user_id\":\"user-one\"}",
        )
        val session = AuthSession()

        AuthApi(transport, session).exchangeCode("code-one")

        assertEquals("bearer-one", session.token)
        assertEquals("user-one", session.userId)
        assertTrue(session.isSignedIn)
        assertTrue(transport.postedBody.contains("code-one"))
    }

    @Test
    fun fetchApiKeyStoresKey() = runTest {
        val transport = FakeTransport(getResult = "{\"API_KEY\":\"key-one\"}")
        val session = AuthSession()

        AuthApi(transport, session).fetchApiKey()

        assertEquals("key-one", session.apiKey)
    }

    @Test
    fun missingTokenLeavesSessionSignedOut() = runTest {
        val transport = FakeTransport(fail = true)
        val session = AuthSession()

        val failure = runCatching { AuthApi(transport, session).exchangeCode("bad-code") }

        assertTrue(failure.isFailure)
        assertFalse(session.isSignedIn)
    }
}

private class FakeTransport(
    private val getResult: String = "{}",
    private val postResult: String = "{}",
    private val fail: Boolean = false,
) : HttpTransport {
    var postedBody: String = ""
        private set

    override suspend fun get(url: String, headers: Map<String, String>): String {
        if (fail) throw IllegalStateException("network")
        return getResult
    }

    override suspend fun post(url: String, body: String, headers: Map<String, String>): String {
        postedBody = body
        if (fail) throw IllegalStateException("network")
        return postResult
    }
}
