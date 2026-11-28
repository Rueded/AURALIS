import os
import sys
import re
import json
import mimetypes
import subprocess
import threading
import time
import socket
import webbrowser
import psutil
from datetime import datetime, timedelta
from queue import Queue
from flask import Flask, Response, jsonify, request, abort, render_template_string
from watchdog.observers import Observer
from watchdog.events import FileSystemEventHandler
from mutagen import File as MutagenFile
from mutagen.id3 import TXXX
from mutagen.mp4 import MP4FreeForm
from send2trash import send2trash

# ================= 1. 路径与持久化配置管理 =================
# 兼容 PyInstaller 打包后的 exe 所在目录识别
if getattr(sys, 'frozen', False):
    BASE_DIR = os.path.dirname(sys.executable)
else:
    BASE_DIR = os.path.dirname(os.path.abspath(__file__))

CONFIG_FILE = os.path.join(BASE_DIR, "config.json")
DATE_INDEX_FILE = os.path.join(BASE_DIR, "date_added_index.json")
ENCRYPTED_EXT = ".ncm"
SUPPORTED_AUDIO_FORMATS = {
    "flac": ".flac",
    "mp3": ".mp3",
    "m4a": ".m4a",
    "ogg": ".ogg",
    "opus": ".opus",
    "wav": ".wav",
    "aiff": ".aiff",
}
STREAM_CHUNK_BYTES = 256 * 1024  # 256KB 大块流式传输，避免 Werkzeug 默认 8KB 导致高系统调用开销


def find_default_tool(exe_name: str, fallback: str) -> str:
    """查找随程序分发的外部工具；兼容根目录、tools 目录和 FFmpeg 标准 bin 目录。"""
    candidates = [
        os.path.join(BASE_DIR, exe_name),
        os.path.join(BASE_DIR, "tools", exe_name),
        os.path.join(BASE_DIR, "tools", "ffmpeg", "bin", exe_name),
        os.path.join(BASE_DIR, "tools", "bin", exe_name),
        os.path.join(BASE_DIR, "ffmpeg", "bin", exe_name),
    ]
    for candidate in candidates:
        if os.path.isfile(candidate):
            return os.path.abspath(candidate)

    try:
        import shutil
        located = shutil.which(exe_name)
        if located:
            return os.path.abspath(located)
    except Exception:
        pass
    return fallback


def resolve_configured_tool(configured_path: str, exe_name: str, fallback: str) -> str:
    """解析 config.json 中保存的工具路径；相对路径以 EXE 所在目录为基准。"""
    configured_path = (configured_path or "").strip()
    if configured_path:
        if os.path.isfile(configured_path):
            return os.path.abspath(configured_path)
        relative_candidate = os.path.join(BASE_DIR, configured_path)
        if os.path.isfile(relative_candidate):
            return os.path.abspath(relative_candidate)
    return find_default_tool(exe_name, fallback)


DEFAULT_CONFIG = {
    "ncm_exe_path": find_default_tool("ncm-mp3.exe", ""),
    "ffmpeg_path": find_default_tool("ffmpeg.exe", "ffmpeg"),
    "work_folders": [
        os.path.expanduser(r"~\Music")
    ],
    "reference_lufs": -18.0,
    "audio_formats": ["flac", "mp3", "m4a", "ogg", "opus", "wav", "aiff"],
    "api_port": 5000,
    "auto_open_browser": True
}

CONFIG_LOCK = threading.Lock()
CONFIG = {}


def load_config():
    global CONFIG
    with CONFIG_LOCK:
        if os.path.exists(CONFIG_FILE):
            try:
                with open(CONFIG_FILE, "r", encoding="utf-8") as f:
                    loaded = json.load(f)
                CONFIG = {**DEFAULT_CONFIG, **loaded}
            except Exception:
                CONFIG = DEFAULT_CONFIG.copy()
        else:
            CONFIG = DEFAULT_CONFIG.copy()
            save_config_unlocked()

        CONFIG["ncm_exe_path"] = resolve_configured_tool(
            CONFIG.get("ncm_exe_path", ""), "ncm-mp3.exe", ""
        )
        CONFIG["ffmpeg_path"] = resolve_configured_tool(
            CONFIG.get("ffmpeg_path", ""), "ffmpeg.exe", "ffmpeg"
        )


def save_config_unlocked():
    try:
        with open(CONFIG_FILE, "w", encoding="utf-8") as f:
            json.dump(CONFIG, f, ensure_ascii=False, indent=2)
    except Exception as e:
        print(f"保存配置失败: {e}")


def save_config():
    with CONFIG_LOCK:
        save_config_unlocked()


load_config()

# ================= 2. 全局状态 =================
G_QUEUE = Queue()
G_STATUS = {}       # { filename: status_str }
G_LOCK = threading.Lock()
QUEUED_FILES = set()

TOTAL_DONE = 0
TOTAL_FAILED = 0
PROCESS_TIMES = []
START_TIME = datetime.now()

_DATE_INDEX_LOCK = threading.Lock()
_date_index_cache = None

SUBPROCESS_FLAGS = (subprocess.CREATE_NO_WINDOW | subprocess.BELOW_NORMAL_PRIORITY_CLASS) if os.name == 'nt' else 0


# ================= 3. 网络与工具函数 =================
def get_all_ips():
    addrs = []
    try:
        for iface, snics in psutil.net_if_addrs().items():
            for snic in snics:
                if snic.family == socket.AF_INET and not snic.address.startswith("127."):
                    addrs.append({"iface": iface, "ip": snic.address})
    except Exception:
        pass
    return addrs


def get_local_ip():
    try:
        s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        s.connect(("8.8.8.8", 80))
        ip = s.getsockname()[0]
        s.close()
        return ip
    except Exception:
        return "127.0.0.1"


_TOOL_CACHE = {}


def check_tool_available(cmd_or_path: str) -> bool:
    if not cmd_or_path:
        return False
    if os.path.isfile(cmd_or_path):
        return True
    now = time.time()
    hit = _TOOL_CACHE.get(cmd_or_path)
    if hit and now - hit[1] < 60:
        return hit[0]
    try:
        subprocess.run([cmd_or_path, "-version"], capture_output=True, creationflags=SUBPROCESS_FLAGS, timeout=3)
        ok = True
    except Exception:
        ok = False
    _TOOL_CACHE[cmd_or_path] = (ok, now)
    return ok


def enabled_audio_extensions():
    selected = CONFIG.get("audio_formats", DEFAULT_CONFIG["audio_formats"])
    return {
        SUPPORTED_AUDIO_FORMATS[name]
        for name in selected
        if name in SUPPORTED_AUDIO_FORMATS
    }


def is_enabled_audio_file(file_path: str) -> bool:
    return os.path.splitext(file_path)[1].lower() in enabled_audio_extensions()


# ================= 3.5 "加入库时间"持久化索引 =================
def _load_date_index():
    global _date_index_cache
    if _date_index_cache is not None:
        return _date_index_cache
    if os.path.exists(DATE_INDEX_FILE):
        try:
            with open(DATE_INDEX_FILE, "r", encoding="utf-8") as f:
                _date_index_cache = json.load(f)
        except Exception:
            _date_index_cache = {}
    else:
        _date_index_cache = {}
    return _date_index_cache


