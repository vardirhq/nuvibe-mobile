package dev.nuvibe.stems

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * In-place radix-2 complex FFT of a fixed power-of-two size. Like rustfft,
 * neither direction is normalised.
 */
class Fft(val size: Int) {
    private val bits = Integer.numberOfTrailingZeros(size)
    private val cosTable = DoubleArray(size / 2) { cos(2 * PI * it / size) }
    private val sinTable = DoubleArray(size / 2) { sin(2 * PI * it / size) }
    private val reversed = IntArray(size) { Integer.reverse(it) ushr (32 - bits) }

    init {
        require(size >= 2 && size and (size - 1) == 0) { "FFT size must be a power of two" }
    }

    fun forward(re: FloatArray, im: FloatArray) = transform(re, im, -1.0)

    fun inverse(re: FloatArray, im: FloatArray) = transform(re, im, 1.0)

    private fun transform(re: FloatArray, im: FloatArray, sign: Double) {
        for (i in 0 until size) {
            val j = reversed[i]
            if (j > i) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }
        var len = 2
        while (len <= size) {
            val half = len / 2
            val step = size / len
            var start = 0
            while (start < size) {
                for (k in 0 until half) {
                    val wr = cosTable[k * step]
                    val wi = sign * sinTable[k * step]
                    val a = start + k
                    val b = a + half
                    val xr = re[b] * wr - im[b] * wi
                    val xi = re[b] * wi + im[b] * wr
                    re[b] = (re[a] - xr).toFloat()
                    im[b] = (im[a] - xi).toFloat()
                    re[a] = (re[a] + xr).toFloat()
                    im[a] = (im[a] + xi).toFloat()
                }
                start += len
            }
            len *= 2
        }
    }
}
