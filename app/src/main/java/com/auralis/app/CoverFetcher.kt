package com.auralis.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

data class CoverCandidate(
    val title: String,
    val artist: String,
    val album: String,
    val imageUrl: String,
    val platform: String
)

object CoverFetcher {
    private const val TAG = "CoverFetcher"

    private val client = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private const val PC_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"

    private fun makeNeteaseRequest(context: Context, url: String): String? {
        // 读取用户可能在设置中填写的自定义真实 Cookie
        val prefs = context.getSharedPreferences("MusicSyncPrefs", Context.MODE_PRIVATE)
        val customCookie = prefs.getString("netease_custom_cookie", "")

        // 动态指纹：每次请求伪造全新的设备 ID
        val randomDeviceId = java.util.UUID.randomUUID().toString().replace("-", "").uppercase()
        val defaultCookie = "os=pc; osver=Microsoft-Windows-10-Professional-build-19045-64bit; appver=3.0.1; deviceId=$randomDeviceId; _ntes_nuid=$randomDeviceId"

        val finalCookie = if (!customCookie.isNullOrBlank()) customCookie else defaultCookie

        // 动态 IP：随机伪造国内 IP 地址，防止单 IP 高频访问被拦截
        val randomIp = "114.114.${(1..254).random()}.${(1..254).random()}"

        return try {
            val req = Request.Builder()
                .url(url)
                .addHeader("User-Agent", PC_UA)
                .addHeader("Referer", "https://music.163.com/")
                .addHeader("Cookie", finalCookie)
                .addHeader("X-Real-IP", randomIp)
                .addHeader("X-Forwarded-For", randomIp)
                .build()
            client.newCall(req).execute().use { response ->
                if (response.isSuccessful) response.body?.string() else null
            }
        } catch (e: Exception) {
            Log.w(TAG, "网易云请求失败: ${e.message}")
            null
        }
    }

    private fun httpGetText(url: String, headers: Map<String, String> = emptyMap()): String? = try {
        val builder = Request.Builder().url(url).addHeader("User-Agent", PC_UA)
        headers.forEach { (k, v) -> builder.addHeader(k, v) }
        client.newCall(builder.build()).execute().use { resp ->
            if (resp.isSuccessful) resp.body?.string() else null
        }
    } catch (_: Exception) {
        null
    }

    private fun normalize(s: String): String {
        return s.lowercase()
            .replace(Regex("[\\s\\-_()（）【】「」『』\\[\\]]"), "")
            .trim()
    }

    private fun isMatch(
        queryTitle: String, queryArtist: String,
        resultTitle: String, resultArtist: String
    ): Boolean {
        val qTitle = normalize(queryTitle)
        val rTitle = normalize(resultTitle)
        val qArtist = normalize(queryArtist)
        val rArtist = normalize(resultArtist)

        if (qTitle.isEmpty() || rTitle.isEmpty()) return false
        val titleMatch = qTitle.contains(rTitle) || rTitle.contains(qTitle)

        val isUnknownArtist = qArtist.contains("未知歌手") || qArtist.isEmpty()
        val artistMatch = isUnknownArtist ||
                qArtist.contains(rArtist) || rArtist.contains(qArtist) ||
                qArtist.split(Regex("[/&,\\s]+")).any { q -> q.isNotEmpty() && rArtist.contains(q) } ||
                rArtist.split(Regex("[/&,\\s]+")).any { r -> r.isNotEmpty() && qArtist.contains(r) }

        return titleMatch && artistMatch
    }

    private fun fetchNeteaseAlbumCoverById(context: Context, songId: Long): String? {
        return try {
            val detailUrl = "https://music.163.com/api/song/detail?ids=[$songId]"
            val body = makeNeteaseRequest(context, detailUrl) ?: return null
            val json = JSONObject(body)
            val songs = json.optJSONArray("songs") ?: return null
            if (songs.length() == 0) return null
            val song = songs.optJSONObject(0) ?: return null
            var picUrl = song.optJSONObject("album")?.optString("picUrl")
            if (picUrl.isNullOrEmpty()) return null
            if (picUrl.startsWith("http://")) picUrl = picUrl.replace("http://", "https://")
            if (picUrl.contains("?")) "$picUrl&param=800y800" else "$picUrl?param=800y800"
        } catch (e: Exception) {
            null
        }
    }