def _save_date_index():
    try:
        tmp = DATE_INDEX_FILE + ".tmp"
        with open(tmp, "w", encoding="utf-8") as f:
            json.dump(_date_index_cache, f, ensure_ascii=False)
        os.replace(tmp, DATE_INDEX_FILE)
    except Exception:
        pass


# ================= 3.6 曲库快照缓存 / 传输让路 =================
LIB_CACHE_TTL = 5.0
_LIB_LOCK = threading.Lock()
_LIB_CACHE = {"t": 0.0, "songs": None, "count": 0, "bytes": 0}


def invalidate_library_cache():
    with _LIB_LOCK:
        _LIB_CACHE["t"] = 0.0


def get_library(force: bool = False) -> dict:
    now = time.time()
    with _LIB_LOCK:
        if not force and _LIB_CACHE["songs"] is not None and now - _LIB_CACHE["t"] < LIB_CACHE_TTL:
            return _LIB_CACHE

    allowed_exts = tuple(enabled_audio_extensions())
    songs, seen, total_bytes = [], set(), 0
    index = _load_date_index()
    dirty = False

    for folder in CONFIG.get("work_folders", []):
        if not os.path.exists(folder):
            continue
        try:
            entries = list(os.scandir(folder))
        except Exception:
            continue
        names_lower = {e.name.lower() for e in entries}
        for entry in entries:
            if not entry.is_file():
                continue
            name_low = entry.name.lower()
            if not allowed_exts or not name_low.endswith(allowed_exts) or entry.name in seen:
                continue
            seen.add(entry.name)
            pure_name = os.path.splitext(entry.name)[0]
            stat = entry.stat()
            with _DATE_INDEX_LOCK:
                if entry.name not in index:
                    index[entry.name] = int(stat.st_mtime)
                    dirty = True
                date_added = index[entry.name]
            total_bytes += stat.st_size
            songs.append({
                "filename": entry.name,
                "size": stat.st_size,
                "has_lrc": (pure_name + ".lrc").lower() in names_lower,
                "dateModified": date_added,
            })

    if dirty:
        with _DATE_INDEX_LOCK:
            _save_date_index()

    with _LIB_LOCK:
        _LIB_CACHE.update({"t": time.time(), "songs": songs, "count": len(songs), "bytes": total_bytes})
        return _LIB_CACHE


ACTIVE_DL = 0
_ACTIVE_DL_LOCK = threading.Lock()


def _dl_begin():
    global ACTIVE_DL
    with _ACTIVE_DL_LOCK:
        ACTIVE_DL += 1


def _dl_end():
    global ACTIVE_DL
    with _ACTIVE_DL_LOCK:
        ACTIVE_DL = max(0, ACTIVE_DL - 1)


class TrackedBody:
    """包住下载响应生成器：无论传完或客户端中途断开，都能准确递减并发下载计数。"""
    def __init__(self, inner):
        self._inner = inner
        self._it = None
        self._done = False
        _dl_begin()

    def __iter__(self):
        return self

    def __next__(self):
        if self._it is None:
            self._it = iter(self._inner)
        try:
            return next(self._it)
        except BaseException:
            self._finish()
            raise

    def close(self):
        try:
            c = getattr(self._inner, "close", None)
            if c:
                c()
        finally:
            self._finish()

    def _finish(self):
        if not self._done:
            self._done = True
            _dl_end()

    def __del__(self):
        self._finish()


def wait_if_transferring(max_wait: float = 600.0):
    waited = 0.0
    while ACTIVE_DL > 0 and waited < max_wait:
        time.sleep(0.5)
        waited += 0.5


# ================= 4. 音频处理核心逻辑 =================
def has_replaygain(file_path: str) -> bool:
    """检查音频是否已有 ReplayGain Track Gain，按文件格式读取对应标签。"""
    try:
        ext = os.path.splitext(file_path)[1].lower()
        audio = MutagenFile(file_path)
        if audio is None or audio.tags is None:
            return False
        if ext in (".mp3", ".wav", ".aiff"):
            return any(
                frame.FrameID == "TXXX" and
                str(getattr(frame, "desc", "")).upper() == "REPLAYGAIN_TRACK_GAIN"
                for frame in audio.tags.values()
            )
        if ext == ".m4a":
            key = "----:com.apple.iTunes:REPLAYGAIN_TRACK_GAIN"
            return key in audio.tags
        return "REPLAYGAIN_TRACK_GAIN" in audio.tags
    except Exception:
        return False


def measure_loudness(file_path):
    ffmpeg_cmd = CONFIG.get("ffmpeg_path") or "ffmpeg"
    result = subprocess.run(
        [ffmpeg_cmd, "-i", file_path, "-af", "ebur128=peak=true", "-f", "null", "-"],
        capture_output=True, text=True, encoding='utf-8', errors='replace',
        creationflags=SUBPROCESS_FLAGS
    )

    loudness = None
    true_peak = None
    for line in result.stderr.splitlines():
        if "I:" in line and "LUFS" in line:
            try:
                loudness = float(line.split("I:")[1].split("LUFS")[0].strip())
            except ValueError:
                pass
        if "True peak" in line and "dBFS" in line:
            try:
                true_peak = float(line.split(":")[1].split("dBFS")[0].strip())
            except ValueError:
                pass
    return loudness, true_peak


def update_status(name, status):
    clean_status = re.sub(r'\[/?[^\]]+\]', '', status)
    with G_LOCK:
        if name in G_STATUS:
            del G_STATUS[name]
        G_STATUS[name] = clean_status


def enqueue_file(kind: str, file_path: str):
    norm_path = os.path.normcase(os.path.abspath(file_path))
    with G_LOCK:
        if norm_path in QUEUED_FILES:
            return
        QUEUED_FILES.add(norm_path)
    b_name = os.path.basename(file_path)
    update_status(b_name, "⏳ 排队等待处理...")
    G_QUEUE.put((kind, file_path))


def _save_replaygain_metadata(file_path: str, track_gain: float, track_peak: float, ref_lufs: float):
    """将 ReplayGain 标签写入常见音频格式；标签结构依文件格式而异。"""
    values = {
        "REPLAYGAIN_TRACK_GAIN": f"{track_gain:+.2f} dB",
        "REPLAYGAIN_TRACK_PEAK": f"{track_peak:.6f}",
        "REPLAYGAIN_ALBUM_GAIN": f"{track_gain:+.2f} dB",
        "REPLAYGAIN_ALBUM_PEAK": f"{track_peak:.6f}",
        "REPLAYGAIN_REFERENCE_LOUDNESS": f"{ref_lufs:.2f} LUFS",
    }
    ext = os.path.splitext(file_path)[1].lower()
    audio = MutagenFile(file_path)
    if audio is None:
        raise ValueError(f"Unsupported audio format: {ext}")

    if ext in (".mp3", ".wav", ".aiff"):
        if audio.tags is None:
            audio.add_tags()
        for key, value in values.items():
            for frame_key in list(audio.tags.keys()):
                frame = audio.tags[frame_key]
                if getattr(frame, "FrameID", "") == "TXXX" and str(getattr(frame, "desc", "")).upper() == key:
                    del audio.tags[frame_key]
            audio.tags.add(TXXX(encoding=3, desc=key, text=value))
    elif ext == ".m4a":
        if audio.tags is None:
            audio.add_tags()
        for key, value in values.items():
            atom = "----:com.apple.iTunes:" + key
            audio.tags[atom] = [MP4FreeForm(value.encode("utf-8"))]
    else:
        if audio.tags is None:
            audio.add_tags()
        for key, value in values.items():
            audio[key] = value
    audio.save()


