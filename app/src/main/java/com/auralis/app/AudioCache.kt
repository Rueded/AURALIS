package com.auralis.app

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import android.util.LruCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/** [spec] 为 null 表示"这条内存记录只带了封面，音质还没算过"，界面不能把它当成"没有音质标"。 */
data class CachedAudioInfo(val spec: AudioSpec?, val bitmap: ImageBitmap?)

// ==========================================
// 列表用的封面缩略图 + 音质标：分阶段加载
// 1) 瞬间：音质标直接由数据库字段 + 文件大小 / 时长估算（不碰文件、不等网络）
// 2) 本地：内嵌封面 / 系统媒体库封面 → 256px 缩略图，永久存在 filesDir
// 3) 后台：联网封面排队抓（同时最多 2 个），抓不到记 7 天，之后才重试
// 以前这三件事在同一个函数里串行做，没内嵌封面的歌要等联网抓图结束，音质标才会出来。
// ==========================================
object AudioCache {
    private const val TAG = "AudioCache"
    private const val MEM_BYTES = 40 * 1024 * 1024
    private const val NEGATIVE_COVER_TTL_MS = 7L * 24 * 3600 * 1000

    // 按字节计量（以前是"1000 条"，每条又是大图，有 OOM 风险）
    private val memoryCache = object : LruCache<String, CachedAudioInfo>(MEM_BYTES) {
        override fun sizeOf(key: String, value: CachedAudioInfo): Int {
            val b = value.bitmap ?: return 256
            return b.width * b.height * 4 + 256
        }
    }
    private val loadingMutexes = ConcurrentHashMap<String, Mutex>()

    private val netScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val netGate = Semaphore(2)
    private val netInFlight = ConcurrentHashMap.newKeySet<String>()

    private val _coverUpdates = MutableSharedFlow<String>(extraBufferCapacity = 64)
    /** 某首歌的封面后来才抓到 / 更新了：列表里对应的行收到后重新取图。 */
    val coverUpdates: SharedFlow<String> = _coverUpdates

    /** 细粒度 Compose 快照版本号：每行只订阅自己路径的版本，避免每个缩略图开 SharedFlow + StateFlow 协程。 */
    val coverVersions = androidx.compose.runtime.mutableStateMapOf<String, Int>()
    private fun bumpCoverVersion(path: String) {
        coverVersions[path] = (coverVersions[path] ?: 0) + 1
    }

    // ── 内存缓存 ─────────────────────────────────────────────────────────────

    /** 内存里只放缩略图；传进来的是全屏大图时先缩小。 */
    fun putCoverInMemory(path: String, bmp: ImageBitmap) {
        val thumb = toThumbImage(bmp)
        val existing = memoryCache.get(path)
        memoryCache.put(path, CachedAudioInfo(existing?.spec, thumb))
        bumpCoverVersion(path)
    }

    private fun toThumbImage(bmp: ImageBitmap): ImageBitmap {
        val side = maxOf(bmp.width, bmp.height)
        if (side <= CoverArtCache.THUMB_SIZE + 64) return bmp
        return try {
            val src = bmp.asAndroidBitmap()
            val ratio = CoverArtCache.THUMB_SIZE.toFloat() / side
            Bitmap.createScaledBitmap(src, (src.width * ratio).toInt().coerceAtLeast(1), (src.height * ratio).toInt().coerceAtLeast(1), true).asImageBitmap()
        } catch (e: Throwable) { bmp }
    }

    fun removeFromMemory(path: String) {
        memoryCache.remove(path)
        bumpCoverVersion(path)
    }
    fun clearMemory() {
        memoryCache.evictAll()
        coverVersions.clear()
    }
    fun getFromMemory(path: String): CachedAudioInfo? = memoryCache.get(path)

    // ── 阶段 1：瞬间音质标 ───────────────────────────────────────────────────

    /**
     * 不碰文件、不查库：位深 / 采样率用歌曲记录里已有的值，码率用 "文件大小 ÷ 时长" 估算（有损格式的徽章靠它）。
     * 声道数先按立体声，等后台读到真实值再更新（全景声文件会因此晚一点出现 "5.1" 之类的标签）。
     */
    fun quickSpec(song: Song): AudioSpec {
        val physical = CueSheetParser.sourcePath(song.data)
        val avgBitrate = if (!CueSheetParser.isCueTrack(song.data) && song.duration > 0 && song.size > 0) {
            song.size * 8_000L / song.duration
        } else 0L
        return AudioSpec(
            format = physical,
            bitRate = avgBitrate,
            sampleRate = if (song.samplingRate > 0) song.samplingRate else 44100,
            bitDepth = if (song.bitDepth > 0) song.bitDepth else 16,
            channels = 2
        )
    }

