package com.auralis.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import android.util.Log
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * AURALIS Cloud Relay — 端到端加密（AES-256-GCM）的跨公网远程互控通道（档位 1）。
 *
 * 设计原则：
 * - 零账号、零数据库：仅通过用户自建 Cloudflare Worker 盲转加密帧，服务端看不到任何歌名、设备名或指令。
 * - 局域网优先：同 Wi-Fi 下自动走 LAN（含无损串流），跨公网/5G 自动切换本通道（播停/切歌/进度/队列/曲库/缩略封面）。
 * - 省电按需保活：仅在播放中或打开互联面板时保持 WebSocket，停止播放且退后台 2 分钟后优雅休眠。
 */
object AuralisCloudRelay {
    private const val TAG = "Auralis-CloudRelay"
    const val PREFS = "MusicSyncPrefs"
    const val KEY_ENABLED = "cloud_relay_enabled"
    const val KEY_URL = "cloud_relay_url"
    const val KEY_SECRET = "cloud_relay_secret"

    const val CLOUD_HOST_SENTINEL = "cloud://relay"
    const val DEPLOY_WORKERS_URL =
        "https://deploy.workers.cloudflare.com/?url=https://github.com/Rueded/AURALIS/tree/main/cloud-relay"
    private const val CLOUD_TOKEN_SENTINEL = "cloud_e2e"
    private const val PING_INTERVAL_MS = 45_000L
    private const val IDLE_SLEEP_MS = 120_000L
    private const val ROOM_SALT = "auralis-relay-room-v1:"
    private const val KEY_SALT = "auralis-relay-aes-v1:"

    enum class RelayState {
        DISABLED,
        DISCONNECTED,
        CONNECTING,
        CONNECTED,
        ERROR
    }

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val secureRandom = SecureRandom()

