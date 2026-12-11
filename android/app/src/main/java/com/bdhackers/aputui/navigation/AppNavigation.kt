package com.bdhackers.aputui.navigation

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import kotlinx.coroutines.launch
import java.time.Instant
import com.bdhackers.aputui.attendance.AttendanceScreen
import com.bdhackers.aputui.attendance.AttendanceViewModel
import com.bdhackers.aputui.attendance.lowestAttendanceStrip
import com.bdhackers.aputui.auth.AuthApi
import com.bdhackers.aputui.auth.AuthScreen
import com.bdhackers.aputui.auth.authFailureText
import com.bdhackers.aputui.exams.ExamsScreen
import com.bdhackers.aputui.exams.ExamsViewModel
import com.bdhackers.aputui.profile.EmergencyDialHelper
import com.bdhackers.aputui.profile.QuickLookupScreen
import com.bdhackers.aputui.profile.QuickLookupViewModel
import com.bdhackers.aputui.profile.ProfileScreen
import com.bdhackers.aputui.profile.ProfileUiState
import com.bdhackers.aputui.profile.ProfileViewModel
import com.bdhackers.aputui.rooms.RoomsScreen
import com.bdhackers.aputui.rooms.RoomsViewModel
import com.bdhackers.aputui.schedule.ALL_DAYS
import com.bdhackers.aputui.schedule.IcsCalendarBuilder
import com.bdhackers.aputui.schedule.IcsShareHelper
import com.bdhackers.aputui.schedule.TimetableScreen
import com.bdhackers.aputui.schedule.TimetableViewMode
import com.bdhackers.aputui.schedule.ShuttleStopStore
import com.bdhackers.aputui.schedule.TimetableViewModel
import com.bdhackers.aputui.updates.UpdateController
import com.bdhackers.aputui.updates.UpdateInstaller
import com.bdhackers.aputui.today.TodayScreen
import com.bdhackers.aputui.today.TodayViewModel
import com.bdhackers.aputui.ui.theme.BoardBody
import com.bdhackers.aputui.ui.theme.BoardAction
import com.bdhackers.aputui.ui.theme.APChaseMark
import com.bdhackers.aputui.ui.theme.BoardActionVariant
import com.bdhackers.aputui.ui.theme.BoardLabel
import com.bdhackers.aputui.ui.theme.BoardMono
import com.bdhackers.aputui.ui.theme.BoardNotice
import com.bdhackers.aputui.ui.theme.BoardScreen
import com.bdhackers.aputui.ui.theme.BoardTitle
import com.bdhackers.aputui.ui.theme.BoardTone
import com.bdhackers.aputui.ui.theme.BoardValue
import com.bdhackers.aputui.ui.theme.boardPalette

private object Route {
    const val Today = "today"
    const val Timetable = "timetable"
    const val Exams = "exams"
    const val Rooms = "rooms"
    const val Profile = "profile"
    const val Attendance = "attendance"
    const val Auth = "auth"
    const val Lookup = "lookup"
    const val Onboarding = "onboarding"
}

private data class PrimaryDestination(val route: String, val label: String)

// Short labels so six tabs stay readable on a narrow screen at large text sizes.
private val primaryDestinations = listOf(
    PrimaryDestination(Route.Today, "Today"),
    PrimaryDestination(Route.Timetable, "Time"),
    PrimaryDestination(Route.Exams, "Exams"),
    PrimaryDestination(Route.Rooms, "Rooms"),
    PrimaryDestination(Route.Profile, "Profile"),
    PrimaryDestination(Route.Attendance, "Attend"),
)

/** The tab strip does not grow with the system font scale; its labels must stay on one line. */
private const val MAX_TAB_LABEL_SCALE = 1.25f