def _write_replaygain_tags(dec_file: str, b_name: str) -> bool:
    update_status(b_name, "📊 正在分析 EBU R128 响度...")
    try:
        loudness, true_peak_db = measure_loudness(dec_file)
    except FileNotFoundError:
        update_status(b_name, "⚠️ 未找到 FFmpeg，请在设置中指定路径")
        return False

    if loudness is None:
        update_status(b_name, "⚠️ 响度分析失败 (未提取到 LUFS)")
        return False

    ref_lufs = float(CONFIG.get("reference_lufs", -18.0))
    track_gain = ref_lufs - loudness
    track_peak = round(10 ** (true_peak_db / 20.0), 6) if true_peak_db is not None else 1.0

    update_status(b_name, f"🏷️ 写入 Gain ({track_gain:+.2f} dB)")
    try:
        _save_replaygain_metadata(dec_file, track_gain, track_peak, ref_lufs)
    except Exception as e:
        update_status(b_name, f"⚠️ ReplayGain 标签写入失败: {str(e)[:80]}")
        return False
    return True


def process_optional_external_task(file_path):
    """处理用户自行配置的外部工具转码结果并写入 ReplayGain。"""
    global TOTAL_DONE, TOTAL_FAILED
    b_name = os.path.basename(file_path)
    folder = os.path.dirname(file_path)
    task_start = time.time()

    exe_path = CONFIG.get("ncm_exe_path", "")
    if not exe_path or not os.path.exists(exe_path):
        update_status(b_name, "⚠️ 未配置外部转换工具路径（可选）")
        with G_LOCK:
            TOTAL_FAILED += 1
        return

    update_status(b_name, "🔓 正在调用外部工具转换...")
    try:
        subprocess.run([exe_path, file_path], check=True, capture_output=True, creationflags=SUBPROCESS_FLAGS)

        pure_name = os.path.splitext(b_name)[0]
        dec_file = next(
            (os.path.join(folder, pure_name + ext) for ext in (".flac", ".mp3")
             if os.path.exists(os.path.join(folder, pure_name + ext))),
            None
        )

        if not dec_file:
            update_status(b_name, "⚠️ 未找到转换后的 FLAC / MP3 结果")
            with G_LOCK:
                TOTAL_FAILED += 1
            return

        ok = _write_replaygain_tags(dec_file, b_name)
        if not ok:
            with G_LOCK:
                TOTAL_FAILED += 1
            return

        send2trash(file_path)
        invalidate_library_cache()

        elapsed = round(time.time() - task_start, 2)
        with G_LOCK:
            TOTAL_DONE += 1
            PROCESS_TIMES.append(elapsed)
            if len(PROCESS_TIMES) > 50:
                PROCESS_TIMES.pop(0)

        update_status(b_name, f"✅ 完成 ({elapsed}s) → 原文件已移入回收站")

    except Exception as e:
        with G_LOCK:
            TOTAL_FAILED += 1
        update_status(b_name, f"💥 失败: {str(e)[:60]}")


def process_existing_audio(file_path):
    global TOTAL_DONE, TOTAL_FAILED
    b_name = os.path.basename(file_path)
    task_start = time.time()

    try:
        ok = _write_replaygain_tags(file_path, b_name)
        if not ok:
            with G_LOCK:
                TOTAL_FAILED += 1
            return

        invalidate_library_cache()
        elapsed = round(time.time() - task_start, 2)
        with G_LOCK:
            TOTAL_DONE += 1
            PROCESS_TIMES.append(elapsed)
            if len(PROCESS_TIMES) > 50:
                PROCESS_TIMES.pop(0)

        update_status(b_name, f"✅ Gain 补写完成 ({elapsed}s)")

    except Exception as e:
        with G_LOCK:
            TOTAL_FAILED += 1
        update_status(b_name, f"💥 失败: {str(e)[:60]}")


def worker():
    while True:
        item = G_QUEUE.get()
        if item is None:
            break
        kind, f_path = item
        wait_if_transferring()
        try:
            if os.path.exists(f_path):
                if kind == "external":
                    process_optional_external_task(f_path)
                else:
                    process_existing_audio(f_path)
        finally:
            norm_path = os.path.normcase(os.path.abspath(f_path))
            with G_LOCK:
                QUEUED_FILES.discard(norm_path)
            G_QUEUE.task_done()


# ================= 5. Watchdog 动态热重载与存量扫描 =================
_observer = None
_observer_lock = threading.Lock()


class MusicFileHandler(FileSystemEventHandler):
    def on_created(self, event):
        if event.is_directory:
            return
        invalidate_library_cache()
        if event.src_path.lower().endswith(ENCRYPTED_EXT):
            if CONFIG.get("ncm_exe_path") and os.path.isfile(CONFIG.get("ncm_exe_path", "")):
                time.sleep(1.5)
                enqueue_file("external", event.src_path)
        elif is_enabled_audio_file(event.src_path):
            time.sleep(1.5)
            if os.path.isfile(event.src_path) and not has_replaygain(event.src_path):
                enqueue_file("audio", event.src_path)

    def on_deleted(self, event):
        invalidate_library_cache()

    def on_moved(self, event):
        invalidate_library_cache()


def reload_watchdog():
    """当用户在网页端修改了监控文件夹列表时，无需重启即可动态切换监听目录。"""
    global _observer
    with _observer_lock:
        if _observer is not None:
            try:
                _observer.stop()
                _observer.join(timeout=2)
            except Exception:
                pass
        _observer = Observer()
        for f in CONFIG.get("work_folders", []):
            if os.path.exists(f):
                try:
                    _observer.schedule(MusicFileHandler(), f, recursive=False)
                except Exception as e:
                    print(f"监听目录失败 {f}: {e}")
        _observer.start()


def scan_all_folders():
    """扫描所有配置目录，将缺 ReplayGain 的勾选音频（以及已配外部工具的 .ncm）入队。"""
    count = 0
    has_ext_tool = bool(CONFIG.get("ncm_exe_path") and os.path.isfile(CONFIG.get("ncm_exe_path", "")))
    for fld in CONFIG.get("work_folders", []):
        if os.path.exists(fld):
            try:
                for f in os.listdir(fld):
                    full_path = os.path.join(fld, f)
                    wait_if_transferring()
                    if not os.path.isfile(full_path):
                        continue
                    if has_ext_tool and f.lower().endswith(ENCRYPTED_EXT):
                        enqueue_file("external", full_path)
                        count += 1
                    elif is_enabled_audio_file(full_path) and not has_replaygain(full_path):
                        enqueue_file("audio", full_path)
                        count += 1
            except Exception:
                pass
    return count


