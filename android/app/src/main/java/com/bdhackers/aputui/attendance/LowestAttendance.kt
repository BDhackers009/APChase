package com.bdhackers.aputui.attendance

import java.util.Locale

data class LowestAttendanceStrip(
    val semester: String,
    val module: String,
    val subject: String,
    val totalClasses: Int,
    val absent: Int,
    val exactPercent: Double,
) {
    val attended: Int get() = totalClasses - absent
}

fun lowestAttendanceStrip(summary: AttendanceSummary?): LowestAttendanceStrip? {
    if (summary == null || summary.semesters.isEmpty()) return null

    val numeric = summary.semesters.withIndex().mapNotNull { (index, semester) ->
        val key = semester.semester.trim().toDoubleOrNull()?.takeIf { it.isFinite() }
            ?: return@mapNotNull null
        Triple(key, index, semester)
    }
    val current = if (numeric.isEmpty()) {
        summary.semesters.last()
    } else {
        numeric.maxWithOrNull(
            compareBy<Triple<Double, Int, SemesterSummary>> { it.first }.thenBy { it.second },
        )!!.third
    }

    val winner = current.subjects
        .filter { it.totalClasses > 0 }
        .map { subject ->
            // totalClasses > 0 here, so percentExact cannot return null.
            subject to percentExact(subject.totalClasses - subject.absent, subject.totalClasses)!!
        }
        .minWithOrNull(
            compareBy<Pair<SubjectSummary, Double>> { it.second }
                .thenByDescending { it.first.absent }
                .thenBy { it.first.module.lowercase(Locale.ENGLISH) }
                .thenBy { it.first.subject.lowercase(Locale.ENGLISH) },
        ) ?: return null
    if (winner.second >= 100.0) return null

    val subject = winner.first
    return LowestAttendanceStrip(
        semester = current.semester,
        module = subject.module,
        subject = subject.subject,
        totalClasses = subject.totalClasses,
        absent = subject.absent,
        exactPercent = winner.second,
    )
}
