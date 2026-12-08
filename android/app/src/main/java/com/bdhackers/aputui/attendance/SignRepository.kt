package com.bdhackers.aputui.attendance

import com.bdhackers.aputui.auth.AuthSession
import com.bdhackers.aputui.auth.HttpTransport
import com.bdhackers.aputui.auth.SessionExpiredException
import com.bdhackers.aputui.auth.isAuthFailureMessage
import com.bdhackers.aputui.auth.wrapTransportFailure
import kotlinx.coroutines.CancellationException
import org.json.JSONObject

data class SignResult(
    val classcode: String? = null,
    val date: String? = null,
    val startTime: String? = null,
    val endTime: String? = null,
    val classType: String? = null,
)

class SignRepository(
    private val session: AuthSession,
    private val transport: HttpTransport,
) : AttendanceSigner {
    override suspend fun sign(otp: String): Result<SignResult> {
        val token = session.token
        val apiKey = session.apiKey
        if (token.isNullOrBlank() || apiKey.isNullOrBlank()) {
            return Result.failure(IllegalStateException("Sign in to sign attendance."))
        }

        return try {
            Result.success(requestSign(token, apiKey, otp))
        } catch (cancellation: CancellationException) {
            // signJob.cancel() must really stop the flow, not turn cancellation into a failure.
            throw cancellation
        } catch (failure: Exception) {
            Result.failure(failure)
        }
    }

    private suspend fun requestSign(token: String, apiKey: String, otp: String): SignResult {
        val payload = JSONObject()
            .put("operationName", "updateAttendance")
            .put("query", MUTATION)
            .put("variables", JSONObject().put("otp", otp))
            .toString()
        val response = JSONObject(
            try {
                transport.post(
                    GRAPHQL_URL,
                    payload,
                    mapOf(
                        "Content-Type" to "application/json",
                        "Authorization" to "Bearer " + token,
                        "x-api-key" to apiKey,
                    ),
                )
            } catch (failure: Exception) {
                throw wrapTransportFailure(failure)
            },
        )

        val errors = response.optJSONArray("errors")
        if (errors != null && errors.length() > 0) {
            val message = errors.optJSONObject(0)
                ?.optString("message", "")
                .orEmpty()
                .removePrefix("GraphQL error: ")
                .ifBlank { "Attendance update failed." }
            // A 200 response can still carry an auth error, which means the session is gone.
            if (isAuthFailureMessage(message)) throw SessionExpiredException()
            throw IllegalStateException(message)
        }

        val status = response.optJSONObject("data")?.optJSONObject("updateAttendance")
        if (status == null || !status.optString("attendance", "").equals("Y", ignoreCase = true)) {
            throw IllegalStateException("Attendance was not updated. Check the code and try again.")
        }

        return SignResult(
            classcode = status.optString("classcode", "").takeIf { it.isNotBlank() },
            date = status.optString("date", "").takeIf { it.isNotBlank() },
            startTime = status.optString("startTime", "").takeIf { it.isNotBlank() },
            endTime = status.optString("endTime", "").takeIf { it.isNotBlank() },
            classType = status.optString("classType", "").takeIf { it.isNotBlank() },
        )
    }

    companion object {
        const val GRAPHQL_URL = "https://attendix.apu.edu.my/graphql"
        const val MUTATION =
            "mutation updateAttendance(\$otp: String!) { updateAttendance(otp: \$otp) { id attendance classcode date startTime endTime classType } }"
    }
}
