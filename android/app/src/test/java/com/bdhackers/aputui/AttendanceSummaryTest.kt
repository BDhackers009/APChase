package com.bdhackers.aputui

import com.bdhackers.aputui.attendance.AttendanceRepository
import com.bdhackers.aputui.attendance.buildSummary
import com.bdhackers.aputui.attendance.parseAttendance
import com.bdhackers.aputui.auth.AuthSession
import com.bdhackers.aputui.auth.HttpStatusException
import com.bdhackers.aputui.auth.HttpTransport
import com.bdhackers.aputui.auth.SessionExpiredException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class AttendanceSummaryTest {
    @Test
    fun moduleAttendanceIsUsedAsTheSubjectName() {
        val records = parseAttendance(
            """[{"SEMESTER":"2","SUBJECT_CODE":"TEST101","MODULE_ATTENDANCE":"Real subject name","TOTAL_CLASSES":2,"TOTAL_ABSENT":0}]""",
        )

        assertEquals("TEST101", records.first().module)
        assertEquals("Real subject name", records.first().subject)
    }

    @Test
    fun percentagesRoundLikeApspaceInsteadOfTruncating() {
        val summary = buildSummary(
            parseAttendance(
                """[
                  {"SEMESTER":"2","SUBJECT_CODE":"A","MODULE_ATTENDANCE":"A","TOTAL_CLASSES":3,"TOTAL_ABSENT":1},
                  {"SEMESTER":"2","SUBJECT_CODE":"B","MODULE_ATTENDANCE":"B","TOTAL_CLASSES":4,"TOTAL_ABSENT":0}
                ]""",
            ),
        )

        assertEquals(67, summary.semesters.first().subjects.first { it.module == "A" }.percent)
        assertEquals(100, summary.semesters.first().subjects.first { it.module == "B" }.percent)
        assertEquals(85.7, summary.semesters.first().percent!!, 0.05)
        assertEquals(85.7, summary.overallPercent!!, 0.05)
    }

    @Test
    fun unauthorizedSummaryRefreshIsReportedAsASessionExpiry() = runTest {
        val transport = object : HttpTransport {
            override suspend fun get(url: String, headers: Map<String, String>): String =
                throw HttpStatusException(403)

            override suspend fun post(
                url: String,
                body: String,
                headers: Map<String, String>,
            ): String = error("not used")
        }
        val session = AuthSession().apply { signIn("token-test", "user-test") }

        val failure = runCatching {
            AttendanceRepository(session, transport).refreshSummary()
        }.exceptionOrNull()

        assertTrue(failure is SessionExpiredException)
    }

    @Test
    fun aRefreshFinishingAfterInvalidationDoesNotRefillTheCache() = runTest {
        val gate = CompletableDeferred<Unit>()
        val transport = object : HttpTransport {
            override suspend fun get(url: String, headers: Map<String, String>): String {
                if (url.endsWith("/student/courses")) {
                    return """[{"INTAKE_CODE":"INTAKE-A"}]"""
                }
                gate.await()
                return """[{"SEMESTER":"1","SUBJECT_CODE":"A","MODULE_ATTENDANCE":"A","TOTAL_CLASSES":2,"TOTAL_ABSENT":0}]"""
            }

            override suspend fun post(
                url: String,
                body: String,
                headers: Map<String, String>,
            ): String = error("not used")
        }
        val repository = AttendanceRepository(
            AuthSession().apply { signIn("token-test", "user-test") },
            transport,
        )

        val job = launch { runCatching { repository.refreshSummary() } }
        runCurrent()
        repository.invalidateSummary()
        gate.complete(Unit)
        advanceUntilIdle()

        assertTrue(job.isCompleted)
        assertNull(repository.cachedSummary())
    }

    @Test
    fun zeroTotalClassesStillGivesNullPercentages() {
        val summary = buildSummary(
            parseAttendance("""[{"SEMESTER":"1","SUBJECT_CODE":"A","MODULE_ATTENDANCE":"A","TOTAL_CLASSES":0,"TOTAL_ABSENT":0}]"""),
        )

        assertNull(summary.overallPercent)
        assertNull(summary.semesters.first().percent)
        assertNull(summary.semesters.first().subjects.first().percent)
    }
}
