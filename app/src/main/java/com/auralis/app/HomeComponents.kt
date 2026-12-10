package com.auralis.app

import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.shadow
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.input.ImeAction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

// ══════════════════════════════════════════════════════════════════════════════
// HomeHeader — 替换原来的 Row { OutlinedTextField + Sort + Settings + Sync }
// ══════════════════════════════════════════════════════════════════════════════
@Composable
fun SortDropdownButton(
    sortType: String,
    isAscending: Boolean,
    sortOptions: List<Pair<String, String>>,
    onSortChange: (type: String, asc: Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    if (sortOptions.isEmpty()) return
    val primary = MaterialTheme.colorScheme.primary
    var expandedSort by remember { mutableStateOf(false) }
    Box(modifier = modifier) {
        TipIconButton(description = stringResource(R.string.action_sort), onClick = { expandedSort = true }) {
            Icon(
                Icons.Filled.Sort,
                stringResource(R.string.action_sort),
                tint = if (expandedSort) primary else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        DropdownMenu(
            expanded = expandedSort,
            onDismissRequest = { expandedSort = false },
            shape = RoundedCornerShape(16.dp),
            containerColor = rememberGlassSurfaceStyle(strong = true).fill,
            tonalElevation = 0.dp
        ) {
            DropdownMenuItem(
                text = {
                    Text(
                        if (isAscending) stringResource(R.string.sort_ascending_az)
                        else stringResource(R.string.sort_descending_za),
                        color = primary,
                        fontWeight = FontWeight.Bold
                    )
                },
                leadingIcon = { Icon(Icons.Filled.SwapVert, null, tint = primary) },
                onClick = {
                    onSortChange(sortType, !isAscending)
                    expandedSort = false
                }
            )
            HorizontalDivider(modifier = Modifier.padding(horizontal = 12.dp))
            sortOptions.forEach { (type, label) ->
                val selected = sortType == type
                DropdownMenuItem(
                    text = {
                        Text(
                            label,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                            color = if (selected) primary else MaterialTheme.colorScheme.onSurface
                        )
                    },
                    trailingIcon = if (selected) {
                        { Icon(Icons.Filled.Check, null, tint = primary, modifier = Modifier.size(18.dp)) }
                    } else null,
                    onClick = {
                        val newAsc = if (sortType == type) isAscending else true
                        onSortChange(type, newAsc)
                        expandedSort = false
                    }
                )
            }
        }
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeHeader(
    totalSongs: Int,
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    sortType: String,
    isAscending: Boolean,
    onSortChange: (type: String, asc: Boolean) -> Unit,
    onSettingsClick: () -> Unit,
    onSyncClick: () -> Unit,
    modifier: Modifier = Modifier,
    sortOptions: List<Pair<String, String>> = listOf(
        "Name" to stringResource(R.string.sort_by_name),
        "Date" to stringResource(R.string.sort_by_date),
        "Size" to stringResource(R.string.sort_by_size)
    ),
    showSortButton: Boolean = true,
    showSyncButton: Boolean = false,
    activeQualityFilter: String = "",
    onQualityFilterChange: ((String) -> Unit)? = null,
    availableQualityLevels: List<AudioLevel> = AudioLevel.entries.reversed(),
    onSearchFieldBounds: ((androidx.compose.ui.geometry.Rect) -> Unit)? = null,
    compactSidebarLayout: Boolean = false,
    onDeviceClick: () -> Unit = onSettingsClick
) {
    val context = LocalContext.current
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val primary = MaterialTheme.colorScheme.primary
    var searchFocused by remember { mutableStateOf(false) }
    var recentSearches by remember { mutableStateOf(RecentSearchStore.load(context)) }
    val audioRoute by PlaybackService.audioRouteState.collectAsState()
    val availableOutputs by PlaybackService.availableOutputsState.collectAsState()
    val bitPerfectActive by PlaybackService.bitPerfectState.collectAsState()

    Column(
        modifier = modifier
            .fillMaxWidth()
            .animateContentSize(tween(260, easing = FastOutSlowInEasing))
            .then(
                if (onSearchFieldBounds != null) {
                    Modifier.onGloballyPositioned { coords ->
                        onSearchFieldBounds(coords.boundsInRoot())
                    }
                } else Modifier
            )
    ) {
        AnimatedVisibility(
            visible = !compactSidebarLayout,
            enter = fadeIn(tween(220)) + expandVertically(tween(260, easing = FastOutSlowInEasing)),
            exit = fadeOut(tween(150)) + shrinkVertically(tween(200, easing = FastOutSlowInEasing))
        ) {
            // ── 手机 / 竖屏标题行 ──────────────────────────────────────────────────
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 8.dp, top = 14.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "AURALIS",
                            style = MaterialTheme.typography.labelSmall,
                            color = primary,
                            letterSpacing = 4.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        if (audioRoute.routeType != AudioRouteType.SPEAKER || bitPerfectActive || availableOutputs.any { it.routeType != AudioRouteType.SPEAKER }) {
                            Surface(
                                shape = CircleShape,
                                color = if (bitPerfectActive) Color(0xFF00C853).copy(alpha = 0.16f)
                                else primary.copy(alpha = 0.12f),
                                modifier = Modifier.clickable { onDeviceClick() }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(6.dp)
                                            .clip(CircleShape)
                                            .background(if (bitPerfectActive) Color(0xFF00E676) else primary)
                                    )
                                    Text(
                                        text = audioRoute.shortLabel(context),
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (bitPerfectActive) Color(0xFF00C853) else primary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(2.dp))
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            "$totalSongs",
                            style = MaterialTheme.typography.displayMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            pluralStringResource(R.plurals.tracks_unit_plural, totalSongs),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 5.dp),
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }

                if (showSortButton) {
                    SortDropdownButton(
                        sortType = sortType,
                        isAscending = isAscending,
                        sortOptions = sortOptions,
                        onSortChange = onSortChange
                    )
                }

                TipIconButton(description = stringResource(R.string.action_settings), onClick = onSettingsClick) {
                    Icon(
                        Icons.Filled.Settings, stringResource(R.string.action_settings),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (showSyncButton) {
                    FilledTonalButton(
                        onClick = onSyncClick,
                        modifier = Modifier.height(40.dp),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp)
                    ) {
                        Icon(Icons.Filled.Sync, stringResource(R.string.action_sync), modifier = Modifier.size(18.dp))
                    }
                }
                Spacer(Modifier.width(4.dp))
            }
        }

        // ── 搜索栏（平板侧栏模式把排序/设置/同步并入同一行，极度利落）─────────────────
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = 16.dp,
                    end = if (compactSidebarLayout) 12.dp else 16.dp,
                    top = if (compactSidebarLayout) 10.dp else 8.dp,
                    bottom = 6.dp
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            TextField(
                value = searchQuery,
                onValueChange = onSearchChange,
                placeholder = {
                    Text(
                        stringResource(R.string.search_song_format_placeholder),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                    )
                },
                leadingIcon = {
                    Icon(
                        Icons.Filled.Search, stringResource(R.string.action_search),
                        modifier = Modifier.size(20.dp),
                        tint = primary.copy(alpha = 0.85f)
                    )
                },
                trailingIcon = if (searchQuery.isNotEmpty()) {
                    {
                        TipIconButton(description = stringResource(R.string.action_clear), onClick = {
                            onSearchChange("")
                            focusManager.clearFocus()
                        }) {
                            Icon(Icons.Filled.Close, stringResource(R.string.action_clear), modifier = Modifier.size(18.dp))
                        }
                    }
                } else null,
                modifier = Modifier
                    .weight(1f)
                    .onFocusChanged { searchFocused = it.isFocused }
                    .shadow(8.dp, RoundedCornerShape(18.dp), spotColor = primary.copy(alpha = 0.12f)),
                shape = RoundedCornerShape(18.dp),
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(
                    onSearch = {
                        if (searchQuery.trim().length >= 2) {
                            recentSearches = RecentSearchStore.add(context, searchQuery)
                        }
                        focusManager.clearFocus()
                    },
                    onDone = { focusManager.clearFocus() }
                ),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    disabledIndicatorColor = Color.Transparent
                )
            )
            AnimatedVisibility(
                visible = compactSidebarLayout,
                enter = fadeIn(tween(220)) + expandHorizontally(tween(240, easing = FastOutSlowInEasing)),
                exit = fadeOut(tween(150)) + shrinkHorizontally(tween(180, easing = FastOutSlowInEasing))
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (showSortButton) {
                        SortDropdownButton(
                            sortType = sortType,
                            isAscending = isAscending,
                            sortOptions = sortOptions,
                            onSortChange = onSortChange
                        )
                    }
                    TipIconButton(description = stringResource(R.string.action_settings), onClick = onSettingsClick) {
                        Icon(
                            Icons.Filled.Settings, stringResource(R.string.action_settings),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (showSyncButton) {
                        TipIconButton(description = stringResource(R.string.action_sync), onClick = onSyncClick) {
                            Icon(Icons.Filled.Sync, stringResource(R.string.action_sync), tint = primary)
                        }
                    }
                }
            }
        }

        if (searchFocused && searchQuery.isEmpty() && recentSearches.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalFadeEdges(0.06f)
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.recent_searches_label),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                recentSearches.forEach { term ->
                    InputChip(
                        selected = false,
                        onClick = {
                            onSearchChange(term)
                            recentSearches = RecentSearchStore.add(context, term)
                            focusManager.clearFocus()
                        },
                        label = { Text(term, fontSize = 11.sp, maxLines = 1) },
                        leadingIcon = { Icon(Icons.Filled.History, null, modifier = Modifier.size(14.dp)) },
                        trailingIcon = {
                            Icon(
                                Icons.Filled.Close,
                                null,
                                modifier = Modifier.size(13.dp).clickable {
                                    recentSearches = RecentSearchStore.remove(context, term)
                                }
                            )
                        }
                    )
                }
                TextButton(
                    onClick = { recentSearches = RecentSearchStore.clear(context) },
                    contentPadding = PaddingValues(horizontal = 6.dp)
                ) {
                    Text(stringResource(R.string.action_clear_history), fontSize = 11.sp)
                }
            }
        }

        if (onQualityFilterChange != null && (searchFocused || searchQuery.isNotEmpty() || activeQualityFilter.isNotEmpty())) {
            val orderedLevels = if (availableQualityLevels.isNotEmpty()) availableQualityLevels else AudioLevel.entries.reversed()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalFadeEdges(0.06f)
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val allSelected = activeQualityFilter.isEmpty()
                FilterChip(
                    selected = allSelected,
                    onClick = { onQualityFilterChange("") },
                    label = { Text(stringResource(R.string.filter_all), fontSize = 12.sp, maxLines = 1, softWrap = false) }
                )
                orderedLevels.forEach { level ->
                    val key = level.name
                    val selected = activeQualityFilter.equals(key, ignoreCase = true)
                    FilterChip(
                        selected = selected,
                        onClick = { onQualityFilterChange(if (selected) "" else key) },
                        leadingIcon = {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(level.color.ensureReadableOnDark(minLightness = 0.65f))
                            )
                        },
                        label = { Text(level.label, fontSize = 12.sp, maxLines = 1, softWrap = false) }
                    )
                }
            }
        }
    }
}

