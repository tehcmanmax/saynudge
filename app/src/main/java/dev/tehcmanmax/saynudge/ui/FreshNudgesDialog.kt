package dev.tehcmanmax.saynudge.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import dev.tehcmanmax.saynudge.ui.theme.SaynudgeThemeDefaults

/**
 * "Fresh Nudges" — a one-time card shown on the first app open after an update with a very
 * short summary of what's new and what got fixed. One button closes it.
 */
data class ReleaseNotes(
    val versionName: String,
    val newItems: List<String>,
    val fixedItems: List<String> = emptyList()
)

object FreshNudges {
    const val TITLE = "Fresh Nudges"
    const val DISMISS_LABEL = "Got it"

    /** Keep entries short: one line each. Newest first. */
    val catalog: List<ReleaseNotes> = listOf(
        ReleaseNotes(
            versionName = "0.18.1",
            newItems = listOf("Restored by mistake? Tap Undo to return it to Settled")
        ),
        ReleaseNotes(
            versionName = "0.18.0",
            newItems = listOf(
                "Reminders appear as all-day events on your calendar",
                "Settling a reminder removes its event",
                "Deleting the event settles the reminder"
            )
        ),
        ReleaseNotes(
            versionName = "0.17.0",
            newItems = listOf(
                "Archive is now called Settled",
                "Settled by mistake? Tap Undo on the message"
            )
        ),
        ReleaseNotes(
            versionName = "0.16.0",
            newItems = listOf(
                "Delete forever happens at once, no confirmation",
                "Changed your mind? Tap Undo on the message that pops up"
            )
        ),
        ReleaseNotes(
            versionName = "0.15.0",
            newItems = listOf(
                "Swipe a note left to archive it, right to delete it forever",
                "In the Archive, swipe left to restore",
                "Archive and delete buttons are gone: cleaner cards"
            )
        ),
        ReleaseNotes(
            versionName = "0.14.0",
            newItems = listOf(
                "On-device speech recognition is now the default",
                "Compact Settings, most important first"
            ),
            fixedItems = listOf(
                "Archive button on the Saved card shows its full name"
            )
        ),
        ReleaseNotes(
            versionName = "0.13.1",
            newItems = emptyList(),
            fixedItems = listOf(
                "Tapping the mic no longer closes the app",
                "Offline transcription no longer closes the app"
            )
        ),
        ReleaseNotes(
            versionName = "0.13.0",
            newItems = listOf(
                "Tap a reminder to read the whole note",
                "Saved card shows when it was captured and when it's due",
                "Settings ends with a link to the author's GitHub"
            ),
            fixedItems = listOf(
                "Saying \"nudge\" stops recording more reliably",
                "Times read \"8 p.m.\", not \"8 P.M.\"",
                "Date and time no longer repeated in the note text"
            )
        ),
        ReleaseNotes(
            versionName = "0.12.1",
            newItems = emptyList(),
            fixedItems = listOf(
                "Tasks widget shows a real preview when adding it"
            )
        ),
        ReleaseNotes(
            versionName = "0.12.0",
            newItems = listOf(
                "Delete a new recording forever from the Saved card",
                "Optional: recording ends when you stop talking"
            )
        ),
        ReleaseNotes(
            versionName = "0.11.2",
            newItems = listOf(
                "Settings links to the Parakeetype app on GitHub"
            )
        ),
        ReleaseNotes(
            versionName = "0.11.1",
            newItems = emptyList(),
            fixedItems = listOf(
                "Voice line stays flat until you speak"
            )
        ),
        ReleaseNotes(
            versionName = "0.11.0",
            newItems = listOf(
                "Parakeet Ultra: most accurate offline model, even in noise",
                "Offline models skip silence: fewer made-up words",
                "Use the Parakeetype app: no second model in RAM"
            )
        ),
        ReleaseNotes(
            versionName = "0.10.0",
            newItems = listOf(
                "Delete a reminder forever, skipping the Archive",
                "Recordings under 2 seconds are discarded"
            )
        ),
        ReleaseNotes(
            versionName = "0.9.1",
            newItems = emptyList(),
            fixedItems = listOf(
                "The widget follows the sort order you pick in Reminders"
            )
        ),
        ReleaseNotes(
            versionName = "0.9.0",
            newItems = listOf(
                "Six new themes, including three light ones",
                "Each new theme has its own matching app icon"
            )
        ),
        ReleaseNotes(
            versionName = "0.8.1",
            newItems = emptyList(),
            fixedItems = listOf(
                "Daily reset time buttons now match your theme"
            )
        ),
        ReleaseNotes(
            versionName = "0.8.0",
            newItems = listOf(
                "The app icon now matches your chosen theme",
                "Each recording shows the date and time it was made"
            )
        ),
        ReleaseNotes(
            versionName = "0.7.1",
            newItems = emptyList(),
            fixedItems = listOf(
                "Saving after you leave the app uses less battery"
            )
        ),
        ReleaseNotes(
            versionName = "0.7.0",
            newItems = listOf(
                "Sort reminders: due soonest, newest, oldest or A–Z",
                "Add widgets from your home screen's widget picker"
            ),
            fixedItems = listOf(
                "\"Today\" after midnight means today, not yesterday",
                "Recordings finish saving after you leave the app"
            )
        ),
        ReleaseNotes(
            versionName = "0.6.0",
            newItems = listOf(
                "Copy button for the transcribed text after recording",
                "Copy button on every reminder in the list"
            )
        ),
        ReleaseNotes(
            versionName = "0.5.0",
            newItems = listOf(
                "One-tap Record widget: tap to start recording",
                "Add it from your home screen's widget picker"
            )
        ),
        ReleaseNotes(
            versionName = "0.4.1",
            newItems = emptyList(),
            fixedItems = listOf(
                "Quick settings alarm opens your Clock app again"
            )
        ),
        ReleaseNotes(
            versionName = "0.4.0",
            newItems = listOf(
                "Redo button: record a reminder again",
                "Quick capture over apps closes 3 s after saving",
                "Say “nudge” is always on"
            ),
            fixedItems = listOf(
                "“Nudge” no longer ends up in the reminder"
            )
        ),
        ReleaseNotes(
            versionName = "0.3.2",
            newItems = listOf(
                "Lock screen closes itself 3 s after your reminder is set"
            )
        ),
        ReleaseNotes(
            versionName = "0.3.1",
            newItems = listOf(
                "“Nudge” works right away — no download"
            )
        ),
        ReleaseNotes(
            versionName = "0.3.0",
            newItems = listOf(
                "Say “nudge” to finish recording hands-free",
                "Import audio files or share voice memos to Saynudge",
                "Tap the mic to start recording",
                "Fresh Nudges: this card after each update"
            )
        )
    )

