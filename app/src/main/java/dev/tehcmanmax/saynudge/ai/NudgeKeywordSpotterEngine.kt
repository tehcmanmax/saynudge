package dev.tehcmanmax.saynudge.ai

import android.content.res.AssetManager
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig

/**
 * Thin wrapper over sherpa-onnx's streaming [KeywordSpotter] for the "nudge" keyword.
 *
 * The model is bundled in the APK (spec 010) and loaded with sherpa-onnx's [AssetManager]
 * constructor: every path in the config (encoder, decoder, joiner, tokens, keywords file) is
 * asset-relative (`kws/<file>`), nothing is copied to storage and nothing is downloaded.
 *
 * Every method must be called on the single keyword-detector thread owned by
 * [NudgeKeywordStopManager]; that serialises native load, decode, stream release and model
 * release so the model can never be freed while a stream is decoding.
 */
class NudgeKeywordSpotterEngine(
    private val assetManager: AssetManager,
    private val bundledModel: BundledNudgeKeywordModel
) {

    companion object {
        private const val SAMPLE_RATE_HZ = 16_000
        private const val FEATURE_DIM = 80
    }

    private var cachedSpotter: KeywordSpotter? = null
    private var openStreams = 0

    /** Returns a fresh stream, loading (or reusing) the cached model. Null if unusable. */
    fun openStream(): KeywordDetectorStream? {
        val spotter = getOrLoad() ?: return null
        val stream = spotter.createStream("")
        openStreams++
        return SherpaKeywordStream(spotter, stream)
    }

    /** Frees native memory when no stream is open (idle unload, feature off, trim memory). */
    fun releaseIfIdle(): Boolean {
        if (openStreams > 0) return false
        runCatching { cachedSpotter?.release() }
        cachedSpotter = null
        return true
    }

    private fun getOrLoad(): KeywordSpotter? {
        cachedSpotter?.let { return it }

        // sherpa-onnx aborts the process on a missing/broken asset or on keywords it cannot
        // encode, so the bundled files, keyword tokens and keyword line are checked first.
        if (!bundledModel.verify()) return null

        val config = KeywordSpotterConfig(
            featConfig = FeatureConfig(sampleRate = SAMPLE_RATE_HZ, featureDim = FEATURE_DIM),
            modelConfig = OnlineModelConfig(
                transducer = OnlineTransducerModelConfig(
                    encoder = NudgeKeywordModel.assetPath(NudgeKeywordModel.ENCODER_FILE),
                    decoder = NudgeKeywordModel.assetPath(NudgeKeywordModel.DECODER_FILE),
                    joiner = NudgeKeywordModel.assetPath(NudgeKeywordModel.JOINER_FILE)
                ),
                tokens = NudgeKeywordModel.assetPath(NudgeKeywordModel.TOKENS_FILE),
                numThreads = 1,
                provider = "cpu"
            ),
            keywordsFile = NudgeKeywordModel.assetPath(NudgeKeywordModel.KEYWORDS_FILE),
            keywordsScore = 1.0f,
            keywordsThreshold = 0.25f,
            numTrailingBlanks = NudgeKeywordModel.NUM_TRAILING_BLANKS
        )
        val spotter = KeywordSpotter(assetManager = assetManager, config = config)
        cachedSpotter = spotter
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
