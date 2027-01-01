import React, { useEffect, useRef, useState } from "react";
import { AnimatePresence, motion } from "framer-motion";
import {
  Activity,
  ChevronDown,
  Disc3,
  Heart,
  Image as ImageIcon,
  Maximize2,
  Minimize2,
  MoreHorizontal,
  Pause,
  Play,
  Repeat,
  Repeat1,
  Shuffle,
  SkipBack,
  SkipForward,
  Sliders,
  Speaker,
  Volume2,
  Waves,
} from "lucide-react";
import { api, coverUrl, formatSpecPill, getAudioQualityTier } from "../api";
import type { AlbumPalette } from "../colorExtractor";
import { usePlaybackClock, useReactiveSensitivity } from "../playbackStore";
import type { LyricsResult, PlaybackSnapshot } from "../types";
import { FluidAuroraCanvas } from "./FluidAuroraCanvas";
import { PrecisionFader } from "./HardwareControls";
import { Seekbar } from "./Seekbar";

interface FullscreenStageProps {
  playback: PlaybackSnapshot;
  palette: AlbumPalette;
  lyrics: LyricsResult | null;
  seekbarStyle: "waveform" | "fft" | "minimal";
  visualMode: "cover" | "vinyl";
  trackDirection: number;
  onToggleVisualMode: () => void;
  onCycleSeekbarStyle: () => void;
  onClose: () => void;
  onTogglePlay: () => void;
  onNext: () => void;
  onPrev: () => void;
  onSeek: (ms: number) => void;
  onToggleShuffle: () => void;
  onCycleRepeat: () => void;
  onToggleFavorite: () => void;
  onOpenDsp: () => void;
  onOpenOutput: () => void;
  onOpenSpek: () => void;
  onPlaybackUpdated: (p: PlaybackSnapshot) => void;
  onVolumeChange: (v: number) => void;
}

/**
 * 1:1 Port of AURALIS Mobile CoverStyle.VINYL (PlayerUi.kt):
 * - 78% full-size circular HD artwork in center (never tiny!)
 * - Sleek smoked obsidian outer 22% lacquer ring (#141821 -> #0A0C12 -> #181D27 -> #080A0E)
 * - 6 ultra-fine 0.65px micro-grooves (0.80..0.96 radii) via crisp vector SVG (zero chunky stripes!)
 * - Fixed non-rotating 45° diagonal studio light sheen + delicate brushed titanium center collar
 */
