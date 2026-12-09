package dev.tehcmanmax.saynudge.audio.importer

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** Sample rate of every WAV Saynudge stores and transcribes (matches live captures). */
const val TARGET_SAMPLE_RATE = 16_000

/** Averages interleaved 16-bit frames into mono. Averaging can never clip. */
fun downmixToMono(interleaved: ShortArray, channels: Int): ShortArray =
    downmixToMono(interleaved, interleaved.size, channels)

/** Averages the first [length] interleaved 16-bit samples into mono frames (trailing partial frame dropped). */
fun downmixToMono(interleaved: ShortArray, length: Int, channels: Int): ShortArray {
    require(channels >= 1) { "channels must be >= 1" }
    val usable = length.coerceIn(0, interleaved.size)
    if (channels == 1) return interleaved.copyOf(usable)
    val frames = usable / channels
    val out = ShortArray(frames)
    var idx = 0
    for (f in 0 until frames) {
        var sum = 0
        for (c in 0 until channels) sum += interleaved[idx++]
        out[f] = (sum / channels).toShort()
    }
    return out
}

/** Averages interleaved float frames (nominal range −1..1) into mono 16-bit PCM. */
fun downmixToMono(interleaved: FloatArray, channels: Int): ShortArray =
    downmixToMono(interleaved, interleaved.size, channels)

fun downmixToMono(interleaved: FloatArray, length: Int, channels: Int): ShortArray {
    require(channels >= 1) { "channels must be >= 1" }
    val usable = length.coerceIn(0, interleaved.size)
    val frames = usable / channels
    val out = ShortArray(frames)
    var idx = 0
    for (f in 0 until frames) {
        var sum = 0.0
        for (c in 0 until channels) sum += interleaved[idx++]
        out[f] = floatToPcm16((sum / channels).toFloat())
    }
    return out
}

/** Clamps a nominal −1..1 float sample to 16-bit PCM (NaN → silence). */
fun floatToPcm16(sample: Float): Short {
    if (sample.isNaN()) return 0
    return (sample.coerceIn(-1f, 1f) * 32767f).roundToInt().toShort()
}

/**
 * Converts little-endian interleaved PCM bytes to 16-bit samples.
 * Supports unsigned 8-bit, signed 16/24/32-bit integer and 32/64-bit IEEE float.
 * Only whole samples within [length] bytes are converted.
 */
fun pcmBytesToShorts(bytes: ByteArray, length: Int, bitsPerSample: Int, isFloat: Boolean): ShortArray {
    val bytesPerSample = bitsPerSample / 8
    require(bytesPerSample in 1..8) { "Unsupported bits per sample: $bitsPerSample" }
    val count = length.coerceIn(0, bytes.size) / bytesPerSample
    val out = ShortArray(count)
    var p = 0
    for (i in 0 until count) {
        out[i] = when {
            isFloat && bitsPerSample == 32 -> {
                val bits = (bytes[p].toInt() and 0xFF) or
                    ((bytes[p + 1].toInt() and 0xFF) shl 8) or
                    ((bytes[p + 2].toInt() and 0xFF) shl 16) or
                    ((bytes[p + 3].toInt() and 0xFF) shl 24)
                floatToPcm16(Float.fromBits(bits))
            }
            isFloat && bitsPerSample == 64 -> {
                var bits = 0L
                for (b in 7 downTo 0) bits = (bits shl 8) or (bytes[p + b].toLong() and 0xFF)
                floatToPcm16(Double.fromBits(bits).toFloat())
            }
            isFloat -> throw IllegalArgumentException("Unsupported float width: $bitsPerSample")
            bitsPerSample == 8 -> (((bytes[p].toInt() and 0xFF) - 128) shl 8).toShort()
            // For 16/24/32-bit signed integers keep the two most significant bytes.
            else -> ((bytes[p + bytesPerSample - 1].toInt() shl 8) or
                (bytes[p + bytesPerSample - 2].toInt() and 0xFF)).toShort()
        }
        p += bytesPerSample
    }
    return out
}

/**
 * Streaming mono resampler: optional windowed-sinc anti-alias low-pass (when downsampling)
 * followed by exact-integer linear interpolation. Output length over the whole stream is exactly
 * `ceil(totalInput * dstRate / srcRate)`, so duration is preserved to within one output sample
 * regardless of how the input is chunked.
 */
