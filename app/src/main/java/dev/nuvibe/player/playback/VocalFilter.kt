package dev.nuvibe.player.playback

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import dev.nuvibe.stems.CenterCancel
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * The quick karaoke filter in the player's audio path: it turns the lead vocal down while the AI
 * version is being made. [enabled] is set by [PlayerController]; the filter fades to it.
 */
@OptIn(UnstableApi::class)
class VocalFilter : BaseAudioProcessor() {
    private var filter: CenterCancel? = null
    private var encoding = C.ENCODING_INVALID
    private var samples = FloatArray(0)
    private var rate = 0

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val supported = inputAudioFormat.channelCount == 2 &&
            (inputAudioFormat.encoding == C.ENCODING_PCM_16BIT || inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT)
        if (!supported) {
            filter = null
            return AudioProcessor.AudioFormat.NOT_SET
        }
        if (filter == null || encoding != inputAudioFormat.encoding || rate != inputAudioFormat.sampleRate) {
            filter = CenterCancel(inputAudioFormat.sampleRate)
            rate = inputAudioFormat.sampleRate
        }
        encoding = inputAudioFormat.encoding
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val filter = filter ?: return
        val input = inputBuffer.order(ByteOrder.nativeOrder())
        val bytes = input.remaining()
        val float = encoding == C.ENCODING_PCM_FLOAT
        val count = bytes / if (float) 4 else 2
        if (samples.size < count) samples = FloatArray(count)
        val start = input.position()
        for (i in 0 until count) {
            samples[i] = if (float) input.getFloat(start + 4 * i) else input.getShort(start + 2 * i) / 32768f
        }
        input.position(start + bytes)
        filter.enabled = enabled
        filter.process(samples, count / 2)
        val out = replaceOutputBuffer(bytes).order(ByteOrder.nativeOrder())
        for (i in 0 until count) {
            if (float) {
                out.putFloat(samples[i])
            } else {
                out.putShort((samples[i] * 32768f).coerceIn(-32768f, 32767f).toInt().toShort())
            }
        }
        out.flip()
    }

    override fun onFlush() {
        filter?.reset()
    }

    override fun onReset() {
        filter = null
        rate = 0
        encoding = C.ENCODING_INVALID
    }

    companion object {
        /** Whether the filter should be on now: karaoke is on and the AI version isn't playing. */
        @Volatile
        var enabled = false
    }
}
