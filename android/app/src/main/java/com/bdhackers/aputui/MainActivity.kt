package com.bdhackers.aputui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.ViewModelProvider
import com.bdhackers.aputui.navigation.AppNavigation
import com.bdhackers.aputui.profile.ProfileViewModel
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
        setContent {
            ApuCompanionTheme {
                AppNavigation(profileViewModel, todayViewModel)
            }
        }
    }
}
