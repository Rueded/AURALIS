import { useEffect, useState } from "react";
import type { SpectrumFrame } from "./types";

/**
 * Zero-rerender High-Frequency Telemetry Store
 * Keeps 120ms position updates and 45ms FFT spectrum frames OUT of the root App tree
 * so scrolling 1,000+ songs stays silky 60–120fps without re-rendering the entire DOM.
 */

export interface ClockState {
  positionMs: number;
  durationMs: number;
  waveformPeaks: number[];
}

const SENS_STORAGE_KEY = "auralis_reactive_sensitivity";

function loadInitialSensitivity(): number {
  try {
    const raw = localStorage.getItem(SENS_STORAGE_KEY);
    if (raw) {
      const n = parseFloat(raw);
      if (Number.isFinite(n)) return Math.max(0.5, Math.min(3.0, n));
    }
  } catch {
    // ignore
  }
  return 1.5; // Exact Mobile default: 1.5x
}

class TelemetryStore {
  clock: ClockState = { positionMs: 0, durationMs: 0, waveformPeaks: [] };
  spectrum: SpectrumFrame | null = null;
  /** Velvety audio energy 0..1 (1:1 Mobile ReactiveBackground.kt uSmooth — ZERO strobing!) */
  smoothEnergy = 0;
  /** User-configurable reactive sensitivity 0.5x..3.0x (default 1.5x, exact Mobile spec) */
  sensitivity = loadInitialSensitivity();

  private clockListeners = new Set<() => void>();
  private spectrumListeners = new Set<() => void>();
  private sensListeners = new Set<() => void>();

  setSensitivity(val: number) {
    const clamped = Math.max(0.5, Math.min(3.0, Math.round(val * 10) / 10));
    this.sensitivity = clamped;
    try {
      localStorage.setItem(SENS_STORAGE_KEY, String(clamped));
    } catch {
      // ignore
    }
    this.sensListeners.forEach((fn) => fn());
  }

  subscribeSensitivity(fn: () => void): () => void {
    this.sensListeners.add(fn);
    return () => this.sensListeners.delete(fn);
  }

  updateClock(positionMs: number, durationMs: number, waveformPeaks: number[]) {
    const prev = this.clock;
    if (
      prev.positionMs === positionMs &&
      prev.durationMs === durationMs &&
      prev.waveformPeaks.length === waveformPeaks.length
    ) {
      return;
    }
    this.clock = { positionMs, durationMs, waveformPeaks };
    this.clockListeners.forEach((fn) => fn());
  }

  updateSpectrum(frame: SpectrumFrame | null) {
    this.spectrum = frame;
    if (frame && frame.isPlaying && frame.postBins.length > 0) {
      const bins = frame.postBins;
      const n = bins.length;
      const bassEnd = Math.max(4, Math.floor(n * 0.14));
      let bass = 0;
      for (let i = 0; i < bassEnd; i++) bass += bins[i];
      bass /= bassEnd;

      const midEnd = Math.max(bassEnd + 4, Math.floor(n * 0.55));
      let mid = 0;
      for (let i = bassEnd; i < midEnd; i++) mid += bins[i];
      mid /= Math.max(1, midEnd - bassEnd);

      let treble = 0;
      const trebleCount = Math.max(1, n - midEnd);
      for (let i = midEnd; i < n; i++) treble += bins[i];
      treble /= trebleCount;

      // Mobile ReactiveBackground.kt weighted energy (60% bass, 30% mid, 10% treble)
      // Shaped gently with pow(1.8) so quiet sections sit low and loud passages glide smoothly
      const raw = Math.min(1, Math.pow(bass * 0.6 + mid * 0.3 + treble * 0.1, 1.8) * 1.15);
      const scaled = Math.min(1, raw * (this.sensitivity / 1.5));

      // Exact Mobile velvety inertia: slow smooth attack (0.12) + ultra-silky release (0.04) -> ZERO flicker!
      this.smoothEnergy +=
        (scaled > this.smoothEnergy ? 0.12 : 0.04) * (scaled - this.smoothEnergy);
      if (this.smoothEnergy < 0.002) this.smoothEnergy = 0;
    } else {
      this.smoothEnergy *= 0.92;
      if (this.smoothEnergy < 0.003) this.smoothEnergy = 0;
    }
    this.spectrumListeners.forEach((fn) => fn());
  }

  subscribeClock(fn: () => void): () => void {
    this.clockListeners.add(fn);
    return () => this.clockListeners.delete(fn);
  }

  subscribeSpectrum(fn: () => void): () => void {
    this.spectrumListeners.add(fn);
    return () => this.spectrumListeners.delete(fn);
  }
}

export const telemetryStore = new TelemetryStore();

export function usePlaybackClock(): ClockState {
  const [clock, setClock] = useState<ClockState>(telemetryStore.clock);
  useEffect(() => {
    setClock(telemetryStore.clock);
    return telemetryStore.subscribeClock(() => setClock(telemetryStore.clock));
  }, []);
  return clock;
}

export function useLiveSpectrum(enabled: boolean): SpectrumFrame | null {
  const [spec, setSpec] = useState<SpectrumFrame | null>(enabled ? telemetryStore.spectrum : null);
  useEffect(() => {
    if (!enabled) {
      setSpec(null);
      return;
    }
    setSpec(telemetryStore.spectrum);
    return telemetryStore.subscribeSpectrum(() => setSpec(telemetryStore.spectrum));
  }, [enabled]);
  return spec;
}

export function useReactiveSensitivity(): [number, (v: number) => void] {
  const [sens, setSens] = useState<number>(telemetryStore.sensitivity);
  useEffect(() => {
    return telemetryStore.subscribeSensitivity(() => setSens(telemetryStore.sensitivity));
  }, []);
  return [sens, (v: number) => telemetryStore.setSensitivity(v)];
}
