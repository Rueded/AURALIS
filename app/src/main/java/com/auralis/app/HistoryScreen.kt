package com.auralis.app

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Calendar

// ─────────────────────────────────────────────────────────────
// 数据持有类
// ─────────────────────────────────────────────────────────────

private data class HistoryPageState(
    val availableYears: List<String> = emptyList(),
    val selectedYear: String = "",
    val selectedMonth: Int = 0,          // 0 = 年视图，1-12 = 具体月份
    val monthlyData: List<MonthCount> = emptyList(),
    val dailyData: List<DayCount> = emptyList(),
    val topByCount: List<PeriodTopSong> = emptyList(),
    val topByRecent: List<PeriodTopSong> = emptyList(),
    val totalPlays: Int = 0,
    val totalListenedMs: Long = 0L,
    val uniqueTracks: Int = 0,
    val isLoading: Boolean = true,
    val sortByRecent: Boolean = false    // false = 按时段内播放次数，true = 按最近播放时间
) {
    val activeTopSongs: List<PeriodTopSong>
        get() = if (sortByRecent) topByRecent else topByCount
}

// 模块级缓存：跟 HistoryScreen() Composable 生命周期脱钩，切页再回来零转圈；
// _historyRefreshEpoch 让已挂载在主页里的 HistoryScreen 在云端恢复或播完新歌后 0ms 实时刷新！
private var cachedHistoryState: HistoryPageState? = null
private var prefetchStarted = false
private val _historyRefreshEpoch = MutableStateFlow(0L)

fun invalidateHistoryCache() {
    cachedHistoryState = null
    prefetchStarted = false
    _historyRefreshEpoch.value += 1L
}

fun prefetchHistoryIfNeeded(context: Context) {
    if (cachedHistoryState != null || prefetchStarted) return
    prefetchStarted = true
    kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch {
        var state = loadYears(context, HistoryPageState())
        if (state.selectedYear.isNotEmpty()) {
            state = loadPeriodData(context, state).copy(isLoading = false)
        } else {
            state = state.copy(isLoading = false)
        }
        cachedHistoryState = state
    }
}

