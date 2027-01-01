package com.auralis.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.automirrored.filled.VolumeDown
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Headset
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.NorthEast
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SouthWest
import androidx.compose.material.icons.outlined.Headset
import androidx.compose.material.icons.rounded.FormatListNumbered
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.zIndex
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/** Live playback snapshot exposed by `GET /auralis/remote/status` (pure org.json, R8-safe). */
data class RemotePlaybackStatus(
    val deviceName: String = "",
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val fileName: String = "",
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val volumePct: Int = 50,
    val volumeStep: Int = -1,
    val volumeMaxStep: Int = 15,
    val shuffleMode: Boolean = false,
    val repeatMode: Int = 0,
    val queueIndex: Int = 0,
    val queueSize: Int = 0,
    val coverKey: String = "",
    val streamAvailable: Boolean = false,
    val streamKey: String = "",
    val format: String = "",
    val sampleRate: Int = 0,
    val bitDepth: Int = 0,
    val bitRate: Long = 0L,
    val channels: Int = 2
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("deviceName", deviceName)
        put("title", title)
        put("artist", artist)
        put("album", album)
        put("fileName", fileName)
        put("isPlaying", isPlaying)
        put("positionMs", positionMs)
        put("durationMs", durationMs)
        put("volumePct", volumePct)
        if (volumeStep >= 0) put("volumeStep", volumeStep)
        if (volumeMaxStep > 0) put("volumeMaxStep", volumeMaxStep)
        if (shuffleMode) put("shuffleMode", true)
        if (repeatMode != 0) put("repeatMode", repeatMode)
        put("queueIndex", queueIndex)
        put("queueSize", queueSize)
        if (coverKey.isNotBlank()) put("coverKey", coverKey)
        if (streamAvailable) put("streamAvailable", true)
        if (streamKey.isNotBlank()) put("streamKey", streamKey)
        if (format.isNotBlank()) put("format", format)
        if (sampleRate > 0) put("sampleRate", sampleRate)
        if (bitDepth > 0) put("bitDepth", bitDepth)
        if (bitRate > 0L) put("bitRate", bitRate)
        if (channels > 0 && channels != 2) put("channels", channels)
    }

    companion object {
        fun fromJson(o: JSONObject): RemotePlaybackStatus {
            val maxStep = o.optInt("volumeMaxStep", 15).coerceAtLeast(1)
            val pct = o.optInt("volumePct", 50).coerceIn(0, 100)
            val rawStep = o.optInt("volumeStep", -1)
            val resolvedStep = if (rawStep >= 0) rawStep.coerceIn(0, maxStep) else -1
            return RemotePlaybackStatus(
                deviceName = o.optString("deviceName"),
                title = o.optString("title"),
                artist = o.optString("artist"),
                album = o.optString("album"),
                fileName = o.optString("fileName"),
                isPlaying = o.optBoolean("isPlaying", false),
                positionMs = o.optLong("positionMs", 0L).coerceAtLeast(0L),
                durationMs = o.optLong("durationMs", 0L).coerceAtLeast(0L),
                volumePct = pct,
                volumeStep = resolvedStep,
                volumeMaxStep = maxStep,
                shuffleMode = o.optBoolean("shuffleMode", false),
                repeatMode = o.optInt("repeatMode", 0).coerceIn(0, 2),
                queueIndex = o.optInt("queueIndex", 0),
                queueSize = o.optInt("queueSize", 0),
                coverKey = o.optString("coverKey"),
                streamAvailable = o.optBoolean("streamAvailable", false),
                streamKey = o.optString("streamKey"),
                format = o.optString("format"),
                sampleRate = o.optInt("sampleRate", 0).coerceAtLeast(0),
                bitDepth = o.optInt("bitDepth", 0).coerceAtLeast(0),
                bitRate = o.optLong("bitRate", 0L).coerceAtLeast(0L),
                channels = o.optInt("channels", 2).coerceAtLeast(1)
            )
        }
    }
}

/** Single track item used by Remote Queue, Remote Library Browser, and Full-Queue Handoff (pure org.json, R8-safe). */
data class RemoteTrackItem(
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val fileName: String = "",
    val durationMs: Long = 0L,
    val streamKey: String = "",
    val streamUrl: String = "",
    val coverUrl: String = "",
    val format: String = "",
    val sampleRate: Int = 0,
    val bitDepth: Int = 0,
    val bitRate: Long = 0L,
    val channels: Int = 2,
    val queueIndex: Int = -1
) {
    fun toJson(): JSONObject = JSONObject().apply {
        if (title.isNotBlank()) put("title", title)
        if (artist.isNotBlank()) put("artist", artist)
        if (album.isNotBlank()) put("album", album)
        if (fileName.isNotBlank()) put("fileName", fileName)
        if (durationMs > 0L) put("durationMs", durationMs)
        if (streamKey.isNotBlank()) put("streamKey", streamKey)
        if (streamUrl.isNotBlank()) put("streamUrl", streamUrl)
        if (coverUrl.isNotBlank()) put("coverUrl", coverUrl)
        if (format.isNotBlank()) put("format", format)
        if (sampleRate > 0) put("sampleRate", sampleRate)
        if (bitDepth > 0) put("bitDepth", bitDepth)
        if (bitRate > 0L) put("bitRate", bitRate)
        if (channels > 0 && channels != 2) put("channels", channels)
        if (queueIndex >= 0) put("queueIndex", queueIndex)
    }

    companion object {
        fun fromJson(o: JSONObject): RemoteTrackItem = RemoteTrackItem(
            title = o.optString("title"),
            artist = o.optString("artist"),
            album = o.optString("album"),
            fileName = o.optString("fileName"),
            durationMs = o.optLong("durationMs", 0L).coerceAtLeast(0L),
            streamKey = o.optString("streamKey"),
            streamUrl = o.optString("streamUrl"),
            coverUrl = o.optString("coverUrl"),
            format = o.optString("format"),
            sampleRate = o.optInt("sampleRate", 0).coerceAtLeast(0),
            bitDepth = o.optInt("bitDepth", 0).coerceAtLeast(0),
            bitRate = o.optLong("bitRate", 0L).coerceAtLeast(0L),
            channels = o.optInt("channels", 2).coerceAtLeast(1),
            queueIndex = o.optInt("queueIndex", -1)
        )
    }
}

data class RemoteQueueSnapshot(
    val currentIndex: Int = 0,
    val totalSize: Int = 0,
    val items: List<RemoteTrackItem> = emptyList()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("currentIndex", currentIndex)
        put("totalSize", totalSize)
        val arr = JSONArray()
        items.forEach { arr.put(it.toJson()) }
        put("items", arr)
    }

    companion object {
        fun fromJson(o: JSONObject): RemoteQueueSnapshot {
            val arr = o.optJSONArray("items")
            val list = if (arr != null) {
                (0 until arr.length()).mapNotNull { i ->
                    arr.optJSONObject(i)?.let { RemoteTrackItem.fromJson(it) }
                }
            } else emptyList()
            return RemoteQueueSnapshot(
                currentIndex = o.optInt("currentIndex", 0),
                totalSize = o.optInt("totalSize", list.size),
                items = list
            )
        }
    }
}

data class RemoteLibraryPage(
    val totalCount: Int = 0,
    val items: List<RemoteTrackItem> = emptyList()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("totalCount", totalCount)
        val arr = JSONArray()
        items.forEach { arr.put(it.toJson()) }
        put("items", arr)
    }

    companion object {
        fun fromJson(o: JSONObject): RemoteLibraryPage {
            val arr = o.optJSONArray("items")
            val list = if (arr != null) {
                (0 until arr.length()).mapNotNull { i ->
                    arr.optJSONObject(i)?.let { RemoteTrackItem.fromJson(it) }
                }
            } else emptyList()
            return RemoteLibraryPage(
                totalCount = o.optInt("totalCount", list.size),
                items = list
            )
        }
    }
}

/** Command payload sent to `POST /auralis/remote/command` (pure org.json, R8-safe). */
data class RemoteCommandRequest(
    val action: String, // play_pause, play, pause, next, prev, seek, volume, volume_step, toggle_shuffle, cycle_repeat, jump_index, remove_queue, play_library_track, handoff, handoff_queue
    val positionMs: Long = 0L,
    val volumePct: Int = -1,
    val volumeStep: Int = -1,
    val queueIndex: Int = -1,
    val playNext: Boolean = false,
    val streamKey: String = "",
    val fileName: String = "",
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val durationMs: Long = 0L,
    val streamUrl: String = "",
    val coverUrl: String = "",
    val format: String = "",
    val sampleRate: Int = 0,
    val bitDepth: Int = 0,
    val bitRate: Long = 0L,
    val channels: Int = 2,
    val items: List<RemoteTrackItem> = emptyList(),
    val startIndex: Int = 0
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("action", action)
        if (positionMs > 0L) put("positionMs", positionMs)
        if (volumePct in 0..100) put("volumePct", volumePct)
        if (volumeStep >= 0) put("volumeStep", volumeStep)
        if (queueIndex >= 0) put("queueIndex", queueIndex)
        if (playNext) put("playNext", true)
        if (streamKey.isNotBlank()) put("streamKey", streamKey)
        if (fileName.isNotBlank()) put("fileName", fileName)
        if (title.isNotBlank()) put("title", title)
        if (artist.isNotBlank()) put("artist", artist)
        if (album.isNotBlank()) put("album", album)
        if (durationMs > 0L) put("durationMs", durationMs)
        if (streamUrl.isNotBlank()) put("streamUrl", streamUrl)
        if (coverUrl.isNotBlank()) put("coverUrl", coverUrl)
        if (format.isNotBlank()) put("format", format)
        if (sampleRate > 0) put("sampleRate", sampleRate)
        if (bitDepth > 0) put("bitDepth", bitDepth)
        if (bitRate > 0L) put("bitRate", bitRate)
        if (channels > 0 && channels != 2) put("channels", channels)
        if (items.isNotEmpty()) {
            val arr = JSONArray()
            items.forEach { arr.put(it.toJson()) }
            put("items", arr)
            put("startIndex", startIndex)
        }
    }

    companion object {
        fun fromJson(o: JSONObject): RemoteCommandRequest {
            val arr = o.optJSONArray("items")
            val parsedItems = if (arr != null) {
                (0 until arr.length()).mapNotNull { i ->
                    arr.optJSONObject(i)?.let { RemoteTrackItem.fromJson(it) }
                }
            } else emptyList()
            return RemoteCommandRequest(
                action = o.optString("action").trim().lowercase(Locale.ROOT),
                positionMs = o.optLong("positionMs", 0L).coerceAtLeast(0L),
                volumePct = o.optInt("volumePct", -1),
                volumeStep = o.optInt("volumeStep", -1),
                queueIndex = o.optInt("queueIndex", -1),
                playNext = o.optBoolean("playNext", false),
                streamKey = o.optString("streamKey"),
                fileName = o.optString("fileName"),
                title = o.optString("title"),
                artist = o.optString("artist"),
                album = o.optString("album"),
                durationMs = o.optLong("durationMs", 0L).coerceAtLeast(0L),
                streamUrl = o.optString("streamUrl"),
                coverUrl = o.optString("coverUrl"),
                format = o.optString("format"),
                sampleRate = o.optInt("sampleRate", 0).coerceAtLeast(0),
                bitDepth = o.optInt("bitDepth", 0).coerceAtLeast(0),
                bitRate = o.optLong("bitRate", 0L).coerceAtLeast(0L),
                channels = o.optInt("channels", 2).coerceAtLeast(1),
                items = parsedItems,
                startIndex = o.optInt("startIndex", 0).coerceAtLeast(0)
            )
        }
    }
}

