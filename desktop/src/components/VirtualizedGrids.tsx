import React, { useEffect, useRef, useState } from "react";
import { Disc3, Music, Play, X } from "lucide-react";
import { coverUrl } from "../api";
import { Lang, t } from "../i18n";
import type { Track } from "../types";

export interface AlbumSummary {
  name: string;
  artist: string;
  cover?: string | null;
  tracks: Track[];
  year?: number | null;
  newest: number;
}

export interface ArtistSummary {
  name: string;
  cover?: string | null;
  tracks: Track[];
  albums: Set<string>;
}

/**
 * Shared responsive virtualized grid hook:
 * Computes column count from container width & mounts ONLY the visible rows + overscan
 * so switching to Albums or Artists with 500+ entries is 0ms instantaneous!
 */
function useVirtualizedGrid(
  totalItems: number,
  minTileWidth: number,
  gapX: number,
  gapY: number,
  extraMetaHeight: number,
  scrollContainerRef: React.RefObject<HTMLElement>,
  wrapRef: React.RefObject<HTMLDivElement>
) {
  const [layout, setLayout] = useState({ cols: 5, rowHeight: 260, startRow: 0, endRow: 8 });

  useEffect(() => {
    const scroller = scrollContainerRef.current;
    const wrap = wrapRef.current;
    if (!scroller || !wrap) return;

    let rafId = 0;
    const compute = () => {
      rafId = 0;
      const width = wrap.clientWidth || scroller.clientWidth || 960;
      const cols = Math.max(2, Math.floor((width + gapX) / (minTileWidth + gapX)));
      const tileW = (width - gapX * (cols - 1)) / cols;
      const rowHeight = Math.ceil(tileW + extraMetaHeight + gapY);
      const totalRows = Math.ceil(totalItems / cols);

      const scrollerRect = scroller.getBoundingClientRect();
      const wrapRect = wrap.getBoundingClientRect();
      const offsetTop = Math.max(0, scrollerRect.top - wrapRect.top);
      const viewH = scroller.clientHeight || 800;

      const startRow = Math.max(0, Math.floor(offsetTop / rowHeight) - 2);
      const endRow = Math.min(totalRows, Math.ceil((offsetTop + viewH) / rowHeight) + 2);

      setLayout((prev) =>
        prev.cols === cols &&
        prev.rowHeight === rowHeight &&
        prev.startRow === startRow &&
        prev.endRow === endRow
          ? prev
          : { cols, rowHeight, startRow, endRow }
      );
    };

    const schedule = () => {
      if (!rafId) rafId = requestAnimationFrame(compute);
    };

    const ro = new ResizeObserver(schedule);
    ro.observe(wrap);
    scroller.addEventListener("scroll", schedule, { passive: true });
    compute();

    return () => {
      if (rafId) cancelAnimationFrame(rafId);
      ro.disconnect();
      scroller.removeEventListener("scroll", schedule);
    };
  }, [totalItems, minTileWidth, gapX, gapY, extraMetaHeight, scrollContainerRef, wrapRef]);

  return layout;
}

