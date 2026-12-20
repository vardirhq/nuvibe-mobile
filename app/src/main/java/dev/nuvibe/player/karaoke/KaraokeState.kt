package dev.nuvibe.player.karaoke

/** What the karaoke queue is doing, for the UI and the notification. */
data class KaraokeState(
    /** Tracks with a vocal-free version saved on the device. */
    val ready: Set<Long> = emptySet(),
    /** Of those, the ones whose vocals were kept too, so a guide vocal can be mixed back in. */
    val withGuide: Set<Long> = emptySet(),
    /** Tracks waiting, in order, after [current]. */
    val queue: List<Long> = emptyList(),
    val current: KaraokeJob? = null,
    /** Tracks whose split failed, with why. */
    val failed: Map<Long, String> = emptyMap(),
    val modelDownloaded: Boolean = false,
    /** Space the saved versions take, in bytes. */
    val savedBytes: Long = 0L,
) {
    val busy: Boolean get() = current != null || queue.isNotEmpty()

    fun isPending(trackId: Long): Boolean = current?.trackId == trackId || trackId in queue
}

data class KaraokeJob(
    val trackId: Long,
    val title: String,
    val phase: Phase,
    /** Progress through the current phase, 0..1. */
    val fraction: Float = 0f,
    /** Time left on the split, once a segment has been timed. */
    val remainingMs: Long? = null,
) {
    enum class Phase { DOWNLOADING_MODEL, READING, REMOVING_VOCALS, SAVING }
}
