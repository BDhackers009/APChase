package com.bdhackers.aputui

import android.app.Application
import com.bdhackers.aputui.attendance.AttendanceRepository
import com.bdhackers.aputui.attendance.SignRepository
import com.bdhackers.aputui.auth.AuthApi
import com.bdhackers.aputui.auth.AppWebSession
import com.bdhackers.aputui.auth.AuthSession
import com.bdhackers.aputui.auth.EncryptedSessionStore
import com.bdhackers.aputui.auth.HttpTransport
import com.bdhackers.aputui.auth.UrlConnectionTransport
import com.bdhackers.aputui.data.ApuRepository
import com.bdhackers.aputui.data.RustApuRepository
import com.bdhackers.aputui.schedule.ShuttleRepository

class ApuApplication : Application() {
    private var repositoryInstance: ApuRepository? = null

    val repository: ApuRepository
        get() = synchronized(this) {
            repositoryInstance ?: RustApuRepository.create(this).also {
                repositoryInstance = it
            }
        }

    val authSession: AuthSession by lazy {
        AuthSession(EncryptedSessionStore(this), onClear = { AppWebSession.clear(this) })
    }
    val httpTransport: HttpTransport by lazy { UrlConnectionTransport() }
    val authApi: AuthApi by lazy { AuthApi(httpTransport, authSession) }
    val attendanceRepository: AttendanceRepository by lazy { AttendanceRepository(authSession, httpTransport) }
    val signRepository: SignRepository by lazy { SignRepository(authSession, httpTransport) }
    val shuttleRepository: ShuttleRepository by lazy { ShuttleRepository(httpTransport) }

    override fun onTerminate() {
        synchronized(this) {
            repositoryInstance?.close()
            repositoryInstance = null
        }
        super.onTerminate()
    }
}
