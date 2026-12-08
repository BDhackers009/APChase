package com.bdhackers.aputui.auth

class AuthSession(
    private val store: SessionStore = MemorySessionStore(),
    private val onClear: () -> Unit = {},
) {
    var token: String? = null
        private set
    var apiKey: String? = null
        private set
    var userId: String? = null
        private set

    init {
        val stored = store.load()
        // A restored session is only usable when both credentials survived; a token
        // alone cannot sign attendance and must not present as signed in.
        if (stored != null && stored.token.isNotBlank() && !stored.apiKey.isNullOrBlank()) {
            token = stored.token
            apiKey = stored.apiKey
            userId = stored.userId
        }
    }

    val isSignedIn: Boolean
        get() = !token.isNullOrBlank()

    fun signIn(token: String, userId: String) {
        this.token = token
        this.userId = userId
        persist()
    }

    fun setApiKey(key: String) {
        apiKey = key
        persist()
    }

    fun clear() {
        token = null
        apiKey = null
        userId = null
        store.clear()
        onClear()
    }

    private fun persist() {
        val currentToken = token ?: return
        if (currentToken.isBlank()) return
        store.save(StoredSession(currentToken, apiKey, userId.orEmpty()))
    }
}
