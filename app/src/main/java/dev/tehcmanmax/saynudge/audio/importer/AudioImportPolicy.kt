package dev.tehcmanmax.saynudge.audio.importer

/** User-visible import failures. Messages are shown verbatim in the status snackbar. */
enum class ImportError(val message: String) {
    UNREADABLE("Couldn't read this audio file. Try another format."),
    TOO_LONG("This audio is longer than 10 minutes. Trim it and try again."),
    EMPTY("This audio file is empty."),
    ALREADY_IMPORTING("An import is already in progress."),
    RECORDING_ACTIVE("Finish the current recording before importing audio."),
    CAPTURE_BUSY("Saynudge is still saving your last recording. Try again in a moment.")
}

/** Typed import failure carrying the [ImportError] to surface to the user. */
class AudioImportException(
    val error: ImportError,
    cause: Throwable? = null
) : Exception(error.message, cause)

/**
 * Pure (zero `android.*`) import rules so every limit, scheme and error mapping is JVM-testable.
 */
object AudioImportPolicy {
    const val MAX_DURATION_MS = 600_000L
    const val MIN_DURATION_MS = 500L

    /** MIME filter for the Storage Access Framework picker and the share intent-filter. */
    val PICKER_MIME_TYPES: Array<String> = arrayOf("audio/*", "application/ogg")

    /** Returns the error for a decoded duration outside the accepted range, or null if acceptable. */
    fun validateDuration(ms: Long): ImportError? = when {
        ms < MIN_DURATION_MS -> ImportError.EMPTY
        ms > MAX_DURATION_MS -> ImportError.TOO_LONG
        else -> null
    }

    /**
     * Early check from container/track metadata. Unknown or non-positive durations are not
     * rejected here because the limit is enforced again while decoding.
     */
    fun declaredDurationError(declaredMs: Long?): ImportError? =
        if (declaredMs != null && declaredMs > MAX_DURATION_MS) ImportError.TOO_LONG else null

    /** Only `content://` URIs explicitly granted via picker/share are read (never file/http/other). */
    fun isAcceptedUriScheme(scheme: String?): Boolean = scheme.equals("content", ignoreCase = true)

    /**
     * Full source check: `content://` only, and never one of Saynudge's own providers
     * (authority equal to or prefixed by the app's package), so another app can't make
     * Saynudge re-import its own private clips.
     */
    fun isAcceptedImportUri(scheme: String?, authority: String?, ownPackageName: String): Boolean {
        if (!isAcceptedUriScheme(scheme)) return false
        val auth = authority?.lowercase() ?: return false
        val own = ownPackageName.lowercase()
        return auth != own && !auth.startsWith("$own.")
    }

    /**
     * MIME types accepted on an incoming share. `null` / `*` wildcards are allowed because the
     * decoder decides; video and any other top-level type are refused.
     */
    fun isAcceptedShareMimeType(mimeType: String?): Boolean {
        val type = mimeType?.trim()?.lowercase() ?: return true
        if (type.isEmpty() || type == "*/*" || type == "*") return true
        return type.startsWith("audio/") || type == "application/ogg"
    }

    /**
     * Maps any decode/IO/provider failure to the user-facing error (never crashes): typed
     * [AudioImportException]s keep their error; revoked URI grants ([SecurityException]),
     * missing files, provider IO errors and `MediaCodec`/`MediaExtractor` failures
     * (`IllegalStateException`/`IllegalArgumentException`/`CodecException`) become [ImportError.UNREADABLE].
     */
    fun mapFailure(error: Throwable): ImportError =
        (error as? AudioImportException)?.error ?: ImportError.UNREADABLE
}

/**
 * Decides whether an incoming Activity intent should start exactly one import.
 * Pure so rotation / recreation / recents relaunch combinations are unit-tested.
 */
object ShareImportIntentPolicy {
    const val ACTION_SEND = "android.intent.action.SEND"
    const val EXTRA_CONSUMED = "dev.tehcmanmax.saynudge.extra.AUDIO_IMPORT_CONSUMED"

    fun shouldImport(
        action: String?,
        mimeType: String?,
        isRestoredInstance: Boolean,
        launchedFromHistory: Boolean,
        alreadyConsumed: Boolean
    ): Boolean =
        action == ACTION_SEND &&
            mimeType != null &&
            AudioImportPolicy.isAcceptedShareMimeType(mimeType) &&
            !isRestoredInstance &&
            !launchedFromHistory &&
            !alreadyConsumed
}
