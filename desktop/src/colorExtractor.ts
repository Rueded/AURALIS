/**
 * 1:1 Port of AURALIS Android v16.1 CoverColorExtractor v2:
 *  - Fixed 96×96 canvas sampling for identical palette across library & fullscreen
 *  - Real monochrome / grayscale detection (< 6% colorful pixels -> Obsidian Graphite / Pearl Silver)
 *  - 36-bin smoothed circular hue histogram selecting up to 3 spaced color peaks (≥ 35°)
 *  - Rich wide-gamut color preservation + tuneAuroraColor() matching AGSL Fluid Aurora
 */

export type RgbTuple = [number, number, number]; // 0..1 normalized

export interface AlbumPalette {
  base: RgbTuple;
  c0: RgbTuple;
  c1: RgbTuple;
  c2: RgbTuple;
  primaryHex: string;
  secondaryHex: string;
  accentHex: string;
  isMonochrome: boolean;
}

const DEFAULT_PALETTE: AlbumPalette = {
  base: [0.16, 0.14, 0.22],
  c0: [0.58, 0.16, 0.26],
  c1: [0.22, 0.18, 0.36],
  c2: [0.76, 0.28, 0.38],
  primaryHex: "#942942",
  secondaryHex: "#382e5c",
  accentHex: "#fa2d48",
  isMonochrome: false,
};

const paletteCache = new Map<string, AlbumPalette>();

function rgbToHsv(r255: number, g255: number, b255: number): [number, number, number] {
  const r = r255 / 255;
  const g = g255 / 255;
  const b = b255 / 255;
  const max = Math.max(r, g, b);
  const min = Math.min(r, g, b);
  const d = max - min;
  let h = 0;
  if (d > 1e-6) {
    if (max === r) h = ((g - b) / d + (g < b ? 6 : 0)) * 60;
    else if (max === g) h = ((b - r) / d + 2) * 60;
    else h = ((r - g) / d + 4) * 60;
  }
  const s = max <= 1e-6 ? 0 : d / max;
  return [h, s, max];
}

function hsvToRgb(hDeg: number, sIn: number, vIn: number): RgbTuple {
  const h = ((hDeg % 360) + 360) % 360;
  const s = Math.max(0, Math.min(1, sIn));
  const v = Math.max(0, Math.min(1, vIn));
  const c = v * s;
  const x = c * (1 - Math.abs(((h / 60) % 2) - 1));
  const m = v - c;
  let r = 0;
  let g = 0;
  let b = 0;
  if (h < 60) {
    r = c;
    g = x;
  } else if (h < 120) {
    r = x;
    g = c;
  } else if (h < 180) {
    g = c;
    b = x;
  } else if (h < 240) {
    g = x;
    b = c;
  } else if (h < 300) {
    r = x;
    b = c;
  } else {
    r = c;
    b = x;
  }
  return [r + m, g + m, b + m];
}

function rgbToHex([r, g, b]: RgbTuple): string {
  const toByte = (v: number) =>
    Math.max(0, Math.min(255, Math.round(v * 255)))
      .toString(16)
      .padStart(2, "0");
  return `#${toByte(r)}${toByte(g)}${toByte(b)}`;
}

/** Exact port of Mobile's tuneAuroraColor(): rich jewel-toned aurora without washing out monochrome covers */
function tuneAuroraColor(rgb: RgbTuple, isMonochrome: boolean, targetValue: number): RgbTuple {
  if (isMonochrome) return rgb;
  const [h, s] = rgbToHsv(rgb[0] * 255, rgb[1] * 255, rgb[2] * 255);
  const sat = Math.max(0.48, Math.min(1.0, s * 1.25));
  const val = Math.max(0.4, Math.min(0.86, targetValue));
  return hsvToRgb(h, sat, val);
}

export function hexToRgbTuple(hex?: string | null): RgbTuple | null {
  if (!hex) return null;
  const cleaned = hex.replace("#", "").trim();
  if (cleaned.length !== 6) return null;
  const n = parseInt(cleaned, 16);
  if (Number.isNaN(n)) return null;
  return [((n >> 16) & 255) / 255, ((n >> 8) & 255) / 255, (n & 255) / 255];
}

