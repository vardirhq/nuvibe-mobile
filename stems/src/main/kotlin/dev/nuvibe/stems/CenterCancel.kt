package dev.nuvibe.stems

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The quick vocal filter, used while the AI version is being made. Lead vocals are usually mixed
 * in the middle, the same in both channels, so taking the left/right difference cancels them.
 * Bass and kick drum sit in the middle too, so everything below [BASS_HZ] is kept from the middle.
 *
 * Switching on or off fades over [FADE_S], so there's no click. When a song is close to mono, the
 * difference holds almost nothing and cancelling would leave only the bass, so the filter steps
 * back and plays the song as it is.
 */
class CenterCancel(sampleRate: Int) {
    /** Whether the filter should be on. It fades to the new setting. */
    @Volatile
    var enabled = false

    /** How far the filter is in, 0..1, after the last block. */
    var wet = 0f
        private set

    private val low1 = Biquad.lowPass(sampleRate, BASS_HZ)
    private val low2 = Biquad.lowPass(sampleRate, BASS_HZ)
    private val step = 1f / (FADE_S * sampleRate)
    private val energyDecay = exp(-1.0 / (ENERGY_S * sampleRate)).toFloat()
    private var midEnergy = 0f
    private var sideEnergy = 0f

    /** Filters interleaved stereo [frames] in place. */
    fun process(samples: FloatArray, frames: Int) {
        for (f in 0 until frames) {
            val l = samples[2 * f]
            val r = samples[2 * f + 1]
            val mid = (l + r) * 0.5f
            val side = (l - r) * 0.5f
            val bass = low2.next(low1.next(mid))
            midEnergy = energyDecay * midEnergy + (1 - energyDecay) * mid * mid
            sideEnergy = energyDecay * sideEnergy + (1 - energyDecay) * side * side
            val wide = sideEnergy > MIN_SIDE * midEnergy
            val target = if (enabled && wide) 1f else 0f
            wet = if (wet < target) minOf(target, wet + step) else maxOf(target, wet - step)
            if (wet > 0f) {
                samples[2 * f] = l + wet * (bass + side - l)
                samples[2 * f + 1] = r + wet * (bass - side - r)
            }
        }
    }

    /** Forgets the filter memory, as after a seek; the fade position is kept. */
    fun reset() {
        low1.reset()
        low2.reset()
    }

    /** A second-order section, direct form II transposed. */
    private class Biquad(val b0: Float, val b1: Float, val b2: Float, val a1: Float, val a2: Float) {
        private var z1 = 0f
        private var z2 = 0f

        fun next(x: Float): Float {
            val y = b0 * x + z1
            z1 = b1 * x - a1 * y + z2
            z2 = b2 * x - a2 * y
            return y
        }

        fun reset() {
            z1 = 0f
            z2 = 0f
        }

        companion object {
            /** Butterworth low-pass; two in a row make a Linkwitz-Riley crossover. */
            fun lowPass(rate: Int, hz: Double): Biquad {
                val w = 2 * PI * hz / rate
                val alpha = sin(w) / (2 * (1 / sqrt(2.0)))
                val a0 = 1 + alpha
                val c = cos(w)
                return Biquad(
                    ((1 - c) / 2 / a0).toFloat(),
                    ((1 - c) / a0).toFloat(),
                    ((1 - c) / 2 / a0).toFloat(),
                    (-2 * c / a0).toFloat(),
                    ((1 - alpha) / a0).toFloat(),
                )
            }
        }
    }

    companion object {
        /** Below this, the middle is kept: bass and kick drum. */
        const val BASS_HZ = 150.0

        /** How long switching on or off takes. */
        const val FADE_S = 0.08f

        /** How long the mono check listens over. */
        const val ENERGY_S = 0.5

        /** Side energy below this share of the middle's (−27 dB) counts as mono. */
        const val MIN_SIDE = 0.002f
    }
}
