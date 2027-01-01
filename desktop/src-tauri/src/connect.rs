use crate::audio::AudioCommand;
use crate::models::{ConnectPeer, IncomingPairPopup, RemoteStatusDto, RemoteTrackDto};
use crate::state::AppState;
use aes_gcm::{
    aead::{Aead, KeyInit},
    Aes256Gcm, Nonce,
};
use axum::{
    extract::{Path as AxumPath, Query, State},
    http::{HeaderMap, StatusCode},
    response::IntoResponse,
    routing::{get, post},
    Json, Router,
};
use base64::{engine::general_purpose::STANDARD as B64, Engine};
use futures_util::{SinkExt, StreamExt};
use mdns_sd::{ServiceDaemon, ServiceEvent, ServiceInfo};
use percent_encoding::{percent_decode_str, utf8_percent_encode, NON_ALPHANUMERIC};
use rand::RngCore;
use serde_json::{json, Value};
use sha2::{Digest, Sha256};
use std::collections::HashMap;
use std::net::SocketAddr;
use std::path::Path;
use std::sync::Arc;
use std::time::Duration;
use tokio::sync::{mpsc, oneshot, Mutex};
use tokio_tungstenite::tungstenite::Message;

const ROOM_SALT: &str = "auralis-relay-room-v1:";
const KEY_SALT: &str = "auralis-relay-aes-v1:";
const MDNS_TYPE: &str = "_auralis._tcp.local.";

// ── Cloud Relay Crypto & Share Code (100% compatible with Android AuralisCloudRelay.kt) ──

pub fn derive_room_id(secret: &str) -> String {
    let mut hasher = Sha256::new();
    hasher.update(format!("{ROOM_SALT}{}", secret.trim()).as_bytes());
    hex::encode(hasher.finalize())
}

pub fn derive_aes_key(secret: &str) -> [u8; 32] {
    let mut hasher = Sha256::new();
    hasher.update(format!("{KEY_SALT}{}", secret.trim()).as_bytes());
    let digest = hasher.finalize();
    let mut key = [0u8; 32];
    key.copy_from_slice(&digest);
    key
}

pub fn encrypt_payload(plain_utf8: &str, key: &[u8; 32]) -> Result<(String, String), String> {
    let cipher = Aes256Gcm::new_from_slice(key).map_err(|e| e.to_string())?;
    let mut iv = [0u8; 12];
    rand::thread_rng().fill_bytes(&mut iv);
    let ct = cipher
        .encrypt(Nonce::from_slice(&iv), plain_utf8.as_bytes())
        .map_err(|e| format!("Encrypt error: {e}"))?;
    Ok((B64.encode(iv), B64.encode(ct)))
}

pub fn decrypt_payload(iv_b64: &str, ct_b64: &str, key: &[u8; 32]) -> Option<String> {
    let iv = B64.decode(iv_b64.trim()).ok()?;
    let ct = B64.decode(ct_b64.trim()).ok()?;
    if iv.len() != 12 || ct.len() < 16 {
        return None;
    }
    let cipher = Aes256Gcm::new_from_slice(key).ok()?;
    let plain = cipher.decrypt(Nonce::from_slice(&iv), ct.as_ref()).ok()?;
    String::from_utf8(plain).ok()
}

pub fn normalize_http_base_url(raw: &str) -> String {
    let trimmed = raw.trim().trim_end_matches('/');
    if trimmed.is_empty() {
        return String::new();
    }
    let with_scheme = if trimmed.starts_with("https://") || trimmed.starts_with("http://") {
        trimmed.to_string()
    } else if let Some(rest) = trimmed.strip_prefix("wss://") {
        format!("https://{rest}")
    } else if let Some(rest) = trimmed.strip_prefix("ws://") {
        format!("http://{rest}")
    } else {
        format!("https://{trimmed}")
    };
    let clean = with_scheme
        .split("/relay/")
        .next()
        .unwrap_or(&with_scheme)
        .split("/health")
        .next()
        .unwrap_or(&with_scheme)
        .trim_end_matches('/');
    if clean.len() > 8 && clean.contains('.') {
        clean.to_string()
    } else {
        String::new()
    }
}

pub fn decode_share_config(raw: &str) -> Option<(String, String)> {
    let t = raw.trim();
    if !t.to_ascii_lowercase().starts_with("auralis-relay://") {
        return None;
    }
    let query = t.split_once('?')?.1;
    let mut url = String::new();
    let mut secret = String::new();
    for pair in query.split('&') {
        if let Some((k, v)) = pair.split_once('=') {
            let dk = percent_decode_str(k).decode_utf8_lossy();
            let dv = percent_decode_str(v).decode_utf8_lossy();
            if dk == "u" {
                url = normalize_http_base_url(&dv);
            } else if dk == "s" {
                secret = dv.trim().to_string();
            }
        }
    }
    if !url.is_empty() && secret.len() >= 8 {
        Some((url, secret))
    } else {
        None
    }
}

pub fn encode_share_config(raw_url: &str, secret: &str) -> String {
    let u = normalize_http_base_url(raw_url);
    let s = secret.trim();
    if u.is_empty() || s.is_empty() {
        return String::new();
    }
    let enc_u = utf8_percent_encode(&u, NON_ALPHANUMERIC).to_string();
    let enc_s = utf8_percent_encode(s, NON_ALPHANUMERIC).to_string();
    format!("auralis-relay://v1?u={enc_u}&s={enc_s}")
}

pub fn local_ipv4() -> String {
    local_ip_address::local_ip()
        .map(|ip| ip.to_string())
        .unwrap_or_else(|_| "127.0.0.1".into())
}

// ── Shared Cloud Relay Outbound RPC Broker ──

type PendingMap = Arc<Mutex<HashMap<String, oneshot::Sender<Option<Value>>>>>;

pub struct CloudRelayBroker {
    ws_tx: Mutex<Option<mpsc::UnboundedSender<String>>>,
    aes_key: Mutex<Option<[u8; 32]>>,
    pending: PendingMap,
}

impl CloudRelayBroker {
    pub fn new() -> Arc<Self> {
        Arc::new(Self {
            ws_tx: Mutex::new(None),
            aes_key: Mutex::new(None),
            pending: Arc::new(Mutex::new(HashMap::new())),
        })
    }

