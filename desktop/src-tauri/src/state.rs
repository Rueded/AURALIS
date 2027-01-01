use crate::audio::{AudioCommand, AudioEngine};
use crate::library;
use crate::models::{
    AudioEngineSettings, CloudRelayConfig, ConnectPeer, DspConfig, IncomingPairPopup,
    PersistedState, PlaybackSnapshot, Playlist, RepeatMode, Track,
};
use parking_lot::RwLock;
use rand::seq::SliceRandom;
use std::collections::HashMap;
use std::sync::atomic::Ordering;
use std::sync::Arc;
use tokio::sync::Notify;

pub struct AppState {
    pub persisted: RwLock<PersistedState>,
    pub audio: AudioEngine,
    pub queue: RwLock<Vec<Track>>,
    pub queue_index: RwLock<usize>,
    pub shuffle: RwLock<bool>,
    pub repeat: RwLock<RepeatMode>,
    pub lan_port: RwLock<u16>,
    pub discovered_lan_peers: RwLock<HashMap<String, ConnectPeer>>,
    pub online_cloud_peers: RwLock<HashMap<String, ConnectPeer>>,
    pub cloud_state: RwLock<String>,
    pub cloud_error: RwLock<Option<String>>,
    pub pending_pair_requests: RwLock<HashMap<String, (IncomingPairPopup, String)>>, // req_id -> (popup, "pending"|"approved"|"rejected")
    pub cloud_reconnect_notify: Arc<Notify>,
}

impl AppState {
    pub fn new() -> Arc<Self> {
        let persisted = library::load_or_create_state();
        let audio = AudioEngine::new(
            persisted.volume,
            persisted.exclusive_mode,
            persisted.selected_device_id.clone(),
            persisted.dsp.clone(),
            persisted.audio_settings.clone(),
        );
        let initial_queue = persisted.tracks.clone();

        Arc::new(Self {
            persisted: RwLock::new(persisted),
            audio,
            queue: RwLock::new(initial_queue),
            queue_index: RwLock::new(0),
            shuffle: RwLock::new(false),
            repeat: RwLock::new(RepeatMode::Off),
            lan_port: RwLock::new(5001),
            discovered_lan_peers: RwLock::new(HashMap::new()),
            online_cloud_peers: RwLock::new(HashMap::new()),
            cloud_state: RwLock::new("DISABLED".into()),
            cloud_error: RwLock::new(None),
            pending_pair_requests: RwLock::new(HashMap::new()),
            cloud_reconnect_notify: Arc::new(Notify::new()),
        })
    }

    pub fn save_persisted(&self) {
        let snapshot = self.persisted.read().clone();
        let _ = library::save_state(&snapshot);
    }

    pub fn current_track(&self) -> Option<Track> {
        let q = self.queue.read();
        let idx = *self.queue_index.read();
        q.get(idx).cloned()
    }

    pub fn playback_snapshot(&self) -> PlaybackSnapshot {
        let q = self.queue.read();
        let idx = *self.queue_index.read();
        let current_track = q.get(idx).cloned();
        let m = &self.audio.metrics;
        PlaybackSnapshot {
            current_track,
            is_playing: m.is_playing.load(Ordering::Relaxed),
            position_ms: m.position_ms.load(Ordering::Relaxed),
            duration_ms: m.duration_ms.load(Ordering::Relaxed),
            volume: m.volume(),
            muted: m.muted.load(Ordering::Relaxed),
            shuffle: *self.shuffle.read(),
            repeat_mode: self.repeat.read().as_u8(),
            queue_index: idx,
            queue_size: q.len(),
            exclusive_mode: m.exclusive_mode.load(Ordering::Relaxed),
            selected_device_id: m.selected_device_id.read().clone(),
            signal_path: m.signal_path.read().clone(),
            waveform_peaks: m.waveform_peaks.read().clone(),
            last_error: m.last_error.read().clone(),
            engine_settings: m.engine_settings.read().clone(),
            sleep_timer_remaining_sec: m.sleep_remaining_sec(),
            ab_loop_a_ms: m.ab_loop().0,
            ab_loop_b_ms: m.ab_loop().1,
            asio_drivers: m.asio_drivers.read().clone(),
        }
    }

