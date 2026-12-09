package dev.tehcmanmax.saynudge.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.tehcmanmax.saynudge.ai.NudgeKeywordModel
import dev.tehcmanmax.saynudge.ai.OfflineModelDownloadState
import dev.tehcmanmax.saynudge.ui.theme.SaynudgeThemeDefaults

internal const val NUDGE_STOP_TOGGLE_TITLE = "Say “nudge” to finish"
internal const val NUDGE_STOP_TOGGLE_HELPER = "Stop recording hands-free by saying nudge. Works offline."

internal enum class KeywordModelUiStatus { NOT_DOWNLOADED, DOWNLOADING, READY }

internal fun keywordModelUiStatus(
    isInstalled: Boolean,
    downloadState: OfflineModelDownloadState
): KeywordModelUiStatus = when {
    downloadState.downloadingModelId == NudgeKeywordModel.MODEL_ID -> KeywordModelUiStatus.DOWNLOADING
    isInstalled -> KeywordModelUiStatus.READY
    else -> KeywordModelUiStatus.NOT_DOWNLOADED
}

/** Model status shown next to the toggle (spec 008, REQ-02). Pure for unit tests. */
internal fun keywordModelStatusLabel(
    isInstalled: Boolean,
    downloadState: OfflineModelDownloadState
): String = when (keywordModelUiStatus(isInstalled, downloadState)) {
    KeywordModelUiStatus.DOWNLOADING -> "Downloading… ${downloadState.progressPercent}%"
    KeywordModelUiStatus.READY -> "Ready"
    KeywordModelUiStatus.NOT_DOWNLOADED -> "Not downloaded · ${NudgeKeywordModel.SIZE_LABEL}"
}

/** Toggle + keyword-model row for "Say “nudge” to finish". */
@Composable
internal fun NudgeKeywordStopSettingsContent(
    enabled: Boolean,
    isModelInstalled: Boolean,
    downloadState: OfflineModelDownloadState,
    onToggle: (Boolean) -> Unit,
    onDownload: () -> Unit,
    onRemove: () -> Unit
) {
    val palette = SaynudgeThemeDefaults.palette
    val status = keywordModelUiStatus(isModelInstalled, downloadState)

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = NUDGE_STOP_TOGGLE_TITLE,
                style = MaterialTheme.typography.titleMedium,
                color = palette.textPrimary
            )
            Text(
                text = NUDGE_STOP_TOGGLE_HELPER,
                style = MaterialTheme.typography.bodyMedium,
                color = palette.textSecondary
            )
        }
        Switch(checked = enabled, onCheckedChange = onToggle)
    }

    Spacer(modifier = Modifier.height(10.dp))

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "Keyword model",
                style = MaterialTheme.typography.bodyMedium,
                color = palette.textPrimary
            )
            Text(
                text = keywordModelStatusLabel(isModelInstalled, downloadState),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (status == KeywordModelUiStatus.READY) FontWeight.Bold else FontWeight.Normal,
                color = if (status == KeywordModelUiStatus.READY) palette.success else palette.textSecondary
            )
        }
        when (status) {
            KeywordModelUiStatus.READY -> TextButton(onClick = onRemove) {
                Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = null,
                    tint = palette.danger,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text("Remove", color = palette.danger)
            }
            KeywordModelUiStatus.DOWNLOADING -> Text(
                text = "${downloadState.progressPercent}%",
                style = MaterialTheme.typography.labelMedium,
                color = palette.accent
            )
            KeywordModelUiStatus.NOT_DOWNLOADED -> OutlinedButton(
                enabled = downloadState.downloadingModelId == null,
                onClick = onDownload
            ) {
                Icon(Icons.Rounded.Download, null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Download")
            }
        }
    }

    if (status == KeywordModelUiStatus.DOWNLOADING) {
        Spacer(modifier = Modifier.height(6.dp))
        LinearProgressIndicator(
            progress = { downloadState.progressPercent / 100f },
            modifier = Modifier.fillMaxWidth(),
            color = palette.accent,
            trackColor = palette.border
        )
    }
}
