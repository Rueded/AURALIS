<div align="center">

<img src="app/src/main/ic_launcher-playstore.png" width="128" alt="AURALIS">

# AURALIS

**A USB bit-perfect lossless player for Android.**

Bypasses the system mixer and sends raw PCM straight to your USB DAC.

Bit-perfect · DSD (DoP) · Audio chain self-check · Multi-source lyrics · LAN transfer · Android Auto

[![License](https://img.shields.io/github/license/Rueded/AURALIS?style=flat-square&color=blue)](LICENSE)
[![Platform](https://img.shields.io/badge/Android-10%2B-3DDC84?style=flat-square)](https://developer.android.com)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.0-7F52FF?style=flat-square&logo=kotlin&logoColor=white)](https://kotlinlang.org)
[![Compose](https://img.shields.io/badge/Jetpack_Compose-Material_3-4285F4?style=flat-square)](https://developer.android.com/jetpack/compose)
[![Media3](https://img.shields.io/badge/Media3-1.10-FF0000?style=flat-square)](https://developer.android.com/media/media3)
[![Stars](https://img.shields.io/github/stars/Rueded/AURALIS?style=flat-square)](https://github.com/Rueded/AURALIS/stargazers)
[![Downloads](https://img.shields.io/github/downloads/Rueded/AURALIS/total?style=flat-square&color=brightgreen)](https://github.com/Rueded/AURALIS/releases)

[简体中文](README.md) &nbsp;|&nbsp; [English](README.en.md)

[Bit-perfect](#bit-perfect-output) · [Screenshots](#screenshots) · [Features](#features) · [v16.1 Changelog](#changelog) · [Getting started](#getting-started) · [How it works](#how-it-works) · [Build](#build-from-source) · [FAQ](#faq) · [Contributing](#contributing)

<img src="docs/screenshots/new/landscape.jpeg" width="860" alt="AURALIS">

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
2. Read the track's real sample rate and bit depth (written to the database during the scan by jaudiotagger or the DSD parser)
3. List the bit-perfect formats the DAC declares with `getSupportedMixerAttributes()` and pick the closest one; when bit depth is unknown, prefer the higher one
4. Call `AudioManager.setPreferredMixerAttributes()` requesting `MIXER_BEHAVIOR_BIT_PERFECT`
5. Renegotiate on every track change and when the DAC is plugged or unplugged
6. Turning the switch off or unplugging the DAC restores system mixing

**Requirements**

- Android 14 (API 34) or later
- A USB DAC that exposes bit-perfect endpoints. Typical USB-C headphone dongles only offer standard USB audio output and are not covered

Hardware offload and bit-perfect are mutually exclusive; turning one on turns the other off.

**Limits while active**

| Feature | Bit-perfect | Hardware offload |
|---|---|---|
| Equalizer | Bypassed; there is nowhere to attach system effects | Depends on the chip, usually disabled |
| Playback speed | Locked at 1.0x | Locked at 1.0x |
| Crossfade | Disabled automatically | Disabled automatically or unsupported |
| Spectrum / visualizer | Works (not shown during DoP) | Unavailable once the DSP takes over; the app gets no PCM |

**Checking that it's active**

Open Settings → Audio Quality → Audio Chain Self-Check, or tap the quality badge on the player screen. It shows the output device, hardware capabilities, the current AudioSink format, the bit-perfect formats the DAC declares, whether the DSP really took over offload, and the current DSD path. If your DAC has a sample-rate indicator, compare against that.

## DSD playback

Uncompressed DSF and DFF (DSDIFF) from DSD64 to DSD512 are handled by a built-in parser and decoder. DST-compressed DFF is not supported. The "DSD output mode" setting has three options:

| Mode | Behavior |
|---|---|
| Auto | DoP v1.1 when conditions are met, otherwise 24-bit PCM |
| DoP v1.1 | Same as Auto: prefers DoP, falls back to PCM |
| 24-bit PCM | Always converts to PCM |

**DoP conditions**: bit-perfect is active and the DAC supports the matching DoP format (DSD64 needs 176.4 kHz / 24-bit). During DoP, the equalizer and other effects are turned off and volume is set to 1.0, because any processing corrupts the DoP data.

**PCM conversion**: FIR decimation to 24-bit PCM. DSD64 outputs 88.2 kHz, DSD128 and above output 176.4 kHz, falling back to other formats if the device does not support them. The "DSD path" line in the UI shows which one is in use.

**Finding the files**: Android's media library does not index `.dsf` / `.dff`. Grant "All files access" in Settings → Library for automatic discovery, or use "Import audio / DSD files", or "Open with" from a file manager.

## Screenshots

<table>
<tr><td align="center"><img src="docs/screenshots/new/potrait.jpeg" width="250" alt="Player"><br><sub>Player</sub></td><td align="center"><img src="docs/screenshots/new/lyrics.jpeg" width="250" alt="Lyrics"><br><sub>Lyrics</sub></td><td align="center"><img src="docs/screenshots/new/main.jpeg" width="250" alt="Library"><br><sub>Library</sub></td></tr>
<tr><td align="center"><img src="docs/screenshots/new/songInfo.jpeg" width="250" alt="Song details & signal path"><br><sub>Song details & signal path</sub></td><td align="center"><img src="docs/screenshots/new/eq.jpeg" width="250" alt="Audio DSP Console"><br><sub>Audio DSP Console</sub></td><td align="center"><img src="docs/screenshots/new/shareCard.jpeg" width="250" alt="Share card"><br><sub>Share card</sub></td></tr>
</table>

<details>
<summary><b>More screenshots (Fullscreen Studio EQ, Crossfeed, vinyl cover, artist & history, landscape themes)</b></summary>

<br>

<table>
<tr><td align="center"><img src="docs/screenshots/new/vinylPotrait.jpeg" width="240" alt="Vinyl cover"><br><sub>Vinyl cover</sub></td><td align="center"><img src="docs/screenshots/new/artist.jpeg" width="240" alt="Artist view"><br><sub>Artist view</sub></td><td align="center"><img src="docs/screenshots/new/ListeningHistory.jpeg" width="240" alt="Listening history"><br><sub>Listening history</sub></td></tr>
</table>

<table>
<tr><td align="center"><img src="docs/screenshots/new/dspConsole10band.jpeg" width="400" alt="Fullscreen Studio EQ (10-Band)"><br><sub>Fullscreen Studio EQ (10-Band)</sub></td><td align="center"><img src="docs/screenshots/new/dspConsoleParametric.jpeg" width="400" alt="Fullscreen Studio EQ (Parametric)"><br><sub>Fullscreen Studio EQ (Parametric)</sub></td></tr>
<tr><td align="center"><img src="docs/screenshots/new/crossfeed.jpeg" width="400" alt="Headphone Crossfeed"><br><sub>Headphone Crossfeed</sub></td><td align="center"><img src="docs/screenshots/new/vinylLandscape.jpeg" width="400" alt="Landscape vinyl"><br><sub>Landscape vinyl</sub></td></tr>
</table>

<table>
<tr><td align="center"><img src="docs/screenshots/new/albumMesh.jpeg" width="400" alt="Landscape lyrics (Album Mesh)"><br><sub>Landscape lyrics (Album Mesh)</sub></td><td align="center"><img src="docs/screenshots/new/reactiveHorizon.jpeg" width="400" alt="Landscape lyrics (Reactive Horizon)"><br><sub>Landscape lyrics (Reactive Horizon)</sub></td></tr>
<tr><td align="center"><img src="docs/screenshots/new/stardust.jpeg" width="400" alt="Landscape lyrics (Stardust)"><br><sub>Landscape lyrics (Stardust)</sub></td><td align="center"><img src="docs/screenshots/new/oled.jpeg" width="400" alt="Landscape pure OLED"><br><sub>Landscape pure OLED</sub></td></tr>
</table>

<table>
<tr><td align="center"><img src="docs/screenshots/audiochain.jpg" width="240" alt="Audio chain self-check"><br><sub>Audio chain self-check</sub></td><td align="center"><img src="docs/screenshots/spek.jpg" width="240" alt="Full-track spectrogram"><br><sub>Full-track spectrogram</sub></td><td align="center"><img src="docs/screenshots/nearby.jpg" width="240" alt="Nearby transfer"><br><sub>Nearby transfer</sub></td></tr>
</table>

</details>

## Features

### Playback

| | |
|---|---|
| **Formats** | FLAC, WAV, MP3, AAC and `.cue` cue-sheet tracks (UTF-8 / GB18030), decoded via Media3 ExoPlayer; for DSF / DFF see [DSD playback](#dsd-playback) |
| **USB bit-perfect** | See [above](#bit-perfect-output) |
| **Hardware offload** | Optional, off by default (Settings → Audio Quality). Hands decoding to the audio DSP to save power; only works for formats the chip supports and falls back to normal playback otherwise. Mutually exclusive with bit-perfect |
| **PCM output precision** | 16-bit safe, Auto (32-bit float with a USB DAC; integer output when bit-perfect is active), or 32-bit float; switching does not restart the player |
| **Output routing & switching** | Dedicated frosted-glass Audio Output Device sheet on both Home and Player pills to inspect hardware sample rates/bit depths, switch between USB DAC / Bluetooth / Wired / Speaker routes, open the Android System Media Output Switcher (API 34+), and view Signal Path topology |
| **Equalizer** | 10-band Parametric EQ (`DynamicsProcessing`) with interactive frequency-response canvas, Preamp headroom, AutoEQ `.txt` preset import, and per-device EQ auto-switching; bypassed under bit-perfect, DoP, or offload |
| **Queue & extras** | Long-press drag-to-reorder, horizontal swipe-to-remove with Undo pill, and one-tap Save as Playlist; crossfade, sleep timer, playback speed, A-B loop, skip leading/trailing silence, ReplayGain, and on-device K-weighted loudness scanner |
| **Open with** | `.dsf`, `.dff`, `.flac`, `.wav` and others can be played or imported from a file manager; Settings → Library has a manual import too |

### Metadata and library

- The scan reads specs with `jaudiotagger` and `MediaExtractor` in one pass and writes to Room (`OnConflictStrategy.IGNORE`); playback reads from the database
- Detail panel & Tag Editor: format, sample rate, bit depth, channels (including 12-channel spatial audio detection), bitrate, ReplayGain, file size, duration, play count, last played, path, plus an in-app metadata Tag Editor and full-track spectrogram analysis
- **Folder tree & `.cue` cue sheets**: Folders tab supports **Folder Tree / Flat List** views and `.cue` split-track playback via `ClippingConfiguration`; Home multi-select bar for batch Play Next, Add to Playlist, Nearby Share, and Delete
- **Tiered quality filters & search**: one-tap `DSD` / `Master` / `Hi-Res+` / `Hi-Res` / `CD` / `HQ` / `Standard` quality pills, recent search history, and direct Album/Artist/Playlist match chips
- Multi-artist splitting on `,`, `/`, `、`, `&`, `feat.` and similar, with a whitelist for band names (toggle in Settings → Library). Tapping a multi-artist track asks which artist to open; per-tab sorting plus track-level sorting inside album, artist, and folder detail views
- System-aware Chinese & English UI (defaults to English on non-Chinese locales)

### Cover art and lyrics

- **Cover art**: QQ Music, NetEase, iTunes and Deezer are queried concurrently; the first valid result wins. Supports picking local custom cover art and re-fetching online covers
- **Lyrics**: NetEase, QQ Music, KuGou and LRCLIB, with a priority order you can change in settings. Word-by-word lyrics are used when NetEase has them, and translations can be shown under each line
- **Visuals & gestures**: progressive distance-based depth-of-field lyric blur, full-screen swipe scrolling outside the centered lyrics column (exiting only on tap)
- **Bluetooth / Car Live Lyrics (AVRCP)**: optional real-time lyric push via media metadata for supported car head units and headsets
- **Strict matching**: scored on title, artist and duration (title similarity below 0.85 rejected outright; total below 0.75 discarded), cached locally as `.lrc`
- Floating lyrics: a draggable system overlay, off by default; enable it in Settings → Lyrics

### Sync and transfer

- **PC Hub** ([`pc-hub/`](pc-hub/README.en.md)): a companion Windows tool. It watches a music folder on your PC, measures loudness with FFmpeg and writes ReplayGain tags (tags only, no re-encoding), and serves tracks and `.lrc` lyrics over HTTP so the phone can sync what it is missing. Works over Wi-Fi or USB with `adb reverse`. Once the save path and PC IP are set in Settings → Connectivity & Sync, a sync button appears on the Home screen
- **LAN transfer**: devices found over mDNS, counted as online only after a ping succeeds; batch push supported
- **Nearby**: no router needed. Bluetooth discovery, then automatic upgrade to Wi-Fi Direct or hotspot
- **Google Drive backup**: incremental per-device merge across favorites, history, playlists, EQ presets, and app preferences (appearance, audio, lyrics, sorting, language). Sensitive settings (such as the NetEase cookie) are encrypted with AES-256-GCM; with a backup passphrase the key comes from PBKDF2 (600,000 iterations), held in Android Keystore and never uploaded

### Interface

- Jetpack Compose and Material 3, with 4 curated player backgrounds (Android 13+ AGSL fluid aurora with anti-banding dithering & fallback, reactive horizon, stardust, and OLED minimal) that dim softly when reading lyrics or queue, plus unified transparent glass controls, grade-dot audio badges, and an optional live rhythm bar
- **Tablet & landscape adaptation**: live container-size orientation switching with smooth transitions, a full-height integrated navigation sidebar (tap to jump to active track, double-tap All Songs to scroll to top), right-pane-anchored Mini Player, and dual-pane Master-Detail views for Albums, Artists, Folders, and Playlists
- **Mini Player**: swipe left/right to skip tracks, drag up with continuous physical transition into the full-screen player, and smooth instant track transitions across large libraries
- Share cards & **NFC Tap-to-Share**: trigger from the player or any Home/list track menu to export 1080×1440 PNG cards (Cover Poster / Lyric Quote with spec pill, translations, and resolved deep-link QR) or beam the full card recipe back-to-back via **dynamic HCE NFC & NTAG stickers**; receiving phones auto-match your local library to show real cover art and prioritize **"Play from Library"**
- A two-page first-run guide, replayable from Settings
- Upgraded Glance Home Screen Widget with adaptive obsidian framing + live **DIRECT** / Hi-Res pill badges, synced with 4-state notification Play Mode & full `albumTitle` metadata
- Android Auto support and an inspectable **Permissions & Privacy Transparency** checklist in About (`RECORD_AUDIO` removed)
- Listening history and insights (period top tracks, instant in-memory `By plays` / `Recent` switching, playback distribution) + Last.fm Scrobble

## Changelog

See **[CHANGELOG.md](CHANGELOG.md)** for full release notes across `v13.6`, `v14.0`, `v15.0`, `v15.1`, `v15.3`, `v16.0`, and `v16.1`.

> **`v16.1` Highlights**: **Pro DSP Studio & Landscape Full-Screen EQ** (64-bit Vicanek Matched Biquads + 10-Band Cascade Decoupling, True **Dual-Trace Pre + Post-EQ Real-Time FFT RTA** locked `20 Hz–20 kHz` across 44.1k–384kHz, unified `±18 dB` mastering grid, A/B blind compare, Auto-Gain, narrow-screen adaptation); **AURALIS Connect v2 3-in-1 Hub & AURALIS Cloud Relay** (bundled `cloud-relay/` 1-click Cloudflare Worker, AES-256-GCM E2E encryption, LAN-first / 5G Cloud auto-failover, LAN dual peer/local library 6-way sort & full-queue lossless streaming, hardware-step percentage volume bar); **Listen Along v2** (LAN lossless streaming + cross-network Cloud local-library sync, persistent host state & silent auto-refresh); **4-Way Concurrent High-Speed LAN Transfer**, **NFC Tap-to-Pair (`IsoDep` cross-brand reader) & 0ms Reactive Bidirectional Binding**, **Customizable Full-Screen Bottom Bar**, **Cross-Device History Summation + Live Cloud Restore**, and `%`/`#`/`?` filename playback fix.

> **`v16.0` Highlights**: **3-Layer Liquid Glass Design System & Smooth Tablet/Phone Orientation Transitions**, **Audiophile DSP 2.0** (Editable N-Band Parametric PEQ & Per-Device Auto-Switch, L/R Balance & Mono Mix, Click-Free 140ms Micro-Fades, Per-Device Safe Volume Memory, Pitch-Lock & 432 Hz Tuning), **Full-Track Waveform Seekbar with Magnetic Chorus Snap**, **Browse by Wiki Category Wall & Clickable Wiki Tags**, **Lyrics Snippet Search & Romanization**, **Hot Reviews / Artist Bio & Similar Songs**, plus **Zero-Key International Multi-Region Metadata & Lyrics Routing (`Auto` / `Global` / `CN`: LRCLIB · Deezer · iTunes · MusicBrainz · Wikipedia)**.

> **`v15.3` Highlights**: **NFC Tap-to-Share Song Cards & Card Recipes** (dynamic HCE, always-on passive reader, NTAG sticker writer, smart local library artwork match), **3-Stage Signal Path Topology & Illuminated Bit-Perfect `DIRECT` Badges**, **1080×1440 Listening Digest Posters & Bit-Perfect Seals**, **Glance Widget 2.0** (dedicated 2×2 square poster & adaptive banner widgets), **2/3-Column Bento Smart Mixes Grid & Customizable Home Tab Order/Visibility**, unified `AuralisSheetHeader` / decluttered Settings / always-accessible Lyric Settings with smart empty-state dimming, fixed **Fullscreen Spectrogram** track unfolding & pan bounds, and an inspectable **Permissions & Privacy Transparency** card in About (`RECORD_AUDIO` removed).

> **`v15.1` Highlights**: **Headphone Crossfeed** DSP (`BS2B`/`Chu Moy`/`Jan Meier`/`Speaker Angle`), **PEQ Shelf-Ends** & live biquad response curve, **OLED AOD / Nightstand Mode** (`DreamService`), **Status Bar Lyrics** (`Flyme`/`SuperLyric`), **Vinyl Spin Seek**, **12 Smart Mixes** with Re-roll & track hiding, **Library-only Tag Editing**, plus Nearby R8 crash & phone top-bar collision fixes.

> **`v15.0` Highlights**: Monkey's Audio (`.ape`) & Jellyfin FFmpeg decoding extension, **Subsonic / Navidrome / Jellyfin / WebDAV** network sources, **DLNA / UPnP** LAN casting, **Dynamic Smart Mixes**, **64KB Binary Header Inspector & MD5 Cover Deduplication**, **ART Baseline Profile**, isolated **`:crash` Crash Report UI**, **LAN Token/PIN Auth**, **LibraryViewModel & modular splits**, **R8 minification**, and **TalkBack Accessibility actions**.

### Spectrogram and lossless check (experimental)

Takes 20 seconds of PCM around the one-third mark, applies a Hann window, runs a 2048-point FFT, and finds the highest frequency whose average energy is above -65 dB as the estimated cutoff. It then gives a reference verdict and draws a heatmap.

> This is a heuristic based on a fixed threshold. Encoder low-pass settings can fool it in either direction. It is **not** an audio forensics tool.

<br>

## Getting started

### Install

Go to [Releases](https://github.com/Rueded/AURALIS/releases) and download the file matching your device:

| File | Description |
|---|---|
| `AURALIS_v*-release.apk` | **Recommended for daily use (signed Android release build)** — smaller size and optimal runtime performance; install this on phones/tablets |
| `AuralisHub-win64.zip` | **Windows companion app (Auralis PC Hub)** for wireless transfers, ReplayGain tagging, and LAN sync; unzip and double-click `AuralisHub-win64.exe` (`Setup.bat` is a one-click FFmpeg helper) |
| `Source code` | Source archive — regular users can ignore this |

> **Migrating from `debug.apk` to signed `release.apk`**:  
> The `debug` build and signed `release` build use different signing keys, so Android cannot install `release.apk` directly over an existing `debug.apk` (it will fail with a signature mismatch).  
> If you previously installed a `debug` build, first back up your library data in **Settings → Cloud Backup → Back up now** (saves favorites, playlists, listening history, EQ presets, and preferences — and remember your backup passphrase if enabled). Then **uninstall the `debug` app**, download and install `AURALIS_v*-release.apk`, and tap **Restore from cloud** under **Settings → Cloud Backup**.

**Requirements**: Android 10 (API 29) or later. USB bit-perfect needs Android 14 (API 34) or later and a compatible USB DAC.

### First run

1. Grant audio access; AURALIS starts scanning your library. `.dsf` / `.dff` files are not indexed by Android, so enable "All files access" in Settings → Library, or use manual import or "Open with" from a file manager
2. To use bit-perfect, turn it on in Settings → Audio Quality and plug in a USB DAC; the Audio Chain Self-Check card shows what the device supports
3. For lyrics floating over other apps, grant the "Display over other apps" permission

<br>

## How it works

```mermaid
flowchart LR
    subgraph UI
        A[Jetpack Compose]
    end
    subgraph Playback
        B[PlaybackService<br/>Media3 ExoPlayer · Offload]
        C[DsdExtractor / DsdDecoder<br/>FIR decimation · DoP v1.1]
        D2[AudioMixerAttributes<br/>Bit-perfect]
    end
    subgraph Data
        D[(Room)]
        E[jaudiotagger<br/>DsdParser · MediaExtractor]
    end
    subgraph Network
        F[Cover / lyrics<br/>OkHttp]
        G[LAN · Nearby<br/>NanoHTTPD]
        H[Google Drive]
    end
    A --> B --> D2
    B --> C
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
| UI | Jetpack Compose, Material 3, Glance, AGSL RuntimeShader |
| Playback | AndroidX Media3 1.10 (ExoPlayer, Session) |
| Audio parsing | jaudiotagger, DsdParser (.dsf/.dff), CueSheetParser (.cue), MediaExtractor, MediaMetadataRetriever |
| Storage | Room (Incremental Migrations), DataStore |
| Concurrency | Kotlin Coroutines, Flow |
| Networking | OkHttp, Gson, NanoHTTPD, Nearby Connections |
| Signal processing | FIR decimation · DoP v1.1 · K-weighted LUFS (-18 LUFS) · 2048-point FFT with Hann window |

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
<summary><b>My USB-C dongle / DAC says Bit-Perfect is unsupported</b></summary>

<br>

- Check that your phone runs Android 14 (API 34) or later
- Most standard USB-C headphone dongles (`TYPE_USB_HEADSET`) and some phone USB HALs do not expose `MIXER_BEHAVIOR_BIT_PERFECT` endpoints, so `getSupportedMixerAttributes()` returns an empty list. Seeing "unsupported spec" in that case is normal, and playback continues through standard USB audio output
- Check **Settings → Audio Quality → Audio Chain Self-Check** to see the exact Bit-Perfect profiles reported by your connected USB device

</details>

<details>
<summary><b>Why aren't my .dsf / .dff files showing up in library scans?</b></summary>

<br>

Android's `MediaStore` does not index `.dsf` / `.dff` files as audio by default. Enable **"All files access"** (Android 11+) in **Settings → Library** and rescan, or use the manual **"Import audio / DSD files"** picker / **"Open With → Auralis"** from your file manager.

</details>

<details>
<summary><b>Is it not bit-perfect in other players?</b></summary>

<br>

It depends on whether the player asks the system for it. Android 14 provides the API but each app has to call it; a player on the default path still goes through the system mixer.

</details>

<details>
<summary><b>Why isn't my DSD file using DoP?</b></summary>

<br>

DoP needs bit-perfect to be active and the DAC to support the matching rate (176.4 kHz for DSD64, 352.8 kHz for DSD128). Otherwise it converts to 24-bit PCM. The "DSD path" line in the UI shows which one is in use.

</details>

<details>
<summary><b>Can hardware offload and bit-perfect run together?</b></summary>

<br>

No; turning one on turns the other off. Offload is for saving power and only works for formats the chip supports, while bit-perfect is about not touching the data.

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
<summary><b>Will updates wipe my library data?</b></summary>

<br>

No. `AppDatabase` now uses explicit incremental Room migrations rather than destructive migration, preserving your favorites, playlists, listening history, and EQ presets across app upgrades. Google Drive backup is still recommended before moving devices.

</details>

<br>

## Permissions & Privacy Transparency

AURALIS ships with zero analytics SDKs, zero ads, and **no `RECORD_AUDIO` microphone permission** (spectrum & rhythm visualization reads ExoPlayer's internal PCM stream directly). All core playback, 64-bit DSP EQ, and metadata indexing run strictly on-device:

| Permission | Purpose | If not granted / unused |
|---|---|---|
| `READ_MEDIA_AUDIO` / `READ_EXTERNAL_STORAGE` | Scan & play local audio files and embedded tags | Single tracks can still open via system file picker |
| `MANAGE_EXTERNAL_STORAGE` | Optional: sidecar `.lrc` lyric read/write, CUE sheets & DSD512 native handles | Local playback works normally without it |
| `POST_NOTIFICATIONS` / Foreground Service | Lock-screen/notification media controls and reliable background playback | Notification UI only |
| `INTERNET` / Wi-Fi Multicast | Used strictly when enabling online lyrics/covers, WebDAV/SMB/Subsonic NAS sources, DLNA, Listen Together, LAN transfer, or Google Drive backup | Local playback works offline |
| `NEARBY_WIFI_DEVICES` / `BLUETOOTH*` | Used only when using Nearby Share peer discovery (`neverForLocation`; Android 12 and below require legacy location permission for peer scans) | GPS location is never collected |
| `SYSTEM_ALERT_WINDOW` | Optional: requested only when manually enabling Floating Desktop Lyrics | Not requested otherwise |
| `REQUEST_INSTALL_PACKAGES` | Invoked only when you manually tap install on an in-app GitHub Release APK download | Optional |
| `NFC` | Used solely inside the Share Sheet to emulate an NDEF track card or write blank NTAG music stickers | Optional; installs fine without NFC |

## USB DAC compatibility reports

Use **Settings → Audio Quality → Audio Chain Self-Check → Copy report** to export your real-device USB DAC capabilities, Bit-Perfect profiles, and DoP behavior, and submit a report via the [USB DAC Compatibility Issue template](https://github.com/Rueded/AURALIS/issues/new/choose).

## Known limitations

- Bit-perfect depends on Android 14+ APIs and a USB DAC with bit-perfect endpoints; older Android versions and typical USB headphone dongles use standard USB audio output
- Bit-perfect is currently requested for stereo only; multichannel content is out of scope
- DSD: DST-compressed DFF is not supported; DoP needs a DAC that supports the matching rate, otherwise it converts to PCM; the PCM path is real-time filtering, not native DSD output
- With hardware offload on the DSP, the equalizer, speed, crossfade and spectrum may not work
- The lossless check is a heuristic estimate
- Cover art and lyrics rely on unofficial third-party endpoints

## Contributing

Issues and pull requests are welcome. When reporting a bug, include the device model, Android version, the file format involved, and whether bit-perfect was on.

## Copyright notice

Album art, track titles and lyrics shown in the screenshots belong to their respective rights holders. They appear only to demonstrate the app's interface and features, and imply no affiliation, endorsement or license. This repository contains no audio files. If a rights holder objects, please open an [Issue](https://github.com/Rueded/AURALIS/issues) and the material will be removed promptly.

## License

[GPL-3.0](LICENSE)

## Acknowledgements

[AndroidX Media3](https://github.com/androidx/media) · [jaudiotagger](https://github.com/ijabz/jaudiotagger) · [NanoHTTPD](https://github.com/NanoHttpd/nanohttpd) · [LRCLIB](https://lrclib.net)
