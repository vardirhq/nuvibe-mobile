package dev.nuvibe.player.playback

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import dev.nuvibe.player.data.MusicRepository
import dev.nuvibe.player.data.settings.SettingsRepository
import dev.nuvibe.player.karaoke.KaraokeRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Immutable snapshot of everything the UI needs to render playback. */
data class PlayerUiState(
    val hasCurrent: Boolean = false,
    val currentTrackId: Long? = null,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 1L,
    val bufferedMs: Long = 0L,
    val shuffle: Boolean = false,
    val repeatMode: Int = Player.REPEAT_MODE_OFF,
    val queueTrackIds: List<Long> = emptyList(),
    /** Karaoke mode: tracks play without their vocals once they've been split. */
    val karaokeMode: Boolean = false,
    /** The current item is playing its vocal-free version. */
    val playingInstrumental: Boolean = false,
    /** That version carries its vocals, so the guide vocal can be turned up. */
    val guideAvailable: Boolean = false,
    /** How loud the guide vocal plays, 0 (off) to 1 (as sung). */
    val guideVocal: Float = 0f,
) {
    val progress: Float get() = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
}

/**
 * App-scoped bridge to the [PlaybackService]. Connects a [MediaController],
 * mirrors its state into a [StateFlow], and exposes intent-style actions.
 */
