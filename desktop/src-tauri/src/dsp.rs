use crate::models::{DspConfig, EqBand, EqFilterType, SpectrumFrame};
use rustfft::{num_complex::Complex, FftPlanner};
use std::f64::consts::PI;
use std::sync::Arc;

/// 64-bit Transposed Direct Form II Biquad filter with per-sample coefficient smoothing
/// (eliminates zipper noise & impulse pops during live EQ dragging).
#[derive(Debug, Clone, Copy)]
pub struct Biquad64 {
    b0: f64,
    b1: f64,
    b2: f64,
    a1: f64,
    a2: f64,
    tb0: f64,
    tb1: f64,
    tb2: f64,
    ta1: f64,
    ta2: f64,
    smooth_coeff: f64,
    z1_l: f64,
    z2_l: f64,
    z1_r: f64,
    z2_r: f64,
}

impl Default for Biquad64 {
    fn default() -> Self {
        Self {
            b0: 1.0,
            b1: 0.0,
            b2: 0.0,
            a1: 0.0,
            a2: 0.0,
            tb0: 1.0,
            tb1: 0.0,
            tb2: 0.0,
            ta1: 0.0,
            ta2: 0.0,
            smooth_coeff: 0.002,
            z1_l: 0.0,
            z2_l: 0.0,
            z1_r: 0.0,
            z2_r: 0.0,
        }
    }
}

impl Biquad64 {
    pub fn from_band(band: &EqBand, sample_rate: f64) -> Self {
        let smooth = (1.0 - (-1.0 / (sample_rate.max(8000.0) * 0.014)).exp()).clamp(0.0005, 0.05);
        if !band.enabled || band.gain_db.abs() < 0.01 || sample_rate <= 1000.0 {
            return Self {
                smooth_coeff: smooth,
                ..Self::default()
            };
        }
        let fc = band.freq_hz.clamp(16.0, sample_rate * 0.485);
        let q = band.q.clamp(0.2, 16.0);
        let gain_db = band.gain_db.clamp(-24.0, 24.0);

        let mut bq = match band.filter_type {
            EqFilterType::Peaking => Self::vicanek_peaking(fc, q, gain_db, sample_rate),
            EqFilterType::LowShelf => Self::rbj_low_shelf(fc, q, gain_db, sample_rate),
            EqFilterType::HighShelf => Self::rbj_high_shelf(fc, q, gain_db, sample_rate),
        };
        bq.tb0 = bq.b0;
        bq.tb1 = bq.b1;
        bq.tb2 = bq.b2;
        bq.ta1 = bq.a1;
        bq.ta2 = bq.a2;
        bq.smooth_coeff = smooth;
        bq
    }

    pub fn set_targets_from(&mut self, next: &Biquad64) {
        self.tb0 = next.b0;
        self.tb1 = next.b1;
        self.tb2 = next.b2;
        self.ta1 = next.a1;
        self.ta2 = next.a2;
        self.smooth_coeff = next.smooth_coeff;
    }

    /// Martin Vicanek (2016) Matched Peaking EQ — eliminates Nyquist frequency cramping at 44.1/48kHz.
    fn vicanek_peaking(fc: f64, q: f64, gain_db: f64, fs: f64) -> Self {
        let w0 = 2.0 * PI * fc / fs;
        let g = 10.0_f64.powf(gain_db / 20.0);
        let g2 = g * g;
        let q_adj = if gain_db >= 0.0 { q } else { q * g.sqrt() }.max(0.15);

        // Impulse-invariant poles
        let half_bw = w0 / (2.0 * q_adj);
        let e = (-half_bw).exp();
        let a1 = if half_bw < 1.0 {
            -2.0 * e * w0.cos()
        } else {
            -2.0 * e * (w0 * (1.0 - 1.0 / (4.0 * q_adj * q_adj)).max(0.0).sqrt()).cos()
        };
        let a2 = e * e;

        let phi0 = 1.0 - (w0 / 2.0).sin().powi(2);
        let phi1 = (w0 / 2.0).sin().powi(2);
        let phi2 = 4.0 * phi0 * phi1;

        let big_a0 = (1.0 + a1 + a2).powi(2);
        let big_a1 = (1.0 - a1 + a2).powi(2);
        let big_a2 = -4.0 * a2;

        let r1 = (big_a0 * phi0 + big_a1 * phi1 + big_a2 * phi2) * g2;
        let r2 = (-big_a0 + big_a1 + 4.0 * (phi0 - phi1) * big_a2) * g2;
        let _ = r2;

        // Match DC = 1, Nyquist = 1, Center = g^2
        let big_b0 = big_a0;
        let big_b1 = big_a1;
        let big_b2 = if phi2.abs() > 1e-12 {
            (r1 - big_b0 * phi0 - big_b1 * phi1) / phi2
        } else {
            big_a2
        };

        let w_val = 0.5 * (big_b0.max(0.0).sqrt() + big_b1.max(0.0).sqrt());
        let disc = (w_val * w_val + big_b2).max(0.0).sqrt();
        let b0 = 0.5 * (w_val + disc);
        let b1 = 0.5 * (big_b0.max(0.0).sqrt() - big_b1.max(0.0).sqrt());
        let b2 = if b0.abs() > 1e-12 { -big_b2 / (4.0 * b0) } else { 0.0 };

        if !b0.is_finite() || !b1.is_finite() || !b2.is_finite() {
            return Self::rbj_peaking(fc, q, gain_db, fs);
        }

        Self {
            b0,
            b1,
            b2,
            a1,
            a2,
            ..Self::default()
        }
    }

