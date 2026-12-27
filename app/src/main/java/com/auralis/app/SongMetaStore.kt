package com.auralis.app

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

const val COVER_UNKNOWN = 0
const val COVER_LOCAL = 1      // 内嵌 / 系统媒体库
const val COVER_NETWORK = 2    // 联网抓取
const val COVER_NONE = 3       // 查过了，确实没有（带检查时间，过期后才会重试）

const val LYRICS_UNKNOWN = 0
const val LYRICS_HAS = 1
const val LYRICS_NONE = 2
const val LYRICS_INSTRUMENTAL = 3

/**
 * 一首歌的持久化元数据：音质、封面状态、主题色、歌词状态。
 * 存在 filesDir（不是 cacheDir）里——系统清理缓存、用户点"清除缓存"都不会丢，
 * 所以联网抓到的东西只抓一次，抓不到的也只在过期后才重试。
 */
class SongMeta(val path: String, var size: Long) {
    var specReady = false
    var vivid = false              // 全景声（av3a）
    var bitRate = 0L
    var sampleRate = 0
    var bitDepth = 0
    var channels = 0

    var coverState = COVER_UNKNOWN
    var coverCheckedAt = 0L

    /** 打包后的主题色（见 [AlbumPalette.pack]），null = 还没提取过。 */
    var theme: List<Int>? = null
    /** 主题色提取算法版本号（v2：宽色域 + 真实黑白/单色识别，旧版 v1 自动作废重提，不丢歌词/封面缓存）。 */
    var themeVersion: Int = CURRENT_THEME_VERSION

    var lyricsState = LYRICS_UNKNOWN
    var lyricsSource = ""
    var lyricsWord = false
    var lyricsCheckedAt = 0L

    fun toSpec(song: Song): AudioSpec = AudioSpec(
        format = if (vivid) "flac-av3a" else CueSheetParser.sourcePath(song.data),
        bitRate = bitRate,
        sampleRate = song.samplingRate.takeIf { it > 0 } ?: sampleRate,
        bitDepth = song.bitDepth.takeIf { it > 0 } ?: bitDepth,
        channels = if (channels > 0) channels else 2
    )

    fun toJson(): JSONObject = JSONObject().apply {
        put("p", path); put("z", size)
        put("sr", specReady); put("vv", vivid); put("br", bitRate)
        put("sm", sampleRate); put("bd", bitDepth); put("ch", channels)
        put("cs", coverState); put("ct", coverCheckedAt)
        theme?.let { t ->
            put("th", JSONArray().also { a -> t.forEach { c -> a.put(c) } })
            put("tv", CURRENT_THEME_VERSION)
        }
        put("ls", lyricsState); put("lo", lyricsSource); put("lw", lyricsWord); put("lt", lyricsCheckedAt)
    }

    companion object {
        const val CURRENT_THEME_VERSION = 2

        fun fromJson(o: JSONObject): SongMeta = SongMeta(o.getString("p"), o.optLong("z", 0L)).apply {
            specReady = o.optBoolean("sr", false); vivid = o.optBoolean("vv", false)
            bitRate = o.optLong("br", 0L); sampleRate = o.optInt("sm", 0)
            bitDepth = o.optInt("bd", 0); channels = o.optInt("ch", 0)
            coverState = o.optInt("cs", COVER_UNKNOWN); coverCheckedAt = o.optLong("ct", 0L)
            themeVersion = o.optInt("tv", 1)
            if (themeVersion >= CURRENT_THEME_VERSION) {
                o.optJSONArray("th")?.let { a -> theme = List(a.length()) { i -> a.getInt(i) } }
            } else {
                theme = null
            }
            lyricsState = o.optInt("ls", LYRICS_UNKNOWN); lyricsSource = o.optString("lo", "")
            lyricsWord = o.optBoolean("lw", false); lyricsCheckedAt = o.optLong("lt", 0L)
        }
    }
}

object SongMetaStore {

    private const val TAG = "SongMetaStore"
    private const val FILE = "song_meta_v1.jsonl"

    private val map = ConcurrentHashMap<String, SongMeta>()
    private val loadLock = Any()
    @Volatile private var loaded = false
    private val saveQueued = AtomicBoolean(false)
    private val io = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "Auralis-SongMeta").also { it.isDaemon = true; it.priority = Thread.MIN_PRIORITY }
    }

    private fun file(context: Context) = File(context.applicationContext.filesDir, FILE)

    fun ensureLoaded(context: Context) {
        if (loaded) return
        synchronized(loadLock) {
            if (loaded) return
            try {
                val f = file(context)
                if (f.exists()) f.forEachLine { line ->
                    if (line.isBlank()) return@forEachLine
                    try { SongMeta.fromJson(JSONObject(line)).let { map[it.path] = it } } catch (_: Exception) {}
                }
            } catch (e: Exception) {
                Log.w(TAG, "读取元数据失败：${e.message}")
            }
            loaded = true
        }
    }

    /** 取（必要时新建）这首歌的元数据；文件大小变了说明文件被改过，旧数据作废。 */
    fun get(context: Context, path: String, size: Long): SongMeta {
        ensureLoaded(context)
        val existing = map[path]
        if (existing != null && (size <= 0L || existing.size <= 0L || existing.size == size)) {
            if (existing.size <= 0L && size > 0L) existing.size = size
            return existing
        }
        return SongMeta(path, size).also { map[path] = it }
    }

    fun peek(context: Context, path: String): SongMeta? {
        ensureLoaded(context)
        val m = map[path] ?: return null
        val len = try { File(path).length() } catch (_: Exception) { 0L }
        return if (len <= 0L || m.size <= 0L || m.size == len) m else null
    }

    fun update(context: Context, song: Song, block: (SongMeta) -> Unit) {
        val m = get(context, song.data, song.size)
        synchronized(m) { block(m) }
        scheduleSave(context)
    }

    fun updateByPath(context: Context, path: String, block: (SongMeta) -> Unit) {
        ensureLoaded(context)
        val len = try { File(path).length() } catch (_: Exception) { 0L }
        val m = get(context, path, len)
        synchronized(m) { block(m) }
        scheduleSave(context)
    }

    fun remove(context: Context, path: String) {
        ensureLoaded(context)
        map.remove(path)
        scheduleSave(context)
    }

    /** 合并写盘：2 秒内的多次修改只落盘一次，原子替换文件，写到一半被杀也不会损坏。 */
    private fun scheduleSave(context: Context) {
        if (!saveQueued.compareAndSet(false, true)) return
        val app = context.applicationContext
        io.schedule({
            saveQueued.set(false)
            try {
                val target = file(app)
                val tmp = File(target.parentFile, "$FILE.tmp")
                tmp.bufferedWriter().use { w ->
                    map.values.forEach { m ->
                        val json = synchronized(m) { m.toJson() }
                        w.write(json.toString()); w.newLine()
                    }
                }
                if (!tmp.renameTo(target)) { target.delete(); tmp.renameTo(target) }
            } catch (e: Exception) {
                Log.w(TAG, "写入元数据失败：${e.message}")
            }
        }, 2, TimeUnit.SECONDS)
    }
}
