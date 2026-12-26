package dev.tehcmanmax.saynudge.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.tehcmanmax.saynudge.audio.importer.AudioImportPolicy
import dev.tehcmanmax.saynudge.audio.importer.ImportError
import dev.tehcmanmax.saynudge.audio.importer.ShareImportIntentPolicy
import dev.tehcmanmax.saynudge.data.db.ReminderEntity
import dev.tehcmanmax.saynudge.share.shareReminderAudioAndText
import dev.tehcmanmax.saynudge.triggers.HardwareTriggerBus
import dev.tehcmanmax.saynudge.triggers.VolumeChordDetector
import dev.tehcmanmax.saynudge.ui.screens.BinScreen
import dev.tehcmanmax.saynudge.ui.screens.EditReminderDialog
import dev.tehcmanmax.saynudge.ui.screens.RemindersScreen
import dev.tehcmanmax.saynudge.ui.screens.pendingFocusAfterConsume
import dev.tehcmanmax.saynudge.ui.screens.SettingsScreen
import dev.tehcmanmax.saynudge.ui.theme.SaynudgeTheme
import dev.tehcmanmax.saynudge.ui.theme.SaynudgeThemeDefaults
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import dev.tehcmanmax.saynudge.BuildConfig
import dev.tehcmanmax.saynudge.SaynudgeApplication

internal const val ARCHIVE_TAB_LABEL = "Settled"
private const val EXTRA_OPEN_REMINDER_ID = "open_reminder_id"

private enum class MainTab(val label: String) {
    CAPTURE("Capture"),
    REMINDERS("Reminders"),
    BIN(ARCHIVE_TAB_LABEL),
    SETTINGS("Settings")
}

class HomeActivity : ComponentActivity() {

    private val viewModel: SaynudgeViewModel by viewModels()
    private val chordDetector = VolumeChordDetector()
    private val hostToken: String by lazy { "main_${System.identityHashCode(this)}" }

    private var hasMicPermissionState by mutableStateOf(false)
    private var hasCalendarPermissionState by mutableStateOf(false)
    private var isVolumeShortcutEnabledState by mutableStateOf(false)
    private var canPostNotificationsState by mutableStateOf(true)
    private var canScheduleExactAlarmsState by mutableStateOf(true)
    private var isBatteryUnrestrictedState by mutableStateOf(true)
    private var requestedRemindersTabNonce by mutableStateOf(0)
    private var requestedCaptureTabNonce by mutableStateOf(0)
    private var focusReminderIdState by mutableStateOf<Long?>(null)

