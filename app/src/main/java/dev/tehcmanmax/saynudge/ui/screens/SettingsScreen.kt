package dev.tehcmanmax.saynudge.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PrivacyTip
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import dev.tehcmanmax.saynudge.ai.OfflineModelDownloadState
import dev.tehcmanmax.saynudge.ai.OnDeviceOfflineEngine
import android.os.Build
import androidx.compose.ui.platform.LocalContext
import dev.tehcmanmax.saynudge.domain.AiProviderType
import dev.tehcmanmax.saynudge.domain.AppSettings
import dev.tehcmanmax.saynudge.domain.AppThemePreset
import dev.tehcmanmax.saynudge.domain.AutoStopSilence
import dev.tehcmanmax.saynudge.domain.DeviceCalendar
import dev.tehcmanmax.saynudge.domain.OfflineModelOption
import dev.tehcmanmax.saynudge.domain.ReminderLifecyclePolicy
import dev.tehcmanmax.saynudge.ui.theme.SaynudgeThemeDefaults
import dev.tehcmanmax.saynudge.ui.theme.paletteForPreset

/** Parakeetype by Christian Schabesberger (theScrabi), the voice-typing app Saynudge can hand audio to. */
private const val PARAKEETYPE_GITHUB_URL = "https://github.com/theScrabi/Parakeetype"

