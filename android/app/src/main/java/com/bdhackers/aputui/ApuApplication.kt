package com.bdhackers.aputui

import android.app.Application
import com.bdhackers.aputui.data.ApuRepository
import com.bdhackers.aputui.data.RustApuRepository

class ApuApplication : Application() {
    private var repositoryInstance: ApuRepository? = null

    val repository: ApuRepository
        get() = synchronized(this) {
            repositoryInstance ?: RustApuRepository.create(this).also {
                repositoryInstance = it
            }
        }

    override fun onTerminate() {
        synchronized(this) {
            repositoryInstance?.close()
            repositoryInstance = null
        }
        super.onTerminate()
    }
}
