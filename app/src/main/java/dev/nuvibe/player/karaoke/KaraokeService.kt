package dev.nuvibe.player.karaoke

import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import dev.nuvibe.player.MainActivity
import dev.nuvibe.player.NuvibeApplication
import dev.nuvibe.player.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.launch

/**
 * Keeps the app running while [KaraokeRepository] removes vocals, with a
 * progress notification and a Stop button, and stops when the queue is empty.
 */
class KaraokeService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val container by lazy { (application as NuvibeApplication).container }
    private val repository by lazy { container.karaokeRepository }

    /** Songs finished while this service ran, for the "ready" note when the queue empties. */
    private var finishedCount = 0
    private var lastFinishedTitle: String? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Karaoke", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Progress while Nuvibe removes vocals"
            },
        )
        if (!goForeground()) return
        scope.launch {
            repository.finished.collect { id ->
                finishedCount++
                lastFinishedTitle = container.musicRepository.library.value.track(id)?.title
            }
        }
        scope.launch {
            @OptIn(kotlinx.coroutines.FlowPreview::class)
            repository.state.sample(1_000).collectLatest { state ->
                if (!state.busy) {
                    ServiceCompat.stopForeground(this@KaraokeService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                    notifyReady(manager)
                    stopSelf()
                } else if (NotificationManagerCompat.from(this@KaraokeService).areNotificationsEnabled()) {
                    manager.notify(NOTIFICATION, build(state))
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Every startForegroundService() must be answered with startForeground().
        goForeground()
        if (intent?.action == ACTION_STOP) repository.cancelAll()
        return START_NOT_STICKY
    }

    /**
     * Shows the progress notification as a foreground service. If the system refuses (its rules on
     * foreground services differ between versions and makers), the split carries on without it rather
     * than taking the app down: while music plays, the playback service keeps the app alive anyway.
     */
    private fun goForeground(): Boolean {
        val type = when {
            Build.VERSION.SDK_INT >= 35 -> ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
            Build.VERSION.SDK_INT >= 29 -> ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            else -> 0
        }
        return try {
            ServiceCompat.startForeground(this, NOTIFICATION, build(repository.state.value), type)
            true
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't show karaoke progress as a foreground service", e)
            stopSelf()
            false
        }
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        // The system's daily limit for this kind of work: stop cleanly; what's queued can be started again.
        repository.cancelAll()
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    /**
     * Says the queue is done, if songs were made and the app isn't on screen
     * (there, a toast says it as each one finishes).
     */
    private fun notifyReady(manager: NotificationManager) {
        val count = finishedCount
        finishedCount = 0
        if (count == 0 || appOnScreen()) return
        if (!NotificationManagerCompat.from(this).areNotificationsEnabled()) return
        val text = if (count == 1) lastFinishedTitle?.let { "“$it” is ready to sing." } ?: "1 song is ready to sing."
        else "$count songs are ready to sing."
        val open = PendingIntent.getActivity(
            this, 2, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        manager.notify(
            READY_NOTIFICATION,
            NotificationCompat.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_karaoke)
                .setContentTitle("Karaoke ready")
                .setContentText(text)
                .setContentIntent(open)
                .setAutoCancel(true)
                .build(),
        )
    }

    private fun appOnScreen(): Boolean {
        val info = ActivityManager.RunningAppProcessInfo()
        ActivityManager.getMyMemoryState(info)
        return info.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    }

    private fun build(state: KaraokeState): Notification {
        val job = state.current
        val waiting = state.queue.size
        val title = job?.let { "Removing vocals · ${it.title}" } ?: "Getting karaoke ready"
        val text = buildString {
            if (job != null) append(KaraokeText.phase(job))
            if (waiting > 0) {
                if (isNotEmpty()) append(" · ")
                append("$waiting more queued")
            }
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, KaraokeService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_karaoke)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setProgress(100, ((job?.fraction ?: 0f) * 100).toInt(), job == null)
            .addAction(0, "Stop", stop)
            .build()
    }

    companion object {
        private const val TAG = "KaraokeService"
        private const val CHANNEL = "karaoke"
        private const val NOTIFICATION = 4242
        private const val READY_NOTIFICATION = 4243
        private const val ACTION_STOP = "dev.nuvibe.player.karaoke.STOP"
    }
}

/** Plain words for what the queue is doing. */
object KaraokeText {
    fun phase(job: KaraokeJob): String {
        val pct = "${(job.fraction * 100).toInt()}%"
        return when (job.phase) {
            KaraokeJob.Phase.DOWNLOADING_MODEL -> "Downloading the vocals model (${ModelStore.APPROX_MB} MB, once) · $pct"
            KaraokeJob.Phase.READING -> "Reading the song · $pct"
            KaraokeJob.Phase.REMOVING_VOCALS -> "$pct" + (job.remainingMs?.let { " · ${remaining(it)}" } ?: "")
            KaraokeJob.Phase.SAVING -> "Saving"
        }
    }

    fun remaining(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(1)
        return when {
            s < 60 -> "under a minute left"
            s < 120 -> "about 1 min left"
            else -> "about ${(s + 30) / 60} min left"
        }
    }
}
