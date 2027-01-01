use crate::dsd::{self, DsdDecoderSession};
use crate::dsp::{DspPipeline, RealtimeSpectrum, SpectrumProcessor, RTA_BINS};
use crate::models::{
    AudioEngineSettings, AudioOutputDevice, DspConfig, SignalPathInfo, SpectrumFrame, Track,
};
use crate::time_pitch::TimePitchProcessor;
use cpal::traits::{DeviceTrait, HostTrait, StreamTrait};
use parking_lot::{Mutex, RwLock};
use rubato::{
    Resampler, SincFixedIn, SincInterpolationParameters, SincInterpolationType, WindowFunction,
};
use std::collections::VecDeque;
use std::fs::File;
use std::io::Read;
use std::path::Path;
use std::process::{Child, ChildStdout, Command, Stdio};
use std::sync::atomic::{AtomicBool, AtomicU32, AtomicU64, Ordering};
use std::sync::mpsc::{self, Receiver, Sender};
use std::sync::Arc;
use std::thread;
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};
use symphonia::core::audio::SampleBuffer;
use symphonia::core::codecs::{DecoderOptions, CODEC_TYPE_NULL};
use symphonia::core::errors::Error as SymphoniaError;
use symphonia::core::formats::{FormatOptions, SeekMode, SeekTo};
use symphonia::core::io::MediaSourceStream;
use symphonia::core::meta::MetadataOptions;
use symphonia::core::probe::Hint;
use symphonia::core::units::Time;

#[derive(Debug, Clone)]
pub enum AudioCommand {
    Load {
        track: Track,
        autoplay: bool,
        start_pos_ms: u64,
    },
    PreloadNext(Option<Track>),
    Play,
    Pause,
    Seek(u64),
    SetVolume(f32),
    SetMuted(bool),
    SetOutputDevice(Option<String>),
    SetExclusiveMode(bool),
    UpdateDsp(DspConfig),
    UpdateEngineSettings(AudioEngineSettings),
    SetAbLoop(Option<u64>, Option<u64>),
    SetSleepTimer(Option<u64>), // epoch ms when playback should pause
    #[allow(dead_code)]
    Stop,
}

pub struct SharedAudioMetrics {
    pub is_playing: AtomicBool,
    pub position_ms: AtomicU64,
    pub duration_ms: AtomicU64,
    pub volume_bits: AtomicU32,
    pub muted: AtomicBool,
    pub exclusive_mode: AtomicBool,
    pub track_ended_counter: AtomicU64,
    pub gapless_advanced_counter: AtomicU64,
    pub sleep_timer_end_epoch_ms: AtomicU64, // 0 = off
    pub ab_loop_a_ms: AtomicU64,             // u64::MAX = unset
    pub ab_loop_b_ms: AtomicU64,             // u64::MAX = unset
    pub signal_path: RwLock<SignalPathInfo>,
    pub spectrum: RwLock<SpectrumFrame>,
    pub waveform_peaks: RwLock<Vec<f32>>,
    pub last_error: RwLock<Option<String>>,
    pub selected_device_id: RwLock<Option<String>>,
    pub engine_settings: RwLock<AudioEngineSettings>,
    pub asio_drivers: RwLock<Vec<String>>,
}

impl SharedAudioMetrics {
    pub fn new(
        volume: f32,
        exclusive_mode: bool,
        selected_device_id: Option<String>,
        engine_settings: AudioEngineSettings,
    ) -> Self {
        Self {
            is_playing: AtomicBool::new(false),
            position_ms: AtomicU64::new(0),
            duration_ms: AtomicU64::new(0),
            volume_bits: AtomicU32::new(volume.clamp(0.0, 1.0).to_bits()),
            muted: AtomicBool::new(false),
            exclusive_mode: AtomicBool::new(exclusive_mode),
            track_ended_counter: AtomicU64::new(0),
            gapless_advanced_counter: AtomicU64::new(0),
            sleep_timer_end_epoch_ms: AtomicU64::new(0),
            ab_loop_a_ms: AtomicU64::new(u64::MAX),
            ab_loop_b_ms: AtomicU64::new(u64::MAX),
            signal_path: RwLock::new(SignalPathInfo::default()),
            spectrum: RwLock::new(SpectrumFrame {
                pre_bins: vec![0.0; RTA_BINS],
                post_bins: vec![0.0; RTA_BINS],
                peak_l: 0.0,
                peak_r: 0.0,
                is_playing: false,
            }),
            waveform_peaks: RwLock::new(Vec::new()),
            last_error: RwLock::new(None),
            selected_device_id: RwLock::new(selected_device_id),
            engine_settings: RwLock::new(engine_settings),
            asio_drivers: RwLock::new(probe_windows_asio_drivers()),
        }
    }

    pub fn volume(&self) -> f32 {
        f32::from_bits(self.volume_bits.load(Ordering::Relaxed))
    }

    pub fn sleep_remaining_sec(&self) -> Option<u64> {
        let end = self.sleep_timer_end_epoch_ms.load(Ordering::Relaxed);
        if end == 0 {
            return None;
        }
        let now = now_epoch_ms();
        if end <= now {
            Some(0)
        } else {
            Some((end - now).div_ceil(1000))
        }
    }

    pub fn ab_loop(&self) -> (Option<u64>, Option<u64>) {
        let a = self.ab_loop_a_ms.load(Ordering::Relaxed);
        let b = self.ab_loop_b_ms.load(Ordering::Relaxed);
        (
            (a != u64::MAX).then_some(a),
            (b != u64::MAX).then_some(b),
        )
    }
}

fn now_epoch_ms() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as u64)
        .unwrap_or(0)
}

/// Probes installed Windows ASIO drivers from `HKLM\SOFTWARE\ASIO` (read-only registry query).
#[cfg(target_os = "windows")]
pub fn probe_windows_asio_drivers() -> Vec<String> {
    use windows::core::PCWSTR;
    use windows::Win32::System::Registry::{
        RegCloseKey, RegEnumKeyExW, RegOpenKeyExW, HKEY, HKEY_LOCAL_MACHINE, KEY_READ,
    };

    let mut drivers = Vec::new();
    let subkey: Vec<u16> = "SOFTWARE\\ASIO\0".encode_utf16().collect();
    let mut hkey = HKEY::default();
    unsafe {
        if RegOpenKeyExW(
            HKEY_LOCAL_MACHINE,
            PCWSTR(subkey.as_ptr()),
            0,
            KEY_READ,
            &mut hkey,
        )
        .is_ok()
        {
            let mut idx = 0u32;
            loop {
                let mut buf = [0u16; 256];
                let mut len = buf.len() as u32;
                let res = RegEnumKeyExW(
                    hkey,
                    idx,
                    windows::core::PWSTR(buf.as_mut_ptr()),
                    &mut len,
                    None,
                    windows::core::PWSTR::null(),
                    None,
                    None,
                );
                if res.is_err() {
                    break;
                }
                let name = String::from_utf16_lossy(&buf[..len as usize]);
                if !name.trim().is_empty() {
                    drivers.push(name);
                }
                idx += 1;
            }
            let _ = RegCloseKey(hkey);
        }
    }
    drivers.sort();
    drivers
}

#[cfg(not(target_os = "windows"))]
pub fn probe_windows_asio_drivers() -> Vec<String> {
    Vec::new()
}

pub struct AudioEngine {
    tx: Mutex<Sender<AudioCommand>>,
    pub metrics: Arc<SharedAudioMetrics>,
}

impl AudioEngine {
    pub fn new(
        initial_volume: f32,
        exclusive_mode: bool,
        selected_device_id: Option<String>,
        initial_dsp: DspConfig,
        initial_settings: AudioEngineSettings,
    ) -> Self {
        let (tx, rx) = mpsc::channel();
        let metrics = Arc::new(SharedAudioMetrics::new(
            initial_volume,
            exclusive_mode,
            selected_device_id.clone(),
            initial_settings.clone(),
        ));
        let metrics_bg = Arc::clone(&metrics);
        thread::Builder::new()
            .name("auralis-audio-core".into())
            .spawn(move || {
                audio_worker_loop(rx, metrics_bg, initial_dsp, initial_settings);
            })
            .expect("Failed to spawn audio core thread");

        Self {
            tx: Mutex::new(tx),
            metrics,
        }
    }

    pub fn send(&self, cmd: AudioCommand) {
        let _ = self.tx.lock().send(cmd);
    }

    pub fn list_output_devices() -> Vec<AudioOutputDevice> {
        let mut out = Vec::new();
        let host = cpal::default_host();
        let default_name = host
            .default_output_device()
            .and_then(|d| d.name().ok())
            .unwrap_or_default();

        if let Ok(devices) = host.output_devices() {
            for dev in devices {
                if let Ok(name) = dev.name() {
                    let is_def = name == default_name;
                    out.push(AudioOutputDevice {
                        id: name.clone(),
                        name,
                        is_default: is_def,
                        supports_exclusive: cfg!(target_os = "windows")
                            || cfg!(target_os = "macos"),
                        backend: if cfg!(target_os = "windows") {
                            "WASAPI".into()
                        } else if cfg!(target_os = "macos") {
                            "CoreAudio".into()
                        } else {
                            "ALSA/Pulse".into()
                        },
                    });
                }
            }
        }
        out
    }
}

/// 64-bit Mastering Sinc/Polyphase Resampler backed by `rubato::SincFixedIn<f64>` (SNR >145 dB).
struct SincResampler64 {
    src_sr: u32,
    out_sr: u32,
    chunk_size: usize,
    resampler: SincFixedIn<f64>,
    in_l: Vec<f64>,
    in_r: Vec<f64>,
    out_bufs: Vec<Vec<f64>>,
}

impl SincResampler64 {
    fn new(src_sr: u32, out_sr: u32) -> Result<Self, String> {
        let ratio = out_sr as f64 / src_sr.max(8000) as f64;
        let chunk_size = 512usize;
        let params = SincInterpolationParameters {
            sinc_len: 128,
            f_cutoff: 0.95,
            interpolation: SincInterpolationType::Cubic,
            oversampling_factor: 128,
            window: WindowFunction::BlackmanHarris2,
        };
        let resampler = SincFixedIn::<f64>::new(ratio, 1.0, params, chunk_size, 2)
            .map_err(|e| format!("Rubato init failed: {e}"))?;
        let out_bufs = resampler.output_buffer_allocate(true);
        Ok(Self {
            src_sr,
            out_sr,
            chunk_size,
            resampler,
            in_l: Vec::with_capacity(chunk_size * 2),
            in_r: Vec::with_capacity(chunk_size * 2),
            out_bufs,
        })
    }

