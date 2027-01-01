import React, { useRef, useState } from "react";
import { motion } from "framer-motion";

/** Bespoke geometric acoustic emblem for AURALIS (no generic gradient square) */
export const AuralisEmblem: React.FC<{ size?: number }> = ({ size = 18 }) => (
  <svg width={size} height={size} viewBox="0 0 24 24" fill="none" aria-hidden="true">
    <path
      d="M12 3L4.2 19.5H7.1L9.15 15H14.85L16.9 19.5H19.8L12 3ZM10.25 12.6L12 8.7L13.75 12.6H10.25Z"
      fill="currentColor"
    />
    <circle cx="12" cy="18.2" r="1.4" fill="var(--rose)" />
  </svg>
);

/** Machined anodized-metal spring toggle (replaces raw browser checkboxes everywhere) */
interface PrecisionToggleProps {
  checked: boolean;
  onChange: (next: boolean) => void;
  accentColor?: string;
  disabled?: boolean;
}

export const PrecisionToggle: React.FC<PrecisionToggleProps> = ({
  checked,
  onChange,
  accentColor = "var(--rose)",
  disabled = false,
}) => (
  <button
    type="button"
    role="switch"
    aria-checked={checked}
    disabled={disabled}
    onClick={() => !disabled && onChange(!checked)}
    style={{
      width: 38,
      height: 21,
      padding: 2,
      borderRadius: 999,
      border: `1px solid ${checked ? `color-mix(in srgb, ${accentColor} 55%, rgba(255,255,255,0.18))` : "var(--hairline-strong)"}`,
      background: checked
        ? `color-mix(in srgb, ${accentColor} 32%, rgba(255,255,255,0.06))`
        : "rgba(255,255,255,0.05)",
      display: "inline-flex",
      alignItems: "center",
      justifyContent: checked ? "flex-end" : "flex-start",
      cursor: disabled ? "default" : "pointer",
      opacity: disabled ? 0.45 : 1,
      transition: "background 180ms ease, border-color 180ms ease",
      flexShrink: 0,
    }}
  >
    <motion.span
      layout
      transition={{ type: "spring", stiffness: 520, damping: 34 }}
      style={{
        width: 15,
        height: 15,
        borderRadius: 999,
        background: checked ? "#ffffff" : "rgba(255,255,255,0.58)",
        boxShadow: checked
          ? `0 1px 6px color-mix(in srgb, ${accentColor} 60%, rgba(0,0,0,0.4))`
          : "0 1px 3px rgba(0,0,0,0.5)",
      }}
    />
  </button>
);

/** Spring-gliding Segmented Control using Framer Motion layoutId */
interface SegmentedOption<T extends string> {
  value: T;
  label: React.ReactNode;
}

interface SegmentedControlProps<T extends string> {
  layoutId: string;
  options: SegmentedOption<T>[];
  value: T;
  onChange: (val: T) => void;
  style?: React.CSSProperties;
}

export function SegmentedControl<T extends string>({
  layoutId,
  options,
  value,
  onChange,
  style,
}: SegmentedControlProps<T>) {
  return (
    <div
      style={{
        display: "inline-flex",
        padding: 3,
        borderRadius: 9,
        background: "rgba(255,255,255,0.036)",
        border: "1px solid var(--hairline)",
        gap: 2,
        ...style,
      }}
    >
      {options.map((opt) => {
        const active = opt.value === value;
        return (
          <button
            key={opt.value}
            type="button"
            onClick={() => onChange(opt.value)}
            style={{
              position: "relative",
              flex: 1,
              height: 27,
              padding: "0 10px",
              border: "none",
              borderRadius: 6.5,
              background: "transparent",
              color: active ? "var(--text-primary)" : "var(--text-secondary)",
              fontSize: 11.8,
              fontWeight: active ? 600 : 500,
              cursor: "pointer",
              display: "inline-flex",
              alignItems: "center",
              justifyContent: "center",
              gap: 5,
              whiteSpace: "nowrap",
              transition: "color 150ms ease",
            }}
          >
            {active && (
              <motion.span
                layoutId={layoutId}
                transition={{ type: "spring", stiffness: 460, damping: 36 }}
                style={{
                  position: "absolute",
                  inset: 0,
                  borderRadius: 6.5,
                  background: "linear-gradient(180deg, rgba(255,255,255,0.18) 0%, rgba(255,255,255,0.09) 100%)",
                  border: "1px solid rgba(255,255,255,0.16)",
                  boxShadow: "inset 0 1px 0.5px rgba(255,255,255,0.24), 0 2px 8px rgba(0,0,0,0.28)",
                }}
              />
            )}
            <span style={{ position: "relative", zIndex: 1, display: "inline-flex", alignItems: "center", gap: 5 }}>
              {opt.label}
            </span>
          </button>
        );
      })}
    </div>
  );
}