/**
 * In-memory metadata registry for LAN-streamed handoff tracks (keyed by immutable per-track streamUrl).
 * Ensures FullScreenPlayer, SongDetails, CoverArtCache, and re-handoff always have authentic format/bitDepth/sampleRate/coverUrl!
 */
data class RemoteStreamMeta(
    val streamUrl: String,
    val title: String,
    val artist: String,
    val album: String,
    val fileName: String,
    val durationMs: Long,
    val format: String,
    val sampleRate: Int,
    val bitDepth: Int,
    val bitRate: Long,
    val channels: Int,
    val coverUrl: String
)

object AuralisRemoteStreamRegistry {
    private val map = ConcurrentHashMap<String, RemoteStreamMeta>()

    fun put(meta: RemoteStreamMeta) {
        if (meta.streamUrl.isBlank()) return
        if (map.size > 32) map.clear()
        map[meta.streamUrl] = meta
    }

    fun get(mediaId: String): RemoteStreamMeta? =
        if (mediaId.isBlank()) null else map[mediaId]
}

enum class HandoffOutcome {
    SUCCESS,
    NO_TRACK_LOADED,
    PEER_UNREACHABLE,
    PEER_REJECTED
}

/**
 * Zero-server LAN remote control client (AURALIS Connect).
 * - Resolves fresh live host from [NsdHelper.currentDevice] before every call
 * - Prefers LAN IPv4 over flaky global IPv6 and fails over across [DiscoveredDevice.altHosts]
 * - Binds sockets to Wi-Fi via [LanNet.clientFor] so active 4G/5G cellular data never breaks LAN control
 */
object AuralisRemoteClient {
    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    private val pollClient = OkHttpClient.Builder()
        .connectTimeout(1500, TimeUnit.MILLISECONDS)
        .readTimeout(2500, TimeUnit.MILLISECONDS)
        .writeTimeout(2500, TimeUnit.MILLISECONDS)
        .build()

    private val commandClient = OkHttpClient.Builder()
        .connectTimeout(2500, TimeUnit.MILLISECONDS)
        .readTimeout(7000, TimeUnit.MILLISECONDS)
        .writeTimeout(4000, TimeUnit.MILLISECONDS)
        .build()

    private fun clientFor(context: Context?, base: OkHttpClient, host: String): OkHttpClient =
        if (context != null) LanNet.clientFor(context, base, host) else base

    /** Build ordered candidate hosts for a peer: live host + altHosts, with LAN IPv4 prioritized over IPv6. */
    private fun candidateHosts(device: DiscoveredDevice): List<String> {
        val fresh = NsdHelper.currentDevice(device.deviceId) ?: device
        val all = (listOf(fresh.host) + fresh.altHosts)
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
        val ipv4 = all.filter { !it.contains(':') }
        val ipv6 = all.filter { it.contains(':') }
        return ipv4 + ipv6
    }

    private fun bestHostForUrl(device: DiscoveredDevice): String =
        candidateHosts(device).firstOrNull() ?: device.host

