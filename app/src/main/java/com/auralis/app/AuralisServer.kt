package com.auralis.app

import android.content.Context
import android.util.Base64
import android.util.Log
import androidx.compose.ui.graphics.asAndroidBitmap
import com.google.gson.Gson
import fi.iki.elonen.NanoHTTPD
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import java.io.File
import java.io.FileInputStream

// 收到对方推送的歌曲请求
// 一批里的单首歌
data class PushItem(
    val filename: String,
    val title: String,
    val artist: String,
    val size: Long,        // 字节数：接收方靠它算总进度，不依赖 HTTP 响应头
    val hasLrc: Boolean
)

data class PushRequest(
    val senderName: String,
    val senderDeviceId: String,
    val senderIp: String,
    // 下面这几项是"第一首歌"的信息，保留是为了兼容还没升级的旧版接收方（它们只认单曲字段）
    val songTitle: String,
    val artist: String,
    val filename: String,
    val hasLrc: Boolean,
    val coverBase64: String = "",
    // 新版：一次推送整批歌曲。旧版发送方没有这个字段，Gson 反序列化后会是 null，所以用可空类型
    val items: List<PushItem>? = null,
    // 发送方本机临时/配对令牌，供接收方回连下载音频与歌词时鉴权
    val downloadToken: String = "",
    // 发送方同子网 IPv4（避免双栈设备走 IPv6 路由器回环导致传输明显变慢，兼容旧版可为空）
    val senderIpv4: String = ""
) {
    /** 统一取歌曲列表：新版用 items，旧版退化成只有一首。 */
    fun allItems(): List<PushItem> =
        items?.takeIf { it.isNotEmpty() } ?: listOf(PushItem(filename, songTitle, artist, 0L, hasLrc))
}

object AuralisPushManager {
    // 以前这里只有一个槽位：对方一次选 3 首歌，推送 200ms 一条地来，后一条直接覆盖前一条，
    // 接收方最多只能看到最后一首；而且处理完第一首调用 consume() 还会把后面到的也清掉。
    // 现在改成队列：来一条排一条，处理完一条再弹下一条。
    private val queue = ArrayDeque<PushRequest>()
    private val _incoming = MutableStateFlow<PushRequest?>(null)
    val incoming: StateFlow<PushRequest?> = _incoming.asStateFlow()

    @Synchronized
    fun post(req: PushRequest) {
        fun same(a: PushRequest) = a.senderDeviceId == req.senderDeviceId &&
                a.allItems().map { it.filename } == req.allItems().map { it.filename }
        if (_incoming.value?.let(::same) == true || queue.any(::same)) return // 重复推送忽略
        queue.addLast(req)
        if (_incoming.value == null) _incoming.value = queue.removeFirstOrNull()
    }

    /** 当前这条处理完了（接收或拒绝），轮到队列里的下一条。 */
    @Synchronized
    fun consume() { _incoming.value = queue.removeFirstOrNull() }
}

/**
 * 一键屏幕确认配对管理器（类似 AirDrop / Apple TV）：
 * 接收方收到 /auralis/pair/request 后弹出毛玻璃确认卡，用户点「允许」立即签发 Token 并双向绑定，
 * 彻底告别手输 6 位数字 PIN。
 */
data class IncomingPairRequest(
    val requestId: String,
    val requesterDeviceId: String,
    val requesterName: String,
    val verifyCode: String,
    val requesterIp: String,
    val requesterPort: Int,
    val requesterToken: String,
    val createdAtMs: Long = System.currentTimeMillis()
)

object AuralisPairRequestManager {
    enum class Decision { PENDING, APPROVED, REJECTED }

    private class Entry(val req: IncomingPairRequest, @Volatile var decision: Decision = Decision.PENDING)

    private val entries = java.util.concurrent.ConcurrentHashMap<String, Entry>()
    private val _pendingDialog = MutableStateFlow<IncomingPairRequest?>(null)
    val pendingDialog: StateFlow<IncomingPairRequest?> = _pendingDialog.asStateFlow()

    private const val TTL_MS = 60_000L

    @Synchronized
    fun submit(req: IncomingPairRequest) {
        pruneExpired()
        entries[req.requestId] = Entry(req)
        if (_pendingDialog.value == null) {
            _pendingDialog.value = req
        }
    }

    @Synchronized
    fun getDecision(requestId: String): Decision? {
        pruneExpired()
        return entries[requestId]?.decision
    }

    @Synchronized
    fun approve(context: Context, requestId: String) {
        val entry = entries[requestId] ?: return
        entry.decision = Decision.APPROVED
        val r = entry.req
        val cleanIp = NsdHelper.normalizeLanHost(r.requesterIp)
        // 顺手双向绑定对方（若对方附带了 requesterToken），一次确认双向互认！
        if (r.requesterDeviceId.isNotBlank() && r.requesterToken.isNotBlank()) {
            BoundDeviceStore.bind(
                context,
                BoundDevice(
                    deviceId = r.requesterDeviceId,
                    displayName = r.requesterName.ifBlank { cleanIp.ifBlank { r.requesterDeviceId } },
                    lastSeenMs = System.currentTimeMillis(),
                    authToken = r.requesterToken,
                    lastIp = cleanIp
                )
            )
            if (cleanIp.isNotBlank()) {
                NsdHelper.registerDirectPeer(
                    context,
                    DiscoveredDevice(
                        deviceId = r.requesterDeviceId,
                        deviceName = r.requesterName.ifBlank { cleanIp },
                        host = cleanIp,
                        port = r.requesterPort.takeIf { it > 0 } ?: AuralisServer.PORT,
                        reachable = true,
                        everReachable = true,
                        viaNsd = false,
                        authToken = r.requesterToken
                    )
                )
            } else {
                NsdHelper.updateAuthToken(r.requesterDeviceId, r.requesterToken)
            }
        }
        advanceQueue(requestId)
    }

    @Synchronized
    fun reject(requestId: String) {
        entries[requestId]?.decision = Decision.REJECTED
        advanceQueue(requestId)
    }

    private fun advanceQueue(finishedId: String) {
        if (_pendingDialog.value?.requestId == finishedId) {
            pruneExpired()
            _pendingDialog.value = entries.values
                .firstOrNull { it.decision == Decision.PENDING }
                ?.req
        }
    }