// ══════════════════════════════════════════════════════════════════════════════
// SongCoverThumb — 列表/常听榜共用封面（防串图）
// ══════════════════════════════════════════════════════════════════════════════
@Composable
fun SongCoverThumb(
    song: Song,
    isCurrentSong: Boolean,
    isPlaying: Boolean,
    modifier: Modifier = Modifier,
    iconSize: Dp = 20.dp
) {
    val context = LocalContext.current
    val coverVer = AudioCache.coverVersions[song.data] ?: 0
    val cachedInfo = remember(song.data, coverVer) { AudioCache.getFromMemory(song.data) }
    var bitmap by remember(song.data) { mutableStateOf(cachedInfo?.bitmap) }

    // 仅当前正在播放的那一行才观察全局高清封面流，其余上千行零 Flow 订阅开销
    if (isCurrentSong) {
        val globalCover by PlayerStateHolder.coverBitmap.collectAsState()
        val playingPath by PlayerStateHolder.currentPathState.collectAsState()
        LaunchedEffect(globalCover, playingPath, song.data) {
            if (playingPath == song.data && globalCover != null) {
                bitmap = globalCover
            }
        }
    }

    LaunchedEffect(song.data, coverVer) {
        val latest = AudioCache.getFromMemory(song.data)?.bitmap
        if (latest != null) {
            bitmap = latest
            return@LaunchedEffect
        }
        val disk = AudioCache.loadFromDisk(context, song)
        if (disk?.bitmap != null) {
            bitmap = disk.bitmap
            return@LaunchedEffect
        }
        delay(120)
        val fresh = AudioCache.extractAndSave(context, song)
        if (fresh.bitmap != null) bitmap = fresh.bitmap
    }

    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap!!,
                contentDescription = stringResource(R.string.content_desc_cover),
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            AdvancedFluidCover(
                seedString = song.data,
                iconSize = iconSize,
                modifier = Modifier.fillMaxSize()
            )
        }
        if (isCurrentSong) {
            Box(
                Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.4f)),
                contentAlignment = Alignment.Center
            ) {
                PlayingWaveform(isPlaying = isPlaying)
            }
        }
    }
}

