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
import java.io.File
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RustApuRepositoryTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun factoryDefersInitializationAndUsesExactPathsOnEngineDispatcher() = runTest {
        val dispatcher = newEngineDispatcher()
        try {
            val configDir = File(temporaryFolder.root, "config/apu-tui")
            val cacheDir = File(temporaryFolder.root, "cache/apu-tui")
            val factoryCalls = Collections.synchronizedList(mutableListOf<Pair<String, List<String>>>())
            val engine = FakeEngineOperations()
            val repository = RustApuRepository.create(
                configDir = configDir,
                cacheDir = cacheDir,
                engineFactory = { configPath, cachePath ->
                    factoryCalls += Thread.currentThread().name to listOf(configPath, cachePath)
                    engine
                },
                dispatcher = dispatcher,
            )

            assertTrue(factoryCalls.isEmpty())
            assertFalse(configDir.exists())
            assertFalse(cacheDir.exists())

            assertEquals(emptyConfig(), repository.loadConfig())
            repository.saveConfig(emptyConfig())
            repository.syncProfile("TEST-TP")
            repository.close()

            assertEquals(1, factoryCalls.size)
            assertEquals("engine-test", factoryCalls.single().first)
            assertEquals(
                listOf(configDir.absolutePath, cacheDir.absolutePath),
                factoryCalls.single().second,
            )
            assertTrue(configDir.isDirectory)
            assertTrue(cacheDir.isDirectory)
            assertEquals(
                listOf("load", "save", "sync", "shutdown", "close"),
                engine.events.map { it.name },
            )
            assertTrue(engine.events.toString(), engine.events.all { it.threadName.startsWith("engine-test") })
        } finally {
            dispatcher.close()
        }
    }

    @Test
    fun closeIsIdempotentAndShutsDownBeforeGeneratedClose() = runTest {
        val dispatcher = newEngineDispatcher()
        try {
            val engine = FakeEngineOperations()
            val repository = RustApuRepository({ engine }, dispatcher)
            repository.loadConfig()
            engine.events.clear()

            repository.close()
            repository.close()

            assertEquals(listOf("shutdown", "close"), engine.events.map { it.name })
            assertTrue(engine.events.toString(), engine.events.all { it.threadName.startsWith("engine-test") })
            assertRepositoryRejectsNewCalls(repository)
        } finally {
            dispatcher.close()
        }
    }

    @Test
    fun closeBeforeFirstCallDoesNotInitializeTheEngine() = runTest {
        val dispatcher = newEngineDispatcher()
        try {
            val factoryCalls = AtomicInteger()
            val repository = RustApuRepository(
                engineFactory = {
                    factoryCalls.incrementAndGet()
                    FakeEngineOperations()
                },
                engineDispatcher = dispatcher,
            )

            repository.close()

            assertEquals(0, factoryCalls.get())
        } finally {
            dispatcher.close()
        }
    }

    @Test
    fun failedInitializationCanBeRetried() = runTest {
        val dispatcher = newEngineDispatcher()
        try {
            val attempts = AtomicInteger()
            val engine = FakeEngineOperations()
            val repository = RustApuRepository(
                engineFactory = {
                    if (attempts.incrementAndGet() == 1) {
                        error("synthetic initialization failure")
                    }
                    engine
                },
                engineDispatcher = dispatcher,
            )

            val failure = runCatching { repository.loadConfig() }
            assertTrue(failure.isFailure)
            assertEquals(emptyConfig(), repository.loadConfig())
            assertEquals(2, attempts.get())

            repository.close()
        } finally {
            dispatcher.close()
        }
    }

    @Test
    fun closeWaitsForInFlightEngineCallAndRejectsNewWork() = runTest {
        val callStarted = CountDownLatch(1)
        val releaseCall = CountDownLatch(1)
        val closeDispatched = CountDownLatch(1)
        val closeCompleted = CountDownLatch(1)
        val dispatchCount = AtomicInteger()
        val dispatcher = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                if (dispatchCount.incrementAndGet() == 2) {
                    closeDispatched.countDown()
                }
                Dispatchers.IO.dispatch(context, block)
            }
        }
        val engine = FakeEngineOperations(
            loadAction = {
                callStarted.countDown()
                check(releaseCall.await(5, TimeUnit.SECONDS))
            },
        )
        val repository = RustApuRepository({ engine }, dispatcher)

        try {
            val inFlightCall = async(Dispatchers.Default) { repository.loadConfig() }
            assertTrue(callStarted.await(5, TimeUnit.SECONDS))

            val closeCall = async(Dispatchers.Default) {
                repository.close()
                closeCompleted.countDown()
            }
            assertTrue(closeDispatched.await(5, TimeUnit.SECONDS))

            val laterCall = async(Dispatchers.Default) { runCatching { repository.loadConfig() } }
            assertTrue(laterCall.await().isFailure)
            assertFalse(closeCompleted.await(100, TimeUnit.MILLISECONDS))
            assertEquals(1L, engine.shutdownCalled.count)
            assertEquals(1, engine.events.count { it.name == "load" })

            releaseCall.countDown()
            assertEquals(emptyConfig(), inFlightCall.await())
            assertTrue(closeCompleted.await(5, TimeUnit.SECONDS))
            closeCall.await()
            assertEquals(
                listOf("load", "shutdown", "close"),
                engine.events.map { it.name },
            )
            assertRepositoryRejectsNewCalls(repository)
        } finally {
            releaseCall.countDown()
            repository.close()
        }
    }

    @Test
    fun snapshotAndSelectionCallsDelegateToTheSerializedEngine() = runTest {
        val dispatcher = newEngineDispatcher()
        try {
            val engine = FakeEngineOperations()
            val repository = RustApuRepository({ engine }, dispatcher)
            val now = "2026-11-25T10:00:00+08:00"

            val cachedTimetable = repository.cachedTimetable("INTAKE-TEST", "GROUP-TEST", "2026-11-23")
            val refreshedTimetable = repository.refreshTimetable("INTAKE-TEST", "GROUP-TEST", "2026-11-30")
            val cachedExams = repository.cachedExams("INTAKE-TEST")
            val refreshedExams = repository.refreshExams("INTAKE-TEST")
            val daily = repository.dailySnapshot(
                classes = refreshedTimetable.classes,
                exams = refreshedExams.exams,
                week = "2026-11-30",
                now = now,
                freshness = Freshness(refreshedTimetable.refreshedAt, refreshedExams.refreshedAt),
            )
            val nextClass = repository.nextClass(now)

            assertEquals(emptyTimetableSnapshot(), cachedTimetable)
            assertEquals(emptyTimetableSnapshot().copy(fromCache = false, stale = false), refreshedTimetable)
            assertEquals(emptyExamSnapshot(), cachedExams)
            assertEquals(emptyExamSnapshot().copy(fromCache = false, stale = false), refreshedExams)
            assertEquals(emptyDailySnapshot(), daily)
            assertEquals(null, nextClass)
            assertEquals(
                listOf(
                    "cachedTimetable",
                    "refreshTimetable",
                    "cachedExams",
                    "refreshExams",
                    "dailySnapshot",
                    "nextClass",
                ),
                engine.events.map { it.name },
            )
            assertTrue(engine.events.toString(), engine.events.all { it.threadName.startsWith("engine-test") })
            repository.close()
        } finally {
            dispatcher.close()
        }
    }

    private suspend fun assertRepositoryRejectsNewCalls(repository: RustApuRepository) {
        try {
            repository.loadConfig()
            throw AssertionError("closed repository accepted a new engine call")
        } catch (_: IllegalStateException) {
            // Expected: the repository rejects work after close.
        }
    }
}

