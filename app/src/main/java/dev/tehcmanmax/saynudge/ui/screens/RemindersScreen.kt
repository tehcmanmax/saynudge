package dev.tehcmanmax.saynudge.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.tehcmanmax.saynudge.data.db.ReminderEntity
import dev.tehcmanmax.saynudge.domain.ReminderLifecyclePolicy
import dev.tehcmanmax.saynudge.ui.theme.SaynudgeThemeDefaults
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
fun RemindersScreen(
    reminders: List<ReminderEntity>,
    resetTime: LocalTime,
    playingReminderId: Long?,
    onPlayToggle: (ReminderEntity) -> Unit,
    onEdit: (ReminderEntity) -> Unit,
    onShareIcs: (ReminderEntity) -> Unit,
    onMoveToBin: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = SaynudgeThemeDefaults.palette
    val resetLabel = ReminderLifecyclePolicy.formatResetTime(resetTime)
    val now = ReminderLifecyclePolicy.zonedNow()
    val logicalToday = ReminderLifecyclePolicy.logicalDayOf(now, resetTime)
    val todayResetMillis = ReminderLifecyclePolicy.computeExpiresAt(
        createdAt = now,
        scheduledDate = logicalToday,
        resetTime = resetTime
    ).toInstant().toEpochMilli()

    val todayItems = reminders.filter { it.expiresAtMillis <= todayResetMillis }
    val upcomingItems = reminders.filter { it.expiresAtMillis > todayResetMillis }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(palette.background)
            .padding(horizontal = 18.dp, vertical = 14.dp)
    ) {
        Text(
            text = "Active Reminders",
            style = MaterialTheme.typography.headlineMedium,
            color = palette.textPrimary
        )
        Text(
            text = "Voice notes & text stay until their date + $resetLabel, then move to Bin.",
            style = MaterialTheme.typography.labelMedium,
            color = palette.textSecondary
        )

        Spacer(modifier = Modifier.height(14.dp))

        if (reminders.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(
                    imageVector = Icons.Rounded.NotificationsActive,
                    contentDescription = null,
                    tint = palette.border,
                    modifier = Modifier.size(56.dp)
                )
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "No active voice reminders",
                    style = MaterialTheme.typography.titleMedium,
                    color = palette.textPrimary
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Press Vol+ & Vol− together anywhere to speak a reminder.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.textSecondary
                )
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (todayItems.isNotEmpty()) {
                    item {
                        SectionLabel(title = "Today • Resets at $resetLabel (${todayItems.size})")
                    }
                    items(todayItems, key = { it.id }) { reminder ->
                        ActiveReminderCard(
                            reminder = reminder,
                            isPlaying = playingReminderId == reminder.id,
                            onPlayToggle = { onPlayToggle(reminder) },
                            onEdit = { onEdit(reminder) },
                            onShareIcs = { onShareIcs(reminder) },
                            onMoveToBin = { onMoveToBin(reminder.id) },
                            modifier = Modifier.animateItem()
                        )
                    }
                }

                if (upcomingItems.isNotEmpty()) {
                    item {
                        Spacer(modifier = Modifier.height(6.dp))
                        SectionLabel(title = "Scheduled Upcoming (${upcomingItems.size})")
                    }
                    items(upcomingItems, key = { it.id }) { reminder ->
                        ActiveReminderCard(
                            reminder = reminder,
                            isPlaying = playingReminderId == reminder.id,
                            onPlayToggle = { onPlayToggle(reminder) },
                            onEdit = { onEdit(reminder) },
                            onShareIcs = { onShareIcs(reminder) },
                            onMoveToBin = { onMoveToBin(reminder.id) },
                            modifier = Modifier.animateItem()
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionLabel(title: String) {
    val palette = SaynudgeThemeDefaults.palette
    Text(
        text = title,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
        color = palette.accent,
        modifier = Modifier.padding(vertical = 4.dp)
    )
}

@Composable
private fun ActiveReminderCard(
    reminder: ReminderEntity,
    isPlaying: Boolean,
    onPlayToggle: () -> Unit,
    onEdit: () -> Unit,
    onShareIcs: () -> Unit,
    onMoveToBin: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = SaynudgeThemeDefaults.palette
    Card(
        colors = CardDefaults.cardColors(containerColor = palette.surface),
        shape = RoundedCornerShape(18.dp),
        modifier = modifier
            .fillMaxWidth()
            .border(1.dp, palette.border, RoundedCornerShape(18.dp))
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = reminder.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = palette.textPrimary
                    )
                    if (reminder.rawTranscript.isNotBlank() && reminder.rawTranscript != reminder.title) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "\"${reminder.rawTranscript}\"",
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.textSecondary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                IconButton(onClick = onPlayToggle) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                        contentDescription = if (isPlaying) "Stop voice audio" else "Play voice audio",
                        tint = if (isPlaying) palette.accent else palette.secondary
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.Schedule,
                    contentDescription = null,
                    tint = palette.secondary,
                    modifier = Modifier.size(14.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = buildExpiryCaption(reminder),
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.textSecondary
                )
            }

            Spacer(modifier = Modifier.height(6.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "${formatDuration(reminder.audioDurationMs)} • ${reminder.transcriptionEngine}",
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.textSecondary
                    )
                    if (reminder.calendarEventId != null) {
                        Spacer(modifier = Modifier.width(8.dp))
                        Icon(
                            imageVector = Icons.Rounded.CalendarMonth,
                            contentDescription = "Synced to DAVx5 Calendar",
                            tint = palette.success,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }

                Row {
                    IconButton(onClick = onShareIcs, modifier = Modifier.size(34.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.IosShare,
                            contentDescription = "Export .ics",
                            tint = palette.textSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    IconButton(onClick = onEdit, modifier = Modifier.size(34.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.Edit,
                            contentDescription = "Edit reminder",
                            tint = palette.textSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    IconButton(onClick = onMoveToBin, modifier = Modifier.size(34.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = "Move to Bin",
                            tint = palette.danger,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun EditReminderDialog(
    reminder: ReminderEntity,
    onDismiss: () -> Unit,
    onSave: (title: String, date: LocalDate?, time: LocalTime?) -> Unit
) {
    val palette = SaynudgeThemeDefaults.palette
    val zone = ZoneId.systemDefault()
    val existingTime = reminder.notifyAtMillis?.let {
        Instant.ofEpochMilli(it).atZone(zone).toLocalTime()
            .format(DateTimeFormatter.ofPattern("HH:mm"))
    } ?: ""

    var title by remember(reminder.id) { mutableStateOf(reminder.title) }
    var dateInput by remember(reminder.id) { mutableStateOf(reminder.scheduledDateIso ?: "") }
    var timeInput by remember(reminder.id) { mutableStateOf(existingTime) }
    var errorText by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.surface,
        title = { Text("Edit Voice Reminder", color = palette.textPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Reminder text") },
                    singleLine = false,
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = dateInput,
                    onValueChange = { dateInput = it },
                    label = { Text("Date (YYYY-MM-DD, blank = today)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = timeInput,
                    onValueChange = { timeInput = it },
                    label = { Text("Time (HH:mm 24h, optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                errorText?.let { err ->
                    Text(err, color = palette.danger, style = MaterialTheme.typography.labelMedium)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val parsedDate = if (dateInput.isBlank()) {
                    null
                } else {
                    ReminderLifecyclePolicy.parseLocalDateOrNull(dateInput.trim())
                }
                if (dateInput.isNotBlank() && parsedDate == null) {
                    errorText = "Use YYYY-MM-DD format for date."
                    return@TextButton
                }
                val parsedTime = if (timeInput.isBlank()) {
                    null
                } else {
                    ReminderLifecyclePolicy.parseLocalTimeOrNull(timeInput.trim())
                }
                if (timeInput.isNotBlank() && parsedTime == null) {
                    errorText = "Use HH:mm (24h) format for time."
                    return@TextButton
                }
                onSave(title, parsedDate, parsedTime)
                onDismiss()
            }) {
                Text("Save", color = palette.accent)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}
