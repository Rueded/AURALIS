package com.auralis.app

import androidx.compose.ui.res.stringResource
import android.content.Context
import android.graphics.Bitmap
import android.util.Base64
import android.util.Log
import android.widget.Toast
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.gson.Gson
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
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NearbyScreen(
    onBack: () -> Unit,
    currentSong: Song?,          // 当前播放中的歌，用于快速投喂
) {
    val context      = LocalContext.current
    val scope        = rememberCoroutineScope()
    val gson         = remember { Gson() }

    // ── 状态 ───────────────────────────────────────────────────
    val discoveredDevices by NsdHelper.discovered.collectAsState()
    val boundDevices      by BoundDeviceStore.observe(context).collectAsState()
    var isScanning        by remember { mutableStateOf(false) }
    // “一起听”当前加入的房主设备（真正的轮询/播放对齐逻辑在 MusicAppScreen 那边做，
    // 这里只负责让用户点按钮来 join/leave）
    val joinedRoomHost    by RoomManager.joinedHost.collectAsState()

    // 投喂/下载 UI 状态
    var selectedDevice    by remember { mutableStateOf<DiscoveredDevice?>(null) }
    var showSongPicker    by remember { mutableStateOf(false) }
    var allSongs          by remember { mutableStateOf<List<Song>>(emptyList()) }
    var selectedSongs     by remember { mutableStateOf<Set<String>>(emptySet()) }
    var isSending         by remember { mutableStateOf(false) }
    var sendResult        by remember { mutableStateOf<String?>(null) }
    var sendSucceeded     by remember { mutableStateOf(false) }

    // 绑定确认 & NFC 碰一碰配对弹窗
    var deviceToBindDialog by remember { mutableStateOf<DiscoveredDevice?>(null) }
    var showManualDialog   by remember { mutableStateOf(false) }
    var showNfcPairDialog  by remember { mutableStateOf(false) }

    // ── Nearby Connections（不依赖路由器的备用传输）──
    var showNcSheet     by remember { mutableStateOf(false) }
    var ncPickingSongs  by remember { mutableStateOf(false) }
    var ncPendingAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    val ncPermLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        val action = ncPendingAction
        ncPendingAction = null
        if (result.values.all { it }) action?.invoke()
        else android.widget.Toast.makeText(context, context.getString(R.string.nc_err_permission), android.widget.Toast.LENGTH_LONG).show()
    }
    /** 先检查 Google Play 服务 / 蓝牙 / 定位开关，再申请运行时权限，全部就绪后才执行 [action]。 */
    fun ncRun(action: () -> Unit): Boolean {
        val problem = nearbyConnectionsPrecheck(context)
        if (problem != null) {
            android.widget.Toast.makeText(context, problem, android.widget.Toast.LENGTH_LONG).show()
            if (!NearbyConnectionsPermissions.bluetoothEnabled(context)) {
                runCatching {
                    context.startActivity(
                        android.content.Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS)
                            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }
            }
            return false
        }
        val missing = NearbyConnectionsPermissions.missing(context)
        return if (missing.isEmpty()) {
            action()
            true
        } else {
            ncPendingAction = action
            ncPermLauncher.launch(missing.toTypedArray())
            false
        }
    }

    // ── 初始化 ──────────────────────────────────────────────────
    LaunchedEffect(Unit) {
        // 刷新一次让 UI 显示 isScanning 状态，并优先快探已绑定设备 + 扫本网段兜底
        isScanning = true
        scope.launch(Dispatchers.IO) { NsdHelper.scanSubnet(context) }
        delay(4_000)
        isScanning = false
    }

    DisposableEffect(Unit) {
        onDispose {
            // 不停止 discovery，保持后台持续扫描
            // 只有 app 完全退出时才停
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            SettingsHeroTopBar(
                onBack = onBack,
                title = stringResource(R.string.nearby_auralis_title),
                subtitle = "",
                actions = {
                    AuralisMinimalIconButton(
                        onClick = { showManualDialog = true },
                        contentDescription = stringResource(R.string.nearby_manual_title)
                    ) {
                        Icon(Icons.Filled.Link, stringResource(R.string.nearby_manual_title), modifier = Modifier.size(20.dp))
                    }
                    if (isScanning) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(end = 6.dp)
                        ) {
                            val inf = rememberInfiniteTransition(label = "scan")
                            val angle by inf.animateFloat(
                                initialValue = 0f, targetValue = 360f,
                                animationSpec = infiniteRepeatable(tween(1200, easing = LinearEasing)),
                                label = "rot"
                            )
                            Icon(
                                Icons.Filled.Sync, null,
                                modifier = Modifier.size(18.dp).graphicsLayer { rotationZ = angle },
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.scanning_label), fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                        }
                    } else {
                        AuralisMinimalIconButton(
                            onClick = {
                                scope.launch {
                                    isScanning = true
                                    NsdHelper.startDiscovery(context)
                                    val subnet = launch(Dispatchers.IO) { NsdHelper.scanSubnet(context) }
                                    delay(5_000)
                                    subnet.join()
                                    isScanning = false
                                }
                            },
                            contentDescription = stringResource(R.string.action_rescan)
                        ) {
                            Icon(Icons.Filled.Refresh, stringResource(R.string.action_rescan), modifier = Modifier.size(20.dp))
                        }
                    }
                }
            )
        }
    ) { padding ->
        Box(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentAlignment = Alignment.TopCenter
        ) {
        LazyColumn(
            modifier = Modifier.fillMaxWidth().widthIn(max = 760.dp).fillMaxHeight(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // 若 Google 附近分享正在后台传输，置顶展示可点击恢复的实时进度条
            item {
                val ncState by NearbyConnectionsTransport.state.collectAsState()
                if (ncState.phase == NearbyConnectionsTransport.Phase.CONNECTED && !showNcSheet) {
                    val pct = (ncState.progress.fraction * 100f).toInt().coerceIn(0, 100)
                    AuralisGroupCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showNcSheet = true },
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f))
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            Text(
                                text = stringResource(R.string.nc_bg_transfer_banner, pct),
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.weight(1f)
                            )
                            Icon(Icons.Filled.ChevronRight, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }

            // ── 不依赖路由器的传输（Google 附近分享）─────────────
            item {
                NearbyConnectionsEntryCard(
                    onSend = {
                        // 先校验蓝牙 / 定位 / 权限，就绪后再进选歌页，彻底杜绝选完一大堆歌才报没开蓝牙被迫重选！
                        ncRun {
                            scope.launch(Dispatchers.IO) {
                                allSongs = AppDatabase.getDatabase(context).songDao().getAllSongs().first()
                                selectedSongs = emptySet()
                                ncPickingSongs = true
                            }
                        }
                    },
                    onReceive = {
                        ncRun {
                            NearbyConnectionsTransport.startReceiving(context)
                            showNcSheet = true
                        }
                    }
                )
            }

            // ── 局域网安全配对码 + NFC 碰一碰快捷配对 ──────────────────────────────
            item {
                var lanPin by remember { mutableStateOf(AuralisServer.getPairingPin(context)) }
                AuralisGroupCard(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp)
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Filled.Lock, null, tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    stringResource(R.string.lan_pair_pin_label, lanPin),
                                    fontWeight = FontWeight.SemiBold,
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                Text(
                                    stringResource(R.string.lan_pair_pin_hint),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(onClick = {
                                val (_, newPin) = AuralisServer.rotateCredentials(context)
                                lanPin = newPin
                                try {
                                    NsdHelper.unregister()
                                    NsdHelper.register(context)
                                } catch (_: Exception) {}
                            }) {
                                Icon(Icons.Filled.Refresh, stringResource(R.string.lan_pair_pin_refresh))
                            }
                        }
                        if (NfcSongShareManager.isNfcSupported(context)) {
                            AuralisActionButton(
                                text = stringResource(R.string.pair_nfc_button),
                                style = AuralisButtonStyle.TONAL,
                                pill = true,
                                height = 36.dp,
                                leadingIcon = { Icon(Icons.Filled.Nfc, null, modifier = Modifier.size(16.dp)) },
                                onClick = {
                                    if (!NfcSongShareManager.isNfcEnabled(context)) {
                                        NfcSongShareManager.openNfcSettings(context)
                                    } else {
                                        showNfcPairDialog = true
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }
            }

            // ── 一起听：房主开关 ─────────────────────────────
            item {
                val isHosting by RoomManager.isHosting.collectAsState()
                AuralisGroupCard(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            if (isHosting) Icons.Filled.Headset else Icons.Outlined.Headset,
                            null,
                            tint = if (isHosting) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.nearby_allow_listen_together), fontWeight = FontWeight.Medium, style = MaterialTheme.typography.bodyMedium)
                            Text(
                                if (isHosting) stringResource(R.string.nearby_hosting_on_subtitle) else stringResource(R.string.nearby_hosting_off_subtitle),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        AuralisSwitch(
                            checked = isHosting,
                            onCheckedChange = { if (it) RoomManager.startHosting(context) else RoomManager.stopHosting(context) }
                        )
                    }
                }
            }

            // ── 已绑定设备 ─────────────────────────────────────
            if (boundDevices.isNotEmpty()) {
                item {
                    Text(
                        stringResource(R.string.bound_label),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(start = 4.dp, bottom = 4.dp)
                    )
                }
                items(boundDevices, key = { it.deviceId }) { bound ->
                    val liveDevice = discoveredDevices.firstOrNull { it.deviceId == bound.deviceId }
                    val isOnline   = liveDevice?.reachable == true
                    val isHosting  = liveDevice?.hostingRoom == true
                    val isListeningTogether = joinedRoomHost?.deviceId == bound.deviceId
                    BoundDeviceCard(
                        bound      = bound,
                        isOnline   = isOnline,
                        isHostingRoom = isHosting,
                        isListeningTogether = isListeningTogether,
                        onSend     = {
                            if (liveDevice != null) {
                                selectedDevice = liveDevice
                                scope.launch(Dispatchers.IO) {
                                    allSongs = AppDatabase.getDatabase(context).songDao()
                                        .getAllSongs().first()
                                    // 预选当前歌
                                    currentSong?.let { selectedSongs = setOf(it.data) }
                                }
                                showSongPicker = true
                            }
                        },
                        onPushCurrent = {
                            if (liveDevice != null && currentSong != null) {
                                scope.launch {
                                    val ok = pushSong(context, liveDevice, currentSong, gson)
                                    val msg = if (ok) context.getString(R.string.pushed_to_device, liveDevice.deviceName)
                                    else context.getString(R.string.push_failed)
                                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                }
                            }
                        },
                        onToggleListenTogether = {
                            if (isListeningTogether) {
                                RoomManager.leave()
                            } else if (liveDevice != null) {
                                RoomManager.join(liveDevice)
                            }
                        },
                        onUnbind   = {
                            BoundDeviceStore.unbind(context, bound.deviceId)
                        },
                        hasCurrent = currentSong != null && isOnline
                    )
                }
                item { Spacer(Modifier.height(8.dp)) }
            }

            // ── 发现的新设备 ───────────────────────────────────
            val newDevices = discoveredDevices.filter { d ->
                boundDevices.none { it.deviceId == d.deviceId }
            }

            item {
                Text(
                    if (newDevices.isEmpty() && !isScanning) stringResource(R.string.no_devices_nearby)
                    else stringResource(R.string.new_devices_found),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(start = 4.dp, bottom = 4.dp)
                )
            }

            if (newDevices.isEmpty() && !isScanning) {
                item {
                    Text(
                        stringResource(R.string.nearby_no_devices_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 4.dp)
                    )
                }
            }

            items(newDevices, key = { it.deviceId }) { device ->
                NewDeviceCard(
                    device  = device,
                    onBind  = { deviceToBindDialog = device },
                    onSend  = {
                        selectedDevice = device
                        scope.launch(Dispatchers.IO) {
                            allSongs = AppDatabase.getDatabase(context).songDao()
                                .getAllSongs().first()
                            currentSong?.let { selectedSongs = setOf(it.data) }
                        }
                        showSongPicker = true
                    }
                )
            }

            item { Spacer(Modifier.height(80.dp)) }
        }
        }
    }

    // ── 一键请求配对弹窗（支持零输码屏幕确认 + 6 位 PIN 备用回退）────────────────────
    deviceToBindDialog?.let { device ->
        var usePinMode by remember(device.deviceId) { mutableStateOf(false) }
        var pinInput by remember(device.deviceId) { mutableStateOf("") }
        var pairingBusy by remember(device.deviceId) { mutableStateOf(false) }
        var activeVerifyCode by remember(device.deviceId) { mutableStateOf<String?>(null) }
        var pairStatusMsg by remember(device.deviceId) { mutableStateOf<String?>(null) }
        var pairIsError by remember(device.deviceId) { mutableStateOf(false) }
        var pairJob by remember(device.deviceId) { mutableStateOf<kotlinx.coroutines.Job?>(null) }

        DisposableEffect(device.deviceId) {
            onDispose { pairJob?.cancel() }
        }

        AlertDialog(
            onDismissRequest = {
                pairJob?.cancel()
                deviceToBindDialog = null
            },
            modifier = Modifier.auralisGlassDialogBorder(),
            shape = RoundedCornerShape(24.dp),
            containerColor = rememberGlassSurfaceStyle(strong = true).fill,
            tonalElevation = 0.dp,
            icon = { Icon(Icons.Filled.Link, null, tint = MaterialTheme.colorScheme.primary) },
            title = { Text(stringResource(R.string.bind_device_title)) },
            text  = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        stringResource(R.string.bind_device_body, device.deviceName),
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (usePinMode) {
                        AuralisTextField(
                            value = pinInput,
                            onValueChange = { if (it.length <= 6) pinInput = it.filter(Char::isDigit) },
                            placeholder = stringResource(R.string.lan_pair_pin_input_label),
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else if (activeVerifyCode != null) {
                        val codeDigits = activeVerifyCode!!.toCharArray().joinToString("  ")
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(18.dp),
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.36f))
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 14.dp, horizontal = 16.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.pair_verify_code_label),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.82f),
                                    fontWeight = FontWeight.SemiBold,
                                    letterSpacing = 1.4.sp
                                )
                                Text(
                                    text = codeDigits,
                                    style = MaterialTheme.typography.displaySmall,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.padding(top = 2.dp)
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(14.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Text(
                                        text = stringResource(R.string.pair_one_tap_waiting_hint, device.deviceName),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        textAlign = TextAlign.Center
                                    )
                                }
                            }
                        }
                    }
                    if (pairStatusMsg != null && (pairIsError || activeVerifyCode == null)) {
                        Text(
                            text = pairStatusMsg!!,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (pairIsError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    TextButton(
                        enabled = !pairingBusy,
                        onClick = {
                            usePinMode = !usePinMode
                            activeVerifyCode = null
                            pairStatusMsg = null
                            pairIsError = false
                        },
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)
                    ) {
                        Text(
                            text = if (usePinMode) stringResource(R.string.pair_one_tap_action)
                                else stringResource(R.string.pair_use_pin_instead),
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                }
            },
            confirmButton = {
                ApplyDialogBlur()
                Button(
                    enabled = !pairingBusy && (!usePinMode || pinInput.length == 6),
                    onClick = {
                        pairingBusy = true
                        pairIsError = false
                        pairStatusMsg = null
                        pairJob?.cancel()
                        pairJob = scope.launch {
                            if (usePinMode) {
                                val paired = NsdHelper.connectManually(context, device.host, device.port, pinInput.trim())
                                pairingBusy = false
                                if (paired != null && paired.authToken.isNotBlank()) {
                                    BoundDeviceStore.bind(
                                        context,
                                        BoundDevice(
                                            deviceId = paired.deviceId,
                                            displayName = paired.deviceName,
                                            lastSeenMs = System.currentTimeMillis(),
                                            authToken = paired.authToken,
                                            lastIp = paired.host
                                        )
                                    )
                                    deviceToBindDialog = null
                                } else {
                                    pairIsError = true
                                    pairStatusMsg = context.getString(R.string.nearby_manual_failed)
                                }
                            } else {
                                val verifyCode = "%03d".format((100..999).random())
                                val reqId = java.util.UUID.randomUUID().toString().take(12)
                                activeVerifyCode = verifyCode
                                val tokenRes = requestOneTapPairing(context, device, reqId, verifyCode)
                                pairingBusy = false
                                when (tokenRes.first) {
                                    "approved" -> {
                                        val tok = tokenRes.second
                                        BoundDeviceStore.bind(
                                            context,
                                            BoundDevice(
                                                deviceId = device.deviceId,
                                                displayName = device.deviceName,
                                                lastSeenMs = System.currentTimeMillis(),
                                                authToken = tok,
                                                lastIp = device.host
                                            )
                                        )
                                        if (tok.isNotBlank()) NsdHelper.updateAuthToken(device.deviceId, tok)
                                        deviceToBindDialog = null
                                    }
                                    "rejected" -> {
                                        activeVerifyCode = null
                                        pairIsError = true
                                        pairStatusMsg = context.getString(R.string.pair_one_tap_rejected, device.deviceName)
                                    }
                                    else -> {
                                        activeVerifyCode = null
                                        pairIsError = true
                                        pairStatusMsg = context.getString(R.string.pair_one_tap_timeout)
                                    }
                                }
                            }
                        }
                    }
                ) {
                    if (pairingBusy) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(
                        when {
                            pairingBusy && !usePinMode -> stringResource(R.string.pair_one_tap_waiting_button)
                            usePinMode -> stringResource(R.string.action_bind)
                            else -> stringResource(R.string.pair_one_tap_action)
                        }
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        pairJob?.cancel()
                        deviceToBindDialog = null
                    }
                ) {
                    Text(stringResource(R.string.action_not_now), maxLines = 1, softWrap = false)
                }
            }
        )
    }

    // ── NFC 碰一碰配对就绪弹窗（支持广播本机 / 主动扫描切换，彻底杜绝双开卡碰卡死锁） ──
    if (showNfcPairDialog) {
        val activity = context as? android.app.Activity
        var nfcScanMode by remember { mutableStateOf(false) }
        val lastTapAt by NfcSongShareManager.lastTapEventAtMs.collectAsState()
        val lastCompleted by NfcSongShareManager.lastNfcPairCompleted.collectAsState()
        val startTapRef = remember { lastTapAt }
        val startCompletedAtRef = remember { lastCompleted?.first ?: 0L }
        val pairedPeerName = lastCompleted?.takeIf { it.first > startCompletedAtRef }?.second
        val tapSucceeded = pairedPeerName != null || lastTapAt > startTapRef

        DisposableEffect(nfcScanMode) {
            if (nfcScanMode) {
                NfcSongShareManager.startActivePairScanMode(activity)
            } else {
                NfcSongShareManager.startHcePairBroadcast(activity, context)
            }
            onDispose { NfcSongShareManager.endStudioSession(activity) }
        }
        LaunchedEffect(pairedPeerName, lastTapAt) {
            if (pairedPeerName != null) {
                delay(900)
                showNfcPairDialog = false
            } else if (lastTapAt > startTapRef) {
                // 等待最多 1.6 秒接收对端双向回调展示对方名称，超时后自动收起
                delay(1_600)
                showNfcPairDialog = false
            }
        }
        // 扫描模式下若对方配对包到达（已被 MusicAppScreen 全局消费并写入 BoundDeviceStore），自动关闭弹窗
        val initialBoundCount = remember { boundDevices.size }
        LaunchedEffect(boundDevices.size) {
            if (nfcScanMode && boundDevices.size > initialBoundCount) {
                delay(500)
                showNfcPairDialog = false
            }
        }

        val pulseInf = rememberInfiniteTransition(label = "nfcPulse")
        val pulseScale by pulseInf.animateFloat(
            initialValue = 0.94f,
            targetValue = 1.08f,
            animationSpec = infiniteRepeatable(tween(900, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "nfcPulseScale"
        )

        AlertDialog(
            onDismissRequest = { showNfcPairDialog = false },
            modifier = Modifier.auralisGlassDialogBorder(),
            shape = RoundedCornerShape(24.dp),
            containerColor = rememberGlassSurfaceStyle(strong = true).fill,
            tonalElevation = 0.dp,
            icon = {
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .graphicsLayer {
                            val s = if (tapSucceeded) 1f else pulseScale
                            scaleX = s
                            scaleY = s
                        }
                        .clip(CircleShape)
                        .background(
                            if (tapSucceeded) Color(0xFF4ADE80).copy(alpha = 0.18f)
                            else MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        if (tapSucceeded) Icons.Filled.CheckCircle else Icons.Filled.Nfc,
                        null,
                        tint = if (tapSucceeded) Color(0xFF4ADE80) else MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(30.dp)
                    )
                }
            },
            title = {
                Text(
                    text = when {
                        pairedPeerName != null -> stringResource(R.string.pair_nfc_paired_done, pairedPeerName)
                        nfcScanMode -> stringResource(R.string.pair_nfc_scan_title)
                        else -> stringResource(R.string.pair_nfc_waiting_title)
                    },
                    textAlign = TextAlign.Center
                )
            },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = if (nfcScanMode) stringResource(R.string.pair_nfc_scan_desc)
                            else stringResource(R.string.pair_nfc_waiting_desc),
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (!tapSucceeded) {
                        AuralisSegmentedTabs(
                            items = listOf(
                                stringResource(R.string.pair_nfc_mode_broadcast),
                                stringResource(R.string.pair_nfc_mode_scan)
                            ),
                            selectedIndex = if (nfcScanMode) 1 else 0,
                            onSelect = { idx -> nfcScanMode = (idx == 1) }
                        )
                    }
                }
            },
            confirmButton = {
                ApplyDialogBlur()
                TextButton(onClick = { showNfcPairDialog = false }) {
                    Text(stringResource(R.string.action_close))
                }
            }
        )
    }

    if (showManualDialog) ManualConnectDialog(onDismiss = { showManualDialog = false })

    // Nearby Connections：发送方先选歌，选好后若蓝牙被中途关闭也不清选、不关窗
    if (ncPickingSongs) {
        SongPickerSheet(
            songs      = allSongs,
            selected   = selectedSongs,
            onToggle   = { path ->
                selectedSongs = if (selectedSongs.contains(path)) selectedSongs - path else selectedSongs + path
            },
            isSending  = false,
            sendResult = null,
            onSend     = {
                val toSend = allSongs.filter { selectedSongs.contains(it.data) }
                if (toSend.isEmpty()) return@SongPickerSheet
                ncRun {
                    ncPickingSongs = false
                    selectedSongs  = emptySet()
                    NearbyConnectionsTransport.startSending(context, toSend)
                    showNcSheet = true
                }
            },
            onDismiss  = {
                ncPickingSongs = false
                selectedSongs  = emptySet()
            }
        )
    }
    if (showNcSheet) NearbyConnectionsSheet(onDismiss = { showNcSheet = false })

    // ── 选歌弹窗 ────────────────────────────────────────────────
    if (showSongPicker && selectedDevice != null) {
        SongPickerSheet(
            songs        = allSongs,
            selected     = selectedSongs,
            onToggle     = { path ->
                selectedSongs = if (selectedSongs.contains(path))
                    selectedSongs - path else selectedSongs + path
            },
            isSending    = isSending,
            sendResult   = sendResult,
            sendSucceeded = sendSucceeded,
            onSend       = {
                val device = selectedDevice ?: return@SongPickerSheet
                val toSend = allSongs.filter { selectedSongs.contains(it.data) }
                if (toSend.isEmpty()) return@SongPickerSheet
                isSending = true
                sendResult = null
                sendSucceeded = false
                // 放到进程级传输协程作用域，防止发送方点返回退出设置页时中断推送！
                val job = AuralisTransferRuntime.scope.launch {
                    val ok = sendSongs(context, device, toSend, gson)
                    withContext(Dispatchers.Main) {
                        isSending = false
                        sendSucceeded = ok
                        sendResult = if (ok) context.getString(R.string.nearby_sent_waiting_confirm) else context.getString(R.string.transfer_failed_maybe_not_receiving)
                        if (ok) {
                            delay(1500)
                            showSongPicker = false
                            selectedSongs  = emptySet()
                            sendResult     = null
                            sendSucceeded  = false
                        }
                    }
                }
                job.invokeOnCompletion { /* lifecycle independent of NearbyScreen */ }
            },
            onDismiss = {
                showSongPicker = false
                selectedSongs  = emptySet()
                sendResult     = null
                sendSucceeded  = false
            }
        )
    }
}

