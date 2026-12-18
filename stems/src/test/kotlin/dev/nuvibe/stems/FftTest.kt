package dev.nuvibe.stems

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

class FftTest {
    @Test
    fun matchesTheDefinitionBothWays() {
        val n = 64
        val re = FloatArray(n) { sin(it * 0.37f) + 0.1f * it }
        val im = FloatArray(n) { cos(it * 1.3f) }
        val (er, ei) = naive(re, im, -1.0)
        val r = re.copyOf()
        val i = im.copyOf()
        Fft(n).forward(r, i)
        for (k in 0 until n) {
            assertEquals(er[k], r[k].toDouble(), 1e-3)
            assertEquals(ei[k], i[k].toDouble(), 1e-3)
        }
        Fft(n).inverse(r, i)
        for (k in 0 until n) {
            assertEquals(re[k], r[k] / n, 1e-4f)
            assertEquals(im[k], i[k] / n, 1e-4f)
        }
    }

    private fun naive(re: FloatArray, im: FloatArray, sign: Double): Pair<DoubleArray, DoubleArray> {
        val n = re.size
        val outR = DoubleArray(n)
        val outI = DoubleArray(n)
        for (k in 0 until n) for (t in 0 until n) {
            val a = sign * 2 * PI * k * t / n
            outR[k] += re[t] * cos(a) - im[t] * sin(a)
            outI[k] += re[t] * sin(a) + im[t] * cos(a)
        }
        return outR to outI
    }
}
