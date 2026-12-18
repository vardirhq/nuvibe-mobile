package dev.nuvibe.stems

import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.log10
import org.junit.Assert.assertTrue

/**
 * Compares the port with Lacquer's Rust engine, on outputs it wrote with
 * `stems::spectrogram`, `stems::add_inverse` and `Resampler::fine`. Runs when
 * NUVIBE_LACQUER_REF names the folder they were written to.
 */
class LacquerReferenceTest {
    private val dir = System.getenv("NUVIBE_LACQUER_REF").orEmpty()

    private fun load(name: String): FloatArray {
        val bytes = File(dir, name).readBytes()
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        return FloatArray(buf.remaining()).also { buf.get(it) }
    }

    /** How far below `ref` the difference is, in dB. */
    private fun snr(ref: FloatArray, got: FloatArray): Double {
        assertTrue("sizes ${ref.size} and ${got.size}", ref.size == got.size)
        var s = 0.0
        var e = 0.0
        for (i in ref.indices) {
            s += ref[i].toDouble() * ref[i]
            val d = ref[i] - got[i].toDouble()
            e += d * d
        }
        return 10 * log10(s / e.coerceAtLeast(1e-30))
    }

    @Test
    fun matchesTheRustEngine() {
        assumeTrue(dir.isNotEmpty())
        val left = load("left.f32")
        val right = load("right.f32")
        val spec = DemucsSpectrogram.spectrogram(left, right)
        val specSnr = snr(load("spec.f32"), spec)
        val out = FloatArray(2 * left.size) { 0.25f }
        DemucsSpectrogram.addInverse(load("spec2.f32"), 0, out, 0, left.size)
        val invSnr = snr(load("inverse.f32"), out)
        val res48 = readAll(ResampledSource(ArraySource(left.copyOf(100_000), left.copyOf(100_000), 48_000), 44_100))
        val res22 = readAll(ResampledSource(ArraySource(left.copyOf(100_000), left.copyOf(100_000), 22_050), 44_100))
        val r48 = snr(load("res48.f32"), res48)
        val r22 = snr(load("res22.f32"), res22)
        println("spectrogram ${"%.1f".format(specSnr)} dB, inverse ${"%.1f".format(invSnr)} dB, " +
            "resample 48k ${"%.1f".format(r48)} dB, 22k ${"%.1f".format(r22)} dB")
        assertTrue(specSnr > 100 && invSnr > 100 && r48 > 100 && r22 > 100)
    }

    private fun readAll(src: PcmSource): FloatArray {
        val l = FloatArray(src.length)
        val r = FloatArray(src.length)
        // In uneven pieces, to check reads line up wherever they start.
        var at = 0
        var piece = 777
        while (at < src.length) {
            val n = minOf(piece, src.length - at)
            src.read(at, n, l, r, at)
            at += n
            piece = piece * 3 % 10007 + 1
        }
        return l
    }
}
