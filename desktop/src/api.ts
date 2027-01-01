import { convertFileSrc, invoke } from "@tauri-apps/api/core";
import { listen, type UnlistenFn } from "@tauri-apps/api/event";
import { getCurrentWindow } from "@tauri-apps/api/window";
import { open, save } from "@tauri-apps/plugin-dialog";
import type {
  AudioEngineSettings,
  AudioOutputDevice,
  BootstrapPayload,
  CloudRelayConfig,
  ConnectOverview,
  ConnectPeer,
  DspConfig,
  LyricsResult,
  PlaybackSnapshot,
  Playlist,
  RemoteStatusDto,
  RemoteTrackDto,
  ReplayGainScanProgress,
  ScanProgressPayload,
  SpekAnalysisResult,
  SpectrumFrame,
  Track,
} from "./types";

export function coverUrl(path?: string | null): string | null {
  if (!path) return null;
  try {
    return convertFileSrc(path);
  } catch {
    return null;
  }
}

export function formatTime(ms: number): string {
  const totalSec = Math.max(0, Math.floor(ms / 1000));
  const mins = Math.floor(totalSec / 60);
  const secs = totalSec % 60;
  return `${mins}:${secs.toString().padStart(2, "0")}`;
}

export function formatSampleRate(hz: number): string {
  if (!hz) return "—";
  if (hz >= 1000) {
    const khz = hz / 1000;
    return Number.isInteger(khz) ? `${khz}.0 kHz` : `${khz.toFixed(1)} kHz`;
  }
  return `${hz} Hz`;
}

export type AudioLevelId =
  | "DSD"
  | "DXD"
  | "MASTER"
  | "HI_RES_PLUS"
  | "HI_RES"
  | "CD"
  | "SQ"
  | "LOSSLESS"
  | "HQ"
  | "STANDARD"
  | "LQ";

export interface AudioQualityTier {
  id: AudioLevelId;
  label: string;
  color: string;
  rank: number;
  isLosslessOrAbove: boolean;
}

/**
 * 1:1 Port of AURALIS Android v16.1 AudioLevel (AudioCache.kt):
 * Full 11-tier audiophile classification with hand-tuned jewel/metallic palette.
 */
export const AUDIO_QUALITY_TIERS: Record<AudioLevelId, AudioQualityTier> = {
  DSD: { id: "DSD", label: "DSD", color: "#F4C44E", rank: 11, isLosslessOrAbove: true },
  DXD: { id: "DXD", label: "DXD", color: "#38BDF8", rank: 10, isLosslessOrAbove: true },
  MASTER: { id: "MASTER", label: "Master", color: "#FF5A26", rank: 9, isLosslessOrAbove: true },
  HI_RES_PLUS: { id: "HI_RES_PLUS", label: "Hi-Res+", color: "#F59E0B", rank: 8, isLosslessOrAbove: true },
  HI_RES: { id: "HI_RES", label: "Hi-Res", color: "#FBBF24", rank: 7, isLosslessOrAbove: true },
  CD: { id: "CD", label: "CD", color: "#2DD4BF", rank: 6, isLosslessOrAbove: true },
  SQ: { id: "SQ", label: "Studio", color: "#A78BFA", rank: 5, isLosslessOrAbove: true },
  LOSSLESS: { id: "LOSSLESS", label: "Lossless", color: "#C084FC", rank: 4, isLosslessOrAbove: true },
  HQ: { id: "HQ", label: "HQ", color: "#4ADE80", rank: 3, isLosslessOrAbove: false },
  STANDARD: { id: "STANDARD", label: "Standard", color: "#94A3B8", rank: 2, isLosslessOrAbove: false },
  LQ: { id: "LQ", label: "LQ", color: "#A1887F", rank: 1, isLosslessOrAbove: false },
};

export function isLossless(track: Track): boolean {
  return ["FLAC", "WAV", "ALAC", "AIFF", "AIF", "APE", "DSF", "DFF", "WV", "PCM"].includes(
    track.format.toUpperCase()
  );
}

