package com.auralis.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.wifi.WifiManager
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.File
import java.io.StringReader
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class DlnaRendererDevice(
    val udn: String,
    val friendlyName: String,
    val manufacturer: String,
    val locationUrl: String,
    val avTransportControlUrl: String,
    val host: String
)

/**
 * 轻量级 DLNA / UPnP MediaRenderer 发现与 AVTransport:1 投屏控制器。
 * 通过 SSDP 组播（239.255.255.250:1900）发现音响/电视/数播，并通过本地加密随机会话路由推送本地或网络曲目。
 */
object DlnaCastManager {
    private const val TAG = "DlnaCastManager"
    private const val SSDP_ADDR = "239.255.255.250"
    private const val SSDP_PORT = 1900
    private const val SERVICE_AV_TRANSPORT = "urn:schemas-upnp-org:service:AVTransport:1"

    private val _renderers = MutableStateFlow<List<DlnaRendererDevice>>(emptyList())
    val renderers: StateFlow<List<DlnaRendererDevice>> = _renderers.asStateFlow()

    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    private val _activeRenderer = MutableStateFlow<DlnaRendererDevice?>(null)
    val activeRenderer: StateFlow<DlnaRendererDevice?> = _activeRenderer.asStateFlow()

    private val _activeCastTitle = MutableStateFlow<String?>(null)
    val activeCastTitle: StateFlow<String?> = _activeCastTitle.asStateFlow()

