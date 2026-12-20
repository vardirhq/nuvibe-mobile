package dev.nuvibe.player.playback

import android.content.Context
import android.media.AudioFormat as AndroidAudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.TransferListener
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/**
 * The guide vocal: a karaoke version plays its instrumental and its vocals
 * together, with the vocals turned down to [GuideMixer.level].
 *
 * Two files can't be played in step by the player, so [StemsDataSource]
 * decodes both from wherever playback starts and hands the player one
 * four-channel WAV stream (instrumental left/right, vocals left/right).
 * [GuideMixer] mixes that back down to stereo as it plays, so moving the
 * slider is heard at once and the two never drift apart.
 */
object Stems {
    const val SCHEME = "nuvibe-stems"
    const val SAMPLE_RATE = 44_100
    internal const val HEADER_BYTES = 44
    /** Four 16-bit channels. */
    internal const val FRAME_BYTES = 8

    /** The item URI that plays [instrumental] with [vocals] mixed in. */
    fun uri(instrumental: File, vocals: File): Uri = Uri.Builder()
        .scheme(SCHEME)
        .authority("local")
        // The extension helps the player pick the WAV reader first.
        .path("/stems.wav")
        .appendQueryParameter("inst", instrumental.path)
        .appendQueryParameter("voc", vocals.path)
        .build()
}

/** Turns a 4-channel stems stream into stereo: instrumental plus [level] × vocals. Inactive for anything else. */
@OptIn(UnstableApi::class)
class GuideMixer : BaseAudioProcessor() {
    private var gain = level

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.channelCount != 4 || inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        return AudioProcessor.AudioFormat(inputAudioFormat.sampleRate, 2, C.ENCODING_PCM_16BIT)
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val input = inputBuffer.order(ByteOrder.nativeOrder())
        val frames = input.remaining() / Stems.FRAME_BYTES
        val out = replaceOutputBuffer(frames * 4).order(ByteOrder.nativeOrder())
        val target = level
        for (i in 0 until frames) {
            // Glide to the slider's level over about 20 ms, so moving it never clicks.
            gain += (target - gain) * SMOOTHING
            val il = input.short.toFloat()
            val ir = input.short.toFloat()
            val vl = input.short.toFloat()
            val vr = input.short.toFloat()
            out.putShort(clip(il + gain * vl))
            out.putShort(clip(ir + gain * vr))
        }
        // Anything short of a whole frame (never expected) is dropped rather than misaligned.
        input.position(input.limit())
        out.flip()
    }

    private fun clip(x: Float): Short = x.roundToInt().coerceIn(-32768, 32767).toShort()

    companion object {
        private const val SMOOTHING = 0.0011f

        /** How loud the vocals play under the instrumental, 0 (off) to 1 (as sung). Set by [PlayerController]. */
        @Volatile
        var level = 0f
    }
}

/** Routes [Stems] URIs to [StemsDataSource] and everything else to the usual data source. */
@OptIn(UnstableApi::class)
class NuvibeDataSourceFactory(context: Context) : DataSource.Factory {
    private val fallback = DefaultDataSource.Factory(context)

    override fun createDataSource(): DataSource = Router(fallback.createDataSource())

    private class Router(private val fallback: DataSource) : DataSource {
        private var active: DataSource? = null
        private val listeners = mutableListOf<TransferListener>()

        override fun addTransferListener(transferListener: TransferListener) {
            fallback.addTransferListener(transferListener)
            listeners += transferListener
        }

        override fun open(dataSpec: DataSpec): Long {
            val source = if (dataSpec.uri.scheme == Stems.SCHEME) {
                StemsDataSource().also { s -> listeners.forEach(s::addTransferListener) }
            } else {
                fallback
            }
            active = source
            return source.open(dataSpec)
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
            active?.read(buffer, offset, length) ?: throw IOException("Read before open")

        override fun getUri(): Uri? = active?.uri

        override fun getResponseHeaders(): Map<String, List<String>> = active?.responseHeaders ?: emptyMap()

        override fun close() {
            try {
                active?.close()
            } finally {
                active = null
            }
        }
    }
}

/** Serves an instrumental and its vocals, decoded in step, as one 4-channel 16-bit WAV. */
@OptIn(UnstableApi::class)
class StemsDataSource : BaseDataSource(/* isNetwork = */ false) {
    private var uri: Uri? = null
    private var instrumental: StemDecoder? = null
    private var vocals: StemDecoder? = null
    private var header = ByteArray(0)
    private var headerPos = 0
    private var bytesRemaining = 0L
    private var opened = false

