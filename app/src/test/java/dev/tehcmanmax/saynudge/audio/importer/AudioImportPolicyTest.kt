package dev.tehcmanmax.saynudge.audio.importer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.FileNotFoundException
import java.io.IOException

class AudioImportPolicyTest {

    @Test
    fun durationPolicy_boundaries() {
        assertEquals(ImportError.EMPTY, AudioImportPolicy.validateDuration(0))
        assertEquals(ImportError.EMPTY, AudioImportPolicy.validateDuration(499))
        assertNull(AudioImportPolicy.validateDuration(500))
        assertNull(AudioImportPolicy.validateDuration(30_000))
        assertNull(AudioImportPolicy.validateDuration(600_000))
        assertEquals(ImportError.TOO_LONG, AudioImportPolicy.validateDuration(600_001))
    }

    @Test
    fun declaredDuration_onlyRejectsKnownOversize() {
        assertNull(AudioImportPolicy.declaredDurationError(null))
        assertNull(AudioImportPolicy.declaredDurationError(-1))
        assertNull(AudioImportPolicy.declaredDurationError(600_000))
        assertEquals(ImportError.TOO_LONG, AudioImportPolicy.declaredDurationError(600_001))
    }

    @Test
    fun uriScheme_onlyContentAccepted() {
        assertTrue(AudioImportPolicy.isAcceptedUriScheme("content"))
        assertTrue(AudioImportPolicy.isAcceptedUriScheme("CONTENT"))
        for (bad in listOf("file", "http", "https", "android.resource", "ftp", "", null)) {
            assertFalse("$bad must be rejected", AudioImportPolicy.isAcceptedUriScheme(bad))
        }
    }

    @Test
    fun importUri_rejectsOwnProviderAndNonContent() {
        val pkg = "dev.tehcmanmax.saynudge"
        assertTrue(AudioImportPolicy.isAcceptedImportUri("content", "com.android.providers.media.documents", pkg))
        assertTrue(AudioImportPolicy.isAcceptedImportUri("content", "com.google.android.apps.recorder.fileprovider", pkg))
        assertFalse(AudioImportPolicy.isAcceptedImportUri("content", "$pkg.fileprovider", pkg))
        assertFalse(AudioImportPolicy.isAcceptedImportUri("content", "DEV.TEHCMANMAX.SAYNUDGE.FileProvider", pkg))
        assertFalse(AudioImportPolicy.isAcceptedImportUri("content", pkg, pkg))
        assertFalse(AudioImportPolicy.isAcceptedImportUri("content", null, pkg))
        assertFalse(AudioImportPolicy.isAcceptedImportUri("file", "anything", pkg))
    }

    @Test
    fun messages_matchSpecCopy() {
        assertEquals("Couldn't read this audio file. Try another format.", ImportError.UNREADABLE.message)
        assertEquals("This audio is longer than 10 minutes. Trim it and try again.", ImportError.TOO_LONG.message)
        assertEquals("This audio file is empty.", ImportError.EMPTY.message)
        assertEquals("An import is already in progress.", ImportError.ALREADY_IMPORTING.message)
    }

    @Test
    fun errorMapping_typedErrorsKeptEverythingElseUnreadable() {
        assertEquals(ImportError.TOO_LONG, AudioImportPolicy.mapFailure(AudioImportException(ImportError.TOO_LONG)))
        assertEquals(ImportError.EMPTY, AudioImportPolicy.mapFailure(AudioImportException(ImportError.EMPTY)))
        for (e in listOf(
            SecurityException("permission revoked"),
            FileNotFoundException(),
            IOException("provider died"),
            IllegalStateException("codec"),
            IllegalArgumentException("bad source"),
            RuntimeException(),
            OutOfMemoryError()
        )) {
            assertEquals(e.toString(), ImportError.UNREADABLE, AudioImportPolicy.mapFailure(e))
        }
    }

    @Test
    fun pickerMimeTypes_audioAndOgg() {
        assertEquals(listOf("audio/*", "application/ogg"), AudioImportPolicy.PICKER_MIME_TYPES.toList())
    }

    @Test
    fun shareMimeTypes_audioAcceptedVideoRejected() {
        for (ok in listOf("audio/mpeg", "audio/mp4", "audio/x-wav", "AUDIO/OGG", "application/ogg", "*/*", null)) {
            assertTrue("$ok", AudioImportPolicy.isAcceptedShareMimeType(ok))
        }
        for (bad in listOf("video/mp4", "image/png", "text/plain", "application/pdf")) {
            assertFalse(bad, AudioImportPolicy.isAcceptedShareMimeType(bad))
        }
    }

    @Test
    fun shareIntent_importsOncePerFreshIntent() {
        fun should(
            action: String? = ShareImportIntentPolicy.ACTION_SEND,
            type: String? = "audio/mp4",
            restored: Boolean = false,
            history: Boolean = false,
            consumed: Boolean = false
        ) = ShareImportIntentPolicy.shouldImport(action, type, restored, history, consumed)

        assertTrue(should())
        assertTrue(should(type = "application/ogg"))
        assertFalse("rotation / process recreation", should(restored = true))
        assertFalse("relaunch from Recents", should(history = true))
        assertFalse("already handled", should(consumed = true))
        assertFalse("SEND_MULTIPLE unsupported", should(action = "android.intent.action.SEND_MULTIPLE"))
        assertFalse("launcher intent", should(action = "android.intent.action.MAIN", type = null))
        assertFalse("video", should(type = "video/mp4"))
    }
}
