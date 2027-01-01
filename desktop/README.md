# AURALIS Desktop

Flagship audiophile music player for **Windows** and **macOS**, built with **Tauri 2 (Rust + React/TypeScript)** featuring native OS vibrancy (Windows 11 Mica/Acrylic & macOS HudWindow), **WASAPI Exclusive Bit-Perfect** output, a **64-bit Vicanek Matched Biquad DSP Studio**, real-time Pre+Post FFT RTA, and seamless bidirectional **AURALIS Connect (LAN + Cloud Relay AES-256-GCM)** interop with AURALIS Android.

## Highlights

- **True WASAPI Exclusive Bit-Perfect (Windows)**: Bypasses Windows Audio Engine mixer and locks USB DACs to the track's native sample rate and bit depth (automatic graceful fallback to WASAPI Shared when exclusive access is unavailable).
- **64-bit Vicanek Pro DSP Studio**: 10-Band Graphic & N-Band Parametric EQ (zero Nyquist cramping), A/B slot comparison, curated presets, automatic mathematical Clip Fix preamp, BS2B Headphone Crossfeed, L/R Channel Balance, Mono Mix, and live 48-bin Pre+Post FFT RTA.
- **Flagship Liquid Glass UI/UX**: Adaptive album-art fluid aurora backdrop, collapsible sidebar, Album/Artist/Folder/Playlist views, Right Context Inspector (Synced Lyrics / Queue / Signal Path Topology + Live L/R VU meter), 3-mode Seekbar (Full-Track Real Waveform / Live FFT / Minimal Line), and Fullscreen Immersive Stage with Cover/Vinyl toggle & cinema depth-of-field lyrics.
- **AURALIS Connect (LAN + Cloud Relay)**: Auto-discovers Android devices on `_auralis._tcp.local.`, supports 6-digit PIN and One-Tap screen approval pairing, and imports `auralis-relay://v1?...` share codes for E2E encrypted remote control over 5G/WAN.

## Development & Building

```powershell
cd desktop
npm.cmd install
npm.cmd run tauri dev
```

Build a production Windows `.msi` / `.exe` installer:

```powershell
cd desktop
npm.cmd run tauri build
```

macOS `.dmg` builds (Apple Silicon & Intel) are built automatically via [`.github/workflows/desktop-release.yml`](../.github/workflows/desktop-release.yml).
