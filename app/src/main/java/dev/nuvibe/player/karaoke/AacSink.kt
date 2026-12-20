package dev.nuvibe.player.karaoke

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import dev.nuvibe.stems.Separator
import java.io.File
import java.nio.ByteOrder
import kotlin.math.roundToInt

/**
 * Encodes the instrumental to AAC in an .m4a file as it arrives: at 256 kbps
 * a four-minute song takes about 8 MB, a sixth of a WAV.
 */
class AacSink(private val file: File, private val sampleRate: Int, private val bitRate: Int = BIT_RATE) : Separator.Sink {
    private val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
    private val muxer = MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    private val info = MediaCodec.BufferInfo()
    private var track = -1
    private var framesIn = 0L
    private var finished = false
    private var released = false

    init {
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, 2).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, bitRate)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 1 shl 16)
        }
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
    }

    override fun write(left: FloatArray, right: FloatArray, count: Int) {
        var i = 0
        while (i < count) {
            val index = codec.dequeueInputBuffer(TIMEOUT_US)
            if (index < 0) {
                drain(false)
                continue
            }
            val buf = codec.getInputBuffer(index)!!.order(ByteOrder.LITTLE_ENDIAN)
            buf.clear()
            val frames = minOf(count - i, buf.remaining() / 4)
            for (k in 0 until frames) {
                buf.putShort(pcm16(left[i + k]))
                buf.putShort(pcm16(right[i + k]))
            }
            codec.queueInputBuffer(index, 0, frames * 4, presentationUs(), 0)
            framesIn += frames
            i += frames
            drain(false)
        }
    }

    /** Ends the stream and closes the file. */
    fun finish() {
        while (true) {
            val index = codec.dequeueInputBuffer(TIMEOUT_US)
            if (index >= 0) {
                codec.queueInputBuffer(index, 0, 0, presentationUs(), MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                break
            }
            drain(false)
        }
        drain(true)
        finished = true
        release()
    }

    /** Stops without finishing, e.g. when the split is cancelled; the caller deletes the file. */
    fun release() {
        // Safe to call twice: a finished sink is released again if its partner fails afterwards.
        if (released) return
        released = true
        runCatching { codec.stop() }
        codec.release()
        if (track >= 0 && finished) muxer.stop()
        runCatching { muxer.release() }
    }

    private fun presentationUs(): Long = framesIn * 1_000_000L / sampleRate

    private fun pcm16(x: Float): Short = (x * 32767f).roundToInt().coerceIn(-32768, 32767).toShort()

    private fun drain(untilEnd: Boolean) {
        while (true) {
            val index = codec.dequeueOutputBuffer(info, TIMEOUT_US)
            when {
                index == MediaCodec.INFO_TRY_AGAIN_LATER -> if (!untilEnd) return
                index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    track = muxer.addTrack(codec.outputFormat)
                    muxer.start()
                }
                index >= 0 -> {
                    val buf = codec.getOutputBuffer(index)!!
                    val config = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                    if (info.size > 0 && !config && track >= 0) muxer.writeSampleData(track, buf, info)
                    codec.releaseOutputBuffer(index, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
            }
        }
    }

    private companion object {
        const val BIT_RATE = 256_000
        const val TIMEOUT_US = 10_000L
    }
}