    suspend fun fetchHighResCover(context: Context, title: String, artist: String): Bitmap? =
        withContext(Dispatchers.IO) {
            val keyword = buildKeyword(title, artist)
            val isGlobal = NeteaseMetadataRepository.isGlobalRegion(context)

            fun tryNetease(): Bitmap? {
                return try {
                    val searchUrl = "https://music.163.com/api/search/get?s=${URLEncoder.encode(keyword, "UTF-8")}&type=1&limit=10"
                    val body = makeNeteaseRequest(context, searchUrl)
                    if (body != null) {
                        val songs = JSONObject(body).optJSONObject("result")?.optJSONArray("songs")
                        if (songs != null) {
                            for (i in 0 until songs.length()) {
                                val song = songs.getJSONObject(i)
                                val trackName = song.optString("name")
                                val artistsArr = song.optJSONArray("artists")
                                val artistName = if (artistsArr != null && artistsArr.length() > 0) {
                                    artistsArr.optJSONObject(0)?.optString("name") ?: ""
                                } else ""

                                if (isMatch(title, artist, trackName, artistName)) {
                                    val songId = song.optLong("id")
                                    val albumObj = song.optJSONObject("album")
                                    var picUrl = albumObj?.optString("picUrl")

                                    if (!picUrl.isNullOrEmpty()) {
                                        if (picUrl.startsWith("http://")) picUrl = picUrl.replace("http://", "https://")
                                        picUrl = if (picUrl.contains("?")) "$picUrl&param=800y800" else "$picUrl?param=800y800"
                                        val bitmap = downloadBitmap(picUrl)
                                        if (bitmap != null) return bitmap
                                    }

                                    if (songId > 0) {
                                        val detailUrl = fetchNeteaseAlbumCoverById(context, songId)
                                        if (detailUrl != null) {
                                            val bitmap = downloadBitmap(detailUrl)
                                            if (bitmap != null) return bitmap
                                        }
                                    }
                                }
                            }
                        }
                    }
                    null
                } catch (e: Exception) {
                    Log.w(TAG, "网易云封面检索异常: ${e.message}")
                    null
                }
            }

            fun tryQQ(): Bitmap? {
                return try {
                    val qqUrl = "https://c.y.qq.com/soso/fcgi-bin/client_search_cp?w=${URLEncoder.encode(keyword, "UTF-8")}&p=1&n=5&format=json"
                    val req = Request.Builder()
                        .url(qqUrl)
                        .addHeader("User-Agent", PC_UA)
                        .addHeader("Cookie", "pgv_pvi=22038528; pgv_si=s3156287488; os_name=windows;")
                        .build()
                    val body = client.newCall(req).execute().use { it.body?.string() }
                    if (body != null) {
                        val list = JSONObject(body).optJSONObject("data")?.optJSONObject("song")?.optJSONArray("list")
                        if (list != null) {
                            for (i in 0 until list.length()) {
                                val song = list.getJSONObject(i)
                                val trackName = song.optString("songname")
                                val artistName = song.optJSONArray("singer")?.optJSONObject(0)?.optString("name") ?: ""
                                if (isMatch(title, artist, trackName, artistName)) {
                                    val albumId = song.optString("albummid")
                                    if (albumId.isNotEmpty()) {
                                        val imgUrl = "https://y.gtimg.cn/music/photo_new/T002R500x500M000$albumId.jpg"
                                        val bitmap = downloadBitmap(imgUrl)
                                        if (bitmap != null) return bitmap
                                    }
                                }
                            }
                        }
                    }
                    null
                } catch (_: Exception) { null }
            }

            fun tryItunes(): Bitmap? {
                return try {
                    val itunesUrl = "https://itunes.apple.com/search?term=${URLEncoder.encode(keyword, "UTF-8")}&media=music&entity=song&limit=5"
                    val req = Request.Builder().url(itunesUrl).build()
                    val body = client.newCall(req).execute().use { it.body?.string() }
                    if (body != null) {
                        val results = JSONObject(body).optJSONArray("results")
                        if (results != null) {
                            for (i in 0 until results.length()) {
                                val item = results.getJSONObject(i)
                                val trackName = item.optString("trackName")
                                val artistName = item.optString("artistName")
                                if (isMatch(title, artist, trackName, artistName)) {
                                    val artwork100 = item.optString("artworkUrl100")
                                    if (artwork100.isNotEmpty()) {
                                        val bitmap = downloadBitmap(artwork100.replace("100x100bb", "800x800bb"))
                                        if (bitmap != null) return bitmap
                                    }
                                }
                            }
                        }
                    }
                    null
                } catch (_: Exception) { null }
            }

            fun tryDeezer(): Bitmap? {
                return try {
                    val deezerUrl = "https://api.deezer.com/search?q=${URLEncoder.encode(keyword, "UTF-8")}&limit=5"
                    val req = Request.Builder().url(deezerUrl).build()
                    val body = client.newCall(req).execute().use { it.body?.string() }
                    if (body != null) {
                        val data = JSONObject(body).optJSONArray("data")
                        if (data != null) {
                            for (i in 0 until data.length()) {
                                val item = data.getJSONObject(i)
                                if (isMatch(title, artist, item.optString("title"), item.optJSONObject("artist")?.optString("name") ?: "")) {
                                    val coverXl = item.optJSONObject("album")?.optString("cover_xl")
                                    if (!coverXl.isNullOrEmpty()) {
                                        val bitmap = downloadBitmap(coverXl)
                                        if (bitmap != null) return bitmap
                                    }
                                }
                            }
                        }
                    }
                    null
                } catch (_: Exception) { null }
            }

            val providers: List<() -> Bitmap?> = if (isGlobal) {
                listOf(::tryItunes, ::tryDeezer, ::tryNetease, ::tryQQ)
            } else {
                listOf(::tryNetease, ::tryQQ, ::tryItunes, ::tryDeezer)
            }
            for (provider in providers) {
                provider()?.let { return@withContext it }
            }

            null
        }

