package com.auralis.app

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.nfc.NdefMessage
import android.nfc.NdefRecord
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.nfc.cardemulation.CardEmulation
import android.nfc.tech.IsoDep
import android.nfc.tech.Ndef
import android.nfc.tech.NdefFormatable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.nio.charset.StandardCharsets

data class NfcTrackSharePayload(
    val title: String,
    val artist: String,
    val album: String = "",
    val platform: ShareQrPlatform = ShareQrPlatform.NETEASE,
    val url: String = "",
    val specLabel: String? = null,
    val cardMode: String = "COVER",
    val bgStyle: String = "COVER_GLOW",
    val lyrics: List<String> = emptyList(),
    val lyricTranslations: List<String> = emptyList()
) {
    fun resolvedUrl(): String =
        url.ifBlank { ShareCardQrHelper.buildSearchUrl(platform, title, artist) }

    fun toJsonBytes(): ByteArray {
        val obj = JSONObject().apply {
            put("t", title.take(120))
            put("a", artist.take(120))
            if (album.isNotBlank()) put("al", album.take(120))
            put("p", platform.name)
            put("u", resolvedUrl().take(400))
            if (!specLabel.isNullOrBlank()) put("s", specLabel.take(40))
            if (cardMode != "COVER") put("cm", cardMode.take(16))
            if (bgStyle != "COVER_GLOW") put("bg", bgStyle.take(20))
            val cleanLyrics = lyrics.map { it.trim() }.filter { it.isNotEmpty() }.take(3)
            if (cleanLyrics.isNotEmpty()) {
                put("ly", JSONArray().apply { cleanLyrics.forEach { put(it.take(100)) } })
            }
            val cleanTrans = lyricTranslations.map { it.trim() }.take(cleanLyrics.size)
            if (cleanTrans.any { it.isNotEmpty() }) {
                put("lt", JSONArray().apply { cleanTrans.forEach { put(it.take(100)) } })
            }
        }
        return obj.toString().toByteArray(StandardCharsets.UTF_8)
    }

    companion object {
        private fun readStringList(arr: JSONArray?): List<String> {
            if (arr == null || arr.length() == 0) return emptyList()
            return buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    add(arr.optString(i).trim())
                }
            }
        }

        fun fromJsonBytes(bytes: ByteArray): NfcTrackSharePayload? = try {
            val obj = JSONObject(String(bytes, StandardCharsets.UTF_8))
            val title = obj.optString("t").trim()
            val artist = obj.optString("a").trim()
            if (title.isBlank() && artist.isBlank()) null
            else NfcTrackSharePayload(
                title = title,
                artist = artist,
                album = obj.optString("al").trim(),
                platform = ShareQrPlatform.entries.firstOrNull {
                    it.name.equals(obj.optString("p"), ignoreCase = true)
                } ?: ShareQrPlatform.SONG_LINK,
                url = obj.optString("u").trim(),
                specLabel = obj.optString("s").trim().ifBlank { null },
                cardMode = obj.optString("cm").trim().ifBlank { "COVER" },
                bgStyle = obj.optString("bg").trim().ifBlank { "COVER_GLOW" },
                lyrics = readStringList(obj.optJSONArray("ly")).filter { it.isNotEmpty() },
                lyricTranslations = readStringList(obj.optJSONArray("lt"))
            )
        } catch (_: Exception) {
            null
        }
    }
}

/**
 * Pure Kotlin NFC Forum Type 4 Tag APDU state machine for Host Card Emulation (HCE).
 * Supports ISO-DEP SELECT NDEF AID (D2760000850101), Capability Container (E103),
 * and NDEF File (E104) READ BINARY across multi-frame reads.
 */
class Type4NdefTagSession(private val ndefProvider: () -> ByteArray) {

    private enum class SelectedFile { NONE, CC, NDEF }

    private var appSelected = false
    private var selectedFile = SelectedFile.NONE

