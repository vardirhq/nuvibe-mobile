package dev.nuvibe.player.ui.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.nuvibe.player.data.lyrics.Lyrics
import dev.nuvibe.player.data.lyrics.LyricsState
import dev.nuvibe.player.playback.PlayerUiState
import dev.nuvibe.player.ui.components.clickableNoRipple
import dev.nuvibe.player.ui.theme.NuvibeTheme
import kotlin.math.roundToInt

/** The lyrics view: synced lines that follow the song (tap one to jump there), or plain text. */
@Composable
fun LyricsStage(
    state: LyricsState,
    playerState: PlayerUiState,
    karaoke: Boolean,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    when (state) {
        is LyricsState.Found -> {
            val lyrics = state.lyrics
            when {
                lyrics.isSynced -> SyncedLyrics(lyrics, playerState, karaoke, onSeek, modifier)
                !lyrics.plain.isNullOrBlank() -> PlainLyrics(lyrics.plain, modifier)
                else -> Message("♪", "This track is instrumental.", null, modifier)
            }
        }
        LyricsState.Loading -> Message("♪", "Finding lyrics…", null, modifier)
        LyricsState.NotFound -> Message("♪", "No lyrics found for this track.", "Lyrics come from LRCLIB, matched by title, artist and length.", modifier)
        LyricsState.Off -> Message("♪", "Lyrics lookup is off.", "Turn on “Find lyrics online” in Settings.", modifier)
        is LyricsState.Failed -> Message("♪", state.message, "Check your connection; it's tried again next time.", modifier)
    }
}

/**
 * The playback position, moved on smoothly between the player's updates
 * (they come twice a second), so the karaoke sweep doesn't jump.
 */
@Composable
private fun smoothPosition(playerState: PlayerUiState): State<Long> {
    val position = remember { mutableLongStateOf(playerState.positionMs) }
    LaunchedEffect(playerState.positionMs, playerState.isPlaying) {
        val base = playerState.positionMs
        position.longValue = base
        if (!playerState.isPlaying) return@LaunchedEffect
        val start = withFrameMillis { it }
        while (true) {
            withFrameMillis { now -> position.longValue = base + (now - start) }
        }
    }
    return position
}

@Composable
private fun SyncedLyrics(
    lyrics: Lyrics,
    playerState: PlayerUiState,
    karaoke: Boolean,
    onSeek: (Long) -> Unit,
    modifier: Modifier,
) {
    val colors = NuvibeTheme.colors
    val position by smoothPosition(playerState)
    val current = lyrics.lineAt(position)
    val list = rememberLazyListState()
    LaunchedEffect(current) {
        // Keep the line being sung a little above the middle.
        if (current >= 0) list.animateScrollToItem(maxOf(0, current - 2))
    }
    LazyColumn(
        modifier.fillMaxSize(),
        state = list,
        contentPadding = PaddingValues(vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(if (karaoke) 14.dp else 10.dp),
    ) {
        itemsIndexed(lyrics.synced) { i, line ->
            val isCurrent = i == current
            val size = if (karaoke) (if (isCurrent) 27.sp else 21.sp) else (if (isCurrent) 23.sp else 19.sp)
            val text = line.text.ifBlank { "♪" }
            val base = TextStyle(fontSize = size, fontWeight = FontWeight.Bold, lineHeight = size * 1.25)
            val style = when {
                isCurrent -> base.copy(color = colors.text)
                i < current -> base.copy(color = colors.text3)
                else -> base.copy(color = colors.text2.copy(alpha = 0.7f))
            }
            // In karaoke, the sung part of the line fills in with the accent, letter by letter, across wrapped lines too.
            val shown = if (isCurrent && karaoke && line.text.isNotBlank()) {
                val end = lyrics.synced.getOrNull(i + 1)?.timeMs ?: (line.timeMs + 4_000)
                val f = ((position - line.timeMs).toFloat() / (end - line.timeMs).coerceAtLeast(1)).coerceIn(0f, 1f)
                buildAnnotatedString {
                    append(text)
                    addStyle(SpanStyle(color = colors.accent), 0, (f * text.length).roundToInt())
                }
            } else {
                AnnotatedString(text)
            }
            Text(
                shown,
                style = style,
                textAlign = if (karaoke) TextAlign.Center else TextAlign.Start,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickableNoRipple { onSeek(line.timeMs) },
            )
        }
        item { Attribution() }
    }
}

@Composable
private fun PlainLyrics(text: String, modifier: Modifier) {
    val colors = NuvibeTheme.colors
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 24.dp)) {
        Text(text, color = colors.text, fontSize = 18.sp, lineHeight = 27.sp, fontWeight = FontWeight.Medium)
        Text("These lyrics aren't timed, so they don't follow the song.", color = colors.text3, fontSize = 12.sp, modifier = Modifier.padding(top = 16.dp))
        Attribution()
    }
}

@Composable
private fun Attribution() {
    Text(
        "Lyrics from LRCLIB",
        color = NuvibeTheme.colors.text3,
        fontSize = 11.sp,
        modifier = Modifier.padding(top = 18.dp),
    )
}

@Composable
private fun Message(icon: String, title: String, detail: String?, modifier: Modifier) {
    val colors = NuvibeTheme.colors
    Column(
        modifier.fillMaxWidth().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(icon, fontSize = 40.sp, color = colors.text3)
        Spacer(Modifier.height(12.dp))
        Text(title, color = colors.text2, fontSize = 15.sp, textAlign = TextAlign.Center)
        if (detail != null) {
            Text(detail, color = colors.text3, fontSize = 13.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 4.dp))
        }
    }
}

