package dev.tehcmanmax.saynudge.ai

import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import dev.tehcmanmax.saynudge.domain.NaturalDateParser
import dev.tehcmanmax.saynudge.domain.TranscriptionResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.FileInputStream
import java.time.ZonedDateTime
import kotlin.coroutines.resume

/**
 * 100% local, zero-network speech recognition & date parsing engine.
 * On Android 13+ (API 33+) with on-device recognition available, streams raw 16kHz PCM
 * from the saved WAV file directly into [SpeechRecognizer.createOnDeviceSpeechRecognizer]
 * via [RecognizerIntent.EXTRA_AUDIO_SOURCE].
 * If an on-device language pack is not installed yet, preserves the voice audio cleanly
 * with an editable placeholder reminder so zero recordings are ever lost offline.
 */
class OnDeviceOfflineEngine(
    private val context: Context
) : SpeechTranscriptionEngine {

    companion object {
        private const val WAV_HEADER_BYTES = 44
        private const val SAMPLE_RATE_HZ = 16_000
        private const val OFFLINE_TIMEOUT_MS = 18_000L
    }

    override suspend fun transcribeAndParse(audioFile: File, now: ZonedDateTime): TranscriptionResult {
        val transcript = if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            SpeechRecognizer.isOnDeviceRecognitionAvailable(context) &&
            audioFile.exists() &&
            audioFile.length() > WAV_HEADER_BYTES
        ) {
            runOnDeviceAudioSourceRecognition(audioFile)
        } else {
            null
        }

        if (transcript.isNullOrBlank()) {
            return TranscriptionResult(
                rawTranscript = "",
                reminderTitle = "Voice reminder (offline audio saved)",
                scheduledDate = null,
                scheduledTime = null,
                hasExplicitDate = false,
                engineLabel = "Offline Audio",
                usedNetwork = false,
                warningMessage = "Saved offline audio. Install an Android offline speech pack or switch to online AI mode for automatic text transcription."
            )
        }

        val parsed = NaturalDateParser.parse(transcript, now)
        return TranscriptionResult(
            rawTranscript = transcript,
            reminderTitle = parsed.cleanedText,
            scheduledDate = parsed.scheduledDate,
            scheduledTime = parsed.scheduledTime,
            hasExplicitDate = parsed.hasExplicitDate,
            engineLabel = "On-Device Offline",
            usedNetwork = false
        )
    }

    private suspend fun runOnDeviceAudioSourceRecognition(wavFile: File): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null

        val pipe = runCatching { ParcelFileDescriptor.createPipe() }.getOrNull() ?: return null
        val readEnd = pipe[0]
        val writeEnd = pipe[1]

        // Stream PCM bytes (skipping the 44-byte WAV header) into the pipe on IO dispatcher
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
                        input.copyTo(out, bufferSize = 4096)
                        out.flush()
                    }
                }
            }
        }.apply {
            name = "saynudge-pcm-pipe"
            isDaemon = true
            start()
        }

        return try {
            withTimeoutOrNull(OFFLINE_TIMEOUT_MS) {
                withContext(Dispatchers.Main) {
                    suspendCancellableCoroutine<String?> { continuation ->
                        val recognizer = runCatching {
                            SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
                        }.getOrNull()

                        if (recognizer == null) {
                            runCatching { readEnd.close() }
                            if (continuation.isActive) continuation.resume(null)
                            return@suspendCancellableCoroutine
                        }

                        var finished = false
                        fun finishWith(value: String?) {
                            if (finished) return
                            finished = true
                            runCatching { recognizer.destroy() }
                            runCatching { readEnd.close() }
                            if (continuation.isActive) continuation.resume(value)
                        }

                        recognizer.setRecognitionListener(object : RecognitionListener {
                            override fun onReadyForSpeech(params: Bundle?) = Unit
                            override fun onBeginningOfSpeech() = Unit
                            override fun onRmsChanged(rmsdB: Float) = Unit
                            override fun onBufferReceived(buffer: ByteArray?) = Unit
                            override fun onEndOfSpeech() = Unit
                            override fun onEvent(eventType: Int, params: Bundle?) = Unit
                            override fun onPartialResults(partialResults: Bundle?) = Unit

                            override fun onError(error: Int) {
                                finishWith(null)
                            }

                            override fun onResults(results: Bundle?) {
                                val text = results
                                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                                    ?.firstOrNull()
                                finishWith(text)
                            }
                        })

                        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                            putExtra(
                                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                            )
                            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, readEnd)
                            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                            putExtra(
                                RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING,
                                AudioFormat.ENCODING_PCM_16BIT
                            )
                            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, SAMPLE_RATE_HZ)
                        }

                        continuation.invokeOnCancellation {
                            runCatching { recognizer.cancel() }
                            runCatching { recognizer.destroy() }
                            runCatching { readEnd.close() }
                        }

                        runCatching { recognizer.startListening(intent) }
                            .onFailure { finishWith(null) }
                    }
                }
            }
        } finally {
            runCatching { readEnd.close() }
            runCatching { writerThread.interrupt() }
        }
    }
}