    fn reset(&mut self) {
        self.in_l.clear();
        self.in_r.clear();
        self.resampler.reset();
    }

    fn process_interleaved(&mut self, input: &[f32], output: &mut Vec<f32>) {
        output.clear();
        for frame in input.chunks_exact(2) {
            self.in_l.push(frame[0] as f64);
            self.in_r.push(frame[1] as f64);
        }
        while self.in_l.len() >= self.chunk_size {
            let slice_l = &self.in_l[..self.chunk_size];
            let slice_r = &self.in_r[..self.chunk_size];
            let waves = [slice_l, slice_r];
            if let Ok((_used, produced)) =
                self.resampler
                    .process_into_buffer(&waves, &mut self.out_bufs, None)
            {
                output.reserve(produced * 2);
                for i in 0..produced {
                    output.push(self.out_bufs[0][i] as f32);
                    output.push(self.out_bufs[1][i] as f32);
                }
            }
            self.in_l.drain(..self.chunk_size);
            self.in_r.drain(..self.chunk_size);
        }
    }

    fn flush(&mut self, output: &mut Vec<f32>) {
        output.clear();
        if self.in_l.is_empty() {
            return;
        }
        while self.in_l.len() < self.chunk_size {
            self.in_l.push(0.0);
            self.in_r.push(0.0);
        }
        let slice_l = &self.in_l[..self.chunk_size];
        let slice_r = &self.in_r[..self.chunk_size];
        let waves = [slice_l, slice_r];
        if let Ok((_used, produced)) =
            self.resampler
                .process_into_buffer(&waves, &mut self.out_bufs, None)
        {
            output.reserve(produced * 2);
            for i in 0..produced {
                output.push(self.out_bufs[0][i] as f32);
                output.push(self.out_bufs[1][i] as f32);
            }
        }
        self.in_l.clear();
        self.in_r.clear();
    }
}

struct SharedRingBuffer {
    /// Interleaved stereo f32 samples ALREADY resampled to `out_sample_rate`!
    samples: VecDeque<f32>,
    /// Interleaved stereo i32 DoP v1.1 frames (used exclusively when `is_dop_mode == true`).
    dop_samples: VecDeque<i32>,
    dop_monitor: VecDeque<f32>,
    is_dop_mode: bool,
    max_samples: usize,
    eof_reached: bool,
    played_frames: u64,
    fade_gain: f32,
    target_fade: f32,
    sleep_fade_gain: f32,
    out_sample_rate: u32,
    /// When a true 0ms gapless transition has spliced the next track into `samples`,
    /// stores the `played_frames` count at which the next track actually hits the DAC!
    gapless_boundary_frame: Option<u64>,
    gapless_next_duration_ms: u64,
}

impl SharedRingBuffer {
    fn new(out_sr: u32, is_dop: bool) -> Self {
        let cap = (out_sr as usize).max(44100) * 6; // ~3s stereo headroom
        Self {
            samples: VecDeque::with_capacity(cap),
            dop_samples: VecDeque::with_capacity(if is_dop { cap } else { 0 }),
            dop_monitor: VecDeque::with_capacity(if is_dop { cap } else { 0 }),
            is_dop_mode: is_dop,
            max_samples: cap,
            eof_reached: false,
            played_frames: 0,
            fade_gain: 0.0,
            target_fade: 1.0,
            sleep_fade_gain: 1.0,
            out_sample_rate: out_sr.max(8000),
            gapless_boundary_frame: None,
            gapless_next_duration_ms: 0,
        }
    }

    fn clear(&mut self) {
        self.samples.clear();
        self.dop_samples.clear();
        self.dop_monitor.clear();
        self.eof_reached = false;
        self.gapless_boundary_frame = None;
    }

    #[inline(always)]
    fn pop_stereo_frame(&mut self) -> Option<(f32, f32)> {
        if self.samples.len() >= 2 {
            let l = self.samples.pop_front()?;
            let r = self.samples.pop_front()?;
            self.played_frames += 1;
            return Some((l, r));
        }
        None
    }

    #[inline(always)]
    fn pop_dop_frame(&mut self) -> Option<(i32, i32, f32, f32)> {
        if self.dop_samples.len() >= 2 {
            let l = self.dop_samples.pop_front()?;
            let r = self.dop_samples.pop_front()?;
            let ml = self.dop_monitor.pop_front().unwrap_or(0.0);
            let mr = self.dop_monitor.pop_front().unwrap_or(0.0);
            self.played_frames += 1;
            return Some((l, r, ml, mr));
        }
        None
    }

    /// Equal-power `sin/cos` crossfade splice: blends `incoming` stereo samples over the
    /// last `xfade_frames` already sitting in `self.samples`, then appends the remainder!
    fn splice_equal_power_crossfade(&mut self, incoming: &[f32], xfade_frames: usize) {
        let avail_tail_frames = self.samples.len() / 2;
        let in_frames = incoming.len() / 2;
        let n = xfade_frames.min(avail_tail_frames).min(in_frames);
        if n > 0 {
            let start_idx = self.samples.len() - n * 2;
            for i in 0..n {
                let t = (i as f32) / (n as f32);
                let angle = t * std::f32::consts::FRAC_PI_2;
                let g_out = angle.cos();
                let g_in = angle.sin();
                let idx_l = start_idx + i * 2;
                let idx_r = idx_l + 1;
                self.samples[idx_l] = self.samples[idx_l] * g_out + incoming[i * 2] * g_in;
                self.samples[idx_r] = self.samples[idx_r] * g_out + incoming[i * 2 + 1] * g_in;
            }
            if incoming.len() > n * 2 {
                self.samples.extend(&incoming[n * 2..]);
            }
        } else {
            self.samples.extend(incoming);
        }
    }
}

struct ActiveOutput {
    _cpal_stream: Option<cpal::Stream>,
    wasapi_stop: Option<Arc<AtomicBool>>,
    wasapi_thread: Option<thread::JoinHandle<()>>,
    output_sample_rate: u32,
    output_bit_depth: u32,
    output_device_name: String,
    output_mode: String,
    is_bit_perfect: bool,
    is_dop: bool,
}

impl ActiveOutput {
    fn shutdown(&mut self) {
        self._cpal_stream = None;
        if let Some(stop) = self.wasapi_stop.take() {
            stop.store(true, Ordering::SeqCst);
        }
        if let Some(handle) = self.wasapi_thread.take() {
            let _ = handle.join();
        }
    }
}

impl Drop for ActiveOutput {
    fn drop(&mut self) {
        self.shutdown();
    }
}

/// Optional FFmpeg CLI pipe decoder for legacy `.ape` (Monkey's Audio) / `.wv` (WavPack) fallback.
struct FfmpegDecoder {
    child: Child,
    stdout: ChildStdout,
    path: String,
    sample_rate: u32,
    raw_buf: Vec<u8>,
}

impl FfmpegDecoder {
    fn spawn(path: &str, sample_rate: u32, start_ms: u64) -> Result<Self, String> {
        let mut cmd = Command::new("ffmpeg");
        cmd.arg("-hide_banner").arg("-loglevel").arg("error");
        if start_ms > 0 {
            cmd.arg("-ss").arg(format!("{:.3}", start_ms as f64 / 1000.0));
        }
        cmd.arg("-i")
            .arg(path)
            .arg("-f")
            .arg("f32le")
            .arg("-acodec")
            .arg("pcm_f32le")
            .arg("-ac")
            .arg("2")
            .arg("-ar")
            .arg(sample_rate.to_string())
            .arg("pipe:1")
            .stdin(Stdio::null())
            .stdout(Stdio::piped())
            .stderr(Stdio::null());

        #[cfg(target_os = "windows")]
        {
            use std::os::windows::process::CommandExt;
            const CREATE_NO_WINDOW: u32 = 0x0800_0000;
            cmd.creation_flags(CREATE_NO_WINDOW);
        }

        let mut child = cmd
            .spawn()
            .map_err(|e| format!("Legacy codec requires FFmpeg on PATH ({e})"))?;
        let stdout = child
            .stdout
            .take()
            .ok_or_else(|| "Failed to capture FFmpeg stdout".to_string())?;
        Ok(Self {
            child,
            stdout,
            path: path.to_string(),
            sample_rate,
            raw_buf: vec![0u8; 4096 * 8],
        })
    }

    fn decode_next(&mut self, out: &mut Vec<f32>) -> Result<bool, String> {
        out.clear();
        let n = self
            .stdout
            .read(&mut self.raw_buf)
            .map_err(|e| format!("FFmpeg read error: {e}"))?;
        if n == 0 {
            return Ok(false);
        }
        let samples = (n / 8) * 2;
        out.reserve(samples);
        for chunk in self.raw_buf[..samples * 4].chunks_exact(4) {
            out.push(f32::from_le_bytes(chunk.try_into().unwrap()));
        }
        Ok(!out.is_empty())
    }
}

impl Drop for FfmpegDecoder {
    fn drop(&mut self) {
        let _ = self.child.kill();
        let _ = self.child.wait();
    }
}

enum DecoderBackend {
    Symphonia {
        format_reader: Box<dyn symphonia::core::formats::FormatReader>,
        decoder: Box<dyn symphonia::core::codecs::Decoder>,
        track_id: u32,
        sample_buf: Option<SampleBuffer<f32>>,
    },
    Dsd(DsdDecoderSession),
    Ffmpeg(FfmpegDecoder),
}

struct DecoderSession {
    backend: DecoderBackend,
    pub track: Track,
    pub sample_rate: u32,
    pub source_display_sr: u32,
    pub bit_depth: u32,
    pub channels: usize,
    pub duration_ms: u64,
    pub codec_name: String,
    pub bitrate_kbps: u32,
    pub cue_start_ms: u64,
    pub cue_end_ms: Option<u64>,
    pub decoded_frames_from_start: u64,
    pub eof: bool,
    pub is_dsd: bool,
    pub dop_carrier_rate: u32,
}