export const VirtualizedAlbumGrid: React.FC<{
  albums: AlbumSummary[];
  scrollContainerRef: React.RefObject<HTMLElement>;
  onSelectAlbum: (name: string) => void;
  onPlayAlbum: (tracks: Track[]) => void;
}> = React.memo(({ albums, scrollContainerRef, onSelectAlbum, onPlayAlbum }) => {
  const wrapRef = useRef<HTMLDivElement>(null);
  const { cols, rowHeight, startRow, endRow } = useVirtualizedGrid(
    albums.length,
    186,
    22,
    26,
    50,
    scrollContainerRef,
    wrapRef
  );

  const totalRows = Math.ceil(albums.length / cols);
  const totalHeight = totalRows * rowHeight;
  const startIdx = startRow * cols;
  const endIdx = Math.min(albums.length, endRow * cols);
  const visible = albums.slice(startIdx, endIdx);

  return (
    <div ref={wrapRef} style={{ position: "relative", minHeight: totalHeight }}>
      <div
        style={{
          transform: `translate3d(0, ${startRow * rowHeight}px, 0)`,
          display: "grid",
          gridTemplateColumns: `repeat(${cols}, minmax(0, 1fr))`,
          gap: "26px 22px",
          willChange: "transform",
        }}
      >
        {visible.map((al) => {
          const art = coverUrl(al.cover);
          return (
            <div key={al.name} className="album-tile" onClick={() => onSelectAlbum(al.name)}>
              <div className="album-art-frame">
                {art ? (
                  <img src={art} alt="" loading="lazy" decoding="async" />
                ) : (
                  <div style={{ width: "100%", height: "100%", display: "flex", alignItems: "center", justifyContent: "center" }}>
                    <Disc3 size={38} style={{ opacity: 0.2 }} />
                  </div>
                )}
                <button
                  className="album-fab"
                  onClick={(e) => {
                    e.stopPropagation();
                    onPlayAlbum(al.tracks);
                  }}
                >
                  <Play size={15} fill="#ffffff" color="#ffffff" style={{ marginLeft: 2 }} />
                </button>
              </div>
              <div className="truncate" style={{ fontWeight: 600, fontSize: 13.5 }}>
                {al.name}
              </div>
              <div className="truncate" style={{ fontSize: 12, color: "var(--text-secondary)", marginTop: 2 }}>
                {al.artist} {al.year ? `· ${al.year}` : ""}
              </div>
            </div>
          );
        })}
      </div>
    </div>
  );
});

export const VirtualizedArtistGrid: React.FC<{
  artists: ArtistSummary[];
  lang: Lang;
  scrollContainerRef: React.RefObject<HTMLElement>;
  onSelectArtist: (name: string) => void;
}> = React.memo(({ artists, lang, scrollContainerRef, onSelectArtist }) => {
  const wrapRef = useRef<HTMLDivElement>(null);
  const { cols, rowHeight, startRow, endRow } = useVirtualizedGrid(
    artists.length,
    182,
    22,
    26,
    54,
    scrollContainerRef,
    wrapRef
  );

  const totalRows = Math.ceil(artists.length / cols);
  const totalHeight = totalRows * rowHeight;
  const startIdx = startRow * cols;
  const endIdx = Math.min(artists.length, endRow * cols);
  const visible = artists.slice(startIdx, endIdx);

  return (
    <div ref={wrapRef} style={{ position: "relative", minHeight: totalHeight }}>
      <div
        style={{
          transform: `translate3d(0, ${startRow * rowHeight}px, 0)`,
          display: "grid",
          gridTemplateColumns: `repeat(${cols}, minmax(0, 1fr))`,
          gap: "26px 22px",
          willChange: "transform",
        }}
      >
        {visible.map((ar) => {
          const art = coverUrl(ar.cover);
          return (
            <div
              key={ar.name}
              className="album-tile"
              style={{ textAlign: "center" }}
              onClick={() => onSelectArtist(ar.name)}
            >
              <div
                className="album-art-frame"
                style={{ borderRadius: "50%", width: "86%", margin: "0 auto 10px" }}
              >
                {art ? (
                  <img src={art} alt="" loading="lazy" decoding="async" />
                ) : (
                  <div
                    style={{
                      width: "100%",
                      height: "100%",
                      display: "flex",
                      alignItems: "center",
                      justifyContent: "center",
                      fontSize: 30,
                      fontWeight: 650,
                      opacity: 0.35,
                    }}
                  >
                    {ar.name.slice(0, 1).toUpperCase()}
                  </div>
                )}
              </div>
              <div className="truncate" style={{ fontWeight: 600, fontSize: 13.5 }}>
                {ar.name}
              </div>
              <div style={{ fontSize: 11.8, color: "var(--text-secondary)", marginTop: 2 }}>
                {ar.tracks.length} {t(lang, "tracksCount")} · {ar.albums.size} {t(lang, "albumsCount")}
              </div>
            </div>
          );
        })}
      </div>
    </div>
  );
});

