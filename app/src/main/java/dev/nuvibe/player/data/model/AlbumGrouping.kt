package dev.nuvibe.player.data.model

/**
 * Decides which album a track belongs to.
 *
 * Android's own ALBUM_ID splits one album in two when its songs sit in
 * different folders (common with downloads), so albums are grouped by their
 * name and artist instead, ignoring case, spacing and "feat." credits.
 */
object AlbumGrouping {

    const val UNKNOWN_ALBUM = "Unknown album"

    /**
     * A stable id for the album of a track. Tracks without an album tag are
     * kept together per folder and artist, never across the whole library.
     */
    fun albumId(album: String, albumArtist: String, artist: String, folder: String): Long {
        val who = normalizeArtist(albumArtist.ifBlank { artist })
        val key = if (album.isBlank() || album == UNKNOWN_ALBUM) {
            "folder:${folder.lowercase()}|$who"
        } else {
            "album:${normalize(album)}|$who"
        }
        return fnv1a64(key)
    }

    /**
     * Tunes the phone maker preloads (Samsung's "Over the Horizon" in its
     * yearly "Brand Music" versions), which Android files as music.
     */
    fun isPhoneTune(artist: String, folder: String): Boolean =
        artist.trim().equals("Samsung", ignoreCase = true) ||
            folder.trimEnd('/').endsWith("/Music/Samsung", ignoreCase = true)

    private val whitespace = Regex("\\s+")
    private val featuring = Regex("\\s*[(\\[]?\\s*\\b(feat\\.?|ft\\.?|featuring)\\s.*$", RegexOption.IGNORE_CASE)

    private fun normalize(s: String): String = s.trim().lowercase().replace(whitespace, " ")

    private fun normalizeArtist(s: String): String = normalize(s.replace(featuring, ""))

    /** 64-bit FNV-1a: stable across runs and devices, unlike String.hashCode collisions at 32 bits. */
    private fun fnv1a64(s: String): Long {
        var hash = -0x340d631b7bdddcdbL // 0xcbf29ce484222325
        for (b in s.toByteArray(Charsets.UTF_8)) {
            hash = hash xor (b.toLong() and 0xff)
            hash *= 0x100000001b3L
        }
        return hash
    }
}
