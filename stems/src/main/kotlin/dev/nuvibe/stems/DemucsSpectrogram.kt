package dev.nuvibe.stems

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sqrt

/**
 * The spectrogram going into the stems model (Demucs v4) and the inverse of
 * what comes out, framed exactly as Demucs frames them. A port of Lacquer's
 * `engine/src/stems.rs`: a 4096-point FFT every 1024 samples, normalised, the
 * Nyquist bin dropped, with Demucs's mirrored padding. A segment's
 * spectrogram is laid out as `[left re, left im, right re, right im][bin][frame]`.
 */
object DemucsSpectrogram {
    const val NFFT = 4096
    const val HOP = NFFT / 4
    const val BINS = NFFT / 2
    private const val PAD = HOP / 2 * 3

    private val window = FloatArray(NFFT) { (0.5 - 0.5 * cos(2 * PI * it / NFFT)).toFloat() }

    fun frames(len: Int): Int = (len + HOP - 1) / HOP

    /** Index `i` mirrored into `0 until n`, excluding the edge sample, as `F.pad(mode="reflect")`. */
    private fun mirror(i: Int, n: Int): Int {
        var j = if (i < 0) -i else i
        if (j >= n) j = 2 * (n - 1) - j
        return j.coerceIn(0, n - 1)
    }

    private fun reflect(x: FloatArray, n: Int, left: Int, right: Int): FloatArray =
        FloatArray(left + n + right) { x[mirror(it - left, n)] }

    /** The model's spectrogram input for one stereo segment; `left` and `right` hold `len` samples each. */
    fun spectrogram(left: FloatArray, right: FloatArray, len: Int = left.size): FloatArray {
        val le = frames(len)
        val plane = BINS * le
        val out = FloatArray(4 * plane)
        val fft = Fft(NFFT)
        channel(left, len, out, 0, fft)
        channel(right, len, out, 2 * plane, fft)
        return out
    }

    private fun channel(x: FloatArray, n: Int, out: FloatArray, at: Int, fft: Fft) {
        val le = frames(n)
        val padded = reflect(x, n, PAD, PAD + le * HOP - n)
        // torch.stft(center=True) mirrors another half FFT on each side.
        val centred = reflect(padded, padded.size, NFFT / 2, NFFT / 2)
        val scale = 1f / sqrt(NFFT.toFloat())
        val plane = BINS * le
        val re = FloatArray(NFFT)
        val im = FloatArray(NFFT)
        for (t in 0 until le) {
            // Demucs keeps frames 2 .. 2 + le of the le + 4 torch computes.
            val start = (t + 2) * HOP
            for (i in 0 until NFFT) {
                re[i] = centred[start + i] * window[i]
                im[i] = 0f
            }
            fft.forward(re, im)
            for (k in 0 until BINS) {
                out[at + k * le + t] = re[k] * scale
                out[at + plane + k * le + t] = im[k] * scale
            }
        }
    }

    /**
     * Adds the audio of one source's spectrogram (laid out as [spectrogram], starting at `specAt`) to `out`:
     * `len` samples of the left channel at `outAt`, then the right.
     */
    fun addInverse(spec: FloatArray, specAt: Int, out: FloatArray, outAt: Int, len: Int) {
        val plane = BINS * frames(len)
        val fft = Fft(NFFT)
        addChannel(spec, specAt, specAt + plane, out, outAt, len, fft)
        addChannel(spec, specAt + 2 * plane, specAt + 3 * plane, out, outAt + len, len, fft)
    }

    private fun addChannel(spec: FloatArray, reAt: Int, imAt: Int, out: FloatArray, outAt: Int, len: Int, fft: Fft) {
        val le = frames(len)
        // Demucs adds two empty frames on each side and inverts le + 4 frames; frame f starts at f * HOP - NFFT / 2.
        val total = (le + 3) * HOP + NFFT
        val sum = FloatArray(total)
        val energy = FloatArray(total)
        val scale = sqrt(NFFT.toFloat()) / NFFT
        val re = FloatArray(NFFT)
        val im = FloatArray(NFFT)
        for (f in 0 until le + 4) {
            val start = f * HOP
            for (n in 0 until NFFT) energy[start + n] += window[n] * window[n]
            val t = f - 2
            if (t < 0 || t >= le) continue
            re.fill(0f)
            im.fill(0f)
            for (k in 0 until BINS) {
                re[k] = spec[reAt + k * le + t]
                im[k] = spec[imAt + k * le + t]
                if (k > 0) {
                    re[NFFT - k] = re[k]
                    im[NFFT - k] = -im[k]
                }
            }
            fft.inverse(re, im)
            for (n in 0 until NFFT) sum[start + n] += re[n] * scale * window[n]
        }
        // Skip torch's half-FFT centring, then Demucs's own padding.
        val first = NFFT / 2 + PAD
        for (i in 0 until len) {
            val j = first + i
            if (energy[j] > 1e-11f) out[outAt + i] += sum[j] / energy[j]
        }
    }
}
