package dev.nuvibe.stems

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SeparatorTest {
    /** A stand-in network that calls a fixed share of the levelled segment "vocals" and the rest "other". */
    private class ShareModel(override val segment: Int, private val share: Float) : SegmentModel {
        override val sources = listOf("other", "vocals")
        var runs = 0

        override fun run(mix: FloatArray, mag: FloatArray, source: Int): SegmentModel.Output {
            runs++
            val frames = DemucsSpectrogram.frames(segment)
            val gain = if (sources[source] == "vocals") share else 1 - share
            val wave = FloatArray(2 * segment) { gain * mix[it] }
            // The spectrogram branch adds nothing here; its inverse is checked on its own.
            return SegmentModel.Output(FloatArray(4 * DemucsSpectrogram.BINS * frames), wave)
        }

        override fun close() {}
    }

    private fun song(seconds: Double, rate: Int = 44_100): ArraySource {
        val l = Signals.sine(220.0, 0.4, rate, seconds)
        val r = Signals.sine(330.0, 0.3, rate, seconds)
        for (i in l.indices) l[i] += 0.05f // an offset, to check the levelling puts the mean back
        return ArraySource(l, r, rate)
    }

    private fun collect(sep: Separator, src: PcmSource): Pair<FloatArray, FloatArray> {
        val l = FloatArray(src.length)
        val r = FloatArray(src.length)
        var at = 0
        sep.instrumental(src, { a, b, n -> a.copyInto(l, at, 0, n); b.copyInto(r, at, 0, n); at += n })
        assertEquals(src.length, at)
        return l to r
    }

    @Test
    fun theInstrumentalIsTheSongLessTheVocalsEverywhere() {
        // Short segments, so a few seconds of song cross many segment boundaries and a short last one.
        val model = ShareModel(segment = 8192, share = 0.3f)
        val src = song(1.37)
        val (l, r) = collect(Separator(model), src)
        val sl = FloatArray(src.length)
        val sr = FloatArray(src.length)
        src.read(0, src.length, sl, sr)
        // Vocals are 30 % of the levelled song plus the mean; the rest is the instrumental.
        val (mean, _) = Separator.level(src)
        for (i in 0 until src.length) {
            assertEquals(0.7f * (sl[i] - mean), l[i], 2e-5f)
            assertEquals(0.7f * (sr[i] - mean), r[i], 2e-5f)
        }
        assertEquals(Separator(model).segments(src.length), model.runs)
    }

    @Test
    fun theVocalsAndTheInstrumentalAddUpToTheSong() {
        val model = ShareModel(segment = 8192, share = 0.3f)
        val src = song(1.37)
        val il = FloatArray(src.length)
        val ir = FloatArray(src.length)
        val vl = FloatArray(src.length)
        val vr = FloatArray(src.length)
        var at = 0
        var vat = 0
        Separator(model).instrumental(
            src,
            { a, b, n -> a.copyInto(il, at, 0, n); b.copyInto(ir, at, 0, n); at += n },
            { a, b, n -> a.copyInto(vl, vat, 0, n); b.copyInto(vr, vat, 0, n); vat += n },
        )
        assertEquals(src.length, vat)
        val sl = FloatArray(src.length)
        val sr = FloatArray(src.length)
        src.read(0, src.length, sl, sr)
        for (i in 0 until src.length) {
            assertEquals(sl[i], il[i] + vl[i], 1e-5f)
            assertEquals(sr[i], ir[i] + vr[i], 1e-5f)
        }
    }

    @Test
    fun aSongShorterThanOneSegmentStillComesOutWhole() {
        val model = ShareModel(segment = 343_980, share = 1f)
        val src = song(0.5)
        val (l, _) = collect(Separator(model), src)
        assertEquals(1, model.runs)
        // All of it is "vocals": the instrumental is silence.
        assertTrue(Signals.rms(l) < 1e-6)
    }

    @Test
    fun theTriangleMatchesDemucs() {
        val w = Separator.triangle(6)
        assertEquals(listOf(1 / 3f, 2 / 3f, 1f, 1f, 2 / 3f, 1 / 3f), w.toList())
    }
}
