package dev.tehcmanmax.saynudge.ai

/**
 * Descriptor of the on-device keyword-spotting model used for the spoken "nudge" stop
 * (spec 008, bundled in the APK since spec 010). Pure JVM code so asset validation and keyword
 * validation are testable.
 *
 * Model: sherpa-onnx `kws-zipformer-gigaspeech-3.3M-2024-01-01` (English, open vocabulary), the
 * regular archive from the k2-fsa `kws-models` release. The `-mobile` variant is NOT used: its
 * encoder fails in onnxruntime with `Reshape node '/downsample/Reshape_1' ... input {17,1,128}
 * cannot be reshaped to {8,2,1,128}` on the very first chunk, which would abort the native decoder.
 *
 * The runtime files ship as Android assets under [ASSET_DIR] and are loaded through sherpa-onnx's
 * `AssetManager` constructor, so the feature needs no download and no network.
 */
object NudgeKeywordModel {
    /** Folder under `app/src/main/assets/` that holds the bundled model. */
    const val ASSET_DIR = "kws"

    const val ENCODER_FILE = "encoder-epoch-12-avg-2-chunk-16-left-64.int8.onnx"
    const val DECODER_FILE = "decoder-epoch-12-avg-2-chunk-16-left-64.int8.onnx"
    const val JOINER_FILE = "joiner-epoch-12-avg-2-chunk-16-left-64.int8.onnx"
    const val TOKENS_FILE = "tokens.txt"

    /** Our own keywords definition ([KEYWORDS_FILE_CONTENT]); not part of the k2-fsa archive. */
    const val KEYWORDS_FILE = "nudge_keywords.txt"

    /**
     * Byte sizes of the official k2-fsa files. Checked before every native load: sherpa-onnx
     * aborts the whole process (not a catchable exception) when an asset is missing or broken.
     * SHA-256 sums are pinned in the unit tests and in `assets/kws/NOTICE.txt`.
     */
    val MODEL_FILE_SIZES: Map<String, Long> = linkedMapOf(
        ENCODER_FILE to 4_807_159L,
        DECODER_FILE to 277_985L,
        JOINER_FILE to 163_380L,
        TOKENS_FILE to 5_006L
    )

    /** The four official runtime files bundled from the k2-fsa archive. */
    val REQUIRED_FILES: List<String> = MODEL_FILE_SIZES.keys.toList()

    /** BPE pieces of "NUDGE" from the model's bpe.model (sentencepiece: ▁ N U D GE). */
    val KEYWORD_TOKENS: List<String> = listOf("▁", "N", "U", "D", "GE")

    /** Per-keyword boost (:) and trigger threshold (#), tuned against synthetic 16 kHz speech. */
    const val KEYWORD_BOOST = 4.0f
    const val KEYWORD_THRESHOLD = 0.02f

    /** Boost / threshold of the soundalike lines: a little stricter than the real word. */
    const val SOUNDALIKE_BOOST = 3.0f
    const val SOUNDALIKE_THRESHOLD = 0.03f

    /**
     * Every way the spotter may hear the keyword, each as its exact bpe.model encoding. The small
     * gigaspeech model often decodes a quick "nudge" as "notch" (▁NOT CH) or with a flattened
     * vowel ("nodge", "nadge"), so those also fire the same @NUDGE stop. Mid-sentence false hits
     * ("…a notch higher…") are still rejected by [dev.tehcmanmax.saynudge.domain.NudgeStopDecider],
     * which discards any hit that is followed by more speech.
     */
    val KEYWORD_VARIANTS: List<KeywordVariant> = listOf(
        KeywordVariant("nudge", KEYWORD_TOKENS, KEYWORD_BOOST, KEYWORD_THRESHOLD),
        KeywordVariant("notch", listOf("▁NOT", "CH"), SOUNDALIKE_BOOST, SOUNDALIKE_THRESHOLD),
        KeywordVariant("nodge", listOf("▁NO", "D", "GE"), SOUNDALIKE_BOOST, SOUNDALIKE_THRESHOLD),
        KeywordVariant("nadge", listOf("▁NA", "D", "GE"), SOUNDALIKE_BOOST, SOUNDALIKE_THRESHOLD)
    )

