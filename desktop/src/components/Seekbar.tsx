import React, { useEffect, useMemo, useRef, useState } from "react";
import { AnimatePresence, motion } from "framer-motion";
import { formatTime } from "../api";
import { telemetryStore } from "../playbackStore";
import type { SpectrumFrame } from "../types";

interface SeekbarProps {
  positionMs: number;
  durationMs: number;
  styleMode: "waveform" | "fft" | "minimal";
  waveformPeaks: number[];
  spectrum?: SpectrumFrame | null;
  accentColor?: string;
  onSeek: (ms: number) => void;
  tall?: boolean;
  stackedTime?: boolean;
}

const RHYTHM_GRAY_SHIFT_BARS = 5;

function mixWithWhite(hex: string, weightColor = 0.34): [number, number, number] {
  const clean = hex.replace("#", "").trim();
  if (clean.length !== 6) return [255, 224, 230];
  const n = parseInt(clean, 16);
  const r = (n >> 16) & 255;
  const g = (n >> 8) & 255;
  const b = n & 255;
  return [
    Math.round(255 * (1 - weightColor) + r * weightColor),
    Math.round(255 * (1 - weightColor) + g * weightColor),
    Math.round(255 * (1 - weightColor) + b * weightColor),
  ];
}

/**
 * 1:1 High-DPI 60fps Canvas Port of AURALIS Mobile RhythmProgressBar (RhythmBar.kt):
 * - Dense ultra-fine 1.6px vertical spectrum bars flush with a 2px bottom progress track
 * - Mobile pow(1.7) curve + 3-point neighbor mountain-ridge smoothing
 * - Dual-layer offset silhouette: back grey peak-hold bars shifted right by 5 bars,
 *   front luminous live bars (98% alpha played / 58% alpha unplayed) + crisp progress dot
 * - Driven directly via requestAnimationFrame from telemetryStore (ZERO React re-renders!)
 */