    pub async fn send_rpc(&self, peer_device_id: &str, payload: Value) -> Option<Value> {
        let tx = self.ws_tx.lock().await.clone()?;
        let key = (*self.aes_key.lock().await)?;
        let req_id = uuid::Uuid::new_v4().to_string()[..12].to_string();
        let (iv, ct) = encrypt_payload(&payload.to_string(), &key).ok()?;

        let (resp_tx, resp_rx) = oneshot::channel();
        self.pending.lock().await.insert(req_id.clone(), resp_tx);

        let frame = json!({
            "type": "rpc_req",
            "to": peer_device_id,
            "reqId": req_id,
            "iv": iv,
            "ct": ct,
        });

        if tx.send(frame.to_string()).is_err() {
            self.pending.lock().await.remove(&req_id);
            return None;
        }

        match tokio::time::timeout(Duration::from_secs(5), resp_rx).await {
            Ok(Ok(val)) => val,
            _ => {
                self.pending.lock().await.remove(&req_id);
                None
            }
        }
    }
}

// ── Start Background Services (LAN HTTP Server + mDNS + Cloud Relay Loop) ──

pub fn start_connect_services(state: Arc<AppState>, broker: Arc<CloudRelayBroker>) {
    // 1. LAN HTTP Server (port 5001, matching Android AuralisServer.PORT)
    let state_http = Arc::clone(&state);
    tokio::spawn(async move {
        start_lan_http_server(state_http).await;
    });

    // 2. mDNS Broadcast & Peer Discovery (_auralis._tcp.local.)
    let state_mdns = Arc::clone(&state);
    tokio::spawn(async move {
        // Give HTTP server a moment to bind its port
        tokio::time::sleep(Duration::from_millis(450)).await;
        start_mdns_service(state_mdns).await;
    });

    // 3. Cloud Relay WebSocket Worker
    let state_cloud = Arc::clone(&state);
    tokio::spawn(async move {
        run_cloud_relay_loop(state_cloud, broker).await;
    });
}

async fn start_lan_http_server(state: Arc<AppState>) {
    let app = Router::new()
        .route("/auralis/info", get(http_info))
        .route("/auralis/pair", post(http_pair_pin))
        .route("/auralis/pair/request", post(http_pair_request))
        .route("/auralis/pair/status", get(http_pair_status))
        .route("/auralis/remote/status", get(http_remote_status))
        .route("/auralis/remote/queue", get(http_remote_queue))
        .route("/auralis/remote/library", get(http_remote_library))
        .route("/auralis/remote/cover", get(http_remote_cover_current))
        .route("/auralis/remote/cover/:key", get(http_remote_cover_key))
        .route("/auralis/remote/command", post(http_remote_command))
        .with_state(Arc::clone(&state));

    let mut bound_listener = None;
    for port in [5001u16, 5002, 5003, 0] {
        let addr = SocketAddr::from(([0, 0, 0, 0], port));
        if let Ok(listener) = tokio::net::TcpListener::bind(addr).await {
            if let Ok(local) = listener.local_addr() {
                *state.lan_port.write() = local.port();
            }
            bound_listener = Some(listener);
            break;
        }
    }

    if let Some(listener) = bound_listener {
        let _ = axum::serve(listener, app).await;
    }
}

fn is_authorized(state: &AppState, headers: &HeaderMap, query: &HashMap<String, String>) -> bool {
    let p = state.persisted.read();
    let supplied_token = headers
        .get("x-auralis-token")
        .and_then(|v| v.to_str().ok())
        .or_else(|| query.get("token").map(|s| s.as_str()));
    let supplied_pin = headers
        .get("x-auralis-pin")
        .and_then(|v| v.to_str().ok())
        .or_else(|| query.get("pin").map(|s| s.as_str()));

    if let Some(tok) = supplied_token {
        if !tok.trim().is_empty() && tok.trim() == p.lan_token {
            return true;
        }
    }
    if let Some(pin) = supplied_pin {
        if !pin.trim().is_empty() && pin.trim() == p.pairing_pin {
            return true;
        }
    }
    false
}

async fn http_info(State(state): State<Arc<AppState>>) -> impl IntoResponse {
    let p = state.persisted.read();
    Json(json!({
        "deviceId": p.device_id,
        "deviceName": p.device_name,
        "version": "Desktop 1.0",
        "authRequired": true,
        "hostingRoom": false
    }))
}

async fn http_pair_pin(
    State(state): State<Arc<AppState>>,
    headers: HeaderMap,
    Json(body): Json<Value>,
) -> impl IntoResponse {
    let supplied_pin = headers
        .get("x-auralis-pin")
        .and_then(|v| v.to_str().ok())
        .map(|s| s.to_string())
        .or_else(|| body.get("pin").and_then(|v| v.as_str()).map(|s| s.to_string()))
        .unwrap_or_default();

    let (expected_pin, my_token, my_id, my_name) = {
        let p = state.persisted.read();
        (
            p.pairing_pin.clone(),
            p.lan_token.clone(),
            p.device_id.clone(),
            p.device_name.clone(),
        )
    };

    if supplied_pin.trim() != expected_pin {
        return (
            StatusCode::UNAUTHORIZED,
            Json(json!({ "ok": false, "error": "unauthorized" })),
        );
    }

    // Reciprocal binding if requester shared their token
    let peer_id = body.get("deviceId").and_then(|v| v.as_str()).unwrap_or("").trim();
    let peer_name = body.get("deviceName").and_then(|v| v.as_str()).unwrap_or("AURALIS").trim();
    let peer_tok = body.get("requesterToken").and_then(|v| v.as_str()).unwrap_or("").trim();
    let peer_ip = body.get("requesterIpv4").and_then(|v| v.as_str()).unwrap_or("").trim();
    let peer_port = body.get("requesterPort").and_then(|v| v.as_u64()).unwrap_or(5001) as u16;
    if !peer_id.is_empty() && peer_id != my_id && !peer_tok.is_empty() {
        upsert_bound_peer(
            &state,
            ConnectPeer {
                device_id: peer_id.into(),
                device_name: peer_name.into(),
                host: peer_ip.into(),
                port: peer_port,
                transport: "lan".into(),
                paired: true,
                reachable: true,
                hosting_room: false,
                auth_token: peer_tok.into(),
            },
        );
    }

    (
        StatusCode::OK,
        Json(json!({
            "ok": true,
            "token": my_token,
            "deviceId": my_id,
            "deviceName": my_name
        })),
    )
}