    // ── 阶段 2：从持久化存储读取（很快）────────────────────────────────────────

    suspend fun loadFromDisk(context: Context, song: Song): CachedAudioInfo? = withContext(Dispatchers.IO) {
        try {
            val meta = SongMetaStore.get(context, song.data, song.size)
            val thumb = CoverArtCache.loadThumb(context, song.data)
            if (!meta.specReady && thumb == null) return@withContext null
            val info = CachedAudioInfo(if (meta.specReady) meta.toSpec(song) else null, thumb?.asImageBitmap())
            memoryCache.put(song.data, info)
            info
        } catch (e: Exception) {
            Log.w(TAG, "读取持久化元数据失败：${e.message}")
            null
        }
    }

    /**
     * 补全一首歌：精确音质（码率 / 声道 / 位深）+ 本地封面缩略图。**不会等待联网**——
     * 没有本地封面时，联网抓取被排进后台队列，抓到后通过 [coverUpdates] 通知界面。
     */
    suspend fun extractAndSave(context: Context, song: Song): CachedAudioInfo {
        val mutex = loadingMutexes.getOrPut(song.data) { Mutex() }
        return mutex.withLock {
            val cached = memoryCache.get(song.data)
            if (cached != null && cached.spec != null) {
                // 封面"已经有了"或"已经查过确实没有 / 正在后台抓"：直接用，不重复做 IO
                val m = SongMetaStore.get(context, song.data, song.size)
                if (cached.bitmap != null || netInFlight.contains(song.data) || m.coverState == COVER_NONE) return@withLock cached
            }

            val info = withContext(Dispatchers.IO) {
                val meta = SongMetaStore.get(context, song.data, song.size)

                // —— 音质 ——
                val spec: AudioSpec = if (meta.specReady) meta.toSpec(song) else computeSpec(context, song, meta)

                // —— 封面（只做本地的，快）——
                var bmp: Bitmap? = CoverArtCache.loadThumb(context, song.data)
                if (bmp == null) {
                    bmp = loadLocalThumb(context, song, meta)
                    if (bmp == null) maybeEnqueueNetworkCover(context, song, meta)
                }
                val result = CachedAudioInfo(spec, bmp?.asImageBitmap())
                if (bmp != null && song.data == PlayerStateHolder.currentPath) {
                    try { PlayerStateHolder.updateFromBitmap(bmp, song.data) } catch (_: Exception) {}
                }
                result
            }
            memoryCache.put(song.data, info)
            loadingMutexes.remove(song.data)
            info
        }
    }

