import React, { useEffect, useMemo, useRef, useState } from "react";
import { AnimatePresence, motion } from "framer-motion";
import {
  Activity,
  ChevronLeft,
  Copy,
  FileUp,
  Headphones,
  Link2,
  Link2Off,
  Pause,
  Play,
  Plus,
  RotateCcw,
  Save,
  ShieldAlert,
  Sparkles,
  Trash2,
  X,
} from "lucide-react";
import { api } from "../api";
import { telemetryStore } from "../playbackStore";
import type { DspConfig, EqBand, EqFilterType } from "../types";
import { Lang, t } from "../i18n";
import { PrecisionFader } from "./HardwareControls";

interface DspStudioViewProps {
  dsp: DspConfig;
  exclusiveMode: boolean;
  sampleRate: number;
  isPlaying: boolean;
  outputDeviceName: string;
  lang: Lang;
  onBack?: () => void;
  onTogglePlay: () => void;
  onChangeDsp: (next: DspConfig) => void;
  onDisableExclusive: () => void;
}

interface CustomEqPreset {
  id: string;
  name: string;
  mode: "graphic10" | "parametric";
  preampDb: number;
  bands: EqBand[];
}

type CrossfeedPresetId = "bs2b" | "chu_moy" | "jan_meier" | "speaker";

const CROSSFEED_PRESETS: Record<
  CrossfeedPresetId,
  { label: string; angle: number; level: number; cutoffHz: number; feedDb: number; delayUs: number }
> = {
  bs2b: { label: "BS2B", angle: 60, level: 0.65, cutoffHz: 700, feedDb: 4.5, delayUs: 260 },
  chu_moy: { label: "Chu Moy", angle: 68, level: 0.52, cutoffHz: 700, feedDb: 6.0, delayUs: 220 },
  jan_meier: { label: "Jan Meier", angle: 48, level: 0.78, cutoffHz: 650, feedDb: 9.5, delayUs: 300 },
  speaker: { label: "Virtual Speaker", angle: 60, level: 0.65, cutoffHz: 700, feedDb: 4.5, delayUs: 260 },
};

const CURATED_PRESETS: { name: string; gains: number[] }[] = [
  { name: "Flat", gains: [0, 0, 0, 0, 0, 0, 0, 0, 0, 0] },
  { name: "Harman", gains: [3.8, 3.2, 1.5, -0.5, -0.8, 0.2, 1.6, 3.0, 2.5, 1.2] },
  { name: "Studio Warm", gains: [2.5, 2.2, 1.8, 1.0, 0.5, -0.4, -1.0, -1.6, -2.0, -2.2] },
  { name: "Bass +", gains: [5.5, 4.8, 3.2, 1.4, 0, 0, 0.5, 0.8, 0.5, 0] },
  { name: "Vocal Air", gains: [-2.0, -1.5, -0.5, 1.2, 2.8, 3.5, 3.2, 2.0, 0.8, 0] },
  { name: "Bright Detail", gains: [0, 0, 0, 0.2, 0.8, 1.5, 2.8, 4.2, 5.0, 4.5] },
  { name: "Club", gains: [4.2, 3.6, 2.0, 0, 0.8, 1.8, 2.4, 2.0, 2.6, 3.0] },
];

const GRAPH_FREQS = [30, 60, 120, 250, 500, 1000, 2000, 4000, 8000, 16000];
const BAND10_FREQS = [31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000];
const DB_TICKS = [18, 12, 6, 0, -6, -12, -18];
const F_MIN = 20;
const F_MAX = 20000;
const GAIN_LIMIT = 18;
const LOG_SPAN = Math.log10(F_MAX / F_MIN);

const CUSTOM_PRESETS_KEY = "auralis_custom_eq_presets_v1";
const DEVICE_EQ_KEY = "auralis_device_eq_profiles_v1";

function loadCustomPresets(): CustomEqPreset[] {
  try {
    const raw = localStorage.getItem(CUSTOM_PRESETS_KEY);
    if (!raw) return [];
    const parsed = JSON.parse(raw);
    return Array.isArray(parsed) ? parsed : [];
  } catch {
    return [];
  }
}

function saveCustomPresets(list: CustomEqPreset[]) {
  try {
    localStorage.setItem(CUSTOM_PRESETS_KEY, JSON.stringify(list));
  } catch {
    // ignore
  }
}

function loadDeviceProfiles(): Record<string, DspConfig> {
  try {
    const raw = localStorage.getItem(DEVICE_EQ_KEY);
    return raw ? JSON.parse(raw) : {};
  } catch {
    return {};
  }
}

function saveDeviceProfiles(map: Record<string, DspConfig>) {
  try {
    localStorage.setItem(DEVICE_EQ_KEY, JSON.stringify(map));
  } catch {
    // ignore
  }
}

function freqToNorm(freq: number): number {
  const clamped = Math.max(F_MIN, Math.min(F_MAX, freq));
  return Math.log10(clamped / F_MIN) / LOG_SPAN;
}

function normToFreq(norm: number): number {
  const c = Math.max(0, Math.min(1, norm));
  return F_MIN * Math.pow(F_MAX / F_MIN, c);
}

function qToNorm(q: number): number {
  const c = Math.max(0.2, Math.min(12, q));
  return Math.log(c / 0.2) / Math.log(12 / 0.2);
}

function normToQ(t: number): number {
  const v = 0.2 * Math.pow(12 / 0.2, Math.max(0, Math.min(1, t)));
  return Math.round(v * 100) / 100;
}

function formatFreq(f: number): string {
  if (f >= 10000) return `${(f / 1000).toFixed(1)} kHz`;
  if (f >= 1000) return `${(f / 1000).toFixed(2)} kHz`;
  return `${Math.round(f)} Hz`;
}

function formatFreqShort(f: number): string {
  return f >= 1000 ? `${f / 1000}k` : `${f}`;
}

/** True RBJ biquad magnitude response in dB at frequency f */
function biquadMagDb(band: EqBand, freq: number, sampleRate: number): number {
  if (!band.enabled || Math.abs(band.gainDb) < 0.01) return 0;
  const sr = Math.max(sampleRate, 44100);
  const f0 = Math.max(20, Math.min(sr * 0.45, band.freqHz));
  const w0 = (2 * Math.PI * f0) / sr;
  const cosW0 = Math.cos(w0);
  const sinW0 = Math.sin(w0);
  const A = Math.pow(10, band.gainDb / 40);
  const q = Math.max(0.2, Math.min(12, band.q));
  const alpha = sinW0 / (2 * q);

  let b0 = 1, b1 = 0, b2 = 0, a0 = 1, a1 = 0, a2 = 0;
  if (band.filterType === "low_shelf") {
    const beta = 2 * Math.sqrt(A) * (sinW0 / (2 * Math.max(0.3, Math.min(2.5, q))));
    b0 = A * (A + 1 - (A - 1) * cosW0 + beta);
    b1 = 2 * A * (A - 1 - (A + 1) * cosW0);
    b2 = A * (A + 1 - (A - 1) * cosW0 - beta);
    a0 = A + 1 + (A - 1) * cosW0 + beta;
    a1 = -2 * (A - 1 + (A + 1) * cosW0);
    a2 = A + 1 + (A - 1) * cosW0 - beta;
  } else if (band.filterType === "high_shelf") {
    const beta = 2 * Math.sqrt(A) * (sinW0 / (2 * Math.max(0.3, Math.min(2.5, q))));
    b0 = A * (A + 1 + (A - 1) * cosW0 + beta);
    b1 = -2 * A * (A - 1 + (A + 1) * cosW0);
    b2 = A * (A + 1 + (A - 1) * cosW0 - beta);
    a0 = A + 1 - (A - 1) * cosW0 + beta;
    a1 = 2 * (A - 1 - (A + 1) * cosW0);
    a2 = A + 1 - (A - 1) * cosW0 - beta;
  } else {
    b0 = 1 + alpha * A;
    b1 = -2 * cosW0;
    b2 = 1 - alpha * A;
    a0 = 1 + alpha / A;
    a1 = -2 * cosW0;
    a2 = 1 - alpha / A;
  }

  const w = (2 * Math.PI * freq) / sr;
  const cw = Math.cos(w);
  const sw = Math.sin(w);
  const c2w = Math.cos(2 * w);
  const s2w = Math.sin(2 * w);

  const numRe = (b0 + b1 * cw + b2 * c2w) / a0;
  const numIm = -(b1 * sw + b2 * s2w) / a0;
  const denRe = 1 + (a1 * cw + a2 * c2w) / a0;
  const denIm = -(a1 * sw + a2 * s2w) / a0;

  const magSq = (numRe * numRe + numIm * numIm) / Math.max(1e-12, denRe * denRe + denIm * denIm);
  return 10 * Math.log10(Math.max(1e-12, magSq));
}

function parseAutoEqText(raw: string): { preampDb: number; bands: EqBand[] } | null {
  let preampDb = 0;
  const bands: EqBand[] = [];
  for (const line of raw.split(/\r?\n/)) {
    const trimmed = line.trim();
    const preMatch = /^Preamp\s*:\s*([+-]?\d+(?:\.\d+)?)\s*dB/i.exec(trimmed);
    if (preMatch) {
      preampDb = Math.max(-20, Math.min(6, parseFloat(preMatch[1])));
      continue;
    }
    const fMatch =
      /^Filter\s+\d+\s*:\s*(ON|OFF)\s+(PK|LSC|LS|HSC|HS)\s+Fc\s+(\d+(?:\.\d+)?)\s*Hz\s+Gain\s+([+-]?\d+(?:\.\d+)?)\s*dB(?:\s+Q\s+(\d+(?:\.\d+)?))?/i.exec(
        trimmed
      );
    if (fMatch) {
      const enabled = fMatch[1].toUpperCase() === "ON";
      const rawType = fMatch[2].toUpperCase();
      const filterType: EqFilterType =
        rawType === "LSC" || rawType === "LS"
          ? "low_shelf"
          : rawType === "HSC" || rawType === "HS"
          ? "high_shelf"
          : "peaking";
      const freqHz = Math.max(20, Math.min(20000, parseFloat(fMatch[3])));
      const gainDb = Math.max(-15, Math.min(15, parseFloat(fMatch[4])));
      const q = Math.max(0.2, Math.min(12, fMatch[5] ? parseFloat(fMatch[5]) : 1.41));
      bands.push({
        id: `aeq-${bands.length}-${Date.now()}`,
        freqHz,
        gainDb,
        q,
        filterType,
        enabled,
      });
    }
  }
  if (bands.length === 0) return null;
  return { preampDb, bands: bands.slice(0, 24) };
}