const MobileRhythmCanvas: React.FC<{
  frac: number;
  hoverFrac: number | null;
  isDragging: boolean;
  accentColor: string;
  tall: boolean;
}> = ({ frac, hoverFrac, isDragging, accentColor, tall }) => {
  const canvasRef = useRef<HTMLCanvasElement>(null);
  const propsRef = useRef({ frac, hoverFrac, isDragging, accentColor, tall });
  propsRef.current = { frac, hoverFrac, isDragging, accentColor, tall };

  useEffect(() => {
    const canvas = canvasRef.current;
    if (!canvas) return;
    const ctx = canvas.getContext("2d");
    if (!ctx) return;

    let cssW = canvas.clientWidth || 320;
    let cssH = canvas.clientHeight || (tall ? 44 : 26);
    let dpr = Math.min(2, window.devicePixelRatio || 1);

    const sync = () => {
      const rect = canvas.getBoundingClientRect();
      cssW = Math.max(80, Math.floor(rect.width));
      cssH = Math.max(20, Math.floor(rect.height));
      dpr = Math.min(2, window.devicePixelRatio || 1);
      canvas.width = Math.floor(cssW * dpr);
      canvas.height = Math.floor(cssH * dpr);
    };

    const ro = new ResizeObserver(sync);
    ro.observe(canvas);
    sync();

    let live: Float32Array = new Float32Array(120);
    let peak: Float32Array = new Float32Array(120);
    let raw: Float32Array = new Float32Array(120);
    let rafId = 0;

    const render = () => {
      rafId = requestAnimationFrame(render);
      if (document.hidden) return;

      const {
        frac: curFrac,
        hoverFrac: hovFrac,
        isDragging: dragging,
        accentColor: accent,
      } = propsRef.current;

      const barCount = Math.max(44, Math.min(144, Math.floor(cssW / 3.0)));
      if (live.length !== barCount) {
        live = new Float32Array(barCount);
        peak = new Float32Array(barCount);
        raw = new Float32Array(barCount);
      }

      const spec = telemetryStore.spectrum;
      const src = spec?.postBins;
      const active = Boolean(spec?.isPlaying && src && src.length > 0);

      if (active && src) {
        const srcLen = src.length;
        // Exact Mobile RhythmBar.kt sensitivity gain: (reactive_sensitivity / 1.5f).coerceIn(0.3f, 2.2f)
        const sensGain = Math.max(0.3, Math.min(2.2, telemetryStore.sensitivity / 1.5));
        for (let i = 0; i < barCount; i++) {
          const pos = (i / (barCount - 1)) * (srcLen - 1);
          const lo = Math.floor(pos);
          const hi = Math.min(srcLen - 1, lo + 1);
          const t = pos - lo;
          const v = src[lo] * (1 - t) + src[hi] * t;
          raw[i] = Math.max(0, Math.min(1, Math.pow(Math.max(0, v), 1.8) * 0.86 * sensGain));
        }
        for (let i = 0; i < barCount; i++) {
          // 3-point neighbor ridge smoothing
          const l = raw[Math.max(0, i - 1)];
          const r = raw[Math.min(barCount - 1, i + 1)];
          const t = l * 0.25 + raw[i] * 0.5 + r * 0.25;
          live[i] += (t > live[i] ? 0.45 : 0.13) * (t - live[i]);
          peak[i] = Math.max(live[i], peak[i] - 0.0085);
        }
      } else {
        for (let i = 0; i < barCount; i++) {
          live[i] *= 0.88;
          peak[i] *= 0.93;
          if (live[i] < 0.004) live[i] = 0;
          if (peak[i] < 0.004) peak[i] = 0;
        }
      }

      ctx.save();
      ctx.scale(dpr, dpr);
      ctx.clearRect(0, 0, cssW, cssH);

      const trackY = cssH - 6;
      const baseline = trackY - 1;
      const maxH = Math.max(10, baseline - 2);
      const slot = cssW / barCount;
      const strokeW = Math.max(1.3, Math.min(1.8, slot - 1.1));
      const playedX = curFrac * cssW;
      const [fr, fg, fb] = mixWithWhite(accent, 0.30);

      // 1) Back peak-hold silhouette shifted right by 5 bars (exact mobile RHYTHM_GRAY_SHIFT_BARS!)
      const shift = Math.min(RHYTHM_GRAY_SHIFT_BARS, barCount - 1);
      ctx.fillStyle = "rgba(255, 255, 255, 0.20)";
      for (let i = shift; i < barCount; i++) {
        const x = slot * i + (slot - strokeW) * 0.5;
        const h = 1.2 + (maxH - 1.2) * peak[i - shift];
        ctx.fillRect(x, baseline - h, strokeW, h);
      }

      // 2) Front live bars (played left = 98% bright, unplayed right = 56%)
      for (let i = 0; i < barCount; i++) {
        const cx = slot * i + slot * 0.5;
        const x = cx - strokeW * 0.5;
        const h = 1.2 + (maxH - 1.2) * live[i];
        const isPlayed = cx <= playedX;
        const isPrev = hovFrac !== null && cx <= hovFrac * cssW && !isPlayed;
        ctx.fillStyle = isPlayed
          ? `rgba(${fr},${fg},${fb},0.98)`
          : isPrev
          ? `rgba(${fr},${fg},${fb},0.74)`
          : `rgba(${fr},${fg},${fb},0.46)`;
        ctx.fillRect(x, baseline - h, strokeW, h);
      }

      // 3) Seamless 2px bottom progress rail
      const railH = dragging || hovFrac !== null ? 2.6 : 2.0;
      ctx.fillStyle = "rgba(255, 255, 255, 0.20)";
      ctx.beginPath();
      ctx.roundRect(0, trackY - railH * 0.5, cssW, railH, railH * 0.5);
      ctx.fill();

      ctx.fillStyle = `rgba(${fr},${fg},${fb},0.98)`;
      ctx.beginPath();
      ctx.roundRect(0, trackY - railH * 0.5, Math.max(2, playedX), railH, railH * 0.5);
      ctx.fill();

      // 4) Progress knob resting on the rail
      const knobR = dragging ? 5.5 : hovFrac !== null ? 4.4 : 3.2;
      ctx.beginPath();
      ctx.arc(Math.max(knobR, Math.min(cssW - knobR, playedX)), trackY, knobR, 0, Math.PI * 2);
      ctx.fillStyle = "#ffffff";
      ctx.shadowColor = "rgba(0,0,0,0.55)";
      ctx.shadowBlur = 6;
      ctx.fill();

      ctx.restore();
    };

    rafId = requestAnimationFrame(render);
    return () => {
      cancelAnimationFrame(rafId);
      ro.disconnect();
    };
  }, []);

  return (
    <canvas
      ref={canvasRef}
      style={{ width: "100%", height: "100%", display: "block" }}
    />
  );
};