/** The author's GitHub profile, linked from the footer at the very end of Settings. */
internal const val AUTHOR_GITHUB_URL = "https://github.com/tehcmanmax"
internal const val AUTHOR_CREDIT_LABEL = "Made by tehcmanmax"

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    settings: AppSettings,
    calendars: List<DeviceCalendar>,
    hasCalendarPermissions: Boolean,
    blockedOfflineRequests: Int,
    isTestingApi: Boolean,
    apiTestStatus: String?,
    offlineDownloadState: OfflineModelDownloadState,
    installedOfflineModelIds: Set<String>,
    isVolumeShortcutEnabled: Boolean,
    canPostNotifications: Boolean,
    canScheduleExactAlarms: Boolean,
    isBatteryUnrestricted: Boolean,
    onToggleOfflineMode: (Boolean) -> Unit,
    onSelectThemePreset: (AppThemePreset) -> Unit,
    onSetDailyResetTime: (Int, Int) -> Unit,
    onSelectAiProvider: (AiProviderType) -> Unit,
    onSaveGroqKey: (String) -> Unit,
    onSaveGeminiConfig: (String, String) -> Unit,
    onSaveCustomEndpoint: (String, String, String, String) -> Unit,
    onTestActiveProvider: () -> Unit,
    onDownloadOfflineModel: (OfflineModelOption) -> Unit,
    onSelectOfflineModel: (OfflineModelOption) -> Unit,
    onDeleteOfflineModel: (OfflineModelOption) -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onOpenExactAlarmSettings: () -> Unit,
    onRequestBatteryUnrestricted: () -> Unit,
    onSendTestReminder: () -> Unit,
    onToggleCalendarSync: (Boolean) -> Unit,
    onToggleParakeetype: (Boolean) -> Unit,
    onToggleAutoStopOnSilence: (Boolean) -> Unit,
    onSelectAutoStopSilence: (Long) -> Unit,
    onRequestCalendarPermissions: () -> Unit,
    onRefreshCalendars: () -> Unit,
    onSelectCalendar: (DeviceCalendar) -> Unit,
    onRunLifecycleSweepNow: () -> Unit,
    onOpenUrl: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = SaynudgeThemeDefaults.palette
    val resetLabel = ReminderLifecyclePolicy.formatResetTime(settings.resetTime)

    var groqKeyDraft by remember(settings.groqApiKey) { mutableStateOf(settings.groqApiKey) }
    var geminiKeyDraft by remember(settings.geminiApiKey) { mutableStateOf(settings.geminiApiKey) }
    var geminiModelDraft by remember(settings.geminiModel) { mutableStateOf(settings.geminiModel) }
    var customUrlDraft by remember(settings.customBaseUrl) { mutableStateOf(settings.customBaseUrl) }
    var customKeyDraft by remember(settings.customApiKey) { mutableStateOf(settings.customApiKey) }
    var customSttDraft by remember(settings.customSttModel) { mutableStateOf(settings.customSttModel) }
    var customLlmDraft by remember(settings.customLlmModel) { mutableStateOf(settings.customLlmModel) }
    var showResetTimePicker by remember { mutableStateOf(false) }

    LaunchedEffect(settings.calendarSyncEnabled, hasCalendarPermissions) {
        if (settings.calendarSyncEnabled && hasCalendarPermissions) {
            onRefreshCalendars()
        }
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(palette.background),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item(key = "header") {
            Text(
                text = "Settings",
                style = MaterialTheme.typography.headlineMedium,
                color = palette.textPrimary
            )
        }

        // 1. Appearance & Multi-Theme Picker (Default: Amethyst Purple)
        item(key = "theme") {
            SectionCard(
                title = "Appearance & Theme",
                icon = Icons.Rounded.Palette,
                accent = palette.accent
            ) {
            Text(
                text = "Choose your preferred color palette. Amethyst Purple is the default. The app icon switches to match when you leave the app.",
                style = MaterialTheme.typography.bodyMedium,
                color = palette.textSecondary
            )
            Spacer(modifier = Modifier.height(10.dp))

            val presets = AppThemePreset.entries
            presets.chunked(2).forEach { rowPresets ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    rowPresets.forEach { preset ->
                        val preview = paletteForPreset(preset)
                        val selected = settings.themePreset == preset
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(14.dp))
                                .background(
                                    if (selected) palette.accentSoft else palette.surfaceVariant
                                )
                                .border(
                                    width = if (selected) 1.8.dp else 1.dp,
                                    color = if (selected) palette.accent else palette.border,
                                    shape = RoundedCornerShape(14.dp)
                                )
                                .clickable { onSelectThemePreset(preset) }
                                .padding(horizontal = 10.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(22.dp)
                                    .clip(CircleShape)
                                    .background(preview.background)
                                    .border(2.dp, preview.accent, CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(10.dp)
                                        .clip(CircleShape)
                                        .background(preview.accent)
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = preset.displayName,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                color = palette.textPrimary,
                                maxLines = 1
                            )
                        }
                    }
                    if (rowPresets.size == 1) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
            }
        }

        // 2. Customizable Daily Reset Time
        item(key = "reset_time") {
            SectionCard(
                title = "Daily Reset Time",
                icon = Icons.Rounded.Schedule,
                accent = palette.secondary
            ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Moves expired reminders to Archive at $resetLabel",
                        style = MaterialTheme.typography.titleMedium,
                        color = palette.textPrimary
                    )
                    Text(
                        text = "New logical day begins at $resetLabel. Set any custom time below.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.textSecondary
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                Button(
                    onClick = { showResetTimePicker = true },
                    colors = ButtonDefaults.buttonColors(containerColor = palette.accent)
                ) {
                    Text(resetLabel, color = palette.onAccent, fontWeight = FontWeight.Bold)
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val quickPresets = listOf(0 to 0, 2 to 0, 4 to 0, 6 to 0, 23 to 0)
                val isPresetTime = quickPresets.any { (h, m) ->
                    settings.resetHour == h && settings.resetMinute == m
                }
                quickPresets.forEach { (h, m) ->
                    val label = "%02d:%02d".format(h, m)
                    ThemedFilterChip(
                        label = label,
                        selected = settings.resetHour == h && settings.resetMinute == m,
                        onClick = { onSetDailyResetTime(h, m) }
                    )
                }
                ThemedFilterChip(
                    label = if (isPresetTime) "Custom…" else "Custom · $resetLabel",
                    selected = !isPresetTime,
                    onClick = { showResetTimePicker = true }
                )
            }
            }
        }

        // 3. Connection Mode (Online default / Offline — shared animated theme styling)
        item(key = "connection") {
            SectionCard(
                title = "Connection",
                icon = Icons.Rounded.WifiOff,
                accent = palette.accent
            ) {
            val isOnline = !settings.offlineMode
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(palette.surfaceVariant)
                        .border(1.dp, palette.border, RoundedCornerShape(12.dp))
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    AnimatedModeSegment(
                        label = "Online",
                        selected = isOnline,
                        onClick = { if (!isOnline) onToggleOfflineMode(false) },
                        modifier = Modifier.weight(1f)
                    )
                    AnimatedModeSegment(
                        label = "Offline",
                        selected = !isOnline,
                        onClick = { if (isOnline) onToggleOfflineMode(true) },
                        modifier = Modifier.weight(1f)
                    )
                }

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = if (settings.offlineMode) {
                    "Offline: all outbound HTTP requests are strictly blocked; transcription runs locally on-device."
                } else {
                    "Online (default): allows requests to your chosen AI speech provider."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = palette.textSecondary
            )

            if (blockedOfflineRequests > 0) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Blocked $blockedOfflineRequests outbound attempt(s) in this session.",
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.textSecondary
                )
            }
            }
        }

        // 4. Free & Generous AI Speech Recognition Provider (Collapsible to reduce visual noise)
        item(key = "ai_provider") {
            val aiBadge = when (settings.aiProvider) {
                AiProviderType.GROQ_FREE -> if (settings.groqApiKey.isNotBlank()) "Groq ✓" else "Groq"
                AiProviderType.GEMINI_FREE -> if (settings.geminiApiKey.isNotBlank()) "Gemini ✓" else "Gemini"
                AiProviderType.CUSTOM_OPENAI -> "Custom"
                AiProviderType.OFFLINE_ONLY -> "Offline"
            }
            ExpandableSectionCard(
                title = "Speech AI Provider",
                icon = Icons.Rounded.PrivacyTip,
                accent = palette.accent,
                statusBadge = aiBadge,
                initiallyExpanded = false
            ) {
            AiProviderType.entries.forEach { provider ->
                val selected = settings.aiProvider == provider
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { onSelectAiProvider(provider) }
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(
                        selected = selected,
                        onClick = { onSelectAiProvider(provider) }
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = provider.displayName,
                            style = MaterialTheme.typography.titleMedium,
                            color = palette.textPrimary
                        )
                        Text(
                            text = provider.subtitle,
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.textSecondary
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            when (settings.aiProvider) {
                AiProviderType.GROQ_FREE -> {
                    OutlinedTextField(
                        value = groqKeyDraft,
                        onValueChange = { groqKeyDraft = it },
                        label = { Text("Groq Free API Key (gsk_...)") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(onClick = { onOpenUrl("https://console.groq.com/keys") }) {
                            Text("Get free key")
                            Spacer(modifier = Modifier.width(4.dp))
                            Icon(Icons.AutoMirrored.Rounded.OpenInNew, null, modifier = Modifier.size(14.dp))
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                enabled = !isTestingApi,
                                onClick = {
                                    onSaveGroqKey(groqKeyDraft)
                                    onTestActiveProvider()
                                }
                            ) {
                                Text(if (isTestingApi) "Testing…" else "Test")
                            }
                            Button(
                                onClick = { onSaveGroqKey(groqKeyDraft) },
                                colors = ButtonDefaults.buttonColors(containerColor = palette.accent)
                            ) {
                                Text("Save", color = palette.onAccent)
                            }
                        }
                    }
                }

                AiProviderType.GEMINI_FREE -> {
                    OutlinedTextField(
                        value = geminiKeyDraft,
                        onValueChange = { geminiKeyDraft = it },
                        label = { Text("Google AI Studio Free Key (AIza...)") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = geminiModelDraft,
                        onValueChange = { geminiModelDraft = it },
                        label = { Text("Model (leave blank for Auto-Detect)") },
                        placeholder = { Text("Auto-detects best active Flash model") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(onClick = { onOpenUrl("https://aistudio.google.com/apikey") }) {
                            Text("Get free key")
                            Spacer(modifier = Modifier.width(4.dp))
                            Icon(Icons.AutoMirrored.Rounded.OpenInNew, null, modifier = Modifier.size(14.dp))
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                enabled = !isTestingApi,
                                onClick = {
                                    onSaveGeminiConfig(geminiKeyDraft, geminiModelDraft)
                                    onTestActiveProvider()
                                }
                            ) {
                                Text(if (isTestingApi) "Testing…" else "Test Key")
                            }
                            Button(
                                onClick = { onSaveGeminiConfig(geminiKeyDraft, geminiModelDraft) },
                                colors = ButtonDefaults.buttonColors(containerColor = palette.accent)
                            ) {
                                Text("Save", color = palette.onAccent)
                            }
                        }
                    }
                }

                AiProviderType.CUSTOM_OPENAI -> {
                    OutlinedTextField(
                        value = customUrlDraft,
                        onValueChange = { customUrlDraft = it },
                        label = { Text("Base URL (e.g. https://your-host/v1)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = customKeyDraft,
                        onValueChange = { customKeyDraft = it },
                        label = { Text("API Key (optional for self-hosted)") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = customSttDraft,
                            onValueChange = { customSttDraft = it },
                            label = { Text("STT Model") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = customLlmDraft,
                            onValueChange = { customLlmDraft = it },
                            label = { Text("LLM Model") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        OutlinedButton(
                            enabled = !isTestingApi,
                            onClick = {
                                onSaveCustomEndpoint(customUrlDraft, customKeyDraft, customSttDraft, customLlmDraft)
                                onTestActiveProvider()
                            }
                        ) {
                            Text(if (isTestingApi) "Testing…" else "Test")
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Button(
                            onClick = {
                                onSaveCustomEndpoint(customUrlDraft, customKeyDraft, customSttDraft, customLlmDraft)
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = palette.accent)
                        ) {
                            Text("Save Endpoint", color = palette.onAccent)
                        }
                    }
                }

                AiProviderType.OFFLINE_ONLY -> {
                    Text(
                        text = "Runs 100% locally using your downloaded offline model below (Parakeet, Whisper, Moonshine, SenseVoice, or Vosk) plus Saynudge's local date parser.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.textSecondary
                    )
                }
            }

            apiTestStatus?.let { status ->
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = status,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (status.startsWith("Connected")) palette.success else palette.danger
                )
            }
            }
        }

        // 5. Offline Speech Recognition Models (Unified Sherpa-ONNX Neural ASR)
        item(key = "offline_models") {
            val installedCount = installedOfflineModelIds.size
            val offlineBadge = if (installedCount > 0) "$installedCount ready ✓" else "Download"
            ExpandableSectionCard(
                title = "Offline Speech Models",
                icon = Icons.Rounded.RecordVoiceOver,
                accent = palette.success,
                statusBadge = offlineBadge,
                initiallyExpanded = false
            ) {
                Text(
                    text = "Download a modern neural model once for 100% offline transcription with punctuation and zero Google Services. Start with Moonshine v2 Tiny (~29 MB) for instant English or Whisper / Parakeet v3 for multilingual.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.textSecondary
                )
                Spacer(modifier = Modifier.height(10.dp))

                val context = LocalContext.current
                val parakeetypeUsable = remember {
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                        OnDeviceOfflineEngine.isParakeetypeInstalled(context)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Use Parakeetype app",
                            style = MaterialTheme.typography.titleMedium,
                            color = palette.textPrimary
                        )
                        Text(
                            text = if (parakeetypeUsable) {
                                "Transcribe with the installed Parakeetype app and its already-loaded model, so no second copy sits in RAM. Falls back to the model selected below."
                            } else {
                                "Needs the Parakeetype app installed and Android 13+."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.textSecondary
                        )
                        TextButton(
                            onClick = { onOpenUrl(PARAKEETYPE_GITHUB_URL) },
                            contentPadding = PaddingValues(horizontal = 0.dp, vertical = 4.dp)
                        ) {
                            Text("Learn more about Parakeetype")
                            Spacer(modifier = Modifier.width(4.dp))
                            Icon(Icons.AutoMirrored.Rounded.OpenInNew, null, modifier = Modifier.size(15.dp))
                        }
                    }
                    Switch(
                        checked = settings.useParakeetype && parakeetypeUsable,
                        enabled = parakeetypeUsable,
                        onCheckedChange = onToggleParakeetype
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))

                OfflineModelOption.entries.forEach { option ->
                    OfflineModelRow(
                        option = option,
                        isInstalled = installedOfflineModelIds.contains(option.id),
                        isSelected = settings.offlineVoskModelId == option.id,
                        downloadState = offlineDownloadState,
                        onDownload = { onDownloadOfflineModel(option) },
                        onSelect = { onSelectOfflineModel(option) },
                        onDelete = { onDeleteOfflineModel(option) }
                    )
                }
            }
        }

        // 5b. De-Googled Reminder Delivery & Reliability
        item(key = "reminder_delivery") {
            val allReady = canPostNotifications && canScheduleExactAlarms && isBatteryUnrestricted
            ExpandableSectionCard(
                title = "Reminder Delivery",
                icon = Icons.Rounded.NotificationsActive,
                accent = palette.accent,
                statusBadge = if (allReady) "Ready ✓" else "Check",
                initiallyExpanded = !allReady
            ) {
                Text(
                    text = "Saynudge uses native Android exact alarms so reminders wake the phone on time without Google Play Services or a persistent background app.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.textSecondary
                )
                Spacer(modifier = Modifier.height(10.dp))

                ReliabilityStatusRow(
                    label = "Notifications",
                    ready = canPostNotifications,
                    actionLabel = "Allow",
                    onAction = onOpenNotificationSettings
                )
                ReliabilityStatusRow(
                    label = "Exact Alarms",
                    ready = canScheduleExactAlarms,
                    actionLabel = "Enable",
                    onAction = onOpenExactAlarmSettings
                )
                ReliabilityStatusRow(
                    label = "Unrestricted Battery (Doze)",
                    ready = isBatteryUnrestricted,
                    actionLabel = "Allow",
                    onAction = onRequestBatteryUnrestricted
                )

                Spacer(modifier = Modifier.height(10.dp))
                OutlinedButton(
                    onClick = onSendTestReminder,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Rounded.NotificationsActive, null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Send Test Reminder (fires in 5s)")
                }
            }
        }

        // 5c. Opt-in: finish the recording on its own after a pause
        item(key = "auto_stop_silence") {
            SectionCard(
                title = "Recording",
                icon = Icons.Rounded.Mic,
                accent = palette.secondary
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = AUTO_STOP_SILENCE_TITLE,
                            style = MaterialTheme.typography.titleMedium,
                            color = palette.textPrimary
                        )
                        Text(
                            text = AUTO_STOP_SILENCE_DESCRIPTION,
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.textSecondary
                        )
                    }
                    Switch(
                        checked = settings.autoStopOnSilence,
                        onCheckedChange = onToggleAutoStopOnSilence
                    )
                }
                if (settings.autoStopOnSilence) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "Pause before finishing",
                        style = MaterialTheme.typography.labelLarge,
                        color = palette.textPrimary
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        AutoStopSilence.OPTIONS_MS.forEach { ms ->
                            ThemedFilterChip(
                                label = AutoStopSilence.label(ms),
                                selected = settings.autoStopSilenceMs == ms,
                                onClick = { onSelectAutoStopSilence(ms) }
                            )
                        }
                    }
                }
            }
        }

        // 6. Hardware Volume Up + Volume Down Capture Trigger
        item(key = "volume_trigger") {
            ExpandableSectionCard(
                title = "Lock-Screen Trigger",
                icon = Icons.Rounded.Lock,
                accent = palette.secondary,
                statusBadge = if (isVolumeShortcutEnabled) "Enabled ✓" else "Setup",
                initiallyExpanded = !isVolumeShortcutEnabled
            ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Lock-Screen Hardware Shortcut",
                    style = MaterialTheme.typography.titleMedium,
                    color = palette.textPrimary
                )
                Text(
                    text = if (isVolumeShortcutEnabled) "Enabled ✓" else "Not enabled",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = if (isVolumeShortcutEnabled) palette.success else palette.accent
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = "Press Volume Up + Volume Down together to start recording directly over your lock screen—or even wake the screen when locked and turned off (automatically yielding while music or media is playing). Press Volume Up + Volume Down again (or tap ×) to stop and transcribe.\n\nPrivacy note: Saynudge Volume Shortcut declares canRetrieveWindowContent=\"false\" so Android strictly prevents it from reading screen content.",
                style = MaterialTheme.typography.bodyMedium,
                color = palette.textSecondary
            )

            Spacer(modifier = Modifier.height(12.dp))

            Button(
                onClick = onOpenAccessibilitySettings,
                colors = ButtonDefaults.buttonColors(containerColor = palette.accent),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = if (isVolumeShortcutEnabled) "Manage Volume Shortcut in Accessibility" else "Enable Volume Shortcut in Accessibility",
                    color = palette.onAccent
                )
            }
            }
        }

        // 7. Optional Calendar & DAVx5 Sync
        item(key = "calendar_sync") {
            ExpandableSectionCard(
                title = "Calendar & DAVx5",
                icon = Icons.Rounded.CalendarMonth,
                accent = palette.success,
                statusBadge = if (settings.calendarSyncEnabled) "On ✓" else "Off",
                initiallyExpanded = false
            ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Sync Reminders to Calendar (DAVx5)",
                        style = MaterialTheme.typography.titleMedium,
                        color = palette.textPrimary
                    )
                    Text(
                        text = "Opt-in only. Writes to Android's native Calendar Provider so DAVx5 syncs automatically via CalDAV.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.textSecondary
                    )
                }
                Switch(
                    checked = settings.calendarSyncEnabled,
                    onCheckedChange = { enabled ->
                        if (enabled && !hasCalendarPermissions) {
                            onRequestCalendarPermissions()
                        } else {
                            onToggleCalendarSync(enabled)
                        }
                    }
                )
            }

            if (settings.calendarSyncEnabled) {
                Spacer(modifier = Modifier.height(10.dp))
                if (!hasCalendarPermissions) {
                    Button(
                        onClick = onRequestCalendarPermissions,
                        colors = ButtonDefaults.buttonColors(containerColor = palette.accent)
                    ) {
                        Text("Grant Calendar Permission", color = palette.onAccent)
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = if (settings.selectedCalendarName.isNotBlank()) {
                                "Selected: ${settings.selectedCalendarName}"
                            } else {
                                "Pick a DAVx5 or device calendar:"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.success
                        )
                        TextButton(onClick = onRefreshCalendars) {
                            Icon(Icons.Rounded.Refresh, null, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Refresh")
                        }
                    }

                    if (calendars.isEmpty()) {
                        Text(
                            text = "No writable calendars found. Configure a CalDAV account in DAVx5 or add a local calendar, then tap Refresh.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.textSecondary
                        )
                    } else {
                        calendars.forEach { cal ->
                            val isSelected = settings.selectedCalendarId == cal.id
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { onSelectCalendar(cal) }
                                    .padding(vertical = 6.dp, horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(
                                    selected = isSelected,
                                    onClick = { onSelectCalendar(cal) }
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            text = cal.displayName,
                                            style = MaterialTheme.typography.bodyLarge,
                                            color = palette.textPrimary,
                                            fontWeight = FontWeight.Medium
                                        )
                                        if (cal.isDavx5) {
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text(
                                                text = "DAVx5",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = palette.success,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }
                                    Text(
                                        text = cal.accountName.ifBlank { cal.accountType },
                                        style = MaterialTheme.typography.labelMedium,
                                        color = palette.textSecondary
                                    )
                                }
                            }
                        }
                    }
                }
            }
            }
        }

        // 8. Daily Reset & Privacy Audit
        item(key = "privacy_audit") {
            ExpandableSectionCard(
                title = "Privacy & Reset",
                icon = Icons.Rounded.Security,
                accent = palette.secondary,
                statusBadge = "GPL-3.0",
                initiallyExpanded = false
            ) {
            PrivacyBullet("New day starts at $resetLabel local time; expired reminders & voice clips move to Archive.")
            PrivacyBullet("Items in Archive are permanently deleted (text + audio files) after 30 days.")
            PrivacyBullet("Zero analytics, zero telemetry, zero ads, no camera / location / contacts permissions.")
            PrivacyBullet("Open-source GPL-3.0-or-later software hosted on GitHub.")

            Spacer(modifier = Modifier.height(10.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = onRunLifecycleSweepNow,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Rounded.Schedule, null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Run Reset Check")
                }
                OutlinedButton(
                    onClick = { onOpenUrl("https://github.com/tehcmanmax/saynudge") },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("GitHub Repo")
                    Spacer(modifier = Modifier.width(4.dp))
                    Icon(Icons.AutoMirrored.Rounded.OpenInNew, null, modifier = Modifier.size(15.dp))
                }
            }
            TextButton(
                onClick = { onOpenUrl("https://tehcmanmax.github.io/saynudge/") },
                modifier = Modifier.align(Alignment.CenterHorizontally)
            ) {
                Text("Visit Saynudge Landing Page")
            }
            }
        }

        // 9. Author credit: the last thing in Settings, a quiet footer rather than another card.
        item(key = "author_credit") {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp)
            ) {
                TextButton(
                    onClick = { onOpenUrl(AUTHOR_GITHUB_URL) },
                    modifier = Modifier.semantics {
                        contentDescription = "$AUTHOR_CREDIT_LABEL, opens GitHub"
                    }
                ) {
                    Text(
                        text = AUTHOR_CREDIT_LABEL,
                        style = MaterialTheme.typography.labelLarge,
                        color = palette.textSecondary
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Icon(
                        Icons.AutoMirrored.Rounded.OpenInNew,
                        null,
                        tint = palette.textSecondary,
                        modifier = Modifier.size(14.dp)
                    )
                }
                Text(
                    text = "github.com/tehcmanmax",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.textSecondary.copy(alpha = 0.7f)
                )
            }
        }

        item(key = "bottom_spacer") {
            Spacer(modifier = Modifier.height(16.dp))
        }
    }

    if (showResetTimePicker) {
        val timePickerState = rememberTimePickerState(
            initialHour = settings.resetHour,
            initialMinute = settings.resetMinute,
            is24Hour = true
        )
        AlertDialog(
            onDismissRequest = { showResetTimePicker = false },
            containerColor = palette.surface,
            title = {
                Text(
                    text = "Set Daily Reset Time",
                    color = palette.textPrimary
                )
            },
            text = {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "Expired reminders and voice clips move to Archive at this time every day.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.textSecondary
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    TimePicker(state = timePickerState)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    onSetDailyResetTime(timePickerState.hour, timePickerState.minute)
                    showResetTimePicker = false
                }) {
                    Text("Save Time", color = palette.accent, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetTimePicker = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun ExpandableSectionCard(
    title: String,
    icon: ImageVector,
    accent: Color,
    statusBadge: String,
    initiallyExpanded: Boolean,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit
) {
    val palette = SaynudgeThemeDefaults.palette
    var expanded by remember { mutableStateOf(initiallyExpanded) }
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = tween(durationMillis = 200),
        label = "expandChevron_$title"
    )

    Card(
        colors = CardDefaults.cardColors(containerColor = palette.surface),
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, palette.border.copy(alpha = 0.75f), RoundedCornerShape(20.dp))
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { expanded = !expanded }
                    .padding(vertical = 2.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = palette.textPrimary,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = statusBadge,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (statusBadge.contains("✓")) palette.success else palette.textSecondary
                )
                Spacer(modifier = Modifier.width(6.dp))
                Icon(
                    imageVector = Icons.Rounded.ExpandMore,
                    contentDescription = if (expanded) "Collapse" else "Expand",
                    tint = palette.textSecondary,
                    modifier = Modifier
                        .size(20.dp)
                        .rotate(chevronRotation)
                )
            }

            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically(tween(200)) + fadeIn(tween(180)),
                exit = shrinkVertically(tween(180)) + fadeOut(tween(140))
            ) {
                Column {
                    Spacer(modifier = Modifier.height(12.dp))
                    content()
                }
            }
        }
    }
}

