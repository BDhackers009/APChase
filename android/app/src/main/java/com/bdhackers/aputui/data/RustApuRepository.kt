package com.bdhackers.aputui.data

import android.content.Context
import com.bdhackers.aputui.BuildConfig
import com.bdhackers.aputui.engine.ApuEngine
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
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal interface EngineOperations {
    fun loadConfig(): EngineConfig
    fun saveConfig(config: EngineConfig)
    fun syncProfile(tp: String): Profile
    fun cachedTimetable(intake: String, group: String, week: String): TimetableSnapshot?
    fun refreshTimetable(intake: String, group: String, week: String): TimetableSnapshot
    fun cachedExams(intake: String): ExamSnapshot?
    fun refreshExams(intake: String): ExamSnapshot
    fun campusSchedule(forceRefresh: Boolean): CampusSnapshot
    fun roomAvailabilities(
        day: String,
        nowMinute: UInt,
        block: String,
        duration: String,
        query: String,
    ): List<RoomAvailability>
    fun dailySnapshot(
        classes: List<TimetableClass>,
        exams: List<Exam>,
        week: String,
        now: String,
        freshness: Freshness,
    ): DailySnapshot
    fun nextClass(now: String): ClassEvent?
    fun shutdown()
    fun close()
}

private class ApuEngineOperations(private val engine: ApuEngine) : EngineOperations {
    override fun loadConfig(): EngineConfig = engine.loadConfig()
    override fun saveConfig(config: EngineConfig) = engine.saveConfig(config)
    override fun syncProfile(tp: String): Profile = engine.syncProfile(tp)
    override fun cachedTimetable(intake: String, group: String, week: String): TimetableSnapshot? =
        engine.cachedTimetable(intake, group, week)
    override fun refreshTimetable(intake: String, group: String, week: String): TimetableSnapshot =
        engine.refreshTimetable(intake, group, week)
    override fun cachedExams(intake: String): ExamSnapshot? = engine.cachedExams(intake)
    override fun refreshExams(intake: String): ExamSnapshot = engine.refreshExams(intake)
    override fun campusSchedule(forceRefresh: Boolean): CampusSnapshot =
        engine.campusSchedule(forceRefresh)
    override fun roomAvailabilities(
        day: String,
        nowMinute: UInt,
        block: String,
        duration: String,
        query: String,
    ): List<RoomAvailability> =
        engine.roomAvailabilities(day, nowMinute, block, duration, query)
    override fun dailySnapshot(
        classes: List<TimetableClass>,
        exams: List<Exam>,
        week: String,
        now: String,
        freshness: Freshness,
    ): DailySnapshot = engine.dailySnapshot(classes, exams, week, now, freshness)
    override fun nextClass(now: String): ClassEvent? = engine.nextClass(now)
    override fun shutdown() = engine.shutdown()
    override fun close() = engine.close()
}

class RustApuRepository internal constructor(
    private val engineFactory: () -> EngineOperations,
    private val engineDispatcher: CoroutineDispatcher,
) : ApuRepository {
    constructor(engine: ApuEngine) : this(
        engineFactory = { ApuEngineOperations(engine) },
        engineDispatcher = Dispatchers.IO.limitedParallelism(2),
    )

    private val lifecycleMutex = Mutex()
    private var engine: EngineOperations? = null
    private val closed = AtomicBoolean(false)

    override suspend fun loadConfig(): EngineConfig = engineCall { it.loadConfig() }

    override suspend fun saveConfig(config: EngineConfig) {
        engineCall { it.saveConfig(config) }
    }

    override suspend fun syncProfile(tp: String): Profile = engineCall { it.syncProfile(tp) }

    override suspend fun cachedTimetable(intake: String, group: String, week: String): TimetableSnapshot? =
        engineCall { it.cachedTimetable(intake, group, week) }

    override suspend fun refreshTimetable(intake: String, group: String, week: String): TimetableSnapshot =
        engineCall { it.refreshTimetable(intake, group, week) }

    override suspend fun cachedExams(intake: String): ExamSnapshot? = engineCall { it.cachedExams(intake) }

    override suspend fun refreshExams(intake: String): ExamSnapshot = engineCall { it.refreshExams(intake) }

    override suspend fun campusSchedule(forceRefresh: Boolean): CampusSnapshot =
        engineCall { it.campusSchedule(forceRefresh) }

    override suspend fun roomAvailabilities(
        day: String,
        nowMinute: UInt,
        block: String,
        duration: String,
        query: String,
    ): List<RoomAvailability> = engineCall {
        it.roomAvailabilities(day, nowMinute, block, duration, query)
    }

    override suspend fun dailySnapshot(
        classes: List<TimetableClass>,
        exams: List<Exam>,
        week: String,
        now: String,
        freshness: Freshness,
    ): DailySnapshot = engineCall { it.dailySnapshot(classes, exams, week, now, freshness) }

    override suspend fun nextClass(now: String): ClassEvent? = engineCall { it.nextClass(now) }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        runBlocking {
            withContext(engineDispatcher) {
                val currentEngine = lifecycleMutex.withLock { engine }
                if (currentEngine != null) {
                    runCatching { currentEngine.shutdown() }
                    currentEngine.close()
                }
            }
        }
    }

    private suspend fun <T> engineCall(block: (EngineOperations) -> T): T {
        check(!closed.get()) { "repository is closed" }
        return withContext(engineDispatcher) {
            check(!closed.get()) { "repository is closed" }
            lifecycleMutex.withLock {
                check(!closed.get()) { "repository is closed" }
                val currentEngine = engine ?: engineFactory().also { engine = it }
                block(currentEngine)
            }
        }
    }

    companion object {
        // Debug-only snapshot enable: the base URL exists only as the debug
        // build's BuildConfig.SNAPSHOT_BASE_URL (empty in release, so the
        // release APK contains no snapshot URL at all), and stock script
        // builds compile the native snapshot-read feature OUT, so the
        // native side ignores it entirely. Two independent layers keep
        // release/stock builds OFF.

        fun create(context: Context): RustApuRepository {
            val appContext = context.applicationContext
            return create(
                configDir = File(appContext.noBackupFilesDir, "apu-tui"),
                cacheDir = File(appContext.cacheDir, "apu-tui"),
                engineFactory = { configPath, cachePath ->
                    // Debug-only enable (BuildConfig.DEBUG gate): debug builds
                    // pass the snapshot base URL, release builds keep it null.
                    // The snapshot slice-cache dir is the app cache dir
                    // already derived above, so slices live under that dir
                    // at snapshots/{hash}.json.
                    val snapshotBaseUrl =
                        BuildConfig.SNAPSHOT_BASE_URL.takeIf { BuildConfig.DEBUG && it.isNotEmpty() }
                    ApuEngineOperations(
                        ApuEngine(configPath, cachePath, snapshotBaseUrl, cachePath)
                    )
                },
                dispatcher = Dispatchers.IO.limitedParallelism(2),
            )
        }

        internal fun create(
            configDir: File,
            cacheDir: File,
            engineFactory: (String, String) -> EngineOperations,
            dispatcher: CoroutineDispatcher,
        ): RustApuRepository = RustApuRepository(
            engineFactory = {
                configDir.mkdirs()
                cacheDir.mkdirs()
                engineFactory(configDir.absolutePath, cacheDir.absolutePath)
            },
            engineDispatcher = dispatcher,
        )
    }
}
