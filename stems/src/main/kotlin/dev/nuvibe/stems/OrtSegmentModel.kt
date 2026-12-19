package dev.nuvibe.stems

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/**
 * A Demucs v4 network exported by Lacquer, run with ONNX Runtime on the
 * processor. Inputs `mix` `[1, 2, segment]` and `mag` `[1, 4, bins, frames]`;
 * outputs `spec` and `wave`.
 *
 * The inputs and outputs live in buffers allocated once, outside the Java
 * heap, that ONNX Runtime reads and writes in place: the outputs hold every
 * source (82 MB a segment), and copying them onto the heap each time, as
 * reading a result normally does, runs an Android app out of memory.
 */
class OrtSegmentModel(
    val path: String,
    override val segment: Int,
    override val sources: List<String>,
    private val threads: Int = Runtime.getRuntime().availableProcessors().coerceIn(1, 8),
) : SegmentModel {
    private val env = OrtEnvironment.getEnvironment()
    private val session: OrtSession
    private val bins = DemucsSpectrogram.BINS
    private val frames = DemucsSpectrogram.frames(segment)
    private val specSize = 4 * bins * frames
    private val waveSize = 2 * segment

    private val mixBuf = floats(waveSize)
    private val magBuf = floats(specSize)
    private val specBuf = floats(sources.size * specSize)
    private val waveBuf = floats(sources.size * waveSize)
    private val mixT: OnnxTensor
    private val magT: OnnxTensor
    private val specT: OnnxTensor
    private val waveT: OnnxTensor

    init {
        session = env.createSession(path, options(threads, OrtSession.SessionOptions.OptLevel.ALL_OPT))
        val n = sources.size.toLong()
        mixT = OnnxTensor.createTensor(env, mixBuf, longArrayOf(1, 2, segment.toLong()))
        magT = OnnxTensor.createTensor(env, magBuf, longArrayOf(1, 4, bins.toLong(), frames.toLong()))
        specT = OnnxTensor.createTensor(env, specBuf, longArrayOf(1, n, 4, bins.toLong(), frames.toLong()))
        waveT = OnnxTensor.createTensor(env, waveBuf, longArrayOf(1, n, 2, segment.toLong()))
    }

    /**
     * The same network with only basic graph rewrites, made the first time the fully optimised one gives
     * NaN or infinity on a phone's processor: some fused kernels misbehave on some ARM chips.
     */
    private var careful: OrtSession? = null

    override fun run(mix: FloatArray, mag: FloatArray, source: Int): SegmentModel.Output {
        mixBuf.clear()
        mixBuf.put(mix, 0, waveSize)
        magBuf.clear()
        magBuf.put(mag, 0, specSize)
        require(finite(mix, waveSize) && finite(mag, specSize)) { "The decoded song has invalid samples." }
        (careful ?: session).run(mapOf("mix" to mixT, "mag" to magT), mapOf("spec" to specT, "wave" to waveT)).close()
        var spec = slice(specBuf, source, specSize)
        var wave = slice(waveBuf, source, waveSize)
        if (careful == null && !(finite(spec) && finite(wave))) {
            careful = env.createSession(path, options(threads, OrtSession.SessionOptions.OptLevel.BASIC_OPT))
            careful!!.run(mapOf("mix" to mixT, "mag" to magT), mapOf("spec" to specT, "wave" to waveT)).close()
            spec = slice(specBuf, source, specSize)
            wave = slice(waveBuf, source, waveSize)
        }
        check(finite(spec) && finite(wave)) { "The model gave invalid numbers on this phone." }
        return SegmentModel.Output(spec, wave)
    }

    override fun close() {
        listOf(mixT, magT, specT, waveT).forEach { it.close() }
        session.close()
        careful?.close()
    }

    /** Source [index]'s part of an output laid out `[source][...]`, `size` values each. */
    private fun slice(buffer: FloatBuffer, index: Int, size: Int): FloatArray {
        buffer.clear()
        buffer.position(index * size)
        return FloatArray(size).also { buffer.get(it) }
    }

    private fun finite(values: FloatArray, size: Int = values.size): Boolean {
        for (i in 0 until size) if (!values[i].isFinite()) return false
        return true
    }

    private companion object {
        fun options(threads: Int, level: OrtSession.SessionOptions.OptLevel) = OrtSession.SessionOptions().apply {
            setOptimizationLevel(level)
            setIntraOpNumThreads(threads)
            // No arena and no cached memory plan: memory is handed back after each run. On a 7.8 s segment
            // this halves the peak (2.6 GB instead of 5.0 GB, measured on the JVM) at the same speed.
            setMemoryPatternOptimization(false)
            setCPUArenaAllocator(false)
        }

        fun floats(n: Int): FloatBuffer =
            ByteBuffer.allocateDirect(4 * n).order(ByteOrder.nativeOrder()).asFloatBuffer()
    }
}