internal class FakeEngineOperations(
    private val config: EngineConfig = emptyConfig(),
    private val profile: Profile = syntheticProfile(),
    private val loadAction: (() -> Unit)? = null,
) : EngineOperations {
    data class Event(val name: String, val threadName: String)

    val events = Collections.synchronizedList(mutableListOf<Event>())
    val shutdownCalled = CountDownLatch(1)
    var savedConfig: EngineConfig? = null
        private set
    var syncedTp: String? = null
        private set

    override fun loadConfig(): EngineConfig {
        record("load")
        loadAction?.invoke()
        return config
    }

    override fun saveConfig(config: EngineConfig) {
        record("save")
        savedConfig = config
    }

    override fun syncProfile(tp: String): Profile {
        record("sync")
        syncedTp = tp
        return profile
    }

    override fun cachedTimetable(intake: String, group: String, week: String): TimetableSnapshot? {
        record("cachedTimetable")
        return emptyTimetableSnapshot()
    }

    override fun refreshTimetable(intake: String, group: String, week: String): TimetableSnapshot {
        record("refreshTimetable")
        return emptyTimetableSnapshot().copy(fromCache = false, stale = false)
    }

    override fun cachedExams(intake: String): ExamSnapshot? {
        record("cachedExams")
        return emptyExamSnapshot()
    }

    override fun refreshExams(intake: String): ExamSnapshot {
        record("refreshExams")
        return emptyExamSnapshot().copy(fromCache = false, stale = false)
    }

    override fun campusSchedule(forceRefresh: Boolean): CampusSnapshot = error("not used")

    override fun roomAvailabilities(
        day: String,
        nowMinute: UInt,
        block: String,
        duration: String,
        query: String,
    ): List<RoomAvailability> = error("not used")

    override fun dailySnapshot(
        classes: List<TimetableClass>,
        exams: List<Exam>,
        week: String,
        now: String,
        freshness: Freshness,
    ): DailySnapshot {
        record("dailySnapshot")
        return emptyDailySnapshot()
    }

    override fun nextClass(now: String): ClassEvent? {
        record("nextClass")
        return null
    }

    override fun shutdown() {
        record("shutdown")
        shutdownCalled.countDown()
    }

    override fun close() {
        record("close")
    }

    private fun record(name: String) {
        events += Event(name, Thread.currentThread().name)
    }
}

private fun newEngineDispatcher() =
    Executors.newSingleThreadExecutor { runnable -> Thread(runnable, "engine-test") }
        .asCoroutineDispatcher()

private fun emptyConfig() = EngineConfig(
    tp = "",
    intake = "",
    group = "",
    availableIntakes = emptyList(),
)

private fun emptyTimetableSnapshot() = TimetableSnapshot(
    classes = emptyList<TimetableClass>(),
    refreshedAt = "2026-11-25T10:00:00+08:00",
    fromCache = true,
    stale = false,
)

private fun emptyExamSnapshot() = ExamSnapshot(
    exams = emptyList<Exam>(),
    refreshedAt = "2026-11-25T10:00:00+08:00",
    fromCache = true,
    stale = false,
)

private fun emptyDailySnapshot() = DailySnapshot(
    nextClass = null,
    todayClasses = emptyList(),
    nextExam = null,
    unknownExams = 0u,
    timetableAgeSeconds = 0L,
    examAgeSeconds = 0L,
)

private fun syntheticProfile() = Profile(
    intakes = listOf("INTAKE-OLD", "INTAKE-NEW"),
    group = "GROUP-TEST",
)
