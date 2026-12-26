package dev.tehcmanmax.saynudge.ai

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import dev.tehcmanmax.saynudge.domain.NaturalDateParser
import dev.tehcmanmax.saynudge.domain.OfflineModelOption
import dev.tehcmanmax.saynudge.domain.TranscriptionResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.FileInputStream
import java.time.LocalTime
import java.time.ZonedDateTime
import java.util.Locale
import kotlin.coroutines.resume

/**
 * 100% local, zero-network speech recognition & date parsing engine.
 *
 * Strategy:
 * 1. Primary (Self-Contained, Zero Mic Re-Acquisition): If an offline Vosk model is installed
 *    in Settings, transcribes the saved 16 kHz mono WAV file directly on CPU with zero Play
 *    Services and zero microphone access.
 * 2. Secondary (Android 13+ On-Device Audio-Source Recognizer ONLY): Streams the already-recorded
 *    WAV PCM bytes into [SpeechRecognizer.createOnDeviceSpeechRecognizer] via `EXTRA_AUDIO_SOURCE`
 *    (never invoking live-mic cloud recognizers) and strictly calls stopListening/cancel/destroy
 *    on completion or timeout.
 * 3. Safe fallback: Always preserves the voice audio cleanly with an actionable hint to download
 *    a compact ~40 MB Vosk model in Settings.
 */
