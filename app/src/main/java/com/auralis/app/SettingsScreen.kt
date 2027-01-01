package com.auralis.app

import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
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
    val playerToolsConfig by PlayerToolsPrefs.observe(context).collectAsState()
    val artworkPalette by ThemeManager.artworkPalette.collectAsState()
    val isTabletSmallestWidth = LocalConfiguration.current.smallestScreenWidthDp >= 600

    val accent = MaterialTheme.colorScheme.primary
    val mutedIcon = MaterialTheme.colorScheme.onSurfaceVariant

    val currentLang by LocalizationManager.language.collectAsState()
    var showLanguageDialog by remember { mutableStateOf(false) }
    var isDraggingTabOrder by remember { mutableStateOf(false) }
    val settingsOverlayBackdropLayer = androidx.compose.ui.graphics.rememberGraphicsLayer()
    val settingsOverlayBackdropState = remember(settingsOverlayBackdropLayer) { AuralisBackdropState(settingsOverlayBackdropLayer) }
    val langBlurRadius by animateFloatAsState(
        targetValue = if (showLanguageDialog) 26f else 0f,
        animationSpec = tween(240, easing = FastOutSlowInEasing),
        label = "settingsLangBlur"
    )
    val langBackdropScale by animateFloatAsState(
        targetValue = if (showLanguageDialog) 0.985f else 1f,
        animationSpec = tween(220, easing = FastOutSlowInEasing),
        label = "settingsLangScale"
    )

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isTwoPane = maxWidth >= 820.dp && maxWidth > maxHeight
        val activeDetailPage = if (currentPage == SettingsPage.HUB) SettingsPage.AUDIO else currentPage
        BackHandler(enabled = !isTwoPane && currentPage != SettingsPage.HUB) { currentPage = SettingsPage.HUB }

        val effectiveTitlePage = if (isTwoPane) activeDetailPage else currentPage
        val pageTitle = if (isTwoPane) {
            stringResource(R.string.settings_title)
        } else when (currentPage) {
            SettingsPage.HUB -> stringResource(R.string.settings_title)
            SettingsPage.AUDIO -> stringResource(R.string.settings_section_audio_quality)
            SettingsPage.APPEARANCE -> stringResource(R.string.settings_section_appearance)
            SettingsPage.TABS -> stringResource(R.string.settings_nav_and_bar_title)
            SettingsPage.LYRICS -> stringResource(R.string.settings_section_lyrics)
            SettingsPage.LIBRARY -> stringResource(R.string.settings_section_library)
            SettingsPage.CONNECTIVITY -> stringResource(R.string.settings_section_connectivity)
        }
        val pageSubtitle = when (effectiveTitlePage) {
            SettingsPage.HUB -> stringResource(R.string.settings_subtitle)
            SettingsPage.AUDIO -> stringResource(R.string.settings_hub_audio_sub)
            SettingsPage.APPEARANCE -> "${presetDisplayName(currentPreset)} · ${backgroundModeDisplayName(bgMode)}"
            SettingsPage.TABS -> stringResource(R.string.settings_hub_tabs_sub)
            SettingsPage.LYRICS -> stringResource(R.string.settings_hub_lyrics_sub)
            SettingsPage.LIBRARY -> stringResource(R.string.settings_hub_library_sub)
            SettingsPage.CONNECTIVITY -> stringResource(R.string.settings_hub_connectivity_sub)
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = langBackdropScale
                    scaleY = langBackdropScale
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && langBlurRadius > 0.5f) {
                        renderEffect = android.graphics.RenderEffect.createBlurEffect(
                            langBlurRadius, langBlurRadius, android.graphics.Shader.TileMode.CLAMP
                        ).asComposeRenderEffect()
                    }
                }
                .auralisBackdropSource(settingsOverlayBackdropState)
        ) {
        HomeAmbientBackground(
            palette = if (currentPreset == AuralisPreset.DYNAMIC) artworkPalette else null
        )

        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                SettingsHeroTopBar(
                    onBack = {
                        if (isTwoPane || currentPage == SettingsPage.HUB) onBack() else currentPage = SettingsPage.HUB
                    },
                    title = pageTitle,
                    subtitle = pageSubtitle
                )
            }
        ) { padding ->
            val renderHub: @Composable ColumnScope.(SettingsPage?) -> Unit = { selectedPage ->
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
                val engineHighlight = selectedPage == SettingsPage.AUDIO
                AuralisGroupCard(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    onClick = { currentPage = SettingsPage.AUDIO }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(
                                if (engineHighlight) Modifier.background(accent.copy(alpha = 0.12f)) else Modifier
                            )
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(accent.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                if (enableBitPerfect || bitPerfectActive) Icons.Outlined.SettingsInputHdmi
                                else if (enableOffload) Icons.Outlined.Memory
                                else Icons.Outlined.GraphicEq,
                                null,
                                tint = accent,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                        Spacer(Modifier.width(12.dp))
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
                                    shape = CircleShape,
                                    color = accent.copy(alpha = 0.18f)
                                ) {
                                    Text(
                                        engineBadgeTitle,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = accent,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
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
                        Icon(Icons.Default.ChevronRight, null, tint = accent.copy(alpha = 0.78f), modifier = Modifier.size(20.dp))
                    }
                }

                // ── 一 外观、导航与歌词 ──
                val visibleTabNames = homeTabConfig.visible.take(3).joinToString(" · ") {
                    context.getString(it.titleRes)
                }
                SettingsSection(stringResource(R.string.settings_group_experience), Icons.Outlined.Tune, accent) {
                    SettingsClickRow(
                        icon = Icons.Outlined.Palette,
                        iconTint = if (selectedPage == SettingsPage.APPEARANCE) accent else mutedIcon,
                        title = stringResource(R.string.settings_section_appearance),
                        subtitle = "${presetDisplayName(currentPreset)} · ${backgroundModeDisplayName(bgMode)}",
                        selected = selectedPage == SettingsPage.APPEARANCE,
                        onClick = { currentPage = SettingsPage.APPEARANCE }
                    )
                    SettingsDivider()
                    SettingsClickRow(
                        icon = Icons.Outlined.ViewCarousel,
                        iconTint = if (selectedPage == SettingsPage.TABS) accent else mutedIcon,
                        title = stringResource(R.string.settings_nav_and_bar_title),
                        subtitle = visibleTabNames,
                        selected = selectedPage == SettingsPage.TABS,
                        onClick = { currentPage = SettingsPage.TABS }
                    )
                    SettingsDivider()
                    SettingsClickRow(
                        icon = Icons.Outlined.Lyrics,
                        iconTint = if (selectedPage == SettingsPage.LYRICS) accent else mutedIcon,
                        title = stringResource(R.string.settings_section_lyrics),
                        subtitle = stringResource(
                            if (enableOnlineLyrics) R.string.settings_pill_lyrics_on else R.string.settings_pill_lyrics_off
                        ),
                        selected = selectedPage == SettingsPage.LYRICS,
                        onClick = { currentPage = SettingsPage.LYRICS }
                    )
                }

                // ── 二 曲库与多端 ──
                SettingsSection(stringResource(R.string.settings_group_media_sync), Icons.Outlined.LibraryMusic, accent) {
                    SettingsClickRow(
                        icon = Icons.Outlined.FolderOpen,
                        iconTint = if (selectedPage == SettingsPage.LIBRARY) accent else mutedIcon,
                        title = stringResource(R.string.settings_section_library),
                        subtitle = if (allowedFolders.isEmpty()) stringResource(R.string.scan_all_music_label)
                        else stringResource(R.string.settings_hub_library_sub),
                        selected = selectedPage == SettingsPage.LIBRARY,
                        onClick = { currentPage = SettingsPage.LIBRARY }
                    )
                    SettingsDivider()
                    SettingsClickRow(
                        icon = Icons.Outlined.Wifi,
                        iconTint = if (selectedPage == SettingsPage.CONNECTIVITY) accent else mutedIcon,
                        title = stringResource(R.string.settings_section_connectivity),
                        subtitle = stringResource(R.string.settings_hub_connectivity_sub),
                        selected = selectedPage == SettingsPage.CONNECTIVITY,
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
                    SettingsClickRow(
                        icon = Icons.Outlined.Language,
                        iconTint = mutedIcon,
                        title = stringResource(R.string.language_label),
                        subtitle = stringResource(currentLang.labelRes),
                        onClick = { showLanguageDialog = true }
                    )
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

            val renderDetailPage: @Composable ColumnScope.(SettingsPage) -> Unit = { page ->
                when (page) {
                    SettingsPage.HUB -> renderHub(null)

                    SettingsPage.AUDIO -> {
                        // 1. 独占与输出
                        SettingsSection(stringResource(R.string.settings_audio_card_direct), Icons.Outlined.Headphones, accent) {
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
                            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 13.dp)) {
                                var dsdModePref by remember(syncRestoreEpoch) { mutableStateOf(prefs.getString("dsd_output_mode", "auto") ?: "auto") }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(
                                        modifier = Modifier
                                            .size(30.dp)
                                            .clip(RoundedCornerShape(9.dp))
                                            .background(accent.copy(alpha = 0.08f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(Icons.Outlined.GraphicEq, null, tint = accent, modifier = Modifier.size(17.dp))
                                    }
                                    Spacer(Modifier.width(10.dp))
                                    Column {
                                        Text(stringResource(R.string.dsd_output_mode_title), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                                        Text(stringResource(R.string.dsd_output_mode_subtitle), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.80f))
                                    }
                                }
                                Spacer(Modifier.height(10.dp))
                                Row(modifier = Modifier.padding(start = 40.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    listOf(
                                        "auto" to stringResource(R.string.dsd_mode_auto),
                                        "pcm" to stringResource(R.string.dsd_mode_pcm),
                                        "dop" to stringResource(R.string.dsd_mode_dop)
                                    ).forEach { (key, label) ->
                                        AuralisChip(
                                            label = label,
                                            selected = dsdModePref == key,
                                            onClick = {
                                                dsdModePref = key
                                                prefs.edit().putString("dsd_output_mode", key).apply()
                                                PlaybackService.instance?.applyDsdOutputMode(key)
                                            }
                                        )
                                    }
                                }
                            }
                            SettingsDivider()
                            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 13.dp)) {
                                var pcmPrecPref by remember(syncRestoreEpoch) { mutableStateOf(prefs.getString("pcm_output_precision", "safe16") ?: "safe16") }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(
                                        modifier = Modifier
                                            .size(30.dp)
                                            .clip(RoundedCornerShape(9.dp))
                                            .background(accent.copy(alpha = 0.08f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(Icons.Outlined.HighQuality, null, tint = accent, modifier = Modifier.size(17.dp))
                                    }
                                    Spacer(Modifier.width(10.dp))
                                    Column {
                                        Text(stringResource(R.string.pcm_precision_title), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                                        Text(stringResource(R.string.pcm_precision_subtitle), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.80f))
                                    }
                                }
                                Spacer(Modifier.height(10.dp))
                                Row(modifier = Modifier.padding(start = 40.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    listOf(
                                        "safe16" to stringResource(R.string.pcm_precision_safe16),
                                        "auto" to stringResource(R.string.pcm_precision_auto),
                                        "float32" to stringResource(R.string.pcm_precision_float32)
                                    ).forEach { (key, label) ->
                                        AuralisChip(
                                            label = label,
                                            selected = pcmPrecPref == key,
                                            onClick = {
                                                pcmPrecPref = key
                                                prefs.edit().putString("pcm_output_precision", key).apply()
                                                PlaybackService.instance?.applyPcmOutputPrecision(key)
                                            }
                                        )
                                    }
                                }
                            }
                            SettingsDivider()
                            run {
                                var diagExpanded by remember { mutableStateOf(false) }
                                var diagTick by remember { mutableIntStateOf(0) }
                                val dsdInfo by PlaybackService.dsdRenderInfo.collectAsState()
                                val offloadHw by PlaybackService.offloadHardwareActive.collectAsState()
                                val liveSink by PlaybackService.audioSinkState.collectAsState()
                                val diag = remember(diagTick, bitPerfectActive, enableOffload, dsdInfo, offloadHw, liveSink) {
                                    PlaybackService.instance?.inspectOutputDiagnostics()
                                        ?: PlaybackService.OutputDiagnostics(
                                            outputDeviceTypeLabel = "Speaker",
                                            bitPerfectApiSupported = Build.VERSION.SDK_INT >= 34,
                                            offloadRequested = enableOffload,
                                            offloadHardwareActive = offloadHw
                                        )
                                }
                                Column {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { diagExpanded = !diagExpanded }
                                            .padding(horizontal = 16.dp, vertical = 13.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(30.dp)
                                                .clip(RoundedCornerShape(9.dp))
                                                .background(accent.copy(alpha = 0.08f)),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(Icons.Outlined.Tune, null, tint = accent, modifier = Modifier.size(17.dp))
                                        }
                                        Spacer(Modifier.width(10.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(stringResource(R.string.audio_diag_title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                            Text(
                                                "${diag.outputDeviceName.ifBlank { diag.outputDeviceTypeLabel }} · ${diag.supportedRatesSummary}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        Icon(
                                            if (diagExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                            null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                    AnimatedVisibility(
                                        visible = diagExpanded,
                                        enter = expandVertically(tween(200)) + fadeIn(tween(180)),
                                        exit = shrinkVertically(tween(180)) + fadeOut(tween(140))
                                    ) {
                                        Column(modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp)) {
                                            Row(
                                                horizontalArrangement = Arrangement.End,
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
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
                                            Surface(
                                                shape = RoundedCornerShape(14.dp),
                                                color = Color.Black.copy(alpha = 0.24f),
                                                border = BorderStroke(0.5.dp, Color.White.copy(alpha = 0.10f)),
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
                                                            color = Color(0xFFFF5A26),
                                                            fontWeight = FontWeight.Medium
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // 2. 响度与设备
                        SettingsSection(stringResource(R.string.settings_audio_card_loudness), Icons.Outlined.Headset, accent) {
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
                                Column(modifier = Modifier.padding(start = 56.dp, end = 16.dp, bottom = 12.dp)) {
                                    var rgMode by remember(syncRestoreEpoch) { mutableStateOf(prefs.getString("replay_gain_mode", "track") ?: "track") }
                                    Text(stringResource(R.string.replaygain_mode_label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Spacer(Modifier.height(6.dp))
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        listOf(
                                            "track" to stringResource(R.string.replaygain_mode_track),
                                            "album" to stringResource(R.string.replaygain_mode_album)
                                        ).forEach { (key, label) ->
                                            AuralisChip(
                                                label = label,
                                                selected = rgMode == key,
                                                onClick = { rgMode = key; prefs.edit().putString("replay_gain_mode", key).apply() }
                                            )
                                        }
                                    }
                                }
                            }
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
                            SettingsDivider()
                            var microFadeOn by remember(syncRestoreEpoch) { mutableStateOf(DeviceEqProfileStore.isMicroFadeEnabled(context)) }
                            SettingToggleRow(
                                item = SettingToggleItem(
                                    icon = Icons.Outlined.GraphicEq,
                                    iconTint = accent,
                                    title = stringResource(R.string.micro_fade_title),
                                    subtitle = stringResource(R.string.micro_fade_subtitle),
                                    checked = microFadeOn,
                                    onToggle = {
                                        microFadeOn = it
                                        DeviceEqProfileStore.setMicroFadeEnabled(context, it)
                                    }
                                )
                            )
                            SettingsDivider()
                            var volMemOn by remember(syncRestoreEpoch) { mutableStateOf(DeviceEqProfileStore.isVolumeMemoryEnabled(context)) }
                            SettingToggleRow(
                                item = SettingToggleItem(
                                    icon = Icons.Outlined.VolumeUp,
                                    iconTint = accent,
                                    title = stringResource(R.string.device_volume_memory_title),
                                    subtitle = stringResource(R.string.device_volume_memory_subtitle),
                                    checked = volMemOn,
                                    onToggle = {
                                        volMemOn = it
                                        DeviceEqProfileStore.setVolumeMemoryEnabled(context, it)
                                    }
                                )
                            )
                            SettingsDivider()
                            var autoResumeOn by remember(syncRestoreEpoch) { mutableStateOf(DeviceEqProfileStore.isAutoResumeOnConnectEnabled(context)) }
                            SettingToggleRow(
                                item = SettingToggleItem(
                                    icon = Icons.Outlined.PlayCircleOutline,
                                    iconTint = accent,
                                    title = stringResource(R.string.auto_resume_connect_title),
                                    subtitle = stringResource(R.string.auto_resume_connect_subtitle),
                                    checked = autoResumeOn,
                                    onToggle = {
                                        autoResumeOn = it
                                        DeviceEqProfileStore.setAutoResumeOnConnectEnabled(context, it)
                                    }
                                )
                            )
                        }

                        // 3. 无缝与淡入淡出
                        SettingsSection(stringResource(R.string.settings_audio_card_transitions), Icons.Outlined.CompareArrows, accent) {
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
                            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 13.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        val cfTint = if (crossfadeSecs > 0f && !gaplessOn) accent else mutedIcon
                                        Box(
                                            modifier = Modifier
                                                .size(30.dp)
                                                .clip(RoundedCornerShape(9.dp))
                                                .background(cfTint.copy(alpha = if (crossfadeSecs > 0f && !gaplessOn) 0.16f else 0.08f)),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(Icons.Outlined.CompareArrows, null, tint = cfTint, modifier = Modifier.size(17.dp))
                                        }
                                        Spacer(Modifier.width(10.dp))
                                        Text(stringResource(R.string.crossfade_title), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                                    }
                                    Text(if (crossfadeSecs > 0 && !gaplessOn) "${crossfadeSecs.toInt()}s" else stringResource(R.string.state_off), style = MaterialTheme.typography.bodySmall, color = accent, fontWeight = FontWeight.Bold)
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(stringResource(R.string.crossfade_subtitle), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.80f), modifier = Modifier.padding(start = 40.dp))
                                AuralisSlider(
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
                                    modifier = Modifier.fillMaxWidth().padding(start = 40.dp)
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
                            AnimatedVisibility(visible = smartCutOn && !gaplessOn, enter = expandVertically(tween(200)), exit = shrinkVertically(tween(200))) {
                                Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                                    var thresholdSel by remember(syncRestoreEpoch) { mutableFloatStateOf(prefs.getFloat("smart_cut_threshold_db", -60f)) }
                                    Text(stringResource(R.string.smart_cut_threshold_label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Spacer(Modifier.height(6.dp))
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        listOf(-50f, -60f, -70f).forEach { db ->
                                            AuralisChip(
                                                label = "${db.toInt()} dB",
                                                selected = thresholdSel == db,
                                                onClick = { thresholdSel = db; prefs.edit().putFloat("smart_cut_threshold_db", db).apply() }
                                            )
                                        }
                                    }
                                    Spacer(Modifier.height(10.dp))
                                    var minSilenceSel by remember(syncRestoreEpoch) { mutableIntStateOf(prefs.getInt("smart_cut_min_silence_ms", 1500)) }
                                    Text(stringResource(R.string.smart_cut_min_silence_label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Spacer(Modifier.height(6.dp))
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        listOf(1000, 1500, 3000).forEach { ms ->
                                            AuralisChip(
                                                label = "${ms / 1000.0}s",
                                                selected = minSilenceSel == ms,
                                                onClick = { minSilenceSel = ms; prefs.edit().putInt("smart_cut_min_silence_ms", ms).apply() }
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
                                        AuralisChip(
                                            label = backgroundModeDisplayName(mode),
                                            selected = bgMode == mode,
                                            onClick = { bgMode = mode; prefs.edit().putString("bg_mode", mode.name).apply() }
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
                                        AuralisSlider(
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
                                        AuralisChip(
                                            label = label,
                                            selected = coverStyleSel == key,
                                            onClick = { coverStyleSel = key; prefs.edit().putString("cover_style", key).apply() }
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
                                        AuralisSwitch(
                                            checked = vinylTouchScrub,
                                            onCheckedChange = { checked ->
                                                vinylTouchScrub = checked
                                                prefs.edit().putBoolean("vinyl_touch_scrub", checked).apply()
                                            }
                                        )
                                    }
                                }

                                if (isTabletSmallestWidth) {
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
                                            AuralisChip(
                                                label = label,
                                                selected = tabletPanelSel == key,
                                                onClick = { tabletPanelSel = key; prefs.edit().putString("tablet_side_panel", key).apply() }
                                            )
                                        }
                                    }
                                }
                            }
                            SettingsDivider()
                            var progressStyle by remember(syncRestoreEpoch) {
                                val legacy = prefs.getBoolean("rhythm_bar_enabled", true)
                                mutableStateOf(prefs.getString("progress_bar_style", if (legacy) "rhythm" else "classic") ?: "rhythm")
                            }
                            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
                                Text(
                                    stringResource(R.string.progress_style_label),
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.Medium
                                )
                                Spacer(Modifier.height(8.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    listOf(
                                        "waveform" to stringResource(R.string.progress_style_waveform),
                                        "rhythm" to stringResource(R.string.progress_style_rhythm),
                                        "classic" to stringResource(R.string.progress_style_classic)
                                    ).forEach { (key, label) ->
                                        AuralisChip(
                                            label = label,
                                            selected = progressStyle == key,
                                            onClick = {
                                                progressStyle = key
                                                prefs.edit()
                                                    .putString("progress_bar_style", key)
                                                    .putBoolean("rhythm_bar_enabled", key != "classic")
                                                    .apply()
                                            }
                                        )
                                    }
                                }
                            }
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
                                    .padding(horizontal = 16.dp, vertical = 13.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(30.dp)
                                        .clip(RoundedCornerShape(9.dp))
                                        .background(mutedIcon.copy(alpha = 0.08f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(Icons.Outlined.HelpOutline, null, tint = mutedIcon, modifier = Modifier.size(17.dp))
                                }
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    stringResource(if (tutorialReset) R.string.tutorial_reset_done else R.string.tutorial_reset),
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = if (tutorialReset) accent else MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }

                    SettingsPage.TABS -> {
                        var activeLayoutSubTab by rememberSaveable { mutableIntStateOf(0) } // 0 = Home Tabs, 1 = Player Bottom Bar
                        AuralisSegmentedTabs(
                            items = listOf(
                                stringResource(R.string.settings_tab_home_bar),
                                stringResource(R.string.settings_tab_player_bar)
                            ),
                            selectedIndex = activeLayoutSubTab,
                            onSelect = {
                                isDraggingTabOrder = false
                                activeLayoutSubTab = it
                            }
                        )

                        val density = LocalDensity.current
                        val haptic = LocalHapticFeedback.current
                        val defaultRowHeightPx = with(density) { 64.dp.toPx() }
                        DisposableEffect(Unit) {
                            onDispose { isDraggingTabOrder = false }
                        }

                        if (activeLayoutSubTab == 0) {
                            AuralisGroupCard(
                                shape = RoundedCornerShape(18.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            text = stringResource(R.string.settings_hub_tabs_sub),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Text(
                                            text = stringResource(R.string.tabs_drag_hint),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = accent.copy(alpha = 0.85f)
                                        )
                                    }
                                    AuralisActionButton(
                                        text = stringResource(R.string.tabs_reset_default),
                                        style = AuralisButtonStyle.TONAL,
                                        pill = true,
                                        height = 34.dp,
                                        contentPadding = PaddingValues(horizontal = 12.dp),
                                        onClick = { HomeTabPrefs.resetDefault(context) }
                                    )
                                }
                            }

                            var measuredRowHeightPx by remember { mutableFloatStateOf(defaultRowHeightPx) }
                            var localOrder by remember { mutableStateOf(homeTabConfig.order) }
                            var draggingTabId by remember { mutableStateOf<HomeTabId?>(null) }
                            var dragOffsetY by remember { mutableFloatStateOf(0f) }
                            LaunchedEffect(homeTabConfig.order) {
                                if (draggingTabId == null) {
                                    localOrder = homeTabConfig.order
                                }
                            }

                            SettingsSection(stringResource(R.string.settings_tab_home_bar), Icons.Outlined.ViewCarousel, accent) {
                                localOrder.forEachIndexed { idx, tabId ->
                                    key(tabId) {
                                        if (idx > 0) SettingsDivider()
                                        val isHidden = tabId.canHide && tabId in homeTabConfig.hidden
                                        val visiblePos = homeTabConfig.visible.indexOf(tabId)
                                        val isDragged = draggingTabId == tabId
                                        val currentOrder by rememberUpdatedState(localOrder)
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .onSizeChanged { sz ->
                                                    if (sz.height > 0) measuredRowHeightPx = sz.height.toFloat()
                                                }
                                                .zIndex(if (isDragged) 2f else 0f)
                                                .graphicsLayer {
                                                    translationY = if (isDragged) dragOffsetY else 0f
                                                    scaleX = if (isDragged) 1.02f else 1f
                                                    scaleY = if (isDragged) 1.02f else 1f
                                                }
                                                .background(if (isDragged) accent.copy(alpha = 0.14f) else Color.Transparent)
                                                .padding(horizontal = 16.dp, vertical = 11.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(30.dp)
                                                    .clip(RoundedCornerShape(9.dp))
                                                    .background((if (isHidden) mutedIcon else accent).copy(alpha = if (isHidden) 0.06f else 0.12f)),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(
                                                    imageVector = tabId.activeIcon,
                                                    contentDescription = null,
                                                    tint = if (isHidden) mutedIcon.copy(alpha = 0.45f) else accent,
                                                    modifier = Modifier.size(17.dp)
                                                )
                                            }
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
                                            AuralisSwitch(
                                                checked = !isHidden,
                                                enabled = tabId.canHide,
                                                onCheckedChange = { visible ->
                                                    HomeTabPrefs.setHidden(context, tabId, !visible)
                                                }
                                            )
                                            Box(
                                                modifier = Modifier
                                                    .size(44.dp)
                                                    .clip(RoundedCornerShape(10.dp))
                                                    .pointerInput(tabId) {
                                                        awaitEachGesture {
                                                            val down = awaitFirstDown(requireUnconsumed = false)
                                                            down.consume()
                                                            draggingTabId = tabId
                                                            isDraggingTabOrder = true
                                                            dragOffsetY = 0f
                                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                            var cancelled = false
                                                            try {
                                                                while (true) {
                                                                    val event = awaitPointerEvent()
                                                                    val change = event.changes.firstOrNull { it.id == down.id }
                                                                        ?: event.changes.firstOrNull()
                                                                        ?: break
                                                                    if (!change.pressed) {
                                                                        change.consume()
                                                                        break
                                                                    }
                                                                    val dy = change.positionChange().y
                                                                    if (dy != 0f) {
                                                                        change.consume()
                                                                        dragOffsetY += dy
                                                                        val stepPx = measuredRowHeightPx.coerceAtLeast(1f)
                                                                        val list = currentOrder.toMutableList()
                                                                        val from = list.indexOf(tabId)
                                                                        if (from >= 0 && dragOffsetY > stepPx * 0.62f && from < list.lastIndex) {
                                                                            val item = list.removeAt(from)
                                                                            list.add(from + 1, item)
                                                                            localOrder = list
                                                                            dragOffsetY -= stepPx
                                                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                                        } else if (from >= 0 && dragOffsetY < -stepPx * 0.62f && from > 0) {
                                                                            val item = list.removeAt(from)
                                                                            list.add(from - 1, item)
                                                                            localOrder = list
                                                                            dragOffsetY += stepPx
                                                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                                        }
                                                                    }
                                                                }
                                                            } catch (ce: CancellationException) {
                                                                cancelled = true
                                                                throw ce
                                                            } finally {
                                                                val finalOrder = currentOrder
                                                                draggingTabId = null
                                                                isDraggingTabOrder = false
                                                                dragOffsetY = 0f
                                                                if (cancelled) {
                                                                    localOrder = homeTabConfig.order
                                                                } else {
                                                                    HomeTabPrefs.saveOrder(context, finalOrder)
                                                                }
                                                            }
                                                        }
                                                    },
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.DragHandle,
                                                    contentDescription = stringResource(R.string.tabs_drag_hint),
                                                    tint = if (isDragged) accent else Color.White.copy(alpha = 0.52f),
                                                    modifier = Modifier.size(22.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        } else {
                            // 全屏底栏工具自定义排序、显隐与常驻数量
                            AuralisGroupCard(
                                shape = RoundedCornerShape(18.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            text = stringResource(R.string.player_bar_order_desc),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Text(
                                            text = stringResource(R.string.tabs_drag_hint),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = accent.copy(alpha = 0.85f)
                                        )
                                    }
                                    AuralisActionButton(
                                        text = stringResource(R.string.tabs_reset_default),
                                        style = AuralisButtonStyle.TONAL,
                                        pill = true,
                                        height = 34.dp,
                                        contentPadding = PaddingValues(horizontal = 12.dp),
                                        onClick = { PlayerToolsPrefs.resetDefault(context) }
                                    )
                                }
                            }

                            AuralisGroupCard(
                                shape = RoundedCornerShape(18.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            text = stringResource(R.string.player_bar_pinned_count_title),
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = stringResource(R.string.player_bar_pinned_count_desc),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        listOf(2, 3, 4).forEach { count ->
                                            val sel = playerToolsConfig.safePinnedCount == count
                                            Box(
                                                modifier = Modifier
                                                    .size(34.dp)
                                                    .clip(CircleShape)
                                                    .background(if (sel) accent.copy(alpha = 0.24f) else Color.White.copy(alpha = 0.07f))
                                                    .border(
                                                        0.75.dp,
                                                        if (sel) accent.copy(alpha = 0.65f) else Color.White.copy(alpha = 0.14f),
                                                        CircleShape
                                                    )
                                                    .clickable { PlayerToolsPrefs.setPinnedCount(context, count) },
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Text(
                                                    text = "$count",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = FontWeight.Bold,
                                                    color = if (sel) accent else Color.White.copy(alpha = 0.78f)
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            var measuredToolRowPx by remember { mutableFloatStateOf(defaultRowHeightPx) }
                            var localToolOrder by remember { mutableStateOf(playerToolsConfig.order) }
                            var draggingToolId by remember { mutableStateOf<PlayerToolId?>(null) }
                            var toolDragOffsetY by remember { mutableFloatStateOf(0f) }
                            LaunchedEffect(playerToolsConfig.order) {
                                if (draggingToolId == null) {
                                    localToolOrder = playerToolsConfig.order
                                }
                            }

                            SettingsSection(stringResource(R.string.settings_tab_player_bar), Icons.Outlined.Tune, accent) {
                                localToolOrder.forEachIndexed { idx, toolId ->
                                    key(toolId) {
                                        if (idx > 0) SettingsDivider()
                                        val isHidden = toolId in playerToolsConfig.hidden
                                        val visiblePos = playerToolsConfig.visible.indexOf(toolId)
                                        val canHideThis = isHidden || playerToolsConfig.visible.size > 1
                                        val isDragged = draggingToolId == toolId
                                        val currentOrder by rememberUpdatedState(localToolOrder)
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .onSizeChanged { sz ->
                                                    if (sz.height > 0) measuredToolRowPx = sz.height.toFloat()
                                                }
                                                .zIndex(if (isDragged) 2f else 0f)
                                                .graphicsLayer {
                                                    translationY = if (isDragged) toolDragOffsetY else 0f
                                                    scaleX = if (isDragged) 1.02f else 1f
                                                    scaleY = if (isDragged) 1.02f else 1f
                                                }
                                                .background(if (isDragged) accent.copy(alpha = 0.14f) else Color.Transparent)
                                                .padding(horizontal = 16.dp, vertical = 11.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(30.dp)
                                                    .clip(RoundedCornerShape(9.dp))
                                                    .background((if (isHidden) mutedIcon else accent).copy(alpha = if (isHidden) 0.06f else 0.12f)),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(
                                                    imageVector = toolId.icon,
                                                    contentDescription = null,
                                                    tint = if (isHidden) mutedIcon.copy(alpha = 0.45f) else accent,
                                                    modifier = Modifier.size(17.dp)
                                                )
                                            }
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = stringResource(toolId.titleRes),
                                                    style = MaterialTheme.typography.bodyLarge,
                                                    fontWeight = FontWeight.Medium,
                                                    color = if (isHidden) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f)
                                                    else MaterialTheme.colorScheme.onSurface,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = when {
                                                        visiblePos in 0 until playerToolsConfig.safePinnedCount ->
                                                            "${stringResource(R.string.tabs_position_label, visiblePos + 1)} · ${stringResource(R.string.player_bar_pinned_badge)}"
                                                        visiblePos >= playerToolsConfig.safePinnedCount ->
                                                            "${stringResource(R.string.tabs_position_label, visiblePos + 1)} · ${stringResource(R.string.player_bar_expanded_badge)}"
                                                        else -> stringResource(R.string.state_off)
                                                    },
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            AuralisSwitch(
                                                checked = !isHidden,
                                                enabled = canHideThis,
                                                onCheckedChange = { visible ->
                                                    if (!visible && !canHideThis) {
                                                        Toast.makeText(context, context.getString(R.string.player_bar_min_one_hint), Toast.LENGTH_SHORT).show()
                                                    } else {
                                                        PlayerToolsPrefs.setHidden(context, toolId, !visible)
                                                    }
                                                }
                                            )
                                            Box(
                                                modifier = Modifier
                                                    .size(44.dp)
                                                    .clip(RoundedCornerShape(10.dp))
                                                    .pointerInput(toolId) {
                                                        awaitEachGesture {
                                                            val down = awaitFirstDown(requireUnconsumed = false)
                                                            down.consume()
                                                            draggingToolId = toolId
                                                            isDraggingTabOrder = true
                                                            toolDragOffsetY = 0f
                                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                            var cancelled = false
                                                            try {
                                                                while (true) {
                                                                    val event = awaitPointerEvent()
                                                                    val change = event.changes.firstOrNull { it.id == down.id }
                                                                        ?: event.changes.firstOrNull()
                                                                        ?: break
                                                                    if (!change.pressed) {
                                                                        change.consume()
                                                                        break
                                                                    }
                                                                    val dy = change.positionChange().y
                                                                    if (dy != 0f) {
                                                                        change.consume()
                                                                        toolDragOffsetY += dy
                                                                        val stepPx = measuredToolRowPx.coerceAtLeast(1f)
                                                                        val list = currentOrder.toMutableList()
                                                                        val from = list.indexOf(toolId)
                                                                        if (from >= 0 && toolDragOffsetY > stepPx * 0.62f && from < list.lastIndex) {
                                                                            val item = list.removeAt(from)
                                                                            list.add(from + 1, item)
                                                                            localToolOrder = list
                                                                            toolDragOffsetY -= stepPx
                                                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                                        } else if (from >= 0 && toolDragOffsetY < -stepPx * 0.62f && from > 0) {
                                                                            val item = list.removeAt(from)
                                                                            list.add(from - 1, item)
                                                                            localToolOrder = list
                                                                            toolDragOffsetY += stepPx
                                                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                                        }
                                                                    }
                                                                }
                                                            } catch (ce: CancellationException) {
                                                                cancelled = true
                                                                throw ce
                                                            } finally {
                                                                val finalOrder = currentOrder
                                                                draggingToolId = null
                                                                isDraggingTabOrder = false
                                                                toolDragOffsetY = 0f
                                                                if (cancelled) {
                                                                    localToolOrder = playerToolsConfig.order
                                                                } else {
                                                                    PlayerToolsPrefs.saveOrder(context, finalOrder)
                                                                }
                                                            }
                                                        }
                                                    },
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.DragHandle,
                                                    contentDescription = stringResource(R.string.tabs_drag_hint),
                                                    tint = if (isDragged) accent else Color.White.copy(alpha = 0.52f),
                                                    modifier = Modifier.size(22.dp)
                                                )
                                            }
                                        }
                                    }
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
                                    AuralisActionButton(
                                        text = stringResource(R.string.status_bar_lyrics_test_btn),
                                        style = AuralisButtonStyle.TONAL,
                                        pill = true,
                                        height = 32.dp,
                                        contentPadding = PaddingValues(horizontal = 12.dp),
                                        onClick = {
                                            StatusBarLyricsHelper.sendTestBroadcast(context)
                                            android.widget.Toast.makeText(
                                                context,
                                                context.getString(R.string.status_bar_lyrics_test_sent),
                                                android.widget.Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    )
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
                            var enableOnlineMeta by remember(syncRestoreEpoch) {
                                mutableStateOf(prefs.getBoolean("enable_online_metadata", enableOnlineLyrics))
                            }
                            SettingToggleRow(
                                item = SettingToggleItem(
                                    icon = Icons.Outlined.AutoAwesome,
                                    iconTint = accent,
                                    title = stringResource(R.string.online_metadata_title),
                                    subtitle = stringResource(R.string.online_metadata_subtitle),
                                    checked = enableOnlineMeta,
                                    onToggle = {
                                        enableOnlineMeta = it
                                        prefs.edit().putBoolean("enable_online_metadata", it).apply()
                                    }
                                )
                            )
                            SettingsDivider()
                            var metadataRegionMode by remember(syncRestoreEpoch) {
                                mutableStateOf(
                                    prefs.getString(
                                        NeteaseMetadataRepository.PREF_METADATA_REGION_MODE,
                                        MetadataRegionMode.AUTO.prefValue
                                    ) ?: MetadataRegionMode.AUTO.prefValue
                                )
                            }
                            val effectiveGlobal = remember(context, metadataRegionMode) {
                                NeteaseMetadataRepository.isGlobalRegion(context)
                            }
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.metadata_region_title),
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = stringResource(
                                        if (effectiveGlobal) R.string.metadata_region_active_global
                                        else R.string.metadata_region_active_cn
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    listOf(
                                        MetadataRegionMode.AUTO to R.string.metadata_region_auto,
                                        MetadataRegionMode.GLOBAL to R.string.metadata_region_global,
                                        MetadataRegionMode.CN to R.string.metadata_region_cn
                                    ).forEach { (mode, labelRes) ->
                                        AuralisChip(
                                            label = stringResource(labelRes),
                                            selected = metadataRegionMode == mode.prefValue,
                                            onClick = {
                                                metadataRegionMode = mode.prefValue
                                                prefs.edit()
                                                    .putString(NeteaseMetadataRepository.PREF_METADATA_REGION_MODE, mode.prefValue)
                                                    .apply()
                                            }
                                        )
                                    }
                                }
                            }
                            SettingsDivider()
                            var metaCacheBytes by remember(syncRestoreEpoch) { mutableLongStateOf(0L) }
                            LaunchedEffect(Unit) {
                                metaCacheBytes = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                    NeteaseMetadataRepository.getCacheSizeBytes(context)
                                }
                            }
                            val cacheSizeText = remember(metaCacheBytes) {
                                when {
                                    metaCacheBytes >= 1024L * 1024L -> String.format(java.util.Locale.ROOT, "%.1f MB", metaCacheBytes / (1024f * 1024f))
                                    metaCacheBytes >= 1024L -> "${metaCacheBytes / 1024L} KB"
                                    else -> "0 KB"
                                }
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        NeteaseMetadataRepository.clearAllCache(context)
                                        metaCacheBytes = 0L
                                        Toast.makeText(context, context.getString(R.string.clear_online_metadata_done), Toast.LENGTH_SHORT).show()
                                    }
                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Icon(Icons.Outlined.DeleteSweep, null, tint = accent, modifier = Modifier.size(22.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = stringResource(R.string.clear_online_metadata_title),
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Text(
                                        text = stringResource(R.string.clear_online_metadata_subtitle, cacheSizeText),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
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
                            AnimatedVisibility(visible = enableOnlineLyrics, enter = expandVertically(tween(200)), exit = shrinkVertically(tween(200))) {
                                Column {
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
                                                AuralisChip(
                                                    label = label,
                                                    selected = onlineLyricsSource == key,
                                                    onClick = {
                                                        onlineLyricsSource = key
                                                        prefs.edit().putString("online_lyrics_source", key).apply()
                                                    }
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            SettingsDivider()
                            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                                var blurMode by remember(syncRestoreEpoch) { mutableStateOf(prefs.getString("lyrics_blur_mode", "focus") ?: "focus") }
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
                                        AuralisChip(
                                            label = label,
                                            selected = blurMode == key,
                                            onClick = {
                                                blurMode = key
                                                prefs.edit().putString("lyrics_blur_mode", key).apply()
                                            }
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
                                var rgScanJob by remember { mutableStateOf<Job?>(null) }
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
                                        rgProgress = null
                                        rgScanJob = scope.launch {
                                            try {
                                                val dao = AppDatabase.getDatabase(context).songDao()
                                                val res = LocalReplayGainScanner.scanMissingLibraryGain(context, dao) { p ->
                                                    rgProgress = p
                                                }
                                                val msg = if (res.total == 0) context.getString(R.string.local_rg_scan_none)
                                                else context.getString(R.string.local_rg_scan_done, res.updated)
                                                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                                            } catch (_: CancellationException) {
                                            } finally {
                                                isScanningRg = false
                                                rgScanJob = null
                                            }
                                        }
                                    }
                                )
                                AnimatedVisibility(
                                    visible = isScanningRg,
                                    enter = expandVertically(tween(200)) + fadeIn(tween(180)),
                                    exit = shrinkVertically(tween(180)) + fadeOut(tween(140))
                                ) {
                                    val p = rgProgress
                                    val frac = if (p != null && p.total > 0) {
                                        (p.processed.toFloat() / p.total.toFloat()).coerceIn(0f, 1f)
                                    } else 0f
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(start = 56.dp, end = 16.dp, bottom = 12.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            if (p != null && p.total > 0) {
                                                LinearProgressIndicator(
                                                    progress = { frac },
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .height(6.dp)
                                                        .clip(RoundedCornerShape(3.dp))
                                                )
                                                Text(
                                                    text = "${p.processed}/${p.total}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = accent,
                                                    fontWeight = FontWeight.SemiBold
                                                )
                                            } else {
                                                LinearProgressIndicator(
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .height(6.dp)
                                                        .clip(RoundedCornerShape(3.dp))
                                                )
                                            }
                                            AuralisActionButton(
                                                text = stringResource(R.string.action_cancel),
                                                style = AuralisButtonStyle.GHOST,
                                                height = 30.dp,
                                                contentPadding = PaddingValues(horizontal = 8.dp),
                                                onClick = {
                                                    rgScanJob?.cancel()
                                                    rgScanJob = null
                                                    isScanningRg = false
                                                }
                                            )
                                        }
                                    }
                                }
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
                                AuralisTextField(
                                    value = pcServerIp,
                                    onValueChange = onPcServerIpChange,
                                    placeholder = stringResource(R.string.pc_lan_ip_label),
                                    leadingIcon = { Icon(Icons.Outlined.Computer, null, modifier = Modifier.size(18.dp)) },
                                    modifier = Modifier.fillMaxWidth()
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
                        var showCookie by remember { mutableStateOf(false) }
                        SettingsSection(stringResource(R.string.netease_cookie_auth_title), Icons.Outlined.Key, accent) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                Text(
                                    stringResource(R.string.netease_cookie_auth_body),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(Modifier.height(12.dp))
                                AuralisTextField(
                                    value = customCookie,
                                    onValueChange = {
                                        customCookie = it
                                        prefs.edit()
                                            .putString("netease_custom_cookie", it)
                                            .putLong("netease_cookie_updated_at", System.currentTimeMillis())
                                            .apply()
                                    },
                                    placeholder = "MUSIC_U=xxx; __csrf=yyy...",
                                    visualTransformation = if (showCookie) VisualTransformation.None else PasswordVisualTransformation(),
                                    trailingIcon = {
                                        IconButton(onClick = { showCookie = !showCookie }, modifier = Modifier.size(32.dp)) {
                                            Icon(
                                                if (showCookie) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth()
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
                                    AuralisActionButton(
                                        text = stringResource(R.string.action_sign_in_google),
                                        style = AuralisButtonStyle.PRIMARY,
                                        leadingIcon = { Icon(Icons.Outlined.CloudDownload, null, modifier = Modifier.size(18.dp)) },
                                        modifier = Modifier.fillMaxWidth().height(42.dp),
                                        onClick = { signInLauncher.launch(DriveSyncManager.buildSignInIntent(context)) }
                                    )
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
                                        AuralisSwitch(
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
                                        AuralisActionButton(
                                            text = if (isWorking) stringResource(R.string.backup_in_progress) else stringResource(R.string.action_backup_now),
                                            style = AuralisButtonStyle.PRIMARY,
                                            enabled = !isWorking,
                                            modifier = Modifier.weight(1f),
                                            contentPadding = PaddingValues(horizontal = 10.dp),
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
                                            }
                                        )
                                        AuralisActionButton(
                                            text = stringResource(R.string.action_restore_backup),
                                            style = AuralisButtonStyle.TONAL,
                                            enabled = !isWorking,
                                            modifier = Modifier.weight(1f),
                                            contentPadding = PaddingValues(horizontal = 10.dp),
                                            onClick = { showRestoreConfirm = true }
                                        )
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
                                    modifier = Modifier.auralisGlassDialogBorder(),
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
                                    AuralisActionButton(
                                        text = stringResource(R.string.action_export_local_backup),
                                        style = AuralisButtonStyle.PRIMARY,
                                        modifier = Modifier.weight(1f),
                                        contentPadding = PaddingValues(horizontal = 10.dp),
                                        onClick = {
                                            val tag = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US).format(java.util.Date())
                                            localExportLauncher.launch("auralis_backup_$tag.json")
                                        }
                                    )
                                    AuralisActionButton(
                                        text = stringResource(R.string.action_import_local_backup),
                                        style = AuralisButtonStyle.TONAL,
                                        modifier = Modifier.weight(1f),
                                        contentPadding = PaddingValues(horizontal = 10.dp),
                                        onClick = { localImportLauncher.launch(arrayOf("application/json", "*/*")) }
                                    )
                                }
                            }
                        }

                        // 5. AURALIS Cloud Relay（端到端加密跨公网远程互控）
                        var relayEnabled by remember(syncRestoreEpoch) {
                            mutableStateOf(prefs.getBoolean(AuralisCloudRelay.KEY_ENABLED, false))
                        }
                        var relayUrl by remember(syncRestoreEpoch) {
                            mutableStateOf(prefs.getString(AuralisCloudRelay.KEY_URL, "") ?: "")
                        }
                        var relaySecret by remember(syncRestoreEpoch) {
                            mutableStateOf(prefs.getString(AuralisCloudRelay.KEY_SECRET, "") ?: "")
                        }
                        var showRelaySecret by remember { mutableStateOf(false) }
                        var testingRelay by remember { mutableStateOf(false) }
                        val relayState by AuralisCloudRelay.connectionState.collectAsState()
                        val relayPeers by AuralisCloudRelay.onlinePeers.collectAsState()
                        val relayErr by AuralisCloudRelay.lastError.collectAsState()

                        DisposableEffect(relayEnabled) {
                            if (relayEnabled) AuralisCloudRelay.setUiListening(context, true)
                            onDispose {
                                if (relayEnabled) AuralisCloudRelay.setUiListening(context, false)
                            }
                        }

                        SettingsSection(stringResource(R.string.cloud_relay_section_title), Icons.Outlined.Cloud, accent) {
                            SettingToggleRow(
                                item = SettingToggleItem(
                                    icon = Icons.Outlined.CloudQueue,
                                    iconTint = accent,
                                    title = stringResource(R.string.cloud_relay_enable_title),
                                    subtitle = stringResource(R.string.cloud_relay_enable_subtitle),
                                    checked = relayEnabled,
                                    onToggle = { on ->
                                        relayEnabled = on
                                        prefs.edit().putBoolean(AuralisCloudRelay.KEY_ENABLED, on).apply()
                                        if (on && relaySecret.isBlank()) {
                                            val gen = AuralisCloudRelay.generateSecret()
                                            relaySecret = gen
                                            prefs.edit().putString(AuralisCloudRelay.KEY_SECRET, gen).apply()
                                        }
                                        AuralisCloudRelay.refreshConfig(context)
                                    }
                                )
                            )
                            AnimatedVisibility(
                                visible = relayEnabled,
                                enter = expandVertically(tween(220)),
                                exit = shrinkVertically(tween(180))
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    val statusColor = when {
                                        !AuralisCloudRelay.isConfigured(context) -> MaterialTheme.colorScheme.onSurfaceVariant
                                        relayState == AuralisCloudRelay.RelayState.CONNECTED -> Color(0xFF4ADE80)
                                        relayState == AuralisCloudRelay.RelayState.CONNECTING -> accent
                                        relayState == AuralisCloudRelay.RelayState.ERROR -> MaterialTheme.colorScheme.error
                                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                    val statusLabel = when {
                                        !AuralisCloudRelay.isConfigured(context) -> stringResource(R.string.cloud_relay_status_incomplete)
                                        relayState == AuralisCloudRelay.RelayState.CONNECTED -> stringResource(R.string.cloud_relay_status_connected, relayPeers.size)
                                        relayState == AuralisCloudRelay.RelayState.CONNECTING -> stringResource(R.string.cloud_relay_status_connecting)
                                        relayState == AuralisCloudRelay.RelayState.ERROR -> stringResource(R.string.cloud_relay_status_error, relayErr.orEmpty())
                                        else -> stringResource(R.string.cloud_relay_status_standby)
                                    }
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(8.dp)
                                                .clip(CircleShape)
                                                .background(statusColor)
                                        )
                                        Text(
                                            text = statusLabel,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = statusColor,
                                            fontWeight = FontWeight.Medium
                                        )
                                    }
                                    AuralisTextField(
                                        value = relayUrl,
                                        onValueChange = { v ->
                                            relayUrl = v
                                            prefs.edit().putString(AuralisCloudRelay.KEY_URL, v.trim()).apply()
                                            AuralisCloudRelay.refreshConfig(context)
                                        },
                                        placeholder = stringResource(R.string.cloud_relay_url_placeholder),
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    AuralisTextField(
                                        value = relaySecret,
                                        onValueChange = { v ->
                                            relaySecret = v
                                            prefs.edit().putString(AuralisCloudRelay.KEY_SECRET, v.trim()).apply()
                                            AuralisCloudRelay.refreshConfig(context)
                                        },
                                        placeholder = stringResource(R.string.cloud_relay_secret_placeholder),
                                        visualTransformation = if (showRelaySecret) VisualTransformation.None else PasswordVisualTransformation(),
                                        trailingIcon = {
                                            IconButton(onClick = { showRelaySecret = !showRelaySecret }, modifier = Modifier.size(32.dp)) {
                                                Icon(
                                                    if (showRelaySecret) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                        },
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        AuralisActionButton(
                                            text = stringResource(R.string.cloud_relay_generate),
                                            style = AuralisButtonStyle.TONAL,
                                            height = 34.dp,
                                            pill = true,
                                            contentPadding = PaddingValues(horizontal = 8.dp),
                                            modifier = Modifier.weight(1f),
                                            onClick = {
                                                val gen = AuralisCloudRelay.generateSecret()
                                                relaySecret = gen
                                                prefs.edit().putString(AuralisCloudRelay.KEY_SECRET, gen).apply()
                                                AuralisCloudRelay.refreshConfig(context)
                                            }
                                        )
                                        AuralisActionButton(
                                            text = stringResource(R.string.cloud_relay_copy),
                                            style = AuralisButtonStyle.TONAL,
                                            height = 34.dp,
                                            pill = true,
                                            enabled = relaySecret.isNotBlank() && relayUrl.isNotBlank(),
                                            contentPadding = PaddingValues(horizontal = 8.dp),
                                            modifier = Modifier.weight(1f),
                                            onClick = {
                                                val cfg = AuralisCloudRelay.encodeShareConfig(relayUrl, relaySecret)
                                                if (cfg.isNotBlank()) {
                                                    val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                                                    cm?.setPrimaryClip(android.content.ClipData.newPlainText("AURALIS Cloud Relay Config", cfg))
                                                    Toast.makeText(context, context.getString(R.string.cloud_relay_copied), Toast.LENGTH_SHORT).show()
                                                }
                                            }
                                        )
                                        AuralisActionButton(
                                            text = stringResource(R.string.cloud_relay_paste),
                                            style = AuralisButtonStyle.TONAL,
                                            height = 34.dp,
                                            pill = true,
                                            contentPadding = PaddingValues(horizontal = 8.dp),
                                            modifier = Modifier.weight(1f),
                                            onClick = {
                                                val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                                                val clipText = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                                                val decoded = AuralisCloudRelay.decodeShareConfig(clipText)
                                                if (decoded != null) {
                                                    relayUrl = decoded.first
                                                    relaySecret = decoded.second
                                                    prefs.edit()
                                                        .putString(AuralisCloudRelay.KEY_URL, decoded.first)
                                                        .putString(AuralisCloudRelay.KEY_SECRET, decoded.second)
                                                        .apply()
                                                    AuralisCloudRelay.refreshConfig(context)
                                                    Toast.makeText(context, context.getString(R.string.cloud_relay_pasted_ok), Toast.LENGTH_SHORT).show()
                                                } else {
                                                    Toast.makeText(context, context.getString(R.string.cloud_relay_pasted_invalid), Toast.LENGTH_SHORT).show()
                                                }
                                            }
                                        )
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        AuralisActionButton(
                                            text = stringResource(R.string.cloud_relay_deploy_one_click),
                                            style = AuralisButtonStyle.TONAL,
                                            height = 34.dp,
                                            pill = true,
                                            contentPadding = PaddingValues(horizontal = 10.dp),
                                            modifier = Modifier.weight(1.45f),
                                            onClick = {
                                                runCatching {
                                                    context.startActivity(
                                                        android.content.Intent(
                                                            android.content.Intent.ACTION_VIEW,
                                                            android.net.Uri.parse(AuralisCloudRelay.DEPLOY_WORKERS_URL)
                                                        )
                                                    )
                                                }
                                            }
                                        )
                                        AuralisActionButton(
                                            text = stringResource(R.string.cloud_relay_test),
                                            style = AuralisButtonStyle.PRIMARY,
                                            height = 34.dp,
                                            pill = true,
                                            enabled = !testingRelay && relayUrl.isNotBlank(),
                                            contentPadding = PaddingValues(horizontal = 10.dp),
                                            modifier = Modifier.weight(0.85f),
                                            onClick = {
                                                testingRelay = true
                                                scope.launch {
                                                    val (ok, msg) = AuralisCloudRelay.testHealth(relayUrl)
                                                    testingRelay = false
                                                    if (ok) {
                                                        AuralisCloudRelay.ensureConnected(context)
                                                        Toast.makeText(context, context.getString(R.string.cloud_relay_test_ok), Toast.LENGTH_SHORT).show()
                                                    } else {
                                                        Toast.makeText(context, context.getString(R.string.cloud_relay_test_fail, msg), Toast.LENGTH_LONG).show()
                                                    }
                                                }
                                            }
                                        )
                                    }
                                    Text(
                                        text = stringResource(R.string.cloud_relay_e2e_hint),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }

                        // 6. ListenBrainz 听歌记录同步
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
                                var showToken by remember { mutableStateOf(false) }
                                Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                                    AuralisTextField(
                                        value = scrobbleToken,
                                        onValueChange = {
                                            scrobbleToken = it
                                            prefs.edit().putString(ScrobbleManager.KEY_TOKEN, it).apply()
                                        },
                                        placeholder = stringResource(R.string.scrobble_token_label),
                                        visualTransformation = if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
                                        trailingIcon = {
                                            IconButton(onClick = { showToken = !showToken }, modifier = Modifier.size(32.dp)) {
                                                Icon(
                                                    if (showToken) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                        },
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(24.dp))
            }

            // Continuous single-HUB spatial layout (ZERO duplicate Hub on rotation!):
            // Brief 80ms post-rotation settle + deliberate spatial spring so Hub rail & Detail pane visibly glide
            // into place AFTER Android's WindowManager rotation transition reveals the screen.
            var visualTwoPane by remember { mutableStateOf(isTwoPane) }
            LaunchedEffect(isTwoPane) {
                if (visualTwoPane != isTwoPane) {
                    kotlinx.coroutines.delay(80)
                    visualTwoPane = isTwoPane
                }
            }
            val spatialSpring = spring<androidx.compose.ui.unit.Dp>(dampingRatio = 0.88f, stiffness = 190f)
            val spatialSizeSpring = spring<androidx.compose.ui.unit.IntSize>(dampingRatio = 0.88f, stiffness = 190f)
            val detailHorizontalPad by animateDpAsState(
                targetValue = if (visualTwoPane) 24.dp else 16.dp,
                animationSpec = spatialSpring,
                label = "settingsDetailPad"
            )
            val hubScroll = rememberScrollState()
            val showHubPane = visualTwoPane || currentPage == SettingsPage.HUB
            val showDetailPane = visualTwoPane || currentPage != SettingsPage.HUB

            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
            ) {
                val availW = maxWidth
                val hubTargetWidth = if (visualTwoPane) 324.dp else availW
                val detailTargetWidth = if (visualTwoPane) (availW - 324.dp).coerceAtLeast(1.dp) else availW
                val hubWidth by animateDpAsState(
                    targetValue = hubTargetWidth,
                    animationSpec = spatialSpring,
                    label = "settingsHubPaneWidth"
                )
                val detailWidth by animateDpAsState(
                    targetValue = detailTargetWidth,
                    animationSpec = spatialSpring,
                    label = "settingsDetailPaneWidth"
                )
                val detailOffsetX by animateDpAsState(
                    targetValue = if (visualTwoPane) 324.dp else 0.dp,
                    animationSpec = spatialSpring,
                    label = "settingsDetailOffsetX"
                )

                // 使用独立全宽定位的层级滑动（SharedAxisX 风格）：
                // 单栏进出二级设置时保持 100% 完整宽度，杜绝原先 shrinkHorizontally/weight 导致的文字重排与整体往上缩！
                // 同时平板横竖屏切换（visualTwoPane 变化）依然平滑过渡到双栏排版。
                Box(modifier = Modifier.fillMaxSize()) {
                    AnimatedVisibility(
                        visible = showHubPane,
                        enter = slideInHorizontally(
                            animationSpec = tween(260, easing = FastOutSlowInEasing),
                            initialOffsetX = { fullW -> if (visualTwoPane) -fullW / 4 else -(fullW * 0.16f).toInt() }
                        ) + fadeIn(tween(240, easing = FastOutSlowInEasing)),
                        exit = slideOutHorizontally(
                            animationSpec = tween(220, easing = FastOutSlowInEasing),
                            targetOffsetX = { fullW -> if (visualTwoPane) -fullW / 4 else -(fullW * 0.16f).toInt() }
                        ) + fadeOut(tween(180, easing = FastOutSlowInEasing)),
                        modifier = Modifier
                            .width(hubWidth)
                            .fillMaxHeight()
                    ) {
                        Row(modifier = Modifier.fillMaxSize()) {
                            Box(
                                modifier = Modifier.weight(1f).fillMaxHeight(),
                                contentAlignment = Alignment.TopCenter
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .widthIn(max = 760.dp)
                                        .verticalScroll(hubScroll)
                                        .padding(horizontal = 16.dp, vertical = 14.dp),
                                    verticalArrangement = Arrangement.spacedBy(16.dp)
                                ) {
                                    renderHub(if (visualTwoPane) activeDetailPage else null)
                                    Spacer(Modifier.height(24.dp))
                                }
                            }
                            if (visualTwoPane) {
                                VerticalDivider(
                                    thickness = 0.75.dp,
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)
                                )
                            }
                        }
                    }

                    AnimatedVisibility(
                        visible = showDetailPane,
                        enter = slideInHorizontally(
                            animationSpec = tween(260, easing = FastOutSlowInEasing),
                            initialOffsetX = { fullW -> (fullW * 0.22f).toInt() }
                        ) + fadeIn(tween(240, easing = FastOutSlowInEasing)),
                        exit = slideOutHorizontally(
                            animationSpec = tween(220, easing = FastOutSlowInEasing),
                            targetOffsetX = { fullW -> (fullW * 0.22f).toInt() }
                        ) + fadeOut(tween(180, easing = FastOutSlowInEasing)),
                        modifier = Modifier
                            .offset(x = detailOffsetX)
                            .width(detailWidth)
                            .fillMaxHeight()
                    ) {
                        AnimatedContent(
                            targetState = activeDetailPage,
                            modifier = Modifier.fillMaxSize(),
                            transitionSpec = {
                                fadeIn(tween(220, easing = FastOutSlowInEasing)) togetherWith fadeOut(tween(150))
                            },
                            label = "settingsSubpage"
                        ) { page ->
                            val pageScroll = rememberScrollState()
                            Box(
                                modifier = Modifier.fillMaxSize(),
                                contentAlignment = Alignment.TopCenter
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .widthIn(max = 760.dp)
                                        .verticalScroll(pageScroll, enabled = !isDraggingTabOrder)
                                        .padding(horizontal = detailHorizontalPad, vertical = 14.dp),
                                    verticalArrangement = Arrangement.spacedBy(18.dp)
                                ) {
                                    renderDetailPage(page)
                                }
                            }
                        }
                    }
                }
            }
        }
        }

        BackHandler(enabled = showLanguageDialog) { showLanguageDialog = false }
        CompositionLocalProvider(LocalAuralisBackdrop provides settingsOverlayBackdropState) {
            InlineOverlayCard(
                visible = showLanguageDialog,
                onDismiss = { showLanguageDialog = false }
            ) {
                AuralisSheetHeader(
                    title = stringResource(R.string.language_label),
                    onClose = { showLanguageDialog = false }
                )
                Spacer(Modifier.height(10.dp))
                AuralisModalGroup {
                    AppLanguage.entries.forEachIndexed { idx, lang ->
                        val isCur = currentLang == lang
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    showLanguageDialog = false
                                    if (currentLang != lang) {
                                        LocalizationManager.setLanguage(context, lang)
                                        activity.recreate()
                                    }
                                }
                                .padding(horizontal = 16.dp, vertical = 13.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(lang.labelRes),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = if (isCur) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (isCur) accent else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f)
                            )
                            if (isCur) {
                                Icon(Icons.Default.Check, null, tint = accent, modifier = Modifier.size(18.dp))
                            }
                        }
                        if (idx < AppLanguage.entries.lastIndex) {
                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = 16.dp),
                                thickness = 0.5.dp,
                                color = Color.White.copy(alpha = 0.08f)
                            )
                        }
                    }
                }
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
        add(Triple(AuralisPreset.JADE, Color(0xFF4ADE80), stringResource(R.string.theme_jade)))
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
    BackgroundMode.ALBUM_MESH   -> stringResource(R.string.bgmode_album_mesh)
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
        targetValue = if (isSelected) accentColor else Color.White.copy(alpha = 0.14f),
        label = "border"
    )
    val bgColor by animateColorAsState(
        targetValue = if (isSelected) accentColor.copy(alpha = 0.14f) else Color.White.copy(alpha = 0.05f),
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
                val bgPreview = remember(preset, artworkPrimary, customHue) {
                    ThemeManager.buildScheme(preset, artworkPrimary, customHue, previewContext).background
                }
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
        Text(
            title,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.6.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.76f),
            modifier = Modifier.padding(start = 16.dp, bottom = 7.dp)
        )
        AuralisGroupCard(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            content = content
        )
    }
}

@Composable
private fun SettingToggleRow(item: SettingToggleItem) {
    val primary = MaterialTheme.colorScheme.primary
    val targetTint = if (item.enabled && item.checked) primary
    else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (item.enabled) 0.78f else 0.35f)
    val iconTint by animateColorAsState(targetTint, tween(220), label = "iconTint")

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = item.enabled) { item.onToggle(!item.checked) }
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(30.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(iconTint.copy(alpha = if (item.enabled && item.checked) 0.16f else 0.08f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(item.icon, null, tint = iconTint, modifier = Modifier.size(17.dp))
        }
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                item.title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = if (item.enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f)
            )
            Text(
                item.subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (item.enabled) 0.80f else 0.4f),
                lineHeight = 16.sp
            )
        }
        Spacer(Modifier.width(10.dp))
        AuralisSwitch(
            checked = item.checked,
            onCheckedChange = { item.onToggle(it) },
            enabled = item.enabled
        )
    }
}

@Composable
private fun SettingsClickRow(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    subtitle: String,
    selected: Boolean = false,
    onClick: () -> Unit
) {
    val primary = MaterialTheme.colorScheme.primary
    val bg = if (selected) primary.copy(alpha = 0.12f) else Color.Transparent
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(30.dp)
                .clip(RoundedCornerShape(9.dp))
                .background((if (selected) primary else iconTint).copy(alpha = if (selected) 0.18f else 0.08f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, null, tint = if (selected) primary else iconTint, modifier = Modifier.size(17.dp))
        }
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = if (selected) primary else MaterialTheme.colorScheme.onSurface
            )
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.82f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Icon(
            Icons.Default.ChevronRight,
            null,
            tint = if (selected) primary else Color.White.copy(alpha = 0.34f),
            modifier = Modifier.size(18.dp)
        )
    }
}

@Composable
private fun SettingsDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(start = 56.dp, end = 16.dp),
        thickness = 0.5.dp,
        color = Color.White.copy(alpha = 0.08f)
    )
}
