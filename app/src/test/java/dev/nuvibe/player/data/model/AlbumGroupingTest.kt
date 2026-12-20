package dev.nuvibe.player.data.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AlbumGroupingTest {

    private fun id(album: String, artist: String, folder: String = "/sdcard/Download/a", albumArtist: String = "") =
        AlbumGrouping.albumId(album, albumArtist, artist, folder)

    @Test
    fun sameAlbumInTwoFoldersIsOneAlbum() {
        assertEquals(
            id("City of Evil", "Avenged Sevenfold", "/sdcard/Download/a"),
            id("City Of  Evil ", "avenged sevenfold", "/sdcard/Download/b"),
        )
    }

    @Test
    fun featuredArtistsDoNotSplitAnAlbum() {
        assertEquals(id("Nightmare", "Avenged Sevenfold"), id("Nightmare", "Avenged Sevenfold feat. Someone"))
        assertEquals(id("Nightmare", "Avenged Sevenfold"), id("Nightmare", "Avenged Sevenfold (ft. Someone)"))
    }

    @Test
    fun albumArtistWinsOverTrackArtist() {
        assertEquals(
            id("Hits", "Artist A", albumArtist = "Various Artists"),
            id("Hits", "Artist B", albumArtist = "Various Artists"),
        )
    }

    @Test
    fun differentEditionsAndArtistsStayApart() {
        assertNotEquals(id("City of Evil", "Avenged Sevenfold"), id("City Of Evil (Clean Edit)", "Avenged Sevenfold"))
        assertNotEquals(id("Greatest Hits", "Queen"), id("Greatest Hits", "ABBA"))
    }

    @Test
    fun untaggedTracksGroupPerFolder() {
        val unknown = AlbumGrouping.UNKNOWN_ALBUM
        assertEquals(id(unknown, "X", "/sdcard/Download/a"), id(unknown, "X", "/sdcard/Download/a"))
        assertNotEquals(id(unknown, "X", "/sdcard/Download/a"), id(unknown, "X", "/sdcard/Download/b"))
    }

    @Test
    fun samsungTunesAreRecognised() {
        assertTrue(AlbumGrouping.isPhoneTune("Samsung", "/storage/emulated/0/Music"))
        assertTrue(AlbumGrouping.isPhoneTune("Unknown artist", "/storage/emulated/0/Music/Samsung"))
        assertFalse(AlbumGrouping.isPhoneTune("Avenged Sevenfold", "/storage/emulated/0/Music"))
    }
}