async fn http_pair_request(
    State(state): State<Arc<AppState>>,
    Json(body): Json<Value>,
) -> impl IntoResponse {
    let req_id = body
        .get("requestId")
        .and_then(|v| v.as_str())
        .filter(|s| !s.trim().is_empty())
        .map(|s| s.to_string())
        .unwrap_or_else(|| uuid::Uuid::new_v4().to_string()[..12].to_string());
    let dev_id = body.get("deviceId").and_then(|v| v.as_str()).unwrap_or("").trim().to_string();
    let dev_name = body.get("deviceName").and_then(|v| v.as_str()).unwrap_or("AURALIS").trim().to_string();
    let verify_code = body.get("verifyCode").and_then(|v| v.as_str()).unwrap_or("000").trim().to_string();
    let req_ip = body.get("requesterIpv4").and_then(|v| v.as_str()).unwrap_or("").trim().to_string();
    let req_port = body.get("requesterPort").and_then(|v| v.as_u64()).unwrap_or(5001) as u16;
    let req_tok = body.get("requesterToken").and_then(|v| v.as_str()).unwrap_or("").trim().to_string();

    if dev_id.is_empty() {
        return (StatusCode::BAD_REQUEST, Json(json!({ "ok": false })));
    }

    let popup = IncomingPairPopup {
        request_id: req_id.clone(),
        requester_device_id: dev_id,
        requester_name: dev_name,
        verify_code,
        requester_ip: req_ip,
        requester_port: req_port,
        requester_token: req_tok,
    };
    state
        .pending_pair_requests
        .write()
        .insert(req_id.clone(), (popup, "pending".into()));

    (
        StatusCode::OK,
        Json(json!({ "ok": true, "requestId": req_id, "status": "pending" })),
    )
}

async fn http_pair_status(
    State(state): State<Arc<AppState>>,
    Query(q): Query<HashMap<String, String>>,
) -> impl IntoResponse {
    let req_id = q.get("requestId").cloned().unwrap_or_default();
    let decision = state
        .pending_pair_requests
        .read()
        .get(&req_id)
        .map(|(_, d)| d.clone());
    match decision.as_deref() {
        Some("pending") => Json(json!({ "status": "pending" })),
        Some("rejected") => Json(json!({ "status": "rejected" })),
        Some("approved") => {
            let p = state.persisted.read();
            Json(json!({
                "status": "approved",
                "token": p.lan_token,
                "deviceId": p.device_id,
                "deviceName": p.device_name
            }))
        }
        _ => Json(json!({ "status": "expired" })),
    }
}

pub fn build_local_status_json(state: &AppState) -> Value {
    let snap = state.playback_snapshot();
    let dev_name = state.persisted.read().device_name.clone();
    let t = snap.current_track.as_ref();
    let vol_pct = (snap.volume * 100.0).round() as i32;
    json!({
        "deviceName": dev_name,
        "title": t.map(|x| x.title.as_str()).unwrap_or(""),
        "artist": t.map(|x| x.artist.as_str()).unwrap_or(""),
        "album": t.map(|x| x.album.as_str()).unwrap_or(""),
        "fileName": t.map(|x| x.file_name.as_str()).unwrap_or(""),
        "isPlaying": snap.is_playing,
        "positionMs": snap.position_ms,
        "durationMs": snap.duration_ms,
        "volumePct": vol_pct,
        "volumeStep": vol_pct,
        "volumeMaxStep": 100,
        "shuffleMode": snap.shuffle,
        "repeatMode": snap.repeat_mode,
        "queueIndex": snap.queue_index,
        "queueSize": snap.queue_size,
        "coverKey": t.map(|x| x.id.as_str()).unwrap_or(""),
        "streamAvailable": false,
        "streamKey": t.map(|x| x.id.as_str()).unwrap_or(""),
        "format": t.map(|x| x.format.to_lowercase()).unwrap_or_default(),
        "sampleRate": t.map(|x| x.sample_rate).unwrap_or(0),
        "bitDepth": t.map(|x| x.bit_depth).unwrap_or(0),
        "bitRate": t.map(|x| x.bit_rate_kbps as u64 * 1000).unwrap_or(0),
        "channels": t.map(|x| x.channels).unwrap_or(2)
    })
}

pub fn build_local_queue_json(state: &AppState) -> Value {
    let q = state.queue.read();
    let cur = *state.queue_index.read();
    let start = cur.saturating_sub(5);
    let items: Vec<Value> = q
        .iter()
        .enumerate()
        .skip(start)
        .take(50)
        .map(|(i, t)| {
            json!({
                "title": t.title,
                "artist": t.artist,
                "album": t.album,
                "fileName": t.file_name,
                "durationMs": t.duration_ms,
                "streamKey": t.id,
                "format": t.format.to_lowercase(),
                "sampleRate": t.sample_rate,
                "bitDepth": t.bit_depth,
                "bitRate": t.bit_rate_kbps as u64 * 1000,
                "channels": t.channels,
                "queueIndex": i
            })
        })
        .collect();
    json!({
        "currentIndex": cur,
        "totalSize": q.len(),
        "items": items
    })
}

