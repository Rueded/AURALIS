import React, { useEffect, useState } from "react";
import {
  Check,
  Cloud,
  Copy,
  Laptop,
  Link2,
  Pause,
  Play,
  RefreshCw,
  Repeat,
  Search,
  Shuffle,
  SkipBack,
  SkipForward,
  Smartphone,
  Volume2,
  Wifi,
} from "lucide-react";
import { api, formatTime } from "../api";
import type { ConnectOverview, ConnectPeer, RemoteStatusDto, RemoteTrackDto } from "../types";
import { PrecisionFader, PrecisionToggle, SegmentedControl } from "./HardwareControls";

interface ConnectViewProps {
  connect: ConnectOverview;
  onRefreshConnect: () => void;
}

export const ConnectView: React.FC<ConnectViewProps> = ({ connect, onRefreshConnect }) => {
  const [selectedPeerId, setSelectedPeerId] = useState<string | null>(
    connect.peers.find((p) => p.reachable && p.paired)?.deviceId ?? null
  );
  const [remoteStatus, setRemoteStatus] = useState<RemoteStatusDto | null>(null);
  const [remoteTab, setRemoteTab] = useState<"control" | "library">("control");
  const [remoteLib, setRemoteLib] = useState<RemoteTrackDto[]>([]);
  const [remoteQuery, setRemoteQuery] = useState("");
  const [loadingRemote, setLoadingRemote] = useState(false);

  const [pairHost, setPairHost] = useState("");
  const [pairPin, setPairPin] = useState("");
  const [pairMsg, setPairMsg] = useState<string | null>(null);

  const [relayUrl, setRelayUrl] = useState(connect.cloudConfig.url);
  const [relaySecret, setRelaySecret] = useState(connect.cloudConfig.secret);
  const [relayEnabled, setRelayEnabled] = useState(connect.cloudConfig.enabled);
  const [shareCodeInput, setShareCodeInput] = useState("");
  const [relayFeedback, setRelayFeedback] = useState<string | null>(null);
  const [copiedShare, setCopiedShare] = useState(false);

  const selectedPeer: ConnectPeer | null =
    connect.peers.find((p) => p.deviceId === selectedPeerId) ?? null;

  useEffect(() => {
    setRelayUrl(connect.cloudConfig.url);
    setRelaySecret(connect.cloudConfig.secret);
    setRelayEnabled(connect.cloudConfig.enabled);
  }, [connect.cloudConfig.url, connect.cloudConfig.secret, connect.cloudConfig.enabled]);

  useEffect(() => {
    if (!selectedPeer || !selectedPeer.paired) {
      setRemoteStatus(null);
      return;
    }
    let alive = true;
    const poll = async () => {
      try {
        const st = await api.getRemotePeerStatus(selectedPeer.deviceId);
        if (alive) setRemoteStatus(st);
      } catch {
        // silent poll retry
      }
    };
    poll();
    const timer = setInterval(poll, 2200);
    return () => {
      alive = false;
      clearInterval(timer);
    };
  }, [selectedPeer?.deviceId, selectedPeer?.paired]);

  useEffect(() => {
    if (!selectedPeer || remoteTab !== "library") return;
    let alive = true;
    setLoadingRemote(true);
    api
      .getRemotePeerLibrary(selectedPeer.deviceId, remoteQuery)
      .then((items) => {
        if (alive) setRemoteLib(items);
      })
      .catch(() => {})
      .finally(() => {
        if (alive) setLoadingRemote(false);
      });
    return () => {
      alive = false;
    };
  }, [selectedPeer?.deviceId, remoteTab, remoteQuery]);

  const sendCmd = async (command: Record<string, unknown>) => {
    if (!selectedPeer) return;
    await api.sendRemotePeerCommand(selectedPeer.deviceId, command).catch(() => {});
    setTimeout(() => {
      api.getRemotePeerStatus(selectedPeer.deviceId).then(setRemoteStatus).catch(() => {});
    }, 260);
  };

  const handleManualPair = async () => {
    if (!pairHost.trim() || !pairPin.trim()) return;
    setPairMsg("Pairing…");
    try {
      const peer = await api.pairLanDevice(pairHost.trim(), 5001, pairPin.trim());
      setPairMsg(`Paired with ${peer.deviceName}`);
      setPairPin("");
      setSelectedPeerId(peer.deviceId);
      onRefreshConnect();
    } catch (err) {
      setPairMsg(String(err));
    }
  };

  const handleSaveCloud = async () => {
    setRelayFeedback("Applying…");
    await api.updateCloudRelayConfig({
      enabled: relayEnabled,
      url: relayUrl.trim(),
      secret: relaySecret.trim(),
    });
    setRelayFeedback("Saved & reconnecting");
    onRefreshConnect();
  };

  const handleImportShareCode = async () => {
    if (!shareCodeInput.trim()) return;
    try {
      await api.importCloudRelayShareCode(shareCodeInput.trim());
      setShareCodeInput("");
      setRelayFeedback("Imported & connected");
      onRefreshConnect();
    } catch (err) {
      setRelayFeedback(String(err));
    }
  };

  const handleCopyShareCode = async () => {
    const code = await api.exportCloudRelayShareCode();
    if (!code) return;
    await navigator.clipboard.writeText(code);
    setCopiedShare(true);
    setTimeout(() => setCopiedShare(false), 1800);
  };

  const handleTestRelay = async () => {
    setRelayFeedback("Testing…");
    try {
      const res = await api.testCloudRelay(relayUrl);
      setRelayFeedback(res);
    } catch (err) {
      setRelayFeedback(String(err));
    }
  };

  return (
    <div style={{ display: "flex", flexDirection: "column", gap: 22, maxWidth: 1120 }}>
      <div className="stage-header" style={{ marginBottom: 0 }}>
        <div>
          <h1 className="stage-title">AURALIS Connect</h1>
          <div className="stage-meta">Direct LAN & E2E Encrypted Cloud Relay between Desktop and Android</div>
        </div>
        <button className="btn-apple-glass" onClick={onRefreshConnect}>
          <RefreshCw size={13} /> Refresh
        </button>
      </div>

      <div style={{ display: "grid", gridTemplateColumns: "minmax(340px, 410px) minmax(0, 1fr)", gap: 20, alignItems: "start" }}>
        {/* Left Column — Clean Smoked Panels (Zero Double-Border Soup, Zero Overflow!) */}
        <div style={{ display: "flex", flexDirection: "column", gap: 14 }}>
          <div className="smoked-panel" style={{ padding: 18, display: "flex", flexDirection: "column", gap: 14 }}>
            <div style={{ display: "flex", alignItems: "center", justifyContent: "space-between" }}>
              <span style={{ display: "flex", alignItems: "center", gap: 9, fontWeight: 600, fontSize: 14 }}>
                <Laptop size={16} style={{ color: "rgba(255,255,255,0.8)" }} />
                {connect.deviceName}
              </span>
              <span className="lossless-micro" style={{ color: "var(--emerald)", borderColor: "rgba(48,209,88,0.28)" }}>
                LAN READY
              </span>
            </div>
            <div className="mono" style={{ display: "grid", gridTemplateColumns: "1fr 1fr", gap: 14 }}>
              <div>
                <div style={{ fontSize: 10, color: "var(--text-tertiary)", letterSpacing: "0.06em" }}>LOCAL ENDPOINT</div>
                <div style={{ marginTop: 3, fontSize: 12.5 }}>{connect.localIp}:{connect.lanPort}</div>
              </div>
              <div>
                <div style={{ fontSize: 10, color: "var(--text-tertiary)", letterSpacing: "0.06em" }}>PAIRING PIN</div>
                <div style={{ marginTop: 3, fontSize: 14, letterSpacing: "0.16em", color: "#ffffff", fontWeight: 700 }}>
                  {connect.pairingPin}
                </div>
              </div>
            </div>
          </div>

          <div className="smoked-panel" style={{ padding: 18, display: "flex", flexDirection: "column", gap: 12 }}>
            <div className="menu-label" style={{ padding: 0 }}>Devices</div>
            {connect.peers.length === 0 ? (
              <div style={{ fontSize: 12.5, color: "var(--text-tertiary)", lineHeight: 1.5 }}>
                No Android devices detected yet. Connect to the same Wi-Fi or paste your Cloud Relay code below.
              </div>
            ) : (
              connect.peers.map((peer) => {
                const isSel = peer.deviceId === selectedPeerId;
                return (
                  <button
                    key={peer.deviceId}
                    className={`nav-btn ${isSel ? "active" : ""}`}
                    style={{ height: 46, padding: "0 10px" }}
                    onClick={() => {
                      setSelectedPeerId(peer.deviceId);
                      if (!peer.paired && peer.host !== "cloud://relay") setPairHost(peer.host);
                    }}
                  >
                    <Smartphone size={16} style={{ color: peer.reachable ? "var(--emerald)" : "var(--text-tertiary)" }} />
                    <div style={{ minWidth: 0, flex: 1 }}>
                      <div className="truncate" style={{ fontWeight: 600, fontSize: 13 }}>{peer.deviceName}</div>
                      <div className="mono truncate" style={{ fontSize: 10, color: "var(--text-tertiary)" }}>
                        {peer.transport === "cloud" ? "Cloud Relay E2E" : `${peer.host}:${peer.port}`}
                      </div>
                    </div>
                    <span className="lossless-micro">
                      {peer.transport === "cloud" ? <Cloud size={10} /> : <Wifi size={10} />}
                      {peer.paired ? (peer.reachable ? "Online" : "Offline") : "Pair"}
                    </span>
                  </button>
                );
              })
            )}

            {/* Fixed Grid Row — Pair Button NEVER Overflows! */}
            <div style={{ borderTop: "1px solid var(--hairline)", paddingTop: 12, display: "flex", flexDirection: "column", gap: 8 }}>
              <div style={{ fontSize: 12, color: "var(--text-secondary)" }}>Manual LAN Pair</div>
              <div style={{ display: "grid", gridTemplateColumns: "minmax(0, 1.35fr) minmax(0, 0.85fr) auto", gap: 8 }}>
                <input
                  className="studio-input"
                  value={pairHost}
                  onChange={(e) => setPairHost(e.target.value)}
                  placeholder="192.168.1.24"
                />
                <input
                  className="studio-input"
                  value={pairPin}
                  onChange={(e) => setPairPin(e.target.value)}
                  placeholder="6-digit PIN"
                />
                <button className="btn-apple-glass" style={{ height: 34, padding: "0 14px" }} onClick={handleManualPair}>
                  Pair
                </button>
              </div>
              {pairMsg && <div style={{ fontSize: 11.8, color: "var(--text-secondary)" }}>{pairMsg}</div>}
            </div>
          </div>

          <div className="smoked-panel" style={{ padding: 18, display: "flex", flexDirection: "column", gap: 10 }}>
            <div style={{ display: "flex", alignItems: "center", justifyContent: "space-between" }}>
              <span style={{ display: "flex", alignItems: "center", gap: 8, fontWeight: 600, fontSize: 13.5 }}>
                <Cloud size={15} style={{ color: "rgba(255,255,255,0.8)" }} />
                Cloud Relay (AES-256-GCM)
              </span>
              <span className="lossless-micro" style={{ color: connect.cloudState === "CONNECTED" ? "var(--emerald)" : undefined }}>
                {connect.cloudState}
              </span>
            </div>

            <div style={{ display: "grid", gridTemplateColumns: "minmax(0, 1fr) auto", gap: 8 }}>
              <input
                className="studio-input"
                value={shareCodeInput}
                onChange={(e) => setShareCodeInput(e.target.value)}
                placeholder="Paste auralis-relay://v1?..."
              />
              <button className="btn-apple-glass" style={{ height: 34, padding: "0 13px" }} onClick={handleImportShareCode}>
                <Link2 size={13} /> Import
              </button>
            </div>

            <input
              className="studio-input"
              value={relayUrl}
              onChange={(e) => setRelayUrl(e.target.value)}
              placeholder="https://auralis-cloud-relay.xxx.workers.dev"
            />
            <input
              className="studio-input"
              type="password"
              value={relaySecret}
              onChange={(e) => setRelaySecret(e.target.value)}
              placeholder="Shared E2E Room Secret (8+ chars)"
            />

            <div style={{ display: "flex", alignItems: "center", justifyContent: "space-between", gap: 8, paddingTop: 4 }}>
              <div style={{ display: "flex", alignItems: "center", gap: 8 }}>
                <PrecisionToggle checked={relayEnabled} onChange={setRelayEnabled} />
                <span style={{ fontSize: 12.2, color: "var(--text-secondary)" }}>Enabled</span>
              </div>
              <div style={{ display: "flex", gap: 6 }}>
                <button className="btn-apple-glass" style={{ height: 30, padding: "0 11px", fontSize: 11.8 }} onClick={handleTestRelay}>
                  Test
                </button>
                <button className="btn-apple-glass" style={{ height: 30, padding: "0 11px", fontSize: 11.8 }} onClick={handleCopyShareCode}>
                  {copiedShare ? <Check size={12} /> : <Copy size={12} />} Code
                </button>
                <button className="btn-apple-primary" style={{ height: 30, padding: "0 14px", fontSize: 11.8 }} onClick={handleSaveCloud}>
                  Save
                </button>
              </div>
            </div>
            {(relayFeedback || connect.cloudError) && (
              <div style={{ fontSize: 11.8, color: "var(--text-secondary)" }}>
                {relayFeedback ?? connect.cloudError}
              </div>
            )}
          </div>
        </div>

        {/* Right Column: Live Remote Control Cockpit */}
        <div className="smoked-panel" style={{ padding: 24, minHeight: 440, display: "flex", flexDirection: "column", gap: 20 }}>
          {!selectedPeer || !selectedPeer.paired ? (
            <div style={{ margin: "auto", textAlign: "center", maxWidth: 340, color: "var(--text-secondary)" }}>
              <Smartphone size={32} style={{ opacity: 0.3, marginBottom: 12 }} />
              <div style={{ fontSize: 15, fontWeight: 620, color: "var(--text-primary)", marginBottom: 6 }}>
                Select a Paired Device
              </div>
              <div style={{ fontSize: 12.6, lineHeight: 1.55 }}>
                Control playback, seek, adjust volume, or browse and launch songs on your Android phone or tablet over Wi-Fi or 5G.
              </div>
            </div>
          ) : (
            <>
              <div style={{ display: "flex", alignItems: "center", justifyContent: "space-between" }}>
                <div>
                  <div style={{ fontFamily: "var(--font-display)", fontSize: 17, fontWeight: 680 }}>
                    {selectedPeer.deviceName}
                  </div>
                  <div className="mono" style={{ fontSize: 10.5, color: "var(--text-tertiary)", marginTop: 2 }}>
                    {selectedPeer.transport === "cloud"
                      ? "CLOUD RELAY E2E · 5G/WAN"
                      : `DIRECT LAN · ${selectedPeer.host}:${selectedPeer.port}`}
                  </div>
                </div>
                <SegmentedControl
                  layoutId="connect-remote-tab"
                  value={remoteTab}
                  onChange={setRemoteTab}
                  options={[
                    { value: "control", label: "Control" },
                    { value: "library", label: "Library" },
                  ]}
                  style={{ width: 180 }}
                />
              </div>

              {remoteTab === "control" ? (
                remoteStatus ? (
                  <div style={{ display: "flex", flexDirection: "column", gap: 20 }}>
                    <div style={{ display: "flex", gap: 16, alignItems: "center" }}>
                      <div
                        style={{
                          width: 88,
                          height: 88,
                          borderRadius: 12,
                          overflow: "hidden",
                          background: "rgba(255,255,255,0.06)",
                          flexShrink: 0,
                          boxShadow: "0 12px 32px rgba(0,0,0,0.4)",
                        }}
                      >
                        {remoteStatus.coverB64 && (
                          <img
                            src={`data:image/jpeg;base64,${remoteStatus.coverB64}`}
                            alt=""
                            style={{ width: "100%", height: "100%", objectFit: "cover" }}
                          />
                        )}
                      </div>
                      <div style={{ minWidth: 0, flex: 1 }}>
                        <div className="truncate" style={{ fontFamily: "var(--font-display)", fontSize: 19, fontWeight: 700 }}>
                          {remoteStatus.title || "Nothing Playing"}
                        </div>
                        <div className="truncate" style={{ fontSize: 13.5, color: "var(--text-secondary)", marginTop: 3 }}>
                          {remoteStatus.artist || "—"} {remoteStatus.album ? `· ${remoteStatus.album}` : ""}
                        </div>
                        {remoteStatus.format && (
                          <div style={{ marginTop: 8 }}>
                            <span className="lossless-micro">
                              {remoteStatus.format.toUpperCase()}
                              {remoteStatus.sampleRate > 0 ? ` · ${(remoteStatus.sampleRate / 1000).toFixed(1)}k` : ""}
                              {remoteStatus.bitDepth > 0 ? `/${remoteStatus.bitDepth}b` : ""}
                            </span>
                          </div>
                        )}
                      </div>
                    </div>

                    <div style={{ display: "flex", alignItems: "center", gap: 10 }}>
                      <span className="mono" style={{ fontSize: 10.5, color: "var(--text-secondary)", minWidth: 36 }}>
                        {formatTime(remoteStatus.positionMs)}
                      </span>
                      <PrecisionFader
                        min={0}
                        max={Math.max(1, remoteStatus.durationMs)}
                        step={500}
                        value={Math.min(remoteStatus.positionMs, remoteStatus.durationMs)}
                        onChange={(pos) => sendCmd({ action: "seek", positionMs: Math.round(pos) })}
                      />
                      <span className="mono" style={{ fontSize: 10.5, color: "var(--text-tertiary)", minWidth: 36 }}>
                        {formatTime(remoteStatus.durationMs)}
                      </span>
                    </div>

                    <div style={{ display: "flex", alignItems: "center", justifyContent: "center", gap: 18 }}>
                      <button
                        className={`icon-btn ${remoteStatus.shuffleMode ? "active" : ""}`}
                        onClick={() => sendCmd({ action: "toggle_shuffle" })}
                      >
                        <Shuffle size={16} />
                      </button>
                      <button className="icon-btn" onClick={() => sendCmd({ action: "prev" })}>
                        <SkipBack size={20} />
                      </button>
                      <button
                        className="transport-play"
                        style={{ width: 46, height: 46 }}
                        onClick={() => sendCmd({ action: "play_pause" })}
                      >
                        {remoteStatus.isPlaying ? <Pause size={20} /> : <Play size={20} style={{ marginLeft: 2 }} />}
                      </button>
                      <button className="icon-btn" onClick={() => sendCmd({ action: "next" })}>
                        <SkipForward size={20} />
                      </button>
                      <button
                        className={`icon-btn ${remoteStatus.repeatMode > 0 ? "active" : ""}`}
                        onClick={() => sendCmd({ action: "cycle_repeat" })}
                      >
                        <Repeat size={16} />
                      </button>
                    </div>

                    <div style={{ display: "flex", alignItems: "center", gap: 10 }}>
                      <Volume2 size={15} style={{ color: "var(--text-secondary)" }} />
                      <PrecisionFader
                        min={0}
                        max={100}
                        step={1}
                        value={remoteStatus.volumePct}
                        onChange={(v) => sendCmd({ action: "volume", volumePct: Math.round(v) })}
                      />
                      <span className="mono" style={{ fontSize: 11, minWidth: 36, textAlign: "right" }}>
                        {remoteStatus.volumePct}%
                      </span>
                    </div>
                  </div>
                ) : (
                  <div style={{ color: "var(--text-tertiary)", padding: 24, textAlign: "center" }}>
                    Connecting to {selectedPeer.deviceName}…
                  </div>
                )
              ) : (
                <div style={{ display: "flex", flexDirection: "column", gap: 10 }}>
                  <div style={{ position: "relative", display: "flex", alignItems: "center" }}>
                    <Search size={13} style={{ position: "absolute", left: 11, color: "var(--text-tertiary)" }} />
                    <input
                      className="studio-input"
                      value={remoteQuery}
                      onChange={(e) => setRemoteQuery(e.target.value)}
                      placeholder={`Search ${selectedPeer.deviceName}'s library…`}
                      style={{ width: "100%", paddingLeft: 32 }}
                    />
                  </div>
                  <div style={{ maxHeight: 330, overflowY: "auto", display: "flex", flexDirection: "column", gap: 2 }}>
                    {loadingRemote ? (
                      <div style={{ padding: 20, textAlign: "center", color: "var(--text-tertiary)" }}>Loading…</div>
                    ) : (
                      remoteLib.map((item, idx) => (
                        <button
                          key={`${item.fileName}-${idx}`}
                          className="nav-btn"
                          style={{ height: 46, padding: "0 10px" }}
                          onClick={() =>
                            sendCmd({
                              action: "play_library_track",
                              streamKey: item.streamKey,
                              fileName: item.fileName,
                              title: item.title,
                              artist: item.artist,
                            })
                          }
                        >
                          <div style={{ minWidth: 0, flex: 1 }}>
                            <div className="truncate" style={{ fontWeight: 550, fontSize: 12.8, color: "var(--text-primary)" }}>
                              {item.title}
                            </div>
                            <div className="truncate" style={{ fontSize: 11.2, color: "var(--text-secondary)" }}>
                              {item.artist} · {item.album}
                            </div>
                          </div>
                          <span className="mono" style={{ fontSize: 10.5, color: "var(--text-tertiary)" }}>
                            {formatTime(item.durationMs)}
                          </span>
                        </button>
                      ))
                    )}
                  </div>
                </div>
              )}
            </>
          )}
        </div>
      </div>
    </div>
  );
};