class PlayerController(
    private val context: Context,
    private val musicRepository: MusicRepository,
    private val settingsRepository: SettingsRepository,
    private val karaoke: KaraokeRepository,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var controller: MediaController? = null

    private val _state = MutableStateFlow(PlayerUiState())
    val state: StateFlow<PlayerUiState> = _state.asStateFlow()

    private var lastPersistedTrackId: Long? = null
    private var lastKaraokeTrackId: Long? = null

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            syncState()
        }
    }

    fun initialize() {
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        future.addListener({
            controller = future.get().also { it.addListener(listener) }
            syncState()
            startPositionLoop()
        }, ContextCompat.getMainExecutor(context))
        // A split that finishes while its track is playing takes over at once.
        scope.launch { karaoke.finished.collect { applyKaraoke(force = true) } }
        // Karaoke mode stays on across restarts, as the person left it.
        scope.launch {
            val level = settingsRepository.guideVocal.first()
            GuideMixer.level = level
            _state.value = _state.value.copy(guideVocal = level)
        }
        // Set without applying: the next state sync does that, and won't start a split until playback does.
        scope.launch {
            if (settingsRepository.karaokeMode.first()) {
                _state.value = _state.value.copy(karaokeMode = true)
                lastKaraokeTrackId = null
                updateVocalFilter(controller?.currentMediaItem)
            }
        }
    }

    fun release() {
        controller?.removeListener(listener)
        controller?.release()
        controller = null
    }

    // ---- actions ----------------------------------------------------------

    /** Play [trackIds] as a fresh queue, starting on [startId]. */
    fun play(trackIds: List<Long>, startId: Long? = trackIds.firstOrNull()) {
        val c = controller ?: return
        if (trackIds.isEmpty() || startId == null) return
        val lib = musicRepository.library.value
        val items = trackIds.mapNotNull { lib.track(it)?.toMediaItem() }
        if (items.isEmpty()) return
        val startIndex = trackIds.indexOf(startId).coerceIn(0, items.lastIndex)
        c.setMediaItems(items, startIndex, 0L)
        c.prepare()
        c.play()
    }

    /** Load a queue paused at [positionMs] — used to restore "Continue listening". */
    fun preparePaused(trackIds: List<Long>, startId: Long, positionMs: Long) {
        val c = controller ?: return
        if (c.mediaItemCount > 0) return
        val items = resolve(trackIds)
        if (items.isEmpty()) return
        val startIndex = trackIds.indexOf(startId).coerceIn(0, items.lastIndex)
        c.setMediaItems(items, startIndex, positionMs.coerceAtLeast(0L))
        c.prepare() // playWhenReady stays false, so it stays paused
    }

    fun togglePlayPause() {
        val c = controller ?: return
        if (c.isPlaying) {
            c.pause()
        } else {
            if (c.playbackState == Player.STATE_IDLE || c.playbackState == Player.STATE_ENDED) c.prepare()
            c.play()
        }
    }

    fun next() { controller?.seekToNext() }

    fun previous() { controller?.seekToPrevious() }

    fun seekTo(positionMs: Long) { controller?.seekTo(positionMs) }

    /** Jump directly to a queue entry (used by the Queue list & lyrics). */
    fun seekToQueueIndex(index: Int) {
        val c = controller ?: return
        if (index in 0 until c.mediaItemCount) {
            c.seekToDefaultPosition(index)
            c.play()
        }
    }

    fun toggleShuffle() {
        val c = controller ?: return
        c.shuffleModeEnabled = !c.shuffleModeEnabled
    }

    fun cycleRepeat() {
        val c = controller ?: return
        c.repeatMode = when (c.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
    }

    /** Insert tracks right after the current item. */
    fun playNext(trackIds: List<Long>) {
        val c = controller ?: return
        val items = resolve(trackIds)
        if (items.isEmpty()) return
        val at = (c.currentMediaItemIndex + 1).coerceIn(0, c.mediaItemCount)
        if (c.mediaItemCount == 0) play(trackIds) else c.addMediaItems(at, items)
    }

    fun addToQueue(trackIds: List<Long>) {
        val c = controller ?: return
        val items = resolve(trackIds)
        if (items.isEmpty()) return
        if (c.mediaItemCount == 0) play(trackIds) else c.addMediaItems(items)
    }

    fun removeFromQueue(index: Int) {
        val c = controller ?: return
        if (index in 0 until c.mediaItemCount) c.removeMediaItem(index)
    }

    private fun resolve(trackIds: List<Long>): List<MediaItem> {
        val lib = musicRepository.library.value
        return trackIds.mapNotNull { lib.track(it)?.toMediaItem() }
    }

    // ---- karaoke ----------------------------------------------------------

    /**
     * Turns karaoke mode on or off. On, the current track plays its vocal-free
     * version if it has one; if not, it keeps playing as it is while it's split
     * (and the next track after it), and switches over when ready.
     */
    fun setKaraokeMode(on: Boolean) {
        if (_state.value.karaokeMode == on) return
        _state.value = _state.value.copy(karaokeMode = on)
        scope.launch { settingsRepository.setKaraokeMode(on) }
        applyKaraoke(force = true)
        updateVocalFilter(controller?.currentMediaItem)
    }

    /**
     * Sets how loud the guide vocal plays under a karaoke version: heard at once.
     * [save] keeps it for next time (when the slider is let go, not on every move).
     */
    fun setGuideVocal(level: Float, save: Boolean) {
        val clamped = level.coerceIn(0f, 1f)
        GuideMixer.level = clamped
        _state.value = _state.value.copy(guideVocal = clamped)
        if (save) scope.launch { settingsRepository.setGuideVocal(clamped) }
    }

    /** The quick filter turns the vocal down in karaoke mode until the AI version takes over. */
    private fun updateVocalFilter(playing: MediaItem?) {
        VocalFilter.enabled = _state.value.karaokeMode && playing != null && !playing.isInstrumental
    }

    /** Puts the current item in step with karaoke mode. [force]: even if the track hasn't changed. */
    private fun applyKaraoke(force: Boolean = false) {
        val c = controller ?: return
        val item = c.currentMediaItem ?: return
        val index = c.currentMediaItemIndex
        val id = item.mediaId.toLongOrNull() ?: return
        if (!force && id == lastKaraokeTrackId) return
        val lib = musicRepository.library.value
        val track = lib.track(id) ?: return
        val file = if (_state.value.karaokeMode) karaoke.instrumental(track) else null
        // With its vocals kept, the version plays through Stems so the guide vocal can be mixed in.
        val wanted = file?.let { inst -> karaoke.vocals(track)?.let { Stems.uri(inst, it) } ?: Uri.fromFile(inst) }
        // A song only restored at launch isn't split until it plays, unless karaoke was just turned on.
        if (!force && _state.value.karaokeMode && file == null && !c.playWhenReady) return
        lastKaraokeTrackId = id
        if (_state.value.karaokeMode) {
            when {
                // Also when the version was remade (now with its vocals) while it played.
                wanted != null && item.instrumentalUri != wanted.toString() -> swap(c, index, track.toMediaItem(wanted))
                file == null -> {
                    val next = (index + 1).takeIf { it < c.mediaItemCount }
                        ?.let { lib.track(c.getMediaItemAt(it).mediaId.toLongOrNull() ?: -1) }
                    karaoke.enqueue(listOfNotNull(track, next), first = true)
                }
            }
        } else if (item.isInstrumental) {
            swap(c, index, track.toMediaItem())
        }
    }

    /** Replaces the item at [index] and carries on from the same moment. */
    private fun swap(c: MediaController, index: Int, item: MediaItem) {
        val position = c.currentPosition
        updateVocalFilter(item)
        c.replaceMediaItem(index, item)
        c.seekTo(index, position)
    }

    // ---- state mirroring --------------------------------------------------

    private fun syncState() {
        val c = controller ?: return
        val current = c.currentMediaItem
        val trackId = current?.mediaId?.toLongOrNull()
        val fallbackDuration = current?.mediaMetadata?.extras?.getLong(MediaItemKeys.DURATION_MS) ?: 1L
        val duration = if (c.duration > 0) c.duration else fallbackDuration
        val queue = (0 until c.mediaItemCount).mapNotNull { c.getMediaItemAt(it).mediaId.toLongOrNull() }

        _state.value = _state.value.copy(
            hasCurrent = current != null,
            currentTrackId = trackId,
            isPlaying = c.isPlaying,
            durationMs = duration,
            bufferedMs = c.bufferedPosition,
            positionMs = c.currentPosition.coerceAtLeast(0L),
            shuffle = c.shuffleModeEnabled,
            repeatMode = c.repeatMode,
            queueTrackIds = queue,
            playingInstrumental = current?.isInstrumental == true,
            guideAvailable = current?.hasGuide == true,
        )
        persist(trackId)
        applyKaraoke()
        updateVocalFilter(c.currentMediaItem)
    }

    private fun startPositionLoop() {
        scope.launch {
            while (true) {
                val c = controller
                if (c != null && c.isPlaying) {
                    _state.value = _state.value.copy(
                        positionMs = c.currentPosition.coerceAtLeast(0L),
                        bufferedMs = c.bufferedPosition,
                    )
                    if ((c.currentPosition / 1000) % 5 == 0L) persist(_state.value.currentTrackId)
                }
                delay(500)
            }
        }
    }

    private fun persist(trackId: Long?) {
        trackId ?: return
        val position = controller?.currentPosition ?: 0L
        scope.launch {
            settingsRepository.saveNowPlaying(trackId, position)
            if (trackId != lastPersistedTrackId) {
                lastPersistedTrackId = trackId
                musicRepository.library.value.track(trackId)?.let {
                    settingsRepository.pushRecentAlbum(it.albumId)
                }
            }
        }
    }
}