    fn rbj_peaking(fc: f64, q: f64, gain_db: f64, fs: f64) -> Self {
        let a = 10.0_f64.powf(gain_db / 40.0);
        let w0 = 2.0 * PI * fc / fs;
        let alpha = w0.sin() / (2.0 * q);
        let cos_w0 = w0.cos();

        let a0 = 1.0 + alpha / a;
        Self {
            b0: (1.0 + alpha * a) / a0,
            b1: (-2.0 * cos_w0) / a0,
            b2: (1.0 - alpha * a) / a0,
            a1: (-2.0 * cos_w0) / a0,
            a2: (1.0 - alpha / a) / a0,
            ..Self::default()
        }
    }

    fn rbj_low_shelf(fc: f64, q: f64, gain_db: f64, fs: f64) -> Self {
        let a = 10.0_f64.powf(gain_db / 40.0);
        let w0 = 2.0 * PI * fc / fs;
        let cos_w0 = w0.cos();
        let alpha = w0.sin() / (2.0 * q);
        let two_sqrt_a_alpha = 2.0 * a.sqrt() * alpha;

        let a0 = (a + 1.0) + (a - 1.0) * cos_w0 + two_sqrt_a_alpha;
        Self {
            b0: (a * ((a + 1.0) - (a - 1.0) * cos_w0 + two_sqrt_a_alpha)) / a0,
            b1: (2.0 * a * ((a - 1.0) - (a + 1.0) * cos_w0)) / a0,
            b2: (a * ((a + 1.0) - (a - 1.0) * cos_w0 - two_sqrt_a_alpha)) / a0,
            a1: (-2.0 * ((a - 1.0) + (a + 1.0) * cos_w0)) / a0,
            a2: ((a + 1.0) + (a - 1.0) * cos_w0 - two_sqrt_a_alpha) / a0,
            ..Self::default()
        }
    }

    fn rbj_high_shelf(fc: f64, q: f64, gain_db: f64, fs: f64) -> Self {
        let a = 10.0_f64.powf(gain_db / 40.0);
        let w0 = 2.0 * PI * fc / fs;
        let cos_w0 = w0.cos();
        let alpha = w0.sin() / (2.0 * q);
        let two_sqrt_a_alpha = 2.0 * a.sqrt() * alpha;

        let a0 = (a + 1.0) - (a - 1.0) * cos_w0 + two_sqrt_a_alpha;
        Self {
            b0: (a * ((a + 1.0) + (a - 1.0) * cos_w0 + two_sqrt_a_alpha)) / a0,
            b1: (-2.0 * a * ((a - 1.0) + (a + 1.0) * cos_w0)) / a0,
            b2: (a * ((a + 1.0) + (a - 1.0) * cos_w0 - two_sqrt_a_alpha)) / a0,
            a1: (2.0 * ((a - 1.0) - (a + 1.0) * cos_w0)) / a0,
            a2: ((a + 1.0) - (a - 1.0) * cos_w0 - two_sqrt_a_alpha) / a0,
            ..Self::default()
        }
    }

