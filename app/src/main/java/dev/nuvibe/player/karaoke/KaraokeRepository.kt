package dev.nuvibe.player.karaoke

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import dev.nuvibe.player.data.MusicRepository
import dev.nuvibe.player.data.model.Track
import dev.nuvibe.stems.OrtSegmentModel
import dev.nuvibe.stems.ResampledSource
import dev.nuvibe.stems.Separator
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Makes and keeps vocal-free versions of tracks. Tracks queue up and are
 * split one at a time on the phone (nothing is uploaded), whether or not
 * they're playing; each result is saved for good, so a track is split once.
 * [KaraokeService] keeps the app alive and shows progress while it works.
 */
class KaraokeRepository(
    private val context: Context,
    private val music: MusicRepository,
) {
    /** Anything unexpected in the queue is logged and dropped, never allowed to close the app. */
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, e ->
            Log.e("KaraokeRepository", "Karaoke queue failed", e)
        },
    )
    private val dir = File(context.filesDir, "karaoke").apply { mkdirs() }
    private val work = File(context.cacheDir, "karaoke-work").apply { mkdirs() }
    val models = ModelStore(context)

    private val _state = MutableStateFlow(KaraokeState())
    val state: StateFlow<KaraokeState> = _state.asStateFlow()

    private val _finished = MutableSharedFlow<Long>(extraBufferCapacity = 16)
    /** Each track id as its vocal-free version is saved. */
    val finished: SharedFlow<Long> = _finished.asSharedFlow()

    private val running = AtomicBoolean(false)
    private var currentJob: Job? = null
    /** The loaded network, kept between tracks of one run of the queue and closed when it empties. */
    private var net: OrtSegmentModel? = null

    init {
        work.listFiles()?.forEach { it.delete() }
        refreshSaved()
    }

    /** The saved vocal-free version of [track], if there is one. */
    fun instrumental(track: Track): File? = file(track).takeIf { it.exists() }

    /** The vocals kept alongside [track]'s version (made since the guide vocal), if any. */
    fun vocals(track: Track): File? = vocalsFile(track).takeIf { it.exists() && instrumental(track) != null }

    /** Makes [track]'s karaoke version again, now keeping its vocals for the guide vocal. */
    fun remakeWithGuide(track: Track) {
        delete(track)
        enqueue(listOf(track), first = true)
    }

    /**
     * Queues tracks to split. With [first], they go ahead of the queue (the
     * song playing now, then the next one); otherwise they join the end.
     */
    fun enqueue(tracks: List<Track>, first: Boolean = false) {
        val todo = tracks.filter { instrumental(it) == null }.map { it.id }
        if (todo.isEmpty()) return
        _state.update { s ->
            val current = s.current?.trackId
            val wanted = todo.filter { it != current }
            val rest = s.queue - wanted.toSet()
            s.copy(queue = if (first) wanted + rest else rest + wanted, failed = s.failed - todo.toSet())
        }
        start()
    }

    /** Stops splitting [trackId], or takes it out of the queue. */
    fun cancel(trackId: Long) {
        _state.update { it.copy(queue = it.queue - trackId) }
        if (_state.value.current?.trackId == trackId) currentJob?.cancel()
    }

    /** Stops every listed track that's queued or splitting. */
    fun cancel(trackIds: Collection<Long>) {
        val ids = trackIds.toSet()
        _state.update { it.copy(queue = it.queue - ids) }
        if (_state.value.current?.trackId in ids) currentJob?.cancel()
    }

    /** Forgets that [trackId] failed, without trying again. */
    fun dismissFailed(trackId: Long) = _state.update { it.copy(failed = it.failed - trackId) }

    /** Queues every track that failed to split again. */
    fun retryFailed() {
        val lib = music.library.value
        enqueue(_state.value.failed.keys.mapNotNull { lib.track(it) })
    }

    fun cancelAll() {
        _state.update { it.copy(queue = emptyList()) }
        currentJob?.cancel()
    }

    /** Deletes [track]'s saved version. */
    fun delete(track: Track) {
        file(track).delete()
        vocalsFile(track).delete()
        refreshSaved()
    }

    /** Deletes every saved version (not the model). */
    fun deleteAll() {
        dir.listFiles()?.forEach { it.delete() }
        refreshSaved()
    }

    fun deleteModel() {
        if (_state.value.busy) cancelAll()
        models.delete()
        refreshSaved()
    }

    private fun file(track: Track) = File(dir, "${track.id}-${track.durationMs}.m4a")
    private fun vocalsFile(track: Track) = File(dir, "${track.id}-${track.durationMs}$VOCALS_SUFFIX")

    private fun refreshSaved() {
        val files = dir.listFiles()?.filter { it.name.endsWith(".m4a") }.orEmpty()
        val (vocals, versions) = files.partition { it.name.endsWith(VOCALS_SUFFIX) }
        val ready = versions.mapNotNull { it.name.substringBefore('-').toLongOrNull() }.toSet()
        val withGuide = vocals.mapNotNull { it.name.substringBefore('-').toLongOrNull() }.filterTo(HashSet()) { it in ready }
        _state.update {
            it.copy(
                ready = ready,
                withGuide = withGuide,
                savedBytes = files.sumOf { f -> f.length() },
                modelDownloaded = models.downloaded() != null,
            )
        }
    }

    private fun start() {
        if (!running.compareAndSet(false, true)) return
        try {
            ContextCompat.startForegroundService(context, Intent(context, KaraokeService::class.java))
        } catch (e: Exception) {
            // Not allowed now (e.g. started from the background): work on anyway, without the notification.
            Log.w("KaraokeRepository", "Couldn't start the karaoke service", e)
        }
        scope.launch { runQueue() }
    }

    private suspend fun runQueue() {
        try {
            while (true) {
                val next = _state.value.queue.firstOrNull()
                if (next == null) {
                    idle()
                    // Hand over to the next start(), unless a track arrived meanwhile and no one else took it.
                    running.set(false)
                    if (_state.value.queue.isEmpty() || !running.compareAndSet(false, true)) break
                    continue
                }
                val track = music.library.value.track(next)
                if (track == null || instrumental(track) != null) {
                    _state.update { it.copy(queue = it.queue - next) }
                    continue
                }
                // Taken off the queue and shown as current at once, so the queue never looks idle in between.
                _state.update {
                    it.copy(queue = it.queue - next, current = KaraokeJob(track.id, track.title, KaraokeJob.Phase.READING))
                }
                val job = scope.launch { split(track) }
                currentJob = job
                job.join()
                currentJob = null
            }
        } catch (t: Throwable) {
            idle()
            running.set(false)
            throw t
        }
    }

    /** Frees the network and clears the current job, before another run of the queue can start. */
    private fun idle() {
        net?.close()
        net = null
        setJob(null)
    }

    private fun setJob(job: KaraokeJob?) = _state.update { it.copy(current = job) }

    private fun progress(phase: KaraokeJob.Phase, fraction: Float, remainingMs: Long? = null) =
        _state.update { s -> s.copy(current = s.current?.copy(phase = phase, fraction = fraction, remainingMs = remainingMs)) }

    /** Splits one track and saves its instrumental. */
    private suspend fun split(track: Track) {
        val decoded = File(work, "${track.id}.f32")
        val part = File(work, "${track.id}.m4a")
        val vocalsPart = File(work, "${track.id}$VOCALS_SUFFIX")
        try {
            val model = models.ensure { done, total ->
                progress(KaraokeJob.Phase.DOWNLOADING_MODEL, done.toFloat() / total)
            }
            refreshSaved()
            val ctx = kotlin.coroutines.coroutineContext
            progress(KaraokeJob.Phase.READING, 0f)
            val source = withContext(Dispatchers.IO) {
                AudioDecoder.decode(context, track.uri, decoded, { progress(KaraokeJob.Phase.READING, it) }) { ctx.ensureActive() }
            }
            source.use { pcm ->
                val network = net?.takeIf { it.path == model.file.path } ?: run {
                    net?.close()
                    // One core is left for playback and the screen.
                    val threads = (Runtime.getRuntime().availableProcessors() - 1).coerceIn(1, 6)
                    OrtSegmentModel(model.file.path, model.segment, model.sources, threads).also { net = it }
                }
                val song = if (pcm.sampleRate == ModelStore.SAMPLE_RATE) pcm else ResampledSource(pcm, ModelStore.SAMPLE_RATE)
                val separator = Separator(network)
                val sink = AacSink(part, ModelStore.SAMPLE_RATE)
                // The vocals go through the same encoder, so the two stay in step sample for sample.
                val vocalsSink = AacSink(vocalsPart, ModelStore.SAMPLE_RATE, VOCALS_BIT_RATE)
                var ok = false
                try {
                    progress(KaraokeJob.Phase.REMOVING_VOCALS, 0f)
                    val started = System.currentTimeMillis()
                    separator.instrumental(song, sink, vocalsSink) { done, total ->
                        ctx.ensureActive()
                        val perSegment = (System.currentTimeMillis() - started) / done
                        progress(KaraokeJob.Phase.REMOVING_VOCALS, done.toFloat() / total, perSegment * (total - done))
                    }
                    progress(KaraokeJob.Phase.SAVING, 1f)
                    sink.finish()
                    vocalsSink.finish()
                    ok = true
                } finally {
                    if (!ok) {
                        sink.release()
                        vocalsSink.release()
                    }
                }
            }
            // Vocals first: a version is only "ready" once its instrumental is in place.
            vocalsPart.renameTo(vocalsFile(track))
            if (!part.renameTo(file(track))) {
                vocalsFile(track).delete()
                error("Couldn't save the karaoke version.")
            }
            refreshSaved()
            _finished.tryEmit(track.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            val message = when (e) {
                is OutOfMemoryError -> "This phone ran out of memory removing the vocals."
                else -> e.message ?: "Couldn't remove the vocals."
            }
            _state.update { it.copy(failed = it.failed + (track.id to message)) }
        } finally {
            decoded.delete()
            part.delete()
            vocalsPart.delete()
        }
    }

    private companion object {
        const val VOCALS_SUFFIX = ".vocals.m4a"
        /** The vocals are only ever mixed in quietly, so they need less than the instrumental's 256 kbps. */
        const val VOCALS_BIT_RATE = 128_000
    }
}