    private val wsClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS) // WebSocket long-lived
        .writeTimeout(10, TimeUnit.SECONDS)
        .pingInterval(45, TimeUnit.SECONDS)
        .build()

    private val healthClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .build()

    private val _connectionState = MutableStateFlow(RelayState.DISABLED)
    val connectionState: StateFlow<RelayState> = _connectionState.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    private val _onlinePeers = MutableStateFlow<List<DiscoveredDevice>>(emptyList())
    val onlinePeers: StateFlow<List<DiscoveredDevice>> = _onlinePeers.asStateFlow()

    private val peerNames = ConcurrentHashMap<String, String>()
    private val peerHostingMap = ConcurrentHashMap<String, Boolean>()
    private val pendingRpcs = ConcurrentHashMap<String, CompletableDeferred<JSONObject?>>()

    @Volatile private var appContext: Context? = null
    @Volatile private var activeSocket: WebSocket? = null
    @Volatile private var activeConfigKey: String = ""
    @Volatile private var activeAesKey: ByteArray? = null
    @Volatile private var uiListeningCount: Int = 0
    @Volatile private var playbackActive: Boolean = false
    @Volatile private var listenAlongActive: Boolean = false

    private var reconnectJob: Job? = null
    private var heartbeatJob: Job? = null
    private var idleDisconnectJob: Job? = null
    private var reconnectAttempt = 0

    // ── 工具与判定 ───────────────────────────────────────────────

    fun isCloudDevice(device: DiscoveredDevice): Boolean =
        device.host == CLOUD_HOST_SENTINEL

    /** 合并局域网在线设备与云中继在线设备：同一 deviceId 自动优先走局域网（延迟更低且支持无损串流）。 */
    internal fun mergeOnlinePeers(
        lanPeers: List<DiscoveredDevice>,
        cloudPeers: List<DiscoveredDevice>
    ): List<DiscoveredDevice> {
        val lanIds = lanPeers.map { it.deviceId }.toHashSet()
        return lanPeers + cloudPeers.filter { it.deviceId !in lanIds }
    }

    fun isEnabled(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_ENABLED, false)

    fun getUrl(context: Context): String =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_URL, "").orEmpty().trim()

    fun getSecret(context: Context): String =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_SECRET, "").orEmpty().trim()

    fun isConfigured(context: Context): Boolean =
        isEnabled(context) && normalizeHttpBaseUrl(getUrl(context)).isNotBlank() && getSecret(context).length >= 8

    fun generateSecret(): String {
        val bytes = ByteArray(24)
        secureRandom.nextBytes(bytes)
        return Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    /** 将中继地址 + 端到端密钥打包成单串分享码，另一台手机一键粘贴即可完成全部配置。 */
    internal fun encodeShareConfig(rawUrl: String, secret: String): String {
        val u = normalizeHttpBaseUrl(rawUrl)
        val s = secret.trim()
        if (u.isBlank() || s.isBlank()) return ""
        val encU = java.net.URLEncoder.encode(u, "UTF-8")
        val encS = java.net.URLEncoder.encode(s, "UTF-8")
        return "auralis-relay://v1?u=$encU&s=$encS"
    }

    /** 解析单串分享码 `auralis-relay://v1?u=...&s=...`，返回 Pair(url, secret)。 */
    internal fun decodeShareConfig(raw: String): Pair<String, String>? = runCatching {
        val t = raw.trim()
        if (!t.startsWith("auralis-relay://", ignoreCase = true)) return@runCatching null
        val query = t.substringAfter('?', "")
        if (query.isBlank()) return@runCatching null
        val params = query.split('&').mapNotNull { part ->
            val idx = part.indexOf('=')
            if (idx <= 0) null
            else java.net.URLDecoder.decode(part.substring(0, idx), "UTF-8") to
                java.net.URLDecoder.decode(part.substring(idx + 1), "UTF-8")
        }.toMap()
        val u = normalizeHttpBaseUrl(params["u"].orEmpty())
        val s = params["s"].orEmpty().trim()
        if (u.isNotBlank() && s.length >= 8) u to s else null
    }.getOrNull()

    internal fun normalizeHttpBaseUrl(raw: String): String {
        val trimmed = raw.trim().trimEnd('/')
        if (trimmed.isBlank()) return ""
        val withScheme = when {
            trimmed.startsWith("https://", ignoreCase = true) -> trimmed
            trimmed.startsWith("http://", ignoreCase = true) -> trimmed
            trimmed.startsWith("wss://", ignoreCase = true) -> "https://" + trimmed.substring(6)
            trimmed.startsWith("ws://", ignoreCase = true) -> "http://" + trimmed.substring(5)
            else -> "https://$trimmed"
        }
        // Strip accidental /relay/... or /health suffix pasted by user
        val clean = withScheme
            .substringBefore("/relay/")
            .substringBefore("/health")
            .trimEnd('/')
        return if (clean.length > 8 && clean.contains('.')) clean else ""
    }

    internal fun buildWebSocketUrl(rawBaseUrl: String, roomId: String, deviceId: String): String {
        val httpBase = normalizeHttpBaseUrl(rawBaseUrl)
        if (httpBase.isBlank()) return ""
        val wsBase = when {
            httpBase.startsWith("https://", ignoreCase = true) -> "wss://" + httpBase.substring(8)
            httpBase.startsWith("http://", ignoreCase = true) -> "ws://" + httpBase.substring(7)
            else -> "wss://$httpBase"
        }
        val safeDevId = sanitizeDeviceId(deviceId)
        return "$wsBase/relay/$roomId?deviceId=$safeDevId"
    }

    private fun sanitizeDeviceId(raw: String): String =
        raw.replace(Regex("[^a-zA-Z0-9._-]"), "_").take(60).ifBlank { "auralis_dev" }

    // ── 端到端加密（SHA-256 派生 + AES-256-GCM）──────────────────

    internal fun deriveRoomId(secret: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest((ROOM_SALT + secret.trim()).toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    internal fun deriveAesKey(secret: String): ByteArray =
        MessageDigest.getInstance("SHA-256")
            .digest((KEY_SALT + secret.trim()).toByteArray(Charsets.UTF_8))

    internal fun encryptPayload(plainUtf8: String, keyBytes: ByteArray): Pair<String, String> {
        val iv = ByteArray(12)
        secureRandom.nextBytes(iv)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(128, iv))
        val ct = cipher.doFinal(plainUtf8.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(iv, Base64.NO_WRAP) to Base64.encodeToString(ct, Base64.NO_WRAP)
    }

    internal fun decryptPayload(ivB64: String, ctB64: String, keyBytes: ByteArray): String? = runCatching {
        val iv = Base64.decode(ivB64, Base64.DEFAULT)
        val ct = Base64.decode(ctB64, Base64.DEFAULT)
        if (iv.size != 12 || ct.size < 16) return@runCatching null
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(128, iv))
        String(cipher.doFinal(ct), Charsets.UTF_8)
    }.getOrNull()

    // ── 健康检查（设置页「测试连通」）────────────────────────────

    suspend fun testHealth(rawUrl: String): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val base = normalizeHttpBaseUrl(rawUrl)
        if (base.isBlank()) return@withContext false to "Invalid URL"
        runCatching {
            val req = Request.Builder().url("$base/health").get().build()
            healthClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use false to "HTTP ${resp.code}"
                val body = resp.body?.string().orEmpty()
                val obj = runCatching { JSONObject(body) }.getOrNull()
                if (obj?.optBoolean("ok", false) == true &&
                    obj.optString("service") == "auralis-cloud-relay"
                ) {
                    true to "OK"
                } else {
                    false to "Unexpected response"
                }
            }
        }.getOrElse { e ->
            false to (e.message ?: "Network error")
        }
    }

    // ── 生命周期与省电休眠管理 ───────────────────────────────────

    fun refreshConfig(context: Context) {
        appContext = context.applicationContext
        if (!isConfigured(context)) {
            disconnect(RelayState.DISABLED)
            return
        }
        val newKey = "${normalizeHttpBaseUrl(getUrl(context))}|${getSecret(context)}"
        if (activeSocket != null && newKey != activeConfigKey) {
            disconnect(RelayState.DISCONNECTED)
        }
        if (uiListeningCount > 0 || playbackActive || listenAlongActive) {
            ensureConnected(context)
        } else {
            if (_connectionState.value == RelayState.DISABLED) {
                _connectionState.value = RelayState.DISCONNECTED
            }
        }
    }

    fun setUiListening(context: Context, listening: Boolean) {
        appContext = context.applicationContext
        synchronized(this) {
            uiListeningCount = if (listening) uiListeningCount + 1 else (uiListeningCount - 1).coerceAtLeast(0)
        }
        evaluateLifecycle(context)
    }

    fun setPlaybackActive(context: Context, playing: Boolean) {
        appContext = context.applicationContext
        playbackActive = playing
        evaluateLifecycle(context)
    }

    fun setListenAlongActive(context: Context?, active: Boolean) {
        val ctx = context?.applicationContext ?: appContext
        listenAlongActive = active
        if (ctx != null) evaluateLifecycle(ctx)
    }

    private fun evaluateLifecycle(context: Context) {
        if (!isConfigured(context)) {
            disconnect(RelayState.DISABLED)
            return
        }
        if (uiListeningCount > 0 || playbackActive || listenAlongActive) {
            idleDisconnectJob?.cancel()
            idleDisconnectJob = null
            ensureConnected(context)
        } else {
            if (idleDisconnectJob?.isActive != true && activeSocket != null) {
                idleDisconnectJob = scope.launch {
                    delay(IDLE_SLEEP_MS)
                    if (uiListeningCount <= 0 && !playbackActive && !listenAlongActive) {
                        Log.i(TAG, "空闲超过 2 分钟，休眠断开 Cloud Relay 省电")
                        disconnect(RelayState.DISCONNECTED)
                    }
                }
            }
        }
    }

    @Synchronized
    fun ensureConnected(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        if (!isConfigured(ctx)) {
            disconnect(RelayState.DISABLED)
            return
        }
        val url = normalizeHttpBaseUrl(getUrl(ctx))
        val secret = getSecret(ctx)
        val cfgKey = "$url|$secret"
        if (activeSocket != null && activeConfigKey == cfgKey &&
            (_connectionState.value == RelayState.CONNECTED || _connectionState.value == RelayState.CONNECTING)
        ) {
            return
        }
        closeSocketOnly()
        reconnectJob?.cancel()
        activeConfigKey = cfgKey
        activeAesKey = deriveAesKey(secret)

        val roomId = deriveRoomId(secret)
        val myDeviceId = sanitizeDeviceId(AuralisDeviceId.getId(ctx))
        val wsUrl = buildWebSocketUrl(url, roomId, myDeviceId)
        if (wsUrl.isBlank()) {
            _connectionState.value = RelayState.ERROR
            _lastError.value = "Invalid relay URL"
            return
        }

        _connectionState.value = RelayState.CONNECTING
        _lastError.value = null
        val req = Request.Builder().url(wsUrl).build()
        activeSocket = wsClient.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (activeSocket !== webSocket) {
                    webSocket.close(1000, "Superseded")
                    return
                }
                reconnectAttempt = 0
                _connectionState.value = RelayState.CONNECTED
                _lastError.value = null
                Log.i(TAG, "Cloud Relay 已连接")
                webSocket.send(JSONObject().apply { put("type", "hello") }.toString())
                startHeartbeatLoop(webSocket)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (activeSocket !== webSocket) return
                handleIncomingFrame(ctx, webSocket, text)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (activeSocket !== webSocket) return
                handleSocketDrop(ctx, if (code == 1000) null else "Closed ($code)")
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (activeSocket !== webSocket) return
                Log.w(TAG, "Cloud Relay 连接断开: ${t.message}")
                handleSocketDrop(ctx, t.message ?: "Connection failed")
            }
        })
    }

    @Synchronized
    fun disconnect(targetState: RelayState = RelayState.DISCONNECTED) {
        reconnectJob?.cancel()
        reconnectJob = null
        idleDisconnectJob?.cancel()
        idleDisconnectJob = null
        closeSocketOnly()
        _onlinePeers.value = emptyList()
        _connectionState.value = targetState
        if (targetState == RelayState.DISABLED) _lastError.value = null
        pendingRpcs.values.forEach { it.complete(null) }
        pendingRpcs.clear()
    }

    private fun closeSocketOnly() {
        heartbeatJob?.cancel()
        heartbeatJob = null
        val old = activeSocket
        activeSocket = null
        runCatching { old?.close(1000, "Client disconnect") }
    }

    private fun startHeartbeatLoop(ws: WebSocket) {
        heartbeatJob?.cancel()
        heartbeatJob = scope.launch {
            while (isActive && activeSocket === ws) {
                delay(PING_INTERVAL_MS)
                runCatching {
                    ws.send(JSONObject().apply { put("type", "ping") }.toString())
                }
            }
        }
    }

    private fun handleSocketDrop(ctx: Context, errorMsg: String?) {
        closeSocketOnly()
        _onlinePeers.value = emptyList()
        pendingRpcs.values.forEach { it.complete(null) }
        pendingRpcs.clear()

        if (!isConfigured(ctx)) {
            _connectionState.value = RelayState.DISABLED
            return
        }
        _connectionState.value = if (errorMsg != null) RelayState.ERROR else RelayState.DISCONNECTED
        _lastError.value = errorMsg

        if (uiListeningCount > 0 || playbackActive || listenAlongActive) {
            val backoffMs = when (reconnectAttempt) {
                0 -> 1_200L
                1 -> 2_500L
                2 -> 5_000L
                3 -> 10_000L
                else -> 20_000L
            }
            reconnectAttempt = (reconnectAttempt + 1).coerceAtMost(5)
            reconnectJob?.cancel()
            reconnectJob = scope.launch {
                delay(backoffMs)
                if (isConfigured(ctx) && (uiListeningCount > 0 || playbackActive || listenAlongActive)) {
                    ensureConnected(ctx)
                }
            }
        }
    }

    // ── 入站帧解析与 RPC 分发 ────────────────────────────────────

    private fun handleIncomingFrame(ctx: Context, ws: WebSocket, raw: String) {
        val env = runCatching { JSONObject(raw) }.getOrNull() ?: return
        val type = env.optString("type")
        val myId = sanitizeDeviceId(AuralisDeviceId.getId(ctx))

        when (type) {
            "presence" -> {
                val arr = env.optJSONArray("peers") ?: return
                val boundMap = BoundDeviceStore.getAll(ctx).associateBy { sanitizeDeviceId(it.deviceId) }
                val peers = mutableListOf<DiscoveredDevice>()
                for (i in 0 until arr.length()) {
                    val pid = arr.optString(i).trim()
                    if (pid.isBlank() || pid == myId) continue
                    val knownName = peerNames[pid]
                        ?: boundMap[pid]?.displayName
                        ?: pid
                    peers.add(
                        DiscoveredDevice(
                            deviceId = pid,
                            deviceName = knownName,
                            host = CLOUD_HOST_SENTINEL,
                            port = 0,
                            reachable = true,
                            everReachable = true,
                            viaNsd = false,
                            hostingRoom = peerHostingMap[pid] ?: false,
                            authToken = CLOUD_TOKEN_SENTINEL
                        )
                    )
                }
                _onlinePeers.value = peers
                // 主动向在线同伴拉取一次 status 以同步真实设备名与「允许一起听」房主开关状态
                peers.forEach { peer ->
                    scope.launch { fetchStatus(peer.deviceId) }
                }
            }

            "rpc_res" -> {
                val reqId = env.optString("reqId")
                val deferred = pendingRpcs.remove(reqId) ?: return
                val key = activeAesKey ?: run { deferred.complete(null); return }
                val plain = decryptPayload(env.optString("iv"), env.optString("ct"), key)
                val obj = plain?.let { runCatching { JSONObject(it) }.getOrNull() }
                deferred.complete(obj)
            }

            "rpc_req" -> {
                val from = env.optString("from").trim()
                val reqId = env.optString("reqId").trim()
                val key = activeAesKey ?: return
                if (from.isBlank() || reqId.isBlank()) return
                val plain = decryptPayload(env.optString("iv"), env.optString("ct"), key) ?: return
                val body = runCatching { JSONObject(plain) }.getOrNull() ?: return
                scope.launch {
                    val result = executeIncomingRpc(ctx, body)
                    sendEncryptedFrame(ws, key, "rpc_res", to = from, reqId = reqId, payload = result)
                }
            }
        }
    }

    private fun updatePeerMeta(deviceId: String, name: String, hostingRoom: Boolean?) {
        if (name.isNotBlank()) peerNames[deviceId] = name
        if (hostingRoom != null) peerHostingMap[deviceId] = hostingRoom
        _onlinePeers.value = _onlinePeers.value.map { d ->
            if (d.deviceId == deviceId) {
                d.copy(
                    deviceName = name.ifBlank { d.deviceName },
                    hostingRoom = hostingRoom ?: d.hostingRoom
                )
            } else d
        }
    }

    private fun sendEncryptedFrame(
        ws: WebSocket,
        key: ByteArray,
        type: String,
        to: String,
        reqId: String,
        payload: JSONObject
    ): Boolean {
        val (iv, ct) = encryptPayload(payload.toString(), key)
        val env = JSONObject().apply {
            put("type", type)
            put("to", to)
            put("reqId", reqId)
            put("iv", iv)
            put("ct", ct)
        }
        return runCatching { ws.send(env.toString()) }.getOrDefault(false)
    }

    // ── 本地执行来自公网同伴的加密 RPC ───────────────────────────

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private suspend fun executeIncomingRpc(ctx: Context, req: JSONObject): JSONObject {
        val op = req.optString("op")
        return when (op) {
            "status" -> {
                val st = PlaybackService.instance?.getRemotePlaybackStatus()
                    ?: RemotePlaybackStatus(deviceName = AuralisDeviceId.getName(ctx))
                JSONObject().apply {
                    put("ok", true)
                    put("hostingRoom", RoomManager.isHosting.value)
                    put("data", st.toJson())
                }
            }

            "room_state" -> {
                val state = RoomManager.hostState.value
                if (RoomManager.isHosting.value && state != null) {
                    val age = (System.currentTimeMillis() - state.updatedAtMs).coerceAtLeast(0L)
                    // Cloud 版一起听仅匹配访客本机曲库，不传局域网串流 Key
                    val cloudState = state.copy(stateAgeMs = age, streamKey = "")
                    JSONObject().apply {
                        put("ok", true)
                        put("data", encodeRoomStateJson(cloudState))
                    }
                } else {
                    JSONObject().apply { put("ok", false) }
                }
            }

            "queue" -> {
                val q = PlaybackService.instance?.getRemoteQueueSnapshot(maxItems = 50)
                    ?: RemoteQueueSnapshot()
                JSONObject().apply {
                    put("ok", true)
                    put("data", q.toJson())
                }
            }

            "library" -> {
                val page = queryLocalLibraryForRemote(
                    ctx = ctx,
                    query = req.optString("q"),
                    sort = req.optString("sort"),
                    asc = req.optBoolean("asc", true),
                    limit = req.optInt("limit", 60),
                    offset = req.optInt("offset", 0)
                )
                JSONObject().apply {
                    put("ok", true)
                    put("data", page.toJson())
                }
            }

            "cover" -> {
                val b64 = encodeCurrentCoverThumbnail(ctx, req.optString("streamKey"))
                JSONObject().apply {
                    put("ok", !b64.isNullOrBlank())
                    if (!b64.isNullOrBlank()) put("jpegB64", b64)
                }
            }

            "command" -> {
                val cmdObj = req.optJSONObject("cmd")
                    ?: return JSONObject().apply { put("ok", false) }
                val cmd = RemoteCommandRequest.fromJson(cmdObj)
                var svc = PlaybackService.instance
                if (svc == null) {
                    runCatching {
                        ctx.startService(android.content.Intent(ctx, PlaybackService::class.java))
                    }
                    repeat(15) {
                        svc = PlaybackService.instance
                        if (svc != null) return@repeat
                        delay(100L)
                    }
                }
                val ok = svc?.executeRemoteCommand(cmd) ?: false
                JSONObject().apply { put("ok", ok) }
            }

            else -> JSONObject().apply { put("ok", false) }
        }
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private suspend fun queryLocalLibraryForRemote(
        ctx: Context,
        query: String,
        sort: String,
        asc: Boolean,
        limit: Int,
        offset: Int
    ): RemoteLibraryPage = withContext(Dispatchers.IO) {
        val allSongs = runCatching {
            AppDatabase.getDatabase(ctx).songDao().getAllSongs().first()
        }.getOrDefault(emptyList())
        val trimmedQ = query.trim()
        val filtered = if (trimmedQ.isBlank()) {
            allSongs
        } else {
            val lq = trimmedQ.lowercase(Locale.ROOT)
            allSongs.filter { s ->
                s.title.lowercase(Locale.ROOT).contains(lq) ||
                    s.artist.lowercase(Locale.ROOT).contains(lq) ||
                    s.album.lowercase(Locale.ROOT).contains(lq)
            }
        }
        val sorted = when (sort.lowercase(Locale.ROOT)) {
            "artist" -> if (asc) filtered.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.artist })
                else filtered.sortedWith(compareByDescending(String.CASE_INSENSITIVE_ORDER) { it.artist })
            "album" -> if (asc) filtered.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.album })
                else filtered.sortedWith(compareByDescending(String.CASE_INSENSITIVE_ORDER) { it.album })
            "date" -> if (asc) filtered.sortedBy { it.dateModified } else filtered.sortedByDescending { it.dateModified }
            "duration" -> if (asc) filtered.sortedBy { it.duration } else filtered.sortedByDescending { it.duration }
            "plays" -> if (asc) filtered.sortedBy { it.playCount } else filtered.sortedByDescending { it.playCount }
            else -> if (asc) filtered.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.title })
                else filtered.sortedWith(compareByDescending(String.CASE_INSENSITIVE_ORDER) { it.title })
        }
        val safeLimit = limit.coerceIn(1, 80)
        val safeOffset = offset.coerceAtLeast(0)
        val slice = sorted.drop(safeOffset).take(safeLimit).mapIndexed { idx, s ->
            val quick = AudioCache.quickSpec(s)
            RemoteTrackItem(
                title = s.title,
                artist = s.artist,
                album = s.album,
                fileName = DriveSyncManager.LocalSongResolver.extractFileName(s.data),
                durationMs = s.duration,
                streamKey = "", // Cloud 模式下不暴露局域网串流 Key
                format = File(s.data).extension.lowercase(),
                sampleRate = if (s.samplingRate > 0) s.samplingRate else quick.sampleRate,
                bitDepth = if (s.bitDepth > 0) s.bitDepth else quick.bitDepth,
                bitRate = quick.bitRate,
                channels = quick.channels.coerceAtLeast(1),
                queueIndex = safeOffset + idx
            )
        }
        RemoteLibraryPage(totalCount = filtered.size, items = slice)
    }

    @Volatile private var cachedThumbPath: String = ""
    @Volatile private var cachedThumbB64: String? = null

    /** 生成 160px 低流量 JPEG 缩略封面（~5–8 KB），跨 5G 网络秒开几乎零流量消耗。 */
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private suspend fun encodeCurrentCoverThumbnail(ctx: Context, streamKey: String): String? =
        withContext(Dispatchers.IO) {
            val path = AuralisServer.resolvePinnedTrack(streamKey)
                ?: PlaybackService.instance?.currentTrackMediaId().orEmpty()
            if (path.isBlank()) return@withContext null
            if (path == cachedThumbPath && !cachedThumbB64.isNullOrBlank()) return@withContext cachedThumbB64
            val bmp: Bitmap? = runCatching {
                CoverArtCache.getHiResFromMemory(path)?.asAndroidBitmap()
            }.getOrNull()
                ?: runCatching {
                    PlayerStateHolder.coverBitmap.value
                        ?.takeIf { PlayerStateHolder.currentPath == path }
                        ?.asAndroidBitmap()
                }.getOrNull()
                ?: if (!path.startsWith("http://") && !path.startsWith("https://")) {
                    runCatching { CoverArtCache.loadAnyLocal(ctx, path) }.getOrNull()
                } else null
            val src = bmp ?: return@withContext null
            val maxDim = 160
            val scale = minOf(1f, maxDim.toFloat() / maxOf(src.width, src.height).coerceAtLeast(1))
            val scaled = if (scale < 0.99f) {
                Bitmap.createScaledBitmap(
                    src,
                    (src.width * scale).toInt().coerceAtLeast(1),
                    (src.height * scale).toInt().coerceAtLeast(1),
                    true
                )
            } else src
            val baos = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, 72, baos)
            val b64 = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
            cachedThumbPath = path
            cachedThumbB64 = b64
            b64
        }

    // ── 出站加密 RPC（供 AuralisRemoteClient 透明调用）─────────────

    private suspend fun sendRpc(
        peerDeviceId: String,
        payload: JSONObject,
        timeoutMs: Long = 5_000L
    ): JSONObject? {
        val ws = activeSocket ?: return null
        val key = activeAesKey ?: return null
        if (_connectionState.value != RelayState.CONNECTED) return null
        val reqId = UUID.randomUUID().toString().take(12)
        val deferred = CompletableDeferred<JSONObject?>()
        pendingRpcs[reqId] = deferred
        val sent = sendEncryptedFrame(ws, key, "rpc_req", to = peerDeviceId, reqId = reqId, payload = payload)
        if (!sent) {
            pendingRpcs.remove(reqId)
            return null
        }
        return try {
            withTimeoutOrNull(timeoutMs) { deferred.await() }
        } finally {
            pendingRpcs.remove(reqId)
        }
    }

    internal fun encodeRoomStateJson(state: RoomManager.RoomState): JSONObject = JSONObject().apply {
        put("hostDeviceId", state.hostDeviceId)
        put("hostDeviceName", state.hostDeviceName)
        put("filename", state.filename)
        put("title", state.title)
        put("artist", state.artist)
        put("positionMs", state.positionMs)
        put("durationMs", state.durationMs)
        put("isPlaying", state.isPlaying)
        put("updatedAtMs", state.updatedAtMs)
        put("stateAgeMs", state.stateAgeMs)
        put("album", state.album)
    }

    internal fun decodeRoomStateJson(o: JSONObject): RoomManager.RoomState? {
        val filename = o.optString("filename")
        val title = o.optString("title")
        if (filename.isBlank() && title.isBlank()) return null
        return RoomManager.RoomState(
            hostDeviceId = o.optString("hostDeviceId"),
            hostDeviceName = o.optString("hostDeviceName"),
            filename = filename,
            title = title,
            artist = o.optString("artist"),
            positionMs = o.optLong("positionMs", 0L).coerceAtLeast(0L),
            durationMs = o.optLong("durationMs", 0L).coerceAtLeast(0L),
            isPlaying = o.optBoolean("isPlaying", false),
            updatedAtMs = o.optLong("updatedAtMs", System.currentTimeMillis()),
            stateAgeMs = o.optLong("stateAgeMs", 0L).coerceAtLeast(0L),
            streamKey = "",
            album = o.optString("album")
        )
    }

    suspend fun fetchStatus(peerDeviceId: String): RemotePlaybackStatus? {
        val res = sendRpc(peerDeviceId, JSONObject().apply { put("op", "status") }, timeoutMs = 4_000L)
            ?: return null
        val data = res.optJSONObject("data") ?: return null
        val st = RemotePlaybackStatus.fromJson(data)
        val hosting = if (res.has("hostingRoom")) res.optBoolean("hostingRoom", false) else null
        updatePeerMeta(peerDeviceId, st.deviceName, hosting)
        return st
    }

    /** 跨公网拉取房主「一起听」实时播放进度，并附带真实往返 RTT 供访客毫秒级对齐。 */
    suspend fun fetchRoomState(peerDeviceId: String): Pair<RoomManager.RoomState, Long>? {
        val t0 = android.os.SystemClock.elapsedRealtime()
        val res = sendRpc(peerDeviceId, JSONObject().apply { put("op", "room_state") }, timeoutMs = 4_500L)
            ?: return null
        val rtt = (android.os.SystemClock.elapsedRealtime() - t0).coerceAtLeast(0L)
        if (!res.optBoolean("ok", false)) return null
        val data = res.optJSONObject("data") ?: return null
        val state = decodeRoomStateJson(data) ?: return null
        return state to rtt
    }

    /** 静默并发刷新所有云端在线同伴的「允许一起听」状态。 */
    suspend fun refreshPeerHostingStates() = coroutineScope {
        _onlinePeers.value.map { peer ->
            async { fetchStatus(peer.deviceId) }
        }.awaitAll()
    }

    suspend fun fetchQueue(peerDeviceId: String): RemoteQueueSnapshot? {
        val res = sendRpc(peerDeviceId, JSONObject().apply { put("op", "queue") }, timeoutMs = 5_000L)
            ?: return null
        val data = res.optJSONObject("data") ?: return null
        return RemoteQueueSnapshot.fromJson(data)
    }

    suspend fun searchLibrary(
        peerDeviceId: String,
        query: String,
        sort: String,
        asc: Boolean,
        limit: Int,
        offset: Int
    ): RemoteLibraryPage? {
        val req = JSONObject().apply {
            put("op", "library")
            put("q", query)
            put("sort", sort)
            put("asc", asc)
            put("limit", limit)
            put("offset", offset)
        }
        val res = sendRpc(peerDeviceId, req, timeoutMs = 6_000L) ?: return null
        val data = res.optJSONObject("data") ?: return null
        return RemoteLibraryPage.fromJson(data)
    }

    suspend fun fetchCover(peerDeviceId: String, streamKey: String = ""): ImageBitmap? {
        val req = JSONObject().apply {
            put("op", "cover")
            if (streamKey.isNotBlank()) put("streamKey", streamKey)
        }
        val res = sendRpc(peerDeviceId, req, timeoutMs = 5_000L) ?: return null
        val b64 = res.optString("jpegB64").trim()
        if (b64.isBlank()) return null
        return runCatching {
            val bytes = Base64.decode(b64, Base64.DEFAULT)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
        }.getOrNull()
    }

    suspend fun sendCommand(peerDeviceId: String, cmd: RemoteCommandRequest): Boolean {
        val req = JSONObject().apply {
            put("op", "command")
            put("cmd", cmd.toJson())
        }
        val res = sendRpc(peerDeviceId, req, timeoutMs = 6_000L) ?: return false
        return res.optBoolean("ok", false)
    }
}