    pub fn peek_next_track(&self) -> Option<(usize, Track)> {
        let q = self.queue.read();
        let len = q.len();
        if len == 0 {
            return None;
        }
        let repeat = *self.repeat.read();
        let cur = *self.queue_index.read();
        if repeat == RepeatMode::One {
            return q.get(cur).cloned().map(|t| (cur, t));
        }
        if *self.shuffle.read() && len > 1 {
            // Deterministic next-shuffle peek isn't locked until advance; skip preload when shuffle is on
            return None;
        }
        let next_idx = if cur + 1 < len {
            cur + 1
        } else if repeat == RepeatMode::All {
            0
        } else {
            return None;
        };
        q.get(next_idx).cloned().map(|t| (next_idx, t))
    }

    pub fn preload_next_for_gapless(&self) {
        let enabled = self.audio.metrics.engine_settings.read().gapless_enabled;
        if !enabled {
            self.audio.send(AudioCommand::PreloadNext(None));
            return;
        }
        let next_track = self.peek_next_track().map(|(_, t)| t);
        self.audio.send(AudioCommand::PreloadNext(next_track));
    }

    /// Called when audio core has seamlessly spliced into the preloaded next track at 0ms boundary.
    pub fn on_gapless_advanced(&self) {
        if let Some((next_idx, track)) = self.peek_next_track() {
            *self.queue_index.write() = next_idx;
            self.increment_play_count(&track.id);
            self.preload_next_for_gapless();
        }
    }

    pub fn update_engine_settings(&self, cfg: AudioEngineSettings) {
        self.persisted.write().audio_settings = cfg.clone();
        self.audio.send(AudioCommand::UpdateEngineSettings(cfg));
        self.preload_next_for_gapless();
        self.save_persisted();
    }

    pub fn switch_output_device_with_volume_memory(&self, new_device_id: Option<String>) {
        let mut restored_vol: Option<f32> = None;
        {
            let mut p = self.persisted.write();
            let remember = p.audio_settings.per_device_volume_memory;
            if remember {
                let prev_key = p
                    .selected_device_id
                    .clone()
                    .unwrap_or_else(|| "__default__".into());
                let cur_vol = self.audio.metrics.volume();
                p.device_volumes.insert(prev_key, cur_vol);

                let next_key = new_device_id
                    .clone()
                    .unwrap_or_else(|| "__default__".into());
                if let Some(&saved) = p.device_volumes.get(&next_key) {
                    restored_vol = Some(saved.clamp(0.0, 1.0));
                } else if new_device_id.is_some() {
                    // Safe ear-protection starting volume (55%) when plugging a brand-new DAC/headphone!
                    restored_vol = Some(cur_vol.min(0.55));
                }
            }
            p.selected_device_id = new_device_id.clone();
            if let Some(v) = restored_vol {
                p.volume = v;
            }
        }
        if let Some(v) = restored_vol {
            self.audio.send(AudioCommand::SetVolume(v));
        }
        self.audio.send(AudioCommand::SetOutputDevice(new_device_id));
        self.save_persisted();
    }

    pub fn play_queue(&self, tracks: Vec<Track>, start_index: usize, start_pos_ms: u64) {
        if tracks.is_empty() {
            return;
        }
        let safe_idx = start_index.min(tracks.len() - 1);
        let chosen = tracks[safe_idx].clone();
        *self.queue.write() = tracks;
        *self.queue_index.write() = safe_idx;
        self.increment_play_count(&chosen.id);
        self.audio.send(AudioCommand::Load {
            track: chosen,
            autoplay: true,
            start_pos_ms,
        });
        self.preload_next_for_gapless();
    }

