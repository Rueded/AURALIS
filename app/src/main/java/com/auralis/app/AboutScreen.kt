package com.auralis.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.auralis.app.BuildConfig
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Locale
@androidx.media3.common.util.UnstableApi
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AboutScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val haptics = rememberAuralisHaptics()
    var editingName by remember { mutableStateOf(false) }
    var nameField by remember { mutableStateOf(AuralisDeviceId.getName(context)) }
    val deviceId = remember { AuralisDeviceId.getId(context) }

    var logoTapCount by remember { mutableIntStateOf(0) }
    var logoPulse by remember { mutableStateOf(false) }
    var showAcousticArchive by remember { mutableStateOf(false) }

    LaunchedEffect(logoTapCount) {
        if (logoTapCount > 0 && !showAcousticArchive) {
            delay(2500)
            logoTapCount = 0
        }
    }

    val logoScale by animateFloatAsState(
        targetValue = if (logoPulse) 1.09f else 1f,
        animationSpec = spring(dampingRatio = 0.42f, stiffness = 420f),
        label = "logoPulse",
        finishedListener = { logoPulse = false }
    )

    val versionName = BuildConfig.VERSION_NAME
    val versionCode = BuildConfig.VERSION_CODE.toLong()
    val displayVersion = remember(versionName) { versionName.ifBlank { "16.0" } }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            SettingsHeroTopBar(
                onBack = onBack,
                title = stringResource(R.string.about_title)
            )
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentAlignment = Alignment.TopCenter
        ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 720.dp)
                .fillMaxHeight(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // ── Hero 品牌头图 + Logo ──────────────────────────────
            item {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp, bottom = 6.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        // 柔和环境光晕，连击时逐渐亮起，第 5 次解锁个人声学档案致敬卡
                        val glowAlpha = (0.24f + logoTapCount * 0.08f).coerceAtMost(0.56f)
                        Box(
                            modifier = Modifier
                                .size(144.dp)
                                .background(
                                    Brush.radialGradient(
                                        listOf(
                                            MaterialTheme.colorScheme.primary.copy(alpha = glowAlpha),
                                            Color.Transparent
                                        )
                                    ),
                                    shape = CircleShape
                                )
                        )
                        Surface(
                            modifier = Modifier
                                .size(100.dp)
                                .scale(logoScale)
                                .clip(RoundedCornerShape(26.dp))
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) {
                                    haptics.tap()
                                    logoPulse = true
                                    val next = logoTapCount + 1
                                    if (next >= 5) {
                                        logoTapCount = 0
                                        haptics.confirm()
                                        showAcousticArchive = true
                                    } else {
                                        logoTapCount = next
                                    }
                                },
                            shape = RoundedCornerShape(26.dp),
                            color = Color(0xFF070B14),
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.16f)),
                            shadowElevation = 0.dp
                        ) {
                            Image(
                                painter = painterResource(R.drawable.auralis_logo),
                                contentDescription = "AURALIS Logo",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }

                    Spacer(Modifier.height(14.dp))

                    Text(
                        "AURALIS",
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 3.sp
                    )
                    Spacer(Modifier.height(6.dp))
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                        border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.28f))
                    ) {
                        Text(
                            stringResource(R.string.about_version_badge, versionName, versionCode),
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Medium
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        stringResource(R.string.about_tagline),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(12.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(
                            R.string.about_chip_audio,
                            R.string.about_chip_output,
                            R.string.about_chip_sync
                        ).forEach { chipRes ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = Color.White.copy(alpha = 0.06f),
                                border = BorderStroke(0.7.dp, Color.White.copy(alpha = 0.11f))
                            ) {
                                Text(
                                    stringResource(chipRes),
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.84f)
                                )
                            }
                        }
                    }
                }
            }

            // ── 核心特性（版本号自动同步 Gradle versionName）────────────
            item {
                val features = listOf(
                    Triple(Icons.Outlined.HighQuality, R.string.feature_hires_bitperfect, R.string.feature_hires_bitperfect_desc),
                    Triple(Icons.Outlined.Equalizer, R.string.feature_equalizer, R.string.feature_equalizer_desc),
                    Triple(Icons.Outlined.Lyrics, R.string.feature_multi_source_lyrics, R.string.feature_multi_source_lyrics_desc),
                    Triple(Icons.Outlined.Palette, R.string.feature_dynamic_theme, R.string.feature_dynamic_theme_desc),
                    Triple(Icons.Outlined.History, R.string.feature_listening_stats, R.string.feature_listening_stats_desc),
                    Triple(Icons.Outlined.CloudSync, R.string.feature_wireless_transfer, R.string.feature_wireless_transfer_desc),
                    Triple(Icons.Outlined.DirectionsCar, R.string.feature_android_auto, R.string.feature_android_auto_desc)
                )
                AboutGlassCard(
                    title = stringResource(R.string.features_title, displayVersion),
                    icon = Icons.Outlined.AutoAwesome
                ) {
                    features.forEachIndexed { idx, (icon, titleRes, descRes) ->
                        AboutFeatureRow(
                            icon = icon,
                            title = stringResource(titleRes),
                            description = stringResource(descRes)
                        )
                        if (idx < features.lastIndex) {
                            HorizontalDivider(
                                modifier = Modifier.padding(vertical = 10.dp),
                                color = Color.White.copy(alpha = 0.06f)
                            )
                        }
                    }
                }
            }

            // ── 制作人员 ─────────────────────────────────────────
            item {
                AboutGlassCard(
                    title = stringResource(R.string.credits_title),
                    icon = Icons.Outlined.Groups
                ) {
                    CreditRow(
                        label = stringResource(R.string.credit_design_integration_label),
                        value = "白开水 (Bai Kai Shui)"
                    )
                    Spacer(Modifier.height(10.dp))
                    CreditRow(
                        label = stringResource(R.string.credit_ai_assist_label),
                        value = "Claude (Anthropic) · Google Gemini"
                    )
                }
            }

            // ── 开源仓库与 Star ──────────────────────────────────
            item {
                val uriHandler = LocalUriHandler.current
                val repoUrl = "https://github.com/Rueded/AURALIS"
                AboutGlassCard(
                    title = stringResource(R.string.about_github_title),
                    icon = Icons.Outlined.Code
                ) {
                    Text(
                        stringResource(R.string.about_github_desc),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        lineHeight = 21.sp
                    )
                    Spacer(Modifier.height(12.dp))
                    AuralisActionButton(
                        text = stringResource(R.string.about_github_star_cta),
                        style = AuralisButtonStyle.TONAL,
                        leadingIcon = { Icon(Icons.Outlined.StarOutline, contentDescription = null, modifier = Modifier.size(18.dp)) },
                        modifier = Modifier.fillMaxWidth().height(42.dp),
                        onClick = { runCatching { uriHandler.openUri(repoUrl) } }
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        repoUrl,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f),
                        fontFamily = FontFamily.Monospace,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            // ── Ko-fi 赞助支持 ───────────────────────────────────
            item {
                val uriHandler = LocalUriHandler.current
                val kofiUrl = "https://ko-fi.com/renshyan"
                AboutGlassCard(
                    title = stringResource(R.string.about_kofi_title),
                    icon = Icons.Outlined.FavoriteBorder
                ) {
                    Text(
                        stringResource(R.string.about_kofi_desc),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        lineHeight = 21.sp
                    )
                    Spacer(Modifier.height(12.dp))
                    AuralisActionButton(
                        text = stringResource(R.string.about_kofi_cta),
                        style = AuralisButtonStyle.TONAL,
                        leadingIcon = {
                            Icon(
                                Icons.Outlined.FavoriteBorder,
                                contentDescription = null,
                                tint = AuralisFavoriteRed,
                                modifier = Modifier.size(18.dp)
                            )
                        },
                        modifier = Modifier.fillMaxWidth().height(42.dp),
                        onClick = { runCatching { uriHandler.openUri(kofiUrl) } }
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        kofiUrl,
                        style = MaterialTheme.typography.labelSmall,
                        color = AuralisFavoriteRed.copy(alpha = 0.85f),
                        fontFamily = FontFamily.Monospace,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            // ── 隐私与权限透明清单 ─────────────────────────────────
            item {
                var showPermissionsDetail by remember { mutableStateOf(false) }
                val audioGranted = ContextCompat.checkSelfPermission(
                    context,
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) Manifest.permission.READ_MEDIA_AUDIO
                    else Manifest.permission.READ_EXTERNAL_STORAGE
                ) == PackageManager.PERMISSION_GRANTED
                val allFilesGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    Environment.isExternalStorageManager()
                } else true
                val notifGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
                } else true
                val overlayGranted = Settings.canDrawOverlays(context)
                val nearbyGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    ContextCompat.checkSelfPermission(context, Manifest.permission.NEARBY_WIFI_DEVICES) == PackageManager.PERMISSION_GRANTED
                } else {
                    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                }

                val permissionItems = remember(audioGranted, allFilesGranted, notifGranted, overlayGranted, nearbyGranted) {
                    listOf(
                        Triple(
                            R.string.perm_audio_title,
                            R.string.perm_audio_desc,
                            if (audioGranted) R.string.perm_status_granted else R.string.perm_status_optional_ungranted
                        ),
                        Triple(
                            R.string.perm_all_files_title,
                            R.string.perm_all_files_desc,
                            if (allFilesGranted) R.string.perm_status_granted else R.string.perm_status_optional_ungranted
                        ),
                        Triple(
                            R.string.perm_notif_title,
                            R.string.perm_notif_desc,
                            if (notifGranted) R.string.perm_status_granted else R.string.perm_status_optional_ungranted
                        ),
                        Triple(
                            R.string.perm_network_title,
                            R.string.perm_network_desc,
                            R.string.perm_status_normal
                        ),
                        Triple(
                            R.string.perm_nearby_title,
                            R.string.perm_nearby_desc,
                            if (nearbyGranted) R.string.perm_status_granted else R.string.perm_status_optional_ungranted
                        ),
                        Triple(
                            R.string.perm_overlay_title,
                            R.string.perm_overlay_desc,
                            if (overlayGranted) R.string.perm_status_granted else R.string.perm_status_optional_ungranted
                        ),
                        Triple(
                            R.string.perm_install_title,
                            R.string.perm_install_desc,
                            R.string.perm_status_normal
                        ),
                        Triple(
                            R.string.perm_nfc_title,
                            R.string.perm_nfc_desc,
                            R.string.perm_status_normal
                        )
                    )
                }

                AboutGlassCard(
                    title = stringResource(R.string.privacy_title),
                    icon = Icons.Outlined.Shield
                ) {
                    Text(
                        stringResource(R.string.privacy_body),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        lineHeight = 22.sp
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        stringResource(R.string.about_permissions_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        lineHeight = 19.sp
                    )
                    Spacer(Modifier.height(10.dp))
                    AuralisActionButton(
                        text = if (showPermissionsDetail) stringResource(R.string.about_permissions_collapse)
                        else stringResource(R.string.about_permissions_expand, permissionItems.size),
                        style = AuralisButtonStyle.TONAL,
                        leadingIcon = {
                            Icon(
                                if (showPermissionsDetail) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { showPermissionsDetail = !showPermissionsDetail }
                    )
                    AnimatedVisibility(
                        visible = showPermissionsDetail,
                        enter = fadeIn() + expandVertically(),
                        exit = fadeOut() + shrinkVertically()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            permissionItems.forEach { (titleRes, descRes, statusRes) ->
                                val isGrantedStatus = statusRes == R.string.perm_status_granted
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = Color.White.copy(alpha = 0.04f),
                                    border = BorderStroke(0.6.dp, Color.White.copy(alpha = 0.08f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(modifier = Modifier.padding(12.dp)) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                stringResource(titleRes),
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier.weight(1f)
                                            )
                                            Spacer(Modifier.width(8.dp))
                                            Surface(
                                                shape = CircleShape,
                                                color = if (isGrantedStatus) Color(0xFF4ADE80).copy(alpha = 0.16f)
                                                else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                                            ) {
                                                Text(
                                                    stringResource(statusRes),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontSize = 10.sp,
                                                    color = if (isGrantedStatus) Color(0xFF4ADE80)
                                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                                )
                                            }
                                        }
                                        Spacer(Modifier.height(4.dp))
                                        Text(
                                            stringResource(descRes),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            lineHeight = 18.sp
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // ── 设备信息（用于附近传输）────────────────────────────
            item {
                AboutGlassCard(
                    title = stringResource(R.string.nearby_transfer_device_info_title),
                    icon = Icons.Outlined.Devices
                ) {
                    if (editingName) {
                        AuralisTextField(
                            value = nameField,
                            onValueChange = { nameField = it },
                            placeholder = stringResource(R.string.device_nickname_label),
                            modifier = Modifier.fillMaxWidth(),
                            trailingIcon = {
                                TextButton(onClick = {
                                    AuralisDeviceId.setName(
                                        context,
                                        nameField.trim().ifEmpty { Build.MODEL }
                                    )
                                    editingName = false
                                }) { Text(stringResource(R.string.action_save)) }
                            }
                        )
                    } else {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { editingName = true }
                                .padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(
                                    stringResource(R.string.device_nickname_label),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    AuralisDeviceId.getName(context),
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                            Text(
                                stringResource(R.string.action_edit),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }

                    Spacer(Modifier.height(8.dp))
                    HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
                    Spacer(Modifier.height(8.dp))

                    Text(
                        stringResource(R.string.device_id_label),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        deviceId.take(20) + "…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }

            // ── 版权 ─────────────────────────────────────────────
            item {
                Text(
                    stringResource(R.string.copyright_line),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                    textAlign = TextAlign.Center,
                    lineHeight = 18.sp
                )
                Spacer(Modifier.height(32.dp))
            }
        }
        }
    }

    if (showAcousticArchive) {
        AcousticArchiveDialog(onDismiss = { showAcousticArchive = false })
    }
}

private data class AcousticArchiveData(
    val totalListenedMs: Long,
    val totalPlays: Int,
    val totalSongs: Int,
    val hiResSongs: Int,
    val signatureSong: Song?,
    val signatureCover: Bitmap?,
    val chainSummary: String?
)
@androidx.media3.common.util.UnstableApi
@Composable
private fun AcousticArchiveDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    var archive by remember { mutableStateOf<AcousticArchiveData?>(null) }

    LaunchedEffect(Unit) {
        archive = withContext(Dispatchers.IO) {
            val dao = AppDatabase.getDatabase(context).songDao()
            val totalMs = dao.getTotalListenedMs() ?: 0L
            val totalPlays = dao.getTotalPlayCount()
            val totalSongs = dao.getTotalSongsCount()
            val hiResSongs = dao.getHiResSongsCount()
            val topSong = dao.getAllTimeFavoriteSong()
            val topCover = topSong?.let { CoverArtCache.loadAnyLocal(context, it.data) }
            val diag = PlaybackService.instance?.inspectOutputDiagnostics()
            val chain = diag?.let { d ->
                val sr = if (d.sinkSampleRate > 0) String.format(Locale.US, "%.1fkHz", d.sinkSampleRate / 1000.0) else ""
                val mode = when {
                    d.offloadHardwareActive -> "DSP Offload"
                    d.hasUsbDac && d.usbBitPerfectProfilesSummary.isNotBlank() -> "USB Bit-Perfect"
                    sr.isNotBlank() -> "$sr · ${d.sinkEncodingLabel}"
                    else -> d.supportedBitsSummary
                }
                "${d.outputDeviceName} ($mode)"
            }
            AcousticArchiveData(
                totalListenedMs = totalMs,
                totalPlays = totalPlays,
                totalSongs = totalSongs,
                hiResSongs = hiResSongs,
                signatureSong = topSong,
                signatureCover = topCover,
                chainSummary = chain
            )
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        ApplyDialogBlur()
        val glass = rememberGlassSurfaceStyle(strong = true)
        val accent = MaterialTheme.colorScheme.primary.ensureReadableOnDark()

        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .widthIn(max = 460.dp),
            shape = RoundedCornerShape(26.dp),
            color = glass.fill,
            border = BorderStroke(0.5.dp, Color.White.copy(alpha = 0.12f)),
            tonalElevation = 0.dp,
            shadowElevation = 0.dp
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .background(
                        Brush.verticalGradient(
                            listOf(accent.copy(alpha = 0.14f), Color.Transparent),
                            endY = 340f
                        )
                    )
                    .padding(22.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        modifier = Modifier.size(44.dp),
                        shape = RoundedCornerShape(14.dp),
                        color = Color(0xFF070B14),
                        border = BorderStroke(0.9.dp, Color.White.copy(alpha = 0.18f))
                    ) {
                        Image(
                            painter = painterResource(R.drawable.auralis_logo),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            stringResource(R.string.acoustic_archive_badge),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = accent,
                            letterSpacing = 0.8.sp
                        )
                        Text(
                            stringResource(R.string.acoustic_archive_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Spacer(Modifier.height(16.dp))

                val data = archive
                if (data == null) {
                    Box(
                        modifier = Modifier.fillMaxWidth().height(160.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.dp)
                    }
                } else {
                    val hoursText = if (data.totalListenedMs >= 3_600_000L) {
                        stringResource(R.string.acoustic_hours_fmt, data.totalListenedMs / 3_600_000f)
                    } else {
                        stringResource(R.string.acoustic_mins_fmt, (data.totalListenedMs / 60_000L).toInt())
                    }
                    val hiResPct = if (data.totalSongs > 0) (data.hiResSongs * 100 / data.totalSongs) else 0
                    val hiResValue = if (data.totalSongs > 0) "$hiResPct% (${data.hiResSongs}/${data.totalSongs})" else "0%"

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        ArchiveMetricTile(
                            label = stringResource(R.string.acoustic_metric_hours),
                            value = hoursText,
                            accent = accent,
                            modifier = Modifier.weight(1f)
                        )
                        ArchiveMetricTile(
                            label = stringResource(R.string.acoustic_metric_plays),
                            value = stringResource(R.string.acoustic_plays_fmt, data.totalPlays),
                            accent = accent,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        ArchiveMetricTile(
                            label = stringResource(R.string.acoustic_metric_hires),
                            value = hiResValue,
                            accent = accent,
                            modifier = Modifier.weight(1f)
                        )
                        ArchiveMetricTile(
                            label = stringResource(R.string.acoustic_metric_chain),
                            value = data.chainSummary ?: stringResource(R.string.acoustic_chain_standby),
                            accent = accent,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    Spacer(Modifier.height(12.dp))

                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        color = Color.White.copy(alpha = 0.05f),
                        border = BorderStroke(0.7.dp, Color.White.copy(alpha = 0.10f))
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Text(
                                stringResource(R.string.acoustic_signature_track),
                                style = MaterialTheme.typography.labelSmall,
                                color = accent,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(Modifier.height(8.dp))
                            val sig = data.signatureSong
                            if (sig != null) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Surface(
                                        modifier = Modifier.size(50.dp),
                                        shape = RoundedCornerShape(12.dp),
                                        color = Color.White.copy(alpha = 0.07f)
                                    ) {
                                        val bmp = remember(data.signatureCover) { data.signatureCover?.asImageBitmap() }
                                        if (bmp != null) {
                                            Image(
                                                bitmap = bmp,
                                                contentDescription = null,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize()
                                            )
                                        } else {
                                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                                Icon(Icons.Filled.MusicNote, null, tint = accent)
                                            }
                                        }
                                    }
                                    Spacer(Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            sig.title,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            sig.artist,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            stringResource(R.string.acoustic_signature_plays, sig.playCount),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = accent.copy(alpha = 0.9f)
                                        )
                                    }
                                }
                            } else {
                                Text(
                                    stringResource(R.string.acoustic_no_signature),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(12.dp))
                    Text(
                        stringResource(R.string.acoustic_tribute_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        lineHeight = 18.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                Spacer(Modifier.height(14.dp))
                AuralisActionButton(
                    text = stringResource(R.string.acoustic_archive_close),
                    style = AuralisButtonStyle.PRIMARY,
                    modifier = Modifier.fillMaxWidth().height(42.dp),
                    onClick = onDismiss
                )
            }
        }
    }
}

@Composable
private fun ArchiveMetricTile(
    label: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = Color.White.copy(alpha = 0.05f),
        border = BorderStroke(0.7.dp, Color.White.copy(alpha = 0.09f))
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(4.dp))
            Text(
                value,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Bold,
                color = accent,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun AboutGlassCard(
    title: String,
    icon: ImageVector,
    content: @Composable ColumnScope.() -> Unit
) {
    AuralisGroupCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp)
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    icon,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Spacer(Modifier.height(14.dp))
            content()
        }
    }
}

@Composable
private fun AboutFeatureRow(
    icon: ImageVector,
    title: String,
    description: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top
    ) {
        Surface(
            modifier = Modifier
                .padding(top = 2.dp)
                .size(34.dp),
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    icon,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.primary
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(Modifier.height(2.dp))
            Text(
                description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                lineHeight = 18.sp
            )
        }
    }
}

@Composable
private fun CreditRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f)
        )
    }
}
