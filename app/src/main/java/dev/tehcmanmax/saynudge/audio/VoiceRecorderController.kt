package dev.tehcmanmax.saynudge.audio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sqrt

data class RecordedAudioClip(
    val file: File,
    val durationMs: Long
)

/**
 * Atomically claimed recording session returned synchronously by
 * [VoiceRecorderController.beginStopForSave] so activity teardown or
 * [VoiceRecorderController.releaseImmediate] can never cancel its WAV flush
 * or delete its audio file before [VoiceRecorderController.awaitClip] finishes.
 */
data class PendingStopSession(
    internal val job: Job?,
    internal val file: File,
    internal val durationMs: Long
)

/**
 * Read-only tap on the PCM frames of one recording (e.g. the "say nudge" keyword detector).
 * Called on the recorder's read thread: implementations must copy [samples] if they keep them,
 * must return quickly, and can never alter the saved WAV. [frameEndMs] is recorded-audio time
 * (sample based) and [rms] the normalised frame RMS (0..1 of full scale).
 */
fun interface PcmFrameListener {
    fun onPcmFrame(samples: ShortArray, count: Int, frameEndMs: Long, rms: Float)
}

/**
 * Process-wide 16 kHz mono 16-bit PCM WAV recorder with deterministic, immediate hardware
 * microphone release. Stopping immediately calls [AudioRecord.stop] to unblock any pending
 * [AudioRecord.read] call and clears Android's microphone indicator without delay.
 */
