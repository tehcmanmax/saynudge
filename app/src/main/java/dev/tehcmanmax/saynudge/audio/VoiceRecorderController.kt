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
import kotlin.math.min
import kotlin.math.sqrt

data class RecordedAudioClip(
    val file: File,
    val durationMs: Long
)

/**
 * Records 16 kHz mono 16-bit PCM WAV files directly to app-private storage while emitting
 * live normalized amplitude bars for the real-time waveform visualizer.
 */
class VoiceRecorderController(
    private val context: Context,
    private val scope: CoroutineScope
) {
    companion object {
        const val SAMPLE_RATE = 16_000
        private const val CHANNELS = 1
        private const val BITS_PER_SAMPLE = 16
        private const val WAVEFORM_BARS = 44
        private const val MIN_VALID_DURATION_MS = 250L
    }

    private val _isRecording = MutableStateFlow(false)
    val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()

    private val _amplitudes = MutableStateFlow(List(WAVEFORM_BARS) { 0.06f })
    val amplitudes: StateFlow<List<Float>> = _amplitudes.asStateFlow()

    private val _elapsedMs = MutableStateFlow(0L)
    val elapsedMs: StateFlow<Long> = _elapsedMs.asStateFlow()

    private var recordJob: Job? = null
    private var activeFile: File? = null
    private var startedAtMs: Long = 0L

    @SuppressLint("MissingPermission")
    fun startRecording(): Boolean {
        if (_isRecording.value) return true

        val dir = File(context.filesDir, "voice_reminders").apply { mkdirs() }
        val outputFile = File(dir, "rec_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(8)}.wav")

        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(2048)

        val audioRecord = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuf * 2
            )
        } catch (_: SecurityException) {
            return false
        } catch (_: IllegalArgumentException) {
            return false
        }

        if (audioRecord.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { audioRecord.release() }
            return false
        }

        activeFile = outputFile
        startedAtMs = System.currentTimeMillis()
        _elapsedMs.value = 0L
        _amplitudes.value = List(WAVEFORM_BARS) { 0.06f }
        _isRecording.value = true

        recordJob = scope.launch(Dispatchers.IO) {
            val pcmBuffer = ShortArray(minBuf / 2)
            val byteBuffer = ByteBuffer.allocate(pcmBuffer.size * 2).order(ByteOrder.LITTLE_ENDIAN)
            val rolling = ArrayDeque<Float>(WAVEFORM_BARS).apply {
                repeat(WAVEFORM_BARS) { addLast(0.06f) }
            }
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
                            for (i in 0 until readShorts) {
                                val s = pcmBuffer[i]
                                byteBuffer.putShort(s)
                                sumSquares += s.toDouble() * s.toDouble()
                            }
                            fos.write(byteBuffer.array(), 0, readShorts * 2)
                            totalDataBytes += readShorts * 2L

                            val rms = sqrt(sumSquares / readShorts)
                            val normalized = min(1.0, rms / 11_000.0).toFloat().coerceIn(0.06f, 1.0f)
                            if (rolling.size >= WAVEFORM_BARS) rolling.removeFirst()
                            rolling.addLast(normalized)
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

    suspend fun stopRecording(): RecordedAudioClip? {
        if (!_isRecording.value) return null
        _isRecording.value = false
        recordJob?.join()
        recordJob = null

        val duration = (System.currentTimeMillis() - startedAtMs).coerceAtLeast(0L)
        val file = activeFile
        activeFile = null
        _amplitudes.value = List(WAVEFORM_BARS) { 0.06f }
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
            putInt(16) // PCM fmt chunk size
            putShort(1) // AudioFormat = PCM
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
