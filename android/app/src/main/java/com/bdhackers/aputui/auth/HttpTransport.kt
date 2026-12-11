package com.bdhackers.aputui.auth

import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

interface HttpTransport {
    suspend fun get(url: String, headers: Map<String, String> = emptyMap()): String
    suspend fun post(url: String, body: String, headers: Map<String, String> = emptyMap()): String
}

/** A non-2xx HTTP response. Callers branch on [status], never on the message text. */
internal class HttpStatusException(val status: Int) : Exception("HTTP $status")

/** [HttpTransport] over [HttpURLConnection]; every request runs on [Dispatchers.IO]. */
class UrlConnectionTransport : HttpTransport {
    override suspend fun get(url: String, headers: Map<String, String>): String =
        request("GET", url, null, headers)

    override suspend fun post(url: String, body: String, headers: Map<String, String>): String =
        request("POST", url, body, headers)

    private suspend fun request(
        method: String,
        url: String,
        body: String?,
        headers: Map<String, String>,
    ): String = withContext(Dispatchers.IO) {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = method
            connection.connectTimeout = 20_000
            connection.readTimeout = 20_000
            headers.forEach { (key, value) -> connection.setRequestProperty(key, value) }
            if (body != null) {
                connection.doOutput = true
                connection.outputStream.use { stream ->
                    stream.write(body.toByteArray(StandardCharsets.UTF_8))
                }
            }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (status !in 200..299) throw HttpStatusException(status)
            text
        } finally {
            connection.disconnect()
        }
    }
}