pub fn build_local_library_json(
    state: &AppState,
    q: &str,
    sort: &str,
    asc: bool,
    limit: usize,
    offset: usize,
) -> Value {
    let tracks = state.persisted.read().tracks.clone();
    let lq = q.trim().to_lowercase();
    let mut filtered: Vec<_> = if lq.is_empty() {
        tracks
    } else {
        tracks
            .into_iter()
            .filter(|t| {
                t.title.to_lowercase().contains(&lq)
                    || t.artist.to_lowercase().contains(&lq)
                    || t.album.to_lowercase().contains(&lq)
            })
            .collect()
    };

    match sort.to_lowercase().as_str() {
        "artist" => filtered.sort_by(|a, b| a.artist.to_lowercase().cmp(&b.artist.to_lowercase())),
        "album" => filtered.sort_by(|a, b| a.album.to_lowercase().cmp(&b.album.to_lowercase())),
        "date" => filtered.sort_by_key(|t| t.date_modified),
        "duration" => filtered.sort_by_key(|t| t.duration_ms),
        "plays" => filtered.sort_by_key(|t| t.play_count),
        _ => filtered.sort_by(|a, b| a.title.to_lowercase().cmp(&b.title.to_lowercase())),
    }
    if !asc {
        filtered.reverse();
    }

    let total = filtered.len();
    let items: Vec<Value> = filtered
        .into_iter()
        .skip(offset)
        .take(limit.clamp(1, 100))
        .enumerate()
        .map(|(i, t)| {
            json!({
                "title": t.title,
                "artist": t.artist,
                "album": t.album,
                "fileName": t.file_name,
                "durationMs": t.duration_ms,
                "streamKey": t.id,
                "format": t.format.to_lowercase(),
                "sampleRate": t.sample_rate,
                "bitDepth": t.bit_depth,
                "bitRate": t.bit_rate_kbps as u64 * 1000,
                "channels": t.channels,
                "queueIndex": offset + i
            })
        })
        .collect();
    json!({ "totalCount": total, "items": items })
}

pub fn execute_incoming_remote_command(state: &AppState, cmd: &Value) -> bool {
    let action = cmd
        .get("action")
        .and_then(|v| v.as_str())
        .unwrap_or("")
        .trim()
        .to_lowercase();

    match action.as_str() {
        "play_pause" => {
            state.toggle_play_pause();
            true
        }
        "play" => {
            state.audio.send(AudioCommand::Play);
            true
        }
        "pause" => {
            state.audio.send(AudioCommand::Pause);
            true
        }
        "next" => {
            state.next_track(false);
            true
        }
        "prev" => {
            state.prev_track();
            true
        }
        "seek" => {
            let pos = cmd.get("positionMs").and_then(|v| v.as_u64()).unwrap_or(0);
            state.audio.send(AudioCommand::Seek(pos));
            true
        }
        "volume" | "volume_step" => {
            let pct = cmd
                .get("volumePct")
                .and_then(|v| v.as_f64())
                .or_else(|| cmd.get("volumeStep").and_then(|v| v.as_f64()))
                .unwrap_or(80.0);
            let vol = (pct as f32 / 100.0).clamp(0.0, 1.0);
            state.audio.send(AudioCommand::SetVolume(vol));
            state.persisted.write().volume = vol;
            true
        }
        "toggle_shuffle" => {
            let mut s = state.shuffle.write();
            *s = !*s;
            true
        }
        "cycle_repeat" => {
            let mut r = state.repeat.write();
            *r = r.next();
            true
        }
        "jump_index" => {
            if let Some(idx) = cmd.get("queueIndex").and_then(|v| v.as_u64()) {
                state.play_queue_index(idx as usize);
                return true;
            }
            false
        }
        "remove_queue" => {
            if let Some(idx) = cmd.get("queueIndex").and_then(|v| v.as_u64()) {
                state.remove_from_queue(idx as usize);
                return true;
            }
            false
        }
        "play_library_track" | "handoff" => {
            let key = cmd.get("streamKey").and_then(|v| v.as_str()).unwrap_or("");
            let fname = cmd.get("fileName").and_then(|v| v.as_str()).unwrap_or("");
            let title = cmd.get("title").and_then(|v| v.as_str()).unwrap_or("");
            let artist = cmd.get("artist").and_then(|v| v.as_str()).unwrap_or("");
            let play_next = cmd.get("playNext").and_then(|v| v.as_bool()).unwrap_or(false);
            let pos = cmd.get("positionMs").and_then(|v| v.as_u64()).unwrap_or(0);

            let tracks = state.persisted.read().tracks.clone();
            let found_idx = tracks
                .iter()
                .position(|t| !key.is_empty() && t.id == key)
                .or_else(|| {
                    tracks
                        .iter()
                        .position(|t| !fname.is_empty() && t.file_name.eq_ignore_ascii_case(fname))
                })
                .or_else(|| {
                    tracks.iter().position(|t| {
                        !title.is_empty()
                            && t.title.eq_ignore_ascii_case(title)
                            && (artist.is_empty() || t.artist.eq_ignore_ascii_case(artist))
                    })
                });

            if let Some(idx) = found_idx {
                if play_next {
                    state.play_next_in_queue(tracks[idx].clone());
                } else {
                    state.play_queue(tracks, idx, pos);
                }
                return true;
            }
            false
        }
        _ => false,
    }
}

fn encode_cover_jpeg(state: &AppState, key: &str, max_dim: u32) -> Option<Vec<u8>> {
    let cover_path = if !key.is_empty() {
        state
            .persisted
            .read()
            .tracks
            .iter()
            .find(|t| t.id == key)
            .and_then(|t| t.cover_path.clone())
    } else {
        state.current_track().and_then(|t| t.cover_path)
    }?;

    let img = image::open(Path::new(&cover_path)).ok()?;
    let thumb = img.thumbnail(max_dim, max_dim).to_rgb8();
    let mut buf = std::io::Cursor::new(Vec::new());
    thumb
        .write_to(&mut buf, image::ImageFormat::Jpeg)
        .ok()?;
    Some(buf.into_inner())
}

async fn http_remote_status(
    State(state): State<Arc<AppState>>,
    headers: HeaderMap,
    Query(q): Query<HashMap<String, String>>,
) -> impl IntoResponse {
    if !is_authorized(&state, &headers, &q) {
        return (StatusCode::UNAUTHORIZED, Json(json!({ "ok": false }))).into_response();
    }
    Json(build_local_status_json(&state)).into_response()
}

async fn http_remote_queue(
    State(state): State<Arc<AppState>>,
    headers: HeaderMap,
    Query(q): Query<HashMap<String, String>>,
) -> impl IntoResponse {
    if !is_authorized(&state, &headers, &q) {
        return (StatusCode::UNAUTHORIZED, Json(json!({ "ok": false }))).into_response();
    }
    Json(build_local_queue_json(&state)).into_response()
}

