package com.bdhackers.aputui.navigation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Assignment
import androidx.compose.material.icons.outlined.DateRange
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.bdhackers.aputui.profile.ProfileUiState
import com.bdhackers.aputui.profile.ProfileViewModel
import com.bdhackers.aputui.today.TodayScreen
import com.bdhackers.aputui.today.TodayViewModel

private object Route {
    const val Today = "today"
    const val Timetable = "timetable"
    const val Exams = "exams"
    const val Rooms = "rooms"
    const val Profile = "profile"
    const val Onboarding = "onboarding"
}

private data class PrimaryDestination(
    val route: String,
    val label: String,
    val icon: ImageVector,
)

private val primaryDestinations = listOf(
    PrimaryDestination(Route.Today, "Today", Icons.Outlined.Home),
    PrimaryDestination(Route.Timetable, "Timetable", Icons.Outlined.DateRange),
    PrimaryDestination(Route.Exams, "Exams", Icons.AutoMirrored.Outlined.Assignment),
    PrimaryDestination(Route.Rooms, "Rooms", Icons.Outlined.LocationOn),
    PrimaryDestination(Route.Profile, "Profile", Icons.Outlined.Person),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppNavigation(profileViewModel: ProfileViewModel, todayViewModel: TodayViewModel) {
    val state by profileViewModel.state.collectAsStateWithLifecycle()
    val navController = rememberNavController()
    val currentEntry by navController.currentBackStackEntryAsState()
    val currentRoute = currentEntry?.destination?.route
    val showNavigation = state.hasProfile && currentRoute in primaryDestinations.map { it.route }

    LaunchedEffect(state.hasProfile, currentRoute) {
        if (state.hasProfile && currentRoute == Route.Onboarding) {
            navController.navigate(Route.Today) {
                popUpTo(Route.Onboarding) { inclusive = true }
                launchSingleTop = true
            }
        }
    }

    LaunchedEffect(state.hasProfile) {
        if (state.hasProfile) todayViewModel.refresh()
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = {
            if (showNavigation) {
                TopAppBar(title = { Text("APU Companion") })
            }
        },
        bottomBar = {
            if (showNavigation) {
                PrimaryNavigation(
                    currentRoute = currentRoute,
                    navController = navController,
                )
            }
        },
    ) { contentPadding ->
        NavHost(
            navController = navController,
            startDestination = Route.Onboarding,
            modifier = Modifier.padding(contentPadding),
        ) {
            composable(Route.Onboarding) {
                OnboardingScreen(
                    state = state,
                    onTpChange = profileViewModel::onTpChange,
                    onContinue = profileViewModel::continueWithTp,
                    onRetry = profileViewModel::retryLoad,
                )
            }
            composable(Route.Today) {
                val todayState by todayViewModel.state.collectAsStateWithLifecycle()
                TodayScreen(
                    state = todayState,
                    onRefresh = todayViewModel::refresh,
                )
            }
            composable(Route.Timetable) {
                ComingSoonScreen("Timetable", "Your weekly classes will appear here.")
            }
            composable(Route.Exams) {
                ComingSoonScreen("Exams", "Your upcoming and past exams will appear here.")
            }
            composable(Route.Rooms) {
                ComingSoonScreen("Rooms", "Free rooms and their schedules will appear here.")
            }
            composable(Route.Profile) {
                ComingSoonScreen("Profile", "Your saved intake and group will appear here.")
            }
        }
    }
}

@Composable
private fun PrimaryNavigation(
    currentRoute: String?,
    navController: NavHostController,
) {
    NavigationBar {
        primaryDestinations.forEach { destination ->
            NavigationBarItem(
                selected = currentRoute == destination.route,
                onClick = {
                    navController.navigate(destination.route) {
                        popUpTo(navController.graph.findStartDestination().id) {
                            saveState = true
                        }
                        launchSingleTop = true
                        restoreState = true
                    }
                },
                icon = {
                    Icon(
                        imageVector = destination.icon,
                        contentDescription = null,
                    )
                },
                label = { Text(destination.label) },
            )
        }
    }
}

@Composable
private fun OnboardingScreen(
    state: ProfileUiState,
    onTpChange: (String) -> Unit,
    onContinue: () -> Unit,
    onRetry: () -> Unit,
) {
    when {
        state.isLoading -> OnboardingStatus("Loading your profile...")
        state.loadError != null -> OnboardingStatus(
            message = state.loadError,
            actionLabel = "Retry",
            onAction = onRetry,
        )
        else -> OnboardingForm(
            state = state,
            onTpChange = onTpChange,
            onContinue = onContinue,
        )
    }
}

@Composable
private fun OnboardingForm(
    state: ProfileUiState,
    onTpChange: (String) -> Unit,
    onContinue: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 32.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = "APU Companion",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary,
        )
        Text(
            text = "Set up your profile",
            modifier = Modifier.padding(top = 12.dp),
            style = MaterialTheme.typography.headlineMedium,
        )
        Text(
            text = "Enter your TP number to sync your intake and group. Your profile stays on this device.",
            modifier = Modifier.padding(top = 12.dp),
            style = MaterialTheme.typography.bodyLarge,
        )
        OutlinedTextField(
            value = state.tp,
            onValueChange = onTpChange,
            enabled = !state.isSaving,
            label = { Text("TP number") },
            singleLine = true,
            isError = state.tpError != null,
            supportingText = state.tpError?.let { error ->
                {
                    Text(
                        text = error,
                        modifier = Modifier.semantics {
                            liveRegion = LiveRegionMode.Polite
                        },
                    )
                }
            },
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.Characters,
                imeAction = ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(onDone = { onContinue() }),
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 24.dp),
        )
        state.syncError?.let { error ->
            Text(
                text = error,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier
                    .padding(top = 12.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        Button(
            onClick = onContinue,
            enabled = !state.isSaving,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .padding(top = 16.dp),
        ) {
            Text(if (state.isSaving) "Syncing profile..." else "Continue")
        }
    }
}

@Composable
private fun OnboardingStatus(
    message: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(message, style = MaterialTheme.typography.bodyLarge)
        if (actionLabel != null && onAction != null) {
            Button(
                onClick = onAction,
                modifier = Modifier
                    .padding(top = 16.dp)
                    .heightIn(min = 48.dp),
            ) {
                Text(actionLabel)
            }
        }
    }
}

@Composable
private fun ComingSoonScreen(title: String, description: String) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
    ) {
        Text(title, style = MaterialTheme.typography.headlineSmall)
        Row(modifier = Modifier.padding(top = 12.dp)) {
            Text("$title is coming soon. $description", style = MaterialTheme.typography.bodyLarge)
        }
    }
}