    #[inline(always)]
    pub fn process_stereo(&mut self, l: f64, r: f64) -> (f64, f64) {
        // One-pole per-sample coefficient smoothing prevents zipper pops & transient spikes
        let c = self.smooth_coeff;
        self.b0 += (self.tb0 - self.b0) * c;
        self.b1 += (self.tb1 - self.b1) * c;
        self.b2 += (self.tb2 - self.b2) * c;
        self.a1 += (self.ta1 - self.a1) * c;
        self.a2 += (self.ta2 - self.a2) * c;

        let out_l = self.b0 * l + self.z1_l;
        self.z1_l = self.b1 * l - self.a1 * out_l + self.z2_l;
        self.z2_l = self.b2 * l - self.a2 * out_l;

        let out_r = self.b0 * r + self.z1_r;
        self.z1_r = self.b1 * r - self.a1 * out_r + self.z2_r;
        self.z2_r = self.b2 * r - self.a2 * out_r;

        // Guard against denormals / numerical blow-up
        if !self.z1_l.is_finite() || self.z1_l.abs() > 1e6 {
            self.z1_l = 0.0;
            self.z2_l = 0.0;
        }
        if !self.z1_r.is_finite() || self.z1_r.abs() > 1e6 {
            self.z1_r = 0.0;
            self.z2_r = 0.0;
        }

        (out_l, out_r)
    }

    pub fn magnitude_db(&self, freq_hz: f64, fs: f64) -> f64 {
        let w = 2.0 * PI * freq_hz / fs;
        let phi = (w / 2.0).sin().powi(2);
        let num = (self.b0 + self.b1 + self.b2).powi(2)
            - 4.0 * (self.b0 * self.b1 + 4.0 * self.b0 * self.b2 + self.b1 * self.b2) * phi
            + 16.0 * self.b0 * self.b2 * phi * phi;
        let den = (1.0 + self.a1 + self.a2).powi(2)
            - 4.0 * (self.a1 + 4.0 * self.a2 + self.a1 * self.a2) * phi
            + 16.0 * self.a2 * phi * phi;
        if den <= 1e-18 || num <= 1e-18 {
            return 0.0;
        }
        10.0 * (num / den).log10()
    }
}

/// First-order Bauer Stereophonic-to-Binaural Crossfeed (BS2B).
#[derive(Debug, Clone, Copy, Default)]
pub struct CrossfeedState {
    lp_l: f64,
    lp_r: f64,
    coeff: f64,
    feed: f64,
    direct: f64,
}

impl CrossfeedState {
    pub fn configure(&mut self, level: f64, fs: f64) {
        let fc = 700.0;
        let x = (-2.0 * PI * fc / fs.max(8000.0)).exp();
        self.coeff = 1.0 - x;
        let clamped = level.clamp(0.0, 1.0);
        self.feed = 0.28 * clamped;
        self.direct = 1.0 - 0.14 * clamped;
    }

    #[inline(always)]
    pub fn process(&mut self, l: f64, r: f64) -> (f64, f64) {
        self.lp_l += self.coeff * (l - self.lp_l);
        self.lp_r += self.coeff * (r - self.lp_r);
        let out_l = l * self.direct + self.lp_r * self.feed;
        let out_r = r * self.direct + self.lp_l * self.feed;
        (out_l, out_r)
    }
}

/// 1:1 Port of Mobile ParametricEqAudioProcessor's Stereo-Linked Limiter:
/// Instant peak catch at 0.985 ceiling + smooth 120ms release.
/// Zero hidden preamp attenuation and zero static waveshaping distortion on clean audio.
#[derive(Debug, Clone, Copy)]
pub struct MasteringLimiter {
    gain: f64,
    release_coeff: f64,
    ceiling: f64,
}

impl Default for MasteringLimiter {
    fn default() -> Self {
        Self {
            gain: 1.0,
            release_coeff: 0.0002,
            ceiling: 0.985,
        }
    }
}

impl MasteringLimiter {
    pub fn configure(&mut self, fs: f64) {
        let sr = fs.max(8000.0);
        self.release_coeff = 1.0 - (-1.0 / (0.120 * sr)).exp();
    }

    #[inline(always)]
    pub fn process(&mut self, l: f64, r: f64) -> (f64, f64) {
        let peak = l.abs().max(r.abs());
        if peak > self.ceiling {
            let needed = self.ceiling / peak;
            if needed < self.gain {
                self.gain = needed;
            }
        } else if self.gain < 1.0 {
            self.gain += (1.0 - self.gain) * self.release_coeff;
            if self.gain > 0.9999 {
                self.gain = 1.0;
            }
        }
        let ol = (l * self.gain).clamp(-1.0, 1.0);
        let or = (r * self.gain).clamp(-1.0, 1.0);
        (ol, or)
    }
}