class OnDeviceOfflineEngine(
    private val context: Context,
    private val voskModelManager: VoskModelManager
) : SpeechTranscriptionEngine {

    companion object {
        private const val WAV_HEADER_BYTES = 44
        private const val SAMPLE_RATE_HZ = 16_000
        private const val BYTES_PER_SECOND = SAMPLE_RATE_HZ * 2
        private const val BYTES_PER_50MS_CHUNK = 1_600 // 16kHz * 2 bytes/sample * 0.05s
        private const val PACING_SLEEP_MS = 45L
        private const val TRAILING_SILENCE_CHUNKS = 10 // 500ms silence flush for end-of-utterance
        private const val MIN_TIMEOUT_MS = 4_500L
        private const val MAX_TIMEOUT_MS = 12_000L
        /** Parakeetype may first load its ~630 MB model when "Keep model loaded" is off. */
        private const val PARAKEETYPE_EXTRA_MS = 30_000L
        private const val PARAKEETYPE_MAX_TIMEOUT_MS = 90_000L
        const val PARAKEETYPE_PACKAGE = "org.schabi.parakeetype"
        val PARAKEETYPE_SERVICE = ComponentName(
            PARAKEETYPE_PACKAGE,
            "org.schabi.parakeetype.recognition.ParakeetypeRecognitionService"
        )

        fun isParakeetypeInstalled(context: Context): Boolean = runCatching {
            context.packageManager.getPackageInfo(PARAKEETYPE_PACKAGE, 0)
        }.isSuccess

        /** Title of a reminder whose recording had no speech in it. */
        const val NO_SPEECH_TITLE = "No speech heard"

        /**
         * Result for a recording the local model's VAD found silent. The audio stays attached to
         * the reminder, but nothing is decoded, so no invented title such as "Thank you.".
         */
        fun noSpeechResult(engineLabel: String) = TranscriptionResult(
            rawTranscript = "",
            reminderTitle = NO_SPEECH_TITLE,
            scheduledDate = null,
            scheduledTime = null,
            hasExplicitDate = false,
            engineLabel = engineLabel,
            usedNetwork = false,
            warningMessage = "No speech heard in this recording. The audio is saved, so you can play it back or tap Edit."
        )
    }

    /** Hands the saved WAV to the installed Parakeetype app (shares its already-loaded model). */
    @Volatile
    var useParakeetype: Boolean = false

    @Volatile
    var preferredVoskModelId: String = OfflineModelOption.MOONSHINE_V2_TINY_EN.id

    override suspend fun transcribeAndParse(
        audioFile: File,
        now: ZonedDateTime,
        resetTime: LocalTime
    ): TranscriptionResult = transcribeAndParse(audioFile, now, resetTime) { it }

    override suspend fun transcribeAndParse(
        audioFile: File,
        now: ZonedDateTime,
        resetTime: LocalTime,
        transcriptCleaner: (String) -> String
    ): TranscriptionResult {
        // 0. Parakeetype app's recognizer (Android 13+): no second model copy in RAM
        if (useParakeetype && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            audioFile.length() > WAV_HEADER_BYTES && isParakeetypeInstalled(context)
        ) {
            val text = runAudioSourceRecognition(audioFile, PARAKEETYPE_SERVICE)
                .transcript?.let(transcriptCleaner)
            if (!text.isNullOrBlank()) {
                val parsed = NaturalDateParser.parse(text, now, resetTime)
                return TranscriptionResult(
                    rawTranscript = text,
                    reminderTitle = parsed.cleanedText,
                    scheduledDate = parsed.scheduledDate,
                    scheduledTime = parsed.scheduledTime,
                    hasExplicitDate = parsed.hasExplicitDate,
                    engineLabel = "Parakeetype",
                    usedNetwork = false
                )
            }
        }

        // 1. Local self-contained offline model (Sherpa-ONNX Parakeet/Whisper/Moonshine/SenseVoice or Vosk)
        val localResult = try {
            voskModelManager.transcribeWav(audioFile, preferredVoskModelId)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            null
        }?.let { it.copy(transcript = transcriptCleaner(it.transcript)) }

        if (localResult != null && localResult.transcript.isNotBlank()) {
            val parsed = NaturalDateParser.parse(localResult.transcript, now, resetTime)
            return TranscriptionResult(
                rawTranscript = localResult.transcript,
                reminderTitle = parsed.cleanedText,
                scheduledDate = parsed.scheduledDate,
                scheduledTime = parsed.scheduledTime,
                hasExplicitDate = parsed.hasExplicitDate,
                engineLabel = localResult.engineLabel,
                usedNetwork = false
            )
        }

        // The local model's VAD heard nothing: Android's recognizer would only spend seconds on silence.
        if (localResult?.noSpeech == true) {
            return noSpeechResult(localResult.engineLabel)
        }

        // 2. Android 13+ strictly on-device audio-source recognizer fallback
        val androidResult = if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            audioFile.exists() &&
            audioFile.length() > WAV_HEADER_BYTES
        ) {
            runAudioSourceRecognition(audioFile)
                .let { outcome -> outcome.copy(transcript = outcome.transcript?.let(transcriptCleaner)) }
        } else {
            AndroidSttOutcome(null, "Android 13+ required for built-in audio-source STT")
        }

        if (!androidResult.transcript.isNullOrBlank()) {
            val parsed = NaturalDateParser.parse(androidResult.transcript, now, resetTime)
            return TranscriptionResult(
                rawTranscript = androidResult.transcript,
                reminderTitle = parsed.cleanedText,
                scheduledDate = parsed.scheduledDate,
                scheduledTime = parsed.scheduledTime,
                hasExplicitDate = parsed.hasExplicitDate,
                engineLabel = "On-Device Offline",
                usedNetwork = false
            )
        }

        val hasOfflineModelInstalled = voskModelManager.refreshInstalledModels().isNotEmpty()
        val hint = if (hasOfflineModelInstalled) {
            "Offline audio saved, but no clear speech was recognized. Try speaking closer to the mic or tap Edit."
        } else {
            "Offline audio saved (${androidResult.reason ?: "no offline speech pack"}). Download Moonshine v2 (~29 MB), Parakeet, or Whisper in Settings → Offline Speech Models."
        }

        return TranscriptionResult(
            rawTranscript = "",
            reminderTitle = "Voice reminder (offline audio saved)",
            scheduledDate = null,
            scheduledTime = null,
            hasExplicitDate = false,
            engineLabel = "Offline Audio",
            usedNetwork = false,
            warningMessage = hint
        )
    }

    private data class AndroidSttOutcome(
        val transcript: String?,
        val reason: String? = null
    )

    /**
     * Streams the saved WAV's PCM into a recognizer via `EXTRA_AUDIO_SOURCE`: the platform
     * on-device recognizer (paced in real time) when [service] is null, otherwise that app's
     * recognition service (written as fast as it reads).
     */
    private suspend fun runAudioSourceRecognition(
        wavFile: File,
        service: ComponentName? = null
    ): AndroidSttOutcome {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return AndroidSttOutcome(null, "API < 33")
        }
        val paced = service == null
        // Strictly use on-device recognizers only; never create a default cloud/live-mic recognizer
        if (paced && !SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) {
            return AndroidSttOutcome(null, "on-device speech service not installed")
        }

        val pipe = runCatching { ParcelFileDescriptor.createPipe() }.getOrNull()
            ?: return AndroidSttOutcome(null, "pipe error")
        val readEnd = pipe[0]
        val writeEnd = pipe[1]

        val pcmBytes = (wavFile.length() - WAV_HEADER_BYTES).coerceAtLeast(0L)
        val clipDurationMs = (pcmBytes * 1_000L) / BYTES_PER_SECOND
        val timeoutMs = if (paced) {
            (clipDurationMs + 3_500L).coerceIn(MIN_TIMEOUT_MS, MAX_TIMEOUT_MS)
        } else {
            (clipDurationMs + PARAKEETYPE_EXTRA_MS).coerceAtMost(PARAKEETYPE_MAX_TIMEOUT_MS)
        }

        val writerThread = Thread {
            runCatching {
                ParcelFileDescriptor.AutoCloseOutputStream(writeEnd).use { out ->
                    FileInputStream(wavFile).use { input ->
                        var skipped = 0L
                        while (skipped < WAV_HEADER_BYTES) {
                            val s = input.skip(WAV_HEADER_BYTES - skipped)
                            if (s <= 0) break
                            skipped += s
                        }
                        val chunk = ByteArray(BYTES_PER_50MS_CHUNK)
                        while (!Thread.currentThread().isInterrupted) {
                            val read = input.read(chunk)
                            if (read <= 0) break
                            out.write(chunk, 0, read)
                            out.flush()
                            if (paced) Thread.sleep(PACING_SLEEP_MS)
                        }
                        if (!paced) return@use
                        val silence = ByteArray(BYTES_PER_50MS_CHUNK)
                        repeat(TRAILING_SILENCE_CHUNKS) {
                            if (Thread.currentThread().isInterrupted) return@repeat
                            out.write(silence)
                            out.flush()
                            Thread.sleep(PACING_SLEEP_MS)
                        }
                    }
                }
            }
        }.apply {
            name = "saynudge-pcm-paced-pipe"
            isDaemon = true
            start()
        }

        return try {
            withTimeoutOrNull(timeoutMs) {
                withContext(Dispatchers.Main) {
                    suspendCancellableCoroutine<AndroidSttOutcome> { continuation ->
                        val recognizer = runCatching {
                            if (service != null) {
                                SpeechRecognizer.createSpeechRecognizer(context, service)
                            } else {
                                SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
                            }
                        }.getOrNull()

                        if (recognizer == null) {
                            runCatching { readEnd.close() }
                            if (continuation.isActive) {
                                continuation.resume(AndroidSttOutcome(null, "on-device recognizer unavailable"))
                            }
                            return@suspendCancellableCoroutine
                        }

                        var finished = false
                        var latestPartial: String? = null
                        val mainHandler = Handler(Looper.getMainLooper())
                        fun releaseRecognizer() {
                            val teardown = {
                                runCatching { recognizer.stopListening() }
                                runCatching { recognizer.cancel() }
                                runCatching { recognizer.destroy() }
                                runCatching { readEnd.close() }
                            }
                            if (Looper.myLooper() == Looper.getMainLooper()) {
                                teardown()
                            } else {
                                mainHandler.post { teardown() }
                            }
                        }

                        fun finishWith(outcome: AndroidSttOutcome) {
                            if (finished) return
                            finished = true
                            releaseRecognizer()
                            if (continuation.isActive) continuation.resume(outcome)
                        }

                        recognizer.setRecognitionListener(object : RecognitionListener {
                            override fun onReadyForSpeech(params: Bundle?) = Unit
                            override fun onBeginningOfSpeech() = Unit
                            override fun onRmsChanged(rmsdB: Float) = Unit
                            override fun onBufferReceived(buffer: ByteArray?) = Unit
                            override fun onEndOfSpeech() = Unit
                            override fun onEvent(eventType: Int, params: Bundle?) = Unit

                            override fun onPartialResults(partialResults: Bundle?) {
                                val text = partialResults
                                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                                    ?.firstOrNull()
                                if (!text.isNullOrBlank()) latestPartial = text
                            }

                            override fun onError(error: Int) {
                                val fallback = latestPartial?.takeIf { it.isNotBlank() }
                                if (fallback != null) {
                                    finishWith(AndroidSttOutcome(fallback))
                                } else {
                                    finishWith(AndroidSttOutcome(null, mapSpeechError(error)))
                                }
                            }

                            override fun onResults(results: Bundle?) {
                                val text = results
                                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                                    ?.firstOrNull()
                                    ?.takeIf { it.isNotBlank() }
                                    ?: latestPartial
                                finishWith(AndroidSttOutcome(text))
                            }
                        })

                        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                            putExtra(
                                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                            )
                            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
                            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
                            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, readEnd)
                            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                            putExtra(
                                RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING,
                                AudioFormat.ENCODING_PCM_16BIT
                            )
                            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, SAMPLE_RATE_HZ)
                        }

                        continuation.invokeOnCancellation {
                            finished = true
                            releaseRecognizer()
                        }

                        runCatching { recognizer.startListening(intent) }
                            .onFailure { finishWith(AndroidSttOutcome(null, it.message)) }
                    }
                }
            } ?: AndroidSttOutcome(null, "offline speech recognition timed out")
        } finally {
            runCatching { writerThread.interrupt() }
            runCatching { writeEnd.close() }
            runCatching { readEnd.close() }
        }
    }

    private fun mapSpeechError(code: Int): String = when (code) {
        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
        SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "offline language pack not downloaded"
        SpeechRecognizer.ERROR_NO_MATCH -> "no speech matched"
        SpeechRecognizer.ERROR_AUDIO -> "audio stream error"
        SpeechRecognizer.ERROR_NETWORK,
        SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "system recognizer requires offline pack"
        else -> "speech error $code"
    }
}