# ================= 6. Web GUI 模板与 Flask 路由 =================
app = Flask(__name__)

import logging
log = logging.getLogger('werkzeug')
log.setLevel(logging.ERROR)

HTML_TEMPLATE = r"""
<!DOCTYPE html>
<html lang="zh-CN">
<head>
<meta charset="UTF-8">
<meta name="viewport" content="width=device-width, initial-scale=1.0">
<title>AURALIS 音乐同步与增益中枢</title>
<style>
  :root {
    --bg: #0b0f17;
    --card: #151c28;
    --border: #232f46;
    --primary: #38bdf8;
    --success: #4ade80;
    --warn: #fbbf24;
    --danger: #f87171;
    --text: #f1f5f9;
    --muted: #94a3b8;
  }
  * { box-sizing: border-box; margin: 0; padding: 0; }
  body {
    font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, "Microsoft YaHei", sans-serif;
    background: var(--bg); color: var(--text); line-height: 1.6; padding: 24px;
    max-width: 1280px; margin: 0 auto;
  }
  header {
    display: flex; justify-content: space-between; align-items: center;
    background: linear-gradient(135deg, #1e293b 0%, #0f172a 100%);
    padding: 20px 28px; border-radius: 16px; border: 1px solid var(--border);
    margin-bottom: 24px; box-shadow: 0 10px 30px rgba(0,0,0,0.35);
  }
  header h1 { font-size: 22px; font-weight: 700; letter-spacing: 1px; display: flex; align-items: center; gap: 10px; }
  .badge {
    font-size: 12px; padding: 4px 10px; border-radius: 99px; font-weight: 600;
    background: rgba(56, 189, 248, 0.15); color: var(--primary); border: 1px solid rgba(56, 189, 248, 0.3);
  }
  .grid-3 { display: grid; grid-template-columns: repeat(auto-fit, minmax(320px, 1fr)); gap: 20px; margin-bottom: 24px; }
  .grid-2 { display: grid; grid-template-columns: 1.1fr 1fr; gap: 20px; }
  @media (max-width: 900px) { .grid-2 { grid-template-columns: 1fr; } }
  .card {
    background: var(--card); border: 1px solid var(--border); border-radius: 16px;
    padding: 20px 24px; box-shadow: 0 4px 20px rgba(0,0,0,0.2);
  }
  .card-title {
    font-size: 15px; font-weight: 600; color: var(--primary); margin-bottom: 16px;
    display: flex; justify-content: space-between; align-items: center;
    border-bottom: 1px solid var(--border); padding-bottom: 10px;
  }
  .stat-row { display: flex; justify-content: space-between; margin: 8px 0; font-size: 14px; }
  .stat-label { color: var(--muted); }
  .stat-val { font-weight: 600; font-family: Consolas, monospace; }
  .bar-bg { width: 100%; height: 8px; background: #0f172a; border-radius: 99px; overflow: hidden; margin: 6px 0 12px; }
  .bar-fill { height: 100%; background: var(--primary); transition: width 0.4s ease; }
  .form-group { margin-bottom: 16px; }
  .form-group label { display: block; font-size: 13px; color: var(--muted); margin-bottom: 6px; }
  .input-row { display: flex; gap: 8px; margin-bottom: 8px; align-items: center; }
  input[type="text"], input[type="number"] {
    flex: 1; background: #0b0f17; border: 1px solid var(--border); color: var(--text);
    padding: 9px 12px; border-radius: 10px; font-size: 13px; font-family: Consolas, monospace;
  }
  input:focus { outline: none; border-color: var(--primary); }
  button {
    cursor: pointer; border: none; padding: 9px 15px; border-radius: 10px;
    font-size: 13px; font-weight: 600; transition: all 0.2s; display: inline-flex; align-items: center; gap: 6px;
  }
  .btn-primary { background: var(--primary); color: #0f172a; }
  .btn-primary:hover { filter: brightness(1.1); }
  .btn-secondary { background: #26334d; color: var(--text); }
  .btn-secondary:hover { background: #334466; }
  .btn-danger { background: rgba(248,113,113,0.15); color: var(--danger); border: 1px solid rgba(248,113,113,0.3); }
  .btn-danger:hover { background: rgba(248,113,113,0.25); }
  .format-options { display:grid; grid-template-columns:repeat(auto-fit,minmax(90px,1fr)); gap:8px; margin-top:8px; }
  .format-options label { display:flex; align-items:center; gap:7px; padding:8px 10px; border:1px solid var(--border); border-radius:8px; cursor:pointer; font-size:13px; }
  .format-options input { accent-color:var(--primary); }
  .folder-item {
    display: flex; justify-content: space-between; align-items: center;
    background: #0b0f17; border: 1px solid var(--border); padding: 8px 12px;
    border-radius: 10px; margin-bottom: 8px; font-size: 13px; font-family: Consolas, monospace;
  }
  .folder-path { word-break: break-all; margin-right: 10px; }
  .log-list { max-height: 420px; overflow-y: auto; }
  .log-item {
    display: flex; justify-content: space-between; align-items: center;
    padding: 9px 12px; border-bottom: 1px solid rgba(255,255,255,0.05); font-size: 13px;
  }
  .log-item:first-child { background: rgba(56, 189, 248, 0.06); border-radius: 8px; }
  .log-name { font-weight: 500; max-width: 58%; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
  .log-status { font-family: Consolas, monospace; font-size: 12px; color: var(--muted); }
  .pill-ok { color: var(--success); font-size: 12px; }
  .pill-err { color: var(--danger); font-size: 12px; }
  details { border: 1px solid var(--border); border-radius: 10px; padding: 10px 12px; background: rgba(11,15,23,0.6); }
  summary { cursor: pointer; font-size: 13px; color: var(--muted); font-weight: 600; }
  .toast {
    position: fixed; bottom: 24px; right: 24px; background: #1e293b; border: 1px solid var(--primary);
    color: var(--text); padding: 12px 20px; border-radius: 12px; font-size: 14px;
    box-shadow: 0 10px 25px rgba(0,0,0,0.5); display: none; z-index: 999;
  }
</style>
</head>
<body>

<header>
  <div>
    <h1>🌌 AURALIS 音乐同步与增益中枢 <span class="badge">Web 控制台</span></h1>
    <div style="font-size: 13px; color: var(--muted); margin-top: 4px;">
      EBU R128 响度分析与 ReplayGain 写入 · AURALIS 手机端高速局域网同步服务器
    </div>
  </div>
  <div style="display:flex; gap:10px;">
    <button class="btn-secondary" id="langToggle" onclick="toggleLanguage()">🌐 English</button>
    <button class="btn-secondary" onclick="triggerRescan()">🔍 立即扫描全库</button>
  </div>
</header>

<div class="grid-3">
  <div class="card">
    <div class="card-title">🌐 手机同步连接信息</div>
    <div class="stat-row"><span class="stat-label">本机局域网 IP (填入手机端)</span><span class="stat-val" style="color:var(--success); font-size:16px;" id="localIp">加载中...</span></div>
    <div class="stat-row"><span class="stat-label">服务端口</span><span class="stat-val" id="apiPort">:5000</span></div>
    <div class="stat-row"><span class="stat-label">曲库可同步音频总数</span><span class="stat-val" id="totalAudioCount">-</span></div>
    <div style="margin-top: 12px; font-size: 12px; color: var(--muted);" id="allIpsList"></div>
  </div>

  <div class="card">
    <div class="card-title">🖥️ 系统资源监控</div>
    <div class="stat-row"><span class="stat-label">CPU 占用</span><span class="stat-val" id="cpuText">0%</span></div>
    <div class="bar-bg"><div class="bar-fill" id="cpuBar" style="width:0%"></div></div>
    <div class="stat-row"><span class="stat-label">内存占用</span><span class="stat-val" id="memText">0%</span></div>
    <div class="bar-bg"><div class="bar-fill" id="memBar" style="width:0%; background:#c084fc;"></div></div>
    <div class="stat-row"><span class="stat-label">磁盘剩余空间</span><span class="stat-val" id="diskText">-</span></div>
  </div>

  <div class="card">
    <div class="card-title">📊 自动化任务统计</div>
    <div class="stat-row"><span class="stat-label">运行时长</span><span class="stat-val" id="uptime">00:00:00</span></div>
    <div class="stat-row"><span class="stat-label">队列剩余待处理</span><span class="stat-val" style="color:var(--warn)" id="qSize">0</span></div>
    <div class="stat-row"><span class="stat-label">累计成功 / 失败</span><span class="stat-val"><span style="color:var(--success)" id="doneCnt">0</span> / <span style="color:var(--danger)" id="failCnt">0</span></span></div>
    <div class="stat-row"><span class="stat-label">单曲平均耗时 / 预计剩余</span><span class="stat-val" id="avgSpeed">-</span></div>
  </div>
</div>

<div class="grid-2">
  <div class="card">
    <div class="card-title">
      <span>⚙️ 路径与工具设置 (实时生效)</span>
      <button class="btn-primary" onclick="saveSettings()">💾 保存并应用</button>
    </div>

    <div class="form-group">
      <label>🎛️ FFmpeg 路径 (若已加入系统环境变量填 ffmpeg 即可) <span id="ffmpegCheck"></span></label>
      <div class="input-row">
        <input type="text" id="ffmpegInput" placeholder="ffmpeg 或 D:\Tools\ffmpeg.exe">
        <button class="btn-secondary" onclick="pickFile('ffmpegInput')">📂 浏览选择...</button>
      </div>
    </div>

    <div class="form-group">
      <label>🎚️ 目标基准响度 (Reference LUFS，推荐 -18.0)</label>
      <div class="input-row">
        <input type="number" step="0.5" id="lufsInput" value="-18.0">
      </div>
    </div>

    <div class="form-group">
      <label>🎵 自动检测 Gain 并同步到手机的音频格式</label>
      <div id="audioFormatOptions" class="format-options">
        <label><input type="checkbox" value="flac" checked> FLAC</label>
        <label><input type="checkbox" value="mp3" checked> MP3</label>
        <label><input type="checkbox" value="m4a" checked> M4A</label>
        <label><input type="checkbox" value="ogg" checked> OGG</label>
        <label><input type="checkbox" value="opus" checked> OPUS</label>
        <label><input type="checkbox" value="wav" checked> WAV</label>
        <label><input type="checkbox" value="aiff" checked> AIFF</label>
      </div>
      <div style="font-size:12px;color:var(--muted);margin-top:6px;">勾选的格式会自动扫描补写 ReplayGain，并开放给手机端增量同步。</div>
    </div>

    <div class="form-group">
      <label>📁 监控与同步的音乐文件夹列表 (支持多个目录)</label>
      <div id="folderList"></div>
      <div class="input-row" style="margin-top: 10px;">
        <input type="text" id="newFolderInput" placeholder="输入文件夹路径，或点击右侧按钮弹窗选择">
        <button class="btn-secondary" onclick="pickNewFolder()">➕ 弹窗选文件夹</button>
        <button class="btn-secondary" onclick="addManualFolder()">添加</button>
      </div>
    </div>

    <details>
      <summary>🧩 可选扩展：用户自备外部转换工具路径 <span id="ncmCheck"></span></summary>
      <div style="font-size:12px;color:var(--muted);margin:8px 0;">
        本程序不内置任何版权/加密格式工具；如需联动第三方命令行工具（如自备转换器），可在此填写本地可执行文件路径，留空即禁用。
      </div>
      <div class="input-row" style="margin-bottom:0;">
        <input type="text" id="ncmExeInput" placeholder="可选：本地外部转换工具 .exe 路径（留空则跳过）">
        <button class="btn-secondary" onclick="pickFile('ncmExeInput')">📂 浏览选择...</button>
      </div>
    </details>
  </div>

  <div class="card">
    <div class="card-title">
      <span>📋 实时处理日志 (最新在上)</span>
      <span style="font-size:12px; color:var(--muted)" id="dirSizeSummary"></span>
    </div>
    <div class="log-list" id="logList">
      <div style="color:var(--muted); text-align:center; padding: 40px 0;">暂无处理任务，放入已勾选格式中缺少 ReplayGain 的音频将自动开始分析</div>
    </div>
  </div>
</div>

<div class="toast" id="toast"></div>

<script>
let currentFolders = [];

function showToast(msg) {
  const t = document.getElementById('toast');
  t.innerText = msg;
  t.style.display = 'block';
  setTimeout(() => { t.style.display = 'none'; }, 3000);
}

function renderFolders() {
  const container = document.getElementById('folderList');
  if (currentFolders.length === 0) {
    container.innerHTML = '<div style="color:var(--muted); font-size:13px; margin-bottom:8px;">' + T('尚未添加任何监控目录') + '</div>';
    return;
  }
  container.innerHTML = currentFolders.map((f, idx) => `
    <div class="folder-item">
      <span class="folder-path">📂 ${f}</span>
      <button class="btn-danger" style="padding:4px 10px; font-size:12px;" onclick="removeFolder(${idx})">${T('移除')}</button>
    </div>
  `).join('');
}

function removeFolder(idx) {
  currentFolders.splice(idx, 1);
  renderFolders();
}

function addManualFolder() {
  const inp = document.getElementById('newFolderInput');
  const val = inp.value.trim();
  if (val && !currentFolders.includes(val)) {
    currentFolders.push(val);
    inp.value = '';
    renderFolders();
  }
}

async function pickNewFolder() {
  const res = await fetch('/api/pick-dialog?type=folder').then(r => r.json());
  if (res.path && !currentFolders.includes(res.path)) {
    currentFolders.push(res.path);
    renderFolders();
    showToast(T('已添加文件夹，记得点击「保存并应用」哦！'));
  }
}

async function pickFile(inputId) {
  const res = await fetch('/api/pick-dialog?type=file').then(r => r.json());
  if (res.path) {
    document.getElementById(inputId).value = res.path;
  }
}

async function loadConfig() {
  const cfg = await fetch('/api/config').then(r => r.json());
  document.getElementById('ncmExeInput').value = cfg.ncm_exe_path || '';
  document.getElementById('ffmpegInput').value = cfg.ffmpeg_path || 'ffmpeg';
  document.getElementById('lufsInput').value = cfg.reference_lufs ?? -18.0;
  currentFolders = cfg.work_folders || [];
  const selectedFormats = cfg.audio_formats || ['flac','mp3','m4a','ogg','opus','wav','aiff'];
  document.querySelectorAll('#audioFormatOptions input[type="checkbox"]').forEach(el => {
    el.checked = selectedFormats.includes(el.value);
  });
  renderFolders();
}

async function saveSettings() {
  const payload = {
    ncm_exe_path: document.getElementById('ncmExeInput').value.trim(),
    ffmpeg_path: document.getElementById('ffmpegInput').value.trim() || 'ffmpeg',
    reference_lufs: parseFloat(document.getElementById('lufsInput').value) || -18.0,
    work_folders: currentFolders,
    audio_formats: Array.from(document.querySelectorAll('#audioFormatOptions input[type="checkbox"]:checked')).map(el => el.value)
  };
  const res = await fetch('/api/config', {
    method: 'POST',
    headers: {'Content-Type': 'application/json'},
    body: JSON.stringify(payload)
  }).then(r => r.json());
  if (res.ok) {
    showToast(T('✅ 配置已保存，监听器已热切换并开始扫描新目录！'));
    pollDashboard();
  }
}

async function triggerRescan() {
  const res = await fetch('/api/rescan', {method: 'POST'}).then(r => r.json());
  showToast(T(`🔍 扫描完成，新入队 ${res.enqueued} 个待处理音频文件`));
  pollDashboard();
}

async function pollDashboard() {
  try {
    const d = await fetch('/api/dashboard').then(r => r.json());
    document.getElementById('localIp').innerText = d.local_ip;
    document.getElementById('apiPort').innerText = ':' + d.api_port;
    document.getElementById('totalAudioCount').innerText = T(d.total_flac_count + ' 首 (') + d.total_flac_size + ')';
    document.getElementById('allIpsList').innerHTML = d.all_ips.map(x => `${x.iface}: <b>${x.ip}</b>`).join(' &nbsp;|&nbsp; ');

    document.getElementById('cpuText').innerText = d.cpu_percent.toFixed(1) + '%';
    document.getElementById('cpuBar').style.width = Math.min(100, d.cpu_percent) + '%';
    document.getElementById('memText').innerText = `${d.mem_percent.toFixed(1)}% (${d.mem_used_mb} / ${d.mem_total_mb} MB)`;
    document.getElementById('memBar').style.width = Math.min(100, d.mem_percent) + '%';
    document.getElementById('diskText').innerText = T(`剩余 ${d.disk_free_gb} GB / 共 ${d.disk_total_gb} GB`);

    document.getElementById('uptime').innerText = d.uptime_str;
    document.getElementById('qSize').innerText = d.queue_size;
    document.getElementById('doneCnt').innerText = d.total_done;
    document.getElementById('failCnt').innerText = d.total_failed;
    document.getElementById('avgSpeed').innerText = T(`${d.avg_process_time_sec}s / 预计 ${d.eta_str}`);

    document.getElementById('ncmCheck').innerHTML = d.ncm_ok ? `<span class="pill-ok">✓ ${T('已配置')}</span>` : '';
    document.getElementById('ffmpegCheck').innerHTML = d.ffmpeg_ok ? `<span class="pill-ok">✓ ${T('可用')}</span>` : `<span class="pill-err">✗ ${T('未找到命令')}</span>`;

    const logBox = document.getElementById('logList');
    if (d.logs && d.logs.length > 0) {
      logBox.innerHTML = d.logs.map(item => `
        <div class="log-item">
          <span class="log-name" title="${item.name}">🎵 ${item.name}</span>
          <span class="log-status">${T(item.status)}</span>
        </div>
      `).join('');
    }
  } catch (e) {}
}

loadConfig();
pollDashboard();
setInterval(pollDashboard, 1200);

// ===== 简体中文 / English language support =====
let currentLanguage = localStorage.getItem('auralis-language') || 'zh';
const enTranslations = [
  ['AURALIS 音乐同步与增益中枢', 'AURALIS Sync & ReplayGain Hub'],
  ['Web 控制台', 'Web Console'],
  ['EBU R128 响度分析与 ReplayGain 写入 · AURALIS 手机端高速局域网同步服务器', 'EBU R128 loudness analysis & ReplayGain tagging · High-speed AURALIS LAN sync server'],
  ['立即扫描全库', 'Scan Library Now'],
  ['手机同步连接信息', 'Phone Sync Connection'],
  ['本机局域网 IP (填入手机端)', 'Local IP Address (enter on phone)'],
  ['服务端口', 'Server Port'],
  ['曲库可同步音频总数', 'Syncable Audio Tracks'],
  ['加载中...', 'Loading...'],
  ['系统资源监控', 'System Resource Monitor'],
  ['CPU 占用', 'CPU Usage'],
  ['内存占用', 'Memory Usage'],
  ['磁盘剩余空间', 'Free Disk Space'],
  ['自动化任务统计', 'Task Statistics'],
  ['运行时长', 'Uptime'],
  ['队列剩余待处理', 'Tasks Remaining in Queue'],
  ['累计成功 / 失败', 'Total Success / Failed'],
  ['单曲平均耗时 / 预计剩余', 'Avg. Time per Track / ETA'],
  ['路径与工具设置 (实时生效)', 'Paths & Tool Settings (Applied Live)'],
  ['保存并应用', 'Save & Apply'],
  ['FFmpeg 路径 (若已加入系统环境变量填 ffmpeg 即可)', 'FFmpeg Path (enter ffmpeg if added to PATH)'],
  ['浏览选择...', 'Browse...'],
  ['目标基准响度 (Reference LUFS，推荐 -18.0)', 'Target Reference Loudness (LUFS; recommended: -18.0)'],
  ['自动检测 Gain 并同步到手机的音频格式', 'Audio formats for auto ReplayGain tagging & phone sync'],
  ['勾选的格式会自动扫描补写 ReplayGain，并开放给手机端增量同步。', 'Checked formats are automatically scanned for ReplayGain and exposed for incremental mobile sync.'],
  ['监控与同步的音乐文件夹列表 (支持多个目录)', 'Music Folders to Monitor and Sync (multiple folders supported)'],
  ['输入文件夹路径，或点击右侧按钮弹窗选择', 'Enter a folder path or use the browse button'],
  ['弹窗选文件夹', 'Browse for Folder'],
  ['添加', 'Add'],
  ['可选扩展：用户自备外部转换工具路径', 'Optional Extension: User-Provided External Converter Path'],
  ['本程序不内置任何版权/加密格式工具；如需联动第三方命令行工具（如自备转换器），可在此填写本地可执行文件路径，留空即禁用。', 'No proprietary or decryption tools are bundled. Leave empty unless pointing to a local external CLI tool you provide yourself.'],
  ['可选：本地外部转换工具 .exe 路径（留空则跳过）', 'Optional: local external tool .exe path (leave blank to disable)'],
  ['实时处理日志 (最新在上)', 'Live Processing Log (newest first)'],
  ['暂无处理任务，放入已勾选格式中缺少 ReplayGain 的音频将自动开始分析', 'No tasks yet. Audio files without ReplayGain in checked formats will be analyzed automatically.'],
  ['尚未添加任何监控目录', 'No monitored folders have been added'],
  ['移除', 'Remove'],
  ['已添加文件夹，记得点击「保存并应用」哦！', 'Folder added. Remember to click “Save & Apply”!'],
  ['配置已保存，监听器已热切换并开始扫描新目录！', 'Settings saved. Monitoring has been updated and the new folders are being scanned!'],
  ['扫描完成，新入队 ', 'Scan complete. Newly queued '],
  [' 个待处理音频文件', ' audio file(s) to process'],
  ['剩余 ', 'Free '],
  [' GB / 共 ', ' GB / Total '],
  [' 首 (', ' tracks ('],
  ['预计 ', 'ETA '],
  ['已配置', 'Configured'],
  ['可用', 'Available'],
  ['未找到命令', 'Command not found'],
  ['排队等待处理...', 'Queued for processing...'],
  ['正在分析 EBU R128 响度...', 'Analyzing EBU R128 loudness...'],
  ['未找到 FFmpeg，请在设置中指定路径', 'FFmpeg not found. Set its path in Settings.'],
  ['响度分析失败 (未提取到 LUFS)', 'Loudness analysis failed (LUFS value not found)'],
  ['ReplayGain 标签写入失败:', 'ReplayGain tag write failed:'],
  ['写入 Gain', 'Writing Gain'],
  ['正在调用外部工具转换...', 'Running external converter...'],
  ['未配置外部转换工具路径（可选）', 'External converter path not configured (optional)'],
  ['未找到转换后的 FLAC / MP3 结果', 'Converted FLAC / MP3 output not found'],
  ['原文件已移入回收站', 'original moved to Recycle Bin'],
  ['🌐 English', '🌐 中文'],
  ['📂 浏览选择...', '📂 Browse...'],
  ['➕ 弹窗选文件夹', '➕ Browse for Folder'],
  ['💾 保存并应用', '💾 Save & Apply'],
  ['🔍 立即扫描全库', '🔍 Scan Library Now']
];

function translateValue(value) {
  let result = value;
  for (const [zh, en] of enTranslations) {
    if (result.includes(zh)) result = result.split(zh).join(en);
  }
  result = result
    .replace(/完成 \(([\d.]+)s\)/g, 'Completed ($1s)')
    .replace(/Gain 补写完成 \(([\d.]+)s\)/g, 'ReplayGain tagging completed ($1s)')
    .replace(/失败:/g, 'Failed:');
  return result;
}

function T(value) {
  return currentLanguage === 'en' ? translateValue(String(value)) : String(value);
}

function translatePage() {
  const english = currentLanguage === 'en';
  document.documentElement.lang = english ? 'en' : 'zh-CN';
  document.title = english ? 'AURALIS Sync & ReplayGain Hub' : 'AURALIS 音乐同步与增益中枢';
  const walker = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT);
  let node;
  while ((node = walker.nextNode())) {
    if (!node.nodeValue.trim()) continue;
    if (node.__auralisLastApplied === undefined || node.nodeValue !== node.__auralisLastApplied) {
      node.__auralisOriginal = node.nodeValue;
    }
    const original = node.__auralisOriginal ?? node.nodeValue;
    const next = english ? translateValue(original) : original;
    node.nodeValue = next;
    node.__auralisLastApplied = next;
  }
  document.querySelectorAll('input[placeholder], [title]').forEach(el => {
    for (const attr of ['placeholder', 'title']) {
      if (!el.hasAttribute(attr)) continue;
      const key = '__auralis_' + attr;
      const lastKey = key + '_last';
      if (el[lastKey] === undefined || el.getAttribute(attr) !== el[lastKey]) {
        el[key] = el.getAttribute(attr);
      }
      const original = el[key] || '';
      const next = english ? translateValue(original) : original;
      el.setAttribute(attr, next);
      el[lastKey] = next;
    }
  });
  const toggle = document.getElementById('langToggle');
  if (toggle) toggle.textContent = english ? '🌐 中文' : '🌐 English';
}

function toggleLanguage() {
  currentLanguage = currentLanguage === 'zh' ? 'en' : 'zh';
  localStorage.setItem('auralis-language', currentLanguage);
  translatePage();
}

translatePage();
</script>
</body>
</html>
"""


