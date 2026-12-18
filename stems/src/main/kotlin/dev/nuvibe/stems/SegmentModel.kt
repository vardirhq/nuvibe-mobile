package dev.nuvibe.stems

/**
 * One run of a Demucs v4 network over one segment, as exported by Lacquer's
 * `scripts/stems/export.py`: the segment's audio and its spectrogram in, each
 * source's spectrogram and time-branch audio out.
 */
interface SegmentModel : AutoCloseable {
    /** Samples per channel in one segment (343 980 at 44.1 kHz: 7.8 s). */
    val segment: Int
    /** The sources, in the order the network gives them (e.g. drums, bass, other, vocals). */
    val sources: List<String>

    /**
     * `mix` is `[channel][sample]` (2 × [segment]); `mag` is its spectrogram from [DemucsSpectrogram].
     * Returns one source's output (index [source] in [sources]): `spec`, `[channel × re/im][bin][frame]`,
     * and `wave`, `[channel][sample]`. Only that source is copied out, to keep memory down.
     */
    fun run(mix: FloatArray, mag: FloatArray, source: Int): Output

    class Output(val spec: FloatArray, val wave: FloatArray)
}