impl DecoderSession {
    fn open(track: &Track) -> Result<Self, String> {
        let real_path_str = track
            .cue_source_path
            .as_deref()
            .unwrap_or_else(|| track.path.split("#cue=").next().unwrap_or(&track.path));
        let path = Path::new(real_path_str);
        let cue_start_ms = track.cue_start_ms.unwrap_or(0);
        let cue_end_ms = track.cue_end_ms;

        // 1) Native DSD (DSF / DFF) path!
        if dsd::is_dsd_path(path) {
            let mut dsd_sess = DsdDecoderSession::open(path)?;
            if cue_start_ms > 0 {
                let _ = dsd_sess.seek_ms(cue_start_ms);
            }
            let total_dur = dsd_sess.header.duration_ms;
            let effective_dur = match cue_end_ms {
                Some(end) if end > cue_start_ms => end - cue_start_ms,
                _ => total_dur.saturating_sub(cue_start_ms),
            };
            let pcm_sr = dsd_sess.pcm_sample_rate;
            let dop_sr = dsd_sess.dop_carrier_rate;
            let dsd_sr = dsd_sess.header.dsd_sample_rate;
            let ch = dsd_sess.header.channels as usize;
            let label = dsd_sess.header.dsd_level_label();
            return Ok(Self {
                backend: DecoderBackend::Dsd(dsd_sess),
                track: track.clone(),
                sample_rate: pcm_sr,
                source_display_sr: dsd_sr,
                bit_depth: 1,
                channels: ch,
                duration_ms: if effective_dur > 0 {
                    effective_dur
                } else {
                    track.duration_ms
                },
                codec_name: label,
                bitrate_kbps: (dsd_sr as u64 * ch as u64 / 1000) as u32,
                cue_start_ms,
                cue_end_ms,
                decoded_frames_from_start: 0,
                eof: false,
                is_dsd: true,
                dop_carrier_rate: dop_sr,
            });
        }

        // 2) Symphonia primary lossless/lossy decoder
        let sym_res = (|| -> Result<Self, String> {
            let file = File::open(path).map_err(|e| format!("Cannot open file: {e}"))?;
            let mss = MediaSourceStream::new(Box::new(file), Default::default());

            let mut hint = Hint::new();
            if let Some(ext) = path.extension().and_then(|e| e.to_str()) {
                hint.with_extension(ext);
            }

            let probed = symphonia::default::get_probe()
                .format(
                    &hint,
                    mss,
                    &FormatOptions {
                        enable_gapless: true,
                        ..Default::default()
                    },
                    &MetadataOptions::default(),
                )
                .map_err(|e| format!("Unsupported container: {e}"))?;

            let mut format_reader = probed.format;
            let audio_track = format_reader
                .tracks()
                .iter()
                .find(|t| t.codec_params.codec != CODEC_TYPE_NULL)
                .ok_or_else(|| "No decodable audio stream found".to_string())?;

            let track_id = audio_track.id;
            let cp = audio_track.codec_params.clone();
            let sample_rate = cp.sample_rate.unwrap_or(track.sample_rate.max(44100));
            let bit_depth = cp
                .bits_per_sample
                .or(cp.bits_per_coded_sample)
                .unwrap_or(if track.bit_depth > 0 {
                    track.bit_depth
                } else {
                    16
                });
            let channels = cp
                .channels
                .map(|c| c.count())
                .unwrap_or(track.channels.max(1) as usize);

            let full_dur_ms = cp
                .n_frames
                .map(|nf| (nf * 1000) / sample_rate.max(1) as u64)
                .filter(|&d| d > 0)
                .unwrap_or(track.duration_ms);
            let duration_ms = match cue_end_ms {
                Some(end) if end > cue_start_ms => end - cue_start_ms,
                _ => full_dur_ms.saturating_sub(cue_start_ms),
            };

            let decoder = symphonia::default::get_codecs()
                .make(&cp, &DecoderOptions::default())
                .map_err(|e| format!("Codec init failed: {e}"))?;

            if cue_start_ms > 0 {
                let secs = cue_start_ms / 1000;
                let frac = (cue_start_ms % 1000) as f64 / 1000.0;
                let _ = format_reader.seek(
                    SeekMode::Accurate,
                    SeekTo::Time {
                        time: Time::new(secs, frac),
                        track_id: Some(track_id),
                    },
                );
            }

            Ok(Self {
                backend: DecoderBackend::Symphonia {
                    format_reader,
                    decoder,
                    track_id,
                    sample_buf: None,
                },
                track: track.clone(),
                sample_rate,
                source_display_sr: sample_rate,
                bit_depth,
                channels,
                duration_ms: if duration_ms > 0 {
                    duration_ms
                } else {
                    track.duration_ms
                },
                codec_name: track.format.to_uppercase(),
                bitrate_kbps: track.bit_rate_kbps,
                cue_start_ms,
                cue_end_ms,
                decoded_frames_from_start: 0,
                eof: false,
                is_dsd: false,
                dop_carrier_rate: 0,
            })
        })();

        if let Ok(session) = sym_res {
            return Ok(session);
        }

        // 3) FFmpeg fallback for legacy `.ape` (Monkey's Audio), `.wv` (WavPack), etc.
        let sr = track.sample_rate.max(44100);
        let ff = FfmpegDecoder::spawn(real_path_str, sr, cue_start_ms)?;
        let duration_ms = match cue_end_ms {
            Some(end) if end > cue_start_ms => end - cue_start_ms,
            _ => track.duration_ms,
        };
        Ok(Self {
            backend: DecoderBackend::Ffmpeg(ff),
            track: track.clone(),
            sample_rate: sr,
            source_display_sr: sr,
            bit_depth: if track.bit_depth > 0 {
                track.bit_depth
            } else {
                16
            },
            channels: track.channels.max(2) as usize,
            duration_ms,
            codec_name: track.format.to_uppercase(),
            bitrate_kbps: track.bit_rate_kbps,
            cue_start_ms,
            cue_end_ms,
            decoded_frames_from_start: 0,
            eof: false,
            is_dsd: false,
            dop_carrier_rate: 0,
        })
    }

    fn seek(&mut self, rel_pos_ms: u64) -> Result<(), String> {
        let abs_ms = self.cue_start_ms.saturating_add(rel_pos_ms);
        self.decoded_frames_from_start =
            (rel_pos_ms as u128 * self.sample_rate as u128 / 1000) as u64;
        self.eof = false;

        match &mut self.backend {
            DecoderBackend::Symphonia {
                format_reader,
                decoder,
                track_id,
                ..
            } => {
                let secs = abs_ms / 1000;
                let frac = (abs_ms % 1000) as f64 / 1000.0;
                format_reader
                    .seek(
                        SeekMode::Coarse,
                        SeekTo::Time {
                            time: Time::new(secs, frac),
                            track_id: Some(*track_id),
                        },
                    )
                    .map_err(|e| format!("Seek failed: {e}"))?;
                decoder.reset();
                Ok(())
            }
            DecoderBackend::Dsd(dsd_sess) => dsd_sess.seek_ms(abs_ms),
            DecoderBackend::Ffmpeg(ff) => {
                let new_ff = FfmpegDecoder::spawn(&ff.path, ff.sample_rate, abs_ms)?;
                *ff = new_ff;
                Ok(())
            }
        }
    }

    /// Decode next batch into interleaved stereo f32 PCM (at `self.sample_rate`), enforcing `.cue` end boundary.
    fn decode_next_stereo(&mut self, out: &mut Vec<f32>) -> Result<bool, String> {
        out.clear();
        if self.eof {
            return Ok(false);
        }

        let max_frames_allowed = self.cue_end_ms.map(|end_ms| {
            let span_ms = end_ms.saturating_sub(self.cue_start_ms);
            (span_ms as u128 * self.sample_rate as u128 / 1000) as u64
        });
        if let Some(limit) = max_frames_allowed {
            if self.decoded_frames_from_start >= limit {
                self.eof = true;
                return Ok(false);
            }
        }

        let ok = match &mut self.backend {
            DecoderBackend::Dsd(dsd_sess) => {
                let got = dsd_sess.decode_next_pcm_stereo(out)?;
                if !got {
                    self.eof = true;
                }
                got
            }
            DecoderBackend::Ffmpeg(ff) => {
                let got = ff.decode_next(out)?;
                if !got {
                    self.eof = true;
                }
                got
            }
            DecoderBackend::Symphonia {
                format_reader,
                decoder,
                track_id,
                sample_buf,
            } => loop {
                let packet = match format_reader.next_packet() {
                    Ok(p) => p,
                    Err(SymphoniaError::IoError(err))
                        if err.kind() == std::io::ErrorKind::UnexpectedEof =>
                    {
                        self.eof = true;
                        break false;
                    }
                    Err(SymphoniaError::ResetRequired) => {
                        decoder.reset();
                        continue;
                    }
                    Err(e) => {
                        self.eof = true;
                        return Err(format!("Packet read error: {e}"));
                    }
                };

                if packet.track_id() != *track_id {
                    continue;
                }

                let decoded = match decoder.decode(&packet) {
                    Ok(d) => d,
                    Err(SymphoniaError::DecodeError(_)) => continue,
                    Err(e) => return Err(format!("Decode error: {e}")),
                };

                let spec = *decoded.spec();
                let num_frames = decoded.frames();
                let ch = spec.channels.count().max(1);

                let sbuf = sample_buf.get_or_insert_with(|| {
                    SampleBuffer::<f32>::new(decoded.capacity() as u64, spec)
                });
                if sbuf.capacity() < num_frames * ch {
                    *sbuf = SampleBuffer::<f32>::new(decoded.capacity() as u64, spec);
                }
                sbuf.copy_interleaved_ref(decoded);
                let samples = sbuf.samples();

                out.reserve(num_frames * 2);
                if ch == 1 {
                    for &s in samples.iter().take(num_frames) {
                        out.push(s);
                        out.push(s);
                    }
                } else {
                    for frame in samples.chunks_exact(ch).take(num_frames) {
                        out.push(frame[0]);
                        out.push(frame[1]);
                    }
                }
                break true;
            },
        };

        if !ok {
            return Ok(false);
        }

        let produced_frames = (out.len() / 2) as u64;
        if let Some(limit) = max_frames_allowed {
            let rem = limit.saturating_sub(self.decoded_frames_from_start);
            if produced_frames >= rem {
                out.truncate((rem as usize) * 2);
                self.decoded_frames_from_start = limit;
                self.eof = true;
                return Ok(!out.is_empty());
            }
        }
        self.decoded_frames_from_start += produced_frames;
        Ok(true)
    }

    fn decode_next_dop(&mut self, out_dop: &mut Vec<i32>, out_mon: &mut Vec<f32>) -> Result<bool, String> {
        match &mut self.backend {
            DecoderBackend::Dsd(dsd_sess) => {
                let ok = dsd_sess.decode_next_dop_i32(out_dop, out_mon)?;
                if !ok {
                    self.eof = true;
                }
                Ok(ok)
            }
            _ => Ok(false),
        }
    }
}

