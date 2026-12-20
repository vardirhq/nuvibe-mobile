package dev.nuvibe.stems

import kotlin.math.sqrt

/**
 * Takes the vocals out of a song with a [SegmentModel], the way Demucs's own
 * `apply_model` splits it (as Lacquer's `web/src/stems/separate.ts` does): the
 * song is levelled to unit deviation, cut into segments that overlap by a
 * quarter, and the results cross-faded with triangular weights. No random
 * shifts, so the result is repeatable.
 *
 * Only the vocals are rebuilt, and the instrumental is the song less its
 * vocals, so the two add up to the song exactly. The song is read and the
 * instrumental written a segment at a time, so memory stays the same
 * whatever the song's length.
 */
class Separator(private val model: SegmentModel) {
    private val vocals = model.sources.indexOf("vocals").also {
        require(it >= 0) { "The model has no vocals source" }
    }

    /** Receives the instrumental in order, `count` samples per channel at a time. */
    fun interface Sink {
        fun write(left: FloatArray, right: FloatArray, count: Int)
    }

    /** Segments done and the total. Throw from it (e.g. CancellationException) to stop. */
    fun interface Progress {
        fun update(done: Int, total: Int)
    }

    /** Number of model runs for a song of `length` samples. */
    fun segments(length: Int): Int {
        val stride = stride()
        return if (length <= 0) 0 else (length + stride - 1) / stride
    }

    private fun stride(): Int = ((1 - OVERLAP) * model.segment).toInt()

    /**
     * Writes the instrumental of `song` (at the model's 44.1 kHz) to `sink`, and
     * its vocals to `vocals` if given, in step: the two add up to the song.
     */
    fun instrumental(song: PcmSource, sink: Sink, vocals: Sink? = null, progress: Progress = Progress { _, _ -> }) {
        val total = song.length
        val segment = model.segment
        val stride = stride()
        val (mean, scale) = level(song)
        val weight = triangle(segment)
        // Running sums over the window [offset, offset + segment).
        val accL = FloatArray(segment)
        val accR = FloatArray(segment)
        val accW = FloatArray(segment)
        val input = FloatArray(2 * segment)
        val songL = FloatArray(stride)
        val songR = FloatArray(stride)
        val voiceL = FloatArray(stride)
        val voiceR = FloatArray(stride)
        val count = segments(total)
        for (n in 0 until count) {
            val offset = n * stride
            val valid = minOf(segment, total - offset)
            readLevelled(song, offset - (segment - valid) / 2, segment, input, mean, scale)
            val voice = runVocals(input)
            // Keep the middle `valid` samples, as Demucs's center_trim.
            val trim = (segment - valid) / 2
            for (i in 0 until valid) {
                accW[i] += weight[i]
                accL[i] += weight[i] * voice[trim + i]
                accR[i] += weight[i] * voice[segment + trim + i]
            }
            // Everything before the next segment's start is final.
            val done = if (n == count - 1) valid else stride
            song.read(offset, done, songL, songR)
            for (i in 0 until done) {
                val w = accW[i]
                voiceL[i] = accL[i] / w * scale + mean
                voiceR[i] = accR[i] / w * scale + mean
                songL[i] -= voiceL[i]
                songR[i] -= voiceR[i]
            }
            sink.write(songL, songR, done)
            vocals?.write(voiceL, voiceR, done)
            shift(accL, stride)
            shift(accR, stride)
            shift(accW, stride)
            progress.update(n + 1, count)
        }
    }

    /** One segment's vocals, left then right: the time branch plus the inverse of the spectrogram branch. */
    private fun runVocals(input: FloatArray): FloatArray {
        val segment = model.segment
        val left = input.copyOfRange(0, segment)
        val right = input.copyOfRange(segment, 2 * segment)
        val mag = DemucsSpectrogram.spectrogram(left, right)
        val out = model.run(input, mag, vocals)
        val voice = out.wave
        DemucsSpectrogram.addInverse(out.spec, 0, voice, 0, segment)
        return voice
    }

    companion object {
        /** How much consecutive segments overlap. Demucs's default. */
        const val OVERLAP = 0.25f
        private const val BLOCK = 1 shl 16

        /** The song's mean and standard deviation (of its mono mix), as Demucs levels it. */
        fun level(song: PcmSource): Pair<Float, Float> {
            val l = FloatArray(BLOCK)
            val r = FloatArray(BLOCK)
            var sum = 0.0
            var sq = 0.0
            var start = 0
            while (start < song.length) {
                val n = minOf(BLOCK, song.length - start)
                song.read(start, n, l, r)
                for (i in 0 until n) {
                    val m = (l[i] + r[i]) / 2.0
                    sum += m
                    sq += m * m
                }
                start += n
            }
            val count = song.length.coerceAtLeast(1)
            val mean = sum / count
            // Sample variance, as torch.std.
            val variance = (sq - count * mean * mean) / maxOf(1, count - 1)
            val std = sqrt(variance.coerceAtLeast(0.0))
            return mean.toFloat() to (if (std > 1e-8) std.toFloat() else 1f)
        }

        /** Rises linearly to 1 at the middle and falls back, as Demucs's transition weight. */
        fun triangle(length: Int): FloatArray {
            val half = length / 2
            val peak = maxOf(half, length - half).toFloat()
            return FloatArray(length) { i -> (if (i < half) i + 1 else length - i) / peak }
        }

        private fun readLevelled(song: PcmSource, start: Int, length: Int, out: FloatArray, mean: Float, scale: Float) {
            val l = FloatArray(length)
            val r = FloatArray(length)
            song.read(start, length, l, r)
            for (i in 0 until length) {
                val inside = start + i in 0 until song.length
                // Silence past the ends stays silence after levelling, as Demucs pads the levelled song.
                out[i] = if (inside) (l[i] - mean) / scale else 0f
                out[length + i] = if (inside) (r[i] - mean) / scale else 0f
            }
        }

        private fun shift(x: FloatArray, by: Int) {
            System.arraycopy(x, by, x, 0, x.size - by)
            x.fill(0f, x.size - by, x.size)
        }
    }
}