    suspend fun searchCoverCandidates(context: Context, title: String, artist: String): List<CoverCandidate> =
        coroutineScope {
            val keyword = buildKeyword(title, artist)
            val encodedKw = URLEncoder.encode(keyword, "UTF-8")

            val deferredQQ = async(Dispatchers.IO) {
                val candidates = mutableListOf<CoverCandidate>()
                try {
                    val url = "https://c.y.qq.com/soso/fcgi-bin/client_search_cp?w=$encodedKw&p=1&n=5&format=json"
                    val req = Request.Builder().url(url)
                        .addHeader("User-Agent", PC_UA)
                        .addHeader("Cookie", "pgv_pvi=22038528; pgv_si=s3156287488; os_name=windows;")
                        .build()
                    val body = client.newCall(req).execute().body?.string()
                    if (body != null) {
                        val list = JSONObject(body).optJSONObject("data")?.optJSONObject("song")?.optJSONArray("list")
                        if (list != null) {
                            for (i in 0 until list.length()) {
                                val song = list.getJSONObject(i)
                                val albumId = song.optString("albummid")
                                if (albumId.isNotEmpty()) {
                                    candidates.add(
                                        CoverCandidate(
                                            title = song.optString("songname"),
                                            artist = song.optJSONArray("singer")?.optJSONObject(0)?.optString("name") ?: "",
                                            album = song.optString("albumname"),
                                            imageUrl = "https://y.gtimg.cn/music/photo_new/T002R500x500M000$albumId.jpg",
                                            platform = "QQ音乐"
                                        )
                                    )
                                }
                            }
                        }
                    }
                } catch (e: Exception) {}
                candidates
            }

            val deferredNetease = async(Dispatchers.IO) {
                val candidates = mutableListOf<CoverCandidate>()
                try {
                    val url = "https://music.163.com/api/search/get?s=$encodedKw&type=1&limit=10"
                    val body = makeNeteaseRequest(context, url)
                    if (body != null) {
                        val songs = JSONObject(body).optJSONObject("result")?.optJSONArray("songs")
                        if (songs != null) {
                            for (i in 0 until songs.length()) {
                                val song = songs.getJSONObject(i)
                                val t = song.optString("name")
                                val a = song.optJSONArray("artists")?.optJSONObject(0)?.optString("name") ?: ""
                                val albumObj = song.optJSONObject("album")
                                val songId = song.optLong("id")
                                var picUrl = albumObj?.optString("picUrl")

                                if (picUrl.isNullOrEmpty() && songId > 0) {
                                    picUrl = fetchNeteaseAlbumCoverById(context, songId)
                                }

                                if (!picUrl.isNullOrEmpty()) {
                                    if (picUrl.startsWith("http://")) picUrl = picUrl.replace("http://", "https://")
                                    picUrl = if (picUrl.contains("?")) "$picUrl&param=500y500" else "$picUrl?param=500y500"
                                    candidates.add(
                                        CoverCandidate(title = t, artist = a, album = albumObj?.optString("name") ?: "", imageUrl = picUrl, platform = "网易云")
                                    )
                                }
                            }
                        }
                    }
                } catch (e: Exception) {}
                candidates
            }

            val deferredItunes = async(Dispatchers.IO) {
                val candidates = mutableListOf<CoverCandidate>()
                try {
                    val url = "https://itunes.apple.com/search?term=$encodedKw&media=music&entity=song&limit=5"
                    val req = Request.Builder().url(url).build()
                    val body = client.newCall(req).execute().body?.string()
                    if (body != null) {
                        val results = JSONObject(body).optJSONArray("results")
                        if (results != null) {
                            for (i in 0 until results.length()) {
                                val item = results.getJSONObject(i)
                                val artwork100 = item.optString("artworkUrl100")
                                if (artwork100.isNotEmpty()) {
                                    candidates.add(
                                        CoverCandidate(
                                            title = item.optString("trackName"), artist = item.optString("artistName"),
                                            album = item.optString("collectionName"), imageUrl = artwork100.replace("100x100bb", "800x800bb"), platform = "iTunes"
                                        )
                                    )
                                }
                            }
                        }
                    }
                } catch (e: Exception) {}
                candidates
            }

            val deferredDeezer = async(Dispatchers.IO) {
                val candidates = mutableListOf<CoverCandidate>()
                try {
                    val url = "https://api.deezer.com/search?q=$encodedKw&limit=5"
                    val req = Request.Builder().url(url).build()
                    val body = client.newCall(req).execute().body?.string()
                    if (body != null) {
                        val data = JSONObject(body).optJSONArray("data")
                        if (data != null) {
                            for (i in 0 until data.length()) {
                                val item = data.getJSONObject(i)
                                val albumObj = item.optJSONObject("album")
                                val cover = albumObj?.optString("cover_xl") ?: albumObj?.optString("cover_big")
                                if (!cover.isNullOrEmpty()) {
                                    candidates.add(
                                        CoverCandidate(
                                            title = item.optString("title"), artist = item.optJSONObject("artist")?.optString("name") ?: "",
                                            album = albumObj?.optString("title") ?: "", imageUrl = cover, platform = "Deezer"
                                        )
                                    )
                                }
                            }
                        }
                    }
                } catch (e: Exception) {}
                candidates
            }

            val results = awaitAll(deferredQQ, deferredNetease, deferredItunes, deferredDeezer)
            results.flatten().filter { it.imageUrl.isNotEmpty() }
        }

