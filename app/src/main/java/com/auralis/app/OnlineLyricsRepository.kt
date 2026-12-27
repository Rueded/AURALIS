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
    val previewLrc: String = "",
    val artistId: Long = 0L
)

object OnlineLyricsRepository {

    private const val TAG = "OnlineLyricsRepo"

    // 修复1：内存缓存 key 改为 audioPath，避免同名歌曲串歌词
    private val memoryCache = ConcurrentHashMap<String, LyricsResult>()

    private val client = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .build()

    private const val PC_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124 Safari/537.36"

    // ── 磁盘存储 ──────────────────────────────────────────────────────────────
    // 歌词放在 filesDir/lyrics_v1（不是 cacheDir）：系统清理缓存、用户点"清除缓存"都不会丢，
    // 联网拿到的歌词只拿一次，手动选过的也一直保留。键用路径 MD5（以前是 hashCode，会撞）。

    private const val NEGATIVE_TTL_MS = 7L * 24 * 3600 * 1000 // "查过没有歌词"的记录保留 7 天

    private fun storeDir(context: Context): File =
        File(context.applicationContext.filesDir, "lyrics_v1").also { it.mkdirs() }

    private fun diskCacheFile(audioPath: String, context: Context): File {
        val file = File(storeDir(context), "${CoverArtCache.pathToKey(audioPath)}.lrc")
        migrateLegacy(audioPath, file, context)
        return file
    }

    private fun noneMarker(audioPath: String, context: Context) =
        File(storeDir(context), "${CoverArtCache.pathToKey(audioPath)}.none")

    private fun manualMarker(audioPath: String, context: Context) =
        File(storeDir(context), "${CoverArtCache.pathToKey(audioPath)}.manual")

    fun hasManualOverride(audioPath: String, context: Context): Boolean =
        manualMarker(audioPath, context).exists()

    fun clearManualOverride(audioPath: String, context: Context) {
        try { manualMarker(audioPath, context).delete() } catch (_: Exception) {}
    }

    /** 旧版（cacheDir/lyrics_cache_v3，以 hashCode 为名）里的歌词，第一次用到时搬过来，手动选过的也不会丢。 */
    private fun migrateLegacy(audioPath: String, target: File, context: Context) {
        if (target.exists()) return
        try {
            val old = File(File(context.cacheDir, "lyrics_cache_v3"), "${audioPath.hashCode()}.lrc")
            if (old.exists()) { old.copyTo(target, overwrite = false); old.delete() }
        } catch (_: Exception) {}
    }

    private fun isNegativeCached(audioPath: String, context: Context): Boolean {
        val m = noneMarker(audioPath, context)
        if (!m.exists()) return false
        return System.currentTimeMillis() - m.lastModified() < NEGATIVE_TTL_MS
    }

    private fun markNegative(audioPath: String, context: Context) {
        try { noneMarker(audioPath, context).writeText("none") } catch (_: Exception) {}
    }

    fun peekMemory(audioPath: String): LyricsResult? = memoryCache[audioPath]

    fun hasDiskCache(audioPath: String, context: Context): Boolean =
        audioPath.isNotBlank() && runCatching { diskCacheFile(audioPath, context).exists() }.getOrDefault(false)