@Composable
private fun SectionCard(
    title: String,
    icon: ImageVector,
    accent: Color,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit
) {
    val palette = SaynudgeThemeDefaults.palette
    Card(
        colors = CardDefaults.cardColors(containerColor = palette.surface),
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, palette.border, RoundedCornerShape(20.dp))
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    color = palette.textPrimary
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
            content()
        }
    }
}

/** FilterChip tinted with the active theme palette instead of Material's default gray. */
@Composable
private fun ThemedFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val palette = SaynudgeThemeDefaults.palette
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = {
            Text(
                text = label,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
            )
        },
        colors = FilterChipDefaults.filterChipColors(
            containerColor = palette.surfaceVariant,
            labelColor = palette.textSecondary,
            selectedContainerColor = palette.accentSoft,
            selectedLabelColor = palette.accent
        ),
        border = FilterChipDefaults.filterChipBorder(
            enabled = true,
            selected = selected,
            borderColor = palette.border,
            selectedBorderColor = palette.accent,
            borderWidth = 1.dp,
            selectedBorderWidth = 1.8.dp
        )
    )
}

@Composable
private fun AnimatedModeSegment(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = SaynudgeThemeDefaults.palette
    val bgColor by animateColorAsState(
        targetValue = if (selected) palette.accentSoft else Color.Transparent,
        animationSpec = tween(durationMillis = 220),
        label = "connBg_$label"
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) palette.accent else Color.Transparent,
        animationSpec = tween(durationMillis = 220),
        label = "connBorder_$label"
    )
    val textColor by animateColorAsState(
        targetValue = if (selected) palette.accent else palette.textSecondary,
        animationSpec = tween(durationMillis = 220),
        label = "connText_$label"
    )
    val scale by animateFloatAsState(
        targetValue = if (selected) 1f else 0.97f,
        animationSpec = tween(durationMillis = 180),
        label = "connScale_$label"
    )

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .scale(scale)
            .clip(RoundedCornerShape(9.dp))
            .background(bgColor)
            .border(
                width = 1.dp,
                color = borderColor,
                shape = RoundedCornerShape(9.dp)
            )
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = textColor
        )
    }
}

