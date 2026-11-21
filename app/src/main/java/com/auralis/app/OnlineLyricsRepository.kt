package com.auralis.app

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

enum class LyricsSource(val label: String) {
    LOCAL("本地"),
    NETEASE("网易云"),
    QQ("QQ音乐"),
    KUGOU("酷狗"),
    LRCLIB("LrcLib"),
    NONE("无歌词")
}

data class LyricsResult(
    val lines: List<LrcLine>,
    val source: LyricsSource,
    val rawLrc: String = "",
    /** 逐字歌词的获取情况（仅供界面提示 / 排查）："HIT" 已拿到逐字，"NO_YRC" 平台没有逐字数据，"NO_CANDIDATE" 没匹配到网易云候选，"ERROR" 请求失败，"OFF" 已关闭，空 = 未知（缓存读取）。 */
    val wordInfo: String = ""
)

data class LyricCandidate(
    val platform: String,
    val id: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationSec: Int,
    val score: Double = 0.0,
    val previewLrc: String = ""
)

object OnlineLyricsRepository {

    private const val TAG = "OnlineLyricsRepo"

    // 💡 修复1：内存缓存 key 改为 audioPath，避免同名歌曲串歌词
    private val memoryCache = ConcurrentHashMap<String, LyricsResult>()

    private val client = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .build()

    private const val PC_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124 Safari/537.36"

    // ── 磁盘缓存路径 ──────────────────────────────────────────────────────────

    // 💡 修复2：用 context.cacheDir（internal），卸载 app 时自动清除
    private fun diskCacheFile(audioPath: String, context: Context): File {
        purgeLegacyCacheOnce(context)
        val dir = File(context.cacheDir, "lyrics_cache_v3").also { it.mkdirs() }
        return File(dir, "${audioPath.hashCode()}.lrc")
    }

    // 旧版本没有做严格匹配，缓存里可能躺着别的歌的歌词；换一个目录名，旧缓存自然作废并清掉。
    private val legacyPurged = java.util.concurrent.atomic.AtomicBoolean(false)
    private fun purgeLegacyCacheOnce(context: Context) {
        if (!legacyPurged.compareAndSet(false, true)) return
        try { File(context.cacheDir, "lyrics_cache").deleteRecursively(); File(context.cacheDir, "lyrics_cache_v2").deleteRecursively() } catch (_: Exception) {}
    }

    private fun readDiskCache(audioPath: String, context: Context): LyricsResult? {
        return try {
            val file = diskCacheFile(audioPath, context)
            if (!file.exists()) return null
            val raw = file.readText()
            if (raw.isBlank()) return null
            val lines = raw.lines()
            val source = LyricsSource.entries.firstOrNull { it.name == lines[0] }
                ?: LyricsSource.NETEASE
            val lrcRaw = lines.drop(1).joinToString("\n")
            val parsed = LrcParser.parseRaw(lrcRaw)
            if (parsed.isEmpty()) null
            else LyricsResult(parsed, source, lrcRaw)
        } catch (e: Exception) {
            Log.w(TAG, "读磁盘歌词缓存失败：${e.message}")
            null
        }
    }

    fun writeDiskCache(audioPath: String, result: LyricsResult, context: Context) {
        try {
            if (result.source == LyricsSource.NONE || result.rawLrc.isBlank()) return
            val file = diskCacheFile(audioPath, context)
            file.writeText("${result.source.name}\n${result.rawLrc}")
        } catch (e: Exception) {
            Log.w(TAG, "写磁盘歌词缓存失败：${e.message}")
        }
    }

    // ── 歌词黑名单 ────────────────────────────────────────────────────────────

    private fun lyricsFingerprint(source: LyricsSource, rawLrc: String): String =
        "${source.name}_${rawLrc.take(200).hashCode()}"

    private fun getBannedFingerprints(context: Context): MutableSet<String> {
        val prefs = context.getSharedPreferences("lyrics_blacklist", Context.MODE_PRIVATE)
        return prefs.getStringSet("banned", mutableSetOf())!!.toMutableSet()
    }