async fn http_remote_library(
    State(state): State<Arc<AppState>>,
    headers: HeaderMap,
    Query(q): Query<HashMap<String, String>>,
) -> impl IntoResponse {
    if !is_authorized(&state, &headers, &q) {
        return (StatusCode::UNAUTHORIZED, Json(json!({ "ok": false }))).into_response();
    }
    let query = q.get("q").cloned().unwrap_or_default();
    let sort = q.get("sort").cloned().unwrap_or_else(|| "title".into());
    let asc = q.get("asc").map(|s| s != "false").unwrap_or(true);
    let limit = q.get("limit").and_then(|s| s.parse().ok()).unwrap_or(60);
    let offset = q.get("offset").and_then(|s| s.parse().ok()).unwrap_or(0);
    Json(build_local_library_json(&state, &query, &sort, asc, limit, offset)).into_response()
}

async fn http_remote_cover_current(
    State(state): State<Arc<AppState>>,
    headers: HeaderMap,
    Query(q): Query<HashMap<String, String>>,
) -> impl IntoResponse {
    if !is_authorized(&state, &headers, &q) {
        return StatusCode::UNAUTHORIZED.into_response();
    }
    match encode_cover_jpeg(&state, "", 600) {
        Some(bytes) => ([(axum::http::header::CONTENT_TYPE, "image/jpeg")], bytes).into_response(),
        None => StatusCode::NO_CONTENT.into_response(),
    }
}

async fn http_remote_cover_key(
    State(state): State<Arc<AppState>>,
    AxumPath(key): AxumPath<String>,
    headers: HeaderMap,
    Query(q): Query<HashMap<String, String>>,
) -> impl IntoResponse {
    if !is_authorized(&state, &headers, &q) {
        return StatusCode::UNAUTHORIZED.into_response();
    }
    match encode_cover_jpeg(&state, &key, 600) {
        Some(bytes) => ([(axum::http::header::CONTENT_TYPE, "image/jpeg")], bytes).into_response(),
        None => StatusCode::NO_CONTENT.into_response(),
    }
}

async fn http_remote_command(
    State(state): State<Arc<AppState>>,
    headers: HeaderMap,
    Query(q): Query<HashMap<String, String>>,
    Json(body): Json<Value>,
) -> impl IntoResponse {
    if !is_authorized(&state, &headers, &q) {
        return (StatusCode::UNAUTHORIZED, Json(json!({ "ok": false }))).into_response();
    }
    let ok = execute_incoming_remote_command(&state, &body);
    Json(json!({ "ok": ok })).into_response()
}

// ── mDNS Discovery & Registration (_auralis._tcp.local.) ──

async fn start_mdns_service(state: Arc<AppState>) {
    let Ok(mdns) = ServiceDaemon::new() else {
        return;
    };

    let (my_id, my_name, port) = {
        let p = state.persisted.read();
        (p.device_id.clone(), p.device_name.clone(), *state.lan_port.read())
    };
    let ip = local_ipv4();
    let host_label = format!("auralis-{}.local.", my_id.replace('_', "-"));
    let instance_name = format!("Auralis-{}", &my_id[..my_id.len().min(8)]);
    if let Ok(service_info) = ServiceInfo::new(
        MDNS_TYPE,
        &instance_name,
        &host_label,
        &ip,
        port,
        None,
    ) {
        let _ = mdns.register(service_info);
    }

    let Ok(receiver) = mdns.browse(MDNS_TYPE) else {
        return;
    };

    let http = reqwest::Client::builder()
        .timeout(Duration::from_secs(3))
        .build()
        .unwrap_or_default();

    let _ = my_name;
    while let Ok(event) = receiver.recv_async().await {
        if let ServiceEvent::ServiceResolved(info) = event {
            let port = info.get_port();
            let ipv4 = info
                .get_addresses()
                .iter()
                .find(|a| a.is_ipv4())
                .map(|a| a.to_string());
            let Some(host) = ipv4 else { continue };
            let url = format!("http://{host}:{port}/auralis/info");
            if let Ok(resp) = http.get(&url).send().await {
                if let Ok(val) = resp.json::<Value>().await {
                    let pid = val.get("deviceId").and_then(|v| v.as_str()).unwrap_or("").trim();
                    let pname = val.get("deviceName").and_then(|v| v.as_str()).unwrap_or("AURALIS").trim();
                    let hosting = val.get("hostingRoom").and_then(|v| v.as_bool()).unwrap_or(false);
                    if pid.is_empty() || pid == my_id {
                        continue;
                    }
                    let existing_tok = state
                        .persisted
                        .read()
                        .bound_peers
                        .iter()
                        .find(|b| b.device_id == pid)
                        .map(|b| b.auth_token.clone())
                        .unwrap_or_default();
                    let peer = ConnectPeer {
                        device_id: pid.to_string(),
                        device_name: pname.to_string(),
                        host,
                        port,
                        transport: "lan".into(),
                        paired: !existing_tok.is_empty(),
                        reachable: true,
                        hosting_room: hosting,
                        auth_token: existing_tok,
                    };
                    state.discovered_lan_peers.write().insert(pid.to_string(), peer);
                }
            }
        }
    }
}

pub fn upsert_bound_peer(state: &AppState, peer: ConnectPeer) {
    {
        let mut p = state.persisted.write();
        if let Some(existing) = p.bound_peers.iter_mut().find(|b| b.device_id == peer.device_id) {
            *existing = peer.clone();
        } else {
            p.bound_peers.push(peer.clone());
        }
    }
    state
        .discovered_lan_peers
        .write()
        .insert(peer.device_id.clone(), peer);
    state.save_persisted();
}

// ── Cloud Relay E2E Encrypted WebSocket Loop ──

