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
    coverSharedModifier: Modifier = Modifier,
    allSongs: List<Song> = emptyList(),
    onPlayLocalSong: ((Song) -> Unit)? = null,
    onPlayNextSong: ((Song) -> Unit)? = null,
    onWikiTagClick: ((String) -> Unit)? = null,
    onOpenNearbyDevices: (() -> Unit)? = null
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

        // Initialize synchronously from PlayerStateHolder / memory cache so lyrics-present songs NEVER start empty & bounce!
        var lrcLines by remember {
            val preloaded = if (PlayerStateHolder.lrcLoadedForPath.value == audioPath && PlayerStateHolder.lrcLines.value.isNotEmpty()) {
                PlayerStateHolder.lrcLines.value
            } else {
                OnlineLyricsRepository.peekMemory(audioPath)?.lines.orEmpty()
            }
            mutableStateOf(preloaded)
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
        var showRomanization by remember { mutableStateOf(prefs.getBoolean("show_lyric_romanization", true)) }
        var showWords by remember { mutableStateOf(prefs.getBoolean("word_lyrics_enabled", true)) }
        var pitchLockEnabled by remember { mutableStateOf(prefs.getBoolean("pitch_lock_enabled", true)) }
        var pitchSemitones by remember { mutableFloatStateOf(prefs.getFloat("pitch_semitones", 0f).coerceIn(-12f, 12f)) }
        var tuning432Hz by remember { mutableStateOf(prefs.getBoolean("tuning_432hz", false)) }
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
        var coverSearchKeyword by remember(audioPath) { mutableStateOf("") }
        var coverCandidates by remember(audioPath) { mutableStateOf<List<CoverCandidate>>(emptyList()) }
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
        val syncRestoreEpoch by DriveSyncManager.restoreEpoch.collectAsState()
        LaunchedEffect(syncRestoreEpoch) {
            if (syncRestoreEpoch > 0L) {
                showTranslation = prefs.getBoolean("bilingual_lyrics_enabled", true)
                showWords = prefs.getBoolean("word_lyrics_enabled", true)
                miniLyricMode = prefs.getString("mini_lyric_mode", "original") ?: "original"
                skipDeleteConfirm = prefs.getBoolean(prefKeySkipDelete, false)
            }
        }

        var coverRefreshNonce by remember { mutableIntStateOf(0) }
        var coverForceNetwork by remember { mutableStateOf(false) }
        var showAodOverlay by remember { mutableStateOf(false) }
        var showConnectHubSheet by remember { mutableStateOf(false) }
        var connectHubInitialTab by remember { mutableIntStateOf(0) }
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
        val lyricsBlurModePref = rememberPrefString(prefs, "lyrics_blur_mode", "focus")
        LaunchedEffect(anyLyricsDragging) {
            if (anyLyricsDragging) {
                isLyricsPausedForInteraction = true
            } else if (isLyricsPausedForInteraction) {
                delay(2800)
                isLyricsPausedForInteraction = false
            }
        }

        var showInfoDialog by remember { mutableStateOf(false) }
        var showReviewsSimilarSheet by remember { mutableStateOf(false) }
        var neteaseTrackMeta by remember(audioPath) {
            mutableStateOf(NeteaseMetadataRepository.peekCached(context, audioPath))
        }
        LaunchedEffect(audioPath, title, artist, duration) {
            if (audioPath.isNotBlank()) {
                val loaded = NeteaseMetadataRepository.loadPlaybackEssentials(
                    context = context,
                    audioPath = audioPath,
                    title = title,
                    artist = artist,
                    durationMs = duration
                )
                if (loaded != null) neteaseTrackMeta = loaded
            }
        }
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
        // 平板"有歌词 / 无歌词"布局：第 0 帧同步检查内存缓存、磁盘缓存、本地 .lrc 与 SongMetaStore，
        // 绝不在打开全屏瞬间先跳中间再跳回左边！
        fun hasLocalOrCachedLyricsSync(path: String): Boolean {
            if (path.isBlank()) return false
            if (PlayerStateHolder.lrcLoadedForPath.value == path && PlayerStateHolder.lrcLines.value.isNotEmpty()) {
                val lines = PlayerStateHolder.lrcLines.value
                if (!(hideInstrumental && LyricsMatcher.isInstrumentalPlaceholder(lines))) return true
            }
            val mem = OnlineLyricsRepository.peekMemory(path)
            if (mem != null && mem.lines.isNotEmpty()) {
                if (!(hideInstrumental && LyricsMatcher.isInstrumentalPlaceholder(mem.lines))) return true
            }
            val metaState = SongMetaStore.peek(context, path)?.lyricsState
            if (metaState == LYRICS_NONE || metaState == LYRICS_INSTRUMENTAL) return false
            val lrcFile = File(CueSheetParser.sourcePath(path).substringBeforeLast(".") + ".lrc")
            if (runCatching { lrcFile.exists() && lrcFile.length() > 8L }.getOrDefault(false)) return true
            if (OnlineLyricsRepository.hasDiskCache(path, context)) return true
            return false
        }
        var lyricsLoading by remember(audioPath) {
            val hasMem = (PlayerStateHolder.lrcLoadedForPath.value == audioPath && PlayerStateHolder.lrcLines.value.isNotEmpty()) ||
                (OnlineLyricsRepository.peekMemory(audioPath)?.lines?.isNotEmpty() == true)
            mutableStateOf(!hasMem)
        }
        // Only write to global PlayerStateHolder AFTER loading finishes (or when non-empty),
        // so opening FullScreen never overwrites cached global lyrics with emptyList()!
        LaunchedEffect(lrcLines, audioPath, lyricsLoading) {
            if (!lyricsLoading || lrcLines.isNotEmpty()) {
                PlayerStateHolder.updateLyrics(audioPath, lrcLines)
            }
            if (!lyricsLoading && audioPath.isNotBlank()) {
                val stateToPersist = when {
                    lrcLines.isNotEmpty() -> LYRICS_HAS
                    lyricsInstrumental -> LYRICS_INSTRUMENTAL
                    else -> LYRICS_NONE
                }
                SongMetaStore.updateByPath(context, audioPath) { meta ->
                    meta.lyricsState = stateToPersist
                    meta.lyricsCheckedAt = System.currentTimeMillis()
                }
            }
        }
        var tabletNoLyrics by remember {
            val metaState = SongMetaStore.peek(context, audioPath)?.lyricsState
            val hasSync = hasLocalOrCachedLyricsSync(audioPath)
            mutableStateOf(
                when {
                    metaState == LYRICS_NONE || metaState == LYRICS_INSTRUMENTAL -> true
                    hasSync -> false
                    metaState == LYRICS_HAS -> false
                    else -> false
                }
            )
        }
        LaunchedEffect(audioPath, lrcLines, lyricsLoading) {
            when {
                lrcLines.isNotEmpty() -> tabletNoLyrics = false
                !lyricsLoading -> tabletNoLyrics = true
                // While loading a brand-new track, immediately use sync disk/meta hint if available, else freeze previous position
                hasLocalOrCachedLyricsSync(audioPath) -> tabletNoLyrics = false
            }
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

        var lyricsFontSize by remember(syncRestoreEpoch) { mutableFloatStateOf(prefs.getFloat("lyrics_font_size", 20f)) }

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
                else {
                    val effectivePos = if (isDraggingSlider || scrubState.isDragging) {
                        (sliderProgress * duration.coerceAtLeast(1L)).toLong()
                    } else {
                        positionState.longValue
                    }
                    lrcLines.indexOfLast { it.timeMs <= effectivePos + lyricOffsetMs }.coerceAtLeast(0)
                }
            }
        }

