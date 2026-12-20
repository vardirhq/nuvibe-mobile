package dev.nuvibe.player.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicNone
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.nuvibe.player.karaoke.KaraokeState
import dev.nuvibe.player.ui.theme.NuvibeTheme

/** The karaoke queue's state, for song lists to mark which songs are ready to sing. */
val LocalKaraokeState = compositionLocalOf { KaraokeState() }

/**
 * A small marker after a song's title: a mic when its karaoke version is
 * ready, a progress ring while it's being made, a faint mic while it waits.
 */
@Composable
fun KaraokeBadge(trackId: Long, modifier: Modifier = Modifier) {
    val karaoke = LocalKaraokeState.current
    val colors = NuvibeTheme.colors
    val job = karaoke.current?.takeIf { it.trackId == trackId }
    val padded = modifier.padding(start = 6.dp).size(14.dp)
    when {
        job != null -> {
            val shown by animateFloatAsState(job.fraction, label = "karaokeBadge")
            CircularProgressIndicator(
                progress = { shown },
                modifier = padded,
                color = colors.accent,
                trackColor = colors.bar,
                strokeWidth = 2.dp,
            )
        }
        trackId in karaoke.ready -> Icon(Icons.Rounded.Mic, "Karaoke ready", tint = colors.accent, modifier = padded)
        trackId in karaoke.queue -> Icon(Icons.Rounded.MicNone, "Waiting for karaoke", tint = colors.text3, modifier = padded)
    }
}
