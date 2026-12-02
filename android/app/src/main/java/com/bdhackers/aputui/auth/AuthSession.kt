package com.bdhackers.aputui.auth

class AuthSession {
    var token: String? = null
        private set
    var apiKey: String? = null
        private set
    var userId: String? = null
        private set

    val isSignedIn: Boolean
        get() = !token.isNullOrBlank()

    fun signIn(token: String, userId: String) {
        this.token = token
        this.userId = userId
    }

    fun setApiKey(key: String) {
        apiKey = key
    }

    fun clear() {
        token = null
        apiKey = null
        userId = null
    }
}
