package dev.tehcmanmax.saynudge.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Streaming second-order Butterworth high-pass filter for live 16-bit microphone PCM.
 *
 * Many phone microphones deliver a DC offset plus low-frequency rumble from handling, wind or a
 * car. That energy carries no speech, yet it inflates the level meter's RMS and can push the
 * silence detector, the keyword spotter and speech-to-text away from the clean speech they were
 * trained on. Cutting below ~80 Hz removes it while leaving the speech band (male fundamentals
 * start around 85 Hz) untouched: at 16 kHz the filter keeps 1 kHz within 0.01 dB and attenuates
 * 30 Hz by about 17 dB. DC is removed completely (double zero at z = 1).
 *
 * Coefficients follow the RBJ Audio EQ Cookbook high-pass biquad with Q = 1/sqrt(2). The filter
 * runs in transposed direct form II with double precision state that persists across [process]
 * calls, so filtering a stream in chunks gives exactly the same samples as filtering it at once.
 * [process] works in place and never allocates, so it is safe on the recorder's read thread.
 * Output is rounded and clamped to the 16-bit range: a full-scale step can overshoot, and a plain
 * `toShort()` would wrap it into a loud click of the opposite sign.
 *
 * Not thread safe: use one instance per recording, from one thread.
 */
class HighPassFilter(
    sampleRate: Int,
    cutoffHz: Double = DEFAULT_CUTOFF_HZ
) {
    companion object {
        /** Below the lowest adult speech fundamentals, above most handling and wind rumble. */
        const val DEFAULT_CUTOFF_HZ = 80.0
    }

    private val b0: Double
    private val b1: Double
    private val b2: Double
    private val a1: Double
    private val a2: Double

    private var z1 = 0.0
    private var z2 = 0.0

    init {
        require(sampleRate > 0) { "sampleRate must be > 0" }
        require(cutoffHz > 0.0 && cutoffHz < sampleRate / 2.0) { "cutoffHz must be in (0, Nyquist)" }
        val w0 = 2.0 * PI * cutoffHz / sampleRate
        val cosW0 = cos(w0)
        val alpha = sin(w0) / (2.0 * (1.0 / sqrt(2.0)))
        val a0 = 1.0 + alpha
        b0 = (1.0 + cosW0) / 2.0 / a0
        b1 = -(1.0 + cosW0) / a0
        b2 = b0
        a1 = -2.0 * cosW0 / a0
        a2 = (1.0 - alpha) / a0
    }

    /** Filters the first [count] samples of [buffer] in place, continuing from the previous call. */
    fun process(buffer: ShortArray, count: Int = buffer.size) {
        val n = count.coerceIn(0, buffer.size)
        var s1 = z1
        var s2 = z2
        for (i in 0 until n) {
            val x = buffer[i].toDouble()
            val y = b0 * x + s1
            s1 = b1 * x - a1 * y + s2
            s2 = b2 * x - a2 * y
            buffer[i] = y.roundToInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                .toShort()
        }
        z1 = s1
        z2 = s2
    }

    /** Clears the filter memory, as if no samples had been processed yet. */
    fun reset() {
        z1 = 0.0
        z2 = 0.0
    }
}