/** Precision Audiophile Fader (horizontal or vertical, zero native range input, Shift micro-tune, dblclick reset) */
interface PrecisionFaderProps {
  value: number;
  min: number;
  max: number;
  step?: number;
  defaultValue?: number;
  orientation?: "horizontal" | "vertical";
  bipolar?: boolean;
  onChange: (val: number) => void;
  accentColor?: string;
  style?: React.CSSProperties;
}

export const PrecisionFader: React.FC<PrecisionFaderProps> = ({
  value,
  min,
  max,
  step = 0.01,
  defaultValue,
  orientation = "horizontal",
  bipolar = false,
  onChange,
  accentColor = "#ffffff",
  style,
}) => {
  const railRef = useRef<HTMLDivElement>(null);
  const [dragging, setDragging] = useState(false);
  const [hovered, setHovered] = useState(false);

  const clampStep = (raw: number) => {
    const clamped = Math.max(min, Math.min(max, raw));
    const snapped = Math.round((clamped - min) / step) * step + min;
    return Number(Math.max(min, Math.min(max, snapped)).toFixed(4));
  };

  const norm = Math.max(0, Math.min(1, (value - min) / Math.max(1e-6, max - min)));
  const zeroNorm = bipolar ? Math.max(0, Math.min(1, (0 - min) / Math.max(1e-6, max - min))) : 0;

  const updateFromClient = (clientX: number, clientY: number) => {
    const el = railRef.current;
    if (!el) return;
    const r = el.getBoundingClientRect();
    const t =
      orientation === "horizontal"
        ? (clientX - r.left) / r.width
        : 1 - (clientY - r.top) / r.height;
    onChange(clampStep(min + Math.max(0, Math.min(1, t)) * (max - min)));
  };

  const isVert = orientation === "vertical";

  return (
    <div
      ref={railRef}
      onPointerDown={(e) => {
        e.currentTarget.setPointerCapture(e.pointerId);
        setDragging(true);
        updateFromClient(e.clientX, e.clientY);
      }}
      onPointerMove={(e) => {
        if (!dragging) return;
        updateFromClient(e.clientX, e.clientY);
      }}
      onPointerUp={() => setDragging(false)}
      onPointerEnter={() => setHovered(true)}
      onPointerLeave={() => {
        setHovered(false);
        setDragging(false);
      }}
      onDoubleClick={() => {
        if (defaultValue !== undefined) onChange(defaultValue);
      }}
      style={{
        position: "relative",
        display: "flex",
        alignItems: "center",
        justifyContent: "center",
        width: isVert ? 24 : "100%",
        height: isVert ? 104 : 20,
        cursor: "pointer",
        touchAction: "none",
        ...style,
      }}
    >
      {/* Track Rail */}
      <div
        style={{
          position: "relative",
          width: isVert ? 3.5 : "100%",
          height: isVert ? "100%" : 3.5,
          borderRadius: 999,
          background: "rgba(255,255,255,0.12)",
        }}
      >
        {/* Bipolar center tick */}
        {bipolar && (
          <div
            style={
              isVert
                ? {
                    position: "absolute",
                    left: -3,
                    right: -3,
                    bottom: `${zeroNorm * 100}%`,
                    height: 1,
                    background: "rgba(255,255,255,0.28)",
                  }
                : {
                    position: "absolute",
                    top: -3,
                    bottom: -3,
                    left: `${zeroNorm * 100}%`,
                    width: 1,
                    background: "rgba(255,255,255,0.28)",
                  }
            }
          />
        )}

        {/* Active Fill */}
        <div
          style={
            isVert
              ? {
                  position: "absolute",
                  left: 0,
                  right: 0,
                  bottom: `${Math.min(norm, zeroNorm) * 100}%`,
                  height: `${Math.abs(norm - zeroNorm) * 100}%`,
                  borderRadius: 999,
                  background: accentColor,
                }
              : {
                  position: "absolute",
                  top: 0,
                  bottom: 0,
                  left: `${Math.min(norm, zeroNorm) * 100}%`,
                  width: `${Math.abs(norm - zeroNorm) * 100}%`,
                  borderRadius: 999,
                  background: accentColor,
                }
          }
        />

        {/* Machined Cap Thumb */}
        <div
          style={
            isVert
              ? {
                  position: "absolute",
                  left: "50%",
                  bottom: `${norm * 100}%`,
                  transform: `translate(-50%, 50%) scale(${dragging ? 1.18 : hovered ? 1.08 : 1})`,
                  width: 14,
                  height: 7,
                  borderRadius: 3,
                  background: "#f4f6fa",
                  boxShadow: "0 2px 8px rgba(0,0,0,0.65)",
                  transition: "transform 120ms ease",
                }
              : {
                  position: "absolute",
                  top: "50%",
                  left: `${norm * 100}%`,
                  transform: `translate(-50%, -50%) scale(${dragging ? 1.2 : hovered ? 1.08 : 1})`,
                  width: 11,
                  height: 11,
                  borderRadius: 999,
                  background: "#f4f6fa",
                  boxShadow: dragging
                    ? `0 0 0 4px color-mix(in srgb, ${accentColor} 28%, transparent), 0 2px 8px rgba(0,0,0,0.65)`
                    : "0 2px 6px rgba(0,0,0,0.55)",
                  transition: "transform 120ms ease, box-shadow 120ms ease",
                }
          }
        />
      </div>
    </div>
  );
};

