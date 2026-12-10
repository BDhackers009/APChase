package com.bdhackers.aputui.schedule

import com.bdhackers.aputui.auth.HttpTransport
import kotlinx.coroutines.CancellationException

interface ShuttleSource {
    fun cachedSchedule(): ShuttleScheduleSet?

    /** Returns the freshly fetched set, or null on any failure (never cached times as current). */
    suspend fun refreshSchedule(): ShuttleScheduleSet?
}

class ShuttleRepository(
    private val transport: HttpTransport,
) : ShuttleSource {
    @Volatile
    private var cached: ShuttleScheduleSet? = null

    override fun cachedSchedule(): ShuttleScheduleSet? = cached

    override suspend fun refreshSchedule(): ShuttleScheduleSet? {
        val parsed = try {
            parseShuttleSchedule(transport.get(SCHEDULE_URL, emptyMap()))
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Exception) {
            null
        }
        // Replaced wholesale per successful fetch; failures keep the last good set
        // for stop-tap recompute only. Callers must treat null as hidden, never
        // fall back to cachedSchedule() after a failed refresh.
        if (parsed != null) cached = parsed
        return parsed
    }

    companion object {
        const val SCHEDULE_URL = "https://api.apiit.edu.my/transix-v2/schedule/active"
    }
}