@Composable
fun AppNavigation(
    profileViewModel: ProfileViewModel,
    todayViewModel: TodayViewModel,
    timetableViewModel: TimetableViewModel,
    examsViewModel: ExamsViewModel,
    roomsViewModel: RoomsViewModel,
    attendanceViewModel: AttendanceViewModel,
    authApi: AuthApi,
    studentLookupViewModel: QuickLookupViewModel,
    shuttleStopStore: ShuttleStopStore,
    updateController: UpdateController,
) {
    val state by profileViewModel.state.collectAsStateWithLifecycle()
    val navController = rememberNavController()
    val currentEntry by navController.currentBackStackEntryAsState()
    val currentRoute = currentEntry?.destination?.route
    val showNavigation = state.hasProfile && currentRoute in primaryDestinations.map { it.route }
    // Lives at the top of the graph so a switch survives leaving the Profile destination.
    val switchScope = rememberCoroutineScope()
    var isSwitching by remember { mutableStateOf(false) }

    // Back during a switch could clear the profile without sign-out or navigation.
    BackHandler(enabled = isSwitching) {}

    LaunchedEffect(state.hasProfile, currentRoute) {
        if (state.hasProfile && currentRoute == Route.Onboarding) {
            navController.navigate(Route.Today) {
                popUpTo(Route.Onboarding) { inclusive = true }
                launchSingleTop = true
            }
        }
    }

    LaunchedEffect(state.hasProfile) {
        if (state.hasProfile) {
            // A new profile replaces every cached tab, not just Today.
            todayViewModel.refresh()
            timetableViewModel.refresh()
            examsViewModel.refresh()
            roomsViewModel.refresh()
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        bottomBar = {
            if (showNavigation) {
                PrimaryNavigation(currentRoute = currentRoute, navController = navController)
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
                val shuttleState by todayViewModel.shuttleState.collectAsStateWithLifecycle()
                val attendanceState by attendanceViewModel.state.collectAsStateWithLifecycle()
                val lowestAttendance = remember(attendanceState.signedIn, attendanceState.summary) {
                    if (attendanceState.signedIn) {
                        lowestAttendanceStrip(attendanceState.summary)
                    } else {
                        null
                    }
                }
                TodayScreen(
                    state = todayState,
                    onRefresh = todayViewModel::refresh,
                    onHardRefresh = todayViewModel::hardRefresh,
                    lowestAttendance = lowestAttendance,
                    shuttle = shuttleState,
                    onSelectShuttleStop = todayViewModel::selectShuttleStop,
                )
            }
            composable(Route.Timetable) {
                val timetableState by timetableViewModel.state.collectAsStateWithLifecycle()
                val context = LocalContext.current
                TimetableScreen(
                    state = timetableState,
                    onRefresh = timetableViewModel::refresh,
                    onHardRefresh = timetableViewModel::hardRefresh,
                    onPreviousWeek = timetableViewModel::previousWeek,
                    onNextWeek = timetableViewModel::nextWeek,
                    onSelectDay = timetableViewModel::selectDay,
                    onSelectViewMode = timetableViewModel::setViewMode,
                    onOpenRoom = timetableViewModel::openRoom,
                    onCloseRoom = timetableViewModel::closeRoom,
                    onExportCalendar = {
                        val monday = timetableState.calendarWeekMonday
                            ?: return@TimetableScreen false
                        val export = IcsCalendarBuilder.build(
                            classes = timetableState.calendarViewedClasses,
                            weekMonday = monday,
                            now = Instant.now(),
                        )
                        val text = export.text ?: return@TimetableScreen false
                        val specificWeekday = if (
                            timetableState.viewMode == TimetableViewMode.Day &&
                            timetableState.selectedDay != ALL_DAYS
                        ) {
                            timetableState.selectedDay
                        } else {
                            null
                        }
                        IcsShareHelper.shareCalendar(
                            context = context,
                            content = text,
                            fileName = IcsCalendarBuilder.exportFileName(monday, specificWeekday),
                        )
                    },
                )
            }
            composable(Route.Exams) {
                val examsState by examsViewModel.state.collectAsStateWithLifecycle()
                ExamsScreen(
                    state = examsState,
                    onRefresh = examsViewModel::refresh,
                    onHardRefresh = examsViewModel::hardRefresh,
                    onFilterSelected = examsViewModel::selectFilter,
                )
            }
            composable(Route.Rooms) {
                val roomsState by roomsViewModel.state.collectAsStateWithLifecycle()
                RoomsScreen(
                    state = roomsState,
                    onDayChange = roomsViewModel::onDayChange,
                    onBlockChange = roomsViewModel::onBlockChange,
                    onDurationChange = roomsViewModel::onDurationChange,
                    onQueryChange = roomsViewModel::onQueryChange,
                    onSelectRoom = roomsViewModel::selectRoom,
                    onClearSelection = roomsViewModel::clearSelection,
                    onRefresh = roomsViewModel::refresh,
                    onHardRefresh = roomsViewModel::hardRefresh,
                )
            }
            composable(Route.Profile) {
                val context = LocalContext.current
                val updateState by updateController.state.collectAsStateWithLifecycle()
                var installPermissionTick by remember { mutableIntStateOf(0) }
                LifecycleResumeEffect(Unit) {
                    installPermissionTick += 1
                    onPauseOrDispose { }
                }
                val canInstallUpdates = remember(installPermissionTick) {
                    UpdateInstaller.canInstall(context)
                }
                ProfileScreen(
                    state = state,
                    onLookupIntake = { intake ->
                        studentLookupViewModel.openIntake(intake)
                        navController.navigate(Route.Lookup)
                    },
                    onQuickLookup = { navController.navigate(Route.Lookup) },
                    onSwitchStudent = {
                        if (!isSwitching) {
                            isSwitching = true
                            switchScope.launch {
                                val switched = profileViewModel.switchStudent()
                                if (switched) {
                                    // Clears the lookup preview, the APU session, the WebView
                                    // jar and every cached tab before returning to onboarding.
                                    studentLookupViewModel.clear()
                                    shuttleStopStore.clear()
                                    attendanceViewModel.signOut()
                                    todayViewModel.reset()
                                    timetableViewModel.reset()
                                    examsViewModel.reset()
                                    roomsViewModel.reset()
                                    navController.navigate(Route.Onboarding) {
                                        popUpTo(navController.graph.id) { inclusive = true }
                                        launchSingleTop = true
                                    }
                                }
                                isSwitching = false
                            }
                        }
                    },
                    onRetry = profileViewModel::retryLoad,
                    onDialEmergency = { display -> EmergencyDialHelper.dial(context, display) },
                    updateState = updateState,
                    updatesEnabled = updateController.updatesEnabled,
                    canInstallUpdates = canInstallUpdates,
                    onCheckForUpdate = updateController::checkManual,
                    onDownloadUpdate = updateController::download,
                    onDismissUpdate = updateController::dismiss,
                    onInstallUpdate = { file ->
                        if (UpdateInstaller.install(context, file)) {
                            updateController.resetAfterInstallAttempt()
                        }
                    },
                    onOpenUnknownSourcesSettings = {
                        UpdateInstaller.openUnknownSourcesSettings(context)
                    },
                )
            }
            composable(Route.Attendance) {
                val attendanceState by attendanceViewModel.state.collectAsStateWithLifecycle()
                AttendanceScreen(
                    state = attendanceState,
                    onSignIn = { navController.navigate(Route.Auth) },
                    onSignOut = attendanceViewModel::signOut,
                    onOtpChange = attendanceViewModel::onOtpChange,
                    onSign = { attendanceViewModel.sign(attendanceState.otp) },
                    onToggleMock = attendanceViewModel::setMockSign,
                    onRefresh = attendanceViewModel::refresh,
                    onHardRefresh = attendanceViewModel::hardRefresh,
                )
            }
            composable(Route.Lookup) {
                val lookupState by studentLookupViewModel.state.collectAsStateWithLifecycle()
                QuickLookupScreen(
                    state = lookupState,
                    onQueryChange = studentLookupViewModel::onQueryChange,
                    onLookup = studentLookupViewModel::lookup,
                    onSelectIntake = studentLookupViewModel::selectIntake,
                    onPreviousWeek = studentLookupViewModel::previousWeek,
                    onNextWeek = studentLookupViewModel::nextWeek,
                    onSelectDay = studentLookupViewModel::selectDay,
                    onSection = studentLookupViewModel::selectSection,
                    onReload = studentLookupViewModel::reload,
                    onSaveIntake = studentLookupViewModel::saveCurrentIntake,
                    onUseIntake = studentLookupViewModel::useIntake,
                    onRemoveIntake = studentLookupViewModel::removeIntake,
                    onClearSavedIntakes = studentLookupViewModel::clearSavedIntakes,
                    onClear = {
                        studentLookupViewModel.clear()
                        navController.popBackStack()
                    },
                )
            }
            composable(Route.Auth) {
                var authError by remember { mutableStateOf<String?>(null) }
                var isExchanging by remember { mutableStateOf(false) }
                val authScope = rememberCoroutineScope()
                AuthScreen(
                    onCode = { code ->
                        if (isExchanging) return@AuthScreen
                        isExchanging = true
                        authScope.launch {
                            authError = null
                            val exchanged = runCatching {
                                authApi.exchangeCode(code)
                                authApi.fetchApiKey()
                            }
                            if (exchanged.isSuccess) {
                                attendanceViewModel.refresh()
                                navController.popBackStack()
                            } else {
                                // Failed exchange: drop any just-stored token but keep the
                                // WebView SSO jar so a retry can silently re-authenticate.
                                attendanceViewModel.clearExpiredSession()
                                authError = authFailureText(requireNotNull(exchanged.exceptionOrNull()))
                            }
                            isExchanging = false
                        }
                    },
                    onCancel = { if (!isExchanging) navController.popBackStack() },
                    error = authError,
                    busy = isExchanging,
                )
            }
        }
    }
}

@Composable
internal fun PrimaryNavigation(currentRoute: String?, navController: NavHostController) {
    val palette = boardPalette()
    val density = LocalDensity.current
    val labelSize = with(density) {
        (13.dp * density.fontScale.coerceAtMost(MAX_TAB_LABEL_SCALE)).toSp()
    }
    val indexSize = with(density) {
        (14.dp * density.fontScale.coerceAtMost(MAX_TAB_LABEL_SCALE)).toSp()
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(palette.paper)
            .padding(horizontal = 4.dp)
            .navigationBarsPadding(),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        primaryDestinations.forEachIndexed { index, destination ->
            val selected = currentRoute == destination.route
            Column(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 56.dp)
                    .selectable(selected = selected, role = Role.Tab) {
                        navController.navigate(destination.route) {
                            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                            launchSingleTop = true
                            restoreState = true
                        }
                    },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = (index + 1).toString().padStart(2, '0'),
                    style = BoardMono.copy(fontSize = indexSize),
                    color = if (selected) palette.signal else palette.muted,
                )
                Text(
                    text = destination.label,
                    style = BoardLabel.copy(fontSize = labelSize),
                    color = if (selected) palette.ink else palette.muted,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                )
                Row(
                    modifier = Modifier
                        .padding(top = 3.dp)
                        .width(18.dp)
                        .height(2.dp)
                        .background(if (selected) palette.signal else palette.rule),
                ) {}
            }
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
    BoardScreen(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .imePadding(),
    ) {
        when {
            state.isLoading -> BoardNotice(message = "Loading your profile...")
            state.loadError != null -> {
                BoardNotice(message = state.loadError, tone = BoardTone.Alert)
                BoardAction(label = "Retry", onClick = onRetry)
            }
            else -> OnboardingForm(state, onTpChange, onContinue)
        }
    }
}

@Composable
private fun OnboardingForm(
    state: ProfileUiState,
    onTpChange: (String) -> Unit,
    onContinue: () -> Unit,
) {
    val palette = boardPalette()
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        APChaseMark()
        Text(text = "APChase", style = BoardTitle, color = palette.ink)
        Text(text = "Start with your TP", style = BoardValue, color = palette.muted)
        Text(
            text = "Your intake and group are stored on this device only.",
            style = BoardBody,
            color = palette.muted,
        )
        Column {
            Text(text = "TP number", style = BoardLabel, color = palette.muted)
            BasicTextField(
                value = state.tp,
                onValueChange = onTpChange,
                enabled = !state.isSaving,
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Characters,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(onDone = { onContinue() }),
                cursorBrush = SolidColor(palette.signal),
                textStyle = BoardValue.copy(color = palette.ink),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 12.dp),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(if (state.tpError != null) palette.alert else palette.rule),
            ) {}
            state.tpError?.let { error ->
                Text(
                    text = error,
                    style = BoardLabel,
                    color = palette.alert,
                    modifier = Modifier
                        .padding(top = 6.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
        }
        state.syncError?.let { error ->
            BoardNotice(message = error, tone = BoardTone.Alert)
        }
        BoardAction(
            label = if (state.isSaving) "Syncing..." else "Continue",
            onClick = onContinue,
            loading = state.isSaving,
            enabled = !state.isSaving,
            variant = BoardActionVariant.Primary,
        )
    }
}
