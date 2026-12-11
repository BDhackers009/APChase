package com.bdhackers.aputui

import com.bdhackers.aputui.auth.AuthSession
import com.bdhackers.aputui.auth.SessionStore
import com.bdhackers.aputui.auth.StoredSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AuthSessionTest {
    @Test
    fun signingInStoresTheCredentialsForTheNextLaunch() {
        val store = FakeSessionStore()
        val session = AuthSession(store)

        session.signIn("token-test", "user-test")
        session.setApiKey("key-test")

        assertEquals(StoredSession("token-test", "key-test", "user-test"), store.saved)
    }

    @Test
    fun aNewSessionRestoresAStoredSignIn() {
        val store = FakeSessionStore(StoredSession("token-test", "key-test", "user-test"))

        val session = AuthSession(store)

        assertTrue(session.isSignedIn)
        assertEquals("token-test", session.token)
        assertEquals("key-test", session.apiKey)
        assertEquals("user-test", session.userId)
    }

    @Test
    fun clearingWipesTheStoredSession() {
        val store = FakeSessionStore()
        val session = AuthSession(store)
        session.signIn("token-test", "user-test")
        session.setApiKey("key-test")

        session.clear()

        assertNull(store.saved)
        assertFalse(session.isSignedIn)
        assertNull(session.apiKey)
        assertNull(session.token)
        assertNull(session.userId)
    }

    @Test
    fun aRestoredSessionWithoutAnApiKeyIsNotSignedIn() {
        val store = FakeSessionStore(StoredSession("token-test", null, "user-test"))

        val session = AuthSession(store)

        assertFalse(session.isSignedIn)
        assertNull(session.token)
        assertNull(session.apiKey)
    }

    @Test
    fun clearingAlsoClearsTheWebSession() {
        var cleared = 0
        val session = AuthSession(FakeSessionStore(), onClear = { cleared += 1 })
        session.signIn("token-test", "user-test")
        session.setApiKey("key-test")

        session.clear()

        assertEquals(1, cleared)
    }

    @Test
    fun expiringWipesCredentialsButKeepsTheWebSession() {
        var cleared = 0
        val store = FakeSessionStore()
        val session = AuthSession(store, onClear = { cleared += 1 })
        session.signIn("token-test", "user-test")
        session.setApiKey("key-test")

        session.expire()

        assertNull(store.saved)
        assertFalse(session.isSignedIn)
        assertNull(session.token)
        assertNull(session.apiKey)
        assertNull(session.userId)
        assertEquals(0, cleared)
    }

    @Test
    fun aStoredSessionWithoutATokenIsIgnored() {
        val store = FakeSessionStore(StoredSession("", null, "user-test"))

        val session = AuthSession(store)

        assertFalse(session.isSignedIn)
        assertNull(session.token)
    }
}

private class FakeSessionStore(var saved: StoredSession? = null) : SessionStore {
    override fun load(): StoredSession? = saved
    override fun save(session: StoredSession) {
        saved = session
    }
    override fun clear() {
        saved = null
    }
}