@app.route('/')
def index_page():
    return render_template_string(HTML_TEMPLATE)


@app.route('/api/config', methods=['GET', 'POST'])
def api_config():
    if request.method == 'GET':
        return jsonify(CONFIG)
    data = request.get_json(force=True) or {}
    with CONFIG_LOCK:
        if "ncm_exe_path" in data:
            CONFIG["ncm_exe_path"] = data["ncm_exe_path"].strip()
        if "ffmpeg_path" in data:
            CONFIG["ffmpeg_path"] = data["ffmpeg_path"].strip() or "ffmpeg"
        if "reference_lufs" in data:
            CONFIG["reference_lufs"] = float(data["reference_lufs"])
        if "audio_formats" in data and isinstance(data["audio_formats"], list):
            CONFIG["audio_formats"] = [f for f in data["audio_formats"] if f in SUPPORTED_AUDIO_FORMATS]
        if "work_folders" in data and isinstance(data["work_folders"], list):
            CONFIG["work_folders"] = [f.strip() for f in data["work_folders"] if f.strip()]
        save_config_unlocked()

    invalidate_library_cache()
    reload_watchdog()
    threading.Thread(target=scan_all_folders, daemon=True).start()
    return jsonify({"ok": True, "config": CONFIG})


@app.route('/api/rescan', methods=['POST'])
def api_rescan():
    invalidate_library_cache()
    cnt = scan_all_folders()
    return jsonify({"ok": True, "enqueued": cnt})


