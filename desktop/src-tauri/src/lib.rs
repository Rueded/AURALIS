mod audio;
mod connect;
mod cue;
mod dsd;
mod dsp;
mod library;
mod lyrics;
mod models;
mod replaygain;
mod spek;
mod state;
mod time_pitch;

use crate::audio::{AudioCommand, AudioEngine};
use crate::connect::CloudRelayBroker;
use crate::models::{
    AudioEngineSettings, AudioOutputDevice, CloudRelayConfig, ConnectOverview, ConnectPeer,
    DspConfig, LyricsResult, PlaybackSnapshot, Playlist, RemoteStatusDto, RemoteTrackDto,
    SpekAnalysisResult, SpectrumFrame, Track,
};
use crate::state::AppState;
use notify::{RecommendedWatcher, RecursiveMode, Watcher};
use parking_lot::Mutex as SyncMutex;
use serde::{Deserialize, Serialize};
use serde_json::Value;
use std::path::Path;
use std::sync::atomic::Ordering;
use std::sync::Arc;
use std::time::{Duration, Instant};
use tauri::{Emitter, Manager};

struct ManagedContext {
    app: Arc<AppState>,
    broker: Arc<CloudRelayBroker>,
    watcher: SyncMutex<Option<RecommendedWatcher>>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
struct BootstrapPayload {
    tracks: Vec<Track>,
    playlists: Vec<Playlist>,
    music_folders: Vec<String>,
    playback: PlaybackSnapshot,
    dsp: DspConfig,
    output_devices: Vec<AudioOutputDevice>,
    connect: ConnectOverview,
    seekbar_style: String,
    player_visual_mode: String,
    language: String,
}

fn build_connect_overview(state: &AppState) -> ConnectOverview {
    let p = state.persisted.read();
    let pending_popup = state
        .pending_pair_requests
        .read()
        .values()
        .find(|(_, decision)| decision == "pending")
        .map(|(popup, _)| popup.clone());
    ConnectOverview {
        device_id: p.device_id.clone(),
        device_name: p.device_name.clone(),
        local_ip: connect::local_ipv4(),
        lan_port: *state.lan_port.read(),
        pairing_pin: p.pairing_pin.clone(),
        cloud_state: state.cloud_state.read().clone(),
        cloud_error: state.cloud_error.read().clone(),
        cloud_config: p.cloud_relay.clone(),
        peers: state.merged_connect_peers(),
        pending_pair_request: pending_popup,
    }
}

#[tauri::command]
fn get_bootstrap(ctx: tauri::State<'_, ManagedContext>) -> BootstrapPayload {
    let p = ctx.app.persisted.read().clone();
    BootstrapPayload {
        tracks: p.tracks,
        playlists: p.playlists,
        music_folders: p.music_folders,
        playback: ctx.app.playback_snapshot(),
        dsp: p.dsp,
        output_devices: AudioEngine::list_output_devices(),
        connect: build_connect_overview(&ctx.app),
        seekbar_style: p.seekbar_style,
        player_visual_mode: p.player_visual_mode,
        language: p.language,
    }
}

fn rebuild_folder_watcher(app_handle: &tauri::AppHandle, ctx: &ManagedContext) {
    let folders = ctx.app.persisted.read().music_folders.clone();
    let app_state = Arc::clone(&ctx.app);
    let handle = app_handle.clone();
    let last_trigger = Arc::new(SyncMutex::new(Instant::now() - Duration::from_secs(10)));

    let watcher_res = notify::recommended_watcher(move |res: Result<notify::Event, notify::Error>| {
        if let Ok(ev) = res {
            let interesting = matches!(
                ev.kind,
                notify::EventKind::Create(_)
                    | notify::EventKind::Remove(_)
                    | notify::EventKind::Modify(notify::event::ModifyKind::Name(_))
            );
            if !interesting {
                return;
            }
            {
                let mut lt = last_trigger.lock();
                if lt.elapsed() < Duration::from_secs(2) {
                    return;
                }
                *lt = Instant::now();
            }
            let st = Arc::clone(&app_state);
            let h = handle.clone();
            tauri::async_runtime::spawn(async move {
                tokio::time::sleep(Duration::from_millis(900)).await;
                let (dirs, existing) = {
                    let p = st.persisted.read();
                    (p.music_folders.clone(), p.tracks.clone())
                };
                let h_prog = h.clone();
                if let Ok(scanned) = tokio::task::spawn_blocking(move || {
                    library::scan_folders_with_progress(&dirs, &existing, |p| {
                        let _ = h_prog.emit("scan-progress", p);
                    })
                })
                .await
                {
                    st.persisted.write().tracks = scanned.clone();
                    st.save_persisted();
                    let _ = h.emit("library-updated", scanned);
                }
            });
        }
    });

    if let Ok(mut w) = watcher_res {
        for f in &folders {
            let p = Path::new(f);
            if p.exists() && p.is_dir() {
                let _ = w.watch(p, RecursiveMode::Recursive);
            }
        }
        *ctx.watcher.lock() = Some(w);
    }
}

#[tauri::command]
async fn scan_library(
    app_handle: tauri::AppHandle,
    ctx: tauri::State<'_, ManagedContext>,
    add_folders: Option<Vec<String>>,
) -> Result<Vec<Track>, String> {
    let (folders, existing) = {
        let mut p = ctx.app.persisted.write();
        if let Some(new_dirs) = add_folders {
            for d in new_dirs {
                if !d.trim().is_empty() && !p.music_folders.contains(&d) {
                    p.music_folders.push(d);
                }
            }
        }
        (p.music_folders.clone(), p.tracks.clone())
    };

    let emit_handle = app_handle.clone();
    let scanned = tokio::task::spawn_blocking(move || {
        library::scan_folders_with_progress(&folders, &existing, |progress| {
            let _ = emit_handle.emit("scan-progress", progress);
        })
    })
    .await
    .map_err(|e| e.to_string())?;

    {
        let mut p = ctx.app.persisted.write();
        p.tracks = scanned.clone();
    }
    if ctx.app.queue.read().is_empty() && !scanned.is_empty() {
        *ctx.app.queue.write() = scanned.clone();
    }
    ctx.app.save_persisted();
    rebuild_folder_watcher(&app_handle, &ctx);
    Ok(scanned)
}

#[tauri::command]
async fn remove_music_folder(
    app_handle: tauri::AppHandle,
    ctx: tauri::State<'_, ManagedContext>,
    folder: String,
) -> Result<Vec<Track>, String> {
    {
        let mut p = ctx.app.persisted.write();
        p.music_folders.retain(|f| f != &folder);
    }
    scan_library(app_handle, ctx, None).await
}

#[tauri::command]
fn show_in_folder(path: String) -> Result<(), String> {
    let p = Path::new(&path);
    if !p.exists() {
        return Err("File not found on disk".into());
    }
    #[cfg(target_os = "windows")]
    {
        std::process::Command::new("explorer")
            .arg(format!("/select,{}", path))
            .spawn()
            .map_err(|e| e.to_string())?;
    }
    #[cfg(target_os = "macos")]
    {
        std::process::Command::new("open")
            .args(["-R", &path])
            .spawn()
            .map_err(|e| e.to_string())?;
    }
    #[cfg(all(unix, not(target_os = "macos")))]
    {
        if let Some(parent) = p.parent() {
            std::process::Command::new("xdg-open")
                .arg(parent)
                .spawn()
                .map_err(|e| e.to_string())?;
        }
    }
    Ok(())
}

#[tauri::command]
fn get_playback_snapshot(ctx: tauri::State<'_, ManagedContext>) -> PlaybackSnapshot {
    ctx.app.playback_snapshot()
}

#[tauri::command]
fn get_spectrum_frame(ctx: tauri::State<'_, ManagedContext>) -> SpectrumFrame {
    ctx.app.audio.metrics.spectrum.read().clone()
}

#[tauri::command]
fn get_queue(ctx: tauri::State<'_, ManagedContext>) -> Vec<Track> {
    ctx.app.queue.read().clone()
}

#[tauri::command]
fn play_tracks(
    ctx: tauri::State<'_, ManagedContext>,
    track_ids: Vec<String>,
    start_index: usize,
) -> PlaybackSnapshot {
    let all = ctx.app.persisted.read().tracks.clone();
    let by_id: std::collections::HashMap<String, Track> =
        all.into_iter().map(|t| (t.id.clone(), t)).collect();
    let queue: Vec<Track> = track_ids
        .iter()
        .filter_map(|id| by_id.get(id).cloned())
        .collect();
    if !queue.is_empty() {
        ctx.app.play_queue(queue, start_index, 0);
    }
    ctx.app.playback_snapshot()
}

#[tauri::command]
fn play_queue_index(ctx: tauri::State<'_, ManagedContext>, index: usize) -> PlaybackSnapshot {
    ctx.app.play_queue_index(index);
    ctx.app.playback_snapshot()
}

#[tauri::command]
fn queue_play_next(ctx: tauri::State<'_, ManagedContext>, track_id: String) -> Vec<Track> {
    let track = ctx
        .app
        .persisted
        .read()
        .tracks
        .iter()
        .find(|t| t.id == track_id)
        .cloned();
    if let Some(t) = track {
        ctx.app.play_next_in_queue(t);
    }
    ctx.app.queue.read().clone()
}

#[tauri::command]
fn remove_queue_item(ctx: tauri::State<'_, ManagedContext>, index: usize) -> Vec<Track> {
    ctx.app.remove_from_queue(index);
    ctx.app.queue.read().clone()
}

#[tauri::command]
fn toggle_play_pause(ctx: tauri::State<'_, ManagedContext>) -> PlaybackSnapshot {
    ctx.app.toggle_play_pause();
    ctx.app.playback_snapshot()
}

#[tauri::command]
fn next_track(ctx: tauri::State<'_, ManagedContext>) -> PlaybackSnapshot {
    ctx.app.next_track(false);
    ctx.app.playback_snapshot()
}

#[tauri::command]
fn prev_track(ctx: tauri::State<'_, ManagedContext>) -> PlaybackSnapshot {
    ctx.app.prev_track();
    ctx.app.playback_snapshot()
}

#[tauri::command]
fn seek_to(ctx: tauri::State<'_, ManagedContext>, position_ms: u64) {
    ctx.app.audio.send(AudioCommand::Seek(position_ms));
}

#[tauri::command]
fn set_volume(ctx: tauri::State<'_, ManagedContext>, volume: f32) {
    let v = volume.clamp(0.0, 1.0);
    ctx.app.audio.send(AudioCommand::SetVolume(v));
    ctx.app.persisted.write().volume = v;
    ctx.app.save_persisted();
}

#[tauri::command]
fn set_muted(ctx: tauri::State<'_, ManagedContext>, muted: bool) {
    ctx.app.audio.send(AudioCommand::SetMuted(muted));
}

#[tauri::command]
fn toggle_shuffle(ctx: tauri::State<'_, ManagedContext>) -> bool {
    let mut s = ctx.app.shuffle.write();
    *s = !*s;
    let val = *s;
    drop(s);
    ctx.app.preload_next_for_gapless();
    val
}

#[tauri::command]
fn cycle_repeat(ctx: tauri::State<'_, ManagedContext>) -> u8 {
    let mut r = ctx.app.repeat.write();
    *r = r.next();
    let val = r.as_u8();
    drop(r);
    ctx.app.preload_next_for_gapless();
    val
}

#[tauri::command]
fn toggle_favorite(ctx: tauri::State<'_, ManagedContext>, track_id: String) -> bool {
    ctx.app.toggle_favorite(&track_id)
}

#[tauri::command]
fn create_playlist(ctx: tauri::State<'_, ManagedContext>, name: String) -> Playlist {
    ctx.app.create_playlist(name)
}

#[tauri::command]
fn add_to_playlist(
    ctx: tauri::State<'_, ManagedContext>,
    playlist_id: String,
    track_id: String,
) -> Vec<Playlist> {
    ctx.app.add_to_playlist(&playlist_id, &track_id);
    ctx.app.persisted.read().playlists.clone()
}

#[tauri::command]
fn remove_from_playlist(
    ctx: tauri::State<'_, ManagedContext>,
    playlist_id: String,
    track_id: String,
) -> Vec<Playlist> {
    ctx.app.remove_from_playlist(&playlist_id, &track_id);
    ctx.app.persisted.read().playlists.clone()
}

#[tauri::command]
fn delete_playlist(
    ctx: tauri::State<'_, ManagedContext>,
    playlist_id: String,
) -> Vec<Playlist> {
    ctx.app.delete_playlist(&playlist_id);
    ctx.app.persisted.read().playlists.clone()
}

#[tauri::command]
fn list_output_devices() -> Vec<AudioOutputDevice> {
    AudioEngine::list_output_devices()
}

#[tauri::command]
fn set_output_device(
    ctx: tauri::State<'_, ManagedContext>,
    device_id: Option<String>,
) -> PlaybackSnapshot {
    ctx.app.switch_output_device_with_volume_memory(device_id);
    ctx.app.playback_snapshot()
}

#[tauri::command]
fn update_audio_engine_settings(
    ctx: tauri::State<'_, ManagedContext>,
    settings: AudioEngineSettings,
) -> PlaybackSnapshot {
    ctx.app.update_engine_settings(settings);
    ctx.app.playback_snapshot()
}

#[tauri::command]
fn set_ab_loop(
    ctx: tauri::State<'_, ManagedContext>,
    a_ms: Option<u64>,
    b_ms: Option<u64>,
) -> PlaybackSnapshot {
    ctx.app.audio.send(AudioCommand::SetAbLoop(a_ms, b_ms));
    ctx.app
        .audio
        .metrics
        .ab_loop_a_ms
        .store(a_ms.unwrap_or(u64::MAX), Ordering::Relaxed);
    ctx.app
        .audio
        .metrics
        .ab_loop_b_ms
        .store(b_ms.unwrap_or(u64::MAX), Ordering::Relaxed);
    ctx.app.playback_snapshot()
}

#[tauri::command]
fn set_sleep_timer(
    ctx: tauri::State<'_, ManagedContext>,
    minutes: Option<u64>,
) -> PlaybackSnapshot {
    let end_epoch = minutes.filter(|&m| m > 0).map(|m| {
        let now = std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .map(|d| d.as_millis() as u64)
            .unwrap_or(0);
        now + m * 60_000
    });
    ctx.app.audio.send(AudioCommand::SetSleepTimer(end_epoch));
    ctx.app
        .audio
        .metrics
        .sleep_timer_end_epoch_ms
        .store(end_epoch.unwrap_or(0), Ordering::Relaxed);
    ctx.app.playback_snapshot()
}

#[tauri::command]
async fn scan_library_replay_gain(
    app_handle: tauri::AppHandle,
    ctx: tauri::State<'_, ManagedContext>,
    force_rescan: bool,
) -> Result<Vec<Track>, String> {
    let tracks = ctx.app.persisted.read().tracks.clone();
    let emit_handle = app_handle.clone();
    let updated = tokio::task::spawn_blocking(move || {
        replaygain::scan_library_replay_gain(&tracks, force_rescan, |prog| {
            let _ = emit_handle.emit("replaygain-progress", prog);
        })
    })
    .await
    .map_err(|e| e.to_string())?;

    {
        ctx.app.persisted.write().tracks = updated.clone();
    }
    // Also update live queue copies so Track/Album ReplayGain takes effect immediately
    {
        let by_id: std::collections::HashMap<String, &Track> =
            updated.iter().map(|t| (t.id.clone(), t)).collect();
        let mut q = ctx.app.queue.write();
        for qt in q.iter_mut() {
            if let Some(fresh) = by_id.get(&qt.id) {
                qt.replay_gain_db = fresh.replay_gain_db;
                qt.replay_gain_peak = fresh.replay_gain_peak;
                qt.album_gain_db = fresh.album_gain_db;
                qt.album_peak = fresh.album_peak;
            }
        }
    }
    ctx.app.save_persisted();
    // Re-apply engine settings so active track picks up its new ReplayGain immediately
    let cur_settings = ctx.app.persisted.read().audio_settings.clone();
    ctx.app.audio.send(AudioCommand::UpdateEngineSettings(cur_settings));
    Ok(updated)
}

#[tauri::command]
async fn analyze_spek(
    ctx: tauri::State<'_, ManagedContext>,
    track_id: String,
    max_display_hz: Option<u32>,
) -> Result<SpekAnalysisResult, String> {
    let track = ctx
        .app
        .persisted
        .read()
        .tracks
        .iter()
        .find(|t| t.id == track_id)
        .cloned()
        .or_else(|| ctx.app.current_track())
        .ok_or_else(|| "Track not found".to_string())?;
    tokio::task::spawn_blocking(move || spek::analyze_track_spectrogram(&track, max_display_hz))
        .await
        .map_err(|e| e.to_string())?
}

#[tauri::command]
fn export_spek_png(src_png_path: String, dest_path: String) -> Result<(), String> {
    spek::export_spectrogram_png(&src_png_path, &dest_path)
}

#[tauri::command]
fn set_exclusive_mode(
    ctx: tauri::State<'_, ManagedContext>,
    exclusive: bool,
) -> PlaybackSnapshot {
    ctx.app.persisted.write().exclusive_mode = exclusive;
    ctx.app.audio.send(AudioCommand::SetExclusiveMode(exclusive));
    ctx.app.save_persisted();
    ctx.app.playback_snapshot()
}

#[tauri::command]
fn preview_dsp_config(ctx: tauri::State<'_, ManagedContext>, config: DspConfig) {
    ctx.app.preview_dsp(config);
}

#[tauri::command]
fn update_dsp_config(ctx: tauri::State<'_, ManagedContext>, config: DspConfig) -> f64 {
    let peak = {
        let bands = if config.active_slot == "B" {
            &config.slot_b_bands
        } else {
            &config.bands
        };
        let sr = ctx
            .app
            .audio
            .metrics
            .signal_path
            .read()
            .output_sample_rate
            .max(44100) as f64;
        dsp::compute_peak_gain_db(bands, sr)
    };
    ctx.app.update_dsp(config);
    peak
}

#[tauri::command]
fn compute_dsp_clip_fix(ctx: tauri::State<'_, ManagedContext>, config: DspConfig) -> f64 {
    let bands = if config.active_slot == "B" {
        &config.slot_b_bands
    } else {
        &config.bands
    };
    let sr = ctx
        .app
        .audio
        .metrics
        .signal_path
        .read()
        .output_sample_rate
        .max(44100) as f64;
    dsp::compute_peak_gain_db(bands, sr)
}

#[tauri::command]
fn save_ui_prefs(
    ctx: tauri::State<'_, ManagedContext>,
    seekbar_style: Option<String>,
    player_visual_mode: Option<String>,
    language: Option<String>,
    device_name: Option<String>,
) {
    let mut p = ctx.app.persisted.write();
    if let Some(s) = seekbar_style {
        p.seekbar_style = s;
    }
    if let Some(v) = player_visual_mode {
        p.player_visual_mode = v;
    }
    if let Some(l) = language {
        p.language = l;
    }
    if let Some(n) = device_name {
        if !n.trim().is_empty() {
            p.device_name = n.trim().to_string();
        }
    }
    drop(p);
    ctx.app.save_persisted();
}

#[tauri::command]
async fn fetch_lyrics(
    ctx: tauri::State<'_, ManagedContext>,
    track_id: String,
) -> Result<LyricsResult, String> {
    let track = ctx
        .app
        .persisted
        .read()
        .tracks
        .iter()
        .find(|t| t.id == track_id)
        .cloned()
        .or_else(|| ctx.app.current_track())
        .ok_or_else(|| "Track not found".to_string())?;
    Ok(lyrics::fetch_lyrics_for_track(&track).await)
}

// ── AURALIS Connect Commands ──

#[tauri::command]
fn get_connect_overview(ctx: tauri::State<'_, ManagedContext>) -> ConnectOverview {
    build_connect_overview(&ctx.app)
}

#[tauri::command]
fn respond_pair_request(
    ctx: tauri::State<'_, ManagedContext>,
    request_id: String,
    approve: bool,
) -> ConnectOverview {
    let popup_opt = {
        let mut map = ctx.app.pending_pair_requests.write();
        if let Some((popup, decision)) = map.get_mut(&request_id) {
            *decision = if approve {
                "approved".into()
            } else {
                "rejected".into()
            };
            if approve {
                Some(popup.clone())
            } else {
                None
            }
        } else {
            None
        }
    };
    if let Some(popup) = popup_opt {
        if !popup.requester_device_id.is_empty() && !popup.requester_token.is_empty() {
            connect::upsert_bound_peer(
                &ctx.app,
                ConnectPeer {
                    device_id: popup.requester_device_id,
                    device_name: popup.requester_name,
                    host: popup.requester_ip,
                    port: popup.requester_port,
                    transport: "lan".into(),
                    paired: true,
                    reachable: true,
                    hosting_room: false,
                    auth_token: popup.requester_token,
                },
            );
        }
    }
    build_connect_overview(&ctx.app)
}

#[tauri::command]
async fn pair_lan_device(
    ctx: tauri::State<'_, ManagedContext>,
    host: String,
    port: u16,
    pin: String,
) -> Result<ConnectPeer, String> {
    connect::pair_lan_peer_with_pin(&ctx.app, &host, port, &pin).await
}

#[tauri::command]
fn update_cloud_relay_config(
    ctx: tauri::State<'_, ManagedContext>,
    config: CloudRelayConfig,
) -> ConnectOverview {
    ctx.app.update_cloud_relay(config);
    build_connect_overview(&ctx.app)
}

#[tauri::command]
fn import_cloud_relay_share_code(
    ctx: tauri::State<'_, ManagedContext>,
    share_code: String,
) -> Result<ConnectOverview, String> {
    let (url, secret) = connect::decode_share_config(&share_code)
        .ok_or_else(|| "Invalid auralis-relay://v1 share code".to_string())?;
    ctx.app.update_cloud_relay(CloudRelayConfig {
        enabled: true,
        url,
        secret,
    });
    Ok(build_connect_overview(&ctx.app))
}

#[tauri::command]
fn export_cloud_relay_share_code(ctx: tauri::State<'_, ManagedContext>) -> String {
    let c = &ctx.app.persisted.read().cloud_relay;
    connect::encode_share_config(&c.url, &c.secret)
}

#[tauri::command]
async fn test_cloud_relay(url: String) -> Result<String, String> {
    connect::test_cloud_relay_health(&url).await
}

#[tauri::command]
async fn get_remote_peer_status(
    ctx: tauri::State<'_, ManagedContext>,
    device_id: String,
) -> Result<RemoteStatusDto, String> {
    let peer = ctx
        .app
        .merged_connect_peers()
        .into_iter()
        .find(|p| p.device_id == device_id)
        .ok_or_else(|| "Peer not found".to_string())?;
    connect::fetch_peer_status(&peer, &ctx.broker).await
}

#[tauri::command]
async fn get_remote_peer_library(
    ctx: tauri::State<'_, ManagedContext>,
    device_id: String,
    query: String,
) -> Result<Vec<RemoteTrackDto>, String> {
    let peer = ctx
        .app
        .merged_connect_peers()
        .into_iter()
        .find(|p| p.device_id == device_id)
        .ok_or_else(|| "Peer not found".to_string())?;
    connect::fetch_peer_library(&peer, &ctx.broker, &query).await
}

#[tauri::command]
async fn send_remote_peer_command(
    ctx: tauri::State<'_, ManagedContext>,
    device_id: String,
    command: Value,
) -> Result<bool, String> {
    let peer = ctx
        .app
        .merged_connect_peers()
        .into_iter()
        .find(|p| p.device_id == device_id)
        .ok_or_else(|| "Peer not found".to_string())?;
    connect::send_peer_command(&peer, &ctx.broker, command).await
}

#[cfg_attr(mobile, tauri::mobile_entry_point)]
pub fn run() {
    let app_state = AppState::new();
    let broker = CloudRelayBroker::new();

    let state_bg = Arc::clone(&app_state);
    let broker_bg = Arc::clone(&broker);

    tauri::Builder::default()
        .plugin(tauri_plugin_dialog::init())
        .manage(ManagedContext {
            app: app_state,
            broker,
            watcher: SyncMutex::new(None),
        })
        .setup(move |app| {
            // Start live filesystem watcher for configured music folders
            let ctx = app.state::<ManagedContext>();
            rebuild_folder_watcher(app.handle(), &ctx);
            // Apply flagship OS-native vibrancy (Windows 11 Mica / Acrylic, macOS HudWindow)
            if let Some(window) = app.get_webview_window("main") {
                #[cfg(target_os = "windows")]
                {
                    if window_vibrancy::apply_mica(&window, Some(true)).is_err() {
                        let _ = window_vibrancy::apply_acrylic(&window, Some((12, 13, 20, 215)));
                    }
                }
                #[cfg(target_os = "macos")]
                {
                    let _ = window_vibrancy::apply_vibrancy(
                        &window,
                        window_vibrancy::NSVisualEffectMaterial::HudWindow,
                        None,
                        None,
                    );
                }
            }

            // Start AURALIS Connect LAN HTTP + mDNS + Cloud Relay background services
            tauri::async_runtime::spawn(async move {
                connect::start_connect_services(Arc::clone(&state_bg), Arc::clone(&broker_bg));

                // Natural track-end & true 0ms gapless advance monitor
                let mut last_end_count = state_bg
                    .audio
                    .metrics
                    .track_ended_counter
                    .load(Ordering::Relaxed);
                let mut last_gapless_count = state_bg
                    .audio
                    .metrics
                    .gapless_advanced_counter
                    .load(Ordering::Relaxed);
                let mut ticker = tokio::time::interval(Duration::from_millis(120));
                loop {
                    ticker.tick().await;
                    let gcur = state_bg
                        .audio
                        .metrics
                        .gapless_advanced_counter
                        .load(Ordering::Relaxed);
                    if gcur != last_gapless_count {
                        last_gapless_count = gcur;
                        state_bg.on_gapless_advanced();
                    }
                    let cur = state_bg
                        .audio
                        .metrics
                        .track_ended_counter
                        .load(Ordering::Relaxed);
                    if cur != last_end_count {
                        last_end_count = cur;
                        state_bg.next_track(true);
                    }
                }
            });

            Ok(())
        })
        .invoke_handler(tauri::generate_handler![
            get_bootstrap,
            scan_library,
            remove_music_folder,
            show_in_folder,
            get_playback_snapshot,
            get_spectrum_frame,
            get_queue,
            play_tracks,
            play_queue_index,
            queue_play_next,
            remove_queue_item,
            toggle_play_pause,
            next_track,
            prev_track,
            seek_to,
            set_volume,
            set_muted,
            toggle_shuffle,
            cycle_repeat,
            toggle_favorite,
            create_playlist,
            add_to_playlist,
            remove_from_playlist,
            delete_playlist,
            list_output_devices,
            set_output_device,
            set_exclusive_mode,
            update_audio_engine_settings,
            set_ab_loop,
            set_sleep_timer,
            scan_library_replay_gain,
            analyze_spek,
            export_spek_png,
            preview_dsp_config,
            update_dsp_config,
            compute_dsp_clip_fix,
            save_ui_prefs,
            fetch_lyrics,
            get_connect_overview,
            respond_pair_request,
            pair_lan_device,
            update_cloud_relay_config,
            import_cloud_relay_share_code,
            export_cloud_relay_share_code,
            test_cloud_relay,
            get_remote_peer_status,
            get_remote_peer_library,
            send_remote_peer_command,
        ])
        .run(tauri::generate_context!())
        .expect("error while running AURALIS Desktop");
}