    fun downloadBitmap(url: String): Bitmap? {
        return try {
            var currentUrl = url
            repeat(3) {
                val req = Request.Builder().url(currentUrl).build()
                val response = client.newCall(req).execute()
                val location = response.header("Location")
                if (response.isRedirect && location != null) {
                    currentUrl = location
                    return@repeat
                }
                if (response.isSuccessful) {
                    return BitmapFactory.decodeStream(response.body?.byteStream())
                }
            }
            null
        } catch (e: Exception) {
            null
        }
    }

    private fun buildKeyword(title: String, artist: String): String {
        val (t, a) = ShareCardQrHelper.cleanQueryParts(title, artist)
        return if (a.isEmpty()) t else "$a $t"
    }

    private val shareLinkCache = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** 计算候选匹配权重，优先选原标题精准匹配且非伴奏/现场翻唱的版本。 */
    private fun scoreMatch(qTitle: String, qArtist: String, rTitle: String, rArtist: String): Int {
        if (!isMatch(qTitle, qArtist, rTitle, rArtist)) return -1
        val qt = normalize(qTitle)
        val rt = normalize(rTitle)
        var score = if (qt == rt) 100 else 50
        if (qArtist.isNotBlank()) {
            val qa = normalize(qArtist)
            val ra = normalize(rArtist)
            if (qa == ra) score += 30 else if (ra.contains(qa) || qa.contains(ra)) score += 15
        }
        return score
    }