    /** The primary "nudge" line. */
    val KEYWORDS_FILE_LINE: String = KEYWORD_VARIANTS.first().fileLine

    /** Exact content of [KEYWORDS_FILE]: one line per [KEYWORD_VARIANTS] entry, all `@NUDGE`. */
    val KEYWORDS_FILE_CONTENT: String = KEYWORD_VARIANTS.joinToString("\n") { it.fileLine }

    /** Asset-relative path (as sherpa-onnx's AssetManager loader expects it) of [fileName]. */
    fun assetPath(fileName: String): String = "$ASSET_DIR/$fileName"

    /**
     * True when every keyword token exists in the model's tokens.txt. sherpa-onnx terminates the
     * process if a keyword cannot be encoded, so this must pass before native initialisation.
     */
    fun keywordTokensSupported(tokensFileLines: List<String>): Boolean {
        val vocabulary = tokensFileLines
            .mapNotNull { line -> line.trim().substringBeforeLast(' ', "").takeIf { it.isNotEmpty() } }
            .toSet()
        return KEYWORD_VARIANTS.all { variant -> variant.tokens.all { it in vocabulary } }
    }

    /**
     * Full pre-flight check of the bundled model, run before the native spotter is built.
     * Never throws: any read failure maps to a non-[BundledKeywordModelStatus.READY] status.
     */
    fun checkBundledModel(assets: KeywordModelAssets): BundledKeywordModelStatus = try {
        checkBundledModelOrThrow(assets)
    } catch (_: Exception) {
        BundledKeywordModelStatus.UNREADABLE
    }

    private fun checkBundledModelOrThrow(assets: KeywordModelAssets): BundledKeywordModelStatus {
        for ((name, expectedSize) in MODEL_FILE_SIZES) {
            val size = assets.sizeOf(assetPath(name)) ?: return BundledKeywordModelStatus.MISSING_FILE
            if (size != expectedSize) return BundledKeywordModelStatus.SIZE_MISMATCH
        }
        val tokens = assets.readText(assetPath(TOKENS_FILE)) ?: return BundledKeywordModelStatus.MISSING_FILE
        if (!keywordTokensSupported(tokens.lines())) return BundledKeywordModelStatus.UNSUPPORTED_TOKENS
        val keywords = assets.readText(assetPath(KEYWORDS_FILE)) ?: return BundledKeywordModelStatus.MISSING_FILE
        // The native spotter reads this asset; it must be exactly our validated keyword lines.
        if (keywords.trim() != KEYWORDS_FILE_CONTENT) return BundledKeywordModelStatus.KEYWORDS_MISMATCH
        return BundledKeywordModelStatus.READY
    }
}

/** One spotter line: a spoken form of the keyword as BPE [tokens], reported as `@NUDGE`. */
data class KeywordVariant(
    val spoken: String,
    val tokens: List<String>,
    val boost: Float,
    val threshold: Float
) {
    val fileLine: String get() = "${tokens.joinToString(" ")} :$boost #$threshold @NUDGE"
}

/** Result of [NudgeKeywordModel.checkBundledModel]. Only [READY] may reach native code. */
enum class BundledKeywordModelStatus {
    READY,
    MISSING_FILE,
    SIZE_MISMATCH,
    UNSUPPORTED_TOKENS,
    KEYWORDS_MISMATCH,
    UNREADABLE
}

/**
 * Read-only view of the bundled model files, keyed by asset-relative path (`kws/<file>`).
 * Android uses the APK's AssetManager; unit tests read `app/src/main/assets` from disk.
 */
interface KeywordModelAssets {
    /** Byte length of the asset, or null when it does not exist or cannot be opened. */
    fun sizeOf(path: String): Long?

    /** UTF-8 content of a small text asset, or null when it does not exist or cannot be read. */
    fun readText(path: String): String?
}
