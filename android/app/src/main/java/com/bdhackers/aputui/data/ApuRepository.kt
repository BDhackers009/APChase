package com.bdhackers.aputui.data

import com.bdhackers.aputui.engine.CampusSnapshot
import com.bdhackers.aputui.engine.ClassEvent
import com.bdhackers.aputui.engine.DailySnapshot
import com.bdhackers.aputui.engine.EngineConfig
import com.bdhackers.aputui.engine.Exam
import com.bdhackers.aputui.engine.ExamSnapshot
import com.bdhackers.aputui.engine.Freshness
import com.bdhackers.aputui.engine.Profile
import com.bdhackers.aputui.engine.RoomAvailability
import com.bdhackers.aputui.engine.TimetableClass
import com.bdhackers.aputui.engine.TimetableSnapshot

interface ApuRepository {
    suspend fun loadConfig(): EngineConfig
    suspend fun saveConfig(config: EngineConfig)
    suspend fun syncProfile(tp: String): Profile
    suspend fun cachedTimetable(intake: String, group: String, week: String): TimetableSnapshot?
    suspend fun refreshTimetable(intake: String, group: String, week: String): TimetableSnapshot
    suspend fun cachedExams(intake: String): ExamSnapshot?
    suspend fun refreshExams(intake: String): ExamSnapshot
    suspend fun campusSchedule(forceRefresh: Boolean): CampusSnapshot
    suspend fun roomAvailabilities(
        day: String,
        nowMinute: UInt,
        block: String,
        duration: String,
        query: String,
    ): List<RoomAvailability>
    suspend fun dailySnapshot(
        classes: List<TimetableClass>,
        exams: List<Exam>,
        week: String,
        now: String,
        freshness: Freshness,
    ): DailySnapshot
    suspend fun nextClass(now: String): ClassEvent?
    fun close()
}
