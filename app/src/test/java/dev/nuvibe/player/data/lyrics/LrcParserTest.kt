package dev.nuvibe.player.data.lyrics

import org.junit.Assert.assertEquals
import org.junit.Test

class LrcParserTest {
    @Test
    fun readsStampsOfEveryPrecision() {
        val lines = LrcParser.parse("[00:01.5]one\n[00:02.25]two\n[01:03.125]three\n[00:04]four")
        assertEquals(listOf(1500L, 2250L, 4000L, 63125L), lines.map { it.timeMs })
        assertEquals("four", lines[2].text)
    }

    @Test
    fun repeatsALineWithSeveralStampsAndSortsThem() {
        val lines = LrcParser.parse("[00:10.00][00:30.00]chorus\n[00:20.00]verse")
        assertEquals(listOf("chorus" to 10_000L, "verse" to 20_000L, "chorus" to 30_000L), lines.map { it.text to it.timeMs })
    }

    @Test
    fun appliesTheOffsetAndSkipsTags() {
        val lines = LrcParser.parse("[ar:Someone]\n[offset:+500]\n[00:01.00]hi\n[00:03.00]")
        assertEquals(listOf(500L, 2500L), lines.map { it.timeMs })
        assertEquals("", lines[1].text)
    }

    @Test
    fun findsTheLineBeingSung() {
        val lyrics = Lyrics(LrcParser.parse("[00:01.00]a\n[00:02.00]b\n[00:03.00]c"))
        assertEquals(-1, lyrics.lineAt(500))
        assertEquals(0, lyrics.lineAt(1000))
        assertEquals(1, lyrics.lineAt(2999))
        assertEquals(2, lyrics.lineAt(60_000))
    }
}
