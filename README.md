# Nuvibe — local music player for Android

A local-first "listening room" music player built with **Kotlin**, **Jetpack
Compose**, and **AndroidX Media3 (ExoPlayer)**. It scans the music on your
device and plays it — no accounts, no streaming, no mock data.

The UI follows the Nuvibe design: a dark (and warm-paper light) theme, serif
display type, gradient album art, an animated splash, a Now Playing sheet with
bars / waveform / lyrics views, and a floating mini player.

## Features

- **Real library from MediaStore** — songs, albums and artists scanned from the
  device. Album art is loaded when present, with a deterministic per-album
  gradient fallback that keeps the design's colourful look.
- **Media3 playback service** — background playback, lock-screen / notification
  controls, audio focus, headphone-unplug handling, and media-button support via
  a `MediaSessionService` + `MediaController`.
- **Home** — time-aware greeting, "Continue listening" (restored from your last
  session), recently-played albums, generated "Made for your room" mixes built
  from your own library, and library stats.
- **Search** — instant filtering across titles, artists and albums, with a
  browse grid when the query is empty.
- **Library** — Songs / Albums / Playlists. Shuffle all, album detail pages, and
  user playlists persisted with Room (create, add tracks, play).
- **Now Playing** — scrub bar, shuffle, repeat (off / all / one), an animated
  equaliser + waveform visualiser, and a live queue you can jump around in.
- **Lyrics** — synced lyrics that follow the song (tap a line to jump there),
  or plain lyrics when that's all there is, from [LRCLIB](https://lrclib.net), a
  free lyrics database that needs no key. Only the title, artist, album and
  length are sent, each track is looked up once and kept, and it can be turned
  off in Settings.
- **Karaoke** — the mic button in Now Playing takes the vocals out, on the
  phone: nothing is uploaded. It runs the Demucs v4 model (htdemucs_6s, by Meta,
  MIT) that [Lacquer](https://github.com/vardirhq/lacquer) exports, downloaded
  once (58 MB). A song is split once (a few minutes) and its vocal-free version
  is kept, so it's instant afterwards. Meanwhile a quick filter turns the lead
  vocal down (it cancels what's in the middle of the stereo mix and keeps the
  bass; mono songs are left alone), and the song plays with its
  lyrics, with progress and time left, and switches over at the same moment when
  ready. Songs, albums and the rest of the queue can be prepared ahead of time
  while you listen to anything else; they're split one at a time in a
  foreground service with a progress notification. On MUSDB18 test clips the
  split's vocals come out with a median SDR of 10.6 dB, the same as Lacquer's.
- **Settings** — Dark / Light theme, four accent colours, and real playback
  toggles (skip silence, pause on disconnect, respect other apps) that are
  applied live to the ExoPlayer. All preferences persist via DataStore.

## Tech / architecture

| Layer | Choice |
|------|--------|
| UI | Jetpack Compose, Material 3, custom design-token theme |
| Playback | Media3 ExoPlayer inside a `MediaSessionService`, driven by a `MediaController` |
| Library | `MediaStore` scan → in-memory `Library` snapshot (`StateFlow`) |
| Persistence | Room (playlists) + DataStore (settings, recents, resume position) |
| Images | Coil |
| DI | A small hand-rolled `AppContainer` on the `Application` |
| Karaoke | `:stems` (plain Kotlin): Lacquer's Demucs spectrogram, resampler and segmenting ported from Rust; ONNX Runtime runs the model |

Package layout under `dev.nuvibe.player`: `data/` (models, MediaStore scan, Room,
settings, lyrics), `playback/` (service + controller), `karaoke/` (model
download, decoding, the split queue and its service, AAC saving), `ui/` (theme,
components, screens, player).

The `stems` module is the vocal split itself, without Android: Demucs's
spectrogram and its inverse, the resampler and the overlapping segments, ported
from Lacquer's engine. It streams, so a song of any length takes the same memory,
and the instrumental is the song less its vocals, so the two add up exactly.

## Building

Open in Android Studio (Ladybug or newer) and run the `app` configuration, or:

```bash
./gradlew assembleDebug
```

- **compileSdk / targetSdk 35, minSdk 26.** JDK 17.
- Tests: `./gradlew :stems:test :app:testDebugUnitTest`. Three more `stems` tests
  run when pointed at files: `NUVIBE_STEMS_MODEL` (a model from
  `https://vardirhq.github.io/lacquer/stems/model.json`) runs the real model end
  to end; with `NUVIBE_MUSDB` (MUSDB18 test clips, see `MusdbTest`) it measures
  how cleanly real singing comes out; `NUVIBE_LACQUER_REF` compares the port with
  outputs of Lacquer's Rust engine. Real music stays out of the repository.
- On first launch, grant the audio permission (`READ_MEDIA_AUDIO` on Android 13+,
  `READ_EXTERNAL_STORAGE` below) so Nuvibe can build your library. Notification
  permission is requested on Android 13+ for the playback notification.

### A note on fonts

The design uses **Fraunces** (display) and **IBM Plex Sans** (body). To keep the
app fully offline with no bundled binaries, the theme falls back to the platform
serif / sans-serif families (`ui/theme/Type.kt`). To use the exact fonts, drop
the `.ttf` files into `app/src/main/res/font` and point `Display` / `Body` at
them, or wire up `androidx.compose.ui:ui-text-google-fonts`.

## Design source

The original design (HTML mock + screenshots) was used as the visual reference
for this Compose implementation.