pub struct DspPipeline {
    sample_rate: f64,
    config: DspConfig,
    filters: Vec<Biquad64>,
    preamp_lin: f64,
    target_preamp_lin: f64,
    preamp_smooth: f64,
    crossfeed: CrossfeedState,
    limiter: MasteringLimiter,
}

impl DspPipeline {
    pub fn new(sample_rate: u32, config: DspConfig) -> Self {
        let mut p = Self {
            sample_rate: sample_rate.max(8000) as f64,
            config: DspConfig::default(),
            filters: Vec::new(),
            preamp_lin: 1.0,
            target_preamp_lin: 1.0,
            preamp_smooth: 0.002,
            crossfeed: CrossfeedState::default(),
            limiter: MasteringLimiter::default(),
        };
        p.update(sample_rate, config);
        p.preamp_lin = p.target_preamp_lin;
        p
    }

    pub fn update(&mut self, sample_rate: u32, config: DspConfig) {
        self.sample_rate = sample_rate.max(8000) as f64;
        self.preamp_smooth = (1.0 - (-1.0 / (self.sample_rate * 0.015)).exp()).clamp(0.0005, 0.05);
        self.config = config;
        let active_bands = if self.config.active_slot == "B" {
            &self.config.slot_b_bands
        } else {
            &self.config.bands
        };
        let active_preamp = if self.config.active_slot == "B" {
            self.config.slot_b_preamp_db
        } else {
            self.config.preamp_db
        };

        let mut new_filters = Vec::with_capacity(active_bands.len());
        for (idx, band) in active_bands.iter().enumerate() {
            let target_bq = Biquad64::from_band(band, self.sample_rate);
            if let Some(old) = self.filters.get(idx) {
                let mut smooth_bq = *old;
                smooth_bq.set_targets_from(&target_bq);
                new_filters.push(smooth_bq);
            } else {
                new_filters.push(target_bq);
            }
        }
        self.filters = new_filters;

        // Exact user Preamp (no hidden auto-attenuation behind the user's back — matches Mobile!)
        // Clipping protection is handled transparently by MasteringLimiter + optional 1-click Auto Clip-Fix.
        let effective_preamp = active_preamp.clamp(-24.0, 12.0);
        self.target_preamp_lin = 10.0_f64.powf(effective_preamp / 20.0);
        self.crossfeed
            .configure(self.config.crossfeed_level, self.sample_rate);
        self.limiter.configure(self.sample_rate);
    }

    pub fn is_active(&self) -> bool {
        self.config.enabled
    }

    pub fn summary_label(&self, bit_perfect: bool) -> String {
        if bit_perfect {
            return "Bit-Perfect Bypass".into();
        }
        if !self.config.enabled {
            return "Clean Direct".into();
        }
        let mut parts: Vec<&str> = vec!["64-bit Vicanek EQ"];
        if self.config.crossfeed_enabled {
            parts.push("BS2B Crossfeed");
        }
        if self.config.mono_mix {
            parts.push("Mono");
        }
        if self.config.channel_balance.abs() > 0.02 {
            parts.push("Balance");
        }
        parts.join(" + ")
    }

    #[inline(always)]
    pub fn process_sample(&mut self, mut l: f64, mut r: f64) -> (f64, f64) {
        if !self.config.enabled {
            return (l, r);
        }
        self.preamp_lin += (self.target_preamp_lin - self.preamp_lin) * self.preamp_smooth;
        l *= self.preamp_lin;
        r *= self.preamp_lin;

        for f in &mut self.filters {
            let (nl, nr) = f.process_stereo(l, r);
            l = nl;
            r = nr;
        }

        if self.config.crossfeed_enabled {
            let (cl, cr) = self.crossfeed.process(l, r);
            l = cl;
            r = cr;
        }

        if self.config.mono_mix {
            let m = 0.5 * (l + r);
            l = m;
            r = m;
        }

        if self.config.channel_balance.abs() > 0.001 {
            let bal = self.config.channel_balance.clamp(-1.0, 1.0);
            if bal > 0.0 {
                l *= 1.0 - bal;
            } else {
                r *= 1.0 + bal;
            }
        }

        // Stereo-linked instant-attack / 120ms-release mastering limiter (exact Mobile parity)
        self.limiter.process(l, r)
    }
}

