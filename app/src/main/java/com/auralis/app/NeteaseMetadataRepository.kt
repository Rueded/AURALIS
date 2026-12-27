package com.auralis.app

import android.content.Context
import android.graphics.BitmapFactory
import android.util.Log
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

enum class MetadataRegionMode(val prefValue: String) {
    /** Automatically selects CN for Chinese UI locales and GLOBAL for all other languages. */
    AUTO("auto"),
    /** Global zero-key stack: Deezer · iTunes · MusicBrainz · Wikipedia · LRCLIB primary. */
    GLOBAL("global"),
    /** Chinese ecosystem primary: NetEase · QQ · KuGou with Deezer/LRCLIB fallback. */
    CN("cn");

    companion object {
        fun fromPref(value: String?): MetadataRegionMode =
            entries.firstOrNull { it.prefValue.equals(value, ignoreCase = true) } ?: AUTO
    }
}

enum class WikiCategoryGroup {
    GENRE,
    MOOD,
    LANGUAGE,
    BPM
}

data class WikiCategoryBucket(
    val group: WikiCategoryGroup,
    val tag: String,
    val songs: List<Song>
)

const val WIKI_BPM_CHILL = "__bpm_chill__"
const val WIKI_BPM_GROOVE = "__bpm_groove__"
const val WIKI_BPM_ENERGETIC = "__bpm_energetic__"

fun bpmToWikiBucketTag(bpm: Int): String = when {
    bpm < 95 -> WIKI_BPM_CHILL
    bpm <= 125 -> WIKI_BPM_GROOVE
    else -> WIKI_BPM_ENERGETIC
}

/** Online-only chorus segment from NetEase `/song/chorus` (no offline guessing). */
data class ChorusRange(
    val startMs: Long,
    val endMs: Long
)

data class NeteaseComment(
    val id: String,
    val userName: String,
    val content: String,
    val likedCount: Int,
    val timeStr: String
)

data class NeteaseSimilarSong(
    val songId: Long,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val externalUrl: String = ""
)

data class NeteaseTrackMeta(
    val songId: Long = 0L,
    val artistId: Long = 0L,
    val matchedAt: Long = 0L,
    val chorus: ChorusRange? = null,
    val chorusFetched: Boolean = false,
    val bpm: Int? = null,
    val genres: List<String> = emptyList(),
    val moods: List<String> = emptyList(),
    val languages: List<String> = emptyList(),
    val era: String = "",
    val instruments: List<String> = emptyList(),
    val wikiFetched: Boolean = false,
    val albumName: String = "",
    val publishTimeMs: Long = 0L,
    val hdCoverUrl: String = "",
    val detailFetched: Boolean = false,
    val hotComments: List<NeteaseComment> = emptyList(),
    val commentsFetched: Boolean = false,
    val similarSongs: List<NeteaseSimilarSong> = emptyList(),
    val similarFetched: Boolean = false,
    val notFoundAt: Long = 0L
) {
    val hasWikiInfo: Boolean
        get() = bpm != null || genres.isNotEmpty() || moods.isNotEmpty() ||
            languages.isNotEmpty() || era.isNotBlank() || instruments.isNotEmpty() ||
            publishTimeMs > 0L

    fun toJson(): JSONObject = JSONObject().apply {
        put("songId", songId)
        put("artistId", artistId)
        put("matchedAt", matchedAt)
        put("chorusFetched", chorusFetched)
        chorus?.let {
            put("chorus", JSONObject().apply {
                put("startMs", it.startMs)
                put("endMs", it.endMs)
            })
        }
        if (bpm != null && bpm > 0) put("bpm", bpm)
        put("genres", JSONArray(genres))
        put("moods", JSONArray(moods))
        put("languages", JSONArray(languages))
        put("era", era)
        put("instruments", JSONArray(instruments))
        put("wikiFetched", wikiFetched)
        put("albumName", albumName)
        put("publishTimeMs", publishTimeMs)
        put("hdCoverUrl", hdCoverUrl)
        put("detailFetched", detailFetched)
        put("commentsFetched", commentsFetched)
        put("hotComments", JSONArray().also { arr ->
            hotComments.forEach { c ->
                arr.put(JSONObject().apply {
                    put("id", c.id)
                    put("userName", c.userName)
                    put("content", c.content)
                    put("likedCount", c.likedCount)
                    put("timeStr", c.timeStr)
                })
            }
        })
        put("similarFetched", similarFetched)
        put("similarSongs", JSONArray().also { arr ->
            similarSongs.forEach { s ->
                arr.put(JSONObject().apply {
                    put("songId", s.songId)
                    put("title", s.title)
                    put("artist", s.artist)
                    put("album", s.album)
                    put("durationMs", s.durationMs)
                    if (s.externalUrl.isNotBlank()) put("externalUrl", s.externalUrl)
                })
            }
        })
        put("notFoundAt", notFoundAt)
    }

    companion object {
        private fun JSONArray?.toStringList(): List<String> {
            if (this == null) return emptyList()
            val out = ArrayList<String>(length())
            for (i in 0 until length()) {
                val s = optString(i).trim()
                if (s.isNotEmpty()) out.add(s)
            }
            return out
        }

        fun fromJson(o: JSONObject): NeteaseTrackMeta {
            val chorusObj = o.optJSONObject("chorus")
            val chorus = if (chorusObj != null) {
                val s = chorusObj.optLong("startMs", 0L)
                val e = chorusObj.optLong("endMs", 0L)
                if (s > 0L && e > s) ChorusRange(s, e) else null
            } else null

            val comments = mutableListOf<NeteaseComment>()
            o.optJSONArray("hotComments")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val c = arr.optJSONObject(i) ?: continue
                    val content = c.optString("content").trim()
                    if (content.isNotEmpty()) {
                        comments.add(
                            NeteaseComment(
                                id = c.optString("id"),
                                userName = c.optString("userName"),
                                content = content,
                                likedCount = c.optInt("likedCount", 0),
                                timeStr = c.optString("timeStr")
                            )
                        )
                    }
                }
            }

            val similar = mutableListOf<NeteaseSimilarSong>()
            o.optJSONArray("similarSongs")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val s = arr.optJSONObject(i) ?: continue
                    val id = s.optLong("songId", 0L)
                    val title = s.optString("title").trim()
                    if (id > 0L && title.isNotEmpty()) {
                        similar.add(
                            NeteaseSimilarSong(
                                songId = id,
                                title = title,
                                artist = s.optString("artist"),
                                album = s.optString("album"),
                                durationMs = s.optLong("durationMs", 0L),
                                externalUrl = s.optString("externalUrl")
                            )
                        )
                    }
                }
            }

            val bpmRaw = o.optInt("bpm", 0)
            return NeteaseTrackMeta(
                songId = o.optLong("songId", 0L),
                artistId = o.optLong("artistId", 0L),
                matchedAt = o.optLong("matchedAt", 0L),
                chorus = chorus,
                chorusFetched = o.optBoolean("chorusFetched", false),
                bpm = bpmRaw.takeIf { it > 0 },
                genres = o.optJSONArray("genres").toStringList(),
                moods = o.optJSONArray("moods").toStringList(),
                languages = o.optJSONArray("languages").toStringList(),
                era = o.optString("era"),
                instruments = o.optJSONArray("instruments").toStringList(),
                wikiFetched = o.optBoolean("wikiFetched", false),
                albumName = o.optString("albumName"),
                publishTimeMs = o.optLong("publishTimeMs", 0L),
                hdCoverUrl = o.optString("hdCoverUrl"),
                detailFetched = o.optBoolean("detailFetched", false),
                hotComments = comments,
                commentsFetched = o.optBoolean("commentsFetched", false),
                similarSongs = similar,
                similarFetched = o.optBoolean("similarFetched", false),
                notFoundAt = o.optLong("notFoundAt", 0L)
            )
        }
    }
}

data class NeteaseArtistMeta(
    val artistName: String,
    val artistId: Long = 0L,
    val avatarUrl: String = "",
    val localAvatarPath: String = "",
    val briefDesc: String = "",
    val alias: List<String> = emptyList(),
    val fetchedAt: Long = 0L,
    val notFoundAt: Long = 0L
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("artistName", artistName)
        put("artistId", artistId)
        put("avatarUrl", avatarUrl)
        put("localAvatarPath", localAvatarPath)
        put("briefDesc", briefDesc)
        put("alias", JSONArray(alias))
        put("fetchedAt", fetchedAt)
        put("notFoundAt", notFoundAt)
    }

    companion object {
        fun fromJson(o: JSONObject): NeteaseArtistMeta {
            val aliases = mutableListOf<String>()
            o.optJSONArray("alias")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val s = arr.optString(i).trim()
                    if (s.isNotEmpty()) aliases.add(s)
                }
            }
            return NeteaseArtistMeta(
                artistName = o.optString("artistName"),
                artistId = o.optLong("artistId", 0L),
                avatarUrl = o.optString("avatarUrl"),
                localAvatarPath = o.optString("localAvatarPath"),
                briefDesc = o.optString("briefDesc"),
                alias = aliases,
                fetchedAt = o.optLong("fetchedAt", 0L),
                notFoundAt = o.optLong("notFoundAt", 0L)
            )
        }
    }
}

/**
 * Unified NetEase WeAPI Music Intelligence Repository.
 *
 * All metadata is stored persistently under `filesDir` (NOT `cacheDir`) so OS cache cleanups
 * never evict already-fetched data: load once, use forever offline (manual refresh available).
 * Zero Gson usage — pure `org.json` for full R8 release safety.
 */
object NeteaseMetadataRepository {
    private const val TAG = "NeteaseMetaRepo"
    const val PREF_METADATA_REGION_MODE = "metadata_region_mode"
    private const val MB_USER_AGENT = "AuralisMusicPlayer/16.0 (https://github.com/Renshyan/Auralis)"
    private const val TRACK_DIR = "netease_meta_v4"
    private const val ARTIST_DIR = "artist_meta_v2"
    private const val AVATAR_DIR = "artist_avatars_v1"
    private const val NEGATIVE_TTL_MS = 7L * 24 * 3600 * 1000L
    private const val PLACEHOLDER_AVATAR_ID = "5639395138885805"

    private val trackMemCache = ConcurrentHashMap<String, NeteaseTrackMeta>()
    private val artistMemCache = ConcurrentHashMap<String, NeteaseArtistMeta>()
    private val avatarBitmapCache = LruCache<String, ImageBitmap>(120)
    private val artistFetchMutexes = ConcurrentHashMap<String, Mutex>()
    private val _artistAvatarTick = MutableStateFlow(0)
    val artistAvatarTick: StateFlow<Int> = _artistAvatarTick.asStateFlow()
    private val _metaCatalogTick = MutableStateFlow(0)
    val metaCatalogTick: StateFlow<Int> = _metaCatalogTick.asStateFlow()

    private val imgClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    // ── Storage directories ──────────────────────────────────────────────────

    private fun trackDir(context: Context): File =
        File(context.applicationContext.filesDir, TRACK_DIR).also { it.mkdirs() }

    private fun artistDir(context: Context): File =
        File(context.applicationContext.filesDir, ARTIST_DIR).also { it.mkdirs() }

    private fun avatarDir(context: Context): File =
        File(context.applicationContext.filesDir, AVATAR_DIR).also { it.mkdirs() }

    private fun trackFile(context: Context, audioPath: String): File =
        File(trackDir(context), "${CoverArtCache.pathToKey(audioPath)}.json")

    internal fun normalizeArtistKey(artistName: String): String {
        val primary = ArtistSplitter.split(artistName).firstOrNull()?.trim() ?: artistName.trim()
        return primary.lowercase(Locale.ROOT)
            .replace(Regex("[\\s\\-_()（）【】「」『』\\[\\]]+"), "")
            .ifEmpty { artistName.trim().lowercase(Locale.ROOT) }
    }

    private fun artistFile(context: Context, artistKey: String): File =
        File(artistDir(context), "${CoverArtCache.pathToKey(artistKey)}.json")

    private fun avatarFile(context: Context, artistKey: String): File =
        File(avatarDir(context), "${CoverArtCache.pathToKey(artistKey)}.jpg")