/** Precision Anodized Monochrome & Rose-Crimson Studio Vertical Fader */
const StudioVerticalFader: React.FC<{
  freqLabel: string;
  gainDb: number;
  selected: boolean;
  enabled: boolean;
  onSelect: () => void;
  onChange: (val: number, finished: boolean) => void;
}> = ({ freqLabel, gainDb, selected, enabled, onSelect, onChange }) => {
  const trackRef = useRef<HTMLDivElement>(null);
  const draggingRef = useRef(false);

  const calcVal = (clientY: number) => {
    const el = trackRef.current;
    if (!el) return gainDb;
    const rect = el.getBoundingClientRect();
    const frac = Math.max(0, Math.min(1, 1 - (clientY - rect.top) / rect.height));
    const db = -15 + frac * 30;
    return Math.round(db * 2) / 2;
  };

  const pct = ((gainDb + 15) / 30) * 100;
  const fillBottom = Math.min(50, pct);
  const fillHeight = Math.abs(pct - 50);

  return (
    <div
      onClick={onSelect}
      onDoubleClick={() => onChange(0, true)}
      style={{
        display: "flex",
        flexDirection: "column",
        alignItems: "center",
        gap: 6,
        padding: "7px 2px",
        borderRadius: 11,
        background: selected ? "rgba(255, 255, 255, 0.08)" : "transparent",
        cursor: "pointer",
        transition: "background 140ms ease",
      }}
    >
      <span
        className="mono"
        style={{
          fontSize: 10,
          fontWeight: selected ? 650 : 500,
          color: selected
            ? "#ffffff"
            : Math.abs(gainDb) > 0.05
            ? "rgba(255, 255, 255, 0.84)"
            : "var(--text-tertiary)",
        }}
      >
        {gainDb >= 0 ? "+" : ""}
        {gainDb.toFixed(1)}
      </span>

      <div
        ref={trackRef}
        onPointerDown={(e) => {
          e.stopPropagation();
          onSelect();
          draggingRef.current = true;
          e.currentTarget.setPointerCapture(e.pointerId);
          onChange(calcVal(e.clientY), false);
        }}
        onPointerMove={(e) => {
          if (!draggingRef.current) return;
          onChange(calcVal(e.clientY), false);
        }}
        onPointerUp={(e) => {
          if (!draggingRef.current) return;
          draggingRef.current = false;
          onChange(calcVal(e.clientY), true);
        }}
        style={{
          position: "relative",
          width: 24,
          height: 104,
          display: "flex",
          justifyContent: "center",
          cursor: "ns-resize",
        }}
      >
        <div
          style={{
            position: "relative",
            width: 3.5,
            height: "100%",
            borderRadius: 999,
            background: "rgba(255,255,255,0.12)",
          }}
        >
          <div
            style={{
              position: "absolute",
              top: "50%",
              left: -5,
              right: -5,
              height: 1,
              background: "rgba(255,255,255,0.22)",
            }}
          />
          <div
            style={{
              position: "absolute",
              left: 0,
              right: 0,
              bottom: `${fillBottom}%`,
              height: `${fillHeight}%`,
              borderRadius: 999,
              background: !enabled
                ? "rgba(255,255,255,0.26)"
                : selected
                ? "#fa2d48"
                : "rgba(255,255,255,0.88)",
              boxShadow:
                enabled && selected && fillHeight > 1
                  ? "0 0 12px rgba(250, 45, 72, 0.55)"
                  : "none",
            }}
          />
        </div>

        <div
          style={{
            position: "absolute",
            bottom: `calc(${pct}% - 5.5px)`,
            width: 13,
            height: 11,
            borderRadius: 999,
            background: selected ? "#ffffff" : "rgba(235, 238, 245, 0.90)",
            boxShadow: selected
              ? "0 0 0 2px rgba(250, 45, 72, 0.45), 0 3px 10px rgba(0,0,0,0.55)"
              : "0 3px 8px rgba(0,0,0,0.55)",
            pointerEvents: "none",
          }}
        />
      </div>

      <span
        className="mono"
        style={{
          fontSize: 10,
          color: selected ? "#ffffff" : "var(--text-tertiary)",
          fontWeight: selected ? 600 : 500,
        }}
      >
        {freqLabel}
      </span>
    </div>
  );
};

/** Cohesive Apple Spatial / Stitch v4 Monochrome + Rose-Crimson Crossfeed Visualizer */
const CrossfeedStageView: React.FC<{
  enabled: boolean;
  preset: CrossfeedPresetId;
  angleDeg: number;
  lang: Lang;
  onSelectPreset: (p: CrossfeedPresetId) => void;
  onAngleChange: (deg: number, finished: boolean) => void;
  onReset: () => void;
}> = ({ enabled, preset, angleDeg, lang, onSelectPreset, onAngleChange, onReset }) => {
  const info = CROSSFEED_PRESETS[preset];
  const visualAngle = preset === "speaker" ? angleDeg : info.angle;
  const cx = 240;
  const cy = 200;
  const radius = 148;
  const halfRad = ((visualAngle / 2) * Math.PI) / 180;
  const leftSpk = { x: cx - radius * Math.sin(halfRad), y: cy - radius * Math.cos(halfRad), deg: -(visualAngle / 2) };
  const rightSpk = { x: cx + radius * Math.sin(halfRad), y: cy - radius * Math.cos(halfRad), deg: visualAngle / 2 };

  const wedgeR = radius * 0.44;
  const arcStart = { x: cx - wedgeR * Math.sin(halfRad), y: cy - wedgeR * Math.cos(halfRad) };
  const arcEnd = { x: cx + wedgeR * Math.sin(halfRad), y: cy - wedgeR * Math.cos(halfRad) };
  const largeArc = visualAngle > 180 ? 1 : 0;

  return (
    <div style={{ flex: 1, minHeight: 0, display: "grid", gridTemplateColumns: "1.35fr 0.78fr", gap: 14 }}>
      <div
        className="liquid-glass-smoked"
        style={{
          borderRadius: 20,
          padding: 26,
          display: "flex",
          flexDirection: "column",
          alignItems: "center",
          justifyContent: "center",
          position: "relative",
        }}
      >
        <div style={{ position: "absolute", top: 20, left: 24 }}>
          <div style={{ fontFamily: "var(--font-display)", fontSize: 16.5, fontWeight: 700, letterSpacing: "-0.015em" }}>
            {lang === "zh" ? "近场虚拟声场拓扑" : "Acoustic Crossfeed Soundstage"}
          </div>
          <div style={{ fontSize: 12, color: "var(--text-secondary)", marginTop: 3 }}>
            {lang === "zh"
              ? "还原监听音箱自然声波互馈，消除耳机头中效应"
              : "Natural near-field interaural blend for fatigue-free headphone listening"}
          </div>
        </div>

        <button
          className="icon-btn"
          style={{ position: "absolute", top: 18, right: 20 }}
          onClick={onReset}
          title="Reset Crossfeed"
        >
          <RotateCcw size={15} />
        </button>

        <svg
          viewBox="0 0 480 260"
          style={{
            width: "100%",
            maxWidth: 540,
            height: "auto",
            opacity: enabled ? 1 : 0.42,
            transition: "opacity 220ms ease",
          }}
        >
          {/* Ambient radial stage halo */}
          <defs>
            <radialGradient id="cfHalo" cx="50%" cy="76%" r="54%">
              <stop offset="0%" stopColor="rgba(250, 45, 72, 0.16)" />
              <stop offset="60%" stopColor="rgba(255, 255, 255, 0.04)" />
              <stop offset="100%" stopColor="rgba(0,0,0,0)" />
            </radialGradient>
          </defs>
          <circle cx={cx} cy={cy} r={radius + 14} fill="url(#cfHalo)" />

          <path
            d={`M ${cx - radius} ${cy} A ${radius} ${radius} 0 0 1 ${cx + radius} ${cy}`}
            fill="none"
            stroke="rgba(255,255,255,0.16)"
            strokeWidth="1.1"
            strokeDasharray="5 6"
          />

          {[leftSpk, rightSpk].map((p, idx) => (
            <line
              key={idx}
              x1={p.x}
              y1={p.y}
              x2={cx}
              y2={cy}
              stroke={enabled ? "rgba(255, 255, 255, 0.42)" : "rgba(255,255,255,0.16)"}
              strokeWidth="1.35"
              strokeDasharray="4 6"
            />
          ))}

          <path
            d={`M ${arcStart.x} ${arcStart.y} A ${wedgeR} ${wedgeR} 0 ${largeArc} 1 ${arcEnd.x} ${arcEnd.y}`}
            fill="none"
            stroke="#fa2d48"
            strokeWidth="2.5"
            strokeLinecap="round"
          />
          <text
            x={cx}
            y={cy - wedgeR - 10}
            fill="#ffffff"
            fontSize="12"
            fontFamily="SF Mono, monospace"
            fontWeight="600"
            textAnchor="middle"
          >
            {Math.round(visualAngle)}°
          </text>

          <circle cx={cx} cy={cy} r="25" fill="rgba(18, 19, 26, 0.92)" stroke="rgba(255,255,255,0.58)" strokeWidth="1.5" />
          <circle cx={cx - 25} cy={cy} r="6.8" fill="rgba(18, 19, 26, 0.92)" stroke="rgba(255,255,255,0.58)" strokeWidth="1.3" />
          <circle cx={cx + 25} cy={cy} r="6.8" fill="rgba(18, 19, 26, 0.92)" stroke="rgba(255,255,255,0.58)" strokeWidth="1.3" />
          <polygon
            points={`${cx - 5.5},${cy - 22} ${cx + 5.5},${cy - 22} ${cx},${cy - 33}`}
            fill="rgba(255,255,255,0.82)"
          />

          {[leftSpk, rightSpk].map((p, idx) => (
            <g key={idx} transform={`translate(${p.x}, ${p.y}) rotate(${p.deg})`}>
              <rect
                x="-14"
                y="-38"
                width="28"
                height="38"
                rx="6"
                fill="rgba(244, 245, 250, 0.94)"
                stroke="rgba(0,0,0,0.40)"
                strokeWidth="1"
              />
              <circle cx="0" cy="-13" r="7" fill={enabled ? "#fa2d48" : "#64748b"} />
              <circle cx="0" cy="-27" r="3.2" fill="#181922" />
            </g>
          ))}
        </svg>

        <div
          className="mono"
          style={{
            fontSize: 11.5,
            color: "var(--text-secondary)",
            padding: "5px 14px",
            borderRadius: 999,
            background: "rgba(255,255,255,0.06)",
            border: "1px solid rgba(255,255,255,0.10)",
            marginTop: 8,
          }}
        >
          {info.cutoffHz} Hz LPF · {info.feedDb.toFixed(1)} dB feed · {info.delayUs} µs ITD
        </div>
      </div>

      <div
        className="liquid-glass-smoked"
        style={{
          borderRadius: 20,
          padding: 22,
          display: "flex",
          flexDirection: "column",
          gap: 18,
        }}
      >
        <div>
          <div style={{ fontSize: 10.5, fontWeight: 650, letterSpacing: "0.08em", textTransform: "uppercase", color: "var(--text-tertiary)", marginBottom: 10 }}>
            {lang === "zh" ? "声学互馈模型" : "Crossfeed Topology"}
          </div>
          <div style={{ display: "grid", gridTemplateColumns: "1fr 1fr", gap: 8 }}>
            {(Object.keys(CROSSFEED_PRESETS) as CrossfeedPresetId[]).map((pid) => {
              const active = preset === pid;
              return (
                <button
                  key={pid}
                  onClick={() => onSelectPreset(pid)}
                  style={{
                    height: 38,
                    borderRadius: 11,
                    border: `1px solid ${active ? "rgba(255,255,255,0.34)" : "rgba(255,255,255,0.10)"}`,
                    background: active ? "#ffffff" : "rgba(255,255,255,0.05)",
                    color: active ? "#0b0b0e" : "var(--text-secondary)",
                    fontSize: 12.2,
                    fontWeight: 600,
                    cursor: "pointer",
                    transition: "all 140ms ease",
                  }}
                >
                  {CROSSFEED_PRESETS[pid].label}
                </button>
              );
            })}
          </div>
        </div>

        <div style={{ height: 1, background: "rgba(255,255,255,0.07)" }} />

        <div style={{ display: "flex", flexDirection: "column", gap: 10 }}>
          <div style={{ display: "flex", justifyContent: "space-between", alignItems: "center" }}>
            <span style={{ fontSize: 12.2, color: "var(--text-secondary)" }}>
              {lang === "zh" ? "虚拟扬声器夹角" : "Virtual Speaker Angle"}
            </span>
            <span className="mono" style={{ fontSize: 13, fontWeight: 700, color: "#ffffff" }}>
              {Math.round(visualAngle)}°
            </span>
          </div>
          <PrecisionFader
            min={30}
            max={180}
            step={1}
            value={visualAngle}
            onChange={(v) => {
              if (preset !== "speaker") onSelectPreset("speaker");
              onAngleChange(v, false);
            }}
          />
          <div style={{ display: "flex", justifyContent: "space-between", fontSize: 11, color: "var(--text-tertiary)" }}>
            <span>30° {lang === "zh" ? "凝聚近场" : "Focused"}</span>
            <span>60° {lang === "zh" ? "标准等边" : "Studio"}</span>
            <span>180° {lang === "zh" ? "宽阔声场" : "Wide"}</span>
          </div>
        </div>

        <div
          style={{
            marginTop: "auto",
            padding: 14,
            borderRadius: 13,
            background: "rgba(255,255,255,0.04)",
            border: "1px solid rgba(255,255,255,0.07)",
            fontSize: 12,
            color: "var(--text-secondary)",
            lineHeight: 1.6,
          }}
        >
          {lang === "zh"
            ? "基于 Bauer Stereophonic-to-Binaural (BS2B) 64-bit 实时滤波，保留原始高频瞬态的同时，为头戴与入耳耳机重建自然舒适的桌面音箱听感。"
            : "64-bit Bauer Stereophonic-to-Binaural (BS2B) crossfeed preserves high-frequency transients while reducing headphone listening fatigue."}
        </div>
      </div>
    </div>
  );
};

