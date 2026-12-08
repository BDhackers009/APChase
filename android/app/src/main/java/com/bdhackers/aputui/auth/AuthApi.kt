package com.bdhackers.aputui.auth

import kotlinx.coroutines.CancellationException
import org.json.JSONObject

class AuthApi(
    private val transport: HttpTransport,
    private val session: AuthSession,
) {
    suspend fun exchangeCode(code: String) {
        try {
            val body = JSONObject().put("code", code).toString()
            val response = JSONObject(
                transport.post(
                    TOKEN_URL,
                    body,
                    mapOf("Content-Type" to "application/json"),
                ),
            )
            val token = response.getString("token")
            val userId = response.getString("user_id")
            session.signIn(token, userId)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (failure: Exception) {
            throw AuthException(AuthStep.TokenExchange, safeFailureDetail(failure))
        }
    }

    suspend fun fetchApiKey() {
        try {
            val response = JSONObject(transport.get(API_KEY_URL))
            session.setApiKey(response.getString("API_KEY"))
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (failure: Exception) {
            throw AuthException(AuthStep.ApiKey, safeFailureDetail(failure))
        }
    }

    companion object {
        const val TOKEN_URL = "https://auth.apu.edu.my/token"
        const val API_KEY_URL = "https://api.apiit.edu.my/attendix_key/api_key"
    }
}