    pub fn play_queue_index(&self, index: usize) {
        let track_opt = {
            let q = self.queue.read();
            if index < q.len() {
                Some(q[index].clone())
            } else {
                None
            }
        };
        if let Some(track) = track_opt {
            *self.queue_index.write() = index;
            self.increment_play_count(&track.id);
            self.audio.send(AudioCommand::Load {
                track,
                autoplay: true,
                start_pos_ms: 0,
            });
            self.preload_next_for_gapless();
        }
    }

    pub fn play_next_in_queue(&self, track: Track) {
        let mut q = self.queue.write();
        if q.is_empty() {
            q.push(track.clone());
            drop(q);
            *self.queue_index.write() = 0;
            self.audio.send(AudioCommand::Load {
                track,
                autoplay: true,
                start_pos_ms: 0,
            });
            return;
        }
        let idx = (*self.queue_index.read() + 1).min(q.len());
        q.insert(idx, track);
        drop(q);
        self.preload_next_for_gapless();
    }

    pub fn toggle_play_pause(&self) {
        let playing = self.audio.metrics.is_playing.load(Ordering::Relaxed);
        if playing {
            self.audio.send(AudioCommand::Pause);
        } else if self.audio.metrics.duration_ms.load(Ordering::Relaxed) > 0 {
            self.audio.send(AudioCommand::Play);
        } else if let Some(track) = self.current_track() {
            self.audio.send(AudioCommand::Load {
                track,
                autoplay: true,
                start_pos_ms: 0,
            });
            self.preload_next_for_gapless();
        }
    }

    pub fn next_track(&self, auto_advance: bool) {
        let len = self.queue.read().len();
        if len == 0 {
            return;
        }
        let repeat = *self.repeat.read();
        let cur = *self.queue_index.read();

        if auto_advance && repeat == RepeatMode::One {
            self.play_queue_index(cur);
            return;
        }

        let next_idx = if *self.shuffle.read() && len > 1 {
            let mut indices: Vec<usize> = (0..len).filter(|&i| i != cur).collect();
            indices.shuffle(&mut rand::thread_rng());
            indices[0]
        } else if cur + 1 < len {
            cur + 1
        } else if repeat == RepeatMode::All || !auto_advance {
            0
        } else {
            return;
        };

        self.play_queue_index(next_idx);
    }

    pub fn prev_track(&self) {
        // Restart current song if > 3.5 seconds into playback (flagship UX convention)
        if self.audio.metrics.position_ms.load(Ordering::Relaxed) > 3500 {
            self.audio.send(AudioCommand::Seek(0));
            return;
        }
        let len = self.queue.read().len();
        if len == 0 {
            return;
        }
        let cur = *self.queue_index.read();
        let prev_idx = if cur > 0 { cur - 1 } else { len - 1 };
        self.play_queue_index(prev_idx);
    }

    pub fn remove_from_queue(&self, index: usize) {
        let mut q = self.queue.write();
        if index >= q.len() {
            return;
        }
        q.remove(index);
        let mut cur = self.queue_index.write();
        if index < *cur && *cur > 0 {
            *cur -= 1;
        } else if *cur >= q.len() && !q.is_empty() {
            *cur = q.len() - 1;
        }
    }

    pub fn toggle_favorite(&self, track_id: &str) -> bool {
        let mut new_val = false;
        {
            let mut p = self.persisted.write();
            if let Some(t) = p.tracks.iter_mut().find(|t| t.id == track_id) {
                t.is_favorite = !t.is_favorite;
                new_val = t.is_favorite;
            }
        }
        {
            let mut q = self.queue.write();
            for t in q.iter_mut().filter(|t| t.id == track_id) {
                t.is_favorite = new_val;
            }
        }
        self.save_persisted();
        new_val
    }

    fn increment_play_count(&self, track_id: &str) {
        {
            let mut p = self.persisted.write();
            if let Some(t) = p.tracks.iter_mut().find(|t| t.id == track_id) {
                t.play_count += 1;
            }
        }
        self.save_persisted();
    }