export function paletteFromFallbackHex(primaryHex?: string | null, secondaryHex?: string | null): AlbumPalette {
  const p = hexToRgbTuple(primaryHex);
  if (!p) return DEFAULT_PALETTE;
  const s = hexToRgbTuple(secondaryHex) ?? p;
  const [h0, s0] = rgbToHsv(p[0] * 255, p[1] * 255, p[2] * 255);
  const isMono = s0 < 0.08;
  const c2Raw = hsvToRgb(h0 + 18, Math.max(0.42, s0), 0.84);
  return {
    base: tuneAuroraColor(p, isMono, 0.68),
    c0: tuneAuroraColor(p, isMono, 0.78),
    c1: tuneAuroraColor(s, isMono, 0.70),
    c2: tuneAuroraColor(c2Raw, isMono, 0.82),
    primaryHex: rgbToHex(p),
    secondaryHex: rgbToHex(s),
    accentHex: rgbToHex(c2Raw),
    isMonochrome: isMono,
  };
}

function extractFromImageData(data: Uint8ClampedArray, w: number, h: number): AlbumPalette {
  const BINS = 36;
  const binW = new Float64Array(BINS);
  const binS = new Float64Array(BINS);
  const binV = new Float64Array(BINS);
  const binSin = new Float64Array(BINS);
  const binCos = new Float64Array(BINS);

  let rSum = 0;
  let bSum = 0;
  let lumaSum = 0;
  let n = 0;
  let colorfulPixels = 0;

  for (let y = 0; y < h; y++) {
    for (let x = 0; x < w; x++) {
      const idx = (y * w + x) * 4;
      if (data[idx + 3] < 128) continue;
      const r = data[idx];
      const g = data[idx + 1];
      const b = data[idx + 2];
      rSum += r;
      bSum += b;
      lumaSum += (0.2126 * r + 0.7152 * g + 0.0722 * b) / 255;
      n++;

      const [hue, s, v] = rgbToHsv(r, g, b);
      if (v < 0.12 || s < 0.16) continue;
      colorfulPixels++;

      const cx = (x - w / 2) / w;
      const cy = (y - h / 2) / h;
      const centre = 1.0 - 0.55 * Math.min(1.0, Math.hypot(cx, cy) * 1.35);
      const wgt = centre * (0.45 + s * 0.85) * (0.45 + v * 0.55);
      const bin = Math.max(0, Math.min(BINS - 1, Math.floor(hue / (360 / BINS))));
      const rad = (hue * Math.PI) / 180;
      binW[bin] += wgt;
      binS[bin] += s * wgt;
      binV[bin] += v * wgt;
      binSin[bin] += Math.sin(rad) * wgt;
      binCos[bin] += Math.cos(rad) * wgt;
    }
  }

  const score = new Float64Array(BINS);
  let topScore = 0;
  for (let b = 0; b < BINS; b++) {
    const s = binW[(b + BINS - 1) % BINS] * 0.5 + binW[b] + binW[(b + 1) % BINS] * 0.5;
    score[b] = s;
    if (s > topScore) topScore = s;
  }

  interface Peak {
    hue: number;
    sat: number;
    val: number;
  }
  const peaks: Peak[] = [];
  const taken = new Uint8Array(BINS);

  for (let k = 0; k < 3; k++) {
    let best = -1;
    let bestScore = 0;
    for (let b = 0; b < BINS; b++) {
      if (!taken[b] && score[b] > bestScore) {
        bestScore = score[b];
        best = b;
      }
    }
    if (best < 0 || bestScore < topScore * 0.14) break;
    let sinS = 0;
    let cosS = 0;
    let ws = 0;
    let ss = 0;
    let vs = 0;
    for (let d = -1; d <= 1; d++) {
      const b = (best + d + BINS) % BINS;
      sinS += binSin[b];
      cosS += binCos[b];
      ws += binW[b];
      ss += binS[b];
      vs += binV[b];
    }
    if (ws <= 0) break;
    const hue = ((Math.atan2(sinS, cosS) * 180) / Math.PI + 360) % 360;
    peaks.push({ hue, sat: ss / ws, val: vs / ws });
    for (let d = -3; d <= 3; d++) {
      taken[(best + d + BINS) % BINS] = 1;
    }
  }

  const colorfulRatio = n > 0 ? colorfulPixels / n : 0;
  const avgLuma = n > 0 ? lumaSum / n : 0.25;
  const avgWarmth = n > 0 ? (rSum / n - bSum / n) / 255 : 0;
  const isMono = peaks.length === 0 || colorfulRatio < 0.06;

  let primary: RgbTuple;
  let secondary: RgbTuple;
  let tertiary: RgbTuple;

  if (isMono) {
    const subtleHue = avgWarmth > 0.02 ? 34 : 218;
    const subtleSat = Math.abs(avgWarmth) > 0.02 ? 0.08 : 0.07;
    if (avgLuma >= 0.48) {
      primary = hsvToRgb(subtleHue, subtleSat, 0.72);
      secondary = hsvToRgb(subtleHue + 8, subtleSat * 1.15, 0.56);
      tertiary = hsvToRgb(subtleHue - 10, subtleSat * 0.9, 0.84);
    } else {
      primary = hsvToRgb(subtleHue, subtleSat * 1.1, 0.38);
      secondary = hsvToRgb(subtleHue + 10, subtleSat * 1.3, 0.26);
      tertiary = hsvToRgb(subtleHue - 8, subtleSat * 0.85, 0.54);
    }
  } else {
    const p0 = peaks[0];
    const p1 = peaks[1];
    const p2 = peaks[2];

    const richColorOf = (p: Peak, isPrimary = false): RgbTuple => {
      const isBlueViolet = p.hue >= 205 && p.hue <= 280;
      const targetS = Math.max(0.28, Math.min(0.92, p.sat));
      const minV = isPrimary && isBlueViolet ? 0.46 : isPrimary ? 0.38 : isBlueViolet ? 0.36 : 0.3;
      const targetV = Math.max(minV, Math.min(0.88, p.val));
      return hsvToRgb(p.hue, targetS, targetV);
    };

    primary = richColorOf(p0, true);
    if (p1) {
      secondary = richColorOf(p1);
      tertiary = p2
        ? richColorOf(p2)
        : hsvToRgb(
            p0.hue + 14,
            Math.max(0.24, Math.min(0.86, p0.sat * 0.82)),
            Math.max(0.45, Math.min(0.88, p0.val * 1.12))
          );
    } else {
      secondary = hsvToRgb(
        p0.hue + 8,
        Math.max(0.26, Math.min(0.9, p0.sat * 0.92)),
        Math.max(0.24, Math.min(0.72, p0.val * 0.68))
      );
      tertiary = hsvToRgb(
        p0.hue - 8,
        Math.max(0.22, Math.min(0.82, p0.sat * 0.75)),
        Math.max(0.52, Math.min(0.9, p0.val * 1.18))
      );
    }
  }

  return {
    base: tuneAuroraColor(primary, isMono, 0.68),
    c0: tuneAuroraColor(primary, isMono, 0.78),
    c1: tuneAuroraColor(secondary, isMono, 0.70),
    c2: tuneAuroraColor(tertiary, isMono, 0.82),
    primaryHex: rgbToHex(primary),
    secondaryHex: rgbToHex(secondary),
    accentHex: rgbToHex(tertiary),
    isMonochrome: isMono,
  };
}