    private val instBuf = ShortArray(CHUNK_FRAMES * 2)
    private val vocBuf = ShortArray(CHUNK_FRAMES * 2)
    private val chunk = ByteArray(CHUNK_FRAMES * Stems.FRAME_BYTES)
    private var chunkPos = 0
    private var chunkEnd = 0
    /** Bytes of the first frame to leave out, when playback starts mid-frame (it doesn't, in practice). */
    private var skipInFrame = 0

    override fun open(dataSpec: DataSpec): Long {
        transferInitializing(dataSpec)
        uri = dataSpec.uri
        val instPath = dataSpec.uri.getQueryParameter("inst") ?: throw IOException("No instrumental in ${dataSpec.uri}")
        val vocPath = dataSpec.uri.getQueryParameter("voc") ?: throw IOException("No vocals in ${dataSpec.uri}")
        val frames = minOf(frameCount(instPath), frameCount(vocPath))
        val total = Stems.HEADER_BYTES + frames * Stems.FRAME_BYTES
        val position = dataSpec.position
        if (position > total) throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)

        header = wavHeader(frames)
        headerPos = minOf(position, Stems.HEADER_BYTES.toLong()).toInt()
        val dataOffset = (position - Stems.HEADER_BYTES).coerceAtLeast(0)
        val startFrame = dataOffset / Stems.FRAME_BYTES
        skipInFrame = (dataOffset % Stems.FRAME_BYTES).toInt()
        instrumental = StemDecoder(instPath, startFrame)
        vocals = StemDecoder(vocPath, startFrame)
        chunkPos = 0
        chunkEnd = 0

        bytesRemaining = if (dataSpec.length != C.LENGTH_UNSET.toLong()) dataSpec.length else total - position
        opened = true
        transferStarted(dataSpec)
        return bytesRemaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (bytesRemaining == 0L) return C.RESULT_END_OF_INPUT
        val want = minOf(length.toLong(), bytesRemaining).toInt()
        val n = if (headerPos < header.size) {
            val n = minOf(want, header.size - headerPos)
            System.arraycopy(header, headerPos, buffer, offset, n)
            headerPos += n
            n
        } else {
            if (chunkPos == chunkEnd) fill()
            val n = minOf(want, chunkEnd - chunkPos)
            System.arraycopy(chunk, chunkPos, buffer, offset, n)
            chunkPos += n
            n
        }
        bytesRemaining -= n
        bytesTransferred(n)
        return n
    }

    /** Decodes the next stretch of both stems and interleaves them; silence past either's end. */
    private fun fill() {
        val gotInst = instrumental!!.read(instBuf, CHUNK_FRAMES)
        val gotVoc = vocals!!.read(vocBuf, CHUNK_FRAMES)
        if (gotInst < CHUNK_FRAMES) instBuf.fill(0, gotInst * 2)
        if (gotVoc < CHUNK_FRAMES) vocBuf.fill(0, gotVoc * 2)
        var b = 0
        for (i in 0 until CHUNK_FRAMES) {
            b = putShort(chunk, b, instBuf[2 * i])
            b = putShort(chunk, b, instBuf[2 * i + 1])
            b = putShort(chunk, b, vocBuf[2 * i])
            b = putShort(chunk, b, vocBuf[2 * i + 1])
        }
        chunkPos = skipInFrame
        chunkEnd = b
        skipInFrame = 0
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        uri = null
        runCatching { instrumental?.close() }
        runCatching { vocals?.close() }
        instrumental = null
        vocals = null
        if (opened) {
            opened = false
            transferEnded()
        }
    }

