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

class EncryptedSessionStore(context: Context) : SessionStore {
    // A keystore failure must degrade to no persistence, never crash launch. The cause is not logged.
    private val preferences: SharedPreferences? =
        runCatching { create(context.applicationContext) }.getOrNull()

    override fun load(): StoredSession? {
        val prefs = preferences ?: return null
        val token = prefs.getString(TOKEN, null).orEmpty()
        if (token.isBlank()) return null
        return StoredSession(
            token = token,
            apiKey = prefs.getString(API_KEY, null),
            userId = prefs.getString(USER_ID, null).orEmpty(),
        )
    }

    override fun save(session: StoredSession) {
        val prefs = preferences ?: return
        prefs.edit()
            .putString(TOKEN, session.token)
            .putString(API_KEY, session.apiKey)
            .putString(USER_ID, session.userId)
            .apply()
    }

    override fun clear() {
        preferences?.edit()?.clear()?.apply()
    }

    private companion object {
        const val FILE = "apchase_session"
        const val TOKEN = "token"
        const val API_KEY = "api_key"
        const val USER_ID = "user_id"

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