    suspend fun fetchStatus(device: DiscoveredDevice, context: Context? = null): RemotePlaybackStatus? =
        withContext(Dispatchers.IO) {
            if (AuralisCloudRelay.isCloudDevice(device)) {
                return@withContext AuralisCloudRelay.fetchStatus(device.deviceId)
            }
            val fresh = NsdHelper.currentDevice(device.deviceId) ?: device
            if (fresh.authToken.isBlank()) return@withContext null
            for (host in candidateHosts(fresh)) {
                val res = runCatching {
                    val url = NsdHelper.peerUrl(host, fresh.port, "auralis", "remote", "status")
                    val req = Request.Builder()
                        .url(url)
                        .header(AuralisServer.HEADER_TOKEN, fresh.authToken)
                        .get()
                        .build()
                    clientFor(context, pollClient, host).newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) return@use null
                        val raw = resp.body?.string() ?: return@use null
                        RemotePlaybackStatus.fromJson(JSONObject(raw))
                    }
                }.getOrNull()
                if (res != null) return@withContext res
            }
            null
        }

    suspend fun fetchCover(device: DiscoveredDevice, streamKey: String = "", context: Context? = null): ImageBitmap? =
        withContext(Dispatchers.IO) {
            if (AuralisCloudRelay.isCloudDevice(device)) {
                return@withContext AuralisCloudRelay.fetchCover(device.deviceId, streamKey)
            }
            val fresh = NsdHelper.currentDevice(device.deviceId) ?: device
            if (fresh.authToken.isBlank()) return@withContext null
            for (host in candidateHosts(fresh)) {
                val img = runCatching {
                    val url = if (streamKey.isNotBlank()) {
                        NsdHelper.peerUrl(host, fresh.port, "auralis", "remote", "cover", streamKey)
                    } else {
                        NsdHelper.peerUrl(host, fresh.port, "auralis", "remote", "cover")
                    }
                    val req = Request.Builder()
                        .url(url)
                        .header(AuralisServer.HEADER_TOKEN, fresh.authToken)
                        .get()
                        .build()
                    clientFor(context, pollClient, host).newCall(req).execute().use { resp ->
                        if (resp.code != 200) return@use null
                        val bytes = resp.body?.bytes() ?: return@use null
                        if (bytes.isEmpty()) return@use null
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                    }
                }.getOrNull()
                if (img != null) return@withContext img
            }
            null
        }

    suspend fun fetchCoverBitmapByUrl(context: Context?, coverUrl: String): Bitmap? =
        withContext(Dispatchers.IO) {
            if (!coverUrl.startsWith("http://") && !coverUrl.startsWith("https://")) return@withContext null
            runCatching {
                val parsed = okhttp3.HttpUrl.Builder()
                    .scheme(if (coverUrl.startsWith("https://")) "https" else "http")
                    .host("127.0.0.1")
                    .build()
                val req = Request.Builder().url(coverUrl).get().build()
                val host = req.url.host.ifBlank { parsed.host }
                clientFor(context, pollClient, host).newCall(req).execute().use { resp ->
                    if (resp.code != 200) return@use null
                    val bytes = resp.body?.bytes() ?: return@use null
                    if (bytes.isEmpty()) return@use null
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                }
            }.getOrNull()
        }

    suspend fun sendCommand(
        device: DiscoveredDevice,
        command: RemoteCommandRequest,
        context: Context? = null
    ): Boolean = withContext(Dispatchers.IO) {
        if (AuralisCloudRelay.isCloudDevice(device)) {
            return@withContext AuralisCloudRelay.sendCommand(device.deviceId, command)
        }
        val fresh = NsdHelper.currentDevice(device.deviceId) ?: device
        if (fresh.authToken.isBlank()) return@withContext false
        val bodyJson = command.toJson().toString()
        for (host in candidateHosts(fresh)) {
            val outcome = runCatching {
                val url = NsdHelper.peerUrl(host, fresh.port, "auralis", "remote", "command")
                val req = Request.Builder()
                    .url(url)
                    .header(AuralisServer.HEADER_TOKEN, fresh.authToken)
                    .post(bodyJson.toRequestBody(JSON_MEDIA))
                    .build()
                clientFor(context, commandClient, host).newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    val raw = resp.body?.string().orEmpty()
                    runCatching { JSONObject(raw).optBoolean("ok", true) }.getOrDefault(true)
                }
            }.getOrNull()
            if (outcome != null) return@withContext outcome
        }
        false
    }

    /** Ensure PlaybackService is booted even on cold launch before user has played anything locally. */
    @androidx.media3.common.util.UnstableApi
    private suspend fun ensureLocalPlaybackService(context: Context): PlaybackService? {
        PlaybackService.instance?.let { return it }
        runCatching {
            val intent = android.content.Intent(context.applicationContext, PlaybackService::class.java)
            context.applicationContext.startService(intent)
        }
        repeat(20) {
            PlaybackService.instance?.let { return it }
            delay(100L)
        }
        return PlaybackService.instance
    }

    /** Fetch peer's current playback queue (`GET /auralis/remote/queue`). */
    suspend fun fetchRemoteQueue(device: DiscoveredDevice, context: Context? = null): RemoteQueueSnapshot? =
        withContext(Dispatchers.IO) {
            if (AuralisCloudRelay.isCloudDevice(device)) {
                return@withContext AuralisCloudRelay.fetchQueue(device.deviceId)
            }
            val fresh = NsdHelper.currentDevice(device.deviceId) ?: device
            if (fresh.authToken.isBlank()) return@withContext null
            for (host in candidateHosts(fresh)) {
                val res = runCatching {
                    val url = NsdHelper.peerUrl(host, fresh.port, "auralis", "remote", "queue")
                    val req = Request.Builder()
                        .url(url)
                        .header(AuralisServer.HEADER_TOKEN, fresh.authToken)
                        .get()
                        .build()
                    clientFor(context, commandClient, host).newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) return@use null
                        val raw = resp.body?.string() ?: return@use null
                        RemoteQueueSnapshot.fromJson(JSONObject(raw))
                    }
                }.getOrNull()
                if (res != null) return@withContext res
            }
            null
        }

    /** Browse or search peer's music library (`GET /auralis/remote/library?q=...&sort=...&asc=...`). */
    suspend fun searchRemoteLibrary(
        device: DiscoveredDevice,
        query: String = "",
        sort: String = "title",
        asc: Boolean = true,
        limit: Int = 60,
        offset: Int = 0,
        context: Context? = null
    ): RemoteLibraryPage? = withContext(Dispatchers.IO) {
        if (AuralisCloudRelay.isCloudDevice(device)) {
            return@withContext AuralisCloudRelay.searchLibrary(
                peerDeviceId = device.deviceId,
                query = query,
                sort = sort,
                asc = asc,
                limit = limit,
                offset = offset
            )
        }
        val fresh = NsdHelper.currentDevice(device.deviceId) ?: device
        if (fresh.authToken.isBlank()) return@withContext null
        for (host in candidateHosts(fresh)) {
            val res = runCatching {
                val url = NsdHelper.peerUrl(host, fresh.port, "auralis", "remote", "library")
                    .newBuilder()
                    .addQueryParameter("q", query)
                    .addQueryParameter("sort", sort)
                    .addQueryParameter("asc", asc.toString())
                    .addQueryParameter("limit", limit.toString())
                    .addQueryParameter("offset", offset.toString())
                    .build()
                val req = Request.Builder()
                    .url(url)
                    .header(AuralisServer.HEADER_TOKEN, fresh.authToken)
                    .get()
                    .build()
                clientFor(context, commandClient, host).newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    val raw = resp.body?.string() ?: return@use null
                    RemoteLibraryPage.fromJson(JSONObject(raw))
                }
            }.getOrNull()
            if (res != null) return@withContext res
        }
        null
    }

    /** Stream any track chosen from the peer's library directly on THIS device without transferring files. */
    @androidx.media3.common.util.UnstableApi
    suspend fun streamPeerTrackLocally(
        context: Context,
        device: DiscoveredDevice,
        item: RemoteTrackItem
    ): HandoffOutcome = withContext(Dispatchers.IO) {
        val svc = ensureLocalPlaybackService(context) ?: return@withContext HandoffOutcome.NO_TRACK_LOADED
        val fresh = NsdHelper.currentDevice(device.deviceId) ?: device
        val host = bestHostForUrl(fresh)
        val key = item.streamKey
        val streamUrl = if (key.isNotBlank() && host.isNotBlank() && fresh.authToken.isNotBlank()) {
            NsdHelper.peerUrl(host, fresh.port, "auralis", "remote", "stream", key)
                .newBuilder().addQueryParameter("token", fresh.authToken).build().toString()
        } else item.streamUrl
        val coverUrl = if (key.isNotBlank() && host.isNotBlank() && fresh.authToken.isNotBlank()) {
            NsdHelper.peerUrl(host, fresh.port, "auralis", "remote", "cover", key)
                .newBuilder().addQueryParameter("token", fresh.authToken).build().toString()
        } else item.coverUrl

        val ok = svc.executeRemoteCommand(
            RemoteCommandRequest(
                action = "handoff",
                positionMs = 0L,
                fileName = item.fileName,
                title = item.title,
                artist = item.artist,
                album = item.album,
                durationMs = item.durationMs,
                streamUrl = streamUrl,
                coverUrl = coverUrl,
                format = item.format,
                sampleRate = item.sampleRate,
                bitDepth = item.bitDepth,
                bitRate = item.bitRate,
                channels = item.channels
            )
        )
        if (ok) HandoffOutcome.SUCCESS else HandoffOutcome.PEER_REJECTED
    }

    /** Push a chosen local track from THIS device's library directly to the LAN peer (Play Now or Play Next, with lossless LAN stream fallback). */
    @androidx.media3.common.util.UnstableApi
    suspend fun pushLocalTrackToRemote(
        context: Context,
        device: DiscoveredDevice,
        song: Song,
        playNext: Boolean = false
    ): Boolean = withContext(Dispatchers.IO) {
        if (AuralisCloudRelay.isCloudDevice(device)) return@withContext false
        val freshPeer = NsdHelper.currentDevice(device.deviceId) ?: device
        val targetHost = bestHostForUrl(freshPeer)
        val lanIp = LanNet.bestLocalIpv4For(targetHost).orEmpty()
        val myToken = AuralisServer.getLanToken(context)
        if (lanIp.isNotBlank()) AuralisServer.ensureStarted(context)

        val physicalPath = CueSheetParser.sourcePath(song.data)
        val isLocalFile = !physicalPath.startsWith("http://", ignoreCase = true) &&
            !physicalPath.startsWith("https://", ignoreCase = true)
        val streamKey = if (isLocalFile && lanIp.isNotBlank()) AuralisServer.pinRemoteTrack(context, physicalPath) else ""
        val streamUrl = if (streamKey.isNotBlank() && lanIp.isNotBlank() && myToken.isNotBlank()) {
            "http://$lanIp:${AuralisServer.PORT}/auralis/remote/stream/$streamKey?token=$myToken"
        } else ""
        val coverUrl = if (streamKey.isNotBlank() && lanIp.isNotBlank() && myToken.isNotBlank()) {
            "http://$lanIp:${AuralisServer.PORT}/auralis/remote/cover/$streamKey?token=$myToken"
        } else ""
        val quick = AudioCache.quickSpec(song)
        val cmd = RemoteCommandRequest(
            action = "play_library_track",
            fileName = DriveSyncManager.LocalSongResolver.extractFileName(song.data),
            title = song.title,
            artist = song.artist,
            album = song.album,
            durationMs = song.duration,
            streamUrl = streamUrl,
            coverUrl = coverUrl,
            format = java.io.File(physicalPath).extension.lowercase(),
            sampleRate = if (song.samplingRate > 0) song.samplingRate else quick.sampleRate,
            bitDepth = if (song.bitDepth > 0) song.bitDepth else quick.bitDepth,
            bitRate = quick.bitRate,
            channels = quick.channels.coerceAtLeast(1),
            playNext = playNext
        )
        sendCommand(freshPeer, cmd, context)
    }

    /** Push THIS device's ENTIRE active queue (up to 50 tracks) to the remote peer so playback continues seamlessly after track 1! */
    @androidx.media3.common.util.UnstableApi
    suspend fun pushCurrentTrackToRemote(context: Context, device: DiscoveredDevice): HandoffOutcome =
        withContext(Dispatchers.IO) {
            val svc = PlaybackService.instance ?: return@withContext HandoffOutcome.NO_TRACK_LOADED
            val local = svc.getRemotePlaybackStatus()
            if (local.title.isBlank() && local.fileName.isBlank()) return@withContext HandoffOutcome.NO_TRACK_LOADED

            val isCloud = AuralisCloudRelay.isCloudDevice(device)
            val freshPeer = if (isCloud) device else (NsdHelper.currentDevice(device.deviceId) ?: device)
            val targetHost = if (isCloud) "" else bestHostForUrl(freshPeer)
            val lanIp = if (isCloud) "" else LanNet.bestLocalIpv4For(targetHost).orEmpty()
            val myToken = if (isCloud) "" else AuralisServer.getLanToken(context)
            if (!isCloud && lanIp.isNotBlank()) AuralisServer.ensureStarted(context)

            val qSnap = svc.getRemoteQueueSnapshot(maxItems = 50)
            if (qSnap.items.isNotEmpty()) {
                val enrichedItems = qSnap.items.map { item ->
                    val sUrl = when {
                        item.streamKey.isNotBlank() && lanIp.isNotBlank() && myToken.isNotBlank() ->
                            "http://$lanIp:${AuralisServer.PORT}/auralis/remote/stream/${item.streamKey}?token=$myToken"
                        else -> item.streamUrl
                    }
                    val cUrl = when {
                        item.streamKey.isNotBlank() && lanIp.isNotBlank() && myToken.isNotBlank() ->
                            "http://$lanIp:${AuralisServer.PORT}/auralis/remote/cover/${item.streamKey}?token=$myToken"
                        else -> item.coverUrl
                    }
                    item.copy(streamUrl = sUrl, coverUrl = cUrl)
                }
                val startIdx = qSnap.items.indexOfFirst { it.queueIndex == qSnap.currentIndex }.coerceAtLeast(0)
                val queueCmd = RemoteCommandRequest(
                    action = "handoff_queue",
                    positionMs = local.positionMs,
                    items = enrichedItems,
                    startIndex = startIdx
                )
                if (sendCommand(freshPeer, queueCmd, context)) {
                    svc.pauseForExternalCast()
                    return@withContext HandoffOutcome.SUCCESS
                }
            }

            // Backwards-compatible fallback to single-track handoff for older AURALIS peers
            val localPath = svc.currentTrackLocalPath()
            val currentMediaId = svc.currentTrackMediaId()
            val existingRemoteMeta = AuralisRemoteStreamRegistry.get(currentMediaId)

            var streamUrl = ""
            var coverUrl = ""
            if (localPath.isNotBlank() && lanIp.isNotBlank()) {
                val streamKey = AuralisServer.pinRemoteTrack(context, localPath)
                if (streamKey.isNotBlank() && myToken.isNotBlank()) {
                    streamUrl = "http://$lanIp:${AuralisServer.PORT}/auralis/remote/stream/$streamKey?token=$myToken"
                    coverUrl = "http://$lanIp:${AuralisServer.PORT}/auralis/remote/cover/$streamKey?token=$myToken"
                }
            } else if (currentMediaId.startsWith("http://") || currentMediaId.startsWith("https://")) {
                streamUrl = existingRemoteMeta?.streamUrl ?: currentMediaId
                coverUrl = existingRemoteMeta?.coverUrl.orEmpty()
            }

            val cmd = RemoteCommandRequest(
                action = "handoff",
                positionMs = local.positionMs,
                fileName = local.fileName,
                title = local.title,
                artist = local.artist,
                album = local.album,
                durationMs = local.durationMs,
                streamUrl = streamUrl,
                coverUrl = coverUrl,
                format = local.format.ifBlank { existingRemoteMeta?.format.orEmpty() },
                sampleRate = if (local.sampleRate > 0) local.sampleRate else (existingRemoteMeta?.sampleRate ?: 0),
                bitDepth = if (local.bitDepth > 0) local.bitDepth else (existingRemoteMeta?.bitDepth ?: 0),
                bitRate = if (local.bitRate > 0L) local.bitRate else (existingRemoteMeta?.bitRate ?: 0L),
                channels = if (local.channels > 0) local.channels else (existingRemoteMeta?.channels ?: 2)
            )

            val ok = sendCommand(freshPeer, cmd, context)
            if (!ok) {
                val alive = fetchStatus(freshPeer, context) != null
                return@withContext if (alive) HandoffOutcome.PEER_REJECTED else HandoffOutcome.PEER_UNREACHABLE
            }
            svc.pauseForExternalCast()
            HandoffOutcome.SUCCESS
        }

    /** Pull the remote peer's ENTIRE active queue onto THIS device (with single-track fallback for older peers). */
    @androidx.media3.common.util.UnstableApi
    suspend fun pullRemoteTrackToLocal(context: Context, device: DiscoveredDevice): HandoffOutcome =
        withContext(Dispatchers.IO) {
            val svc = ensureLocalPlaybackService(context) ?: return@withContext HandoffOutcome.NO_TRACK_LOADED
            val isCloud = AuralisCloudRelay.isCloudDevice(device)
            val freshPeer = if (isCloud) device else (NsdHelper.currentDevice(device.deviceId) ?: device)
            val remote = fetchStatus(freshPeer, context) ?: return@withContext HandoffOutcome.PEER_UNREACHABLE
            if (remote.title.isBlank() && remote.fileName.isBlank()) return@withContext HandoffOutcome.NO_TRACK_LOADED

            val host = if (isCloud) "" else bestHostForUrl(freshPeer)
            val peerQueue = fetchRemoteQueue(freshPeer, context)
            if (peerQueue != null && peerQueue.items.isNotEmpty()) {
                val resolvedItems = peerQueue.items.map { entry ->
                    val k = entry.streamKey
                    val sUrl = if (!isCloud && k.isNotBlank() && host.isNotBlank() && freshPeer.authToken.isNotBlank()) {
                        NsdHelper.peerUrl(host, freshPeer.port, "auralis", "remote", "stream", k)
                            .newBuilder().addQueryParameter("token", freshPeer.authToken).build().toString()
                    } else ""
                    val cUrl = if (!isCloud && k.isNotBlank() && host.isNotBlank() && freshPeer.authToken.isNotBlank()) {
                        NsdHelper.peerUrl(host, freshPeer.port, "auralis", "remote", "cover", k)
                            .newBuilder().addQueryParameter("token", freshPeer.authToken).build().toString()
                    } else ""
                    entry.copy(streamUrl = sUrl, coverUrl = cUrl)
                }
                val startIdx = peerQueue.items.indexOfFirst { it.queueIndex == peerQueue.currentIndex }.coerceAtLeast(0)
                val okQueue = svc.executeRemoteCommand(
                    RemoteCommandRequest(
                        action = "handoff_queue",
                        positionMs = remote.positionMs,
                        items = resolvedItems,
                        startIndex = startIdx
                    )
                )
                if (okQueue) {
                    sendCommand(freshPeer, RemoteCommandRequest("pause"), context)
                    return@withContext HandoffOutcome.SUCCESS
                }
            }

            val keySeg = remote.streamKey.ifBlank { remote.coverKey }
            val fallbackStreamUrl = if (!isCloud && remote.streamAvailable && host.isNotBlank() && freshPeer.authToken.isNotBlank()) {
                val base = if (keySeg.isNotBlank()) {
                    NsdHelper.peerUrl(host, freshPeer.port, "auralis", "remote", "stream", keySeg)
                } else {
                    NsdHelper.peerUrl(host, freshPeer.port, "auralis", "remote", "stream")
                }
                base.newBuilder().addQueryParameter("token", freshPeer.authToken).build().toString()
            } else ""

            val remoteCoverUrl = if (!isCloud && host.isNotBlank() && freshPeer.authToken.isNotBlank()) {
                val base = if (keySeg.isNotBlank()) {
                    NsdHelper.peerUrl(host, freshPeer.port, "auralis", "remote", "cover", keySeg)
                } else {
                    NsdHelper.peerUrl(host, freshPeer.port, "auralis", "remote", "cover")
                }
                base.newBuilder().addQueryParameter("token", freshPeer.authToken).build().toString()
            } else ""

            val ok = svc.executeRemoteCommand(
                RemoteCommandRequest(
                    action = "handoff",
                    positionMs = remote.positionMs,
                    fileName = remote.fileName,
                    title = remote.title,
                    artist = remote.artist,
                    album = remote.album,
                    durationMs = remote.durationMs,
                    streamUrl = fallbackStreamUrl,
                    coverUrl = remoteCoverUrl,
                    format = remote.format,
                    sampleRate = remote.sampleRate,
                    bitDepth = remote.bitDepth,
                    bitRate = remote.bitRate,
                    channels = remote.channels
                )
            )
            if (!ok) return@withContext HandoffOutcome.PEER_REJECTED
            sendCommand(freshPeer, RemoteCommandRequest("pause"), context)
            HandoffOutcome.SUCCESS
        }
}