    private companion object {
        /** About 93 ms of audio per decode step. */
        const val CHUNK_FRAMES = 4096

        fun putShort(to: ByteArray, at: Int, v: Short): Int {
            to[at] = (v.toInt() and 0xff).toByte()
            to[at + 1] = (v.toInt() shr 8 and 0xff).toByte()
            return at + 2
        }

        fun frameCount(path: String): Long {
            val extractor = MediaExtractor()
            try {
                extractor.setDataSource(path)
                val format = (0 until extractor.trackCount).map(extractor::getTrackFormat)
                    .firstOrNull { it.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
                    ?: throw IOException("No audio in $path")
                return format.getLong(MediaFormat.KEY_DURATION) * Stems.SAMPLE_RATE / 1_000_000L
            } finally {
                extractor.release()
            }
        }

        fun wavHeader(frames: Long): ByteArray {
            val data = (frames * Stems.FRAME_BYTES).toInt()
            return ByteBuffer.allocate(Stems.HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN).apply {
                put("RIFF".toByteArray(Charsets.US_ASCII))
                putInt(36 + data)
                put("WAVE".toByteArray(Charsets.US_ASCII))
                put("fmt ".toByteArray(Charsets.US_ASCII))
                putInt(16)
                putShort(1) // PCM
                putShort(4) // channels
                putInt(Stems.SAMPLE_RATE)
                putInt(Stems.SAMPLE_RATE * Stems.FRAME_BYTES)
                putShort(Stems.FRAME_BYTES.toShort())
                putShort(16)
                put("data".toByteArray(Charsets.US_ASCII))
                putInt(data)
            }.array()
        }
    }
}

/**
 * Decodes one stem file to stereo 16-bit frames from [startFrame] on. Frames
 * are placed by their timestamps, so two stems encoded the same way and
 * started at the same frame come out sample-aligned.
 */
internal class StemDecoder(path: String, startFrame: Long) : Closeable {
    private val extractor = MediaExtractor()
    private val codec: MediaCodec
    private val info = MediaCodec.BufferInfo()
    private var inputDone = false
    private var outputDone = false
    private var channels = 2
    private var float = false
    private var skipUntil = startFrame
    private var pending = ShortArray(0)
    private var pendingStart = 0
    private var pendingEnd = 0

    init {
        extractor.setDataSource(path)
        val track = (0 until extractor.trackCount).firstOrNull {
            extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
        } ?: run {
            extractor.release()
            throw IOException("No audio in $path")
        }
        extractor.selectTrack(track)
        val format = extractor.getTrackFormat(track)
        channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
        codec.configure(format, null, null, 0)
        codec.start()
        if (startFrame > 0) {
            extractor.seekTo(startFrame * 1_000_000L / Stems.SAMPLE_RATE, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        }
    }

    /** Fills [out] with up to [frames] stereo frames (left, right); fewer only at the end of the file. */
    fun read(out: ShortArray, frames: Int): Int {
        var got = 0
        while (got < frames) {
            if (pendingStart < pendingEnd) {
                val n = minOf((pendingEnd - pendingStart) / 2, frames - got)
                System.arraycopy(pending, pendingStart, out, got * 2, n * 2)
                pendingStart += n * 2
                got += n
                continue
            }
            if (outputDone) break
            pump()
        }
        return got
    }

    private fun pump() {
        if (!inputDone) {
            val index = codec.dequeueInputBuffer(TIMEOUT_US)
            if (index >= 0) {
                val size = extractor.readSampleData(codec.getInputBuffer(index)!!, 0)
                if (size < 0) {
                    codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    inputDone = true
                } else {
                    codec.queueInputBuffer(index, 0, size, extractor.sampleTime, 0)
                    extractor.advance()
                }
            }
        }
        val index = codec.dequeueOutputBuffer(info, TIMEOUT_US)
        when {
            index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                val format = codec.outputFormat
                channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                float = format.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                    format.getInteger(MediaFormat.KEY_PCM_ENCODING) == AndroidAudioFormat.ENCODING_PCM_FLOAT
            }
            index >= 0 -> {
                if (info.size > 0) take(codec.getOutputBuffer(index)!!)
                codec.releaseOutputBuffer(index, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
            }
        }
    }

    /** Keeps the decoded frames at or after [skipUntil], as stereo. */
    private fun take(buf: ByteBuffer) {
        buf.order(ByteOrder.nativeOrder())
        val bytesPerSample = if (float) 4 else 2
        val frames = info.size / (bytesPerSample * channels)
        val first = (info.presentationTimeUs * Stems.SAMPLE_RATE + 500_000L) / 1_000_000L
        val skip = (skipUntil - first).coerceIn(0, frames.toLong()).toInt()
        if (pending.size < frames * 2) pending = ShortArray(frames * 2)
        pendingStart = 0
        pendingEnd = 0
        for (k in skip until frames) {
            val base = info.offset + k * channels * bytesPerSample
            val l = sample(buf, base)
            val r = if (channels > 1) sample(buf, base + bytesPerSample) else l
            pending[pendingEnd++] = l
            pending[pendingEnd++] = r
        }
    }

    private fun sample(buf: ByteBuffer, at: Int): Short = if (float) {
        (buf.getFloat(at) * 32767f).roundToInt().coerceIn(-32768, 32767).toShort()
    } else {
        buf.getShort(at)
    }

    override fun close() {
        runCatching { codec.stop() }
        codec.release()
        extractor.release()
    }

    private companion object {
        const val TIMEOUT_US = 10_000L
    }
}