    internal fun parseOdesliLinksJson(jsonStr: String): Map<ShareQrPlatform, String> {
        val out = mutableMapOf<ShareQrPlatform, String>()
        return try {
            val root = com.google.gson.JsonParser.parseString(jsonStr).asJsonObject
            root.get("pageUrl")?.takeIf { it.isJsonPrimitive }?.asString
                ?.takeIf { it.startsWith("http") }?.let { out[ShareQrPlatform.SONG_LINK] = it }
            val platforms = root.getAsJsonObject("linksByPlatform") ?: return out
            fun extractUrl(key: String): String? = platforms.getAsJsonObject(key)
                ?.get("url")?.takeIf { it.isJsonPrimitive }?.asString?.takeIf { it.startsWith("http") }
            extractUrl("spotify")?.let { out[ShareQrPlatform.SPOTIFY] = it }
            (extractUrl("youtubeMusic") ?: extractUrl("youtube"))?.let { out[ShareQrPlatform.YOUTUBE] = it }
            extractUrl("appleMusic")?.let { out[ShareQrPlatform.APPLE] = it }
            out
        } catch (_: Exception) {
            out
        }
    }

    /**
     * 解析当前曲目在指定平台上的「免登录直达单曲链接」：
     * - 网易云：https://y.music.163.com/m/song?id=...
     * - QQ 音乐：https://i.y.qq.com/v8/playsong.html?songmid=...
     * - Apple / Spotify / YouTube / 跨平台 song.link：由 iTunes/Deezer + Odesli 联合解析真实单曲页。
     */
    suspend fun resolveShareLinkForPlatform(
        context: Context,
        platform: ShareQrPlatform,
        title: String,
        artist: String
    ): String? = withContext(Dispatchers.IO) {
        val (cleanTitle, cleanArtist) = ShareCardQrHelper.cleanQueryParts(title, artist)
        if (cleanTitle.isBlank()) return@withContext null
        val cacheKey = "${cleanTitle.lowercase()}|${cleanArtist.lowercase()}|${platform.name}"
        shareLinkCache[cacheKey]?.let { return@withContext it }

        val query = ShareCardQrHelper.buildCleanQuery(title, artist)
        val encodedQuery = ShareCardQrHelper.encodePercentQuery(query)

        val resolved: String? = when (platform) {
            ShareQrPlatform.NETEASE -> {
                val url = "https://music.163.com/api/search/get?s=$encodedQuery&type=1&limit=8"
                val body = makeNeteaseRequest(context, url)
                val songs = body?.let {
                    runCatching { JSONObject(it).optJSONObject("result")?.optJSONArray("songs") }.getOrNull()
                }
                var bestScore = -1
                var bestId = 0L
                if (songs != null) {
                    for (i in 0 until songs.length()) {
                        val s = songs.optJSONObject(i) ?: continue
                        val id = s.optLong("id")
                        val rt = s.optString("name")
                        val ra = s.optJSONArray("artists")?.optJSONObject(0)?.optString("name") ?: ""
                        val sc = scoreMatch(cleanTitle, cleanArtist, rt, ra)
                        if (sc > bestScore && id > 0) {
                            bestScore = sc
                            bestId = id
                        }
                    }
                }
                if (bestId > 0) "https://y.music.163.com/m/song?id=$bestId" else null
            }

            ShareQrPlatform.QQ -> {
                val url = "https://c.y.qq.com/soso/fcgi-bin/client_search_cp?w=$encodedQuery&p=1&n=8&format=json"
                val body = httpGetText(
                    url,
                    mapOf("Cookie" to "pgv_pvi=22038528; pgv_si=s3156287488; os_name=windows;")
                )
                val list = body?.let {
                    runCatching { JSONObject(it).optJSONObject("data")?.optJSONObject("song")?.optJSONArray("list") }.getOrNull()
                }
                var bestScore = -1
                var bestMid = ""
                if (list != null) {
                    for (i in 0 until list.length()) {
                        val s = list.optJSONObject(i) ?: continue
                        val mid = s.optString("songmid")
                        val rt = s.optString("songname")
                        val ra = s.optJSONArray("singer")?.optJSONObject(0)?.optString("name") ?: ""
                        val sc = scoreMatch(cleanTitle, cleanArtist, rt, ra)
                        if (sc > bestScore && mid.isNotBlank()) {
                            bestScore = sc
                            bestMid = mid
                        }
                    }
                }
                if (bestMid.isNotBlank()) "https://i.y.qq.com/v8/playsong.html?songmid=$bestMid" else null
            }

            ShareQrPlatform.APPLE,
            ShareQrPlatform.SPOTIFY,
            ShareQrPlatform.YOUTUBE,
            ShareQrPlatform.SONG_LINK -> {
                val appleUrl = findBestItunesUrl(encodedQuery, cleanTitle, cleanArtist)
                    ?: findBestItunesUrl("$encodedQuery&country=CN", cleanTitle, cleanArtist)
                appleUrl?.let { shareLinkCache["${cleanTitle.lowercase()}|${cleanArtist.lowercase()}|${ShareQrPlatform.APPLE.name}"] = it }
                if (platform == ShareQrPlatform.APPLE && appleUrl != null) {
                    appleUrl
                } else {
                    val seedUrl = appleUrl ?: findBestDeezerUrl(encodedQuery, cleanTitle, cleanArtist)
                    if (seedUrl != null) {
                        val odesliUrl = "https://api.song.link/v1-alpha.1/links?url=${ShareCardQrHelper.encodePercentQuery(seedUrl)}"
                        val odesliBody = httpGetText(odesliUrl, mapOf("Accept" to "application/json"))
                        val mapped = odesliBody?.let { parseOdesliLinksJson(it) }.orEmpty()
                        mapped.forEach { (plat, link) ->
                            shareLinkCache["${cleanTitle.lowercase()}|${cleanArtist.lowercase()}|${plat.name}"] = link
                        }
                        mapped[platform] ?: if (platform == ShareQrPlatform.APPLE) appleUrl else null
                    } else null
                }
            }
        }

        if (!resolved.isNullOrBlank()) {
            shareLinkCache[cacheKey] = resolved
        }
        resolved
    }

