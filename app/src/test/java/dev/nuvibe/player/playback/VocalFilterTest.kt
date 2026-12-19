package dev.nuvibe.player.playback

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

class VocalFilterTest {
    private val rate = 44_100

    @After
    fun off() {
        VocalFilter.enabled = false
    }

    private fun fade(i: Int) = minOf(1f, i / 2000f)

    /** A centred "voice" at 1 kHz in both channels, and a "guitar" at 440 Hz on the left only. */
    private fun sample(i: Int, channel: Int): Float =
        fade(i) * (0.4f * sin(2 * PI * 1000 * i / rate).toFloat() + if (channel == 0) 0.2f * sin(2 * PI * 440 * i / rate).toFloat() else 0f)

    private fun run(encoding: Int, on: Boolean): Float {
        VocalFilter.enabled = on
        val p = VocalFilter()
        p.configure(AudioProcessor.AudioFormat(rate, 2, encoding))
        p.flush()
        assertTrue(p.isActive)
        val float = encoding == C.ENCODING_PCM_FLOAT
        val frames = rate
        val input = ByteBuffer.allocateDirect(frames * 2 * if (float) 4 else 2).order(ByteOrder.nativeOrder())
        for (i in 0 until frames) repeat(2) { ch ->
            val v = sample(i, ch)
            if (float) input.putFloat(v) else input.putShort((v * 32767).toInt().toShort())
        }
        input.flip()
        p.queueInput(input)
        assertFalse(input.hasRemaining())
        val out = p.output.order(ByteOrder.nativeOrder())
        // The voice's level in the left channel over the last half second.
        val size = if (float) 4 else 2
        var re = 0.0
        var im = 0.0
        for (i in frames / 2 until frames) {
            val v = if (float) out.getFloat(i * 2 * size) else out.getShort(i * 2 * size) / 32768f
            re += v * cos(2 * PI * 1000 * i / rate)
            im += v * sin(2 * PI * 1000 * i / rate)
        }
        return (2 * sqrt(re * re + im * im) / (frames / 2)).toFloat()
    }

    @Test
    fun turnsACentredVoiceDownIn16Bit() {
        assertTrue(run(C.ENCODING_PCM_16BIT, on = true) < 0.01f)
        assertEquals(0.4f, run(C.ENCODING_PCM_16BIT, on = false), 0.01f)
    }

    @Test
    fun turnsACentredVoiceDownInFloat() {
        assertTrue(run(C.ENCODING_PCM_FLOAT, on = true) < 0.01f)
        assertEquals(0.4f, run(C.ENCODING_PCM_FLOAT, on = false), 0.01f)
    }

    @Test
    fun staysOutOfTheWayForMonoFiles() {
        val p = VocalFilter()
        p.configure(AudioProcessor.AudioFormat(rate, 1, C.ENCODING_PCM_16BIT))
        assertFalse(p.isActive)
    }
}