    private fun pruneExpired() {
        val cutoff = System.currentTimeMillis() - TTL_MS
        entries.entries.removeIf { it.value.req.createdAtMs < cutoff }
        if (_pendingDialog.value?.let { it.createdAtMs < cutoff } == true) {
            _pendingDialog.value = entries.values.firstOrNull { it.decision == Decision.PENDING }?.req
        }
    }
}

/**
 * NanoHTTPD 2.3.1 在每个新连接的 HTTPSession 构造函数里（NanoHTTPD.java 第 652 行）调用 inetAddress.getHostName()，
 * 也就是对客户端 IP 做【反向 DNS 查询】。它发生在读取请求之前、在处理这个连接的线程里：
 * DNS 查询没返回，这个连接就一个字节都不会回应。
 *
 * 手机在热点 / Wi-Fi 下开着移动数据时，这个查询要经过移动数据的 DNS，对 192.168.x.x 这样的私有地址
 * 常常要等好几秒才超时；关掉移动数据则立刻失败。症状正好是：
 *   · 连接能建立，但请求"超时没有应答"（read_timeout）；
 *   · 只要开着 data 就连不上、关了 data 就正常；
 *   · 对 IPv6 全局地址反而很快（反向查询方式不同）；
 *   · 每个下载请求的开头都会卡一下，进度条"有时不动"；"一起听"每 1.5 秒一次的轮询也会被拖垮。
 *
 * 做法：让 accept() 返回的 Socket 自带主机名（直接用 IP 字符串），getHostName() 就不会再去查 DNS。
 * 我们并不使用客户端主机名，只用 remoteIpAddress。
 */
private class NoReverseDnsServerSocket : java.net.ServerSocket() {
    override fun accept(): java.net.Socket {
        if (isClosed) throw java.net.SocketException("Socket is closed")
        if (!isBound) throw java.net.SocketException("Socket is not bound yet")
        val s = object : java.net.Socket() {
            override fun getInetAddress(): java.net.InetAddress? {
                val a = super.getInetAddress() ?: return null
                return try {
                    java.net.InetAddress.getByAddress(a.hostAddress, a.address)
                } catch (_: Exception) { a }
            }
        }
        implAccept(s)
        // 局域网大文件吞吐调优：关闭 Nagle 延迟并扩大 TCP 收发窗口，消除 16KB 级小包握手停顿
        runCatching { s.tcpNoDelay = true }
        runCatching { s.sendBufferSize = 512 * 1024 }
        runCatching { s.receiveBufferSize = 512 * 1024 }
        runCatching { s.keepAlive = true }
        return s
    }
}

/**
 * 高吞吐定长/断点续传文件响应：
 * NanoHTTPD 2.3.1 默认 Response.sendBody() 内部写死了 16KB 缓冲循环，在手机 5GHz Wi-Fi 上
 * 会制造大量系统调用与内核态切换，明显拖慢 FLAC/DSD 传输速度。
 * 这里直接覆写 send(OutputStream) 使用 256KB 零额外拷贝直写，并在发送期间自动挂接
 * AuralisTransferRuntime 前台保活与锁，避免发送方切出页面/锁屏后传输卡住。
 */
private class FastFileResponse(
    status: NanoHTTPD.Response.IStatus,
    mimeType: String,
    private val file: File,
    private val startOffset: Long,
    private val length: Long,
    private val totalFileLength: Long,
    private val isPartial: Boolean,
    private val appContext: Context,
    private val trackTransferLifecycle: Boolean = true
) : NanoHTTPD.Response(status, mimeType, null, length) {

    override fun send(outputStream: java.io.OutputStream) {
        val statusDesc = status?.description ?: "200 OK"
        val pw = java.io.PrintWriter(
            java.io.BufferedWriter(java.io.OutputStreamWriter(outputStream, Charsets.UTF_8)),
            false
        )
        pw.append("HTTP/1.1 ").append(statusDesc).append(" \r\n")
        if (!mimeType.isNullOrBlank()) {
            printHeader(pw, "Content-Type", mimeType)
        }
        printHeader(pw, "Connection", if (isCloseConnection) "close" else "keep-alive")
        printHeader(pw, "Accept-Ranges", "bytes")
        if (isPartial) {
            val endByte = (startOffset + length - 1L).coerceAtLeast(startOffset)
            printHeader(pw, "Content-Range", "bytes $startOffset-$endByte/$totalFileLength")
        }
        getHeader("Content-Disposition")?.let { printHeader(pw, "Content-Disposition", it) }
        printHeader(pw, "Content-Length", length.toString())
        pw.append("\r\n")
        pw.flush()

        if (requestMethod == NanoHTTPD.Method.HEAD || length <= 0L) {
            outputStream.flush()
            return
        }

        if (trackTransferLifecycle) {
            AuralisTransferRuntime.beginSession(
                appContext,
                appContext.getString(R.string.lan_transfer_sending_file, file.name)
            )
        }
        try {
            FileInputStream(file).use { fis ->
                if (startOffset > 0L) {
                    var rem = startOffset
                    while (rem > 0L) {
                        val skipped = fis.skip(rem)
                        if (skipped <= 0L) break
                        rem -= skipped
                    }
                }
                val buf = ByteArray(256 * 1024)
                var remaining = length
                while (remaining > 0L) {
                    val toRead = minOf(buf.size.toLong(), remaining).toInt()
                    val n = fis.read(buf, 0, toRead)
                    if (n <= 0) break
                    outputStream.write(buf, 0, n)
                    remaining -= n
                }
                outputStream.flush()
            }
        } catch (e: java.io.IOException) {
            // 对端主动取消或断开时静默退出，不打印无意义崩溃栈
            Log.d("AuralisServer", "文件发送中断 ${file.name}: ${e.message}")
        } finally {
            if (trackTransferLifecycle) {
                AuralisTransferRuntime.endSession(appContext)
            }
        }
    }
}

