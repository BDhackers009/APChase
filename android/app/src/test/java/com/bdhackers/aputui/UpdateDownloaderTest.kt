package com.bdhackers.aputui

import com.bdhackers.aputui.updates.UpdateDownloaderCore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

class UpdateDownloaderTest {
    @get:Rule
    val tmp: TemporaryFolder = TemporaryFolder()

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }

    private fun smallChunkStream(bytes: ByteArray, chunk: Int): InputStream =
        object : InputStream() {
            private val inner = ByteArrayInputStream(bytes)
            override fun read(): Int = inner.read()
            override fun read(b: ByteArray, off: Int, len: Int): Int =
                inner.read(b, off, minOf(len, chunk))
        }

    @Test
    fun correctBytesAndHashLandInDestinationAndProgressIsMonotonic() {
        val bytes = ByteArray(10_000) { (it % 251).toByte() }
        val dest = File(tmp.root, "apchase-update-2.apk")
        val progress = mutableListOf<Long>()

        val ok = UpdateDownloaderCore.download(
            inputStreamProvider = { ByteArrayInputStream(bytes) },
            expectedSize = bytes.size.toLong(),
            expectedSha256 = sha256Hex(bytes),
            destFile = dest,
            onProgress = { progress += it },
        )

        assertTrue(ok)
        assertTrue(dest.exists())
        assertTrue(dest.readBytes().contentEquals(bytes))
        assertFalse(File(tmp.root, "apchase-update-2.apk.part").exists())
        assertEquals(bytes.size.toLong(), progress.last())
        assertTrue(progress.zipWithNext().all { (a, b) -> b >= a })
    }

    @Test
    fun chunkedStreamReportsEveryChunkProgress() {
        val bytes = ByteArray(100) { it.toByte() }
        val dest = File(tmp.root, "chunked.apk")
        val progress = mutableListOf<Long>()

        val ok = UpdateDownloaderCore.download(
            inputStreamProvider = { smallChunkStream(bytes, chunk = 7) },
            expectedSize = bytes.size.toLong(),
            expectedSha256 = sha256Hex(bytes),
            destFile = dest,
            onProgress = { progress += it },
        )

        assertTrue(ok)
        assertTrue(progress.size > 1)
        assertEquals(100L, progress.last())
        assertTrue(progress.zipWithNext().all { (a, b) -> b >= a })
    }

    @Test
    fun wrongHashDeletesPartialAndFails() {
        val bytes = ByteArray(1_000) { 1 }
        val dest = File(tmp.root, "wrong.apk")

        val ok = UpdateDownloaderCore.download(
            inputStreamProvider = { ByteArrayInputStream(bytes) },
            expectedSize = bytes.size.toLong(),
            expectedSha256 = sha256Hex(ByteArray(1_000) { 2 }),
            destFile = dest,
            onProgress = {},
        )

        assertFalse(ok)
        assertFalse(dest.exists())
        assertFalse(File(tmp.root, "wrong.apk.part").exists())
    }

    @Test
    fun truncatedStreamFailsAndDeletesPartial() {
        val expected = ByteArray(2_000) { 3 }
        val dest = File(tmp.root, "truncated.apk")

        val ok = UpdateDownloaderCore.download(
            inputStreamProvider = { ByteArrayInputStream(ByteArray(500) { 3 }) },
            expectedSize = expected.size.toLong(),
            expectedSha256 = sha256Hex(expected),
            destFile = dest,
            onProgress = {},
        )

        assertFalse(ok)
        assertFalse(dest.exists())
        assertFalse(File(tmp.root, "truncated.apk.part").exists())
    }

    @Test
    fun oversizeStreamAbortsAndDeletesPartial() {
        val dest = File(tmp.root, "oversize.apk")
        val progress = mutableListOf<Long>()

        val ok = UpdateDownloaderCore.download(
            inputStreamProvider = { ByteArrayInputStream(ByteArray(5_000) { 4 }) },
            expectedSize = 1_000L,
            expectedSha256 = sha256Hex(ByteArray(1_000) { 4 }),
            destFile = dest,
            onProgress = { progress += it },
        )

        assertFalse(ok)
        assertFalse(dest.exists())
        assertFalse(File(tmp.root, "oversize.apk.part").exists())
    }

    @Test
    fun providerFailureFailsWithoutLeavingFiles() {
        val dest = File(tmp.root, "provider.apk")

        val ok = UpdateDownloaderCore.download(
            inputStreamProvider = { throw IOException("boom") },
            expectedSize = 100L,
            expectedSha256 = sha256Hex(ByteArray(100) { 5 }),
            destFile = dest,
            onProgress = {},
        )

        assertFalse(ok)
        assertFalse(dest.exists())
        assertFalse(File(tmp.root, "provider.apk.part").exists())
    }

    @Test
    fun streamFailureMidCopyFailsAndDeletesPartial() {
        val dest = File(tmp.root, "midfail.apk")
        val failing = object : InputStream() {
            private var served = false
            override fun read(): Int = throw IOException("mid-stream boom")
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (!served) {
                    served = true
                    b[off] = 1
                    return 1
                }
                throw IOException("mid-stream boom")
            }
        }

        val ok = UpdateDownloaderCore.download(
            inputStreamProvider = { failing },
            expectedSize = 100L,
            expectedSha256 = sha256Hex(ByteArray(100) { 1 }),
            destFile = dest,
            onProgress = {},
        )

        assertFalse(ok)
        assertFalse(dest.exists())
        assertFalse(File(tmp.root, "midfail.apk.part").exists())
    }

    @Test
    fun successfulDownloadReplacesExistingDestination() {
        val dest = File(tmp.root, "replace.apk")
        dest.writeBytes(byteArrayOf(9, 9, 9))
        val bytes = ByteArray(300) { 8 }

        val ok = UpdateDownloaderCore.download(
            inputStreamProvider = { ByteArrayInputStream(bytes) },
            expectedSize = bytes.size.toLong(),
            expectedSha256 = sha256Hex(bytes),
            destFile = dest,
            onProgress = {},
        )

        assertTrue(ok)
        assertTrue(dest.readBytes().contentEquals(bytes))
    }
}