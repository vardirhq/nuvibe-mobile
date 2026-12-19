package dev.nuvibe.stems

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt

class CenterCancelTest {
    private val rate = 44_100

    /** Stereo: a centred "voice" at 1 kHz, a bass at 60 Hz in the middle, and a guitar at 440 Hz on the left. */
    private fun song(seconds: Double, voice: Float = 0.3f, guitar: Float = 0.2f): FloatArray {
        val n = (seconds * rate).toInt()
        return FloatArray(2 * n).also { s ->
            for (i in 0 until n) {
                val t = i.toDouble() / rate
                val v = voice * sin(2 * PI * 1000 * t).toFloat()
                val b = 0.3f * sin(2 * PI * 60 * t).toFloat()
                val g = guitar * sin(2 * PI * 440 * t).toFloat()
                s[2 * i] = v + b + g
                s[2 * i + 1] = v + b
            }
        }
    }

    /** Level of [hz] in the left channel over the last half second. */
    private fun level(s: FloatArray, hz: Double): Double {
        val n = s.size / 2
        val from = n - rate / 2
        var re = 0.0
        var im = 0.0
        for (i in from until n) {
            val a = 2 * PI * hz * i / rate
            re += s[2 * i] * kotlin.math.cos(a)
            im += s[2 * i] * sin(a)
        }
        return 2 * sqrt(re * re + im * im) / (n - from)
    }

    @Test
    fun removesTheCentreAndKeepsTheBassAndTheSides() {
        val s = song(2.0)
        CenterCancel(rate).apply { enabled = true }.process(s, s.size / 2)
        assertTrue("voice ${level(s, 1000.0)}", level(s, 1000.0) < 0.01)
        assertEquals(0.3, level(s, 60.0), 0.03)
        // The guitar is half in the difference: it's kept at half level.
        assertEquals(0.1, level(s, 440.0), 0.02)
    }

    @Test
    fun leavesTheSongAloneWhenOff() {
        val s = song(1.0)
        val before = s.copyOf()
        CenterCancel(rate).process(s, s.size / 2)
        assertTrue(s.contentEquals(before))
    }

    @Test
    fun stepsBackOnAMonoSong() {
        val s = song(2.0, guitar = 0f)
        val filter = CenterCancel(rate).apply { enabled = true }
        filter.process(s, s.size / 2)
        assertEquals(0f, filter.wet)
        assertEquals(0.3, level(s, 1000.0), 0.01)
    }

    @Test
    fun fadesInAndOut() {
        val s = song(1.0)
        val filter = CenterCancel(rate).apply { enabled = true }
        val half = (CenterCancel.FADE_S * rate / 2).toInt()
        // A few frames for the mono check, then half the fade.
        filter.process(s, 200)
        val start = filter.wet
        filter.process(s.copyOfRange(4000, 4000 + 2 * half), half)
        assertEquals(start + 0.5f, filter.wet, 0.02f)
        filter.process(s.copyOfRange(10_000, s.size), s.size / 2 - 5000)
        assertEquals(1f, filter.wet)
        filter.enabled = false
        filter.process(s.copyOfRange(0, 2 * half), half)
        assertEquals(0.5f, filter.wet, 0.02f)
    }
}