// ─────────────────────────────────────────────────────────────
// 入口 Composable
// ─────────────────────────────────────────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryScreen(
    onPlaySong: (Song, List<Song>) -> Unit = { _, _ -> }
) {
    val context = LocalContext.current
    var state by remember { mutableStateOf(cachedHistoryState ?: HistoryPageState()) }
    var firstLoadHandled by remember { mutableStateOf(false) }
    val historyRefreshEpoch by _historyRefreshEpoch.collectAsState()
    val syncRestoreEpoch by DriveSyncManager.restoreEpoch.collectAsState()

    LaunchedEffect(historyRefreshEpoch, syncRestoreEpoch) {
        val currentCache = cachedHistoryState
        if (currentCache == null || currentCache.availableYears.isEmpty() || historyRefreshEpoch > 0L || syncRestoreEpoch > 0L) {
            val refreshedYears = loadYears(context, state)
            if (refreshedYears.selectedYear.isNotEmpty()) {
                val loaded = loadPeriodData(context, refreshedYears).copy(isLoading = false)
                state = loaded
                cachedHistoryState = loaded
                firstLoadHandled = true
            } else {
                val empty = refreshedYears.copy(isLoading = false)
                state = empty
                cachedHistoryState = empty
            }
        }
    }

    LaunchedEffect(state.selectedYear, state.selectedMonth) {
        if (state.selectedYear.isNotEmpty()) {
            val silentRefresh = !firstLoadHandled && cachedHistoryState?.availableYears?.isNotEmpty() == true
            firstLoadHandled = true
            if (!silentRefresh && state.availableYears.isNotEmpty()) {
                val cachedMatch = cachedHistoryState
                if (cachedMatch != null &&
                    cachedMatch.selectedYear == state.selectedYear &&
                    cachedMatch.selectedMonth == state.selectedMonth &&
                    !cachedMatch.isLoading
                ) {
                    return@LaunchedEffect
                }
                state = state.copy(isLoading = true)
            }
            state = loadPeriodData(context, state).copy(isLoading = false)
            cachedHistoryState = state
        } else if (state.availableYears.isEmpty() && !state.isLoading) {
            cachedHistoryState = state
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        if (state.isLoading) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        } else if (state.availableYears.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                EmptyStateView(
                    icon = Icons.Filled.History,
                    title = stringResource(R.string.no_listening_history),
                    subtitle = stringResource(R.string.play_some_songs_hint)
                )
            }
        } else {
            val activeTopSongs = state.activeTopSongs
            val topSongEntities = remember(activeTopSongs) { activeTopSongs.map { it.song } }
            val maxPlaysInList = remember(activeTopSongs) {
                (activeTopSongs.maxOfOrNull { it.periodPlays } ?: 1).coerceAtLeast(1)
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 760.dp)
                    .fillMaxHeight()
                    .align(Alignment.TopCenter),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // 年份 + 月份胶囊选择器
                item(key = "selector") {
                    YearMonthSelector(
                        years = state.availableYears,
                        selectedYear = state.selectedYear,
                        selectedMonth = state.selectedMonth,
                        onYearSelected = { year ->
                            state = state.copy(selectedYear = year, selectedMonth = 0)
                        },
                        onMonthSelected = { month ->
                            state = state.copy(selectedMonth = month)
                        }
                    )
                }

                // 磨砂玻璃统计概览卡
                item(key = "summary") {
                    SummaryCard(
                        selectedYear = state.selectedYear,
                        selectedMonth = state.selectedMonth,
                        totalPlays = state.totalPlays,
                        totalListenedMs = state.totalListenedMs,
                        uniqueTracks = state.uniqueTracks,
                        topSongs = state.topByCount
                    )
                }

                // 分布柱状图（支持点击月份下钻 / 点击日期查看气泡）
                item(key = "chart") {
                    if (state.selectedMonth == 0) {
                        MonthlyBarChart(
                            data = state.monthlyData,
                            selectedYear = state.selectedYear,
                            onMonthBarClick = { month ->
                                state = state.copy(selectedMonth = month)
                            }
                        )
                    } else {
                        DailyBarChart(
                            data = state.dailyData,
                            year = state.selectedYear,
                            month = state.selectedMonth
                        )
                    }
                }

                // Top 歌曲标题 + 排序切换
                if (activeTopSongs.isNotEmpty()) {
                    item(key = "top_header") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (state.selectedMonth == 0)
                                    stringResource(R.string.this_year_favorite)
                                else
                                    stringResource(R.string.this_month_favorite),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                AuralisChip(
                                    label = stringResource(R.string.history_sort_count),
                                    selected = !state.sortByRecent,
                                    onClick = {
                                        val next = state.copy(sortByRecent = false)
                                        state = next
                                        cachedHistoryState = next
                                    }
                                )
                                AuralisChip(
                                    label = stringResource(R.string.history_sort_recent),
                                    selected = state.sortByRecent,
                                    onClick = {
                                        val next = state.copy(sortByRecent = true)
                                        state = next
                                        cachedHistoryState = next
                                    }
                                )
                            }
                        }
                    }
                    itemsIndexed(
                        items = activeTopSongs,
                        key = { _, item -> item.song.data }
                    ) { index, item ->
                        Box(modifier = Modifier.animateItem()) {
                            TopSongRow(
                                item = item,
                                rank = index + 1,
                                maxPeriodPlays = maxPlaysInList,
                                context = context,
                                onClick = { onPlaySong(item.song, topSongEntities) }
                            )
                        }
                    }
                }

                item(key = "bottom_spacer") { Spacer(Modifier.height(112.dp)) }
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────
// 数据加载
// ─────────────────────────────────────────────────────────────

