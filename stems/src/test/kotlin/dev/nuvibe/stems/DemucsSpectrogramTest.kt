package dev.nuvibe.stems

import dev.nuvibe.stems.DemucsSpectrogram.BINS
import dev.nuvibe.stems.DemucsSpectrogram.NFFT
import dev.nuvibe.stems.DemucsSpectrogram.frames
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot
import kotlin.math.sqrt

/** The same checks as Lacquer's `engine/src/stems.rs` tests. */
class DemucsSpectrogramTest {
    private val sr = 44_100

    @Test
    fun framesRoundUp() {
        assertEquals(336, frames(343_980))
        assertEquals(1, frames(1024))
        assertEquals(2, frames(1025))
    }

    @Test
    fun inverseRestoresTheSignal() {
        val left = Signals.sine(440.0, 0.5, sr, 1.0)
        val right = Signals.sine(3000.0, 0.3, sr, 1.0)
        val n = left.size
        val spec = DemucsSpectrogram.spectrogram(left, right)
        assertEquals(4 * BINS * frames(n), spec.size)
        val out = FloatArray(2 * n)
        DemucsSpectrogram.addInverse(spec, 0, out, 0, n)
        // Demucs drops the two outer frames on each side, so measure inside.
        val errL = Signals.maxDiff(left, out.copyOfRange(0, n), 4096, n - 4096)
        val errR = Signals.maxDiff(right, out.copyOfRange(n, 2 * n), 4096, n - 4096)
        assertTrue("largest error ${maxOf(errL, errR)}", maxOf(errL, errR) < 1e-4f)
    }

    @Test
    fun aSineLandsInItsBinAtTheNormalisedLevel() {
        val freq = 100.0 * sr / NFFT
        val x = Signals.sine(freq, 0.5, sr, 1.0, fade = 0)
        val spec = DemucsSpectrogram.spectrogram(x, x)
        val le = frames(x.size)
        val t = le / 2
        fun mag(k: Int) = hypot(spec[k * le + t], spec[BINS * le + k * le + t])
        val peak = (0 until BINS).maxBy { mag(it) }
        assertEquals(100, peak)
        val expected = 0.5f * sqrt(NFFT.toFloat()) / 4f
        assertEquals(expected, mag(100), expected * 0.01f)
    }
}
