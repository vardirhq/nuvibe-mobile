package dev.nuvibe.player.ui.player

import android.net.ConnectivityManager
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.nuvibe.player.data.model.Track
import dev.nuvibe.player.karaoke.KaraokeJob
import dev.nuvibe.player.karaoke.KaraokeState
import dev.nuvibe.player.karaoke.KaraokeText
import dev.nuvibe.player.karaoke.ModelStore
import dev.nuvibe.player.ui.components.EqualizerBars
import dev.nuvibe.player.ui.components.clickableNoRipple
import dev.nuvibe.player.ui.theme.NuvibeTheme
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/** Things to read while the vocals come out, one at a time. */
private val waitingNotes = listOf(
    "Warm up now: a quick filter has the vocal turned down, and the lyrics are right below.",
    "It switches to the vocal-free version by itself, right where you are.",
    "Each song is split once and kept, so next time it's instant.",
    "Everything happens on this phone. Your music never leaves it.",
    "Tip: open an album and tap Karaoke to get the whole thing ready.",
    "The model listens for the voice in every slice of the song, 7.8 seconds at a time.",
)

/**
 * The karaoke strip above the lyrics: what's happening to the vocals of the
 * song playing now, with progress, time left and something to read.
 */
@Composable
fun KaraokePanel(
    track: Track,
    karaoke: KaraokeState,
    playingInstrumental: Boolean,
    queueToPrepare: Int,
    onPrepareQueue: () -> Unit,
    onRetry: () -> Unit,
    onOpenQueue: () -> Unit,
    guideAvailable: Boolean,
    guideVocal: Float,
    onGuideVocal: (level: Float, save: Boolean) -> Unit,
    onRemakeWithGuide: () -> Unit,
) {
    val colors = NuvibeTheme.colors
    val job = karaoke.current?.takeIf { it.trackId == track.id }
    val failed = karaoke.failed[track.id]
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(colors.panel)
            .border(1.dp, colors.border, RoundedCornerShape(18.dp))
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        when {
            // First, so a version being remade (with its vocals) shows its progress while the old one plays.
            job != null -> Working(job)
            playingInstrumental -> Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Mic, null, tint = colors.accent, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(
                        if (guideAvailable && guideVocal > 0f) "Guide vocal on · sing along" else "Vocals off · your turn to sing",
                        color = colors.text,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                    EqualizerBars(playing = true, color = colors.accent)
                }
                if (guideAvailable) {
                    GuideSlider(guideVocal, onGuideVocal)
                } else if (!karaoke.isPending(track.id)) {
                    // Versions made before the guide vocal kept no vocals to mix back in.
                    Text(
                        "Add a guide vocal",
                        color = colors.accent,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(top = 8.dp).clickableNoRipple(onRemakeWithGuide),
                    )
                    Text(
                        "Makes this song's karaoke version again, keeping the vocals to mix back in quietly.",
                        color = colors.text3,
                        fontSize = 12.sp,
                    )
                }
            }
            failed != null -> Row(verticalAlignment = Alignment.CenterVertically) {
                Text(failed, color = colors.text2, fontSize = 13.sp, modifier = Modifier.weight(1f))
                TextButton(onRetry) { Text("Try again") }
            }
            karaoke.isPending(track.id) -> {
                val ahead = karaoke.current?.title
                Text("Up next for karaoke", color = colors.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    if (ahead != null) "Finishing “$ahead” first." else "Starting…",
                    color = colors.text2,
                    fontSize = 12.5.sp,
                )
            }
            else -> Text("Getting ready…", color = colors.text2, fontSize = 13.sp)
        }
        if (!playingInstrumental) {
            Text(
                if (failed != null) "A quick filter is turning the lead vocal down instead." else "Until then, a quick filter turns the lead vocal down.",
                color = colors.text3,
                fontSize = 12.sp,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
        val others = karaoke.queue.size + (if (karaoke.current != null && job == null) 1 else 0)
        if (queueToPrepare > 0 || others > 0 || karaoke.failed.isNotEmpty()) {
            Row(Modifier.padding(top = 8.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                if (queueToPrepare > 0) {
                    Text(
                        if (queueToPrepare == 1) "Get the next song ready too" else "Get the next $queueToPrepare ready too",
                        color = colors.accent,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clickableNoRipple(onPrepareQueue),
                    )
                }
                // The whole queue, to see what's waiting, take songs off or retry failed ones.
                Text(
                    buildString {
                        append("Queue")
                        if (others > 0) append(" · $others waiting")
                        if (karaoke.failed.isNotEmpty()) append(" · ${karaoke.failed.size} failed")
                    },
                    color = colors.text2,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clickableNoRipple(onOpenQueue),
                )
            }
        }
    }
}

/** How loud the singer comes back in under the instrumental: off at the left, as sung at the right. */
@Composable
private fun GuideSlider(level: Float, onChange: (level: Float, save: Boolean) -> Unit) {
    val colors = NuvibeTheme.colors
    Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Guide vocal", color = colors.text2, fontSize = 12.5.sp)
        Slider(
            value = level,
            onValueChange = { onChange(it, false) },
            onValueChangeFinished = { onChange(level, true) },
            colors = SliderDefaults.colors(
                thumbColor = colors.accent,
                activeTrackColor = colors.accent,
                inactiveTrackColor = colors.bar,
            ),
            modifier = Modifier.weight(1f).padding(horizontal = 10.dp),
        )
        Text(
            if (level == 0f) "Off" else "${(level * 100).roundToInt()}%",
            color = colors.text2,
            fontSize = 12.5.sp,
            modifier = Modifier.width(34.dp),
        )
    }
}