    fun processApdu(commandApdu: ByteArray): ByteArray {
        if (commandApdu.size < 4) return SW_WRONG_LENGTH
        val cla = commandApdu[0].toInt() and 0xFF
        val ins = commandApdu[1].toInt() and 0xFF
        val p1 = commandApdu[2].toInt() and 0xFF
        val p2 = commandApdu[3].toInt() and 0xFF

        if (cla != 0x00) return SW_CLA_NOT_SUPPORTED

        return when (ins) {
            INS_SELECT -> handleSelect(commandApdu, p1, p2)
            INS_READ_BINARY -> handleReadBinary(commandApdu, p1, p2)
            else -> SW_INS_NOT_SUPPORTED
        }
    }

    fun onDeactivated() {
        appSelected = false
        selectedFile = SelectedFile.NONE
    }

    private fun handleSelect(apdu: ByteArray, p1: Int, p2: Int): ByteArray {
        if (apdu.size < 5) return SW_WRONG_LENGTH
        val lc = apdu[4].toInt() and 0xFF
        if (apdu.size < 5 + lc) return SW_WRONG_LENGTH
        val data = apdu.copyOfRange(5, 5 + lc)

        val ndef = ndefProvider()
        if (ndef.isEmpty()) {
            appSelected = false
            selectedFile = SelectedFile.NONE
            return SW_FILE_NOT_FOUND
        }
        return when {
            p1 == 0x04 && p2 == 0x00 && data.contentEquals(NDEF_TAG_AID) -> {
                appSelected = true
                selectedFile = SelectedFile.NONE
                SW_OK
            }
            p1 == 0x00 && (p2 == 0x0C || p2 == 0x00) && lc == 2 -> {
                if (!appSelected) return SW_COMMAND_NOT_ALLOWED
                when {
                    data.contentEquals(FILE_ID_CC) -> {
                        selectedFile = SelectedFile.CC
                        SW_OK
                    }
                    data.contentEquals(FILE_ID_NDEF) -> {
                        selectedFile = SelectedFile.NDEF
                        SW_OK
                    }
                    else -> SW_FILE_NOT_FOUND
                }
            }
            else -> SW_FILE_NOT_FOUND
        }
    }

    private fun handleReadBinary(apdu: ByteArray, p1: Int, p2: Int): ByteArray {
        if (!appSelected || selectedFile == SelectedFile.NONE) return SW_COMMAND_NOT_ALLOWED
        val offset = (p1 shl 8) or p2
        val rawLe = if (apdu.size >= 5) (apdu[4].toInt() and 0xFF) else 0
        val le = if (rawLe == 0) 256 else rawLe

        val fileBytes = when (selectedFile) {
            SelectedFile.CC -> CC_FILE
            SelectedFile.NDEF -> {
                val ndef = ndefProvider()
                if (ndef.isEmpty()) return SW_FILE_NOT_FOUND
                val nlen = ndef.size.coerceAtMost(0xFFFF)
                ByteArray(2 + nlen).also { out ->
                    out[0] = ((nlen ushr 8) and 0xFF).toByte()
                    out[1] = (nlen and 0xFF).toByte()
                    System.arraycopy(ndef, 0, out, 2, nlen)
                }
            }
            SelectedFile.NONE -> return SW_COMMAND_NOT_ALLOWED
        }

        if (offset > fileBytes.size) return SW_WRONG_P1P2
        val end = (offset + le).coerceAtMost(fileBytes.size)
        val chunkLen = end - offset
        val resp = ByteArray(chunkLen + 2)
        if (chunkLen > 0) {
            System.arraycopy(fileBytes, offset, resp, 0, chunkLen)
        }
        resp[chunkLen] = 0x90.toByte()
        resp[chunkLen + 1] = 0x00.toByte()
        return resp
    }

