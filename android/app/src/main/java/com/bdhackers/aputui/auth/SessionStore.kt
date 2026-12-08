package com.bdhackers.aputui.auth

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

data class StoredSession(
    val token: String,
    val apiKey: String?,
    val userId: String,
)

interface SessionStore {
    fun load(): StoredSession?
    fun save(session: StoredSession)
    fun clear()
}

class MemorySessionStore : SessionStore {
    private var saved: StoredSession? = null

    override fun load(): StoredSession? = saved

    override fun save(session: StoredSession) {
        saved = session
    }

    override fun clear() {
        saved = null
    }
}

/**
 * Reads and writes against a [SharedPreferences] handle that may be null or corrupt.
 * A keystore failure degrades to no persistence and never crashes launch or sign-out.
 */
internal class SharedPreferencesSessionStore(
    private val preferences: SharedPreferences?,
) : SessionStore {
    override fun load(): StoredSession? = runCatching {
        preferences?.let { prefs ->
            val token = prefs.getString(TOKEN, null).orEmpty()
            val apiKey = prefs.getString(API_KEY, null)
            if (token.isNotBlank() && !apiKey.isNullOrBlank()) {
                StoredSession(
                    token = token,
                    apiKey = apiKey,
                    userId = prefs.getString(USER_ID, null).orEmpty(),
                )
            } else {
                null
            }
        }
    }.getOrNull()

    override fun save(session: StoredSession) {
        val prefs = preferences ?: return
        // commit() so the credential is durably stored before the sign-in is reported as done.
        runCatching {
            prefs.edit()
                .putString(TOKEN, session.token)
                .putString(API_KEY, session.apiKey)
                .putString(USER_ID, session.userId)
                .commit()
        }
    }

    override fun clear() {
        runCatching { preferences?.edit()?.clear()?.commit() }
    }

    private companion object {
        const val TOKEN = "token"
        const val API_KEY = "api_key"
        const val USER_ID = "user_id"
    }
}

class EncryptedSessionStore(context: Context) : SessionStore {
    private val delegate = SharedPreferencesSessionStore(
        runCatching { create(context.applicationContext) }.getOrNull(),
    )

    override fun load(): StoredSession? = delegate.load()

    override fun save(session: StoredSession) = delegate.save(session)

    override fun clear() = delegate.clear()

    private companion object {
        const val FILE = "apchase_session"

        fun create(context: Context): SharedPreferences {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            return EncryptedSharedPreferences.create(
                context,
                FILE,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
            )
        }
    }
}