    private fun computeSpec(context: Context, song: Song, meta: SongMeta): AudioSpec {
        val physical = CueSheetParser.sourcePath(song.data)
        if (physical.startsWith("http://", true) || physical.startsWith("https://", true)) {
            return AudioSpec(
                format = song.data.substringBefore('?'),
                bitRate = if (song.duration > 0 && song.size > 0) song.size * 8_000L / song.duration else 0L,
                sampleRate = if (song.samplingRate > 0) song.samplingRate else 44100,
                bitDepth = song.bitDepth,
                channels = 2
            )
        }
        if (DsdParser.isDsdPath(physical)) {
            val dsd = DsdParser.parseHeader(physical)
            if (dsd != null) {
                val spec = AudioSpec(
                    format = physical,
                    bitRate = dsd.sampleRate.toLong() * dsd.channelCount,
                    sampleRate = dsd.sampleRate,
                    bitDepth = 1,
                    channels = dsd.channelCount
                )
                SongMetaStore.update(context, song) {
                    it.specReady = true; it.vivid = false
                    it.bitRate = spec.bitRate; it.sampleRate = spec.sampleRate; it.bitDepth = 1; it.channels = spec.channels
                }
                return spec
            }
        }
        var bitRate = 0L
        var sampleRate = if (song.samplingRate > 0) song.samplingRate else 44100
        var bitDepth = if (song.bitDepth > 0) song.bitDepth else 16
        var channels = 2
        var isVivid = false
        try {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(physical)
                bitRate = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toLongOrNull() ?: 0L
                if (song.samplingRate <= 0) {
                    sampleRate = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_SAMPLERATE)?.toIntOrNull() ?: sampleRate
                }
            } finally { try { retriever.release() } catch (_: Exception) {} }
        } catch (e: Exception) { Log.w(TAG, "读取码率失败：${e.message}") }

        // 一次 MediaExtractor 同时拿声道数、全景声标记、PCM 位深（以前开了两次）
        try {
            val extractor = android.media.MediaExtractor()
            try {
                extractor.setDataSource(physical)
                for (i in 0 until extractor.trackCount) {
                    val fmt = extractor.getTrackFormat(i)
                    val mime = fmt.getString(android.media.MediaFormat.KEY_MIME) ?: ""
                    if (!mime.startsWith("audio/")) continue
                    if (fmt.containsKey(android.media.MediaFormat.KEY_CHANNEL_COUNT)) {
                        val c = fmt.getInteger(android.media.MediaFormat.KEY_CHANNEL_COUNT)
                        if (c > channels) channels = c
                    }
                    if (mime.contains("av3a", true)) isVivid = true
                    if (song.bitDepth <= 0 && fmt.containsKey(android.media.MediaFormat.KEY_PCM_ENCODING)) {
                        bitDepth = when (fmt.getInteger(android.media.MediaFormat.KEY_PCM_ENCODING)) {
                            android.media.AudioFormat.ENCODING_PCM_16BIT -> 16
                            android.media.AudioFormat.ENCODING_PCM_FLOAT -> 32
                            else -> 24
                        }
                    }
                    break
                }
            } finally { try { extractor.release() } catch (_: Exception) {} }
        } catch (e: Exception) { /* 读不出来就用默认值 */ }
        if (isVivid || physical.lowercase().contains("av3a")) channels = 12

        val spec = AudioSpec(
            format = if (isVivid) "flac-av3a" else physical,
            bitRate = bitRate, sampleRate = sampleRate, bitDepth = bitDepth, channels = channels
        )
        SongMetaStore.update(context, song) {
            it.specReady = true; it.vivid = isVivid
            it.bitRate = bitRate; it.sampleRate = sampleRate; it.bitDepth = bitDepth; it.channels = channels
        }
        return spec
    }

    /** 本地封面：先内嵌图，再系统媒体库。命中后生成 256px 缩略图永久保存。 */
    private fun loadLocalThumb(context: Context, song: Song, meta: SongMeta): Bitmap? {
        var source: Bitmap? = null
        var fromNetworkStore = false

        val pic = CoverArtCache.readEmbeddedPicture(song.data)
        if (pic != null) source = CoverArtCache.decodeSampled(pic, 1024)

        if (source == null) {
            // 之前联网抓到、存在 filesDir 里的高清图
            source = CoverArtCache.loadBitmapFromDisk(context, song.data)
            fromNetworkStore = source != null
        }
        if (source == null) {
            source = CoverArtCache.decodeFolderCover(song.data, 1024)
        }
        if (source == null) {
            source = try {
                val isUnknownAlbum = song.album.isBlank() || song.album.equals("Unknown", true) ||
                        song.album.equals("Unknown album", true) || song.album.equals("Music", true) || song.album == "未知专辑"
                if (isUnknownAlbum) null
                else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, song.id)
                    context.contentResolver.loadThumbnail(uri, android.util.Size(400, 400), null)
                } else {
                    val artUri = android.net.Uri.parse("content://media/external/audio/albumart/${song.albumId}")
                    context.contentResolver.openInputStream(artUri)?.use { BitmapFactory.decodeStream(it) }
                }
            } catch (e: Exception) { null }
        }
        val src = source ?: return null
        val thumb = CoverArtCache.saveThumb(context, song.data, src)
        SongMetaStore.update(context, song) {
            it.coverState = if (fromNetworkStore) COVER_NETWORK else COVER_LOCAL
        }
        return thumb
    }

    /** 联网抓封面：排队、限并发、带"没找到"的负缓存；不会阻塞调用方。 */
    private fun maybeEnqueueNetworkCover(context: Context, song: Song, meta: SongMeta) {
        val now = System.currentTimeMillis()
        if (meta.coverState == COVER_NONE && now - meta.coverCheckedAt < NEGATIVE_COVER_TTL_MS) return
        if (!netInFlight.add(song.data)) return
        val app = context.applicationContext
        netScope.launch {
            try {
                netGate.withPermit {
                    val hi = CoverFetcher.fetchHighResCover(app, song.title, song.artist)
                    if (hi != null) {
                        CoverArtCache.saveBitmap(app, song.data, hi)
                        val thumb = CoverArtCache.saveThumb(app, song.data, hi)
                        SongMetaStore.update(app, song) { it.coverState = COVER_NETWORK; it.coverCheckedAt = System.currentTimeMillis() }
                        val old = memoryCache.get(song.data)
                        memoryCache.put(song.data, CachedAudioInfo(old?.spec, thumb.asImageBitmap()))
                        bumpCoverVersion(song.data)
                        if (song.data == PlayerStateHolder.currentPath) {
                            // 联网拿到的是新封面：允许重新取色
                            PlayerStateHolder.updateFromBitmap(hi, song.data, force = true)
                        }
                        _coverUpdates.tryEmit(song.data)
                    } else {
                        SongMetaStore.update(app, song) { it.coverState = COVER_NONE; it.coverCheckedAt = System.currentTimeMillis() }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "联网封面失败：${e.message}")
            } finally {
                netInFlight.remove(song.data)
            }
        }
    }
}

