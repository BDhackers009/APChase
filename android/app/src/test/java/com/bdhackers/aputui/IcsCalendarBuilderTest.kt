package com.bdhackers.aputui

import com.bdhackers.aputui.engine.TimetableClass
import com.bdhackers.aputui.schedule.IcsCalendarBuilder
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IcsCalendarBuilderTest {
    private val weekMonday: LocalDate = LocalDate.of(2026, 11, 30)
    private val stamp: Instant = Instant.parse("2026-12-07T00:00:00Z")

    private fun klass(
        date: String = "Mon, 30-Nov-2026",
        time: String = "09:00 - 10:00",
        room: String = "TEST-ROOM",
        loc: String = "TEST-CAMPUS",
        module: String = "TEST101",
        lecturer: String = "Synthetic lecturer",
        weekday: String = "MON",
    ) = TimetableClass(date, time, room, loc, module, lecturer, weekday)

    private val icsMonday = klass()
    private val icsWednesday = klass(
        date = "Wed, 2-Dec-2026",
        time = "11:00 - 12:00",
        room = "TEST-ROOM-2",
        module = "TEST102",
        lecturer = "Another lecturer",
        weekday = "WED",
    )

    // Independent reimplementation of the spec §5.4 UID formula, used to
    // build golden expectations without hard-coding a precomputed hash.
    private fun expectedUid(klass: TimetableClass): String {
        val key = listOf(klass.date, klass.time, klass.module, klass.room, klass.loc, klass.lecturer, klass.weekday)
            .joinToString("|") { it.trim().lowercase(java.util.Locale.ENGLISH) }
        val hex = MessageDigest.getInstance("SHA-256")
            .digest(key.toByteArray(Charsets.UTF_8))
            .joinToString("") { byte -> "%02x".format(byte.toInt() and 0xFF) }
        return "${hex.substring(0, 32)}@apchase"
    }

    private fun veventCount(text: String): Int = text.split("BEGIN:VEVENT").size - 1

    private fun uidLines(text: String): List<String> =
        text.split("\r\n").filter { it.startsWith("UID:") }

    @Test
    fun goldenFileMatchesExpectedWeekText() {
        val export = IcsCalendarBuilder.build(listOf(icsWednesday, icsMonday), weekMonday, stamp)
        val expected = listOf(
            "BEGIN:VCALENDAR",
            "VERSION:2.0",
            "PRODID:-//APChase//Timetable//EN",
            "CALSCALE:GREGORIAN",
            "BEGIN:VEVENT",
            "UID:${expectedUid(icsMonday)}",
            "DTSTAMP:20261207T000000Z",
            "DTSTART:20261130T010000Z",
            "DTEND:20261130T020000Z",
            "SUMMARY:TEST101",
            "LOCATION:TEST-CAMPUS\\, Room TEST-ROOM",
            "DESCRIPTION:Lecturer Synthetic lecturer",
            "END:VEVENT",
            "BEGIN:VEVENT",
            "UID:${expectedUid(icsWednesday)}",
            "DTSTAMP:20261207T000000Z",
            "DTSTART:20261202T030000Z",
            "DTEND:20261202T040000Z",
            "SUMMARY:TEST102",
            "LOCATION:TEST-CAMPUS\\, Room TEST-ROOM-2",
            "DESCRIPTION:Lecturer Another lecturer",
            "END:VEVENT",
            "END:VCALENDAR",
        ).joinToString("\r\n") + "\r\n"

        assertEquals(expected, export.text)
        assertEquals(2, export.exportedCount)
        assertEquals(0, export.skippedCount)
    }

    @Test
    fun escapingCoversCommaSemicolonBackslashNewlineAndDropsControls() {
        val tricky = klass(module = "A,B;C\\D\nE\u0001F")
        val text = IcsCalendarBuilder.build(listOf(tricky), weekMonday, stamp).text
        assertNotNull(text)
        assertTrue(text!!.contains("SUMMARY:A\\,B\\;C\\\\D\\nEF"))
        assertFalse(text.contains("\u0001"))
        // No bare LF anywhere: every newline is part of a CRLF pair.
        assertFalse(text.replace("\r\n", "").contains("\n"))
    }

    @Test
    fun foldingNeverExceeds75OctetsAndNeverSplitsUtf8() {
        val longLecturer = "José — 李雷 ".repeat(12)
        val row = klass(module = "TEST101", lecturer = longLecturer.trim())
        val text = IcsCalendarBuilder.build(listOf(row), weekMonday, stamp).text!!
        val physical = text.split("\r\n")
        physical.forEach { line ->
            assertTrue(
                "line exceeds 75 octets: $line",
                line.toByteArray(Charsets.UTF_8).size <= 75,
            )
        }
        assertTrue(physical.any { it.startsWith(" ") })
        // Re-unfolding restores the logical DESCRIPTION line intact.
        val unfolded = text.replace("\r\n ", "")
        assertTrue(unfolded.contains("DESCRIPTION:Lecturer ${longLecturer.trim()}"))
    }

    @Test
    fun utcConversionRollsBackAcrossDayAndMonthBoundaries() {
        val row = klass(date = "Tue, 1-Dec-2026", time = "00:30 - 01:30", weekday = "TUE")
        val text = IcsCalendarBuilder.build(listOf(row), weekMonday, stamp).text!!
        assertTrue(text.contains("DTSTART:20261130T163000Z"))
        assertTrue(text.contains("DTEND:20261130T173000Z"))
    }

    @Test
    fun dateFallsBackToWeekdayOffsetAndBadDateIsSkipped() {
        val byWeekday = klass(date = "", weekday = "WED")
        val text = IcsCalendarBuilder.build(listOf(byWeekday), weekMonday, stamp).text!!
        assertTrue(text.contains("DTSTART:20261202T010000Z"))

        val bad = klass(date = "not-a-date", weekday = "FUNDAY")
        val partition = IcsCalendarBuilder.partition(listOf(byWeekday, bad), weekMonday)
        assertEquals(listOf(byWeekday), partition.exportable)
        assertEquals(1, partition.skippedCount)

        // Duplicates collapse before parsing, so they are not "skipped".
        val mixed = IcsCalendarBuilder.partition(
            listOf(byWeekday, bad, byWeekday.copy(module = " test101 ")),
            weekMonday,
        )
        assertEquals(1, mixed.exportable.size)
        assertEquals(1, mixed.skippedCount)
    }

    @Test
    fun timeShapesParseAndBadRangesAreSkipped() {
        val shapes = listOf(
            "9:00 - 10:00" to "DTSTART:20261130T010000Z",
            "09:00 - 10:00" to "DTSTART:20261130T010000Z",
            "9:00 AM - 10:00 AM" to "DTSTART:20261130T010000Z",
            "12:00 PM - 1:00 PM" to "DTSTART:20261130T040000Z",
        )
        shapes.forEach { (time, expectedStart) ->
            val text = IcsCalendarBuilder.build(listOf(klass(time = time)), weekMonday, stamp).text
            assertNotNull("time shape should parse: $time", text)
            assertTrue(text!!.contains(expectedStart))
        }

        listOf("10:00 - 09:00", "09:00 - 09:00", "09:00", "TBA").forEach { time ->
            val partition = IcsCalendarBuilder.partition(listOf(klass(time = time)), weekMonday)
            assertEquals("time should skip: $time", 0, partition.exportable.size)
            assertEquals(1, partition.skippedCount)
        }
    }

    @Test
    fun duplicateRowsCollapseButDifferentRoomStaysSeparate() {
        val variant = icsMonday.copy(module = " test101 ", room = "test-room", loc = "TEST-CAMPUS ")
        val collapsed = IcsCalendarBuilder.build(listOf(icsMonday, variant), weekMonday, stamp).text!!
        assertEquals(1, veventCount(collapsed))

        val otherRoom = icsMonday.copy(room = "TEST-ROOM-9", lecturer = "Another lecturer")
        val separate = IcsCalendarBuilder.build(listOf(icsMonday, otherRoom), weekMonday, stamp).text!!
        assertEquals(2, veventCount(separate))
        val uids = uidLines(separate)
        assertEquals(2, uids.size)
        assertTrue(uids[0] != uids[1])
    }

    @Test
    fun uidIsStableAndChangesWithKeyFields() {
        val first = IcsCalendarBuilder.build(listOf(icsMonday), weekMonday, stamp).text!!
        val second = IcsCalendarBuilder.build(listOf(icsMonday), weekMonday, stamp).text!!
        assertEquals(uidLines(first), uidLines(second))
        assertTrue(uidLines(first).single().matches(Regex("UID:[0-9a-f]{32}@apchase")))
        assertTrue(uidLines(first).single().length <= 75)

        val changed = IcsCalendarBuilder.build(
            listOf(icsMonday.copy(lecturer = "Someone else")),
            weekMonday,
            stamp,
        ).text!!
        assertTrue(uidLines(first).single() != uidLines(changed).single())
    }

    @Test
    fun eventsAreSortedChronologically() {
        val mondayAfternoon = klass(time = "14:00 - 15:00", module = "TEST103", room = "TEST-ROOM-3")
        val text = IcsCalendarBuilder.build(
            listOf(icsWednesday, mondayAfternoon, icsMonday),
            weekMonday,
            stamp,
        ).text!!
        val starts = text.split("\r\n").filter { it.startsWith("DTSTART:") }
        assertEquals(
            listOf(
                "DTSTART:20261130T010000Z",
                "DTSTART:20261130T060000Z",
                "DTSTART:20261202T030000Z",
            ),
            starts,
        )
    }

    @Test
    fun tiedEventsAreDeterministicRegardlessOfInputOrder() {
        val first = klass(module = "TEST-TIE", room = "TEST-ROOM-9", lecturer = "TEST-LECTURER-A")
        val second = klass(module = "TEST-TIE", room = "TEST-ROOM-9", lecturer = "TEST-LECTURER-B")
        val forward = IcsCalendarBuilder.build(listOf(first, second), weekMonday, stamp).text
        val reversed = IcsCalendarBuilder.build(listOf(second, first), weekMonday, stamp).text
        assertEquals(forward, reversed)
    }

    @Test
    fun emptyAndAllUnparseableReturnNoText() {
        val empty = IcsCalendarBuilder.build(emptyList(), weekMonday, stamp)
        assertNull(empty.text)
        assertEquals(0, empty.exportedCount)
        assertEquals(0, empty.skippedCount)

        val bad = IcsCalendarBuilder.build(
            listOf(klass(date = "not-a-date", weekday = "XXX", time = "TBA")),
            weekMonday,
            stamp,
        )
        assertNull(bad.text)
        assertEquals(0, bad.exportedCount)
        assertEquals(1, bad.skippedCount)
    }

    @Test
    fun fileNamesUseWeekAndDayFormsWithoutIsoDates() {
        val monday7Dec = LocalDate.of(2026, 12, 7)
        assertEquals(
            "apu-timetable-week-of-7-dec-2026.ics",
            IcsCalendarBuilder.weekFileName(monday7Dec),
        )
        assertEquals(
            "apu-timetable-9-dec-2026.ics",
            IcsCalendarBuilder.dayFileName(LocalDate.of(2026, 12, 9)),
        )
        assertEquals(
            "apu-timetable-week-of-7-dec-2026.ics",
            IcsCalendarBuilder.exportFileName(monday7Dec, null),
        )
        assertEquals(
            "apu-timetable-9-dec-2026.ics",
            IcsCalendarBuilder.exportFileName(monday7Dec, "WED"),
        )
        assertEquals(
            "apu-timetable-week-of-7-dec-2026.ics",
            IcsCalendarBuilder.exportFileName(monday7Dec, "bogus"),
        )
        listOf(
            IcsCalendarBuilder.weekFileName(monday7Dec),
            IcsCalendarBuilder.dayFileName(LocalDate.of(2026, 12, 9)),
        ).forEach { name ->
            assertFalse(name.contains(" "))
            assertFalse(name.contains("2026-12"))
        }
    }

    @Test
    fun builderOutputContainsNoIdentityStringsBeyondItsInputs() {
        // The builder signature (classes, weekMonday, now) cannot receive
        // TP/intake/group values; this locks that in as a regression test.
        val text = IcsCalendarBuilder.build(listOf(icsMonday, icsWednesday), weekMonday, stamp).text!!
        listOf("TP-TEST-NUMBER", "INTAKE-TEST", "GROUP-TEST").forEach { sentinel ->
            assertFalse(text.contains(sentinel))
        }
    }

    @Test
    fun blankModuleRoomAndLecturerOmitOptionalProperties() {
        val bare = klass(room = "", loc = "", module = "", lecturer = "")
        val text = IcsCalendarBuilder.build(listOf(bare), weekMonday, stamp).text!!
        assertTrue(text.contains("SUMMARY:Untitled class"))
        assertFalse(text.split("\r\n").any { it.startsWith("LOCATION:") })
        assertFalse(text.split("\r\n").any { it.startsWith("DESCRIPTION:") })
    }

    @Test
    fun locationDeduplicatesRoomWhenLocAlreadyNamesIt() {
        val row = klass(loc = "Room TEST-ROOM")
        val text = IcsCalendarBuilder.build(listOf(row), weekMonday, stamp).text!!
        assertTrue(text.contains("LOCATION:Room TEST-ROOM\r\n"))
    }
}
