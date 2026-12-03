package com.bdhackers.aputui

import com.bdhackers.aputui.attendance.buildSummary
import com.bdhackers.aputui.attendance.parseAttendance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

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
    fun zeroTotalClassesStillGivesNullPercentages() {
        val summary = buildSummary(
            parseAttendance("""[{"SEMESTER":"1","SUBJECT_CODE":"A","MODULE_ATTENDANCE":"A","TOTAL_CLASSES":0,"TOTAL_ABSENT":0}]"""),
        )

        assertNull(summary.overallPercent)
        assertNull(summary.semesters.first().percent)
        assertNull(summary.semesters.first().subjects.first().percent)
    }
}