export function getAudioQualityTier(track: Track): AudioQualityTier {
  const fmt = track.format.toUpperCase();
  const sr = track.sampleRate || 0;
  const bd = track.bitDepth || 0;
  const br = track.bitRateKbps || 0;
  const ll = isLossless(track);

  if (fmt.includes("DSF") || fmt.includes("DFF") || fmt.includes("DSD")) return AUDIO_QUALITY_TIERS.DSD;
  if (bd >= 24 && sr >= 352800) return AUDIO_QUALITY_TIERS.DXD;
  if (bd >= 24 && sr >= 192000) return AUDIO_QUALITY_TIERS.MASTER;
  if (bd >= 24 && sr >= 96000) return AUDIO_QUALITY_TIERS.HI_RES_PLUS;
  if ((bd >= 24 && sr >= 44100) || (bd === 16 && sr >= 96000)) return AUDIO_QUALITY_TIERS.HI_RES;
  if (ll && sr === 44100 && bd <= 16) return AUDIO_QUALITY_TIERS.CD;
  if (ll && bd <= 16 && sr > 44100 && sr <= 48000) return AUDIO_QUALITY_TIERS.SQ;
  if (ll) return AUDIO_QUALITY_TIERS.LOSSLESS;
  if (br >= 320) return AUDIO_QUALITY_TIERS.HQ;
  if (br > 0 && br < 128) return AUDIO_QUALITY_TIERS.LQ;
  return AUDIO_QUALITY_TIERS.STANDARD;
}

export function isHiRes(track: Track): boolean {
  return getAudioQualityTier(track).rank >= AUDIO_QUALITY_TIERS.HI_RES.rank;
}

export function formatSpecPill(track: Track): string {
  const tier = getAudioQualityTier(track);
  const sr =
    track.sampleRate >= 1000
      ? `${(track.sampleRate / 1000).toFixed(track.sampleRate % 1000 === 0 ? 0 : 1)}kHz`
      : "";
  const bd = track.bitDepth >= 16 ? `${track.bitDepth}bit` : track.bitRateKbps > 0 ? `${track.bitRateKbps}kbps` : "";
  return [tier.label, bd && sr ? `${bd} / ${sr}` : sr || bd].filter(Boolean).join(" · ");
}