private fun formatRemoteTime(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val min = totalSec / 60L
    val sec = totalSec % 60L
    return String.format(Locale.US, "%d:%02d", min, sec)
}

/**
 * Redesigned Flagship Liquid Glass AURALIS Connect LAN Remote Control section:
 * - Concurrent per-peer status polling (1 slow peer never blocks others) + commandEpoch anti-flicker guard
 * - Live playback summaries per device instead of ugly raw IPv6 / IP addresses
 * - Translucent glass remote card with real album cover art, zero overlapping controls
 * - True bidirectional Handoff ("Play on Device" + "Pull Here") with immutable LAN stream fallback
 * - Drag-locked seek & volume sliders so polling never fights user touch
 */
@androidx.media3.common.util.UnstableApi
@Composable
fun AuralisConnectSection(
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val accent = MaterialTheme.colorScheme.primary.ensureReadableOnDark()
    val discovered by NsdHelper.discovered.collectAsState()
    val cloudPeers by AuralisCloudRelay.onlinePeers.collectAsState()
    DisposableEffect(Unit) {
        AuralisCloudRelay.setUiListening(context, true)
        onDispose { AuralisCloudRelay.setUiListening(context, false) }
    }
    val pairedOnline = remember(discovered, cloudPeers) {
        AuralisCloudRelay.mergeOnlinePeers(
            lanPeers = discovered.filter { it.reachable && it.authToken.isNotBlank() },
            cloudPeers = cloudPeers
        )
    }
    var selectedDeviceId by remember { mutableStateOf<String?>(null) }
    val activeDevice = pairedOnline.firstOrNull { it.deviceId == selectedDeviceId }
        ?: pairedOnline.firstOrNull()?.takeIf { pairedOnline.size == 1 && selectedDeviceId == null }

    val peerStatuses = remember { mutableStateMapOf<String, RemotePlaybackStatus>() }
    val peerStatusAtMs = remember { mutableStateMapOf<String, Long>() }
    val peerFailCount = remember { mutableStateMapOf<String, Int>() }
    val peerCovers = remember { mutableStateMapOf<String, Pair<String, ImageBitmap?>>() }
    var seekDragging by remember { mutableStateOf(false) }
    var dragPosMs by remember { mutableLongStateOf(0L) }
    var volDragging by remember { mutableStateOf(false) }
    var dragVolPct by remember { mutableFloatStateOf(50f) }
    var commandEpoch by remember { mutableIntStateOf(0) }
    var handoffBusy by remember { mutableStateOf(false) }
    var refreshTick by remember { mutableIntStateOf(0) }
    var liveClockTick by remember { mutableLongStateOf(android.os.SystemClock.elapsedRealtime()) }

    // Smooth 1-second local clock tick so remote progress bar advances fluidly between polls
    LaunchedEffect(activeDevice?.deviceId) {
        while (isActive) {
            delay(500L)
            liveClockTick = android.os.SystemClock.elapsedRealtime()
        }
    }

    // Concurrent status & cover polling with epoch guard so stale in-flight polls never overwrite optimistic commands
    LaunchedEffect(pairedOnline.map { it.deviceId }, activeDevice?.deviceId, refreshTick) {
        if (pairedOnline.isEmpty()) return@LaunchedEffect
        while (isActive) {
            val epochAtStart = commandEpoch
            coroutineScope {
                pairedOnline.map { dev ->
                    async {
                        val isSelected = activeDevice?.deviceId == dev.deviceId
                        val st = AuralisRemoteClient.fetchStatus(dev, context)
                        if (st == null) {
                            peerFailCount[dev.deviceId] = (peerFailCount[dev.deviceId] ?: 0) + 1
                            return@async
                        }
                        peerFailCount[dev.deviceId] = 0
                        if (epochAtStart != commandEpoch) return@async
                        if (!(isSelected && seekDragging)) {
                            peerStatuses[dev.deviceId] = st
                            peerStatusAtMs[dev.deviceId] = android.os.SystemClock.elapsedRealtime()
                        }
                        if (isSelected && !volDragging) {
                            dragVolPct = st.volumePct.toFloat()
                        }
                        val coverId = st.streamKey.ifBlank { st.coverKey }
                        val cachedCover = peerCovers[dev.deviceId]
                        if (isSelected && coverId.isNotBlank() && (cachedCover?.first != coverId || cachedCover.second == null)) {
                            val bmp = AuralisRemoteClient.fetchCover(dev, st.streamKey, context)
                            if (bmp != null) {
                                peerCovers[dev.deviceId] = coverId to bmp
                            } else if (cachedCover?.first != coverId) {
                                peerCovers[dev.deviceId] = coverId to null
                            }
                        } else if (isSelected && coverId.isBlank()) {
                            peerCovers.remove(dev.deviceId)
                        }
                    }
                }.awaitAll()
            }
            delay(1400L)
        }
    }

    AuralisModalGroup(modifier = modifier.animateContentSize()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Filled.Devices, null, tint = accent, modifier = Modifier.size(18.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.connect_section_title),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = stringResource(R.string.connect_section_subtitle),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (pairedOnline.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(Color(0xFF4ADE80).copy(alpha = 0.16f))
                            .border(0.5.dp, Color(0xFF4ADE80).copy(alpha = 0.40f), CircleShape)
                            .padding(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = "${pairedOnline.size}",
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF4ADE80)
                        )
                    }
                }
                IconButton(
                    onClick = {
                        NsdHelper.startDiscovery(context)
                        scope.launch(Dispatchers.IO) { NsdHelper.scanSubnet(context) }
                        if (AuralisCloudRelay.isConfigured(context)) {
                            AuralisCloudRelay.ensureConnected(context)
                        }
                        refreshTick++
                    },
                    modifier = Modifier.size(28.dp)
                ) {
                    Icon(
                        Icons.Filled.Refresh,
                        contentDescription = stringResource(R.string.action_reset),
                        tint = Color.White.copy(alpha = 0.72f),
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            if (pairedOnline.isEmpty()) {
                Text(
                    text = stringResource(R.string.connect_no_devices_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.80f)
                )
            } else {
                pairedOnline.forEach { dev ->
                    val expanded = activeDevice?.deviceId == dev.deviceId
                    val st = peerStatuses[dev.deviceId]
                    val staleConn = (peerFailCount[dev.deviceId] ?: 0) >= 2
                    val subtitle = when {
                        staleConn -> stringResource(R.string.connect_reconnecting)
                        st != null && st.title.isNotBlank() && st.isPlaying ->
                            stringResource(R.string.connect_status_playing, st.title)
                        st != null && st.title.isNotBlank() ->
                            stringResource(R.string.connect_status_paused, st.title)
                        else ->
                            stringResource(R.string.connect_status_ready)
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (expanded) accent.copy(alpha = 0.14f) else Color.White.copy(alpha = 0.05f))
                            .border(
                                0.6.dp,
                                if (expanded) accent.copy(alpha = 0.44f) else Color.White.copy(alpha = 0.09f),
                                RoundedCornerShape(14.dp)
                            )
                            .clickable {
                                selectedDeviceId = if (expanded) "" else dev.deviceId
                            }
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(if (st?.isPlaying == true) Color(0xFF4ADE80) else accent.copy(alpha = 0.72f))
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            val isCloudPeer = AuralisCloudRelay.isCloudDevice(dev)
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = dev.deviceName,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White.copy(alpha = 0.94f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                if (isCloudPeer) {
                                    Row(
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .background(Color(0xFF38BDF8).copy(alpha = 0.16f))
                                            .border(0.5.dp, Color(0xFF38BDF8).copy(alpha = 0.40f), CircleShape)
                                            .padding(horizontal = 6.dp, vertical = 1.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                                    ) {
                                        Icon(
                                            Icons.Filled.Cloud,
                                            contentDescription = null,
                                            tint = Color(0xFF38BDF8),
                                            modifier = Modifier.size(10.dp)
                                        )
                                        Text(
                                            text = "Cloud",
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = Color(0xFF38BDF8)
                                        )
                                    }
                                }
                            }
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White.copy(alpha = 0.62f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(if (expanded) accent.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.08f))
                                .padding(horizontal = 9.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = stringResource(if (expanded) R.string.connect_controlling else R.string.connect_control_action),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = if (expanded) accent else Color.White.copy(alpha = 0.80f),
                                maxLines = 1
                            )
                        }
                    }

                    if (expanded) {
                        val coverBmp = peerCovers[dev.deviceId]?.second
                        val isCloudPeerDev = AuralisCloudRelay.isCloudDevice(dev)
                        var peerSubTab by remember(dev.deviceId) { mutableIntStateOf(0) } // 0=Remote, 1=Queue, 2=Library
                        var librarySource by remember(dev.deviceId, isCloudPeerDev) { mutableIntStateOf(0) } // 0=Peer, 1=This Device (LAN)
                        var remoteQueue by remember(dev.deviceId) { mutableStateOf<RemoteQueueSnapshot?>(null) }
                        var queueLoading by remember(dev.deviceId) { mutableStateOf(false) }
                        var libraryQuery by remember(dev.deviceId) { mutableStateOf("") }
                        var librarySort by remember(dev.deviceId) { mutableStateOf("title") }
                        var librarySortAsc by remember(dev.deviceId) { mutableStateOf(true) }
                        var showLibSortMenu by remember(dev.deviceId) { mutableStateOf(false) }
                        var remoteLibrary by remember(dev.deviceId) { mutableStateOf<RemoteLibraryPage?>(null) }
                        var localLibrarySongs by remember(dev.deviceId) { mutableStateOf<List<Song>>(emptyList()) }
                        var libraryLoading by remember(dev.deviceId) { mutableStateOf(false) }

                        LaunchedEffect(dev.deviceId, peerSubTab, st?.queueIndex, st?.queueSize) {
                            if (peerSubTab == 1) {
                                queueLoading = remoteQueue == null
                                AuralisRemoteClient.fetchRemoteQueue(dev, context)?.let { remoteQueue = it }
                                queueLoading = false
                            }
                        }
                        LaunchedEffect(dev.deviceId, peerSubTab, librarySource, libraryQuery, librarySort, librarySortAsc) {
                            if (peerSubTab == 2) {
                                if (libraryQuery.isNotBlank()) delay(220)
                                libraryLoading = true
                                if (librarySource == 1 && !isCloudPeerDev) {
                                    val songs = withContext(Dispatchers.IO) {
                                        val all = runCatching {
                                            AppDatabase.getDatabase(context).songDao().getAllSongs().first()
                                        }.getOrDefault(emptyList())
                                        val q = libraryQuery.trim().lowercase(Locale.ROOT)
                                        val filtered = if (q.isBlank()) all else all.filter { s ->
                                            s.title.lowercase(Locale.ROOT).contains(q) ||
                                                s.artist.lowercase(Locale.ROOT).contains(q) ||
                                                s.album.lowercase(Locale.ROOT).contains(q)
                                        }
                                        val sorted = when (librarySort) {
                                            "artist" -> if (librarySortAsc) filtered.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.artist })
                                                else filtered.sortedWith(compareByDescending(String.CASE_INSENSITIVE_ORDER) { it.artist })
                                            "album" -> if (librarySortAsc) filtered.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.album })
                                                else filtered.sortedWith(compareByDescending(String.CASE_INSENSITIVE_ORDER) { it.album })
                                            "date" -> if (librarySortAsc) filtered.sortedBy { it.dateModified } else filtered.sortedByDescending { it.dateModified }
                                            "duration" -> if (librarySortAsc) filtered.sortedBy { it.duration } else filtered.sortedByDescending { it.duration }
                                            "plays" -> if (librarySortAsc) filtered.sortedBy { it.playCount } else filtered.sortedByDescending { it.playCount }
                                            else -> if (librarySortAsc) filtered.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.title })
                                                else filtered.sortedWith(compareByDescending(String.CASE_INSENSITIVE_ORDER) { it.title })
                                        }
                                        sorted.take(80)
                                    }
                                    localLibrarySongs = songs
                                } else {
                                    AuralisRemoteClient.searchRemoteLibrary(
                                        dev,
                                        query = libraryQuery,
                                        sort = librarySort,
                                        asc = librarySortAsc,
                                        limit = 60,
                                        offset = 0,
                                        context = context
                                    )?.let { remoteLibrary = it }
                                }
                                libraryLoading = false
                            }
                        }

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(Color.White.copy(alpha = 0.06f))
                                .border(0.6.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(16.dp))
                                .padding(horizontal = 12.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            // 0) Sleek 3-Mode Sub-Tab Strip: Control | Queue | Peer Library
                            // 固定 38dp 完整触控高度 + zIndex(2f)，防止下方 Library 搜索框/按钮的 48dp 最小触控区向上抢占点击！
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(38.dp)
                                    .zIndex(2f)
                                    .clip(CircleShape)
                                    .background(Color.White.copy(alpha = 0.06f))
                                    .border(0.5.dp, Color.White.copy(alpha = 0.10f), CircleShape)
                                    .padding(3.dp),
                                horizontalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                listOf(
                                    Triple(0, Icons.Filled.Devices, stringResource(R.string.connect_sub_remote)),
                                    Triple(1, Icons.AutoMirrored.Filled.QueueMusic, stringResource(R.string.connect_sub_queue)),
                                    Triple(2, Icons.Filled.LibraryMusic, stringResource(R.string.connect_sub_library))
                                ).forEach { (idx, icon, label) ->
                                    val sel = peerSubTab == idx
                                    Row(
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxHeight()
                                            .clip(CircleShape)
                                            .background(if (sel) accent.copy(alpha = 0.24f) else Color.Transparent)
                                            .clickable { peerSubTab = idx }
                                            .padding(horizontal = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.Center
                                    ) {
                                        Icon(
                                            imageVector = icon,
                                            contentDescription = null,
                                            tint = if (sel) accent else Color.White.copy(alpha = 0.62f),
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Spacer(Modifier.width(4.dp))
                                        Text(
                                            text = label,
                                            fontSize = 11.5.sp,
                                            fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Medium,
                                            color = if (sel) Color.White else Color.White.copy(alpha = 0.68f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }

                            // 统一三个子页的最小容器高度，切换 Control / Queue / Library 时顶部 Tab 栏位置绝对静止不跳动
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 256.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                            when (peerSubTab) {
                                0 -> {
                                    // 1) Remote Now Playing Header (Album Cover + Title + Artist + Queue Position)
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(46.dp)
                                                .clip(RoundedCornerShape(11.dp))
                                                .background(Color.White.copy(alpha = 0.08f))
                                                .border(0.5.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(11.dp)),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            if (coverBmp != null) {
                                                Image(
                                                    bitmap = coverBmp,
                                                    contentDescription = null,
                                                    contentScale = ContentScale.Crop,
                                                    modifier = Modifier.fillMaxSize()
                                                )
                                            } else {
                                                Icon(
                                                    Icons.Filled.MusicNote,
                                                    contentDescription = null,
                                                    tint = accent.copy(alpha = 0.78f),
                                                    modifier = Modifier.size(22.dp)
                                                )
                                            }
                                        }
                                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            Text(
                                                text = st?.title?.ifBlank { stringResource(R.string.connect_idle) }
                                                    ?: stringResource(R.string.connect_fetching),
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.Bold,
                                                color = Color.White,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            if (!st?.artist.isNullOrBlank()) {
                                                Text(
                                                    text = st!!.artist,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = Color.White.copy(alpha = 0.66f),
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                        if (st != null && st.queueSize > 1) {
                                            Box(
                                                modifier = Modifier
                                                    .clip(CircleShape)
                                                    .background(Color.White.copy(alpha = 0.08f))
                                                    .clickable { peerSubTab = 1 }
                                                    .padding(horizontal = 8.dp, vertical = 3.dp)
                                            ) {
                                                Text(
                                                    text = "${(st.queueIndex + 1).coerceAtMost(st.queueSize)}/${st.queueSize}",
                                                    fontSize = 10.sp,
                                                    fontFamily = FontFamily.Monospace,
                                                    color = Color.White.copy(alpha = 0.74f)
                                                )
                                            }
                                        }
                                    }

                                    // 2) Unified Full-Screen ThinProgressBar + Timestamps
                                    if (st != null && st.durationMs > 0L) {
                                        val snapAge = if (st.isPlaying) {
                                            (liveClockTick - (peerStatusAtMs[dev.deviceId] ?: liveClockTick)).coerceIn(0L, 2000L)
                                        } else 0L
                                        val interpPos = (st.positionMs + snapAge).coerceIn(0L, st.durationMs)
                                        val shownPos = if (seekDragging) dragPosMs else interpPos
                                        val progressFrac = (interpPos.toFloat() / st.durationMs.toFloat()).coerceIn(0f, 1f)
                                        val dragFrac = (dragPosMs.toFloat() / st.durationMs.toFloat()).coerceIn(0f, 1f)
                                        Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
                                            ThinProgressBar(
                                                progress = progressFrac,
                                                isDragging = seekDragging,
                                                dragProgress = dragFrac,
                                                durationMs = st.durationMs,
                                                accentColor = accent,
                                                onDragStart = {
                                                    seekDragging = true
                                                    dragPosMs = interpPos
                                                },
                                                onDragChange = { frac ->
                                                    seekDragging = true
                                                    dragPosMs = (frac * st.durationMs).toLong()
                                                },
                                                onDragEnd = {
                                                    val targetMs = dragPosMs
                                                    seekDragging = false
                                                    commandEpoch++
                                                    peerStatuses[dev.deviceId] = st.copy(positionMs = targetMs)
                                                    scope.launch {
                                                        AuralisRemoteClient.sendCommand(dev, RemoteCommandRequest("seek", positionMs = targetMs), context)
                                                        delay(200)
                                                        AuralisRemoteClient.fetchStatus(dev, context)?.let { peerStatuses[dev.deviceId] = it }
                                                    }
                                                }
                                            )
                                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                                Text(formatRemoteTime(shownPos), fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = Color.White.copy(alpha = 0.56f))
                                                Text(formatRemoteTime(st.durationMs), fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = Color.White.copy(alpha = 0.56f))
                                            }
                                        }
                                    }

                                    // 3) Unified Full-Screen-Grade Transport Row:
                                    // [4-State PlayMode]  [Prev (bare icon)]  [GlowPlayButton]  [Next (bare icon)]  [Queue]
                                    val shuffleOn = st?.shuffleMode == true
                                    val repMode = st?.repeatMode ?: 0
                                    val modeActive = shuffleOn || repMode != 0
                                    val playModeIcon = when {
                                        shuffleOn -> Icons.Rounded.Shuffle
                                        repMode == 1 -> Icons.Rounded.RepeatOne
                                        repMode == 2 -> Icons.Rounded.Repeat
                                        else -> Icons.Rounded.FormatListNumbered
                                    }
                                    val playModeDesc = when {
                                        shuffleOn -> stringResource(R.string.play_mode_shuffle)
                                        repMode == 1 -> stringResource(R.string.play_mode_repeat_one)
                                        repMode == 2 -> stringResource(R.string.play_mode_repeat_all)
                                        else -> stringResource(R.string.play_mode_sequence)
                                    }
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        TransportIconButton(
                                            icon = playModeIcon,
                                            description = playModeDesc,
                                            size = 20.dp,
                                            tint = if (modeActive) accent else Color.White.copy(alpha = 0.68f),
                                            active = modeActive,
                                            onClick = {
                                                commandEpoch++
                                                if (st != null) {
                                                    val (nextShuf, nextRep) = when {
                                                        shuffleOn -> false to 0
                                                        repMode == 0 -> false to 2
                                                        repMode == 2 -> false to 1
                                                        else -> true to 2
                                                    }
                                                    peerStatuses[dev.deviceId] = st.copy(shuffleMode = nextShuf, repeatMode = nextRep)
                                                }
                                                scope.launch {
                                                    AuralisRemoteClient.sendCommand(dev, RemoteCommandRequest("cycle_play_mode"), context)
                                                    delay(200)
                                                    AuralisRemoteClient.fetchStatus(dev, context)?.let { peerStatuses[dev.deviceId] = it }
                                                }
                                            }
                                        )
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            TransportIconButton(
                                                icon = Icons.Rounded.SkipPrevious,
                                                description = stringResource(R.string.action_previous),
                                                size = 30.dp,
                                                tint = Color.White,
                                                onClick = {
                                                    commandEpoch++
                                                    scope.launch {
                                                        AuralisRemoteClient.sendCommand(dev, RemoteCommandRequest("prev"), context)
                                                        delay(260)
                                                        AuralisRemoteClient.fetchStatus(dev, context)?.let { fresh ->
                                                            peerStatuses[dev.deviceId] = fresh
                                                            val cid = fresh.streamKey.ifBlank { fresh.coverKey }
                                                            if (cid.isNotBlank()) {
                                                                peerCovers[dev.deviceId] = cid to AuralisRemoteClient.fetchCover(dev, fresh.streamKey, context)
                                                            }
                                                        }
                                                    }
                                                }
                                            )
                                            GlowPlayButton(
                                                isPlaying = st?.isPlaying == true,
                                                size = 50.dp,
                                                iconSize = 26.dp,
                                                onClick = {
                                                    commandEpoch++
                                                    if (st != null) peerStatuses[dev.deviceId] = st.copy(isPlaying = !st.isPlaying)
                                                    scope.launch {
                                                        AuralisRemoteClient.sendCommand(dev, RemoteCommandRequest("play_pause"), context)
                                                        delay(180)
                                                        AuralisRemoteClient.fetchStatus(dev, context)?.let { peerStatuses[dev.deviceId] = it }
                                                    }
                                                }
                                            )
                                            TransportIconButton(
                                                icon = Icons.Rounded.SkipNext,
                                                description = stringResource(R.string.action_next),
                                                size = 30.dp,
                                                tint = Color.White,
                                                onClick = {
                                                    commandEpoch++
                                                    scope.launch {
                                                        AuralisRemoteClient.sendCommand(dev, RemoteCommandRequest("next"), context)
                                                        delay(260)
                                                        AuralisRemoteClient.fetchStatus(dev, context)?.let { fresh ->
                                                            peerStatuses[dev.deviceId] = fresh
                                                            val cid = fresh.streamKey.ifBlank { fresh.coverKey }
                                                            if (cid.isNotBlank()) {
                                                                peerCovers[dev.deviceId] = cid to AuralisRemoteClient.fetchCover(dev, fresh.streamKey, context)
                                                            }
                                                        }
                                                    }
                                                }
                                            )
                                        }
                                        TransportIconButton(
                                            icon = Icons.Rounded.QueueMusic,
                                            description = stringResource(R.string.connect_sub_queue),
                                            size = 20.dp,
                                            tint = Color.White.copy(alpha = 0.68f),
                                            onClick = { peerSubTab = 1 }
                                        )
                                    }

                                    // 4) Unified Full-Screen-Style Slim Volume Capsule with Option A Hardware-Step Snapping + [- / +]
                                    if (st != null) {
                                        val maxStep = st.volumeMaxStep.coerceAtLeast(1)
                                        val curStep = if (st.volumeStep >= 0) st.volumeStep.coerceIn(0, maxStep)
                                            else ((st.volumePct / 100f) * maxStep).roundToInt().coerceIn(0, maxStep)
                                        var dragStep by remember(dev.deviceId) { mutableIntStateOf(curStep) }
                                        LaunchedEffect(curStep, volDragging) {
                                            if (!volDragging) dragStep = curStep
                                        }
                                        fun commitStep(targetStep: Int) {
                                            val clamped = targetStep.coerceIn(0, maxStep)
                                            val pct = ((clamped.toFloat() / maxStep.toFloat()) * 100f).roundToInt().coerceIn(0, 100)
                                            commandEpoch++
                                            peerStatuses[dev.deviceId] = st.copy(volumeStep = clamped, volumePct = pct)
                                            scope.launch {
                                                // Prefer exact hardware step; fall back to volumePct if peer is an older build
                                                val ok = AuralisRemoteClient.sendCommand(dev, RemoteCommandRequest("volume_step", volumeStep = clamped), context)
                                                if (!ok) {
                                                    AuralisRemoteClient.sendCommand(dev, RemoteCommandRequest("volume", volumePct = pct), context)
                                                }
                                                delay(180)
                                                AuralisRemoteClient.fetchStatus(dev, context)?.let { peerStatuses[dev.deviceId] = it }
                                            }
                                        }
                                        ThinStepVolumeBar(
                                            currentStep = if (volDragging) dragStep else curStep,
                                            maxStep = maxStep,
                                            isDragging = volDragging,
                                            accentColor = accent,
                                            onStepChange = { step ->
                                                volDragging = true
                                                dragStep = step
                                            },
                                            onStepCommit = { step ->
                                                volDragging = false
                                                dragStep = step
                                                commitStep(step)
                                            },
                                            onStepDelta = { delta ->
                                                val next = (curStep + delta).coerceIn(0, maxStep)
                                                dragStep = next
                                                commitStep(next)
                                            }
                                        )
                                    }

                                    // 5) Bidirectional Full-Queue Handoff Row（仅局域网显示：跨公网不做音频接力/串流，避免错播或误导）
                                    if (!isCloudPeerDev) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        AuralisActionButton(
                                            text = stringResource(R.string.connect_push_to_peer),
                                            style = AuralisButtonStyle.TONAL,
                                            height = 34.dp,
                                            pill = true,
                                            enabled = !handoffBusy,
                                            contentPadding = PaddingValues(horizontal = 10.dp),
                                            leadingIcon = { Icon(Icons.Filled.NorthEast, null, modifier = Modifier.size(14.dp)) },
                                            onClick = {
                                                handoffBusy = true
                                                commandEpoch++
                                                scope.launch {
                                                    val res = AuralisRemoteClient.pushCurrentTrackToRemote(context, dev)
                                                    handoffBusy = false
                                                    val msg = when (res) {
                                                        HandoffOutcome.SUCCESS -> context.getString(R.string.connect_handoff_success, dev.deviceName)
                                                        HandoffOutcome.NO_TRACK_LOADED -> context.getString(R.string.connect_handoff_not_found, dev.deviceName)
                                                        HandoffOutcome.PEER_UNREACHABLE -> context.getString(R.string.connect_peer_unreachable, dev.deviceName)
                                                        HandoffOutcome.PEER_REJECTED -> context.getString(R.string.connect_peer_rejected, dev.deviceName)
                                                    }
                                                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                                    if (res == HandoffOutcome.SUCCESS) {
                                                        delay(350)
                                                        AuralisRemoteClient.fetchStatus(dev, context)?.let { fresh ->
                                                            peerStatuses[dev.deviceId] = fresh
                                                            val cid = fresh.streamKey.ifBlank { fresh.coverKey }
                                                            if (cid.isNotBlank()) {
                                                                peerCovers[dev.deviceId] = cid to AuralisRemoteClient.fetchCover(dev, fresh.streamKey, context)
                                                            }
                                                        }
                                                    }
                                                }
                                            },
                                            modifier = Modifier.weight(1f)
                                        )
                                        AuralisActionButton(
                                            text = stringResource(R.string.connect_pull_to_local),
                                            style = AuralisButtonStyle.TONAL,
                                            height = 34.dp,
                                            pill = true,
                                            enabled = !handoffBusy && (!st?.title.isNullOrBlank() || !st?.fileName.isNullOrBlank()),
                                            contentPadding = PaddingValues(horizontal = 10.dp),
                                            leadingIcon = { Icon(Icons.Filled.SouthWest, null, modifier = Modifier.size(14.dp)) },
                                            onClick = {
                                                handoffBusy = true
                                                commandEpoch++
                                                scope.launch {
                                                    val res = AuralisRemoteClient.pullRemoteTrackToLocal(context, dev)
                                                    handoffBusy = false
                                                    val msg = when (res) {
                                                        HandoffOutcome.SUCCESS -> context.getString(R.string.connect_pull_success, dev.deviceName)
                                                        HandoffOutcome.PEER_UNREACHABLE -> context.getString(R.string.connect_peer_unreachable, dev.deviceName)
                                                        else -> context.getString(R.string.connect_pull_failed, dev.deviceName)
                                                    }
                                                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                                    if (res == HandoffOutcome.SUCCESS) {
                                                        delay(300)
                                                        AuralisRemoteClient.fetchStatus(dev, context)?.let { peerStatuses[dev.deviceId] = it }
                                                    }
                                                }
                                            },
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                    }
                                }

                                1 -> {
                                    // Remote Queue Browser (Tap any track to jump immediately!)
                                    val q = remoteQueue
                                    if (queueLoading) {
                                        Box(modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp), contentAlignment = Alignment.Center) {
                                            CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                                        }
                                    } else if (q == null || q.items.isEmpty()) {
                                        Text(
                                            text = stringResource(R.string.connect_queue_empty),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = Color.White.copy(alpha = 0.60f),
                                            modifier = Modifier.padding(vertical = 18.dp, horizontal = 8.dp)
                                        )
                                    } else {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .heightIn(max = 220.dp)
                                                .verticalScroll(rememberScrollState()),
                                            verticalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            q.items.forEach { item ->
                                                val isCur = item.queueIndex == q.currentIndex
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .clip(RoundedCornerShape(10.dp))
                                                        .background(if (isCur) accent.copy(alpha = 0.18f) else Color.White.copy(alpha = 0.04f))
                                                        .clickable {
                                                            commandEpoch++
                                                            scope.launch {
                                                                AuralisRemoteClient.sendCommand(dev, RemoteCommandRequest("jump_index", queueIndex = item.queueIndex), context)
                                                                delay(220)
                                                                AuralisRemoteClient.fetchStatus(dev, context)?.let { fresh ->
                                                                    peerStatuses[dev.deviceId] = fresh
                                                                    val cid = fresh.streamKey.ifBlank { fresh.coverKey }
                                                                    if (cid.isNotBlank()) {
                                                                        peerCovers[dev.deviceId] = cid to AuralisRemoteClient.fetchCover(dev, fresh.streamKey, context)
                                                                    }
                                                                }
                                                                AuralisRemoteClient.fetchRemoteQueue(dev, context)?.let { remoteQueue = it }
                                                            }
                                                        }
                                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                ) {
                                                    Text(
                                                        text = "${item.queueIndex + 1}",
                                                        fontSize = 10.sp,
                                                        fontFamily = FontFamily.Monospace,
                                                        color = if (isCur) accent else Color.White.copy(alpha = 0.45f),
                                                        modifier = Modifier.width(22.dp)
                                                    )
                                                    Column(modifier = Modifier.weight(1f)) {
                                                        Text(
                                                            text = item.title.ifBlank { item.fileName },
                                                            style = MaterialTheme.typography.bodySmall,
                                                            fontWeight = if (isCur) FontWeight.Bold else FontWeight.Medium,
                                                            color = if (isCur) accent else Color.White.copy(alpha = 0.92f),
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                        if (item.artist.isNotBlank()) {
                                                            Text(
                                                                text = item.artist,
                                                                style = MaterialTheme.typography.labelSmall,
                                                                color = Color.White.copy(alpha = 0.56f),
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis
                                                            )
                                                        }
                                                    }
                                                    if (item.durationMs > 0L) {
                                                        Text(
                                                            text = formatRemoteTime(item.durationMs),
                                                            fontSize = 10.sp,
                                                            fontFamily = FontFamily.Monospace,
                                                            color = Color.White.copy(alpha = 0.48f)
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                else -> {
                                    // LAN 模式支持切换「对端曲库」/「本机曲库（选歌无损投播到对端）」；Cloud 模式专注控制对端曲库
                                    if (!isCloudPeerDev) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            listOf(
                                                0 to stringResource(R.string.connect_lib_tab_peer),
                                                1 to stringResource(R.string.connect_lib_tab_local)
                                            ).forEach { (srcIdx, srcLabel) ->
                                                val active = librarySource == srcIdx
                                                Box(
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .height(30.dp)
                                                        .clip(CircleShape)
                                                        .background(if (active) accent.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.05f))
                                                        .border(
                                                            0.5.dp,
                                                            if (active) accent.copy(alpha = 0.45f) else Color.White.copy(alpha = 0.10f),
                                                            CircleShape
                                                        )
                                                        .clickable { librarySource = srcIdx },
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Text(
                                                        text = srcLabel,
                                                        fontSize = 11.sp,
                                                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                                        color = if (active) accent else Color.White.copy(alpha = 0.68f),
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    // Library Search + Sort (Title / Artist / Album / Date / Duration / Plays)
                                    val sortOptions = listOf(
                                        "title" to stringResource(R.string.sort_by_name),
                                        "artist" to stringResource(R.string.sort_by_artist),
                                        "album" to stringResource(R.string.sort_by_album),
                                        "date" to stringResource(R.string.sort_by_date),
                                        "duration" to stringResource(R.string.sort_by_duration),
                                        "plays" to stringResource(R.string.sort_by_play_count)
                                    )
                                    CompositionLocalProvider(
                                        LocalMinimumInteractiveComponentSize provides androidx.compose.ui.unit.Dp.Unspecified
                                    ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        AuralisTextField(
                                            value = libraryQuery,
                                            onValueChange = { libraryQuery = it },
                                            placeholder = stringResource(R.string.connect_library_search_hint),
                                            leadingIcon = { Icon(Icons.Filled.Search, null, tint = Color.White.copy(alpha = 0.60f), modifier = Modifier.size(16.dp)) },
                                            trailingIcon = if (libraryQuery.isNotEmpty()) {
                                                {
                                                    IconButton(onClick = { libraryQuery = "" }, modifier = Modifier.size(28.dp)) {
                                                        Icon(Icons.Filled.Close, null, tint = Color.White.copy(alpha = 0.65f), modifier = Modifier.size(15.dp))
                                                    }
                                                }
                                            } else null,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Box {
                                            IconButton(
                                                onClick = { showLibSortMenu = true },
                                                modifier = Modifier.size(38.dp)
                                            ) {
                                                Icon(
                                                    Icons.AutoMirrored.Filled.Sort,
                                                    contentDescription = stringResource(R.string.action_sort),
                                                    tint = if (librarySort != "title" || !librarySortAsc) accent else Color.White.copy(alpha = 0.78f),
                                                    modifier = Modifier.size(20.dp)
                                                )
                                            }
                                            DropdownMenu(
                                                expanded = showLibSortMenu,
                                                onDismissRequest = { showLibSortMenu = false },
                                                containerColor = rememberGlassSurfaceStyle(strong = true).fill,
                                                shape = RoundedCornerShape(16.dp)
                                            ) {
                                                sortOptions.forEach { (key, label) ->
                                                    val active = librarySort == key
                                                    DropdownMenuItem(
                                                        text = {
                                                            Text(
                                                                text = label,
                                                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                                                color = if (active) accent else Color.White.copy(alpha = 0.90f)
                                                            )
                                                        },
                                                        trailingIcon = if (active) {
                                                            {
                                                                Icon(
                                                                    if (librarySortAsc) Icons.Filled.ArrowUpward else Icons.Filled.ArrowDownward,
                                                                    contentDescription = null,
                                                                    tint = accent,
                                                                    modifier = Modifier.size(15.dp)
                                                                )
                                                            }
                                                        } else null,
                                                        onClick = {
                                                            if (librarySort == key) {
                                                                librarySortAsc = !librarySortAsc
                                                            } else {
                                                                librarySort = key
                                                                librarySortAsc = (key != "date" && key != "plays")
                                                            }
                                                            showLibSortMenu = false
                                                        }
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    }
                                    if (librarySource == 1 && !isCloudPeerDev) {
                                        if (libraryLoading && localLibrarySongs.isEmpty()) {
                                            Box(modifier = Modifier.fillMaxWidth().padding(vertical = 22.dp), contentAlignment = Alignment.Center) {
                                                Text(stringResource(R.string.connect_library_loading), style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.60f))
                                            }
                                        } else if (localLibrarySongs.isEmpty()) {
                                            Text(
                                                text = stringResource(R.string.connect_library_empty),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = Color.White.copy(alpha = 0.60f),
                                                modifier = Modifier.padding(vertical = 16.dp, horizontal = 8.dp)
                                            )
                                        } else {
                                            Column(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .heightIn(max = 230.dp)
                                                    .verticalScroll(rememberScrollState()),
                                                verticalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                localLibrarySongs.forEach { song ->
                                                    Row(
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .clip(RoundedCornerShape(10.dp))
                                                            .background(Color.White.copy(alpha = 0.045f))
                                                            .clickable {
                                                                commandEpoch++
                                                                scope.launch {
                                                                    val ok = AuralisRemoteClient.pushLocalTrackToRemote(context, dev, song, playNext = false)
                                                                    if (ok) {
                                                                        Toast.makeText(
                                                                            context,
                                                                            context.getString(R.string.connect_playing_on_peer, dev.deviceName, song.title),
                                                                            Toast.LENGTH_SHORT
                                                                        ).show()
                                                                        delay(280)
                                                                        AuralisRemoteClient.fetchStatus(dev, context)?.let { fresh ->
                                                                            peerStatuses[dev.deviceId] = fresh
                                                                            val cid = fresh.streamKey.ifBlank { fresh.coverKey }
                                                                            if (cid.isNotBlank()) {
                                                                                peerCovers[dev.deviceId] = cid to AuralisRemoteClient.fetchCover(dev, fresh.streamKey, context)
                                                                            }
                                                                        }
                                                                    }
                                                                }
                                                            }
                                                            .padding(start = 10.dp, end = 4.dp, top = 7.dp, bottom = 7.dp),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                    ) {
                                                        Column(modifier = Modifier.weight(1f)) {
                                                            Text(
                                                                text = song.title,
                                                                style = MaterialTheme.typography.bodySmall,
                                                                fontWeight = FontWeight.Medium,
                                                                color = Color.White.copy(alpha = 0.94f),
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis
                                                            )
                                                            Text(
                                                                text = song.artist,
                                                                style = MaterialTheme.typography.labelSmall,
                                                                color = Color.White.copy(alpha = 0.56f),
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis
                                                            )
                                                        }
                                                        IconButton(
                                                            onClick = {
                                                                scope.launch {
                                                                    val ok = AuralisRemoteClient.pushLocalTrackToRemote(context, dev, song, playNext = true)
                                                                    if (ok) {
                                                                        Toast.makeText(
                                                                            context,
                                                                            context.getString(R.string.connect_play_next_queued, dev.deviceName),
                                                                            Toast.LENGTH_SHORT
                                                                        ).show()
                                                                    }
                                                                }
                                                            },
                                                            modifier = Modifier.size(30.dp)
                                                        ) {
                                                            Icon(Icons.AutoMirrored.Filled.PlaylistAdd, null, tint = Color.White.copy(alpha = 0.74f), modifier = Modifier.size(17.dp))
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    } else {
                                    val lib = remoteLibrary
                                    if (libraryLoading && lib == null) {
                                        Box(modifier = Modifier.fillMaxWidth().padding(vertical = 22.dp), contentAlignment = Alignment.Center) {
                                            Text(stringResource(R.string.connect_library_loading), style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.60f))
                                        }
                                    } else if (lib == null || lib.items.isEmpty()) {
                                        Text(
                                            text = stringResource(R.string.connect_library_empty),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = Color.White.copy(alpha = 0.60f),
                                            modifier = Modifier.padding(vertical = 16.dp, horizontal = 8.dp)
                                        )
                                    } else {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .heightIn(max = 230.dp)
                                                .verticalScroll(rememberScrollState()),
                                            verticalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            lib.items.forEach { item ->
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .clip(RoundedCornerShape(10.dp))
                                                        .background(Color.White.copy(alpha = 0.045f))
                                                        .clickable {
                                                            commandEpoch++
                                                            scope.launch {
                                                                val ok = AuralisRemoteClient.sendCommand(
                                                                    dev,
                                                                    RemoteCommandRequest(
                                                                        action = "play_library_track",
                                                                        streamKey = item.streamKey,
                                                                        fileName = item.fileName,
                                                                        title = item.title,
                                                                        artist = item.artist,
                                                                        durationMs = item.durationMs,
                                                                        playNext = false
                                                                    ),
                                                                    context
                                                                )
                                                                if (ok) {
                                                                    Toast.makeText(
                                                                        context,
                                                                        context.getString(R.string.connect_playing_on_peer, dev.deviceName, item.title),
                                                                        Toast.LENGTH_SHORT
                                                                    ).show()
                                                                    delay(260)
                                                                    AuralisRemoteClient.fetchStatus(dev, context)?.let { fresh ->
                                                                        peerStatuses[dev.deviceId] = fresh
                                                                        val cid = fresh.streamKey.ifBlank { fresh.coverKey }
                                                                        if (cid.isNotBlank()) {
                                                                            peerCovers[dev.deviceId] = cid to AuralisRemoteClient.fetchCover(dev, fresh.streamKey, context)
                                                                        }
                                                                    }
                                                                }
                                                            }
                                                        }
                                                        .padding(start = 10.dp, end = 4.dp, top = 7.dp, bottom = 7.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                ) {
                                                    Column(modifier = Modifier.weight(1f)) {
                                                        Text(
                                                            text = item.title.ifBlank { item.fileName },
                                                            style = MaterialTheme.typography.bodySmall,
                                                            fontWeight = FontWeight.Medium,
                                                            color = Color.White.copy(alpha = 0.94f),
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                        Text(
                                                            text = listOfNotNull(
                                                                item.artist.takeIf { it.isNotBlank() },
                                                                item.format.uppercase().takeIf { it.isNotBlank() }
                                                            ).joinToString(" · "),
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = Color.White.copy(alpha = 0.56f),
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                    }
                                                    IconButton(
                                                        onClick = {
                                                            scope.launch {
                                                                val ok = AuralisRemoteClient.sendCommand(
                                                                    dev,
                                                                    RemoteCommandRequest(
                                                                        action = "play_library_track",
                                                                        streamKey = item.streamKey,
                                                                        fileName = item.fileName,
                                                                        title = item.title,
                                                                        artist = item.artist,
                                                                        durationMs = item.durationMs,
                                                                        playNext = true
                                                                    ),
                                                                    context
                                                                )
                                                                if (ok) {
                                                                    Toast.makeText(
                                                                        context,
                                                                        context.getString(R.string.connect_play_next_queued, dev.deviceName),
                                                                        Toast.LENGTH_SHORT
                                                                    ).show()
                                                                }
                                                            }
                                                        },
                                                        modifier = Modifier.size(30.dp)
                                                    ) {
                                                        Icon(Icons.AutoMirrored.Filled.PlaylistAdd, null, tint = Color.White.copy(alpha = 0.74f), modifier = Modifier.size(17.dp))
                                                    }
                                                    if (!AuralisCloudRelay.isCloudDevice(dev)) {
                                                        IconButton(
                                                            onClick = {
                                                                scope.launch {
                                                                    val res = AuralisRemoteClient.streamPeerTrackLocally(context, dev, item)
                                                                    if (res == HandoffOutcome.SUCCESS) {
                                                                        Toast.makeText(
                                                                            context,
                                                                            context.getString(R.string.connect_streaming_locally, item.title),
                                                                            Toast.LENGTH_SHORT
                                                                        ).show()
                                                                    }
                                                                }
                                                            },
                                                            modifier = Modifier.size(30.dp)
                                                        ) {
                                                            Icon(Icons.Filled.Headphones, null, tint = accent, modifier = Modifier.size(16.dp))
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    }
                                }
                            }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 与全屏播放器视觉完全统一的横向极细液态玻璃音量条（方案 A：真实硬件档位实时吸附 + 震动刻度 + `- / +` 步进微调）：
 * - 拖动/点击直接按对端真实硬件档位 (0..maxStep) 吸附并触感反馈，彻底告别 36% 弹回 33%、42% 弹回 40% 的割裂感！
 */
@Composable
private fun ThinStepVolumeBar(
    currentStep: Int,
    maxStep: Int,
    isDragging: Boolean,
    accentColor: Color,
    onStepChange: (Int) -> Unit,
    onStepCommit: (Int) -> Unit,
    onStepDelta: (Int) -> Unit
) {
    val safeMax = maxStep.coerceAtLeast(1)
    val clamped = currentStep.coerceIn(0, safeMax)
    val fraction = clamped.toFloat() / safeMax.toFloat()
    val pct = (fraction * 100f).roundToInt().coerceIn(0, 100)
    val trackHeight by animateDpAsState(if (isDragging) 6.dp else 3.5.dp, label = "volTrackH")
    val knobR by animateFloatAsState(if (isDragging) 6.5f else 4.2f, label = "volKnobR")
    val haptic = LocalHapticFeedback.current
    var lastHapticStep by remember { mutableIntStateOf(clamped) }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        IconButton(
            onClick = {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onStepDelta(-1)
            },
            modifier = Modifier.size(28.dp)
        ) {
            Icon(Icons.AutoMirrored.Filled.VolumeDown, null, tint = Color.White.copy(alpha = 0.72f), modifier = Modifier.size(18.dp))
        }

        Canvas(
            modifier = Modifier
                .weight(1f)
                .height(30.dp)
                .pointerInput(safeMax) {
                    detectTapGestures { off ->
                        val frac = (off.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                        val step = (frac * safeMax).roundToInt().coerceIn(0, safeMax)
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onStepCommit(step)
                    }
                }
                .pointerInput(safeMax) {
                    var activeStep = clamped
                    detectHorizontalDragGestures(
                        onDragStart = { off ->
                            val frac = (off.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                            activeStep = (frac * safeMax).roundToInt().coerceIn(0, safeMax)
                            lastHapticStep = activeStep
                            onStepChange(activeStep)
                        },
                        onDragEnd = { onStepCommit(activeStep) },
                        onDragCancel = { onStepCommit(activeStep) },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            val frac = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                            val next = (frac * safeMax).roundToInt().coerceIn(0, safeMax)
                            activeStep = next
                            if (next != lastHapticStep) {
                                lastHapticStep = next
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            onStepChange(next)
                        }
                    )
                }
        ) {
            val cy = size.height / 2f
            val rPx = knobR.dp.toPx()
            val hPx = trackHeight.toPx()
            val left = rPx
            val right = (size.width - rPx).coerceAtLeast(left + 1f)
            val span = right - left
            val fillX = left + span * fraction

            drawRoundRect(
                color = Color.White.copy(alpha = 0.18f),
                topLeft = Offset(left, cy - hPx / 2f),
                size = Size(span, hPx),
                cornerRadius = CornerRadius(hPx / 2f, hPx / 2f)
            )
            if (fillX > left) {
                drawRoundRect(
                    color = accentColor.copy(alpha = if (isDragging) 0.96f else 0.82f),
                    topLeft = Offset(left, cy - hPx / 2f),
                    size = Size(fillX - left, hPx),
                    cornerRadius = CornerRadius(hPx / 2f, hPx / 2f)
                )
            }
            drawCircle(
                color = if (isDragging) Color.White else accentColor,
                radius = rPx,
                center = Offset(fillX, cy)
            )
        }

        IconButton(
            onClick = {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onStepDelta(1)
            },
            modifier = Modifier.size(28.dp)
        ) {
            Icon(Icons.AutoMirrored.Filled.VolumeUp, null, tint = Color.White.copy(alpha = 0.72f), modifier = Modifier.size(18.dp))
        }

        Text(
            text = "$pct%",
            fontSize = 10.5.sp,
            fontFamily = FontFamily.Monospace,
            color = accentColor,
            maxLines = 1,
            modifier = Modifier.width(34.dp)
        )
    }
}

/**
 * 全屏播放器专属三合一「AURALIS Connect 互联中心」弹窗：
 * Tab 0: 远控接力（AURALIS Connect）
 * Tab 1: 一起听（Listen Along）—— 仅显示已开启「允许一起听」的在线设备 + 内置本机一键开房开关
 * Tab 2: 附近传歌（Nearby Send）
 */
@Composable
fun AuralisConnectHubContent(
    currentSong: Song?,
    initialTab: Int = 0,
    onDismiss: () -> Unit,
    onOpenNearbyManager: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val hubScope = rememberCoroutineScope()
    val discovered by NsdHelper.discovered.collectAsState()
    val cloudPeers by AuralisCloudRelay.onlinePeers.collectAsState()
    val joinedRoomHost by RoomManager.joinedHost.collectAsState()
    val isHostingRoom by RoomManager.isHosting.collectAsState()
    val boundDevices by BoundDeviceStore.observe(context).collectAsState()
    DisposableEffect(Unit) {
        AuralisCloudRelay.setUiListening(context, true)
        onDispose { AuralisCloudRelay.setUiListening(context, false) }
    }
    // 仅展示真正开启了「允许一起听」的在线设备（局域网已绑定设备优先，跨公网 Cloud 房主自动补齐）
    val hostingBound = remember(discovered, cloudPeers, boundDevices) {
        val lanHosting = discovered.filter { live ->
            live.reachable && live.hostingRoom && boundDevices.any { it.deviceId == live.deviceId }
        }
        val cloudHosting = cloudPeers.filter { it.hostingRoom }
        AuralisCloudRelay.mergeOnlinePeers(lanHosting, cloudHosting)
    }
    val pairedOnlineCount = remember(discovered, cloudPeers) {
        AuralisCloudRelay.mergeOnlinePeers(
            lanPeers = discovered.filter { it.reachable && it.authToken.isNotBlank() },
            cloudPeers = cloudPeers
        ).size
    }
    var activeTab by remember(initialTab) { mutableIntStateOf(initialTab.coerceIn(0, 2)) }
    val accent = MaterialTheme.colorScheme.primary

    // 切到「一起听」或打开面板时静默实时探测 LAN 与 Cloud 房主状态，无需任何多余的手动刷新按钮
    LaunchedEffect(activeTab, cloudPeers.size) {
        if (activeTab == 1) {
            coroutineScope {
                launch { NsdHelper.refreshPeerStates(context) }
                launch { AuralisCloudRelay.refreshPeerHostingStates() }
            }
        }
    }

    val subtitleText = when {
        joinedRoomHost != null -> stringResource(R.string.connect_hub_listening_with, joinedRoomHost?.deviceName.orEmpty())
        pairedOnlineCount > 0 -> stringResource(R.string.connect_hub_online_count, pairedOnlineCount)
        else -> stringResource(R.string.connect_hub_subtitle_idle)
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        AuralisSheetHeader(
            title = stringResource(R.string.connect_hub_title),
            subtitle = subtitleText,
            onClose = onDismiss
        )
        Spacer(Modifier.height(10.dp))

        AuralisSegmentedTabs(
            items = listOf(
                stringResource(R.string.connect_hub_tab_remote),
                stringResource(R.string.connect_hub_tab_listen),
                stringResource(R.string.connect_hub_tab_send)
            ),
            selectedIndex = activeTab,
            onSelect = { activeTab = it }
        )

        Spacer(Modifier.height(12.dp))

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            when (activeTab) {
                0 -> {
                    AuralisConnectSection()
                    if (pairedOnlineCount == 0 && onOpenNearbyManager != null) {
                        AuralisActionButton(
                            text = stringResource(R.string.connect_manage_nearby_devices),
                            style = AuralisButtonStyle.TONAL,
                            pill = true,
                            leadingIcon = { Icon(Icons.Filled.Link, null, modifier = Modifier.size(16.dp)) },
                            onClick = {
                                onDismiss()
                                onOpenNearbyManager()
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
                1 -> {
                    // 房主快捷开关：无需离开全屏去设置页翻找
                    AuralisModalGroup(selected = isHostingRoom) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                if (isHostingRoom) Icons.Filled.Headset else Icons.Outlined.Headset,
                                null,
                                tint = if (isHostingRoom) accent else Color.White.copy(alpha = 0.72f),
                                modifier = Modifier.size(20.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.nearby_allow_listen_together),
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White.copy(alpha = 0.94f)
                                )
                                Text(
                                    text = stringResource(if (isHostingRoom) R.string.nearby_hosting_on_subtitle else R.string.nearby_hosting_off_subtitle),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White.copy(alpha = 0.58f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            AuralisSwitch(
                                checked = isHostingRoom,
                                onCheckedChange = { on -> if (on) RoomManager.startHosting(context) else RoomManager.stopHosting(context) }
                            )
                        }
                    }

                    if (joinedRoomHost != null) {
                        AuralisModalGroup(selected = true) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(Icons.Filled.Headset, null, tint = accent, modifier = Modifier.size(22.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = stringResource(R.string.listening_together_active),
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = accent
                                    )
                                    Text(
                                        text = joinedRoomHost?.deviceName.orEmpty(),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Color.White.copy(alpha = 0.80f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                AuralisActionButton(
                                    text = stringResource(R.string.connect_leave_room),
                                    style = AuralisButtonStyle.TONAL,
                                    height = 34.dp,
                                    pill = true,
                                    onClick = { RoomManager.leave() }
                                )
                            }
                        }
                    }

                    Text(
                        text = stringResource(R.string.pick_listen_together_device_title),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White.copy(alpha = 0.78f),
                        modifier = Modifier.padding(top = 2.dp)
                    )

                    if (hostingBound.isEmpty()) {
                        AuralisModalGroup {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(14.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.connect_listen_no_hosting),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color.White.copy(alpha = 0.64f),
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                                )
                                if (onOpenNearbyManager != null) {
                                    AuralisActionButton(
                                        text = stringResource(R.string.connect_manage_nearby_devices),
                                        style = AuralisButtonStyle.TONAL,
                                        height = 34.dp,
                                        pill = true,
                                        leadingIcon = { Icon(Icons.Filled.Link, null, modifier = Modifier.size(15.dp)) },
                                        onClick = {
                                            onDismiss()
                                            onOpenNearbyManager()
                                        }
                                    )
                                }
                            }
                        }
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            hostingBound.forEach { device ->
                                val isCurrentRoom = joinedRoomHost?.deviceId == device.deviceId
                                AuralisModalGroup(
                                    selected = isCurrentRoom,
                                    onClick = {
                                        RoomManager.join(device)
                                        onDismiss()
                                    }
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        Icon(
                                            if (isCurrentRoom) Icons.Filled.Headset else Icons.Outlined.Headset,
                                            null,
                                            tint = if (isCurrentRoom) accent else Color.White.copy(alpha = 0.80f),
                                            modifier = Modifier.size(20.dp)
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            val isCloudHost = AuralisCloudRelay.isCloudDevice(device)
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Text(
                                                    text = device.deviceName,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = Color.White.copy(alpha = 0.94f),
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f, fill = false)
                                                )
                                                if (isCloudHost) {
                                                    Row(
                                                        modifier = Modifier
                                                            .clip(CircleShape)
                                                            .background(Color(0xFF38BDF8).copy(alpha = 0.16f))
                                                            .border(0.5.dp, Color(0xFF38BDF8).copy(alpha = 0.40f), CircleShape)
                                                            .padding(horizontal = 6.dp, vertical = 1.dp),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                                                    ) {
                                                        Icon(
                                                            Icons.Filled.Cloud,
                                                            contentDescription = null,
                                                            tint = Color(0xFF38BDF8),
                                                            modifier = Modifier.size(10.dp)
                                                        )
                                                        Text(
                                                            text = "Cloud",
                                                            fontSize = 9.sp,
                                                            fontWeight = FontWeight.SemiBold,
                                                            color = Color(0xFF38BDF8)
                                                        )
                                                    }
                                                }
                                            }
                                            Text(
                                                text = stringResource(R.string.nearby_hosting_on_subtitle),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = accent.copy(alpha = 0.82f),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        Text(
                                            text = if (isCurrentRoom) stringResource(R.string.listening_together_active) else stringResource(R.string.listen_along),
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = accent
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                else -> {
                    NearbyShareQuickContent(
                        song = currentSong,
                        onDismiss = onDismiss,
                        showHeader = false,
                        onOpenNearbyManager = onOpenNearbyManager
                    )
                }
            }
        }
    }
}