/**
 * Acoustic Seekbar supporting 3 modes:
 * - waveform: Exact Stitch v4 #FA2D48 1.7px hairline acoustic waveform
 * - fft: 1:1 Mobile RhythmBar.kt dual-layer shifted peak-hold mountain-ridge live FFT (60fps canvas)
 * - minimal: Ultra-clean thin line + glowing knob
 */
export const Seekbar: React.FC<SeekbarProps> = ({
  positionMs,
  durationMs,
  styleMode,
  waveformPeaks,
  accentColor = "#fa2d48",
  onSeek,
  tall = false,
  stackedTime = false,
}) => {
  const barRef = useRef<HTMLDivElement>(null);
  const [hoverFrac, setHoverFrac] = useState<number | null>(null);
  const [dragFrac, setDragFrac] = useState<number | null>(null);

  const frac =
    dragFrac !== null
      ? dragFrac
      : durationMs > 0
      ? Math.min(1, Math.max(0, positionMs / durationMs))
      : 0;

  const calcFrac = (clientX: number) => {
    const el = barRef.current;
    if (!el) return 0;
    const rect = el.getBoundingClientRect();
    return Math.min(1, Math.max(0, (clientX - rect.left) / rect.width));
  };

  const handlePointerDown = (e: React.PointerEvent<HTMLDivElement>) => {
    if (durationMs <= 0) return;
    e.currentTarget.setPointerCapture(e.pointerId);
    setDragFrac(calcFrac(e.clientX));
  };

  const handlePointerMove = (e: React.PointerEvent<HTMLDivElement>) => {
    const f = calcFrac(e.clientX);
    setHoverFrac(f);
    if (dragFrac !== null) setDragFrac(f);
  };

  const handlePointerUp = (e: React.PointerEvent<HTMLDivElement>) => {
    if (dragFrac !== null) {
      const f = calcFrac(e.clientX);
      setDragFrac(null);
      onSeek(Math.round(f * durationMs));
    }
  };

  const displayPos = dragFrac !== null ? Math.round(dragFrac * durationMs) : positionMs;
  const heightPx = styleMode === "fft" ? (tall ? 46 : 24) : tall ? 26 : 18;
  const interactive = hoverFrac !== null || dragFrac !== null;

  const hairlinePeaks = useMemo(() => {
    const count = 88;
    if (waveformPeaks.length === 0) {
      return Array.from({ length: count }, (_, i) => {
        const wave = 0.34 + 0.28 * Math.abs(Math.sin(i * 0.42) * Math.cos(i * 0.17));
        return Math.max(0.16, Math.min(0.86, wave));
      });
    }
    return Array.from({ length: count }, (_, i) => {
      const pos = (i / (count - 1)) * (waveformPeaks.length - 1);
      const lo = Math.floor(pos);
      const hi = Math.min(waveformPeaks.length - 1, lo + 1);
      const t = pos - lo;
      return Math.max(0.16, waveformPeaks[lo] * (1 - t) + waveformPeaks[hi] * t);
    });
  }, [waveformPeaks]);

  const vbW = hairlinePeaks.length * 4.5;
  const vbH = 24;

  const barArea = (
    <div
      ref={barRef}
      data-no-expand="true"
      onPointerDown={handlePointerDown}
      onPointerMove={handlePointerMove}
      onPointerUp={handlePointerUp}
      onPointerLeave={() => {
        setHoverFrac(null);
        if (dragFrac !== null) setDragFrac(null);
      }}
      style={{
        position: "relative",
        flex: stackedTime ? "0 0 auto" : "1 1 0%",
        width: stackedTime ? "100%" : undefined,
        height: heightPx,
        maxHeight: heightPx,
        minHeight: heightPx,
        display: "flex",
        alignItems: "center",
        cursor: durationMs > 0 ? "pointer" : "default",
      }}
    >
      <AnimatePresence>
        {hoverFrac !== null && durationMs > 0 && (
          <motion.div
            initial={{ opacity: 0, y: 4, scale: 0.92 }}
            animate={{ opacity: 1, y: 0, scale: 1 }}
            exit={{ opacity: 0, y: 3, scale: 0.94 }}
            transition={{ duration: 0.12, ease: [0.22, 1, 0.36, 1] }}
            className="mono"
            style={{
              position: "absolute",
              bottom: heightPx + 7,
              left: `${Math.min(95, Math.max(5, hoverFrac * 100))}%`,
              transform: "translateX(-50%)",
              padding: "3px 8px",
              borderRadius: 7,
              fontSize: 10.5,
              fontWeight: 600,
              color: "#ffffff",
              background: "rgba(18, 18, 25, 0.95)",
              border: "1px solid rgba(255, 255, 255, 0.22)",
              boxShadow: "0 8px 20px rgba(0, 0, 0, 0.55)",
              pointerEvents: "none",
              whiteSpace: "nowrap",
              zIndex: 5,
            }}
          >
            {formatTime(Math.round(hoverFrac * durationMs))}
          </motion.div>
        )}
      </AnimatePresence>

      {styleMode === "fft" ? (
        <MobileRhythmCanvas
          frac={frac}
          hoverFrac={hoverFrac}
          isDragging={dragFrac !== null}
          accentColor={accentColor}
          tall={tall}
        />
      ) : styleMode === "minimal" ? (
        <div
          style={{
            position: "relative",
            width: "100%",
            height: interactive ? 5 : 3.5,
            borderRadius: 999,
            background: "rgba(255,255,255,0.22)",
            transition: "height 150ms cubic-bezier(0.22, 1, 0.36, 1)",
          }}
        >
          <div
            style={{
              width: `${frac * 100}%`,
              height: "100%",
              borderRadius: 999,
              background: "#fa2d48",
            }}
          />
          <div
            style={{
              position: "absolute",
              top: "50%",
              left: `${frac * 100}%`,
              transform: `translate(-50%, -50%) scale(${dragFrac !== null ? 1.18 : interactive ? 1 : 0})`,
              width: 11,
              height: 11,
              borderRadius: 999,
              background: "#ffffff",
              boxShadow: "0 2px 10px rgba(0,0,0,0.5)",
              transition: "transform 150ms cubic-bezier(0.22, 1, 0.36, 1)",
            }}
          />
        </div>
      ) : (
        <div style={{ position: "relative", width: "100%", height: "100%" }}>
          <svg
            viewBox={`0 0 ${vbW} ${vbH}`}
            preserveAspectRatio="none"
            style={{ width: "100%", height: "100%", display: "block", overflow: "visible" }}
          >
            {hairlinePeaks.map((amp, i) => {
              const barPos = (i + 0.5) / hairlinePeaks.length;
              const played = barPos <= frac;
              const previewed = hoverFrac !== null && barPos <= hoverFrac && !played;
              const barH = Math.max(3, amp * (vbH - 3));
              const y = (vbH - barH) / 2;
              return (
                <rect
                  key={i}
                  x={i * 4.5 + 1.2}
                  y={y}
                  width={1.7}
                  height={barH}
                  rx={0.85}
                  fill={
                    played
                      ? "#fa2d48"
                      : previewed
                      ? "rgba(250, 45, 72, 0.56)"
                      : "rgba(255, 255, 255, 0.30)"
                  }
                />
              );
            })}
          </svg>
        </div>
      )}
    </div>
  );

  if (stackedTime) {
    return (
      <div style={{ display: "flex", flexDirection: "column", gap: 6, width: "100%" }}>
        {barArea}
        <div
          className="mono"
          style={{
            display: "flex",
            justifyContent: "space-between",
            fontSize: 11,
            color: "var(--text-secondary)",
          }}
        >
          <span>{formatTime(displayPos)}</span>
          <span>{formatTime(durationMs)}</span>
        </div>
      </div>
    );
  }

  return (
    <div style={{ display: "flex", alignItems: "center", gap: 11, width: "100%" }}>
      <span
        className="mono"
        style={{ fontSize: 11, color: "var(--text-secondary)", minWidth: 34, textAlign: "right" }}
      >
        {formatTime(displayPos)}
      </span>
      {barArea}
      <span className="mono" style={{ fontSize: 11, color: "var(--text-secondary)", minWidth: 34 }}>
        {formatTime(durationMs)}
      </span>
    </div>
  );
};