/// Computes ReplayGain linear multiplier for a track according to current AudioEngineSettings.
fn compute_replay_gain_linear(track: &Track, settings: &AudioEngineSettings) -> f32 {
    if settings.replay_gain_mode == "off" {
        return 1.0;
    }
    let (gain_opt, peak_opt) = if settings.replay_gain_mode == "album" {
        (
            track.album_gain_db.or(track.replay_gain_db),
            track.album_peak.or(track.replay_gain_peak),
        )
    } else {
        (
            track.replay_gain_db.or(track.album_gain_db),
            track.replay_gain_peak.or(track.album_peak),
        )
    };
    let Some(rg_db) = gain_opt else {
        return 1.0;
    };
    let total_db = (rg_db + settings.replay_gain_preamp_db).clamp(-24.0, 18.0);
    let mut lin = 10.0_f32.powf(total_db / 20.0);
    if settings.replay_gain_prevent_clipping {
        if let Some(peak) = peak_opt {
            if peak > 0.001 && lin * peak > 0.995 {
                lin = 0.995 / peak;
            }
        }
    }
    lin.clamp(0.05, 4.0)
}

fn quality_tier(format: &str, sr: u32, bd: u32) -> String {
    let f = format.to_uppercase();
    let lossless = matches!(
        f.as_str(),
        "FLAC" | "WAV" | "ALAC" | "AIFF" | "AIF" | "APE" | "DSF" | "DFF" | "WV" | "PCM"
    );
    if f.contains("DSF") || f.contains("DFF") || f.contains("DSD") {
        "DSD".into()
    } else if bd >= 24 && sr >= 352800 {
        "DXD".into()
    } else if bd >= 24 && sr >= 192000 {
        "Master".into()
    } else if bd >= 24 && sr >= 96000 {
        "Hi-Res+".into()
    } else if (bd >= 24 && sr >= 44100) || (bd == 16 && sr >= 96000) {
        "Hi-Res".into()
    } else if lossless && sr == 44100 && bd <= 16 {
        "CD".into()
    } else if lossless && bd <= 16 && sr > 44100 && sr <= 48000 {
        "Studio".into()
    } else if lossless {
        "Lossless".into()
    } else {
        "HQ".into()
    }
}

fn desired_target_rate(dec: &DecoderSession, settings: &AudioEngineSettings) -> u32 {
    if dec.is_dsd {
        return dec.sample_rate;
    }
    match settings.resampler_mode.as_str() {
        "upsample2x" => (dec.sample_rate.saturating_mul(2)).min(384_000),
        "upsample4x" => (dec.sample_rate.saturating_mul(4)).min(384_000),
        _ => dec.sample_rate,
    }
}

struct PreloadedNext {
    track: Track,
    session: DecoderSession,
}