@app.route('/api/pick-dialog')
def api_pick_dialog():
    """在本地电脑上弹出原生的 Windows 文件夹/文件选择框。"""
    dialog_type = request.args.get("type", "folder")
    selected = {"path": ""}

    def _open_tk():
        try:
            import tkinter as tk
            from tkinter import filedialog
            root = tk.Tk()
            root.withdraw()
            root.attributes('-topmost', True)
            if dialog_type == "file":
                p = filedialog.askopenfilename(
                    title="选择可执行程序 (.exe)",
                    filetypes=[("Executable", "*.exe"), ("All Files", "*.*")]
                )
            else:
                p = filedialog.askdirectory(title="选择要监控并同步的音乐文件夹")
            root.destroy()
            if p:
                selected["path"] = os.path.normpath(p)
        except Exception as e:
            print(f"打开文件选择器失败: {e}")

    t = threading.Thread(target=_open_tk)
    t.start()
    t.join()
    return jsonify(selected)


@app.route('/api/dashboard')
def api_dashboard():
    uptime_sec = int((datetime.now() - START_TIME).total_seconds())
    h, rem = divmod(uptime_sec, 3600)
    m, s = divmod(rem, 60)
    uptime_str = f"{h:02d}:{m:02d}:{s:02d}"

    avg_speed = round(sum(PROCESS_TIMES) / len(PROCESS_TIMES), 2) if PROCESS_TIMES else 0
    eta_str = "00:00:00"
    if avg_speed > 0 and G_QUEUE.qsize() > 0:
        eta_str = str(timedelta(seconds=int(G_QUEUE.qsize() * avg_speed)))

    lib = get_library()
    total_audio_count = lib["count"]
    total_audio_bytes = lib["bytes"]

    if total_audio_bytes >= 1 << 30:
        size_str = f"{total_audio_bytes / (1 << 30):.2f} GB"
    else:
        size_str = f"{total_audio_bytes / (1 << 20):.1f} MB"

    mem = psutil.virtual_memory()
    try:
        disk = psutil.disk_usage(BASE_DIR)
        disk_free_gb = round(disk.free / (1 << 30), 1)
        disk_total_gb = round(disk.total / (1 << 30), 1)
    except Exception:
        disk_free_gb, disk_total_gb = 0, 0

    with G_LOCK:
        logs = [{"name": k, "status": v} for k, v in reversed(list(G_STATUS.items())[-30:])]

    return jsonify({
        "local_ip": get_local_ip(),
        "api_port": CONFIG.get("api_port", 5000),
        "all_ips": get_all_ips(),
        "uptime_str": uptime_str,
        "queue_size": G_QUEUE.qsize(),
        "total_done": TOTAL_DONE,
        "total_failed": TOTAL_FAILED,
        "avg_process_time_sec": avg_speed,
        "eta_str": eta_str,
        "total_flac_count": total_audio_count,
        "total_flac_size": size_str,
        "cpu_percent": psutil.cpu_percent(interval=None),
        "mem_percent": mem.percent,
        "mem_used_mb": mem.used >> 20,
        "mem_total_mb": mem.total >> 20,
        "disk_free_gb": disk_free_gb,
        "disk_total_gb": disk_total_gb,
        "ncm_ok": check_tool_available(CONFIG.get("ncm_exe_path", "")),
        "ffmpeg_ok": check_tool_available(CONFIG.get("ffmpeg_path", "ffmpeg")),
        "logs": logs
    })


