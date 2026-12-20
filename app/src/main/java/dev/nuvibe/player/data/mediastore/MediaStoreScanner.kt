package dev.nuvibe.player.data.mediastore

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import dev.nuvibe.player.data.model.AlbumGrouping
import dev.nuvibe.player.data.model.Library
import dev.nuvibe.player.data.model.Track
import dev.nuvibe.player.data.model.buildLibrary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Reads the device's audio collection from [MediaStore]. This is the single
 * source of truth for songs, albums and artists — there is no mock data.
 */
class MediaStoreScanner(private val context: Context) {

    private val albumArtBase: Uri = Uri.parse("content://media/external/audio/albumart")
    private val indexer = MediaIndexer(context)

    /**
     * Reads the library. With [indexNewFiles], first has the system index audio
     * files it hasn't seen yet, in the music folders and in [knownFolders].
     */
    suspend fun scan(
        indexNewFiles: Boolean = false,
        knownFolders: Collection<String> = emptyList(),
    ): Library = withContext(Dispatchers.IO) {
        if (indexNewFiles) {
            try {
                indexer.indexNewFiles(knownFolders)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Indexing is best effort: still show what MediaStore already has.
            }
        }
        buildLibrary(queryTracks())
    }

    private fun queryTracks(): List<Track> {
        val collection = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        } else {
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        }

        // ALBUM_ARTIST and GENRE are only exposed as columns from API 30 onwards.
        val hasExtendedTags = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R
        val projection = buildList {
            add(MediaStore.Audio.Media._ID)
            add(MediaStore.Audio.Media.TITLE)
            add(MediaStore.Audio.Media.ARTIST)
            add(MediaStore.Audio.Media.ALBUM)
            add(MediaStore.Audio.Media.ALBUM_ID)
            add(MediaStore.Audio.Media.DURATION)
            add(MediaStore.Audio.Media.TRACK)
            add(MediaStore.Audio.Media.YEAR)
            add(MediaStore.Audio.Media.DATE_ADDED)
            add(MediaStore.Audio.Media.DATA)
            if (hasExtendedTags) {
                add(MediaStore.Audio.Media.ALBUM_ARTIST)
                add(MediaStore.Audio.Media.GENRE)
            }
        }.toTypedArray()

        val selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0 AND " +
            "${MediaStore.Audio.Media.DURATION} > 5000"
        val sortOrder = "${MediaStore.Audio.Media.TITLE} COLLATE NOCASE ASC"

        val out = ArrayList<Track>()
        context.contentResolver.query(collection, projection, selection, null, sortOrder)?.use { c ->
            val idCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
            val titleCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
            val artistCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
            val albumCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
            val albumIdCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID)
            val durCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
            val trackCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.TRACK)
            val yearCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.YEAR)
            val dateCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_ADDED)
            val dataCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DATA)
            val albumArtistCol = if (hasExtendedTags) c.getColumnIndex(MediaStore.Audio.Media.ALBUM_ARTIST) else -1
            val genreCol = if (hasExtendedTags) c.getColumnIndex(MediaStore.Audio.Media.GENRE) else -1

            while (c.moveToNext()) {
                val id = c.getLong(idCol)
                // MediaStore's own album id: still what its album-art URIs are keyed on.
                val mediaStoreAlbumId = c.getLong(albumIdCol)
                val artist = c.getString(artistCol).clean("Unknown artist")
                val folder = folderOf(c.getString(dataCol))
                if (AlbumGrouping.isPhoneTune(artist, folder)) continue
                val album = c.getString(albumCol).clean(AlbumGrouping.UNKNOWN_ALBUM)
                val albumArtist = if (albumArtistCol >= 0 && !c.isNull(albumArtistCol)) c.getString(albumArtistCol).orEmpty() else ""
                val rawTrack = if (c.isNull(trackCol)) 0 else c.getInt(trackCol)
                out += Track(
                    id = id,
                    title = c.getString(titleCol).clean("Unknown title"),
                    artist = artist,
                    album = album,
                    albumId = AlbumGrouping.albumId(album, albumArtist, artist, folder),
                    // ARTIST_ID isn't reliably queryable below API 30; derive a stable id from the name.
                    artistId = artist.lowercase().hashCode().toLong(),
                    durationMs = c.getLong(durCol),
                    // TRACK can encode disc*1000 + track; keep the low three digits.
                    trackNumber = if (rawTrack > 1000) rawTrack % 1000 else rawTrack,
                    year = if (c.isNull(yearCol)) 0 else c.getInt(yearCol),
                    uri = ContentUris.withAppendedId(collection, id),
                    albumArtUri = ContentUris.withAppendedId(albumArtBase, mediaStoreAlbumId),
                    dateAddedSec = c.getLong(dateCol),
                    folder = folder,
                    albumArtist = albumArtist,
                    genre = if (genreCol >= 0 && !c.isNull(genreCol)) c.getString(genreCol).orEmpty() else "",
                )
            }
        }
        return out
    }

    /** MediaStore uses "<unknown>" / blank for missing tags. */
    private fun String?.clean(fallback: String): String =
        if (this == null || isBlank() || this == "<unknown>") fallback else this

    /** Parent directory of a track's absolute path (DATA), or "" if unknown. */
    private fun folderOf(data: String?): String =
        data?.substringBeforeLast('/', "")?.takeIf { it.isNotBlank() } ?: ""
}