    private val httpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .build()
    }

    suspend fun discoverRenderers(context: Context, timeoutMs: Int = 2200): List<DlnaRendererDevice> =
        withContext(Dispatchers.IO) {
            _isScanning.value = true
            val wifiMgr = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            val lock = wifiMgr?.createMulticastLock("Auralis-SSDP")?.apply { setReferenceCounted(false) }
            try {
                try { lock?.acquire() } catch (_: Exception) {}
                val locations = LinkedHashSet<String>()
                val mSearch = buildString {
                    append("M-SEARCH * HTTP/1.1\r\n")
                    append("HOST: $SSDP_ADDR:$SSDP_PORT\r\n")
                    append("MAN: \"ssdp:discover\"\r\n")
                    append("MX: 2\r\n")
                    append("ST: urn:schemas-upnp-org:device:MediaRenderer:1\r\n")
                    append("\r\n")
                }.toByteArray(Charsets.UTF_8)

                DatagramSocket().use { socket ->
                    socket.soTimeout = 450
                    val group = InetAddress.getByName(SSDP_ADDR)
                    socket.send(DatagramPacket(mSearch, mSearch.size, group, SSDP_PORT))
                    val deadline = System.currentTimeMillis() + timeoutMs
                    val buf = ByteArray(4096)
                    while (System.currentTimeMillis() < deadline) {
                        val packet = DatagramPacket(buf, buf.size)
                        try {
                            socket.receive(packet)
                            val resp = String(packet.data, 0, packet.length, Charsets.UTF_8)
                            parseSsdpLocation(resp)?.let { locations.add(it) }
                        } catch (_: SocketTimeoutException) {
                            // Keep waiting until deadline
                        }
                    }
                }

                val found = coroutineScope {
                    locations.map { loc ->
                        async {
                            try {
                                val xml = httpClient.newCall(Request.Builder().url(loc).get().build())
                                    .execute().use { r -> if (r.isSuccessful) r.body?.string() else null }
                                if (xml != null) parseDeviceDescriptionXml(xml, loc) else null
                            } catch (_: Exception) {
                                null
                            }
                        }
                    }.awaitAll().filterNotNull().distinctBy { it.avTransportControlUrl }
                }
                _renderers.value = found
                found
            } catch (e: Exception) {
                Log.w(TAG, "DLNA SSDP 扫描失败: ${e.message}")
                _renderers.value
            } finally {
                try { if (lock?.isHeld == true) lock.release() } catch (_: Exception) {}
                _isScanning.value = false
            }
        }

    suspend fun castSong(
        context: Context,
        renderer: DlnaRendererDevice,
        song: Song
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val streamUrl: String
            val mimeType: String
            if (song.data.startsWith("http://", ignoreCase = true) || song.data.startsWith("https://", ignoreCase = true)) {
                streamUrl = song.data
                mimeType = mimeForExtension(song.data.substringBefore('?').substringAfterLast('.', "mp3"))
            } else {
                val physicalPath = CueSheetParser.sourcePath(song.data)
                val file = File(physicalPath)
                if (!file.exists() || !file.canRead()) throw IllegalStateException("Local file unavailable")
                AuralisServer.ensureStarted(context)
                val localIp = resolveLocalIpv4Address(context)
                    ?: throw IllegalStateException("No Wi-Fi / LAN IPv4 address")
                val nonce = AuralisServer.registerDlnaCastFile(file.absolutePath)
                val encodedName = URLEncoder.encode(file.name, "UTF-8").replace("+", "%20")
                streamUrl = "http://$localIp:${AuralisServer.PORT}/auralis/dlna/$nonce/$encodedName"
                mimeType = mimeForExtension(file.extension)
            }

            val setUriSoap = buildSetAvTransportUriSoap(
                mediaUrl = streamUrl,
                title = song.title,
                artist = song.artist,
                album = song.album,
                mimeType = mimeType
            )
            sendSoapAction(renderer.avTransportControlUrl, "SetAVTransportURI", setUriSoap)
            sendSoapAction(renderer.avTransportControlUrl, "Play", buildTransportActionSoap("Play"))
            _activeRenderer.value = renderer
            _activeCastTitle.value = song.title
        }
    }

    suspend fun pauseActive(): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val r = _activeRenderer.value ?: throw IllegalStateException("No active DLNA renderer")
            sendSoapAction(r.avTransportControlUrl, "Pause", buildTransportActionSoap("Pause"))
        }
    }

    suspend fun resumeActive(): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val r = _activeRenderer.value ?: throw IllegalStateException("No active DLNA renderer")
            sendSoapAction(r.avTransportControlUrl, "Play", buildTransportActionSoap("Play"))
        }
    }

    suspend fun stopCast(): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val r = _activeRenderer.value
            if (r != null) {
                sendSoapAction(r.avTransportControlUrl, "Stop", buildTransportActionSoap("Stop"))
            }
            AuralisServer.clearDlnaCast()
            _activeRenderer.value = null
            _activeCastTitle.value = null
        }
    }

    private fun sendSoapAction(controlUrl: String, action: String, soapXml: String) {
        val req = Request.Builder()
            .url(controlUrl)
            .header("Content-Type", "text/xml; charset=\"utf-8\"")
            .header("SOAPAction", "\"$SERVICE_AV_TRANSPORT#$action\"")
            .post(soapXml.toRequestBody("text/xml; charset=utf-8".toMediaType()))
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IllegalStateException("DLNA SOAP $action failed: HTTP ${resp.code}")
            }
        }
    }

    fun parseSsdpLocation(packetText: String): String? {
        for (line in packetText.lines()) {
            val idx = line.indexOf(':')
            if (idx > 0 && line.substring(0, idx).trim().equals("LOCATION", ignoreCase = true)) {
                return line.substring(idx + 1).trim().takeIf { it.startsWith("http", ignoreCase = true) }
            }
        }
        return null
    }

    fun parseDeviceDescriptionXml(xmlText: String, locationUrl: String): DlnaRendererDevice? {
        val factory = XmlPullParserFactory.newInstance().apply { isNamespaceAware = true }
        val parser = factory.newPullParser().apply { setInput(StringReader(xmlText)) }

        var urlBase = ""
        var friendlyName = ""
        var manufacturer = ""
        var udn = ""
        var inService = false
        var serviceType = ""
        var controlUrl = ""
        var avControlUrl = ""
        var currentTag = ""

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    currentTag = parser.name.lowercase()
                    if (currentTag == "service") {
                        inService = true
                        serviceType = ""
                        controlUrl = ""
                    }
                }
                XmlPullParser.TEXT -> {
                    val txt = parser.text.trim()
                    if (txt.isNotEmpty()) {
                        when (currentTag) {
                            "urlbase" -> if (urlBase.isEmpty()) urlBase = txt
                            "friendlyname" -> if (friendlyName.isEmpty()) friendlyName = txt
                            "manufacturer" -> if (manufacturer.isEmpty()) manufacturer = txt
                            "udn" -> if (udn.isEmpty()) udn = txt
                            "servicetype" -> if (inService) serviceType = txt
                            "controlurl" -> if (inService) controlUrl = txt
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    if (parser.name.equals("service", ignoreCase = true) && inService) {
                        inService = false
                        if (serviceType.contains("AVTransport", ignoreCase = true) && controlUrl.isNotBlank()) {
                            avControlUrl = controlUrl
                        }
                    }
                    currentTag = ""
                }
            }
            event = parser.next()
        }

        if (avControlUrl.isBlank()) return null
        val baseUri = URI.create(urlBase.ifBlank { locationUrl })
        val resolvedControl = baseUri.resolve(avControlUrl).toString()
        val host = baseUri.host ?: locationUrl
        return DlnaRendererDevice(
            udn = udn.ifBlank { resolvedControl },
            friendlyName = friendlyName.ifBlank { host },
            manufacturer = manufacturer,
            locationUrl = locationUrl,
            avTransportControlUrl = resolvedControl,
            host = host
        )
    }

    fun buildSetAvTransportUriSoap(
        mediaUrl: String,
        title: String,
        artist: String,
        album: String,
        mimeType: String
    ): String {
        val didl = """<DIDL-Lite xmlns="urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/" xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:upnp="urn:schemas-upnp-org:metadata-1-0/upnp/"><item id="0" parentID="-1" restricted="1"><dc:title>${escapeXml(title)}</dc:title><dc:creator>${escapeXml(artist)}</dc:creator><upnp:artist>${escapeXml(artist)}</upnp:artist><upnp:album>${escapeXml(album)}</upnp:album><upnp:class>object.item.audioItem.musicTrack</upnp:class><res protocolInfo="http-get:*:$mimeType:*">${escapeXml(mediaUrl)}</res></item></DIDL-Lite>"""
        return """<?xml version="1.0" encoding="utf-8"?>
<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
  <s:Body>
    <u:SetAVTransportURI xmlns:u="$SERVICE_AV_TRANSPORT">
      <InstanceID>0</InstanceID>
      <CurrentURI>${escapeXml(mediaUrl)}</CurrentURI>
      <CurrentURIMetaData>${escapeXml(didl)}</CurrentURIMetaData>
    </u:SetAVTransportURI>
  </s:Body>
</s:Envelope>"""
    }

    fun buildTransportActionSoap(action: String): String {
        val extra = if (action == "Play") "<Speed>1</Speed>" else ""
        return """<?xml version="1.0" encoding="utf-8"?>
<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
  <s:Body>
    <u:$action xmlns:u="$SERVICE_AV_TRANSPORT">
      <InstanceID>0</InstanceID>
      $extra
    </u:$action>
  </s:Body>
</s:Envelope>"""
    }

    private fun escapeXml(s: String): String = s
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")

    private fun mimeForExtension(ext: String): String = when (ext.lowercase()) {
        "flac" -> "audio/flac"
        "wav" -> "audio/wav"
        "ape" -> "audio/x-ape"
        "m4a", "alac", "aac" -> "audio/mp4"
        "ogg", "opus" -> "audio/ogg"
        "dsf", "dff" -> "audio/dsd"
        else -> "audio/mpeg"
    }

    fun resolveLocalIpv4Address(context: Context): String? {
        try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            val active = cm?.activeNetwork
            val props = cm?.getLinkProperties(active)
            val linkIp = props?.linkAddresses
                ?.map { it.address }
                ?.firstOrNull { it is Inet4Address && !it.isLoopbackAddress }
                ?.hostAddress
            if (!linkIp.isNullOrBlank()) return linkIp

            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return null
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                        return addr.hostAddress
                    }
                }
            }
        } catch (_: Exception) {}
        return null
    }
}
