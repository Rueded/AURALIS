use serde::{Deserialize, Serialize};

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Track {
    pub id: String,
    pub path: String,
    pub file_name: String,
    pub folder: String,
    pub title: String,
    pub artist: String,
    pub album: String,
    pub album_artist: String,
    pub track_number: Option<u32>,
    pub year: Option<u32>,
    pub genre: String,
    pub duration_ms: u64,
    pub format: String,
    pub sample_rate: u32,
    pub bit_depth: u32,
    pub bit_rate_kbps: u32,
    pub channels: u16,
    pub file_size: u64,
    pub date_modified: u64,
    pub cover_path: Option<String>,
    pub accent_hex: String,
    pub accent_secondary_hex: String,
    pub is_favorite: bool,
    pub play_count: u32,
    #[serde(default)]
    pub cue_start_ms: Option<u64>,
    #[serde(default)]
    pub cue_end_ms: Option<u64>,
    #[serde(default)]
    pub cue_source_path: Option<String>,
    #[serde(default)]
    pub replay_gain_db: Option<f32>,
    #[serde(default)]
    pub replay_gain_peak: Option<f32>,
    #[serde(default)]
    pub album_gain_db: Option<f32>,
    #[serde(default)]
    pub album_peak: Option<f32>,
    #[serde(default)]
    pub dsd_rate_label: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Playlist {
    pub id: String,
    pub name: String,
    pub track_ids: Vec<String>,
    pub created_at: u64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AudioOutputDevice {
    pub id: String,
    pub name: String,
    pub is_default: bool,
    pub supports_exclusive: bool,
    pub backend: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SignalPathInfo {
    pub source_format: String,
    pub source_sample_rate: u32,
    pub source_bit_depth: u32,
    pub source_channels: u16,
    pub source_bitrate_kbps: u32,
    pub dsp_stage: String,
    pub output_device: String,
    pub output_mode: String,
    pub output_sample_rate: u32,
    pub output_bit_depth: u32,
    pub is_bit_perfect: bool,
    pub quality_tier: String,
}

impl Default for SignalPathInfo {
    fn default() -> Self {
        Self {
            source_format: "IDLE".into(),
            source_sample_rate: 0,
            source_bit_depth: 0,
            source_channels: 2,
            source_bitrate_kbps: 0,
            dsp_stage: "Bypass".into(),
            output_device: "System Default".into(),
            output_mode: "WASAPI Shared".into(),
            output_sample_rate: 48000,
            output_bit_depth: 32,
            is_bit_perfect: false,
            quality_tier: "STD".into(),
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum RepeatMode {
    Off = 0,
    All = 1,
    One = 2,
}

impl RepeatMode {
    pub fn as_u8(self) -> u8 {
        match self {
            Self::Off => 0,
            Self::All => 1,
            Self::One => 2,
        }
    }
    pub fn next(self) -> Self {
        match self {
            Self::Off => Self::All,
            Self::All => Self::One,
            Self::One => Self::Off,
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PlaybackSnapshot {
    pub current_track: Option<Track>,
    pub is_playing: bool,
    pub position_ms: u64,
    pub duration_ms: u64,
    pub volume: f32,
    pub muted: bool,
    pub shuffle: bool,
    pub repeat_mode: u8,
    pub queue_index: usize,
    pub queue_size: usize,
    pub exclusive_mode: bool,
    pub selected_device_id: Option<String>,
    pub signal_path: SignalPathInfo,
    pub waveform_peaks: Vec<f32>,
    pub last_error: Option<String>,
    #[serde(default)]
    pub engine_settings: AudioEngineSettings,
    #[serde(default)]
    pub sleep_timer_remaining_sec: Option<u64>,
    #[serde(default)]
    pub ab_loop_a_ms: Option<u64>,
    #[serde(default)]
    pub ab_loop_b_ms: Option<u64>,
    #[serde(default)]
    pub asio_drivers: Vec<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AudioEngineSettings {
    #[serde(default = "default_true")]
    pub gapless_enabled: bool,
    #[serde(default)]
    pub crossfade_ms: u32, // 0..12000
    #[serde(default = "default_resampler_mode")]
    pub resampler_mode: String, // "auto" | "sinc64" | "upsample2x" | "upsample4x"
    #[serde(default = "default_dsd_mode")]
    pub dsd_mode: String, // "dop_auto" | "pcm_fir64"
    #[serde(default = "default_rg_mode")]
    pub replay_gain_mode: String, // "off" | "track" | "album"
    #[serde(default)]
    pub replay_gain_preamp_db: f32,
    #[serde(default = "default_true")]
    pub replay_gain_prevent_clipping: bool,
    #[serde(default = "default_one")]
    pub playback_speed: f32, // 0.5..2.0
    #[serde(default)]
    pub pitch_semitones: f32, // -12.0..12.0
    #[serde(default)]
    pub tuning_432hz: bool,
    #[serde(default)]
    pub skip_silence: bool,
    #[serde(default = "default_true")]
    pub per_device_volume_memory: bool,
}

fn default_true() -> bool {
    true
}
fn default_one() -> f32 {
    1.0
}
fn default_resampler_mode() -> String {
    "sinc64".into()
}
fn default_dsd_mode() -> String {
    "dop_auto".into()
}
fn default_rg_mode() -> String {
    "off".into()
}

impl Default for AudioEngineSettings {
    fn default() -> Self {
        Self {
            gapless_enabled: true,
            crossfade_ms: 0,
            resampler_mode: "sinc64".into(),
            dsd_mode: "dop_auto".into(),
            replay_gain_mode: "off".into(),
            replay_gain_preamp_db: 0.0,
            replay_gain_prevent_clipping: true,
            playback_speed: 1.0,
            pitch_semitones: 0.0,
            tuning_432hz: false,
            skip_silence: false,
            per_device_volume_memory: true,
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ReplayGainScanProgress {
    pub processed: usize,
    pub total: usize,
    pub updated: usize,
    pub current_title: String,
    pub done: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SpekAnalysisResult {
    pub track_id: String,
    pub image_path: String,
    pub width: u32,
    pub height: u32,
    pub sample_rate: u32,
    pub nyquist_hz: u32,
    pub max_display_hz: u32,
    pub duration_ms: u64,
    pub cutoff_hz: f32,
    pub verdict: String,
    pub verdict_details: String,
    pub level: u8, // 0 = verified clean, 1 = caution, 2 = suspected lossy transcode
    pub is_lossless_format: bool,
    pub db_grid_cols: usize,
    pub db_grid_rows: usize,
    pub db_grid: Vec<i8>, // quantized dBFS (-120..0) for instant crosshair hover readout
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum EqFilterType {
    Peaking,
    LowShelf,
    HighShelf,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct EqBand {
    pub id: String,
    pub freq_hz: f64,
    pub gain_db: f64,
    pub q: f64,
    pub filter_type: EqFilterType,
    pub enabled: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DspConfig {
    pub enabled: bool,
    pub mode: String, // "graphic10" | "parametric"
    pub active_slot: String, // "A" | "B"
    pub preamp_db: f64,
    pub channel_balance: f64, // -1.0 .. +1.0
    pub mono_mix: bool,
    pub crossfeed_enabled: bool,
    pub crossfeed_level: f64, // 0.0 .. 1.0
    pub bands: Vec<EqBand>,
    pub slot_b_bands: Vec<EqBand>,
    pub slot_b_preamp_db: f64,
    pub active_preset: String,
}

impl Default for DspConfig {
    fn default() -> Self {
        let default_bands = default_10_band_eq();
        Self {
            enabled: false,
            mode: "graphic10".into(),
            active_slot: "A".into(),
            preamp_db: 0.0,
            channel_balance: 0.0,
            mono_mix: false,
            crossfeed_enabled: false,
            crossfeed_level: 0.35,
            bands: default_bands.clone(),
            slot_b_bands: default_bands,
            slot_b_preamp_db: 0.0,
            active_preset: "Flat".into(),
        }
    }
}

pub fn default_10_band_eq() -> Vec<EqBand> {
    const FREQS: [f64; 10] = [31.0, 62.0, 125.0, 250.0, 500.0, 1000.0, 2000.0, 4000.0, 8000.0, 16000.0];
    FREQS
        .iter()
        .enumerate()
        .map(|(i, &f)| EqBand {
            id: format!("b{}", i + 1),
            freq_hz: f,
            gain_db: 0.0,
            q: if i == 0 || i == 9 { 0.71 } else { 1.41 },
            filter_type: if i == 0 {
                EqFilterType::LowShelf
            } else if i == 9 {
                EqFilterType::HighShelf
            } else {
                EqFilterType::Peaking
            },
            enabled: true,
        })
        .collect()
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SpectrumFrame {
    pub pre_bins: Vec<f32>,
    pub post_bins: Vec<f32>,
    pub peak_l: f32,
    pub peak_r: f32,
    pub is_playing: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct LyricLine {
    pub time_ms: u64,
    pub text: String,
    pub translation: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct LyricsResult {
    pub track_id: String,
    pub source: String,
    pub synced: bool,
    pub lines: Vec<LyricLine>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ConnectPeer {
    pub device_id: String,
    pub device_name: String,
    pub host: String,
    pub port: u16,
    pub transport: String, // "lan" | "cloud"
    pub paired: bool,
    pub reachable: bool,
    pub hosting_room: bool,
    pub auth_token: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CloudRelayConfig {
    pub enabled: bool,
    pub url: String,
    pub secret: String,
}

impl Default for CloudRelayConfig {
    fn default() -> Self {
        Self {
            enabled: false,
            url: String::new(),
            secret: String::new(),
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ConnectOverview {
    pub device_id: String,
    pub device_name: String,
    pub local_ip: String,
    pub lan_port: u16,
    pub pairing_pin: String,
    pub cloud_state: String,
    pub cloud_error: Option<String>,
    pub cloud_config: CloudRelayConfig,
    pub peers: Vec<ConnectPeer>,
    pub pending_pair_request: Option<IncomingPairPopup>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct IncomingPairPopup {
    pub request_id: String,
    pub requester_device_id: String,
    pub requester_name: String,
    pub verify_code: String,
    pub requester_ip: String,
    pub requester_port: u16,
    pub requester_token: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RemoteStatusDto {
    pub device_name: String,
    pub title: String,
    pub artist: String,
    pub album: String,
    pub file_name: String,
    pub is_playing: bool,
    pub position_ms: u64,
    pub duration_ms: u64,
    pub volume_pct: i32,
    pub shuffle_mode: bool,
    pub repeat_mode: i32,
    pub queue_index: i32,
    pub queue_size: i32,
    pub format: String,
    pub sample_rate: i32,
    pub bit_depth: i32,
    pub cover_b64: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RemoteTrackDto {
    pub title: String,
    pub artist: String,
    pub album: String,
    pub file_name: String,
    pub duration_ms: u64,
    pub stream_key: String,
    pub format: String,
    pub sample_rate: i32,
    pub bit_depth: i32,
    pub queue_index: i32,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PersistedState {
    pub device_id: String,
    pub device_name: String,
    pub lan_token: String,
    pub pairing_pin: String,
    pub music_folders: Vec<String>,
    pub tracks: Vec<Track>,
    pub playlists: Vec<Playlist>,
    pub dsp: DspConfig,
    pub volume: f32,
    pub exclusive_mode: bool,
    pub selected_device_id: Option<String>,
    pub cloud_relay: CloudRelayConfig,
    pub bound_peers: Vec<ConnectPeer>,
    pub seekbar_style: String, // "waveform" | "fft" | "minimal"
    pub player_visual_mode: String, // "cover" | "vinyl"
    pub language: String, // "en" | "zh"
    #[serde(default)]
    pub audio_settings: AudioEngineSettings,
    #[serde(default)]
    pub device_volumes: std::collections::HashMap<String, f32>,
}