@Composable
private fun Working(job: KaraokeJob) {
    val colors = NuvibeTheme.colors
    val title = when (job.phase) {
        KaraokeJob.Phase.DOWNLOADING_MODEL -> "Fetching the vocals model"
        KaraokeJob.Phase.READING -> "Listening to the song"
        KaraokeJob.Phase.REMOVING_VOCALS -> "Removing the vocals"
        KaraokeJob.Phase.SAVING -> "Saving your karaoke version"
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.Mic, null, tint = colors.accent, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(title, color = colors.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        Text(KaraokeText.phase(job), color = colors.text2, fontSize = 12.sp)
    }
    val shown by animateFloatAsState(job.fraction, label = "karaokeProgress")
    Box(
        Modifier
            .padding(top = 10.dp)
            .fillMaxWidth()
            .height(6.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(colors.bar),
    ) {
        Box(Modifier.fillMaxWidth(shown).fillMaxHeight().clip(RoundedCornerShape(999.dp)).background(colors.accent))
    }
    var note by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(7_000)
            note = (note + 1) % waitingNotes.size
        }
    }
    AnimatedContent(note, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "karaokeNote") { i ->
        Text(waitingNotes[i], color = colors.text2, fontSize = 12.5.sp, modifier = Modifier.padding(top = 8.dp))
    }
}

/** Asked once, the first time karaoke is turned on, before the model is downloaded. */
@Composable
fun KaraokeIntroDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val metered = remember {
        context.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered ?: false
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.Mic, null) },
        title = { Text("Karaoke mode") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Nuvibe takes the vocals out of your songs, right on this phone. Your music is never uploaded.")
                Text("The first time, it downloads the vocals model (${ModelStore.APPROX_MB} MB). Each song takes a few minutes once, and is kept afterwards.")
                Text("Meanwhile a quick filter turns the lead vocal down, and the song switches to the clean version by itself when it's ready.")
                if (metered) {
                    Text(
                        "You're on mobile data: the ${ModelStore.APPROX_MB} MB download will count against it. Wi-Fi is better if you can wait.",
                        color = NuvibeTheme.colors.accent,
                    )
                }
            }
        },
        confirmButton = { TextButton(onConfirm) { Text("Turn on") } },
        dismissButton = { TextButton(onDismiss) { Text("Not now") } },
    )
}
