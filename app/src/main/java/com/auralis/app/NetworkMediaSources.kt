package com.auralis.app

import android.content.Context
import android.net.Uri
import android.util.Base64
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.StringReader
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

enum class NetworkSourceType(val displayName: String) {
    SUBSONIC("Subsonic / Navidrome"),
    JELLYFIN("Jellyfin / Emby"),
    WEBDAV("WebDAV")
}

data class NetworkSourceProfile(
    val id: String = UUID.randomUUID().toString(),
    val type: NetworkSourceType,
    val name: String,
    val baseUrl: String,
    val username: String = "",
    val password: String = "",
    val cachedToken: String = "",
    val cachedUserId: String = ""
)

data class RemoteAudioEntry(
    val id: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val sizeBytes: Long,
    val bitRateKbps: Int,
    val bitDepth: Int,
    val sampleRate: Int,
    val extension: String,
    val streamUrl: String,
    val coverUrl: String? = null,
    val isDirectory: Boolean = false,
    val directorySubPath: String = "",
    val authHeaders: Map<String, String> = emptyMap()
) {
    fun toPlayableSong(): Song = Song(
        data = streamUrl,
        id = -(streamUrl.hashCode().toLong() and 0x7FFFFFFFL).coerceAtLeast(1L),
        title = title,
        artist = artist,
        album = album,
        duration = durationMs.coerceAtLeast(0L),
        size = sizeBytes.coerceAtLeast(0L),
        dateModified = System.currentTimeMillis() / 1000L,
        albumId = -1L,
        bitDepth = bitDepth.coerceAtLeast(if (extension.lowercase() in setOf("flac", "wav", "ape", "alac")) 16 else 0),
        samplingRate = sampleRate.coerceAtLeast(44100)
    )
}

/**
 * 为 WebDAV / Jellyfin 等需要自定义请求头的流媒体 URL 注入鉴权头，
 * 供 ExoPlayer [DefaultDataSource] 在切歌与字节范围 Seek 时自动附带。
 */
object NetworkAuthRegistry {
    private val prefixHeaders = ConcurrentHashMap<String, Map<String, String>>()

    fun register(urlPrefix: String, headers: Map<String, String>) {
        if (urlPrefix.isNotBlank() && headers.isNotEmpty()) {
            prefixHeaders[urlPrefix.trimEnd('/')] = headers
        }
    }

    fun headersForUrl(url: String): Map<String, String> {
        if (url.isBlank()) return emptyMap()
        val matched = prefixHeaders.entries
            .filter { url.startsWith(it.key, ignoreCase = true) }
            .maxByOrNull { it.key.length }
        return matched?.value ?: emptyMap()
    }
}

object NetworkSourceStore {
    private const val PREF_FILE = "MusicSyncPrefs"
    private const val KEY_PROFILES = "network_source_profiles_v1"
    private val gson = Gson()

    fun getAll(context: Context): List<NetworkSourceProfile> {
        val raw = context.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
            .getString(KEY_PROFILES, null) ?: return emptyList()
        return try {
            val type = object : TypeToken<List<NetworkSourceProfile>>() {}.type
            gson.fromJson<List<NetworkSourceProfile>>(raw, type).orEmpty()
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveAll(context: Context, list: List<NetworkSourceProfile>) {
        context.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
            .edit().putString(KEY_PROFILES, gson.toJson(list)).apply()
    }

    fun upsert(context: Context, profile: NetworkSourceProfile) {
        val normalized = profile.copy(baseUrl = profile.baseUrl.trim().trimEnd('/'))
        val next = getAll(context).toMutableList()
        val idx = next.indexOfFirst { it.id == normalized.id }
        if (idx >= 0) next[idx] = normalized else next.add(normalized)
        saveAll(context, next)
    }

    fun remove(context: Context, id: String) {
        saveAll(context, getAll(context).filterNot { it.id == id })
    }
}

object NetworkMediaClient {
    private val AUDIO_EXTS = setOf("flac", "wav", "ape", "alac", "dsf", "dff", "mp3", "m4a", "aac", "ogg", "opus", "aiff")
    private val random = SecureRandom()

    private val httpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    suspend fun testConnection(context: Context, profile: NetworkSourceProfile): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanBase = normalizeBaseUrl(profile.baseUrl)
            when (profile.type) {
                NetworkSourceType.SUBSONIC -> {
                    val url = buildSubsonicUrl(cleanBase, profile.username, profile.password, "ping.view")
                    val body = executeGet(url)
                    val root = JSONObject(body).getJSONObject("subsonic-response")
                    if (root.optString("status") != "ok") {
                        val err = root.optJSONObject("error")?.optString("message") ?: "Auth error"
                        throw IllegalStateException(err)
                    }
                    "Subsonic v${root.optString("version", "1.16.1")}"
                }
                NetworkSourceType.JELLYFIN -> {
                    val authed = ensureJellyfinAuth(context, profile.copy(baseUrl = cleanBase))
                    "Jellyfin (${authed.cachedUserId.take(8)}…)"
                }
                NetworkSourceType.WEBDAV -> {
                    val entries = fetchWebDavDirectory(profile.copy(baseUrl = cleanBase), "")
                    "WebDAV (${entries.size} items)"
                }
            }
        }
    }

