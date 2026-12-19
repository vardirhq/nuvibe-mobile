package dev.nuvibe.player.karaoke

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import dev.nuvibe.stems.PcmSource
import java.io.BufferedOutputStream
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

/** Decodes a song to stereo 32-bit floats in a file, so a long song never sits in memory whole. */
object AudioDecoder {
    private const val TIMEOUT_US = 10_000L

    /** Loudest sample kept: far above full scale, so only nonsense is cut. */
    private const val MAX_LEVEL = 4f

    /** More broken samples than this share and the file is reported as unreadable. */
    private const val MAX_BAD_SHARE = 0.001

    /** Turns stray NaN or infinity into silence, and counts them. */
    private class Cleaner {
        var bad = 0L
        var total = 0L

        fun clean(v: Float): Float {
            total++
            if (v.isFinite()) return v.coerceIn(-MAX_LEVEL, MAX_LEVEL)
            bad++
            return 0f
        }
    }

    /**
     * Decodes [uri] into [out]. [onProgress] gets 0..1; [checkCancelled] throws to stop.
     * Mono is copied to both sides; past two channels, the first two are kept.
     */
    fun decode(context: Context, uri: Uri, out: File, onProgress: (Float) -> Unit, checkCancelled: () -> Unit): FilePcmSource {
        val extractor = MediaExtractor()
        extractor.setDataSource(context, uri, null)
        try {
            val trackIndex = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: throw IOException("This file has no audio.")
            extractor.selectTrack(trackIndex)
            val format = extractor.getTrackFormat(trackIndex)
            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L
            val codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            try {
                // The decoder's own output format (16-bit on nearly every phone). Asking for float output
                // instead isn't honoured the same way everywhere, and a mismatch reads as broken samples.
                codec.configure(format, null, null, 0)
                codec.start()
                return BufferedOutputStream(out.outputStream(), 1 shl 18).use { sink ->
                    val cleaner = Cleaner()
                    run(extractor, codec, format, sink, cleaner, durationUs, onProgress, checkCancelled).also {
                        if (cleaner.bad > cleaner.total * MAX_BAD_SHARE) throw IOException("This phone couldn't decode the song cleanly.")
                    }
                }.let { (rate, frames) -> FilePcmSource(out, rate, frames) }
            } finally {
                runCatching { codec.stop() }
                codec.release()
            }
        } finally {
            extractor.release()
        }
    }

