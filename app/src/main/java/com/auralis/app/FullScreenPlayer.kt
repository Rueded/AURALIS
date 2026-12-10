package com.auralis.app

import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import android.Manifest
import android.content.ComponentName
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.media.audiofx.Equalizer
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.util.LruCache
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.clip
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.palette.graphics.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.text.style.TextOverflow
import android.media.AudioManager
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.ui.unit.IntOffset
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.geometry.Offset
import androidx.activity.result.IntentSenderRequest
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import kotlinx.coroutines.isActive // 确保引入了 isActive
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlin.math.pow
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.graphics.drawscope.DrawScope // 确保绘图作用域被识别
// 如果 drawRect 还是红的，补上这个：
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import android.util.Log
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Audiotrack
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Analytics
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Headset
import com.auralis.app.AudioQualityAnalysis
import com.auralis.app.VisualizerData
import com.auralis.app.PlayerStateHolder.dominantColor
import com.auralis.app.ui.theme.AuralisTheme
import kotlin.apply
@androidx.media3.common.util.UnstableApi
@OptIn(ExperimentalMaterial3Api::class, androidx.compose.animation.ExperimentalAnimationApi::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class, androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.animation.ExperimentalSharedTransitionApi::class)
@Composable
fun FullScreenPlayer(
    title: String, artist: String, isPlaying: Boolean, artwork: ByteArray?, audioPath: String,
    mediaController: MediaController?, repeatMode: Int, shuffleMode: Boolean,
    sleepTimerSeconds: Long, audioManager: AudioManager,
    isFavorite: Boolean,
    onFavoriteClick: () -> Unit,
    onSleepTimerClick: () -> Unit, onBackClick: () -> Unit, onArtistClick: (String) -> Unit,
    onSetSleepTimer: ((Long) -> Unit)? = null,
    // 封面共享元素（迷你播放器 ↔ 全屏）：由 MusicAppScreen 的 SharedTransitionLayout 传进来
    coverSharedModifier: Modifier = Modifier
) {
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            // 核心修复：添加拦截盾牌
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null // 去掉点击时的涟漪效果，让背景板看起来是静态的
            ) {
                // 内部留空，目的是拦截并消耗掉点击事件，不让它传给背后的首页列表
            }
            .background(MaterialTheme.colorScheme.surface)
    ) {
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        // 触感反馈统一入口——播放/暂停、切歌、收藏这些核心交互都从这里发反馈，
        // 之前整个项目一次都没用过触感，这是最先接入的几个高曝光交互点
        val haptics = rememberAuralisHaptics()
        // 之前这里用 LocalConfiguration.current.orientation 判断横竖屏，
        // 但这台设备上无论怎么转屏幕，读到的值好像都不会变化（不确定是哪一层没有正确
        // 传播 Configuration 更新）。直接测量 BoxWithConstraints 给出的实际可用宽高，
        // 宽度 > 高度就是横屏——这个值一定跟着真实布局尺寸走，不会有任何中间层能把它冻住。
        val isLandscape = maxWidth > maxHeight
        val activity = LocalActivity.current
        val fallbackColors = remember(audioPath) { generateElegantColors(audioPath) }

        // 智能断点：判断当前设备是否为“高度极其受限”的手机横屏
        val isCompactLandscape = isLandscape && maxHeight < 500.dp

        val prefs =
            remember { context.getSharedPreferences("MusicSyncPrefs", Context.MODE_PRIVATE) }
        var isKeepScreenOn by remember { mutableStateOf(prefs.getBoolean("keep_screen_on", false)) }

        DisposableEffect(isKeepScreenOn) {
            val window = activity?.window
            if (isKeepScreenOn) {
                window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            } else {
                window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            onDispose { window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
        }

        LaunchedEffect(isKeepScreenOn) {
            prefs.edit().putBoolean("keep_screen_on", isKeepScreenOn).apply()
        }

        val positionState = remember { mutableLongStateOf(0L) }
        var duration by remember { mutableLongStateOf(0L) }
        var isDraggingSlider by remember { mutableStateOf(false) }
        var sliderProgress by remember { mutableFloatStateOf(0f) }
        var dragStartProgress by remember { mutableFloatStateOf(0f) }
        var seekHoldUntilMs by remember { mutableLongStateOf(0L) }
        val scrubState = remember { CoverScrubState() }

        var spec by remember { mutableStateOf<AudioSpec?>(null) }
        var detailedInfo by remember { mutableStateOf("") }
        var songDetailsInfo by remember { mutableStateOf<SongDetailsInfo?>(null) }

        var lrcLines by remember { mutableStateOf<List<LrcLine>>(emptyList()) }
        // 不管这份歌词是本地解析还是在线抓的，只要在全屏播放器这边更新了，
        // 就顺手同步一份到全局状态里，这样悬浮歌词 overlay（不需要打开全屏播放器）也能用上。
        LaunchedEffect(lrcLines, audioPath) {
            PlayerStateHolder.updateLyrics(audioPath, lrcLines)
        }
        var showLyrics by remember { mutableStateOf(false) }
        var isFullscreenLyrics by remember { mutableStateOf(false) }
        var lyricsSource by remember { mutableStateOf(LyricsSource.LOCAL) }
        // 纯音乐占位歌词（"纯音乐，请欣赏"）当作无歌词处理（设置里可关）
        var lyricsInstrumental by remember { mutableStateOf(false) }
        // 逐字歌词的获取情况（见 LyricsResult.wordInfo）：用于"歌词来源"小弹窗里解释为什么没有逐字
        var lyricsWordInfo by remember { mutableStateOf("") }
        var sourceChipVisible by remember { mutableStateOf(false) }
        val hideInstrumental = rememberPrefBoolean(prefs, "instrumental_as_no_lyrics", true)
        var showTranslation by remember { mutableStateOf(prefs.getBoolean("bilingual_lyrics_enabled", true)) }
        var showWords by remember { mutableStateOf(prefs.getBoolean("word_lyrics_enabled", true)) }
        // 迷你歌词显示：original 原文 / translation 译文 / both 双语两行
        var miniLyricMode by remember { mutableStateOf(prefs.getString("mini_lyric_mode", "original") ?: "original") }
        var showLyricSettings by remember { mutableStateOf(false) }
        // 切歌时封面滑动的方向：1 = 下一首（新封面从右边滑入、旧封面向左滑出），-1 = 上一首（反过来）。
        // 用户点上一首 / 下一首、滑动封面时先设置它，再切歌；自动播放下一首时保持默认 1。
        var coverSlideDir by remember { mutableIntStateOf(1) }
        LaunchedEffect(audioPath) { delay(900); coverSlideDir = 1 }
        // 首次打开全屏播放器时出一次操作说明（设置里可以重新打开）
        var showTutorial by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            if (!prefs.getBoolean("player_tutorial_seen_v1", false)) { delay(900); showTutorial = true }
        }
        // 点迷你歌词直接进全屏歌词时置位：全屏歌词里再点一次就直接回封面页
        var lyricsEnteredFromMini by remember { mutableStateOf(false) }
        var lyricsViewportPx by remember { mutableIntStateOf(0) }
        fun onLyricsTap() {
            if (lyricsEnteredFromMini && isFullscreenLyrics) {
                lyricsEnteredFromMini = false; isFullscreenLyrics = false; showLyrics = false
            } else isFullscreenLyrics = !isFullscreenLyrics
        }
        // 每首歌各自保存的歌词时间偏移（毫秒，正数 = 歌词提前）
        val lyricOffsetKey = "lyric_offset_${audioPath.hashCode()}"
        var lyricOffsetMs by remember(audioPath) { mutableLongStateOf(prefs.getLong(lyricOffsetKey, 0L)) }
        var showDeleteLyricsConfirm by remember { mutableStateOf(false) }
        var showLyricsSelectorDialog by remember { mutableStateOf(false) }
        var showCoverSelectorDialog by remember { mutableStateOf(false) }
        var isSearchingCovers by remember { mutableStateOf(false) }
        var coverSearchKeyword by remember { mutableStateOf("") }
        var coverCandidates by remember { mutableStateOf<List<CoverCandidate>>(emptyList()) }
        var lyricsSearchKeyword by remember { mutableStateOf("") }
        var isSearchingLyrics by remember { mutableStateOf(false) }
        var lyricsCandidatesGrouped by remember { mutableStateOf<Map<String, List<LyricCandidate>>>(emptyMap()) }
        var lyricsMatchQuery by remember { mutableStateOf<LyricsQuery?>(null) }

        var isDetectingSpectrogram by remember { mutableStateOf(false) }
        var isFullTrackDetecting by remember { mutableStateOf(false) }
        var detectionProgress by remember { mutableFloatStateOf(0f) }
        var spectrogramResult by remember { mutableStateOf<SpectrogramGenerator.Result?>(null) }
        var showSpectrogramViewer by remember { mutableStateOf(false) }

        val prefKeySkipDelete  = "skip_delete_lyrics_confirm"
        var skipDeleteConfirm  by remember { mutableStateOf(prefs.getBoolean(prefKeySkipDelete,  false)) }

        var coverRefreshNonce by remember { mutableIntStateOf(0) }
        var coverForceNetwork by remember { mutableStateOf(false) }
        var showAodOverlay by remember { mutableStateOf(false) }
        var showShareToNearbySheet by remember { mutableStateOf(false) }
        var showListenTogetherPicker by remember { mutableStateOf(false) }
        var showShareCardSheet by remember { mutableStateOf(false) }
        var shareCardInitialLyricIndex by remember { mutableStateOf<Int?>(null) }

        LaunchedEffect(audioPath) {
            songDetailsInfo = null
            spectrogramResult = null
            isDetectingSpectrogram = false
            isFullTrackDetecting = false
            detectionProgress = 0f
            showSpectrogramViewer = false
            if (audioPath.isNotBlank()) {
                val cached = SpectrogramGenerator.loadCached(audioPath, context)
                if (cached != null && spectrogramResult == null) {
                    spectrogramResult = cached
                }
            }
        }

        val doDeleteLyrics: () -> Unit = {
            scope.launch(Dispatchers.IO) {
                OnlineLyricsRepository.banCurrentLyrics(audioPath, context)
                OnlineLyricsRepository.clearCache(audioPath, context)
                CoverArtCache.invalidate(context, audioPath)
                withContext(Dispatchers.Main) {
                    lrcLines = emptyList()
                    lyricsSource = LyricsSource.LOCAL
                    coverForceNetwork = true
                    coverRefreshNonce++
                    android.widget.Toast.makeText(context, context.getString(R.string.lyrics_cache_cleared), android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        }
        val enableOnlineLyrics = rememberPrefBoolean(prefs, "enable_online_lyrics", true)
        val listState = rememberLazyListState()
        val isUserDraggingLyrics by listState.interactionSource.collectIsDraggedAsState()
        val externalLyricsInteraction = remember { MutableInteractionSource() }
        val isExternalDraggingLyrics by externalLyricsInteraction.collectIsDraggedAsState()
        val anyLyricsDragging = isUserDraggingLyrics || isExternalDraggingLyrics
        var isLyricsPausedForInteraction by remember { mutableStateOf(false) }
        val lyricsBlurModePref = rememberPrefString(prefs, "lyrics_blur_mode", "next")
        LaunchedEffect(anyLyricsDragging) {
            if (anyLyricsDragging) {
                isLyricsPausedForInteraction = true
            } else if (isLyricsPausedForInteraction) {
                delay(2800)
                isLyricsPausedForInteraction = false
            }
        }

        var showInfoDialog by remember { mutableStateOf(false) }
        var showTagEditor by remember { mutableStateOf(false) }
        var showEqDialog by remember { mutableStateOf(false) }
        var showQualitySheet by remember { mutableStateOf(false) }
        var showOutputDeviceSheet by remember { mutableStateOf(false) }
        var showSpeedSheet by remember { mutableStateOf(false) }
        var showSleepTimerSheet by remember { mutableStateOf(false) }
        var showArtistPickerSheet by remember { mutableStateOf(false) }
        var artistPickerChoices by remember { mutableStateOf<List<String>>(emptyList()) }
        val handleArtistTap: (String) -> Unit = { rawArtist ->
            if (prefs.getBoolean("split_multi_artists", true)) {
                val split = ArtistSplitter.split(rawArtist)
                if (split.size > 1) {
                    artistPickerChoices = split
                    showArtistPickerSheet = true
                } else {
                    onArtistClick(split.firstOrNull() ?: rawArtist)
                }
            } else {
                onArtistClick(rawArtist)
            }
        }
        var moreToolsExpanded by remember { mutableStateOf(false) }
        var queueOpen by remember { mutableStateOf(false) }
        var lyricsLoading by remember { mutableStateOf(true) }
        // 平板"有歌词 / 无歌词"布局以最后一次"加载完成"的结果为准——切歌加载期间保持原样，避免"暂无歌词"一闪而过
        var tabletNoLyrics by remember { mutableStateOf(false) }
        LaunchedEffect(lrcLines, lyricsLoading) {
            if (!lyricsLoading) tabletNoLyrics = lrcLines.isEmpty()
            else if (lrcLines.isNotEmpty()) tabletNoLyrics = false
        }
        var toolsExpanded by remember { mutableStateOf(false) }
        var toolsInteractionTick by remember { mutableIntStateOf(0) }
        var toolsHolding by remember { mutableStateOf(false) }
        // 工具图标展开后：按住查看说明或操作期间暂停倒计时，松手/无操作 6.5 秒后自动收回
        LaunchedEffect(toolsExpanded, toolsInteractionTick, toolsHolding) {
            if (toolsExpanded && !toolsHolding) {
                delay(6500)
                toolsExpanded = false
            }
        }

        var lyricsFontSize by remember { mutableFloatStateOf(prefs.getFloat("lyrics_font_size", 20f)) }

        // 用户调整 A- / A+ 字号后立即持久化
        LaunchedEffect(lyricsFontSize) {
            prefs.edit().putFloat("lyrics_font_size", lyricsFontSize).apply()
        }
        var playbackSpeed by rememberSaveable {
            mutableFloatStateOf(mediaController?.playbackParameters?.speed ?: prefs.getFloat("playback_speed", 1.0f))
        }
        LaunchedEffect(mediaController?.playbackParameters) {
            val currentSpeed = mediaController?.playbackParameters?.speed
            if (currentSpeed != null && currentSpeed > 0f && currentSpeed != playbackSpeed) {
                playbackSpeed = currentSpeed
            }
        }
        var abLoopStart by remember { mutableLongStateOf(-1L) }
        var abLoopEnd by remember { mutableLongStateOf(-1L) }

        // ── Removed Audio quality badge state ──

        val maxVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).toFloat()
        var currentVolume by remember {
            mutableFloatStateOf(
                audioManager.getStreamVolume(
                    AudioManager.STREAM_MUSIC
                ).toFloat()
            )
        }
        var isDraggingVolume by remember { mutableStateOf(false) }
        var preMuteVolume by remember { mutableFloatStateOf(maxVolume / 3f) }

        DisposableEffect(context, audioManager) {
            val volReceiver = object : android.content.BroadcastReceiver() {
                override fun onReceive(ctx: Context?, intent: Intent?) {
                    if (!isDraggingVolume) {
                        currentVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat()
                    }
                }
            }
            val filter = android.content.IntentFilter("android.media.VOLUME_CHANGED_ACTION")
            androidx.core.content.ContextCompat.registerReceiver(
                context,
                volReceiver,
                filter,
                androidx.core.content.ContextCompat.RECEIVER_EXPORTED
            )
            onDispose {
                try { context.unregisterReceiver(volReceiver) } catch (_: Exception) {}
            }
        }

        val rawDominantColor by PlayerStateHolder.dominantColor.collectAsState()
        val albumPalette by PlayerStateHolder.albumPalette.collectAsState()
        // 背景色过渡完全交给 ReactiveBackground 内部零重组 drawBehind Animatable 跑满 60/120fps；
        // 这里也用连续 Animatable，且只在需要它的局部组件里读取，避免 4000 行全屏播放器每帧整树重组。
        val targetDominantColor = rawDominantColor ?: MaterialTheme.colorScheme.primaryContainer
        val accentColorAnim = remember { Animatable(targetDominantColor) }
        LaunchedEffect(targetDominantColor) {
            if (accentColorAnim.value != targetDominantColor) {
                accentColorAnim.animateTo(targetDominantColor, tween(850, easing = FastOutSlowInEasing))
            }
        }


        val currentLyricIndex by remember(lrcLines, lyricOffsetMs) {
            derivedStateOf {
                if (lrcLines.isEmpty()) -1
                else lrcLines.indexOfLast { it.timeMs <= positionState.longValue + lyricOffsetMs }.coerceAtLeast(0)
            }
        }

// 当前激活的时间戳（用于让同时间戳的所有行都高亮）
        val currentActiveTimeMs = remember(currentLyricIndex, lrcLines) {
            lrcLines.getOrNull(currentLyricIndex)?.timeMs ?: -1L
        }
        // 歌词列表上下各留"半个可视区高度"的空白，这样任何一行（包括第一行和最后一行）都能滚到正中间
        val lyricsDensity = androidx.compose.ui.platform.LocalDensity.current
        val lyricsVerticalPadding = with(lyricsDensity) { (lyricsViewportPx / 2f).toDp() - 24.dp }.coerceAtLeast(24.dp)
        // 手机横屏保持固定基准字号，进全屏歌词时通过 GPU 缩放平滑放大，避免逐帧重排文本卡顿
        val lyricsEffectiveFont = if (isCompactLandscape) lyricsFontSize * 0.85f else lyricsFontSize

        val lrcPickerInPlayer =
            rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
                if (uri != null) {
                    scope.launch(Dispatchers.IO) {
                        try {
                            val inputStream = context.contentResolver.openInputStream(uri)
                            val lrcFile = File(
                                File(audioPath).parent,
                                "${File(audioPath).nameWithoutExtension}.lrc"
                            )
                            inputStream?.use { input ->
                                lrcFile.outputStream()
                                    .use { output -> output.write(input.readBytes()) }
                            }
                            val newLines = LrcParser.parse(audioPath)
                            withContext(Dispatchers.Main) {
                                lrcLines = newLines; Toast.makeText(
                                context,
                                context.getString(R.string.lyrics_import_success),
                                Toast.LENGTH_SHORT
                            ).show()
                            }
                        } catch (e: Exception) {
                            withContext(Dispatchers.Main) {
                                Toast.makeText(
                                    context,
                                    context.getString(R.string.import_failed),
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    }
                }
            }

        LaunchedEffect(
            currentLyricIndex,
            isLyricsPausedForInteraction,
            isPlaying,
            isFullscreenLyrics,
            isLandscape,
            isCompactLandscape,
            lyricsViewportPx
        ) {
            if (isLyricsPausedForInteraction || currentLyricIndex < 0 || lrcLines.isEmpty() || isDraggingSlider || lyricsViewportPx <= 0) return@LaunchedEffect
            // 先让目标行被测量出来（不可见就直接跳过去），再按它的真实高度精确定位：
            // - 放得下的行：垂直居中；
            // - 比可视区还高的长句：顶部对齐到 6% 处，保证句子开头完整可见，不会被控制键挡住。
            var item = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == currentLyricIndex }
            if (item == null) {
                listState.scrollToItem(currentLyricIndex)
                item = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == currentLyricIndex }
            }
            val target = item ?: return@LaunchedEffect
            val info = listState.layoutInfo
            val viewport = (info.viewportEndOffset - info.viewportStartOffset).toFloat()
            val desiredTop = if (target.size >= viewport * 0.85f) viewport * 0.06f else (viewport - target.size) / 2f
            // item.offset 是相对"内容区起点"的；列表有上下内边距时 viewportStartOffset 是负的内边距，
            // 所以屏幕上的真实位置要减去它。以前漏了这一步，当前行会整体偏下约半个屏幕。
            val screenTop = (target.offset - info.viewportStartOffset).toFloat()
            listState.animateScrollBy(screenTop - desiredTop)
        }

        LaunchedEffect(mediaController) {
            while (true) {
                val now = android.os.SystemClock.elapsedRealtime()
                if (!isDraggingSlider && !scrubState.isDragging && now >= seekHoldUntilMs) {
                    val pos = mediaController?.currentPosition ?: 0L
                    positionState.longValue = pos
                    duration = mediaController?.duration?.coerceAtLeast(1L) ?: 1L
                    if (abLoopStart >= 0 && abLoopEnd > abLoopStart && pos >= abLoopEnd) mediaController?.seekTo(
                        abLoopStart
                    )
                }
                delay(300L)
            }
        }

        LaunchedEffect(audioPath) {
            // ── 1. 瞬间清空 UI 状态，绝不拖泥带水 ──
            showLyrics = false
            isFullscreenLyrics = false
            abLoopStart = -1L
            abLoopEnd = -1L
            lrcLines = emptyList()
            lyricsLoading = true
            lyricsInstrumental = false
            lyricsWordInfo = ""
            lyricsSource = LyricsSource.LOCAL

            // ── 赛道 A：歌词专属处理协程 ──
            launch(Dispatchers.IO) {
                // 1. 毫无延迟地优先读取本地 LRC！
                val localLines = LrcParser.parse(audioPath)
                if (localLines.isNotEmpty()) {
                    withContext(Dispatchers.Main) {
                        val inst = hideInstrumental && LyricsMatcher.isInstrumentalPlaceholder(localLines)
                        lrcLines = if (inst) emptyList() else localLines
                        lyricsInstrumental = inst
                        lyricsSource = LyricsSource.LOCAL
                        lyricsLoading = false
                    }
                } else if (enableOnlineLyrics) {
                    // 2. 本地没有，准备联网。 启动 500ms 防抖！
                    // 如果快速切歌，这个 launch 就会被取消，绝对不会发错请求
                    delay(500)

                    // 3.  核心修复：坚决不用外面传进来的可能过期的 title/artist！
                    // 直接去数据库里通过路径查出这首歌真正的名字！
                    val dbSong = AppDatabase.getDatabase(context).songDao().getSongByPath(audioPath)
                    val safeTitle = dbSong?.title ?: title
                    val safeArtist = dbSong?.artist ?: artist

                    val result = OnlineLyricsRepository.getLyrics(
                        audioPath = audioPath,
                        title = safeTitle,
                        artist = safeArtist,
                        context = context,
                        durationMs = dbSong?.duration ?: 0L
                    )
                    withContext(Dispatchers.Main) {
                        val inst = hideInstrumental && LyricsMatcher.isInstrumentalPlaceholder(result.lines)
                        lrcLines = if (inst) emptyList() else result.lines
                        lyricsInstrumental = inst
                        lyricsWordInfo = result.wordInfo
                        lyricsSource = result.source
                        lyricsLoading = false
                    }
                } else {
                    withContext(Dispatchers.Main) { lyricsLoading = false }
                }
            }

            withContext(Dispatchers.IO) {
                val r = MediaMetadataRetriever()
                try {
                    // 1. 【核心优化】所有的耗时读取全在这里进行，删掉外面多余的查询
                    val songDao = AppDatabase.getDatabase(context).songDao()
                    val dbSong = songDao.getSongByPath(audioPath)

                    // 优先使用数据库里 jaudiotagger 解析出的精准数据（0 表示未知/有损）
                    var dbBits = dbSong?.bitDepth ?: 0
                    var dbSampleRate = dbSong?.samplingRate ?: 0
                    val dbGain = dbSong?.replayGain ?: 0f

                    // 提取听歌足迹数据
                    val playCount = dbSong?.playCount ?: 0
                    val lastPlayedMs = dbSong?.lastPlayed ?: 0L

                    val physicalAudioPath = CueSheetParser.sourcePath(audioPath)
                    val isDsd = DsdParser.isDsdPath(physicalAudioPath)
                    val dsdHeader = if (isDsd) DsdParser.parseHeader(physicalAudioPath) else null
                    val dsdTags = if (isDsd) DsdParser.readTags(physicalAudioPath) else null

                    var br = 0L
                    var albumStr = context.getString(R.string.unknown_album)
                    var genreStr = context.getString(R.string.unknown_genre)
                    var yearStr = context.getString(R.string.unknown_year)
                    var durationMs = dbSong?.duration?.takeIf { it > 0L && CueSheetParser.isCueTrack(audioPath) } ?: 0L
                    var ch = 2
                    var isAudioVivid = false

                    if (dsdHeader != null) {
                        dbBits = 1
                        dbSampleRate = dsdHeader.sampleRate
                        ch = dsdHeader.channelCount
                        br = dsdHeader.sampleRate.toLong() * dsdHeader.channelCount
                        if (durationMs <= 0L) durationMs = dsdHeader.durationMs
                        albumStr = dbSong?.album?.takeIf { it.isNotBlank() } ?: dsdTags?.album?.takeIf { it.isNotBlank() } ?: context.getString(R.string.unknown_album)
                    } else {
                        r.setDataSource(physicalAudioPath)

                        // 现场解析变动参数
                        br = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toLongOrNull() ?: 0L
                        albumStr = dbSong?.album?.takeIf { it.isNotBlank() && CueSheetParser.isCueTrack(audioPath) }
                            ?: r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)?.trim()?.takeIf { it.isNotBlank() }
                            ?: context.getString(R.string.unknown_album)
                        genreStr = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_GENRE)?.trim()?.takeIf { it.isNotBlank() } ?: context.getString(R.string.unknown_genre)
                        yearStr = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_YEAR)?.trim()?.takeIf { it.isNotBlank() } ?: context.getString(R.string.unknown_year)
                        if (durationMs <= 0L) {
                            durationMs = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                        }

                        // 检测声道、Audio Vivid 与采样率/位深兜底
                        if (dbBits <= 0) {
                            try {
                                java.util.logging.Logger.getLogger("org.jaudiotagger").level = java.util.logging.Level.OFF
                                val hdr = org.jaudiotagger.audio.AudioFileIO.read(java.io.File(physicalAudioPath)).audioHeader
                                if (hdr.bitsPerSample > 0) dbBits = hdr.bitsPerSample
                                if (dbSampleRate <= 0 && hdr.sampleRateAsNumber > 0) dbSampleRate = hdr.sampleRateAsNumber
                            } catch (_: Exception) {}
                        }
                        val extractor = android.media.MediaExtractor()
                        try {
                            extractor.setDataSource(physicalAudioPath)
                            for (i in 0 until extractor.trackCount) {
                                val fmt = extractor.getTrackFormat(i)
                                val mime = fmt.getString(android.media.MediaFormat.KEY_MIME) ?: ""
                                if (mime.startsWith("audio/")) {
                                    if (fmt.containsKey(android.media.MediaFormat.KEY_CHANNEL_COUNT)) {
                                        ch = fmt.getInteger(android.media.MediaFormat.KEY_CHANNEL_COUNT)
                                    }
                                    if (dbSampleRate <= 0 && fmt.containsKey(android.media.MediaFormat.KEY_SAMPLE_RATE)) {
                                        dbSampleRate = fmt.getInteger(android.media.MediaFormat.KEY_SAMPLE_RATE)
                                    }
                                    if (mime.contains("av3a", true)) isAudioVivid = true
                                }
                            }
                        } catch (e: Exception) {
                            android.util.Log.w("Player", "MediaExtractor parse failed: ${e.message}")
                        } finally {
                            extractor.release()
                        }
                    }

                    // 2. 更新 Spec 状态
                    spec = AudioSpec(
                        format = if (isAudioVivid) "flac" else physicalAudioPath, // 后面展示时我们会截取后缀
                        bitRate = br,
                        sampleRate = dbSampleRate,
                        bitDepth = dbBits,
                        channels = if (isAudioVivid) 12 else ch
                    )

                    // 3. 准备格式化文件数据与时间数据
                    val file = java.io.File(physicalAudioPath)
                    val sizeStr = String.format(java.util.Locale.US, "%.2f MB", file.length() / (1024.0 * 1024.0))

                    val sdf = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.getDefault())
                    val lastModifiedStr = if (file.exists()) sdf.format(java.util.Date(file.lastModified())) else context.getString(R.string.unknown_value)
                    val lastPlayedStr = if (lastPlayedMs > 0) sdf.format(java.util.Date(lastPlayedMs)) else context.getString(R.string.never_played)

                    // 安全提取文件后缀名 (比如 flac, wav, mp3)
                    val extName = if (isAudioVivid) "FLAC-AV3A" else file.extension.uppercase()
                    val sampleRateLabel = if (dbSampleRate > 0) String.format(java.util.Locale.US, "%.1f kHz", dbSampleRate / 1000.0) else context.getString(R.string.unknown_value)
                    val bitDepthLabel = if (dbBits > 0) "$dbBits bit" else context.getString(R.string.bit_depth_unknown)

                    // 4. 构造结构化与文本化详情数据
                    val channelLabel = if (spec!!.isSpatial) context.getString(R.string.detail_channels_spatial) else context.getString(R.string.detail_channels_stereo)
                    val parsedDetails = SongDetailsInfo(
                        title = title,
                        artist = artist,
                        album = albumStr,
                        genre = genreStr,
                        year = yearStr,
                        durationMs = durationMs,
                        qualityLabel = spec?.level?.label ?: extName,
                        extName = extName,
                        sampleRateKhz = sampleRateLabel,
                        bitDepth = dbBits,
                        channels = ch,
                        channelLabel = channelLabel,
                        bitrateKbps = br / 1000,
                        gain = if (dbGain != 0f) String.format(java.util.Locale.US, "%.2f dB", dbGain) else context.getString(R.string.gain_not_detected),
                        sizeStr = sizeStr,
                        playCount = playCount,
                        lastPlayedStr = lastPlayedStr,
                        lastModifiedStr = lastModifiedStr,
                        path = audioPath
                    )
                    withContext(Dispatchers.Main) {
                        songDetailsInfo = parsedDetails
                    }
                    detailedInfo = """
                ${context.getString(R.string.detail_section_basic)}
                ${context.getString(R.string.detail_title)}${context.getString(R.string.detail_separator)}$title
                ${context.getString(R.string.detail_artist)}${context.getString(R.string.detail_separator)}$artist
                ${context.getString(R.string.detail_album)}${context.getString(R.string.detail_separator)}$albumStr
                ${context.getString(R.string.detail_genre)}${context.getString(R.string.detail_separator)}$genreStr
                ${context.getString(R.string.detail_year)}${context.getString(R.string.detail_separator)}$yearStr

                ${context.getString(R.string.detail_section_audio_specs)}
                ${context.getString(R.string.detail_quality)}${context.getString(R.string.detail_separator)}${spec!!.level.label} ($extName)
                ${context.getString(R.string.detail_sample_rate)}${context.getString(R.string.detail_separator)}$sampleRateLabel
                ${context.getString(R.string.detail_bit_depth)}${context.getString(R.string.detail_separator)}$bitDepthLabel
                ${context.getString(R.string.detail_channels)}${context.getString(R.string.detail_separator)}$ch ($channelLabel)
                ${context.getString(R.string.detail_bitrate)}${context.getString(R.string.detail_separator)}${br / 1000} kbps
                ${context.getString(R.string.detail_gain)}${context.getString(R.string.detail_separator)}${if (dbGain != 0f) String.format("%.2f dB", dbGain) else context.getString(R.string.gain_not_detected)}

                ${context.getString(R.string.detail_section_file_stats)}
                ${context.getString(R.string.detail_size)}${context.getString(R.string.detail_separator)}$sizeStr
                ${context.getString(R.string.detail_duration)}${context.getString(R.string.detail_separator)}${formatTime(durationMs)}
                ${context.getString(R.string.detail_play_count)}${context.getString(R.string.detail_separator)}$playCount ${context.getString(R.string.detail_play_count_unit)}
                ${context.getString(R.string.detail_last_played)}${context.getString(R.string.detail_separator)}$lastPlayedStr
                ${context.getString(R.string.detail_last_modified)}${context.getString(R.string.detail_separator)}$lastModifiedStr
                
                ${context.getString(R.string.detail_path)}${context.getString(R.string.detail_separator)}$audioPath
            """.trimIndent()
                } catch (e: Exception) {
                    android.util.Log.e("Player", context.getString(R.string.parse_detail_failed, e.message))
                } finally {
                    r.release()
                }
            }
        }

        // 封面（支持随机播放真实队列相邻曲目 + 冻结滑入目标防跳曲 + 高清/缩略图并行预热 + 零渐变闪烁），横竖屏共用
        @Composable
        fun CoverArtView(imageModifier: Modifier, transitionLabel: String, onCoverTap: (() -> Unit)? = null, innerShared: Modifier = Modifier) {
            val timeline = mediaController?.currentTimeline
            val curIdx = mediaController?.currentMediaItemIndex ?: -1
            val itemCount = mediaController?.mediaItemCount ?: 0
            val coverCacheTick by CoverArtCache.cacheTick.collectAsState()

            val prevIdx = remember(audioPath, curIdx, itemCount, shuffleMode, repeatMode, timeline) {
                if (mediaController != null && curIdx >= 0 && itemCount > 0) {
                    val navRepeat = if (repeatMode == Player.REPEAT_MODE_ONE) Player.REPEAT_MODE_OFF else repeatMode
                    val idx = mediaController.previousMediaItemIndex
                    if (idx != androidx.media3.common.C.INDEX_UNSET) idx
                    else if (timeline != null && !timeline.isEmpty) {
                        timeline.getPreviousWindowIndex(curIdx.coerceIn(0, timeline.windowCount - 1), navRepeat, shuffleMode)
                    } else -1
                } else -1
            }
            val nextIdx = remember(audioPath, curIdx, itemCount, shuffleMode, repeatMode, timeline) {
                if (mediaController != null && curIdx >= 0 && itemCount > 0) {
                    val navRepeat = if (repeatMode == Player.REPEAT_MODE_ONE) Player.REPEAT_MODE_OFF else repeatMode
                    val idx = mediaController.nextMediaItemIndex
                    if (idx != androidx.media3.common.C.INDEX_UNSET) idx
                    else if (timeline != null && !timeline.isEmpty) {
                        timeline.getNextWindowIndex(curIdx.coerceIn(0, timeline.windowCount - 1), navRepeat, shuffleMode)
                    } else -1
                } else -1
            }
            val nextNextIdx = remember(nextIdx, itemCount, shuffleMode, repeatMode, timeline) {
                if (timeline != null && !timeline.isEmpty && nextIdx in 0 until timeline.windowCount) {
                    val navRepeat = if (repeatMode == Player.REPEAT_MODE_ONE) Player.REPEAT_MODE_OFF else repeatMode
                    timeline.getNextWindowIndex(nextIdx, navRepeat, shuffleMode)
                } else -1
            }

            val prevPath = remember(prevIdx, itemCount) {
                if (prevIdx in 0 until itemCount) mediaController?.getMediaItemAt(prevIdx)?.mediaId else null
            }
            val nextPath = remember(nextIdx, itemCount) {
                if (nextIdx in 0 until itemCount) mediaController?.getMediaItemAt(nextIdx)?.mediaId else null
            }
            val nextNextPath = remember(nextNextIdx, itemCount) {
                if (nextNextIdx in 0 until itemCount) mediaController?.getMediaItemAt(nextNextIdx)?.mediaId else null
            }

            val hasNext = mediaController?.hasNextMediaItem() == true || nextPath != null
            val hasPrev = mediaController?.hasPreviousMediaItem() == true || prevPath != null

            // 并行预热当前曲及前后邻近曲目（含随机队列下下首）的缩略图+高清封面，滑动瞬间零等待
            LaunchedEffect(audioPath, prevPath, nextPath, nextNextPath) {
                if (audioPath.isNotEmpty()) launch { CoverArtCache.preloadLocal(context, audioPath) }
                if (!nextPath.isNullOrEmpty()) launch { CoverArtCache.preloadLocal(context, nextPath) }
                if (!prevPath.isNullOrEmpty()) launch { CoverArtCache.preloadLocal(context, prevPath) }
                if (!nextNextPath.isNullOrEmpty()) launch { CoverArtCache.preloadLocal(context, nextNextPath) }
            }

            val swipeOffsetX = remember { Animatable(0f) }
            var isSwipeAnimating by remember { mutableStateOf(false) }
            var swipeHandoverPath by remember { mutableStateOf<String?>(null) }
            var frozenOutgoingPath by remember { mutableStateOf<String?>(null) }
            var frozenOutgoingBitmap by remember { mutableStateOf<ImageBitmap?>(null) }
            var frozenIncomingPath by remember { mutableStateOf<String?>(null) }

            LaunchedEffect(audioPath) {
                if (!isSwipeAnimating) {
                    swipeOffsetX.snapTo(0f)
                    frozenIncomingPath = null
                }
                if (swipeHandoverPath != null) {
                    // 等一帧让 AnimatedContent 完成无动画替换，再清空交接标记
                    withFrameNanos {}
                    swipeHandoverPath = null
                }
            }

            // 外层 Box：迷你播放器 ↔ 全屏 的共享元素；内层 Box：平板"无歌词 ↔ 有歌词"切换时封面的共享元素。
            Box(modifier = coverSharedModifier) {
                BoxWithConstraints(
                    modifier = innerShared,
                    contentAlignment = Alignment.Center
                ) {
                    val containerWidthPx = constraints.maxWidth.toFloat().coerceAtLeast(360f)
                    val dragFraction = (swipeOffsetX.value / containerWidthPx).coerceIn(-1f, 1f)

                    // 邻近封面：一旦松手提交，必须锁定 frozenIncomingPath，防止期间 audioPath 切换后跳成"下下首"
                    val adjPath = if (isSwipeAnimating) {
                        frozenIncomingPath
                    } else when {
                        swipeOffsetX.value < -2f -> nextPath ?: swipeHandoverPath
                        swipeOffsetX.value > 2f -> prevPath ?: swipeHandoverPath
                        else -> null
                    }
                    if (adjPath != null) {
                        var adjBitmap by remember(adjPath, coverCacheTick) {
                            mutableStateOf(
                                CoverArtCache.getHiResFromMemory(adjPath)
                                    ?: AudioCache.getFromMemory(adjPath)?.bitmap
                            )
                        }
                        var adjChecked by remember(adjPath, coverCacheTick) {
                            mutableStateOf(adjBitmap != null)
                        }
                        LaunchedEffect(adjPath) {
                            if (adjBitmap == null) {
                                val quick = CoverArtCache.loadFastPreview(context, adjPath)
                                if (quick != null) {
                                    adjBitmap = quick
                                    adjChecked = true
                                } else {
                                    CoverArtCache.preloadLocal(context, adjPath)
                                    adjBitmap = CoverArtCache.getHiResFromMemory(adjPath)
                                        ?: AudioCache.getFromMemory(adjPath)?.bitmap
                                    adjChecked = true
                                }
                            }
                        }
                        val absP = kotlin.math.abs(dragFraction)
                        val adjScale = 0.88f + 0.12f * absP
                        val adjAlpha = (0.35f + 0.65f * absP).coerceIn(0f, 1f)
                        val adjTx = if (swipeOffsetX.value < 0f) {
                            containerWidthPx * 0.90f + swipeOffsetX.value * 0.90f
                        } else {
                            -containerWidthPx * 0.90f + swipeOffsetX.value * 0.90f
                        }
                        Box(
                            modifier = Modifier
                                .graphicsLayer {
                                    translationX = adjTx
                                    scaleX = adjScale
                                    scaleY = adjScale
                                    alpha = adjAlpha
                                }
                                .then(imageModifier)
                        ) {
                            when {
                                adjBitmap != null -> {
                                    Image(
                                        bitmap = adjBitmap!!,
                                        contentDescription = null,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                                adjChecked -> {
                                    AdvancedFluidCover(
                                        seedString = adjPath,
                                        customColors = remember(adjPath) { generateElegantColors(adjPath) },
                                        iconSize = 64.dp,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                                else -> {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.28f))
                                    )
                                }
                            }
                        }
                    }

                    val vinylScrubEnabled = rememberPrefBoolean(prefs, "vinyl_touch_scrub", false) &&
                        LocalCoverStyle.current == CoverStyle.VINYL && duration > 0L

                    // 整张封面卡片一起跟手飞出；开启黑胶旋转搓盘时可直接顺/逆时针旋转盘面调进度
                    val swipeGestureModifier = if (vinylScrubEnabled) {
                        Modifier.pointerInput(audioPath, duration) {
                            var lastAngle = 0f
                            var basePosMs = 0L
                            var deltaMs = 0f
                            var validAngle = false
                            detectDragGestures(
                                onDragStart = { start ->
                                    val cx = size.width / 2f
                                    val cy = size.height / 2f
                                    val dx = start.x - cx
                                    val dy = start.y - cy
                                    validAngle = kotlin.math.hypot(dx.toDouble(), dy.toDouble()) > 20.0
                                    lastAngle = kotlin.math.atan2(dy.toDouble(), dx.toDouble()).toFloat()
                                    basePosMs = positionState.longValue.coerceIn(0L, duration)
                                    deltaMs = 0f
                                    val startProgress = (basePosMs.toFloat() / duration.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
                                    dragStartProgress = startProgress
                                    sliderProgress = startProgress
                                    isDraggingSlider = true
                                    scrubState.isDragging = true
                                    scrubState.dragDeltaProgress = 0f
                                },
                                onDragEnd = {
                                    val target = (basePosMs + deltaMs.toLong()).coerceIn(0L, duration)
                                    seekHoldUntilMs = android.os.SystemClock.elapsedRealtime() + 500L
                                    isDraggingSlider = false
                                    scrubState.isDragging = false
                                    scrubState.dragDeltaProgress = 0f
                                    sliderProgress = (target.toFloat() / duration.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
                                    positionState.longValue = target
                                    mediaController?.seekTo(target)
                                    haptics.tap()
                                },
                                onDragCancel = {
                                    isDraggingSlider = false
                                    scrubState.isDragging = false
                                    scrubState.dragDeltaProgress = 0f
                                    positionState.longValue = (mediaController?.currentPosition ?: basePosMs).coerceIn(0L, duration)
                                }
                            ) { change, _ ->
                                change.consume()
                                val cx = size.width / 2f
                                val cy = size.height / 2f
                                val dx = change.position.x - cx
                                val dy = change.position.y - cy
                                val radius = kotlin.math.hypot(dx.toDouble(), dy.toDouble())
                                if (radius < 20.0) {
                                    validAngle = false
                                    return@detectDragGestures
                                }
                                val angle = kotlin.math.atan2(dy.toDouble(), dx.toDouble()).toFloat()
                                if (!validAngle) {
                                    lastAngle = angle
                                    validAngle = true
                                    return@detectDragGestures
                                }
                                var dTheta = angle - lastAngle
                                val piF = kotlin.math.PI.toFloat()
                                if (dTheta > piF) dTheta -= 2f * piF
                                else if (dTheta < -piF) dTheta += 2f * piF
                                lastAngle = angle
                                // One full 360-degree turntable revolution = 24 seconds seek
                                deltaMs += (dTheta / (2f * piF)) * 24_000f
                                val clampedTarget = (basePosMs + deltaMs.toLong()).coerceIn(0L, duration)
                                val frac = (clampedTarget.toFloat() / duration.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
                                sliderProgress = frac
                                scrubState.dragDeltaProgress = frac - dragStartProgress
                                positionState.longValue = clampedTarget
                            }
                        }
                    } else {
                        Modifier
                            .graphicsLayer {
                                translationX = swipeOffsetX.value
                                val s = 1f - kotlin.math.abs(dragFraction) * 0.05f
                                scaleX = s
                                scaleY = s
                            }
                            .pointerInput(audioPath, prevPath, nextPath, hasNext, hasPrev, containerWidthPx) {
                            val tracker = VelocityTracker()
                            detectHorizontalDragGestures(
                                onDragStart = {
                                    tracker.resetTracking()
                                    scope.launch { swipeOffsetX.stop() }
                                },
                                onDragCancel = {
                                    isSwipeAnimating = false
                                    frozenOutgoingPath = null
                                    frozenOutgoingBitmap = null
                                    frozenIncomingPath = null
                                    scope.launch {
                                        swipeOffsetX.animateTo(0f, com.auralis.app.ui.theme.AuralisMotion.bouncy)
                                    }
                                },
                                onDragEnd = {
                                    val vx = tracker.calculateVelocity().x
                                    val cur = swipeOffsetX.value
                                    val distThreshold = containerWidthPx * 0.24f
                                    val goNext = (cur < -distThreshold || vx < -850f) && hasNext
                                    val goPrev = (cur > distThreshold || vx > 850f) && hasPrev
                                    when {
                                        goNext || goPrev -> {
                                            haptics.tap()
                                            val isNext = goNext
                                            val expectedPath = if (isNext) nextPath else prevPath
                                            coverSlideDir = if (isNext) 1 else -1
                                            swipeHandoverPath = expectedPath
                                            frozenIncomingPath = expectedPath
                                            frozenOutgoingPath = audioPath
                                            frozenOutgoingBitmap = CoverArtCache.getHiResFromMemory(audioPath)
                                                ?: AudioCache.getFromMemory(audioPath)?.bitmap
                                            isSwipeAnimating = true
                                            val startPath = audioPath
                                            // 立即通知 ExoPlayer 切歌，与封面飞出并行加载，彻底消除"切过来后再二次动画"
                                            if (isNext) mediaController?.seekToNextMediaItem()
                                            else mediaController?.seekToPreviousMediaItem()
                                            scope.launch {
                                                swipeOffsetX.animateTo(
                                                    targetValue = if (isNext) -containerWidthPx else containerWidthPx,
                                                    initialVelocity = vx,
                                                    animationSpec = spring(dampingRatio = 0.92f, stiffness = 460f)
                                                )
                                                val deadline = System.currentTimeMillis() + 1500L
                                                while (PlayerStateHolder.currentPath == startPath && System.currentTimeMillis() < deadline) {
                                                    delay(16)
                                                }
                                                isSwipeAnimating = false
                                                frozenOutgoingPath = null
                                                frozenOutgoingBitmap = null
                                                frozenIncomingPath = null
                                                swipeOffsetX.snapTo(0f)
                                                if (PlayerStateHolder.currentPath == startPath) {
                                                    swipeHandoverPath = null
                                                }
                                            }
                                        }
                                        else -> {
                                            scope.launch {
                                                swipeOffsetX.animateTo(
                                                    targetValue = 0f,
                                                    initialVelocity = vx,
                                                    animationSpec = com.auralis.app.ui.theme.AuralisMotion.bouncy
                                                )
                                            }
                                        }
                                    }
                                },
                                onHorizontalDrag = { change, dragAmount ->
                                    change.consume()
                                    tracker.addPointerInputChange(change)
                                    val nextVal = swipeOffsetX.value + dragAmount
                                    // 首尾没有相邻曲目时施加橡皮筋阻尼，而不是直接顶死
                                    val damped = when {
                                        nextVal < 0f && !hasNext -> nextVal * 0.25f
                                        nextVal > 0f && !hasPrev -> nextVal * 0.25f
                                        else -> nextVal
                                    }.coerceIn(-containerWidthPx, containerWidthPx)
                                    scope.launch { swipeOffsetX.snapTo(damped) }
                                }
                            )
                        }
                    }

                    Box(modifier = swipeGestureModifier) {
                        if (isSwipeAnimating && frozenOutgoingPath != null) {
                            // 滑出动画完成前，前景卡片保持展示旧曲封面稳步离场；后台 audioPath 就绪时直接静默切换
                            val outBmp = frozenOutgoingBitmap
                            if (outBmp != null) {
                                Image(
                                    bitmap = outBmp,
                                    contentDescription = "Cover",
                                    contentScale = ContentScale.Crop,
                                    modifier = imageModifier
                                )
                            } else {
                                AdvancedFluidCover(
                                    seedString = frozenOutgoingPath!!,
                                    customColors = remember(frozenOutgoingPath) { generateElegantColors(frozenOutgoingPath!!) },
                                    iconSize = 64.dp,
                                    modifier = imageModifier
                                )
                            }
                        } else AnimatedContent(
                            targetState = "$audioPath?nonce=$coverRefreshNonce",
                            transitionSpec = {
                                val oldPath = initialState.substringBefore("?nonce=")
                                val newPath = targetState.substringBefore("?nonce=")
                                val samePath = oldPath == newPath
                                if (samePath) {
                                    fadeIn(tween(280)) togetherWith fadeOut(tween(280))
                                } else if (swipeHandoverPath == newPath) {
                                    // 手动跟手滑切已将新封面送到正中并预热高清缓存，0ms 无缝接管，绝不二次切图/滑动
                                    EnterTransition.None togetherWith ExitTransition.None
                                } else {
                                    val dir = coverSlideDir
                                    val ease = androidx.compose.animation.core.FastOutSlowInEasing
                                    (slideInHorizontally(tween(340, easing = ease)) { (it * 0.65f).toInt() * dir } + fadeIn(tween(260))) togetherWith
                                        (slideOutHorizontally(tween(340, easing = ease)) { -(it * 0.65f).toInt() * dir } + fadeOut(tween(200)))
                                }
                            },
                            label = transitionLabel
                        ) { targetKey ->
                            val path = targetKey.substringBefore("?nonce=")
                            val instantCached = remember(path, coverCacheTick) {
                                CoverArtCache.getHiResFromMemory(path) ?: AudioCache.getFromMemory(path)?.bitmap
                            }
                            var highResBitmap by remember(targetKey) { mutableStateOf<ImageBitmap?>(instantCached) }
                            var hasCheckedCover by remember(targetKey) { mutableStateOf(instantCached != null) }

                            LaunchedEffect(targetKey) {
                                val forceNet = coverForceNetwork
                                coverForceNetwork = false
                                if (!forceNet && highResBitmap == null) {
                                    // 先 <2ms 读磁盘缩略图，杜绝渐变占位图闪现再切真封面的割裂感
                                    CoverArtCache.loadFastPreview(context, path)?.let { fast ->
                                        highResBitmap = fast
                                        hasCheckedCover = true
                                    }
                                }
                                val loaded = withContext(Dispatchers.IO) {
                                    val dbSong = AppDatabase.getDatabase(context).songDao().getSongByPath(path)
                                    CoverArtCache.loadCover(
                                        context = context,
                                        path = path,
                                        title = dbSong?.title ?: title,
                                        artist = dbSong?.artist ?: artist,
                                        forceNetwork = forceNet,
                                        updateGlobalTheme = path == PlayerStateHolder.currentPath
                                    )
                                }
                                if (loaded != null) highResBitmap = loaded
                                hasCheckedCover = true
                            }

                            var heartBurstKey by remember { mutableIntStateOf(0) }
                            val heartBurstScale = remember { Animatable(0f) }
                            val heartBurstAlpha = remember { Animatable(0f) }
                            LaunchedEffect(heartBurstKey) {
                                if (heartBurstKey > 0) {
                                    heartBurstScale.snapTo(0.35f)
                                    heartBurstAlpha.snapTo(1f)
                                    heartBurstScale.animateTo(1.22f, spring(dampingRatio = 0.45f, stiffness = 500f))
                                    heartBurstScale.animateTo(1.0f, tween(140))
                                    delay(220)
                                    heartBurstAlpha.animateTo(0f, tween(280, easing = FastOutSlowInEasing))
                                }
                            }

                            val doubleTapGesture = Modifier.pointerInput(path) {
                                detectTapGestures(
                                    onTap = { onCoverTap?.invoke() },
                                    onDoubleTap = {
                                        heartBurstKey++
                                        if (!isFavorite) {
                                            haptics.confirm()
                                            onFavoriteClick()
                                            Toast.makeText(
                                                context,
                                                context.getString(R.string.added_to_favorites),
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        } else {
                                            haptics.tap()
                                        }
                                    }
                                )
                            }

                            val displayBitmap = highResBitmap ?: instantCached
                            Box(modifier = imageModifier.then(doubleTapGesture), contentAlignment = Alignment.Center) {
                                when {
                                    displayBitmap != null -> {
                                        Image(
                                            bitmap = displayBitmap,
                                            contentDescription = "Cover",
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    }
                                    hasCheckedCover -> {
                                        AdvancedFluidCover(
                                            seedString = path,
                                            customColors = remember(path) { generateElegantColors(path) },
                                            iconSize = 64.dp,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    }
                                    else -> {
                                        // 极短解码窗口内保持中性微透底板，仅在确认无封面时才展现兜底渐变
                                        Box(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f))
                                        )
                                    }
                                }
                                if (heartBurstAlpha.value > 0.01f) {
                                    Icon(
                                        imageVector = Icons.Filled.Favorite,
                                        contentDescription = null,
                                        tint = Color(0xFFFF4D6D),
                                        modifier = Modifier
                                            .size(84.dp)
                                            .graphicsLayer {
                                                scaleX = heartBurstScale.value
                                                scaleY = heartBurstScale.value
                                                alpha = heartBurstAlpha.value
                                            }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        val tabletSidePanel = rememberPrefString(prefs, "tablet_side_panel", "minimal")
        val sideQueueVisible = isLandscape && !isCompactLandscape && tabletNoLyrics &&
            (tabletSidePanel == "queue" || tabletSidePanel == "full")
        LaunchedEffect(sideQueueVisible) {
            if (sideQueueVisible && queueOpen) queueOpen = false
        }
        val rhythmBarEnabled = rememberPrefBoolean(prefs, "rhythm_bar_enabled", true)

        // 播放队列（不再是弹窗）：可内嵌到歌词区 / 封面区 / 平板侧栏，支持滚动、长按拖动排序、左滑移除、去重与存为歌单
        @Composable
        fun QueueContent(
            modifier: Modifier = Modifier,
            showHeader: Boolean = true,
            externalSaveTrigger: Int = 0,
            onPick: () -> Unit = {},
            onClose: () -> Unit = {}
        ) {
            PlayerQueuePanel(
                mediaController = mediaController,
                modifier = modifier,
                showHeader = showHeader,
                externalSaveTrigger = externalSaveTrigger,
                onPick = onPick,
                onClose = onClose
            )
        }

        // ───────── 工具区 ─────────
        @Composable
        fun ExtraToolChips() {
            val abLabel = when {
                abLoopStart < 0 -> "A-B"
                abLoopEnd < 0 -> "B ?"
                else -> "A-B ✓"
            }
                val isBitPerfectActive by PlaybackService.bitPerfectState.collectAsState()
                val isOffloadActive by PlaybackService.offloadState.collectAsState()
                val speedLocked = isBitPerfectActive || isOffloadActive

                Box(
                    modifier = Modifier.graphicsLayer {
                        // 如果开启了独占或硬件卸载，让倍速控制栏略微变淡置灰，视觉上提示不可用
                        alpha = if (speedLocked) 0.5f else 1.0f
                    }
                ) {
                    SpeedControlChip(
                        // 当独占或卸载开启时，UI 强制回显 1.0x
                        playbackSpeed = if (speedLocked) 1.0f else playbackSpeed,
                        onSpeedSelected = { speed ->
                            if (isBitPerfectActive) {
                                Toast.makeText(context, context.getString(R.string.bitperfect_speed_locked), Toast.LENGTH_SHORT).show()
                            } else if (isOffloadActive) {
                                Toast.makeText(context, context.getString(R.string.offload_speed_locked), Toast.LENGTH_SHORT).show()
                            } else {
                                playbackSpeed = speed
                                prefs.edit().putFloat("playback_speed", speed).apply()
                                mediaController?.playbackParameters = PlaybackParameters(speed, speed)
                            }
                        },
                        onOpenSheet = {
                            if (isBitPerfectActive) {
                                Toast.makeText(context, context.getString(R.string.bitperfect_speed_locked), Toast.LENGTH_SHORT).show()
                            } else if (isOffloadActive) {
                                Toast.makeText(context, context.getString(R.string.offload_speed_locked), Toast.LENGTH_SHORT).show()
                            } else {
                                showSpeedSheet = true
                            }
                        }
                    )
                }
                PlayerToolChip(
                    label = abLabel,
                    selected = abLoopEnd >= 0,
                    onClick = {
                        when {
                            abLoopStart < 0 -> {
                                abLoopStart = positionState.longValue
                                Toast.makeText(context, context.getString(R.string.ab_point_a_set), Toast.LENGTH_SHORT).show()
                            }
                            abLoopEnd < 0 -> {
                                val cur = positionState.longValue
                                if (cur > abLoopStart) {
                                    abLoopEnd = cur
                                    Toast.makeText(context, context.getString(R.string.ab_point_b_set), Toast.LENGTH_SHORT).show()
                                } else {
                                    Toast.makeText(context, context.getString(R.string.ab_point_b_must_after_a), Toast.LENGTH_SHORT).show()
                                }
                            }
                            else -> {
                                abLoopStart = -1L
                                abLoopEnd = -1L
                                Toast.makeText(context, context.getString(R.string.ab_cancelled), Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                )
                PlayerToolChip(
                    label = stringResource(R.string.nearby_short_label),
                    selected = false,
                    onClick = {
                        scope.launch {
                            val liveDevices = NsdHelper.discovered.value
                            if (liveDevices.isEmpty()) {
                                Toast.makeText(context, context.getString(R.string.no_nearby_devices), Toast.LENGTH_SHORT).show()
                            } else {
                                showShareToNearbySheet = true
                            }
                        }
                    },
                    icon = { Icon(Icons.Filled.Wifi, null, modifier = Modifier.size(16.dp)) }
                )
                val joinedRoomHost by RoomManager.joinedHost.collectAsState()
                PlayerToolChip(
                    label = if (joinedRoomHost != null) stringResource(R.string.listening_together_active) else stringResource(R.string.listen_along),
                    selected = joinedRoomHost != null,
                    onClick = {
                        if (joinedRoomHost != null) {
                            RoomManager.leave()
                        } else {
                            showListenTogetherPicker = true
                        }
                    },
                    icon = {
                        Icon(
                            if (joinedRoomHost != null) Icons.Filled.Headset else Icons.Outlined.Headset,
                            null,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                )
                PlayerToolChip(
                    label = stringResource(R.string.action_timer),
                    selected = sleepTimerSeconds > 0,
                    onClick = {
                        if (onSetSleepTimer != null) showSleepTimerSheet = true else onSleepTimerClick()
                    },
                    icon = {
                        Icon(
                            Icons.Filled.NightsStay,
                            null,
                            modifier = Modifier.size(16.dp),
                            tint = if (sleepTimerSeconds > 0) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                )

        }

        // 底部工具条。收起时：[♡] [EQ] [更多]（居中）。
        // 点"更多"：♡ 和 EQ 向左收起消失，"更多"自然成了第一个，倍速、A-B、分享、一起听、定时依次向右展开；再点一次恢复。
        // 放不下时可以横向滑动，右边缘渐隐提示后面还有（只做渐隐，不做任何"探一下"的动画）。
        @Composable
        fun ToolsRow() {
            val scroll = rememberScrollState()
            LaunchedEffect(moreToolsExpanded) { scroll.animateScrollTo(0) }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 6.dp)
                    .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
                    .drawWithContent {
                        drawContent()
                        if (scroll.canScrollForward) {
                            drawRect(
                                brush = Brush.horizontalGradient(0f to Color.Black, 0.86f to Color.Black, 1f to Color.Transparent, startX = 0f, endX = size.width),
                                blendMode = androidx.compose.ui.graphics.BlendMode.DstIn
                            )
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Row(
                    modifier = Modifier.horizontalScroll(scroll).padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AnimatedVisibility(
                        visible = !moreToolsExpanded,
                        enter = fadeIn(tween(200)) + expandHorizontally(tween(280), expandFrom = Alignment.Start),
                        exit = fadeOut(tween(140)) + shrinkHorizontally(tween(260), shrinkTowards = Alignment.Start)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            ToolIconButton(
                                icon = if (isFavorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                                description = if (isFavorite) stringResource(R.string.favorite_added) else stringResource(R.string.favorite_add),
                                selected = isFavorite,
                                tint = if (isFavorite) MaterialTheme.colorScheme.error else null,
                                onClick = onFavoriteClick
                            )
                            Spacer(Modifier.width(8.dp))
                            PlayerToolChip(label = "EQ", selected = false, onClick = { showEqDialog = true })
                            Spacer(Modifier.width(8.dp))
                        }
                    }
                    ToolIconButton(
                        icon = if (moreToolsExpanded) Icons.Filled.ChevronLeft else Icons.Filled.MoreHoriz,
                        description = stringResource(R.string.player_more),
                        selected = moreToolsExpanded,
                        onClick = { moreToolsExpanded = !moreToolsExpanded }
                    )
                    AnimatedVisibility(
                        visible = moreToolsExpanded,
                        enter = fadeIn(tween(220)) + expandHorizontally(tween(280), expandFrom = Alignment.Start),
                        exit = fadeOut(tween(120)) + shrinkHorizontally(tween(240), shrinkTowards = Alignment.Start)
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            ExtraToolChips()
                        }
                    }
                }
            }
        }

        // 手机横屏：高度紧张，♡ / EQ / 更多 缩成标题行右侧的小图标；展开的工具条出现在控制键上方，再点一次收起
        @Composable
        fun CompactToolIcons() {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onFavoriteClick, modifier = Modifier.size(36.dp)) {
                    Icon(
                        if (isFavorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                        null,
                        modifier = Modifier.size(20.dp),
                        tint = if (isFavorite) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                TextButton(
                    onClick = { showEqDialog = true },
                    modifier = Modifier.height(36.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp)
                ) { Text("EQ", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                IconButton(onClick = { moreToolsExpanded = !moreToolsExpanded }, modifier = Modifier.size(36.dp)) {
                    Icon(
                        if (moreToolsExpanded) Icons.Filled.ExpandLess else Icons.Filled.MoreHoriz,
                        null,
                        modifier = Modifier.size(20.dp),
                        tint = if (moreToolsExpanded) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        @Composable
        fun CompactExtrasRow() {
            AnimatedVisibility(
                visible = moreToolsExpanded,
                enter = fadeIn(tween(180)) + expandVertically(tween(220)),
                exit = fadeOut(tween(120)) + shrinkVertically(tween(180))
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) { ExtraToolChips() }
            }
        }

        // ───────── 进度区 ─────────
        @Composable
        fun ProgressPart(isLandscapeLayout: Boolean, compact: Boolean = false) {
            val curPos = positionState.longValue
            val actualProgress =
                if (duration > 0) curPos.toFloat() / duration.toFloat() else 0f
            val accentColor = accentColorAnim.value
            val startDrag = {
                if (!isDraggingSlider) {
                    dragStartProgress = actualProgress
                    sliderProgress = actualProgress
                    scrubState.dragDeltaProgress = 0f
                }
                isDraggingSlider = true
                scrubState.isDragging = true
            }
            val changeDrag = { v: Float ->
                sliderProgress = v
                scrubState.dragDeltaProgress = v - dragStartProgress
            }
            val endDrag = {
                seekHoldUntilMs = android.os.SystemClock.elapsedRealtime() + 500L
                isDraggingSlider = false
                scrubState.isDragging = false
                val targetPos = (sliderProgress * duration).toLong()
                mediaController?.seekTo(targetPos)
                positionState.longValue = targetPos
                isLyricsPausedForInteraction = false
            }
            Column(modifier = Modifier.fillMaxWidth()) {
                if (rhythmBarEnabled) {
                    RhythmProgressBar(
                        isPlaying = isPlaying,
                        accentColor = accentColor.ensureReadableOnDark(),
                        progress = actualProgress,
                        isDragging = isDraggingSlider,
                        dragProgress = sliderProgress,
                        durationMs = duration,
                        onDragStart = startDrag,
                        onDragChange = changeDrag,
                        onDragEnd = endDrag,
                        barAreaHeight = if (compact) 24.dp else if (isLandscapeLayout) 34.dp else 46.dp
                    )
                } else {
                    ThinProgressBar(
                        progress = actualProgress,
                        isDragging = isDraggingSlider,
                        dragProgress = sliderProgress,
                        durationMs = duration,
                        accentColor = accentColor.ensureReadableOnDark(),
                        onDragStart = startDrag,
                        onDragChange = changeDrag,
                        onDragEnd = endDrag
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(formatTime(curPos), style = MaterialTheme.typography.labelMedium)
                    if (abLoopStart >= 0) Text(
                        if (abLoopEnd >= 0) "A:${formatTime(abLoopStart)} ↔ B:${formatTime(abLoopEnd)}" else "A:${formatTime(abLoopStart)} → ?",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(formatTime(duration), style = MaterialTheme.typography.labelMedium)
                }
            }
        }

        // ───────── 控制键 ─────────
        @Composable
        fun TransportRow(compact: Boolean, isLandscapeLayout: Boolean) {
            val cc = controlColors()
            val strong = if (LocalVividBackground.current) Color.White else MaterialTheme.colorScheme.onSurface
            val sideSize = if (compact) 20.dp else 24.dp
            val modeActive = !(repeatMode == Player.REPEAT_MODE_OFF && !shuffleMode)
            Row(
                modifier = Modifier.fillMaxWidth()
                    .padding(horizontal = if (isLandscapeLayout) 0.dp else 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TransportIconButton(
                    icon = when {
                        shuffleMode -> Icons.Rounded.Shuffle
                        repeatMode == Player.REPEAT_MODE_ONE -> Icons.Rounded.RepeatOne
                        repeatMode == Player.REPEAT_MODE_ALL -> Icons.Rounded.Repeat
                        else -> Icons.Rounded.FormatListNumbered
                    },
                    description = when {
                        shuffleMode -> stringResource(R.string.play_mode_shuffle)
                        repeatMode == Player.REPEAT_MODE_ONE -> stringResource(R.string.play_mode_repeat_one)
                        repeatMode == Player.REPEAT_MODE_ALL -> stringResource(R.string.play_mode_repeat_all)
                        else -> stringResource(R.string.play_mode_sequence)
                    },
                    size = sideSize,
                    tint = if (modeActive) cc.activeTint else cc.content.copy(alpha = 0.75f),
                    active = modeActive,
                    onClick = {
                        haptics.toggle()
                        if (shuffleMode) {
                            mediaController?.shuffleModeEnabled = false; mediaController?.repeatMode =
                                Player.REPEAT_MODE_OFF
                        } else if (repeatMode == Player.REPEAT_MODE_OFF) mediaController?.repeatMode =
                            Player.REPEAT_MODE_ALL
                        else if (repeatMode == Player.REPEAT_MODE_ALL) mediaController?.repeatMode =
                            Player.REPEAT_MODE_ONE
                        else {
                            mediaController?.repeatMode =
                                Player.REPEAT_MODE_ALL; mediaController?.shuffleModeEnabled = true
                        }
                    }
                )
                Row(
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TransportIconButton(
                        icon = Icons.Rounded.SkipPrevious,
                        description = stringResource(R.string.action_previous),
                        size = if (compact) 28.dp else if (isLandscapeLayout) 36.dp else 40.dp,
                        tint = strong,
                        onClick = {
                            haptics.tap()
                            // 注意：不要用 currentMediaItemIndex - 1 手动回退！
                            // 那是"原始列表顺序"的上一格，开启随机播放(shuffle)后
                            // 跟真正播放过的上一首完全不是一回事，体验上就像是又跳到了下一首。
                            // seekToPrevious() 会正确尊重 shuffle 顺序（以及三秒内回到本曲开头的标准行为）。
                            coverSlideDir = -1
                            mediaController?.seekToPrevious()
                        }
                    )
                    GlowPlayButton(
                        isPlaying = isPlaying,
                        onClick = {
                            haptics.tap()
                            if (isPlaying) mediaController?.pause() else {
                                mediaController?.play()
                                isLyricsPausedForInteraction = false
                            }
                        },
                        size = if (compact) 46.dp else if (isLandscapeLayout) 64.dp else 72.dp,
                        iconSize = if (compact) 22.dp else if (isLandscapeLayout) 32.dp else 36.dp
                    )
                    TransportIconButton(
                        icon = Icons.Rounded.SkipNext,
                        description = stringResource(R.string.action_next),
                        size = if (compact) 28.dp else if (isLandscapeLayout) 36.dp else 40.dp,
                        tint = strong,
                        onClick = { haptics.tap(); coverSlideDir = 1; mediaController?.seekToNext() }
                    )
                }
                // 平板无歌词且侧栏已经显示完整队列时，这个键没有意义（会弹出第二份一模一样的队列），换成等宽占位，保持播放键居中
                val hideQueueButton = isLandscape && !isCompactLandscape && tabletNoLyrics && tabletSidePanel != "minimal" && !isFullscreenLyrics
                if (hideQueueButton) Spacer(Modifier.size(sideSize + 20.dp)) else TransportIconButton(
                    icon = Icons.Rounded.QueueMusic,
                    description = stringResource(R.string.playback_queue_title),
                    size = sideSize,
                    tint = if (queueOpen) cc.activeTint else cc.content.copy(alpha = 0.75f),
                    active = queueOpen,
                    onClick = { queueOpen = !queueOpen }
                )
            }
        }

        @Composable
        fun LyricSwitchRow(
            label: String,
            checked: Boolean,
            enabled: Boolean = true,
            onChecked: (Boolean) -> Unit
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .alpha(if (enabled) 1f else 0.38f)
                    .padding(vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                Switch(checked = checked, onCheckedChange = onChecked, enabled = enabled)
            }
        }

        @Composable
        fun TopBarToolsItems() {
            val iconTint = controlColors().content
            val btnMod = Modifier.size(40.dp)
            TipIconButton(description = stringResource(R.string.lyric_settings_title), onClick = { showLyricSettings = true }, modifier = btnMod) {
                Icon(Icons.Filled.Tune, contentDescription = stringResource(R.string.lyric_settings_title), tint = if (showLyricSettings) MaterialTheme.colorScheme.primary else iconTint, modifier = Modifier.size(20.dp))
            }

            TipIconButton(description = stringResource(R.string.action_aod_mode), onClick = { showAodOverlay = true }, modifier = btnMod) {
                Icon(Icons.Filled.NightsStay, contentDescription = stringResource(R.string.action_aod_mode), tint = iconTint, modifier = Modifier.size(20.dp))
            }

            TipIconButton(description = stringResource(R.string.action_share_song), onClick = {
                shareCardInitialLyricIndex = null
                showShareCardSheet = true
            }, modifier = btnMod) {
                Icon(Icons.Filled.Share, contentDescription = stringResource(R.string.action_share_song), tint = iconTint, modifier = Modifier.size(20.dp))
            }

            TipIconButton(description = stringResource(R.string.song_details_title), onClick = {
                showInfoDialog = true
            }, modifier = btnMod) {
                Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.song_details_title), tint = iconTint, modifier = Modifier.size(20.dp))
            }
        }

        // 歌词时间偏移：每次 ±0.5s，按歌曲单独保存；点中间的数字清零
        @Composable
        fun LyricOffsetControl(enabled: Boolean = true) {
            fun setOffset(v: Long) {
                lyricOffsetMs = v.coerceIn(-10_000L, 10_000L)
                prefs.edit().putLong(lyricOffsetKey, lyricOffsetMs).apply()
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.alpha(if (enabled) 1f else 0.38f)
            ) {
                TextButton(
                    onClick = { setOffset(lyricOffsetMs - 500L) },
                    enabled = enabled,
                    contentPadding = PaddingValues(horizontal = 6.dp)
                ) {
                    Text("−0.5", fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                }
                Text(
                    String.format("%+.1fs", lyricOffsetMs / 1000f),
                    fontSize = 12.sp,
                    maxLines = 1,
                    softWrap = false,
                    color = if (enabled && lyricOffsetMs != 0L) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(enabled = enabled) { setOffset(0L) }
                        .padding(horizontal = 4.dp, vertical = 6.dp)
                )
                TextButton(
                    onClick = { setOffset(lyricOffsetMs + 500L) },
                    enabled = enabled,
                    contentPadding = PaddingValues(horizontal = 6.dp)
                ) {
                    Text("+0.5", fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                }
            }
        }

        @Composable
        fun ControlsSection(isLandscapeLayout: Boolean) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                ProgressPart(isLandscapeLayout)
                TransportRow(compact = false, isLandscapeLayout = isLandscapeLayout)
                ToolsRow()
            }
        }


        // ───────── 歌词区 / 队列区（横竖屏共用）─────────
        @Composable
        fun LyricsEmptyOrLoading() {
            if (lyricsLoading) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(modifier = Modifier.size(26.dp), strokeWidth = 2.dp)
                }
            } else {
                NoLyricsEmptyState(
                    message = if (lyricsInstrumental) stringResource(R.string.lyrics_instrumental_message) else stringResource(R.string.no_lyrics_yet),
                    hint = if (lyricsInstrumental) null else stringResource(R.string.lyrics_empty_hint)
                )
            }
        }

        @Composable
        fun LyricsListOrEmpty() {
            if (lrcLines.isNotEmpty()) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize().verticalFadeEdges().onSizeChanged { lyricsViewportPx = it.height }
                        .tapOnlyWithoutDrag(enabled = true) { onLyricsTap() },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    contentPadding = PaddingValues(vertical = lyricsVerticalPadding)
                ) {
                    itemsIndexed(
                        items = lrcLines,
                        key = { index, line -> "${line.timeMs}_$index" },
                        contentType = { _, _ -> "lyric_line" }
                    ) { index, line ->
                        LyricLineItem(
                            text = line.text,
                            timeMs = line.timeMs,
                            words = if (showWords) line.words else null,
                            translation = if (showTranslation) line.translation else null,
                            positionProvider = { (mediaController?.currentPosition ?: 0L) + lyricOffsetMs },
                                isCurrent = lrcLines.getOrNull(index)?.timeMs == currentActiveTimeMs && currentActiveTimeMs >= 0L,
                                isPausedForInteraction = isLyricsPausedForInteraction,
                                fontSizeSp = lyricsEffectiveFont,
                                showTime = !isCompactLandscape || isLyricsPausedForInteraction,
                                allowBlur = when (lyricsBlurModePref) {
                                    "off" -> false
                                    "focus" -> index != currentLyricIndex
                                    else -> index != currentLyricIndex && index != currentLyricIndex + 1
                                },
                                blurDistance = computeLyricDistance(lyricsBlurModePref, index, currentLyricIndex),
                                onSeek = {
                                    mediaController?.seekTo((line.timeMs - lyricOffsetMs).coerceAtLeast(0L))
                                    positionState.longValue = (line.timeMs - lyricOffsetMs).coerceAtLeast(0L)
                                    isLyricsPausedForInteraction = false
                                },
                                onLongClick = {
                                    haptics.tap()
                                    shareCardInitialLyricIndex = index
                                    showShareCardSheet = true
                                }
                            )
                    }
                }
            } else {
                LyricsEmptyOrLoading()
            }
        }

        @Composable
        fun QueueCard(modifier: Modifier = Modifier, showHeader: Boolean = true) {
            val glass = rememberGlassSurfaceStyle()
            Surface(
                modifier = modifier,
                shape = RoundedCornerShape(22.dp),
                color = glass.fill,
                border = BorderStroke(1.dp, glass.border)
            ) {
                QueueContent(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Brush.verticalGradient(listOf(glass.highlight, Color.Transparent), endY = 180f))
                        .padding(top = if (showHeader) 4.dp else 0.dp),
                    showHeader = showHeader,
                    onPick = { queueOpen = false },
                    onClose = { queueOpen = false }
                )
            }
        }

        /** 歌词区：点队列键后在原地淡入淡出切换成队列，再点一次切回歌词。 */
        @Composable
        fun LyricsOrQueue() {
            Crossfade(targetState = queueOpen, animationSpec = tween(280), label = "lyricsOrQueue") { q ->
                if (q) QueueCard(Modifier.fillMaxSize()) else LyricsListOrEmpty()
            }
        }


        val bgModePrefName = rememberPrefString(prefs, "bg_mode", BackgroundMode.FLUID_AURORA.name)
        val bgModePref = backgroundModeFromPref(bgModePrefName)

        // 垫一层和背景同色的底：ReactiveBackground 只画在"去掉状态栏 / 导航栏"之后的区域里，
        // 上下两条系统栏区域露出的是窗口的纯黑底，看起来像是上下多出来一块空白
        Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface))

        val hasInlineCard = showTutorial || showLyricSettings || showQualitySheet ||
            showOutputDeviceSheet || showSpeedSheet || showSleepTimerSheet ||
            showListenTogetherPicker || showShareToNearbySheet || showArtistPickerSheet || showShareCardSheet
        val anyInlineOverlayOpen = hasInlineCard ||
            GlassBackdropTracker.activeDialogCount.intValue > 0 ||
            showEqDialog || showInfoDialog ||
            showDeleteLyricsConfirm || showLyricsSelectorDialog || showCoverSelectorDialog
        androidx.activity.compose.BackHandler(enabled = hasInlineCard) {
            when {
                showTutorial -> { showTutorial = false; prefs.edit().putBoolean("player_tutorial_seen_v1", true).apply() }
                showShareCardSheet -> showShareCardSheet = false
                showArtistPickerSheet -> showArtistPickerSheet = false
                showSpeedSheet -> showSpeedSheet = false
                showSleepTimerSheet -> showSleepTimerSheet = false
                showListenTogetherPicker -> showListenTogetherPicker = false
                showShareToNearbySheet -> showShareToNearbySheet = false
                showLyricSettings -> showLyricSettings = false
                showQualitySheet -> showQualitySheet = false
                showOutputDeviceSheet -> showOutputDeviceSheet = false
            }
        }
        val overlayBlurRadius by animateFloatAsState(
            targetValue = if (anyInlineOverlayOpen) 26f else 0f,
            animationSpec = tween(260, easing = FastOutSlowInEasing),
            label = "overlayBlur"
        )
        val overlayBackdropScale by animateFloatAsState(
            targetValue = if (hasInlineCard) 0.985f else 1f,
            animationSpec = tween(220, easing = FastOutSlowInEasing),
            label = "overlayScale"
        )
        val dismissOffsetY = remember { Animatable(0f) }

        // 控件风格 / 封面款式 / 黑胶搓盘进度 / "背景是否是饱和深色大色块" 通过 CompositionLocal 传给下面所有控件
        val vividBg = bgModePref == BackgroundMode.FLUID_AURORA
        val controlStylePref = controlStyleFromKey(rememberPrefString(prefs, "control_style", "glass"))
        val coverStylePref = coverStyleFromKey(rememberPrefString(prefs, "cover_style", "card"))
        CompositionLocalProvider(
            LocalControlStyle provides controlStylePref,
            LocalCoverStyle provides coverStylePref,
            LocalCoverPlaying provides isPlaying,
            LocalCoverScrubState provides scrubState,
            LocalVividBackground provides vividBg
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        translationY = dismissOffsetY.value
                        scaleX = overlayBackdropScale
                        scaleY = overlayBackdropScale
                        val dragCorner = (dismissOffsetY.value / 14f).coerceIn(0f, 28f).dp.toPx()
                        if (dragCorner > 0.5f) {
                            shape = RoundedCornerShape(dragCorner)
                            clip = true
                        }
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && overlayBlurRadius > 0.5f) {
                            renderEffect = android.graphics.RenderEffect.createBlurEffect(
                                overlayBlurRadius, overlayBlurRadius, android.graphics.Shader.TileMode.CLAMP
                            ).asComposeRenderEffect()
                        }
                    }
            ) {
                ReactiveBackground(
            dominantColor  = targetDominantColor,
            palette        = albumPalette,
            mode           = bgModePref,
            isPlaying      = isPlaying,
            audioSessionId = PlaybackService.audioSessionId,
            dimForOverlay  = showLyrics || isFullscreenLyrics || queueOpen,
            modifier       = Modifier.fillMaxSize()
        ) {
            // 背景铺满整个屏幕（包括状态栏 / 导航栏下面）；内容再按安全区内缩。
            // 以前整块背景一起内缩，露出来的上下边缘是根容器的 surface 底色，浅色模式下就是两条大白边。
            Box(modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {

            val volumeBarWidth by animateDpAsState(
                targetValue = if (isDraggingVolume) 8.dp else 4.dp,
                label = "volumeWidth"
            )
            val volumeBarAlpha by animateFloatAsState(
                targetValue = if (isDraggingVolume) 1f else 0.6f,
                label = "volumeAlpha"
            )
            val isMuted = currentVolume == 0f

            val slashProgress by animateFloatAsState(
                targetValue = if (isMuted) 1f else 0f,
                animationSpec = tween(durationMillis = 350, easing = FastOutSlowInEasing),
                label = "slashAnim"
            )
            val fillAlpha by animateFloatAsState(
                targetValue = if (isMuted) 0f else 1f,
                animationSpec = tween(durationMillis = 350, easing = FastOutSlowInEasing),
                label = "fillAnim"
            )
            val targetRatio =
                if (maxVolume > 0) (currentVolume / maxVolume).coerceIn(0f, 1f) else 0f
            val animatedFillRatio by animateFloatAsState(
                targetValue = targetRatio,
                animationSpec = tween(
                    durationMillis = if (isDraggingVolume) 0 else 350,
                    easing = FastOutSlowInEasing
                ),
                label = "barAnim"
            )

            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .width(48.dp)
                    .align(Alignment.CenterStart)
                    .zIndex(10f),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.height(320.dp)
                ) {

                    val baseColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f)
                    val strokeWidthDp = 1.5.dp

                    androidx.compose.foundation.Canvas(modifier = Modifier.size(10.dp)) {
                        val strokeW = strokeWidthDp.toPx()
                        val radius = size.width / 2f
                        drawCircle(
                            color = baseColor,
                            radius = radius,
                            style = androidx.compose.ui.graphics.drawscope.Stroke(width = strokeW)
                        )
                        if (fillAlpha > 0f) drawCircle(
                            color = baseColor.copy(alpha = baseColor.alpha * fillAlpha),
                            radius = radius - strokeW / 2f
                        )
                        if (slashProgress > 0f) {
                            val extension = size.width * 0.3f
                            val startPt =
                                androidx.compose.ui.geometry.Offset(-extension, -extension)
                            val endTarget = androidx.compose.ui.geometry.Offset(
                                size.width + extension,
                                size.height + extension
                            )
                            val currentEnd = androidx.compose.ui.geometry.Offset(
                                x = startPt.x + (endTarget.x - startPt.x) * slashProgress,
                                y = startPt.y + (endTarget.y - startPt.y) * slashProgress
                            )
                            drawLine(
                                color = baseColor,
                                start = startPt,
                                end = currentEnd,
                                strokeWidth = strokeW,
                                cap = androidx.compose.ui.graphics.StrokeCap.Round
                            )
                        }
                    }

                    Spacer(Modifier.height(16.dp))
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .width(32.dp)
                            .pointerInput(Unit) {
                                detectVerticalDragGestures(
                                    onDragStart = { isDraggingVolume = true },
                                    onDragEnd = { isDraggingVolume = false },
                                    onDragCancel = { isDraggingVolume = false },
                                    onVerticalDrag = { change, dragAmount ->
                                        change.consume()
                                        val sensitivity = maxVolume / 600f
                                        currentVolume =
                                            (currentVolume - dragAmount * sensitivity).coerceIn(
                                                0f,
                                                maxVolume
                                            )
                                        audioManager.setStreamVolume(
                                            AudioManager.STREAM_MUSIC,
                                            currentVolume.roundToInt(),
                                            0
                                        )
                                    }
                                )
                            },
                        contentAlignment = Alignment.BottomCenter
                    ) {
                        Box(
                            modifier = Modifier.fillMaxHeight().width(volumeBarWidth).background(
                                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.15f),
                                CircleShape
                            )
                        )
                        Box(
                            modifier = Modifier.fillMaxWidth().fillMaxHeight(animatedFillRatio)
                                .align(Alignment.BottomCenter)
                        ) {
                            Box(
                                modifier = Modifier.fillMaxSize()
                                    .wrapContentWidth(Alignment.CenterHorizontally)
                                    .width(volumeBarWidth).background(
                                        MaterialTheme.colorScheme.primary.copy(alpha = volumeBarAlpha),
                                        CircleShape
                                    )
                            )
                        }
                    }

                    Spacer(Modifier.height(16.dp))
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .clickable {
                                if (currentVolume > 0f) {
                                    preMuteVolume = currentVolume; currentVolume = 0f
                                } else {
                                    currentVolume =
                                        if (preMuteVolume > 0f) preMuteVolume else maxVolume / 3f
                                }
                                audioManager.setStreamVolume(
                                    AudioManager.STREAM_MUSIC,
                                    currentVolume.roundToInt(),
                                    0
                                )
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier.height(2.dp).width(12.dp).background(
                                if (isMuted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(
                                    alpha = 0.5f
                                ), CircleShape
                            )
                        )
                    }
                }
            }

            AnimatedContent(
                targetState = isLandscape,
                transitionSpec = {
                    (fadeIn(tween(300, easing = FastOutSlowInEasing)) +
                        scaleIn(initialScale = 0.96f, animationSpec = tween(320, easing = FastOutSlowInEasing))) togetherWith
                        (fadeOut(tween(200, easing = FastOutSlowInEasing)) +
                            scaleOut(targetScale = 0.98f, animationSpec = tween(200, easing = FastOutSlowInEasing)))
                },
                modifier = Modifier.fillMaxSize(),
                label = "playerOrientationTransition"
            ) { landscapeLayout ->
            if (landscapeLayout) {
                val fsLyricsActive = isFullscreenLyrics && lrcLines.isNotEmpty()
                // ── 横屏布局 (恢复平板优美排版 + 兼容手机高度 + 全屏歌词平滑过渡) ──
                Column(
                    modifier = Modifier.fillMaxSize()
                        .padding(start = 48.dp, end = 24.dp, top = 12.dp, bottom = 12.dp)
                        .scrollable(
                            state = listState,
                            orientation = Orientation.Vertical,
                            reverseDirection = true,
                            enabled = fsLyricsActive && !queueOpen,
                            interactionSource = externalLyricsInteraction
                        )
                        .tapOnlyWithoutDrag(enabled = fsLyricsActive) { onLyricsTap() }
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().height(52.dp).pointerInput(isFullscreenLyrics) {
                            detectVerticalDragGestures(
                                onDragCancel = { scope.launch { dismissOffsetY.animateTo(0f, com.auralis.app.ui.theme.AuralisMotion.bouncy) } },
                                onDragEnd = {
                                    if (dismissOffsetY.value > 150f) {
                                        if (isFullscreenLyrics) {
                                            isFullscreenLyrics = false
                                            scope.launch { dismissOffsetY.animateTo(0f, com.auralis.app.ui.theme.AuralisMotion.snappy) }
                                        } else {
                                            onBackClick()
                                        }
                                    } else {
                                        scope.launch { dismissOffsetY.animateTo(0f, com.auralis.app.ui.theme.AuralisMotion.bouncy) }
                                    }
                                }
                            ) { change, dy ->
                                change.consume()
                                val next = (dismissOffsetY.value + dy).coerceAtLeast(0f)
                                scope.launch { dismissOffsetY.snapTo(next) }
                            }
                        },
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f, fill = false).padding(end = 4.dp)
                        ) {
                            IconButton(onClick = {
                                if (isFullscreenLyrics) isFullscreenLyrics = false else onBackClick()
                            }) {
                                Icon(
                                    Icons.Filled.KeyboardArrowDown,
                                    "Back",
                                    modifier = Modifier.size(32.dp),
                                    tint = controlColors().content
                                )
                            }
                            CollapsibleOutputDevicePill(
                                onOpenDeviceSheet = { showOutputDeviceSheet = true },
                                modifier = Modifier.padding(start = 6.dp),
                                forceCompact = toolsExpanded
                            )
                        }
                        CollapsibleToolsHost(
                            expanded = toolsExpanded,
                            onToggle = { toolsExpanded = !toolsExpanded },
                            onDismiss = { toolsExpanded = false },
                            onInteraction = { toolsInteractionTick++ },
                            onHoldingChange = { toolsHolding = it }
                        ) {
                            TopBarToolsItems()
                        }
                    }

                    val centerCompensationPad by animateDpAsState(
                        targetValue = if (fsLyricsActive) 24.dp else 0.dp,
                        animationSpec = tween(360, easing = FastOutSlowInEasing),
                        label = "fsLyricsPad"
                    )

                    val fsProgress by animateFloatAsState(
                        targetValue = if (fsLyricsActive) 1f else 0f,
                        animationSpec = tween(360, easing = FastOutSlowInEasing),
                        label = "fsLyricsGpuProgress"
                    )

                    if (isCompactLandscape) {
                        // ── 手机横屏：恒定歌词列宽 + 纯 GPU 平移放大，彻底消除横屏点歌词时的逐帧文本重排卡顿 ──
                        BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth().padding(top = 2.dp, end = centerCompensationPad)) {
                            val totalW = maxWidth
                            val densityPx = LocalDensity.current
                            val leftRatio = 0.42f
                            val leftW = totalW * leftRatio
                            val gapW = 20.dp
                            val rightW = totalW - leftW - gapW
                            val leftGapPx = with(densityPx) { (leftW + gapW).toPx() }
                            val topControlsSpace by animateDpAsState(
                                targetValue = if (fsLyricsActive) 0.dp else 54.dp,
                                animationSpec = tween(320, easing = FastOutSlowInEasing),
                                label = "compactTopSpace"
                            )
                            val bottomControlsSpace by animateDpAsState(
                                targetValue = if (fsLyricsActive) 0.dp else 108.dp,
                                animationSpec = tween(320, easing = FastOutSlowInEasing),
                                label = "compactBottomSpace"
                            )

                            // 左侧封面栏：退场严格走 graphicsLayer，不触发布局收缩
                            if (fsProgress < 0.99f) {
                                Column(
                                    modifier = Modifier
                                        .width(leftW)
                                        .fillMaxHeight()
                                        .align(Alignment.CenterStart)
                                        .graphicsLayer {
                                            alpha = (1f - fsProgress * 1.45f).coerceIn(0f, 1f)
                                            translationX = -leftGapPx * 0.20f * fsProgress
                                            val s = 1f - 0.05f * fsProgress
                                            scaleX = s
                                            scaleY = s
                                        },
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    BoxWithConstraints(
                                        modifier = Modifier.weight(1f).fillMaxWidth(),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        val coverSide = minOf(maxWidth, maxHeight)
                                        CoverArtView(
                                            imageModifier = Modifier.playerCoverFrame(
                                                size = coverSide,
                                                corner = 14.dp,
                                                glowColor = accentColorAnim.value
                                            ),
                                            transitionLabel = "coverTransitionLandscape"
                                        )
                                    }
                                    Spacer(Modifier.height(2.dp))
                                    ProgressPart(isLandscapeLayout = true, compact = true)
                                }
                            }

                            // 右侧顶部标题与底部控制区（GPU 淡出 + 位移，不影响歌词列宽）
                            if (fsProgress < 0.99f) {
                                Box(
                                    modifier = Modifier
                                        .width(rightW)
                                        .fillMaxHeight()
                                        .align(Alignment.CenterEnd)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier
                                            .align(Alignment.TopCenter)
                                            .fillMaxWidth()
                                            .graphicsLayer {
                                                alpha = (1f - fsProgress * 1.55f).coerceIn(0f, 1f)
                                                translationY = -20.dp.toPx() * fsProgress
                                            }
                                    ) {
                                        PlayerTitleSection(
                                            title = title,
                                            artist = artist,
                                            spec = spec,
                                            onArtistClick = handleArtistTap,
                                            onSpecClick = { showQualitySheet = true },
                                            compact = true,
                                            alignStart = true,
                                            modifier = Modifier.weight(1f)
                                        )
                                        CompactToolIcons()
                                    }
                                    Column(
                                        modifier = Modifier
                                            .align(Alignment.BottomCenter)
                                            .fillMaxWidth()
                                            .graphicsLayer {
                                                alpha = (1f - fsProgress * 1.55f).coerceIn(0f, 1f)
                                                translationY = 24.dp.toPx() * fsProgress
                                            }
                                    ) {
                                        CompactExtrasRow()
                                        TransportRow(compact = true, isLandscapeLayout = true)
                                    }
                                }
                            }

                            // 歌词容器：宽度锁定 rightW，切全屏时仅在 GPU 上平滑滑至正中并微幅放大，零重排卡顿
                            Box(
                                modifier = Modifier
                                    .width(rightW)
                                    .fillMaxHeight()
                                    .align(Alignment.Center)
                                    .padding(top = topControlsSpace, bottom = bottomControlsSpace)
                                    .graphicsLayer {
                                        translationX = (leftGapPx / 2f) * (1f - fsProgress)
                                        val s = 1f + 0.14f * fsProgress
                                        scaleX = s
                                        scaleY = s
                                    }
                            ) { LyricsOrQueue() }
                        }
                    } else SharedTransitionLayout(modifier = Modifier.weight(1f).fillMaxWidth()) {
                     AnimatedContent(
                        targetState = tabletNoLyrics,
                        transitionSpec = {
                            // 封面靠共享元素平滑"滑"到新位置；其余内容错开 120ms 淡入并轻微放大，旧内容快速淡出
                            (fadeIn(tween(520, delayMillis = 120)) + scaleIn(initialScale = 0.96f, animationSpec = tween(520, delayMillis = 120))) togetherWith
                                fadeOut(tween(240))
                        },
                        modifier = Modifier.fillMaxSize(),
                        label = "tabletLyricsMode"
                    ) { noLyrics ->
                      val tabletShared = Modifier.sharedElement(
                          rememberSharedContentState(key = "tabletCover"),
                          animatedVisibilityScope = this
                      )
                      if (noLyrics) {
                        // ── 平板 · 无歌词：单栏居中；两侧可选"队列 / 歌曲信息"（同宽同高、上下居中，左右对称）──
                        Row(
                            modifier = Modifier.fillMaxSize().padding(top = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val showQueuePanel = tabletSidePanel == "queue" || tabletSidePanel == "full"
                            val showInfoPanel = tabletSidePanel == "full"
                            if (showQueuePanel) {
                                var sideSaveTrigger by remember { mutableIntStateOf(0) }
                                SidePanelCard(
                                    title = stringResource(R.string.queue_panel_title),
                                    modifier = Modifier.weight(0.75f).fillMaxHeight(0.8f),
                                    headerAction = if ((mediaController?.mediaItemCount ?: 0) > 0) {
                                        {
                                            Surface(
                                                onClick = { sideSaveTrigger++ },
                                                shape = RoundedCornerShape(14.dp),
                                                color = Color.Black.copy(alpha = 0.24f),
                                                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.24f))
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Icon(
                                                        Icons.Filled.PlaylistAdd,
                                                        stringResource(R.string.queue_save_as_playlist),
                                                        tint = Color.White,
                                                        modifier = Modifier.size(14.dp)
                                                    )
                                                    Spacer(Modifier.width(4.dp))
                                                    Text(
                                                        stringResource(R.string.queue_save_as_playlist),
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = Color.White,
                                                        fontWeight = FontWeight.Medium,
                                                        maxLines = 1,
                                                        softWrap = false
                                                    )
                                                }
                                            }
                                        }
                                    } else null
                                ) {
                                    QueueContent(
                                        modifier = Modifier.fillMaxWidth().weight(1f),
                                        showHeader = false,
                                        externalSaveTrigger = sideSaveTrigger
                                    )
                                }
                            } else Spacer(Modifier.weight(0.75f))
                            Spacer(Modifier.width(16.dp))

                            Column(
                                modifier = Modifier.weight(1.6f).fillMaxHeight(),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                // 封面区吃掉"剩余高度"：窗口矮、开了律动条时封面自动缩小，工具条再也不会被挤出框外
                                BoxWithConstraints(
                                    modifier = Modifier.weight(1f).fillMaxWidth(),
                                    contentAlignment = Alignment.Center
                                ) {
                                    val coverSide = minOf(maxWidth, maxHeight).coerceAtMost(300.dp)
                                    AnimatedContent(
                                        targetState = queueOpen && !showQueuePanel,
                                        transitionSpec = {
                                            val sign = if (targetState) 1 else -1
                                            (slideInHorizontally(tween(340)) { sign * it / 3 } + fadeIn(tween(300))) togetherWith
                                                (slideOutHorizontally(tween(300)) { -sign * it / 3 } + fadeOut(tween(220)))
                                        },
                                        label = "tabletCoverOrQueue"
                                    ) { q ->
                                        if (q) QueueCard(Modifier.fillMaxSize()) else Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                                            CoverArtView(
                                                imageModifier = Modifier.playerCoverFrame(
                                                    size = coverSide,
                                                    corner = 20.dp,
                                                    glowColor = accentColorAnim.value
                                                ),
                                                transitionLabel = "coverTransitionTablet",
                                                innerShared = tabletShared
                                            )
                                        }
                                    }
                                }
                                Spacer(Modifier.height(10.dp))
                                PlayerTitleSection(
                                    title = title,
                                    artist = artist,
                                    spec = spec,
                                    onArtistClick = handleArtistTap,
                                    onSpecClick = { showQualitySheet = true },
                                    compact = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Column(modifier = Modifier.widthIn(max = 560.dp)) { ControlsSection(isLandscapeLayout = true) }
                            }

                            Spacer(Modifier.width(16.dp))
                            if (showInfoPanel) {
                                SongInfoPanel(spec = spec, modifier = Modifier.weight(0.75f).fillMaxHeight(0.8f))
                            } else Spacer(Modifier.weight(0.75f))
                        }
                      } else {
                        BoxWithConstraints(modifier = Modifier.fillMaxSize().padding(top = 4.dp, end = centerCompensationPad)) {
                            val totalW = maxWidth
                            val totalH = maxHeight
                            val densityPx = LocalDensity.current
                            val leftW = totalW * 0.40f
                            val gapW = 24.dp
                            val rightW = totalW - leftW - gapW
                            val leftGapPx = with(densityPx) { (leftW + gapW).toPx() }
                            val bottomControlsSpace by animateDpAsState(
                                targetValue = if (fsLyricsActive) 0.dp else 184.dp,
                                animationSpec = tween(340, easing = FastOutSlowInEasing),
                                label = "tabletBottomSpace"
                            )

                            if (fsProgress < 0.99f) {
                                Column(
                                    modifier = Modifier
                                        .width(leftW)
                                        .fillMaxHeight()
                                        .align(Alignment.CenterStart)
                                        .padding(bottom = bottomControlsSpace * 0.65f)
                                        .graphicsLayer {
                                            alpha = (1f - fsProgress * 1.45f).coerceIn(0f, 1f)
                                            translationX = -leftGapPx * 0.18f * fsProgress
                                            val s = 1f - 0.05f * fsProgress
                                            scaleX = s
                                            scaleY = s
                                        },
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center
                                ) {
                                    PlayerTitleSection(
                                        title = title,
                                        artist = artist,
                                        spec = spec,
                                        onArtistClick = handleArtistTap,
                                        onSpecClick = { showQualitySheet = true },
                                        compact = true,
                                        modifier = Modifier.fillMaxWidth()
                                    )

                                    Spacer(Modifier.height(18.dp))

                                    val leftAvailH = (totalH - bottomControlsSpace * 0.65f).coerceAtLeast(220.dp)
                                    val imageSize = minOf(leftW * 0.72f, leftAvailH * 0.52f).coerceIn(172.dp, 244.dp)
                                    val imageModifier = Modifier.playerCoverFrame(
                                        size = imageSize,
                                        corner = 18.dp,
                                        glowColor = accentColorAnim.value
                                    )

                                    CoverArtView(imageModifier = imageModifier, transitionLabel = "coverTransitionLandscape", innerShared = tabletShared)
                                }

                                Box(
                                    modifier = Modifier
                                        .width(rightW)
                                        .align(Alignment.BottomEnd)
                                        .graphicsLayer {
                                            alpha = (1f - fsProgress * 1.55f).coerceIn(0f, 1f)
                                            translationY = 28.dp.toPx() * fsProgress
                                        }
                                ) {
                                    ControlsSection(isLandscapeLayout = true)
                                }
                            }

                            Box(
                                modifier = Modifier
                                    .width(rightW)
                                    .fillMaxHeight()
                                    .align(Alignment.Center)
                                    .padding(bottom = bottomControlsSpace)
                                    .graphicsLayer {
                                        translationX = (leftGapPx / 2f) * (1f - fsProgress)
                                        val s = 1f + 0.08f * fsProgress
                                        scaleX = s
                                        scaleY = s
                                    }
                            ) { LyricsOrQueue() }
                        }
                      }
                     }
                    }
                }

            } else {
                // ── 竖屏布局 ──
                Column(
                    modifier = Modifier.fillMaxSize()
                        .padding(start = 48.dp, end = 24.dp, top = 8.dp, bottom = 8.dp)
                        .scrollable(
                            state = listState,
                            orientation = Orientation.Vertical,
                            reverseDirection = true,
                            enabled = isFullscreenLyrics && lrcLines.isNotEmpty() && !queueOpen,
                            interactionSource = externalLyricsInteraction
                        )
                        .tapOnlyWithoutDrag(enabled = isFullscreenLyrics && lrcLines.isNotEmpty()) { onLyricsTap() },
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().height(52.dp).pointerInput(isFullscreenLyrics) {
                            // 跟手下拉关闭全屏：手指拖动时画面实时下移与圆角收缩
                            detectVerticalDragGestures(
                                onDragCancel = { scope.launch { dismissOffsetY.animateTo(0f, com.auralis.app.ui.theme.AuralisMotion.bouncy) } },
                                onDragEnd = {
                                    if (dismissOffsetY.value > 150f) {
                                        if (isFullscreenLyrics) {
                                            isFullscreenLyrics = false
                                            scope.launch { dismissOffsetY.animateTo(0f, com.auralis.app.ui.theme.AuralisMotion.snappy) }
                                        } else {
                                            onBackClick()
                                        }
                                    } else {
                                        scope.launch { dismissOffsetY.animateTo(0f, com.auralis.app.ui.theme.AuralisMotion.bouncy) }
                                    }
                                }
                            ) { change, dy ->
                                change.consume()
                                val next = (dismissOffsetY.value + dy).coerceAtLeast(0f)
                                scope.launch { dismissOffsetY.snapTo(next) }
                            }
                        },
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f, fill = false).padding(end = 4.dp)
                        ) {
                            IconButton(onClick = {
                                if (isFullscreenLyrics) isFullscreenLyrics = false else onBackClick()
                            }) {
                                Icon(
                                    Icons.Filled.KeyboardArrowDown,
                                    "Back",
                                    modifier = Modifier.size(32.dp),
                                    tint = controlColors().content
                                )
                            }
                            CollapsibleOutputDevicePill(
                                onOpenDeviceSheet = { showOutputDeviceSheet = true },
                                modifier = Modifier.padding(start = 6.dp),
                                forceCompact = toolsExpanded
                            )
                        }
                        CollapsibleToolsHost(
                            expanded = toolsExpanded,
                            onToggle = { toolsExpanded = !toolsExpanded },
                            onDismiss = { toolsExpanded = false },
                            onInteraction = { toolsInteractionTick++ },
                            onHoldingChange = { toolsHolding = it }
                        ) {
                            TopBarToolsItems()
                        }
                    }

                    Box(
                        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        if (lrcLines.isNotEmpty() && !isFullscreenLyrics) {
                            CoverLyricsSegmentedControl(
                                showLyrics = showLyrics,
                                onCoverSelect = { showLyrics = false; isFullscreenLyrics = false; lyricsEnteredFromMini = false; queueOpen = false },
                                onLyricsSelect = { showLyrics = true; isFullscreenLyrics = false; lyricsEnteredFromMini = false; queueOpen = false }
                            )
                        }
                    }

                    Spacer(Modifier.height(8.dp))
                    // 页面：0 封面 / 1 歌词 / 2 队列。封面以外的区域（页面区、标题区）左右滑动可以在封面 ↔ 歌词之间切换；
                    // 封面本身左右滑动仍然是切歌。方向默认是"向左滑 → 歌词"，歌词设置里可以反转。
                    val pageState = when { queueOpen -> 2; showLyrics || isFullscreenLyrics -> 1; else -> 0 }
                    val pageSwipe = Modifier.pointerInput(lrcLines.isNotEmpty()) {
                        var total = 0f
                        detectHorizontalDragGestures(
                            onDragStart = { total = 0f },
                            onDragCancel = { total = 0f },
                            onDragEnd = {
                                if (kotlin.math.abs(total) > 90f) {
                                    val toLyrics = total < 0f      // 手指向左滑 → 歌词页；向右滑 → 封面页
                                    lyricsEnteredFromMini = false
                                    queueOpen = false
                                    if (toLyrics) {
                                        if (lrcLines.isNotEmpty()) { showLyrics = true; isFullscreenLyrics = false }
                                    } else {
                                        showLyrics = false; isFullscreenLyrics = false
                                    }
                                }
                            }
                        ) { _, dx -> total += dx }
                    }
                    Box(
                        modifier = Modifier.weight(1f).fillMaxWidth().then(pageSwipe),
                        contentAlignment = Alignment.Center
                    ) {
                      AnimatedContent(
                        targetState = pageState,
                        transitionSpec = {
                            val forward = targetState > initialState
                            val sign = if (forward) 1 else -1
                            val s = sign      // 1 = 新页面从右边滑入
                            (slideInHorizontally(tween(340)) { s * it / 3 } + fadeIn(tween(300))) togetherWith
                                (slideOutHorizontally(tween(300)) { -s * it / 3 } + fadeOut(tween(220)))
                        },
                        label = "portraitPages"
                      ) { page ->
                        if (page == 2) {
                            QueueCard(Modifier.fillMaxSize())
                        } else if (page == 1 && lrcLines.isNotEmpty()) {
                            LazyColumn(
                                state = listState,
                                modifier = Modifier.fillMaxSize().verticalFadeEdges().onSizeChanged { lyricsViewportPx = it.height }
                                    .tapOnlyWithoutDrag(enabled = true) { onLyricsTap() },
                                horizontalAlignment = Alignment.CenterHorizontally,
                                contentPadding = PaddingValues(vertical = lyricsVerticalPadding)
                            ) {
                                itemsIndexed(
                                    items = lrcLines,
                                    key = { index, line -> "${line.timeMs}_$index" },
                                    contentType = { _, _ -> "lyric_line" }
                                ) { index, line ->
                                    LyricLineItem(
                                        text = line.text,
                                        timeMs = line.timeMs,
                                        words = if (showWords) line.words else null,
                            translation = if (showTranslation) line.translation else null,
                                        positionProvider = { (mediaController?.currentPosition ?: 0L) + lyricOffsetMs },
                                        isCurrent = lrcLines.getOrNull(index)?.timeMs == currentActiveTimeMs && currentActiveTimeMs >= 0L,
                                        isPausedForInteraction = isLyricsPausedForInteraction,
                                        fontSizeSp = lyricsEffectiveFont,
                                        showTime = !isCompactLandscape || isLyricsPausedForInteraction,
                                        allowBlur = when (lyricsBlurModePref) {
                                            "off" -> false
                                            "focus" -> index != currentLyricIndex
                                            else -> index != currentLyricIndex && index != currentLyricIndex + 1
                                        },
                                        blurDistance = computeLyricDistance(lyricsBlurModePref, index, currentLyricIndex),
                                        onSeek = {
                                            mediaController?.seekTo((line.timeMs - lyricOffsetMs).coerceAtLeast(0L))
                                            positionState.longValue = (line.timeMs - lyricOffsetMs).coerceAtLeast(0L)
                                            isLyricsPausedForInteraction = false
                                        },
                                        onLongClick = {
                                            haptics.tap()
                                            shareCardInitialLyricIndex = index
                                            showShareCardSheet = true
                                        }
                                    )
                                }
                            }
                        } else if (page == 1) {
                            LyricsEmptyOrLoading()
                        } else {
                            // 封面边长 = min(可用宽度, 可用高度, 320dp)，永远是正方形，不会再被压成长方形裁掉上下
                            val imageModifier = Modifier.playerCoverFrameSquare(
                                maxSize = 320.dp,
                                corner = 24.dp,
                                glowColor = accentColorAnim.value
                            )

                            // 高清渐进式加载 (无损画质 + 0延迟占位 + 双击红心 + 左右滑切歌)
                            CoverArtView(imageModifier = imageModifier, transitionLabel = "coverTransitionPortrait", onCoverTap = { if (lrcLines.isNotEmpty()) { showLyrics = true; isFullscreenLyrics = false } })
                        }
                      }
                    }

                    AnimatedVisibility(visible = !isFullscreenLyrics) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Spacer(Modifier.height(12.dp))
                            PlayerTitleSection(
                                title = title,
                                artist = artist,
                                spec = spec,
                                onArtistClick = handleArtistTap,
                                onSpecClick = { showQualitySheet = true },
                                modifier = pageSwipe
                            )
                            if (!showLyrics && lrcLines.isNotEmpty()) {
                                Spacer(Modifier.height(8.dp))
                                // 迷你歌词：固定高度的容器，换句时旧句淡出上移、新句淡入上移，不再闪；
                                // 默认显示原文（设置里可选 译文 / 双语）；放不下时按演唱进度滚动，滚到尾端就停；
                                // 点一下直接进入全屏歌词，在全屏歌词里再点一次回到封面。
                                AnimatedContent(
                                    targetState = currentActiveTimeMs,
                                    transitionSpec = {
                                        (fadeIn(tween(240)) + slideInVertically(tween(280)) { it / 2 }) togetherWith
                                            (fadeOut(tween(150)) + slideOutVertically(tween(220)) { -it / 2 })
                                    },
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(if (miniLyricMode == "both") 54.dp else 28.dp)
                                        .padding(horizontal = 24.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { showLyrics = true; isFullscreenLyrics = true; lyricsEnteredFromMini = true },
                                    label = "miniLyric"
                                ) { t ->
                                    val line = lrcLines.firstOrNull { it.timeMs == t && t >= 0L }
                                    if (line != null && line.text.isNotBlank()) {
                                        val tr = line.translation?.takeIf { it.isNotBlank() }
                                        val useTr = miniLyricMode == "translation" && tr != null
                                        val main = if (useTr) (tr ?: line.text) else line.text
                                        val next = lrcLines.firstOrNull { it.timeMs > line.timeMs }
                                        val dur = (next?.timeMs ?: (line.timeMs + 6000L)) - line.timeMs
                                        Column(
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.Center
                                        ) {
                                            MiniLyricTicker(
                                                text = main,
                                                words = if (!useTr && showWords) line.words else null,
                                                lineStartMs = line.timeMs,
                                                lineDurationMs = dur,
                                                positionProvider = { (mediaController?.currentPosition ?: 0L) + lyricOffsetMs },
                                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                            if (miniLyricMode == "both" && tr != null) {
                                                MiniLyricTicker(
                                                    text = tr,
                                                    words = null,
                                                    lineStartMs = line.timeMs,
                                                    lineDurationMs = dur,
                                                    positionProvider = { (mediaController?.currentPosition ?: 0L) + lyricOffsetMs },
                                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f),
                                                    small = true,
                                                    modifier = Modifier.fillMaxWidth()
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            // ── Audio quality badge removed ──
                            Spacer(Modifier.height(8.dp))
                            ControlsSection(isLandscapeLayout = false)
                            Spacer(Modifier.height(4.dp))
                        }
                    }
                }
            }
            }
        }
        }
        }
        } // blur backdrop Box

        PlayerTutorialCard(
            visible = showTutorial,
            onDone = {
                showTutorial = false
                prefs.edit().putBoolean("player_tutorial_seen_v1", true).apply()
            },
            onSkip = {
                showTutorial = false
                prefs.edit()
                    .putBoolean("player_tutorial_seen_v1", true)
                    .putBoolean("home_tutorial_seen_v1", true)
                    .apply()
            }
        )

        InlineOverlayCard(visible = showShareCardSheet, onDismiss = {
            showShareCardSheet = false
            shareCardInitialLyricIndex = null
        }) {
            ShareCardSheetContent(
                audioPath = audioPath,
                title = title,
                artist = artist,
                album = songDetailsInfo?.album.orEmpty(),
                spec = spec,
                lrcLines = lrcLines,
                currentLyricIndex = currentLyricIndex,
                albumPalette = albumPalette,
                onClose = {
                    showShareCardSheet = false
                    shareCardInitialLyricIndex = null
                },
                initialLyricIndex = shareCardInitialLyricIndex
            )
        }

        // 倍速调节（与玻璃胶囊统一材质的底部磨砂玻璃卡片）
        InlineOverlayCard(visible = showSpeedSheet, onDismiss = { showSpeedSheet = false }) {
            var tempSpeed by remember(playbackSpeed, showSpeedSheet) { mutableFloatStateOf(playbackSpeed) }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    stringResource(R.string.playback_speed_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                TextButton(
                    onClick = {
                        tempSpeed = 1.0f
                        playbackSpeed = 1.0f
                        prefs.edit().putFloat("playback_speed", 1.0f).apply()
                        mediaController?.playbackParameters = PlaybackParameters(1.0f, 1.0f)
                    },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Text(
                        stringResource(R.string.action_reset_1x),
                        maxLines = 1,
                        softWrap = false
                    )
                }
                Surface(
                    onClick = { showSpeedSheet = false },
                    shape = CircleShape,
                    color = Color.White.copy(alpha = 0.08f),
                    border = androidx.compose.foundation.BorderStroke(0.7.dp, Color.White.copy(alpha = 0.14f)),
                    modifier = Modifier.size(32.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.Filled.Close,
                            contentDescription = stringResource(R.string.action_close),
                            modifier = Modifier.size(17.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                stringResource(R.string.current_speed_label, String.format("%.2fx", tempSpeed)),
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(8.dp))
            val speedSliderLabel = stringResource(R.string.a11y_playback_speed_slider)
            Slider(
                value = tempSpeed,
                onValueChange = {
                    tempSpeed = it
                    playbackSpeed = it
                    prefs.edit().putFloat("playback_speed", it).apply()
                    mediaController?.playbackParameters = PlaybackParameters(it, it)
                },
                valueRange = 0.5f..2.0f,
                modifier = Modifier.semantics {
                    contentDescription = speedSliderLabel
                    stateDescription = String.format("%.2fx", tempSpeed)
                }
            )
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(R.string.natural_speed_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        // 歌词设置：始终可从顶栏开启；当当前曲目无歌词时，自动置灰禁用依赖歌词文本的显示选项，保留「屏幕常亮 / 选词 / 导入 .lrc」可用
        InlineOverlayCard(visible = showLyricSettings, onDismiss = { showLyricSettings = false }) {
            val hasLyrics = lrcLines.isNotEmpty()
            Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                AuralisSheetHeader(
                    title = stringResource(R.string.lyric_settings_title),
                    onClose = { showLyricSettings = false }
                )
                Spacer(Modifier.height(10.dp))
                Column(modifier = Modifier.fillMaxWidth().alpha(if (hasLyrics) 1f else 0.38f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.lyric_font_size), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        Text("${lyricsFontSize.toInt()}sp", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    val lyricSliderLabel = stringResource(R.string.a11y_lyric_font_slider)
                    Slider(
                        value = lyricsFontSize,
                        onValueChange = { lyricsFontSize = it.coerceIn(12f, 36f) },
                        enabled = hasLyrics,
                        valueRange = 12f..36f,
                        modifier = Modifier.semantics {
                            contentDescription = lyricSliderLabel
                            stateDescription = "${lyricsFontSize.toInt()}sp"
                        }
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.lyric_time_offset), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        LyricOffsetControl(enabled = hasLyrics)
                    }
                }
                HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))
                LyricSwitchRow(stringResource(R.string.lyric_show_translation), showTranslation, enabled = hasLyrics) {
                    showTranslation = it; prefs.edit().putBoolean("bilingual_lyrics_enabled", it).apply()
                }
                LyricSwitchRow(stringResource(R.string.lyric_show_words), showWords, enabled = hasLyrics) {
                    showWords = it; prefs.edit().putBoolean("word_lyrics_enabled", it).apply()
                }
                LyricSwitchRow(stringResource(R.string.keep_screen_on), isKeepScreenOn, enabled = true) {
                    isKeepScreenOn = it
                }
                Spacer(Modifier.height(6.dp))
                Column(modifier = Modifier.fillMaxWidth().alpha(if (hasLyrics) 1f else 0.38f)) {
                    Text(stringResource(R.string.lyric_blur_mode), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(6.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf(
                            "off" to stringResource(R.string.lyric_blur_off),
                            "next" to stringResource(R.string.lyric_blur_next),
                            "focus" to stringResource(R.string.lyric_blur_focus)
                        ).forEach { (key, label) ->
                            FilterChip(
                                selected = lyricsBlurModePref == key,
                                enabled = hasLyrics,
                                onClick = { prefs.edit().putString("lyrics_blur_mode", key).apply() },
                                label = { Text(label, fontSize = 12.sp, maxLines = 1, softWrap = false) }
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(stringResource(R.string.lyric_mini_mode), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(6.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf(
                            "original" to stringResource(R.string.lyric_mini_original),
                            "translation" to stringResource(R.string.lyric_mini_translation),
                            "both" to stringResource(R.string.lyric_mini_both)
                        ).forEach { (key, label) ->
                            FilterChip(
                                selected = miniLyricMode == key,
                                enabled = hasLyrics,
                                onClick = { miniLyricMode = key; prefs.edit().putString("mini_lyric_mode", key).apply() },
                                label = { Text(label, fontSize = 12.sp, maxLines = 1, softWrap = false) }
                            )
                        }
                    }
                }
                HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { showLyricSettings = false; showLyricsSelectorDialog = true }) {
                        Icon(Icons.Default.Search, null, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.action_select_lyrics), maxLines = 1, softWrap = false)
                    }
                    OutlinedButton(onClick = { showLyricSettings = false; lrcPickerInPlayer.launch("*/*") }) {
                        Icon(Icons.Filled.FileOpen, null, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.action_import_lrc), maxLines = 1, softWrap = false)
                    }
                    OutlinedButton(
                        enabled = hasLyrics,
                        onClick = {
                            showLyricSettings = false
                            if (skipDeleteConfirm) doDeleteLyrics() else showDeleteLyricsConfirm = true
                        }
                    ) {
                        Icon(Icons.Outlined.DeleteOutline, null, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.action_delete_lyrics_cover), maxLines = 1, softWrap = false)
                    }
                }
            }
        }

        // 歌词来源小弹窗：歌词加载完成后从右侧滑入，几秒后自动滑出，点一下立刻收起
        LaunchedEffect(audioPath, lyricsLoading, lrcLines.isNotEmpty(), lyricsSource, lyricsWordInfo) {
            if (!lyricsLoading && lrcLines.isNotEmpty() && lyricsSource != LyricsSource.NONE) {
                delay(450)
                sourceChipVisible = true
                delay(3800)
                sourceChipVisible = false
            } else sourceChipVisible = false
        }
        val chipHasWords = lrcLines.any { it.words != null }
        val chipPlatform = when (lyricsSource) {
            LyricsSource.LOCAL -> stringResource(R.string.lyrics_source_local)
            LyricsSource.NETEASE -> stringResource(R.string.lyrics_source_netease)
            LyricsSource.QQ -> stringResource(R.string.lyrics_source_qq)
            LyricsSource.KUGOU -> stringResource(R.string.lyrics_source_kugou)
            LyricsSource.LRCLIB -> stringResource(R.string.lyrics_source_lrclib)
            else -> ""
        }
        val chipNote = if (chipHasWords) null else when (lyricsWordInfo) {
            "NO_YRC" -> stringResource(R.string.lyrics_word_note_no_yrc)
            "NO_CANDIDATE" -> stringResource(R.string.lyrics_word_note_no_match)
            "ERROR" -> stringResource(R.string.lyrics_word_note_error)
            else -> null
        }
        AnimatedVisibility(
            visible = sourceChipVisible,
            modifier = Modifier.align(Alignment.TopEnd).padding(top = if (isCompactLandscape) 56.dp else 78.dp),
            enter = slideInHorizontally(spring(dampingRatio = 0.8f, stiffness = 380f)) { it } + fadeIn(tween(220)),
            exit = slideOutHorizontally(tween(300)) { it } + fadeOut(tween(220))
        ) {
            LyricsSourceChip(
                platform = chipPlatform,
                wordLevel = chipHasWords,
                note = chipNote,
                onDismiss = { sourceChipVisible = false }
            )
        }

        InlineOverlayCard(visible = showArtistPickerSheet, onDismiss = { showArtistPickerSheet = false }) {
            AuralisSheetHeader(
                title = stringResource(R.string.choose_artist_title),
                onClose = { showArtistPickerSheet = false }
            )
            Spacer(Modifier.height(10.dp))
            artistPickerChoices.forEach { chosen ->
                Surface(
                    onClick = {
                        showArtistPickerSheet = false
                        onArtistClick(chosen)
                    },
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Filled.Person,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            chosen,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        // 音质详情 + 硬件直通信号链路：画在播放器自己的磨砂玻璃窗口里
        val qualitySpec = spec
        val bpStatus by PlaybackService.bitPerfectStatus.collectAsState()
        val offloadActive by PlaybackService.offloadState.collectAsState()
        val offloadHwActive by PlaybackService.offloadHardwareActive.collectAsState()
        val dsdInfo by PlaybackService.dsdRenderInfo.collectAsState()
        val qualityRoute by PlaybackService.audioRouteState.collectAsState()
        InlineOverlayCard(visible = showQualitySheet && qualitySpec != null, onDismiss = { showQualitySheet = false }) {
            if (qualitySpec != null) {
                val emeraldLive = Color(0xFF4ADE80)
                val platinum = Color(0xFFD6DFEE)

                AuralisSheetHeader(
                    title = qualitySpec.specText,
                    titleColor = qualitySpec.level.color,
                    onClose = { showQualitySheet = false }
                )

                // Illuminated Bit-Perfect / Direct achievement banner
                if (bpStatus.active) {
                    Spacer(Modifier.height(10.dp))
                    val bpPulse = rememberInfiniteTransition(label = "bpSheetLed")
                    val ledAlpha by bpPulse.animateFloat(
                        initialValue = 0.45f,
                        targetValue = 1f,
                        animationSpec = infiniteRepeatable(
                            animation = tween(1200, easing = FastOutSlowInEasing),
                            repeatMode = RepeatMode.Reverse
                        ),
                        label = "ledAlpha"
                    )
                    val appSr = "${bpStatus.appliedSampleRate / 1000.0} kHz"
                    val appBd = if (bpStatus.appliedBitDepth > 0) "${bpStatus.appliedBitDepth}-bit" else "PCM"
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = Color(0xFF0A2217).copy(alpha = 0.90f),
                        border = androidx.compose.foundation.BorderStroke(1.dp, emeraldLive.copy(alpha = 0.55f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(9.dp)
                                        .clip(CircleShape)
                                        .background(emeraldLive.copy(alpha = ledAlpha))
                                )
                                Text(
                                    stringResource(R.string.bitperfect_direct_illuminated),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = emeraldLive
                                )
                            }
                            Surface(
                                shape = CircleShape,
                                color = emeraldLive.copy(alpha = 0.16f)
                            ) {
                                Text(
                                    "$appSr · $appBd",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFFD7FFE4),
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))
                if (qualitySpec.format.isNotBlank()) QualityDetailRow(stringResource(R.string.detail_format), qualitySpec.format.uppercase())
                QualityDetailRow(stringResource(R.string.detail_sample_rate), "${qualitySpec.sampleRate / 1000.0} kHz")
                QualityDetailRow(stringResource(R.string.detail_bit_depth), if (qualitySpec.bitDepth > 0) "${qualitySpec.bitDepth} bit" else stringResource(R.string.bit_depth_unknown))
                if (qualitySpec.bitRate > 0) QualityDetailRow(stringResource(R.string.detail_bitrate), "${qualitySpec.bitRate / 1000} kbps")
                QualityDetailRow(
                    stringResource(R.string.detail_channels),
                    if (qualitySpec.isSpatial) "${stringResource(R.string.detail_channels_spatial)} ${qualitySpec.spatialLabel}" else stringResource(R.string.detail_channels_stereo)
                )

                HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f))

                Text(
                    stringResource(R.string.bitperfect_signal_path_title),
                    style = MaterialTheme.typography.labelMedium,
                    color = platinum,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(8.dp))

                // Visual 3-stage Signal Path Topology: Source -> Engine -> Hardware DAC
                val sourceSummary = buildString {
                    append(qualitySpec.format.ifBlank { "PCM" }.uppercase())
                    append(" ${qualitySpec.sampleRate / 1000.0}k")
                    if (qualitySpec.bitDepth > 0) append("/${qualitySpec.bitDepth}b")
                }
                val eqOrXfeedActive = (ParametricEqEngine.enabledState && !ParametricEqEngine.bypassedForDirect) ||
                    (CrossfeedEngine.enabled && !CrossfeedEngine.bypassedForDirect)
                val engineLabel = when {
                    dsdInfo.active && dsdInfo.isDop -> stringResource(R.string.bitperfect_engine_dop)
                    bpStatus.active -> stringResource(R.string.bitperfect_engine_direct)
                    offloadActive -> stringResource(R.string.bitperfect_engine_offload)
                    else -> stringResource(
                        if (eqOrXfeedActive) R.string.bitperfect_dsp_active else R.string.bitperfect_dsp_clean
                    )
                }
                val engineSub = when {
                    bpStatus.active -> "${bpStatus.appliedSampleRate / 1000.0}k / ${bpStatus.appliedBitDepth}b"
                    offloadActive -> if (offloadHwActive) "HW DSP" else "Offload"
                    else -> stringResource(R.string.bitperfect_engine_mixer)
                }
                val hardwareName = when {
                    bpStatus.active -> bpStatus.deviceName.ifBlank { "USB DAC" }
                    else -> qualityRoute.shortLabel(context)
                }
                val hardwareSub = when {
                    bpStatus.active && bpStatus.formatMatched -> stringResource(R.string.bitperfect_dac_locked)
                    bpStatus.active -> stringResource(R.string.bitperfect_dac_adaptive)
                    bpStatus.sinkSampleRate > 0 -> "${bpStatus.sinkSampleRate / 1000.0}kHz"
                    else -> qualityRoute.routeType.name
                }
                val stageAccent = when {
                    bpStatus.active -> emeraldLive
                    offloadActive -> MaterialTheme.colorScheme.primary
                    else -> platinum
                }

                @Composable
                fun TopologyStageCard(
                    tag: String,
                    titleText: String,
                    subText: String,
                    accent: Color,
                    highlighted: Boolean,
                    modifier: Modifier = Modifier
                ) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (highlighted) accent.copy(alpha = 0.12f) else Color.White.copy(alpha = 0.05f),
                        border = androidx.compose.foundation.BorderStroke(
                            0.8.dp,
                            if (highlighted) accent.copy(alpha = 0.45f) else Color.White.copy(alpha = 0.12f)
                        ),
                        modifier = modifier
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 9.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = tag,
                                style = MaterialTheme.typography.labelSmall,
                                fontSize = 9.sp,
                                color = accent.copy(alpha = 0.85f),
                                maxLines = 1
                            )
                            Spacer(Modifier.height(3.dp))
                            Text(
                                text = titleText,
                                style = MaterialTheme.typography.labelSmall,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = subText,
                                style = MaterialTheme.typography.labelSmall,
                                fontSize = 10.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    TopologyStageCard(
                        tag = stringResource(R.string.bitperfect_topology_source),
                        titleText = qualitySpec.format.ifBlank { "PCM" }.uppercase(),
                        subText = sourceSummary.removePrefix(qualitySpec.format.ifBlank { "PCM" }.uppercase()).trim(),
                        accent = platinum,
                        highlighted = false,
                        modifier = Modifier.weight(1f)
                    )
                    Text("→", color = stageAccent, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    TopologyStageCard(
                        tag = stringResource(R.string.bitperfect_topology_engine),
                        titleText = engineSub,
                        subText = engineLabel,
                        accent = stageAccent,
                        highlighted = bpStatus.active || offloadActive,
                        modifier = Modifier.weight(1.15f)
                    )
                    Text("→", color = stageAccent, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    TopologyStageCard(
                        tag = stringResource(R.string.bitperfect_topology_dac),
                        titleText = hardwareName,
                        subText = hardwareSub,
                        accent = if (bpStatus.active) emeraldLive else platinum,
                        highlighted = bpStatus.active,
                        modifier = Modifier.weight(1f)
                    )
                }

                if (bpStatus.active && bpStatus.sinkSampleRate > 0) {
                    Spacer(Modifier.height(8.dp))
                    val sinkBits = when (bpStatus.sinkEncoding) {
                        androidx.media3.common.C.ENCODING_PCM_16BIT -> "16bit"
                        androidx.media3.common.C.ENCODING_PCM_24BIT -> "24bit"
                        androidx.media3.common.C.ENCODING_PCM_32BIT -> "32bit"
                        androidx.media3.common.C.ENCODING_PCM_FLOAT -> "float32"
                        else -> "PCM"
                    }
                    Text(
                        stringResource(R.string.bitperfect_path_sink, "${bpStatus.sinkSampleRate / 1000.0}kHz", sinkBits),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (bpStatus.formatMatched) emeraldLive else MaterialTheme.colorScheme.tertiary
                    )
                }
                if (dsdInfo.active) {
                    Spacer(Modifier.height(6.dp))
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


        val audioRoute by PlaybackService.audioRouteState.collectAsState()
        val customCoverPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            if (uri != null && audioPath.isNotBlank()) {
                val targetPath = audioPath
                scope.launch {
                    val savedBmp = CoverArtCache.saveCustomCoverFromUri(context, targetPath, uri)
                    if (savedBmp != null) {
                        coverForceNetwork = false
                        coverRefreshNonce++
                        mediaController?.let { controller ->
                            val idx = controller.currentMediaItemIndex
                            val item = controller.currentMediaItem
                            if (idx >= 0 && item != null) {
                                val updatedMetadata = item.mediaMetadata.buildUpon()
                                    .setArtworkUri(android.net.Uri.parse("auralis://cover?path=${android.net.Uri.encode(targetPath)}&nonce=${System.currentTimeMillis()}"))
                                    .build()
                                controller.replaceMediaItem(idx, item.buildUpon().setMediaMetadata(updatedMetadata).build())
                            }
                        }
                        Toast.makeText(context, context.getString(R.string.custom_cover_updated), Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }

        if (showInfoDialog) AlertDialog(
            onDismissRequest = { showInfoDialog = false },
            modifier = Modifier
                .padding(horizontal = 20.dp, vertical = 16.dp)
                .fillMaxWidth()
                .widthIn(max = 480.dp)
                .heightIn(max = 600.dp),
            properties = DialogProperties(
                usePlatformDefaultWidth = false
            ),
            shape = RoundedCornerShape(24.dp),
            containerColor = rememberGlassSurfaceStyle(strong = true).fill,
            tonalElevation = 0.dp,
            title = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Filled.Info, null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        stringResource(R.string.song_details_title),
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        onClick = { showInfoDialog = false; showCoverSelectorDialog = true },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Icon(Icons.Filled.Image, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(
                            stringResource(R.string.action_select_cover),
                            fontSize = 12.sp,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            },
            text = {
                ApplyDialogBlur()
                Column(
                    modifier = Modifier
                        .verticalScroll(rememberScrollState())
                        .fillMaxWidth()
                ) {
                    val info = songDetailsInfo
                    if (info != null) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            // 0. Audio Signal Path Topology Card
                            val peqActive = ParametricEqEngine.isAttached() && ParametricEqEngine.isEnabled(context)
                            val rgActive = prefs.getBoolean("enable_replay_gain", false)
                            val dspLabel = when {
                                bpStatus.active && dsdInfo.isDop -> "DSD DoP ${dsdInfo.dsdLabel} (Direct)"
                                bpStatus.active -> "Bit-Perfect PCM (${bpStatus.appliedSampleRate / 1000.0}kHz / ${bpStatus.appliedBitDepth}bit)"
                                offloadActive -> "HW Offload"
                                else -> listOfNotNull(
                                    if (peqActive) "10-Band PEQ" else null,
                                    if (rgActive) "ReplayGain" else null
                                ).ifEmpty { listOf("Direct Mixer") }.joinToString(" + ")
                            }
                            val outputLabel = if (bpStatus.active && bpStatus.deviceName.isNotBlank()) {
                                "USB DAC · ${bpStatus.deviceName}"
                            } else {
                                audioRoute.shortLabel(context)
                            }
                            DetailSectionCard(
                                icon = Icons.Filled.Route,
                                title = stringResource(R.string.detail_section_topology),
                                badge = if (bpStatus.active) "Bit-Perfect" else null,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                DetailRow(
                                    stringResource(R.string.topology_source),
                                    "${info.extName} · ${info.sampleRateKhz}${if (info.bitDepth > 0) " · ${info.bitDepth}bit" else ""}"
                                )
                                DetailRow(stringResource(R.string.topology_dsp), dspLabel)
                                DetailRow(stringResource(R.string.topology_output), outputLabel)
                            }

                            // 1. Audio Specs Card
                            DetailSectionCard(
                                icon = Icons.Outlined.GraphicEq,
                                title = stringResource(R.string.detail_section_audio_specs),
                                badge = "${info.qualityLabel} · ${info.extName}",
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                DetailRow(stringResource(R.string.detail_sample_rate), info.sampleRateKhz)
                                DetailRow(
                                    stringResource(R.string.detail_bit_depth),
                                    if (info.bitDepth > 0) "${info.bitDepth} bit" else stringResource(R.string.bit_depth_unknown)
                                )
                                DetailRow(stringResource(R.string.detail_channels), "${info.channels} (${info.channelLabel})")
                                DetailRow(stringResource(R.string.detail_bitrate), "${info.bitrateKbps} kbps")
                                DetailRow(stringResource(R.string.detail_gain), info.gain)
                            }

                            // 2. Basic Info Card
                            DetailSectionCard(
                                icon = Icons.Outlined.Audiotrack,
                                title = stringResource(R.string.detail_section_basic),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                DetailRow(stringResource(R.string.detail_title), info.title)
                                DetailRow(stringResource(R.string.detail_artist), info.artist)
                                DetailRow(stringResource(R.string.detail_album), info.album)
                                val unknownGenre = stringResource(R.string.unknown_genre)
                                val unknownYear = stringResource(R.string.unknown_year)
                                if (info.genre.isNotBlank() && info.genre != unknownGenre) {
                                    DetailRow(stringResource(R.string.detail_genre), info.genre)
                                }
                                if (info.year.isNotBlank() && info.year != unknownYear) {
                                    DetailRow(stringResource(R.string.detail_year), info.year)
                                }
                            }

                            // 3. File & Footprint Card
                            DetailSectionCard(
                                icon = Icons.Outlined.Folder,
                                title = stringResource(R.string.detail_section_file_stats),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                DetailRow(stringResource(R.string.detail_size), info.sizeStr)
                                DetailRow(stringResource(R.string.detail_duration), formatTime(info.durationMs))
                                DetailRow(stringResource(R.string.detail_play_count), "${info.playCount} ${stringResource(R.string.detail_play_count_unit)}")
                                DetailRow(stringResource(R.string.detail_last_played), info.lastPlayedStr)
                                DetailRow(stringResource(R.string.detail_last_modified), info.lastModifiedStr)
                                DetailRow(stringResource(R.string.detail_path), info.path)
                            }
                        }
                    } else {
                        Text(
                            detailedInfo,
                            style = MaterialTheme.typography.bodyMedium,
                            lineHeight = 22.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Spacer(Modifier.height(10.dp))
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                    Spacer(Modifier.height(8.dp))

                    // --- Spectrogram Section ---
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Analytics,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            stringResource(R.string.acoustic_audit_title),
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Spacer(Modifier.height(10.dp))

                    if (isDetectingSpectrogram) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            if (isFullTrackDetecting) {
                                val animatedProgress by animateFloatAsState(
                                    targetValue = detectionProgress,
                                    animationSpec = tween(durationMillis = 100, easing = LinearEasing),
                                    label = "DetectionProgress"
                                )
                                LinearProgressIndicator(
                                    progress = { animatedProgress },
                                    modifier = Modifier.fillMaxWidth(0.85f).height(6.dp).clip(RoundedCornerShape(3.dp)),
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Spacer(Modifier.height(10.dp))
                                Text(
                                    stringResource(R.string.decoding_pcm_fft_progress, (animatedProgress * 100).toInt().coerceIn(0, 100)),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else {
                                CircularProgressIndicator(modifier = Modifier.size(32.dp), strokeWidth = 3.dp, color = MaterialTheme.colorScheme.primary)
                                Spacer(Modifier.height(10.dp))
                                Text(stringResource(R.string.decoding_pcm_fft), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    } else if (spectrogramResult == null) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Button(
                                onClick = {
                                    isDetectingSpectrogram = true
                                    isFullTrackDetecting = false
                                    scope.launch {
                                        try {
                                            val res = SpectrogramGenerator.generate(audioPath, context, fullTrack = false)
                                            spectrogramResult = res
                                            if (res == null) {
                                                Toast.makeText(context, context.getString(R.string.parse_detail_failed, "Spek"), Toast.LENGTH_SHORT).show()
                                            }
                                        } catch (e: Exception) {
                                            android.util.Log.e("FullScreenPlayer", "Spek failed: ${e.message}")
                                        } finally {
                                            isDetectingSpectrogram = false
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Icon(Icons.Default.Search, null)
                                Spacer(Modifier.width(8.dp))
                                Text(stringResource(R.string.action_run_acoustic_audit))
                            }

                            Spacer(Modifier.height(4.dp))

                            TextButton(
                                onClick = {
                                    isDetectingSpectrogram = true
                                    isFullTrackDetecting = true
                                    detectionProgress = 0f
                                    scope.launch {
                                        try {
                                            val res = SpectrogramGenerator.generate(
                                                audioPath = audioPath,
                                                context = context,
                                                fullTrack = true,
                                                onProgress = { p ->
                                                    scope.launch(Dispatchers.Main) {
                                                        detectionProgress = p
                                                    }
                                                }
                                            )
                                            spectrogramResult = res
                                            if (res == null) {
                                                Toast.makeText(context, context.getString(R.string.parse_detail_failed, "Spek"), Toast.LENGTH_SHORT).show()
                                            }
                                        } catch (e: Exception) {
                                            android.util.Log.e("FullScreenPlayer", "Full Spek failed: ${e.message}")
                                        } finally {
                                            isDetectingSpectrogram = false
                                            isFullTrackDetecting = false
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Default.GraphicEq, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    stringResource(R.string.action_full_track_spectrogram),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    } else {
                        val res = spectrogramResult!!
                        Column {
                            val badgeColor = when (res.level) {
                                0 -> Color(0xFF2E7D32)
                                1 -> Color(0xFFEF6C00)
                                else -> Color(0xFFC62828)
                            }

                            val badgeBgColor = badgeColor.copy(alpha = 0.15f)

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(badgeBgColor)
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = when (res.level) {
                                        0 -> Icons.Rounded.CheckCircle
                                        1 -> Icons.Rounded.WarningAmber
                                        else -> Icons.Rounded.ErrorOutline
                                    },
                                    contentDescription = null,
                                    tint = badgeColor,
                                    modifier = Modifier.size(22.dp)
                                )
                                Spacer(Modifier.width(10.dp))
                                Column {
                                    Text(res.verdict, fontWeight = FontWeight.Bold, color = badgeColor, style = MaterialTheme.typography.bodyMedium)
                                    Text(res.verdictDetails, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
                                }
                            }

                            Spacer(Modifier.height(12.dp))

                            val axisNyquistKhz = res.sampleRate / 2000.0f
                            val modeTag = if (res.isFullTrack) stringResource(R.string.spectrogram_full_mode_badge) else stringResource(R.string.spectrogram_quick_mode_badge)

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f)
                                ) {
                                    Text(
                                        text = modeTag,
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                    )
                                }
                                Text(
                                    text = stringResource(
                                        R.string.spectrogram_cutoff_label,
                                        String.format(Locale.US, "%.1f", res.cutoffHz / 1000.0f),
                                        String.format(Locale.US, "%.1f", axisNyquistKhz)
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Spacer(Modifier.height(8.dp))

                            val durationSec = if (res.durationUs > 0) (res.durationUs / 1_000_000L).toInt() else 240
                            val dialogScrollWidth = if (res.isFullTrack) maxOf(500.dp, (durationSec * 3.5f).dp) else Dp.Unspecified

                            if (res.isFullTrack) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                                        .background(Color(0xFF0A0A1E))
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .horizontalScroll(rememberScrollState())
                                    ) {
                                        Column(
                                            modifier = Modifier
                                                .width(dialogScrollWidth)
                                                .clickable { showSpectrogramViewer = true }
                                        ) {
                                            Box(modifier = Modifier.fillMaxWidth().height(180.dp)) {
                                                Image(
                                                    bitmap = res.bitmap.asImageBitmap(),
                                                    contentDescription = "Spek Spectrogram",
                                                    modifier = Modifier.fillMaxSize(),
                                                    contentScale = ContentScale.FillBounds
                                                )

                                                Column(
                                                    modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 4.dp),
                                                    verticalArrangement = Arrangement.SpaceBetween
                                                ) {
                                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                                        Text("${String.format(Locale.US, "%.0f", axisNyquistKhz)} kHz", color = Color.White.copy(alpha = 0.5f), style = MaterialTheme.typography.labelSmall)
                                                        Box(modifier = Modifier.weight(1f).height(1.dp).padding(horizontal = 4.dp).background(Color.White.copy(alpha = 0.15f)))
                                                    }
                                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                                        Text("${String.format(Locale.US, "%.0f", axisNyquistKhz * 2 / 3)} kHz", color = Color.White.copy(alpha = 0.5f), style = MaterialTheme.typography.labelSmall)
                                                        Box(modifier = Modifier.weight(1f).height(1.dp).padding(horizontal = 4.dp).background(Color.White.copy(alpha = 0.15f)))
                                                    }
                                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                                        Text("${String.format(Locale.US, "%.0f", axisNyquistKhz / 3)} kHz", color = Color.White.copy(alpha = 0.5f), style = MaterialTheme.typography.labelSmall)
                                                        Box(modifier = Modifier.weight(1f).height(1.dp).padding(horizontal = 4.dp).background(Color.White.copy(alpha = 0.15f)))
                                                    }
                                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                                        Text("0 kHz", color = Color.White.copy(alpha = 0.5f), style = MaterialTheme.typography.labelSmall)
                                                        Box(modifier = Modifier.weight(1f).height(1.dp).padding(horizontal = 4.dp).background(Color.White.copy(alpha = 0.15f)))
                                                    }
                                                }
                                            }

                                            TimeAxisBar(
                                                durationSec = durationSec,
                                                isFullTrack = true,
                                                modifier = Modifier.fillMaxWidth().height(24.dp).background(Color(0xFF070712))
                                            )
                                        }
                                    }
                                }
                            } else {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                                        .background(Color(0xFF0A0A1E))
                                        .clickable { showSpectrogramViewer = true }
                                ) {
                                    Column(modifier = Modifier.fillMaxWidth()) {
                                        Box(modifier = Modifier.fillMaxWidth().height(180.dp)) {
                                            Image(
                                                bitmap = res.bitmap.asImageBitmap(),
                                                contentDescription = "Spek Spectrogram",
                                                modifier = Modifier.fillMaxSize(),
                                                contentScale = ContentScale.FillBounds
                                            )

                                            Column(
                                                modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 4.dp),
                                                verticalArrangement = Arrangement.SpaceBetween
                                            ) {
                                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                                    Text("${String.format(Locale.US, "%.0f", axisNyquistKhz)} kHz", color = Color.White.copy(alpha = 0.5f), style = MaterialTheme.typography.labelSmall)
                                                    Box(modifier = Modifier.weight(1f).height(1.dp).padding(horizontal = 4.dp).background(Color.White.copy(alpha = 0.15f)))
                                                }
                                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                                    Text("${String.format(Locale.US, "%.0f", axisNyquistKhz * 2 / 3)} kHz", color = Color.White.copy(alpha = 0.5f), style = MaterialTheme.typography.labelSmall)
                                                    Box(modifier = Modifier.weight(1f).height(1.dp).padding(horizontal = 4.dp).background(Color.White.copy(alpha = 0.15f)))
                                                }
                                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                                    Text("${String.format(Locale.US, "%.0f", axisNyquistKhz / 3)} kHz", color = Color.White.copy(alpha = 0.5f), style = MaterialTheme.typography.labelSmall)
                                                    Box(modifier = Modifier.weight(1f).height(1.dp).padding(horizontal = 4.dp).background(Color.White.copy(alpha = 0.15f)))
                                                }
                                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                                    Text("0 kHz", color = Color.White.copy(alpha = 0.5f), style = MaterialTheme.typography.labelSmall)
                                                    Box(modifier = Modifier.weight(1f).height(1.dp).padding(horizontal = 4.dp).background(Color.White.copy(alpha = 0.15f)))
                                                }
                                            }
                                        }

                                        TimeAxisBar(
                                            durationSec = 20,
                                            isFullTrack = false,
                                            modifier = Modifier.fillMaxWidth().height(24.dp).background(Color(0xFF070712))
                                        )
                                    }
                                }
                            }

                            Spacer(Modifier.height(6.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = if (res.isFullTrack) stringResource(R.string.spectrogram_dialog_scroll_hint) else stringResource(R.string.spectrogram_dialog_tap_hint),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f)
                                )
                            }

                            if (!res.isFullTrack) {
                                Spacer(Modifier.height(10.dp))
                                Surface(
                                    onClick = {
                                        isDetectingSpectrogram = true
                                        isFullTrackDetecting = true
                                        detectionProgress = 0f
                                        scope.launch {
                                            try {
                                                val fullRes = SpectrogramGenerator.generate(
                                                    audioPath = audioPath,
                                                    context = context,
                                                    fullTrack = true,
                                                    onProgress = { p ->
                                                    scope.launch(Dispatchers.Main) {
                                                        detectionProgress = p
                                                    }
                                                }
                                                )
                                                if (fullRes != null) {
                                                    spectrogramResult = fullRes
                                                } else {
                                                    Toast.makeText(context, context.getString(R.string.parse_detail_failed, "Spek"), Toast.LENGTH_SHORT).show()
                                                }
                                            } catch (e: Exception) {
                                                android.util.Log.e("FullScreenPlayer", "Full Spek failed: ${e.message}")
                                            } finally {
                                                isDetectingSpectrogram = false
                                                isFullTrackDetecting = false
                                            }
                                        }
                                    },
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.GraphicEq,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(20.dp)
                                        )
                                        Spacer(Modifier.width(10.dp))
                                        Text(
                                            text = stringResource(R.string.action_full_track_spectrogram),
                                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Icon(
                                            imageVector = Icons.Default.ChevronRight,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f),
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }

                            Spacer(Modifier.height(8.dp))
                            Text(stringResource(R.string.spectrogram_disclaimer), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f))
                        }
                    }
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (audioPath.isNotBlank()) {
                        OutlinedButton(onClick = { showTagEditor = true }) {
                            Text(stringResource(R.string.action_edit_tags), maxLines = 1, softWrap = false)
                        }
                    }
                    FilledTonalButton(onClick = { showInfoDialog = false }) {
                        Text(stringResource(R.string.action_close), maxLines = 1, softWrap = false)
                    }
                }
            }
        )
        if (showTagEditor) {
            val info = songDetailsInfo
            TagEditorDialog(
                audioPath = audioPath,
                initialTitle = info?.title ?: title,
                initialArtist = info?.artist ?: artist,
                initialAlbum = info?.album.orEmpty(),
                initialGenre = info?.genre?.takeIf { it != context.getString(R.string.unknown_genre) }.orEmpty(),
                initialYear = info?.year?.takeIf { it != context.getString(R.string.unknown_year) }.orEmpty(),
                context = context,
                onDismiss = { showTagEditor = false },
                onSaved = { newT, newA, newAl, newG, newY ->
                    songDetailsInfo = info?.copy(
                        title = newT,
                        artist = newA,
                        album = newAl,
                        genre = newG.ifBlank { context.getString(R.string.unknown_genre) },
                        year = newY.ifBlank { context.getString(R.string.unknown_year) }
                    )
                }
            )
        }
        if (showSpectrogramViewer && spectrogramResult != null) {
            FullscreenSpectrogramViewer(
                result = spectrogramResult!!,
                title = title,
                onDismiss = { showSpectrogramViewer = false }
            )
        }
        AnimatedVisibility(
            visible = showAodOverlay,
            enter = fadeIn(tween(320)),
            exit = fadeOut(tween(240))
        ) {
            androidx.activity.compose.BackHandler(enabled = showAodOverlay) {
                showAodOverlay = false
            }
            AuralisAodOverlay(
                title = title,
                artist = artist,
                isPlaying = isPlaying,
                currentPosMs = positionState.longValue,
                onPlayPause = { mediaController?.let { if (it.isPlaying) it.pause() else it.play() } },
                onPrevious = { mediaController?.seekToPreviousMediaItem() },
                onNext = { mediaController?.seekToNextMediaItem() },
                onExit = { showAodOverlay = false }
            )
        }
        if (showEqDialog) EqDialog(onDismiss = { showEqDialog = false })

        InlineOverlayCard(visible = showOutputDeviceSheet, onDismiss = { showOutputDeviceSheet = false }) {
            OutputDeviceSheetContent(
                onDismiss = { showOutputDeviceSheet = false },
                onOpenEq = { showEqDialog = true }
            )
        }

        // ── 统一与倍速面板完全一致的底部磨砂玻璃浮层：睡眠定时器 / 附近分享 / 一起听 ──
        InlineOverlayCard(visible = showSleepTimerSheet, onDismiss = { showSleepTimerSheet = false }) {
            SleepTimerContent(
                sleepTimerSeconds = sleepTimerSeconds,
                onSetSleepTimer = { onSetSleepTimer?.invoke(it) },
                onClose = { showSleepTimerSheet = false },
                showHeader = true
            )
        }

        var shareTargetSong by remember(audioPath) { mutableStateOf<Song?>(null) }
        LaunchedEffect(showShareToNearbySheet, audioPath) {
            if (showShareToNearbySheet && shareTargetSong?.data != audioPath) {
                shareTargetSong = withContext(Dispatchers.IO) {
                    AppDatabase.getDatabase(context).songDao().getSongByPath(audioPath)
                }
            }
        }
        InlineOverlayCard(
            visible = showShareToNearbySheet && shareTargetSong != null,
            onDismiss = { showShareToNearbySheet = false }
        ) {
            shareTargetSong?.let { song ->
                NearbyShareQuickContent(
                    song = song,
                    onDismiss = { showShareToNearbySheet = false }
                )
            }
        }

        InlineOverlayCard(
            visible = showListenTogetherPicker,
            onDismiss = { showListenTogetherPicker = false }
        ) {
            val liveDevices by NsdHelper.discovered.collectAsState()
            val boundDevices = remember { BoundDeviceStore.getAll(context) }
            val candidates = remember(liveDevices, boundDevices) {
                liveDevices.filter { live -> live.reachable && boundDevices.any { it.deviceId == live.deviceId } }
            }
            AuralisSheetHeader(
                title = stringResource(R.string.pick_listen_together_device_title),
                onClose = { showListenTogetherPicker = false }
            )
            Spacer(Modifier.height(10.dp))
            if (candidates.isEmpty()) {
                Text(
                    stringResource(R.string.no_bound_online_devices),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 12.dp)
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    candidates.forEach { device ->
                        Surface(
                            onClick = {
                                RoomManager.join(device)
                                showListenTogetherPicker = false
                            },
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Outlined.Headset, null, tint = MaterialTheme.colorScheme.primary)
                                Spacer(Modifier.width(12.dp))
                                Text(device.deviceName, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                }
            }
        }

        // ── 删除歌词确认弹窗 ──────────────────────────────────────────────────────
        if (showDeleteLyricsConfirm) {
            var dontAskAgain by remember { mutableStateOf(false) }
            AlertDialog(
                onDismissRequest = { showDeleteLyricsConfirm = false },
                shape = RoundedCornerShape(24.dp),
                containerColor = rememberGlassSurfaceStyle(strong = true).fill,
                tonalElevation = 0.dp,
                title = { Text(stringResource(R.string.confirm_delete_lyrics_cache_title)) },
                text = {
                    Column {
                        Text(stringResource(R.string.confirm_delete_lyrics_cache_body))
                        Spacer(Modifier.height(10.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.clickable { dontAskAgain = !dontAskAgain }
                        ) {
                            Checkbox(checked = dontAskAgain, onCheckedChange = { dontAskAgain = it })
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.dont_show_again), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                },
                confirmButton = {
            ApplyDialogBlur() // 统一的"背后模糊"（Android 12+），和均衡器对话框一致

                    Button(onClick = {
                        if (dontAskAgain) {
                            prefs.edit().putBoolean(prefKeySkipDelete, true).apply()
                            skipDeleteConfirm = true
                        }
                        showDeleteLyricsConfirm = false
                        doDeleteLyrics()
                    }) {
                        Icon(Icons.Default.Check, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.action_confirm_delete))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showDeleteLyricsConfirm = false }) {
                        Text(stringResource(R.string.action_cancel), maxLines = 1, softWrap = false)
                    }
                }
            )
        }

        // ── 多源歌词精准选择弹窗 ──────────────────────────────────────────────────────
        if (showLyricsSelectorDialog) {
            val expandedPlatforms = remember { mutableStateMapOf<String, Boolean>() }
            var applyingCandidateId by remember { mutableStateOf<String?>(null) }

            // Initialize search query if empty
            LaunchedEffect(showLyricsSelectorDialog) {
                if (showLyricsSelectorDialog) {
                    val dbSong = AppDatabase.getDatabase(context).songDao().getSongByPath(audioPath)
                    val safeTitle = dbSong?.title ?: title
                    val safeArtist = dbSong?.artist ?: artist
                    lyricsMatchQuery = LyricsQuery(safeTitle, safeArtist, ((dbSong?.duration ?: 0L) / 1000L).toInt())
                    lyricsSearchKeyword = if (safeArtist.isNotEmpty() && safeArtist != context.getString(R.string.unknown_artist)) "$safeArtist $safeTitle" else safeTitle

                    isSearchingLyrics = true
                    scope.launch(Dispatchers.IO) {
                        val keyword = lyricsSearchKeyword
                        val jobs = listOf(
                            async { runCatching { NeteaseLyricsFetcher.searchCandidates(context, keyword, 0) }.getOrDefault(emptyList()) },
                            async { runCatching { QQMusicLyricsFetcher.searchCandidates(keyword, 0) }.getOrDefault(emptyList()) },
                            async { runCatching { KuGouLyricsFetcher.searchCandidates(keyword, 0) }.getOrDefault(emptyList()) },
                            async { runCatching { LrcLibLyricsFetcher.searchCandidates(keyword, 0) }.getOrDefault(emptyList()) }
                        )
                        val results = jobs.awaitAll()
                        val matchQ = lyricsMatchQuery
                        val unknownArtist = context.getString(R.string.unknown_artist)
                        fun scored(l: List<LyricCandidate>) = if (matchQ != null) LyricsMatcher.scoreAll(matchQ, l, unknownArtist) else l
                        val grouped = mapOf(
                            "网易云" to scored(results[0]),
                            "QQ音乐" to scored(results[1]),
                            "酷狗" to scored(results[2]),
                            "LrcLib" to scored(results[3])
                        )
                        withContext(Dispatchers.Main) {
                            lyricsCandidatesGrouped = grouped
                            isSearchingLyrics = false
                        }
                    }
                }
            }

            AlertDialog(
                onDismissRequest = { showLyricsSelectorDialog = false },
                shape = RoundedCornerShape(24.dp),
                containerColor = rememberGlassSurfaceStyle(strong = true).fill,
                tonalElevation = 0.dp,
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Refresh, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.lyrics_multi_source_title), fontWeight = FontWeight.Bold)
                    }
                },
                text = {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        // Search bar
                        OutlinedTextField(
                            value = lyricsSearchKeyword,
                            onValueChange = { lyricsSearchKeyword = it },
                            label = { Text(stringResource(R.string.search_keyword_label)) },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            trailingIcon = {
                                IconButton(
                                    onClick = {
                                        isSearchingLyrics = true
                                        scope.launch(Dispatchers.IO) {
                                            val keyword = lyricsSearchKeyword
                                            val jobs = listOf(
                                                async { runCatching { NeteaseLyricsFetcher.searchCandidates(context, keyword, 0) }.getOrDefault(emptyList()) },
                                                async { runCatching { QQMusicLyricsFetcher.searchCandidates(keyword, 0) }.getOrDefault(emptyList()) },
                                                async { runCatching { KuGouLyricsFetcher.searchCandidates(keyword, 0) }.getOrDefault(emptyList()) },
                                                async { runCatching { LrcLibLyricsFetcher.searchCandidates(keyword, 0) }.getOrDefault(emptyList()) }
                                            )
                                            val results = jobs.awaitAll()
                        val matchQ = lyricsMatchQuery
                        val unknownArtist = context.getString(R.string.unknown_artist)
                        fun scored(l: List<LyricCandidate>) = if (matchQ != null) LyricsMatcher.scoreAll(matchQ, l, unknownArtist) else l
                                            val grouped = mapOf(
                                                "网易云" to scored(results[0]),
                                                "QQ音乐" to scored(results[1]),
                                                "酷狗" to scored(results[2]),
                                                "LrcLib" to scored(results[3])
                                            )
                                            withContext(Dispatchers.Main) {
                                                lyricsCandidatesGrouped = grouped
                                                isSearchingLyrics = false
                                            }
                                        }
                                    }
                                ) {
                                    Icon(Icons.Default.Search, contentDescription = stringResource(R.string.action_search))
                                }
                            },
                            shape = RoundedCornerShape(12.dp)
                        )

                        Spacer(Modifier.height(16.dp))

                        if (isSearchingLyrics) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(200.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center
                            ) {
                                CircularProgressIndicator()
                                Spacer(Modifier.height(12.dp))
                                Text(stringResource(R.string.fetching_multi_platform_lyrics), style = MaterialTheme.typography.bodyMedium)
                            }
                        } else {
                            val allPlatforms = listOf("网易云", "QQ音乐", "酷狗", "LrcLib")
                            val hasResults = lyricsCandidatesGrouped.values.any { it.isNotEmpty() }

                            if (!hasResults) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(200.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center
                                ) {
                                    Text(stringResource(R.string.no_matching_lyrics_found), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            } else {
                                Box(
                                    modifier = Modifier
                                        .weight(1f, fill = false)
                                        .heightIn(max = 300.dp)
                                ) {
                                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                                        // Recommendation section (Top 3 highest score overall)
                                        val recommended = lyricsCandidatesGrouped.values
                                            .flatten()
                                            .filter { it.score >= LyricsMatcher.ACCEPT_THRESHOLD }
                                            .sortedByDescending { it.score }
                                            .take(3)

                                        if (recommended.isNotEmpty()) {
                                            Text(stringResource(R.string.smart_recommendation), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                                            Spacer(Modifier.height(8.dp))
                                            recommended.forEach { candidate ->
                                                LyricCandidateRow(
                                                    candidate = candidate,
                                                    isApplying = applyingCandidateId == "${candidate.platform}_${candidate.id}",
                                                    onSelect = {
                                                        applyingCandidateId = "${candidate.platform}_${candidate.id}"
                                                        scope.launch(Dispatchers.IO) {
                                                            val raw = when (candidate.platform) {
                                                                "网易云" -> NeteaseLyricsFetcher.fetchLyric(context, candidate.id)
                                                                "QQ音乐" -> QQMusicLyricsFetcher.fetchLyric(candidate.id)
                                                                "酷狗" -> KuGouLyricsFetcher.fetchLyric(candidate.id)
                                                                "LrcLib" -> if (candidate.previewLrc.isNotEmpty()) candidate.previewLrc else LrcLibLyricsFetcher.fetchLyric(candidate.id)
                                                                else -> null
                                                            }
                                                            if (raw != null) {
                                                                val parsed = LrcParser.parseRaw(raw)
                                                                val src = when (candidate.platform) {
                                                                    "网易云" -> LyricsSource.NETEASE
                                                                    "QQ音乐" -> LyricsSource.QQ
                                                                    "酷狗" -> LyricsSource.KUGOU
                                                                    "LrcLib" -> LyricsSource.LRCLIB
                                                                    else -> LyricsSource.NONE
                                                                }
                                                                val res = LyricsResult(parsed, src, raw)
                                                                OnlineLyricsRepository.updateCacheMemoryAndDisk(audioPath, res, context)
                                                                withContext(Dispatchers.Main) {
                                                                    lrcLines = parsed
                                                                    lyricsSource = src
                                                                    lyricsWordInfo = ""
                                                                    showLyricsSelectorDialog = false
                                                                    applyingCandidateId = null
                                                                    android.widget.Toast.makeText(context, context.getString(R.string.lyrics_applied_from, candidate.platform), android.widget.Toast.LENGTH_SHORT).show()
                                                                }
                                                            } else {
                                                                withContext(Dispatchers.Main) {
                                                                    applyingCandidateId = null
                                                                    android.widget.Toast.makeText(context, context.getString(R.string.lyrics_fetch_failed), android.widget.Toast.LENGTH_SHORT).show()
                                                                }
                                                            }
                                                        }
                                                    }
                                                )
                                                Spacer(Modifier.height(8.dp))
                                            }
                                            Spacer(Modifier.height(16.dp))
                                            Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)))
                                            Spacer(Modifier.height(16.dp))
                                        }

                                        // Platform categorized sections
                                        allPlatforms.forEach { platform ->
                                            val candidates = lyricsCandidatesGrouped[platform] ?: emptyList()
                                            if (candidates.isNotEmpty()) {
                                                val isExpanded = expandedPlatforms[platform] ?: false
                                                val visibleCandidates = if (isExpanded) candidates.take(10) else candidates.take(3)

                                                Row(
                                                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                                    horizontalArrangement = Arrangement.SpaceBetween,
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Text(
                                                        text = "$platform (${candidates.size})",
                                                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                                        color = MaterialTheme.colorScheme.secondary
                                                    )
                                                    if (candidates.size > 3) {
                                                        TextButton(onClick = { expandedPlatforms[platform] = !isExpanded }) {
                                                            Text(if (isExpanded) stringResource(R.string.action_collapse) else stringResource(R.string.action_expand_more))
                                                        }
                                                    }
                                                }

                                                visibleCandidates.forEach { candidate ->
                                                    LyricCandidateRow(
                                                        candidate = candidate,
                                                        isApplying = applyingCandidateId == "${candidate.platform}_${candidate.id}",
                                                        onSelect = {
                                                            applyingCandidateId = "${candidate.platform}_${candidate.id}"
                                                            scope.launch(Dispatchers.IO) {
                                                                val raw = when (candidate.platform) {
                                                                    "网易云" -> NeteaseLyricsFetcher.fetchLyric(context, candidate.id)
                                                                    "QQ音乐" -> QQMusicLyricsFetcher.fetchLyric(candidate.id)
                                                                    "酷狗" -> KuGouLyricsFetcher.fetchLyric(candidate.id)
                                                                    "LrcLib" -> if (candidate.previewLrc.isNotEmpty()) candidate.previewLrc else LrcLibLyricsFetcher.fetchLyric(candidate.id)
                                                                    else -> null
                                                                }
                                                                if (raw != null) {
                                                                    val parsed = LrcParser.parseRaw(raw)
                                                                    val src = when (candidate.platform) {
                                                                        "网易云" -> LyricsSource.NETEASE
                                                                        "QQ音乐" -> LyricsSource.QQ
                                                                        "酷狗" -> LyricsSource.KUGOU
                                                                        "LrcLib" -> LyricsSource.LRCLIB
                                                                        else -> LyricsSource.NONE
                                                                    }
                                                                    val res = LyricsResult(parsed, src, raw)
                                                                    OnlineLyricsRepository.updateCacheMemoryAndDisk(audioPath, res, context)
                                                                    withContext(Dispatchers.Main) {
                                                                        lrcLines = parsed
                                                                        lyricsSource = src
                                                                        lyricsWordInfo = ""
                                                                        showLyricsSelectorDialog = false
                                                                        applyingCandidateId = null
                                                                        android.widget.Toast.makeText(context, context.getString(R.string.lyrics_applied_from, candidate.platform), android.widget.Toast.LENGTH_SHORT).show()
                                                                    }
                                                                } else {
                                                                    withContext(Dispatchers.Main) {
                                                                        applyingCandidateId = null
                                                                        android.widget.Toast.makeText(context, context.getString(R.string.lyrics_fetch_failed), android.widget.Toast.LENGTH_SHORT).show()
                                                                    }
                                                                }
                                                            }
                                                        }
                                                    )
                                                    Spacer(Modifier.height(8.dp))
                                                }
                                                Spacer(Modifier.height(8.dp))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                },
                confirmButton = {
            ApplyDialogBlur() // 统一的"背后模糊"（Android 12+），和均衡器对话框一致

                    TextButton(onClick = { showLyricsSelectorDialog = false }) {
                        Text(stringResource(R.string.action_close), maxLines = 1, softWrap = false)
                    }
                }
            )
        }

        // ── 多源封面选择弹窗 ──────────────────────────────────────────────────────
        if (showCoverSelectorDialog) {
            LaunchedEffect(showCoverSelectorDialog) {
                if (showCoverSelectorDialog && coverSearchKeyword.isEmpty()) {
                    val dbSong = AppDatabase.getDatabase(context).songDao().getSongByPath(audioPath)
                    val safeTitle = dbSong?.title ?: title
                    val safeArtist = dbSong?.artist ?: artist
                    coverSearchKeyword = if (safeArtist.isNotEmpty() && safeArtist != context.getString(R.string.unknown_artist)) "$safeArtist $safeTitle" else safeTitle
                    isSearchingCovers = true
                    scope.launch(Dispatchers.IO) {
                        coverCandidates = CoverFetcher.searchCoverCandidates(context, safeTitle, safeArtist)
                        withContext(Dispatchers.Main) { isSearchingCovers = false }
                    }
                }
            }

            AlertDialog(
                onDismissRequest = { showCoverSelectorDialog = false },
                shape = RoundedCornerShape(24.dp),
                containerColor = rememberGlassSurfaceStyle(strong = true).fill,
                tonalElevation = 0.dp,
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Image, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.action_select_cover), fontWeight = FontWeight.Bold)
                    }
                },
                text = {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FilledTonalButton(
                                onClick = {
                                    customCoverPicker.launch("image/*")
                                    showCoverSelectorDialog = false
                                },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(14.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                            ) {
                                Icon(Icons.Filled.Image, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.action_change_cover), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            OutlinedButton(
                                onClick = {
                                    val targetPath = audioPath
                                    showCoverSelectorDialog = false
                                    scope.launch(Dispatchers.IO) {
                                        CoverArtCache.invalidate(context, targetPath)
                                        val fetched = CoverArtCache.loadCover(
                                            context = context,
                                            path = targetPath,
                                            title = title,
                                            artist = artist,
                                            forceNetwork = true,
                                            updateGlobalTheme = true
                                        )
                                        withContext(Dispatchers.Main) {
                                            if (fetched != null) {
                                                coverForceNetwork = true
                                                coverRefreshNonce++
                                                Toast.makeText(context, context.getString(R.string.custom_cover_updated), Toast.LENGTH_SHORT).show()
                                            }
                                        }
                                    }
                                },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(14.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                            ) {
                                Icon(Icons.Filled.Refresh, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.action_refetch_cover), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        OutlinedTextField(
                            value = coverSearchKeyword,
                            onValueChange = { coverSearchKeyword = it },
                            label = { Text(stringResource(R.string.search_keyword_label)) },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            trailingIcon = {
                                IconButton(onClick = {
                                    isSearchingCovers = true
                                    scope.launch(Dispatchers.IO) {
                                        val parts = coverSearchKeyword.split(" ", limit = 2)
                                        val t = parts.last()
                                        val a = if (parts.size > 1) parts.first() else ""
                                        coverCandidates = CoverFetcher.searchCoverCandidates(context, t, a)
                                        withContext(Dispatchers.Main) { isSearchingCovers = false }
                                    }
                                }) { Icon(Icons.Default.Search, contentDescription = stringResource(R.string.action_search)) }
                            },
                            shape = RoundedCornerShape(12.dp)
                        )
                        Spacer(Modifier.height(16.dp))
                        if (isSearchingCovers) {
                            Column(modifier = Modifier.fillMaxWidth().height(200.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                CircularProgressIndicator()
                                Spacer(Modifier.height(12.dp))
                                Text(stringResource(R.string.fetching_multi_platform_covers), style = MaterialTheme.typography.bodyMedium)
                            }
                        } else {
                            if (coverCandidates.isEmpty()) {
                                Column(modifier = Modifier.fillMaxWidth().height(200.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                    Text(stringResource(R.string.no_covers_found), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            } else {
                                Box(modifier = Modifier.weight(1f, fill = false).heightIn(max = 400.dp)) {
                                    androidx.compose.foundation.lazy.LazyColumn {
                                        items(coverCandidates.size) { i ->
                                            val candidate = coverCandidates[i]
                                            var candidateBitmap by remember(candidate.imageUrl) { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
                                            LaunchedEffect(candidate.imageUrl) {
                                                withContext(Dispatchers.IO) {
                                                    val bmp = CoverFetcher.downloadBitmap(candidate.imageUrl)
                                                    if (bmp != null) {
                                                        candidateBitmap = bmp.asImageBitmap()
                                                    }
                                                }
                                            }
                                            Row(
                                                modifier = Modifier.clickable {
                                                    scope.launch(Dispatchers.IO) {
                                                        val bitmap = CoverFetcher.downloadBitmap(candidate.imageUrl)
                                                        if (bitmap != null) {
                                                            CoverArtCache.saveBitmap(context, audioPath, bitmap)
                                                            CoverArtCache.saveThumb(context, audioPath, bitmap)
                                                            AudioCache.putCoverInMemory(audioPath, bitmap.asImageBitmap())
                                                            withContext(Dispatchers.Main) {
                                                                coverForceNetwork = true
                                                                coverRefreshNonce++
                                                                PlayerStateHolder.updateFromBitmap(bitmap, audioPath, force = true)

                                                                // 完美解决：利用 Media3 官方原生就地无感热替换接口
                                                                // 清理掉会导致重缓冲和引发断音卡顿的 seekTo 与 play 方法！
                                                                // 这样既清空了所有不存在的 platformSession 编译红字，又实现了 100% 丝滑不卡顿的在线换图
                                                                mediaController?.let { controller ->
                                                                    val currentIndex = controller.currentMediaItemIndex
                                                                    val currentItem = controller.currentMediaItem
                                                                    if (currentItem != null) {
                                                                        val updatedMetadata = currentItem.mediaMetadata.buildUpon()
                                                                            .setArtworkUri(android.net.Uri.parse("auralis://cover?path=${android.net.Uri.encode(audioPath)}&nonce=${System.currentTimeMillis()}"))
                                                                            .build()
                                                                        val refreshedItem = currentItem.buildUpon()
                                                                            .setMediaMetadata(updatedMetadata)
                                                                            .build()

                                                                        // 核心：只做原位置 MediaItem 属性热更替换，底层解码流不断开，声音实现绝对无缝连续！
                                                                        controller.replaceMediaItem(currentIndex, refreshedItem)
                                                                    }
                                                                }

                                                                android.widget.Toast.makeText(context, context.getString(R.string.cover_applied_smoothly), android.widget.Toast.LENGTH_SHORT).show()
                                                                showCoverSelectorDialog = false
                                                            }
                                                        }
                                                    }
                                                }.padding(vertical = 8.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Box(
                                                    modifier = Modifier.size(60.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    if (candidateBitmap != null) {
                                                        Image(
                                                            bitmap = candidateBitmap!!,
                                                            contentDescription = null,
                                                            modifier = Modifier.fillMaxSize(),
                                                            contentScale = androidx.compose.ui.layout.ContentScale.Crop
                                                        )
                                                    } else {
                                                        CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                                                    }
                                                }
                                                Spacer(Modifier.width(12.dp))
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(candidate.platform, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                                    Text(candidate.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                                                    Text("${candidate.artist} - ${candidate.album}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                },
                confirmButton = {
            ApplyDialogBlur() // 统一的"背后模糊"（Android 12+），和均衡器对话框一致
},
                dismissButton = {
                    TextButton(onClick = { showCoverSelectorDialog = false }) {
                        Text(stringResource(R.string.action_close), maxLines = 1, softWrap = false)
                    }
                }
            )
        }


    }
}