/// Computes the combined frequency response peak (for 1-click Auto Clip-Fix) across 20Hz..20kHz.
pub fn compute_peak_gain_db(bands: &[EqBand], sample_rate: f64) -> f64 {
    let filters: Vec<Biquad64> = bands
        .iter()
        .map(|b| Biquad64::from_band(b, sample_rate.max(44100.0)))
        .collect();
    let mut max_db = 0.0_f64;
    for i in 0..120 {
        let t = i as f64 / 119.0;
        let f = 20.0 * (1000.0_f64).powf(t);
        let sum: f64 = filters
            .iter()
            .map(|bq| bq.magnitude_db(f, sample_rate.max(44100.0)))
            .sum();
        if sum > max_db {
            max_db = sum;
        }
    }
    max_db
}

/// Real-time 64-bin Pre + Post FFT Analyzer (2048-point Hann window, lock-free snapshot computation).
pub struct RealtimeSpectrum {
    pre_ring: Vec<f32>,
    post_ring: Vec<f32>,
    write_pos: usize,
    pub peak_l: f32,
    pub peak_r: f32,
}

pub struct SpectrumProcessor {
    fft: Arc<dyn rustfft::Fft<f32>>,
    window: Vec<f32>,
    scratch: Vec<Complex<f32>>,
    smooth_pre: Vec<f32>,
    smooth_post: Vec<f32>,
    peak_l_smooth: f32,
    peak_r_smooth: f32,
}

const FFT_SIZE: usize = 2048;
pub const RTA_BINS: usize = 64;

impl RealtimeSpectrum {
    pub fn new() -> Self {
        Self {
            pre_ring: vec![0.0; FFT_SIZE],
            post_ring: vec![0.0; FFT_SIZE],
            write_pos: 0,
            peak_l: 0.0,
            peak_r: 0.0,
        }
    }

    #[inline(always)]
    pub fn push(&mut self, pre_mono: f32, post_l: f32, post_r: f32) {
        self.pre_ring[self.write_pos] = pre_mono;
        self.post_ring[self.write_pos] = 0.5 * (post_l + post_r);
        self.write_pos = (self.write_pos + 1) % FFT_SIZE;
        self.peak_l = self.peak_l.max(post_l.abs());
        self.peak_r = self.peak_r.max(post_r.abs());
    }

    /// Ultra-fast microsecond copy so audio callback never blocks on FFT computation.
    pub fn snapshot(&mut self, out_pre: &mut [f32], out_post: &mut [f32]) -> (f32, f32) {
        let wp = self.write_pos;
        let tail = FFT_SIZE - wp;
        out_pre[..tail].copy_from_slice(&self.pre_ring[wp..]);
        out_pre[tail..].copy_from_slice(&self.pre_ring[..wp]);
        out_post[..tail].copy_from_slice(&self.post_ring[wp..]);
        out_post[tail..].copy_from_slice(&self.post_ring[..wp]);
        let pl = self.peak_l;
        let pr = self.peak_r;
        self.peak_l *= 0.65;
        self.peak_r *= 0.65;
        (pl, pr)
    }
}

impl SpectrumProcessor {
    pub fn new() -> Self {
        let mut planner = FftPlanner::<f32>::new();
        let fft = planner.plan_fft_forward(FFT_SIZE);
        let window: Vec<f32> = (0..FFT_SIZE)
            .map(|i| 0.5 * (1.0 - (2.0 * std::f32::consts::PI * i as f32 / (FFT_SIZE - 1) as f32).cos()))
            .collect();
        Self {
            fft,
            window,
            scratch: vec![Complex::new(0.0, 0.0); FFT_SIZE],
            smooth_pre: vec![0.0; RTA_BINS],
            smooth_post: vec![0.0; RTA_BINS],
            peak_l_smooth: 0.0,
            peak_r_smooth: 0.0,
        }
    }

    pub fn decay_idle(&mut self) -> SpectrumFrame {
        for v in &mut self.smooth_pre {
            *v *= 0.84;
            if *v < 0.002 {
                *v = 0.0;
            }
        }
        for v in &mut self.smooth_post {
            *v *= 0.84;
            if *v < 0.002 {
                *v = 0.0;
            }
        }
        self.peak_l_smooth *= 0.82;
        self.peak_r_smooth *= 0.82;
        SpectrumFrame {
            pre_bins: self.smooth_pre.clone(),
            post_bins: self.smooth_post.clone(),
            peak_l: self.peak_l_smooth,
            peak_r: self.peak_r_smooth,
            is_playing: false,
        }
    }