const MobileFlagshipVinyl: React.FC<{ art: string | null; isPlaying: boolean }> = ({ art, isPlaying }) => {
  const GROOVE_RADII = [0.80, 0.832, 0.864, 0.896, 0.928, 0.960];
  return (
    <div
      style={{
        position: "relative",
        width: 376,
        height: 376,
        borderRadius: "50%",
        boxShadow: "0 34px 86px rgba(0, 0, 0, 0.66), 0 0 64px rgba(0, 0, 0, 0.35)",
        overflow: "hidden",
        flexShrink: 0,
      }}
    >
      {/* 1) Rotating Layer: Smoked Obsidian Lacquer + 6 Micro-Grooves + 78% Full Circular HD Artwork */}
      <div
        className={`vinyl-rotor ${isPlaying ? "" : "paused"}`}
        style={{
          position: "absolute",
          inset: 0,
          borderRadius: "50%",
          background:
            "radial-gradient(circle at center, #141821 0%, #0A0C12 76%, #181D27 94%, #080A0E 100%)",
          display: "flex",
          alignItems: "center",
          justifyContent: "center",
        }}
      >
        {/* Ultra-crisp 6 micro-grooves (exact mobile 0.65px stroke) */}
        <svg
          viewBox="0 0 376 376"
          style={{ position: "absolute", inset: 0, width: "100%", height: "100%", pointerEvents: "none" }}
        >
          {GROOVE_RADII.map((k) => (
            <circle
              key={k}
              cx="188"
              cy="188"
              r={188 * k}
              fill="none"
              stroke="rgba(255,255,255,0.085)"
              strokeWidth="0.7"
            />
          ))}
        </svg>

        {/* 78% Centered Circular HD Cover Art */}
        <div
          style={{
            position: "relative",
            width: "78%",
            height: "78%",
            borderRadius: "50%",
            overflow: "hidden",
            border: "1px solid rgba(255,255,255,0.22)",
            boxShadow: "0 0 24px rgba(0,0,0,0.45)",
            background: "#121318",
          }}
        >
          {art ? (
            <img
              src={art}
              alt=""
              style={{ width: "100%", height: "100%", objectFit: "cover", display: "block" }}
            />
          ) : (
            <div style={{ width: "100%", height: "100%", display: "flex", alignItems: "center", justifyContent: "center" }}>
              <Disc3 size={64} style={{ opacity: 0.2 }} />
            </div>
          )}
        </div>
      </div>

      {/* 2) Fixed Studio Optical Layer (Does NOT spin!): 45° Diagonal Studio Reflection + Rim + Titanium Collar */}
      <div
        style={{
          position: "absolute",
          inset: 0,
          borderRadius: "50%",
          pointerEvents: "none",
          transform: "rotate(-42deg)",
          background:
            "conic-gradient(from 0deg, transparent 0deg, rgba(255,255,255,0.16) 54deg, transparent 118deg, rgba(255,255,255,0.11) 232deg, transparent 310deg, transparent 360deg)",
        }}
      />

      {/* Specular Outer Rim + Brushed Titanium Center Micro-Collar (preserves artwork cleanly!) */}
      <svg
        viewBox="0 0 376 376"
        style={{ position: "absolute", inset: 0, width: "100%", height: "100%", pointerEvents: "none" }}
      >
        <defs>
          <linearGradient id="vinylRimGrad" x1="0%" y1="0%" x2="100%" y2="100%">
            <stop offset="0%" stopColor="rgba(255,255,255,0.36)" />
            <stop offset="100%" stopColor="rgba(255,255,255,0.06)" />
          </linearGradient>
          <linearGradient id="titaniumCollarGrad" x1="0%" y1="0%" x2="100%" y2="100%">
            <stop offset="0%" stopColor="rgba(255,255,255,0.68)" />
            <stop offset="50%" stopColor="rgba(176,188,203,0.30)" />
            <stop offset="100%" stopColor="rgba(255,255,255,0.52)" />
          </linearGradient>
        </defs>
        <circle cx="188" cy="188" r="187.2" fill="none" stroke="url(#vinylRimGrad)" strokeWidth="1.2" />
        {/* Delicate brushed titanium micro-collar (r*0.075 & r*0.032) */}
        <circle cx="188" cy="188" r={188 * 0.075} fill="rgba(10,12,18,0.22)" stroke="url(#titaniumCollarGrad)" strokeWidth="1.25" />
        <circle cx="188" cy="188" r={188 * 0.032} fill="none" stroke="rgba(255,255,255,0.32)" strokeWidth="0.85" />
      </svg>
    </div>
  );
};

