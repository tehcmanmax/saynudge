package dev.tehcmanmax.saynudge.share

import android.content.ClipData
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import dev.tehcmanmax.saynudge.data.db.ReminderEntity
import java.io.File

/**
 * Shares a reminder's recorded `.wav` audio together with its title via the system chooser,
 * using a least-privilege FileProvider `content://` URI (never `file://`). Falls back to a
 * text-only share (with [onStatusMessage] notice) when the audio is unavailable. Purely local:
 * no network access. The audio file on disk is never moved or deleted.
 *
 * @param launchInNewTask start the chooser in its own task so a host that finishes its task
 *   (e.g. the lock-screen capture overlay) cannot tear down the chooser or the chosen target.
 * @return true if the chooser was launched.
 */
fun Context.shareReminderAudioAndText(
    reminder: ReminderEntity,
    onStatusMessage: (String) -> Unit,
    launchInNewTask: Boolean = false
): Boolean {
    val plan = resolveReminderSharePlan(
        reminder = reminder,
        allowedAudioDir = File(filesDir, ReminderShareContract.VOICE_REMINDERS_DIR)
    )
    val spec = buildReminderShareIntentSpec(plan) { file ->
        val uri = FileProvider.getUriForFile(
            this,
            packageName + ReminderShareContract.FILE_PROVIDER_AUTHORITY_SUFFIX,
            file
        )
        require(uri.scheme == ContentResolver.SCHEME_CONTENT) { "Only content:// URIs may be shared" }
        uri
    }
    spec.noticeMessage?.let(onStatusMessage)

    val sendIntent = Intent(Intent.ACTION_SEND).apply {
        type = spec.mimeType
        putExtra(Intent.EXTRA_TEXT, spec.text)
        putExtra(Intent.EXTRA_SUBJECT, spec.subject)
        spec.title?.let { putExtra(Intent.EXTRA_TITLE, it) }
        spec.streamUri?.let { contentUri ->
            putExtra(Intent.EXTRA_STREAM, contentUri)
            clipData = ClipData.newRawUri(spec.text, contentUri)
        }
        if (spec.grantReadUriPermission) {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
    val chooser = Intent.createChooser(sendIntent, spec.chooserTitle).apply {
        if (launchInNewTask) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    return try {
        startActivity(chooser)
        true
    } catch (_: RuntimeException) {
        // ActivityNotFoundException, SecurityException, or a binder failure wrapped at launch.
        onStatusMessage(ReminderShareContract.NO_SHARE_APP_NOTICE)
        false
    }
}
