package com.bdhackers.aputui.updates

import org.json.JSONObject
import java.math.BigDecimal
import java.math.BigInteger
import java.net.URI

/**
 * A validated in-app update offer parsed from `releases/latest.json`.
 *
 * [parseAndValidate] is fail-closed: it returns null on ANY problem, so a
 * tampered, malformed or hostile manifest can never produce an offer. The
 * rules, in order:
 *
 * - The body must be a JSON object with `"schema_version"` equal to the JSON
 *   number 1 (integral; a string or a fraction is rejected).
 * - `"enabled"` is optional. Absent means enabled. A present non-boolean is
 *   rejected; an explicit `false` disables offers entirely (rejected here,
 *   surfaced as Idle by the controller).
 * - `"version_code"` must be a JSON number with an integral value in Long
 *   range (strings, booleans and fractions are rejected; a fraction-free
 *   float such as `2.0` is accepted as a long). Numbers beyond Long range
 *   are rejected. The value must be >= 0 and strictly greater than the
 *   installed version code — equal or older manifests are stale, not offers.
 * - `"version_name"` must be a non-blank string of at most 64 characters.
 * - `"sha256"` must match `^[0-9a-f]{64}$` (lowercase hex only).
 * - `"size_bytes"` must be an integral JSON number in
 *   1_000_000..200_000_000.
 * - `"notes"` is optional (absent becomes ""); a present non-string is
 *   rejected.
 * - `"apk_url"` must parse as a [URI] with scheme exactly `https`, host
 *   exactly `objectstorage.ap-singapore-1.oraclecloud.com`, no user-info, no
 *   query and no fragment. Its normalized path must start with
 *   `/n/ax9oxhda7yii/b/apchase-snapshots/o/releases/`, must not equal that
 *   prefix (it must name a file under it), and no `.`/`..` segment may
 *   survive normalization — checked on the decoded path and again after
 *   repeated percent-decoding, so `%2e%2e`, `.%2e` and double-encoded
 *   `%252e%252e` traversals are rejected, as are segments that decode to
 *   contain `/` or `\`.
 *
 * The stored [apkUrl] is the manifest's original string; validation above
 * is performed on its normalized form.
 */
data class UpdateManifest(
    val versionCode: Long,
    val versionName: String,
    val apkUrl: String,
    val sha256: String,
    val sizeBytes: Long,
    val notes: String,
)

const val RELEASES_BASE_URL =
    "https://objectstorage.ap-singapore-1.oraclecloud.com/n/ax9oxhda7yii/b/apchase-snapshots/o/releases/"

private const val RELEASES_PATH_PREFIX = "/n/ax9oxhda7yii/b/apchase-snapshots/o/releases/"
private const val RELEASES_HOST = "objectstorage.ap-singapore-1.oraclecloud.com"
private const val MAX_VERSION_NAME_LENGTH = 64
private val SHA256_PATTERN = Regex("^[0-9a-f]{64}$")

/** True when [candidate] is a strictly newer version code than the installed [current]. */
fun isNewer(candidate: Long, current: Int): Boolean = candidate > current.toLong()

/**
 * Parses and fully validates [json] against every rule in the class docs.
 * Returns null on any failure, including a manifest that is not newer than
 * [currentVersionCode].
 */
fun parseAndValidate(json: String, currentVersionCode: Int): UpdateManifest? {
    val manifest = parseCandidate(json)?.manifest ?: return null
    return if (isNewer(manifest.versionCode, currentVersionCode)) manifest else null
}

/** Why a manifest body did not become an offer; lets the controller keep `enabled:false` silent. */
internal enum class UpdateManifestRejection { Disabled, Valid, Invalid }

internal data class UpdateManifestParse(
    val manifest: UpdateManifest?,
    val rejection: UpdateManifestRejection,
)

/**
 * Single-pass parse shared by [parseAndValidate] and the controller. A body
 * with `"enabled":false` is [UpdateManifestRejection.Disabled] even if other
 * fields are also unusable; a fully valid body is
 * [UpdateManifestRejection.Valid] and carries its [UpdateManifest] even when
 * it turns out not to be newer, so the controller can log its version code.
 */
internal fun parseCandidate(json: String): UpdateManifestParse? = try {
    parseCandidateOrNull(json)
} catch (_: Exception) {
    null
}

