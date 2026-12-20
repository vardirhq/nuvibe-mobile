package dev.nuvibe.player.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.nuvibe.player.data.settings.AppSettings
import dev.nuvibe.player.karaoke.KaraokeState
import dev.nuvibe.player.karaoke.KaraokeText
import dev.nuvibe.player.karaoke.ModelStore
import dev.nuvibe.player.ui.components.clickableNoRipple
import dev.nuvibe.player.ui.theme.NuvibeTheme

/** Settings for lyrics lookup and the karaoke versions kept on the phone. */
@Composable
fun KaraokeSettings(
    settings: AppSettings,
    karaoke: KaraokeState,
    karaokeTitle: (Long) -> String?,
    onSetLyricsOnline: (Boolean) -> Unit,
    onOpenQueue: () -> Unit,
    onDeleteVersions: () -> Unit,
    onDeleteModel: () -> Unit,
) {
    var confirm by remember { mutableStateOf<Confirm?>(null) }
    SettingsCard {
        ToggleRow(
            "Find lyrics online",
            "From LRCLIB, a free lyrics database. Sends only the title, artist, album and length",
            settings.lyricsOnline,
            divider = true,
            onToggle = onSetLyricsOnline,
        )
        val job = karaoke.current
        if (job != null || karaoke.queue.isNotEmpty() || karaoke.failed.isNotEmpty()) {
            // The queue sheet has Stop, per-song removal and retries.
            val more = karaoke.queue.size
            val failed = karaoke.failed.size
            ActionRow(
                Icons.AutoMirrored.Rounded.QueueMusic,
                if (job != null) "Removing vocals · ${karaokeTitle(job.trackId) ?: job.title}" else "Karaoke queue",
                buildString {
                    if (job != null) append(KaraokeText.phase(job))
                    if (more > 0) { if (isNotEmpty()) append(" · "); append("$more waiting") }
                    if (failed > 0) { if (isNotEmpty()) append(" · "); append("$failed failed") }
                    append(" · tap to see the queue")
                },
                onClick = onOpenQueue,
            )
            Divider()
        }
        val count = karaoke.ready.size
        ActionRow(
            Icons.Rounded.Mic,
            "Karaoke versions",
            if (count == 0) "None yet. Turn on karaoke in Now Playing, or prepare songs from their menu"
            else "${if (count == 1) "1 song" else "$count songs"} · ${mb(karaoke.savedBytes)} · tap to delete",
            onClick = { if (count > 0) confirm = Confirm.VERSIONS },
        )
        Divider()
        ActionRow(
            Icons.Rounded.DeleteOutline,
            "Vocals model",
            if (karaoke.modelDownloaded) "Demucs v4 · on this phone · tap to delete"
            else "Downloads on first use (${ModelStore.APPROX_MB} MB, from Lacquer). Songs never leave the phone",
            onClick = { if (karaoke.modelDownloaded) confirm = Confirm.MODEL },
        )
    }

    confirm?.let { which ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(if (which == Confirm.VERSIONS) "Delete karaoke versions?" else "Delete the vocals model?") },
            text = {
                Text(
                    if (which == Confirm.VERSIONS) {
                        "Frees ${mb(karaoke.savedBytes)}. Songs will need their vocals removed again for karaoke."
                    } else {
                        "Frees ${ModelStore.APPROX_MB} MB. It downloads again the next time you use karaoke. Saved versions stay."
                    },
                )
            },
            confirmButton = {
                TextButton({
                    if (which == Confirm.VERSIONS) onDeleteVersions() else onDeleteModel()
                    confirm = null
                }) { Text("Delete") }
            },
            dismissButton = { TextButton({ confirm = null }) { Text("Cancel") } },
        )
    }
}

private enum class Confirm { VERSIONS, MODEL }

private fun mb(bytes: Long): String = if (bytes < 1_000_000) "under 1 MB" else "${(bytes + 500_000) / 1_000_000} MB"

@Composable
private fun Divider() {
    Box(Modifier.padding(horizontal = 16.dp).fillMaxWidth().height(1.dp).background(NuvibeTheme.colors.border))
}

@Composable
private fun ActionRow(icon: ImageVector, title: String, subtitle: String, onClick: () -> Unit) {
    val colors = NuvibeTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .clickableNoRipple(onClick)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = colors.text2, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(13.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = colors.text, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1)
            Text(subtitle, color = colors.text2, fontSize = 12.sp)
        }
    }
}