// ==========================================
// 音质分类引擎
// ==========================================
data class AudioSpec(
    val format: String = "",
    val bitRate: Long = 0,
    val sampleRate: Int = 0,
    val bitDepth: Int = 16,
    val channels: Int = 2
) {
    val formatDisplayName: String get() {
        val raw = format.trim()
        if (raw.isEmpty()) return "PCM"
        val leaf = raw.substringAfterLast('/').substringAfterLast('\\')
        val ext = if ('.' in leaf) leaf.substringAfterLast('.') else leaf
        return ext.uppercase().ifBlank { "PCM" }
    }

    val isLossless: Boolean get() =
        format.contains("flac", true) || format.contains("wav", true) ||
                format.contains("alac", true) || format.contains("ape", true)

    val isSpatial: Boolean get() = channels > 2

    val spatialLabel: String get() = when (channels) {
        3 -> "2.1"; 4 -> "4.0"; 5 -> "5.0"; 6 -> "5.1"
        7 -> "6.1"; 8 -> "7.1"; 10 -> "9.1"; 12 -> "7.1.4"
        else -> "${channels}CH"
    }

    val spatialColor: Color get() = when (channels) {
        3, 4 -> Color(0xFF38BDF8)
        5, 6 -> Color(0xFF818CF8)
        7, 8 -> Color(0xFFC084FC)
        10, 12 -> Color(0xFFFB7185)
        else -> Color(0xFF2DD4BF)
    }

    val level: AudioLevel get() = when {
        format.contains("dsf", true) || format.contains("dff", true) -> AudioLevel.DSD
        bitDepth >= 24 && sampleRate >= 352800 -> AudioLevel.DXD
        bitDepth >= 24 && sampleRate >= 192000 -> AudioLevel.MASTER
        bitDepth >= 24 && sampleRate >= 96000 -> AudioLevel.HI_RES_PLUS
        (bitDepth >= 24 && sampleRate >= 44100) || (bitDepth == 16 && sampleRate >= 96000) -> AudioLevel.HI_RES
        isLossless && sampleRate == 44100 && bitDepth == 16 -> AudioLevel.CD
        isLossless && bitDepth == 16 && sampleRate <= 48000 -> AudioLevel.SQ
        isLossless -> AudioLevel.LOSSLESS
        bitRate >= 320000 -> AudioLevel.HQ
        bitRate in 1..127999 -> AudioLevel.LQ
        else -> AudioLevel.STANDARD
    }

    val specText: String get() = buildString {
        append(level.label)
        append("  ")
        if (bitDepth > 0) append("${bitDepth}bit / ")
        else if (bitRate > 0) append("${bitRate / 1000}kbps / ")
        append(if (sampleRate > 0) "${sampleRate / 1000.0}kHz" else "—")
    }
}

/**
 * 手调金属与宝石质感音质标色表（自带暗底高对比度，严禁再套 ensureReadableOnDark 漂白）：
 *  - MASTER 恢复经典炽烈工作室赤橙红，DSD 使用香槟铂金清晰区分，STANDARD 保持钛银灰不发粉。
 */
enum class AudioLevel(val label: String, val color: Color) {
    LQ("LQ", Color(0xFFA1887F)),
    STANDARD("Standard", Color(0xFF94A3B8)),
    HQ("HQ", Color(0xFF4ADE80)),
    CD("CD", Color(0xFF2DD4BF)),
    LOSSLESS("Lossless", Color(0xFFC084FC)),
    SQ("Studio", Color(0xFFA78BFA)),
    HI_RES("Hi-Res", Color(0xFFFBBF24)),
    HI_RES_PLUS("Hi-Res+", Color(0xFFF59E0B)),
    MASTER("Master", Color(0xFFFF5A26)),
    DXD("DXD", Color(0xFF38BDF8)),
    DSD("DSD", Color(0xFFF4C44E))
}
