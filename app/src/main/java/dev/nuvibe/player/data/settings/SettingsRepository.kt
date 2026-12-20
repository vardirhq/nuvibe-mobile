package dev.nuvibe.player.data.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "nuvibe_settings")

/** Persists user preferences and lightweight playback history via DataStore. */
class SettingsRepository(private val context: Context) {

    private object Keys {
        val THEME = stringPreferencesKey("theme_mode")
        val ACCENT = stringPreferencesKey("accent")
        val SKIP_SILENCE = booleanPreferencesKey("skip_silence")
        val PAUSE_DISCONNECT = booleanPreferencesKey("pause_on_disconnect")
        val AUDIO_FOCUS = booleanPreferencesKey("handle_audio_focus")
        val LAST_TRACK = longPreferencesKey("last_track_id")
        val LAST_POSITION = longPreferencesKey("last_position_ms")
        val RECENT_ALBUMS = stringPreferencesKey("recent_album_ids")
        val HIDDEN_FOLDERS = stringSetPreferencesKey("hidden_folders")
        val HIDDEN_TRACKS = stringSetPreferencesKey("hidden_track_ids")
        val LYRICS_ONLINE = booleanPreferencesKey("lyrics_online")
        val KARAOKE_MODE = booleanPreferencesKey("karaoke_mode")
        val GUIDE_VOCAL = floatPreferencesKey("guide_vocal")
    }

    val settings: Flow<AppSettings> = context.dataStore.data.map { p ->
        AppSettings(
            themeMode = p[Keys.THEME]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() } ?: ThemeMode.DARK,
            accent = p[Keys.ACCENT]?.let { runCatching { AccentColor.valueOf(it) }.getOrNull() } ?: AccentColor.PURPLE,
            skipSilence = p[Keys.SKIP_SILENCE] ?: false,
            pauseOnDisconnect = p[Keys.PAUSE_DISCONNECT] ?: true,
            handleAudioFocus = p[Keys.AUDIO_FOCUS] ?: true,
            lyricsOnline = p[Keys.LYRICS_ONLINE] ?: true,
        )
    }

    val lastTrackId: Flow<Long?> = context.dataStore.data.map { it[Keys.LAST_TRACK] }
    val lastPositionMs: Flow<Long> = context.dataStore.data.map { it[Keys.LAST_POSITION] ?: 0L }
    val recentAlbumIds: Flow<List<Long>> = context.dataStore.data.map { p ->
        p[Keys.RECENT_ALBUMS]?.split(',')?.mapNotNull { it.toLongOrNull() } ?: emptyList()
    }

    /** Folders the user has switched off; their tracks are hidden from the library. */
    val hiddenFolders: Flow<Set<String>> = context.dataStore.data.map { it[Keys.HIDDEN_FOLDERS] ?: emptySet() }

    /** Individual tracks the user has hidden from the UI. */
    val hiddenTrackIds: Flow<Set<Long>> = context.dataStore.data.map { p ->
        p[Keys.HIDDEN_TRACKS]?.mapNotNull { it.toLongOrNull() }?.toSet() ?: emptySet()
    }

    suspend fun setTheme(mode: ThemeMode) = context.dataStore.edit { it[Keys.THEME] = mode.name }
    suspend fun setAccent(accent: AccentColor) = context.dataStore.edit { it[Keys.ACCENT] = accent.name }
    suspend fun setSkipSilence(value: Boolean) = context.dataStore.edit { it[Keys.SKIP_SILENCE] = value }
    suspend fun setPauseOnDisconnect(value: Boolean) = context.dataStore.edit { it[Keys.PAUSE_DISCONNECT] = value }
    suspend fun setHandleAudioFocus(value: Boolean) = context.dataStore.edit { it[Keys.AUDIO_FOCUS] = value }
    suspend fun setLyricsOnline(value: Boolean) = context.dataStore.edit { it[Keys.LYRICS_ONLINE] = value }

    /** Whether karaoke mode was on when the app last ran. */
    val karaokeMode: Flow<Boolean> = context.dataStore.data.map { it[Keys.KARAOKE_MODE] ?: false }
    suspend fun setKaraokeMode(value: Boolean) = context.dataStore.edit { it[Keys.KARAOKE_MODE] = value }

    /** How loud the guide vocal plays under karaoke versions, 0 to 1. Off until set. */
    val guideVocal: Flow<Float> = context.dataStore.data.map { it[Keys.GUIDE_VOCAL] ?: 0f }
    suspend fun setGuideVocal(value: Float) = context.dataStore.edit { it[Keys.GUIDE_VOCAL] = value }

    suspend fun setFolderHidden(path: String, hidden: Boolean) = context.dataStore.edit { p ->
        val current = p[Keys.HIDDEN_FOLDERS] ?: emptySet()
        p[Keys.HIDDEN_FOLDERS] = if (hidden) current + path else current - path
    }

    suspend fun setTrackHidden(trackId: Long, hidden: Boolean) = context.dataStore.edit { p ->
        val current = p[Keys.HIDDEN_TRACKS] ?: emptySet()
        val key = trackId.toString()
        p[Keys.HIDDEN_TRACKS] = if (hidden) current + key else current - key
    }

    suspend fun saveNowPlaying(trackId: Long, positionMs: Long) = context.dataStore.edit {
        it[Keys.LAST_TRACK] = trackId
        it[Keys.LAST_POSITION] = positionMs
    }

    /** Push an album to the front of the recently-played list (capped, de-duplicated). */
    suspend fun pushRecentAlbum(albumId: Long) = context.dataStore.edit { p ->
        val current = p[Keys.RECENT_ALBUMS]?.split(',')?.mapNotNull { it.toLongOrNull() } ?: emptyList()
        val updated = (listOf(albumId) + current.filter { it != albumId }).take(12)
        p[Keys.RECENT_ALBUMS] = updated.joinToString(",")
    }
}