// ── 已绑定设备卡片 ────────────────────────────────────────────────

@Composable
private fun BoundDeviceCard(
    bound: BoundDevice,
    isOnline: Boolean,
    isHostingRoom: Boolean,
    hasCurrent: Boolean,
    isListeningTogether: Boolean,
    onSend: () -> Unit,
    onPushCurrent: () -> Unit,
    onToggleListenTogether: () -> Unit,
    onUnbind: () -> Unit
) {
    var expanded by remember { mutableStateOf(false) }

    AuralisGroupCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp)
    ) {
        Column(
            modifier = if (isOnline) Modifier.background(MaterialTheme.colorScheme.primary.copy(alpha = 0.08f)) else Modifier
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // 状态指示灯
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(
                            if (isOnline) Color(0xFF4CAF50) else Color(0xFF9E9E9E)
                        )
                )
                Spacer(Modifier.width(12.dp))
                Icon(
                    Icons.Filled.PhoneAndroid, null,
                    modifier = Modifier.size(28.dp),
                    tint = if (isOnline) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        bound.displayName,
                        fontWeight = FontWeight.SemiBold,
                        style = MaterialTheme.typography.bodyLarge
                    )
                    Text(
                        if (isOnline) stringResource(R.string.online_bound_label) else stringResource(R.string.offline_bound_label),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Icon(
                    if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                    null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            AnimatedVisibility(visible = expanded) {
                Column(modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        // 投喂当前歌
                        if (hasCurrent) {
                            AuralisActionButton(
                                text = stringResource(R.string.action_push_current_song),
                                style = AuralisButtonStyle.PRIMARY,
                                leadingIcon = { Icon(Icons.Filled.Send, null, modifier = Modifier.size(15.dp)) },
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 10.dp),
                                onClick = onPushCurrent
                            )
                        }
                        // 选歌发送
                        AuralisActionButton(
                            text = stringResource(R.string.action_pick_songs_to_send),
                            style = AuralisButtonStyle.TONAL,
                            enabled = isOnline,
                            leadingIcon = { Icon(Icons.Filled.FolderOpen, null, modifier = Modifier.size(15.dp)) },
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(horizontal = 10.dp),
                            onClick = onSend
                        )
                        // 解绑
                        IconButton(onClick = onUnbind) {
                            Icon(
                                Icons.Filled.LinkOff, stringResource(R.string.action_unbind),
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    // 一起听：仅在对方开启「允许一起听」或已加入房间时可点
                    val canJoinRoom = isOnline && (isHostingRoom || isListeningTogether)
                    AuralisActionButton(
                        text = when {
                            isListeningTogether -> stringResource(R.string.listening_together_active)
                            isOnline && !isHostingRoom -> stringResource(R.string.nearby_host_off_label)
                            else -> stringResource(R.string.listen_along)
                        },
                        style = if (isListeningTogether) AuralisButtonStyle.PRIMARY else AuralisButtonStyle.TONAL,
                        enabled = canJoinRoom,
                        leadingIcon = {
                            Icon(
                                if (isListeningTogether) Icons.Filled.Headset else Icons.Outlined.Headset,
                                null, modifier = Modifier.size(16.dp)
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                        onClick = onToggleListenTogether
                    )
                }
            }
        }
    }
}

// ── 手动连接对话框 ────────────────────────────────────────────────
// 自动发现（mDNS）被网络拦截时的兜底：直接输入对方 IP。

@Composable
private fun ManualConnectDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var host by remember { mutableStateOf("") }
    var pairPin by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val myIps = remember { LanNet.localIpv4().map { it.ip } }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        modifier = Modifier.auralisGlassDialogBorder(),
        shape = RoundedCornerShape(24.dp),
        containerColor = rememberGlassSurfaceStyle(strong = true).fill,
        tonalElevation = 0.dp,
        icon = { Icon(Icons.Filled.Link, null, tint = MaterialTheme.colorScheme.primary) },
        title = { Text(stringResource(R.string.nearby_manual_title)) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    stringResource(R.string.nearby_manual_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (myIps.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        stringResource(R.string.nearby_manual_my_ip, myIps.joinToString(", ")),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Medium
                    )
                }
                Spacer(Modifier.height(12.dp))
                AuralisTextField(
                    value = host,
                    onValueChange = { host = it; error = null },
                    placeholder = stringResource(R.string.nearby_manual_ip_label),
                    modifier = Modifier.fillMaxWidth()
                )
                error?.let {
                    Spacer(Modifier.height(4.dp))
                    Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                }
                Spacer(Modifier.height(8.dp))
                AuralisTextField(
                    value = pairPin,
                    onValueChange = { pairPin = it.filter(Char::isDigit).take(6); error = null },
                    placeholder = stringResource(R.string.lan_pair_pin_input_label),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            ApplyDialogBlur()
            AuralisActionButton(
                text = stringResource(R.string.nearby_manual_connect),
                style = AuralisButtonStyle.PRIMARY,
                enabled = host.isNotBlank() && !busy,
                leadingIcon = if (busy) {
                    { CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp) }
                } else null,
                onClick = {
                    busy = true
                    scope.launch {
                        val parts = host.trim().split(':')
                        val h = parts[0]
                        val p = parts.getOrNull(1)?.toIntOrNull() ?: AuralisServer.PORT
                        val dev = NsdHelper.connectManually(context, h, p, pairPin)
                        busy = false
                        if (dev != null) {
                            if (dev.authToken.isNotBlank()) {
                                BoundDeviceStore.bind(
                                    context,
                                    BoundDevice(
                                        deviceId = dev.deviceId,
                                        displayName = dev.deviceName,
                                        lastSeenMs = System.currentTimeMillis(),
                                        authToken = dev.authToken,
                                        lastIp = dev.host
                                    )
                                )
                            }
                            onDismiss()
                        }
                        else error = context.getString(R.string.nearby_manual_failed, host.trim())
                    }
                }
            )
        },
        dismissButton = {
            AuralisActionButton(
                text = stringResource(android.R.string.cancel),
                style = AuralisButtonStyle.GHOST,
                enabled = !busy,
                onClick = onDismiss
            )
        }
    )
}

// ── 新发现设备卡片 ────────────────────────────────────────────────

@Composable
private fun NewDeviceCard(
    device: DiscoveredDevice,
    onBind: () -> Unit,
    onSend: () -> Unit
) {
    AuralisGroupCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                Icons.Outlined.PhoneAndroid, null,
                modifier = Modifier.size(28.dp),
                tint     = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(device.deviceName, fontWeight = FontWeight.Medium)
                Text(
                    device.host,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (!device.reachable) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        stringResource(
                            when {
                                device.lastError == "refused"     -> R.string.nearby_err_refused
                                device.lastError == "read_timeout" -> R.string.nearby_err_frozen
                                device.lastError == "unreachable" -> R.string.nearby_err_noroute
                                else                              -> R.string.nearby_unreachable_hint
                            }
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
            AuralisActionButton(
                text = stringResource(R.string.action_bind),
                style = AuralisButtonStyle.GHOST,
                height = 34.dp,
                contentPadding = PaddingValues(horizontal = 10.dp),
                onClick = onBind
            )
            Spacer(Modifier.width(4.dp))
            AuralisActionButton(
                text = stringResource(R.string.action_send),
                style = AuralisButtonStyle.TONAL,
                enabled = device.reachable,
                height = 34.dp,
                contentPadding = PaddingValues(horizontal = 12.dp),
                leadingIcon = { Icon(Icons.Filled.Send, null, modifier = Modifier.size(14.dp)) },
                onClick = onSend
            )
        }
    }
}

// ── 选歌底部面板 ────────────────────────────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SongPickerSheet(
    songs: List<Song>,
    selected: Set<String>,
    onToggle: (String) -> Unit,
    isSending: Boolean,
    sendResult: String?,
    sendSucceeded: Boolean = false,
    onSend: () -> Unit,
    onDismiss: () -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    // 默认改成按时间排序、新的在前——传歌/备份场景下，最想先看到的通常是最近改动过的歌，
    // 而不是按名字排序时东一个西一个混在列表中间。
    var sortAscending by remember { mutableStateOf(false) }
    var sortType by remember { mutableStateOf("Date") }
    var showSortMenu by remember { mutableStateOf(false) }

    val displaySongs = remember(songs, searchQuery, sortType, sortAscending) {
        songs
            .filter {
                searchQuery.isBlank() ||
                        it.title.contains(searchQuery, ignoreCase = true) ||
                        it.artist.contains(searchQuery, ignoreCase = true)
            }
            .let { list ->
                val sorted = when (sortType) {
                    "Artist"    -> list.sortedBy { it.artist }
                    "Album"     -> list.sortedBy { it.album }
                    "Date"      -> list.sortedBy { it.dateModified }
                    "Size"      -> list.sortedBy { it.size }
                    "PlayCount" -> list.sortedBy { it.playCount }
                    else        -> list.sortedBy { it.title }
                }
                if (sortAscending) sorted else sorted.reversed()
            }
    }

    val sheetGlass = rememberGlassSurfaceStyle(strong = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        containerColor = sheetGlass.fill,
        scrimColor = Color.Black.copy(alpha = 0.22f),
        tonalElevation = 0.dp
    ) {
        ApplyDialogBlur()
        HorizontalDivider(color = sheetGlass.border, thickness = 0.75.dp)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .navigationBarsPadding()
        ) {
            // 标题行
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    stringResource(R.string.select_songs_to_send_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    stringResource(R.string.selected_count_label, selected.size),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            Spacer(Modifier.height(10.dp))

            // 搜索栏 + 排序按钮
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AuralisTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    modifier = Modifier.weight(1f),
                    placeholder = stringResource(R.string.search_song_artist_placeholder),
                    leadingIcon = { Icon(Icons.Filled.Search, null, modifier = Modifier.size(18.dp)) },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }, modifier = Modifier.size(30.dp)) {
                                Icon(Icons.Filled.Clear, null, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                )
                Box {
                    IconButton(
                        onClick = { showSortMenu = true },
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color.White.copy(alpha = 0.08f))
                    ) {
                        Icon(Icons.Filled.Sort, stringResource(R.string.action_sort), tint = MaterialTheme.colorScheme.primary)
                    }
                    val sortMenuGlass = rememberGlassSurfaceStyle(strong = true)
                    DropdownMenu(
                        expanded = showSortMenu,
                        onDismissRequest = { showSortMenu = false },
                        shape = RoundedCornerShape(16.dp),
                        containerColor = sortMenuGlass.fill,
                        border = BorderStroke(0.75.dp, sortMenuGlass.border),
                        shadowElevation = 0.dp,
                        tonalElevation = 0.dp
                    ) {
                        DropdownMenuItem(
                            text = {
                                Text(
                                    if (sortAscending) stringResource(R.string.sort_ascending) else stringResource(R.string.sort_descending),
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.Bold
                                )
                            },
                            leadingIcon = { Icon(Icons.Filled.SwapVert, null, tint = MaterialTheme.colorScheme.primary) },
                            onClick = { sortAscending = !sortAscending; showSortMenu = false }
                        )
                        HorizontalDivider(modifier = Modifier.padding(horizontal = 12.dp))
                        listOf(
                            "Name"      to stringResource(R.string.sort_by_name),
                            "Artist"    to stringResource(R.string.sort_by_artist),
                            "Album"     to stringResource(R.string.sort_by_album),
                            "Date"      to stringResource(R.string.sort_by_date),
                            "Size"      to stringResource(R.string.sort_by_size),
                            "PlayCount" to stringResource(R.string.sort_by_play_count)
                        ).forEach { (type, label) ->
                            val selected = sortType == type
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        label,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                        color = if (selected) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.onSurface
                                    )
                                },
                                trailingIcon = if (selected) {
                                    { Icon(Icons.Filled.Check, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp)) }
                                } else null,
                                onClick = { sortType = type; showSortMenu = false }
                            )
                        }
                    }
                }
                // 全选/全不选（严格按当前筛选列表判断）
                val allFilteredSelected = displaySongs.isNotEmpty() && displaySongs.all { it.data in selected }
                IconButton(
                    onClick = {
                        if (allFilteredSelected) {
                            displaySongs.forEach { if (it.data in selected) onToggle(it.data) }
                        } else {
                            displaySongs.filter { it.data !in selected }
                                .forEach { onToggle(it.data) }
                        }
                    },
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.White.copy(alpha = 0.08f))
                ) {
                    Icon(
                        if (allFilteredSelected)
                            Icons.Filled.CheckBox
                        else
                            Icons.Filled.CheckBoxOutlineBlank,
                        contentDescription = stringResource(R.string.action_select_all),
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            // 歌曲列表
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .heightIn(max = 380.dp)
            ) {
                items(displaySongs, key = { it.data }) { song ->
                    val isChecked = selected.contains(song.data)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onToggle(song.data) }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = isChecked,
                            onCheckedChange = { onToggle(song.data) }
                        )
                        Spacer(Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                song.title,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                song.artist,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1
                            )
                        }
                    }
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)
                    )
                }

                if (displaySongs.isEmpty()) {
                    item {
                        Box(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 40.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                stringResource(R.string.no_matching_songs),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            sendResult?.let {
                Text(
                    it,
                    color = if (sendSucceeded) Color(0xFF4ADE80)
                    else MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
            }

            Button(
                onClick = onSend,
                enabled = selected.isNotEmpty() && !isSending,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp)
            ) {
                if (isSending) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.transferring_ellipsis))
                } else {
                    Icon(Icons.Filled.Send, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.send_count_label, selected.size))
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

// ── 接收推送弹窗（在 MusicAppScreen 层调用） ─────────────────────

@Composable
fun IncomingPushDialog(
    request: PushRequest,
    onAccept: () -> Unit,
    onDismiss: () -> Unit
) {
    val coverBitmap = remember(request.coverBase64) {
        if (request.coverBase64.isNotEmpty()) {
            try {
                val bytes = android.util.Base64.decode(request.coverBase64, android.util.Base64.NO_WRAP)
                android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
            } catch (_: Exception) { null }
        } else null
    }

    val items = remember(request) { request.allItems() }
    val totalSize = remember(items) { items.sumOf { it.size.coerceAtLeast(0L) } }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.auralisGlassDialogBorder(RoundedCornerShape(28.dp)),
        shape = RoundedCornerShape(28.dp),
        containerColor = rememberGlassSurfaceStyle(strong = true).fill,
        tonalElevation = 0.dp,
        text = {
            ApplyDialogBlur()
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // 封面
                Box(
                    modifier = Modifier
                        .size(120.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    if (coverBitmap != null) {
                        androidx.compose.foundation.Image(
                            bitmap = coverBitmap,
                            contentDescription = null,
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop
                        )
                    } else {
                        Icon(
                            Icons.Filled.MusicNote, null,
                            modifier = Modifier.size(48.dp),
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }

                Spacer(Modifier.height(16.dp))

                // 发送者
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Filled.PhoneAndroid, null,
                            modifier = Modifier.size(14.dp),
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            request.senderName,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }

                Spacer(Modifier.height(12.dp))

                Text(
                    if (items.size > 1)
                        stringResource(R.string.nearby_wants_share_count, items.size, formatTransferBytes(totalSize))
                    else stringResource(R.string.wants_to_share_song),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Spacer(Modifier.height(6.dp))

                Text(
                    request.songTitle,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
                Text(
                    request.artist,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
                if (items.size > 1) {
                    Text(
                        stringResource(R.string.nearby_and_more, items.size - 1),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        textAlign = TextAlign.Center
                    )
                }

                if (items.any { it.hasLrc }) {
                    Spacer(Modifier.height(8.dp))
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f)
                    ) {
                        Text(
                            stringResource(R.string.has_lyrics_badge),
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onAccept,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp)
            ) {
                Icon(Icons.Filled.Download, null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.action_receive_now))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth()
            ) { Text(stringResource(R.string.action_not_now_alt)) }
        }
    )
}

// ── 网络操作（suspend） ───────────────────────────────────────────

private val httpClient = OkHttpClient.Builder()
    .connectionPool(okhttp3.ConnectionPool(8, 2, TimeUnit.MINUTES))
    .dispatcher(okhttp3.Dispatcher().apply {
        maxRequests = 16
        maxRequestsPerHost = 8
    })
    .retryOnConnectionFailure(true)
    .connectTimeout(8, TimeUnit.SECONDS)
    .readTimeout(90, TimeUnit.SECONDS)
    .writeTimeout(30, TimeUnit.SECONDS)
    .build()

/** 将候选地址按 IPv4 优先、去重排序，避免双栈手机走慢速 IPv6 路由器回环。 */
internal fun resolveTransferHosts(preferredIpv4: String, fallbackIp: String, extraHosts: List<String> = emptyList()): List<String> {
    val raw = buildList {
        if (preferredIpv4.isNotBlank()) add(preferredIpv4.trim())
        if (fallbackIp.isNotBlank()) add(fallbackIp.trim())
        extraHosts.forEach { if (it.isNotBlank()) add(it.trim()) }
    }.distinct()
    val ipv4 = raw.filter { h -> !h.contains(':') && h.all { it.isDigit() || it == '.' } }
    val others = raw.filter { it !in ipv4 }
    return ipv4 + others
}

private fun deviceCandidateHosts(device: DiscoveredDevice): List<String> {
    val fresh = NsdHelper.currentDevice(device.deviceId) ?: device
    return resolveTransferHosts("", fresh.host, fresh.altHosts)
}

/** 一次批量接收的进度。 */
data class TransferProgress(
    val doneFiles: Int = 0,
    val totalFiles: Int = 0,
    val failedFiles: Int = 0,
    val bytes: Long = 0L,
    val totalBytes: Long = 0L,
    val speedBps: Long = 0L
) {
    /** 已知总字节数就按字节算（最平滑）；否则多首歌按完成数算；单首且大小未知时是"不确定"进度。 */
    val determinate: Boolean get() = totalBytes > 0 || totalFiles > 1
    val fraction: Float get() = when {
        totalBytes > 0 -> (bytes.toFloat() / totalBytes).coerceIn(0f, 1f)
        totalFiles > 0 -> doneFiles.toFloat() / totalFiles
        else -> 0f
    }
}

data class BatchResult(val ok: Int, val failed: Int)

fun formatTransferBytes(b: Long): String = when {
    b >= 1L shl 30 -> String.format(java.util.Locale.US, "%.2f GB", b / 1073741824.0)
    b >= 1L shl 20 -> String.format(java.util.Locale.US, "%.1f MB", b / 1048576.0)
    b >= 1024      -> String.format(java.util.Locale.US, "%.0f KB", b / 1024.0)
    else           -> "$b B"
}

/**
 * 一次推送一批歌（只发一条通知，对方只需确认一次）。返回对方是否接受了这次推送。
 * 统一自动优先 IPv4 候选地址，并在请求体附带本机同子网 IPv4（senderIpv4），确保主界面传歌与设置页传歌走完全一致的高速直连链路。
 */
suspend fun pushSongs(
    context: Context,
    device: DiscoveredDevice,
    songs: List<Song>,
    gson: Gson
): Boolean = withContext(Dispatchers.IO) {
    try {
        val freshDevice = NsdHelper.currentDevice(device.deviceId) ?: device
        val existing = songs.distinctBy { it.data }.filter { java.io.File(it.data).exists() }
        if (existing.isEmpty()) {
            Log.w("NearbyScreen", "要发送的歌曲文件都不存在")
            return@withContext false
        }

        // 先登记"允许对方下载这几首"，再通知对方
        AuralisServer.offer(context, existing.map { it.data })

        val items = existing.map { s ->
            val f = java.io.File(s.data)
            PushItem(
                filename = f.name,
                title    = s.title,
                artist   = s.artist,
                size     = f.length(),
                hasLrc   = java.io.File(f.parent, "${f.nameWithoutExtension}.lrc").exists()
            )
        }

        val first = existing.first()
        val coverBitmap = CoverArtCache.loadAnyLocal(context, first.data)
        val coverB64 = if (coverBitmap != null) {
            val small = Bitmap.createScaledBitmap(coverBitmap, 120, 120, true)
            val bos   = ByteArrayOutputStream()
            small.compress(Bitmap.CompressFormat.JPEG, 60, bos)
            Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP)
        } else ""

        val candidates = deviceCandidateHosts(freshDevice)
        for (targetHost in candidates) {
            val localIpv4 = LanNet.bestLocalIpv4For(targetHost).orEmpty()
            val body = gson.toJson(
                PushRequest(
                    senderName     = AuralisDeviceId.getName(context),
                    senderDeviceId = AuralisDeviceId.getId(context),
                    senderIp       = "",                       // 接收方用 TCP 连接的来源地址填写
                    songTitle      = first.title,
                    artist         = first.artist,
                    filename       = items[0].filename,
                    hasLrc         = items[0].hasLrc,
                    coverBase64    = coverB64,
                    items          = items,
                    downloadToken  = AuralisServer.getLanToken(context),
                    senderIpv4     = localIpv4
                )
            )
            val req = Request.Builder()
                .url(NsdHelper.peerUrl(targetHost, freshDevice.port, "auralis", "push"))
                .apply {
                    if (freshDevice.authToken.isNotBlank()) header(AuralisServer.HEADER_TOKEN, freshDevice.authToken)
                }
                .post(body.toRequestBody("application/json".toMediaType()))
                .build()
            val result = runCatching {
                LanNet.clientFor(context, httpClient, targetHost).newCall(req).execute().use { resp ->
                    val text = resp.body?.string().orEmpty()
                    val accepted = resp.isSuccessful && text.contains("\"ok\":true")
                    if (!accepted) Log.w("NearbyScreen", "对方没有接受推送 ($targetHost): HTTP ${resp.code} $text")
                    accepted to resp.isSuccessful
                }
            }.getOrNull()
            if (result != null) {
                if (result.first) return@withContext true
                if (result.second) return@withContext false // 对端明确拒绝（如关闭接收），不重复轰炸备用地址
            }
        }
        false
    } catch (e: Exception) {
        Log.e("NearbyScreen", "推送失败: ${e.javaClass.simpleName}: ${e.message}")
        false
    }
}

/** 单曲推送（"推送当前播放"用），内部就是一批只有一首。 */
suspend fun pushSong(context: Context, device: DiscoveredDevice, song: Song, gson: Gson): Boolean =
    pushSongs(context, device, listOf(song), gson)

/** 一键屏幕确认配对：发送配对请求并在最多 45 秒内轮询对端审批状态。返回 ("approved"|"rejected"|"timeout", token)。 */
suspend fun requestOneTapPairing(
    context: Context,
    device: DiscoveredDevice,
    requestId: String,
    verifyCode: String
): Pair<String, String> = withContext(Dispatchers.IO) {
    val fresh = NsdHelper.currentDevice(device.deviceId) ?: device
    val hosts = deviceCandidateHosts(fresh)
    val myId = AuralisDeviceId.getId(context)
    val myName = AuralisDeviceId.getName(context)
    val myToken = AuralisServer.getLanToken(context)
    AuralisServer.ensureStarted(context)

    var activeHost = ""
    for (host in hosts) {
        val localIp = LanNet.bestLocalIpv4For(host).orEmpty()
        val payload = org.json.JSONObject().apply {
            put("requestId", requestId)
            put("deviceId", myId)
            put("deviceName", myName)
            put("verifyCode", verifyCode)
            put("requesterIpv4", localIp)
            put("requesterPort", AuralisServer.PORT)
            put("requesterToken", myToken)
        }.toString()
        val req = Request.Builder()
            .url(NsdHelper.peerUrl(host, fresh.port, "auralis", "pair", "request"))
            .post(payload.toRequestBody("application/json".toMediaType()))
            .build()
        val sent = runCatching {
            LanNet.clientFor(context, httpClient, host).newCall(req).execute().use { it.isSuccessful }
        }.getOrDefault(false)
        if (sent) {
            activeHost = host
            break
        }
    }
    if (activeHost.isBlank()) return@withContext "timeout" to ""

    val client = LanNet.clientFor(context, httpClient, activeHost)
    val statusUrl = NsdHelper.peerUrl(activeHost, fresh.port, "auralis", "pair", "status")
        .newBuilder().addQueryParameter("requestId", requestId).build()
    val deadline = System.currentTimeMillis() + 45_000L
    while (System.currentTimeMillis() < deadline && isActive) {
        delay(650L)
        val poll = runCatching {
            client.newCall(Request.Builder().url(statusUrl).get().build()).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                org.json.JSONObject(resp.body?.string().orEmpty())
            }
        }.getOrNull() ?: continue
        when (poll.optString("status")) {
            "approved" -> return@withContext "approved" to poll.optString("token")
            "rejected" -> return@withContext "rejected" to ""
            "expired" -> return@withContext "timeout" to ""
        }
    }
    "timeout" to ""
}

/** NFC 碰一碰配对成功后，回连对端登记本机 Token，实现 0.5 秒双向免密绑定。 */
suspend fun completeNfcPairReciprocal(
    context: Context,
    pair: NfcSongShareManager.NfcPairPayload
): Boolean = withContext(Dispatchers.IO) {
    val targetIp = NsdHelper.normalizeLanHost(pair.ip)
        .ifBlank { NsdHelper.currentDevice(pair.deviceId)?.host.orEmpty() }
    if (targetIp.isBlank() || pair.token.isBlank()) return@withContext false
    AuralisServer.ensureStarted(context)
    val localIp = LanNet.bestLocalIpv4For(targetIp).orEmpty()
    val payload = org.json.JSONObject().apply {
        put("deviceId", AuralisDeviceId.getId(context))
        put("deviceName", AuralisDeviceId.getName(context))
        put("requesterIpv4", localIp)
        put("requesterPort", AuralisServer.PORT)
        put("requesterToken", AuralisServer.getLanToken(context))
    }.toString()
    val req = Request.Builder()
        .url(NsdHelper.peerUrl(targetIp, pair.port, "auralis", "pair", "nfc"))
        .header(AuralisServer.HEADER_TOKEN, pair.token)
        .post(payload.toRequestBody("application/json".toMediaType()))
        .build()
    runCatching {
        LanNet.clientFor(context, httpClient, targetIp).newCall(req).execute().use { it.isSuccessful }
    }.getOrDefault(false)
}

/** 把选中的歌曲一次性通知给对方；对方确认后会自己来我这里拉取。 */
suspend fun sendSongs(
    context: Context,
    device: DiscoveredDevice,
    songs: List<Song>,
    gson: Gson
): Boolean = pushSongs(context, device, songs, gson)

/** 同时下载路数：4 路并发可稳定打满 5GHz Wi-Fi 吞吐，兼顾闪存写入压力。 */
private const val DOWNLOAD_CONCURRENCY = 4

/** 生产-消费异步写盘队列用的数据块。 */
private class TransferChunk(val data: ByteArray, val length: Int)
private val CHUNK_EOF = TransferChunk(ByteArray(0), -1)

/**
 * 批量接收：
 * - 前台服务 + TransferLocks 全程保活，退后台/息屏不断流不降速；
 * - 优先使用发送方附带的同子网 IPv4（失败自动回退 senderIp），避免 IPv6 路由器回环减速；
 * - 4 路并发 + 异步网络读/MediaStore FUSE 写解耦（2MB 缓冲队列 + 512KB 输出缓冲）；
 * - 失败支持 HTTP Range 断点续传重试，不必从 0 重下。
 */
suspend fun downloadBatch(
    context: Context,
    push: PushRequest,
    saveFolder: String,
    onProgress: (TransferProgress) -> Unit
): BatchResult = withContext(Dispatchers.IO) {
    val items = push.allItems()
    val hostCandidates = resolveTransferHosts(push.senderIpv4, push.senderIp)
    val initialHost = hostCandidates.firstOrNull().orEmpty()
    val activeHostRef = java.util.concurrent.atomic.AtomicReference(initialHost)
    val clientCache = java.util.concurrent.ConcurrentHashMap<String, OkHttpClient>()
    fun clientForHost(h: String): OkHttpClient =
        clientCache.getOrPut(h) { LanNet.clientFor(context, httpClient, h) }

    AuralisTransferRuntime.beginSession(
        context,
        context.getString(R.string.lan_transfer_receiving_count, 1, items.size)
    )
    val readNs  = java.util.concurrent.atomic.AtomicLong(0L)
    val writeNs = java.util.concurrent.atomic.AtomicLong(0L)

    val totalBytes = java.util.concurrent.atomic.AtomicLong(items.sumOf { it.size.coerceAtLeast(0L) })
    val bytes      = java.util.concurrent.atomic.AtomicLong(0L)
    val done       = java.util.concurrent.atomic.AtomicInteger(0)
    val failed     = java.util.concurrent.atomic.AtomicInteger(0)
    val startNs    = System.nanoTime()
    val lastEmitNs = java.util.concurrent.atomic.AtomicLong(0L)
    val lastSpeedSampleNs = java.util.concurrent.atomic.AtomicLong(startNs)
    val lastSpeedSampleBytes = java.util.concurrent.atomic.AtomicLong(0L)
    val smoothedSpeedBps = java.util.concurrent.atomic.AtomicLong(0L)

    fun emit(force: Boolean = false) {
        val now = System.nanoTime()
        if (!force && now - lastEmitNs.get() < 120_000_000L) return
        lastEmitNs.set(now)
        val curBytes = bytes.get().coerceAtLeast(0L)
        val dtNs = now - lastSpeedSampleNs.get()
        if (dtNs >= 450_000_000L) {
            val dBytes = (curBytes - lastSpeedSampleBytes.get()).coerceAtLeast(0L)
            val inst = (dBytes * 1_000_000_000.0 / dtNs).toLong()
            val prev = smoothedSpeedBps.get()
            val ema = if (prev <= 0L) inst else ((prev * 0.45) + (inst * 0.55)).toLong()
            smoothedSpeedBps.set(ema)
            lastSpeedSampleNs.set(now)
            lastSpeedSampleBytes.set(curBytes)
        }
        val speed = smoothedSpeedBps.get().takeIf { it > 0L } ?: run {
            val elapsed = (now - startNs) / 1_000_000_000.0
            if (elapsed > 0.35) (curBytes / elapsed).toLong() else 0L
        }
        val p = TransferProgress(done.get(), items.size, failed.get(), curBytes, totalBytes.get(), speed)
        onProgress(p)
        AuralisTransferRuntime.updateProgress(
            label = context.getString(R.string.lan_transfer_receiving_count, minOf(done.get() + 1, items.size), items.size),
            fraction = if (p.determinate) p.fraction else -1f,
            speedBps = speed
        )
    }

    emit(force = true)
    val sem = kotlinx.coroutines.sync.Semaphore(DOWNLOAD_CONCURRENCY)

    try {
        coroutineScope {
            items.map { item ->
                async {
                    sem.acquire()
                    try {
                        val counted = java.util.concurrent.atomic.AtomicBoolean(item.size > 0)
                        var ok = false
                        val orderedHosts = buildList {
                            val cur = activeHostRef.get()
                            if (cur.isNotBlank()) add(cur)
                            hostCandidates.forEach { if (it !in this) add(it) }
                        }
                        var hostIdx = 0
                        for (attempt in 1..3) {
                            if (!isActive) break
                            val host = orderedHosts.getOrElse(hostIdx) { initialHost }
                            ok = downloadOne(
                                context, clientForHost(host), host, item, saveFolder, counted,
                                downloadToken = push.downloadToken,
                                onBytes = { delta -> bytes.addAndGet(delta); emit() },
                                onTotal = { add -> totalBytes.addAndGet(add) },
                                readNs = readNs, writeNs = writeNs
                            )
                            if (ok) {
                                activeHostRef.set(host)
                                break
                            }
                            Log.w("NearbyScreen", "第 $attempt 次下载失败 ($host): ${item.filename}")
                            if (orderedHosts.size > 1) hostIdx = (hostIdx + 1) % orderedHosts.size
                            delay(400)
                        }
                        if (ok) done.incrementAndGet() else failed.incrementAndGet()
                        emit(force = true)
                    } finally {
                        sem.release()
                    }
                }
            }.awaitAll()
        }
    } finally {
        AuralisTransferRuntime.endSession(context)
    }

    emit(force = true)
    val wall = (System.nanoTime() - startNs) / 1e9
    val mb = bytes.get() / 1048576.0
    val rn = readNs.get().toDouble(); val wn = writeNs.get().toDouble()
    Log.i("NearbyPerf", "共 ${"%.1f".format(mb)}MB 用时 ${"%.1f".format(wall)}s 平均 ${"%.1f".format(if (wall > 0) mb / wall else 0.0)}MB/s " +
        "等待数据 ${"%.0f".format(rn / (rn + wn + 1) * 100)}% 写存储 ${"%.0f".format(wn / (rn + wn + 1) * 100)}% 并发 $DOWNLOAD_CONCURRENCY host=${activeHostRef.get()}")
    BatchResult(done.get(), failed.get())
}

/**
 * 下载一首（含歌词）：
 * - 网络读取（256KB）与 MediaStore FUSE 写入（512KB BufferedOutputStream）解耦到双线程队列（8×256KB = 2MB），
 *   闪存写抖动不再拖慢 TCP 接收窗口；
 * - 单曲内部支持 HTTP Range 断点续传重试（若中途断连直接从已写字节续下）。
 */
private suspend fun downloadOne(
    context: Context,
    client: OkHttpClient,
    host: String,
    item: PushItem,
    saveFolder: String,
    totalCounted: java.util.concurrent.atomic.AtomicBoolean,
    downloadToken: String = "",
    onBytes: (Long) -> Unit,
    onTotal: (Long) -> Unit,
    readNs: java.util.concurrent.atomic.AtomicLong,
    writeNs: java.util.concurrent.atomic.AtomicLong
): Boolean {
    val tag = "NearbyScreen"
    val resolver = context.contentResolver
    var pendingUri: android.net.Uri? = null
    var gotBytes = 0L
    return try {
        val filename = java.io.File(item.filename).name
        if (host.isBlank() || filename.isBlank()) {
            Log.e(tag, "下载参数无效: host='$host' filename='$filename'")
            return false
        }
        fun urlFor(name: String) = NsdHelper.peerUrl(host, AuralisServer.PORT, "auralis", "download", name)

        val audioCollection = android.provider.MediaStore.Audio.Media
            .getContentUri(android.provider.MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val relPath = android.os.Environment.DIRECTORY_MUSIC + "/"

        var alreadyHave = false
        resolver.query(
            audioCollection,
            arrayOf(android.provider.MediaStore.Audio.Media._ID),
            "${android.provider.MediaStore.Audio.Media.DISPLAY_NAME}=? AND ${android.provider.MediaStore.Audio.Media.RELATIVE_PATH}=?",
            arrayOf(filename, relPath), null
        )?.use { c -> alreadyHave = c.moveToFirst() }

        if (alreadyHave) {
            Log.i(tag, "Music/ 里已有 $filename，跳过音频下载")
            if (item.size > 0) { onBytes(item.size); gotBytes += item.size }
        } else {
            val ext  = java.io.File(filename).extension.lowercase()
            val mime = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
                ?.takeIf { it.startsWith("audio/") } ?: "audio/mpeg"
            val values = android.content.ContentValues().apply {
                put(android.provider.MediaStore.Audio.Media.DISPLAY_NAME, filename)
                put(android.provider.MediaStore.Audio.Media.MIME_TYPE, mime)
                put(android.provider.MediaStore.Audio.Media.RELATIVE_PATH, relPath)
                put(android.provider.MediaStore.Audio.Media.IS_PENDING, 1)
            }
            val uri = resolver.insert(audioCollection, values)
                ?: throw java.io.IOException("MediaStore 拒绝创建 $filename")
            pendingUri = uri

            val rawOut = resolver.openOutputStream(uri) ?: throw java.io.IOException("无法写入 $uri")
            val output = java.io.BufferedOutputStream(rawOut, 512 * 1024)
            output.use { out ->
                var expectedTotal = item.size.takeIf { it > 0L } ?: -1L
                var writtenTotal = 0L
                var resumeTries = 0
                while (true) {
                    val reqBuilder = Request.Builder().url(urlFor(filename)).apply {
                        if (downloadToken.isNotBlank()) header(AuralisServer.HEADER_TOKEN, downloadToken)
                        if (writtenTotal > 0L) header("Range", "bytes=$writtenTotal-")
                    }
                    val needMore = try {
                        client.newCall(reqBuilder.build()).execute().use { resp ->
                            if (!resp.isSuccessful) throw java.io.IOException("对方返回 HTTP ${resp.code}")
                            // 若请求断点续传但旧版对端返回 200，需要抛错走外层干净重建，避免文件拼接错位
                            if (writtenTotal > 0L && resp.code != 206) {
                                throw java.io.IOException("对端不支持断点续传 (HTTP ${resp.code})")
                            }
                            val body = resp.body ?: throw java.io.IOException("对方返回空内容")
                            val contentLen = body.contentLength()
                            if (writtenTotal == 0L && contentLen > 0L) {
                                if (expectedTotal <= 0L) expectedTotal = contentLen
                                if (totalCounted.compareAndSet(false, true)) onTotal(contentLen)
                            }

                            val queue = java.util.concurrent.ArrayBlockingQueue<TransferChunk>(8)
                            val writeError = java.util.concurrent.atomic.AtomicReference<Throwable?>(null)
                            coroutineScope {
                                val writer = launch(Dispatchers.IO) {
                                    try {
                                        while (true) {
                                            val chunk = queue.take()
                                            if (chunk === CHUNK_EOF) break
                                            val w0 = System.nanoTime()
                                            out.write(chunk.data, 0, chunk.length)
                                            writeNs.addAndGet(System.nanoTime() - w0)
                                        }
                                    } catch (t: Throwable) {
                                        writeError.set(t)
                                        queue.clear()
                                    }
                                }
                                try {
                                    body.byteStream().use { input ->
                                        while (true) {
                                            writeError.get()?.let { throw it }
                                            val buf = ByteArray(256 * 1024)
                                            var filled = 0
                                            // 尽量填满一个 256KB 块（或读到 EOF），减少跨线程入队频率
                                            while (filled < buf.size) {
                                                val r0 = System.nanoTime()
                                                val n = input.read(buf, filled, buf.size - filled)
                                                readNs.addAndGet(System.nanoTime() - r0)
                                                if (n == -1) break
                                                filled += n
                                                writtenTotal += n
                                                gotBytes += n
                                                onBytes(n.toLong())
                                                if (filled >= 64 * 1024) break // 64KB+ 立即交给写盘线程，保持低延迟流水线
                                            }
                                            if (filled == 0) break
                                            queue.put(TransferChunk(buf, filled))
                                        }
                                    }
                                } finally {
                                    queue.put(CHUNK_EOF)
                                    writer.join()
                                }
                            }
                            writeError.get()?.let { throw it }
                            expectedTotal > 0L && writtenTotal < expectedTotal
                        }
                    } catch (ioe: java.io.IOException) {
                        if (writtenTotal > 0L && expectedTotal > 0L && writtenTotal < expectedTotal && resumeTries < 2) {
                            resumeTries++
                            Log.w(tag, "断点续传 ${item.filename} ($writtenTotal/$expectedTotal) 第 $resumeTries 次")
                            delay(350)
                            true
                        } else {
                            throw ioe
                        }
                    }
                    if (!needMore) break
                }
                val f0 = System.nanoTime()
                out.flush()
                writeNs.addAndGet(System.nanoTime() - f0)
            }

            resolver.update(uri, android.content.ContentValues().apply {
                put(android.provider.MediaStore.Audio.Media.IS_PENDING, 0)
            }, null, null)
            pendingUri = null
        }

        // ── 歌词（尽力而为，失败不影响歌曲本身算成功）──
        if (item.hasLrc) {
            val lrcName = "${java.io.File(filename).nameWithoutExtension}.lrc"
            try {
                val lrcReq = Request.Builder().url(urlFor(lrcName)).apply {
                    if (downloadToken.isNotBlank()) header(AuralisServer.HEADER_TOKEN, downloadToken)
                }.build()
                client.newCall(lrcReq).execute().use { lrcResp ->
                    if (lrcResp.isSuccessful) {
                        val destDir = java.io.File(saveFolder).apply { mkdirs() }
                        lrcResp.body?.byteStream()?.use { i ->
                            java.io.File(destDir, lrcName).outputStream().use { o -> i.copyTo(o) }
                        }
                    } else Log.w(tag, "歌词下载 HTTP ${lrcResp.code}")
                }
            } catch (e: Exception) {
                Log.w(tag, "歌词保存失败（通常是没有文件写权限）: ${e.javaClass.simpleName}: ${e.message}")
            }
        }
        true
    } catch (e: Exception) {
        Log.e(tag, "下载失败 ${item.filename}: ${e.javaClass.simpleName}: ${e.message}")
        pendingUri?.let { try { resolver.delete(it, null, null) } catch (_: Exception) {} }
        if (gotBytes > 0) onBytes(-gotBytes)
        false
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NearbyShareQuickSheet(
    songs: List<Song>,
    onDismiss: () -> Unit,
    onSentSuccess: (() -> Unit)? = null
) {
    val sheetGlass = rememberGlassSurfaceStyle(strong = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        containerColor = sheetGlass.fill,
        scrimColor = Color.Black.copy(alpha = 0.22f),
        tonalElevation = 0.dp
    ) {
        ApplyDialogBlur()
        HorizontalDivider(color = sheetGlass.border, thickness = 0.75.dp)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
                .navigationBarsPadding()
        ) {
            NearbyShareQuickContent(
                songs = songs,
                onDismiss = onDismiss,
                onSentSuccess = onSentSuccess
            )
        }
    }
}

@Composable
fun NearbyShareQuickContent(
    song: Song?,
    onDismiss: () -> Unit,
    showHeader: Boolean = true,
    onOpenNearbyManager: (() -> Unit)? = null
) {
    NearbyShareQuickContent(
        songs = listOfNotNull(song),
        onDismiss = onDismiss,
        showHeader = showHeader,
        onOpenNearbyManager = onOpenNearbyManager
    )
}

@Composable
fun NearbyShareQuickContent(
    songs: List<Song>,
    onDismiss: () -> Unit,
    showHeader: Boolean = true,
    onOpenNearbyManager: (() -> Unit)? = null,
    onSentSuccess: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val gson = remember { Gson() }
    val discoveredDevices by NsdHelper.discovered.collectAsState()
    val boundDevices by BoundDeviceStore.observe(context).collectAsState()
    var sendingTo by remember { mutableStateOf<String?>(null) }
    var resultMsg by remember { mutableStateOf<String?>(null) }
    var resultOk by remember { mutableStateOf(false) }

    val localSongs = remember(songs) {
        songs.filter {
            !it.data.startsWith("http://", ignoreCase = true) &&
                !it.data.startsWith("https://", ignoreCase = true)
        }
    }
    val totalBatchBytes = remember(localSongs) {
        localSongs.sumOf { runCatching { java.io.File(it.data).length() }.getOrDefault(0L) }
    }
    val subtitleText = when {
        localSongs.size > 1 -> stringResource(
            R.string.nearby_share_batch_subtitle,
            localSongs.size,
            formatTransferBytes(totalBatchBytes)
        )
        localSongs.size == 1 -> "${localSongs.first().title} · ${localSongs.first().artist}"
        else -> ""
    }

    // 合并在线设备（绑定的在前）
    val onlineDevices = remember(discoveredDevices, boundDevices) {
        val reachableDevices = discoveredDevices.filter { it.reachable }
        val bound = boundDevices
            .mapNotNull { b -> reachableDevices.firstOrNull { it.deviceId == b.deviceId } }
        val others = reachableDevices.filter { d -> bound.none { it.deviceId == d.deviceId } }
        bound + others
    }

    val deviceCardGlass = rememberGlassSurfaceStyle(strong = false)
    val contentModifier = if (showHeader) {
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
    } else {
        Modifier.fillMaxWidth()
    }
    Column(modifier = contentModifier) {
        if (showHeader) {
            AuralisSheetHeader(
                title = stringResource(R.string.share_to_nearby_device),
                subtitle = subtitleText,
                onClose = onDismiss
            )
            Spacer(Modifier.height(14.dp))
        }

        if (localSongs.isEmpty()) {
            AuralisModalGroup {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = stringResource(R.string.connect_send_local_only_title),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White.copy(alpha = 0.92f)
                    )
                    Text(
                        text = stringResource(R.string.connect_send_local_only_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.64f)
                    )
                }
            }
            return@Column
        }

        if (onlineDevices.isEmpty()) {
            AuralisModalGroup {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        stringResource(R.string.no_nearby_devices_detail),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.bodySmall
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        AuralisActionButton(
                            text = stringResource(R.string.dlna_scan_action),
                            style = AuralisButtonStyle.TONAL,
                            height = 34.dp,
                            pill = true,
                            onClick = {
                                NsdHelper.startDiscovery(context)
                                scope.launch(Dispatchers.IO) { NsdHelper.scanSubnet(context) }
                            }
                        )
                        if (onOpenNearbyManager != null) {
                            AuralisActionButton(
                                text = stringResource(R.string.connect_manage_nearby_devices),
                                style = AuralisButtonStyle.PRIMARY,
                                height = 34.dp,
                                pill = true,
                                onClick = {
                                    onDismiss()
                                    onOpenNearbyManager()
                                }
                            )
                        }
                    }
                }
            }
        } else {
            if (!showHeader && subtitleText.isNotBlank()) {
                Text(
                    text = subtitleText,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.64f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
            }
            onlineDevices.forEach { device ->
                val isBound = boundDevices.any { it.deviceId == device.deviceId }
                val isSending = sendingTo == device.deviceId

                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    shape = RoundedCornerShape(16.dp),
                    color = deviceCardGlass.fill,
                    border = BorderStroke(0.75.dp, deviceCardGlass.border)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Filled.PhoneAndroid, null,
                            modifier = Modifier.size(24.dp),
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(device.deviceName, fontWeight = FontWeight.Medium)
                                if (isBound) {
                                    Spacer(Modifier.width(6.dp))
                                    Surface(
                                        shape = RoundedCornerShape(4.dp),
                                        color = MaterialTheme.colorScheme.primaryContainer
                                    ) {
                                        Text(
                                            stringResource(R.string.bound_label),
                                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer
                                        )
                                    }
                                }
                            }
                            Text(
                                device.host,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (isSending) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(24.dp),
                                strokeWidth = 2.dp
                            )
                        } else {
                            FilledTonalButton(
                                onClick = {
                                    sendingTo = device.deviceId
                                    resultMsg = null
                                    resultOk = false
                                    AuralisTransferRuntime.scope.launch {
                                        val ok = pushSongs(context, device, localSongs, gson)
                                        withContext(Dispatchers.Main) {
                                            sendingTo = null
                                            resultOk = ok
                                            resultMsg = if (ok) {
                                                if (localSongs.size > 1) context.getString(R.string.nearby_sent_waiting_confirm)
                                                else context.getString(R.string.pushed_to_device, device.deviceName)
                                            } else context.getString(R.string.push_failed)
                                            if (ok) {
                                                onSentSuccess?.invoke()
                                                delay(1200)
                                                onDismiss()
                                            }
                                        }
                                    }
                                },
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Icon(Icons.Filled.Send, null, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    if (localSongs.size > 1) stringResource(R.string.send_count_label, localSongs.size)
                                    else stringResource(R.string.action_send)
                                )
                            }
                        }
                    }
                }
            }
        }

        resultMsg?.let {
            Spacer(Modifier.height(8.dp))
            Text(it, color = if (resultOk) Color(0xFF4ADE80) else MaterialTheme.colorScheme.error)
        }
        Spacer(Modifier.height(8.dp))
    }
}
