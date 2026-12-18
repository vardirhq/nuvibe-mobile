package dev.nuvibe.player.data.lyrics

/** One timed line of synced lyrics. An empty [text] is a gap (an instrumental break). */
data class LyricLine(val timeMs: Long, val text: String)

/** A track's lyrics: synced lines when there are any, else plain text. */
data class Lyrics(
    val synced: List<LyricLine> = emptyList(),
    val plain: String? = null,
    val instrumental: Boolean = false,
) {
    val isSynced: Boolean get() = synced.isNotEmpty()

    /** Index of the line being sung at [positionMs], or -1 before the first. */
    fun lineAt(positionMs: Long): Int {
        var lo = 0
        var hi = synced.size - 1
        var found = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (synced[mid].timeMs <= positionMs) {
                found = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return found
    }
}

/** What the lyrics view shows for a track. */
sealed interface LyricsState {
    data object Off : LyricsState
    data object Loading : LyricsState
    data object NotFound : LyricsState
    data class Failed(val message: String) : LyricsState
    data class Found(val lyrics: Lyrics) : LyricsState
}

/** Parses LRC: `[mm:ss.xx]` stamps (several per line allowed), `[offset:±ms]`, other tags ignored. */
object LrcParser {
    private val stamp = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?]""")
    private val offsetTag = Regex("""\[offset:\s*([+-]?\d+)\s*]""", RegexOption.IGNORE_CASE)

    fun parse(lrc: String): List<LyricLine> {
        // A positive offset shows lyrics sooner.
        val offset = offsetTag.find(lrc)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
        val lines = mutableListOf<LyricLine>()
        for (raw in lrc.lineSequence()) {
            var rest = raw.trim()
            val times = mutableListOf<Long>()
            while (true) {
                val m = stamp.matchAt(rest, 0) ?: break
                val (min, sec, frac) = m.destructured
                val fracMs = when (frac.length) {
                    0 -> 0L
                    1 -> frac.toLong() * 100
                    2 -> frac.toLong() * 10
                    else -> frac.toLong()
                }
                times += min.toLong() * 60_000 + sec.toLong() * 1_000 + fracMs
                rest = rest.substring(m.range.last + 1).trimStart()
            }
            for (t in times) lines += LyricLine((t - offset).coerceAtLeast(0), rest.trim())
        }
        return lines.sortedBy { it.timeMs }
    }
}