private suspend fun loadYears(context: Context, state: HistoryPageState): HistoryPageState {
    return withContext(Dispatchers.IO) {
        try {
            val dao = AppDatabase.getDatabase(context).songDao()
            val years = dao.getDistinctYears().filter { it.isNotBlank() }
            val currentYear = Calendar.getInstance().get(Calendar.YEAR).toString()
            val selectedYear = if (years.contains(currentYear)) currentYear else years.firstOrNull() ?: ""
            state.copy(
                availableYears = years,
                selectedYear = selectedYear,
                isLoading = false
            )
        } catch (e: Exception) {
            android.util.Log.e("HistoryScreen", "loadYears failed: ${e.message}", e)
            state.copy(isLoading = false)
        }
    }
}

private suspend fun loadPeriodData(context: Context, state: HistoryPageState): HistoryPageState {
    return withContext(Dispatchers.IO) {
        try {
            val dao = AppDatabase.getDatabase(context).songDao()
            val year = state.selectedYear.toIntOrNull() ?: return@withContext state.copy(isLoading = false)

            if (state.selectedMonth == 0) {
                val yearStart = Calendar.getInstance().apply {
                    set(year, Calendar.JANUARY, 1, 0, 0, 0); set(Calendar.MILLISECOND, 0)
                }.timeInMillis
                val yearEnd = Calendar.getInstance().apply {
                    set(year + 1, Calendar.JANUARY, 1, 0, 0, 0); set(Calendar.MILLISECOND, 0)
                }.timeInMillis

                val monthly = dao.getMonthlyPlayCounts(yearStart, yearEnd)
                val topCount = dao.getTopSongsInPeriod(yearStart, yearEnd, 15)
                val topRecent = dao.getRecentSongsInPeriod(yearStart, yearEnd, 15)
                val total = dao.getTotalPlaysInYear(yearStart, yearEnd)
                val totalMs = dao.getListenedMsInPeriod(yearStart, yearEnd) ?: 0L
                val unique = dao.getUniqueSongsCountInPeriod(yearStart, yearEnd)

                state.copy(
                    monthlyData = monthly,
                    dailyData = emptyList(),
                    topByCount = topCount,
                    topByRecent = topRecent,
                    totalPlays = total,
                    totalListenedMs = totalMs,
                    uniqueTracks = unique,
                    isLoading = false
                )
            } else {
                val monthStart = Calendar.getInstance().apply {
                    set(year, state.selectedMonth - 1, 1, 0, 0, 0); set(Calendar.MILLISECOND, 0)
                }.timeInMillis
                val monthEnd = Calendar.getInstance().apply {
                    set(year, state.selectedMonth, 1, 0, 0, 0); set(Calendar.MILLISECOND, 0)
                }.timeInMillis

                val daily = dao.getDailyPlayCounts(monthStart, monthEnd)
                val topCount = dao.getTopSongsInPeriod(monthStart, monthEnd, 15)
                val topRecent = dao.getRecentSongsInPeriod(monthStart, monthEnd, 15)
                val total = dao.getPlayCountInPeriod(monthStart, monthEnd)
                val totalMs = dao.getListenedMsInPeriod(monthStart, monthEnd) ?: 0L
                val unique = dao.getUniqueSongsCountInPeriod(monthStart, monthEnd)

                state.copy(
                    dailyData = daily,
                    monthlyData = emptyList(),
                    topByCount = topCount,
                    topByRecent = topRecent,
                    totalPlays = total,
                    totalListenedMs = totalMs,
                    uniqueTracks = unique,
                    isLoading = false
                )
            }
        } catch (e: Exception) {
            android.util.Log.e("HistoryScreen", "loadPeriodData failed: ${e.message}", e)
            state.copy(isLoading = false)
        }
    }
}

// ─────────────────────────────────────────────────────────────
// 年份 + 月份选择器
// ─────────────────────────────────────────────────────────────