async fn run_cloud_relay_loop(state: Arc<AppState>, broker: Arc<CloudRelayBroker>) {
    loop {
        let cfg = state.persisted.read().cloud_relay.clone();
        let my_id = state.persisted.read().device_id.clone();

        if !cfg.enabled || normalize_http_base_url(&cfg.url).is_empty() || cfg.secret.trim().len() < 8 {
            *state.cloud_state.write() = "DISABLED".into();
            *state.cloud_error.write() = None;
            state.online_cloud_peers.write().clear();
            *broker.ws_tx.lock().await = None;
            state.cloud_reconnect_notify.notified().await;
            continue;
        }

        let base = normalize_http_base_url(&cfg.url);
        let ws_base = if let Some(rest) = base.strip_prefix("https://") {
            format!("wss://{rest}")
        } else if let Some(rest) = base.strip_prefix("http://") {
            format!("ws://{rest}")
        } else {
            format!("wss://{base}")
        };
        let room_id = derive_room_id(&cfg.secret);
        let aes_key = derive_aes_key(&cfg.secret);
        let ws_url = format!("{ws_base}/relay/{room_id}?deviceId={my_id}");

        *state.cloud_state.write() = "CONNECTING".into();
        *state.cloud_error.write() = None;

        match tokio_tungstenite::connect_async(&ws_url).await {
            Ok((ws_stream, _)) => {
                *state.cloud_state.write() = "CONNECTED".into();
                *broker.aes_key.lock().await = Some(aes_key);
                let (mut sink, mut stream) = ws_stream.split();
                let (out_tx, mut out_rx) = mpsc::unbounded_channel::<String>();
                *broker.ws_tx.lock().await = Some(out_tx.clone());

                let _ = out_tx.send(json!({ "type": "hello" }).to_string());

                let write_task = tokio::spawn(async move {
                    while let Some(msg) = out_rx.recv().await {
                        if sink.send(Message::Text(msg)).await.is_err() {
                            break;
                        }
                    }
                });

                let mut ping_interval = tokio::time::interval(Duration::from_secs(40));
                loop {
                    tokio::select! {
                        _ = state.cloud_reconnect_notify.notified() => {
                            break;
                        }
                        _ = ping_interval.tick() => {
                            let _ = out_tx.send(json!({ "type": "ping" }).to_string());
                        }
                        next_msg = stream.next() => {
                            match next_msg {
                                Some(Ok(Message::Text(txt))) => {
                                    handle_cloud_frame(&state, &broker, &out_tx, &aes_key, &my_id, &txt).await;
                                }
                                Some(Ok(Message::Close(_))) | None => break,
                                Some(Err(e)) => {
                                    *state.cloud_error.write() = Some(e.to_string());
                                    break;
                                }
                                _ => {}
                            }
                        }
                    }
                }
                write_task.abort();
                *broker.ws_tx.lock().await = None;
                state.online_cloud_peers.write().clear();
            }
            Err(e) => {
                *state.cloud_state.write() = "ERROR".into();
                *state.cloud_error.write() = Some(e.to_string());
            }
        }

        tokio::select! {
            _ = tokio::time::sleep(Duration::from_secs(4)) => {}
            _ = state.cloud_reconnect_notify.notified() => {}
        }
    }
}

async fn handle_cloud_frame(
    state: &Arc<AppState>,
    broker: &Arc<CloudRelayBroker>,
    out_tx: &mpsc::UnboundedSender<String>,
    aes_key: &[u8; 32],
    my_id: &str,
    raw: &str,
) {
    let Ok(env) = serde_json::from_str::<Value>(raw) else {
        return;
    };
    let ftype = env.get("type").and_then(|v| v.as_str()).unwrap_or("");
    match ftype {
        "presence" => {
            if let Some(arr) = env.get("peers").and_then(|v| v.as_array()) {
                let mut map = HashMap::new();
                for item in arr {
                    let pid = item.as_str().unwrap_or("").trim();
                    if pid.is_empty() || pid == my_id {
                        continue;
                    }
                    let existing_name = state
                        .online_cloud_peers
                        .read()
                        .get(pid)
                        .map(|p| p.device_name.clone())
                        .or_else(|| {
                            state
                                .persisted
                                .read()
                                .bound_peers
                                .iter()
                                .find(|b| b.device_id == pid)
                                .map(|b| b.device_name.clone())
                        })
                        .unwrap_or_else(|| pid.to_string());
                    map.insert(
                        pid.to_string(),
                        ConnectPeer {
                            device_id: pid.to_string(),
                            device_name: existing_name,
                            host: "cloud://relay".into(),
                            port: 0,
                            transport: "cloud".into(),
                            paired: true,
                            reachable: true,
                            hosting_room: false,
                            auth_token: "cloud_e2e".into(),
                        },
                    );
                }
                let ids: Vec<String> = map.keys().cloned().collect();
                *state.online_cloud_peers.write() = map;

                // Hydrate real friendly device names from each online cloud peer
                for pid in ids {
                    let st = Arc::clone(state);
                    let br = Arc::clone(broker);
                    tokio::spawn(async move {
                        if let Some(res) = br.send_rpc(&pid, json!({ "op": "status" })).await {
                            if let Some(name) = res
                                .get("data")
                                .and_then(|d| d.get("deviceName"))
                                .and_then(|v| v.as_str())
                            {
                                let hosting = res
                                    .get("hostingRoom")
                                    .and_then(|v| v.as_bool())
                                    .unwrap_or(false);
                                if let Some(entry) = st.online_cloud_peers.write().get_mut(&pid) {
                                    if !name.trim().is_empty() {
                                        entry.device_name = name.trim().to_string();
                                    }
                                    entry.hosting_room = hosting;
                                }
                            }
                        }
                    });
                }
            }
        }
        "rpc_res" => {
            let req_id = env.get("reqId").and_then(|v| v.as_str()).unwrap_or("");
            if let Some(tx) = broker.pending.lock().await.remove(req_id) {
                let iv = env.get("iv").and_then(|v| v.as_str()).unwrap_or("");
                let ct = env.get("ct").and_then(|v| v.as_str()).unwrap_or("");
                let decoded = decrypt_payload(iv, ct, aes_key)
                    .and_then(|s| serde_json::from_str::<Value>(&s).ok());
                let _ = tx.send(decoded);
            }
        }
        "rpc_req" => {
            let from = env.get("from").and_then(|v| v.as_str()).unwrap_or("").to_string();
            let req_id = env.get("reqId").and_then(|v| v.as_str()).unwrap_or("").to_string();
            let iv = env.get("iv").and_then(|v| v.as_str()).unwrap_or("");
            let ct = env.get("ct").and_then(|v| v.as_str()).unwrap_or("");
            let Some(plain) = decrypt_payload(iv, ct, aes_key) else {
                return;
            };
            let Ok(req_body) = serde_json::from_str::<Value>(&plain) else {
                return;
            };
            let op = req_body.get("op").and_then(|v| v.as_str()).unwrap_or("");
            let response = match op {
                "status" => json!({
                    "ok": true,
                    "hostingRoom": false,
                    "data": build_local_status_json(state)
                }),
                "queue" => json!({
                    "ok": true,
                    "data": build_local_queue_json(state)
                }),
                "library" => {
                    let q = req_body.get("q").and_then(|v| v.as_str()).unwrap_or("");
                    let sort = req_body.get("sort").and_then(|v| v.as_str()).unwrap_or("title");
                    let asc = req_body.get("asc").and_then(|v| v.as_bool()).unwrap_or(true);
                    let limit = req_body.get("limit").and_then(|v| v.as_u64()).unwrap_or(60) as usize;
                    let offset = req_body.get("offset").and_then(|v| v.as_u64()).unwrap_or(0) as usize;
                    json!({
                        "ok": true,
                        "data": build_local_library_json(state, q, sort, asc, limit, offset)
                    })
                }
                "cover" => {
                    let key = req_body.get("streamKey").and_then(|v| v.as_str()).unwrap_or("");
                    match encode_cover_jpeg(state, key, 160) {
                        Some(bytes) => json!({ "ok": true, "jpegB64": B64.encode(bytes) }),
                        None => json!({ "ok": false }),
                    }
                }
                "command" => {
                    let ok = req_body
                        .get("cmd")
                        .map(|c| execute_incoming_remote_command(state, c))
                        .unwrap_or(false);
                    json!({ "ok": ok })
                }
                _ => json!({ "ok": false }),
            };
            if let Ok((res_iv, res_ct)) = encrypt_payload(&response.to_string(), aes_key) {
                let frame = json!({
                    "type": "rpc_res",
                    "to": from,
                    "reqId": req_id,
                    "iv": res_iv,
                    "ct": res_ct
                });
                let _ = out_tx.send(frame.to_string());
            }
        }
        _ => {}
    }
}