    companion object {
        private const val INS_SELECT = 0xA4
        private const val INS_READ_BINARY = 0xB0

        private val NDEF_TAG_AID = byteArrayOf(
            0xD2.toByte(), 0x76, 0x00, 0x00, 0x85.toByte(), 0x01, 0x01
        )
        private val FILE_ID_CC = byteArrayOf(0xE1.toByte(), 0x03)
        private val FILE_ID_NDEF = byteArrayOf(0xE1.toByte(), 0x04)

        // Capability Container (15 bytes, NFC Forum Type 4 Tag v2.0, MLe=255, MLc=255, E104 read-only)
        private val CC_FILE = byteArrayOf(
            0x00, 0x0F,
            0x20,
            0x00, 0xFF.toByte(),
            0x00, 0xFF.toByte(),
            0x04, 0x06,
            0xE1.toByte(), 0x04,
            0x7F, 0xFF.toByte(),
            0x00, 0xFF.toByte()
        )

        private val SW_OK = byteArrayOf(0x90.toByte(), 0x00)
        private val SW_WRONG_LENGTH = byteArrayOf(0x67, 0x00)
        private val SW_CLA_NOT_SUPPORTED = byteArrayOf(0x6E, 0x00)
        private val SW_INS_NOT_SUPPORTED = byteArrayOf(0x6D, 0x00)
        private val SW_COMMAND_NOT_ALLOWED = byteArrayOf(0x69, 0x86.toByte())
        private val SW_FILE_NOT_FOUND = byteArrayOf(0x6A, 0x82.toByte())
        private val SW_WRONG_P1P2 = byteArrayOf(0x6B, 0x00)
    }
}

object NfcSongShareManager {
    private const val TAG = "Auralis-NFC"
    const val MIME_TRACK = "application/vnd.auralis.track"
    const val MIME_PAIR = "application/vnd.auralis.pair"
    const val KEY_AUTO_RECEIVE = "nfc_auto_receive_enabled"
    private const val NDEF_AID = "D2760000850101"