class StreamingResampler(
    private val srcRate: Int,
    private val dstRate: Int = TARGET_SAMPLE_RATE,
    antiAlias: Boolean = true
) {
    init {
        require(srcRate > 0 && dstRate > 0) { "Sample rates must be positive" }
    }

    private val passthrough = srcRate == dstRate
    private val filter: LowPassFir? =
        if (antiAlias && srcRate > dstRate) LowPassFir(cutoffHz = dstRate * 0.45, sampleRate = srcRate) else null

    private var consumed = 0L
    private var lastSample = 0
    private var nextOut = 0L
    private var finished = false

    fun process(input: ShortArray, length: Int = input.size): ShortArray {
        check(!finished) { "Resampler already flushed" }
        val len = length.coerceIn(0, input.size)
        if (passthrough) return input.copyOf(len)
        val filtered = filter?.process(input, len) ?: input.copyOf(len)
        return interpolate(filtered, filtered.size)
    }

    /** Emits the remaining tail; call exactly once at end of stream. */
    fun flush(): ShortArray {
        check(!finished) { "Resampler already flushed" }
        finished = true
        if (passthrough) return ShortArray(0)
        val head = filter?.flush()?.let { interpolate(it, it.size) } ?: ShortArray(0)
        // Remaining outputs all sit on the final source sample (i0 == total - 1): hold it.
        val total = consumed
        val tail = ArrayList<Short>()
        while (total > 0 && (nextOut * srcRate) / dstRate < total) {
            tail.add(lastSample.toShort())
            nextOut++
        }
        return head + tail.toShortArray()
    }

    private fun interpolate(chunk: ShortArray, len: Int): ShortArray {
        val base = consumed
        val end = base + len
        // Output k needs source samples i0 = floor(k*src/dst) and i0+1 < end, i.e.
        // k < ceil((end - 1) * dst / src). Earlier chunks emitted every k below that bound.
        val limit = if (end <= 1) 0L else ((end - 1) * dstRate + srcRate - 1) / srcRate
        val count = (limit - nextOut).coerceAtLeast(0L).toInt()
        val out = ShortArray(count)
        for (n in 0 until count) {
            val num = nextOut * srcRate
            val i0 = num / dstRate
            val frac = num % dstRate
            val s0 = if (i0 < base) lastSample else chunk[(i0 - base).toInt()].toInt()
            val s1 = chunk[(i0 + 1 - base).toInt()].toInt()
            val value = (s0.toLong() * (dstRate - frac) + s1.toLong() * frac + dstRate / 2) / dstRate
            out[n] = value.toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            nextOut++
        }
        if (len > 0) lastSample = chunk[len - 1].toInt()
        consumed = end
        return out
    }
}

/** One-shot convenience wrapper around [StreamingResampler] for mono 16-bit PCM. */
fun resampleTo16k(pcm: ShortArray, srcRate: Int): ShortArray {
    if (srcRate == TARGET_SAMPLE_RATE) return pcm.copyOf()
    val resampler = StreamingResampler(srcRate, TARGET_SAMPLE_RATE)
    return resampler.process(pcm) + resampler.flush()
}

/**
 * Streaming linear-phase FIR low-pass (Hamming-windowed sinc, ~2.5 kHz transition at 48 kHz). Output is delay-compensated:
 * the n-th output sample is aligned with the n-th input sample and the total output length
 * equals the total input length once [flush] is called.
 */
internal class LowPassFir(cutoffHz: Double, sampleRate: Int, taps: Int = 63) {
    private val coefficients: FloatArray
    private val delay: Int = (taps - 1) / 2
    private val history: FloatArray
    private var writePos = 0
    private var received = 0L

    init {
        require(taps % 2 == 1 && taps >= 3) { "taps must be odd and >= 3" }
        val fc = (cutoffHz / sampleRate).coerceIn(0.0001, 0.4999)
        val raw = DoubleArray(taps) { n ->
            val m = n - delay
            val sinc = if (m == 0) 2 * fc else sin(2 * PI * fc * m) / (PI * m)
            val window = 0.54 - 0.46 * cos(2 * PI * n / (taps - 1))
            sinc * window
        }
        val sum = raw.sum()
        coefficients = FloatArray(taps) { (raw[it] / sum).toFloat() }
        history = FloatArray(taps)
    }

    fun process(input: ShortArray, length: Int): ShortArray {
        val out = ShortArray(length)
        var n = 0
        for (i in 0 until length) {
            val y = push(input[i].toFloat())
            if (y != null) out[n++] = y
        }
        return if (n == length) out else out.copyOf(n)
    }

    fun flush(): ShortArray {
        val pending = minOf(delay.toLong(), received).toInt()
        val out = ShortArray(pending)
        var n = 0
        repeat(delay) {
            val y = push(0f)
            if (y != null && n < pending) out[n++] = y
        }
        return out.copyOf(n)
    }

    private fun push(sample: Float): Short? {
        history[writePos] = sample
        writePos = (writePos + 1) % history.size
        received++
        if (received <= delay) return null
        var acc = 0f
        var idx = writePos - 1
        for (k in coefficients.indices) {
            if (idx < 0) idx += history.size
            acc += coefficients[k] * history[idx]
            idx--
        }
        return acc.roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
    }
}