    private fun isOnlineEnabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences("MusicSyncPrefs", Context.MODE_PRIVATE)
        val lyricsOn = prefs.getBoolean("enable_online_lyrics", true)
        return prefs.getBoolean("enable_online_metadata", lyricsOn)
    }

    fun getMetadataRegionMode(context: Context): MetadataRegionMode {
        val prefs = context.getSharedPreferences("MusicSyncPrefs", Context.MODE_PRIVATE)
        return MetadataRegionMode.fromPref(prefs.getString(PREF_METADATA_REGION_MODE, MetadataRegionMode.AUTO.prefValue))
    }

    internal fun resolveEffectiveRegion(mode: MetadataRegionMode, languageTag: String): MetadataRegionMode = when (mode) {
        MetadataRegionMode.GLOBAL -> MetadataRegionMode.GLOBAL
        MetadataRegionMode.CN -> MetadataRegionMode.CN
        MetadataRegionMode.AUTO -> {
            val lang = languageTag.trim().lowercase(Locale.ROOT)
            if (lang.startsWith("zh")) MetadataRegionMode.CN else MetadataRegionMode.GLOBAL
        }
    }

    fun resolveEffectiveRegion(context: Context): MetadataRegionMode {
        val mode = getMetadataRegionMode(context)
        if (mode != MetadataRegionMode.AUTO) return mode
        val appLocale = runCatching {
            val locales = context.resources.configuration.locales
            if (!locales.isEmpty) locales.get(0)?.language else null
        }.getOrNull()
        val lang = appLocale?.takeIf { it.isNotBlank() } ?: Locale.getDefault().language
        return resolveEffectiveRegion(mode, lang)
    }

    fun isGlobalRegion(context: Context): Boolean =
        resolveEffectiveRegion(context) == MetadataRegionMode.GLOBAL

    // ── Fast local reads (never touch network) ───────────────────────────────

    fun peekCached(context: Context, audioPath: String): NeteaseTrackMeta? {
        if (audioPath.isBlank()) return null
        trackMemCache[audioPath]?.let { return it }
        return runCatching {
            val f = trackFile(context, audioPath)
            if (!f.exists()) return null
            val meta = NeteaseTrackMeta.fromJson(JSONObject(f.readText()))
            trackMemCache[audioPath] = meta
            meta
        }.getOrNull()
    }

    private fun writeTrackCache(context: Context, audioPath: String, meta: NeteaseTrackMeta) {
        trackMemCache[audioPath] = meta
        runCatching {
            val target = trackFile(context, audioPath)
            val tmp = File(target.parentFile, "${target.name}.tmp")
            tmp.writeText(meta.toJson().toString())
            if (!tmp.renameTo(target)) {
                target.writeText(meta.toJson().toString())
                tmp.delete()
            }
        }.onFailure {
            Log.w(TAG, "writeTrackCache failed: ${it.message}")
        }
        _metaCatalogTick.value = _metaCatalogTick.value + 1
    }

    /** Called by OnlineLyricsRepository when NetEase lyrics match succeeds, avoiding re-searching. */
    fun saveMatchedIds(context: Context, audioPath: String, songId: Long, artistId: Long = 0L) {
        if (audioPath.isBlank() || songId <= 0L) return
        val existing = peekCached(context, audioPath)
        if (existing != null && existing.songId == songId && (artistId <= 0L || existing.artistId == artistId)) {
            return
        }
        val updated = (existing ?: NeteaseTrackMeta()).copy(
            songId = songId,
            artistId = if (artistId > 0L) artistId else (existing?.artistId ?: 0L),
            matchedAt = System.currentTimeMillis(),
            notFoundAt = 0L
        )
        writeTrackCache(context, audioPath, updated)
    }

    fun peekCachedArtist(context: Context, artistName: String): NeteaseArtistMeta? {
        if (artistName.isBlank()) return null
        val key = normalizeArtistKey(artistName)
        artistMemCache[key]?.let { return it }
        return runCatching {
            val f = artistFile(context, key)
            if (!f.exists()) return null
            val meta = NeteaseArtistMeta.fromJson(JSONObject(f.readText()))
            artistMemCache[key] = meta
            meta
        }.getOrNull()
    }

    fun peekCachedArtistAvatar(context: Context, artistName: String): File? {
        if (artistName.isBlank()) return null
        val key = normalizeArtistKey(artistName)
        val f = avatarFile(context, key)
        return if (f.exists() && f.length() > 128L) f else null
    }

    fun peekMemoryArtistAvatar(artistName: String): ImageBitmap? {
        if (artistName.isBlank()) return null
        val key = normalizeArtistKey(artistName)
        return avatarBitmapCache.get(key)
    }

    fun decodeAndCacheArtistAvatar(artistName: String, filePath: String, maxPx: Int = 256): ImageBitmap? {
        if (artistName.isBlank() || filePath.isBlank()) return null
        val key = normalizeArtistKey(artistName)
        avatarBitmapCache.get(key)?.let { return it }
        val file = File(filePath)
        if (!file.exists() || file.length() <= 128L) return null
        val decoded = runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(filePath, bounds)
            val srcMax = maxOf(bounds.outWidth, bounds.outHeight)
            var sampleSize = 1
            while (srcMax > maxPx && (srcMax / (sampleSize * 2)) >= maxPx) {
                sampleSize *= 2
            }
            if (srcMax > maxPx && sampleSize == 1) sampleSize = 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            BitmapFactory.decodeFile(filePath, opts)?.asImageBitmap()
        }.getOrNull() ?: return null
        avatarBitmapCache.put(key, decoded)
        return decoded
    }

    private fun writeArtistCache(context: Context, key: String, meta: NeteaseArtistMeta) {
        artistMemCache[key] = meta
        runCatching {
            val target = artistFile(context, key)
            val tmp = File(target.parentFile, "${target.name}.tmp")
            tmp.writeText(meta.toJson().toString())
            if (!tmp.renameTo(target)) {
                target.writeText(meta.toJson().toString())
                tmp.delete()
            }
        }.onFailure {
            Log.w(TAG, "writeArtistCache failed: ${it.message}")
        }
    }

    // ── Cache inspection & cleanup ───────────────────────────────────────────

    fun getCacheSizeBytes(context: Context): Long {
        fun dirSize(d: File): Long = if (!d.exists()) 0L else {
            d.listFiles()?.sumOf { if (it.isFile) it.length() else 0L } ?: 0L
        }
        return dirSize(trackDir(context)) + dirSize(artistDir(context)) + dirSize(avatarDir(context))
    }

    fun clearAllCache(context: Context) {
        trackMemCache.clear()
        artistMemCache.clear()
        runCatching { trackDir(context).deleteRecursively() }
        runCatching { artistDir(context).deleteRecursively() }
        runCatching { avatarDir(context).deleteRecursively() }
    }

    // ── Pure API Response Parsers (internal for fast JVM unit tests) ─────────

    internal fun parseChorusResponse(body: String): ChorusRange? = runCatching {
        val json = JSONObject(body)
        val arr = json.optJSONArray("chorus") ?: json.optJSONArray("data") ?: return null
        if (arr.length() == 0) return null
        var best: ChorusRange? = null
        var bestLen = 0L
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val s = item.optLong("startTime", 0L)
            val e = item.optLong("endTime", 0L)
            if (s > 0L && e > s && (e - s) > bestLen) {
                bestLen = e - s
                best = ChorusRange(s, e)
            }
        }
        best
    }.getOrNull()

    internal data class WikiParsed(
        val bpm: Int? = null,
        val genres: List<String> = emptyList(),
        val moods: List<String> = emptyList(),
        val languages: List<String> = emptyList(),
        val era: String = "",
        val instruments: List<String> = emptyList()
    )

    internal fun parseWikiSummaryResponse(body: String): WikiParsed? = runCatching {
        val json = JSONObject(body)
        val data = json.optJSONObject("data") ?: return null
        var bpm: Int? = null
        val genres = linkedSetOf<String>()
        val moods = linkedSetOf<String>()
        val languages = linkedSetOf<String>()
        val instruments = linkedSetOf<String>()
        var era = ""

        data.optJSONObject("basicInfo")?.let { bi ->
            val biBpm = bi.optInt("bpm", 0)
            if (biBpm in 35..260) bpm = biBpm
            bi.optJSONArray("genres")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val g = arr.optJSONObject(i)?.optString("name")?.trim()
                        ?: arr.optString(i).trim()
                    if (g.isNotEmpty()) genres.add(g)
                }
            }
        }

        fun collectCreative(creative: JSONObject) {
            val type = creative.optString("creativeType").lowercase(Locale.ROOT)
            val uiEl = creative.optJSONObject("uiElement")
            val uiTitle = uiEl?.optJSONObject("mainTitle")?.optString("title").orEmpty()
            val titleLower = uiTitle.lowercase(Locale.ROOT)
            val textLabels = mutableListOf<String>()

            uiEl?.optJSONObject("subTitle")?.optString("title")?.trim()
                ?.takeIf { it.isNotEmpty() }?.let { textLabels.add(it) }
            uiEl?.optJSONArray("descriptions")?.let { descArr ->
                for (k in 0 until descArr.length()) {
                    val d = descArr.optJSONObject(k)?.optString("title")?.trim()
                        ?: descArr.optString(k).trim()
                    if (d.isNotEmpty()) textLabels.add(d)
                }
            }
            uiEl?.optJSONArray("textLinks")?.let { links ->
                for (k in 0 until links.length()) {
                    val t = links.optJSONObject(k)?.optString("text")?.trim().orEmpty()
                    if (t.isNotEmpty()) textLabels.add(t)
                }
            }
            creative.optJSONArray("resources")?.let { resArr ->
                for (k in 0 until resArr.length()) {
                    val res = resArr.optJSONObject(k) ?: continue
                    val rUi = res.optJSONObject("uiElement")
                    rUi?.optJSONObject("mainTitle")?.optString("title")?.trim()
                        ?.takeIf { it.isNotEmpty() }?.let { textLabels.add(it) }
                    rUi?.optJSONObject("subTitle")?.optString("title")?.trim()
                        ?.takeIf { it.isNotEmpty() }?.let { textLabels.add(it) }
                    rUi?.optJSONArray("labelTexts")?.let { lt ->
                        for (m in 0 until lt.length()) {
                            val s = lt.optString(m).trim()
                            if (s.isNotEmpty()) textLabels.add(s)
                        }
                    }
                    rUi?.optJSONArray("textLinks")?.let { tl ->
                        for (m in 0 until tl.length()) {
                            val s = tl.optJSONObject(m)?.optString("text")?.trim().orEmpty()
                            if (s.isNotEmpty()) textLabels.add(s)
                        }
                    }
                    val resExt = res.optJSONObject("resourceExt") ?: res.optJSONObject("resourceExtInfo")
                    resExt?.optString("bpm")?.toIntOrNull()?.let {
                        if (it in 35..260 && bpm == null) bpm = it
                    }
                }
            }

            val distinctLabels = textLabels
                .map { it.trim() }
                .filter { it.isNotEmpty() && it != uiTitle }
                .distinct()
            when {
                type.contains("bpm") || titleLower.contains("bpm") || titleLower.contains("节拍") || titleLower.contains("速度") -> {
                    val num = Regex("\\d{2,3}").find(distinctLabels.joinToString(" "))?.value?.toIntOrNull()
                    if (num != null && num in 35..260) bpm = num
                }
                type.contains("genre") || type.contains("style") || titleLower.contains("曲风") || titleLower.contains("流派") -> {
                    genres.addAll(distinctLabels)
                }
                type.contains("mood") || type.contains("emotion") || titleLower.contains("情绪") || titleLower.contains("氛围") || titleLower.contains("场景") -> {
                    moods.addAll(distinctLabels)
                }
                type.contains("language") || titleLower.contains("语种") -> {
                    languages.addAll(distinctLabels)
                }
                type.contains("instrument") || titleLower.contains("乐器") -> {
                    instruments.addAll(distinctLabels)
                }
                type.contains("era") || type.contains("year") || titleLower.contains("年代") || titleLower.contains("发行") -> {
                    if (era.isBlank()) era = distinctLabels.firstOrNull().orEmpty()
                }
                type.contains("songtag") || type.contains("songbiztag") -> {
                    when {
                        titleLower.contains("语种") -> languages.addAll(distinctLabels)
                        titleLower.contains("情绪") || titleLower.contains("氛围") || titleLower.contains("场景") -> moods.addAll(distinctLabels)
                        titleLower.contains("乐器") -> instruments.addAll(distinctLabels)
                        titleLower.contains("bpm") || titleLower.contains("节拍") -> {
                            val num = Regex("\\d{2,3}").find(distinctLabels.joinToString(" "))?.value?.toIntOrNull()
                            if (num != null && num in 35..260) bpm = num
                        }
                        else -> genres.addAll(distinctLabels)
                    }
                }
            }
        }

        val blocks = data.optJSONArray("blocks")
        if (blocks != null) {
            for (i in 0 until blocks.length()) {
                val block = blocks.optJSONObject(i) ?: continue
                val creatives = block.optJSONArray("creatives")
                if (creatives != null) {
                    for (j in 0 until creatives.length()) {
                        val creative = creatives.optJSONObject(j) ?: continue
                        collectCreative(creative)
                    }
                }
                // Some `/api/song/play/about/block/page` variants place creative fields directly on the block
                if (block.has("creativeType")) {
                    collectCreative(block)
                }
            }
        }
        data.optJSONArray("creatives")?.let { topCreatives ->
            for (j in 0 until topCreatives.length()) {
                topCreatives.optJSONObject(j)?.let(::collectCreative)
            }
        }
        WikiParsed(
            bpm = bpm,
            genres = genres.take(4),
            moods = moods.take(4),
            languages = languages.take(2),
            era = era,
            instruments = instruments.take(4)
        )
    }.getOrNull()

    internal fun parseCommentsPageResponse(body: String, includeHot: Boolean): Pair<List<NeteaseComment>, Boolean> = runCatching {
        val json = JSONObject(body)
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT)
        val out = LinkedHashMap<String, NeteaseComment>()
        fun readArray(arr: JSONArray?) {
            if (arr == null) return
            for (i in 0 until arr.length()) {
                val c = arr.optJSONObject(i) ?: continue
                val content = c.optString("content").trim()
                if (content.isEmpty()) continue
                val id = c.optString("commentId", "${out.size}_${content.hashCode()}")
                val ts = c.optLong("time", 0L)
                val timeStr = c.optString("timeStr").ifBlank {
                    if (ts > 0L) fmt.format(Date(ts)) else ""
                }
                val user = c.optJSONObject("user")?.optString("nickname").orEmpty()
                out[id] = NeteaseComment(
                    id = id,
                    userName = user.ifBlank { "网易云用户" },
                    content = content,
                    likedCount = c.optInt("likedCount", 0),
                    timeStr = timeStr
                )
            }
        }
        if (includeHot) readArray(json.optJSONArray("hotComments"))
        readArray(json.optJSONArray("comments"))
        readArray(json.optJSONObject("data")?.optJSONArray("comments"))
        val hasMore = json.optBoolean("more", out.size >= 15)
        out.values.toList() to hasMore
    }.getOrElse { emptyList<NeteaseComment>() to false }

    internal data class SongDetailParsed(
        val albumName: String = "",
        val publishTimeMs: Long = 0L,
        val hdCoverUrl: String = "",
        val artistId: Long = 0L
    )

    internal fun parseSongDetailResponse(body: String): SongDetailParsed? = runCatching {
        val json = JSONObject(body)
        val songs = json.optJSONArray("songs") ?: return null
        if (songs.length() == 0) return null
        val s = songs.optJSONObject(0) ?: return null
        val al = s.optJSONObject("al") ?: s.optJSONObject("album")
        var pic = al?.optString("picUrl").orEmpty()
        if (pic.startsWith("http://")) pic = "https://" + pic.removePrefix("http://")
        if (pic.isNotEmpty()) {
            pic = if (pic.contains("?")) "$pic&param=800y800" else "$pic?param=800y800"
        }
        val arArr = s.optJSONArray("ar") ?: s.optJSONArray("artists")
        val firstArtistId = arArr?.optJSONObject(0)?.optLong("id", 0L) ?: 0L
        SongDetailParsed(
            albumName = al?.optString("name").orEmpty(),
            publishTimeMs = s.optLong("publishTime", 0L).coerceAtLeast(0L),
            hdCoverUrl = pic,
            artistId = firstArtistId
        )
    }.getOrNull()

    internal fun parseHotCommentsResponse(body: String): List<NeteaseComment> = runCatching {
        val json = JSONObject(body)
        val arr = json.optJSONArray("hotComments")
            ?.takeIf { it.length() > 0 }
            ?: json.optJSONObject("data")?.optJSONArray("comments")
            ?: json.optJSONArray("comments")
            ?: return emptyList()
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT)
        val out = mutableListOf<NeteaseComment>()
        for (i in 0 until arr.length().coerceAtMost(20)) {
            val c = arr.optJSONObject(i) ?: continue
            val content = c.optString("content").trim()
            if (content.isEmpty()) continue
            val ts = c.optLong("time", 0L)
            val timeStr = c.optString("timeStr").ifBlank {
                if (ts > 0L) fmt.format(Date(ts)) else ""
            }
            val user = c.optJSONObject("user")?.optString("nickname").orEmpty()
            out.add(
                NeteaseComment(
                    id = c.optString("commentId", i.toString()),
                    userName = user.ifBlank { "网易云用户" },
                    content = content,
                    likedCount = c.optInt("likedCount", 0),
                    timeStr = timeStr
                )
            )
        }
        out
    }.getOrElse { emptyList() }

    internal fun parseSimilarSongsResponse(body: String): List<NeteaseSimilarSong> = runCatching {
        val json = JSONObject(body)
        val arr = json.optJSONArray("songs") ?: return emptyList()
        val out = mutableListOf<NeteaseSimilarSong>()
        for (i in 0 until arr.length().coerceAtMost(15)) {
            val s = arr.optJSONObject(i) ?: continue
            val id = s.optLong("id", 0L)
            val title = s.optString("name").trim()
            if (id <= 0L || title.isEmpty()) continue
            val arArr = s.optJSONArray("artists") ?: s.optJSONArray("ar")
            val artist = buildString {
                if (arArr != null) {
                    for (j in 0 until arArr.length().coerceAtMost(3)) {
                        val n = arArr.optJSONObject(j)?.optString("name").orEmpty().trim()
                        if (n.isNotEmpty()) {
                            if (isNotEmpty()) append(" / ")
                            append(n)
                        }
                    }
                }
            }
            val al = s.optJSONObject("album") ?: s.optJSONObject("al")
            val duration = s.optLong("duration", s.optLong("dt", 0L))
            out.add(
                NeteaseSimilarSong(
                    songId = id,
                    title = title,
                    artist = artist,
                    album = al?.optString("name").orEmpty(),
                    durationMs = duration.coerceAtLeast(0L)
                )
            )
        }
        out
    }.getOrElse { emptyList() }

    internal fun parseArtistDetailResponse(body: String): Triple<String, String, List<String>>? = runCatching {
        val json = JSONObject(body)
        val artist = json.optJSONObject("data")?.optJSONObject("artist")
            ?: json.optJSONObject("artist")
            ?: return null
        var avatar = artist.optString("avatar")
            .ifBlank { artist.optString("cover") }
            .ifBlank { artist.optString("img1v1Url") }
            .ifBlank { artist.optString("picUrl") }
        if (avatar.startsWith("http://")) avatar = "https://" + avatar.removePrefix("http://")
        if (avatar.isNotEmpty()) {
            avatar = if (avatar.contains("?")) "$avatar&param=600y600" else "$avatar?param=600y600"
        }
        val brief = artist.optString("briefDesc").trim()
        val aliases = mutableListOf<String>()
        artist.optJSONArray("alias")?.let { arr ->
            for (i in 0 until arr.length()) {
                val a = arr.optString(i).trim()
                if (a.isNotEmpty()) aliases.add(a)
            }
        }
        Triple(avatar, brief, aliases)
    }.getOrNull()

    private val MATCH_NORM_REGEX = Regex("[\\s\\-_()（）【】「」『』\\[\\]·/&,]+")
    private val TITLE_EDITION_REGEX = Regex(
        "\\s*[(\\[（【](?:live|remaster(?:ed)?|acoustic|demo|instrumental|karaoke|ver\\.?|version|edit|mix|remix|feat\\.?[^)\\]）】]*|ft\\.?[^)\\]）】]*|纯音乐|伴奏|现场|重制|特别版|电影版|电视剧版|广播剧版)[)\\]）】]\\s*$",
        RegexOption.IGNORE_CASE
    )
    private val UNKNOWN_ARTIST_KEYS = setOf("", "unknown", "unknownartist", "未知", "未知歌手", "variousartists")

    private fun normMatchKey(s: String): String =
        s.lowercase(Locale.ROOT).replace(MATCH_NORM_REGEX, "")

    private fun stripTitleEditions(title: String): String {
        var cur = title.trim()
        repeat(3) {
            val next = cur.replace(TITLE_EDITION_REGEX, "").trim()
            if (next == cur || next.isEmpty()) return cur
            cur = next
        }
        return cur
    }

    private fun artistTokens(artist: String): Set<String> =
        ArtistSplitter.split(artist)
            .map { normMatchKey(it) }
            .filter { it !in UNKNOWN_ARTIST_KEYS }
            .toSet()

    internal fun artistsOverlap(artistA: String, artistB: String): Boolean {
        val na = normMatchKey(artistA)
        val nb = normMatchKey(artistB)
        if (na in UNKNOWN_ARTIST_KEYS || nb in UNKNOWN_ARTIST_KEYS) {
            return na in UNKNOWN_ARTIST_KEYS && nb in UNKNOWN_ARTIST_KEYS
        }
        if (na == nb) return true
        val tokensA = artistTokens(artistA)
        val tokensB = artistTokens(artistB)
        if (tokensA.isEmpty() || tokensB.isEmpty()) {
            return na.length >= 3 && nb.length >= 3 && (na.contains(nb) || nb.contains(na))
        }
        if (tokensA.any { it in tokensB }) return true
        return tokensA.any { a ->
            a.length >= 3 && tokensB.any { b -> b.length >= 3 && (a.contains(b) || b.contains(a)) }
        }
    }

    internal fun isSameSong(
        sim: NeteaseSimilarSong,
        currentTitle: String,
        currentArtist: String,
        currentSongId: Long = 0L
    ): Boolean {
        if (currentSongId > 0L && sim.songId == currentSongId) return true
        val st = normMatchKey(sim.title)
        val ct = normMatchKey(currentTitle)
        if (st.isEmpty() || ct.isEmpty()) return false
        val stBase = normMatchKey(stripTitleEditions(sim.title))
        val ctBase = normMatchKey(stripTitleEditions(currentTitle))
        val titleMatches = st == ct || (stBase.isNotEmpty() && stBase == ctBase)
        return titleMatches && artistsOverlap(sim.artist, currentArtist)
    }

    /**
     * Removes exact self-matches (same songId, or same title + overlapping artist)
     * and deduplicates repeated editions while keeping different-artist tracks with the same title.
     */
    fun filterSimilarSongs(
        list: List<NeteaseSimilarSong>,
        currentTitle: String,
        currentArtist: String,
        currentSongId: Long = 0L
    ): List<NeteaseSimilarSong> {
        if (list.isEmpty()) return emptyList()
        val seenKeys = HashSet<String>(list.size * 2)
        val out = ArrayList<NeteaseSimilarSong>(list.size)
        for (item in list) {
            if (isSameSong(item, currentTitle, currentArtist, currentSongId)) continue
            val primaryArtist = ArtistSplitter.split(item.artist).firstOrNull()?.let { normMatchKey(it) }
                ?: normMatchKey(item.artist)
            val dedupKey = "${normMatchKey(item.title)}|$primaryArtist"
            if (seenKeys.add(dedupKey)) {
                out.add(item)
            }
        }
        return out
    }

    /** Matches a NetEase similar song against the user's local library with strict artist matching. */
    fun findLocalMatch(
        allSongs: List<Song>,
        sim: NeteaseSimilarSong,
        excludeAudioPath: String = ""
    ): Song? {
        val targetTitle = normMatchKey(sim.title)
        if (targetTitle.isEmpty()) return null
        return allSongs.firstOrNull { song ->
            if (excludeAudioPath.isNotEmpty() && song.data == excludeAudioPath) return@firstOrNull false
            val st = normMatchKey(song.title)
            val titleMatch = st == targetTitle || (st.length >= 3 && targetTitle.length >= 3 && (st.contains(targetTitle) || targetTitle.contains(st)))
            titleMatch && artistsOverlap(sim.artist, song.artist)
        }
    }

    /**
     * High-speed batch matcher: normalizes the local library ONCE and indexes by exact title
     * in a HashMap so matching 20–80 similar tracks finishes in <2ms with strict artist overlap.
     */
    fun batchFindLocalMatches(
        allSongs: List<Song>,
        similar: List<NeteaseSimilarSong>,
        excludeAudioPath: String = ""
    ): Map<Long, Song> {
        if (allSongs.isEmpty() || similar.isEmpty()) return emptyMap()
        data class Entry(
            val song: Song,
            val normTitle: String,
            val normArtist: String,
            val artistTokenSet: Set<String>
        )
        val entries = ArrayList<Entry>(allSongs.size)
        val byExactTitle = HashMap<String, MutableList<Entry>>(allSongs.size * 2)
        for (song in allSongs) {
            if (excludeAudioPath.isNotEmpty() && song.data == excludeAudioPath) continue
            val nt = normMatchKey(song.title)
            if (nt.isEmpty()) continue
            val e = Entry(song, nt, normMatchKey(song.artist), artistTokens(song.artist))
            entries.add(e)
            byExactTitle.getOrPut(nt) { mutableListOf() }.add(e)
        }
        val result = HashMap<Long, Song>(similar.size * 2)
        for (sim in similar) {
            val tt = normMatchKey(sim.title)
            if (tt.isEmpty()) continue
            val ta = normMatchKey(sim.artist)
            val taTokens = artistTokens(sim.artist)
            fun artistOk(e: Entry): Boolean {
                if (ta in UNKNOWN_ARTIST_KEYS || e.normArtist in UNKNOWN_ARTIST_KEYS) {
                    return ta in UNKNOWN_ARTIST_KEYS && e.normArtist in UNKNOWN_ARTIST_KEYS
                }
                if (ta == e.normArtist) return true
                if (taTokens.isEmpty() || e.artistTokenSet.isEmpty()) {
                    return ta.length >= 3 && e.normArtist.length >= 3 && (ta.contains(e.normArtist) || e.normArtist.contains(ta))
                }
                if (taTokens.any { it in e.artistTokenSet }) return true
                return taTokens.any { a ->
                    a.length >= 3 && e.artistTokenSet.any { b -> b.length >= 3 && (a.contains(b) || b.contains(a)) }
                }
            }

            val exactHit = byExactTitle[tt]?.firstOrNull(::artistOk)?.song
            if (exactHit != null) {
                result[sim.songId] = exactHit
                continue
            }
            if (tt.length >= 3) {
                val fuzzyHit = entries.firstOrNull { e ->
                    e.normTitle.length >= 3 &&
                        (e.normTitle.contains(tt) || tt.contains(e.normTitle)) &&
                        artistOk(e)
                }?.song
                if (fuzzyHit != null) result[sim.songId] = fuzzyHit
            }
        }
        return result
    }

    // ── Network Resolution & Load-Once Fetchers ──────────────────────────────

    private fun resolveSongIds(
        context: Context,
        audioPath: String,
        title: String,
        artist: String,
        durationMs: Long,
        forceRefresh: Boolean
    ): NeteaseTrackMeta? {
        val existing = peekCached(context, audioPath)
        if (!forceRefresh && existing != null) {
            if (existing.songId > 0L) return existing
            if (existing.notFoundAt > 0L && (System.currentTimeMillis() - existing.notFoundAt) < NEGATIVE_TTL_MS) {
                return null
            }
        }
        if (!isOnlineEnabled(context)) return existing?.takeIf { it.songId > 0L }

        val unknown = runCatching { context.getString(R.string.unknown_artist) }.getOrDefault("Unknown")
        val cleanTitle = title.trim()
        if (cleanTitle.isEmpty()) return null
        val cleanArtist = artist.trim().takeIf { it != unknown }.orEmpty()
        val kw = if (cleanArtist.isNotEmpty()) "$cleanArtist $cleanTitle" else cleanTitle
        val query = LyricsQuery(cleanTitle, cleanArtist, (durationMs / 1000L).toInt())

        val candidates = NeteaseLyricsFetcher.searchCandidates(context, kw, query.durationSec)
            .ifEmpty { if (cleanArtist.isNotEmpty()) NeteaseLyricsFetcher.searchCandidates(context, cleanTitle, query.durationSec) else emptyList() }
        val ranked = LyricsMatcher.rank(query, candidates, unknown)
        val best = ranked.firstOrNull()
        val matchedId = best?.id?.toLongOrNull() ?: 0L
        if (matchedId <= 0L) {
            writeTrackCache(
                context,
                audioPath,
                (existing ?: NeteaseTrackMeta()).copy(notFoundAt = System.currentTimeMillis())
            )
            return null
        }

        val bestArtistId = best?.artistId ?: 0L
        val updated = (existing ?: NeteaseTrackMeta()).copy(
            songId = matchedId,
            artistId = if (bestArtistId > 0L) bestArtistId else (existing?.artistId ?: 0L),
            matchedAt = System.currentTimeMillis(),
            notFoundAt = 0L
        )
        writeTrackCache(context, audioPath, updated)
        return updated
    }

    /** Parses Deezer `/track/{id}` JSON into `(bpm, releaseDateMs)`. */
    internal fun parseDeezerTrackBpmResponse(body: String): Pair<Int?, Long> {
        val full = parseDeezerTrackDetailResponse(body) ?: return null to 0L
        return full.bpm to full.releaseDateMs
    }

    internal data class DeezerTrackInfo(
        val trackId: Long,
        val bpm: Int?,
        val releaseDateMs: Long,
        val albumId: Long,
        val albumTitle: String,
        val hdCoverUrl: String,
        val artistId: Long,
        val artistName: String,
        val artistPictureUrl: String
    )

    internal data class ItunesTrackMeta(
        val genre: String,
        val releaseDateMs: Long,
        val albumName: String,
        val hdCoverUrl: String
    )

    private fun parseIsoDateMs(raw: String): Long {
        val trimmed = raw.trim()
        if (trimmed.length < 10) return 0L
        val ymd = trimmed.substring(0, 10)
        if (!Regex("^\\d{4}-\\d{2}-\\d{2}$").matches(ymd)) return 0L
        return runCatching {
            SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).parse(ymd)?.time ?: 0L
        }.getOrDefault(0L)
    }

    /** Parses Deezer `/track/{id}` JSON into full track/album/artist info (zero key). */
    internal fun parseDeezerTrackDetailResponse(body: String): DeezerTrackInfo? = runCatching {
        val json = JSONObject(body)
        if (json.has("error")) return null
        val trackId = json.optLong("id", 0L)
        val bpmRaw = json.optDouble("bpm", 0.0)
        val bpm = if (bpmRaw > 0.0) {
            kotlin.math.round(bpmRaw).toInt().takeIf { it in 35..260 }
        } else null
        val releaseMs = parseIsoDateMs(json.optString("release_date"))
        val albumObj = json.optJSONObject("album")
        val albumId = albumObj?.optLong("id", 0L) ?: 0L
        val albumTitle = albumObj?.optString("title")?.trim().orEmpty()
        val hdCover = albumObj?.optString("cover_xl")?.trim().orEmpty()
            .ifBlank { albumObj?.optString("cover_big")?.trim().orEmpty() }
            .replace("http://", "https://")
        val artistObj = json.optJSONObject("artist")
        val artistId = artistObj?.optLong("id", 0L) ?: 0L
        val artistName = artistObj?.optString("name")?.trim().orEmpty()
        val artistPic = artistObj?.optString("picture_xl")?.trim().orEmpty()
            .ifBlank { artistObj?.optString("picture_big")?.trim().orEmpty() }
            .replace("http://", "https://")
        DeezerTrackInfo(
            trackId = trackId,
            bpm = bpm,
            releaseDateMs = releaseMs,
            albumId = albumId,
            albumTitle = albumTitle,
            hdCoverUrl = hdCover,
            artistId = artistId,
            artistName = artistName,
            artistPictureUrl = artistPic
        )
    }.getOrNull()

    /** Parses Deezer `/album/{id}` genres list. */
    internal fun parseDeezerAlbumGenresResponse(body: String): List<String> = runCatching {
        val json = JSONObject(body)
        val arr = json.optJSONObject("genres")?.optJSONArray("data") ?: return emptyList()
        val out = linkedSetOf<String>()
        for (i in 0 until arr.length()) {
            val name = arr.optJSONObject(i)?.optString("name")?.trim().orEmpty()
            if (name.isNotEmpty()) out.add(name)
        }
        out.toList()
    }.getOrDefault(emptyList())

    /** Parses Deezer `/search/artist` JSON into `Triple(artistId, artistName, hdPictureUrl)`. */
    internal fun parseDeezerArtistSearchResponse(body: String, targetName: String): Triple<Long, String, String>? = runCatching {
        val data = JSONObject(body).optJSONArray("data") ?: return null
        if (data.length() == 0) return null
        val normTarget = normalizeArtistKey(targetName)
        var picked: JSONObject? = null
        for (i in 0 until data.length()) {
            val item = data.optJSONObject(i) ?: continue
            if (normalizeArtistKey(item.optString("name")) == normTarget) {
                picked = item
                break
            }
        }
        val chosen = picked ?: data.optJSONObject(0) ?: return null
        val id = chosen.optLong("id", 0L)
        if (id <= 0L) return null
        val name = chosen.optString("name").trim()
        val pic = chosen.optString("picture_xl").trim()
            .ifBlank { chosen.optString("picture_big").trim() }
            .ifBlank { chosen.optString("picture_medium").trim() }
            .replace("http://", "https://")
        Triple(id, name, pic)
    }.getOrNull()

    /** Parses Deezer `/artist/{id}/top` track list into `NeteaseSimilarSong` items with external Deezer links. */
    internal fun parseDeezerTrackListResponse(body: String): List<NeteaseSimilarSong> = runCatching {
        val data = JSONObject(body).optJSONArray("data") ?: return emptyList()
        val out = ArrayList<NeteaseSimilarSong>(data.length())
        for (i in 0 until data.length()) {
            val item = data.optJSONObject(i) ?: continue
            val id = item.optLong("id", 0L)
            val title = item.optString("title").trim()
            if (id <= 0L || title.isEmpty()) continue
            val artist = item.optJSONObject("artist")?.optString("name")?.trim().orEmpty()
            val album = item.optJSONObject("album")?.optString("title")?.trim().orEmpty()
            val durationMs = item.optLong("duration", 0L) * 1000L
            val link = item.optString("link").trim().ifBlank { "https://www.deezer.com/track/$id" }
            out.add(NeteaseSimilarSong(id, title, artist, album, durationMs, externalUrl = link))
        }
        out
    }.getOrDefault(emptyList())

    /** Parses Apple iTunes Search API JSON (`primaryGenreName`, `releaseDate`, `collectionName`, HD cover). */
    internal fun parseItunesTrackMetaResponse(body: String, targetTitle: String): ItunesTrackMeta? = runCatching {
        val results = JSONObject(body).optJSONArray("results") ?: return null
        if (results.length() == 0) return null
        val normT = targetTitle.trim().lowercase(Locale.ROOT).replace(Regex("[\\s\\-_()（）\\[\\]]+"), "")
        var chosen: JSONObject? = null
        for (i in 0 until results.length()) {
            val item = results.optJSONObject(i) ?: continue
            val t = item.optString("trackName").lowercase(Locale.ROOT).replace(Regex("[\\s\\-_()（）\\[\\]]+"), "")
            if (t == normT || (normT.length >= 2 && (t.contains(normT) || normT.contains(t)))) {
                chosen = item
                break
            }
        }
        val item = chosen ?: results.optJSONObject(0) ?: return null
        val genre = item.optString("primaryGenreName").trim()
        val releaseMs = parseIsoDateMs(item.optString("releaseDate"))
        val album = item.optString("collectionName").trim()
        val cover = item.optString("artworkUrl100").trim()
            .replace("100x100bb", "800x800bb")
            .replace("http://", "https://")
        if (genre.isEmpty() && releaseMs <= 0L && album.isEmpty() && cover.isEmpty()) return null
        ItunesTrackMeta(genre = genre, releaseDateMs = releaseMs, albumName = album, hdCoverUrl = cover)
    }.getOrNull()

    private val MB_MOOD_KEYWORDS = setOf(
        "chill", "chillout", "relaxing", "calm", "melancholic", "melancholy", "sad", "happy",
        "upbeat", "energetic", "dark", "dreamy", "atmospheric", "romantic", "epic", "nostalgic",
        "mellow", "aggressive", "uplifting", "ambient", "emotional", "peaceful", "groovy"
    )
    private val MB_LANG_KEYWORDS = setOf(
        "english", "japanese", "korean", "chinese", "mandarin", "cantonese", "spanish",
        "french", "german", "italian", "portuguese", "russian", "instrumental"
    )
    private val MB_INSTRUMENT_KEYWORDS = setOf(
        "piano", "guitar", "acoustic guitar", "electric guitar", "violin", "cello", "drums",
        "bass", "synth", "synthesizer", "saxophone", "trumpet", "flute", "orchestra", "strings"
    )

    /** Parses MusicBrainz `/ws/2/recording/` JSON tags into Wiki genres / moods / languages / instruments / era. */
    internal fun parseMusicBrainzRecordingResponse(body: String): WikiParsed? = runCatching {
        val recordings = JSONObject(body).optJSONArray("recordings") ?: return null
        if (recordings.length() == 0) return null
        val genres = linkedSetOf<String>()
        val moods = linkedSetOf<String>()
        val languages = linkedSetOf<String>()
        val instruments = linkedSetOf<String>()
        var era = ""

        val rec = recordings.optJSONObject(0) ?: return null
        val firstRel = rec.optString("first-release-date").trim()
        if (firstRel.length >= 4 && firstRel.substring(0, 4).all { it.isDigit() }) {
            val year = firstRel.substring(0, 4).toIntOrNull()
            if (year != null && year in 1920..2039) {
                era = "${(year / 10) * 10}s"
            }
        }
        val tagsArr = rec.optJSONArray("tags")
        if (tagsArr != null) {
            val sortedTags = ArrayList<Pair<String, Int>>(tagsArr.length())
            for (i in 0 until tagsArr.length()) {
                val t = tagsArr.optJSONObject(i) ?: continue
                val name = t.optString("name").trim()
                val count = t.optInt("count", 0)
                if (name.length in 2..28 && count >= 0) {
                    sortedTags.add(name to count)
                }
            }
            sortedTags.sortByDescending { it.second }
            for ((rawName, _) in sortedTags.take(10)) {
                val lower = rawName.lowercase(Locale.ROOT)
                if (lower.contains("seen live") || lower.contains("favorite") || lower.contains("my ")) continue
                val display = rawName.split(" ").joinToString(" ") { part ->
                    if (part.equals("r&b", true)) "R&B"
                    else if (part.equals("edm", true)) "EDM"
                    else if (part.equals("j-pop", true)) "J-Pop"
                    else if (part.equals("k-pop", true)) "K-Pop"
                    else if (part.equals("c-pop", true)) "C-Pop"
                    else part.replaceFirstChar { c -> if (c.isLowerCase()) c.titlecase(Locale.ROOT) else c.toString() }
                }
                when {
                    lower in MB_MOOD_KEYWORDS -> if (moods.size < 4) moods.add(display)
                    lower in MB_LANG_KEYWORDS -> if (languages.size < 2) languages.add(display)
                    lower in MB_INSTRUMENT_KEYWORDS -> if (instruments.size < 4) instruments.add(display)
                    Regex("^\\d{4}s$").matches(lower) -> if (era.isBlank()) era = lower
                    else -> if (genres.size < 4) genres.add(display)
                }
            }
        }
        if (genres.isEmpty() && moods.isEmpty() && languages.isEmpty() && instruments.isEmpty() && era.isBlank()) null
        else WikiParsed(
            genres = genres.toList(),
            moods = moods.toList(),
            languages = languages.toList(),
            era = era,
            instruments = instruments.toList()
        )
    }.getOrNull()

    /** Parses Wikipedia REST `/api/rest_v1/page/summary/{title}` into `(bioExtract, imageUrl)`. */
    internal fun parseWikipediaSummaryResponse(body: String): Pair<String, String>? = runCatching {
        val json = JSONObject(body)
        val type = json.optString("type").lowercase(Locale.ROOT)
        if (type == "disambiguation" || type == "no-extract") return null
        val extract = json.optString("extract").trim()
        if (extract.length < 24) return null
        val img = json.optJSONObject("originalimage")?.optString("source")?.trim().orEmpty()
            .ifBlank { json.optJSONObject("thumbnail")?.optString("source")?.trim().orEmpty() }
            .replace("http://", "https://")
        extract to img
    }.getOrNull()

    private fun httpGetText(url: String, userAgent: String? = null): String? = runCatching {
        val reqBuilder = Request.Builder().url(url)
        if (userAgent != null) reqBuilder.header("User-Agent", userAgent)
        imgClient.newCall(reqBuilder.build()).execute().use { r ->
            if (r.isSuccessful) r.body?.string() else null
        }
    }.getOrNull()

    /** Public unauthenticated Deezer rich track + album genre lookup (zero key). */
    private fun fetchDeezerTrackFull(title: String, artist: String): Pair<DeezerTrackInfo?, List<String>> {
        val cleanTitle = title.trim()
        if (cleanTitle.isEmpty()) return null to emptyList()
        val q = if (artist.isNotBlank()) "$artist $cleanTitle" else cleanTitle
        return runCatching {
            val searchUrl = "https://api.deezer.com/search?q=${URLEncoder.encode(q, "UTF-8")}&limit=5"
            val searchBody = httpGetText(searchUrl) ?: return@runCatching null to emptyList()
            val data = JSONObject(searchBody).optJSONArray("data") ?: return@runCatching null to emptyList()
            if (data.length() == 0) return@runCatching null to emptyList()
            val normT = cleanTitle.lowercase(Locale.ROOT).replace(Regex("[\\s\\-_()（）\\[\\]]+"), "")
            var bestId = 0L
            for (i in 0 until data.length()) {
                val item = data.optJSONObject(i) ?: continue
                val itTitle = item.optString("title").lowercase(Locale.ROOT).replace(Regex("[\\s\\-_()（）\\[\\]]+"), "")
                if (itTitle == normT || (normT.length >= 2 && itTitle.contains(normT))) {
                    bestId = item.optLong("id", 0L)
                    break
                }
            }
            if (bestId <= 0L) bestId = data.optJSONObject(0)?.optLong("id", 0L) ?: 0L
            if (bestId <= 0L) return@runCatching null to emptyList()

            val trackBody = httpGetText("https://api.deezer.com/track/$bestId") ?: return@runCatching null to emptyList()
            val info = parseDeezerTrackDetailResponse(trackBody) ?: return@runCatching null to emptyList()
            val genres = if (info.albumId > 0L) {
                httpGetText("https://api.deezer.com/album/${info.albumId}")
                    ?.let { parseDeezerAlbumGenresResponse(it) }
                    .orEmpty()
            } else emptyList()
            info to genres
        }.getOrElse { null to emptyList() }
    }

    /** Public unauthenticated Deezer BPM fallback (no cookies/keys needed). */
    private fun fetchDeezerBpmFallback(title: String, artist: String): Pair<Int?, Long> {
        val (info, _) = fetchDeezerTrackFull(title, artist)
        return info?.bpm to (info?.releaseDateMs ?: 0L)
    }

    /** Public unauthenticated iTunes Search API track metadata (zero key). */
    private fun fetchItunesTrackMeta(title: String, artist: String): ItunesTrackMeta? {
        val cleanTitle = title.trim()
        if (cleanTitle.isEmpty()) return null
        val q = if (artist.isNotBlank()) "$artist $cleanTitle" else cleanTitle
        val url = "https://itunes.apple.com/search?term=${URLEncoder.encode(q, "UTF-8")}&media=music&entity=song&limit=5"
        val body = httpGetText(url) ?: return null
        return parseItunesTrackMetaResponse(body, cleanTitle)
    }

    /** Public MusicBrainz recording tags lookup (zero key, compliant User-Agent). */
    private fun fetchMusicBrainzWiki(title: String, artist: String): WikiParsed? {
        val cleanTitle = title.trim().replace("\"", "")
        if (cleanTitle.isEmpty()) return null
        val primaryArtist = ArtistSplitter.split(artist).firstOrNull()?.trim()?.replace("\"", "").orEmpty()
        val lucene = if (primaryArtist.isNotEmpty()) {
            "recording:\"$cleanTitle\" AND artist:\"$primaryArtist\""
        } else {
            "recording:\"$cleanTitle\""
        }
        val url = "https://musicbrainz.org/ws/2/recording/?query=${URLEncoder.encode(lucene, "UTF-8")}&fmt=json&limit=3"
        val body = httpGetText(url, userAgent = MB_USER_AGENT) ?: return null
        return parseMusicBrainzRecordingResponse(body)
    }

    /** Public Deezer artist HD avatar search (zero key). */
    private fun fetchDeezerArtistInfo(primaryName: String): Triple<Long, String, String>? {
        val url = "https://api.deezer.com/search/artist?q=${URLEncoder.encode(primaryName, "UTF-8")}&limit=5"
        val body = httpGetText(url) ?: return null
        return parseDeezerArtistSearchResponse(body, primaryName)
    }

    /** Public Deezer similar songs via related artists' top tracks (supports pagination via [relatedOffset]). */
    private fun fetchDeezerSimilarSongs(
        title: String,
        artist: String,
        relatedOffset: Int = 0
    ): Pair<List<NeteaseSimilarSong>, Boolean> {
        val primaryArtist = ArtistSplitter.split(artist).firstOrNull()?.trim().orEmpty().ifBlank { artist.trim() }
        if (primaryArtist.isEmpty()) return emptyList<NeteaseSimilarSong>() to false
        val artistInfo = fetchDeezerArtistInfo(primaryArtist) ?: return emptyList<NeteaseSimilarSong>() to false
        val dzArtistId = artistInfo.first

        val relatedBody = httpGetText("https://api.deezer.com/artist/$dzArtistId/related?limit=16")
        val relatedIds = mutableListOf<Long>()
        if (relatedBody != null) {
            runCatching {
                val arr = JSONObject(relatedBody).optJSONArray("data")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val id = arr.optJSONObject(i)?.optLong("id", 0L) ?: 0L
                        if (id > 0L && id != dzArtistId) relatedIds.add(id)
                    }
                }
            }
        }

        val collected = LinkedHashMap<Long, NeteaseSimilarSong>()
        // Page 0: include 3 top tracks of same artist (filtered to exclude current track) + first 3 related artists
        if (relatedOffset == 0) {
            httpGetText("https://api.deezer.com/artist/$dzArtistId/top?limit=6")
                ?.let { parseDeezerTrackListResponse(it) }
                ?.forEach { collected.putIfAbsent(it.songId, it) }
        }
        val slice = relatedIds.drop(relatedOffset).take(3)
        for (relId in slice) {
            httpGetText("https://api.deezer.com/artist/$relId/top?limit=4")
                ?.let { parseDeezerTrackListResponse(it) }
                ?.forEach { collected.putIfAbsent(it.songId, it) }
        }
        val filtered = filterSimilarSongs(collected.values.toList(), title, artist, 0L)
        val hasMore = (relatedOffset + slice.size) < relatedIds.size
        return filtered to hasMore
    }

    /** Public Wikipedia REST summary lookup for localized artist biography (zero key). */
    private fun fetchWikipediaArtistBio(primaryName: String, preferChinese: Boolean): Pair<String, String>? {
        val host = if (preferChinese) "zh.wikipedia.org" else "en.wikipedia.org"
        val candidates = if (preferChinese) {
            listOf(primaryName, "$primaryName (歌手)", "$primaryName (乐队)")
        } else {
            listOf("$primaryName (musician)", "$primaryName (band)", "$primaryName (singer)", primaryName)
        }
        val musicHints = if (preferChinese) {
            listOf("歌手", "音乐", "乐队", "唱片", "专辑", "作曲", "演唱", "组合", "词曲")
        } else {
            listOf("singer", "musician", "band", "songwriter", "rapper", "producer", "composer", "dj", "vocalist", "album", "music")
        }
        for ((idx, cand) in candidates.withIndex()) {
            val encoded = URLEncoder.encode(cand.replace(" ", "_"), "UTF-8")
            val body = httpGetText("https://$host/api/rest_v1/page/summary/$encoded", userAgent = MB_USER_AGENT)
                ?: continue
            val parsed = parseWikipediaSummaryResponse(body) ?: continue
            val lower = parsed.first.lowercase(Locale.ROOT)
            // If hitting the unqualified name (last candidate in EN, first in ZH), verify it's music-related to avoid unrelated homonyms
            val isUnqualified = cand == primaryName
            if (!isUnqualified || musicHints.any { lower.contains(it) }) {
                return parsed
            }
            if (idx == candidates.lastIndex && musicHints.any { lower.contains(it) }) {
                return parsed
            }
        }
        return null
    }

    /**
     * Loads Chorus (online-only), Music Wiki summary, and Song Detail ONCE per track.
     * Routes automatically by [MetadataRegionMode]:
     * - GLOBAL: Deezer (BPM / release / genres / HD cover) -> iTunes (genre / release) -> MusicBrainz (mood / era / instruments) -> opportunistic chorus.
     * - CN: NetEase primary -> Deezer BPM/release fallback -> Local DSP BPM fallback.
     * Subsequent plays read directly from RAM/disk with zero network traffic.
     */
    suspend fun loadPlaybackEssentials(
        context: Context,
        audioPath: String,
        title: String,
        artist: String,
        durationMs: Long,
        forceRefresh: Boolean = false
    ): NeteaseTrackMeta? = withContext(Dispatchers.IO) {
        if (audioPath.isBlank()) return@withContext null
        val cached = peekCached(context, audioPath)
        if (!forceRefresh && cached != null && cached.chorusFetched && cached.wikiFetched && cached.detailFetched &&
            (cached.bpm != null && cached.bpm > 0)
        ) {
            return@withContext cached
        }
        if (!isOnlineEnabled(context)) {
            if (cached?.bpm != null && cached.bpm > 0) return@withContext cached
            val localBpm = BpmDetector.estimateFromFile(audioPath).takeIf { it > 0 }
            if (localBpm != null) {
                val updated = (cached ?: NeteaseTrackMeta()).copy(bpm = localBpm)
                writeTrackCache(context, audioPath, updated)
                return@withContext updated
            }
            return@withContext cached
        }

        val isGlobal = isGlobalRegion(context)
        var meta = if (forceRefresh) NeteaseTrackMeta() else (cached ?: NeteaseTrackMeta())
        var changed = false

        if (isGlobal) {
            // ── GLOBAL MODE: Deezer + iTunes + MusicBrainz (zero-key English-first) ──
            if (forceRefresh || !meta.detailFetched || !meta.wikiFetched || meta.bpm == null) {
                val (dzInfo, dzGenres) = fetchDeezerTrackFull(title, artist)
                if (dzInfo != null) {
                    meta = meta.copy(
                        bpm = dzInfo.bpm ?: meta.bpm,
                        publishTimeMs = if (dzInfo.releaseDateMs > 0L) dzInfo.releaseDateMs else meta.publishTimeMs,
                        albumName = dzInfo.albumTitle.ifBlank { meta.albumName },
                        hdCoverUrl = dzInfo.hdCoverUrl.ifBlank { meta.hdCoverUrl },
                        genres = (meta.genres + dzGenres).distinct(),
                        detailFetched = true
                    )
                    changed = true
                }
                if (meta.genres.isEmpty() || meta.publishTimeMs <= 0L || meta.hdCoverUrl.isBlank()) {
                    val itunes = fetchItunesTrackMeta(title, artist)
                    if (itunes != null) {
                        meta = meta.copy(
                            genres = if (itunes.genre.isNotBlank()) (meta.genres + itunes.genre).distinct() else meta.genres,
                            publishTimeMs = if (meta.publishTimeMs <= 0L && itunes.releaseDateMs > 0L) itunes.releaseDateMs else meta.publishTimeMs,
                            albumName = meta.albumName.ifBlank { itunes.albumName },
                            hdCoverUrl = meta.hdCoverUrl.ifBlank { itunes.hdCoverUrl },
                            detailFetched = true
                        )
                        changed = true
                    }
                }
                if (meta.genres.isEmpty() || meta.moods.isEmpty() || meta.era.isBlank()) {
                    val mb = fetchMusicBrainzWiki(title, artist)
                    if (mb != null) {
                        meta = meta.copy(
                            genres = (meta.genres + mb.genres).distinct(),
                            moods = (meta.moods + mb.moods).distinct(),
                            languages = (meta.languages + mb.languages).distinct(),
                            instruments = (meta.instruments + mb.instruments).distinct(),
                            era = meta.era.ifBlank { mb.era }
                        )
                        changed = true
                    }
                }
                if (!meta.wikiFetched || !meta.detailFetched) {
                    meta = meta.copy(wikiFetched = true, detailFetched = true)
                    changed = true
                }
            }
            // Opportunistic chorus-only lookup (NetEase is currently the only public chorus timestamp API)
            if (forceRefresh || !meta.chorusFetched) {
                val neResolved = resolveTrackIds(context, audioPath, title, artist, durationMs, forceRefresh)
                val songId = neResolved?.songId ?: meta.songId
                if (songId > 0L) {
                    val chorusBody = NeteaseLyricsFetcher.makeNeteaseWeapiRequestAny(
                        context,
                        "/song/chorus",
                        JSONObject().put("ids", "[$songId]")
                    ) ?: NeteaseLyricsFetcher.makeNeteaseRequest(
                        context,
                        "https://music.163.com/api/song/chorus?ids=[$songId]"
                    )
                    val parsedChorus = chorusBody?.let { parseChorusResponse(it) }
                    meta = meta.copy(songId = songId, chorus = parsedChorus, chorusFetched = true)
                    changed = true
                } else {
                    meta = meta.copy(chorusFetched = true)
                    changed = true
                }
            }
        } else {
            // ── CN MODE: NetEase primary + Deezer BPM fallback ──
            meta = resolveTrackIds(context, audioPath, title, artist, durationMs, forceRefresh) ?: meta
            val songId = meta.songId

            if (songId > 0L) {
                // 1) Chorus range (/song/chorus — online only, no offline fallback)
                if (forceRefresh || !meta.chorusFetched) {
                    val chorusBody = NeteaseLyricsFetcher.makeNeteaseWeapiRequestAny(
                        context,
                        "/song/chorus",
                        JSONObject().put("ids", "[$songId]")
                    ) ?: NeteaseLyricsFetcher.makeNeteaseRequest(
                        context,
                        "https://music.163.com/api/song/chorus?ids=[$songId]"
                    )
                    if (chorusBody != null) {
                        val parsedChorus = parseChorusResponse(chorusBody)
                        meta = meta.copy(chorus = parsedChorus, chorusFetched = true)
                        changed = true
                    }
                }

                // 2) Music Wiki summary — real NetEase EAPI endpoint `/api/song/play/about/block/page` first!
                if (forceRefresh || !meta.wikiFetched) {
                    val wikiBody = NeteaseLyricsFetcher.makeNeteaseEapiRequest(
                        context,
                        "/api/song/play/about/block/page",
                        JSONObject().put("songId", songId.toString())
                    ) ?: NeteaseLyricsFetcher.makeNeteaseEapiRequest(
                        context,
                        "/api/song/wiki/summary/get",
                        JSONObject().put("songId", songId.toString())
                    ) ?: NeteaseLyricsFetcher.makeNeteaseWeapiRequestAny(
                        context,
                        "/song/play/about/block/page",
                        JSONObject().put("songId", songId)
                    )
                    if (wikiBody != null) {
                        val code = runCatching { JSONObject(wikiBody).optInt("code", -1) }.getOrDefault(-1)
                        val wiki = parseWikiSummaryResponse(wikiBody)
                        val hasWikiData = wiki != null && (
                            wiki.bpm != null || wiki.genres.isNotEmpty() || wiki.moods.isNotEmpty() ||
                                wiki.languages.isNotEmpty() || wiki.era.isNotBlank() || wiki.instruments.isNotEmpty()
                            )
                        val blockCount = runCatching {
                            JSONObject(wikiBody).optJSONObject("data")?.optJSONArray("blocks")?.length() ?: 0
                        }.getOrDefault(0)
                        if (code == 200 && (hasWikiData || blockCount > 0)) {
                            meta = meta.copy(
                                bpm = wiki?.bpm ?: meta.bpm,
                                genres = wiki?.genres?.ifEmpty { meta.genres } ?: meta.genres,
                                moods = wiki?.moods?.ifEmpty { meta.moods } ?: meta.moods,
                                languages = wiki?.languages?.ifEmpty { meta.languages } ?: meta.languages,
                                era = wiki?.era?.ifBlank { meta.era } ?: meta.era,
                                instruments = wiki?.instruments?.ifEmpty { meta.instruments } ?: meta.instruments,
                                wikiFetched = true
                            )
                            changed = true
                        }
                    }
                }

                // 3) Song Detail (/v3/song/detail)
                if (forceRefresh || !meta.detailFetched) {
                    val detailBody = NeteaseLyricsFetcher.makeNeteaseWeapiRequestAny(
                        context,
                        "/v3/song/detail",
                        JSONObject().put("c", "[{\"id\":$songId}]")
                    ) ?: NeteaseLyricsFetcher.makeNeteaseRequest(
                        context,
                        "https://music.163.com/api/song/detail?ids=[$songId]"
                    )
                    if (detailBody != null) {
                        val detail = parseSongDetailResponse(detailBody)
                        meta = meta.copy(
                            albumName = detail?.albumName?.ifBlank { meta.albumName } ?: meta.albumName,
                            publishTimeMs = detail?.publishTimeMs?.takeIf { it > 0L } ?: meta.publishTimeMs,
                            hdCoverUrl = detail?.hdCoverUrl?.ifBlank { meta.hdCoverUrl } ?: meta.hdCoverUrl,
                            artistId = detail?.artistId?.takeIf { it > 0L } ?: meta.artistId,
                            detailFetched = true
                        )
                        changed = true
                    }
                }
            }

            // 4) Tier-2 Public Deezer BPM & Genre fallback if NetEase Wiki lacked BPM or genres
            if (forceRefresh || meta.bpm == null || meta.bpm <= 0 || meta.genres.isEmpty()) {
                val (dzInfo, dzGenres) = fetchDeezerTrackFull(title, artist)
                if (dzInfo != null || dzGenres.isNotEmpty()) {
                    meta = meta.copy(
                        bpm = meta.bpm?.takeIf { it > 0 } ?: dzInfo?.bpm,
                        publishTimeMs = if (meta.publishTimeMs <= 0L && (dzInfo?.releaseDateMs ?: 0L) > 0L) dzInfo!!.releaseDateMs else meta.publishTimeMs,
                        genres = if (meta.genres.isEmpty() && dzGenres.isNotEmpty()) dzGenres else meta.genres
                    )
                    changed = true
                }
            }
        }

        // Tier-3 Fast Local DSP BPM fallback (~200ms, cached forever) when online APIs lack BPM
        if (meta.bpm == null || meta.bpm <= 0) {
            val localBpm = BpmDetector.estimateFromFile(audioPath).takeIf { it > 0 }
            if (localBpm != null) {
                meta = meta.copy(bpm = localBpm)
                changed = true
            }
        }

        if (changed) writeTrackCache(context, audioPath, meta)
        meta
    }

    private fun resolveTrackIds(
        context: Context,
        audioPath: String,
        title: String,
        artist: String,
        durationMs: Long,
        forceRefresh: Boolean
    ): NeteaseTrackMeta? = resolveSongIds(context, audioPath, title, artist, durationMs, forceRefresh)

    /**
     * Lazy on-demand loader for Hot Comments & Similar Songs (only triggered when user opens the sheet).
     * Global mode fetches Deezer Similar Songs directly; CN mode fetches NetEase Comments + Similar with Deezer fallback.
     * Loaded once, then cached permanently on disk.
     */
    suspend fun loadReviewsAndSimilar(
        context: Context,
        audioPath: String,
        title: String,
        artist: String,
        durationMs: Long,
        forceRefresh: Boolean = false
    ): NeteaseTrackMeta? = withContext(Dispatchers.IO) {
        if (audioPath.isBlank()) return@withContext null
        val cached = peekCached(context, audioPath)
        if (!forceRefresh && cached != null && cached.commentsFetched && cached.similarFetched) {
            return@withContext cached
        }
        if (!isOnlineEnabled(context)) return@withContext cached

        if (isGlobalRegion(context)) {
            var meta = cached ?: NeteaseTrackMeta()
            var changed = false
            if (forceRefresh || !meta.similarFetched) {
                val (dzSimilar, _) = fetchDeezerSimilarSongs(title, artist, relatedOffset = 0)
                meta = meta.copy(
                    similarSongs = dzSimilar,
                    similarFetched = true,
                    commentsFetched = true
                )
                changed = true
            } else if (!meta.commentsFetched) {
                meta = meta.copy(commentsFetched = true)
                changed = true
            }
            if (changed) writeTrackCache(context, audioPath, meta)
            return@withContext meta
        }

        var meta = resolveSongIds(context, audioPath, title, artist, durationMs, forceRefresh) ?: (cached ?: NeteaseTrackMeta())
        val songId = meta.songId
        var changed = false

        if (songId > 0L) {
            if (forceRefresh || !meta.commentsFetched) {
                val rid = "R_SO_4_$songId"
                val commentBody = NeteaseLyricsFetcher.makeNeteaseWeapiRequestAny(
                    context,
                    "/v1/resource/comments/$rid",
                    JSONObject()
                        .put("rid", rid)
                        .put("limit", 15)
                        .put("offset", 0)
                        .put("beforeTime", 0)
                ) ?: NeteaseLyricsFetcher.makeNeteaseRequest(
                    context,
                    "https://music.163.com/api/v1/resource/comments/$rid?limit=15&offset=0"
                )
                if (commentBody != null) {
                    meta = meta.copy(hotComments = parseHotCommentsResponse(commentBody), commentsFetched = true)
                    changed = true
                }
            }

            if (forceRefresh || !meta.similarFetched) {
                val simiBody = NeteaseLyricsFetcher.makeNeteaseWeapiRequestAny(
                    context,
                    "/discovery/simiSong",
                    JSONObject()
                        .put("songid", songId)
                        .put("limit", 10)
                )
                if (simiBody != null) {
                    meta = meta.copy(
                        similarSongs = filterSimilarSongs(parseSimilarSongsResponse(simiBody), title, artist, songId),
                        similarFetched = true
                    )
                    changed = true
                }
            }
        }

        // Fallback to Deezer Similar Songs if NetEase returned empty (e.g. Western/indie tracks in CN mode)
        if (meta.similarSongs.isEmpty()) {
            val (dzSimilar, _) = fetchDeezerSimilarSongs(title, artist, relatedOffset = 0)
            if (dzSimilar.isNotEmpty()) {
                meta = meta.copy(similarSongs = dzSimilar, similarFetched = true)
                changed = true
            }
        }

        // 4) Public Deezer BPM fallback if NetEase Wiki had no BPM
        if (forceRefresh || meta.bpm == null || meta.bpm <= 0) {
            val (dzBpm, dzReleaseMs) = fetchDeezerBpmFallback(title, artist)
            if (dzBpm != null || (meta.publishTimeMs <= 0L && dzReleaseMs > 0L)) {
                meta = meta.copy(
                    bpm = dzBpm ?: meta.bpm,
                    publishTimeMs = if (meta.publishTimeMs <= 0L && dzReleaseMs > 0L) dzReleaseMs else meta.publishTimeMs
                )
                changed = true
            }
        }

        if (changed) writeTrackCache(context, audioPath, meta)
        meta
    }

    /**
     * Loads the next page of comments for infinite scroll. Returns `(mergedComments, hasMore)`.
     */
    suspend fun loadMoreComments(
        context: Context,
        audioPath: String,
        offset: Int,
        limit: Int = 20
    ): Pair<List<NeteaseComment>, Boolean> = withContext(Dispatchers.IO) {
        if (audioPath.isBlank() || !isOnlineEnabled(context)) return@withContext emptyList<NeteaseComment>() to false
        val meta = peekCached(context, audioPath) ?: return@withContext emptyList<NeteaseComment>() to false
        val songId = meta.songId
        if (songId <= 0L) return@withContext meta.hotComments to false

        val rid = "R_SO_4_$songId"
        val body = NeteaseLyricsFetcher.makeNeteaseWeapiRequestAny(
            context,
            "/v1/resource/comments/$rid",
            JSONObject()
                .put("rid", rid)
                .put("limit", limit)
                .put("offset", offset)
                .put("beforeTime", 0)
        ) ?: NeteaseLyricsFetcher.makeNeteaseRequest(
            context,
            "https://music.163.com/api/v1/resource/comments/$rid?limit=$limit&offset=$offset"
        ) ?: return@withContext meta.hotComments to false

        val (pageItems, hasMore) = parseCommentsPageResponse(body, includeHot = offset == 0)
        val merged = LinkedHashMap<String, NeteaseComment>()
        meta.hotComments.forEach { merged[it.id] = it }
        pageItems.forEach { merged[it.id] = it }
        val finalList = merged.values.toList()
        if (finalList.size > meta.hotComments.size) {
            writeTrackCache(
                context,
                audioPath,
                meta.copy(hotComments = finalList.take(100), commentsFetched = true)
            )
        }
        finalList to hasMore
    }

    /**
     * Expands Similar Songs list using unvisited seed tracks and (on first expansion) the artist's hot songs.
     * Returns `Triple(mergedSimilarSongs, usedSeedId, hasMore)`.
     */
    suspend fun loadMoreSimilarSongs(
        context: Context,
        audioPath: String,
        triedSeedIds: Set<Long> = emptySet(),
        currentTitle: String = "",
        currentArtist: String = ""
    ): Triple<List<NeteaseSimilarSong>, Long?, Boolean> = withContext(Dispatchers.IO) {
        if (audioPath.isBlank() || !isOnlineEnabled(context)) {
            return@withContext Triple(emptyList<NeteaseSimilarSong>(), null, false)
        }
        val meta = peekCached(context, audioPath)
            ?: return@withContext Triple(emptyList<NeteaseSimilarSong>(), null, false)
        val songId = meta.songId

        // Global mode or Deezer-sourced similar list: paginate through related Deezer artists!
        if (isGlobalRegion(context) || songId <= 0L || meta.similarSongs.any { it.externalUrl.contains("deezer.com") }) {
            val pageToken = (triedSeedIds.size + 1).toLong()
            val offset = (triedSeedIds.size + 1) * 3
            val (nextBatch, hasMore) = fetchDeezerSimilarSongs(currentTitle, currentArtist, relatedOffset = offset)
            val merged = LinkedHashMap<Long, NeteaseSimilarSong>()
            filterSimilarSongs(meta.similarSongs, currentTitle, currentArtist, 0L).forEach { merged[it.songId] = it }
            val prevSize = merged.size
            nextBatch.forEach { merged.putIfAbsent(it.songId, it) }
            val finalList = filterSimilarSongs(merged.values.toList(), currentTitle, currentArtist, 0L).take(80)
            if (finalList.size > prevSize) {
                writeTrackCache(
                    context,
                    audioPath,
                    meta.copy(similarSongs = finalList, similarFetched = true)
                )
            }
            return@withContext Triple(finalList, pageToken, hasMore && finalList.size < 80)
        }

        val merged = LinkedHashMap<Long, NeteaseSimilarSong>()
        filterSimilarSongs(meta.similarSongs, currentTitle, currentArtist, songId).forEach { merged[it.songId] = it }
        val prevSize = merged.size

        // 1) Try artist hot songs on the first expansion only
        if (triedSeedIds.isEmpty() && meta.artistId > 0L) {
            val arBody = NeteaseLyricsFetcher.makeNeteaseWeapiRequestAny(
                context,
                "/v1/artist/${meta.artistId}",
                JSONObject()
            ) ?: NeteaseLyricsFetcher.makeNeteaseRequest(
                context,
                "https://music.163.com/api/v1/artist/${meta.artistId}"
            )
            if (arBody != null) {
                runCatching {
                    val arr = JSONObject(arBody).optJSONArray("hotSongs")
                    if (arr != null) {
                        for (i in 0 until arr.length().coerceAtMost(20)) {
                            val s = arr.optJSONObject(i) ?: continue
                            val id = s.optLong("id", 0L)
                            val title = s.optString("name").trim()
                            if (id <= 0L || id == songId || title.isEmpty()) continue
                            val arArr = s.optJSONArray("ar") ?: s.optJSONArray("artists")
                            val arName = arArr?.optJSONObject(0)?.optString("name").orEmpty()
                            val alName = (s.optJSONObject("al") ?: s.optJSONObject("album"))?.optString("name").orEmpty()
                            val dt = s.optLong("dt", s.optLong("duration", 0L))
                            val candidate = NeteaseSimilarSong(id, title, arName, alName, dt)
                            if (isSameSong(candidate, currentTitle, currentArtist, songId)) continue
                            merged.putIfAbsent(id, candidate)
                        }
                    }
                }
            }
        }

        // 2) Try seed-based /discovery/simiSong on the next unvisited similar song
        val seed = meta.similarSongs.firstOrNull { it.songId != songId && it.songId !in triedSeedIds }?.songId
        if (seed != null && seed > 0L) {
            val simiBody = NeteaseLyricsFetcher.makeNeteaseWeapiRequestAny(
                context,
                "/discovery/simiSong",
                JSONObject().put("songid", seed).put("limit", 12)
            )
            if (simiBody != null) {
                parseSimilarSongsResponse(simiBody).forEach { s ->
                    if (!isSameSong(s, currentTitle, currentArtist, songId)) merged.putIfAbsent(s.songId, s)
                }
            }
        }

        val finalList = filterSimilarSongs(merged.values.toList(), currentTitle, currentArtist, songId).take(80)
        val addedAny = finalList.size > prevSize
        if (addedAny) {
            writeTrackCache(
                context,
                audioPath,
                meta.copy(similarSongs = finalList, similarFetched = true)
            )
        }
        val remainingSeeds = finalList.any { it.songId != songId && it.songId !in triedSeedIds && it.songId != seed }
        Triple(finalList, seed, finalList.size < 80 && (addedAny || remainingSeeds))
    }

    /**
     * Loads NetEase artist HD avatar & bio ONCE per artist name globally.
     */
    suspend fun loadArtistDetail(
        context: Context,
        artistName: String,
        hintArtistId: Long = 0L,
        forceRefresh: Boolean = false
    ): NeteaseArtistMeta? = withContext(Dispatchers.IO) {
        val primaryName = ArtistSplitter.split(artistName).firstOrNull()?.trim().orEmpty().ifBlank { artistName.trim() }
        if (primaryName.isEmpty()) return@withContext null
        val key = normalizeArtistKey(primaryName)
        if (forceRefresh) {
            avatarBitmapCache.remove(key)
        }
        val mutex = artistFetchMutexes.getOrPut(key) { Mutex() }
        mutex.withLock {
        val cached = peekCachedArtist(context, primaryName)
        if (!forceRefresh && cached != null) {
            val hasFile = cached.localAvatarPath.isNotEmpty() && File(cached.localAvatarPath).exists()
            if (cached.fetchedAt > 0L && (hasFile || cached.briefDesc.isNotBlank())) {
                return@withLock cached
            }
            if (cached.notFoundAt > 0L && (System.currentTimeMillis() - cached.notFoundAt) < NEGATIVE_TTL_MS) {
                return@withLock null
            }
        }
        if (!isOnlineEnabled(context)) return@withLock cached

        val isGlobal = isGlobalRegion(context)
        var artistId = if (hintArtistId > 0L) hintArtistId else (cached?.artistId ?: 0L)
        var avatarUrl = ""
        var briefDesc = ""
        var aliases = cached?.alias.orEmpty()

        if (isGlobal) {
            // ── GLOBAL MODE: Deezer HD Avatar + English Wikipedia Biography (zero key) ──
            val dzArtist = fetchDeezerArtistInfo(primaryName)
            if (dzArtist != null) {
                avatarUrl = dzArtist.third
            }
            val wikiBio = fetchWikipediaArtistBio(primaryName, preferChinese = false)
            if (wikiBio != null) {
                briefDesc = wikiBio.first
                if (avatarUrl.isBlank()) avatarUrl = wikiBio.second
            }
        }

        // CN primary OR Global fallback if both Deezer and Wikipedia missed
        if (!isGlobal || (avatarUrl.isBlank() && briefDesc.isBlank())) {
            var searchAvatarUrl = ""
            if (artistId <= 0L || (cached?.localAvatarPath.isNullOrEmpty())) {
                val searchBody = NeteaseLyricsFetcher.makeNeteaseRequest(
                    context,
                    "https://music.163.com/api/search/get?s=${URLEncoder.encode(primaryName, "UTF-8")}&type=100&limit=5"
                )
                if (searchBody != null) {
                    val artists = runCatching {
                        JSONObject(searchBody).optJSONObject("result")?.optJSONArray("artists")
                    }.getOrNull()
                    if (artists != null && artists.length() > 0) {
                        val normTarget = normalizeArtistKey(primaryName)
                        var picked: JSONObject? = null
                        for (i in 0 until artists.length()) {
                            val a = artists.optJSONObject(i) ?: continue
                            val n = normalizeArtistKey(a.optString("name"))
                            if (n == normTarget) {
                                picked = a
                                break
                            }
                        }
                        val chosen = picked ?: artists.optJSONObject(0)
                        if (artistId <= 0L) artistId = chosen?.optLong("id", 0L) ?: 0L
                        val rawPic = chosen?.optString("picUrl").orEmpty()
                            .ifBlank { chosen?.optString("img1v1Url").orEmpty() }
                        if (rawPic.isNotEmpty() && !rawPic.contains(PLACEHOLDER_AVATAR_ID)) {
                            val httpsPic = if (rawPic.startsWith("http://")) "https://" + rawPic.removePrefix("http://") else rawPic
                            searchAvatarUrl = if (httpsPic.contains("?")) "$httpsPic&param=600y600" else "$httpsPic?param=600y600"
                        }
                    }
                }
            }

            if (artistId > 0L) {
                val body = NeteaseLyricsFetcher.makeNeteaseEapiRequest(
                    context,
                    "/api/artist/head/info/get",
                    JSONObject().put("id", artistId)
                ) ?: NeteaseLyricsFetcher.makeNeteaseWeapiRequestAny(
                    context,
                    "/v1/artist/$artistId",
                    JSONObject()
                ) ?: NeteaseLyricsFetcher.makeNeteaseRequest(
                    context,
                    "https://music.163.com/api/v1/artist/$artistId"
                )

                val parsed = if (body != null) parseArtistDetailResponse(body) else null
                if (avatarUrl.isBlank()) {
                    val neAvatar = parsed?.first.orEmpty()
                    avatarUrl = if (neAvatar.isNotBlank() && !neAvatar.contains(PLACEHOLDER_AVATAR_ID)) neAvatar else searchAvatarUrl
                }
                if (briefDesc.isBlank()) {
                    briefDesc = parsed?.second.orEmpty()
                }
                if (aliases.isEmpty()) {
                    aliases = parsed?.third.orEmpty()
                }

                // Fallback to /artist/desc if bio is still empty
                if (briefDesc.isBlank()) {
                    val descBody = NeteaseLyricsFetcher.makeNeteaseWeapiRequestAny(
                        context,
                        "/artist/desc",
                        JSONObject().put("id", artistId)
                    )
                    if (descBody != null) {
                        briefDesc = runCatching { JSONObject(descBody).optString("briefDesc").trim() }.getOrDefault("")
                    }
                }
            }

            // CN fallback to Deezer HD Avatar + Wikipedia when NetEase lacks Western/indie artist info
            if (!isGlobal && avatarUrl.isBlank()) {
                fetchDeezerArtistInfo(primaryName)?.third?.takeIf { it.isNotBlank() }?.let { avatarUrl = it }
            }
            if (!isGlobal && briefDesc.isBlank()) {
                val wiki = fetchWikipediaArtistBio(primaryName, preferChinese = true)
                    ?: fetchWikipediaArtistBio(primaryName, preferChinese = false)
                if (wiki != null) {
                    briefDesc = wiki.first
                    if (avatarUrl.isBlank()) avatarUrl = wiki.second
                }
            }
        }

        if (artistId <= 0L && avatarUrl.isBlank() && briefDesc.isBlank()) {
            writeArtistCache(
                context,
                key,
                NeteaseArtistMeta(artistName = primaryName, notFoundAt = System.currentTimeMillis())
            )
            return@withLock null
        }

        var localPath = cached?.localAvatarPath.orEmpty()
        if (avatarUrl.isNotEmpty() && (forceRefresh || localPath.isEmpty() || !File(localPath).exists())) {
            val target = avatarFile(context, key)
            val downloaded = runCatching {
                val reqBuilder = Request.Builder()
                    .url(avatarUrl)
                    .addHeader("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/124.0.0.0 Safari/537.36")
                if (avatarUrl.contains("126.net") || avatarUrl.contains("163.com")) {
                    reqBuilder.addHeader("Referer", "https://music.163.com/")
                }
                imgClient.newCall(reqBuilder.build()).execute().use { resp ->
                    if (!resp.isSuccessful) return@use false
                    val bytes = resp.body?.bytes() ?: return@use false
                    if (bytes.size < 256) return@use false
                    target.writeBytes(bytes)
                    true
                }
            }.getOrDefault(false)
            if (downloaded) {
                localPath = target.absolutePath
                avatarBitmapCache.remove(key)
                decodeAndCacheArtistAvatar(primaryName, localPath)
                _artistAvatarTick.value++
            }
        }

        val fetchedNow = if (localPath.isNotEmpty() || briefDesc.isNotBlank()) System.currentTimeMillis() else 0L
        val result = NeteaseArtistMeta(
            artistName = primaryName,
            artistId = artistId,
            avatarUrl = avatarUrl,
            localAvatarPath = localPath,
            briefDesc = briefDesc,
            alias = aliases,
            fetchedAt = fetchedNow,
            notFoundAt = 0L
        )
        writeArtistCache(context, key, result)
        result
        }
    }

    // ── Wiki Category Catalog & Tag Matching (Pure local cache reads, instant) ──

    /**
     * Groups local songs into browsable Wiki category buckets (Genre / Mood / Language / BPM)
     * using cached NetEase Music Wiki metadata. Pure helper for unit testing.
     */
    internal fun buildWikiCategoryCatalogFromMap(
        allSongs: List<Song>,
        metaByPath: Map<String, NeteaseTrackMeta>
    ): Map<WikiCategoryGroup, List<WikiCategoryBucket>> {
        if (allSongs.isEmpty() || metaByPath.isEmpty()) return emptyMap()

        // Normalize keys case-insensitively while preserving the first human-readable spelling.
        fun collectGroup(
            group: WikiCategoryGroup,
            extractor: (NeteaseTrackMeta) -> List<String>
        ): List<WikiCategoryBucket> {
            val displayByKey = LinkedHashMap<String, String>()
            val songsByKey = LinkedHashMap<String, MutableList<Song>>()
            for (song in allSongs) {
                val meta = metaByPath[song.data] ?: continue
                val tags = extractor(meta)
                if (tags.isEmpty()) continue
                val seenInSong = HashSet<String>(tags.size)
                for (raw in tags) {
                    val trimmed = raw.trim()
                    if (trimmed.isEmpty()) continue
                    val key = trimmed.lowercase(Locale.ROOT)
                    if (!seenInSong.add(key)) continue
                    displayByKey.putIfAbsent(key, trimmed)
                    songsByKey.getOrPut(key) { ArrayList() }.add(song)
                }
            }
            return songsByKey.entries
                .map { (key, list) ->
                    WikiCategoryBucket(
                        group = group,
                        tag = displayByKey[key] ?: key,
                        songs = list
                    )
                }
                .sortedWith(compareByDescending<WikiCategoryBucket> { it.songs.size }.thenBy { it.tag.lowercase(Locale.ROOT) })
        }

        val genreBuckets = collectGroup(WikiCategoryGroup.GENRE) { it.genres }
        val moodBuckets = collectGroup(WikiCategoryGroup.MOOD) { it.moods }
        val langBuckets = collectGroup(WikiCategoryGroup.LANGUAGE) { it.languages }

        val bpmOrder = listOf(WIKI_BPM_CHILL, WIKI_BPM_GROOVE, WIKI_BPM_ENERGETIC)
        val bpmMap = LinkedHashMap<String, MutableList<Song>>().apply {
            bpmOrder.forEach { put(it, ArrayList()) }
        }
        for (song in allSongs) {
            val bpm = metaByPath[song.data]?.bpm?.takeIf { it > 0 } ?: continue
            bpmMap[bpmToWikiBucketTag(bpm)]?.add(song)
        }
        val bpmBuckets = bpmOrder.mapNotNull { key ->
            val list = bpmMap[key].orEmpty()
            if (list.isEmpty()) null else WikiCategoryBucket(WikiCategoryGroup.BPM, key, list)
        }

        return buildMap {
            if (genreBuckets.isNotEmpty()) put(WikiCategoryGroup.GENRE, genreBuckets)
            if (moodBuckets.isNotEmpty()) put(WikiCategoryGroup.MOOD, moodBuckets)
            if (langBuckets.isNotEmpty()) put(WikiCategoryGroup.LANGUAGE, langBuckets)
            if (bpmBuckets.isNotEmpty()) put(WikiCategoryGroup.BPM, bpmBuckets)
        }
    }

    fun buildWikiCategoryCatalog(
        context: Context,
        allSongs: List<Song>
    ): Map<WikiCategoryGroup, List<WikiCategoryBucket>> {
        if (allSongs.isEmpty()) return emptyMap()
        val metaMap = HashMap<String, NeteaseTrackMeta>(allSongs.size.coerceAtMost(512))
        for (song in allSongs) {
            val meta = peekCached(context, song.data) ?: continue
            if (meta.hasWikiInfo) {
                metaMap[song.data] = meta
            }
        }
        return buildWikiCategoryCatalogFromMap(allSongs, metaMap)
    }

    /**
     * Finds all local songs whose cached Wiki metadata matches [tag] (genre, mood, language,
     * instrument, era, 4-digit release year, or BPM bucket key). Pure helper for unit testing.
     */
    internal fun findSongsByWikiTagFromMap(
        allSongs: List<Song>,
        metaByPath: Map<String, NeteaseTrackMeta>,
        tag: String
    ): List<Song> {
        val needle = tag.trim()
        if (needle.isEmpty() || allSongs.isEmpty() || metaByPath.isEmpty()) return emptyList()
        val isYearTag = needle.length == 4 && needle.all { it.isDigit() }
        val yearFormatter = if (isYearTag) SimpleDateFormat("yyyy", Locale.ROOT) else null

        return allSongs.filter { song ->
            val meta = metaByPath[song.data] ?: return@filter false
            when (needle) {
                WIKI_BPM_CHILL -> meta.bpm != null && meta.bpm in 1..94
                WIKI_BPM_GROOVE -> meta.bpm != null && meta.bpm in 95..125
                WIKI_BPM_ENERGETIC -> meta.bpm != null && meta.bpm > 125
                else -> {
                    val directMatch =
                        meta.genres.any { it.equals(needle, ignoreCase = true) } ||
                            meta.moods.any { it.equals(needle, ignoreCase = true) } ||
                            meta.languages.any { it.equals(needle, ignoreCase = true) } ||
                            meta.instruments.any { it.equals(needle, ignoreCase = true) } ||
                            (meta.era.isNotBlank() && meta.era.equals(needle, ignoreCase = true))
                    if (directMatch) true
                    else if (isYearTag && meta.publishTimeMs > 0L && yearFormatter != null) {
                        yearFormatter.format(Date(meta.publishTimeMs)) == needle
                    } else {
                        false
                    }
                }
            }
        }
    }

    fun findSongsByWikiTag(
        context: Context,
        allSongs: List<Song>,
        tag: String
    ): List<Song> {
        if (tag.isBlank() || allSongs.isEmpty()) return emptyList()
        val metaMap = HashMap<String, NeteaseTrackMeta>(allSongs.size.coerceAtMost(512))
        for (song in allSongs) {
            val meta = peekCached(context, song.data) ?: continue
            if (meta.hasWikiInfo) {
                metaMap[song.data] = meta
            }
        }
        return findSongsByWikiTagFromMap(allSongs, metaMap, tag)
    }
}
