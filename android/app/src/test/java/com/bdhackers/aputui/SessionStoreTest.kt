package com.bdhackers.aputui

import android.content.Context
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import com.bdhackers.aputui.auth.SharedPreferencesSessionStore
import com.bdhackers.aputui.auth.StoredSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SessionStoreTest {
    private fun preferences(name: String = "session-test"): SharedPreferences =
        ApplicationProvider.getApplicationContext<Context>()
            .getSharedPreferences(name, Context.MODE_PRIVATE)

    @Test
    fun aStoredSessionRoundTripsThroughPreferences() {
        val store = SharedPreferencesSessionStore(preferences("round-trip"))

        store.save(StoredSession("token-test", "key-test", "user-test"))

        assertEquals(StoredSession("token-test", "key-test", "user-test"), store.load())
        store.clear()
        assertNull(store.load())
    }

    @Test
    fun aTokenWithoutAnApiKeyIsNotRestorable() {
        val store = SharedPreferencesSessionStore(preferences("token-only"))

        store.save(StoredSession("token-test", null, "user-test"))

        assertNull(store.load())
    }

    @Test
    fun aCorruptStoreLoadsAsSignedOutInsteadOfCrashing() {
        val corrupt = CorruptOnRead(preferences("corrupt-read"))
        val store = SharedPreferencesSessionStore(corrupt)

        assertNull(store.load())
    }

    @Test
    fun aCorruptStoreSwallowsSaveAndClearFailures() {
        val corrupt = CorruptOnEdit(preferences("corrupt-edit"))
        val store = SharedPreferencesSessionStore(corrupt)
        val session = StoredSession("token-test", "key-test", "user-test")

        store.save(session)
        store.clear()

        assertNull(store.load())
    }

    @Test
    fun credentialsAreWrittenAndClearedSynchronously() {
        val recording = RecordingPreferences(preferences("commit-check"))
        val store = SharedPreferencesSessionStore(recording)

        store.save(StoredSession("token-test", "key-test", "user-test"))
        assertEquals(1, recording.commitCalls)
        assertEquals(0, recording.applyCalls)

        store.clear()
        assertEquals(2, recording.commitCalls)
        assertEquals(0, recording.applyCalls)
    }

    @Test
    fun aMissingPreferencesHandleIsSafe() {
        val store = SharedPreferencesSessionStore(null)

        assertNull(store.load())
        store.save(StoredSession("token-test", "key-test", "user-test"))
        store.clear()
    }
}

private class CorruptOnRead(
    private val delegate: SharedPreferences,
) : SharedPreferences by delegate {
    override fun getString(key: String?, defValue: String?): String? =
        throw IllegalStateException("synthetic corrupt keystore")
}

private class CorruptOnEdit(
    private val delegate: SharedPreferences,
) : SharedPreferences by delegate {
    override fun edit(): SharedPreferences.Editor =
        throw IllegalStateException("synthetic corrupt keystore")
}

private class RecordingPreferences(
    private val delegate: SharedPreferences,
) : SharedPreferences by delegate {
    var commitCalls = 0
        private set
    var applyCalls = 0
        private set

    override fun edit(): SharedPreferences.Editor {
        val editor = delegate.edit()
        return object : SharedPreferences.Editor by editor {
            override fun putString(key: String?, value: String?): SharedPreferences.Editor {
                editor.putString(key, value)
                return this
            }

            override fun clear(): SharedPreferences.Editor {
                editor.clear()
                return this
            }

            override fun commit(): Boolean {
                commitCalls += 1
                return true
            }

            override fun apply() {
                applyCalls += 1
            }
        }
    }
}
