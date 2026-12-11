package com.bdhackers.aputui.updates

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Downloads a validated release APK to [destFile]. Implementations stream to
 * disk and only report success after the byte count and SHA-256 match the
 * manifest exactly; failures delete the partial file. No URL is logged.
 */
interface UpdateDownloader {
    fun download(
        url: String,
        expectedSize: Long,
        expectedSha256: String,
        destFile: File,
        onProgress: (Long) -> Unit,
    ): Boolean
}

/**
 * Pure java.io download core: stream, count, hash, verify, rename.
 *
 * Bytes land in `<dest>.part` next to the destination. The copy aborts and
 * deletes the partial file as soon as the streamed count exceeds
 * [expectedSize]; at EOF the total must equal [expectedSize] and the
 * lowercase-hex SHA-256 of the streamed bytes must equal [expectedSha256]
 * exactly, otherwise the partial file is deleted and false is returned. On
 * success the partial file is renamed onto [destFile] (replacing any
 * previous file). [onProgress] is invoked after each chunk with the running
 * byte total, so reported values are monotonic. Range/format validation of
 * the expected size and hash is the manifest parser's job, not this core's.
 */
object UpdateDownloaderCore {
    fun download(
        inputStreamProvider: () -> InputStream,
        expectedSize: Long,
        expectedSha256: String,
        destFile: File,
        onProgress: (Long) -> Unit,
    ): Boolean {
        if (expectedSize <= 0L) return false
        val partFile = File(destFile.parentFile, destFile.name + ".part")
        return try {
            destFile.parentFile?.mkdirs()
            if (partFile.exists()) partFile.delete()
            val digest = MessageDigest.getInstance("SHA-256")
            var total = 0L
            var oversize = false
            val input = inputStreamProvider()
            input.use { stream ->
                partFile.outputStream().use { out ->
                    val buffer = ByteArray(COPY_BUFFER_BYTES)
                    while (true) {
                        val read = stream.read(buffer)
                        if (read < 0) break
                        if (read == 0) continue
                        total += read.toLong()
                        if (total > expectedSize) {
                            // Streams close before the partial file is deleted below.
                            oversize = true
                            break
                        }
                        digest.update(buffer, 0, read)
                        out.write(buffer, 0, read)
                        onProgress(total)
                    }
                }
            }
            if (oversize) {
                deleteQuietly(partFile)
                return false
            }
            if (total != expectedSize) {
                deleteQuietly(partFile)
                return false
            }
            if (toLowerHex(digest.digest()) != expectedSha256) {
                deleteQuietly(partFile)
                return false
            }
            if (destFile.exists() && !destFile.delete()) {
                deleteQuietly(partFile)
                return false
            }
            val renamed = partFile.renameTo(destFile)
            if (!renamed) deleteQuietly(partFile)
            renamed
        } catch (_: Exception) {
            deleteQuietly(partFile)
            false
        }
    }

    private const val COPY_BUFFER_BYTES = 64 * 1024

    private fun deleteQuietly(file: File) {
        try {
            if (file.exists()) file.delete()
        } catch (_: Exception) {
            // Best-effort cleanup; the download already failed.
        }
    }

    private fun toLowerHex(bytes: ByteArray): String =
        bytes.joinToString("") { "%02x".format(it) }
}

/**
 * HTTP shell over [UpdateDownloaderCore]: redirects are never followed (any
 * 3xx is a failure), connect/read timeouts are 15s/30s, and only HTTP 200 is
 * accepted. The streamed body is verified by the core before success.
 */
class HttpUpdateDownloader : UpdateDownloader {
    override fun download(
        url: String,
        expectedSize: Long,
        expectedSha256: String,
        destFile: File,
        onProgress: (Long) -> Unit,
    ): Boolean {
        var connection: HttpURLConnection? = null
        return try {
            val urlConnection = (URL(url).openConnection() as HttpURLConnection).also {
                it.instanceFollowRedirects = false
                it.connectTimeout = CONNECT_TIMEOUT_MS
                it.readTimeout = READ_TIMEOUT_MS
                it.useCaches = false
            }
            connection = urlConnection
            if (urlConnection.responseCode != HttpURLConnection.HTTP_OK) return false
            UpdateDownloaderCore.download(
                inputStreamProvider = { urlConnection.inputStream },
                expectedSize = expectedSize,
                expectedSha256 = expectedSha256,
                destFile = destFile,
                onProgress = onProgress,
            )
        } catch (_: Exception) {
            false
        } finally {
            connection?.disconnect()
        }
    }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 15_000
        const val READ_TIMEOUT_MS = 30_000
    }
}