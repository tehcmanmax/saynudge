package dev.tehcmanmax.saynudge.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PrivacyTip
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import dev.tehcmanmax.saynudge.domain.AiProviderType
import dev.tehcmanmax.saynudge.domain.AppSettings
import dev.tehcmanmax.saynudge.domain.DeviceCalendar
import dev.tehcmanmax.saynudge.ui.theme.SaynudgeColors

@Composable
fun SettingsScreen(
    settings: AppSettings,
    calendars: List<DeviceCalendar>,
    hasCalendarPermissions: Boolean,
    blockedOfflineRequests: Int,
    onToggleOfflineMode: (Boolean) -> Unit,
    onSelectAiProvider: (AiProviderType) -> Unit,
    onSaveGroqKey: (String) -> Unit,
    onSaveGeminiKey: (String) -> Unit,
    onSaveCustomEndpoint: (String, String, String, String) -> Unit,
    onToggleLockScreenNotif: (Boolean) -> Unit,
    onToggleAutoStartLockScreen: (Boolean) -> Unit,
    onLaunchLockScreenPreview: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onToggleCalendarSync: (Boolean) -> Unit,
    onRequestCalendarPermissions: () -> Unit,
    onRefreshCalendars: () -> Unit,
    onSelectCalendar: (DeviceCalendar) -> Unit,
    onRunLifecycleSweepNow: () -> Unit,
    onOpenUrl: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var groqKeyDraft by remember(settings.groqApiKey) { mutableStateOf(settings.groqApiKey) }
    var geminiKeyDraft by remember(settings.geminiApiKey) { mutableStateOf(settings.geminiApiKey) }
    var customUrlDraft by remember(settings.customBaseUrl) { mutableStateOf(settings.customBaseUrl) }
    var customKeyDraft by remember(settings.customApiKey) { mutableStateOf(settings.customApiKey) }
    var customSttDraft by remember(settings.customSttModel) { mutableStateOf(settings.customSttModel) }
    var customLlmDraft by remember(settings.customLlmModel) { mutableStateOf(settings.customLlmModel) }

    LaunchedEffect(settings.calendarSyncEnabled, hasCalendarPermissions) {
        if (settings.calendarSyncEnabled && hasCalendarPermissions) {
            onRefreshCalendars()
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(SaynudgeColors.Background)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            text = "Privacy & Settings",
            style = MaterialTheme.typography.headlineMedium,
            color = SaynudgeColors.TextPrimary
        )

        // 1. Offline Mode Master Kill-Switch
        SectionCard(
            title = "In-App Offline Mode",
            icon = Icons.Rounded.WifiOff,
            accent = SaynudgeColors.Emerald
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (settings.offlineMode) "Offline Mode Active" else "Allow Online AI Requests",
                        style = MaterialTheme.typography.titleMedium,
                        color = if (settings.offlineMode) SaynudgeColors.Emerald else SaynudgeColors.TextPrimary
                    )
                    Text(
                        text = "Blocks every outbound HTTP request at the network layer and runs strictly on-device.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = SaynudgeColors.TextSecondary
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Switch(
                    checked = settings.offlineMode,
                    onCheckedChange = onToggleOfflineMode
                )
            }
            if (blockedOfflineRequests > 0) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Blocked $blockedOfflineRequests outbound attempt(s) in this session.",
                    style = MaterialTheme.typography.labelMedium,
                    color = SaynudgeColors.Emerald
                )
            }
        }

        // 2. Free & Generous AI Speech Recognition Provider
        SectionCard(
            title = "Speech Recognition & Date AI",
            icon = Icons.Rounded.PrivacyTip,
            accent = SaynudgeColors.Amber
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
                            color = SaynudgeColors.TextPrimary
                        )
                        Text(
                            text = provider.subtitle,
                            style = MaterialTheme.typography.labelMedium,
                            color = SaynudgeColors.TextSecondary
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
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        TextButton(onClick = { onOpenUrl("https://console.groq.com/keys") }) {
                            Text("Get free Groq key")
                            Spacer(modifier = Modifier.width(4.dp))
                            Icon(Icons.AutoMirrored.Rounded.OpenInNew, null, modifier = Modifier.size(14.dp))
                        }
                        Button(
                            onClick = { onSaveGroqKey(groqKeyDraft) },
                            colors = ButtonDefaults.buttonColors(containerColor = SaynudgeColors.Amber)
                        ) {
                            Text("Save Key", color = SaynudgeColors.Background)
                        }
                    }
                }

                AiProviderType.GEMINI_FREE -> {
                    OutlinedTextField(
                        value = geminiKeyDraft,
                        onValueChange = { geminiKeyDraft = it },
                        label = { Text("Google AI Studio Free Key") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        TextButton(onClick = { onOpenUrl("https://aistudio.google.com/apikey") }) {
                            Text("Get free Gemini key")
                            Spacer(modifier = Modifier.width(4.dp))
                            Icon(Icons.AutoMirrored.Rounded.OpenInNew, null, modifier = Modifier.size(14.dp))
                        }
                        Button(
                            onClick = { onSaveGeminiKey(geminiKeyDraft) },
                            colors = ButtonDefaults.buttonColors(containerColor = SaynudgeColors.Amber)
                        ) {
                            Text("Save Key", color = SaynudgeColors.Background)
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
                    Button(
                        onClick = {
                            onSaveCustomEndpoint(customUrlDraft, customKeyDraft, customSttDraft, customLlmDraft)
                        },
                        modifier = Modifier.align(Alignment.End)
                    ) {
                        Text("Save Endpoint")
                    }
                }

                AiProviderType.OFFLINE_ONLY -> {
                    Text(
                        text = "Uses Android's built-in on-device speech recognition plus Saynudge's local Kotlin date/time parser. Works completely without internet.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = SaynudgeColors.TextSecondary
                    )
                }
            }
        }

        // 3. Lock-Screen Quick Launch Triggers
        SectionCard(
            title = "Lock-Screen Voice Capture Triggers",
            icon = Icons.Rounded.Lock,
            accent = SaynudgeColors.Sky
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Lock-Screen Shortcut Notification",
                        style = MaterialTheme.typography.titleMedium,
                        color = SaynudgeColors.TextPrimary
                    )
                    Text(
                        text = "Shows a silent one-tap capture button right on your Android lock screen.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = SaynudgeColors.TextSecondary
                    )
                }
                Switch(
                    checked = settings.lockScreenNotificationEnabled,
                    onCheckedChange = onToggleLockScreenNotif
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Auto-Start Recording on Lock Screen",
                        style = MaterialTheme.typography.titleMedium,
                        color = SaynudgeColors.TextPrimary
                    )
                    Text(
                        text = "Start recording immediately when triggered from a hardware button or Quick Settings tile.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = SaynudgeColors.TextSecondary
                    )
                }
                Switch(
                    checked = settings.autoStartRecordingOnLockScreen,
                    onCheckedChange = onToggleAutoStartLockScreen
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = "• Quick Settings Tile: Pull down Quick Settings → Edit → add \"Saynudge\" (works on lock screen).\n" +
                    "• Widget & Shortcut: Long-press home screen → Widgets → add \"Saynudge Quick Voice\".\n" +
                    "• Hardware Volume Chord (Opt-In): Enable Saynudge Volume Shortcut in Accessibility to trigger capture by pressing Volume Up + Volume Down together.",
                style = MaterialTheme.typography.bodyMedium,
                color = SaynudgeColors.TextSecondary
            )

            Spacer(modifier = Modifier.height(10.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = onLaunchLockScreenPreview,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Test Capture Screen")
                }
                OutlinedButton(
                    onClick = onOpenAccessibilitySettings,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Volume Shortcut")
                }
            }
        }

        // 4. Optional Calendar & DAVx5 Sync
        SectionCard(
            title = "Calendar & DAVx5 Synchronization",
            icon = Icons.Rounded.CalendarMonth,
            accent = SaynudgeColors.Emerald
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
                        color = SaynudgeColors.TextPrimary
                    )
                    Text(
                        text = "Opt-in only. Writes to Android's native Calendar Provider so DAVx5 syncs automatically via CalDAV.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = SaynudgeColors.TextSecondary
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
                    Button(onClick = onRequestCalendarPermissions) {
                        Text("Grant Calendar Permission")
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
                            color = SaynudgeColors.Emerald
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
                            color = SaynudgeColors.TextSecondary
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
                                            color = SaynudgeColors.TextPrimary,
                                            fontWeight = FontWeight.Medium
                                        )
                                        if (cal.isDavx5) {
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text(
                                                text = "DAVx5",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = SaynudgeColors.Emerald,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }
                                    Text(
                                        text = cal.accountName.ifBlank { cal.accountType },
                                        style = MaterialTheme.typography.labelMedium,
                                        color = SaynudgeColors.TextSecondary
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 5. 4:00 AM Reset & Privacy Audit
        SectionCard(
            title = "4:00 AM Reset & Privacy Guarantee",
            icon = Icons.Rounded.Security,
            accent = SaynudgeColors.Sky
        ) {
            PrivacyBullet("New day starts at 04:00 AM local time; expired reminders & voice clips move to Bin.")
            PrivacyBullet("Items in Bin are permanently deleted (text + audio files) after 30 days.")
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
                    Text("Run 4 AM Check")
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

        Spacer(modifier = Modifier.height(16.dp))
    }
}

@Composable
private fun SectionCard(
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    accent: androidx.compose.ui.graphics.Color,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = SaynudgeColors.Surface),
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, SaynudgeColors.Border, RoundedCornerShape(20.dp))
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
                    color = SaynudgeColors.TextPrimary
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
            content()
        }
    }
}

@Composable
private fun PrivacyBullet(text: String) {
    Row(
        modifier = Modifier.padding(vertical = 3.dp),
        verticalAlignment = Alignment.Top
    ) {
        Icon(
            imageVector = Icons.Rounded.CheckCircle,
            contentDescription = null,
            tint = SaynudgeColors.Emerald,
            modifier = Modifier
                .padding(top = 2.dp)
                .size(15.dp)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = SaynudgeColors.TextSecondary
        )
    }
}