export const api = {
  getBootstrap: () => invoke<BootstrapPayload>("get_bootstrap"),
  scanLibrary: (addFolders?: string[]) =>
    invoke<Track[]>("scan_library", { addFolders: addFolders ?? null }),
  removeMusicFolder: (folder: string) =>
    invoke<Track[]>("remove_music_folder", { folder }),
  showInFolder: (path: string) => invoke<void>("show_in_folder", { path }),
  onScanProgress: (cb: (p: ScanProgressPayload) => void): Promise<UnlistenFn> =>
    listen<ScanProgressPayload>("scan-progress", (e) => cb(e.payload)),
  onLibraryUpdated: (cb: (tracks: Track[]) => void): Promise<UnlistenFn> =>
    listen<Track[]>("library-updated", (e) => cb(e.payload)),
  onDragDropFiles: (
    cb: (ev: { type: "over" | "drop" | "leave"; paths: string[] }) => void
  ): Promise<UnlistenFn> =>
    getCurrentWindow().onDragDropEvent((event) => {
      if (event.payload.type === "over" || event.payload.type === "enter") {
        cb({ type: "over", paths: [] });
      } else if (event.payload.type === "drop") {
        cb({ type: "drop", paths: event.payload.paths });
      } else {
        cb({ type: "leave", paths: [] });
      }
    }),
  pickMusicFolder: async (): Promise<string | null> => {
    const selected = await open({
      directory: true,
      multiple: false,
      title: "Select Music Folder",
    });
    return typeof selected === "string" ? selected : null;
  },
  getPlaybackSnapshot: () => invoke<PlaybackSnapshot>("get_playback_snapshot"),
  getSpectrumFrame: () => invoke<SpectrumFrame>("get_spectrum_frame"),
  getQueue: () => invoke<Track[]>("get_queue"),
  playTracks: (trackIds: string[], startIndex: number) =>
    invoke<PlaybackSnapshot>("play_tracks", { trackIds, startIndex }),
  playQueueIndex: (index: number) =>
    invoke<PlaybackSnapshot>("play_queue_index", { index }),
  queuePlayNext: (trackId: string) =>
    invoke<Track[]>("queue_play_next", { trackId }),
  removeQueueItem: (index: number) =>
    invoke<Track[]>("remove_queue_item", { index }),
  togglePlayPause: () => invoke<PlaybackSnapshot>("toggle_play_pause"),
  nextTrack: () => invoke<PlaybackSnapshot>("next_track"),
  prevTrack: () => invoke<PlaybackSnapshot>("prev_track"),
  seekTo: (positionMs: number) => invoke<void>("seek_to", { positionMs }),
  setVolume: (volume: number) => invoke<void>("set_volume", { volume }),
  setMuted: (muted: boolean) => invoke<void>("set_muted", { muted }),
  toggleShuffle: () => invoke<boolean>("toggle_shuffle"),
  cycleRepeat: () => invoke<number>("cycle_repeat"),
  toggleFavorite: (trackId: string) =>
    invoke<boolean>("toggle_favorite", { trackId }),
  createPlaylist: (name: string) => invoke<Playlist>("create_playlist", { name }),
  addToPlaylist: (playlistId: string, trackId: string) =>
    invoke<Playlist[]>("add_to_playlist", { playlistId, trackId }),
  removeFromPlaylist: (playlistId: string, trackId: string) =>
    invoke<Playlist[]>("remove_from_playlist", { playlistId, trackId }),
  deletePlaylist: (playlistId: string) =>
    invoke<Playlist[]>("delete_playlist", { playlistId }),
  listOutputDevices: () => invoke<AudioOutputDevice[]>("list_output_devices"),
  setOutputDevice: (deviceId: string | null) =>
    invoke<PlaybackSnapshot>("set_output_device", { deviceId }),
  setExclusiveMode: (exclusive: boolean) =>
    invoke<PlaybackSnapshot>("set_exclusive_mode", { exclusive }),
  updateAudioEngineSettings: (settings: AudioEngineSettings) =>
    invoke<PlaybackSnapshot>("update_audio_engine_settings", { settings }),
  setAbLoop: (aMs: number | null, bMs: number | null) =>
    invoke<PlaybackSnapshot>("set_ab_loop", { aMs, bMs }),
  setSleepTimer: (minutes: number | null) =>
    invoke<PlaybackSnapshot>("set_sleep_timer", { minutes }),
  scanLibraryReplayGain: (forceRescan = false) =>
    invoke<Track[]>("scan_library_replay_gain", { forceRescan }),
  onReplayGainProgress: (cb: (p: ReplayGainScanProgress) => void): Promise<UnlistenFn> =>
    listen<ReplayGainScanProgress>("replaygain-progress", (e) => cb(e.payload)),
  analyzeSpek: (trackId: string, maxDisplayHz?: number) =>
    invoke<SpekAnalysisResult>("analyze_spek", { trackId, maxDisplayHz: maxDisplayHz ?? null }),
  exportSpekPng: async (srcPngPath: string, suggestedName: string): Promise<boolean> => {
    const dest = await save({
      defaultPath: suggestedName,
      filters: [{ name: "PNG Image", extensions: ["png"] }],
      title: "Export Spek Spectrogram PNG",
    });
    if (!dest) return false;
    await invoke<void>("export_spek_png", { srcPngPath, destPath: dest });
    return true;
  },
  previewDspConfig: (config: DspConfig) =>
    invoke<void>("preview_dsp_config", { config }),
  updateDspConfig: (config: DspConfig) =>
    invoke<number>("update_dsp_config", { config }),
  computeDspClipFix: (config: DspConfig) =>
    invoke<number>("compute_dsp_clip_fix", { config }),
  saveUiPrefs: (prefs: {
    seekbarStyle?: string;
    playerVisualMode?: string;
    language?: string;
    deviceName?: string;
  }) => invoke<void>("save_ui_prefs", prefs),
  fetchLyrics: (trackId: string) =>
    invoke<LyricsResult>("fetch_lyrics", { trackId }),
  getConnectOverview: () => invoke<ConnectOverview>("get_connect_overview"),
  respondPairRequest: (requestId: string, approve: boolean) =>
    invoke<ConnectOverview>("respond_pair_request", { requestId, approve }),
  pairLanDevice: (host: string, port: number, pin: string) =>
    invoke<ConnectPeer>("pair_lan_device", { host, port, pin }),
  updateCloudRelayConfig: (config: CloudRelayConfig) =>
    invoke<ConnectOverview>("update_cloud_relay_config", { config }),
  importCloudRelayShareCode: (shareCode: string) =>
    invoke<ConnectOverview>("import_cloud_relay_share_code", { shareCode }),
  exportCloudRelayShareCode: () =>
    invoke<string>("export_cloud_relay_share_code"),
  testCloudRelay: (url: string) => invoke<string>("test_cloud_relay", { url }),
  getRemotePeerStatus: (deviceId: string) =>
    invoke<RemoteStatusDto>("get_remote_peer_status", { deviceId }),
  getRemotePeerLibrary: (deviceId: string, query: string) =>
    invoke<RemoteTrackDto[]>("get_remote_peer_library", { deviceId, query }),
  sendRemotePeerCommand: (deviceId: string, command: Record<string, unknown>) =>
    invoke<boolean>("send_remote_peer_command", { deviceId, command }),
  windowMinimize: () => getCurrentWindow().minimize(),
  windowToggleMaximize: () => getCurrentWindow().toggleMaximize(),
  windowClose: () => getCurrentWindow().close(),
  windowIsFullscreen: () => getCurrentWindow().isFullscreen(),
  windowSetFullscreen: (fs: boolean) => getCurrentWindow().setFullscreen(fs),
  windowToggleFullscreen: async () => {
    const win = getCurrentWindow();
    const cur = await win.isFullscreen();
    await win.setFullscreen(!cur);
    return !cur;
  },
};
