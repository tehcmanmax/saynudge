package dev.tehcmanmax.saynudge.share

import dev.tehcmanmax.saynudge.data.db.ReminderEntity
import java.io.File

/** User-visible strings, MIME types and limits for sharing a reminder's voice audio + title. */
object ReminderShareContract {
    const val AUDIO_MIME_TYPE = "audio/wav"
    const val TEXT_MIME_TYPE = "text/plain"
    const val AUDIO_CHOOSER_TITLE = "Share Voice Reminder"
    const val TEXT_CHOOSER_TITLE = "Share Reminder"
    const val DEFAULT_SHARE_TEXT = "Voice reminder"
    const val AUDIO_UNAVAILABLE_NOTICE = "Voice audio file unavailable — sharing text only."
    const val NO_SHARE_APP_NOTICE = "No app available to share this reminder."

    /** Only directory exposed through FileProvider (`res/xml/file_paths.xml`), relative to `filesDir`. */
    const val VOICE_REMINDERS_DIR = "voice_reminders"
    const val FILE_PROVIDER_AUTHORITY_SUFFIX = ".fileprovider"

    /** WAV RIFF header size; a file must be strictly larger to contain any audio. */
    const val WAV_HEADER_BYTES = 44L
}

sealed interface ReminderSharePlan {
    val shareText: String

    data class AudioAndText(
        override val shareText: String,
        val audioFile: File,
        val mimeType: String = ReminderShareContract.AUDIO_MIME_TYPE
    ) : ReminderSharePlan

    data class TextOnlyFallback(
        override val shareText: String,
        val mimeType: String = ReminderShareContract.TEXT_MIME_TYPE,
        val noticeMessage: String = ReminderShareContract.AUDIO_UNAVAILABLE_NOTICE
    ) : ReminderSharePlan
}

/** Reminder title only; falls back to the raw transcript, then a generic label, when blank. */
fun resolveReminderShareText(reminder: ReminderEntity): String {
    val title = reminder.title.trim()
    if (title.isNotEmpty()) return title
    val transcript = reminder.rawTranscript.trim()
    if (transcript.isNotEmpty()) return transcript
    return ReminderShareContract.DEFAULT_SHARE_TEXT
}

/**
 * Returns the audio file only if it is a readable regular file larger than the WAV header whose
 * canonical path lies strictly inside [allowedAudioDir] (rejects `..` traversal, symlink escapes,
 * and sibling-prefix directories such as `voice_reminders_evil/`). Never modifies the file.
 */
fun validateShareableAudioFile(audioFilePath: String, allowedAudioDir: File): File? {
    if (audioFilePath.isBlank()) return null
    return runCatching {
        val file = File(audioFilePath)
        val canonicalFile = file.canonicalFile
        val canonicalDir = allowedAudioDir.canonicalFile
        val isInsideAllowedDir = canonicalFile.toPath().startsWith(canonicalDir.toPath()) &&
            canonicalFile != canonicalDir
        val isValidAudio = isInsideAllowedDir &&
            canonicalFile.isFile &&
            canonicalFile.canRead() &&
            canonicalFile.length() > ReminderShareContract.WAV_HEADER_BYTES
        if (isValidAudio) file else null
    }.getOrNull()
}

fun resolveReminderSharePlan(
    reminder: ReminderEntity,
    allowedAudioDir: File
): ReminderSharePlan {
    val shareText = resolveReminderShareText(reminder)
    val audioFile = validateShareableAudioFile(reminder.audioFilePath, allowedAudioDir)
    return if (audioFile != null) {
        ReminderSharePlan.AudioAndText(shareText = shareText, audioFile = audioFile)
    } else {
        ReminderSharePlan.TextOnlyFallback(shareText = shareText)
    }
}

/**
 * Platform-agnostic description of the `ACTION_SEND` share intent. [streamUri] (with
 * [grantReadUriPermission]) is only ever set for audio shares; text-only shares carry no stream,
 * no ClipData URI and no title extra.
 */
data class ReminderShareIntentSpec<out U>(
    val mimeType: String,
    val chooserTitle: String,
    val text: String,
    val subject: String,
    val title: String?,
    val streamUri: U?,
    val grantReadUriPermission: Boolean,
    val noticeMessage: String?
)

/**
 * Maps a [plan] to the intent to launch. [resolveContentUri] resolves the FileProvider
 * `content://` URI; if it throws (e.g. `IllegalArgumentException`), sharing degrades cleanly
 * to the text-only fallback with its notice.
 */
fun <U : Any> buildReminderShareIntentSpec(
    plan: ReminderSharePlan,
    resolveContentUri: (File) -> U
): ReminderShareIntentSpec<U> {
    val fallback = when (plan) {
        is ReminderSharePlan.TextOnlyFallback -> plan
        is ReminderSharePlan.AudioAndText -> {
            val contentUri = try {
                resolveContentUri(plan.audioFile)
            } catch (_: Exception) {
                null
            }
            if (contentUri != null) {
                return ReminderShareIntentSpec(
                    mimeType = plan.mimeType,
                    chooserTitle = ReminderShareContract.AUDIO_CHOOSER_TITLE,
                    text = plan.shareText,
                    subject = plan.shareText,
                    title = plan.shareText,
                    streamUri = contentUri,
                    grantReadUriPermission = true,
                    noticeMessage = null
                )
            }
            ReminderSharePlan.TextOnlyFallback(shareText = plan.shareText)
        }
    }
    return ReminderShareIntentSpec(
        mimeType = fallback.mimeType,
        chooserTitle = ReminderShareContract.TEXT_CHOOSER_TITLE,
        text = fallback.shareText,
        subject = fallback.shareText,
        title = null,
        streamUri = null,
        grantReadUriPermission = false,
        noticeMessage = fallback.noticeMessage
    )
}
