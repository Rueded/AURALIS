package com.auralis.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.auralis.app.NearbyConnectionsTransport.Phase
import com.auralis.app.NearbyConnectionsTransport.Role

/**
 * "不依赖路由器传输"的入口卡片：发送 / 接收 两个按钮。
 * 点击后先检查环境（Google Play 服务、权限、蓝牙），通过了才真正开始。
 */
@Composable
fun NearbyConnectionsEntryCard(
    onSend: () -> Unit,
    onReceive: () -> Unit
) {
    AuralisGroupCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp)
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.WifiTethering, null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(12.dp))
                Text(
                    stringResource(R.string.nc_entry_title),
                    fontWeight = FontWeight.Medium,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(R.string.nc_entry_desc),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AuralisActionButton(
                    text = stringResource(R.string.nc_btn_send),
                    style = AuralisButtonStyle.PRIMARY,
                    leadingIcon = { Icon(Icons.Filled.Send, null, modifier = Modifier.size(16.dp)) },
                    onClick = onSend
                )
                AuralisActionButton(
                    text = stringResource(R.string.nc_btn_receive),
                    style = AuralisButtonStyle.TONAL,
                    leadingIcon = { Icon(Icons.Filled.Download, null, modifier = Modifier.size(16.dp)) },
                    onClick = onReceive
                )
            }
        }
    }
}

