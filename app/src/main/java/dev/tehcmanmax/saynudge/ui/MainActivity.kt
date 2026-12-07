package dev.tehcmanmax.saynudge.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoDelete
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import dev.tehcmanmax.saynudge.data.db.ReminderEntity
import dev.tehcmanmax.saynudge.triggers.HardwareTriggerBus
import dev.tehcmanmax.saynudge.triggers.VolumeChordDetector
import dev.tehcmanmax.saynudge.ui.screens.BinScreen
import dev.tehcmanmax.saynudge.ui.screens.CaptureScreen
import dev.tehcmanmax.saynudge.ui.screens.EditReminderDialog
import dev.tehcmanmax.saynudge.ui.screens.RemindersScreen
import dev.tehcmanmax.saynudge.ui.screens.SettingsScreen
import dev.tehcmanmax.saynudge.ui.theme.SaynudgeTheme
import dev.tehcmanmax.saynudge.ui.theme.SaynudgeThemeDefaults

private enum class MainTab(val label: String) {
    CAPTURE("Capture"),
    REMINDERS("Reminders"),
    BIN("Bin"),
    SETTINGS("Settings")
}

class MainActivity : ComponentActivity() {

    private val viewModel: SaynudgeViewModel by viewModels()
    private val chordDetector = VolumeChordDetector()
    private var hasMicPermissionState by mutableStateOf(false)
    private var hasCalendarPermissionState by mutableStateOf(false)
    private var isVolumeShortcutEnabledState by mutableStateOf(false)

