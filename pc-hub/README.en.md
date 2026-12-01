# AURALIS PC Sync & ReplayGain Hub (`pc-hub`)

[简体中文](README.md) &nbsp;|&nbsp; [English](README.en.md)

**AURALIS PC Hub** (`AuralisHub-win64.exe`) is the Windows desktop companion service for **AURALIS for Android** (it is not a standalone Windows music player). It watches your PC music folders, writes standard ReplayGain loudness tags, and serves tracks and `.lrc` lyrics over a fast LAN HTTP server for incremental phone sync.

- **Automated EBU R128 ReplayGain**: Watches configured music folders (`FLAC / MP3 / M4A / OGG / OPUS / WAV / AIFF`), measures integrated loudness and true peak via FFmpeg, and writes standard ReplayGain tags (**metadata only — never re-encodes or alters original audio**). Pair it with ReplayGain / Volume Normalization in the Android app.
- **High-Throughput LAN Sync Server**: Powered by multi-threaded Waitress WSGI, 256 KB streaming reads, and HTTP `Range` support (default port `5000`), allowing the phone to diff existing files and pull only missing tracks and `.lrc` lyrics concurrently.
- **Bilingual Web Console (EN / ZH)**: Opens automatically in your browser on launch with a native folder picker, reference loudness control (default `-18.0 LUFS`), manual rescan/organize triggers, and live queue logs.

> **Distribution Notice**: This repository and GitHub Release builds **do not bundle** `ffmpeg.exe` or any third-party audio conversion tools.

---

## Quick Start (Recommended for End Users)

### 1. Download
Download and unzip `AuralisHub-win64.zip` (contains `AuralisHub-win64.exe` and `Setup.bat`) from the repository's [**GitHub Releases**](https://github.com/Rueded/AURALIS/releases) page (no Python installation required).

### 2. Set Up FFmpeg (Required for EBU R128 Analysis — Choose One)
- **Option A (Simplest · Terminal)**: Run in PowerShell or Command Prompt:
  ```powershell
  winget install Gyan.FFmpeg
  ```
  Restart `AuralisHub-win64.exe` once finished; it will detect `ffmpeg` automatically from system `PATH` (verify with `where ffmpeg`).
- **Option B (One-Click Helper)**: Place [`Setup.bat`](Setup.bat) next to `AuralisHub-win64.exe` and double-click it. It downloads FFmpeg Release Essentials from Gyan.dev into `tools\ffmpeg\bin\`, then launches the Hub.
- **Option C (Manual)**: Download a Windows build from [ffmpeg.org](https://ffmpeg.org/download.html) or [gyan.dev/ffmpeg/builds](https://www.gyan.dev/ffmpeg/builds/) and place `ffmpeg.exe` in any of these paths:
  ```text
  <folder containing AuralisHub-win64.exe>\
  ├─ AuralisHub-win64.exe
  └─ tools\
     └─ ffmpeg\
        └─ bin\
           ├─ ffmpeg.exe
           └─ ffprobe.exe   (optional)
  ```
  > Note: Placing `ffmpeg.exe` directly in `tools\ffmpeg.exe` or next to `AuralisHub-win64.exe` is also detected automatically.

### 3. Launch on PC & Connect from Android
1. Ensure your PC and Android phone are on the **same local network (Wi-Fi)** and allow `AuralisHub-win64.exe` (port `5000`) through Windows Defender Firewall.
2. Double-click `AuralisHub-win64.exe`. When the Web Console opens in your browser:
   - Add the music folder(s) you want to sync;
   - Note the **LAN IP** shown at the top of the page (e.g., `192.168.1.25`).
3. On Android, open **AURALIS → Settings → Connectivity & Sync**:
   - Choose your **Sync Save Folder**;
   - Enter your PC's **LAN IP**;
   - Once both are configured, enable **"Show PC sync shortcut on Home"** to reveal the one-tap incremental sync button in the Home top bar.

> **Privacy Note**: On first launch, the Hub writes `config.json` and `date_added_index.json` next to the executable. Do not share your personal `config.json` with others, as it stores absolute folder paths from your machine.

---

## Optional: Fast & Stable Sync over USB + ADB

If Wi-Fi speeds fluctuate or your router enforces AP/client isolation, you can tunnel port `5000` over a USB cable using ADB:

1. Install [Android SDK Platform-Tools](https://developer.android.com/tools/releases/platform-tools) (includes `adb.exe`) on your PC.
2. Enable **Developer options** and **USB debugging** on your Android device, plug in via USB, and accept the authorization prompt.
3. Run in a terminal:
   ```bat
   adb reverse tcp:5000 tcp:5000
   ```
4. In Android **AURALIS → Settings → Connectivity & Sync**, set the PC IP to `127.0.0.1` and sync normally over USB. When done, you can clear the tunnel with `adb reverse --remove tcp:5000`.

---

## Optional: external preprocessing tool

This repository and its releases do not include any third-party conversion tool. If your library is in standard formats (`FLAC / MP3 / M4A / OGG / OPUS / WAV / AIFF`) you do not need this; ReplayGain and transfer work as is.

If you want to run your own external tool on files before tagging, point to its executable under "Optional extension" in the web console. Only process files you have the right to use, and follow that tool's license.


---

## Run from Source / Build `.exe` Locally

Requires **Python 3.10+** (Python 3.11 recommended on Windows):

```powershell
cd pc-hub
pip install -r requirements.txt
python auralis_hub.py
```

To build the single-file `AuralisHub-win64.exe` locally, run:

```powershell
pc-hub\build_exe.bat
```

The built binary is written to `pc-hub\dist\AuralisHub-win64.exe`. Tagged releases (`v*`) or workflow dispatches also build and attach it automatically via [`.github/workflows/pc-hub.yml`](../.github/workflows/pc-hub.yml).

---

## Troubleshooting

- **FFmpeg not detected**: Run `where ffmpeg` in Command Prompt to check `PATH`, or use `Setup.bat` / place `ffmpeg.exe` under `tools\ffmpeg\bin\`, then restart the Hub.
- **Phone cannot reach PC IP**: Verify both devices are not on a guest network with AP isolation, allow inbound TCP port `5000` in Windows Firewall, or use the USB + ADB method (`127.0.0.1`) above.
- **Synced tracks do not show up on phone**: Check that the configured **Sync Save Folder** in AURALIS Settings is inside a scanned media directory and trigger a library rescan in AURALIS.