fn audio_worker_loop(
    rx: Receiver<AudioCommand>,
    metrics: Arc<SharedAudioMetrics>,
    initial_dsp: DspConfig,
    initial_settings: AudioEngineSettings,
) {
    let mut decoder: Option<DecoderSession> = None;
    let mut preloaded: Option<PreloadedNext> = None;
    let mut ring: Arc<Mutex<SharedRingBuffer>> =
        Arc::new(Mutex::new(SharedRingBuffer::new(48000, false)));
    let mut active_output: Option<ActiveOutput> = None;
    let dsp = Arc::new(Mutex::new(DspPipeline::new(48000, initial_dsp.clone())));
    let spectrum = Arc::new(Mutex::new(RealtimeSpectrum::new()));
    let mut latest_dsp_cfg = initial_dsp;
    let mut settings = initial_settings;

    let mut resampler: Option<SincResampler64> = None;
    let mut time_pitch = TimePitchProcessor::new(48000);
    time_pitch.set_params(
        settings.playback_speed,
        settings.pitch_semitones,
        settings.tuning_432hz,
    );

    let mut decode_scratch = Vec::<f32>::with_capacity(16384);
    let mut resamp_scratch = Vec::<f32>::with_capacity(16384);
    let mut tp_scratch = Vec::<f32>::with_capacity(16384);
    let mut dop_scratch = Vec::<i32>::with_capacity(4096);
    let mut dop_mon_scratch = Vec::<f32>::with_capacity(4096);

    let mut base_seek_ms: u64 = 0;
    let mut current_rg_lin: f32 = 1.0;
    let mut leading_silence_active = false;
    let mut leading_skipped_frames: u64 = 0;
    let mut trailing_silent_frames: u64 = 0;

    let mut spec_proc = SpectrumProcessor::new();
    let mut snap_pre = vec![0.0_f32; 2048];
    let mut snap_post = vec![0.0_f32; 2048];
    let mut last_spec_emit = Instant::now();
    let mut current_out_sr: u32 = 48000;

    let rebuild_output = |dec: &DecoderSession,
                          metrics: &Arc<SharedAudioMetrics>,
                          ring: &Arc<Mutex<SharedRingBuffer>>,
                          dsp: &Arc<Mutex<DspPipeline>>,
                          spectrum: &Arc<Mutex<RealtimeSpectrum>>,
                          dsp_cfg: &DspConfig,
                          settings: &AudioEngineSettings|
     -> Result<ActiveOutput, String> {
        let exclusive = metrics.exclusive_mode.load(Ordering::Relaxed);
        let dev_id = metrics.selected_device_id.read().clone();
        let wanted_sr = desired_target_rate(dec, settings);

        #[cfg(target_os = "windows")]
        if exclusive {
            // Try Native DoP v1.1 first for DSD tracks when dop_auto is enabled and DSP is bypassed
            if dec.is_dsd && settings.dsd_mode == "dop_auto" && !dsp_cfg.enabled {
                if let Ok(out) = open_wasapi_exclusive_output(
                    dev_id.as_deref(),
                    dec.dop_carrier_rate,
                    24,
                    true,
                    Arc::clone(ring),
                    Arc::clone(metrics),
                    Arc::clone(dsp),
                    Arc::clone(spectrum),
                ) {
                    return Ok(out);
                }
            }

            match open_wasapi_exclusive_output(
                dev_id.as_deref(),
                wanted_sr,
                dec.bit_depth.max(24),
                false,
                Arc::clone(ring),
                Arc::clone(metrics),
                Arc::clone(dsp),
                Arc::clone(spectrum),
            ) {
                Ok(out) => {
                    dsp.lock().update(out.output_sample_rate, dsp_cfg.clone());
                    return Ok(out);
                }
                Err(err) => {
                    *metrics.last_error.write() = Some(format!(
                        "WASAPI Exclusive unavailable ({err}) — switched to WASAPI Shared"
                    ));
                }
            }
        }

        let out = open_cpal_shared_output(
            dev_id.as_deref(),
            wanted_sr,
            Arc::clone(ring),
            Arc::clone(metrics),
            Arc::clone(dsp),
            Arc::clone(spectrum),
        )?;
        dsp.lock().update(out.output_sample_rate, dsp_cfg.clone());
        Ok(out)
    };

    let update_signal_path = |dec: &DecoderSession,
                              out: &ActiveOutput,
                              metrics: &Arc<SharedAudioMetrics>,
                              dsp: &Arc<Mutex<DspPipeline>>,
                              settings: &AudioEngineSettings| {
        let mut stages: Vec<String> = Vec::new();
        if dec.is_dsd {
            if out.is_dop {
                stages.push("DoP v1.1 Native".into());
            } else {
                stages.push(format!("64-bit FIR → {}k", dec.sample_rate / 1000));
            }
        }
        if !out.is_dop && dec.sample_rate != out.output_sample_rate {
            stages.push(format!("rubato 64-bit → {}k", out.output_sample_rate / 1000));
        }
        if settings.replay_gain_mode != "off" && !out.is_dop {
            stages.push(format!("RG {}", settings.replay_gain_mode.to_uppercase()));
        }
        if settings.tuning_432hz && !out.is_dop {
            stages.push("432 Hz".into());
        } else if ((settings.playback_speed - 1.0).abs() > 0.01
            || settings.pitch_semitones.abs() > 0.05)
            && !out.is_dop
        {
            stages.push(format!("{:.2}x", settings.playback_speed));
        }
        let dsp_label = dsp.lock().summary_label(out.is_bit_perfect && !dsp.lock().is_active());
        if stages.is_empty() {
            stages.push(dsp_label);
        } else if dsp.lock().is_active() && !out.is_dop {
            stages.push(dsp_label);
        }

        *metrics.signal_path.write() = SignalPathInfo {
            source_format: dec.codec_name.clone(),
            source_sample_rate: dec.source_display_sr,
            source_bit_depth: dec.bit_depth,
            source_channels: dec.channels as u16,
            source_bitrate_kbps: dec.bitrate_kbps,
            dsp_stage: stages.join(" · "),
            output_device: out.output_device_name.clone(),
            output_mode: out.output_mode.clone(),
            output_sample_rate: out.output_sample_rate,
            output_bit_depth: out.output_bit_depth,
            is_bit_perfect: out.is_bit_perfect
                && !dsp.lock().is_active()
                && settings.replay_gain_mode == "off"
                && (settings.playback_speed - 1.0).abs() < 0.002
                && !settings.tuning_432hz,
            quality_tier: quality_tier(&dec.codec_name, dec.source_display_sr, dec.bit_depth),
        };
    };

    let ensure_resampler = |resamp: &mut Option<SincResampler64>, src_sr: u32, out_sr: u32| {
        if src_sr == out_sr {
            *resamp = None;
            return;
        }
        let need_new = match resamp {
            Some(r) => r.src_sr != src_sr || r.out_sr != out_sr,
            None => true,
        };
        if need_new {
            *resamp = SincResampler64::new(src_sr, out_sr).ok();
        }
    };

    // Helper: process decoded stereo PCM through ReplayGain -> rubato 64-bit Sinc -> WSOLA Time/Pitch
    let process_pcm_stage = |raw: &[f32],
                             rg_lin: f32,
                             resamp: &mut Option<SincResampler64>,
                             tp: &mut TimePitchProcessor,
                             r_scratch: &mut Vec<f32>,
                             t_scratch: &mut Vec<f32>|
     -> Vec<f32> {
        let mut gained: Vec<f32> = if (rg_lin - 1.0).abs() > 0.001 {
            raw.iter().map(|&s| (s * rg_lin).clamp(-1.0, 1.0)).collect()
        } else {
            raw.to_vec()
        };

        if let Some(ref mut r) = resamp {
            r.process_interleaved(&gained, r_scratch);
            std::mem::swap(&mut gained, r_scratch);
        }

        if !tp.is_bypass() {
            tp.process_interleaved(&gained, t_scratch);
            std::mem::swap(&mut gained, t_scratch);
        }
        gained
    };

    loop {
        let cmd_opt = if metrics.is_playing.load(Ordering::Relaxed) {
            rx.try_recv().ok()
        } else {
            rx.recv_timeout(Duration::from_millis(25)).ok()
        };

        if let Some(cmd) = cmd_opt {
            match cmd {
                AudioCommand::Load {
                    track,
                    autoplay,
                    start_pos_ms,
                } => {
                    *metrics.last_error.write() = None;
                    metrics.ab_loop_a_ms.store(u64::MAX, Ordering::Relaxed);
                    metrics.ab_loop_b_ms.store(u64::MAX, Ordering::Relaxed);
                    preloaded = None;
                    if let Some(mut old) = active_output.take() {
                        old.shutdown();
                    }

                    match DecoderSession::open(&track) {
                        Ok(mut session) => {
                            if start_pos_ms > 0 {
                                let _ = session.seek(start_pos_ms);
                            }
                            base_seek_ms = start_pos_ms;
                            current_rg_lin = compute_replay_gain_linear(&track, &settings);
                            leading_silence_active = settings.skip_silence && start_pos_ms == 0;
                            leading_skipped_frames = 0;
                            trailing_silent_frames = 0;
                            metrics
                                .duration_ms
                                .store(session.duration_ms, Ordering::Relaxed);
                            metrics.position_ms.store(start_pos_ms, Ordering::Relaxed);

                            let want_dop = session.is_dsd
                                && metrics.exclusive_mode.load(Ordering::Relaxed)
                                && settings.dsd_mode == "dop_auto"
                                && !latest_dsp_cfg.enabled;

                            let new_ring = Arc::new(Mutex::new(SharedRingBuffer::new(
                                if want_dop {
                                    session.dop_carrier_rate
                                } else {
                                    session.sample_rate
                                },
                                want_dop,
                            )));

                            ring = new_ring;
                            match rebuild_output(
                                &session,
                                &metrics,
                                &ring,
                                &dsp,
                                &spectrum,
                                &latest_dsp_cfg,
                                &settings,
                            ) {
                                Ok(out) => {
                                    current_out_sr = out.output_sample_rate;
                                    {
                                        let mut r = ring.lock();
                                        r.out_sample_rate = out.output_sample_rate;
                                        r.is_dop_mode = out.is_dop;
                                        r.max_samples = (out.output_sample_rate as usize).max(44100) * 6;
                                        r.target_fade = if autoplay { 1.0 } else { 0.0 };
                                        r.fade_gain = 0.0;
                                    }
                                    ensure_resampler(
                                        &mut resampler,
                                        session.sample_rate,
                                        out.output_sample_rate,
                                    );
                                    time_pitch.reconfigure_sizes(out.output_sample_rate);
                                    time_pitch.set_params(
                                        settings.playback_speed,
                                        settings.pitch_semitones,
                                        settings.tuning_432hz,
                                    );

                                    // Pre-fill ~220ms before unmuting so start is instantaneous & glitch-free
                                    if out.is_dop {
                                        let target = (out.output_sample_rate as usize / 4) * 2;
                                        while ring.lock().dop_samples.len() < target && !session.eof
                                        {
                                            if matches!(
                                                session.decode_next_dop(
                                                    &mut dop_scratch,
                                                    &mut dop_mon_scratch
                                                ),
                                                Ok(true)
                                            ) {
                                                let mut r = ring.lock();
                                                r.dop_samples.extend(&dop_scratch);
                                                r.dop_monitor.extend(&dop_mon_scratch);
                                            } else {
                                                ring.lock().eof_reached = true;
                                                break;
                                            }
                                        }
                                    } else {
                                        let target = (out.output_sample_rate as usize / 4) * 2;
                                        while ring.lock().samples.len() < target && !session.eof {
                                            match session.decode_next_stereo(&mut decode_scratch) {
                                                Ok(true) => {
                                                    if leading_silence_active {
                                                        if let Some(first_active) =
                                                            find_first_non_silent_frame(&decode_scratch)
                                                        {
                                                            leading_silence_active = false;
                                                            let sliced = &decode_scratch[first_active * 2..];
                                                            let processed = process_pcm_stage(
                                                                sliced,
                                                                current_rg_lin,
                                                                &mut resampler,
                                                                &mut time_pitch,
                                                                &mut resamp_scratch,
                                                                &mut tp_scratch,
                                                            );
                                                            ring.lock().samples.extend(&processed);
                                                        } else {
                                                            leading_skipped_frames +=
                                                                (decode_scratch.len() / 2) as u64;
                                                            if leading_skipped_frames
                                                                > session.sample_rate as u64 * 15
                                                            {
                                                                leading_silence_active = false;
                                                            }
                                                        }
                                                    } else {
                                                        let processed = process_pcm_stage(
                                                            &decode_scratch,
                                                            current_rg_lin,
                                                            &mut resampler,
                                                            &mut time_pitch,
                                                            &mut resamp_scratch,
                                                            &mut tp_scratch,
                                                        );
                                                        ring.lock().samples.extend(&processed);
                                                    }
                                                }
                                                _ => {
                                                    ring.lock().eof_reached = true;
                                                    break;
                                                }
                                            }
                                        }
                                    }

                                    update_signal_path(&session, &out, &metrics, &dsp, &settings);
                                    active_output = Some(out);
                                    metrics.is_playing.store(autoplay, Ordering::Relaxed);
                                }
                                Err(err) => {
                                    *metrics.last_error.write() = Some(err);
                                    metrics.is_playing.store(false, Ordering::Relaxed);
                                }
                            }

                            // Spawn async real full-track amplitude waveform analyzer
                            let wf_path = track
                                .cue_source_path
                                .clone()
                                .unwrap_or_else(|| track.path.clone());
                            let wf_metrics = Arc::clone(&metrics);
                            *wf_metrics.waveform_peaks.write() = Vec::new();
                            thread::spawn(move || {
                                let peaks = compute_waveform_peaks(&wf_path, 120);
                                *wf_metrics.waveform_peaks.write() = peaks;
                            });

                            decoder = Some(session);
                        }
                        Err(err) => {
                            *metrics.last_error.write() = Some(err);
                            metrics.is_playing.store(false, Ordering::Relaxed);
                            decoder = None;
                        }
                    }
                }
                AudioCommand::PreloadNext(next_opt) => {
                    preloaded = next_opt.and_then(|t| {
                        DecoderSession::open(&t)
                            .ok()
                            .map(|session| PreloadedNext { track: t, session })
                    });
                }
                AudioCommand::Play => {
                    if decoder.is_some() {
                        ring.lock().target_fade = 1.0;
                        metrics.is_playing.store(true, Ordering::Relaxed);
                    }
                }
                AudioCommand::Pause => {
                    ring.lock().target_fade = 0.0;
                    metrics.is_playing.store(false, Ordering::Relaxed);
                }
                AudioCommand::Seek(pos_ms) => {
                    if let Some(ref mut dec) = decoder {
                        let clamped = pos_ms.min(dec.duration_ms);
                        if dec.seek(clamped).is_ok() {
                            base_seek_ms = clamped;
                            leading_silence_active = false;
                            trailing_silent_frames = 0;
                            if let Some(ref mut r) = resampler {
                                r.reset();
                            }
                            time_pitch.reset();
                            let mut r = ring.lock();
                            r.clear();
                            r.played_frames = 0;
                            r.fade_gain = 0.0;
                            metrics.position_ms.store(clamped, Ordering::Relaxed);
                        }
                    }
                }
                AudioCommand::SetVolume(vol) => {
                    metrics
                        .volume_bits
                        .store(vol.clamp(0.0, 1.0).to_bits(), Ordering::Relaxed);
                }
                AudioCommand::SetMuted(m) => {
                    metrics.muted.store(m, Ordering::Relaxed);
                }
                AudioCommand::SetOutputDevice(dev_id) => {
                    *metrics.selected_device_id.write() = dev_id;
                    if let Some(ref dec) = decoder {
                        if let Some(mut old) = active_output.take() {
                            old.shutdown();
                        }
                        if let Ok(out) = rebuild_output(
                            dec,
                            &metrics,
                            &ring,
                            &dsp,
                            &spectrum,
                            &latest_dsp_cfg,
                            &settings,
                        ) {
                            current_out_sr = out.output_sample_rate;
                            ring.lock().out_sample_rate = out.output_sample_rate;
                            ring.lock().is_dop_mode = out.is_dop;
                            ensure_resampler(&mut resampler, dec.sample_rate, out.output_sample_rate);
                            time_pitch.reconfigure_sizes(out.output_sample_rate);
                            update_signal_path(dec, &out, &metrics, &dsp, &settings);
                            active_output = Some(out);
                        }
                    }
                }
                AudioCommand::SetExclusiveMode(excl) => {
                    metrics.exclusive_mode.store(excl, Ordering::Relaxed);
                    *metrics.last_error.write() = None;
                    if let Some(ref dec) = decoder {
                        if let Some(mut old) = active_output.take() {
                            old.shutdown();
                        }
                        if let Ok(out) = rebuild_output(
                            dec,
                            &metrics,
                            &ring,
                            &dsp,
                            &spectrum,
                            &latest_dsp_cfg,
                            &settings,
                        ) {
                            current_out_sr = out.output_sample_rate;
                            ring.lock().out_sample_rate = out.output_sample_rate;
                            ring.lock().is_dop_mode = out.is_dop;
                            ensure_resampler(&mut resampler, dec.sample_rate, out.output_sample_rate);
                            time_pitch.reconfigure_sizes(out.output_sample_rate);
                            update_signal_path(dec, &out, &metrics, &dsp, &settings);
                            active_output = Some(out);
                        }
                    }
                }
                AudioCommand::UpdateDsp(cfg) => {
                    latest_dsp_cfg = cfg.clone();
                    let sr = active_output
                        .as_ref()
                        .map(|o| o.output_sample_rate)
                        .unwrap_or(current_out_sr);
                    dsp.lock().update(sr, cfg);
                    if let (Some(ref dec), Some(ref out)) = (&decoder, &active_output) {
                        update_signal_path(dec, out, &metrics, &dsp, &settings);
                    }
                }
                AudioCommand::UpdateEngineSettings(new_settings) => {
                    let rate_mode_changed = new_settings.resampler_mode != settings.resampler_mode
                        || new_settings.dsd_mode != settings.dsd_mode;
                    settings = new_settings.clone();
                    *metrics.engine_settings.write() = new_settings;
                    time_pitch.set_params(
                        settings.playback_speed,
                        settings.pitch_semitones,
                        settings.tuning_432hz,
                    );
                    if let Some(ref dec) = decoder {
                        current_rg_lin = compute_replay_gain_linear(&dec.track, &settings);
                        if rate_mode_changed {
                            if let Some(mut old) = active_output.take() {
                                old.shutdown();
                            }
                            if let Ok(out) = rebuild_output(
                                dec,
                                &metrics,
                                &ring,
                                &dsp,
                                &spectrum,
                                &latest_dsp_cfg,
                                &settings,
                            ) {
                                current_out_sr = out.output_sample_rate;
                                ring.lock().out_sample_rate = out.output_sample_rate;
                                ring.lock().is_dop_mode = out.is_dop;
                                ensure_resampler(
                                    &mut resampler,
                                    dec.sample_rate,
                                    out.output_sample_rate,
                                );
                                update_signal_path(dec, &out, &metrics, &dsp, &settings);
                                active_output = Some(out);
                            }
                        } else if let Some(ref out) = active_output {
                            update_signal_path(dec, out, &metrics, &dsp, &settings);
                        }
                    }
                }
                AudioCommand::SetAbLoop(a, b) => {
                    metrics
                        .ab_loop_a_ms
                        .store(a.unwrap_or(u64::MAX), Ordering::Relaxed);
                    metrics
                        .ab_loop_b_ms
                        .store(b.unwrap_or(u64::MAX), Ordering::Relaxed);
                }
                AudioCommand::SetSleepTimer(end_epoch) => {
                    metrics
                        .sleep_timer_end_epoch_ms
                        .store(end_epoch.unwrap_or(0), Ordering::Relaxed);
                    if end_epoch.is_none() {
                        ring.lock().sleep_fade_gain = 1.0;
                    }
                }
                AudioCommand::Stop => {
                    metrics.is_playing.store(false, Ordering::Relaxed);
                    if let Some(mut old) = active_output.take() {
                        old.shutdown();
                    }
                    decoder = None;
                    preloaded = None;
                    metrics.position_ms.store(0, Ordering::Relaxed);
                    metrics.duration_ms.store(0, Ordering::Relaxed);
                }
            }
            continue;
        }

        // Sleep timer graceful 3-second fade-out & pause
        let sleep_end = metrics.sleep_timer_end_epoch_ms.load(Ordering::Relaxed);
        if sleep_end > 0 && metrics.is_playing.load(Ordering::Relaxed) {
            let now = now_epoch_ms();
            if now >= sleep_end {
                metrics.sleep_timer_end_epoch_ms.store(0, Ordering::Relaxed);
                ring.lock().sleep_fade_gain = 1.0;
                ring.lock().target_fade = 0.0;
                metrics.is_playing.store(false, Ordering::Relaxed);
            } else if sleep_end - now <= 3000 {
                let frac = (sleep_end - now) as f32 / 3000.0;
                ring.lock().sleep_fade_gain = frac.clamp(0.0, 1.0);
            } else {
                ring.lock().sleep_fade_gain = 1.0;
            }
        }

        // Keep ring buffer comfortably filled while decoding (+ true 0ms Gapless / Crossfade!)
        let mut try_gapless_splice = false;
        if let Some(ref mut dec) = decoder {
            let is_dop = active_output.as_ref().map(|o| o.is_dop).unwrap_or(false);
            let need_more = {
                let r = ring.lock();
                if is_dop {
                    !dec.eof && r.dop_samples.len() < r.max_samples / 2
                } else {
                    !dec.eof && r.samples.len() < r.max_samples / 2
                }
            };

            if need_more {
                if is_dop {
                    match dec.decode_next_dop(&mut dop_scratch, &mut dop_mon_scratch) {
                        Ok(true) => {
                            let mut r = ring.lock();
                            r.dop_samples.extend(&dop_scratch);
                            r.dop_monitor.extend(&dop_mon_scratch);
                        }
                        _ => {
                            ring.lock().eof_reached = true;
                        }
                    }
                } else {
                    match dec.decode_next_stereo(&mut decode_scratch) {
                        Ok(true) => {
                            // Leading silence skip
                            let slice_to_use = if leading_silence_active {
                                if let Some(idx) = find_first_non_silent_frame(&decode_scratch) {
                                    leading_silence_active = false;
                                    &decode_scratch[idx * 2..]
                                } else {
                                    leading_skipped_frames += (decode_scratch.len() / 2) as u64;
                                    if leading_skipped_frames > dec.sample_rate as u64 * 15 {
                                        leading_silence_active = false;
                                        &decode_scratch[..]
                                    } else {
                                        &[]
                                    }
                                }
                            } else {
                                &decode_scratch[..]
                            };

                            // Trailing silence early-advance (within last 12 seconds)
                            if settings.skip_silence && !slice_to_use.is_empty() && dec.duration_ms > 15_000 {
                                let decoded_ms =
                                    (dec.decoded_frames_from_start * 1000) / dec.sample_rate.max(1) as u64;
                                if dec.duration_ms.saturating_sub(decoded_ms) <= 12_000 {
                                    let peak = slice_to_use
                                        .iter()
                                        .fold(0.0_f32, |m, &x| m.max(x.abs()));
                                    if peak < 0.0025 {
                                        trailing_silent_frames += (slice_to_use.len() / 2) as u64;
                                        if trailing_silent_frames > (dec.sample_rate as u64 * 7) / 10 {
                                            dec.eof = true;
                                        }
                                    } else {
                                        trailing_silent_frames = 0;
                                    }
                                }
                            }

                            if !slice_to_use.is_empty() {
                                let processed = process_pcm_stage(
                                    slice_to_use,
                                    current_rg_lin,
                                    &mut resampler,
                                    &mut time_pitch,
                                    &mut resamp_scratch,
                                    &mut tp_scratch,
                                );
                                if !processed.is_empty() {
                                    ring.lock().samples.extend(&processed);
                                }
                            }
                        }
                        _ => {
                            // Flush any remaining resampler samples cleanly
                            if let Some(ref mut r) = resampler {
                                r.flush(&mut resamp_scratch);
                                if !resamp_scratch.is_empty() {
                                    ring.lock().samples.extend(&resamp_scratch);
                                }
                            }
                            if settings.gapless_enabled && !is_dop && preloaded.is_some() {
                                try_gapless_splice = true;
                            } else {
                                ring.lock().eof_reached = true;
                            }
                        }
                    }
                }
            } else {
                thread::sleep(Duration::from_millis(8));
            }
        }

        // True 0ms Gapless / Equal-Power Crossfade splice into the active stream!
        if try_gapless_splice {
            let can_splice = match (&preloaded, &active_output) {
                (Some(next), Some(out)) => {
                    // In WASAPI Exclusive, only splice gaplessly if sample rate matches DAC hardware clock!
                    !out.is_bit_perfect || desired_target_rate(&next.session, &settings) == out.output_sample_rate
                }
                _ => false,
            };

            if can_splice {
                if let Some(mut next) = preloaded.take() {
                    ensure_resampler(&mut resampler, next.session.sample_rate, current_out_sr);
                    let next_rg = compute_replay_gain_linear(&next.track, &settings);
                    current_rg_lin = next_rg;
                    let mut incoming_pcm = Vec::<f32>::new();
                    let target_xfade_frames = ((settings.crossfade_ms as u64
                        * current_out_sr as u64)
                        / 1000) as usize;
                    let preload_frames = target_xfade_frames.max(current_out_sr as usize / 3);

                    while incoming_pcm.len() < preload_frames * 2 && !next.session.eof {
                        match next.session.decode_next_stereo(&mut decode_scratch) {
                            Ok(true) => {
                                let processed = process_pcm_stage(
                                    &decode_scratch,
                                    next_rg,
                                    &mut resampler,
                                    &mut time_pitch,
                                    &mut resamp_scratch,
                                    &mut tp_scratch,
                                );
                                incoming_pcm.extend(&processed);
                            }
                            _ => break,
                        }
                    }

                    {
                        let mut r = ring.lock();
                        let cur_buffered_frames = (r.samples.len() / 2) as u64;
                        let boundary = r.played_frames + cur_buffered_frames;
                        if target_xfade_frames > 0 {
                            r.splice_equal_power_crossfade(&incoming_pcm, target_xfade_frames);
                        } else {
                            r.samples.extend(&incoming_pcm);
                        }
                        r.eof_reached = false;
                        r.gapless_boundary_frame = Some(boundary);
                        r.gapless_next_duration_ms = next.session.duration_ms;
                    }

                    if let Some(ref out) = active_output {
                        update_signal_path(&next.session, out, &metrics, &dsp, &settings);
                    }
                    // Refresh waveform peaks for the gaplessly spliced track
                    let wf_path = next
                        .track
                        .cue_source_path
                        .clone()
                        .unwrap_or_else(|| next.track.path.clone());
                    let wf_metrics = Arc::clone(&metrics);
                    thread::spawn(move || {
                        let peaks = compute_waveform_peaks(&wf_path, 120);
                        *wf_metrics.waveform_peaks.write() = peaks;
                    });

                    decoder = Some(next.session);
                    trailing_silent_frames = 0;
                    leading_silence_active = false;
                }
            } else {
                ring.lock().eof_reached = true;
            }
        }

        // Update position, check A-B loop, check Gapless boundary crossing, check natural EOF
        if let Some(ref mut dec) = decoder {
            let (played_frames, eof_done, crossed_gapless) = {
                let mut r = ring.lock();
                let crossed = match r.gapless_boundary_frame {
                    Some(b) if r.played_frames >= b => {
                        let overshoot = r.played_frames - b;
                        r.played_frames = overshoot;
                        r.gapless_boundary_frame = None;
                        Some(r.gapless_next_duration_ms)
                    }
                    _ => None,
                };
                let rem_len = if r.is_dop_mode {
                    r.dop_samples.len()
                } else {
                    r.samples.len()
                };
                (r.played_frames, r.eof_reached && rem_len < 4, crossed)
            };

            if let Some(new_dur) = crossed_gapless {
                base_seek_ms = 0;
                metrics.duration_ms.store(new_dur, Ordering::Relaxed);
                metrics.position_ms.store(0, Ordering::Relaxed);
                metrics.gapless_advanced_counter.fetch_add(1, Ordering::SeqCst);
            }

            let speed_scale = if active_output.as_ref().map(|o| o.is_dop).unwrap_or(false) {
                1.0
            } else {
                settings.playback_speed as f64
            };
            let elapsed_ms = ((played_frames as f64 * 1000.0 * speed_scale)
                / current_out_sr.max(1) as f64) as u64;
            let pos = base_seek_ms + elapsed_ms;
            metrics
                .position_ms
                .store(pos.min(dec.duration_ms.max(pos)), Ordering::Relaxed);

            // Check A-B Loop wrap-around
            let (ab_a, ab_b) = metrics.ab_loop();
            if let (Some(a), Some(b)) = (ab_a, ab_b) {
                if b > a + 200 && pos >= b && metrics.is_playing.load(Ordering::Relaxed) {
                    if dec.seek(a).is_ok() {
                        base_seek_ms = a;
                        if let Some(ref mut r) = resampler {
                            r.reset();
                        }
                        time_pitch.reset();
                        let mut r = ring.lock();
                        r.clear();
                        r.played_frames = 0;
                        r.fade_gain = 0.0;
                        metrics.position_ms.store(a, Ordering::Relaxed);
                    }
                }
            }

            if eof_done && metrics.is_playing.load(Ordering::Relaxed) {
                metrics.is_playing.store(false, Ordering::Relaxed);
                metrics.track_ended_counter.fetch_add(1, Ordering::SeqCst);
            }
        }

        // Emit live 64-bin FFT spectrum at ~60 FPS (lock-free FFT outside spectrum mutex!)
        if last_spec_emit.elapsed() >= Duration::from_millis(16) {
            last_spec_emit = Instant::now();
            let playing = metrics.is_playing.load(Ordering::Relaxed);
            let frame = if playing {
                let sr = active_output
                    .as_ref()
                    .map(|o| o.output_sample_rate)
                    .unwrap_or(current_out_sr);
                let (pl, pr) = spectrum.lock().snapshot(&mut snap_pre, &mut snap_post);
                spec_proc.compute_from_snapshot(&snap_pre, &snap_post, pl, pr, sr)
            } else {
                spec_proc.decay_idle()
            };
            *metrics.spectrum.write() = frame;
        }
    }
}