// 当前激活的时间戳（用于让同时间戳的所有行都高亮）
        val currentActiveTimeMs = remember(currentLyricIndex, lrcLines) {
            lrcLines.getOrNull(currentLyricIndex)?.timeMs ?: -1L
        }
        // 统一实时歌词时间源：黑胶搓盘 / 进度条拖动中及松手缓冲期均平滑跟随，不卡回旧进度
        val effectiveLyricPositionMs: () -> Long = {
            val base = if (isDraggingSlider || scrubState.isDragging) {
                (sliderProgress * duration.coerceAtLeast(1L)).toLong()
            } else {
                val now = android.os.SystemClock.elapsedRealtime()
                if (now < seekHoldUntilMs) positionState.longValue
                else mediaController?.currentPosition ?: positionState.longValue
            }
            base + lyricOffsetMs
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
                            OnlineLyricsRepository.clearManualOverride(audioPath, context)
                            OnlineLyricsRepository.clearCache(audioPath, context)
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
            isDraggingSlider,
            isPlaying,
            isFullscreenLyrics,
            isLandscape,
            isCompactLandscape,
            lyricsViewportPx
        ) {
            if (isLyricsPausedForInteraction || currentLyricIndex < 0 || lrcLines.isEmpty() || lyricsViewportPx <= 0) return@LaunchedEffect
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
            val delta = screenTop - desiredTop
            if (kotlin.math.abs(delta) > 1f) {
                if (isDraggingSlider) {
                    listState.animateScrollBy(delta, tween(140, easing = FastOutSlowInEasing))
                } else {
                    listState.animateScrollBy(delta)
                }
            }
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
            // Keep memory-cached lyrics instantly visible on frame 0 without flashing empty!
            val memCached = OnlineLyricsRepository.peekMemory(audioPath)?.takeIf { it.lines.isNotEmpty() }
            if (memCached != null) {
                val inst = hideInstrumental && LyricsMatcher.isInstrumentalPlaceholder(memCached.lines)
                lrcLines = if (inst) emptyList() else memCached.lines
                lyricsInstrumental = inst
                lyricsSource = memCached.source
                lyricsWordInfo = memCached.wordInfo
                lyricsLoading = false
            } else {
                lrcLines = emptyList()
                lyricsLoading = true
                lyricsInstrumental = false
                lyricsWordInfo = ""
                lyricsSource = LyricsSource.LOCAL
            }

            // ── 赛道 A：歌词专属处理协程 ──
            if (memCached == null) launch(Dispatchers.IO) {
                // 0. 用户手动在 Select Lyrics 选择的在线歌词（如带翻译）优先级最高，绝不被本地无翻译 .lrc 覆盖！
                val manualCached = if (OnlineLyricsRepository.hasManualOverride(audioPath, context)) {
                    OnlineLyricsRepository.readDiskCache(audioPath, context)?.takeIf { it.lines.isNotEmpty() }
                } else null
                if (manualCached != null) {
                    OnlineLyricsRepository.updateCacheMemoryAndDisk(audioPath, manualCached, context, markManual = true)
                    withContext(Dispatchers.Main) {
                        val inst = hideInstrumental && LyricsMatcher.isInstrumentalPlaceholder(manualCached.lines)
                        lrcLines = if (inst) emptyList() else manualCached.lines
                        lyricsInstrumental = inst
                        lyricsSource = manualCached.source
                        lyricsWordInfo = manualCached.wordInfo
                        lyricsLoading = false
                    }
                    return@launch
                }

                // 1. 毫无延迟地优先读取本地 LRC 和磁盘永久缓存（0ms，绝不走 500ms 防抖！）
                val localLines = LrcParser.parse(audioPath)
                if (localLines.isNotEmpty()) {
                    withContext(Dispatchers.Main) {
                        val inst = hideInstrumental && LyricsMatcher.isInstrumentalPlaceholder(localLines)
                        lrcLines = if (inst) emptyList() else localLines
                        lyricsInstrumental = inst
                        lyricsSource = LyricsSource.LOCAL
                        lyricsLoading = false
                    }
                } else {
                    val diskCached = OnlineLyricsRepository.readDiskCache(audioPath, context)
                    if (diskCached != null && diskCached.lines.isNotEmpty()) {
                        withContext(Dispatchers.Main) {
                            val inst = hideInstrumental && LyricsMatcher.isInstrumentalPlaceholder(diskCached.lines)
                            lrcLines = if (inst) emptyList() else diskCached.lines
                            lyricsInstrumental = inst
                            lyricsSource = diskCached.source
                            lyricsWordInfo = diskCached.wordInfo
                            lyricsLoading = false
                        }
                    } else if (enableOnlineLyrics) {
                        // 2. 本地与磁盘缓存都没有，才启动 500ms 防抖准备联网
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
                    var tagBpm = 0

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

                        // 检测声道、Audio Vivid、内嵌 BPM 标签与采样率/位深兜底
                        try {
                            java.util.logging.Logger.getLogger("org.jaudiotagger").level = java.util.logging.Level.OFF
                            val audioFile = org.jaudiotagger.audio.AudioFileIO.read(java.io.File(physicalAudioPath))
                            val hdr = audioFile.audioHeader
                            if (dbBits <= 0 && hdr.bitsPerSample > 0) dbBits = hdr.bitsPerSample
                            if (dbSampleRate <= 0 && hdr.sampleRateAsNumber > 0) dbSampleRate = hdr.sampleRateAsNumber
                            tagBpm = BpmDetector.parseTagBpm(
                                runCatching { audioFile.tag?.getFirst(org.jaudiotagger.tag.FieldKey.BPM) }.getOrNull()
                            )
                        } catch (_: Exception) {}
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

                    val remoteStreamMeta = AuralisRemoteStreamRegistry.get(audioPath)
                    if (remoteStreamMeta != null) {
                        val fmtStr = remoteStreamMeta.format.ifBlank {
                            remoteStreamMeta.fileName.substringAfterLast('.', "").lowercase()
                        }
                        if (fmtStr.isNotBlank()) {
                            // Ensure AudioSpec format suffix matches source format (flac/wav/dsf/mp3...)
                            if (dbSampleRate <= 0 && remoteStreamMeta.sampleRate > 0) dbSampleRate = remoteStreamMeta.sampleRate
                            if (dbBits <= 0 && remoteStreamMeta.bitDepth > 0) dbBits = remoteStreamMeta.bitDepth
                            if (br <= 0L && remoteStreamMeta.bitRate > 0L) br = remoteStreamMeta.bitRate
                            if (remoteStreamMeta.channels > 0) ch = remoteStreamMeta.channels
                        }
                    }

                    // 2. 更新 Spec 状态
                    val specFormatHint = when {
                        isAudioVivid -> "flac"
                        remoteStreamMeta != null && remoteStreamMeta.format.isNotBlank() -> "remote.${remoteStreamMeta.format}"
                        else -> physicalAudioPath
                    }
                    spec = AudioSpec(
                        format = specFormatHint, // 后面展示时我们会截取后缀
                        bitRate = br,
                        sampleRate = dbSampleRate,
                        bitDepth = dbBits,
                        channels = if (isAudioVivid) 12 else ch
                    )

                    // 3. 准备格式化文件数据与时间数据
                    val file = java.io.File(physicalAudioPath)
                    val sizeStr = if (remoteStreamMeta != null) {
                        "LAN Stream"
                    } else {
                        String.format(java.util.Locale.US, "%.2f MB", file.length() / (1024.0 * 1024.0))
                    }

                    val sdf = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.getDefault())
                    val lastModifiedStr = if (file.exists()) sdf.format(java.util.Date(file.lastModified())) else context.getString(R.string.unknown_value)
                    val lastPlayedStr = if (lastPlayedMs > 0) sdf.format(java.util.Date(lastPlayedMs)) else context.getString(R.string.never_played)

                    // 安全提取文件后缀名 (比如 flac, wav, mp3)
                    val extName = when {
                        isAudioVivid -> "FLAC-AV3A"
                        remoteStreamMeta != null && remoteStreamMeta.format.isNotBlank() -> remoteStreamMeta.format.uppercase()
                        else -> file.extension.uppercase()
                    }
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
                        bpm = tagBpm,
                        sizeStr = sizeStr,
                        playCount = playCount,
                        lastPlayedStr = lastPlayedStr,
                        lastModifiedStr = lastModifiedStr,
                        path = if (audioPath.startsWith("http://") || audioPath.startsWith("https://")) {
                            if (remoteStreamMeta != null) "AURALIS Connect · LAN Stream (${remoteStreamMeta.fileName.ifBlank { extName }})"
                            else audioPath.substringBefore('?')
                        } else audioPath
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
        fun CoverArtView(
            imageModifier: Modifier,
            transitionLabel: String,
            onCoverTap: (() -> Unit)? = null,
            innerShared: Modifier = Modifier,
            viewportWidth: Dp? = null,
            coverSideDp: Dp? = null
        ) {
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

            val swipeOffsetX = remember { Animatable(0f, visibilityThreshold = 2f) }
            var isSwipeAnimating by remember { mutableStateOf(false) }
            var swipeHandoverPath by remember { mutableStateOf<String?>(null) }
            var frozenOutgoingPath by remember { mutableStateOf<String?>(null) }
            var frozenOutgoingBitmap by remember { mutableStateOf<ImageBitmap?>(null) }
            var frozenIncomingPath by remember { mutableStateOf<String?>(null) }
            var handedOverBitmap by remember { mutableStateOf<Pair<String, ImageBitmap>?>(null) }

            LaunchedEffect(audioPath, isSwipeAnimating) {
                if (!isSwipeAnimating) {
                    swipeOffsetX.snapTo(0f)
                    frozenIncomingPath = null
                    if (swipeHandoverPath != null && audioPath == swipeHandoverPath) {
                        withFrameNanos {}
                        swipeHandoverPath = null
                    }
                }
            }

            // Outer swipe viewport matches the exact cover column width (NEVER unbounded fillMaxWidth inside an offset Box!),
            // so swiping left/right smoothly reveals previous/next album covers in BOTH portrait & landscape without bleeding over lyrics!
            val viewportMod = if (viewportWidth != null) {
                Modifier.width(viewportWidth).clipToBounds()
            } else {
                Modifier.fillMaxWidth().clipToBounds()
            }
            val swipeDensity = LocalDensity.current
            BoxWithConstraints(
                modifier = viewportMod,
                contentAlignment = Alignment.Center
            ) {
                val containerWidthPx = constraints.maxWidth.toFloat().coerceAtLeast(320f)
                val slideSpanPx = if (coverSideDp != null) {
                    val sidePx = with(swipeDensity) { coverSideDp.toPx() }
                    minOf(sidePx * 1.14f, containerWidthPx * 0.92f).coerceAtLeast(220f)
                } else {
                    (containerWidthPx * 0.88f).coerceAtLeast(240f)
                }
                Box(modifier = innerShared) {
                    val dragFraction = (swipeOffsetX.value / slideSpanPx).coerceIn(-1f, 1f)
                    val absP = kotlin.math.abs(dragFraction)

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
                            adjBitmap?.let { handedOverBitmap = adjPath to it }
                        }
                        val adjScale = 0.88f + 0.12f * absP
                        val adjAlpha = (absP * 1.25f).coerceIn(0f, 1f)
                        val adjTx = if (swipeOffsetX.value < 0f) {
                            slideSpanPx + swipeOffsetX.value
                        } else {
                            -slideSpanPx + swipeOffsetX.value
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
                                    isLyricsPausedForInteraction = false
                                },
                                onDragEnd = {
                                    val target = (basePosMs + deltaMs.toLong()).coerceIn(0L, duration)
                                    seekHoldUntilMs = android.os.SystemClock.elapsedRealtime() + 500L
                                    isDraggingSlider = false
                                    scrubState.isDragging = false
                                    scrubState.dragDeltaProgress = 0f
                                    sliderProgress = (target.toFloat() / duration.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
                                    positionState.longValue = target
                                    isLyricsPausedForInteraction = false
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
                                val s = 1f - absP * 0.08f
                                scaleX = s
                                scaleY = s
                                // 滑出时同步流畅淡出至 0，彻底消灭旧封面停在边缘或压到歌词栏的问题
                                alpha = (1f - absP * 1.18f).coerceIn(0f, 1f)
                            }
                            .pointerInput(audioPath, prevPath, nextPath, hasNext, hasPrev, slideSpanPx) {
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
                                    val distThreshold = slideSpanPx * 0.24f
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
                                                // 利落弹簧 + 2px 阈值，彻底消灭最后 300ms 肉眼静止悬停的拖尾
                                                swipeOffsetX.animateTo(
                                                    targetValue = if (isNext) -slideSpanPx else slideSpanPx,
                                                    initialVelocity = vx,
                                                    animationSpec = spring(
                                                        dampingRatio = 0.88f,
                                                        stiffness = 580f,
                                                        visibilityThreshold = 2f
                                                    )
                                                )
                                                // 最多仅轻等 180ms 等待播放器切轨，绝不死等 1500ms 冻结画面
                                                val deadline = System.currentTimeMillis() + 180L
                                                while (PlayerStateHolder.currentPath == startPath && System.currentTimeMillis() < deadline) {
                                                    delay(12)
                                                }
                                                // 原子收口：先归零 swipeOffsetX，再关闭 isSwipeAnimating，绝不闪现下下首歌
                                                swipeOffsetX.snapTo(0f)
                                                frozenOutgoingPath = null
                                                frozenOutgoingBitmap = null
                                                frozenIncomingPath = null
                                                isSwipeAnimating = false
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
                                    }.coerceIn(-slideSpanPx, slideSpanPx)
                                    scope.launch { swipeOffsetX.snapTo(damped) }
                                }
                            )
                        }
                    }

                    Box(modifier = coverSharedModifier.then(swipeGestureModifier)) {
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
                            val instantCached = remember(path, coverCacheTick, handedOverBitmap) {
                                CoverArtCache.getHiResFromMemory(path)
                                    ?: AudioCache.getFromMemory(path)?.bitmap
                                    ?: handedOverBitmap?.takeIf { it.first == path }?.second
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
                            // 双击红心放在旋转/黑胶裁剪层之外，绝不再跟着黑胶旋转或被中心轴孔遮住
                            Box(contentAlignment = Alignment.Center) {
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
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxSize()
                                                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f))
                                            )
                                        }
                                    }
                                }
                                if (heartBurstAlpha.value > 0.01f) {
                                    Icon(
                                        imageVector = Icons.Filled.Favorite,
                                        contentDescription = null,
                                        tint = AuralisFavoriteRed,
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
        val progressBarStyle = rememberPrefString(
            prefs,
            "progress_bar_style",
            if (rhythmBarEnabled) "rhythm" else "classic"
        )
        var waveformPeaks by remember(audioPath) { mutableStateOf<FloatArray?>(null) }
        LaunchedEffect(audioPath, duration, progressBarStyle) {
            if (progressBarStyle == "waveform" && audioPath.isNotBlank()) {
                waveformPeaks = TrackWaveformExtractor.extractOrLoad(context, audioPath, duration)
            }
        }

        // 播放队列（不再是弹窗）：可内嵌到歌词区 / 封面区 / 平板侧栏，支持滚动、长按拖动排序、左滑移除、去重与存为歌单
        @Composable
        fun QueueContent(
            modifier: Modifier = Modifier,
            showHeader: Boolean = true,
            externalSaveTrigger: Int = 0,
            externalLocateTrigger: Int = 0,
            onPick: () -> Unit = {},
            onClose: () -> Unit = {}
        ) {
            PlayerQueuePanel(
                mediaController = mediaController,
                modifier = modifier,
                showHeader = showHeader,
                isPlaybackActive = isPlaying,
                externalSaveTrigger = externalSaveTrigger,
                externalLocateTrigger = externalLocateTrigger,
                onPick = onPick,
                onClose = onClose
            )
        }

        // ───────── 工具区（支持自定义排序、显隐、常驻数量 + 单纯向左让位平滑展开）─────────
        val playerToolsConfig by remember { PlayerToolsPrefs.observe(context) }.collectAsState()
        val pinnedTools = playerToolsConfig.pinned
        val extraTools = playerToolsConfig.extra
        LaunchedEffect(extraTools.isEmpty()) {
            if (extraTools.isEmpty()) moreToolsExpanded = false
        }

        @Composable
        fun RenderPlayerTool(toolId: PlayerToolId) {
            when (toolId) {
                PlayerToolId.FAVORITE -> {
                    ToolIconButton(
                        icon = if (isFavorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                        description = if (isFavorite) stringResource(R.string.favorite_added) else stringResource(R.string.favorite_add),
                        selected = isFavorite,
                        tint = if (isFavorite) AuralisFavoriteRed else null,
                        onClick = onFavoriteClick
                    )
                }
                PlayerToolId.EQ -> {
                    PlayerToolChip(label = "EQ", selected = false, onClick = { showEqDialog = true })
                }
                PlayerToolId.CONNECT -> {
                    val discovered by NsdHelper.discovered.collectAsState()
                    val joinedRoomHost by RoomManager.joinedHost.collectAsState()
                    val onlinePaired = remember(discovered) {
                        discovered.count { it.reachable && it.authToken.isNotBlank() }
                    }
                    Box {
                        ToolIconButton(
                            icon = if (joinedRoomHost != null) Icons.Filled.Headset else Icons.Filled.Devices,
                            description = stringResource(R.string.player_tool_connect),
                            selected = joinedRoomHost != null,
                            tint = if (joinedRoomHost != null) MaterialTheme.colorScheme.primary else null,
                            onClick = {
                                connectHubInitialTab = if (joinedRoomHost != null) 1 else 0
                                showConnectHubSheet = true
                            }
                        )
                        if (onlinePaired > 0 || joinedRoomHost != null) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(top = 4.dp, end = 4.dp)
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(if (joinedRoomHost != null) MaterialTheme.colorScheme.primary else Color(0xFF4ADE80))
                            )
                        }
                    }
                }
                PlayerToolId.SPEED -> {
                    val isBitPerfectActive by PlaybackService.bitPerfectState.collectAsState()
                    val isOffloadActive by PlaybackService.offloadState.collectAsState()
                    val speedLocked = isBitPerfectActive || isOffloadActive
                    Box(
                        modifier = Modifier.graphicsLayer {
                            alpha = if (speedLocked) 0.5f else 1.0f
                        }
                    ) {
                        SpeedControlChip(
                            playbackSpeed = if (speedLocked) 1.0f else playbackSpeed,
                            onSpeedSelected = { speed ->
                                if (isBitPerfectActive) {
                                    Toast.makeText(context, context.getString(R.string.bitperfect_speed_locked), Toast.LENGTH_SHORT).show()
                                } else if (isOffloadActive) {
                                    Toast.makeText(context, context.getString(R.string.offload_speed_locked), Toast.LENGTH_SHORT).show()
                                } else {
                                    playbackSpeed = speed
                                    prefs.edit().putFloat("playback_speed", speed).apply()
                                    val targetPitch = PlaybackPitchHelper.computePlaybackPitch(speed, pitchLockEnabled, pitchSemitones, tuning432Hz)
                                    mediaController?.playbackParameters = PlaybackParameters(speed, targetPitch)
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
                }
                PlayerToolId.AB_LOOP -> {
                    val abLabel = when {
                        abLoopStart < 0 -> "A-B"
                        abLoopEnd < 0 -> "B ?"
                        else -> "A-B ✓"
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
                }
                PlayerToolId.REVIEWS_SIMILAR -> {
                    PlayerToolChip(
                        label = stringResource(R.string.reviews_similar_title),
                        selected = false,
                        onClick = { showReviewsSimilarSheet = true },
                        icon = { Icon(Icons.Filled.Forum, null, modifier = Modifier.size(16.dp)) }
                    )
                }
                PlayerToolId.SLEEP_TIMER -> {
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
            }
        }

        // 底部工具条：收起时居中展示常驻可见项 + [>]；点击 [>] 后常驻项不消失，自然向左平滑让位，其余项在 [<] 右侧顺滑展开，支持左右双侧渐隐滑动。
        @Composable
        fun ToolsRow() {
            val scroll = rememberScrollState()
            val arrowRotation by animateFloatAsState(
                targetValue = if (moreToolsExpanded) 180f else 0f,
                animationSpec = tween(260, easing = FastOutSlowInEasing),
                label = "toolsExpandChevron"
            )
            LaunchedEffect(moreToolsExpanded) {
                if (!moreToolsExpanded) scroll.animateScrollTo(0)
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 6.dp)
                    .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
                    .drawWithContent {
                        drawContent()
                        val fadeLeft = scroll.canScrollBackward
                        val fadeRight = scroll.canScrollForward
                        if (fadeLeft || fadeRight) {
                            drawRect(
                                brush = Brush.horizontalGradient(
                                    colorStops = arrayOf(
                                        0f to if (fadeLeft) Color.Transparent else Color.Black,
                                        0.10f to Color.Black,
                                        0.88f to Color.Black,
                                        1f to if (fadeRight) Color.Transparent else Color.Black
                                    ),
                                    startX = 0f,
                                    endX = size.width
                                ),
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
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        pinnedTools.forEach { toolId ->
                            key(toolId) { RenderPlayerTool(toolId) }
                        }
                    }
                    if (extraTools.isNotEmpty()) {
                        Spacer(Modifier.width(8.dp))
                        ToolIconButton(
                            icon = Icons.Filled.ChevronRight,
                            description = stringResource(R.string.player_more),
                            selected = moreToolsExpanded,
                            iconRotation = arrowRotation,
                            onClick = { moreToolsExpanded = !moreToolsExpanded }
                        )
                        AnimatedVisibility(
                            visible = moreToolsExpanded,
                            enter = fadeIn(tween(220)) + expandHorizontally(tween(280, easing = FastOutSlowInEasing), expandFrom = Alignment.Start),
                            exit = fadeOut(tween(140)) + shrinkHorizontally(tween(240, easing = FastOutSlowInEasing), shrinkTowards = Alignment.Start)
                        ) {
                            Row(
                                modifier = Modifier.padding(start = 8.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                extraTools.forEach { toolId ->
                                    key(toolId) { RenderPlayerTool(toolId) }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 手机横屏：严格遵循相同的自定义排序与显隐配置
        @Composable
        fun CompactToolIcons() {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                pinnedTools.forEach { toolId ->
                    key(toolId) { RenderPlayerTool(toolId) }
                }
                if (extraTools.isNotEmpty()) {
                    ToolIconButton(
                        icon = if (moreToolsExpanded) Icons.Filled.ExpandLess else Icons.Filled.MoreHoriz,
                        description = stringResource(R.string.a11y_toggle_quick_actions),
                        selected = moreToolsExpanded,
                        onClick = { moreToolsExpanded = !moreToolsExpanded }
                    )
                }
            }
        }

        @Composable
        fun CompactExtrasRow() {
            AnimatedVisibility(
                visible = moreToolsExpanded && extraTools.isNotEmpty(),
                enter = fadeIn(tween(180)) + expandVertically(tween(220)),
                exit = fadeOut(tween(120)) + shrinkVertically(tween(180))
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    extraTools.forEach { toolId ->
                        key(toolId) { RenderPlayerTool(toolId) }
                    }
                }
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
                isLyricsPausedForInteraction = false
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
            val chorusRange = neteaseTrackMeta?.chorus
            val jumpToChorus: (Long) -> Unit = { targetMs ->
                haptics.tap()
                seekHoldUntilMs = android.os.SystemClock.elapsedRealtime() + 500L
                mediaController?.seekTo(targetMs)
                positionState.longValue = targetMs
                isLyricsPausedForInteraction = false
            }
            Column(modifier = Modifier.fillMaxWidth()) {
                when (progressBarStyle) {
                    "waveform" -> {
                        WaveformSeekBar(
                            peaks = waveformPeaks ?: FloatArray(0),
                            progress = actualProgress,
                            isDragging = isDraggingSlider,
                            dragProgress = sliderProgress,
                            durationMs = duration,
                            accentColor = accentColor.ensureReadableOnDark(),
                            onDragStart = startDrag,
                            onDragChange = changeDrag,
                            onDragEnd = endDrag,
                            barAreaHeight = if (compact) 24.dp else if (isLandscapeLayout) 32.dp else 44.dp,
                            chorusRange = chorusRange,
                            onChorusTap = jumpToChorus
                        )
                    }
                    "rhythm" -> {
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
                            barAreaHeight = if (compact) 24.dp else if (isLandscapeLayout) 34.dp else 46.dp,
                            chorusRange = chorusRange,
                            onChorusTap = jumpToChorus
                        )
                    }
                    else -> {
                        ThinProgressBar(
                            progress = actualProgress,
                            isDragging = isDraggingSlider,
                            dragProgress = sliderProgress,
                            durationMs = duration,
                            accentColor = accentColor.ensureReadableOnDark(),
                            onDragStart = startDrag,
                            onDragChange = changeDrag,
                            onDragEnd = endDrag,
                            chorusRange = chorusRange,
                            onChorusTap = jumpToChorus
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(formatTime(curPos), style = MaterialTheme.typography.labelMedium)
                    if (abLoopStart >= 0) {
                        Text(
                            if (abLoopEnd >= 0) "A:${formatTime(abLoopStart)} ↔ B:${formatTime(abLoopEnd)}" else "A:${formatTime(abLoopStart)} → ?",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    } else if (chorusRange != null && duration > 0L && chorusRange.startMs in 1L until duration) {
                        Text(
                            text = stringResource(R.string.chorus_jump_label, formatTime(chorusRange.startMs)),
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White.copy(alpha = 0.82f),
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.10f))
                                .border(0.5.dp, Color.White.copy(alpha = 0.18f), CircleShape)
                                .clickable { jumpToChorus(chorusRange.startMs) }
                                .padding(horizontal = 7.dp, vertical = 1.dp)
                        )
                    }
                    Text(formatTime(duration), style = MaterialTheme.typography.labelMedium)
                }
                Spacer(Modifier.height(10.dp))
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
                AuralisSwitch(checked = checked, onCheckedChange = onChecked, enabled = enabled)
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
                    modifier = Modifier.fillMaxSize().verticalFadeEdges(0.20f).onSizeChanged { lyricsViewportPx = it.height }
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
                            romanization = line.romanization,
                            showRomanization = showRomanization,
                            positionProvider = effectiveLyricPositionMs,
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
            Box(
                modifier = modifier.auralisLiquidGlass(
                    shape = RoundedCornerShape(24.dp),
                    tier = AuralisGlassTier.CLEAR
                )
            ) {
                QueueContent(
                    modifier = Modifier
                        .fillMaxSize()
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

        val hasInlineCard = showTutorial || showLyricSettings || showQualitySheet || showInfoDialog ||
            showOutputDeviceSheet || showSpeedSheet || showSleepTimerSheet || showReviewsSimilarSheet ||
            showConnectHubSheet || showArtistPickerSheet || showShareCardSheet
        val anyInlineOverlayOpen = hasInlineCard ||
            GlassBackdropTracker.activeDialogCount.intValue > 0 ||
            showEqDialog ||
            showDeleteLyricsConfirm || showLyricsSelectorDialog || showCoverSelectorDialog
        androidx.activity.compose.BackHandler(enabled = hasInlineCard) {
            when {
                showTutorial -> { showTutorial = false; prefs.edit().putBoolean("player_tutorial_seen_v1", true).apply() }
                showShareCardSheet -> showShareCardSheet = false
                showReviewsSimilarSheet -> showReviewsSimilarSheet = false
                showArtistPickerSheet -> showArtistPickerSheet = false
                showSpeedSheet -> showSpeedSheet = false
                showSleepTimerSheet -> showSleepTimerSheet = false
                showConnectHubSheet -> showConnectHubSheet = false
                showLyricSettings -> showLyricSettings = false
                showInfoDialog -> showInfoDialog = false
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

        // 控件风格 / 封面款式 / 黑胶搓盘进度 / 实时液态玻璃背景采样源通过 CompositionLocal 向下分发
        val vividBg = bgModePref == BackgroundMode.FLUID_AURORA || bgModePref == BackgroundMode.ALBUM_MESH
        val coverStylePref = coverStyleFromKey(rememberPrefString(prefs, "cover_style", "card"))
        val backdropLayer = androidx.compose.ui.graphics.rememberGraphicsLayer()
        val backdropState = remember(backdropLayer) { AuralisBackdropState(backdropLayer) }
        CompositionLocalProvider(
            LocalControlStyle provides ControlStyle.GLASS,
            LocalCoverStyle provides coverStylePref,
            LocalCoverPlaying provides isPlaying,
            LocalCoverScrubState provides scrubState,
            LocalVividBackground provides vividBg,
            LocalAuralisBackdrop provides backdropState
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
                // 背景单独录制进 backdropState，供全屏顶栏 < 展开栏、底部胶囊等实时折射模糊采样
                ReactiveBackground(
                    dominantColor = targetDominantColor,
                    palette = albumPalette,
                    mode = bgModePref,
                    isPlaying = isPlaying,
                    audioSessionId = PlaybackService.audioSessionId,
                    dimForOverlay = showLyrics || isFullscreenLyrics || queueOpen,
                    modifier = Modifier.fillMaxSize().auralisBackdropSource(backdropState)
                ) {}
                Box(modifier = Modifier.fillMaxSize()) {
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

            val fsLyricsActive = isFullscreenLyrics && lrcLines.isNotEmpty()
            // 提升歌手 "+N" 展开状态到持久化舞台层：进出全屏歌词/旋转屏幕不再被重置折叠，仅切歌时复位
            var artistsExpanded by remember(audioPath, artist) { mutableStateOf(false) }
            val unifiedBpm = neteaseTrackMeta?.bpm?.takeIf { it > 0 }
                ?: songDetailsInfo?.bpm?.takeIf { it > 0 }
                ?: spectrogramResult?.bpm?.takeIf { it > 0 }

            if (isCompactLandscape) {
                // ── 手机超矮横屏（maxHeight < 500dp）：紧凑双栏 + 全屏歌词 GPU 平移 ──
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
                        label = "fsLyricsPadCompact"
                    )
                    val fsProgress by animateFloatAsState(
                        targetValue = if (fsLyricsActive) 1f else 0f,
                        animationSpec = tween(360, easing = FastOutSlowInEasing),
                        label = "fsLyricsGpuProgressCompact"
                    )

                    BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth().padding(top = 2.dp, end = centerCompensationPad)) {
                        val totalW = maxWidth
                        val densityPx = LocalDensity.current
                        val leftRatio = 0.42f
                        val leftW = totalW * leftRatio
                        val gapW = 20.dp
                        val rightW = totalW - leftW - gapW
                        val leftGapPx = with(densityPx) { (leftW + gapW).toPx() }
                        val topControlsSpace by animateDpAsState(
                            targetValue = if (fsLyricsActive) 0.dp else 76.dp,
                            animationSpec = tween(320, easing = FastOutSlowInEasing),
                            label = "compactTopSpace"
                        )
                        val bottomControlsSpace by animateDpAsState(
                            targetValue = when {
                                fsLyricsActive -> 0.dp
                                moreToolsExpanded -> 142.dp
                                else -> 92.dp
                            },
                            animationSpec = tween(320, easing = FastOutSlowInEasing),
                            label = "compactBottomSpace"
                        )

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
                                        transitionLabel = "coverTransitionLandscapeCompact",
                                        viewportWidth = maxWidth,
                                        coverSideDp = coverSide
                                    )
                                }
                                Spacer(Modifier.height(2.dp))
                                ProgressPart(isLandscapeLayout = true, compact = true)
                            }
                        }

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
                                        artistsExpanded = artistsExpanded,
                                        onArtistsExpandedChange = { artistsExpanded = it },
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
                }
            } else {
                // ── 统一持久空间舞台（手机竖屏 + 平板竖屏 ↔ 平板横屏）：零销毁重建，旋转后元素可见平滑移位缩放！──
                // Brief 80ms post-rotation settle + deliberate 420ms spatial spring so elements visibly glide
                // into their new resting slots AFTER Android's WindowManager rotation fade reveals the screen.
                var spatialLandscapeTarget by remember { mutableStateOf(isLandscape) }
                LaunchedEffect(isLandscape) {
                    if (spatialLandscapeTarget != isLandscape) {
                        delay(80)
                        spatialLandscapeTarget = isLandscape
                    }
                }
                val orientAnim by animateFloatAsState(
                    targetValue = if (spatialLandscapeTarget) 1f else 0f,
                    animationSpec = spring(dampingRatio = 0.88f, stiffness = 175f),
                    label = "playerSpatialOrient"
                )
                val noLyricsAnim by animateFloatAsState(
                    targetValue = if (tabletNoLyrics) 1f else 0f,
                    animationSpec = spring(dampingRatio = 0.86f, stiffness = 260f),
                    label = "tabletNoLyricsPos"
                )
                var measuredTitleBlockH by remember { mutableStateOf(74.dp) }
                val fsProgress by animateFloatAsState(
                    targetValue = if (fsLyricsActive) 1f else 0f,
                    animationSpec = tween(360, easing = FastOutSlowInEasing),
                    label = "fsLyricsGpuProgress"
                )
                val centerCompensationPad by animateDpAsState(
                    targetValue = if (fsLyricsActive && isLandscape) 24.dp else 0.dp,
                    animationSpec = tween(360, easing = FastOutSlowInEasing),
                    label = "fsLyricsPad"
                )
                val isTabletPortrait = !isLandscape && this@BoxWithConstraints.maxWidth >= 600.dp
                val stagePadStart by animateDpAsState(
                    targetValue = if (isLandscape) 48.dp else if (isTabletPortrait) 48.dp else 44.dp,
                    animationSpec = spring(dampingRatio = 0.86f, stiffness = 300f),
                    label = "stagePadStart"
                )
                val stagePadEnd by animateDpAsState(
                    targetValue = if (isLandscape) 24.dp else if (isTabletPortrait) 48.dp else 24.dp,
                    animationSpec = spring(dampingRatio = 0.86f, stiffness = 300f),
                    label = "stagePadEnd"
                )
                val stagePadVert by animateDpAsState(
                    targetValue = if (isLandscape) 12.dp else if (isTabletPortrait) 14.dp else 8.dp,
                    animationSpec = spring(dampingRatio = 0.86f, stiffness = 300f),
                    label = "stagePadVert"
                )

                val showQueueSideOnly = tabletSidePanel == "queue"
                val showFullSides = tabletSidePanel == "full"
                val showAnySideQueue = showQueueSideOnly || showFullSides
                var sideRightTab by remember { mutableIntStateOf(0) } // 0=Reviews, 1=Similar, 2=Specs
                var sideRightRefresh by remember { mutableIntStateOf(0) }

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(start = stagePadStart, end = stagePadEnd, top = stagePadVert, bottom = stagePadVert)
                        .scrollable(
                            state = listState,
                            orientation = Orientation.Vertical,
                            reverseDirection = true,
                            enabled = fsLyricsActive && !queueOpen,
                            interactionSource = externalLyricsInteraction
                        )
                        .tapOnlyWithoutDrag(enabled = fsLyricsActive) { onLyricsTap() }
                ) {
                    // Single persistent TopBar across portrait & landscape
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

                    // Unified spatial stage: every element glides smoothly between Portrait (orientAnim=0) & Landscape (orientAnim=1)
                    BoxWithConstraints(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(top = 4.dp, end = centerCompensationPad)
                    ) {
                        val totalW = maxWidth
                        val totalH = maxHeight
                        val densityPx = LocalDensity.current
                        val controlsBlockH = 212.dp
                        val bottomControlsSpace by animateDpAsState(
                            targetValue = if (fsLyricsActive) 0.dp else controlsBlockH,
                            animationSpec = tween(340, easing = FastOutSlowInEasing),
                            label = "tabletBottomSpace"
                        )

                        // ── 1) Landscape Target Coordinates (Strict 3-Mode Flagship Symmetry) ──
                        val landLyricsLeftW = totalW * 0.42f
                        val landGapW = 24.dp
                        val landLyricsRightW = (totalW - landLyricsLeftW - landGapW).coerceAtLeast(200.dp)
                        val leftGapPx = with(densityPx) { (landLyricsLeftW + landGapW).toPx() }

                        val landLyricsCoverSize = minOf(
                            landLyricsLeftW * 0.78f,
                            (totalH - 120.dp).coerceAtLeast(180.dp) * 0.68f
                        ).coerceIn(180.dp, 290.dp)
                        val landLyricsCoverY = ((totalH - landLyricsCoverSize - 86.dp) / 2f).coerceAtLeast(10.dp)

                        // No-lyrics landscape target depends cleanly on tabletSidePanel:
                        // - "minimal": centered hero stage (no sides)
                        // - "queue":   balanced 2-column split (Left 46% Cover+Controls, Right 48% sleek Queue; ZERO Reviews/Similar/Specs!)
                        // - "full":    balanced 3-column studio (Left 25% Queue, Center 45% Cover+Controls, Right 26% Editorial Reviews/Similar/Specs)
                        val sideLeftW = (totalW * 0.25f).coerceAtLeast(190.dp)
                        val sideRightW = (totalW * 0.26f).coerceAtLeast(204.dp)
                        val queueOnlyRightW = (totalW * 0.48f).coerceAtLeast(240.dp)

                        val noLyricsColW: Dp
                        val noLyricsColX: Dp
                        when {
                            showQueueSideOnly -> {
                                noLyricsColW = (totalW - queueOnlyRightW - 24.dp).coerceAtLeast(240.dp)
                                noLyricsColX = 0.dp
                            }
                            showFullSides -> {
                                noLyricsColW = (totalW - sideLeftW - sideRightW - 32.dp).coerceAtLeast(240.dp)
                                noLyricsColX = sideLeftW + 16.dp
                            }
                            else -> {
                                noLyricsColW = minOf(totalW * 0.56f, 540.dp)
                                noLyricsColX = (totalW - noLyricsColW) / 2f
                            }
                        }
                        val safeTitleH = measuredTitleBlockH.coerceIn(66.dp, 132.dp)
                        val noLyricsReserveH = controlsBlockH + safeTitleH + 18.dp
                        val noLyricsCoverSize = minOf(
                            noLyricsColW * 0.74f,
                            (totalH - noLyricsReserveH - 12.dp).coerceAtLeast(150.dp)
                        ).coerceIn(156.dp, 296.dp)
                        val noLyricsCoverY = ((totalH - noLyricsCoverSize - noLyricsReserveH) / 2f).coerceAtLeast(6.dp)

                        val landColX = androidx.compose.ui.unit.lerp(0.dp, noLyricsColX, noLyricsAnim)
                        val landColW = androidx.compose.ui.unit.lerp(landLyricsLeftW, noLyricsColW, noLyricsAnim)
                        val landCoverSize = androidx.compose.ui.unit.lerp(landLyricsCoverSize, noLyricsCoverSize, noLyricsAnim)
                        val landCoverY = androidx.compose.ui.unit.lerp(landLyricsCoverY, noLyricsCoverY, noLyricsAnim)

                        val landTitleX = landColX
                        val landTitleW = landColW
                        val landTitleMaxY = (totalH - controlsBlockH - safeTitleH - 8.dp).coerceAtLeast(12.dp)
                        val landTitleY = androidx.compose.ui.unit.lerp(
                            landLyricsCoverY + landLyricsCoverSize + 14.dp,
                            (noLyricsCoverY + noLyricsCoverSize + 10.dp).coerceAtMost(landTitleMaxY),
                            noLyricsAnim
                        )

                        val landNoLyricsCtrlW = minOf(noLyricsColW, 520.dp)
                        val landNoLyricsCtrlX = noLyricsColX + (noLyricsColW - landNoLyricsCtrlW) / 2f
                        val landCtrlW = androidx.compose.ui.unit.lerp(landLyricsRightW, landNoLyricsCtrlW, noLyricsAnim)
                        val landCtrlX = androidx.compose.ui.unit.lerp(totalW - landLyricsRightW, landNoLyricsCtrlX, noLyricsAnim)

                        // ── 2) Portrait Target Coordinates ──
                        val portraitHasMiniLyric = !showLyrics && lrcLines.isNotEmpty()
                        val miniLyricBlockH = if (portraitHasMiniLyric) (if (miniLyricMode == "both") 62.dp else 36.dp) else 0.dp
                        val portSegH = if (lrcLines.isNotEmpty() && !isFullscreenLyrics) 48.dp else 8.dp
                        val portTitleH = safeTitleH
                        val portBottomTotalH = if (fsLyricsActive) 0.dp else (portTitleH + miniLyricBlockH + controlsBlockH + 18.dp)
                        val portCtrlW = if (totalW >= 600.dp) minOf(totalW, 540.dp) else totalW
                        val portCtrlX = (totalW - portCtrlW) / 2f
                        val portCoverMax = if (totalW >= 600.dp) 396.dp else 320.dp
                        val portCoverAvailH = (totalH - portSegH - portBottomTotalH - 12.dp).coerceAtLeast(148.dp)
                        val portCoverSize = minOf(portCoverMax, (totalW - 16.dp).coerceAtLeast(148.dp), portCoverAvailH)
                        val portCoverY = portSegH + ((portCoverAvailH - portCoverSize) / 2f).coerceAtLeast(4.dp)
                        val portTitleMaxY = (totalH - controlsBlockH - miniLyricBlockH - portTitleH - 8.dp).coerceAtLeast(portSegH)
                        val portTitleY = ((totalH - portBottomTotalH + 4.dp).coerceAtLeast(portCoverY + portCoverSize + 8.dp)).coerceAtMost(portTitleMaxY)

                        // ── 3) Interpolated Spatial Coordinates (Portrait <-> Landscape) ──
                        val activeColX = androidx.compose.ui.unit.lerp(0.dp, landColX, orientAnim)
                        val activeColW = androidx.compose.ui.unit.lerp(totalW, landColW, orientAnim)
                        val activeCoverSize = androidx.compose.ui.unit.lerp(portCoverSize, landCoverSize, orientAnim)
                        val activeCoverY = androidx.compose.ui.unit.lerp(portCoverY, landCoverY, orientAnim)
                        val activeCoverCorner = androidx.compose.ui.unit.lerp(24.dp, 18.dp, orientAnim)

                        val activeTitleX = androidx.compose.ui.unit.lerp(portCtrlX, landTitleX, orientAnim)
                        val activeTitleW = androidx.compose.ui.unit.lerp(portCtrlW, landTitleW, orientAnim)
                        val activeTitleY = androidx.compose.ui.unit.lerp(portTitleY, landTitleY, orientAnim)

                        val activeCtrlX = androidx.compose.ui.unit.lerp(portCtrlX, landCtrlX, orientAnim)
                        val activeCtrlW = androidx.compose.ui.unit.lerp(portCtrlW, landCtrlW, orientAnim)

                        val portraitOnlyAlpha = (1f - orientAnim * 1.65f).coerceIn(0f, 1f)
                        val landscapeOnlyAlpha = ((orientAnim - 0.15f) / 0.85f).coerceIn(0f, 1f)

                        // Portrait horizontal swipe gesture (Cover <-> Lyrics)
                        val pageSwipe = Modifier.pointerInput(lrcLines.isNotEmpty(), isLandscape) {
                            if (isLandscape) return@pointerInput
                            var total = 0f
                            detectHorizontalDragGestures(
                                onDragStart = { total = 0f },
                                onDragCancel = { total = 0f },
                                onDragEnd = {
                                    if (kotlin.math.abs(total) > 90f) {
                                        val toLyrics = total < 0f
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

                        // ── A) Portrait Top Segmented Control (fades smoothly out on rotation to landscape) ──
                        if (portraitOnlyAlpha > 0.01f && lrcLines.isNotEmpty() && !isFullscreenLyrics) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(44.dp)
                                    .align(Alignment.TopCenter)
                                    .graphicsLayer { alpha = portraitOnlyAlpha },
                                contentAlignment = Alignment.Center
                            ) {
                                CoverLyricsSegmentedControl(
                                    showLyrics = showLyrics,
                                    onCoverSelect = { showLyrics = false; isFullscreenLyrics = false; lyricsEnteredFromMini = false; queueOpen = false },
                                    onLyricsSelect = { showLyrics = true; isFullscreenLyrics = false; lyricsEnteredFromMini = false; queueOpen = false }
                                )
                            }
                        }

                        // ── B) Landscape No-Lyrics Queue Panel (Right half in "queue" mode; Left column in "full" mode) ──
                        val sideQueuePresence = landscapeOnlyAlpha * ((noLyricsAnim - 0.10f) / 0.90f).coerceIn(0f, 1f)
                        if (sideQueuePresence > 0.01f && showAnySideQueue) {
                            val queueW = if (showQueueSideOnly) queueOnlyRightW else sideLeftW
                            val queueAlign = if (showQueueSideOnly) Alignment.CenterEnd else Alignment.CenterStart
                            val slideSign = if (showQueueSideOnly) 1f else -1f
                            var sideSaveTrigger by remember { mutableIntStateOf(0) }
                            var sideLocateTrigger by remember { mutableIntStateOf(0) }
                            val queueCount = mediaController?.mediaItemCount ?: 0
                            Box(
                                modifier = Modifier
                                    .width(queueW)
                                    .fillMaxHeight(if (showQueueSideOnly) 0.92f else 0.88f)
                                    .align(queueAlign)
                                    .graphicsLayer {
                                        alpha = sideQueuePresence
                                        translationX = slideSign * 22.dp.toPx() * (1f - sideQueuePresence)
                                    }
                            ) {
                                // Flagship translucent borderless editorial queue surface
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .auralisLiquidGlass(shape = RoundedCornerShape(24.dp), tier = AuralisGlassTier.CLEAR)
                                        .padding(horizontal = 12.dp, vertical = 12.dp)
                                ) {
                                    Column(modifier = Modifier.fillMaxSize()) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = stringResource(R.string.queue_panel_title),
                                                    style = MaterialTheme.typography.titleSmall,
                                                    fontWeight = FontWeight.Bold,
                                                    color = Color.White.copy(alpha = 0.96f),
                                                    maxLines = 1
                                                )
                                                if (queueCount > 0) {
                                                    Text(
                                                        text = "$queueCount",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = Color.White.copy(alpha = 0.56f),
                                                        maxLines = 1
                                                    )
                                                }
                                            }
                                            if (queueCount > 0) {
                                                val sideCc = controlColors()
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                ) {
                                                    if ((mediaController?.currentMediaItemIndex ?: -1) >= 0) {
                                                        TipIconButton(
                                                            description = stringResource(R.string.action_locate_current),
                                                            onClick = { sideLocateTrigger++ },
                                                            modifier = Modifier.size(32.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.10f))
                                                        ) {
                                                            Icon(Icons.Filled.MyLocation, stringResource(R.string.action_locate_current), tint = sideCc.content, modifier = Modifier.size(15.dp))
                                                        }
                                                    }
                                                    TipIconButton(
                                                        description = stringResource(R.string.queue_save_as_playlist),
                                                        onClick = { sideSaveTrigger++ },
                                                        modifier = Modifier.size(32.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.10f))
                                                    ) {
                                                        Icon(Icons.Filled.PlaylistAdd, stringResource(R.string.queue_save_as_playlist), tint = sideCc.content, modifier = Modifier.size(16.dp))
                                                    }
                                                }
                                            }
                                        }
                                        Spacer(Modifier.height(8.dp))
                                        HorizontalDivider(thickness = 0.5.dp, color = Color.White.copy(alpha = 0.10f))
                                        Spacer(Modifier.height(6.dp))
                                        QueueContent(
                                            modifier = Modifier.fillMaxWidth().weight(1f),
                                            showHeader = false,
                                            externalSaveTrigger = sideSaveTrigger,
                                            externalLocateTrigger = sideLocateTrigger
                                        )
                                    }
                                }
                            }
                        }

                        // ── C) Landscape No-Lyrics Right Editorial Panel: STRICTLY ONLY when tabletSidePanel == "full" ──
                        if (sideQueuePresence > 0.01f && showFullSides) {
                            Box(
                                modifier = Modifier
                                    .width(sideRightW)
                                    .fillMaxHeight(0.88f)
                                    .align(Alignment.CenterEnd)
                                    .graphicsLayer {
                                        alpha = sideQueuePresence
                                        translationX = 22.dp.toPx() * (1f - sideQueuePresence)
                                    }
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .auralisLiquidGlass(shape = RoundedCornerShape(24.dp), tier = AuralisGlassTier.CLEAR)
                                        .padding(horizontal = 14.dp, vertical = 12.dp)
                                ) {
                                    Column(modifier = Modifier.fillMaxSize()) {
                                        // Flagship pill segmented switcher (Reviews / Similar / Specs)
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            val fsRegionPref = rememberPrefString(prefs, NeteaseMetadataRepository.PREF_METADATA_REGION_MODE, MetadataRegionMode.AUTO.prefValue)
                                            val fsIsGlobal = remember(context, fsRegionPref) { NeteaseMetadataRepository.isGlobalRegion(context) }
                                            Row(
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .clip(CircleShape)
                                                    .background(Color.White.copy(alpha = 0.07f))
                                                    .padding(3.dp),
                                                horizontalArrangement = Arrangement.spacedBy(2.dp)
                                            ) {
                                                listOf(
                                                    0 to stringResource(if (fsIsGlobal) R.string.tab_artist_bio_short else R.string.tab_reviews_short),
                                                    1 to stringResource(R.string.tab_similar_short),
                                                    2 to stringResource(R.string.tab_specs_short)
                                                ).forEach { (idx, label) ->
                                                    val active = sideRightTab == idx
                                                    Box(
                                                        modifier = Modifier
                                                            .weight(1f)
                                                            .clip(CircleShape)
                                                            .background(if (active) Color.White.copy(alpha = 0.18f) else Color.Transparent)
                                                            .clickable(
                                                                interactionSource = remember { MutableInteractionSource() },
                                                                indication = null
                                                            ) { sideRightTab = idx }
                                                            .padding(vertical = 6.dp),
                                                        contentAlignment = Alignment.Center
                                                    ) {
                                                        Text(
                                                            text = label,
                                                            style = MaterialTheme.typography.labelMedium,
                                                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                                            color = Color.White.copy(alpha = if (active) 0.98f else 0.56f),
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                    }
                                                }
                                            }
                                            if (sideRightTab != 2) {
                                                TipIconButton(
                                                    description = stringResource(R.string.action_refresh),
                                                    onClick = { sideRightRefresh++ },
                                                    modifier = Modifier.size(30.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.08f))
                                                ) {
                                                    Icon(
                                                        Icons.Filled.Refresh,
                                                        contentDescription = stringResource(R.string.action_refresh),
                                                        tint = Color.White.copy(alpha = 0.78f),
                                                        modifier = Modifier.size(15.dp)
                                                    )
                                                }
                                            }
                                        }
                                        Spacer(Modifier.height(10.dp))
                                        if (sideRightTab == 2) {
                                            SongInfoBody(
                                                spec = spec,
                                                songMeta = neteaseTrackMeta,
                                                bpm = unifiedBpm,
                                                onWikiTagClick = onWikiTagClick,
                                                modifier = Modifier.fillMaxWidth().weight(1f)
                                            )
                                        } else {
                                            ReviewsAndSimilarContent(
                                                selectedTab = sideRightTab,
                                                audioPath = audioPath,
                                                title = title,
                                                artist = artist,
                                                durationMs = duration,
                                                allSongs = allSongs,
                                                onPlayLocalSong = { matched -> onPlayLocalSong?.invoke(matched) },
                                                onPlayNextSong = onPlayNextSong,
                                                refreshTrigger = sideRightRefresh,
                                                modifier = Modifier.fillMaxWidth().weight(1f)
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // ── D) Landscape Right Lyrics/Queue Pane (fades cleanly when rotating or switching to no-lyrics) ──
                        val landLyricsAlpha = landscapeOnlyAlpha * (1f - noLyricsAnim * 1.45f).coerceIn(0f, 1f)
                        if (landLyricsAlpha > 0.01f) {
                            Box(
                                modifier = Modifier
                                    .width(landLyricsRightW)
                                    .fillMaxHeight()
                                    .align(Alignment.Center)
                                    .padding(bottom = bottomControlsSpace)
                                    .graphicsLayer {
                                        alpha = landLyricsAlpha
                                        translationX = (leftGapPx / 2f) * (1f - fsProgress)
                                        val s = 1f + 0.08f * fsProgress
                                        scaleX = s
                                        scaleY = s
                                    }
                            ) { LyricsOrQueue() }
                        }

                        // ── E) Portrait Lyrics / Queue Overlay Page (when showLyrics or queueOpen in portrait) ──
                        val portraitSecondaryOpen = !isLandscape && (queueOpen || showLyrics || isFullscreenLyrics)
                        val portraitPageAnim by animateFloatAsState(
                            targetValue = if (portraitSecondaryOpen) 1f else 0f,
                            animationSpec = spring(dampingRatio = 0.88f, stiffness = 340f),
                            label = "portraitPageAnim"
                        )
                        if (portraitOnlyAlpha > 0.01f && portraitPageAnim > 0.01f) {
                            val secAlpha = portraitOnlyAlpha * portraitPageAnim
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(top = portSegH, bottom = portBottomTotalH)
                                    .then(pageSwipe)
                                    .graphicsLayer {
                                        alpha = secAlpha
                                        translationX = 36.dp.toPx() * (1f - portraitPageAnim)
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                if (queueOpen) {
                                    QueueCard(Modifier.fillMaxSize().widthIn(max = 560.dp))
                                } else {
                                    Box(modifier = Modifier.fillMaxSize().widthIn(max = 600.dp)) {
                                        LyricsListOrEmpty()
                                    }
                                }
                            }
                        }

                        // ── F) SINGLE PERSISTENT CoverArtView (glides & resizes smoothly across Portrait <-> Landscape & Lyrics <-> No-Lyrics!) ──
                        val coverHiddenForMinimalQueue = isLandscape && tabletNoLyrics && queueOpen && !showAnySideQueue
                        val coverPortraitFade = 1f - portraitPageAnim * portraitOnlyAlpha
                        val coverFsFade = (1f - fsProgress * 1.45f).coerceIn(0f, 1f)
                        val coverVisibilityAlpha = (coverPortraitFade * coverFsFade).coerceIn(0f, 1f)
                        if (coverVisibilityAlpha > 0.01f && !coverHiddenForMinimalQueue) {
                            Box(
                                modifier = Modifier
                                    .offset(x = activeColX, y = activeCoverY)
                                    .graphicsLayer {
                                        alpha = coverVisibilityAlpha
                                        val fsShiftX = -leftGapPx * 0.18f * fsProgress * orientAnim * (1f - noLyricsAnim)
                                        val portShiftX = -36.dp.toPx() * portraitPageAnim * portraitOnlyAlpha
                                        translationX = fsShiftX + portShiftX
                                        val s = 1f - 0.05f * fsProgress * orientAnim
                                        scaleX = s
                                        scaleY = s
                                    }
                            ) {
                                CoverArtView(
                                    imageModifier = Modifier.playerCoverFrame(
                                        size = activeCoverSize,
                                        corner = activeCoverCorner,
                                        glowColor = accentColorAnim.value
                                    ),
                                    transitionLabel = "coverTransitionUnified",
                                    onCoverTap = if (!isLandscape) {
                                        { if (lrcLines.isNotEmpty()) { showLyrics = true; isFullscreenLyrics = false } }
                                    } else null,
                                    viewportWidth = activeColW,
                                    coverSideDp = activeCoverSize
                                )
                            }
                        } else if (coverHiddenForMinimalQueue) {
                            Box(
                                modifier = Modifier
                                    .width(noLyricsColW)
                                    .fillMaxHeight(0.58f)
                                    .align(Alignment.TopCenter)
                                    .padding(top = 8.dp)
                            ) { QueueCard(Modifier.fillMaxSize()) }
                        }

                        // ── G) SINGLE PERSISTENT Title Section (glides smoothly, always zIndex above Controls so wrapped Quality Badge taps NEVER hit seekbar!) ──
                        val titleAlpha = (1f - fsProgress * 1.50f).coerceIn(0f, 1f)
                        if (titleAlpha > 0.01f) {
                            Box(
                                modifier = Modifier
                                    .width(activeTitleW)
                                    .offset(x = activeTitleX, y = activeTitleY)
                                    .zIndex(2f)
                                    .then(pageSwipe)
                                    .graphicsLayer { alpha = titleAlpha }
                            ) {
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    PlayerTitleSection(
                                        title = title,
                                        artist = artist,
                                        spec = spec,
                                        onArtistClick = handleArtistTap,
                                        onSpecClick = { showQualitySheet = true },
                                        compact = orientAnim > 0.5f,
                                        artistsExpanded = artistsExpanded,
                                        onArtistsExpandedChange = { artistsExpanded = it },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .onSizeChanged { sz ->
                                                if (sz.height > 0) {
                                                    val hDp = with(densityPx) { sz.height.toDp() }
                                                    if (kotlin.math.abs((hDp - measuredTitleBlockH).value) > 2f) {
                                                        measuredTitleBlockH = hDp
                                                    }
                                                }
                                            }
                                    )
                                    // Portrait inline mini-lyric ticker (fades out cleanly when rotating to landscape)
                                    if (portraitOnlyAlpha > 0.05f && portraitHasMiniLyric) {
                                        Spacer(Modifier.height(6.dp))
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
                                                .graphicsLayer { alpha = portraitOnlyAlpha }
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
                                                        positionProvider = effectiveLyricPositionMs,
                                                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
                                                        modifier = Modifier.fillMaxWidth()
                                                    )
                                                    if (miniLyricMode == "both" && tr != null) {
                                                        MiniLyricTicker(
                                                            text = tr,
                                                            words = null,
                                                            lineStartMs = line.timeMs,
                                                            lineDurationMs = dur,
                                                            positionProvider = effectiveLyricPositionMs,
                                                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f),
                                                            small = true,
                                                            modifier = Modifier.fillMaxWidth()
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // ── H) SINGLE PERSISTENT Controls Section (glides smoothly between Portrait Bottom & Landscape Right/Center/Left!) ──
                        val ctrlAlpha = (1f - fsProgress * 1.55f).coerceIn(0f, 1f)
                        if (ctrlAlpha > 0.01f) {
                            Box(
                                modifier = Modifier
                                    .width(activeCtrlW)
                                    .align(Alignment.BottomStart)
                                    .offset(x = activeCtrlX)
                                    .graphicsLayer {
                                        alpha = ctrlAlpha
                                        translationY = 28.dp.toPx() * fsProgress
                                    }
                            ) {
                                ControlsSection(isLandscapeLayout = orientAnim > 0.5f)
                            }
                        }
                    }
                }
            }
        }
        }
        } // blur backdrop Box (keep CompositionLocalProvider open so ALL InlineOverlayCards receive live LocalAuralisBackdrop!)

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

        // 倍速调节（与液态玻璃统一材质，50ms 节流发给原生 AudioTrack，松手再落盘，杜绝拖动卡顿与延迟）
        InlineOverlayCard(visible = showSpeedSheet, onDismiss = { showSpeedSheet = false }) {
            var tempSpeed by remember(showSpeedSheet) { mutableFloatStateOf(playbackSpeed) }
            var lastSpeedDispatchMs by remember { mutableLongStateOf(0L) }
            AuralisSheetHeader(
                title = stringResource(R.string.playback_speed_title),
                onClose = { showSpeedSheet = false }
            )
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    stringResource(R.string.current_speed_label, String.format("%.2fx", tempSpeed)),
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold
                )
                AuralisActionButton(
                    text = stringResource(R.string.action_reset_1x),
                    style = AuralisButtonStyle.GHOST,
                    height = 32.dp,
                    contentPadding = PaddingValues(horizontal = 10.dp),
                    onClick = {
                        tempSpeed = 1.0f
                        playbackSpeed = 1.0f
                        pitchSemitones = 0f
                        tuning432Hz = false
                        prefs.edit()
                            .putFloat("playback_speed", 1.0f)
                            .putFloat("pitch_semitones", 0f)
                            .putBoolean("tuning_432hz", false)
                            .apply()
                        val targetPitch = PlaybackPitchHelper.computePlaybackPitch(1.0f, pitchLockEnabled, 0f, false)
                        mediaController?.playbackParameters = PlaybackParameters(1.0f, targetPitch)
                    }
                )
            }
            Spacer(Modifier.height(8.dp))
            val speedSliderLabel = stringResource(R.string.a11y_playback_speed_slider)
            AuralisSlider(
                value = tempSpeed,
                onValueChange = {
                    val snapped = (kotlin.math.round(it * 20f) / 20f).coerceIn(0.5f, 2.0f)
                    tempSpeed = snapped
                    val now = android.os.SystemClock.elapsedRealtime()
                    if (now - lastSpeedDispatchMs >= 45L) {
                        lastSpeedDispatchMs = now
                        val targetPitch = PlaybackPitchHelper.computePlaybackPitch(snapped, pitchLockEnabled, pitchSemitones, tuning432Hz)
                        mediaController?.playbackParameters = PlaybackParameters(snapped, targetPitch)
                    }
                },
                onValueChangeFinished = {
                    playbackSpeed = tempSpeed
                    prefs.edit().putFloat("playback_speed", tempSpeed).apply()
                    val targetPitch = PlaybackPitchHelper.computePlaybackPitch(tempSpeed, pitchLockEnabled, pitchSemitones, tuning432Hz)
                    mediaController?.playbackParameters = PlaybackParameters(tempSpeed, targetPitch)
                },
                valueRange = 0.5f..2.0f,
                modifier = Modifier.semantics {
                    contentDescription = speedSliderLabel
                    stateDescription = String.format("%.2fx", tempSpeed)
                }
            )
            Spacer(Modifier.height(8.dp))
            HorizontalDivider(thickness = 0.5.dp, color = Color.White.copy(alpha = 0.08f))
            Spacer(Modifier.height(8.dp))
            AuralisModalGroup {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.speed_pitch_lock_title), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                        Text(stringResource(R.string.speed_pitch_lock_subtitle), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    AuralisSwitch(
                        checked = pitchLockEnabled,
                        onCheckedChange = { locked ->
                            pitchLockEnabled = locked
                            prefs.edit().putBoolean("pitch_lock_enabled", locked).apply()
                            val targetPitch = PlaybackPitchHelper.computePlaybackPitch(tempSpeed, locked, pitchSemitones, tuning432Hz)
                            mediaController?.playbackParameters = PlaybackParameters(tempSpeed, targetPitch)
                        }
                    )
                }
                HorizontalDivider(modifier = Modifier.padding(horizontal = 12.dp), thickness = 0.5.dp, color = Color.White.copy(alpha = 0.08f))
                Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "${stringResource(R.string.speed_pitch_semitones)}: ${String.format(java.util.Locale.US, "%+.1f st", pitchSemitones)}",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium
                        )
                        AuralisChip(
                            label = stringResource(R.string.speed_tuning_432hz),
                            selected = tuning432Hz,
                            onClick = {
                                tuning432Hz = !tuning432Hz
                                prefs.edit().putBoolean("tuning_432hz", tuning432Hz).apply()
                                val targetPitch = PlaybackPitchHelper.computePlaybackPitch(tempSpeed, pitchLockEnabled, pitchSemitones, tuning432Hz)
                                mediaController?.playbackParameters = PlaybackParameters(tempSpeed, targetPitch)
                            }
                        )
                    }
                    AuralisSlider(
                        value = pitchSemitones,
                        onValueChange = {
                            val snapped = kotlin.math.round(it * 2f) / 2f
                            pitchSemitones = snapped
                            val now = android.os.SystemClock.elapsedRealtime()
                            if (now - lastSpeedDispatchMs >= 45L) {
                                lastSpeedDispatchMs = now
                                val targetPitch = PlaybackPitchHelper.computePlaybackPitch(tempSpeed, pitchLockEnabled, snapped, tuning432Hz)
                                mediaController?.playbackParameters = PlaybackParameters(tempSpeed, targetPitch)
                            }
                        },
                        onValueChangeFinished = {
                            prefs.edit().putFloat("pitch_semitones", pitchSemitones).apply()
                            val targetPitch = PlaybackPitchHelper.computePlaybackPitch(tempSpeed, pitchLockEnabled, pitchSemitones, tuning432Hz)
                            mediaController?.playbackParameters = PlaybackParameters(tempSpeed, targetPitch)
                        },
                        valueRange = -12f..12f
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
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
                    AuralisSlider(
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
                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp), thickness = 0.5.dp, color = Color.White.copy(alpha = 0.08f))
                LyricSwitchRow(stringResource(R.string.lyric_show_translation), showTranslation, enabled = hasLyrics) {
                    showTranslation = it; prefs.edit().putBoolean("bilingual_lyrics_enabled", it).apply()
                }
                LyricSwitchRow(stringResource(R.string.lyric_show_romanization), showRomanization, enabled = hasLyrics) {
                    showRomanization = it; prefs.edit().putBoolean("show_lyric_romanization", it).apply()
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
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(
                            "off" to stringResource(R.string.lyric_blur_off),
                            "next" to stringResource(R.string.lyric_blur_next),
                            "focus" to stringResource(R.string.lyric_blur_focus)
                        ).forEach { (key, label) ->
                            AuralisChip(
                                label = label,
                                selected = lyricsBlurModePref == key,
                                enabled = hasLyrics,
                                onClick = { prefs.edit().putString("lyrics_blur_mode", key).apply() }
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(stringResource(R.string.lyric_mini_mode), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(6.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(
                            "original" to stringResource(R.string.lyric_mini_original),
                            "translation" to stringResource(R.string.lyric_mini_translation),
                            "both" to stringResource(R.string.lyric_mini_both)
                        ).forEach { (key, label) ->
                            AuralisChip(
                                label = label,
                                selected = miniLyricMode == key,
                                enabled = hasLyrics,
                                onClick = { miniLyricMode = key; prefs.edit().putString("mini_lyric_mode", key).apply() }
                            )
                        }
                    }
                }
                HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp), thickness = 0.5.dp, color = Color.White.copy(alpha = 0.08f))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    AuralisActionButton(
                        text = stringResource(R.string.action_select_lyrics),
                        style = AuralisButtonStyle.TONAL,
                        leadingIcon = { Icon(Icons.Default.Search, null, modifier = Modifier.size(16.dp)) },
                        onClick = { showLyricSettings = false; showLyricsSelectorDialog = true }
                    )
                    AuralisActionButton(
                        text = stringResource(R.string.action_import_lrc),
                        style = AuralisButtonStyle.TONAL,
                        leadingIcon = { Icon(Icons.Filled.FileOpen, null, modifier = Modifier.size(16.dp)) },
                        onClick = { showLyricSettings = false; lrcPickerInPlayer.launch("*/*") }
                    )
                    AuralisActionButton(
                        text = stringResource(R.string.action_delete_lyrics_cover),
                        style = AuralisButtonStyle.DESTRUCTIVE,
                        enabled = hasLyrics,
                        leadingIcon = { Icon(Icons.Outlined.DeleteOutline, null, modifier = Modifier.size(16.dp)) },
                        onClick = {
                            showLyricSettings = false
                            if (skipDeleteConfirm) doDeleteLyrics() else showDeleteLyricsConfirm = true
                        }
                    )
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
                AuralisModalGroup(
                    modifier = Modifier.padding(vertical = 4.dp),
                    onClick = {
                        showArtistPickerSheet = false
                        onArtistClick(chosen)
                    }
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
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
        val liveSink by PlaybackService.audioSinkState.collectAsState()
        InlineOverlayCard(visible = showQualitySheet && qualitySpec != null, onDismiss = { showQualitySheet = false }) {
            if (qualitySpec != null) {
                val emeraldLive = Color(0xFF4ADE80)
                val platinum = Color(0xFFD6DFEE)

                Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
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
                    val fmtName = qualitySpec.formatDisplayName
                    QualityDetailRow(stringResource(R.string.detail_format), fmtName)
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

                    val channelStr = if (qualitySpec.isSpatial) qualitySpec.spatialLabel else stringResource(R.string.detail_channels_stereo)
                    val sourceTitle = buildString {
                        append(fmtName)
                        append(" · ${qualitySpec.sampleRate / 1000.0} kHz")
                        if (qualitySpec.bitDepth > 0) append(" · ${qualitySpec.bitDepth}-bit")
                    }
                    val sourceSub = if (qualitySpec.bitRate > 0) {
                        "${qualitySpec.bitRate / 1000} kbps · $channelStr"
                    } else {
                        channelStr
                    }

                    val eqOrXfeedActive = (ParametricEqEngine.enabledState && !ParametricEqEngine.bypassedForDirect) ||
                        (CrossfeedEngine.enabled && !CrossfeedEngine.bypassedForDirect)
                    val pcmPrefKey = remember(showQualitySheet, liveSink) {
                        prefs.getString("pcm_output_precision", "safe16") ?: "safe16"
                    }
                    val engineTitle = when {
                        dsdInfo.active && dsdInfo.isDop -> stringResource(R.string.bitperfect_engine_dop)
                        bpStatus.active -> stringResource(R.string.bitperfect_engine_direct)
                        offloadActive -> stringResource(R.string.bitperfect_engine_offload)
                        liveSink.sampleRate > 0 && liveSink.encodingLabel.isNotBlank() ->
                            "AudioTrack · ${liveSink.sampleRate / 1000.0} kHz · ${liveSink.encodingLabel}"
                        pcmPrefKey == "float32" -> stringResource(R.string.pcm_precision_float32)
                        else -> stringResource(R.string.bitperfect_engine_mixer_int)
                    }
                    val engineSub = when {
                        bpStatus.active -> "${bpStatus.appliedSampleRate / 1000.0} kHz / ${bpStatus.appliedBitDepth}-bit · DSP Bypassed"
                        offloadActive -> if (offloadHwActive) "DSP Offload Active" else "Offload Standby"
                        else -> {
                            val dspText = stringResource(if (eqOrXfeedActive) R.string.bitperfect_dsp_active else R.string.bitperfect_dsp_clean)
                            "$dspText · ${stringResource(R.string.bitperfect_mixer_audioflinger)}"
                        }
                    }

                    val hardwareName = when {
                        bpStatus.active -> "USB DAC · ${bpStatus.deviceName.ifBlank { "USB Audio" }}"
                        else -> qualityRoute.shortLabel(context)
                    }
                    val hardwareSub = when {
                        bpStatus.active && bpStatus.formatMatched -> stringResource(R.string.bitperfect_dac_locked)
                        bpStatus.active -> stringResource(R.string.bitperfect_dac_adaptive)
                        else -> stringResource(R.string.bitperfect_hardware_resampled)
                    }
                    val stageAccent = when {
                        bpStatus.active -> emeraldLive
                        offloadActive -> MaterialTheme.colorScheme.primary
                        else -> platinum
                    }

                    @Composable
                    fun SignalPathStep(
                        tag: String,
                        titleText: String,
                        subText: String,
                        dotColor: Color,
                        showConnector: Boolean
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.width(12.dp).padding(top = 4.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(dotColor)
                                )
                                if (showConnector) {
                                    Box(
                                        modifier = Modifier
                                            .padding(top = 3.dp)
                                            .width(1.5.dp)
                                            .height(30.dp)
                                            .background(dotColor.copy(alpha = 0.28f))
                                    )
                                }
                            }
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(bottom = if (showConnector) 8.dp else 0.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = tag,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = dotColor.copy(alpha = 0.85f),
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                    Text(
                                        text = titleText,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                Spacer(Modifier.height(1.dp))
                                Text(
                                    text = subText,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontSize = 10.5.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = if (bpStatus.active) emeraldLive.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.05f),
                        border = androidx.compose.foundation.BorderStroke(
                            0.8.dp,
                            if (bpStatus.active) emeraldLive.copy(alpha = 0.35f) else Color.White.copy(alpha = 0.12f)
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 13.dp, vertical = 11.dp)
                        ) {
                            SignalPathStep(
                                tag = stringResource(R.string.bitperfect_topology_source),
                                titleText = sourceTitle,
                                subText = sourceSub,
                                dotColor = platinum,
                                showConnector = true
                            )
                            SignalPathStep(
                                tag = stringResource(R.string.bitperfect_topology_engine),
                                titleText = engineTitle,
                                subText = engineSub,
                                dotColor = stageAccent,
                                showConnector = true
                            )
                            SignalPathStep(
                                tag = stringResource(R.string.bitperfect_topology_dac),
                                titleText = hardwareName,
                                subText = hardwareSub,
                                dotColor = if (bpStatus.active) emeraldLive else platinum,
                                showConnector = false
                            )
                        }
                    }

                    if (bpStatus.active && bpStatus.sinkSampleRate > 0) {
                        Spacer(Modifier.height(8.dp))
                        val sinkBits = when (bpStatus.sinkEncoding) {
                            android.media.AudioFormat.ENCODING_PCM_16BIT -> "16-bit PCM"
                            android.media.AudioFormat.ENCODING_PCM_24BIT_PACKED, androidx.media3.common.C.ENCODING_PCM_24BIT -> "24-bit PCM"
                            android.media.AudioFormat.ENCODING_PCM_32BIT, androidx.media3.common.C.ENCODING_PCM_32BIT -> "32-bit PCM"
                            android.media.AudioFormat.ENCODING_PCM_FLOAT -> "32-bit Float"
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

        InlineOverlayCard(
            visible = showReviewsSimilarSheet,
            onDismiss = { showReviewsSimilarSheet = false }
        ) {
            ReviewsAndSimilarSheet(
                audioPath = audioPath,
                title = title,
                artist = artist,
                durationMs = duration,
                allSongs = allSongs,
                onPlayLocalSong = { matched -> onPlayLocalSong?.invoke(matched) },
                onPlayNextSong = onPlayNextSong,
                onClose = { showReviewsSimilarSheet = false }
            )
        }

        InlineOverlayCard(
            visible = showInfoDialog,
            onDismiss = { showInfoDialog = false }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 560.dp)
            ) {
                AuralisSheetHeader(
                    title = stringResource(R.string.song_details_title),
                    onClose = { showInfoDialog = false }
                )
                Spacer(Modifier.height(10.dp))
                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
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
                                val effectiveBpm = neteaseTrackMeta?.bpm?.takeIf { it > 0 }
                                    ?: info.bpm.takeIf { it > 0 }
                                    ?: spectrogramResult?.bpm?.takeIf { it > 0 }
                                    ?: 0
                                DetailRow(
                                    stringResource(R.string.detail_bpm),
                                    if (effectiveBpm > 0) "$effectiveBpm BPM" else stringResource(R.string.detail_bpm_unmeasured)
                                )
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
                            tint = MaterialTheme.colorScheme.primary.ensureReadableOnDark(),
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            stringResource(R.string.acoustic_audit_title),
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                            color = Color.White.copy(alpha = 0.94f)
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
                                Icon(Icons.Default.GraphicEq, null, tint = Color.White.copy(alpha = 0.88f), modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    stringResource(R.string.action_full_track_spectrogram),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color.White.copy(alpha = 0.88f)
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
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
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
                                    if (res.bpm > 0) {
                                        Surface(
                                            shape = RoundedCornerShape(6.dp),
                                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                                        ) {
                                            Text(
                                                text = "${res.bpm} BPM",
                                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                                color = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                            )
                                        }
                                    }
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
                                    color = Color.White.copy(alpha = 0.78f)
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
                val wikiMeta = neteaseTrackMeta
                val wikiEffectiveBpm = wikiMeta?.bpm?.takeIf { it > 0 }
                    ?: songDetailsInfo?.bpm?.takeIf { it > 0 }
                    ?: spectrogramResult?.bpm?.takeIf { it > 0 }
                if ((wikiMeta != null && wikiMeta.hasWikiInfo) || wikiEffectiveBpm != null) {
                    Spacer(Modifier.height(10.dp))
                    AuralisModalGroup {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = stringResource(R.string.netease_wiki_title),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White
                                )
                                if (wikiEffectiveBpm != null) {
                                    val bpmColor = MaterialTheme.colorScheme.primary.ensureReadableOnDark()
                                    Row(
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .background(bpmColor.copy(alpha = 0.14f))
                                            .border(0.5.dp, bpmColor.copy(alpha = 0.36f), CircleShape)
                                            .then(
                                                if (onWikiTagClick != null) Modifier.clickable {
                                                    showInfoDialog = false
                                                    onWikiTagClick(bpmToWikiBucketTag(wikiEffectiveBpm))
                                                } else Modifier
                                            )
                                            .padding(horizontal = 9.dp, vertical = 3.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        Text(
                                            text = "$wikiEffectiveBpm BPM",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = bpmColor
                                        )
                                        if (onWikiTagClick != null) {
                                            Icon(
                                                imageVector = Icons.Default.ChevronRight,
                                                contentDescription = null,
                                                tint = bpmColor,
                                                modifier = Modifier.size(13.dp)
                                            )
                                        }
                                    }
                                }
                            }
                            if (wikiMeta != null && wikiMeta.publishTimeMs > 0L) {
                                val dateStr = remember(wikiMeta.publishTimeMs) {
                                    java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT)
                                        .format(java.util.Date(wikiMeta.publishTimeMs))
                                }
                                Text(
                                    text = "${stringResource(R.string.detail_release_date)}: $dateStr",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color.White.copy(alpha = 0.72f)
                                )
                            }
                            val chips = remember(wikiMeta) {
                                if (wikiMeta == null) emptyList()
                                else (wikiMeta.genres + wikiMeta.moods + wikiMeta.languages + wikiMeta.instruments + listOfNotNull(wikiMeta.era.takeIf { it.isNotBlank() })).distinct()
                            }
                            if (chips.isNotEmpty()) {
                                val chipAccent = MaterialTheme.colorScheme.primary.ensureReadableOnDark()
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    chips.forEach { tag ->
                                        Row(
                                            modifier = Modifier
                                                .clip(CircleShape)
                                                .background(Color.White.copy(alpha = if (onWikiTagClick != null) 0.11f else 0.08f))
                                                .border(
                                                    0.5.dp,
                                                    if (onWikiTagClick != null) chipAccent.copy(alpha = 0.34f) else Color.White.copy(alpha = 0.14f),
                                                    CircleShape
                                                )
                                                .then(
                                                    if (onWikiTagClick != null) Modifier.clickable {
                                                        showInfoDialog = false
                                                        onWikiTagClick(tag)
                                                    } else Modifier
                                                )
                                                .padding(
                                                    start = 9.dp,
                                                    end = if (onWikiTagClick != null) 6.dp else 9.dp,
                                                    top = 4.dp,
                                                    bottom = 4.dp
                                                ),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                                        ) {
                                            Text(tag, style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.92f))
                                            if (onWikiTagClick != null) {
                                                Icon(
                                                    imageVector = Icons.Default.ChevronRight,
                                                    contentDescription = null,
                                                    tint = chipAccent.copy(alpha = 0.85f),
                                                    modifier = Modifier.size(13.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AuralisActionButton(
                        text = stringResource(R.string.action_select_cover),
                        style = AuralisButtonStyle.TONAL,
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 8.dp),
                        onClick = { showInfoDialog = false; showCoverSelectorDialog = true }
                    )
                    if (audioPath.isNotBlank()) {
                        AuralisActionButton(
                            text = stringResource(R.string.action_edit_tags),
                            style = AuralisButtonStyle.TONAL,
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(horizontal = 8.dp),
                            onClick = { showTagEditor = true }
                        )
                    }
                    AuralisActionButton(
                        text = stringResource(R.string.action_close),
                        style = AuralisButtonStyle.PRIMARY,
                        modifier = Modifier.weight(0.9f),
                        contentPadding = PaddingValues(horizontal = 8.dp),
                        onClick = { showInfoDialog = false }
                    )
                }
            }
        }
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
                durationMs = duration,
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
                onOpenEq = { showEqDialog = true },
                showConnectSection = false
            )
        }

        // ── 统一与倍速面板完全一致的底部磨砂玻璃浮层：睡眠定时器 / 三合一 AURALIS 互联中心 ──
        InlineOverlayCard(visible = showSleepTimerSheet, onDismiss = { showSleepTimerSheet = false }) {
            SleepTimerContent(
                sleepTimerSeconds = sleepTimerSeconds,
                onSetSleepTimer = { onSetSleepTimer?.invoke(it) },
                onClose = { showSleepTimerSheet = false },
                showHeader = true
            )
        }

        var shareTargetSong by remember(audioPath) { mutableStateOf<Song?>(null) }
        LaunchedEffect(showConnectHubSheet, audioPath) {
            if (showConnectHubSheet && shareTargetSong?.data != audioPath) {
                shareTargetSong = withContext(Dispatchers.IO) {
                    AppDatabase.getDatabase(context).songDao().getSongByPath(audioPath)
                }
            }
        }
        InlineOverlayCard(
            visible = showConnectHubSheet,
            onDismiss = { showConnectHubSheet = false }
        ) {
            AuralisConnectHubContent(
                currentSong = shareTargetSong,
                initialTab = connectHubInitialTab,
                onDismiss = { showConnectHubSheet = false },
                onOpenNearbyManager = onOpenNearbyDevices
            )
        }

        // ── 删除歌词确认弹窗 ──────────────────────────────────────────────────────
        if (showDeleteLyricsConfirm) {
            var dontAskAgain by remember { mutableStateOf(false) }
            AlertDialog(
                onDismissRequest = { showDeleteLyricsConfirm = false },
                modifier = Modifier.auralisGlassDialogBorder(),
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
                modifier = Modifier.auralisGlassDialogBorder(),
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
                        AuralisTextField(
                            value = lyricsSearchKeyword,
                            onValueChange = { lyricsSearchKeyword = it },
                            placeholder = stringResource(R.string.search_keyword_label),
                            modifier = Modifier.fillMaxWidth(),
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
                            }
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
                                                            val wordOn = prefs.getBoolean("word_lyrics_enabled", true)
                                                            val raw = when (candidate.platform) {
                                                                "网易云" -> (if (wordOn) NeteaseLyricsFetcher.fetchEnhancedLyric(context, candidate.id) else null)
                                                                    ?: NeteaseLyricsFetcher.fetchLyric(context, candidate.id)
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
                                                                OnlineLyricsRepository.updateCacheMemoryAndDisk(audioPath, res, context, markManual = true)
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
                                                                val wordOn = prefs.getBoolean("word_lyrics_enabled", true)
                                                                val raw = when (candidate.platform) {
                                                                    "网易云" -> (if (wordOn) NeteaseLyricsFetcher.fetchEnhancedLyric(context, candidate.id) else null)
                                                                        ?: NeteaseLyricsFetcher.fetchLyric(context, candidate.id)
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
                                                                    OnlineLyricsRepository.updateCacheMemoryAndDisk(audioPath, res, context, markManual = true)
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
                modifier = Modifier.auralisGlassDialogBorder(),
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
                        AuralisTextField(
                            value = coverSearchKeyword,
                            onValueChange = { coverSearchKeyword = it },
                            placeholder = stringResource(R.string.search_keyword_label),
                            modifier = Modifier.fillMaxWidth(),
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
                            }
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
        } // CompositionLocalProvider(LocalAuralisBackdrop) — now wraps ALL InlineOverlayCards & dialogs!
    }
}