// ══════════════════════════════════════════════════════════════════════════════
// SongItemUI — 修复：律动条、封面圆角、保留所有原有功能
// ══════════════════════════════════════════════════════════════════════════════
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SongItemUI(
    song: Song,
    index: Int,
    isCurrentSong: Boolean,
    isPlaying: Boolean,
    allowMarquee: Boolean,
    onClick: () -> Unit,
    onPlayNext: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onRemoveFromPlaylist: (() -> Unit)? = null,
    onDelete: () -> Unit,
    onShareSong: (() -> Unit)? = null,
    onShareToNearby: (() -> Unit)? = null,
    onRequestImportLrc: ((Song) -> Unit)? = null,
    selectionMode: Boolean = false,
    isSelected: Boolean = false,
    onToggleSelect: (() -> Unit)? = null,
    onStartMultiSelect: (() -> Unit)? = null
) {
    val context = LocalContext.current

    val coverVer = AudioCache.coverVersions[song.data] ?: 0
    val cachedInfo = remember(song.data, coverVer) { AudioCache.getFromMemory(song.data) }
    // 音质标瞬间出现：先用歌曲记录里的位深 / 采样率 / 估算码率，后台读到精确值后再更新
    var spec by remember(song.data) { mutableStateOf(cachedInfo?.spec ?: AudioCache.quickSpec(song)) }

    var showButtonMenu    by remember { mutableStateOf(false) }
    var showTouchMenu     by remember { mutableStateOf(false) }
    var touchOffset       by remember { mutableStateOf(Offset.Zero) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    val closeAllMenus = { showButtonMenu = false; showTouchMenu = false }

    LaunchedEffect(song.data) {
        val mem = AudioCache.getFromMemory(song.data)
        if (mem?.spec != null) {
            spec = mem.spec
            if (mem.bitmap != null) return@LaunchedEffect
        }
        val disk = AudioCache.loadFromDisk(context, song)
        if (disk?.spec != null) {
            spec = disk.spec
            if (disk.bitmap != null) return@LaunchedEffect
        }
        delay(120)
        AudioCache.extractAndSave(context, song).spec?.let { spec = it }
    }

    val marqueeModifier =
        if (isPlaying && allowMarquee) Modifier.basicMarquee() else Modifier

    // 菜单项（三点按钮和长按都用这个）
    val menuItems = @Composable {
        if (onStartMultiSelect != null) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.action_multi_select)) },
                leadingIcon = { Icon(Icons.Filled.Checklist, null) },
                onClick = { closeAllMenus(); onStartMultiSelect() }
            )
            HorizontalDivider()
        }
        DropdownMenuItem(
            text = { Text(stringResource(R.string.action_play_next)) },
            leadingIcon = { Icon(Icons.Filled.PlaylistPlay, null) },
            onClick = { closeAllMenus(); onPlayNext() }
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.action_add_to_playlist_ellipsis)) },
            leadingIcon = { Icon(Icons.Filled.PlaylistAdd, null) },
            onClick = { closeAllMenus(); onAddToPlaylist() }
        )
        if (onRemoveFromPlaylist != null) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.action_remove_from_playlist)) },
                leadingIcon = { Icon(Icons.Filled.RemoveCircleOutline, null) },
                onClick = { closeAllMenus(); onRemoveFromPlaylist() }
            )
        }
        if (onRequestImportLrc != null) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.action_import_lrc_lyrics)) },
                leadingIcon = { Icon(Icons.Filled.Subtitles, null) },
                onClick = { closeAllMenus(); onRequestImportLrc(song) }
            )
        }
        if (onShareSong != null) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.action_share_song)) },
                leadingIcon = { Icon(Icons.Filled.Share, null) },
                onClick = { closeAllMenus(); onShareSong() }
            )
        }
        if (onShareToNearby != null) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.share_to_nearby_device)) },
                leadingIcon = { Icon(Icons.Filled.Wifi, null) },
                onClick = { closeAllMenus(); onShareToNearby() }
            )
        }
        HorizontalDivider()
        DropdownMenuItem(
            text = { Text(stringResource(R.string.action_delete_permanently), color = MaterialTheme.colorScheme.error) },
            leadingIcon = {
                Icon(Icons.Filled.Delete, null,
                    tint = MaterialTheme.colorScheme.error)
            },
            onClick = { closeAllMenus(); showDeleteConfirm = true }
        )
    }

    val cardShape = RoundedCornerShape(16.dp)
    val cardBg by animateColorAsState(
        targetValue = when {
            selectionMode && isSelected -> MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
            isCurrentSong -> MaterialTheme.colorScheme.primary.copy(alpha = 0.10f)
            else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
        },
        animationSpec = tween(260),
        label = "cardBg"
    )
    val haptics = rememberAuralisHaptics()
    var isPressed by remember { mutableStateOf(false) }
    val pressScale by animateFloatAsState(
        targetValue = if (isPressed) 0.982f else 1f,
        animationSpec = com.auralis.app.ui.theme.AuralisMotion.snappy,
        label = "songPressScale"
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .graphicsLayer { scaleX = pressScale; scaleY = pressScale }
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .shadow(
                    elevation = if (isCurrentSong) 6.dp else 2.dp,
                    shape = cardShape,
                    spotColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)
                )
                .clip(cardShape)
                .background(cardBg)
        ) {

        // 长按锚点菜单
        Box(
            modifier = Modifier
                .offset { IntOffset(touchOffset.x.toInt(), touchOffset.y.toInt()) }
                .size(0.dp)
        ) {
            DropdownMenu(
                expanded = showTouchMenu,
                onDismissRequest = closeAllMenus,
                shape = RoundedCornerShape(16.dp),
                containerColor = rememberGlassSurfaceStyle(strong = true).fill,
                tonalElevation = 0.dp
            ) {
                menuItems()
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .pointerInput(selectionMode, onToggleSelect) {
                    detectTapGestures(
                        onPress = {
                            isPressed = true
                            tryAwaitRelease()
                            isPressed = false
                        },
                        onTap = { _ ->
                            haptics.tap()
                            if (selectionMode && onToggleSelect != null) onToggleSelect() else onClick()
                        },
                        onLongPress = { offset: Offset ->
                            isPressed = false
                            haptics.longPress()
                            if (selectionMode && onToggleSelect != null) {
                                onToggleSelect()
                            } else {
                                touchOffset = offset
                                showTouchMenu = true
                            }
                        }
                    )
                }
                .padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (selectionMode) {
                Icon(
                    imageVector = if (isSelected) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked,
                    contentDescription = null,
                    tint = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                    modifier = Modifier.width(28.dp).size(20.dp)
                )
            } else {
                // 序号
                Text(
                    "${index + 1}",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (isCurrentSong) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                    modifier = Modifier.width(28.dp),
                    textAlign = TextAlign.Center
                )
            }

            SongCoverThumb(
                song = song,
                isCurrentSong = isCurrentSong,
                isPlaying = isPlaying,
                modifier = Modifier
                    .size(50.dp)
                    .clip(RoundedCornerShape(12.dp))
            )

            Spacer(Modifier.width(12.dp))

            // ── 文字 ─────────────────────────────────────────────────────────
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        song.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = if (isCurrentSong) MaterialTheme.colorScheme.primary
                        else Color.Unspecified,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .then(marqueeModifier)
                    )
                    // 保留原版音质标签
                    spec?.let { s ->
                        if (s.level != AudioLevel.STANDARD) {
                            Spacer(Modifier.width(6.dp))
                            Box(
                                modifier = Modifier
                                    .border(1.dp, s.level.color, RoundedCornerShape(4.dp))
                                    .padding(horizontal = 4.dp, vertical = 1.dp)
                            ) {
                                Text(s.level.label, fontSize = 9.sp,
                                    color = s.level.color, fontWeight = FontWeight.Bold)
                            }
                        }
                        if (s.isSpatial) {
                            Spacer(Modifier.width(4.dp))
                            Box(
                                modifier = Modifier
                                    .border(1.dp, s.spatialColor, RoundedCornerShape(4.dp))
                                    .padding(horizontal = 4.dp, vertical = 1.dp)
                            ) {
                                Text(s.spatialLabel, fontSize = 9.sp,
                                    color = s.spatialColor, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val formattedArtist = remember(song.artist) {
                        song.artist.replace(Regex("\\s*/\\s*"), " / ")
                    }
                    Text(
                        formattedArtist,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .then(marqueeModifier)
                    )
                    if (song.duration > 0L) {
                        Spacer(Modifier.width(8.dp))
                        Text(
                            formatTime(song.duration),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.78f),
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }

            // 三点菜单
            Box {
                IconButton(onClick = { showButtonMenu = true }) {
                    Icon(
                        Icons.Filled.MoreVert, stringResource(R.string.menu_label),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                    )
                }
                DropdownMenu(
                    expanded = showButtonMenu,
                    onDismissRequest = closeAllMenus,
                    shape = RoundedCornerShape(16.dp),
                    containerColor = rememberGlassSurfaceStyle(strong = true).fill,
                    tonalElevation = 0.dp
                ) {
                    menuItems()
                }
            }
        }

        } // card inner
    } // outer padding box

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            shape = RoundedCornerShape(24.dp),
            containerColor = rememberGlassSurfaceStyle(strong = true).fill,
            tonalElevation = 0.dp,
            title = { Text(stringResource(R.string.action_confirm_delete)) },
            text = { Text(stringResource(R.string.confirm_delete_file_body)) },
            confirmButton = {
            ApplyDialogBlur() // 统一的"背后模糊"（Android 12+），和均衡器对话框一致

                Button(
                    onClick = { showDeleteConfirm = false; onDelete() },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error
                    )
                ) { Text(stringResource(R.string.action_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text(stringResource(R.string.action_cancel), maxLines = 1, softWrap = false)
                }
            }
        )
    }
}

// ══════════════════════════════════════════════════════════════════════════════
// PlayingWaveform — 修复：加 isPlaying 参数，停止时不动
// ══════════════════════════════════════════════════════════════════════════════
@Composable
fun PlayingWaveform(isPlaying: Boolean) {
    val infiniteTransition = rememberInfiniteTransition(label = "waveform")

    Row(
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        repeat(3) { i ->
            val height by if (isPlaying) {
                infiniteTransition.animateFloat(
                    initialValue = 4f, targetValue = 16f,
                    animationSpec = infiniteRepeatable(
                        tween(
                            500,
                            delayMillis = i * 120,
                            easing = FastOutSlowInEasing
                        ), RepeatMode.Reverse
                    ),
                    label = "bar$i"
                )
            } else {
                // 暂停时，平滑降落回 4f
                animateFloatAsState(targetValue = 4f, animationSpec = tween(300), label = "stopBar")
            }

            Box(
                modifier = Modifier.width(3.dp).height(height.dp).clip(RoundedCornerShape(2.dp))
                    .background(Color.White.copy(alpha = 0.9f))
            )
        }
    }
}
