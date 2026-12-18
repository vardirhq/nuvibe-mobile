package dev.nuvibe.player.data.lyrics

import android.content.Context
import dev.nuvibe.player.BuildConfig
import dev.nuvibe.player.data.model.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.math.abs

/**
 * Finds lyrics on LRCLIB (lrclib.net), a free, open lyrics database that
 * needs no key. Only the track's title, artist, album and length are sent.
 * Answers, including "not found", are kept on the device, so a track is
 * looked up once.
 */
class LyricsRepository(context: Context) {
    private val dir = File(context.filesDir, "lyrics").apply { mkdirs() }

    /** The track's lyrics, from the device when looked up before, else from LRCLIB. Null when there are none. */
    suspend fun lyricsFor(track: Track): Lyrics? = withContext(Dispatchers.IO) {
        val cached = File(dir, "${track.id}.json")
        val record = if (cached.exists()) {
            JSONObject(cached.readText())
        } else {
            val found = lookUp(track) ?: JSONObject().put("notFound", true)
            cached.writeText(found.toString())
            found
        }
        if (record.optBoolean("notFound")) null else toLyrics(record)
    }

    /** Forgets every looked-up answer, so tracks are looked up again. */
    fun clear() {
        dir.listFiles()?.forEach { it.delete() }
    }

    private fun toLyrics(o: JSONObject): Lyrics? {
        val synced = o.optStringOrNull("syncedLyrics")?.let(LrcParser::parse).orEmpty()
        val plain = o.optStringOrNull("plainLyrics")
        val instrumental = o.optBoolean("instrumental")
        if (synced.isEmpty() && plain.isNullOrBlank() && !instrumental) return null
        return Lyrics(synced, plain, instrumental)
    }

    /** Exact match first (title, artist, album, length); then a search, keeping the closest length. */
    private fun lookUp(track: Track): JSONObject? {
        val seconds = (track.durationMs / 1000).toString()
        val exact = get(
            "/api/get",
            "track_name" to track.title,
            "artist_name" to track.artist,
            "album_name" to track.album,
            "duration" to seconds,
        )
        if (exact != null) return JSONObject(exact)
        val search = get("/api/search", "track_name" to track.title, "artist_name" to track.artist) ?: return null
        val results = JSONArray(search)
        var best: JSONObject? = null
        var bestScore = Double.MAX_VALUE
        for (i in 0 until results.length()) {
            val r = results.getJSONObject(i)
            val off = abs(r.optDouble("duration", 0.0) * 1000 - track.durationMs) / 1000
            if (off > MAX_LENGTH_DIFF_S) continue
            // Prefer synced lyrics, then the closest length.
            val score = off + if (r.optStringOrNull("syncedLyrics") == null) 100 else 0
            if (score < bestScore) {
                best = r
                bestScore = score
            }
        }
        return best
    }

    /** The body of a GET, or null on 404. Throws on other failures, so they aren't kept as "not found". */
    private fun get(path: String, vararg query: Pair<String, String>): String? {
        val q = query.filter { it.second.isNotBlank() }
            .joinToString("&") { (k, v) -> "$k=${URLEncoder.encode(v, "UTF-8")}" }
        val conn = URL("$BASE$path?$q").openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 10_000
            conn.readTimeout = 15_000
            conn.setRequestProperty("User-Agent", USER_AGENT)
            return when (val code = conn.responseCode) {
                200 -> conn.inputStream.bufferedReader().use { it.readText() }
                404 -> null
                else -> throw IOException("LRCLIB answered $code")
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun JSONObject.optStringOrNull(key: String): String? =
        if (isNull(key)) null else optString(key).takeIf { it.isNotBlank() }

    private companion object {
        const val BASE = "https://lrclib.net"
        const val MAX_LENGTH_DIFF_S = 4.0
        val USER_AGENT = "Nuvibe ${BuildConfig.VERSION_NAME} (https://github.com/vardirhq/nuvibe-mobile)"
    }
}
