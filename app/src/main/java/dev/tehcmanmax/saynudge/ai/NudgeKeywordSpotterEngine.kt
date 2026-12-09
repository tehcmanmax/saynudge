package dev.tehcmanmax.saynudge.ai

import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import java.io.File

/**
 * Thin wrapper over sherpa-onnx's streaming [KeywordSpotter] for the "nudge" keyword.
 *
 * Every method must be called on the single keyword-detector thread owned by
 * [NudgeKeywordStopManager]; that serialises native load, decode, stream release and model
 * release so the model can never be freed while a stream is decoding.
 */
class NudgeKeywordSpotterEngine {

    companion object {
        private const val SAMPLE_RATE_HZ = 16_000
        private const val FEATURE_DIM = 80
    }

    private var cachedSpotter: KeywordSpotter? = null
    private var cachedDir: String? = null
    private var openStreams = 0

    /** Returns a fresh stream, loading (or reusing) the cached model. Null if unusable. */
    fun openStream(modelDir: File): KeywordDetectorStream? {
        val spotter = getOrLoad(modelDir) ?: return null
        val stream = spotter.createStream("")
        openStreams++
        return SherpaKeywordStream(spotter, stream)
    }

    /** Frees native memory when no stream is open (idle unload, feature off, model removed). */
    fun releaseIfIdle(): Boolean {
        if (openStreams > 0) return false
        runCatching { cachedSpotter?.release() }
        cachedSpotter = null
        cachedDir = null
        return true
    }

    private fun getOrLoad(modelDir: File): KeywordSpotter? {
        val dirKey = modelDir.absolutePath
        cachedSpotter?.let { if (cachedDir == dirKey) return it }
        if (openStreams == 0) releaseIfIdle()

        if (!NudgeKeywordModel.hasRequiredFiles(modelDir)) return null
        val tokensFile = File(modelDir, NudgeKeywordModel.TOKENS_FILE)
        // sherpa-onnx exits the process on keywords it cannot encode: validate first.
        if (!NudgeKeywordModel.keywordTokensSupported(tokensFile.readLines())) return null
        val keywordsFile = File(modelDir, NudgeKeywordModel.KEYWORDS_FILE)
        keywordsFile.writeText(NudgeKeywordModel.KEYWORDS_FILE_LINE + "\n")

        val config = KeywordSpotterConfig(
            featConfig = FeatureConfig(sampleRate = SAMPLE_RATE_HZ, featureDim = FEATURE_DIM),
            modelConfig = OnlineModelConfig(
                transducer = OnlineTransducerModelConfig(
                    encoder = File(modelDir, NudgeKeywordModel.ENCODER_FILE).absolutePath,
                    decoder = File(modelDir, NudgeKeywordModel.DECODER_FILE).absolutePath,
                    joiner = File(modelDir, NudgeKeywordModel.JOINER_FILE).absolutePath
                ),
                tokens = tokensFile.absolutePath,
                numThreads = 1,
                provider = "cpu"
            ),
            keywordsFile = keywordsFile.absolutePath,
            keywordsScore = 1.0f,
            keywordsThreshold = 0.25f,
            numTrailingBlanks = 1
        )
        val spotter = KeywordSpotter(assetManager = null, config = config)
        cachedSpotter = spotter
        cachedDir = dirKey
        return spotter
    }

    private inner class SherpaKeywordStream(
        private val spotter: KeywordSpotter,
        private val stream: OnlineStream
    ) : KeywordDetectorStream {
        private var released = false

        override fun acceptAndDetect(samples: FloatArray): Boolean {
            stream.acceptWaveform(samples, SAMPLE_RATE_HZ)
            var detected = false
            while (spotter.isReady(stream)) {
                spotter.decode(stream)
                if (spotter.getResult(stream).keyword.isNotBlank()) {
                    detected = true
                    spotter.reset(stream)
                }
            }
            return detected
        }

        override fun release() {
            if (released) return
            released = true
            openStreams = (openStreams - 1).coerceAtLeast(0)
            stream.release()
        }
    }
}
