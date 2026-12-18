package dev.nuvibe.stems

import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt

/** Test signals, faded in and out so filters don't ring at the edges. */
object Signals {
    fun sine(freq: Double, amp: Double, rate: Int, seconds: Double, fade: Int = 2048): FloatArray {
        val n = (rate * seconds).toInt()
        val x = FloatArray(n) { (amp * sin(2 * PI * freq * it / rate)).toFloat() }
        for (i in 0 until minOf(fade, n / 2)) {
            val g = i.toFloat() / fade
            x[i] *= g
            x[n - 1 - i] *= g
        }
        return x
    }

    fun rms(x: FloatArray, from: Int = 0, to: Int = x.size): Double {
        var s = 0.0
        for (i in from until to) s += x[i].toDouble() * x[i]
        return sqrt(s / (to - from))
    }

    fun maxDiff(a: FloatArray, b: FloatArray, from: Int = 0, to: Int = a.size): Float {
        var m = 0f
        for (i in from until to) m = maxOf(m, kotlin.math.abs(a[i] - b[i]))
        return m
    }
}
