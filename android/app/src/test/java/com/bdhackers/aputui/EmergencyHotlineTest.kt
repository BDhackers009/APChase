package com.bdhackers.aputui

import com.bdhackers.aputui.profile.EmergencyHotline
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class EmergencyHotlineTest {
    @Test
    fun constantsArePinnedVerbatimAndInOrder() {
        assertEquals(
            EmergencyHotline.Entry("Night Hotline", "017-238 1300", "(7:00 pm - 7:00 am)"),
            EmergencyHotline.NIGHT,
        )
        assertEquals(
            EmergencyHotline.Entry(
                "Off-Day Hotline",
                "017-379 1700",
                "(Weekends and public holidays, 7:00 am - 7:00 pm)",
            ),
            EmergencyHotline.OFF_DAY,
        )
        assertEquals(listOf(EmergencyHotline.NIGHT, EmergencyHotline.OFF_DAY), EmergencyHotline.entries)
        assertEquals(2, EmergencyHotline.entries.size)
    }

    @Test
    fun telUriStripsSpacesAndDashesOnly() {
        assertEquals("tel:0172381300", EmergencyHotline.telUri("017-238 1300"))
        assertEquals("tel:0173791700", EmergencyHotline.telUri("017-379 1700"))
        assertEquals("tel:+60172381300", EmergencyHotline.telUri("+60 17-238 1300"))
        assertEquals("tel:0172381300", EmergencyHotline.telUri("0172381300"))
    }

    @Test
    fun entriesExcludeDeadTemplateAndOtherNumbers() {
        assertEquals(2, EmergencyHotline.entries.size)
        EmergencyHotline.entries.forEach { entry ->
            val text = entry.label + entry.displayNumber + entry.hours
            assertFalse(text, text.contains("999"))
            assertFalse(text, text.contains("112"))
            assertFalse(text, text.contains("89961000"))
            assertFalse(text, text.contains("12-345"))
            assertFalse(text, text.contains("123456789"))
        }
        assertEquals(
            listOf("017-238 1300", "017-379 1700"),
            EmergencyHotline.entries.map { it.displayNumber },
        )
    }
}
