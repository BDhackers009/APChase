package com.bdhackers.aputui

import com.bdhackers.aputui.attendance.AttendanceSummary
import com.bdhackers.aputui.attendance.SemesterSummary
import com.bdhackers.aputui.attendance.SubjectSummary
import com.bdhackers.aputui.attendance.lowestAttendanceStrip
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LowestAttendanceTest {
    // Spec case 1: null / empty inputs.
    @Test
    fun nullSummaryAndEmptySemestersReturnNull() {
        assertNull(lowestAttendanceStrip(null))
        assertNull(lowestAttendanceStrip(AttendanceSummary()))
        assertNull(lowestAttendanceStrip(summary()))
    }

    @Test
    fun selectedSemesterWithEmptySubjectsReturnsNullEvenIfOlderSemesterHasData() {
        val result = lowestAttendanceStrip(
            summary(
                listOf(
                    semester("1", listOf(subject("OLD101", total = 4, absent = 4))),
                    semester("2.0"),
                ),
            ),
        )
        assertNull(result)
    }

    // Spec cases 2 + 6: current-semester selection; non-current values ignored.
    @Test
    fun numericMaxWinsAndNonCurrentLowerPercentIsIgnored() {
        val strip = lowestAttendanceStrip(
            summary(
                listOf(
                    semester("1", listOf(subject("OLD101", total = 4, absent = 4))),
                    semester("2.0", listOf(subject("NEW201", total = 4, absent = 1))),
                ),
            ),
        )

        assertEquals("2.0", strip?.semester)
        assertEquals("NEW201", strip?.module)
        assertEquals(75.0, strip?.exactPercent ?: -1.0, 0.0)
    }

    @Test
    fun numericMaxIsOrderIndependent() {
        val strip = lowestAttendanceStrip(
            summary(
                listOf(
                    semester("2.0", listOf(subject("NEW201", total = 4, absent = 1))),
                    semester("1", listOf(subject("OLD101", total = 4, absent = 4))),
                ),
            ),
        )

        assertEquals("2.0", strip?.semester)
        assertEquals("NEW201", strip?.module)
    }

    @Test
    fun semesterTenBeatsSemesterTwoNumericallyNotLexicographically() {
        val strip = lowestAttendanceStrip(
            summary(
                listOf(
                    semester("2", listOf(subject("OLD201", total = 4, absent = 4))),
                    semester("10", listOf(subject("NEW1001", total = 4, absent = 2))),
                ),
            ),
        )

        assertEquals("10", strip?.semester)
        assertEquals("NEW1001", strip?.module)
        assertEquals(2, strip?.attended)
    }

    @Test
    fun numericTieIsWonByLaterIndex() {
        val strip = lowestAttendanceStrip(
            summary(
                listOf(
                    semester("2.0", listOf(subject("FIRST201", total = 4, absent = 2))),
                    semester("2", listOf(subject("LATER201", total = 4, absent = 3))),
                ),
            ),
        )

        assertEquals("2", strip?.semester)
        assertEquals("LATER201", strip?.module)
    }

    @Test
    fun allUnparseableFallsBackToLastSemester() {
        val strip = lowestAttendanceStrip(
            summary(
                listOf(
                    semester("Unknown", listOf(subject("OLD101", total = 4, absent = 4))),
                    semester("VII", listOf(subject("NEW701", total = 4, absent = 2))),
                ),
            ),
        )

        assertEquals("VII", strip?.semester)
        assertEquals("NEW701", strip?.module)
    }

    @Test
    fun mixedUnparseableAndNumericPrefersNumericInEitherOrder() {
        val unknownFirst = lowestAttendanceStrip(
            summary(
                listOf(
                    semester("Unknown", listOf(subject("OLD101", total = 4, absent = 4))),
                    semester("1", listOf(subject("NEW101", total = 4, absent = 2))),
                ),
            ),
        )
        val numericFirst = lowestAttendanceStrip(
            summary(
                listOf(
                    semester("1", listOf(subject("NEW101", total = 4, absent = 2))),
                    semester("Unknown", listOf(subject("OLD101", total = 4, absent = 4))),
                ),
            ),
        )

        assertEquals("1", unknownFirst?.semester)
        assertEquals("1", numericFirst?.semester)
        assertEquals("NEW101", numericFirst?.module)
    }

    @Test
    fun semesterKeysAreTrimmedAndNonFiniteKeysDoNotParse() {
        val trimmed = lowestAttendanceStrip(
            summary(
                listOf(
                    semester("2", listOf(subject("OLD201", total = 4, absent = 1))),
                    semester(" 10 ", listOf(subject("NEW1001", total = 4, absent = 2))),
                ),
            ),
        )
        val infinity = lowestAttendanceStrip(
            summary(
                listOf(
                    semester("Infinity", listOf(subject("OLD999", total = 4, absent = 4))),
                    semester("1", listOf(subject("NEW101", total = 4, absent = 2))),
                ),
            ),
        )
        val nan = lowestAttendanceStrip(
            summary(
                listOf(
                    semester("NaN", listOf(subject("OLD998", total = 4, absent = 4))),
                    semester("1", listOf(subject("NEW101", total = 4, absent = 2))),
                ),
            ),
        )

        // Trimmed for parsing, copied verbatim into the result.
        assertEquals(" 10 ", trimmed?.semester)
        assertEquals("1", infinity?.semester)
        assertEquals("1", nan?.semester)
    }

    // Spec case 3: zero-class subjects carry no signal.
    @Test
    fun onlyZeroClassSubjectInCurrentSemesterReturnsNull() {
        val result = lowestAttendanceStrip(
            summary(listOf(semester("2.0", listOf(subject("ZERO101", total = 0, absent = 0))))),
        )
        assertNull(result)
    }

    @Test
    fun zeroClassSubjectNeverWinsAlongsideABelow100Subject() {
        val strip = lowestAttendanceStrip(
            summary(
                listOf(
                    semester(
                        "2.0",
                        listOf(
                            subject("ZERO101", total = 0, absent = 0),
                            subject("REAL201", total = 4, absent = 1),
                        ),
                    ),
                ),
            ),
        )

        assertEquals("REAL201", strip?.module)
        assertEquals(4, strip?.totalClasses)
    }

    // Spec case 4: the <100 gate and the attended derivation.
    @Test
    fun allSubjectsAt100ReturnsNull() {
        val result = lowestAttendanceStrip(
            summary(
                listOf(
                    semester(
                        "2.0",
                        listOf(
                            subject("PERF201", total = 4, absent = 0),
                            subject("PERF202", total = 2, absent = 0),
                        ),
                    ),
                ),
            ),
        )
        assertNull(result)
    }

    @Test
    fun singleModuleAt100ReturnsNull() {
        val result = lowestAttendanceStrip(
            summary(listOf(semester("2.0", listOf(subject("PERF201", total = 4, absent = 0))))),
        )
        assertNull(result)
    }

    @Test
    fun singleModuleBelow100ReturnsItsDataWithDerivedAttended() {
        val strip = lowestAttendanceStrip(
            summary(
                listOf(
                    semester(
                        "2.0",
                        listOf(
                            subject(
                                "TEST301",
                                subject = "Synthetic attendance subject",
                                total = 4,
                                absent = 1,
                            ),
                        ),
                    ),
                ),
            ),
        )

        assertEquals("2.0", strip?.semester)
        assertEquals("TEST301", strip?.module)
        assertEquals("Synthetic attendance subject", strip?.subject)
        assertEquals(3, strip?.attended)
        assertEquals(4, strip?.totalClasses)
        assertEquals(1, strip?.absent)
        assertEquals(75.0, strip?.exactPercent ?: -1.0, 0.0)
    }

    // Spec case 5: tie-break chain exact% asc -> absent desc -> module A-Z -> subject A-Z.
    @Test
    fun equalExactPercentIsWonByLargerAbsent() {
        val strip = lowestAttendanceStrip(
            summary(
                listOf(
                    semester(
                        "2.0",
                        listOf(
                            subject("SMALL101", total = 2, absent = 1),
                            subject("LARGE101", total = 10, absent = 5),
                        ),
                    ),
                ),
            ),
        )

        assertEquals("LARGE101", strip?.module)
        assertEquals(5, strip?.absent)
        assertEquals(50.0, strip?.exactPercent ?: -1.0, 0.0)
    }

    @Test
    fun equalPercentAndAbsentIsWonByModuleAlphabeticallyIgnoringCase() {
        // Subject names are reversed on purpose: module must be compared first.
        val strip = lowestAttendanceStrip(
            summary(
                listOf(
                    semester(
                        "2.0",
                        listOf(
                            subject("beta101", subject = "AAA subject", total = 4, absent = 1),
                            subject("ALPHA101", subject = "ZZZ subject", total = 4, absent = 1),
                        ),
                    ),
                ),
            ),
        )

        assertEquals("ALPHA101", strip?.module)
    }

    @Test
    fun equalPercentAbsentAndModuleIsWonBySubjectAlphabeticallyIgnoringCase() {
        val strip = lowestAttendanceStrip(
            summary(
                listOf(
                    semester(
                        "2.0",
                        listOf(
                            subject("TEST701", subject = "Zebra subject", total = 4, absent = 1),
                            subject("TEST701", subject = "apple subject", total = 4, absent = 1),
                        ),
                    ),
                ),
            ),
        )

        assertEquals("apple subject", strip?.subject)
        assertEquals(3, strip?.attended)
    }

    @Test
    fun exactPercentOrderingBeatsRoundedDisplayAndAbsent() {
        // Both rows display 67 (rounded Int); the 2/3 subject is exactly lower
        // and must win despite the other's far larger absent count.
        val strip = lowestAttendanceStrip(
            summary(
                listOf(
                    semester(
                        "2.0",
                        listOf(
                            subject("ROUND201", total = 100, absent = 33, percent = 67),
                            subject("EXACT201", total = 3, absent = 1, percent = 67),
                        ),
                    ),
                ),
            ),
        )

        assertEquals("EXACT201", strip?.module)
        assertEquals(200.0 / 3.0, strip?.exactPercent ?: -1.0, 0.001)
        assertEquals(2, strip?.attended)
    }

    // Spec case 6 (continued): headline percents are never read.
    @Test
    fun overallAndSemesterPercentsNeverInfluenceResult() {
        val allPerfect = lowestAttendanceStrip(
            summary(
                listOf(
                    semester("2.0", listOf(subject("PERF201", total = 4, absent = 0)), percent = 0.0),
                ),
                overall = 0.0,
            ),
        )
        val belowHundred = lowestAttendanceStrip(
            summary(
                listOf(
                    semester("2.0", listOf(subject("REAL201", total = 4, absent = 1)), percent = 100.0),
                ),
                overall = 100.0,
            ),
        )

        assertNull(allPerfect)
        assertEquals("REAL201", belowHundred?.module)
    }

    // Spec case 7: anomalous counts mirror the tab row (raw, coerced 0.0%).
    @Test
    fun absentGreaterThanTotalCoercesToZeroWithNegativeAttended() {
        val strip = lowestAttendanceStrip(
            summary(
                listOf(
                    semester(
                        "2.0",
                        listOf(
                            subject("HALF201", total = 4, absent = 2),
                            subject("ANOM201", total = 2, absent = 5),
                        ),
                    ),
                ),
            ),
        )

        assertEquals("ANOM201", strip?.module)
        assertEquals(0.0, strip?.exactPercent ?: -1.0, 0.0)
        assertEquals(-3, strip?.attended)
    }

    private fun subject(
        module: String,
        subject: String = module,
        total: Int,
        absent: Int,
        percent: Int? = null,
    ): SubjectSummary = SubjectSummary(
        module = module,
        subject = subject,
        totalClasses = total,
        absent = absent,
        percent = percent,
    )

    private fun semester(
        name: String,
        subjects: List<SubjectSummary> = emptyList(),
        percent: Double? = null,
    ): SemesterSummary = SemesterSummary(
        semester = name,
        subjects = subjects,
        percent = percent,
    )

    private fun summary(
        semesters: List<SemesterSummary> = emptyList(),
        overall: Double? = null,
    ): AttendanceSummary = AttendanceSummary(
        semesters = semesters,
        overallPercent = overall,
    )
}
