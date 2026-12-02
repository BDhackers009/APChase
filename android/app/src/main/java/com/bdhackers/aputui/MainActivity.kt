package com.bdhackers.aputui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.ViewModelProvider
import com.bdhackers.aputui.attendance.AttendanceRepository
import com.bdhackers.aputui.attendance.AttendanceViewModel
import com.bdhackers.aputui.attendance.SignRepository
import com.bdhackers.aputui.auth.AuthApi
import com.bdhackers.aputui.auth.AuthSession
import com.bdhackers.aputui.auth.UrlConnectionTransport
import com.bdhackers.aputui.navigation.AppNavigation
import com.bdhackers.aputui.exams.ExamsViewModel
import com.bdhackers.aputui.profile.ProfileQuickLookupViewModel
import com.bdhackers.aputui.profile.ProfileViewModel
import com.bdhackers.aputui.rooms.RoomsViewModel
import com.bdhackers.aputui.schedule.TimetableViewModel
import com.bdhackers.aputui.today.TodayViewModel
import com.bdhackers.aputui.ui.theme.ApuCompanionTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val repository = (application as ApuApplication).repository
        val profileViewModel = ViewModelProvider(
            this,
            ProfileViewModel.factory(repository),
        )[ProfileViewModel::class.java]
        val todayViewModel = ViewModelProvider(
            this,
            TodayViewModel.factory(repository),
        )[TodayViewModel::class.java]
        val timetableViewModel = ViewModelProvider(
            this,
            TimetableViewModel.factory(repository),
        )[TimetableViewModel::class.java]
        val examsViewModel = ViewModelProvider(
            this,
            ExamsViewModel.factory(repository),
        )[ExamsViewModel::class.java]
        val roomsViewModel = ViewModelProvider(
            this,
            RoomsViewModel.factory(repository),
        )[RoomsViewModel::class.java]
        val quickLookupViewModel = ViewModelProvider(
            this,
            ProfileQuickLookupViewModel.factory(repository),
        )[ProfileQuickLookupViewModel::class.java]
        val session = AuthSession()
        val transport = UrlConnectionTransport()
        val authApi = AuthApi(transport, session)
        val attendanceRepository = AttendanceRepository(session, transport)
        val signRepository = SignRepository(session, transport)
        val attendanceViewModel = ViewModelProvider(
            this,
            AttendanceViewModel.factory(attendanceRepository, signRepository, session),
        )[AttendanceViewModel::class.java]
        setContent {
            ApuCompanionTheme {
                AppNavigation(
                    profileViewModel,
                    todayViewModel,
                    timetableViewModel,
                    examsViewModel,
                    roomsViewModel,
                    quickLookupViewModel,
                    attendanceViewModel,
                    authApi,
                )
            }
        }
    }
}
