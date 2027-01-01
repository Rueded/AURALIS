import React from "react";
import { motion } from "framer-motion";
import {
  Activity,
  ArrowRight,
  Cast,
  Check,
  Cloud,
  Laptop,
  Play,
  Smartphone,
  Speaker,
  Usb,
  Wifi,
} from "lucide-react";
import { formatSampleRate } from "../api";
import type { AudioOutputDevice, ConnectOverview, PlaybackSnapshot } from "../types";
import { Lang, t } from "../i18n";
import { PrecisionToggle } from "./HardwareControls";

interface OutputModalProps {
  playback: PlaybackSnapshot;
  devices: AudioOutputDevice[];
  connect: ConnectOverview | null;
  lang: Lang;
  onSelectDevice: (id: string | null) => void;
  onToggleExclusive: (exclusive: boolean) => void;
  onOpenSpek?: () => void;
  onOpenConnectPage: () => void;
  onClose: () => void;
}

/**
 * Exact Stitch v4 Screen 4 ("4. Audio Output & Connect (v4)"):
 * macOS Control Center-inspired Floating Smoked Liquid Glass Popover anchored
 * cleanly above the bottom-right dock Speaker button (transform-origin: bottom right).
 */
export const OutputModal: React.FC<OutputModalProps> = ({
  playback,
  devices,
  connect,
  lang,
  onSelectDevice,
  onToggleExclusive,
  onOpenSpek,
  onOpenConnectPage,
  onClose,
}) => {
  const sp = playback.signalPath;
  const srcRate =
    sp.sourceSampleRate >= 1000
      ? `${(sp.sourceSampleRate / 1000).toFixed(sp.sourceSampleRate % 1000 === 0 ? 0 : 1)}k`
      : "48k";
  const outRateLabel = `${formatSampleRate(sp.outputSampleRate || 48000)} / ${sp.outputBitDepth || 24}-bit`;

  return (
    <motion.div
      initial={{ opacity: 0 }}
      animate={{ opacity: 1 }}
      exit={{ opacity: 0 }}
      transition={{ duration: 0.14 }}
      onClick={onClose}
      style={{
        position: "fixed",
        inset: 0,
        zIndex: 70,
        background: "rgba(5, 5, 8, 0.18)",
      }}
    >
      <motion.section
        role="dialog"
        aria-label="Audio Output and AURALIS Connect"
        className="liquid-glass-popover"
        initial={{ opacity: 0, scale: 0.92, y: 14 }}
        animate={{ opacity: 1, scale: 1, y: 0 }}
        exit={{ opacity: 0, scale: 0.94, y: 10 }}
        transition={{ type: "spring", stiffness: 460, damping: 34 }}
        onClick={(e) => e.stopPropagation()}
        style={{
          position: "fixed",
          right: 16,
          bottom: 106,
          width: 404,
          maxHeight: "calc(100vh - 140px)",
          overflowY: "auto",
          borderRadius: 20,
          padding: 20,
          display: "flex",
          flexDirection: "column",
          gap: 14,
          transformOrigin: "bottom right",
        }}
      >
        {/* Audio Output Devices */}
        <div style={{ display: "flex", flexDirection: "column", gap: 8 }}>
          <div style={{ display: "flex", alignItems: "center", justifyContent: "space-between" }}>
            <span className="menu-label" style={{ padding: 0 }}>
              {t(lang, "audioOutput")}
            </span>
            <span className="mono" style={{ fontSize: 11, color: "var(--text-secondary)" }}>
              {outRateLabel}
            </span>
          </div>

          <div style={{ display: "flex", flexDirection: "column", gap: 3 }}>
            <button
              className={`menu-item ${playback.selectedDeviceId === null ? "selected" : ""}`}
              style={{ height: 44, padding: "0 10px" }}
              onClick={() => onSelectDevice(null)}
            >
              <span style={{ display: "flex", alignItems: "center", gap: 10, minWidth: 0 }}>
                <Laptop
                  size={16}
                  style={{
                    color: playback.selectedDeviceId === null ? "var(--rose)" : "var(--text-secondary)",
                    flexShrink: 0,
                  }}
                />
                <span style={{ display: "flex", flexDirection: "column", minWidth: 0 }}>
                  <span className="truncate" style={{ fontWeight: 600, fontSize: 13 }}>
                    {t(lang, "systemDefault")}
                  </span>
                  <span style={{ fontSize: 11, color: "var(--text-secondary)" }}>
                    {sp.outputMode}
                  </span>
                </span>
              </span>
              {playback.selectedDeviceId === null && (
                <Check size={15} style={{ color: "var(--rose)", flexShrink: 0 }} />
              )}
            </button>

            {devices.map((dev) => {
              const active = playback.selectedDeviceId === dev.id;
              const isUsb = /usb|dac|hugo|fiio|topping|smsl|chord|moondrop|ifi/i.test(dev.name);
              return (
                <button
                  key={dev.id}
                  className={`menu-item ${active ? "selected" : ""}`}
                  style={{ height: active ? 46 : 38, padding: "0 10px" }}
                  onClick={() => onSelectDevice(dev.id)}
                >
                  <span style={{ display: "flex", alignItems: "center", gap: 10, minWidth: 0 }}>
                    {isUsb ? (
                      <Usb size={16} style={{ color: active ? "var(--rose)" : "var(--text-secondary)", flexShrink: 0 }} />
                    ) : (
                      <Speaker size={15} style={{ color: active ? "var(--rose)" : "var(--text-secondary)", flexShrink: 0 }} />
                    )}
                    <span style={{ display: "flex", flexDirection: "column", minWidth: 0 }}>
                      <span className="truncate" style={{ fontWeight: active ? 600 : 500, fontSize: 13 }}>
                        {dev.name}
                      </span>
                      {active && (
                        <span style={{ fontSize: 11, color: "var(--text-secondary)" }}>
                          {dev.backend} · {playback.exclusiveMode ? "Exclusive Mode" : "Shared Mode"}
                        </span>
                      )}
                    </span>
                  </span>
                  {active && <Check size={15} style={{ color: "var(--rose)", flexShrink: 0 }} />}
                </button>
              );
            })}
          </div>
        </div>

        <div className="menu-sep" style={{ margin: 0 }} />

        {/* WASAPI Exclusive + Inline 3-Step Signal Path (Exact Stitch v4 Screen 4!) */}
        <div style={{ display: "flex", flexDirection: "column", gap: 10 }}>
          <div style={{ display: "flex", alignItems: "center", justifyContent: "space-between", gap: 12 }}>
            <div>
              <div style={{ fontWeight: 620, fontSize: 13.5 }}>{t(lang, "wasapiExclusive")}</div>
              <div style={{ fontSize: 11.5, color: "var(--text-secondary)", marginTop: 2 }}>
                Bit-Perfect hardware bypass
              </div>
            </div>
            <PrecisionToggle
              checked={playback.exclusiveMode}
              accentColor="var(--rose)"
              onChange={onToggleExclusive}
            />
          </div>

          <div
            style={{
              display: "flex",
              alignItems: "center",
              justifyContent: "space-between",
              gap: 6,
              padding: "6px 2px 0",
              color: "var(--text-secondary)",
              fontSize: 11.5,
            }}
          >
            <span style={{ display: "inline-flex", alignItems: "center", gap: 6, color: "#ffffff" }}>
              <span
                style={{
                  width: 7,
                  height: 7,
                  borderRadius: 999,
                  background: sp.isBitPerfect ? "var(--rose)" : "rgba(255,255,255,0.5)",
                  boxShadow: sp.isBitPerfect ? "0 0 8px var(--rose-glow)" : "none",
                }}
              />
              <span className="mono" style={{ fontSize: 11.2 }}>
                {sp.sourceFormat || "PCM"} {srcRate}/{sp.sourceBitDepth || 16}b
              </span>
            </span>
            <ArrowRight size={12} style={{ opacity: 0.55 }} />
            <span style={{ fontSize: 11.5, color: sp.isBitPerfect ? "#ffffff" : "var(--text-secondary)" }}>
              {sp.isBitPerfect ? "Bit-Perfect" : sp.dspStage || "64-bit DSP"}
            </span>
            <ArrowRight size={12} style={{ opacity: 0.55 }} />
            <span className="truncate" style={{ fontSize: 11.5, color: "#ffffff", maxWidth: 96 }}>
              {playback.exclusiveMode ? "DAC Direct" : "Audio Sink"}
            </span>
          </div>

          {playback.lastError && (
            <div
              style={{
                padding: "8px 10px",
                borderRadius: 9,
                background: "rgba(250, 45, 72, 0.14)",
                border: "1px solid rgba(250, 45, 72, 0.30)",
                fontSize: 11.5,
                color: "#ffd0d6",
              }}
            >
              {playback.lastError}
            </div>
          )}

          {playback.asioDrivers && playback.asioDrivers.length > 0 && (
            <div
              style={{
                display: "flex",
                alignItems: "center",
                justifyContent: "space-between",
                gap: 8,
                paddingTop: 2,
                fontSize: 11,
                color: "var(--text-secondary)",
              }}
            >
              <span>Detected ASIO</span>
              <span className="mono truncate" style={{ color: "#ffffff", maxWidth: 230 }}>
                {playback.asioDrivers.join(" · ")}
              </span>
            </div>
          )}

          {playback.currentTrack && onOpenSpek && (
            <button
              className="btn-apple-glass"
              style={{ height: 30, fontSize: 11.8, justifyContent: "center", marginTop: 2 }}
              onClick={() => {
                onClose();
                onOpenSpek();
              }}
            >
              <Activity size={13} />
              {lang === "zh" ? "Spek 频谱鉴真分析" : "Inspect Spek Spectrogram"}
            </button>
          )}
        </div>

        <div className="menu-sep" style={{ margin: 0 }} />

        {/* AURALIS Connect Paired Devices */}
        <div style={{ display: "flex", flexDirection: "column", gap: 8 }}>
          <div style={{ display: "flex", alignItems: "center", justifyContent: "space-between" }}>
            <span className="menu-label" style={{ padding: 0 }}>
              AURALIS Connect
            </span>
            <button
              className="btn-apple-glass"
              style={{ height: 24, padding: "0 10px", fontSize: 11 }}
              onClick={() => {
                onClose();
                onOpenConnectPage();
              }}
            >
              Manage
            </button>
          </div>

          {!connect || connect.peers.length === 0 ? (
            <div style={{ fontSize: 11.8, color: "var(--text-secondary)", padding: "2px 0" }}>
              LAN {connect?.localIp}:{connect?.lanPort} · PIN{" "}
              <span className="mono" style={{ color: "#ffffff", fontWeight: 600 }}>
                {connect?.pairingPin}
              </span>
            </div>
          ) : (
            <div style={{ display: "flex", flexDirection: "column", gap: 4 }}>
              {connect.peers.slice(0, 3).map((peer) => (
                <div
                  key={peer.deviceId}
                  style={{
                    display: "flex",
                    alignItems: "center",
                    justifyContent: "space-between",
                    padding: "6px 8px",
                    borderRadius: 10,
                    background: "rgba(255,255,255,0.04)",
                  }}
                >
                  <div style={{ display: "flex", alignItems: "center", gap: 10, minWidth: 0 }}>
                    <Smartphone
                      size={16}
                      style={{
                        color: peer.reachable ? "#ffffff" : "var(--text-tertiary)",
                        flexShrink: 0,
                      }}
                    />
                    <div style={{ minWidth: 0 }}>
                      <div className="truncate" style={{ fontSize: 12.8, fontWeight: 560 }}>
                        {peer.deviceName}
                      </div>
                      <div
                        style={{
                          fontSize: 11,
                          color: "var(--text-secondary)",
                          display: "flex",
                          alignItems: "center",
                          gap: 4,
                        }}
                      >
                        {peer.transport === "cloud" ? <Cloud size={10} /> : <Wifi size={10} />}
                        <span>
                          {peer.transport === "cloud"
                            ? "Cloud Relay · E2E Encrypted"
                            : peer.reachable
                            ? "LAN Direct · Ready"
                            : "Offline"}
                        </span>
                      </div>
                    </div>
                  </div>
                  <div style={{ display: "flex", alignItems: "center", gap: 2 }}>
                    <button
                      className="icon-btn"
                      style={{ width: 28, height: 28 }}
                      title={`Control ${peer.deviceName}`}
                      onClick={() => {
                        onClose();
                        onOpenConnectPage();
                      }}
                    >
                      <Play size={13} fill="currentColor" />
                    </button>
                    <button
                      className="icon-btn"
                      style={{ width: 28, height: 28 }}
                      title="Open Connect Cockpit"
                      onClick={() => {
                        onClose();
                        onOpenConnectPage();
                      }}
                    >
                      <Cast size={13} />
                    </button>
                  </div>
                </div>
              ))}
            </div>
          )}
        </div>
      </motion.section>
    </motion.div>
  );
};