    private val micPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasMicPermissionState = granted
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ -> }

    private val calendarPermissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val ok = grants[Manifest.permission.READ_CALENDAR] == true &&
            grants[Manifest.permission.WRITE_CALENDAR] == true
        hasCalendarPermissionState = ok
        if (ok) {
            viewModel.setCalendarSyncEnabled(true)
            viewModel.refreshCalendars()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applySystemBars(isLight = false)

        refreshPermissionStates()
        requestNotificationPermissionIfNeeded()

        val initialTab = if (intent?.hasExtra("open_reminder_id") == true) {
            MainTab.REMINDERS
        } else {
            MainTab.CAPTURE
        }

        setContent {
            val settings by viewModel.settings.collectAsState()
            var selectedTab by rememberSaveable { mutableStateOf(initialTab) }

            LaunchedEffect(settings.themePreset) {
                applySystemBars(isLight = settings.themePreset.isLight)
            }

            // Hardware Volume Up + Volume Down starts/stops recording and brings Capture tab into view
            LaunchedEffect(Unit) {
                HardwareTriggerBus.toggleEvents.collect {
                    selectedTab = MainTab.CAPTURE
                    if (hasMicPermissionState) {
                        buzzConfirmation()
                        viewModel.toggleRecordingFromHardwareTrigger()
                    } else {
                        micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    }
                }
            }

            SaynudgeTheme(preset = settings.themePreset) {
                val palette = SaynudgeThemeDefaults.palette
                val activeReminders by viewModel.activeReminders.collectAsState()
                val binnedReminders by viewModel.binnedReminders.collectAsState()
                val isRecording by viewModel.recorder.isRecording.collectAsState()
                val amplitudes by viewModel.recorder.amplitudes.collectAsState()
                val currentLevel by viewModel.recorder.currentLevel.collectAsState()
                val elapsedMs by viewModel.recorder.elapsedMs.collectAsState()
                val isProcessing by viewModel.isProcessing.collectAsState()
                val isTestingApi by viewModel.isTestingApi.collectAsState()
                val apiTestStatus by viewModel.apiTestStatus.collectAsState()
                val offlineDownloadState by viewModel.offlineDownloadState.collectAsState()
                val installedOfflineModels by viewModel.installedOfflineModelIds.collectAsState()
                val lastCaptured by viewModel.lastCaptured.collectAsState()
                val playingId by viewModel.playingReminderId.collectAsState()
                val calendars by viewModel.deviceCalendars.collectAsState()
                val statusMsg by viewModel.statusMessage.collectAsState()

                val snackbarHostState = remember { SnackbarHostState() }
                var editingReminder by remember { mutableStateOf<ReminderEntity?>(null) }

                LaunchedEffect(statusMsg) {
                    statusMsg?.let {
                        snackbarHostState.showSnackbar(it)
                        viewModel.consumeStatusMessage()
                    }
                }

                Scaffold(
                    containerColor = palette.background,
                    snackbarHost = { SnackbarHost(snackbarHostState) },
                    bottomBar = {
                        NavigationBar(
                            containerColor = palette.surface
                        ) {
                            MainTab.entries.forEach { tab ->
                                val badgeCount = when (tab) {
                                    MainTab.REMINDERS -> activeReminders.size
                                    MainTab.BIN -> binnedReminders.size
                                    else -> 0
                                }
                                NavigationBarItem(
                                    selected = selectedTab == tab,
                                    onClick = { selectedTab = tab },
                                    colors = NavigationBarItemDefaults.colors(
                                        selectedIconColor = palette.accent,
                                        selectedTextColor = palette.accent,
                                        indicatorColor = palette.accentSoft,
                                        unselectedIconColor = palette.textSecondary,
                                        unselectedTextColor = palette.textSecondary
                                    ),
                                    icon = {
                                        val iconVector = when (tab) {
                                            MainTab.CAPTURE -> Icons.Rounded.Mic
                                            MainTab.REMINDERS -> Icons.Rounded.NotificationsActive
                                            MainTab.BIN -> Icons.Rounded.AutoDelete
                                            MainTab.SETTINGS -> Icons.Rounded.Settings
                                        }
                                        if (badgeCount > 0) {
                                            BadgedBox(
                                                badge = {
                                                    Badge { Text(badgeCount.toString()) }
                                                }
                                            ) {
                                                Icon(iconVector, contentDescription = tab.label)
                                            }
                                        } else {
                                            Icon(iconVector, contentDescription = tab.label)
                                        }
                                    },
                                    label = { Text(tab.label) }
                                )
                            }
                        }
                    }
                ) { innerPadding ->
                    when (selectedTab) {
                        MainTab.CAPTURE -> {
                            CaptureScreen(
                                settings = settings,
                                isRecording = isRecording,
                                isProcessing = isProcessing,
                                amplitudes = amplitudes,
                                currentLevel = currentLevel,
                                elapsedMs = elapsedMs,
                                lastCaptured = lastCaptured,
                                playingReminderId = playingId,
                                isLockScreenMode = false,
                                hasMicPermission = hasMicPermissionState,
                                isVolumeShortcutEnabled = isVolumeShortcutEnabledState,
                                onRequestMicPermission = {
                                    micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                },
                                onOpenVolumeShortcutSettings = {
                                    runCatching {
                                        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                                    }
                                },
                                onToggleOfflineMode = viewModel::setOfflineMode,
                                onPlayReminder = viewModel::togglePlayback,
                                onEditReminder = { editingReminder = it },
                                onUndoToBin = viewModel::moveToBin,
                                onDismissBanner = viewModel::clearLastCaptured,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(innerPadding)
                            )
                        }

                        MainTab.REMINDERS -> {
                            RemindersScreen(
                                reminders = activeReminders,
                                resetTime = settings.resetTime,
                                playingReminderId = playingId,
                                onPlayToggle = viewModel::togglePlayback,
                                onEdit = { editingReminder = it },
                                onShareIcs = { reminder ->
                                    shareIcs(viewModel.buildIcsForReminder(reminder), reminder.title)
                                },
                                onMoveToBin = viewModel::moveToBin,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(innerPadding)
                            )
                        }

                        MainTab.BIN -> {
                            BinScreen(
                                binnedReminders = binnedReminders,
                                resetTime = settings.resetTime,
                                playingReminderId = playingId,
                                onPlayToggle = viewModel::togglePlayback,
                                onRestore = viewModel::restoreFromBin,
                                onDeleteForever = viewModel::deleteForever,
                                onEmptyBin = viewModel::emptyBin,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(innerPadding)
                            )
                        }

                        MainTab.SETTINGS -> {
                            SettingsScreen(
                                settings = settings,
                                calendars = calendars,
                                hasCalendarPermissions = hasCalendarPermissionState,
                                blockedOfflineRequests = viewModel.blockedOfflineRequestsCount(),
                                isTestingApi = isTestingApi,
                                apiTestStatus = apiTestStatus,
                                offlineDownloadState = offlineDownloadState,
                                installedOfflineModelIds = installedOfflineModels,
                                isVolumeShortcutEnabled = isVolumeShortcutEnabledState,
                                onToggleOfflineMode = viewModel::setOfflineMode,
                                onSelectThemePreset = viewModel::setThemePreset,
                                onSetDailyResetTime = viewModel::setDailyResetTime,
                                onSelectAiProvider = viewModel::setAiProvider,
                                onSaveGroqKey = viewModel::setGroqApiKey,
                                onSaveGeminiConfig = viewModel::setGeminiConfig,
                                onSaveCustomEndpoint = viewModel::setCustomEndpoint,
                                onTestActiveProvider = viewModel::testActiveAiProvider,
                                onDownloadOfflineModel = viewModel::downloadOfflineModel,
                                onSelectOfflineModel = viewModel::selectOfflineModel,
                                onDeleteOfflineModel = viewModel::deleteOfflineModel,
                                onOpenAccessibilitySettings = {
                                    runCatching {
                                        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                                    }
                                },
                                onToggleCalendarSync = viewModel::setCalendarSyncEnabled,
                                onRequestCalendarPermissions = {
                                    calendarPermissionsLauncher.launch(
                                        arrayOf(
                                            Manifest.permission.READ_CALENDAR,
                                            Manifest.permission.WRITE_CALENDAR
                                        )
                                    )
                                },
                                onRefreshCalendars = viewModel::refreshCalendars,
                                onSelectCalendar = viewModel::selectCalendar,
                                onRunLifecycleSweepNow = viewModel::runLifecycleSweepNow,
                                onOpenUrl = { url ->
                                    runCatching {
                                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                                    }
                                },
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(innerPadding)
                            )
                        }
                    }
                }

                editingReminder?.let { item ->
                    EditReminderDialog(
                        reminder = item,
                        onDismiss = { editingReminder = null },
                        onSave = { title, date, time ->
                            viewModel.updateReminder(item.id, title, date, time)
                        }
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        HardwareTriggerBus.setCaptureForeground(true)
        refreshPermissionStates()
    }

    override fun onPause() {
        HardwareTriggerBus.setCaptureForeground(false)
        chordDetector.reset()
        super.onPause()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val now = SystemClock.elapsedRealtime()
        if (chordDetector.onKeyEvent(event.keyCode, event.action, event.repeatCount, now)) {
            HardwareTriggerBus.tryEmitToggle(now)
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private fun buzzConfirmation() {
        runCatching {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (getSystemService(VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(VIBRATOR_SERVICE) as? Vibrator
            }
            vibrator?.vibrate(VibrationEffect.createOneShot(45L, VibrationEffect.DEFAULT_AMPLITUDE))
        }
    }

    private fun applySystemBars(isLight: Boolean) {
        val style = if (isLight) {
            SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
        } else {
            SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        }
        enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
    }

    private fun refreshPermissionStates() {
        hasMicPermissionState = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        hasCalendarPermissionState = viewModel.hasCalendarPermissions()
        isVolumeShortcutEnabledState = HardwareTriggerBus.isVolumeAccessibilityServiceEnabled(this)
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun shareIcs(icsContent: String, title: String) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/calendar"
            putExtra(Intent.EXTRA_SUBJECT, title)
            putExtra(Intent.EXTRA_TEXT, icsContent)
        }
        runCatching {
            startActivity(Intent.createChooser(intent, "Share Calendar Event (.ics)"))
        }
    }
}