    fun banCurrentLyrics(audioPath: String, context: Context) {
        val cached = memoryCache[audioPath] ?: run {
            readDiskCache(audioPath, context)
        } ?: return
        if (cached.source == LyricsSource.NONE || cached.rawLrc.isBlank()) return
        val fp = lyricsFingerprint(cached.source, cached.rawLrc)
        val prefs = context.getSharedPreferences("lyrics_blacklist", Context.MODE_PRIVATE)
        val banned = getBannedFingerprints(context)
        banned.add(fp)
        prefs.edit().putStringSet("banned", banned).apply()
        Log.d(TAG, "歌词已加入黑名单：$fp")
    }

    private fun isBanned(source: LyricsSource, rawLrc: String, context: Context): Boolean =
        getBannedFingerprints(context).contains(lyricsFingerprint(source, rawLrc))

    // ── 公开 API ──────────────────────────────────────────────────────────────

    suspend fun getLyrics(
        audioPath: String,
        title: String,
        artist: String,
        context: Context,
        forceOnline: Boolean = false,
        durationMs: Long = 0L
    ): LyricsResult = withContext(Dispatchers.IO) {

        if (!forceOnline) {
            val local = LrcParser.parse(audioPath)
            if (local.isNotEmpty()) {
                Log.d(TAG, "使用本地 LRC：$audioPath")
                return@withContext LyricsResult(local, LyricsSource.LOCAL)
            }
        }

        if (!forceOnline) {
            val disk = readDiskCache(audioPath, context)
            if (disk != null) {
                memoryCache[audioPath] = disk
                Log.d(TAG, "使用磁盘歌词缓存：$audioPath")
                return@withContext disk
            }
        }

        if (!forceOnline) {
            memoryCache[audioPath]?.let {
                if (it.source != LyricsSource.NONE) return@withContext it
            }
        }

        val keyword = buildKeyword(title, artist, context)
        val unknownLabel = context.getString(R.string.unknown_artist)
        val hasArtist = artist.isNotBlank() && artist.trim() != unknownLabel
        val query = LyricsQuery(title.trim(), artist.trim(), (durationMs / 1000L).toInt())
        Log.d(TAG, "联网搜索歌词：\"$keyword\"（audioPath=$audioPath，时长=${query.durationSec}s）")

        val prefs = context.getSharedPreferences("MusicSyncPrefs", Context.MODE_PRIVATE)
        val sourcePref = prefs.getString("online_lyrics_source", "auto") ?: "auto"

        val searchOrder = when (sourcePref) {
            "163" -> listOf(LyricsSource.NETEASE, LyricsSource.QQ, LyricsSource.KUGOU, LyricsSource.LRCLIB)
            "qq" -> listOf(LyricsSource.QQ, LyricsSource.NETEASE, LyricsSource.KUGOU, LyricsSource.LRCLIB)
            "kugou" -> listOf(LyricsSource.KUGOU, LyricsSource.NETEASE, LyricsSource.QQ, LyricsSource.LRCLIB)
            "lrclib" -> listOf(LyricsSource.LRCLIB, LyricsSource.NETEASE, LyricsSource.QQ, LyricsSource.KUGOU)
            else -> listOf(LyricsSource.NETEASE, LyricsSource.QQ, LyricsSource.KUGOU, LyricsSource.LRCLIB)
        }

        // 先用"歌手 标题"搜；没有合格结果再退回"只搜标题"（歌手名写法不一致时很常见）
        val keywords = if (hasArtist) listOf(keyword, title.trim()).distinct() else listOf(keyword)

        var result: LyricsResult? = null
        outer@ for (src in searchOrder) {
            for (kw in keywords) {
                result = when (src) {
                    LyricsSource.NETEASE -> fetchNeteaseLyrics(kw, query, durationMs, context)
                    LyricsSource.QQ -> fetchQQLyrics(kw, query, durationMs, context)
                    LyricsSource.KUGOU -> fetchKugouLyrics(kw, query, durationMs, context)
                    LyricsSource.LRCLIB -> fetchLrcLibLyrics(kw, query, durationMs, context)
                    else -> null
                }
                if (result != null && result.lines.isNotEmpty()) break@outer
            }
        }

        var finalResult = result ?: LyricsResult(emptyList(), LyricsSource.NONE)

        // 逐字歌词：不论用户选的是哪个平台，只要当前歌词是逐行的，就再去网易云试着补一份逐字版本。
        // （以前只有"网易云排第一"的时候才会尝试逐字，换了平台就全部失效了。）
        if (finalResult.lines.isNotEmpty()) {
            val wordLevel = prefs.getBoolean("word_lyrics_enabled", true)
            finalResult = when {
                !wordLevel -> finalResult.copy(wordInfo = "OFF")
                finalResult.lines.any { it.words != null } -> finalResult.copy(wordInfo = "HIT")
                finalResult.source == LyricsSource.NETEASE -> finalResult.copy(wordInfo = "NO_YRC")
                else -> {
                    val (upgraded, status) = tryNeteaseWordLevel(keywords, query, durationMs, context)
                    upgraded ?: finalResult.copy(wordInfo = status)
                }
            }
            Log.d(TAG, "歌词来源=${finalResult.source} 逐字状态=${finalResult.wordInfo}")
        }

        memoryCache[audioPath] = finalResult
        writeDiskCache(audioPath, finalResult, context)

        finalResult
    }

