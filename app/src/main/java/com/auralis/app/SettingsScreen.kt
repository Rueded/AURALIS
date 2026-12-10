package com.auralis.app

import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

// ── 设置项数据模型 & 页面枚举 ───────────────────────────────────────────────────
private enum class SettingsPage {
    HUB, AUDIO, APPEARANCE, TABS, LYRICS, LIBRARY, CONNECTIVITY
}

private data class SettingToggleItem(
    val icon: ImageVector,
    val iconTint: Color,
    val title: String,
    val subtitle: String,
    val checked: Boolean,
    val enabled: Boolean = true,
    val onToggle: (Boolean) -> Unit
)

@androidx.media3.common.util.UnstableApi
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    enableReplayGain: Boolean, onReplayGainChange: (Boolean) -> Unit,
    enableBitPerfect: Boolean, onBitPerfectChange: (Boolean) -> Unit,
    enableOffload: Boolean, onOffloadChange: (Boolean) -> Unit,
    isPcMode: Boolean, onPcModeChange: (Boolean) -> Unit,
    pcServerIp: String, onPcServerIpChange: (String) -> Unit,
    savedFolderUriStr: String?, onPickFolder: () -> Unit,
    allowedFolders: Set<String>, onFolderAdded: (String) -> Unit, onFolderRemoved: (String) -> Unit,
    onRescanLibrary: () -> Unit, onBatchImportLrc: () -> Unit, onImportAudioFile: () -> Unit,
    onShowSleepTimer: () -> Unit, onFindDuplicates: () -> Unit,
    onNearbyDevices: () -> Unit, onNetworkSources: () -> Unit = {}, onAbout: () -> Unit
) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("MusicSyncPrefs", Context.MODE_PRIVATE) }

    var currentPage by rememberSaveable { mutableStateOf(SettingsPage.HUB) }
    BackHandler(enabled = currentPage != SettingsPage.HUB) { currentPage = SettingsPage.HUB }

    val syncRestoreEpoch by DriveSyncManager.restoreEpoch.collectAsState()
    var enableOnlineLyrics by remember(syncRestoreEpoch) { mutableStateOf(prefs.getBoolean("enable_online_lyrics", true)) }
    var onlineLyricsSource by remember(syncRestoreEpoch) { mutableStateOf(prefs.getString("online_lyrics_source", "auto") ?: "auto") }
    var bgMode by remember(syncRestoreEpoch) {
        mutableStateOf(backgroundModeFromPref(prefs.getString("bg_mode", BackgroundMode.FLUID_AURORA.name)))
    }

    val folderPickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            val treePath = runCatching {
                val docId = android.provider.DocumentsContract.getTreeDocumentId(uri)
                docId.substringAfter(':', "").trim().trim('/')
            }.getOrNull().orEmpty()
            val folderName = treePath.ifEmpty {
                androidx.documentfile.provider.DocumentFile.fromTreeUri(context, uri)?.name.orEmpty()
            }
            if (folderName.isNotBlank()) onFolderAdded(folderName)
        }
    }

    val bitPerfectActive by PlaybackService.bitPerfectState.collectAsState()
    val currentPreset by ThemeManager.preset.collectAsState()
    val homeTabConfig by HomeTabPrefs.observe(context).collectAsState()

    val pageTitle = when (currentPage) {
        SettingsPage.HUB -> stringResource(R.string.settings_title)
        SettingsPage.AUDIO -> stringResource(R.string.settings_section_audio_quality)
        SettingsPage.APPEARANCE -> stringResource(R.string.settings_section_appearance)
        SettingsPage.TABS -> stringResource(R.string.settings_section_tabs)
        SettingsPage.LYRICS -> stringResource(R.string.settings_section_lyrics)
        SettingsPage.LIBRARY -> stringResource(R.string.settings_section_library)
        SettingsPage.CONNECTIVITY -> stringResource(R.string.settings_section_connectivity)
    }
    val pageSubtitle = when (currentPage) {
        SettingsPage.HUB -> stringResource(R.string.settings_subtitle)
        SettingsPage.AUDIO -> stringResource(R.string.settings_hub_audio_sub)
        SettingsPage.APPEARANCE -> "${presetDisplayName(currentPreset)} · ${backgroundModeDisplayName(bgMode)}"
        SettingsPage.TABS -> stringResource(R.string.settings_hub_tabs_sub)
        SettingsPage.LYRICS -> stringResource(R.string.settings_hub_lyrics_sub)
        SettingsPage.LIBRARY -> stringResource(R.string.settings_hub_library_sub)
        SettingsPage.CONNECTIVITY -> stringResource(R.string.settings_hub_connectivity_sub)
    }

    val accent = MaterialTheme.colorScheme.primary
    val mutedIcon = MaterialTheme.colorScheme.onSurfaceVariant

    Scaffold(
        topBar = {
            SettingsHeroTopBar(
                onBack = {
                    if (currentPage == SettingsPage.HUB) onBack() else currentPage = SettingsPage.HUB
                },
                title = pageTitle,
                subtitle = pageSubtitle
            )
        }
    ) { padding ->
        AnimatedContent(
            targetState = currentPage,
            modifier = Modifier.fillMaxSize().padding(padding),
            transitionSpec = {
                val forward = targetState != SettingsPage.HUB
                val ease = FastOutSlowInEasing
                if (forward) {
                    (slideInHorizontally(tween(260, easing = ease)) { it / 4 } + fadeIn(tween(220))) togetherWith
                        (slideOutHorizontally(tween(220, easing = ease)) { -it / 6 } + fadeOut(tween(140)))
                } else {
                    (slideInHorizontally(tween(260, easing = ease)) { -it / 4 } + fadeIn(tween(220))) togetherWith
                        (slideOutHorizontally(tween(220, easing = ease)) { it / 6 } + fadeOut(tween(140)))
                }
            },
            label = "settingsSubpage"
        ) { page ->
            val pageScroll = rememberScrollState()
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(pageScroll)
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                when (page) {
                    SettingsPage.HUB -> {
                        // ── 顶部音质引擎状态概览卡片（直观突出主打包功能：Bit-Perfect / Offload） ──
                        val engineBadgeTitle = when {
                            bitPerfectActive -> stringResource(R.string.settings_audio_engine_badge_bp)
                            enableBitPerfect -> stringResource(R.string.settings_audio_engine_badge_bp_standby)
                            enableOffload -> stringResource(R.string.settings_audio_engine_badge_offload)
                            else -> stringResource(R.string.settings_audio_engine_badge_std)
                        }
                        val boundEqCount = remember(currentPage, syncRestoreEpoch) {
                            DeviceEqProfileStore.getAllProfiles(context).size
                        }
                        val eqSummary = if (boundEqCount > 0) {
                            stringResource(R.string.settings_pill_eq_bound, boundEqCount)
                        } else {
                            stringResource(R.string.settings_pill_eq_standby)
                        }
                        val baseAudioSub = when {
                            Build.VERSION.SDK_INT < 34 -> stringResource(R.string.settings_hub_audio_sub)
                            bitPerfectActive -> stringResource(R.string.bitperfect_subtitle_active)
                            enableBitPerfect -> stringResource(R.string.bitperfect_subtitle_needs_usb_dac)
                            enableOffload -> stringResource(R.string.offload_subtitle_active)
                            else -> stringResource(R.string.settings_hub_audio_sub)
                        }
                        val engineBadgeSub = "$baseAudioSub · $eqSummary"
                        val engineHighlight = bitPerfectActive || enableBitPerfect || enableOffload
                        Surface(
                            onClick = { currentPage = SettingsPage.AUDIO },
                            shape = RoundedCornerShape(22.dp),
                            color = if (engineHighlight) accent.copy(alpha = 0.12f)
                            else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                            border = BorderStroke(
                                1.dp,
                                if (engineHighlight) accent.copy(alpha = 0.35f)
                                else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 15.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(40.dp)
                                        .clip(CircleShape)
                                        .background(accent.copy(alpha = 0.16f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        if (enableBitPerfect || bitPerfectActive) Icons.Outlined.SettingsInputHdmi
                                        else if (enableOffload) Icons.Outlined.Memory
                                        else Icons.Outlined.GraphicEq,
                                        null,
                                        tint = accent,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                                Spacer(Modifier.width(14.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(
                                            stringResource(R.string.settings_section_audio_quality),
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = accent.copy(alpha = 0.14f)
                                        ) {
                                            Text(
                                                engineBadgeTitle,
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = accent,
                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                    Spacer(Modifier.height(3.dp))
                                    Text(
                                        engineBadgeSub,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2
                                    )
                                }
                                Icon(Icons.Default.ChevronRight, null, tint = accent.copy(alpha = 0.7f), modifier = Modifier.size(20.dp))
                            }
                        }

                        // ── 一 外观、导航与歌词 ──
                        val visibleTabNames = homeTabConfig.visible.take(3).joinToString(" · ") {
                            context.getString(it.titleRes)
                        }
                        SettingsSection(stringResource(R.string.settings_group_experience), Icons.Outlined.Tune, accent) {
                            SettingsClickRow(
                                icon = Icons.Outlined.Palette,
                                iconTint = mutedIcon,
                                title = stringResource(R.string.settings_section_appearance),
                                subtitle = "${presetDisplayName(currentPreset)} · ${backgroundModeDisplayName(bgMode)}",
                                onClick = { currentPage = SettingsPage.APPEARANCE }
                            )
                            SettingsDivider()
                            SettingsClickRow(
                                icon = Icons.Outlined.ViewCarousel,
                                iconTint = mutedIcon,
                                title = stringResource(R.string.settings_section_tabs),
                                subtitle = visibleTabNames,
                                onClick = { currentPage = SettingsPage.TABS }
                            )
                            SettingsDivider()
                            SettingsClickRow(
                                icon = Icons.Outlined.Lyrics,
                                iconTint = mutedIcon,
                                title = stringResource(R.string.settings_section_lyrics),
                                subtitle = stringResource(
                                    if (enableOnlineLyrics) R.string.settings_pill_lyrics_on else R.string.settings_pill_lyrics_off
                                ),
                                onClick = { currentPage = SettingsPage.LYRICS }
                            )
                        }

                        // ── 二 曲库与多端 ──
                        SettingsSection(stringResource(R.string.settings_group_media_sync), Icons.Outlined.LibraryMusic, accent) {
                            SettingsClickRow(
                                icon = Icons.Outlined.FolderOpen,
                                iconTint = mutedIcon,
                                title = stringResource(R.string.settings_section_library),
                                subtitle = if (allowedFolders.isEmpty()) stringResource(R.string.scan_all_music_label)
                                else stringResource(R.string.settings_hub_library_sub),
                                onClick = { currentPage = SettingsPage.LIBRARY }
                            )
                            SettingsDivider()
                            SettingsClickRow(
                                icon = Icons.Outlined.Wifi,
                                iconTint = mutedIcon,
                                title = stringResource(R.string.settings_section_connectivity),
                                subtitle = stringResource(R.string.settings_hub_connectivity_sub),
                                onClick = { currentPage = SettingsPage.CONNECTIVITY }
                            )
                        }

                        // ── 三 通用 ──
                        SettingsSection(stringResource(R.string.settings_section_other), Icons.Outlined.MoreHoriz, accent) {
                            SettingsClickRow(
                                icon = Icons.Outlined.Bedtime,
                                iconTint = mutedIcon,
                                title = stringResource(R.string.sleep_timer_title),
                                subtitle = stringResource(R.string.sleep_timer_subtitle),
                                onClick = onShowSleepTimer
                            )
                            SettingsDivider()
                            val currentLang by LocalizationManager.language.collectAsState()
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Outlined.Language, null, tint = mutedIcon, modifier = Modifier.size(22.dp))
                                    Spacer(Modifier.width(14.dp))
                                    Column {
                                        Text(stringResource(R.string.language_label), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                                        Text(
                                            stringResource(R.string.language_subtitle),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                Spacer(Modifier.height(10.dp))
                                FlowRow(
                                    modifier = Modifier.padding(start = 36.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    AppLanguage.entries.forEach { lang ->
                                        FilterChip(
                                            selected = currentLang == lang,
                                            onClick = {
                                                LocalizationManager.setLanguage(context, lang)
                                                activity.recreate()
                                            },
                                            label = { Text(stringResource(lang.labelRes), fontSize = 12.sp, maxLines = 1, softWrap = false) }
                                        )
                                    }
                                }
                            }
                            SettingsDivider()
                            val updateState by UpdateManager.state.collectAsState()
                            SettingsClickRow(
                                icon = Icons.Outlined.SystemUpdate,
                                iconTint = mutedIcon,
                                title = stringResource(R.string.update_check_title),
                                subtitle = when (val us = updateState) {
                                    is UpdateManager.State.Checking -> stringResource(R.string.update_checking)
                                    is UpdateManager.State.Available -> stringResource(R.string.update_available_sub, us.info.versionName)
                                    is UpdateManager.State.Downloading -> {
                                        val pct = if (us.total > 0) ((us.downloaded * 100L) / us.total).toInt().coerceIn(0, 100) else 0
                                        stringResource(R.string.update_downloading_sub, us.info.versionName, pct)
                                    }
                                    is UpdateManager.State.Ready -> stringResource(R.string.update_ready_sub, us.info.versionName)
                                    else -> stringResource(R.string.update_current_version, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE)
                                },
                                onClick = { UpdateManager.checkNow(context, manual = true) }
                            )
                            SettingsDivider()
                            SettingsClickRow(
                                icon = Icons.Outlined.Info,
                                iconTint = mutedIcon,
                                title = stringResource(R.string.about_title),
                                subtitle = stringResource(R.string.about_subtitle),
                                onClick = onAbout
                            )
                        }
                    }

                    SettingsPage.AUDIO -> {
                        SettingsSection(stringResource(R.string.settings_section_audio_quality), Icons.Outlined.Headphones, accent) {
                            SettingToggleRow(
                                item = SettingToggleItem(
                                    icon = Icons.Outlined.SettingsInputHdmi,
                                    iconTint = accent,
                                    title = stringResource(R.string.usb_passthrough_title),
                                    subtitle = when {
                                        Build.VERSION.SDK_INT < 34 -> stringResource(R.string.bitperfect_subtitle_needs_android14)
                                        bitPerfectActive -> stringResource(R.string.bitperfect_subtitle_active)
                                        else -> stringResource(R.string.bitperfect_subtitle_needs_usb_dac)
                                    },
                                    checked = enableBitPerfect,
                                    enabled = Build.VERSION.SDK_INT >= 34,
                                    onToggle = { onBitPerfectChange(it) }
                                )
                            )
                            SettingsDivider()
                            SettingToggleRow(
                                item = SettingToggleItem(
                                    icon = Icons.Outlined.Memory,
                                    iconTint = accent,
                                    title = stringResource(R.string.offload_title),
                                    subtitle = if (enableOffload) stringResource(R.string.offload_subtitle_active)
                                    else stringResource(R.string.offload_subtitle),
                                    checked = enableOffload,
                                    onToggle = { onOffloadChange(it) }
                                )
                            )
                            SettingsDivider()
                            SettingToggleRow(
                                item = SettingToggleItem(
                                    icon = Icons.Outlined.Equalizer,
                                    iconTint = accent,
                                    title = stringResource(R.string.volume_normalization_title),
                                    subtitle = stringResource(R.string.replaygain_subtitle),
                                    checked = enableReplayGain,
                                    onToggle = onReplayGainChange
                                )
                            )
                            AnimatedVisibility(visible = enableReplayGain, enter = expandVertically(tween(200)), exit = shrinkVertically(tween(200))) {
                                Column(modifier = Modifier.padding(start = 52.dp, end = 16.dp, bottom = 10.dp)) {
                                    var rgMode by remember(syncRestoreEpoch) { mutableStateOf(prefs.getString("replay_gain_mode", "track") ?: "track") }
                                    Text(stringResource(R.string.replaygain_mode_label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Spacer(Modifier.height(6.dp))
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        listOf(
                                            "track" to stringResource(R.string.replaygain_mode_track),
                                            "album" to stringResource(R.string.replaygain_mode_album)
                                        ).forEach { (key, label) ->
                                            FilterChip(
                                                selected = rgMode == key,
                                                onClick = { rgMode = key; prefs.edit().putString("replay_gain_mode", key).apply() },
                                                label = { Text(label, fontSize = 12.sp, maxLines = 1, softWrap = false) }
                                            )
                                        }
                                    }
                                }
                            }
                            SettingsDivider()
                            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                                var dsdModePref by remember(syncRestoreEpoch) { mutableStateOf(prefs.getString("dsd_output_mode", "auto") ?: "auto") }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Outlined.GraphicEq, null, tint = accent, modifier = Modifier.size(22.dp))
                                    Spacer(Modifier.width(14.dp))
                                    Column {
                                        Text(stringResource(R.string.dsd_output_mode_title), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                                        Text(stringResource(R.string.dsd_output_mode_subtitle), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                                Spacer(Modifier.height(10.dp))
                                Row(modifier = Modifier.padding(start = 36.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    listOf(
                                        "auto" to stringResource(R.string.dsd_mode_auto),
                                        "pcm" to stringResource(R.string.dsd_mode_pcm),
                                        "dop" to stringResource(R.string.dsd_mode_dop)
                                    ).forEach { (key, label) ->
                                        FilterChip(
                                            selected = dsdModePref == key,
                                            onClick = {
                                                dsdModePref = key
                                                prefs.edit().putString("dsd_output_mode", key).apply()
                                                PlaybackService.instance?.applyDsdOutputMode(key)
                                            },
                                            label = { Text(label, fontSize = 12.sp) }
                                        )
                                    }
                                }
                            }
                            SettingsDivider()
                            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                                var pcmPrecPref by remember(syncRestoreEpoch) { mutableStateOf(prefs.getString("pcm_output_precision", "safe16") ?: "safe16") }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Outlined.HighQuality, null, tint = accent, modifier = Modifier.size(22.dp))
                                    Spacer(Modifier.width(14.dp))
                                    Column {
                                        Text(stringResource(R.string.pcm_precision_title), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                                        Text(stringResource(R.string.pcm_precision_subtitle), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                                Spacer(Modifier.height(10.dp))
                                Row(modifier = Modifier.padding(start = 36.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    listOf(
                                        "safe16" to stringResource(R.string.pcm_precision_safe16),
                                        "auto" to stringResource(R.string.pcm_precision_auto),
                                        "float32" to stringResource(R.string.pcm_precision_float32)
                                    ).forEach { (key, label) ->
                                        FilterChip(
                                            selected = pcmPrecPref == key,
                                            onClick = {
                                                pcmPrecPref = key
                                                prefs.edit().putString("pcm_output_precision", key).apply()
                                                PlaybackService.instance?.applyPcmOutputPrecision(key)
                                            },
                                            label = { Text(label, fontSize = 12.sp) }
                                        )
                                    }
                                }
                            }
                            SettingsDivider()
                            run {
                                var diagTick by remember { mutableIntStateOf(0) }
                                val dsdInfo by PlaybackService.dsdRenderInfo.collectAsState()
                                val offloadHw by PlaybackService.offloadHardwareActive.collectAsState()
                                val diag = remember(diagTick, bitPerfectActive, enableOffload, dsdInfo, offloadHw) {
                                    PlaybackService.instance?.inspectOutputDiagnostics()
                                        ?: PlaybackService.OutputDiagnostics(
                                            outputDeviceTypeLabel = "Speaker",
                                            bitPerfectApiSupported = Build.VERSION.SDK_INT >= 34,
                                            offloadRequested = enableOffload,
                                            offloadHardwareActive = offloadHw
                                        )
                                }
                                Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                        Icon(Icons.Outlined.Tune, null, tint = accent, modifier = Modifier.size(20.dp))
                                        Spacer(Modifier.width(10.dp))
                                        Text(stringResource(R.string.audio_diag_title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                        TextButton(
                                            onClick = {
                                                val report = buildString {
                                                    appendLine("AURALIS Audio Chain Diagnostics (v${BuildConfig.VERSION_NAME} / API ${Build.VERSION.SDK_INT})")
                                                    appendLine("Device Model: ${Build.MANUFACTURER} ${Build.MODEL}")
                                                    appendLine("Output: ${diag.outputDeviceName.ifBlank { diag.outputDeviceTypeLabel }} (${diag.outputDeviceTypeLabel})")
                                                    appendLine("Hardware Caps: ${diag.supportedRatesSummary} · ${diag.supportedBitsSummary}")
                                                    if (diag.sinkSampleRate > 0) appendLine("AudioSink: ${diag.sinkSampleRate / 1000.0}kHz / ${diag.sinkEncodingLabel}")
                                                    appendLine("USB Bit-Perfect: active=$bitPerfectActive, apiSupported=${diag.bitPerfectApiSupported}, profiles=[${diag.usbBitPerfectProfilesSummary}]")
                                                    appendLine("Offload: requested=${enableOffload || diag.offloadRequested}, hwActive=${offloadHw || diag.offloadHardwareActive}, codecOk=${diag.offloadCodecSupported}")
                                                    if (dsdInfo.active) appendLine("DSD Path: ${dsdInfo.dsdLabel} -> ${if (dsdInfo.isDop) "DoP v1.1" else "FIR ${dsdInfo.outputBitDepth}bit"} @ ${dsdInfo.outputSampleRate / 1000.0}kHz")
                                                }.trim()
                                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                                cm.setPrimaryClip(android.content.ClipData.newPlainText("AURALIS Audio Diagnostics", report))
                                                Toast.makeText(context, context.getString(R.string.audio_diag_copied), Toast.LENGTH_SHORT).show()
                                            },
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                                        ) {
                                            Text(stringResource(R.string.audio_diag_copy), fontSize = 12.sp, maxLines = 1, softWrap = false)
                                        }
                                        TextButton(onClick = { diagTick++ }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
                                            Text(stringResource(R.string.audio_diag_refresh), fontSize = 12.sp, maxLines = 1, softWrap = false)
                                        }
                                    }
                                    Spacer(Modifier.height(6.dp))
                                    Surface(
                                        shape = RoundedCornerShape(14.dp),
                                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Text(
                                                stringResource(R.string.audio_diag_device, diag.outputDeviceName.ifBlank { diag.outputDeviceTypeLabel }, diag.outputDeviceTypeLabel),
                                                style = MaterialTheme.typography.bodySmall,
                                                fontWeight = FontWeight.Medium
                                            )
                                            Text(
                                                stringResource(R.string.audio_diag_caps, diag.supportedRatesSummary, diag.supportedBitsSummary),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            if (diag.sinkSampleRate > 0) {
                                                Text(
                                                    stringResource(R.string.audio_diag_sink, "${diag.sinkSampleRate / 1000.0}kHz", diag.sinkEncodingLabel),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = accent
                                                )
                                            }
                                            Text(
                                                when {
                                                    offloadHw || diag.offloadHardwareActive -> stringResource(R.string.audio_diag_offload_hw)
                                                    (enableOffload || diag.offloadRequested) && diag.offloadCodecSupported == false ->
                                                        stringResource(R.string.audio_diag_offload_route_unsupported)
                                                    enableOffload || diag.offloadRequested -> stringResource(R.string.audio_diag_offload_fallback)
                                                    else -> stringResource(R.string.audio_diag_offload_off)
                                                },
                                                style = MaterialTheme.typography.labelSmall,
                                                color = if (offloadHw || diag.offloadHardwareActive) accent else MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            Text(
                                                when {
                                                    diag.hasUsbDac && diag.bitPerfectApiSupported && diag.usbBitPerfectProfilesSummary.isNotBlank() ->
                                                        stringResource(R.string.audio_diag_dac_ok, diag.usbBitPerfectProfilesSummary)
                                                    diag.hasUsbDac && diag.bitPerfectApiSupported ->
                                                        stringResource(R.string.audio_diag_dac_no_bp)
                                                    diag.bitPerfectApiSupported -> stringResource(R.string.audio_diag_dac_wait)
                                                    else -> stringResource(R.string.audio_diag_dac_old)
                                                },
                                                style = MaterialTheme.typography.labelSmall,
                                                color = if (diag.hasUsbDac && diag.usbBitPerfectProfilesSummary.isNotBlank()) accent else MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            if (dsdInfo.active) {
                                                Text(
                                                    text = if (dsdInfo.isDop) {
                                                        stringResource(R.string.dsd_signal_path_dop, dsdInfo.dsdLabel, "${dsdInfo.outputSampleRate / 1000.0}")
                                                    } else {
                                                        stringResource(R.string.dsd_signal_path_fir, dsdInfo.dsdLabel, dsdInfo.outputBitDepth, "${dsdInfo.outputSampleRate / 1000.0}")
                                                    },
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = Color(0xFFE64A19),
                                                    fontWeight = FontWeight.Medium
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        SettingsSection(stringResource(R.string.crossfade_title), Icons.Outlined.CompareArrows, accent) {
                            var gaplessOn by remember(syncRestoreEpoch) { mutableStateOf(prefs.getBoolean("enable_gapless", false)) }
                            var crossfadeSecs by remember(syncRestoreEpoch) { mutableFloatStateOf(prefs.getFloat("crossfade_duration", 0f)) }
                            var smartCutOn by remember(syncRestoreEpoch) { mutableStateOf(prefs.getBoolean("smart_cut_enabled", false)) }

                            SettingToggleRow(
                                item = SettingToggleItem(
                                    icon = Icons.Outlined.GraphicEq,
                                    iconTint = accent,
                                    title = stringResource(R.string.gapless_title),
                                    subtitle = stringResource(R.string.gapless_subtitle),
                                    checked = gaplessOn,
                                    onToggle = { enable ->
                                        gaplessOn = enable
                                        val editor = prefs.edit().putBoolean("enable_gapless", enable)
                                        if (enable) {
                                            crossfadeSecs = 0f
                                            smartCutOn = false
                                            editor.putFloat("crossfade_duration", 0f)
                                                .putBoolean("smart_cut_enabled", false)
                                        }
                                        editor.apply()
                                    }
                                )
                            )
                            SettingsDivider()
                            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(Icons.Outlined.CompareArrows, null, tint = if (crossfadeSecs > 0f && !gaplessOn) accent else mutedIcon, modifier = Modifier.size(22.dp))
                                        Spacer(Modifier.width(14.dp))
                                        Text(stringResource(R.string.crossfade_title), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                                    }
                                    Text(if (crossfadeSecs > 0 && !gaplessOn) "${crossfadeSecs.toInt()}s" else stringResource(R.string.state_off), style = MaterialTheme.typography.bodySmall, color = accent, fontWeight = FontWeight.Bold)
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(stringResource(R.string.crossfade_subtitle), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 36.dp))
                                Slider(
                                    value = crossfadeSecs,
                                    onValueChange = {
                                        crossfadeSecs = it
                                        if (it > 0f && gaplessOn) {
                                            gaplessOn = false
                                            prefs.edit().putBoolean("enable_gapless", false).apply()
                                        }
                                    },
                                    onValueChangeFinished = { prefs.edit().putFloat("crossfade_duration", crossfadeSecs).apply() },
                                    valueRange = 0f..10f,
                                    steps = 9,
                                    modifier = Modifier.fillMaxWidth().padding(start = 28.dp)
                                )
                            }
                            SettingsDivider()
                            SettingToggleRow(
                                item = SettingToggleItem(
                                    icon = Icons.Outlined.SkipNext,
                                    iconTint = accent,
                                    title = stringResource(R.string.smart_cut_title),
                                    subtitle = stringResource(R.string.smart_cut_subtitle),
                                    checked = smartCutOn && !gaplessOn,
                                    onToggle = {
                                        smartCutOn = it
                                        val ed = prefs.edit().putBoolean("smart_cut_enabled", it)
                                        if (it && gaplessOn) {
                                            gaplessOn = false
                                            ed.putBoolean("enable_gapless", false)
                                        }
                                        ed.apply()
                                    }
                                )
                            )
                            SettingsDivider()
                            var autoDeviceEq by remember(syncRestoreEpoch) {
                                mutableStateOf(DeviceEqProfileStore.isAutoSwitchEnabled(context))
                            }
                            SettingToggleRow(
                                item = SettingToggleItem(
                                    icon = Icons.Outlined.Headset,
                                    iconTint = accent,
                                    title = stringResource(R.string.device_eq_auto_switch_title),
                                    subtitle = stringResource(R.string.device_eq_auto_switch_subtitle),
                                    checked = autoDeviceEq,
                                    onToggle = {
                                        autoDeviceEq = it
                                        DeviceEqProfileStore.setAutoSwitchEnabled(context, it)
                                    }
                                )
                            )
                            AnimatedVisibility(visible = smartCutOn && !gaplessOn, enter = expandVertically(tween(200)), exit = shrinkVertically(tween(200))) {
                                Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                                    var thresholdSel by remember(syncRestoreEpoch) { mutableFloatStateOf(prefs.getFloat("smart_cut_threshold_db", -60f)) }
                                    Text(stringResource(R.string.smart_cut_threshold_label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Spacer(Modifier.height(6.dp))
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        listOf(-50f, -60f, -70f).forEach { db ->
                                            FilterChip(
                                                selected = thresholdSel == db,
                                                onClick = { thresholdSel = db; prefs.edit().putFloat("smart_cut_threshold_db", db).apply() },
                                                label = { Text("${db.toInt()} dB", fontSize = 12.sp) }
                                            )
                                        }
                                    }
                                    Spacer(Modifier.height(10.dp))
                                    var minSilenceSel by remember(syncRestoreEpoch) { mutableIntStateOf(prefs.getInt("smart_cut_min_silence_ms", 1500)) }
                                    Text(stringResource(R.string.smart_cut_min_silence_label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Spacer(Modifier.height(6.dp))
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        listOf(1000, 1500, 3000).forEach { ms ->
                                            FilterChip(
                                                selected = minSilenceSel == ms,
                                                onClick = { minSilenceSel = ms; prefs.edit().putInt("smart_cut_min_silence_ms", ms).apply() },
                                                label = { Text("${ms / 1000.0}s", fontSize = 12.sp) }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    SettingsPage.APPEARANCE -> {
                        SettingsSection(stringResource(R.string.settings_sub_theme_colors), Icons.Outlined.Palette, accent) {
                            Column(modifier = Modifier.padding(top = 16.dp, bottom = 14.dp)) {
                                Text(stringResource(R.string.theme_color_label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp))
                                Spacer(Modifier.height(10.dp))
                                ThemePickerGrid(context)

                                Spacer(Modifier.height(18.dp))
                                Text(stringResource(R.string.custom_hue_label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp))
                                Spacer(Modifier.height(6.dp))

                                val customHue by ThemeManager.customHue.collectAsState()
                                val artworkPrimary by ThemeManager.artworkPrimary.collectAsState()
                                val targetHue = if (currentPreset == AuralisPreset.CUSTOM) customHue
                                else ThemeManager.getHue(ThemeManager.previewColor(currentPreset, artworkPrimary, customHue))

                                var isDraggingSlider by remember { mutableStateOf(false) }
                                var sliderValue by remember { mutableFloatStateOf(targetHue) }
                                LaunchedEffect(targetHue) {
                                    if (!isDraggingSlider) {
                                        androidx.compose.animation.core.animate(
                                            initialValue = sliderValue,
                                            targetValue = targetHue,
                                            animationSpec = tween(durationMillis = 700)
                                        ) { value, _ -> sliderValue = value }
                                    }
                                }
                                Box(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(10.dp)
                                            .clip(RoundedCornerShape(5.dp))
                                            .background(Brush.horizontalGradient((0..12).map { i -> Color(android.graphics.Color.HSVToColor(floatArrayOf(i * 30f, 0.7f, 0.85f))) }))
                                    )
                                    Slider(
                                        value = sliderValue,
                                        onValueChange = {
                                            isDraggingSlider = true
                                            sliderValue = it
                                            ThemeManager.setCustomHue(it, context)
                                        },
                                        onValueChangeFinished = { isDraggingSlider = false },
                                        valueRange = 0f..360f,
                                        colors = SliderDefaults.colors(
                                            thumbColor = MaterialTheme.colorScheme.primary,
                                            activeTrackColor = Color.Transparent,
                                            inactiveTrackColor = Color.Transparent
                                        ),
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            }
                        }

                        SettingsSection(stringResource(R.string.settings_sub_player_visual), Icons.Outlined.AutoAwesome, accent) {
                            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                                Text(stringResource(R.string.fullscreen_player_bg_label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Spacer(Modifier.height(8.dp))
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                                ) {
                                    BackgroundMode.entries.forEach { mode ->
                                        FilterChip(
                                            selected = bgMode == mode,
                                            onClick = { bgMode = mode; prefs.edit().putString("bg_mode", mode.name).apply() },
                                            label = { Text(backgroundModeDisplayName(mode), fontSize = 12.sp) }
                                        )
                                    }
                                }

                                AnimatedVisibility(
                                    visible = bgMode != BackgroundMode.OLED_MINIMAL
                                ) {
                                    Column(modifier = Modifier.padding(top = 14.dp)) {
                                        var sensitivity by remember(syncRestoreEpoch) { mutableFloatStateOf(prefs.getFloat("reactive_sensitivity", 1.5f)) }
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                                            Text(stringResource(R.string.visualizer_sensitivity_label), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            Text(String.format("%.1fx", sensitivity), style = MaterialTheme.typography.bodySmall, color = accent, fontWeight = FontWeight.Bold)
                                        }
                                        Slider(
                                            value = sensitivity,
                                            onValueChange = { sensitivity = it },
                                            onValueChangeFinished = { prefs.edit().putFloat("reactive_sensitivity", sensitivity).apply() },
                                            valueRange = 0.5f..3.0f,
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                    }
                                }

                                Spacer(Modifier.height(10.dp))
                                var coverStyleSel by remember(syncRestoreEpoch) { mutableStateOf(prefs.getString("cover_style", "card") ?: "card") }
                                Text(stringResource(R.string.cover_style_label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Spacer(Modifier.height(6.dp))
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                                ) {
                                    listOf(
                                        "card" to stringResource(R.string.cover_style_card),
                                        "vinyl" to stringResource(R.string.cover_style_vinyl),
                                        "fade" to stringResource(R.string.cover_style_fade)
                                    ).forEach { (key, label) ->
                                        FilterChip(
                                            selected = coverStyleSel == key,
                                            onClick = { coverStyleSel = key; prefs.edit().putString("cover_style", key).apply() },
                                            label = { Text(label, fontSize = 12.sp, maxLines = 1, softWrap = false) }
                                        )
                                    }
                                }
                                if (coverStyleSel == "vinyl") {
                                    Spacer(Modifier.height(8.dp))
                                    var vinylTouchScrub by remember(syncRestoreEpoch) {
                                        mutableStateOf(prefs.getBoolean("vinyl_touch_scrub", false))
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                stringResource(R.string.vinyl_touch_scrub_label),
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.Medium
                                            )
                                            Text(
                                                stringResource(R.string.vinyl_touch_scrub_hint),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        Spacer(Modifier.width(8.dp))
                                        Switch(
                                            checked = vinylTouchScrub,
                                            onCheckedChange = { checked ->
                                                vinylTouchScrub = checked
                                                prefs.edit().putBoolean("vinyl_touch_scrub", checked).apply()
                                            }
                                        )
                                    }
                                }

                                Spacer(Modifier.height(10.dp))
                                var tabletPanelSel by remember(syncRestoreEpoch) { mutableStateOf(prefs.getString("tablet_side_panel", "minimal") ?: "minimal") }
                                Text(stringResource(R.string.tablet_side_panel_label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Spacer(Modifier.height(6.dp))
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                                ) {
                                    listOf(
                                        "minimal" to stringResource(R.string.tablet_panel_minimal),
                                        "queue" to stringResource(R.string.tablet_panel_queue),
                                        "full" to stringResource(R.string.tablet_panel_full)
                                    ).forEach { (key, label) ->
                                        FilterChip(
                                            selected = tabletPanelSel == key,
                                            onClick = { tabletPanelSel = key; prefs.edit().putString("tablet_side_panel", key).apply() },
                                            label = { Text(label, fontSize = 12.sp, maxLines = 1, softWrap = false) }
                                        )
                                    }
                                }
                            }
                            SettingsDivider()
                            var rhythmBarOn by remember(syncRestoreEpoch) { mutableStateOf(prefs.getBoolean("rhythm_bar_enabled", true)) }
                            SettingToggleRow(
                                item = SettingToggleItem(
                                    icon = Icons.Outlined.Equalizer,
                                    iconTint = accent,
                                    title = stringResource(R.string.rhythm_bar_title),
                                    subtitle = stringResource(R.string.rhythm_bar_subtitle),
                                    checked = rhythmBarOn,
                                    onToggle = { rhythmBarOn = it; prefs.edit().putBoolean("rhythm_bar_enabled", it).apply() }
                                )
                            )
                            SettingsDivider()
                            var tutorialReset by remember { mutableStateOf(false) }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = !tutorialReset) {
                                        prefs.edit()
                                            .putBoolean("home_tutorial_seen_v1", false)
                                            .putBoolean("player_tutorial_seen_v1", false)
                                            .apply()
                                        tutorialReset = true
                                    }
                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Outlined.HelpOutline, null, tint = mutedIcon, modifier = Modifier.size(22.dp))
                                Spacer(Modifier.width(14.dp))
                                Text(
                                    stringResource(if (tutorialReset) R.string.tutorial_reset_done else R.string.tutorial_reset),
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = if (tutorialReset) accent else MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }

                    SettingsPage.TABS -> {
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.36f),
                            border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.settings_hub_tabs_sub),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.weight(1f)
                                )
                                FilledTonalButton(
                                    onClick = { HomeTabPrefs.resetDefault(context) },
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                ) {
                                    Text(
                                        stringResource(R.string.tabs_reset_default),
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }

                        SettingsSection(stringResource(R.string.settings_section_tabs), Icons.Outlined.ViewCarousel, accent) {
                            homeTabConfig.order.forEachIndexed { idx, tabId ->
                                if (idx > 0) SettingsDivider()
                                val isHidden = tabId.canHide && tabId in homeTabConfig.hidden
                                val visiblePos = homeTabConfig.visible.indexOf(tabId)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = tabId.activeIcon,
                                        contentDescription = null,
                                        tint = if (isHidden) mutedIcon.copy(alpha = 0.45f) else accent,
                                        modifier = Modifier.size(21.dp)
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = stringResource(tabId.titleRes),
                                            style = MaterialTheme.typography.bodyLarge,
                                            fontWeight = FontWeight.Medium,
                                            color = if (isHidden) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f)
                                            else MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = when {
                                                !tabId.canHide && visiblePos >= 0 -> "${stringResource(R.string.tabs_position_label, visiblePos + 1)} · ${stringResource(R.string.tabs_pinned_badge)}"
                                                visiblePos >= 0 -> stringResource(R.string.tabs_position_label, visiblePos + 1)
                                                else -> stringResource(R.string.state_off)
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    IconButton(
                                        enabled = idx > 0,
                                        onClick = { HomeTabPrefs.move(context, tabId, -1) },
                                        modifier = Modifier.size(34.dp)
                                    ) {
                                        Icon(Icons.Filled.KeyboardArrowUp, null, modifier = Modifier.size(20.dp))
                                    }
                                    IconButton(
                                        enabled = idx < homeTabConfig.order.lastIndex,
                                        onClick = { HomeTabPrefs.move(context, tabId, 1) },
                                        modifier = Modifier.size(34.dp)
                                    ) {
                                        Icon(Icons.Filled.KeyboardArrowDown, null, modifier = Modifier.size(20.dp))
                                    }
                                    Switch(
                                        checked = !isHidden,
                                        enabled = tabId.canHide,
                                        onCheckedChange = { visible ->
                                            HomeTabPrefs.setHidden(context, tabId, !visible)
                                        }
                                    )
                                }
                            }
                        }
                    }

                    SettingsPage.LYRICS -> {
                        SettingsSection(stringResource(R.string.lyrics_overlay_title), Icons.Outlined.Subtitles, accent) {
                            var enableLyricsOverlay by remember(syncRestoreEpoch) { mutableStateOf(prefs.getBoolean("lyrics_overlay_enabled", false)) }
                            SettingToggleRow(
                                item = SettingToggleItem(
                                    icon = Icons.Outlined.Subtitles,
                                    iconTint = accent,
                                    title = stringResource(R.string.lyrics_overlay_title),
                                    subtitle = stringResource(R.string.lyrics_overlay_subtitle),
                                    checked = enableLyricsOverlay,
                                    onToggle = {
                                        enableLyricsOverlay = it
                                        prefs.edit().putBoolean("lyrics_overlay_enabled", it).apply()
                                        PlayerStateHolder.setLyricsOverlayEnabled(it)
                                        if (it && !android.provider.Settings.canDrawOverlays(context)) {
                                            Toast.makeText(context, context.getString(R.string.lyrics_overlay_need_permission), Toast.LENGTH_LONG).show()
                                            try {
                                                context.startActivity(
                                                    android.content.Intent(
                                                        android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                                        android.net.Uri.parse("package:${context.packageName}")
                                                    )
                                                )
                                            } catch (_: Exception) {}
                                        }
                                    }
                                )
                            )
                            AnimatedVisibility(visible = enableLyricsOverlay, enter = expandVertically(tween(200)), exit = shrinkVertically(tween(200))) {
                                LyricsOverlayStylePanel(prefs, syncRestoreEpoch)
                            }
                            SettingsDivider()
                            var btLyricsOn by remember(syncRestoreEpoch) { mutableStateOf(prefs.getBoolean("bluetooth_lyrics_enabled", false)) }
                            SettingToggleRow(
                                item = SettingToggleItem(
                                    icon = Icons.Outlined.BluetoothAudio,
                                    iconTint = accent,
                                    title = stringResource(R.string.bt_lyrics_title),
                                    subtitle = stringResource(R.string.bt_lyrics_subtitle),
                                    checked = btLyricsOn,
                                    onToggle = {
                                        btLyricsOn = it
                                        prefs.edit().putBoolean("bluetooth_lyrics_enabled", it).apply()
                                    }
                                )
                            )
                            SettingsDivider()
                            var statusBarLyricsOn by remember(syncRestoreEpoch) { mutableStateOf(prefs.getBoolean(StatusBarLyricsHelper.KEY_ENABLED, false)) }
                            SettingToggleRow(
                                item = SettingToggleItem(
                                    icon = Icons.Outlined.Lyrics,
                                    iconTint = accent,
                                    title = stringResource(R.string.status_bar_lyrics_title),
                                    subtitle = stringResource(R.string.status_bar_lyrics_subtitle),
                                    checked = statusBarLyricsOn,
                                    onToggle = {
                                        statusBarLyricsOn = it
                                        prefs.edit().putBoolean(StatusBarLyricsHelper.KEY_ENABLED, it).apply()
                                        if (!it) StatusBarLyricsHelper.clear(context)
                                    }
                                )
                            )
                            if (statusBarLyricsOn) {
                                val sbStatus by StatusBarLyricsHelper.statusFlow.collectAsState()
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 52.dp, end = 16.dp, bottom = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = if (sbStatus.activeLine.isNotEmpty()) {
                                            stringResource(R.string.status_bar_lyrics_status_active, sbStatus.broadcastCount, sbStatus.activeLine)
                                        } else {
                                            stringResource(R.string.status_bar_lyrics_status_idle, sbStatus.broadcastCount)
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                                        modifier = Modifier.weight(1f)
                                    )
                                    OutlinedButton(
                                        onClick = {
                                            StatusBarLyricsHelper.sendTestBroadcast(context)
                                            android.widget.Toast.makeText(
                                                context,
                                                context.getString(R.string.status_bar_lyrics_test_sent),
                                                android.widget.Toast.LENGTH_SHORT
                                            ).show()
                                        },
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                                    ) {
                                        Text(stringResource(R.string.status_bar_lyrics_test_btn), maxLines = 1, softWrap = false)
                                    }
                                }
                            }
                        }

                        SettingsSection(stringResource(R.string.settings_section_lyrics), Icons.Outlined.Lyrics, accent) {
                            SettingToggleRow(
                                item = SettingToggleItem(
                                    icon = Icons.Outlined.CloudDownload,
                                    iconTint = accent,
                                    title = stringResource(R.string.online_lyrics_search_title),
                                    subtitle = stringResource(R.string.online_lyrics_search_subtitle),
                                    checked = enableOnlineLyrics,
                                    onToggle = { enableOnlineLyrics = it; prefs.edit().putBoolean("enable_online_lyrics", it).apply() }
                                )
                            )
                            SettingsDivider()
                            var instrumentalOn by remember(syncRestoreEpoch) { mutableStateOf(prefs.getBoolean("instrumental_as_no_lyrics", true)) }
                            SettingToggleRow(
                                item = SettingToggleItem(
                                    icon = Icons.Outlined.MusicNote,
                                    iconTint = accent,
                                    title = stringResource(R.string.instrumental_lyrics_title),
                                    subtitle = stringResource(R.string.instrumental_lyrics_subtitle),
                                    checked = instrumentalOn,
                                    onToggle = { instrumentalOn = it; prefs.edit().putBoolean("instrumental_as_no_lyrics", it).apply() }
                                )
                            )
                            SettingsDivider()
                            var bilingualOn by remember(syncRestoreEpoch) { mutableStateOf(prefs.getBoolean("bilingual_lyrics_enabled", true)) }
                            SettingToggleRow(
                                item = SettingToggleItem(
                                    icon = Icons.Outlined.Translate,
                                    iconTint = accent,
                                    title = stringResource(R.string.bilingual_lyrics_title),
                                    subtitle = stringResource(R.string.bilingual_lyrics_subtitle),
                                    checked = bilingualOn,
                                    onToggle = { bilingualOn = it; prefs.edit().putBoolean("bilingual_lyrics_enabled", it).apply() }
                                )
                            )
                            AnimatedVisibility(visible = enableOnlineLyrics, enter = expandVertically(tween(200)), exit = shrinkVertically(tween(200))) {
                                Column {
                                    SettingsDivider()
                                    var wordLyricsOn by remember(syncRestoreEpoch) { mutableStateOf(prefs.getBoolean("word_lyrics_enabled", true)) }
                                    SettingToggleRow(
                                        item = SettingToggleItem(
                                            icon = Icons.Outlined.GraphicEq,
                                            iconTint = accent,
                                            title = stringResource(R.string.word_lyrics_title),
                                            subtitle = stringResource(R.string.word_lyrics_subtitle),
                                            checked = wordLyricsOn,
                                            onToggle = { wordLyricsOn = it; prefs.edit().putBoolean("word_lyrics_enabled", it).apply() }
                                        )
                                    )
                                    SettingsDivider()
                                    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                                        Text(stringResource(R.string.lyrics_source_priority_label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        Spacer(Modifier.height(10.dp))
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            modifier = Modifier.horizontalScroll(rememberScrollState())
                                        ) {
                                            listOf(
                                                "auto" to stringResource(R.string.source_auto),
                                                "163" to stringResource(R.string.source_netease),
                                                "qq" to stringResource(R.string.source_qqmusic),
                                                "kugou" to stringResource(R.string.source_kugou),
                                                "lrclib" to "LrcLib"
                                            ).forEach { (key, label) ->
                                                FilterChip(
                                                    selected = onlineLyricsSource == key,
                                                    onClick = {
                                                        onlineLyricsSource = key
                                                        prefs.edit().putString("online_lyrics_source", key).apply()
                                                    },
                                                    label = { Text(label, fontSize = 12.sp) }
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            SettingsDivider()
                            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                                var blurMode by remember(syncRestoreEpoch) { mutableStateOf(prefs.getString("lyrics_blur_mode", "next") ?: "next") }
                                Text(stringResource(R.string.lyric_blur_mode), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Spacer(Modifier.height(8.dp))
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.horizontalScroll(rememberScrollState())
                                ) {
                                    listOf(
                                        "off" to stringResource(R.string.lyric_blur_off),
                                        "next" to stringResource(R.string.lyric_blur_next),
                                        "focus" to stringResource(R.string.lyric_blur_focus)
                                    ).forEach { (key, label) ->
                                        FilterChip(
                                            selected = blurMode == key,
                                            onClick = {
                                                blurMode = key
                                                prefs.edit().putString("lyrics_blur_mode", key).apply()
                                            },
                                            label = { Text(label, fontSize = 12.sp, maxLines = 1, softWrap = false) }
                                        )
                                    }
                                }
                            }
                            SettingsDivider()
                            SettingsClickRow(
                                icon = Icons.Outlined.FileOpen,
                                iconTint = mutedIcon,
                                title = stringResource(R.string.action_batch_import_lrc),
                                subtitle = stringResource(R.string.batch_import_lrc_subtitle),
                                onClick = onBatchImportLrc
                            )
                        }
                    }

                    SettingsPage.LIBRARY -> {
                        SettingsSection(stringResource(R.string.settings_section_library), Icons.Outlined.LibraryMusic, accent) {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                var allFilesGranted by remember { mutableStateOf(MusicUtils.hasAllFilesAccess()) }
                                val manageFilesLauncher = rememberLauncherForActivityResult(
                                    ActivityResultContracts.StartActivityForResult()
                                ) {
                                    val nowGranted = MusicUtils.hasAllFilesAccess()
                                    if (nowGranted && !allFilesGranted) {
                                        allFilesGranted = true
                                        onRescanLibrary()
                                    } else {
                                        allFilesGranted = nowGranted
                                    }
                                }
                                SettingsClickRow(
                                    icon = if (allFilesGranted) Icons.Outlined.VerifiedUser else Icons.Outlined.AdminPanelSettings,
                                    iconTint = if (allFilesGranted) accent else MaterialTheme.colorScheme.tertiary,
                                    title = stringResource(R.string.all_files_access_title),
                                    subtitle = stringResource(
                                        if (allFilesGranted) R.string.all_files_access_subtitle_granted
                                        else R.string.all_files_access_subtitle_needed
                                    ),
                                    onClick = {
                                        try {
                                            manageFilesLauncher.launch(
                                                android.content.Intent(
                                                    android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                                                    android.net.Uri.parse("package:${context.packageName}")
                                                )
                                            )
                                        } catch (_: Exception) {
                                            try {
                                                manageFilesLauncher.launch(
                                                    android.content.Intent(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
                                                )
                                            } catch (_: Exception) {}
                                        }
                                    }
                                )
                                SettingsDivider()
                            }
                            if (allowedFolders.isEmpty()) {
                                Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Outlined.FolderOpen, null, tint = mutedIcon, modifier = Modifier.size(20.dp))
                                    Spacer(Modifier.width(12.dp))
                                    Text(stringResource(R.string.scan_all_music_label), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            } else {
                                allowedFolders.forEachIndexed { i, folder ->
                                    if (i > 0) SettingsDivider()
                                    Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Icon(Icons.Outlined.Folder, null, tint = mutedIcon, modifier = Modifier.size(20.dp))
                                        Spacer(Modifier.width(12.dp))
                                        Text(folder, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f), maxLines = 2)
                                        IconButton(onClick = { onFolderRemoved(folder) }, modifier = Modifier.size(36.dp)) {
                                            Icon(Icons.Default.Close, stringResource(R.string.action_remove), modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.outline)
                                        }
                                    }
                                }
                            }
                            SettingsDivider()
                            var splitArtistsOn by remember(syncRestoreEpoch) { mutableStateOf(prefs.getBoolean("split_multi_artists", true)) }
                            SettingToggleRow(
                                item = SettingToggleItem(
                                    icon = Icons.Outlined.People,
                                    iconTint = accent,
                                    title = stringResource(R.string.split_multi_artists_title),
                                    subtitle = stringResource(R.string.split_multi_artists_subtitle),
                                    checked = splitArtistsOn,
                                    onToggle = {
                                        splitArtistsOn = it
                                        prefs.edit().putBoolean("split_multi_artists", it).apply()
                                    }
                                )
                            )
                            SettingsDivider()
                            SettingsClickRow(
                                icon = Icons.Outlined.CreateNewFolder,
                                iconTint = mutedIcon,
                                title = stringResource(R.string.action_add_scan_path),
                                subtitle = stringResource(R.string.add_scan_path_subtitle),
                                onClick = { folderPickerLauncher.launch(null) }
                            )
                            SettingsDivider()
                            SettingsClickRow(
                                icon = Icons.Outlined.AudioFile,
                                iconTint = accent,
                                title = stringResource(R.string.action_import_audio_file),
                                subtitle = stringResource(R.string.import_audio_file_subtitle),
                                onClick = onImportAudioFile
                            )
                            SettingsDivider()
                            SettingsClickRow(
                                icon = Icons.Outlined.Refresh,
                                iconTint = mutedIcon,
                                title = stringResource(R.string.action_deep_rescan),
                                subtitle = stringResource(R.string.deep_rescan_subtitle),
                                onClick = onRescanLibrary
                            )
                            SettingsDivider()
                            run {
                                var isScanningRg by remember { mutableStateOf(false) }
                                var rgProgress by remember { mutableStateOf<LocalReplayGainScanner.ScanProgress?>(null) }
                                SettingsClickRow(
                                    icon = Icons.Outlined.GraphicEq,
                                    iconTint = accent,
                                    title = stringResource(R.string.local_rg_scan_title),
                                    subtitle = if (isScanningRg && rgProgress != null && rgProgress!!.total > 0) {
                                        stringResource(
                                            R.string.local_rg_scan_running,
                                            rgProgress!!.processed + 1,
                                            rgProgress!!.total,
                                            rgProgress!!.currentTitle
                                        )
                                    } else {
                                        stringResource(R.string.local_rg_scan_subtitle)
                                    },
                                    onClick = {
                                        if (isScanningRg) return@SettingsClickRow
                                        isScanningRg = true
                                        scope.launch {
                                            val dao = AppDatabase.getDatabase(context).songDao()
                                            val res = LocalReplayGainScanner.scanMissingLibraryGain(context, dao) { p ->
                                                rgProgress = p
                                            }
                                            isScanningRg = false
                                            val msg = if (res.total == 0) context.getString(R.string.local_rg_scan_none)
                                            else context.getString(R.string.local_rg_scan_done, res.updated)
                                            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                                        }
                                    }
                                )
                            }
                            SettingsDivider()
                            SettingsClickRow(
                                icon = Icons.Outlined.ContentCopy,
                                iconTint = mutedIcon,
                                title = stringResource(R.string.action_clean_duplicates),
                                subtitle = stringResource(R.string.clean_duplicates_subtitle),
                                onClick = onFindDuplicates
                            )
                        }
                    }

                    SettingsPage.CONNECTIVITY -> {
                        // 1. PC 有线音箱 & 下载目录（修正原先嵌套 Padding 导致的缩进不齐）
                        SettingsSection(stringResource(R.string.settings_section_connectivity), Icons.Outlined.Computer, accent) {
                            SettingToggleRow(
                                item = SettingToggleItem(
                                    icon = Icons.Outlined.Speaker,
                                    iconTint = accent,
                                    title = stringResource(R.string.pc_speaker_mode_title),
                                    subtitle = if (isPcMode) stringResource(R.string.pc_speaker_mode_listening) else stringResource(R.string.pc_speaker_mode_subtitle),
                                    checked = isPcMode,
                                    onToggle = onPcModeChange
                                )
                            )
                            SettingsDivider()
                            SettingsClickRow(
                                icon = Icons.Outlined.FolderSpecial,
                                iconTint = mutedIcon,
                                title = stringResource(R.string.sync_save_path_title),
                                subtitle = if (savedFolderUriStr != null) stringResource(R.string.configured_label) else stringResource(R.string.no_download_location_set),
                                onClick = onPickFolder
                            )
                            SettingsDivider()
                            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                                OutlinedTextField(
                                    value = pcServerIp,
                                    onValueChange = onPcServerIpChange,
                                    label = { Text(stringResource(R.string.pc_lan_ip_label)) },
                                    leadingIcon = { Icon(Icons.Outlined.Computer, null, modifier = Modifier.size(20.dp)) },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(12.dp)
                                )
                            }
                            SettingsDivider()
                            val pcSyncReady = SyncManager.isValidPcSyncTarget(pcServerIp) && !savedFolderUriStr.isNullOrBlank()
                            var showHomeSyncBtn by remember(syncRestoreEpoch) { mutableStateOf(prefs.getBoolean("show_home_pc_sync_button", false)) }
                            LaunchedEffect(pcSyncReady) {
                                if (!pcSyncReady && showHomeSyncBtn) {
                                    showHomeSyncBtn = false
                                    prefs.edit().putBoolean("show_home_pc_sync_button", false).apply()
                                }
                            }
                            SettingToggleRow(
                                item = SettingToggleItem(
                                    icon = Icons.Outlined.Sync,
                                    iconTint = accent,
                                    title = stringResource(R.string.show_home_pc_sync_title),
                                    subtitle = stringResource(
                                        if (pcSyncReady) R.string.show_home_pc_sync_ready
                                        else R.string.show_home_pc_sync_need_setup
                                    ),
                                    checked = showHomeSyncBtn && pcSyncReady,
                                    enabled = pcSyncReady,
                                    onToggle = {
                                        showHomeSyncBtn = it
                                        prefs.edit().putBoolean("show_home_pc_sync_button", it).apply()
                                    }
                                )
                            )
                        }

                        // 2. 附近 Auralis 设备快传
                        SettingsSection(stringResource(R.string.settings_sub_nearby), Icons.Outlined.Wifi, accent) {
                            var receiveEnabled by remember(syncRestoreEpoch) { mutableStateOf(prefs.getBoolean("auralis_receive_enabled", true)) }
                            SettingToggleRow(
                                item = SettingToggleItem(
                                    icon = Icons.Outlined.Inbox,
                                    iconTint = accent,
                                    title = stringResource(R.string.accept_nearby_push_title),
                                    subtitle = if (receiveEnabled) stringResource(R.string.accept_nearby_push_subtitle_on) else stringResource(R.string.accept_nearby_push_subtitle_off),
                                    checked = receiveEnabled,
                                    onToggle = {
                                        receiveEnabled = it
                                        prefs.edit().putBoolean("auralis_receive_enabled", it).apply()
                                    }
                                )
                            )
                            SettingsDivider()
                            if (NfcSongShareManager.isNfcSupported(context)) {
                                var nfcAutoReceive by remember(syncRestoreEpoch) {
                                    mutableStateOf(prefs.getBoolean(NfcSongShareManager.KEY_AUTO_RECEIVE, true))
                                }
                                val activity = LocalActivity.current
                                SettingToggleRow(
                                    item = SettingToggleItem(
                                        icon = Icons.Filled.Nfc,
                                        iconTint = accent,
                                        title = stringResource(R.string.nfc_auto_receive_title),
                                        subtitle = stringResource(R.string.nfc_auto_receive_subtitle),
                                        checked = nfcAutoReceive,
                                        onToggle = {
                                            nfcAutoReceive = it
                                            prefs.edit().putBoolean(NfcSongShareManager.KEY_AUTO_RECEIVE, it).apply()
                                            NfcSongShareManager.syncForegroundPassiveReceive(activity)
                                        }
                                    )
                                )
                                SettingsDivider()
                            }
                            SettingsClickRow(
                                icon = Icons.Outlined.Wifi,
                                iconTint = mutedIcon,
                                title = stringResource(R.string.nearby_auralis_title),
                                subtitle = stringResource(R.string.nearby_auralis_subtitle),
                                onClick = onNearbyDevices
                            )
                            SettingsDivider()
                            SettingsClickRow(
                                icon = Icons.Outlined.CloudQueue,
                                iconTint = accent,
                                title = stringResource(R.string.network_sources_title),
                                subtitle = stringResource(R.string.network_sources_subtitle),
                                onClick = onNetworkSources
                            )
                        }

                        // 3. 网易云 Cookie
                        var customCookie by remember(syncRestoreEpoch) { mutableStateOf(prefs.getString("netease_custom_cookie", "") ?: "") }
                        SettingsSection(stringResource(R.string.netease_cookie_auth_title), Icons.Outlined.Key, accent) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                Text(
                                    stringResource(R.string.netease_cookie_auth_body),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(Modifier.height(12.dp))
                                OutlinedTextField(
                                    value = customCookie,
                                    onValueChange = {
                                        customCookie = it
                                        prefs.edit()
                                            .putString("netease_custom_cookie", it)
                                            .putLong("netease_cookie_updated_at", System.currentTimeMillis())
                                            .apply()
                                    },
                                    label = { Text(stringResource(R.string.custom_cookie_label)) },
                                    placeholder = { Text("MUSIC_U=xxx; __csrf=yyy...") },
                                    modifier = Modifier.fillMaxWidth(),
                                    singleLine = true,
                                    shape = RoundedCornerShape(12.dp)
                                )
                            }
                        }

                        // 4. Google Drive 云备份
                        SettingsSection(stringResource(R.string.settings_section_backup), Icons.Outlined.CloudDownload, accent) {
                            var driveAccount by remember { mutableStateOf(DriveSyncManager.getSignedInAccount(context)) }
                            var isWorking by remember { mutableStateOf(false) }
                            var lastBackupAt by remember { mutableStateOf(DriveSyncManager.lastBackupAt(context)) }
                            var showRestoreConfirm by remember { mutableStateOf(false) }
                            var autoBackupEnabled by remember { mutableStateOf(DriveSyncManager.isAutoBackupEnabled(context)) }
                            val sdf = remember { java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.getDefault()) }

                            val signInLauncher = rememberLauncherForActivityResult(
                                contract = ActivityResultContracts.StartActivityForResult()
                            ) { driveAccount = DriveSyncManager.getSignedInAccount(context) }

                            Column(modifier = Modifier.padding(20.dp)) {
                                Text(
                                    stringResource(R.string.drive_backup_subtitle),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(Modifier.height(14.dp))

                                if (driveAccount == null) {
                                    Button(
                                        onClick = { signInLauncher.launch(DriveSyncManager.buildSignInIntent(context)) },
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(12.dp)
                                    ) {
                                        Icon(Icons.Outlined.CloudDownload, null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Text(stringResource(R.string.action_sign_in_google))
                                    }
                                } else {
                                    Text(
                                        stringResource(R.string.signed_in_as, driveAccount?.email ?: driveAccount?.displayName ?: ""),
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        if (lastBackupAt > 0) stringResource(R.string.last_backup_at, sdf.format(java.util.Date(lastBackupAt)))
                                        else stringResource(R.string.never_backed_up),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Spacer(Modifier.height(12.dp))
                                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(stringResource(R.string.auto_backup_toggle_title), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                            Text(
                                                stringResource(R.string.auto_backup_toggle_subtitle),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        Switch(
                                            checked = autoBackupEnabled,
                                            onCheckedChange = { checked ->
                                                autoBackupEnabled = checked
                                                DriveSyncManager.setAutoBackupEnabled(context, checked)
                                                if (checked) DriveSyncManager.startWatchingForChanges(context)
                                            }
                                        )
                                    }
                                    Spacer(Modifier.height(12.dp))
                                    var passphraseSet by remember { mutableStateOf(BackupPassphraseStore.isSet(context)) }
                                    val needsPassphrase = remember(syncRestoreEpoch) {
                                        prefs.getBoolean(DriveSyncManager.KEY_COOKIE_NEEDS_PASSPHRASE, false)
                                    }
                                    var showPassphraseDialog by remember { mutableStateOf(false) }
                                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(stringResource(R.string.backup_passphrase_title), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                            Text(
                                                stringResource(
                                                    when {
                                                        needsPassphrase -> R.string.backup_passphrase_needed
                                                        passphraseSet -> R.string.backup_passphrase_on
                                                        else -> R.string.backup_passphrase_off
                                                    }
                                                ),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = if (needsPassphrase) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        TextButton(onClick = { showPassphraseDialog = true }) {
                                            Text(stringResource(if (passphraseSet) R.string.backup_passphrase_change else R.string.backup_passphrase_set))
                                        }
                                    }
                                    if (showPassphraseDialog) {
                                        BackupPassphraseDialog(
                                            isSet = passphraseSet,
                                            onDismiss = { showPassphraseDialog = false },
                                            onChanged = { passphraseSet = BackupPassphraseStore.isSet(context) }
                                        )
                                    }
                                    Spacer(Modifier.height(12.dp))
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                        FilledTonalButton(
                                            onClick = {
                                                isWorking = true
                                                scope.launch {
                                                    val error = DriveSyncManager.backup(context)
                                                    isWorking = false
                                                    if (error == null) {
                                                        lastBackupAt = DriveSyncManager.lastBackupAt(context)
                                                        Toast.makeText(context, context.getString(R.string.backup_success), Toast.LENGTH_SHORT).show()
                                                    } else {
                                                        Toast.makeText(context, error, Toast.LENGTH_SHORT).show()
                                                    }
                                                }
                                            },
                                            enabled = !isWorking,
                                            modifier = Modifier.weight(1f),
                                            shape = RoundedCornerShape(12.dp),
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                                        ) {
                                            Text(
                                                if (isWorking) stringResource(R.string.backup_in_progress) else stringResource(R.string.action_backup_now),
                                                maxLines = 1,
                                                softWrap = false,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        OutlinedButton(
                                            onClick = { showRestoreConfirm = true },
                                            enabled = !isWorking,
                                            modifier = Modifier.weight(1f),
                                            shape = RoundedCornerShape(12.dp),
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                                        ) {
                                            Text(
                                                stringResource(R.string.action_restore_backup),
                                                maxLines = 1,
                                                softWrap = false,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    Spacer(Modifier.height(8.dp))
                                    TextButton(onClick = { DriveSyncManager.signOut(context) { driveAccount = null } }) {
                                        Text(stringResource(R.string.action_sign_out), color = MaterialTheme.colorScheme.error)
                                    }
                                }
                            }

                            if (showRestoreConfirm) {
                                AlertDialog(
                                    onDismissRequest = { showRestoreConfirm = false },
                                    shape = RoundedCornerShape(24.dp),
                                    containerColor = rememberGlassSurfaceStyle(strong = true).fill,
                                    tonalElevation = 0.dp,
                                    title = { Text(stringResource(R.string.confirm_restore_title)) },
                                    text = { Text(stringResource(R.string.confirm_restore_body)) },
                                    confirmButton = {
                                        ApplyDialogBlur()
                                        TextButton(onClick = {
                                            showRestoreConfirm = false
                                            isWorking = true
                                            scope.launch {
                                                val error = DriveSyncManager.restore(context)
                                                isWorking = false
                                                if (error == null) {
                                                    lastBackupAt = DriveSyncManager.lastBackupAt(context)
                                                }
                                                Toast.makeText(
                                                    context,
                                                    error ?: context.getString(R.string.restore_success),
                                                    Toast.LENGTH_LONG
                                                ).show()
                                            }
                                        }) { Text(stringResource(R.string.action_restore_backup)) }
                                    },
                                    dismissButton = {
                                        TextButton(onClick = { showRestoreConfirm = false }) { Text(stringResource(R.string.action_cancel), maxLines = 1, softWrap = false) }
                                    }
                                )
                            }

                            SettingsDivider()

                            // ── 本地离线备份导出 / 导入 ──
                            val localExportLauncher = rememberLauncherForActivityResult(
                                ActivityResultContracts.CreateDocument("application/json")
                            ) { uri ->
                                if (uri == null) return@rememberLauncherForActivityResult
                                scope.launch {
                                    try {
                                        val json = DriveSyncManager.exportBackupJson(context)
                                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                            context.contentResolver.openOutputStream(uri)?.use { out ->
                                                out.write(json.toByteArray(Charsets.UTF_8))
                                            }
                                        }
                                        Toast.makeText(context, context.getString(R.string.local_backup_exported), Toast.LENGTH_SHORT).show()
                                    } catch (e: Exception) {
                                        Toast.makeText(context, context.getString(R.string.local_backup_export_failed, e.message ?: ""), Toast.LENGTH_LONG).show()
                                    }
                                }
                            }
                            val localImportLauncher = rememberLauncherForActivityResult(
                                ActivityResultContracts.OpenDocument()
                            ) { uri ->
                                if (uri == null) return@rememberLauncherForActivityResult
                                scope.launch {
                                    try {
                                        val json = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                            context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
                                        }
                                        val err = DriveSyncManager.importBackupJson(context, json)
                                        if (err == null) {
                                            lastBackupAt = DriveSyncManager.lastBackupAt(context)
                                            Toast.makeText(context, context.getString(R.string.local_backup_imported), Toast.LENGTH_LONG).show()
                                        } else {
                                            Toast.makeText(context, context.getString(R.string.local_backup_import_failed, err), Toast.LENGTH_LONG).show()
                                        }
                                    } catch (e: Exception) {
                                        Toast.makeText(context, context.getString(R.string.local_backup_import_failed, e.message ?: ""), Toast.LENGTH_LONG).show()
                                    }
                                }
                            }
                            Column(modifier = Modifier.padding(20.dp)) {
                                Text(stringResource(R.string.local_backup_title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    stringResource(R.string.local_backup_subtitle),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(Modifier.height(12.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                    FilledTonalButton(
                                        onClick = {
                                            val tag = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US).format(java.util.Date())
                                            localExportLauncher.launch("auralis_backup_$tag.json")
                                        },
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(12.dp),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                                    ) {
                                        Text(stringResource(R.string.action_export_local_backup), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                                    }
                                    OutlinedButton(
                                        onClick = { localImportLauncher.launch(arrayOf("application/json", "*/*")) },
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(12.dp),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                                    ) {
                                        Text(stringResource(R.string.action_import_local_backup), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }

                        // 5. ListenBrainz 听歌记录同步
                        var scrobbleOn by remember(syncRestoreEpoch) { mutableStateOf(prefs.getBoolean(ScrobbleManager.KEY_ENABLED, false)) }
                        var scrobbleToken by remember(syncRestoreEpoch) { mutableStateOf(prefs.getString(ScrobbleManager.KEY_TOKEN, "") ?: "") }
                        SettingsSection(stringResource(R.string.scrobble_section_title), Icons.Outlined.History, accent) {
                            SettingToggleRow(
                                item = SettingToggleItem(
                                    icon = Icons.Outlined.CloudUpload,
                                    iconTint = accent,
                                    title = stringResource(R.string.scrobble_enable_title),
                                    subtitle = stringResource(R.string.scrobble_enable_subtitle),
                                    checked = scrobbleOn,
                                    onToggle = {
                                        scrobbleOn = it
                                        prefs.edit().putBoolean(ScrobbleManager.KEY_ENABLED, it).apply()
                                    }
                                )
                            )
                            AnimatedVisibility(visible = scrobbleOn, enter = expandVertically(tween(200)), exit = shrinkVertically(tween(200))) {
                                Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                                    OutlinedTextField(
                                        value = scrobbleToken,
                                        onValueChange = {
                                            scrobbleToken = it
                                            prefs.edit().putString(ScrobbleManager.KEY_TOKEN, it).apply()
                                        },
                                        label = { Text(stringResource(R.string.scrobble_token_label)) },
                                        singleLine = true,
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

// ── 子组件 ────────────────────────────────────────────────────────────────────

@Composable
fun ThemePickerGrid(context: Context) {
    val currentPreset by ThemeManager.preset.collectAsState()
    val artworkPrimary by ThemeManager.artworkPrimary.collectAsState()
    val customHue by ThemeManager.customHue.collectAsState()

    val presets = buildList {
        add(Triple(AuralisPreset.DYNAMIC, artworkPrimary, stringResource(R.string.theme_dynamic_cover)))
        if (ThemeManager.isMaterialYouSupported()) {
            val materialYouAccent = ThemeManager.buildScheme(AuralisPreset.MATERIAL_YOU, artworkPrimary, customHue, context).primary
            add(Triple(AuralisPreset.MATERIAL_YOU, materialYouAccent, stringResource(R.string.theme_material_you)))
        }
        add(Triple(AuralisPreset.OBSIDIAN, Color(0xFFE2E2E2), stringResource(R.string.theme_obsidian)))
        add(Triple(AuralisPreset.MIDNIGHT, Color(0xFF7EB8F7), stringResource(R.string.theme_midnight)))
        add(Triple(AuralisPreset.AMBER, Color(0xFFFFB74D), stringResource(R.string.theme_amber)))
        add(Triple(AuralisPreset.ROSE, Color(0xFFF48FB1), stringResource(R.string.theme_rose)))
        add(Triple(AuralisPreset.AURORA, Color(0xFF69F0AE), stringResource(R.string.theme_aurora)))
        add(Triple(AuralisPreset.VIOLET, Color(0xFFCE93D8), stringResource(R.string.theme_violet)))
        add(Triple(AuralisPreset.SOLAR, Color(0xFFFFF176), stringResource(R.string.theme_solar)))
    }

    Row(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
    ) {
        presets.forEach { (preset, color, subtitle) ->
            ThemePresetCard(
                preset = preset,
                accentColor = color,
                subtitle = subtitle,
                artworkPrimary = artworkPrimary,
                customHue = customHue,
                previewContext = context,
                isSelected = currentPreset == preset,
                onSelect = { ThemeManager.setPreset(preset, context) },
                modifier = Modifier.width(138.dp)
            )
        }
    }
}

@Composable
private fun backgroundModeDisplayName(mode: BackgroundMode): String = when (mode) {
    BackgroundMode.FLUID_AURORA -> stringResource(R.string.bgmode_fluid_aurora)
    BackgroundMode.HORIZON      -> stringResource(R.string.bgmode_horizon)
    BackgroundMode.STARDUST     -> stringResource(R.string.bgmode_stardust)
    BackgroundMode.OLED_MINIMAL -> stringResource(R.string.bgmode_oled_minimal)
}

@Composable
private fun presetDisplayName(preset: AuralisPreset): String = when (preset) {
    AuralisPreset.DYNAMIC      -> stringResource(R.string.preset_name_dynamic)
    AuralisPreset.MATERIAL_YOU -> stringResource(R.string.preset_name_material_you)
    AuralisPreset.OBSIDIAN     -> stringResource(R.string.preset_name_obsidian)
    AuralisPreset.MIDNIGHT     -> stringResource(R.string.preset_name_midnight)
    AuralisPreset.AMBER        -> stringResource(R.string.preset_name_amber)
    AuralisPreset.ROSE         -> stringResource(R.string.preset_name_rose)
    AuralisPreset.JADE         -> stringResource(R.string.preset_name_jade)
    AuralisPreset.AURORA       -> stringResource(R.string.preset_name_aurora)
    AuralisPreset.VIOLET       -> stringResource(R.string.preset_name_violet)
    AuralisPreset.SOLAR        -> stringResource(R.string.preset_name_solar)
    AuralisPreset.CUSTOM       -> stringResource(R.string.preset_name_custom)
}

@Composable
private fun ThemePresetCard(
    preset: AuralisPreset,
    accentColor: Color,
    subtitle: String,
    artworkPrimary: Color,
    customHue: Float,
    isSelected: Boolean,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier,
    previewContext: Context? = null
) {
    val borderColor by animateColorAsState(
        targetValue = if (isSelected) accentColor else MaterialTheme.colorScheme.outline.copy(alpha = 0.3f),
        label = "border"
    )
    val bgColor by animateColorAsState(
        targetValue = if (isSelected) accentColor.copy(alpha = 0.08f) else Color.Transparent,
        label = "bg"
    )

    Surface(
        onClick = onSelect,
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = bgColor,
        border = BorderStroke(width = if (isSelected) 1.5.dp else 0.6.dp, color = borderColor)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(modifier = Modifier.size(22.dp).clip(CircleShape).background(accentColor))
                val bgPreview = ThemeManager.buildScheme(preset, artworkPrimary, customHue, previewContext).background
                Box(modifier = Modifier.weight(1f).height(22.dp).clip(RoundedCornerShape(4.dp)).background(bgPreview))
                if (isSelected) { Icon(Icons.Default.Check, null, modifier = Modifier.size(16.dp), tint = accentColor) }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                presetDisplayName(preset),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                color = if (isSelected) accentColor else MaterialTheme.colorScheme.onSurface,
                maxLines = 1
            )
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                maxLines = 1
            )
        }
    }
}

@Composable
private fun SettingsSection(title: String, icon: ImageVector, iconTint: Color, content: @Composable ColumnScope.() -> Unit) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 4.dp, bottom = 8.dp)) {
            Box(
                modifier = Modifier.size(28.dp).clip(CircleShape).background(iconTint.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center
            ) { Icon(icon, null, tint = iconTint, modifier = Modifier.size(16.dp)) }
            Spacer(Modifier.width(8.dp))
            Text(title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)),
            modifier = Modifier.fillMaxWidth()
        ) { Column(content = content) }
    }
}

@Composable
private fun SettingToggleRow(item: SettingToggleItem) {
    val primary = MaterialTheme.colorScheme.primary
    val targetTint = if (item.enabled && item.checked) primary
    else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (item.enabled) 0.72f else 0.35f)
    val iconTint by animateColorAsState(targetTint, tween(220), label = "iconTint")

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = item.enabled) { item.onToggle(!item.checked) }
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(item.icon, null, tint = iconTint, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                item.title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = if (item.enabled) Color.Unspecified else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f)
            )
            Text(
                item.subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (item.enabled) 1f else 0.4f),
                lineHeight = 16.sp
            )
        }
        Spacer(Modifier.width(8.dp))
        Switch(
            checked = item.checked,
            onCheckedChange = { item.onToggle(it) },
            enabled = item.enabled,
            colors = SwitchDefaults.colors(
                checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                checkedTrackColor = primary,
                checkedBorderColor = primary,
                uncheckedThumbColor = MaterialTheme.colorScheme.outline,
                uncheckedTrackColor = MaterialTheme.colorScheme.surfaceVariant,
                uncheckedBorderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
            )
        )
    }
}

@Composable
private fun SettingsClickRow(icon: ImageVector, iconTint: Color, title: String, subtitle: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = iconTint, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
        Icon(Icons.Default.ChevronRight, null, tint = MaterialTheme.colorScheme.outline, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun SettingsDivider() {
    HorizontalDivider(modifier = Modifier.padding(start = 52.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
}
