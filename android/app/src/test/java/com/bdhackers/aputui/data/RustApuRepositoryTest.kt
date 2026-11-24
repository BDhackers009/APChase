package com.bdhackers.aputui.data

import com.bdhackers.aputui.engine.EngineConfig
import com.bdhackers.aputui.engine.Profile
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

private fun syntheticProfile() = Profile(
    intakes = listOf("INTAKE-OLD", "INTAKE-NEW"),
    group = "GROUP-TEST",
)
