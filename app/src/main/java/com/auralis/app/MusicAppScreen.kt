package com.auralis.app

import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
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
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.CancellationException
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
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items as listItems
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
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
import com.google.gson.Gson
import okhttp3.OkHttpClient
import okhttp3.Request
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
import androidx.compose.material.icons.outlined.DeleteOutline
import com.auralis.app.PlayerStateHolder.dominantColor
import com.auralis.app.ui.theme.AuralisTheme
import kotlin.apply

// 同步弹窗的排序逻辑：委托给 LibrarySorting
private fun sortMissingSongs(list: List<SyncItem>, byDate: Boolean, ascending: Boolean): List<SyncItem> =
    LibrarySorting.sortMissingSongs(list, byDate, ascending)

// ==========================================
@androidx.media3.common.util.UnstableApi
@OptIn(ExperimentalMaterial3Api::class, ExperimentalAnimationApi::class, ExperimentalFoundationApi::class, androidx.compose.animation.ExperimentalSharedTransitionApi::class)
@Composable
fun MusicAppScreen(
    shouldOpenPlayer: MutableState<Boolean>,
    libraryViewModel: LibraryViewModel = androidx.lifecycle.viewmodel.compose.viewModel()
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptics = rememberAuralisHaptics()

    val prefs = remember { context.getSharedPreferences("MusicSyncPrefs", Context.MODE_PRIVATE) }

    val db = remember { AppDatabase.getDatabase(context) }
    val dao = remember { libraryViewModel.songDao }

    val allSongs by libraryViewModel.allSongs.collectAsState()
    val favSongs by libraryViewModel.favSongs.collectAsState()
    val topSongs by libraryViewModel.topSongs.collectAsState()
    val recentSongs by libraryViewModel.recentSongs.collectAsState()
    // 「最近常听」页的排序方式：false = 按播放次数（原本行为），true = 按最近播放时间
    var historySortByRecent by remember { mutableStateOf(false) }
    // 新增：获取所有歌单数据（由 LibraryViewModel 驱动）
    val allPlaylists by libraryViewModel.allPlaylists.collectAsState()
    val allPlaylistRefs by libraryViewModel.allPlaylistRefs.collectAsState()
    var enableReplayGain by remember { mutableStateOf(prefs.getBoolean("enable_replay_gain", false)) }

    // 新增：USB Bit-perfect 与硬件音频卸载开关状态（两者互斥）
    var enableBitPerfect by remember { mutableStateOf(prefs.getBoolean("enable_bit_perfect", false)) }
    var enableOffload by remember { mutableStateOf(!enableBitPerfect && prefs.getBoolean("enable_offload", false)) }
    val serviceBitPerfect by PlaybackService.bitPerfectState.collectAsState()
    val serviceOffload by PlaybackService.offloadState.collectAsState()
    LaunchedEffect(serviceOffload) {
        if (serviceOffload != enableOffload) enableOffload = serviceOffload
    }

    var pcServerIp by remember { mutableStateOf(prefs.getString("server_ip", "192.168.") ?: "192.168.") }
    var savedFolderUriStr by remember { mutableStateOf(prefs.getString("sync_folder", null)) }
    var allowedFolders by remember { mutableStateOf(prefs.getStringSet("allowed_folders", setOf()) ?: setOf()) }

    val activity = LocalActivity.current
    val hasPermission by activity.audioPermissionGranted
    var mediaController by remember { mutableStateOf<MediaController?>(null) }

    var currentTitle by remember { mutableStateOf<String?>(null) }
    // AnimatedContent / AnimatedVisibility 在退场动画期间仍会用【最新】状态重组旧内容；
    // 如果这时 currentTitle 恰好变成 null（切歌/换播放器的瞬间），写 currentTitle!! 就会 NPE 闪退。
    // 所以另存一份"最后一个非空标题"，退场动画里用它兜底。
    var lastShownTitle by remember { mutableStateOf("") }
    LaunchedEffect(currentTitle) { currentTitle?.let { lastShownTitle = it } }
    var currentArtist by remember { mutableStateOf<String?>(null) }
    var isPlaying by remember { mutableStateOf(false) }
    var miniProgress by remember { mutableFloatStateOf(0f) }
    var miniPositionMs by remember { mutableStateOf(0L) }
    var currentArtwork by remember { mutableStateOf<ByteArray?>(null) }

    var showFullScreenPlayer by rememberSaveable { mutableStateOf(false) }
    var currentAudioPath by rememberSaveable { mutableStateOf("") }

    var searchQuery by remember { mutableStateOf("") }
    var repeatMode by remember { mutableIntStateOf(Player.REPEAT_MODE_OFF) }
    var shuffleMode by remember { mutableStateOf(false) }

    var sortType by remember { mutableStateOf(prefs.getString("sort_type", "Name") ?: "Name") }
    var isAscending by remember { mutableStateOf(prefs.getBoolean("is_ascending", true)) }
    var albumSortType by remember { mutableStateOf(prefs.getString("album_sort_type", "Name") ?: "Name") }
    var albumSortAsc by remember { mutableStateOf(prefs.getBoolean("album_sort_asc", true)) }
    var artistSortType by remember { mutableStateOf(prefs.getString("artist_sort_type", "Name") ?: "Name") }
    var artistSortAsc by remember { mutableStateOf(prefs.getBoolean("artist_sort_asc", true)) }
    var playlistSortType by remember { mutableStateOf(prefs.getString("playlist_sort_type", "Date") ?: "Date") }
    var playlistSortAsc by remember { mutableStateOf(prefs.getBoolean("playlist_sort_asc", false)) }
    var albumDetailSortType by remember { mutableStateOf(prefs.getString("album_detail_sort_type", "Track") ?: "Track") }
    var albumDetailSortAsc by remember { mutableStateOf(prefs.getBoolean("album_detail_sort_asc", true)) }
    var artistDetailSortType by remember { mutableStateOf(prefs.getString("artist_detail_sort_type", "Name") ?: "Name") }
    var artistDetailSortAsc by remember { mutableStateOf(prefs.getBoolean("artist_detail_sort_asc", true)) }
    var folderSortType by remember { mutableStateOf(prefs.getString("folder_sort_type", "Name") ?: "Name") }
    var folderSortAsc by remember { mutableStateOf(prefs.getBoolean("folder_sort_asc", true)) }
    var folderDetailSortType by remember { mutableStateOf(prefs.getString("folder_detail_sort_type", "Name") ?: "Name") }
    var folderDetailSortAsc by remember { mutableStateOf(prefs.getBoolean("folder_detail_sort_asc", true)) }
    var playlistDetailSortType by remember { mutableStateOf(prefs.getString("playlist_detail_sort_type", "Name") ?: "Name") }
    var playlistDetailSortAsc by remember { mutableStateOf(prefs.getBoolean("playlist_detail_sort_asc", true)) }
    val syncRestoreEpoch by DriveSyncManager.restoreEpoch.collectAsState()
    LaunchedEffect(syncRestoreEpoch) {
        if (syncRestoreEpoch > 0L) {
            enableReplayGain = prefs.getBoolean("enable_replay_gain", false)
            sortType = prefs.getString("sort_type", "Name") ?: "Name"
            isAscending = prefs.getBoolean("is_ascending", true)
            albumSortType = prefs.getString("album_sort_type", "Name") ?: "Name"
            albumSortAsc = prefs.getBoolean("album_sort_asc", true)
            artistSortType = prefs.getString("artist_sort_type", "Name") ?: "Name"
            artistSortAsc = prefs.getBoolean("artist_sort_asc", true)
            playlistSortType = prefs.getString("playlist_sort_type", "Date") ?: "Date"
            playlistSortAsc = prefs.getBoolean("playlist_sort_asc", false)
            albumDetailSortType = prefs.getString("album_detail_sort_type", "Track") ?: "Track"
            albumDetailSortAsc = prefs.getBoolean("album_detail_sort_asc", true)
            artistDetailSortType = prefs.getString("artist_detail_sort_type", "Name") ?: "Name"
            artistDetailSortAsc = prefs.getBoolean("artist_detail_sort_asc", true)
            folderSortType = prefs.getString("folder_sort_type", "Name") ?: "Name"
            folderSortAsc = prefs.getBoolean("folder_sort_asc", true)
            folderDetailSortType = prefs.getString("folder_detail_sort_type", "Name") ?: "Name"
            folderDetailSortAsc = prefs.getBoolean("folder_detail_sort_asc", true)
            playlistDetailSortType = prefs.getString("playlist_detail_sort_type", "Name") ?: "Name"
            playlistDetailSortAsc = prefs.getBoolean("playlist_detail_sort_asc", true)
        }
    }
    val audioManager = remember { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }

    var sleepTimerSeconds by remember { mutableLongStateOf(0L) }
    var showSleepTimerDialog by remember { mutableStateOf(false) }

    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val mainListState = rememberLazyListState()
    val favListState = rememberLazyListState()
    val albumListState = rememberLazyListState()
    val albumGridState = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
    val artistListState = rememberLazyListState()
    val artistGridState = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
    val folderListState = rememberLazyListState()
    val playlistListState = rememberLazyListState()
    // "全部歌曲"页当前实际显示的列表（已按搜索 / 排序处理），供标签栏单击时定位当前播放歌曲
    var allSongsDisplayed by remember { mutableStateOf<List<Song>>(emptyList()) }
    var hasInitialScrolledToCurrent by rememberSaveable { mutableStateOf(false) }
    var lastSortKey by rememberSaveable { mutableStateOf("${sortType}_${isAscending}") }
    var allowMarquee by remember { mutableStateOf(true) }
    val isScrolling = mainListState.isScrollInProgress || favListState.isScrollInProgress

    LaunchedEffect(isScrolling) {
        if (isScrolling) focusManager.clearFocus()
    }

    var isPcMode by remember { mutableStateOf(PcAudioReceiver.isReceiving) }

    var songToAddToPlaylist by remember { mutableStateOf<Song?>(null) }
    var batchAddTargetSongs by remember { mutableStateOf<List<Song>>(emptyList()) }
    var showNewPlaylistDialog by remember { mutableStateOf(false) }
    var newPlaylistName by remember { mutableStateOf("") }
    var selectedPlaylist by remember { mutableStateOf<Playlist?>(null) }
    var selectedPlaylistId by rememberSaveable { mutableStateOf<Long?>(null) }
    var selectedSmartRuleName by rememberSaveable { mutableStateOf<String?>(null) }
    val selectedSmartRule = selectedSmartRuleName?.let { n -> SmartPlaylistRule.entries.firstOrNull { it.name == n } }
    var selectedWikiTag by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(selectedPlaylist) {
        selectedPlaylistId = selectedPlaylist?.id
        if (selectedPlaylist != null) {
            selectedSmartRuleName = null
            selectedWikiTag = null
        }
    }
    LaunchedEffect(allPlaylists, selectedPlaylistId) {
        val savedId = selectedPlaylistId
        if (savedId != null && selectedPlaylist == null) {
            selectedPlaylist = allPlaylists.firstOrNull { it.id == savedId }
        }
    }
    var playlistToDelete by remember { mutableStateOf<Playlist?>(null) }
    var playlistToRename by remember { mutableStateOf<Playlist?>(null) }
    var renamePlaylistText by remember { mutableStateOf("") }
    var playlistToBatchAdd by remember { mutableStateOf<Playlist?>(null) }
    val config = LocalConfiguration.current
    val density = LocalDensity.current
    var liveWidthDp by remember { mutableStateOf(config.screenWidthDp.dp) }
    var liveHeightDp by remember { mutableStateOf(config.screenHeightDp.dp) }
    val isLandscapeWindow = liveWidthDp > liveHeightDp
    val isCompactPhoneLandscape = isLandscapeWindow && liveHeightDp < 500.dp
    val isWideGrid = liveWidthDp >= 600.dp
    val isWideNav = isLandscapeWindow && liveWidthDp >= 760.dp && !isCompactPhoneLandscape
    val isDualPane = isWideNav
    var selectedAlbumName by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedArtistName by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedFolderPath by rememberSaveable { mutableStateOf<String?>(null) }
    var folderTreeMode by rememberSaveable { mutableStateOf(prefs.getBoolean("folder_tree_mode", true)) }
    var treeBrowsePath by rememberSaveable { mutableStateOf<String?>(null) }
    var songsToShareToNearby by remember { mutableStateOf<List<Song>>(emptyList()) }
    var songToShareCard by remember { mutableStateOf<Song?>(null) }
    var activeQualityFilter by rememberSaveable { mutableStateOf("") }
    var isMultiSelectMode by remember { mutableStateOf(false) }
    var selectedSongPaths by remember { mutableStateOf<Set<String>>(emptySet()) }
    var currentVisibleSelectionList by remember { mutableStateOf<List<Song>>(emptyList()) }
    var showBatchDeleteConfirm by remember { mutableStateOf(false) }
    var miniDragUpFraction by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(isScrolling) {
        if (isScrolling) {
            allowMarquee = false
        } else {
            delay(1500)
            allowMarquee = true
        }
    }

    LaunchedEffect(sleepTimerSeconds) {
        if (sleepTimerSeconds > 0) {
            delay(1000)
            sleepTimerSeconds--
            if (sleepTimerSeconds == 0L) {
                if (prefs.getBoolean("sleep_finish_song", false) && mediaController?.isPlaying == true) {
                    // 时间到了但这首还没唱完：预约"播完当前这首就暂停"，不会把歌截断在半途
                    PlaybackService.pauseAfterCurrentRequested = true
                    Toast.makeText(context, context.getString(R.string.sleep_timer_finish_song_toast), Toast.LENGTH_LONG).show()
                } else {
                    mediaController?.pause()
                    Toast.makeText(context, context.getString(R.string.sleep_timer_paused_toast), Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    LaunchedEffect(sortType, isAscending) {
        prefs.edit().putString("sort_type", sortType).putBoolean("is_ascending", isAscending).apply()
    }

    LaunchedEffect(shouldOpenPlayer.value) {
        if (shouldOpenPlayer.value && currentTitle != null) {
            showFullScreenPlayer = true
            shouldOpenPlayer.value = false
        }
    }

    val openPlayerRequest by PlayerStateHolder.openPlayerRequest.collectAsState()
    LaunchedEffect(openPlayerRequest) {
        if (openPlayerRequest) {
            if (currentTitle != null) showFullScreenPlayer = true
            PlayerStateHolder.consumeOpenPlayerRequest()
        }
    }

    val tabConfig by remember { HomeTabPrefs.observe(context) }.collectAsState()
    val visibleTabIds = tabConfig.visible
    val tabs = visibleTabIds.map { stringResource(it.titleRes) }
    var wideTabIndex by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(visibleTabIds) {
        if (wideTabIndex >= visibleTabIds.size) {
            wideTabIndex = 0
        }
    }
    val pagerState = rememberPagerState(
        initialPage = wideTabIndex.coerceIn(0, (tabs.size - 1).coerceAtLeast(0)),
        pageCount = { tabs.size }
    )
    LaunchedEffect(pagerState.settledPage, visibleTabIds.size) {
        if (pagerState.settledPage in visibleTabIds.indices) {
            wideTabIndex = pagerState.settledPage
        }
    }
    val maxTabIdx = (visibleTabIds.size - 1).coerceAtLeast(0)
    val activeCurrentPage = pagerState.currentPage.coerceIn(0, maxTabIdx)
    val activeTargetPage = pagerState.targetPage.coerceIn(0, maxTabIdx)
    val activeCurrentTabId = visibleTabIds.getOrElse(activeCurrentPage) { HomeTabId.ALL_SONGS }
    val activeTargetTabId = visibleTabIds.getOrElse(activeTargetPage) { HomeTabId.ALL_SONGS }
    var pendingNavigateTabId by remember { mutableStateOf<HomeTabId?>(null) }
    LaunchedEffect(visibleTabIds, pendingNavigateTabId) {
        val targetId = pendingNavigateTabId ?: return@LaunchedEffect
        val resolvedIdx = visibleTabIds.indexOf(targetId)
        if (resolvedIdx >= 0) {
            pendingNavigateTabId = null
            wideTabIndex = resolvedIdx
            if (isWideNav) pagerState.scrollToPage(resolvedIdx)
            else pagerState.animateScrollToPage(resolvedIdx)
        }
    }
    fun navigateToTab(index: Int) {
        focusManager.clearFocus()
        val safeIdx = index.coerceIn(0, (visibleTabIds.size - 1).coerceAtLeast(0))
        wideTabIndex = safeIdx
        scope.launch {
            if (isWideNav) pagerState.scrollToPage(safeIdx)
            else pagerState.animateScrollToPage(safeIdx)
        }
    }
    fun navigateToTabId(tabId: HomeTabId) {
        focusManager.clearFocus()
        val idx = visibleTabIds.indexOf(tabId)
        if (idx >= 0) {
            navigateToTab(idx)
        } else {
            pendingNavigateTabId = tabId
            HomeTabPrefs.setHidden(context, tabId, false)
        }
    }

    val qualityKeywordMap = mapOf(
        "flac" to listOf(".flac"), "wav" to listOf(".wav"), "mp3" to listOf(".mp3"),
        "aac" to listOf(".aac", ".m4a"), "dsf" to listOf(".dsf"), "dff" to listOf(".dff"),
        "lossless" to listOf(".flac", ".wav", ".ape", ".alac"),
        "hires" to listOf(".flac", ".wav"), "hi-res" to listOf(".flac", ".wav"),
        "spatial" to listOf("5.1", "7.1", "atmos", "spatial"),
        "5.1" to listOf("5.1"), "7.1" to listOf("7.1"),
        "atmos" to listOf("atmos"), "hq" to listOf(".mp3"),
        "dsd" to listOf(".dsf", ".dff"),
        "24bit" to listOf("24-bit", "24bit"), "32bit" to listOf("32-bit", "32bit")
    )

    var showSettingsScreen by remember { mutableStateOf(false) }
    var showNearbyScreen by remember { mutableStateOf(false) }
    var showNetworkSourcesScreen by remember { mutableStateOf(false) }
    var showAboutScreen  by remember { mutableStateOf(false) }
    var showHomeTutorial by remember { mutableStateOf(false) }
    var showOutputDeviceSheet by remember { mutableStateOf(false) }
    var showHomeEqDialog by remember { mutableStateOf(false) }
    LaunchedEffect(showSettingsScreen) {
        if (!showSettingsScreen && !prefs.getBoolean("home_tutorial_seen_v1", false)) {
            delay(500)
            showHomeTutorial = true
        }
    }
    var showSelectionDialog by remember { mutableStateOf(false) }
    var showDownloadingDialog by remember { mutableStateOf(false) }
    var missingSongsList by remember { mutableStateOf<List<SyncItem>>(emptyList()) }
    var missingSongsSortByDate by remember { mutableStateOf(true) } // true=按时间（默认），false=按名字
    var missingSongsAscending by remember { mutableStateOf(false) } // false=降序（新→旧 / Z→A，默认），true=升序（旧→新 / A→Z）
    var syncLog by remember { mutableStateOf("") }
    var syncProgress by remember { mutableFloatStateOf(0f) }
    var showDuplicateDialog by remember { mutableStateOf(false) }
    var duplicatesList by remember { mutableStateOf<List<List<Song>>>(emptyList()) }

    var pendingDeleteSong by remember { mutableStateOf<Song?>(null) }
    val deleteLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            pendingDeleteSong?.let { song ->
                scope.launch(Dispatchers.IO) { db.openHelper.writableDatabase.execSQL("DELETE FROM songs WHERE data = ?", arrayOf(song.data)) }
                Toast.makeText(context, context.getString(R.string.delete_authorized_success), Toast.LENGTH_SHORT).show()
                // 加上这行：如果是在查重页面触发了系统授权删除，删完要立刻把这首歌从查重列表里拿掉
                duplicatesList = duplicatesList.map { g -> g.filter { it.id != song.id } }.filter { it.size > 1 }
            }
        }
        pendingDeleteSong = null
    }

    fun buildMediaItemForSong(s: Song): androidx.media3.common.MediaItem {
        val physicalPath = CueSheetParser.sourcePath(s.data)
        val artworkUri = android.net.Uri.parse("auralis://cover?path=" + java.net.URLEncoder.encode(s.data, "UTF-8"))
        val metadata = androidx.media3.common.MediaMetadata.Builder()
            .setTitle(s.title)
            .setArtist(s.artist)
            .setAlbumTitle(s.album)
            .setArtworkUri(artworkUri)
            .build()
        val builder = androidx.media3.common.MediaItem.Builder()
            .setMediaId(s.data)
            .setUri(PlaybackService.toSafePlaybackUri(physicalPath))
            .setMediaMetadata(metadata)
        if (s.cuePath.isNotEmpty() || s.endMs > s.startMs || s.startMs > 0L) {
            val clip = androidx.media3.common.MediaItem.ClippingConfiguration.Builder()
                .setStartPositionMs(s.startMs.coerceAtLeast(0L))
            if (s.endMs > s.startMs) clip.setEndPositionMs(s.endMs)
            builder.setClippingConfiguration(clip.build())
        }
        return builder.build()
    }

    fun isStreamOrContentUri(path: String): Boolean =
        path.startsWith("content://", ignoreCase = true) ||
            path.startsWith("http://", ignoreCase = true) ||
            path.startsWith("https://", ignoreCase = true)

    fun startQueuePlayback(list: List<Song>, shuffle: Boolean) {
        val validSongs = list.filter {
            isStreamOrContentUri(it.data) || java.io.File(CueSheetParser.sourcePath(it.data)).exists()
        }
        if (validSongs.isNotEmpty()) {
            mediaController?.let { controller ->
                val startIndex = if (shuffle) kotlin.random.Random.nextInt(validSongs.size) else 0
                controller.shuffleModeEnabled = shuffle
                controller.setMediaItems(validSongs.map(::buildMediaItemForSong), startIndex, 0L)
                controller.prepare()
                controller.play()
            }
        }
    }

    // 核心重构：将点击播放、插队播放、删除原封不动提取成通用 Lambda，保证在 Pager 中一点代码都不丢失
    val onSongClickAction: (Song, Int, List<Song>) -> Unit = { song, index, currentList ->
        // 1. 核心防御：在播放前检查物理文件是否还存活（content:// 与网络音源 URI 直接放行）
        val isRemoteOrContent = isStreamOrContentUri(song.data)
        val file = if (isRemoteOrContent) null else java.io.File(CueSheetParser.sourcePath(song.data))
        if (file != null && !file.exists()) {
            // 发现幽灵文件！提示用户并自动清理数据库
            android.widget.Toast.makeText(context, context.getString(R.string.file_deleted_externally_cleanup), android.widget.Toast.LENGTH_SHORT).show()
            scope.launch(Dispatchers.IO) {
                // 从总库中删除
                dao.deleteByPath(song.data)
                // 顺手从关联的歌单里也清掉
                dao.deletePlaylistSongsByPath(song.data)
            }
        } else {
            // 2. 文件存在，走正常的播放逻辑
            if (currentAudioPath == song.data) showFullScreenPlayer = true
            else {
                mediaController?.let { controller ->
                    val sameQueue = controller.mediaItemCount == currentList.size &&
                        index in 0 until controller.mediaItemCount &&
                        controller.getMediaItemAt(index).mediaId == song.data &&
                        (currentList.isEmpty() || (
                            controller.getMediaItemAt(0).mediaId == currentList.first().data &&
                                controller.getMediaItemAt(currentList.lastIndex).mediaId == currentList.last().data
                            ))
                    if (sameQueue) {
                        controller.seekToDefaultPosition(index)
                        controller.prepare()
                        controller.play()
                    } else {
                        controller.setMediaItems(currentList.map(::buildMediaItemForSong), index, 0L)
                        controller.prepare()
                        controller.play()
                    }
                }
            }
        }
    }

    val onSongPlayNextAction: (Song) -> Unit = { song ->
        mediaController?.let { controller ->
            val currentIdx = controller.currentMediaItemIndex

            if (currentIdx != androidx.media3.common.C.INDEX_UNSET) {
                val nextIdx = currentIdx + 1

                // 0. 如果这首歌就是当前正在播放的那首，不需要做任何事，避免生成一份重复项
                if (controller.getMediaItemAt(currentIdx).mediaId == song.data) {
                    Toast.makeText(context, context.getString(R.string.already_next_song), Toast.LENGTH_SHORT).show()
                    return@let
                }

                // 1. 检查：如果这首歌已经是紧挨着的下一首了，直接拦截！
                if (nextIdx < controller.mediaItemCount && controller.getMediaItemAt(nextIdx).mediaId == song.data) {
                    Toast.makeText(context, context.getString(R.string.already_next_song), Toast.LENGTH_SHORT).show()
                    return@let // 退出，坚决不重复添加
                }

                // 2. 检查：这首歌是不是已经在队列的其他位置（不管前面还是后面）？
                var existingIndex = -1
                for (i in 0 until controller.mediaItemCount) {
                    if (i == currentIdx) continue
                    if (controller.getMediaItemAt(i).mediaId == song.data) {
                        existingIndex = i
                        break
                    }
                }

                if (existingIndex != -1) {
                    val targetIdx = if (existingIndex < nextIdx) nextIdx - 1 else nextIdx
                    controller.moveMediaItem(existingIndex, targetIdx)
                    Toast.makeText(context, context.getString(R.string.moved_to_play_next), Toast.LENGTH_SHORT).show()
                } else {
                    controller.addMediaItem(nextIdx, buildMediaItemForSong(song))
                    Toast.makeText(context, context.getString(R.string.added_to_play_next), Toast.LENGTH_SHORT).show()
                }
            } else {
                controller.setMediaItem(buildMediaItemForSong(song))
                controller.prepare()
                controller.play()
            }
        }
    }

    val onSongDeleteAction: (Song) -> Unit = { song ->
        try {
            val uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, song.id)
            if (context.contentResolver.delete(uri, null, null) > 0) {
                scope.launch(Dispatchers.IO) { dao.deleteByPath(song.data) }
                Toast.makeText(context, context.getString(R.string.delete_permanent_success), Toast.LENGTH_SHORT).show()
            } else {
                if (File(song.data).delete()) {
                    scope.launch(Dispatchers.IO) { dao.deleteByPath(song.data) }
                    Toast.makeText(context, context.getString(R.string.delete_permanent_success), Toast.LENGTH_SHORT).show()
                } else { Toast.makeText(context, context.getString(R.string.delete_failed_file_locked), Toast.LENGTH_SHORT).show() }
            }
        } catch (e: SecurityException) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, song.id)
                val pendingIntent = MediaStore.createDeleteRequest(context.contentResolver, listOf(uri))
                pendingDeleteSong = song
                deleteLauncher.launch(IntentSenderRequest.Builder(pendingIntent).build())
            } else if (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q) {
                val recoverable = e as? android.app.RecoverableSecurityException
                if (recoverable != null) {
                    pendingDeleteSong = song
                    deleteLauncher.launch(IntentSenderRequest.Builder(recoverable.userAction.actionIntent.intentSender).build())
                } else Toast.makeText(context, context.getString(R.string.delete_restricted), Toast.LENGTH_SHORT).show()
            } else Toast.makeText(context, context.getString(R.string.delete_restricted), Toast.LENGTH_SHORT).show()
        } catch (e: Exception) { Toast.makeText(context, context.getString(R.string.delete_error), Toast.LENGTH_SHORT).show() }
    }

    val fetchSongsList = {
        syncLog = context.getString(R.string.connecting_to_pc)
        showDownloadingDialog = true
        scope.launch {
            try {
                val folderUri = savedFolderUriStr?.let { android.net.Uri.parse(it) }
                missingSongsList = SyncManager.fetchMissingSongs(context, pcServerIp, allSongs, folderUri)
                showDownloadingDialog = false
                if (missingSongsList.isEmpty()) {
                    syncLog = context.getString(R.string.already_up_to_date)
                    showDownloadingDialog = true; delay(2000); showDownloadingDialog = false
                } else showSelectionDialog = true
            } catch (e: Exception) {
                syncLog = context.getString(R.string.connect_failed_check_ip)
                delay(3000); showDownloadingDialog = false
            }
        }
    }

    val folderPickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            savedFolderUriStr = uri.toString()
            prefs.edit().putString("sync_folder", uri.toString()).apply()
            showSettingsScreen = false; fetchSongsList()
        }
    }

    var lrcPickerTargetSong by remember { mutableStateOf<Song?>(null) }
    val singleLrcPickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val target = lrcPickerTargetSong
        lrcPickerTargetSong = null
        if (uri != null && target != null) {
            scope.launch(Dispatchers.IO) {
                try {
                    val physical = CueSheetParser.sourcePath(target.data)
                    val audioFile = File(physical)
                    val destFile = File(audioFile.parent, "${audioFile.nameWithoutExtension}.lrc")
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        destFile.outputStream().use { output -> input.copyTo(output) }
                    }
                    withContext(Dispatchers.Main) {
                        Toast.makeText(context, context.getString(R.string.lyrics_import_success), Toast.LENGTH_SHORT).show()
                    }
                } catch (_: Exception) {}
            }
        }
    }

    val batchLrcPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            scope.launch(Dispatchers.IO) {
                var successCount = 0; var failCount = 0
                uris.forEach { uri ->
                    try {
                        val cursor = context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                        val fileName = cursor?.use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: return@forEach
                        val songName = fileName.substringBeforeLast(".")
                        val matchedSong = allSongs.find {
                            it.title.equals(songName, true) || File(it.data).nameWithoutExtension.equals(songName, true) ||
                                    songName.contains(it.title, true) || it.title.contains(songName, true)
                        }
                        if (matchedSong != null) {
                            val inputStream = context.contentResolver.openInputStream(uri)
                            val destFile = File(File(matchedSong.data).parent, "${File(matchedSong.data).nameWithoutExtension}.lrc")
                            inputStream?.use { input -> destFile.outputStream().use { output -> output.write(input.readBytes()) } }
                            successCount++
                        } else failCount++
                    } catch (e: Exception) { failCount++ }
                }
                withContext(Dispatchers.Main) {
                    Toast.makeText(context, context.getString(R.string.bulk_import_done, successCount, failCount), Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    val importAudioFilesLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            scope.launch {
                val imported = mutableListOf<Song>()
                for (u in uris) {
                    MusicUtils.resolveOrImportExternalUri(context, u, dao, importIntoLibrary = true)?.let { imported.add(it) }
                }
                if (imported.isNotEmpty()) {
                    val first = imported.first()
                    Toast.makeText(context, context.getString(R.string.new_song_auto_imported), Toast.LENGTH_SHORT).show()
                    mediaController?.let { controller ->
                        controller.setMediaItems(imported.map(::buildMediaItemForSong), 0, 0L)
                        controller.prepare()
                        controller.play()
                    }
                    showFullScreenPlayer = true
                } else {
                    Toast.makeText(context, context.getString(R.string.external_open_failed), Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    val pendingOpenUri by PlayerStateHolder.pendingOpenUri.collectAsState()
    LaunchedEffect(pendingOpenUri, mediaController) {
        val uri = pendingOpenUri ?: return@LaunchedEffect
        val controller = mediaController ?: return@LaunchedEffect
        val song = MusicUtils.resolveOrImportExternalUri(context, uri, dao, importIntoLibrary = true)
        PlayerStateHolder.consumeOpenUri()
        if (song != null) {
            controller.setMediaItem(buildMediaItemForSong(song))
            controller.prepare()
            controller.play()
            showFullScreenPlayer = true
        } else {
            Toast.makeText(context, context.getString(R.string.external_open_failed), Toast.LENGTH_SHORT).show()
        }
    }

    LaunchedEffect(hasPermission) {
        if (hasPermission) {
            scope.launch { MusicUtils.syncLocalMusicToDatabase(context, dao, allowedFolders) }
        }
    }

    LaunchedEffect(mediaController, currentAudioPath, currentTitle, isPlaying) {
        val controller = mediaController ?: return@LaunchedEffect
        if (currentTitle == null) return@LaunchedEffect
        fun syncMiniPos() {
            val dur = controller.duration.coerceAtLeast(1L)
            val pos = controller.currentPosition.coerceAtLeast(0L)
            miniProgress = (pos.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
            miniPositionMs = pos
        }
        syncMiniPos()
        while (isActive && isPlaying) {
            delay(400)
            syncMiniPos()
        }
    }

    // ── 一起听：房主广播（仅在开启 Hosting 时才运行协程轮询，附带不可变 streamKey 支持访客跨曲库无损串流） ──
    val isHostingRoom by RoomManager.isHosting.collectAsState()
    LaunchedEffect(mediaController, currentAudioPath, isPlaying, isHostingRoom) {
        if (!isHostingRoom) return@LaunchedEffect
        while (isActive) {
            val controller = mediaController
            if (controller != null && currentAudioPath.isNotEmpty()) {
                val song = allSongs.find { it.data == currentAudioPath }
                val isLocalFile = !currentAudioPath.startsWith("http://") && !currentAudioPath.startsWith("https://")
                val pinnedKey = if (isLocalFile) {
                    withContext(Dispatchers.IO) { AuralisServer.pinRemoteTrack(context, currentAudioPath) }
                } else ""
                val quick = song?.let { AudioCache.quickSpec(it) }
                val memSpec = AudioCache.getFromMemory(currentAudioPath)?.spec
                val remoteMeta = AuralisRemoteStreamRegistry.get(currentAudioPath)
                val titleNow = song?.title ?: currentTitle ?: remoteMeta?.title.orEmpty()
                val artistNow = song?.artist ?: currentArtist ?: remoteMeta?.artist.orEmpty()
                val fileNameNow = song?.let { File(it.data).name }
                    ?: remoteMeta?.fileName?.ifBlank { null }
                    ?: DriveSyncManager.LocalSongResolver.extractFileName(currentAudioPath)
                if (titleNow.isNotBlank() || fileNameNow.isNotBlank()) {
                    RoomManager.updateHostState(
                        RoomManager.RoomState(
                            hostDeviceId = AuralisDeviceId.getId(context),
                            hostDeviceName = AuralisDeviceId.getName(context),
                            filename = fileNameNow,
                            title = titleNow,
                            artist = artistNow,
                            positionMs = controller.currentPosition.coerceAtLeast(0L),
                            durationMs = controller.duration.coerceAtLeast(0L),
                            isPlaying = controller.isPlaying,
                            streamKey = pinnedKey,
                            album = song?.album ?: remoteMeta?.album.orEmpty(),
                            format = if (isLocalFile) File(currentAudioPath).extension.lowercase() else remoteMeta?.format.orEmpty(),
                            sampleRate = memSpec?.sampleRate ?: song?.samplingRate?.takeIf { it > 0 } ?: quick?.sampleRate ?: remoteMeta?.sampleRate ?: 0,
                            bitDepth = memSpec?.bitDepth ?: song?.bitDepth?.takeIf { it > 0 } ?: quick?.bitDepth ?: remoteMeta?.bitDepth ?: 0,
                            bitRate = memSpec?.bitRate ?: quick?.bitRate ?: remoteMeta?.bitRate ?: 0L,
                            channels = memSpec?.channels ?: quick?.channels ?: remoteMeta?.channels ?: 2
                        )
                    )
                }
            }
            delay(1500)
        }
    }

    // ── 一起听：访客端跟播（优先本地无损匹配，本地没有时自动局域网无损串流房主音轨！） ──
    val joinedRoomHost by RoomManager.joinedHost.collectAsState()
    LaunchedEffect(mediaController, joinedRoomHost) {
        val joined = joinedRoomHost ?: return@LaunchedEffect
        var lastSyncedKey = ""
        var missingKey = ""
        var lastSeekAt = 0L
        var missCount = 0
        while (isActive) {
            val controller = mediaController
            if (controller != null) {
                val fetched = withContext(Dispatchers.IO) { fetchRoomState(context, joined) }
                if (fetched == null) {
                    missCount++
                    if (missCount >= 4) {
                        RoomManager.leave()
                        Toast.makeText(context, context.getString(R.string.room_host_closed), Toast.LENGTH_SHORT).show()
                        break
                    }
                } else {
                    missCount = 0
                    val (state, rttMs) = fetched
                    RoomManager.setRemoteState(state)
                    val trackKey = (state.streamKey as String?).orEmpty().ifBlank { state.filename }
                    val estimatedRemotePos = if (state.isPlaying) {
                        (state.positionMs + state.stateAgeMs + (rttMs / 2L)).coerceAtLeast(0L)
                    } else state.positionMs.coerceAtLeast(0L)

                    if (trackKey == missingKey && trackKey.isNotBlank()) {
                        // 无法本地匹配且旧版房主未提供串流 Key
                    } else if (trackKey != lastSyncedKey) {
                        val localSong = allSongs.find { File(CueSheetParser.sourcePath(it.data)).name.equals(state.filename, ignoreCase = true) }
                            ?: allSongs.find {
                                it.title.equals(state.title, ignoreCase = true) &&
                                    it.artist.equals(state.artist, ignoreCase = true)
                            }
                        if (localSong != null) {
                            val index = allSongs.indexOf(localSong)
                            onSongClickAction(localSong, index, allSongs)
                            if (estimatedRemotePos > 1500L) {
                                delay(250)
                                controller.seekTo(estimatedRemotePos)
                            }
                            lastSyncedKey = trackKey
                            missingKey = ""
                            lastSeekAt = android.os.SystemClock.elapsedRealtime()
                        } else {
                            // 本机曲库没有该曲 → 自动通过房主 streamKey 局域网无损串流跟播！
                            val liveHost = NsdHelper.currentDevice(joined.deviceId) ?: joined
                            val bestHost = resolveTransferHosts("", liveHost.host, liveHost.altHosts).firstOrNull().orEmpty()
                            val sKey = (state.streamKey as String?).orEmpty()
                            if (sKey.isNotBlank() && bestHost.isNotBlank() && liveHost.authToken.isNotBlank()) {
                                val streamUrl = NsdHelper.peerUrl(bestHost, liveHost.port, "auralis", "remote", "stream", sKey)
                                    .newBuilder().addQueryParameter("token", liveHost.authToken).build().toString()
                                val coverUrl = NsdHelper.peerUrl(bestHost, liveHost.port, "auralis", "remote", "cover", sKey)
                                    .newBuilder().addQueryParameter("token", liveHost.authToken).build().toString()
                                val okStream = withContext(Dispatchers.IO) {
                                    PlaybackService.instance?.executeRemoteCommand(
                                        RemoteCommandRequest(
                                            action = "handoff",
                                            positionMs = estimatedRemotePos,
                                            fileName = state.filename,
                                            title = state.title,
                                            artist = state.artist,
                                            album = (state.album as String?).orEmpty(),
                                            durationMs = state.durationMs,
                                            streamUrl = streamUrl,
                                            coverUrl = coverUrl,
                                            format = (state.format as String?).orEmpty(),
                                            sampleRate = state.sampleRate,
                                            bitDepth = state.bitDepth,
                                            bitRate = state.bitRate,
                                            channels = state.channels.coerceAtLeast(1)
                                        )
                                    ) == true
                                }
                                if (okStream) {
                                    Toast.makeText(
                                        context,
                                        context.getString(R.string.room_streaming_from_host, liveHost.deviceName),
                                        Toast.LENGTH_SHORT
                                    ).show()
                                    lastSyncedKey = trackKey
                                    missingKey = ""
                                    lastSeekAt = android.os.SystemClock.elapsedRealtime()
                                } else {
                                    if (controller.isPlaying) controller.pause()
                                    Toast.makeText(context, context.getString(R.string.room_song_missing, state.title), Toast.LENGTH_SHORT).show()
                                    missingKey = trackKey
                                    lastSyncedKey = ""
                                }
                            } else {
                                // Cloud 版一起听或房主无串流：本机曲库没有该曲时自动暂停等待，房主切到本机有的下一首时自动续播
                                if (controller.isPlaying) controller.pause()
                                Toast.makeText(context, context.getString(R.string.room_song_missing, state.title), Toast.LENGTH_SHORT).show()
                                missingKey = trackKey
                                lastSyncedKey = ""
                            }
                        }
                    } else {
                        val drift = kotlin.math.abs(controller.currentPosition - estimatedRemotePos)
                        val nowElapsed = android.os.SystemClock.elapsedRealtime()
                        if (drift > 1500L && nowElapsed - lastSeekAt > 2500L) {
                            controller.seekTo(estimatedRemotePos)
                            lastSeekAt = nowElapsed
                        }
                        if (state.isPlaying && !controller.isPlaying) controller.play()
                        if (!state.isPlaying && controller.isPlaying) controller.pause()
                    }
                }
            }
            delay(900)
        }
    }

    // ── ListenBrainz 自动 Scrobble：超过 50% 或 4 分钟时上报单曲听歌记录 ──
    LaunchedEffect(currentAudioPath, isPlaying, allSongs) {
        val song = allSongs.find { it.data == currentAudioPath } ?: return@LaunchedEffect
        if (!ScrobbleManager.isConfigured(context)) return@LaunchedEffect
        val startedAtSec = System.currentTimeMillis() / 1000L
        ScrobbleManager.submitNowPlaying(context, song)
        val thresholdMs = minOf((song.duration / 2L).coerceAtLeast(30_000L), 240_000L)
        var listenedMs = 0L
        while (isActive && currentAudioPath == song.data) {
            delay(1000L)
            if (isPlaying) {
                listenedMs += 1000L
                if (listenedMs >= thresholdMs) {
                    ScrobbleManager.submitListen(context, song, startedAtSec)
                    break
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        val sessionToken = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val controllerFuture = MediaController.Builder(context, sessionToken).buildAsync()

        // 启动 Auralis 局域网服务（先恢复 Listen Along 持久化开关，确保 AuralisServer 立刻上报正确状态）
        withContext(Dispatchers.IO) {
            try { RoomManager.init(context) } catch (e: Exception) {
                android.util.Log.e("MusicApp", "RoomManager 初始化失败: ${e.message}")
            }
            // 三件事分开 try：服务器绑定失败不能连带让"注册 / 扫描"也被跳过
            try { AuralisServer.ensureStarted(context) } catch (e: Exception) {
                android.util.Log.e("MusicApp", "AuralisServer 启动失败: ${e.message}")
            }
            try { NsdHelper.register(context) } catch (e: Exception) {
                android.util.Log.e("MusicApp", "NSD 注册失败: ${e.message}")
            }
            // 应用启动就开始扫描，而不是等打开 NearbyScreen 才扫
            try { NsdHelper.startDiscovery(context) } catch (e: Exception) {
                android.util.Log.e("MusicApp", "NSD 扫描启动失败: ${e.message}")
            }
            try { AuralisCloudRelay.refreshConfig(context) } catch (e: Exception) {
                android.util.Log.e("MusicApp", "CloudRelay 初始化失败: ${e.message}")
            }
        }

        // 同样的思路：历史足迹的数据也趁应用启动、用户还在看首页歌曲列表的时候
        // 就在后台提前查好，不用等用户真的划到那个 tab 才开始查库、转一圈才出内容
        prefetchHistoryIfNeeded(context)

        controllerFuture.addListener({
            val controller = controllerFuture.get()
            mediaController = controller
            repeatMode = controller.repeatMode
            shuffleMode = controller.shuffleModeEnabled

            // ★ Immediately sync current playback state (e.g. after process kill & reopen)
            controller.currentMediaItem?.let { item ->
                currentAudioPath = item.mediaId
                PlayerStateHolder.onTrackChanged(item.mediaId)
            }
            controller.mediaMetadata.let { meta ->
                if (meta.title != null) {
                    currentTitle  = meta.title.toString()
                    currentArtist = meta.artist?.toString()
                    currentArtwork = meta.artworkData
                }
            }
            isPlaying = controller.isPlaying

            controller.addListener(object : Player.Listener {
                override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) {
                    val newTitle = mediaMetadata.title?.toString()
                    if (newTitle == null && controller.mediaItemCount > 0) {
                        // 播放器还有队列，只是这一瞬间元数据是空的（换播放器/切歌过渡）：不要把界面标题清成 null
                        android.util.Log.w("Auralis-UI", "onMediaMetadataChanged: title=null 但队列还有 ${controller.mediaItemCount} 首 (state=${controller.playbackState}, idx=${controller.currentMediaItemIndex})，按过渡状态忽略")
                        return
                    }
                    android.util.Log.d("Auralis-UI", "onMediaMetadataChanged: title=$newTitle items=${controller.mediaItemCount} state=${controller.playbackState} crossfading=${PlaybackService.isCrossfading}")
                    currentTitle   = newTitle
                    currentArtist  = mediaMetadata.artist?.toString()
                    currentArtwork = mediaMetadata.artworkData
                    scope.launch(Dispatchers.IO) {
                        val path = currentAudioPath
                        if (path.isEmpty()) return@launch

                        // 先看存好的主题色：切歌瞬间就能换上，不用等封面解码
                        var bmp: Bitmap? = CoverArtCache.loadBitmapFromDisk(context, path)
                        if (bmp == null && mediaMetadata.artworkData != null) {
                            val bytes = mediaMetadata.artworkData!!
                            val options = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
                            bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                        }

                        if (bmp != null && path == PlayerStateHolder.currentPath) {
                            PlayerStateHolder.updateFromBitmap(bmp, path)
                            AudioCache.putCoverInMemory(path, bmp.asImageBitmap())
                        } else if (bmp == null && path == PlayerStateHolder.currentPath) {
                            // 播放器没给出封面数据（直接点歌、没打开全屏）：自己去读内嵌封面 / 联网，同时更新主题色。
                            // 已经存过主题色的歌在 onTrackChanged 里就换好了，这里只负责补算。
                            CoverArtCache.loadCover(
                                context, path,
                                mediaMetadata.title?.toString().orEmpty(),
                                mediaMetadata.artist?.toString().orEmpty(),
                                updateGlobalTheme = true
                            )
                        }
                    }
                }

                override fun onIsPlayingChanged(playing: Boolean) {
                    val ctrl = mediaController
                    val transientSeekBuffering = !playing && ctrl != null &&
                        ctrl.playWhenReady &&
                        ctrl.playbackState == Player.STATE_BUFFERING
                    if (!playing && (PlaybackService.isCrossfading || transientSeekBuffering)) {
                        // Crossfade 换轨或拖动进度条短暂缓冲期间，绝不把播放键闪变成暂停键
                        scope.launch {
                            delay(280)
                            val latest = mediaController
                            isPlaying = latest?.let {
                                it.isPlaying || (it.playWhenReady && it.playbackState == Player.STATE_BUFFERING)
                            } ?: false
                        }
                    } else {
                        isPlaying = playing
                    }
                }
                override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                    val newPath = mediaItem?.mediaId ?: ""
                    android.util.Log.d("Auralis-UI", "onMediaItemTransition: reason=$reason new=$newPath old=$currentAudioPath crossfading=${PlaybackService.isCrossfading}")
                    // 单曲循环时 ExoPlayer 会以 REASON_REPEAT 触发此回调，但歌曲其实没变：
                    // 此时不要清空颜色/封面/歌词状态，否则界面会变暗。
                    // 必须"原因是 REPEAT 并且歌曲路径也没变"两个条件同时满足才跳过——
                    // 淡入淡出换播放器/真正切到下一首时路径一定会变，永远不会被这里误拦，封面照常刷新。
                    if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT && newPath == currentAudioPath) {
                        return
                    }
                    currentAudioPath = newPath
                    val metaTitle = mediaItem?.mediaMetadata?.title?.toString()?.takeIf { it.isNotBlank() }
                    val metaArtist = mediaItem?.mediaMetadata?.artist?.toString()?.takeIf { it.isNotBlank() }
                    if (metaTitle != null) currentTitle = metaTitle
                    if (metaArtist != null) currentArtist = metaArtist
                    PlayerStateHolder.onTrackChanged(currentAudioPath)

                    // 修复后的 ReplayGain 核心智能调音逻辑（PEQ 挂载时支持 -15..+6 dB 双向增益）
                    scope.launch(Dispatchers.IO) {
                        val path = currentAudioPath
                        val isDsdDopProtected = DsdParser.isDsdPath(path) && (
                            PlaybackService.dsdRenderInfo.value.isDop ||
                                (PlaybackService.bitPerfectState.value && prefs.getString("dsd_output_mode", "auto") != "pcm")
                            )
                        val isDirectOrOffload = PlaybackService.bitPerfectState.value || PlaybackService.offloadState.value
                        if (path.isNotEmpty() && enableReplayGain && !isDsdDopProtected) {
                            val currentSongDb = dao.getSongByPath(path)
                            val rgMode = prefs.getString("replay_gain_mode", "track") ?: "track"
                            var gainDb = when {
                                currentSongDb == null -> 0f
                                rgMode == "album" && currentSongDb.albumReplayGain != 0f -> currentSongDb.albumReplayGain
                                else -> currentSongDb.replayGain
                            }
                            // 没有 ReplayGain 标签的歌：用后台分析估算一个衰减量（分析还没完成时先保持原音量，下次播放生效）
                            if (gainDb == 0f) TailSilence.estimatedGainDb(context, path)?.let { gainDb = it }
                            val usePeqGain = !isDirectOrOffload && ParametricEqEngine.isAttached() && gainDb >= -15f
                            val linearVolume = if (usePeqGain) {
                                1.0f
                            } else {
                                (10.0).pow(gainDb / 20.0).toFloat().coerceIn(0.1f, 1.0f)
                            }

                            withContext(Dispatchers.Main) {
                                val slot = PlaybackService.activePlayerSlot
                                ParametricEqEngine.setReplayGainOffsetDb(
                                    context,
                                    if (usePeqGain) gainDb else 0f,
                                    playerSlot = slot
                                )
                                PlaybackService.setSlotTargetVolume(slot, linearVolume)
                                // 只有在没有进行淡入淡出时，才允许强行干预音量，否则交给渐变动画处理
                                if (!PlaybackService.isCrossfading) {
                                    mediaController?.setVolume(linearVolume)
                                }
                            }
                        } else {
                            withContext(Dispatchers.Main) {
                                val slot = PlaybackService.activePlayerSlot
                                ParametricEqEngine.setReplayGainOffsetDb(context, 0f, playerSlot = slot)
                                PlaybackService.setSlotTargetVolume(slot, 1.0f)
                                if (!PlaybackService.isCrossfading) {
                                    mediaController?.setVolume(1.0f)
                                }
                            }
                        }
                    }
                }
                override fun onRepeatModeChanged(mode: Int) { repeatMode = mode }
                override fun onShuffleModeEnabledChanged(enabled: Boolean) { shuffleMode = enabled }
            })
        }, ContextCompat.getMainExecutor(context))
    }

    val currentSong = remember(currentAudioPath, allSongs) { allSongs.find { it.data == currentAudioPath } }
    val isFavorite = currentSong?.isFavorite == true
    var isCurrentSongCounted by remember { mutableStateOf(false) }

    LaunchedEffect(currentAudioPath) {
        isCurrentSongCounted = false
    }

    // 悬浮歌词 overlay 用：不用打开全屏播放器也要有歌词可显示。
    // 这里只做“本地 .lrc / 内嵌歌词”的轻量解析，在线抓词那套复杂交互还是留在全屏播放器里。
    // 如果全屏播放器后面把在线抓到的词同步过来了（同一个 PlayerStateHolder），会自动覆盖掉这份本地结果。
    LaunchedEffect(currentAudioPath) {
        if (currentAudioPath.isEmpty()) {
            PlayerStateHolder.clearLyrics()
            return@LaunchedEffect
        }
        val path = currentAudioPath
        val localLines = withContext(Dispatchers.IO) { LrcParser.parse(path) }
        if (path == currentAudioPath) { // 切歌太快时防止旧结果覆盖新歌
            PlayerStateHolder.updateLyrics(path, localLines)
        }
    }

    LaunchedEffect(currentAudioPath, isPlaying) {
        val isHttpStream = currentAudioPath.startsWith("http://") || currentAudioPath.startsWith("https://")
        if (isPlaying && currentAudioPath.isNotEmpty() && !isHttpStream && !isCurrentSongCounted) {
            while(isActive) {
                val pos = mediaController?.currentPosition ?: 0L
                if (pos >= 30_000L) {
                    dao.incrementPlayCount(currentAudioPath, System.currentTimeMillis())
                    // 新增历史记录写入，记录下精确听歌时间，方便以后做年度报表
                    dao.insertHistory(PlayHistory(songPath = currentAudioPath, timestamp = System.currentTimeMillis(), durationListened = 30000L))
                    invalidateHistoryCache()
                    isCurrentSongCounted = true
                    break
                }
                delay(1000)
            }
        }
    }

    DisposableEffect(Unit) {
        val receiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(ctx: android.content.Context?, intent: android.content.Intent?) {
                if (intent?.action == "com.auralis.app.SYNC_COMPLETED") {
                    android.util.Log.d("MusicApp", "收到同步完成广播！开始入库...")
                    scope.launch {
                        ctx?.let {
                            // 因为上面已经定义了 dao 和 allowedFolders，这里就不会再报错了！
                            MusicUtils.syncLocalMusicToDatabase(it, dao, allowedFolders)
                            android.widget.Toast.makeText(it, it.getString(R.string.new_song_auto_imported), android.widget.Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
        }

        val filter = android.content.IntentFilter("com.auralis.app.SYNC_COMPLETED")
        // 兼容 Android 14+ 的广播注册安全要求
        androidx.core.content.ContextCompat.registerReceiver(
            context,
            receiver,
            filter,
            androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED
        )

        onDispose {
            // 当离开页面时，销毁监听器，防止内存泄漏
            context.unregisterReceiver(receiver)
        }
    }

    val albumPalette by PlayerStateHolder.albumPalette.collectAsState()
    val miniCover by PlayerStateHolder.coverBitmap.collectAsState()
    val dialogGlassFill = rememberGlassSurfaceStyle(strong = true).fill
    val homeTutorialVisible = showHomeTutorial && !showFullScreenPlayer &&
        !showSettingsScreen && !showNearbyScreen && !showNetworkSourcesScreen && !showAboutScreen
    val hasRootDialog = !showFullScreenPlayer && (
        GlassBackdropTracker.activeDialogCount.intValue > 0 ||
            homeTutorialVisible ||
            showOutputDeviceSheet ||
            showSleepTimerDialog ||
            showHomeEqDialog ||
            songToShareCard != null ||
            songsToShareToNearby.isNotEmpty()
        )
    val dialogBlurRadius by animateFloatAsState(
        targetValue = if (hasRootDialog) 26f else 0f,
        animationSpec = tween(240, easing = FastOutSlowInEasing),
        label = "rootDialogBlur"
    )
    val dialogBackdropScale by animateFloatAsState(
        targetValue = if (hasRootDialog) 0.985f else 1f,
        animationSpec = tween(220, easing = FastOutSlowInEasing),
        label = "rootDialogScale"
    )
    val backdropBlurModifier = Modifier.graphicsLayer {
        scaleX = dialogBackdropScale
        scaleY = dialogBackdropScale
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && dialogBlurRadius > 0.5f) {
            renderEffect = android.graphics.RenderEffect.createBlurEffect(
                dialogBlurRadius, dialogBlurRadius, android.graphics.Shader.TileMode.CLAMP
            ).asComposeRenderEffect()
        }
    }

    // ── Backdrop layer hoisted above SharedTransitionLayout so InlineOverlayCard popups stay razor-sharp ──
    val homeBackdropLayer = androidx.compose.ui.graphics.rememberGraphicsLayer()
    val homeBackdropState = remember(homeBackdropLayer) { AuralisBackdropState(homeBackdropLayer) }
    val settingsBackdropLayer = androidx.compose.ui.graphics.rememberGraphicsLayer()
    val settingsBackdropState = remember(settingsBackdropLayer) { AuralisBackdropState(settingsBackdropLayer) }

    // 封面共享元素：迷你播放器的封面 ↔ 全屏播放器的封面，打开 / 关闭 / 下滑关闭时封面会平滑地飞过去
    SharedTransitionLayout(
        modifier = Modifier
            .fillMaxSize()
            .onGloballyPositioned { coords ->
                val sz = coords.size
                with(density) {
                    val w = sz.width.toDp()
                    val h = sz.height.toDp()
                    if (w > 0.dp && h > 0.dp) {
                        liveWidthDp = w
                        liveHeightDp = h
                    }
                }
            }
            .then(backdropBlurModifier)
    ) {
    val bottomOverlayBar: @Composable () -> Unit = {
        if (isMultiSelectMode) {
                BatchSelectionFloatingBar(
                    visible = true,
                    selectedCount = selectedSongPaths.size,
                    allSelected = currentVisibleSelectionList.isNotEmpty() && selectedSongPaths.containsAll(currentVisibleSelectionList.map { it.data }),
                    onToggleSelectAll = {
                        val visibleSet = currentVisibleSelectionList.map { it.data }.toSet()
                        selectedSongPaths = if (visibleSet.isNotEmpty() && selectedSongPaths.containsAll(visibleSet)) {
                            emptySet()
                        } else {
                            selectedSongPaths + visibleSet
                        }
                    },
                    onAddToPlaylist = {
                        val picked = allSongs.filter { it.data in selectedSongPaths }
                        if (picked.isNotEmpty()) batchAddTargetSongs = picked
                    },
                    onPlayNext = {
                        val orderedSource = if (currentVisibleSelectionList.isNotEmpty()) currentVisibleSelectionList else allSongs
                        val picked = orderedSource.filter { it.data in selectedSongPaths }
                            .ifEmpty { allSongs.filter { it.data in selectedSongPaths } }
                        picked.asReversed().forEach { onSongPlayNextAction(it) }
                        isMultiSelectMode = false
                        selectedSongPaths = emptySet()
                    },
                    onShareNearby = {
                        val orderedSource = if (currentVisibleSelectionList.isNotEmpty()) currentVisibleSelectionList else allSongs
                        val picked = orderedSource.filter { it.data in selectedSongPaths }
                            .ifEmpty { allSongs.filter { it.data in selectedSongPaths } }
                        if (picked.isNotEmpty()) {
                            scope.launch {
                                val liveDevices = NsdHelper.discovered.value
                                if (liveDevices.isEmpty()) {
                                    Toast.makeText(context, context.getString(R.string.no_nearby_devices), Toast.LENGTH_SHORT).show()
                                } else {
                                    songsToShareToNearby = picked
                                }
                            }
                        }
                    },
                    onDelete = {
                        if (selectedSongPaths.isNotEmpty()) showBatchDeleteConfirm = true
                    },
                    onClose = {
                        isMultiSelectMode = false
                        selectedSongPaths = emptySet()
                    }
                )
            } else AnimatedVisibility(
                visible = currentTitle != null && !showFullScreenPlayer,
                enter = slideInVertically(
                    animationSpec = spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessLow),
                    initialOffsetY = { it }
                ) + fadeIn(tween(300)),
                exit = slideOutVertically(targetOffsetY = { it }) + fadeOut(tween(200))
            ) {
                if (currentTitle != null) {
                    Column {
                        // ── 悬浮歌词 overlay：不用打开全屏播放器也能跟着走词 ──
                        val overlayLrcLines by PlayerStateHolder.lrcLines.collectAsState()
                        val overlayLrcPath by PlayerStateHolder.lrcLoadedForPath.collectAsState()
                        var lyricsOverlayDismissedFor by remember { mutableStateOf("") }
                        // 首次进来把 SharedPreferences 里存的值同步进全局 StateFlow（只做一次）
                        LaunchedEffect(Unit) {
                            PlayerStateHolder.setLyricsOverlayEnabled(prefs.getBoolean("lyrics_overlay_enabled", false))
                        }
                        val lyricsOverlayEnabled by PlayerStateHolder.lyricsOverlayEnabled.collectAsState()
                        val showOverlay = lyricsOverlayEnabled &&
                                overlayLrcPath == currentAudioPath &&
                                overlayLrcLines.isNotEmpty() &&
                                lyricsOverlayDismissedFor != currentAudioPath

                        AnimatedVisibility(
                            visible = showOverlay,
                            enter = fadeIn(tween(200)) + slideInVertically(initialOffsetY = { it / 2 }),
                            exit = fadeOut(tween(150))
                        ) {
                            val currentLine = remember(overlayLrcLines, miniPositionMs) {
                                if (overlayLrcLines.isEmpty()) null
                                else overlayLrcLines.lastOrNull { it.timeMs <= miniPositionMs } ?: overlayLrcLines.firstOrNull()
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 4.dp)
                                    .auralisLiquidGlass(shape = RoundedCornerShape(18.dp), tier = AuralisGlassTier.CLEAR)
                                    .clickable { showFullScreenPlayer = true }
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = currentLine?.text?.takeIf { it.isNotBlank() } ?: "♪",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = Color.White.copy(alpha = 0.92f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    IconButton(
                                        onClick = {
                                            // 只是这一首暂时不想看悬浮歌词，不是永久关闭
                                            lyricsOverlayDismissedFor = currentAudioPath
                                        },
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Icon(
                                            Icons.Filled.Close,
                                            stringResource(R.string.hide_lyrics_overlay),
                                            modifier = Modifier.size(16.dp),
                                            tint = Color.White.copy(alpha = 0.72f)
                                        )
                                    }
                                }
                            }
                        }

                        val homeCoverStyle = coverStyleFromKey(rememberPrefString(prefs, "cover_style", "card"))
                        val isVinylCover = homeCoverStyle == CoverStyle.VINYL
                        val miniSharedClip = if (isVinylCover) CircleShape else RoundedCornerShape(if (isCompactPhoneLandscape) 10.dp else 14.dp)
                        var isMiniBarDragging by remember { mutableStateOf(false) }

                        // Pre-warm adjacent prev/next thumbnails so swiping MiniPlayer swaps covers on frame 0
                        LaunchedEffect(currentAudioPath, mediaController, shuffleMode, repeatMode) {
                            val ctrl = mediaController ?: return@LaunchedEffect
                            val count = ctrl.mediaItemCount
                            if (count <= 0) return@LaunchedEffect
                            val prevIdx = ctrl.previousMediaItemIndex
                            val nextIdx = ctrl.nextMediaItemIndex
                            val prevP = if (prevIdx in 0 until count) ctrl.getMediaItemAt(prevIdx).mediaId else null
                            val nextP = if (nextIdx in 0 until count) ctrl.getMediaItemAt(nextIdx).mediaId else null
                            withContext(Dispatchers.IO) {
                                if (!prevP.isNullOrBlank()) CoverArtCache.loadFastPreview(context, prevP)
                                if (!nextP.isNullOrBlank()) CoverArtCache.loadFastPreview(context, nextP)
                            }
                        }

                        // Detach sharedElement/sharedBounds COMPLETELY during horizontal/vertical MiniPlayer drag so
                        // Compose 1.7 ApproachLayoutModifierNode can NEVER pin the cover at its pre-drag Lookahead coords!
                        val directCoverBoundsTransform = BoundsTransform { _, _ ->
                            spring(dampingRatio = 0.90f, stiffness = 580f)
                        }
                        val miniSharedMod = when {
                            isMiniBarDragging -> Modifier
                            isVinylCover -> Modifier.sharedBounds(
                                sharedContentState = rememberSharedContentState(key = "playerCover"),
                                animatedVisibilityScope = this@AnimatedVisibility,
                                enter = fadeIn(tween(180)),
                                exit = fadeOut(tween(150)),
                                boundsTransform = directCoverBoundsTransform,
                                resizeMode = SharedTransitionScope.ResizeMode.ScaleToBounds(ContentScale.Crop, Alignment.Center),
                                clipInOverlayDuringTransition = OverlayClip(miniSharedClip)
                            )
                            else -> Modifier.sharedElement(
                                rememberSharedContentState(key = "playerCover"),
                                animatedVisibilityScope = this@AnimatedVisibility,
                                boundsTransform = directCoverBoundsTransform,
                                clipInOverlayDuringTransition = OverlayClip(miniSharedClip)
                            )
                        }

                        val expandFullScreenPlayer: () -> Unit = {
                            haptics.tap()
                            if (isMiniBarDragging) {
                                // Re-attach sharedElement/sharedBounds while MiniPlayer is still mounted,
                                // wait 2 frames so SharedTransitionScope measures & commits live source bounds,
                                // THEN flip showFullScreenPlayer = true so swipe-up gets the exact same cover morph as tap!
                                isMiniBarDragging = false
                                scope.launch {
                                    androidx.compose.runtime.withFrameNanos { }
                                    androidx.compose.runtime.withFrameNanos { }
                                    showFullScreenPlayer = true
                                    miniDragUpFraction = 0f
                                }
                            } else {
                                showFullScreenPlayer = true
                                miniDragUpFraction = 0f
                            }
                        }

                        PremiumMiniPlayerBar(
                            title = currentTitle ?: lastShownTitle,
                            artist = currentArtist ?: stringResource(R.string.unknown_artist),
                            isPlaying = isPlaying,
                            coverBitmap = miniCover,
                            audioPath = currentAudioPath,
                            progress = miniProgress,
                            onPreviousClick = {
                                haptics.tap()
                                // 用 seekToPrevious()（而不是手动 currentMediaItemIndex - 1）
                                // 是因为后者只会按“原始列表顺序”回退一格，
                                // 开启随机播放(shuffle)时这跟“真正的上一首”完全对不上，
                                // 表现就跟乱跳到别的歌一样。seekToPrevious() 会自动尊重 shuffle 顺序。
                                mediaController?.seekToPrevious()
                            },
                            onPlayPauseClick = { haptics.tap(); if (isPlaying) mediaController?.pause() else mediaController?.play() },
                            onNextClick = { haptics.tap(); mediaController?.seekToNext() },
                            onBarClick = expandFullScreenPlayer,
                            onDragUpProgress = { miniDragUpFraction = it },
                            onDraggingChange = { isMiniBarDragging = it },
                            compact = isCompactPhoneLandscape,
                            isVinyl = isVinylCover,
                            coverModifier = miniSharedMod
                        )
                    }
                }
            }
    }

    // ── Scaffold 移到最外层，底部悬浮 Liquid Glass 迷你播放器实时折射穿透背后列表 ──
    Scaffold(
        containerColor = Color.Transparent,
        contentWindowInsets = WindowInsets(0, 0, 0, 0)
    ) { paddingValues ->
        var searchFieldBounds by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
        var rootCoords by remember { mutableStateOf<androidx.compose.ui.layout.LayoutCoordinates?>(null) }
        LaunchedEffect(activeCurrentPage) {
            focusManager.clearFocus()
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .onGloballyPositioned { rootCoords = it }
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        var downPos: androidx.compose.ui.geometry.Offset? = null
                        var pendingOutsideClear = false
                        var clearedOnDrag = false
                        while (true) {
                            // Never clear focus on DOWN: dismissing IME mid-tap shifts layout before UP and breaks button hitboxes!
                            // Only clear focus on drag beyond touchSlop (scrolling list) OR on UP in Final pass (after clickable onClick already fired).
                            val event = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Final)
                            val down = event.changes.firstOrNull { it.changedToDownIgnoreConsumed() }
                            if (down != null) {
                                downPos = down.position
                                val rootPos = rootCoords?.localToRoot(down.position)
                                val rect = searchFieldBounds
                                pendingOutsideClear = rootPos != null && (rect == null || !rect.contains(rootPos))
                                clearedOnDrag = false
                            }
                            if (pendingOutsideClear && !clearedOnDrag && downPos != null) {
                                val moved = event.changes.any {
                                    it.pressed && (it.position - downPos!!).getDistance() > viewConfiguration.touchSlop
                                }
                                if (moved) {
                                    clearedOnDrag = true
                                    focusManager.clearFocus()
                                }
                            }
                            if (event.changes.any { it.changedToUpIgnoreConsumed() } && event.changes.none { it.pressed }) {
                                if (pendingOutsideClear && !clearedOnDrag) {
                                    focusManager.clearFocus()
                                }
                                downPos = null
                                pendingOutsideClear = false
                                clearedOnDrag = false
                            }
                        }
                    }
                }
        ) {
            Box(modifier = Modifier.fillMaxSize().auralisBackdropSource(homeBackdropState)) {
            HomeAmbientBackground(palette = albumPalette)
            Row(modifier = Modifier.fillMaxSize().graphicsLayer {
                if (miniDragUpFraction > 0.01f) {
                    val s = 1f - miniDragUpFraction * 0.025f
                    scaleX = s
                    scaleY = s
                }
            }) {
                AnimatedVisibility(
                    visible = isWideNav,
                    enter = expandHorizontally(tween(280, easing = FastOutSlowInEasing)) + fadeIn(tween(240)),
                    exit = shrinkHorizontally(tween(220, easing = FastOutSlowInEasing)) + fadeOut(tween(160))
                ) {
                    HomeNavigationRail(
                        tabs = tabs,
                        tabIds = visibleTabIds,
                        selectedIndex = activeCurrentPage,
                        totalSongs = allSongs.size,
                        onDeviceClick = { showOutputDeviceSheet = true },
                        onTabSelected = { index ->
                            if (visibleTabIds.getOrNull(index) == HomeTabId.ALL_SONGS && activeCurrentTabId == HomeTabId.ALL_SONGS) {
                                focusManager.clearFocus()
                                val target = allSongsDisplayed.indexOfFirst { it.data == currentAudioPath }
                                if (target >= 0) scope.launch { mainListState.smoothJumpTo(maxOf(0, target - 2)) }
                                else scope.launch { mainListState.smoothJumpTo(0) }
                            } else {
                                navigateToTab(index)
                            }
                        },
                        onTabDoubleTap = { index ->
                            if (visibleTabIds.getOrNull(index) == HomeTabId.ALL_SONGS) {
                                focusManager.clearFocus()
                                scope.launch { mainListState.smoothJumpTo(0) }
                            }
                        }
                    )
                }
                Column(modifier = Modifier.weight(1f).fillMaxHeight()) {

                AnimatedVisibility(visible = sleepTimerSeconds > 0) {
                    SleepTimerBanner(
                        secondsRemaining = sleepTimerSeconds,
                        onCancel = { sleepTimerSeconds = 0L }
                    )
                }

                val songSortOptions = listOf(
                    "Name" to stringResource(R.string.sort_by_name),
                    "Artist" to stringResource(R.string.sort_by_artist),
                    "Album" to stringResource(R.string.sort_by_album),
                    "Date" to stringResource(R.string.sort_by_date),
                    "Duration" to stringResource(R.string.sort_by_duration),
                    "Quality" to stringResource(R.string.sort_by_quality),
                    "PlayCount" to stringResource(R.string.sort_by_play_count),
                    "Recent" to stringResource(R.string.sort_by_recent),
                    "Size" to stringResource(R.string.sort_by_size)
                )
                val albumSortOptions = listOf(
                    "Name" to stringResource(R.string.sort_by_album),
                    "Artist" to stringResource(R.string.sort_by_artist),
                    "Count" to stringResource(R.string.sort_by_song_count),
                    "Date" to stringResource(R.string.sort_by_date)
                )
                val artistSortOptions = listOf(
                    "Name" to stringResource(R.string.sort_by_artist),
                    "Count" to stringResource(R.string.sort_by_song_count),
                    "Albums" to stringResource(R.string.sort_by_album_count)
                )
                val playlistSortOptions = listOf(
                    "Name" to stringResource(R.string.sort_by_name),
                    "Date" to stringResource(R.string.sort_by_date),
                    "Count" to stringResource(R.string.sort_by_song_count)
                )
                val albumDetailSortOptions = listOf(
                    "Track" to stringResource(R.string.sort_by_track),
                    "Name" to stringResource(R.string.sort_by_name),
                    "Duration" to stringResource(R.string.sort_by_duration),
                    "Quality" to stringResource(R.string.sort_by_quality),
                    "PlayCount" to stringResource(R.string.sort_by_play_count),
                    "Date" to stringResource(R.string.sort_by_date),
                    "Size" to stringResource(R.string.sort_by_size)
                )
                val artistDetailSortOptions = listOf(
                    "Name" to stringResource(R.string.sort_by_name),
                    "Album" to stringResource(R.string.sort_by_album),
                    "Duration" to stringResource(R.string.sort_by_duration),
                    "Quality" to stringResource(R.string.sort_by_quality),
                    "PlayCount" to stringResource(R.string.sort_by_play_count),
                    "Date" to stringResource(R.string.sort_by_date),
                    "Size" to stringResource(R.string.sort_by_size)
                )
                val folderSortOptions = listOf(
                    "Name" to stringResource(R.string.sort_by_name),
                    "Count" to stringResource(R.string.sort_by_song_count),
                    "Date" to stringResource(R.string.sort_by_date)
                )
                val activeTab = activeTargetTabId
                val inSubView = !isDualPane && when (activeTab) {
                    HomeTabId.ALBUMS -> selectedAlbumName != null
                    HomeTabId.ARTISTS -> selectedArtistName != null
                    HomeTabId.FOLDERS -> selectedFolderPath != null
                    HomeTabId.PLAYLISTS -> selectedPlaylist != null || selectedSmartRule != null || selectedWikiTag != null
                    else -> false
                }
                // 平板双栏的集合类 Tab（专辑/歌手/文件夹/歌单）右侧已有详情排序，顶部避免与详情排序双图标叠罗汉
                val isDualPaneMasterTab = isDualPane && activeTab in listOf(
                    HomeTabId.ALBUMS, HomeTabId.ARTISTS, HomeTabId.FOLDERS, HomeTabId.PLAYLISTS
                )
                val showHeaderSort = activeTab in listOf(
                    HomeTabId.ALL_SONGS,
                    HomeTabId.FAVORITES,
                    HomeTabId.ALBUMS,
                    HomeTabId.ARTISTS,
                    HomeTabId.FOLDERS,
                    HomeTabId.PLAYLISTS
                ) && !inSubView && !isDualPaneMasterTab
                val showHomePcSync = rememberPrefBoolean(prefs, "show_home_pc_sync_button", false)
                val pcSyncReady = SyncManager.isValidPcSyncTarget(pcServerIp) && !savedFolderUriStr.isNullOrBlank()
                val (activeSortType, activeSortAsc, activeSortOptions) = when (activeTab) {
                    HomeTabId.ALBUMS -> Triple(albumSortType, albumSortAsc, albumSortOptions)
                    HomeTabId.ARTISTS -> Triple(artistSortType, artistSortAsc, artistSortOptions)
                    HomeTabId.FOLDERS -> Triple(folderSortType, folderSortAsc, folderSortOptions)
                    HomeTabId.PLAYLISTS -> Triple(playlistSortType, playlistSortAsc, playlistSortOptions)
                    else -> Triple(sortType, isAscending, songSortOptions)
                }
                var availableQualityLevels by remember { mutableStateOf<List<AudioLevel>>(AudioLevel.entries.reversed()) }
                LaunchedEffect(allSongs) {
                    availableQualityLevels = withContext(Dispatchers.Default) {
                        val present = allSongs.asSequence().map { AudioCache.quickSpec(it).level }.toSet()
                        AudioLevel.entries.reversed().filter { it in present }
                    }
                }
                var allSongsProcessed by remember { mutableStateOf(sortSongsList(allSongs, sortType, isAscending)) }
                var favSongsProcessed by remember { mutableStateOf(sortSongsList(favSongs, sortType, isAscending)) }
                var lyricSearchHits by remember { mutableStateOf<Map<String, LyricSearchHit>>(emptyMap()) }
                LaunchedEffect(allSongs) {
                    if (allSongs.isNotEmpty()) {
                        LyricsSearchIndex.ensureIndexed(context, allSongs)
                    }
                }
                LaunchedEffect(searchQuery, allSongs) {
                    val trimmed = searchQuery.trim()
                    if (trimmed.length < 2) {
                        lyricSearchHits = emptyMap()
                        return@LaunchedEffect
                    }
                    // 1) Instant offline local lyric search
                    val localHits = withContext(Dispatchers.Default) {
                        LyricsSearchIndex.searchLocal(trimmed)
                    }
                    lyricSearchHits = localHits

                    // 2) Online fallback via NetEase type=1006 (matches songs even if never played/cached!)
                    val onlineOn = prefs.getBoolean("enable_online_lyrics", true)
                    if (onlineOn && trimmed.length >= 3 && allSongs.isNotEmpty()) {
                        delay(450)
                        val onlineResults = withContext(Dispatchers.IO) {
                            NeteaseLyricsFetcher.searchByLyrics(context, trimmed, limit = 15)
                        }
                        if (onlineResults.isNotEmpty()) {
                            val merged = LinkedHashMap<String, LyricSearchHit>(localHits)
                            for (res in onlineResults) {
                                val sim = NeteaseSimilarSong(
                                    songId = res.songId,
                                    title = res.title,
                                    artist = res.artist,
                                    album = res.album,
                                    durationMs = res.durationMs
                                )
                                val matched = NeteaseMetadataRepository.findLocalMatch(allSongs, sim) ?: continue
                                if (matched.data !in merged) {
                                    merged[matched.data] = LyricSearchHit(
                                        matchedLine = res.lyricSnippet.ifBlank { trimmed },
                                        timeMs = 0L,
                                        fromOnline = true
                                    )
                                }
                            }
                            lyricSearchHits = merged
                        }
                    }
                }
                LaunchedEffect(allSongs, favSongs, searchQuery, lyricSearchHits, activeQualityFilter, sortType, isAscending) {
                    val (sortedAll, sortedFav) = withContext(Dispatchers.Default) {
                        val lowerQuery = searchQuery.lowercase().trim()
                        val qFilter = activeQualityFilter.trim()
                        val targetLevel = AudioLevel.entries.firstOrNull { it.name.equals(qFilter, ignoreCase = true) }
                        fun filterAndSort(src: List<Song>): List<Song> {
                            val byQuality = if (targetLevel == null) src else src.filter {
                                AudioCache.quickSpec(it).level == targetLevel
                            }
                            val filtered = if (lowerQuery.isEmpty()) byQuality else {
                                val extraKeywords = qualityKeywordMap[lowerQuery] ?: listOf(lowerQuery)
                                byQuality.filter { song ->
                                    song.title.contains(lowerQuery, true) ||
                                        song.artist.contains(lowerQuery, true) ||
                                        song.album.contains(lowerQuery, true) ||
                                        song.data in lyricSearchHits ||
                                        (lowerQuery == "24-bit" && song.bitDepth >= 24) ||
                                        (lowerQuery == "hi-res" && (song.bitDepth >= 24 || song.samplingRate > 48000)) ||
                                        extraKeywords.any { kw -> song.data.lowercase().contains(kw) }
                                }
                            }
                            return sortSongsList(filtered, sortType, isAscending)
                        }
                        filterAndSort(allSongs) to filterAndSort(favSongs)
                    }
                    allSongsProcessed = sortedAll
                    allSongsDisplayed = sortedAll
                    favSongsProcessed = sortedFav
                }

                val activeTabTitle = stringResource(activeTab.titleRes)
                val dynamicHeaderCount = when (activeTab) {
                    HomeTabId.ALL_SONGS -> allSongsProcessed.size
                    HomeTabId.FAVORITES -> favSongsProcessed.size
                    HomeTabId.PLAYLISTS -> allPlaylists.size
                    else -> allSongs.size
                }
                val dynamicCountLabel = when (activeTab) {
                    HomeTabId.PLAYLISTS -> pluralStringResource(R.plurals.playlist_count_plural, allPlaylists.size, allPlaylists.size)
                    else -> "$dynamicHeaderCount ${pluralStringResource(R.plurals.tracks_unit_plural, dynamicHeaderCount)}"
                }
                HomeHeader(
                    totalSongs    = dynamicHeaderCount,
                    sectionTitle  = activeTabTitle,
                    countLabel    = dynamicCountLabel,
                    searchQuery   = searchQuery,
                    onSearchChange = { searchQuery = it },
                    sortType      = activeSortType,
                    isAscending   = activeSortAsc,
                    sortOptions   = activeSortOptions,
                    showSortButton = showHeaderSort,
                    showSyncButton = showHomePcSync && pcSyncReady,
                    showSearchBar = activeTab != HomeTabId.RECENT && activeTab != HomeTabId.HISTORY,
                    showQualityChips = activeTab == HomeTabId.ALL_SONGS || activeTab == HomeTabId.FAVORITES,
                    activeQualityFilter = activeQualityFilter,
                    onQualityFilterChange = { activeQualityFilter = it },
                    availableQualityLevels = availableQualityLevels,
                    onSearchFieldBounds = { searchFieldBounds = it },
                    compactSidebarLayout = isWideNav || isCompactPhoneLandscape,
                    showCompactDevicePill = isCompactPhoneLandscape && !isWideNav,
                    onDeviceClick = { showOutputDeviceSheet = true },
                    onSortChange  = { type, asc ->
                        when (activeTab) {
                            HomeTabId.ALBUMS -> {
                                albumSortType = type; albumSortAsc = asc
                                prefs.edit().putString("album_sort_type", type).putBoolean("album_sort_asc", asc).apply()
                            }
                            HomeTabId.ARTISTS -> {
                                artistSortType = type; artistSortAsc = asc
                                prefs.edit().putString("artist_sort_type", type).putBoolean("artist_sort_asc", asc).apply()
                            }
                            HomeTabId.FOLDERS -> {
                                folderSortType = type; folderSortAsc = asc
                                prefs.edit().putString("folder_sort_type", type).putBoolean("folder_sort_asc", asc).apply()
                            }
                            HomeTabId.PLAYLISTS -> {
                                playlistSortType = type; playlistSortAsc = asc
                                prefs.edit().putString("playlist_sort_type", type).putBoolean("playlist_sort_asc", asc).apply()
                            }
                            else -> {
                                sortType = type; isAscending = asc
                                prefs.edit().putString("sort_type", type).putBoolean("is_ascending", asc).apply()
                            }
                        }
                    },
                    onSettingsClick = { showSettingsScreen = true },
                    onSyncClick = {
                        if (pcServerIp.endsWith(".") || savedFolderUriStr == null)
                            showSettingsScreen = true
                        else
                            fetchSongsList()
                    }
                )

                AnimatedVisibility(
                    visible = !isWideNav,
                    enter = expandVertically(tween(260, easing = FastOutSlowInEasing)) + fadeIn(tween(220)),
                    exit = shrinkVertically(tween(200, easing = FastOutSlowInEasing)) + fadeOut(tween(160))
                ) {
                    val tabCountBadge = when (activeTab) {
                        HomeTabId.ALL_SONGS -> "${allSongsProcessed.size}"
                        HomeTabId.FAVORITES -> "${favSongsProcessed.size}"
                        HomeTabId.PLAYLISTS -> "${allPlaylists.size}"
                        else -> ""
                    }
                    PremiumTabBar(
                        tabs = tabs,
                        selectedIndex = activeCurrentPage,
                        activeCountBadge = tabCountBadge,
                        onTabSelected = { index ->
                            if (visibleTabIds.getOrNull(index) == HomeTabId.ALL_SONGS && activeCurrentTabId == HomeTabId.ALL_SONGS) {
                                focusManager.clearFocus()
                                // 已经在"全部歌曲"页再点一次：回到当前播放的那首歌
                                val target = allSongsDisplayed.indexOfFirst { it.data == currentAudioPath }
                                if (target >= 0) scope.launch { mainListState.smoothJumpTo(maxOf(0, target - 2)) }
                                else scope.launch { mainListState.smoothJumpTo(0) }
                            } else {
                                navigateToTab(index)
                            }
                        },
                        // 双击：回到最上面
                        onTabDoubleTap = { index ->
                            if (visibleTabIds.getOrNull(index) == HomeTabId.ALL_SONGS) {
                                scope.launch { mainListState.smoothJumpTo(0) }
                            }
                        }
                    )
                }

                if (!hasPermission) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.padding(24.dp)
                        ) {
                            EmptyStateView(
                                icon = Icons.Filled.LibraryMusic,
                                title = stringResource(R.string.need_music_access_title),
                                subtitle = stringResource(R.string.need_music_access_subtitle)
                            )
                            Spacer(Modifier.height(20.dp))
                            Button(onClick = { activity.requestRuntimePermissions() }) {
                                Icon(Icons.Filled.Security, null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(stringResource(R.string.action_grant_permission))
                            }
                        }
                    }
                } else {
                    // 预计算 Albums / Artists / Folders 分组数据（避免横屏切换 Tab 时先滑入空列表再硬跳）
                    val hoistedLowerQuery = searchQuery.lowercase().trim()
                    val splitMultiArtistsHoisted = rememberPrefBoolean(prefs, "split_multi_artists", true)
                    var albumGroups by remember { mutableStateOf<List<Pair<String, List<Song>>>>(emptyList()) }
                    LaunchedEffect(allSongs, hoistedLowerQuery, albumSortType, albumSortAsc, albumDetailSortType, albumDetailSortAsc) {
                        albumGroups = withContext(Dispatchers.Default) {
                            val base = allSongs.groupBy { it.album }
                                .entries
                                .map { (album, songs) ->
                                    album to sortSongsList(songs, albumDetailSortType, albumDetailSortAsc)
                                }
                                .filter { it.first.lowercase().contains(hoistedLowerQuery) || it.second.any { s -> s.artist.lowercase().contains(hoistedLowerQuery) } }
                            val sorted = when (albumSortType) {
                                "Artist" -> base.sortedBy { it.second.firstOrNull()?.artist?.lowercase().orEmpty() }
                                "Count" -> base.sortedBy { it.second.size }
                                "Date" -> base.sortedBy { pair -> pair.second.maxOfOrNull { it.dateModified } ?: 0L }
                                else -> base.sortedBy { it.first.lowercase() }
                            }
                            if (albumSortAsc) sorted else sorted.reversed()
                        }
                    }
                    var artistGroups by remember { mutableStateOf<List<Pair<String, List<Song>>>>(emptyList()) }
                    LaunchedEffect(allSongs, hoistedLowerQuery, artistSortType, artistSortAsc, artistDetailSortType, artistDetailSortAsc, splitMultiArtistsHoisted) {
                        artistGroups = withContext(Dispatchers.Default) {
                            val buckets = LinkedHashMap<String, Pair<String, LinkedHashSet<Song>>>()
                            allSongs.forEach { song ->
                                val names = if (splitMultiArtistsHoisted) ArtistSplitter.split(song.artist) else listOf(song.artist)
                                names.forEach { name ->
                                    val cleanName = name.ifBlank { song.artist }
                                    val key = cleanName.lowercase()
                                    val existing = buckets[key]
                                    if (existing == null) {
                                        buckets[key] = cleanName to LinkedHashSet<Song>().apply { add(song) }
                                    } else {
                                        val preferred = if (existing.first == existing.first.lowercase() && cleanName != cleanName.lowercase()) {
                                            cleanName
                                        } else existing.first
                                        if (preferred !== existing.first) {
                                            buckets[key] = preferred to existing.second.apply { add(song) }
                                        } else {
                                            existing.second.add(song)
                                        }
                                    }
                                }
                            }
                            val base = buckets.values
                                .filter { it.first.lowercase().contains(hoistedLowerQuery) }
                                .map { it.first to sortSongsList(it.second.toList(), artistDetailSortType, artistDetailSortAsc) }
                            val sorted = when (artistSortType) {
                                "Count" -> base.sortedBy { it.second.size }
                                "Albums" -> base.sortedBy { pair -> pair.second.map { it.album }.distinct().size }
                                else -> base.sortedBy { it.first.lowercase() }
                            }
                            if (artistSortAsc) sorted else sorted.reversed()
                        }
                    }
                    var folderGroups by remember { mutableStateOf<List<Triple<String, String, List<Song>>>>(emptyList()) }
                    LaunchedEffect(allSongs, hoistedLowerQuery, folderSortType, folderSortAsc, folderDetailSortType, folderDetailSortAsc) {
                        folderGroups = withContext(Dispatchers.Default) {
                            val grouped = allSongs
                                .groupBy { song ->
                                    val physical = CueSheetParser.sourcePath(song.data)
                                    physical.substringBeforeLast('/', "").ifBlank { "/" }
                                }
                                .entries
                                .mapNotNull { (dirPath, songs) ->
                                    val folderName = dirPath.substringAfterLast('/', dirPath).ifBlank { "/" }
                                    val matches = hoistedLowerQuery.isEmpty() ||
                                        folderName.lowercase().contains(hoistedLowerQuery) ||
                                        dirPath.lowercase().contains(hoistedLowerQuery)
                                    if (matches) {
                                        Triple(dirPath, folderName, sortSongsList(songs, folderDetailSortType, folderDetailSortAsc))
                                    } else null
                                }
                            val sorted = when (folderSortType) {
                                "Count" -> grouped.sortedBy { it.third.size }
                                "Date" -> grouped.sortedBy { entry -> entry.third.maxOfOrNull { it.dateModified } ?: 0L }
                                else -> grouped.sortedBy { it.second.lowercase() }
                            }
                            if (folderSortAsc) sorted else sorted.reversed()
                        }
                    }

                    val renderTabPage: @Composable (Int) -> Unit = { pageIndex ->
                        val tabId = visibleTabIds.getOrElse(pageIndex) { HomeTabId.ALL_SONGS }
                        when (tabId) {
                            HomeTabId.ALL_SONGS, HomeTabId.FAVORITES -> {
                                val isAllSongsTab = tabId == HomeTabId.ALL_SONGS
                                val isFavoritesTab = tabId == HomeTabId.FAVORITES
                                val currentProcessedSongs = if (isAllSongsTab) allSongsProcessed else favSongsProcessed
                                LaunchedEffect(activeCurrentTabId, currentProcessedSongs) {
                                    if (activeCurrentTabId == tabId) {
                                        currentVisibleSelectionList = currentProcessedSongs
                                    }
                                }

                                // 1. 定义刷新状态
                                var isRefreshing by remember { mutableStateOf(false) }
                                val pullRefreshState = rememberPullToRefreshState()

                                // 2. 使用 PullToRefreshBox 包裹
                                PullToRefreshBox(
                                    isRefreshing = isRefreshing,
                                    onRefresh = {
                                        if (isAllSongsTab) {
                                            isRefreshing = true
                                            scope.launch {
                                                withContext(Dispatchers.IO) {
                                                    MusicUtils.syncLocalMusicToDatabase(context, dao, allowedFolders)
                                                }
                                                isRefreshing = false
                                                android.widget.Toast.makeText(context, context.getString(R.string.list_refreshed), android.widget.Toast.LENGTH_SHORT).show()
                                            }
                                        }
                                    },
                                    state = pullRefreshState,
                                    modifier = Modifier.fillMaxSize(),
                                    indicator = {
                                        if (isAllSongsTab) {
                                            PullToRefreshDefaults.Indicator(
                                                state = pullRefreshState,
                                                isRefreshing = isRefreshing,
                                                modifier = Modifier.align(Alignment.TopCenter),
                                                containerColor = MaterialTheme.colorScheme.surface,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                    }
                                ) {
                                    if (currentProcessedSongs.isEmpty()) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                // 关键：即使为空也要能划动，确保能拉出刷新球
                                                .verticalScroll(rememberScrollState()),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            EmptyStateView(
                                                icon = if (isFavoritesTab) Icons.Filled.FavoriteBorder else Icons.Filled.MusicNote,
                                                title = if (isFavoritesTab) stringResource(R.string.empty_favorites_title) else stringResource(R.string.empty_library_title),
                                                subtitle = if (isFavoritesTab) stringResource(R.string.empty_favorites_subtitle) else stringResource(R.string.empty_library_subtitle)
                                            )
                                        }
                                    } else {
                                        val listState = if (isAllSongsTab) mainListState else favListState

                                        // 冷启动 / 退出重开：当曲库与已保存的当前播放歌曲就绪时，自动定位滚动到该歌曲
                                        LaunchedEffect(currentProcessedSongs, currentAudioPath) {
                                            if (isAllSongsTab && !hasInitialScrolledToCurrent && currentProcessedSongs.isNotEmpty() && currentAudioPath.isNotEmpty()) {
                                                val targetIndex = currentProcessedSongs.indexOfFirst { it.data == currentAudioPath }
                                                if (targetIndex >= 0) {
                                                    listState.scrollToItem(maxOf(0, targetIndex - 1))
                                                    hasInitialScrolledToCurrent = true
                                                }
                                            }
                                        }

                                        // 仅在用户主动改变排序条件时才回滚至顶部，避免冷启动首次合成时与自动定位冲突
                                        LaunchedEffect(sortType, isAscending) {
                                            val newSortKey = "${sortType}_${isAscending}"
                                            if (newSortKey != lastSortKey) {
                                                lastSortKey = newSortKey
                                                if (listState.firstVisibleItemIndex > 0) {
                                                    listState.scrollToItem(0)
                                                }
                                            }
                                        }

                                        Box(modifier = Modifier.fillMaxSize()) {
                                            LazyColumn(
                                                modifier = Modifier.fillMaxSize(),
                                                state = listState,
                                                contentPadding = PaddingValues(top = 4.dp, bottom = 104.dp)
                                            ) {
                                                item(key = "songs_action_header", contentType = "header") {
                                                    SongsActionHeader(
                                                        songCount = currentProcessedSongs.size,
                                                        onPlayAll = { startQueuePlayback(currentProcessedSongs, shuffle = false) },
                                                        onShuffleAll = { startQueuePlayback(currentProcessedSongs, shuffle = true) },
                                                        onMultiSelectClick = {
                                                            isMultiSelectMode = true
                                                            selectedSongPaths = emptySet()
                                                        }
                                                    )
                                                }
                                                if (isAllSongsTab && searchQuery.isNotEmpty()) {
                                                    item(key = "global_search_matches", contentType = "search_strip") {
                                                        val lq = searchQuery.lowercase().trim()
                                                        val matchedAlbums = remember(allSongs, lq) {
                                                            allSongs.asSequence().map { it.album }.distinct().filter { it.lowercase().contains(lq) }.take(4).toList()
                                                        }
                                                        val matchedArtists = remember(allSongs, lq) {
                                                            allSongs.asSequence().map { it.artist }.distinct().filter { it.lowercase().contains(lq) }.take(4).toList()
                                                        }
                                                        val matchedPlaylists = remember(allPlaylists, lq) {
                                                            allPlaylists.filter { it.name.lowercase().contains(lq) }.take(3)
                                                        }
                                                        GlobalSearchMatchStrip(
                                                            matchedAlbums = matchedAlbums,
                                                            matchedArtists = matchedArtists,
                                                            matchedPlaylists = matchedPlaylists,
                                                            onAlbumClick = { album ->
                                                                selectedAlbumName = album
                                                                navigateToTabId(HomeTabId.ALBUMS)
                                                            },
                                                            onArtistClick = { artist ->
                                                                selectedArtistName = artist
                                                                navigateToTabId(HomeTabId.ARTISTS)
                                                            },
                                                            onPlaylistClick = { pl ->
                                                                selectedPlaylist = pl
                                                                navigateToTabId(HomeTabId.PLAYLISTS)
                                                            }
                                                        )
                                                    }
                                                }
                                                itemsIndexed(
                                                    items = currentProcessedSongs,
                                                    key = { _, song -> song.data },
                                                    contentType = { _, _ -> "song_item" }
                                                ) { index, song ->
                                                    val isCurrentSong = currentAudioPath == song.data
                                                    val lyricHit = if (searchQuery.trim().length >= 2) lyricSearchHits[song.data] else null
                                                    Column(modifier = Modifier.animateItem()) {
                                                        SongItemUI(
                                                            song = song, index = index, isCurrentSong = isCurrentSong,
                                                            isPlaying = isPlaying, allowMarquee = allowMarquee,
                                                            onClick = {
                                                                if (searchQuery.trim().length >= 2) RecentSearchStore.add(context, searchQuery)
                                                                onSongClickAction(song, index, currentProcessedSongs)
                                                            },
                                                            onPlayNext = { onSongPlayNextAction(song) },
                                                            onAddToPlaylist = { songToAddToPlaylist = song },
                                                            onDelete = { onSongDeleteAction(song) },
                                                            onShareSong = { songToShareCard = song },
                                                            onShareToNearby = {
                                                                scope.launch {
                                                                    val liveDevices = NsdHelper.discovered.value
                                                                    if (liveDevices.isEmpty()) {
                                                                        Toast.makeText(context, context.getString(R.string.no_nearby_devices), Toast.LENGTH_SHORT).show()
                                                                    } else {
                                                                        songsToShareToNearby = listOf(song)
                                                                    }
                                                                }
                                                            },
                                                            onRequestImportLrc = { target ->
                                                                lrcPickerTargetSong = target
                                                                singleLrcPickerLauncher.launch("*/*")
                                                            },
                                                            selectionMode = isMultiSelectMode,
                                                            isSelected = song.data in selectedSongPaths,
                                                            onToggleSelect = {
                                                                selectedSongPaths = if (song.data in selectedSongPaths) {
                                                                    selectedSongPaths - song.data
                                                                } else {
                                                                    selectedSongPaths + song.data
                                                                }
                                                            },
                                                            onStartMultiSelect = {
                                                                isMultiSelectMode = true
                                                                selectedSongPaths = setOf(song.data)
                                                            }
                                                        )
                                                        if (lyricHit != null) {
                                                            Row(
                                                                modifier = Modifier
                                                                    .fillMaxWidth()
                                                                    .padding(start = 76.dp, end = 16.dp, bottom = 6.dp),
                                                                verticalAlignment = Alignment.CenterVertically,
                                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                            ) {
                                                                Text(
                                                                    text = "♪ ${lyricHit.matchedLine}",
                                                                    style = MaterialTheme.typography.labelSmall,
                                                                    color = Color.White.copy(alpha = 0.72f),
                                                                    maxLines = 1,
                                                                    overflow = TextOverflow.Ellipsis,
                                                                    modifier = Modifier.weight(1f)
                                                                )
                                                                if (lyricHit.fromOnline) {
                                                                    Box(
                                                                        modifier = Modifier
                                                                            .clip(CircleShape)
                                                                            .background(Color.White.copy(alpha = 0.10f))
                                                                            .padding(horizontal = 6.dp, vertical = 1.dp)
                                                                    ) {
                                                                        Text(
                                                                            text = stringResource(R.string.lyric_search_online_badge),
                                                                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                                                            color = Color.White.copy(alpha = 0.76f)
                                                                        )
                                                                    }
                                                                }
                                                                if (lyricHit.timeMs > 0L) {
                                                                    Box(
                                                                        modifier = Modifier
                                                                            .clip(CircleShape)
                                                                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.22f))
                                                                            .border(0.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f), CircleShape)
                                                                            .clickable {
                                                                                if (searchQuery.trim().length >= 2) RecentSearchStore.add(context, searchQuery)
                                                                                onSongClickAction(song, index, currentProcessedSongs)
                                                                                scope.launch {
                                                                                    delay(320)
                                                                                    mediaController?.seekTo(lyricHit.timeMs)
                                                                                }
                                                                            }
                                                                            .padding(horizontal = 8.dp, vertical = 2.dp)
                                                                    ) {
                                                                        Text(
                                                                            text = stringResource(R.string.lyric_search_jump_pill, formatTime(lyricHit.timeMs)),
                                                                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold),
                                                                            color = Color.White
                                                                        )
                                                                    }
                                                                }
                                                            }
                                                        }
                                                    }
                                                }
                                            }

                                            if (sortType in setOf("Name", "Artist", "Album")) {
                                                FastIndexScroller(
                                                    songs = currentProcessedSongs,
                                                    listState = listState,
                                                    keySelector = {
                                                        when (sortType) {
                                                            "Artist" -> it.artist
                                                            "Album" -> it.album
                                                            else -> it.title
                                                        }
                                                    },
                                                    headerCount = 1,
                                                    modifier = Modifier.align(Alignment.CenterEnd)
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            HomeTabId.RECENT -> {
                                // 之前这里只有 topSongs（按 playCount 次数排的），
                                // 不管选哪个 tab，最新听过但只听了一两次的歌永远看不到。
                                // 现在加个切换：按次数 / 按最近播放时间。
                                val activeTopList = if (historySortByRecent) {
                                    recentSongs.filter { it.playCount > 0 }
                                } else {
                                    topSongs.filter { it.playCount > 0 }
                                }
                                if (activeTopList.isEmpty()) {
                                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                        EmptyStateView(
                                            icon = Icons.Filled.History,
                                            title = stringResource(R.string.no_play_history_title),
                                            subtitle = stringResource(R.string.no_play_history_subtitle)
                                        )
                                    }
                                } else {
                                    LazyColumn(
                                        modifier = Modifier.fillMaxSize(),
                                        contentPadding = PaddingValues(top = 4.dp, bottom = 112.dp)
                                    ) {
                                        item(key = "recent_sort_bar", contentType = "recent_sort_bar") {
                                            Row(
                                                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                AuralisChip(
                                                    label = stringResource(R.string.sort_by_count),
                                                    selected = !historySortByRecent,
                                                    onClick = { historySortByRecent = false }
                                                )
                                                AuralisChip(
                                                    label = stringResource(R.string.sort_by_recent),
                                                    selected = historySortByRecent,
                                                    onClick = { historySortByRecent = true }
                                                )
                                            }
                                        }
                                        itemsIndexed(
                                            items = activeTopList,
                                            key = { _, song -> song.data },
                                            contentType = { _, _ -> "top_song_row" }
                                        ) { index, song ->
                                            TopSongRow(
                                                rank = index,
                                                song = song,
                                                isCurrentSong = currentAudioPath == song.data,
                                                isPlaying = isPlaying,
                                                onClick = { onSongClickAction(song, index, activeTopList) }
                                            )
                                        }
                                        item(key = "recent_stats_banner", contentType = "recent_stats_banner") {
                                            ListeningStatsBanner(
                                                totalPlays = activeTopList.sumOf { it.playCount },
                                                uniqueSongs = activeTopList.size
                                            )
                                        }
                                    }
                                }
                            }

                            HomeTabId.ALBUMS -> {
                                val activeAlbumName = if (isDualPane) selectedAlbumName ?: albumGroups.firstOrNull()?.first else selectedAlbumName
                                val activeAlbumSongs = remember(allSongs, activeAlbumName, albumDetailSortType, albumDetailSortAsc) {
                                    val base = activeAlbumName?.let { name -> allSongs.filter { it.album == name } } ?: emptyList()
                                    sortSongsList(base, albumDetailSortType, albumDetailSortAsc)
                                }
                                LaunchedEffect(selectedAlbumName, activeAlbumSongs, isDualPane) {
                                    if (!isDualPane && selectedAlbumName != null && activeAlbumSongs.isEmpty()) {
                                        selectedAlbumName = null
                                    }
                                    if (activeCurrentTabId == HomeTabId.ALBUMS && activeAlbumSongs.isNotEmpty()) {
                                        currentVisibleSelectionList = activeAlbumSongs
                                    }
                                }
                                BackHandler(enabled = !isDualPane && selectedAlbumName != null && activeCurrentTabId == HomeTabId.ALBUMS) {
                                    selectedAlbumName = null
                                }

                                val albumMasterPane: @Composable () -> Unit = {
                                    var lastAlbSort by remember { mutableStateOf("${albumSortType}_${albumSortAsc}") }
                                    LaunchedEffect(albumSortType, albumSortAsc) {
                                        val nextKey = "${albumSortType}_${albumSortAsc}"
                                        if (nextKey != lastAlbSort) {
                                            lastAlbSort = nextKey
                                            albumGridState.scrollToItem(0)
                                            albumListState.scrollToItem(0)
                                        }
                                    }
                                    if (albumGroups.isEmpty()) {
                                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                            EmptyStateView(
                                                icon = Icons.Filled.Album,
                                                title = stringResource(R.string.empty_albums_title),
                                                subtitle = stringResource(R.string.empty_albums_subtitle)
                                            )
                                        }
                                    } else if (isWideGrid && !isDualPane) {
                                        LazyVerticalGrid(
                                            state = albumGridState,
                                            columns = GridCells.Adaptive(minSize = 152.dp),
                                            modifier = Modifier.fillMaxSize(),
                                            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 108.dp),
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            verticalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            gridItems(albumGroups, key = { it.first }, contentType = { "album_grid" }) { (albumName, songs) ->
                                                AlbumGridCard(
                                                    albumName = albumName,
                                                    artistName = songs.firstOrNull()?.artist ?: stringResource(R.string.unknown_artist),
                                                    songCount = songs.size,
                                                    coverSong = songs.firstOrNull(),
                                                    onClick = { selectedAlbumName = albumName }
                                                )
                                            }
                                        }
                                    } else {
                                        LazyColumn(
                                            state = albumListState,
                                            modifier = Modifier.fillMaxSize(),
                                            contentPadding = PaddingValues(top = 8.dp, bottom = 108.dp)
                                        ) {
                                            if (isDualPane) {
                                                item(key = "album_dual_sort", contentType = "sort_bar") {
                                                    Row(
                                                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
                                                        horizontalArrangement = Arrangement.End,
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        SortDropdownButton(
                                                            sortType = albumSortType,
                                                            isAscending = albumSortAsc,
                                                            sortOptions = albumSortOptions,
                                                            onSortChange = { k, a ->
                                                                albumSortType = k; albumSortAsc = a
                                                                prefs.edit().putString("sort_albums_type", k).putBoolean("sort_albums_asc", a).apply()
                                                            }
                                                        )
                                                    }
                                                }
                                            }
                                            items(albumGroups, key = { it.first }, contentType = { "album_row" }) { (albumName, songs) ->
                                                AlbumRow(
                                                    albumName = albumName,
                                                    artistName = songs.firstOrNull()?.artist ?: stringResource(R.string.unknown_artist),
                                                    songCount = songs.size,
                                                    coverSong = songs.firstOrNull(),
                                                    isSelected = isDualPane && albumName == activeAlbumName,
                                                    onClick = { selectedAlbumName = albumName }
                                                )
                                            }
                                        }
                                    }
                                }

                                val albumDetailPane: @Composable (String) -> Unit = { targetAlbum ->
                                    val totalMs = remember(activeAlbumSongs) { activeAlbumSongs.sumOf { it.duration.coerceAtLeast(0L) } }
                                    val totalSec = totalMs / 1000L
                                    val hrs = totalSec / 3600L
                                    val mins = (totalSec % 3600L) / 60L
                                    val secs = totalSec % 60L
                                    val durationText = if (hrs > 0) String.format(Locale.US, "%d:%02d:%02d", hrs, mins, secs) else String.format(Locale.US, "%d:%02d", mins, secs)
                                    val albumArtist = activeAlbumSongs.firstOrNull()?.artist ?: stringResource(R.string.unknown_artist)
                                    CollectionDetailView(
                                        title = targetAlbum,
                                        subtitle = albumArtist,
                                        statsText = pluralStringResource(R.plurals.tracks_summary_stats_plural, activeAlbumSongs.size, activeAlbumSongs.size, durationText),
                                        coverSong = activeAlbumSongs.firstOrNull(),
                                        songs = activeAlbumSongs,
                                        currentAudioPath = currentAudioPath,
                                        isPlaying = isPlaying,
                                        allowMarquee = allowMarquee,
                                        isArtistAvatar = false,
                                        sortType = albumDetailSortType,
                                        isAscending = albumDetailSortAsc,
                                        sortOptions = albumDetailSortOptions,
                                        showBackButton = !isDualPane,
                                        selectionMode = isMultiSelectMode,
                                        selectedPaths = selectedSongPaths,
                                        onToggleSelect = { song ->
                                            selectedSongPaths = if (song.data in selectedSongPaths) selectedSongPaths - song.data else selectedSongPaths + song.data
                                        },
                                        onStartMultiSelect = { song ->
                                            isMultiSelectMode = true
                                            selectedSongPaths = setOf(song.data)
                                        },
                                        onSortChange = { type, asc ->
                                            albumDetailSortType = type
                                            albumDetailSortAsc = asc
                                            prefs.edit()
                                                .putString("album_detail_sort_type", type)
                                                .putBoolean("album_detail_sort_asc", asc)
                                                .apply()
                                        },
                                        onBack = { selectedAlbumName = null },
                                        onPlayAll = { startQueuePlayback(activeAlbumSongs, shuffle = false) },
                                        onShuffleAll = { startQueuePlayback(activeAlbumSongs, shuffle = true) },
                                        onSongClick = { song, index -> onSongClickAction(song, index, activeAlbumSongs) },
                                        onPlayNext = onSongPlayNextAction,
                                        onAddToPlaylist = { songToAddToPlaylist = it },
                                        onDelete = onSongDeleteAction,
                                        onShareSong = { songToShareCard = it },
                                        onShareToNearby = { song ->
                                            scope.launch {
                                                val liveDevices = NsdHelper.discovered.value
                                                if (liveDevices.isEmpty()) {
                                                    Toast.makeText(context, context.getString(R.string.no_nearby_devices), Toast.LENGTH_SHORT).show()
                                                } else {
                                                    songsToShareToNearby = listOf(song)
                                                }
                                            }
                                        },
                                        onRequestImportLrc = { target ->
                                            lrcPickerTargetSong = target
                                            singleLrcPickerLauncher.launch("*/*")
                                        }
                                    )
                                }

                                AnimatedContent(
                                    targetState = isDualPane,
                                    transitionSpec = {
                                        fadeIn(tween(240, easing = FastOutSlowInEasing)) togetherWith fadeOut(tween(160))
                                    },
                                    label = "albumPaneModeTransition"
                                ) { dual ->
                                if (dual) {
                                    Row(modifier = Modifier.fillMaxSize()) {
                                        Box(modifier = Modifier.weight(0.42f).fillMaxHeight()) { albumMasterPane() }
                                        VerticalDivider(color = Color.White.copy(alpha = 0.08f))
                                        Box(modifier = Modifier.weight(0.58f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                                            AnimatedContent(
                                                targetState = activeAlbumName,
                                                transitionSpec = {
                                                    (fadeIn(tween(220, easing = FastOutSlowInEasing)) +
                                                        slideInVertically(tween(240, easing = FastOutSlowInEasing)) { it / 28 }) togetherWith
                                                        fadeOut(tween(150))
                                                },
                                                label = "albumDualDetail"
                                            ) { targetAlbum ->
                                                if (targetAlbum != null) {
                                                    albumDetailPane(targetAlbum)
                                                } else {
                                                    EmptyStateView(
                                                        icon = Icons.Filled.Album,
                                                        title = stringResource(R.string.empty_albums_title),
                                                        subtitle = stringResource(R.string.empty_albums_subtitle)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                } else {
                                    AnimatedContent(
                                        targetState = selectedAlbumName,
                                        transitionSpec = {
                                            (fadeIn(tween(200)) + slideInHorizontally(tween(240)) { if (targetState != null) it / 4 else -it / 4 }) togetherWith
                                                (fadeOut(tween(150)) + slideOutHorizontally(tween(200)) { if (targetState != null) -it / 4 else it / 4 })
                                        },
                                        label = "albumDetailTransition"
                                    ) { targetAlbum ->
                                        if (targetAlbum == null) albumMasterPane() else albumDetailPane(targetAlbum)
                                    }
                                }
                                }
                            }

                            HomeTabId.ARTISTS -> {
                                val splitMultiArtists = splitMultiArtistsHoisted
                                val activeArtistName = if (isDualPane) selectedArtistName ?: artistGroups.firstOrNull()?.first else selectedArtistName
                                val activeArtistSongs = remember(allSongs, activeArtistName, splitMultiArtists, artistDetailSortType, artistDetailSortAsc) {
                                    val target = activeArtistName ?: return@remember emptyList()
                                    val base = if (!splitMultiArtists) {
                                        allSongs.filter { it.artist == target }
                                    } else {
                                        val targetKey = target.lowercase()
                                        allSongs.filter { song ->
                                            ArtistSplitter.split(song.artist).any { it.lowercase() == targetKey }
                                        }
                                    }
                                    sortSongsList(base, artistDetailSortType, artistDetailSortAsc)
                                }
                                LaunchedEffect(selectedArtistName, activeArtistSongs, isDualPane) {
                                    if (!isDualPane && selectedArtistName != null && activeArtistSongs.isEmpty()) {
                                        selectedArtistName = null
                                    }
                                    if (activeCurrentTabId == HomeTabId.ARTISTS && activeArtistSongs.isNotEmpty()) {
                                        currentVisibleSelectionList = activeArtistSongs
                                    }
                                }
                                BackHandler(enabled = !isDualPane && selectedArtistName != null && activeCurrentTabId == HomeTabId.ARTISTS) {
                                    selectedArtistName = null
                                }

                                val artistMasterPane: @Composable () -> Unit = {
                                    var lastArtSort by remember { mutableStateOf("${artistSortType}_${artistSortAsc}") }
                                    LaunchedEffect(artistSortType, artistSortAsc) {
                                        val nextKey = "${artistSortType}_${artistSortAsc}"
                                        if (nextKey != lastArtSort) {
                                            lastArtSort = nextKey
                                            artistGridState.scrollToItem(0)
                                            artistListState.scrollToItem(0)
                                        }
                                    }
                                    if (artistGroups.isEmpty()) {
                                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                            EmptyStateView(
                                                icon = Icons.Filled.Person,
                                                title = stringResource(R.string.empty_artists_title),
                                                subtitle = stringResource(R.string.empty_artists_subtitle)
                                            )
                                        }
                                    } else if (isWideGrid && !isDualPane) {
                                        LazyVerticalGrid(
                                            state = artistGridState,
                                            columns = GridCells.Adaptive(minSize = 148.dp),
                                            modifier = Modifier.fillMaxSize(),
                                            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 108.dp),
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            verticalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            gridItems(artistGroups, key = { it.first }, contentType = { "artist_grid" }) { (artistName, songs) ->
                                                ArtistGridCard(
                                                    artistName = artistName,
                                                    songCount = songs.size,
                                                    coverSong = songs.firstOrNull(),
                                                    onClick = { selectedArtistName = artistName }
                                                )
                                            }
                                        }
                                    } else {
                                        LazyColumn(
                                            state = artistListState,
                                            modifier = Modifier.fillMaxSize(),
                                            contentPadding = PaddingValues(top = 8.dp, bottom = 108.dp)
                                        ) {
                                            if (isDualPane) {
                                                item(key = "artist_dual_sort", contentType = "sort_bar") {
                                                    Row(
                                                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
                                                        horizontalArrangement = Arrangement.End,
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        SortDropdownButton(
                                                            sortType = artistSortType,
                                                            isAscending = artistSortAsc,
                                                            sortOptions = artistSortOptions,
                                                            onSortChange = { k, a ->
                                                                artistSortType = k; artistSortAsc = a
                                                                prefs.edit().putString("sort_artists_type", k).putBoolean("sort_artists_asc", a).apply()
                                                            }
                                                        )
                                                    }
                                                }
                                            }
                                            items(artistGroups, key = { it.first }, contentType = { "artist_row" }) { (artistName, songs) ->
                                                ArtistRow(
                                                    artistName = artistName,
                                                    songCount = songs.size,
                                                    coverSong = songs.firstOrNull(),
                                                    isSelected = isDualPane && artistName == activeArtistName,
                                                    onClick = { selectedArtistName = artistName }
                                                )
                                            }
                                        }
                                    }
                                }

                                val artistDetailPane: @Composable (String) -> Unit = { targetArtist ->
                                    val albumCount = remember(activeArtistSongs) { activeArtistSongs.map { it.album }.distinct().size }
                                    var artistMeta by remember(targetArtist) {
                                        mutableStateOf(NeteaseMetadataRepository.peekCachedArtist(context, targetArtist))
                                    }
                                    LaunchedEffect(targetArtist) {
                                        val loaded = NeteaseMetadataRepository.loadArtistDetail(context, targetArtist)
                                        if (loaded != null) artistMeta = loaded
                                    }
                                    CollectionDetailView(
                                        title = targetArtist,
                                        subtitle = "",
                                        statsText = stringResource(R.string.artist_summary_stats, albumCount, activeArtistSongs.size),
                                        coverSong = activeArtistSongs.firstOrNull(),
                                        songs = activeArtistSongs,
                                        currentAudioPath = currentAudioPath,
                                        isPlaying = isPlaying,
                                        allowMarquee = allowMarquee,
                                        isArtistAvatar = true,
                                        artistMeta = artistMeta,
                                        onRefreshArtistMeta = {
                                            scope.launch {
                                                val refreshed = NeteaseMetadataRepository.loadArtistDetail(
                                                    context = context,
                                                    artistName = targetArtist,
                                                    hintArtistId = artistMeta?.artistId ?: 0L,
                                                    forceRefresh = true
                                                )
                                                if (refreshed != null) artistMeta = refreshed
                                            }
                                        },
                                        sortType = artistDetailSortType,
                                        isAscending = artistDetailSortAsc,
                                        sortOptions = artistDetailSortOptions,
                                        showBackButton = !isDualPane,
                                        selectionMode = isMultiSelectMode,
                                        selectedPaths = selectedSongPaths,
                                        onToggleSelect = { song ->
                                            selectedSongPaths = if (song.data in selectedSongPaths) selectedSongPaths - song.data else selectedSongPaths + song.data
                                        },
                                        onStartMultiSelect = { song ->
                                            isMultiSelectMode = true
                                            selectedSongPaths = setOf(song.data)
                                        },
                                        onSortChange = { type, asc ->
                                            artistDetailSortType = type
                                            artistDetailSortAsc = asc
                                            prefs.edit()
                                                .putString("artist_detail_sort_type", type)
                                                .putBoolean("artist_detail_sort_asc", asc)
                                                .apply()
                                        },
                                        onBack = { selectedArtistName = null },
                                        onPlayAll = { startQueuePlayback(activeArtistSongs, shuffle = false) },
                                        onShuffleAll = { startQueuePlayback(activeArtistSongs, shuffle = true) },
                                        onSongClick = { song, index -> onSongClickAction(song, index, activeArtistSongs) },
                                        onPlayNext = onSongPlayNextAction,
                                        onAddToPlaylist = { songToAddToPlaylist = it },
                                        onDelete = onSongDeleteAction,
                                        onShareSong = { songToShareCard = it },
                                        onShareToNearby = { song ->
                                            scope.launch {
                                                val liveDevices = NsdHelper.discovered.value
                                                if (liveDevices.isEmpty()) {
                                                    Toast.makeText(context, context.getString(R.string.no_nearby_devices), Toast.LENGTH_SHORT).show()
                                                } else {
                                                    songsToShareToNearby = listOf(song)
                                                }
                                            }
                                        },
                                        onRequestImportLrc = { target ->
                                            lrcPickerTargetSong = target
                                            singleLrcPickerLauncher.launch("*/*")
                                        }
                                    )
                                }

                                AnimatedContent(
                                    targetState = isDualPane,
                                    transitionSpec = {
                                        fadeIn(tween(240, easing = FastOutSlowInEasing)) togetherWith fadeOut(tween(160))
                                    },
                                    label = "artistPaneModeTransition"
                                ) { dual ->
                                if (dual) {
                                    Row(modifier = Modifier.fillMaxSize()) {
                                        Box(modifier = Modifier.weight(0.42f).fillMaxHeight()) { artistMasterPane() }
                                        VerticalDivider(color = Color.White.copy(alpha = 0.08f))
                                        Box(modifier = Modifier.weight(0.58f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                                            AnimatedContent(
                                                targetState = activeArtistName,
                                                transitionSpec = {
                                                    (fadeIn(tween(220, easing = FastOutSlowInEasing)) +
                                                        slideInVertically(tween(240, easing = FastOutSlowInEasing)) { it / 28 }) togetherWith
                                                        fadeOut(tween(150))
                                                },
                                                label = "artistDualDetail"
                                            ) { targetArtist ->
                                                if (targetArtist != null) {
                                                    artistDetailPane(targetArtist)
                                                } else {
                                                    EmptyStateView(
                                                        icon = Icons.Filled.Person,
                                                        title = stringResource(R.string.empty_artists_title),
                                                        subtitle = stringResource(R.string.empty_artists_subtitle)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                } else {
                                    AnimatedContent(
                                        targetState = selectedArtistName,
                                        transitionSpec = {
                                            (fadeIn(tween(200)) + slideInHorizontally(tween(240)) { if (targetState != null) it / 4 else -it / 4 }) togetherWith
                                                (fadeOut(tween(150)) + slideOutHorizontally(tween(200)) { if (targetState != null) -it / 4 else it / 4 })
                                        },
                                        label = "artistDetailTransition"
                                    ) { targetArtist ->
                                        if (targetArtist == null) artistMasterPane() else artistDetailPane(targetArtist)
                                    }
                                }
                                }
                            }

                            HomeTabId.FOLDERS -> {
                                val activeFolderPath = if (isDualPane) selectedFolderPath ?: folderGroups.firstOrNull()?.first else selectedFolderPath
                                val activeFolderSongs = remember(allSongs, activeFolderPath, folderDetailSortType, folderDetailSortAsc) {
                                    val target = activeFolderPath ?: return@remember emptyList()
                                    val base = allSongs.filter { song ->
                                        val dir = CueSheetParser.sourcePath(song.data).substringBeforeLast('/', "").ifBlank { "/" }
                                        dir == target
                                    }
                                    sortSongsList(base, folderDetailSortType, folderDetailSortAsc)
                                }
                                val treeLevel = remember(allSongs, treeBrowsePath, searchQuery, folderDetailSortType, folderDetailSortAsc) {
                                    buildFolderTreeLevel(allSongs, treeBrowsePath, searchQuery) { list ->
                                        sortSongsList(list, folderDetailSortType, folderDetailSortAsc)
                                    }
                                }
                                LaunchedEffect(selectedFolderPath, activeFolderSongs, isDualPane, folderTreeMode, treeLevel) {
                                    if (!isDualPane && selectedFolderPath != null && activeFolderSongs.isEmpty()) {
                                        selectedFolderPath = null
                                    }
                                    if (activeCurrentTabId == HomeTabId.FOLDERS) {
                                        if (folderTreeMode && treeLevel.directSongs.isNotEmpty()) {
                                            currentVisibleSelectionList = treeLevel.directSongs
                                        } else if (!folderTreeMode && activeFolderSongs.isNotEmpty()) {
                                            currentVisibleSelectionList = activeFolderSongs
                                        }
                                    }
                                }
                                BackHandler(enabled = !folderTreeMode && !isDualPane && selectedFolderPath != null && activeCurrentTabId == HomeTabId.FOLDERS) {
                                    selectedFolderPath = null
                                }
                                BackHandler(enabled = folderTreeMode && activeCurrentTabId == HomeTabId.FOLDERS && treeLevel.currentPath != treeLevel.baseRoot) {
                                    treeBrowsePath = treeLevel.currentPath.substringBeforeLast('/').ifBlank { treeLevel.baseRoot }
                                }

                                val folderMasterPane: @Composable () -> Unit = {
                                    var lastFldSort by remember { mutableStateOf("${folderSortType}_${folderSortAsc}") }
                                    LaunchedEffect(folderSortType, folderSortAsc) {
                                        val nextKey = "${folderSortType}_${folderSortAsc}"
                                        if (nextKey != lastFldSort) {
                                            lastFldSort = nextKey
                                            folderListState.scrollToItem(0)
                                        }
                                    }
                                    if (folderGroups.isEmpty()) {
                                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                            EmptyStateView(
                                                icon = Icons.Filled.Folder,
                                                title = stringResource(R.string.empty_folders_title),
                                                subtitle = stringResource(R.string.empty_folders_subtitle)
                                            )
                                        }
                                    } else {
                                        LazyColumn(
                                            state = folderListState,
                                            modifier = Modifier.fillMaxSize(),
                                            contentPadding = PaddingValues(top = 8.dp, bottom = 108.dp)
                                        ) {
                                            if (isDualPane) {
                                                item(key = "folder_dual_sort", contentType = "sort_bar") {
                                                    Row(
                                                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
                                                        horizontalArrangement = Arrangement.End,
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        SortDropdownButton(
                                                            sortType = folderSortType,
                                                            isAscending = folderSortAsc,
                                                            sortOptions = folderSortOptions,
                                                            onSortChange = { k, a ->
                                                                folderSortType = k; folderSortAsc = a
                                                                prefs.edit().putString("sort_folders_type", k).putBoolean("sort_folders_asc", a).apply()
                                                            }
                                                        )
                                                    }
                                                }
                                            }
                                            items(folderGroups, key = { it.first }, contentType = { "folder_row" }) { (dirPath, folderName, songs) ->
                                                val displayDir = dirPath.removePrefix("/storage/emulated/0").ifBlank { "/" }
                                                AlbumRow(
                                                    albumName = folderName,
                                                    artistName = displayDir,
                                                    songCount = songs.size,
                                                    coverSong = songs.firstOrNull(),
                                                    isSelected = isDualPane && dirPath == activeFolderPath,
                                                    onClick = { selectedFolderPath = dirPath }
                                                )
                                            }
                                        }
                                    }
                                }

                                val folderDetailPane: @Composable (String) -> Unit = { targetDir ->
                                    val folderTitle = targetDir.substringAfterLast('/', targetDir).ifBlank { "/" }
                                    val displayDir = targetDir.removePrefix("/storage/emulated/0").ifBlank { "/" }
                                    val totalMs = remember(activeFolderSongs) { activeFolderSongs.sumOf { it.duration.coerceAtLeast(0L) } }
                                    val totalSec = totalMs / 1000L
                                    val hrs = totalSec / 3600L
                                    val mins = (totalSec % 3600L) / 60L
                                    val secs = totalSec % 60L
                                    val durationText = if (hrs > 0) String.format(Locale.US, "%d:%02d:%02d", hrs, mins, secs) else String.format(Locale.US, "%d:%02d", mins, secs)
                                    CollectionDetailView(
                                        title = folderTitle,
                                        subtitle = displayDir,
                                        statsText = stringResource(R.string.album_summary_stats, activeFolderSongs.size, durationText),
                                        coverSong = activeFolderSongs.firstOrNull(),
                                        songs = activeFolderSongs,
                                        currentAudioPath = currentAudioPath,
                                        isPlaying = isPlaying,
                                        allowMarquee = allowMarquee,
                                        isArtistAvatar = false,
                                        sortType = folderDetailSortType,
                                        isAscending = folderDetailSortAsc,
                                        sortOptions = albumDetailSortOptions,
                                        showBackButton = !isDualPane,
                                        selectionMode = isMultiSelectMode,
                                        selectedPaths = selectedSongPaths,
                                        onToggleSelect = { song ->
                                            selectedSongPaths = if (song.data in selectedSongPaths) selectedSongPaths - song.data else selectedSongPaths + song.data
                                        },
                                        onStartMultiSelect = { song ->
                                            isMultiSelectMode = true
                                            selectedSongPaths = setOf(song.data)
                                        },
                                        onSortChange = { type, asc ->
                                            folderDetailSortType = type
                                            folderDetailSortAsc = asc
                                            prefs.edit()
                                                .putString("folder_detail_sort_type", type)
                                                .putBoolean("folder_detail_sort_asc", asc)
                                                .apply()
                                        },
                                        onBack = { selectedFolderPath = null },
                                        onPlayAll = { startQueuePlayback(activeFolderSongs, shuffle = false) },
                                        onShuffleAll = { startQueuePlayback(activeFolderSongs, shuffle = true) },
                                        onSongClick = { song, index -> onSongClickAction(song, index, activeFolderSongs) },
                                        onPlayNext = onSongPlayNextAction,
                                        onAddToPlaylist = { songToAddToPlaylist = it },
                                        onDelete = onSongDeleteAction,
                                        onShareSong = { songToShareCard = it },
                                        onShareToNearby = { song ->
                                            scope.launch {
                                                val liveDevices = NsdHelper.discovered.value
                                                if (liveDevices.isEmpty()) {
                                                    Toast.makeText(context, context.getString(R.string.no_nearby_devices), Toast.LENGTH_SHORT).show()
                                                } else {
                                                    songsToShareToNearby = listOf(song)
                                                }
                                            }
                                        },
                                        onRequestImportLrc = { target ->
                                            lrcPickerTargetSong = target
                                            singleLrcPickerLauncher.launch("*/*")
                                        }
                                    )
                                }

                                Column(modifier = Modifier.fillMaxSize()) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 16.dp, vertical = 4.dp),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        AuralisChip(
                                            label = stringResource(R.string.folder_view_tree),
                                            selected = folderTreeMode,
                                            leadingIcon = { Icon(Icons.Filled.AccountTree, null, modifier = Modifier.size(14.dp)) },
                                            onClick = {
                                                folderTreeMode = true
                                                prefs.edit().putBoolean("folder_tree_mode", true).apply()
                                            }
                                        )
                                        AuralisChip(
                                            label = stringResource(R.string.folder_view_flat),
                                            selected = !folderTreeMode,
                                            leadingIcon = { Icon(Icons.Filled.ViewList, null, modifier = Modifier.size(14.dp)) },
                                            onClick = {
                                                folderTreeMode = false
                                                prefs.edit().putBoolean("folder_tree_mode", false).apply()
                                            }
                                        )
                                    }

                                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                                        if (folderTreeMode) {
                                            FolderTreeBrowser(
                                                treeLevel = treeLevel,
                                                currentAudioPath = currentAudioPath,
                                                isPlaying = isPlaying,
                                                allowMarquee = allowMarquee,
                                                selectionMode = isMultiSelectMode,
                                                selectedPaths = selectedSongPaths,
                                                onNavigateFolder = { treeBrowsePath = it },
                                                onSongClick = { song, index -> onSongClickAction(song, index, treeLevel.directSongs) },
                                                onPlayNext = onSongPlayNextAction,
                                                onAddToPlaylist = { songToAddToPlaylist = it },
                                                onDelete = onSongDeleteAction,
                                                onShareSong = { songToShareCard = it },
                                                onShareToNearby = { song ->
                                                    scope.launch {
                                                        val liveDevices = NsdHelper.discovered.value
                                                        if (liveDevices.isEmpty()) {
                                                            Toast.makeText(context, context.getString(R.string.no_nearby_devices), Toast.LENGTH_SHORT).show()
                                                        } else {
                                                            songsToShareToNearby = listOf(song)
                                                        }
                                                    }
                                                },
                                                onRequestImportLrc = { target ->
                                                    lrcPickerTargetSong = target
                                                    singleLrcPickerLauncher.launch("*/*")
                                                },
                                                onToggleSelect = { song ->
                                                    selectedSongPaths = if (song.data in selectedSongPaths) selectedSongPaths - song.data else selectedSongPaths + song.data
                                                },
                                                onStartMultiSelect = { song ->
                                                    isMultiSelectMode = true
                                                    selectedSongPaths = setOf(song.data)
                                                }
                                            )
                                        } else if (isDualPane) {
                                            Row(modifier = Modifier.fillMaxSize()) {
                                                Box(modifier = Modifier.weight(0.42f).fillMaxHeight()) { folderMasterPane() }
                                                VerticalDivider(color = Color.White.copy(alpha = 0.08f))
                                                Box(modifier = Modifier.weight(0.58f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                                                    AnimatedContent(
                                                        targetState = activeFolderPath,
                                                        transitionSpec = {
                                                            (fadeIn(tween(220, easing = FastOutSlowInEasing)) +
                                                                slideInVertically(tween(240, easing = FastOutSlowInEasing)) { it / 28 }) togetherWith
                                                                fadeOut(tween(150))
                                                        },
                                                        label = "folderDualDetail"
                                                    ) { targetFolder ->
                                                        if (targetFolder != null) {
                                                            folderDetailPane(targetFolder)
                                                        } else {
                                                            EmptyStateView(
                                                                icon = Icons.Filled.Folder,
                                                                title = stringResource(R.string.empty_folders_title),
                                                                subtitle = stringResource(R.string.empty_folders_subtitle)
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        } else {
                                            AnimatedContent(
                                                targetState = selectedFolderPath,
                                                transitionSpec = {
                                                    (fadeIn(tween(200)) + slideInHorizontally(tween(240)) { if (targetState != null) it / 4 else -it / 4 }) togetherWith
                                                        (fadeOut(tween(150)) + slideOutHorizontally(tween(200)) { if (targetState != null) -it / 4 else it / 4 })
                                                },
                                                label = "folderDetailTransition"
                                            ) { targetDir ->
                                                if (targetDir == null) folderMasterPane() else folderDetailPane(targetDir)
                                            }
                                        }
                                    }
                                }
                            }

                            HomeTabId.PLAYLISTS -> {
                                val lowerQuery = searchQuery.lowercase().trim()
                                var smartDetailSortType by rememberSaveable { mutableStateOf("Mix") }
                                var smartDetailSortAsc by rememberSaveable { mutableStateOf(true) }
                                var smartMixRefreshNonce by remember { mutableIntStateOf(0) }
                                val smartLibrarySignature = remember(allSongs) {
                                    allSongs.map { "${it.data}|${it.isFavorite}|${it.dateModified}|${it.samplingRate}|${it.bitDepth}|${it.duration}" }
                                }
                                // Keep the current Smart Mix song list stable while playing tracks in it
                                // so incrementPlayCount / lastPlayed updates don't evict or reshuffle tracks mid-tap.
                                val resolvedSmartPlaylists = remember(smartLibrarySignature, smartMixRefreshNonce) {
                                    SmartMixPrefs.buildAll(context, allSongs)
                                }
                                val wikiCatalogTick by NeteaseMetadataRepository.metaCatalogTick.collectAsState()
                                var wikiCatalog by remember { mutableStateOf<Map<WikiCategoryGroup, List<WikiCategoryBucket>>>(emptyMap()) }
                                LaunchedEffect(allSongs, wikiCatalogTick) {
                                    wikiCatalog = withContext(Dispatchers.IO) {
                                        NeteaseMetadataRepository.buildWikiCategoryCatalog(context, allSongs)
                                    }
                                }
                                var playlistSummaries by remember { mutableStateOf<Map<Long, Triple<Int, List<Song>, Long>>>(emptyMap()) }
                                LaunchedEffect(allSongs, allPlaylistRefs, playlistDetailSortType, playlistDetailSortAsc) {
                                    playlistSummaries = withContext(Dispatchers.Default) {
                                        val songByPath = allSongs.associateBy { it.data }
                                        allPlaylistRefs.groupBy { it.playlistId }.mapValues { (_, refs) ->
                                            val songs = refs.mapNotNull { songByPath[it.songPath] }
                                            val sorted = sortSongsList(songs, playlistDetailSortType, playlistDetailSortAsc)
                                            // 提取最多 4 张不同专辑封面供 2×2 拼图，不再因前 4 首同专辑导致拼图失效
                                            val distinctCovers = sorted.distinctBy { it.album.ifBlank { it.data } }.take(4)
                                            val totalDur = sorted.sumOf { it.duration.coerceAtLeast(0L) }
                                            Triple(sorted.size, distinctCovers, totalDur)
                                        }
                                    }
                                }
                                val filteredPlaylists = remember(allPlaylists, playlistSummaries, lowerQuery, playlistSortType, playlistSortAsc) {
                                    val base = if (lowerQuery.isEmpty()) allPlaylists
                                    else allPlaylists.filter { it.name.lowercase().contains(lowerQuery) }
                                    val sorted = when (playlistSortType) {
                                        "Name" -> base.sortedBy { it.name.lowercase() }
                                        "Count" -> base.sortedBy { playlistSummaries[it.id]?.first ?: 0 }
                                        else -> base.sortedBy { it.createdAt }
                                    }
                                    if (playlistSortAsc) sorted else sorted.reversed()
                                }
                                val activeWikiTag = if (selectedPlaylist != null || selectedSmartRule != null) null
                                else selectedWikiTag
                                val activeSmartRule = if (selectedPlaylist != null || activeWikiTag != null) null
                                else selectedSmartRule ?: if (isDualPane && filteredPlaylists.isEmpty()) {
                                    resolvedSmartPlaylists.firstOrNull { it.songs.isNotEmpty() }?.rule
                                } else null
                                val activePlaylist = if (activeSmartRule != null || activeWikiTag != null) null
                                else if (isDualPane) selectedPlaylist ?: filteredPlaylists.firstOrNull() else selectedPlaylist
                                var wikiDetailSortType by rememberSaveable { mutableStateOf("Title") }
                                var wikiDetailSortAsc by rememberSaveable { mutableStateOf(true) }
                                var rawWikiTagSongs by remember { mutableStateOf<List<Song>>(emptyList()) }
                                LaunchedEffect(activeWikiTag, allSongs, wikiCatalogTick) {
                                    val tag = activeWikiTag
                                    rawWikiTagSongs = if (tag.isNullOrBlank()) emptyList()
                                    else withContext(Dispatchers.IO) {
                                        NeteaseMetadataRepository.findSongsByWikiTag(context, allSongs, tag)
                                    }
                                }
                                val activeWikiSongs = remember(rawWikiTagSongs, wikiDetailSortType, wikiDetailSortAsc) {
                                    sortSongsList(rawWikiTagSongs, wikiDetailSortType, wikiDetailSortAsc)
                                }
                                val rawPlaylistSongs by (activePlaylist?.let { dao.getSongsInPlaylist(it.id) }
                                    ?: kotlinx.coroutines.flow.flowOf(emptyList()))
                                    .collectAsState(initial = emptyList())
                                val activePlaylistSongs = remember(rawPlaylistSongs, playlistDetailSortType, playlistDetailSortAsc) {
                                    sortSongsList(rawPlaylistSongs, playlistDetailSortType, playlistDetailSortAsc)
                                }
                                val rawSmartSongs = remember(activeSmartRule, resolvedSmartPlaylists) {
                                    resolvedSmartPlaylists.firstOrNull { it.rule == activeSmartRule }?.songs.orEmpty()
                                }
                                val activeSmartSongs = remember(rawSmartSongs, smartDetailSortType, smartDetailSortAsc) {
                                    if (smartDetailSortType == "Mix") {
                                        if (smartDetailSortAsc) rawSmartSongs else rawSmartSongs.reversed()
                                    } else {
                                        sortSongsList(rawSmartSongs, smartDetailSortType, smartDetailSortAsc)
                                    }
                                }
                                LaunchedEffect(selectedPlaylist, allPlaylists, filteredPlaylists, activePlaylistSongs, activeSmartSongs, activeSmartRule, activeWikiTag, activeWikiSongs, isDualPane) {
                                    val cur = selectedPlaylist
                                    if (cur != null) {
                                        val latest = allPlaylists.firstOrNull { it.id == cur.id }
                                        if (latest == null) selectedPlaylist = null
                                        else if (isDualPane && filteredPlaylists.none { it.id == cur.id }) selectedPlaylist = null
                                        else if (latest.name != cur.name) selectedPlaylist = latest
                                    }
                                    val visible = when {
                                        activeWikiTag != null -> activeWikiSongs
                                        activeSmartRule != null -> activeSmartSongs
                                        else -> activePlaylistSongs
                                    }
                                    if (activeCurrentTabId == HomeTabId.PLAYLISTS && visible.isNotEmpty()) {
                                        currentVisibleSelectionList = visible
                                    }
                                }
                                BackHandler(enabled = !isDualPane && (selectedPlaylist != null || selectedSmartRule != null || selectedWikiTag != null) && activeCurrentTabId == HomeTabId.PLAYLISTS) {
                                    selectedPlaylist = null
                                    selectedSmartRuleName = null
                                    selectedWikiTag = null
                                }

                                fun formatPlaylistDuration(songs: List<Song>): String {
                                    val totalSec = songs.sumOf { it.duration.coerceAtLeast(0L) } / 1000L
                                    val hrs = totalSec / 3600L
                                    val mins = (totalSec % 3600L) / 60L
                                    val secs = totalSec % 60L
                                    return if (hrs > 0) String.format(Locale.US, "%d:%02d:%02d", hrs, mins, secs)
                                    else String.format(Locale.US, "%d:%02d", mins, secs)
                                }

                                val playlistMasterPane: @Composable () -> Unit = {
                                    val m3uImportLauncher = rememberLauncherForActivityResult(
                                        ActivityResultContracts.OpenDocument()
                                    ) { uri ->
                                        if (uri != null) {
                                            scope.launch {
                                                val (plName, addedCount) = MusicUtils.importM3uPlaylist(context, uri, dao)
                                                val msg = if (addedCount > 0) {
                                                    context.getString(R.string.m3u_imported_toast, plName, addedCount)
                                                } else {
                                                    context.getString(R.string.m3u_import_empty)
                                                }
                                                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                                            }
                                        }
                                    }
                                    var lastPlSort by remember { mutableStateOf("${playlistSortType}_${playlistSortAsc}") }
                                    LaunchedEffect(playlistSortType, playlistSortAsc) {
                                        val nextKey = "${playlistSortType}_${playlistSortAsc}"
                                        if (nextKey != lastPlSort) {
                                            lastPlSort = nextKey
                                            playlistListState.scrollToItem(0)
                                        }
                                    }
                                    val playlistActionsBar: @Composable () -> Unit = {
                                        val primary = MaterialTheme.colorScheme.primary
                                        val barGlass = rememberGlassSurfaceStyle(strong = false)
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 16.dp, vertical = 6.dp),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Surface(
                                                onClick = { showNewPlaylistDialog = true },
                                                shape = CircleShape,
                                                color = primary.copy(alpha = 0.16f),
                                                border = BorderStroke(0.75.dp, primary.copy(alpha = 0.36f))
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Icon(Icons.Default.Add, null, tint = primary, modifier = Modifier.size(16.dp))
                                                    Spacer(Modifier.width(5.dp))
                                                    Text(
                                                        stringResource(R.string.action_new_custom_playlist),
                                                        color = primary,
                                                        fontWeight = FontWeight.SemiBold,
                                                        fontSize = 13.sp,
                                                        maxLines = 1,
                                                        softWrap = false
                                                    )
                                                }
                                            }
                                            Spacer(Modifier.weight(1f))
                                            // 导入 M3U 改为紧凑玻璃图标键，不抢主位也不在平板双栏窄列中被截断
                                            TipIconButton(
                                                description = stringResource(R.string.action_import_m3u),
                                                onClick = { m3uImportLauncher.launch(arrayOf("audio/x-mpegurl", "application/vnd.apple.mpegurl", "*/*")) },
                                                modifier = Modifier
                                                    .size(40.dp)
                                                    .clip(CircleShape)
                                                    .background(barGlass.fill)
                                                    .border(0.75.dp, barGlass.border, CircleShape)
                                            ) {
                                                Icon(
                                                    Icons.Default.FileOpen,
                                                    stringResource(R.string.action_import_m3u),
                                                    tint = MaterialTheme.colorScheme.onSurface,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                            if (isDualPane) {
                                                SortDropdownButton(
                                                    sortType = playlistSortType,
                                                    isAscending = playlistSortAsc,
                                                    sortOptions = playlistSortOptions,
                                                    onSortChange = { t, a ->
                                                        playlistSortType = t; playlistSortAsc = a
                                                        prefs.edit().putString("playlist_sort_type", t).putBoolean("playlist_sort_asc", a).apply()
                                                    }
                                                )
                                            }
                                        }
                                    }
                                    fun formatDurationMs(totalMs: Long): String {
                                        val totalSec = totalMs / 1000L
                                        val hrs = totalSec / 3600L
                                        val mins = (totalSec % 3600L) / 60L
                                        val secs = totalSec % 60L
                                        return if (hrs > 0) String.format(Locale.US, "%d:%02d:%02d", hrs, mins, secs)
                                        else String.format(Locale.US, "%d:%02d", mins, secs)
                                    }
                                    LazyColumn(
                                        state = playlistListState,
                                        modifier = Modifier.fillMaxSize(),
                                        contentPadding = PaddingValues(top = 4.dp, bottom = 108.dp)
                                    ) {
                                        item(key = "playlist_actions", contentType = "playlist_actions") {
                                            playlistActionsBar()
                                        }
                                        item(key = "smart_playlists_shelf", contentType = "smart_shelf") {
                                            SmartPlaylistsShelf(
                                                smartPlaylists = resolvedSmartPlaylists,
                                                selectedRule = activeSmartRule,
                                                onSelect = { rule ->
                                                    selectedPlaylist = null
                                                    selectedWikiTag = null
                                                    selectedSmartRuleName = rule.name
                                                },
                                                onQuickPlay = { _, songs ->
                                                    if (songs.isNotEmpty()) startQueuePlayback(songs, shuffle = false)
                                                }
                                            )
                                        }
                                        if (wikiCatalog.isNotEmpty()) {
                                            item(key = "wiki_category_shelf", contentType = "wiki_shelf") {
                                                WikiCategoryShelf(
                                                    catalog = wikiCatalog,
                                                    selectedTag = activeWikiTag,
                                                    onSelectTag = { tag ->
                                                        selectedPlaylist = null
                                                        selectedSmartRuleName = null
                                                        selectedWikiTag = tag
                                                    },
                                                    onQuickPlay = { songs ->
                                                        if (songs.isNotEmpty()) startQueuePlayback(songs, shuffle = false)
                                                    }
                                                )
                                            }
                                        }
                                        if (filteredPlaylists.isEmpty()) {
                                            item(key = "empty_playlists_state", contentType = "empty_state") {
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(vertical = 24.dp),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    EmptyStateView(
                                                        icon = Icons.Filled.QueueMusic,
                                                        title = stringResource(R.string.empty_playlists_title),
                                                        subtitle = stringResource(R.string.empty_playlists_subtitle)
                                                    )
                                                }
                                            }
                                        } else {
                                            item(key = "my_playlists_section_header", contentType = "section_header") {
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 4.dp),
                                                    horizontalArrangement = Arrangement.SpaceBetween,
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Text(
                                                        text = stringResource(R.string.tab_playlists),
                                                        style = MaterialTheme.typography.titleMedium,
                                                        fontWeight = FontWeight.Bold,
                                                        color = MaterialTheme.colorScheme.onBackground
                                                    )
                                                    Text(
                                                        text = pluralStringResource(R.plurals.playlist_count_plural, filteredPlaylists.size, filteredPlaylists.size),
                                                        style = MaterialTheme.typography.labelMedium,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                                                        maxLines = 1,
                                                        softWrap = false
                                                    )
                                                }
                                            }
                                            items(filteredPlaylists, key = { it.id }, contentType = { "playlist_row" }) { playlist ->
                                                val summary = playlistSummaries[playlist.id]
                                                val count = summary?.first ?: 0
                                                val covers = summary?.second ?: emptyList()
                                                val durationStr = formatDurationMs(summary?.third ?: 0L)
                                                PlaylistRow(
                                                    name = playlist.name,
                                                    subtitle = pluralStringResource(R.plurals.tracks_summary_stats_plural, count, count, durationStr),
                                                    coverSong = covers.firstOrNull(),
                                                    coverSongs = covers,
                                                    isSelected = isDualPane && activeSmartRule == null && activeWikiTag == null && activePlaylist?.id == playlist.id,
                                                    onClick = {
                                                        selectedSmartRuleName = null
                                                        selectedWikiTag = null
                                                        selectedPlaylist = playlist
                                                    },
                                                    onRename = {
                                                        playlistToRename = playlist
                                                        renamePlaylistText = playlist.name
                                                    },
                                                    onDelete = { playlistToDelete = playlist }
                                                )
                                            }
                                        }
                                    }
                                }

                                val smartDetailSortOptions = listOf("Mix" to stringResource(R.string.sort_by_mix_order)) + albumDetailSortOptions
                                val smartPlaylistDetailPane: @Composable (SmartPlaylistRule) -> Unit = { targetRule ->
                                    val targetRawSongs = remember(targetRule, resolvedSmartPlaylists) {
                                        resolvedSmartPlaylists.firstOrNull { it.rule == targetRule }?.songs.orEmpty()
                                    }
                                    val targetSmartSongs = remember(targetRawSongs, smartDetailSortType, smartDetailSortAsc) {
                                        if (smartDetailSortType == "Mix") {
                                            if (smartDetailSortAsc) targetRawSongs else targetRawSongs.reversed()
                                        } else {
                                            sortSongsList(targetRawSongs, smartDetailSortType, smartDetailSortAsc)
                                        }
                                    }
                                    val durationText = remember(targetSmartSongs) { formatPlaylistDuration(targetSmartSongs) }
                                    val smartTitle = stringResource(targetRule.titleRes)
                                    val excludedCount = remember(targetRule, smartMixRefreshNonce) {
                                        SmartMixPrefs.getExcluded(context, targetRule).size
                                    }
                                    CollectionDetailView(
                                        title = smartTitle,
                                        subtitle = stringResource(targetRule.subtitleRes),
                                        statsText = pluralStringResource(R.plurals.tracks_summary_stats_plural, targetSmartSongs.size, targetSmartSongs.size, durationText),
                                        coverSong = targetSmartSongs.firstOrNull(),
                                        coverSongs = targetSmartSongs,
                                        songs = targetSmartSongs,
                                        currentAudioPath = currentAudioPath,
                                        isPlaying = isPlaying,
                                        allowMarquee = allowMarquee,
                                        isArtistAvatar = false,
                                        fallbackIcon = targetRule.icon,
                                        sortType = smartDetailSortType,
                                        isAscending = smartDetailSortAsc,
                                        sortOptions = smartDetailSortOptions,
                                        showBackButton = !isDualPane,
                                        selectionMode = isMultiSelectMode,
                                        selectedPaths = selectedSongPaths,
                                        onToggleSelect = { song ->
                                            selectedSongPaths = if (song.data in selectedSongPaths) selectedSongPaths - song.data else selectedSongPaths + song.data
                                        },
                                        onStartMultiSelect = { song ->
                                            isMultiSelectMode = true
                                            selectedSongPaths = setOf(song.data)
                                        },
                                        onSortChange = { type, asc ->
                                            smartDetailSortType = type
                                            smartDetailSortAsc = asc
                                        },
                                        headerActions = {
                                            var smartMoreExpanded by remember { mutableStateOf(false) }
                                            TipIconButton(
                                                description = stringResource(R.string.action_refresh_mix),
                                                onClick = {
                                                    SmartMixPrefs.rerollSeed(context, targetRule)
                                                    smartMixRefreshNonce++
                                                    Toast.makeText(
                                                        context,
                                                        context.getString(R.string.smart_mix_rerolled_toast, smartTitle),
                                                        Toast.LENGTH_SHORT
                                                    ).show()
                                                }
                                            ) {
                                                Icon(Icons.Filled.Casino, stringResource(R.string.action_refresh_mix))
                                            }
                                            Box {
                                                TipIconButton(
                                                    description = stringResource(R.string.menu_label),
                                                    onClick = { smartMoreExpanded = true }
                                                ) {
                                                    Icon(Icons.Filled.MoreVert, stringResource(R.string.menu_label))
                                                }
                                                val menuGlass = rememberGlassSurfaceStyle(strong = true)
                                                DropdownMenu(
                                                    expanded = smartMoreExpanded,
                                                    onDismissRequest = { smartMoreExpanded = false },
                                                    shape = RoundedCornerShape(16.dp),
                                                    containerColor = menuGlass.fill,
                                                    border = BorderStroke(0.75.dp, menuGlass.border),
                                                    shadowElevation = 0.dp,
                                                    tonalElevation = 0.dp
                                                ) {
                                                    if (excludedCount > 0) {
                                                        DropdownMenuItem(
                                                            text = { Text(stringResource(R.string.smart_mix_restore_excluded, excludedCount)) },
                                                            leadingIcon = { Icon(Icons.Filled.RestoreFromTrash, null) },
                                                            onClick = {
                                                                smartMoreExpanded = false
                                                                SmartMixPrefs.clearExcluded(context, targetRule)
                                                                smartMixRefreshNonce++
                                                                Toast.makeText(
                                                                    context,
                                                                    context.getString(R.string.smart_mix_restored_toast),
                                                                    Toast.LENGTH_SHORT
                                                                ).show()
                                                            }
                                                        )
                                                    }
                                                    DropdownMenuItem(
                                                        text = { Text(stringResource(R.string.action_save_as_playlist)) },
                                                        leadingIcon = { Icon(Icons.Filled.PlaylistAddCheck, null) },
                                                        enabled = targetSmartSongs.isNotEmpty(),
                                                        onClick = {
                                                            smartMoreExpanded = false
                                                            val snapshot = targetSmartSongs.toList()
                                                            scope.launch(Dispatchers.IO) {
                                                                val newId = dao.createPlaylist(Playlist(name = smartTitle))
                                                                dao.addSongsToPlaylist(snapshot.map { PlaylistSong(playlistId = newId, songPath = it.data) })
                                                                val created = dao.getAllPlaylistsSync().firstOrNull { it.id == newId }
                                                                withContext(Dispatchers.Main) {
                                                                    Toast.makeText(
                                                                        context,
                                                                        context.getString(R.string.smart_playlist_saved_toast, smartTitle, snapshot.size),
                                                                        Toast.LENGTH_SHORT
                                                                    ).show()
                                                                    if (created != null) {
                                                                        selectedSmartRuleName = null
                                                                        selectedPlaylist = created
                                                                    }
                                                                }
                                                            }
                                                        }
                                                    )
                                                    DropdownMenuItem(
                                                        text = { Text(stringResource(R.string.action_export_playlist)) },
                                                        leadingIcon = { Icon(Icons.Default.FileDownload, null) },
                                                        enabled = targetSmartSongs.isNotEmpty(),
                                                        onClick = {
                                                            smartMoreExpanded = false
                                                            scope.launch {
                                                                val file = MusicUtils.exportPlaylistToM3U(context, smartTitle, targetSmartSongs)
                                                                val msg = if (file != null) context.getString(R.string.playlist_exported_to, file.name) else context.getString(R.string.export_failed)
                                                                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                                                            }
                                                        }
                                                    )
                                                }
                                            }
                                        },
                                        emptyActionLabel = if (excludedCount > 0) stringResource(R.string.smart_mix_restore_excluded, excludedCount) else null,
                                        onEmptyAction = if (excludedCount > 0) {
                                            {
                                                SmartMixPrefs.clearExcluded(context, targetRule)
                                                smartMixRefreshNonce++
                                            }
                                        } else null,
                                        onBack = { selectedSmartRuleName = null },
                                        onPlayAll = { startQueuePlayback(targetSmartSongs, shuffle = false) },
                                        onShuffleAll = { startQueuePlayback(targetSmartSongs, shuffle = true) },
                                        onSongClick = { song, index ->
                                            val safeIdx = targetSmartSongs.indexOfFirst { it.data == song.data }.takeIf { it >= 0 } ?: index
                                            onSongClickAction(song, safeIdx, targetSmartSongs)
                                        },
                                        onPlayNext = onSongPlayNextAction,
                                        onAddToPlaylist = { songToAddToPlaylist = it },
                                        onDelete = onSongDeleteAction,
                                        onRemoveFromCollection = { song ->
                                            SmartMixPrefs.excludeTrack(context, targetRule, song.data)
                                            smartMixRefreshNonce++
                                            Toast.makeText(
                                                context,
                                                context.getString(R.string.smart_mix_track_excluded, song.title),
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        },
                                        onShareSong = { songToShareCard = it },
                                        onShareToNearby = { song ->
                                            scope.launch {
                                                val liveDevices = NsdHelper.discovered.value
                                                if (liveDevices.isEmpty()) {
                                                    Toast.makeText(context, context.getString(R.string.no_nearby_devices), Toast.LENGTH_SHORT).show()
                                                } else {
                                                    songsToShareToNearby = listOf(song)
                                                }
                                            }
                                        },
                                        onRequestImportLrc = { target ->
                                            lrcPickerTargetSong = target
                                            singleLrcPickerLauncher.launch("*/*")
                                        }
                                    )
                                }

                                val playlistDetailPane: @Composable (Playlist) -> Unit = { targetPlaylist ->
                                    val durationText = remember(activePlaylistSongs) { formatPlaylistDuration(activePlaylistSongs) }
                                    val sdf = remember { java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.getDefault()) }
                                    CollectionDetailView(
                                        title = targetPlaylist.name,
                                        subtitle = "",
                                        statsText = pluralStringResource(R.plurals.tracks_summary_stats_plural, activePlaylistSongs.size, activePlaylistSongs.size, durationText),
                                        coverSong = activePlaylistSongs.firstOrNull(),
                                        coverSongs = activePlaylistSongs,
                                        songs = activePlaylistSongs,
                                        currentAudioPath = currentAudioPath,
                                        isPlaying = isPlaying,
                                        allowMarquee = allowMarquee,
                                        isArtistAvatar = false,
                                        fallbackIcon = Icons.Filled.QueueMusic,
                                        sortType = playlistDetailSortType,
                                        isAscending = playlistDetailSortAsc,
                                        sortOptions = albumDetailSortOptions,
                                        showBackButton = !isDualPane,
                                        selectionMode = isMultiSelectMode,
                                        selectedPaths = selectedSongPaths,
                                        onToggleSelect = { song ->
                                            selectedSongPaths = if (song.data in selectedSongPaths) selectedSongPaths - song.data else selectedSongPaths + song.data
                                        },
                                        onStartMultiSelect = { song ->
                                            isMultiSelectMode = true
                                            selectedSongPaths = setOf(song.data)
                                        },
                                        onSortChange = { type, asc ->
                                            playlistDetailSortType = type
                                            playlistDetailSortAsc = asc
                                            prefs.edit()
                                                .putString("playlist_detail_sort_type", type)
                                                .putBoolean("playlist_detail_sort_asc", asc)
                                                .apply()
                                        },
                                        headerActions = {
                                            var plMoreExpanded by remember { mutableStateOf(false) }
                                            Box {
                                                TipIconButton(
                                                    description = stringResource(R.string.menu_label),
                                                    onClick = { plMoreExpanded = true }
                                                ) {
                                                    Icon(Icons.Filled.MoreVert, stringResource(R.string.menu_label))
                                                }
                                                val menuGlass = rememberGlassSurfaceStyle(strong = true)
                                                DropdownMenu(
                                                    expanded = plMoreExpanded,
                                                    onDismissRequest = { plMoreExpanded = false },
                                                    shape = RoundedCornerShape(16.dp),
                                                    containerColor = menuGlass.fill,
                                                    border = BorderStroke(0.75.dp, menuGlass.border),
                                                    shadowElevation = 0.dp,
                                                    tonalElevation = 0.dp
                                                ) {
                                                    DropdownMenuItem(
                                                        text = { Text(stringResource(R.string.action_add_songs)) },
                                                        leadingIcon = { Icon(Icons.Filled.PlaylistAdd, null) },
                                                        onClick = {
                                                            plMoreExpanded = false
                                                            playlistToBatchAdd = targetPlaylist
                                                        }
                                                    )
                                                    DropdownMenuItem(
                                                        text = { Text(stringResource(R.string.action_rename_playlist)) },
                                                        leadingIcon = { Icon(Icons.Outlined.Edit, null) },
                                                        onClick = {
                                                            plMoreExpanded = false
                                                            playlistToRename = targetPlaylist
                                                            renamePlaylistText = targetPlaylist.name
                                                        }
                                                    )
                                                    DropdownMenuItem(
                                                        text = { Text(stringResource(R.string.action_export_playlist)) },
                                                        leadingIcon = { Icon(Icons.Default.FileDownload, null) },
                                                        onClick = {
                                                            plMoreExpanded = false
                                                            scope.launch {
                                                                val file = MusicUtils.exportPlaylistToM3U(context, targetPlaylist.name, activePlaylistSongs)
                                                                if (file != null) {
                                                                    Toast.makeText(context, context.getString(R.string.playlist_exported_to, file.name), Toast.LENGTH_LONG).show()
                                                                } else {
                                                                    Toast.makeText(context, context.getString(R.string.export_failed), Toast.LENGTH_SHORT).show()
                                                                }
                                                            }
                                                        }
                                                    )
                                                }
                                            }
                                        },
                                        emptyActionLabel = stringResource(R.string.action_add_songs),
                                        onEmptyAction = { playlistToBatchAdd = targetPlaylist },
                                        onBack = { selectedPlaylist = null },
                                        onPlayAll = { startQueuePlayback(activePlaylistSongs, shuffle = false) },
                                        onShuffleAll = { startQueuePlayback(activePlaylistSongs, shuffle = true) },
                                        onSongClick = { song, index -> onSongClickAction(song, index, activePlaylistSongs) },
                                        onPlayNext = onSongPlayNextAction,
                                        onAddToPlaylist = { songToAddToPlaylist = it },
                                        onDelete = onSongDeleteAction,
                                        onRemoveFromCollection = { song ->
                                            scope.launch(Dispatchers.IO) {
                                                dao.removeSongFromPlaylist(targetPlaylist.id, song.data)
                                                withContext(Dispatchers.Main) {
                                                    Toast.makeText(context, context.getString(R.string.removed_from_playlist), Toast.LENGTH_SHORT).show()
                                                }
                                            }
                                        },
                                        onShareSong = { songToShareCard = it },
                                        onShareToNearby = { song ->
                                            scope.launch {
                                                val liveDevices = NsdHelper.discovered.value
                                                if (liveDevices.isEmpty()) {
                                                    Toast.makeText(context, context.getString(R.string.no_nearby_devices), Toast.LENGTH_SHORT).show()
                                                } else {
                                                    songsToShareToNearby = listOf(song)
                                                }
                                            }
                                        },
                                        onRequestImportLrc = { target ->
                                            lrcPickerTargetSong = target
                                            singleLrcPickerLauncher.launch("*/*")
                                        }
                                    )
                                }

                                val wikiTagDetailPane: @Composable (String) -> Unit = { targetTag ->
                                    val displayTitle = wikiTagDisplayLabel(targetTag)
                                    val durationText = remember(activeWikiSongs) { formatPlaylistDuration(activeWikiSongs) }
                                    CollectionDetailView(
                                        title = displayTitle,
                                        subtitle = stringResource(R.string.wiki_tag_collection_subtitle),
                                        statsText = pluralStringResource(R.plurals.tracks_summary_stats_plural, activeWikiSongs.size, activeWikiSongs.size, durationText),
                                        coverSong = activeWikiSongs.firstOrNull(),
                                        coverSongs = activeWikiSongs,
                                        songs = activeWikiSongs,
                                        currentAudioPath = currentAudioPath,
                                        isPlaying = isPlaying,
                                        allowMarquee = allowMarquee,
                                        isArtistAvatar = false,
                                        fallbackIcon = Icons.Filled.QueueMusic,
                                        sortType = wikiDetailSortType,
                                        isAscending = wikiDetailSortAsc,
                                        sortOptions = albumDetailSortOptions,
                                        showBackButton = !isDualPane,
                                        selectionMode = isMultiSelectMode,
                                        selectedPaths = selectedSongPaths,
                                        onToggleSelect = { song ->
                                            selectedSongPaths = if (song.data in selectedSongPaths) selectedSongPaths - song.data else selectedSongPaths + song.data
                                        },
                                        onStartMultiSelect = { song ->
                                            isMultiSelectMode = true
                                            selectedSongPaths = setOf(song.data)
                                        },
                                        onSortChange = { type, asc ->
                                            wikiDetailSortType = type
                                            wikiDetailSortAsc = asc
                                        },
                                        headerActions = {
                                            var wikiMoreExpanded by remember { mutableStateOf(false) }
                                            Box {
                                                TipIconButton(
                                                    description = stringResource(R.string.menu_label),
                                                    onClick = { wikiMoreExpanded = true }
                                                ) {
                                                    Icon(Icons.Filled.MoreVert, stringResource(R.string.menu_label))
                                                }
                                                val menuGlass = rememberGlassSurfaceStyle(strong = true)
                                                DropdownMenu(
                                                    expanded = wikiMoreExpanded,
                                                    onDismissRequest = { wikiMoreExpanded = false },
                                                    shape = RoundedCornerShape(16.dp),
                                                    containerColor = menuGlass.fill,
                                                    border = BorderStroke(0.75.dp, menuGlass.border),
                                                    shadowElevation = 0.dp,
                                                    tonalElevation = 0.dp
                                                ) {
                                                    DropdownMenuItem(
                                                        text = { Text(stringResource(R.string.action_save_as_playlist)) },
                                                        leadingIcon = { Icon(Icons.Filled.PlaylistAddCheck, null) },
                                                        enabled = activeWikiSongs.isNotEmpty(),
                                                        onClick = {
                                                            wikiMoreExpanded = false
                                                            val snapshot = activeWikiSongs.toList()
                                                            scope.launch(Dispatchers.IO) {
                                                                val newId = dao.createPlaylist(Playlist(name = displayTitle))
                                                                dao.addSongsToPlaylist(snapshot.map { PlaylistSong(playlistId = newId, songPath = it.data) })
                                                                val created = dao.getAllPlaylistsSync().firstOrNull { it.id == newId }
                                                                withContext(Dispatchers.Main) {
                                                                    Toast.makeText(
                                                                        context,
                                                                        context.getString(R.string.smart_playlist_saved_toast, displayTitle, snapshot.size),
                                                                        Toast.LENGTH_SHORT
                                                                    ).show()
                                                                    if (created != null) {
                                                                        selectedWikiTag = null
                                                                        selectedSmartRuleName = null
                                                                        selectedPlaylist = created
                                                                    }
                                                                }
                                                            }
                                                        }
                                                    )
                                                    DropdownMenuItem(
                                                        text = { Text(stringResource(R.string.action_export_playlist)) },
                                                        leadingIcon = { Icon(Icons.Default.FileDownload, null) },
                                                        enabled = activeWikiSongs.isNotEmpty(),
                                                        onClick = {
                                                            wikiMoreExpanded = false
                                                            scope.launch {
                                                                val file = MusicUtils.exportPlaylistToM3U(context, displayTitle, activeWikiSongs)
                                                                val msg = if (file != null) context.getString(R.string.playlist_exported_to, file.name) else context.getString(R.string.export_failed)
                                                                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                                                            }
                                                        }
                                                    )
                                                }
                                            }
                                        },
                                        onBack = { selectedWikiTag = null },
                                        onPlayAll = { startQueuePlayback(activeWikiSongs, shuffle = false) },
                                        onShuffleAll = { startQueuePlayback(activeWikiSongs, shuffle = true) },
                                        onSongClick = { song, index ->
                                            val safeIdx = activeWikiSongs.indexOfFirst { it.data == song.data }.takeIf { it >= 0 } ?: index
                                            onSongClickAction(song, safeIdx, activeWikiSongs)
                                        },
                                        onPlayNext = onSongPlayNextAction,
                                        onAddToPlaylist = { songToAddToPlaylist = it },
                                        onDelete = onSongDeleteAction,
                                        onShareSong = { songToShareCard = it },
                                        onShareToNearby = { song ->
                                            scope.launch {
                                                val liveDevices = NsdHelper.discovered.value
                                                if (liveDevices.isEmpty()) {
                                                    Toast.makeText(context, context.getString(R.string.no_nearby_devices), Toast.LENGTH_SHORT).show()
                                                } else {
                                                    songsToShareToNearby = listOf(song)
                                                }
                                            }
                                        },
                                        onRequestImportLrc = { target ->
                                            lrcPickerTargetSong = target
                                            singleLrcPickerLauncher.launch("*/*")
                                        }
                                    )
                                }

                                AnimatedContent(
                                    targetState = isDualPane,
                                    transitionSpec = {
                                        fadeIn(tween(240, easing = FastOutSlowInEasing)) togetherWith fadeOut(tween(160))
                                    },
                                    label = "playlistPaneModeTransition"
                                ) { dual ->
                                if (dual) {
                                    val dualDetailKey: Any? = activeWikiTag ?: activeSmartRule ?: activePlaylist
                                    Row(modifier = Modifier.fillMaxSize()) {
                                        Box(modifier = Modifier.weight(0.42f).fillMaxHeight()) { playlistMasterPane() }
                                        VerticalDivider(color = Color.White.copy(alpha = 0.08f))
                                        Box(modifier = Modifier.weight(0.58f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                                            AnimatedContent(
                                                targetState = dualDetailKey,
                                                transitionSpec = {
                                                    (fadeIn(tween(220, easing = FastOutSlowInEasing)) +
                                                        slideInVertically(tween(240, easing = FastOutSlowInEasing)) { it / 28 }) togetherWith
                                                        fadeOut(tween(150))
                                                },
                                                label = "playlistDualDetail"
                                            ) { target ->
                                                when (target) {
                                                    is String -> wikiTagDetailPane(target)
                                                    is SmartPlaylistRule -> smartPlaylistDetailPane(target)
                                                    is Playlist -> playlistDetailPane(target)
                                                    else -> EmptyStateView(
                                                        icon = Icons.Filled.QueueMusic,
                                                        title = stringResource(R.string.empty_playlists_title),
                                                        subtitle = stringResource(R.string.empty_playlists_subtitle)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                } else {
                                    val detailKey: Any? = selectedWikiTag ?: selectedSmartRule ?: selectedPlaylist
                                    AnimatedContent(
                                        targetState = detailKey,
                                        transitionSpec = {
                                            (fadeIn(tween(200)) + slideInHorizontally(tween(240)) { if (targetState != null) it / 4 else -it / 4 }) togetherWith
                                                (fadeOut(tween(150)) + slideOutHorizontally(tween(200)) { if (targetState != null) -it / 4 else it / 4 })
                                        },
                                        label = "playlistDetailTransition"
                                    ) { target ->
                                        when (target) {
                                            is String -> wikiTagDetailPane(target)
                                            is SmartPlaylistRule -> smartPlaylistDetailPane(target)
                                            is Playlist -> playlistDetailPane(target)
                                            else -> playlistMasterPane()
                                        }
                                    }
                                }
                                }
                            }

                            HomeTabId.HISTORY -> {
                                HistoryScreen(
                                    onPlaySong = { song, list ->
                                        val idx = list.indexOfFirst { it.data == song.data }.coerceAtLeast(0)
                                        onSongClickAction(song, idx, list)
                                    }
                                )
                            }
                        }
                    }

                    // Single persistent HorizontalPager across BOTH Portrait & Tablet Landscape:
                    // rotating never unmounts song lists or resets scroll (rail slides smoothly while songs stay mounted!).
                    HorizontalPager(
                        state = pagerState,
                        key = { idx -> visibleTabIds.getOrNull(idx)?.name ?: idx },
                        beyondViewportPageCount = 1,
                        userScrollEnabled = !isWideNav,
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        verticalAlignment = Alignment.Top
                    ) { pageIndex ->
                        renderTabPage(pageIndex)
                    }
                } // hasPermission else
            } // Column
        } // Row
        } // Backdrop source Box

            // 真正悬浮于列表内容之上的 Liquid Glass 迷你播放器 / 批量栏（平板横竖屏切换时与左侧导航栏同步丝滑过渡）
            val miniStartPad by animateDpAsState(
                targetValue = if (isWideNav) 220.dp else 0.dp,
                animationSpec = tween(280, easing = FastOutSlowInEasing),
                label = "miniWideStartPad"
            )
            val miniMaxWidth by animateDpAsState(
                targetValue = if (isWideNav) 680.dp else 1200.dp,
                animationSpec = tween(280, easing = FastOutSlowInEasing),
                label = "miniWideMaxW"
            )
            CompositionLocalProvider(LocalAuralisBackdrop provides homeBackdropState) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .navigationBarsPadding(),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .padding(start = miniStartPad)
                            .widthIn(max = miniMaxWidth)
                            .fillMaxWidth()
                    ) {
                        bottomOverlayBar()
                    }
                }
            }
        } // Box (ambient background)
    } // Scaffold

    // ── 全屏播放器覆盖在 Scaffold 上面 ──
    var predictiveBackProgress by remember { mutableFloatStateOf(0f) }
    AnimatedContent(
        targetState = showFullScreenPlayer && currentTitle != null,
        transitionSpec = {
            if (isWideNav) {
                // Tablet landscape: crisp Apple-Music-style spatial zoom-fade so shared cover glides directly to center without drifting over the left queue
                if (targetState) {
                    (fadeIn(tween(220, easing = FastOutSlowInEasing)) +
                        scaleIn(initialScale = 0.95f, animationSpec = tween(260, easing = FastOutSlowInEasing)))
                        .togetherWith(fadeOut(tween(160)))
                } else {
                    fadeIn(tween(200)).togetherWith(
                        fadeOut(tween(180, easing = FastOutSlowInEasing)) +
                            scaleOut(targetScale = 0.96f, animationSpec = tween(220, easing = FastOutSlowInEasing))
                    )
                }
            } else {
                if (targetState) {
                    (slideInVertically(initialOffsetY = { it }, animationSpec = tween(380, easing = FastOutSlowInEasing)) + fadeIn(tween(300))).togetherWith(fadeOut(tween(180)))
                } else {
                    fadeIn(tween(260)).togetherWith(slideOutVertically(targetOffsetY = { it }, animationSpec = tween(340, easing = FastOutSlowInEasing)) + fadeOut(tween(240)))
                }
            }
        },
        label = "screenTransition"
    ) { isVisible ->
        if (isVisible) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val p = predictiveBackProgress.coerceIn(0f, 1f)
                        if (p > 0f) {
                            val s = 1f - p * 0.08f
                            scaleX = s
                            scaleY = s
                            translationY = p * 90f
                            alpha = 1f - p * 0.15f
                        }
                    }
            ) {
                PredictiveBackHandler(enabled = true) { progressFlow ->
                    try {
                        progressFlow.collect { backEvent ->
                            predictiveBackProgress = backEvent.progress
                        }
                        predictiveBackProgress = 0f
                        showFullScreenPlayer = false
                    } catch (_: CancellationException) {
                        predictiveBackProgress = 0f
                    }
                }
                FullScreenPlayer(
                    title = currentTitle ?: lastShownTitle, artist = currentArtist ?: stringResource(R.string.unknown_artist),
                    isPlaying = isPlaying, artwork = currentArtwork, audioPath = currentAudioPath,
                    mediaController = mediaController, repeatMode = repeatMode, shuffleMode = shuffleMode,
                    sleepTimerSeconds = sleepTimerSeconds, audioManager = audioManager,
                    isFavorite = isFavorite,
                    onFavoriteClick = { scope.launch { dao.updateFavoriteStatus(currentAudioPath, !isFavorite) } },
                    onSleepTimerClick = { showSleepTimerDialog = true },
                    onBackClick = { showFullScreenPlayer = false },
                    onArtistClick = { clickedArtist ->
                        val hasMatch = allSongs.any { song ->
                            if (prefs.getBoolean("split_multi_artists", true)) {
                                ArtistSplitter.split(song.artist).any { it.equals(clickedArtist, ignoreCase = true) }
                            } else {
                                song.artist == clickedArtist
                            }
                        }
                        showFullScreenPlayer = false
                        if (hasMatch) {
                            searchQuery = ""
                            selectedArtistName = clickedArtist
                            navigateToTabId(HomeTabId.ARTISTS)
                        } else {
                            searchQuery = clickedArtist
                        }
                    },
                    onSetSleepTimer = { sleepTimerSeconds = it },
                    coverSharedModifier = run {
                        val isFsVinyl = coverStyleFromKey(rememberPrefString(prefs, "cover_style", "card")) == CoverStyle.VINYL
                        val fsClip = if (isFsVinyl) CircleShape else RoundedCornerShape(18.dp)
                        val fsBoundsTransform = BoundsTransform { _, _ ->
                            spring(dampingRatio = 0.90f, stiffness = 580f)
                        }
                        if (isFsVinyl) {
                            Modifier.sharedBounds(
                                sharedContentState = rememberSharedContentState(key = "playerCover"),
                                animatedVisibilityScope = this@AnimatedContent,
                                enter = fadeIn(tween(180)),
                                exit = fadeOut(tween(150)),
                                boundsTransform = fsBoundsTransform,
                                resizeMode = SharedTransitionScope.ResizeMode.ScaleToBounds(ContentScale.Crop, Alignment.Center),
                                clipInOverlayDuringTransition = OverlayClip(fsClip)
                            )
                        } else {
                            Modifier.sharedElement(
                                rememberSharedContentState(key = "playerCover"),
                                animatedVisibilityScope = this@AnimatedContent,
                                boundsTransform = fsBoundsTransform,
                                clipInOverlayDuringTransition = OverlayClip(fsClip)
                            )
                        }
                    },
                    allSongs = allSongs,
                    onPlayLocalSong = { matched ->
                        val idx = allSongs.indexOfFirst { it.data == matched.data }
                        val q = if (idx >= 0) allSongs else listOf(matched)
                        onSongClickAction(matched, idx.coerceAtLeast(0), q)
                    },
                    onPlayNextSong = onSongPlayNextAction,
                    onWikiTagClick = { tag ->
                        showFullScreenPlayer = false
                        searchQuery = ""
                        selectedPlaylist = null
                        selectedSmartRuleName = null
                        selectedWikiTag = tag
                        navigateToTabId(HomeTabId.PLAYLISTS)
                    },
                    onOpenNearbyDevices = {
                        showFullScreenPlayer = false
                        showNearbyScreen = true
                    }
                )
            }
        }
    }
    } // SharedTransitionLayout
    if (showHomeEqDialog) EqDialog(onDismiss = { showHomeEqDialog = false })

    val receivedNfcTrack by NfcSongShareManager.pendingReceivedTrack.collectAsState()
    receivedNfcTrack?.let { payload ->
        val localMatch = remember(payload, allSongs) {
            NfcSongShareManager.findLocalLibraryMatch(allSongs, payload)
        }
        NfcReceivedTrackCardDialog(
            payload = payload,
            localMatch = localMatch,
            dialogGlassFill = dialogGlassFill,
            onPlayLocal = { matched ->
                NfcSongShareManager.consumeReceivedTrack()
                val matchIdx = allSongs.indexOfFirst { it.data == matched.data }
                val queue = if (matchIdx >= 0) allSongs else listOf(matched)
                onSongClickAction(matched, matchIdx.coerceAtLeast(0), queue)
                showFullScreenPlayer = true
            },
            onSearchLibrary = { cleanTitle ->
                NfcSongShareManager.consumeReceivedTrack()
                searchQuery = cleanTitle
                showFullScreenPlayer = false
            },
            onDismiss = { NfcSongShareManager.consumeReceivedTrack() }
        )
    }

    BackHandler(enabled = searchQuery.isNotEmpty() && !showFullScreenPlayer) { searchQuery = "" }

    AnimatedContent(
        targetState = showSettingsScreen,
        modifier = backdropBlurModifier,
        transitionSpec = {
            if (targetState) {
                slideInHorizontally { it }.togetherWith(slideOutHorizontally { -it / 3 })
            } else {
                slideInHorizontally { -it / 3 }.togetherWith(slideOutHorizontally { it })
            }
        }, label = "settingsTransition"
    ) { showSettings ->
        if (showSettings) {
            BackHandler(enabled = !showSleepTimerDialog && !showOutputDeviceSheet) { showSettingsScreen = false }
            Box(modifier = Modifier.fillMaxSize().auralisBackdropSource(settingsBackdropState)) {
                SettingsScreen(
                onBack = { showSettingsScreen = false },
                enableReplayGain = enableReplayGain,
                onReplayGainChange = {
                    enableReplayGain = it
                    prefs.edit().putBoolean("enable_replay_gain", it).apply()
                    if (!it) mediaController?.setVolume(1.0f)
                },
                enableBitPerfect = enableBitPerfect,
                onBitPerfectChange = {
                    val wasOffload = enableOffload
                    enableBitPerfect = it
                    if (it && enableOffload) enableOffload = false
                    prefs.edit().apply {
                        putBoolean("enable_bit_perfect", it)
                        if (it) putBoolean("enable_offload", false)
                    }.apply()
                    PlaybackService.instance?.applyUsbBitPerfectSetting(it)
                    if (it && wasOffload) {
                        Toast.makeText(context, context.getString(R.string.offload_auto_disabled_by_bitperfect), Toast.LENGTH_SHORT).show()
                    }
                },
                enableOffload = enableOffload,
                onOffloadChange = {
                    val wasBitPerfect = enableBitPerfect
                    enableOffload = it
                    if (it && enableBitPerfect) enableBitPerfect = false
                    prefs.edit().apply {
                        putBoolean("enable_offload", it)
                        if (it) putBoolean("enable_bit_perfect", false)
                    }.apply()
                    PlaybackService.instance?.applyOffloadSetting(it)
                    if (it && wasBitPerfect) {
                        Toast.makeText(context, context.getString(R.string.bitperfect_auto_disabled_by_offload), Toast.LENGTH_SHORT).show()
                    }
                },
                isPcMode = isPcMode,
                onPcModeChange = {
                    if (it) {
                        scope.launch(Dispatchers.IO) { PcAudioReceiver.startListening() }
                        isPcMode = true
                    } else {
                        PcAudioReceiver.stop()
                        isPcMode = false
                    }
                },
                pcServerIp = pcServerIp,
                onPcServerIpChange = { pcServerIp = it; prefs.edit().putString("server_ip", it).apply() },

                // 修复：补上了这两个参数！
                savedFolderUriStr = savedFolderUriStr,
                onPickFolder = { folderPickerLauncher.launch(null) },

                allowedFolders = allowedFolders,
                onFolderAdded = { folder ->
                    val newSet = allowedFolders.toMutableSet().apply { add(folder) }
                    allowedFolders = newSet
                    prefs.edit().putStringSet("allowed_folders", newSet).apply()
                    scope.launch { MusicUtils.syncLocalMusicToDatabase(context, dao, newSet) }
                },
                onFolderRemoved = { folder ->
                    val newSet = allowedFolders.toMutableSet().apply { remove(folder) }
                    allowedFolders = newSet
                    prefs.edit().putStringSet("allowed_folders", newSet).apply()
                    scope.launch { MusicUtils.syncLocalMusicToDatabase(context, dao, newSet) }
                },
                onRescanLibrary = {
                    libraryViewModel.deepRescanLibrary(
                        allowedFolders = allowedFolders,
                        onStarted = {
                            Toast.makeText(context, context.getString(R.string.deep_scan_started), Toast.LENGTH_SHORT).show()
                        },
                        onFinished = {
                            Toast.makeText(context, context.getString(R.string.deep_scan_done), Toast.LENGTH_LONG).show()
                        }
                    )
                },
                onBatchImportLrc = { batchLrcPicker.launch(arrayOf("*/*")) },
                onImportAudioFile = { importAudioFilesLauncher.launch(arrayOf("*/*")) },
                onShowSleepTimer = { showSleepTimerDialog = true },
                onFindDuplicates = {
                    val duplicates = libraryViewModel.findDuplicates(allSongs)
                    if (duplicates.isNotEmpty()) {
                        duplicatesList = duplicates
                        showDuplicateDialog = true
                        showSettingsScreen = false
                    } else {
                        Toast.makeText(context, context.getString(R.string.library_clean_no_duplicates), Toast.LENGTH_SHORT).show()
                    }
                },
                onNearbyDevices  = { showNearbyScreen = true },
                onNetworkSources = { showNetworkSourcesScreen = true },
                onAbout          = { showAboutScreen  = true }
            )
            }
        }
    }

    // Placed outside SharedTransitionLayout (unblurred) AND after Settings (always on top of Settings).
    // Conditionally composed so LIFO BackHandler stack ALWAYS puts open dialogs ABOVE SettingsScreen!
    if (showOutputDeviceSheet && !showFullScreenPlayer) {
        BackHandler { showOutputDeviceSheet = false }
    }
    if (showSleepTimerDialog && !showFullScreenPlayer) {
        BackHandler { showSleepTimerDialog = false }
    }
    CompositionLocalProvider(
        LocalAuralisBackdrop provides if (showSettingsScreen) settingsBackdropState else homeBackdropState
    ) {
        InlineOverlayCard(
            visible = showOutputDeviceSheet && !showFullScreenPlayer,
            onDismiss = { showOutputDeviceSheet = false }
        ) {
            OutputDeviceSheetContent(
                onDismiss = { showOutputDeviceSheet = false },
                onOpenEq = { showHomeEqDialog = true },
                onOpenAudioSettings = { showSettingsScreen = true }
            )
        }
        InlineOverlayCard(
            visible = showSleepTimerDialog && !showFullScreenPlayer,
            onDismiss = { showSleepTimerDialog = false }
        ) {
            SleepTimerContent(
                sleepTimerSeconds = sleepTimerSeconds,
                onSetSleepTimer = { sleepTimerSeconds = it },
                onClose = { showSleepTimerDialog = false },
                showHeader = true
            )
        }
    }

    // 监听来自其他 Auralis 设备的推送
    val incomingPush by AuralisPushManager.incoming.collectAsState()
    incomingPush?.let { push ->
        val receiveEnabled = prefs.getBoolean("auralis_receive_enabled", true)
        if (receiveEnabled) {
            var isDownloading by remember { mutableStateOf(false) }
            var transfer by remember { mutableStateOf(TransferProgress()) }

            if (isDownloading) {
                // 下载中：显示进度弹窗
                AlertDialog(
                    onDismissRequest = {},  // 下载中不能关闭
                    modifier = Modifier.auralisGlassDialogBorder(),
                    shape = RoundedCornerShape(24.dp),
                    containerColor = dialogGlassFill,
                    tonalElevation = 0.dp,
                    title = { Text(stringResource(R.string.receiving_ellipsis), fontWeight = FontWeight.Bold) },
                    text = {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                if (transfer.totalFiles > 1)
                                    stringResource(R.string.nearby_receiving_count, minOf(transfer.doneFiles + 1, transfer.totalFiles), transfer.totalFiles)
                                else push.songTitle,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.height(20.dp))
                            // 总大小未知时（旧版发送方 + 单首）用不确定进度条，而不是一根永远不动的 0%
                            if (transfer.determinate) {
                                LinearProgressIndicator(
                                    progress = { transfer.fraction },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(8.dp)
                                        .clip(RoundedCornerShape(4.dp))
                                )
                            } else {
                                LinearProgressIndicator(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(8.dp)
                                        .clip(RoundedCornerShape(4.dp))
                                )
                            }
                            Spacer(Modifier.height(8.dp))
                            Text(
                                buildString {
                                    if (transfer.determinate) append("${(transfer.fraction * 100).toInt()}%")
                                    if (transfer.totalBytes > 0) {
                                        if (isNotEmpty()) append(" · ")
                                        append("${formatTransferBytes(transfer.bytes)} / ${formatTransferBytes(transfer.totalBytes)}")
                                    }
                                    if (transfer.speedBps > 0) append(" · ${formatTransferBytes(transfer.speedBps)}/s")
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    },
                    confirmButton = {
            ApplyDialogBlur() // 统一的"背后模糊"（Android 12+），和均衡器对话框一致
}
                )
            } else {
                IncomingPushDialog(
                    request  = push,
                    onAccept = {
                        isDownloading = true
                        AuralisTransferRuntime.scope.launch {
                            val folder = android.os.Environment
                                .getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_MUSIC)
                                .absolutePath
                            val result = downloadBatch(context, push, folder) { p -> transfer = p }
                            val ok = result.ok > 0
                            withContext(Dispatchers.Main) {
                                isDownloading = false
                                AuralisPushManager.consume()
                                val msg = when {
                                    result.ok == 0 -> context.getString(R.string.download_failed)
                                    result.failed > 0 -> context.getString(R.string.nearby_received_partial, result.ok, result.failed)
                                    result.ok > 1 -> context.getString(R.string.nearby_received_batch, result.ok)
                                    else -> context.getString(R.string.received_song, push.songTitle)
                                }
                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                if (ok) AuralisTransferRuntime.scope.launch {
                                    MusicUtils.syncLocalMusicToDatabase(context, dao, allowedFolders)
                                }
                            }
                        }
                    },
                    onDismiss = { AuralisPushManager.consume() }
                )
            }
        } else {
            AuralisPushManager.consume()
        }
    }

    // ── 全局一键配对确认弹窗（收到局域网设备请求配对时随时弹出）──
    val incomingPair by AuralisPairRequestManager.pendingDialog.collectAsState()
    incomingPair?.let { req ->
        AlertDialog(
            onDismissRequest = { AuralisPairRequestManager.reject(req.requestId) },
            modifier = Modifier.auralisGlassDialogBorder(),
            shape = RoundedCornerShape(24.dp),
            containerColor = dialogGlassFill,
            tonalElevation = 0.dp,
            icon = { Icon(Icons.Filled.Link, null, tint = MaterialTheme.colorScheme.primary) },
            title = { Text(stringResource(R.string.pair_incoming_title), fontWeight = FontWeight.Bold) },
            text = {
                val codeDigits = req.verifyCode.toCharArray().joinToString("  ")
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        stringResource(R.string.pair_incoming_body, req.requesterName),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(14.dp))
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.36f))
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 14.dp, horizontal = 16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp)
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
                        }
                    }
                }
            },
            confirmButton = {
                ApplyDialogBlur()
                AuralisActionButton(
                    text = stringResource(R.string.pair_incoming_allow),
                    style = AuralisButtonStyle.PRIMARY,
                    onClick = { AuralisPairRequestManager.approve(context, req.requestId) }
                )
            },
            dismissButton = {
                AuralisActionButton(
                    text = stringResource(R.string.pair_incoming_reject),
                    style = AuralisButtonStyle.GHOST,
                    onClick = { AuralisPairRequestManager.reject(req.requestId) }
                )
            }
        )
    }

    // ── 全局 NFC 碰一碰局域网设备配对接收 ──
    val pendingNfcPair by NfcSongShareManager.pendingReceivedPair.collectAsState()
    LaunchedEffect(pendingNfcPair) {
        val pair = pendingNfcPair ?: return@LaunchedEffect
        NfcSongShareManager.consumeReceivedPair()
        val effectiveIp = NsdHelper.normalizeLanHost(pair.ip)
            .ifBlank { NsdHelper.currentDevice(pair.deviceId)?.host.orEmpty() }
        val resolvedPair = if (effectiveIp != pair.ip) pair.copy(ip = effectiveIp) else pair
        BoundDeviceStore.bind(
            context,
            BoundDevice(
                deviceId = resolvedPair.deviceId,
                displayName = resolvedPair.deviceName,
                lastSeenMs = System.currentTimeMillis(),
                authToken = resolvedPair.token,
                lastIp = effectiveIp
            )
        )
        if (effectiveIp.isNotBlank()) {
            NsdHelper.registerDirectPeer(
                context,
                DiscoveredDevice(
                    deviceId = resolvedPair.deviceId,
                    deviceName = resolvedPair.deviceName,
                    host = effectiveIp,
                    port = resolvedPair.port,
                    reachable = true,
                    everReachable = true,
                    viaNsd = false,
                    authToken = resolvedPair.token
                )
            )
        } else {
            NsdHelper.updateAuthToken(resolvedPair.deviceId, resolvedPair.token)
        }
        AuralisTransferRuntime.scope.launch {
            completeNfcPairReciprocal(context, resolvedPair)
        }
        Toast.makeText(context, context.getString(R.string.pair_nfc_success, resolvedPair.deviceName), Toast.LENGTH_SHORT).show()
    }
    HomeDuplicateFinderDialog(
        visible = showDuplicateDialog,
        duplicatesList = duplicatesList,
        dialogGlassFill = dialogGlassFill,
        db = db,
        deleteLauncher = deleteLauncher,
        onPendingDeleteSong = { pendingDeleteSong = it },
        onUpdateDuplicates = { duplicatesList = it },
        onDismiss = { showDuplicateDialog = false }
    )
    // ── Nearby Screen ─────────────────────────────────────────
    androidx.compose.animation.AnimatedVisibility(
        visible = showNearbyScreen,
        enter = slideInHorizontally { it },
        exit  = slideOutHorizontally { it },
        modifier = backdropBlurModifier
    ) {
        NearbyScreen(
            onBack      = { showNearbyScreen = false },
            currentSong = allSongs.firstOrNull {
                it.data == (mediaController?.currentMediaItem?.mediaId ?: "")
            }
        )
        BackHandler { showNearbyScreen = false }
    }

    // ── Network Sources Screen (Subsonic / Navidrome / Jellyfin / WebDAV) ──
    androidx.compose.animation.AnimatedVisibility(
        visible = showNetworkSourcesScreen,
        enter = slideInHorizontally { it },
        exit  = slideOutHorizontally { it },
        modifier = Modifier.fillMaxSize().then(backdropBlurModifier)
    ) {
        NetworkSourcesScreen(
            onBack = { showNetworkSourcesScreen = false },
            onPlayRemoteQueue = { remoteSongs, startIdx ->
                if (startIdx in remoteSongs.indices) {
                    onSongClickAction(remoteSongs[startIdx], startIdx, remoteSongs)
                }
            }
        )
        BackHandler { showNetworkSourcesScreen = false }
    }

    // ── About Screen ─────────────────────────────────────────
    androidx.compose.animation.AnimatedVisibility(
        visible = showAboutScreen,
        enter = slideInHorizontally { it },
        exit  = slideOutHorizontally { it },
        modifier = Modifier.fillMaxSize().then(backdropBlurModifier)
    ) {
        AboutScreen(onBack = { showAboutScreen = false })
        BackHandler { showAboutScreen = false }
    }
    if (songsToShareToNearby.isNotEmpty()) {
        NearbyShareQuickSheet(
            songs = songsToShareToNearby,
            onDismiss = { songsToShareToNearby = emptyList() },
            onSentSuccess = {
                if (isMultiSelectMode) {
                    isMultiSelectMode = false
                    selectedSongPaths = emptySet()
                }
            }
        )
    }

    var shareCardSpec by remember(songToShareCard?.data) {
        mutableStateOf(songToShareCard?.let { AudioCache.quickSpec(it) })
    }
    var shareCardLyrics by remember(songToShareCard?.data) { mutableStateOf<List<LrcLine>>(emptyList()) }
    var shareCardPalette by remember(songToShareCard?.data) { mutableStateOf<AlbumPalette?>(null) }
    LaunchedEffect(songToShareCard?.data) {
        val target = songToShareCard ?: return@LaunchedEffect
        val memSpec = AudioCache.getFromMemory(target.data)?.spec
        if (memSpec != null) shareCardSpec = memSpec
        withContext(Dispatchers.IO) {
            val diskInfo = AudioCache.loadFromDisk(context, target)
            if (diskInfo?.spec != null) shareCardSpec = diskInfo.spec
            val lines = runCatching { LrcParser.parse(target.data) }.getOrDefault(emptyList())
            val bmp = CoverArtCache.loadAnyLocal(context, target.data)
            val pal = bmp?.let { CoverColorExtractor.extract(it, target.data.hashCode()) }
            withContext(Dispatchers.Main) {
                if (songToShareCard?.data == target.data) {
                    shareCardLyrics = lines
                    shareCardPalette = pal
                }
            }
        }
    }
    BackHandler(enabled = songToShareCard != null) { songToShareCard = null }
    InlineOverlayCard(
        visible = songToShareCard != null,
        onDismiss = { songToShareCard = null }
    ) {
        val target = songToShareCard
        if (target != null) {
            ShareCardSheetContent(
                audioPath = target.data,
                title = target.title,
                artist = target.artist,
                album = target.album,
                spec = shareCardSpec,
                lrcLines = shareCardLyrics,
                currentLyricIndex = 0,
                albumPalette = shareCardPalette,
                onClose = { songToShareCard = null }
            )
        }
    }

    SyncSelectionAndProgressDialogs(
        showSelectionDialog = showSelectionDialog,
        showDownloadingDialog = showDownloadingDialog,
        missingSongsList = missingSongsList,
        missingSongsSortByDate = missingSongsSortByDate,
        missingSongsAscending = missingSongsAscending,
        pcServerIp = pcServerIp,
        savedFolderUriStr = savedFolderUriStr,
        syncLog = syncLog,
        syncProgress = syncProgress,
        dialogGlassFill = dialogGlassFill,
        onUpdateList = { missingSongsList = it },
        onToggleSortByDate = {
            missingSongsSortByDate = !missingSongsSortByDate
            missingSongsList = sortMissingSongs(missingSongsList, missingSongsSortByDate, missingSongsAscending)
        },
        onToggleSortAsc = {
            missingSongsAscending = !missingSongsAscending
            missingSongsList = sortMissingSongs(missingSongsList, missingSongsSortByDate, missingSongsAscending)
        },
        onDismissSelection = { showSelectionDialog = false }
    )

    BackHandler(enabled = isMultiSelectMode && !showFullScreenPlayer) {
        isMultiSelectMode = false
        selectedSongPaths = emptySet()
    }

    val pendingPlaylistTargets: List<Song> = when {
        batchAddTargetSongs.isNotEmpty() -> batchAddTargetSongs
        songToAddToPlaylist != null -> listOf(songToAddToPlaylist!!)
        else -> emptyList()
    }

    if (pendingPlaylistTargets.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = {
                songToAddToPlaylist = null
                batchAddTargetSongs = emptyList()
            },
            modifier = Modifier.auralisGlassDialogBorder(),
            shape = RoundedCornerShape(24.dp),
            containerColor = dialogGlassFill,
            tonalElevation = 0.dp,
            title = { Text(stringResource(R.string.add_to_playlist_title), fontWeight = FontWeight.Bold) },
            text = {
                LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 400.dp)) {
                    item {
                        OutlinedButton(
                            onClick = { showNewPlaylistDialog = true },
                            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
                        ) {
                            Icon(Icons.Filled.Add, null)
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.action_new_playlist))
                        }
                    }
                    if (allPlaylists.isEmpty()) {
                        item { Text(stringResource(R.string.no_custom_playlists), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp)) }
                    } else {
                        items(allPlaylists, key = { it.id }) { playlist ->
                            ListItem(
                                headlineContent = { Text(playlist.name) },
                                leadingContent = { Icon(Icons.Filled.QueueMusic, null) },
                                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                                modifier = Modifier.clickable {
                                    scope.launch(Dispatchers.IO) {
                                        try {
                                            val refs = pendingPlaylistTargets.map { PlaylistSong(playlistId = playlist.id, songPath = it.data) }
                                            dao.addSongsToPlaylist(refs)
                                            withContext(Dispatchers.Main) {
                                                Toast.makeText(context, context.getString(R.string.added_to_playlist_named, playlist.name), Toast.LENGTH_SHORT).show()
                                                songToAddToPlaylist = null
                                                batchAddTargetSongs = emptyList()
                                                isMultiSelectMode = false
                                                selectedSongPaths = emptySet()
                                            }
                                        } catch (e: Exception) {
                                            withContext(Dispatchers.Main) { Toast.makeText(context, context.getString(R.string.add_to_playlist_failed), Toast.LENGTH_SHORT).show() }
                                        }
                                    }
                                }
                            )
                            HorizontalDivider()
                        }
                    }
                }
            },
            confirmButton = {
                ApplyDialogBlur()
                TextButton(onClick = {
                    songToAddToPlaylist = null
                    batchAddTargetSongs = emptyList()
                }) { Text(stringResource(R.string.action_cancel), maxLines = 1, softWrap = false) }
            }
        )
    }

    if (showBatchDeleteConfirm) {
        val toDelete = allSongs.filter { it.data in selectedSongPaths }
        AlertDialog(
            onDismissRequest = { showBatchDeleteConfirm = false },
            modifier = Modifier.auralisGlassDialogBorder(),
            shape = RoundedCornerShape(24.dp),
            containerColor = dialogGlassFill,
            tonalElevation = 0.dp,
            title = { Text(stringResource(R.string.action_confirm_delete)) },
            text = { Text(stringResource(R.string.confirm_batch_delete_body, toDelete.size)) },
            confirmButton = {
                ApplyDialogBlur()
                Button(
                    onClick = {
                        showBatchDeleteConfirm = false
                        isMultiSelectMode = false
                        selectedSongPaths = emptySet()
                        toDelete.forEach { onSongDeleteAction(it) }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) { Text(stringResource(R.string.action_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { showBatchDeleteConfirm = false }) {
                    Text(stringResource(R.string.action_cancel), maxLines = 1, softWrap = false)
                }
            }
        )
    }

    // 弹窗：输入新歌单名字
    if (showNewPlaylistDialog) {
        AlertDialog(
            onDismissRequest = { showNewPlaylistDialog = false; newPlaylistName = "" },
            modifier = Modifier.auralisGlassDialogBorder(),
            shape = RoundedCornerShape(24.dp),
            containerColor = dialogGlassFill,
            tonalElevation = 0.dp,
            title = { Text(stringResource(R.string.action_new_playlist)) },
            text = {
                AuralisTextField(
                    value = newPlaylistName,
                    onValueChange = { newPlaylistName = it },
                    placeholder = stringResource(R.string.playlist_name_label),
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
            ApplyDialogBlur() // 统一的"背后模糊"（Android 12+），和均衡器对话框一致

                Button(onClick = {
                    if (newPlaylistName.isNotBlank()) {
                        scope.launch(Dispatchers.IO) {
                            val newId = dao.createPlaylist(Playlist(name = newPlaylistName))
                            if (pendingPlaylistTargets.isNotEmpty()) {
                                val refs = pendingPlaylistTargets.map { PlaylistSong(playlistId = newId, songPath = it.data) }
                                dao.addSongsToPlaylist(refs)
                                withContext(Dispatchers.Main) {
                                    Toast.makeText(context, context.getString(R.string.playlist_created_added_song), Toast.LENGTH_SHORT).show()
                                    showNewPlaylistDialog = false
                                    newPlaylistName = ""
                                    songToAddToPlaylist = null
                                    batchAddTargetSongs = emptyList()
                                    isMultiSelectMode = false
                                    selectedSongPaths = emptySet()
                                }
                            } else {
                                withContext(Dispatchers.Main) {
                                    Toast.makeText(context, context.getString(R.string.playlist_created_success), Toast.LENGTH_SHORT).show()
                                    showNewPlaylistDialog = false
                                    newPlaylistName = ""
                                }
                            }
                        }
                    }
                }) { Text(stringResource(R.string.action_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { showNewPlaylistDialog = false; newPlaylistName = "" }) {
                    Text(stringResource(R.string.action_cancel), maxLines = 1, softWrap = false)
                }
            }
        )
    }

    playlistToDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { playlistToDelete = null },
            modifier = Modifier.auralisGlassDialogBorder(),
            shape = RoundedCornerShape(24.dp),
            containerColor = dialogGlassFill,
            tonalElevation = 0.dp,
            title = { Text(stringResource(R.string.confirm_delete_playlist_title, target.name)) },
            text = {
                ApplyDialogBlur()
                Text(stringResource(R.string.confirm_delete_playlist_body))
            },
            confirmButton = {
                TextButton(onClick = {
                    val delId = target.id
                    val delName = target.name
                    if (selectedPlaylist?.id == delId) selectedPlaylist = null
                    playlistToDelete = null
                    DriveSyncManager.recordPlaylistDeleted(context, delName)
                    scope.launch(Dispatchers.IO) { dao.deletePlaylist(delId) }
                }) { Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error, maxLines = 1, softWrap = false) }
            },
            dismissButton = {
                TextButton(onClick = { playlistToDelete = null }) { Text(stringResource(R.string.action_cancel), maxLines = 1, softWrap = false) }
            }
        )
    }

    playlistToRename?.let { target ->
        AlertDialog(
            onDismissRequest = { playlistToRename = null },
            modifier = Modifier.auralisGlassDialogBorder(),
            shape = RoundedCornerShape(24.dp),
            containerColor = dialogGlassFill,
            tonalElevation = 0.dp,
            title = { Text(stringResource(R.string.rename_playlist_title)) },
            text = {
                ApplyDialogBlur()
                AuralisTextField(
                    value = renamePlaylistText,
                    onValueChange = { renamePlaylistText = it },
                    placeholder = stringResource(R.string.playlist_name_label),
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val trimmed = renamePlaylistText.trim()
                        if (trimmed.isNotEmpty()) {
                            val renameId = target.id
                            if (selectedPlaylist?.id == renameId) {
                                selectedPlaylist = target.copy(name = trimmed)
                            }
                            playlistToRename = null
                            scope.launch(Dispatchers.IO) {
                                dao.renamePlaylist(renameId, trimmed)
                                withContext(Dispatchers.Main) {
                                    Toast.makeText(context, context.getString(R.string.playlist_renamed_toast), Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    }
                ) { Text(stringResource(R.string.action_confirm), maxLines = 1, softWrap = false) }
            },
            dismissButton = {
                TextButton(onClick = { playlistToRename = null }) { Text(stringResource(R.string.action_cancel), maxLines = 1, softWrap = false) }
            }
        )
    }

    BatchAddToPlaylistPickerDialog(
        target = playlistToBatchAdd,
        allSongs = allSongs,
        allPlaylistRefs = allPlaylistRefs,
        prefs = prefs,
        dialogGlassFill = dialogGlassFill,
        libraryViewModel = libraryViewModel,
        onDismiss = { playlistToBatchAdd = null }
    )

    if (homeTutorialVisible) {
        BackHandler {
            showHomeTutorial = false
            prefs.edit().putBoolean("home_tutorial_seen_v1", true).apply()
        }
    }
    HomeTutorialOverlay(
        visible = homeTutorialVisible,
        onSkip = {
            showHomeTutorial = false
            prefs.edit()
                .putBoolean("home_tutorial_seen_v1", true)
                .putBoolean("player_tutorial_seen_v1", true)
                .apply()
        },
        onFinish = {
            showHomeTutorial = false
            prefs.edit().putBoolean("home_tutorial_seen_v1", true).apply()
        }
    )

    // ── AURALIS 曜石流光启动帷幕：等待曲库首帧与播放控制器就绪（最长 850ms 兜底），彻底消除冷启动黑屏/空闪 ──
    var launchMinTimeElapsed by remember { mutableStateOf(false) }
    var launchTimedOut by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(240)
        launchMinTimeElapsed = true
        delay(610)
        launchTimedOut = true
    }
    val launchDataReady = !hasPermission || (mediaController != null && (allSongs.isNotEmpty() || launchTimedOut))
    val showLaunchCurtain = !(launchMinTimeElapsed && launchDataReady) && !launchTimedOut
    AuralisLaunchCurtain(visible = showLaunchCurtain, palette = albumPalette)
}

@Composable
private fun AuralisLaunchCurtain(
    visible: Boolean,
    palette: AlbumPalette?
) {
    val primary = palette?.primary ?: MaterialTheme.colorScheme.primary
    val secondary = palette?.secondary ?: MaterialTheme.colorScheme.secondary
    val infinite = rememberInfiniteTransition(label = "launchPulse")
    val glowScale by infinite.animateFloat(
        initialValue = 0.92f,
        targetValue = 1.08f,
        animationSpec = infiniteRepeatable(tween(1400, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "launchGlow"
    )
    AnimatedVisibility(
        visible = visible,
        enter = EnterTransition.None,
        exit = fadeOut(tween(340, easing = FastOutSlowInEasing)) +
            scaleOut(targetScale = 1.04f, animationSpec = tween(360, easing = FastOutSlowInEasing))
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF05070C))
                .drawBehind {
                    drawRect(
                        Brush.radialGradient(
                            colors = listOf(primary.copy(alpha = 0.28f), secondary.copy(alpha = 0.10f), Color.Transparent),
                            center = Offset(size.width * 0.5f, size.height * 0.44f),
                            radius = size.maxDimension * 0.52f * glowScale
                        )
                    )
                },
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "AURALIS",
                    color = Color.White.copy(alpha = 0.96f),
                    fontSize = 26.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 9.sp
                )
                Box(
                    modifier = Modifier
                        .width(44.dp)
                        .height(2.dp)
                        .clip(CircleShape)
                        .background(
                            Brush.horizontalGradient(
                                listOf(Color.Transparent, primary.copy(alpha = 0.92f), Color.Transparent)
                            )
                        )
                )
                Text(
                    text = "HI-RES · BIT-PERFECT",
                    color = Color.White.copy(alpha = 0.46f),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium,
                    letterSpacing = 3.2.sp
                )
            }
        }
    }
}

/** 统一歌曲列表排序，委托给 LibrarySorting。 */
private fun sortSongsList(songs: List<Song>, sortType: String, ascending: Boolean): List<Song> =
    LibrarySorting.sortSongsList(songs, sortType, ascending)
