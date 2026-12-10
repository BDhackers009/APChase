package com.bdhackers.aputui

import com.bdhackers.aputui.engine.TimetableClass
import com.bdhackers.aputui.schedule.ShuttleOutcome
import com.bdhackers.aputui.schedule.ShuttleScheduleSet
import com.bdhackers.aputui.schedule.ShuttleTrip
import com.bdhackers.aputui.schedule.classEndTimesToday
import com.bdhackers.aputui.schedule.lastClassEndToday
import com.bdhackers.aputui.schedule.parseShuttleSchedule
import com.bdhackers.aputui.schedule.selectNextShuttle
import com.bdhackers.aputui.schedule.shuttleDayType
import com.bdhackers.aputui.schedule.shuttlePickerStops
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShuttleScheduleTest {
    private val today: LocalDate = LocalDate.of(2026, 12, 11)

    // Spec 1: before first departure.
    @Test
    fun beforeFirstDepartureNextIsFirstHomeTrip() {
        val outcome = select(
            ends = listOf(LocalTime.of(9, 0)),
            now = LocalTime.of(8, 0),
            trips = listOf(trip("mon-fri", "10:35", to = LRT)),
        )
        assertEquals(
            ShuttleOutcome.Next(LocalTime.of(10, 35), LRT, LocalTime.of(9, 0), FROM),
            outcome,
        )
    }

    // Spec 2: mid-day skips departed home trips.
    @Test
    fun midDayNextIsFirstTripAtOrAfterLastClassEnd() {
        val outcome = select(
            ends = listOf(LocalTime.of(11, 0), LocalTime.of(13, 0)),
            now = LocalTime.of(10, 0),
            trips = listOf(
                trip("mon-fri", "11:30", to = LRT),
                trip("mon-fri", "14:30", to = LRT),
            ),
        )
        assertEquals(
            ShuttleOutcome.Next(LocalTime.of(14, 30), LRT, LocalTime.of(13, 0), FROM),
            outcome,
        )
    }

    // Spec 3: after last departure.
    @Test
    fun afterLastDepartureIsNoShuttleAfterLast() {
        val outcome = select(
            ends = listOf(LocalTime.of(20, 0)),
            now = LocalTime.of(18, 0),
            trips = listOf(trip("mon-fri", "19:15", to = LRT)),
        )
        assertEquals(
            ShuttleOutcome.NoShuttleAfterLast(LRT, LocalTime.of(20, 0), FROM),
            outcome,
        )
    }

    // Spec 4: exact boundary counts (>= threshold).
    @Test
    fun tripExactlyAtLastClassEndIsOffered() {
        val outcome = select(
            ends = listOf(LocalTime.of(14, 30)),
            now = LocalTime.of(9, 0),
            trips = listOf(trip("mon-fri", "14:30", to = LRT)),
        )
        assertEquals(
            ShuttleOutcome.Next(LocalTime.of(14, 30), LRT, LocalTime.of(14, 30), FROM),
            outcome,
        )
    }

    // Spec 5: now past a candidate that was after last class -> following trip.
    @Test
    fun departedBusAfterLastClassIsNeverOffered() {
        val outcome = select(
            ends = listOf(LocalTime.of(13, 0)),
            now = LocalTime.of(15, 0),
            trips = listOf(
                trip("mon-fri", "14:30", to = LRT),
                trip("mon-fri", "16:30", to = LRT),
            ),
        )
        assertEquals(
            ShuttleOutcome.Next(LocalTime.of(16, 30), LRT, LocalTime.of(13, 0), FROM),
            outcome,
        )
    }

    // Spec 6: all classes finished (now > every end) still answers from full rows.
    @Test
    fun finishedClassesStillProduceNextFromFullRowEnds() {
        val outcome = select(
            ends = listOf(LocalTime.of(15, 0), LocalTime.of(17, 0)),
            now = LocalTime.of(18, 0),
            trips = listOf(
                trip("mon-fri", "17:30", to = LRT),
                trip("mon-fri", "19:30", to = LRT),
            ),
        )
        assertEquals(
            ShuttleOutcome.Next(LocalTime.of(19, 30), LRT, LocalTime.of(17, 0), FROM),
            outcome,
        )
    }

    // Spec 7: inbound peak-window trips present -> never selected for home.
    @Test
    fun inboundPeakWindowTripsNeverSelectedForHome() {
        val outcome = select(
            ends = listOf(LocalTime.of(9, 0)),
            now = LocalTime.of(8, 0),
            trips = listOf(
                trip("mon-fri", "07:30", from = LRT, to = "APU"),
                trip("mon-fri", "07:35", from = LRT, to = "APU"),
                trip("mon-fri", "08:45", from = LRT, to = "APU"),
                trip("mon-fri", "10:35", to = LRT),
            ),
        )
        assertEquals(
            ShuttleOutcome.Next(LocalTime.of(10, 35), LRT, LocalTime.of(9, 0), FROM),
            outcome,
        )
    }

    // Spec 8: friday-only Mosque trips excluded; mon-fri applies on Friday.
    @Test
    fun fridayOnlyMosqueTripsExcludedAndMonFriApplies() {
        val outcome = select(
            ends = listOf(LocalTime.of(12, 0)),
            now = LocalTime.of(11, 0),
            trips = listOf(
                trip("friday only", "12:30", to = "Mosque"),
                trip("mon-fri", "13:30", to = LRT),
            ),
        )
        assertEquals(
            ShuttleOutcome.Next(LocalTime.of(13, 30), LRT, LocalTime.of(12, 0), FROM),
            outcome,
        )
        // Mosque saved directly (never via picker) still cannot match on mon-fri.
        val mosque = select(
            ends = listOf(LocalTime.of(12, 0)),
            now = LocalTime.of(11, 0),
            savedStop = "Mosque",
            trips = listOf(
                trip("friday only", "12:30", to = "Mosque"),
                trip("mon-fri", "13:30", to = LRT),
            ),
        )
        assertEquals(ShuttleOutcome.StopNotServed("Mosque", FROM), mosque)
    }

    // Spec 9: Saturday with classes, no sat service -> NoShuttleAfterLast;
    // Sunday no classes -> Hidden. Day-type mapping pinned too.
    @Test
    fun saturdayWithClassesAndNoServiceIsNoShuttleAfterLast() {
        assertEquals("mon-fri", shuttleDayType(DayOfWeek.MONDAY))
        assertEquals("mon-fri", shuttleDayType(DayOfWeek.FRIDAY))
        assertEquals("sat", shuttleDayType(DayOfWeek.SATURDAY))
        assertEquals("sun", shuttleDayType(DayOfWeek.SUNDAY))

        val outcome = select(
            ends = listOf(LocalTime.of(12, 0)),
            now = LocalTime.of(11, 0),
            dayType = "sat",
            trips = listOf(trip("mon-fri", "13:30", to = LRT)),
        )
        assertEquals(
            ShuttleOutcome.NoShuttleAfterLast(LRT, LocalTime.of(12, 0), FROM),
            outcome,
        )
    }

    @Test
    fun sundayWithNoClassesIsHidden() {
        val outcome = select(
            ends = emptyList(),
            now = LocalTime.of(11, 0),
            dayType = "sun",
            trips = listOf(trip("mon-fri", "13:30", to = LRT)),
        )
        assertEquals(ShuttleOutcome.Hidden, outcome)
    }

    // Spec 10: no-classes / unparseable ends -> Hidden (derivation block below).
    @Test
    fun noEndsIsHiddenEvenWithSavedStopAndTrips() {
        val outcome = select(
            ends = emptyList(),
            now = LocalTime.of(11, 0),
            trips = listOf(trip("mon-fri", "13:30", to = LRT)),
        )
        assertEquals(ShuttleOutcome.Hidden, outcome)
    }

    @Test
    fun noEndsIsHiddenEvenWithoutSavedStop() {
        val outcome = select(
            ends = emptyList(),
            now = LocalTime.of(11, 0),
            savedStop = null,
            trips = listOf(trip("mon-fri", "13:30", to = LRT)),
        )
        assertEquals(ShuttleOutcome.Hidden, outcome)
    }

    // Spec 11: expired window and future set -> Hidden.
    @Test
    fun expiredWindowIsHidden() {
        val outcome = selectNextShuttle(
            ends = listOf(LocalTime.of(12, 0)),
            now = LocalTime.of(11, 0),
            today = today,
            dayType = "mon-fri",
            savedStop = LRT,
            set = ShuttleScheduleSet(
                applicableFrom = LocalDate.of(2026, 1, 1),
                applicableTo = LocalDate.of(2026, 12, 10),
                trips = listOf(trip("mon-fri", "13:30", to = LRT)),
            ),
        )
        assertEquals(ShuttleOutcome.Hidden, outcome)
    }

    @Test
    fun futureSetIsHidden() {
        val outcome = selectNextShuttle(
            ends = listOf(LocalTime.of(12, 0)),
            now = LocalTime.of(11, 0),
            today = today,
            dayType = "mon-fri",
            savedStop = LRT,
            set = ShuttleScheduleSet(
                applicableFrom = LocalDate.of(2026, 12, 12),
                applicableTo = null,
                trips = listOf(trip("mon-fri", "13:30", to = LRT)),
            ),
        )
        assertEquals(ShuttleOutcome.Hidden, outcome)
    }

    @Test
    fun windowBoundaryDatesAreUsable() {
        val set = ShuttleScheduleSet(
            applicableFrom = today,
            applicableTo = today,
            trips = listOf(trip("mon-fri", "13:30", to = LRT)),
        )
        val outcome = selectNextShuttle(
            listOf(LocalTime.of(12, 0)), LocalTime.of(11, 0), today, "mon-fri", LRT, set,
        )
        assertTrue(outcome is ShuttleOutcome.Next)
    }

    // Spec 12: saved stop absent -> StopNotServed; picker excludes Mosque/inbound-only.
    @Test
    fun savedStopAbsentFromWeekdayServiceIsStopNotServed() {
        val outcome = select(
            ends = listOf(LocalTime.of(12, 0)),
            now = LocalTime.of(11, 0),
            savedStop = "Vanished Stop",
            trips = listOf(trip("mon-fri", "13:30", to = LRT)),
        )
        assertEquals(ShuttleOutcome.StopNotServed("Vanished Stop", FROM), outcome)
    }

    @Test
    fun pickerDerivationExcludesMosqueInboundAndDuplicatesAndSorts() {
        val set = setOf(
            listOf(
            trip("mon-fri", "13:30", to = LRT),
            trip("mon-fri", "14:30", to = LRT),
            trip("mon-fri", "12:30", to = "Mosque"),
            trip("friday only", "12:30", to = "Mosque"),
            trip("mon-fri", "07:30", from = "Fortune Park (One South Only)", to = "APU"),
            trip("mon-fri", "08:00", from = LRT, to = "APU"),
            trip("mon-fri", "17:30", to = "Bayu Jalil"),
            ),
        )
        assertEquals(listOf("Bayu Jalil", LRT), shuttlePickerStops(set))
    }

    @Test
    fun noSavedStopIsNoStopChosenWithApplicableFrom() {
        val outcome = select(
            ends = listOf(LocalTime.of(12, 0)),
            now = LocalTime.of(11, 0),
            savedStop = null,
            trips = listOf(trip("mon-fri", "13:30", to = LRT)),
        )
        assertEquals(ShuttleOutcome.NoStopChosen(FROM), outcome)
        val blank = select(
            ends = listOf(LocalTime.of(12, 0)),
            now = LocalTime.of(11, 0),
            savedStop = "  ",
            trips = listOf(trip("mon-fri", "13:30", to = LRT)),
        )
        assertEquals(ShuttleOutcome.NoStopChosen(FROM), blank)
    }

    // Spec 13: date part irrelevance (parser-level; selector sees LocalTime only).
    @Test
    fun parserDiscardsTripDatePart() {
        val parsed = parseShuttleSchedule(
            setJson(
                trips = listOf(
                    tripJson("mon-fri", "2026-12-10T10:35:00+08:00", "APU", LRT),
                    tripJson("mon-fri", "2020-01-01T14:30:00+08:00", "APU", LRT),
                ),
            ),
        )
        assertEquals(
            listOf(LocalTime.of(10, 35), LocalTime.of(14, 30)),
            parsed?.trips?.map { it.time },
        )
    }

    // Spec 14: parser reduces nested objects, ignores extras, skips malformed trips.
    @Test
    fun parserReducesNestedTripsAndIgnoresExtras() {
        val parsed = parseShuttleSchedule(
            setJson(
                trips = listOf(
                    tripJson("mon-fri", "2026-12-10T10:35:00+08:00", "APU", LRT),
                    tripJson("mon-fri", "not-a-time", "APU", LRT),
                    """{"day":"mon-fri","time":"2026-12-10T12:00:00+08:00",""" +
                        """"trip_from":{"name":"APU"},"trip_to":{}}""",
                    """{"day":"","time":"2026-12-10T12:00:00+08:00",""" +
                        """"trip_from":{"name":"APU"},"trip_to":{"name":"Bayu Jalil"}}""",
                    tripJson("sat", "2026-12-10T09:00:00+08:00", "APU", "Bayu Jalil"),
                ),
            ),
        )
        assertEquals(LocalDate.of(2026, 12, 1), parsed?.applicableFrom)
        assertNull(parsed?.applicableTo)
        assertEquals(
            listOf(
                ShuttleTrip("mon-fri", LocalTime.of(10, 35), "APU", LRT),
                ShuttleTrip("sat", LocalTime.of(9, 0), "APU", "Bayu Jalil"),
            ),
            parsed?.trips,
        )
    }

    @Test
    fun parserAppliesApplicableToWhenPresent() {
        val parsed = parseShuttleSchedule(
            setJson(
                from = "2026-11-01T00:00:00",
                to = "2026-12-31T23:59:59",
                trips = listOf(tripJson("mon-fri", "2026-12-10T10:35:00+08:00", "APU", LRT)),
            ),
        )
        assertEquals(LocalDate.of(2026, 11, 1), parsed?.applicableFrom)
        assertEquals(LocalDate.of(2026, 12, 31), parsed?.applicableTo)
    }

    @Test
    fun parserFailuresReturnNull() {
        assertNull(parseShuttleSchedule("{not json"))
        assertNull(parseShuttleSchedule("""{"trips":[]}"""))
        assertNull(
            parseShuttleSchedule(
                setJson(
                    from = "not-a-date",
                    trips = listOf(tripJson("mon-fri", "2026-12-10T10:35:00+08:00", "APU", LRT)),
                ),
            ),
        )
        assertNull(
            parseShuttleSchedule(
                setJson(
                    to = "not-a-date",
                    trips = listOf(tripJson("mon-fri", "2026-12-10T10:35:00+08:00", "APU", LRT)),
                ),
            ),
        )
        // Zero usable trips == failure (hidden path).
        assertNull(
            parseShuttleSchedule(
                setJson(trips = listOf(tripJson("mon-fri", "bad", "APU", LRT))),
            ),
        )
        assertNull(parseShuttleSchedule(setJson(trips = emptyList())))
    }

    // Derivation (spec section 2.2 / trigger-3 boundary): weekday-matched rows only,
    // H:mm and h:mm a shapes, unparseable/inverted rows excluded from the max.
    @Test
    fun derivationTakesMaxEndOfWeekdayMatchedParseableRows() {
        val classes = listOf(
            klass(time = "09:00 - 10:00", weekday = "WED"),
            klass(time = "13:00 - 14:30", weekday = "wed"),
            klass(time = "16:00 - 18:00", weekday = "THU"),
            klass(time = "not a range", weekday = "WED"),
            klass(time = "15:00 - 14:00", weekday = "WED"),
        )
        assertEquals(
            listOf(LocalTime.of(10, 0), LocalTime.of(14, 30)),
            classEndTimesToday(classes, "WED"),
        )
        assertEquals(LocalTime.of(14, 30), lastClassEndToday(classes, "WED"))
    }

    @Test
    fun derivationParsesTwelveHourShape() {
        val classes = listOf(
            klass(time = "9:00 AM - 10:00 AM", weekday = "WED"),
            klass(time = "1:00 PM - 2:30 PM", weekday = "WED"),
        )
        assertEquals(LocalTime.of(14, 30), lastClassEndToday(classes, "WED"))
    }

    @Test
    fun derivationWithNoParseableRowsReturnsEmptyAndNull() {
        val classes = listOf(
            klass(time = "TBA", weekday = "WED"),
            klass(time = "10:00", weekday = "WED"),
            klass(time = "11:00 - 10:00", weekday = "WED"),
            klass(time = "09:00 - 10:00", weekday = "THU"),
        )
        assertEquals(emptyList<LocalTime>(), classEndTimesToday(classes, "WED"))
        assertNull(lastClassEndToday(classes, "WED"))
    }

    private fun select(
        ends: List<LocalTime>,
        now: LocalTime,
        trips: List<ShuttleTrip>,
        dayType: String = "mon-fri",
        savedStop: String? = LRT,
    ): ShuttleOutcome = selectNextShuttle(
        ends = ends,
        now = now,
        today = today,
        dayType = dayType,
        savedStop = savedStop,
        set = setOf(trips),
    )

    private fun setOf(trips: List<ShuttleTrip>): ShuttleScheduleSet =
        ShuttleScheduleSet(applicableFrom = FROM, applicableTo = null, trips = trips)

    private fun trip(
        day: String,
        time: String,
        from: String = "APU",
        to: String,
    ): ShuttleTrip = ShuttleTrip(
        day = day,
        time = LocalTime.parse(time),
        from = from,
        to = to,
    )

    private fun klass(time: String, weekday: String): TimetableClass = TimetableClass(
        date = "Wed, 09-Dec-2026",
        time = time,
        room = "TEST-ROOM",
        loc = "TEST-CAMPUS",
        module = "TEST101",
        lecturer = "Synthetic lecturer",
        weekday = weekday,
    )

    // Mirrors the probed payload shape including ignored keys (bus_assigned, ids, coords).
    private fun tripJson(day: String, time: String, from: String, to: String): String =
        """{"id":1,"schedule_set_id":175,"day":"$day","time":"$time","bus_assigned":"NA",""" +
            """"trip_from":{"id":3,"name":"$from","address":"SYNTHETIC","latitude":3.0,""" +
            """"longitude":101.0,"color":"#000000"},"trip_to":{"id":4,"name":"$to",""" +
            """"address":"SYNTHETIC","latitude":3.1,"longitude":101.1,"color":"#111111"}}"""

    private fun setJson(
        from: String = "2026-12-01T00:00:00",
        to: String? = null,
        trips: List<String>,
    ): String {
        val toJson = if (to == null) "null" else "\"$to\""
        return """{"id":175,"name":"WEF 01 December 2026","active":true,"default":true,""" +
            """"applicable_from":"$from","applicable_to":$toJson,""" +
            """"trips":[${trips.joinToString(",")}]}"""
    }

    @Test
    fun missingApplicableToKeyFailsClosed() {
        val json = setJson(trips = listOf(tripJson("mon-fri", "2026-12-10T17:30:00+08:00", "APU", LRT)))
            .replace("\"applicable_to\":null,", "")
        assertNull(parseShuttleSchedule(json))
    }

    private companion object {
        const val LRT = "LRT - Bukit Jalil"
        val FROM: LocalDate = LocalDate.of(2026, 12, 1)
    }
}