    private fun findBestItunesUrl(queryPart: String, cleanTitle: String, cleanArtist: String): String? {
        val url = "https://itunes.apple.com/search?term=$queryPart&media=music&entity=song&limit=8"
        val body = httpGetText(url) ?: return null
        val results = runCatching { JSONObject(body).optJSONArray("results") }.getOrNull() ?: return null
        var bestScore = -1
        var bestUrl: String? = null
        for (i in 0 until results.length()) {
            val item = results.optJSONObject(i) ?: continue
            val sc = scoreMatch(cleanTitle, cleanArtist, item.optString("trackName"), item.optString("artistName"))
            val trackUrl = item.optString("trackViewUrl")
            if (sc > bestScore && trackUrl.startsWith("http")) {
                bestScore = sc
                bestUrl = trackUrl
            }
        }
        return bestUrl
    }

    private fun findBestDeezerUrl(encodedQuery: String, cleanTitle: String, cleanArtist: String): String? {
        val url = "https://api.deezer.com/search?q=$encodedQuery&limit=6"
        val body = httpGetText(url) ?: return null
        val data = runCatching { JSONObject(body).optJSONArray("data") }.getOrNull() ?: return null
        var bestScore = -1
        var bestUrl: String? = null
        for (i in 0 until data.length()) {
            val item = data.optJSONObject(i) ?: continue
            val ra = item.optJSONObject("artist")?.optString("name") ?: ""
            val sc = scoreMatch(cleanTitle, cleanArtist, item.optString("title"), ra)
            val link = item.optString("link")
            if (sc > bestScore && link.startsWith("http")) {
                bestScore = sc
                bestUrl = link
            }
        }
        return bestUrl
    }
}