    data class NfcPairPayload(
        val deviceId: String,
        val deviceName: String,
        val ip: String,
        val port: Int = AuralisServer.PORT,
        val token: String
    ) {
        fun toJsonBytes(): ByteArray = JSONObject().apply {
            put("id", deviceId)
            put("n", deviceName.take(64))
            put("ip", ip)
            put("pt", port)
            put("tk", token)
        }.toString().toByteArray(StandardCharsets.UTF_8)

        companion object {
            fun fromJsonBytes(bytes: ByteArray): NfcPairPayload? = runCatching {
                val o = JSONObject(String(bytes, StandardCharsets.UTF_8))
                val id = o.optString("id").trim()
                val tk = o.optString("tk").trim()
                if (id.isBlank() || tk.isBlank()) null
                else NfcPairPayload(
                    deviceId = id,
                    deviceName = o.optString("n").trim().ifBlank { id },
                    ip = o.optString("ip").trim(),
                    port = o.optInt("pt", AuralisServer.PORT),
                    token = tk
                )
            }.getOrNull()
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())

    private val _pendingReceivedTrack = MutableStateFlow<NfcTrackSharePayload?>(null)
    val pendingReceivedTrack: StateFlow<NfcTrackSharePayload?> = _pendingReceivedTrack.asStateFlow()

    private val _pendingReceivedPair = MutableStateFlow<NfcPairPayload?>(null)
    val pendingReceivedPair: StateFlow<NfcPairPayload?> = _pendingReceivedPair.asStateFlow()

    private val _lastTapEventAtMs = MutableStateFlow(0L)
    val lastTapEventAtMs: StateFlow<Long> = _lastTapEventAtMs.asStateFlow()

    /** 发射方收到对端 /auralis/pair/nfc 反向绑定确认时触发，携带 (时间戳, 对端设备名)。 */
    private val _lastNfcPairCompleted = MutableStateFlow<Pair<Long, String>?>(null)
    val lastNfcPairCompleted: StateFlow<Pair<Long, String>?> = _lastNfcPairCompleted.asStateFlow()

    @Volatile
    var activeOutgoingPayload: NfcTrackSharePayload? = null
        private set

    @Volatile
    var activeOutgoingPairPayload: NfcPairPayload? = null
        private set

    @Volatile
    private var isExclusiveStudioActive: Boolean = false

    fun isAutoReceiveEnabled(context: Context): Boolean =
        context.getSharedPreferences("MusicSyncPrefs", Context.MODE_PRIVATE)
            .getBoolean(KEY_AUTO_RECEIVE, true)

    fun isNfcSupported(context: Context): Boolean =
        NfcAdapter.getDefaultAdapter(context) != null

    fun isNfcEnabled(context: Context): Boolean =
        NfcAdapter.getDefaultAdapter(context)?.isEnabled == true

    fun openNfcSettings(context: Context) {
        runCatching {
            context.startActivity(Intent(Settings.ACTION_NFC_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    fun startHceBroadcast(activity: Activity?, payload: NfcTrackSharePayload) {
        isExclusiveStudioActive = true
        disableReaderMode(activity)
        activeOutgoingPairPayload = null
        activeOutgoingPayload = payload
        if (activity != null) {
            runCatching {
                val adapter = NfcAdapter.getDefaultAdapter(activity) ?: return@runCatching
                val emu = CardEmulation.getInstance(adapter)
                val comp = ComponentName(activity, AuralisNfcHostApduService::class.java)
                emu.registerAidsForService(comp, CardEmulation.CATEGORY_OTHER, listOf(NDEF_AID))
                emu.setPreferredService(activity, comp)
            }
        }
    }

    /** 开启 NFC 碰一碰局域网设备配对广播：无需手输 6 位 PIN，另一台打开 AURALIS 的手机一贴即完成双向绑定。 */
    fun startHcePairBroadcast(activity: Activity?, context: Context) {
        isExclusiveStudioActive = true
        disableReaderMode(activity)
        activeOutgoingPayload = null
        AuralisServer.ensureStarted(context)
        val localIp = LanNet.localIpv4().firstOrNull()?.ip.orEmpty()
        activeOutgoingPairPayload = NfcPairPayload(
            deviceId = AuralisDeviceId.getId(context),
            deviceName = AuralisDeviceId.getName(context),
            ip = localIp,
            port = AuralisServer.PORT,
            token = AuralisServer.getLanToken(context)
        )
        if (activity != null) {
            runCatching {
                val adapter = NfcAdapter.getDefaultAdapter(activity) ?: return@runCatching
                val emu = CardEmulation.getInstance(adapter)
                val comp = ComponentName(activity, AuralisNfcHostApduService::class.java)
                emu.registerAidsForService(comp, CardEmulation.CATEGORY_OTHER, listOf(NDEF_AID))
                emu.setPreferredService(activity, comp)
            }
        }
    }

    fun stopHceBroadcast(activity: Activity?) {
        activeOutgoingPayload = null
        activeOutgoingPairPayload = null
        if (activity != null) {
            runCatching {
                val adapter = NfcAdapter.getDefaultAdapter(activity) ?: return@runCatching
                val emu = CardEmulation.getInstance(adapter)
                val comp = ComponentName(activity, AuralisNfcHostApduService::class.java)
                emu.unsetPreferredService(activity)
                emu.removeAidsForService(comp, CardEmulation.CATEGORY_OTHER)
            }
        }
    }

    /**
     * Enables passive NFC Reader Mode whenever AURALIS is in the foreground so touching
     * a peer phone immediately receives their song card or LAN pair card without entering any Receive tab.
     */
    fun syncForegroundPassiveReceive(activity: Activity?) {
        if (activity == null) return
        if (isExclusiveStudioActive || !isAutoReceiveEnabled(activity) || !isNfcEnabled(activity)) {
            if (!isExclusiveStudioActive) disableReaderMode(activity)
            return
        }
        enableReaderForTagReceive(activity)
    }

    /**
     * 在 NFC 配对弹窗内手动切到「主动扫描模式」（解决两台手机同时点开 NFC 配对弹窗导致卡碰卡读不到的情况）。
     */
    fun startActivePairScanMode(activity: Activity?) {
        if (activity == null || !isNfcEnabled(activity)) return
        isExclusiveStudioActive = true
        stopHceBroadcast(activity)
        enableReaderForTagReceive(activity)
    }

    private fun enableReaderForTagReceive(activity: Activity) {
        val adapter = NfcAdapter.getDefaultAdapter(activity) ?: return
        val flags = NfcAdapter.FLAG_READER_NFC_A or
            NfcAdapter.FLAG_READER_NFC_B or
            NfcAdapter.FLAG_READER_NFC_F or
            NfcAdapter.FLAG_READER_NFC_V or
            NfcAdapter.FLAG_READER_NO_PLATFORM_SOUNDS
        runCatching {
            adapter.enableReaderMode(activity, { tag: Tag ->
                try {
                    val msg = readNdefMessageFromTag(tag) ?: return@enableReaderMode
                    val pairPayload = parsePairNdefMessage(msg)
                    if (pairPayload != null) {
                        mainHandler.post { _pendingReceivedPair.value = pairPayload }
                        return@enableReaderMode
                    }
                    val parsed = parseNdefMessage(msg, strictMusicOnly = true) ?: return@enableReaderMode
                    // Only intercept AURALIS track cards or recognized music URLs; silently ignore unrelated NFC tags
                    mainHandler.post {
                        _pendingReceivedTrack.value = parsed
                    }
                } catch (_: Exception) {
                    // Silently ignore non-NDEF or transient tag contact
                }
            }, flags, null)
        }
    }

    /**
     * 读取 NFC 标签或对端 HCE 模拟卡中的 NDEF：
     * 优先用系统 Ndef tech；三星/小米/OPPO 等机型读另一台手机的 HCE 时常只暴露 IsoDep，
     * 因此自动降级走 ISO 7816-4 Type 4 NDEF APDU 直读，跨品牌 100% 稳定读取。
     */
    private fun readNdefMessageFromTag(tag: Tag): NdefMessage? {
        val ndef = Ndef.get(tag)
        if (ndef != null) {
            val direct = runCatching {
                ndef.cachedNdefMessage ?: run {
                    ndef.connect()
                    try {
                        ndef.ndefMessage
                    } finally {
                        runCatching { ndef.close() }
                    }
                }
            }.getOrNull()
            if (direct != null) return direct
        }
        val iso = IsoDep.get(tag) ?: return null
        return runCatching {
            iso.connect()
            iso.timeout = 2000
            try {
                val rawNdef = readNdefViaApdu { cmd -> iso.transceive(cmd) } ?: return@runCatching null
                NdefMessage(rawNdef)
            } finally {
                runCatching { iso.close() }
            }
        }.getOrNull()
    }

    /**
     * 纯 ISO 7816-4 NFC Forum Type 4 Tag 读取器（SELECT AID D2760000850101 → SELECT E104 → READ BINARY）。
     * 与 [Type4NdefTagSession] 完全对称，并可直接由单元测试端到端校验。
     */
    internal fun readNdefViaApdu(transceive: (ByteArray) -> ByteArray): ByteArray? {
        fun isSwOk(resp: ByteArray): Boolean =
            resp.size >= 2 && resp[resp.size - 2] == 0x90.toByte() && resp[resp.size - 1] == 0x00.toByte()

        val selectAid = byteArrayOf(
            0x00, 0xA4.toByte(), 0x04, 0x00, 0x07,
            0xD2.toByte(), 0x76, 0x00, 0x00, 0x85.toByte(), 0x01, 0x01, 0x00
        )
        if (!isSwOk(transceive(selectAid))) return null

        val selectNdefFile = byteArrayOf(
            0x00, 0xA4.toByte(), 0x00, 0x0C, 0x02,
            0xE1.toByte(), 0x04
        )
        if (!isSwOk(transceive(selectNdefFile))) return null

        val readLenCmd = byteArrayOf(0x00, 0xB0.toByte(), 0x00, 0x00, 0x02)
        val lenResp = transceive(readLenCmd)
        if (!isSwOk(lenResp) || lenResp.size < 4) return null
        val nlen = ((lenResp[0].toInt() and 0xFF) shl 8) or (lenResp[1].toInt() and 0xFF)
        if (nlen <= 0 || nlen > 16 * 1024) return null

        val out = ByteArray(nlen)
        var read = 0
        while (read < nlen) {
            val offset = 2 + read
            val chunk = (nlen - read).coerceAtMost(200)
            val cmd = byteArrayOf(
                0x00,
                0xB0.toByte(),
                ((offset ushr 8) and 0xFF).toByte(),
                (offset and 0xFF).toByte(),
                chunk.toByte()
            )
            val r = transceive(cmd)
            if (!isSwOk(r) || r.size <= 2) return null
            val payloadLen = (r.size - 2).coerceAtMost(nlen - read)
            System.arraycopy(r, 0, out, read, payloadLen)
            read += payloadLen
        }
        return out
    }

    fun endStudioSession(activity: Activity?) {
        isExclusiveStudioActive = false
        stopHceBroadcast(activity)
        disableReaderMode(activity)
        syncForegroundPassiveReceive(activity)
    }

    fun pauseAllNfcModes(activity: Activity?) {
        isExclusiveStudioActive = false
        stopHceBroadcast(activity)
        disableReaderMode(activity)
    }

    fun notifyPeerReadSuccess() {
        _lastTapEventAtMs.value = System.currentTimeMillis()
    }

    fun notifyNfcPairCompleted(peerName: String) {
        _lastNfcPairCompleted.value = System.currentTimeMillis() to peerName
    }

    fun consumeReceivedTrack() {
        _pendingReceivedTrack.value = null
    }

    fun consumeReceivedPair() {
        _pendingReceivedPair.value = null
    }

    fun buildPairNdefMessage(payload: NfcPairPayload): NdefMessage {
        val mimeRecord = NdefRecord.createMime(MIME_PAIR, payload.toJsonBytes())
        return NdefMessage(arrayOf(mimeRecord))
    }

    fun parsePairNdefMessage(message: NdefMessage): NfcPairPayload? {
        for (rec in message.records) {
            if (rec.tnf == NdefRecord.TNF_MIME_MEDIA) {
                val mime = String(rec.type, StandardCharsets.US_ASCII)
                if (mime.equals(MIME_PAIR, ignoreCase = true)) {
                    NfcPairPayload.fromJsonBytes(rec.payload)?.let { return it }
                }
            }
        }
        return null
    }

    fun buildNdefMessage(payload: NfcTrackSharePayload, includeAuralisRecord: Boolean = true): NdefMessage {
        val uriRecord = NdefRecord.createUri(payload.resolvedUrl())
        return if (includeAuralisRecord) {
            val mimeRecord = NdefRecord.createMime(MIME_TRACK, payload.toJsonBytes())
            NdefMessage(arrayOf(uriRecord, mimeRecord))
        } else {
            NdefMessage(arrayOf(uriRecord))
        }
    }

    fun buildOutgoingNdefBytes(): ByteArray {
        activeOutgoingPairPayload?.let { return buildPairNdefMessage(it).toByteArray() }
        val payload = activeOutgoingPayload ?: return ByteArray(0)
        return buildNdefMessage(payload, includeAuralisRecord = true).toByteArray()
    }

    private val musicHostAllowlist = listOf(
        "spotify.com", "163.com", "y.qq.com", "qq.com",
        "music.youtube.com", "music.apple.com", "odesli.co",
        "song.link", "tidal.com", "qobuz.com"
    )

    fun parseNdefMessage(message: NdefMessage, strictMusicOnly: Boolean = false): NfcTrackSharePayload? {
        val records = message.records
        for (rec in records) {
            if (rec.tnf == NdefRecord.TNF_MIME_MEDIA) {
                val mime = String(rec.type, StandardCharsets.US_ASCII)
                if (mime.equals(MIME_TRACK, ignoreCase = true)) {
                    NfcTrackSharePayload.fromJsonBytes(rec.payload)?.let { return it }
                }
            }
        }
        // Fallback: parse URI record if tag only stores URL (e.g. small NTAG213 sticker or browser share)
        for (rec in records) {
            val uri = rec.toUri() ?: continue
            val urlStr = uri.toString()
            if (uri.scheme.equals("auralis", ignoreCase = true) && uri.host.equals("share", ignoreCase = true)) {
                val title = uri.getQueryParameter("t").orEmpty().trim()
                val artist = uri.getQueryParameter("a").orEmpty().trim()
                val pKey = uri.getQueryParameter("p").orEmpty().trim()
                val targetUrl = uri.getQueryParameter("u").orEmpty().trim()
                if (title.isNotBlank() || targetUrl.isNotBlank()) {
                    return NfcTrackSharePayload(
                        title = title.ifBlank { "Shared Track" },
                        artist = artist,
                        platform = ShareQrPlatform.entries.firstOrNull { it.name.equals(pKey, true) }
                            ?: ShareQrPlatform.SONG_LINK,
                        url = targetUrl
                    )
                }
            }
            if (urlStr.startsWith("http://") || urlStr.startsWith("https://")) {
                if (strictMusicOnly && musicHostAllowlist.none { urlStr.contains(it, ignoreCase = true) }) {
                    continue
                }
                val guessTitle = uri.getQueryParameter("s")
                    ?: uri.getQueryParameter("w")
                    ?: uri.getQueryParameter("term")
                    ?: uri.getQueryParameter("q")
                    ?: ""
                val detectedPlatform = when {
                    urlStr.contains("spotify.com", true) -> ShareQrPlatform.SPOTIFY
                    urlStr.contains("163.com", true) -> ShareQrPlatform.NETEASE
                    urlStr.contains("qq.com", true) -> ShareQrPlatform.QQ
                    urlStr.contains("music.youtube.com", true) -> ShareQrPlatform.YOUTUBE
                    urlStr.contains("music.apple.com", true) -> ShareQrPlatform.APPLE
                    else -> ShareQrPlatform.SONG_LINK
                }
                return NfcTrackSharePayload(
                    title = guessTitle.trim().ifBlank { urlStr },
                    artist = "",
                    platform = detectedPlatform,
                    url = urlStr
                )
            }
        }
        return null
    }

    fun handleNfcIntent(intent: Intent?): Boolean {
        if (intent == null) return false
        val action = intent.action ?: return false
        if (action != NfcAdapter.ACTION_NDEF_DISCOVERED && action != NfcAdapter.ACTION_TECH_DISCOVERED) {
            return false
        }
        val rawMsgs = if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableArrayExtra(NfcAdapter.EXTRA_NDEF_MESSAGES, NdefMessage::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableArrayExtra(NfcAdapter.EXTRA_NDEF_MESSAGES)
        } ?: return false
        for (raw in rawMsgs) {
            val msg = raw as? NdefMessage ?: continue
            val pair = parsePairNdefMessage(msg)
            if (pair != null) {
                _pendingReceivedPair.value = pair
                return true
            }
            val parsed = parseNdefMessage(msg)
            if (parsed != null) {
                _pendingReceivedTrack.value = parsed
                return true
            }
        }
        return false
    }

    fun enableWriteStickerMode(
        activity: Activity,
        payload: NfcTrackSharePayload,
        onStatus: (ok: Boolean, message: String) -> Unit
    ) {
        isExclusiveStudioActive = true
        stopHceBroadcast(activity)
        val adapter = NfcAdapter.getDefaultAdapter(activity) ?: return
        val flags = NfcAdapter.FLAG_READER_NFC_A or
            NfcAdapter.FLAG_READER_NFC_B or
            NfcAdapter.FLAG_READER_NFC_F or
            NfcAdapter.FLAG_READER_NFC_V
        adapter.enableReaderMode(activity, { tag: Tag ->
            val fullMsg = buildNdefMessage(payload, includeAuralisRecord = true)
            val uriOnlyMsg = buildNdefMessage(payload, includeAuralisRecord = false)
            try {
                val ndef = Ndef.get(tag)
                if (ndef != null) {
                    ndef.connect()
                    if (!ndef.isWritable) {
                        runCatching { ndef.close() }
                        mainHandler.post { onStatus(false, activity.getString(R.string.nfc_tag_read_only)) }
                        return@enableReaderMode
                    }
                    val chosen = when {
                        ndef.maxSize >= fullMsg.byteArrayLength -> fullMsg
                        ndef.maxSize >= uriOnlyMsg.byteArrayLength -> uriOnlyMsg
                        else -> {
                            runCatching { ndef.close() }
                            mainHandler.post {
                                onStatus(
                                    false,
                                    activity.getString(R.string.nfc_tag_too_small, uriOnlyMsg.byteArrayLength, ndef.maxSize)
                                )
                            }
                            return@enableReaderMode
                        }
                    }
                    ndef.writeNdefMessage(chosen)
                    runCatching { ndef.close() }
                    mainHandler.post { onStatus(true, activity.getString(R.string.nfc_write_sticker_ok)) }
                } else {
                    val formatable = NdefFormatable.get(tag)
                    if (formatable != null) {
                        formatable.connect()
                        formatable.format(fullMsg)
                        runCatching { formatable.close() }
                        mainHandler.post { onStatus(true, activity.getString(R.string.nfc_write_sticker_ok)) }
                    } else {
                        mainHandler.post { onStatus(false, activity.getString(R.string.nfc_tag_unsupported)) }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Write NFC sticker failed: ${e.message}")
                mainHandler.post { onStatus(false, activity.getString(R.string.nfc_write_sticker_failed)) }
            }
        }, flags, null)
    }

    fun disableReaderMode(activity: Activity?) {
        if (activity == null) return
        runCatching { NfcAdapter.getDefaultAdapter(activity)?.disableReaderMode(activity) }
    }

    /**
     * Finds the best matching local track in the user's library for an incoming NFC track card.
     */
    fun findLocalLibraryMatch(songs: List<Song>, payload: NfcTrackSharePayload): Song? {
        if (songs.isEmpty()) return null
        val (cleanTitle, cleanArtist) = ShareCardQrHelper.cleanQueryParts(payload.title, payload.artist)
        val targetTitle = cleanTitle.ifBlank { payload.title }.trim()
        if (targetTitle.isBlank()) return null

        val normTargetTitle = targetTitle.lowercase()
        val normTargetArtist = cleanArtist.trim().lowercase()

        var bestSong: Song? = null
        var bestScore = 0
        for (song in songs) {
            val songCleanTitle = ShareCardQrHelper.cleanQueryParts(song.title, song.artist).first.lowercase()
            val songRawTitle = song.title.trim().lowercase()
            val songArtist = song.artist.trim().lowercase()

            val exactTitle = songRawTitle == normTargetTitle || songCleanTitle == normTargetTitle
            val containsTitle = !exactTitle && normTargetTitle.length >= 2 && (
                songCleanTitle.contains(normTargetTitle) ||
                    (songCleanTitle.length >= 2 && normTargetTitle.contains(songCleanTitle))
                )
            if (!exactTitle && !containsTitle) continue

            val artistMatches = normTargetArtist.isNotBlank() && (
                songArtist.contains(normTargetArtist) || normTargetArtist.contains(songArtist)
                )
            val score = when {
                exactTitle && artistMatches -> 100
                containsTitle && artistMatches -> 75
                exactTitle -> 50
                else -> 25
            }
            if (score > bestScore) {
                bestScore = score
                bestSong = song
                if (bestScore == 100) break
            }
        }
        return bestSong
    }

    /**
     * Opens the target music app directly (or browser / App Link fallback) for a received NFC song.
     */
    fun openInTargetApp(context: Context, payload: NfcTrackSharePayload): Boolean {
        val url = payload.resolvedUrl()
        val pkgHint = when (payload.platform) {
            ShareQrPlatform.SPOTIFY -> "com.spotify.music"
            ShareQrPlatform.NETEASE -> "com.netease.cloudmusic"
            ShareQrPlatform.QQ -> "com.tencent.qqmusic"
            ShareQrPlatform.APPLE -> "com.apple.android.music"
            ShareQrPlatform.YOUTUBE -> "com.google.android.apps.youtube.music"
            ShareQrPlatform.SONG_LINK -> null
        }
        if (pkgHint != null) {
            val targeted = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                setPackage(pkgHint)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                context.startActivity(targeted)
                return true
            } catch (_: Exception) {}
        }
        return runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        }.getOrDefault(false)
    }
}
