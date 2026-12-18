package dev.nuvibe.stems

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.nio.FloatBuffer

/**
 * A Demucs v4 network exported by Lacquer, run with ONNX Runtime on the
 * processor. Inputs `mix` `[1, 2, segment]` and `mag` `[1, 4, bins, frames]`;
 * outputs `spec` and `wave`.
 */
class OrtSegmentModel(
    val path: String,
    override val segment: Int,
    override val sources: List<String>,
    threads: Int = Runtime.getRuntime().availableProcessors().coerceIn(1, 8),
) : SegmentModel {
    private val env = OrtEnvironment.getEnvironment()
    private val session: OrtSession
    private val bins = DemucsSpectrogram.BINS
    private val frames = DemucsSpectrogram.frames(segment)

    init {
        val options = OrtSession.SessionOptions().apply {
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            setIntraOpNumThreads(threads)
            setMemoryPatternOptimization(true)
        }
        session = env.createSession(path, options)
    }

    override fun run(mix: FloatArray, mag: FloatArray, source: Int): SegmentModel.Output {
        val shapeMix = longArrayOf(1, 2, segment.toLong())
        val shapeMag = longArrayOf(1, 4, bins.toLong(), frames.toLong())
        OnnxTensor.createTensor(env, FloatBuffer.wrap(mix), shapeMix).use { mixT ->
            OnnxTensor.createTensor(env, FloatBuffer.wrap(mag), shapeMag).use { magT ->
                session.run(mapOf("mix" to mixT, "mag" to magT)).use { result ->
                    val specSize = 4 * bins * frames
                    val waveSize = 2 * segment
                    val spec = slice(result.get("spec").get() as OnnxTensor, source, specSize)
                    val wave = slice(result.get("wave").get() as OnnxTensor, source, waveSize)
                    check(finite(spec) && finite(wave)) { "The model gave invalid numbers." }
                    return SegmentModel.Output(spec, wave)
                }
            }
        }
    }

    override fun close() = session.close()

    /** Source [index]'s part of an output laid out `[source][...]`, `size` values each. */
    private fun slice(tensor: OnnxTensor, index: Int, size: Int): FloatArray {
        val buffer = tensor.floatBuffer
        check(buffer.remaining() == sources.size * size) { "The model gave an unexpected shape." }
        buffer.position(buffer.position() + index * size)
        return FloatArray(size).also { buffer.get(it) }
    }

    private fun finite(values: FloatArray): Boolean {
        var i = 0
        while (i < values.size) {
            if (!values[i].isFinite()) return false
            i += 7
        }
        return true
    }
}
