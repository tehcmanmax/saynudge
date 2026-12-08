package dev.tehcmanmax.saynudge.share

import dev.tehcmanmax.saynudge.data.db.ReminderEntity
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class ReminderSharePlanTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var filesDir: File
    private lateinit var voiceDir: File

    @Before
    fun setUp() {
        filesDir = tmp.newFolder("files")
        voiceDir = File(filesDir, "voice_reminders").apply { mkdirs() }
    }

    // --- Share text selection (REQ-02) ---

    @Test
    fun shareTextIsStrictlyTheTrimmedTitleWhenTitleIsPresent() {
        val reminder = reminder(title = "  Call the dentist  ", rawTranscript = "uh remind me to call the dentist")
        assertEquals("Call the dentist", resolveReminderShareText(reminder))
    }

    @Test
    fun shareTextFallsBackToTrimmedTranscriptWhenTitleIsBlank() {
        val reminder = reminder(title = "   ", rawTranscript = "  buy oat milk \n")
        assertEquals("buy oat milk", resolveReminderShareText(reminder))
    }

    @Test
    fun shareTextFallsBackToGenericLabelWhenTitleAndTranscriptAreBlank() {
        val reminder = reminder(title = "", rawTranscript = " \t ")
        assertEquals("Voice reminder", resolveReminderShareText(reminder))
    }

    // --- Audio validation & plan resolution (REQ-02, REQ-03, REQ-06) ---

    @Test
    fun validWavInsideVoiceDirResolvesToAudioAndTextWithoutTouchingTheFile() {
        val wav = writeWav(File(voiceDir, "rec_1.wav"), totalBytes = 2_048)
        val before = wav.readBytes()

        val plan = resolveReminderSharePlan(reminder(title = " Pay rent ", audioFilePath = wav.absolutePath), voiceDir)

        assertTrue(plan is ReminderSharePlan.AudioAndText)
        plan as ReminderSharePlan.AudioAndText
        assertEquals("Pay rent", plan.shareText)
        assertEquals("audio/wav", plan.mimeType)
        assertEquals(wav.canonicalFile, plan.audioFile.canonicalFile)
        assertTrue(wav.exists())
        assertArrayEquals(before, wav.readBytes())
    }

    @Test
    fun wavOneByteLargerThanHeaderIsAccepted() {
        val wav = writeWav(File(voiceDir, "rec_45.wav"), totalBytes = 45)
        assertTrue(resolveReminderSharePlan(reminder(audioFilePath = wav.absolutePath), voiceDir) is ReminderSharePlan.AudioAndText)
    }

    @Test
    fun nestedFileInsideVoiceDirIsAccepted() {
        val nested = File(voiceDir, "2026/12").apply { mkdirs() }
        val wav = writeWav(File(nested, "rec.wav"), totalBytes = 512)
        assertTrue(resolveReminderSharePlan(reminder(audioFilePath = wav.absolutePath), voiceDir) is ReminderSharePlan.AudioAndText)
    }

    @Test
    fun blankPathFallsBackToTextOnly() {
        assertTextOnlyFallback(reminder(title = "Water plants", audioFilePath = ""), expectedText = "Water plants")
        assertTextOnlyFallback(reminder(title = "Water plants", audioFilePath = "   "), expectedText = "Water plants")
    }

    @Test
    fun missingOrDeletedFileFallsBackToTextOnly() {
        val wav = writeWav(File(voiceDir, "rec_deleted.wav"), totalBytes = 1_024)
        assertTrue(wav.delete())
        assertTextOnlyFallback(reminder(audioFilePath = wav.absolutePath))
    }

    @Test
    fun emptyOrHeaderOnlyFileFallsBackToTextOnly() {
        val empty = File(voiceDir, "empty.wav").apply { writeBytes(ByteArray(0)) }
        val headerOnly = File(voiceDir, "header.wav").apply { writeBytes(ByteArray(44)) }
        assertTextOnlyFallback(reminder(audioFilePath = empty.absolutePath))
        assertTextOnlyFallback(reminder(audioFilePath = headerOnly.absolutePath))
    }

    @Test
    fun directoryPathFallsBackToTextOnly() {
        val dir = File(voiceDir, "not_a_file.wav").apply { mkdirs() }
        assertTextOnlyFallback(reminder(audioFilePath = dir.absolutePath))
        assertTextOnlyFallback(reminder(audioFilePath = voiceDir.absolutePath))
    }

    @Test
    fun unreadableFileFallsBackToTextOnly() {
        val wav = writeWav(File(voiceDir, "locked.wav"), totalBytes = 1_024)
        wav.setReadable(false, false)
        try {
            // Root (e.g. some CI containers) can read files regardless of mode bits.
            assumeFalse("Running with privileges that bypass file permissions", wav.canRead())
            assertTextOnlyFallback(reminder(audioFilePath = wav.absolutePath))
        } finally {
            wav.setReadable(true, false)
        }
    }

    @Test
    fun fileOutsideVoiceDirFallsBackToTextOnly() {
        val databases = File(filesDir.parentFile, "databases").apply { mkdirs() }
        val db = writeWav(File(databases, "saynudge.db"), totalBytes = 4_096)
        val sibling = writeWav(File(filesDir, "secret.wav"), totalBytes = 4_096)
        assertTextOnlyFallback(reminder(audioFilePath = db.absolutePath))
        assertTextOnlyFallback(reminder(audioFilePath = sibling.absolutePath))
    }

    @Test
    fun pathTraversalOutOfVoiceDirIsRejected() {
        val databases = File(filesDir.parentFile, "databases").apply { mkdirs() }
        writeWav(File(databases, "saynudge.db"), totalBytes = 4_096)
        val traversal = voiceDir.absolutePath + "/../../databases/saynudge.db"
        assertTrue(File(traversal).exists())
        assertTextOnlyFallback(reminder(audioFilePath = traversal))
    }

    @Test
    fun siblingDirectorySharingThePrefixIsRejected() {
        val evilDir = File(filesDir, "voice_reminders_evil").apply { mkdirs() }
        val evil = writeWav(File(evilDir, "rec.wav"), totalBytes = 4_096)
        assertTextOnlyFallback(reminder(audioFilePath = evil.absolutePath))
    }

    @Test
    fun symlinkInsideVoiceDirPointingOutsideIsRejected() {
        val secret = writeWav(File(filesDir, "datastore.preferences_pb"), totalBytes = 4_096)
        val link = File(voiceDir, "link.wav")
        Files.createSymbolicLink(link.toPath(), secret.toPath())
        assertTextOnlyFallback(reminder(audioFilePath = link.absolutePath))
    }

    @Test
    fun validateReturnsNullForDisallowedAndFileForAllowed() {
        val wav = writeWav(File(voiceDir, "ok.wav"), totalBytes = 100)
        assertEquals(wav.canonicalFile, validateShareableAudioFile(wav.absolutePath, voiceDir)?.canonicalFile)
        assertNull(validateShareableAudioFile("", voiceDir))
        assertNull(validateShareableAudioFile(File(voiceDir, "missing.wav").absolutePath, voiceDir))
    }

    // --- Intent spec construction (REQ-02, REQ-03) ---

    @Test
    fun audioPlanBuildsAudioWavSendSpecWithStreamGrantTitleAndNoNotice() {
        val wav = writeWav(File(voiceDir, "rec.wav"), totalBytes = 2_048)
        val plan = resolveReminderSharePlan(reminder(title = " Book flights ", audioFilePath = wav.absolutePath), voiceDir)
        var resolvedFile: File? = null

        val spec = buildReminderShareIntentSpec(plan) { file ->
            resolvedFile = file
            "content://dev.tehcmanmax.saynudge.fileprovider/voice_reminders/${file.name}"
        }

        assertEquals(wav.canonicalFile, resolvedFile?.canonicalFile)
        assertEquals("audio/wav", spec.mimeType)
        assertEquals("Share Voice Reminder", spec.chooserTitle)
        assertEquals("content://dev.tehcmanmax.saynudge.fileprovider/voice_reminders/rec.wav", spec.streamUri)
        assertEquals("Book flights", spec.text)
        assertEquals("Book flights", spec.subject)
        assertEquals("Book flights", spec.title)
        assertTrue(spec.grantReadUriPermission)
        assertNull(spec.noticeMessage)
        assertTrue(wav.exists())
    }

    @Test
    fun textOnlyPlanBuildsPlainTextSpecWithoutStreamAndWithNotice() {
        val plan = resolveReminderSharePlan(reminder(title = "Pick up parcel", audioFilePath = ""), voiceDir)
        var resolverCalled = false

        val spec = buildReminderShareIntentSpec(plan) { resolverCalled = true; "content://unexpected" }

        assertFalse("Disallowed/missing audio must never be resolved to a URI", resolverCalled)
        assertTextOnlySpec(spec, expectedText = "Pick up parcel")
    }

    @Test
    fun disallowedPathNeverReachesUriResolution() {
        val evilDir = File(filesDir, "voice_reminders_evil").apply { mkdirs() }
        val evil = writeWav(File(evilDir, "rec.wav"), totalBytes = 4_096)
        val plan = resolveReminderSharePlan(reminder(audioFilePath = evil.absolutePath), voiceDir)
        var resolverCalled = false

        val spec = buildReminderShareIntentSpec(plan) { resolverCalled = true; "content://unexpected" }

        assertFalse(resolverCalled)
        assertTextOnlySpec(spec, expectedText = "Call mom")
    }

    @Test
    fun uriResolutionFailureDegradesToTextOnlyWithNotice() {
        val wav = writeWav(File(voiceDir, "rec.wav"), totalBytes = 2_048)
        val plan = resolveReminderSharePlan(reminder(title = "Renew passport", audioFilePath = wav.absolutePath), voiceDir)

        val spec = buildReminderShareIntentSpec<String>(plan) {
            throw IllegalArgumentException("Failed to find configured root that contains ${it.path}")
        }

        assertTextOnlySpec(spec, expectedText = "Renew passport")
        assertTrue(wav.exists())
    }

    @Test
    fun contractConstantsMatchSpecWording() {
        assertEquals("audio/wav", ReminderShareContract.AUDIO_MIME_TYPE)
        assertEquals("text/plain", ReminderShareContract.TEXT_MIME_TYPE)
        assertEquals("Share Voice Reminder", ReminderShareContract.AUDIO_CHOOSER_TITLE)
        assertEquals("Share Reminder", ReminderShareContract.TEXT_CHOOSER_TITLE)
        assertEquals("Voice audio file unavailable — sharing text only.", ReminderShareContract.AUDIO_UNAVAILABLE_NOTICE)
        assertEquals("No app available to share this reminder.", ReminderShareContract.NO_SHARE_APP_NOTICE)
        assertEquals("voice_reminders", ReminderShareContract.VOICE_REMINDERS_DIR)
        assertEquals(".fileprovider", ReminderShareContract.FILE_PROVIDER_AUTHORITY_SUFFIX)
        assertEquals(44L, ReminderShareContract.WAV_HEADER_BYTES)
        val fallback = ReminderSharePlan.TextOnlyFallback(shareText = "x")
        assertEquals("text/plain", fallback.mimeType)
        assertEquals("Voice audio file unavailable — sharing text only.", fallback.noticeMessage)
    }

    private fun assertTextOnlyFallback(reminder: ReminderEntity, expectedText: String = reminder.title.trim()) {
        val plan = resolveReminderSharePlan(reminder, voiceDir)
        assertTrue("Expected TextOnlyFallback for '${reminder.audioFilePath}' but got $plan", plan is ReminderSharePlan.TextOnlyFallback)
        plan as ReminderSharePlan.TextOnlyFallback
        assertEquals(expectedText, plan.shareText)
        assertEquals("text/plain", plan.mimeType)
        assertEquals("Voice audio file unavailable — sharing text only.", plan.noticeMessage)
    }

    private fun assertTextOnlySpec(spec: ReminderShareIntentSpec<String>, expectedText: String) {
        assertEquals("text/plain", spec.mimeType)
        assertEquals("Share Reminder", spec.chooserTitle)
        assertEquals(expectedText, spec.text)
        assertEquals(expectedText, spec.subject)
        assertNull(spec.title)
        assertNull(spec.streamUri)
        assertFalse(spec.grantReadUriPermission)
        assertEquals("Voice audio file unavailable — sharing text only.", spec.noticeMessage)
    }

    private fun writeWav(file: File, totalBytes: Int): File {
        file.parentFile?.mkdirs()
        val bytes = ByteArray(totalBytes) { i -> (i % 127).toByte() }
        "RIFF".toByteArray().copyInto(bytes, 0, 0, minOf(4, totalBytes))
        file.writeBytes(bytes)
        return file
    }

    private fun reminder(
        title: String = "Call mom",
        rawTranscript: String = "remind me to call mom",
        audioFilePath: String = ""
    ) = ReminderEntity(
        id = 7L,
        title = title,
        rawTranscript = rawTranscript,
        audioFilePath = audioFilePath,
        audioDurationMs = 2_000L,
        createdAtMillis = 1_000L,
        expiresAtMillis = 10_000L
    )
}
