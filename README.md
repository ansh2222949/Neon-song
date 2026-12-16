<div align="center">

<img src="app/src/main/res/drawable/beru_icon_3d.png" width="104" alt="Neon Song logo" />

# Neon Song

**An Android music player with beat-matched transitions, synced lyrics and a mix built around your listening habits.**

[![Release](https://img.shields.io/github/v/release/ansh2222949/Neon-song?label=release&color=7767d9)](https://github.com/ansh2222949/Neon-song/releases/latest)
[![Build](https://github.com/ansh2222949/Neon-song/actions/workflows/build.yml/badge.svg?branch=main)](https://github.com/ansh2222949/Neon-song/actions/workflows/build.yml)
[![License](https://img.shields.io/badge/license-GPL--3.0-blue)](LICENSE)

**[Download for Android 10+](https://github.com/ansh2222949/Neon-song/releases/latest/download/NeonSong.apk)** · [All releases](https://github.com/ansh2222949/Neon-song/releases) · [Build from source](#build-from-source)

</div>

## Live sound in 5.0.7

Open **Settings → Audio → Output & Equalizer**, enable **Effects for other apps** and tap **Live sound**. Each switch controls external playback independently. **Reset to player settings** clears those overrides. Voice focus is off by default and gently lifts the vocal range on both channels. Level guard is on by default and softens boosts above 1.5 dB while preserving cuts.

**Sound health** shows the connected route, selected EQ curve, peak boost, automatic trim and the Android system output rate. The graph shows requested band gains after level protection. The phone may approximate the curve on older equalizers. An active status confirms the effect connection. Neon cannot measure another app’s playback loudness, clipping or track bitrate from that connection.

Android spatial audio and **Neon spatial** have separate status indicators. Shared output supports EQ and tonal adjustments. Neon spatial requires a compatible app session. Check Dolby Atmos or 360 Reality Audio in the source player for the current track.

Neon keeps the connection through track gaps shorter than 850 ms. It releases the effect after a sustained pause and bypasses it during calls. Live curve edits use short ramps, and opening Neon preserves a healthy external connection.

## Automatic EQ recovery and playback speed in 5.0.6

Under **Settings → Audio → Output & Equalizer**, turn on **Effects for other apps**. Neon checks the audio route while music plays and reconnects when an effect loses control. The notification shows whether an app session or shared EQ is connected.

**Shared output fallback** tries the Android output mix when a player such as Amazon Music does not connect. It is enabled by default with external effects. It can also change sounds mixed with the music. Neon releases it when media stops or Neon playback starts. Disable this option for session-only processing. Some devices and direct output routes reject shared EQ.

The external EQ combines your saved bands, an approximation of the AutoEQ headphone curve and supported tone settings. Spatial processing requires a compatible effect on the individual session. Amazon Music controls its own Dolby or 360 playback, bitrate, speed and pitch.

In Neon Song, open **Studio → Playback** and choose **Slowed** or use **Free** to adjust pitch independently. Turn off Bit-Perfect first. Time stretching keeps native processing in Float32, then uses Media3's software processor with PCM16 output. Reset speed and pitch to restore the normal output route.

## Sound and widgets in 5.0.5

Spatial Immersion uses mirrored reflections to keep centered vocals steady as you change rooms. This works on decoded audio, including stereo Opus and 320 kbps MP3. Dolby and 360 Reality Audio playback depend on the decoder and output route. The effect works with PCM channels and does not decode object metadata.

Open **AutoEQ** to browse in-ear or over-ear profiles. Drag across the graph to see the EQ gain at a frequency. The preamp level appears separately.

Long-press an empty area of the home screen, open **Widgets → Neon Song**, then choose **Vinyl**, **Midnight** or **Pulse**. Pulse uses a decorative waveform as the playback progress bar. Existing widgets stay in place when you update from 5.0.4.

<img src="docs/screenshots/player_widgets.png" width="580" alt="Vinyl with a peach record player, Pulse with a mint progress bar and Midnight with a large cover" />

## Effects for other apps in 5.0.4

**Upgrading from 5.0.3 requires a fresh install.** The signing key has changed. Export your playlists and settings in **Settings → Data & Storage → Backup** and copy your music files somewhere safe before uninstalling. Verify the new APK with the [signing guide](builds/README.md), install it, then use **Restore** and sign in again.

In **Settings → Audio → Output & Equalizer**, turn on **Effects for other apps**. Start or reopen a compatible music player, then check the status under the switch. Changes to saved EQ and AutoEQ curves, Studio Master Clarity and Spatial Immersion follow connected sessions. Turn processing off from the notification or the same switch.

Version 5.0.4 requires players to share an Android audio effect session. The phone supplies the available EQ bands and spatial processing. No audio recording is required. The separate **System Audio Effects** switch lets other equalizers process Neon Song.

## Neon Song 5.0.3 Update

Open **Home → profile photo → Open Mix Studio → My Mix** and choose how much new music you want. Pick a track count and tap **Create mix** to save the playlist.

| Mix balance | What you’ll hear |
| --- | --- |
| **Familiar** | More songs from your listening history and saved playlists. |
| **Balanced** | Returning favourites alongside new tracks. |
| **Explore** | More songs outside your recent plays and playlists. |

- **Personal suggestions** use recent listening time, replays, skips and time of day. The app calculates these preferences on your device and spaces out repeated artists when there are enough choices.
- **Random Auto DJ** can bring the next song in mid-track. It checks tempo, timing and available vocal cues before choosing a transition. When it cannot find a reliable match, playback continues towards the usual transition.
- **Home and profile** have a new launch animation, a header that responds to scrolling and shortcuts to downloads, audio quality and the equalizer.
- **Albums** keep the artwork and play control visible as you scroll. The player follows a song’s album link to find the full soundtrack, even when different singers appear on it.
- **Mini-player** opens with a tap on the artwork or title, or a swipe up. The opening animation no longer reverses when the bar disappears.

## Install or update

| Android version | Signed APK for [v5.0.3](https://github.com/ansh2222949/Neon-song/releases/tag/v5.0.3) |
| --- | --- |
| Android 10 and newer | [NeonSong.apk](https://github.com/ansh2222949/Neon-song/releases/download/v5.0.3/NeonSong.apk) |
| Android 7 to 9 | [NeonSong-v5.0.3-android7.apk](https://github.com/ansh2222949/Neon-song/releases/download/v5.0.3/NeonSong-v5.0.3-android7.apk) |

Open the matching APK and choose **Update** to keep your library and settings. An in-place update requires the same signing certificate as the installed app. If Android reports a conflict, back up your library and check the [signing guide](builds/README.md) before uninstalling anything.

You can compare your download with [SHA256SUMS.txt](https://github.com/ansh2222949/Neon-song/releases/download/v5.0.3/SHA256SUMS.txt). The app checks the package name, version and signing certificate when it downloads an update.

## Screenshots

<table>
  <tr>
    <td align="center" width="25%"><b>Now playing</b></td>
    <td align="center" width="25%"><b>Home</b></td>
    <td align="center" width="25%"><b>Settings</b></td>
    <td align="center" width="25%"><b>Downloads</b></td>
  </tr>
  <tr>
    <td align="center"><img src="docs/screenshots/player_screen.png" alt="4D Ambient Player" width="200"/></td>
    <td align="center"><img src="docs/screenshots/home_screen.png" alt="Dynamic Home" width="200"/></td>
    <td align="center"><img src="docs/screenshots/settings_screen.png" alt="Liquid Glass Settings" width="200"/></td>
    <td align="center"><img src="docs/screenshots/downloads_screen.png" alt="Offline Downloads" width="200"/></td>
  </tr>
  <tr>
    <td align="center"><b>Audio settings</b></td>
    <td align="center"><b>Search</b></td>
    <td align="center"><b>Artist page</b></td>
    <td align="center"><b>Listening history</b></td>
  </tr>
  <tr>
    <td align="center"><img src="docs/screenshots/audio_settings_screen.png" alt="Audio Engine & DSP" width="200"/></td>
    <td align="center"><img src="docs/screenshots/search_screen.png" alt="Real-Time Search" width="200"/></td>
    <td align="center"><img src="docs/screenshots/artist_screen.png" alt="Artist Showcase" width="200"/></td>
    <td align="center"><img src="docs/screenshots/stats_screen.png" alt="Listening Insights & Stats" width="200"/></td>
  </tr>
</table>

## Playback and library

- Listen with AndroidX Media3, FFmpeg decoding, native C++ audio processing, parametric EQ and AutoEQ headphone profiles. Output formats and effects depend on your source and audio device.
- Follow synced lyrics, watch music videos and use album artwork or a moving canvas as the player background. Choose **Offline only** in lyrics settings to use downloaded lyrics.
- Browse artists, playlists and downloads. Pick a launcher icon or set a personal photo for the in-app logo.
- Use Android Auto, home screen widgets and Google Cast. See the [optional Cast receiver](cast-receiver/README.md) for a custom TV display.

## Accounts and optional services

Sign in to the services you use. Add your own provider credentials in **Settings → Modules & Addons** when needed. A custom streaming add-on requires its own HTTPS endpoint and signing key. Online lookups send the relevant request to the selected service.

Android Keystore protects local provider keys and account tokens. Manual backups include playlists and selected settings. Sign in again after restoring to a new device. See the [security policy](SECURITY.md) to report an issue privately.

## Build from source

Use JDK 17, Android SDK 37, NDK 28.2.13676358, CMake 3.22.1 and a Rust toolchain with Cargo. The Gradle wrapper is included. On Windows, use `.\gradlew.bat` in place of `./gradlew`.

```bash
git clone https://github.com/ansh2222949/Neon-song.git
cd Neon-song
rustup target add aarch64-linux-android armv7-linux-androideabi x86_64-linux-android
cargo install cargo-ndk --locked
cargo fetch --locked --manifest-path media/neonsong-media/Cargo.toml
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

The debug build uses `com.neonsong.app.debug` and stores its data separately. For signed builds, see the [APK build guide](builds/README.md).

| Source | Purpose |
| --- | --- |
| [app](app/src/main) | Kotlin, Jetpack Compose, Media3, Room, DataStore and the native C++ audio engine |
| [audio](audio) | USB audio driver |
| [media](media/neonsong-media) | Rust media parsing, remuxing and tags |
| [docs](docs/README.md) | Architecture, design and [contributing](CONTRIBUTING.md) |

## Credits and license

Neon Song is a modified derivative of [LastWave Native](https://github.com/Clash-Projects/LastWave-Native), developed by Ansh Shrivastava and contributors. It is distributed under the [GNU General Public License v3.0](LICENSE). See [NOTICE.md](NOTICE.md) for the upstream project, modifications and third-party notices.

Neon Song is an independent player. It does not host audio or video files on its own servers. Third-party trademarks belong to their respective owners.