    suspend fun browseTracks(
        context: Context,
        profile: NetworkSourceProfile,
        query: String = "",
        webDavSubPath: String = ""
    ): Result<List<RemoteAudioEntry>> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanBase = normalizeBaseUrl(profile.baseUrl)
            val normalized = profile.copy(baseUrl = cleanBase)
            when (normalized.type) {
                NetworkSourceType.SUBSONIC -> fetchSubsonicTracks(normalized, query)
                NetworkSourceType.JELLYFIN -> fetchJellyfinTracks(context, normalized, query)
                NetworkSourceType.WEBDAV -> {
                    val list = fetchWebDavDirectory(normalized, webDavSubPath)
                    val q = query.trim().lowercase()
                    if (q.isEmpty()) list
                    else list.filter { it.title.lowercase().contains(q) || it.isDirectory }
                }
            }
        }
    }

    // ── Subsonic / Navidrome ──────────────────────────────────────────────

    fun buildSubsonicUrl(
        baseUrl: String,
        username: String,
        password: String,
        endpoint: String,
        extraParams: Map<String, String> = emptyMap(),
        fixedSalt: String? = null
    ): String {
        val cleanBase = normalizeBaseUrl(baseUrl)
        val salt = fixedSalt ?: generateSalt()
        val token = md5Hex(password + salt)
        val sb = StringBuilder("$cleanBase/rest/$endpoint")
        sb.append("?u=").append(enc(username))
        sb.append("&t=").append(enc(token))
        sb.append("&s=").append(enc(salt))
        sb.append("&v=1.16.1&c=Auralis&f=json")
        for ((k, v) in extraParams) {
            sb.append("&").append(enc(k)).append("=").append(enc(v))
        }
        return sb.toString()
    }

    private fun fetchSubsonicTracks(profile: NetworkSourceProfile, query: String): List<RemoteAudioEntry> {
        if (query.isNotBlank()) {
            val url = buildSubsonicUrl(
                profile.baseUrl, profile.username, profile.password, "search3.view",
                mapOf("query" to query.trim(), "songCount" to "60", "albumCount" to "0", "artistCount" to "0")
            )
            return parseSubsonicSongsJson(executeGet(url), profile)
        }
        val listUrl = buildSubsonicUrl(
            profile.baseUrl, profile.username, profile.password, "getRandomSongs.view",
            mapOf("size" to "60")
        )
        return parseSubsonicSongsJson(executeGet(listUrl), profile)
    }

    fun parseSubsonicSongsJson(jsonText: String, profile: NetworkSourceProfile): List<RemoteAudioEntry> {
        val root = JSONObject(jsonText).optJSONObject("subsonic-response") ?: return emptyList()
        if (root.optString("status") != "ok") return emptyList()
        val songsArray: JSONArray = root.optJSONObject("searchResult3")?.optJSONArray("song")
            ?: root.optJSONObject("randomSongs")?.optJSONArray("song")
            ?: root.optJSONObject("album")?.optJSONArray("song")
            ?: return emptyList()

        val out = ArrayList<RemoteAudioEntry>(songsArray.length())
        for (i in 0 until songsArray.length()) {
            val s = songsArray.optJSONObject(i) ?: continue
            val id = s.optString("id")
            if (id.isBlank()) continue
            val coverId = s.optString("coverArt")
            val streamUrl = buildSubsonicUrl(profile.baseUrl, profile.username, profile.password, "stream.view", mapOf("id" to id))
            val coverUrl = if (coverId.isNotBlank()) {
                buildSubsonicUrl(profile.baseUrl, profile.username, profile.password, "getCoverArt.view", mapOf("id" to coverId, "size" to "512"))
            } else null
            out.add(
                RemoteAudioEntry(
                    id = id,
                    title = s.optString("title").ifBlank { id },
                    artist = s.optString("artist").ifBlank { "Unknown" },
                    album = s.optString("album").ifBlank { "Subsonic" },
                    durationMs = s.optLong("duration", 0L) * 1000L,
                    sizeBytes = s.optLong("size", 0L),
                    bitRateKbps = s.optInt("bitRate", 0),
                    bitDepth = s.optInt("bitDepth", 0),
                    sampleRate = s.optInt("samplingRate", 0),
                    extension = s.optString("suffix", "mp3"),
                    streamUrl = streamUrl,
                    coverUrl = coverUrl
                )
            )
        }
        return out
    }

    // ── Jellyfin / Emby ───────────────────────────────────────────────────

    private fun ensureJellyfinAuth(context: Context, profile: NetworkSourceProfile): NetworkSourceProfile {
        if (profile.cachedToken.isNotBlank() && profile.cachedUserId.isNotBlank()) return profile
        val authHeader = "MediaBrowser Client=\"Auralis\", Device=\"Android\", DeviceId=\"${AuralisDeviceId.getId(context)}\", Version=\"${BuildConfig.VERSION_NAME}\""
        val payload = JSONObject().put("Username", profile.username).put("Pw", profile.password).toString()
        val req = Request.Builder()
            .url("${profile.baseUrl}/Users/AuthenticateByName")
            .header("X-Emby-Authorization", authHeader)
            .header("Content-Type", "application/json")
            .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
            val obj = JSONObject(resp.body?.string().orEmpty())
            val token = obj.optString("AccessToken")
            val userId = obj.optJSONObject("User")?.optString("Id").orEmpty()
            if (token.isBlank() || userId.isBlank()) throw IllegalStateException("Missing Jellyfin token")
            val updated = profile.copy(cachedToken = token, cachedUserId = userId)
            NetworkSourceStore.upsert(context, updated)
            return updated
        }
    }

    private fun fetchJellyfinTracks(context: Context, profile: NetworkSourceProfile, query: String): List<RemoteAudioEntry> {
        val authed = ensureJellyfinAuth(context, profile)
        val sb = StringBuilder("${authed.baseUrl}/Users/${enc(authed.cachedUserId)}/Items")
        sb.append("?IncludeItemTypes=Audio&Recursive=true&Fields=MediaSources,RunTimeTicks&SortBy=DateCreated&SortOrder=Descending&Limit=80")
        if (query.isNotBlank()) sb.append("&SearchTerm=").append(enc(query.trim()))
        val headers = mapOf("X-Emby-Token" to authed.cachedToken)
        NetworkAuthRegistry.register(authed.baseUrl, headers)
        val req = Request.Builder().url(sb.toString()).header("X-Emby-Token", authed.cachedToken).get().build()
        httpClient.newCall(req).execute().use { resp ->
            if (resp.code == 401) {
                val refreshed = ensureJellyfinAuth(context, authed.copy(cachedToken = "", cachedUserId = ""))
                return fetchJellyfinTracks(context, refreshed, query)
            }
            if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
            return parseJellyfinItemsJson(resp.body?.string().orEmpty(), authed)
        }
    }

    fun parseJellyfinItemsJson(jsonText: String, profile: NetworkSourceProfile): List<RemoteAudioEntry> {
        val items = JSONObject(jsonText).optJSONArray("Items") ?: return emptyList()
        val out = ArrayList<RemoteAudioEntry>(items.length())
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            val id = item.optString("Id")
            if (id.isBlank()) continue
            val ticks = item.optLong("RunTimeTicks", 0L)
            val durationMs = ticks / 10_000L
            val artistsArr = item.optJSONArray("Artists")
            val artist = (artistsArr?.optString(0)?.takeIf { it.isNotBlank() } ?: item.optString("AlbumArtist")).ifBlank { "Unknown" }
            val album = item.optString("Album").ifBlank { "Jellyfin" }
            val mediaSource = item.optJSONArray("MediaSources")?.optJSONObject(0)
            val size = mediaSource?.optLong("Size", 0L) ?: 0L
            val bitrateBps = mediaSource?.optInt("Bitrate", 0) ?: 0
            val container = mediaSource?.optString("Container", "flac") ?: "flac"
            var sampleRate = 0
            var bitDepth = 0
            val streams = mediaSource?.optJSONArray("MediaStreams")
            if (streams != null) {
                for (j in 0 until streams.length()) {
                    val st = streams.optJSONObject(j) ?: continue
                    if (st.optString("Type").equals("Audio", ignoreCase = true)) {
                        sampleRate = st.optInt("SampleRate", 0)
                        bitDepth = st.optInt("BitDepth", 0)
                        break
                    }
                }
            }
            val streamUrl = "${profile.baseUrl}/Audio/$id/stream?static=true&api_key=${enc(profile.cachedToken)}"
            val albumId = item.optString("AlbumId").ifBlank { id }
            val coverUrl = "${profile.baseUrl}/Items/$albumId/Images/Primary?maxWidth=512&api_key=${enc(profile.cachedToken)}"
            out.add(
                RemoteAudioEntry(
                    id = id,
                    title = item.optString("Name").ifBlank { id },
                    artist = artist,
                    album = album,
                    durationMs = durationMs,
                    sizeBytes = size,
                    bitRateKbps = bitrateBps / 1000,
                    bitDepth = bitDepth,
                    sampleRate = sampleRate,
                    extension = container,
                    streamUrl = streamUrl,
                    coverUrl = coverUrl,
                    authHeaders = mapOf("X-Emby-Token" to profile.cachedToken)
                )
            )
        }
        return out
    }

    // ── WebDAV (PROPFIND) ─────────────────────────────────────────────────

    private fun fetchWebDavDirectory(profile: NetworkSourceProfile, subPath: String): List<RemoteAudioEntry> {
        val cleanSub = subPath.trim('/')
        val targetUrl = if (cleanSub.isEmpty()) "${profile.baseUrl}/" else "${profile.baseUrl}/$cleanSub/"
        val authHeaders = buildBasicAuthHeader(profile.username, profile.password)
        if (authHeaders.isNotEmpty()) NetworkAuthRegistry.register(profile.baseUrl, authHeaders)

        val propfindBody = """
            <?xml version="1.0" encoding="utf-8" ?>
            <D:propfind xmlns:D="DAV:">
              <D:prop>
                <D:resourcetype/>
                <D:getcontentlength/>
                <D:displayname/>
              </D:prop>
            </D:propfind>
        """.trimIndent()
        val reqBuilder = Request.Builder()
            .url(targetUrl)
            .header("Depth", "1")
            .method("PROPFIND", propfindBody.toRequestBody("application/xml; charset=utf-8".toMediaType()))
        authHeaders.forEach { (k, v) -> reqBuilder.header(k, v) }
        httpClient.newCall(reqBuilder.build()).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
            return parseWebDavPropfindXml(resp.body?.string().orEmpty(), targetUrl, authHeaders)
        }
    }

    fun parseWebDavPropfindXml(
        xmlText: String,
        requestUrl: String,
        authHeaders: Map<String, String> = emptyMap()
    ): List<RemoteAudioEntry> {
        val factory = XmlPullParserFactory.newInstance().apply { isNamespaceAware = true }
        val parser = factory.newPullParser().apply { setInput(StringReader(xmlText)) }

        val parsedUri = Uri.parse(requestUrl)
        val origin = "${parsedUri.scheme}://${parsedUri.authority}"
        val basePath = (parsedUri.path ?: "/").trimEnd('/')

        val results = mutableListOf<RemoteAudioEntry>()
        var inResponse = false
        var href = ""
        var displayName = ""
        var contentLength = 0L
        var isCollection = false
        var currentTag = ""

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    currentTag = parser.name.lowercase()
                    when (currentTag) {
                        "response" -> {
                            inResponse = true
                            href = ""
                            displayName = ""
                            contentLength = 0L
                            isCollection = false
                        }
                        "collection" -> if (inResponse) isCollection = true
                    }
                }
                XmlPullParser.TEXT -> {
                    if (inResponse) {
                        val text = parser.text.trim()
                        if (text.isNotEmpty()) {
                            when (currentTag) {
                                "href" -> href = text
                                "displayname" -> displayName = text
                                "getcontentlength" -> contentLength = text.toLongOrNull() ?: 0L
                            }
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    if (parser.name.equals("response", ignoreCase = true) && inResponse) {
                        inResponse = false
                        val fullHref = if (href.startsWith("http", ignoreCase = true)) href else origin + (if (href.startsWith("/")) href else "/$href")
                        val decodedPath = Uri.decode(Uri.parse(fullHref).path ?: "/").trimEnd('/')
                        // 跳过当前目录本身
                        if (decodedPath != basePath && href.isNotBlank()) {
                            val itemName = displayName.ifBlank { decodedPath.substringAfterLast('/') }.ifBlank { "item" }
                            if (isCollection) {
                                val nextRel = decodedPath.trimStart('/')
                                results.add(
                                    RemoteAudioEntry(
                                        id = fullHref,
                                        title = itemName,
                                        artist = "Folder",
                                        album = "WebDAV",
                                        durationMs = 0L,
                                        sizeBytes = 0L,
                                        bitRateKbps = 0,
                                        bitDepth = 0,
                                        sampleRate = 0,
                                        extension = "dir",
                                        streamUrl = fullHref,
                                        isDirectory = true,
                                        directorySubPath = nextRel,
                                        authHeaders = authHeaders
                                    )
                                )
                            } else {
                                val ext = itemName.substringAfterLast('.', "").lowercase()
                                if (ext in AUDIO_EXTS) {
                                    results.add(
                                        RemoteAudioEntry(
                                            id = fullHref,
                                            title = itemName.substringBeforeLast('.'),
                                            artist = "WebDAV",
                                            album = basePath.substringAfterLast('/').ifBlank { "Root" },
                                            durationMs = 0L,
                                            sizeBytes = contentLength,
                                            bitRateKbps = 0,
                                            bitDepth = 0,
                                            sampleRate = 0,
                                            extension = ext,
                                            streamUrl = fullHref,
                                            isDirectory = false,
                                            authHeaders = authHeaders
                                        )
                                    )
                                }
                            }
                        }
                    }
                    currentTag = ""
                }
            }
            event = parser.next()
        }
        return results.sortedWith(compareByDescending<RemoteAudioEntry> { it.isDirectory }.thenBy { it.title.lowercase() })
    }

    private fun buildBasicAuthHeader(username: String, password: String): Map<String, String> {
        if (username.isBlank() && password.isBlank()) return emptyMap()
        val encoded = Base64.encodeToString("$username:$password".toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        return mapOf("Authorization" to "Basic $encoded")
    }

    private fun executeGet(url: String): String {
        val req = Request.Builder().url(url).get().build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
            return resp.body?.string().orEmpty()
        }
    }

    private fun normalizeBaseUrl(raw: String): String {
        val trimmed = raw.trim().trimEnd('/')
        return if (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) {
            trimmed
        } else {
            "http://$trimmed"
        }
    }

    private fun enc(v: String): String = URLEncoder.encode(v, "UTF-8")

    private fun generateSalt(): String {
        val bytes = ByteArray(6)
        random.nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    fun md5Hex(input: String): String {
        val md = MessageDigest.getInstance("MD5")
        return md.digest(input.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }
}