    /// Zero-disk-I/O live DSP update for buttery 60fps EQ knob/node dragging.
    pub fn preview_dsp(&self, cfg: DspConfig) {
        self.persisted.write().dsp = cfg.clone();
        self.audio.send(AudioCommand::UpdateDsp(cfg));
    }

    /// Commits DSP config and persists asynchronously to disk (called on release / preset change).
    pub fn update_dsp(&self, cfg: DspConfig) {
        self.persisted.write().dsp = cfg.clone();
        self.audio.send(AudioCommand::UpdateDsp(cfg));
        self.save_persisted();
    }

    pub fn create_playlist(&self, name: String) -> Playlist {
        let pl = Playlist {
            id: format!("pl-{}", &uuid::Uuid::new_v4().to_string()[..8]),
            name: name.trim().to_string(),
            track_ids: Vec::new(),
            created_at: std::time::SystemTime::now()
                .duration_since(std::time::UNIX_EPOCH)
                .map(|d| d.as_secs())
                .unwrap_or(0),
        };
        self.persisted.write().playlists.push(pl.clone());
        self.save_persisted();
        pl
    }

    pub fn add_to_playlist(&self, playlist_id: &str, track_id: &str) {
        {
            let mut p = self.persisted.write();
            if let Some(pl) = p.playlists.iter_mut().find(|pl| pl.id == playlist_id) {
                if !pl.track_ids.iter().any(|id| id == track_id) {
                    pl.track_ids.push(track_id.to_string());
                }
            }
        }
        self.save_persisted();
    }

    pub fn remove_from_playlist(&self, playlist_id: &str, track_id: &str) {
        {
            let mut p = self.persisted.write();
            if let Some(pl) = p.playlists.iter_mut().find(|pl| pl.id == playlist_id) {
                pl.track_ids.retain(|id| id != track_id);
            }
        }
        self.save_persisted();
    }

    pub fn delete_playlist(&self, playlist_id: &str) {
        {
            let mut p = self.persisted.write();
            p.playlists.retain(|pl| pl.id != playlist_id);
        }
        self.save_persisted();
    }

    pub fn update_cloud_relay(&self, cfg: CloudRelayConfig) {
        self.persisted.write().cloud_relay = cfg;
        self.save_persisted();
        self.cloud_reconnect_notify.notify_waiters();
    }

    pub fn merged_connect_peers(&self) -> Vec<ConnectPeer> {
        let bound = self.persisted.read().bound_peers.clone();
        let lan = self.discovered_lan_peers.read().clone();
        let cloud = self.online_cloud_peers.read().clone();

        let mut by_id: HashMap<String, ConnectPeer> = HashMap::new();

        // 1. Persisted bound peers (offline until confirmed by LAN/Cloud)
        for mut b in bound {
            b.reachable = false;
            by_id.insert(b.device_id.clone(), b);
        }

        // 2. Cloud online peers (secondary to LAN)
        for (id, c) in cloud {
            by_id
                .entry(id)
                .and_modify(|e| {
                    e.reachable = true;
                    if e.transport != "lan" {
                        e.transport = "cloud".into();
                        e.host = "cloud://relay".into();
                    }
                    if !c.device_name.is_empty() && c.device_name != c.device_id {
                        e.device_name = c.device_name.clone();
                    }
                    e.hosting_room = c.hosting_room;
                })
                .or_insert(c);
        }

        // 3. LAN discovered peers always take highest priority (lowest latency + lossless streaming)
        for (id, mut l) in lan {
            if let Some(existing) = by_id.get(&id) {
                if l.auth_token.is_empty() && !existing.auth_token.is_empty() {
                    l.auth_token = existing.auth_token.clone();
                    l.paired = true;
                }
            }
            by_id.insert(id, l);
        }

        let mut list: Vec<ConnectPeer> = by_id.into_values().collect();
        list.sort_by(|a, b| {
            b.reachable
                .cmp(&a.reachable)
                .then(b.paired.cmp(&a.paired))
                .then(a.device_name.to_lowercase().cmp(&b.device_name.to_lowercase()))
        });
        list
    }
}
