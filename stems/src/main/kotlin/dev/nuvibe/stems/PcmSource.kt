package dev.nuvibe.stems

/** Stereo audio that can be read anywhere, a stretch at a time. Reads past either end give silence. */
interface PcmSource {
    val sampleRate: Int
    /** Samples per channel. */
    val length: Int

    /** Reads `count` samples from `start` into `left` and `right` at `at`. */
    fun read(start: Int, count: Int, left: FloatArray, right: FloatArray, at: Int = 0)
}

/** A [PcmSource] held in memory. */
class ArraySource(
    private val left: FloatArray,
    private val right: FloatArray,
    override val sampleRate: Int,
) : PcmSource {
    override val length: Int get() = left.size

    override fun read(start: Int, count: Int, left: FloatArray, right: FloatArray, at: Int) {
        for (i in 0 until count) {
            val j = start + i
            val inside = j in 0 until length
            left[at + i] = if (inside) this.left[j] else 0f
            right[at + i] = if (inside) this.right[j] else 0f
        }
    }
}