internal fun parseSingleHttpRange(rangeHeader: String?, totalLen: Long): Pair<Long, Long>? {
    if (rangeHeader.isNullOrBlank() || totalLen <= 0L) return null
    val trimmed = rangeHeader.trim()
    if (!trimmed.startsWith("bytes=", ignoreCase = true)) return null
    val spec = trimmed.substring(6).substringBefore(',').trim()
    if (spec.isBlank()) return null
    val dash = spec.indexOf('-')
    if (dash < 0) return null
    val startPart = spec.substring(0, dash).trim()
    val endPart = spec.substring(dash + 1).trim()
    return if (startPart.isEmpty()) {
        val suffix = endPart.toLongOrNull() ?: return null
        if (suffix <= 0L) return null
        val start = (totalLen - suffix).coerceAtLeast(0L)
        start to (totalLen - 1L)
    } else {
        val start = startPart.toLongOrNull() ?: return null
        val end = if (endPart.isEmpty()) totalLen - 1L else (endPart.toLongOrNull() ?: return null).coerceAtMost(totalLen - 1L)
        if (start !in 0L..end || start >= totalLen) return null
        start to end
    }
}

class AuralisServer(
    private val context: Context,
    port: Int = PORT
) : NanoHTTPD(port) {

    init {
        setServerSocketFactory(NanoHTTPD.ServerSocketFactory { NoReverseDnsServerSocket() })
    }

    companion object {
        const val PORT = 5001
        const val HEADER_TOKEN = "X-Auralis-Token"
        const val HEADER_PIN = "X-Auralis-Pin"
        private const val PREF_FILE = "MusicSyncPrefs"
        private const val KEY_LAN_TOKEN = "auralis_lan_token"
        private const val KEY_LAN_PIN = "auralis_lan_pin"
        private const val TAG = "AuralisServer"
        private val secureRandom = java.security.SecureRandom()

        @Volatile private var instance: AuralisServer? = null

        @Synchronized
        fun getLanToken(context: Context): String {
            val prefs = context.applicationContext.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
            val existing = prefs.getString(KEY_LAN_TOKEN, null)
            if (!existing.isNullOrBlank()) return existing
            val bytes = ByteArray(16)
            secureRandom.nextBytes(bytes)
            val created = bytes.joinToString("") { "%02x".format(it) }
            prefs.edit().putString(KEY_LAN_TOKEN, created).apply()
            return created
        }

        @Synchronized
        fun getPairingPin(context: Context): String {
            val prefs = context.applicationContext.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
            val existing = prefs.getString(KEY_LAN_PIN, null)
            if (!existing.isNullOrBlank() && existing.length == 6) return existing
            val created = (100000 + secureRandom.nextInt(900000)).toString()
            prefs.edit().putString(KEY_LAN_PIN, created).apply()
            return created
        }

        @Synchronized
        fun rotateCredentials(context: Context): Pair<String, String> {
            val prefs = context.applicationContext.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
            val bytes = ByteArray(16)
            secureRandom.nextBytes(bytes)
            val token = bytes.joinToString("") { "%02x".format(it) }
            val pin = (100000 + secureRandom.nextInt(900000)).toString()
            prefs.edit().putString(KEY_LAN_TOKEN, token).putString(KEY_LAN_PIN, pin).apply()
            return token to pin
        }

        internal fun isCredentialValid(
            expectedToken: String,
            expectedPin: String,
            suppliedToken: String?,
            suppliedPin: String?
        ): Boolean {
            if (!suppliedToken.isNullOrBlank() && expectedToken.isNotBlank()) {
                if (java.security.MessageDigest.isEqual(
                        expectedToken.toByteArray(Charsets.UTF_8),
                        suppliedToken.trim().toByteArray(Charsets.UTF_8)
                    )
                ) return true
            }
            if (!suppliedPin.isNullOrBlank() && expectedPin.isNotBlank()) {
                if (java.security.MessageDigest.isEqual(
                        expectedPin.toByteArray(Charsets.UTF_8),
                        suppliedPin.trim().toByteArray(Charsets.UTF_8)
                    )
                ) return true
            }
            return false
        }

        // 允许被下载的文件白名单：文件名 → 绝对路径 + 过期时间。
        // 以前 /auralis/download 可以按文件名下载整个音乐库里的任何歌，同一个 Wi-Fi 里任何设备都能拉；
        // 而且每个请求都要 getAllSongs() 把整张歌曲表读出来再逐个比文件名，歌多的时候很慢。
        // 现在只有"用户刚主动推送给对方"的歌才能下载，查表是 O(1)，不碰数据库。
        private class Offered(val path: String, val expiresAt: Long)
        private val offered = java.util.concurrent.ConcurrentHashMap<String, Offered>()
        private const val OFFER_TTL_MS = 30 * 60 * 1000L

        /** 发送前调用：登记这批歌（以及同名 .lrc）允许在接下来 30 分钟内被对方下载。 */
        fun offer(context: Context, audioPaths: List<String>) {
            // 发送方这边也要保持 CPU/Wi-Fi 不休眠（10 分钟兜底自动释放），
            // 否则对方确认前我这边息屏了，传输会很慢甚至卡住
            TransferLocks.acquire(context, 10 * 60 * 1000L)
            val now = System.currentTimeMillis()
            val expire = now + OFFER_TTL_MS
            offered.entries.removeIf { it.value.expiresAt < now }
            audioPaths.forEach { p ->
                val f = File(p)
                if (!f.exists()) return@forEach
                offered[f.name] = Offered(f.absolutePath, expire)
                val lrc = File(f.parent, "${f.nameWithoutExtension}.lrc")
                if (lrc.exists()) offered[lrc.name] = Offered(lrc.absolutePath, expire)
            }
        }

        /**
         * 只保证有一个服务器在跑。以前每次 MusicAppScreen 重新进入组合（切语言/旋转/Activity 重建）
         * 都会 new 一个新服务器去绑 5001，旧的还占着端口 → BindException，
         * 而它后面的 NsdHelper.register / startDiscovery 也被异常跳过了。
         */
        @Volatile private var dlnaCastNonce: String? = null
        @Volatile private var dlnaCastPath: String? = null

        private class PinnedRemoteTrack(val path: String, val expiresAtMs: Long)
        private val pinnedRemoteTracks = java.util.concurrent.ConcurrentHashMap<String, PinnedRemoteTrack>()
        private const val PINNED_STREAM_TTL_MS = 2 * 60 * 60 * 1000L // 2 hours

        /**
         * 为每首本地音轨生成稳定唯一的不可变 streamKey（基于路径 MD5 前 12 位）并固定映射 2 小时：
         * - 不同歌曲拥有完全不同的 URL / mediaId，彻底杜绝封面、百科、歌词、音质标跨歌串缓存；
         * - 发送方切歌后旧 streamKey 依然指向原文件，ExoPlayer 分段 Range 拉流永不读错文件卡顿。
         */
        fun pinRemoteTrack(context: Context, absolutePath: String): String {
            val f = File(absolutePath)
            if (!f.exists() || !f.canRead()) return ""
            val now = System.currentTimeMillis()
            pinnedRemoteTracks.entries.removeIf { it.value.expiresAtMs < now }
            val key = CoverArtCache.pathToKey(f.absolutePath).take(12)
            pinnedRemoteTracks[key] = PinnedRemoteTrack(f.absolutePath, now + PINNED_STREAM_TTL_MS)
            TransferLocks.acquire(context, 15 * 60 * 1000L)
            return key
        }

        fun resolvePinnedTrack(streamKey: String): String? {
            if (streamKey.isBlank()) return null
            val hit = pinnedRemoteTracks[streamKey] ?: return null
            if (System.currentTimeMillis() > hit.expiresAtMs) {
                pinnedRemoteTracks.remove(streamKey)
                return null
            }
            return hit.path
        }

        fun registerDlnaCastFile(absolutePath: String): String {
            val bytes = ByteArray(16)
            secureRandom.nextBytes(bytes)
            val nonce = bytes.joinToString("") { "%02x".format(it) }
            dlnaCastNonce = nonce
            dlnaCastPath = absolutePath
            return nonce
        }

        fun clearDlnaCast() {
            dlnaCastNonce = null
            dlnaCastPath = null
        }

        @Synchronized
        fun ensureStarted(context: Context) {
            val cur = instance
            if (cur != null && cur.isAlive) return
            val s = AuralisServer(context.applicationContext) // 用 applicationContext，别抓着 Activity 不放
            s.start()
            instance = s
            Log.i(TAG, "AuralisServer 已启动，端口 $PORT")
        }
    }

    private val gson = Gson()

    override fun serve(session: IHTTPSession): Response {
        val uri = session.uri
        val method = session.method

        return try {
            when {
                uri == "/auralis/info" && method == Method.GET ->
                    handleInfo(session)

                uri == "/auralis/pair" && method == Method.POST ->
                    handlePair(session)

                uri == "/auralis/pair/request" && method == Method.POST ->
                    handlePairRequest(session)

                uri == "/auralis/pair/status" && method == Method.GET ->
                    handlePairStatus(session)

                uri == "/auralis/pair/nfc" && method == Method.POST ->
                    if (!isAuthorized(session)) unauthorizedResponse() else handlePairNfcReciprocal(session)

                uri == "/auralis/list" && method == Method.GET ->
                    if (!isAuthorized(session)) unauthorizedResponse() else handleList()

                uri.startsWith("/auralis/download/") && method == Method.GET ->
                    if (!isAuthorized(session)) unauthorizedResponse() else handleDownload(session, uri.removePrefix("/auralis/download/"))

                uri == "/auralis/push" && method == Method.POST ->
                    if (!isAuthorized(session)) unauthorizedResponse() else handlePush(session)

                uri == "/auralis/room/state" && method == Method.GET ->
                    if (!isAuthorized(session)) unauthorizedResponse() else handleRoomState()

                uri == "/auralis/remote/status" && method == Method.GET ->
                    if (!isAuthorized(session)) unauthorizedResponse() else handleRemoteStatus()

                uri == "/auralis/remote/queue" && method == Method.GET ->
                    if (!isAuthorized(session)) unauthorizedResponse() else handleRemoteQueue()

                uri == "/auralis/remote/library" && method == Method.GET ->
                    if (!isAuthorized(session)) unauthorizedResponse() else handleRemoteLibrary(session)

                (uri == "/auralis/remote/cover" || uri.startsWith("/auralis/remote/cover/")) && method == Method.GET ->
                    handleRemoteCover(session, uri.removePrefix("/auralis/remote/cover").removePrefix("/"))

                (uri == "/auralis/remote/stream" || uri.startsWith("/auralis/remote/stream/")) && method == Method.GET ->
                    handleRemoteStream(session, uri.removePrefix("/auralis/remote/stream").removePrefix("/"))

                uri == "/auralis/remote/command" && method == Method.POST ->
                    if (!isAuthorized(session)) unauthorizedResponse() else handleRemoteCommand(session)

                uri.startsWith("/auralis/dlna/") && method == Method.GET ->
                    handleDlnaStream(session, uri.removePrefix("/auralis/dlna/"))

                else -> newFixedLengthResponse(
                    Response.Status.NOT_FOUND, MIME_PLAINTEXT, "Not found"
                )
            }
        } catch (e: Exception) {
            Log.e(TAG, "Server error: ${e.message}")
            newFixedLengthResponse(
                Response.Status.INTERNAL_ERROR, MIME_PLAINTEXT, e.message ?: "Error"
            )
        }
    }

    private fun isAuthorized(session: IHTTPSession): Boolean {
        val suppliedToken = session.headers["x-auralis-token"] ?: session.parms["token"]
        val suppliedPin = session.headers["x-auralis-pin"] ?: session.parms["pin"]
        return isCredentialValid(
            expectedToken = getLanToken(context),
            expectedPin = getPairingPin(context),
            suppliedToken = suppliedToken,
            suppliedPin = suppliedPin
        )
    }

    private fun unauthorizedResponse(): Response =
        newFixedLengthResponse(
            Response.Status.UNAUTHORIZED,
            "application/json; charset=utf-8",
            gson.toJson(mapOf("ok" to false, "error" to "unauthorized"))
        )

    // GET /auralis/info → 设备信息（不暴露鉴权 Token）
    private fun handleInfo(session: IHTTPSession): Response {
        val info = mapOf(
            "deviceId"     to AuralisDeviceId.getId(context),
            "deviceName"   to AuralisDeviceId.getName(context),
            "version"      to BuildConfig.VERSION_NAME,
            "authRequired" to true,
            "hostingRoom"  to RoomManager.isHosting.value
        )
        return jsonResponse(info)
    }

    // POST /auralis/pair/request → 一键弹窗确认配对请求
    private fun handlePairRequest(session: IHTTPSession): Response {
        val body = mutableMapOf<String, String>()
        runCatching { session.parseBody(body) }
        val raw = body["postData"] ?: body.values.firstOrNull()
            ?: return newFixedLengthResponse(Response.Status.BAD_REQUEST, MIME_PLAINTEXT, "Empty body")
        val obj = runCatching { org.json.JSONObject(raw) }.getOrNull()
            ?: return newFixedLengthResponse(Response.Status.BAD_REQUEST, MIME_PLAINTEXT, "Bad JSON")
        val reqId = obj.optString("requestId").trim().ifBlank { java.util.UUID.randomUUID().toString().take(12) }
        val devId = obj.optString("deviceId").trim()
        val devName = obj.optString("deviceName").trim().ifBlank { "AURALIS" }
        val verifyCode = obj.optString("verifyCode").trim().ifBlank { "%03d".format((100..999).random()) }
        val reqIp = NsdHelper.normalizeLanHost(
            obj.optString("requesterIpv4").trim().ifBlank { session.remoteIpAddress ?: "" }
        )
        val reqPort = obj.optInt("requesterPort", PORT)
        val reqToken = obj.optString("requesterToken").trim()
        if (devId.isBlank()) {
            return newFixedLengthResponse(Response.Status.BAD_REQUEST, MIME_PLAINTEXT, "Missing deviceId")
        }
        AuralisPairRequestManager.submit(
            IncomingPairRequest(
                requestId = reqId,
                requesterDeviceId = devId,
                requesterName = devName,
                verifyCode = verifyCode,
                requesterIp = reqIp,
                requesterPort = reqPort,
                requesterToken = reqToken
            )
        )
        return jsonResponse(mapOf("ok" to true, "requestId" to reqId, "status" to "pending"))
    }

    // GET /auralis/pair/status?requestId=... → 轮询对方是否已点击「允许」
    private fun handlePairStatus(session: IHTTPSession): Response {
        val reqId = session.parameters["requestId"]?.firstOrNull()?.trim().orEmpty()
        if (reqId.isBlank()) {
            return newFixedLengthResponse(Response.Status.BAD_REQUEST, MIME_PLAINTEXT, "Missing requestId")
        }
        val decision = AuralisPairRequestManager.getDecision(reqId)
            ?: return jsonResponse(mapOf("status" to "expired"))
        return when (decision) {
            AuralisPairRequestManager.Decision.PENDING -> jsonResponse(mapOf("status" to "pending"))
            AuralisPairRequestManager.Decision.REJECTED -> jsonResponse(mapOf("status" to "rejected"))
            AuralisPairRequestManager.Decision.APPROVED -> jsonResponse(
                mapOf(
                    "status" to "approved",
                    "token" to getLanToken(context),
                    "deviceId" to AuralisDeviceId.getId(context),
                    "deviceName" to AuralisDeviceId.getName(context)
                )
            )
        }
    }

    // POST /auralis/pair/nfc → NFC 碰一碰配对反向登记（调用方已通过物理触碰拿到了本机 Token）
    private fun handlePairNfcReciprocal(session: IHTTPSession): Response {
        val body = mutableMapOf<String, String>()
        runCatching { session.parseBody(body) }
        val raw = body["postData"] ?: body.values.firstOrNull()
            ?: return newFixedLengthResponse(Response.Status.BAD_REQUEST, MIME_PLAINTEXT, "Empty body")
        val obj = runCatching { org.json.JSONObject(raw) }.getOrNull()
            ?: return newFixedLengthResponse(Response.Status.BAD_REQUEST, MIME_PLAINTEXT, "Bad JSON")
        val devId = obj.optString("deviceId").trim()
        val devName = obj.optString("deviceName").trim().ifBlank { "AURALIS" }
        val reqIp = NsdHelper.normalizeLanHost(
            obj.optString("requesterIpv4").trim().ifBlank { session.remoteIpAddress ?: "" }
        )
        val reqPort = obj.optInt("requesterPort", PORT)
        val reqToken = obj.optString("requesterToken").trim()
        if (devId.isBlank() || reqToken.isBlank()) {
            return newFixedLengthResponse(Response.Status.BAD_REQUEST, MIME_PLAINTEXT, "Invalid NFC pair")
        }
        BoundDeviceStore.bind(
            context,
            BoundDevice(
                deviceId = devId,
                displayName = devName,
                lastSeenMs = System.currentTimeMillis(),
                authToken = reqToken,
                lastIp = reqIp
            )
        )
        if (reqIp.isNotBlank()) {
            NsdHelper.registerDirectPeer(
                context,
                DiscoveredDevice(
                    deviceId = devId,
                    deviceName = devName,
                    host = reqIp,
                    port = reqPort.takeIf { it > 0 } ?: PORT,
                    reachable = true,
                    everReachable = true,
                    viaNsd = false,
                    authToken = reqToken
                )
            )
        } else {
            NsdHelper.updateAuthToken(devId, reqToken)
        }
        NfcSongShareManager.notifyNfcPairCompleted(devName)
        return jsonResponse(mapOf("ok" to true))
    }

    // POST /auralis/pair → 用 6 位配对码换取本机 LAN Token（同时支持双向绑定：若对方携带身份与 Token 则同步反向绑定！）
    private fun handlePair(session: IHTTPSession): Response {
        val body = mutableMapOf<String, String>()
        try { session.parseBody(body) } catch (_: Exception) {}
        val rawBody = body["postData"] ?: body.values.firstOrNull()
        val bodyObj = rawBody?.let { runCatching { org.json.JSONObject(it) }.getOrNull() }
        val jsonPin = bodyObj?.optString("pin", "")
        val suppliedPin = session.headers["x-auralis-pin"] ?: session.parms["pin"] ?: jsonPin
        if (!isCredentialValid("", getPairingPin(context), null, suppliedPin)) {
            return unauthorizedResponse()
        }
        // 真·双向绑定：若发起方携带了自己的 deviceId + requesterToken，校验 PIN 通过后立即反向绑定发起方
        if (bodyObj != null) {
            val peerId = bodyObj.optString("deviceId").trim()
            val peerName = bodyObj.optString("deviceName").trim().ifBlank { "AURALIS" }
            val peerToken = bodyObj.optString("requesterToken").trim()
            val peerIp = NsdHelper.normalizeLanHost(
                bodyObj.optString("requesterIpv4").trim().ifBlank { session.remoteIpAddress ?: "" }
            )
            val peerPort = bodyObj.optInt("requesterPort", PORT).takeIf { it > 0 } ?: PORT
            if (peerId.isNotBlank() && peerId != AuralisDeviceId.getId(context) && peerToken.isNotBlank()) {
                BoundDeviceStore.bind(
                    context,
                    BoundDevice(
                        deviceId = peerId,
                        displayName = peerName,
                        lastSeenMs = System.currentTimeMillis(),
                        authToken = peerToken,
                        lastIp = peerIp
                    )
                )
                if (peerIp.isNotBlank()) {
                    NsdHelper.registerDirectPeer(
                        context,
                        DiscoveredDevice(
                            deviceId = peerId,
                            deviceName = peerName,
                            host = peerIp,
                            port = peerPort,
                            reachable = true,
                            everReachable = true,
                            viaNsd = false,
                            authToken = peerToken
                        )
                    )
                } else {
                    NsdHelper.updateAuthToken(peerId, peerToken)
                }
            }
        }
        return jsonResponse(
            mapOf(
                "ok" to true,
                "token" to getLanToken(context),
                "deviceId" to AuralisDeviceId.getId(context),
                "deviceName" to AuralisDeviceId.getName(context)
            )
        )
    }

    // GET /auralis/list → 当前"已登记可下载"的歌曲（不再暴露整个音乐库）
    private fun handleList(): Response {
        val now = System.currentTimeMillis()
        val list = offered.entries
            .filter { it.value.expiresAt > now && !it.key.endsWith(".lrc", ignoreCase = true) }
            .map { (name, o) ->
                mapOf(
                    "filename" to name,
                    "size"     to File(o.path).length(),
                    "md5"      to "",
                    "has_lrc"  to offered.containsKey(File(name).nameWithoutExtension + ".lrc")
                )
            }
        return jsonResponse(list)
    }

    // GET /auralis/download/:filename → 高速 256KB 直写流式传输（支持 Range 断点续传 + 自动保活）
    private fun handleDownload(session: IHTTPSession, filename: String): Response {
        val entry = offered[filename]
        if (entry == null || entry.expiresAt < System.currentTimeMillis()) {
            Log.w(TAG, "拒绝下载未登记/已过期的文件: $filename")
            return newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "Not offered")
        }
        val targetFile = File(entry.path)

        if (!targetFile.exists()) {
            return newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "File not found on disk")
        }

        val mime = when (targetFile.extension.lowercase()) {
            "mp3"  -> "audio/mpeg"
            "flac" -> "audio/flac"
            "wav"  -> "audio/wav"
            "aac"  -> "audio/aac"
            "m4a"  -> "audio/mp4"
            "ogg"  -> "audio/ogg"
            "dsf", "dff" -> "audio/x-dsf"
            "ape"  -> "audio/x-ape"
            "lrc"  -> "text/plain"
            else   -> "application/octet-stream"
        }

        val totalLen = targetFile.length()
        val encodedName = java.net.URLEncoder.encode(targetFile.name, "UTF-8").replace("+", "%20")
        val range = parseSingleHttpRange(session.headers["range"], totalLen)
        val resp = if (range != null) {
            val (start, end) = range
            FastFileResponse(
                status = Response.Status.PARTIAL_CONTENT,
                mimeType = mime,
                file = targetFile,
                startOffset = start,
                length = end - start + 1L,
                totalFileLength = totalLen,
                isPartial = true,
                appContext = context.applicationContext,
                trackTransferLifecycle = !targetFile.extension.equals("lrc", ignoreCase = true)
            )
        } else {
            FastFileResponse(
                status = Response.Status.OK,
                mimeType = mime,
                file = targetFile,
                startOffset = 0L,
                length = totalLen,
                totalFileLength = totalLen,
                isPartial = false,
                appContext = context.applicationContext,
                trackTransferLifecycle = !targetFile.extension.equals("lrc", ignoreCase = true)
            )
        }
        resp.addHeader("Content-Disposition", "attachment; filename*=UTF-8''$encodedName")
        return resp
    }

    // GET /auralis/dlna/:nonce/:filename → 仅限当前 DLNA 投屏会话授权曲目（支持 Range 字节跳转）
    private fun handleDlnaStream(session: IHTTPSession, tail: String): Response {
        val nonce = tail.substringBefore('/', "")
        val expectedNonce = dlnaCastNonce
        val targetPath = dlnaCastPath
        if (expectedNonce.isNullOrBlank() || targetPath.isNullOrBlank() ||
            !java.security.MessageDigest.isEqual(expectedNonce.toByteArray(), nonce.toByteArray())
        ) {
            return unauthorizedResponse()
        }
        val file = File(targetPath)
        if (!file.exists() || !file.isFile) {
            return newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "Not found")
        }
        val mime = when (file.extension.lowercase()) {
            "mp3" -> "audio/mpeg"
            "flac" -> "audio/flac"
            "wav" -> "audio/wav"
            "ape" -> "audio/x-ape"
            "m4a", "alac", "aac" -> "audio/mp4"
            "ogg", "opus" -> "audio/ogg"
            else -> "application/octet-stream"
        }
        val totalLen = file.length()
        val rangeHeader = session.headers["range"]
        if (!rangeHeader.isNullOrBlank() && rangeHeader.startsWith("bytes=")) {
            val spec = rangeHeader.removePrefix("bytes=").substringBefore(',')
            val start = spec.substringBefore('-').trim().toLongOrNull() ?: 0L
            val end = spec.substringAfter('-', "").trim().toLongOrNull()?.coerceAtMost(totalLen - 1L) ?: (totalLen - 1L)
            if (start in 0L..end && totalLen > 0L) {
                val len = end - start + 1L
                val fis = FileInputStream(file)
                var skipped = 0L
                while (skipped < start) {
                    val s = fis.skip(start - skipped)
                    if (s <= 0L) break
                    skipped += s
                }
                val stream = java.io.BufferedInputStream(fis, 128 * 1024)
                return newFixedLengthResponse(Response.Status.PARTIAL_CONTENT, mime, stream, len).apply {
                    addHeader("Accept-Ranges", "bytes")
                    addHeader("Content-Range", "bytes $start-$end/$totalLen")
                }
            }
        }
        val stream = java.io.BufferedInputStream(FileInputStream(file), 256 * 1024)
        return newFixedLengthResponse(Response.Status.OK, mime, stream, totalLen).apply {
            addHeader("Accept-Ranges", "bytes")
        }
    }

    // POST /auralis/push → 收到对方推送
    // Body JSON: { senderName, senderDeviceId, songTitle, artist, filename, hasLrc, coverBase64? }
    private fun handlePush(session: IHTTPSession): Response {
        // 检查接收开关
        val prefs = context.getSharedPreferences("MusicSyncPrefs", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("auralis_receive_enabled", true)) {
            return jsonResponse(mapOf("ok" to false, "reason" to "receiver_disabled"))
        }

        val body = mutableMapOf<String, String>()
        session.parseBody(body)
        val json = body["postData"] ?: body.values.firstOrNull() ?: return newFixedLengthResponse(
            Response.Status.BAD_REQUEST, MIME_PLAINTEXT, "Empty body"
        )

        val req = try {
            gson.fromJson(json, PushRequest::class.java).copy(
                senderIp = session.remoteIpAddress ?: ""
            )
        } catch (e: Exception) {
            return newFixedLengthResponse(Response.Status.BAD_REQUEST, MIME_PLAINTEXT, "Bad JSON")
        }

        if (req.allItems().size > 1000) {
            return newFixedLengthResponse(Response.Status.BAD_REQUEST, MIME_PLAINTEXT, "Too many items")
        }
        Log.d(TAG, "收到推送: ${req.senderName} → ${req.songTitle} 等 ${req.allItems().size} 首")
        AuralisPushManager.post(req)

        return jsonResponse(mapOf("ok" to true))
    }

    // GET /auralis/room/state → “一起听歌”：本机作为房主时，附带 stateAgeMs 消除跨设备时钟误差
    private fun handleRoomState(): Response {
        val state = RoomManager.hostState.value
        return if (RoomManager.isHosting.value && state != null) {
            val age = (System.currentTimeMillis() - state.updatedAtMs).coerceAtLeast(0L)
            jsonResponse(state.copy(stateAgeMs = age))
        } else {
            newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "not_hosting")
        }
    }

    // GET /auralis/remote/status → AURALIS Connect 实时播放状态快照
    @androidx.media3.common.util.UnstableApi
    private fun handleRemoteStatus(): Response {
        val status = PlaybackService.instance?.getRemotePlaybackStatus()
            ?: RemotePlaybackStatus(deviceName = AuralisDeviceId.getName(context))
        return newFixedLengthResponse(
            Response.Status.OK,
            "application/json; charset=utf-8",
            status.toJson().toString()
        )
    }

    // GET /auralis/remote/queue → AURALIS Connect 远端当前播放队列快照（支持整列拉取与队列秒切）
    @androidx.media3.common.util.UnstableApi
    private fun handleRemoteQueue(): Response {
        val snap = PlaybackService.instance?.getRemoteQueueSnapshot(maxItems = 50)
            ?: RemoteQueueSnapshot()
        return newFixedLengthResponse(
            Response.Status.OK,
            "application/json; charset=utf-8",
            snap.toJson().toString()
        )
    }

    // GET /auralis/remote/library?q=...&sort=title|artist|album|date|duration|plays&asc=true|false&limit=60&offset=0
    @androidx.media3.common.util.UnstableApi
    private fun handleRemoteLibrary(session: IHTTPSession): Response {
        val q = session.parameters["q"]?.firstOrNull()?.trim().orEmpty()
        val sort = session.parameters["sort"]?.firstOrNull()?.trim()?.lowercase(java.util.Locale.ROOT).orEmpty()
        val asc = session.parameters["asc"]?.firstOrNull()?.lowercase(java.util.Locale.ROOT)?.let { it != "false" }
            ?: (sort != "date" && sort != "plays")
        val limit = (session.parameters["limit"]?.firstOrNull()?.toIntOrNull() ?: 60).coerceIn(1, 120)
        val offset = (session.parameters["offset"]?.firstOrNull()?.toIntOrNull() ?: 0).coerceAtLeast(0)
        val allSongs = runCatching {
            kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.IO) {
                AppDatabase.getDatabase(context).songDao().getAllSongs().first()
            }
        }.getOrDefault(emptyList())
        val filtered = if (q.isBlank()) {
            allSongs
        } else {
            val lq = q.lowercase(java.util.Locale.ROOT)
            allSongs.filter { s ->
                s.title.lowercase(java.util.Locale.ROOT).contains(lq) ||
                    s.artist.lowercase(java.util.Locale.ROOT).contains(lq) ||
                    s.album.lowercase(java.util.Locale.ROOT).contains(lq)
            }
        }
        val sorted = when (sort) {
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
        val slice = sorted.drop(offset).take(limit).mapIndexed { idx, s ->
            val quick = AudioCache.quickSpec(s)
            val key = if (!s.data.startsWith("http")) pinRemoteTrack(context, s.data) else ""
            RemoteTrackItem(
                title = s.title,
                artist = s.artist,
                album = s.album,
                fileName = DriveSyncManager.LocalSongResolver.extractFileName(s.data),
                durationMs = s.duration,
                streamKey = key,
                format = File(s.data).extension.lowercase(),
                sampleRate = if (s.samplingRate > 0) s.samplingRate else quick.sampleRate,
                bitDepth = if (s.bitDepth > 0) s.bitDepth else quick.bitDepth,
                bitRate = quick.bitRate,
                channels = quick.channels.coerceAtLeast(1),
                queueIndex = offset + idx
            )
        }
        val page = RemoteLibraryPage(totalCount = filtered.size, items = slice)
        return newFixedLengthResponse(
            Response.Status.OK,
            "application/json; charset=utf-8",
            page.toJson().toString()
        )
    }

    private fun isQueryTokenAuthorized(session: IHTTPSession): Boolean {
        val queryToken = session.parameters["token"]?.firstOrNull()
        val expectedToken = getLanToken(context)
        return !queryToken.isNullOrBlank() && expectedToken.isNotBlank() &&
            java.security.MessageDigest.isEqual(
                expectedToken.toByteArray(Charsets.UTF_8),
                queryToken.trim().toByteArray(Charsets.UTF_8)
            )
    }

    @Volatile private var cachedCoverPath: String = ""
    @Volatile private var cachedCoverBytes: ByteArray? = null

    // GET /auralis/remote/cover 或 /auralis/remote/cover/<streamKey> → 600px 高清缩略封面 JPEG
    // 兼容本地曲目、已拉取的局域网串流（内存封面/上游 coverUrl）与网络音源，彻底解决 Pull Here 后发射方看不到封面的问题！
    @androidx.media3.common.util.UnstableApi
    private fun handleRemoteCover(session: IHTTPSession, streamKey: String): Response {
        if (!isAuthorized(session) && !isQueryTokenAuthorized(session)) return unauthorizedResponse()
        val path = resolvePinnedTrack(streamKey)
            ?: PlaybackService.instance?.currentTrackMediaId().orEmpty()
        if (path.isBlank()) {
            return newFixedLengthResponse(Response.Status.NO_CONTENT, MIME_PLAINTEXT, "")
        }
        val bytes = if (path == cachedCoverPath && cachedCoverBytes != null) {
            cachedCoverBytes
        } else {
            val bmp: android.graphics.Bitmap? = runCatching {
                CoverArtCache.getHiResFromMemory(path)?.asAndroidBitmap()
            }.getOrNull()
                ?: runCatching {
                    PlayerStateHolder.coverBitmap.value
                        ?.takeIf { PlayerStateHolder.currentPath == path }
                        ?.asAndroidBitmap()
                }.getOrNull()
                ?: if (path.startsWith("http://") || path.startsWith("https://")) {
                    val upstreamCover = AuralisRemoteStreamRegistry.get(path)?.coverUrl.orEmpty()
                    if (upstreamCover.isNotBlank()) {
                        runCatching {
                            kotlinx.coroutines.runBlocking {
                                AuralisRemoteClient.fetchCoverBitmapByUrl(context, upstreamCover)
                            }
                        }.getOrNull()
                    } else null
                } else {
                    runCatching {
                        kotlinx.coroutines.runBlocking { CoverArtCache.loadAnyLocal(context, path) }
                    }.getOrNull()
                }
            val encoded = bmp?.let { src ->
                val maxDim = 600
                val scale = minOf(1f, maxDim.toFloat() / maxOf(src.width, src.height).coerceAtLeast(1))
                val target = if (scale < 0.99f) {
                    android.graphics.Bitmap.createScaledBitmap(
                        src,
                        (src.width * scale).toInt().coerceAtLeast(1),
                        (src.height * scale).toInt().coerceAtLeast(1),
                        true
                    )
                } else src
                val baos = java.io.ByteArrayOutputStream()
                target.compress(android.graphics.Bitmap.CompressFormat.JPEG, 86, baos)
                baos.toByteArray()
            }
            if (encoded != null && encoded.isNotEmpty()) {
                cachedCoverPath = path
                cachedCoverBytes = encoded
            }
            encoded
        }
        if (bytes == null || bytes.isEmpty()) {
            return newFixedLengthResponse(Response.Status.NO_CONTENT, MIME_PLAINTEXT, "")
        }
        return newFixedLengthResponse(
            Response.Status.OK,
            "image/jpeg",
            java.io.ByteArrayInputStream(bytes),
            bytes.size.toLong()
        )
    }

    // GET /auralis/remote/stream/<streamKey>?token=... → 不可变按曲目固定路径的局域网无损串流（支持 Range + Wi-Fi 防休眠锁）
    @androidx.media3.common.util.UnstableApi
    private fun handleRemoteStream(session: IHTTPSession, streamKey: String): Response {
        if (!isAuthorized(session) && !isQueryTokenAuthorized(session)) return unauthorizedResponse()

        val path = resolvePinnedTrack(streamKey)
            ?: PlaybackService.instance?.currentTrackLocalPath().orEmpty()
        if (path.isBlank()) return newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "No active local file")
        val file = File(path)
        if (!file.exists() || !file.canRead()) {
            return newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "File unreadable")
        }
        TransferLocks.acquire(context, 10 * 60 * 1000L)
        return serveAudioFileWithRange(session, file)
    }

    private fun serveAudioFileWithRange(session: IHTTPSession, file: File): Response {
        val mime = when (file.extension.lowercase()) {
            "mp3" -> "audio/mpeg"
            "flac" -> "audio/flac"
            "wav" -> "audio/wav"
            "ape" -> "audio/x-ape"
            "m4a", "alac", "aac" -> "audio/mp4"
            "ogg", "opus" -> "audio/ogg"
            "dsf", "dff" -> "audio/x-dsf"
            else -> "application/octet-stream"
        }
        val totalLen = file.length()
        val range = parseSingleHttpRange(session.headers["range"], totalLen)
        return if (range != null) {
            val (start, end) = range
            FastFileResponse(
                status = Response.Status.PARTIAL_CONTENT,
                mimeType = mime,
                file = file,
                startOffset = start,
                length = end - start + 1L,
                totalFileLength = totalLen,
                isPartial = true,
                appContext = context.applicationContext,
                trackTransferLifecycle = false
            )
        } else {
            FastFileResponse(
                status = Response.Status.OK,
                mimeType = mime,
                file = file,
                startOffset = 0L,
                length = totalLen,
                totalFileLength = totalLen,
                isPartial = false,
                appContext = context.applicationContext,
                trackTransferLifecycle = false
            )
        }
    }

    // POST /auralis/remote/command → AURALIS Connect 远程播控指令（播/停/切歌/进度/音量/跨设备接力）
    @androidx.media3.common.util.UnstableApi
    private fun handleRemoteCommand(session: IHTTPSession): Response {
        val body = mutableMapOf<String, String>()
        runCatching { session.parseBody(body) }
        val raw = body["postData"] ?: body.values.firstOrNull()
            ?: return newFixedLengthResponse(Response.Status.BAD_REQUEST, MIME_PLAINTEXT, "Empty body")
        val cmd = runCatching { RemoteCommandRequest.fromJson(org.json.JSONObject(raw)) }.getOrNull()
            ?: return newFixedLengthResponse(Response.Status.BAD_REQUEST, MIME_PLAINTEXT, "Bad JSON")
        val ok = PlaybackService.instance?.executeRemoteCommand(cmd) ?: false
        return newFixedLengthResponse(
            Response.Status.OK,
            "application/json; charset=utf-8",
            org.json.JSONObject().put("ok", ok).toString()
        )
    }

    private fun jsonResponse(data: Any): Response =
        newFixedLengthResponse(
            Response.Status.OK,
            "application/json; charset=utf-8",
            gson.toJson(data)
        )
}