# ── 以下接口供 AURALIS 手机端调用 ──
@app.route('/api/sync')
def api_sync():
    return jsonify(get_library()["songs"])


@app.route('/api/status')
def api_status():
    uptime_sec = int((datetime.now() - START_TIME).total_seconds())
    avg_speed = round(sum(PROCESS_TIMES) / len(PROCESS_TIMES), 2) if PROCESS_TIMES else 0
    return jsonify({
        "uptime_seconds": uptime_sec,
        "total_done": TOTAL_DONE,
        "total_failed": TOTAL_FAILED,
        "queue_size": G_QUEUE.qsize(),
        "avg_process_time_sec": avg_speed,
        "api_port": CONFIG.get("api_port", 5000),
        "local_ip": get_local_ip(),
    })


def _stream_file_range(full_path: str, start: int, length: int):
    with open(full_path, "rb") as f:
        f.seek(start)
        remaining = length
        while remaining > 0:
            chunk = f.read(min(STREAM_CHUNK_BYTES, remaining))
            if not chunk:
                break
            remaining -= len(chunk)
            yield chunk


@app.route('/download/<path:filename>')
def api_download(filename):
    # 防止路径穿越，只匹配配置的监控目录内直接文件名
    safe_name = os.path.basename(filename)
    if not safe_name or safe_name != filename:
        abort(400)

    target_path = None
    for folder in CONFIG.get("work_folders", []):
        candidate = os.path.join(folder, safe_name)
        if os.path.isfile(candidate):
            target_path = candidate
            break
    if target_path is None:
        abort(404)

    file_size = os.path.getsize(target_path)
    mime_type, _ = mimetypes.guess_type(target_path)
    if not mime_type:
        mime_type = "application/octet-stream"

    range_header = request.headers.get("Range")
    start = 0
    end = max(0, file_size - 1)
    status_code = 200

    if range_header and file_size > 0 and range_header.startswith("bytes="):
        try:
            spec = range_header[6:].split(",")[0].strip()
            s_str, e_str = spec.split("-", 1)
            if s_str:
                start = int(s_str)
                end = int(e_str) if e_str else file_size - 1
            elif e_str:
                suffix = int(e_str)
                start = max(0, file_size - suffix)
                end = file_size - 1
            if start < 0 or start >= file_size or end < start:
                return Response(status=416, headers={"Content-Range": f"bytes */{file_size}"})
            end = min(end, file_size - 1)
            status_code = 206
        except ValueError:
            start = 0
            end = file_size - 1

    content_length = (end - start + 1) if file_size > 0 else 0
    headers = {
        "Accept-Ranges": "bytes",
        "Content-Length": str(content_length),
        "Cache-Control": "no-transform",
    }
    if status_code == 206:
        headers["Content-Range"] = f"bytes {start}-{end}/{file_size}"

    body = TrackedBody(_stream_file_range(target_path, start, content_length))
    return Response(body, status=status_code, mimetype=mime_type, headers=headers, direct_passthrough=True)