    pub fn compute_from_snapshot(
        &mut self,
        pre_samples: &[f32],
        post_samples: &[f32],
        peak_l: f32,
        peak_r: f32,
        sample_rate: u32,
    ) -> SpectrumFrame {
        let pre = self.compute_bins(pre_samples, sample_rate);
        let post = self.compute_bins(post_samples, sample_rate);
        for i in 0..RTA_BINS {
            let a = if pre[i] > self.smooth_pre[i] { 0.56 } else { 0.22 };
            self.smooth_pre[i] += (pre[i] - self.smooth_pre[i]) * a;
            let b = if post[i] > self.smooth_post[i] { 0.56 } else { 0.22 };
            self.smooth_post[i] += (post[i] - self.smooth_post[i]) * b;
        }
        self.peak_l_smooth = peak_l.clamp(0.0, 1.0).max(self.peak_l_smooth * 0.78);
        self.peak_r_smooth = peak_r.clamp(0.0, 1.0).max(self.peak_r_smooth * 0.78);

        SpectrumFrame {
            pre_bins: self.smooth_pre.clone(),
            post_bins: self.smooth_post.clone(),
            peak_l: self.peak_l_smooth,
            peak_r: self.peak_r_smooth,
            is_playing: true,
        }
    }

    fn compute_bins(&mut self, samples: &[f32], sample_rate: u32) -> [f32; RTA_BINS] {
        for i in 0..FFT_SIZE {
            self.scratch[i] = Complex::new(samples[i] * self.window[i], 0.0);
        }
        self.fft.process(&mut self.scratch);

        let fs = sample_rate.max(44100) as f32;
        let max_bin = FFT_SIZE / 2;
        let f_min = 24.0_f32;
        let f_max = (fs * 0.46).min(19500.0);

        let mut out = [0.0_f32; RTA_BINS];
        for b in 0..RTA_BINS {
            let t0 = b as f32 / RTA_BINS as f32;
            let t1 = (b + 1) as f32 / RTA_BINS as f32;
            let hz0 = f_min * (f_max / f_min).powf(t0);
            let hz1 = f_min * (f_max / f_min).powf(t1);
            let k0 = ((hz0 * FFT_SIZE as f32 / fs).floor() as usize).clamp(1, max_bin - 1);
            let k1 = ((hz1 * FFT_SIZE as f32 / fs).ceil() as usize).clamp(k0 + 1, max_bin);

            let mut sum_sq = 0.0_f32;
            let mut count = 0;
            for k in k0..k1 {
                let mag = self.scratch[k].norm() / (FFT_SIZE as f32 * 0.25);
                sum_sq += mag * mag;
                count += 1;
            }
            let rms = if count > 0 { (sum_sq / count as f32).sqrt() } else { 0.0 };
            let db = 20.0 * (rms + 1e-6).log10();
            // Subtle +3 dB/oct studio pink-noise tilt so highs look balanced & musical like FabFilter Pro-Q
            let tilt_db = t0 * 9.0;
            out[b] = ((db + tilt_db + 70.0) / 66.0).clamp(0.0, 1.0);
        }
        out
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::models::default_10_band_eq;

    #[test]
    fn vicanek_peaking_matches_center_gain_without_nyquist_cramping() {
        let band = EqBand {
            id: "test".into(),
            freq_hz: 16000.0,
            gain_db: 6.0,
            q: 1.41,
            filter_type: EqFilterType::Peaking,
            enabled: true,
        };
        let bq = Biquad64::from_band(&band, 44100.0);
        let mag_at_fc = bq.magnitude_db(16000.0, 44100.0);
        assert!(
            (mag_at_fc - 6.0).abs() < 0.35,
            "Expected ~+6.0 dB at 16kHz/44.1kHz, got {mag_at_fc}"
        );
        let mag_at_dc = bq.magnitude_db(20.0, 44100.0);
        assert!(mag_at_dc.abs() < 0.15, "Expected ~0 dB at DC, got {mag_at_dc}");
    }

    #[test]
    fn clip_fix_computes_positive_headroom() {
        let mut bands = default_10_band_eq();
        bands[5].gain_db = 9.0; // +9dB at 1kHz
        let peak = compute_peak_gain_db(&bands, 48000.0);
        assert!(peak >= 8.5 && peak <= 9.5, "Unexpected peak: {peak}");
    }
}