    fun clearCache(audioPath: String, context: Context) {
        memoryCache.remove(audioPath)
        try {
            diskCacheFile(audioPath, context).delete()
            Log.d(TAG, "已清除歌词缓存：$audioPath")
        } catch (e: Exception) {
            Log.w(TAG, "清除磁盘歌词缓存失败：${e.message}")
        }
    }

    suspend fun refreshFromNetwork(
        audioPath: String,
        title: String,
        artist: String,
        context: Context,
        durationMs: Long = 0L
    ): LyricsResult {
        clearCache(audioPath, context)
        return getLyrics(audioPath, title, artist, context, forceOnline = true, durationMs = durationMs)
    }

    fun updateCacheMemoryAndDisk(audioPath: String, result: LyricsResult, context: Context) {
        memoryCache[audioPath] = result
        writeDiskCache(audioPath, result, context)
    }

    // ── 各平台：按分数取前 3 个达标候选，依次尝试，不再盲取第一条 ─────────────────────

    private const val MAX_TRIES = 3

    private fun tryRanked(
        platformName: String,
        source: LyricsSource,
        ranked: List<LyricCandidate>,
        durationMs: Long,
        context: Context,
        fetchEnhanced: ((LyricCandidate) -> String?)? = null,
        fetchRaw: (LyricCandidate) -> String?
    ): LyricsResult? {
        val wordLevel = context.getSharedPreferences("MusicSyncPrefs", Context.MODE_PRIVATE)
            .getBoolean("word_lyrics_enabled", true)
        for (cand in ranked.take(MAX_TRIES)) {
            // 先试逐字版本（拿不到就静默回退到普通逐行歌词）
            if (wordLevel && fetchEnhanced != null) {
                val enhanced = try { fetchEnhanced(cand) } catch (e: Exception) { null }
                if (!enhanced.isNullOrBlank()) {
                    val eLines = LrcParser.parseRaw(enhanced)
                    if (eLines.isNotEmpty() && eLines.any { it.words != null } &&
                        LyricsMatcher.lrcFitsDuration(eLines, durationMs) && !isBanned(source, enhanced, context)) {
                        Log.d(TAG, "$platformName 逐字歌词获取成功：「${cand.title}」${eLines.size} 行")
                        return LyricsResult(eLines, source, enhanced)
                    }
                }
            }
            val raw = (try { fetchRaw(cand) } catch (e: Exception) { null }) ?: continue
            if (isBanned(source, raw, context)) continue
            val lines = LrcParser.parseRaw(raw)
            if (lines.isEmpty()) continue
            if (!LyricsMatcher.lrcFitsDuration(lines, durationMs)) {
                Log.d(TAG, "$platformName 候选「${cand.title}」时间轴与歌曲时长对不上，丢弃")
                continue
            }
            Log.d(TAG, "$platformName 歌词获取成功：「${cand.title} - ${cand.artist}」${lines.size} 行（得分 ${"%.2f".format(cand.score)}）")
            return LyricsResult(lines, source, raw)
        }
        return null
    }

    private fun fetchNeteaseLyrics(keyword: String, q: LyricsQuery, durationMs: Long, context: Context): LyricsResult? {
        return try {
            val ranked = LyricsMatcher.rank(q, NeteaseLyricsFetcher.searchCandidates(context, keyword, 0), context.getString(R.string.unknown_artist))
            tryRanked("网易云", LyricsSource.NETEASE, ranked, durationMs, context,
                fetchEnhanced = { NeteaseLyricsFetcher.fetchEnhancedLyric(context, it.id) }) { NeteaseLyricsFetcher.fetchLyric(context, it.id) }
        } catch (e: Exception) {
            Log.w(TAG, "网易云歌词失败：${e.message}"); null
        }
    }