    /** Storage Access Framework picker: user-granted, read-only, zero storage permissions. */
    private val importAudioLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) viewModel.importAudio(uri) }

    private val micPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> hasMicPermissionState = granted }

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
        applySaynudgeSystemBars(isLight = false)

        refreshPermissionStates()
        requestNotificationPermissionIfNeeded()

        val initialTab = if (intent?.hasExtra(EXTRA_OPEN_REMINDER_ID) == true) {
            MainTab.REMINDERS
        } else {
            MainTab.CAPTURE
        }
        if (savedInstanceState == null) {
            extractOpenReminderId(intent)?.let { focusReminderIdState = it }
        }
        handleAudioShareIntent(intent, isRestoredInstance = savedInstanceState != null)

        setContent {
            val settings by viewModel.settings.collectAsStateWithLifecycle()
            var freshNudgesNotes by remember { mutableStateOf<ReleaseNotes?>(null) }
            LaunchedEffect(Unit) {
                freshNudgesNotes = resolveFreshNudges()
            }
            var selectedTab by rememberSaveable { mutableStateOf(initialTab) }
            val activeRemindersOrNull by viewModel.activeReminders.collectAsStateWithLifecycle()
            val activeReminders = activeRemindersOrNull.orEmpty()
            val binnedReminders by viewModel.binnedReminders.collectAsStateWithLifecycle()
            val isRecording by viewModel.recorder.isRecording.collectAsStateWithLifecycle()
            val isProcessing by viewModel.isProcessing.collectAsStateWithLifecycle()
            val voiceEditState by viewModel.voiceEditState.collectAsStateWithLifecycle()
            val isTestingApi by viewModel.isTestingApi.collectAsStateWithLifecycle()
            val apiTestStatus by viewModel.apiTestStatus.collectAsStateWithLifecycle()
            val offlineDownloadState by viewModel.offlineDownloadState.collectAsStateWithLifecycle()
            val installedOfflineModels by viewModel.installedOfflineModelIds.collectAsStateWithLifecycle()
            val playingId by viewModel.playingReminderId.collectAsStateWithLifecycle()
            val calendars by viewModel.deviceCalendars.collectAsStateWithLifecycle()
            val statusMsg by viewModel.statusMessage.collectAsStateWithLifecycle()
            val clearAllSnackbar by viewModel.clearAllSnackbarEvent.collectAsStateWithLifecycle()
            val undoEvent by viewModel.undoEvent.collectAsStateWithLifecycle()
            val snackbarHostState = remember { SnackbarHostState() }
            val tabStateHolder = rememberSaveableStateHolder()
            var editingReminder by remember { mutableStateOf<ReminderEntity?>(null) }

            LaunchedEffect(requestedRemindersTabNonce) {
                if (requestedRemindersTabNonce > 0) {
                    selectedTab = MainTab.REMINDERS
                }
            }
            LaunchedEffect(requestedCaptureTabNonce) {
                if (requestedCaptureTabNonce > 0) {
                    selectedTab = MainTab.CAPTURE
                }
            }
            LaunchedEffect(settings.themePreset) {
                applySaynudgeSystemBars(isLight = settings.themePreset.isLight)
            }
            LaunchedEffect(isRecording, isProcessing, playingId) {
                setKeepScreenOn(
                    CaptureOverlayLifecyclePolicy.shouldKeepScreenOn(
                        isRecording = isRecording || voiceEditState.isRecording,
                        isProcessing = isProcessing || voiceEditState.isTranscribing,
                        isPlayingAudio = playingId != null
                    )
                )
            }
            LaunchedEffect(voiceEditState.phase) {
                setKeepScreenOn(
                    CaptureOverlayLifecyclePolicy.shouldKeepScreenOn(
                        isRecording = isRecording || voiceEditState.isRecording,
                        isProcessing = isProcessing || voiceEditState.isTranscribing,
                        isPlayingAudio = playingId != null
                    )
                )
            }
            LaunchedEffect(statusMsg) {
                statusMsg?.let {
                    snackbarHostState.showSnackbar(it)
                    viewModel.consumeStatusMessage()
                }
            }
            LaunchedEffect(undoEvent?.eventId) {
                undoEvent?.let { event ->
                    snackbarHostState.currentSnackbarData?.dismiss()
                    val result = snackbarHostState.showSnackbar(
                        message = event.message,
                        actionLabel = event.actionLabel,
                        duration = SnackbarDuration.Short
                    )
                    if (result == SnackbarResult.ActionPerformed) {
                        viewModel.undo(event)
                    }
                    viewModel.consumeUndoEvent(event.eventId)
                }
            }
            LaunchedEffect(clearAllSnackbar?.eventId) {
                clearAllSnackbar?.let { event ->
                    snackbarHostState.currentSnackbarData?.dismiss()
                    val result = snackbarHostState.showSnackbar(
                        message = event.message,
                        actionLabel = event.actionLabel,
                        duration = SnackbarDuration.Long
                    )
                    if (result == SnackbarResult.ActionPerformed) {
                        viewModel.undoClearAllActiveReminders(event.eventId)
                    } else {
                        viewModel.dismissClearAllSnackbar(event.eventId)
                    }
                }
            }
            CollectForegroundHardwareTrigger(hostToken = hostToken) {
                if (viewModel.voiceEditState.value.isBusy) return@CollectForegroundHardwareTrigger
                selectedTab = MainTab.CAPTURE
                if (hasMicPermissionState) {
                    buzzHardwareConfirmation()
                    viewModel.toggleRecordingFromHardwareTrigger()
                } else {
                    micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                }
            }

            SaynudgeTheme(preset = settings.themePreset) {
                val palette = SaynudgeThemeDefaults.palette
                Scaffold(
                    containerColor = palette.background,
                    snackbarHost = { SnackbarHost(snackbarHostState) },
                    bottomBar = {
                        NavigationBar(containerColor = palette.surface) {
                            MainTab.entries.forEach { tab ->
                                val isSelected = selectedTab == tab
                                val badgeCount = when (tab) {
                                    MainTab.REMINDERS -> activeReminders.size
                                    MainTab.BIN -> binnedReminders.size
                                    else -> 0
                                }
                                val iconScale by animateFloatAsState(
                                    targetValue = if (isSelected) 1.1f else 1.0f,
                                    animationSpec = spring(
                                        dampingRatio = Spring.DampingRatioMediumBouncy,
                                        stiffness = Spring.StiffnessMediumLow
                                    ),
                                    label = "tabScale_${tab.name}"
                                )
                                NavigationBarItem(
                                    selected = isSelected,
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
                                        val iconModifier = Modifier.scale(iconScale)
                                        if (badgeCount > 0) {
                                            val badgeStyle = navBadgeStyle(palette = palette, isSelected = isSelected)
                                            BadgedBox(
                                                badge = {
                                                    Badge(
                                                        containerColor = badgeStyle.containerColor,
                                                        contentColor = badgeStyle.contentColor,
                                                        modifier = Modifier.border(
                                                            width = 1.5.dp,
                                                            color = badgeStyle.borderColor,
                                                            shape = CircleShape
                                                        )
                                                    ) {
                                                        Text(
                                                            text = badgeCount.toString(),
                                                            fontWeight = FontWeight.Bold
                                                        )
                                                    }
                                                }
                                            ) {
                                                Icon(iconVector, contentDescription = tab.label, modifier = iconModifier)
                                            }
                                        } else {
                                            Icon(iconVector, contentDescription = tab.label, modifier = iconModifier)
                                        }
                                    },
                                    label = { Text(tab.label) }
                                )
                            }
                        }
                    }
                ) { innerPadding ->
                    AnimatedContent(
                        targetState = selectedTab,
                        transitionSpec = {
                            val movingRight = targetState.ordinal > initialState.ordinal
                            val enterOffset: (Int) -> Int = { width -> if (movingRight) width / 8 else -width / 8 }
                            val exitOffset: (Int) -> Int = { width -> if (movingRight) -width / 10 else width / 10 }
                            val enter = slideInHorizontally(
                                animationSpec = tween(durationMillis = 230, easing = FastOutSlowInEasing),
                                initialOffsetX = enterOffset
                            ) + fadeIn(
                                animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing)
                            ) + scaleIn(
                                initialScale = 0.985f,
                                animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing)
                            )
                            val exit = slideOutHorizontally(
                                animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
                                targetOffsetX = exitOffset
                            ) + fadeOut(
                                animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing)
                            )
                            (enter togetherWith exit).using(SizeTransform(clip = false))
                        },
                        label = "mainTabTransition",
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                    ) { tab ->
                        tabStateHolder.SaveableStateProvider(key = tab.name) {
                            when (tab) {
                                MainTab.CAPTURE -> SaynudgeCaptureHost(
                                    viewModel = viewModel,
                                    settings = settings,
                                    isLockScreenMode = false,
                                    hasMicPermission = hasMicPermissionState,
                                    isVolumeShortcutEnabled = isVolumeShortcutEnabledState,
                                    onRequestMicPermission = {
                                        micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                    },
                                    onOpenVolumeShortcutSettings = { openAccessibilitySettingsSafely() },
                                    onEditReminder = { editingReminder = it },
                                    onShareReminder = { reminder ->
                                        shareReminderAudioAndText(reminder, viewModel::showStatusMessage)
                                    },
                                    modifier = Modifier.fillMaxSize(),
                                    onImportAudio = ::launchAudioPicker
                                )

                                MainTab.REMINDERS -> RemindersScreen(
                                    reminders = activeReminders,
                                    resetTime = settings.resetTime,
                                    sortOrder = settings.reminderSortOrder,
                                    onSortOrderChange = viewModel::setReminderSortOrder,
                                    playingReminderId = playingId,
                                    onPlayToggle = viewModel::togglePlayback,
                                    onEdit = { editingReminder = it },
                                    onShareReminder = { reminder ->
                                        shareReminderAudioAndText(reminder, viewModel::showStatusMessage)
                                    },
                                    onShareIcs = { reminder ->
                                        shareIcs(viewModel.buildIcsForReminder(reminder), reminder.title)
                                    },
                                    onMoveToBin = viewModel::moveToBin,
                                    onDeleteForever = viewModel::deleteForever,
                                    onClearAll = viewModel::clearAllActiveReminders,
                                    remindersLoaded = activeRemindersOrNull != null,
                                    focusReminderId = focusReminderIdState,
                                    onFocusReminderConsumed = { consumedId ->
                                        focusReminderIdState = pendingFocusAfterConsume(focusReminderIdState, consumedId)
                                    },
                                    modifier = Modifier.fillMaxSize()
                                )

                                MainTab.BIN -> BinScreen(
                                    binnedReminders = binnedReminders,
                                    resetTime = settings.resetTime,
                                    playingReminderId = playingId,
                                    onPlayToggle = viewModel::togglePlayback,
                                    onRestore = viewModel::restoreFromBin,
                                    onDeleteForever = viewModel::deleteForever,
                                    onEmptyBin = viewModel::emptyBin,
                                    modifier = Modifier.fillMaxSize()
                                )

                                MainTab.SETTINGS -> SettingsScreen(
                                    settings = settings,
                                    calendars = calendars,
                                    hasCalendarPermissions = hasCalendarPermissionState,
                                    blockedOfflineRequests = viewModel.blockedOfflineRequestsCount(),
                                    isTestingApi = isTestingApi,
                                    apiTestStatus = apiTestStatus,
                                    offlineDownloadState = offlineDownloadState,
                                    installedOfflineModelIds = installedOfflineModels,
                                    isVolumeShortcutEnabled = isVolumeShortcutEnabledState,
                                    canPostNotifications = canPostNotificationsState,
                                    canScheduleExactAlarms = canScheduleExactAlarmsState,
                                    isBatteryUnrestricted = isBatteryUnrestrictedState,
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
                                    onOpenAccessibilitySettings = { openAccessibilitySettingsSafely() },
                                    onOpenNotificationSettings = { openNotificationSettingsSafely() },
                                    onOpenExactAlarmSettings = { openExactAlarmSettingsSafely() },
                                    onRequestBatteryUnrestricted = { requestIgnoreBatteryOptimizationsSafely() },
                                    onSendTestReminder = viewModel::scheduleTestReminder,
                                    onToggleCalendarSync = viewModel::setCalendarSyncEnabled,
                                    onToggleParakeetype = viewModel::setUseParakeetype,
                                    onToggleAutoStopOnSilence = viewModel::setAutoStopOnSilence,
                                    onSelectAutoStopSilence = viewModel::setAutoStopSilenceMs,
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
                                        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                                    },
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        }
                    }
                }

                freshNudgesNotes?.let { notes ->
                    FreshNudgesDialog(
                        notes = notes,
                        onDismiss = {
                            freshNudgesNotes = null
                            lifecycleScope.launch {
                                settingsRepository.setLastSeenReleaseNotesVersionCode(BuildConfig.VERSION_CODE)
                            }
                        }
                    )
                }

                editingReminder?.let { item ->
                    EditReminderDialog(
                        reminder = item,
                        onDismiss = { editingReminder = null },
                        onSave = { title, date, time ->
                            viewModel.updateReminder(item.id, title, date, time)
                        },
                        voiceEditState = voiceEditState,
                        hasMicPermission = hasMicPermissionState,
                        onRequestMicPermission = {
                            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        },
                        onToggleVoiceEdit = viewModel::toggleVoiceEdit,
                        onCancelVoiceEdit = viewModel::cancelVoiceEdit,
                        onClearVoiceEditError = viewModel::clearVoiceEditError
                    )
                }
            }
        }
    }

    private val settingsRepository by lazy { (application as SaynudgeApplication).container.settingsRepository }

    /** Notes to show once after an update, or null. Fresh installs are marked as seen silently. */
    private suspend fun resolveFreshNudges(): ReleaseNotes? {
        val currentCode = BuildConfig.VERSION_CODE
        val lastSeen = settingsRepository.lastSeenReleaseNotesVersionCode()
        val isUpdatedInstall = runCatching {
            val info = packageManager.getPackageInfo(packageName, 0)
            info.lastUpdateTime > info.firstInstallTime
        }.getOrDefault(false)
        val notes = FreshNudges.notesFor(BuildConfig.VERSION_NAME)
        if (notes == null || !FreshNudges.shouldShow(lastSeen, currentCode, isUpdatedInstall)) {
            if (lastSeen == null || lastSeen < currentCode) {
                settingsRepository.setLastSeenReleaseNotesVersionCode(currentCode)
            }
            return null
        }
        return notes
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.hasExtra(EXTRA_OPEN_REMINDER_ID)) {
            extractOpenReminderId(intent)?.let { focusReminderIdState = it }
            requestedRemindersTabNonce++
        }
        if (handleAudioShareIntent(intent, isRestoredInstance = false)) {
            requestedCaptureTabNonce++
        }
    }

    private fun extractOpenReminderId(intent: Intent?): Long? {
        if (intent == null) return null
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return null
        return intent.getLongExtra(EXTRA_OPEN_REMINDER_ID, -1L).takeIf { it > 0L }
    }

    private fun launchAudioPicker() {
        runCatching { importAudioLauncher.launch(AudioImportPolicy.PICKER_MIME_TYPES) }
            .onFailure { viewModel.showStatusMessage("No file picker available on this device.") }
    }

    /**
     * Starts exactly one import for an `ACTION_SEND` audio share. Rotation / process recreation
     * (restored instance), relaunch from Recents and already-consumed intents are ignored.
     * Returns true when the intent was a share handled here (Capture tab should be shown).
     */
    private fun handleAudioShareIntent(intent: Intent?, isRestoredInstance: Boolean): Boolean {
        if (intent == null) return false
        val shouldImport = ShareImportIntentPolicy.shouldImport(
            action = intent.action,
            mimeType = intent.type,
            isRestoredInstance = isRestoredInstance,
            launchedFromHistory = intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0,
            alreadyConsumed = intent.getBooleanExtra(ShareImportIntentPolicy.EXTRA_CONSUMED, false)
        )
        if (!shouldImport) return false
        intent.putExtra(ShareImportIntentPolicy.EXTRA_CONSUMED, true)

        val uri = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
        if (uri == null) {
            viewModel.showStatusMessage(ImportError.UNREADABLE.message)
        } else {
            viewModel.importAudio(uri)
        }
        return true
    }

    override fun onResume() {
        super.onResume()
        HardwareTriggerBus.onHostResumed(hostToken)
        refreshPermissionStates()
        if (hasCalendarPermissionState) viewModel.reconcileCalendar()
        val voiceEdit = viewModel.voiceEditState.value
        setKeepScreenOn(
            CaptureOverlayLifecyclePolicy.shouldKeepScreenOn(
                isRecording = viewModel.recorder.isRecording.value || voiceEdit.isRecording,
                isProcessing = viewModel.isProcessing.value || voiceEdit.isTranscribing,
                isPlayingAudio = viewModel.playingReminderId.value != null
            )
        )
    }

    override fun onPause() {
        HardwareTriggerBus.onHostPaused(hostToken)
        chordDetector.reset()
        super.onPause()
    }

    override fun onStop() {
        // Never leave the microphone recording in the background when leaving the app or locking screen.
        viewModel.cancelVoiceEdit()
        viewModel.stopRecordingIfActiveOnBackground()
        setKeepScreenOn(false)
        if (!isChangingConfigurations) syncLauncherIconWithTheme()
        super.onStop()
    }

    /**
     * Matches the home-screen icon to the chosen theme. Done when leaving the app (not on theme
     * tap) because switching the launcher alias can close the task it was launched from.
     */
    private fun syncLauncherIconWithTheme() {
        val container = (application as SaynudgeApplication).container
        val appContext = applicationContext
        container.appScope.launch(Dispatchers.IO) {
            runCatching {
                LauncherIconSwitcher.apply(appContext, container.settingsRepository.currentSettings().themePreset)
            }
        }
    }

    override fun onDestroy() {
        HardwareTriggerBus.onHostPaused(hostToken)
        if (!isChangingConfigurations && !HardwareTriggerBus.isCaptureForeground()) {
            viewModel.releaseMicrophoneImmediate()
        }
        super.onDestroy()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val now = SystemClock.elapsedRealtime()
        if (chordDetector.onKeyEvent(event.keyCode, event.action, event.repeatCount, now)) {
            HardwareTriggerBus.tryEmitToggle(now)
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private fun refreshPermissionStates() {
        hasMicPermissionState = hasRecordAudioPermission()
        hasCalendarPermissionState = viewModel.hasCalendarPermissions()
        isVolumeShortcutEnabledState = HardwareTriggerBus.isVolumeAccessibilityServiceEnabled(this)
        canPostNotificationsState = viewModel.canPostNotifications()
        canScheduleExactAlarmsState = viewModel.canScheduleExactAlarms()
        isBatteryUnrestrictedState = viewModel.isIgnoringBatteryOptimizations()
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
        runCatching { startActivity(Intent.createChooser(intent, "Share Calendar Event (.ics)")) }
    }
}