fn find_first_non_silent_frame(interleaved: &[f32]) -> Option<usize> {
    const THRESH: f32 = 0.0025; // ~ -52 dBFS
    for (i, frame) in interleaved.chunks_exact(2).enumerate() {
        if frame[0].abs() >= THRESH || frame[1].abs() >= THRESH {
            return Some(i);
        }
    }
    None
}

fn open_cpal_shared_output(
    dev_id: Option<&str>,
    preferred_sr: u32,
    ring: Arc<Mutex<SharedRingBuffer>>,
    metrics: Arc<SharedAudioMetrics>,
    dsp: Arc<Mutex<DspPipeline>>,
    spectrum: Arc<Mutex<RealtimeSpectrum>>,
) -> Result<ActiveOutput, String> {
    let host = cpal::default_host();
    let device = dev_id
        .and_then(|wanted| {
            host.output_devices()
                .ok()?
                .find(|d| d.name().ok().as_deref() == Some(wanted))
        })
        .or_else(|| host.default_output_device())
        .ok_or_else(|| "No audio output device available".to_string())?;

    let dev_name = device.name().unwrap_or_else(|_| "System Default".into());
    let default_cfg = device
        .default_output_config()
        .map_err(|e| format!("Output config error: {e}"))?;

    let out_sr = default_cfg.sample_rate().0;
    let out_ch = default_cfg.channels() as usize;
    let config: cpal::StreamConfig = default_cfg.clone().into();
    let _ = preferred_sr;

    let err_fn = |err| {
        tracing::warn!("Audio stream error: {err}");
    };

    let process_fill = move |data: &mut [f32]| {
        let playing = metrics.is_playing.load(Ordering::Relaxed);
        let muted = metrics.muted.load(Ordering::Relaxed);
        let vol = if muted { 0.0 } else { metrics.volume() };
        let mut r = ring.lock();
        let mut dsp_guard = dsp.lock();
        let mut spec_guard = spectrum.lock();
        // 140ms logarithmic click-free micro-fade
        let fade_step = 1.0 / (out_sr as f32 * 0.140).max(1.0);
        let sleep_gain = r.sleep_fade_gain;

        for frame in data.chunks_mut(out_ch) {
            if !playing && r.fade_gain <= 0.0005 {
                for s in frame.iter_mut() {
                    *s = 0.0;
                }
                continue;
            }
            if playing {
                r.fade_gain = (r.fade_gain + fade_step).min(1.0);
            } else {
                r.fade_gain = (r.fade_gain - fade_step).max(0.0);
            }
            let curved_fade = r.fade_gain * r.fade_gain.sqrt(); // smooth 1.5-power log-like curve

            let (raw_l, raw_r) = r.pop_stereo_frame().unwrap_or((0.0, 0.0));
            let pre_mono = 0.5 * (raw_l + raw_r);
            let (dl, dr) = dsp_guard.process_sample(raw_l as f64, raw_r as f64);
            let gain = (vol * curved_fade * sleep_gain) as f64;
            let out_l = (dl * gain).clamp(-1.0, 1.0) as f32;
            let out_r = (dr * gain).clamp(-1.0, 1.0) as f32;
            spec_guard.push(pre_mono, out_l, out_r);

            if out_ch == 1 {
                frame[0] = 0.5 * (out_l + out_r);
            } else {
                frame[0] = out_l;
                frame[1] = out_r;
                for extra in frame.iter_mut().skip(2) {
                    *extra = 0.0;
                }
            }
        }
    };

    let stream = match default_cfg.sample_format() {
        cpal::SampleFormat::F32 => device
            .build_output_stream(
                &config,
                move |data: &mut [f32], _| process_fill(data),
                err_fn,
                None,
            )
            .map_err(|e| format!("Failed to build f32 stream: {e}"))?,
        cpal::SampleFormat::I16 => {
            let mut f32_buf = Vec::new();
            let fill = process_fill;
            device
                .build_output_stream(
                    &config,
                    move |data: &mut [i16], _| {
                        f32_buf.resize(data.len(), 0.0);
                        fill(&mut f32_buf);
                        for (dst, &src) in data.iter_mut().zip(f32_buf.iter()) {
                            *dst = (src.clamp(-1.0, 1.0) * i16::MAX as f32) as i16;
                        }
                    },
                    err_fn,
                    None,
                )
                .map_err(|e| format!("Failed to build i16 stream: {e}"))?
        }
        cpal::SampleFormat::U16 => {
            let mut f32_buf = Vec::new();
            let fill = process_fill;
            device
                .build_output_stream(
                    &config,
                    move |data: &mut [u16], _| {
                        f32_buf.resize(data.len(), 0.0);
                        fill(&mut f32_buf);
                        for (dst, &src) in data.iter_mut().zip(f32_buf.iter()) {
                            *dst = ((src.clamp(-1.0, 1.0) * 0.5 + 0.5) * u16::MAX as f32) as u16;
                        }
                    },
                    err_fn,
                    None,
                )
                .map_err(|e| format!("Failed to build u16 stream: {e}"))?
        }
        fmt => return Err(format!("Unsupported output format: {fmt:?}")),
    };

    stream
        .play()
        .map_err(|e| format!("Failed to start output stream: {e}"))?;

    Ok(ActiveOutput {
        _cpal_stream: Some(stream),
        wasapi_stop: None,
        wasapi_thread: None,
        output_sample_rate: out_sr,
        output_bit_depth: 32,
        output_device_name: dev_name,
        output_mode: if cfg!(target_os = "windows") {
            "WASAPI Shared".into()
        } else if cfg!(target_os = "macos") {
            "CoreAudio Shared".into()
        } else {
            "System Shared".into()
        },
        is_bit_perfect: false,
        is_dop: false,
    })
}