    internal fun readDiskCache(audioPath: String, context: Context): LyricsResult? {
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
            noneMarker(audioPath, context).delete()
            LyricsSearchIndex.indexSongLyrics(audioPath, result.lines)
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

    private fun readEmbeddedLyrics(audioPath: String): List<LrcLine> {
        val realPath = CueSheetParser.sourcePath(audioPath)
        val file = File(realPath)
        if (!file.isFile || !file.canRead() || DsdParser.isDsdPath(realPath)) return emptyList()
        return try {
            java.util.logging.Logger.getLogger("org.jaudiotagger").level = java.util.logging.Level.OFF
            val tag = org.jaudiotagger.audio.AudioFileIO.read(file).tag ?: return emptyList()
            val raw = tag.getFirst(org.jaudiotagger.tag.FieldKey.LYRICS)?.trim().orEmpty()
            if (raw.isEmpty()) return emptyList()
            val synced = LrcParser.parseRaw(raw)
            if (synced.isNotEmpty()) {
                synced
            } else {
                raw.lines()
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .mapIndexed { idx, line -> LrcLine(idx.toLong() * 10L, line) }
            }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    suspend fun getLyrics(
        audioPath: String,
        title: String,
        artist: String,
        context: Context,
        forceOnline: Boolean = false,
        durationMs: Long = 0L
    ): LyricsResult = withContext(Dispatchers.IO) {

        // Manual override chosen from "Select Lyrics" ALWAYS beats local sidecar / embedded lyrics!
        if (!forceOnline && hasManualOverride(audioPath, context)) {
            memoryCache[audioPath]?.takeIf { it.lines.isNotEmpty() && it.source != LyricsSource.NONE }?.let {
                Log.d(TAG, "使用手动选择的歌词（内存）：$audioPath")
                return@withContext it
            }
            readDiskCache(audioPath, context)?.takeIf { it.lines.isNotEmpty() }?.let { manual ->
                memoryCache[audioPath] = manual
                Log.d(TAG, "使用手动选择的歌词（磁盘）：$audioPath")
                return@withContext manual
            }
        }

        if (!forceOnline) {
            val local = LrcParser.parse(audioPath)
            if (local.isNotEmpty()) {
                Log.d(TAG, "使用本地 LRC：$audioPath")
                return@withContext LyricsResult(local, LyricsSource.LOCAL)
            }
            val embedded = readEmbeddedLyrics(audioPath)
            if (embedded.isNotEmpty()) {
                Log.d(TAG, "使用音频内嵌标签歌词：$audioPath")
                return@withContext LyricsResult(embedded, LyricsSource.LOCAL)
            }
        }

        if (!forceOnline) {
            val disk = readDiskCache(audioPath, context)
            if (disk != null) {
                var res: LyricsResult = disk
                // 旧缓存里的逐行歌词：每首歌只试一次，看看网易云有没有逐字版本（试过的会记下时间）
                val wordOn = context.getSharedPreferences("MusicSyncPrefs", Context.MODE_PRIVATE).getBoolean("word_lyrics_enabled", true)
                val isGlobal = NeteaseMetadataRepository.isGlobalRegion(context)
                val meta = SongMetaStore.peek(context, audioPath)
                if (wordOn && !isGlobal && disk.lines.none { it.words != null } && disk.source != LyricsSource.NETEASE && (meta == null || meta.lyricsCheckedAt == 0L)) {
                    val kw = buildKeyword(title, artist, context)
                    val unknown = context.getString(R.string.unknown_artist)
                    val hasArt = artist.isNotBlank() && artist.trim() != unknown
                    val kws = if (hasArt) listOf(kw, title.trim()).distinct() else listOf(kw)
                    val (up, st) = tryNeteaseWordLevel(audioPath, kws, LyricsQuery(title.trim(), artist.trim(), (durationMs / 1000L).toInt()), durationMs, context)
                    res = up ?: disk.copy(wordInfo = st)
                    if (up != null) writeDiskCache(audioPath, up, context)
                    try {
                        SongMetaStore.updateByPath(context, audioPath) {
                            it.lyricsCheckedAt = System.currentTimeMillis(); it.lyricsSource = res.source.name
                            it.lyricsWord = res.lines.any { l -> l.words != null }; it.lyricsState = LYRICS_HAS
                        }
                    } catch (_: Exception) {}
                }
                memoryCache[audioPath] = res
                Log.d(TAG, "使用磁盘歌词缓存：$audioPath")
                return@withContext res
            }
        }

        if (!forceOnline) {
            memoryCache[audioPath]?.let {
                if (it.source != LyricsSource.NONE) return@withContext it
            }
        }

        // 12 小时内查过确实没有：直接返回，不再每次打开都去 4 个平台重新搜（手动搜索 / 强制刷新不受影响）
        if (!forceOnline && isNegativeCached(audioPath, context)) {
            Log.d(TAG, "歌词负缓存命中：$audioPath")
            return@withContext LyricsResult(emptyList(), LyricsSource.NONE)
        }

        val keyword = buildKeyword(title, artist, context)
        val unknownLabel = context.getString(R.string.unknown_artist)
        val hasArtist = artist.isNotBlank() && artist.trim() != unknownLabel
        val query = LyricsQuery(title.trim(), artist.trim(), (durationMs / 1000L).toInt())
        Log.d(TAG, "联网搜索歌词：\"$keyword\"（audioPath=$audioPath，时长=${query.durationSec}s）")

        val prefs = context.getSharedPreferences("MusicSyncPrefs", Context.MODE_PRIVATE)
        val sourcePref = prefs.getString("online_lyrics_source", "auto") ?: "auto"
        val isGlobal = NeteaseMetadataRepository.isGlobalRegion(context)

        val searchOrder = when (sourcePref) {
            "163" -> listOf(LyricsSource.NETEASE, LyricsSource.QQ, LyricsSource.KUGOU, LyricsSource.LRCLIB)
            "qq" -> listOf(LyricsSource.QQ, LyricsSource.NETEASE, LyricsSource.KUGOU, LyricsSource.LRCLIB)
            "kugou" -> listOf(LyricsSource.KUGOU, LyricsSource.NETEASE, LyricsSource.QQ, LyricsSource.LRCLIB)
            "lrclib" -> listOf(LyricsSource.LRCLIB, LyricsSource.NETEASE, LyricsSource.QQ, LyricsSource.KUGOU)
            else -> if (isGlobal) {
                listOf(LyricsSource.LRCLIB, LyricsSource.NETEASE, LyricsSource.QQ, LyricsSource.KUGOU)
            } else {
                listOf(LyricsSource.NETEASE, LyricsSource.QQ, LyricsSource.KUGOU, LyricsSource.LRCLIB)
            }
        }

        // 先用"歌手 标题"搜；没有合格结果再退回"只搜标题"（歌手名写法不一致时很常见）
        val keywords = if (hasArtist) listOf(keyword, title.trim()).distinct() else listOf(keyword)

        var result: LyricsResult? = null
        outer@ for (src in searchOrder) {
            for (kw in keywords) {
                result = when (src) {
                    LyricsSource.NETEASE -> fetchNeteaseLyrics(audioPath, kw, query, durationMs, context)
                    LyricsSource.QQ -> fetchQQLyrics(kw, query, durationMs, context)
                    LyricsSource.KUGOU -> fetchKugouLyrics(kw, query, durationMs, context)
                    LyricsSource.LRCLIB -> fetchLrcLibLyrics(kw, query, durationMs, context)
                    else -> null
                }
                if (result != null && result.lines.isNotEmpty()) break@outer
            }
        }

        var finalResult = result ?: LyricsResult(emptyList(), LyricsSource.NONE)

        // 逐字歌词：中文模式下无论哪个平台返回逐行歌词，都会再试网易云补逐字；国际模式下命中 LRCLIB 则直接返回，避免无谓跨区请求。
        if (finalResult.lines.isNotEmpty()) {
            val wordLevel = prefs.getBoolean("word_lyrics_enabled", true)
            finalResult = when {
                !wordLevel -> finalResult.copy(wordInfo = "OFF")
                finalResult.lines.any { it.words != null } -> finalResult.copy(wordInfo = "HIT")
                finalResult.source == LyricsSource.NETEASE -> finalResult.copy(wordInfo = "NO_YRC")
                isGlobal && finalResult.source == LyricsSource.LRCLIB -> finalResult.copy(wordInfo = "GLOBAL_LRC")
                else -> {
                    val (upgraded, status) = tryNeteaseWordLevel(audioPath, keywords, query, durationMs, context)
                    upgraded ?: finalResult.copy(wordInfo = status)
                }
            }
            Log.d(TAG, "歌词来源=${finalResult.source} 逐字状态=${finalResult.wordInfo}")
        }

        memoryCache[audioPath] = finalResult
        writeDiskCache(audioPath, finalResult, context)
        if (finalResult.lines.isEmpty()) markNegative(audioPath, context)
        // 把歌词状态记进元数据，列表 / 统计以后可以直接用
        try {
            SongMetaStore.updateByPath(context, audioPath) {
                it.lyricsCheckedAt = System.currentTimeMillis()
                it.lyricsSource = finalResult.source.name
                it.lyricsWord = finalResult.lines.any { l -> l.words != null }
                it.lyricsState = when {
                    finalResult.lines.isEmpty() -> LYRICS_NONE
                    LyricsMatcher.isInstrumentalPlaceholder(finalResult.lines) -> LYRICS_INSTRUMENTAL
                    else -> LYRICS_HAS
                }
            }
        } catch (_: Exception) {}

        finalResult
    }

    fun clearCache(audioPath: String, context: Context) {
        memoryCache.remove(audioPath)
        try {
            diskCacheFile(audioPath, context).delete()
            noneMarker(audioPath, context).delete()
            manualMarker(audioPath, context).delete()
            Log.d(TAG, "已清除歌词缓存：$audioPath")
        } catch (e: Exception) {
            Log.w(TAG, "清除磁盘歌词缓存失败：${e.message}")
        }
    }

    fun updateCacheMemoryAndDisk(
        audioPath: String,
        result: LyricsResult,
        context: Context,
        markManual: Boolean = false
    ) {
        memoryCache[audioPath] = result
        writeDiskCache(audioPath, result, context)
        if (markManual && result.source != LyricsSource.NONE && result.rawLrc.isNotBlank()) {
            try { manualMarker(audioPath, context).writeText("1") } catch (_: Exception) {}
        }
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
        onMatchSuccess: ((LyricCandidate) -> Unit)? = null,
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
                        onMatchSuccess?.invoke(cand)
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
            onMatchSuccess?.invoke(cand)
            return LyricsResult(lines, source, raw)
        }
        return null
    }

    private fun fetchNeteaseLyrics(audioPath: String, keyword: String, q: LyricsQuery, durationMs: Long, context: Context): LyricsResult? {
        return try {
            val ranked = LyricsMatcher.rank(q, NeteaseLyricsFetcher.searchCandidates(context, keyword, 0), context.getString(R.string.unknown_artist))
            tryRanked(
                "网易云", LyricsSource.NETEASE, ranked, durationMs, context,
                fetchEnhanced = { NeteaseLyricsFetcher.fetchEnhancedLyric(context, it.id) },
                onMatchSuccess = { cand ->
                    cand.id.toLongOrNull()?.let { id ->
                        NeteaseMetadataRepository.saveMatchedIds(context, audioPath, id, cand.artistId)
                    }
                }
            ) { NeteaseLyricsFetcher.fetchLyric(context, it.id) }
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
        audioPath: String, keywords: List<String>, q: LyricsQuery, durationMs: Long, context: Context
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
                    cand.id.toLongOrNull()?.let { id ->
                        NeteaseMetadataRepository.saveMatchedIds(context, audioPath, id, cand.artistId)
                    }
                    return LyricsResult(lines, LyricsSource.NETEASE, enhanced, "HIT") to "HIT"
                }
            }
        }
        return null to (if (!sawCandidate) (if (error) "ERROR" else "NO_CANDIDATE") else "NO_YRC")
    }

    // ── 工具 ──────────────────────────────────────────────────────────────────

    private fun buildKeyword(title: String, artist: String, context: Context): String {
        val t = title.trim()
        val a = artist.trim()
        return if (a.isEmpty() || a == context.getString(R.string.unknown_artist)) t else "$a $t"
    }
}