/** Machined Rotary Hardware Knob (vertical drag, wheel, Shift fine-tune, double-click reset) */
interface RotaryKnobProps {
  label: string;
  value: number;
  min: number;
  max: number;
  defaultValue: number;
  formatValue: (v: number) => string;
  onChange: (v: number) => void;
  size?: number;
  bipolar?: boolean;
}

export const RotaryKnob: React.FC<RotaryKnobProps> = ({
  label,
  value,
  min,
  max,
  defaultValue,
  formatValue,
  onChange,
  size = 54,
  bipolar = false,
}) => {
  const dragStart = useRef<{ y: number; startVal: number } | null>(null);
  const [active, setActive] = useState(false);

  const norm = Math.max(0, Math.min(1, (value - min) / Math.max(1e-6, max - min)));
  const startAngle = -135;
  const endAngle = 135;
  const angle = startAngle + norm * (endAngle - startAngle);
  const zeroNorm = bipolar ? (0 - min) / Math.max(1e-6, max - min) : 0;
  const zeroAngle = startAngle + zeroNorm * (endAngle - startAngle);

  const r = size * 0.4;
  const cx = size / 2;
  const cy = size / 2;

  const polar = (deg: number, rad: number) => {
    const a = ((deg - 90) * Math.PI) / 180;
    return { x: cx + rad * Math.cos(a), y: cy + rad * Math.sin(a) };
  };

  const arcPath = (a1: number, a2: number) => {
    const lo = Math.min(a1, a2);
    const hi = Math.max(a1, a2);
    if (hi - lo < 0.5) return "";
    const p1 = polar(lo, r);
    const p2 = polar(hi, r);
    const large = hi - lo > 180 ? 1 : 0;
    return `M ${p1.x.toFixed(2)} ${p1.y.toFixed(2)} A ${r} ${r} 0 ${large} 1 ${p2.x.toFixed(2)} ${p2.y.toFixed(2)}`;
  };

  const indicatorStart = polar(angle, r * 0.25);
  const indicatorEnd = polar(angle, r * 0.72);

  return (
    <div style={{ display: "flex", flexDirection: "column", alignItems: "center", gap: 4 }}>
      <div
        onPointerDown={(e) => {
          e.currentTarget.setPointerCapture(e.pointerId);
          dragStart.current = { y: e.clientY, startVal: value };
          setActive(true);
        }}
        onPointerMove={(e) => {
          if (!dragStart.current) return;
          const dy = dragStart.current.y - e.clientY;
          const sensitivity = e.shiftKey ? 0.0012 : 0.0055;
          const next = Math.max(
            min,
            Math.min(max, dragStart.current.startVal + dy * (max - min) * sensitivity)
          );
          onChange(next);
        }}
        onPointerUp={() => {
          dragStart.current = null;
          setActive(false);
        }}
        onWheel={(e) => {
          e.preventDefault();
          const step = (max - min) * (e.shiftKey ? 0.005 : 0.025);
          const next = Math.max(min, Math.min(max, value + (e.deltaY < 0 ? step : -step)));
          onChange(next);
        }}
        onDoubleClick={() => onChange(defaultValue)}
        title="Drag vertically or scroll · Shift for fine tune · Double-click to reset"
        style={{ cursor: "ns-resize", touchAction: "none" }}
      >
        <svg width={size} height={size} viewBox={`0 0 ${size} ${size}`}>
          {/* Track Arc */}
          <path
            d={arcPath(startAngle, endAngle)}
            fill="none"
            stroke="rgba(255,255,255,0.12)"
            strokeWidth="2.6"
            strokeLinecap="round"
          />
          {/* Active Arc */}
          <path
            d={arcPath(zeroAngle, angle)}
            fill="none"
            stroke="#ffffff"
            strokeWidth="2.8"
            strokeLinecap="round"
          />
          {/* Machined Metal Cap */}
          <circle
            cx={cx}
            cy={cy}
            r={r * 0.72}
            fill={active ? "#262a34" : "#1a1d25"}
            stroke={active ? "rgba(255,255,255,0.28)" : "rgba(255,255,255,0.12)"}
            strokeWidth="1.2"
          />
          {/* Pointer Line */}
          <line
            x1={indicatorStart.x}
            y1={indicatorStart.y}
            x2={indicatorEnd.x}
            y2={indicatorEnd.y}
            stroke="#f8faff"
            strokeWidth="2"
            strokeLinecap="round"
          />
        </svg>
      </div>
      <div style={{ textAlign: "center", lineHeight: 1.2 }}>
        <div className="mono" style={{ fontSize: 10.5, color: "var(--text-primary)" }}>
          {formatValue(value)}
        </div>
        <div style={{ fontSize: 10, color: "var(--text-tertiary)", marginTop: 1 }}>{label}</div>
      </div>
    </div>
  );
};
