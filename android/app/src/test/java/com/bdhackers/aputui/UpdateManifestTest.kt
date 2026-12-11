package com.bdhackers.aputui

import com.bdhackers.aputui.updates.RELEASES_BASE_URL
import com.bdhackers.aputui.updates.isNewer
import com.bdhackers.aputui.updates.parseAndValidate
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateManifestTest {
    private val validSha = "a".repeat(64)

    private fun json(
        schemaVersion: Any? = 1,
        versionCode: Any? = 2,
        versionName: Any? = "0.1.1",
        apkUrl: Any? = RELEASES_BASE_URL + "0.1.1/apchase-0.1.1.apk",
        sha256: Any? = validSha,
        sizeBytes: Any? = 20_500_000L,
        notes: Any? = "small fix",
        enabled: Any? = JSONObject.NULL,
        skip: Set<String> = emptySet(),
    ): String {
        val obj = JSONObject()
        fun put(key: String, value: Any?) {
            if (key !in skip && value != null) obj.put(key, value)
        }
        put("schema_version", schemaVersion)
        put("version_code", versionCode)
        put("version_name", versionName)
        put("apk_url", apkUrl)
        put("sha256", sha256)
        put("size_bytes", sizeBytes)
        put("notes", notes)
        if (enabled != JSONObject.NULL) put("enabled", enabled)
        return obj.toString()
    }

    @Test
    fun happyPathParsesEveryField() {
        val manifest = parseAndValidate(json(), currentVersionCode = 1)
        assertNotNull(manifest)
        assertEquals(2L, manifest!!.versionCode)
        assertEquals("0.1.1", manifest.versionName)
        assertEquals(RELEASES_BASE_URL + "0.1.1/apchase-0.1.1.apk", manifest.apkUrl)
        assertEquals(validSha, manifest.sha256)
        assertEquals(20_500_000L, manifest.sizeBytes)
        assertEquals("small fix", manifest.notes)
    }

    @Test
    fun absentNotesDefaultsToEmptyAndAbsentEnabledIsAllowed() {
        val manifest = parseAndValidate(json(notes = null, skip = setOf("notes")), currentVersionCode = 1)
        assertNotNull(manifest)
        assertEquals("", manifest!!.notes)
    }

    @Test
    fun malformedJsonIsRejected() {
        assertNull(parseAndValidate("{", currentVersionCode = 1))
        assertNull(parseAndValidate("", currentVersionCode = 1))
        assertNull(parseAndValidate("[]", currentVersionCode = 1))
        assertNull(parseAndValidate("null", currentVersionCode = 1))
    }

    @Test
    fun schemaVersionMustBeNumberOne() {
        assertNull(parseAndValidate(json(schemaVersion = 2), currentVersionCode = 1))
        assertNull(parseAndValidate(json(schemaVersion = 0), currentVersionCode = 1))
        assertNull(parseAndValidate(json(schemaVersion = "1"), currentVersionCode = 1))
        assertNull(parseAndValidate(json(schemaVersion = 1.5), currentVersionCode = 1))
        assertNull(parseAndValidate(json(skip = setOf("schema_version")), currentVersionCode = 1))
    }

    @Test
    fun disabledAndNonBooleanEnabledAreRejected() {
        assertNull(parseAndValidate(json(enabled = false), currentVersionCode = 1))
        assertNotNull(parseAndValidate(json(enabled = true), currentVersionCode = 1))
        assertNull(parseAndValidate(json(enabled = "false"), currentVersionCode = 1))
        assertNull(parseAndValidate(json(enabled = 0), currentVersionCode = 1))
    }

    @Test
    fun versionCodeMustBeNewerThanCurrent() {
        assertNull(parseAndValidate(json(versionCode = 2), currentVersionCode = 2))
        assertNull(parseAndValidate(json(versionCode = 1), currentVersionCode = 2))
        assertNotNull(parseAndValidate(json(versionCode = 3), currentVersionCode = 2))
    }

    @Test
    fun versionCodeRejectsNegativeZeroStringBoolAndFraction() {
        assertNull(parseAndValidate(json(versionCode = -1), currentVersionCode = 0))
        assertNull(parseAndValidate(json(versionCode = 0), currentVersionCode = 0))
        assertNull(parseAndValidate(json(versionCode = "2"), currentVersionCode = 1))
        assertNull(parseAndValidate(json(versionCode = true), currentVersionCode = 1))
        assertNull(parseAndValidate(json(versionCode = 2.5), currentVersionCode = 1))
        assertNull(parseAndValidate(json(skip = setOf("version_code")), currentVersionCode = 1))
    }

    @Test
    fun integralFloatVersionCodeIsAcceptedAsLong() {
        val manifest = parseAndValidate(json(versionCode = 2.0), currentVersionCode = 1)
        assertNotNull(manifest)
        assertEquals(2L, manifest!!.versionCode)
    }

    @Test
    fun longMaxVersionCodeParsesButBeyondLongRangeIsRejected() {
        val maxJson = json().replace("\"version_code\":2", "\"version_code\":9223372036854775807")
        val manifest = parseAndValidate(maxJson, currentVersionCode = 1)
        assertNotNull(manifest)
        assertEquals(Long.MAX_VALUE, manifest!!.versionCode)

        val overflowJson = json().replace("\"version_code\":2", "\"version_code\":9223372036854775808")
        assertNull(parseAndValidate(overflowJson, currentVersionCode = 1))
    }

    @Test
    fun versionNameMustBeNonBlankAndAtMost64Chars() {
        assertNull(parseAndValidate(json(versionName = ""), currentVersionCode = 1))
        assertNull(parseAndValidate(json(versionName = "   "), currentVersionCode = 1))
        assertNull(parseAndValidate(json(versionName = "v".repeat(65)), currentVersionCode = 1))
        assertNotNull(parseAndValidate(json(versionName = "v".repeat(64)), currentVersionCode = 1))
        assertNull(parseAndValidate(json(versionName = 12), currentVersionCode = 1))
    }

    @Test
    fun sha256MustBeExactly64LowercaseHexChars() {
        assertNull(parseAndValidate(json(sha256 = "a".repeat(63)), currentVersionCode = 1))
        assertNull(parseAndValidate(json(sha256 = "a".repeat(65)), currentVersionCode = 1))
        assertNull(parseAndValidate(json(sha256 = "A".repeat(64)), currentVersionCode = 1))
        assertNull(parseAndValidate(json(sha256 = "g".repeat(64)), currentVersionCode = 1))
        assertNull(parseAndValidate(json(sha256 = ("a".repeat(63)) + "A"), currentVersionCode = 1))
        assertNotNull(parseAndValidate(json(sha256 = "0123456789abcdef".repeat(4)), currentVersionCode = 1))
    }

    @Test
    fun sizeBytesBoundsArePinned() {
        assertNull(parseAndValidate(json(sizeBytes = 999_999L), currentVersionCode = 1))
        assertNotNull(parseAndValidate(json(sizeBytes = 1_000_000L), currentVersionCode = 1))
        assertNotNull(parseAndValidate(json(sizeBytes = 200_000_000L), currentVersionCode = 1))
        assertNull(parseAndValidate(json(sizeBytes = 200_000_001L), currentVersionCode = 1))
        assertNull(parseAndValidate(json(sizeBytes = 0L), currentVersionCode = 1))
        assertNull(parseAndValidate(json(sizeBytes = -5L), currentVersionCode = 1))
        assertNull(parseAndValidate(json(sizeBytes = "20500000"), currentVersionCode = 1))
        assertNull(parseAndValidate(json(sizeBytes = 20.5), currentVersionCode = 1))
    }

    @Test
    fun apkUrlMustBeHttpsOnTheBucketHost() {
        assertNull(
            parseAndValidate(
                json(apkUrl = "http://objectstorage.ap-singapore-1.oraclecloud.com/n/ax9oxhda7yii/b/apchase-snapshots/o/releases/0.1.1/apchase-0.1.1.apk"),
                currentVersionCode = 1,
            ),
        )
        assertNull(
            parseAndValidate(
                json(apkUrl = "https://evil.example.com/n/ax9oxhda7yii/b/apchase-snapshots/o/releases/0.1.1/apchase-0.1.1.apk"),
                currentVersionCode = 1,
            ),
        )
        assertNull(
            parseAndValidate(
                json(apkUrl = "https://objectstorage.ap-singapore-1.oraclecloud.com.evil.example.com/n/ax9oxhda7yii/b/apchase-snapshots/o/releases/x.apk"),
                currentVersionCode = 1,
            ),
        )
        assertNull(
            parseAndValidate(
                json(apkUrl = "HTTPS://objectstorage.ap-singapore-1.oraclecloud.com/n/ax9oxhda7yii/b/apchase-snapshots/o/releases/x.apk"),
                currentVersionCode = 1,
            ),
        )
    }

    @Test
    fun apkUrlRejectsUserInfoQueryAndFragment() {
        assertNull(
            parseAndValidate(
                json(apkUrl = "https://user@objectstorage.ap-singapore-1.oraclecloud.com/n/ax9oxhda7yii/b/apchase-snapshots/o/releases/x.apk"),
                currentVersionCode = 1,
            ),
        )
        assertNull(
            parseAndValidate(json(apkUrl = RELEASES_BASE_URL + "x.apk?token=abc"), currentVersionCode = 1),
        )
        assertNull(
            parseAndValidate(json(apkUrl = RELEASES_BASE_URL + "x.apk#frag"), currentVersionCode = 1),
        )
    }

    @Test
    fun apkUrlPathMustNameAFileUnderTheReleasesPrefix() {
        assertNull(parseAndValidate(json(apkUrl = RELEASES_BASE_URL), currentVersionCode = 1))
        assertNull(
            parseAndValidate(
                json(apkUrl = "https://objectstorage.ap-singapore-1.oraclecloud.com/n/ax9oxhda7yii/b/apchase-snapshots/o/releases-evil/x.apk"),
                currentVersionCode = 1,
            ),
        )
        assertNull(
            parseAndValidate(
                json(apkUrl = "https://objectstorage.ap-singapore-1.oraclecloud.com/n/ax9oxhda7yii/b/apchase-snapshots/o/other/x.apk"),
                currentVersionCode = 1,
            ),
        )
        assertNotNull(parseAndValidate(json(apkUrl = RELEASES_BASE_URL + "x.apk"), currentVersionCode = 1))
    }

    @Test
    fun apkUrlRejectsLiteralAndEncodedTraversal() {
        assertNull(parseAndValidate(json(apkUrl = RELEASES_BASE_URL + "../secret.apk"), currentVersionCode = 1))
        assertNull(parseAndValidate(json(apkUrl = RELEASES_BASE_URL + "sub/../../secret.apk"), currentVersionCode = 1))
        assertNull(parseAndValidate(json(apkUrl = RELEASES_BASE_URL + "%2e%2e/secret.apk"), currentVersionCode = 1))
        assertNull(parseAndValidate(json(apkUrl = RELEASES_BASE_URL + "%2E%2E/secret.apk"), currentVersionCode = 1))
        assertNull(parseAndValidate(json(apkUrl = RELEASES_BASE_URL + ".%2e/secret.apk"), currentVersionCode = 1))
        assertNull(parseAndValidate(json(apkUrl = RELEASES_BASE_URL + "%252e%252e/secret.apk"), currentVersionCode = 1))
        assertNull(parseAndValidate(json(apkUrl = RELEASES_BASE_URL + "%2e%2e%2fsecret.apk"), currentVersionCode = 1))
        assertNull(parseAndValidate(json(apkUrl = RELEASES_BASE_URL + "%5c..%5csecret.apk"), currentVersionCode = 1))
    }

    @Test
    fun notesMustBeStringWhenPresent() {
        assertNull(parseAndValidate(json(notes = 42), currentVersionCode = 1))
        assertNull(parseAndValidate(json(notes = true), currentVersionCode = 1))
    }

    @Test
    fun isNewerComparesAsLongIncludingHugeValues() {
        assertTrue(isNewer(candidate = 2L, current = 1))
        assertFalse(isNewer(candidate = 1L, current = 1))
        assertFalse(isNewer(candidate = 1L, current = 2))
        assertFalse(isNewer(candidate = -1L, current = 0))
        assertTrue(isNewer(candidate = Long.MAX_VALUE, current = Int.MAX_VALUE))
        assertTrue(isNewer(candidate = Int.MAX_VALUE.toLong() + 1L, current = Int.MAX_VALUE))
        assertFalse(isNewer(candidate = 0L, current = 0))
    }
}