# ================= 7. 主入口 =================
if __name__ == "__main__":
    psutil.cpu_percent(interval=0.1)
    port = int(CONFIG.get("api_port", 5000))
    local_ip = get_local_ip()

    print("=" * 60)
    print("  🌌 AURALIS 音乐同步与增益中枢 已启动！")
    print(f"  👉 电脑端管理后台: http://127.0.0.1:{port}")
    print(f"  📱 手机端同步地址: http://{local_ip}:{port}")
    print("  💡 提示: 请勿关闭此窗口，可在打开的浏览器网页中自由修改路径设置")
    print("  🚀 想要更快更稳: 电脑插网线 + 手机连 5GHz；或用 USB 线: adb reverse tcp:%d tcp:%d ，然后手机里电脑 IP 填 127.0.0.1" % (port, port))
    print("=" * 60)

    threading.Thread(target=worker, daemon=True).start()
    reload_watchdog()
    threading.Thread(target=scan_all_folders, daemon=True).start()

    if CONFIG.get("auto_open_browser", True):
        threading.Timer(1.2, lambda: webbrowser.open(f"http://127.0.0.1:{port}")).start()

    try:
        from waitress import serve
        logging.getLogger('waitress').setLevel(logging.ERROR)
        print("  ⚙️ 已使用 waitress 服务器（16 线程 + 256KB 流式块 + HTTP/1.1 长连接）")
        try:
            serve(
                app,
                host='0.0.0.0',
                port=port,
                threads=16,
                channel_timeout=600,
                connection_limit=512,
                send_bytes=STREAM_CHUNK_BYTES,
            )
        except TypeError:
            serve(app, host='0.0.0.0', port=port, threads=16, channel_timeout=600, connection_limit=512)
    except ImportError:
        print("  ⚠️ 未安装 waitress，回退到 Flask 自带服务器。建议执行: pip install waitress")
        app.run(host='0.0.0.0', port=port, debug=False, use_reloader=False, threaded=True)
