package com.bdhackers.aputui

import com.bdhackers.aputui.banner.BreakBanner
import com.bdhackers.aputui.banner.BreakSignals
import com.bdhackers.aputui.banner.NO_CLASSES_TODAY
import com.bdhackers.aputui.banner.NO_CLASSES_TODAY_DETAIL
import com.bdhackers.aputui.banner.NO_CLASSES_WEEK
import com.bdhackers.aputui.banner.NO_CLASSES_WEEK_DETAIL
import com.bdhackers.aputui.banner.todayBreakBanner
import com.bdhackers.aputui.banner.timetableBreakBanner
import java.time.OffsetDateTime
import org.junit.Assert.assertEquals
import org.junit.Test

class BreakBannerTest {
    private val wednesday = OffsetDateTime.parse("2026-11-25T10:00:00+08:00")
    private val saturday = OffsetDateTime.parse("2026-11-28T10:00:00+08:00")
    private val loaded = BreakSignals(
        loading = false,
        dataStale = false,
        offline = false,
        error = null,
        dataLoaded = true,
    )
    private val currentWeek = "2026-11-23"

    @Test
    fun aLoadedEmptyWeekdayShowsTheTodayForm() {
        assertEquals(
            BreakBanner.Today,
            todayBreakBanner(wednesday, loaded, hasClassesToday = false),
        )
    }

    @Test
    fun aWeekdayWithScheduledClassesShowsNothing() {
        assertEquals(
            BreakBanner.None,
            todayBreakBanner(wednesday, loaded, hasClassesToday = true),
        )
    }

    @Test
    fun weekendsNeverShowEitherForm() {
        assertEquals(
            BreakBanner.None,
            todayBreakBanner(saturday, loaded, hasClassesToday = false),
        )
        assertEquals(
            BreakBanner.None,
            timetableBreakBanner(saturday, loaded, currentWeek, currentWeek, emptyList()),
        )
    }

    @Test
    fun loadingStaleOfflineErrorOrUnloadedSuppressTheNotice() {
        listOf(
            loaded.copy(loading = true),
            loaded.copy(dataStale = true),
            loaded.copy(offline = true),
            loaded.copy(error = "Couldn't refresh."),
            loaded.copy(dataLoaded = false),
        ).forEach {
            assertEquals(
                BreakBanner.None,
                todayBreakBanner(wednesday, it, hasClassesToday = false),
            )
            assertEquals(
                BreakBanner.None,
                timetableBreakBanner(wednesday, it, currentWeek, currentWeek, emptyList()),
            )
        }
    }

    @Test
    fun theCurrentWeekWithNoTeachingDayClassesShowsTheWeekForm() {
        assertEquals(
            BreakBanner.Week,
            timetableBreakBanner(wednesday, loaded, currentWeek, currentWeek, emptyList()),
        )
    }

    @Test
    fun aCurrentWeekDayWithoutClassesShowsTheTodayForm() {
        assertEquals(
            BreakBanner.Today,
            timetableBreakBanner(
                wednesday,
                loaded,
                currentWeek,
                currentWeek,
                listOf("TUE", "THU"),
            ),
        )
    }

    @Test
    fun aWeekWithOnlyWeekendClassesCountsAsAnEmptyTeachingWeek() {
        assertEquals(
            BreakBanner.Week,
            timetableBreakBanner(
                wednesday,
                loaded,
                currentWeek,
                currentWeek,
                listOf("SAT"),
            ),
        )
    }

    @Test
    fun aWeekThatIncludesTodayShowsNothing() {
        assertEquals(
            BreakBanner.None,
            timetableBreakBanner(
                wednesday,
                loaded,
                currentWeek,
                currentWeek,
                listOf("WED"),
            ),
        )
    }

    @Test
    fun aNonCurrentWeekShowsNothingEvenWhenEmpty() {
        assertEquals(
            BreakBanner.None,
            timetableBreakBanner(wednesday, loaded, "2026-11-30", currentWeek, emptyList()),
        )
    }

    @Test
    fun aBlankCurrentWeekSuppressesTheTimetableForm() {
        assertEquals(
            BreakBanner.None,
            timetableBreakBanner(wednesday, loaded, "", "", emptyList()),
        )
    }

    @Test
    fun theCopyNamesTheDayAndTheWeekWithoutNamingAHoliday() {
        assertEquals("No classes scheduled today.", NO_CLASSES_TODAY)
        assertEquals(
            "If you expected a class today, check with your lecturer.",
            NO_CLASSES_TODAY_DETAIL,
        )
        assertEquals("No classes scheduled this week.", NO_CLASSES_WEEK)
        assertEquals(
            "If you expected a class this week, check with your lecturer.",
            NO_CLASSES_WEEK_DETAIL,
        )
    }
}
