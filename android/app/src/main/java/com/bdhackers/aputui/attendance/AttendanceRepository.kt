package com.bdhackers.aputui.attendance

import com.bdhackers.aputui.auth.AuthSession
import com.bdhackers.aputui.auth.HttpTransport
import com.bdhackers.aputui.auth.wrapTransportFailure
import java.util.concurrent.atomic.AtomicInteger
import org.json.JSONArray

data class AttendanceRecord(
    val semester: String,
    val module: String,
    val subject: String,
    val totalClasses: Int,
    val absent: Int,
)

data class SubjectSummary(
    val module: String,
    val subject: String,
    val totalClasses: Int,
    val absent: Int,
    val percent: Int?,
)

data class SemesterSummary(
    val semester: String,
    val subjects: List<SubjectSummary>,
    val percent: Double?,
)

data class AttendanceSummary(
    val semesters: List<SemesterSummary> = emptyList(),
    val overallPercent: Double? = null,
    val fromCache: Boolean = false,
)

fun interface AttendanceSigner {
    suspend fun sign(otp: String): Result<SignResult>
}

interface AttendanceSource {
    fun cachedSummary(): AttendanceSummary?
    suspend fun refreshSummary(): AttendanceSummary

    /** Drops the cached snapshot; a no-op for sources that keep no cache. */
    fun invalidateSummary() {}
}

class AttendanceRepository(
    private val session: AuthSession,
    private val transport: HttpTransport,
) : AttendanceSource {
    @Volatile
    private var cached: AttendanceSummary? = null
    private val invalidations = AtomicInteger(0)

    override fun cachedSummary(): AttendanceSummary? = cached?.copy(fromCache = true)

    override fun invalidateSummary() {
        invalidations.incrementAndGet()
        cached = null
    }

    private suspend fun fetch(url: String, headers: Map<String, String>): String =
        try {
            transport.get(url, headers)
        } catch (failure: Exception) {
            throw wrapTransportFailure(failure)
        }

    override suspend fun refreshSummary(): AttendanceSummary {
        val startedAt = invalidations.get()
        val token = session.token
        if (token.isNullOrBlank()) throw IllegalStateException("Signed out")
        val headers = mapOf("Authorization" to "Bearer " + token)
        val intake = firstIntake(fetch(API_BASE + "/student/courses", headers))
        if (intake.isBlank()) throw IllegalStateException("No intake available for this account")
        val body = fetch(API_BASE + "/student/attendance?intake=" + intake, headers)
        val summary = buildSummary(parseAttendance(body)).copy(fromCache = false)
        // A refresh that started before an invalidation must never repopulate the cache.
        if (invalidations.get() == startedAt) cached = summary
        return summary
    }

    companion object {
        const val API_BASE = "https://api.apiit.edu.my"

        fun firstIntake(json: String): String {
            val array = runCatching { JSONArray(json) }.getOrElse { return "" }
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val code = item.optString("INTAKE_CODE", "")
                if (code.isNotBlank()) return code
            }
            return ""
        }
    }
}

fun parseAttendance(json: String): List<AttendanceRecord> {
    val array = runCatching { JSONArray(json) }.getOrElse { return emptyList() }
    val records = mutableListOf<AttendanceRecord>()
    for (index in 0 until array.length()) {
        val item = array.optJSONObject(index) ?: continue
        val module = listOf("SUBJECT_CODE", "MODULE_CODE")
            .map { key -> item.optString(key, "") }
            .firstOrNull { it.isNotBlank() }
            ?: "Unknown"
        var subject = ""
        for (key in listOf("MODULE_ATTENDANCE", "SUBJECT_NAME", "MODULE_NAME", "SUBJECT_DESCRIPTION", "DESCRIPTION", "COURSE_NAME")) {
            val value = item.optString(key, "")
            if (value.isNotBlank()) {
                subject = value
                break
            }
        }
        records += AttendanceRecord(
            semester = item.optString("SEMESTER", "Unknown").ifBlank { "Unknown" },
            module = module,
            subject = subject.ifBlank { module },
            totalClasses = item.optInt("TOTAL_CLASSES", 0).coerceAtLeast(0),
            absent = item.optInt("TOTAL_ABSENT", 0).coerceAtLeast(0),
        )
    }
    return records
}

fun buildSummary(records: List<AttendanceRecord>): AttendanceSummary {
    val semesters = records.groupBy { it.semester }.map { (semester, items) ->
        val total = items.sumOf { it.totalClasses }
        val absent = items.sumOf { it.absent }
        SemesterSummary(
            semester = semester,
            subjects = items.map { subject ->
                SubjectSummary(
                    module = subject.module,
                    subject = subject.subject,
                    totalClasses = subject.totalClasses,
                    absent = subject.absent,
                    percent = percent(subject.totalClasses - subject.absent, subject.totalClasses),
                )
            },
            percent = percentExact(total - absent, total),
        )
    }
    val total = records.sumOf { it.totalClasses }
    val absent = records.sumOf { it.absent }
    return AttendanceSummary(
        semesters = semesters,
        overallPercent = percentExact(total - absent, total),
    )
}

private fun percent(attended: Int, total: Int): Int? =
    percentExact(attended, total)?.let { kotlin.math.round(it).toInt() }

internal fun percentExact(attended: Int, total: Int): Double? =
    if (total <= 0) null else ((attended.toDouble() / total) * 100).coerceIn(0.0, 100.0)
