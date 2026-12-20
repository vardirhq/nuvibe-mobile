package dev.nuvibe.player.playback

import android.net.Uri
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import dev.nuvibe.player.data.model.Track

object MediaItemKeys {
    const val ALBUM_ID = "nuvibe.albumId"
    const val DURATION_MS = "nuvibe.durationMs"
    /** Set on an item that plays the track's vocal-free version. */
    const val INSTRUMENTAL = "nuvibe.instrumental"
    /** The URI such an item plays, to tell an old version from a remade one. */
    const val INSTRUMENTAL_URI = "nuvibe.instrumentalUri"
    /** Set when that version carries its vocals, so the guide vocal can be turned up. */
    const val GUIDE = "nuvibe.guide"
}

/** True when this item plays a track's vocal-free version rather than the file itself. */
val MediaItem.isInstrumental: Boolean
    get() = mediaMetadata.extras?.getBoolean(MediaItemKeys.INSTRUMENTAL) == true

/** The karaoke version's URI this item plays, if it plays one. */
val MediaItem.instrumentalUri: String?
    get() = mediaMetadata.extras?.getString(MediaItemKeys.INSTRUMENTAL_URI)

/** True when this item plays a karaoke version with its vocals, for the guide vocal. */
val MediaItem.hasGuide: Boolean
    get() = mediaMetadata.extras?.getBoolean(MediaItemKeys.GUIDE) == true

/**
 * Build a fully-populated [MediaItem] (uri + metadata) for a library [Track].
 * With [instrumental], the item plays that file (the track's karaoke version) under the same id and metadata.
 */
fun Track.toMediaItem(instrumental: Uri? = null): MediaItem {
    val extras = Bundle().apply {
        putLong(MediaItemKeys.ALBUM_ID, albumId)
        putLong(MediaItemKeys.DURATION_MS, durationMs)
        if (instrumental != null) {
            putBoolean(MediaItemKeys.INSTRUMENTAL, true)
            putString(MediaItemKeys.INSTRUMENTAL_URI, instrumental.toString())
            if (instrumental.scheme == Stems.SCHEME) putBoolean(MediaItemKeys.GUIDE, true)
        }
    }
    val metadata = MediaMetadata.Builder()
        .setTitle(title)
        .setArtist(artist)
        .setAlbumTitle(album)
        .setAlbumArtist(artist)
        .setTrackNumber(trackNumber.takeIf { it > 0 })
        .setReleaseYear(year.takeIf { it > 0 })
        .setArtworkUri(albumArtUri)
        .setIsBrowsable(false)
        .setIsPlayable(true)
        .setExtras(extras)
        .build()

    return MediaItem.Builder()
        .setMediaId(mediaId)
        .setUri(instrumental ?: uri)
        .setMediaMetadata(metadata)
        .build()
}