private fun parseCandidateOrNull(json: String): UpdateManifestParse? {
    val obj = JSONObject(json)

    val enabledValue = if (obj.has("enabled")) obj.get("enabled") else null
    if (enabledValue != null && enabledValue !is Boolean) return invalid()
    if (enabledValue == false) {
        return UpdateManifestParse(manifest = null, rejection = UpdateManifestRejection.Disabled)
    }

    val schema = integralLong(obj.getOrNull("schema_version")) ?: return invalid()
    if (schema != 1L) return invalid()

    val versionCode = integralLong(obj.getOrNull("version_code")) ?: return invalid()
    if (versionCode < 0L) return invalid()

    val versionName = obj.getOrNull("version_name") as? String ?: return invalid()
    if (versionName.isBlank() || versionName.length > MAX_VERSION_NAME_LENGTH) return invalid()

    val apkUrl = obj.getOrNull("apk_url") as? String ?: return invalid()
    if (!isValidApkUrl(apkUrl)) return invalid()

    val sha256 = obj.getOrNull("sha256") as? String ?: return invalid()
    if (!SHA256_PATTERN.matches(sha256)) return invalid()

    val sizeBytes = integralLong(obj.getOrNull("size_bytes")) ?: return invalid()
    if (sizeBytes !in 1_000_000L..200_000_000L) return invalid()

    val notes = when (val raw = obj.getOrNull("notes")) {
        null -> ""
        is String -> raw
        else -> return invalid()
    }

    val manifest = UpdateManifest(
        versionCode = versionCode,
        versionName = versionName,
        apkUrl = apkUrl,
        sha256 = sha256,
        sizeBytes = sizeBytes,
        notes = notes,
    )
    return UpdateManifestParse(
        manifest = manifest,
        rejection = UpdateManifestRejection.Valid,
    )
}

private fun invalid() = UpdateManifestParse(manifest = null, rejection = UpdateManifestRejection.Invalid)

private fun JSONObject.getOrNull(key: String): Any? =
    if (has(key)) get(key) else null

/**
 * The integral value of a raw JSON value, or null when it is not an integral
 * number in Long range. Integer types convert directly; floating types must
 * be finite, fraction-free and inside Long range (values at or beyond 2^63
 * are rejected, which is how org.json surfaces numbers past Long.MAX_VALUE).
 */
private fun integralLong(value: Any?): Long? = when (value) {
    is Byte, is Short, is Int, is Long -> (value as Number).toLong()
    is Float -> integralLong(value.toDouble())
    is Double -> when {
        !value.isFinite() -> null
        value % 1.0 != 0.0 -> null
        value < -9223372036854775808.0 || value >= 9223372036854775808.0 -> null
        else -> value.toLong()
    }
    is BigInteger -> try {
        value.longValueExact()
    } catch (_: ArithmeticException) {
        null
    }
    is BigDecimal -> try {
        value.longValueExact()
    } catch (_: ArithmeticException) {
        null
    }
    else -> null
}

private fun isValidApkUrl(apkUrl: String): Boolean {
    val uri = try {
        URI(apkUrl)
    } catch (_: Exception) {
        return false
    }
    if (uri.scheme != "https") return false
    if (uri.host != RELEASES_HOST) return false
    if (uri.userInfo != null || uri.query != null || uri.fragment != null) return false

    val normalizedPath = uri.normalize().path ?: return false
    if (!normalizedPath.startsWith(RELEASES_PATH_PREFIX)) return false
    if (normalizedPath == RELEASES_PATH_PREFIX) return false
    if (hasTraversalSegment(normalizedPath)) return false
    return true
}

/**
 * True when any path segment is `.` or `..`, or decodes (repeatedly, to catch
 * double-encoding) to one of those or to a segment containing a separator.
 */
private fun hasTraversalSegment(path: String): Boolean {
    var segments = path.split('/')
    repeat(MAX_DECODE_PASSES) {
        for (segment in segments) {
            if (segment == "." || segment == "..") return true
            if (segment.contains('/') || segment.contains('\\')) return true
        }
        val decoded = segments.map(::percentDecodeSegment)
        if (decoded == segments) return false
        segments = decoded
    }
    return segments.any { segment ->
        segment == "." || segment == ".." || segment.contains('/') || segment.contains('\\')
    }
}

private const val MAX_DECODE_PASSES = 3

/** One percent-decoding pass over a segment; invalid `%` sequences are left untouched. */
private fun percentDecodeSegment(segment: String): String {
    if (!segment.contains('%')) return segment
    val bytes = mutableListOf<Byte>()
    var index = 0
    while (index < segment.length) {
        val ch = segment[index]
        if (ch == '%' && index + 2 < segment.length) {
            val hex = segment.substring(index + 1, index + 3)
            val parsed = hex.toIntOrNull(16)
            if (parsed != null) {
                bytes += parsed.toByte()
                index += 3
                continue
            }
        }
        bytes.addAll(ch.toString().toByteArray(Charsets.UTF_8).toList())
        index += 1
    }
    return String(bytes.toByteArray(), Charsets.UTF_8)
}