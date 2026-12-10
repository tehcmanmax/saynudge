package dev.tehcmanmax.saynudge.ui

/**
 * Live captures shorter than [MIN_SAVED_RECORDING_MS] are treated as accidental or cancelled taps:
 * the audio file is deleted and no reminder is created. Applies only to voice captures, not to
 * Edit-Reminder dictation or imported audio files.
 */
internal object ShortRecordingPolicy {
    const val MIN_SAVED_RECORDING_MS = 2_000L
    const val DISCARDED_MESSAGE = "Recording too short — discarded."

    fun shouldDiscard(durationMs: Long): Boolean = durationMs < MIN_SAVED_RECORDING_MS
}
