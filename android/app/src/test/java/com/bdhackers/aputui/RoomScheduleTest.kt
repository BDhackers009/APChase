package com.bdhackers.aputui

import com.bdhackers.aputui.engine.CampusClass
import com.bdhackers.aputui.engine.TimetableClass
import com.bdhackers.aputui.schedule.distinctClasses
import com.bdhackers.aputui.schedule.RoomRow
import com.bdhackers.aputui.schedule.isSelectableRoom
import com.bdhackers.aputui.schedule.roomClasses
import com.bdhackers.aputui.schedule.roomRows
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RoomScheduleTest {
    @Test
    fun roomMatchesIgnoreCaseAndWhitespaceAndDeduplicateByStartEndModule() {
        val all = listOf(
            campusClass(room = " test-room ", timeFromIso = "09:00", timeToIso = "10:00"),
            campusClass(room = "TEST-ROOM", timeFromIso = "09:00", timeToIso = "10:00"),
            campusClass(room = "TEST-ROOM-2", timeFromIso = "09:00", timeToIso = "10:00"),
        )

        assertEquals(1, roomClasses(all, "test-room", "MON").size)
    }

    @Test
    fun dayFilterKeepsOnlyTheRequestedWeekday() {
        val all = listOf(
            campusClass(room = "TEST-ROOM", day = "MON"),
            campusClass(room = "TEST-ROOM", day = "TUE", timeFromIso = "11:00", timeToIso = "12:00"),
        )

        assertEquals(listOf("TUE"), roomClasses(all, "TEST-ROOM", "tue").map { it.day })

        val realEngineDay = listOf(campusClass(room = "TEST-ROOM", day = "Mon"))
        assertEquals(1, roomClasses(realEngineDay, "TEST-ROOM", "MON").size)
    }

    @Test
    fun aPositiveGapBecomesAFreeRowBetweenClasses() {
        val all = listOf(
            campusClass(moduleName = null, modid = "TEST101", timeFromIso = "09:00", timeToIso = "10:00"),
            campusClass(moduleName = null, modid = "TEST102", timeFromIso = "11:00", timeToIso = "12:00"),
        )

        val rows = roomRows(all, "TEST-ROOM", "MON")

        assertEquals(
            listOf(
                "free|420-540",
                "class|540-600|Module TEST101",
                "free|600-660",
                "class|660-720|Module TEST102",
                "free|720-1290",
            ),
            rows.map { it.key },
        )
        assertEquals("10:00 - 11:00", rows[2].time)
    }

    @Test
    fun backToBackClassesHaveNoZeroLengthFreeRow() {
        val all = listOf(
            campusClass(timeFromIso = "10:00", timeToIso = "11:00"),
            campusClass(timeFromIso = "11:00", timeToIso = "12:00"),
        )

        val rows = roomRows(all, "TEST-ROOM", "MON")

        assertTrue(rows.filterIsInstance<RoomRow.Free>().none { it.startMinute == it.endMinute })
        assertTrue(rows.filterIsInstance<RoomRow.Free>().none { it.time == "11:00 - 11:00" })
    }

    @Test
    fun overlappingClassesAdvanceTheCursorWithMaxOfAndInventNothing() {
        val all = listOf(
            campusClass(timeFromIso = "09:00", timeToIso = "11:00"),
            campusClass(timeFromIso = "10:00", timeToIso = "12:00"),
        )

        val free = roomRows(all, "TEST-ROOM", "MON").filterIsInstance<RoomRow.Free>()

        assertEquals(2, free.size)
        assertEquals(720, free.last().startMinute)
        assertEquals("12:00 - 21:30", free.last().time)
    }

    @Test
    fun isoTimesWinOverTheTwelveHourText() {
        val all = listOf(
            campusClass(
                timeFrom = "9:00 AM",
                timeTo = "10:00 AM",
                timeFromIso = "2026-11-30T13:00:00+08:00",
                timeToIso = "2026-11-30T14:00:00+08:00",
            ),
        )

        val klass = roomRows(all, "TEST-ROOM", "MON").filterIsInstance<RoomRow.Class>().single()

        assertEquals("13:00 - 14:00", klass.time)
    }

    @Test
    fun twelveHourTextIsUsedWhenIsoTimesAreMissing() {
        val all = listOf(
            campusClass(
                timeFrom = "1:30 PM",
                timeTo = "2:00 PM",
                timeFromIso = null,
                timeToIso = null,
            ),
        )

        val klass = roomRows(all, "TEST-ROOM", "MON").filterIsInstance<RoomRow.Class>().single()

        assertEquals("13:30 - 14:00", klass.time)
    }

    @Test
    fun timesOutsideTheDayAreClamped() {
        val early = roomRows(
            listOf(campusClass(timeFromIso = "06:00", timeToIso = "07:30")),
            "TEST-ROOM",
            "MON",
        )
        assertEquals(420, early.first().startMinute)
        assertTrue(early.first().time.startsWith("07:00"))

        val late = roomRows(
            listOf(campusClass(timeFromIso = "21:00", timeToIso = "22:30")),
            "TEST-ROOM",
            "MON",
        )
        assertEquals(1290, late.last().endMinute)
        assertTrue(late.filterIsInstance<RoomRow.Free>().none { it.startMinute == 1290 })
    }

    @Test
    fun unparseableTimesLeaveTheClassOut() {
        val all = listOf(
            campusClass(timeFrom = null, timeTo = null, timeFromIso = " ", timeToIso = ""),
        )

        assertEquals(emptyList<RoomRow>(), roomRows(all, "TEST-ROOM", "MON"))
    }

    @Test
    fun unusableRoomsAreNotSelectable() {
        listOf(null, "", "   ", "TBA", " tba ", "ONLINE", "Onl-Live", "VIRTUAL")
            .forEach { assertFalse(isSelectableRoom(it)) }

        assertTrue(isSelectableRoom("MAC-LAB-1"))
    }

    @Test
    fun moduleNameIsPreferredAndFallsBackToTheModuleCode() {
        val named = roomRows(
            listOf(campusClass(moduleName = "Mathematics", modid = "TEST101")),
            "TEST-ROOM",
            "MON",
        ).filterIsInstance<RoomRow.Class>().single()
        assertEquals("Mathematics", named.module)

        val coded = roomRows(
            listOf(campusClass(moduleName = null, modid = "TEST101")),
            "TEST-ROOM",
            "MON",
        ).filterIsInstance<RoomRow.Class>().single()
        assertEquals("Module TEST101", coded.module)
    }

    @Test
    fun dedupeHappensAfterClampingSoRawVariantsCannotDuplicateKeys() {
        val all = listOf(
            campusClass(timeFromIso = "06:00", timeToIso = "08:00"),
            campusClass(timeFromIso = "06:30", timeToIso = "08:00"),
        )

        val rows = roomRows(all, "TEST-ROOM", "MON")
        val classes = rows.filterIsInstance<RoomRow.Class>()

        assertEquals(1, classes.size)
        assertEquals(1, classes.map { it.key }.distinct().size)
        assertEquals(1, rows.count { it.key.startsWith("class|") })
    }

    @Test
    fun sameClassForDifferentIntakesMergesIntoOneRow() {
        val all = listOf(
            campusClass(intake = "INTAKE-A", lecturer = "Lecturer A"),
            campusClass(intake = "INTAKE-B", lecturer = "Lecturer A"),
            campusClass(intake = "INTAKE-C", lecturer = "Lecturer A"),
        )

        val classes = roomRows(all, "TEST-ROOM", "MON").filterIsInstance<RoomRow.Class>()

        assertEquals(1, classes.size)
        assertEquals(listOf("INTAKE-A", "INTAKE-B", "INTAKE-C"), classes.single().intakes)
        assertEquals(listOf("Lecturer A"), classes.single().lecturers)
        assertEquals(1, classes.map { it.key }.distinct().size)
    }

    @Test
    fun distinctClassesCollapsesExactDuplicatesButKeepsDifferentDays() {
        val base = TimetableClass(
            date = "2026-12-07",
            time = "09:00 - 10:00",
            room = "TEST-ROOM",
            loc = "TEST-CAMPUS",
            module = "TEST101",
            lecturer = "Lecturer A",
            weekday = "Mon",
        )
        val sameDifferentCase = base.copy(module = " test101 ", weekday = "MON")
        val otherDay = base.copy(date = "2026-12-09", weekday = "Wed")

        assertEquals(listOf(base, otherDay), listOf(base, sameDifferentCase, otherDay).distinctClasses())
    }

    @Test
    fun everyClassRowCarriesItsIntake() {
        val all = listOf(campusClass(intake = "INTAKE-TEST"))

        val klass = roomRows(all, "TEST-ROOM", "MON").filterIsInstance<RoomRow.Class>().single()

        assertEquals(listOf("INTAKE-TEST"), klass.intakes)
    }
}

private fun campusClass(
    room: String? = "TEST-ROOM",
    day: String? = "MON",
    moduleName: String? = null,
    modid: String? = "TEST101",
    intake: String? = "INTAKE-TEST",
    lecturer: String? = "Synthetic lecturer",
    timeFrom: String? = null,
    timeTo: String? = null,
    timeFromIso: String? = "09:00",
    timeToIso: String? = "10:00",
    location: String? = "TEST-CAMPUS",
): CampusClass = CampusClass(
    intake = intake,
    modid = modid,
    moduleName = moduleName,
    day = day,
    location = location,
    room = room,
    lecturer = lecturer,
    timeFrom = timeFrom,
    timeTo = timeTo,
    timeFromIso = timeFromIso,
    timeToIso = timeToIso,
)