// ── Outbound Remote Client (Desktop controls paired Android over LAN or Cloud Relay) ──

pub async fn pair_lan_peer_with_pin(
    state: &AppState,
    host: &str,
    port: u16,
    pin: &str,
) -> Result<ConnectPeer, String> {
    let client = reqwest::Client::builder()
        .timeout(Duration::from_secs(5))
        .build()
        .map_err(|e| e.to_string())?;
    let (my_id, my_name, my_tok, my_port) = {
        let p = state.persisted.read();
        (
            p.device_id.clone(),
            p.device_name.clone(),
            p.lan_token.clone(),
            *state.lan_port.read(),
        )
    };
    let url = format!("http://{host}:{port}/auralis/pair");
    let resp = client
        .post(&url)
        .header("X-Auralis-Pin", pin.trim())
        .json(&json!({
            "pin": pin.trim(),
            "deviceId": my_id,
            "deviceName": my_name,
            "requesterToken": my_tok,
            "requesterIpv4": local_ipv4(),
            "requesterPort": my_port
        }))
        .send()
        .await
        .map_err(|e| format!("Network error: {e}"))?;

    if !resp.status().is_success() {
        return Err(format!("Pairing rejected (HTTP {})", resp.status().as_u16()));
    }
    let val: Value = resp.json().await.map_err(|e| e.to_string())?;
    let tok = val.get("token").and_then(|v| v.as_str()).unwrap_or("").to_string();
    let did = val.get("deviceId").and_then(|v| v.as_str()).unwrap_or(host).to_string();
    let dname = val.get("deviceName").and_then(|v| v.as_str()).unwrap_or("AURALIS").to_string();
    if tok.is_empty() {
        return Err("Missing auth token in pairing response".into());
    }
    let peer = ConnectPeer {
        device_id: did,
        device_name: dname,
        host: host.to_string(),
        port,
        transport: "lan".into(),
        paired: true,
        reachable: true,
        hosting_room: false,
        auth_token: tok,
    };
    upsert_bound_peer(state, peer.clone());
    Ok(peer)
}

pub async fn fetch_peer_status(
    peer: &ConnectPeer,
    broker: &CloudRelayBroker,
) -> Result<RemoteStatusDto, String> {
    let (data, cover_b64) = if peer.transport == "cloud" {
        let res = broker
            .send_rpc(&peer.device_id, json!({ "op": "status" }))
            .await
            .ok_or_else(|| "Cloud peer unreachable".to_string())?;
        let d = res.get("data").cloned().unwrap_or(Value::Null);
        let cov = broker
            .send_rpc(&peer.device_id, json!({ "op": "cover" }))
            .await
            .and_then(|v| v.get("jpegB64").and_then(|b| b.as_str()).map(|s| s.to_string()));
        (d, cov)
    } else {
        let client = reqwest::Client::builder()
            .timeout(Duration::from_secs(4))
            .build()
            .map_err(|e| e.to_string())?;
        let url = format!("http://{}:{}/auralis/remote/status", peer.host, peer.port);
        let resp = client
            .get(&url)
            .header("X-Auralis-Token", &peer.auth_token)
            .send()
            .await
            .map_err(|e| e.to_string())?;
        if !resp.status().is_success() {
            return Err(format!("HTTP {}", resp.status().as_u16()));
        }
        let d: Value = resp.json().await.map_err(|e| e.to_string())?;
        let cov_url = format!("http://{}:{}/auralis/remote/cover", peer.host, peer.port);
        let cov = match client
            .get(&cov_url)
            .header("X-Auralis-Token", &peer.auth_token)
            .send()
            .await
        {
            Ok(r) if r.status().is_success() => r.bytes().await.ok().map(|b| B64.encode(b)),
            _ => None,
        };
        (d, cov)
    };

    Ok(RemoteStatusDto {
        device_name: data.get("deviceName").and_then(|v| v.as_str()).unwrap_or(&peer.device_name).into(),
        title: data.get("title").and_then(|v| v.as_str()).unwrap_or("").into(),
        artist: data.get("artist").and_then(|v| v.as_str()).unwrap_or("").into(),
        album: data.get("album").and_then(|v| v.as_str()).unwrap_or("").into(),
        file_name: data.get("fileName").and_then(|v| v.as_str()).unwrap_or("").into(),
        is_playing: data.get("isPlaying").and_then(|v| v.as_bool()).unwrap_or(false),
        position_ms: data.get("positionMs").and_then(|v| v.as_u64()).unwrap_or(0),
        duration_ms: data.get("durationMs").and_then(|v| v.as_u64()).unwrap_or(0),
        volume_pct: data.get("volumePct").and_then(|v| v.as_i64()).unwrap_or(50) as i32,
        shuffle_mode: data.get("shuffleMode").and_then(|v| v.as_bool()).unwrap_or(false),
        repeat_mode: data.get("repeatMode").and_then(|v| v.as_i64()).unwrap_or(0) as i32,
        queue_index: data.get("queueIndex").and_then(|v| v.as_i64()).unwrap_or(0) as i32,
        queue_size: data.get("queueSize").and_then(|v| v.as_i64()).unwrap_or(0) as i32,
        format: data.get("format").and_then(|v| v.as_str()).unwrap_or("").into(),
        sample_rate: data.get("sampleRate").and_then(|v| v.as_i64()).unwrap_or(0) as i32,
        bit_depth: data.get("bitDepth").and_then(|v| v.as_i64()).unwrap_or(0) as i32,
        cover_b64,
    })
}