/**
 * Cohesive Stitch v4 × Apple Studio Monochrome & Rose-Crimson Pro DSP Workstation:
 * - Zero tacky black-and-yellow! Pure luminous white master curve + pearl-silver dual RTA + signature #FA2D48 rose accent
 * - Full Mobile-surpassing feature set: Equalizer & Crossfeed stage, A/B + Copy, AutoEQ .txt import,
 *   Custom Presets, Headroom & Auto Clip-Fix, Precision Freq/Gain/Q/Shelf-Ends, L/R Balance, Mono, Device EQ Binding.
 */
export const DspStudioView: React.FC<DspStudioViewProps> = ({
  dsp,
  exclusiveMode,
  sampleRate,
  isPlaying,
  outputDeviceName,
  lang,
  onBack,
  onTogglePlay,
  onChangeDsp,
  onDisableExclusive,
}) => {
  const [consoleTab, setConsoleTab] = useState<"eq" | "crossfeed">("eq");
  const [selectedIdx, setSelectedIdx] = useState<number>(0);
  const [draggingIdx, setDraggingIdx] = useState<number | null>(null);
  const [rtaMode, setRtaMode] = useState<"dual" | "post" | "pre" | "off">("dual");
  const [customPresets, setCustomPresets] = useState<CustomEqPreset[]>(loadCustomPresets);
  const [saveDialogOpen, setSaveDialogOpen] = useState(false);
  const [saveName, setSaveName] = useState("");
  const [statusBanner, setStatusBanner] = useState<string | null>(null);
  const [crossfeedPreset, setCrossfeedPreset] = useState<CrossfeedPresetId>("bs2b");
  const [crossfeedAngle, setCrossfeedAngle] = useState<number>(60);
  const [deviceProfiles, setDeviceProfiles] = useState<Record<string, DspConfig>>(loadDeviceProfiles);

  const canvasWrapRef = useRef<HTMLDivElement>(null);
  const canvasRef = useRef<HTMLCanvasElement>(null);
  const autoEqInputRef = useRef<HTMLInputElement>(null);
  const peakReadoutRef = useRef<HTMLSpanElement>(null);
  const hoverStateRef = useRef<{
    x: number;
    y: number;
    inside: boolean;
    hoveredBandIdx: number;
    freqHz: number;
    gainDb: number;
  }>({ x: 0, y: 0, inside: false, hoveredBandIdx: -1, freqHz: 1000, gainDb: 0 });

  const pendingPreviewRef = useRef<DspConfig | null>(null);
  const previewRafRef = useRef<number>(0);
  const latestDspRef = useRef<DspConfig>(dsp);
  latestDspRef.current = dsp;

  const flashBanner = (msg: string) => {
    setStatusBanner(msg);
    setTimeout(() => setStatusBanner((c) => (c === msg ? null : c)), 2400);
  };

  const deviceKey = outputDeviceName || "Default Output";
  const isDeviceBound = Boolean(deviceProfiles[deviceKey]);

  const previewLive = (next: DspConfig) => {
    onChangeDsp(next);
    pendingPreviewRef.current = next;
    if (!previewRafRef.current) {
      previewRafRef.current = requestAnimationFrame(() => {
        previewRafRef.current = 0;
        const cfg = pendingPreviewRef.current;
        if (cfg) {
          pendingPreviewRef.current = null;
          api.previewDspConfig(cfg).catch(() => {});
        }
      });
    }
  };

  const commit = (next: DspConfig) => {
    onChangeDsp(next);
    api.updateDspConfig(next).catch(() => {});
    if (isDeviceBound) {
      const updated = { ...deviceProfiles, [deviceKey]: next };
      setDeviceProfiles(updated);
      saveDeviceProfiles(updated);
    }
  };

  useEffect(() => {
    return () => {
      if (previewRafRef.current) cancelAnimationFrame(previewRafRef.current);
    };
  }, []);

  const activeBands: EqBand[] = useMemo(() => {
    if (dsp.bands && dsp.bands.length > 0) return dsp.bands;
    return BAND10_FREQS.map((freqHz, idx) => ({
      id: `g-${idx}`,
      freqHz,
      gainDb: 0,
      q: idx === 0 || idx === 9 ? 0.71 : 1.41,
      filterType: idx === 0 ? "low_shelf" : idx === 9 ? "high_shelf" : "peaking",
      enabled: true,
    }));
  }, [dsp.bands]);

  const shelfEndsEnabled =
    activeBands.length >= 2 &&
    activeBands[0].filterType === "low_shelf" &&
    activeBands[activeBands.length - 1].filterType === "high_shelf";

  const peakBoostDb = useMemo(() => {
    let maxDb = 0;
    for (let i = 0; i <= 96; i++) {
      const f = normToFreq(i / 96);
      let sum = 0;
      for (const b of activeBands) sum += biquadMagDb(b, f, sampleRate);
      if (sum > maxDb) maxDb = sum;
    }
    return maxDb;
  }, [activeBands, sampleRate]);

  const netHeadroomDb = peakBoostDb + dsp.preampDb;
  const isClippingRisk = dsp.enabled && netHeadroomDb > 0.25;

  const renderStateRef = useRef({
    dsp,
    activeBands,
    selectedIdx,
    draggingIdx,
    sampleRate,
    rtaMode,
  });
  renderStateRef.current = {
    dsp,
    activeBands,
    selectedIdx,
    draggingIdx,
    sampleRate,
    rtaMode,
  };

  const safeSelIdx = Math.min(selectedIdx, Math.max(0, activeBands.length - 1));
  const selectedBand = activeBands[safeSelIdx];

  // ── 60fps Stitch v4 Screen 6 Aesthetic Canvas Renderer (Crisp White + Pearl RTA + Rose-Crimson Active Band) ──
  useEffect(() => {
    if (consoleTab !== "eq") return;
    const canvas = canvasRef.current;
    const wrap = canvasWrapRef.current;
    if (!canvas || !wrap) return;
    const ctx = canvas.getContext("2d");
    if (!ctx) return;

    let cssW = wrap.clientWidth || 800;
    let cssH = wrap.clientHeight || 360;
    let dpr = Math.min(2, window.devicePixelRatio || 1);

    const syncSize = () => {
      const rect = wrap.getBoundingClientRect();
      cssW = Math.max(200, Math.floor(rect.width));
      cssH = Math.max(160, Math.floor(rect.height));
      dpr = Math.min(2, window.devicePixelRatio || 1);
      canvas.width = Math.floor(cssW * dpr);
      canvas.height = Math.floor(cssH * dpr);
    };

    const ro = new ResizeObserver(syncSize);
    ro.observe(wrap);
    syncSize();

    const smoothPre = new Float32Array(64);
    const smoothPost = new Float32Array(64);
    let rafId = 0;

    const PAD_L = 16;
    const PAD_R = 42;
    const PAD_T = 24;
    const PAD_B = 26;

    const renderFrame = () => {
      rafId = requestAnimationFrame(renderFrame);
      if (document.hidden) return;

      const {
        dsp: curDsp,
        activeBands: bands,
        selectedIdx: rawSel,
        draggingIdx: dragIdx,
        sampleRate: sr,
        rtaMode: curRta,
      } = renderStateRef.current;
      const selIdx = Math.min(rawSel, Math.max(0, bands.length - 1));

      const plotW = Math.max(100, cssW - PAD_L - PAD_R);
      const plotH = Math.max(100, cssH - PAD_T - PAD_B);
      const midY = PAD_T + plotH * 0.5;
      const toX = (freq: number) => PAD_L + freqToNorm(freq) * plotW;
      const toY = (db: number) =>
        PAD_T + ((GAIN_LIMIT - Math.max(-GAIN_LIMIT, Math.min(GAIN_LIMIT, db))) / (GAIN_LIMIT * 2)) * plotH;

      const spec = telemetryStore.spectrum;
      let hasRta = false;
      const preArr = spec?.preBins;
      const postArr = spec?.postBins;
      const preLen = preArr?.length ?? 0;
      const postLen = postArr?.length ?? 0;
      for (let i = 0; i < 64; i++) {
        let preTarget = 0;
        let postTarget = 0;
        if (preLen > 0 && preArr) {
          const pos = (i / 63) * (preLen - 1);
          const lo = Math.floor(pos);
          const hi = Math.min(preLen - 1, lo + 1);
          preTarget = preArr[lo] + (preArr[hi] - preArr[lo]) * (pos - lo);
        }
        if (postLen > 0 && postArr) {
          const pos = (i / 63) * (postLen - 1);
          const lo = Math.floor(pos);
          const hi = Math.min(postLen - 1, lo + 1);
          postTarget = postArr[lo] + (postArr[hi] - postArr[lo]) * (pos - lo);
        } else {
          postTarget = preTarget;
        }
        smoothPre[i] =
          preTarget > smoothPre[i]
            ? smoothPre[i] * 0.44 + preTarget * 0.56
            : smoothPre[i] * 0.82 + preTarget * 0.18;
        smoothPost[i] =
          postTarget > smoothPost[i]
            ? smoothPost[i] * 0.44 + postTarget * 0.56
            : smoothPost[i] * 0.82 + postTarget * 0.18;
        if (smoothPre[i] < 0.003) smoothPre[i] = 0;
        if (smoothPost[i] < 0.003) smoothPost[i] = 0;
        if (smoothPre[i] > 0.006 || smoothPost[i] > 0.006) hasRta = true;
      }

      if (spec && peakReadoutRef.current) {
        const p = Math.max(spec.peakL, spec.peakR);
        const peakDb = p > 0.0001 ? 20 * Math.log10(p) : -Infinity;
        peakReadoutRef.current.textContent = peakDb > -80 ? `${peakDb.toFixed(1)} dBTP` : "-∞ dBTP";
      }

      ctx.save();
      ctx.scale(dpr, dpr);
      ctx.clearRect(0, 0, cssW, cssH);

      // Subtle translucent obsidian gallery well (lets Fluid Aurora glow gently behind smoked glass)
      const bgGrad = ctx.createLinearGradient(0, 0, 0, cssH);
      bgGrad.addColorStop(0, "rgba(11, 11, 16, 0.72)");
      bgGrad.addColorStop(1, "rgba(7, 7, 11, 0.84)");
      ctx.fillStyle = bgGrad;
      ctx.fillRect(0, 0, cssW, cssH);

      // Precision Hairline Grid
      ctx.lineWidth = 1;
      for (const f of GRAPH_FREQS) {
        const x = Math.round(toX(f)) + 0.5;
        ctx.strokeStyle = f === 1000 ? "rgba(255,255,255,0.085)" : "rgba(255,255,255,0.042)";
        ctx.beginPath();
        ctx.moveTo(x, PAD_T);
        ctx.lineTo(x, PAD_T + plotH);
        ctx.stroke();

        ctx.fillStyle = "rgba(235,235,245,0.38)";
        ctx.font = '500 10px "SF Mono", "Cascadia Mono", monospace';
        ctx.textAlign = "center";
        ctx.fillText(formatFreqShort(f), x, cssH - 8);
      }

      for (const db of DB_TICKS) {
        const y = Math.round(toY(db)) + 0.5;
        ctx.strokeStyle = db === 0 ? "rgba(255,255,255,0.16)" : "rgba(255,255,255,0.042)";
        ctx.beginPath();
        ctx.moveTo(PAD_L, y);
        ctx.lineTo(PAD_L + plotW, y);
        ctx.stroke();

        ctx.fillStyle = db === 0 ? "rgba(255,255,255,0.68)" : "rgba(235,235,245,0.34)";
        ctx.font = '500 10px "SF Mono", "Cascadia Mono", monospace';
        ctx.textAlign = "right";
        ctx.fillText(db > 0 ? `+${db}` : `${db}`, cssW - 8, y + 3.5);
      }

      ctx.save();
      ctx.beginPath();
      ctx.rect(PAD_L, PAD_T, plotW, plotH);
      ctx.clip();

      // Pearl-Silver Dual-Trace RTA Spectrum (Exact Stitch v4 Screen 6 Aesthetic!)
      if (curRta !== "off" && hasRta) {
        const drawRta = (bins: Float32Array, stroke: string, fillTop: string | null, lineW: number) => {
          const pts: [number, number][] = [];
          for (let i = 0; i < 64; i++) {
            pts.push([PAD_L + (i / 63) * plotW, PAD_T + plotH - Math.min(1, bins[i]) * plotH * 0.84]);
          }
          ctx.beginPath();
          ctx.moveTo(pts[0][0], pts[0][1]);
          for (let i = 1; i < pts.length - 1; i++) {
            const mx = (pts[i][0] + pts[i + 1][0]) * 0.5;
            const my = (pts[i][1] + pts[i + 1][1]) * 0.5;
            ctx.quadraticCurveTo(pts[i][0], pts[i][1], mx, my);
          }
          ctx.lineTo(pts[pts.length - 1][0], pts[pts.length - 1][1]);
          if (fillTop) {
            ctx.save();
            ctx.lineTo(PAD_L + plotW, PAD_T + plotH);
            ctx.lineTo(PAD_L, PAD_T + plotH);
            ctx.closePath();
            const g = ctx.createLinearGradient(0, PAD_T, 0, PAD_T + plotH);
            g.addColorStop(0, fillTop);
            g.addColorStop(1, "rgba(255,255,255,0)");
            ctx.fillStyle = g;
            ctx.fill();
            ctx.restore();
          }
          ctx.strokeStyle = stroke;
          ctx.lineWidth = lineW;
          ctx.stroke();
        };

        if (curRta === "dual" || curRta === "pre") {
          drawRta(
            smoothPre,
            "rgba(255,255,255,0.18)",
            curRta === "pre" ? "rgba(255,255,255,0.10)" : "rgba(255,255,255,0.04)",
            1
          );
        }
        if (curRta === "dual" || curRta === "post") {
          drawRta(
            smoothPost,
            curDsp.enabled ? "rgba(255,255,255,0.44)" : "rgba(255,255,255,0.22)",
            curDsp.enabled ? "rgba(255,255,255,0.14)" : "rgba(255,255,255,0.05)",
            1.25
          );
        }
      }

      // Per-Band Envelopes: Neutral Pearl Glass for inactive bands, Signature Rose-Crimson for Selected Band!
      const STEPS = 180;
      const totalDb = new Float32Array(STEPS + 1);
      bands.forEach((b, idx) => {
        const isSel = idx === selIdx;
        const isActive = b.enabled && Math.abs(b.gainDb) > 0.05;
        if (!isActive && !isSel) return;
        const envPts: [number, number][] = [];
        for (let i = 0; i <= STEPS; i++) {
          const norm = i / STEPS;
          const db = biquadMagDb(b, normToFreq(norm), sr);
          totalDb[i] += db;
          envPts.push([PAD_L + norm * plotW, toY(db)]);
        }
        if (curDsp.enabled && isActive) {
          ctx.beginPath();
          ctx.moveTo(PAD_L, midY);
          for (let i = 0; i <= STEPS; i++) ctx.lineTo(envPts[i][0], envPts[i][1]);
          ctx.lineTo(PAD_L + plotW, midY);
          ctx.closePath();
          ctx.fillStyle = isSel ? "rgba(250, 45, 72, 0.22)" : "rgba(255, 255, 255, 0.055)";
          ctx.fill();

          if (isSel) {
            ctx.beginPath();
            for (let i = 0; i <= STEPS; i++) {
              if (i === 0) ctx.moveTo(envPts[i][0], envPts[i][1]);
              else ctx.lineTo(envPts[i][0], envPts[i][1]);
            }
            ctx.strokeStyle = "rgba(250, 45, 72, 0.72)";
            ctx.lineWidth = 1.25;
            ctx.stroke();
          }
        }
      });

      // Combined Master EQ Curve: Pure Luminous White (Exact Stitch v4 Screen 6!)
      ctx.beginPath();
      ctx.moveTo(PAD_L, midY);
      for (let i = 0; i <= STEPS; i++) ctx.lineTo(PAD_L + (i / STEPS) * plotW, toY(totalDb[i]));
      ctx.lineTo(PAD_L + plotW, midY);
      ctx.closePath();
      ctx.fillStyle = curDsp.enabled ? "rgba(255, 255, 255, 0.05)" : "rgba(255, 255, 255, 0.02)";
      ctx.fill();

      ctx.beginPath();
      for (let i = 0; i <= STEPS; i++) {
        const x = PAD_L + (i / STEPS) * plotW;
        const y = toY(totalDb[i]);
        if (i === 0) ctx.moveTo(x, y);
        else ctx.lineTo(x, y);
      }
      if (curDsp.enabled) {
        ctx.save();
        ctx.strokeStyle = "rgba(255, 255, 255, 0.24)";
        ctx.lineWidth = 5.5;
        ctx.lineJoin = "round";
        ctx.lineCap = "round";
        ctx.stroke();
        ctx.restore();
      }
      ctx.strokeStyle = curDsp.enabled ? "#ffffff" : "rgba(255,255,255,0.34)";
      ctx.lineWidth = 2;
      ctx.lineJoin = "round";
      ctx.lineCap = "round";
      ctx.stroke();

      // Selected Vertical Crosshair Hairline (Subtle Rose-Crimson)
      const selBand = bands[selIdx];
      if (selBand) {
        const sx = toX(selBand.freqHz);
        ctx.save();
        ctx.setLineDash([3, 4]);
        ctx.strokeStyle = "rgba(250, 45, 72, 0.34)";
        ctx.lineWidth = 1;
        ctx.beginPath();
        ctx.moveTo(sx, PAD_T);
        ctx.lineTo(sx, PAD_T + plotH);
        ctx.stroke();
        ctx.restore();
      }

      // Hover Preview Dot on Curve
      const hover = hoverStateRef.current;
      if (hover.inside && dragIdx === null && hover.hoveredBandIdx < 0 && curDsp.mode === "parametric") {
        const hNorm = Math.max(0, Math.min(1, (hover.x - PAD_L) / plotW));
        const curveY = toY(totalDb[Math.round(hNorm * STEPS)]);
        if (Math.abs(hover.y - curveY) < 28) {
          ctx.beginPath();
          ctx.arc(hover.x, curveY, 5, 0, Math.PI * 2);
          ctx.fillStyle = "rgba(255, 255, 255, 0.26)";
          ctx.fill();
          ctx.strokeStyle = "rgba(255, 255, 255, 0.82)";
          ctx.lineWidth = 1.25;
          ctx.stroke();
        }
      }

      // Refined Studio Nodes: Rose-Crimson for Selected, Crisp Platinum White for Touched, Whisper Dot for Flat
      bands.forEach((b, idx) => {
        const x = toX(b.freqHz);
        const y = toY(b.gainDb);
        const isSel = idx === selIdx;
        const isHov = idx === hover.hoveredBandIdx;
        const isTouched = Math.abs(b.gainDb) > 0.05;

        if (!isSel && !isHov && !isTouched) {
          ctx.beginPath();
          ctx.arc(x, y, curDsp.mode === "graphic10" ? 3.1 : 2.6, 0, Math.PI * 2);
          ctx.fillStyle = b.enabled ? "rgba(255,255,255,0.26)" : "rgba(255,255,255,0.10)";
          ctx.fill();
          return;
        }

        if (isSel || isHov) {
          const haloR = isSel ? 16 : 11;
          const hg = ctx.createRadialGradient(x, y, 2, x, y, haloR);
          hg.addColorStop(0, isSel ? "rgba(250, 45, 72, 0.48)" : "rgba(255, 255, 255, 0.26)");
          hg.addColorStop(1, "rgba(0,0,0,0)");
          ctx.beginPath();
          ctx.arc(x, y, haloR, 0, Math.PI * 2);
          ctx.fillStyle = hg;
          ctx.fill();
        }

        const r = isSel ? 6.5 : isHov ? 5.6 : 4.6;
        ctx.beginPath();
        ctx.arc(x, y, r, 0, Math.PI * 2);
        ctx.fillStyle = !curDsp.enabled || !b.enabled
          ? "rgba(255,255,255,0.30)"
          : isSel
          ? "#fa2d48"
          : "rgba(235, 238, 246, 0.92)";
        ctx.fill();

        ctx.beginPath();
        ctx.arc(x, y, isSel ? 2.4 : 1.7, 0, Math.PI * 2);
        ctx.fillStyle = isSel ? "#ffffff" : "#0b0b0e";
        ctx.fill();

        if (dragIdx === idx || isHov) {
          const label = `${formatFreq(b.freqHz)}  ${b.gainDb >= 0 ? "+" : ""}${b.gainDb.toFixed(1)} dB`;
          ctx.font = '600 10.5px "SF Mono", "Cascadia Mono", monospace';
          const tw = ctx.measureText(label).width + 16;
          const th = 22;
          const tx = Math.max(PAD_L + 6, Math.min(PAD_L + plotW - tw - 6, x - tw / 2));
          const ty = y > PAD_T + 44 ? y - 34 : y + 14;
          ctx.fillStyle = "rgba(15, 15, 22, 0.94)";
          ctx.strokeStyle = isSel ? "rgba(250, 45, 72, 0.58)" : "rgba(255, 255, 255, 0.24)";
          ctx.lineWidth = 1;
          ctx.beginPath();
          ctx.roundRect(tx, ty, tw, th, 7);
          ctx.fill();
          ctx.stroke();
          ctx.fillStyle = "#ffffff";
          ctx.textAlign = "center";
          ctx.fillText(label, tx + tw / 2, ty + 14.5);
        }
      });

      ctx.restore();
      ctx.restore();
    };

    rafId = requestAnimationFrame(renderFrame);
    return () => {
      cancelAnimationFrame(rafId);
      ro.disconnect();
    };
  }, [consoleTab]);

  // ── Pointer Handlers ──
  const getPlotCoords = (e: React.PointerEvent | React.MouseEvent | React.WheelEvent) => {
    const canvas = canvasRef.current;
    if (!canvas) return null;
    const rect = canvas.getBoundingClientRect();
    const x = e.clientX - rect.left;
    const y = e.clientY - rect.top;
    const PAD_L = 16, PAD_R = 42, PAD_T = 24, PAD_B = 26;
    const plotW = Math.max(100, rect.width - PAD_L - PAD_R);
    const plotH = Math.max(100, rect.height - PAD_T - PAD_B);
    const normX = Math.max(0, Math.min(1, (x - PAD_L) / plotW));
    const normY = Math.max(0, Math.min(1, (y - PAD_T) / plotH));
    const freqHz = normToFreq(normX);
    const gainDb = Math.max(-15, Math.min(15, GAIN_LIMIT - normY * (GAIN_LIMIT * 2)));
    const toX = (f: number) => PAD_L + freqToNorm(f) * plotW;
    const toY = (db: number) =>
      PAD_T + ((GAIN_LIMIT - Math.max(-GAIN_LIMIT, Math.min(GAIN_LIMIT, db))) / (GAIN_LIMIT * 2)) * plotH;
    return { x, y, freqHz, gainDb, toX, toY };
  };

  const findNearestBand = (x: number, y: number, toX: (f: number) => number, toY: (db: number) => number, maxDist = 22) => {
    let bestIdx = -1;
    let bestDist = maxDist;
    activeBands.forEach((b, idx) => {
      const d = Math.hypot(toX(b.freqHz) - x, toY(b.gainDb) - y);
      if (d < bestDist) {
        bestDist = d;
        bestIdx = idx;
      }
    });
    return bestIdx;
  };

  const updateBand = (idx: number, patch: Partial<EqBand>, liveOnly = false) => {
    const nextBands = activeBands.map((b, i) => (i === idx ? { ...b, ...patch } : b));
    const nextCfg: DspConfig = { ...dsp, enabled: true, activePreset: "Custom", bands: nextBands };
    if (liveOnly) previewLive(nextCfg);
    else commit(nextCfg);
  };

  const handlePointerDown = (e: React.PointerEvent<HTMLCanvasElement>) => {
    const pt = getPlotCoords(e);
    if (!pt) return;
    e.currentTarget.setPointerCapture(e.pointerId);
    const hitIdx = findNearestBand(pt.x, pt.y, pt.toX, pt.toY, 22);
    if (hitIdx >= 0) {
      setSelectedIdx(hitIdx);
      setDraggingIdx(hitIdx);
      return;
    }
    let best = 0;
    let bestDx = Infinity;
    activeBands.forEach((b, i) => {
      const dx = Math.abs(pt.toX(b.freqHz) - pt.x);
      if (dx < bestDx) {
        bestDx = dx;
        best = i;
      }
    });
    setSelectedIdx(best);
    setDraggingIdx(best);
    if (dsp.mode === "graphic10") {
      updateBand(best, { gainDb: Math.round(pt.gainDb * 2) / 2 }, true);
    } else {
      updateBand(best, { freqHz: Math.round(pt.freqHz), gainDb: Math.round(pt.gainDb * 10) / 10 }, true);
    }
  };

  const handlePointerMove = (e: React.PointerEvent<HTMLCanvasElement>) => {
    const pt = getPlotCoords(e);
    if (!pt) return;
    const hitIdx = findNearestBand(pt.x, pt.y, pt.toX, pt.toY, 20);
    hoverStateRef.current = { x: pt.x, y: pt.y, inside: true, hoveredBandIdx: hitIdx, freqHz: pt.freqHz, gainDb: pt.gainDb };
    if (draggingIdx === null) return;
    if (dsp.mode === "parametric") {
      updateBand(draggingIdx, { freqHz: Math.round(pt.freqHz), gainDb: Math.round(pt.gainDb * 10) / 10 }, true);
    } else {
      updateBand(draggingIdx, { gainDb: Math.round(pt.gainDb * 2) / 2 }, true);
    }
  };

  const handlePointerEnd = () => {
    if (draggingIdx !== null) {
      setDraggingIdx(null);
      api.updateDspConfig(latestDspRef.current).catch(() => {});
    }
  };

  const handleDoubleClick = (e: React.MouseEvent<HTMLCanvasElement>) => {
    if (dsp.mode !== "parametric" || activeBands.length >= 24) return;
    const pt = getPlotCoords(e);
    if (!pt) return;
    const newBand: EqBand = {
      id: `p-${Date.now()}`,
      freqHz: Math.round(pt.freqHz),
      gainDb: Math.round(pt.gainDb * 10) / 10,
      q: 1.41,
      filterType: "peaking",
      enabled: true,
    };
    const nextBands = [...activeBands, newBand];
    setSelectedIdx(nextBands.length - 1);
    commit({ ...dsp, enabled: true, activePreset: "Custom", bands: nextBands });
  };

  const handleWheel = (e: React.WheelEvent<HTMLCanvasElement>) => {
    if (dsp.mode !== "parametric" || !selectedBand) return;
    e.preventDefault();
    const delta = e.deltaY < 0 ? 1.12 : 1 / 1.12;
    const nextQ = Math.max(0.2, Math.min(12, Number((selectedBand.q * delta).toFixed(2))));
    updateBand(safeSelIdx, { q: nextQ }, true);
  };

  // ── Studio Actions ──
  const handleToggleAB = (target: "A" | "B") => {
    if (target === dsp.activeSlot) return;
    const prevBands = activeBands;
    const prevPreamp = dsp.preampDb;
    const restoredBands =
      dsp.slotBBands && dsp.slotBBands.length > 0
        ? dsp.slotBBands
        : BAND10_FREQS.map((freqHz, i) => ({
            id: `b-${i}`,
            freqHz,
            gainDb: 0,
            q: i === 0 || i === 9 ? 0.71 : 1.41,
            filterType: (i === 0 ? "low_shelf" : i === 9 ? "high_shelf" : "peaking") as EqFilterType,
            enabled: true,
          }));
    commit({
      ...dsp,
      activeSlot: target,
      bands: restoredBands,
      preampDb: dsp.slotBPreampDb ?? 0,
      slotBBands: prevBands,
      slotBPreampDb: prevPreamp,
    });
  };

  const handleCopySlot = () => {
    const other = dsp.activeSlot === "A" ? "B" : "A";
    commit({
      ...dsp,
      slotBBands: activeBands.map((b) => ({ ...b })),
      slotBPreampDb: dsp.preampDb,
    });
    flashBanner(lang === "zh" ? `已将槽位 ${dsp.activeSlot} 复制到 ${other}` : `Copied Slot ${dsp.activeSlot} → ${other}`);
  };

  const applyCuratedPreset = (name: string, gains: number[]) => {
    const maxBoost = Math.max(0, ...gains);
    commit({
      ...dsp,
      enabled: name !== "Flat",
      activePreset: name,
      bands: BAND10_FREQS.map((freqHz, i) => ({
        id: `p-${i}`,
        freqHz,
        gainDb: gains[i],
        q: i === 0 || i === 9 ? 0.71 : 1.41,
        filterType: (i === 0 && shelfEndsEnabled
          ? "low_shelf"
          : i === 9 && shelfEndsEnabled
          ? "high_shelf"
          : "peaking") as EqFilterType,
        enabled: true,
      })),
      preampDb: name === "Flat" ? 0 : Number((-maxBoost).toFixed(1)),
    });
  };

  const applyCustomPreset = (p: CustomEqPreset) => {
    commit({
      ...dsp,
      enabled: true,
      mode: p.mode,
      activePreset: p.name,
      preampDb: p.preampDb,
      bands: p.bands.map((b) => ({ ...b })),
    });
    setSelectedIdx(0);
    flashBanner(`Loaded "${p.name}"`);
  };

  const handleSaveCustomPreset = () => {
    const trimmed = saveName.trim();
    if (!trimmed) return;
    const item: CustomEqPreset = {
      id: `cp-${Date.now()}`,
      name: trimmed,
      mode: dsp.mode,
      preampDb: dsp.preampDb,
      bands: activeBands.map((b) => ({ ...b })),
    };
    const next = [item, ...customPresets.filter((x) => x.name !== trimmed)];
    setCustomPresets(next);
    saveCustomPresets(next);
    commit({ ...dsp, activePreset: trimmed });
    setSaveName("");
    setSaveDialogOpen(false);
    flashBanner(lang === "zh" ? `已保存预设「${trimmed}」` : `Saved preset "${trimmed}"`);
  };

  const handleImportAutoEq = async (e: React.ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    e.target.value = "";
    if (!file) return;
    const text = await file.text();
    const parsed = parseAutoEqText(text);
    if (!parsed) {
      flashBanner(lang === "zh" ? "未识别到有效的 AutoEQ 滤波配置" : "No valid AutoEQ filters found");
      return;
    }
    const presetName = file.name.replace(/\.[^.]+$/, "").slice(0, 28) || "AutoEQ";
    const item: CustomEqPreset = {
      id: `aeq-${Date.now()}`,
      name: presetName,
      mode: "parametric",
      preampDb: parsed.preampDb,
      bands: parsed.bands,
    };
    const nextPresets = [item, ...customPresets.filter((x) => x.name !== presetName)];
    setCustomPresets(nextPresets);
    saveCustomPresets(nextPresets);
    setSelectedIdx(0);
    commit({
      ...dsp,
      enabled: true,
      mode: "parametric",
      activePreset: presetName,
      preampDb: parsed.preampDb,
      bands: parsed.bands,
    });
    flashBanner(`AutoEQ imported · ${presetName} (${parsed.bands.length} bands)`);
  };

  const handleAutoClipFix = async () => {
    try {
      const rec = await api.computeDspClipFix(dsp);
      commit({ ...dsp, preampDb: Number((-Math.max(0, rec)).toFixed(1)) });
    } catch {
      commit({ ...dsp, preampDb: Number((-Math.max(0, peakBoostDb)).toFixed(1)) });
    }
    flashBanner(lang === "zh" ? "已自动校准防削波净空" : "Headroom calibrated (Clip-Fix)");
  };

  const handleToggleShelfEnds = () => {
    if (activeBands.length < 2) return;
    const nextShelf = !shelfEndsEnabled;
    const nextBands = activeBands.map((b, i) => {
      if (i === 0) return { ...b, filterType: (nextShelf ? "low_shelf" : "peaking") as EqFilterType };
      if (i === activeBands.length - 1) return { ...b, filterType: (nextShelf ? "high_shelf" : "peaking") as EqFilterType };
      return b;
    });
    commit({ ...dsp, bands: nextBands });
  };

  const handleToggleDeviceBind = () => {
    if (isDeviceBound) {
      const next = { ...deviceProfiles };
      delete next[deviceKey];
      setDeviceProfiles(next);
      saveDeviceProfiles(next);
      flashBanner(lang === "zh" ? `已解绑设备「${deviceKey}」` : `Unbound from ${deviceKey}`);
    } else {
      const next = { ...deviceProfiles, [deviceKey]: dsp };
      setDeviceProfiles(next);
      saveDeviceProfiles(next);
      flashBanner(lang === "zh" ? `已绑定当前 EQ 至「${deviceKey}」` : `Bound EQ profile to ${deviceKey}`);
    }
  };

  const addBand = () => {
    if (activeBands.length >= 24) return;
    const nb: EqBand = {
      id: `p-${Date.now()}`,
      freqHz: 1000,
      gainDb: 1.5,
      q: 1.41,
      filterType: "peaking",
      enabled: true,
    };
    const next = [...activeBands, nb];
    setSelectedIdx(next.length - 1);
    commit({ ...dsp, enabled: true, mode: "parametric", activePreset: "Custom", bands: next });
  };

  const deleteBand = (idx: number) => {
    if (activeBands.length <= 1) return;
    const next = activeBands.filter((_, i) => i !== idx);
    setSelectedIdx(Math.max(0, Math.min(idx, next.length - 1)));
    commit({ ...dsp, activePreset: "Custom", bands: next });
  };

  return (
    <div
      style={{
        height: "100%",
        width: "100%",
        display: "flex",
        flexDirection: "column",
        gap: 12,
        padding: "16px 20px 18px",
        overflow: "hidden",
      }}
    >
      <input
        ref={autoEqInputRef}
        type="file"
        accept=".txt,text/plain"
        style={{ display: "none" }}
        onChange={handleImportAutoEq}
      />

      {/* ── Sleek Smoked Glass Top Studio Bar (Exact Stitch v4 Palette!) ── */}
      <header
        data-tauri-drag-region
        className="liquid-glass-smoked"
        style={{
          height: 56,
          flexShrink: 0,
          borderRadius: 18,
          padding: "0 16px",
          display: "flex",
          alignItems: "center",
          justifyContent: "space-between",
          gap: 12,
          position: "relative",
          zIndex: 30,
        }}
      >
        <div style={{ display: "flex", alignItems: "center", gap: 12, minWidth: 0 }}>
          {onBack && (
            <button className="icon-btn" style={{ width: 32, height: 32 }} onClick={onBack} title="Back to Library">
              <ChevronLeft size={18} />
            </button>
          )}
          <div style={{ minWidth: 0 }}>
            <div style={{ fontFamily: "var(--font-display)", fontSize: 16, fontWeight: 700, letterSpacing: "-0.015em", lineHeight: 1.15 }}>
              DSP Studio
            </div>
            <div
              className="truncate"
              style={{
                fontSize: 10.8,
                color: isDeviceBound ? "var(--rose)" : "var(--text-tertiary)",
                maxWidth: 168,
              }}
            >
              {isDeviceBound ? "● " : ""}
              {deviceKey}
            </div>
          </div>

          <div
            style={{
              display: "inline-flex",
              padding: 3,
              borderRadius: 999,
              background: "rgba(255,255,255,0.08)",
              gap: 2,
            }}
          >
            {(
              [
                { id: "eq", label: lang === "zh" ? "均衡器" : "Equalizer" },
                { id: "crossfeed", label: lang === "zh" ? "声场互馈" : "Crossfeed" },
              ] as const
            ).map((tab) => {
              const active = consoleTab === tab.id;
              return (
                <button
                  key={tab.id}
                  onClick={() => setConsoleTab(tab.id)}
                  style={{
                    height: 26,
                    padding: "0 13px",
                    border: "none",
                    borderRadius: 999,
                    cursor: "pointer",
                    fontSize: 11.8,
                    fontWeight: 600,
                    background: active ? "#ffffff" : "transparent",
                    color: active ? "#0b0b0e" : "var(--text-secondary)",
                    transition: "all 140ms ease",
                  }}
                >
                  {tab.label}
                </button>
              );
            })}
          </div>

          {consoleTab === "eq" && (
            <div
              style={{
                display: "inline-flex",
                padding: 3,
                borderRadius: 999,
                background: "rgba(255,255,255,0.06)",
                border: "1px solid rgba(255,255,255,0.10)",
                gap: 2,
              }}
            >
              {(["parametric", "graphic10"] as const).map((m) => {
                const active = dsp.mode === m;
                return (
                  <button
                    key={m}
                    onClick={() => commit({ ...dsp, mode: m })}
                    style={{
                      height: 24,
                      padding: "0 11px",
                      border: "none",
                      borderRadius: 999,
                      cursor: "pointer",
                      fontSize: 11.2,
                      fontWeight: 600,
                      background: active ? "rgba(255,255,255,0.18)" : "transparent",
                      color: active ? "#ffffff" : "var(--text-secondary)",
                      transition: "all 140ms ease",
                    }}
                  >
                    {m === "parametric" ? "Parametric" : "10-Band"}
                  </button>
                );
              })}
            </div>
          )}
        </div>

        <div style={{ display: "flex", alignItems: "center", gap: 7 }}>
          <button
            className={`icon-btn ${isPlaying ? "active" : ""}`}
            style={{ width: 32, height: 32 }}
            onClick={onTogglePlay}
            title="Play / Pause (Space)"
          >
            {isPlaying ? <Pause size={15} /> : <Play size={15} style={{ marginLeft: 1.5 }} />}
          </button>

          {consoleTab === "eq" && (
            <>
              <div
                style={{
                  display: "inline-flex",
                  padding: 3,
                  borderRadius: 999,
                  background: "rgba(255,255,255,0.08)",
                  gap: 2,
                }}
              >
                {(["A", "B"] as const).map((s) => {
                  const active = dsp.activeSlot === s;
                  return (
                    <button
                      key={s}
                      onClick={() => handleToggleAB(s)}
                      style={{
                        width: 25,
                        height: 24,
                        border: "none",
                        borderRadius: 999,
                        cursor: "pointer",
                        fontSize: 11.2,
                        fontWeight: 700,
                        background: active ? "var(--rose)" : "transparent",
                        color: active ? "#ffffff" : "var(--text-secondary)",
                      }}
                    >
                      {s}
                    </button>
                  );
                })}
              </div>

              <button
                className="icon-btn"
                style={{ width: 30, height: 30 }}
                onClick={handleCopySlot}
                title={`Copy Slot ${dsp.activeSlot} to ${dsp.activeSlot === "A" ? "B" : "A"}`}
              >
                <Copy size={13.5} />
              </button>

              <button
                className="btn-apple-glass"
                style={{ height: 30, padding: "0 12px", fontSize: 11.5 }}
                onClick={() => autoEqInputRef.current?.click()}
                title="Import AutoEQ / EqualizerAPO .txt"
              >
                <FileUp size={13} />
                <span>AutoEQ</span>
              </button>

              <button
                className="icon-btn"
                style={{ width: 30, height: 30 }}
                onClick={() => setSaveDialogOpen(true)}
                title={lang === "zh" ? "保存当前预设" : "Save Custom Preset"}
              >
                <Save size={14} />
              </button>

              <button
                className="icon-btn"
                style={{ width: 30, height: 30 }}
                onClick={() => applyCuratedPreset("Flat", CURATED_PRESETS[0].gains)}
                title="Reset EQ to Flat"
              >
                <RotateCcw size={13.5} />
              </button>
            </>
          )}

          <button
            role="switch"
            aria-checked={consoleTab === "eq" ? dsp.enabled : dsp.crossfeedEnabled}
            onClick={() =>
              consoleTab === "eq"
                ? commit({ ...dsp, enabled: !dsp.enabled })
                : commit({ ...dsp, enabled: true, crossfeedEnabled: !dsp.crossfeedEnabled })
            }
            style={{
              height: 30,
              padding: "0 14px",
              borderRadius: 999,
              border: (consoleTab === "eq" ? dsp.enabled : dsp.crossfeedEnabled)
                ? "none"
                : "1px solid rgba(255,255,255,0.20)",
              background: (consoleTab === "eq" ? dsp.enabled : dsp.crossfeedEnabled)
                ? "var(--rose)"
                : "rgba(255,255,255,0.08)",
              color: "#ffffff",
              fontSize: 11.8,
              fontWeight: 600,
              display: "inline-flex",
              alignItems: "center",
              gap: 7,
              cursor: "pointer",
              boxShadow: (consoleTab === "eq" ? dsp.enabled : dsp.crossfeedEnabled)
                ? "0 6px 20px rgba(250,45,72,0.34)"
                : "none",
            }}
          >
            <span
              style={{
                width: 6.5,
                height: 6.5,
                borderRadius: 999,
                background: (consoleTab === "eq" ? dsp.enabled : dsp.crossfeedEnabled)
                  ? "#ffffff"
                  : "rgba(255,255,255,0.45)",
              }}
            />
            <span>
              {(consoleTab === "eq" ? dsp.enabled : dsp.crossfeedEnabled) ? "Active" : "Bypassed"}
            </span>
          </button>
        </div>
      </header>

      {exclusiveMode && (
        <div
          className="liquid-glass-smoked"
          style={{
            padding: "8px 16px",
            borderRadius: 14,
            display: "flex",
            alignItems: "center",
            justifyContent: "space-between",
            borderColor: "rgba(48, 209, 88, 0.32)",
          }}
        >
          <div style={{ display: "flex", alignItems: "center", gap: 9, color: "#9ee8c7", fontSize: 12 }}>
            <ShieldAlert size={14} />
            <span>{t(lang, "dspBypassBanner")}</span>
          </div>
          <button className="btn-apple-glass" style={{ height: 27, fontSize: 11.4 }} onClick={onDisableExclusive}>
            {t(lang, "disableExclusiveForDsp")}
          </button>
        </div>
      )}

      {statusBanner && (
        <div
          className="liquid-glass-popover"
          style={{
            position: "fixed",
            top: 80,
            left: "50%",
            transform: "translateX(-50%)",
            zIndex: 60,
            padding: "7px 16px",
            borderRadius: 999,
            color: "#ffffff",
            fontSize: 12,
            fontWeight: 560,
            display: "inline-flex",
            alignItems: "center",
            gap: 8,
          }}
        >
          <span className="status-dot playing" />
          <span>{statusBanner}</span>
        </div>
      )}

      {consoleTab === "crossfeed" ? (
        <CrossfeedStageView
          enabled={dsp.crossfeedEnabled}
          preset={crossfeedPreset}
          angleDeg={crossfeedAngle}
          lang={lang}
          onSelectPreset={(p) => {
            setCrossfeedPreset(p);
            const cfg = CROSSFEED_PRESETS[p];
            if (p !== "speaker") setCrossfeedAngle(cfg.angle);
            commit({ ...dsp, enabled: true, crossfeedEnabled: true, crossfeedLevel: cfg.level });
          }}
          onAngleChange={(deg) => {
            setCrossfeedAngle(deg);
            const mappedLevel = Math.max(0.15, Math.min(1.0, 1.05 - (deg - 30) / 180));
            previewLive({ ...dsp, enabled: true, crossfeedEnabled: true, crossfeedLevel: mappedLevel });
          }}
          onReset={() => {
            setCrossfeedPreset("bs2b");
            setCrossfeedAngle(60);
            commit({ ...dsp, crossfeedEnabled: false, crossfeedLevel: 0.65 });
          }}
        />
      ) : (
        <div style={{ flex: 1, minHeight: 0, display: "grid", gridTemplateColumns: "minmax(0, 1.9fr) minmax(290px, 0.82fr)", gap: 14 }}>
          {/* ── LEFT: Presets Ribbon + Unified Smoked Analyzer + Faders/Band Chips ── */}
          <div style={{ display: "flex", flexDirection: "column", gap: 10, minHeight: 0, minWidth: 0 }}>
            {/* Calm Monochrome Presets Ribbon */}
            <div
              className="hide-scrollbar"
              style={{
                display: "flex",
                alignItems: "center",
                gap: 6,
                overflowX: "auto",
                flexShrink: 0,
              }}
            >
              {customPresets.map((cp) => {
                const active = dsp.activePreset === cp.name;
                return (
                  <div
                    key={cp.id}
                    onClick={() => applyCustomPreset(cp)}
                    style={{
                      height: 30,
                      padding: "0 8px 0 11px",
                      borderRadius: 999,
                      border: `1px solid ${active ? "rgba(255,255,255,0.45)" : "rgba(255,255,255,0.14)"}`,
                      background: active ? "#ffffff" : "rgba(255,255,255,0.06)",
                      color: active ? "#0b0b0e" : "#ffffff",
                      fontSize: 11.6,
                      fontWeight: 600,
                      display: "inline-flex",
                      alignItems: "center",
                      gap: 5,
                      cursor: "pointer",
                      whiteSpace: "nowrap",
                      flexShrink: 0,
                    }}
                  >
                    <Sparkles size={11} style={{ color: active ? "#fa2d48" : "rgba(255,255,255,0.65)" }} />
                    <span>{cp.name}</span>
                    <button
                      onClick={(e) => {
                        e.stopPropagation();
                        const next = customPresets.filter((x) => x.id !== cp.id);
                        setCustomPresets(next);
                        saveCustomPresets(next);
                      }}
                      style={{
                        border: "none",
                        background: "transparent",
                        color: active ? "rgba(0,0,0,0.55)" : "rgba(255,255,255,0.45)",
                        cursor: "pointer",
                        display: "inline-flex",
                        padding: 2,
                      }}
                    >
                      <X size={11} />
                    </button>
                  </div>
                );
              })}

              {CURATED_PRESETS.map((pr) => {
                const active = dsp.activePreset === pr.name;
                return (
                  <button
                    key={pr.name}
                    onClick={() => applyCuratedPreset(pr.name, pr.gains)}
                    style={{
                      height: 30,
                      padding: "0 13px",
                      borderRadius: 999,
                      border: `1px solid ${active ? "transparent" : "rgba(255,255,255,0.12)"}`,
                      background: active ? "#ffffff" : "rgba(255,255,255,0.05)",
                      color: active ? "#0b0b0e" : "var(--text-secondary)",
                      fontSize: 11.6,
                      fontWeight: active ? 650 : 500,
                      cursor: "pointer",
                      whiteSpace: "nowrap",
                      flexShrink: 0,
                      transition: "all 140ms ease",
                    }}
                  >
                    {pr.name}
                  </button>
                );
              })}
            </div>

            {/* Unified Smoked Glass Analyzer + Bottom Strip */}
            <div
              className="liquid-glass-smoked"
              style={{
                flex: 1,
                minHeight: 0,
                borderRadius: 20,
                overflow: "hidden",
                position: "relative",
                display: "flex",
                flexDirection: "column",
              }}
            >
              <div
                className="mono"
                style={{
                  position: "absolute",
                  top: 12,
                  left: 16,
                  right: 52,
                  zIndex: 10,
                  display: "flex",
                  alignItems: "center",
                  justifyContent: "space-between",
                  fontSize: 10,
                  pointerEvents: "none",
                }}
              >
                <div style={{ display: "flex", alignItems: "center", gap: 12 }}>
                  <span style={{ display: "inline-flex", alignItems: "center", gap: 5, color: "rgba(255,255,255,0.44)" }}>
                    <span style={{ width: 10, height: 1.5, background: "rgba(255,255,255,0.34)" }} />
                    Pre-FFT
                  </span>
                  <span style={{ display: "inline-flex", alignItems: "center", gap: 5, color: "#ffffff" }}>
                    <span style={{ width: 10, height: 1.5, background: "#ffffff" }} />
                    Post-FFT + EQ
                  </span>
                  <span style={{ color: "rgba(235,235,245,0.34)" }}>
                    Drag curve · Double-click add · Wheel Q
                  </span>
                </div>
                <button
                  style={{
                    pointerEvents: "auto",
                    height: 23,
                    padding: "0 9px",
                    borderRadius: 999,
                    border: "1px solid rgba(255,255,255,0.16)",
                    background: "rgba(14,14,20,0.72)",
                    color: rtaMode === "off" ? "var(--text-tertiary)" : "#ffffff",
                    fontSize: 9.8,
                    fontFamily: "var(--font-mono)",
                    cursor: "pointer",
                    display: "inline-flex",
                    alignItems: "center",
                    gap: 5,
                  }}
                  onClick={() =>
                    setRtaMode((m) => (m === "dual" ? "post" : m === "post" ? "pre" : m === "pre" ? "off" : "dual"))
                  }
                >
                  <Activity size={10} style={{ color: rtaMode === "off" ? "var(--text-tertiary)" : "var(--rose)" }} />
                  RTA {rtaMode.toUpperCase()}
                </button>
              </div>

              <div ref={canvasWrapRef} style={{ flex: 1, minHeight: 0, position: "relative" }}>
                <canvas
                  ref={canvasRef}
                  onPointerDown={handlePointerDown}
                  onPointerMove={handlePointerMove}
                  onPointerUp={handlePointerEnd}
                  onPointerCancel={handlePointerEnd}
                  onPointerLeave={() => {
                    hoverStateRef.current.inside = false;
                    hoverStateRef.current.hoveredBandIdx = -1;
                  }}
                  onDoubleClick={handleDoubleClick}
                  onWheel={handleWheel}
                  style={{
                    width: "100%",
                    height: "100%",
                    display: "block",
                    cursor: draggingIdx !== null ? "grabbing" : "crosshair",
                  }}
                />
              </div>

              {/* Seamlessly Integrated Bottom Control Bank (No extra floating box gap!) */}
              {dsp.mode === "graphic10" ? (
                <div
                  style={{
                    borderTop: "1px solid rgba(255,255,255,0.08)",
                    padding: "8px 14px 10px",
                    display: "grid",
                    gridTemplateColumns: "repeat(10, minmax(0, 1fr))",
                    gap: 6,
                    background: "rgba(0, 0, 0, 0.24)",
                    flexShrink: 0,
                  }}
                >
                  {BAND10_FREQS.map((freq, idx) => (
                    <StudioVerticalFader
                      key={freq}
                      freqLabel={formatFreqShort(freq)}
                      gainDb={activeBands[idx]?.gainDb ?? 0}
                      selected={safeSelIdx === idx}
                      enabled={dsp.enabled}
                      onSelect={() => setSelectedIdx(idx)}
                      onChange={(val, finished) => updateBand(idx, { gainDb: val }, !finished)}
                    />
                  ))}
                </div>
              ) : (
                <div
                  className="hide-scrollbar"
                  style={{
                    borderTop: "1px solid rgba(255,255,255,0.08)",
                    padding: "10px 14px",
                    display: "flex",
                    alignItems: "center",
                    gap: 8,
                    overflowX: "auto",
                    background: "rgba(0, 0, 0, 0.22)",
                    flexShrink: 0,
                  }}
                >
                  {activeBands.map((b, idx) => {
                    const sel = idx === safeSelIdx;
                    const activeDot = sel ? "#fa2d48" : Math.abs(b.gainDb) > 0.05 ? "#ffffff" : "rgba(255,255,255,0.3)";
                    return (
                      <div
                        key={b.id}
                        onClick={() => setSelectedIdx(idx)}
                        style={{
                          minWidth: 100,
                          padding: "7px 10px",
                          borderRadius: 11,
                          border: `1px solid ${sel ? "rgba(250, 45, 72, 0.55)" : "rgba(255,255,255,0.09)"}`,
                          background: sel ? "rgba(250, 45, 72, 0.14)" : "rgba(255,255,255,0.035)",
                          cursor: "pointer",
                          flexShrink: 0,
                          opacity: b.enabled ? 1 : 0.42,
                          transition: "all 130ms ease",
                        }}
                      >
                        <div style={{ display: "flex", alignItems: "center", justifyContent: "space-between", gap: 6 }}>
                          <span style={{ display: "inline-flex", alignItems: "center", gap: 5, fontSize: 10.5, fontWeight: 650, color: sel ? "#ffffff" : "var(--text-secondary)" }}>
                            <span style={{ width: 6, height: 6, borderRadius: 999, background: activeDot }} />
                            {b.filterType === "low_shelf" ? "LS" : b.filterType === "high_shelf" ? "HS" : "PK"} {idx + 1}
                          </span>
                          {activeBands.length > 1 && (
                            <button
                              onClick={(e) => {
                                e.stopPropagation();
                                deleteBand(idx);
                              }}
                              style={{ border: "none", background: "transparent", color: "var(--text-tertiary)", cursor: "pointer", padding: 0, display: "inline-flex" }}
                            >
                              <X size={11} />
                            </button>
                          )}
                        </div>
                        <div className="mono" style={{ fontSize: 11.2, color: "#ffffff", marginTop: 3 }}>
                          {formatFreq(b.freqHz)}
                        </div>
                        <div className="mono" style={{ fontSize: 10.4, color: sel ? "rgba(255,255,255,0.85)" : "var(--text-secondary)" }}>
                          {b.gainDb >= 0 ? "+" : ""}
                          {b.gainDb.toFixed(1)} dB · Q {b.q.toFixed(1)}
                        </div>
                      </div>
                    );
                  })}
                  {activeBands.length < 24 && (
                    <button
                      className="btn-apple-glass"
                      style={{ height: 54, padding: "0 14px", borderRadius: 11, flexShrink: 0 }}
                      onClick={addBand}
                    >
                      <Plus size={14} />
                      <span>Add</span>
                    </button>
                  )}
                </div>
              )}
            </div>
          </div>

          {/* ── RIGHT: Ultra-Clean Apple Studio Mastering Inspector Rail ── */}
          <aside
            className="liquid-glass-smoked hide-scrollbar"
            style={{
              borderRadius: 20,
              padding: "18px 18px 16px",
              overflowY: "auto",
              display: "flex",
              flexDirection: "column",
              gap: 16,
            }}
          >
            {/* 1) Headroom & Preamp */}
            <div style={{ display: "flex", flexDirection: "column", gap: 10 }}>
              <div style={{ display: "flex", alignItems: "center", justifyContent: "space-between" }}>
                <span style={{ fontSize: 10.5, fontWeight: 650, letterSpacing: "0.08em", textTransform: "uppercase", color: "var(--text-tertiary)" }}>
                  {lang === "zh" ? "前置增益与净空" : "Headroom & Preamp"}
                </span>
                <button
                  onClick={handleAutoClipFix}
                  style={{
                    height: 23,
                    padding: "0 10px",
                    borderRadius: 999,
                    border: `1px solid ${isClippingRisk ? "rgba(250,45,72,0.55)" : "rgba(255,255,255,0.16)"}`,
                    background: isClippingRisk ? "var(--rose-soft)" : "rgba(255,255,255,0.06)",
                    color: "#ffffff",
                    fontSize: 10.5,
                    fontWeight: 600,
                    cursor: "pointer",
                  }}
                >
                  Auto Clip-Fix
                </button>
              </div>

              <div style={{ display: "grid", gridTemplateColumns: "1fr 1fr", gap: 8 }}>
                <div style={{ padding: "8px 11px", borderRadius: 12, background: "rgba(255,255,255,0.045)" }}>
                  <div style={{ fontSize: 9.8, letterSpacing: "0.05em", color: "var(--text-tertiary)" }}>HEADROOM</div>
                  <div
                    className="mono"
                    style={{
                      fontSize: 13.5,
                      fontWeight: 650,
                      color: isClippingRisk ? "#fa2d48" : "#30d158",
                      marginTop: 2,
                    }}
                  >
                    {netHeadroomDb >= 0 ? "+" : ""}
                    {netHeadroomDb.toFixed(1)} dB
                  </div>
                </div>
                <div style={{ padding: "8px 11px", borderRadius: 12, background: "rgba(255,255,255,0.045)" }}>
                  <div style={{ fontSize: 9.8, letterSpacing: "0.05em", color: "var(--text-tertiary)" }}>TRUE PEAK</div>
                  <span
                    ref={peakReadoutRef}
                    className="mono"
                    style={{ fontSize: 13.5, fontWeight: 650, color: "#ffffff", display: "block", marginTop: 2 }}
                  >
                    -∞ dBTP
                  </span>
                </div>
              </div>

              <div style={{ display: "flex", alignItems: "center", justifyContent: "space-between", fontSize: 11.8 }}>
                <span style={{ color: "var(--text-secondary)" }}>Output Trim</span>
                <span className="mono" style={{ fontWeight: 600, color: "#ffffff" }}>
                  {dsp.preampDb >= 0 ? "+" : ""}
                  {dsp.preampDb.toFixed(1)} dB
                </span>
              </div>
              <PrecisionFader
                min={-20}
                max={6}
                step={0.1}
                value={dsp.preampDb}
                onChange={(v) => previewLive({ ...dsp, preampDb: Number(v.toFixed(1)) })}
              />
            </div>

            <div style={{ height: 1, background: "rgba(255,255,255,0.07)" }} />

            {/* 2) Selected Band Precision Inspector */}
            {selectedBand && (
              <div style={{ display: "flex", flexDirection: "column", gap: 11 }}>
                <div style={{ display: "flex", alignItems: "center", justifyContent: "space-between" }}>
                  <span style={{ display: "inline-flex", alignItems: "center", gap: 7, fontSize: 10.5, fontWeight: 650, letterSpacing: "0.08em", textTransform: "uppercase", color: "var(--text-tertiary)" }}>
                    <span
                      style={{
                        width: 7,
                        height: 7,
                        borderRadius: 999,
                        background: "#fa2d48",
                        boxShadow: "0 0 8px rgba(250,45,72,0.55)",
                      }}
                    />
                    {lang === "zh" ? `频段 #${safeSelIdx + 1}` : `Band #${safeSelIdx + 1}`}
                  </span>
                  <div style={{ display: "flex", alignItems: "center", gap: 5 }}>
                    <button
                      onClick={() => updateBand(safeSelIdx, { enabled: !selectedBand.enabled })}
                      style={{
                        height: 22,
                        padding: "0 9px",
                        borderRadius: 999,
                        border: "1px solid rgba(255,255,255,0.16)",
                        background: selectedBand.enabled ? "rgba(255,255,255,0.14)" : "transparent",
                        color: selectedBand.enabled ? "#ffffff" : "var(--text-tertiary)",
                        fontSize: 10.2,
                        fontWeight: 600,
                        cursor: "pointer",
                      }}
                    >
                      {selectedBand.enabled ? "ON" : "OFF"}
                    </button>
                    {dsp.mode === "parametric" && activeBands.length > 1 && (
                      <button
                        className="icon-btn"
                        style={{ width: 23, height: 23, color: "var(--text-secondary)" }}
                        onClick={() => deleteBand(safeSelIdx)}
                        title="Delete Band"
                      >
                        <Trash2 size={12.5} />
                      </button>
                    )}
                  </div>
                </div>

                {dsp.mode === "parametric" ? (
                  <>
                    <div
                      style={{
                        display: "grid",
                        gridTemplateColumns: "1fr 1fr 1fr",
                        padding: 3,
                        borderRadius: 10,
                        background: "rgba(255,255,255,0.06)",
                        gap: 2,
                      }}
                    >
                      {(
                        [
                          { id: "peaking", label: "Bell" },
                          { id: "low_shelf", label: "Low Shelf" },
                          { id: "high_shelf", label: "High Shelf" },
                        ] as { id: EqFilterType; label: string }[]
                      ).map((ft) => {
                        const active = selectedBand.filterType === ft.id;
                        return (
                          <button
                            key={ft.id}
                            onClick={() => updateBand(safeSelIdx, { filterType: ft.id })}
                            style={{
                              height: 25,
                              borderRadius: 7,
                              border: "none",
                              background: active ? "#ffffff" : "transparent",
                              color: active ? "#0b0b0e" : "var(--text-secondary)",
                              fontSize: 11,
                              fontWeight: 600,
                              cursor: "pointer",
                              transition: "all 130ms ease",
                            }}
                          >
                            {ft.label}
                          </button>
                        );
                      })}
                    </div>

                    <div>
                      <div style={{ display: "flex", justifyContent: "space-between", fontSize: 11.6, marginBottom: 5 }}>
                        <span style={{ color: "var(--text-secondary)" }}>Frequency</span>
                        <span className="mono" style={{ fontWeight: 600 }}>{formatFreq(selectedBand.freqHz)}</span>
                      </div>
                      <PrecisionFader
                        min={0}
                        max={1}
                        step={0.002}
                        value={freqToNorm(selectedBand.freqHz)}
                        onChange={(v) => updateBand(safeSelIdx, { freqHz: Math.round(normToFreq(v)) }, true)}
                      />
                    </div>

                    <div>
                      <div style={{ display: "flex", justifyContent: "space-between", fontSize: 11.6, marginBottom: 5 }}>
                        <span style={{ color: "var(--text-secondary)" }}>Gain</span>
                        <span className="mono" style={{ fontWeight: 650, color: Math.abs(selectedBand.gainDb) > 0.05 ? "#fa2d48" : "#ffffff" }}>
                          {selectedBand.gainDb >= 0 ? "+" : ""}
                          {selectedBand.gainDb.toFixed(1)} dB
                        </span>
                      </div>
                      <PrecisionFader
                        min={-15}
                        max={15}
                        step={0.1}
                        value={selectedBand.gainDb}
                        onChange={(v) => updateBand(safeSelIdx, { gainDb: Number(v.toFixed(1)) }, true)}
                      />
                    </div>

                    <div>
                      <div style={{ display: "flex", justifyContent: "space-between", fontSize: 11.6, marginBottom: 5 }}>
                        <span style={{ color: "var(--text-secondary)" }}>Q Factor</span>
                        <span className="mono" style={{ fontWeight: 600 }}>{selectedBand.q.toFixed(2)}</span>
                      </div>
                      <PrecisionFader
                        min={0}
                        max={1}
                        step={0.005}
                        value={qToNorm(selectedBand.q)}
                        onChange={(v) => updateBand(safeSelIdx, { q: normToQ(v) }, true)}
                      />
                    </div>
                  </>
                ) : (
                  <>
                    <div>
                      <div style={{ display: "flex", justifyContent: "space-between", fontSize: 11.6, marginBottom: 5 }}>
                        <span style={{ color: "var(--text-secondary)" }}>{formatFreq(selectedBand.freqHz)} Gain</span>
                        <span className="mono" style={{ fontWeight: 650, color: Math.abs(selectedBand.gainDb) > 0.05 ? "#fa2d48" : "#ffffff" }}>
                          {selectedBand.gainDb >= 0 ? "+" : ""}
                          {selectedBand.gainDb.toFixed(1)} dB
                        </span>
                      </div>
                      <PrecisionFader
                        min={-15}
                        max={15}
                        step={0.5}
                        value={selectedBand.gainDb}
                        onChange={(v) => updateBand(safeSelIdx, { gainDb: Number(v.toFixed(1)) }, true)}
                      />
                    </div>

                    <button
                      onClick={handleToggleShelfEnds}
                      style={{
                        height: 31,
                        borderRadius: 10,
                        border: `1px solid ${shelfEndsEnabled ? "rgba(255,255,255,0.28)" : "rgba(255,255,255,0.10)"}`,
                        background: shelfEndsEnabled ? "rgba(255,255,255,0.12)" : "rgba(255,255,255,0.03)",
                        color: shelfEndsEnabled ? "#ffffff" : "var(--text-secondary)",
                        fontSize: 11.5,
                        fontWeight: 600,
                        cursor: "pointer",
                      }}
                    >
                      {lang === "zh" ? "两端搁架滤波 (Shelf Ends)" : "Shelf Ends"} · {shelfEndsEnabled ? "ON" : "OFF"}
                    </button>
                  </>
                )}
              </div>
            )}

            <div style={{ height: 1, background: "rgba(255,255,255,0.07)" }} />

            {/* 3) Output, L/R Balance & Device Binding */}
            <div style={{ display: "flex", flexDirection: "column", gap: 11 }}>
              <div style={{ fontSize: 10.5, fontWeight: 650, letterSpacing: "0.08em", textTransform: "uppercase", color: "var(--text-tertiary)" }}>
                {lang === "zh" ? "声道输出与设备绑定" : "Output & Device Profile"}
              </div>

              <div>
                <div style={{ display: "flex", justifyContent: "space-between", fontSize: 11.6, marginBottom: 5 }}>
                  <span style={{ color: "var(--text-secondary)" }}>L/R Balance</span>
                  <span
                    className="mono"
                    style={{ fontWeight: 600, cursor: "pointer" }}
                    onClick={() => commit({ ...dsp, channelBalance: 0 })}
                    title="Click to center"
                  >
                    {Math.abs(dsp.channelBalance) < 0.03
                      ? "0.0 Center"
                      : dsp.channelBalance < 0
                      ? `${Math.round(dsp.channelBalance * 100)} L`
                      : `+${Math.round(dsp.channelBalance * 100)} R`}
                  </span>
                </div>
                <PrecisionFader
                  min={-1}
                  max={1}
                  step={0.05}
                  value={dsp.channelBalance}
                  onChange={(v) => previewLive({ ...dsp, channelBalance: Number(v.toFixed(2)) })}
                />
              </div>

              <div style={{ display: "grid", gridTemplateColumns: "1fr 1fr", gap: 8 }}>
                <button
                  onClick={() => commit({ ...dsp, monoMix: !dsp.monoMix })}
                  style={{
                    height: 32,
                    borderRadius: 10,
                    border: `1px solid ${dsp.monoMix ? "rgba(250,45,72,0.55)" : "rgba(255,255,255,0.12)"}`,
                    background: dsp.monoMix ? "var(--rose-soft)" : "rgba(255,255,255,0.04)",
                    color: dsp.monoMix ? "#ffffff" : "var(--text-secondary)",
                    fontSize: 11.5,
                    fontWeight: 600,
                    cursor: "pointer",
                  }}
                >
                  Mono {dsp.monoMix ? "ON" : "OFF"}
                </button>
                <button
                  onClick={() => setConsoleTab("crossfeed")}
                  style={{
                    height: 32,
                    borderRadius: 10,
                    border: `1px solid ${dsp.crossfeedEnabled ? "rgba(250,45,72,0.55)" : "rgba(255,255,255,0.12)"}`,
                    background: dsp.crossfeedEnabled ? "var(--rose-soft)" : "rgba(255,255,255,0.04)",
                    color: dsp.crossfeedEnabled ? "#ffffff" : "var(--text-secondary)",
                    fontSize: 11.5,
                    fontWeight: 600,
                    cursor: "pointer",
                    display: "inline-flex",
                    alignItems: "center",
                    justifyContent: "center",
                    gap: 5,
                  }}
                >
                  <Headphones size={12.5} />
                  Crossfeed
                </button>
              </div>

              <button
                onClick={handleToggleDeviceBind}
                style={{
                  height: 34,
                  padding: "0 12px",
                  borderRadius: 10,
                  border: `1px solid ${isDeviceBound ? "rgba(250,45,72,0.55)" : "rgba(255,255,255,0.12)"}`,
                  background: isDeviceBound ? "var(--rose-soft)" : "rgba(255,255,255,0.04)",
                  color: isDeviceBound ? "#ffffff" : "var(--text-secondary)",
                  fontSize: 11.5,
                  fontWeight: 600,
                  cursor: "pointer",
                  display: "flex",
                  alignItems: "center",
                  justifyContent: "center",
                  gap: 7,
                }}
              >
                {isDeviceBound ? <Link2Off size={13} /> : <Link2 size={13} />}
                <span className="truncate">
                  {isDeviceBound
                    ? lang === "zh"
                      ? `已绑定至 ${deviceKey}`
                      : `Bound to ${deviceKey}`
                    : lang === "zh"
                    ? `绑定至当前设备`
                    : `Bind EQ to Device`}
                </span>
              </button>
            </div>
          </aside>
        </div>
      )}

      {/* Save Custom Preset Modal */}
      <AnimatePresence>
        {saveDialogOpen && (
          <motion.div
            className="modal-backdrop"
            initial={{ opacity: 0 }}
            animate={{ opacity: 1 }}
            exit={{ opacity: 0 }}
            onClick={() => setSaveDialogOpen(false)}
          >
            <motion.div
              className="modal-sheet liquid-glass-popover"
              initial={{ opacity: 0, scale: 0.96, y: 8 }}
              animate={{ opacity: 1, scale: 1, y: 0 }}
              exit={{ opacity: 0, scale: 0.97 }}
              style={{ width: 360 }}
              onClick={(e) => e.stopPropagation()}
            >
              <div style={{ fontFamily: "var(--font-display)", fontSize: 16.5, fontWeight: 700, marginBottom: 12 }}>
                {lang === "zh" ? "保存自定义 EQ 预设" : "Save Custom EQ Preset"}
              </div>
              <input
                autoFocus
                className="studio-input"
                value={saveName}
                onChange={(e) => setSaveName(e.target.value)}
                onKeyDown={(e) => e.key === "Enter" && handleSaveCustomPreset()}
                placeholder="e.g. HD650 Harman Target"
                style={{ width: "100%", marginBottom: 14 }}
              />
              <div style={{ display: "flex", justifyContent: "flex-end", gap: 8 }}>
                <button className="btn-apple-glass" onClick={() => setSaveDialogOpen(false)}>
                  {t(lang, "cancel")}
                </button>
                <button className="btn-apple-primary" onClick={handleSaveCustomPreset}>
                  {lang === "zh" ? "保存" : "Save"}
                </button>
              </div>
            </motion.div>
          </motion.div>
        )}
      </AnimatePresence>
    </div>
  );
};