export const FullscreenStage: React.FC<FullscreenStageProps> = ({
  playback,
  palette,
  lyrics,
  seekbarStyle,
  visualMode,
  trackDirection,
  onToggleVisualMode,
  onCycleSeekbarStyle,
  onClose,
  onTogglePlay,
  onNext,
  onPrev,
  onSeek,
  onToggleShuffle,
  onCycleRepeat,
  onToggleFavorite,
  onOpenDsp,
  onOpenOutput,
  onOpenSpek,
  onPlaybackUpdated,
  onVolumeChange,
}) => {
  const track = playback.currentTrack;
  const art = coverUrl(track?.coverPath);
  const clock = usePlaybackClock();
  const [reactiveSens, setReactiveSens] = useReactiveSensitivity();
  const activeLineRef = useRef<HTMLDivElement>(null);
  const [moreOpen, setMoreOpen] = useState(false);
  const [osFullscreen, setOsFullscreen] = useState(false);

  useEffect(() => {
    api.windowIsFullscreen().then(setOsFullscreen).catch(() => {});
    const onKey = (e: KeyboardEvent) => {
      if (e.key === "F11") {
        e.preventDefault();
        api.windowToggleFullscreen().then(setOsFullscreen).catch(() => {});
      }
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, []);

  const handleToggleOsFullscreen = () => {
    api.windowToggleFullscreen().then(setOsFullscreen).catch(() => {});
  };

  const handleCloseStage = () => {
    if (osFullscreen) {
      api.windowSetFullscreen(false).catch(() => {});
    }
    onClose();
  };

  const activeLyricIdx = (() => {
    if (!lyrics || !lyrics.synced || lyrics.lines.length === 0) return -1;
    let idx = -1;
    for (let i = 0; i < lyrics.lines.length; i++) {
      if (lyrics.lines[i].timeMs <= clock.positionMs + 180) idx = i;
      else break;
    }
    return idx;
  })();

  useEffect(() => {
    activeLineRef.current?.scrollIntoView({ behavior: "smooth", block: "center" });
  }, [activeLyricIdx]);

  if (!track) return null;

  const tier = getAudioQualityTier(track);
  const hasLyrics = Boolean(lyrics && lyrics.lines.length > 0);

  return (
    <motion.div
      initial={{ opacity: 0, y: 36, scale: 0.97 }}
      animate={{ opacity: 1, y: 0, scale: 1 }}
      exit={{ opacity: 0, y: 40, scale: 0.965 }}
      transition={{ duration: 0.34, ease: [0.22, 1, 0.36, 1] }}
      onClick={() => moreOpen && setMoreOpen(false)}
      style={{
        position: "fixed",
        inset: 0,
        zIndex: 55,
        background: "#0b0b0e",
        display: "flex",
        flexDirection: "column",
        overflow: "hidden",
      }}
    >
      {/* True GPU WebGL Fluid Aurora Backdrop (1:1 Mobile AGSL_FLUID_AURORA_SRC!) */}
      <FluidAuroraCanvas palette={palette} isPlaying={playback.isPlaying} dim={0.08} />

      {/* Ultra-Minimal Chrome */}
      <header
        data-tauri-drag-region
        style={{
          position: "relative",
          zIndex: 10,
          padding: "24px 36px 8px",
          display: "flex",
          alignItems: "center",
          justifyContent: "space-between",
        }}
      >
        <motion.button
          whileHover={{ scale: 1.06 }}
          whileTap={{ scale: 0.92 }}
          className="icon-btn liquid-glass-orb"
          style={{ width: 40, height: 40, color: "#ffffff" }}
          onClick={handleCloseStage}
          title="Back to Library (Esc)"
        >
          <ChevronDown size={20} />
        </motion.button>

        <div style={{ display: "flex", alignItems: "center", gap: 10 }}>
          <motion.button
            whileHover={{ scale: 1.06 }}
            whileTap={{ scale: 0.92 }}
            className="icon-btn liquid-glass-orb"
            style={{ width: 40, height: 40, color: "#ffffff" }}
            onClick={handleToggleOsFullscreen}
            title={osFullscreen ? "Exit Immersive Fullscreen (F11)" : "Immersive Fullscreen (F11)"}
          >
            {osFullscreen ? <Minimize2 size={17} /> : <Maximize2 size={17} />}
          </motion.button>

          <div style={{ position: "relative" }}>
            <motion.button
              whileHover={{ scale: 1.06 }}
              whileTap={{ scale: 0.92 }}
              className="icon-btn liquid-glass-orb"
              style={{ width: 40, height: 40, color: "#ffffff" }}
              onClick={(e) => {
                e.stopPropagation();
                setMoreOpen((v) => !v);
              }}
              title="Stage & Audio Options"
            >
              <MoreHorizontal size={20} />
            </motion.button>

          <AnimatePresence>
            {moreOpen && (
              <motion.div
                initial={{ opacity: 0, scale: 0.92, y: -8 }}
                animate={{ opacity: 1, scale: 1, y: 0 }}
                exit={{ opacity: 0, scale: 0.94, y: -6 }}
                transition={{ type: "spring", stiffness: 460, damping: 32 }}
                className="popover-menu liquid-glass-popover"
                style={{ right: 0, top: 48, minWidth: 244, transformOrigin: "top right" }}
                onClick={(e) => e.stopPropagation()}
              >
                <div className="menu-label">Presentation</div>
                <button
                  className="menu-item"
                  onClick={() => {
                    onToggleVisualMode();
                    setMoreOpen(false);
                  }}
                >
                  <span style={{ display: "flex", alignItems: "center", gap: 9 }}>
                    {visualMode === "vinyl" ? <ImageIcon size={14} /> : <Disc3 size={14} />}
                    {visualMode === "vinyl" ? "Switch to Cover Art" : "Switch to Vinyl Turntable"}
                  </span>
                </button>
                <button className="menu-item" onClick={onCycleSeekbarStyle}>
                  <span style={{ display: "flex", alignItems: "center", gap: 9 }}>
                    <Waves size={14} />
                    Seekbar Style
                  </span>
                  <span className="mono" style={{ fontSize: 10.5, color: "var(--text-secondary)" }}>
                    {seekbarStyle.toUpperCase()}
                  </span>
                </button>

                {/* Mobile-identical Reactive Sensitivity Slider (0.5x – 3.0x, default 1.5x) */}
                <div style={{ padding: "8px 10px 6px", display: "flex", flexDirection: "column", gap: 6 }}>
                  <div style={{ display: "flex", alignItems: "center", justifyContent: "space-between", fontSize: 11.8 }}>
                    <span style={{ color: "var(--text-secondary)" }}>Reactive Sensitivity</span>
                    <span className="mono" style={{ fontSize: 11, color: "#ffffff", fontWeight: 600 }}>
                      {reactiveSens.toFixed(1)}x
                    </span>
                  </div>
                  <PrecisionFader
                    min={0.5}
                    max={3.0}
                    step={0.1}
                    value={reactiveSens}
                    onChange={setReactiveSens}
                  />
                </div>

                <div className="menu-sep" />
                <div className="menu-label">Audiophile Engine</div>
                <button
                  className="menu-item"
                  onClick={() => {
                    setMoreOpen(false);
                    onOpenOutput();
                  }}
                >
                  <span style={{ display: "flex", alignItems: "center", gap: 9 }}>
                    <Speaker size={14} />
                    Audio Output & Signal Path
                  </span>
                </button>
                <button
                  className="menu-item"
                  onClick={() => {
                    setMoreOpen(false);
                    onOpenSpek();
                  }}
                >
                  <span style={{ display: "flex", alignItems: "center", gap: 9 }}>
                    <Activity size={14} />
                    Spek Spectrogram Analysis
                  </span>
                </button>
                <button
                  className="menu-item"
                  onClick={() => {
                    const cur = playback.engineSettings;
                    if (!cur) return;
                    api
                      .updateAudioEngineSettings({ ...cur, tuning432hz: !cur.tuning432hz })
                      .then(onPlaybackUpdated);
                  }}
                >
                  <span style={{ display: "flex", alignItems: "center", gap: 9 }}>
                    <Waves size={14} />
                    432 Hz Concert Tuning
                  </span>
                  <span
                    className="mono"
                    style={{
                      fontSize: 10.5,
                      color: playback.engineSettings?.tuning432hz ? "var(--rose)" : "var(--text-secondary)",
                    }}
                  >
                    {playback.engineSettings?.tuning432hz ? "ON" : "OFF"}
                  </span>
                </button>
                <button
                  className="menu-item"
                  onClick={() => {
                    const a = playback.abLoopAMs ?? null;
                    const b = playback.abLoopBMs ?? null;
                    if (a === null) {
                      api.setAbLoop(clock.positionMs, null).then(onPlaybackUpdated);
                    } else if (b === null) {
                      api.setAbLoop(a, clock.positionMs).then(onPlaybackUpdated);
                    } else {
                      api.setAbLoop(null, null).then(onPlaybackUpdated);
                    }
                  }}
                >
                  <span style={{ display: "flex", alignItems: "center", gap: 9 }}>
                    <Repeat size={14} />
                    A-B Loop
                  </span>
                  <span
                    className="mono"
                    style={{
                      fontSize: 10.5,
                      color:
                        playback.abLoopAMs != null ? "var(--rose)" : "var(--text-secondary)",
                    }}
                  >
                    {playback.abLoopAMs == null
                      ? "Set A"
                      : playback.abLoopBMs == null
                      ? "Set B"
                      : "Clear"}
                  </span>
                </button>
                <button
                  className="menu-item"
                  onClick={() => {
                    setMoreOpen(false);
                    handleCloseStage();
                    onOpenDsp();
                  }}
                >
                  <span style={{ display: "flex", alignItems: "center", gap: 9 }}>
                    <Sliders size={14} />
                    Open Pro DSP Studio
                  </span>
                </button>
              </motion.div>
            )}
          </AnimatePresence>
          </div>
        </div>
      </header>

      {/* Main 2-Column Immersive Stage */}
      <div
        style={{
          position: "relative",
          zIndex: 2,
          flex: 1,
          minHeight: 0,
          display: "grid",
          gridTemplateColumns: hasLyrics ? "minmax(380px, 0.94fr) minmax(420px, 1.15fr)" : "1fr",
          gap: 64,
          padding: "4px 68px 40px",
          alignItems: "center",
          maxWidth: 1460,
          width: "100%",
          margin: "0 auto",
        }}
      >
        {/* Left: Museum-Grade Artwork or Mobile Flagship Smoked Lacquer Vinyl */}
        <div
          style={{
            display: "flex",
            flexDirection: "column",
            width: "100%",
            maxWidth: 420,
            margin: "0 auto",
            gap: 20,
          }}
        >
          <div className="vinyl-stage" style={{ margin: "0 auto" }}>
            <AnimatePresence mode="wait" custom={trackDirection}>
              {visualMode === "vinyl" ? (
                <motion.div
                  key={`vinyl-${track.id}`}
                  initial={{ opacity: 0, x: trackDirection * 44, scale: 0.9 }}
                  animate={{ opacity: 1, x: 0, scale: 1 }}
                  exit={{ opacity: 0, x: -trackDirection * 44, scale: 0.9 }}
                  transition={{ type: "spring", stiffness: 290, damping: 28 }}
                >
                  <MobileFlagshipVinyl art={art} isPlaying={playback.isPlaying} />
                </motion.div>
              ) : (
                <motion.div
                  key={`cover-${track.id}`}
                  initial={{ opacity: 0, x: trackDirection * 44, scale: 0.91 }}
                  animate={{ opacity: 1, x: 0, scale: playback.isPlaying ? 1 : 0.94 }}
                  exit={{ opacity: 0, x: -trackDirection * 44, scale: 0.91 }}
                  transition={{ type: "spring", stiffness: 280, damping: 27 }}
                  style={{
                    width: 380,
                    height: 380,
                    borderRadius: 20,
                    overflow: "hidden",
                    background: "rgba(255,255,255,0.06)",
                    boxShadow: "0 38px 100px rgba(0, 0, 0, 0.60)",
                    border: "1px solid rgba(255,255,255,0.16)",
                  }}
                >
                  {art && <img src={art} alt="" style={{ width: "100%", height: "100%", objectFit: "cover" }} />}
                </motion.div>
              )}
            </AnimatePresence>
          </div>

          {/* Left-Aligned Title & Artist + Right Heart */}
          <AnimatePresence mode="wait">
            <motion.div
              key={`meta-${track.id}`}
              initial={{ opacity: 0, x: trackDirection * 14 }}
              animate={{ opacity: 1, x: 0 }}
              exit={{ opacity: 0, x: -trackDirection * 12 }}
              transition={{ duration: 0.22, ease: [0.22, 1, 0.36, 1] }}
              style={{ display: "flex", alignItems: "center", justifyContent: "space-between", gap: 12 }}
            >
              <div style={{ minWidth: 0, flex: 1 }}>
                <div style={{ display: "flex", alignItems: "center", gap: 8, minWidth: 0 }}>
                  <h1
                    className="truncate"
                    style={{
                      fontFamily: "var(--font-display)",
                      fontSize: 28,
                      fontWeight: 700,
                      letterSpacing: "-0.025em",
                      lineHeight: 1.18,
                    }}
                  >
                    {track.title}
                  </h1>
                  <span
                    className="lossless-micro"
                    style={{
                      color: tier.color,
                      borderColor: `${tier.color}66`,
                      background: "rgba(11, 11, 14, 0.44)",
                    }}
                  >
                    {tier.label}
                  </span>
                </div>
                <div className="truncate" style={{ fontSize: 15, color: "var(--text-secondary)", marginTop: 3 }}>
                  {track.artist} — {track.album}
                </div>
              </div>

              <motion.button
                whileTap={{ scale: 0.84 }}
                className="icon-btn"
                style={{ width: 38, height: 38, flexShrink: 0 }}
                onClick={onToggleFavorite}
              >
                <Heart
                  size={20}
                  fill={track.isFavorite ? "var(--rose)" : "none"}
                  color={track.isFavorite ? "var(--rose)" : "rgba(255,255,255,0.68)"}
                />
              </motion.button>
            </motion.div>
          </AnimatePresence>

          {/* Hairline Waveform / Mobile RhythmBar FFT with Stacked Timestamps */}
          <Seekbar
            positionMs={clock.positionMs}
            durationMs={clock.durationMs}
            styleMode={seekbarStyle}
            waveformPeaks={clock.waveformPeaks}
            accentColor={palette.accentHex}
            onSeek={onSeek}
            tall
            stackedTime
          />

          {/* Single Clean Transport Row */}
          <div style={{ display: "flex", alignItems: "center", justifyContent: "space-between", gap: 8, marginTop: -2 }}>
            <div style={{ display: "flex", alignItems: "center", gap: 4 }}>
              <motion.button
                whileTap={{ scale: 0.88 }}
                className={`icon-btn ${playback.shuffle ? "active" : ""}`}
                onClick={onToggleShuffle}
                title="Shuffle"
              >
                <Shuffle size={15} />
              </motion.button>
              <motion.button
                whileTap={{ scale: 0.88 }}
                className={`icon-btn ${playback.repeatMode > 0 ? "active" : ""}`}
                onClick={onCycleRepeat}
                title="Repeat"
              >
                {playback.repeatMode === 2 ? <Repeat1 size={15} /> : <Repeat size={15} />}
              </motion.button>
            </div>

            <div style={{ display: "flex", alignItems: "center", gap: 14 }}>
              <motion.button whileTap={{ scale: 0.88 }} className="icon-btn" style={{ width: 42, height: 42 }} onClick={onPrev}>
                <SkipBack size={21} />
              </motion.button>
              <motion.button
                whileHover={{ scale: 1.07 }}
                whileTap={{ scale: 0.91 }}
                className={`transport-play ${playback.isPlaying ? "is-playing" : ""}`}
                style={{ width: 58, height: 58 }}
                onClick={onTogglePlay}
              >
                {playback.isPlaying ? <Pause size={24} /> : <Play size={24} style={{ marginLeft: 3 }} />}
              </motion.button>
              <motion.button whileTap={{ scale: 0.88 }} className="icon-btn" style={{ width: 42, height: 42 }} onClick={onNext}>
                <SkipForward size={21} />
              </motion.button>
            </div>

            <div style={{ display: "flex", alignItems: "center", gap: 8, width: 108 }}>
              <Volume2 size={14} style={{ color: "var(--text-secondary)", flexShrink: 0 }} />
              <PrecisionFader
                min={0}
                max={1}
                step={0.01}
                value={playback.muted ? 0 : playback.volume}
                onChange={onVolumeChange}
              />
            </div>
          </div>

          {!hasLyrics && (
            <div style={{ display: "flex", justifyContent: "center", marginTop: 4 }}>
              <button
                className="btn-apple-glass"
                style={{ height: 30, fontSize: 11.5 }}
                onClick={onOpenOutput}
              >
                <Activity size={13} style={{ color: playback.exclusiveMode ? "var(--emerald)" : "var(--rose)" }} />
                <span>{formatSpecPill(track)}</span>
              </button>
            </div>
          )}
        </div>

        {/* Right: Cinema Depth-of-Field Lyrics */}
        {hasLyrics && lyrics && (
          <div
            className="hide-scrollbar"
            style={{
              height: "74vh",
              overflowY: "auto",
              padding: "130px 16px 240px",
              maskImage: "linear-gradient(to bottom, transparent 0%, black 16%, black 80%, transparent 100%)",
              WebkitMaskImage: "linear-gradient(to bottom, transparent 0%, black 16%, black 80%, transparent 100%)",
            }}
          >
            <div style={{ display: "flex", flexDirection: "column", gap: 18 }}>
              {lyrics.lines.map((line, i) => {
                const isCredit =
                  i < 6 &&
                  /^\s*(作词|作曲|编曲|制作|演唱|歌手|词|曲|混音|母带|录音|监制|Lyrics?|Compos|Arrang|Produc)/i.test(
                    line.text
                  );
                const isActive = lyrics.synced && i === activeLyricIdx;
                const dist = lyrics.synced && activeLyricIdx >= 0 ? Math.abs(i - activeLyricIdx) : 0;
                const opacity = !lyrics.synced
                  ? 0.84
                  : isActive
                  ? 1
                  : isCredit && activeLyricIdx <= 5
                  ? 0.68
                  : dist === 1
                  ? 0.56
                  : dist === 2
                  ? 0.34
                  : 0.20;
                const blurPx = !lyrics.synced || isActive || (isCredit && activeLyricIdx <= 5) ? 0 : dist === 1 ? 0.6 : dist === 2 ? 1.6 : 2.6;
                return (
                  <div
                    key={`${line.timeMs}-${i}`}
                    ref={isActive ? activeLineRef : null}
                    className={`lyric-line ${isActive ? "active" : ""}`}
                    onClick={() => lyrics.synced && onSeek(line.timeMs)}
                    style={{
                      opacity,
                      filter: blurPx > 0 ? `blur(${blurPx}px)` : "none",
                      paddingBlock: isCredit ? 4 : undefined,
                    }}
                  >
                    <div
                      style={{
                        fontFamily: isCredit ? "var(--font-sans)" : "var(--font-display)",
                        fontSize: isCredit ? 15.5 : isActive ? 34 : 25,
                        fontWeight: isCredit ? 500 : isActive ? 700 : 600,
                        lineHeight: isCredit ? 1.45 : 1.24,
                        letterSpacing: isCredit ? "0.01em" : "-0.025em",
                      }}
                    >
                      {line.text}
                    </div>
                    {line.translation && (
                      <div
                        style={{
                          fontSize: isActive ? 17 : 14,
                          color: isActive ? "rgba(255,255,255,0.86)" : "var(--text-secondary)",
                          marginTop: 5,
                        }}
                      >
                        {line.translation}
                      </div>
                    )}
                  </div>
                );
              })}
            </div>
          </div>
        )}
      </div>
    </motion.div>
  );
};
