package com.auralis.app

import androidx.compose.ui.res.stringResource
import android.content.Context
import android.os.Build
import android.widget.Toast
import kotlinx.coroutines.launch
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.horizontalScroll

// ── 设置项数据模型 ────────────────────────────────────────────────────────────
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
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    enableReplayGain: Boolean, onReplayGainChange: (Boolean) -> Unit,
    enableBitPerfect: Boolean, onBitPerfectChange: (Boolean) -> Unit,
    isPcMode: Boolean, onPcModeChange: (Boolean) -> Unit,
    pcServerIp: String, onPcServerIpChange: (String) -> Unit,
    savedFolderUriStr: String?, onPickFolder: () -> Unit,
    allowedFolders: Set<String>, onFolderAdded: (String) -> Unit, onFolderRemoved: (String) -> Unit,
    onRescanLibrary: () -> Unit, onBatchImportLrc: () -> Unit, onShowSleepTimer: () -> Unit, onFindDuplicates: () -> Unit,
    onNearbyDevices: () -> Unit, onAbout: () -> Unit
) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val scope = rememberCoroutineScope()
    val scrollState = rememberScrollState()
    val prefs = remember { context.getSharedPreferences("MusicSyncPrefs", Context.MODE_PRIVATE) }

    var enableOnlineLyrics by remember { mutableStateOf(prefs.getBoolean("enable_online_lyrics", true)) }
    var onlineLyricsSource by remember { mutableStateOf(prefs.getString("online_lyrics_source", "auto") ?: "auto") }
    var bgMode by remember { mutableStateOf(BackgroundMode.entries.firstOrNull { it.name == prefs.getString("bg_mode", BackgroundMode.BREATHING.name) } ?: BackgroundMode.BREATHING) }

    val folderPickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            // ✨ 云糯修复：调用 Android 官方的 DocumentFile 提取纯净的文件夹名称！
            val folderName = androidx.documentfile.provider.DocumentFile.fromTreeUri(context, uri)?.name ?: return@rememberLauncherForActivityResult
            onFolderAdded(folderName)
        }
    }

    Scaffold(
        topBar = { SettingsHeroTopBar(onBack = onBack) }
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).verticalScroll(scrollState).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {

            // ── 〇 外观 (哥哥最爱的 v1.5 风格网格) ─────────────────────────────
            SettingsSection(stringResource(R.string.settings_section_appearance), Icons.Outlined.Palette, MaterialTheme.colorScheme.primary) {
                Column(modifier = Modifier.padding(top = 16.dp, bottom = 12.dp)) {
                    Text(stringResource(R.string.theme_color_label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp))
                    Spacer(Modifier.height(12.dp))

                    ThemePickerGrid(context)

                    Spacer(Modifier.height(24.dp))
                    Text(stringResource(R.string.custom_hue_label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp))
                    Spacer(Modifier.height(8.dp))

                    val currentPreset by ThemeManager.preset.collectAsState()
                    val customHue by ThemeManager.customHue.collectAsState()
                    val artworkPrimary by ThemeManager.artworkPrimary.collectAsState()
                    val targetHue = if (currentPreset == AuralisPreset.CUSTOM) customHue else ThemeManager.getHue(ThemeManager.previewColor(currentPreset, artworkPrimary, customHue))

                    // ✨ 修复滑块动画：加回了长达 800 毫秒的柔和滑动过渡！
                    var isDraggingSlider by remember { mutableStateOf(false) }
                    var sliderValue by remember { mutableFloatStateOf(targetHue) }

                    LaunchedEffect(targetHue) {
                        if (!isDraggingSlider) {
                            androidx.compose.animation.core.animate(
                                initialValue = sliderValue,
                                targetValue = targetHue,
                                animationSpec = tween(durationMillis = 800) // ✨ 哥哥要求的长滑动效果
                            ) { value, _ ->
                                sliderValue = value
                            }
                        }
                    }

                    Box(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                        Box(modifier = Modifier.fillMaxWidth().height(12.dp).clip(RoundedCornerShape(6.dp)).background(androidx.compose.ui.graphics.Brush.horizontalGradient((0..12).map { i -> Color(android.graphics.Color.HSVToColor(floatArrayOf(i * 30f, 0.7f, 0.85f))) })))
                        Slider(
                            value = sliderValue,
                            onValueChange = {
                                isDraggingSlider = true
                                sliderValue = it
                                ThemeManager.setCustomHue(it, context)
                            },
                            onValueChangeFinished = { isDraggingSlider = false },
                            valueRange = 0f..360f,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    Spacer(Modifier.height(12.dp))
                    Text(stringResource(R.string.dark_light_mode_label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp))
                    Spacer(Modifier.height(10.dp))
                    val forceDark by ThemeManager.forceDark.collectAsState()
                    Row(modifier = Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(null to stringResource(R.string.follow_system), true to stringResource(R.string.dark_mode), false to stringResource(R.string.light_mode)).forEach { (value, label) ->
                            val selected = forceDark == value
                            FilterChip(selected = selected, onClick = { ThemeManager.setForceDark(value, context) }, label = { Text(label, fontSize = 12.sp) }, leadingIcon = if (selected) { { Icon(Icons.Filled.Check, null, modifier = Modifier.size(14.dp)) } } else null)
                        }
                    }
                }

                SettingsDivider()
                Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                    Text(stringResource(R.string.fullscreen_player_bg_label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(10.dp))
                    // 👇 加上 horizontalScroll，滑动丝滑如德芙！
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                    ) {
                        BackgroundMode.entries.forEach { mode ->
                            FilterChip(
                                selected = bgMode == mode,
                                onClick = { bgMode = mode; prefs.edit().putString("bg_mode", mode.name).apply() },
                                label = { Text(backgroundModeDisplayName(mode), fontSize = 12.sp) }
                            )
                        }
                    }

                    // 👇 云糯新增：专属于“音频响应”的灵敏度滑块！
                    AnimatedVisibility(visible = bgMode == BackgroundMode.FLUID || bgMode == BackgroundMode.HORIZON || bgMode == BackgroundMode.CLASSIC_EQ || bgMode == BackgroundMode.STARDUST || bgMode == BackgroundMode.AURORA ) {
                        Column(modifier = Modifier.padding(top = 16.dp)) {
                            var sensitivity by remember { mutableFloatStateOf(prefs.getFloat("reactive_sensitivity", 1.5f)) }
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
                                Text(stringResource(R.string.visualizer_sensitivity_label), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(String.format("%.1fx", sensitivity), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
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

                    // ── 全屏播放器：律动条 / 进度条样式 / 平板侧栏 ──
                    Spacer(Modifier.height(16.dp))
                    var rhythmBarOn by remember { mutableStateOf(prefs.getBoolean("rhythm_bar_enabled", true)) }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.rhythm_bar_title), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                            Text(stringResource(R.string.rhythm_bar_subtitle), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Spacer(Modifier.width(8.dp))
                        Switch(checked = rhythmBarOn, onCheckedChange = { rhythmBarOn = it; prefs.edit().putBoolean("rhythm_bar_enabled", it).apply() })
                    }

                    Spacer(Modifier.height(12.dp))
                    var tutorialReset by remember { mutableStateOf(false) }
                    OutlinedButton(
                        onClick = { prefs.edit().putBoolean("player_tutorial_seen_v1", false).apply(); tutorialReset = true },
                        enabled = !tutorialReset
                    ) {
                        Text(stringResource(if (tutorialReset) R.string.tutorial_reset_done else R.string.tutorial_reset))
                    }

                    Spacer(Modifier.height(12.dp))
                    var controlStyleSel by remember { mutableStateOf(prefs.getString("control_style", "glass") ?: "glass") }
                    Text(stringResource(R.string.control_style_label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("glass" to stringResource(R.string.control_style_glass), "solid" to stringResource(R.string.control_style_solid)).forEach { (key, label) ->
                            FilterChip(
                                selected = controlStyleSel == key,
                                onClick = { controlStyleSel = key; prefs.edit().putString("control_style", key).apply() },
                                label = { Text(label, fontSize = 12.sp) }
                            )
                        }
                    }

                    Spacer(Modifier.height(12.dp))
                    var coverStyleSel by remember { mutableStateOf(prefs.getString("cover_style", "card") ?: "card") }
                    Text(stringResource(R.string.cover_style_label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            "card" to stringResource(R.string.cover_style_card),
                            "vinyl" to stringResource(R.string.cover_style_vinyl),
                            "fade" to stringResource(R.string.cover_style_fade)
                        ).forEach { (key, label) ->
                            FilterChip(
                                selected = coverStyleSel == key,
                                onClick = { coverStyleSel = key; prefs.edit().putString("cover_style", key).apply() },
                                label = { Text(label, fontSize = 12.sp) }
                            )
                        }
                    }

                    Spacer(Modifier.height(12.dp))
                    var progressStyleSel by remember { mutableStateOf(prefs.getString("progress_style", "classic") ?: "classic") }
                    Text(stringResource(R.string.progress_style_label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("classic" to stringResource(R.string.progress_style_classic), "thin" to stringResource(R.string.progress_style_thin)).forEach { (key, label) ->
                            FilterChip(
                                selected = progressStyleSel == key,
                                onClick = { progressStyleSel = key; prefs.edit().putString("progress_style", key).apply() },
                                label = { Text(label, fontSize = 12.sp) }
                            )
                        }
                    }

                    Spacer(Modifier.height(12.dp))
                    var tabletPanelSel by remember { mutableStateOf(prefs.getString("tablet_side_panel", "minimal") ?: "minimal") }
                    Text(stringResource(R.string.tablet_side_panel_label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            "minimal" to stringResource(R.string.tablet_panel_minimal),
                            "queue" to stringResource(R.string.tablet_panel_queue),
                            "full" to stringResource(R.string.tablet_panel_full)
                        ).forEach { (key, label) ->
                            FilterChip(
                                selected = tabletPanelSel == key,
                                onClick = { tabletPanelSel = key; prefs.edit().putString("tablet_side_panel", key).apply() },
                                label = { Text(label, fontSize = 12.sp) }
                            )
                        }
                    }
                }
            }

            // ── 一 音频质量 (统一为粉色系) ──────────────────────────────────────
            SettingsSection(stringResource(R.string.settings_section_audio_quality), Icons.Outlined.Headphones, MaterialTheme.colorScheme.tertiary) {
                SettingToggleRow(
                    item = SettingToggleItem(
                        icon = Icons.Outlined.Equalizer,
                        iconTint = MaterialTheme.colorScheme.tertiary,
                        title = stringResource(R.string.volume_normalization_title),
                        subtitle = stringResource(R.string.replaygain_subtitle),
                        checked = enableReplayGain,
                        onToggle = onReplayGainChange
                    )
                )
                SettingsDivider()
                SettingToggleRow(
                    item = SettingToggleItem(
                        icon = Icons.Outlined.SettingsInputHdmi,
                        iconTint = MaterialTheme.colorScheme.tertiary,
                        title = stringResource(R.string.usb_passthrough_title),
                        subtitle = if (Build.VERSION.SDK_INT < 34) stringResource(R.string.bitperfect_subtitle_needs_android14) else if (enableBitPerfect) stringResource(R.string.bitperfect_subtitle_active) else stringResource(R.string.bitperfect_subtitle_needs_usb_dac),
                        checked = enableBitPerfect,
                        enabled = Build.VERSION.SDK_INT >= 34,
                        onToggle = { onBitPerfectChange(it) }
                    )
                )
                SettingsDivider()
                Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                    var crossfadeSecs by remember { mutableFloatStateOf(prefs.getFloat("crossfade_duration", 0f)) }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.CompareArrows, null, tint = MaterialTheme.colorScheme.tertiary, modifier = Modifier.size(22.dp))
                            Spacer(Modifier.width(14.dp))
                            Text(stringResource(R.string.crossfade_title), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                        }
                        Text(if (crossfadeSecs > 0) "${crossfadeSecs.toInt()}s" else stringResource(R.string.state_off), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary, fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(stringResource(R.string.crossfade_subtitle), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 36.dp))
                    Slider(
                        value = crossfadeSecs,
                        onValueChange = { crossfadeSecs = it },
                        onValueChangeFinished = { prefs.edit().putFloat("crossfade_duration", crossfadeSecs).apply() },
                        valueRange = 0f..10f,
                        steps = 9,
                        modifier = Modifier.fillMaxWidth().padding(start = 28.dp)
                    )
                }
                SettingsDivider()
                var smartCutOn by remember { mutableStateOf(prefs.getBoolean("smart_cut_enabled", false)) }
                SettingToggleRow(
                    item = SettingToggleItem(
                        icon = Icons.Outlined.SkipNext,
                        iconTint = MaterialTheme.colorScheme.tertiary,
                        title = stringResource(R.string.smart_cut_title),
                        subtitle = stringResource(R.string.smart_cut_subtitle),
                        checked = smartCutOn,
                        onToggle = { smartCutOn = it; prefs.edit().putBoolean("smart_cut_enabled", it).apply() }
                    )
                )
                AnimatedVisibility(visible = smartCutOn, enter = expandVertically(tween(200)), exit = shrinkVertically(tween(200))) {
                    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                        var thresholdSel by remember { mutableFloatStateOf(prefs.getFloat("smart_cut_threshold_db", -60f)) }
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
                        var minSilenceSel by remember { mutableIntStateOf(prefs.getInt("smart_cut_min_silence_ms", 1500)) }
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

            // ── 二 歌词 ────────────────────────────────────────
            SettingsSection(stringResource(R.string.settings_section_lyrics), Icons.Outlined.Lyrics, MaterialTheme.colorScheme.secondary) {
                var enableLyricsOverlay by remember { mutableStateOf(prefs.getBoolean("lyrics_overlay_enabled", true)) }
                SettingToggleRow(
                    item = SettingToggleItem(
                        icon = Icons.Outlined.Subtitles,
                        iconTint = MaterialTheme.colorScheme.secondary,
                        title = stringResource(R.string.lyrics_overlay_title),
                        subtitle = stringResource(R.string.lyrics_overlay_subtitle),
                        checked = enableLyricsOverlay,
                        onToggle = {
                            enableLyricsOverlay = it
                            prefs.edit().putBoolean("lyrics_overlay_enabled", it).apply()
                            PlayerStateHolder.setLyricsOverlayEnabled(it)
                            // 切到别的应用也能看歌词，需要"显示在其他应用上层"权限：
                            // 没授权就引导去系统设置页，授权后回来不用重开开关，悬浮窗会自己出现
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
                // 悬浮歌词外观（字号/宽度/透明度/颜色/描边/锁定），开关打开时才展开
                AnimatedVisibility(visible = enableLyricsOverlay, enter = expandVertically(tween(200)), exit = shrinkVertically(tween(200))) {
                    LyricsOverlayStylePanel(prefs)
                }
                SettingsDivider()
                SettingToggleRow(
                    item = SettingToggleItem(
                        icon = Icons.Outlined.CloudDownload,
                        iconTint = MaterialTheme.colorScheme.secondary,
                        title = stringResource(R.string.online_lyrics_search_title),
                        subtitle = stringResource(R.string.online_lyrics_search_subtitle),
                        checked = enableOnlineLyrics,
                        onToggle = { enableOnlineLyrics = it; prefs.edit().putBoolean("enable_online_lyrics", it).apply() }
                    )
                )
                SettingsDivider()
                var instrumentalOn by remember { mutableStateOf(prefs.getBoolean("instrumental_as_no_lyrics", true)) }
                SettingToggleRow(
                    item = SettingToggleItem(
                        icon = Icons.Outlined.Subtitles,
                        iconTint = MaterialTheme.colorScheme.tertiary,
                        title = stringResource(R.string.instrumental_lyrics_title),
                        subtitle = stringResource(R.string.instrumental_lyrics_subtitle),
                        checked = instrumentalOn,
                        onToggle = { instrumentalOn = it; prefs.edit().putBoolean("instrumental_as_no_lyrics", it).apply() }
                    )
                )
                SettingsDivider()
                var bilingualOn by remember { mutableStateOf(prefs.getBoolean("bilingual_lyrics_enabled", true)) }
                SettingToggleRow(
                    item = SettingToggleItem(
                        icon = Icons.Outlined.Translate,
                        iconTint = MaterialTheme.colorScheme.tertiary,
                        title = stringResource(R.string.bilingual_lyrics_title),
                        subtitle = stringResource(R.string.bilingual_lyrics_subtitle),
                        checked = bilingualOn,
                        onToggle = { bilingualOn = it; prefs.edit().putBoolean("bilingual_lyrics_enabled", it).apply() }
                    )
                )
                AnimatedVisibility(visible = enableOnlineLyrics, enter = expandVertically(tween(200)), exit = shrinkVertically(tween(200))) {
                    Column {
                        SettingsDivider()
                        var wordLyricsOn by remember { mutableStateOf(prefs.getBoolean("word_lyrics_enabled", true)) }
                        SettingToggleRow(
                            item = SettingToggleItem(
                                icon = Icons.Outlined.GraphicEq,
                                iconTint = MaterialTheme.colorScheme.tertiary,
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
                SettingsClickRow(icon = Icons.Outlined.FileOpen, iconTint = MaterialTheme.colorScheme.secondary, title = stringResource(R.string.action_batch_import_lrc), subtitle = stringResource(R.string.batch_import_lrc_subtitle), onClick = onBatchImportLrc)
            }

            // ── 三 音乐库 ────────────────────────────────────────────────────
            val libraryColor = MaterialTheme.colorScheme.tertiary
            SettingsSection(stringResource(R.string.settings_section_library), Icons.Outlined.LibraryMusic, libraryColor) {
                if (allowedFolders.isEmpty()) { Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Outlined.FolderOpen, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(12.dp)); Text(stringResource(R.string.scan_all_music_label), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) } }
                else { allowedFolders.forEachIndexed { i, folder -> if (i > 0) SettingsDivider(); Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Outlined.Folder, null, tint = libraryColor, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(12.dp)); Text(folder, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f), maxLines = 2); IconButton(onClick = { onFolderRemoved(folder) }, modifier = Modifier.size(36.dp)) { Icon(Icons.Default.Close, stringResource(R.string.action_remove), modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.outline) } } } }
                SettingsDivider()
                SettingsClickRow(icon = Icons.Outlined.CreateNewFolder, iconTint = libraryColor, title = stringResource(R.string.action_add_scan_path), subtitle = stringResource(R.string.add_scan_path_subtitle), onClick = { folderPickerLauncher.launch(null) })
                SettingsDivider()
                SettingsClickRow(icon = Icons.Outlined.Refresh, iconTint = libraryColor, title = stringResource(R.string.action_deep_rescan), subtitle = stringResource(R.string.deep_rescan_subtitle), onClick = onRescanLibrary)
                SettingsDivider()
                SettingsClickRow(
                    icon = Icons.Outlined.ContentCopy,
                    iconTint = libraryColor,
                    title = stringResource(R.string.action_clean_duplicates),
                    subtitle = stringResource(R.string.clean_duplicates_subtitle),
                    onClick = onFindDuplicates
                )
            }

            // ── 四 连接与同步 ──────────────────────────────────────────────────
            val syncColor = MaterialTheme.colorScheme.secondary
            SettingsSection(stringResource(R.string.settings_section_connectivity), Icons.Outlined.Wifi, syncColor) {
                SettingToggleRow(item = SettingToggleItem(icon = Icons.Outlined.Speaker, iconTint = syncColor, title = stringResource(R.string.pc_speaker_mode_title), subtitle = if (isPcMode) stringResource(R.string.pc_speaker_mode_listening) else stringResource(R.string.pc_speaker_mode_subtitle), checked = isPcMode, onToggle = onPcModeChange))
                SettingsDivider()
                SettingsClickRow(icon = Icons.Outlined.FolderSpecial, iconTint = syncColor, title = stringResource(R.string.sync_save_path_title), subtitle = if (savedFolderUriStr != null) stringResource(R.string.configured_label) else stringResource(R.string.no_download_location_set), onClick = onPickFolder)
                SettingsDivider()
                Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) { OutlinedTextField(value = pcServerIp, onValueChange = onPcServerIpChange, label = { Text(stringResource(R.string.pc_lan_ip_label)) }, leadingIcon = { Icon(Icons.Outlined.Computer, null, modifier = Modifier.size(20.dp)) }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp))
                    SettingsDivider()
// 接收开关
                    var receiveEnabled by remember {
                        mutableStateOf(prefs.getBoolean("auralis_receive_enabled", true))
                    }
                    SettingToggleRow(
                        item = SettingToggleItem(
                            icon     = Icons.Outlined.Inbox,
                            iconTint = syncColor,
                            title    = stringResource(R.string.accept_nearby_push_title),
                            subtitle = if (receiveEnabled) stringResource(R.string.accept_nearby_push_subtitle_on) else stringResource(R.string.accept_nearby_push_subtitle_off),
                            checked  = receiveEnabled,
                            onToggle = {
                                receiveEnabled = it
                                prefs.edit().putBoolean("auralis_receive_enabled", it).apply()
                            }
                        )
                    )
                    SettingsDivider()
                    SettingsClickRow(
                        icon     = Icons.Outlined.Wifi,
                        iconTint = syncColor,
                        title    = stringResource(R.string.nearby_auralis_title),
                        subtitle = stringResource(R.string.nearby_auralis_subtitle),
                        onClick  = onNearbyDevices
                    )}
            }

            var customCookie by remember {
                mutableStateOf(prefs.getString("netease_custom_cookie", "") ?: "")
            }

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
            ) {
                Column(modifier = Modifier.padding(20.dp)) {
                    Text(
                        stringResource(R.string.netease_cookie_auth_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        stringResource(R.string.netease_cookie_auth_body),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(14.dp))
                    OutlinedTextField(
                        value = customCookie,
                        onValueChange = {
                            customCookie = it
                            prefs.edit()
                                .putString("netease_custom_cookie", it)
                                // 这里必须打上真实的"改动时间"，DriveSyncManager 备份/合并 cookie
                                // 就是靠这个时间戳判断"哪一份更新"，而不是靠"哪次跑了备份"。
                                // key 要跟 DriveSyncManager.KEY_SETTINGS_UPDATED_AT 完全一致（"netease_cookie_updated_at"）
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

            // ── 云备份 ────────────────────────────────────────
            SettingsSection(stringResource(R.string.settings_section_backup), Icons.Outlined.CloudDownload, MaterialTheme.colorScheme.tertiary) {
                var driveAccount by remember { mutableStateOf(DriveSyncManager.getSignedInAccount(context)) }
                var isWorking by remember { mutableStateOf(false) }
                var lastBackupAt by remember { mutableStateOf(DriveSyncManager.lastBackupAt(context)) }
                var showRestoreConfirm by remember { mutableStateOf(false) }
                var autoBackupEnabled by remember { mutableStateOf(DriveSyncManager.isAutoBackupEnabled(context)) }
                val sdf = remember { java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.getDefault()) }

                val signInLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.StartActivityForResult()
                ) {
                    driveAccount = DriveSyncManager.getSignedInAccount(context)
                }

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
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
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
                                    if (checked) {
                                        // 刚打开开关那一刻，把 InvalidationTracker / SharedPreferences 监听器再注册一次兜底——
                                        // 理论上 Application.onCreate 已经注册过，这里只是防止极端情况下漏挂
                                        DriveSyncManager.startWatchingForChanges(context)
                                    }
                                }
                            )
                        }
                        Spacer(Modifier.height(12.dp))
                        // ── 备份口令：用它加密网易云 cookie 再上传，换设备要输入同一个口令 ──
                        var passphraseSet by remember { mutableStateOf(BackupPassphraseStore.isSet(context)) }
                        var needsPassphrase by remember {
                            mutableStateOf(context.getSharedPreferences("MusicSyncPrefs", android.content.Context.MODE_PRIVATE)
                                .getBoolean(DriveSyncManager.KEY_COOKIE_NEEDS_PASSPHRASE, false))
                        }
                        var showPassphraseDialog by remember { mutableStateOf(false) }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(stringResource(R.string.backup_passphrase_title), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                Text(
                                    stringResource(
                                        when {
                                            needsPassphrase -> R.string.backup_passphrase_needed
                                            passphraseSet   -> R.string.backup_passphrase_on
                                            else            -> R.string.backup_passphrase_off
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
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text(if (isWorking) stringResource(R.string.backup_in_progress) else stringResource(R.string.action_backup_now))
                            }
                            OutlinedButton(
                                onClick = { showRestoreConfirm = true },
                                enabled = !isWorking,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text(stringResource(R.string.action_restore_backup))
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        TextButton(onClick = {
                            DriveSyncManager.signOut(context) { driveAccount = null }
                        }) {
                            Text(stringResource(R.string.action_sign_out), color = MaterialTheme.colorScheme.error)
                        }
                    }
                }

                if (showRestoreConfirm) {
                    AlertDialog(
                        onDismissRequest = { showRestoreConfirm = false },
                        title = { Text(stringResource(R.string.confirm_restore_title)) },
                        text = { Text(stringResource(R.string.confirm_restore_body)) },
                        confirmButton = {
            ApplyDialogBlur() // 统一的"背后模糊"（Android 12+），和均衡器对话框一致

                            TextButton(onClick = {
                                showRestoreConfirm = false
                                isWorking = true
                                scope.launch {
                                    val error = DriveSyncManager.restore(context)
                                    isWorking = false
                                    Toast.makeText(
                                        context,
                                        error ?: context.getString(R.string.restore_success),
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                            }) { Text(stringResource(R.string.action_restore_backup)) }
                        },
                        dismissButton = {
                            TextButton(onClick = { showRestoreConfirm = false }) { Text(stringResource(R.string.action_cancel)) }
                        }
                    )
                }
            }

            SettingsSection(stringResource(R.string.settings_section_other), Icons.Outlined.MoreHoriz, MaterialTheme.colorScheme.outline) {
                SettingsClickRow(icon = Icons.Outlined.Bedtime, iconTint = MaterialTheme.colorScheme.tertiary, title = stringResource(R.string.sleep_timer_title), subtitle = stringResource(R.string.sleep_timer_subtitle), onClick = onShowSleepTimer)
                SettingsDivider()
                // ── 语言切换：中文 / English ──
                val currentLang by LocalizationManager.language.collectAsState()
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Outlined.Language, null, tint = MaterialTheme.colorScheme.outline, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.language_label), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                        Text(
                            stringResource(R.string.language_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        AppLanguage.entries.forEach { lang ->
                            FilterChip(
                                selected = currentLang == lang,
                                onClick = {
                                    LocalizationManager.setLanguage(context, lang)
                                    // 光改偏好设置不够——弹窗(AlertDialog/Dialog)拿到的是
                                    // Activity attachBaseContext 时那份 Resources，
                                    // 必须让 Activity 重新走一遍生命周期才能让所有窗口都刷新。
                                    activity.recreate()
                                },
                                label = { Text(lang.displayName) }
                            )
                        }
                    }
                }
                SettingsDivider()
                SettingsClickRow(
                    icon     = Icons.Outlined.Info,
                    iconTint = MaterialTheme.colorScheme.outline,
                    title    = stringResource(R.string.about_title),
                    subtitle = stringResource(R.string.about_subtitle),
                    onClick  = onAbout
                )
            }
            Spacer(Modifier.height(32.dp))
        }
    }
}

// ── 子组件 ────────────────────────────────────────────────────────────────────

@Composable
fun ThemePickerGrid(context: Context) {
    val currentPreset by ThemeManager.preset.collectAsState()
    val artworkPrimary by ThemeManager.artworkPrimary.collectAsState()
    val customHue by ThemeManager.customHue.collectAsState()
    val forceDark by ThemeManager.forceDark.collectAsState()
    val isDark = forceDark ?: isSystemInDarkTheme()

    val presets = buildList {
        add(Triple(AuralisPreset.DYNAMIC, artworkPrimary, stringResource(R.string.theme_dynamic_cover)))
        // 跟随壁纸取色只有安卓 12（S）以上才有这套系统 API，低版本设备压根不显示这个选项，
        // 不然点了也是退化成黑曜石，等于挂了个假选项在那
        if (ThemeManager.isMaterialYouSupported()) {
            val materialYouAccent = ThemeManager.buildScheme(AuralisPreset.MATERIAL_YOU, artworkPrimary, customHue, isDark, context).primary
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

    val rows = presets.chunked(2)
    Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(horizontal = 16.dp)) {
        rows.forEach { row ->
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { (preset, color, subtitle) ->
                    ThemePresetCard(
                        preset = preset, accentColor = color, subtitle = subtitle, artworkPrimary = artworkPrimary, customHue = customHue, isDark = isDark, previewContext = context,
                        isSelected = currentPreset == preset, onSelect = { ThemeManager.setPreset(preset, context) }, modifier = Modifier.weight(1f)
                    )
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun backgroundModeDisplayName(mode: BackgroundMode): String = when (mode) {
    BackgroundMode.STATIC     -> stringResource(R.string.bgmode_static)
    BackgroundMode.BREATHING  -> stringResource(R.string.bgmode_breathing)
    BackgroundMode.FLUID      -> stringResource(R.string.bgmode_fluid)
    BackgroundMode.HORIZON    -> stringResource(R.string.bgmode_horizon)
    BackgroundMode.CLASSIC_EQ -> stringResource(R.string.bgmode_classic_eq)
    BackgroundMode.STARDUST   -> stringResource(R.string.bgmode_stardust)
    BackgroundMode.AURORA     -> stringResource(R.string.bgmode_aurora)
}

@Composable
private fun presetDisplayName(preset: AuralisPreset): String = when (preset) {
    AuralisPreset.DYNAMIC  -> stringResource(R.string.preset_name_dynamic)
    AuralisPreset.MATERIAL_YOU -> stringResource(R.string.preset_name_material_you)
    AuralisPreset.OBSIDIAN -> stringResource(R.string.preset_name_obsidian)
    AuralisPreset.MIDNIGHT -> stringResource(R.string.preset_name_midnight)
    AuralisPreset.AMBER    -> stringResource(R.string.preset_name_amber)
    AuralisPreset.ROSE     -> stringResource(R.string.preset_name_rose)
    AuralisPreset.JADE     -> stringResource(R.string.preset_name_jade)
    AuralisPreset.AURORA   -> stringResource(R.string.preset_name_aurora)
    AuralisPreset.VIOLET   -> stringResource(R.string.preset_name_violet)
    AuralisPreset.SOLAR    -> stringResource(R.string.preset_name_solar)
    AuralisPreset.CUSTOM   -> stringResource(R.string.preset_name_custom)
}

@Composable
private fun ThemePresetCard(
    preset: AuralisPreset, accentColor: Color, subtitle: String, artworkPrimary: Color, customHue: Float, isDark: Boolean, isSelected: Boolean, onSelect: () -> Unit, modifier: Modifier = Modifier, previewContext: Context? = null
) {
    val borderColor by animateColorAsState(targetValue = if (isSelected) accentColor else MaterialTheme.colorScheme.outline.copy(alpha = 0.3f), label = "border")
    val bgColor by animateColorAsState(targetValue = if (isSelected) accentColor.copy(alpha = 0.08f) else Color.Transparent, label = "bg")

    Surface(onClick = onSelect, modifier = modifier, shape = RoundedCornerShape(14.dp), color = bgColor, border = BorderStroke(width = if (isSelected) 1.5.dp else 0.5.dp, color = borderColor)) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(modifier = Modifier.size(22.dp).clip(CircleShape).background(accentColor))
                val bgPreview = ThemeManager.buildScheme(preset, artworkPrimary, customHue, isDark, previewContext).background
                Box(modifier = Modifier.weight(1f).height(22.dp).clip(RoundedCornerShape(4.dp)).background(bgPreview))
                if (isSelected) { Icon(Icons.Default.Check, null, modifier = Modifier.size(16.dp), tint = accentColor) }
            }
            Spacer(Modifier.height(8.dp))
            Text(presetDisplayName(preset), style = MaterialTheme.typography.bodyMedium, fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal, color = if (isSelected) accentColor else MaterialTheme.colorScheme.onSurface)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f))
        }
    }
}

@Composable
private fun SettingsSection(title: String, icon: ImageVector, iconTint: Color, content: @Composable ColumnScope.() -> Unit) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 4.dp, bottom = 8.dp)) {
            Box(modifier = Modifier.size(28.dp).clip(CircleShape).background(iconTint.copy(alpha = 0.12f)), contentAlignment = Alignment.Center) { Icon(icon, null, tint = iconTint, modifier = Modifier.size(16.dp)) }
            Spacer(Modifier.width(8.dp))
            Text(title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f), tonalElevation = 1.dp, modifier = Modifier.fillMaxWidth()) { Column(content = content) }
    }
}

@Composable
private fun SettingToggleRow(item: SettingToggleItem) {
    val targetTint = if (item.enabled && item.checked) item.iconTint else MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
    val iconTint by animateColorAsState(targetTint, label = "iconTint")

    Row(modifier = Modifier.fillMaxWidth().clickable(enabled = item.enabled) { item.onToggle(!item.checked) }.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(item.icon, null, tint = iconTint, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(item.title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, color = if (item.enabled) Color.Unspecified else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f))
            Text(item.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (item.enabled) 1f else 0.4f), lineHeight = 16.sp)
        }
        Spacer(Modifier.width(8.dp))
        Switch(
            checked = item.checked, onCheckedChange = { item.onToggle(it) }, enabled = item.enabled,
            colors = SwitchDefaults.colors(checkedThumbColor = MaterialTheme.colorScheme.onPrimary, checkedTrackColor = item.iconTint, checkedBorderColor = item.iconTint)
        )
    }
}

@Composable
private fun SettingsClickRow(icon: ImageVector, iconTint: Color, title: String, subtitle: String, onClick: () -> Unit) {
    Row(modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = iconTint, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(Icons.Default.ChevronRight, null, tint = MaterialTheme.colorScheme.outline, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun SettingsDivider() { HorizontalDivider(modifier = Modifier.padding(start = 52.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)) }