class VoiceRecorderController(
    private val context: Context,
    private val scope: CoroutineScope
) {
    companion object {
        const val SAMPLE_RATE = 16_000
        private const val CHANNELS = 1
        private const val BITS_PER_SAMPLE = 16
        private const val WAVEFORM_SAMPLES = 48
        private const val READ_CHUNK_SHORTS = 512 // 32 ms per waveform frame (~31 fps)
        private const val MIN_VALID_DURATION_MS = 250L
    }

    private val idleAmplitudes = List(WAVEFORM_SAMPLES) { 0.04f }
    private val recorderLock = Any()

    private val _isRecording = MutableStateFlow(false)
    val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()

    private val _amplitudes = MutableStateFlow(idleAmplitudes)
    val amplitudes: StateFlow<List<Float>> = _amplitudes.asStateFlow()

    private val _currentLevel = MutableStateFlow(0.04f)
    val currentLevel: StateFlow<Float> = _currentLevel.asStateFlow()

    private val _elapsedMs = MutableStateFlow(0L)
    val elapsedMs: StateFlow<Long> = _elapsedMs.asStateFlow()

    @Volatile
    private var activeAudioRecord: AudioRecord? = null

    @Volatile
    private var recordJob: Job? = null

    @Volatile
    private var activeFile: File? = null

    @Volatile
    private var startedAtMs: Long = 0L

    @Volatile
    private var stoppingSessionJob: Job? = null

    private class AttachedFrameListener(val recordingId: Long, val listener: PcmFrameListener)

    /** Frame taps of the current recording (copy-on-write: read lock-free on the read thread). */
    @Volatile
    private var attachedFrameListeners: List<AttachedFrameListener> = emptyList()

    @Volatile
    private var activeRecordingId: Long? = null

    private var recordingCounter = 0L

    fun hasActiveCapture(): Boolean = synchronized(recorderLock) {
        _isRecording.value || activeFile != null || recordJob != null
    }

    /** Id of the recording currently capturing audio, or null when idle / stopping. */
    fun activeRecordingId(): Long? = synchronized(recorderLock) {
        if (_isRecording.value) activeRecordingId else null
    }

    /**
     * Attaches a frame tap to the recording [recordingId] only if it is still capturing. Several
     * taps can share one recording (keyword stop, silence auto-stop). Taps are detached
     * automatically when that recording stops, so they can never leak into a later recording
     * (such as Edit-Reminder dictation).
     */
    fun attachFrameListener(recordingId: Long, listener: PcmFrameListener): Boolean =
        synchronized(recorderLock) {
            if (!_isRecording.value || activeRecordingId != recordingId) return false
            attachedFrameListeners = attachedFrameListeners + AttachedFrameListener(recordingId, listener)
            true
        }

    private fun detachFrameListenerLocked(recordingId: Long?) {
        attachedFrameListeners = if (recordingId == null) {
            emptyList()
        } else {
            attachedFrameListeners.filterNot { it.recordingId == recordingId }
        }
    }

    private fun detachSingleFrameListenerLocked(attached: AttachedFrameListener) {
        attachedFrameListeners = attachedFrameListeners.filterNot { it === attached }
    }

    @SuppressLint("MissingPermission")
    fun startRecording(customOutputFile: File? = null): Boolean {
        val outputFile: File
        val audioRecord: AudioRecord

        synchronized(recorderLock) {
            if (_isRecording.value || activeAudioRecord != null || stoppingSessionJob != null) {
                return _isRecording.value
            }

            outputFile = customOutputFile?.also { it.parentFile?.mkdirs() } ?: run {
                val dir = File(context.filesDir, "voice_reminders").apply { mkdirs() }
                File(
                    dir,
                    "rec_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(8)}.wav"
                )
            }

            val minBuf = AudioRecord.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(2048)

            val bufferBytes = minBuf * 2
            audioRecord = createAudioRecord(bufferBytes) ?: return false
            val recordingId = ++recordingCounter
            activeRecordingId = recordingId
            attachedFrameListeners = emptyList()
            activeAudioRecord = audioRecord
            activeFile = outputFile
            startedAtMs = System.currentTimeMillis()
            _elapsedMs.value = 0L
            _currentLevel.value = 0.04f
            _amplitudes.value = idleAmplitudes
            _isRecording.value = true

            recordJob = scope.launch(Dispatchers.IO) {
                var currentRecord = audioRecord
                val pcmBuffer = ShortArray(READ_CHUNK_SHORTS)
                // Fresh state per recording so one take's rumble never leaks into the next.
                val highPass = HighPassFilter(SAMPLE_RATE)
                val byteBuffer = ByteBuffer.allocate(pcmBuffer.size * 2).order(ByteOrder.LITTLE_ENDIAN)
                val rolling = ArrayDeque<Float>(WAVEFORM_SAMPLES).apply {
                    repeat(WAVEFORM_SAMPLES) { addLast(0.04f) }
                }
                var smoothed = 0.04f
                var totalDataBytes = 0L
                var totalSamples = 0L

                try {
                    if (!_isRecording.value) return@launch
                    FileOutputStream(outputFile).use { fos ->
                        // Reserve 44-byte RIFF/WAVE header placeholder
                        fos.write(ByteArray(44))
                        currentRecord = startOrFallbackToMic(currentRecord, bufferBytes) ?: return@launch

                        while (isActive && _isRecording.value) {
                            val readShorts = currentRecord.read(pcmBuffer, 0, pcmBuffer.size)
                            if (readShorts > 0) {
                                // Filter in place first: the WAV, the level meter and every frame
                                // tap (keyword spotter, silence auto-stop) see the same clean PCM.
                                highPass.process(pcmBuffer, readShorts)
                                byteBuffer.clear()
                                var sumSquares = 0.0
                                var peakAbs = 0
                                for (i in 0 until readShorts) {
                                    val s = pcmBuffer[i]
                                    byteBuffer.putShort(s)
                                    sumSquares += s.toDouble() * s.toDouble()
                                    val a = abs(s.toInt())
                                    if (a > peakAbs) peakAbs = a
                                }
                                fos.write(byteBuffer.array(), 0, readShorts * 2)
                                totalDataBytes += readShorts * 2L
                                totalSamples += readShorts

                                // Perceptual dBFS loudness blending RMS + peak so speech pops vividly
                                val rms = sqrt(sumSquares / readShorts)
                                dispatchFrame(recordingId, pcmBuffer, readShorts, totalSamples, rms)
                                val blended = rms * 0.72 + peakAbs * 0.28
                                val db = if (blended > 1.0) 20.0 * log10(blended / 32768.0) else -96.0
                                // Map -54 dBFS (quiet room) .. -12 dBFS (clear speech) -> 0.04..1.0
                                val target = ((db + 54.0) / 42.0).toFloat().coerceIn(0.04f, 1.0f)

                                smoothed = if (target > smoothed) {
                                    smoothed + (target - smoothed) * 0.65f
                                } else {
                                    smoothed + (target - smoothed) * 0.28f
                                }

                                if (rolling.size >= WAVEFORM_SAMPLES) rolling.removeFirst()
                                rolling.addLast(smoothed)
                                _currentLevel.value = smoothed
                                _amplitudes.value = rolling.toList()
                                _elapsedMs.value = System.currentTimeMillis() - startedAtMs
                            } else if (readShorts < 0) {
                                break
                            }
                        }
                        fos.flush()
                    }
                    if (totalDataBytes > 0L) {
                        patchWavHeader(outputFile, totalDataBytes)
                    }
                } catch (_: Exception) {
                    // Preserve any flushed PCM bytes if hardware stops mid-read
                    if (totalDataBytes > 0L) {
                        runCatching { patchWavHeader(outputFile, totalDataBytes) }
                    }
                } finally {
                    withContext(NonCancellable) {
                        synchronized(recorderLock) { detachFrameListenerLocked(recordingId) }
                        releaseAudioRecord(currentRecord)
                        _isRecording.value = false
                    }
                }
            }
        }
        return true
    }

    private fun dispatchFrame(
        recordingId: Long,
        pcm: ShortArray,
        count: Int,
        totalSamples: Long,
        rms: Double
    ) {
        val listeners = attachedFrameListeners
        if (listeners.isEmpty()) return
        val frameEndMs = totalSamples * 1_000L / SAMPLE_RATE
        val normalisedRms = (rms / 32768.0).toFloat()
        for (attached in listeners) {
            if (attached.recordingId != recordingId) continue
            try {
                attached.listener.onPcmFrame(pcm, count, frameEndMs, normalisedRms)
            } catch (_: Throwable) {
                // A frame tap can never disturb the recording itself (or the other taps).
                synchronized(recorderLock) { detachSingleFrameListenerLocked(attached) }
            }
        }
    }

    /**
     * Opens the microphone, preferring [MediaRecorder.AudioSource.VOICE_RECOGNITION]. The Android
     * CDD requires that source to have noise suppression and automatic gain control off by default
     * and recommends a flat response (±3 dB, 100 Hz to 4 kHz): the steady, unprocessed speech that
     * Whisper, Silero VAD and the keyword spotter were trained on. [MediaRecorder.AudioSource.MIC]
     * may carry device-specific AGC or noise gating that pumps the level between words, so it is
     * only the fallback for devices that refuse to initialise VOICE_RECOGNITION.
     */
    @SuppressLint("MissingPermission")
    private fun createAudioRecord(
        bufferBytes: Int,
        sources: IntArray = intArrayOf(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.MIC
        )
    ): AudioRecord? {
        for (source in sources) {
            val candidate = try {
                AudioRecord(
                    source,
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufferBytes
                )
            } catch (_: SecurityException) {
                return null
            } catch (_: IllegalArgumentException) {
                null
            }
            if (candidate != null) {
                if (candidate.state == AudioRecord.STATE_INITIALIZED) {
                    return candidate
                }
                runCatching { candidate.release() }
            }
        }
        return null
    }

    /**
     * Starts [record]. If the preferred VOICE_RECOGNITION source initialised but fails to enter
     * [AudioRecord.RECORDSTATE_RECORDING] on this device, releases it first and falls back to
     * [MediaRecorder.AudioSource.MIC] while the session is still active.
     */
    @SuppressLint("MissingPermission")
    private fun startOrFallbackToMic(record: AudioRecord, bufferBytes: Int): AudioRecord? {
        runCatching { record.startRecording() }
        if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) return record
        if (record.audioSource == MediaRecorder.AudioSource.MIC || !_isRecording.value) return null

        // Release the failed VOICE_RECOGNITION instance first so single-capture HALs allow MIC.
        val releasedFirst = synchronized(recorderLock) {
            if (_isRecording.value && activeAudioRecord === record) {
                activeAudioRecord = null
                true
            } else {
                false
            }
        }
        if (!releasedFirst) return null
        runCatching { record.release() }

        val fallback = createAudioRecord(bufferBytes, intArrayOf(MediaRecorder.AudioSource.MIC))
            ?: return null
        val started = synchronized(recorderLock) {
            if (!_isRecording.value || activeAudioRecord != null) {
                false
            } else {
                activeAudioRecord = fallback
                runCatching { fallback.startRecording() }
                if (fallback.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    true
                } else {
                    activeAudioRecord = null
                    false
                }
            }
        }
        if (!started) {
            runCatching { fallback.release() }
            return null
        }
        return fallback
    }

    /**
     * Synchronously stops hardware capture and atomically claims the active recording session
     * for saving. Once returned, neither Activity teardown nor [releaseImmediate] can cancel
     * the WAV flush or delete the recorded audio file.
     */
    fun beginStopForSave(): PendingStopSession? {
        synchronized(recorderLock) {
            val file = activeFile ?: return null
            _isRecording.value = false
            detachFrameListenerLocked(null)
            activeRecordingId = null
            // Immediately stop hardware AudioRecord so read() unblocks and OS mic indicator turns off
            stopActiveHardwareLocked()
            val job = recordJob
            recordJob = null
            activeFile = null
            stoppingSessionJob = job
            val duration = (System.currentTimeMillis() - startedAtMs).coerceAtLeast(0L)
            return PendingStopSession(job = job, file = file, durationMs = duration)
        }
    }

    /**
     * Awaits completion of the WAV write/header patch for a session claimed via [beginStopForSave]
     * and returns the validated [RecordedAudioClip], or null if the clip was too short/empty.
     */
    suspend fun awaitClip(session: PendingStopSession): RecordedAudioClip? {
        try {
            session.job?.join()
        } finally {
            synchronized(recorderLock) {
                if (stoppingSessionJob === session.job) {
                    stoppingSessionJob = null
                }
                releaseActiveHardwareLocked()
            }
            resetUiMeters()
        }

        if (!session.file.exists() || session.durationMs < MIN_VALID_DURATION_MS || session.file.length() <= 44L) {
            withContext(Dispatchers.IO) { runCatching { session.file.delete() } }
            return null
        }
        return RecordedAudioClip(file = session.file, durationMs = session.durationMs)
    }

    suspend fun stopRecording(): RecordedAudioClip? {
        val session = beginStopForSave() ?: return null
        return awaitClip(session)
    }

    suspend fun cancelRecording() {
        val clip = stopRecording()
        withContext(Dispatchers.IO) { clip?.file?.delete() }
    }

    /**
     * Synchronous non-blocking emergency release used from Activity/ViewModel teardown so
     * an unclaimed microphone capture is guaranteed to stop immediately without disturbing
     * any recording already handed off via [beginStopForSave].
     */
    fun releaseImmediate() {
        val jobToCancel: Job?
        val orphanFile: File?
        val hasSavingSession: Boolean
        synchronized(recorderLock) {
            _isRecording.value = false
            detachFrameListenerLocked(null)
            activeRecordingId = null
            stopActiveHardwareLocked()
            jobToCancel = recordJob
            recordJob = null
            orphanFile = activeFile
            activeFile = null
            hasSavingSession = stoppingSessionJob != null
        }
        jobToCancel?.cancel()
        if (!hasSavingSession) {
            synchronized(recorderLock) {
                if (stoppingSessionJob == null) {
                    releaseActiveHardwareLocked()
                }
            }
            resetUiMeters()
        }
        if (orphanFile != null) {
            scope.launch(Dispatchers.IO) { runCatching { orphanFile.delete() } }
        }
    }

    private fun stopActiveHardwareLocked() {
        activeAudioRecord?.let { rec ->
            runCatching {
                if (rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    rec.stop()
                }
            }
        }
    }

    private fun releaseActiveHardwareLocked() {
        val rec = activeAudioRecord ?: return
        activeAudioRecord = null
        runCatching {
            if (rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                rec.stop()
            }
        }
        runCatching { rec.release() }
    }

    private fun releaseAudioRecord(record: AudioRecord) {
        synchronized(recorderLock) {
            if (activeAudioRecord === record) {
                activeAudioRecord = null
            }
        }
        runCatching {
            if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                record.stop()
            }
        }
        runCatching { record.release() }
    }

    private fun resetUiMeters() {
        _currentLevel.value = 0.04f
        _amplitudes.value = idleAmplitudes
        _elapsedMs.value = 0L
    }

    private fun patchWavHeader(file: File, pcmDataBytes: Long) {
        if (!file.exists()) return
        val byteRate = SAMPLE_RATE * CHANNELS * BITS_PER_SAMPLE / 8
        val blockAlign = (CHANNELS * BITS_PER_SAMPLE / 8).toShort()
        val riffChunkSize = (36L + pcmDataBytes).toInt()
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(riffChunkSize)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16)
            putShort(1)
            putShort(CHANNELS.toShort())
            putInt(SAMPLE_RATE)
            putInt(byteRate)
            putShort(blockAlign)
            putShort(BITS_PER_SAMPLE.toShort())
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(pcmDataBytes.toInt())
        }.array()

        RandomAccessFile(file, "rw").use { raf ->
            raf.seek(0)
            raf.write(header)
        }
    }
}
