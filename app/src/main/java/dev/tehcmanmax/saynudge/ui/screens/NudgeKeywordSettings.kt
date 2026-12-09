package dev.tehcmanmax.saynudge.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.tehcmanmax.saynudge.ui.theme.SaynudgeThemeDefaults

internal const val NUDGE_STOP_TOGGLE_TITLE = "Say “nudge” to finish"
internal const val NUDGE_STOP_TOGGLE_HELPER = "Stop recording hands-free by saying nudge. Works offline."

/** Static status line: the keyword model ships inside the app (spec 010), nothing to download. */
internal const val NUDGE_STOP_BUILT_IN_LABEL = "Built in · works offline"

/** Every text the "Hands-Free Finish" card shows (spec 010, REQ-05). Pure for unit tests. */
internal data class NudgeKeywordSettingsUiState(
    val enabled: Boolean,
    val title: String = NUDGE_STOP_TOGGLE_TITLE,
    val helper: String = NUDGE_STOP_TOGGLE_HELPER,
    val statusLine: String = NUDGE_STOP_BUILT_IN_LABEL
) {
    val texts: List<String> get() = listOf(title, helper, statusLine)
}

internal fun nudgeKeywordSettingsUiState(enabled: Boolean): NudgeKeywordSettingsUiState =
    NudgeKeywordSettingsUiState(enabled = enabled)

/**
 * Whether the Capture hint offers "Say “nudge” …" (spec 010, REQ-04): the toggle is ON and the
 * bundled model is ready, which it is from first launch unless its assets are unreadable.
 */
internal fun isVoiceStopAvailable(toggleOn: Boolean, bundledModelReady: Boolean): Boolean =
    toggleOn && bundledModelReady

/** Toggle row for "Say “nudge” to finish" with a static "built in" line; no download state. */
@Composable
internal fun NudgeKeywordStopSettingsContent(
    enabled: Boolean,
    onToggle: (Boolean) -> Unit
) {
    val palette = SaynudgeThemeDefaults.palette
    val state = nudgeKeywordSettingsUiState(enabled)

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = state.title,
                style = MaterialTheme.typography.titleMedium,
                color = palette.textPrimary
            )
            Text(
                text = state.helper,
                style = MaterialTheme.typography.bodyMedium,
                color = palette.textSecondary
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = state.statusLine,
                style = MaterialTheme.typography.labelMedium,
                color = palette.success
            )
        }
        Switch(checked = state.enabled, onCheckedChange = onToggle)
    }
}
