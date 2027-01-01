import React, { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { AnimatePresence, MotionConfig, motion } from "framer-motion";
import {
  Activity,
  ArrowDown,
  ArrowUp,
  ArrowUpDown,
  Check,
  ChevronLeft,
  ChevronRight,
  Compass,
  Disc3,
  ExternalLink,
  Folder,
  FolderPlus,
  Headphones,
  Heart,
  ListMusic,
  ListPlus,
  Mic2,
  Minus,
  Music,
  PanelLeft,
  Pause,
  Play,
  Plus,
  Radio,
  RefreshCw,
  Repeat,
  Repeat1,
  Search,
  Settings,
  Shuffle,
  SkipBack,
  SkipForward,
  Sliders,
  Speaker,
  Square,
  Trash2,
  Upload,
  User,
  Volume2,
  VolumeX,
  X,
} from "lucide-react";
import {
  AUDIO_QUALITY_TIERS,
  api,
  coverUrl,
  getAudioQualityTier,
  isHiRes,
  isLossless,
  type AudioLevelId,
} from "./api";
import {
  AlbumPalette,
  extractAlbumPalette,
  paletteFromFallbackHex,
} from "./colorExtractor";
import { AudioEngineSettingsPanel } from "./components/AudioEngineSettingsPanel";
import { ConnectView } from "./components/ConnectView";
import { DspStudioView } from "./components/DspStudioView";
import { FluidAuroraCanvas } from "./components/FluidAuroraCanvas";
import { FullscreenStage } from "./components/FullscreenStage";
import {
  AuralisEmblem,
  PrecisionFader,
  SegmentedControl,
} from "./components/HardwareControls";
import { OutputModal } from "./components/OutputModal";
import { Seekbar } from "./components/Seekbar";
import { SpekModal } from "./components/SpekModal";
import { TrackListView } from "./components/TrackListView";
import {
  VirtualizedAlbumGrid,
  VirtualizedArtistGrid,
  VirtualizedQueueList,
} from "./components/VirtualizedGrids";
import { Lang, t } from "./i18n";
import { telemetryStore, usePlaybackClock, useReactiveSensitivity } from "./playbackStore";
import type {
  AudioOutputDevice,
  ConnectOverview,
  DspConfig,
  LyricsResult,
  NavSection,
  PlaybackSnapshot,
  Playlist,
  ScanProgressPayload,
  Track,
} from "./types";

type SortKey = "date" | "title" | "artist" | "album" | "quality" | "plays" | "duration";

const SORT_LABELS: Record<SortKey, { en: string; zh: string }> = {
  date: { en: "Date Added", zh: "添加时间" },
  title: { en: "Title", zh: "歌曲名称" },
  artist: { en: "Artist", zh: "歌手" },
  album: { en: "Album", zh: "专辑" },
  quality: { en: "Audio Quality", zh: "音质规格" },
  plays: { en: "Most Played", zh: "播放次数" },
  duration: { en: "Duration", zh: "时长" },
};

interface ContextMenuState {
  x: number;
  y: number;
  track: Track;
}

/** Isolated Dock Seekbar — subscribes to 120ms clock updates WITHOUT re-rendering App! */
const DockSeekbar: React.FC<{
  styleMode: "waveform" | "fft" | "minimal";
  accentColor: string;
  onSeek: (ms: number) => void;
}> = React.memo(({ styleMode, accentColor, onSeek }) => {
  const clock = usePlaybackClock();
  return (
    <Seekbar
      positionMs={clock.positionMs}
      durationMs={clock.durationMs}
      styleMode={styleMode}
      waveformPeaks={clock.waveformPeaks}
      accentColor={accentColor}
      onSeek={onSeek}
    />
  );
});

/** Isolated Inspector Lyrics Pane — subscribes to 120ms clock ONLY when open! */
const InspectorLyricsPane: React.FC<{
  hasTrack: boolean;
  lyrics: LyricsResult | null;
  lang: Lang;
  onSeek: (ms: number) => void;
}> = React.memo(({ hasTrack, lyrics, lang, onSeek }) => {
  const clock = usePlaybackClock();
  const activeRef = useRef<HTMLDivElement>(null);

  const activeLyricIdx = useMemo(() => {
    if (!lyrics || !lyrics.synced) return -1;
    let idx = -1;
    for (let i = 0; i < lyrics.lines.length; i++) {
      if (lyrics.lines[i].timeMs <= clock.positionMs + 180) idx = i;
      else break;
    }
    return idx;
  }, [lyrics, clock.positionMs]);

  useEffect(() => {
    activeRef.current?.scrollIntoView({ behavior: "smooth", block: "center" });
  }, [activeLyricIdx]);

  return (
    <div className="hide-scrollbar" style={{ flex: 1, overflowY: "auto", padding: "4px 2px" }}>
      {!hasTrack ? (
        <div style={{ textAlign: "center", color: "var(--text-tertiary)", marginTop: 90, fontSize: 12.5 }}>
          Select a track to display lyrics
        </div>
      ) : !lyrics || lyrics.lines.length === 0 ? (
        <div style={{ textAlign: "center", color: "var(--text-tertiary)", marginTop: 90, padding: "0 18px" }}>
          <Mic2 size={26} style={{ opacity: 0.25, marginBottom: 10 }} />
          <div style={{ fontSize: 12.5 }}>{t(lang, "noLyrics")}</div>
        </div>
      ) : (
        <div style={{ display: "flex", flexDirection: "column", gap: 5, paddingBottom: 120 }}>
          {lyrics.lines.map((line, i) => {
            const isActive = lyrics.synced && i === activeLyricIdx;
            const isPast = lyrics.synced && activeLyricIdx >= 0 && i < activeLyricIdx;
            const cls = !lyrics.synced ? "plain" : isActive ? "active" : isPast ? "past" : "upcoming";
            return (
              <div
                key={`${line.timeMs}-${i}`}
                ref={isActive ? activeRef : null}
                className={`lyric-line ${cls}`}
                onClick={() => lyrics.synced && onSeek(line.timeMs)}
              >
                <div style={{ fontSize: isActive ? 16 : 14, fontWeight: isActive ? 700 : 500 }}>
                  {line.text}
                </div>
                {line.translation && (
                  <div style={{ fontSize: 12, color: "var(--text-secondary)", marginTop: 2 }}>
                    {line.translation}
                  </div>
                )}
              </div>
            );
          })}
        </div>
      )}
    </div>
  );
});

function hasStructuralPlaybackChange(a: PlaybackSnapshot | null, b: PlaybackSnapshot): boolean {
  if (!a) return true;
  return (
    a.isPlaying !== b.isPlaying ||
    a.currentTrack?.id !== b.currentTrack?.id ||
    a.currentTrack?.isFavorite !== b.currentTrack?.isFavorite ||
    a.queueIndex !== b.queueIndex ||
    a.queueSize !== b.queueSize ||
    Math.abs(a.volume - b.volume) > 0.002 ||
    a.muted !== b.muted ||
    a.shuffle !== b.shuffle ||
    a.repeatMode !== b.repeatMode ||
    a.exclusiveMode !== b.exclusiveMode ||
    a.selectedDeviceId !== b.selectedDeviceId ||
    a.signalPath.outputDevice !== b.signalPath.outputDevice ||
    a.signalPath.outputSampleRate !== b.signalPath.outputSampleRate ||
    a.signalPath.dspStage !== b.signalPath.dspStage ||
    a.signalPath.isBitPerfect !== b.signalPath.isBitPerfect ||
    a.abLoopAMs !== b.abLoopAMs ||
    a.abLoopBMs !== b.abLoopBMs ||
    a.sleepTimerRemainingSec !== b.sleepTimerRemainingSec
  );
}

export default function App() {
  const [tracks, setTracks] = useState<Track[]>([]);
  const [playlists, setPlaylists] = useState<Playlist[]>([]);
  const [musicFolders, setMusicFolders] = useState<string[]>([]);
  const [playback, setPlayback] = useState<PlaybackSnapshot | null>(null);
  const [queue, setQueue] = useState<Track[]>([]);
  const [dsp, setDsp] = useState<DspConfig | null>(null);
  const [devices, setDevices] = useState<AudioOutputDevice[]>([]);
  const [connect, setConnect] = useState<ConnectOverview | null>(null);
  const [lyrics, setLyrics] = useState<LyricsResult | null>(null);
  const [albumPalette, setAlbumPalette] = useState<AlbumPalette>(() => paletteFromFallbackHex());

  const [nav, setNav] = useState<NavSection>("songs");
  const [sidebarCollapsed, setSidebarCollapsed] = useState(false);
  const [inspectorOpen, setInspectorOpen] = useState(false);
  const [inspectorTab, setInspectorTab] = useState<"lyrics" | "queue">("lyrics");
  const [fullscreen, setFullscreen] = useState(false);
  const [outputModalOpen, setOutputModalOpen] = useState(false);
  const [spekTrack, setSpekTrack] = useState<Track | null>(null);
  const [seekbarStyle, setSeekbarStyle] = useState<"waveform" | "fft" | "minimal">("waveform");
  const [visualMode, setVisualMode] = useState<"cover" | "vinyl">("cover");
  const [lang, setLang] = useState<Lang>("en");
  const [reactiveSens, setReactiveSens] = useReactiveSensitivity();

  // Unified Sort & Filter State
  const [searchQuery, setSearchQuery] = useState("");
  const [sortFilterOpen, setSortFilterOpen] = useState(false);
  const [qualityFilter, setQualityFilter] = useState<"all" | "hires" | "lossless" | AudioLevelId>("all");
  const [sortKey, setSortKey] = useState<SortKey>("date");
  const [sortAsc, setSortAsc] = useState(false);

  const [selectedAlbum, setSelectedAlbum] = useState<string | null>(null);
  const [selectedArtist, setSelectedArtist] = useState<string | null>(null);
  const [trackDirection, setTrackDirection] = useState<number>(1);

  // Live Scan & Drag-Drop
  const [scanning, setScanning] = useState(false);
  const [scanProgress, setScanProgress] = useState<ScanProgressPayload | null>(null);
  const [dragOver, setDragOver] = useState(false);

  // Popups
  const [creatingPlaylist, setCreatingPlaylist] = useState(false);
  const [newPlaylistName, setNewPlaylistName] = useState("");
  const [deviceNameDraft, setDeviceNameDraft] = useState("");
  const [toastMsg, setToastMsg] = useState<string | null>(null);
  const [ctxMenu, setCtxMenu] = useState<ContextMenuState | null>(null);

  const searchInputRef = useRef<HTMLInputElement>(null);
  const mainStageRef = useRef<HTMLElement>(null);
  const lastLyricsTrackId = useRef<string>("");
  const prevNavRef = useRef<NavSection>("songs");

  const navigateTo = useCallback(
    (next: NavSection) => {
      if (next === "dsp" && nav !== "dsp") {
        prevNavRef.current = nav;
      }
      setNav(next);
    },
    [nav]
  );

  const showToast = useCallback((msg: string) => {
    setToastMsg(msg);
    setTimeout(() => {
      setToastMsg((cur) => (cur === msg ? null : cur));
    }, 2800);
  }, []);

  // ── Bootstrap ──
  const loadBootstrap = useCallback(async () => {
    try {
      const boot = await api.getBootstrap();
      setTracks(boot.tracks);
      setPlaylists(boot.playlists);
      setMusicFolders(boot.musicFolders);
      setPlayback(boot.playback);
      telemetryStore.updateClock(
        boot.playback.positionMs,
        boot.playback.durationMs,
        boot.playback.waveformPeaks
      );
      setDsp(boot.dsp);
      setDevices(boot.outputDevices);
      setConnect(boot.connect);
      setDeviceNameDraft(boot.connect.deviceName);
      setSeekbarStyle(boot.seekbarStyle);
      setVisualMode(boot.playerVisualMode);
      setLang(boot.language === "zh" ? "zh" : "en");
      setQueue(await api.getQueue());

      if (boot.tracks.length === 0 && boot.musicFolders.length > 0) {
        setScanning(true);
        try {
          const scanned = await api.scanLibrary();
          setTracks(scanned);
          setQueue(await api.getQueue());
        } finally {
          setScanning(false);
        }
      }
    } catch (e) {
      console.error("Bootstrap error:", e);
    }
  }, []);

  useEffect(() => {
    loadBootstrap();
  }, [loadBootstrap]);

  // ── Rust Live Scan Progress, Folder Watcher & Drag-Drop ──
  useEffect(() => {
    let unlistenScan: (() => void) | null = null;
    let unlistenLib: (() => void) | null = null;
    let unlistenDrop: (() => void) | null = null;

    api
      .onScanProgress((p) => setScanProgress(p.phase === "done" ? null : p))
      .then((u) => {
        unlistenScan = u;
      })
      .catch(() => {});

    api
      .onLibraryUpdated((nextTracks) => {
        setTracks(nextTracks);
        showToast(`Library synced · ${nextTracks.length} tracks`);
      })
      .then((u) => {
        unlistenLib = u;
      })
      .catch(() => {});

    api
      .onDragDropFiles(async (ev) => {
        if (ev.type === "over") setDragOver(true);
        else if (ev.type === "leave") setDragOver(false);
        else if (ev.type === "drop") {
          setDragOver(false);
          if (ev.paths.length > 0) {
            setScanning(true);
            try {
              const scanned = await api.scanLibrary(ev.paths);
              setTracks(scanned);
              setMusicFolders((prev) => Array.from(new Set([...prev, ...ev.paths])));
              setQueue(await api.getQueue());
              showToast(`Imported · ${scanned.length} tracks`);
            } catch (err) {
              showToast(`Import failed: ${String(err)}`);
            } finally {
              setScanning(false);
              setScanProgress(null);
            }
          }
        }
      })
      .then((u) => {
        unlistenDrop = u;
      })
      .catch(() => {});

    return () => {
      unlistenScan?.();
      unlistenLib?.();
      unlistenDrop?.();
    };
  }, [showToast]);

  // ── True Mobile CoverColorExtractor Palette for WebGL Fluid Aurora ──
  const curTrackArtUrl = coverUrl(playback?.currentTrack?.coverPath);
  useEffect(() => {
    let cancelled = false;
    const tCur = playback?.currentTrack;
    extractAlbumPalette(curTrackArtUrl, tCur?.accentHex, tCur?.accentSecondaryHex).then((pal) => {
      if (cancelled) return;
      setAlbumPalette(pal);
      const root = document.documentElement;
      root.style.setProperty("--art-tint-1", pal.primaryHex);
      root.style.setProperty("--art-tint-2", pal.secondaryHex);
    });
    return () => {
      cancelled = true;
    };
  }, [curTrackArtUrl, playback?.currentTrack?.accentHex, playback?.currentTrack?.accentSecondaryHex]);

  // ── Zero-Rerender Playback Telemetry (120ms -> telemetryStore; App ONLY updates on state changes!) ──
  useEffect(() => {
    const timer = setInterval(async () => {
      if (document.hidden) return;
      try {
        const snap = await api.getPlaybackSnapshot();
        telemetryStore.updateClock(snap.positionMs, snap.durationMs, snap.waveformPeaks);
        setPlayback((prev) => (hasStructuralPlaybackChange(prev, snap) ? snap : prev));
      } catch {
        // ignore
      }
    }, 120);
    return () => clearInterval(timer);
  }, []);

  // ── Zero-Rerender Live 60fps FFT Spectrum (drives WebGL Aurora, RhythmBar & DSP Canvas!) ──
  const isPlayingNow = Boolean(playback?.isPlaying);
  useEffect(() => {
    if (!isPlayingNow && nav !== "dsp") {
      telemetryStore.updateSpectrum(null);
      return;
    }
    const intervalMs = nav === "dsp" || seekbarStyle === "fft" || fullscreen ? 18 : 45;
    let inFlight = false;
    const timer = setInterval(async () => {
      if (document.hidden || inFlight) return;
      inFlight = true;
      try {
        telemetryStore.updateSpectrum(await api.getSpectrumFrame());
      } catch {
        // ignore
      } finally {
        inFlight = false;
      }
    }, intervalMs);
    return () => clearInterval(timer);
  }, [isPlayingNow, nav, seekbarStyle, fullscreen]);

  // ── Connect Overview (3s) ──
  const refreshConnect = useCallback(async () => {
    try {
      setConnect(await api.getConnectOverview());
    } catch {
      // ignore
    }
  }, []);

  useEffect(() => {
    const timer = setInterval(refreshConnect, 3000);
    return () => clearInterval(timer);
  }, [refreshConnect]);

  // ── Auto-Switch Device-Bound EQ Profile when Audio Output Device Changes ──
  const activeOutputName = playback?.signalPath?.outputDevice || "";
  const lastBoundDeviceRef = useRef<string>("");
  useEffect(() => {
    if (!activeOutputName || activeOutputName === lastBoundDeviceRef.current) return;
    lastBoundDeviceRef.current = activeOutputName;
    try {
      const raw = localStorage.getItem("auralis_device_eq_profiles_v1");
      if (!raw) return;
      const map = JSON.parse(raw) as Record<string, DspConfig>;
      const bound = map[activeOutputName];
      if (bound) {
        setDsp(bound);
        api.updateDspConfig(bound).catch(() => {});
        showToast(`Loaded bound EQ for ${activeOutputName}`);
      }
    } catch {
      // ignore
    }
  }, [activeOutputName, showToast]);

  // ── Sync Lyrics on Track Change ──
  useEffect(() => {
    const id = playback?.currentTrack?.id ?? "";
    if (!id || id === lastLyricsTrackId.current) return;
    lastLyricsTrackId.current = id;
    setLyrics(null);
    api
      .fetchLyrics(id)
      .then((res) => {
        if (lastLyricsTrackId.current === id) setLyrics(res);
      })
      .catch(() => {});
    api.getQueue().then(setQueue).catch(() => {});
  }, [playback?.currentTrack?.id]);

  // ── Keyboard Shortcuts & Click-Away Dismiss ──
  useEffect(() => {
    const onKeyDown = (e: KeyboardEvent) => {
      const tag = (e.target as HTMLElement)?.tagName;
      const inInput = tag === "INPUT" || tag === "TEXTAREA";

      if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === "k") {
        e.preventDefault();
        searchInputRef.current?.focus();
        return;
      }
      if (e.key === "Escape") {
        if (ctxMenu) setCtxMenu(null);
        else if (sortFilterOpen) setSortFilterOpen(false);
        else if (fullscreen) setFullscreen(false);
        else if (outputModalOpen) setOutputModalOpen(false);
        else if (creatingPlaylist) setCreatingPlaylist(false);
        return;
      }
      if (inInput) return;

      if (e.code === "Space") {
        e.preventDefault();
        api.togglePlayPause().then(setPlayback);
      } else if (e.key.toLowerCase() === "f") {
        if (playback?.currentTrack) setFullscreen((v) => !v);
      } else if (e.key.toLowerCase() === "m" && playback) {
        api.setMuted(!playback.muted);
      } else if (e.key === "ArrowRight" && e.altKey) {
        setTrackDirection(1);
        api.nextTrack().then(setPlayback);
      } else if (e.key === "ArrowLeft" && e.altKey) {
        setTrackDirection(-1);
        api.prevTrack().then(setPlayback);
      }
    };
    const onClickAway = () => {
      setCtxMenu(null);
      setSortFilterOpen(false);
    };
    window.addEventListener("keydown", onKeyDown);
    window.addEventListener("click", onClickAway);
    return () => {
      window.removeEventListener("keydown", onKeyDown);
      window.removeEventListener("click", onClickAway);
    };
  }, [ctxMenu, sortFilterOpen, fullscreen, outputModalOpen, creatingPlaylist, playback]);

  // ── Actions ──
  const handleAddFolder = async () => {
    try {
      const folder = await api.pickMusicFolder();
      if (!folder) return;
      setScanning(true);
      setScanProgress({ phase: "discovering", scanned: 0, total: 0, currentFile: folder });
      const scanned = await api.scanLibrary([folder]);
      setTracks(scanned);
      setMusicFolders((prev) => (prev.includes(folder) ? prev : [...prev, folder]));
      setQueue(await api.getQueue());
      showToast(`Indexed ${scanned.length} tracks`);
    } catch (err) {
      showToast(`Scan failed: ${String(err)}`);
    } finally {
      setScanning(false);
      setScanProgress(null);
    }
  };

  const handleRescan = async () => {
    setScanning(true);
    setScanProgress({ phase: "discovering", scanned: 0, total: 0, currentFile: "" });
    try {
      const scanned = await api.scanLibrary();
      setTracks(scanned);
      setQueue(await api.getQueue());
      showToast(`Library synced · ${scanned.length} tracks`);
    } catch (err) {
      showToast(`Rescan failed: ${String(err)}`);
    } finally {
      setScanning(false);
      setScanProgress(null);
    }
  };

  const handleRemoveFolder = async (folder: string) => {
    setScanning(true);
    try {
      const scanned = await api.removeMusicFolder(folder);
      setTracks(scanned);
      setMusicFolders((prev) => prev.filter((f) => f !== folder));
      setQueue(await api.getQueue());
    } finally {
      setScanning(false);
      setScanProgress(null);
    }
  };

  const playTrackList = async (list: Track[], startIdx: number) => {
    setTrackDirection(1);
    const snap = await api.playTracks(list.map((x) => x.id), startIdx);
    setPlayback(snap);
    setQueue(await api.getQueue());
  };

  const handleToggleFavorite = async (trackId: string) => {
    const nextVal = await api.toggleFavorite(trackId);
    setTracks((prev) => prev.map((x) => (x.id === trackId ? { ...x, isFavorite: nextVal } : x)));
    setPlayback((prev) =>
      prev && prev.currentTrack?.id === trackId
        ? { ...prev, currentTrack: { ...prev.currentTrack, isFavorite: nextVal } }
        : prev
    );
  };

  const handleCycleSeekbarStyle = () => {
    const order: ("waveform" | "fft" | "minimal")[] = ["waveform", "fft", "minimal"];
    const next = order[(order.indexOf(seekbarStyle) + 1) % order.length];
    setSeekbarStyle(next);
    api.saveUiPrefs({ seekbarStyle: next });
  };

  const handleToggleVisualMode = () => {
    const next = visualMode === "cover" ? "vinyl" : "cover";
    setVisualMode(next);
    api.saveUiPrefs({ playerVisualMode: next });
  };

  const handleToggleLang = () => {
    const next: Lang = lang === "en" ? "zh" : "en";
    setLang(next);
    api.saveUiPrefs({ language: next });
  };

  const handleCreatePlaylist = async () => {
    const trimmed = newPlaylistName.trim();
    if (!trimmed) return;
    const pl = await api.createPlaylist(trimmed);
    setPlaylists((prev) => [...prev, pl]);
    setNewPlaylistName("");
    setCreatingPlaylist(false);
    setNav(`playlist:${pl.id}`);
  };

  const selectSort = (k: SortKey) => {
    if (sortKey === k) {
      setSortAsc((v) => !v);
    } else {
      setSortKey(k);
      setSortAsc(k !== "date" && k !== "quality" && k !== "plays");
    }
  };

  const openTrackContextMenu = useCallback((e: React.MouseEvent, track: Track) => {
    e.preventDefault();
    const x = Math.min(e.clientX, window.innerWidth - 240);
    const y = Math.min(e.clientY, window.innerHeight - 260);
    setCtxMenu({ x, y, track });
  }, []);

  // ── Derived Collections ──
  const activePlaylist = useMemo(() => {
    if (!nav.startsWith("playlist:")) return null;
    const id = nav.slice("playlist:".length);
    return playlists.find((p) => p.id === id) ?? null;
  }, [nav, playlists]);

  const filteredTracks = useMemo(() => {
    let base = tracks;
    if (nav === "favorites") base = base.filter((x) => x.isFavorite);
    else if (activePlaylist) {
      const set = new Set(activePlaylist.trackIds);
      base = base.filter((x) => set.has(x.id));
    } else if (nav === "albums" && selectedAlbum) {
      base = base.filter((x) => x.album === selectedAlbum);
    } else if (nav === "artists" && selectedArtist) {
      base = base.filter((x) => x.artist === selectedArtist);
    }

    if (qualityFilter === "hires") base = base.filter(isHiRes);
    else if (qualityFilter === "lossless") base = base.filter(isLossless);
    else if (qualityFilter !== "all") {
      base = base.filter((x) => getAudioQualityTier(x).id === qualityFilter);
    }

    const q = searchQuery.trim().toLowerCase();
    if (q) {
      base = base.filter(
        (x) =>
          x.title.toLowerCase().includes(q) ||
          x.artist.toLowerCase().includes(q) ||
          x.album.toLowerCase().includes(q) ||
          x.format.toLowerCase().includes(q)
      );
    }

    return [...base].sort((a, b) => {
      let cmp = 0;
      switch (sortKey) {
        case "date":
          cmp = a.dateModified - b.dateModified;
          break;
        case "artist":
          cmp = a.artist.localeCompare(b.artist);
          break;
        case "album":
          cmp = a.album.localeCompare(b.album);
          break;
        case "quality":
          cmp =
            getAudioQualityTier(a).rank * 10_000_000 +
            a.sampleRate * a.bitDepth -
            (getAudioQualityTier(b).rank * 10_000_000 + b.sampleRate * b.bitDepth);
          break;
        case "duration":
          cmp = a.durationMs - b.durationMs;
          break;
        case "plays":
          cmp = a.playCount - b.playCount;
          break;
        default:
          cmp = a.title.localeCompare(b.title);
      }
      return sortAsc ? cmp : -cmp;
    });
  }, [tracks, nav, activePlaylist, selectedAlbum, selectedArtist, qualityFilter, searchQuery, sortKey, sortAsc]);

  const albums = useMemo(() => {
    const map = new Map<
      string,
      { name: string; artist: string; cover?: string | null; tracks: Track[]; year?: number | null; newest: number }
    >();
    for (const tr of tracks) {
      const key = tr.album || "Unknown Album";
      const cur = map.get(key);
      if (cur) {
        cur.tracks.push(tr);
        if (!cur.cover && tr.coverPath) cur.cover = tr.coverPath;
        if (tr.dateModified > cur.newest) cur.newest = tr.dateModified;
      } else {
        map.set(key, {
          name: key,
          artist: tr.albumArtist || tr.artist,
          cover: tr.coverPath,
          tracks: [tr],
          year: tr.year,
          newest: tr.dateModified,
        });
      }
    }
    const q = searchQuery.trim().toLowerCase();
    return Array.from(map.values())
      .filter((a) => !q || a.name.toLowerCase().includes(q) || a.artist.toLowerCase().includes(q))
      .sort((a, b) => a.name.localeCompare(b.name));
  }, [tracks, searchQuery]);

  const recentAlbums = useMemo(
    () => [...albums].sort((a, b) => b.newest - a.newest).slice(0, 6),
    [albums]
  );

  const smartMixes = useMemo(() => {
    const hiResTracks = tracks.filter((tr) => isHiRes(tr) || isLossless(tr));
    const favTracks = tracks.filter((tr) => tr.isFavorite);
    const mostPlayedTracks = [...tracks].sort((a, b) => b.playCount - a.playCount).slice(0, 25);
    const newestTracks = [...tracks].sort((a, b) => b.dateModified - a.dateModified).slice(0, 25);

    const mix1 = hiResTracks.length > 0 ? hiResTracks : tracks;
    const mix2 = favTracks.length > 0 ? favTracks : mostPlayedTracks.length > 0 ? mostPlayedTracks : tracks;
    const mix3 = newestTracks.length > 0 ? newestTracks : tracks;

    const pickCover = (list: Track[], fallbackIdx: number) =>
      list.find((x) => x.coverPath)?.coverPath ??
      recentAlbums[fallbackIdx]?.cover ??
      albums[fallbackIdx]?.cover ??
      null;

    return [
      {
        id: "hires-fidelity",
        title: lang === "zh" ? "母带精选 · Hi-Res" : "Midnight Fidelity",
        subtitle:
          lang === "zh"
            ? `${mix1.length} 首无损与母带音轨`
            : `${mix1.length} Lossless & Hi-Res tracks`,
        cover: pickCover(mix1, 0),
        tracks: mix1,
      },
      {
        id: "favorites-gems",
        title: lang === "zh" ? "挚爱臻选" : "Velvet Sessions",
        subtitle:
          favTracks.length > 0
            ? lang === "zh"
              ? `${favTracks.length} 首红心收藏`
              : `${favTracks.length} Favorite recordings`
            : lang === "zh"
            ? `${mix2.length} 首高频常听`
            : `${mix2.length} Most played sessions`,
        cover: pickCover(mix2, 1),
        tracks: mix2,
      },
      {
        id: "recent-arrivals",
        title: lang === "zh" ? "最新入库" : "Analog Warmth",
        subtitle:
          lang === "zh"
            ? `${mix3.length} 首最新收藏曲目`
            : `${mix3.length} Recently added tracks`,
        cover: pickCover(mix3, 2),
        tracks: mix3,
      },
    ];
  }, [tracks, recentAlbums, albums, lang]);

  const selectedAlbumMeta = useMemo(
    () => (selectedAlbum ? albums.find((a) => a.name === selectedAlbum) ?? null : null),
    [albums, selectedAlbum]
  );

  const artists = useMemo(() => {
    const map = new Map<string, { name: string; cover?: string | null; tracks: Track[]; albums: Set<string> }>();
    for (const tr of tracks) {
      const key = tr.artist || "Unknown Artist";
      const cur = map.get(key);
      if (cur) {
        cur.tracks.push(tr);
        cur.albums.add(tr.album);
        if (!cur.cover && tr.coverPath) cur.cover = tr.coverPath;
      } else {
        map.set(key, { name: key, cover: tr.coverPath, tracks: [tr], albums: new Set([tr.album]) });
      }
    }
    const q = searchQuery.trim().toLowerCase();
    return Array.from(map.values())
      .filter((a) => !q || a.name.toLowerCase().includes(q))
      .sort((a, b) => a.name.localeCompare(b.name));
  }, [tracks, searchQuery]);

  const folderGroups = useMemo(() => {
    const map = new Map<string, Track[]>();
    for (const tr of tracks) {
      const arr = map.get(tr.folder) ?? [];
      arr.push(tr);
      map.set(tr.folder, arr);
    }
    return Array.from(map.entries()).sort((a, b) => a[0].localeCompare(b[0]));
  }, [tracks]);

  const onlinePeerCount = connect?.peers.filter((p) => p.reachable).length ?? 0;
  const curTrack = playback?.currentTrack ?? null;
  const curArt = coverUrl(curTrack?.coverPath);
  const sp = playback?.signalPath;

  const openInspector = (tab: "lyrics" | "queue") => {
    if (inspectorOpen && inspectorTab === tab) setInspectorOpen(false);
    else {
      setInspectorTab(tab);
      setInspectorOpen(true);
    }
  };

  const handlePlayNextTrack = useCallback(
    (item: Track) => {
      api.queuePlayNext(item.id).then((q) => {
        setQueue(q);
        showToast(`Up next: ${item.title}`);
      });
    },
    [showToast]
  );

  const handlePlayFilteredIndex = useCallback(
    (idx: number) => {
      playTrackList(filteredTracks, idx);
    },
    [filteredTracks]
  );

  const renderTrackList = (list: Track[], albumMode = false) => (
    <TrackListView
      tracks={list}
      totalLibraryCount={tracks.length}
      currentTrackId={curTrack?.id ?? null}
      isPlaying={Boolean(playback?.isPlaying)}
      albumMode={albumMode}
      lang={lang}
      scrollContainerRef={mainStageRef}
      onPlayIndex={list === filteredTracks ? handlePlayFilteredIndex : (idx) => playTrackList(list, idx)}
      onPlayNext={handlePlayNextTrack}
      onToggleFavorite={handleToggleFavorite}
      onContextMenu={openTrackContextMenu}
      onAddFolder={handleAddFolder}
    />
  );

  const availableQualityLevels = useMemo(() => {
    const present = new Set<AudioLevelId>();
    for (const tr of tracks) present.add(getAudioQualityTier(tr).id);
    return Object.values(AUDIO_QUALITY_TIERS)
      .filter((lvl) => present.has(lvl.id))
      .sort((a, b) => b.rank - a.rank);
  }, [tracks]);

  // ── Single Unified Sort & Filter Trigger + Frosted macOS Popover ──
  const renderUnifiedSortFilter = () => {
    const activeFilterLabel =
      qualityFilter === "all"
        ? ""
        : qualityFilter === "hires"
        ? " · Hi-Res+"
        : qualityFilter === "lossless"
        ? " · Lossless"
        : ` · ${AUDIO_QUALITY_TIERS[qualityFilter].label}`;
    return (
      <div style={{ position: "relative" }}>
        <button
          className={`btn-apple-glass ${sortFilterOpen || qualityFilter !== "all" ? "active" : ""}`}
          style={{ height: 34, padding: "0 14px", fontSize: 12.4 }}
          onClick={(e) => {
            e.stopPropagation();
            setSortFilterOpen((v) => !v);
          }}
        >
          <ArrowUpDown size={13} />
          <span>
            {sortKey === "date" && qualityFilter === "all"
              ? lang === "zh"
                ? "排序与筛选"
                : "Sort & Filter"
              : `${SORT_LABELS[sortKey][lang]}${activeFilterLabel}`}
          </span>
        </button>

        <AnimatePresence>
          {sortFilterOpen && (
            <motion.div
              initial={{ opacity: 0, scale: 0.95, y: -6 }}
              animate={{ opacity: 1, scale: 1, y: 0 }}
              exit={{ opacity: 0, scale: 0.96, y: -4 }}
              transition={{ type: "spring", stiffness: 460, damping: 34 }}
              className="popover-menu liquid-glass-popover"
              style={{ right: 0, top: 42, minWidth: 244, maxHeight: "74vh", overflowY: "auto" }}
              onClick={(e) => e.stopPropagation()}
            >
              <div className="menu-label">Sort By</div>
              {(Object.keys(SORT_LABELS) as SortKey[]).map((k) => {
                const isSel = sortKey === k;
                return (
                  <button
                    key={k}
                    className="menu-item"
                    onClick={() => selectSort(k)}
                  >
                    <span>{SORT_LABELS[k][lang]}</span>
                    {isSel && (
                      <span style={{ display: "inline-flex", alignItems: "center", gap: 4, color: "var(--rose)" }}>
                        {sortAsc ? <ArrowUp size={12} /> : <ArrowDown size={12} />}
                        <Check size={13} />
                      </span>
                    )}
                  </button>
                );
              })}

              <div className="menu-sep" />
              <div className="menu-label">Audio Quality</div>
              {(
                [
                  { id: "all", label: lang === "zh" ? "全部音质" : "All Audio", color: null },
                  { id: "hires", label: lang === "zh" ? "Hi-Res 及以上" : "Hi-Res & Above", color: "#FBBF24" },
                  { id: "lossless", label: lang === "zh" ? "全部无损 (Lossless+)" : "All Lossless", color: "#2DD4BF" },
                ] as const
              ).map((f) => (
                <button
                  key={f.id}
                  className="menu-item"
                  onClick={() => {
                    setQualityFilter(f.id);
                    setSortFilterOpen(false);
                  }}
                >
                  <span style={{ display: "inline-flex", alignItems: "center", gap: 8 }}>
                    {f.color && (
                      <span style={{ width: 6.5, height: 6.5, borderRadius: 999, background: f.color }} />
                    )}
                    {f.label}
                  </span>
                  {qualityFilter === f.id && <Check size={13} style={{ color: "var(--rose)" }} />}
                </button>
              ))}

              {availableQualityLevels.length > 0 && (
                <>
                  <div className="menu-sep" />
                  <div className="menu-label">{lang === "zh" ? "按精确等级筛选" : "By Exact Tier"}</div>
                  {availableQualityLevels.map((lvl) => (
                    <button
                      key={lvl.id}
                      className="menu-item"
                      onClick={() => {
                        setQualityFilter(lvl.id);
                        setSortFilterOpen(false);
                      }}
                    >
                      <span style={{ display: "inline-flex", alignItems: "center", gap: 8 }}>
                        <span
                          style={{
                            width: 7,
                            height: 7,
                            borderRadius: 999,
                            background: lvl.color,
                            boxShadow: `0 0 8px ${lvl.color}88`,
                          }}
                        />
                        <span style={{ color: lvl.color, fontWeight: 600 }}>{lvl.label}</span>
                      </span>
                      {qualityFilter === lvl.id && <Check size={13} style={{ color: "var(--rose)" }} />}
                    </button>
                  ))}
                </>
              )}
            </motion.div>
          )}
        </AnimatePresence>
      </div>
    );
  };

  const renderSidebarPill = (active: boolean) =>
    active ? (
      <motion.span
        layoutId="sidebar-active-glass"
        transition={{ type: "spring", stiffness: 420, damping: 34 }}
        className="nav-active-pill"
      />
    ) : null;

  return (
    <MotionConfig reducedMotion="never">
      <div className="app-shell">
        {/* True GPU WebGL Fluid Aurora Backdrop (1:1 Port of Mobile AGSL_FLUID_AURORA_SRC!) */}
        <div className="ambient-backdrop">
          <FluidAuroraCanvas
            palette={albumPalette}
            isPlaying={Boolean(playback?.isPlaying)}
            dim={nav === "dsp" ? 0.56 : 0.42}
          />
        </div>

        {/*
          Workspace Spatial Depth Layer — Pure CSS class transition (NO inline `filter: blur(0px)`!)
          Ensures Chromium/Edge WebView2 NEVER breaks `backdrop-filter` on fixed Liquid Glass surfaces.
        */}
        <div className="workspace-layer">
        {nav === "dsp" && dsp ? (
          <motion.div
            key="fullbleed-dsp"
            initial={{ opacity: 0, scale: 0.988 }}
            animate={{ opacity: 1, scale: 1 }}
            exit={{ opacity: 0, scale: 0.99 }}
            transition={{ duration: 0.24, ease: [0.22, 1, 0.36, 1] }}
            style={{ width: "100%", height: "100%", position: "relative" }}
          >
            <DspStudioView
              dsp={dsp}
              exclusiveMode={playback?.exclusiveMode ?? false}
              sampleRate={sp?.outputSampleRate || 48000}
              isPlaying={Boolean(playback?.isPlaying)}
              outputDeviceName={sp?.outputDevice || "Default Output"}
              lang={lang}
              onBack={() => setNav(prevNavRef.current)}
              onTogglePlay={() => api.togglePlayPause().then(setPlayback)}
              onChangeDsp={setDsp}
              onDisableExclusive={() => api.setExclusiveMode(false).then(setPlayback)}
            />
          </motion.div>
        ) : (
        <>
        {/* Detached Floating Apple Liquid Glass Sidebar (Stops Above Full-Width Dock!) */}
        <aside className={`floating-sidebar liquid-glass ${sidebarCollapsed ? "collapsed" : ""}`}>
          <div className="sidebar-brand" data-tauri-drag-region>
            {!sidebarCollapsed && (
              <div className="brand-lockup" data-tauri-drag-region>
                <AuralisEmblem size={17} />
                <span className="brand-wordmark">AURALIS</span>
              </div>
            )}
            <button
              className="icon-btn"
              style={{ width: 28, height: 28, marginLeft: sidebarCollapsed ? "auto" : 0, marginRight: sidebarCollapsed ? "auto" : 0 }}
              onClick={() => setSidebarCollapsed((v) => !v)}
              title="Toggle Sidebar"
            >
              <PanelLeft size={15} />
            </button>
          </div>

          <div className="nav-section-label">{t(lang, "library")}</div>
          <button
            className={`nav-btn ${nav === "home" ? "active" : ""}`}
            onClick={() => {
              navigateTo("home");
              setSelectedAlbum(null);
              setSelectedArtist(null);
            }}
          >
            {renderSidebarPill(nav === "home")}
            <Compass size={16} className="nav-icon" />
            {!sidebarCollapsed && <span>{lang === "zh" ? "发现主页" : "Home"}</span>}
          </button>
          <button
            className={`nav-btn ${nav === "songs" ? "active" : ""}`}
            onClick={() => {
              navigateTo("songs");
              setSelectedAlbum(null);
              setSelectedArtist(null);
            }}
          >
            {renderSidebarPill(nav === "songs")}
            <Music size={15} className="nav-icon" />
            {!sidebarCollapsed && <span>{t(lang, "allSongs")}</span>}
            {!sidebarCollapsed && <span className="nav-count">{tracks.length}</span>}
          </button>
          <button className={`nav-btn ${nav === "favorites" ? "active" : ""}`} onClick={() => navigateTo("favorites")}>
            {renderSidebarPill(nav === "favorites")}
            <Heart size={15} className="nav-icon" />
            {!sidebarCollapsed && <span>{t(lang, "favorites")}</span>}
            {!sidebarCollapsed && (
              <span className="nav-count">{tracks.filter((x) => x.isFavorite).length}</span>
            )}
          </button>
          <button
            className={`nav-btn ${nav === "albums" ? "active" : ""}`}
            onClick={() => {
              navigateTo("albums");
              setSelectedAlbum(null);
            }}
          >
            {renderSidebarPill(nav === "albums")}
            <Disc3 size={15} className="nav-icon" />
            {!sidebarCollapsed && <span>{t(lang, "albums")}</span>}
          </button>
          <button
            className={`nav-btn ${nav === "artists" ? "active" : ""}`}
            onClick={() => {
              navigateTo("artists");
              setSelectedArtist(null);
            }}
          >
            {renderSidebarPill(nav === "artists")}
            <User size={15} className="nav-icon" />
            {!sidebarCollapsed && <span>{t(lang, "artists")}</span>}
          </button>
          <button className={`nav-btn ${nav === "folders" ? "active" : ""}`} onClick={() => navigateTo("folders")}>
            {renderSidebarPill(nav === "folders")}
            <Folder size={15} className="nav-icon" />
            {!sidebarCollapsed && <span>{t(lang, "folders")}</span>}
          </button>

          <div className="nav-section-label">{t(lang, "studio")}</div>
          <button className="nav-btn" onClick={() => navigateTo("dsp")}>
            <Sliders size={15} className="nav-icon" />
            {!sidebarCollapsed && <span>{t(lang, "dspStudio")}</span>}
            {!sidebarCollapsed && dsp?.enabled && !playback?.exclusiveMode && (
              <span className="nav-count live">ON</span>
            )}
          </button>
          <button
            className={`nav-btn ${nav === "connect" ? "active" : ""}`}
            onClick={() => {
              navigateTo("connect");
              refreshConnect();
            }}
          >
            {renderSidebarPill(nav === "connect")}
            <Radio size={15} className="nav-icon" />
            {!sidebarCollapsed && <span>{t(lang, "connect")}</span>}
            {!sidebarCollapsed && onlinePeerCount > 0 && (
              <span className="nav-count live">{onlinePeerCount}</span>
            )}
          </button>
          <button className={`nav-btn ${nav === "settings" ? "active" : ""}`} onClick={() => navigateTo("settings")}>
            {renderSidebarPill(nav === "settings")}
            <Settings size={15} className="nav-icon" />
            {!sidebarCollapsed && <span>{t(lang, "settings")}</span>}
          </button>

          {!sidebarCollapsed && (
            <>
              <div className="nav-section-label">
                <span>{t(lang, "playlists")}</span>
                <button
                  className="icon-btn"
                  style={{ width: 20, height: 20 }}
                  onClick={() => setCreatingPlaylist(true)}
                >
                  <Plus size={12} />
                </button>
              </div>
              {playlists.map((pl) => (
                <button
                  key={pl.id}
                  className={`nav-btn ${nav === `playlist:${pl.id}` ? "active" : ""}`}
                  onClick={() => navigateTo(`playlist:${pl.id}`)}
                >
                  {renderSidebarPill(nav === `playlist:${pl.id}`)}
                  <ListMusic size={14} className="nav-icon" />
                  <span className="truncate">{pl.name}</span>
                  <span className="nav-count">{pl.trackIds.length}</span>
                </button>
              ))}
            </>
          )}

          <div className="sidebar-footer">
            <button className="nav-btn" onClick={handleAddFolder}>
              <FolderPlus size={15} />
              {!sidebarCollapsed && <span>{t(lang, "addFolder")}</span>}
            </button>
            <button className="nav-btn" onClick={handleRescan} disabled={scanning}>
              <RefreshCw size={14} className={scanning ? "spin-slow" : ""} />
              {!sidebarCollapsed && <span>{scanning ? t(lang, "scanning") : t(lang, "rescan")}</span>}
            </button>
            <button
              className="nav-btn"
              title="Audio Output & Signal Path"
              onClick={() => {
                api.listOutputDevices().then(setDevices);
                refreshConnect();
                setOutputModalOpen(true);
              }}
              style={{ marginTop: 2 }}
            >
              <Headphones size={14} />
              {!sidebarCollapsed && (
                <span className="truncate" style={{ fontSize: 11.8 }}>
                  {sp?.outputDevice || "Audio Output"}
                </span>
              )}
              {!sidebarCollapsed && (
                <span
                  className={`status-dot ${
                    playback?.exclusiveMode
                      ? "exclusive"
                      : playback?.isPlaying
                      ? "playing"
                      : ""
                  }`}
                  style={{ marginLeft: "auto" }}
                />
              )}
            </button>
          </div>
        </aside>

        {/* Main Content Viewport (Scrolls Smoothly Beneath Floating Glass Layers!) */}
        <div className={`content-viewport ${sidebarCollapsed ? "sidebar-collapsed" : ""}`}>
          {/* Whisper-Quiet Top Chrome — Capture-phase pointerdown cleanly blurs search even on right drag region! */}
          <header
            className="top-chrome"
            data-tauri-drag-region
            onPointerDownCapture={(e) => {
              const target = e.target as HTMLElement | null;
              if (
                searchInputRef.current &&
                document.activeElement === searchInputRef.current &&
                !target?.closest(".search-pill")
              ) {
                searchInputRef.current.blur();
              }
            }}
          >
            <div className="search-pill liquid-glass-orb">
              <Search size={14} className="search-icon" />
              <input
                ref={searchInputRef}
                value={searchQuery}
                onChange={(e) => setSearchQuery(e.target.value)}
                placeholder={lang === "zh" ? "搜索歌曲、歌手或专辑…" : "Search songs, artists, albums…"}
              />
              {searchQuery ? (
                <button
                  className="icon-btn"
                  style={{ position: "absolute", right: 4, width: 24, height: 24 }}
                  onClick={() => setSearchQuery("")}
                >
                  <X size={12} />
                </button>
              ) : (
                <span className="kbd-hint">Ctrl K</span>
              )}
            </div>

            <div style={{ display: "flex", alignItems: "center", gap: 10 }}>
              {(nav === "songs" ||
                nav === "favorites" ||
                nav.startsWith("playlist:") ||
                (nav === "artists" && !!selectedArtist)) &&
                renderUnifiedSortFilter()}

              <div className="win-controls">
                <button className="win-btn" onClick={() => api.windowMinimize()}>
                  <Minus size={13} />
                </button>
                <button className="win-btn" onClick={() => api.windowToggleMaximize()}>
                  <Square size={10} />
                </button>
                <button className="win-btn close" onClick={() => api.windowClose()}>
                  <X size={13} />
                </button>
              </div>
            </div>
          </header>

          {/* Main Stage Views — Instant Zero-Delay Route Transitions (No blocking mode="wait"!) */}
          <main ref={mainStageRef} className="main-stage hide-scrollbar">
            <motion.div
              key={`${nav}-${selectedAlbum ?? ""}-${selectedArtist ?? ""}`}
              initial={{ opacity: 0, y: 7 }}
              animate={{ opacity: 1, y: 0 }}
              transition={{ duration: 0.16, ease: [0.22, 1, 0.36, 1] }}
            >
                {nav === "home" ? (
                  <div style={{ display: "flex", flexDirection: "column", gap: 36 }}>
                    <div className="stage-header" style={{ marginBottom: -8 }}>
                      <h1 className="stage-title">{lang === "zh" ? "主页" : "Home"}</h1>
                    </div>

                    {tracks.length === 0 ? (
                      renderTrackList([])
                    ) : (
                      <>
                        {/* Exact Stitch v4 Screen 3: Recently Played 4-Column Square Gallery */}
                        <section>
                          <div style={{ display: "flex", alignItems: "center", justifyContent: "space-between", marginBottom: 16 }}>
                            <div style={{ fontFamily: "var(--font-display)", fontSize: 20, fontWeight: 700, letterSpacing: "-0.02em" }}>
                              {lang === "zh" ? "最近播放" : "Recently Played"}
                            </div>
                            <button
                              className="icon-btn"
                              style={{ width: "auto", padding: "0 8px", borderRadius: 8, fontSize: 12.5, gap: 2 }}
                              onClick={() => {
                                navigateTo("albums");
                                setSelectedAlbum(null);
                              }}
                            >
                              <span>{lang === "zh" ? "查看全部" : "See All"}</span>
                              <ChevronRight size={14} />
                            </button>
                          </div>
                          <div className="home-grid-4">
                            {recentAlbums.slice(0, 4).map((al) => {
                              const art = coverUrl(al.cover);
                              const isPlayingAlbum = !!curTrack && curTrack.album === al.name && !!playback?.isPlaying;
                              return (
                                <div
                                  key={al.name}
                                  className="album-tile"
                                  onClick={() => {
                                    navigateTo("albums");
                                    setSelectedAlbum(al.name);
                                  }}
                                >
                                  <div className="album-art-frame">
                                    {art ? (
                                      <img src={art} alt="" loading="lazy" />
                                    ) : (
                                      <div style={{ width: "100%", height: "100%", display: "flex", alignItems: "center", justifyContent: "center" }}>
                                        <Disc3 size={38} style={{ opacity: 0.22 }} />
                                      </div>
                                    )}
                                    <button
                                      className={`album-fab ${isPlayingAlbum ? "always-visible" : ""}`}
                                      onClick={(e) => {
                                        e.stopPropagation();
                                        if (isPlayingAlbum) {
                                          api.togglePlayPause().then(setPlayback);
                                        } else {
                                          playTrackList(al.tracks, 0);
                                        }
                                      }}
                                    >
                                      {isPlayingAlbum ? (
                                        <Pause size={15} fill="#ffffff" color="#ffffff" />
                                      ) : (
                                        <Play size={15} fill="#ffffff" color="#ffffff" style={{ marginLeft: 2 }} />
                                      )}
                                    </button>
                                  </div>
                                  <div className="truncate" style={{ fontWeight: 600, fontSize: 13.8 }}>{al.name}</div>
                                  <div className="truncate" style={{ fontSize: 12.2, color: "var(--text-secondary)", marginTop: 2 }}>
                                    {al.artist}
                                  </div>
                                </div>
                              );
                            })}
                          </div>
                        </section>

                        {/* Exact Stitch v4 Screen 3: Artists 4-Column 144x144 Circular Portraits */}
                        <section>
                          <div style={{ display: "flex", alignItems: "center", justifyContent: "space-between", marginBottom: 18 }}>
                            <div style={{ fontFamily: "var(--font-display)", fontSize: 20, fontWeight: 700, letterSpacing: "-0.02em" }}>
                              {t(lang, "artists")}
                            </div>
                            <button
                              className="icon-btn"
                              style={{ width: "auto", padding: "0 8px", borderRadius: 8, fontSize: 12.5, gap: 2 }}
                              onClick={() => {
                                navigateTo("artists");
                                setSelectedArtist(null);
                              }}
                            >
                              <span>{lang === "zh" ? "查看全部" : "See All"}</span>
                              <ChevronRight size={14} />
                            </button>
                          </div>
                          <div className="home-grid-4">
                            {artists.slice(0, 4).map((ar) => {
                              const art = coverUrl(ar.cover);
                              return (
                                <div
                                  key={ar.name}
                                  className="album-tile"
                                  style={{ alignItems: "center", textAlign: "center" }}
                                  onClick={() => {
                                    navigateTo("artists");
                                    setSelectedArtist(ar.name);
                                  }}
                                >
                                  <div
                                    className="album-art-frame"
                                    style={{
                                      borderRadius: "50%",
                                      width: 144,
                                      height: 144,
                                      marginBottom: 12,
                                      border: "1px solid rgba(255,255,255,0.14)",
                                    }}
                                  >
                                    {art ? (
                                      <img src={art} alt="" loading="lazy" />
                                    ) : (
                                      <div style={{ width: "100%", height: "100%", display: "flex", alignItems: "center", justifyContent: "center", fontSize: 32, fontWeight: 650, opacity: 0.34 }}>
                                        {ar.name.slice(0, 1).toUpperCase()}
                                      </div>
                                    )}
                                  </div>
                                  <div className="truncate" style={{ fontWeight: 600, fontSize: 13.8, maxWidth: "100%" }}>
                                    {ar.name}
                                  </div>
                                  <div style={{ fontSize: 12, color: "var(--text-secondary)", marginTop: 2 }}>
                                    {ar.tracks.length} {t(lang, "tracksCount")} · {ar.albums.size} {t(lang, "albumsCount")}
                                  </div>
                                </div>
                              );
                            })}
                          </div>
                        </section>

                        {/* Exact Stitch v4 Screen 3: Smart Mixes 3-Column 224px Tall Poster Cards */}
                        <section>
                          <div style={{ fontFamily: "var(--font-display)", fontSize: 20, fontWeight: 700, letterSpacing: "-0.02em", marginBottom: 16 }}>
                            {lang === "zh" ? "智能合辑" : "Smart Mixes"}
                          </div>
                          <div className="home-grid-3">
                            {smartMixes.map((mix) => {
                              const art = coverUrl(mix.cover);
                              return (
                                <div
                                  key={mix.id}
                                  className="mix-poster"
                                  onClick={() => mix.tracks.length > 0 && playTrackList(mix.tracks, 0)}
                                >
                                  {art ? (
                                    <img src={art} alt="" loading="lazy" />
                                  ) : (
                                    <div
                                      style={{
                                        width: "100%",
                                        height: "100%",
                                        background: "radial-gradient(circle at 30% 30%, rgba(250,45,72,0.28), rgba(14,14,20,0.95))",
                                      }}
                                    />
                                  )}
                                  <div className="mix-poster-scrim" />
                                  <div
                                    style={{
                                      position: "absolute",
                                      left: 18,
                                      right: 18,
                                      bottom: 16,
                                      display: "flex",
                                      alignItems: "flex-end",
                                      justifyContent: "space-between",
                                      gap: 12,
                                    }}
                                  >
                                    <div style={{ minWidth: 0 }}>
                                      <div
                                        className="truncate"
                                        style={{
                                          fontFamily: "var(--font-display)",
                                          fontSize: 18,
                                          fontWeight: 700,
                                          letterSpacing: "-0.02em",
                                        }}
                                      >
                                        {mix.title}
                                      </div>
                                      <div className="truncate" style={{ fontSize: 12, color: "var(--text-secondary)", marginTop: 2 }}>
                                        {mix.subtitle}
                                      </div>
                                    </div>
                                    <div
                                      className="liquid-glass-orb"
                                      style={{
                                        width: 36,
                                        height: 36,
                                        borderRadius: 999,
                                        flexShrink: 0,
                                        display: "flex",
                                        alignItems: "center",
                                        justifyContent: "center",
                                      }}
                                    >
                                      <Play size={14} fill="#ffffff" color="#ffffff" style={{ marginLeft: 2 }} />
                                    </div>
                                  </div>
                                </div>
                              );
                            })}
                          </div>
                        </section>
                      </>
                    )}
                  </div>
                ) : nav === "connect" && connect ? (
                  <ConnectView connect={connect} onRefreshConnect={refreshConnect} />
                ) : nav === "settings" ? (
                  <div style={{ display: "flex", flexDirection: "column", gap: 18, maxWidth: 740 }}>
                    <div className="stage-header" style={{ marginBottom: 4 }}>
                      <div>
                        <h1 className="stage-title">{t(lang, "settings")}</h1>
                        <div className="stage-meta">Library directories, playback presentation & Connect identity</div>
                      </div>
                      <button className="btn-apple-glass" onClick={handleToggleLang}>
                        {lang === "en" ? "中文" : "English"}
                      </button>
                    </div>

                    <div className="smoked-panel" style={{ padding: 18, display: "flex", flexDirection: "column", gap: 12 }}>
                      <div style={{ display: "flex", justifyContent: "space-between", alignItems: "center" }}>
                        <span style={{ fontWeight: 620, fontSize: 14 }}>Watched Music Folders</span>
                        <div style={{ display: "flex", gap: 8 }}>
                          <button className="btn-apple-glass" onClick={handleRescan}>
                            <RefreshCw size={13} /> {t(lang, "rescan")}
                          </button>
                          <button className="btn-apple-primary" onClick={handleAddFolder}>
                            <FolderPlus size={14} /> {t(lang, "addFolder")}
                          </button>
                        </div>
                      </div>
                      {musicFolders.length === 0 ? (
                        <div style={{ color: "var(--text-tertiary)", fontSize: 12.5 }}>No music folders configured.</div>
                      ) : (
                        musicFolders.map((f) => (
                          <div
                            key={f}
                            style={{
                              display: "flex",
                              alignItems: "center",
                              justifyContent: "space-between",
                              padding: "8px 12px",
                              borderRadius: 9,
                              background: "rgba(255,255,255,0.04)",
                            }}
                          >
                            <span className="mono truncate" style={{ fontSize: 11.8 }}>{f}</span>
                            <button className="icon-btn" onClick={() => handleRemoveFolder(f)}>
                              <Trash2 size={14} />
                            </button>
                          </div>
                        ))
                      )}
                    </div>

                    <div className="smoked-panel" style={{ padding: 18, display: "flex", flexDirection: "column", gap: 16 }}>
                      <div style={{ fontWeight: 620, fontSize: 14 }}>Appearance & Playback</div>
                      <div style={{ display: "flex", alignItems: "center", justifyContent: "space-between" }}>
                        <span style={{ color: "var(--text-secondary)" }}>Seekbar Style</span>
                        <SegmentedControl
                          layoutId="settings-seekbar-seg"
                          value={seekbarStyle}
                          onChange={(m) => {
                            setSeekbarStyle(m);
                            api.saveUiPrefs({ seekbarStyle: m });
                          }}
                          options={[
                            { value: "waveform", label: "Waveform" },
                            { value: "fft", label: "Live FFT" },
                            { value: "minimal", label: "Minimal" },
                          ]}
                          style={{ width: 250 }}
                        />
                      </div>

                      <div style={{ display: "flex", alignItems: "center", justifyContent: "space-between" }}>
                        <span style={{ color: "var(--text-secondary)" }}>Fullscreen Stage Visual</span>
                        <SegmentedControl
                          layoutId="settings-visual-seg"
                          value={visualMode}
                          onChange={(m) => {
                            setVisualMode(m);
                            api.saveUiPrefs({ playerVisualMode: m });
                          }}
                          options={[
                            { value: "cover", label: "Artwork" },
                            { value: "vinyl", label: "Vinyl" },
                          ]}
                          style={{ width: 170 }}
                        />
                      </div>

                      <div style={{ display: "flex", alignItems: "center", justifyContent: "space-between", gap: 12 }}>
                        <span style={{ color: "var(--text-secondary)" }}>
                          {lang === "zh" ? "律动灵敏度 (极光 & FFT)" : "Reactive Sensitivity (Aurora & FFT)"}
                        </span>
                        <div style={{ display: "flex", alignItems: "center", gap: 12, width: 220 }}>
                          <div style={{ flex: 1 }}>
                            <PrecisionFader
                              min={0.5}
                              max={3.0}
                              step={0.1}
                              value={reactiveSens}
                              onChange={setReactiveSens}
                            />
                          </div>
                          <span className="mono" style={{ fontSize: 12, minWidth: 36, textAlign: "right", color: "#ffffff" }}>
                            {reactiveSens.toFixed(1)}x
                          </span>
                        </div>
                      </div>

                      <div style={{ display: "flex", alignItems: "center", justifyContent: "space-between", gap: 12 }}>
                        <span style={{ color: "var(--text-secondary)" }}>Desktop Connect Name</span>
                        <div style={{ display: "flex", gap: 8 }}>
                          <input
                            className="studio-input"
                            value={deviceNameDraft}
                            onChange={(e) => setDeviceNameDraft(e.target.value)}
                            style={{ width: 220 }}
                          />
                          <button
                            className="btn-apple-glass"
                            onClick={() => {
                              api.saveUiPrefs({ deviceName: deviceNameDraft });
                              refreshConnect();
                              showToast("Device name updated");
                            }}
                          >
                            Save
                          </button>
                        </div>
                      </div>
                    </div>

                    <AudioEngineSettingsPanel
                      playback={playback}
                      tracks={tracks}
                      lang={lang}
                      onPlaybackUpdated={setPlayback}
                      onTracksUpdated={setTracks}
                      onOpenSpekForCurrent={() => curTrack && setSpekTrack(curTrack)}
                      onToast={showToast}
                    />
                  </div>
                ) : nav === "albums" && !selectedAlbum ? (
                  <div>
                    <div className="stage-header">
                      <div>
                        <h1 className="stage-title">{t(lang, "albums")}</h1>
                        <div className="stage-meta">{albums.length} {t(lang, "albumsCount")}</div>
                      </div>
                    </div>
                    <VirtualizedAlbumGrid
                      albums={albums}
                      scrollContainerRef={mainStageRef}
                      onSelectAlbum={(name) => setSelectedAlbum(name)}
                      onPlayAlbum={(list) => playTrackList(list, 0)}
                    />
                  </div>
                ) : nav === "artists" && !selectedArtist ? (
                  <div>
                    <div className="stage-header">
                      <div>
                        <h1 className="stage-title">{t(lang, "artists")}</h1>
                        <div className="stage-meta">{artists.length} artists</div>
                      </div>
                    </div>
                    <VirtualizedArtistGrid
                      artists={artists}
                      lang={lang}
                      scrollContainerRef={mainStageRef}
                      onSelectArtist={(name) => setSelectedArtist(name)}
                    />
                  </div>
                ) : nav === "folders" ? (
                  <div style={{ display: "flex", flexDirection: "column", gap: 10 }}>
                    <div className="stage-header">
                      <div>
                        <h1 className="stage-title">{t(lang, "folders")}</h1>
                        <div className="stage-meta">{folderGroups.length} directories indexed</div>
                      </div>
                      <button className="btn-apple-primary" onClick={handleAddFolder}>
                        <FolderPlus size={14} /> {t(lang, "addFolder")}
                      </button>
                    </div>
                    {folderGroups.map(([folder, items]) => (
                      <div
                        key={folder}
                        className="smoked-panel"
                        style={{
                          padding: "13px 16px",
                          display: "flex",
                          alignItems: "center",
                          justifyContent: "space-between",
                          gap: 12,
                        }}
                      >
                        <div style={{ display: "flex", alignItems: "center", gap: 12, minWidth: 0 }}>
                          <Folder size={18} style={{ color: "rgba(255,255,255,0.75)", flexShrink: 0 }} />
                          <div style={{ minWidth: 0 }}>
                            <div className="truncate" style={{ fontWeight: 600 }}>
                              {folder.split(/[\\/]/).filter(Boolean).pop() || folder}
                            </div>
                            <div className="mono truncate" style={{ fontSize: 11, color: "var(--text-tertiary)" }}>
                              {folder}
                            </div>
                          </div>
                        </div>
                        <div style={{ display: "flex", alignItems: "center", gap: 10 }}>
                          <span className="lossless-micro">{items.length} tracks</span>
                          <button className="btn-apple-glass" style={{ height: 30 }} onClick={() => playTrackList(items, 0)}>
                            <Play size={12} /> Play
                          </button>
                        </div>
                      </div>
                    ))}
                  </div>
                ) : (
                  <div>
                    {/* Exact Stitch v4 Screen 2: Editorial Album Detail Hero */}
                    {selectedAlbumMeta ? (
                      <div style={{ marginBottom: 22 }}>
                        <button
                          className="icon-btn"
                          style={{
                            width: "auto",
                            padding: "0 8px 0 2px",
                            borderRadius: 8,
                            fontSize: 13,
                            gap: 4,
                            marginBottom: 18,
                          }}
                          onClick={() => setSelectedAlbum(null)}
                        >
                          <ChevronLeft size={16} />
                          <span>{t(lang, "albums")}</span>
                        </button>

                        <div style={{ display: "flex", alignItems: "flex-end", gap: 30, paddingBottom: 12 }}>
                          <motion.div
                            layoutId={`album-art-${selectedAlbumMeta.name}`}
                            transition={{ type: "spring", stiffness: 340, damping: 32 }}
                            style={{
                              width: 212,
                              height: 212,
                              borderRadius: 16,
                              overflow: "hidden",
                              boxShadow: "0 30px 76px rgba(0,0,0,0.62)",
                              flexShrink: 0,
                              background: "rgba(255,255,255,0.06)",
                            }}
                          >
                            {coverUrl(selectedAlbumMeta.cover) && (
                              <img
                                src={coverUrl(selectedAlbumMeta.cover)!}
                                alt=""
                                style={{ width: "100%", height: "100%", objectFit: "cover" }}
                              />
                            )}
                          </motion.div>

                          <div style={{ display: "flex", flexDirection: "column", gap: 6, minWidth: 0 }}>
                            <h1 className="stage-title" style={{ fontSize: 38 }}>
                              {selectedAlbumMeta.name}
                            </h1>
                            <div style={{ fontSize: 17, fontWeight: 600, color: "var(--rose)" }}>
                              {selectedAlbumMeta.artist}
                            </div>
                            <div className="stage-meta" style={{ marginTop: 2 }}>
                              {selectedAlbumMeta.year && <span>{selectedAlbumMeta.year} ·</span>}
                              <span>
                                {filteredTracks.length} {t(lang, "tracksCount")} ·{" "}
                                {Math.max(
                                  1,
                                  Math.round(
                                    filteredTracks.reduce((acc, tr) => acc + tr.durationMs, 0) / 60000
                                  )
                                )}{" "}
                                min
                              </span>
                              {(() => {
                                const topTier = filteredTracks.reduce(
                                  (best, tr) => {
                                    const tInfo = getAudioQualityTier(tr);
                                    return tInfo.rank > best.rank ? tInfo : best;
                                  },
                                  AUDIO_QUALITY_TIERS.STANDARD
                                );
                                return topTier.rank >= 3 ? (
                                  <span
                                    className="lossless-micro"
                                    style={{
                                      color: topTier.color,
                                      borderColor: `${topTier.color}48`,
                                      background: `${topTier.color}18`,
                                    }}
                                  >
                                    {topTier.label}
                                  </span>
                                ) : null;
                              })()}
                            </div>
                            <div style={{ display: "flex", gap: 10, marginTop: 12 }}>
                              <button className="btn-apple-primary" onClick={() => playTrackList(filteredTracks, 0)}>
                                <Play size={13} fill="#ffffff" /> {lang === "zh" ? "播放" : "Play"}
                              </button>
                              <button
                                className="btn-apple-glass"
                                onClick={() =>
                                  playTrackList(filteredTracks, Math.floor(Math.random() * filteredTracks.length))
                                }
                              >
                                <Shuffle size={13} /> {t(lang, "shuffle")}
                              </button>
                            </div>
                          </div>
                        </div>
                      </div>
                    ) : (
                      <div style={{ marginBottom: 24 }}>
                        {selectedArtist && (
                          <button
                            className="icon-btn"
                            style={{ width: "auto", padding: "0 8px 0 2px", borderRadius: 8, marginBottom: 10, fontSize: 13, gap: 4 }}
                            onClick={() => setSelectedArtist(null)}
                          >
                            <ChevronLeft size={16} />
                            <span>{t(lang, "artists")}</span>
                          </button>
                        )}
                        <div style={{ display: "flex", alignItems: "center", justifyContent: "space-between", gap: 14 }}>
                          <div>
                            <h1 className="stage-title">
                              {selectedArtist
                                ? selectedArtist
                                : activePlaylist
                                ? activePlaylist.name
                                : nav === "favorites"
                                ? t(lang, "favorites")
                                : t(lang, "allSongs")}
                            </h1>
                            <div className="stage-meta">
                              <span>
                                {filteredTracks.length} {t(lang, "tracksCount")}
                                {tracks.some(isLossless) ? " · Lossless Library" : ""}
                              </span>
                            </div>
                          </div>
                          {activePlaylist && (
                            <button
                              className="icon-btn"
                              style={{ color: "#ff6961" }}
                              title="Delete Playlist"
                              onClick={async () => {
                                const next = await api.deletePlaylist(activePlaylist.id);
                                setPlaylists(next);
                                setNav("songs");
                              }}
                            >
                              <Trash2 size={15} />
                            </button>
                          )}
                        </div>

                        {/* Exact Stitch v4 Screen 1: Cleanly Stacked Rose Play + Glass Shuffle Pills */}
                        <div style={{ display: "flex", alignItems: "center", gap: 10, marginTop: 16 }}>
                          <button
                            className="btn-apple-primary"
                            disabled={filteredTracks.length === 0}
                            onClick={() => playTrackList(filteredTracks, 0)}
                          >
                            <Play size={13} fill="#ffffff" /> {lang === "zh" ? "播放" : "Play"}
                          </button>
                          <button
                            className="btn-apple-glass"
                            disabled={filteredTracks.length === 0}
                            onClick={() =>
                              playTrackList(filteredTracks, Math.floor(Math.random() * filteredTracks.length))
                            }
                          >
                            <Shuffle size={13} /> {t(lang, "shuffle")}
                          </button>
                        </div>
                      </div>
                    )}

                    {renderTrackList(filteredTracks, !!selectedAlbumMeta)}
                  </div>
                )}
            </motion.div>
          </main>
        </div>

        {/* Slide-Over Frosted Liquid Glass Right Inspector (Lyrics / Queue) */}
        <AnimatePresence>
          {inspectorOpen && (
            <motion.aside
              initial={{ x: 356, opacity: 0, scale: 0.98 }}
              animate={{ x: 0, opacity: 1, scale: 1 }}
              exit={{ x: 356, opacity: 0, scale: 0.98 }}
              transition={{ type: "spring", stiffness: 360, damping: 34 }}
              className="floating-inspector liquid-glass"
            >
              <div style={{ display: "flex", alignItems: "center", gap: 8, marginBottom: 14 }}>
                <SegmentedControl
                  layoutId="inspector-tab-seg"
                  value={inspectorTab}
                  onChange={setInspectorTab}
                  options={[
                    { value: "lyrics", label: <><Mic2 size={12} /> {t(lang, "lyrics")}</> },
                    { value: "queue", label: <><ListMusic size={12} /> {t(lang, "queue")}</> },
                  ]}
                  style={{ flex: 1 }}
                />
                <button className="icon-btn" style={{ width: 28, height: 28 }} onClick={() => setInspectorOpen(false)}>
                  <X size={14} />
                </button>
              </div>

              {inspectorTab === "lyrics" ? (
                <InspectorLyricsPane
                  hasTrack={Boolean(curTrack)}
                  lyrics={lyrics}
                  lang={lang}
                  onSeek={(ms) => api.seekTo(ms)}
                />
              ) : (
                <VirtualizedQueueList
                  queue={queue}
                  currentIndex={playback?.queueIndex ?? -1}
                  lang={lang}
                  onPlayIndex={(idx) => api.playQueueIndex(idx).then(setPlayback)}
                  onRemoveIndex={(idx) => api.removeQueueItem(idx).then(setQueue)}
                />
              )}
            </motion.aside>
          )}
        </AnimatePresence>

        {/* Exact Stitch v4 Full-Width Floating Smoked Liquid Glass Playback Island
            Clicking ANY empty space, cover, or track title opens the Fullscreen Stage! */}
        <footer
          className="floating-dock liquid-glass-dock"
          style={{ cursor: curTrack ? "pointer" : "default" }}
          onClick={(e) => {
            if (!curTrack) return;
            const target = e.target as HTMLElement | null;
            if (target?.closest("button, input, [data-no-expand='true']")) return;
            setFullscreen(true);
          }}
        >
          <div style={{ display: "flex", alignItems: "center", gap: 13, minWidth: 0 }}>
            <motion.div
              whileHover={{ scale: curTrack ? 1.045 : 1 }}
              whileTap={{ scale: curTrack ? 0.95 : 1 }}
              title="Open Now Playing Stage (F)"
              className="dock-art-trigger"
            >
              <AnimatePresence mode="wait">
                <motion.div
                  key={curTrack?.id ?? "idle"}
                  initial={{ opacity: 0, scale: 0.86, x: trackDirection * 10 }}
                  animate={{ opacity: 1, scale: 1, x: 0 }}
                  exit={{ opacity: 0, scale: 0.88, x: -trackDirection * 10 }}
                  transition={{ duration: 0.24, ease: [0.22, 1, 0.36, 1] }}
                  style={{ width: "100%", height: "100%", display: "flex", alignItems: "center", justifyContent: "center" }}
                >
                  {curArt ? (
                    <img src={curArt} alt="" style={{ width: "100%", height: "100%", objectFit: "cover" }} />
                  ) : (
                    <Disc3 size={20} style={{ opacity: 0.25 }} />
                  )}
                </motion.div>
              </AnimatePresence>
            </motion.div>

            <AnimatePresence mode="wait">
              <motion.div
                key={curTrack?.id ?? "idle-meta"}
                initial={{ opacity: 0, x: trackDirection * 14, filter: "blur(3px)" }}
                animate={{ opacity: 1, x: 0, filter: "blur(0px)" }}
                exit={{ opacity: 0, x: -trackDirection * 10, filter: "blur(2px)" }}
                transition={{ duration: 0.22, ease: [0.22, 1, 0.36, 1] }}
                style={{ minWidth: 0, flex: 1 }}
              >
                <div style={{ display: "flex", alignItems: "center", gap: 6, minWidth: 0 }}>
                  <span
                    className="truncate"
                    style={{ fontWeight: 620, fontSize: 13.4, cursor: curTrack ? "pointer" : "default" }}
                    onClick={() => curTrack && setFullscreen(true)}
                  >
                    {curTrack ? curTrack.title : "AURALIS"}
                  </span>
                  {curTrack && (() => {
                    const tier = getAudioQualityTier(curTrack);
                    return (
                      <button
                        className="lossless-micro"
                        style={{
                          cursor: "pointer",
                          color: tier.color,
                          borderColor: `${tier.color}48`,
                          background: `${tier.color}18`,
                        }}
                        title="Inspect Signal Path & Audio Output"
                        onClick={() => {
                          api.listOutputDevices().then(setDevices);
                          setOutputModalOpen(true);
                        }}
                      >
                        {tier.label}
                      </button>
                    );
                  })()}
                </div>
                <div className="truncate" style={{ fontSize: 11.8, color: "var(--text-secondary)", marginTop: 1 }}>
                  {curTrack ? curTrack.artist : "Ready for lossless playback"}
                </div>
              </motion.div>
            </AnimatePresence>

            {curTrack && (
              <motion.button whileTap={{ scale: 0.84 }} className="icon-btn" onClick={() => handleToggleFavorite(curTrack.id)}>
                <Heart
                  size={15}
                  fill={curTrack.isFavorite ? "var(--rose)" : "none"}
                  color={curTrack.isFavorite ? "var(--rose)" : "currentColor"}
                />
              </motion.button>
            )}
          </div>

          <div style={{ display: "flex", flexDirection: "column", alignItems: "center", gap: 4 }}>
            <div style={{ display: "flex", alignItems: "center", gap: 10 }}>
              <motion.button
                whileTap={{ scale: 0.88 }}
                className={`icon-btn ${playback?.shuffle ? "active" : ""}`}
                style={{ width: 27, height: 27 }}
                onClick={() => api.toggleShuffle().then(() => api.getPlaybackSnapshot().then(setPlayback))}
              >
                <Shuffle size={13} />
              </motion.button>
              <motion.button
                whileTap={{ scale: 0.88 }}
                className="icon-btn"
                style={{ width: 29, height: 29 }}
                onClick={() => {
                  setTrackDirection(-1);
                  api.prevTrack().then(setPlayback);
                }}
              >
                <SkipBack size={16} />
              </motion.button>
              <motion.button
                whileHover={{ scale: 1.07 }}
                whileTap={{ scale: 0.91 }}
                className={`transport-play ${playback?.isPlaying ? "is-playing" : ""}`}
                onClick={() => api.togglePlayPause().then(setPlayback)}
              >
                <AnimatePresence mode="wait">
                  <motion.span
                    key={playback?.isPlaying ? "pause" : "play"}
                    initial={{ scale: 0.55, opacity: 0, rotate: -14 }}
                    animate={{ scale: 1, opacity: 1, rotate: 0 }}
                    exit={{ scale: 0.55, opacity: 0, rotate: 14 }}
                    transition={{ duration: 0.13 }}
                    style={{ display: "inline-flex" }}
                  >
                    {playback?.isPlaying ? <Pause size={16} /> : <Play size={16} style={{ marginLeft: 2 }} />}
                  </motion.span>
                </AnimatePresence>
              </motion.button>
              <motion.button
                whileTap={{ scale: 0.88 }}
                className="icon-btn"
                style={{ width: 29, height: 29 }}
                onClick={() => {
                  setTrackDirection(1);
                  api.nextTrack().then(setPlayback);
                }}
              >
                <SkipForward size={16} />
              </motion.button>
              <motion.button
                whileTap={{ scale: 0.88 }}
                className={`icon-btn ${(playback?.repeatMode ?? 0) > 0 ? "active" : ""}`}
                style={{ width: 27, height: 27 }}
                onClick={() => api.cycleRepeat().then(() => api.getPlaybackSnapshot().then(setPlayback))}
              >
                {playback?.repeatMode === 2 ? <Repeat1 size={13} /> : <Repeat size={13} />}
              </motion.button>
            </div>

            <DockSeekbar
              styleMode={seekbarStyle}
              accentColor={albumPalette.accentHex}
              onSeek={(ms) => api.seekTo(ms)}
            />
          </div>

          <div style={{ display: "flex", alignItems: "center", justifyContent: "flex-end", gap: 3 }}>
            <button
              className={`icon-btn ${inspectorOpen && inspectorTab === "lyrics" ? "active" : ""}`}
              title={t(lang, "lyrics")}
              onClick={() => openInspector("lyrics")}
            >
              <Mic2 size={15} />
            </button>

            <button
              className={`icon-btn ${inspectorOpen && inspectorTab === "queue" ? "active" : ""}`}
              title={t(lang, "queue")}
              onClick={() => openInspector("queue")}
            >
              <ListMusic size={15} />
            </button>

            <button
              className={`icon-btn ${dsp?.enabled && !playback?.exclusiveMode ? "active" : ""}`}
              title={t(lang, "dspStudio")}
              onClick={() => navigateTo("dsp")}
            >
              <Sliders size={15} />
            </button>

            <button
              className={`icon-btn ${outputModalOpen || playback?.exclusiveMode || onlinePeerCount > 0 ? "active" : ""}`}
              title="Audio Output, Signal Path & Connect"
              onClick={() => {
                if (outputModalOpen) {
                  setOutputModalOpen(false);
                } else {
                  api.listOutputDevices().then(setDevices);
                  refreshConnect();
                  setOutputModalOpen(true);
                }
              }}
            >
              <Speaker size={15} />
            </button>

            <div
              data-no-expand="true"
              style={{ display: "flex", alignItems: "center", gap: 5, marginLeft: 4, width: 112 }}
              onWheel={(e) => {
                if (!playback) return;
                const next = Math.max(0, Math.min(1, playback.volume + (e.deltaY < 0 ? 0.04 : -0.04)));
                api.setVolume(next);
              }}
            >
              <button
                className="icon-btn"
                style={{ width: 26, height: 26 }}
                onClick={() => playback && api.setMuted(!playback.muted)}
              >
                {playback?.muted || (playback?.volume ?? 1) < 0.01 ? <VolumeX size={14} /> : <Volume2 size={14} />}
              </button>
              <PrecisionFader
                min={0}
                max={1}
                step={0.01}
                value={playback?.muted ? 0 : playback?.volume ?? 0.85}
                onChange={(v) => api.setVolume(v)}
              />
            </div>
          </div>
        </footer>
        </>
        )}
        </div>

        {/* Live Indexing Progress Pill */}
        <AnimatePresence>
          {(scanning || scanProgress) && (
            <motion.div
              initial={{ opacity: 0, y: -10 }}
              animate={{ opacity: 1, y: 0 }}
              exit={{ opacity: 0, y: -10 }}
              className="liquid-glass-popover"
              style={{
                position: "fixed",
                top: 16,
                right: 120,
                zIndex: 85,
                width: 296,
                padding: "10px 14px",
                borderRadius: 14,
                display: "flex",
                flexDirection: "column",
                gap: 6,
              }}
            >
              <div style={{ display: "flex", alignItems: "center", justifyContent: "space-between", fontSize: 12 }}>
                <span style={{ display: "flex", alignItems: "center", gap: 7, fontWeight: 600 }}>
                  <RefreshCw size={12} className="spin-slow" style={{ color: "var(--rose)" }} />
                  {scanProgress?.phase === "discovering"
                    ? "Discovering audio files…"
                    : `Indexing ${scanProgress?.scanned ?? 0} / ${scanProgress?.total ?? 0}`}
                </span>
                {scanProgress && scanProgress.total > 0 && (
                  <span className="mono" style={{ fontSize: 10.5, color: "var(--text-secondary)" }}>
                    {Math.round((scanProgress.scanned / scanProgress.total) * 100)}%
                  </span>
                )}
              </div>
              {scanProgress && scanProgress.total > 0 && (
                <div style={{ height: 3, borderRadius: 999, background: "rgba(255,255,255,0.12)", overflow: "hidden" }}>
                  <div
                    style={{
                      width: `${Math.min(100, (scanProgress.scanned / scanProgress.total) * 100)}%`,
                      height: "100%",
                      background: "#ffffff",
                      transition: "width 120ms linear",
                    }}
                  />
                </div>
              )}
              {scanProgress?.currentFile && (
                <div className="mono truncate" style={{ fontSize: 10, color: "var(--text-tertiary)" }}>
                  {scanProgress.currentFile}
                </div>
              )}
            </motion.div>
          )}
        </AnimatePresence>

        {/* Native Drag-and-Drop Overlay */}
        <AnimatePresence>
          {dragOver && (
            <motion.div
              initial={{ opacity: 0 }}
              animate={{ opacity: 1 }}
              exit={{ opacity: 0 }}
              className="liquid-glass-popover"
              style={{
                position: "fixed",
                inset: 16,
                zIndex: 90,
                borderRadius: 22,
                border: "1.5px dashed rgba(255,255,255,0.45)",
                display: "flex",
                flexDirection: "column",
                alignItems: "center",
                justifyContent: "center",
                gap: 12,
                pointerEvents: "none",
              }}
            >
              <Upload size={34} style={{ color: "#ffffff" }} />
              <div style={{ fontFamily: "var(--font-display)", fontSize: 20, fontWeight: 700 }}>
                Drop Music Folders or Lossless Tracks
              </div>
              <div style={{ fontSize: 13, color: "var(--text-secondary)" }}>
                FLAC · WAV · ALAC · MP3 · AAC · OGG · AIFF · DSD
              </div>
            </motion.div>
          )}
        </AnimatePresence>

        {/* Right-Click Track Context Menu (Spring Animated) */}
        <AnimatePresence>
          {ctxMenu && (
            <motion.div
              key={`${ctxMenu.x}-${ctxMenu.y}`}
              initial={{ opacity: 0, scale: 0.92, y: -4 }}
              animate={{ opacity: 1, scale: 1, y: 0 }}
              exit={{ opacity: 0, scale: 0.94 }}
              transition={{ type: "spring", stiffness: 520, damping: 34 }}
              className="popover-menu liquid-glass-popover"
              style={{ position: "fixed", left: ctxMenu.x, top: ctxMenu.y, zIndex: 95, transformOrigin: "top left" }}
              onClick={(e) => e.stopPropagation()}
            >
              <button
                className="menu-item"
                onClick={() => {
                  const idx = filteredTracks.findIndex((x) => x.id === ctxMenu.track.id);
                  if (idx >= 0) playTrackList(filteredTracks, idx);
                  setCtxMenu(null);
                }}
              >
                <span style={{ display: "flex", alignItems: "center", gap: 9 }}>
                  <Play size={13} /> Play Now
                </span>
              </button>
              <button
                className="menu-item"
                onClick={() => {
                  api.queuePlayNext(ctxMenu.track.id).then((q) => {
                    setQueue(q);
                    showToast(`Up next: ${ctxMenu.track.title}`);
                  });
                  setCtxMenu(null);
                }}
              >
                <span style={{ display: "flex", alignItems: "center", gap: 9 }}>
                  <ListPlus size={13} /> {t(lang, "playNext")}
                </span>
              </button>
              <button
                className="menu-item"
                onClick={() => {
                  handleToggleFavorite(ctxMenu.track.id);
                  setCtxMenu(null);
                }}
              >
                <span style={{ display: "flex", alignItems: "center", gap: 9 }}>
                  <Heart size={13} /> {ctxMenu.track.isFavorite ? "Remove Favorite" : "Add to Favorites"}
                </span>
              </button>

              {playlists.length > 0 && (
                <>
                  <div className="menu-sep" />
                  {playlists.slice(0, 5).map((pl) => (
                    <button
                      key={pl.id}
                      className="menu-item"
                      onClick={async () => {
                        const updated = await api.addToPlaylist(pl.id, ctxMenu.track.id);
                        setPlaylists(updated);
                        showToast(`Added to ${pl.name}`);
                        setCtxMenu(null);
                      }}
                    >
                      <span style={{ display: "flex", alignItems: "center", gap: 9 }}>
                        <Plus size={12} /> Add to “{pl.name}”
                      </span>
                    </button>
                  ))}
                </>
              )}

              <div className="menu-sep" />
              <button
                className="menu-item"
                onClick={() => {
                  setSpekTrack(ctxMenu.track);
                  setCtxMenu(null);
                }}
              >
                <span style={{ display: "flex", alignItems: "center", gap: 9 }}>
                  <Activity size={13} /> {lang === "zh" ? "Spek 频谱鉴真分析" : "Spek Spectrogram Analysis"}
                </span>
              </button>
              <button
                className="menu-item"
                onClick={() => {
                  api.showInFolder(ctxMenu.track.cueSourcePath || ctxMenu.track.path).catch(() => {});
                  setCtxMenu(null);
                }}
              >
                <span style={{ display: "flex", alignItems: "center", gap: 9 }}>
                  <ExternalLink size={13} /> Show in Explorer
                </span>
              </button>
            </motion.div>
          )}
        </AnimatePresence>

        {/* Fullscreen Immersive Stage */}
        <AnimatePresence>
          {fullscreen && playback && (
            <FullscreenStage
              playback={playback}
              palette={albumPalette}
              lyrics={lyrics}
              seekbarStyle={seekbarStyle}
              visualMode={visualMode}
              trackDirection={trackDirection}
              onToggleVisualMode={handleToggleVisualMode}
              onCycleSeekbarStyle={handleCycleSeekbarStyle}
              onClose={() => setFullscreen(false)}
              onTogglePlay={() => api.togglePlayPause().then(setPlayback)}
              onNext={() => {
                setTrackDirection(1);
                api.nextTrack().then(setPlayback);
              }}
              onPrev={() => {
                setTrackDirection(-1);
                api.prevTrack().then(setPlayback);
              }}
              onSeek={(ms) => api.seekTo(ms)}
              onToggleShuffle={() => api.toggleShuffle().then(() => api.getPlaybackSnapshot().then(setPlayback))}
              onCycleRepeat={() => api.cycleRepeat().then(() => api.getPlaybackSnapshot().then(setPlayback))}
              onToggleFavorite={() => curTrack && handleToggleFavorite(curTrack.id)}
              onOpenDsp={() => {
                setFullscreen(false);
                navigateTo("dsp");
              }}
              onOpenOutput={() => {
                api.listOutputDevices().then(setDevices);
                refreshConnect();
                setOutputModalOpen(true);
              }}
              onOpenSpek={() => curTrack && setSpekTrack(curTrack)}
              onPlaybackUpdated={setPlayback}
              onVolumeChange={(v) => api.setVolume(v)}
            />
          )}
        </AnimatePresence>

        {/* Control Center: Audio Output, Signal Path & AURALIS Connect */}
        <AnimatePresence>
          {outputModalOpen && playback && (
            <OutputModal
              playback={playback}
              devices={devices}
              connect={connect}
              lang={lang}
              onSelectDevice={(id) => api.setOutputDevice(id).then(setPlayback)}
              onToggleExclusive={(ex) => api.setExclusiveMode(ex).then(setPlayback)}
              onOpenSpek={() => curTrack && setSpekTrack(curTrack)}
              onOpenConnectPage={() => setNav("connect")}
              onClose={() => setOutputModalOpen(false)}
            />
          )}
        </AnimatePresence>

        {/* Spek Full-Track Spectrogram Authenticity Modal */}
        <AnimatePresence>
          {spekTrack && (
            <SpekModal
              track={spekTrack}
              lang={lang}
              onClose={() => setSpekTrack(null)}
              onToast={showToast}
            />
          )}
        </AnimatePresence>

        {/* Create Playlist Modal */}
        <AnimatePresence>
          {creatingPlaylist && (
            <motion.div
              className="modal-backdrop"
              initial={{ opacity: 0 }}
              animate={{ opacity: 1 }}
              exit={{ opacity: 0 }}
              onClick={() => setCreatingPlaylist(false)}
            >
              <motion.div
                className="modal-sheet liquid-glass-popover"
                initial={{ opacity: 0, scale: 0.96, y: 8 }}
                animate={{ opacity: 1, scale: 1, y: 0 }}
                exit={{ opacity: 0, scale: 0.97 }}
                style={{ width: 370 }}
                onClick={(e) => e.stopPropagation()}
              >
                <div style={{ fontFamily: "var(--font-display)", fontSize: 17, fontWeight: 700, marginBottom: 12 }}>
                  {t(lang, "newPlaylist")}
                </div>
                <input
                  autoFocus
                  className="studio-input"
                  value={newPlaylistName}
                  onChange={(e) => setNewPlaylistName(e.target.value)}
                  onKeyDown={(e) => e.key === "Enter" && handleCreatePlaylist()}
                  placeholder="e.g. Late Night Lossless"
                  style={{ width: "100%", height: 36, marginBottom: 16 }}
                />
                <div style={{ display: "flex", justifyContent: "flex-end", gap: 8 }}>
                  <button className="btn-apple-glass" onClick={() => setCreatingPlaylist(false)}>
                    {t(lang, "cancel")}
                  </button>
                  <button className="btn-apple-primary" onClick={handleCreatePlaylist}>
                    {t(lang, "create")}
                  </button>
                </div>
              </motion.div>
            </motion.div>
          )}
        </AnimatePresence>

        {/* Incoming One-Tap Pair Approval Modal */}
        <AnimatePresence>
          {connect?.pendingPairRequest && (
            <motion.div className="modal-backdrop" initial={{ opacity: 0 }} animate={{ opacity: 1 }} exit={{ opacity: 0 }}>
              <motion.div
                className="modal-sheet liquid-glass-popover"
                initial={{ opacity: 0, scale: 0.95 }}
                animate={{ opacity: 1, scale: 1 }}
                style={{ width: 410, textAlign: "center" }}
              >
                <div style={{ fontFamily: "var(--font-display)", fontSize: 18, fontWeight: 700, marginBottom: 6 }}>
                  {t(lang, "pairRequestTitle")}
                </div>
                <div style={{ fontSize: 12.8, color: "var(--text-secondary)", marginBottom: 16 }}>
                  {connect.pendingPairRequest.requesterName} wants to pair with this PC. Confirm verification code:
                </div>
                <div
                  className="mono"
                  style={{
                    fontSize: 36,
                    fontWeight: 700,
                    letterSpacing: "0.24em",
                    padding: "14px 0",
                    borderRadius: 14,
                    background: "rgba(255,255,255,0.06)",
                    marginBottom: 18,
                  }}
                >
                  {connect.pendingPairRequest.verifyCode}
                </div>
                <div style={{ display: "flex", justifyContent: "center", gap: 10 }}>
                  <button
                    className="btn-apple-glass"
                    onClick={() =>
                      api.respondPairRequest(connect.pendingPairRequest!.requestId, false).then(setConnect)
                    }
                  >
                    {t(lang, "decline")}
                  </button>
                  <button
                    className="btn-apple-primary"
                    onClick={() =>
                      api.respondPairRequest(connect.pendingPairRequest!.requestId, true).then(setConnect)
                    }
                  >
                    {t(lang, "approve")}
                  </button>
                </div>
              </motion.div>
            </motion.div>
          )}
        </AnimatePresence>

        {/* Centered Dynamic-Island Style Floating Toast */}
        <div
          style={{
            position: "fixed",
            top: 16,
            left: 0,
            right: 0,
            zIndex: 96,
            display: "flex",
            justifyContent: "center",
            pointerEvents: "none",
          }}
        >
          <AnimatePresence>
            {toastMsg && (
              <motion.div
                key={toastMsg}
                initial={{ opacity: 0, y: -14, scale: 0.92 }}
                animate={{ opacity: 1, y: 0, scale: 1 }}
                exit={{ opacity: 0, y: -10, scale: 0.94 }}
                transition={{ type: "spring", stiffness: 460, damping: 32 }}
                className="liquid-glass-popover"
                style={{
                  padding: "8px 18px",
                  borderRadius: 999,
                  fontSize: 12.5,
                  fontWeight: 560,
                  display: "inline-flex",
                  alignItems: "center",
                  gap: 8,
                }}
              >
                <span className="status-dot playing" />
                <span>{toastMsg}</span>
              </motion.div>
            )}
          </AnimatePresence>
        </div>
      </div>
    </MotionConfig>
  );
}
