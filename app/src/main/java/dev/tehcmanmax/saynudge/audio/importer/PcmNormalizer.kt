package dev.tehcmanmax.saynudge.audio.importer

/**
 * Streams decoded interleaved PCM of any rate/channel count into 16 kHz mono 16-bit samples,
 * delivered to [sink]. Enforces the maximum import duration *while* decoding (from source frame
 * counts) so oversize files fail fast regardless of their metadata.
 */
class PcmNormalizer(
    private val sink: (ShortArray, Int) -> Unit,
    private val maxDurationMs: Long = AudioImportPolicy.MAX_DURATION_MS
) {
    private var resampler: StreamingResampler? = null
    private var resamplerRate = 0
    private var sourceDurationUs = 0.0
    private var finished = false

    /** Total 16 kHz mono samples delivered to [sink] so far. */
    var outputSamples: Long = 0L
        private set

    fun acceptInterleaved(samples: ShortArray, length: Int, channels: Int, sampleRate: Int) {
        validateFormat(channels, sampleRate)
        val mono = downmixToMono(samples, length, channels)
        acceptMono(mono, sampleRate)
    }

    fun acceptInterleaved(samples: FloatArray, length: Int, channels: Int, sampleRate: Int) {
        validateFormat(channels, sampleRate)
        val mono = downmixToMono(samples, length, channels)
        acceptMono(mono, sampleRate)
    }

    /** Flushes the resampler tail and returns the output duration in milliseconds. */
    fun finish(): Long {
        if (!finished) {
            finished = true
            resampler?.let { emit(it.flush()) }
            resampler = null
        }
        return outputSamples * 1000L / TARGET_SAMPLE_RATE
    }

    private fun acceptMono(mono: ShortArray, sampleRate: Int) {
        check(!finished) { "Normalizer already finished" }
        if (mono.isEmpty()) return
        sourceDurationUs += mono.size * 1_000_000.0 / sampleRate
        if (sourceDurationUs / 1000.0 > maxDurationMs) {
            throw AudioImportException(ImportError.TOO_LONG)
        }
        val current = resampler
        val active = if (current == null || resamplerRate != sampleRate) {
            // Decoder reported a new output rate mid-stream: drain the old one, start fresh.
            current?.let { emit(it.flush()) }
            StreamingResampler(sampleRate, TARGET_SAMPLE_RATE).also {
                resampler = it
                resamplerRate = sampleRate
            }
        } else {
            current
        }
        emit(active.process(mono))
    }

    private fun emit(out: ShortArray) {
        if (out.isEmpty()) return
        sink(out, out.size)
        outputSamples += out.size
    }

    private fun validateFormat(channels: Int, sampleRate: Int) {
        if (channels !in 1..32 || sampleRate !in 1_000..768_000) {
            throw AudioImportException(ImportError.UNREADABLE)
        }
    }
}