@Composable
private fun OfflineModelRow(
    option: OfflineModelOption,
    isInstalled: Boolean,
    isSelected: Boolean,
    downloadState: OfflineModelDownloadState,
    onDownload: () -> Unit,
    onSelect: () -> Unit,
    onDelete: () -> Unit
) {
    val palette = SaynudgeThemeDefaults.palette
    val isDownloading = downloadState.downloadingModelId == option.id

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(palette.surfaceVariant)
            .border(
                width = 1.dp,
                color = if (isInstalled && isSelected) palette.success else palette.border,
                shape = RoundedCornerShape(12.dp)
            )
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = option.displayName,
                    style = MaterialTheme.typography.titleMedium,
                    color = palette.textPrimary
                )
                Text(
                    text = when {
                        isDownloading -> "Downloading… ${downloadState.progressPercent}%"
                        isInstalled && isSelected -> "${option.sizeLabel} • Installed & Active"
                        isInstalled -> "${option.sizeLabel} • Installed"
                        else -> "${option.sizeLabel} • ${option.qualityTag}"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = if (isInstalled && isSelected) palette.success else palette.textSecondary
                )
            }

            if (isInstalled) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (!isSelected) {
                        TextButton(onClick = onSelect) {
                            Text("Use", color = palette.accent)
                        }
                    }
                    IconButton(onClick = onDelete) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = "Delete offline model",
                            tint = palette.danger
                        )
                    }
                }
            } else {
                OutlinedButton(
                    enabled = downloadState.downloadingModelId == null,
                    onClick = onDownload
                ) {
                    Icon(Icons.Rounded.Download, null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(if (isDownloading) "${downloadState.progressPercent}%" else "Download")
                }
            }
        }

        if (isDownloading) {
            Spacer(modifier = Modifier.height(6.dp))
            LinearProgressIndicator(
                progress = { downloadState.progressPercent / 100f },
                modifier = Modifier.fillMaxWidth(),
                color = palette.accent,
                trackColor = palette.border
            )
        }
    }
}

@Composable
private fun ReliabilityStatusRow(
    label: String,
    ready: Boolean,
    actionLabel: String,
    onAction: () -> Unit
) {
    val palette = SaynudgeThemeDefaults.palette
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = palette.textPrimary
        )
        if (ready) {
            Text(
                text = "Ready ✓",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = palette.success
            )
        } else {
            TextButton(onClick = onAction) {
                Text(actionLabel, color = palette.accent, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun PrivacyBullet(text: String) {
    val palette = SaynudgeThemeDefaults.palette
    Row(
        modifier = Modifier.padding(vertical = 3.dp),
        verticalAlignment = Alignment.Top
    ) {
        Icon(
            imageVector = Icons.Rounded.CheckCircle,
            contentDescription = null,
            tint = palette.success,
            modifier = Modifier
                .padding(top = 2.dp)
                .size(15.dp)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = palette.textSecondary
        )
    }
}

internal const val AUTO_STOP_SILENCE_TITLE = "Finish when I stop talking"
internal const val AUTO_STOP_SILENCE_DESCRIPTION =
    "Ends the recording on its own after a pause, like Parakeetype's instant mode. " +
        "It waits until you have started speaking, and × or Vol+ & Vol− still work."