const QUEUE_ROW_H = 48;

export const VirtualizedQueueList: React.FC<{
  queue: Track[];
  currentIndex: number;
  lang: Lang;
  onPlayIndex: (idx: number) => void;
  onRemoveIndex: (idx: number) => void;
}> = React.memo(({ queue, currentIndex, lang, onPlayIndex, onRemoveIndex }) => {
  const scrollRef = useRef<HTMLDivElement>(null);
  const [range, setRange] = useState<[number, number]>([0, Math.min(queue.length, 30)]);

  useEffect(() => {
    const el = scrollRef.current;
    if (!el) return;
    let rafId = 0;
    const compute = () => {
      rafId = 0;
      const top = el.scrollTop;
      const viewH = el.clientHeight || 600;
      const start = Math.max(0, Math.floor(top / QUEUE_ROW_H) - 6);
      const end = Math.min(queue.length, Math.ceil((top + viewH) / QUEUE_ROW_H) + 8);
      setRange((prev) => (prev[0] === start && prev[1] === end ? prev : [start, end]));
    };
    const onScroll = () => {
      if (!rafId) rafId = requestAnimationFrame(compute);
    };
    compute();
    el.addEventListener("scroll", onScroll, { passive: true });
    return () => {
      if (rafId) cancelAnimationFrame(rafId);
      el.removeEventListener("scroll", onScroll);
    };
  }, [queue.length]);

  const [startIdx, endIdx] = range;
  const clampedEnd = Math.min(queue.length, Math.max(endIdx, startIdx));
  const visible = queue.slice(startIdx, clampedEnd);

  return (
    <div ref={scrollRef} className="hide-scrollbar" style={{ flex: 1, overflowY: "auto" }}>
      <div className="menu-label" style={{ paddingLeft: 6, marginBottom: 4 }}>
        {t(lang, "upNext")} · {queue.length}
      </div>
      <div style={{ position: "relative", minHeight: queue.length * QUEUE_ROW_H }}>
        <div
          style={{
            transform: `translate3d(0, ${startIdx * QUEUE_ROW_H}px, 0)`,
            display: "flex",
            flexDirection: "column",
            gap: 2,
          }}
        >
          {visible.map((qItem, offset) => {
            const idx = startIdx + offset;
            const isCur = idx === currentIndex;
            const art = coverUrl(qItem.coverPath);
            return (
              <div
                key={`${qItem.id}-${idx}`}
                onClick={() => onPlayIndex(idx)}
                style={{
                  height: QUEUE_ROW_H - 2,
                  display: "flex",
                  alignItems: "center",
                  gap: 10,
                  padding: "0 8px",
                  borderRadius: 9,
                  cursor: "pointer",
                  background: isCur ? "var(--surface-active)" : "transparent",
                }}
              >
                <div className="track-thumb" style={{ width: 34, height: 34 }}>
                  {art ? <img src={art} alt="" loading="lazy" decoding="async" /> : <Music size={12} style={{ opacity: 0.3 }} />}
                </div>
                <div style={{ minWidth: 0, flex: 1 }}>
                  <div
                    className="truncate"
                    style={{
                      fontSize: 12.5,
                      fontWeight: isCur ? 620 : 500,
                      color: isCur ? "var(--rose)" : "var(--text-primary)",
                    }}
                  >
                    {qItem.title}
                  </div>
                  <div className="truncate" style={{ fontSize: 11.2, color: "var(--text-secondary)" }}>
                    {qItem.artist}
                  </div>
                </div>
                <button
                  className="icon-btn"
                  style={{ width: 22, height: 22 }}
                  onClick={(e) => {
                    e.stopPropagation();
                    onRemoveIndex(idx);
                  }}
                >
                  <X size={11} />
                </button>
              </div>
            );
          })}
        </div>
      </div>
    </div>
  );
});
