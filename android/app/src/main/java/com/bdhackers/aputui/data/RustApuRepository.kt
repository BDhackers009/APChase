package com.bdhackers.aputui.data

import android.content.Context
import com.bdhackers.aputui.engine.ApuEngine
import com.bdhackers.aputui.engine.EngineConfig
import com.bdhackers.aputui.engine.Profile
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

class RustApuRepository(private val engine: ApuEngine) : ApuRepository {
    private val engineDispatcher = Dispatchers.IO.limitedParallelism(2)
    private val closed = AtomicBoolean(false)

    override suspend fun loadConfig(): EngineConfig = engineCall { engine.loadConfig() }

    override suspend fun saveConfig(config: EngineConfig) {
        engineCall { engine.saveConfig(config) }
    }

    override suspend fun syncProfile(tp: String): Profile = engineCall { engine.syncProfile(tp) }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        runBlocking(engineDispatcher) {
            runCatching { engine.shutdown() }
            engine.close()
        }
    }

    private suspend fun <T> engineCall(block: () -> T): T {
        check(!closed.get()) { "repository is closed" }
        return withContext(engineDispatcher) {
            check(!closed.get()) { "repository is closed" }
            block()
        }
    }

    companion object {
        fun create(context: Context): RustApuRepository {
            val appContext = context.applicationContext
            val configDir = File(appContext.noBackupFilesDir, "apu-tui")
            val cacheDir = File(appContext.cacheDir, "apu-tui")
            configDir.mkdirs()
            cacheDir.mkdirs()
            return RustApuRepository(
                ApuEngine(configDir.absolutePath, cacheDir.absolutePath),
            )
        }
    }
}
