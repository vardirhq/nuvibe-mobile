package dev.nuvibe.stems

import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin

/**
 * A [PcmSource] at another rate, converted on demand through a windowed-sinc
 * low-pass. A port of Lacquer's fine resampler (`engine/src/resample.rs`):
 * 32 zero crossings, passing up to 97 % of the output Nyquist (21.4 kHz at
 * 44.1 kHz), with one row of taps per fractional position between input samples.
 */
class ResampledSource(private val input: PcmSource, override val sampleRate: Int) : PcmSource {
    private val step = input.sampleRate.toDouble() / sampleRate
    private val phases: Int
    private val half: Int
    private val coefs: FloatArray

    override val length: Int = (input.length / step).roundToLong().toInt()

    init {
        val g = gcd(input.sampleRate, sampleRate)
        phases = (sampleRate / g).coerceAtMost(MAX_PHASES)
        val cutoff = minOf(PASS * 0.5 * sampleRate / input.sampleRate, 0.5 * PASS)
        val reach = ZERO_CROSSINGS / (2.0 * cutoff)
        half = ceil(reach).toInt()
        val taps = 2 * half
        coefs = FloatArray(phases * taps)
        for (phase in 0 until phases) {
            val frac = phase.toDouble() / phases
            for (k in 0 until taps) {
                val d = frac + half - 1.0 - k
                val x = 2.0 * cutoff * d
                val sinc = if (x == 0.0) 1.0 else sin(PI * x) / (PI * x)
                coefs[phase * taps + k] = (2.0 * cutoff * sinc * blackman(d / reach)).toFloat()
            }
        }
    }

    override fun read(start: Int, count: Int, left: FloatArray, right: FloatArray, at: Int) {
        if (count <= 0) return
        val taps = 2 * half
        val firstBase = floor(start * step).toInt()
        val lastBase = floor((start + count - 1) * step).toInt() + 1
        val origin = firstBase - half + 1
        val span = lastBase - firstBase + taps + 1
        val inL = FloatArray(span)
        val inR = FloatArray(span)
        input.read(origin, span, inL, inR, 0)
        for (i in 0 until count) {
            val t = (start + i) * step
            var base = floor(t).toInt()
            var phase = ((t - base) * phases).roundToInt()
            if (phase == phases) {
                base += 1
                phase = 0
            }
            val from = base - half + 1 - origin
            val c = phase * taps
            var l = 0f
            var r = 0f
            for (j in 0 until taps) {
                val w = coefs[c + j]
                l += inL[from + j] * w
                r += inR[from + j] * w
            }
            left[at + i] = l
            right[at + i] = r
        }
    }

    private companion object {
        const val ZERO_CROSSINGS = 32.0
        const val PASS = 0.97
        const val MAX_PHASES = 2048

        fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)

        /** Blackman window over -1..1, zero outside. */
        fun blackman(x: Double): Double {
            if (x <= -1.0 || x >= 1.0) return 0.0
            val p = PI * (x + 1.0)
            return 0.42 - 0.5 * cos(p) + 0.08 * cos(2 * p)
        }
    }
}