/// True Windows WASAPI Exclusive Event-Driven Bit-Perfect Output (PCM & DoP v1.1!).
#[cfg(target_os = "windows")]
#[allow(clippy::too_many_arguments)]
fn open_wasapi_exclusive_output(
    dev_id: Option<&str>,
    source_sr: u32,
    source_bd: u32,
    dop_mode: bool,
    ring: Arc<Mutex<SharedRingBuffer>>,
    metrics: Arc<SharedAudioMetrics>,
    dsp: Arc<Mutex<DspPipeline>>,
    spectrum: Arc<Mutex<RealtimeSpectrum>>,
) -> Result<ActiveOutput, String> {
    use wasapi::{Direction, SampleType, ShareMode, WaveFormat};

    let (init_tx, init_rx) = mpsc::channel::<Result<(String, u32, u32), String>>();
    let stop_flag = Arc::new(AtomicBool::new(false));
    let stop_bg = Arc::clone(&stop_flag);
    let wanted_name = dev_id.map(|s| s.to_string());

    let handle = thread::Builder::new()
        .name("auralis-wasapi-exclusive".into())
        .spawn(move || {
            let _ = wasapi::initialize_mta();
            let device = match (|| -> Result<wasapi::Device, String> {
                if let Some(ref wanted) = wanted_name {
                    let col = wasapi::DeviceCollection::new(&Direction::Render)
                        .map_err(|e| format!("Enumerate error: {e}"))?;
                    for i in 0..col.get_nbr_devices().unwrap_or(0) {
                        if let Ok(d) = col.get_device_at_index(i) {
                            if d.get_friendlyname().ok().as_deref() == Some(wanted.as_str()) {
                                return Ok(d);
                            }
                        }
                    }
                }
                wasapi::get_default_device(&Direction::Render)
                    .map_err(|e| format!("Default render device error: {e}"))
            })() {
                Ok(d) => d,
                Err(e) => {
                    let _ = init_tx.send(Err(e));
                    return;
                }
            };

            let dev_name = device
                .get_friendlyname()
                .unwrap_or_else(|_| "WASAPI Exclusive Device".into());
            let mut audio_client = match device.get_iaudioclient() {
                Ok(c) => c,
                Err(e) => {
                    let _ = init_tx.send(Err(format!("IAudioClient error: {e}")));
                    return;
                }
            };

            let candidates: Vec<(usize, usize, SampleType)> = if dop_mode {
                // DoP v1.1 strictly requires 24-bit or 32-bit integer PCM container (zero float/dither!)
                vec![(24, 32, SampleType::Int), (32, 32, SampleType::Int)]
            } else if source_bd <= 16 {
                vec![
                    (16, 16, SampleType::Int),
                    (24, 32, SampleType::Int),
                    (32, 32, SampleType::Int),
                    (32, 32, SampleType::Float),
                ]
            } else {
                vec![
                    (32, 32, SampleType::Int),
                    (24, 32, SampleType::Int),
                    (32, 32, SampleType::Float),
                    (16, 16, SampleType::Int),
                ]
            };

            let mut chosen: Option<(WaveFormat, usize, usize, SampleType)> = None;
            for (valid_bits, store_bits, stype) in candidates {
                let wf = WaveFormat::new(store_bits, valid_bits, &stype, source_sr as usize, 2, None);
                if matches!(
                    audio_client.is_supported(&wf, &ShareMode::Exclusive),
                    Ok(None)
                ) {
                    chosen = Some((wf, valid_bits, store_bits, stype));
                    break;
                }
            }

            let (wave_fmt, valid_bits, store_bits, sample_type) = match chosen {
                Some(c) => c,
                None => {
                    let _ = init_tx.send(Err(format!(
                        "Device does not support {}Hz{} exclusive mode",
                        source_sr,
                        if dop_mode { " DoP" } else { "" }
                    )));
                    return;
                }
            };

            let (_def_time, min_time) = audio_client.get_periods().unwrap_or((100_000, 100_000));
            let period = min_time.max(100_000);
            if let Err(e) = audio_client.initialize_client(
                &wave_fmt,
                period,
                &Direction::Render,
                &ShareMode::Exclusive,
                true,
            ) {
                let _ = init_tx.send(Err(format!("Exclusive init failed: {e}")));
                return;
            }

            let event = match audio_client.set_get_eventhandle() {
                Ok(ev) => ev,
                Err(e) => {
                    let _ = init_tx.send(Err(format!("Event handle error: {e}")));
                    return;
                }
            };
            let render_client = match audio_client.get_audiorenderclient() {
                Ok(rc) => rc,
                Err(e) => {
                    let _ = init_tx.send(Err(format!("Render client error: {e}")));
                    return;
                }
            };
            let buffer_frames = audio_client.get_bufferframecount().unwrap_or(512) as usize;
            if let Err(e) = audio_client.start_stream() {
                let _ = init_tx.send(Err(format!("Start stream failed: {e}")));
                return;
            }

            let _ = init_tx.send(Ok((dev_name, source_sr, valid_bits as u32)));

            let bytes_per_sample = store_bits / 8;
            let mut byte_buf = vec![0u8; buffer_frames * 2 * bytes_per_sample];
            let fade_step = 1.0 / (source_sr as f32 * 0.140).max(1.0);

            while !stop_bg.load(Ordering::Relaxed) {
                if event.wait_for_event(50).is_err() {
                    continue;
                }
                let playing = metrics.is_playing.load(Ordering::Relaxed);
                let muted = metrics.muted.load(Ordering::Relaxed);
                let vol = if muted { 0.0 } else { metrics.volume() };

                let mut r = ring.lock();
                let mut dsp_guard = dsp.lock();
                let mut spec_guard = spectrum.lock();
                let sleep_gain = r.sleep_fade_gain;
                let frames_to_write = buffer_frames;
                byte_buf.resize(frames_to_write * 2 * bytes_per_sample, 0);

                if dop_mode {
                    // Pure Bit-Perfect DoP v1.1 24-in-32 raw integer frames (ZERO volume scaling!)
                    for f in 0..frames_to_write {
                        let (li, ri, ml, mr) = if playing && !muted {
                            r.pop_dop_frame().unwrap_or((0x0569_6900, 0x0569_6900, 0.0, 0.0))
                        } else {
                            (0x0569_6900, 0x0569_6900, 0.0, 0.0)
                        };
                        if playing {
                            spec_guard.push(0.5 * (ml + mr), ml, mr);
                        }
                        let base = f * 8;
                        byte_buf[base..base + 4].copy_from_slice(&li.to_le_bytes());
                        byte_buf[base + 4..base + 8].copy_from_slice(&ri.to_le_bytes());
                    }
                } else {
                    for f in 0..frames_to_write {
                        if playing {
                            r.fade_gain = (r.fade_gain + fade_step).min(1.0);
                        } else {
                            r.fade_gain = (r.fade_gain - fade_step).max(0.0);
                        }
                        let curved = r.fade_gain * r.fade_gain.sqrt();
                        let (raw_l, raw_r) = if playing || r.fade_gain > 0.0005 {
                            r.pop_stereo_frame().unwrap_or((0.0, 0.0))
                        } else {
                            (0.0, 0.0)
                        };
                        let (dl, dr) = dsp_guard.process_sample(raw_l as f64, raw_r as f64);
                        let g = (vol * curved * sleep_gain) as f64;
                        let l = (dl * g).clamp(-1.0, 1.0) as f32;
                        let r_s = (dr * g).clamp(-1.0, 1.0) as f32;
                        if playing {
                            spec_guard.push(0.5 * (raw_l + raw_r), l, r_s);
                        }

                        let base = f * 2 * bytes_per_sample;
                        match (store_bits, sample_type) {
                            (16, SampleType::Int) => {
                                let li = (l * i16::MAX as f32).round() as i16;
                                let ri = (r_s * i16::MAX as f32).round() as i16;
                                byte_buf[base..base + 2].copy_from_slice(&li.to_le_bytes());
                                byte_buf[base + 2..base + 4].copy_from_slice(&ri.to_le_bytes());
                            }
                            (32, SampleType::Int) => {
                                let li = (l as f64 * i32::MAX as f64).round() as i32;
                                let ri = (r_s as f64 * i32::MAX as f64).round() as i32;
                                byte_buf[base..base + 4].copy_from_slice(&li.to_le_bytes());
                                byte_buf[base + 4..base + 8].copy_from_slice(&ri.to_le_bytes());
                            }
                            (32, SampleType::Float) => {
                                byte_buf[base..base + 4].copy_from_slice(&l.to_le_bytes());
                                byte_buf[base + 4..base + 8].copy_from_slice(&r_s.to_le_bytes());
                            }
                            _ => {}
                        }
                    }
                }
                drop(spec_guard);
                drop(dsp_guard);
                drop(r);

                let _ = render_client.write_to_device(frames_to_write, &byte_buf, None);
            }

            let _ = audio_client.stop_stream();
        })
        .map_err(|e| format!("Thread spawn failed: {e}"))?;

    match init_rx.recv_timeout(Duration::from_secs(3)) {
        Ok(Ok((dev_name, sr, bd))) => Ok(ActiveOutput {
            _cpal_stream: None,
            wasapi_stop: Some(stop_flag),
            wasapi_thread: Some(handle),
            output_sample_rate: sr,
            output_bit_depth: bd,
            output_device_name: dev_name,
            output_mode: if dop_mode {
                "WASAPI Exclusive (DoP v1.1 Native DSD)".into()
            } else {
                "WASAPI Exclusive (Bit-Perfect)".into()
            },
            is_bit_perfect: true,
            is_dop: dop_mode,
        }),
        Ok(Err(e)) => {
            let _ = handle.join();
            Err(e)
        }
        Err(_) => {
            stop_flag.store(true, Ordering::SeqCst);
            Err("WASAPI Exclusive handshake timed out".into())
        }
    }
}