    /** Returns the sample rate and the frames written. */
    private fun run(
        extractor: MediaExtractor,
        codec: MediaCodec,
        input: MediaFormat,
        sink: BufferedOutputStream,
        cleaner: Cleaner,
        durationUs: Long,
        onProgress: (Float) -> Unit,
        checkCancelled: () -> Unit,
    ): Pair<Int, Int> {
        var rate = input.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var channels = input.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        var encoding = if (input.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
            input.getInteger(MediaFormat.KEY_PCM_ENCODING)
        } else {
            AudioFormat.ENCODING_PCM_16BIT
        }
        var frames = 0L
        var inputDone = false
        val info = MediaCodec.BufferInfo()
        val bytes = ByteBuffer.allocate(1 shl 16).order(ByteOrder.LITTLE_ENDIAN)
        while (true) {
            checkCancelled()
            if (!inputDone) {
                val i = codec.dequeueInputBuffer(TIMEOUT_US)
                if (i >= 0) {
                    val buf = codec.getInputBuffer(i)!!
                    val n = extractor.readSampleData(buf, 0)
                    if (n < 0) {
                        codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        codec.queueInputBuffer(i, 0, n, extractor.sampleTime, 0)
                        if (durationUs > 0) onProgress((extractor.sampleTime.toFloat() / durationUs).coerceIn(0f, 1f))
                        extractor.advance()
                    }
                }
            }
            val o = codec.dequeueOutputBuffer(info, TIMEOUT_US)
            if (o >= 0) {
                // Each buffer's own format: some decoders change it without saying so first.
                val f = codec.getOutputFormat(o)
                rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                encoding = if (f.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                    f.getInteger(MediaFormat.KEY_PCM_ENCODING)
                } else {
                    AudioFormat.ENCODING_PCM_16BIT
                }
                val buf = codec.getOutputBuffer(o)!!
                buf.position(info.offset).limit(info.offset + info.size)
                frames += write(buf.slice().order(ByteOrder.nativeOrder()), encoding, channels, sink, bytes, cleaner)
                codec.releaseOutputBuffer(o, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
        }
        if (frames == 0L) throw IOException("Couldn't decode this file.")
        if (frames > Int.MAX_VALUE) throw IOException("This file is too long.")
        return rate to frames.toInt()
    }

    /** Writes one output buffer as interleaved stereo floats; returns the frames written. */
    private fun write(buf: ByteBuffer, encoding: Int, channels: Int, sink: BufferedOutputStream, out: ByteBuffer, cleaner: Cleaner): Int {
        val bytesPerSample = when (encoding) {
            AudioFormat.ENCODING_PCM_FLOAT, AudioFormat.ENCODING_PCM_32BIT -> 4
            AudioFormat.ENCODING_PCM_24BIT_PACKED -> 3
            AudioFormat.ENCODING_PCM_8BIT -> 1
            else -> 2
        }
        val frames = buf.remaining() / (bytesPerSample * channels)
        fun sample(index: Int): Float = when (encoding) {
            AudioFormat.ENCODING_PCM_FLOAT -> buf.getFloat(index * 4)
            AudioFormat.ENCODING_PCM_32BIT -> buf.getInt(index * 4) / 2147483648f
            AudioFormat.ENCODING_PCM_24BIT_PACKED -> {
                val b = index * 3
                // Little-endian, sign carried by the top byte.
                ((buf.get(b).toInt() and 0xFF) or ((buf.get(b + 1).toInt() and 0xFF) shl 8) or (buf.get(b + 2).toInt() shl 16)) / 8388608f
            }
            AudioFormat.ENCODING_PCM_8BIT -> ((buf.get(index).toInt() and 0xFF) - 128) / 128f
            else -> buf.getShort(index * 2) / 32768f
        }
        for (f in 0 until frames) {
            val l = cleaner.clean(sample(f * channels))
            val r = if (channels > 1) cleaner.clean(sample(f * channels + 1)) else l
            if (out.remaining() < 8) {
                sink.write(out.array(), 0, out.position())
                out.clear()
            }
            out.putFloat(l).putFloat(r)
        }
        sink.write(out.array(), 0, out.position())
        out.clear()
        return frames
    }
}

/** Interleaved stereo floats in a file, read a stretch at a time. */
class FilePcmSource(private val file: File, override val sampleRate: Int, override val length: Int) : PcmSource, AutoCloseable {
    private val raf = RandomAccessFile(file, "r")
    private val channel: FileChannel = raf.channel
    private var buffer = ByteBuffer.allocateDirect(0)

    override fun read(start: Int, count: Int, left: FloatArray, right: FloatArray, at: Int) {
        val from = start.coerceIn(0, length)
        val to = (start + count).coerceIn(0, length)
        for (i in 0 until count) {
            val j = start + i
            if (j < from || j >= to) {
                left[at + i] = 0f
                right[at + i] = 0f
            }
        }
        if (to <= from) return
        val bytes = (to - from) * 8
        if (buffer.capacity() < bytes) buffer = ByteBuffer.allocateDirect(bytes).order(ByteOrder.LITTLE_ENDIAN)
        buffer.clear().limit(bytes)
        var pos = from * 8L
        while (buffer.hasRemaining()) {
            val n = channel.read(buffer, pos)
            if (n < 0) throw IOException("The decoded song ended early.")
            pos += n
        }
        buffer.flip()
        val floats = buffer.asFloatBuffer()
        val base = at + (from - start)
        for (i in 0 until to - from) {
            left[base + i] = floats.get()
            right[base + i] = floats.get()
        }
    }

    override fun close() {
        raf.close()
        file.delete()
    }
}
