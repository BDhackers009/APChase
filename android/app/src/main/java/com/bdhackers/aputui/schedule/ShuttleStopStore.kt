package com.bdhackers.aputui.schedule

import android.content.Context

/** Stores only the shuttle stop name the student chose. No credentials or tokens. */
interface ShuttleStopStore {
    fun load(): String?
    fun save(stop: String)
    fun clear()
}

class SharedPreferencesShuttleStopStore(context: Context) : ShuttleStopStore {
    private val preferences = context.applicationContext
        .getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

    override fun load(): String? =
        preferences.getString(KEY, "").orEmpty().trim().takeIf { it.isNotEmpty() }

    override fun save(stop: String) {
        val value = stop.trim()
        if (value.isEmpty()) return
        preferences.edit().putString(KEY, value).apply()
    }

    override fun clear() {
        preferences.edit().remove(KEY).apply()
    }

    private companion object {
        const val PREFERENCES = "apchase_shuttle_stop"
        const val KEY = "stop"
    }
}
