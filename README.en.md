<div align="center">

<img src="app/src/main/ic_launcher-playstore.png" width="128" alt="AURALIS">

# AURALIS

**A USB bit-perfect lossless player for Android.**

Bypasses the system mixer and sends raw PCM straight to your USB DAC.

Bit-perfect · Hi-Res FLAC / WAV · real audio specs · multi-source lyrics · LAN transfer · Android Auto

[![License](https://img.shields.io/github/license/Rueded/AURALIS?style=flat-square&color=blue)](LICENSE)
[![Platform](https://img.shields.io/badge/Android-10%2B-3DDC84?style=flat-square)](https://developer.android.com)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.0-7F52FF?style=flat-square&logo=kotlin&logoColor=white)](https://kotlinlang.org)
[![Compose](https://img.shields.io/badge/Jetpack_Compose-Material_3-4285F4?style=flat-square)](https://developer.android.com/jetpack/compose)
[![Media3](https://img.shields.io/badge/Media3-1.10-FF0000?style=flat-square)](https://developer.android.com/media/media3)
[![Stars](https://img.shields.io/github/stars/Rueded/AURALIS?style=flat-square)](https://github.com/Rueded/AURALIS/stargazers)

[简体中文](README.md) &nbsp;|&nbsp; [English](README.en.md)

[Bit-perfect](#bit-perfect-output) · [Screenshots](#screenshots) · [Features](#features) · [Getting started](#getting-started) · [How it works](#how-it-works) · [Build](#build-from-source) · [FAQ](#faq) · [Contributing](#contributing)

<img src="docs/screenshots/hero.jpg" width="860" alt="AURALIS">

</div>

<br>

## Why this exists

Android's default audio path goes through the system mixer first. Streams from different apps are mixed there and usually resampled to one fixed rate before reaching the hardware. So even with a good USB DAC attached, 96 kHz and 192 kHz files have already been altered by the time they arrive.

Android 14 exposed `AudioMixerAttributes`, which lets an app request bit-perfect output. The catch is that **the app has to ask for it**. A player that stays on the default path never triggers it, so plugging in a DAC does not by itself mean bit-perfect.

That is what AURALIS does: when it finds a USB DAC, it asks the system for bit-perfect mixing, and it is upfront about the trade-offs, such as the equalizer and playback speed being unavailable in this mode.

A smaller issue: `MediaMetadataRetriever` reports some high-sample-rate files as 48 kHz on some devices, so the UI shows a number that doesn't match the file. AURALIS parses the file header with jaudiotagger during the scan and stores the real sample rate and bit depth in the database.

## Bit-perfect output

```mermaid
flowchart LR
    subgraph dp[Default path]
        direction LR
        A1[Player] --> M[System mixer<br/>mix / resample / effects] --> D1[USB DAC]
    end
    subgraph bp[AURALIS, bit-perfect on]
        direction LR
        A2[AURALIS] -->|bypasses mixer| D2[USB DAC]
    end
```

**How it works**

1. Detect a connected USB audio device (`TYPE_USB_DEVICE` / `TYPE_USB_HEADSET`)
2. Read the DAC's supported sample rates and PCM encodings and pick an output format
3. Call `AudioManager.setPreferredMixerAttributes()` with `MIXER_BEHAVIOR_BIT_PERFECT`
4. On success, show "DAC exclusive mode active" with the sample rate; if the DAC doesn't support the chosen spec, show a failure message and stay on normal system mixing
5. Turning the switch off clears the setting and restores system mixing

**Requirements**

- Android 14 (API 34) or later
- A USB DAC, or an amp/headset with a USB connection
- Turn on Bit-perfect in Settings, then plug in the DAC

**Limits while it's on**

| Feature | State |
|---|---|
| Equalizer | Bypassed; system effects have nowhere to attach, and the UI says so |
| Playback speed | Locked at 1.0x |
| Crossfade | Disabled automatically |

**Checking that it's active**

A message with the sample rate appears when it turns on, and the setting's subtitle shows whether the system mixer is bypassed. If your DAC has a sample-rate indicator, compare against that.

## Screenshots

<table>
<tr><td align="center"><img src="docs/screenshots/player.jpg" width="250" alt="Player"><br><sub>Player</sub></td><td align="center"><img src="docs/screenshots/lyrics.jpg" width="250" alt="Lyrics"><br><sub>Lyrics</sub></td><td align="center"><img src="docs/screenshots/library.jpg" width="250" alt="Library"><br><sub>Library</sub></td></tr>
<tr><td align="center"><img src="docs/screenshots/details.jpg" width="250" alt="Song details"><br><sub>Song details</sub></td><td align="center"><img src="docs/screenshots/spectrogram.jpg" width="250" alt="Spectrogram"><br><sub>Spectrogram</sub></td><td align="center"><img src="docs/screenshots/nearby.jpg" width="250" alt="Nearby transfer"><br><sub>Nearby transfer</sub></td></tr>
</table>

<details>
<summary><b>More screenshots (vinyl cover, stardust background, equalizer, landscape)</b></summary>

<br>

<table>
<tr><td align="center"><img src="docs/screenshots/vinyl.jpg" width="200" alt="Vinyl cover"><br><sub>Vinyl cover</sub></td><td align="center"><img src="docs/screenshots/starry-cover.jpg" width="200" alt="Stardust background"><br><sub>Stardust background</sub></td><td align="center"><img src="docs/screenshots/equalizer.jpg" width="200" alt="Equalizer"><br><sub>Equalizer</sub></td></tr>
</table>

<table>
<tr><td align="center"><img src="docs/screenshots/player-land.jpg" width="400" alt="Landscape player"><br><sub>Landscape player</sub></td><td align="center"><img src="docs/screenshots/starry-lyrics-land.jpg" width="400" alt="Landscape lyrics (stardust)"><br><sub>Landscape lyrics (stardust)</sub></td></tr>
</table>

</details>

## Features

### Playback

| | |
|---|---|
| **Formats** | FLAC, WAV and more, decoded by Media3 ExoPlayer; DSF / DFF files are recognised and labelled as DSD |
| **USB bit-perfect** | See [above](#bit-perfect-output) |
| **Equalizer** | System `Equalizer` / `BassBoost` / `LoudnessEnhancer` with ReplayGain. Bypassed in passthrough, and the UI says so |
| **Also** | Crossfade, sleep timer, playback speed, A-B loop, skip leading/trailing silence, level-based loudness matching |

### Metadata

- The scan reads specs with `jaudiotagger` and `MediaExtractor` in one pass and writes to Room (`OnConflictStrategy.IGNORE`); playback reads from the database
- Detail panel: format, sample rate, bit depth, channels (including 12-channel spatial audio detection), bitrate, ReplayGain, file size, duration, play count, last played, modified time, path
- Chinese and English UI

### Cover art and lyrics

- **Cover art**: QQ Music, NetEase, iTunes and Deezer are queried concurrently; the first valid result wins
- **Lyrics**: NetEase, QQ Music, KuGou and LRCLIB, with a priority order you can change in settings. Word-by-word lyrics are used when NetEase has them, and translations can be shown under each line
- **Strict matching**: scored on title, artist and duration. Title similarity below 0.85 is rejected outright, and a total below 0.75 is not used
- Results are cached as local `.lrc` files
- Floating lyrics: a draggable system overlay

### Sync and transfer

- **LAN transfer**: devices found over mDNS, counted as online only after a ping succeeds; batch push supported
- **Nearby**: no router needed. Bluetooth discovery, then automatic upgrade to Wi-Fi Direct or hotspot
- **Google Drive backup**: merges per device so one device doesn't overwrite another. Sensitive settings (such as the NetEase cookie) are encrypted with AES-256-GCM; with a backup passphrase the key comes from PBKDF2 (600,000 iterations), and the passphrase is held by Android Keystore and never uploaded

### Interface

- Jetpack Compose with Material 3, dynamic theme from cover art, square or vinyl cover styles, animated backgrounds such as Stardust
- Home screen widget (Glance)
- Android Auto
- Listening history and stats

### Spectrogram and lossless check (experimental)

Takes 20 seconds of PCM around the one-third mark, applies a Hann window, runs a 2048-point FFT, and finds the highest frequency whose average energy is above -65 dB as the estimated cutoff. It then gives a reference verdict and draws a heatmap.

> This is a heuristic based on a fixed threshold. Encoder low-pass settings can fool it in either direction. It is **not** an audio forensics tool.

<br>

## Getting started

### Install

<!-- Replace once a release is published -->
Download the latest APK from [Releases](https://github.com/Rueded/AURALIS/releases) and install it.

**Requirements**: Android 10 (API 29) or later. USB bit-perfect needs Android 14 (API 34) or later and a compatible USB DAC.

### First run

1. Grant audio access; AURALIS starts scanning your library
2. In Settings, turn on bit-perfect and plug in a USB DAC; set up floating lyrics and lyrics source order as needed
3. For lyrics floating over other apps, grant the "Display over other apps" permission

<br>

## How it works

```mermaid
flowchart LR
    subgraph UI
        A[Jetpack Compose]
    end
    subgraph Playback
        B[PlaybackService<br/>Media3 ExoPlayer]
        C[AudioMixerAttributes<br/>Bit-perfect]
    end
    subgraph Data
        D[(Room)]
        E[jaudiotagger<br/>MediaExtractor]
    end
    subgraph Network
        F[Cover / lyrics<br/>OkHttp]
        G[LAN · Nearby<br/>NanoHTTPD]
        H[Google Drive]
    end
    A --> B --> C
    A --> D
    E --> D
    A --> F
    A --> G
    D --> H
```

**One scan, one write.** Reading specs, building thumbnails and writing rows used to be three disk passes. Now the `jaudiotagger` and `MediaExtractor` results are merged into a single insert. Quality badges in lists are estimated first from database fields and file size/duration, with no file or network wait; covers load in three tiers (in-memory `LruCache`, on-disk thumbnails, then network fetches, at most two at a time). Bitmaps use `RGB_565`, roughly halving memory.

**Track changes don't mix data.** `LaunchedEffect` is keyed on `audioPath`, so switching cancels the previous track's pending requests. A 500 ms debounce and a `Mutex` around writes make sure a late response can't land on a track that is no longer playing.

**Background analysis decodes small windows only.** Trailing-silence and level estimation decode just 12 s from the start, 20 s from the middle and 30 s from the end, cached by path, size, modified time and threshold, once per track, on a single low-priority queue. Searching from the end means hidden tracks after silence aren't cut off.

**The LAN code binds its own network.** On a Wi-Fi network that is connected but has no internet, Android moves the default network to mobile data, so requests to `192.168.x.x` leave over cellular. `LanNet` binds sockets to Wi-Fi only when the target is actually inside that Wi-Fi's subnet.

### Stack

| Layer | Choice |
|---|---|
| UI | Jetpack Compose, Material 3, Glance |
| Playback | AndroidX Media3 1.10 (ExoPlayer, Session) |
| Audio parsing | jaudiotagger, MediaExtractor, MediaMetadataRetriever |
| Storage | Room, DataStore |
| Concurrency | Kotlin Coroutines, Flow |
| Networking | OkHttp, Gson, NanoHTTPD, Nearby Connections |
| Signal processing | Hand-written 2048-point FFT with Hann window |

<br>

## Build from source

You need Android Studio with AGP 8.13 support and JDK 11 or later.

```bash
git clone https://github.com/Rueded/AURALIS.git
cd AURALIS
./gradlew assembleDebug
```

The APK lands in `app/build/outputs/apk/debug/`.

<details>
<summary><b>Dependency notes</b></summary>

<br>

`play-services-nearby` is pinned to **19.3.0**. The `.kotlin_module` in 19.5.x is built with Kotlin 2.4, while this project uses Kotlin 2.0.21, so KSP fails with `Module was compiled with an incompatible version of Kotlin`. 19.3.0 needs core library desugaring, which is already set up in `app/build.gradle.kts`.

</details>

<br>

## FAQ

<details>
<summary><b>My DAC is connected but bit-perfect isn't active</b></summary>

<br>

Check in order: Android 14 or later; a USB-connected DAC; the switch in Settings is on; the DAC supports the requested spec (you get a message if it doesn't). Toggling the switch off and on again re-sends the request.

</details>

<details>
<summary><b>Is it not bit-perfect in other players?</b></summary>

<br>

It depends on whether the player asks the system for it. Android 14 provides the API but each app has to call it; a player on the default path still goes through the system mixer.

</details>

<details>
<summary><b>Why doesn't the equalizer work with bit-perfect on?</b></summary>

<br>

Bit-perfect sends audio straight to the USB DAC and skips the system mixer, so there is nowhere to attach system audio effects. This is expected; the UI shows "Equalizer bypassed", and playback speed is locked too.

</details>

<details>
<summary><b>The spectrum check says my file is transcoded. Can I trust it?</b></summary>

<br>

Treat it as a hint. It rests on a fixed -65 dB threshold, and some encoders low-pass on their own, which can cause false positives and false negatives.

</details>

<details>
<summary><b>Covers or lyrics stopped loading</b></summary>

<br>

They come from unofficial public endpoints of third-party services, so they can break whenever those services change. Try a different lyrics source order in settings.

</details>

<details>
<summary><b>My library was wiped after an update</b></summary>

<br>

Room currently uses `fallbackToDestructiveMigration`, so a database version bump drops and recreates the tables. Back up to Google Drive before upgrading.

</details>

<br>

## Known limitations

- Bit-perfect depends on Android 14+ APIs and needs a USB DAC; older versions use the default mixing path
- Bit-perfect is currently requested for stereo only; multichannel content is out of scope
- DSD files are only recognised and labelled; there is no dedicated DSD handling (such as DoP)
- The lossless check is a heuristic estimate
- Cover art and lyrics rely on unofficial third-party endpoints
- The database uses destructive migration

## Contributing

Issues and pull requests are welcome. When reporting a bug, include the device model, Android version, the file format involved, and whether bit-perfect was on.

## Copyright notice

Album art, track titles and lyrics shown in the screenshots belong to their respective rights holders. They appear only to demonstrate the app's interface and features, and imply no affiliation, endorsement or license. This repository contains no audio files. If a rights holder objects, please open an [Issue](https://github.com/Rueded/AURALIS/issues) and the material will be removed promptly.

## License

[GPL-3.0](LICENSE)

## Acknowledgements

[AndroidX Media3](https://github.com/androidx/media) · [jaudiotagger](https://github.com/ijabz/jaudiotagger) · [NanoHTTPD](https://github.com/NanoHttpd/nanohttpd) · [LRCLIB](https://lrclib.net)
