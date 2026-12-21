package dev.tehcmanmax.saynudge.ai

import android.content.res.AssetManager
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineMoonshineModelConfig
import com.k2fsa.sherpa.onnx.OfflineNemoEncDecCtcModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import dev.tehcmanmax.saynudge.domain.OfflineModelOption
import dev.tehcmanmax.saynudge.domain.SherpaArchitecture
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Runs next-generation neural offline speech-to-text models (Moonshine v2 `.ort`,
 * NVIDIA Parakeet TDT/CTC, OpenAI Whisper, and SenseVoice) locally on CPU via `sherpa-onnx`.
 *
 * Zero network calls, zero Google Play Services, and automatically supports explicit native
 * memory release after idle periods so RAM usage stays minimal when not transcribing.
 */
class SherpaOnnxRecognizerEngine internal constructor(
    /** Source of the bundled Silero VAD model; null skips silence trimming (unit tests). */
    private val assets: AssetManager?,
    private val recognizerFactory: (File, OfflineModelOption) -> RecognizerHandle?
) {

    constructor(assets: AssetManager? = null) : this(
        assets = assets,
        recognizerFactory = Companion::createNativeRecognizer
    )

    internal interface RecognizerHandle {
        fun decode(samples: FloatArray, sampleRate: Int): String
        fun release()
    }

    private class NativeRecognizerHandle(
        private val recognizer: OfflineRecognizer
    ) : RecognizerHandle {
        override fun decode(samples: FloatArray, sampleRate: Int): String {
            var rawText = ""
            recognizer.createStream().use { stream ->
                stream.acceptWaveform(samples, sampleRate)
                recognizer.decode(stream)
                rawText = recognizer.getResult(stream).text
            }
            return rawText
        }

        override fun release() {
            recognizer.release()
        }
    }

    companion object {
        private const val WAV_HEADER_BYTES = 44
        private const val SAMPLE_RATE_HZ = 16_000
        private const val TOKENS_FILE = "tokens.txt"
        private val specialTagRegex = Regex("""<\|[^|>]+\|>""")
        private val multiSpaceRegex = Regex("""\s+""")
        private const val VAD_MODEL_ASSET = "vad/silero_vad.onnx"
        private const val VAD_WINDOW = 512
        /** Audio kept around each speech segment (0.25 s) so word edges are never clipped. */
        private const val VAD_PAD_SAMPLES = 4_000

        /** Joins [ranges] of [samples], each widened by [pad], merging any that overlap. */
        internal fun keepRanges(samples: FloatArray, ranges: List<IntRange>, pad: Int): FloatArray {
            val merged = mutableListOf<IntRange>()
            for (r in ranges.sortedBy { it.first }) {
                val start = (r.first - pad).coerceAtLeast(0)
                val end = (r.last + pad).coerceAtMost(samples.size - 1)
                if (start > end) continue
                val last = merged.lastOrNull()
                if (last != null && start <= last.last + 1) {
                    merged[merged.size - 1] = last.first..maxOf(last.last, end)
                } else {
                    merged += start..end
                }
            }
            if (merged.isEmpty()) return samples
            val out = FloatArray(merged.sumOf { it.last - it.first + 1 })
            var offset = 0
            for (r in merged) {
                samples.copyInto(out, offset, r.first, r.last + 1)
                offset += r.last - r.first + 1
            }
            return out
        }

        private fun createNativeRecognizer(
            modelDir: File,
            option: OfflineModelOption
        ): RecognizerHandle? {
            val modelConfig = buildModelConfig(modelDir, option.architecture) ?: return null
            val recognizerConfig = OfflineRecognizerConfig(modelConfig = modelConfig)
            val created = runCatching {
                OfflineRecognizer(assetManager = null, config = recognizerConfig)
            }.getOrNull() ?: return null
            return NativeRecognizerHandle(created)
        }

        private fun buildModelConfig(
            dir: File,
            architecture: SherpaArchitecture
        ): OfflineModelConfig? {
            val files = dir.listFiles().orEmpty().filter { it.isFile }
            val tokens = files.firstOrNull { it.name == TOKENS_FILE }
                ?: files.firstOrNull { it.name.endsWith(TOKENS_FILE) }
                ?: return null
            val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)

            fun pickModelFile(vararg patterns: String): File? {
                for (pattern in patterns) {
                    val found = files.firstOrNull { it.name.equals(pattern, ignoreCase = true) }
                        ?: files.firstOrNull {
                            it.name.contains(pattern, ignoreCase = true) &&
                                (it.name.endsWith(".onnx") || it.name.endsWith(".ort"))
                        }
                    if (found != null) return found
                }
                return null
            }

            return when (architecture) {
                SherpaArchitecture.MOONSHINE_V2 -> {
                    val encoder = pickModelFile("encoder_model.ort", "encoder_model.onnx", "encoder") ?: return null
                    val mergedDecoder = pickModelFile("decoder_model_merged.ort", "decoder_model_merged.onnx", "merged")
                        ?: return null
                    OfflineModelConfig(
                        moonshine = OfflineMoonshineModelConfig(
                            encoder = encoder.absolutePath,
                            mergedDecoder = mergedDecoder.absolutePath
                        ),
                        tokens = tokens.absolutePath,
                        numThreads = threads,
                        provider = "cpu"
                    )
                }

                SherpaArchitecture.PARAKEET_CTC -> {
                    val model = pickModelFile("model.int8.onnx", "model.onnx") ?: return null
                    OfflineModelConfig(
                        nemo = OfflineNemoEncDecCtcModelConfig(model = model.absolutePath),
                        tokens = tokens.absolutePath,
                        numThreads = threads,
                        provider = "cpu"
                    )
                }

                SherpaArchitecture.PARAKEET_TDT -> {
                    val encoder = pickModelFile("encoder.int8.onnx", "encoder") ?: return null
                    val decoder = pickModelFile("decoder.int8.onnx", "decoder") ?: return null
                    val joiner = pickModelFile("joiner.int8.onnx", "joiner") ?: return null
                    OfflineModelConfig(
                        transducer = OfflineTransducerModelConfig(
                            encoder = encoder.absolutePath,
                            decoder = decoder.absolutePath,
                            joiner = joiner.absolutePath
                        ),
                        tokens = tokens.absolutePath,
                        modelType = "nemo_transducer",
                        numThreads = threads,
                        provider = "cpu"
                    )
                }

                SherpaArchitecture.WHISPER -> {
                    val encoder = pickModelFile("encoder.int8.onnx", "encoder") ?: return null
                    val decoder = pickModelFile("decoder.int8.onnx", "decoder") ?: return null
                    val englishOnly = tokens.name.contains(".en", ignoreCase = true)
                    OfflineModelConfig(
                        whisper = OfflineWhisperModelConfig(
                            encoder = encoder.absolutePath,
                            decoder = decoder.absolutePath,
                            language = if (englishOnly) "en" else "",
                            task = "transcribe"
                        ),
                        tokens = tokens.absolutePath,
                        modelType = "whisper",
                        numThreads = threads,
                        provider = "cpu"
                    )
                }

                SherpaArchitecture.SENSE_VOICE -> {
                    val model = pickModelFile("model.int8.onnx", "model.onnx") ?: return null
                    OfflineModelConfig(
                        senseVoice = OfflineSenseVoiceModelConfig(
                            model = model.absolutePath,
                            language = "",
                            useInverseTextNormalization = true
                        ),
                        tokens = tokens.absolutePath,
                        numThreads = threads,
                        provider = "cpu"
                    )
                }
            }
        }
    }

    private val recognizerLock = Any()

    private var cachedModelId: String? = null

    private var cachedRecognizer: RecognizerHandle? = null

    fun isValidModelDirectory(dir: File, architecture: SherpaArchitecture): Boolean {
        if (!dir.isDirectory) return false
        val files = dir.listFiles().orEmpty()
        val hasTokens = files.any { it.isFile && it.name.endsWith(TOKENS_FILE) }
        val hasWeights = files.any { it.isFile && (it.name.endsWith(".onnx") || it.name.endsWith(".ort")) }
        return hasTokens && hasWeights && buildModelConfig(dir, architecture) != null
    }

    fun transcribeWav(modelDir: File, option: OfflineModelOption, wavFile: File): String? {
        if (!wavFile.exists() || wavFile.length() <= WAV_HEADER_BYTES) return null
        val samples = trimToSpeech(readWavPcm16ToFloatArray(wavFile))
        if (samples.isEmpty()) return null

        val rawText = synchronized(recognizerLock) {
            val recognizer = getOrLoadRecognizerLocked(modelDir, option) ?: return null
            recognizer.decode(samples, SAMPLE_RATE_HZ)
        }
        return cleanNeuralTranscript(rawText)
    }

    /**
     * Drops silence and background noise between and around speech with Silero VAD so the
     * model does not invent words from them. Returns [samples] unchanged when VAD is
     * unavailable or finds no speech.
     */
    private fun trimToSpeech(samples: FloatArray): FloatArray {
        val am = assets ?: return samples
        val ranges = runCatching { detectSpeech(am, samples) }.getOrNull()
        if (ranges.isNullOrEmpty()) return samples
        return keepRanges(samples, ranges, VAD_PAD_SAMPLES)
    }

    private fun detectSpeech(am: AssetManager, samples: FloatArray): List<IntRange> {
        val vad = Vad(
            am,
            VadModelConfig(
                sileroVadModelConfig = SileroVadModelConfig(
                    model = VAD_MODEL_ASSET,
                    threshold = 0.5f,
                    minSilenceDuration = 0.5f,
                    minSpeechDuration = 0.25f,
                    windowSize = VAD_WINDOW,
                    maxSpeechDuration = 30f
                ),
                sampleRate = SAMPLE_RATE_HZ,
                numThreads = 1,
                provider = "cpu"
            )
        )
        try {
            val found = mutableListOf<IntRange>()
            fun drain() {
                while (!vad.empty()) {
                    val segment = vad.front()
                    val start = segment.start.toInt()
                    found += start until start + segment.samples.size
                    vad.pop()
                }
            }
            var i = 0
            while (i + VAD_WINDOW <= samples.size) {
                vad.acceptWaveform(samples.copyOfRange(i, i + VAD_WINDOW))
                drain()
                i += VAD_WINDOW
            }
            vad.flush()
            drain()
            return found
        } finally {
            vad.release()
        }
    }

    fun releaseCachedRecognizer() {
        synchronized(recognizerLock) {
            runCatching { cachedRecognizer?.release() }
            cachedRecognizer = null
            cachedModelId = null
        }
    }

    fun releaseIfModelMatches(modelId: String) {
        synchronized(recognizerLock) {
            if (cachedModelId == modelId) {
                runCatching { cachedRecognizer?.release() }
                cachedRecognizer = null
                cachedModelId = null
            }
        }
    }

    private fun getOrLoadRecognizerLocked(
        modelDir: File,
        option: OfflineModelOption
    ): RecognizerHandle? {
        if (cachedModelId == option.id && cachedRecognizer != null) {
            return cachedRecognizer
        }
        runCatching { cachedRecognizer?.release() }
        cachedRecognizer = null
        cachedModelId = null

        val created = recognizerFactory(modelDir, option) ?: return null
        cachedRecognizer = created
        cachedModelId = option.id
        return created
    }

    private fun readWavPcm16ToFloatArray(wavFile: File): FloatArray {
        val pcmLen = (wavFile.length() - WAV_HEADER_BYTES).coerceAtLeast(0L).toInt()
        if (pcmLen < 2) return FloatArray(0)
        val raw = ByteArray(pcmLen)
        FileInputStream(wavFile).use { fis ->
            var skipped = 0L
            while (skipped < WAV_HEADER_BYTES) {
                val s = fis.skip(WAV_HEADER_BYTES - skipped)
                if (s <= 0) break
                skipped += s
            }
            var offset = 0
            while (offset < pcmLen) {
                val read = fis.read(raw, offset, pcmLen - offset)
                if (read <= 0) break
                offset += read
            }
        }
        val sampleCount = pcmLen / 2
        val samples = FloatArray(sampleCount)
        val bb = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until sampleCount) {
            samples[i] = bb.short / 32768.0f
        }
        return samples
    }

    internal fun cleanNeuralTranscript(raw: String): String? {
        val cleaned = multiSpaceRegex.replace(specialTagRegex.replace(raw, " "), " ").trim()
        return cleaned.ifBlank { null }
    }
}
