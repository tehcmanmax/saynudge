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
import androidx.compose.material.icons.rounded.AutoDelete
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.tehcmanmax.saynudge.data.db.ReminderEntity
import dev.tehcmanmax.saynudge.domain.ReminderLifecyclePolicy
import dev.tehcmanmax.saynudge.ui.theme.SaynudgeThemeDefaults
import java.time.Instant
import java.time.LocalTime

internal const val ARCHIVE_SCREEN_TITLE = "Archive"
internal const val ARCHIVE_SCREEN_SUBTITLE = "Auto-clears after 30 days"
internal const val ARCHIVE_EMPTY_ACTION_LABEL = "Empty Archive"
internal const val ARCHIVE_EMPTY_TITLE = "Archive is empty"
internal const val ARCHIVE_EMPTY_DESCRIPTION = "Expired or completed reminders remain restorable here for 30 days."
internal const val ARCHIVE_EMPTY_DIALOG_TITLE = "Empty Archive Permanently?"
internal const val ARCHIVE_EMPTY_DIALOG_BODY =
    "This immediately deletes all archived reminders and wipes their voice audio files from storage."

@Composable
fun BinScreen(
    binnedReminders: List<ReminderEntity>,
    resetTime: LocalTime,
    playingReminderId: Long?,
    onPlayToggle: (ReminderEntity) -> Unit,
    onRestore: (Long) -> Unit,
    onDeleteForever: (Long) -> Unit,
    onEmptyBin: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = SaynudgeThemeDefaults.palette
    @Suppress("UNUSED_VARIABLE")
    val unusedResetTime = resetTime
    var confirmEmpty by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(palette.background)
            .padding(horizontal = 18.dp, vertical = 14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = ARCHIVE_SCREEN_TITLE,
                    style = MaterialTheme.typography.headlineMedium,
                    color = palette.textPrimary
                )
                Text(
                    text = ARCHIVE_SCREEN_SUBTITLE,
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.textSecondary
                )
            }

            if (binnedReminders.isNotEmpty()) {
                TextButton(onClick = { confirmEmpty = true }) {
                    Text(ARCHIVE_EMPTY_ACTION_LABEL, color = palette.danger)
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        if (binnedReminders.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(
                    imageVector = Icons.Rounded.AutoDelete,
                    contentDescription = null,
                    tint = palette.border,
                    modifier = Modifier.size(56.dp)
                )
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = ARCHIVE_EMPTY_TITLE,
                    style = MaterialTheme.typography.titleMedium,
                    color = palette.textPrimary
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = ARCHIVE_EMPTY_DESCRIPTION,
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.textSecondary
                )
            }
        } else {
            val nowInstant = Instant.now()
            LazyColumn(
                contentPadding = PaddingValues(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(binnedReminders, key = { it.id }) { reminder ->
                    val daysLeft = reminder.purgeAtMillis?.let {
                        ReminderLifecyclePolicy.daysUntilPurge(nowInstant, it)
                    } ?: ReminderLifecyclePolicy.BIN_RETENTION_DAYS

                    Card(
                        colors = CardDefaults.cardColors(containerColor = palette.surface),
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier
                            .animateItem()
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
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = "${daysLeft}d left • ${formatDuration(reminder.audioDurationMs)} • ${formatRecordedAt(reminder.createdAtMillis)}",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = palette.textSecondary
                                    )
                                }

                                IconButton(onClick = { onPlayToggle(reminder) }) {
                                    Icon(
                                        imageVector = if (playingReminderId == reminder.id) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                                        contentDescription = "Play audio",
                                        tint = palette.secondary
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(8.dp))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End
                            ) {
                                TextButton(onClick = { onRestore(reminder.id) }) {
                                    Icon(
                                        imageVector = Icons.Rounded.Restore,
                                        contentDescription = null,
                                        tint = palette.success,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Restore", color = palette.success)
                                }
                                TextButton(onClick = { onDeleteForever(reminder.id) }) {
                                    Icon(
                                        imageVector = Icons.Rounded.DeleteForever,
                                        contentDescription = null,
                                        tint = palette.danger,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Delete Forever", color = palette.danger)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (confirmEmpty) {
        AlertDialog(
            onDismissRequest = { confirmEmpty = false },
            containerColor = palette.surface,
            title = { Text(ARCHIVE_EMPTY_DIALOG_TITLE, color = palette.textPrimary) },
            text = {
                Text(
                    ARCHIVE_EMPTY_DIALOG_BODY,
                    color = palette.textSecondary
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmEmpty = false
                    onEmptyBin()
                }) {
                    Text("Delete All", color = palette.danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmEmpty = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}
