package com.auralis.app

import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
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
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.shadow
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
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
import androidx.compose.ui.focus.focusRequester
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
fun AudioOutputStatusPill(
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val primary = MaterialTheme.colorScheme.primary
    val audioRoute by PlaybackService.audioRouteState.collectAsState()
    val bitPerfectActive by PlaybackService.bitPerfectState.collectAsState()
    val discoveredPeers by NsdHelper.discovered.collectAsState()
    val hasConnectPeer = remember(discoveredPeers) {
        discoveredPeers.any { it.reachable && it.authToken.isNotBlank() }
    }
    val isExternalRoute = audioRoute.routeType != AudioRouteType.SPEAKER || bitPerfectActive

    Box(
        modifier = modifier
            .heightIn(min = 24.dp)
            .auralisLiquidGlass(
                shape = CircleShape,
                tier = AuralisGlassTier.CLEAR,
                tintOverride = if (bitPerfectActive) Color(0xFF0E2B1E).copy(alpha = 0.72f) else null
            )
            .then(
                if (bitPerfectActive) Modifier.border(0.8.dp, Color(0xFF4ADE80).copy(alpha = 0.54f), CircleShape) else Modifier
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(5.5.dp)
                    .clip(CircleShape)
                    .background(
                        when {
                            bitPerfectActive || hasConnectPeer -> Color(0xFF4ADE80)
                            isExternalRoute -> primary
                            else -> Color.White.copy(alpha = 0.45f)
                        }
                    )
            )
            Text(
                text = audioRoute.shortLabel(context),
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                color = when {
                    bitPerfectActive -> Color(0xFF4ADE80)
                    isExternalRoute || hasConnectPeer -> Color.White.copy(alpha = 0.90f)
                    else -> Color.White.copy(alpha = 0.70f)
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun SortDropdownButton(
    sortType: String,
    isAscending: Boolean,
    sortOptions: List<Pair<String, String>>,
    onSortChange: (type: String, asc: Boolean) -> Unit,
    modifier: Modifier = Modifier,
    useGlassCircle: Boolean = false
) {
    if (sortOptions.isEmpty()) return
    val primary = MaterialTheme.colorScheme.primary
    var expandedSort by remember { mutableStateOf(false) }
    Box(modifier = modifier) {
        if (useGlassCircle) {
            AuralisGlassIconButton(
                onClick = { expandedSort = true },
                contentDescription = stringResource(R.string.action_sort),
                selected = expandedSort
            ) {
                Icon(
                    Icons.Filled.Sort,
                    stringResource(R.string.action_sort),
                    modifier = Modifier.size(20.dp),
                    tint = if (expandedSort) primary else MaterialTheme.colorScheme.onSurface
                )
            }
        } else {
            AuralisMinimalIconButton(
                onClick = { expandedSort = true },
                contentDescription = stringResource(R.string.action_sort)
            ) {
                Icon(
                    Icons.Filled.Sort,
                    stringResource(R.string.action_sort),
                    modifier = Modifier.size(20.dp),
                    tint = if (expandedSort) primary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.86f)
                )
            }
        }
        val sortMenuGlass = rememberGlassSurfaceStyle(strong = true)
        DropdownMenu(
            expanded = expandedSort,
            onDismissRequest = { expandedSort = false },
            shape = RoundedCornerShape(16.dp),
            containerColor = sortMenuGlass.fill,
            border = BorderStroke(0.75.dp, sortMenuGlass.border),
            shadowElevation = 0.dp,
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
    sectionTitle: String = "",
    countLabel: String = "",
    sortOptions: List<Pair<String, String>> = listOf(
        "Name" to stringResource(R.string.sort_by_name),
        "Date" to stringResource(R.string.sort_by_date),
        "Size" to stringResource(R.string.sort_by_size)
    ),
    showSortButton: Boolean = true,
    showSyncButton: Boolean = false,
    showSearchBar: Boolean = true,
    showQualityChips: Boolean = true,
    activeQualityFilter: String = "",
    onQualityFilterChange: ((String) -> Unit)? = null,
    availableQualityLevels: List<AudioLevel> = AudioLevel.entries.reversed(),
    onSearchFieldBounds: ((androidx.compose.ui.geometry.Rect) -> Unit)? = null,
    compactSidebarLayout: Boolean = false,
    showCompactDevicePill: Boolean = false,
    onDeviceClick: () -> Unit = onSettingsClick
) {
    val context = LocalContext.current
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val density = androidx.compose.ui.platform.LocalDensity.current
    val primary = MaterialTheme.colorScheme.primary
    var searchFocused by remember { mutableStateOf(false) }
    var searchExpanded by remember { mutableStateOf(false) }
    var recentSearches by remember { mutableStateOf(RecentSearchStore.load(context)) }
    val resolvedTitle = sectionTitle.ifBlank { stringResource(R.string.tab_all_songs) }
    val resolvedCountText = countLabel.ifBlank {
        "$totalSongs ${pluralStringResource(R.plurals.tracks_unit_plural, totalSongs)}"
    }
    val showExpandedSearch = showSearchBar && (searchExpanded || searchQuery.isNotEmpty() || activeQualityFilter.isNotEmpty())
    val searchFocusRequester = remember { androidx.compose.ui.focus.FocusRequester() }
    val closeSearch: () -> Unit = {
        searchExpanded = false
        onSearchChange("")
        onQualityFilterChange?.invoke("")
        focusManager.clearFocus()
    }
    androidx.activity.compose.BackHandler(enabled = showExpandedSearch) {
        closeSearch()
    }
    LaunchedEffect(searchExpanded) {
        if (searchExpanded) {
            delay(140)
            runCatching { searchFocusRequester.requestFocus() }
        }
    }
    LaunchedEffect(showExpandedSearch) {
        if (!showExpandedSearch) {
            onSearchFieldBounds?.invoke(androidx.compose.ui.geometry.Rect.Zero)
        }
    }
    LaunchedEffect(showSearchBar) {
        if (!showSearchBar) searchExpanded = false
    }

    // 沉浸模式下状态栏默认隐藏，以静态物理挖孔 displayCutout 为顶部基准（无挖孔时保留 12dp 避让系统顶缘手势区）
    val cutoutTop = WindowInsets.displayCutout.getTop(density)
    val smartTopPadding = with(density) { cutoutTop.toDp().coerceAtLeast(12.dp) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = smartTopPadding)
    ) {
        // ── 单行恒定高度（54dp）原地形态切换顶栏：展开搜索时原地切为「← + 液态玻璃搜索框 + 排序」，
        // 彻底取消二次纵向 expandVertically 挤位，根治任意 Release/OEM 机型上的顶栏按钮判定偏移！──
        AnimatedContent(
            targetState = showExpandedSearch,
            transitionSpec = {
                fadeIn(tween(180, easing = FastOutSlowInEasing)) togetherWith
                    fadeOut(tween(130, easing = FastOutSlowInEasing))
            },
            label = "homeHeaderSearchMorph"
        ) { inSearchMode ->
            if (inSearchMode) {
                val searchGlass = rememberLiquidGlassTokens(tier = AuralisGlassTier.CLEAR)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .padding(start = 6.dp, end = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    AuralisMinimalIconButton(
                        onClick = closeSearch,
                        contentDescription = stringResource(R.string.action_close)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.action_close),
                            modifier = Modifier.size(21.dp),
                            tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.92f)
                        )
                    }

                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .height(40.dp)
                            .clip(RoundedCornerShape(20.dp))
                            .background(searchGlass.fill)
                            .border(0.75.dp, searchGlass.borderBrush, RoundedCornerShape(20.dp))
                            .then(
                                if (onSearchFieldBounds != null) {
                                    Modifier.onGloballyPositioned { coords ->
                                        onSearchFieldBounds(coords.boundsInRoot())
                                    }
                                } else Modifier
                            )
                            .padding(start = 12.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Filled.Search,
                            contentDescription = stringResource(R.string.action_search),
                            modifier = Modifier.size(18.dp),
                            tint = primary.copy(alpha = 0.92f)
                        )
                        Spacer(Modifier.width(8.dp))
                        Box(
                            modifier = Modifier.weight(1f),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            if (searchQuery.isEmpty()) {
                                Text(
                                    text = stringResource(R.string.search_song_format_placeholder),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.62f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            androidx.compose.foundation.text.BasicTextField(
                                value = searchQuery,
                                onValueChange = onSearchChange,
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodyMedium.copy(
                                    color = MaterialTheme.colorScheme.onSurface
                                ),
                                cursorBrush = androidx.compose.ui.graphics.SolidColor(primary),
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
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .focusRequester(searchFocusRequester)
                                    .onFocusChanged { searchFocused = it.isFocused }
                            )
                        }
                        if (searchQuery.isNotEmpty()) {
                            AuralisMinimalIconButton(
                                onClick = { onSearchChange("") },
                                contentDescription = stringResource(R.string.action_clear),
                                touchSize = 36.dp
                            ) {
                                Icon(
                                    Icons.Filled.Close,
                                    contentDescription = stringResource(R.string.action_clear),
                                    modifier = Modifier.size(16.dp),
                                    tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.78f)
                                )
                            }
                        }
                    }

                    if (showSortButton) {
                        SortDropdownButton(
                            sortType = sortType,
                            isAscending = isAscending,
                            sortOptions = sortOptions,
                            onSortChange = onSortChange,
                            useGlassCircle = false
                        )
                    }
                }
            } else if (!compactSidebarLayout) {
                // ── 手机竖屏主顶栏：精工 AURALIS 眉标 + 动态输出徽章 + 右侧极简线性图标 ──
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .padding(start = 18.dp, end = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            "AURALIS",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.92f),
                            letterSpacing = 3.4.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp,
                            maxLines = 1,
                            softWrap = false
                        )
                        AudioOutputStatusPill(onClick = onDeviceClick)
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(0.dp)
                    ) {
                        if (showSearchBar) {
                            AuralisMinimalIconButton(
                                onClick = { searchExpanded = true },
                                contentDescription = stringResource(R.string.action_search)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Search,
                                    contentDescription = stringResource(R.string.action_search),
                                    modifier = Modifier.size(20.dp),
                                    tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.86f)
                                )
                            }
                        }
                        if (showSortButton) {
                            SortDropdownButton(
                                sortType = sortType,
                                isAscending = isAscending,
                                sortOptions = sortOptions,
                                onSortChange = onSortChange,
                                useGlassCircle = false
                            )
                        }
                        if (showSyncButton) {
                            AuralisMinimalIconButton(
                                onClick = onSyncClick,
                                contentDescription = stringResource(R.string.action_sync)
                            ) {
                                Icon(
                                    Icons.Filled.Sync,
                                    stringResource(R.string.action_sync),
                                    modifier = Modifier.size(20.dp),
                                    tint = primary
                                )
                            }
                        }
                        AuralisMinimalIconButton(
                            onClick = onSettingsClick,
                            contentDescription = stringResource(R.string.action_settings)
                        ) {
                            Icon(
                                Icons.Filled.Settings,
                                stringResource(R.string.action_settings),
                                modifier = Modifier.size(20.dp),
                                tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.86f)
                            )
                        }
                    }
                }
            } else {
                // ── 平板/横屏紧凑同行顶栏（左：大标题+计数，右：无框搜索/排序/同步/设置）──
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .padding(start = 18.dp, end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = resolvedTitle,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onBackground,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = resolvedCountText,
                            style = MaterialTheme.typography.labelMedium,
                            color = primary.copy(alpha = 0.88f),
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(bottom = 2.dp)
                        )
                    }
                    if (showCompactDevicePill) {
                        AudioOutputStatusPill(onClick = onDeviceClick)
                    }
                    if (showSearchBar) {
                        AuralisMinimalIconButton(
                            onClick = { searchExpanded = true },
                            contentDescription = stringResource(R.string.action_search)
                        ) {
                            Icon(
                                Icons.Filled.Search,
                                stringResource(R.string.action_search),
                                modifier = Modifier.size(20.dp),
                                tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.86f)
                            )
                        }
                    }
                    if (showSortButton) {
                        SortDropdownButton(
                            sortType = sortType,
                            isAscending = isAscending,
                            sortOptions = sortOptions,
                            onSortChange = onSortChange,
                            useGlassCircle = false
                        )
                    }
                    if (showSyncButton) {
                        AuralisMinimalIconButton(
                            onClick = onSyncClick,
                            contentDescription = stringResource(R.string.action_sync)
                        ) {
                            Icon(
                                Icons.Filled.Sync,
                                stringResource(R.string.action_sync),
                                modifier = Modifier.size(20.dp),
                                tint = primary
                            )
                        }
                    }
                    AuralisMinimalIconButton(
                        onClick = onSettingsClick,
                        contentDescription = stringResource(R.string.action_settings)
                    ) {
                        Icon(
                            Icons.Filled.Settings,
                            stringResource(R.string.action_settings),
                            modifier = Modifier.size(20.dp),
                            tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.86f)
                        )
                    }
                }
            }
        }

        if (showExpandedSearch && searchFocused && searchQuery.isEmpty() && recentSearches.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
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
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        AuralisChip(
                            label = term,
                            selected = false,
                            leadingIcon = { Icon(Icons.Filled.History, null, modifier = Modifier.size(13.dp), tint = Color.White.copy(alpha = 0.72f)) },
                            onClick = {
                                onSearchChange(term)
                                recentSearches = RecentSearchStore.add(context, term)
                                focusManager.clearFocus()
                            }
                        )
                        IconButton(
                            onClick = { recentSearches = RecentSearchStore.remove(context, term) },
                            modifier = Modifier.size(26.dp)
                        ) {
                            Icon(Icons.Filled.Close, null, modifier = Modifier.size(13.dp), tint = Color.White.copy(alpha = 0.56f))
                        }
                    }
                }
                TextButton(
                    onClick = { recentSearches = RecentSearchStore.clear(context) },
                    contentPadding = PaddingValues(horizontal = 6.dp)
                ) {
                    Text(stringResource(R.string.action_clear_history), fontSize = 11.sp)
                }
            }
        }

        AnimatedVisibility(
            visible = showExpandedSearch && showQualityChips && onQualityFilterChange != null,
            enter = expandVertically(tween(220)) + fadeIn(tween(180)),
            exit = shrinkVertically(tween(180)) + fadeOut(tween(120))
        ) {
            if (onQualityFilterChange != null) {
                val orderedLevels = if (availableQualityLevels.isNotEmpty()) availableQualityLevels else AudioLevel.entries.reversed()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val allSelected = activeQualityFilter.isEmpty()
                    AuralisChip(
                        label = stringResource(R.string.filter_all),
                        selected = allSelected,
                        onClick = { onQualityFilterChange("") }
                    )
                    orderedLevels.forEach { level ->
                        val key = level.name
                        val selected = activeQualityFilter.equals(key, ignoreCase = true)
                        AuralisChip(
                            label = level.label,
                            selected = selected,
                            leadingDotColor = level.color,
                            onClick = { onQualityFilterChange(if (selected) "" else key) }
                        )
                    }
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
    var showDeleteConfirm by remember { mutableStateOf(false) }
    val closeAllMenus = { showButtonMenu = false }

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

    val cardShape = RoundedCornerShape(14.dp)
    val highlighted = (selectionMode && isSelected) || isCurrentSong
    val cardBg by animateColorAsState(
        targetValue = when {
            selectionMode && isSelected -> MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
            isCurrentSong -> MaterialTheme.colorScheme.primary.copy(alpha = 0.11f)
            else -> Color.Transparent
        },
        animationSpec = tween(260),
        label = "cardBg"
    )
    val haptics = rememberAuralisHaptics()

    Column(
        modifier = Modifier.fillMaxWidth()
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 2.dp)
                .clip(cardShape)
                .background(cardBg)
                .then(
                    if (highlighted) Modifier.border(
                        0.75.dp,
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.32f),
                        cardShape
                    ) else Modifier
                )
        ) {

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .combinedClickable(
                    onClick = {
                        haptics.tap()
                        if (selectionMode && onToggleSelect != null) onToggleSelect() else onClick()
                    },
                    onLongClick = {
                        haptics.longPress()
                        if (selectionMode && onToggleSelect != null) {
                            onToggleSelect()
                        } else {
                            showButtonMenu = true
                        }
                    }
                )
                .padding(start = 8.dp, end = 4.dp, top = 9.dp, bottom = 9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (selectionMode) {
                Box(
                    modifier = Modifier.width(30.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (isSelected) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked,
                        contentDescription = null,
                        tint = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                        modifier = Modifier.size(21.dp)
                    )
                }
            }

            SongCoverThumb(
                song = song,
                isCurrentSong = isCurrentSong,
                isPlaying = isPlaying,
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(10.dp))
            )

            Spacer(Modifier.width(12.dp))

            // ── 文字 ─────────────────────────────────────────────────────────
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        song.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = if (isCurrentSong) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (isCurrentSong) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .then(marqueeModifier)
                    )
                    // 金属/宝石手调音质标（直接用原始高辨识度色值，不再被漂白发粉）
                    spec?.let { s ->
                        if (s.level != AudioLevel.STANDARD) {
                            val badgeColor = s.level.color
                            Spacer(Modifier.width(6.dp))
                            Box(
                                modifier = Modifier
                                    .background(badgeColor.copy(alpha = 0.14f), RoundedCornerShape(4.dp))
                                    .border(0.75.dp, badgeColor.copy(alpha = 0.65f), RoundedCornerShape(4.dp))
                                    .padding(horizontal = 4.5.dp, vertical = 1.dp)
                            ) {
                                Text(
                                    s.level.label,
                                    fontSize = 9.sp,
                                    color = badgeColor,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                        if (s.isSpatial) {
                            val spatialBadgeColor = s.spatialColor
                            Spacer(Modifier.width(4.dp))
                            Box(
                                modifier = Modifier
                                    .background(spatialBadgeColor.copy(alpha = 0.14f), RoundedCornerShape(4.dp))
                                    .border(0.75.dp, spatialBadgeColor.copy(alpha = 0.65f), RoundedCornerShape(4.dp))
                                    .padding(horizontal = 4.5.dp, vertical = 1.dp)
                            ) {
                                Text(
                                    s.spatialLabel,
                                    fontSize = 9.sp,
                                    color = spatialBadgeColor,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(3.dp))
                val formattedArtist = remember(song.artist) {
                    song.artist.replace(Regex("\\s*/\\s*"), " / ")
                }
                Text(
                    formattedArtist,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.then(marqueeModifier)
                )
            }

            if (song.duration > 0L) {
                Spacer(Modifier.width(8.dp))
                Text(
                    formatTime(song.duration),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.68f),
                    maxLines = 1,
                    softWrap = false
                )
            }

            // 三点菜单
            Box {
                IconButton(onClick = { showButtonMenu = true }) {
                    Icon(
                        Icons.Filled.MoreVert, stringResource(R.string.menu_label),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f)
                    )
                }
                val btnMenuGlass = rememberGlassSurfaceStyle(strong = true)
                DropdownMenu(
                    expanded = showButtonMenu,
                    onDismissRequest = closeAllMenus,
                    shape = RoundedCornerShape(16.dp),
                    containerColor = btnMenuGlass.fill,
                    border = BorderStroke(0.75.dp, btnMenuGlass.border),
                    shadowElevation = 0.dp,
                    tonalElevation = 0.dp
                ) {
                    menuItems()
                }
            }
        }

        } // card inner
        if (!highlighted) {
            HorizontalDivider(
                modifier = Modifier.padding(start = 84.dp, end = 16.dp),
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.16f)
            )
        }
    } // outer column

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            modifier = Modifier.auralisGlassDialogBorder(),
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
