package dev.nuvibe.stems

import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.log10

/**
 * How well the split takes the vocals out of real songs. Runs when
 * NUVIBE_STEMS_MODEL names the model and NUVIBE_MUSDB a folder of clips:
 * `<n>.mix.f32` and `<n>.vocals.f32`, interleaved stereo 32-bit floats at
 * 44.1 kHz, extracted from MUSDB18's test set (e.g. its 7-second sample,
 * `ffmpeg -i song.stem.mp4 -map 0:0 -f f32le n.mix.f32 -map 0:4 -f f32le n.vocals.f32`).
 * Real music stays out of the repository.
 */
class MusdbTest {
    private val model = System.getenv("NUVIBE_STEMS_MODEL").orEmpty()
    private val dir = System.getenv("NUVIBE_MUSDB").orEmpty()

    private fun stereo(file: File): Pair<FloatArray, FloatArray> {
        val buf = ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        val n = buf.remaining() / 2
        val l = FloatArray(n)
        val r = FloatArray(n)
        for (i in 0 until n) {
            l[i] = buf.get()
            r[i] = buf.get()
        }
        return l to r
    }

    private fun energy(vararg xs: FloatArray): Double = xs.sumOf { x -> x.sumOf { it.toDouble() * it } }

    @Test
    fun takesTheVocalsOutOfRealSongs() {
        assumeTrue(model.isNotEmpty() && dir.isNotEmpty())
        val sources = listOf("drums", "bass", "other", "vocals", "guitar", "piano")
        val results = mutableListOf<Double>()
        OrtSegmentModel(model, 343_980, sources).use { net ->
            val clips = File(dir).listFiles { f -> f.name.endsWith(".mix.f32") }!!.sortedBy { it.name }
            for (clip in clips) {
                val (ml, mr) = stereo(clip)
                val (vl, vr) = stereo(File(dir, clip.name.replace(".mix.", ".vocals.")))
                val il = FloatArray(ml.size)
                val ir = FloatArray(ml.size)
                var at = 0
                Separator(net).instrumental(ArraySource(ml, mr, 44_100), { l, r, c ->
                    l.copyInto(il, at, 0, c); r.copyInto(ir, at, 0, c); at += c
                })
                // The vocals the split found are the song less its instrumental.
                val errL = FloatArray(ml.size) { vl[it] - (ml[it] - il[it]) }
                val errR = FloatArray(ml.size) { vr[it] - (mr[it] - ir[it]) }
                val vocals = energy(vl, vr)
                if (vocals < 1e-3 * energy(ml, mr)) continue // no singing in this clip
                val sdr = 10 * log10(vocals / energy(errL, errR))
                // What's left of the voice in the instrumental, against the voice itself.
                println("${clip.name}: vocals SDR ${"%.1f".format(sdr)} dB; voice left in the instrumental " +
                    "${"%.1f".format(-sdr)} dB")
                results += sdr
            }
        }
        val median = results.sorted()[results.size / 2]
        println("median vocals SDR ${"%.1f".format(median)} dB over ${results.size} clips")
        assertTrue(median > 6)
    }
}
