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
import dev.tehcmanmax.saynudge.ui.theme.SaynudgeColors
import java.time.Instant

@Composable
fun BinScreen(
    binnedReminders: List<ReminderEntity>,
    playingReminderId: Long?,
    onPlayToggle: (ReminderEntity) -> Unit,
    onRestore: (Long) -> Unit,
    onDeleteForever: (Long) -> Unit,
    onEmptyBin: () -> Unit,
    modifier: Modifier = Modifier
) {
    var confirmEmpty by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(SaynudgeColors.Background)
            .padding(horizontal = 18.dp, vertical = 14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Bin (30-Day Retention)",
                    style = MaterialTheme.typography.headlineMedium,
                    color = SaynudgeColors.TextPrimary
                )
                Text(
                    text = "Reset at 4:00 AM • Permanently deleted with audio after 30 days.",
                    style = MaterialTheme.typography.labelMedium,
                    color = SaynudgeColors.TextSecondary
                )
            }

            if (binnedReminders.isNotEmpty()) {
                TextButton(onClick = { confirmEmpty = true }) {
                    Text("Empty Bin", color = SaynudgeColors.Rose)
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
                    tint = SaynudgeColors.Border,
                    modifier = Modifier.size(56.dp)
                )
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "Bin is empty",
                    style = MaterialTheme.typography.titleMedium,
                    color = SaynudgeColors.TextPrimary
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Reminders moved here at the 4:00 AM reset remain restorable for 30 days.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = SaynudgeColors.TextSecondary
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
                        colors = CardDefaults.cardColors(containerColor = SaynudgeColors.Surface),
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, SaynudgeColors.Border, RoundedCornerShape(18.dp))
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
                                        color = SaynudgeColors.TextPrimary
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = "Permanently deletes in $daysLeft day(s) • ${formatDuration(reminder.audioDurationMs)}",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = SaynudgeColors.Rose.copy(alpha = 0.9f)
                                    )
                                }

                                IconButton(onClick = { onPlayToggle(reminder) }) {
                                    Icon(
                                        imageVector = if (playingReminderId == reminder.id) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                                        contentDescription = "Play audio",
                                        tint = SaynudgeColors.Sky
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
                                        tint = SaynudgeColors.Emerald,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Restore", color = SaynudgeColors.Emerald)
                                }
                                TextButton(onClick = { onDeleteForever(reminder.id) }) {
                                    Icon(
                                        imageVector = Icons.Rounded.DeleteForever,
                                        contentDescription = null,
                                        tint = SaynudgeColors.Rose,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Delete Forever", color = SaynudgeColors.Rose)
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
            containerColor = SaynudgeColors.Surface,
            title = { Text("Empty Bin Permanently?") },
            text = {
                Text("This immediately deletes all binned reminders and wipes their voice audio files from storage.")
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmEmpty = false
                    onEmptyBin()
                }) {
                    Text("Delete All", color = SaynudgeColors.Rose)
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
