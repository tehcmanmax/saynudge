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

/** What an offline model heard in a recording. A null result from the engine means it failed. */
sealed interface OfflineTranscript {
    data class Text(val text: String) : OfflineTranscript

    /**
     * Silero VAD ran and found no speech, so nothing was decoded: Whisper and Moonshine invent
     * words such as "Thank you." from silence or pocket noise.
     */
    data object NoSpeech : OfflineTranscript
}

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

        /**
         * Longest audio handed to one decoder stream (25 s). sherpa-onnx Whisper drops
         * everything after the first 30 s, and Moonshine gets worse on long input.
         */
        internal const val MAX_CHUNK_SAMPLES = 25 * SAMPLE_RATE_HZ

        /** An over-long stretch of speech is cut at its quietest point within the last 5 s. */
        internal const val SPLIT_SEARCH_SAMPLES = 5 * SAMPLE_RATE_HZ

        /** Minimum tail left after a forced cut so trailing padding is never decoded alone. */
        internal const val MIN_TAIL_SAMPLES = 2 * SAMPLE_RATE_HZ

        /** Loudness is measured over 0.1 s windows, so a cut lands in a pause, not inside a word. */
        internal const val QUIET_WINDOW_SAMPLES = SAMPLE_RATE_HZ / 10
        private const val QUIET_STEP_SAMPLES = SAMPLE_RATE_HZ / 100

        /** Peak target used to retry VAD when quiet speech is missed on the first pass. */
        private const val VAD_NORMALIZE_TARGET_PEAK = 0.5f

        /** Below this peak (~-80 dBFS), audio is digital silence and must not be amplified. */
        private const val VAD_MIN_NORMALIZE_PEAK = 1e-4f

        /** Widens each range by [pad], clamps it to `0 until size`, and merges overlaps. */
        internal fun mergePaddedRanges(size: Int, ranges: List<IntRange>, pad: Int): List<IntRange> {
            val merged = mutableListOf<IntRange>()
            for (r in ranges.sortedBy { it.first }) {
                if (r.isEmpty()) continue
                val start = (r.first - pad).coerceAtLeast(0)
                val end = (r.last + pad).coerceAtMost(size - 1)
                if (start > end) continue
                val last = merged.lastOrNull()
                if (last != null && start <= last.last + 1) {
                    merged[merged.size - 1] = last.first..maxOf(last.last, end)
                } else {
                    merged += start..end
                }
            }
            return merged
        }

        /**
         * Cuts [range] into pieces of at most [maxLen] samples. Each cut goes in the middle of
         * the quietest [window]-long stretch within the last [searchLen] samples before the
         * limit, leaving at least [minTail] samples so a segment slightly over [maxLen] does
         * not cut inside trailing silence and leave a tiny scrap for the decoder.
         */
        internal fun splitAtQuietest(
            samples: FloatArray,
            range: IntRange,
            maxLen: Int = MAX_CHUNK_SAMPLES,
            searchLen: Int = SPLIT_SEARCH_SAMPLES,
            window: Int = QUIET_WINDOW_SAMPLES,
            minTail: Int = MIN_TAIL_SAMPLES
        ): List<IntRange> {
            val pieces = mutableListOf<IntRange>()
            var start = range.first
            val effectiveMinTail = minOf(minTail, maxLen / 4)
            while (range.last - start + 1 > maxLen) {
                val maxEnd = minOf(start + maxLen, range.last + 1 - effectiveMinTail)
                val limit = if (maxEnd > start) maxEnd else start + maxLen
                val cut = quietestCut(samples, maxOf(start + 1, limit - searchLen), limit, window)
                pieces += start until cut
                start = cut
            }
            pieces += start..range.last
            return pieces
        }

        /** Middle of the quietest [window] inside `from until to`; [to] when the span is too short. */
        private fun quietestCut(samples: FloatArray, from: Int, to: Int, window: Int): Int {
            if (to - from < window) return to
            val energy = DoubleArray(to - from + 1)
            for (i in from until to) {
                val s = samples[i].toDouble()
                energy[i - from + 1] = energy[i - from] + s * s
            }
            var best = to
            var bestEnergy = Double.MAX_VALUE
            // Walk back from the limit so ties keep chunks as long as allowed.
            var p = to - window
            while (p >= from) {
                val e = energy[p - from + window] - energy[p - from]
                if (e < bestEnergy) {
                    bestEnergy = e
                    best = p + window / 2
                }
                p -= QUIET_STEP_SAMPLES
            }
            return best
        }

        /** Packs consecutive [ranges] into groups whose total length stays within [maxLen]. */
        internal fun groupRanges(ranges: List<IntRange>, maxLen: Int = MAX_CHUNK_SAMPLES): List<List<IntRange>> {
            val groups = mutableListOf<MutableList<IntRange>>()
            var groupLen = 0
            for (r in ranges) {
                val len = r.last - r.first + 1
                if (groups.isEmpty() || groupLen + len > maxLen) {
                    groups += mutableListOf(r)
                    groupLen = len
                } else {
                    groups.last() += r
                    groupLen += len
                }
            }
            return groups
        }

        /**
         * Range groups to decode, one group per decoder stream. When [speech] is non-null, any
         * split piece that contains only padding (no overlap with an unpadded VAD segment) is
         * dropped so silence-only scraps never reach the decoder.
         */
        internal fun speechChunkRanges(
            samples: FloatArray,
            speech: List<IntRange>?,
            pad: Int = VAD_PAD_SAMPLES,
            maxLen: Int = MAX_CHUNK_SAMPLES
        ): List<List<IntRange>> {
            if (samples.isEmpty()) return emptyList()
            val kept = if (speech == null) {
                listOf(samples.indices)
            } else {
                mergePaddedRanges(samples.size, speech, pad)
            }
            val rawPieces = kept.flatMap { splitAtQuietest(samples, it, maxLen) }
            val pieces = if (speech == null) {
                rawPieces
            } else {
                rawPieces.filter { piece ->
                    speech.any { s -> !s.isEmpty() && s.first <= piece.last && piece.first <= s.last }
                }
            }
            return groupRanges(pieces, maxLen)
        }

        /**
         * Audio to decode, one array per decoder stream. [speech] is what VAD found (null when
         * VAD is unavailable, so the whole clip counts as speech); an empty [speech] gives no
         * chunks. Speech within [maxLen] comes back as a single chunk, exactly what
         * [keepRanges] returns.
         */
        internal fun speechChunks(
            samples: FloatArray,
            speech: List<IntRange>?,
            pad: Int = VAD_PAD_SAMPLES,
            maxLen: Int = MAX_CHUNK_SAMPLES
        ): List<FloatArray> =
            speechChunkRanges(samples, speech, pad, maxLen).map { keepRanges(samples, it, pad = 0) }

        /** Joins the cleaned text of each chunk with single spaces; null when every chunk is blank. */
        internal fun joinChunkTexts(texts: List<String?>): String? =
            texts.mapNotNull { it?.trim()?.ifBlank { null } }.joinToString(" ").ifBlank { null }

        /** Joins [ranges] of [samples], each widened by [pad], merging any that overlap. */
        internal fun keepRanges(samples: FloatArray, ranges: List<IntRange>, pad: Int): FloatArray {
            val merged = mergePaddedRanges(samples.size, ranges, pad)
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

    /**
     * Serializes recognizer loading and decoding. Only [transcribeWav] takes it, so a
     * release request never waits behind a decode that can run for seconds.
     */
    private val decodeLock = Any()

    /**
     * Guards the cache fields below. Every critical section is a few field reads and
     * writes, so release callers on the main thread (`onTrimMemory`) return at once.
     * Native `release()` calls always run after this lock is dropped.
     */
    private val stateLock = Any()

    private var cachedModelId: String? = null

    private var cachedRecognizer: RecognizerHandle? = null

    /** Recognizer the decode thread holds right now. Release paths must never free it. */
    private var activeRecognizer: RecognizerHandle? = null

    /**
     * Set when a release request arrives during a decode. The decode thread frees
     * [activeRecognizer] as soon as its decode returns, so the request still takes effect.
     */
    private var releasePending = false

    /** Model the decode thread is loading outside [stateLock]; null when no load runs. */
    private var loadingModelId: String? = null

    /** Set when a release request matches [loadingModelId] while that load runs. */
    private var loadInvalidated = false

    fun isValidModelDirectory(dir: File, architecture: SherpaArchitecture): Boolean {
        if (!dir.isDirectory) return false
        val files = dir.listFiles().orEmpty()
        val hasTokens = files.any { it.isFile && it.name.endsWith(TOKENS_FILE) }
        val hasWeights = files.any { it.isFile && (it.name.endsWith(".onnx") || it.name.endsWith(".ort")) }
        return hasTokens && hasWeights && buildModelConfig(dir, architecture) != null
    }

    /**
     * Decodes [wavFile] with the model in [modelDir]. Returns null when the audio or model is
     * unusable or the model heard nothing, and [OfflineTranscript.NoSpeech] when VAD found no
     * speech at all.
     */
    fun transcribeWav(
        modelDir: File,
        option: OfflineModelOption,
        wavFile: File,
        isCancelled: () -> Boolean = { false }
    ): OfflineTranscript? {
        if (!wavFile.exists() || wavFile.length() <= WAV_HEADER_BYTES) return null
        val samples = readWavPcm16ToFloatArray(wavFile)
        if (samples.isEmpty()) return null
        val chunkGroups = speechChunkRanges(samples, detectSpeechOrNull(samples))
        if (chunkGroups.isEmpty()) return OfflineTranscript.NoSpeech

        val texts = synchronized(decodeLock) {
            if (isCancelled()) throw kotlinx.coroutines.CancellationException("Offline transcription cancelled")
            val recognizer = acquireRecognizerLocked(modelDir, option) ?: return null
            try {
                chunkGroups.map { group ->
                    if (isCancelled()) {
                        throw kotlinx.coroutines.CancellationException("Offline transcription cancelled")
                    }
                    val chunk = keepRanges(samples, group, pad = 0)
                    cleanNeuralTranscript(recognizer.decode(chunk, SAMPLE_RATE_HZ))
                }
            } finally {
                finishDecode(recognizer)
            }
        }
        return joinChunkTexts(texts)?.let(OfflineTranscript::Text)
    }

    /**
     * Finds speech with Silero VAD so silence and background noise between and around it are
     * never decoded. When the first pass finds nothing on quiet audio, retries once on a
     * peak-normalised copy so quiet speech is not misclassified as silence. Returns null when
     * VAD is unavailable (no assets, or it threw), which makes the caller decode the whole clip.
     */
    private fun detectSpeechOrNull(samples: FloatArray): List<IntRange>? {
        val am = assets ?: return null
        return runCatching {
            val firstPass = detectSpeech(am, samples)
            if (firstPass.isNotEmpty()) return@runCatching firstPass
            var peak = 0f
            for (s in samples) {
                val a = kotlin.math.abs(s)
                if (a > peak) peak = a
            }
            if (peak < VAD_MIN_NORMALIZE_PEAK || peak >= VAD_NORMALIZE_TARGET_PEAK) {
                return@runCatching firstPass
            }
            val gain = VAD_NORMALIZE_TARGET_PEAK / peak
            val normalized = FloatArray(samples.size) { i -> (samples[i] * gain).coerceIn(-1f, 1f) }
            detectSpeech(am, normalized)
        }.getOrNull()
    }

    private fun detectSpeech(am: AssetManager, samples: FloatArray): List<IntRange> {
        val vad = Vad(
            am,
            VadModelConfig(
                sileroVadModelConfig = SileroVadModelConfig(
                    model = VAD_MODEL_ASSET,
                    threshold = 0.5f,
                    minSilenceDuration = 0.5f,
                    minSpeechDuration = 0.15f,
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
                    val end = (start + segment.samples.size).coerceAtMost(samples.size)
                    if (start < end) found += start until end
                    vad.pop()
                }
            }
            var i = 0
            while (i + VAD_WINDOW <= samples.size) {
                vad.acceptWaveform(samples.copyOfRange(i, i + VAD_WINDOW))
                drain()
                i += VAD_WINDOW
            }
            if (i < samples.size) {
                val tail = FloatArray(VAD_WINDOW)
                samples.copyInto(tail, 0, i, samples.size)
                vad.acceptWaveform(tail)
                drain()
            }
            vad.flush()
            drain()
            return found
        } finally {
            vad.release()
        }
    }

    /**
     * Frees the cached recognizer. Never blocks on a decode: when a decode is using the
     * recognizer, this detaches it from the cache and the decode thread frees it when the
     * decode returns. Safe to call from the main thread.
     */
    fun releaseCachedRecognizer() {
        releaseMatching { true }
    }

    /**
     * Frees the cached recognizer when it belongs to [modelId], with the same deferral as
     * [releaseCachedRecognizer]. After this returns, no later [transcribeWav] reuses that
     * recognizer, so a deleted model is never decoded again.
     */
    fun releaseIfModelMatches(modelId: String) {
        releaseMatching { it == modelId }
    }

    private inline fun releaseMatching(matches: (String) -> Boolean) {
        val toFree = synchronized(stateLock) {
            loadingModelId?.let { if (matches(it)) loadInvalidated = true }
            val modelId = cachedModelId
            val recognizer = cachedRecognizer
            if (modelId == null || recognizer == null || !matches(modelId)) return
            cachedRecognizer = null
            cachedModelId = null
            if (recognizer === activeRecognizer) {
                releasePending = true
                null
            } else {
                recognizer
            }
        }
        toFree?.let { runCatching { it.release() } }
    }

    /**
     * Returns a recognizer for [option] and marks it active. Caller holds [decodeLock], so
     * no other decode runs and any recognizer left in the cache is idle.
     */
    private fun acquireRecognizerLocked(
        modelDir: File,
        option: OfflineModelOption
    ): RecognizerHandle? {
        val stale = synchronized(stateLock) {
            val cached = cachedRecognizer
            if (cachedModelId == option.id && cached != null) {
                activeRecognizer = cached
                return cached
            }
            cachedRecognizer = null
            cachedModelId = null
            loadingModelId = option.id
            loadInvalidated = false
            cached
        }
        // Free the old model before loading the new one so two models never share RAM.
        stale?.let { runCatching { it.release() } }

        val created = try {
            recognizerFactory(modelDir, option)
        } catch (error: Throwable) {
            synchronized(stateLock) {
                loadingModelId = null
                loadInvalidated = false
            }
            throw error
        }
        synchronized(stateLock) {
            loadingModelId = null
            if (created == null) return null
            activeRecognizer = created
            if (loadInvalidated) {
                // A release for this model arrived during the load: decode once, then free.
                releasePending = true
            } else {
                cachedRecognizer = created
                cachedModelId = option.id
            }
            loadInvalidated = false
        }
        return created
    }

    /** Clears [activeRecognizer] and frees it when a release request came in meanwhile. */
    private fun finishDecode(recognizer: RecognizerHandle) {
        val toFree = synchronized(stateLock) {
            activeRecognizer = null
            if (releasePending) {
                releasePending = false
                recognizer
            } else {
                null
            }
        }
        toFree?.let { runCatching { it.release() } }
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