/// Computes normalized real full-track RMS/peak waveform bars (supports PCM & DSD!).
pub fn compute_waveform_peaks(file_path: &str, bars: usize) -> Vec<f32> {
    let real_path = file_path.split("#cue=").next().unwrap_or(file_path);
    let path = Path::new(real_path);

    if dsd::is_dsd_path(path) {
        if let Ok(mut dsd_sess) = DsdDecoderSession::open(path) {
            let mut raw_rms = Vec::with_capacity(512);
            let mut buf = Vec::with_capacity(1024);
            let mut chunks = 0usize;
            while matches!(dsd_sess.decode_next_pcm_stereo(&mut buf), Ok(true)) {
                chunks += 1;
                if chunks > 2500 {
                    break;
                }
                if !buf.is_empty() {
                    let sum_sq: f32 = buf.iter().step_by(8).map(|s| s * s).sum();
                    let n = (buf.len() / 8).max(1) as f32;
                    raw_rms.push((sum_sq / n).sqrt());
                }
            }
            return normalize_waveform_bins(raw_rms, bars);
        }
        return Vec::new();
    }

    let Ok(file) = File::open(path) else {
        return Vec::new();
    };
    let mss = MediaSourceStream::new(Box::new(file), Default::default());
    let mut hint = Hint::new();
    if let Some(ext) = path.extension().and_then(|e| e.to_str()) {
        hint.with_extension(ext);
    }
    let Ok(probed) = symphonia::default::get_probe().format(
        &hint,
        mss,
        &FormatOptions::default(),
        &MetadataOptions::default(),
    ) else {
        return Vec::new();
    };

    let mut format = probed.format;
    let Some(track) = format
        .tracks()
        .iter()
        .find(|t| t.codec_params.codec != CODEC_TYPE_NULL)
        .cloned()
    else {
        return Vec::new();
    };
    let Ok(mut decoder) =
        symphonia::default::get_codecs().make(&track.codec_params, &DecoderOptions::default())
    else {
        return Vec::new();
    };

    let mut raw_rms: Vec<f32> = Vec::with_capacity(2048);
    let mut sbuf: Option<SampleBuffer<f32>> = None;
    let mut packets_seen = 0usize;

    while let Ok(pkt) = format.next_packet() {
        if pkt.track_id() != track.id {
            continue;
        }
        packets_seen += 1;
        if packets_seen > 4000 && packets_seen % 3 != 0 {
            continue;
        }
        if let Ok(decoded) = decoder.decode(&pkt) {
            let spec = *decoded.spec();
            let frames = decoded.frames();
            let ch = spec.channels.count().max(1);
            let buf =
                sbuf.get_or_insert_with(|| SampleBuffer::new(decoded.capacity() as u64, spec));
            if buf.capacity() < frames * ch {
                *buf = SampleBuffer::new(decoded.capacity() as u64, spec);
            }
            buf.copy_interleaved_ref(decoded);
            let samples = buf.samples();
            let step = (samples.len() / 64).max(1);
            let mut sum_sq = 0.0_f32;
            let mut n = 0usize;
            for &s in samples.iter().step_by(step) {
                sum_sq += s * s;
                n += 1;
            }
            if n > 0 {
                raw_rms.push((sum_sq / n as f32).sqrt());
            }
        }
    }

    normalize_waveform_bins(raw_rms, bars)
}

fn normalize_waveform_bins(raw_rms: Vec<f32>, bars: usize) -> Vec<f32> {
    if raw_rms.is_empty() {
        return Vec::new();
    }
    let mut binned = vec![0.0_f32; bars];
    for i in 0..bars {
        let a = (i * raw_rms.len()) / bars;
        let b = (((i + 1) * raw_rms.len()) / bars)
            .max(a + 1)
            .min(raw_rms.len());
        let avg = raw_rms[a..b].iter().copied().sum::<f32>() / (b - a) as f32;
        binned[i] = avg;
    }

    let mut sorted = binned.clone();
    sorted.sort_by(|x, y| x.partial_cmp(y).unwrap_or(std::cmp::Ordering::Equal));
    let p10 = sorted[(sorted.len() as f32 * 0.10) as usize];
    let p96 = sorted[((sorted.len() as f32 * 0.96) as usize).min(sorted.len() - 1)];
    let span = (p96 - p10).max(0.02);

    binned
        .into_iter()
        .map(|v| {
            let norm = ((v - p10) / span).clamp(0.0, 1.0);
            0.12 + 0.88 * norm.powf(1.35)
        })
        .collect()
}
