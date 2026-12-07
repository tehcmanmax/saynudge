package dev.tehcmanmax.saynudge.audio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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
 * Records 16 kHz mono 16-bit PCM WAV files directly to app-private storage while emitting
 * responsive perceptual dBFS loudness samples (~30fps) so the live voice waveform ripples
 * visibly whenever the user speaks—even at conversational or quiet volume.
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

    private val _isRecording = MutableStateFlow(false)
    val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()

    private val _amplitudes = MutableStateFlow(List(WAVEFORM_SAMPLES) { 0.04f })
    val amplitudes: StateFlow<List<Float>> = _amplitudes.asStateFlow()

    private val _currentLevel = MutableStateFlow(0.04f)
    val currentLevel: StateFlow<Float> = _currentLevel.asStateFlow()

    private val _elapsedMs = MutableStateFlow(0L)
    val elapsedMs: StateFlow<Long> = _elapsedMs.asStateFlow()

    private var recordJob: Job? = null
    private var activeFile: File? = null
    private var startedAtMs: Long = 0L

    @SuppressLint("MissingPermission")
    fun startRecording(): Boolean {
        if (_isRecording.value) return true

        val dir = File(context.filesDir, "voice_reminders").apply { mkdirs() }
        val outputFile = File(
            dir,
            "rec_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(8)}.wav"
        )

        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(2048)

        val audioRecord = createAudioRecord(minBuf * 2) ?: return false

        activeFile = outputFile
        startedAtMs = System.currentTimeMillis()
        _elapsedMs.value = 0L
        _currentLevel.value = 0.04f
        _amplitudes.value = List(WAVEFORM_SAMPLES) { 0.04f }
        _isRecording.value = true

        recordJob = scope.launch(Dispatchers.IO) {
            val pcmBuffer = ShortArray(READ_CHUNK_SHORTS)
            val byteBuffer = ByteBuffer.allocate(pcmBuffer.size * 2).order(ByteOrder.LITTLE_ENDIAN)
            val rolling = ArrayDeque<Float>(WAVEFORM_SAMPLES).apply {
                repeat(WAVEFORM_SAMPLES) { addLast(0.04f) }
            }
            var smoothed = 0.04f
            var totalDataBytes = 0L

            try {
                FileOutputStream(outputFile).use { fos ->
                    // Reserve 44-byte RIFF/WAVE header placeholder
                    fos.write(ByteArray(44))
                    audioRecord.startRecording()

                    while (isActive && _isRecording.value) {
                        val readShorts = audioRecord.read(pcmBuffer, 0, pcmBuffer.size)
                        if (readShorts > 0) {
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

                            // Perceptual dBFS loudness blending RMS + peak so speech pops vividly
                            val rms = sqrt(sumSquares / readShorts)
                            val blended = rms * 0.72 + peakAbs * 0.28
                            val db = if (blended > 1.0) 20.0 * log10(blended / 32768.0) else -96.0
                            // Map -54 dBFS (quiet room) .. -12 dBFS (clear speech) -> 0.04..1.0
                            val target = ((db + 54.0) / 42.0).toFloat().coerceIn(0.04f, 1.0f)

                            // Fast attack for crisp syllable spikes, gentle decay for fluid visuals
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
                        }
                    }
                    fos.flush()
                }
                patchWavHeader(outputFile, totalDataBytes)
            } finally {
                runCatching {
                    if (audioRecord.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                        audioRecord.stop()
                    }
                }
                runCatching { audioRecord.release() }
            }
        }
        return true
    }

    @SuppressLint("MissingPermission")
    private fun createAudioRecord(bufferBytes: Int): AudioRecord? {
        // Prefer standard MIC for full dynamic microphone gain; fall back to VOICE_RECOGNITION
        val sources = intArrayOf(
            MediaRecorder.AudioSource.MIC,
            MediaRecorder.AudioSource.VOICE_RECOGNITION
        )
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

    suspend fun stopRecording(): RecordedAudioClip? {
        if (!_isRecording.value) return null
        _isRecording.value = false
        recordJob?.join()
        recordJob = null

        val duration = (System.currentTimeMillis() - startedAtMs).coerceAtLeast(0L)
        val file = activeFile
        activeFile = null
        _currentLevel.value = 0.04f
        _amplitudes.value = List(WAVEFORM_SAMPLES) { 0.04f }
        _elapsedMs.value = 0L

        if (file == null || !file.exists() || duration < MIN_VALID_DURATION_MS || file.length() <= 44L) {
            withContext(Dispatchers.IO) { file?.delete() }
            return null
        }
        return RecordedAudioClip(file = file, durationMs = duration)
    }

    suspend fun cancelRecording() {
        val clip = stopRecording()
        withContext(Dispatchers.IO) { clip?.file?.delete() }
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
