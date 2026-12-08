package dev.tehcmanmax.saynudge.ai

import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineMoonshineModelConfig
import com.k2fsa.sherpa.onnx.OfflineNemoEncDecCtcModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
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
class SherpaOnnxRecognizerEngine {

    companion object {
        private const val WAV_HEADER_BYTES = 44
        private const val SAMPLE_RATE_HZ = 16_000
        private const val TOKENS_FILE = "tokens.txt"
        private val specialTagRegex = Regex("""<\|[^|>]+\|>""")
        private val multiSpaceRegex = Regex("""\s+""")
    }

    @Volatile
    private var cachedModelId: String? = null

    @Volatile
    private var cachedRecognizer: OfflineRecognizer? = null

    fun isValidModelDirectory(dir: File, architecture: SherpaArchitecture): Boolean {
        if (!dir.isDirectory) return false
        val files = dir.listFiles().orEmpty()
        val hasTokens = files.any { it.isFile && it.name.endsWith(TOKENS_FILE) }
        val hasWeights = files.any { it.isFile && (it.name.endsWith(".onnx") || it.name.endsWith(".ort")) }
        return hasTokens && hasWeights && buildModelConfig(dir, architecture) != null
    }

    fun transcribeWav(modelDir: File, option: OfflineModelOption, wavFile: File): String? {
        if (!wavFile.exists() || wavFile.length() <= WAV_HEADER_BYTES) return null
        val samples = readWavPcm16ToFloatArray(wavFile)
        if (samples.isEmpty()) return null

        val recognizer = getOrLoadRecognizer(modelDir, option) ?: return null
        var rawText = ""
        recognizer.createStream().use { stream ->
            stream.acceptWaveform(samples, SAMPLE_RATE_HZ)
            recognizer.decode(stream)
            rawText = recognizer.getResult(stream).text
        }
        return cleanNeuralTranscript(rawText)
    }

    fun releaseCachedRecognizer() {
        synchronized(this) {
            runCatching { cachedRecognizer?.release() }
            cachedRecognizer = null
            cachedModelId = null
        }
    }

    fun releaseIfModelMatches(modelId: String) {
        synchronized(this) {
            if (cachedModelId == modelId) {
                runCatching { cachedRecognizer?.release() }
                cachedRecognizer = null
                cachedModelId = null
            }
        }
    }

    private fun getOrLoadRecognizer(
        modelDir: File,
        option: OfflineModelOption
    ): OfflineRecognizer? = synchronized(this) {
        if (cachedModelId == option.id && cachedRecognizer != null) {
            return cachedRecognizer
        }
        runCatching { cachedRecognizer?.release() }
        cachedRecognizer = null
        cachedModelId = null

        val modelConfig = buildModelConfig(modelDir, option.architecture) ?: return null
        val recognizerConfig = OfflineRecognizerConfig(modelConfig = modelConfig)
        val created = runCatching {
            OfflineRecognizer(assetManager = null, config = recognizerConfig)
        }.getOrNull() ?: return null

        cachedRecognizer = created
        cachedModelId = option.id
        created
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