@Composable
private fun YearMonthSelector(
    years: List<String>,
    selectedYear: String,
    selectedMonth: Int,
    onYearSelected: (String) -> Unit,
    onMonthSelected: (Int) -> Unit
) {
    var showYearDropdown by remember { mutableStateOf(false) }
    val monthLabels = listOf(
        stringResource(R.string.month_all_year), stringResource(R.string.month_1), stringResource(R.string.month_2),
        stringResource(R.string.month_3), stringResource(R.string.month_4), stringResource(R.string.month_5),
        stringResource(R.string.month_6), stringResource(R.string.month_7), stringResource(R.string.month_8),
        stringResource(R.string.month_9), stringResource(R.string.month_10), stringResource(R.string.month_11),
        stringResource(R.string.month_12)
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box {
            Surface(
                onClick = { showYearDropdown = true },
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f))
            ) {
                Row(
                    modifier = Modifier.padding(start = 12.dp, end = 6.dp, top = 7.dp, bottom = 7.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        selectedYear,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Icon(
                        Icons.Filled.ArrowDropDown,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            val menuGlass = rememberGlassSurfaceStyle(strong = true)
            DropdownMenu(
                expanded = showYearDropdown,
                onDismissRequest = { showYearDropdown = false },
                shape = RoundedCornerShape(16.dp),
                containerColor = menuGlass.fill,
                border = BorderStroke(0.75.dp, menuGlass.border),
                shadowElevation = 0.dp,
                tonalElevation = 0.dp
            ) {
                years.forEach { year ->
                    DropdownMenuItem(
                        text = {
                            Text(
                                year,
                                fontWeight = if (year == selectedYear) FontWeight.Bold else FontWeight.Normal,
                                color = if (year == selectedYear) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                            )
                        },
                        onClick = { onYearSelected(year); showYearDropdown = false }
                    )
                }
            }
        }

        val monthRowState = rememberLazyListState()
        val canScrollLeft by remember { derivedStateOf { monthRowState.canScrollBackward } }
        val canScrollRight by remember { derivedStateOf { monthRowState.canScrollForward } }
        // 拦截横向剩余滑动与惯性，避免在月份栏上左/右拖时把整个主页 HorizontalPager 拖走切到歌单页
        val blockPagerSwipe = remember {
            object : NestedScrollConnection {
                override fun onPostScroll(
                    consumed: Offset,
                    available: Offset,
                    source: NestedScrollSource
                ): Offset = Offset(x = available.x, y = 0f)

                override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity =
                    Velocity(x = available.x, y = 0f)
            }
        }
        LazyRow(
            state = monthRowState,
            modifier = Modifier
                .weight(1f)
                .nestedScroll(blockPagerSwipe)
                .horizontalFadeEdges(
                    startFraction = if (canScrollLeft) 0.06f else 0f,
                    endFraction = if (canScrollRight) 0.06f else 0f
                ),
            contentPadding = PaddingValues(end = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(13) { index ->
                val isSelected = index == selectedMonth
                AuralisChip(
                    label = monthLabels[index],
                    selected = isSelected,
                    onClick = { onMonthSelected(index) }
                )
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────
// 磨砂玻璃统计概览卡
// ─────────────────────────────────────────────────────────────

@Composable
private fun SummaryCard(
    selectedYear: String,
    selectedMonth: Int,
    totalPlays: Int,
    totalListenedMs: Long,
    uniqueTracks: Int,
    topSongs: List<PeriodTopSong>
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var isSharingDigest by remember { mutableStateOf(false) }
    val hours = totalListenedMs / 3_600_000
    val minutes = (totalListenedMs % 3_600_000) / 60_000
    val primary = MaterialTheme.colorScheme.primary
    val periodTitle = if (selectedMonth == 0) {
        stringResource(R.string.history_period_all_year, selectedYear)
    } else {
        stringResource(R.string.history_period_month, selectedYear, selectedMonth)
    }
    val playsLabelStr = if (selectedMonth == 0) stringResource(R.string.plays_this_year) else stringResource(R.string.plays_this_month)
    val playsValueStr = pluralStringResource(R.plurals.plays_count_plural, totalPlays, totalPlays)
    val durValueStr = if (hours > 0) "${hours}h ${minutes}m" else "${minutes}m"
    val durLabelStr = stringResource(R.string.total_listening_label)
    val uniqValueStr = pluralStringResource(R.plurals.history_tracks_plural, uniqueTracks, uniqueTracks)
    val uniqLabelStr = stringResource(R.string.history_unique_tracks)

    AuralisGroupCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        Icons.Filled.CalendarMonth,
                        contentDescription = null,
                        tint = primary,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = periodTitle,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (totalPlays > 0) {
                    Surface(
                        onClick = {
                            if (isSharingDigest) return@Surface
                            isSharingDigest = true
                            scope.launch {
                                val topPath = topSongs.firstOrNull()?.song?.data.orEmpty()
                                val topCover = if (topPath.isNotEmpty()) {
                                    CoverArtCache.loadAnyLocal(context, topPath)
                                } else null
                                val topPal = topCover?.let { CoverColorExtractor.extract(it, topPath.hashCode()) }
                                val uri = withContext(Dispatchers.Default) {
                                    val bmp = renderListeningDigestBitmap(
                                        context = context,
                                        periodTitle = periodTitle,
                                        playsValue = playsValueStr,
                                        playsLabel = playsLabelStr,
                                        durationValue = durValueStr,
                                        durationLabel = durLabelStr,
                                        uniqueValue = uniqValueStr,
                                        uniqueLabel = uniqLabelStr,
                                        topSongs = topSongs,
                                        topCover = topCover,
                                        topPalette = topPal
                                    )
                                    saveShareCardAndGetUri(context, bmp)
                                }
                                isSharingDigest = false
                                if (uri != null) {
                                    val intent = Intent(Intent.ACTION_SEND).apply {
                                        type = "image/png"
                                        putExtra(Intent.EXTRA_STREAM, uri)
                                        putExtra(Intent.EXTRA_TITLE, "$periodTitle · AURALIS")
                                        clipData = ClipData.newRawUri("AURALIS Digest", uri)
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    context.startActivity(
                                        Intent.createChooser(intent, context.getString(R.string.history_share_digest))
                                    )
                                } else {
                                    Toast.makeText(context, context.getString(R.string.share_generate_failed), Toast.LENGTH_SHORT).show()
                                }
                            }
                        },
                        shape = CircleShape,
                        color = primary.copy(alpha = 0.14f),
                        border = BorderStroke(0.7.dp, primary.copy(alpha = 0.35f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            if (isSharingDigest) {
                                CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 1.6.dp)
                            } else {
                                Icon(Icons.Filled.Share, null, tint = primary, modifier = Modifier.size(13.dp))
                            }
                            Text(
                                text = stringResource(R.string.history_share_digest),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = primary,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                SummaryStatItem(
                    modifier = Modifier.weight(1f),
                    label = playsLabelStr,
                    value = playsValueStr
                )
                Box(
                    modifier = Modifier
                        .height(34.dp)
                        .width(1.dp)
                        .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                )
                SummaryStatItem(
                    modifier = Modifier.weight(1f),
                    label = durLabelStr,
                    value = durValueStr
                )
                Box(
                    modifier = Modifier
                        .height(34.dp)
                        .width(1.dp)
                        .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                )
                SummaryStatItem(
                    modifier = Modifier.weight(1f),
                    label = uniqLabelStr,
                    value = uniqValueStr
                )
            }
        }
    }
}

@Composable
private fun SummaryStatItem(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1
        )
        Spacer(Modifier.height(3.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1
        )
    }
}

// ─────────────────────────────────────────────────────────────
// 月度柱状图（年视图，12 个月，可点击下钻对应月份）
// ─────────────────────────────────────────────────────────────

@Composable
private fun MonthlyBarChart(
    data: List<MonthCount>,
    selectedYear: String,
    onMonthBarClick: (Int) -> Unit
) {
    val countMap = data.associate { it.month.toIntOrNull() to it.count }
    val maxCount = (data.maxOfOrNull { it.count } ?: 1).coerceAtLeast(1)

    AuralisGroupCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    stringResource(R.string.year_play_distribution, selectedYear),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    stringResource(R.string.history_tap_bar_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                    fontSize = 10.sp,
                    maxLines = 2,
                    textAlign = androidx.compose.ui.text.style.TextAlign.End,
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(Modifier.height(14.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(126.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.Bottom
            ) {
                for (m in 1..12) {
                    val count = countMap[m] ?: 0
                    val fraction = count.toFloat() / maxCount
                    Box(modifier = Modifier.weight(1f)) {
                        BarItem(
                            fraction = fraction,
                            label = m.toString(),
                            count = count,
                            isActive = count > 0,
                            isHighlighted = false,
                            onClick = { if (count > 0) onMonthBarClick(m) }
                        )
                    }
                }
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────
// 每日柱状图（月视图，点击显示单日统计气泡）
// ─────────────────────────────────────────────────────────────

@Composable
private fun DailyBarChart(data: List<DayCount>, year: String, month: Int) {
    val countMap = data.associate { it.day.toIntOrNull() to it.count }
    val daysInMonth = Calendar.getInstance().apply {
        set(year.toIntOrNull() ?: 2024, month - 1, 1)
    }.getActualMaximum(Calendar.DAY_OF_MONTH)
    val maxCount = (data.maxOfOrNull { it.count } ?: 1).coerceAtLeast(1)
    var selectedDay by remember(year, month) { mutableStateOf<Int?>(null) }

    AuralisGroupCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    stringResource(R.string.month_daily_plays, year, month),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                AnimatedVisibility(visible = selectedDay != null, enter = fadeIn(), exit = fadeOut()) {
                    val day = selectedDay ?: 1
                    val cnt = countMap[day] ?: 0
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                    ) {
                        Text(
                            text = stringResource(R.string.history_day_tooltip, month, day, cnt),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            for (rowStart in 1..daysInMonth step 10) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(78.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.Bottom
                ) {
                    for (d in rowStart until minOf(rowStart + 10, daysInMonth + 1)) {
                        val count = countMap[d] ?: 0
                        val fraction = count.toFloat() / maxCount
                        Box(modifier = Modifier.weight(1f)) {
                            BarItem(
                                fraction = fraction,
                                label = d.toString(),
                                count = count,
                                isActive = count > 0,
                                isHighlighted = selectedDay == d,
                                compact = true,
                                onClick = { selectedDay = if (selectedDay == d) null else d }
                            )
                        }
                    }
                    // 补齐最后一行不足 10 列时的空白，保持柱距均匀
                    val rowLen = minOf(10, daysInMonth - rowStart + 1)
                    if (rowLen < 10) {
                        repeat(10 - rowLen) { Spacer(Modifier.weight(1f)) }
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────
// 单根柱子
// ─────────────────────────────────────────────────────────────

@Composable
private fun BarItem(
    fraction: Float,
    label: String,
    count: Int,
    isActive: Boolean,
    isHighlighted: Boolean,
    compact: Boolean = false,
    onClick: () -> Unit = {}
) {
    val animatedFraction by animateFloatAsState(
        targetValue = if (isActive) fraction.coerceIn(0.08f, 1f) else 0.04f,
        animationSpec = tween(550, easing = FastOutSlowInEasing),
        label = "bar_anim"
    )
    val primary = MaterialTheme.colorScheme.primary
    val barBrush = when {
        isHighlighted -> Brush.verticalGradient(listOf(primary, MaterialTheme.colorScheme.tertiary))
        isActive -> Brush.verticalGradient(listOf(primary, primary.copy(alpha = 0.65f)))
        else -> Brush.verticalGradient(
            listOf(
                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f),
                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
            )
        )
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Bottom,
        modifier = Modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(6.dp))
            .clickable(onClick = onClick)
    ) {
        if (isActive && !compact) {
            Text(
                text = count.toString(),
                style = MaterialTheme.typography.labelSmall,
                color = primary,
                fontSize = 9.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
        }
        Spacer(Modifier.height(2.dp))
        Box(
            modifier = Modifier
                .weight(1f)
                .width(if (compact) 10.dp else 14.dp),
            contentAlignment = Alignment.BottomCenter
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(animatedFraction)
                    .clip(RoundedCornerShape(topStart = 5.dp, topEnd = 5.dp, bottomStart = 2.dp, bottomEnd = 2.dp))
                    .background(barBrush)
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = label,
            fontSize = if (compact) 8.sp else 10.sp,
            fontWeight = if (isHighlighted) FontWeight.Bold else FontWeight.Normal,
            color = if (isHighlighted) primary else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1
        )
    }
}

// ─────────────────────────────────────────────────────────────
// Top 歌曲行（使用该时段实际 periodPlays，可点击直接播放）
// ─────────────────────────────────────────────────────────────

@Composable
private fun TopSongRow(
    item: PeriodTopSong,
    rank: Int,
    maxPeriodPlays: Int,
    context: Context,
    onClick: () -> Unit
) {
    val song = item.song
    var bitmap by remember(song.data) {
        mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null)
    }
    LaunchedEffect(song.data) {
        withContext(Dispatchers.IO) {
            val bmp = CoverArtCache.loadThumb(context, song.data)
                ?: CoverArtCache.loadAnyLocal(context, song.data)
            if (bmp != null) bitmap = bmp.asImageBitmap()
        }
    }

    val rankColor = when (rank) {
        1 -> Color(0xFFFFD54F)
        2 -> Color(0xFFE0E0E0)
        3 -> Color(0xFFFFB74D)
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val barProgress by animateFloatAsState(
        targetValue = (item.periodPlays.toFloat() / maxPeriodPlays.toFloat()).coerceIn(0.06f, 1f),
        animationSpec = tween(500, easing = FastOutSlowInEasing),
        label = "rank_ratio"
    )
    val mins = item.periodDurationMs / 60_000L

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = if (rank <= 3) 0.42f else 0.24f),
        border = if (rank <= 3)
            BorderStroke(1.dp, rankColor.copy(alpha = 0.28f))
        else null
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // 排名角标
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .then(
                        if (rank <= 3) Modifier
                            .clip(CircleShape)
                            .background(rankColor.copy(alpha = 0.16f))
                            .border(1.dp, rankColor.copy(alpha = 0.45f), CircleShape)
                        else Modifier
                    ),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = rank.toString(),
                    fontWeight = if (rank <= 3) FontWeight.Bold else FontWeight.Medium,
                    color = rankColor,
                    fontSize = if (rank <= 3) 13.sp else 13.sp
                )
            }

            Spacer(Modifier.width(10.dp))

            // 封面
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center
            ) {
                if (bitmap != null) {
                    Image(
                        bitmap = bitmap!!,
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop
                    )
                } else {
                    Icon(
                        Icons.Filled.MusicNote,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }

            Spacer(Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = song.title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = song.artist,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(5.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.88f)
                        .height(3.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(barProgress)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(2.dp))
                            .background(if (rank <= 3) rankColor else MaterialTheme.colorScheme.primary)
                    )
                }
            }

            Spacer(Modifier.width(8.dp))

            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = pluralStringResource(R.plurals.plays_count_plural, item.periodPlays, item.periodPlays),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false
                )
                if (mins > 0) {
                    Text(
                        text = "${mins}m",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 10.sp
                    )
                }
            }

            Spacer(Modifier.width(4.dp))
            Icon(
                Icons.Filled.PlayArrow,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                modifier = Modifier.size(18.dp)
            )
        }
    }
}
