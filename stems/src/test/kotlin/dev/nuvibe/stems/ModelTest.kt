package dev.nuvibe.stems

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * Runs Lacquer's exported Demucs model through the whole pipeline on a
 * synthetic 48 kHz song (so through the resampler too), when
 * NUVIBE_STEMS_MODEL names the model file
 * (https://vardirhq.github.io/lacquer/stems/model.json lists them).
 * How well it removes real singing is MusdbTest's job.
 */
class ModelTest {
    private val path = System.getenv("NUVIBE_STEMS_MODEL").orEmpty()

    @Test
    fun splitsASyntheticSongEndToEnd() {
        assumeTrue(path.isNotEmpty())
        val sources = listOf("drums", "bass", "other", "vocals", "guitar", "piano")
        OrtSegmentModel(path, 343_980, sources).use { model ->
            val rate = 48_000
            val n = rate * 12
            val (l, r) = song(n, rate)
            val src = ResampledSource(ArraySource(l, r, rate), 44_100)
            assertEquals(529_200, src.length)
            var at = 0
            var finite = true
            val start = System.nanoTime()
            Separator(model).instrumental(src, { a, b, c ->
                for (i in 0 until c) finite = finite && a[i].isFinite() && b[i].isFinite()
                at += c
            }) { d, t -> println("segment $d of $t") }
            val seconds = (System.nanoTime() - start) / 1e9
            val rt = Runtime.getRuntime()
            val peak = java.io.File("/proc/self/status").takeIf { it.exists() }?.readLines()
                ?.firstOrNull { it.startsWith("VmHWM") }?.trim()
            println("12 s of 48 kHz audio split in ${"%.1f".format(seconds)} s; heap limit ${rt.maxMemory() / 1_000_000} MB; peak $peak")
            assertEquals(src.length, at)
            assertTrue(finite)
        }
    }

    /** A bass line, hi-hat noise and a vibrato tone, faded in and out. */
    private fun song(n: Int, rate: Int): Pair<FloatArray, FloatArray> {
        var seed = 7L
        val l = FloatArray(n)
        val r = FloatArray(n)
        for (i in 0 until n) {
            val t = i.toDouble() / rate
            seed = seed * 6364136223846793005L + 1442695040888963407L
            val noise = ((seed ushr 33).toDouble() / (1L shl 31)) - 0.5
            val beat = t % 0.5
            val fade = minOf(1.0, t / 0.05, (n - i).toDouble() / rate / 0.05)
            val tone = 0.2 * sin(2 * PI * 330.0 * t * (1 + 0.01 * sin(2 * PI * 5.5 * t)))
            val band = noise * exp(-beat * 60) * 0.3 + 0.3 * sin(2 * PI * 55.0 * t) * exp(-beat * 4)
            l[i] = (fade * (tone + band)).toFloat()
            r[i] = (fade * (tone + 0.8 * band)).toFloat()
        }
        return l to r
    }
}
