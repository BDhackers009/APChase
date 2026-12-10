package com.bdhackers.aputui.profile

// Sources (verified 2026-12-12 (C2 re-verified 2026-12-12)):
// - https://apu.edu.my/guide-new-apu-students (Night/Off-Day labels + hours)
// - https://apspace.apu.edu.my/4685.4c6ecdc105e4b8d2.js (APSpace hotline modal tel: hrefs, chunk 4685.4c6ecdc105e4b8d2.js)
// Warning: the bundle's dead Ht template numbers (999 / +60 12-345 6789) are excluded placeholders - never ship them.
object EmergencyHotline {
    data class Entry(val label: String, val displayNumber: String, val hours: String)

    val NIGHT = Entry("Night Hotline", "017-238 1300", "(7:00 pm - 7:00 am)")
    val OFF_DAY = Entry("Off-Day Hotline", "017-379 1700", "(Weekends and public holidays, 7:00 am - 7:00 pm)")
    val entries = listOf(NIGHT, OFF_DAY)

    fun telUri(displayNumber: String): String =
        "tel:" + displayNumber.filter { it != ' ' && it != '-' }
}
