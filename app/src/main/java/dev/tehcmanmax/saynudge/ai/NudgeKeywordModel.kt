package dev.tehcmanmax.saynudge.ai

import java.io.File

/**
 * Descriptor of the downloadable on-device keyword-spotting model used for the spoken "nudge"
 * stop (spec 008, REQ-02). Pure JVM code so file selection and keyword validation are testable.
 *
 * Model: sherpa-onnx `kws-zipformer-gigaspeech-3.3M-2024-01-01` (English, open vocabulary).
 * The `-mobile` variant of this release is NOT used: its encoder fails in onnxruntime with
 * `Reshape node '/downsample/Reshape_1' ... input {17,1,128} cannot be reshaped to {8,2,1,128}`
 * on the very first chunk (verified with sherpa-onnx 2.0.3 and plain onnxruntime), which would
 * abort the native decoder. The regular archive's int8 files are the same size class on disk.
 */
object NudgeKeywordModel {
    const val MODEL_ID = "kws-gigaspeech-3.3m"
    const val DOWNLOAD_URL =
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/kws-models/" +
            "sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01.tar.bz2"

    /** Download size of the archive (17.6 MB); ~5.3 MB stay on disk after pruning. */
    const val SIZE_LABEL = "~18 MB"

    const val ENCODER_FILE = "encoder-epoch-12-avg-2-chunk-16-left-64.int8.onnx"
    const val DECODER_FILE = "decoder-epoch-12-avg-2-chunk-16-left-64.int8.onnx"
    const val JOINER_FILE = "joiner-epoch-12-avg-2-chunk-16-left-64.int8.onnx"
    const val TOKENS_FILE = "tokens.txt"
    const val KEYWORDS_FILE = "nudge_keywords.txt"

    val REQUIRED_FILES: List<String> = listOf(ENCODER_FILE, DECODER_FILE, JOINER_FILE, TOKENS_FILE)

    /** BPE pieces of "NUDGE" from the model's bpe.model (sentencepiece: ▁ N U D GE). */
    val KEYWORD_TOKENS: List<String> = listOf("▁", "N", "U", "D", "GE")

    /** Per-keyword boost (:) and trigger threshold (#), tuned against synthetic 16 kHz speech. */
    const val KEYWORD_BOOST = 4.0f
    const val KEYWORD_THRESHOLD = 0.02f

    val KEYWORDS_FILE_LINE: String =
        "${KEYWORD_TOKENS.joinToString(" ")} :$KEYWORD_BOOST #$KEYWORD_THRESHOLD @NUDGE"

    fun hasRequiredFiles(dir: File): Boolean =
        dir.isDirectory && REQUIRED_FILES.all { name ->
            File(dir, name).let { it.isFile && it.length() > 0L }
        }

    /**
     * True when every keyword token exists in the model's tokens.txt. sherpa-onnx terminates the
     * process if a keyword cannot be encoded, so this must pass before native initialisation.
     */
    fun keywordTokensSupported(tokensFileLines: List<String>): Boolean {
        val vocabulary = tokensFileLines
            .mapNotNull { line -> line.trim().substringBeforeLast(' ', "").takeIf { it.isNotEmpty() } }
            .toSet()
        return KEYWORD_TOKENS.all { it in vocabulary }
    }

    /** Deletes everything the runtime does not need (test wavs, fp32 weights, docs, bpe.model). */
    fun pruneToRuntimeFiles(dir: File) {
        dir.listFiles().orEmpty().forEach { entry ->
            if (entry.name !in REQUIRED_FILES) {
                entry.deleteRecursively()
            }
        }
    }
}