pub async fn fetch_peer_library(
    peer: &ConnectPeer,
    broker: &CloudRelayBroker,
    query: &str,
) -> Result<Vec<RemoteTrackDto>, String> {
    let data = if peer.transport == "cloud" {
        let res = broker
            .send_rpc(
                &peer.device_id,
                json!({ "op": "library", "q": query, "sort": "title", "asc": true, "limit": 60, "offset": 0 }),
            )
            .await
            .ok_or_else(|| "Cloud peer unreachable".to_string())?;
        res.get("data").cloned().unwrap_or(Value::Null)
    } else {
        let client = reqwest::Client::builder()
            .timeout(Duration::from_secs(5))
            .build()
            .map_err(|e| e.to_string())?;
        let url = format!("http://{}:{}/auralis/remote/library", peer.host, peer.port);
        let resp = client
            .get(&url)
            .query(&[("q", query), ("limit", "60"), ("offset", "0")])
            .header("X-Auralis-Token", &peer.auth_token)
            .send()
            .await
            .map_err(|e| e.to_string())?;
        resp.json::<Value>().await.map_err(|e| e.to_string())?
    };

    let items = data
        .get("items")
        .and_then(|v| v.as_array())
        .cloned()
        .unwrap_or_default()
        .into_iter()
        .map(|o| RemoteTrackDto {
            title: o.get("title").and_then(|v| v.as_str()).unwrap_or("").into(),
            artist: o.get("artist").and_then(|v| v.as_str()).unwrap_or("").into(),
            album: o.get("album").and_then(|v| v.as_str()).unwrap_or("").into(),
            file_name: o.get("fileName").and_then(|v| v.as_str()).unwrap_or("").into(),
            duration_ms: o.get("durationMs").and_then(|v| v.as_u64()).unwrap_or(0),
            stream_key: o.get("streamKey").and_then(|v| v.as_str()).unwrap_or("").into(),
            format: o.get("format").and_then(|v| v.as_str()).unwrap_or("").into(),
            sample_rate: o.get("sampleRate").and_then(|v| v.as_i64()).unwrap_or(0) as i32,
            bit_depth: o.get("bitDepth").and_then(|v| v.as_i64()).unwrap_or(0) as i32,
            queue_index: o.get("queueIndex").and_then(|v| v.as_i64()).unwrap_or(-1) as i32,
        })
        .collect();
    Ok(items)
}

pub async fn send_peer_command(
    peer: &ConnectPeer,
    broker: &CloudRelayBroker,
    cmd: Value,
) -> Result<bool, String> {
    if peer.transport == "cloud" {
        let res = broker
            .send_rpc(&peer.device_id, json!({ "op": "command", "cmd": cmd }))
            .await
            .ok_or_else(|| "Cloud command timeout".to_string())?;
        return Ok(res.get("ok").and_then(|v| v.as_bool()).unwrap_or(false));
    }
    let client = reqwest::Client::builder()
        .timeout(Duration::from_secs(4))
        .build()
        .map_err(|e| e.to_string())?;
    let url = format!("http://{}:{}/auralis/remote/command", peer.host, peer.port);
    let resp = client
        .post(&url)
        .header("X-Auralis-Token", &peer.auth_token)
        .json(&cmd)
        .send()
        .await
        .map_err(|e| e.to_string())?;
    Ok(resp.status().is_success())
}

pub async fn test_cloud_relay_health(raw_url: &str) -> Result<String, String> {
    let base = normalize_http_base_url(raw_url);
    if base.is_empty() {
        return Err("Invalid relay URL".into());
    }
    let client = reqwest::Client::builder()
        .timeout(Duration::from_secs(6))
        .build()
        .map_err(|e| e.to_string())?;
    let resp = client
        .get(format!("{base}/health"))
        .send()
        .await
        .map_err(|e| format!("Network error: {e}"))?;
    if !resp.status().is_success() {
        return Err(format!("HTTP {}", resp.status().as_u16()));
    }
    let val: Value = resp.json().await.map_err(|e| e.to_string())?;
    if val.get("ok").and_then(|v| v.as_bool()) == Some(true)
        && val.get("service").and_then(|v| v.as_str()) == Some("auralis-cloud-relay")
    {
        Ok("Connected to AURALIS Cloud Relay".into())
    } else {
        Err("Unexpected health payload".into())
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn aes_256_gcm_roundtrip_matches_android_contract() {
        let secret = "test-super-secret-key-1234";
        let room_id = derive_room_id(secret);
        let key = derive_aes_key(secret);
        assert_eq!(room_id.len(), 64);
        assert_eq!(key.len(), 32);

        let plain = r#"{"op":"status","device":"AURALIS"}"#;
        let (iv, ct) = encrypt_payload(plain, &key).expect("encrypt");
        let dec = decrypt_payload(&iv, &ct, &key).expect("decrypt");
        assert_eq!(dec, plain);
    }

    #[test]
    fn share_config_roundtrip() {
        let encoded = encode_share_config("https://relay.example.workers.dev/", "mySecretKey99");
        assert!(encoded.starts_with("auralis-relay://v1?"));
        let (u, s) = decode_share_config(&encoded).expect("decode");
        assert_eq!(u, "https://relay.example.workers.dev");
        assert_eq!(s, "mySecretKey99");
    }
}