/** 传输过程的底部面板：搜索 / 等待 / 验证码确认 / 进度 / 结果，全部在这里。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NearbyConnectionsSheet(onDismiss: () -> Unit) {
    val state by NearbyConnectionsTransport.state.collectAsState()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    // 传输期间保持屏幕常亮：息屏后 Wi-Fi Direct / 热点这类连接更容易被系统掐断
    val view = androidx.compose.ui.platform.LocalView.current
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }

    // 传输进行中时关闭面板 = 退到后台继续高速传输（不再误杀连接）；搜索/等待/完成态才取消重置
    val dismissOrMinimize = {
        if (state.phase == Phase.CONNECTED) {
            onDismiss()
        } else {
            NearbyConnectionsTransport.cancel()
            onDismiss()
        }
    }
    val cancelAndClose = {
        NearbyConnectionsTransport.cancel()
        onDismiss()
    }

    val sheetGlass = rememberGlassSurfaceStyle(strong = true)
    ModalBottomSheet(
        onDismissRequest = dismissOrMinimize,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        containerColor = sheetGlass.fill,
        scrimColor = Color.Black.copy(alpha = 0.22f),
        tonalElevation = 0.dp
    ) {
        ApplyDialogBlur()
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                stringResource(R.string.nc_sheet_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(16.dp))

            when (state.phase) {
                Phase.ADVERTISING -> {
                    CircularProgressIndicator(modifier = Modifier.size(32.dp), strokeWidth = 3.dp)
                    Spacer(Modifier.height(16.dp))
                    Text(
                        stringResource(R.string.nc_waiting_receive, state.localName),
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }

                Phase.DISCOVERING -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(12.dp))
                        Text(
                            stringResource(R.string.nc_searching),
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    if (state.endpoints.isNotEmpty()) {
                        LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 280.dp)) {
                            items(state.endpoints, key = { it.id }) { ep ->
                                ListItem(
                                    headlineContent = { Text(ep.name, fontWeight = FontWeight.Medium) },
                                    supportingContent = { Text(stringResource(R.string.nc_tap_to_connect)) },
                                    leadingContent = { Icon(Icons.Filled.PhoneAndroid, null) },
                                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable { NearbyConnectionsTransport.connectTo(ep.id) }
                                )
                            }
                        }
                    }
                }

                Phase.CONNECTING -> {
                    CircularProgressIndicator(modifier = Modifier.size(32.dp), strokeWidth = 3.dp)
                    Spacer(Modifier.height(16.dp))
                    Text(
                        stringResource(R.string.nc_connecting, state.peerName ?: ""),
                        textAlign = TextAlign.Center
                    )
                }

                Phase.CONNECTED -> {
                    val p = state.progress
                    Text(
                        if (p.totalFiles > 1)
                            stringResource(R.string.nc_transferring, minOf(p.doneFiles + p.failedFiles + 1, p.totalFiles), p.totalFiles)
                        else (state.currentTitle ?: stringResource(R.string.nc_sheet_title)),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(16.dp))
                    if (p.determinate) {
                        LinearProgressIndicator(
                            progress = { p.fraction },
                            modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp))
                        )
                    } else {
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp))
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        buildString {
                            if (p.determinate) append("${(p.fraction * 100).toInt()}%")
                            if (p.totalBytes > 0) {
                                if (isNotEmpty()) append(" · ")
                                append("${formatTransferBytes(p.bytes)} / ${formatTransferBytes(p.totalBytes)}")
                            }
                            if (p.speedBps > 0) append(" · ${formatTransferBytes(p.speedBps)}/s")
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                Phase.DONE -> {
                    Icon(Icons.Filled.CheckCircle, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(40.dp))
                    Spacer(Modifier.height(12.dp))
                    Text(
                        stringResource(R.string.nc_done, state.okCount, state.failedCount),
                        textAlign = TextAlign.Center
                    )
                }

                Phase.ERROR -> {
                    Icon(Icons.Filled.ErrorOutline, null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(40.dp))
                    Spacer(Modifier.height(12.dp))
                    Text(
                        state.error ?: "",
                        color = MaterialTheme.colorScheme.error,
                        textAlign = TextAlign.Center
                    )
                }

                Phase.IDLE -> {}
            }

            Spacer(Modifier.height(20.dp))
            val finishedPhase = state.phase == Phase.DONE || state.phase == Phase.ERROR
            if (finishedPhase) {
                AuralisActionButton(
                    text = stringResource(R.string.nc_close),
                    style = AuralisButtonStyle.PRIMARY,
                    onClick = cancelAndClose
                )
            } else if (state.phase == Phase.CONNECTED) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    AuralisActionButton(
                        text = stringResource(R.string.nc_cancel_transfer),
                        style = AuralisButtonStyle.GHOST,
                        modifier = Modifier.weight(1f),
                        onClick = cancelAndClose
                    )
                    AuralisActionButton(
                        text = stringResource(R.string.nc_continue_in_background),
                        style = AuralisButtonStyle.PRIMARY,
                        modifier = Modifier.weight(1.3f),
                        onClick = dismissOrMinimize
                    )
                }
            } else {
                AuralisActionButton(
                    text = stringResource(android.R.string.cancel),
                    style = AuralisButtonStyle.GHOST,
                    onClick = cancelAndClose
                )
            }
        }
    }

    // 验证码确认：官方文档要求必须验证，否则连接不安全。
    state.auth?.let { auth ->
        AlertDialog(
            onDismissRequest = { NearbyConnectionsTransport.rejectAuth() },
            modifier = Modifier.auralisGlassDialogBorder(),
            shape = RoundedCornerShape(24.dp),
            containerColor = rememberGlassSurfaceStyle(strong = true).fill,
            tonalElevation = 0.dp,
            icon = { Icon(Icons.Filled.Security, null, tint = MaterialTheme.colorScheme.primary) },
            title = { Text(stringResource(R.string.nc_auth_title)) },
            text = {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.nc_auth_text, auth.peerName), textAlign = TextAlign.Center)
                    Spacer(Modifier.height(12.dp))
                    Text(
                        auth.digits,
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            },
            confirmButton = {
                ApplyDialogBlur()
                AuralisActionButton(
                    text = stringResource(R.string.nc_accept),
                    style = AuralisButtonStyle.PRIMARY,
                    onClick = { NearbyConnectionsTransport.acceptAuth() }
                )
            },
            dismissButton = {
                AuralisActionButton(
                    text = stringResource(R.string.nc_reject),
                    style = AuralisButtonStyle.GHOST,
                    onClick = { NearbyConnectionsTransport.rejectAuth() }
                )
            }
        )
    }
}

/**
 * 环境检查：Google Play 服务 / 蓝牙 / 定位开关 / 运行时权限。
 * 返回 null 表示全部就绪；否则返回要给用户看的提示（缺权限的情况由调用方去弹系统授权框）。
 */
fun nearbyConnectionsPrecheck(context: android.content.Context): String? {
    if (!NearbyConnectionsPermissions.playServicesAvailable(context)) return context.getString(R.string.nc_err_no_gms)
    if (!NearbyConnectionsPermissions.bluetoothEnabled(context)) return context.getString(R.string.nc_err_bluetooth)
    if (!NearbyConnectionsPermissions.locationServiceOk(context)) return context.getString(R.string.nc_err_location)
    return null
}