let samplingCanvas: HTMLCanvasElement | null = null;
let samplingCtx: CanvasRenderingContext2D | null = null;

export async function extractAlbumPalette(
  imageUrl: string | null,
  fallbackPrimary?: string | null,
  fallbackSecondary?: string | null
): Promise<AlbumPalette> {
  if (!imageUrl) {
    return paletteFromFallbackHex(fallbackPrimary, fallbackSecondary);
  }
  const cached = paletteCache.get(imageUrl);
  if (cached) return cached;

  return new Promise((resolve) => {
    const img = new Image();
    img.crossOrigin = "anonymous";
    img.onload = () => {
      try {
        const SIZE = 96;
        if (!samplingCanvas) {
          samplingCanvas = document.createElement("canvas");
          samplingCanvas.width = SIZE;
          samplingCanvas.height = SIZE;
          samplingCtx = samplingCanvas.getContext("2d", { willReadFrequently: true });
        }
        if (!samplingCtx) {
          resolve(paletteFromFallbackHex(fallbackPrimary, fallbackSecondary));
          return;
        }
        samplingCtx.clearRect(0, 0, SIZE, SIZE);
        samplingCtx.drawImage(img, 0, 0, SIZE, SIZE);
        const data = samplingCtx.getImageData(0, 0, SIZE, SIZE).data;
        const pal = extractFromImageData(data, SIZE, SIZE);
        paletteCache.set(imageUrl, pal);
        resolve(pal);
      } catch {
        const fb = paletteFromFallbackHex(fallbackPrimary, fallbackSecondary);
        paletteCache.set(imageUrl, fb);
        resolve(fb);
      }
    };
    img.onerror = () => {
      resolve(paletteFromFallbackHex(fallbackPrimary, fallbackSecondary));
    };
    img.src = imageUrl;
  });
}
