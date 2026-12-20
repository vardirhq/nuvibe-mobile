package dev.nuvibe.player.ui.player

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.nuvibe.player.data.model.Track
import dev.nuvibe.player.karaoke.KaraokeState
import dev.nuvibe.player.karaoke.KaraokeText
import dev.nuvibe.player.ui.components.AlbumArt
import dev.nuvibe.player.ui.components.clickableNoRipple
import dev.nuvibe.player.ui.theme.NuvibeTheme

/**
 * Everything the karaoke queue is doing: the song being split, the songs
 * waiting (each can be taken off), and the ones that failed (try again or let go).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KaraokeQueueSheet(
    karaoke: KaraokeState,
    trackOf: (Long) -> Track?,
    onCancel: (Long) -> Unit,
    onStopAll: () -> Unit,
    onRetry: (Long) -> Unit,
    onRetryAll: () -> Unit,
    onDismissFailed: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = NuvibeTheme.colors
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.bg1,
    ) {
        LazyColumn(
            Modifier.fillMaxWidth().heightIn(max = 560.dp),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 28.dp),
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 8.dp)) {
                    Text("Karaoke queue", color = colors.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    if (karaoke.busy) TextButton(onStopAll) { Text("Stop all") }
                }
            }
            if (!karaoke.busy && karaoke.failed.isEmpty()) {
                item {
                    Text(
                        "Nothing waiting. Turn karaoke on while a song plays, or tap Karaoke on an album to get songs ready.",
                        color = colors.text2,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(vertical = 12.dp),
                    )
                }
            }
            karaoke.current?.let { job ->
                item {
                    Section("Removing vocals")
                    QueueRow(trackOf(job.trackId), job.title, KaraokeText.phase(job), Icons.Rounded.Close, "Stop") { onCancel(job.trackId) }
                    val shown by animateFloatAsState(job.fraction, label = "queueProgress")
                    Box(
                        Modifier
                            .padding(bottom = 8.dp)
                            .fillMaxWidth()
                            .height(4.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(colors.bar),
                    ) {
                        Box(Modifier.fillMaxWidth(shown).fillMaxHeight().clip(RoundedCornerShape(999.dp)).background(colors.accent))
                    }
                }
            }
            if (karaoke.queue.isNotEmpty()) {
                item { Section("Waiting · ${karaoke.queue.size}") }
                items(karaoke.queue, key = { "q$it" }) { id ->
                    val track = trackOf(id)
                    QueueRow(track, track?.title ?: "Unknown song", track?.artist ?: "", Icons.Rounded.Close, "Take off the queue") { onCancel(id) }
                }
            }
            if (karaoke.failed.isNotEmpty()) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) { Section("Didn't work · ${karaoke.failed.size}") }
                        if (karaoke.failed.size > 1) TextButton(onRetryAll) { Text("Try all again") }
                    }
                }
                items(karaoke.failed.entries.toList(), key = { "f${it.key}" }) { (id, why) ->
                    val track = trackOf(id)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) {
                            QueueRow(track, track?.title ?: "Unknown song", why, Icons.Rounded.Refresh, "Try again") { onRetry(id) }
                        }
                        Icon(
                            Icons.Rounded.Close,
                            "Dismiss",
                            tint = colors.text3,
                            modifier = Modifier.padding(start = 4.dp).size(36.dp).clip(RoundedCornerShape(999.dp)).clickableNoRipple { onDismissFailed(id) }.padding(8.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun Section(title: String) {
    Text(
        title.uppercase(),
        color = NuvibeTheme.colors.text3,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 1.2.sp,
        modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
    )
}

@Composable
private fun QueueRow(track: Track?, title: String, subtitle: String, action: ImageVector, actionLabel: String, onAction: () -> Unit) {
    val colors = NuvibeTheme.colors
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        AlbumArt(track?.albumArtUri, track?.album ?: title, modifier = Modifier.size(42.dp), shape = RoundedCornerShape(10.dp))
        Spacer(Modifier.size(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
            Text(title, color = colors.text, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle.isNotBlank()) {
                Text(subtitle, color = colors.text2, fontSize = 12.5.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        Icon(
            action,
            actionLabel,
            tint = colors.text2,
            modifier = Modifier.padding(start = 8.dp).size(36.dp).clip(RoundedCornerShape(999.dp)).clickableNoRipple(onAction).padding(8.dp),
        )
    }
}
