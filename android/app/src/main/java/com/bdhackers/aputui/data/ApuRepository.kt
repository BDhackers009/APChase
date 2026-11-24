package com.bdhackers.aputui.data

import com.bdhackers.aputui.engine.EngineConfig
import com.bdhackers.aputui.engine.Profile

interface ApuRepository {
    suspend fun loadConfig(): EngineConfig
    suspend fun saveConfig(config: EngineConfig)
    suspend fun syncProfile(tp: String): Profile
    fun close()
}
