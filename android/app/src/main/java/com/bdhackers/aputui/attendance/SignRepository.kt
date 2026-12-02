package com.bdhackers.aputui.attendance

import com.bdhackers.aputui.auth.AuthSession
import com.bdhackers.aputui.auth.HttpTransport
import org.json.JSONObject

class SignRepository(
    private val session: AuthSession,
    private val transport: HttpTransport,
) : AttendanceSigner {
    override suspend fun sign(otp: String): Result<Unit> {
        val token = session.token
        val apiKey = session.apiKey
        if (token.isNullOrBlank() || apiKey.isNullOrBlank()) {
            return Result.failure(IllegalStateException("Sign in to sign attendance."))
        }

        return runCatching {
            val payload = JSONObject()
                .put("operationName", "updateAttendance")
                .put("query", MUTATION)
                .put("variables", JSONObject().put("otp", otp))
                .toString()
            val response = transport.post(
                GRAPHQL_URL,
                payload,
                mapOf(
                    "Content-Type" to "application/json",
                    "Authorization" to "Bearer " + token,
                    "x-api-key" to apiKey,
                ),
            )
            val errors = JSONObject(response).optJSONArray("errors")
            if (errors != null && errors.length() > 0) {
                val message = errors.optJSONObject(0)
                    ?.optString("message", "")
                    .orEmpty()
                    .removePrefix("GraphQL error: ")
                    .ifBlank { "Attendance update failed." }
                throw IllegalStateException(message)
            }
        }
    }

    companion object {
        const val GRAPHQL_URL = "https://attendix.apu.edu.my/graphql"
        const val MUTATION =
            "mutation updateAttendance(\$otp: String!) { updateAttendance(otp: \$otp) { id attendance classcode date startTime endTime classType } }"
    }
}
