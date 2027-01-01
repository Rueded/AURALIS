export interface Track {
  id: string;
  path: string;
  fileName: string;
  folder: string;
  title: string;
  artist: string;
  album: string;
  albumArtist: string;
  trackNumber?: number | null;
  year?: number | null;
  genre: string;
  durationMs: number;
  format: string;
  sampleRate: number;
  bitDepth: number;
  bitRateKbps: number;
  channels: number;
  fileSize: number;
  dateModified: number;
  coverPath?: string | null;
  accentHex: string;
  accentSecondaryHex: string;
  isFavorite: boolean;
  playCount: number;
  cueStartMs?: number | null;
  cueEndMs?: number | null;
  cueSourcePath?: string | null;
  replayGainDb?: number | null;
  replayGainPeak?: number | null;
  albumGainDb?: number | null;
  albumPeak?: number | null;
  dsdRateLabel?: string | null;
}

export interface Playlist {
  id: string;
  name: string;
  trackIds: string[];
  createdAt: number;
}

export interface AudioOutputDevice {
  id: string;
  name: string;
  isDefault: boolean;
  supportsExclusive: boolean;
  backend: string;
}

export interface SignalPathInfo {
  sourceFormat: string;
  sourceSampleRate: number;
  sourceBitDepth: number;
  sourceChannels: number;
  sourceBitrateKbps: number;
  dspStage: string;
  outputDevice: string;
  outputMode: string;
  outputSampleRate: number;
  outputBitDepth: number;
  isBitPerfect: boolean;
  qualityTier: string;
}

export interface PlaybackSnapshot {
  currentTrack: Track | null;
  isPlaying: boolean;
  positionMs: number;
  durationMs: number;
  volume: number;
  muted: boolean;
  shuffle: boolean;
  repeatMode: number; // 0 off, 1 all, 2 one
  queueIndex: number;
  queueSize: number;
  exclusiveMode: boolean;
  selectedDeviceId: string | null;
  signalPath: SignalPathInfo;
  waveformPeaks: number[];
  lastError: string | null;
  engineSettings?: AudioEngineSettings;
  sleepTimerRemainingSec?: number | null;
  abLoopAMs?: number | null;
  abLoopBMs?: number | null;
  asioDrivers?: string[];
}

export interface AudioEngineSettings {
  gaplessEnabled: boolean;
  crossfadeMs: number;
  resamplerMode: "auto" | "sinc64" | "upsample2x" | "upsample4x";
  dsdMode: "dop_auto" | "pcm_fir64";
  replayGainMode: "off" | "track" | "album";
  replayGainPreampDb: number;
  replayGainPreventClipping: boolean;
  playbackSpeed: number;
  pitchSemitones: number;
  tuning432hz: boolean;
  skipSilence: boolean;
  perDeviceVolumeMemory: boolean;
}

export interface ReplayGainScanProgress {
  processed: number;
  total: number;
  updated: number;
  currentTitle: string;
  done: boolean;
}

export interface SpekAnalysisResult {
  trackId: string;
  imagePath: string;
  width: number;
  height: number;
  sampleRate: number;
  nyquistHz: number;
  maxDisplayHz: number;
  durationMs: number;
  cutoffHz: number;
  verdict: string;
  verdictDetails: string;
  level: number; // 0 = clean, 1 = caution, 2 = suspected transcode
  isLosslessFormat: boolean;
  dbGridCols: number;
  dbGridRows: number;
  dbGrid: number[];
}

export type EqFilterType = "peaking" | "low_shelf" | "high_shelf";

export interface EqBand {
  id: string;
  freqHz: number;
  gainDb: number;
  q: number;
  filterType: EqFilterType;
  enabled: boolean;
}

export interface DspConfig {
  enabled: boolean;
  mode: "graphic10" | "parametric";
  activeSlot: "A" | "B";
  preampDb: number;
  channelBalance: number;
  monoMix: boolean;
  crossfeedEnabled: boolean;
  crossfeedLevel: number;
  bands: EqBand[];
  slotBBands: EqBand[];
  slotBPreampDb: number;
  activePreset: string;
}

export interface SpectrumFrame {
  preBins: number[];
  postBins: number[];
  peakL: number;
  peakR: number;
  isPlaying: boolean;
}

export interface LyricLine {
  timeMs: number;
  text: string;
  translation?: string | null;
}

export interface LyricsResult {
  trackId: string;
  source: string;
  synced: boolean;
  lines: LyricLine[];
}

export interface ConnectPeer {
  deviceId: string;
  deviceName: string;
  host: string;
  port: number;
  transport: "lan" | "cloud";
  paired: boolean;
  reachable: boolean;
  hostingRoom: boolean;
  authToken: string;
}

export interface CloudRelayConfig {
  enabled: boolean;
  url: string;
  secret: string;
}

export interface IncomingPairPopup {
  requestId: string;
  requesterDeviceId: string;
  requesterName: string;
  verifyCode: string;
  requesterIp: string;
  requesterPort: number;
  requesterToken: string;
}

export interface ConnectOverview {
  deviceId: string;
  deviceName: string;
  localIp: string;
  lanPort: number;
  pairingPin: string;
  cloudState: string;
  cloudError: string | null;
  cloudConfig: CloudRelayConfig;
  peers: ConnectPeer[];
  pendingPairRequest: IncomingPairPopup | null;
}

export interface RemoteStatusDto {
  deviceName: string;
  title: string;
  artist: string;
  album: string;
  fileName: string;
  isPlaying: boolean;
  positionMs: number;
  durationMs: number;
  volumePct: number;
  shuffleMode: boolean;
  repeatMode: number;
  queueIndex: number;
  queueSize: number;
  format: string;
  sampleRate: number;
  bitDepth: number;
  coverB64: string | null;
}

export interface RemoteTrackDto {
  title: string;
  artist: string;
  album: string;
  fileName: string;
  durationMs: number;
  streamKey: string;
  format: string;
  sampleRate: number;
  bitDepth: number;
  queueIndex: number;
}

export interface BootstrapPayload {
  tracks: Track[];
  playlists: Playlist[];
  musicFolders: string[];
  playback: PlaybackSnapshot;
  dsp: DspConfig;
  outputDevices: AudioOutputDevice[];
  connect: ConnectOverview;
  seekbarStyle: "waveform" | "fft" | "minimal";
  playerVisualMode: "cover" | "vinyl";
  language: "en" | "zh";
}

export interface ScanProgressPayload {
  phase: "discovering" | "indexing" | "done";
  scanned: number;
  total: number;
  currentFile: string;
}

export type NavSection =
  | "home"
  | "songs"
  | "favorites"
  | "albums"
  | "artists"
  | "folders"
  | "dsp"
  | "connect"
  | "settings"
  | `playlist:${string}`;

export type InspectorTab = "queue" | "lyrics" | "signal";