    /** Strips build suffixes such as "-debug" so debug builds resolve the same notes. */
    fun notesFor(versionName: String): ReleaseNotes? {
        val base = versionName.substringBefore('-')
        return catalog.firstOrNull { it.versionName == base }
    }

    /**
     * Decide whether to show the card.
     * - Already seen this version (or newer): never.
     * - Nothing recorded yet: only when the app was updated (fresh installs skip it).
     * - Seen an older version: show.
     */
    fun shouldShow(lastSeenVersionCode: Int?, currentVersionCode: Int, isUpdatedInstall: Boolean): Boolean =
        when {
            lastSeenVersionCode == null -> isUpdatedInstall
            else -> lastSeenVersionCode < currentVersionCode
        }
}

@Composable
fun FreshNudgesDialog(
    notes: ReleaseNotes,
    onDismiss: () -> Unit
) {
    val palette = SaynudgeThemeDefaults.palette
    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(dismissOnClickOutside = false),
        containerColor = palette.surface,
        title = {
            Column {
                Text(
                    text = FreshNudges.TITLE,
                    style = MaterialTheme.typography.titleLarge,
                    color = palette.textPrimary
                )
                Text(
                    text = "v${notes.versionName}",
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.textSecondary
                )
            }
        },
        text = {
            Column {
                if (notes.newItems.isNotEmpty()) {
                    NotesSection(heading = "New", items = notes.newItems)
                }
                if (notes.fixedItems.isNotEmpty()) {
                    if (notes.newItems.isNotEmpty()) Spacer(modifier = Modifier.height(12.dp))
                    NotesSection(heading = "Fixed", items = notes.fixedItems)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(FreshNudges.DISMISS_LABEL, color = palette.accent, fontWeight = FontWeight.SemiBold)
            }
        }
    )
}

@Composable
private fun NotesSection(heading: String, items: List<String>) {
    val palette = SaynudgeThemeDefaults.palette
    Text(
        text = heading,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
        color = palette.accent
    )
    Spacer(modifier = Modifier.height(6.dp))
    items.forEach { item ->
        Row(modifier = Modifier.padding(bottom = 4.dp)) {
            Text(text = "•", color = palette.textSecondary, style = MaterialTheme.typography.bodyMedium)
            Spacer(modifier = Modifier.width(8.dp))
            Text(text = item, color = palette.textPrimary, style = MaterialTheme.typography.bodyMedium)
        }
    }
}
