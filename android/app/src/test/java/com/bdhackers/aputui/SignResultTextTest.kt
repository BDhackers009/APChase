package com.bdhackers.aputui

import com.bdhackers.aputui.attendance.AttendanceSummary
import com.bdhackers.aputui.attendance.SemesterSummary
import com.bdhackers.aputui.attendance.SignDetails
import com.bdhackers.aputui.attendance.SignResult
import com.bdhackers.aputui.attendance.SubjectSummary
import com.bdhackers.aputui.attendance.formatSignDetails
import com.bdhackers.aputui.attendance.signErrorMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class SignResultTextTest {
    @Test
    fun classcodePrefersTheSubjectNameFromTheSummary() {
        val details = formatSignDetails(realResult, realSummary)

        assertEquals("Data Structures", details.subject)
        assertEquals("7 Dec 2026", details.date)
        assertEquals("09:00 - 11:00", details.time)
        assertEquals("Lecture", details.classType)
        assertFalse(details.allText().contains("CSSE"))
        assertFalse(details.allText().contains("2026-11-23"))
        assertFalse(details.allText().contains("2026-12-07"))
    }

    @Test
    fun classcodeFallsBackToTheMiddleModuleSegment() {
        val details = formatSignDetails(realResult, AttendanceSummary())

        assertEquals("CT074-3-2-CCP-LAB-37", details.subject)
        assertFalse(details.allText().contains("CSSE"))
        assertFalse(details.allText().contains("___"))
        assertFalse(details.allText().contains("2026-11-23"))
    }

    @Test
    fun classcodeDateSegmentIsUsedWhenTheServiceDateIsMissing() {
        val details = formatSignDetails(realResult.copy(date = null), null)

        assertEquals("23 Nov 2026", details.date)
    }

    @Test
    fun isoDateFromTheServiceWinsOverTheClasscodeSegment() {
        val details = formatSignDetails(
            realResult.copy(date = "2026-12-07T00:00:00+08:00"),
            null,
        )

        assertEquals("7 Dec 2026", details.date)
        assertFalse(details.allText().contains("23 Nov"))
    }

    @Test
    fun anUnexpectedClasscodeNeverLeaksUnderscores() {
        val details = formatSignDetails(
            SignResult(classcode = "MALFORMED"),
            null,
        )

        assertNull(details.subject)
        assertFalse(details.allText().contains("_"))
        assertFalse(details.allText().contains("MALFORMED"))
        assertEquals(SignDetails(), details)
    }

    @Test
    fun missingEverythingProducesAnEmptyDetailSet() {
        assertEquals(SignDetails(), formatSignDetails(null, null))
    }

    @Test
    fun timeIsTwentyFourHourAndSingleSided() {
        val details = formatSignDetails(
            SignResult(startTime = "09:00", endTime = null),
            null,
        )

        assertEquals("09:00", details.time)
    }

    @Test
    fun recordExistAndInvalidOtpBecomeGuidance() {
        assertEquals(
            "Attendance was already marked for this class.",
            signErrorMessage("GraphQL error: Record exist"),
        )
        assertEquals(
            "That code isn't valid. Ask your lecturer for a fresh code.",
            signErrorMessage("GraphQL error: Invalid OTP"),
        )
        assertEquals(SIGN_FALLBACK, signErrorMessage("   "))
        assertEquals(SIGN_FALLBACK, signErrorMessage("Something else failed."))
        assertEquals(SIGN_FALLBACK, signErrorMessage("GraphQL error: boom"))
        assertFalse(signErrorMessage("Something else failed.").contains("Something else"))
    }

    @Test
    fun rateLimitSignalsBecomeActionableCopy() {
        val copy = "Too many sign attempts. Wait for a new code and try again."

        assertEquals(copy, signErrorMessage("GraphQL error: Rate limit exceeded"))
        assertEquals(copy, signErrorMessage("Too many attempts, slow down"))
        assertEquals(copy, signErrorMessage("RATE_LIMIT"))
        assertEquals(copy, signErrorMessage("sign limit reached"))
        assertEquals(copy, signErrorMessage("HTTP 429"))
        // Substrings inside unrelated words are not rate-limit signals.
        assertEquals(SIGN_FALLBACK, signErrorMessage("A separate code has been generated"))
        assertEquals(SIGN_FALLBACK, signErrorMessage("Unlimited attempts remaining"))
        // Specific known outcomes keep their copy ahead of the rate-limit branch.
        assertEquals(
            "Attendance was already marked for this class.",
            signErrorMessage("Record exist - rate limit"),
        )
        assertEquals(
            "That code isn't valid. Ask your lecturer for a fresh code.",
            signErrorMessage("Invalid OTP - too many attempts"),
        )
        // Generic failures stay generic.
        assertEquals(SIGN_FALLBACK, signErrorMessage("Something else failed."))
    }

    @Test
    fun offsetsAreConvertedToApuTimeBeforeFormatting() {
        val details = formatSignDetails(
            SignResult(
                date = "2026-12-06T20:00:00Z",
                startTime = "2026-12-07T01:30:00Z",
                endTime = "2026-12-07T03:30:00Z",
            ),
            null,
        )

        assertEquals("7 Dec 2026", details.date)
        assertEquals("09:30 - 11:30", details.time)
    }
}

private const val SIGN_FALLBACK = "Couldn't sign attendance. Check the code and try again."

private val realResult = SignResult(
    classcode = "CSSE___CT074-3-2-CCP-LAB-37___2026-11-23",
    date = "2026-12-07",
    startTime = "9:00 AM",
    endTime = "11:00 AM",
    classType = "Lecture",
)

private val realSummary = AttendanceSummary(
    semesters = listOf(
        SemesterSummary(
            semester = "1",
            subjects = listOf(
                SubjectSummary(
                    module = "CT074-3-2-CCP-LAB-37",
                    subject = "Data Structures",
                    totalClasses = 10,
                    absent = 1,
                    percent = 90,
                ),
            ),
            percent = 90.0,
        ),
    ),
    overallPercent = 90.0,
)

private fun SignDetails.allText(): String =
    listOfNotNull(subject, date, time, classType).joinToString("|")