    private fun fetchQQLyrics(keyword: String, q: LyricsQuery, durationMs: Long, context: Context): LyricsResult? {
        return try {
            val ranked = LyricsMatcher.rank(q, QQMusicLyricsFetcher.searchCandidates(keyword, 0), context.getString(R.string.unknown_artist))
            tryRanked("QQ音乐", LyricsSource.QQ, ranked, durationMs, context) { QQMusicLyricsFetcher.fetchLyric(it.id) }
        } catch (e: Exception) {
            Log.w(TAG, "QQ音乐歌词失败：${e.message}"); null
        }
    }

    private fun fetchKugouLyrics(keyword: String, q: LyricsQuery, durationMs: Long, context: Context): LyricsResult? {
        return try {
            val ranked = LyricsMatcher.rank(q, KuGouLyricsFetcher.searchCandidates(keyword, 0), context.getString(R.string.unknown_artist))
            tryRanked("酷狗", LyricsSource.KUGOU, ranked, durationMs, context) { KuGouLyricsFetcher.fetchLyric(it.id) }
        } catch (e: Exception) {
            Log.w(TAG, "酷狗歌词失败：${e.message}"); null
        }
    }

    private fun fetchLrcLibLyrics(keyword: String, q: LyricsQuery, durationMs: Long, context: Context): LyricsResult? {
        return try {
            val ranked = LyricsMatcher.rank(q, LrcLibLyricsFetcher.searchCandidates(keyword, 0), context.getString(R.string.unknown_artist))
            tryRanked("LrcLib", LyricsSource.LRCLIB, ranked, durationMs, context) {
                if (it.previewLrc.isNotEmpty()) it.previewLrc else LrcLibLyricsFetcher.fetchLyric(it.id)
            }
        } catch (e: Exception) {
            Log.w(TAG, "LrcLib歌词失败：${e.message}"); null
        }
    }

    /** 去网易云找这首歌的逐字版本。返回 (结果, 状态)：状态见 [LyricsResult.wordInfo]。 */
    private fun tryNeteaseWordLevel(
        keywords: List<String>, q: LyricsQuery, durationMs: Long, context: Context
    ): Pair<LyricsResult?, String> {
        var sawCandidate = false
        var error = false
        val unknown = context.getString(R.string.unknown_artist)
        for (kw in keywords) {
            val ranked = try {
                LyricsMatcher.rank(q, NeteaseLyricsFetcher.searchCandidates(context, kw, 0), unknown)
            } catch (e: Exception) { error = true; emptyList() }
            for (cand in ranked.take(2)) {
                sawCandidate = true
                val enhanced = (try { NeteaseLyricsFetcher.fetchEnhancedLyric(context, cand.id) } catch (e: Exception) { error = true; null }) ?: continue
                val lines = LrcParser.parseRaw(enhanced)
                if (lines.isNotEmpty() && lines.any { it.words != null } &&
                    LyricsMatcher.lrcFitsDuration(lines, durationMs) && !isBanned(LyricsSource.NETEASE, enhanced, context)) {
                    Log.d(TAG, "逐字歌词（网易云）获取成功：「${cand.title}」${lines.size} 行")
                    return LyricsResult(lines, LyricsSource.NETEASE, enhanced, "HIT") to "HIT"
                }
            }
        }
        return null to (if (!sawCandidate) (if (error) "ERROR" else "NO_CANDIDATE") else "NO_YRC")
    }

    // ── 工具 ──────────────────────────────────────────────────────────────────

    private fun getJson(
        url: String,
        headers: Map<String, String> = emptyMap()
    ): JSONObject? {
        return try {
            val req = Request.Builder().url(url).apply {
                headers.forEach { (k, v) -> addHeader(k, v) }
            }.build()
            val body = client.newCall(req).execute().use { it.body?.string() }
                ?: return null
            JSONObject(body)
        } catch (e: Exception) {
            null
        }
    }

    private fun buildKeyword(title: String, artist: String, context: Context): String {
        val t = title.trim()
        val a = artist.trim()
        return if (a.isEmpty() || a == context.getString(R.string.unknown_artist)) t else "$a $t"
    }
}