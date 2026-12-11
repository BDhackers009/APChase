package com.bdhackers.aputui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.ViewModelProvider
import com.bdhackers.aputui.attendance.AttendanceViewModel
import com.bdhackers.aputui.navigation.AppNavigation
import com.bdhackers.aputui.exams.ExamsViewModel
import com.bdhackers.aputui.profile.QuickLookupViewModel
import com.bdhackers.aputui.profile.SharedPreferencesSavedLookupStore
import com.bdhackers.aputui.profile.ProfileViewModel
import com.bdhackers.aputui.rooms.RoomsViewModel
import com.bdhackers.aputui.schedule.SharedPreferencesShuttleStopStore
import com.bdhackers.aputui.schedule.TimetableViewModel
import com.bdhackers.aputui.today.TodayViewModel
import com.bdhackers.aputui.ui.theme.ApuCompanionTheme
import com.bdhackers.aputui.updates.HttpManifestFetcher
import com.bdhackers.aputui.updates.HttpUpdateDownloader
import com.bdhackers.aputui.updates.SharedPreferencesUpdateStore
import com.bdhackers.aputui.updates.UpdateController
import java.io.File

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val repository = (application as ApuApplication).repository
        val app = application as ApuApplication
        val shuttleStopStore = SharedPreferencesShuttleStopStore(applicationContext)
        val profileViewModel = ViewModelProvider(
            this,
            ProfileViewModel.factory(repository),
        )[ProfileViewModel::class.java]
        val todayViewModel = ViewModelProvider(
            this,
            TodayViewModel.factory(repository, app.shuttleRepository, shuttleStopStore),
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
        val attendanceViewModel = ViewModelProvider(
            this,
            AttendanceViewModel.factory(app.attendanceRepository, app.signRepository, app.authSession),
        )[AttendanceViewModel::class.java]
        val studentLookupViewModel = ViewModelProvider(
            this,
            QuickLookupViewModel.factory(repository, SharedPreferencesSavedLookupStore(applicationContext)),
        )[QuickLookupViewModel::class.java]
        val updateController = ViewModelProvider(
            this,
            UpdateController.factory(
                store = SharedPreferencesUpdateStore(applicationContext),
                manifestFetcher = HttpManifestFetcher(),
                downloader = HttpUpdateDownloader(),
                updateDir = File(applicationContext.cacheDir, "updates"),
            ),
        )[UpdateController::class.java]
        // Off the critical path: throttled, async on IO, guarded once per process.
        updateController.checkOnLaunch()
        setContent {
            ApuCompanionTheme {
                AppNavigation(
                    profileViewModel,
                    todayViewModel,
                    timetableViewModel,
                    examsViewModel,
                    roomsViewModel,
                    attendanceViewModel,
                    app.authApi,
                    studentLookupViewModel,
                    shuttleStopStore,
                    updateController,
                )
            }
        }
    }
}
